package com.sbr.nativeapp

import com.google.zxing.BarcodeFormat
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URL
import java.security.cert.Certificate
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

class BatchSevenTest {
    private val site = "https://example.org/dir/file.json"
    private val token get() = UUID.randomUUID().toString()
    private fun rejected(block: () -> Any?) = assertTrue(runCatching(block).isFailure)

    @Test fun secureSubscription() = assertEquals(site, subscriptionAddress(" $site#name ")?.toString())
    @Test fun wrapperPreservesEncodedQuery() {
        val uri = "sing-box://import-remote-profile?url=https%3A%2F%2Fexample.org%2Fa%3Fx%3D1%26y%3D2&name=test"
        assertEquals("https://example.org/a?x=1&y=2", subscriptionAddress(uri)?.toString())
    }
    @Test fun repeatedAddressRejected() = rejected { subscriptionAddress("clash://install-config?url=$site&url=$site") }
    @Test fun noPlainHttp() = rejected { subscriptionAddress("http://example.org") }
    @Test fun forbidUserInfo() = rejected { httpsUrl("https://user@example.org/") }
    @Test fun forbidBadPort() = rejected { httpsUrl("https://example.org:70000/") }
    @Test fun forbidBackslash() = rejected { httpsUrl("https://example.org/a\\b") }
    @Test fun forbidNewline() = rejected { httpsUrl(site + "\nother") }
    @Test fun forbidHostlessUrl() = rejected { httpsUrl("https:///missing") }
    @Test fun localDocumentDoesNotFetch() = assertNull(subscriptionAddress("""{"outbounds":[]}"""))
    @Test fun maximumInput() = assertEquals(Config.LIMIT, readLimited(ByteArray(Config.LIMIT) { 65 }.inputStream()).length)
    @Test fun oversizedStreamRejected() = rejected { readLimited(ByteArray(Config.LIMIT + 1).inputStream()) }
    @Test fun emptyDownloadRejected() = rejected { readLimited(ByteArray(0).inputStream()) }
    @Test fun badUtf8Rejected() = rejected { readLimited(byteArrayOf(-1).inputStream()) }
    @Test fun unicodeSurvives() = assertEquals("测试", readLimited("测试".byteInputStream()))
    @Test fun davRejectsQuery() = rejected { DavAccount("$site?x=1", token, token) }
    @Test fun davRejectsFragment() = rejected { DavAccount("$site#x", token, token) }
    @Test fun davRejectsDirectory() = rejected { DavAccount("$site/", token, token) }
    @Test fun davRejectsAmbiguousUser() = rejected { DavAccount(site, "a:b", token) }
    @Test fun davRejectsEmptyPassword() = rejected { DavAccount(site, token, "") }
    @Test fun davRejectsControlCharacter() = rejected { DavAccount(site, token, token + "\r") }
    @Test fun noCredentialInString() {
        val account = DavAccount(site, token, token)
        assertFalse(account.toString().contains(account.password))
        assertFalse(account.toString().contains(account.user))
        assertFalse(account.toString().contains(site))
        assertTrue(account.authorization().startsWith("Basic "))
    }
    @Test fun noExceptionBodyInError() {
        val secret = token
        assertFalse(davError(java.io.IOException(secret)).contains(secret))
        assertFalse(davError(Exception(secret)).contains(secret))
    }

    private class Server(val status: Int, val length: Long = -1) : HttpsURLConnection(URL("https://example.org/")) {
        val output = ByteArrayOutputStream()
        var closed = false
        override fun connect() = Unit
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getContentLengthLong() = length
        override fun getOutputStream() = output
        override fun getInputStream(): InputStream = "{}".byteInputStream()
        override fun getCipherSuite() = ""
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }
    @Test fun webdavPutIsExact() {
        val content = """{"outbounds":[]}""".toByteArray()
        listOf(200, 201, 204).forEach { code ->
            val server = Server(code)
            val account = DavAccount(site, token, token)
            transfer(URL(site), account.authorization(), content) { server }
            assertEquals("PUT", server.requestMethod)
            assertTrue(server.getRequestProperty("Authorization") == account.authorization())
            assertArrayEquals(content, server.output.toByteArray())
            assertFalse(server.instanceFollowRedirects)
            assertTrue(server.closed)
        }
    }
    @Test fun webdavGetIsExact() {
        val server = Server(200)
        assertEquals("{}", transfer(URL(site), null, null) { server })
        assertEquals("GET", server.requestMethod)
        assertFalse(server.useCaches)
        assertTrue(server.closed)
    }
    @Test fun rejectRedirects() {
        for (code in listOf(301,302,303,307,308)) {
            val server = Server(code)
            rejected { transfer(URL(site), null, null) { server } }
            assertFalse(server.instanceFollowRedirects)
            assertTrue(server.closed)
        }
    }
    @Test fun rejectPartialGet() = rejected { transfer(URL(site), null, null) { Server(206) } }
    @Test fun rejectExcessiveHeader() = rejected { transfer(URL(site), null, null) { Server(200, Config.LIMIT + 1L) } }
    @Test fun authFailureNotSuccess() = rejected { transfer(URL(site), null, "{}".toByteArray()) { Server(401) } }
    @Test fun noEmptyUpload() = rejected { transfer(URL(site), null, byteArrayOf()) { Server(201) } }
    @Test fun serverFailureDisconnects() {
        val server = Server(507)
        rejected { transfer(URL(site), null, byteArrayOf(1)) { server } }
        assertTrue(server.closed)
    }
    private fun group(status: String = "done", count: Int = 5): DelayGroup {
        val list = JSONArray()
        repeat(count) { index ->
            val ms = listOf(null, 18, 0, 18, -1).getOrNull(index)
            list.put(JSONObject().put("tag", "m$index").put("delay_ms", ms))
        }
        val raw = JSONArray().put(JSONObject().put("tag","g").put("selected","m1").put("members", list))
        return DelayGroup.read(JSONArray(groupRows(raw, mapOf("g" to status))).getJSONArray(0))
    }
    @Test fun stableDelaySort() = assertEquals(listOf("m2","m1","m3","m0","m4"), group().ordered(true))
    @Test fun keepOriginalOrder() = assertEquals(List(5) { "m$it" }, group().ordered(false))
    @Test fun showMilliseconds() = assertEquals("18 ms", group().label("m1"))
    @Test fun showUnreachable() = assertEquals("未响应", group().label("m0"))
    @Test fun showUntested() = assertEquals("未测速", group("").label("m0"))
    @Test fun showBusy() = assertEquals("测速中", group("testing").label("m0"))
    @Test fun groupLimit() { val group = group(count = 2500); assertEquals(2000, group.members.size); assertEquals(2500,group.total) }
    @Test fun noTagTruncation() {
        val raw = JSONArray().put(JSONObject().put("tag", "x".repeat(97)))
        assertEquals("[]",groupRows(raw, emptyMap()))
    }
    @Test fun qrRoundTrip() {
        val size = 320
        val bits = QRCodeWriter().encode(site, BarcodeFormat.QR_CODE, size, size)
        val pixels = IntArray(size * size) { if (bits[it % size, it / size]) 0 else -1 }
        assertEquals(site, decodeQr(RGBLuminanceSource(size, size, pixels)))
        assertEquals(site, decodeQr(RGBLuminanceSource(size, size, pixels).invert()))
    }
    @Test fun blankFrame() = assertNull(decodeQr(RGBLuminanceSource(100, 100, IntArray(10000))))
}
