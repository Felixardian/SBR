package io.nekohasekai.sfa.bg

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultInterfaceMonitorTest {

    // Network identity is the string itself; every network
    // resolves to the same wlan0 interface, like a Wi-Fi roam.
    private fun monitor(
        scope: kotlinx.coroutines.CoroutineScope,
    ) = DefaultInterfaceMonitor<String>(
        scope,
        resolve = { id ->
            DefaultInterface(
                name = "wlan0",
                index = 10,
                networkId = id.toLong(),
                isExpensive = id == "2",
            )
        },
        debounceMillis = 180,
    )

    @Test
    fun identityChangeOnSameInterfaceIsMarked() = runTest {
        val publications = mutableListOf<DefaultInterfacePublication>()
        val monitor = monitor(backgroundScope)
        monitor.updateNetwork("1")
        monitor.setListener { publications.add(it) }
        advanceTimeBy(181)
        runCurrent()
        assertEquals(1, publications.size)
        assertFalse(publications[0].identityChanged)
        assertFalse(publications[0].networkInterface!!.isExpensive)

        monitor.updateNetwork("2")
        advanceTimeBy(181)
        runCurrent()
        assertEquals(2, publications.size)
        assertTrue(publications[1].identityChanged)
        assertTrue(publications[1].networkInterface!!.isExpensive)
        assertEquals(2L, publications[1].sequence)
        assertEquals(2L, monitor.lastSequence)
        monitor.close()
    }

    @Test
    fun debounceCoalescesTransientNoneButReportsRealOutage() = runTest {
        val publications = mutableListOf<DefaultInterfacePublication>()
        val monitor = monitor(backgroundScope)
        monitor.updateNetwork("1")
        monitor.setListener { publications.add(it) }
        advanceTimeBy(181)
        runCurrent()
        assertEquals(1, publications.size)

        // Roam burst: lost -> available inside the window.
        monitor.updateNetwork(null)
        advanceTimeBy(50)
        runCurrent()
        monitor.updateNetwork("2")
        advanceTimeBy(181)
        runCurrent()
        assertEquals(2, publications.size)
        assertEquals("wlan0", publications[1].networkInterface!!.name)
        assertTrue(publications[1].identityChanged)

        // Real outage: none is reported after the window.
        monitor.updateNetwork(null)
        advanceTimeBy(181)
        runCurrent()
        assertEquals(3, publications.size)
        assertNull(publications[2].networkInterface)
        monitor.close()
    }

    @Test
    fun newListenerStartsColdWithoutIdentityChange() = runTest {
        val first = mutableListOf<DefaultInterfacePublication>()
        val second = mutableListOf<DefaultInterfacePublication>()
        val monitor = monitor(backgroundScope)
        monitor.updateNetwork("1")
        monitor.setListener { first.add(it) }
        advanceTimeBy(181)
        runCurrent()
        monitor.updateNetwork("2")
        advanceTimeBy(181)
        runCurrent()
        assertTrue(first[1].identityChanged)

        monitor.setListener { second.add(it) }
        advanceTimeBy(181)
        runCurrent()
        assertEquals(1, second.size)
        assertFalse(second[0].identityChanged)
        monitor.close()
    }
}
