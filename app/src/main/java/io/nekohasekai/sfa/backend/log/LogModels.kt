package io.nekohasekai.sfa.backend.log

import io.nekohasekai.libbox.LOG_WINDOW

data class LogEntryData(val level: LogLevel, val message: String, val receivedAt: Long = 0)
data class ProcessedLogEntry(val id: Long, val entry: LogEntryData, val receivedAt: Long)
data class LogUiState(
    val logs: List<ProcessedLogEntry> = emptyList(),
    val defaultLogLevel: LogLevel? = null,
)

enum class LogLevel(val label: String, val priority: Int) {
    Default("Default", 7), PANIC("Panic", 0), FATAL("Fatal", 1), ERROR("Error", 2),
    WARNING("Warn", 3), INFO("Info", 4), DEBUG("Debug", 5), TRACE("Trace", 6);

    companion object {
        fun from(priority: Int) = entries.firstOrNull { it.priority == priority } ?: Default
    }

    /** True when [level] is at or above this configured level. */
    fun allows(level: LogLevel): Boolean = level.priority <= priority
}

/** Stateless projection. The existing UI state owns the sole display window. */
internal object LogTailView {
    private val ansi = Regex("\u001B\\[[;\\d]*m")

    fun project(entries: List<LogEntryData>, configured: LogLevel?): List<ProcessedLogEntry> =
        entries.takeLast(LOG_WINDOW).mapIndexedNotNull { index, entry ->
            if (configured != null && !configured.allows(entry.level)) return@mapIndexedNotNull null
            ProcessedLogEntry(
                index.toLong() + 1,
                entry.copy(message = entry.message.replace(ansi, "")),
                entry.receivedAt,
            )
        }
}
