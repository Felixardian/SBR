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

class ServiceConnection(private val context: Context, callback: Callback, private val register: Boolean = true) :
    ServiceConnection,
    OnPreferenceDataStoreChangeListener {
    companion object {
        private const val TAG = "ServiceConnection"
    }

    private val callback = ServiceCallback(callback)
    private var service: IService? = null
    private var rawBinder: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null
    // True while disconnect() is tearing the binding down on
    // purpose: binder death then is expected, not a core kill,
    // and must not trigger recovery or a Stopped callback.
    @Volatile private var intentionalDisconnect = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var connectJob: Job? = null

    val status get() = service?.status?.let { Status.values()[it] } ?: Status.Stopped

    /** Generation owning [status] in :core, or -1 when unbound. */
    val statusGeneration: Long
        get() = service?.let {
            runCatching { it.statusSnapshot shr 2 }.getOrDefault(-1L)
        } ?: -1L

    // Newest generation delivered to the callback on this
    // connection. Status/alert callbacks from older generations
    // (late teardown, stale binder queue) are dropped here so
    // every consumer -- UI switch, tile, widget, shortcut --
    // converges on the same generation. Reset on each new
    // binder connection: a restarted :core process restarts
    // its generation counter, and its fresh state must not be
    // dropped as stale.
    @Volatile private var lastDeliveredGeneration = -1L

    private fun acceptGeneration(generation: Long): Boolean {
        synchronized(this) {
            if (generation < lastDeliveredGeneration) return false
            lastDeliveredGeneration = generation
            return true
        }
    }

    fun connect() {
        connectJob?.cancel()
        connectJob = scope.launch {
            Settings.dataStore.initialize()
            Settings.dataStore.registerChangeListener(this@ServiceConnection)
            val intent = Intent(context, Settings.serviceClass()).setAction(Action.SERVICE)
            context.bindService(intent, this@ServiceConnection, Context.BIND_AUTO_CREATE)
            Log.d(TAG, "request connect")
        }
    }

    fun disconnect() {
        intentionalDisconnect = true
        unlinkDeathRecipient()
        connectJob?.cancel()
        connectJob = null
        Settings.dataStore.unregisterChangeListener(this)
        try {
            service?.unregisterCallback(callback)
        } catch (_: RemoteException) {
        }
        CoreIpcClient.unpublish(service)
        service = null
        try {
            context.unbindService(this)
        } catch (_: IllegalArgumentException) {
        }
        Log.d(TAG, "request disconnect")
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

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        intentionalDisconnect = false
        // New binder = possibly a new :core process with a
        // restarted generation counter; reset the baseline
        // before the initial status delivery below.
        synchronized(this) { lastDeliveredGeneration = -1L }
        val service = IService.Stub.asInterface(binder)
        this.service = service
        rawBinder = binder
        // :core can be killed screen-off (Samsung/Android 17 FGS
        // pressure) without onServiceDisconnected ever firing in
        // a frozen UI process. A death recipient is the only
        // reliable signal; without it the switch stayed Started
        // over a dead tunnel (reverse fake-alive, 2026-12-27).
        val recipient = IBinder.DeathRecipient { handleCoreDeath("binderDied") }
        deathRecipient = recipient
        runCatching { binder.linkToDeath(recipient, 0) }
            .onFailure { Log.w(TAG, "linkToDeath failed", it) }
        // Publish for CoreIpcClient: UI kernel ops go through
        // this binder into the :core process.
        CoreIpcClient.publish(service)
        CoreStateMirror.refreshAsync()
        try {
            if (register) service.registerCallback(callback)
            val packed = service.statusSnapshot
            callback.onServiceStatusChanged(
                (packed and 3L).toInt(), packed shr 2,
            )
        } catch (e: RemoteException) {
            Log.e(TAG, "initialize service connection", e)
        }
        Log.d(TAG, "service connected")
    }

    override fun onServiceDisconnected(name: ComponentName?) {
        handleCoreDeath("serviceDisconnected")
    }

    private fun unlinkDeathRecipient() {
        val binder = rawBinder
        val recipient = deathRecipient
        rawBinder = null
        deathRecipient = null
        if (binder != null && recipient != null) {
            runCatching { binder.unlinkToDeath(recipient, 0) }
        }
    }

    /**
     * The :core process died (killed or crashed) while bound.
     * Previously this only unpublished IPC: the UI status stayed
     * Started, the mirror kept stale Started, and reconcile
     * trusted it, so nothing restarted until the user toggled.
     * Now: drop the dead binder, mark the mirror dead, publish
     * Stopped so the switch tells the truth, and let the owner
     * decide on recovery via [Callback.onCoreProcessDied].
     * Idempotent: death recipient and onServiceDisconnected can
     * both fire for one death.
     */
    private fun handleCoreDeath(reason: String) {
        val dead = service ?: return
        if (intentionalDisconnect) return
        service = null
        unlinkDeathRecipient()
        CoreIpcClient.unpublish(dead)
        Log.w(TAG, "core process died ($reason); publishing Stopped")
        // Stopped for the last known generation; the next
        // connection resets the baseline for the new process.
        // Mirror invalidation runs after the delivery so the
        // dead generation does not linger as the mirror's
        // baseline and reject the new process's generation 1.
        callback.onServiceStatusChanged(
            Status.Stopped.ordinal, lastDeliveredGeneration,
        )
        synchronized(this) { lastDeliveredGeneration = -1L }
        CoreStateMirror.markCoreDead()
        callback.onCoreProcessDied()
    }

    override fun onBindingDied(name: ComponentName?) {
        reconnect()
        Log.d(TAG, "service dead")
    }

    interface Callback {
        fun onServiceStatusChanged(status: Status, generation: Long)

        /** :core died while bound; status already published Stopped. */
        fun onCoreProcessDied() {
        }

        fun onServiceAlert(type: Alert, message: String?, generation: Long) {
        }
    }

    inner class ServiceCallback(private val callback: Callback) : IServiceCallback.Stub() {
        override fun onServiceStatusChanged(status: Int, generation: Long) {
            if (!acceptGeneration(generation)) {
                Log.w(TAG, "Dropping stale status ${Status.values()[status]} gen=$generation")
                return
            }
            CoreStateMirror.onStatusChanged(Status.values()[status], generation)
            callback.onServiceStatusChanged(Status.values()[status], generation)
        }

        fun onCoreProcessDied() {
            callback.onCoreProcessDied()
        }

        override fun onServiceAlert(type: Int, message: String?, generation: Long) {
            // Alerts carry their generation: one from a stopped
            // generation must not fail a newer generation's
            // start. Same-generation alerts (the common failure
            // path, broadcast before Stopped) still deliver.
            if (generation < lastDeliveredGeneration) {
                Log.w(TAG, "Dropping stale alert gen=$generation")
                return
            }
            callback.onServiceAlert(Alert.values()[type], message, generation)
        }

        override fun onCoreEvent(eventJson: String) {
            runCatching { org.json.JSONObject(eventJson) }
                .getOrNull()?.let { CoreStateMirror.onCoreEvent(it) }
            CoreIpcClient.dispatchEvent(eventJson)
        }
    }
}
