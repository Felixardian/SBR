package com.sbr.box.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/**
 * JSON-RPC hub client state machine (E8), split from
 * [SingBoxNative] so it is unit-testable without the native
 * library: the transport (open/send/close) is injected.
 *
 * Lifecycle rules:
 * - [close] completes every pending waiter exceptionally
 *   instead of clearing the map and hanging them forever,
 *   and an in-flight request racing the close fails rather
 *   than reopening a session behind the closer's back
 *   (generation check).
 * - A send refused by the kernel means the session is gone
 *   and the message was never accepted: the session is
 *   invalidated, other waiters on it are failed, and the
 *   request retries once on a fresh session (re-subscribing
 *   to events first). Previously the dead session id was
 *   kept forever and every later request failed.
 * - Every request waits with a timeout; on expiry the
 *   pending entry is removed, a best-effort `$/cancel` is
 *   sent, and the caller gets an explicit error instead of
 *   blocking forever on a wedged kernel operation.
 */
internal class HubClient(
    private val openSession: (onMessage: (String) -> Boolean) -> Long,
    private val sendMessage: (session: Long, message: String) -> Boolean,
    private val closeSession: (session: Long) -> Unit,
    private val onEvent: (topic: String, params: JSONObject) -> Unit,
    private val onSessionError: (message: String) -> Unit = {},
    private val defaultTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    private class Pending(val generation: Long, val future: CompletableFuture<Any?>)

    private val lock = Any()
    private val nextId = AtomicLong(0)
    private val pending = ConcurrentHashMap<Long, Pending>()

    private fun register(id: Long, gen: Long, future: CompletableFuture<Any?>) {
        synchronized(lock) {
            check(gen == generation && session != 0L) { "hub session is gone" }
            check(pending.size < MAX_PENDING) { "hub request capacity exhausted" }
            pending[id] = Pending(gen, future)
        }
    }

    // Guarded by lock.
    private var session: Long = 0
    private var generation: Long = 0
    private var ready: CompletableFuture<Unit>? = null

    fun request(method: String, params: JSONObject, timeoutMs: Long = defaultTimeoutMs): Any? {
        var attempt = 0
        while (true) {
            attempt++
            val (opened, gen) = ensureSession()
            val id = nextId.incrementAndGet()
            val future = CompletableFuture<Any?>()
            register(id, gen, future)
            val message = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id)
                .put("method", method)
                .put("params", params)
                .toString()
            if (!sendMessage(opened, message)) {
                pending.remove(id)
                // Never accepted by the kernel, so retrying
                // on a fresh session cannot duplicate the
                // operation. Only retry when we were the one
                // to invalidate: an explicit close() racing
                // us must fail the request, not reopen.
                if (attempt == 1 && invalidate(opened, gen)) {
                    continue
                }
                throw IllegalStateException("hub session is gone (method $method)")
            }
            return awaitResponse(opened, id, future, method, timeoutMs)
        }
    }

    private fun awaitResponse(
        opened: Long,
        id: Long,
        future: CompletableFuture<Any?>,
        method: String,
        timeoutMs: Long,
    ): Any? {
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            pending.remove(id)
            sendCancel(opened, id)
            throw IllegalStateException(
                "hub method $method timed out after ${timeoutMs}ms",
                e,
            )
        } catch (e: ExecutionException) {
            throw (e.cause as? IllegalStateException) ?: IllegalStateException(e.cause)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            pending.remove(id)
            sendCancel(opened, id)
            throw IllegalStateException("interrupted waiting for hub method $method", e)
        }
    }

    private fun sendCancel(opened: Long, id: Long) {
        // Best-effort: the kernel drops the late response.
        runCatching {
            sendMessage(
                opened,
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("method", "\$/cancel")
                    .put("params", JSONObject().put("id", id))
                    .toString(),
            )
        }
    }

    /**
     * The live session + its generation, opening and
     * subscribing first when needed. Concurrent callers
     * wait for the subscription so no log/mode/select push
     * is missed; a failed subscription invalidates the
     * session so the next call reopens cleanly.
     */
    private fun ensureSession(): Pair<Long, Long> {
        while (true) {
            var subscribe: Triple<Long, Long, CompletableFuture<Unit>>? = null
            var waitFor: CompletableFuture<Unit>? = null
            var existing: Pair<Long, Long>? = null
            synchronized(lock) {
                if (session == 0L) {
                    val opened = openSession { message -> handleMessage(message) }
                    check(opened != 0L) { "failed to open hub session" }
                    session = opened
                    generation++
                    val readyFuture = CompletableFuture<Unit>()
                    ready = readyFuture
                    subscribe = Triple(opened, generation, readyFuture)
                } else if (ready?.isDone == true && ready?.isCompletedExceptionally != true) {
                    existing = session to generation
                } else {
                    waitFor = ready
                }
            }
            existing?.let { return it }
            subscribe?.let { (opened, gen, readyFuture) ->
                try {
                    requestOn(
                        opened,
                        gen,
                        "events.watch",
                        JSONObject().put(
                            "topics",
                            JSONArray(listOf("log", "clash_mode", "select")),
                        ),
                        SUBSCRIBE_TIMEOUT_MS,
                    )
                    readyFuture.complete(Unit)
                    return opened to gen
                } catch (e: Exception) {
                    readyFuture.completeExceptionally(e)
                    invalidate(opened, gen)
                    throw e
                }
            }
            // Another thread is subscribing; wait for it, then
            // re-check (it may have failed and invalidated).
            try {
                waitFor?.get(SUBSCRIBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (e: Exception) {
                // Fall through to the loop: session state decides.
            }
        }
    }

    /** One request on an already-open session (subscription). */
    private fun requestOn(
        opened: Long,
        gen: Long,
        method: String,
        params: JSONObject,
        timeoutMs: Long,
    ): Any? {
        val id = nextId.incrementAndGet()
        val future = CompletableFuture<Any?>()
        register(id, gen, future)
        val message = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", method)
            .put("params", params)
            .toString()
        if (!sendMessage(opened, message)) {
            pending.remove(id)
            throw IllegalStateException("hub session is gone (method $method)")
        }
        return awaitResponse(opened, id, future, method, timeoutMs)
    }

    /**
     * Drop [opened] if it is still the current session,
     * failing its other waiters (their responses can never
     * arrive) and closing it kernel-side. Returns false
     * when someone else already closed/invalidated it.
     */
    private fun invalidate(opened: Long, gen: Long): Boolean {
        synchronized(lock) {
            if (session != opened || generation != gen) return false
            session = 0
            ready = null
        }
        failPending(gen, IllegalStateException("hub session is gone"))
        runCatching { closeSession(opened) }
        return true
    }

    private fun failPending(gen: Long?, error: IllegalStateException) {
        for ((id, entry) in pending) {
            if (gen == null || entry.generation == gen) {
                if (pending.remove(id, entry)) {
                    entry.future.completeExceptionally(error)
                }
            }
        }
    }

    /** Close the session, failing every waiter (E8). */
    fun close() {
        val opened: Long
        synchronized(lock) {
            opened = session
            session = 0
            generation++
            ready = null
        }
        failPending(null, IllegalStateException("hub closed"))
        if (opened != 0L) {
            runCatching { closeSession(opened) }
        }
    }

    private fun handleMessage(message: String): Boolean {
        runCatching {
            val root = JSONObject(message)
            val method = root.optString("method")
            if (method.startsWith("events.")) {
                onEvent(
                    method.removePrefix("events."),
                    root.optJSONObject("params") ?: JSONObject(),
                )
                return true
            }
            if (!root.has("id") || root.isNull("id")) {
                // Session-level refusal (parse error, duplicate
                // id, oversized): no request to complete.
                onSessionError(message)
                return true
            }
            val id = root.optLong("id")
            val entry = pending.remove(id) ?: return true
            val error = root.optJSONObject("error")
            if (error != null) {
                entry.future.completeExceptionally(
                    IllegalStateException(
                        error.optString("message", "sing-box hub error"),
                    ),
                )
            } else {
                entry.future.complete(
                    if (root.has("result")) root.get("result") else null,
                )
            }
        }.onFailure { onSessionError("hub message handling failed: $it") }
        return true
    }

    companion object {
        private const val MAX_PENDING = 256
        /**
         * Generous bound for the slowest legitimate calls
         * (start/reload with provider/rule-set fetches,
         * urltest probes, WARP registration); snapshot calls
         * normally return in milliseconds. The point is a
         * bound, not a tight deadline (E8).
         */
        const val DEFAULT_TIMEOUT_MS: Long = 180_000
        private const val SUBSCRIBE_TIMEOUT_MS: Long = 10_000
    }
}
