package io.nekohasekai.libbox

import android.util.Log
import com.sbr.box.core.SingBoxNative
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock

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
 *
 * Streaming sessions are generation-guarded (audit C1): each
 * connect claims a generation from [CommandSessionGate] and
 * every step (validation, subscribe, initial snapshots, poll
 * ticks, select-event refreshes) re-checks it, so a disconnect
 * or reconnect racing an in-flight connect/poll can neither
 * leak a subscription nor let the old session's failure tear
 * down the new one. All snapshot polls for a session run
 * serialized under one lock on the session's single executor;
 * select events coalesce into at most one queued groups poll
 * instead of spawning a thread per event.
 */
class CommandClient internal constructor(
    private val handler: CommandClientHandler?,
    private val options: CommandClientOptions?,
    private val remote: RemoteConnectionOptions?,
) {
    constructor(handler: CommandClientHandler, options: CommandClientOptions) :
        this(handler, options, null)

    private val gate = CommandSessionGate()

    // Guards the session reference and subscribe/detach pairing:
    // attach and detach are serialized so a disconnect racing
    // connect cannot leave a live subscription behind, and a
    // stale session's cleanup cannot unsubscribe its successor
    // (both share the same subscriber/listener objects).
    private val stateLock = Any()

    // Orders handler connected/disconnected callbacks so a
    // disconnect racing connect cannot deliver them inverted.
    private val callbackLock = Any()

    // Serializes every snapshot poll (periodic tick, initial
    // poll, select-event groups refresh) and guards the poll
    // state fields below. Reentrant: pollOnce calls pollGroups.
    // Disconnect never takes this lock, so it cannot deadlock
    // behind a handler callback; a hung poll is bounded by the
    // IPC snapshot timeout instead.
    private val pollLock = ReentrantLock()

    private class Session(
        val generation: Long,
        val ipcMode: Boolean,
        val executor: ScheduledExecutorService,
    ) {
        val groupsCoalescer = PollCoalescer()
    }

    @Volatile
    private var session: Session? = null

    // Process separation: in the UI process there is no local
    // RustCore server; streaming and one-shot ops go through
    // CoreIpcClient into the :core process. In the core process
    // (notification/traffic clients) the direct path is kept.
    private fun useIpc(): Boolean =
        RustCore.activeServer?.running != true && CoreIpcClient.isBound

    /** The live session, or null when disconnected/stale. */
    private fun currentSession(): Session? =
        session?.takeIf { gate.isCurrent(it.generation) }

    private val ipcEventListener: (JSONObject) -> Unit = { event ->
        val active = currentSession()
        if (active != null) {
            if (event.optString("type") == "serviceStopped") {
                // Also aborts a session still connecting.
                disconnectInternal(
                    notify = true,
                    message = "service stopped",
                    expectedGen = active.generation,
                )
            } else if (gate.isConnected(active.generation)) {
                when (event.optString("type")) {
                    "logBatch" -> if (wants(Libbox.CommandLog)) {
                        val entries = event.optJSONArray("entries") ?: JSONArray()
                        val logs = buildList {
                            val missed = event.optLong("dropped")
                            if (missed > 0L) add(LogEntry(3, "IPC skipped $missed log entries"))
                            for (i in 0 until entries.length()) {
                                val entry = entries.optJSONObject(i) ?: continue
                                add(LogEntry(entry.optInt("level"), entry.optString("message")))
                            }
                        }
                        if (gate.isConnected(active.generation)) handler?.writeLogs(logIterator(logs))
                    }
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
                    "select" -> requestGroupsPoll(active)
                    "logsCleared" -> if (wants(Libbox.CommandLog)) handler?.clearLogs()
                }
            }
        }
    }

    // Guarded by pollLock; reset at the start of each session.
    private var previousStatus: StatusMessage? = null
    private var previousConnections: Map<String, Connection> = emptyMap()
    private var connectionsResetPending = true
    private var lastGroupsJson: String? = null
    private var lastOutboundsJson: String? = null

    private val subscriber = object : RustCore.Subscriber {
        override fun onLog(entry: LogEntry) {
            val active = currentSession() ?: return
            if (!gate.isConnected(active.generation) || !wants(Libbox.CommandLog)) return
            handler?.writeLogs(logIterator(listOf(entry)))
        }

        override fun onClashMode(mode: String) {
            val active = currentSession() ?: return
            if (!gate.isConnected(active.generation) || !wants(Libbox.CommandClashMode)) return
            handler?.updateClashMode(mode)
        }

        override fun onSelect(group: String, member: String) {
            // Selector changed: refresh groups promptly instead of
            // waiting for the next poll tick. Queued on the
            // session executor (never a bare thread, never
            // unbounded) so it serializes with the periodic poll.
            val active = currentSession() ?: return
            if (!gate.isConnected(active.generation)) return
            requestGroupsPoll(active)
        }

        override fun onLogsCleared() {
            val active = currentSession() ?: return
            if (!gate.isConnected(active.generation) || !wants(Libbox.CommandLog)) return
            handler?.clearLogs()
        }

        override fun onServiceStopped() {
            val active = currentSession() ?: return
            disconnectInternal(
                notify = true,
                message = "service stopped",
                expectedGen = active.generation,
            )
        }
    }

    /**
     * Queue a forced groups refresh for [active], coalescing
     * bursts: at most one queued run plus one rerun, however
     * many select events arrive (audit C1).
     */
    private fun requestGroupsPoll(active: Session) {
        if (!wants(Libbox.CommandGroup)) return
        if (!active.groupsCoalescer.request()) return
        scheduleGroupsPoll(active)
    }

    private fun scheduleGroupsPoll(active: Session) {
        try {
            active.executor.execute {
                try {
                    pollGroups(force = true, active, PollFrame(active))
                } catch (_: SnapshotBusy) {
                    // Backpressure or reload: preserve the session and the ledger baseline.
                } catch (error: CoreIpcTimeoutException) {
                    // Core alive but slow: keep the session, the
                    // next periodic tick refreshes groups anyway.
                    Log.w(TAG, "groups refresh timed out; keeping session", error)
                } catch (error: Exception) {
                    Log.w(TAG, "groups refresh failed", error)
                    disconnectInternal(
                        notify = true,
                        message = "service stopped",
                        expectedGen = active.generation,
                    )
                } finally {
                    if (active.groupsCoalescer.finish()) {
                        scheduleGroupsPoll(active)
                    }
                }
            }
        } catch (error: RejectedExecutionException) {
            // Session executor already shut down by disconnect.
            active.groupsCoalescer.reset()
        }
    }

    /** Unsubscribe and stop [active]'s executor, unless a newer session owns them. */
    private fun detach(active: Session) {
        synchronized(stateLock) {
            if (session === active) {
                session = null
                RustCore.unsubscribe(subscriber)
                CoreIpcClient.removeEventListener(ipcEventListener)
            }
            active.executor.shutdownNow()
        }
    }

    private fun wants(command: Long): Boolean = options?.commands?.contains(command) == true

    fun connect() {
        check(remote == null) { "Rust 测试包暂不支持远程控制（remote command client），等 ui_* 补齐" }
        // Idempotent: a second connect while connecting/connected
        // is a no-op, as with the old compare-and-set.
        val generation = gate.beginConnect() ?: return
        var active: Session? = null
        try {
            val server = RustCore.activeServer
            val ipcMode = (server == null || !server.running) && CoreIpcClient.isBound
            if (ipcMode) {
                val state = CoreIpcClient.executeObject("serviceState", JSONObject().put("includeContent", false))
                if (!state.optBoolean("running", false)) {
                    throw IllegalStateException("service is not started")
                }
            } else if (server == null || !server.running) {
                throw IllegalStateException("service is not started")
            }
            // A disconnect during validation already invalidated
            // this generation and notified; abort silently.
            if (!gate.isCurrent(generation)) return
            val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "rust-command-client").apply { isDaemon = true }
            }
            val created = Session(generation, ipcMode, executor)
            active = created
            val attached = synchronized(stateLock) {
                if (!gate.isCurrent(generation)) {
                    false
                } else {
                    session = created
                    if (ipcMode) {
                        CoreIpcClient.addEventListener(ipcEventListener)
                    } else {
                        RustCore.subscribe(subscriber)
                    }
                    true
                }
            }
            if (!attached) {
                executor.shutdownNow()
                return
            }
            // Fresh poll state before the initial snapshots.
            // Taking pollLock waits out an in-flight poll of the
            // previous session (bounded by the IPC snapshot
            // timeout) so its writes cannot interleave with ours.
            pollLock.lock()
            try {
                previousStatus = null
                previousConnections = emptyMap()
                connectionsResetPending = true
                lastGroupsJson = null
                lastOutboundsJson = null
            } finally {
                pollLock.unlock()
            }
            if (!gate.markConnected(generation)) {
                // Disconnect won the race and already detached;
                // detach again is a no-op for a successor session.
                detach(created)
                return
            }
            synchronized(callbackLock) {
                if (gate.isCurrent(generation)) handler?.connected()
            }
            if (!gate.isCurrent(generation)) return
            // Initial snapshots, mirroring libbox stream setup.
            // Each step re-checks the generation: a disconnect
            // or reconnect mid-setup stops this connect from
            // emitting into the handler.
            if (wants(Libbox.CommandLog)) {
                if (ipcMode) {
                    runCatching {
                        val init = CoreIpcClient.executeObject("logInit")
                        if (!gate.isCurrent(generation)) return@runCatching
                        handler?.setDefaultLogLevel(init.optInt("level"))
                        val logs = init.optJSONArray("logs") ?: JSONArray()
                        val buffered = (0 until logs.length()).map { index ->
                            val item = logs.getJSONObject(index)
                            LogEntry(item.optInt("level"), item.optString("message"))
                        }
                        if (buffered.isNotEmpty() && gate.isCurrent(generation)) {
                            handler?.writeLogs(logIterator(buffered))
                        }
                    }.onFailure { Log.w(TAG, "logInit failed", it) }
                } else {
                    val current = RustCore.activeServer
                    if (current == null || !current.running) {
                        disconnectInternal(true, "service stopped", generation)
                        return
                    }
                    handler?.setDefaultLogLevel(current.logLevel)
                    val buffered = RustCore.bufferedLogs()
                    if (buffered.isNotEmpty() && gate.isCurrent(generation)) {
                        handler?.writeLogs(logIterator(buffered))
                    }
                }
            }
            if (!gate.isCurrent(generation)) return
            if (wants(Libbox.CommandClashMode)) {
                runCatching {
                    val root = if (ipcMode) {
                        CoreIpcClient.executeObject("clashMode")
                    } else {
                        val current = RustCore.activeServer
                        check(current != null && current.running) { "service is not started" }
                        JSONObject(SingBoxNative.nativeClashMode(current.requireRunningHandle()))
                    }
                    if (!gate.isCurrent(generation)) return@runCatching
                    val modes = root.optJSONArray("mode_list")
                    val modeList = if (modes == null) {
                        emptyList()
                    } else {
                        (0 until modes.length()).map { modes.optString(it) }
                    }
                    handler?.initializeClashMode(
                        ListStringIterator(modeList),
                        root.optString("mode", ""),
                    )
                }.onFailure { Log.w(TAG, "initializeClashMode failed", it) }
            }
            if (!gate.isCurrent(generation)) return
            pollOnce(created)
            // Schedule under stateLock so disconnect's detach
            // (executor shutdown) cannot interleave: either the
            // tick is scheduled and then cancelled by shutdown,
            // or the session is already gone and we skip.
            synchronized(stateLock) {
                if (gate.isCurrent(generation) && session === created) {
                    created.executor.scheduleWithFixedDelay(
                        { runCatching { pollOnce(created) } },
                        POLL_INTERVAL_MS,
                        POLL_INTERVAL_MS,
                        TimeUnit.MILLISECONDS,
                    )
                }
            }
        } catch (error: Exception) {
            // Tear down only if this generation is still live.
            // If a disconnect/reconnect already superseded it,
            // that path owns teardown and this failure must not
            // disturb the newer session.
            if (gate.invalidate(generation) != null) {
                active?.let { detach(it) }
            }
            throw error
        }
    }

    fun disconnect() {
        disconnectInternal(notify = false, message = null, expectedGen = null)
    }

    /**
     * Invalidate the live session (or only [expectedGen] when
     * given, so a stale poll's failure cannot disconnect a
     * newer session) and detach its resources. In-flight
     * connect steps and polls for the invalidated generation
     * observe themselves as stale and stop emitting.
     */
    private fun disconnectInternal(notify: Boolean, message: String?, expectedGen: Long?) {
        val active = session
        val invalidated = gate.invalidate(expectedGen) ?: return
        if (active != null && active.generation == invalidated) {
            detach(active)
        } else {
            // Session ref not yet published (connect still
            // validating) or already replaced: clear it only
            // if it still belongs to the invalidated generation.
            synchronized(stateLock) {
                if (session?.generation == invalidated) {
                    session = null
                    RustCore.unsubscribe(subscriber)
                    CoreIpcClient.removeEventListener(ipcEventListener)
                }
            }
        }
        if (notify) {
            synchronized(callbackLock) { handler?.disconnected(message) }
        }
    }

    private fun pollOnce(active: Session) {
        var failure: Exception? = null
        pollLock.lock()
        try {
            if (!gate.isCurrent(active.generation)) return
            if (active.ipcMode) {
                try {
                    if (wants(Libbox.CommandStatus)) pollStatusIpc(active)
                    val frame = PollFrame(active)
                    if (wants(Libbox.CommandGroup)) pollGroups(force = false, active, frame)
                    if (wants(Libbox.CommandOutbounds)) pollOutbounds(active, frame)
                    if (wants(Libbox.CommandConnections)) pollConnectionsIpc(active)
                } catch (_: SnapshotBusy) {
                    // Backpressure or reload: preserve the session and the ledger baseline.
                } catch (error: CoreIpcTimeoutException) {
                    // Core alive but slow/hung on one op: skip
                    // this tick and keep the session. A dead
                    // core fails fast (binder death) below and
                    // still ends the stream.
                    Log.w(TAG, "snapshot poll timed out; keeping session", error)
                } catch (error: Exception) {
                    failure = error
                }
            } else {
                val server = RustCore.activeServer
                if (server == null || !server.running) {
                    // Never poll snapshots after stop: the kernel
                    // would lazily recreate an empty engine.
                    failure = IllegalStateException("service is not started")
                } else {
                    if (wants(Libbox.CommandStatus)) pollStatus(server, active)
                    val frame = PollFrame(active, server)
                    if (wants(Libbox.CommandGroup)) pollGroups(force = false, active, frame)
                    if (wants(Libbox.CommandOutbounds)) pollOutbounds(active, frame)
                    if (wants(Libbox.CommandConnections)) pollConnections(server, active)
                }
            }
        } finally {
            pollLock.unlock()
        }
        if (failure != null) {
            // Generation-scoped: if this poll was superseded
            // while it ran, its failure must not disconnect
            // the session that replaced it.
            disconnectInternal(
                notify = true,
                message = "service stopped",
                expectedGen = active.generation,
            )
        }
    }

    private fun pollStatusIpc(active: Session) {
        val status = Snapshots.statusFromJson(
            CoreIpcClient.executeObject("snapshotStatus"),
            previousStatus,
        )
        if (!gate.isCurrent(active.generation)) return
        previousStatus = status
        handler?.writeStatus(status)
    }

    // One frame per serialized tick. A forced selection refresh always
    // gets a new frame and cannot reuse the previous tick's data.
    private class PollFrame(val active: Session, val server: CommandServer? = RustCore.activeServer) {
        private val handle by lazy(LazyThreadSafetyMode.NONE) {
            checkNotNull(server).requireRunningHandle()
        }

        fun groups(): JSONArray = if (active.ipcMode) {
            CoreIpcClient.execute("snapshotGroups") as JSONArray
        } else {
            JSONArray(SingBoxNative.nativeGroups(handle))
        }

        val outbounds by lazy(LazyThreadSafetyMode.NONE) {
            runCatching {
                if (active.ipcMode) CoreIpcClient.execute("snapshotOutbounds") as JSONArray
                else JSONArray(SingBoxNative.nativeOutbounds(handle))
            }
        }
    }

    private fun pollConnectionsIpc(active: Session) {
        val array = CoreIpcClient.execute("snapshotConnections") as JSONArray
        emitConnectionEvents(active, Snapshots.connectionsFromJson(array))
    }

    private fun pollStatus(server: CommandServer, active: Session) {
        runCatching {
            val status = Snapshots.status(server.requireRunningHandle(), previousStatus)
            if (!gate.isCurrent(active.generation)) return@runCatching
            previousStatus = status
            handler?.writeStatus(status)
        }.onFailure { Log.w(TAG, "status poll failed", it) }
    }

    /**
     * Groups snapshot, serialized with every other poll under
     * [pollLock] (reentrant when called from [pollOnce]).
     * IPC failures propagate to the caller, which decides
     * between keeping the session (timeout) and ending it.
     */
    private fun pollGroups(force: Boolean, active: Session, frame: PollFrame) {
        pollLock.lock()
        try {
            if (!gate.isCurrent(active.generation)) return
            val array = frame.groups()
            val json = array.toString()
            if (!force && json == lastGroupsJson) return
            if (!gate.isCurrent(active.generation)) return
            val outbounds = frame.outbounds.getOrNull()
            if (!gate.isCurrent(active.generation)) return
            val delegate = ListIterator(Snapshots.groupsFromJson(array, outbounds))
            // If enrichment failed, retry it next tick even for unchanged groups.
            lastGroupsJson = if (outbounds != null) json else null
            handler?.writeGroups(object : OutboundGroupIterator {
                override fun hasNext(): Boolean = delegate.hasNext()
                override fun next(): OutboundGroup = delegate.next()
            })
        } catch (error: Exception) {
            if (active.ipcMode) throw error
            Log.w(TAG, "groups poll failed", error)
        } finally {
            pollLock.unlock()
        }
    }

    private fun pollOutbounds(active: Session, frame: PollFrame) {
        try {
            if (!gate.isCurrent(active.generation)) return
            val array = frame.outbounds.getOrThrow()
            val json = array.toString()
            if (json == lastOutboundsJson || !gate.isCurrent(active.generation)) return
            val delegate = ListIterator(Snapshots.outboundsFromJson(array))
            lastOutboundsJson = json
            handler?.writeOutbounds(object : OutboundGroupItemIterator {
                override fun hasNext(): Boolean = delegate.hasNext()
                override fun next(): OutboundGroupItem = delegate.next()
            })
        } catch (error: Exception) {
            if (active.ipcMode) throw error
            Log.w(TAG, "outbounds poll failed", error)
        }
    }

    private fun pollConnections(server: CommandServer, active: Session) {
        runCatching {
            emitConnectionEvents(active, Snapshots.connectionsFromJson(server.connectionSnapshot()))
        }.onFailure { if (it !is SnapshotBusy) Log.w(TAG, "connections poll failed", it) }
    }

    private fun emitConnectionEvents(active: Session, connections: List<Connection>) {
        if (!gate.isCurrent(active.generation)) return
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
        if ((events.isNotEmpty() || reset) && gate.isCurrent(active.generation)) {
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
        check(remote == null) { "remote command client unsupported" }
        RustCore.requireServer().closeConnections(id)
    }

    fun closeConnections() {
        if (useIpc()) {
            CoreIpcClient.execute("closeConnections")
            return
        }
        check(remote == null) { "remote command client unsupported" }
        RustCore.requireServer().closeConnections()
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
