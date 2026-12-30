package io.nekohasekai.sfa.backend.connections

import io.nekohasekai.sfa.backend.model.Connection

/** Immutable snapshots let a conflated UI consumer compare against its last delivery. */
internal class ConnectionStore {
    private companion object {
        const val HISTORY_LIMIT = 2_000
        const val HISTORY_TTL_MS = 300_000L
    }

    enum class Type { NEW, UPDATE, CLOSED }
    data class Event(
        val type: Type,
        val id: String,
        val connection: Connection? = null,
        val upload: Long = 0,
        val download: Long = 0,
        val closedAt: Long = 0,
    )

    private var snapshot: Map<String, Connection> = emptyMap()

    fun clear(): Map<String, Connection> = emptyMap<String, Connection>().also { snapshot = it }

    // Matches libbox command_types.go at v1.15.0-alpha.15, including the five-minute
    // closed history and final totals supplied by CLOSED events.
    fun apply(reset: Boolean, events: Sequence<Event>, now: Long): Map<String, Connection> {
        var changed: MutableMap<String, Connection>? = if (reset) linkedMapOf() else null
        fun current() = changed ?: snapshot
        fun mutable() = changed ?: snapshot.toMutableMap().also { changed = it }
        for (event in events) {
            val previous = current()[event.id]
            val next = when (event.type) {
                Type.NEW -> event.connection ?: continue
                Type.UPDATE -> previous?.copy(
                    upload = event.upload, download = event.download,
                    uploadTotal = previous.uploadTotal + event.upload,
                    downloadTotal = previous.downloadTotal + event.download,
                ) ?: continue
                Type.CLOSED -> (event.connection ?: previous)?.copy(
                    closedAt = event.closedAt.takeIf { it > 0 }, upload = 0, download = 0,
                ) ?: continue
            }
            if (next.outboundType == "dns") {
                if (previous != null) mutable().remove(event.id)
            } else if (next != previous) {
                mutable()[event.id] = next
            }
        }
        // Active rows are the basis for future deltas, never eviction candidates.
        // Do not copy the snapshot or sort on ordinary unchanged polls.
        val rows = current()
        var closedCount = 0
        var expired: MutableList<String>? = null
        for ((id, row) in rows) {
            val at = row.closedAt ?: continue
            if (now - at > HISTORY_TTL_MS) {
                (expired ?: mutableListOf<String>().also { expired = it }).add(id)
            } else {
                closedCount++
            }
        }
        expired?.let { ids ->
            val target = mutable()
            ids.forEach { target.remove(it) }
        }
        if (closedCount > HISTORY_LIMIT) {
            val target = mutable()
            // Stable sort breaks ties by insertion order even on out-of-order resets.
            target.entries.filter { it.value.closedAt != null }
                .sortedBy { it.value.closedAt }
                .take(closedCount - HISTORY_LIMIT)
                .forEach { target.remove(it.key) }
        }
        return (changed ?: snapshot).also { snapshot = it }
    }
}
