package io.nekohasekai.sfa.flutter

import io.nekohasekai.sfa.database.RemoteServer
import io.nekohasekai.sfa.database.RemoteServerManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.utils.RemoteControlManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.util.UUID

/**
 * Native remote-control server lifecycle used by the Flutter Host Bridge.
 *
 * Method-channel parsing and result/error delivery stay in the bridge;
 * persistence, active-server transitions, snapshot projection and undo state
 * live here.
 */
internal class FlutterRemoteControl {
    @Volatile private var deletedRemoteUndo: Pair<String, RemoteServer>? = null

    suspend fun snapshot(): Map<String, Any?> {
        Settings.dataStore.initialize()
        val active = RemoteControlManager.remoteServer.value
        return mapOf(
            "schemaVersion" to FlutterWireFormat.SCHEMA_VERSION,
            "servers" to RemoteServerManager.list().map { server ->
                mapOf(
                    "id" to server.id,
                    "name" to server.name,
                    "displayName" to server.displayName,
                    "url" to server.url,
                    "hasSecret" to server.secret.isNotEmpty(),
                    "isActive" to (active?.id == server.id),
                )
            },
            "activeId" to (active?.id ?: 0L),
            "connected" to RemoteControlManager.isConnected.value,
            "startedAt" to (RemoteControlManager.startedAt.value ?: 0L),
            // Remote connect is not implemented yet (no kernel remote
            // command client); the page labels this and hides connect.
            "connectSupported" to false,
            "error" to RemoteControlManager.lastError.value,
        )
    }

    fun observe(
        scope: CoroutineScope,
        onSnapshot: (Map<String, Any?>) -> Unit,
    ): Job = scope.launch {
        combine(
            RemoteControlManager.remoteServer,
            RemoteControlManager.isConnected,
            RemoteControlManager.lastError,
        ) { _, _, _ -> Unit }.collect {
            runCatching { snapshot() }.onSuccess(onSnapshot)
        }
    }

    suspend fun save(
        id: Long,
        name: String,
        url: String,
        secret: String?,
        clearSecret: Boolean,
    ): Map<String, Any?> {
        Settings.dataStore.initialize()
        require(name.length <= 128 && !name.any { it.isISOControl() }) { "Invalid server name" }
        require(url.isNotEmpty()) { "Server address is required" }
        val normalized = RemoteServer.validateURL(url)
            ?: error("Server address must be a valid HTTP(S) host and port")
        val server = if (id > 0) {
            RemoteServerManager.get(id) ?: error("Remote server no longer exists")
        } else {
            RemoteServer()
        }
        server.name = name
        server.url = normalized
        if (secret != null && secret.isNotEmpty()) server.secret = secret
        if (clearSecret) server.secret = ""
        require(server.secret.length <= 4096) { "Server secret is too long" }
        if (id > 0) {
            check(RemoteServerManager.update(server) == 1) { "Remote server no longer exists" }
        } else {
            RemoteServerManager.create(server)
        }
        return snapshot()
    }

    suspend fun delete(id: Long): Map<String, Any?> {
        require(RemoteControlManager.remoteServer.value?.id != id) {
            "Disconnect the active remote server before deleting it"
        }
        val server = RemoteServerManager.get(id) ?: error("Remote server no longer exists")
        check(RemoteServerManager.delete(server) == 1) { "Remote server could not be deleted" }
        val token = UUID.randomUUID().toString()
        deletedRemoteUndo = token to server
        return snapshot() + mapOf("undoToken" to token)
    }

    suspend fun connect(id: Long): Map<String, Any?> {
        val server = withContext(Dispatchers.IO) {
            RemoteServerManager.get(id)
        } ?: error("Remote server no longer exists")
        RemoteControlManager.enterRemoteControl(server)
        return snapshot()
    }

    suspend fun restore(token: String): Map<String, Any?> {
        val pending = deletedRemoteUndo
        require(pending != null && pending.first == token) {
            "The delete action can no longer be undone"
        }
        RemoteServerManager.create(RemoteServer().apply {
            name = pending.second.name
            url = pending.second.url
            secret = pending.second.secret
        })
        deletedRemoteUndo = null
        return snapshot()
    }

    fun disconnect() {
        RemoteControlManager.exitRemoteControl()
    }

    fun close() {
        deletedRemoteUndo = null
    }
}
