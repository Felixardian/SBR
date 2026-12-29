package io.nekohasekai.libbox

import android.os.ParcelFileDescriptor
import android.util.Log
import io.nekohasekai.sfa.aidl.IService
import org.json.JSONObject
import java.io.FileInputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * UI-process side of the core IPC channel (process separation
 * batch 1). [ServiceConnection] publishes the bound [IService]
 * here; kernel operations from the UI go through [execute]
 * instead of touching RustCore/CommandServer statics, which
 * live in the :core process after the manifest flip.
 *
 * All calls block on Binder + pipe IO: callers must already be
 * off the main thread (poller/IO threads, as with the old
 * direct native calls). The blocking IO itself runs on a
 * bounded pool with a per-op timeout (see [CoreIpcTimeouts]):
 * a hung core releases the caller with
 * [CoreIpcTimeoutException] instead of wedging a poller/IO
 * thread forever, and hung workers cannot grow without bound.
 */
object CoreIpcClient {
    private const val TAG = "CoreIpcClient"

    // A widget, tile and activity can bind the same remote concurrently.
    // Unbinding the newest consumer must not disconnect the remaining ones.
    private data class Binding(val owner: Any, val service: IService)
    private val bindings = mutableListOf<Binding>()
    @Volatile private var current: Binding? = null

    private val eventListeners = CopyOnWriteArrayList<(JSONObject) -> Unit>()

    val isBound: Boolean get() = current != null

    /** A fresh token even on a rebind to the same Android proxy. */
    val boundService: Any? get() = current

    @Synchronized
    internal fun publish(owner: Any, binder: IService): Boolean {
        val changed = current?.service?.asBinder() !== binder.asBinder()
        if (changed) bindings.clear()
        bindings.removeAll { it.owner === owner }
        current = Binding(owner, binder).also { bindings.add(it) }
        return changed
    }

    @Synchronized
    internal fun unpublish(owner: Any, died: Boolean = false): Boolean {
        if (bindings.none { it.owner === owner }) return false
        if (died) bindings.clear() else bindings.removeAll { it.owner === owner }
        // Restoring a surviving owner must never revive its old refresh
        // token (A -> B -> A) while an earlier reply is still in flight.
        if (died || current?.owner === owner) current = bindings.lastOrNull()?.copy()
        return true
    }

    @Synchronized
    internal fun isPublished(owner: Any): Boolean = bindings.any { it.owner === owner }

    internal fun isEventSource(owner: Any): Boolean = current?.owner === owner

    fun addEventListener(listener: (JSONObject) -> Unit) {
        eventListeners.addIfAbsent(listener)
    }

    fun removeEventListener(listener: (JSONObject) -> Unit) {
        eventListeners.remove(listener)
    }

    /** Forwarded by ServiceConnection's IServiceCallback. */
    internal fun dispatchEvent(event: JSONObject) {
        eventListeners.forEach { listener ->
            runCatching { listener(event) }
                .onFailure { Log.w(TAG, "event listener failed", it) }
        }
    }

    // Bounded so hung core ops occupy slots instead of
    // spawning threads without limit; see BoundedCallRunner.
    private val runner = BoundedCallRunner(
        maxThreads = 12,
        queueCapacity = 64,
        threadName = "core-ipc-call",
    )

    /**
     * Run one op in the core process and return its result
     * (JSONObject/JSONArray/String/Number/Boolean or null).
     * Throws IllegalStateException with the core-side message
     * on failure, mirroring the old direct-call exceptions, or
     * [CoreIpcTimeoutException] when the core does not answer
     * within the op's timeout tier. A timeout does not
     * unpublish the binder or otherwise disturb a session that
     * has since reconnected: it only releases this caller.
     */
    fun execute(op: String, params: JSONObject = JSONObject()): Any? {
        val binding = current
            ?: throw IllegalStateException("service is not started")
        val request = JSONObject(params.toString()).put("op", op)
        // The reply pipe is the worker's blocking point once
        // the transact returns; closing it on timeout is what
        // actually frees a worker stuck in readText. If the
        // timeout fires before the pipe exists, the abandoned
        // flag makes the worker close it the moment it appears.
        val replyRef = AtomicReference<ParcelFileDescriptor?>(null)
        val abandoned = AtomicBoolean(false)
        return runner.run(
            op = op,
            timeoutMs = CoreIpcTimeouts.timeoutMs(op),
            onTimeout = {
                abandoned.set(true)
                runCatching { replyRef.get()?.close() }
                // runCatching: unit tests run against the android
                // Log stub, which throws when not mocked.
                runCatching {
                    Log.w(TAG, "core ipc op $op timed out; caller released")
                }
            },
        ) {
            val reply: ParcelFileDescriptor = try {
                binding.service.execute(request.toString())
            } catch (error: Exception) {
                if (error.message == "core IPC reply capacity exhausted") throw SnapshotBusy()
                throw IllegalStateException(error.message ?: "core ipc failed", error)
            }
            replyRef.set(reply)
            if (abandoned.get()) {
                runCatching { reply.close() }
            }
            val text = reply.use { pfd ->
                FileInputStream(pfd.fileDescriptor).bufferedReader(Charsets.UTF_8).readText()
            }
            check(current?.service?.asBinder() === binding.service.asBinder()) {
                "core process changed during IPC"
            }
            val envelope = JSONObject(text)
            if (!envelope.optBoolean("ok", false)) {
                if (envelope.optBoolean("busy")) throw SnapshotBusy()
                throw IllegalStateException(
                    envelope.optString("error").ifEmpty { "core ipc op failed: $op" },
                )
            }
            val result = envelope.opt("result")
            if (result == JSONObject.NULL) null else result
        }
    }

    fun executeObject(op: String, params: JSONObject = JSONObject()): JSONObject =
        execute(op, params) as? JSONObject
            ?: throw IllegalStateException("core ipc op $op returned no object")
}
