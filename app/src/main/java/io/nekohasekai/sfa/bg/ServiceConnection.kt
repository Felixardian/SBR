package io.nekohasekai.sfa.bg

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import androidx.preference.PreferenceDataStore
import io.nekohasekai.libbox.CoreIpcClient
import io.nekohasekai.sfa.aidl.IService
import io.nekohasekai.sfa.aidl.IServiceCallback
import io.nekohasekai.sfa.constant.Action
import io.nekohasekai.sfa.constant.Alert
import io.nekohasekai.sfa.constant.SettingsKey
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.database.preference.OnPreferenceDataStoreChangeListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ServiceConnection(private val context: Context, private val callback: Callback, private val register: Boolean = true) :
    OnPreferenceDataStoreChangeListener {
    companion object {
        private const val TAG = "ServiceConnection"
    }

    @Volatile private var listener: ServiceCallback? = null
    @Volatile private var service: IService? = null
    private var binding: ServiceConnection? = null
    private var deathRecipient: IBinder.DeathRecipient? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var connectJob: Job? = null

    val status get() = service?.status?.let { Status.values()[it] } ?: Status.Stopped

    /** Generation owning [status] in :core, or -1 when unbound. */
    val statusGeneration: Long
        get() = service?.let {
            runCatching { it.statusSnapshot shr 2 }.getOrDefault(-1L)
        } ?: -1L

    fun connect() {
        connectJob?.cancel()
        connectJob = scope.launch {
            if (binding != null) return@launch
            Settings.dataStore.initialize()
            Settings.dataStore.registerChangeListener(this@ServiceConnection)
            val intent = Intent(context, Settings.serviceClass()).setAction(Action.SERVICE)
            // Android's disconnected callback carries no binder. Give every
            // bind request its own identity, including intentional rebinds.
            val request = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    if (binding === this) attach(binder)
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    if (binding === this && service?.asBinder()?.isBinderAlive == false) {
                        listener?.let { handleCoreDeath(it) }
                    }
                }

                override fun onBindingDied(name: ComponentName?) {
                    if (binding !== this) return
                    listener?.let { handleCoreDeath(it) }
                    reconnect()
                }
            }
            binding = request
            if (!context.bindService(intent, request, Context.BIND_AUTO_CREATE)) binding = null
        }
    }

    private fun detach(died: Boolean) {
        val previous = listener ?: return
        val old = service
        listener = null
        service = null
        val recipient = deathRecipient
        deathRecipient = null
        synchronized(CoreIpcClient) {
            if (CoreIpcClient.unpublish(previous, died) && died) CoreStateMirror.markCoreDead()
        }
        if (recipient != null) runCatching { old?.asBinder()?.unlinkToDeath(recipient, 0) }
        if (!died && register) runCatching { old?.unregisterCallback(previous) }
    }

    fun disconnect() {
        connectJob?.cancel()
        connectJob = null
        Settings.dataStore.unregisterChangeListener(this)
        val old = binding
        binding = null
        detach(false)
        if (old != null) runCatching { context.unbindService(old) }
    }

    fun reconnect() {
        disconnect()
        connect()
    }

    override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
        if (key != SettingsKey.SERVICE_MODE) return
        scope.launch {
            if (connectJob != null) reconnect()
        }
    }

    private fun attach(binder: IBinder) {
        detach(false)
        val remote = IService.Stub.asInterface(binder)
        val next = ServiceCallback()
        service = remote
        listener = next
        val recipient = IBinder.DeathRecipient {
            scope.launch { handleCoreDeath(next) }
        }
        deathRecipient = recipient
        synchronized(CoreIpcClient) {
            if (CoreIpcClient.publish(next, remote)) CoreStateMirror.markCoreDead()
        }
        try {
            binder.linkToDeath(recipient, 0)
            if (register) remote.registerCallback(next)
            val packed = remote.statusSnapshot
            // Initial delivery already schedules a mirror refresh.
            next.onServiceStatusChanged((packed and 3L).toInt(), packed shr 2)
        } catch (e: RemoteException) {
            Log.w(TAG, "initialize service connection", e)
            handleCoreDeath(next)
        }
    }

    private fun handleCoreDeath(expected: ServiceCallback) {
        if (listener !== expected) return
        val superseded = CoreIpcClient.isBound && !CoreIpcClient.isPublished(expected)
        detach(true)
        if (superseded) return
        callback.onServiceStatusChanged(Status.Stopped, expected.latest?.generation ?: -1L)
        callback.onCoreProcessDied()
    }

    interface Callback {
        fun onServiceStatusChanged(status: Status, generation: Long)

        /** :core died while bound; status already published Stopped. */
        fun onCoreProcessDied() {
        }

        fun onServiceAlert(type: Alert, message: String?, generation: Long) {
        }
    }

    // A callback object is never reused on another binder. Service callbacks
    // and death decisions run on main, as do Android bind/unbind callbacks.
    private inner class ServiceCallback : IServiceCallback.Stub() {
        var latest: ServiceStatusSnapshot? = null
            private set

        override fun onServiceStatusChanged(status: Int, generation: Long) {
            val next = ServiceStatusSnapshot(Status.values().getOrNull(status) ?: return, generation)
            scope.launch {
                if (listener !== this@ServiceCallback || !CoreIpcClient.isPublished(this@ServiceCallback)) {
                    return@launch
                }
                val prior = latest
                if (prior != null && generation <= prior.generation && !acceptsStatus(prior, next)) {
                    return@launch
                }
                latest = next
                if (CoreIpcClient.isEventSource(this@ServiceCallback)) {
                    CoreStateMirror.onStatusChanged(next.status, generation)
                }
                callback.onServiceStatusChanged(next.status, generation)
            }
        }

        override fun onServiceAlert(type: Int, message: String?, generation: Long) {
            scope.launch {
                if (listener !== this@ServiceCallback || !CoreIpcClient.isPublished(this@ServiceCallback) ||
                    generation < (latest?.generation ?: -1L)
                ) return@launch
                callback.onServiceAlert(Alert.values().getOrNull(type) ?: return@launch, message, generation)
            }
        }

        override fun onCoreEvent(eventJson: String) {
            if (listener !== this || !CoreIpcClient.isEventSource(this)) return
            val event = runCatching { org.json.JSONObject(eventJson) }.getOrNull() ?: return
            if (listener !== this || !CoreIpcClient.isEventSource(this)) return
            CoreStateMirror.onCoreEvent(event)
            CoreIpcClient.dispatchEvent(event)
        }
    }
}
