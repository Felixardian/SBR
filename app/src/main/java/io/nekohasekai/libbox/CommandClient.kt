package io.nekohasekai.libbox

import android.util.Log
import com.sbr.box.core.SingBoxNative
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
        if (server == null || !server.running) {
            throw IllegalStateException("service is not started")
        }
        if (!connected.compareAndSet(false, true)) return
        RustCore.subscribe(subscriber)
        handler?.connected()
        // Initial snapshots, mirroring libbox stream setup.
        if (wants(Libbox.CommandLog)) {
            handler?.setDefaultLogLevel(RustCore.configuredLogLevel(server.config))
            val buffered = RustCore.bufferedLogs()
            if (buffered.isNotEmpty()) handler?.writeLogs(logIterator(buffered))
        }
        if (wants(Libbox.CommandClashMode)) {
            runCatching {
                val root = JSONObject(SingBoxNative.nativeClashMode(server.requireRunningHandle()))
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

    private fun pollStatus(server: CommandServer) {
        runCatching {
            val status = Snapshots.status(server.requireRunningHandle(), previousStatus)
            previousStatus = status
            handler?.writeStatus(status)
        }.onFailure { Log.w(TAG, "status poll failed", it) }
    }

    private fun pollGroups(force: Boolean) {
        if (!connected.get()) return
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
            val current = Snapshots.connections(server.requireRunningHandle())
                .associateBy { it.id }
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
        }.onFailure { Log.w(TAG, "connections poll failed", it) }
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
            val server = RustCore.activeServer ?: return 0L
            return if (server.running) server.startedAtSeconds else 0L
        }

    fun serviceReload() {
        check(remote == null) { "Rust 测试包暂不支持远程控制（remote command client），等 ui_* 补齐" }
        val server = RustCore.requireServer()
        check(server.running) { "service is not started" }
        // Reload goes through BoxService so the profile is re-read
        // and dashboard state stays consistent; the handler is the
        // BoxService itself.
        server.reloadFromHandler()
    }

    fun serviceStop() {
        check(remote == null) { "Rust 测试包暂不支持远程控制（remote command client），等 ui_* 补齐" }
        RustCore.requireServer().stopFromHandler()
    }

    fun selectOutbound(group: String, member: String) {
        SingBoxNative.nativeSelectOutbound(localHandle(), group, member)
    }

    fun urlTest(group: String) {
        // Blocking in the kernel; callers run this on IO threads.
        SingBoxNative.nativeUrlTest(localHandle(), group)
    }

    fun fetchViaOutbound(outbound: String, url: String): String {
        // Blocking in the kernel; callers run this on IO threads.
        return SingBoxNative.nativeFetchViaOutbound(localHandle(), outbound, url)
    }

    fun fetchRouted(url: String): String {
        // Blocking in the kernel; callers run this on IO threads.
        return SingBoxNative.nativeFetchRouted(localHandle(), url)
    }

    fun setClashMode(mode: String) {
        SingBoxNative.nativeSetClashMode(localHandle(), mode)
    }

    fun clearLogs() {
        SingBoxNative.nativeClearLogs(localHandle())
        RustCore.dispatchLogsCleared()
    }

    fun closeConnection(id: String) {
        SingBoxNative.nativeCloseConnection(localHandle(), id)
    }

    fun closeConnections() {
        SingBoxNative.nativeCloseConnections(localHandle())
    }

    fun getAPIVersion(): Long {
        check(remote == null) { "Rust 测试包暂不支持远程控制（remote command client），等 ui_* 补齐" }
        return 0L
    }

    fun startSTUNTest(server: String, outboundTag: String, handler: STUNTestHandler): STUNTestSession =
        unsupported("STUN 测试")

    fun subscribeTailscaleStatus(handler: TailscaleStatusHandler): TailscaleStatusSubscription =
        unsupported("Tailscale 状态")

    companion object {
        private const val TAG = "CommandClient"
        private const val POLL_INTERVAL_MS = 1000L
    }
}
