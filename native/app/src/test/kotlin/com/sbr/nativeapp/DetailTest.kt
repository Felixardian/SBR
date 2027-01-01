package com.sbr.nativeapp

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DetailTest {
    @Test fun onlyPrimaryPagesOwnADockSlot() {
        assertEquals(Page.HOME, Page.HOME.dock)
        assertNull(Page.PROFILES.dock)
        assertEquals(Page.PROXY, Page.PROXY.dock)
        assertEquals(Page.TOOLS, Page.TOOLS.dock)
        assertEquals(Page.SETTINGS, Page.SETTINGS.dock)
        assertNull(Page.NETWORK.dock)
        assertNull(Page.LOGS.dock)
        assertNull(Page.EDITOR.dock)
    }

    @Test fun fullScreenPagesHaveNoDock() {
        for (page in listOf(Page.DNS, Page.RULES, Page.LAYOUT, Page.THEME, Page.ROUTES, Page.DNS_EDITOR))
            assertNull(page.title, page.dock)
    }

    @Test fun memberOrderDefaultAndProviderReferencesSurvive() {
        val root = JSONObject("""{"outbounds":[{"type":"selector","tag":"group","default":"b",
            "outbounds":["a","b"],"providers":["local"],"use_all_providers":true},{"type":"direct"}],
            "providers":[{"tag":"local","url":"omitted"}]}""")
        val preview = proxyPreview(root)
        val group = preview.groups.single()
        assertEquals(listOf("a", "b"), group.members)
        assertEquals("b",group.default)
        assertTrue(group.all)
        assertEquals(listOf("local"), group.providers)
        assertEquals(preview.providers.map { it.tag }, group.providers)
        assertFalse(preview.toString().contains("omitted"))
    }

    @Test fun malformedValuesAreNeverStringifiedAsLabels() {
        val root = JSONObject("""{"outbounds":[null,{},{"type":"urltest","tag":{},"default":true,
            "outbounds":["  a  ",null,{},42,""]}]}""")
        val group = proxyPreview(root).groups.single()
        assertEquals("未命名策略组", group.tag)
        assertEquals("", group.default)
        assertEquals(listOf("a"), group.members)
    }

    @Test fun onlyGroupsReachProxyPage() {
        val root = JSONObject("""{"outbounds":[{"type":"selector"},{"type":"urltest"},
            {"type":"loadbalance"},{"type":"direct"},{"type":"block"},{"type":"dns"},{"type":"http"}]}""")
        assertEquals(Config.summarize(root).groups, proxyPreview(root).groups.size)
        assertEquals(3, proxyPreview(root).groups.size)
        assertTrue(proxyPreview(JSONObject()).groups.isEmpty())
    }

    @Test fun editorCountsFollowDocument() {
        val summary = Config.summarize(JSONObject("""{"dns":{"rules":[{},{}],"servers":[{}]},
            "providers":[{}],"inbounds":[{},{}],"route":{"rule_set":[{}]}}"""))
        assertEquals(2, summary.dnsRules)
        assertEquals(2, summary.inbounds)
        assertEquals(1, summary.dns)
        assertEquals(1, summary.providers)
        assertEquals(1, summary.sets)
    }
}
