package io.nekohasekai.sfa.bg

import io.nekohasekai.sfa.constant.Status
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreStateMirrorTest {
    private fun state(
        status: Status = Status.Started,
        profileId: Long = 7L,
        content: String? = "{\"log\":{}}",
        generation: Long = 3L,
        statusGeneration: Long = -1L,
    ): JSONObject = JSONObject()
        .put("status", status.ordinal)
        .put("statusGeneration", statusGeneration)
        .put("foregroundPromoted", true)
        .put("hasLiveTunFd", true)
        .put("isApplyingProfile", false)
        .put("running", true)
        .put("dashboardProfileId", profileId)
        .put("dashboardContent", content ?: JSONObject.NULL)
        .put("dashboardGeneration", generation)

    @Test
    fun applyPublishesDashboardSnapshot() {
        CoreStateMirror.apply(state())
        assertEquals(Status.Started, CoreStateMirror.status)
        assertTrue(CoreStateMirror.foregroundPromoted)
        assertTrue(CoreStateMirror.hasLiveTunFd)
        assertFalse(CoreStateMirror.isApplyingProfile)
        val dashboard = CoreStateMirror.dashboard.value
        assertEquals(7L, dashboard?.profileId)
        assertEquals(3L, dashboard?.generation)
    }

    @Test
    fun lightRefreshKeepsDashboardContent() {
        CoreStateMirror.apply(state())
        // Light serviceState omits content; keepDashboard must
        // not blank the snapshot rule-set guards rely on.
        CoreStateMirror.apply(state(content = null), keepDashboard = true)
        assertEquals(3L, CoreStateMirror.dashboard.value?.generation)
        assertEquals("{\"log\":{}}", CoreStateMirror.dashboard.value?.content)
    }

    @Test
    fun staleGenerationSnapshotDoesNotOverwriteNewerStatus() {
        CoreStateMirror.markCoreDead()
        CoreStateMirror.apply(state(status = Status.Starting, statusGeneration = 2L))
        assertEquals(Status.Starting, CoreStateMirror.status)
        assertEquals(2L, CoreStateMirror.statusGeneration)
        // Snapshot read before the restart, applied late.
        CoreStateMirror.apply(state(status = Status.Stopped, statusGeneration = 1L))
        assertEquals(Status.Starting, CoreStateMirror.status)
        assertEquals(2L, CoreStateMirror.statusGeneration)
        // Same-generation regression is dropped too.
        CoreStateMirror.apply(state(status = Status.Started, statusGeneration = 2L))
        CoreStateMirror.apply(state(status = Status.Starting, statusGeneration = 2L))
        assertEquals(Status.Started, CoreStateMirror.status)
    }

    @Test
    fun markCoreDeadResetsGenerationBaseline() {
        CoreStateMirror.apply(state(status = Status.Started, statusGeneration = 9L))
        CoreStateMirror.markCoreDead()
        assertEquals(-1L, CoreStateMirror.statusGeneration)
        // Restarted :core process starts again at generation 1.
        CoreStateMirror.apply(state(status = Status.Starting, statusGeneration = 1L))
        assertEquals(Status.Starting, CoreStateMirror.status)
        assertEquals(1L, CoreStateMirror.statusGeneration)
    }

    @Test
    fun markCoreDeadInvalidatesStaleStarted() {
        CoreStateMirror.apply(state())
        assertEquals(Status.Started, CoreStateMirror.status)
        CoreStateMirror.markCoreDead()
        assertEquals(Status.Stopped, CoreStateMirror.status)
        assertFalse(CoreStateMirror.foregroundPromoted)
        assertFalse(CoreStateMirror.hasLiveTunFd)
        assertNull(CoreStateMirror.dashboard.value)
    }

    @Test
    fun clearedDashboardDropsSnapshot() {
        CoreStateMirror.apply(state())
        CoreStateMirror.apply(
            state(status = Status.Stopped, profileId = -1L, content = null, generation = 4L),
        )
        assertEquals(Status.Stopped, CoreStateMirror.status)
        assertNull(CoreStateMirror.dashboard.value)
    }

    @Test
    fun fullSnapshotCanSkipStartingButEventsCannot() {
        for (phase in listOf(Status.Started, Status.Stopping)) {
            CoreStateMirror.markCoreDead()
            CoreStateMirror.apply(state(Status.Stopped, statusGeneration = 0L))
            CoreStateMirror.onStatusChanged(phase, 2L)
            assertEquals(Status.Stopped, CoreStateMirror.status)
            CoreStateMirror.apply(state(phase, statusGeneration = 2L))
            assertEquals(phase, CoreStateMirror.status)
            assertEquals(2L, CoreStateMirror.statusGeneration)
        }
        CoreStateMirror.markCoreDead()
    }

    @Test
    fun lateDashboardCannotRollBackOrResurrectAfterClear() {
        CoreStateMirror.markCoreDead()
        CoreStateMirror.apply(state(generation = 3L, statusGeneration = 1L))
        CoreStateMirror.apply(state(generation = 2L, statusGeneration = 1L))
        assertEquals(3L, CoreStateMirror.dashboard.value?.generation)
        CoreStateMirror.apply(state(profileId = -1L, content = null, generation = 4L, statusGeneration = 1L))
        CoreStateMirror.apply(state(generation = 3L, statusGeneration = 1L))
        assertNull(CoreStateMirror.dashboard.value)
        CoreStateMirror.markCoreDead()
    }
}
