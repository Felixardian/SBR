package io.nekohasekai.sfa.backend.log

import org.junit.Assert.*
import org.junit.Test

class LogTailTest {
    @Test fun oneDemandWindowDoesNotAccumulate() {
        val batch = List(3001) { LogEntryData(LogLevel.INFO, it.toString(), it.toLong()) }
        val visible = LogTailView.project(batch, LogLevel.INFO)
        assertEquals(500, visible.size)
        assertEquals("2501", visible.first().entry.message)
        assertEquals(3000L, visible.last().receivedAt)
        assertTrue(LogTailView.project(emptyList(), null).isEmpty())
        assertEquals(500, LogTailView.project(batch, null).size)
    }

    @Test fun filtersAndStripsAnsi() {
        val lines = listOf(LogEntryData(LogLevel.TRACE, "x"), LogEntryData(LogLevel.ERROR, "\u001b[31merr"))
        assertEquals("err", LogTailView.project(lines, LogLevel.INFO).single().entry.message)
    }
}
