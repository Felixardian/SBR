package io.nekohasekai.sfa.flutter

import io.nekohasekai.sfa.backend.model.Group
import io.nekohasekai.sfa.backend.model.GroupItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlutterReadOnlyBridgeTest {
    @Test
    fun groupsSnapshotPreservesGroupAndItemFields() {
        val groups = listOf(
            Group(
                tag = "proxy",
                type = "selector",
                displayType = "Selector",
                selectable = true,
                selected = "node-a",
                isExpand = true,
                items = listOf(
                    GroupItem(
                        tag = "node-a",
                        type = "shadowsocks",
                        displayType = "Shadowsocks",
                        urlTestTime = 1234L,
                        urlTestDelay = 87,
                    ),
                ),
            ),
        )

        val wire = FlutterReadOnlyBridge.groupsToWire(groups, isLoading = false)
        val group = (wire["groups"] as List<*>).single() as Map<*, *>
        val item = (group["items"] as List<*>).single() as Map<*, *>

        assertEquals(false, wire["isLoading"])
        assertEquals("proxy", group["tag"])
        assertEquals("selector", group["type"])
        assertEquals("Selector", group["displayType"])
        assertEquals(true, group["selectable"])
        assertEquals("node-a", group["selected"])
        assertEquals(true, group["isExpand"])
        assertEquals("node-a", item["tag"])
        assertEquals("shadowsocks", item["type"])
        assertEquals(1234L, item["urlTestTime"])
        assertEquals(87, item["urlTestDelay"])
    }

    @Test
    fun emptyGroupsAndLoadingStateAreRepresentedExplicitly() {
        val wire = FlutterReadOnlyBridge.groupsToWire(emptyList(), isLoading = true)

        assertTrue(wire["isLoading"] as Boolean)
        assertEquals(emptyList<Any>(), wire["groups"])
    }

    @Test
    fun groupSelectionRequiresAnExistingSelectableGroupMember() {
        val group = Group(
            tag = "proxy",
            type = "selector",
            displayType = "Selector",
            selectable = true,
            selected = "node-a",
            isExpand = true,
            items = listOf(
                GroupItem(tag = "node-a", type = "ss", displayType = "Shadowsocks", urlTestTime = 0L, urlTestDelay = 0),
                GroupItem(tag = "node-b", type = "trojan", displayType = "Trojan", urlTestTime = 0L, urlTestDelay = 0),
            ),
        )
        FlutterReadOnlyBridge.validateGroupSelection(listOf(group), "proxy", "node-b")
        assertTrue(runCatching { FlutterReadOnlyBridge.validateGroupSelection(listOf(group), "missing", "node-b") }.isFailure)
        assertTrue(runCatching { FlutterReadOnlyBridge.validateGroupSelection(listOf(group), "proxy", "not-a-member") }.isFailure)
        assertTrue(runCatching { FlutterReadOnlyBridge.validateGroupSelection(listOf(group.copy(selectable = false)), "proxy", "node-b") }.isFailure)
    }
    @Test
    fun bridgeAdvertisesOnlyNarrowProfileWrites() {
        // Profile writes delegate to existing BoxProfiles operations only.
        assertEquals(
            listOf("theme.snapshot", "settings.snapshot", "home.snapshot", "profiles.snapshot", "profiles.overview", "profiles.detail", "providers.snapshot", "traffic.snapshot", "traffic.todayBytes", "connections.snapshot", "logs.snapshot", "rules.metadata", "remote.snapshot", "stun.snapshot", "tailscale.snapshot", "warp.snapshot", "about.snapshot", "dashboard.exitInfo", "dashboard.metrics", "dashboard.layout", "dashboard.rules", "dashboard.dns"),
            FlutterReadOnlyBridge.READ_CAPABILITIES,
        )
        assertEquals(
            listOf("dashboard.saveLayout", "theme.update", "settings.update", "service.start", "service.stop", "logs.clear", "app.memoryClear", "app.batteryRequest", "groups.select", "groups.urlTest", "mode.set", "profiles.select", "profiles.rename", "profiles.delete", "profiles.update", "profiles.create", "profiles.importUrl", "profiles.copy", "profiles.saveContent", "profiles.saveGeneral", "profiles.importFile", "profiles.exportFile", "profiles.importSharedText", "profiles.importNodeLinks", "providers.save", "providers.import", "providers.delete", "providers.update", "rulesets.update", "dns.saveOptions", "dns.saveServer", "dns.deleteServer", "rules.setEnabled", "rules.saveRemark", "rules.deleteDisabled", "remote.start", "remote.stop", "remote.save", "remote.delete", "remote.restore", "remote.connect", "remote.disconnect", "remote.refreshSnapshot", "remote.select", "remote.urltest", "remote.setMode", "remote.closeConnection", "remote.closeAllConnections", "remote.clearLogs", "stun.start", "stun.update", "stun.cancel", "diagnostics.execute", "tailscale.update", "tailscale.start", "tailscale.stop", "tailscale.openAuthUrl", "warp.register"),
            FlutterReadOnlyBridge.WRITE_CAPABILITIES,
        )
        assertFalse(FlutterReadOnlyBridge.WRITE_CAPABILITIES.contains("profiles.save"))
        assertTrue(FlutterReadOnlyBridge.WRITE_CAPABILITIES.contains("groups.select"))
        assertTrue(FlutterReadOnlyBridge.WRITE_CAPABILITIES.contains("service.start"))
        assertTrue(FlutterReadOnlyBridge.WRITE_CAPABILITIES.contains("service.stop"))
    }
    @Test
    fun trafficPeriodsAreExplicitAndRejectUnknownValues() {
        assertEquals(io.nekohasekai.sfa.bg.TrafficPeriod.TODAY,
            FlutterReadOnlyBridge.trafficPeriodFromWire("today"))
        assertEquals(io.nekohasekai.sfa.bg.TrafficPeriod.WEEK,
            FlutterReadOnlyBridge.trafficPeriodFromWire("week"))
        assertEquals(io.nekohasekai.sfa.bg.TrafficPeriod.MONTH,
            FlutterReadOnlyBridge.trafficPeriodFromWire("month"))
        assertTrue(runCatching {
            FlutterReadOnlyBridge.trafficPeriodFromWire("last_month")
        }.isFailure)
    }

}
