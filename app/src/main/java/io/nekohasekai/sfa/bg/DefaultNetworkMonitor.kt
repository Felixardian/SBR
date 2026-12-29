package io.nekohasekai.sfa.bg

import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.sfa.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.NetworkInterface

object DefaultNetworkMonitor {

    private val access = Any()
    private val lifecycle = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitor: DefaultInterfaceMonitor<DefaultNetworkListener.NetworkState>? = null
    // Identity of the registered listener generation, guarded
    // by access. A previous CommandServer closing late must
    // only detach its own listener: detaching unconditionally
    // removed the new generation's listener, after which
    // network switches stopped being reported and the
    // kernel's network_type froze until restart.
    private var currentListener: InterfaceUpdateListener? = null
    // Stable identity ids per Android Network. Network.getNetId
    // is a hidden API, so assign our own ids keyed by Network
    // equality (which is netId-based): the same underlying
    // network keeps its id across callback instances, a roam /
    // reconnect gets a new one. Capped: only current vs
    // previous identity matters, and an evicted network that
    // returns simply gets a fresh id (one extra reset).
    private val networkIds = LinkedHashMap<Network, Long>()
    private var nextNetworkId = 1L

    private fun networkIdOf(network: Network): Long = synchronized(access) {
        val id = networkIds.getOrPut(network) { nextNetworkId++ }
        while (networkIds.size > 16) {
            val eldest = networkIds.keys.firstOrNull { it != network } ?: break
            networkIds.remove(eldest)
        }
        id
    }
    @Volatile internal var networkState: DefaultNetworkListener.NetworkState? = null
        private set
    val defaultNetwork: Network? get() = networkState?.network

    data class DefaultInterfaceSnapshot(
        val name: String,
        val index: Int,
        val isExpensive: Boolean,
        val networkId: Long,
        /** Last monitor publication sequence; a snapshot is at
         *  least as new as every publication up to this. */
        val sequence: Long,
    )

    /** Current default interface, synchronously. The monitor's
     *  first publication fires before the native handle exists
     *  and is dropped, so the command server re-publishes this
     *  snapshot into the kernel right before native start;
     *  without it network_type stayed unset on cold start and
     *  Wi-Fi rules missed until the network changed. */
    fun currentDefaultInterface(): DefaultInterfaceSnapshot? {
        val state = networkState ?: return null
        val name = state.linkProperties?.interfaceName?.takeIf { it.isNotEmpty() } ?: return null
        val index = runCatching { NetworkInterface.getByName(name)?.index ?: -1 }
            .getOrDefault(-1)
        val expensive = state.capabilities
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false
        val sequence = synchronized(access) { monitor?.lastSequence ?: 0L }
        return DefaultInterfaceSnapshot(name, index, expensive, networkIdOf(state.network), sequence)
    }

    suspend fun start() = lifecycle.withLock {
        // A previous stop that timed out behind a stuck native start can
        // leave a stale monitor/state behind; the next start then dials
        // through a dead interface and hangs until the user toggles
        // airplane mode. Recover by tearing the stale monitor down
        // instead of failing or reusing its snapshot.
        if (synchronized(access) { monitor != null }) stopLocked()
        val newMonitor = synchronized(access) {
            networkState = null
            currentListener = null
            DefaultInterfaceMonitor(
                scope,
                ::findDefaultInterface,
                // Link properties and capabilities arrive independently.
                // Only accelerate a complete, non-VPN startup snapshot.
                // All other inputs retain the existing debounce and retry.
                initialSnapshotReady = { state ->
                    state.isReady &&
                        state.capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) == true
                },
            ) { error ->
                Log.e("DefaultNetworkMonitor", "Unable to update default interface", error)
            }.also { monitor = it }
        }
        try {
            DefaultNetworkListener.start(this) { state ->
                synchronized(access) {
                    if (monitor === newMonitor) {
                        networkState = state
                        // Wait for the callback's properties/capabilities without polling a null
                        // snapshot. Only a known interface whose index is late needs retries.
                        newMonitor.updateNetwork(state?.takeIf { Build.VERSION.SDK_INT < Build.VERSION_CODES.O || it.isReady })
                    }
                }
            }
            seedCurrentNetwork(newMonitor)
        } catch (error: Exception) {
            synchronized(access) {
                if (monitor === newMonitor) {
                    monitor = null
                    networkState = null
                    currentListener = null
                }
            }
            withContext(NonCancellable) {
                try {
                    DefaultNetworkListener.stop(DefaultNetworkMonitor)
                } catch (cleanupError: Exception) {
                    if (cleanupError !== error) error.addSuppressed(cleanupError)
                } finally {
                    newMonitor.close()
                }
            }
            throw error
        }
    }

    suspend fun stop() = lifecycle.withLock { stopLocked() }

    private suspend fun stopLocked() {
        val previous = synchronized(access) {
            val previous = monitor
            monitor = null
            networkState = null
            currentListener = null
            previous
        }
        withContext(NonCancellable) {
            try {
                DefaultNetworkListener.stop(DefaultNetworkMonitor)
            } finally {
                previous?.close()
            }
        }
    }

    /** Publish the current default network immediately instead of
     *  waiting for the first callback, which may be delayed or carry a
     *  stale interface after a network change. */
    private fun seedCurrentNetwork(owner: DefaultInterfaceMonitor<DefaultNetworkListener.NetworkState>) {
        val connectivity = Application.connectivity
        val network = connectivity.activeNetwork ?: return
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return
        // Only exclude VPN interfaces: publishing a tun interface as the
        // default would loop the core's own traffic. A pure-LAN network
        // without INTERNET capability is still a real default interface
        // and must seed readiness instead of waiting for a callback the
        // listener request (INTERNET + NOT_VPN + NOT_RESTRICTED) will
        // never deliver for it.
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return
        val state = DefaultNetworkListener.NetworkState(
            network, connectivity.getLinkProperties(network), capabilities,
        )
        if (!state.isReady) return
        synchronized(access) {
            if (monitor === owner && networkState == null) {
                networkState = state
                owner.updateNetwork(state)
            }
        }
    }

    /** Bounded wait for a usable default network before core start, so
     *  provider/rule-set downloads do not block on a dead interface.
     *
     *  This is a best-effort grace period, not a gate: it returns false
     *  (and the caller proceeds anyway) when no matching network shows
     *  up. If some network is already active but never becomes ready
     *  here -- an existing VPN, a restricted network, or a pure-LAN
     *  network the listener request filters out -- waiting the full
     *  timeout cannot change that, so return after a short grace for
     *  the first callback snapshot instead of stalling every start. */
    suspend fun awaitReady(timeoutMs: Long): Boolean {
        val start = System.currentTimeMillis()
        val deadline = start + timeoutMs
        while (true) {
            if (networkState?.isReady == true) return true
            val now = System.currentTimeMillis()
            if (now >= deadline) return networkState?.isReady == true
            if (now - start >= ACTIVE_NETWORK_GRACE_MS &&
                Application.connectivity.activeNetwork != null
            ) return networkState?.isReady == true
            delay(100)
        }
    }

    suspend fun require(): Network {
        val network = defaultNetwork
        if (network != null) {
            return network
        }
        return DefaultNetworkListener.get()
    }

    fun setListener(listener: InterfaceUpdateListener?) {
        val initialPublication = synchronized(access) {
            check(monitor != null || listener == null) { "Default network monitor stopped" }
            currentListener = listener
            monitor?.setListener(listener?.let { target ->
                { publication ->
                    val networkInterface = publication.networkInterface
                    target.updateDefaultInterface(
                        networkInterface?.name.orEmpty(),
                        networkInterface?.index ?: -1,
                        // Real metered state from capabilities,
                        // matching the cold-start snapshot: the
                        // switch path used to hard-code false, so
                        // expensive rules flipped on first switch.
                        networkInterface?.isExpensive ?: false,
                        false,
                        networkInterface?.networkId ?: -1L,
                        publication.identityChanged,
                        publication.sequence,
                    )
                }
            })
        }
        // libbox starts router downloads after this synchronous bridge returns.
        // Even the initial empty update must finish populating its interfaces.
        // The worker can acquire access, so never await while holding that lock.
        initialPublication?.let { publication -> runBlocking { publication.await() } }
    }

    /**
     * Detach [listener] only if it is still the registered
     * generation. A stale CommandServer closing after a new
     * one registered (switch back after revoke) must not
     * detach the live listener.
     */
    fun clearListener(listener: InterfaceUpdateListener) {
        synchronized(access) {
            if (currentListener !== listener) return
            currentListener = null
            monitor?.setListener(null)
        }
    }

    private fun findDefaultInterface(state: DefaultNetworkListener.NetworkState): DefaultInterface? {
        // Android 7 only sends onAvailable for an already existing default network.
        // Fill its initial snapshot on the worker, then let the new state drive the
        // core update. API 26+ supplies both values in the callbacks themselves.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O && !state.isReady) {
            val refreshed = state.copy(
                linkProperties = state.linkProperties ?: Application.connectivity.getLinkProperties(state.network),
                capabilities = state.capabilities ?: Application.connectivity.getNetworkCapabilities(state.network),
            )
            if (refreshed.isReady) synchronized(access) {
                if (networkState === state) {
                    networkState = refreshed
                    monitor?.updateNetwork(refreshed)
                }
            }
            return null
        }
        val name = state.linkProperties?.interfaceName ?: return null
        val networkInterface = NetworkInterface.getByName(name) ?: return null
        if (networkInterface.index <= 0) return null
        val expensive = state.capabilities
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false
        return DefaultInterface(name, networkInterface.index, networkIdOf(state.network), expensive)
    }

    // Readiness only needs a named interface: the listener request
    // already filters callbacks to INTERNET + NOT_VPN + NOT_RESTRICTED,
    // and seedCurrentNetwork() excludes VPN interfaces itself.
    // Requiring INTERNET/NOT_VPN again here only added false waits for
    // LAN-only or transient-capability snapshots. (The listener request
    // itself lives in DefaultNetworkListener and still filters out
    // restricted / non-INTERNET networks from callbacks.)
    private val DefaultNetworkListener.NetworkState.isReady: Boolean
        get() = !linkProperties?.interfaceName.isNullOrEmpty()

    // Seed/callback delivery is near-instant when a usable network
    // exists; when activeNetwork is a VPN (previous instance still
    // tearing down, or another VPN app) the NOT_VPN listener can
    // still deliver the underlying network, but 1.5s of grace made
    // every such start feel stuck. 500ms covers callback delivery.
    private const val ACTIVE_NETWORK_GRACE_MS = 500L
}
