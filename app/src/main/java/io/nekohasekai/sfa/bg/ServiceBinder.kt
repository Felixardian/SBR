package io.nekohasekai.sfa.bg

import android.os.ParcelFileDescriptor
import android.os.RemoteCallbackList
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import io.nekohasekai.sfa.aidl.IService
import io.nekohasekai.sfa.aidl.IServiceCallback
import io.nekohasekai.sfa.constant.Status

internal class ServiceBinder(private val status: MutableLiveData<ServiceStatusSnapshot>) : IService.Stub() {
    private val callbacks = RemoteCallbackList<IServiceCallback>()
    // Bound slow callbacks without blocking Main or calling beginBroadcast
    // concurrently. Old state events yield to newer ones on saturation.
    private val eventExecutor = java.util.concurrent.ThreadPoolExecutor(
        1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
        java.util.concurrent.ArrayBlockingQueue(128),
        java.util.concurrent.ThreadFactory { task ->
            Thread(task, "core-ipc-events").apply { isDaemon = true }
        },
        java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy(),
    )

    private var closed = false
    private val eventSink: (String, String) -> Unit = { type, event ->
        // Keep space for status, alerts and clear/stop notifications.
        if (type == "serviceStopped" || type == "logsCleared" || eventExecutor.queue.remainingCapacity() > 8) {
            broadcast { it.onCoreEvent(event) }
        }
    }

    private val observer = Observer<ServiceStatusSnapshot> { snapshot ->
        broadcast { it.onServiceStatusChanged(snapshot.status.ordinal, snapshot.generation) }
    }

    init {
        CoreIpcServer.attach(eventSink)
        status.observeForever(observer)
    }

    // All broadcasts serialize on eventExecutor: RemoteCallbackList
    // allows only one beginBroadcast at a time. Log lines never enter this queue.
    @Synchronized
    fun broadcast(work: (IServiceCallback) -> Unit) {
        if (closed) return
        eventExecutor.execute { deliver(work) }
    }

    private fun deliver(work: (IServiceCallback) -> Unit) {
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

    override fun getStatus(): Int = BoxService.currentStatus.ordinal

    override fun getStatusSnapshot(): Long {
        val snapshot = BoxService.currentSnapshot
        return (snapshot.generation shl 2) or snapshot.status.ordinal.toLong()
    }

    @Synchronized
    override fun registerCallback(callback: IServiceCallback) {
        if (!closed) callbacks.register(callback)
    }

    override fun unregisterCallback(callback: IServiceCallback?) {
        callbacks.unregister(callback)
    }

    override fun execute(requestJson: String): ParcelFileDescriptor =
        CoreIpcServer.execute(requestJson)

    // Called by Service.onDestroy on main, as required by LiveData.
    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        status.removeObserver(observer)
        CoreIpcServer.detach(eventSink)
        // No producer can enqueue behind this barrier. Finish accepted
        // broadcasts before kill(), without waiting on the main thread.
        eventExecutor.execute { callbacks.kill() }
        eventExecutor.shutdown()
    }
}
