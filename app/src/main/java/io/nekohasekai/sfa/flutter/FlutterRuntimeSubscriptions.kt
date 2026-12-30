package io.nekohasekai.sfa.flutter

import io.nekohasekai.sfa.backend.connections.ConnectionsViewModel
import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.backend.log.LogViewModel
import kotlinx.coroutines.CoroutineScope
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.Dispatchers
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
    private val scope: CoroutineScope,
    private val emitEvent: (String, Map<String, Any?>) -> Unit,
) {
    private var statusJob: Job? = null
    private var groupsJob: Job? = null
    private var connectionsJob: Job? = null
    private var logsJob: Job? = null
    private val connections = PageModel(ConnectionsViewModel::class.java)
    private val logs = PageModel(LogViewModel::class.java)

    fun onListen() {
        statusJob?.cancel()
        groupsJob?.cancel()
        statusJob = scope.launch {
            host.serviceStatus.collect { status ->
                // GroupsViewModel only connects its command client once
                // it learns the service Started; without this the proxy
                // page stayed empty while running (.34 device report).
                groupsViewModel.updateServiceStatus(status)
                connections.current?.updateServiceStatus(status)
                logs.current?.updateServiceStatus(status)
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
        stopConnections()
        stopLogs()
    }

    fun startConnections() {
        if (connectionsJob?.isActive == true) return
        val model = connections.acquire()
        model.updateServiceStatus(host.serviceStatus.value)
        if (connectionsJob == null) model.setVisible(true)
        connectionsJob?.cancel()
        connectionsJob = scope.launch {
            model.uiState.collect { state ->
                if (connections.current !== model) return@collect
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
        connections.current?.setVisible(false)
        connections.release()
    }

    fun connectionsSnapshot(): Map<String, Any?> {
        val state = connections.current?.uiState?.value ?: return FlutterWireFormat.connectionsToWire(emptyMap(), false)
        return FlutterWireFormat.connectionsToWire(state.allConnections, state.isLoading)
    }

    fun startLogs() {
        if (logsJob?.isActive == true) return
        val model = logs.acquire()
        model.updateServiceStatus(host.serviceStatus.value)
        if (logsJob == null) model.setVisible(true)
        logsJob?.cancel()
        logsJob = scope.launch {
            model.uiState.collect { state ->
                if (logs.current !== model) return@collect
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
        logs.current?.setVisible(false)
        logs.release()
    }

    fun logsSnapshot(): Map<String, Any?> {
        val state = logs.current?.uiState?.value ?: return FlutterWireFormat.logsToWire(emptyList(), null)
        val wire = FlutterWireFormat.logsToWire(state.logs, state.defaultLogLevel?.label)
        @Suppress("UNCHECKED_CAST")
        val kernel = wire["logs"] as List<Map<String, Any?>>
        return wire + ("logs" to (ClientLog.entries() + kernel).takeLast(io.nekohasekai.libbox.LOG_WINDOW))
    }

    fun clearLogs() {
        ClientLog.clear()
        val viewer = logs.current
        if (viewer != null) {
            viewer.requestClearLogs()
        } else {
            // Clearing while paused must not create a new stream.
            scope.launch(Dispatchers.IO) { runCatching { CommandTarget.standaloneClient().clearLogs() } }
        }
    }

    fun close() = onCancel()
}
