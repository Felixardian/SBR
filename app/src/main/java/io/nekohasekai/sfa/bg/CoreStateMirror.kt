package io.nekohasekai.sfa.bg

import android.util.Log
import io.nekohasekai.libbox.CoreIpcClient
import io.nekohasekai.sfa.constant.Status
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * UI-process mirror of core-process service state (process
 * separation batch 3). BoxService statics live in :core after
 * the manifest flip, so UI readers (status gates, fake-alive
 * reconcile, rule-set/provider guards, log subscription) read
 * this mirror instead. It is refreshed from the serviceState
 * IPC op on every status callback and dashboardChanged event,
 * and explicitly (blocking, IO thread) before critical checks.
 *
 * [DashboardSnapshot.generation] replaces the old object
 * identity (===) checks: it increments in the core on every
 * dashboard publish/clear, so a changed generation means the
 * running service/config was swapped mid-operation.
 */
internal object CoreStateMirror {
    private const val TAG = "CoreStateMirror"

    data class DashboardSnapshot(
        val profileId: Long,
        val content: String,
        val generation: Long,
    )

    @Volatile var snapshot = ServiceStatusSnapshot(Status.Stopped, -1L)
        private set
    val status: Status get() = snapshot.status
    val statusGeneration: Long get() = snapshot.generation
    // Keep the high-water mark even when a clear drops the content.
    private var dashboardVersion = -1L
    @Volatile var foregroundPromoted: Boolean = false
        private set
    @Volatile var foregroundError: String? = null
        private set
    @Volatile var hasLiveTunFd: Boolean = false
        private set
    @Volatile var isApplyingProfile: Boolean = false
        private set
    @Volatile var running: Boolean = false
        private set

    private val _dashboard = MutableStateFlow<DashboardSnapshot?>(null)
    val dashboard = _dashboard.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** True when this process hosts the service itself (:core). */
    val isCoreProcess: Boolean get() = BoxService.hasActiveService

    private val refreshLock = Any()
    private var refreshing = false
    private var refreshPending = false
    private val sequence = java.util.concurrent.atomic.AtomicLong()
    private var appliedSequence = 0L // under CoreIpcClient

    fun refreshAsync() {
        if (isCoreProcess || !CoreIpcClient.isBound) return
        synchronized(refreshLock) {
            if (refreshing) {
                refreshPending = true
                return
            }
            refreshing = true
        }
        scope.launch {
            while (true) {
                refreshBlocking()
                synchronized(refreshLock) {
                    if (!refreshPending) {
                        refreshing = false
                        return@launch
                    }
                    refreshPending = false
                }
            }
        }
    }

    /** Blocking refresh; call off the main thread. */
    fun refreshBlocking(): Boolean {
        if (isCoreProcess) return true
        // A reply from a core process that has since died/been
        // replaced must not overwrite the new process's state.
        val boundAtStart = CoreIpcClient.boundService ?: return false
        val requestId = sequence.incrementAndGet()
        return runCatching {
            // Pick up core-process settings writes (startedByUser).
            runCatching {
                kotlinx.coroutines.runBlocking {
                    io.nekohasekai.sfa.database.Settings.dataStore.refresh()
                }
            }
            // Light refresh first: dashboard content can be a
            // full profile, only refetch it when the generation
            // (or profile) actually changed.
            val light = CoreIpcClient.executeObject(
                "serviceState",
                JSONObject().put("includeContent", false),
            )
            check(CoreIpcClient.boundService === boundAtStart) {
                "core process changed during serviceState refresh"
            }
            val current = _dashboard.value
            val generation = light.optLong("dashboardGeneration", 0L)
            val profileId = light.optLong("dashboardProfileId", -1L)
            val full = profileId >= 0 && (current == null ||
                current.generation != generation || current.profileId != profileId)
            val reply = if (full) CoreIpcClient.executeObject("serviceState") else light
            // Publish/unpublish take this same monitor. Never hold it during IPC.
            synchronized(CoreIpcClient) {
                if (CoreIpcClient.boundService !== boundAtStart || requestId < appliedSequence) {
                    false
                } else {
                    apply(reply, keepDashboard = !full && profileId >= 0).also {
                        if (it) appliedSequence = requestId
                    }
                }
            }
        }.onFailure { error ->
            Log.w(TAG, "serviceState refresh failed", error)
            // A dead-object failure means :core is gone, not a
            // transient IPC hiccup: invalidate the mirror so
            // reconcile sees Stopped instead of stale Started.
            var cause: Throwable? = error
            while (cause != null) {
                if (cause is android.os.DeadObjectException) {
                    synchronized(CoreIpcClient) {
                        if (CoreIpcClient.boundService === boundAtStart && requestId >= appliedSequence) {
                            appliedSequence = requestId
                            markCoreDead()
                        }
                    }
                    break
                }
                cause = cause.cause
            }
        }.getOrDefault(false)
    }

    @Synchronized
    fun apply(state: JSONObject, keepDashboard: Boolean = false): Boolean {
        val nextStatus = Status.values().getOrNull(state.optInt("status", -1)) ?: return false
        val nextGeneration = state.optLong("statusGeneration", -1L)
        val next = ServiceStatusSnapshot(nextStatus, nextGeneration)
        // A complete IPC snapshot may skip intermediate phases in a NEW
        // generation. Events and same-generation regressions stay strict.
        if (nextGeneration >= 0L && nextGeneration <= statusGeneration &&
            !acceptsStatus(snapshot, next)
        ) return false
        val version = state.optLong("dashboardGeneration", 0L)
        val profileId = state.optLong("dashboardProfileId", -1L)
        val current = _dashboard.value
        if (nextGeneration >= 0L && version < dashboardVersion) return false
        if (keepDashboard && (current == null || current.generation != version ||
                current.profileId != profileId)
        ) return false
        val content = if (state.isNull("dashboardContent")) "" else state.optString("dashboardContent")
        dashboardVersion = version
        foregroundPromoted = state.optBoolean("foregroundPromoted", false)
        foregroundError = state.optString("foregroundError").takeIf {
            !state.isNull("foregroundError") && it.isNotEmpty()
        }
        hasLiveTunFd = state.optBoolean("hasLiveTunFd", false)
        isApplyingProfile = state.optBoolean("isApplyingProfile", false)
        running = state.optBoolean("running", false)
        snapshot = next
        _dashboard.value = when {
            keepDashboard -> current
            profileId >= 0 && content.isNotEmpty() -> DashboardSnapshot(profileId, content, version)
            else -> null
        }
        return true
    }

    /**
     * :core died: every mirrored field is stale from this
     * moment. Without this, refreshBlocking() failing on the
     * dead binder left status=Started in the mirror and the
     * foreground reconcile trusted it (reverse fake-alive).
     */
    @Synchronized
    fun markCoreDead() {
        if (isCoreProcess) return
        snapshot = ServiceStatusSnapshot(Status.Stopped, -1L)
        dashboardVersion = -1L
        foregroundError = null
        foregroundPromoted = false
        hasLiveTunFd = false
        isApplyingProfile = false
        running = false
        _dashboard.value = null
    }

    @Synchronized
    fun onStatusChanged(newStatus: Status, generation: Long) {
        if (isCoreProcess) return
        if (generation >= 0L && statusGeneration >= 0L &&
            !acceptsStatus(
                ServiceStatusSnapshot(status, statusGeneration),
                ServiceStatusSnapshot(newStatus, generation),
            )
        ) {
            // LiveData may have coalesced Starting. Reconcile from the
            // bound service instead of treating a lone event as a snapshot.
            if (generation > statusGeneration) refreshAsync()
            runCatching {
                Log.w(TAG, "Dropping stale status callback $newStatus gen=$generation over $status gen=$statusGeneration")
            }
            return
        }
        snapshot = ServiceStatusSnapshot(newStatus, if (generation >= 0L) generation else statusGeneration)
        refreshAsync()
    }

    fun onCoreEvent(event: JSONObject) {
        if (event.optString("type") == "dashboardChanged") {
            refreshAsync()
        }
    }
}
