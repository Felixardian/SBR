package io.nekohasekai.sfa.flutter

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ProfileOverviewTest {
    @Test fun nestedModesAndCountsDoNotRetainEditorContent() {
        val root = JSONObject("""{"route":{"rules":[{"clash_mode":"Test"},{"clash_mode":"Test"}]},
            "dns":{"rules":[{"clash_mode":"Other"}]},"ntp":{},"services":[{},{}],"unrelated":"omit-me"}""")
        val data = ProfileOverview.from(root, "r1", mapOf("rules" to 2))
        assertEquals(listOf("Rule", "Test", "Other"), data["modes"])
        val stats = data["stats"] as Map<*, *>
        assertEquals(2, stats["rules"])
        assertEquals(2, stats["services"])
        assertEquals(1, stats["ntp"])
        assertFalse("content" in data || "formatted" in data || data.toString().contains("omit-me"))
    }
}
