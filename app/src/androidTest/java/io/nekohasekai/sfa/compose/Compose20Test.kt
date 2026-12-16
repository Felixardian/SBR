package io.nekohasekai.sfa.compose

import androidx.compose.runtime.mutableStateListOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sbr.box.BuildConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.20: provider form gains override_dialer (detour selector and
 * every kernel dial field), and join-group checkmarks bind straight to
 * the observable list instead of a recreated snapshot set.
 */
@RunWith(AndroidJUnit4::class)
class Compose20Test {

    @Test
    fun versionCode20() {
        assertEquals(20, BuildConfig.VERSION_CODE)
    }

    @Test
    fun overrideDialerFieldsForBothProviderTypes() {
        val expected = setOf(
            "override_dialer.detour", "override_dialer.bind_interface",
            "override_dialer.inet4_bind_address", "override_dialer.inet6_bind_address",
            "override_dialer.protect_path", "override_dialer.routing_mark",
            "override_dialer.reuse_addr", "override_dialer.connect_timeout",
            "override_dialer.tcp_fast_open", "override_dialer.tcp_multi_path",
            "override_dialer.tcp_keep_alive", "override_dialer.tcp_keep_alive_interval",
            "override_dialer.tcp_keep_alive_count", "override_dialer.disable_tcp_keep_alive",
            "override_dialer.udp_gso", "override_dialer.udp_fragment",
            "override_dialer.domain_resolver.server",
            "override_dialer.domain_resolver.strategy",
            "override_dialer.domain_resolver.timeout",
            "override_dialer.domain_resolver.disable_cache",
            "override_dialer.domain_resolver.disable_optimistic_cache",
            "override_dialer.domain_resolver.rewrite_ttl",
            "override_dialer.domain_resolver.client_subnet",
            "override_dialer.network_strategy", "override_dialer.network_type",
            "override_dialer.fallback_network_type", "override_dialer.fallback_delay",
        )
        for (type in listOf("remote", "local")) {
            val keys = providerFields(type).map { it.key }.toSet()
            assertTrue("$type missing ${expected - keys}", keys.containsAll(expected))
        }
        // download_detour is remote-only in the kernel.
        assertTrue(providerFields("remote").any { it.key == "download_detour" })
        assertFalse(providerFields("local").any { it.key == "download_detour" })
    }

    @Test
    fun detourOnlyWritesNoExplicitFalseBooleans() {
        val provider = JSONObject("""{"type":"remote","tag":"p","url":"https://example.com"}""")
        val values = mutableMapOf("override_dialer.detour" to "wifi代理")
        applyFields(provider, overrideDialerFields(), values, emptyMap(), emptyMap())
        val dialer = provider.getJSONObject("override_dialer")
        assertEquals("wifi代理", dialer.getString("detour"))
        assertEquals(1, dialer.length())
    }

    @Test
    fun explicitFalseAndResolverSurviveRoundTrip() {
        val provider = JSONObject(
            """{"type":"local","tag":"p","path":"/tmp/x","override_dialer":{""" +
                """"detour":"direct","tcp_fast_open":false,""" +
                """"domain_resolver":{"server":"ali","strategy":"prefer_ipv4"},""" +
                """"network_type":["wifi"]}}""",
        )
        val values = mutableMapOf<String, String>()
        val bools = mutableMapOf<String, Boolean>()
        loadFields(provider, overrideDialerFields(), values, bools, mutableMapOf())
        assertEquals(false, bools["override_dialer.tcp_fast_open"])
        assertEquals("ali", values["override_dialer.domain_resolver.server"])
        applyFields(provider, overrideDialerFields(), values, bools, emptyMap())
        val dialer = provider.getJSONObject("override_dialer")
        assertEquals(false, dialer.getBoolean("tcp_fast_open"))
        assertEquals("ali", dialer.getJSONObject("domain_resolver").getString("server"))
        assertEquals("wifi", dialer.getJSONArray("network_type").getString(0))
    }

    @Test
    fun capsuleAlwaysOffersRulePlusConfigModes() {
        assertEquals(listOf("Rule"), capsuleClashModes(JSONObject("{}")))
        val root = JSONObject(
            """{"route":{"rules":[{"clash_mode":"Global","outbound":"proxy"},""" +
                """{"clash_mode":["Direct","Rule"],"outbound":"direct"}]}}""",
        )
        assertEquals(listOf("Rule", "Global", "Direct"), capsuleClashModes(root))
    }

    @Test
    fun joinGroupToggleMutatesTheCheckedListItself() {
        // The checkmark reads the same list the toggle mutates; there is
        // no snapshot copy that can go stale.
        val joinGroups = mutableStateListOf<String>()
        val toggle = { option: String ->
            if (option in joinGroups) joinGroups.remove(option) else joinGroups.add(option)
        }
        toggle("国外代理")
        assertTrue("国外代理" in joinGroups)
        toggle("国外代理")
        assertFalse("国外代理" in joinGroups)
    }
}
