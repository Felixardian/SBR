package com.sbr.nativeapp

import java.time.ZoneOffset
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BatchSixTest {
    private fun schema(name: String) = NodeSchemas.outbounds.single { it.type == name }
    private fun keys(name: String) = schema(name).fields.map { it.key }.toSet()
    private fun source() = JSONObject("""{
        "outbounds":[{"type":"direct","tag":"A","untouched":42},
            {"type":"selector","tag":"S","outbounds":["B","A","C"],"default":"A"},
            {"type":"urltest","tag":"U","outbounds":["B"]},
            {"type":"loadbalance","tag":"L","outbounds":[{"tag":"A","other":7},"C"]}],
        "route":{"final":"A","rules":[{"rules":[{"outbound":"A"}]}]},
        "custom":"A"}""")

    @Test fun disjointFieldLayers() {
        val specs = NodeSchemas.outbounds + NodeSchemas.endpoints
        assertEquals(28, specs.size)
        for (spec in specs) {
            assertEquals(spec.type, spec.fields.size, spec.fields.distinctBy { it.key }.size)
            assertTrue(spec.required.any { it.key == "tag" })
            assertEquals(spec.type, spec.initial().getString("type"))
            assertFalse(spec.optional.any { it.kind == ValueKind.SECRET })
            assertFalse(spec.advanced.any { it.kind == ValueKind.SECRET })
        }
    }
    @Test fun protocolFieldsCannotLeak() {
        assertTrue("method" in keys("shadowsocks"))
        assertFalse("tls.enabled" in keys("shadowsocks"))
        assertTrue("uuid" in keys("vless") && "flow" in keys("vless"))
        assertFalse("password" in keys("vless"))
        assertFalse("flow" in keys("vmess"))
        assertTrue("alter_id" in keys("vmess"))
        assertFalse("uuid" in keys("trojan"))
        assertFalse("network" in keys("http"))
        assertEquals(setOf("tag"), keys("block"))
        assertTrue(schema("http").auth.map { it.key }.containsAll(listOf("username", "password")))
        assertTrue(schema("tuic").required.any { it.key == "tls.enabled" })
        assertEquals(1, NodeSchemas.find("future", false).fields.size)
    }
    @Test fun mergingPreservesRawTypesAndNestedUnknowns() {
        val original = JSONObject("""{"type":"http","tag":"A","server":"test.invalid","server_port":1,
            "custom":{"enabled":false},"tls":{"server_name":"old","x":9},"domain_resolver":{"server":"r"}}""")
        val node = schema("http").applyEdits(original, mapOf(
            "tls.server_name" to "new", "tls.enabled" to "true", "server_port" to "443",
            "version" to "2", "password" to "  ", "method" to "ignored"), true)
        assertEquals(9, node.getJSONObject("tls").getInt("x"))
        assertEquals("new", node.getJSONObject("tls").getString("server_name"))
        assertEquals("old", original.getJSONObject("tls").getString("server_name"))
        assertEquals("r", node.getJSONObject("domain_resolver").getString("server"))
        assertTrue(node.opt("server_port") is Number && node.opt("version") is Number)
        assertTrue(node.getJSONObject("tls").opt("enabled") is Boolean)
        assertFalse(node.getJSONObject("custom").getBoolean("enabled"))
        assertFalse(node.has("password") || node.has("method"))
    }
    @Test fun optionalBlankDeletesOnlyItsLeaf() {
        val obj = schema("http").initial().put("username", " ").put("tls", JSONObject().put("server_name", "x"))
        val result = schema("http").applyEdits(obj, mapOf("tls.server_name" to "", "path" to "  "), false)
        assertFalse(result.has("tls") || result.has("username") || result.has("path"))
        obj.getJSONObject("tls").put("x", 5)
        val other = schema("http").applyEdits(obj, mapOf("tls.server_name" to ""), false)
        assertEquals(5, other.getJSONObject("tls").getInt("x"))
    }
    @Test fun typedOptionsAndInvalidValues() {
        val spec = schema("vmess")
        val obj = spec.applyEdits(spec.initial(), mapOf("network" to " tcp, udp ,",
            "transport" to """{"type":"ws"}""", "global_padding" to "false"), false)
        assertEquals(listOf("tcp", "udp"), obj.strings("network"))
        assertEquals("ws", obj.getJSONObject("transport").getString("type"))
        assertEquals(false, obj.opt("global_padding"))
        assertTrue(runCatching { spec.applyEdits(obj, emptyMap(), true) }.isFailure)
        for (bad in listOf("-1", "0", "1.2", "65536")) {
            assertTrue(runCatching { spec.applyEdits(obj, mapOf("server_port" to bad), false) }.isFailure)
        }
        assertTrue(runCatching { spec.applyEdits(obj, mapOf("transport" to "[]"), false) }.isFailure)
    }
    @Test fun groupsDefaultEmptyAndAddToExactlyOne() {
        val root = source()
        val ref = EntryRef(Page.NODES)
        assertTrue(Document.memberships(root, ref).none { it.checked })
        Document.saveNode(root, ref, JSONObject().put("tag", "New").put("type", "direct"), setOf(2))
        assertEquals(listOf("B", "New"), root.getJSONArray("outbounds").getJSONObject(2).strings("outbounds"))
        assertEquals(listOf(2), Document.memberships(root, ref.copy(index = 4)).filter { it.checked }.map { it.index })
    }
    @Test fun editChecksExistingAndMaintainsReferences() {
        val root = source()
        val ref = EntryRef(Page.NODES, 0)
        assertEquals(listOf(1, 3), Document.memberships(root, ref).filter { it.checked }.map { it.index })
        val node = JSONObject(Document.entry(root, ref).toString()).put("tag", "Z")
        Document.saveNode(root, ref, node, setOf(1, 3))
        val out = root.getJSONArray("outbounds")
        assertEquals(listOf("B", "Z", "C"), out.getJSONObject(1).strings("outbounds"))
        assertEquals("Z", out.getJSONObject(1).getString("default"))
        val member = out.getJSONObject(3).getJSONArray("outbounds").getJSONObject(0)
        assertEquals("Z", member.getString("tag"))
        assertEquals(7, member.getInt("other"))
        assertEquals(42, out.getJSONObject(0).getInt("untouched"))
        assertEquals("Z", root.getJSONObject("route").getString("final"))
        assertEquals("A", root.getString("custom"))
        Document.saveNode(root, ref, node, setOf(2))
        assertFalse(out.getJSONObject(1).has("default"))
        assertEquals(listOf("B", "C"), out.getJSONObject(1).strings("outbounds"))
        Document.saveNode(root, ref, null, emptySet())
        assertEquals(listOf("B"), out.getJSONObject(1).strings("outbounds"))
    }
    @Test fun endpointsUseTheirOwnArrayAndRejectDuplicateTags() {
        val root = source()
        val ref = EntryRef(Page.NODES, endpoint = true)
        val node = JSONObject().put("type", "tailscale").put("tag", "A")
        assertTrue(runCatching { Document.saveNode(root, ref, node, setOf(1)) }.isFailure)
        Document.saveNode(root, ref, node.put("tag", "E"), setOf(1))
        assertEquals(1, root.getJSONArray("endpoints").length())
        assertTrue(Document.memberships(root, ref.copy(index = 0)).first().checked)
    }
    @Test fun actualRuleConditionsOnly() {
        val root = JSONObject("""{"route":{"rules":[{"clash_mode":["Focus","Rule","Focus"]},
            {"rules":[{"clash_mode":"Night"}]}]},"dns":{"rules":[{"clash_mode":["focus","Home"]}],
            "servers":[{"clash_mode":"Fake"}]},"experimental":{"clash_api":{"default_mode":"Gone"}}}""")
        assertEquals(listOf("Rule", "Focus", "Night", "Home"), Config.summarize(root).modes)
        assertEquals("Rule", Config.summarize(root).preferred)
        root.remove("route")
        assertEquals("Rule", Config.summarize(root).preferred)
        assertEquals(listOf("Rule","focus","Home"), Config.summarize(root).modes)
    }
    @Test fun noSyntheticDefault() {
        val raw = """{"outbounds":[],"route":{"rules":[{"clash_mode":"  "}]}}"""
        val root = JSONObject(Config.runtime(raw, "Rule"))
        assertTrue(Config.summarize(root).modes.isEmpty())
        assertFalse(root.has("experimental"))
        Document.general(root, "info", "")
        assertFalse(root.has("experimental"))
    }
    @Test fun subscriptionUsageAndDate() {
        val data = Subscription.parse("Total=40; Upload=10; download = 20; expire=1893456000; other=8", 100)
        assertEquals(Subscription(30L, 40L, 1893456000L, 100L), data)
        assertEquals(0.75f, data.fraction)
        assertEquals("到期 2030-01-01", data.expiry(ZoneOffset.UTC))
        val source = SubscriptionSource(subscriptionUrl("https://test.invalid/data"), data)
        assertEquals(data, SubscriptionSource.read(source.bytes()).usage)
        assertFalse(data.toString().contains("test.invalid"))
    }
    @Test fun missingInvalidAndOverflow() {
        assertNull(Subscription.parse(null).used)
        assertNull(Subscription.parse("upload=-2; download=x; total=-1").total)
        assertNull(Subscription.parse("upload=${Long.MAX_VALUE}; download=1").used)
        assertNull(Subscription.parse("expire=${Long.MAX_VALUE}").expire)
        assertEquals(0L, Subscription.parse("total=0; expire=0; upload=0").used)
        assertEquals(1f, Subscription.parse("download=15; total=10").fraction)
        for (bad in listOf("http://test.invalid", "https://x@test.invalid", "file:///a", "https://test.invalid:70000")) {
            assertTrue(runCatching { subscriptionUrl(bad) }.isFailure)
        }
    }
    @Test fun dnsResultsArePagedAndSearchable() {
        fun page(vararg ids: Long) = JSONObject().put("total", 4).put("entries", JSONArray(ids.map {
            JSONObject().put("id", it).put("type", 28).put("name", "cache.invalid")
                .put("answers", JSONArray().put("2001:db8::1")).put("transport", "Local").put("ttl", 30)
        })).toString()
        val result = DnsSnapshot(0, emptyList(), 0).append(page(1, 2)).append(page(2, 3))
        assertEquals(4, result.next)
        assertEquals(listOf(1L, 2L, 3L), result.rows.map { it.id })
        assertTrue(result.rows.all { it.matches("CACHE") && it.matches("2001:DB8") && it.matches("aaaa") && it.matches("local") })
        assertFalse(result.rows.first().matches("absent"))
        assertTrue(runCatching { result.append(page(0)) }.isFailure)
    }
}
