package io.nekohasekai.sfa.flutter

import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderSchedule108Test {
    @Test
    fun remoteScheduleMatchesCore() {
        for (duration in listOf("", "-1s", "0s")) {
            assertEquals(1440, providerIntervalMinutes(duration))
        }
        assertEquals(60, providerIntervalMinutes("1s"))
        assertEquals(90, providerIntervalMinutes("90m"))
    }
}
