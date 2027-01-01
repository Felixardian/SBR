package io.nekohasekai.libbox

import org.json.JSONObject

/** Owned by one local CommandClient session and serialized by its pollLock. */
internal class ConnectionPoll {
    private data class Stamp(
        val generation: Long,
        val revision: Long,
        val up: Long,
        val down: Long,
    )

    private var source: ConnectionWindow? = null
    private var delivered: Stamp? = null
    private var legacy = false
    private var previousRaw: String? = null

    fun read(window: ConnectionWindow, status: () -> JSONObject, deliver: (String) -> Unit) {
        if (window !== source) {
            source = window
            delivered = null
            previousRaw = null
            legacy = false
        }
        val current = if (legacy) null else runCatching { status() }.getOrNull()
        // Older kernels have no membership revision. Comparing counts alone
        // would miss an idle close and a new connection within one second.
        if (current != null && !current.has("connection_revision")) legacy = true
        val stamp = current?.takeUnless { legacy }?.let {
            runCatching {
                Stamp(it.getLong("generation"), it.getLong("connection_revision"),
                    it.getLong("traffic_up"), it.getLong("traffic_down"))
            }.getOrNull()
        }
        if (stamp != null && stamp == delivered) return
        // A UI read cached just before a change must never be associated
        // with the newer revision. Commit only after successful delivery.
        val raw = window.read(fresh = !legacy)
        if (legacy && raw == previousRaw) return
        deliver(raw)
        delivered = stamp
        previousRaw = raw.takeIf { legacy && it.length <= 1_048_576 }
    }
}
