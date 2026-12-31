package com.sbr.nativeapp

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Native13Test {
    @Test fun prettyPreservesOrderAndUrls() {
        val raw = """{"z":"https:\/\/example.com/a","a":1.50,"list":[1,{"b":true}],"empty":{},"arr":[]}"""
        val out = prettyJson(raw)
        assertTrue(out.indexOf("\"z\"") < out.indexOf("\"a\""))
        assertTrue(out.contains("\"https://example.com/a\""))
        assertFalse(out.contains("\\/"))
        assertTrue(out.contains("1.50"))
        assertTrue(out.contains("\"empty\": {}"))
        assertTrue(out.contains("\"arr\": []"))
        // Idempotent and still the same document.
        assertEquals(out, prettyJson(out))
        assertEquals(JSONObject(raw).toString(), JSONObject(out).toString())
    }

    @Test fun prettyRejectsBrokenInput() {
        assertTrue(runCatching { prettyJson("{\"a\":}") }.isFailure)
        assertTrue(runCatching { prettyJson("{\"a\":1} extra") }.isFailure)
        assertTrue(runCatching { prettyJson("{\"a\":\"unterminated}") }.isFailure)
    }

    @Test fun fieldProblems() {
        val port = NodeField("server_port", "端口", ValueKind.PORT)
        assertNull(port.problem("443", true))
        assertNotNull(port.problem("0", true))
        assertNotNull(port.problem("70000", true))
        assertNotNull(port.problem("abc", true))
        assertEquals("必填", port.problem("", true))
        assertNull(port.problem("", false))
        val obj = NodeField("transport", "传输层", ValueKind.OBJECT)
        assertNull(obj.problem("{\"type\":\"ws\"}", false))
        assertNotNull(obj.problem("[]", false))
    }

    @Test fun choicesAndUnknownFieldsSurvive() {
        val spec = NodeSchemas.outbounds.first { it.type == "shadowsocks" }
        assertTrue(spec.fields.first { it.key == "method" }.choices.contains("aes-256-gcm"))
        val original = JSONObject("""{"type":"shadowsocks","tag":"n","server":"example.com",
            "server_port":443,"method":"aes-256-gcm","password":"x","custom_future":{"keep":1}}""")
        val out = spec.applyEdits(original, mapOf("method" to "chacha20-ietf-poly1305"), true)
        assertEquals("chacha20-ietf-poly1305", out.getString("method"))
        assertEquals(1, out.getJSONObject("custom_future").getInt("keep"))
    }
}
