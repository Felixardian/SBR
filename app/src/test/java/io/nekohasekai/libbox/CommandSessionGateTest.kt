package io.nekohasekai.libbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandSessionGateTest {
    @Test
    fun connectIsIdempotentWhileConnectingOrConnected() {
        val gate = CommandSessionGate()
        val generation = gate.beginConnect()
        assertNotNull(generation)
        assertNull(gate.beginConnect())
        assertTrue(gate.markConnected(generation!!))
        assertNull(gate.beginConnect())
        assertTrue(gate.isConnected(generation))
    }

    @Test
    fun disconnectDuringConnectInvalidatesGeneration() {
        val gate = CommandSessionGate()
        val generation = gate.beginConnect()!!
        // Disconnect lands while connect steps are in flight.
        assertEquals(generation, gate.invalidate())
        assertFalse(gate.isCurrent(generation))
        // The in-flight connect must abort, not mark connected.
        assertFalse(gate.markConnected(generation))
        assertEquals(CommandSessionGate.State.DISCONNECTED, gate.currentState())
    }

    @Test
    fun stalePollFailureCannotDisconnectNewSession() {
        val gate = CommandSessionGate()
        val first = gate.beginConnect()!!
        assertTrue(gate.markConnected(first))
        assertEquals(first, gate.invalidate())
        val second = gate.beginConnect()!!
        assertTrue(gate.markConnected(second))
        // Late failure from the first session's poll arrives now.
        assertNull(gate.invalidate(expectedGen = first))
        assertTrue(gate.isConnected(second))
        assertTrue(gate.isCurrent(second))
    }

    @Test
    fun invalidateIsIdempotentAndGenerationsIncrease() {
        val gate = CommandSessionGate()
        assertNull(gate.invalidate())
        val first = gate.beginConnect()!!
        assertEquals(first, gate.invalidate(expectedGen = first))
        assertNull(gate.invalidate())
        assertNull(gate.invalidate(expectedGen = first))
        val second = gate.beginConnect()!!
        assertTrue(second > first)
    }

    @Test
    fun pushEventsGateOnConnectedNotConnecting() {
        val gate = CommandSessionGate()
        val generation = gate.beginConnect()!!
        assertTrue(gate.isCurrent(generation))
        assertFalse(gate.isConnected(generation))
        assertTrue(gate.markConnected(generation))
        assertTrue(gate.isConnected(generation))
        gate.invalidate()
        assertFalse(gate.isConnected(generation))
    }
}

class PollCoalescerTest {
    @Test
    fun burstCoalescesToOneQueuedRunPlusOneRerun() {
        val coalescer = PollCoalescer()
        assertTrue(coalescer.request())
        // Burst while queued/running: no extra schedules.
        assertFalse(coalescer.request())
        assertFalse(coalescer.request())
        assertFalse(coalescer.request())
        // Exactly one rerun is owed.
        assertTrue(coalescer.finish())
        assertFalse(coalescer.finish())
        // Back to idle: next request schedules again.
        assertTrue(coalescer.request())
        assertFalse(coalescer.finish())
    }

    @Test
    fun resetAbandonsCycle() {
        val coalescer = PollCoalescer()
        assertTrue(coalescer.request())
        assertFalse(coalescer.request())
        coalescer.reset()
        assertTrue(coalescer.request())
        assertFalse(coalescer.finish())
    }
}
