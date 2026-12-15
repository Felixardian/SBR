package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.15 inbound form: the type registry covers the kernel inbound
 * types (including cloudflared since sing-box 1.14), new tun/mixed
 * entries get sane defaults (tun has no listen port), editing merges
 * into a deep copy so unknown fields and untouched users survive, an
 * unknown type is preserved verbatim, a type switch drops the old
 * type's fields, and tag/port validation plus inbound rename reference
 * sync behave.
 */
@RunWith(AndroidJUnit4::class)
class Compose15InboundTest {

    @Test
    fun registryCoversKernelInboundTypes() {
        assertEquals(
            listOf(
                "direct", "mixed", "socks", "http", "shadowsocks", "vmess",
                "trojan", "naive", "hysteria", "shadowtls", "vless", "tuic",
                "hysteria2", "anytls", "tun", "redirect", "tproxy", "cloudflared",
            ),
            inboundTypes,
        )
        assertNull(defaultInboundPort("tun"))
        assertNull(defaultInboundPort("cloudflared"))
        assertEquals(2080, defaultInboundPort("mixed"))
    }

    @Test
    fun newTunGetsDefaultsAndNoListenPort() {
        val tun = buildInbound(null, "tun", emptyMap(), emptyMap())
        assertEquals("tun", tun.optString("type"))
        assertEquals("tun-in", tun.optString("tag"))
        assertFalse(tun.has("listen"))
        assertFalse(tun.has("listen_port"))
        assertEquals("172.19.0.1/30", tun.optJSONArray("address")?.optString(0))
        assertEquals(9000, tun.optInt("mtu"))
        assertTrue(tun.optBoolean("auto_route"))
        assertTrue(tun.optBoolean("strict_route"))
        assertEquals("mixed", tun.optString("stack"))

        val custom = buildInbound(
            null, "tun",
            mapOf(
                "tag" to "vpn", "address" to "172.19.0.1/30, fdfe:dcba:9876::1/126",
                "mtu" to "1400", "stack" to "gvisor",
                "include_package" to "com.example.app",
            ),
            mapOf("auto_route" to true, "strict_route" to false,
                "endpoint_independent_nat" to true),
        )
        assertEquals("vpn", custom.optString("tag"))
        assertEquals(2, custom.optJSONArray("address")?.length())
        assertEquals(1400, custom.optInt("mtu"))
        assertEquals("gvisor", custom.optString("stack"))
        assertEquals("com.example.app", custom.optJSONArray("include_package")?.optString(0))
        assertTrue(custom.optBoolean("endpoint_independent_nat"))
        assertFalse(custom.has("listen_port"))
    }

    @Test
    fun newMixedDefaultsUsersAndSystemProxy() {
        val mixed = buildInbound(
            null, "mixed",
            mapOf("users" to "alice:s3cret\nbob:p:a:ss"),
            mapOf("set_system_proxy" to true),
        )
        assertEquals("mixed-in", mixed.optString("tag"))
        assertEquals("127.0.0.1", mixed.optString("listen"))
        assertEquals(2080, mixed.optInt("listen_port"))
        assertTrue(mixed.optBoolean("set_system_proxy"))
        val users = mixed.optJSONArray("users")!!
        assertEquals(2, users.length())
        assertEquals("alice", users.getJSONObject(0).optString("username"))
        assertEquals("s3cret", users.getJSONObject(0).optString("password"))
        // Only the first colon splits, so passwords may contain colons.
        assertEquals("p:a:ss", users.getJSONObject(1).optString("password"))

        // Explicit values win over defaults; blank users write nothing.
        val explicit = buildInbound(
            null, "socks",
            mapOf("tag" to "socks-in", "listen" to "::", "listen_port" to "1081",
                "users" to ""),
            emptyMap(),
        )
        assertEquals("::", explicit.optString("listen"))
        assertEquals(1081, explicit.optInt("listen_port"))
        assertFalse(explicit.has("users"))
    }

    @Test
    fun protocolUsersAndTlsShapes() {
        val vmess = buildInbound(
            null, "vmess",
            mapOf(
                "tag" to "vmess-in", "listen_port" to "443",
                "users" to "u1:11111111-2222-3333-4444-555555555555:0",
                "tls.certificate_path" to "/data/cert.pem",
                "tls.key_path" to "/data/key.pem",
                "transport.type" to "ws", "transport.path" to "/ws",
            ),
            mapOf("tls.enabled" to true),
        )
        val vmessUser = vmess.optJSONArray("users")!!.getJSONObject(0)
        assertEquals("u1", vmessUser.optString("name"))
        assertEquals("11111111-2222-3333-4444-555555555555", vmessUser.optString("uuid"))
        assertEquals(0, vmessUser.optInt("alterId"))
        assertTrue(vmess.optJSONObject("tls")!!.optBoolean("enabled"))
        assertEquals("/data/cert.pem",
            vmess.optJSONObject("tls")!!.optString("certificate_path"))
        assertEquals("ws", vmess.optJSONObject("transport")!!.optString("type"))
        assertEquals("/ws", vmess.optJSONObject("transport")!!.optString("path"))

        val tuic = buildInbound(
            null, "tuic",
            mapOf("users" to "u1:11111111-2222-3333-4444-555555555555:pw:with:colons",
                "congestion_control" to "bbr"),
            mapOf("tls.enabled" to true, "zero_rtt_handshake" to true),
        )
        val tuicUser = tuic.optJSONArray("users")!!.getJSONObject(0)
        assertEquals("11111111-2222-3333-4444-555555555555", tuicUser.optString("uuid"))
        assertEquals("pw:with:colons", tuicUser.optString("password"))
        assertEquals("bbr", tuic.optString("congestion_control"))

        val shadowsocks = buildInbound(
            null, "shadowsocks",
            mapOf("method" to "2022-blake3-aes-128-gcm", "password" to "key"),
            emptyMap(),
        )
        assertEquals(8388, shadowsocks.optInt("listen_port"))
        assertEquals("2022-blake3-aes-128-gcm", shadowsocks.optString("method"))
    }

    @Test
    fun editingPreservesUnknownFieldsAndUntouchedUsers() {
        val existing = JSONObject(
            """
            {
              "type": "mixed", "tag": "mixed-in",
              "listen": "127.0.0.1", "listen_port": 2080,
              "domain_strategy": "prefer_ipv4", "sniff": true,
              "users": [{"username": "alice", "password": "pw", "custom": 7}],
              "future_field": {"nested": [1, 2]}
            }
            """.trimIndent(),
        )
        val edited = buildInbound(
            existing, "mixed",
            mapOf(
                "tag" to "mixed-in", "listen" to "127.0.0.1",
                "listen_port" to "2081",
                "users" to inboundUsersText(existing, "mixed"),
            ),
            mapOf("set_system_proxy" to false),
        )
        assertEquals(2081, edited.optInt("listen_port"))
        assertEquals("prefer_ipv4", edited.optString("domain_strategy"))
        assertTrue(edited.optBoolean("sniff"))
        assertEquals(2, edited.optJSONObject("future_field")
            ?.optJSONArray("nested")?.length())
        // Untouched users text keeps per-user fields the form cannot show.
        assertEquals(7, edited.optJSONArray("users")!!.getJSONObject(0).optInt("custom"))
        // The original object is not mutated.
        assertEquals(2080, existing.optInt("listen_port"))

        // Edited users text rebuilds the array.
        val rebuilt = buildInbound(
            existing, "mixed",
            mapOf("tag" to "mixed-in", "users" to "carol:newpw"),
            emptyMap(),
        )
        assertEquals(1, rebuilt.optJSONArray("users")!!.length())
        assertEquals("carol",
            rebuilt.optJSONArray("users")!!.getJSONObject(0).optString("username"))
    }

    @Test
    fun unknownTypeIsPreservedVerbatim() {
        val existing = JSONObject(
            """
            {
              "type": "future-inbound", "tag": "old",
              "listen_port": 9999, "secret_option": "keep-me",
              "nested": {"a": [true, null]}
            }
            """.trimIndent(),
        )
        val edited = buildInbound(
            existing, "future-inbound",
            mapOf("tag" to "renamed", "detour" to "direct"),
            emptyMap(),
        )
        assertEquals("future-inbound", edited.optString("type"))
        assertEquals("renamed", edited.optString("tag"))
        assertEquals("direct", edited.optString("detour"))
        assertEquals(9999, edited.optInt("listen_port"))
        assertEquals("keep-me", edited.optString("secret_option"))
        assertEquals(2, edited.optJSONObject("nested")?.optJSONArray("a")?.length())
    }

    @Test
    fun typeSwitchDropsOldTypeFields() {
        val existing = JSONObject(
            """
            {
              "type": "mixed", "tag": "in", "listen": "127.0.0.1",
              "listen_port": 2080, "set_system_proxy": true,
              "users": [{"username": "a", "password": "b"}],
              "domain_strategy": "prefer_ipv4"
            }
            """.trimIndent(),
        )
        val tun = buildInbound(
            existing, "tun",
            mapOf("tag" to "in", "address" to "172.19.0.1/30"),
            mapOf("auto_route" to true),
        )
        assertEquals("tun", tun.optString("type"))
        assertFalse(tun.has("listen"))
        assertFalse(tun.has("listen_port"))
        assertFalse(tun.has("set_system_proxy"))
        assertFalse(tun.has("users"))
        // Fields the form does not know survive even a switch.
        assertEquals("prefer_ipv4", tun.optString("domain_strategy"))
    }

    @Test
    fun tagAndPortValidation() {
        assertEquals("请填写入站名称", inboundTagError(listOf("a"), null, "  "))
        assertEquals("已存在同名入站「a」", inboundTagError(listOf("a", "b"), null, "a"))
        // Editing itself is not a duplicate; colliding with another is.
        assertNull(inboundTagError(listOf("a", "b"), 0, "a"))
        assertEquals("已存在同名入站「b」", inboundTagError(listOf("a", "b"), 0, "b"))
        assertNull(inboundTagError(listOf("a", "b"), 0, "c"))

        assertTrue(isValidListenPort("2080"))
        assertTrue(isValidListenPort(" 443 "))
        assertFalse(isValidListenPort(""))
        assertFalse(isValidListenPort("0"))
        assertFalse(isValidListenPort("65536"))
        assertFalse(isValidListenPort("http"))
    }

    @Test
    fun renameSyncsRuleInboundReferences() {
        val root = JSONObject(
            """
            {
              "inbounds": [{"type": "tun", "tag": "new-name"}],
              "route": {"rules": [
                {"inbound": "tun-in", "outbound": "direct"},
                {"inbound": ["mixed-in", "tun-in"], "outbound": "direct"},
                {"type": "logical", "mode": "and", "rules": [
                  {"inbound": "tun-in"}], "outbound": "direct"}
              ]},
              "dns": {"rules": [{"inbound": "tun-in", "server": "local"}]}
            }
            """.trimIndent(),
        )
        assertTrue(renameInboundReferences(root, "tun-in", "new-name"))
        val rules = root.optJSONObject("route")!!.optJSONArray("rules")!!
        assertEquals("new-name", rules.getJSONObject(0).optString("inbound"))
        assertEquals("new-name",
            rules.getJSONObject(1).optJSONArray("inbound")?.optString(1))
        assertEquals("new-name", rules.getJSONObject(2).optJSONArray("rules")!!
            .getJSONObject(0).optString("inbound"))
        assertEquals("new-name", root.optJSONObject("dns")!!
            .optJSONArray("rules")!!.getJSONObject(0).optString("inbound"))

        // Another inbound still carrying the old tag: ambiguous, no rewrite.
        val ambiguous = JSONObject(
            """
            {
              "inbounds": [{"type": "tun", "tag": "tun-in"}],
              "route": {"rules": [{"inbound": "tun-in", "outbound": "direct"}]}
            }
            """.trimIndent(),
        )
        assertFalse(renameInboundReferences(ambiguous, "tun-in", "new-name"))
        assertEquals("tun-in", ambiguous.optJSONObject("route")!!
            .optJSONArray("rules")!!.getJSONObject(0).optString("inbound"))
    }
}
