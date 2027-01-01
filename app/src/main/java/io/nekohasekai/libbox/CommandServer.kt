package io.nekohasekai.libbox

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.sbr.box.core.KernelGenerationTracker
import com.sbr.box.core.SingBoxNative
import com.sbr.box.core.parseKernelGeneration
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.bg.DefaultNetworkMonitor
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * libbox CommandServer shim over one Rust service handle.
 *
 * Lifecycle mirrors BoxService's usage: [start] registers the
 * platform/default-interface monitor, [startOrReloadService]
 * creates (first time) or reloads (later) the Rust service with the
 * profile config, [closeService] stops it, [close] destroys the
 * handle. All native calls here are blocking; BoxService already
 * calls them on IO threads.
 */
class CommandServer(
    private val handler: CommandServerHandler,
    private val platform: PlatformInterface,
) {
    @Volatile
    internal var handle: Long = 0L
        private set

    @Volatile
    internal var running: Boolean = false
        private set

    @Volatile
    internal var config: String? = null
        private set

    @Volatile
    internal var startedAtSeconds: Long = 0L
        private set

    @Volatile
    private var clashMode: String = ""

    private val closed = AtomicBoolean(false)
    // Serializes start/reload: concurrent applyProfile + toggle
    // starts raced two native instances onto the same clash_api
    // port (9090 Address already in use, then a retry succeeded).
    private val startLock = Any()
    private val stopState = StopState()
    private var probes = emptyList<ScheduledFuture<*>>()
    private var probeEpoch = 0L
    private val probeExecutor = ScheduledThreadPoolExecutor(1) { runnable ->
        Thread(runnable, "rust-core-traffic-probe").apply { isDaemon = true }
    }.apply {
        removeOnCancelPolicy = true
        setKeepAliveTime(30, TimeUnit.SECONDS)
        allowCoreThreadTimeOut(true)
    }
    @Volatile internal var logLevel: Int = 6
        private set
    @Volatile private var connectionWindow: ConnectionWindow? = null

    // The local ledger and the UI keep independent diff histories. Share
    // only the raw immutable input, never the mutable Connection objects.
    internal fun connectionSnapshot(): JSONArray {
        val window = connectionWindow ?: throw SnapshotBusy()
        val snapshot = JSONArray(window.read())
        if (window !== connectionWindow || !running) throw SnapshotBusy()
        return snapshot
    }

    // The always-on traffic recorder needs the same cadence as before,
    // but an unchanged table does not need a JNI round trip per row.
    internal fun pollLocalConnections(poll: ConnectionPoll, deliver: (JSONArray) -> Unit) {
        val window = connectionWindow ?: throw SnapshotBusy()
        poll.read(
            window,
            status = { JSONObject(SingBoxNative.nativeStatus(requireRunningHandle())) },
            deliver = { raw ->
                if (window !== connectionWindow || !running) throw SnapshotBusy()
                deliver(JSONArray(raw))
            },
        )
    }

    internal fun closeConnections(id: String? = null) {
        val current = requireRunningHandle()
        val window = connectionWindow
        try {
            if (id == null) SingBoxNative.nativeCloseConnections(current)
            else SingBoxNative.nativeCloseConnection(current, id)
        } finally {
            window?.invalidate()
        }
    }

    private fun cancelSamples() {
        connectionWindow = null
        probeEpoch++
        probes.forEach { it.cancel(false) }
        probes = emptyList()
    }

    private fun notifyStopped() {
        if (stopState.claimEvent()) RustCore.dispatchServiceStopped()
    }
    private val callbacks = PlatformCallbacksAdapter(platform, this)

    // Kernel service generation for this server, captured
    // from start/reload/stop results and service.status;
    // VPN lifecycle reports scoped to this server are tagged
    // with it so the kernel can ignore late reports from a
    // superseded generation. 0 = unknown (old kernel, or a
    // start/reload still in flight): reports go untagged,
    // the legacy behaviour. Scoped to this instance, never
    // borrowed by another client generation's server.
    private val kernelGenerationTracker = KernelGenerationTracker()

    internal fun kernelGeneration(): Long = kernelGenerationTracker.current()

    // Default-interface push state. Every push (monitor event
    // or synchronous snapshot) takes the next generation;
    // queued work whose generation is no longer latest is
    // superseded and dropped, so a stale event queued before
    // a snapshot injection can never overwrite it. Sequence
    // (monitor publication order) additionally drops an event
    // that was published before a snapshot but enqueued after
    // it. lastSent only advances on native success: a failed
    // push retries with bounded backoff instead of being
    // forgotten until the next switch.
    private val interfaceGeneration = AtomicLong(0)
    @Volatile
    private var lastSentInterface: SentDefaultInterface? = null
    @Volatile
    private var lastAppliedSequence: Long = 0
    private val interfaceRetryExecutor = java.util.concurrent.ScheduledThreadPoolExecutor(1) { runnable ->
        Thread(runnable, "rust-core-interface-retry").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private var pendingRetry: java.util.concurrent.ScheduledFuture<*>? = null

    private data class InterfacePush(
        val handle: Long,
        val name: String,
        val index: Int,
        val isExpensive: Boolean,
        val isConstrained: Boolean,
        val networkId: Long,
        val identityChanged: Boolean,
        val sequence: Long,
        val fromSnapshot: Boolean = false,
    )

    /**
     * Default-interface monitor events from the client. The monitor
     * callback signature carries no interface type, so the type is
     * resolved from the platform interface list by name; the event
     * also triggers a wifi/interface refresh in the kernel. This
     * runs on the monitor worker thread, never inside a native
     * callback, so calling native here is safe — but it can race a
     * blocking native start holding the service lock, so the native
     * calls are queued on the push executor to keep the monitor
     * thread free.
     */
    private val interfaceListener = object : InterfaceUpdateListener {
        override fun updateDefaultInterface(
            interfaceName: String,
            interfaceIndex: Int,
            isExpensive: Boolean,
            isConstrained: Boolean,
            networkId: Long,
            identityChanged: Boolean,
            sequence: Long,
        ) {
            val currentHandle = handle
            if (currentHandle == 0L || closed.get()) return
            val push = InterfacePush(
                currentHandle, interfaceName, interfaceIndex,
                isExpensive, isConstrained, networkId, identityChanged, sequence,
            )
            val generation = interfaceGeneration.incrementAndGet()
            RustCore.pushExecutor.execute { attemptInterfacePush(push, generation, attempt = 0) }
        }
    }

    /**
     * Publish the current default interface into the kernel
     * synchronously. Registering the monitor publishes before
     * the native handle exists (dropped), and later events are
     * queued on the push executor behind the blocking native
     * start, so without this the kernel starts with no
     * network_type and Wi-Fi/cellular rules miss on cold start.
     * Taking a fresh generation first invalidates every event
     * queued before the snapshot, so none of them can land
     * after it and overwrite the newer state.
     */
    private fun publishCurrentDefaultInterface(nativeHandle: Long) {
        val snapshot = DefaultNetworkMonitor.currentDefaultInterface() ?: return
        val push = InterfacePush(
            nativeHandle, snapshot.name, snapshot.index,
            snapshot.isExpensive, false, snapshot.networkId,
            identityChanged = false, sequence = snapshot.sequence, fromSnapshot = true,
        )
        val generation = interfaceGeneration.incrementAndGet()
        attemptInterfacePush(push, generation, attempt = 0)
    }

    private fun attemptInterfacePush(push: InterfacePush, generation: Long, attempt: Int) {
        if (closed.get() || handle != push.handle) return
        if (generation != interfaceGeneration.get()) return
        if (attempt == 0 && push.sequence > 0 &&
            (push.sequence < lastAppliedSequence ||
                (!push.fromSnapshot && push.sequence == lastAppliedSequence))
        ) {
            // Published before (or as) a snapshot that already
            // landed; its payload is no newer than what the
            // kernel has. The snapshot itself carries the last
            // publication's sequence and must go through.
            return
        }
        val type = resolveInterfaceType(push.name)
        val result = runCatching {
            SingBoxNative.nativeUpdateDefaultInterface(
                push.handle,
                push.name,
                push.index,
                type,
                push.isExpensive,
                push.isConstrained,
            )
            SingBoxNative.nativeRefreshPlatformState(push.handle)
            if (shouldResetNetwork(
                    lastSentInterface, push.handle, push.name, type,
                    push.networkId, push.identityChanged,
                )
            ) {
                // Same name/type, different network identity
                // (Wi-Fi roam, cellular reconnect): the update
                // above looks like a duplicate to the kernel,
                // so reset its bindings explicitly.
                SingBoxNative.nativeResetNetwork(push.handle)
                RustCore.dispatchLog(
                    4,
                    "rust-core: network identity changed on ${push.name}, resetNetwork sent",
                )
            }
        }
        result.onSuccess {
            lastSentInterface = SentDefaultInterface(push.handle, push.name, type, push.networkId)
            if (push.sequence > lastAppliedSequence) lastAppliedSequence = push.sequence
        }.onFailure { error ->
            val retryDelay = interfacePushRetryDelayMs(attempt + 1)
            if (retryDelay == null || closed.get()) {
                Log.w(TAG, "updateDefaultInterface failed, retries exhausted", error)
                RustCore.dispatchLog(
                    2,
                    "rust-core: default interface update failed after retries: ${error.message}",
                )
                return@onFailure
            }
            Log.w(TAG, "updateDefaultInterface failed, retry ${attempt + 1} in ${retryDelay}ms", error)
            runCatching {
                synchronized(interfaceRetryExecutor) {
                    if (generation != interfaceGeneration.get()) return@runCatching
                    pendingRetry?.cancel(false)
                    pendingRetry = interfaceRetryExecutor.schedule(
                        {
                            if (generation == interfaceGeneration.get()) {
                                RustCore.pushExecutor.execute {
                                    attemptInterfacePush(push, generation, attempt + 1)
                                }
                            }
                        },
                        retryDelay,
                        TimeUnit.MILLISECONDS,
                    )
                }
            }.onFailure { Log.w(TAG, "interface push retry scheduling failed", it) }
        }
    }

    private fun resolveInterfaceType(name: String): Int {
        if (name.isEmpty()) return Libbox.InterfaceTypeOther.toInt()
        return runCatching {
            val iterator = platform.getInterfaces()
            while (iterator.hasNext()) {
                val iface = iterator.next()
                if (iface.name == name) return@runCatching iface.type.toInt()
            }
            Libbox.InterfaceTypeOther.toInt()
        }.getOrDefault(Libbox.InterfaceTypeOther.toInt())
    }

    fun start() {
        RustCore.activeServer = this
        // The default-interface monitor is registered in
        // startOrReloadService: BoxService starts the command server
        // before DefaultNetworkMonitor, and registering earlier
        // would be rejected (and never retried).
    }

    fun startOrReloadService(content: String, overrides: OverrideOptions?) = synchronized(startLock) {
        startOrReloadServiceLocked(content, overrides)
    }

    private fun startOrReloadServiceLocked(content: String, overrides: OverrideOptions?) {
        check(!closed.get()) { "command server is closed" }
        // The kernel claims a new generation inside the
        // native start/reload below; until its result (or
        // the status probe) hands it back, lifecycle reports
        // issued in flight -- openTun RUNNING/STARTING, a
        // stop intent's STOPPING -- must not be tagged with
        // the previous generation, which the kernel would
        // ignore as late once the new claim lands. Clearing
        // here sends them untagged (still applied); the
        // Started reaffirm and every later report carry the
        // captured generation.
        val runtime = applyOverrides(content, overrides)
        val effective = runtime.content
        // Backend selection is read by the kernel from the
        // process environment at service create/start, so it
        // must be set (or cleared) here, in the :core process,
        // before nativeCreate/nativeReload below.
        applyTailscaleBackendEnv(runtime.hasTailscale)
        cancelSamples()
        stopState.begin()
        kernelGenerationTracker.beginTransition()
        // The Rust kernel emits almost no lifecycle logs; synthesize
        // them so the log page proves how far start got.
        RustCore.dispatchLog(4, "rust-core: starting service")
        // Registering publishes the current default interface
        // synchronously; on first start there is no handle yet, so
        // the listener drops it. publishCurrentDefaultInterface
        // re-publishes synchronously once the handle exists,
        // before nativeStart/nativeReload.
        runCatching { platform.startDefaultInterfaceMonitor(interfaceListener) }
            .onFailure { Log.w(TAG, "startDefaultInterfaceMonitor failed", it) }
        val currentHandle = handle
        if (currentHandle == 0L) {
            preflightControllerPort(runtime.controller)
            var attempt = 0
            while (true) {
                attempt++
                val newHandle = SingBoxNative.nativeCreate(effective, callbacks)
                handle = newHandle
                try {
                    // Relative cache paths (./source/*.json) resolve
                    // under the working dir in the kernel; Android
                    // process cwd is "/" and not writable.
                    Libbox.workingPath.takeIf { it.isNotEmpty() }?.let { directory ->
                        SingBoxNative.nativeSetWorkingDirectory(newHandle, directory)
                    }
                    publishCurrentDefaultInterface(newHandle)
                    kernelGenerationTracker.finishTransition(
                        SingBoxNative.nativeStart(newHandle)
                    )
                    break
                } catch (error: Exception) {
                    runCatching { SingBoxNative.nativeDestroy(newHandle) }
                    if (handle == newHandle) handle = 0L
                    running = false
                    val addressInUse = error.message?.contains("Address already in use") == true
                    if (addressInUse && attempt == 1) {
                        // Previous instance's clash_api listener may
                        // still be releasing (stop/start toggle in
                        // the same second); wait and retry once
                        // instead of surfacing a false failure that
                        // the UI then auto-restarts over.
                        RustCore.dispatchLog(3, "rust-core: listen address in use, retrying once after release wait: ${error.message}")
                        Thread.sleep(800)
                        continue
                    }
                    val hint = if (addressInUse) {
                        "（端口被占用：日常版 RsBox 可能还在运行，请先关闭日常版 VPN，或修改配置 external_controller 端口）"
                    } else ""
                    RustCore.dispatchLog(2, "rust-core: start failed: ${error.message}$hint")
                    throw IllegalStateException("${error.message}$hint", error)
                }
            }
        } else {
            // A precheck can reject before stop. An incomplete drain aborts
            // before replacing the config. Either failure still needs close().
            // The stop half releases listeners asynchronously in the
            // kernel runtime, so an immediate rebind of 9090/mixed
            // can hit Address already in use from our own previous
            // instance; retry once after a release wait (same as
            // the fresh-create path) instead of killing the service
            // on a config switch.
            var attempt = 0
            while (true) {
                attempt++
                try {
                    publishCurrentDefaultInterface(currentHandle)
                    kernelGenerationTracker.finishTransition(
                        SingBoxNative.nativeReload(currentHandle, effective)
                    )
                    break
                } catch (error: Exception) {
                    val addressInUse = error.message?.contains("Address already in use") == true
                    if (addressInUse && attempt == 1) {
                        RustCore.dispatchLog(3, "rust-core: reload listen address in use, retrying once after release wait: ${error.message}")
                        Thread.sleep(800)
                        continue
                    }
                    RustCore.dispatchLog(2, "rust-core: reload failed: ${error.message}")
                    running = false
                    startedAtSeconds = 0L
                    notifyStopped()
                    throw error
                }
            }
        }
        // Re-publish after start/reload: the kernel clears its
        // host-environment network fields on stop, and reload is
        // stop+start inside the kernel, so the pre-reload publish
        // above is wiped by the stop half and network_type would
        // stay empty until the next monitor event. The snapshot
        // push is idempotent (same identity: no resetNetwork).
        if (handle != 0L) publishCurrentDefaultInterface(handle)
        // Probe before reporting Started: nativeStart not throwing
        // is not proof the data plane came up.
        val probeHandle = handle
        if (probeHandle != 0L) {
            val status = runCatching { JSONObject(SingBoxNative.nativeStatus(probeHandle)) }.getOrNull()
            // Capture the kernel generation from status too:
            // covers a start/reload result shape without it,
            // and is the value lifecycle reports are tagged
            // with from here on (0 on an old kernel).
            if (status != null) {
                kernelGenerationTracker.noteFromStatus(parseKernelGeneration(status))
            }
            val tunInbounds = status?.optJSONArray("tun_inbounds")?.length() ?: 0
            val wantsTun = runtime.wantsTun
            RustCore.dispatchLog(
                4,
                "rust-core: started (tun_inbounds=$tunInbounds, " +
                    "inbounds=${status?.optJSONArray("inbounds")?.length() ?: 0}, " +
                    "generation=${kernelGeneration()}, " +
                    "listen=${status?.optString("listen", "")})",
            )
            if (status != null && wantsTun && tunInbounds == 0) {
                // Config asks for TUN but the kernel reports no
                // TUN inbound: the data plane is not up, and
                // reporting Started would be a fake-alive VPN
                // (icon/switch on, no traffic captured). Fail
                // explicitly so the caller alerts and tears
                // down instead. A status probe failure itself
                // (status == null) is not proof either way and
                // does not block the start.
                val message = "内核已启动但 TUN 入站未建立（tun_inbounds=0），数据面未通，已停止服务，请重试；若反复出现请导出日志"
                RustCore.dispatchLog(2, "rust-core: $message")
                running = false
                startedAtSeconds = 0L
                notifyStopped()
                throw IllegalStateException(message)
            }
        }
        config = effective
        logLevel = runtime.logLevel
        val snapshotHandle = handle
        connectionWindow = ConnectionWindow { SingBoxNative.nativeConnections(snapshotHandle) }
        running = true
        startedAtSeconds = System.currentTimeMillis() / 1000
        RustCore.activeServer = this
        scheduleTrafficProbe(handle)
    }

    /**
     * If the clash_api controller port is already bound by another
     * process (typically the daily SBR still running), fail before
     * creating the kernel with an actionable message instead of a
     * raw bind error after TUN came up. Skipped on reload: our own
     * running instance legitimately holds the port.
     */
    private fun preflightControllerPort(controller: String) {
        if (controller.isEmpty()) return
        val port = controller.substringAfterLast(':').toIntOrNull() ?: return
        val host = controller.substringBeforeLast(':').trim('[', ']')
            .ifEmpty { "127.0.0.1" }
        // Wait briefly for our own previous instance to release
        // the port (stop/start toggle, mode switch): kernel
        // listener sockets are dropped asynchronously on runtime
        // shutdown, so an instant probe false-positives as "daily
        // SBR still running" and the start fails outright. Only a
        // port still held after the wait is reported as occupied.
        var lastError: Throwable? = null
        repeat(15) { attempt ->
            val bound = runCatching {
                java.net.ServerSocket().use { socket ->
                    socket.reuseAddress = true
                    socket.bind(java.net.InetSocketAddress(host, port))
                }
            }
            if (bound.isSuccess) return
            lastError = bound.exceptionOrNull()
            if (attempt < 14) Thread.sleep(100)
        }
        val message = "external_controller $controller 端口被占用：" +
            "日常版 RsBox 可能还在运行，请先关闭日常版 VPN，或修改配置 external_controller 端口"
        RustCore.dispatchLog(2, "rust-core: start failed: $message (${lastError?.message})")
        throw IllegalStateException(message)
    }

    /** Post-start observability: proves whether packets/dials move. */
    private fun scheduleTrafficProbe(probeHandle: Long) {
        if (probeHandle == 0L) return
        val epoch = probeEpoch
        val generation = kernelGeneration()
        probes = listOf(5L, 20L).map { seconds ->
            probeExecutor.schedule({
                synchronized(startLock) {
                    if (epoch != probeEpoch || closed.get() || handle != probeHandle || !running ||
                        (generation > 0L && generation != kernelGeneration())
                    ) return@synchronized
                    val status = runCatching {
                        JSONObject(SingBoxNative.nativeStatus(probeHandle))
                    }.getOrNull() ?: return@synchronized
                    kernelGenerationTracker.noteFromStatus(parseKernelGeneration(status))
                    RustCore.dispatchLog(
                        4,
                        "rust-core: traffic probe up=${status.optLong("traffic_up")} " +
                            "down=${status.optLong("traffic_down")} " +
                            "connections=${status.optInt("connections")}",
                    )
                }
            }, seconds, TimeUnit.SECONDS)
        }
    }

    private data class RuntimeConfig(
        val content: String,
        val wantsTun: Boolean = false,
        val controller: String = "",
        val logLevel: Int = 6,
        val hasTailscale: Boolean = false,
    )

    /**
     * Select the Tailscale backend for the upcoming
     * create/reload via the kernel's environment contract:
     * configs carrying a tailscale endpoint run the Rust
     * backend (identity sealed through the host Keystore
     * callbacks); configs without one clear the variable so
     * a previous config in this process cannot leak the
     * Rust selection into the kernel default. The Go
     * sidecar packaging is untouched either way.
     */
    private fun applyTailscaleBackendEnv(hasTailscale: Boolean) {
        runCatching {
            if (hasTailscale) {
                Os.setenv(TAILSCALE_BACKEND_ENV, "rust", true)
                RustCore.dispatchLog(
                    4,
                    "rust-core: 配置含 tailscale endpoint，" +
                        "$TAILSCALE_BACKEND_ENV=rust（Rust Tailscale 后端）",
                )
            } else {
                Os.unsetenv(TAILSCALE_BACKEND_ENV)
                RustCore.dispatchLog(
                    4,
                    "rust-core: 配置不含 tailscale endpoint，" +
                        "已清除 $TAILSCALE_BACKEND_ENV（恢复内核默认后端）",
                )
            }
        }.onFailure {
            Log.w(TAG, "applyTailscaleBackendEnv failed", it)
            RustCore.dispatchLog(
                2,
                "rust-core: 设置 $TAILSCALE_BACKEND_ENV 失败：${it.message}",
            )
        }
    }

    /**
     * Per-app proxy overrides are tun inbound fields in sing-box;
     * inject them into every tun inbound. A tun auto_redirect left
     * in an old profile is stripped from the runtime config (the
     * stored profile is untouched): the Rust kernel rejects the
     * field explicitly at start, so keeping it would make every
     * start of such a profile fail. The strip is logged, not silent.
     */
    private fun applyOverrides(content: String, overrides: OverrideOptions?): RuntimeConfig {
        val include = overrides?.includePackage?.drain().orEmpty()
        val exclude = overrides?.excludePackage?.drain().orEmpty()
        val root = runCatching { JSONObject(Libbox.stripJsonComments(content)) }
            .getOrElse { return RuntimeConfig(content) }
        var changed = Libbox.removeProcessingSections(root)
        // Selector selections (and clash mode / fakeip) persist
        // only through cache_file; imported configs rarely carry
        // one, so every import/restart reset groups to default.
        // Inject an enabled cache_file under the working dir
        // unless the config explicitly disables it. The stored
        // profile file is untouched; this is runtime-only.
        val experimental = root.optJSONObject("experimental")
            ?: JSONObject().also { root.put("experimental", it) }
        val cacheFile = experimental.optJSONObject("cache_file")
        if (cacheFile == null) {
            experimental.put(
                "cache_file",
                JSONObject()
                    .put("enabled", true)
                    .put("path", "cache.db")
                    .put("store_fakeip", true),
            )
            changed = true
        } else if (!cacheFile.has("enabled")) {
            cacheFile.put("enabled", true)
            changed = true
        }
        val inbounds = root.optJSONArray("inbounds") ?: JSONArray()
        var wantsTun = false
        var strippedAutoRedirect = false
        for (index in 0 until inbounds.length()) {
            val inbound = inbounds.optJSONObject(index) ?: continue
            if (inbound.optString("type") != "tun") continue
            wantsTun = true
            if (include.isNotEmpty()) {
                inbound.put("include_package", JSONArray(mergePackages(inbound, "include_package", include)))
                changed = true
            }
            if (exclude.isNotEmpty()) {
                inbound.put("exclude_package", JSONArray(mergePackages(inbound, "exclude_package", exclude)))
                changed = true
            }
            if (inbound.has("auto_redirect")) {
                inbound.remove("auto_redirect")
                changed = true
                strippedAutoRedirect = true
            }
        }
        if (strippedAutoRedirect) {
            RustCore.dispatchLog(
                3,
                "rust-core: 配置 tun 入站的 auto_redirect 已忽略：" +
                    "当前内核不支持自动重定向，保存的配置未修改",
            )
        }
        // Tailscale endpoints run on the Rust backend (env
        // selection in startOrReloadServiceLocked). Its
        // identity state_directory must be a private (0700)
        // directory: a missing/empty/relative value is
        // rewritten at runtime -- saved profile untouched --
        // to an absolute path under noBackupFilesDir, which
        // is app-private and excluded from backup. An
        // absolute path the user configured is left alone
        // (the kernel still enforces privacy on it).
        // ssh_server/taildrop are Go-sidecar-only features:
        // warn loudly and leave them in place so the kernel
        // fails explicitly instead of silently dropping them.
        var hasTailscale = false
        val endpoints = root.optJSONArray("endpoints") ?: JSONArray()
        for (index in 0 until endpoints.length()) {
            val endpoint = endpoints.optJSONObject(index) ?: continue
            if (endpoint.optString("type") != "tailscale") continue
            hasTailscale = true
            val tag = endpoint.optString("tag").ifEmpty { "endpoint-$index" }
            val sshServer = endpoint.opt("ssh_server")
            val sshEnabled = when (sshServer) {
                is JSONObject -> sshServer.optBoolean("enabled", false)
                is Boolean -> sshServer
                else -> false
            }
            if (sshEnabled) {
                RustCore.dispatchLog(
                    3,
                    "rust-core: tailscale endpoint '$tag' 启用了 ssh_server：" +
                        "Rust Tailscale 后端不支持，启动将显式报错（配置未剥改）",
                )
            }
            if (endpoint.optString("taildrop_directory").isNotEmpty()) {
                RustCore.dispatchLog(
                    3,
                    "rust-core: tailscale endpoint '$tag' 配置了 taildrop_directory：" +
                        "Rust Tailscale 后端不支持，启动将显式报错（配置未剥改）",
                )
            }
            val stateDirectory = endpoint.optString("state_directory")
            if (stateDirectory.isEmpty() || !File(stateDirectory).isAbsolute) {
                val base = runCatching { Application.application.noBackupFilesDir }
                    .getOrNull()
                if (base == null) {
                    RustCore.dispatchLog(
                        2,
                        "rust-core: tailscale endpoint '$tag' 的 state_directory " +
                            "需要注入私有目录，但 Application 不可用，未注入",
                    )
                } else {
                    // Relative value: keep its cleaned subpath
                    // (dropping "."/".." segments so it cannot
                    // escape the private base); missing/empty
                    // or fully-cleaned-away: fall back to the
                    // sanitized tag, one identity per endpoint.
                    val child = sanitizeRelativePath(stateDirectory)
                        .ifEmpty { sanitizePathSegment(tag) }
                    val directory = File(File(base, "tailscale-rust"), child)
                    // Injecting the path string alone left the
                    // kernel to fail on a missing directory (or
                    // create it with a mode it then rejects):
                    // create both levels here, private 0700,
                    // and fail the start with the exact level
                    // and errno instead of a bare kernel
                    // storage error.
                    ensureTailscaleStateDirectory(tag, base, directory)
                    endpoint.put("state_directory", directory.absolutePath)
                    changed = true
                    RustCore.dispatchLog(
                        4,
                        "rust-core: tailscale endpoint '$tag' state_directory " +
                            "运行时注入 ${directory.absolutePath}（保存的配置未修改）",
                    )
                }
            }
        }
        return RuntimeConfig(
            if (changed) root.toString() else content,
            wantsTun,
            experimental.optJSONObject("clash_api")?.optString("external_controller").orEmpty(),
            RustCore.logLevel(root.optJSONObject("log")?.optString("level").orEmpty()),
            hasTailscale,
        )
    }

    /**
     * Create every level of the injected state_directory
     * below [base] (the `tailscale-rust` root, any cleaned
     * relative intermediate levels, and the endpoint leaf),
     * chmod each 0700, and verify it is a directory. Any
     * failure aborts the start: the log and the thrown
     * message name the path category, the path, and the
     * errno (when the OS reported one) so the failure is
     * diagnosable without guessing which level broke.
     */
    private fun ensureTailscaleStateDirectory(tag: String, base: File, directory: File) {
        val levels = mutableListOf<File>()
        var cursor: File? = directory
        while (cursor != null && cursor != base) {
            levels += cursor
            cursor = cursor.parentFile
        }
        levels.reverse()
        for ((index, level) in levels.withIndex()) {
            val category = when {
                index == 0 -> "tailscale-rust 根目录"
                level == directory -> "endpoint 状态目录"
                else -> "状态目录中间层"
            }
            fun fail(reason: String, errno: Int? = null): Nothing {
                val errnoText = errno?.let { "，errno=$it（${Os.strerror(it)}）" }.orEmpty()
                val message = "tailscale endpoint '$tag' 的 state_directory " +
                    "$category 不可用：$reason（路径 ${level.absolutePath}$errnoText），" +
                    "身份状态无法保存，已停止启动"
                RustCore.dispatchLog(2, "rust-core: $message")
                throw IllegalStateException(message)
            }
            if (!level.isDirectory) {
                if (level.exists()) {
                    fail("路径已存在但不是目录")
                }
                level.mkdirs()
                if (!level.isDirectory) {
                    // mkdirs() reports no errno; a direct
                    // mkdir either creates it or surfaces
                    // the real errno (EACCES/ENOSPC/EROFS...).
                    try {
                        Os.mkdir(level.absolutePath, OsConstants.S_IRWXU)
                    } catch (error: ErrnoException) {
                        if (!level.isDirectory) {
                            fail("创建目录失败", error.errno)
                        }
                    }
                    if (!level.isDirectory) {
                        fail("创建目录失败")
                    }
                }
            }
            try {
                Os.chmod(level.absolutePath, OsConstants.S_IRWXU)
            } catch (error: ErrnoException) {
                fail("设置 0700 私有权限失败", error.errno)
            }
            if (!level.isDirectory) {
                fail("校验失败：不是目录")
            }
        }
    }

    /** One path segment safe to use as a directory name. */
    private fun sanitizePathSegment(segment: String): String =
        segment.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .takeIf { it.isNotEmpty() && it != "." && it != ".." }
            ?: "default"

    /**
     * Cleaned relative subpath: "."/".." and empty segments
     * dropped, each remaining segment sanitized, so the
     * result can never escape its private base directory.
     * Empty when nothing usable remains.
     */
    private fun sanitizeRelativePath(path: String): String =
        path.split('/')
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .joinToString("/") { sanitizePathSegment(it) }

    private fun mergePackages(inbound: JSONObject, key: String, packages: List<String>): List<String> {
        val existing = inbound.optJSONArray(key)?.let { array ->
            (0 until array.length()).map { array.optString(it) }
        }.orEmpty()
        return (existing + packages).distinct()
    }

    fun closeService() = synchronized(startLock) {
        // Serialized with start/reload/close on startLock: a forced
        // teardown's closing thread and the orphan-closer thread
        // can both land here, and nativeDestroy must never free
        // the handle while another thread is inside nativeStop.
        if (closed.get() || !stopState.claimStop()) return@synchronized
        cancelSamples()
        runCatching { RustCore.dispatchLog(4, "rust-core: stopping service") }
        val currentHandle = handle
        running = false
        startedAtSeconds = 0L
        if (currentHandle != 0L && !closed.get()) {
            // E7: stop reports bounded-wait teardown timeouts
            // as an error; the service is stopped either way,
            // so log it and let teardown continue to destroy.
            // A successful stop result also carries the kernel
            // generation: capture it so the teardown STOPPED
            // report stays tagged even if start/status never
            // yielded one. On error the previously captured
            // generation is kept for that report.
            runCatching { SingBoxNative.nativeStop(currentHandle) }
                .onSuccess { kernelGenerationTracker.noteFromStop(it) }
                .onFailure { Log.w(TAG, "nativeStop reported incomplete teardown", it) }
        }
        notifyStopped()
    }

    fun close() = synchronized(startLock) {
        if (!closed.compareAndSet(false, true)) return@synchronized
        // Invalidate queued/retried interface pushes and stop
        // the retry scheduler: nothing may land on a handle
        // that is about to be destroyed (or a successor's).
        interfaceGeneration.incrementAndGet()
        cancelSamples()
        probeExecutor.shutdownNow()
        interfaceRetryExecutor.shutdownNow()
        runCatching { platform.closeDefaultInterfaceMonitor(interfaceListener) }
        val currentHandle = handle
        handle = 0L
        running = false
        startedAtSeconds = 0L
        if (RustCore.activeServer === this) RustCore.activeServer = null
        if (currentHandle != 0L) {
            // nativeDestroy stops first; safe after closeService.
            runCatching { SingBoxNative.nativeDestroy(currentHandle) }
                .onFailure { Log.w(TAG, "nativeDestroy failed", it) }
        }
        notifyStopped()
    }

    /** Device idle pause/wake: no Rust JNI surface; explicit no-op. */
    fun pause() {
        Log.d(TAG, "pause: Rust 测试包无 pause/wake JNI，忽略（服务继续运行）")
    }

    fun wake() {
        Log.d(TAG, "wake: Rust 测试包无 pause/wake JNI，忽略")
    }

    fun setError(message: String) {
        Log.e(TAG, message)
        RustCore.dispatchLog(2, message)
    }

    /** Whether the running config uses wifi_ssid/wifi_bssid conditions. */
    fun needWIFIState(): Boolean {
        val current = config ?: return false
        return current.contains("\"wifi_ssid\"") || current.contains("\"wifi_bssid\"")
    }

    internal fun noteClashMode(mode: String) {
        clashMode = mode
    }

    internal fun currentClashMode(): String = clashMode

    // --------------------------------------------------------------
    // Dashboard/runtime queries used directly by the UI layer
    // --------------------------------------------------------------

    /** Runtime provider state in the shape BoxNodeSubscriptions reads. */
    fun listUIProviders(): String {
        val currentHandle = requireRunningHandle()
        val providers = JSONArray(SingBoxNative.nativeProviders(currentHandle))
        val outboundsByTag = runCatching {
            val outbounds = JSONArray(SingBoxNative.nativeOutbounds(currentHandle))
            (0 until outbounds.length()).associate { index ->
                val item = outbounds.getJSONObject(index)
                item.optString("tag") to item.optString("type")
            }
        }.getOrDefault(emptyMap())
        val result = JSONArray()
        for (index in 0 until providers.length()) {
            val provider = providers.getJSONObject(index)
            val nodes = provider.optJSONArray("nodes") ?: JSONArray()
            val nodeEntries = JSONArray()
            for (nodeIndex in 0 until nodes.length()) {
                val nodeTag = nodes.optString(nodeIndex)
                nodeEntries.put(
                    JSONObject()
                        .put("tag", nodeTag)
                        .put("type", outboundsByTag[nodeTag] ?: ""),
                )
            }
            val subscription = provider.optJSONObject("subscription")
            result.put(
                JSONObject()
                    .put("tag", provider.optString("tag"))
                    .put("type", provider.optString("type"))
                    .put("nodes", nodeEntries)
                    .put("nodeCount", nodes.length())
                    .put("updatedAt", provider.optLong("updated_at", 0) * 1000)
                    .put("canUpdate", provider.optString("type") == "remote")
                    .put("hasSubscriptionInfo", subscription != null)
                    .put("upload", subscription?.optLong("upload", 0) ?: 0)
                    .put("download", subscription?.optLong("download", 0) ?: 0)
                    .put("total", subscription?.optLong("total", 0) ?: 0)
                    .put("expire", subscription?.optLong("expire", 0) ?: 0),
            )
        }
        return JSONObject().put("providers", result).toString()
    }

    fun updateUIProvider(tag: String) {
        SingBoxNative.nativeRefreshProvider(requireRunningHandle(), tag)
    }

    fun newUIRuleSetUpdateTask(tag: String): UIRuleSetUpdateTask {
        val currentHandle = requireRunningHandle()
        return object : UIRuleSetUpdateTask {
            @Volatile
            private var closedTask = false

            override fun run() {
                if (closedTask) throw IllegalStateException("rule set update cancelled")
                SingBoxNative.nativeRefreshRuleSet(currentHandle, tag)
            }

            override fun close() {
                // The native refresh is one blocking call with no
                // cancellation surface; close only prevents a run
                // that has not started yet.
                closedTask = true
            }

            override fun join() {}
        }
    }

    /**
     * WARP registration while the service is running: the task
     * is created against this service (hub
     * ui.serviceWarpTaskCreate) so registration traffic is
     * routed through the running outbounds. Previously this was
     * an unsupported stub, so registering with the VPN on always
     * failed; the stopped path uses Libbox.newUIWARPRegistrationTask.
     */
    fun newUIWARPRegistrationTask(): UIWARPRegistrationTask =
        Libbox.warpRegistrationTask(
            SingBoxNative.nativeUiServiceWarpTaskCreate(requireRunningHandle()),
        )

    // Diagnostics run against the running kernel via the hub
    // ui.* methods; request JSON is forwarded verbatim (the
    // kernel validates {target,...} / {domain,...}) and the
    // kernel's JSON string result is returned as-is. Blocking:
    // callers already run these on IO threads.
    fun testUIRouteMatch(request: String): String =
        SingBoxNative.nativeUiTestRouteMatch(requireRunningHandle(), request)

    fun probeUIEndpoint(request: String): String =
        SingBoxNative.nativeUiProbeEndpoint(requireRunningHandle(), request)

    fun queryUIDNS(request: String): String =
        SingBoxNative.nativeUiQueryDns(requireRunningHandle(), request)

    fun clearUIDNSCache() {
        // Real clear: the kernel DNS cache via ui.clearDnsCache.
        // Throws when the service is not running instead of the
        // old fake success (empty platform callback only). The
        // platform callback afterwards is best-effort host-side
        // cleanup; Android exposes no system DNS-cache clear, so
        // it must not gate the kernel result.
        SingBoxNative.nativeUiClearDnsCache(requireRunningHandle())
        runCatching { platform.clearDNSCache() }
            .onFailure { Log.w(TAG, "platform clearDNSCache failed", it) }
    }

    /** Standalone client serviceReload: BoxService re-reads the profile. */
    internal fun reloadFromHandler() {
        handler.serviceReload()
    }

    internal fun stopFromHandler() {
        handler.serviceStop()
    }

    /** Kernel memory stats JSON, or null when not running. */
    fun memoryStats(): String? {
        val currentHandle = handle
        if (currentHandle == 0L || !running) return null
        return runCatching { SingBoxNative.nativeMemoryStats(currentHandle) }.getOrNull()
    }

    internal fun trimMemory(level: Int) = synchronized(startLock) {
        if (closed.get() || !running || handle == 0L || RustCore.activeServer !== this) return@synchronized
        SingBoxNative.nativeTrimMemory(handle, level)
    }

    /** Clear releasable kernel caches; JSON result or null when not running. */
    fun clearMemoryCaches(): String? {
        val currentHandle = handle
        if (currentHandle == 0L || !running) return null
        return runCatching { SingBoxNative.nativeClearMemoryCaches(currentHandle) }.getOrNull()
    }

    internal fun requireRunningHandle(): Long {
        val currentHandle = handle
        check(currentHandle != 0L && running) { "service is not started" }
        return currentHandle
    }

    companion object {
        private const val TAG = "CommandServer"
        private const val TAILSCALE_BACKEND_ENV = "SING_BOX_TAILSCALE_BACKEND"
    }
}


// Confined to CommandServer.startLock. Destruction has separate ownership:
// a failed nativeStop still requires a nativeDestroy.
internal class StopState {
    private var stop = false
    private var event = false
    fun begin() {
        stop = false
        event = false
    }

    fun claimStop(): Boolean = (!stop).also { stop = true }
    fun claimEvent(): Boolean = (!event).also { event = true }
}

internal class SnapshotBusy : IllegalStateException("snapshot temporarily unavailable")

/** One window per successful start/reload, including same-handle reloads. */
internal class ConnectionWindow(
    private val clock: () -> Long = System::nanoTime,
    private val load: () -> String,
) {
    private var last: String? = null
    private var sampledAt = 0L
    private var sampledVersion = 0L
    private val revision = AtomicLong()

    @Synchronized
    fun read(fresh: Boolean = false): String {
        val now = clock()
        val version = revision.get()
        last?.let {
            if (!fresh && sampledVersion == version && now - sampledAt in 0L until 100_000_000L) return it
        }
        val raw = load()
        if (revision.get() != version) throw SnapshotBusy()
        // Oversize tables are still delivered but never pinned between ticks.
        last = raw.takeIf { it.length <= 1_048_576 }
        sampledAt = now
        sampledVersion = version
        return raw
    }

    fun invalidate() {
        // A close must not queue behind a stalled native table read.
        revision.incrementAndGet()
    }
}
