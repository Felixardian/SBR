package io.nekohasekai.sfa.utils

import kotlinx.coroutines.CancellationException

/** runCatching that preserves structured coroutine cancellation. */
internal suspend inline fun <T> runCatchingNotCancelled(
    block: suspend () -> T,
): Result<T> = try {
    Result.success(block())
} catch (error: CancellationException) {
    throw error
} catch (error: Throwable) {
    Result.failure(error)
}
