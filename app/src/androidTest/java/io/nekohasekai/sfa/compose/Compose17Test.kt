package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.17: the MitM page showed host count 0 while an enabled module
 * contributed 2 hosts, because it only read experimental.mitm.hosts.
 * Module hosts must aggregate (enabled modules only, deduplicated).
 */
@RunWith(AndroidJUnit4::class)
class Compose17Test {

    private fun module(name: String, enabled: Boolean, hosts: List<String>): JSONObject {
        val sbrmd = JSONObject()
            .put("format", "sbr-module").put("version", 1).put("name", name)
            .put("mitm", JSONObject().put("hosts", org.json.JSONArray(hosts)))
        return JSONObject().put("name", name).put("enabled", enabled)
            .put("content", sbrmd.toString())
    }

    @Test
    fun moduleHostsAggregateEnabledOnly() {
        val root = JSONObject().put(
            "experimental", JSONObject()
                .put("mitm", JSONObject().put("enabled", true)
                    .put("hosts", org.json.JSONArray(listOf("manual.example.com"))))
                .put("modules", org.json.JSONArray(listOf(
                    module("Youtube (Music) Enhance", true,
                        listOf("*.googlevideo.com", "youtubei.googleapis.com")),
                    module("disabled", false, listOf("off.example.com")),
                    module("dup", true, listOf("*.googlevideo.com")),
                ))),
        )
        val config = ConfigInfo(root = root)
        assertEquals(listOf("manual.example.com"), manualMitmHosts(config))
        assertEquals(
            listOf("*.googlevideo.com", "youtubei.googleapis.com"),
            moduleMitmHosts(config),
        )
        assertEquals(
            3,
            (manualMitmHosts(config) + moduleMitmHosts(config)).distinct().size,
        )
        val groups = moduleMitmHostsByModule(config)
        assertEquals(
            listOf("Youtube (Music) Enhance", "dup"),
            groups.map { it.first },
        )
        assertEquals(listOf("*.googlevideo.com", "youtubei.googleapis.com"), groups[0].second)
    }

    @Test
    fun argumentOverrideReconvert() {
        val source = """
            #!name=参数测试
            #!arguments=屏蔽按钮:true, 语言:zh-Hans

            [Rule]
            DOMAIN-SUFFIX,{{{语言}}}.example.com,DIRECT
        """.trimIndent()
        val defaults = convertModuleText(source, "参数测试", null, emptySet())
        assertEquals("true", defaults.arguments["屏蔽按钮"])
        assertEquals("zh-Hans", defaults.arguments["语言"])
        val changed = convertModuleText(
            source, "参数测试", null, emptySet(),
            argumentOverrides = mapOf("屏蔽按钮" to "false", "语言" to "en"),
        )
        val rule = changed.sbrmd.optJSONObject("route")!!
            .optJSONArray("rules")!!.getJSONObject(0)
        assertEquals(
            "en.example.com",
            rule.optJSONArray("domain_suffix")?.optString(0),
        )
    }

    @Test
    fun noModulesNoHosts() {
        val config = ConfigInfo(root = JSONObject())
        assertEquals(emptyList<String>(), manualMitmHosts(config))
        assertEquals(emptyList<String>(), moduleMitmHosts(config))
    }
}
