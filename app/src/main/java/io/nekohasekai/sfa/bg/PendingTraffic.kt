package io.nekohasekai.sfa.bg

internal fun TrafficKey.summary() = copy(host = "其他", outbound = "其他", iface = "unknown", app = "")

/** Called under TrafficRecorder.lock. Preserve upload, download and request
 * totals even if a failed SQLite writer repeatedly returns the same batch. */
internal class PendingTraffic {
    private val rows = linkedMapOf<TrafficKey, TrafficDelta>()
    val size get() = rows.size

    fun merge(delta: TrafficDelta) {
        var key = delta.key
        if (size >= 4096 && key !in rows) {
            key = key.summary()
            if (size >= 8192 && key !in rows) {
                // More than 85 days of hourly retries. Retire the oldest slot,
                // outside the normal retention period, before accepting a new one.
                val oldest = rows.keys.minWith(compareBy({ it.day }, { it.hour }))
                rows.remove(oldest)
            }
        }
        rows[key] = rows[key]?.plus(delta) ?: delta.copy(key = key)
    }

    fun drain() = rows.values.toList().also { rows.clear() }
}
