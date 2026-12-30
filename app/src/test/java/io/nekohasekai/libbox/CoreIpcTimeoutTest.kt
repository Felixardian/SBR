package io.nekohasekai.libbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class CoreIpcTimeoutTest {
    @Test
    fun snapshotOpsUseQuickTier() {
        for (op in listOf(
            "snapshotStatus",
            "snapshotGroups",
            "snapshotOutbounds",
            "snapshotConnections",
            "serviceState",
            "logInit",
            "clashMode",
            "tailscaleStatus",
            "trimMemory",
        )) {
            assertEquals(op, 5_000L, CoreIpcTimeouts.timeoutMs(op))
        }
    }

    @Test
    fun blockingOpsGetRelaxedTiers() {
        assertTrue(CoreIpcTimeouts.timeoutMs("urlTest") > CoreIpcTimeouts.QUICK_MS)
        assertTrue(CoreIpcTimeouts.timeoutMs("reload") > CoreIpcTimeouts.QUICK_MS)
        assertTrue(CoreIpcTimeouts.timeoutMs("fetchVia") > CoreIpcTimeouts.QUICK_MS)
        assertTrue(CoreIpcTimeouts.timeoutMs("updateProvider") >= CoreIpcTimeouts.timeoutMs("urlTest"))
        assertTrue(CoreIpcTimeouts.timeoutMs("refreshRuleSet") >= CoreIpcTimeouts.timeoutMs("urlTest"))
        // Unknown ops are still bounded.
        assertEquals(CoreIpcTimeouts.DEFAULT_MS, CoreIpcTimeouts.timeoutMs("someFutureOp"))
    }

    @Test
    fun successfulCallReturnsResult() {
        val runner = BoundedCallRunner(maxThreads = 2, queueCapacity = 4, threadName = "test-ipc")
        assertEquals(42, runner.run("ping", timeoutMs = 5_000) { 42 })
    }

    @Test
    fun coreFailurePropagatesUnwrapped() {
        val runner = BoundedCallRunner(maxThreads = 2, queueCapacity = 4, threadName = "test-ipc")
        try {
            runner.run<Unit>("snapshotGroups", timeoutMs = 5_000) {
                throw IllegalStateException("service is not started")
            }
            fail("expected IllegalStateException")
        } catch (error: IllegalStateException) {
            assertEquals("service is not started", error.message)
            assertTrue(error !is CoreIpcTimeoutException)
        }
    }

    @Test
    fun timeoutReleasesCallerAndRunsUnblockHook() {
        val runner = BoundedCallRunner(maxThreads = 2, queueCapacity = 4, threadName = "test-ipc")
        val unblockHookRan = AtomicBoolean(false)
        val workerInterrupted = CountDownLatch(1)
        val startedAt = System.nanoTime()
        try {
            runner.run<Unit>(
                "snapshotStatus",
                timeoutMs = 100,
                onTimeout = { unblockHookRan.set(true) },
            ) {
                try {
                    Thread.sleep(60_000)
                } catch (error: InterruptedException) {
                    workerInterrupted.countDown()
                    throw error
                }
            }
            fail("expected CoreIpcTimeoutException")
        } catch (error: CoreIpcTimeoutException) {
            assertTrue(error.message!!.contains("snapshotStatus"))
        }
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
        assertTrue("caller released promptly, took ${elapsedMs}ms", elapsedMs < 5_000)
        assertTrue(unblockHookRan.get())
        assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS))
        // The pool still serves new calls after a timeout.
        assertEquals("ok", runner.run("ping", timeoutMs = 5_000) { "ok" })
    }

    @Test
    fun saturatedPoolFailsFastInsteadOfGrowingThreads() {
        // One worker, no queue: a hung call occupies the only
        // slot, the next call must fail fast as a timeout
        // rather than spawn/queue without bound.
        val runner = BoundedCallRunner(maxThreads = 1, queueCapacity = 1, threadName = "test-ipc")
        val release = CountDownLatch(1)
        val occupied = CountDownLatch(1)
        val hung = Thread {
            runCatching {
                runner.run<Unit>("snapshotStatus", timeoutMs = 10_000) {
                    occupied.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
            }
        }.apply { isDaemon = true; start() }
        assertTrue(occupied.await(5, TimeUnit.SECONDS))
        // Fill the single queue slot with a second blocked call.
        val queued = Thread {
            runCatching {
                runner.run<Unit>("snapshotGroups", timeoutMs = 10_000) {
                    release.await(10, TimeUnit.SECONDS)
                }
            }
        }.apply { isDaemon = true; start() }
        // Give the queued call a moment to enter the queue.
        Thread.sleep(200)
        try {
            runner.run<Unit>("ping", timeoutMs = 10_000) { }
            fail("expected CoreIpcTimeoutException")
        } catch (error: CoreIpcTimeoutException) {
            assertTrue(error.message!!.contains("busy"))
        } finally {
            release.countDown()
            hung.join(5_000)
            queued.join(5_000)
        }
    }
}
