package io.nekohasekai.sfa.flutter

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitDatabaseTest {
    private fun varint(out: ByteArrayOutputStream, value: BigInteger) {
        var rest = value
        while (true) {
            val byte = rest.and(BigInteger.valueOf(0x7f)).toInt()
            rest = rest.shiftRight(7)
            if (rest.signum() == 0) {
                out.write(byte)
                return
            }
            out.write(byte or 0x80)
        }
    }

    private fun ranges(out: ByteArrayOutputStream, entries: List<Triple<BigInteger, BigInteger, Int>>) {
        varint(out, BigInteger.valueOf(entries.size.toLong()))
        var prev = BigInteger.ZERO
        for ((start, end, index) in entries) {
            varint(out, start - prev)
            varint(out, end - start)
            varint(out, BigInteger.valueOf(index.toLong()))
            prev = end + BigInteger.ONE
        }
    }

    private fun fixture(gzip: Boolean = true): ByteArray {
        val raw = ByteArrayOutputStream()
        raw.write("SBRGEO1\n".toByteArray(Charsets.US_ASCII))
        varint(raw, BigInteger.ONE)
        raw.write("MO".toByteArray(Charsets.US_ASCII))
        val name = "澳门".toByteArray(Charsets.UTF_8)
        varint(raw, BigInteger.valueOf(name.size.toLong()))
        raw.write(name)
        raw.write(byteArrayOf(0x08, 0xa7.toByte())) // 2215 -> 22.15
        raw.write(byteArrayOf(0x2c, 0x57)) // 11351 -> 113.51
        varint(raw, BigInteger.ONE)
        val org = "China Telecom (macau) Company".toByteArray(Charsets.UTF_8)
        varint(raw, BigInteger.valueOf(org.size.toLong()))
        raw.write(org)
        fun ip(text: String) = BigInteger(1, InetAddress.getByName(text).address)
        val v4 = listOf(Triple(ip("202.175.0.0"), ip("202.175.255.255"), 0))
        val v6 = listOf(Triple(ip("2400:3200::"), ip("2400:3200:ffff:ffff:ffff:ffff:ffff:ffff"), 0))
        ranges(raw, v4); ranges(raw, v6); ranges(raw, v4); ranges(raw, v6)
        if (!gzip) return raw.toByteArray()
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(raw.toByteArray()) }
        return gz.toByteArray()
    }

    @Test
    fun lookupBundledRanges() {
        val bytes = fixture()
        val db = ExitDatabase { bytes.inputStream() }
        val v4 = db.lookup(InetAddress.getByName("202.175.1.2"))
        assertEquals("澳门", v4["country"])
        assertEquals("China Telecom (macau) Company", v4["org"])
        assertEquals(22.15, v4["latitude"] as Double, 0.001)
        assertEquals(113.51, v4["longitude"] as Double, 0.001)
        val v6 = db.lookup(InetAddress.getByName("2400:3200::1"))
        assertEquals("澳门", v6["country"])
        assertTrue(db.lookup(InetAddress.getByName("192.0.2.1")).isEmpty())
        assertEquals("2026-12", db.edition())
    }

    // AAPT unpacks *.gz assets into the APK as the raw payload
    // (exit-geo.bin); the bundled database must load in that form too,
    // or the proxy card shows 位置未知 on device.
    @Test
    fun lookupUnpackedAsset() {
        val bytes = fixture(gzip = false)
        val db = ExitDatabase { bytes.inputStream() }
        // Range boundaries and a changed exit address on the same instance.
        assertEquals("澳门", db.lookup(InetAddress.getByName("202.175.0.0"))["country"])
        assertEquals("澳门", db.lookup(InetAddress.getByName("202.175.255.255"))["country"])
        assertTrue(db.lookup(InetAddress.getByName("202.176.0.0")).isEmpty())
        assertEquals(
            "China Telecom (macau) Company",
            db.lookup(InetAddress.getByName("202.175.9.9"))["org"],
        )
    }
}
