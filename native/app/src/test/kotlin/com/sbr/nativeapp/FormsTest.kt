package com.sbr.nativeapp

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FormsTest {
    private fun root() = JSONObject("""{
        "outbounds":[
          {"type":"vless","tag":"A","server":"example.invalid"},
          {"type":"selector","tag":"G","outbounds":["A"],"default":"A","custom":1},
          {"type":"urltest","tag":"U","outbounds":["G"],"providers":["P"]}],
        "endpoints":[{"type":"wireguard","tag":"W"}],
        "providers":[{"type":"remote","tag":"P","url":"https://example.invalid/sub",
                      "update_interval":"6h","health_check":{"enabled":true}}],
        "route":{"final":"G","rules":[{"outbound":"G"},{"rules":[{"outbound":"U"}]}]},
        "dns":{"servers":[{"type":"local","tag":"local"}]},
        "experimental":{"clash_api":{"default_mode":"Rule","secret":"keep"}}
    }""")

    @Test fun groupRenameFollowsReferences() {
        val root = root()
        val value = JSONObject(root.getJSONArray("outbounds").getJSONObject(1).toString())
            .put("tag", "G2")
        Document.saveGroup(root, EntryRef(Page.GROUPS, 1), value)
        val out = root.getJSONArray("outbounds")
        assertEquals("G2", out.getJSONObject(1).getString("tag"))
        assertEquals("G2", out.getJSONObject(2).getJSONArray("outbounds").getString(0))
        assertEquals("G2", root.getJSONObject("route").getString("final"))
        assertEquals("G2", root.getJSONObject("route").getJSONArray("rules")
            .getJSONObject(0).getString("outbound"))
        assertEquals(1, out.getJSONObject(1).getInt("custom"))
    }

    @Test fun groupDeleteStripsMemberAndFinalRefs() {
        val root = root()
        Document.saveGroup(root, EntryRef(Page.GROUPS, 1), null)
        val out = root.getJSONArray("outbounds")
        assertEquals(2, out.length())
        assertEquals(0, out.getJSONObject(1).getJSONArray("outbounds").length())
        assertFalse(root.getJSONObject("route").has("final"))
        // Route rules are left for kernel validation to refuse, as in Flutter.
        assertEquals("G", root.getJSONObject("route").getJSONArray("rules")
            .getJSONObject(0).getString("outbound"))
    }

    @Test fun groupDuplicateTagRejected() {
        val root = root()
        val value = JSONObject("""{"type":"selector","tag":"A","outbounds":["A"]}""")
        assertTrue(runCatching {
            Document.saveGroup(root, EntryRef(Page.GROUPS), value)
        }.isFailure)
    }

    @Test fun groupFormBuildPreservesUnknownAndDropsBlank() {
        val original = JSONObject("""{"type":"urltest","tag":"U","outbounds":["A","B"],
            "url":"https://example.invalid/generate_204","interval":"3m","tolerance":50,
            "ttl":"10m","custom":{"x":1}}""")
        val state = GroupFormState(original)
        state.members = setOf("B", "C")
        state.tolerance = ""
        val built = state.build()
        assertEquals(listOf("B", "C"),
            (0 until built.getJSONArray("outbounds").length())
                .map { built.getJSONArray("outbounds").getString(it) })
        assertFalse(built.has("tolerance"))
        assertFalse(built.has("ttl"))
        assertEquals(1, built.getJSONObject("custom").getInt("x"))
        state.type = "selector"
        state.defaultTag = "C"
        val selector = state.build()
        assertFalse(selector.has("url"))
        assertEquals("C", selector.getString("default"))
        state.members = setOf("B")
        assertFalse(state.build().has("default"))
    }

    @Test fun groupProblemValidation() {
        assertNotNull(Document.groupProblem("selector", "", 1, 0, false, "", "", "", "", ""))
        assertNotNull(Document.groupProblem("selector", "G", 0, 0, false, "", "", "", "", ""))
        assertNull(Document.groupProblem("selector", "G", 0, 1, false, "", "", "", "", ""))
        assertNotNull(Document.groupProblem("urltest", "U", 1, 0, false,
            "ftp://x", "", "", "", ""))
        assertNotNull(Document.groupProblem("urltest", "U", 1, 0, false,
            "", "3x", "", "", ""))
        assertNotNull(Document.groupProblem("urltest", "U", 1, 0, false,
            "", "", "-1", "", ""))
        assertNull(Document.groupProblem("loadbalance", "L", 1, 0, false,
            "https://example.invalid", "1m", "", "30m", "10m"))
    }

    @Test fun providerJoinSyncAndRename() {
        val root = root()
        val groups = Document.providerGroups(root, EntryRef(Page.PROVIDERS, 0))
        assertEquals(2, groups.size)
        assertFalse(groups[0].checked)
        assertTrue(groups[1].checked)
        val value = JSONObject(root.getJSONArray("providers").getJSONObject(0).toString())
            .put("tag", "P2")
        Document.saveProvider(root, EntryRef(Page.PROVIDERS, 0), value, setOf(1))
        val out = root.getJSONArray("outbounds")
        assertEquals("P2", out.getJSONObject(1).getJSONArray("providers").getString(0))
        assertFalse(out.getJSONObject(2).has("providers"))
        assertEquals(true, root.getJSONArray("providers").getJSONObject(0)
            .getJSONObject("health_check").getBoolean("enabled"))
    }

    @Test fun providerDeleteRemovesRefsAndAllGroupsUntouched() {
        val root = JSONObject("""{"outbounds":[
            {"type":"selector","tag":"G","outbounds":["A"],"providers":["P"]},
            {"type":"selector","tag":"H","outbounds":["A"],"use_all_providers":true}],
            "providers":[{"type":"local","tag":"P","path":"/tmp/x.json"}]}""")
        val groups = Document.providerGroups(root, EntryRef(Page.PROVIDERS, 0))
        assertTrue(groups[1].all && groups[1].checked)
        Document.saveProvider(root, EntryRef(Page.PROVIDERS, 0), null, emptySet())
        val out = root.getJSONArray("outbounds")
        assertFalse(out.getJSONObject(0).has("providers"))
        assertFalse(out.getJSONObject(1).has("providers"))
        assertEquals(0, root.getJSONArray("providers").length())
    }

    @Test fun providerFormIntervalAndValidation() {
        val original = JSONObject("""{"type":"remote","tag":"P",
            "url":"https://example.invalid/sub","update_interval":"6h","custom":2}""")
        val state = ProviderFormState(original, emptyList())
        assertEquals("360", state.intervalMinutes)
        assertEquals("6h", state.build().getString("update_interval"))
        state.intervalMinutes = "120"
        assertEquals("120m", state.build().getString("update_interval"))
        state.intervalMinutes = ""
        assertFalse(state.build().has("update_interval"))
        assertEquals(2, state.build().getInt("custom"))
        state.intervalMinutes = "30"
        assertNotNull(state.problem())
        state.intervalMinutes = "60"
        state.url = "example.invalid"
        assertNotNull(state.problem())
        state.url = "https://example.invalid/sub"
        assertNull(state.problem())
    }

    @Test fun unknownProviderTypeOnlySyncsGroups() {
        val original = JSONObject("""{"type":"inline","tag":"P","outbounds":[]}""")
        val state = ProviderFormState(original, emptyList())
        assertFalse(state.knownType)
        state.tag = "Changed"
        assertEquals("P", state.build().getString("tag"))
        assertNull(state.problem())
    }

    @Test fun durationParsing() {
        assertEquals(360L, Document.durationMinutes("6h"))
        assertEquals(90L, Document.durationMinutes("1h30m"))
        assertEquals(1440L, Document.durationMinutes("1d"))
        assertNull(Document.durationMinutes("soon"))
        assertTrue(Document.validDuration(""))
        assertFalse(Document.validDuration("3x"))
    }

    @Test fun generalFieldsApplyAndPrune() {
        val root = root()
        Document.generalFields(root, mapOf(
            "log.level" to "debug",
            "log.timestamp" to true,
            "dns.final" to "local",
            "route.final" to null,
            "experimental.clash_api.secret" to null,
            "experimental.cache_file.enabled" to true))
        assertEquals("debug", generalValue(root, "log.level"))
        assertEquals(true, generalValue(root, "log.timestamp"))
        assertEquals("local", generalValue(root, "dns.final"))
        assertNull(generalValue(root, "route.final"))
        assertNull(generalValue(root, "experimental.clash_api.secret"))
        assertEquals("Rule", generalValue(root, "experimental.clash_api.default_mode"))
        assertEquals(true, generalValue(root, "experimental.cache_file.enabled"))
        Document.generalFields(root, mapOf("experimental.cache_file.enabled" to null))
        assertFalse(root.getJSONObject("experimental").has("cache_file"))
    }

    @Test fun generalFieldListMatchesFlutter() {
        val fields = generalFieldList(listOf("local"), listOf("G"), listOf("Rule"))
        assertEquals(26, fields.size)
        assertEquals(26, fields.map { it.path }.distinct().size)
        assertEquals(listOf("G", "direct", "block"),
            fields.first { it.path == "route.final" }.options)
        assertTrue(fields.first { it.path == "experimental.clash_api.secret" }.masked)
    }

    @Test fun refOptionsExcludeSelfAndDedupe() {
        val options = Document.refOptions(root(), "G")
        assertEquals(listOf("A", "U", "W"), options.map { it.tag })
        assertEquals(listOf("P"), Document.providerTags(root()))
    }
}
