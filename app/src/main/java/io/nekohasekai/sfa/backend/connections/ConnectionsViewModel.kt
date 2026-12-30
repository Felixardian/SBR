package io.nekohasekai.sfa.backend.connections

import androidx.lifecycle.viewModelScope
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.backend.base.BaseViewModel
import io.nekohasekai.sfa.backend.model.Connection
import io.nekohasekai.sfa.bg.CoreStateMirror
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.utils.AppLifecycleObserver
import io.nekohasekai.sfa.utils.CommandClient
import io.nekohasekai.sfa.utils.RemoteControlManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

data class ConnectionsUiState(
    val allConnections: Map<String, Connection> = emptyMap(),
    val isLoading: Boolean = false,
)

class ConnectionsViewModel :
    BaseViewModel<ConnectionsUiState>(),
    CommandClient.Handler {
    private val commandClient = CommandClient(
        viewModelScope,
        CommandClient.ConnectionType.Connections,
        this,
    )

    private val _serviceStatus = MutableStateFlow(Status.Stopped)
    val serviceStatus = _serviceStatus.asStateFlow()
    private var lastServiceStatus: Status = Status.Stopped

    private val _visibleCount = MutableStateFlow(0)

    private val connectionsStore = ConnectionStore()
    private val connectionsLock = Any()

    override fun createInitialState() = ConnectionsUiState()

    init {
        viewModelScope.launch {
            // Nested combines keep the typed overloads (the
            // six-flow vararg form loses value types), as in
            // LogViewModel.
            val remoteState = combine(
                RemoteControlManager.remoteServer,
                RemoteControlManager.isConnected,
                CoreStateMirror.dashboard,
            ) { remoteServer, remoteConnected, dashboard ->
                Triple(remoteServer?.id, remoteConnected, dashboard?.generation)
            }
            combine(
                AppLifecycleObserver.isForeground,
                AppLifecycleObserver.isScreenOn,
                _visibleCount,
                _serviceStatus,
                remoteState,
            ) { foreground, screenOn, visibleCount, status, remote ->
                val (remoteServerId, remoteConnected, dashboardGeneration) = remote
                val serviceReady = if (remoteServerId != null) remoteConnected else status == Status.Started
                SessionTarget(
                    connect = foreground && screenOn && visibleCount > 0 && serviceReady,
                    remoteServerId = remoteServerId,
                    // Reload swaps the running config without a
                    // status transition; the dashboard generation
                    // (as in LogViewModel) renews the subscription
                    // so connections resubscribe against the new
                    // core session instead of polling a dead one.
                    localDashboardGeneration =
                        if (remoteServerId == null) dashboardGeneration else null,
                )
            }.distinctUntilChanged().collect { target ->
                if (target.connect) {
                    updateState { copy(isLoading = true) }
                    commandClient.connect()
                } else {
                    commandClient.disconnect()
                }
            }
        }
    }

    private data class SessionTarget(
        val connect: Boolean,
        val remoteServerId: Long?,
        val localDashboardGeneration: Long?,
    )

    fun setVisible(visible: Boolean) {
        _visibleCount.value = (_visibleCount.value + if (visible) 1 else -1).coerceAtLeast(0)
        if (_visibleCount.value == 0) clearConnections()
    }

    override fun onCleared() {
        super.onCleared()
        commandClient.disconnect()
    }

    private fun handleServiceStatusChange(status: Status) {
        if (RemoteControlManager.remoteServer.value != null) {
            return
        }
        if (status != Status.Started) {
            clearConnections()
        }
    }

    fun updateServiceStatus(status: Status) {
        if (status == lastServiceStatus) return
        lastServiceStatus = status
        viewModelScope.launch {
            _serviceStatus.emit(status)
            handleServiceStatusChange(status)
        }
    }

    override fun onDisconnected() {
        clearConnections()
    }

    private fun clearConnections() = synchronized(connectionsLock) {
        val snapshot = connectionsStore.clear()
        updateState { copy(allConnections = snapshot, isLoading = false) }
    }

    // CommandClient invokes this on the native stream thread. Apply before returning
    // so batches and disconnects cannot overtake queued conversion jobs.
    override fun writeConnectionEvents(events: ConnectionEvents) = synchronized(connectionsLock) {
        if (_visibleCount.value == 0) return@synchronized
        val iterator = events.iterator()
        val updates = sequence {
            while (iterator.hasNext()) {
                val event = iterator.next()
                val type = when (event.type.toLong()) {
                    Libbox.ConnectionEventNew -> ConnectionStore.Type.NEW
                    Libbox.ConnectionEventUpdate -> ConnectionStore.Type.UPDATE
                    Libbox.ConnectionEventClosed -> ConnectionStore.Type.CLOSED
                    else -> continue
                }
                yield(ConnectionStore.Event(type, event.id,
                    if (type == ConnectionStore.Type.UPDATE) null else event.connection?.let(Connection::from),
                    event.uplinkDelta, event.downlinkDelta, event.closedAt))
            }
        }
        val snapshot = connectionsStore.apply(events.reset, updates, System.currentTimeMillis())
        updateState { copy(allConnections = snapshot, isLoading = false) }
    }
}
