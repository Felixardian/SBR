package com.sbr.box.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * E8: closeHub must not hang waiters, a dead session must
 * reopen, and requests must time out instead of blocking
 * forever.
 */
class HubClientTest {

    /** Scriptable fake kernel transport. */
    private class FakeKernel {
        val openCount = AtomicInteger(0)
        val sent = ConcurrentLinkedQueue<Pair<Long, String>>()
        val closedSessions = ConcurrentLinkedQueue<Long>()
        private val receivers = mutableMapOf<Long, (String) -> Boolean>()

        /** Return false to refuse the send (dead session). */
        var sendGate: (session: Long, method: String) -> Boolean = { _, _ -> true }

        /** Return false to never respond to this method. */
        var respondGate: (session: Long, method: String) -> Boolean = { _, _ -> true }

        val client = HubClient(
            openSession = { onMessage ->
                val id = openCount.incrementAndGet().toLong()
                synchronized(receivers) { receivers[id] = onMessage }
                id
            },
            sendMessage = { session, message ->
                sent.add(session to message)
                val root = JSONObject(message)
                val method = root.optString("method")
                if (!sendGate(session, method)) {
                    false
                } else {
                    if (root.has("id") && respondGate(session, method)) {
                        val receiver = synchronized(receivers) { receivers[session] }
                        receiver?.invoke(
                            JSONObject()
                                .put("jsonrpc", "2.0")
                                .put("id", root.get("id"))
                                .put("result", JSONObject().put("ok", true))
                                .toString(),
                        )
                    }
                    true
                }
            },
            closeSession = { session -> closedSessions.add(session) },
            onEvent = { _, _ -> },
        )

        fun sentMethods(): List<String> = sent.map { JSONObject(it.second).optString("method") }
    }

    @Test
    fun closeCompletesPendingWaiters() {
        val kernel = FakeKernel()
        kernel.respondGate = { _, method -> method == "events.watch" }
        val pool = Executors.newSingleThreadExecutor()
        try {
            val future = pool.submit<Any?> {
                kernel.client.request("service.status", JSONObject())
            }
            // Wait until the request is actually in flight.
            val deadline = System.currentTimeMillis() + 5_000
            while (!kernel.sentMethods().contains("service.status")) {
                assertTrue(System.currentTimeMillis() < deadline)
                Thread.sleep(5)
            }
            kernel.client.close()
            try {
                future.get(5, TimeUnit.SECONDS)
                fail("waiter must fail on close, not hang or succeed")
            } catch (e: Exception) {
                assertTrue(
                    "cause names hub closed: ${e.cause}",
                    e.cause?.message?.contains("hub closed") == true,
                )
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun sendFailureReopensAndRetriesOnce() {
        val kernel = FakeKernel()
        // Session 1 dies after subscribing: its next send is
        // refused (message never accepted by the kernel).
        kernel.sendGate = { session, method ->
            !(session == 1L && method == "service.status")
        }
        val result = kernel.client.request("service.status", JSONObject()) as JSONObject
        assertTrue(result.optBoolean("ok"))
        assertEquals(2, kernel.openCount.get())
        assertEquals(
            listOf("events.watch", "service.status", "events.watch", "service.status"),
            kernel.sentMethods(),
        )
        assertTrue(kernel.closedSessions.contains(1L))
    }

    @Test
    fun requestTimesOutAndCancels() {
        val kernel = FakeKernel()
        kernel.respondGate = { _, method -> method == "events.watch" }
        try {
            kernel.client.request("service.urlTest", JSONObject(), timeoutMs = 200)
            fail("request must time out")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("timed out"))
        }
        assertTrue(kernel.sentMethods().contains("\$/cancel"))
    }

    @Test
    fun requestAfterCloseReopens() {
        val kernel = FakeKernel()
        kernel.client.request("core.version", JSONObject())
        kernel.client.close()
        val result = kernel.client.request("core.version", JSONObject()) as JSONObject
        assertTrue(result.optBoolean("ok"))
        assertEquals(2, kernel.openCount.get())
    }

    @Test
    fun invalidationFailsOtherWaitersOnDeadSession() {
        val kernel = FakeKernel()
        // service.status on session 1 never responds;
        // service.groups send on session 1 is refused, which
        // invalidates the session and must fail the status
        // waiter instead of leaving it hanging.
        kernel.respondGate = { session, method ->
            !(session == 1L && method == "service.status")
        }
        kernel.sendGate = { session, method ->
            !(session == 1L && method == "service.groups")
        }
        val pool = Executors.newSingleThreadExecutor()
        try {
            val status = pool.submit<Any?> {
                kernel.client.request("service.status", JSONObject())
            }
            val deadline = System.currentTimeMillis() + 5_000
            while (!kernel.sentMethods().contains("service.status")) {
                assertTrue(System.currentTimeMillis() < deadline)
                Thread.sleep(5)
            }
            val groups = kernel.client.request("service.groups", JSONObject()) as JSONObject
            assertTrue(groups.optBoolean("ok"))
            try {
                status.get(5, TimeUnit.SECONDS)
                fail("waiter on dead session must fail")
            } catch (e: Exception) {
                assertTrue(
                    "cause names session gone: ${e.cause}",
                    e.cause?.message?.contains("session is gone") == true,
                )
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
