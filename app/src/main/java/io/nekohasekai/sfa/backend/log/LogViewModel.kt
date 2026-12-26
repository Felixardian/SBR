package io.nekohasekai.sfa.backend.log

import androidx.lifecycle.viewModelScope
import io.nekohasekai.libbox.LogEntry
import io.nekohasekai.sfa.backend.base.BaseViewModel
import io.nekohasekai.sfa.bg.CoreStateMirror
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.utils.AppLifecycleObserver
import io.nekohasekai.sfa.utils.CommandClient
import io.nekohasekai.sfa.utils.CommandTarget
import io.nekohasekai.sfa.utils.RemoteControlManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LogViewModel :
    BaseViewModel<LogUiState>(),
    CommandClient.Handler {
    private val buffer = LogBuffer()
    override fun createInitialState() = LogUiState()

    private val commandClient =
        CommandClient(
            scope = viewModelScope,
            connectionType = CommandClient.ConnectionType.Log,
            handler = this,
        )
    private val serviceStatusFlow = MutableStateFlow(Status.Stopped)
    private val visibleFlow = MutableStateFlow(false)

    fun setVisible(visible: Boolean) { visibleFlow.value = visible }

    init {
        viewModelScope.launch {
            // Keep each combine within the typed overloads. The six-flow
            // vararg overload exposes Array<Any?> and loses the flow value types.
            val remoteState = combine(
                AppLifecycleObserver.isForeground,
                RemoteControlManager.remoteServer,
                RemoteControlManager.isConnected,
            ) { foreground, remoteServer, remoteConnected ->
                Triple(foreground, remoteServer, remoteConnected)
            }
            val localState = combine(
                serviceStatusFlow,
                visibleFlow,
                CoreStateMirror.dashboard,
            ) { status, visible, config ->
                Triple(status, visible, config)
            }
            combine(remoteState, localState) { remote, local ->
                val (foreground, remoteServer, remoteConnected) = remote
                val (status, visible, config) = local
                SessionTarget(
                    connect = visible && foreground &&
                        if (remoteServer != null) remoteConnected else status == Status.Started && config != null,
                    remoteServerId = remoteServer?.id,
                    // libbox reports the default level when subscribing. Reloading
                    // a local configuration must renew that subscription as well.
                    localConfig = if (remoteServer == null) config else null,
                )
            }.distinctUntilChanged().collect { target ->
                if (target.connect) {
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
        val localConfig: CoreStateMirror.DashboardSnapshot?,
    )

    fun updateServiceStatus(status: Status) { serviceStatusFlow.value = status }

    override fun setDefaultLogLevel(level: Int) {
        // The level the core reports is the config log.level; the log
        // stream itself carries every level, so filter here instead of
        // showing trace for a config that never asked for it.
        val configured = LogLevel.from(level)
        viewModelScope.launch(Dispatchers.Main) {
            buffer.retainMaxPriority(configured.priority)
            updateState { copy(defaultLogLevel = configured, logs = buffer.snapshot()) }
        }
    }

    override fun clearLogs() {
        viewModelScope.launch(Dispatchers.Main) {
            buffer.clear()
            updateState { copy(logs = emptyList()) }
        }
    }

    fun requestClearLogs() {
        viewModelScope.launch {
            val sent =
                withContext(Dispatchers.IO) {
                    runCatching {
                        CommandTarget.standaloneClient().clearLogs()
                    }.isSuccess
                }
            // With the service stopped there is no broadcast to clear the UI,
            // so the local buffer is cleared directly.
            if (!sent) {
                clearLogs()
            }
        }
    }

    override fun appendLogs(message: List<LogEntry>) {
        val entries = message.map { LogEntryData(LogLevel.from(it.level), it.message) }
        viewModelScope.launch(Dispatchers.Main) {
            // Read the configured level on Main so it is ordered after
            // setDefaultLogLevel's update on the same queue.
            val configured = uiState.value.defaultLogLevel
            buffer.append(entries.filter { configured == null || configured.allows(it.level) })
            updateState { copy(logs = buffer.snapshot()) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        commandClient.disconnect()
    }
}
