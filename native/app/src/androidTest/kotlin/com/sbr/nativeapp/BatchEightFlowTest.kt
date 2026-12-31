package com.sbr.nativeapp

import android.content.ContentValues
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class BatchEightFlowTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val context = runner.targetContext

    @Test fun importFromContentProvider() {
        assumeTrue(Build.VERSION.SDK_INT >= 29 && InstrumentationRegistry.getArguments().getString("batch8") == "true")
        val store = Storage(context)
        check(store.all().isEmpty())
        val resolver = context.contentResolver
        val label = "RsTest-" + UUID.randomUUID()
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$label.json")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        val before = store.selected
        var created: String? = null
        try {
            BatchSevenDeviceTest().withCore { core ->
                val sample = """{"outbounds":[{"type":"direct","tag":"local"}]}"""
                resolver.openOutputStream(uri, "wt")!!.use { it.write(sample.toByteArray()) }
                val id = store.importProfile(uri, core::validate)
                created = id
                assertEquals(id, store.selected)
                assertTrue(store.read(id) == sample)
                resolver.openOutputStream(uri, "wt")!!.use { it.write("{".toByteArray()) }
                assertTrue(runCatching { store.importProfile(uri, core::validate) }.isFailure)
                assertEquals(1, store.all().size)
                assertEquals(id, store.selected)
                assertTrue(store.read(id) == sample)
            }
        } finally {
            resolver.delete(uri, null, null)
            created?.let { store.delete(it) }
            store.selected = before
        }
    }

    // This opt-in test needs an empty emulator with Android VPN consent already granted.
    @Test fun liveTunnel() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("live8") == "true")
        check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk"))
        val store = Storage(context)
        check(store.all().isEmpty())
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val hits = AtomicInteger()
        val worker = kotlin.concurrent.thread(isDaemon = true) {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 3000
                        socket.getInputStream().bufferedReader().readLine()
                        hits.incrementAndGet()
                        socket.getOutputStream().write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".toByteArray())
                    }
                } catch (_: java.io.IOException) { }
            }
        }
        fun await(label: String, predicate: () -> Boolean) {
            repeat(120) { if (predicate()) return; SystemClock.sleep(250) }
            fail("Timed out waiting for $label")
        }
        try {
            BatchSevenDeviceTest().withCore { core ->
                val doc = """{"outbounds":[{"type":"direct","tag":"a"},{"type":"direct","tag":"b"},
                    {"type":"selector","tag":"pick","outbounds":["a","b"],"default":"a"},
                    {"type":"urltest","tag":"local","outbounds":["a","b"],"url":"http://127.0.0.1:${server.localPort}/test"},
                    {"type":"block","tag":"stop"}],"route":{"final":"stop"}}"""
                val id = store.importJson(doc, "Local", core::validate)
                fun group(tag: String): DelayGroup? {
                    val rows = JSONArray(core.rows("group"))
                    return List(rows.length()) { DelayGroup.read(rows.getJSONArray(it)) }.find { it.name == tag }
                }
                try {
                    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                        await("ready") {
                            var ready = false
                            scenario.onActivity { ready = it.ready && it.profile?.id == id }
                            ready
                        }
                        scenario.onActivity { it.toggle() }
                        await("VPN") { core.phase() == Phase.RUNNING.name }
                        await("groups") { group("pick")?.selected == "a" }
                        assertTrue(core.operate("select", "pick", "b"))
                        await("switch") { group("pick")?.selected == "b" }
                        val snapshot = JSONObject(core.snapshot(true))
                        assertTrue(snapshot.getJSONArray("logs").length() > 0)
                        assertTrue(core.operate("urltest", "local", snapshot.getLong("since").toString()))
                        await("probe") { group("local")?.status == "done" }
                        assertTrue("missing HTTP probe", hits.get() > 0)
                        assertTrue("no runtime delay", group("local")!!.delays.isNotEmpty())
                        scenario.onActivity { it.open(Page.LOGS) }
                        await("events") {
                            var events = false
                            scenario.onActivity { events = it.state.logs.isNotEmpty() }
                            events
                        }
                    }
                } finally {
                    core.disconnect()
                    await("disconnect") { core.phase() == Phase.OFF.name }
                    store.delete(id)
                }
            }
        } finally { server.close(); worker.join(3500) }
    }
}
