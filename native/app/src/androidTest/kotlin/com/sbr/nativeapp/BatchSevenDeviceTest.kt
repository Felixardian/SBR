package com.sbr.nativeapp

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BatchSevenDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val id get() = UUID.randomUUID().toString()

    private fun usingVault(block: (DavVault, File, DavAccount) -> Unit) {
        val alias = "dav-test-$id"
        val vault = DavVault(context, alias)
        val file = File(context.noBackupFilesDir, alias)
        val account = DavAccount("https://example.org/$id.json", id, id)
        try { vault.save(account); block(vault, file, account) }
        finally { vault.clear() }
    }
    @Test fun readEncryptedAccount() = usingVault { vault, file, account ->
        val stored = file.readBytes().decodeToString()
        assertFalse(stored.contains(account.user))
        assertFalse(stored.contains(account.address))
        assertFalse(stored.contains(account.password))
        val restored = checkNotNull(vault.read())
        assertTrue(account.authorization() == restored.authorization())
        assertTrue(account.address == restored.address)
    }
    @Test fun freshIvOnSave() = usingVault { vault, file, account ->
        val before = file.readBytes()
        vault.save(account)
        assertFalse(before.contentEquals(file.readBytes()))
    }
    @Test fun invalidLocalDataRefused() = usingVault { vault, file, _ ->
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)
        assertTrue(runCatching { vault.read() }.isFailure)
    }
    @Test fun forgetCredentials() = usingVault { vault, file, _ ->
        vault.clear()
        assertNull(vault.read())
        assertFalse(file.exists())
    }

    internal fun withCore(action: (ICore) -> Unit) {
        val ready = CountDownLatch(1)
        var core: ICore? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                core = ICore.Stub.asInterface(service)
                ready.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName) { core = null }
        }
        assertTrue(context.bindService(Intent(context, CoreBinderService::class.java), connection, Context.BIND_AUTO_CREATE))
        try { assertTrue(ready.await(12, TimeUnit.SECONDS)); action(requireNotNull(core)) }
        finally { context.unbindService(connection) }
    }
    @Test fun rejectedRestoreInvisible() {
        val store = Storage(context)
        val current = store.selected
        val prior = store.all()
        assertTrue(runCatching {
            store.importJson("""{"outbounds":[]}""", "test") {
                assertEquals(prior, store.all())
                "rejected"
            }
        }.isFailure)
        assertEquals(prior, store.all())
        assertEquals(current, store.selected)
    }
    @Test fun invalidRestoreRejectedBeforeCore() {
        var called = false
        val result = runCatching {
            Storage(context).importJson("""{"outbounds":[],"outbounds":[]}""", null) { called = true; "" }
        }
        assertTrue(result.isFailure)
        assertFalse(called)
    }
    @Test fun offlineProbeRefused() = withCore { core ->
        if (core.phase() == Phase.OFF.name) assertFalse(core.operate("urltest", "local", "0"))
    }
    @Test fun invalidQrNeverWrites() = withCore { core ->
        val store = Storage(context)
        val prior = store.all()
        assertTrue(runCatching { prepareImport(context, core, "invalid", null) }.isFailure)
        assertEquals(prior, store.all())
    }
    @Test fun completeDocumentRecognized() = withCore { core ->
        val text = """{"outbounds":[{"type":"direct","tag":"local"}]}"""
        val prepared = prepareImport(context, core, text, null)
        assertTrue(prepared.isConfig)
        assertEquals(text, prepared.json)
        assertEquals(0, Config.summarize(JSONObject(prepared.json)).nodes)
    }
}
