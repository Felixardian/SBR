package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.14 module converter: Surge .sgmodule / Loon .plugin /
 * Quantumult X text and native .sbrmd all land in the kernel module
 * document, with per-line unsupported reporting instead of whole-module
 * failure, arguments defaults, and user policy mapping.
 */
@RunWith(AndroidJUnit4::class)
class Compose14ConvertTest {

    private fun JSONObject.array(vararg path: String): JSONArray {
        var current: JSONObject = this
        path.dropLast(1).forEach { current = current.optJSONObject(it)!! }
        return current.optJSONArray(path.last())!!
    }

    @Test
    fun surgeModuleConverts() {
        val result = convertModuleText(
            """
            #!name=Surge 测试模块
            #!desc=转换测试
            #!author=Tester
            #!arguments=host:example.com,token

            [General]
            bypass-system = true

            [Rule]
            DOMAIN-SUFFIX,{{{host}}},ProxyGroup
            DOMAIN,ads.example.com,REJECT
            GEOIP,CN,DIRECT

            [URL Rewrite]
            ^https://{{{host}}}/old https://{{{host}}}/new 302
            ^https://ads.example.com/ - reject

            [Header Rewrite]
            ^https://api.example.com/ header-del X-Track
            ^https://api.example.com/ request-header-add X-Token abc

            [Body Rewrite]
            ^https://api.example.com/ http-response-replace-regex "ad":true "ad":false
            ^https://api.example.com/jq http-response-jq '.data |= map(select(.ad != true))'

            [Map Local]
            ^https://api.example.com/mock data="{\"code\":0}" status-code=201 header="Content-Type: application/json" header="X-Mock: 1"

            [Script]
            api脚本 = type=http-response,pattern=^https://api.example.com/,requires-body=1,script-path=scripts/api.js,argument={{{token}}},timeout=10
            定时脚本 = type=cron,cronexp="0 8 * * *",script-path=https://example.com/cron.js
            dns脚本 = type=dns,script-path=https://example.com/dns.js

            [Panel]
            状态面板 = script-name=定时脚本,title=状态,content=正常,style=good,update-interval=60

            [MITM]
            hostname = %APPEND% *.example.com, -ads.example.com
            """.trimIndent(),
            fallbackName = "回退名",
            sourceUrl = "https://example.com/modules/test.sgmodule",
            knownOutbounds = setOf("节点选择"),
        )
        assertEquals("Surge", result.formatName)
        assertEquals(2, result.counts["rules"])
        assertEquals(2, result.counts["url_rewrite"])
        assertEquals(2, result.counts["header_rewrite"])
        assertEquals(2, result.counts["body_rewrite"])
        assertEquals(1, result.counts["map_local"])
        assertEquals(2, result.counts["scripts"])
        assertEquals(1, result.counts["panels"])
        assertEquals(2, result.counts["mitm_hosts"])
        assertTrue(result.needsMitm)
        assertTrue(result.needsRewrite)
        assertTrue(result.needsScripts)
        assertEquals(listOf("ProxyGroup"), result.unmappedPolicies)

        val sbrmd = result.sbrmd
        assertEquals("sbr-module", sbrmd.optString("format"))
        assertEquals("Surge 测试模块", sbrmd.optString("name"))
        assertTrue(sbrmd.optString("description").contains("转换测试"))
        assertTrue(sbrmd.optString("description").contains("author: Tester"))

        val rule = sbrmd.array("route", "rules").getJSONObject(0)
        assertEquals("example.com", rule.optJSONArray("domain_suffix")?.optString(0))
        assertEquals("ProxyGroup", rule.optString("outbound"))

        val urlRewrite = sbrmd.array("http_rewrite", "url_rewrite")
        assertEquals("302", urlRewrite.getJSONObject(0).optString("action"))
        assertEquals("https://example.com/new", urlRewrite.getJSONObject(0).optString("replacement"))
        assertEquals("reject", urlRewrite.getJSONObject(1).optString("action"))

        val headerRewrite = sbrmd.array("http_rewrite", "header_rewrite")
        // No phase prefix defaults to response.
        assertEquals("response", headerRewrite.getJSONObject(0).optString("phase"))
        assertEquals("delete", headerRewrite.getJSONObject(0).optString("operation"))
        assertEquals("request", headerRewrite.getJSONObject(1).optString("phase"))
        assertEquals("abc", headerRewrite.getJSONObject(1).optString("value"))

        val bodyRewrite = sbrmd.array("http_rewrite", "body_rewrite")
        assertEquals("response", bodyRewrite.getJSONObject(0).optString("phase"))
        assertTrue(bodyRewrite.getJSONObject(1).optString("jq").contains("select"))

        val mapLocal = sbrmd.array("http_rewrite", "map_local").getJSONObject(0)
        assertEquals(201, mapLocal.optInt("status"))
        assertEquals("{\"code\":0}", mapLocal.optString("data"))
        assertEquals(2, mapLocal.optJSONArray("headers")!!.length())

        val httpScript = sbrmd.array("scripts", "http").getJSONObject(0)
        assertEquals("api脚本", httpScript.optString("name"))
        assertEquals(
            "https://example.com/modules/scripts/api.js",
            httpScript.optString("script_path"),
        )
        assertTrue(httpScript.optBoolean("requires_body"))
        assertEquals(10000L, httpScript.optLong("timeout_ms"))
        val cronScript = sbrmd.array("scripts", "cron").getJSONObject(0)
        assertEquals("0 8 * * *", cronScript.optString("cron"))

        val panel = sbrmd.array("panels").getJSONObject(0)
        assertEquals("good", panel.optString("style"))
        assertEquals("定时脚本", panel.optString("script"))
        assertEquals(60, panel.optInt("update_interval"))

        val hosts = sbrmd.array("mitm", "hosts")
        assertEquals("*.example.com", hosts.optString(0))
        assertEquals("-ads.example.com", hosts.optString(1))

        assertTrue(result.unsupported.any { it.contains("General") })
        assertTrue(result.unsupported.any { it.contains("GEOIP") })
        assertTrue(result.unsupported.any { it.contains("dns") })
        assertTrue(result.unsupported.any { it.contains("token") })
        assertTrue(result.warnings.any { it.contains("默认值") })
        assertTrue(result.warnings.any { it.contains("notification") })
    }

    @Test
    fun loonPluginConverts() {
        val result = convertModuleText(
            """
            #!name=Loon 测试插件
            #!desc=Loon 转换

            [Rule]
            DOMAIN-SUFFIX,loon.example.com,DIRECT
            IP-CIDR,1.2.3.0/24,Proxy,no-resolve

            [Rewrite]
            ^https://loon.example.com/old https://loon.example.com/new 307
            ^https://ads.loon.example.com/ reject-200
            ^https://api.loon.example.com/ request-header-add X-Token abc
            ^https://api.loon.example.com/ response-body-replace-regex "ad":true "ad":false
            ^https://api.loon.example.com/ response-body-json-del data.ad

            [Script]
            http-response ^https://api.loon.example.com/ script-path=https://example.com/loon.js,requires-body=true,timeout=5,tag=Loon脚本,argument=foo=bar
            cron "0 8 * * *" script-path=https://example.com/cron.js,tag=定时
            generic script-path=https://example.com/panel.js,tag=面板脚本

            [MitM]
            hostname = api.loon.example.com, *.loon.example.com
            """.trimIndent(),
            fallbackName = "回退名",
            sourceUrl = "https://example.com/loon.plugin",
            knownOutbounds = emptySet(),
        )
        assertEquals("Loon", result.formatName)
        assertEquals(2, result.counts["rules"])
        assertEquals(2, result.counts["url_rewrite"])
        assertEquals(1, result.counts["header_rewrite"])
        assertEquals(1, result.counts["body_rewrite"])
        assertEquals(3, result.counts["scripts"])
        assertEquals(2, result.counts["mitm_hosts"])
        assertEquals(listOf("Proxy"), result.unmappedPolicies)
        assertTrue(result.unsupported.any { it.contains("JSON") })

        val sbrmd = result.sbrmd
        assertEquals("Loon 测试插件", sbrmd.optString("name"))
        val urlRewrite = sbrmd.array("http_rewrite", "url_rewrite")
        assertEquals("307", urlRewrite.getJSONObject(0).optString("action"))
        assertEquals("reject-200", urlRewrite.getJSONObject(1).optString("action"))
        val header = sbrmd.array("http_rewrite", "header_rewrite").getJSONObject(0)
        assertEquals("request", header.optString("phase"))
        assertEquals("X-Token", header.optString("header"))
        val httpScript = sbrmd.array("scripts", "http").getJSONObject(0)
        assertEquals("Loon脚本", httpScript.optString("name"))
        assertEquals("foo=bar", httpScript.optString("argument"))
        assertEquals(5000L, httpScript.optLong("timeout_ms"))
        assertEquals("定时", sbrmd.array("scripts", "cron").getJSONObject(0).optString("name"))
        assertEquals("面板脚本", sbrmd.array("scripts", "generic").getJSONObject(0).optString("name"))
    }

    @Test
    fun quantumultXConverts() {
        val result = convertModuleText(
            """
            [rewrite_local]
            ^https://qx.example.com/old url 302 https://qx.example.com/new
            ^https://ads.qx.example.com/ url reject-img
            ^https://api.qx.example.com/ url request-header-add User-Agent: QX Agent
            ^https://api.qx.example.com/data url script-response-body https://example.com/qx.js
            ^https://api.qx.example.com/echo url echo-response https://example.com/echo.json

            [filter_local]
            host-suffix, qx.example.com, direct
            geoip, cn, direct
            final, Proxy

            [task_local]
            30 7 * * * https://example.com/task.js, tag=签到, enabled=true

            [mitm]
            hostname = api.qx.example.com
            """.trimIndent(),
            fallbackName = "QX 回退名",
            sourceUrl = null,
            knownOutbounds = emptySet(),
        )
        assertEquals("Quantumult X", result.formatName)
        assertEquals(2, result.counts["rules"])
        assertEquals(2, result.counts["url_rewrite"])
        assertEquals(1, result.counts["header_rewrite"])
        assertEquals(2, result.counts["scripts"])
        assertEquals(1, result.counts["mitm_hosts"])
        assertEquals(listOf("Proxy"), result.unmappedPolicies)
        assertTrue(result.unsupported.any { it.contains("echo-response") })
        assertTrue(result.unsupported.any { it.contains("geoip") })

        val sbrmd = result.sbrmd
        assertEquals("QX 回退名", sbrmd.optString("name"))
        val urlRewrite = sbrmd.array("http_rewrite", "url_rewrite")
        assertEquals("302", urlRewrite.getJSONObject(0).optString("action"))
        assertEquals("reject-tinygif", urlRewrite.getJSONObject(1).optString("action"))
        val header = sbrmd.array("http_rewrite", "header_rewrite").getJSONObject(0)
        assertEquals("User-Agent", header.optString("header"))
        assertEquals("QX Agent", header.optString("value"))
        val httpScript = sbrmd.array("scripts", "http").getJSONObject(0)
        assertEquals("response", httpScript.optString("phase"))
        assertTrue(httpScript.optBoolean("requires_body"))
        val cron = sbrmd.array("scripts", "cron").getJSONObject(0)
        assertEquals("签到", cron.optString("name"))
        assertEquals("30 7 * * *", cron.optString("cron"))
        val rules = sbrmd.array("route", "rules")
        assertEquals("direct", rules.getJSONObject(0).optString("outbound"))
        assertEquals("Proxy", rules.getJSONObject(1).optString("outbound"))
    }

    @Test
    fun policyMapReplacesOutbounds() {
        val result = convertModuleText(
            """
            [Rule]
            DOMAIN-SUFFIX,a.example.com,Proxy
            DOMAIN-SUFFIX,b.example.com,Other
            DOMAIN-SUFFIX,c.example.com,Keep
            """.trimIndent(),
            fallbackName = "m",
            sourceUrl = null,
            knownOutbounds = setOf("Keep"),
            policyMap = mapOf("Proxy" to "REJECT", "Other" to "DIRECT"),
        )
        val rules = result.sbrmd.array("route", "rules")
        assertEquals("reject", rules.getJSONObject(0).optString("action"))
        assertFalse(rules.getJSONObject(0).has("outbound"))
        assertEquals("direct", rules.getJSONObject(1).optString("outbound"))
        assertEquals("Keep", rules.getJSONObject(2).optString("outbound"))
        assertTrue(result.unmappedPolicies.isEmpty())
        assertFalse(result.needsMitm)
        assertFalse(result.needsRewrite)
        assertFalse(result.needsScripts)
    }

    @Test
    fun sbrmdPassthrough() {
        val result = convertModuleText(
            """
            {"format":"sbr-module","version":1,"name":"原生模块",
             "route":{"rules":[{"domain_suffix":["example.com"],"action":"route","outbound":"Proxy"}]},
             "mitm":{"hosts":["api.example.com"]},
             "http_rewrite":{"url_rewrite":[{"name":"u","pattern":"^https://example.com/","action":"302","replacement":"https://example.net/"}]},
             "scripts":{"generic":[{"name":"g","script_path":"https://example.com/g.js"}]},
             "panels":[{"name":"p","title":"面板"}]}
            """.trimIndent(),
            fallbackName = "回退名",
            sourceUrl = null,
            knownOutbounds = emptySet(),
        )
        assertEquals(".sbrmd", result.formatName)
        assertEquals("原生模块", result.sbrmd.optString("name"))
        assertEquals(1, result.counts["rules"])
        assertEquals(1, result.counts["url_rewrite"])
        assertEquals(1, result.counts["scripts"])
        assertEquals(1, result.counts["panels"])
        assertEquals(1, result.counts["mitm_hosts"])
        assertEquals(listOf("Proxy"), result.unmappedPolicies)
        assertTrue(result.needsMitm)
        assertTrue(result.needsRewrite)
        assertTrue(result.needsScripts)
        assertTrue(result.unsupported.isEmpty())
    }

    @Test
    fun legacyBbmdNormalizedToSbrModule() {
        val legacy = """{"format":"b-box-module","version":1,"name":"旧模块","mitm":{"hosts":["api.example.com"]}}"""
        val result = convertModuleText(legacy, "回退名", null, emptySet())
        assertEquals(".bbmd", result.formatName)
        assertEquals("sbr-module", result.sbrmd.optString("format"))
        assertEquals("旧模块", result.sbrmd.optString("name"))
        val saved = convertModuleContent(legacy, "")
        assertTrue(saved.contains("\"format\": \"sbr-module\""))
        assertFalse(saved.contains("b-box-module"))
    }

    @Test
    fun nothingConvertibleThrows() {
        try {
            convertModuleText("[General]\nbypass-system = true", "m", null, emptySet())
            fail("expected no-convertible-content error")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message!!.contains("没有可转换"))
            assertTrue(error.message!!.contains("General"))
        }
        try {
            convertModuleText("  ", "m", null, emptySet())
            fail("expected empty error")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message!!.contains("为空"))
        }
    }
}
