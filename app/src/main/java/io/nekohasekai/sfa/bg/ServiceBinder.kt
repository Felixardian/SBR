package io.nekohasekai.sfa.bg

import android.os.ParcelFileDescriptor
import android.os.RemoteCallbackList
import androidx.lifecycle.MutableLiveData
import io.nekohasekai.sfa.aidl.IService
import io.nekohasekai.sfa.aidl.IServiceCallback
import io.nekohasekai.sfa.constant.Status

internal class ServiceBinder(private val status: MutableLiveData<ServiceStatusSnapshot>) : IService.Stub() {
    private val callbacks = RemoteCallbackList<IServiceCallback>()
    private val eventExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "core-ipc-events").apply { isDaemon = true }
    }

    init {
        // Core IPC push events fan out to the same callbacks.
        // Log events can arrive in bursts, so they bypass the
        // main-thread broadcast path onto a dedicated thread;
        // onCoreEvent is oneway and never blocks the core.
        CoreIpcServer.attach { eventJson ->
            broadcast { callback -> callback.onCoreEvent(eventJson) }
        }
        status.observeForever { snapshot ->
            broadcast { callback ->
                callback.onServiceStatusChanged(snapshot.status.ordinal, snapshot.generation)
            }
        }
    }

    // All broadcasts serialize on eventExecutor: RemoteCallbackList
    // allows only one beginBroadcast at a time, and core log events
    // must not queue behind main-thread work.
    fun broadcast(work: (IServiceCallback) -> Unit) {
        eventExecutor.execute {
            val count = callbacks.beginBroadcast()
            try {
                repeat(count) {
                    try {
                        work(callbacks.getBroadcastItem(it))
                    } catch (_: Exception) {
                    }
                }
            } finally {
                callbacks.finishBroadcast()
            }
        }
    }

    override fun getStatus(): Int = BoxService.currentStatus.ordinal

    override fun getStatusSnapshot(): Long {
        val snapshot = BoxService.currentSnapshot
        return (snapshot.generation shl 2) or snapshot.status.ordinal.toLong()
    }

    override fun registerCallback(callback: IServiceCallback) {
        callbacks.register(callback)
    }

    override fun unregisterCallback(callback: IServiceCallback?) {
        callbacks.unregister(callback)
    }

    override fun execute(requestJson: String): ParcelFileDescriptor =
        CoreIpcServer.execute(requestJson)

    fun close() {
        callbacks.kill()
    }
}
