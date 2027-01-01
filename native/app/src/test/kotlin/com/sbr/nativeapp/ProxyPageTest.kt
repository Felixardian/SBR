package com.sbr.nativeapp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProxyPageTest {
    @Test fun delayTiersFollowThresholds() {
        assertEquals(0, delayTier(0))
        assertEquals(0, delayTier(199))
        assertEquals(1, delayTier(200))
        assertEquals(1, delayTier(499))
        assertEquals(2, delayTier(500))
        assertEquals(2, delayTier(5000))
    }

    @Test fun expansionTogglesByTagNotPosition() {
        val open = toggled(toggled(emptyList(), "b"), "a")
        assertEquals(listOf("b", "a"), open)
        // Reordering the config keeps the same groups open.
        assertEquals(setOf("a", "b"), open.toSet())
        assertEquals(listOf("a"), toggled(open, "b"))
        assertEquals(emptyList<String>(), toggled(listOf("a"), "a"))
    }

    @Test fun stoppedDefaultWritesOnlyTheNamedGroup() {
        val root = JSONObject("""{"outbounds":[
            {"type":"selector","tag":"main","default":"a","outbounds":["a","b"]},
            {"type":"urltest","tag":"auto","default":"a","outbounds":["a","b"]},
            {"type":"vless","tag":"a"},{"type":"hysteria2","tag":"b"}]}""")
        assertTrue(setGroupDefault(root, "main", "b"))
        val outbounds = root.getJSONArray("outbounds")
        assertEquals("b", outbounds.getJSONObject(0).getString("default"))
        assertEquals("a", outbounds.getJSONObject(1).getString("default"))
        // A node sharing the name is not a group; unknown groups refuse.
        assertFalse(setGroupDefault(root, "a", "b"))
        assertFalse(setGroupDefault(root, "missing", "b"))
    }

    @Test fun previewCarriesKindsButNeverProviderUrl() {
        val root = JSONObject("""{"outbounds":[
            {"type":"selector","tag":"main","outbounds":["a","direct"]},
            {"type":"vless","tag":"a","server":"omitted"},
            {"type":"direct","tag":"direct"}],
            "endpoints":[{"type":"tailscale","tag":"ts"}],
            "providers":[{"tag":"sub","type":"remote","url":"omitted"}]}""")
        val preview = proxyPreview(root)
        assertEquals("vless", preview.types["a"])
        assertEquals("direct", preview.types["direct"])
        assertEquals("tailscale", preview.types["ts"])
        assertNull(preview.types["main"])
        assertEquals("remote", preview.providers.single().kind)
        assertEquals(0L, preview.providers.single().total)
        assertEquals(listOf("sub"), preview.providers.map { it.tag })
        assertFalse(preview.toString().contains("omitted"))
    }

    @Test fun providerNodesDedupeAcrossGroups() {
        val first = DelayGroup("main", "sub/n1", listOf("sub/n1", "sub/n2", "local"),
            mapOf("sub/n1" to 80), 3, "done")
        val second = DelayGroup("auto", "sub/n2", listOf("sub/n2", "other/n9"),
            emptyMap(), 2, "done")
        val nodes = providerNodes("sub", listOf(first, second))
        assertEquals(listOf("sub/n1", "sub/n2"), nodes.map { it.second })
        assertEquals("main", nodes[1].first.name)
        assertTrue(providerNodes("missing", listOf(first)).isEmpty())
        // A provider whose name is a prefix of another must not steal nodes.
        assertTrue(providerNodes("su", listOf(first)).isEmpty())
    }

    @Test fun providerRowsProjectUsageWithoutUrlOrNodeNames() {
        // Kernel shape: nodes is a tag list, subscription may be null.
        val input = JSONArray("""[
            {"tag":"sub","type":"remote","nodes":["n1","n2"],"updated_at":1767225600,
             "subscription":{"upload":100,"download":300,"total":1000,"expire":1798761600}},
            {"tag":"local","type":"local","nodes":[],"updated_at":null,"subscription":null},
            {"tag":"bad tag ","type":"remote","nodes":[],"subscription":null}]""")
        val rows = JSONArray(providerRows(input))
        // Invalid tag skipped; nothing but bounded numbers crosses Binder.
        assertEquals(2, rows.length())
        assertFalse(rows.toString().contains("n1"))
        val sub = ProviderUsage.read(rows.getJSONArray(0))
        assertEquals("sub", sub.tag)
        assertEquals(400, sub.used)
        assertEquals(1000, sub.total)
        assertEquals(0.4f, sub.fraction!!, 0.001f)
        assertEquals(2, sub.nodeCount)
        assertTrue(sub.hasSubscription)
        assertNotNull(expiryLabel(sub.expire))
        assertNotNull(updatedLabel(sub.updatedAt))
        // No subscription: -1 sentinels, no bar, no invented dates.
        val local = ProviderUsage.read(rows.getJSONArray(1))
        assertFalse(local.hasSubscription)
        assertNull(local.fraction)
        assertNull(expiryLabel(local.expire))
        assertNull(updatedLabel(local.updatedAt))
    }

    @Test fun providerUsageClampsAndHandlesUnlimited() {
        // Over-total usage fills the bar instead of overflowing it.
        val over = ProviderUsage("s", 600, 600, 1000, 0, 0, 1)
        assertEquals(1f, over.fraction!!, 0.001f)
        assertNull(expiryLabel(over.expire))
        // Subscription without a total: used amount, but no bar.
        val unlimited = ProviderUsage("s", 10, 20, 0, 1798761600, 0, 1)
        assertTrue(unlimited.hasSubscription)
        assertEquals(30, unlimited.used)
        assertNull(unlimited.fraction)
        // Negative kernel values never render as negative usage.
        val rows = JSONArray(providerRows(JSONArray(
            """[{"tag":"s","nodes":[],"subscription":
                {"upload":-5,"download":10,"total":-1,"expire":-1}}]""")))
        val clamped = ProviderUsage.read(rows.getJSONArray(0))
        assertEquals(10, clamped.used)
        assertNull(clamped.fraction)
        assertNull(expiryLabel(clamped.expire))
    }
}
