package io.nekohasekai.sfa.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FlutterRenderPolicyTest {
    @Test
    fun measuredPortraitWindowUsesOnlyTheRendererFlag() {
        assertEquals(
            listOf("--enable-impeller=false"),
            FlutterRenderPolicy.select("SM-S9280", 37, 1440, 3120)?.toList(),
        )
    }

    @Test
    fun unknownDevicesReleasesAndWindowSizesKeepEngineDefaults() {
        assertNull(FlutterRenderPolicy.select("SM-S928B", 37, 1440, 3120))
        assertNull(FlutterRenderPolicy.select("SM-S9280", 36, 1440, 3120))
        assertNull(FlutterRenderPolicy.select("SM-S9280", 38, 1440, 3120))
        assertNull(FlutterRenderPolicy.select("SM-S9280", 37, 1080, 2340))
        assertNull(FlutterRenderPolicy.select("SM-S9280", 37, 3120, 1440))
        assertNull(FlutterRenderPolicy.select("SM-S9280", 37, 1440, 1560))
    }
}
