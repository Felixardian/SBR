package io.nekohasekai.sfa.bg

import io.nekohasekai.sfa.flutter.offerImport
import org.junit.Assert.*
import org.junit.Test

class PendingTrafficTest {
    @Test fun retryPreservesTotalsAndDirection() {
        val backlog = PendingTraffic()
        repeat(20000) {
            backlog.merge(TrafficDelta(TrafficKey(1, 2, "$it", "", "", it % 2 == 0), 1, 2, 1))
        }
        val batch = backlog.drain()
        assertEquals(4098, batch.size)
        assertEquals(0, backlog.size)
        batch.forEach(backlog::merge)
        val retry = backlog.drain()
        assertEquals(20000L, retry.sumOf { it.up })
        assertEquals(40000L, retry.sumOf { it.down })
        assertEquals(10000, retry.filter { it.key.direct }.sumOf { it.requests })
    }

    @Test fun importOverflowDoesNotOverwriteAcceptedWork() {
        val backlog = mutableListOf<Map<String, String?>>()
        repeat(32) { backlog.offerImport(mapOf("text" to "$it")) }
        assertThrows(IllegalStateException::class.java) { backlog.offerImport(emptyMap()) }
        assertEquals(32, backlog.size)
        assertEquals("0", backlog.first()["text"])
    }
}
