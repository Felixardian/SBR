package io.nekohasekai.libbox

/**
 * Generation-guarded session state machine for the streaming
 * [CommandClient] (audit C1). Pure Kotlin so the transitions
 * are unit-testable without Android.
 *
 * Every connect attempt owns a monotonically increasing
 * generation. Disconnect (or a fatal poll failure) invalidates
 * the current generation, so work still in flight for an older
 * generation — a connect step, a snapshot poll, a select-event
 * refresh — can tell it is stale and must neither emit handler
 * callbacks nor tear down a newer session that has since taken
 * over the same client instance.
 *
 * All transitions are synchronized; callers perform the side
 * effects (subscribe, executor shutdown, handler callbacks)
 * outside this lock, keyed by the generation they claimed.
 */
internal class CommandSessionGate {
    enum class State { DISCONNECTED, CONNECTING, CONNECTED }

    private var generation = 0L
    private var state = State.DISCONNECTED

    /**
     * Claim a new session. Returns its generation, or null when
     * a session is already connecting/connected (connect is
     * idempotent, matching the old compare-and-set behaviour).
     */
    @Synchronized
    fun beginConnect(): Long? {
        if (state != State.DISCONNECTED) return null
        state = State.CONNECTING
        return ++generation
    }

    /** True while [gen] is the live session (connecting or connected). */
    @Synchronized
    fun isCurrent(gen: Long): Boolean =
        state != State.DISCONNECTED && gen == generation

    /** True only once [gen] finished connecting. Push events gate on this. */
    @Synchronized
    fun isConnected(gen: Long): Boolean =
        state == State.CONNECTED && gen == generation

    /**
     * CONNECTING -> CONNECTED for [gen]. False when the session
     * was invalidated mid-connect; the caller must abort and
     * clean up only its own generation's resources.
     */
    @Synchronized
    fun markConnected(gen: Long): Boolean {
        if (state != State.CONNECTING || gen != generation) return false
        state = State.CONNECTED
        return true
    }

    /**
     * Invalidate the live session. When [expectedGen] is given,
     * only that generation may be invalidated: a late failure
     * from an old poll must not disconnect a newer session.
     * Returns the invalidated generation, or null when there
     * was nothing (left) to invalidate.
     */
    @Synchronized
    fun invalidate(expectedGen: Long? = null): Long? {
        if (state == State.DISCONNECTED) return null
        if (expectedGen != null && expectedGen != generation) return null
        val invalidated = generation
        state = State.DISCONNECTED
        // Bump so every in-flight holder of the old generation
        // observes itself as stale even before a reconnect.
        generation++
        return invalidated
    }

    @Synchronized
    fun currentGeneration(): Long = generation

    @Synchronized
    fun currentState(): State = state
}

/**
 * Coalesces bursts of refresh requests (select push events)
 * into at most one queued run plus one rerun, so a chatty
 * event source can never pile up unbounded poll work on the
 * session executor (audit C1). Pure Kotlin, unit-testable.
 *
 * Protocol: [request] returns true when the caller must
 * schedule a run; the run must call [finish] exactly once,
 * which returns true when another run must be scheduled
 * because requests arrived while it was queued/running.
 * [reset] abandons the cycle (executor rejected/shut down).
 */
internal class PollCoalescer {
    private var scheduled = false
    private var rerunRequested = false

    @Synchronized
    fun request(): Boolean {
        if (scheduled) {
            rerunRequested = true
            return false
        }
        scheduled = true
        return true
    }

    @Synchronized
    fun finish(): Boolean {
        if (rerunRequested) {
            rerunRequested = false
            return true
        }
        scheduled = false
        return false
    }

    @Synchronized
    fun reset() {
        scheduled = false
        rerunRequested = false
    }
}
