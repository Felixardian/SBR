package io.nekohasekai.sfa.compose

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * QR entry smoke: opening the scanner must never crash, even on an
 * emulator without a usable camera / with ML Kit unavailable. Either the
 * preview hint or an error/permission card must be shown.
 * Regression test for the compose.4 "从二维码下载" flash crash.
 */
@RunWith(AndroidJUnit4::class)
class QrScannerLaunchTest {
    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val cameraPermission: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.CAMERA)

    @Test
    fun qrScannerOpensWithoutCrashing() {
        composeRule.setContent {
            MiuixTheme(colors = lightColorScheme()) {
                Scaffold {
                    QrScannerPage(title = "扫码导入配置", onBack = {}) {}
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 15_000) {
            listOf("将二维码放入框内，识别成功后自动返回。", "相机启动失败", "需要相机权限")
                .any { text ->
                    composeRule.onAllNodes(
                        androidx.compose.ui.test.hasText(text),
                    ).fetchSemanticsNodes().isNotEmpty()
                }
        }
        composeRule.onNodeWithText("扫码导入配置").assertIsDisplayed()
    }
}
