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
    ): JSONObject = JSONObject()
        .put("status", status.ordinal)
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
}
