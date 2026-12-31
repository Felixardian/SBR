package io.nekohasekai.sfa.bg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardRulesTest {
    private val config = """{
        "route":{"rules":[
            {"domain_suffix":["example.org"],"outbound":"Direct","unrelated":"private-field"},
            {"type":"logical","mode":"and","rules":[{"clash_mode":"Rule"},{"port":443}],"action":"reject"}
        ]},"other":{"value":"omit-me"}
    }"""

    @Test fun onlyEffectiveRouteFieldsAndNestedConditions() {
        val first = DashboardRules.snapshot(config, 0, 1)
        assertEquals(2, first.getInt("total"))
        assertEquals(1, first.getJSONArray("entries").length())
        assertTrue(first.toString().contains("example.org"))
        assertFalse(first.toString().contains("private-field"))
        assertFalse(first.toString().contains("omit-me"))
        val second = DashboardRules.snapshot(config, 1, 128).getJSONArray("entries").getString(0)
        assertTrue(second.contains("clash_mode=Rule"))
        assertTrue(second.contains("port=443"))
        assertTrue(second.contains("action=reject"))
    }

    @Test fun emptyAndSummaryPagesAreBounded() {
        assertEquals(0, DashboardRules.snapshot("{}", 0, 128).getInt("total"))
        val summary = DashboardRules.snapshot(config, 0, 0)
        assertEquals(2, summary.getInt("total"))
        assertEquals(0, summary.getJSONArray("entries").length())
        assertEquals(0, DashboardRules.snapshot(config, Int.MAX_VALUE, 128).getJSONArray("entries").length())
        assertTrue(runCatching { DashboardRules.snapshot(config, 0, 129) }.isFailure)
    }
}
