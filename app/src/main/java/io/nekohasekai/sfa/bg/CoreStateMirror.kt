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

    @Volatile var status: Status = Status.Stopped
        private set
    /** Generation owning [status] in the :core process; -1 = unknown/dead. */
    @Volatile var statusGeneration: Long = -1L
        private set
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

    fun refreshAsync() {
        if (isCoreProcess) return
        scope.launch { refreshBlocking() }
    }

    /** Blocking refresh; call off the main thread. */
    fun refreshBlocking(): Boolean {
        if (isCoreProcess) return true
        if (!CoreIpcClient.isBound) return false
        // A reply from a core process that has since died/been
        // replaced must not overwrite the new process's state.
        val boundAtStart = CoreIpcClient.boundService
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
            if (profileId >= 0 && (current == null ||
                    current.generation != generation || current.profileId != profileId)
            ) {
                apply(CoreIpcClient.executeObject("serviceState"))
            } else {
                apply(light, keepDashboard = profileId >= 0)
            }
            true
        }.onFailure { error ->
            Log.w(TAG, "serviceState refresh failed", error)
            // A dead-object failure means :core is gone, not a
            // transient IPC hiccup: invalidate the mirror so
            // reconcile sees Stopped instead of stale Started.
            var cause: Throwable? = error
            while (cause != null) {
                if (cause is android.os.DeadObjectException) {
                    markCoreDead()
                    break
                }
                cause = cause.cause
            }
        }.getOrDefault(false)
    }

    fun apply(state: JSONObject, keepDashboard: Boolean = false) {
        val nextStatus = Status.values().getOrElse(state.optInt("status", 0)) { Status.Stopped }
        val nextGeneration = state.optLong("statusGeneration", -1L)
        // Concurrent refreshes can complete out of order: a
        // snapshot read before a transition must not overwrite
        // the newer state a status callback already delivered.
        // Generation -1 (unknown) always applies; the mirror
        // baseline resets to -1 when :core dies, so a restarted
        // process's generation 1 is accepted.
        if (nextGeneration >= 0L && statusGeneration >= 0L &&
            !acceptsStatus(
                ServiceStatusSnapshot(status, statusGeneration),
                ServiceStatusSnapshot(nextStatus, nextGeneration),
            )
        ) {
            // runCatching: apply() is unit-tested against the
            // android Log stub, which throws when not mocked.
            runCatching {
                Log.w(TAG, "Dropping stale serviceState $nextStatus gen=$nextGeneration over $status gen=$statusGeneration")
            }
            return
        }
        status = nextStatus
        statusGeneration = nextGeneration
        foregroundPromoted = state.optBoolean("foregroundPromoted", false)
        foregroundError = state.optString("foregroundError").takeIf { it.isNotEmpty() }
        hasLiveTunFd = state.optBoolean("hasLiveTunFd", false)
        isApplyingProfile = state.optBoolean("isApplyingProfile", false)
        running = state.optBoolean("running", false)
        val profileId = state.optLong("dashboardProfileId", -1L)
        val content = state.optString("dashboardContent")
        _dashboard.value = when {
            profileId >= 0 && content.isNotEmpty() ->
                DashboardSnapshot(profileId, content, state.optLong("dashboardGeneration", 0L))
            keepDashboard -> _dashboard.value
            else -> null
        }
    }

    /**
     * :core died: every mirrored field is stale from this
     * moment. Without this, refreshBlocking() failing on the
     * dead binder left status=Started in the mirror and the
     * foreground reconcile trusted it (reverse fake-alive).
     */
    fun markCoreDead() {
        if (isCoreProcess) return
        status = Status.Stopped
        statusGeneration = -1L
        foregroundPromoted = false
        hasLiveTunFd = false
        isApplyingProfile = false
        running = false
        _dashboard.value = null
    }

    fun onStatusChanged(newStatus: Status, generation: Long) {
        if (isCoreProcess) return
        if (generation >= 0L && statusGeneration >= 0L &&
            !acceptsStatus(
                ServiceStatusSnapshot(status, statusGeneration),
                ServiceStatusSnapshot(newStatus, generation),
            )
        ) {
            runCatching {
                Log.w(TAG, "Dropping stale status callback $newStatus gen=$generation over $status gen=$statusGeneration")
            }
            return
        }
        status = newStatus
        if (generation >= 0L) statusGeneration = generation
        refreshAsync()
    }

    fun onCoreEvent(event: JSONObject) {
        if (event.optString("type") == "dashboardChanged") {
            refreshAsync()
        }
    }
}
