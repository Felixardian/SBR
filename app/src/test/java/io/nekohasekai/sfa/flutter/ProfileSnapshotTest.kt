package io.nekohasekai.sfa.flutter

import io.nekohasekai.sfa.database.Profile
import io.nekohasekai.sfa.database.TypedProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileSnapshotTest {
    private fun profile(id: Long, order: Long, name: String, remote: Boolean = false) =
        Profile(
            id = id,
            userOrder = order,
            name = name,
            typed = TypedProfile().apply {
                type = if (remote) TypedProfile.Type.Remote else TypedProfile.Type.Local
                remoteURL = if (remote) "https://example.com/profile" else ""
                isDefault = id == 1L
                autoUpdate = remote
                autoUpdateInterval = 360
            },
        )

    @Test
    fun snapshotPreservesDatabaseOrderAndWireFields() {
        val source = listOf(
            profile(id = 8L, order = 0L, name = "Remote", remote = true),
            profile(id = 3L, order = 1L, name = "Local"),
        )

        val snapshot = buildProfileSnapshot(source, selectedProfileId = 8L)

        assertEquals("valid", snapshot.selectionState)
        assertEquals(8L, snapshot.selectedProfileId)
        assertEquals(listOf(8L, 3L), snapshot.profiles.map { it["id"] })
        assertEquals("Remote", snapshot.profiles[0]["name"])
        assertEquals(true, snapshot.profiles[0]["remote"])
        assertEquals("https://example.com/profile", snapshot.profiles[0]["url"])
        assertEquals(false, snapshot.profiles[1]["remote"])
        assertEquals("", snapshot.profiles[1]["url"])
        assertTrue(snapshot.profiles[0].containsKey("subscriptions"))
        assertTrue(snapshot.profiles[0].containsKey("updatedAt"))
        assertTrue(snapshot.profiles[0].containsKey("interval"))
    }

    @Test
    fun missingSelectionIsReportedWithoutChoosingAnotherProfile() {
        val source = listOf(profile(id = 3L, order = 0L, name = "Existing"))

        val snapshot = buildProfileSnapshot(source, selectedProfileId = 99L)

        assertEquals(99L, snapshot.selectedProfileId)
        assertEquals("missing", snapshot.selectionState)
        assertEquals(listOf(3L), snapshot.profiles.map { it["id"] })
    }

    @Test
    fun noSelectionIsDistinctFromMissingSelection() {
        val snapshot = buildProfileSnapshot(
            listOf(profile(id = 3L, order = 0L, name = "Existing")),
            selectedProfileId = -1L,
        )

        assertEquals("none", snapshot.selectionState)
        assertFalse(snapshot.profiles.any { it["id"] == snapshot.selectedProfileId })
    }

    @Test
    fun wireEnvelopeHasOnlyReadProjectionFields() {
        val snapshot = buildProfileSnapshot(emptyList(), selectedProfileId = -1L)

        assertEquals(
            setOf("selectedProfileId", "selectionState", "profiles"),
            snapshot.toWire().keys,
        )
    }
}
