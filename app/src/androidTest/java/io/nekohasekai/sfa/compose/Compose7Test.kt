package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.nekohasekai.sfa.database.ProfileContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.7 regressions: save revision plumbing (config carries the
 * revision of its source content), JSON format not escaping '/',
 * multi-rule paste parsing, DNS rules parsed for visual editing.
 */
@RunWith(AndroidJUnit4::class)
class Compose7Test {
    @Test
    fun configCarriesSourceRevisionAndDnsRules() {
        val content = """{"dns":{"servers":[{"type":"https","tag":"a"}],
            "rules":[{"domain_suffix":["x.com"],"action":"route","server":"a"}]},
            "route":{"rules":[]}}"""
        val config = parseConfig(content)
        assertEquals(ProfileContent.revision(content), config.revision)
        assertEquals(1, config.dnsRules.size)
        assertEquals("a", config.dnsRules[0].optString("server"))
    }

    @Test
    fun prettyJsonDoesNotEscapeSlash() {
        val formatted = prettyJson("""{"url":"https://example.com/a/b","range":"198.18.0.0/15"}""")
        assertTrue(formatted.contains("https://example.com/a/b"))
        assertTrue(formatted.contains("198.18.0.0/15"))
        assertFalse(formatted.contains("\\/"))
    }

    @Test
    fun parseRuleLinesAllForms() {
        val (rules, errors) = parseRuleLines(
            """
            # comment
            DOMAIN-SUFFIX,example.com,代理
            IP-CIDR,1.2.3.0/24,DIRECT
            DST-PORT,443,REJECT
            domain_keyword=video,代理
            {"domain":["a.com"],"action":"route","outbound":"代理"}
            MATCH,代理
            GEOIP,CN,DIRECT
            nonsense
            """.trimIndent(),
        )
        assertEquals(6, rules.size)
        assertEquals(2, errors.size)
        assertEquals("example.com", rules[0].optJSONArray("domain_suffix")?.optString(0))
        assertEquals("direct", rules[1].optString("outbound"))
        assertEquals("reject", rules[2].optString("action"))
        assertEquals(443, rules[2].optJSONArray("port")?.optInt(0))
        assertEquals("代理", rules[5].optString("outbound"))
    }
}
