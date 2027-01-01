package io.nekohasekai.sfa.utils

import io.nekohasekai.sfa.flutter.projectRemoteSnapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteControlErrorTest {
    @Test
    fun `unknown hub method reads as kernel without remote control`() {
        val message = classifyRemoteError("unknown method: remote.connect", "")
        assertTrue(message.contains("当前内核不支持远程控制"))
        assertTrue(message.contains("remote.connect"))
    }

    @Test
    fun `auth tls and unreachable are distinguished`() {
        assertTrue(
            classifyRemoteError("grpc unauthenticated", "").contains("鉴权失败"),
        )
        assertTrue(
            classifyRemoteError("tls handshake failure: bad certificate", "")
                .contains("TLS"),
        )
        assertTrue(
            classifyRemoteError("dial tcp: connection refused", "")
                .contains("不可达"),
        )
    }

    @Test
    fun `secret is stripped from error text`() {
        val message = classifyRemoteError("rejected secret hunter2secret", "hunter2secret")
        assertFalse(message.contains("hunter2secret"))
        assertTrue(message.contains("***"))
    }

    @Test
    fun `projection drops secrets and bounds logs and connections`() {
        val snapshot = JSONObject()
            .put("version", "1.15.0")
            .put("secret", "must-not-leak")
            .put(
                "logs",
                org.json.JSONArray().apply {
                    repeat(150) { put(JSONObject().put("level", "info").put("message", "line $it")) }
                },
            )
            .put(
                "connections",
                org.json.JSONArray().apply {
                    repeat(250) { put(JSONObject().put("id", "conn-$it")) }
                },
            )
            .put(
                "groups",
                org.json.JSONArray().put(
                    JSONObject()
                        .put("tag", "proxy")
                        .put("selected", "node-a")
                        .put(
                            "items",
                            org.json.JSONArray().put(
                                JSONObject().put("tag", "node-a").put("urlTestDelay", 42),
                            ),
                        ),
                ),
            )

        val projected = projectRemoteSnapshot(snapshot)

        assertFalse(projected.containsKey("secret"))
        assertEquals("1.15.0", projected["version"])
        val logs = projected["logs"] as List<*>
        assertEquals(100, logs.size)
        assertEquals(150, projected["logsTotal"])
        // The tail is kept, not the head.
        assertEquals("line 149", (logs.last() as Map<*, *>)["message"])
        val connections = projected["connections"] as List<*>
        assertEquals(200, connections.size)
        assertEquals(250, projected["connectionsTotal"])
        val groups = projected["groups"] as List<*>
        val items = (groups.single() as Map<*, *>)["items"] as List<*>
        assertEquals(42, (items.single() as Map<*, *>)["urlTestDelay"])
    }
}
