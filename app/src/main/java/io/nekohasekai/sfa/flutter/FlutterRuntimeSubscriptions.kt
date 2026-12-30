package io.nekohasekai.sfa.flutter

import io.nekohasekai.sfa.backend.connections.ConnectionsViewModel
import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.backend.log.LogViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Owns the lifecycle of the runtime, proxy-group, connection and log streams
 * consumed by the Flutter UI.
 *
 * ViewModel visibility is kept in sync with the active Flutter event stream
 * and individual page subscriptions.
 */
internal class FlutterRuntimeSubscriptions(
    private val host: BoxHost,
    private val groupsViewModel: GroupsViewModel,
    private val connectionsViewModel: ConnectionsViewModel,
    private val logViewModel: LogViewModel,
    private val scope: CoroutineScope,
    private val emitEvent: (String, Map<String, Any?>) -> Unit,
) {
    private var statusJob: Job? = null
    private var groupsJob: Job? = null
    private var connectionsJob: Job? = null
    private var logsJob: Job? = null
    @Volatile private var connectionsVisible = false
    @Volatile private var logsVisible = false

    fun onListen() {
        statusJob?.cancel()
        groupsJob?.cancel()
        statusJob = scope.launch {
            host.serviceStatus.collect { status ->
                // GroupsViewModel only connects its command client once
                // it learns the service Started; without this the proxy
                // page stayed empty while running (.34 device report).
                groupsViewModel.updateServiceStatus(status)
                connectionsViewModel.updateServiceStatus(status)
                logViewModel.updateServiceStatus(status)
                emitEvent(
                    "runtime.status",
                    mapOf(
                        "status" to status.name,
                        "startedAtSeconds" to FlutterRuntimeInfo.startedAtSeconds(status),
                        "networkType" to FlutterRuntimeInfo.networkType(host),
                    ),
                )
            }
        }
        groupsJob = scope.launch {
            groupsViewModel.uiState.collect { state ->
                emitEvent(
                    "groups.snapshot",
                    FlutterWireFormat.groupsToWire(state.groups, state.isLoading),
                )
            }
        }
    }

    fun onCancel() {
        statusJob?.cancel()
        groupsJob?.cancel()
        statusJob = null
        groupsJob = null
        connectionsJob?.cancel()
        logsJob?.cancel()
        connectionsJob = null
        logsJob = null
        if (connectionsVisible) {
            connectionsVisible = false
            connectionsViewModel.setVisible(false)
        }
        if (logsVisible) {
            logsVisible = false
            logViewModel.setVisible(false)
        }
    }

    fun startConnections() {
        if (connectionsVisible && connectionsJob?.isActive == true) return
        connectionsViewModel.updateServiceStatus(host.serviceStatus.value)
        if (!connectionsVisible) {
            connectionsVisible = true
            connectionsViewModel.setVisible(true)
        }
        connectionsJob?.cancel()
        connectionsJob = scope.launch {
            connectionsViewModel.uiState.collect { state ->
                if (!connectionsVisible) return@collect
                emitEvent(
                    "connections.snapshot",
                    FlutterWireFormat.connectionsToWire(state.allConnections, state.isLoading),
                )
            }
        }
    }

    fun stopConnections() {
        connectionsJob?.cancel()
        connectionsJob = null
        if (connectionsVisible) {
            connectionsVisible = false
            connectionsViewModel.setVisible(false)
        }
    }

    fun connectionsSnapshot(): Map<String, Any?> {
        if (!connectionsVisible) return FlutterWireFormat.connectionsToWire(emptyMap(), false)
        val state = connectionsViewModel.uiState.value
        return FlutterWireFormat.connectionsToWire(state.allConnections, state.isLoading)
    }

    fun startLogs() {
        if (logsVisible && logsJob?.isActive == true) return
        logViewModel.updateServiceStatus(host.serviceStatus.value)
        if (!logsVisible) {
            logsVisible = true
            logViewModel.setVisible(true)
        }
        logsJob?.cancel()
        logsJob = scope.launch {
            logViewModel.uiState.collect { state ->
                if (!logsVisible) return@collect
                emitEvent(
                    "logs.snapshot",
                    FlutterWireFormat.logsToWire(state.logs, state.defaultLogLevel?.label),
                )
            }
        }
    }

    fun stopLogs() {
        logsJob?.cancel()
        logsJob = null
        if (logsVisible) {
            logsVisible = false
            logViewModel.setVisible(false)
        }
    }

    fun logsSnapshot(): Map<String, Any?> {
        if (!logsVisible) return FlutterWireFormat.logsToWire(emptyList(), null)
        val state = logViewModel.uiState.value
        val wire = FlutterWireFormat.logsToWire(state.logs, state.defaultLogLevel?.label)
        @Suppress("UNCHECKED_CAST")
        val kernel = wire["logs"] as List<Map<String, Any?>>
        return wire + ("logs" to (ClientLog.entries() + kernel).takeLast(io.nekohasekai.libbox.LOG_WINDOW))
    }

    fun clearLogs() {
        ClientLog.clear()
        logViewModel.requestClearLogs()
    }

    fun close() = onCancel()
}
