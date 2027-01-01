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
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Native remote-control server lifecycle used by the Flutter Host Bridge.
 *
 * Method-channel parsing and result/error delivery stay in the bridge;
 * persistence, active-server transitions, snapshot projection and undo state
 * live here. Connecting goes through [RemoteControlManager] (kernel hub
 * remote.* in the UI process); the snapshot carries the remote instance's
 * state under "remote" only while really connected. Secrets never enter
 * the projection: servers expose hasSecret only, and any secret-shaped
 * key in a kernel snapshot is dropped defensively.
 */
internal class FlutterRemoteControl {
    @Volatile private var deletedRemoteUndo: Pair<String, RemoteServer>? = null

    suspend fun snapshot(): Map<String, Any?> {
        Settings.dataStore.initialize()
        val active = RemoteControlManager.remoteServer.value
        val connected = RemoteControlManager.isConnected.value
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
            "connected" to connected,
            "startedAt" to (RemoteControlManager.startedAt.value ?: 0L),
            "connectSupported" to true,
            "error" to RemoteControlManager.lastError.value,
            // Null unless really connected: the page must never
            // render a stale or invented remote state.
            "remote" to if (connected) {
                RemoteControlManager.remoteSnapshot.value?.let(::projectRemoteSnapshot)
            } else {
                null
            },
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
            RemoteControlManager.remoteSnapshot,
        ) { _, _, _, _ -> Unit }.collect {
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

    suspend fun disconnect(): Map<String, Any?> {
        RemoteControlManager.exitRemoteControlAndWait()
        return snapshot()
    }

    /** Poll refresh; a no-op snapshot when not connected. */
    suspend fun refreshSnapshot(): Map<String, Any?> {
        RemoteControlManager.refreshSnapshot()
        return snapshot()
    }

    suspend fun selectOutbound(group: String, outbound: String): Map<String, Any?> {
        RemoteControlManager.selectOutbound(group, outbound)
        return snapshot()
    }

    suspend fun urlTest(group: String): Map<String, Any?> {
        RemoteControlManager.urlTest(group)
        return snapshot()
    }

    suspend fun setMode(mode: String): Map<String, Any?> {
        RemoteControlManager.setMode(mode)
        return snapshot()
    }

    suspend fun closeConnection(id: String): Map<String, Any?> {
        RemoteControlManager.closeConnection(id)
        return snapshot()
    }

    suspend fun closeAllConnections(): Map<String, Any?> {
        RemoteControlManager.closeAllConnections()
        return snapshot()
    }

    suspend fun clearLogs(): Map<String, Any?> {
        RemoteControlManager.clearLogs()
        return snapshot()
    }

    fun close() {
        deletedRemoteUndo = null
    }
}

/**
 * Project a kernel remote snapshot JSONObject into method-channel
 * maps/lists, bounded so a huge remote (thousands of connections
 * or log lines) cannot blow up the channel payload. Counts ride
 * along so the page can say "showing first N of M" honestly.
 */
internal fun projectRemoteSnapshot(snapshot: JSONObject): Map<String, Any?> {
    val projected = projectJsonValue(snapshot) as? Map<String, Any?> ?: emptyMap()
    val result = projected.toMutableMap()
    val connections = snapshot.optJSONArray("connections")
    if (connections != null && connections.length() > MAX_REMOTE_CONNECTIONS) {
        result["connections"] = (0 until MAX_REMOTE_CONNECTIONS).map {
            projectJsonValue(connections.opt(it))
        }
        result["connectionsTotal"] = connections.length()
    }
    val logs = snapshot.optJSONArray("logs")
    if (logs != null && logs.length() > MAX_REMOTE_LOGS) {
        val start = logs.length() - MAX_REMOTE_LOGS
        result["logs"] = (start until logs.length()).map {
            projectJsonValue(logs.opt(it))
        }
        result["logsTotal"] = logs.length()
    }
    val groups = snapshot.optJSONArray("groups")
    if (groups != null) {
        result["groups"] = (0 until groups.length()).map { index ->
            val group = groups.optJSONObject(index)
            val items = group?.optJSONArray("items")
            val projectedGroup =
                (projectJsonValue(group) as? Map<String, Any?>)?.toMutableMap()
                    ?: mutableMapOf()
            if (items != null && items.length() > MAX_REMOTE_GROUP_ITEMS) {
                projectedGroup["items"] = (0 until MAX_REMOTE_GROUP_ITEMS).map {
                    projectJsonValue(items.opt(it))
                }
                projectedGroup["itemsTotal"] = items.length()
            }
            projectedGroup
        }
    }
    return result
}

private const val MAX_REMOTE_CONNECTIONS = 200
private const val MAX_REMOTE_LOGS = 100
private const val MAX_REMOTE_GROUP_ITEMS = 500

private fun projectJsonValue(value: Any?): Any? = when (value) {
    null, JSONObject.NULL -> null
    is JSONObject -> {
        val map = mutableMapOf<String, Any?>()
        val keys = value.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            // Defensive: a secret must never reach Dart, even if a
            // future kernel snapshot accidentally includes one.
            if (key.equals("secret", ignoreCase = true)) continue
            map[key] = projectJsonValue(value.opt(key))
        }
        map
    }
    is JSONArray -> (0 until value.length()).map { projectJsonValue(value.opt(it)) }
    is String, is Boolean, is Int, is Long, is Double -> value
    is Number -> value.toLong()
    else -> value.toString()
}
