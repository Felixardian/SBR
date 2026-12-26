package io.nekohasekai.sfa.bg

import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.Application
import com.sbr.box.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private const val METADATA_FILE_NAME = "metadata.json"
private const val JVM_LOG_FILE_NAME = "jvm.log"
private const val CRASH_REPORTS_DIR_NAME = "crash_reports"

data class CrashReport(
    val id: String,
    val date: Date,
    val directory: File,
    val isRead: Boolean,
)

object CrashReportManager {
    private const val GO_LOG_FILE_NAME = "go.log"
    private const val CONFIG_FILE_NAME = "configuration.json"
    private const val READ_MARKER_FILE_NAME = ".read"
    // Pending files are per-process: UI and :core crashes must
    // not overwrite each other. Archiving happens only in the
    // main process (see install), scanning every suffix.
    private fun pendingCrashFile(suffix: String) = "CrashReport-JVM$suffix.log"
    private fun pendingMetadataFile(suffix: String) = "CrashReport-JVM$suffix-metadata.json"
    private val processSuffix: String
        get() = if (Application.isCoreProcess) "-core" else "-main"
    private val allSuffixes = listOf("", "-main", "-core")

    private val timestampFormat = SimpleDateFormat("yyyy-MM-dd'T'HH-mm-ss", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    private lateinit var workingDir: File
    private lateinit var baseDir: File
    private val archiveAccess = Any()

    private val _unreadCount = MutableStateFlow(0)
    val unreadCount: StateFlow<Int> = _unreadCount

    fun install(workingDir: File, baseDir: File) {
        this.workingDir = workingDir
        this.baseDir = baseDir
        // Archiving copy+deletes pending files; doing it in both
        // processes races. Only the main process archives; :core
        // just installs its handler and writes its pending file.
        if (!Application.isCoreProcess) {
            synchronized(archiveAccess) {
                archivePendingJvmCrashReport()
                archivePendingNativeCrashReport()
            }
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            writePendingJvmCrashReport(thread, throwable)
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun writePendingJvmCrashReport(thread: Thread, throwable: Throwable) {
        try {
            val writer = StringWriter()
            throwable.printStackTrace(PrintWriter(writer))
            File(workingDir, pendingCrashFile(processSuffix)).writeText(writer.toString())
            val metadata = JSONObject().apply {
                put("source", "Application")
                put("crashedAt", formatTimestampISO8601(Date()))
                put("exceptionName", throwable.javaClass.name)
                put("exceptionReason", throwable.message ?: "")
                put("processName", Application.application.packageName + processSuffix)
                put("appVersion", BuildConfig.VERSION_CODE.toString())
                put("appMarketingVersion", BuildConfig.VERSION_NAME)
                runCatching {
                    put("coreVersion", Libbox.version())
                    put("goVersion", Libbox.goVersion())
                }
            }
            File(workingDir, pendingMetadataFile(processSuffix)).writeText(metadata.toString())
        } catch (_: Throwable) {
        }
    }

    /**
     * Mark every archived report read; returns true when no unread
     * report remains. Called after the user has actually viewed the
     * crash reports: this is what clears the BootReceiver gate, so
     * the next boot auto-starts again. Reports still pending archive
     * are deliberately not marked -- the user has not seen them;
     * they archive on the next launch and gate that boot instead.
     */
    fun markAllAsRead(): Boolean {
        if (!::workingDir.isInitialized) return true
        synchronized(archiveAccess) {
            scanCrashReports()
                .filter { !it.isRead }
                .forEach { report ->
                    runCatching {
                        File(report.directory, READ_MARKER_FILE_NAME).createNewFile()
                    }
                }
            _unreadCount.value = scanCrashReports().count { !it.isRead }
            return _unreadCount.value == 0
        }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        // install() never ran when external storage was unavailable;
        // there is no report directory to scan then, and BootReceiver
        // must not lose auto-start to an uninitialized lateinit.
        if (!::workingDir.isInitialized) {
            _unreadCount.value = 0
            return@withContext
        }
        synchronized(archiveAccess) {
            if (!Application.isCoreProcess) {
                archivePendingJvmCrashReport()
                archivePendingNativeCrashReport()
            }
            val reports = scanCrashReports()
            _unreadCount.value = reports.count { !it.isRead }
        }
    }


    private fun archivePendingJvmCrashReport() {
        for (suffix in allSuffixes) {
            archivePendingJvmCrashReport(suffix)
        }
    }

    private fun archivePendingJvmCrashReport(suffix: String) {
        val crashFile = File(workingDir, pendingCrashFile(suffix))
        val metadataFile = File(workingDir, pendingMetadataFile(suffix))
        val configFile = File(baseDir, CONFIG_FILE_NAME)
        if (!crashFile.exists()) return
        val content = crashFile.readText().trim()
        if (content.isEmpty()) {
            crashFile.delete()
            metadataFile.delete()
            configFile.delete()
            return
        }
        val crashDate = Date(crashFile.lastModified())
        val reportDir = nextAvailableReportDir(crashDate)
        reportDir.mkdirs()
        crashFile.copyTo(File(reportDir, JVM_LOG_FILE_NAME), overwrite = true)
        crashFile.delete()
        if (metadataFile.exists()) {
            metadataFile.copyTo(File(reportDir, METADATA_FILE_NAME), overwrite = true)
            metadataFile.delete()
        }
        if (configFile.exists()) {
            val configContent = runCatching { configFile.readText() }.getOrNull()?.trim()
            if (!configContent.isNullOrEmpty()) {
                configFile.copyTo(File(reportDir, CONFIG_FILE_NAME), overwrite = true)
            }
            configFile.delete()
        }
    }

    /** Rust kernel panic hook appends to crash.log in the working
     * directory; archive it as the native crash log so it is
     * visible on the crash report page after a native crash. */
    private fun archivePendingNativeCrashReport() {
        runCatching {
            val crashFile = File(workingDir, "crash.log")
            if (!crashFile.exists() || crashFile.length() == 0L) return
            val crashDate = Date(crashFile.lastModified())
            val reportDir = nextAvailableReportDir(crashDate)
            reportDir.mkdirs()
            crashFile.copyTo(File(reportDir, GO_LOG_FILE_NAME), overwrite = true)
            crashFile.delete()
            val metadata = JSONObject().apply {
                put("source", "RustCore")
                put("crashedAt", formatTimestampISO8601(crashDate))
                put("exceptionName", "native panic")
                put("appVersion", BuildConfig.VERSION_CODE.toString())
                put("appMarketingVersion", BuildConfig.VERSION_NAME)
            }
            File(reportDir, METADATA_FILE_NAME).writeText(metadata.toString())
        }
    }

    private fun scanCrashReports(): List<CrashReport> {
        val crashReportsDir = File(workingDir, CRASH_REPORTS_DIR_NAME)
        if (!crashReportsDir.isDirectory) return emptyList()
        val directories = crashReportsDir.listFiles { file -> file.isDirectory } ?: return emptyList()
        return directories.mapNotNull { dir ->
            val date = parseTimestamp(dir.name) ?: return@mapNotNull null
            CrashReport(
                id = dir.name,
                date = date,
                directory = dir,
                isRead = File(dir, READ_MARKER_FILE_NAME).exists(),
            )
        }.sortedByDescending { it.date }
    }
    private fun nextAvailableReportDir(date: Date): File {
        val crashReportsDir = File(workingDir, CRASH_REPORTS_DIR_NAME)
        val baseName = timestampFormat.format(date)
        var index = 0
        while (true) {
            val suffix = if (index == 0) "" else "-$index"
            val dir = File(crashReportsDir, baseName + suffix)
            if (!dir.exists()) return dir
            index++
        }
    }

    private fun parseTimestamp(name: String): Date? {
        val components = name.split("-")
        val baseName = if (components.size > 5 && components.last().toIntOrNull() != null) {
            components.dropLast(1).joinToString("-")
        } else {
            name
        }
        return try {
            timestampFormat.parse(baseName)
        } catch (_: ParseException) {
            null
        }
    }

    private fun formatTimestampISO8601(date: Date): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return format.format(date)
    }
}
