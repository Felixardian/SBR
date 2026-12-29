package io.nekohasekai.sfa.bg

import io.nekohasekai.sfa.constant.Status
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One published service status, tagged with the generation that
 * owns it. Generations are assigned when a start intent is
 * accepted (even if it only queues behind a teardown) and grow
 * monotonically for the life of the :core process, so a late
 * callback from an older generation can always be told apart
 * from the current one -- across service-object recreation,
 * which used to reset the per-instance generation to zero.
 */
internal data class ServiceStatusSnapshot(
    val status: Status,
    val generation: Long,
) {
    companion object {
        val INITIAL = ServiceStatusSnapshot(Status.Stopped, 0L)
    }
}

/**
 * Whether [next] may replace [current] as the published status.
 *
 * Older generations never publish again: a forced teardown's
 * late Stopped, a stopped start's late Started, or a stale IPC
 * snapshot must not overwrite a newer generation's state. Within
 * one generation only forward transitions publish (plus
 * idempotent repeats), so a postValue-style regression such as
 * Stopped -> Starting from the same generation is dropped. A
 * newer generation may publish Starting (it began executing) or
 * Stopped (it was cancelled while queued); it may not jump
 * straight to Started/Stopping without its own Starting first.
 */
internal fun acceptsStatus(current: ServiceStatusSnapshot, next: ServiceStatusSnapshot): Boolean {
    if (next.generation < current.generation) return false
    if (next.generation > current.generation) {
        return next.status == Status.Starting || next.status == Status.Stopped
    }
    if (next.status == current.status) return true
    return when (current.status) {
        Status.Stopped -> false
        Status.Starting ->
            next.status == Status.Started ||
                next.status == Status.Stopping ||
                next.status == Status.Stopped
        Status.Started ->
            next.status == Status.Stopping || next.status == Status.Stopped
        Status.Stopping -> next.status == Status.Stopped
    }
}

/**
 * Process-wide serial queue for lifecycle work: start
 * execution, teardown, and reload bodies run one at a time, in
 * intent order, with no timeout escape into concurrency.
 *
 * This replaces the old bounded joins ("previous generation
 * still busy; starting anyway" after 30s, forced teardown
 * publishing Stopped after 5s+5s while native work was still
 * blocked). A start intent that arrives while a teardown is
 * still running queues behind it and only begins -- publishing
 * Starting and reporting the kernel lifecycle -- once the old
 * generation has fully settled. If native work hangs, the
 * service honestly stays in Stopping/Starting instead of two
 * generations touching the kernel globals at once; an explicit
 * stop still cancels a queued start.
 *
 * Jobs are never cancelled: cancelling a coroutine blocked in a
 * native call does not stop the native call, it only loses
 * track of it. Bodies are expected to handle their own errors;
 * anything escaping is reported to [onError] and the queue
 * moves on, so one failed generation cannot wedge every later
 * start.
 */
internal class SerialLifecycleQueue(
    private val onError: (Throwable) -> Unit,
) {
    private val lock = Any()
    private var tail: Job? = null

    // True on the thread currently executing a queued body, so
    // a re-entrant lifecycle call made synchronously from inside
    // native start/reload (same thread) can run inline instead
    // of queueing behind itself and deadlocking.
    private val executing = ThreadLocal<Boolean>()

    val isExecutingOnCurrentThread: Boolean
        get() = executing.get() == true

    @OptIn(DelicateCoroutinesApi::class)
    fun enqueue(block: suspend () -> Unit): Job {
        synchronized(lock) {
            val previous = tail
            val job = GlobalScope.launch(Dispatchers.IO) {
                // Unbounded join: serialization is the point.
                // The previous body always completes (errors are
                // contained below), so this cannot wait forever
                // on a dead job -- only on genuinely stuck
                // native work, which must settle first.
                previous?.join()
                try {
                    // Restore the worker's previous value at every suspension,
                    // and reinstall the marker wherever this body resumes.
                    withContext(executing.asContextElement(true)) { block() }
                } catch (error: Throwable) {
                    onError(error)
                }
            }
            tail = job
            return job
        }
    }

    /** Whether any queued/running lifecycle body is outstanding. */
    val isBusy: Boolean
        get() = synchronized(lock) { tail?.isActive == true }
}
