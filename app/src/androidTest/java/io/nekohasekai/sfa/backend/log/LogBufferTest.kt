package io.nekohasekai.sfa.backend.log

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LogBufferTest {
    @Test
    fun logLevelAllowsOnlyConfiguredAndAbove() {
        assertTrue(LogLevel.INFO.allows(LogLevel.INFO))
        assertTrue(LogLevel.INFO.allows(LogLevel.ERROR))
        assertFalse(LogLevel.INFO.allows(LogLevel.DEBUG))
        assertFalse(LogLevel.INFO.allows(LogLevel.TRACE))
        assertTrue(LogLevel.TRACE.allows(LogLevel.TRACE))
        assertFalse(LogLevel.PANIC.allows(LogLevel.INFO))
    }

    @Test
    fun logBufferRetainsConfiguredLevelOnly() {
        val entries = listOf(
            LogEntryData(LogLevel.INFO, "info"),
            LogEntryData(LogLevel.TRACE, "trace"),
            LogEntryData(LogLevel.ERROR, "error"),
        )
        assertEquals(listOf("info", "error"), LogTailView.project(entries, LogLevel.INFO).map { it.entry.message })
    }
}
