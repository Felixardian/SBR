package io.nekohasekai.sfa.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.geometry.Offset
import io.nekohasekai.sfa.compose.liquid.IosLiquidGlassNavigationBar
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Home
import top.yukonga.miuix.kmp.icon.extended.Layers
import top.yukonga.miuix.kmp.icon.extended.Tune
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * compose.10: list rows hide the red delete text; swipe left reveals a
 * red delete button, tap deletes, swipe right / tap elsewhere closes.
 */
@RunWith(AndroidJUnit4::class)
class Compose10Test {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun swipeLeftRevealsDeleteAndTapDeletes() {
        val state = SwipeDeleteState()
        var deleted = 0
        var edited = 0
        composeRule.setContent {
            MiuixTheme(colors = lightColorScheme()) {
                Column {
                    SwipeDeleteRow(state, key = "a", onDelete = { deleted++ }) {
                        Text("规则一", Modifier.fillMaxWidth()
                            .clickable { edited++ }.padding(16.dp))
                    }
                    SwipeDeleteRow(state, key = "b", onDelete = { deleted += 10 }) {
                        Text("规则二", Modifier.fillMaxWidth()
                            .clickable { edited += 10 }.padding(16.dp))
                    }
                }
            }
        }
        // Delete buttons exist but are disabled until revealed.
        composeRule.onAllNodesWithText("删除")[0].assertIsNotEnabled()

        composeRule.onNodeWithText("规则一").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals("a", state.openKey)
        composeRule.onAllNodesWithText("删除")[0].assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, deleted)
        assertNull(state.openKey)
        assertEquals(0, edited)
    }

    @Test
    fun swipeRightAndTapElsewhereClose() {
        val state = SwipeDeleteState()
        var edited = 0
        composeRule.setContent {
            MiuixTheme(colors = lightColorScheme()) {
                Column {
                    SwipeDeleteRow(state, key = "a", onDelete = {}) {
                        Text("规则一", Modifier.fillMaxWidth()
                            .clickable { edited++ }.padding(16.dp))
                    }
                    SwipeDeleteRow(state, key = "b", onDelete = {}) {
                        Text("规则二", Modifier.fillMaxWidth()
                            .clickable { edited += 10 }.padding(16.dp))
                    }
                }
            }
        }
        // Open, then swipe right to close.
        composeRule.onNodeWithText("规则一").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals("a", state.openKey)
        composeRule.onNodeWithText("规则一").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertNull(state.openKey)

        // Open again, then tap the other row: closes without editing it.
        composeRule.onNodeWithText("规则一").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals("a", state.openKey)
        composeRule.onNodeWithText("规则二").performClick()
        composeRule.waitForIdle()
        assertNull(state.openKey)
        assertEquals(0, edited)
    }

    /**
     * Liquid-glass bar: press-drag the capsule across tabs and release;
     * it must follow and snap, firing onItemClick with the target tab.
     * Regression: compose.8 consumed gesture changes in one detector,
     * cancelling the other, so the capsule never dragged on device.
     */
    @Test
    fun liquidBarDragSnapsToTab() {
        var clicked = -1
        composeRule.setContent {
            MiuixTheme(colors = lightColorScheme()) {
                val backdrop = rememberLayerBackdrop()
                IosLiquidGlassNavigationBar(
                    items = listOf(
                        NavigationItem("首页", MiuixIcons.Home),
                        NavigationItem("代理", MiuixIcons.Layers),
                        NavigationItem("工具", MiuixIcons.Tune),
                    ),
                    selectedIndex = 2,
                    onItemClick = { clicked = it },
                    backdrop = backdrop,
                    isBlurActive = true,
                )
            }
        }
        composeRule.onNodeWithText("工具").performTouchInput {
            swipe(
                start = Offset(center.x, center.y),
                end = Offset(center.x - width * 2f, center.y),
                durationMillis = 400,
            )
        }
        composeRule.waitForIdle()
        assertEquals(0, clicked)
    }

    @Test
    fun longDropdownOpensFullScreenPicker() {
        var selected = -1
        val options = (1..20).map { "条件$it" }
        composeRule.setContent {
            MiuixTheme(colors = lightColorScheme()) {
                DropdownRow(
                    label = "条件", options = options, selectedIndex = 0,
                    descriptions = options.map { "说明$it" },
                    groups = options.map { if (it == "条件1") "分组一" else "分组二" },
                ) { selected = it }
            }
        }
        composeRule.onNodeWithText("条件1").performClick()
        composeRule.waitForIdle()
        // Full-screen page: search bar + group headers, not a floating menu.
        composeRule.onNodeWithText("分组一").assertIsDisplayed()
        composeRule.onNodeWithText("说明条件2").performClick()
        composeRule.waitForIdle()
        assertEquals(1, selected)
    }
}
