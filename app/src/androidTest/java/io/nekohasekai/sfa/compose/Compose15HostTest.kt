package io.nekohasekai.sfa.compose

import androidx.compose.runtime.mutableStateListOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * compose.15 node transport Host row: ws/httpupgrade/xhttp show Host as
 * its own row saving into headers.Host (other headers stay manual),
 * http keeps its kernel host list, grpc/quic have no Host concept.
 */
@RunWith(AndroidJUnit4::class)
class Compose15HostTest {

    @Test
    fun hostTransportsAreWsHttpHttpupgradeXhttp() {
        assertEquals(setOf("ws", "http", "httpupgrade", "xhttp"), hostTransportTypes)
        assertFalse("grpc" in hostTransportTypes)
        assertFalse("quic" in hostTransportTypes)
    }

    @Test
    fun extractPullsHostOutOfHeadersEditor() {
        val base = JSONObject(
            """{"transport":{"type":"ws","path":"/ws","headers":{"Host":"a.example.com","X-Test":"1"}}}""",
        )
        val values = mutableMapOf<String, String>()
        val headers = mutableMapOf<String, MutableList<Pair<String, String>>>(
            "transport.headers" to mutableStateListOf("Host" to "a.example.com", "X-Test" to "1"),
        )
        extractTransportHost(base, values, headers)
        assertEquals("a.example.com", values["transport.host_ui"])
        assertEquals(listOf("X-Test" to "1"), headers["transport.headers"]!!.toList())
    }

    @Test
    fun extractLegacyTransportHost() {
        val base = JSONObject(
            """{"transport":{"type":"httpupgrade","host":"legacy.example.com","path":"/"}}""",
        )
        val values = mutableMapOf<String, String>()
        val headers = mutableMapOf<String, MutableList<Pair<String, String>>>()
        extractTransportHost(base, values, headers)
        assertEquals("legacy.example.com", values["transport.host_ui"])
    }

    @Test
    fun applyWritesHeadersHostAndDropsLegacy() {
        val node = JSONObject(
            """{"transport":{"type":"ws","host":["old.example.com"],"headers":{"X-Test":"1"}}}""",
        )
        applyTransportHost(node, "ws", "new.example.com")
        val transport = node.getJSONObject("transport")
        assertFalse(transport.has("host"))
        assertEquals("new.example.com", transport.getJSONObject("headers").getString("Host"))
        assertEquals("1", transport.getJSONObject("headers").getString("X-Test"))
    }

    @Test
    fun applyBlankHostRemovesOnlyHost() {
        val node = JSONObject(
            """{"transport":{"type":"xhttp","headers":{"Host":"a.example.com","X-Test":"1"}}}""",
        )
        applyTransportHost(node, "xhttp", "  ")
        val hdrs = node.getJSONObject("transport").getJSONObject("headers")
        assertFalse(hdrs.has("Host"))
        assertTrue(hdrs.has("X-Test"))
    }

    @Test
    fun httpAndGrpcQuicUntouched() {
        val http = JSONObject(
            """{"transport":{"type":"http","host":["h.example.com"],"headers":{"X-Test":"1"}}}""",
        )
        applyTransportHost(http, "http", "ignored.example.com")
        assertEquals(
            "h.example.com",
            http.getJSONObject("transport").getJSONArray("host").getString(0),
        )
        assertFalse(http.getJSONObject("transport").getJSONObject("headers").has("Host"))
        val grpc = JSONObject("""{"transport":{"type":"grpc","service_name":"svc"}}""")
        applyTransportHost(grpc, "grpc", "ignored.example.com")
        assertFalse(grpc.getJSONObject("transport").has("headers"))
        // http extraction leaves the kernel host list alone.
        val values = mutableMapOf<String, String>()
        val headers = mutableMapOf<String, MutableList<Pair<String, String>>>(
            "transport.headers" to mutableStateListOf("Host" to "kept.example.com"),
        )
        extractTransportHost(http, values, headers)
        assertFalse(values.containsKey("transport.host_ui"))
        assertEquals(1, headers["transport.headers"]!!.size)
        assertTrue(JSONArray().length() == 0)
    }
}
