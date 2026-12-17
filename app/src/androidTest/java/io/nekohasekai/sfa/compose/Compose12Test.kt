package io.nekohasekai.sfa.compose

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sbr.box.BuildConfig
import io.nekohasekai.sfa.bg.BoxService
import io.nekohasekai.sfa.constant.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * compose.12: package rename to com.sbr.box, Tailscale tool page
 * (replacing the local terminal), Wi-Fi location permission fix.
 */
@RunWith(AndroidJUnit4::class)
class Compose12Test {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun packageRenamedToSbrBox() {
        // rust-core branch: isolated test package coexists with the
        // formal com.sbr.box install.
        assertEquals("com.sbr.box.rusttest", BuildConfig.APPLICATION_ID)
        assertTrue(BuildConfig.VERSION_CODE >= 1001)
    }

    @Test
    fun foregroundLocationDoesNotBlockWifiRules() {
        // The reported bug: location allowed (even 始终允许) still blocked
        // because only ACCESS_BACKGROUND_LOCATION was checked.
        assertNull(BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            fineGranted = true, coarseGranted = false, backgroundGranted = false))
        assertNull(BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            fineGranted = false, coarseGranted = true, backgroundGranted = false))
        assertNull(BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            fineGranted = true, coarseGranted = true, backgroundGranted = true))
    }

    @Test
    fun missingLocationNamesTheMissingItem() {
        val none = BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            fineGranted = false, coarseGranted = false, backgroundGranted = false)
        assertNotNull(none)
        assertTrue(none!!.contains("始终允许"))
        val backgroundOnly = BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            fineGranted = false, coarseGranted = false, backgroundGranted = true)
        assertNotNull(backgroundOnly)
        assertTrue(backgroundOnly!!.contains("前台定位"))
        // Pre-Android-10: fine location is the requirement.
        assertNull(BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.P, fineGranted = true,
            coarseGranted = false, backgroundGranted = false))
        assertNotNull(BoxService.wifiLocationBlockReason(
            Build.VERSION_CODES.P, fineGranted = false,
            coarseGranted = true, backgroundGranted = false))
    }

    @Test
    fun tailscalePageShowsSettings() {
        val config = parseConfig(
            """{"outbounds":[{"type":"direct","tag":"direct"}],
               "endpoints":[{"type":"tailscale","tag":"ts-home","hostname":"phone",
                             "auth_key":"tskey-secret","accept_routes":true}]}""",
        )
        composeRule.setContent {
            MiuixTheme(colors = lightColorScheme()) {
                TailscalePage(config, Status.Stopped, onBack = {}, onSave = {})
            }
        }
        // compose.18 reference layout: enable switch + grouped settings.
        composeRule.onNodeWithText("Tailscale 设置").assertIsDisplayed()
        composeRule.onNodeWithText("启用 Tailscale").assertIsDisplayed()
        composeRule.onNodeWithText("前置代理").assertIsDisplayed()
        composeRule.onNodeWithText("phone").assertExists()
        // auth_key is never echoed back.
        composeRule.onNodeWithText("tskey-secret").assertDoesNotExist()
        // Runtime section is below the fold in the scrolling page.
        composeRule.onNodeWithText("服务未运行").assertExists()
    }
}
