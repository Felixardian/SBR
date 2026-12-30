package io.nekohasekai.sfa.utils

/** At most one I/O worker and one pending level. Android's numeric order is
 * not severity order: RUNNING_CRITICAL (15) outranks UI_HIDDEN (20). */
internal class MemoryPressure(
    private val schedule: (() -> Unit) -> Unit,
    private val trim: (Int) -> Unit,
) {
    private var pending = 0
    private var draining = false

    fun offer(level: Int) {
        if (severity(level) == 0) return
        synchronized(this) {
            if (severity(level) > severity(pending)) pending = level
            if (draining) return
            draining = true
        }
        schedule(::drain)
    }

    private fun drain() {
        while (true) {
            val level = synchronized(this) {
                if (pending == 0) {
                    draining = false
                    return
                }
                pending.also { pending = 0 }
            }
            // Service stop, binder loss or a host with an older kernel is benign.
            runCatching { trim(level) }
        }
    }

    private fun severity(level: Int) = when (level) {
        5, 20 -> 1
        10, 40 -> 2
        15, 60, 80 -> 3
        else -> 0
    }
}
