package io.nekohasekai.sfa.flutter

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.PowerManager
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.Application
import com.sbr.box.R
import io.nekohasekai.sfa.bg.BoxService
import io.nekohasekai.sfa.bg.ServiceConnection
import io.nekohasekai.sfa.bg.ServiceNotification
import io.nekohasekai.sfa.constant.Action
import io.nekohasekai.sfa.constant.Alert
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.flutter.ipc.IpcPayload
import io.nekohasekai.sfa.utils.AppLifecycleObserver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.File
import java.util.UUID

/** Native state and transactions belong to the service process, never to the Flutter PID. */
internal class BoxHost(
    context: Context,
    waitForUiAttach: Boolean = false,
    private val requestUi: suspend (String, Any?) -> Any?,
) : ContextWrapper(context), LifecycleOwner, ViewModelStoreOwner, ServiceConnection.Callback, Closeable {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
    override val viewModelStore = ViewModelStore()
    val serviceStatus = MutableStateFlow(Status.Stopped)
    /** Generation owning [serviceStatus]; -1 before first callback. */
    private val serviceGeneration = MutableStateFlow(-1L)
    private val connection = ServiceConnection(this, this)
    private val connected = CompletableDeferred<Unit>()
    private val foregroundKey = UUID.randomUUID().toString()
    private val uiAttached = CompletableDeferred<Unit>().apply { if (!waitForUiAttach) complete(Unit) }
    private var intentState: BoxIntentState.State? = null
    private var intentStateToken: String? = null
    private val startResult = ServiceStartResult()
    private var startJob: Job? = null
    private var startWatchdogJob: Job? = null
    private var permissionJob: Job? = null
    private var serviceLaunched = false
    private var recoveryJob: Job? = null
    private var recoveryAttempts = 0
    // Start tapped while Stopping (e.g. switching back right
    // after a revoke): queued and run once teardown settles
    // Stopped, instead of being dropped with a toast so the
    // user has to tap again into a half-torn-down service.
    // Explicit stop / host close cancels the queued intent.
    @Volatile
    private var pendingStartAfterStop = false
    // Newest core generation whose status/alert was accepted.
    // ServiceConnection already drops older generations; this
    // is the second line so a late alert cannot failStart a
    // newer generation. -1 until the first callback; reset is
    // unnecessary across :core restarts because the death
    // Stopped carries the old generation and the next
    // connection's initial status is accepted by
    // ServiceConnection -- mirror that by accepting a
    // generation drop only right after a core-death Stopped.
    @Volatile private var lastStatusGeneration = -1L
    @Volatile private var coreDiedAwaitingNewGeneration = false
    private var recoveryWindowStartMs = 0L
    private var closing = false
    private var closeInitiated = false
    private var preparingExit = false
    var reportError: (String) -> Unit = {}
    var notifyIntent: () -> Unit = {}
    var prepareBridgeExit: suspend () -> Unit = {}
    var closeBridge: () -> Unit = {}
    var resumeBridge: () -> Unit = {}
    var onClosed: () -> Unit = {}
    private val closeCompleted = CompletableDeferred<Unit>()

    init {
        registry.currentState = Lifecycle.State.CREATED
    }

    // Retryable initialization: a single connect timeout or setup
    // failure must not poison this host forever (the old single
    // Deferred rethrew the same failure on every later start tap).
    // A failed attempt is dropped so the next initialize() call --
    // e.g. the next start tap -- runs a fresh attempt that rebinds.
    private var initialization: Deferred<Unit>? = null
    private var initializationAttempted = false

    private fun startInitialization(): Deferred<Unit> = lifecycleScope.async {
        uiAttached.await()
        withContext(Dispatchers.IO) {
            Settings.dataStore.initialize()
            Application.application.setupLibbox()
        }
        // First attempt binds; a retry after a timeout/failure must
        // rebind cleanly, because bindService() itself gives no
        // failure callback here (a refused/dead binding would
        // otherwise wait on a callback that never arrives).
        if (initializationAttempted) connection.reconnect() else connection.connect()
        initializationAttempted = true
        try {
            withTimeout(15_000) { connected.await() }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            throw IllegalStateException("服务连接超时，请重试", timeout)
        }
    }

    suspend fun initialize() {
        val attempt = synchronized(this) {
            initialization?.takeIf { !it.isCancelled }
                ?: startInitialization().also { initialization = it }
        }
        try {
            attempt.await()
        } catch (error: Throwable) {
            // Only drop the cached attempt if it actually failed; if
            // this caller was cancelled while the attempt is still
            // running, keep it for the next caller.
            if (attempt.isCancelled) {
                synchronized(this) { if (initialization === attempt) initialization = null }
            }
            throw error
        }
    }

    suspend fun awaitUiAttach() = uiAttached.await()

    suspend fun attachIntentState(token: String) {
        if (intentStateToken == token) return
        check(intentStateToken == null) { "The UI changed its Activity identity" }
        try {
            intentAttachMutex.withLock {
                check(!closeInitiated) { "The native UI host is closing" }
                // A recreated Activity may attach before the previous engine has
                // finished recovery. Serialize their state handover for this token.
                intentHosts[token]?.takeIf { it !== this }?.let { previous ->
                    previous.close()
                    previous.awaitClosed()
                }
                val state = BoxIntentState.attach(this, token)
                check(!closeInitiated) { "The native UI host is closing" }
                intentState = state
                intentStateToken = token
                intentHosts[token] = this
                uiAttached.complete(Unit)
            }
        } catch (error: Exception) {
            uiAttached.completeExceptionally(error)
            throw error
        }
    }

    fun updateForeground(visible: Boolean) {
        if (closing || closeInitiated) return
        if (visible) {
            preparingExit = false
            resumeBridge()
            reconcileServiceState()
        }
        AppLifecycleObserver.updateUiForeground(foregroundKey, visible)
        registry.currentState = if (visible) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
    }

    suspend fun handleIntent(intent: Intent) {
        uiAttached.await()
        val state = intentState ?: error("The UI has not attached its Activity state")
        var share: Intent? = null
        val value = if (intent.action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) {
            val token = UUID.randomUUID().toString()
            share = IpcPayload.sanitizeIntent(intent)
            "sbr-share:$token"
        } else {
            val uri = intent.data ?: return
            if (intent.action == Action.OPEN_URL) {
                lifecycleScope.launch {
                    runCatching { openActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        .onFailure { reportError(it.message.orEmpty()) }
                }
                return
            }
            uri.toString()
        }
        try {
            state.enqueue(value, share)
        } finally {
            notifyIntent()
        }
    }

    suspend fun takeIntent(): Map<String, String>? = intentState?.takeIntent()?.toWire()
    suspend fun completeIntent(id: String) { intentState?.completeIntent(id) }
    suspend fun recoverIntents() { intentState?.requeueUnacknowledged() }
    suspend fun discardIntentState() { intentState?.discard() }
    fun discardShare(token: String) { intentState?.shares?.remove(token) }


    suspend fun openActivity(intent: Intent) {
        requestUi("activity.start", IpcPayload.marshalIntent(intent))
    }

    fun isIgnoringBatteryOptimizations(): Boolean {
        val power = getSystemService(PowerManager::class.java) ?: return false
        return power.isIgnoringBatteryOptimizations(packageName)
    }

    suspend fun requestIgnoreBatteryOptimization(): Boolean {
        if (isIgnoringBatteryOptimizations()) return true
        withContext(Dispatchers.Main) { requestUi("permission.battery", null) }
        return isIgnoringBatteryOptimizations()
    }

    suspend fun pickDocument(saveName: String? = null, mimeType: String = "*/*"): Uri? =
        (requestUi("document.pick", mapOf("name" to saveName, "mimeType" to mimeType)) as? String)?.let(Uri::parse)

    suspend fun readClipboard(previousStamp: Long): Map<*, *>? =
        requestUi("clipboard.read", previousStamp) as? Map<*, *>

    suspend fun requestShizukuPermission(): Boolean = requestUi("permission.shizuku", null) == true

    fun documentName(uri: Uri, fallback: String = "Profile.json"): String {
        require(uri.scheme == "content" || uri.scheme == "file") { "Unsupported document URL" }
        val name = if (uri.scheme == "content") {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } else uri.lastPathSegment
        return name ?: fallback
    }

    fun readDocument(uri: Uri): Pair<String, ByteArray> = documentName(uri) to
        (contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Unable to read document"))

    /**
     * Permission prompts go through the UI bridge and await an
     * ActivityResult. If that result never arrives (Activity recreated,
     * launcher result lost), an unbounded await wedges startJob forever
     * and the start guard then silently swallows every later tap.
     * Bound the wait; null means "timed out", distinct from a denial.
     */
    private suspend fun requestPermission(method: String, arg: Any?): Any? =
        withTimeoutOrNull(PERMISSION_TIMEOUT_MS) {
            withContext(Dispatchers.Main) { requestUi(method, arg) }
        }

    private fun hasLocationPermission(): Boolean {
        fun granted(permission: String) =
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
        // Mirrors BoxService.wifiLocationBlockReason: foreground
        // fine/coarse is enough to start on Android 10+; below that
        // SSID/BSSID reads need fine location.
        return if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            granted(Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            granted(Manifest.permission.ACCESS_FINE_LOCATION) ||
                granted(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    /**
     * Best-effort pre-start check for Wi-Fi rules so location can be
     * requested before the service launches, instead of the old
     * start -> alert -> stop -> prompt -> restart cycle. The core's
     * needWIFIState() check after start remains the authority (it also
     * covers the running config); a read failure here must not
     * block the start.
     */
    private suspend fun configNeedsWifiState(): Boolean = try {
        val profile = ProfileManager.get(Settings.selectedProfile)
        if (profile == null) {
            false
        } else {
            val content = File(profile.typed.path).readText()
            content.contains("\"wifi_ssid\"") || content.contains("\"wifi_bssid\"")
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w("BoxHost", "Unable to pre-check Wi-Fi rules for location permission", error)
        false
    }

    /**
     * State reconciliation on returning to foreground: screen-off
     * power management can kill/freeze the service while the VPN
     * icon (TUN fd) or startedByUser survives, leaving a fake-alive
     * state where the UI says disconnected but routes are captured.
     * If the user had it running and the real service is Stopped,
     * restart it automatically (silently, no toast); if it is Started but
     * foreground promotion failed, surface that instead of hiding it.
     */
    private fun reconcileServiceState() {
        if (closing || closeInitiated) return
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                initialize()
                Settings.dataStore.initialize()
                val refreshed = io.nekohasekai.sfa.bg.CoreStateMirror.refreshBlocking()
                // A failed refresh against a dead/unbound binder
                // means :core is gone; the mirror was invalidated
                // by markCoreDead, but never trust a stale Started
                // when IPC cannot confirm it.
                val real = if (refreshed) {
                    BoxService.currentStatus
                } else if (!io.nekohasekai.libbox.CoreIpcClient.isBound) {
                    Status.Stopped
                } else {
                    BoxService.currentStatus
                }
                if (real == Status.Started && !BoxService.foregroundPromoted) {
                    withContext(Dispatchers.Main) {
                        reportError("前台服务提升失败，息屏可能被系统停止：${BoxService.foregroundError ?: "未知原因"}。请在系统设置中将电池设为不受限制")
                    }
                }
                if (Settings.startedByUser &&
                    real == Status.Stopped &&
                    serviceStatus.value != Status.Stopping &&
                    startJob?.isActive != true
                ) {
                    // Reverse fake-alive: switch still showed
                    // Started over a dead :core. The old guard
                    // required the UI to already be Stopped, so
                    // it only flipped the switch and waited for
                    // the next foreground to recover. Settle to
                    // Stopped and recover in the same pass.
                    withContext(Dispatchers.Main) {
                        if (serviceStatus.value != Status.Stopped) {
                            serviceStatus.value = Status.Stopped
                        }
                        scheduleRecovery("foreground reconcile")
                    }
                } else if (real != serviceStatus.value &&
                    serviceStatus.value !in setOf(Status.Starting, Status.Stopping)
                ) {
                    // UI drifted from the real service (e.g. host
                    // recreated after process death): trust reality.
                    serviceStatus.value = real
                }
            }.onFailure { Log.w("BoxHost", "Service state reconcile failed", it) }
        }
    }

    /**
     * :core died while bound (binder death recipient). The
     * switch already flipped to Stopped; if the user had it
     * running, pull it back up with backoff instead of leaving
     * a dead tunnel until the next manual toggle.
     */
    override fun onCoreProcessDied() {
        coreDiedAwaitingNewGeneration = true
        if (closing || closeInitiated) return
        Log.w("BoxHost", "Core process died; last exit: ${lastCoreExitReason()}")
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                Settings.dataStore.initialize()
                Settings.dataStore.refresh()
                if (Settings.startedByUser) {
                    withContext(Dispatchers.Main) { scheduleRecovery("binder death") }
                }
            }.onFailure { Log.w("BoxHost", "Core-death recovery check failed", it) }
        }
    }

    /** Why the previous :core process exited (kill vs crash). */
    private fun lastCoreExitReason(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "unknown (pre-Android 11)"
        return runCatching {
            val manager = getSystemService(android.app.ActivityManager::class.java)
            val info = manager?.getHistoricalProcessExitReasons(packageName, 0, 10)
                ?.firstOrNull { it.processName.endsWith(":core") }
                ?: return "no :core exit record"
            "reason=${info.reason} status=${info.status} " +
                "importance=${info.importance} description=${info.description}"
        }.getOrElse { "exit-reason query failed: ${it.message}" }
    }

    /**
     * Backoff recovery shared by binder death and foreground
     * reconcile: 2/5/15/30/60s, at most 5 attempts per
     * 10-minute window, reset on Started. Exhaustion is
     * surfaced explicitly and clears startedByUser so every
     * later foreground does not retry a hopeless start.
     */
    private fun scheduleRecovery(source: String) {
        if (closing || closeInitiated) return
        if (recoveryJob?.isActive == true || startJob?.isActive == true) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - recoveryWindowStartMs > 10 * 60 * 1000L) {
            recoveryWindowStartMs = now
            recoveryAttempts = 0
        }
        if (recoveryAttempts >= 5) {
            Settings.startedByUser = false
            reportError("服务被系统停止且自动恢复多次失败，已停止重试。请手动重新连接；若反复出现，请检查电池不受限制与深度睡眠设置")
            return
        }
        val delayMs = longArrayOf(2_000, 5_000, 15_000, 30_000, 60_000)[recoveryAttempts]
        recoveryAttempts++
        Log.w("BoxHost", "Scheduling recovery #$recoveryAttempts in ${delayMs}ms ($source)")
        recoveryJob = lifecycleScope.launch {
            delay(delayMs)
            if (closing || closeInitiated) return@launch
            if (serviceStatus.value == Status.Stopped && Settings.startedByUser) {
                startService()
            }
        }
    }

    fun startService() {
        if (closing) return
        // Queue before the in-flight guard: a tap during
        // Stopping is a start intent for after teardown, even
        // if the previous start/permission job has not wound
        // down yet (runPendingStart joins them first).
        if (serviceStatus.value == Status.Stopping) {
            pendingStartAfterStop = true
            reportError("服务正在停止，停止完成后将自动启动")
            return
        }
        // Transition taps must not be silently swallowed: say why
        // nothing happened instead of looking like a dead button.
        if (startJob?.isActive == true || permissionJob?.isActive == true) {
            reportError("正在处理上一次启动（等待授权或初始化），请稍候")
            return
        }
        when (serviceStatus.value) {
            Status.Stopped -> Unit
            Status.Starting -> { reportError("服务正在启动，请稍候"); return }
            Status.Stopping -> { pendingStartAfterStop = true; return }
            Status.Started -> return
        }
        // Immediate feedback: the power button must react on tap, before
        // any permission prompt or service hand-off. failStart() resets
        // this to Stopped (and reports the error) on every failure path.
        serviceStatus.value = Status.Starting
        // DB/Settings reads run on IO; only the permission prompts
        // (ActivityResult launchers) hop back to Main.
        startJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                initialize()
                require(Settings.selectedProfile != -1L) { getString(R.string.error_empty_configuration) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    Settings.dynamicNotification && !ServiceNotification.checkPermission()
                ) {
                    // Ask on every attempt: a previous denial must not make
                    // later taps fail without ever showing the prompt again.
                    requestPermission("permission.notification", null)
                    if (!ServiceNotification.checkPermission()) {
                        // Notifications off (areNotificationsEnabled) is
                        // not a start blocker: degrade to no dynamic
                        // speed notification and keep starting. This
                        // also covers the user turning notifications
                        // off in system settings, which re-asking for
                        // the runtime permission cannot undo.
                        reportError("通知已关闭：服务照常启动，但不显示实时速度通知")
                    }
                }
                // Request location before launching when the config has
                // Wi-Fi rules, instead of start -> alert -> stop ->
                // prompt -> restart. Denial fails here with the same
                // message the service alert would have produced.
                if (!hasLocationPermission() && configNeedsWifiState()) {
                    val granted = requestPermission("permission.location", null)
                    if (granted == null) {
                        failStart("定位权限申请超时，请重试")
                        return@launch
                    }
                    if (!hasLocationPermission()) {
                        failStart("需要定位权限（Wi-Fi 规则读取 SSID/BSSID）：请允许位置信息，后台读取需在系统设置中选择「始终允许」")
                        return@launch
                    }
                }
                // Android 17 local-network permission: without
                // the runtime grant, this app's re-originated
                // direct sockets to LAN addresses are blocked
                // by the system (public destinations fine).
                // Denial degrades LAN direct only; keep starting
                // and say so, like the notification permission.
                if (Build.VERSION.SDK_INT >= 37 &&
                    ContextCompat.checkSelfPermission(
                        this@BoxHost,
                        Manifest.permission.ACCESS_LOCAL_NETWORK,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermission("permission.local_network", null)
                    if (ContextCompat.checkSelfPermission(
                            this@BoxHost,
                            Manifest.permission.ACCESS_LOCAL_NETWORK,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        reportError("本地网络权限未允许：服务照常启动，但直连局域网设备会失败，可在系统设置中允许")
                    }
                }
                withContext(Dispatchers.IO) { Settings.rebuildServiceMode() }
                if (Settings.serviceMode == ServiceMode.VPN) {
                    val permission = VpnService.prepare(this@BoxHost)
                    if (permission != null) {
                        val granted = requestPermission(
                            "permission.vpn", IpcPayload.marshalIntent(permission),
                        )
                        if (granted == null) {
                            failStart("VPN 权限申请超时，请重试")
                            return@launch
                        }
                        if (granted != true) {
                            failStart(getString(R.string.error_missing_vpn_permission))
                            return@launch
                        }
                    }
                }
                serviceLaunched = true
                ContextCompat.startForegroundService(this@BoxHost, BoxService.startIntent(this@BoxHost))
                Settings.startedByUser = true
                // Keep-alive guidance: without a battery-optimization
                // exemption Samsung freezes the service screen-off.
                // Guide once on first start; the settings page keeps
                // a permanent entry with live status.
                if (!isIgnoringBatteryOptimizations()) {
                    if (!Settings.batteryGuideShown) {
                        Settings.batteryGuideShown = true
                        // Do not jump to the system battery page in
                        // the middle of starting: it looks exactly
                        // like the app flashed away to the desktop.
                        // Guide to the settings entry instead; the
                        // user opens the system page from there.
                        reportError("息屏保活需要忽略电池优化：请到 系统设置>忽略电池优化 中开启；三星还需在 设置>电池 中将本应用设为不受限制并关闭深度睡眠")
                    } else {
                        reportError("电池优化未豁免，息屏可能被系统停止：可在 系统设置>忽略电池优化 中开启，三星另设电池为不受限制")
                    }
                }
                // Second-layer watchdog (the service has its own 180s
                // one). A slow first start downloading providers/
                // rule-sets is legitimate: warn at 60s without stopping,
                // and only fail after the service watchdog's bound if no
                // Started/alert callback ever arrives, instead of
                // sitting in Starting forever or killing a slow start.
                startWatchdogJob?.cancel()
                startWatchdogJob = lifecycleScope.launch {
                    delay(60_000)
                    if (serviceStatus.value == Status.Starting) {
                        reportError("启动较慢，仍在等待订阅/规则集或 DNS，请稍候")
                    }
                    delay(135_000)
                    if (serviceStatus.value == Status.Starting) {
                        BoxService.stop()
                        failStart("启动超时：服务无响应，可能卡在订阅/规则集下载或 DNS，请检查网络后重试")
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                if (!serviceLaunched && serviceStatus.value == Status.Starting) {
                    serviceStatus.value = Status.Stopped
                }
                throw cancelled
            } catch (error: Throwable) {
                // Throwable, not Exception: a native-library load failure
                // (UnsatisfiedLinkError / NoClassDefFoundError) must also
                // surface as a start error instead of crashing silently.
                failStart(error.message ?: error.toString())
            }
        }
    }

    /** Run a start queued during Stopping, once settled. */
    private fun runPendingStart() {
        if (!pendingStartAfterStop || closing || closeInitiated) return
        // Status callbacks arrive on a binder thread; the start
        // path (permission prompts, status flips) belongs on
        // the main thread. Join the previous start/permission
        // jobs so their in-flight guard cannot swallow this
        // intent either; an explicit stop in the meantime
        // clears the flag and cancels the queued start.
        lifecycleScope.launch {
            startJob?.join()
            permissionJob?.join()
            if (!pendingStartAfterStop || closing || closeInitiated) return@launch
            if (serviceStatus.value != Status.Stopped) return@launch
            pendingStartAfterStop = false
            startService()
        }
    }

    fun stopService() {
        pendingStartAfterStop = false
        Settings.startedByUser = false
        recoveryJob?.cancel()
        recoveryJob = null
        recoveryAttempts = 0
        if (serviceStatus.value == Status.Stopping) {
            reportError("服务正在停止，请稍候")
        }
        val wasLaunched = serviceLaunched
        startWatchdogJob?.cancel()
        startJob?.cancel()
        permissionJob?.cancel()
        startResult.failed(IllegalStateException("Service start cancelled"))
        // Immediate feedback on tap. If the foreground service was never
        // launched (still waiting on a permission), no status callback
        // will arrive, so settle straight back to Stopped instead of
        // being stuck in Stopping.
        serviceStatus.value = when {
            serviceStatus.value == Status.Started -> Status.Stopping
            serviceStatus.value == Status.Starting && wasLaunched -> Status.Stopping
            serviceStatus.value == Status.Starting -> Status.Stopped
            else -> serviceStatus.value
        }
        BoxService.stop()
    }

    /**
     * Wait for a stop to settle. Teardown is serialized behind
     * any blocked native start/reload, so it can legitimately
     * take longer than the old forced-teardown bound; wait on
     * that scale instead of erroring mid-transition. Returns
     * true if a newer generation is already starting/started
     * (a restart queued in the core by another surface): it
     * re-reads the profile when its body executes, so it
     * already applies the new configuration and no second
     * start must be issued -- Stopped may never be published
     * between Stopping(old) and Starting(new).
     */
    private suspend fun awaitStoppedOrRestarted(generationAtStop: Long): Boolean {
        withTimeout(60_000) {
            serviceStatus.first {
                it == Status.Stopped ||
                    (serviceGeneration.value > generationAtStop &&
                        (it == Status.Starting || it == Status.Started))
            }
        }
        return serviceGeneration.value > generationAtStop &&
            serviceStatus.value in setOf(Status.Starting, Status.Started)
    }

    suspend fun applyProfile(restart: Boolean = false, recover: Boolean = false) {
        initialize()
        Settings.dataStore.initialize()
        if (!recover && serviceStatus.value in setOf(Status.Starting, Status.Stopping)) {
            withTimeout(60_000) { serviceStatus.first { it == Status.Started || it == Status.Stopped } }
        }
        if (serviceStatus.value != Status.Started && !recover) return
        if (Settings.selectedProfile == -1L) {
            val generationAtStop = lastStatusGeneration
            stopService()
            awaitStoppedOrRestarted(generationAtStop)
            return
        }
        if (!restart && !recover && serviceStatus.value == Status.Started && Settings.detectServiceMode() == Settings.serviceMode) {
            withContext(Dispatchers.IO) { Libbox.newStandaloneCommandClient().serviceReload() }
            check(connection.status == Status.Started && BoxService.currentStatus == Status.Started) {
                "The local service stopped while applying the configuration"
            }
        } else {
            val generationAtStop = lastStatusGeneration
            stopService()
            if (awaitStoppedOrRestarted(generationAtStop)) {
                // Queued restart already applying the new
                // profile; just wait for it to come up.
                withTimeout(120_000) {
                    serviceStatus.first { it == Status.Started || it == Status.Stopped }
                }
                check(serviceStatus.value == Status.Started) {
                    "The local service stopped while applying the configuration"
                }
                return
            }
            try {
                startResult.awaitStarted { startService() }
            } catch (error: Exception) {
                withContext(NonCancellable) {
                    val cleanupGeneration = lastStatusGeneration
                    stopService()
                    runCatching { awaitStoppedOrRestarted(cleanupGeneration) }
                        .exceptionOrNull()?.let(error::addSuppressed)
                }
                throw error
            }
        }
    }

    override fun onServiceStatusChanged(status: Status, generation: Long) {
        if (generation >= 0L) {
            if (generation < lastStatusGeneration && !coreDiedAwaitingNewGeneration) {
                Log.w("BoxHost", "Dropping stale status $status gen=$generation")
                return
            }
            lastStatusGeneration = generation
            serviceGeneration.value = generation
            coreDiedAwaitingNewGeneration = false
        }
        // A start intent queued locally during Stopping is
        // satisfied by whoever got the service starting (core
        // queued restart, tile, widget, recovery): clear it so
        // a later Stopped cannot resurrect it after a manual
        // stop from another surface.
        if (status == Status.Starting || status == Status.Started) {
            pendingStartAfterStop = false
        }
        if (status == Status.Started || status == Status.Stopped) {
            startWatchdogJob?.cancel()
            startWatchdogJob = null
        }
        if (status == Status.Stopped) serviceLaunched = false
        if (status == Status.Started) {
            recoveryAttempts = 0
            recoveryJob?.cancel()
            recoveryJob = null
        }
        serviceStatus.value = status
        connected.complete(Unit)
        if (status == Status.Started) startResult.started()
        if (status == Status.Stopped) runPendingStart()
    }

    override fun onServiceAlert(type: Alert, message: String?, generation: Long) {
        if (closing) return
        if (generation >= 0L && generation < lastStatusGeneration) {
            Log.w("BoxHost", "Dropping stale alert $type gen=$generation")
            return
        }
        if (type == Alert.RequestLocationPermission) {
            if (closeInitiated || preparingExit) {
                // Recovery may still restart the previous configuration while
                // closing, but it cannot open a new prompt in the departed UI.
                failStart(message ?: "需要定位权限（Wi-Fi 规则读取 SSID/BSSID）：请允许位置信息，后台读取需在系统设置中选择「始终允许」")
                return
            }
            permissionJob = lifecycleScope.launch {
                try {
                    // Bounded like the pre-start prompts: a lost
                    // ActivityResult must not wedge permissionJob and
                    // swallow every later start tap.
                    val result = requestPermission("permission.location", null)
                    permissionJob = null
                    if (result == null) {
                        failStart("定位权限申请超时，请重试")
                    } else if (result == true) {
                        // The alerting service instance stops itself; wait
                        // for Stopped so startService()'s guard cannot
                        // silently swallow the restart.
                        runCatching {
                            withTimeout(5_000) { serviceStatus.first { it == Status.Stopped } }
                        }
                        startService()
                    } else failStart(message ?: "需要定位权限（Wi-Fi 规则读取 SSID/BSSID）：请允许位置信息，后台读取需在系统设置中选择「始终允许」")
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    failStart(error.message ?: error.toString())
                }
            }
            return
        }
        failStart(message ?: getString(when (type) {
            Alert.RequestVPNPermission -> R.string.error_missing_vpn_permission
            Alert.RequestNotificationPermission -> R.string.notification_permission_required_description
            Alert.EmptyConfiguration -> R.string.error_empty_configuration
            Alert.StartCommandServer -> R.string.error_start_command_server
            Alert.CreateService -> R.string.error_create_service
            else -> R.string.error_start_service
        }))
    }

    private fun failStart(message: String) {
        // A failed start must not be auto-recovered on every
        // foreground return; only a service that reached Started
        // and was later killed screen-off keeps startedByUser.
        if (serviceStatus.value != Status.Started) Settings.startedByUser = false
        serviceLaunched = false
        // A failed start must not leave the UI stuck in Starting; a
        // service that already reached Started keeps its live status.
        if (serviceStatus.value != Status.Started) serviceStatus.value = Status.Stopped
        startResult.failed(IllegalStateException(message))
        reportError(message)
    }

    /** The UI waits for this barrier before terminating its PID. */
    suspend fun prepareForExit() {
        preparingExit = true
        pendingStartAfterStop = false
        // Capture before suspending: an older drain must never cancel a start
        // or permission chain requested after the user returns to the UI.
        val starts = listOfNotNull(startJob, permissionJob)
        starts.forEach { it.cancel() }
        prepareBridgeExit()
        starts.joinAll()
        withContext(Dispatchers.IO) { Settings.dataStore.flush() }
        intentState?.persist()
    }

    override fun close() {
        if (closeInitiated) return
        closeInitiated = true
        if (!uiAttached.isCompleted) uiAttached.cancel()
        AppLifecycleObserver.updateUiForeground(foregroundKey, false)
        lifecycleScope.launch {
            try {
                prepareForExit()
            } catch (error: Exception) {
                Log.w("BoxHost", "Native UI host shutdown", error)
            } finally {
                withContext(NonCancellable) {
                    closing = true
                    fun cleanup(work: () -> Unit) {
                        runCatching(work).onFailure { Log.w("BoxHost", "Native UI host cleanup", it) }
                    }
                    cleanup(closeBridge)
                    cleanup(connection::disconnect)
                    cleanup(viewModelStore::clear)
                    intentStateToken?.let { token ->
                        if (intentHosts[token] === this@BoxHost) intentHosts.remove(token)
                    }
                    try {
                        cleanup { registry.currentState = Lifecycle.State.DESTROYED }
                        cleanup(onClosed)
                    } finally { closeCompleted.complete(Unit) }
                }
            }
        }
    }

    suspend fun awaitClosed() = closeCompleted.await()

    companion object {
        private const val PERMISSION_TIMEOUT_MS = 120_000L
        private val intentAttachMutex = Mutex()
        private val intentHosts = mutableMapOf<String, BoxHost>()
    }
}
