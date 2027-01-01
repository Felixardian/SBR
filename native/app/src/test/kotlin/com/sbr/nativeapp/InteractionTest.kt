package com.sbr.nativeapp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class InteractionTest {
    private val track = TabTrack(600f,3,false)

    @Test fun onlyThumbStartsDrag() {
        assertTrue(track.grab(0f,100f))
        assertFalse(track.grab(1f,100f))
        assertFalse(track.grab(1f,500f))
        assertTrue(track.grab(1.5f,400f))
    }

    @Test fun snapBoundaryAndRubberBand() {
        assertEquals(0, track.nearest(track.drag(0f,99f)))
        assertEquals(1, track.nearest(track.drag(0f,101f)))
        assertEquals(2, track.nearest(track.drag(0f,302f)))
        // Past either end the capsule keeps moving against rubber-band
        // resistance instead of stopping dead, but never reaches a
        // full extra tab, and still snaps back to the end tab.
        val left = track.drag(1f,-1000f)
        assertTrue(left < 0f && left > -1f)
        assertEquals(0, track.nearest(left))
        val right = track.drag(1f,1000f)
        assertTrue(right > 2f && right < 3f)
        assertEquals(2, track.nearest(right))
        // Resistance grows the further past the edge you pull: equal
        // extra pulls move the capsule less and less.
        val near = kotlin.math.abs(track.drag(0f,-60f))
        val mid = kotlin.math.abs(track.drag(0f,-120f))
        val far = kotlin.math.abs(track.drag(0f,-180f))
        assertTrue(mid > near && far > mid)
        assertTrue(mid - near < near)
        assertTrue(far - mid < mid - near)
    }

    @Test fun reversalUsesTotalDisplacement() {
        val start = 2f
        val history = listOf(-410f,-280f,-90f)
        assertEquals(listOf(0,1,2),history.map { track.nearest(track.drag(start,it)) })
    }

    @Test fun rtlMirrorsHitsAndMotion() {
        val rtl = TabTrack(600f,3,true)
        for (index in 0..2) {
            val slot = index.toFloat()
            for (i in 1..599 step 7) {
                assertEquals(track.grab(slot,i.toFloat()),rtl.grab(slot,600f-i))
                assertEquals(track.drag(slot,i-300f),rtl.drag(slot,300f-i),.0001f)
            }
        }
    }

    @Test fun dragIsIndependentOfDensity() {
        for (width in listOf(357f,650f,889f,1300f)) {
            val dock = TabTrack(width,3,false)
            assertEquals(1f,dock.drag(0f,width/3f),.001f)
            assertEquals(0f,dock.drag(2f,-2f*width/3f),.001f)
        }
    }

    // Only synthetic type labels. No connection data or user profiles.
    private fun row(kind: String) = JSONObject().put("type",kind)

    @Test fun utilitiesAndGroupsAreNotNodes() {
        val arr = JSONArray()
        for (type in listOf("direct","dns","block","selector","urltest","loadbalance")) arr.put(row(type))
        val root = JSONObject().put("outbounds",arr)
        assertTrue(Config.nodes(root).isEmpty())
        assertEquals(3,Config.summarize(root).groups)
        assertEquals(0,Config.summarize(root).nodes)
    }

    @Test fun summaryMatchesBothSectionsWithRepeatedNames() {
        val root = JSONObject().put("outbounds",JSONArray().put(row("a").put("tag","A")))
            .put("endpoints",JSONArray().put(row("b").put("tag","A")))
        val items = Config.nodes(root)
        assertEquals(Config.summarize(root).nodes,items.size)
        assertEquals(listOf(NodePreview("A","a",false),NodePreview("A","b",true)),items)
    }

    @Test fun displayNamesHaveLimitsAndFallbacks() {
        val rows = JSONArray().put(JSONObject()).put(row("a").put("tag"," \n\u202e "))
            .put(row("b").put("tag","X".repeat(400)))
        val items = Config.nodes(JSONObject().put("outbounds",rows))
        assertEquals("未命名节点 1",items.first().name)
        assertEquals(96,items.last().name.length)
    }
}
