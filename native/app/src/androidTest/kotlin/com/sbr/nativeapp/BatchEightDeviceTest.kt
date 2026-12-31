package com.sbr.nativeapp

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.util.UUID

class BatchEightDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun encryptedServers() {
        val alias = "test-${UUID.randomUUID()}"
        val secret = UUID.randomUUID().toString()
        val book = ServerBook(context, alias)
        try {
            book.update(null, "lab", "box.example:9090", secret, false)
            val info = ServerBook(context, alias).list().single()
            assertTrue(info.protected)
            val disk = File(context.noBackupFilesDir, alias).readText()
            assertFalse(disk.contains(secret) || disk.contains(info.address))
            book.update(info.id, "other", info.address, "", false)
            assertTrue(book.list().single().protected)
            assertTrue(runCatching { book.update(null, "", info.address, "", false) }.isFailure)
            book.update(info.id, "", "lab.example:9000", "", false)
            assertFalse(book.list().single().protected)
            book.update(info.id, "lab", info.address, secret, false)
            book.update(info.id, "lab", info.address, "", true)
            assertFalse(book.list().single().protected)
            book.remove(info.id)
            assertTrue(book.list().isEmpty())
        } finally { LocalVault(context, alias).clear() }
    }

    private fun loopback(action: suspend (String) -> Unit) {
        val port = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort.toString() }
        val exe = File(context.applicationInfo.nativeLibraryDir, "libiperf3.so")
        val builder = ProcessBuilder(exe.absolutePath, "-s", "-B", "127.0.0.1", "-p", port)
        builder.environment()["TMPDIR"] = context.cacheDir.absolutePath
        builder.redirectOutput(ProcessBuilder.Redirect.to(File("/dev/null")))
        builder.redirectError(ProcessBuilder.Redirect.to(File("/dev/null")))
        val server = builder.start()
        try {
            SystemClock.sleep(500)
            assertTrue("server unavailable", server.isAlive)
            runBlocking { action(port) }
        } finally {
            server.destroyForcibly().waitFor()
            server.inputStream.close()
            server.outputStream.close()
            server.errorStream.close()
        }
    }

    @Test fun tcpBothWays() = loopback { port ->
        for (reverse in listOf(false, true)) {
            val r = runPerf(context, PerfRequest("127.0.0.1", port, "1", "2", reverse))
            assertTrue(r.bytes > 0 && r.sent > 0 && r.received > 0)
            delay(500)
        }
    }

    @Test fun udpBothWays() = loopback { port ->
        for (reverse in listOf(false, true)) {
            val r = runPerf(context, PerfRequest("127.0.0.1", port, "1", "1", reverse, "4"))
            assertTrue(r.bytes > 0 && r.received > 0)
            assertNotNull(r.loss)
            assertNotNull(r.jitter)
            delay(500)
        }
    }

    @Test fun cancellable() = loopback { port ->
        val start = SystemClock.elapsedRealtime()
        withTimeoutOrNull(600) { runPerf(context, PerfRequest("127.0.0.1", port, "30", "1", false)) }
            ?.let { fail("expected cancellation") }
        assertTrue(SystemClock.elapsedRealtime() - start < 5000)
    }

    @Test fun hostInterop() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("interop") == "true")
        runBlocking {
            val report = runPerf(context, PerfRequest("127.0.0.1", "18527", "2", "1", true))
            assertTrue(report.bytes > 0 && report.received > 0 && report.sent > 0)
            println("iPerf3 receive Mbps = ${report.received}")
        }
    }
}
