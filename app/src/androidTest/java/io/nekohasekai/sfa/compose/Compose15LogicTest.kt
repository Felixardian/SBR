package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.15 module import: Surge/Loon AND/OR/NOT logical rules convert
 * to sing-box logical rules (NOT = logical-and with invert:true around
 * its single sub-condition), nested combinations keep their structure,
 * sub-conditions carry no action/outbound, policy names with spaces /
 * Chinese and user policy mapping still apply, and a malformed logical
 * line is reported in unsupported instead of failing the whole module.
 */
@RunWith(AndroidJUnit4::class)
class Compose15LogicTest {

    private fun convert(
        ruleLines: String,
        knownOutbounds: Set<String> = emptySet(),
        policyMap: Map<String, String> = emptyMap(),
    ): ModuleConversion = convertModuleText(
        "#!name=逻辑规则测试\n\n[Rule]\n$ruleLines",
        fallbackName = "逻辑规则测试",
        sourceUrl = "https://example.com/logic.sgmodule",
        knownOutbounds = knownOutbounds,
        policyMap = policyMap,
    )

    private fun ModuleConversion.rules(): JSONArray =
        sbrmd.optJSONObject("route")!!.optJSONArray("rules")!!

    private fun JSONObject.children(): JSONArray = optJSONArray("rules")!!

    /** No descendant of a logical rule may carry its own target. */
    private fun assertChildrenHaveNoTarget(rule: JSONObject) {
        val children = rule.optJSONArray("rules") ?: return
        for (index in 0 until children.length()) {
            val child = children.getJSONObject(index)
            assertFalse("子条件不应带 action: $child", child.has("action"))
            assertFalse("子条件不应带 outbound: $child", child.has("outbound"))
            assertChildrenHaveNoTarget(child)
        }
    }

    @Test
    fun andRuleConverts() {
        val result = convert(
            """
            AND,((DOMAIN-SUFFIX,example.com),(NETWORK,UDP)),DIRECT
            and , ( ( domain-suffix , lower.example.com ) , ( network , tcp ) ) , direct
            """.trimIndent(),
        )
        assertTrue(result.unsupported.toString(), result.unsupported.isEmpty())
        assertEquals(2, result.counts["rules"])
        val rule = result.rules().getJSONObject(0)
        assertEquals("logical", rule.optString("type"))
        assertEquals("and", rule.optString("mode"))
        assertFalse(rule.optBoolean("invert"))
        assertEquals("route", rule.optString("action"))
        assertEquals("direct", rule.optString("outbound"))
        val children = rule.children()
        assertEquals(2, children.length())
        assertEquals(
            "example.com",
            children.getJSONObject(0).optJSONArray("domain_suffix")?.optString(0),
        )
        // NETWORK value is lower-cased for the kernel.
        assertEquals("udp", children.getJSONObject(1).optJSONArray("network")?.optString(0))
        assertChildrenHaveNoTarget(rule)

        val lower = result.rules().getJSONObject(1)
        assertEquals("and", lower.optString("mode"))
        assertEquals("direct", lower.optString("outbound"))
        assertEquals(
            "lower.example.com",
            lower.children().getJSONObject(0).optJSONArray("domain_suffix")?.optString(0),
        )
        assertEquals("tcp", lower.children().getJSONObject(1).optJSONArray("network")?.optString(0))
    }

    @Test
    fun orRuleConvertsWithSpacedChinesePolicy() {
        val result = convert(
            "OR,((DOMAIN, a.example.com),(DOMAIN-KEYWORD,b)),香港 节点",
            knownOutbounds = setOf("香港 节点"),
        )
        assertTrue(result.unsupported.toString(), result.unsupported.isEmpty())
        val rule = result.rules().getJSONObject(0)
        assertEquals("logical", rule.optString("type"))
        assertEquals("or", rule.optString("mode"))
        assertEquals("route", rule.optString("action"))
        // Policy with a space and Chinese survives whole, and counts as
        // mapped because it exists in the config.
        assertEquals("香港 节点", rule.optString("outbound"))
        assertTrue(result.unmappedPolicies.isEmpty())
        val children = rule.children()
        assertEquals(2, children.length())
        assertEquals("a.example.com", children.getJSONObject(0).optJSONArray("domain")?.optString(0))
        assertEquals("b", children.getJSONObject(1).optJSONArray("domain_keyword")?.optString(0))
        assertChildrenHaveNoTarget(rule)
    }

    @Test
    fun notRuleWrapsSingleConditionWithInvert() {
        val result = convert("NOT,((DOMAIN-SUFFIX,ads.com)),REJECT")
        assertTrue(result.unsupported.toString(), result.unsupported.isEmpty())
        val rule = result.rules().getJSONObject(0)
        assertEquals("logical", rule.optString("type"))
        assertEquals("and", rule.optString("mode"))
        assertTrue(rule.optBoolean("invert"))
        assertEquals("reject", rule.optString("action"))
        assertFalse(rule.has("outbound"))
        val children = rule.children()
        assertEquals(1, children.length())
        assertEquals(
            "ads.com",
            children.getJSONObject(0).optJSONArray("domain_suffix")?.optString(0),
        )
        assertChildrenHaveNoTarget(rule)
    }

    @Test
    fun nestedLogicAliasesBareIpsAndOptions() {
        val result = convert(
            "AND,((IP-CIDR,1.2.3.4),(OR,((SRC-IP,192.168.1.2),(DEST-PORT,8443)))," +
                "(NOT,((DOMAIN-SUFFIX,ads.example.com)))),节点 选择,no-resolve",
            knownOutbounds = setOf("节点 选择"),
        )
        assertTrue(result.unsupported.toString(), result.unsupported.isEmpty())
        val rule = result.rules().getJSONObject(0)
        assertEquals("and", rule.optString("mode"))
        // Trailing no-resolve is dropped, not glued onto the policy.
        assertEquals("节点 选择", rule.optString("outbound"))
        val children = rule.children()
        assertEquals(3, children.length())
        // Bare IPv4 gains a /32 host prefix.
        assertEquals("1.2.3.4/32", children.getJSONObject(0).optJSONArray("ip_cidr")?.optString(0))

        val or = children.getJSONObject(1)
        assertEquals("logical", or.optString("type"))
        assertEquals("or", or.optString("mode"))
        // SRC-IP alias + bare IP, DEST-PORT alias.
        assertEquals(
            "192.168.1.2/32",
            or.children().getJSONObject(0).optJSONArray("source_ip_cidr")?.optString(0),
        )
        assertEquals(8443, or.children().getJSONObject(1).optJSONArray("port")?.optInt(0))

        val not = children.getJSONObject(2)
        assertEquals("logical", not.optString("type"))
        assertTrue(not.optBoolean("invert"))
        assertEquals(
            "ads.example.com",
            not.children().getJSONObject(0).optJSONArray("domain_suffix")?.optString(0),
        )
        assertChildrenHaveNoTarget(rule)
    }

    @Test
    fun bareIpv6AndSubConditionOption() {
        val result = convert(
            """
            OR,((IP-CIDR6,2001:db8::1),(SRC-IP-CIDR,10.0.0.1)),DIRECT
            AND,((IP-CIDR,10.0.0.0/8,no-resolve),(DOMAIN,x.example.com)),DIRECT,no-resolve
            """.trimIndent(),
        )
        assertTrue(result.unsupported.toString(), result.unsupported.isEmpty())
        val orChildren = result.rules().getJSONObject(0).children()
        // Bare IPv6 gains a /128 host prefix.
        assertEquals("2001:db8::1/128", orChildren.getJSONObject(0).optJSONArray("ip_cidr")?.optString(0))
        assertEquals(
            "10.0.0.1/32",
            orChildren.getJSONObject(1).optJSONArray("source_ip_cidr")?.optString(0),
        )
        val andChildren = result.rules().getJSONObject(1).children()
        // no-resolve inside a sub-condition is dropped too.
        assertEquals("10.0.0.0/8", andChildren.getJSONObject(0).optJSONArray("ip_cidr")?.optString(0))
        assertEquals("direct", result.rules().getJSONObject(1).optString("outbound"))
    }

    @Test
    fun commasInsideParenthesesStayInValue() {
        val result = convert(
            """AND,((DOMAIN-REGEX,^a{1,3}\.example\.com$),(DOMAIN,x.example.com)),Proxy""",
        )
        assertTrue(result.unsupported.toString(), result.unsupported.isEmpty())
        val rule = result.rules().getJSONObject(0)
        assertEquals("Proxy", rule.optString("outbound"))
        assertEquals(listOf("Proxy"), result.unmappedPolicies)
        assertEquals(
            """^a{1,3}\.example\.com$""",
            rule.children().getJSONObject(0).optJSONArray("domain_regex")?.optString(0),
        )
        assertChildrenHaveNoTarget(rule)
    }

    @Test
    fun policyMappingAppliesToLogicalRules() {
        val result = convert(
            """
            AND,((DOMAIN-SUFFIX,a.example.com),(NETWORK,UDP)),Proxy
            OR,((DOMAIN,b.example.com),(DOMAIN-KEYWORD,c)),Other
            NOT,((DOMAIN-SUFFIX,ads.example.com)),Keep
            """.trimIndent(),
            knownOutbounds = setOf("节点选择"),
            policyMap = mapOf(
                "Proxy" to "REJECT",
                "Other" to "DIRECT",
                "Keep" to "节点选择",
            ),
        )
        assertTrue(result.unsupported.toString(), result.unsupported.isEmpty())
        val rules = result.rules()
        assertEquals("reject", rules.getJSONObject(0).optString("action"))
        assertFalse(rules.getJSONObject(0).has("outbound"))
        assertEquals("direct", rules.getJSONObject(1).optString("outbound"))
        assertEquals("节点选择", rules.getJSONObject(2).optString("outbound"))
        assertTrue(rules.getJSONObject(2).optBoolean("invert"))
        assertTrue(result.unmappedPolicies.isEmpty())
    }

    @Test
    fun malformedLogicalLinesAreUnsupportedNotFatal() {
        val result = convert(
            """
            DOMAIN-SUFFIX,good.example.com,DIRECT
            AND,((DOMAIN-SUFFIX,example.com),(FINAL)),DIRECT
            OR,((MATCH,DIRECT),(DOMAIN,a.example.com)),Proxy
            AND,((DOMAIN-SUFFIX,example.com),(GEOIP,CN)),DIRECT
            AND,((DOMAIN-SUFFIX,example.com)),
            AND,((DOMAIN-SUFFIX,example.com),(NETWORK,UDP),DIRECT
            NOT,((DOMAIN,a.example.com),(DOMAIN,b.example.com)),REJECT
            AND,(),DIRECT
            AND,((UNKNOWN-TYPE,x)),DIRECT
            AND,((DEST-PORT,not-a-port)),DIRECT
            AND,((DOMAIN-SUFFIX,example.com,DIRECT)),Proxy
            """.trimIndent(),
        )
        // The one good rule still converts; every bad line is reported
        // individually with a Chinese reason.
        assertEquals(1, result.counts["rules"])
        assertEquals(
            "good.example.com",
            result.rules().getJSONObject(0).optJSONArray("domain_suffix")?.optString(0),
        )
        assertEquals(10, result.unsupported.size)
        assertTrue(result.unsupported.all { it.startsWith("[Rule]") })
        assertTrue(result.unsupported.any { it.contains("FINAL") && it.contains("不能作为逻辑子条件") })
        assertTrue(result.unsupported.any { it.contains("MATCH") && it.contains("不能作为逻辑子条件") })
        assertTrue(result.unsupported.any { it.contains("GEOIP") && it.contains("不支持") })
        assertTrue(result.unsupported.any { it.contains("缺少策略") })
        assertTrue(result.unsupported.any { it.contains("括号不匹配") })
        assertTrue(result.unsupported.any { it.contains("NOT 只支持单个子条件") })
        assertTrue(result.unsupported.any { it.contains("缺少子条件") })
        assertTrue(result.unsupported.any { it.contains("未知规则类型 UNKNOWN-TYPE") })
        assertTrue(result.unsupported.any { it.contains("端口值") && it.contains("无效") })
        assertTrue(result.unsupported.any { it.contains("不能带策略") })
    }
}
