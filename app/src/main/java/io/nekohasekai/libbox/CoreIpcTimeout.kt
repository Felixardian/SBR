package io.nekohasekai.libbox

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * A core IPC op did not answer within its budget (or the
 * bounded IPC pool is saturated with hung calls). Distinct
 * from a core-side failure: the core may still be alive, so
 * snapshot pollers skip the tick instead of tearing the
 * session down, and a timeout never invalidates a newer
 * session (audit C4). Still an [IllegalStateException] so
 * existing callers' error handling is unchanged.
 */
internal class CoreIpcTimeoutException(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/**
 * Per-op IPC timeout tiers (audit C4). Snapshot/state reads
 * are in-memory kernel queries and must answer fast; ops that
 * block in the kernel on network or lifecycle work get room
 * proportional to what they wait on. Unknown ops get the
 * middle tier rather than no bound at all.
 */
internal object CoreIpcTimeouts {
    /** Snapshot/state/quick control ops: 5s. */
    const val QUICK_MS = 5_000L

    /** Kernel ops that may touch the network briefly: 15s. */
    const val NETWORK_MS = 15_000L

    /** Blocking fetch/test/lifecycle ops: 30s. */
    const val BLOCKING_MS = 30_000L

    /** Long kernel work (group url-test, reload, WARP registration): 60s. */
    const val LONG_MS = 60_000L

    /** Provider/rule-set refresh downloads over the network: 120s. */
    const val DOWNLOAD_MS = 120_000L

    /** Unclassified ops still get a bound: 30s. */
    const val DEFAULT_MS = BLOCKING_MS

    private val quickOps = setOf(
        "ping",
        "serviceState",
        "startedAt",
        "snapshotStatus",
        "snapshotGroups",
        "snapshotOutbounds",
        "snapshotConnections",
        "clashMode",
        "logInit",
        "tailscaleStatus",
        "memoryStats",
        "trimMemory",
        "listProviders",
        "select",
        "setClashMode",
        "clearLogs",
        "closeConnection",
        "closeConnections",
        "diagRoute",
        "diagClearDns",
    )

    private val networkOps = setOf(
        "diagDns",
        "diagProbe",
        "clearMemoryCaches",
    )

    private val blockingOps = setOf(
        "fetchVia",
        "fetchRouted",
        "stun",
        "stop",
    )

    private val longOps = setOf(
        "urlTest",
        "reload",
        "warpRegister",
    )

    private val downloadOps = setOf(
        "updateProvider",
        "refreshRuleSet",
    )

    fun timeoutMs(op: String): Long = when (op) {
        in quickOps -> QUICK_MS
        in networkOps -> NETWORK_MS
        in blockingOps -> BLOCKING_MS
        in longOps -> LONG_MS
        in downloadOps -> DOWNLOAD_MS
        else -> DEFAULT_MS
    }
}

/**
 * Runs blocking IPC calls on a bounded daemon pool and bounds
 * how long the caller waits (audit C4).
 *
 * A hung core op can ignore interrupts (Binder transact, pipe
 * read), so the worker thread itself cannot always be
 * reclaimed immediately; what must never happen is unbounded
 * thread growth or a caller blocked forever. The pool is
 * therefore fixed-size with a bounded queue: hung workers
 * occupy slots until the core answers or dies (binder death
 * fails their transact/pipe read and frees them), excess
 * calls fail fast as [CoreIpcTimeoutException] instead of
 * queueing without limit, and every caller is released at its
 * timeout. [onTimeout] lets the caller force-unblock the
 * worker where possible (closing the reply pipe).
 */
internal class BoundedCallRunner(
    maxThreads: Int,
    queueCapacity: Int,
    threadName: String,
) {
    private val executor = ThreadPoolExecutor(
        maxThreads,
        maxThreads,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(queueCapacity),
        { runnable -> Thread(runnable, threadName).apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    )

    fun <T> run(
        op: String,
        timeoutMs: Long,
        onTimeout: () -> Unit = {},
        block: () -> T,
    ): T {
        val future = try {
            executor.submit(Callable { block() })
        } catch (error: RejectedExecutionException) {
            throw CoreIpcTimeoutException(
                "core ipc busy: too many hung calls, dropping op $op",
                error,
            )
        }
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (error: TimeoutException) {
            // Force-unblock first (pipe close), then interrupt;
            // either may free the worker, neither blocks us.
            runCatching { onTimeout() }
            future.cancel(true)
            throw CoreIpcTimeoutException(
                "core ipc op $op timed out after ${timeoutMs}ms",
                error,
            )
        } catch (error: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            throw IllegalStateException("core ipc op $op interrupted", error)
        } catch (error: ExecutionException) {
            val cause = error.cause
            if (cause is Exception) throw cause
            throw IllegalStateException("core ipc op $op failed", cause ?: error)
        }
    }
}
