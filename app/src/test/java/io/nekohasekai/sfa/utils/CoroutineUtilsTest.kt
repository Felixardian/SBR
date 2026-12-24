package io.nekohasekai.sfa.utils

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CoroutineUtilsTest {
    @Test
    fun cancellationIsRethrown() = runBlocking {
        try {
            runCatchingNotCancelled<Unit> { throw CancellationException("cancelled") }
            fail("expected CancellationException")
        } catch (_: CancellationException) {
            // Structured concurrency preserved.
        }
    }

    @Test
    fun realFailureIsCaptured() = runBlocking {
        val result = runCatchingNotCancelled<Unit> { error("disk full") }
        assertTrue(result.isFailure)
        assertEquals("disk full", result.exceptionOrNull()?.message)
    }
}
