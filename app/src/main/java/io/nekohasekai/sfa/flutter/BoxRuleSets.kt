package io.nekohasekai.sfa.flutter

import io.nekohasekai.libbox.CoreIpcClient
import io.nekohasekai.sfa.bg.BoxService
import io.nekohasekai.sfa.bg.CoreStateMirror
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.ProfileContent
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

internal data class RuleSetUpdateRequest(val profileId: Long, val revision: String, val tag: String) {
    fun validate() {
        require(profileId > 0 && revision.matches(Regex("[0-9a-f]{64}"))) { "Refresh the profile before updating its rule set" }
        require(tag.isNotBlank()) { "Select a remote rule set" }
    }
}

internal interface RuleSetUpdateTask : Closeable {
    fun run()
    fun join()
}

/** Owns JNI workers independently of the short configuration/bridge locks. */
internal class BoxRuleSets<T>(
    private val prepare: suspend (RuleSetUpdateRequest, (RuleSetUpdateTask) -> Unit) -> T,
    private val validate: suspend (T) -> Unit,
) : Closeable {
    private class Active(val job: Job) { var task: RuleSetUpdateTask? = null }
    private val access = Any()
    private val active = mutableMapOf<Pair<Long, String>, Active>()
    private var closed = false

    suspend fun update(request: RuleSetUpdateRequest) = coroutineScope {
        request.validate()
        val key = request.profileId to request.tag
        val owner = coroutineContext
        val operation = synchronized(access) {
            check(!closed) { "Rule set updating is no longer available" }
            check(key !in active) { "This rule set is already updating" }
            Active(owner.job).also { active[key] = it }
        }
        try {
            val target = prepare(request) { task ->
                val canceled = synchronized(access) {
                    check(operation.task == null) { "A rule set update already owns a task" }
                    operation.task = task
                    closed || !owner.job.isActive
                }
                if (canceled) cancel(operation)
            }
            owner.ensureActive()
            val task = synchronized(access) { checkNotNull(operation.task) }
            withScriptDebugTask(task::close, task::run)
            owner.ensureActive()
            validate(target)
        } finally {
            val task = synchronized(access) { operation.task }
            try { task?.close() } finally {
                try {
                    if (task != null) withContext(NonCancellable + Dispatchers.IO) { task.join() }
                } finally {
                    synchronized(access) { if (active[key] === operation) active.remove(key) }
                }
            }
        }
    }

    private fun cancel(operation: Active) {
        val task = synchronized(access) { operation.task }
        operation.job.cancel(CancellationException("Rule set update cancelled"))
        task?.close()
    }

    fun cancelAll() = synchronized(access) { active.values.toList() }.forEach(::cancel)

    override fun close() {
        synchronized(access) { closed = true }
        cancelAll()
    }
}

internal data class RuleSetUpdateProfile(val request: RuleSetUpdateRequest, val session: Long, val config: CoreStateMirror.DashboardSnapshot)

/**
 * Rule-set refresh executed in the :core process via IPC.
 * The native refresh is one blocking call with no cancellation
 * surface (same as before); close() only prevents a run that
 * has not started yet, it cannot interrupt the core-side call.
 */
private class IpcRuleSetUpdateTask(private val tag: String) : RuleSetUpdateTask {
    @Volatile private var closedTask = false
    override fun run() {
        if (closedTask) throw IllegalStateException("rule set update cancelled")
        CoreIpcClient.execute("refreshRuleSet", org.json.JSONObject().put("tag", tag))
    }
    override fun close() { closedTask = true }
    override fun join() {}
}

internal suspend fun prepareProfileRuleSetUpdate(
    request: RuleSetUpdateRequest,
    session: Long,
    created: (RuleSetUpdateTask) -> Unit,
): RuleSetUpdateProfile {
    kotlinx.coroutines.currentCoroutineContext().ensureActive()
    CommandTarget.requireLocalSession(session)
    require(BoxService.currentStatus == Status.Started && !BoxService.isApplyingProfile) { "Start the local profile before updating its rule set" }
    return ProfileContent.mutex.withLock {
        ProfileContent.snapshotMutex.withLock {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            CommandTarget.requireLocalSession(session)
            require(BoxService.currentStatus == Status.Started && !BoxService.isApplyingProfile) { "Start the local profile before updating its rule set" }
            CoreStateMirror.refreshBlocking()
            val config = CoreStateMirror.dashboard.value ?: error("The local service is not available")
            require(request.profileId == Settings.selectedProfile && request.profileId == config.profileId) { "Update rule sets from the current local profile" }
            require(request.revision == ProfileContent.revision(config.content)) { "The running profile changed; reload it before updating its rule set" }
            val profile = ProfileManager.get(request.profileId) ?: error("The profile no longer exists")
            require(request.revision == ProfileContent.revision(File(profile.typed.path).readText())) { "Configuration changed; reload it before saving" }
            CoreStateMirror.refreshBlocking()
            require(CoreStateMirror.dashboard.value?.generation == config.generation &&
                !BoxService.isApplyingProfile) {
                "The local service changed while preparing its rule set update"
            }
            CommandTarget.requireLocalSession(session)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val task = IpcRuleSetUpdateTask(request.tag)
            try {
                created(task)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                RuleSetUpdateProfile(request, session, config)
            } catch (failure: Exception) {
                task.close()
                throw failure
            }
        }
    }
}

internal suspend fun validateProfileRuleSetUpdate(target: RuleSetUpdateProfile) = ProfileContent.mutex.withLock {
    ProfileContent.snapshotMutex.withLock {
        CommandTarget.requireLocalSession(target.session)
        CoreStateMirror.refreshBlocking()
        require(BoxService.currentStatus == Status.Started && !BoxService.isApplyingProfile &&
            CoreStateMirror.dashboard.value?.generation == target.config.generation &&
            Settings.selectedProfile == target.request.profileId) { "The local profile changed during its rule set update" }
        val profile = ProfileManager.get(target.request.profileId) ?: error("The profile no longer exists")
        require(ProfileContent.revision(File(profile.typed.path).readText()) == target.request.revision) { "Configuration changed; reload it before saving" }
    }
}

/** Run a blocking kernel task, closing it if the caller is cancelled. */
internal suspend fun <T> withScriptDebugTask(close: () -> Unit, wait: () -> T): T = coroutineScope {
    val owner = coroutineContext
    val cancellation = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { close() }
    }
    try {
        withContext(Dispatchers.IO) {
            owner.ensureActive()
            try { wait() } catch (error: Exception) {
                owner.ensureActive()
                throw error
            }
        }
    } finally {
        cancellation.cancel()
    }
}
