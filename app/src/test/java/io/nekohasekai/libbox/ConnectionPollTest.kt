package io.nekohasekai.libbox

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ConnectionPollTest {
    private fun status(rev: Long = 1, generation: Long = 1, up: Long = 0, down: Long = 0) =
        JSONObject().put("generation", generation).put("connections", 5)
            .put("connection_revision", rev).put("traffic_up", up).put("traffic_down", down)

    @Test fun stableRowsAndSameCountReplacement() {
        val poll = ConnectionPoll()
        var loads = 0
        val window = ConnectionWindow { (++loads).toString() }
        repeat(3600) { poll.read(window, { status() }) { assertEquals("1", it) } }
        assertEquals(1, loads)
        poll.read(window, { status(3) }) { assertEquals("2", it) }
        poll.read(window, { status(3, up = 1) }) { assertEquals("3", it) }
        poll.read(window, { status(3, up = 1, down = 1) }) { assertEquals("4", it) }
        poll.read(window, { status(3, generation = 2, up = 1, down = 1) }) { assertEquals("5", it) }
        assertEquals(5, loads)
    }

    @Test fun staleUiCacheFailedDeliveryAndNewWindow() {
        var loads = 0
        val poll = ConnectionPoll()
        val win = ConnectionWindow({ 0 }) { (++loads).toString() }
        assertEquals("1", win.read())
        assertTrue(runCatching { poll.read(win, { status() }) { error("try again") } }.isFailure)
        poll.read(win, { status() }) { assertEquals("3", it) }
        poll.read(ConnectionWindow { (++loads).toString() }, { status() }) { assertEquals("4", it) }
        assertEquals(4, loads)
    }

    @Test fun transientStatusFailureDoesNotLatchAndOldKernelStillDiffsRows() {
        var now = 0L
        val poll = ConnectionPoll()
        var raw = "a"
        val win = ConnectionWindow({ now }) { raw }
        val rows = mutableListOf<String>()
        poll.read(win, { error("busy") }) { rows.add(it) }
        repeat(2) { poll.read(win, { status() }) { rows.add(it) } }
        assertEquals(listOf("a", "a"), rows)
        val old = ConnectionPoll()
        var calls = 0
        repeat(3) {
            now += 1_000_000_000
            if (it == 2) raw = "b"
            old.read(win, { calls++; JSONObject().put("connections", 5) }) { rows.add(it) }
        }
        assertEquals(1, calls)
        assertEquals(listOf("a", "a", "a", "b"), rows)
    }
}
