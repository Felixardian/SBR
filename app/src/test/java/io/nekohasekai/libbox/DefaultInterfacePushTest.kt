package io.nekohasekai.libbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultInterfacePushTest {

    private val sent = SentDefaultInterface(handle = 7L, name = "wlan0", type = 1, networkId = 100L)

    @Test
    fun sameNameTypeIdentitySwitchResets() {
        assertTrue(
            shouldResetNetwork(sent, 7L, "wlan0", 1, networkId = 200L, identityChanged = true),
        )
        // Snapshot path: no flag, identity compared directly.
        assertTrue(
            shouldResetNetwork(sent, 7L, "wlan0", 1, networkId = 200L, identityChanged = false),
        )
    }

    @Test
    fun visibleChangesAndColdStartDoNotReset() {
        // Name change is visible in the interface update itself.
        assertFalse(
            shouldResetNetwork(sent, 7L, "rmnet0", 2, networkId = 200L, identityChanged = true),
        )
        // Type change likewise.
        assertFalse(
            shouldResetNetwork(sent, 7L, "wlan0", 2, networkId = 200L, identityChanged = true),
        )
        // Same network re-published (capabilities change).
        assertFalse(
            shouldResetNetwork(sent, 7L, "wlan0", 1, networkId = 100L, identityChanged = false),
        )
        // Cold start / new handle: no bindings to reset.
        assertFalse(
            shouldResetNetwork(null, 7L, "wlan0", 1, networkId = 200L, identityChanged = true),
        )
        assertFalse(
            shouldResetNetwork(sent, 8L, "wlan0", 1, networkId = 200L, identityChanged = true),
        )
        // None update never resets.
        assertFalse(
            shouldResetNetwork(sent, 7L, "", 0, networkId = -1L, identityChanged = true),
        )
    }

    @Test
    fun retryBackoffIsBounded() {
        assertEquals(300L, interfacePushRetryDelayMs(1))
        assertEquals(4_800L, interfacePushRetryDelayMs(5))
        assertNull(interfacePushRetryDelayMs(6))
        assertNull(interfacePushRetryDelayMs(0))
    }
}
