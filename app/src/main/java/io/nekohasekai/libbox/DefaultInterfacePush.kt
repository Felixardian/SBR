package io.nekohasekai.libbox

/**
 * Pure decision logic for default-interface pushes into the
 * kernel, split from CommandServer so it is unit-testable
 * without Android/native.
 */

/** Last interface state the kernel acknowledged, per handle. */
internal data class SentDefaultInterface(
    val handle: Long,
    val name: String,
    val type: Int,
    val networkId: Long,
)

/**
 * Whether a push must additionally reset kernel network
 * bindings. Only an identity switch the interface update
 * cannot express needs it: same name and type as last sent
 * (Wi-Fi A -> B on wlan0, cellular reconnect) with a changed
 * network identity. A name/type change is visible in the
 * update itself; a first push to a fresh handle has no
 * bindings to reset.
 */
internal fun shouldResetNetwork(
    sent: SentDefaultInterface?,
    handle: Long,
    name: String,
    type: Int,
    networkId: Long,
    identityChanged: Boolean,
): Boolean {
    if (name.isEmpty() || networkId < 0) return false
    if (sent == null || sent.handle != handle) return false
    if (sent.name != name || sent.type != type) return false
    return identityChanged || sent.networkId != networkId
}

/**
 * Bounded retry backoff for a failed native interface push:
 * delay before retry [attempt] (1-based), null when retries
 * are exhausted. A failed push must not be forgotten (the
 * kernel keeps the old network until the next switch), but
 * a wedged kernel must not be hammered forever either.
 */
internal fun interfacePushRetryDelayMs(attempt: Int): Long? =
    when (attempt) {
        1 -> 300L
        2 -> 600L
        3 -> 1_200L
        4 -> 2_400L
        5 -> 4_800L
        else -> null
    }
