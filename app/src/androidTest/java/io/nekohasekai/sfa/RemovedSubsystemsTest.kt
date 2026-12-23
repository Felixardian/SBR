package io.nekohasekai.sfa

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sbr.box.BuildConfig
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Removed optional feature clusters must not regress into the Android host APK. */
@RunWith(AndroidJUnit4::class)
class RemovedSubsystemsTest {
    @Test
    fun deadClustersAbsent() {
        assertTrue(BuildConfig.VERSION_CODE >= 19)
        val dead = listOf(
            "io.nekohasekai.sfa.flutter.BoxCapture",
            "io.nekohasekai.sfa.flutter.BoxTools",
            "io.nekohasekai.sfa.terminal.TerminalSessionManager",
            "io.nekohasekai.sfa.usbip.USBIPManager",
            "io.nekohasekai.sfa.bg.USBIPService",
            "io.nekohasekai.sfa.bg.TaildropSendService",
            "io.nekohasekai.sfa.backend.tools.TaildropViewModel",
            "io.nekohasekai.sfa.backend.tools.OpenConnectStatusViewModel",
            "io.nekohasekai.sfa.backend.tools.OpenVPNStatusViewModel",
            "io.nekohasekai.sfa.backend.tools.NetworkQualityViewModel",
            "io.nekohasekai.sfa.flutter.BoxUpdates",
            "io.nekohasekai.sfa.flutter.BoxWebDAV",
            "io.nekohasekai.sfa.backend.dashboard.DashboardViewModel",
        )
        for (name in dead) {
            try {
                Class.forName(name)
                fail("dead class still present: $name")
            } catch (_: ClassNotFoundException) {
                // expected
            }
        }
    }
}
