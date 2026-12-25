package io.nekohasekai.sfa.utils

import io.nekohasekai.sfa.database.RemoteServer
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Remote-control session state.
 *
 * Connecting is NOT implemented: official libbox remote control speaks
 * gRPC to the remote CommandServer, and the Rust kernel only exposes
 * local in-process snapshots (no remote command client in hub/FFI).
 * Until the kernel grows that client, [enterRemoteControl] fails
 * explicitly instead of entering a session whose monitor dies
 * silently (the old path emitted the error to GlobalEventBus, which
 * has no collectors, and quietly fell back to local control).
 *
 * Server records (CRUD) stay fully usable; only connecting is gated.
 */
object RemoteControlManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _remoteServer = MutableStateFlow<RemoteServer?>(null)
    val remoteServer = _remoteServer.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected = _isConnected.asStateFlow()

    private val _startedAt = MutableStateFlow<Long?>(null)
    val startedAt = _startedAt.asStateFlow()

    /** Last remote-control failure/notice, surfaced in the Flutter snapshot. */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError = _lastError.asStateFlow()

    private var restored = false

    fun restore() {
        if (restored) {
            return
        }
        restored = true
        scope.launch {
            val serverId = withContext(Dispatchers.IO) {
                Settings.dataStore.initialize()
                Settings.activeRemoteServerId
            }
            if (serverId != 0L) {
                // A persisted session from an older build can never
                // connect; clear it and say so instead of resurrecting
                // it into a silent failure on every launch.
                withContext(Dispatchers.IO) {
                    Settings.activeRemoteServerId = 0L
                }
                _lastError.value =
                    "已清除旧版本保存的远程控制会话：远程连接尚未实装，服务器记录已保留"
            }
        }
    }

    suspend fun enterRemoteControl(server: RemoteServer): Nothing {
        throw IllegalStateException(
            "远程控制连接尚未实装：内核暂无远程 command client，" +
                "无法连接 ${server.displayName}；服务器记录已保留，可继续编辑",
        )
    }

    fun exitRemoteControl() {
        if (_remoteServer.value == null) {
            return
        }
        CommandTarget.setRemoteServer(null)
        _remoteServer.value = null
        _isConnected.value = false
        _startedAt.value = null
        scope.launch(Dispatchers.IO) {
            Settings.activeRemoteServerId = 0L
        }
    }
}
