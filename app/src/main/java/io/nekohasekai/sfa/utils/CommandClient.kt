package io.nekohasekai.sfa.utils

import android.util.Log
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LogEntry
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.OutboundGroup
import io.nekohasekai.libbox.OutboundGroupItemIterator
import io.nekohasekai.libbox.OutboundGroupIterator
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.sfa.ktx.toList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

open class CommandClient(
    private val scope: CoroutineScope,
    private val connectionTypes: List<ConnectionType>,
    private val handler: Handler,
    private val localOnly: Boolean = false,
) {
    constructor(
        scope: CoroutineScope,
        connectionType: ConnectionType,
        handler: Handler,
        localOnly: Boolean = false,
    ) : this(scope, listOf(connectionType), handler, localOnly)

    private val additionalHandlers = mutableListOf<Handler>()
    private var cachedGroups: MutableList<OutboundGroup>? = null
    private var cachedOutbounds: List<io.nekohasekai.libbox.OutboundGroupItem>? = null

    fun addHandler(handler: Handler) {
        synchronized(additionalHandlers) {
            if (!additionalHandlers.contains(handler)) {
                additionalHandlers.add(handler)
                cachedGroups?.let { groups ->
                    handler.updateGroups(groups)
                }
                cachedOutbounds?.let { outbounds ->
                    handler.updateOutbounds(outbounds)
                }
            }
        }
    }

    fun removeHandler(handler: Handler) {
        synchronized(additionalHandlers) {
            additionalHandlers.remove(handler)
        }
    }

    private fun getAllHandlers(): List<Handler> = synchronized(additionalHandlers) {
        listOf(handler) + additionalHandlers
    }

    enum class ConnectionType {
        Status,
        Groups,
        Log,
        ClashMode,
        Connections,
        Outbounds,
    }

    interface Handler {
        fun onConnected() {}

        fun onDisconnected() {}

        fun onConnectionError(message: String) {}

        fun updateStatus(status: StatusMessage) {}

        fun setDefaultLogLevel(level: Int) {}

        fun clearLogs() {}

        fun replaceLogs(message: List<LogEntry>) {}

        fun updateGroups(newGroups: MutableList<OutboundGroup>) {}

        fun updateOutbounds(outbounds: List<io.nekohasekai.libbox.OutboundGroupItem>) {}

        fun initializeClashMode(modeList: List<String>, currentMode: String) {}

        fun updateClashMode(newMode: String) {}

        fun writeConnectionEvents(events: ConnectionEvents) {}
    }

    private val access = Any()

    // Epoch/flag state machine (audit C2): disconnect during
    // an in-flight connect still owes handlers onDisconnected,
    // and every epoch emits it at most once.
    private val lifecycle = CommandClientLifecycle()

    // Serializes onConnected/onDisconnected emissions so a
    // disconnect racing the connected callback cannot deliver
    // them inverted. Reentrant, so a handler may call back
    // into connect()/disconnect() from either callback.
    private val callbackLock = Any()
    private var commandClient: io.nekohasekai.libbox.CommandClient? = null

    fun connect() {
        val previousClient: io.nekohasekai.libbox.CommandClient?
        val epoch: Int
        val emitDisconnected: Boolean
        synchronized(access) {
            val begun = lifecycle.beginConnect()
            epoch = begun.first
            emitDisconnected = begun.second
            previousClient = commandClient
            commandClient = null
        }
        // A remote connect dials over the network and blocks until the probe
        // completes, so it must run off the main thread.
        if (emitDisconnected) {
            // The dropped libbox Disconnected callback is suppressed by the
            // epoch bump, so the owner-initiated disconnect (including a
            // still-pending previous connect) is reported deterministically.
            synchronized(callbackLock) {
                getAllHandlers().forEach { it.onDisconnected() }
            }
        }
        scope.launch(Dispatchers.IO) {
            previousClient?.apply {
                runCatching {
                    disconnect()
                }
            }
            val options = CommandClientOptions()
            connectionTypes.forEach { connectionType ->
                val command =
                    when (connectionType) {
                        ConnectionType.Status -> Libbox.CommandStatus
                        ConnectionType.Groups -> Libbox.CommandGroup
                        ConnectionType.Log -> Libbox.CommandLog
                        ConnectionType.ClashMode -> Libbox.CommandClashMode
                        ConnectionType.Connections -> Libbox.CommandConnections
                        ConnectionType.Outbounds -> Libbox.CommandOutbounds
                    }
                options.addCommand(command)
            }
            options.statusInterval = 1 * 1000 * 1000 * 1000
            val remoteServer = if (localOnly) null else CommandTarget.remoteServer
            val newClient: io.nekohasekai.libbox.CommandClient
            try {
                newClient =
                    if (remoteServer != null) {
                        Libbox.newRemoteCommandClient(
                            ClientHandler(epoch),
                            options,
                            CommandTarget.libboxOptions(remoteServer),
                        )
                    } else {
                        io.nekohasekai.libbox.CommandClient(ClientHandler(epoch), options)
                    }
                newClient.connect()
            } catch (e: Exception) {
                Log.d("CommandClient", "connect failed", e)
                val (emitDisconnectedOnFailure, emitError) = lifecycle.connectFailed(epoch)
                if (emitDisconnectedOnFailure || emitError) {
                    synchronized(callbackLock) {
                        // Pair an already-emitted onConnected before
                        // surfacing the failure, mirroring the
                        // server-initiated disconnect order.
                        if (emitDisconnectedOnFailure) {
                            getAllHandlers().forEach { it.onDisconnected() }
                        }
                        if (emitError) {
                            handler.onConnectionError(e.message ?: e.toString())
                        }
                    }
                }
                return@launch
            }
            val stale =
                synchronized(access) {
                    if (lifecycle.connectSucceeded(epoch)) {
                        commandClient = newClient
                        false
                    } else {
                        true
                    }
                }
            if (stale) {
                runCatching {
                    newClient.disconnect()
                }
            }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun disconnect() {
        val client: io.nekohasekai.libbox.CommandClient?
        val emitDisconnected: Boolean
        synchronized(access) {
            emitDisconnected = lifecycle.beginDisconnect()
            client = commandClient
            commandClient = null
        }
        // Emitted even when no client was adopted yet: a connect
        // still in flight is owed its onDisconnected (audit C2).
        // Its late callbacks are stale-epoch and claim nothing.
        if (emitDisconnected) {
            synchronized(callbackLock) {
                getAllHandlers().forEach { it.onDisconnected() }
            }
        }
        if (client != null) {
            // The owning scope may already be cancelled when this is called from
            // ViewModel.onCleared, so the connection is released independently.
            GlobalScope.launch(Dispatchers.IO) {
                runCatching {
                    client.disconnect()
                }
            }
        }
    }

    private fun isActiveEpoch(epoch: Int): Boolean = lifecycle.isActive(epoch)

    private inner class ClientHandler(private val epoch: Int) : CommandClientHandler {
        override fun connected() {
            synchronized(callbackLock) {
                if (!lifecycle.connected(epoch)) return
                getAllHandlers().forEach { it.onConnected() }
            }
            Log.d("CommandClient", "connected")
        }

        @OptIn(DelicateCoroutinesApi::class)
        override fun disconnected(message: String?) {
            val clientToRelease: io.nekohasekai.libbox.CommandClient?
            synchronized(access) {
                if (!lifecycle.disconnected(epoch)) return
                // Drop the adopted client so a later owner
                // disconnect() neither re-emits onDisconnected
                // nor re-disconnects a dead session.
                clientToRelease = commandClient
                commandClient = null
            }
            synchronized(callbackLock) {
                getAllHandlers().forEach { it.onDisconnected() }
                if (message != null) {
                    handler.onConnectionError(message)
                }
            }
            Log.d("CommandClient", "disconnected: $message")
            // Release outside the locks; disconnect() on the
            // libbox client is generation-guarded and idempotent.
            // GlobalScope: the owning scope may already be gone.
            clientToRelease?.let { client ->
                GlobalScope.launch(Dispatchers.IO) {
                    runCatching { client.disconnect() }
                }
            }
        }

        override fun writeGroups(message: OutboundGroupIterator?) {
            if (message == null || !isActiveEpoch(epoch)) {
                return
            }
            val groups = mutableListOf<OutboundGroup>()
            while (message.hasNext()) {
                groups.add(message.next())
            }
            cachedGroups = groups
            getAllHandlers().forEach { it.updateGroups(groups) }
        }

        override fun writeOutbounds(message: OutboundGroupItemIterator?) {
            if (message == null || !isActiveEpoch(epoch)) {
                return
            }
            val outbounds = mutableListOf<io.nekohasekai.libbox.OutboundGroupItem>()
            while (message.hasNext()) {
                outbounds.add(message.next())
            }
            cachedOutbounds = outbounds
            getAllHandlers().forEach { it.updateOutbounds(outbounds) }
        }

        override fun setDefaultLogLevel(level: Int) {
            if (!isActiveEpoch(epoch)) return
            getAllHandlers().forEach { it.setDefaultLogLevel(level) }
        }

        override fun clearLogs() {
            if (!isActiveEpoch(epoch)) return
            getAllHandlers().forEach { it.clearLogs() }
        }

        override fun writeLogs(messageList: LogIterator?) {
            if (messageList == null || !isActiveEpoch(epoch)) {
                return
            }
            val logs = messageList.toList()
            getAllHandlers().forEach { it.replaceLogs(logs) }
        }

        override fun writeStatus(message: StatusMessage) {
            if (!isActiveEpoch(epoch)) return
            getAllHandlers().forEach { it.updateStatus(message) }
        }

        override fun initializeClashMode(modeList: StringIterator, currentMode: String) {
            if (!isActiveEpoch(epoch)) return
            val modes = modeList.toList()
            getAllHandlers().forEach { it.initializeClashMode(modes, currentMode) }
        }

        override fun updateClashMode(newMode: String) {
            if (!isActiveEpoch(epoch)) return
            getAllHandlers().forEach { it.updateClashMode(newMode) }
        }

        override fun writeConnectionEvents(events: ConnectionEvents?) {
            if (events == null || !isActiveEpoch(epoch)) return
            getAllHandlers().forEach { it.writeConnectionEvents(events) }
        }
    }
}
