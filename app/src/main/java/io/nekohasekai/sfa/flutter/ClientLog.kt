package io.nekohasekai.sfa.flutter

import android.content.Context
import io.nekohasekai.sfa.bg.CrashReportManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Client-side log, official sing-box level names, file-rotated
 * (1 MiB x 3) under filesDir/logs. Merged into the log page so
 * startup failures and client errors are visible next to kernel logs. */
object ClientLog {
    private const val MAX_BYTES = 1024L * 1024
    private const val KEEP = 3
    @Volatile private var dir: File? = null

    fun init(context: Context) {
        dir = File(context.filesDir, "logs").apply { mkdirs() }
    }

    @Synchronized
    fun append(level: String, message: String) {
        val d = dir ?: return
        runCatching {
            val file = File(d, "client.log")
            if (file.exists() && file.length() > MAX_BYTES) {
                for (i in KEEP - 1 downTo 1) {
                    val src = File(d, "client.$i.log")
                    if (src.exists()) src.renameTo(File(d, "client.${i + 1}.log"))
                }
                file.renameTo(File(d, "client.1.log"))
            }
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            file.appendText("$ts [$level] $message\n")
        }
    }

    fun entries(): List<Map<String, Any?>> {
        val d = dir ?: return emptyList()
        val lines = ArrayDeque<String>(200)
        for (i in KEEP downTo 0) {
            val file = File(d, if (i == 0) "client.log" else "client.$i.log")
            if (!file.isFile) continue
            runCatching {
                file.forEachLine { line ->
                    if (lines.size == 200) lines.removeFirst()
                    lines.addLast(line)
                }
            }
        }
        return lines.mapIndexed { index, line ->
            val level = Regex("""\[(\w+)]""").find(line)?.groupValues?.get(1) ?: "info"
            mapOf(
                "id" to -(index + 1),
                "level" to level,
                "message" to "[客户端] $line",
                "receivedAt" to System.currentTimeMillis(),
            )
        }
    }

    fun clear() {
        val d = dir ?: return
        runCatching { d.listFiles()?.forEach { it.delete() } }
    }

    /** Latest CPU sampler output for both processes (.110 diagnostic). */
    fun cpuSample(context: Context): String {
        val dir = File(context.getExternalFilesDir(null), "cpu-sample")
        val parts = listOf("ui", "core").mapNotNull { label ->
            val f = File(dir, "latest-$label.log")
            if (f.isFile && f.length() > 0) {
                "===== $label (${f.name}) =====\n" +
                    runCatching { f.readText().takeLast(60000) }.getOrDefault("")
            } else null
        }
        return if (parts.isEmpty()) "" else parts.joinToString("\n\n")
    }

    fun crashReports(context: Context): List<Map<String, Any?>> {
        val roots = listOf(
            File(context.filesDir, "crash_reports"),
            File(context.getExternalFilesDir(null), "crash_reports"),
        )
        val out = mutableListOf<Map<String, Any?>>()
        for (root in roots) {
            root.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.lastModified() }
                ?.forEach { report ->
                    val text = report.walkTopDown().filter { it.isFile && it.name.endsWith(".log") }
                        .joinToString("\n") { runCatching { it.readText().take(20000) }.getOrDefault("") }
                    if (text.isNotBlank()) out.add(mapOf("name" to report.name, "text" to text))
                }
        }
        // Viewing the list counts as reading: clear the unread gate
        // that otherwise skips boot auto-start forever.
        CrashReportManager.markAllAsRead()
        // Pending native/JVM crash files not yet archived.
        for (name in listOf("crash.log", "CrashReport-JVM.log")) {
            val f = File(context.filesDir, name)
            if (f.exists() && f.length() > 0) {
                out.add(mapOf("name" to name, "text" to runCatching { f.readText().take(20000) }.getOrDefault("")))
            }
        }
        return out
    }
}
