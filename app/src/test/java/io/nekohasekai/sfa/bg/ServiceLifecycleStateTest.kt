package io.nekohasekai.sfa.bg

import io.nekohasekai.sfa.constant.Status
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class ServiceLifecycleStateTest {
    @Test
    fun lifecycleMarkerFollowsSuspensionAndRestoresTheWorker() = runBlocking {
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        val queue = SerialLifecycleQueue { errors += it }
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { worker ->
            repeat(50) {
                val parked = CompletableDeferred<Unit>()
                val resume = CompletableDeferred<Unit>()
                val job = queue.enqueue {
                    assertTrue(queue.isExecutingOnCurrentThread)
                    withContext(worker) {
                        assertTrue(queue.isExecutingOnCurrentThread)
                        parked.complete(Unit)
                        resume.await()
                        assertTrue(queue.isExecutingOnCurrentThread)
                    }
                    assertTrue(queue.isExecutingOnCurrentThread)
                }
                try {
                    withTimeout(5_000) {
                        parked.await()
                        withContext(worker) { assertFalse(queue.isExecutingOnCurrentThread) }
                    }
                } finally {
                    resume.complete(Unit)
                }
                withTimeout(5_000) { job.join() }
                withContext(worker) { assertFalse(queue.isExecutingOnCurrentThread) }
                assertTrue(errors.toString(), errors.isEmpty())
            }
        }
    }

    private fun snapshot(status: Status, generation: Long) =
        ServiceStatusSnapshot(status, generation)

    @Test
    fun staleGenerationNeverPublishes() {
        val current = snapshot(Status.Starting, 2L)
        // Late teardown Stopped / late Started from generation 1
        // must not overwrite generation 2.
        assertFalse(acceptsStatus(current, snapshot(Status.Stopped, 1L)))
        assertFalse(acceptsStatus(current, snapshot(Status.Started, 1L)))
        assertFalse(acceptsStatus(current, snapshot(Status.Stopping, 1L)))
    }

    @Test
    fun queuedRestartGoesStoppingToStartingWithoutFakeStopped() {
        val stopping = snapshot(Status.Stopping, 1L)
        assertTrue(acceptsStatus(stopping, snapshot(Status.Starting, 2L)))
        // Cancelled queued start settles as its own Stopped.
        assertTrue(acceptsStatus(stopping, snapshot(Status.Stopped, 2L)))
        // A newer generation may not jump straight to Started.
        assertFalse(acceptsStatus(stopping, snapshot(Status.Started, 2L)))
        assertFalse(acceptsStatus(stopping, snapshot(Status.Stopping, 2L)))
    }

    @Test
    fun sameGenerationOnlyMovesForward() {
        assertTrue(acceptsStatus(snapshot(Status.Starting, 1L), snapshot(Status.Started, 1L)))
        assertTrue(acceptsStatus(snapshot(Status.Starting, 1L), snapshot(Status.Stopping, 1L)))
        assertTrue(acceptsStatus(snapshot(Status.Started, 1L), snapshot(Status.Stopping, 1L)))
        assertTrue(acceptsStatus(snapshot(Status.Stopping, 1L), snapshot(Status.Stopped, 1L)))
        // Regressions from late callbacks are dropped.
        assertFalse(acceptsStatus(snapshot(Status.Stopped, 1L), snapshot(Status.Starting, 1L)))
        assertFalse(acceptsStatus(snapshot(Status.Started, 1L), snapshot(Status.Starting, 1L)))
        assertFalse(acceptsStatus(snapshot(Status.Stopping, 1L), snapshot(Status.Started, 1L)))
        // Idempotent repeats publish (duplicate settle paths).
        assertTrue(acceptsStatus(snapshot(Status.Stopped, 1L), snapshot(Status.Stopped, 1L)))
    }

    @Test
    fun serialQueueRunsBodiesInIntentOrderWithoutOverlap() = runBlocking {
        val queue = SerialLifecycleQueue { throw it }
        val order = Collections.synchronizedList(mutableListOf<String>())
        val releaseFirst = CompletableDeferred<Unit>()
        val first = queue.enqueue {
            order += "teardown-start"
            releaseFirst.await()
            order += "teardown-end"
        }
        val second = queue.enqueue { order += "start" }
        // The queued start must not begin while teardown is
        // still blocked, however long that takes: there is no
        // bounded-join escape into concurrency.
        Thread.sleep(150)
        assertEquals(listOf("teardown-start"), order.toList())
        assertTrue(queue.isBusy)
        releaseFirst.complete(Unit)
        withTimeout(5_000) {
            first.join()
            second.join()
        }
        assertEquals(listOf("teardown-start", "teardown-end", "start"), order.toList())
    }

    @Test
    fun serialQueueSurvivesBodyFailure() = runBlocking {
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        val queue = SerialLifecycleQueue { errors += it }
        val order = Collections.synchronizedList(mutableListOf<String>())
        val failing = queue.enqueue {
            order += "failing"
            error("native boom")
        }
        val next = queue.enqueue { order += "next" }
        withTimeout(5_000) {
            failing.join()
            next.join()
        }
        assertEquals(listOf("failing", "next"), order.toList())
        assertEquals(1, errors.size)
    }
}
