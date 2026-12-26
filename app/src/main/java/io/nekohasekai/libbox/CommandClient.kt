package io.nekohasekai.libbox

import android.util.Log
import com.sbr.box.core.SingBoxNative
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * libbox CommandClient shim. Two shapes, matching client usage:
 *
 * - Streaming client (handler + options): subscribes to the
 *   in-process Rust service. Status/groups/outbounds/connections
 *   are snapshot-polled once a second (the kernel exposes pull
 *   snapshots, not streams); logs/clash-mode/select arrive as
 *   pushes. Connection events are diffed from successive
 *   connection snapshots.
 * - Standalone client (no handler): one-shot operations against
 *   the active local service (select/urlTest/clash mode/reload/
 *   clearLogs/startedAt). Remote standalone clients are not
 *   supported by the Rust JNI layer and throw explicitly.
 */
class CommandClient internal constructor(
    private val handler: CommandClientHandler?,
    private val options: CommandClientOptions?,
    private val remote: RemoteConnectionOptions?,
) {
    constructor(handler: CommandClientHandler, options: CommandClientOptions) :
        this(handler, options, null)

    private val connected = AtomicBoolean(false)
    // Process separation: in the UI process there is no local
    // RustCore server; streaming and one-shot ops go through
    // CoreIpcClient into the :core process. In the core process
    // (notification/traffic clients) the direct path is kept.
    @Volatile private var ipcMode = false

    private fun useIpc(): Boolean =
        RustCore.activeServer?.running != true && CoreIpcClient.isBound

    private val ipcEventListener: (JSONObject) -> Unit = { event ->
        if (connected.get()) {
            when (event.optString("type")) {
                "log" -> if (wants(Libbox.CommandLog)) {
                    handler?.writeLogs(
                        logIterator(
                            listOf(LogEntry(event.optInt("level"), event.optString("message"))),
                        ),
                    )
                }
                "clashMode" -> if (wants(Libbox.CommandClashMode)) {
                    handler?.updateClashMode(event.optString("mode"))
                }
                "select" -> if (wants(Libbox.CommandGroup)) {
                    Thread({ pollGroups(force = true) }, "rust-command-client-select")
                        .apply { isDaemon = true }.start()
                }
                "logsCleared" -> if (wants(Libbox.CommandLog)) handler?.clearLogs()
                "serviceStopped" -> disconnectInternal(notify = true, message = "service stopped")
            }
        }
    }
    private var poller: ScheduledExecutorService? = null
    private var previousStatus: StatusMessage? = null
    private var previousConnections: Map<String, Connection> = emptyMap()
    private var connectionsResetPending = true
    private var lastGroupsJson: String? = null
    private var lastOutboundsJson: String? = null

    private val subscriber = object : RustCore.Subscriber {
        override fun onLog(entry: LogEntry) {
            if (!connected.get() || !wants(Libbox.CommandLog)) return
            handler?.writeLogs(logIterator(listOf(entry)))
        }

        override fun onClashMode(mode: String) {
            if (!connected.get() || !wants(Libbox.CommandClashMode)) return
            handler?.updateClashMode(mode)
        }

        override fun onSelect(group: String, member: String) {
            // Selector changed: refresh groups promptly instead of
            // waiting for the next poll tick. This runs inside a
            // native callback, so the snapshot call is queued.
            if (!connected.get() || !wants(Libbox.CommandGroup)) return
            RustCore.pushExecutor.execute { pollGroups(force = true) }
        }

        override fun onLogsCleared() {
            if (!connected.get() || !wants(Libbox.CommandLog)) return
            handler?.clearLogs()
        }

        override fun onServiceStopped() {
            if (connected.get()) {
                disconnectInternal(notify = true, message = "service stopped")
            }
        }
    }

    private fun wants(command: Long): Boolean = options?.commands?.contains(command) == true

    fun connect() {
        check(remote == null) { "Rust 测试包暂不支持远程控制（remote command client），等 ui_* 补齐" }
        val server = RustCore.activeServer
        ipcMode = (server == null || !server.running) && CoreIpcClient.isBound
        if (ipcMode) {
            val state = CoreIpcClient.executeObject("serviceState")
            if (!state.optBoolean("running", false)) {
                throw IllegalStateException("service is not started")
            }
        } else if (server == null || !server.running) {
            throw IllegalStateException("service is not started")
        }
        if (!connected.compareAndSet(false, true)) return
        if (ipcMode) {
            CoreIpcClient.addEventListener(ipcEventListener)
        } else {
            RustCore.subscribe(subscriber)
        }
        handler?.connected()
        // Initial snapshots, mirroring libbox stream setup.
        if (wants(Libbox.CommandLog)) {
            if (ipcMode) {
                runCatching {
                    val init = CoreIpcClient.executeObject("logInit")
                    handler?.setDefaultLogLevel(init.optInt("level"))
                    val logs = init.optJSONArray("logs") ?: JSONArray()
                    val buffered = (0 until logs.length()).map { index ->
                        val item = logs.getJSONObject(index)
                        LogEntry(item.optInt("level"), item.optString("message"))
                    }
                    if (buffered.isNotEmpty()) handler?.writeLogs(logIterator(buffered))
                }.onFailure { Log.w(TAG, "logInit failed", it) }
            } else {
                handler?.setDefaultLogLevel(RustCore.configuredLogLevel(server!!.config))
                val buffered = RustCore.bufferedLogs()
                if (buffered.isNotEmpty()) handler?.writeLogs(logIterator(buffered))
            }
        }
        if (wants(Libbox.CommandClashMode)) {
            runCatching {
                val root = if (ipcMode) {
                    CoreIpcClient.executeObject("clashMode")
                } else {
                    JSONObject(SingBoxNative.nativeClashMode(server!!.requireRunningHandle()))
                }
                val modes = root.optJSONArray("mode_list")
                val modeList = if (modes == null) {
                    emptyList()
                } else {
                    (0 until modes.length()).map { modes.optString(it) }
                }
                handler?.initializeClashMode(ListStringIterator(modeList), root.optString("mode", ""))
            }.onFailure { Log.w(TAG, "initializeClashMode failed", it) }
        }
        pollOnce()
        val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "rust-command-client").apply { isDaemon = true }
        }
        poller = executor
        executor.scheduleWithFixedDelay(
            { runCatching { pollOnce() } },
            POLL_INTERVAL_MS,
            POLL_INTERVAL_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    fun disconnect() {
        disconnectInternal(notify = false, message = null)
    }

    private fun disconnectInternal(notify: Boolean, message: String?) {
        if (!connected.compareAndSet(true, false)) return
        RustCore.unsubscribe(subscriber)
        CoreIpcClient.removeEventListener(ipcEventListener)
        poller?.shutdownNow()
        poller = null
        previousStatus = null
        previousConnections = emptyMap()
        connectionsResetPending = true
        lastGroupsJson = null
        lastOutboundsJson = null
        if (notify) handler?.disconnected(message)
    }

    private fun pollOnce() {
        if (!connected.get()) return
        if (ipcMode) {
            // A failed snapshot (core stopped / binder died) ends
            // the stream exactly like the direct stop check.
            val alive = runCatching {
                if (wants(Libbox.CommandStatus)) pollStatusIpc()
                if (wants(Libbox.CommandGroup)) pollGroups(force = false)
                if (wants(Libbox.CommandOutbounds)) pollOutboundsIpc()
                if (wants(Libbox.CommandConnections)) pollConnectionsIpc()
            }
            if (alive.isFailure) {
                disconnectInternal(notify = true, message = "service stopped")
            }
            return
        }
        val server = RustCore.activeServer
        if (server == null || !server.running) {
            // Never poll snapshots after stop: the kernel would
            // lazily recreate an empty engine.
            disconnectInternal(notify = true, message = "service stopped")
            return
        }
        if (wants(Libbox.CommandStatus)) pollStatus(server)
        if (wants(Libbox.CommandGroup)) pollGroups(force = false)
        if (wants(Libbox.CommandOutbounds)) pollOutbounds(server)
        if (wants(Libbox.CommandConnections)) pollConnections(server)
    }

    private fun pollStatusIpc() {
        val status = Snapshots.statusFromJson(
            CoreIpcClient.executeObject("snapshotStatus"),
            previousStatus,
        )
        previousStatus = status
        handler?.writeStatus(status)
    }

    private fun pollOutboundsIpc() {
        val array = CoreIpcClient.execute("snapshotOutbounds") as JSONArray
        val json = array.toString()
        if (json == lastOutboundsJson) return
        lastOutboundsJson = json
        val delegate = ListIterator(Snapshots.outboundsFromJson(array))
        handler?.writeOutbounds(object : OutboundGroupItemIterator {
            override fun hasNext(): Boolean = delegate.hasNext()
            override fun next(): OutboundGroupItem = delegate.next()
        })
    }

    private fun pollConnectionsIpc() {
        val array = CoreIpcClient.execute("snapshotConnections") as JSONArray
        emitConnectionEvents(Snapshots.connectionsFromJson(array))
    }

    private fun pollStatus(server: CommandServer) {
        runCatching {
            val status = Snapshots.status(server.requireRunningHandle(), previousStatus)
            previousStatus = status
            handler?.writeStatus(status)
        }.onFailure { Log.w(TAG, "status poll failed", it) }
    }

    private fun pollGroups(force: Boolean) {
        if (!connected.get()) return
        if (ipcMode) {
            val array = CoreIpcClient.execute("snapshotGroups") as JSONArray
            val json = array.toString()
            if (!force && json == lastGroupsJson) return
            lastGroupsJson = json
            val outbounds = runCatching {
                CoreIpcClient.execute("snapshotOutbounds") as JSONArray
            }.getOrNull()
            val delegate = ListIterator(Snapshots.groupsFromJson(array, outbounds))
            handler?.writeGroups(object : OutboundGroupIterator {
                override fun hasNext(): Boolean = delegate.hasNext()
                override fun next(): OutboundGroup = delegate.next()
            })
            return
        }
        val server = RustCore.activeServer ?: return
        if (!server.running) return
        runCatching {
            val handle = server.requireRunningHandle()
            val json = SingBoxNative.nativeGroups(handle)
            if (!force && json == lastGroupsJson) return@runCatching
            lastGroupsJson = json
            val groups = Snapshots.groups(handle)
            val delegate = ListIterator(groups)
            handler?.writeGroups(object : OutboundGroupIterator {
                override fun hasNext(): Boolean = delegate.hasNext()
                override fun next(): OutboundGroup = delegate.next()
            })
        }.onFailure { Log.w(TAG, "groups poll failed", it) }
    }

    private fun pollOutbounds(server: CommandServer) {
        runCatching {
            val handle = server.requireRunningHandle()
            val json = SingBoxNative.nativeOutbounds(handle)
            if (json == lastOutboundsJson) return@runCatching
            lastOutboundsJson = json
            val outbounds = Snapshots.outbounds(handle)
            val delegate = ListIterator(outbounds)
            handler?.writeOutbounds(object : OutboundGroupItemIterator {
                override fun hasNext(): Boolean = delegate.hasNext()
                override fun next(): OutboundGroupItem = delegate.next()
            })
        }.onFailure { Log.w(TAG, "outbounds poll failed", it) }
    }

    private fun pollConnections(server: CommandServer) {
        runCatching {
            emitConnectionEvents(Snapshots.connections(server.requireRunningHandle()))
        }.onFailure { Log.w(TAG, "connections poll failed", it) }
    }

    private fun emitConnectionEvents(connections: List<Connection>) {
            val current = connections.associateBy { it.id }
            val events = mutableListOf<ConnectionEvent>()
            val reset = connectionsResetPending
            connectionsResetPending = false
            for ((id, connection) in current) {
                val previous = previousConnections[id]
                if (previous == null || reset) {
                    events.add(
                        ConnectionEvent().apply {
                            type = Libbox.ConnectionEventNew.toInt()
                            this.id = id
                            this.connection = connection
                            uplinkDelta = connection.uplinkTotal
                            downlinkDelta = connection.downlinkTotal
                        },
                    )
                } else {
                    val upDelta = connection.uplinkTotal - previous.uplinkTotal
                    val downDelta = connection.downlinkTotal - previous.downlinkTotal
                    if (upDelta != 0L || downDelta != 0L) {
                        events.add(
                            ConnectionEvent().apply {
                                type = Libbox.ConnectionEventUpdate.toInt()
                                this.id = id
                                uplinkDelta = upDelta
                                downlinkDelta = downDelta
                            },
                        )
                    }
                }
            }
            if (!reset) {
                for ((id, previous) in previousConnections) {
                    if (id !in current) {
                        events.add(
                            ConnectionEvent().apply {
                                type = Libbox.ConnectionEventClosed.toInt()
                                this.id = id
                                connection = previous
                                closedAt = System.currentTimeMillis()
                            },
                        )
                    }
                }
            }
            previousConnections = current
            if (events.isNotEmpty() || reset) {
                handler?.writeConnectionEvents(ConnectionEvents(reset, events))
            }
    }

    private fun logIterator(entries: List<LogEntry>): LogIterator {
        val delegate = ListIterator(entries)
        return object : LogIterator {
            override fun hasNext(): Boolean = delegate.hasNext()
            override fun next(): LogEntry = delegate.next()
        }
    }

    // --------------------------------------------------------------
    // Standalone one-shot operations
    // --------------------------------------------------------------

    private fun localHandle(): Long {
        check(remote == null) { "Rust 测试包暂不支持远程控制（remote command client），等 ui_* 补齐" }
        return RustCore.requireServer().requireRunningHandle()
    }

    /** Unix seconds the service started, 0 when stopped. */
    val startedAt: Long
        get() {
            check(remote == null) { "Rust 测试包暂不支持远程控制（remote command client），等 ui_* 补齐" }
            val server = RustCore.activeServer
            if (server != null) {
                return if (server.running) server.startedAtSeconds else 0L
            }
            if (!CoreIpcClient.isBound) return 0L
            return runCatching {
                CoreIpcClient.executeObject("startedAt").optLong("startedAt", 0L)
            }.getOrDefault(0L)
        }

    fun serviceReload() {
        check(remote == null) { "Rust 测试包暂不支持远程控制（remote command client），等 ui_* 补齐" }
        if (useIpc()) {
            CoreIpcClient.execute("reload")
            return
        }
        val server = RustCore.requireServer()
        check(server.running) { "service is not started" }
        // Reload goes through BoxService so the profile is re-read
        // and dashboard state stays consistent; the handler is the
        // BoxService itself.
        server.reloadFromHandler()
    }

    fun serviceStop() {
        check(remote == null) { "Rust 测试包暂不支持远程控制（remote command client），等 ui_* 补齐" }
        if (useIpc()) {
            CoreIpcClient.execute("stop")
            return
        }
        RustCore.requireServer().stopFromHandler()
    }

    fun selectOutbound(group: String, member: String) {
        if (useIpc()) {
            CoreIpcClient.execute(
                "select",
                JSONObject().put("group", group).put("member", member),
            )
            return
        }
        SingBoxNative.nativeSelectOutbound(localHandle(), group, member)
    }

    fun urlTest(group: String) {
        // Blocking in the kernel; callers run this on IO threads.
        if (useIpc()) {
            CoreIpcClient.execute("urlTest", JSONObject().put("group", group))
            return
        }
        SingBoxNative.nativeUrlTest(localHandle(), group)
    }

    fun fetchViaOutbound(outbound: String, url: String): String {
        // Blocking in the kernel; callers run this on IO threads.
        if (useIpc()) {
            return CoreIpcClient.executeObject(
                "fetchVia",
                JSONObject().put("outbound", outbound).put("url", url),
            ).optString("body")
        }
        return SingBoxNative.nativeFetchViaOutbound(localHandle(), outbound, url)
    }

    fun fetchRouted(url: String): String {
        // Blocking in the kernel; callers run this on IO threads.
        if (useIpc()) {
            return CoreIpcClient.executeObject(
                "fetchRouted",
                JSONObject().put("url", url),
            ).optString("body")
        }
        return SingBoxNative.nativeFetchRouted(localHandle(), url)
    }

    fun setClashMode(mode: String) {
        if (useIpc()) {
            CoreIpcClient.execute("setClashMode", JSONObject().put("mode", mode))
            return
        }
        SingBoxNative.nativeSetClashMode(localHandle(), mode)
    }

    fun clearLogs() {
        if (useIpc()) {
            // Core side dispatches logsCleared, which comes back
            // as a push event to streaming clients.
            CoreIpcClient.execute("clearLogs")
            return
        }
        SingBoxNative.nativeClearLogs(localHandle())
        RustCore.dispatchLogsCleared()
    }

    fun closeConnection(id: String) {
        if (useIpc()) {
            CoreIpcClient.execute("closeConnection", JSONObject().put("id", id))
            return
        }
        SingBoxNative.nativeCloseConnection(localHandle(), id)
    }

    fun closeConnections() {
        if (useIpc()) {
            CoreIpcClient.execute("closeConnections")
            return
        }
        SingBoxNative.nativeCloseConnections(localHandle())
    }

    fun getAPIVersion(): Long {
        check(remote == null) { "Rust 测试包暂不支持远程控制（remote command client），等 ui_* 补齐" }
        return 0L
    }

    /**
     * STUN/NAT test through the running service (hub
     * service.stunTest; outboundTag "" = automatic). The hub
     * call blocks, so it runs on a daemon thread and results
     * arrive via [handler]; close() on the returned session
     * suppresses further callbacks (the in-flight hub call
     * itself cannot be interrupted). Throws synchronously when
     * remote or the service is not running, which the caller
     * surfaces as an error.
     */
    fun startSTUNTest(server: String, outboundTag: String, handler: STUNTestHandler): STUNTestSession {
        val cancelled = AtomicBoolean(false)
        if (useIpc()) {
            Thread({
                if (!cancelled.get()) {
                    handler.onProgress(STUNTestProgress().apply { phase = 0 })
                    try {
                        val root = CoreIpcClient.executeObject(
                            "stun",
                            JSONObject().put("server", server).put("outbound", outboundTag),
                        )
                        if (!cancelled.get()) handler.onResult(StunRunner.parseResult(root))
                    } catch (error: Exception) {
                        if (!cancelled.get()) {
                            handler.onError(error.message ?: error.toString())
                        }
                    }
                }
            }, "rust-stun-test").apply { isDaemon = true }.start()
            return object : STUNTestSession {
                override fun close() {
                    cancelled.set(true)
                }
            }
        }
        val handle = localHandle()
        Thread({
            StunRunner.run(handle, server, outboundTag, handler, cancelled)
        }, "rust-stun-test").apply { isDaemon = true }.start()
        return object : STUNTestSession {
            override fun close() {
                cancelled.set(true)
            }
        }
    }

    /**
     * Poll the kernel hub snapshot once a second while the page
     * is visible (the kernel exposes a pull snapshot, not a
     * stream). Errors are reported once and stop the poll;
     * the ViewModel clears state on error.
     */
    fun subscribeTailscaleStatus(handler: TailscaleStatusHandler): TailscaleStatusSubscription {
        check(remote == null) { "Rust 测试包暂不支持远程控制（remote command client），等 ui_* 补齐" }
        val closed = AtomicBoolean(false)
        val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "tailscale-status-poll").apply { isDaemon = true }
        }
        executor.scheduleWithFixedDelay(
            {
                if (closed.get()) return@scheduleWithFixedDelay
                try {
                    val json = if (useIpc()) {
                        CoreIpcClient.executeObject("tailscaleStatus").toString()
                    } else {
                        SingBoxNative.nativeTailscaleStatus(localHandle())
                    }
                    if (!closed.get()) handler.onStatusUpdate(parseTailscaleStatus(json))
                } catch (error: Exception) {
                    if (closed.compareAndSet(false, true)) {
                        executor.shutdownNow()
                        handler.onError(error.message ?: "Tailscale 状态读取失败")
                    }
                }
            },
            0L,
            POLL_INTERVAL_MS,
            TimeUnit.MILLISECONDS,
        )
        return object : TailscaleStatusSubscription {
            override fun close() {
                if (closed.compareAndSet(false, true)) executor.shutdownNow()
            }
        }
    }

    private fun parseTailscaleStatus(json: String): TailscaleStatusUpdate {
        val root = JSONObject(json)
        val array = root.optJSONArray("endpoints") ?: JSONArray()
        val endpoints = (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let(::parseTailscaleEndpoint)
        }
        return TailscaleStatusUpdate(endpoints)
    }

    private fun parseTailscaleEndpoint(item: JSONObject): TailscaleEndpointStatus {
        fun peer(value: JSONObject?): TailscalePeer? = value?.let {
            TailscalePeer().apply {
                stableID = it.optString("stable_id")
                hostName = it.optString("hostname")
                dnsName = it.optString("dns_name")
                osName = it.optString("os")
                ips = it.optJSONArray("ips").toStringList()
                online = it.optBoolean("online")
                exitNode = it.optBoolean("exit_node")
                exitNodeOption = it.optBoolean("exit_node_option")
                canReceiveFiles = it.optBoolean("can_receive_files")
            }
        }
        val peers = (item.optJSONArray("peers") ?: JSONArray()).let { array ->
            (0 until array.length()).mapNotNull { peer(array.optJSONObject(it)) }
        }
        val state = item.optString("state")
        val authURL = item.optString("auth_url")
        return TailscaleEndpointStatus().apply {
            endpointTag = item.optString("tag")
            backendState = state
            stateText = tailscaleStateText(state, authURL, item.optBoolean("started"))
            this.authURL = authURL
            networkName = item.optString("dns_name")
            magicDNSSuffix = item.optString("magic_dns_suffix")
            selfPeer = peer(item.optJSONObject("self_peer"))
            exitNode = peers.firstOrNull { it.exitNode }
            canShareFiles = item.optBoolean("can_share_files")
            groups = if (peers.isEmpty()) {
                emptyList()
            } else {
                listOf(TailscaleUserGroup().apply { peerList = peers })
            }
        }
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optString(it).takeIf(String::isNotEmpty) }
    }

    private fun tailscaleStateText(state: String, authURL: String, started: Boolean): String =
        when {
            !started -> "未启动（重启服务后生效）"
            state == "Running" -> "已连接"
            state == "NeedsLogin" && authURL.isNotEmpty() -> "等待浏览器授权"
            state == "NeedsLogin" -> "需要登录"
            state == "NeedsMachineAuth" -> "等待管理员批准"
            state == "Starting" -> "连接中"
            state == "Stopped" -> "已停止"
            state.isEmpty() -> "连接中"
            else -> state
        }

    companion object {
        private const val TAG = "CommandClient"
        private const val POLL_INTERVAL_MS = 1000L
    }
}
