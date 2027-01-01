package com.sbr.nativeapp

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ModelTest {
    private val sample = """{"outbounds":[],"dns":{"rules":[{"clash_mode":"Direct"}]},
       "route":{"rules":[{"rules":[{"clash_mode":"Global"},{"clash_mode":"Rule"}]},{"clash_mode":"Global"}]}}"""
    @Test fun recursiveModesAndOrder() {
        assertEquals(listOf("Rule","Global","Direct"),Config.summarize(JSONObject(sample)).modes)
    }
    @Test fun modeMustExist() {
        assertEquals("Rule",Config.summarize(JSONObject(Config.runtime(sample,"Missing"))).preferred)
        assertEquals("Global",Config.summarize(JSONObject(Config.runtime(sample,"Global"))).preferred)
    }
    @Test fun vpnConfigIsIdempotent() {
        val first = Config.runtime(sample,null)
        val input = JSONObject(Config.runtime(first,null)).getJSONArray("inbounds")
        assertEquals(1,input.length())
        assertTrue(input.getJSONObject(0).getBoolean("auto_route"))
        assertFalse(JSONObject(sample).has("inbounds"))
    }
    @Test fun multipleTunsRejected() {
        assertTrue(runCatching { Config.runtime("""{"inbounds":[{"type":"tun"},{"type":"tun"}],"outbounds":[]}""",null) }.isFailure)
    }
    @Test fun noUnknownOrDuplicateCards() {
        assertEquals(listOf(Tile.NET,Tile.MAP),Tile.restore("NET,MAP,NET,old"))
        assertEquals(Tile.entries.toList(),Tile.restore(""))
        assertEquals(Tile.entries.toList(),Tile.restore(null))
    }
    @Test fun samplingUsesElapsedTime() {
        val m = Meter().sample(Reading(10,110,200)).sample(Reading(510,150,225))
        assertEquals(FlowPoint(80,50),m.current)
        assertSame(m,m.sample(Reading(510,200,275)))
        assertNull(m.sample(Reading(6000,500,300)).current)
        assertNull(m.sample(Reading(1000,1,1)).current)
    }
    @Test fun boundedHistory() {
        val m=(0..500).fold(Meter()) { old,i -> old.sample(Reading(i*1000L, i*20L,i*10L)) }
        assertEquals(48,m.history.size)
        assertEquals(FlowPoint(20,10),m.current)
    }
    @Test fun staleExitCleared() {
        val payload = JSONObject().put("state","RUNNING").put("ip","192.0.2.1").put("latitude",100)
        val d=Dashboard().update(payload)
        assertTrue(d.exit.ip.isNotEmpty())
        assertNull(d.exit.lat)
        assertEquals(Exit(),d.update(payload.put("state","STOPPING")).exit)
        assertEquals(Exit(),d.update(payload.put("state","OFF")).exit)
    }
    @Test fun cityExitParsed() {
        val payload = JSONObject().put("state","RUNNING").put("ip","192.0.2.1")
            .put("country","中国").put("city","Hangzhou").put("org","Example ISP")
            .put("latitude",30.26).put("longitude",120.15)
        val exit = Dashboard().update(payload).exit
        assertEquals("Hangzhou",exit.city)
        assertEquals("Hangzhou · 中国",placeLabel(exit.country,exit.city))
        assertEquals(30.26,exit.lat!!,0.001)
        assertEquals(120.15,exit.lon!!,0.001)
    }
    @Test fun barGlassDefaults() {
        val look = Appearance()
        assertTrue(look.blur)
        assertEquals(TopBarStyle.GLASS, look.topBar)
        assertEquals(BottomBarStyle.LIQUID, look.bottomBar)
    }
    @Test fun barStylesResetOnce() {
        // Stored solid/off values from before the reset are ignored once.
        assertEquals(Triple(true, TopBarStyle.GLASS, BottomBarStyle.LIQUID),
            barStyles(true, false, TopBarStyle.SOLID, BottomBarStyle.SOLID))
        // After the reset is saved, the user's own choice stands.
        assertEquals(Triple(false, TopBarStyle.SOLID, BottomBarStyle.FROST),
            barStyles(false, false, TopBarStyle.SOLID, BottomBarStyle.FROST))
    }
    @Test fun formatting() {
        assertEquals("25:01:01",uptime(90061))
        assertEquals("1.0 MB",amount(1048576L))
        assertEquals("—",amount(null))
    }
    @Test fun deletedAllCardsStayDeleted() {
        // Stored "" is the user's empty dashboard, not a first run.
        assertEquals(emptyList<Tile>(),storedCards(""))
        assertEquals(Tile.entries.toList(),storedCards(null))
        assertEquals(listOf(Tile.NET),storedCards("NET"))
    }
    @Test fun homeLabels() {
        assertEquals("07:42",homeUptime(462))
        assertEquals("1:07:42",homeUptime(4062))
        assertEquals("00:00",homeUptime(-5))
        assertEquals("日本",placeLabel("日本"))
        assertEquals("东京 · 日本",placeLabel("日本","东京"))
        assertEquals("日本",placeLabel("日本","日本"))
        assertEquals("Wi-Fi",networkTypeLabel("wlan0",true))
        assertEquals("蜂窝数据",networkTypeLabel("rmnet_data0",true))
        assertEquals("以太网",networkTypeLabel("eth0",true))
        assertEquals("检测中",networkTypeLabel("",true))
        assertEquals("未连接",networkTypeLabel("",false))
    }
}
