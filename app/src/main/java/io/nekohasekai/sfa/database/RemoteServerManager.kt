package io.nekohasekai.sfa.database

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Suppress("RedundantSuspendModifier")
object RemoteServerManager {
    private val callbacks = mutableListOf<() -> Unit>()

    fun registerCallback(callback: () -> Unit) {
        callbacks.add(callback)
    }

    fun unregisterCallback(callback: () -> Unit) {
        callbacks.remove(callback)
    }

    private fun notifyCallbacks() {
        for (callback in callbacks.toList()) {
            callback()
        }
    }

    suspend fun nextOrder(): Long = withContext(Dispatchers.IO) { ProfileManager.remoteServerDao().nextOrder() ?: 0 }

    suspend fun get(id: Long): RemoteServer? = withContext(Dispatchers.IO) { ProfileManager.remoteServerDao().get(id) }

    suspend fun create(server: RemoteServer): RemoteServer = withContext(Dispatchers.IO) {
        server.userOrder = nextOrder()
        server.id = ProfileManager.remoteServerDao().insert(server)
        notifyCallbacks()
        server
    }

    suspend fun update(server: RemoteServer): Int = withContext(Dispatchers.IO) {
        try {
            ProfileManager.remoteServerDao().update(server)
        } finally {
            notifyCallbacks()
        }
    }

    suspend fun update(servers: List<RemoteServer>): Int = withContext(Dispatchers.IO) {
        try {
            ProfileManager.remoteServerDao().update(servers)
        } finally {
            notifyCallbacks()
        }
    }

    suspend fun delete(server: RemoteServer): Int = withContext(Dispatchers.IO) {
        try {
            ProfileManager.remoteServerDao().delete(server)
        } finally {
            notifyCallbacks()
        }
    }

    suspend fun list(): List<RemoteServer> = withContext(Dispatchers.IO) { ProfileManager.remoteServerDao().list() }
}
