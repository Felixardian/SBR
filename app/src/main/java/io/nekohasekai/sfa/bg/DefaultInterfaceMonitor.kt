package io.nekohasekai.sfa.bg

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One resolved default interface. [networkId] is the Android
 * Network identity (netId): a Wi-Fi A -> B roam or a cellular
 * reconnect keeps the same interface name/type (wlan0/wifi,
 * rmnet/cellular) but is a different network, and the kernel
 * must reset its bindings for it instead of treating the
 * update as a no-op duplicate.
 */
internal data class DefaultInterface(
    val name: String,
    val index: Int,
    val networkId: Long,
    val isExpensive: Boolean,
)

/**
 * One publication to the listener. [sequence] increases with
 * every actual publication so consumers can drop a stale
 * queued event that a newer synchronous snapshot overtook.
 * [identityChanged] is true when this interface's network
 * identity differs from the previously published interface
 * (kept across an intervening none, reset for a new
 * listener, whose kernel starts cold).
 */
internal data class DefaultInterfacePublication(
    val networkInterface: DefaultInterface?,
    val sequence: Long,
    val identityChanged: Boolean,
)

/** Resolve and publish outside Android's callback thread; newer state cancels old work. */
internal class DefaultInterfaceMonitor<N : Any>(
    scope: CoroutineScope,
    private val resolve: suspend (N) -> DefaultInterface?,
    private val retryIntervalMillis: Long = 100,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
    private val initialSnapshotReady: (N) -> Boolean = { false },
    private val onFailure: (Exception) -> Unit = {},
) {
    private data class State<N>(
        val network: N? = null,
        val listener: (suspend (DefaultInterfacePublication) -> Unit)? = null,
        val initialPublication: CompletableDeferred<Unit>? = null,
        val revision: Long = 0,
    )

    private val state = MutableStateFlow(State<N>())

    /** Sequence of the most recent publication, 0 before the first. */
    @Volatile
    var lastSequence: Long = 0
        private set

    private val worker = scope.launch {
        var sequence = 0L
        var lastPublishedNetworkId: Long? = null
        var lastListener: (suspend (DefaultInterfacePublication) -> Unit)? = null
        state.collectLatest { current ->
            val listener = current.listener ?: return@collectLatest
            if (listener !== lastListener) {
                // A new consumer's kernel has no bindings to
                // reset; its first publication is a cold start,
                // not an identity switch.
                lastListener = listener
                lastPublishedNetworkId = null
            }
            // Debounce transitions: Available(not ready) -> none
            // -> ready, or Lost -> Available on a roam, arrive as
            // a burst whose intermediate none must not reach the
            // kernel (it would tear down bindings the new
            // network immediately needs). collectLatest cancels
            // this block when a newer state lands inside the
            // window; a real outage still publishes none once
            // the window expires with no successor.

            // Startup waits synchronously for the first publication. The
            // platform can opt in to resolving a complete snapshot now.
            // Once any publication has started, even a new listener must
            // keep the normal transition window.
            var initialProbe = debounceMillis > 0 && sequence == 0L &&
                current.initialPublication?.isActive == true &&
                current.network?.let(initialSnapshotReady) == true
            if (!initialProbe && debounceMillis > 0) delay(debounceMillis)
            var missingPublished = false
            while (true) {
                val networkInterface = try {
                    current.network?.let { resolve(it) }
                } catch (error: CancellationException) {
                    if (state.value === current) current.initialPublication?.cancel(error)
                    throw error
                } catch (error: Exception) {
                    onFailure(error)
                    null
                }
                // JNI/native reads can finish after cancellation. Never publish their old result.
                currentCoroutineContext().ensureActive()
                if (state.value !== current) return@collectLatest
                if (initialProbe) {
                    initialProbe = false
                    if (networkInterface == null) {
                        // Interface index not yet assigned, or lookup failed.
                        // Resolve again after the original settling window.
                        delay(debounceMillis)
                        continue
                    }
                }
                try {
                    if (networkInterface != null || !missingPublished) {
                        val identityChanged = networkInterface != null &&
                            lastPublishedNetworkId != null &&
                            lastPublishedNetworkId != networkInterface.networkId
                        sequence += 1
                        lastSequence = sequence
                        listener(
                            DefaultInterfacePublication(
                                networkInterface = networkInterface,
                                sequence = sequence,
                                identityChanged = identityChanged,
                            ),
                        )
                        currentCoroutineContext().ensureActive()
                        if (state.value !== current) return@collectLatest
                        if (networkInterface != null) {
                            lastPublishedNetworkId = networkInterface.networkId
                        }
                        current.initialPublication?.complete(Unit)
                        missingPublished = networkInterface == null
                    }
                    if (networkInterface != null || current.network == null) return@collectLatest
                } catch (error: CancellationException) {
                    if (state.value === current) current.initialPublication?.cancel(error)
                    throw error
                } catch (error: Exception) {
                    current.initialPublication?.completeExceptionally(error)
                    onFailure(error)
                }
                delay(retryIntervalMillis)
            }
        }
    }

    init {
        worker.invokeOnCompletion {
            state.value.initialPublication?.cancel(CancellationException("Default interface monitor stopped"))
        }
    }

    fun updateNetwork(network: N?) {
        state.update { it.copy(network = network, revision = it.revision + 1) }
    }

    fun setListener(listener: (suspend (DefaultInterfacePublication) -> Unit)?): Deferred<Unit>? {
        val initialPublication = listener?.let { CompletableDeferred<Unit>() }
        val previous = state.getAndUpdate {
            it.copy(listener = listener, initialPublication = initialPublication, revision = it.revision + 1)
        }
        previous.initialPublication?.cancel(CancellationException("Default interface listener replaced or removed"))
        if (!worker.isActive) {
            initialPublication?.cancel(CancellationException("Default interface monitor stopped"))
        }
        return initialPublication
    }

    suspend fun close() {
        setListener(null)
        state.update { it.copy(network = null, revision = it.revision + 1) }
        withContext(NonCancellable) { worker.cancelAndJoin() }
    }

    companion object {
        // Long enough to coalesce the Available/Lost burst of a
        // roam or reconnect, short enough that a real outage's
        // none and a genuine switch reach the kernel promptly.
        const val DEFAULT_DEBOUNCE_MILLIS = 180L
    }
}
