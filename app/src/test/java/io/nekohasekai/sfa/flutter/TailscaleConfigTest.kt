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
}
