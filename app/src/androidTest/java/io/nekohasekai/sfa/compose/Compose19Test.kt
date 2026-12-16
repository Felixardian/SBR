package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sbr.box.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.19: App dead-code cleanup. The capture / terminal / USBIP /
 * Taildrop / OpenConnect clusters had no UI entry point and were removed;
 * they must not creep back into the APK.
 */
@RunWith(AndroidJUnit4::class)
class Compose19Test {

    @Test
    fun versionCode19() {
        assertTrue(BuildConfig.VERSION_CODE >= 19)
    }

    @Test
    fun deadClustersAbsent() {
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
            } catch (expected: ClassNotFoundException) {
                // expected
            }
        }
    }
}
