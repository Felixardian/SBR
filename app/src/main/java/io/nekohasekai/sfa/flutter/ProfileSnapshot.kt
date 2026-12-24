package io.nekohasekai.sfa.flutter

import io.nekohasekai.sfa.database.Profile

/**
 * Read-only projection for UI clients. A missing selection is reported,
 * never repaired as a side effect of reading the snapshot.
 */
internal data class ProfileSnapshot(
    val selectedProfileId: Long,
    val selectionState: String,
    val profiles: List<Map<String, Any>>,
) {
    fun toWire(): Map<String, Any> = mapOf(
        "selectedProfileId" to selectedProfileId,
        "selectionState" to selectionState,
        "profiles" to profiles,
    )
}

internal fun buildProfileSnapshot(
    profiles: List<Profile>,
    selectedProfileId: Long,
): ProfileSnapshot {
    val selectionState = when {
        selectedProfileId == -1L -> "none"
        profiles.any { it.id == selectedProfileId } -> "valid"
        else -> "missing"
    }
    return ProfileSnapshot(
        selectedProfileId = selectedProfileId,
        selectionState = selectionState,
        profiles = profiles.map(Profile::toWire),
    )
}
