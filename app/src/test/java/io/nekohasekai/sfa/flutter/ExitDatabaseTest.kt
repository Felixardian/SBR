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

    private fun fixtureV2(): ByteArray {
        val raw = ByteArrayOutputStream()
        raw.write("SBRGEO2\n".toByteArray(Charsets.US_ASCII))
        varint(raw, BigInteger.ONE)
        raw.write("JP".toByteArray(Charsets.US_ASCII))
        val country = "日本".toByteArray(Charsets.UTF_8)
        varint(raw, BigInteger.valueOf(country.size.toLong()))
        raw.write(country)
        raw.write(byteArrayOf(0x0e, 0x74)) // centroid 36.68
        raw.write(byteArrayOf(0x35, 0x3c)) // 136.28
        varint(raw, BigInteger.ONE) // one city
        varint(raw, BigInteger.ZERO) // country index
        val city = "东京".toByteArray(Charsets.UTF_8)
        varint(raw, BigInteger.valueOf(city.size.toLong()))
        raw.write(city)
        raw.write(byteArrayOf(0x0d, 0xf0.toByte())) // 35.68
        raw.write(byteArrayOf(0x36, 0x95.toByte())) // 139.73
        varint(raw, BigInteger.ONE)
        val org = "Example ISP".toByteArray(Charsets.UTF_8)
        varint(raw, BigInteger.valueOf(org.size.toLong()))
        raw.write(org)
        fun ip(text: String) = BigInteger(1, InetAddress.getByName(text).address)
        val v4 = listOf(Triple(ip("203.0.113.0"), ip("203.0.113.255"), 0))
        val v6 = listOf(Triple(ip("2001:db8::"), ip("2001:db8:ffff:ffff:ffff:ffff:ffff:ffff"), 0))
        ranges(raw, v4); ranges(raw, v6); ranges(raw, v4); ranges(raw, v6)
        ranges(raw, v4) // city IPv4 ranges, index-delta encoded (0)
        // City IPv6 ranges are keyed by the top 64 bits: 2001:db8::/32
        // is hi=0x20010db800000000, span 0, city index delta 0.
        varint(raw, BigInteger.ONE)
        varint(raw, BigInteger("20010db800000000", 16))
        varint(raw, BigInteger.ZERO)
        varint(raw, BigInteger.ZERO)
        return raw.toByteArray()
    }

    @Test
    fun lookupCityRangesV2() {
        val bytes = fixtureV2()
        val db = ExitDatabase { bytes.inputStream() }
        val hit = db.lookup(InetAddress.getByName("203.0.113.9"))
        assertEquals("日本", hit["country"])
        assertEquals("东京", hit["city"])
        assertEquals("Example ISP", hit["org"])
        // Marker lands on city coordinates, not the country centroid.
        assertEquals(35.68, hit["latitude"] as Double, 0.001)
        assertEquals(139.73, hit["longitude"] as Double, 0.001)
        assertEquals("东京", db.lookup(InetAddress.getByName("2001:db8::1"))["city"])
        assertTrue(db.lookup(InetAddress.getByName("192.0.2.1")).isEmpty())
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

    @Test
    fun cachedMappingSurvivesReopenAndRejectsStaleOrTruncatedFiles() {
        val dir = java.nio.file.Files.createTempDirectory("geo-test").toFile()
        try {
            val bytes = fixtureV2()
            val packed = ByteArrayOutputStream()
            GZIPOutputStream(packed).use { it.write(bytes) }
            val ip = InetAddress.getByName("203.0.113.9")
            val first = ExitDatabase(dir, 1) { packed.toByteArray().inputStream() }
            assertEquals("东京", first.lookup(ip)["city"])
            val file = dir.listFiles()!!.single()
            val next = ExitDatabase(dir, 1) { throw AssertionError("warm cache reopened asset") }
            assertEquals("东京", next.lookup(InetAddress.getByName("2001:db8::1"))["city"])
            // Replace the file, never truncate a live mapping in place.
            assertTrue(file.delete())
            file.writeBytes(byteArrayOf(1, 2))
            assertEquals("东京", ExitDatabase(dir, 1) { bytes.inputStream() }.lookup(ip)["city"])
            val updated = ExitDatabase(dir, 2) { fixture(false).inputStream() }
            assertTrue(updated.lookup(ip).isEmpty())
            assertEquals("澳门", updated.lookup(InetAddress.getByName("202.175.0.0"))["country"])
            assertEquals("东京", first.lookup(ip)["city"])
            assertEquals(1, dir.listFiles()!!.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sparseIndexRestartsAcrossBlocksWindowsAndDictionaryEntries() {
        val raw = ByteArrayOutputStream()
        raw.write("SBRGEO2\n".toByteArray())
        fun n(value: Int) = varint(raw, BigInteger.valueOf(value.toLong()))
        n(1)
        raw.write("ZZ".toByteArray())
        n(1); raw.write('Z'.code); raw.write(ByteArray(4))
        n(130)
        repeat(130) { i ->
            n(0)
            val label = "city-$i".toByteArray()
            n(label.size); raw.write(label); raw.write(ByteArray(4))
        }
        n(0) // organizations
        repeat(4) { n(0) }
        n(30000)
        repeat(30000) { i ->
            n(if (i == 0) 0 else 1) // single address, then a gap
            n(0)
            n(if (i % 2 == 0) 258 else 257) // alternate IDs 129 and 0
        }
        n(0)
        val bytes = raw.toByteArray()
        val db = ExitDatabase { bytes.inputStream() }
        fun ip(x: Int) = InetAddress.getByAddress(byteArrayOf(0, 0, (x ushr 8).toByte(), x.toByte()))
        for (i in listOf(0, 1, 1023, 1024, 1025, 2048, 29998, 29999)) {
            assertEquals(if (i % 2 == 0) "city-129" else "city-0", db.lookup(ip(i * 2))["city"])
            assertTrue(db.lookup(ip(i * 2 + 1)).isEmpty())
        }
        assertTrue(ExitDatabase { bytes.copyOf(1000).inputStream() }.lookup(ip(0)).isEmpty())
    }

    @Test
    fun bundledAssetDecodesWithBoundedReadsAndConcurrentLookups() {
        val file = java.io.File("src/main/assets", ExitDatabase.ASSET)
        val db = ExitDatabase {
            object : java.io.FilterInputStream(file.inputStream()) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    assertTrue("oversized stream read", len <= 65536)
                    return super.read(b, off, len)
                }
            }
        }
        val addresses = listOf(
            InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1)),
            InetAddress.getByName("2001:db8::1"),
        )
        val expected = addresses.map { db.lookup(it) }
        assertTrue(expected.first().containsKey("country"))
        val workers = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val reads = List(64) { i -> workers.submit<Map<String, Any>> { db.lookup(addresses[i % 2]) } }
            reads.forEachIndexed { i, result -> assertEquals(expected[i % 2], result.get()) }
        } finally {
            workers.shutdownNow()
        }
    }
}
