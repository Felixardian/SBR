package io.nekohasekai.sfa.compose

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * compose.11: four-page rule flow (blank new rule, add-condition page,
 * type picker, value-over-type rows), clash-mode rule injection.
 */
@RunWith(AndroidJUnit4::class)
class Compose11Test {
    @get:Rule
    val composeRule = createComposeRule()

    private fun config() = parseConfig(
        """{"outbounds":[{"type":"selector","tag":"WIFI代理","outbounds":["direct"]},
           {"type":"direct","tag":"direct"}],
           "route":{"rules":[]},
           "dns":{"servers":[{"type":"udp","tag":"TX","server":"1.12.12.12"}],"rules":[]}}""",
    )

    @Test
    fun newRuleStartsBlankWithReferenceLayout() {
        composeRule.setContent {
            MiuixTheme(colors = lightColorScheme()) {
                RuleForm(config(), null, onClose = {}, onSave = {})
            }
        }
        composeRule.onNodeWithText("添加规则").assertIsDisplayed()
        composeRule.onNodeWithText("已启用").assertIsDisplayed()
        composeRule.onNodeWithText("同时满足多个条件").assertIsDisplayed()
        composeRule.onNodeWithText("添加条件").assertIsDisplayed()
        composeRule.onAllNodesWithText("目标")[0].assertIsDisplayed()
        composeRule.onNodeWithText("备注").assertIsDisplayed()
        // No pre-filled empty domain_suffix conditions.
        composeRule.onNodeWithText("域名后缀").assertDoesNotExist()
    }

    @Test
    fun addConditionFlowThroughTypePicker() {
        composeRule.setContent {
            MiuixTheme(colors = lightColorScheme()) {
                RuleForm(config(), null, onClose = {}, onSave = {})
            }
        }
        // Page 2: condition page with type row + value.
        composeRule.onNodeWithText("添加条件").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("条件").assertIsDisplayed()
        // Page 3: type picker, choose 网络协议.
        composeRule.onNodeWithText("域名后缀").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("条件类型").assertIsDisplayed()
        // 网络协议 is below the fold in the grouped list; search for it.
        composeRule.onAllNodes(hasSetTextAction()).let { it[it.fetchSemanticsNodes().lastIndex] }.performTextInput("网络协议")
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("网络协议")
            .let { it[it.fetchSemanticsNodes().lastIndex] }.performClick()
        composeRule.waitForIdle()
        // Back on page 2, default value tcp; confirm with 添加.
        composeRule.onNodeWithText("tcp").assertIsDisplayed()
        composeRule.onNodeWithText("添加").performClick()
        composeRule.waitForIdle()
        // Page 4: value on top, type as small text below.
        composeRule.onNodeWithText("TCP").assertIsDisplayed()
        composeRule.onNodeWithText("网络协议").assertIsDisplayed()
    }

    @Test
    fun nestedLogicalShowsValueOverTypeIndented() {
        val nested = parseConfig(
            """{"outbounds":[{"type":"selector","tag":"WIFI代理","outbounds":["direct"]}],
               "route":{"rules":[]},
               "dns":{"servers":[{"type":"udp","tag":"TX","server":"1.12.12.12"}],
               "rules":[{"type":"logical","mode":"and","rules":[
                 {"network_type":"wifi"},
                 {"type":"logical","mode":"or","rules":[
                   {"domain_keyword":["xiaohongshu","xhs"]},
                   {"rule_set":["alibaba","cn-domain"]}]}],
                 "action":"route","server":"TX"}]}}""",
        )
        composeRule.setContent {
            MiuixTheme(colors = lightColorScheme()) {
                DnsRuleForm(nested, 0, onClose = {}, onSave = {})
            }
        }
        composeRule.onNodeWithText("wifi").assertIsDisplayed()
        composeRule.onNodeWithText("网络类型").assertIsDisplayed()
        composeRule.onNodeWithText("任一条件命中").assertIsDisplayed()
        composeRule.onNodeWithText("xiaohongshu, xhs").assertIsDisplayed()
        composeRule.onNodeWithText("域名关键词").assertIsDisplayed()
        composeRule.onNodeWithText("alibaba, cn-domain").assertIsDisplayed()
        composeRule.onNodeWithText("规则集").assertIsDisplayed()
    }

    @Test
    fun clashModeRulesInjectedAfterSystemRules() {
        val root = JSONObject(
            """{"outbounds":[{"type":"selector","tag":"proxy","outbounds":["direct"]}],
               "route":{"rules":[
                 {"inbound":["tun-in"],"action":"sniff"},
                 {"protocol":"dns","action":"hijack-dns"},
                 {"domain_suffix":["example.com"],"action":"route","outbound":"proxy"}]}}""",
        )
        assertTrue(ensureClashModeRules(root, "proxy"))
        val rules = root.getJSONObject("route").getJSONArray("rules")
        assertEquals(5, rules.length())
        assertEquals("Global", rules.getJSONObject(2).getString("clash_mode"))
        assertEquals("proxy", rules.getJSONObject(2).getString("outbound"))
        assertEquals("Direct", rules.getJSONObject(3).getString("clash_mode"))
        assertEquals("direct", rules.getJSONObject(3).getString("outbound"))
        // direct outbound was added; second call is a no-op.
        assertTrue(root.getJSONArray("outbounds").toObjects()
            .any { it.optString("tag") == "direct" })
        assertTrue(ensureClashModeRules(root, "proxy"))
        assertEquals(5, root.getJSONObject("route").getJSONArray("rules").length())
        // No group to route Global to: report failure, inject nothing.
        val bare = JSONObject("""{"outbounds":[],"route":{"rules":[]}}""")
        assertFalse(ensureClashModeRules(bare, null))
        assertEquals(0, bare.getJSONObject("route").getJSONArray("rules").length())
    }
}
