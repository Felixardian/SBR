package io.nekohasekai.sfa.bg

import org.junit.Assert.assertEquals
import org.junit.Test

class PowerSnapshotTest {
    private fun task(comm: String, pid: Int = 4) = PowerSnapshot.thread(
        "7 ($comm) S 1 0 0 0 0 0 0 0 0 0 31 11 0 0 0 0 0 0 87654 0 0", pid
    )

    @Test fun statHandlesParenthesesAndRedactsNames() {
        val row = task("unlisted ) task")
        assertEquals(7, row.getInt(0))
        assertEquals(87654L, row.getLong(1))
        assertEquals(42L, row.getLong(2))
        assertEquals("other", row.getString(3))
        assertEquals("sb-tun-read", task("sb-tun-read").getString(3))
        assertEquals("main", task("unknown", 7).getString(3))
    }
}
