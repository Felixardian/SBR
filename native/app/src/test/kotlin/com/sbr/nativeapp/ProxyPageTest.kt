package com.sbr.nativeapp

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
        assertEquals("remote", preview.providerTypes["sub"])
        assertEquals(listOf("sub"), preview.providers)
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
}
