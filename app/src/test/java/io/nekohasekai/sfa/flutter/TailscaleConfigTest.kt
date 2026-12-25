package io.nekohasekai.sfa.flutter

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TailscaleConfigTest {
    @Test
    fun disableAndReenablePreservesUnknownFieldsAndOtherEndpoints() {
        val root = JSONObject(
            """{"endpoints":[{"type":"wireguard","tag":"wg"},{"type":"tailscale","tag":"ts","hostname":"phone","custom":"keep"}]}""",
        )
        val stash = setTailscaleEnabled(root, false, null)
        assertEquals(1, root.getJSONArray("endpoints").length())
        assertEquals("wg", root.getJSONArray("endpoints").getJSONObject(0).getString("tag"))
        assertEquals("keep", stash!!.getString("custom"))

        assertNull(setTailscaleEnabled(root, true, stash))
        val restored = root.getJSONArray("endpoints").getJSONObject(1)
        assertEquals("tailscale", restored.getString("type"))
        assertEquals("phone", restored.getString("hostname"))
        assertEquals("keep", restored.getString("custom"))
        assertEquals(1, tailscaleEndpointCount(root))
    }

    @Test
    fun fieldUpdatesRemoveBlankAndFalseButKeepOtherKeys() {
        val root = JSONObject(
            """{"endpoints":[{"type":"tailscale","tag":"ts","hostname":"phone","detour":"proxy","ephemeral":true,"custom":"keep"}]}""",
        )
        updateTailscaleField(root, "hostname", "new-phone")
        updateTailscaleField(root, "detour", " ")
        updateTailscaleField(root, "ephemeral", false)

        val endpoint = root.getJSONArray("endpoints").getJSONObject(0)
        assertEquals("new-phone", endpoint.getString("hostname"))
        assertFalse(endpoint.has("detour"))
        assertFalse(endpoint.has("ephemeral"))
        assertEquals("keep", endpoint.getString("custom"))
    }

    @Test
    fun enablingWithoutStashCreatesOnlyOneEndpoint() {
        val root = JSONObject()
        assertNull(setTailscaleEnabled(root, true, null))
        assertNull(setTailscaleEnabled(root, true, null))
        assertEquals(1, tailscaleEndpointCount(root))
        assertTrue(root.getJSONArray("endpoints").getJSONObject(0).has("tag"))
    }

    @Test
    fun enablingInjectsTailnetRulesOnceAndDisablingRemovesOnlyThose() {
        val root = JSONObject(
            """{"route":{"rules":[{"action":"route","outbound":"proxy","domain_suffix":["example.com"]}],"final":"proxy"}}""",
        )
        setTailscaleEnabled(root, true, null)
        setTailscaleEnabled(root, true, null)
        val rules = root.getJSONObject("route").getJSONArray("rules")
        assertEquals(3, rules.length())
        assertEquals("tailscale", rules.getJSONObject(0).getString("outbound"))
        assertEquals("100.64.0.0/10", rules.getJSONObject(0).getJSONArray("ip_cidr").getString(0))
        assertEquals("ts.net", rules.getJSONObject(1).getJSONArray("domain_suffix").getString(0))
        assertEquals("proxy", rules.getJSONObject(2).getString("outbound"))

        val stash = setTailscaleEnabled(root, false, null)
        assertEquals("tailscale", stash!!.getString("tag"))
        val kept = root.getJSONObject("route").getJSONArray("rules")
        assertEquals(1, kept.length())
        assertEquals("proxy", kept.getJSONObject(0).getString("outbound"))
        assertEquals("proxy", root.getJSONObject("route").getString("final"))
    }

    @Test
    fun disablingWithoutRouteObjectIsHarmless() {
        val root = JSONObject("""{"endpoints":[{"type":"tailscale","tag":"ts"}]}""")
        setTailscaleEnabled(root, false, null)
        assertFalse(root.has("route"))
        assertFalse(root.has("endpoints"))
    }
}
