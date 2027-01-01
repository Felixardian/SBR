package io.nekohasekai.sfa.flutter

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.GZIPInputStream

/**
 * Offline DB-IP Lite (CC BY 4.0). The cache contains the original SBRGEO1/2
 * bytes, sparse dictionary/range indexes and an 8-byte footer. Only the
 * directories of the nine tables live on the heap. Absolute reads let two
 * lookups share a mapping without sharing a cursor.
 */
internal class ExitDatabase(
    private val cacheDir: File? = null,
    private val assetVersion: Long? = null,
    private val openAsset: () -> InputStream,
) {
    fun edition(): String = EDITION

    @Volatile private var data: Data? = null

    fun lookup(address: InetAddress): Map<String, Any> = try {
        val db = data ?: synchronized(this) { data ?: load().also { data = it } }
        db.lookup(address.address)
    } catch (_: Exception) {
        // A missing/corrupt offline database must not break the exit card.
        emptyMap()
    }

    private fun load(): Data {
        val cached = if (cacheDir != null && assetVersion != null) {
            File(cacheDir, "exit-geo-$EDITION-$assetVersion.idx1")
        } else null
        if (cached != null && cached.isFile) {
            try {
                return mapped(cached)
            } catch (_: Exception) {
                // A truncated file is rebuilt from the bundled asset below.
            }
        }
        val tmp = File.createTempFile("exit-geo-", ".tmp", cacheDir)
        try {
            // AAPT may already have removed the gzip wrapper and suffix.
            BufferedInputStream(openAsset()).use { input ->
                input.mark(2)
                val gzip = input.read() == 0x1f && input.read() == 0x8b
                input.reset()
                val raw = if (gzip) GZIPInputStream(input, WINDOW) else input
                raw.use { stream -> tmp.outputStream().use { stream.copyTo(it, WINDOW) } }
            }
            // Do the one-time sequential scan through a small window BEFORE
            // mapping. A scan of the live mapping would fault every page in.
            val length = tmp.length()
            require(length in 8..Int.MAX_VALUE.toLong())
            tmp.inputStream().use { input ->
                DataOutputStream(BufferedOutputStream(FileOutputStream(tmp, true))).use { index ->
                    Scanner(input, length.toInt()).build(index)
                    index.writeInt(length.toInt())
                    index.writeInt(FOOTER)
                }
            }
            val db = mapped(tmp)
            if (cached != null && tmp.renameTo(cached)) {
                // Remove only our previous editions, including the .92 city slice.
                cached.parentFile?.listFiles()?.forEach {
                    if (it != cached && it.name.startsWith("exit-geo-") &&
                        (it.name.endsWith(".idx1") ||
                            it.name.startsWith("exit-geo-city-") && it.name.endsWith(".bin"))
                    ) it.delete()
                }
            }
            return db
        } finally {
            tmp.delete()
        }
    }

    private fun mapped(file: File): Data = file.inputStream().use {
        val size = it.channel.size()
        require(size in 16..Int.MAX_VALUE.toLong())
        Data(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, size))
    }

    private class Data(val buf: ByteBuffer) {
        private val end = buf.limit() - 8
        private val start = buf.getInt(end)
        private var next = start

        init {
            require(buf.getInt(end + 4) == FOOTER && start in 8 until end)
        }

        private fun table(stride: Int, width: Int): Table {
            val count = buf.getInt(next)
            require(count in 0..start)
            val blocks = (count + stride - 1) / stride
            val base = next + 4
            next = base + blocks * width
            require(next in base..end)
            return Table(base, count, blocks)
        }

        private val countries = table(WORDS, 4)
        private val cities = table(WORDS, 4)
        private val orgs = table(WORDS, 4)
        private val ranges = Array(6) { table(BLOCK, CHECKPOINT) }

        init { require(next == end) }

        private fun word(table: Table, id: Int, kind: Int): Cursor {
            require(id in 0 until table.count)
            val offset = buf.getInt(table.base + 4 * (id / WORDS))
            val cursor = Cursor(buf, offset)
            repeat(id % WORDS) { cursor.skipWord(kind) }
            return cursor
        }

        private fun find(section: Int, hi: Long, lo: Long): Int {
            val table = ranges[section]
            var left = 0
            var right = table.blocks
            while (left < right) {
                val mid = (left + right) ushr 1
                val p = table.base + mid * CHECKPOINT
                if (compare(buf.getLong(p), buf.getLong(p + 8), hi, lo) <= 0) {
                    left = mid + 1
                } else right = mid
            }
            if (left == 0) return -1
            val block = left - 1
            val p = table.base + block * CHECKPOINT
            val cursor = Cursor(buf, buf.getInt(p + 36))
            cursor.prevHi = buf.getLong(p + 16)
            cursor.prevLo = buf.getLong(p + 24)
            cursor.id = buf.getInt(p + 32)
            repeat(minOf(BLOCK, table.count - block * BLOCK)) {
                cursor.range(section)
                if (compare(cursor.startHi, cursor.startLo, hi, lo) > 0) return -1
                if (compare(hi, lo, cursor.endHi, cursor.endLo) <= 0) return cursor.id
            }
            return -1
        }

        fun lookup(bytes: ByteArray): Map<String, Any> {
            val v4 = bytes.size == 4 || ((0..9).all { bytes[it] == 0.toByte() } &&
                bytes[10] == (-1).toByte() && bytes[11] == (-1).toByte())
            fun part(from: Int, to: Int): Long {
                var value = 0L
                for (i in from until to) value = (value shl 8) or (bytes[i].toLong() and 255)
                return value
            }
            val hi = if (v4) 0L else part(0, 8)
            val lo = part(if (v4) bytes.size - 4 else 8, bytes.size)
            val family = if (v4) 0 else 1
            val city = find(4 + family, hi, lo)
            val org = find(2 + family, hi, lo)
            return buildMap {
                val country = if (city >= 0) {
                    val row = word(cities, city, CITY)
                    val id = row.number().toInt()
                    row.text().takeIf { it.isNotEmpty() }?.let { put("city", it) }
                    put("latitude", row.short() / 100.0)
                    put("longitude", row.short() / 100.0)
                    id
                } else find(family, hi, lo)
                if (country >= 0) {
                    val row = word(countries, country, COUNTRY)
                    row.pos += 2 // ISO code
                    put("country", row.text())
                    if (city < 0) {
                        val lat = row.short()
                        val lon = row.short()
                        if (lat != NO_LOCATION) {
                            put("latitude", lat / 100.0)
                            put("longitude", lon / 100.0)
                        }
                    }
                }
                if (org >= 0) put("org", word(orgs, org, ORG).text())
            }
        }
    }

    private class Table(val base: Int, val count: Int, val blocks: Int)

    /** Sparse offsets for text and decoder checkpoints for delta-coded ranges. */
    private class Scanner(val input: FileInputStream, val length: Int) : Cursor(null, 0) {
        private val window = ByteArray(WINDOW)
        private var base = 0
        private var limit = 0

        override fun byte(): Int {
            if (pos >= limit) {
                require(pos < length)
                if (pos > limit) input.channel.position(pos.toLong())
                base = pos
                val n = input.read(window, 0, minOf(WINDOW, length - base))
                require(n > 0)
                limit = base + n
            }
            return window[pos++ - base].toInt() and 255
        }

        fun build(out: DataOutputStream) {
            val city = when (String(ByteArray(8) { byte().toByte() }, Charsets.US_ASCII)) {
                "SBRGEO2\n" -> true
                "SBRGEO1\n" -> false
                else -> error("bad geo asset")
            }
            for (kind in COUNTRY..ORG) {
                val count = if (kind == CITY && !city) 0 else number().toInt()
                require(count in 0..length)
                out.writeInt(count)
                repeat(count) { i ->
                    if (i % WORDS == 0) out.writeInt(pos)
                    skipWord(kind)
                }
            }
            for (section in 0..5) {
                val count = if (section >= 4 && !city) 0 else number().toInt()
                require(count in 0..length / 3)
                out.writeInt(count)
                prevHi = 0
                prevLo = 0
                id = 0
                repeat(count) { i ->
                    if (i % BLOCK == 0) {
                        val offset = pos
                        val hi = prevHi
                        val lo = prevLo
                        val index = id
                        range(section)
                        out.writeLong(startHi)
                        out.writeLong(startLo)
                        out.writeLong(hi)
                        out.writeLong(lo)
                        out.writeInt(index)
                        out.writeInt(offset)
                    } else range(section)
                }
            }
            require(pos == length)
        }
    }

    // Avoid Pair<Long,Long> and boxed values in the multi-million record scan.
    private open class Cursor(private val buf: ByteBuffer?, var pos: Int) {
        var prevHi = 0L
        var prevLo = 0L
        var startHi = 0L
        var startLo = 0L
        var endHi = 0L
        var endLo = 0L
        var id = 0
        private var high = 0L

        open fun byte(): Int = buf!!.get(pos++).toInt() and 255

        fun short(): Int = ((byte() shl 8) or byte()).toShort().toInt()

        fun number(): Long {
            var low = 0L
            high = 0
            var shift = 0
            while (shift < 128) {
                val b = byte()
                val group = (b and 127).toLong()
                if (shift < 64) {
                    low = low or (group shl shift)
                    if (shift > 57) high = high or (group ushr (64 - shift))
                } else {
                    require(shift != 126 || group < 4)
                    high = high or (group shl (shift - 64))
                }
                if (b < 128) return low
                shift += 7
            }
            error("invalid geo varint")
        }

        fun skipWord(kind: Int) {
            if (kind == COUNTRY) pos += 2 else if (kind == CITY) number()
            val length = number().toInt()
            require(length in 0..65535)
            pos += length + if (kind == ORG) 0 else 4
        }

        fun text(): String {
            val length = number().toInt()
            require(length in 0..65535)
            return String(ByteArray(length) { byte().toByte() }, Charsets.UTF_8)
        }

        // Country, ASN, city each have v4 then v6. Only city uses zigzag IDs
        // and only city-v6 uses the upper 64 bits as the entire range key.
        fun range(section: Int) {
            val delta = number()
            val deltaHi = high
            val span = number()
            val spanHi = high
            val value = number().toInt()
            id = if (section >= 4) id + ((value ushr 1) xor -(value and 1)) else value
            if (section == 5) {
                startHi = prevHi + delta
                startLo = 0
                endHi = startHi + span
                endLo = -1L
            } else {
                startLo = prevLo + delta
                startHi = prevHi + deltaHi + carry(startLo, prevLo)
                endLo = startLo + span
                endHi = startHi + spanHi + carry(endLo, startLo)
            }
            prevLo = endLo + 1
            prevHi = endHi + if (prevLo == 0L) 1 else 0
        }
    }

    companion object {
        const val EDITION = "2026-12"
        const val ASSET = "geo/exit-geo.bin.gz"
        private const val NO_LOCATION = 32767
        private const val WINDOW = 65536
        private const val FOOTER = 0x53425231
        private const val COUNTRY = 0
        private const val CITY = 1
        private const val ORG = 2
        private const val WORDS = 64
        private const val BLOCK = 1024
        private const val CHECKPOINT = 40 // four Longs and two Ints

        private fun carry(sum: Long, a: Long) = if (java.lang.Long.compareUnsigned(sum, a) < 0) 1 else 0

        private fun compare(aHi: Long, aLo: Long, bHi: Long, bLo: Long): Int {
            val hi = java.lang.Long.compareUnsigned(aHi, bHi)
            return if (hi != 0) hi else java.lang.Long.compareUnsigned(aLo, bLo)
        }
    }
}
