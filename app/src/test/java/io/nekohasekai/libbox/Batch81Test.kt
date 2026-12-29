package io.nekohasekai.libbox

import android.os.IBinder
import io.nekohasekai.sfa.aidl.IService
import io.nekohasekai.sfa.bg.PendingLogs
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class Batch81Test {
    @Test
    fun stopEventIsIndependentFromStopAndDestroy() {
        val state = StopState()
        repeat(50) { run ->
            state.begin()
            if (run % 2 == 0) assertTrue(state.claimEvent()) // reload failure
            assertTrue(state.claimStop())
            assertFalse(state.claimStop())
            assertEquals(run % 2 != 0, state.claimEvent())
            assertFalse(state.claimEvent()) // destroy fallback
        }
    }

    @Test
    fun sharedSnapshotExpiresInvalidatesAndRetries() {
        var now = 0L
        var calls = 0
        val window = ConnectionWindow({ now }) {
            calls++
            if (calls == 3) error("transient")
            calls.toString()
        }
        assertEquals("1", window.read())
        now += 99_999_999
        assertEquals("1", window.read())
        now++
        assertEquals("2", window.read())
        window.invalidate()
        assertTrue(runCatching { window.read() }.isFailure)
        assertEquals("4", window.read())
        assertEquals("5", ConnectionWindow({ now }) { (++calls).toString() }.read())
    }

    @Test
    fun concurrentReadersShareOnlyOneNativeRead() {
        val calls = AtomicInteger()
        val window = ConnectionWindow({ 0L }) { calls.incrementAndGet().toString() }
        val pool = Executors.newFixedThreadPool(8)
        try {
            val futures = List(50) { pool.submit<String> { window.read() } }
            futures.forEach { assertEquals("1", it.get(5, TimeUnit.SECONDS)) }
            assertEquals(1, calls.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun boundedLogBatchesKeepOrderAndExposeLoss() {
        val queue = PendingLogs()
        repeat(300) { queue.offer(JSONObject().put("i", it).toString()) }
        val delivered = mutableListOf<Int>()
        var skipped = 0
        while (!queue.empty) {
            val batch = JSONObject(checkNotNull(queue.take()))
            skipped += batch.getInt("dropped")
            val entries = batch.getJSONArray("entries")
            assertTrue(entries.length() <= 32)
            repeat(entries.length()) { delivered += entries.getJSONObject(it).getInt("i") }
        }
        assertEquals(44, skipped)
        assertEquals((44 until 300).toList(), delivered)
        queue.offer("x".repeat(33_000))
        assertEquals(1, JSONObject(checkNotNull(queue.take())).getInt("dropped"))
        queue.offer("{}")
        queue.clear()
        assertNull(queue.take())
    }

    private fun service(): IService {
        val loader = javaClass.classLoader
        val binder = Proxy.newProxyInstance(loader, arrayOf(IBinder::class.java)) { _, _, _ -> null }
        return Proxy.newProxyInstance(loader, arrayOf(IService::class.java)) { _, method, _ ->
            if (method.name == "asBinder") binder else error(method.name)
        } as IService
    }

    @Test
    fun oldDeathCannotRetireNewBindingOrReuseRefreshToken() {
        val a = Any()
        val b = Any()
        val c = Any()
        val first = service()
        try {
            assertTrue(CoreIpcClient.publish(a, first))
            val token = CoreIpcClient.boundService
            assertFalse(CoreIpcClient.publish(b, first))
            assertTrue(CoreIpcClient.unpublish(b))
            assertNotSame(token, CoreIpcClient.boundService)
            assertTrue(CoreIpcClient.isEventSource(a))
            assertTrue(CoreIpcClient.publish(c, service()))
            assertFalse(CoreIpcClient.unpublish(a, died = true))
            assertTrue(CoreIpcClient.isEventSource(c))
        } finally {
            listOf(a, b, c).forEach { CoreIpcClient.unpublish(it) }
        }
    }
}
