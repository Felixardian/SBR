package io.nekohasekai.sfa.database.preference

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class RoomPreferenceDataStoreTest {
    private class BlockingDao : KeyValueEntity.Dao {
        val rows = linkedMapOf<String, KeyValueEntity>(
            "existing" to KeyValueEntity("existing").put("kept"),
            "started" to KeyValueEntity("started").put(false),
        )
        val loadStarted = CountDownLatch(1)
        val releaseLoad = CountDownLatch(1)
        val loadThread = AtomicReference<Thread>()

        override fun all(): List<KeyValueEntity> {
            loadThread.set(Thread.currentThread())
            loadStarted.countDown()
            check(releaseLoad.await(10, TimeUnit.SECONDS)) { "load was never released" }
            return synchronized(rows) { rows.values.toList() }
        }

        override fun get(key: String): KeyValueEntity? = synchronized(rows) { rows[key] }

        override fun put(value: KeyValueEntity): Long {
            synchronized(rows) { rows[value.key] = value }
            return 1L
        }

        override fun putAll(values: List<KeyValueEntity>) {
            synchronized(rows) { values.forEach { rows[it.key] = it } }
        }

        override fun delete(key: String): Int =
            synchronized(rows) { if (rows.remove(key) == null) 0 else 1 }

        override fun reset(): Int = synchronized(rows) {
            val size = rows.size
            rows.clear()
            size
        }

        override fun insert(list: List<KeyValueEntity>) = putAll(list)
    }

    @Test
    fun writeBeforeInitializeNeverQueriesRoomSynchronously() = runBlocking {
        val dao = BlockingDao()
        val store = RoomPreferenceDataStore { dao }

        // VPNService.onStartCommand in a fresh :core process:
        // this write lands on the main thread before the async
        // initialize() load has run. It must queue behind the
        // load instead of triggering it synchronously (Room
        // throws IllegalStateException on the main thread).
        store.putBoolean("started", true)
        assertTrue(dao.loadStarted.await(5, TimeUnit.SECONDS))
        assertFalse(dao.loadThread.get() === Thread.currentThread())
        // Optimistic value is visible while the load is blocked.
        assertEquals(true, store.getBoolean("started"))

        dao.releaseLoad.countDown()
        withTimeout(5_000) {
            store.initialize()
            store.flush()
        }
        // Load did not clobber the queued write, and unrelated
        // durable values survived it.
        assertEquals(true, store.getBoolean("started"))
        assertEquals("kept", store.getString("existing"))
        assertEquals(true, dao.rows["started"]?.boolean)
    }
}
