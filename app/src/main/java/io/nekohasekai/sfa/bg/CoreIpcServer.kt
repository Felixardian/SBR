package io.nekohasekai.sfa.bg

import android.os.ParcelFileDescriptor
import android.util.Log
import com.sbr.box.core.SingBoxNative
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.LogEntry
import io.nekohasekai.libbox.RustCore
import org.json.JSONArray
import org.json.JSONObject
import io.nekohasekai.libbox.SnapshotBusy
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Core-side IPC executor (process separation batch 1).
 *
 * Runs in the service (:core) process behind [ServiceBinder]:
 * every UI-originated kernel operation arrives as one JSON
 * request {"op": ...} and is executed against the in-process
 * [RustCore]/[CommandServer] exactly where the UI used to call
 * them directly. The reply envelope is streamed through a pipe
 * (see IService.execute) so snapshots of any size are safe.
 *
 * Push events (logs, clash mode, selector changes, log clear,
 * service stop) are forwarded from [RustCore.Subscriber] to the
 * registered UI callbacks as small JSON objects.
 */
internal object CoreIpcServer {
    private const val TAG = "CoreIpcServer"

    private val sinks = java.util.concurrent.CopyOnWriteArrayList<(String, String) -> Unit>()

    @Synchronized
    fun attach(sink: (String, String) -> Unit) {
        if (sinks.addIfAbsent(sink) && sinks.size == 1) RustCore.subscribe(subscriber)
    }

    @Synchronized
    fun detach(sink: (String, String) -> Unit) {
        if (sinks.remove(sink) && sinks.isEmpty()) RustCore.unsubscribe(subscriber)
    }

    private val subscriber = object : RustCore.Subscriber {
        override fun onLog(entry: LogEntry) {
            emit(
                JSONObject()
                    .put("type", "log")
                    .put("level", entry.level)
                    .put("message", entry.message),
            )
        }

        override fun onClashMode(mode: String) {
            emit(JSONObject().put("type", "clashMode").put("mode", mode))
        }

        override fun onSelect(group: String, member: String) {
            emit(
                JSONObject()
                    .put("type", "select")
                    .put("group", group)
                    .put("member", member),
            )
        }

        override fun onLogsCleared() {
            emit(JSONObject().put("type", "logsCleared"))
        }

        override fun onServiceStopped() {
            emit(JSONObject().put("type", "serviceStopped"))
        }
    }

    fun emitDashboardChanged(generation: Long) {
        emit(
            JSONObject()
                .put("type", "dashboardChanged")
                .put("generation", generation),
        )
    }

    private fun emit(event: JSONObject) {
        if (sinks.isEmpty()) return
        val json = event.toString()
        for (sink in sinks) {
            runCatching { sink(event.optString("type"), json) }
                .onFailure { Log.w(TAG, "event emit failed", it) }
        }
    }

    /**
     * Execute one request only after reserving reply capacity. Refusing a
     * saturated pipe BEFORE dispatch avoids replaying a completed mutation.
     */
    private val slots = Semaphore(12)
    private val replies = ThreadPoolExecutor(
        4, 4, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(12),
        java.util.concurrent.ThreadFactory { task ->
            Thread(task, "core-ipc-reply").apply { isDaemon = true }
        },
    ).apply { allowCoreThreadTimeOut(true) }

    fun execute(requestJson: String): ParcelFileDescriptor {
        check(slots.tryAcquire()) { "core IPC reply capacity exhausted" }
        var submitted = false
        var pipe: Array<ParcelFileDescriptor>? = null
        try {
            val ends = ParcelFileDescriptor.createPipe()
            pipe = ends
            val envelope = try {
                val result = dispatch(JSONObject(requestJson))
                JSONObject().put("ok", true).put("result", result ?: JSONObject.NULL)
            } catch (error: Throwable) {
                JSONObject().put("ok", false).put("busy", error is SnapshotBusy)
                    .put("error", error.message ?: error.javaClass.simpleName)
            }
            replies.execute {
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(ends[1]).bufferedWriter(Charsets.UTF_8).use {
                        it.write(envelope.toString())
                    }
                } catch (_: Exception) {
                    // A reader can time out and close its end.
                    Log.w(TAG, "reply pipe closed before delivery")
                } finally {
                    runCatching { ends[1].close() }
                    slots.release()
                }
            }
            submitted = true
            return ends[0]
        } finally {
            if (!submitted) {
                pipe?.forEach { runCatching { it.close() } }
                slots.release()
            }
        }
    }

    private fun server(): CommandServer = RustCore.requireServer()

    private fun handle(): Long = server().requireRunningHandle()

    private fun dispatch(request: JSONObject): Any? {
        return when (val op = request.optString("op")) {
            "ping" -> JSONObject().put("pong", true)
            "serviceState" -> serviceState(request.optBoolean("includeContent", true))
            "startedAt" -> {
                val active = RustCore.activeServer
                JSONObject().put(
                    "startedAt",
                    if (active != null && active.running) active.startedAtSeconds else 0L,
                )
            }
            "snapshotStatus" -> JSONObject(SingBoxNative.nativeStatus(handle()))
            "snapshotGroups" -> JSONArray(SingBoxNative.nativeGroups(handle()))
            "snapshotOutbounds" -> JSONArray(SingBoxNative.nativeOutbounds(handle()))
            "snapshotConnections" -> server().connectionSnapshot()
            "clashMode" -> JSONObject(SingBoxNative.nativeClashMode(handle()))
            "logInit" -> {
                val active = server()
                val logs = JSONArray()
                RustCore.bufferedLogs().forEach { entry ->
                    logs.put(
                        JSONObject()
                            .put("level", entry.level)
                            .put("message", entry.message),
                    )
                }
                JSONObject()
                    .put("level", active.logLevel)
                    .put("logs", logs)
            }
            "select" -> {
                SingBoxNative.nativeSelectOutbound(
                    handle(),
                    request.getString("group"),
                    request.getString("member"),
                )
                null
            }
            "urlTest" -> {
                SingBoxNative.nativeUrlTest(handle(), request.getString("group"))
                null
            }
            "fetchVia" -> JSONObject().put(
                "body",
                SingBoxNative.nativeFetchViaOutbound(
                    handle(),
                    request.getString("outbound"),
                    request.getString("url"),
                ),
            )
            "fetchRouted" -> JSONObject().put(
                "body",
                SingBoxNative.nativeFetchRouted(handle(), request.getString("url")),
            )
            "setClashMode" -> {
                SingBoxNative.nativeSetClashMode(handle(), request.getString("mode"))
                null
            }
            "clearLogs" -> {
                SingBoxNative.nativeClearLogs(handle())
                RustCore.dispatchLogsCleared()
                null
            }
            "closeConnection" -> {
                server().closeConnections(request.getString("id"))
                null
            }
            "closeConnections" -> {
                server().closeConnections()
                null
            }
            "reload" -> {
                val active = server()
                check(active.running) { "service is not started" }
                active.reloadFromHandler()
                null
            }
            "stop" -> {
                server().stopFromHandler()
                null
            }
            "stun" -> JSONObject(
                SingBoxNative.nativeStunTest(
                    handle(),
                    request.getString("server"),
                    request.optString("outbound", ""),
                ).toString(),
            )
            "tailscaleStatus" -> JSONObject(SingBoxNative.nativeTailscaleStatus(handle()))
            "memoryStats" -> {
                val memory = android.os.Debug.MemoryInfo()
                android.os.Debug.getMemoryInfo(memory)
                val rss = runCatching {
                    java.io.File("/proc/self/status").useLines { lines ->
                        lines.firstOrNull { it.startsWith("VmRSS:") }
                            ?.filter { it.isDigit() }?.toLongOrNull()?.times(1024L)
                    }
                }.getOrNull()
                JSONObject().put("rss", rss).put("pss", memory.totalPss * 1024L)
                    .put("cpuMs", android.os.Process.getElapsedCpuTime())
                    .put("kernel", RustCore.activeServer?.memoryStats()?.let { JSONObject(it) })
            }
            "clearMemoryCaches" -> server().clearMemoryCaches()?.let { JSONObject(it) }
            "listProviders" -> JSONObject(server().listUIProviders())
            "updateProvider" -> {
                server().updateUIProvider(request.getString("tag"))
                null
            }
            "refreshRuleSet" -> {
                val task = server().newUIRuleSetUpdateTask(request.getString("tag"))
                try {
                    task.run()
                } finally {
                    task.close()
                }
                null
            }
            "diagRoute" -> JSONObject(server().testUIRouteMatch(request.getString("request")))
            "diagProbe" -> JSONObject(server().probeUIEndpoint(request.getString("request")))
            "diagDns" -> JSONObject(server().queryUIDNS(request.getString("request")))
            "diagClearDns" -> {
                server().clearUIDNSCache()
                null
            }
            "warpRegister" -> {
                // Running-service WARP registration: the task is
                // created and executed here so its traffic routes
                // through the running outbounds; only the resulting
                // node JSON crosses back to the UI process.
                val task = server().newUIWARPRegistrationTask()
                try {
                    val node = if (request.optBoolean("wireGuard", false)) {
                        task.registerWireGuard(request.getString("name"))
                    } else {
                        task.register(request.getString("name"), request.optInt("version", 0))
                    }
                    JSONObject().put("node", node)
                } finally {
                    task.close()
                }
            }
            else -> error("unknown core ipc op: $op")
        }
    }

    /**
     * Service-process state the UI used to read from BoxService
     * statics. dashboardContent is the running profile content
     * (needed by rule-set/provider guards); it can be large,
     * which is exactly why replies stream through a pipe.
     */
    private fun serviceState(includeContent: Boolean): JSONObject {
        val snapshot = BoxService.currentSnapshot
        val (dashboard, version) = BoxService.dashboardSnapshot()
        return JSONObject()
            .put("status", snapshot.status.ordinal)
            .put("statusGeneration", snapshot.generation)
            .put("foregroundPromoted", BoxService.foregroundPromoted)
            .put("foregroundError", BoxService.foregroundError ?: JSONObject.NULL)
            .put("hasLiveTunFd", BoxService.hasLiveTunFd)
            .put("isApplyingProfile", BoxService.isApplyingProfile)
            .put("dashboardProfileId", dashboard?.profileId ?: -1L)
            .put("dashboardContent", if (includeContent) dashboard?.content ?: JSONObject.NULL else JSONObject.NULL)
            .put("dashboardGeneration", version)
            .put("running", RustCore.activeServer?.running == true)
    }
}
