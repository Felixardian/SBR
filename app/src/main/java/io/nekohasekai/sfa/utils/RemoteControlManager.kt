package io.nekohasekai.sfa.utils

import com.sbr.box.core.SingBoxNative
import io.nekohasekai.sfa.database.RemoteServer
import io.nekohasekai.sfa.database.RemoteServerManager
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Remote-control session state (UI process).
 *
 * The actual client lives in the kernel behind the hub
 * `remote.*` methods (see SingBoxNative.nativeRemote*): connect
 * returns a full snapshot of the remote instance, later actions
 * mutate it and the page polls `remote.snapshot`. The session
 * is scoped to the remote-control page: it deliberately does
 * NOT call CommandTarget.setRemoteServer, so the local home /
 * dashboard keep showing the local service and local profile
 * operations stay usable while a remote session is open.
 *
 * Honesty rules: [isConnected] is only set after the kernel
 * confirms the connect with a snapshot; every failure lands in
 * [lastError] with a classified reason (kernel without
 * remote.*, auth, TLS, unreachable) and leaves the session
 * disconnected. The secret is passed to the hub only; it is
 * stripped from any error text and never logged.
 */
object RemoteControlManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Serializes connect/disconnect/refresh/actions. */
    private val mutex = Mutex()

    private val _remoteServer = MutableStateFlow<RemoteServer?>(null)
    val remoteServer = _remoteServer.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected = _isConnected.asStateFlow()

    /** Remote instance start time (epoch, as reported), or connect time. */
    private val _startedAt = MutableStateFlow<Long?>(null)
    val startedAt = _startedAt.asStateFlow()

    /** Last full remote snapshot from the kernel; null when disconnected. */
    private val _remoteSnapshot = MutableStateFlow<JSONObject?>(null)
    val remoteSnapshot = _remoteSnapshot.asStateFlow()

    /** Last remote-control failure/notice, surfaced in the Flutter snapshot. */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError = _lastError.asStateFlow()

    /** Consecutive poll failures; the session drops only after a few. */
    private var pollFailures = 0

    private var restored = false

    /**
     * On launch, a persisted active server is reconnected for
     * real. Failure is reported in [lastError] as needing a
     * manual reconnect; the persisted id is kept so the next
     * launch retries, but nothing pretends to be connected.
     */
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
            if (serverId == 0L) {
                return@launch
            }
            val server = RemoteServerManager.get(serverId)
            if (server == null) {
                withContext(Dispatchers.IO) {
                    Settings.activeRemoteServerId = 0L
                }
                _lastError.value = "上次远程控制的服务器记录已不存在，已清除保存的会话"
                return@launch
            }
            runCatching { enterRemoteControl(server) }.onFailure { error ->
                _lastError.value =
                    "上次远程会话未能自动重连：${error.message ?: "未知错误"}。" +
                        "请在远程控制页手动连接"
            }
        }
    }

    /**
     * Connect to [server] through the kernel hub. Switching
     * servers disconnects the previous session first. Throws
     * with a classified, user-readable reason on failure and
     * leaves no half-connected state behind.
     */
    suspend fun enterRemoteControl(server: RemoteServer) {
        mutex.withLock {
            if (_isConnected.value && _remoteServer.value?.id == server.id) {
                return
            }
            if (_isConnected.value) {
                disconnectLocked()
            }
            val snapshot = try {
                withContext(Dispatchers.IO) {
                    SingBoxNative.nativeRemoteConnect(
                        RemoteServer.connectURL(server.url),
                        server.secret,
                    )
                }
            } catch (error: Exception) {
                val message = classifyRemoteError(error.message, server.secret)
                clearSession()
                _lastError.value = message
                throw IllegalStateException(message)
            }
            _remoteServer.value = server
            _remoteSnapshot.value = snapshot
            _startedAt.value = snapshot.optLong("startedAt").takeIf { it > 0 }
                ?: System.currentTimeMillis()
            _isConnected.value = true
            _lastError.value = null
            pollFailures = 0
            withContext(Dispatchers.IO) {
                Settings.dataStore.initialize()
                Settings.activeRemoteServerId = server.id
            }
        }
    }

    /**
     * Poll the remote snapshot. Returns quietly when not
     * connected. A single transient failure keeps the session
     * (and says so); [MAX_POLL_FAILURES] in a row drop it to
     * disconnected with the reason in [lastError] instead of
     * showing stale state as live.
     */
    suspend fun refreshSnapshot() {
        mutex.withLock {
            if (!_isConnected.value) {
                return
            }
            try {
                val snapshot = withContext(Dispatchers.IO) {
                    SingBoxNative.nativeRemoteSnapshot()
                }
                _remoteSnapshot.value = snapshot
                snapshot.optLong("startedAt").takeIf { it > 0 }?.let {
                    _startedAt.value = it
                }
                if (pollFailures > 0) {
                    _lastError.value = null
                }
                pollFailures = 0
            } catch (error: Exception) {
                pollFailures++
                val message = classifyRemoteError(
                    error.message,
                    _remoteServer.value?.secret.orEmpty(),
                )
                if (pollFailures >= MAX_POLL_FAILURES) {
                    clearSession()
                    _lastError.value = "远程连接已断开：$message"
                } else {
                    _lastError.value = "远程状态刷新失败（$pollFailures/$MAX_POLL_FAILURES）：$message"
                }
            }
        }
    }

    suspend fun selectOutbound(group: String, outbound: String) =
        action { SingBoxNative.nativeRemoteSelect(group, outbound) }

    suspend fun urlTest(group: String) =
        action { SingBoxNative.nativeRemoteUrlTest(group) }

    suspend fun setMode(mode: String) =
        action { SingBoxNative.nativeRemoteSetMode(mode) }

    suspend fun closeConnection(id: String) =
        action { SingBoxNative.nativeRemoteCloseConnection(id) }

    suspend fun closeAllConnections() =
        action { SingBoxNative.nativeRemoteCloseAllConnections() }

    suspend fun clearLogs() =
        action { SingBoxNative.nativeRemoteClearLogs() }

    /**
     * One mutating remote action, then a fresh snapshot so the
     * page shows the remote's real state. An action result that
     * already is a snapshot is used directly. Failures throw
     * classified and keep the session (the poll failure counter
     * decides when the session is really gone).
     */
    private suspend fun action(block: () -> Any?) {
        mutex.withLock {
            check(_isConnected.value) { "尚未连接远程服务器" }
            val result = try {
                withContext(Dispatchers.IO) { block() }
            } catch (error: Exception) {
                val message = classifyRemoteError(
                    error.message,
                    _remoteServer.value?.secret.orEmpty(),
                )
                _lastError.value = message
                throw IllegalStateException(message)
            }
            val snapshot = when (result) {
                is JSONObject ->
                    if (result.has("groups") || result.has("version")) result else null
                is String ->
                    runCatching { JSONObject(result) }.getOrNull()
                        ?.takeIf { it.has("groups") || it.has("version") }
                else -> null
            }
            if (snapshot != null) {
                _remoteSnapshot.value = snapshot
                pollFailures = 0
                _lastError.value = null
            } else {
                // Refresh inline (mutex already held): a failed
                // refresh after a successful action is a poll
                // failure, not an action failure.
                runCatching {
                    withContext(Dispatchers.IO) { SingBoxNative.nativeRemoteSnapshot() }
                }.onSuccess {
                    _remoteSnapshot.value = it
                    pollFailures = 0
                    _lastError.value = null
                }.onFailure { error ->
                    pollFailures++
                    _lastError.value = "操作已执行，但远程状态刷新失败：" +
                        classifyRemoteError(
                            error.message,
                            _remoteServer.value?.secret.orEmpty(),
                        )
                }
            }
        }
    }

    /** Disconnect and clear all session state; waits for the hub call. */
    suspend fun exitRemoteControlAndWait() {
        mutex.withLock {
            disconnectLocked()
        }
    }

    fun exitRemoteControl() {
        scope.launch {
            runCatching { exitRemoteControlAndWait() }
        }
    }

    private suspend fun disconnectLocked() {
        val wasConnected = _isConnected.value || _remoteServer.value != null
        clearSession()
        // Legacy guard: a pre-remote.* build could have parked a
        // server in CommandTarget; make sure local control is back.
        // Only when one is actually parked: setRemoteServer bumps
        // the local-session generation, which must not invalidate
        // an in-flight local profile operation for nothing.
        if (CommandTarget.remoteServer != null) {
            CommandTarget.setRemoteServer(null)
        }
        withContext(Dispatchers.IO) {
            Settings.dataStore.initialize()
            Settings.activeRemoteServerId = 0L
            if (wasConnected) {
                // Best effort: local state is already cleared, a
                // wedged remote must not block disconnecting.
                runCatching { SingBoxNative.nativeRemoteDisconnect() }
            }
        }
    }

    private fun clearSession() {
        _remoteServer.value = null
        _isConnected.value = false
        _startedAt.value = null
        _remoteSnapshot.value = null
        pollFailures = 0
    }

    private const val MAX_POLL_FAILURES = 3
}

/**
 * Turn a kernel/hub remote error into a user-readable reason.
 * Distinguishes the one case the user can fix by updating the
 * app/kernel (no remote.* methods yet) from auth, TLS and
 * unreachable failures. The secret is stripped defensively:
 * error text must never echo it back to the UI or logs.
 */
internal fun classifyRemoteError(rawMessage: String?, secret: String): String {
    var raw = rawMessage?.trim().orEmpty().ifEmpty { "未知错误" }
    if (secret.isNotEmpty()) {
        raw = raw.replace(secret, "***")
    }
    val lower = raw.lowercase()
    val reason = when {
        "unknown method" in lower || "method not found" in lower ||
            "no such method" in lower || "not implemented" in lower ||
            "unimplemented" in lower ->
            "当前内核不支持远程控制（remote.* 方法未实装），需更新到带远程控制的内核后再试"
        "unauthenticated" in lower || "unauthorized" in lower ||
            "permission denied" in lower || "401" in lower || "403" in lower ||
            "invalid secret" in lower || "wrong secret" in lower ->
            "鉴权失败：密钥不正确，或远程服务器未配置/配置了不同的密钥"
        "certificate" in lower || "tls" in lower || "ssl" in lower ||
            "handshake" in lower ->
            "TLS 连接失败：检查远程地址的 https 与证书是否正确"
        "timed out" in lower || "timeout" in lower ||
            "connection refused" in lower || "unreachable" in lower ||
            "no route" in lower || "dns" in lower ||
            "failed to lookup" in lower || "name resolution" in lower ||
            "connection reset" in lower || "broken pipe" in lower ||
            "eof" in lower ->
            "无法连接远程服务器（不可达）：检查地址、端口与网络；" +
                "本地 VPN 开启时该连接按本地路由规则走，局域网地址需直连规则"
        "not connected" in lower || "no remote" in lower ->
            "远程会话不存在或已断开，请重新连接"
        else -> "远程控制失败"
    }
    return "$reason（$raw）"
}
