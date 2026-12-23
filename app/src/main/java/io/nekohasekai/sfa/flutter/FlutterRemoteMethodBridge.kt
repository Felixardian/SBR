package io.nekohasekai.sfa.flutter

import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns remote-control MethodChannel actions and their event subscription lifecycle. */
internal class FlutterRemoteMethodBridge(
    private val remoteControl: FlutterRemoteControl,
    private val scope: CoroutineScope,
    private val emitEvent: (String, Map<String, Any?>) -> Unit,
) {
    private var remoteJob: Job? = null

    fun handleMethodCall(call: MethodCall, result: MethodChannel.Result): Boolean {
        when (call.method) {
            "remote.snapshot" -> scope.launch {
                runCatching { withContext(Dispatchers.IO) { remoteControl.snapshot() } }
                    .onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_snapshot_failed", error.message ?: "Unable to read remote servers", null)
                    } }
            }
            "remote.start" -> {
                remoteJob?.cancel()
                remoteJob = remoteControl.observe(scope) { payload -> emitEvent("remote.snapshot", payload) }
                result.success(true)
            }
            "remote.stop" -> { remoteJob?.cancel(); remoteJob = null; result.success(true) }
            "remote.save" -> scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        remoteControl.save(
                            id = call.argument<Number>("id")?.toLong() ?: 0L,
                            name = call.argument<String>("name")?.trim().orEmpty(),
                            url = call.argument<String>("url")?.trim().orEmpty(),
                            secret = call.argument<String>("secret"),
                            clearSecret = call.argument<Boolean>("clearSecret") == true,
                        )
                    }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_save_failed", error.message ?: "Unable to save remote server", null)
                    } }
            }
            "remote.delete" -> scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        remoteControl.delete(
                            requireNotNull(call.argument<Number>("id")) { "Remote server ID is required" }.toLong(),
                        )
                    }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_delete_failed", error.message ?: "Unable to delete remote server", null)
                    } }
            }
            "remote.connect" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("id")) { "Remote server ID is required" }.toLong()
                    remoteControl.connect(id)
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_connect_failed", error.message ?: "Unable to connect to remote server", null)
                    } }
            }
            "remote.restore" -> scope.launch {
                runCatching {
                    val token = requireNotNull(call.argument<String>("undoToken")) { "Undo token is required" }
                    withContext(Dispatchers.IO) { remoteControl.restore(token) }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_restore_failed", error.message ?: "Unable to restore remote server", null)
                    } }
            }
            "remote.disconnect" -> {
                remoteControl.disconnect()
                scope.launch {
                    runCatching { remoteControl.snapshot() }
                        .onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                        .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                            result.error("remote_disconnect_failed", error.message ?: "Unable to disconnect", null)
                        } }
                }
            }
            else -> return false
        }
        return true
    }

    fun close() {
        remoteJob?.cancel()
        remoteJob = null
        remoteControl.close()
    }
}
