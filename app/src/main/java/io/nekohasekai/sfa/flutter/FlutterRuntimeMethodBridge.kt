package io.nekohasekai.sfa.flutter

import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

/**
 * Runtime commands exposed to Flutter: service lifecycle, proxy-group
 * selection, and connection/log subscriptions.
 *
 * Stream collection and ViewModel visibility remain owned by
 * [FlutterRuntimeSubscriptions]; this bridge preserves the existing channel
 * methods and their synchronous/asynchronous completion behavior.
 */
internal class FlutterRuntimeMethodBridge(
    private val host: BoxHost,
    private val groupsViewModel: GroupsViewModel,
    private val subscriptions: FlutterRuntimeSubscriptions,
    private val scope: CoroutineScope,
) {
    fun handleMethodCall(call: MethodCall, result: MethodChannel.Result): Boolean {
        when (call.method) {
            "service.start" -> {
                host.startService()
                result.success(true)
            }
            "service.stop" -> {
                host.stopService()
                result.success(true)
            }
            "groups.select" -> scope.launch {
                runCatching {
                    val group = requireNotNull(call.argument<String>("group")) { "Proxy group is required" }
                    val outbound = requireNotNull(call.argument<String>("outbound")) { "Outbound is required" }
                    FlutterWireFormat.validateGroupSelection(groupsViewModel.uiState.value.groups, group, outbound)
                    withContext(Dispatchers.IO) {
                        CommandTarget.standaloneClient().selectOutbound(group, outbound)
                    }
                }.onSuccess {
                    withContext(Dispatchers.Main.immediate) { result.success(true) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("group_select_failed", error.message ?: "Unable to select outbound", null)
                    }
                }
            }
            "mode.set" -> scope.launch {
                runCatching {
                    val mode = requireNotNull(call.argument<String>("mode")) { "Mode is required" }
                    require(mode.isNotBlank()) { "Mode is required" }
                    withContext(Dispatchers.IO) {
                        CommandTarget.standaloneClient().setClashMode(mode)
                    }
                }.onSuccess {
                    withContext(Dispatchers.Main.immediate) { result.success(true) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("mode_set_failed", error.message ?: "Unable to set mode", null)
                    }
                }
            }
            "groups.urlTest" -> scope.launch {
                runCatching {
                    val group = requireNotNull(call.argument<String>("group")) { "Proxy group is required" }
                    require(group.isNotBlank()) { "Proxy group is required" }
                    // The runtime group list is authoritative; testing a
                    // stale tag would silently probe nothing in the kernel.
                    check(groupsViewModel.uiState.value.groups.any { it.tag == group }) {
                        "Proxy group no longer exists; refresh and retry"
                    }
                    withContext(Dispatchers.IO) {
                        // Blocking in the kernel until probes finish;
                        // delays land in the groups snapshot stream.
                        CommandTarget.standaloneClient().urlTest(group)
                    }
                }.onSuccess {
                    withContext(Dispatchers.Main.immediate) { result.success(true) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("group_url_test_failed", error.message ?: "Unable to test proxy group", null)
                    }
                }
            }
            "connections.start" -> {
                subscriptions.startConnections()
                result.success(true)
            }
            "connections.stop" -> {
                subscriptions.stopConnections()
                result.success(true)
            }
            "connections.snapshot" -> result.success(subscriptions.connectionsSnapshot())
            "app.info" -> scope.launch {
                val pkg = call.argument<String>("packageName").orEmpty()
                val info = withContext(Dispatchers.IO) { AppIconCache.appInfo(host, pkg) }
                withContext(Dispatchers.Main.immediate) { result.success(info) }
            }
            "app.memory" -> scope.launch {
                val info = withContext(Dispatchers.IO) { AppMemoryInfo.read() }
                withContext(Dispatchers.Main.immediate) { result.success(info) }
            }
            "app.batteryStatus" -> result.success(host.isIgnoringBatteryOptimizations())
            "app.batteryRequest" -> scope.launch {
                val granted = host.requestIgnoreBatteryOptimization()
                withContext(Dispatchers.Main.immediate) { result.success(granted) }
            }
            "app.memoryClear" -> scope.launch {
                val cleared = withContext(Dispatchers.IO) { AppMemoryInfo.clearCaches() }
                withContext(Dispatchers.Main.immediate) { result.success(cleared) }
            }
            "logs.start" -> {
                subscriptions.startLogs()
                result.success(true)
            }
            "logs.stop" -> {
                subscriptions.stopLogs()
                result.success(true)
            }
            "logs.snapshot" -> result.success(subscriptions.logsSnapshot())
            "logs.crashReports" -> result.success(ClientLog.crashReports(host))
            // Sent by the crash report dialog after it closes, i.e.
            // after the user has seen the reports. Clearing the
            // unread markers here is what lets BootReceiver
            // auto-start again on the next boot.
            "logs.markCrashReportsRead" -> result.success(
                io.nekohasekai.sfa.bg.CrashReportManager.markAllAsRead(),
            )
            "logs.clear" -> {
                subscriptions.clearLogs()
                result.success(true)
            }
            else -> return false
        }
        return true
    }
}

/** App launcher icons for the connections/traffic pages, PNG bytes cached per package. */
internal object AppIconCache {
    // Memory governance: bounded LRU (was unbounded); icons
    // are 96px PNGs, 128 entries stay well under a few MB.
    private const val MAX_ENTRIES = 128
    private val cache = object : java.util.LinkedHashMap<String, ByteArray>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, ByteArray>,
        ): Boolean = size > MAX_ENTRIES
    }
    private val missing = linkedSetOf<String>()

    fun clear() {
        synchronized(cache) {
            cache.clear()
            missing.clear()
        }
    }

    fun appInfo(context: android.content.Context, packageName: String): Map<String, Any?> {
        val label = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault("")
        return mapOf("icon" to iconPng(context, packageName), "label" to label)
    }

    private fun iconPng(context: android.content.Context, packageName: String): ByteArray? {
        if (packageName.isBlank() || synchronized(cache) { packageName in missing }) return null
        synchronized(cache) { cache[packageName] }?.let { return it }
        val bytes = runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            val size = 96
            val bitmap = android.graphics.Bitmap.createBitmap(
                size, size, android.graphics.Bitmap.Config.ARGB_8888,
            )
            val canvas = android.graphics.Canvas(bitmap)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            val out = java.io.ByteArrayOutputStream()
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }.getOrNull()
        if (bytes == null) {
            synchronized(cache) {
                if (missing.size >= MAX_ENTRIES) missing.remove(missing.first())
                missing.add(packageName)
            }
        } else {
            synchronized(cache) { cache[packageName] = bytes }
        }
        return bytes
    }
}

/** UI RSS/PSS/heaps in bytes; :core is sampled separately through Binder. */
internal object AppMemoryInfo {
    fun read(): Map<String, Any?> {
        val status = runCatching {
            java.io.File("/proc/self/status").useLines { lines ->
                lines.mapNotNull { line ->
                    val key = line.substringBefore(':')
                    if (key in setOf("VmRSS", "RssAnon", "RssFile", "RssShmem")) {
                        key to (line.filter { it.isDigit() }.toLongOrNull()?.times(1024) ?: 0L)
                    } else null
                }.toMap()
            }
        }.getOrNull() ?: emptyMap()
        val memoryInfo = android.os.Debug.MemoryInfo()
        android.os.Debug.getMemoryInfo(memoryInfo)
        val runtime = Runtime.getRuntime()
        return mapOf(
            "rss" to (status["VmRSS"] ?: 0L),
            "cpuMs" to android.os.Process.getElapsedCpuTime(),
            "rssAnon" to (status["RssAnon"] ?: 0L),
            "rssFile" to (status["RssFile"] ?: 0L),
            "rssShmem" to (status["RssShmem"] ?: 0L),
            "pss" to memoryInfo.totalPss.toLong() * 1024,
            "pssNative" to memoryInfo.nativePss.toLong() * 1024,
            "pssDalvik" to memoryInfo.dalvikPss.toLong() * 1024,
            "pssOther" to memoryInfo.otherPss.toLong() * 1024,
            "graphics" to ((memoryInfo.getMemoryStat("summary.graphics")?.toLongOrNull() ?: 0L) * 1024),
            "swap" to ((memoryInfo.getMemoryStat("summary.total-swap")?.toLongOrNull() ?: 0L) * 1024),
            "nativeHeap" to android.os.Debug.getNativeHeapAllocatedSize(),
            "nativeHeapTotal" to android.os.Debug.getNativeHeapSize(),
            "javaHeap" to (runtime.totalMemory() - runtime.freeMemory()),
            "javaHeapMax" to runtime.maxMemory(),
        ) + kernelStats()
    }

    /** Kernel statistics merged flat; absent when the service is stopped. */
    private fun kernelStats(): Map<String, Any?> {
        // Kernel stats come from the :core process; absent or
        // stopped degrades to the host-only snapshot as before.
        val sample = runCatching {
            io.nekohasekai.libbox.CoreIpcClient.executeObject("memoryStats")
        }.getOrNull() ?: return emptyMap()
        return runCatching {
            val out = mutableMapOf<String, Any?>()
            for (field in listOf("rss", "pss", "cpuMs")) {
                if (!sample.isNull(field)) out["core_$field"] = sample.getLong(field)
            }
            val obj = sample.optJSONObject("kernel") ?: return@runCatching out
            out["kernelRunning"] = true
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                out["kernel_$key"] = when (val value = obj.get(key)) {
                    is Number -> value.toLong()
                    is Boolean -> value
                    else -> value.toString()
                }
            }
            out
        }.getOrDefault(emptyMap())
    }

    /**
     * Real cleanup for the memory page broom button: host icon
     * cache, kernel releasable caches, log buffer, and a GC hint.
     * Running connections and config are untouched. Returns what
     * was cleared; Dart also clears its ImageCache/icon bytes.
     */
    fun clearCaches(): Map<String, Any?> {
        AppIconCache.clear()
        val kernel = runCatching {
            io.nekohasekai.libbox.CoreIpcClient.execute("clearMemoryCaches")?.toString()
        }.getOrNull()
        // Log-clear broadcast originates in the core (clearLogs op
        // dispatches there and returns as a push event); when the
        // service is stopped there is no core buffer to clear.
        runCatching { io.nekohasekai.libbox.CoreIpcClient.execute("clearLogs") }
        System.gc()
        return mapOf(
            "hostIconCache" to true,
            "logs" to true,
            "kernel" to (kernel ?: ""),
        )
    }
}
