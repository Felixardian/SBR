package io.nekohasekai.libbox

import android.os.ParcelFileDescriptor
import android.util.Log
import io.nekohasekai.sfa.aidl.IService
import org.json.JSONObject
import java.io.FileInputStream
import java.util.concurrent.CopyOnWriteArrayList

/**
 * UI-process side of the core IPC channel (process separation
 * batch 1). [ServiceConnection] publishes the bound [IService]
 * here; kernel operations from the UI go through [execute]
 * instead of touching RustCore/CommandServer statics, which
 * live in the :core process after the manifest flip.
 *
 * All calls block on Binder + pipe IO: callers must already be
 * off the main thread (poller/IO threads, as with the old
 * direct native calls).
 */
object CoreIpcClient {
    private const val TAG = "CoreIpcClient"

    @Volatile
    private var service: IService? = null

    private val eventListeners = CopyOnWriteArrayList<(JSONObject) -> Unit>()

    val isBound: Boolean get() = service != null

    /** Identity of the currently bound core, for stale-reply checks. */
    val boundService: Any? get() = service

    fun publish(binder: IService?) {
        service = binder
    }

    /** Clear only if [binder] is the currently published one. */
    fun unpublish(binder: IService?) {
        if (service === binder) service = null
    }

    fun addEventListener(listener: (JSONObject) -> Unit) {
        eventListeners.addIfAbsent(listener)
    }

    fun removeEventListener(listener: (JSONObject) -> Unit) {
        eventListeners.remove(listener)
    }

    /** Forwarded by ServiceConnection's IServiceCallback. */
    fun dispatchEvent(eventJson: String) {
        val event = runCatching { JSONObject(eventJson) }.getOrNull() ?: return
        eventListeners.forEach { listener ->
            runCatching { listener(event) }
                .onFailure { Log.w(TAG, "event listener failed", it) }
        }
    }

    /**
     * Run one op in the core process and return its result
     * (JSONObject/JSONArray/String/Number/Boolean or null).
     * Throws IllegalStateException with the core-side message
     * on failure, mirroring the old direct-call exceptions.
     */
    fun execute(op: String, params: JSONObject = JSONObject()): Any? {
        val binder = service
            ?: throw IllegalStateException("service is not started")
        val request = JSONObject(params.toString()).put("op", op)
        val reply: ParcelFileDescriptor = try {
            binder.execute(request.toString())
        } catch (error: Exception) {
            throw IllegalStateException(error.message ?: "core ipc failed", error)
        }
        val text = reply.use { pfd ->
            FileInputStream(pfd.fileDescriptor).bufferedReader(Charsets.UTF_8).readText()
        }
        val envelope = JSONObject(text)
        if (!envelope.optBoolean("ok", false)) {
            throw IllegalStateException(
                envelope.optString("error").ifEmpty { "core ipc op failed: $op" },
            )
        }
        val result = envelope.opt("result")
        return if (result == JSONObject.NULL) null else result
    }

    fun executeObject(op: String, params: JSONObject = JSONObject()): JSONObject =
        execute(op, params) as? JSONObject
            ?: throw IllegalStateException("core ipc op $op returned no object")
}
