package com.sbr.nativeapp

import androidx.test.platform.app.InstrumentationRegistry
import com.sbr.box.core.SingBoxNative as Native
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class BatchSixDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun liveDnsCache() {
        // A local hosts transport is sufficient to exercise the real Hub,
        // LRU, pagination and deletion. No VPN or external DNS is involved.
        val config = """{"dns":{"servers":[{"type":"hosts","tag":"local","predefined":{
            "one.invalid":"192.0.2.1","two.invalid":"192.0.2.2"}}],"final":"local"},
            "outbounds":[{"type":"direct"}]}"""
        val service = Native.nativeCreate(config, null)
        val folder = File(context.cacheDir, UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            Native.nativeSetWorkingDirectory(service, folder.path)
            Native.nativeStart(service)
            fun query(name: String) {
                Native.nativeUiQueryDns(service, JSONObject().put("domain", name).put("recordType", "A").toString())
            }
            fun page(offset: Int) = DnsSnapshot(0, emptyList(), offset)
                .append(Native.nativeUiDnsCache(service, offset, 1))
            query("one.invalid")
            query("two.invalid")
            val recent = page(0)
            assertEquals(2, recent.total)
            val other = page(1).rows.single()
            assertTrue(other.matches("192.0.2.1"))
            assertTrue(Native.nativeUiRemoveDnsCacheEntry(service, other.id))
            assertFalse(Native.nativeUiRemoveDnsCacheEntry(service, other.id))
            assertEquals(recent.rows.single().id, page(0).rows.single().id)
            assertEquals(1, page(0).total)
            query("one.invalid")
            assertFalse(Native.nativeUiRemoveDnsCacheEntry(service, other.id))
            assertEquals(2, page(0).total)
            Native.nativeUiClearDnsCache(service)
            assertEquals(0, page(0).total)
        } finally {
            runCatching { Native.nativeStop(service) }
            Native.nativeDestroy(service)
            folder.deleteRecursively()
        }
    }

    @Test fun validateCandidateWithPinnedCore() {
        val root = JSONObject("""{"outbounds":[{"type":"direct","tag":"A"},
            {"type":"selector","tag":"P","outbounds":["A"],"default":"A"}]}""")
        val node = NodeSchemas.find("block", false).initial().put("tag", "B")
        Document.saveNode(root, EntryRef(Page.NODES), node, setOf(1))
        Native.nativeCheckConfig(Config.runtime(root.toString(), null))
        val entry = EntryRef(Page.NODES, 2)
        assertTrue(Document.memberships(root, entry).single().checked)
        Document.saveNode(root, entry, JSONObject().put("type", "block").put("tag", "C"), emptySet())
        Native.nativeCheckConfig(Config.runtime(root.toString(), null))
        assertFalse(Document.memberships(root, entry).single().checked)
    }

    /** Run via native/tools/check-subscription.py on a dedicated emulator.
     * Only this test process trusts the disposable loopback certificate. */
    @Test fun loopbackSubscription() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("loopback") == "true")
        val cert = File(context.cacheDir, "rs6-test.crt")
        val anchor = cert.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("loopback", anchor)
        }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trust) }
        val ssl = SSLContext.getInstance("TLS").apply { init(null, factory.trustManagers, null) }
        val previous = HttpsURLConnection.getDefaultSSLSocketFactory()
        val storage = Storage(context)
        val oldSelection = storage.selected
        val check: (String) -> String = { Native.nativeCheckConfig(storage.validateRuntime(it)); "" }
        var created: String? = null
        try {
            HttpsURLConnection.setDefaultSSLSocketFactory(ssl.socketFactory)
            val id = storage.download(subscriptionUrl("https://localhost:18463/data"), "测试订阅", check)
            created = id
            fun current() = Storage(context).all().single { it.id == id }
            assertEquals(30L, current().subscription?.used)
            storage.rename(id, "保留名称")
            storage.selected = oldSelection
            storage.refresh(current(), check)
            val refreshed = current()
            assertEquals(52L, refreshed.subscription?.used)
            assertEquals(200L, refreshed.subscription?.total)
            assertEquals(1893456000L, refreshed.subscription?.expire)
            assertEquals("保留名称", refreshed.name)
            assertEquals(oldSelection, storage.selected)
            val text = storage.read(id)
            assertTrue(text.contains("second"))
            assertFalse(text.contains("localhost") || text.contains("userinfo"))
            repeat(3) {
                assertTrue(runCatching { storage.refresh(refreshed, check) }.isFailure)
                assertEquals(refreshed, current())
                assertEquals(text, storage.read(id))
            }
            storage.refresh(refreshed, check)
            assertNotNull(current().subscription)
            assertNull(current().subscription?.used)
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(previous)
            created?.let { storage.delete(it) }
            storage.selected = oldSelection
            cert.delete()
        }
    }
}
