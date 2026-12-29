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
    private val eventExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "core-ipc-events").apply { isDaemon = true }
    }

    private var closed = false
    private val logs = PendingLogs()
    private var logTask = false
    private val eventSink: (String, String) -> Unit = { type, event ->
        synchronized(this) {
            if (!closed) {
                if (type == "log") {
                    logs.offer(event)
                    scheduleLogs()
                } else {
                    if (type == "logsCleared") logs.clear()
                    broadcast { it.onCoreEvent(event) }
                }
            }
        }
    }

    // At most one queued log batch. Rescheduling at the back gives
    // lifecycle events priority without concurrent beginBroadcast calls.
    private fun scheduleLogs() {
        if (logTask || closed || logs.empty) return
        logTask = true
        eventExecutor.execute {
            val batch = synchronized(this) { logs.take() }
            try {
                if (batch != null) deliver { it.onCoreEvent(batch) }
            } finally {
                synchronized(this) {
                    logTask = false
                    scheduleLogs()
                }
            }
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
    // allows only one beginBroadcast at a time, and core log events
    // must not queue behind main-thread work.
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
        eventExecutor.execute {
            try {
                while (true) {
                    val batch = synchronized(this) { logs.take() } ?: break
                    deliver { it.onCoreEvent(batch) }
                }
            } finally {
                callbacks.kill()
            }
        }
        eventExecutor.shutdown()
    }
}

// Called only under the owning binder monitor. Input is already encoded
// JSON. Bound both UTF-16 payload size and entry count per Binder call.
// Overflow is visible to the UI; the independent RustCore ring remains intact.
internal class PendingLogs {
    private val queue = ArrayDeque<String>()
    private var chars = 0
    private var dropped = 0L
    val empty get() = queue.isEmpty() && dropped == 0L

    fun clear() {
        queue.clear()
        chars = 0
        dropped = 0
    }

    fun offer(json: String) {
        if (json.length > 32_768) {
            dropped++
            return
        }
        while (queue.size >= 256 || chars + json.length > 262_144) {
            chars -= queue.removeFirst().length
            dropped++
        }
        queue.addLast(json)
        chars += json.length
    }

    fun take(): String? {
        if (empty) return null
        val batch = StringBuilder()
        batch.append("""{"type":"logBatch","dropped":$dropped,"entries":[""")
        dropped = 0
        var count = 0
        while (queue.isNotEmpty() && count < 32) {
            if (count > 0 && batch.length + queue.first().length > 32_768) break
            if (count++ > 0) batch.append(',')
            val entry = queue.removeFirst()
            chars -= entry.length
            batch.append(entry)
        }
        return batch.append("]}").toString()
    }
}
