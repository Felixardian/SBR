package com.sbr.nativeapp

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BatchFiveTest {
    @Test fun tabsOnlyExistOnRoots() {
        assertEquals(listOf(Page.HOME, Page.PROXY, Page.TOOLS, Page.SETTINGS),
            Page.entries.filter { it.dock != null })
        val settings = listOf(Page.HOME, Page.SETTINGS)
        val nested = listOf(Page.PROFILES, Page.EDITOR, Page.GROUPS, Page.ENTRY)
            .fold(settings, ::nextRoute)
        assertEquals(settings, nested.dropLast(4))
        assertEquals(settings, nextRoute(nested, Page.SETTINGS))
        assertEquals(listOf(Page.HOME, Page.PROXY), nextRoute(nested, Page.PROXY))
        assertEquals(listOf(Page.HOME), nextRoute(nested, Page.HOME))
    }

    @Test fun repeatedDestinationsDoNotDuplicateSaveableKeys() {
        val route = listOf(Page.HOME, Page.TOOLS, Page.DNS, Page.DNS_EDITOR)
        assertSame(route, nextRoute(route, Page.DNS_EDITOR))
        assertEquals(route.dropLast(1), nextRoute(route, Page.DNS))
        assertEquals(Page.TOOLS, nextRoute(route, Page.TOOLS).last())
    }

    @Test fun fourTabTrackSupportsReverseSwipes() {
        for (reverse in listOf(true, false)) {
            val track = TabTrack(864f, 4, reverse)
            val sign = if (reverse) -1 else 1
            assertEquals(3, track.nearest(track.drag(0f, sign * 645f)))
            assertEquals(1, track.nearest(track.drag(3f, sign * -423f)))
            assertEquals(0, track.nearest(track.drag(0f, sign * 100f)))
        }
    }

    @Test fun pinchKeepsPreviouslyTranslatedFocus() {
        val view = MapView(1.5f, 60f, -12f)
        val next = view.transform(800, 300, 90f, 18f, 3f, -6f, 2f)
        assertEquals(MapView(3f, 33f, -48f), next)
        assertEquals((90f - view.x) / view.zoom, (93f - next.x) / next.zoom, .001f)
        assertEquals((18f - view.y) / view.zoom, (12f - next.y) / next.zoom, .001f)
    }

    @Test fun mapNeverShowsOutsideItsBounds() {
        val max = MapView().transform(800, 300, 0f, 0f, 5000f, -4000f, 9f)
        assertEquals(MapView(3.5f, 1000f, -375f), max)
        assertEquals(MapView(), max.transform(800, 300, 0f, 0f, 45f, 90f, .1f))
        assertSame(max, max.transform(0, 0, 0f, 0f, 0f, 0f, 2f))
        assertSame(max, max.transform(800, 300, 0f, 0f, 0f, 0f, Float.NaN))
    }

    private fun source() = JSONObject("""{"outbounds":[{"type":"direct","tag":"A"},
        {"type":"selector","tag":"S","outbounds":["A"]},{"type":"direct","tag":"B"}],
        "endpoints":[{"type":"test","tag":"E"}],"log":{"timestamp":true},"custom":{"v":7}}""")

    @Test fun filteredEntryUsesOriginalIndex() {
        val root = source()
        val rows = Document.entries(root, Page.NODES)
        assertEquals(listOf("A", "B", "E"), rows.map { it.title })
        assertEquals(listOf(0,2,0), rows.map { it.ref.index })
        assertEquals("S", Document.entries(root, Page.GROUPS).single().title)
        Document.replace(root, rows[1].ref, JSONObject().put("type","block").put("tag","C"))
        assertEquals("C", root.getJSONArray("outbounds").getJSONObject(2).getString("tag"))
        Document.replace(root, rows.last().ref, null)
        assertEquals(0, root.getJSONArray("endpoints").length())
        assertEquals(3, root.getJSONArray("outbounds").length())
    }

    @Test fun reorderDoesNotMoveInterleavedGroups() {
        val root = source()
        val list = Document.entries(root, Page.NODES)
        Document.move(root, list[0].ref, list[1].ref)
        assertEquals(listOf("B", "S", "A"), root.getJSONArray("outbounds").objects().map { it.getString("tag") })
        assertTrue(runCatching { Document.move(root, list[0].ref, list[2].ref) }.isFailure)
    }

    @Test fun nestedRulesCreateOnlyTheirOwnParent() {
        val root = source()
        for (page in listOf(Page.SERVERS, Page.DNS_RULES, Page.ROUTES, Page.SETS, Page.INBOUNDS, Page.PROVIDERS)) {
            assertTrue(Document.entries(root,page).isEmpty())
            val ref = EntryRef(page)
            Document.replace(root, ref, Document.entry(root,ref))
            assertEquals(1, Document.entries(root,page).size)
        }
        assertEquals(1, Config.summarize(root).dnsRules)
        assertEquals(1, Config.summarize(root).rules)
        assertEquals(7, root.getJSONObject("custom").getInt("v"))
    }

    @Test fun malformedEditsAreRejected() {
        val root = source()
        assertTrue(runCatching { Document.replace(root, EntryRef(Page.GROUPS), JSONObject().put("type","direct")) }.isFailure)
        assertTrue(runCatching { Document.replace(root, EntryRef(Page.NODES, 120), null) }.isFailure)
        assertTrue(runCatching { Document.replace(root.put("dns", true), EntryRef(Page.SERVERS), JSONObject()) }.isFailure)
        assertTrue(root.getBoolean("dns"))
    }

    @Test fun generalPreservesOtherFields() {
        val root = source()
        Document.general(root, "warn", "")
        assertFalse(root.has("experimental"))
        root.put("route", JSONObject("""{"rules":[{"clash_mode":"Rule"}]}"""))
        Document.general(root, "warn", "Rule")
        assertTrue(root.getJSONObject("log").getBoolean("timestamp"))
        assertEquals("warn", root.getJSONObject("log").getString("level"))
        assertEquals("Rule", root.getJSONObject("experimental").getJSONObject("clash_api").getString("default_mode"))
        assertTrue(runCatching { Document.general(root, "warn", "invalid") }.isFailure)
    }
}
