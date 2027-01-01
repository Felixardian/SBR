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

    /**
     * Run one snapshot-returning remote action off the main
     * thread and deliver its result/error on it. Error messages
     * are already classified user-readable text (auth / TLS /
     * unreachable / kernel unsupported) from RemoteControlManager.
     */
    private fun action(
        result: MethodChannel.Result,
        errorCode: String,
        fallbackMessage: String,
        block: suspend () -> Map<String, Any?>,
    ) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { block() } }
                .onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }
                .onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error(errorCode, error.message ?: fallbackMessage, null)
                    }
                }
        }
    }

    fun handleMethodCall(call: MethodCall, result: MethodChannel.Result): Boolean {
        when (call.method) {
            "remote.snapshot" -> action(
                result, "remote_snapshot_failed", "Unable to read remote servers",
            ) { remoteControl.snapshot() }
            "remote.start" -> {
                remoteJob?.cancel()
                remoteJob = remoteControl.observe(scope) { payload -> emitEvent("remote.snapshot", payload) }
                result.success(true)
            }
            "remote.stop" -> { remoteJob?.cancel(); remoteJob = null; result.success(true) }
            "remote.save" -> action(
                result, "remote_save_failed", "Unable to save remote server",
            ) {
                remoteControl.save(
                    id = call.argument<Number>("id")?.toLong() ?: 0L,
                    name = call.argument<String>("name")?.trim().orEmpty(),
                    url = call.argument<String>("url")?.trim().orEmpty(),
                    secret = call.argument<String>("secret"),
                    clearSecret = call.argument<Boolean>("clearSecret") == true,
                )
            }
            "remote.delete" -> action(
                result, "remote_delete_failed", "Unable to delete remote server",
            ) {
                remoteControl.delete(
                    requireNotNull(call.argument<Number>("id")) { "Remote server ID is required" }.toLong(),
                )
            }
            "remote.connect" -> action(
                result, "remote_connect_failed", "Unable to connect to remote server",
            ) {
                val id = requireNotNull(call.argument<Number>("id")) { "Remote server ID is required" }.toLong()
                remoteControl.connect(id)
            }
            "remote.restore" -> action(
                result, "remote_restore_failed", "Unable to restore remote server",
            ) {
                val token = requireNotNull(call.argument<String>("undoToken")) { "Undo token is required" }
                remoteControl.restore(token)
            }
            "remote.disconnect" -> action(
                result, "remote_disconnect_failed", "Unable to disconnect",
            ) { remoteControl.disconnect() }
            "remote.refreshSnapshot" -> action(
                result, "remote_refresh_failed", "Unable to refresh remote state",
            ) { remoteControl.refreshSnapshot() }
            "remote.select" -> action(
                result, "remote_select_failed", "Unable to select remote outbound",
            ) {
                remoteControl.selectOutbound(
                    requireNotNull(call.argument<String>("group")) { "Group is required" },
                    requireNotNull(call.argument<String>("outbound")) { "Outbound is required" },
                )
            }
            "remote.urltest" -> action(
                result, "remote_urltest_failed", "Unable to run remote URL test",
            ) {
                remoteControl.urlTest(
                    requireNotNull(call.argument<String>("group")) { "Group is required" },
                )
            }
            "remote.setMode" -> action(
                result, "remote_set_mode_failed", "Unable to set remote mode",
            ) {
                remoteControl.setMode(
                    requireNotNull(call.argument<String>("mode")) { "Mode is required" },
                )
            }
            "remote.closeConnection" -> action(
                result, "remote_close_connection_failed", "Unable to close remote connection",
            ) {
                remoteControl.closeConnection(
                    requireNotNull(call.argument<String>("id")) { "Connection ID is required" },
                )
            }
            "remote.closeAllConnections" -> action(
                result, "remote_close_all_failed", "Unable to close remote connections",
            ) { remoteControl.closeAllConnections() }
            "remote.clearLogs" -> action(
                result, "remote_clear_logs_failed", "Unable to clear remote logs",
            ) { remoteControl.clearLogs() }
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
