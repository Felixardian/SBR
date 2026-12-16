package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.16: Surge writes the transport sub-condition as PROTOCOL,UDP
 * (Clash: NETWORK,UDP). The user's YouTube module lines must convert to
 * logical-and + network:["udp"] instead of being skipped.
 */
@RunWith(AndroidJUnit4::class)
class Compose16ProtocolTest {

    private fun convert(ruleLines: String): ModuleConversion = convertModuleText(
        "#!name=YouTube去广告\n\n[Rule]\n$ruleLines",
        fallbackName = "YouTube去广告",
        sourceUrl = "https://example.com/youtube.sgmodule",
        knownOutbounds = emptySet(),
    )

    private fun ModuleConversion.rules(): JSONArray =
        sbrmd.optJSONObject("route")!!.optJSONArray("rules")!!

    @Test
    fun youtubeModuleAndProtocolUdpConverts() {
        val result = convert(
            """
            AND,((DOMAIN-SUFFIX,googlevideo.com), (PROTOCOL,UDP)),REJECT
            AND,((DOMAIN,youtubei.googleapis.com), (PROTOCOL,UDP)),REJECT
            """.trimIndent(),
        )
        assertTrue(result.unsupported.toString(), result.unsupported.isEmpty())
        assertEquals(2, result.counts["rules"])
        val first = result.rules().getJSONObject(0)
        assertEquals("logical", first.optString("type"))
        assertEquals("and", first.optString("mode"))
        assertEquals("reject", first.optString("action"))
        assertFalse(first.has("outbound"))
        val firstChildren = first.optJSONArray("rules")!!
        assertEquals(
            "googlevideo.com",
            firstChildren.getJSONObject(0).optJSONArray("domain_suffix")?.optString(0),
        )
        assertEquals("udp", firstChildren.getJSONObject(1).optJSONArray("network")?.optString(0))

        val second = result.rules().getJSONObject(1)
        assertEquals("and", second.optString("mode"))
        assertEquals("reject", second.optString("action"))
        val secondChildren = second.optJSONArray("rules")!!
        assertEquals(
            "youtubei.googleapis.com",
            secondChildren.getJSONObject(0).optJSONArray("domain")?.optString(0),
        )
        assertEquals("udp", secondChildren.getJSONObject(1).optJSONArray("network")?.optString(0))
    }

    @Test
    fun protocolCaseAndTopLevelAndSniffed() {
        val result = convert(
            """
            AND,((DOMAIN-SUFFIX,example.com),(protocol,udp)),DIRECT
            PROTOCOL,TCP,DIRECT
            PROTOCOL,HTTP,DIRECT
            AND,((DOMAIN,a.example.com),(PROTOCOL,QUIC)),REJECT
            """.trimIndent(),
        )
        assertTrue(result.unsupported.toString(), result.unsupported.isEmpty())
        assertEquals(4, result.counts["rules"])
        val rules = result.rules()
        assertEquals(
            "udp",
            rules.getJSONObject(0).optJSONArray("rules")!!
                .getJSONObject(1).optJSONArray("network")?.optString(0),
        )
        assertEquals("tcp", rules.getJSONObject(1).optJSONArray("network")?.optString(0))
        assertEquals("http", rules.getJSONObject(2).optJSONArray("protocol")?.optString(0))
        assertEquals(
            "quic",
            rules.getJSONObject(3).optJSONArray("rules")!!
                .getJSONObject(1).optJSONArray("protocol")?.optString(0),
        )
    }

    @Test
    fun invalidProtocolValueReported() {
        // Sole rule invalid: conversion fails naming PROTOCOL and the
        // bad value instead of silently producing an empty module.
        val error = runCatching {
            convert("AND,((DOMAIN,a.example.com),(PROTOCOL,FOO)),REJECT")
        }.exceptionOrNull()
        assertTrue(error?.message.orEmpty(), error?.message?.contains("PROTOCOL") == true)
        assertTrue(error?.message?.contains("FOO") == true)
    }
}
