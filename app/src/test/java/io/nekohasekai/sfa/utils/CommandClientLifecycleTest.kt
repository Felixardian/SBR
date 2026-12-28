package io.nekohasekai.sfa.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandClientLifecycleTest {
    @Test
    fun disconnectDuringPendingConnectEmitsDisconnectedOnce() {
        val lifecycle = CommandClientLifecycle()
        val (epoch, owedAtBegin) = lifecycle.beginConnect()
        assertFalse(owedAtBegin)
        // No client adopted yet, onConnected not emitted: the
        // disconnect is still owed (audit C2).
        assertTrue(lifecycle.beginDisconnect())
        // And only once.
        assertFalse(lifecycle.beginDisconnect())
        // Late callbacks for the abandoned attempt claim nothing.
        assertFalse(lifecycle.connected(epoch))
        assertFalse(lifecycle.disconnected(epoch))
        assertFalse(lifecycle.connectSucceeded(epoch))
        assertEquals(false to false, lifecycle.connectFailed(epoch))
    }

    @Test
    fun connectedThenDisconnectPairsExactlyOnce() {
        val lifecycle = CommandClientLifecycle()
        val (epoch, _) = lifecycle.beginConnect()
        assertTrue(lifecycle.connected(epoch))
        // Duplicate connected callback emits nothing.
        assertFalse(lifecycle.connected(epoch))
        assertTrue(lifecycle.connectSucceeded(epoch))
        assertTrue(lifecycle.beginDisconnect())
        assertFalse(lifecycle.beginDisconnect())
    }

    @Test
    fun serverDisconnectThenOwnerDisconnectEmitsOnce() {
        val lifecycle = CommandClientLifecycle()
        val (epoch, _) = lifecycle.beginConnect()
        assertTrue(lifecycle.connected(epoch))
        assertTrue(lifecycle.connectSucceeded(epoch))
        assertTrue(lifecycle.disconnected(epoch))
        // Owner disconnect afterwards must not re-emit.
        assertFalse(lifecycle.beginDisconnect())
    }

    @Test
    fun replacementConnectOwesDisconnectedForPendingPrevious() {
        val lifecycle = CommandClientLifecycle()
        val (first, _) = lifecycle.beginConnect()
        val (second, owed) = lifecycle.beginConnect()
        assertTrue(owed)
        assertTrue(second > first)
        // The superseded attempt's callbacks claim nothing.
        assertFalse(lifecycle.connected(first))
        assertFalse(lifecycle.connectSucceeded(first))
        assertTrue(lifecycle.connected(second))
        assertTrue(lifecycle.beginDisconnect())
    }

    @Test
    fun replacementConnectOwesDisconnectedForEstablishedPrevious() {
        val lifecycle = CommandClientLifecycle()
        val (first, _) = lifecycle.beginConnect()
        assertTrue(lifecycle.connected(first))
        assertTrue(lifecycle.connectSucceeded(first))
        val (_, owed) = lifecycle.beginConnect()
        assertTrue(owed)
    }

    @Test
    fun connectFailureAfterConnectedPairsDisconnectedThenError() {
        val lifecycle = CommandClientLifecycle()
        val (epoch, _) = lifecycle.beginConnect()
        assertTrue(lifecycle.connected(epoch))
        assertEquals(true to true, lifecycle.connectFailed(epoch))
        assertFalse(lifecycle.beginDisconnect())
        assertFalse(lifecycle.connected(epoch))
    }

    @Test
    fun connectFailureBeforeConnectedEmitsErrorOnly() {
        val lifecycle = CommandClientLifecycle()
        val (epoch, _) = lifecycle.beginConnect()
        assertEquals(false to true, lifecycle.connectFailed(epoch))
        assertFalse(lifecycle.beginDisconnect())
    }

    @Test
    fun disconnectWithNoSessionEmitsNothing() {
        val lifecycle = CommandClientLifecycle()
        assertFalse(lifecycle.beginDisconnect())
        val (_, owed) = lifecycle.beginConnect()
        assertFalse(owed)
    }
}
