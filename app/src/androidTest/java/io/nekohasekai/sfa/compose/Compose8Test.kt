package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.8 regressions: sgmodule test module converts to .sbrmd JSON
 * the kernel accepts; unsupported content names the offending lines;
 * save errors keep their concrete cause.
 */
@RunWith(AndroidJUnit4::class)
class Compose8Test {
    @Test
    fun sgmoduleTestModuleConverts() {
        val converted = convertModuleContent(
            """
            #!name=测试模块
            #!desc=SBR 模块测试：example.com 走直连
            #!author=SBR

            [Rule]
            DOMAIN-SUFFIX,example.com,DIRECT
            """.trimIndent(),
            "",
        )
        val module = JSONObject(converted)
        assertEquals("sbr-module", module.optString("format"))
        assertEquals(1, module.optInt("version"))
        assertEquals("测试模块", module.optString("name"))
        val rule = module.optJSONObject("route")!!.optJSONArray("rules")!!.getJSONObject(0)
        assertEquals("example.com", rule.optJSONArray("domain_suffix")?.optString(0))
        assertEquals("direct", rule.optString("outbound"))
    }

    @Test
    fun sgmoduleMitmHostsConvert() {
        val converted = convertModuleContent(
            "[MITM]\nhostname = %APPEND% *.example.com, api.example.com\n[Rule]\nDOMAIN,api.example.com,REJECT",
            "m",
        )
        val hosts = JSONObject(converted).optJSONObject("mitm")!!.optJSONArray("hosts")!!
        assertEquals(2, hosts.length())
        assertEquals("*.example.com", hosts.optString(0))
    }

    @Test
    fun scriptSectionConverts() {
        // compose.14: [Script] converts instead of being rejected.
        val converted = convertModuleContent(
            "[Script]\nfoo = type=http-request,pattern=^https://x,script-path=https://x.js", "m")
        val http = JSONObject(converted).optJSONObject("scripts")!!.optJSONArray("http")!!
        assertEquals(1, http.length())
        assertEquals("foo", http.getJSONObject(0).optString("name"))
    }

    @Test
    fun sbrmdPassthroughAndEmptyRejected() {
        val sbrmd = """{"format":"sbr-module","version":1,"name":"x"}"""
        assertEquals(sbrmd, convertModuleContent(sbrmd, ""))
        try {
            convertModuleContent("  ", "")
            fail("expected empty error")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message!!.contains("为空"))
        }
    }

    @Test
    fun friendlyErrorKeepsCause() {
        val message = friendlyError(
            IllegalStateException("outbound not found: direct"), "保存失败",
        )
        assertTrue(message.contains("保存失败"))
        assertTrue(message.contains("outbound not found: direct"))
    }
}
