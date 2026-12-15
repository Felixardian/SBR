package io.nekohasekai.sfa.compose

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Power-button wiring smoke: tapping start must never be silent.
 * Regression test for the compose.5 bug where the notification/VPN
 * permission request was never actually shown and every start failure
 * was swallowed, so the button appeared dead on a fresh install.
 *
 * After the tap, either the status leaves 未连接 (启动中 while a
 * permission prompt is up, or 运行中), or a Snackbar error appears.
 * On the emulator the system VPN/notification prompt may be showing;
 * the status text stays 启动中 behind it, which satisfies the wait.
 */
@RunWith(AndroidJUnit4::class)
class ServicePowerTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun statusText(): String? = runCatching {
        composeRule.onNodeWithTag("service-status").fetchSemanticsNode()
            .config[SemanticsProperties.Text].firstOrNull()?.text
    }.getOrNull()

    private fun snackbarShown(): Boolean =
        listOf("权限", "失败", "错误", "配置", "permission", "configuration", "error", "failed").any { keyword ->
            composeRule.onAllNodes(hasText(keyword, substring = true, ignoreCase = true))
                .fetchSemanticsNodes().isNotEmpty()
        }

    @Test
    fun tappingPowerIsNeverSilent() {
        // Home must load and show the power button + stopped status.
        composeRule.waitUntil(timeoutMillis = 20_000) {
            statusText() == "未连接"
        }
        // Let async initialization + default-profile creation settle so
        // the tap exercises the permission path, not an empty config.
        Thread.sleep(3_000)
        composeRule.onNodeWithTag("service-power").performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            val status = statusText()
            (status != null && status != "未连接") || snackbarShown()
        }
    }
}
