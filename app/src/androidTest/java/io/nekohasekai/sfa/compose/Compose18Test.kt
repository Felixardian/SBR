package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.nekohasekai.sfa.backend.log.LogBuffer
import io.nekohasekai.sfa.backend.log.LogEntryData
import io.nekohasekai.sfa.backend.log.LogLevel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.18: log level follows config log.level (no forced trace),
 * Tailscale enable switch writes/removes the endpoint with the
 * original values stashed for restore.
 */
@RunWith(AndroidJUnit4::class)
class Compose18Test {

    @Test
    fun logLevelAllowsOnlyConfiguredAndAbove() {
        assertTrue(LogLevel.INFO.allows(LogLevel.INFO))
        assertTrue(LogLevel.INFO.allows(LogLevel.ERROR))
        assertFalse(LogLevel.INFO.allows(LogLevel.DEBUG))
        assertFalse(LogLevel.INFO.allows(LogLevel.TRACE))
        assertTrue(LogLevel.TRACE.allows(LogLevel.TRACE))
        assertFalse(LogLevel.PANIC.allows(LogLevel.INFO))
    }

    @Test
    fun logBufferRetainsConfiguredLevelOnly() {
        val buffer = LogBuffer()
        buffer.append(listOf(
            LogEntryData(LogLevel.INFO, "info"),
            LogEntryData(LogLevel.TRACE, "trace"),
            LogEntryData(LogLevel.ERROR, "error"),
        ))
        buffer.retainMaxPriority(LogLevel.INFO.priority)
        assertEquals(listOf("info", "error"), buffer.snapshot().map { it.entry.message })
    }

    private fun rootWithTailscale(): JSONObject = JSONObject().put(
        "endpoints", JSONArray(listOf(
            JSONObject().put("type", "wireguard").put("tag", "wg"),
            JSONObject().put("type", "tailscale").put("tag", "ts")
                .put("hostname", "phone").put("ephemeral", true)
                .put("accept_routes", true)
                .put("exit_node_allow_lan_access", true)
                .put("detour", "proxy")
                .put("control_url", "https://headscale.example.com")
                .put("custom_field", "keep-me"),
        )),
    )

    @Test
    fun tailscaleDisableStashesAndEnableRestores() {
        val root = rootWithTailscale()
        assertEquals(1, tailscaleEndpointIndex(root))
        val stash = setTailscaleEnabled(root, false, null)
        assertEquals(-1, tailscaleEndpointIndex(root))
        // Other endpoints untouched.
        assertEquals(1, root.optJSONArray("endpoints")!!.length())
        assertEquals("wg", root.optJSONArray("endpoints")!!.optJSONObject(0).optString("tag"))
        // Stash keeps every original value, unknown fields included.
        assertEquals("phone", stash!!.optString("hostname"))
        assertEquals("keep-me", stash.optString("custom_field"))
        assertTrue(stash.optBoolean("exit_node_allow_lan_access"))

        assertNull(setTailscaleEnabled(root, true, stash))
        val restored = root.optJSONArray("endpoints")!!
            .optJSONObject(tailscaleEndpointIndex(root))
        assertEquals("ts", restored.optString("tag"))
        assertEquals("phone", restored.optString("hostname"))
        assertEquals("proxy", restored.optString("detour"))
        assertEquals("keep-me", restored.optString("custom_field"))
    }

    @Test
    fun tailscaleEnableWithoutStashCreatesDefault() {
        val root = JSONObject()
        assertNull(setTailscaleEnabled(root, true, null))
        val endpoint = root.optJSONArray("endpoints")!!.optJSONObject(0)
        assertEquals("tailscale", endpoint.optString("type"))
        assertEquals("tailscale", endpoint.optString("tag"))
        // Enabling again is a no-op, no duplicate endpoint.
        assertNull(setTailscaleEnabled(root, true, null))
        assertEquals(1, tailscaleEndpointCount(root))
    }

    @Test
    fun tailscaleFieldBlankAndFalseRemoveKeys() {
        val root = rootWithTailscale()
        updateTailscaleField(root, "hostname", "new-name")
        updateTailscaleField(root, "detour", "")
        updateTailscaleField(root, "ephemeral", false)
        updateTailscaleField(root, "accept_routes", true)
        val endpoint = root.optJSONArray("endpoints")!!
            .optJSONObject(tailscaleEndpointIndex(root))
        assertEquals("new-name", endpoint.optString("hostname"))
        assertFalse(endpoint.has("detour"))
        assertFalse(endpoint.has("ephemeral"))
        assertTrue(endpoint.optBoolean("accept_routes"))
        assertEquals("keep-me", endpoint.optString("custom_field"))
    }
}
