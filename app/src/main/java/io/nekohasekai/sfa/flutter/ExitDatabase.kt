package io.nekohasekai.sfa.flutter

import com.maxmind.db.Reader
import java.io.File
import java.net.InetAddress
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection

/** DB-IP Lite, CC BY 4.0. Only the explicit install action accesses the network.
 * Keep databases in noBackupFilesDir. Never put addresses in URLs or logs. */
internal class ExitDatabase(private val root: File) {
    private fun pair(folder: File) = listOf(File(folder, "city.mmdb"), File(folder, "asn.mmdb"))

    private fun active(): File? = root.listFiles()?.firstOrNull {
        it.name.matches(Regex("[0-9]{4}-[0-9]{2}")) && pair(it).all(File::isFile)
    }

    fun edition() = active()?.name

    fun lookup(address: InetAddress): Map<String, Any> {
        val folder = active() ?: return emptyMap()
        val (city, asn) = pair(folder)
        fun read(file: File) = runCatching {
            Reader(file, Reader.FileMode.MEMORY_MAPPED).use { it.get(address, Map::class.java) }
        }.getOrNull()
        val geo = read(city)
        val location = geo?.get("location") as? Map<*, *>
        val country = geo?.get("country") as? Map<*, *>
        val names = country?.get("names") as? Map<*, *>
        val code = country?.get("iso_code") as? String
        val title = names?.get("zh-CN") as? String
            ?: code?.takeIf { it.length == 2 }?.let { Locale.Builder().setRegion(it).build().getDisplayCountry(Locale.SIMPLIFIED_CHINESE) }
            ?: names?.get("en") as? String
        val company = read(asn)?.get("autonomous_system_organization") as? String
        val lat = (location?.get("latitude") as? Number)?.toDouble()
        val lon = (location?.get("longitude") as? Number)?.toDouble()
        return buildMap {
            if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                put("latitude", lat)
                put("longitude", lon)
            }
            if (!title.isNullOrBlank()) put("country", title)
            if (!company.isNullOrBlank()) put("org", company)
        }
    }

    /** Stage both files, validate the metadata, then publish by directory rename.
     * No intermediate state is visible to readers, including on a failed update. */
    @Synchronized
    fun install(): String {
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        val date = SimpleDateFormat("yyyy-MM", Locale.ROOT).apply { timeZone = calendar.timeZone }
        root.mkdirs()
        repeat(2) {
            val month = date.format(calendar.time)
            if (month == edition()) return month
            val temp = File(root, "incoming")
            temp.deleteRecursively()
            check(temp.mkdir())
            try {
                for (file in pair(temp)) {
                    val kind = file.nameWithoutExtension
                    val url = URI.create("https://download.db-ip.com/free/dbip-$kind-lite-$month.mmdb.gz").toURL()
                    val response = url.openConnection() as HttpsURLConnection
                    try {
                        response.connectTimeout = 15000
                        response.readTimeout = 30000
                        response.instanceFollowRedirects = false
                        if (response.responseCode == 404) throw java.io.FileNotFoundException()
                        check(response.responseCode == 200)
                        GZIPInputStream(response.inputStream.buffered()).use { input ->
                            file.outputStream().buffered().use { output ->
                                val buffer = ByteArray(32768)
                                var size = 0L
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    size += count
                                    check(size <= if (kind == "city") 256L shl 20 else 48L shl 20)
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                        Reader(file).use { check(it.metadata.databaseType.contains(kind, ignoreCase = true)) }
                    } finally {
                        response.disconnect()
                    }
                }
                val previous = active()
                check(temp.renameTo(File(root, month)))
                previous?.deleteRecursively()
                return month
            } catch (_: java.io.FileNotFoundException) {
                calendar.add(Calendar.MONTH, -1)
            } finally {
                temp.deleteRecursively()
            }
        }
        error("No current DB-IP edition available")
    }
}
