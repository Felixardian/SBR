package io.nekohasekai.sfa.bg

import kotlinx.coroutines.CompletableDeferred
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
        initialSnapshotReady = { true },
    )

    @Test
    fun readyFirstSnapshotDoesNotWaitButStillAwaitsDelivery() = runTest {
        val monitor = monitor(backgroundScope)
        val delivered = CompletableDeferred<Unit>()
        val seen = mutableListOf<Long>()
        monitor.updateNetwork("1")
        val initial = checkNotNull(monitor.setListener {
            seen.add(it.sequence)
            delivered.await()
        })
        runCurrent()
        assertEquals(listOf(1L), seen)
        assertTrue(initial.isActive)
        delivered.complete(Unit)
        runCurrent()
        assertTrue(initial.isCompleted)
        initial.await()

        monitor.updateNetwork("2")
        advanceTimeBy(179)
        runCurrent()
        assertEquals(listOf(1L), seen)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(1L, 2L), seen)

        val next = checkNotNull(monitor.setListener { seen.add(it.sequence) })
        advanceTimeBy(179)
        runCurrent()
        assertTrue(next.isActive)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(1L, 2L, 3L), seen)
        next.await()
        monitor.close()
    }

    @Test
    fun initialNoneStillWaitsForTheDebounceWindow() = runTest {
        val monitor = monitor(backgroundScope)
        val seen = mutableListOf<DefaultInterfacePublication>()
        val initial = checkNotNull(monitor.setListener { seen.add(it) })
        advanceTimeBy(179)
        runCurrent()
        assertTrue(initial.isActive)
        assertTrue(seen.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertNull(seen.single().networkInterface)
        initial.await()
        monitor.close()
    }

    @Test
    fun unresolvedFirstNetworkIsRecheckedBeforePublishingNone() = runTest {
        var calls = 0
        val monitor = DefaultInterfaceMonitor<String>(
            backgroundScope,
            resolve = { if (++calls == 1) null else DefaultInterface("wlan0", 10, 1L, false) },
            initialSnapshotReady = { true },
        )
        val seen = mutableListOf<DefaultInterfacePublication>()
        monitor.updateNetwork("1")
        val initial = checkNotNull(monitor.setListener { seen.add(it) })
        runCurrent()
        assertEquals(1, calls)
        advanceTimeBy(179)
        runCurrent()
        assertTrue(initial.isActive)
        assertTrue(seen.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, calls)
        assertEquals(1L, seen.single().networkInterface!!.networkId)
        initial.await()
        monitor.close()
    }

    @Test
    fun supersededInitialLookupCannotCompleteTheBarrierWithStaleData() = runTest {
        val blocked = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val monitor = DefaultInterfaceMonitor<String>(
            backgroundScope,
            resolve = { id ->
                if (id == "1") {
                    started.complete(Unit)
                    blocked.await()
                }
                DefaultInterface("wlan0", 10, id.toLong(), false)
            },
            initialSnapshotReady = { true },
        )
        val seen = mutableListOf<DefaultInterfacePublication>()
        monitor.updateNetwork("1")
        val initial = checkNotNull(monitor.setListener { seen.add(it) })
        runCurrent()
        assertTrue(started.isCompleted)
        assertTrue(initial.isActive)
        monitor.updateNetwork("2")
        runCurrent()
        assertTrue(initial.isCompleted)
        blocked.complete(Unit)
        advanceTimeBy(181)
        runCurrent()
        assertEquals(2L, seen.single().networkInterface!!.networkId)
        assertFalse(seen.single().identityChanged)
        initial.await()
        monitor.close()
    }

    @Test
    fun incompleteSnapshotCannotTakeTheFastPath() = runTest {
        var resolutions = 0
        val monitor = DefaultInterfaceMonitor<String>(
            backgroundScope,
            resolve = {
                resolutions++
                DefaultInterface("wlan0", 10, 1L, false)
            },
            initialSnapshotReady = { false },
        )
        monitor.updateNetwork("partial")
        val initial = checkNotNull(monitor.setListener {})
        advanceTimeBy(179)
        runCurrent()
        assertEquals(0, resolutions)
        assertTrue(initial.isActive)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, resolutions)
        initial.await()
        monitor.close()
    }

    @Test
    fun failedLookupKeepsTheWindowThenRetriesWithoutRepeatingNone() = runTest {
        var calls = 0
        var failures = 0
        val monitor = DefaultInterfaceMonitor<String>(
            backgroundScope,
            resolve = {
                when (++calls) {
                    1 -> error("lookup failed")
                    2, 3 -> null
                    else -> DefaultInterface("wlan0", 10, 1L, false)
                }
            },
            initialSnapshotReady = { true },
            onFailure = { failures++ },
        )
        val seen = mutableListOf<DefaultInterfacePublication>()
        monitor.updateNetwork("1")
        val initial = checkNotNull(monitor.setListener { seen.add(it) })
        advanceTimeBy(179)
        runCurrent()
        assertEquals(1, failures)
        assertTrue(initial.isActive)
        assertTrue(seen.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertNull(seen.single().networkInterface)
        initial.await()
        advanceTimeBy(100)
        runCurrent()
        assertEquals(1, seen.size)
        advanceTimeBy(100)
        runCurrent()
        assertEquals(2, seen.size)
        assertEquals(1L, seen.last().networkInterface!!.networkId)
        assertFalse(seen.last().identityChanged)
        monitor.close()
    }

    @Test
    fun closingDuringFirstLookupCancelsTheBarrier() = runTest {
        val pending = CompletableDeferred<DefaultInterface?>()
        val monitor = DefaultInterfaceMonitor<Long>(
            backgroundScope,
            resolve = { pending.await() },
            initialSnapshotReady = { true },
        )
        monitor.updateNetwork(1L)
        val initial = checkNotNull(monitor.setListener { error("late initial publication") })
        runCurrent()
        monitor.close()
        assertTrue(initial.isCancelled)
        pending.complete(DefaultInterface("wlan0", 10, 1L, false))
        runCurrent()
        assertEquals(0L, monitor.lastSequence)
    }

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
