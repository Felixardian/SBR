package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression: saving on a page's rememberCoroutineScope was cancelled
 * when the page left composition, and runCatching turned that into a
 * "保存失败：The coroutine was canceled because it left the
 * composition" toast per queued save. Cancellation must never surface
 * as a save error; real errors still must.
 */
@RunWith(AndroidJUnit4::class)
class SaveCancellationTest {

    @Test
    fun cancellationIsNotASaveError() {
        val error = CancellationException(
            "The coroutine was canceled because it left the composition",
        )
        assertEquals("", friendlyError(error, "保存失败"))
    }

    @Test
    fun wrappedCancellationIsNotASaveError() {
        val error = IllegalStateException(
            "save aborted",
            CancellationException("left the composition"),
        )
        assertEquals("", friendlyError(error, "保存失败"))
    }

    @Test
    fun realErrorStillSurfaces() {
        val message = friendlyError(
            IllegalStateException("outbound not found: direct"), "保存失败",
        )
        assertTrue(message.contains("保存失败"))
        assertTrue(message.contains("outbound not found: direct"))
    }

    @Test
    fun runCatchingNotCancelledRethrowsCancellation() {
        try {
            runBlocking {
                runCatchingNotCancelled<Unit> {
                    throw CancellationException("left the composition")
                }
            }
            fail("expected CancellationException")
        } catch (expected: CancellationException) {
            // Structured concurrency preserved.
        }
    }

    @Test
    fun runCatchingNotCancelledCapturesRealFailure() {
        val result = runBlocking {
            runCatchingNotCancelled<Unit> { error("disk full") }
        }
        assertTrue(result.isFailure)
        assertEquals("disk full", result.exceptionOrNull()?.message)
    }
}
