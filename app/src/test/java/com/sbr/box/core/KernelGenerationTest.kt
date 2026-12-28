package com.sbr.box.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Kernel generation capture/tagging (netlab-core 8748389)
 * and degradation on the pinned old kernel (6607ad6: no
 * generation in start/reload/stop results or status, and
 * setVpnLifecycle rejects the unknown `generation` param).
 */
class KernelGenerationTest {

    // ---- parseKernelGeneration ----

    @Test
    fun `parses generation from result and status objects`() {
        assertEquals(7L, parseKernelGeneration(JSONObject().put("generation", 7)))
        assertEquals(
            8L,
            parseKernelGeneration(JSONObject("""{"generation":8,"connections":3}""")),
        )
        assertEquals(9L, parseKernelGeneration("""{"generation":9}"""))
        assertEquals(10L, parseKernelGeneration(10))
    }

    @Test
    fun `missing or invalid generation is unknown zero`() {
        // Old kernel: void result, status without the field.
        assertEquals(0L, parseKernelGeneration(null))
        assertEquals(0L, parseKernelGeneration(JSONObject()))
        assertEquals(0L, parseKernelGeneration(JSONObject("""{"connections":0}""")))
        assertEquals(0L, parseKernelGeneration(JSONObject().put("generation", JSONObject.NULL)))
        assertEquals(0L, parseKernelGeneration(JSONObject().put("generation", 0)))
        assertEquals(0L, parseKernelGeneration(JSONObject().put("generation", -3)))
        assertEquals(0L, parseKernelGeneration("not json"))
        assertEquals(0L, parseKernelGeneration(true))
    }

    // ---- isUnknownGenerationParam ----

    @Test
    fun `only the old kernel unknown-param rejection matches`() {
        assertTrue(
            isUnknownGenerationParam(
                IllegalStateException(
                    "unknown param generation for method service.setVpnLifecycle " +
                        "(allowed: service, state, routes_withdrawn)",
                ),
            ),
        )
        assertFalse(isUnknownGenerationParam(IllegalStateException("hub session is gone")))
        assertFalse(isUnknownGenerationParam(IllegalStateException("unknown param state")))
        assertFalse(isUnknownGenerationParam(null))
    }

    // ---- KernelGenerationTracker ----

    @Test
    fun `transition clears previous generation until result captured`() {
        val tracker = KernelGenerationTracker()
        tracker.beginTransition()
        tracker.finishTransition(3)
        assertEquals(3L, tracker.current())

        // Reload begins: in-flight reports (openTun RUNNING,
        // stop-intent STOPPING) must go untagged rather than
        // tagged with the previous generation, which the
        // kernel would ignore once the new claim lands.
        tracker.beginTransition()
        assertEquals(0L, tracker.current())
        // A status poll racing the reload cannot resurrect it.
        tracker.noteFromStatus(3)
        assertEquals(0L, tracker.current())

        tracker.finishTransition(4)
        assertEquals(4L, tracker.current())
    }

    @Test
    fun `status fills generation when result had none and never regresses`() {
        val tracker = KernelGenerationTracker()
        tracker.beginTransition()
        // Old-kernel-shaped result, then status carries it.
        tracker.finishTransition(0)
        assertEquals(0L, tracker.current())
        tracker.noteFromStatus(5)
        assertEquals(5L, tracker.current())
        tracker.noteFromStatus(4)
        assertEquals(5L, tracker.current())
        tracker.noteFromStatus(6)
        assertEquals(6L, tracker.current())
    }

    @Test
    fun `stop result captures generation for teardown report`() {
        val tracker = KernelGenerationTracker()
        tracker.beginTransition()
        tracker.finishTransition(0)
        tracker.noteFromStop(7)
        assertEquals(7L, tracker.current())
        tracker.noteFromStop(6)
        assertEquals(7L, tracker.current())
    }

    // ---- VpnLifecycleReporter ----

    private data class Sent(
        val handle: Long,
        val state: Int,
        val routesWithdrawn: Boolean,
        val generation: Long,
    )

    @Test
    fun `known generation is sent tagged, unknown untagged`() {
        val sent = mutableListOf<Sent>()
        val reporter = VpnLifecycleReporter { handle, state, withdrawn, generation ->
            sent += Sent(handle, state, withdrawn, generation)
        }
        reporter.report(11, 2, false, 7)
        reporter.report(11, 1, true, 0)
        assertEquals(
            listOf(Sent(11, 2, false, 7), Sent(11, 1, true, 0)),
            sent,
        )
    }

    @Test
    fun `old kernel unknown-param falls back untagged and stops tagging`() {
        val sent = mutableListOf<Sent>()
        val reporter = VpnLifecycleReporter { handle, state, withdrawn, generation ->
            if (generation > 0L) {
                throw IllegalStateException(
                    "unknown param generation for method service.setVpnLifecycle " +
                        "(allowed: service, state, routes_withdrawn)",
                )
            }
            sent += Sent(handle, state, withdrawn, generation)
        }
        reporter.report(11, 2, false, 7)
        // Tagging disabled after the first rejection: the
        // next report goes straight untagged, no second
        // rejected round-trip.
        reporter.report(11, 4, true, 7)
        assertEquals(
            listOf(Sent(11, 2, false, 0), Sent(11, 4, true, 0)),
            sent,
        )
    }

    @Test
    fun `other failures propagate without untagged retry`() {
        var attempts = 0
        val reporter = VpnLifecycleReporter { _, _, _, _ ->
            attempts++
            throw IllegalStateException("hub session is gone")
        }
        try {
            reporter.report(11, 4, true, 7)
            fail("expected failure to propagate")
        } catch (expected: IllegalStateException) {
            assertEquals("hub session is gone", expected.message)
        }
        // No untagged retry: it could apply a stale report
        // the tagged form would have had ignored.
        assertEquals(1, attempts)
    }

    @Test
    fun `untagged fallback failure propagates`() {
        val reporter = VpnLifecycleReporter { _, _, _, generation ->
            if (generation > 0L) {
                throw IllegalStateException("unknown param generation for method x")
            }
            throw IllegalStateException("hub closed")
        }
        try {
            reporter.report(11, 4, true, 7)
            fail("expected failure to propagate")
        } catch (expected: IllegalStateException) {
            assertEquals("hub closed", expected.message)
        }
    }
}
