package io.nekohasekai.sfa.utils

/**
 * Epoch/flag state machine behind the [CommandClient]
 * wrapper (audit C2). Pure Kotlin so the emission rules are
 * unit-testable without Android.
 *
 * The bug this fixes: disconnect() while a connect was still
 * in flight (no client adopted yet) emitted nothing, leaving
 * handlers believing the session was still coming up; and a
 * server-initiated disconnect left state behind so a later
 * disconnect() emitted onDisconnected a second time.
 *
 * Rules: each connect attempt owns an epoch. onDisconnected
 * is claimed exactly once per epoch, and is owed when the
 * epoch is pending (connect in flight), notified
 * (onConnected already emitted), or established (client
 * adopted) at the moment the epoch ends — by owner
 * disconnect, by replacement connect, by server-initiated
 * disconnect, or by connect failure after onConnected.
 * Callbacks for superseded epochs claim nothing.
 *
 * Every method returns what the caller must emit; emissions
 * happen outside this lock (the wrapper serializes them so
 * onConnected/onDisconnected cannot invert).
 */
internal class CommandClientLifecycle {
    private var epoch = 0
    private var pendingEpoch: Int? = null
    private var notifiedEpoch: Int? = null
    private var establishedEpoch: Int? = null

    private fun disconnectOwed(): Boolean =
        pendingEpoch != null || notifiedEpoch != null || establishedEpoch != null

    private fun clearEpochFlags() {
        pendingEpoch = null
        notifiedEpoch = null
        establishedEpoch = null
    }

    /**
     * Start a connect attempt. Returns the new epoch and
     * whether onDisconnected is owed for the epoch it replaces
     * (a live, notified, or still-pending previous attempt).
     */
    @Synchronized
    fun beginConnect(): Pair<Int, Boolean> {
        val owed = disconnectOwed()
        clearEpochFlags()
        val newEpoch = ++epoch
        pendingEpoch = newEpoch
        return newEpoch to owed
    }

    /**
     * The connect for [epoch] returned successfully. True when
     * it is still the live epoch and its client may be adopted;
     * false when superseded (caller disconnects the client).
     */
    @Synchronized
    fun connectSucceeded(epoch: Int): Boolean {
        if (epoch != this.epoch) return false
        pendingEpoch = null
        establishedEpoch = epoch
        return true
    }

    /**
     * The connect for [epoch] threw. Returns
     * (emitOnDisconnected, emitOnConnectionError): the error is
     * owed only for the live epoch, and a disconnect is owed
     * first when onConnected had already been emitted for it.
     */
    @Synchronized
    fun connectFailed(epoch: Int): Pair<Boolean, Boolean> {
        if (epoch != this.epoch) return false to false
        val owed = notifiedEpoch == epoch || establishedEpoch == epoch
        clearEpochFlags()
        // Invalidate so a late connected/data callback for the
        // failed attempt cannot emit after the error.
        this.epoch++
        return owed to true
    }

    /**
     * libbox reported connected for [epoch]. True exactly once
     * for the live epoch: the caller emits onConnected and the
     * notified flag makes a later disconnect owe the pairing
     * onDisconnected.
     */
    @Synchronized
    fun connected(epoch: Int): Boolean {
        if (epoch != this.epoch || notifiedEpoch == epoch) return false
        notifiedEpoch = epoch
        return true
    }

    /**
     * libbox reported disconnected for [epoch] (service
     * stopped / stream ended). True when the caller must emit
     * onDisconnected (and drop the adopted client); afterwards
     * an owner disconnect() for the same epoch emits nothing.
     */
    @Synchronized
    fun disconnected(epoch: Int): Boolean {
        if (epoch != this.epoch) return false
        val owed = disconnectOwed()
        clearEpochFlags()
        // Invalidate so late connected/data callbacks for the
        // dead session claim nothing and cannot invert order.
        this.epoch++
        return owed
    }

    /**
     * Owner-initiated disconnect. Invalidates the live epoch
     * (in-flight connect callbacks become stale) and returns
     * whether onDisconnected is owed — including when a
     * connect is still in flight and no client exists yet.
     */
    @Synchronized
    fun beginDisconnect(): Boolean {
        val owed = disconnectOwed()
        clearEpochFlags()
        epoch++
        return owed
    }

    @Synchronized
    fun isActive(epoch: Int): Boolean = epoch == this.epoch
}
