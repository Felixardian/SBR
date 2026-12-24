package io.nekohasekai.sfa.database

import android.util.AtomicFile
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.bg.BoxService
import io.nekohasekai.sfa.constant.Status
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Date
import java.util.concurrent.atomic.AtomicLong

/** Serializes foreground edits with the background subscription updater. */
internal object ProfileContent {
    val mutex = Mutex()
    // Protect only persistence and startup reads. Never hold this while waiting for a restart.
    val snapshotMutex = Mutex()
    private val writeGeneration = AtomicLong()
    // File timestamps/length alone can miss equal-size writes and recovery within one clock tick.
    val generation: Long get() = writeGeneration.get()

    fun revision(content: String): String = MessageDigest.getInstance("SHA-256")
        .digest(content.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** A profile is checked as the complete configuration the core runs. */
    fun validate(content: String) {
        Libbox.checkConfig(ProfileFormat.stripBom(content))
    }

    fun requireStableService(status: Status = BoxService.currentStatus) {
        require(status in setOf(Status.Stopped, Status.Started) &&
            BoxService.currentStatus in setOf(Status.Stopped, Status.Started)) {
            "Wait for the service to finish starting or stopping"
        }
    }

    /**
     * Bounded wait for Starting/Stopping to settle, then the same
     * check as [requireStableService]. A profile switch tapped
     * during a normal (seconds-long) stop/start used to fail
     * immediately with "Wait for the service...", forcing the user
     * to guess when to retry; waiting here makes the switch just
     * take as long as the transition. Still bounded: a start stuck
     * on downloads reports the same error after [timeoutMs].
     * Callers must not hold a lock the start/stop path needs
     * (snapshotMutex); ProfileContent.mutex is fine.
     */
    suspend fun awaitStableService(timeoutMs: Long = 15_000, uiStatus: () -> Status = { BoxService.currentStatus }) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (BoxService.currentStatus !in setOf(Status.Stopped, Status.Started) ||
            uiStatus() !in setOf(Status.Stopped, Status.Started)
        ) {
            if (System.currentTimeMillis() >= deadline) break
            kotlinx.coroutines.delay(100)
        }
        requireStableService(uiStatus())
    }

    /** Caller holds [mutex] until the save, service application and any recovery finish. */
    suspend fun replaceLocked(
        profile: Profile,
        content: String,
        expectedRevision: String? = null,
        updatedAt: Date? = null,
        subscriptions: List<ProfileNodeSubscription>? = null,
        renamedNode: Pair<String, String>? = null,
        beforeCommit: () -> Unit = {},
        beforeSave: suspend () -> Unit = { requireStableService() },
        normalizeTemplateAuto: Boolean = false,
        preserveLocalNodes: Boolean = true,
        applySelected: suspend (recover: Boolean) -> Unit,
    ) {
        val file = File(profile.typed.path)
        val previous = if (file.exists()) file.readText() else null
        if (expectedRevision != null) {
            require(previous != null && revision(previous) == expectedRevision) { "Configuration changed; reload it before saving" }
        }
        // Rust test package direct pass-through: ui_* config editing
        // (preserve local nodes / retired capture cleanup / template
        // auto-group normalization) has no Rust JNI surface yet, so a
        // complete config is saved as supplied after BOM stripping
        // and kernel validation below. Local-node preservation across
        // subscription updates is therefore NOT done in this package.
        val cleaned = ProfileFormat.stripBom(content)
        validate(cleaned)
        val changed = previous != cleaned
        val previousSubscriptions = profile.typed.subscriptions
        val nextSubscriptions = if (subscriptions != null || previousSubscriptions.isNotEmpty()) {
            val tags = ProfileNodeSubscription.proxyTags(cleaned).toSet()
            (subscriptions ?: previousSubscriptions).map { source ->
                source.copy(tags = source.tags.map { tag ->
                    renamedNode?.takeIf { it.first == tag }?.second ?: tag
                }.filter { it in tags })
            }
        } else emptyList()
        ProfileNodeSubscription.read(nextSubscriptions.map { it.toWire() })
        val sourcesChanged = previousSubscriptions != nextSubscriptions
        if (!changed && updatedAt == null && !sourcesChanged) return
        val savedAt = updatedAt ?: if (changed && profile.typed.type == TypedProfile.Type.Local) Date() else null

        val apply = changed && profile.id == Settings.selectedProfile
        if (apply) beforeSave()
        val previousUpdatedAt = Date(profile.typed.lastUpdated.time)
        val previousMode = Settings.serviceMode
        val restore = mutableListOf<suspend () -> Unit>()
        if (changed) restore.add {
            if (previous != null) write(file, previous)
            else check(!file.exists() || file.delete()) { "Unable to restore profile file" }
        }
        if (savedAt != null || sourcesChanged) restore.add {
            profile.typed.lastUpdated = previousUpdatedAt
            profile.typed.subscriptions = previousSubscriptions
            check(ProfileManager.update(profile) == 1) { "Profile no longer exists" }
        }
        if (apply) restore.add {
            if (Settings.serviceMode != previousMode) Settings.saveServiceMode(previousMode)
        }
        ProfileChange.apply(
            save = {
                snapshotMutex.withLock {
                    beforeCommit()
                    if (apply) beforeSave()
                    if (changed) write(file, cleaned)
                    if (savedAt != null || sourcesChanged) {
                        if (savedAt != null) profile.typed.lastUpdated = savedAt
                        profile.typed.subscriptions = nextSubscriptions
                        check(ProfileManager.update(profile) == 1) { "Profile no longer exists" }
                    }
                }
            },
            restore = restore,
            restoreBarrier = { work -> snapshotMutex.withLock { work() } },
            applyService = { recover -> if (apply) applySelected(recover) },
        )
    }

    fun write(file: File, content: String) = write(file) { it.write(content.toByteArray()) }

    fun write(file: File, writeContent: (OutputStream) -> Unit) {
        val atomic = AtomicFile(file)
        try {
            val stream = atomic.startWrite()
            try {
                writeContent(stream)
                atomic.finishWrite(stream)
            } catch (e: Exception) {
                atomic.failWrite(stream)
                throw e
            }
        } finally {
            writeGeneration.incrementAndGet()
        }
    }
}
