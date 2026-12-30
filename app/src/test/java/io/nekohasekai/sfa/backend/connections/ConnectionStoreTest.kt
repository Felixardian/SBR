package io.nekohasekai.sfa.backend.connections

import io.nekohasekai.sfa.backend.model.Connection
import org.junit.Assert.*
import org.junit.Test

class ConnectionStoreTest {
    private fun event(i: Int, closed: Long? = null, kind: String = ""): ConnectionStore.Event {
        val row = Connection(
            "$i", "", "", 4, "", "", "", "", "", "", "", "", i.toLong(),
            closed, 0, 0, 0, 0, "", "", kind, emptyList(), null,
        )
        return ConnectionStore.Event(ConnectionStore.Type.NEW, row.id, row)
    }

    @Test fun newestClosedByCloseTimeSurviveBurstAndExpiryStillApplies() {
        val store = ConnectionStore()
        val rows = store.apply(true, (5000 downTo 1).asSequence().map { event(it, it.toLong()) }, 6000)
        assertEquals(2000, rows.size)
        assertTrue("3001" in rows)
        assertFalse("3000" in rows)
        val later = store.apply(false, emptySequence(), 305000)
        assertEquals(setOf("5000"), later.keys)
        assertEquals(2000, rows.size)
        assertSame(later, store.apply(false, emptySequence(), 305000))
    }

    @Test fun activeConnectionsAreNeverHistoryOrEvictedByIt() {
        val store = ConnectionStore()
        val initial = store.apply(true, (1..2100).asSequence().map { event(it) }, 1)
        assertEquals(2100, initial.size)
        val closed = (1..2099).asSequence().map {
            ConnectionStore.Event(ConnectionStore.Type.CLOSED, "$it", closedAt = 2)
        }
        val next = store.apply(false, closed + event(2101, 3) + event(2102, 4, "dns"), 4)
        assertEquals(2001, next.size)
        assertTrue("2100" in next && "2101" in next && "2102" !in next)
        assertNull(initial.getValue("1").closedAt)
        assertTrue(store.apply(true, emptySequence(), 5).isEmpty())
    }
}
