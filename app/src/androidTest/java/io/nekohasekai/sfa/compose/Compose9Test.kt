package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.9 regression: nested logical rules (route + DNS) round-trip
 * through the visual editor model without flattening or dropping the
 * inner combination. User example:
 * and[network_type wifi, or[domain_keyword..., rule_set...]] -> TX.
 */
@RunWith(AndroidJUnit4::class)
class Compose9Test {
    private val nested = """
        {
          "type": "logical",
          "mode": "and",
          "rules": [
            { "network_type": "wifi" },
            {
              "type": "logical",
              "mode": "or",
              "rules": [
                { "domain_keyword": ["xiaohongshu", "xhs", "yaohuo", "galaxyappstore"] },
                { "rule_set": ["alibaba", "category-games@cn", "cn-domain"] }
              ]
            }
          ],
          "server": "TX"
        }
    """.trimIndent()

    @Test
    fun nestedDnsRuleRoundTrips() {
        val original = JSONObject(nested)
        val data = parseRuleCond(original, dnsRuleConditionTypes)
        assertEquals("logical", data.key)
        assertEquals("and", data.mode)
        assertEquals(2, data.children.size)
        assertEquals("network_type", data.children[0].key)
        assertEquals("wifi", data.children[0].value)
        val inner = data.children[1]
        assertEquals("logical", inner.key)
        assertEquals("or", inner.mode)
        assertEquals(2, inner.children.size)
        assertEquals("domain_keyword", inner.children[0].key)
        assertTrue(inner.children[0].value.contains("xiaohongshu"))
        assertEquals("rule_set", inner.children[1].key)
        assertTrue(inner.children[1].value.contains("category-games@cn"))

        val built = buildRuleCond(data)
        assertEquals("TX", built.optString("server"))
        val rules = built.optJSONArray("rules")!!
        assertEquals(2, rules.length())
        // Scalar stays scalar, not ["wifi"].
        assertEquals("wifi", rules.getJSONObject(0).optString("network_type"))
        val builtInner = rules.getJSONObject(1)
        assertEquals("logical", builtInner.optString("type"))
        assertEquals("or", builtInner.optString("mode"))
        val innerRules = builtInner.optJSONArray("rules")!!
        assertEquals(2, innerRules.length())
        assertEquals(4, innerRules.getJSONObject(0).optJSONArray("domain_keyword")!!.length())
        assertEquals("galaxyappstore",
            innerRules.getJSONObject(0).optJSONArray("domain_keyword")!!.optString(3))
        assertEquals(3, innerRules.getJSONObject(1).optJSONArray("rule_set")!!.length())
    }

    @Test
    fun nestedRouteRuleRoundTrips() {
        val original = JSONObject(nested.replace("\"server\": \"TX\"",
            "\"action\": \"route\", \"outbound\": \"wifi代理\""))
        val built = buildRuleCond(parseRuleCond(original, ruleConditionTypes))
        assertEquals("wifi代理", built.optString("outbound"))
        val inner = built.optJSONArray("rules")!!.getJSONObject(1)
        assertEquals("or", inner.optString("mode"))
        assertEquals(2, inner.optJSONArray("rules")!!.length())
    }

    @Test
    fun parallelConditionsAndInvertSurvive() {
        val original = JSONObject(
            """{"network":["udp"],"rule_set":["cn-ip"],"invert":true,"action":"route","outbound":"国内UDP"}""",
        )
        val data = parseRuleCond(original, ruleConditionTypes)
        assertEquals("network", data.key)
        assertEquals(1, data.extraEntries.size)
        assertEquals("rule_set", data.extraEntries[0].key)
        assertTrue(data.invert)
        val built = buildRuleCond(data)
        assertEquals("udp", built.optJSONArray("network")!!.optString(0))
        assertEquals("cn-ip", built.optJSONArray("rule_set")!!.optString(0))
        assertTrue(built.optBoolean("invert"))
    }

    @Test
    fun conditionlessRuleStaysConditionless() {
        val original = JSONObject("""{"action":"sniff"}""")
        val data = parseRuleCond(original, ruleConditionTypes)
        assertEquals("none", data.key)
        val built = buildRuleCond(data)
        assertEquals("sniff", built.optString("action"))
        assertEquals(1, built.length())
    }
}
