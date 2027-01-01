package com.sbr.nativeapp

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ActivityPagesTest {
    private fun at(hour: Int, minute: Int, second: Int = 0): Long =
        LocalDateTime.of(2027, 1, 1, hour, minute, second)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun row(host: String, outbound: String = "proxy", network: String = "tcp",
        up: Long = 0, down: Long = 0, seenAt: Long = at(10, 0)) =
        ConnRow(host, outbound, network, up, down, seenAt)

    @Test fun connectionsGroupByMinuteAndSort() {
        val rows = listOf(
            row("a.example", seenAt = at(10, 1, 30)),
            row("b.example", seenAt = at(10, 0, 10)),
            row("c.example", seenAt = at(10, 1, 5)),
            row("d.example", network = "udp", seenAt = at(10, 2)),
        )
        val newest = connectionGroups(rows, "", "", ConnSort.NEWEST)
        assertEquals(listOf("10:02", "10:01", "10:00"), newest.map { it.first })
        assertEquals(listOf("a.example", "c.example"), newest[1].second.map { it.host })

        val oldest = connectionGroups(rows, "", "", ConnSort.OLDEST)
        assertEquals(listOf("10:00", "10:01", "10:02"), oldest.map { it.first })
        assertEquals(listOf("c.example", "a.example"), oldest[1].second.map { it.host })

        // Network filter and query compose.
        val udp = connectionGroups(rows, "", "udp", ConnSort.NEWEST)
        assertEquals(listOf("d.example"), udp.single().second.map { it.host })
        val queried = connectionGroups(rows, "B.EXAMPLE", "", ConnSort.NEWEST)
        assertEquals(listOf("b.example"), queried.single().second.map { it.host })
    }

    @Test fun connectionsSortByTrafficWithinMinuteGroups() {
        val rows = listOf(
            row("small.example", up = 10, seenAt = at(10, 1)),
            row("big.example", up = 900, down = 100, seenAt = at(10, 0)),
            row("mid.example", down = 50, seenAt = at(10, 1)),
        )
        val groups = connectionGroups(rows, "", "", ConnSort.TRAFFIC)
        assertEquals(listOf("10:01", "10:00"), groups.map { it.first })
        assertEquals(listOf("mid.example", "small.example"), groups[0].second.map { it.host })
    }

    @Test fun usageSplitsProxyAndDirectWithRanking() {
        val rows = listOf(
            row("a.example", "node-1", up = 100, down = 300),
            row("a.example", "node-2", up = 50, down = 50),
            row("b.example", "direct", up = 10, down = 90),
            row("c.example", "", up = 0, down = 20),
        )
        val (proxy, direct, ranking) = usageSplit(rows)
        assertEquals(500, proxy.total)
        assertEquals(120, direct.total)
        assertEquals(listOf("node-1", "direct", "node-2"), ranking.map { it.name })
        assertEquals(listOf("a.example", "b.example", "c.example"),
            hostRanking(rows).map { it.name })
        assertEquals(500, hostRanking(rows).first().total)
    }

    @Test fun logLevelsMatchExactlyIncludingPanic() {
        val lines = listOf(
            "10:00:01  [info] started",
            "10:00:02  [error] dial failed",
            "10:00:03  [info] error counter reset",
            "10:00:04  [panic] runtime fault",
            "10:00:05  [fatal] cannot continue",
        )
        assertEquals(listOf(lines[3]), filterLogs(lines, "panic", ""))
        assertEquals(listOf(lines[1]), filterLogs(lines, "error", ""))
        assertEquals(5, filterLogs(lines, "all", "").size)
        assertEquals(listOf(lines[1], lines[2]), filterLogs(lines, "all", "error"))
        assertTrue("panic" in logLevels)
    }

    @Test fun clearedLogsDoNotResurrectButNewLinesShow() {
        val before = listOf("a", "b", "c")
        // Nothing new yet.
        assertEquals(emptyList<String>(), logsAfterClear(before, before))
        // Appended lines survive, including one identical to a cleared line.
        assertEquals(listOf("d", "a"), logsAfterClear(before + listOf("d", "a"), before))
        // Ring eviction shifted the buffer: cleared suffix still dropped.
        assertEquals(listOf("d", "e"), logsAfterClear(listOf("b", "c", "d", "e"), before))
        // Restarted buffer shares nothing with the cleared snapshot.
        assertEquals(listOf("x", "y"), logsAfterClear(listOf("x", "y"), before))
        // No clear recorded: everything shows.
        assertEquals(before, logsAfterClear(before, emptyList()))
    }

    @Test fun watermarkDropsOnceCoreClearIsConfirmed() {
        val cleared = listOf("a", "b", "c")
        // Snapshot still carrying cleared lines: watermark stays on guard.
        assertEquals(cleared, watermarkAfter(cleared, cleared))
        assertEquals(cleared, watermarkAfter(cleared + "d", cleared))
        // Core emptied its ring: snapshot shrank, watermark drops and
        // post-clear lines show — even one identical to a cleared line.
        assertEquals(emptyList<String>(), watermarkAfter(emptyList(), cleared))
        assertEquals(emptyList<String>(), watermarkAfter(listOf("c"), cleared))
        assertEquals(listOf("c"), logsAfterClear(listOf("c"),
            watermarkAfter(listOf("c"), cleared)))
        // No watermark recorded: nothing to drop.
        assertEquals(emptyList<String>(), watermarkAfter(listOf("x"), emptyList()))
    }
}
