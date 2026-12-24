package io.nekohasekai.sfa.flutter

import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

/**
 * Runtime commands exposed to Flutter: service lifecycle, proxy-group
 * selection, and connection/log subscriptions.
 *
 * Stream collection and ViewModel visibility remain owned by
 * [FlutterRuntimeSubscriptions]; this bridge preserves the existing channel
 * methods and their synchronous/asynchronous completion behavior.
 */
internal class FlutterRuntimeMethodBridge(
    private val host: BoxHost,
    private val groupsViewModel: GroupsViewModel,
    private val subscriptions: FlutterRuntimeSubscriptions,
    private val scope: CoroutineScope,
) {
    fun handleMethodCall(call: MethodCall, result: MethodChannel.Result): Boolean {
        when (call.method) {
            "service.start" -> {
                host.startService()
                result.success(true)
            }
            "service.stop" -> {
                host.stopService()
                result.success(true)
            }
            "groups.select" -> scope.launch {
                runCatching {
                    val group = requireNotNull(call.argument<String>("group")) { "Proxy group is required" }
                    val outbound = requireNotNull(call.argument<String>("outbound")) { "Outbound is required" }
                    FlutterWireFormat.validateGroupSelection(groupsViewModel.uiState.value.groups, group, outbound)
                    withContext(Dispatchers.IO) {
                        CommandTarget.standaloneClient().selectOutbound(group, outbound)
                    }
                }.onSuccess {
                    withContext(Dispatchers.Main.immediate) { result.success(true) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("group_select_failed", error.message ?: "Unable to select outbound", null)
                    }
                }
            }
            "mode.set" -> scope.launch {
                runCatching {
                    val mode = requireNotNull(call.argument<String>("mode")) { "Mode is required" }
                    require(mode.isNotBlank()) { "Mode is required" }
                    withContext(Dispatchers.IO) {
                        CommandTarget.standaloneClient().setClashMode(mode)
                    }
                }.onSuccess {
                    withContext(Dispatchers.Main.immediate) { result.success(true) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("mode_set_failed", error.message ?: "Unable to set mode", null)
                    }
                }
            }
            "groups.urlTest" -> scope.launch {
                runCatching {
                    val group = requireNotNull(call.argument<String>("group")) { "Proxy group is required" }
                    require(group.isNotBlank()) { "Proxy group is required" }
                    // The runtime group list is authoritative; testing a
                    // stale tag would silently probe nothing in the kernel.
                    check(groupsViewModel.uiState.value.groups.any { it.tag == group }) {
                        "Proxy group no longer exists; refresh and retry"
                    }
                    withContext(Dispatchers.IO) {
                        // Blocking in the kernel until probes finish;
                        // delays land in the groups snapshot stream.
                        CommandTarget.standaloneClient().urlTest(group)
                    }
                }.onSuccess {
                    withContext(Dispatchers.Main.immediate) { result.success(true) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("group_url_test_failed", error.message ?: "Unable to test proxy group", null)
                    }
                }
            }
            "connections.start" -> {
                subscriptions.startConnections()
                result.success(true)
            }
            "connections.stop" -> {
                subscriptions.stopConnections()
                result.success(true)
            }
            "connections.snapshot" -> result.success(subscriptions.connectionsSnapshot())
            "logs.start" -> {
                subscriptions.startLogs()
                result.success(true)
            }
            "logs.stop" -> {
                subscriptions.stopLogs()
                result.success(true)
            }
            "logs.snapshot" -> result.success(subscriptions.logsSnapshot())
            "logs.crashReports" -> result.success(ClientLog.crashReports(host))
            "logs.clear" -> {
                subscriptions.clearLogs()
                result.success(true)
            }
            else -> return false
        }
        return true
    }
}
