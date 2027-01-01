package com.sbr.nativeapp

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser

enum class Glyph(val path: String) {
    MORE("M5 12H5.5M11.75 12H12.25M18.5 12H19"),
    TARGET("M20 12A8 8 0 1 1 4 12A8 8 0 1 1 20 12M12 2V6M12 18V22M2 12H6M18 12H22M11 12H13"),
    EXPAND("M6 9L12 3L18 9M6 15L12 21L18 15"),
    ACTIVITY("M2 13H7L10 4L14 20L17 13H22"),
    TERMINAL("M4 6L10 12L4 18M12 18H20"),
    SHIELD("M12 3L20 6V11Q20 18 12 22Q4 18 4 11V6ZM8 12L11 15L16 9"),
    BELL("M4 17L6 14V9A6 6 0 1 1 18 9V14L20 17ZM10 20Q12 22 14 20"),
    HOME("M3 10L12 3L21 10V19Q21 21 19 21H15V14H9V21H5Q3 21 3 19Z"),
    ARROWS("M3 8H20L16 4M21 16H4L8 20"),
    APPS("M4 4H10V10H4ZM14 4H20V10H14ZM4 14H10V20H4ZM14 14H20V20H14Z"),
    DOC("M5 3H14L19 8V21H5ZM14 3V8H19M9 12H15M9 16H15"),
    PEN("M4 16L16 4Q17 3 18 4L20 6Q21 7 20 8L8 20L3 21ZM14 6L18 10M13 20H21"),
    DOWN("M6 9L12 15L18 9"),
    BACK("M15 4L7 12L15 20"),
    NEXT("M9 5L16 12L9 19"),
    CHECK("M4 12L10 18L20 6"),
    PLUS("M5 12H19M12 5V19"),
    GRIP("M5 8H19M5 12H19M5 16H19"),
    ROUTE("M12 21V14Q12 9 5 6L3 5M3 10V4H9M12 14Q12 9 19 6L21 5M15 4H21V10"),
    LIST("M4 6H5M9 6H20M4 12H5M9 12H20M4 18H5M9 18H20"),
    NET("M7 20V4L3 8M7 4L11 8M17 4V20L13 16M17 20L21 16"),
    DNS("M3 5Q3 3 5 3H19Q21 3 21 5V10H3ZM3 14H21V19Q21 21 19 21H5Q3 21 3 19ZM7 6V7M7 17V18"),
    TRAFFIC("M4 20H20M6 16V11M12 16V4M18 16V7"),
    CHIP("M5 5H19V19H5ZM9 9H15V15H9ZM9 2V5M15 2V5M9 19V22M15 19V22M2 9H5M2 15H5M19 9H22M19 15H22"),
    GLOBE("M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12M3 12H21M12 3Q4 12 12 21Q20 12 12 3"),
    REPLY("M20 18Q19 10 8 10H4M10 4L4 10L10 16"),
    PAINT("M12 3Q2 3 3 13Q4 20 11 21Q15 21 14 17Q13 14 17 14Q22 14 21 10Q20 3 12 3ZM7 11H8M10 7H11M15 7H16"),
    POWER("M12 2V11M6 5A9 9 0 1 0 18 5"),
    CLOSE("M6 6L18 18M6 18L18 6"),
    REFRESH("M20 11A8 8 0 1 0 19 16M20 5V11H14"),
    PIN("M19 10C19 15 12 21 12 21S5 15 5 10A7 7 0 1 1 19 10M14 10A2 2 0 1 1 10 10A2 2 0 1 1 14 10"),
    MONITOR("M3 4H21V17H3ZM12 17V21M8 21H16"),
    CLOUD("M8 18H6A4 4 0 0 1 6 10A6 6 0 0 1 18 10A4 4 0 0 1 18 18H16M12 19V10M9 13L12 10L15 13"),
    DOWNLOAD("M12 4V15M7 10L12 15L17 10M5 19H19"),
    COPY("M8 7H20V21H8ZM4 17V3H16"),
    QR("M4 8V4H8M16 4H20V8M4 16V20H8M16 20H20V16M8 8H10V10H8ZM14 8H16V10H14ZM8 14H10V16H8ZM14 14L16 16"),
    GEAR("M10 3H14L15 6L18 5L21 9L19 12L21 15L18 19L15 18L14 21H10L9 18L6 19L3 15L5 12L3 9L6 5L9 6ZM15 12A3 3 0 1 1 9 12A3 3 0 1 1 15 12"),
    LAYERS("M3 8L12 3L21 8L12 13ZM3 12L12 17L21 12M3 16L12 21L21 16"),
    SEARCH("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10M15 15L21 21"),
    TRASH("M4 6H20M9 6V3H15V6M6 6L7 21H17L18 6M10 10V17M14 10V17"),
    INFO("M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12M12 11V16M12 7V8")
}
@Composable fun Mark(icon: Glyph, size: Int = 21, tint: Color = palette.primary) {
    val path = remember(icon) { PathParser.createPathFromPathData(icon.path).asComposePath() }
    Canvas(Modifier.size(size.dp)) {
        scale(this.size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(path, tint, style = Stroke(1.85f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

// ---------------------------------------------------------------------
// Client-side group/node icons.
//
// Icon choices are a display preference of this client only: they live
// in SharedPreferences keyed by tag and are never written into the
// sing-box JSON document, so exporting or sharing a config carries no
// icon fields and the kernel never sees them.
// ---------------------------------------------------------------------

enum class IconKind(val prefix: String) { GROUP("group"), NODE("node"), PROVIDER("provider") }

data class IconTarget(val kind: IconKind, val tag: String, val title: String = tag)

internal fun iconPrefKey(kind: IconKind, tag: String) = "${kind.prefix}:$tag"

// Only plain https image URLs: no credentials in the URL, no spaces or
// control characters, bounded length. Returns the trimmed URL or null.
internal fun validateIconUrl(raw: String): String? {
    val url = raw.trim()
    if (url.isEmpty() || url.length > 2048) return null
    if (url.any { it.isWhitespace() || it.isISOControl() }) return null
    val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null) return null
    return url
}

internal data class IconSetTemplate(val label: String, val note: String, val template: String)

// Well-known public policy-group icon sets. {name} is the icon file
// name without extension; names are case-sensitive in these repos.
internal val ICON_SETS = listOf(
    IconSetTemplate("Qure Color", "彩色策略组图标",
        "https://raw.githubusercontent.com/Koolson/Qure/master/IconSet/Color/{name}.png"),
    IconSetTemplate("Qure IconSet", "Qure 常规图标",
        "https://raw.githubusercontent.com/Koolson/Qure/master/IconSet/{name}.png"),
    IconSetTemplate("Orz-3 mini Color", "彩色小图标",
        "https://raw.githubusercontent.com/Orz-3/mini/master/Color/{name}.png"),
    IconSetTemplate("Orz-3 mini Alpha", "透明小图标",
        "https://raw.githubusercontent.com/Orz-3/mini/master/Alpha/{name}.png"),
    IconSetTemplate("fmz200 apps", "应用图标，名称大小写按仓库",
        "https://raw.githubusercontent.com/fmz200/wool_scripts/main/icons/apps/{name}.png")
)

internal fun iconSetUrl(set: IconSetTemplate, name: String): String? {
    val clean = name.trim().removeSuffix(".png")
    if (!clean.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]*")) || ".." in clean) return null
    return validateIconUrl(set.template.replace("{name}", clean))
}

// Common tag wording -> canonical icon file name in the sets above.
// Specific phrases come before the generic ones they contain. A name
// that does not exist in the chosen set simply fails to load and the
// row falls back to the default glyph / first letter.
private val ICON_ALIASES: List<Pair<List<String>, String>> = listOf(
    listOf("国内媒体", "domesticmedia") to "DomesticMedia",
    listOf("国外媒体", "境外媒体", "foreignmedia") to "ForeignMedia",
    listOf("香港", "hong kong", "hongkong") to "Hong_Kong",
    listOf("台湾", "台灣", "taiwan") to "Taiwan",
    listOf("日本", "japan", "tokyo", "osaka") to "Japan",
    listOf("韩国", "韓國", "korea", "seoul") to "Korea",
    listOf("新加坡", "狮城", "singapore") to "Singapore",
    listOf("美国", "united states", "america") to "United_States",
    listOf("英国", "united kingdom", "britain", "london") to "United_Kingdom",
    listOf("中国", "china") to "China_Map",
    listOf("马来西亚", "malaysia") to "Malaysia",
    listOf("泰国", "thailand") to "Thailand",
    listOf("越南", "vietnam") to "Vietnam",
    listOf("菲律宾", "philippines") to "Philippines",
    listOf("印度尼西亚", "印尼", "indonesia") to "Indonesia",
    listOf("印度", "india") to "India",
    listOf("澳大利亚", "澳洲", "australia") to "Australia",
    listOf("加拿大", "canada") to "Canada",
    listOf("德国", "germany", "frankfurt") to "Germany",
    listOf("法国", "france", "paris") to "France",
    listOf("荷兰", "netherlands") to "Netherlands",
    listOf("瑞士", "switzerland") to "Switzerland",
    listOf("瑞典", "sweden") to "Sweden",
    listOf("意大利", "italy") to "Italy",
    listOf("西班牙", "spain") to "Spain",
    listOf("土耳其", "turkey") to "Turkey",
    listOf("俄罗斯", "russia") to "Russia",
    listOf("巴西", "brazil") to "Brazil",
    listOf("墨西哥", "mexico") to "Mexico",
    listOf("阿根廷", "argentina") to "Argentina",
    listOf("南非", "south africa") to "South_Africa",
    listOf("迪拜", "dubai") to "Dubai",
    listOf("netflix", "奈飞") to "Netflix",
    listOf("youtube", "油管") to "YouTube",
    listOf("spotify") to "Spotify",
    listOf("telegram", "电报") to "Telegram",
    listOf("twitter", "推特") to "Twitter",
    listOf("disney", "迪士尼") to "Disney",
    listOf("tiktok", "抖音") to "TikTok",
    listOf("chatgpt", "openai") to "ChatGPT",
    listOf("apple", "苹果", "icloud") to "Apple",
    listOf("google", "谷歌") to "Google",
    listOf("microsoft", "微软") to "Microsoft",
    listOf("bilibili", "哔哩") to "bilibili",
    listOf("广告", "拦截", "advertising", "adblock") to "Advertising",
    listOf("游戏", "game", "gaming") to "Game",
    listOf("负载均衡", "loadbalance", "round robin") to "Round_Robin",
    listOf("自动选择", "故障转移", "urltest", "fallback") to "Available",
    listOf("漏网之鱼", "兜底", "final") to "Final",
    listOf("直连", "direct") to "Direct",
    listOf("拒绝", "reject", "block") to "Reject",
    listOf("全球", "境外", "国外", "global") to "Global",
    listOf("国内", "domestic") to "Domestic",
    listOf("节点选择", "代理", "proxy", "selector") to "Proxy"
)
private val ICON_CODES = mapOf(
    "hk" to "Hong_Kong", "tw" to "Taiwan", "jp" to "Japan", "kr" to "Korea",
    "sg" to "Singapore", "us" to "United_States", "uk" to "United_Kingdom",
    "cn" to "China_Map", "my" to "Malaysia", "th" to "Thailand", "vn" to "Vietnam",
    "ph" to "Philippines", "id" to "Indonesia", "in" to "India", "au" to "Australia",
    "ca" to "Canada", "de" to "Germany", "fr" to "France", "nl" to "Netherlands",
    "ch" to "Switzerland", "se" to "Sweden", "it" to "Italy", "es" to "Spain",
    "tr" to "Turkey", "ru" to "Russia", "br" to "Brazil", "mx" to "Mexico"
)

// Best-effort icon file name for a tag: alias table first, then a
// sanitised form of the tag itself ("Hong Kong" -> "Hong_Kong").
// Returns null when nothing usable remains (e.g. an unlisted Chinese
// name); the editor then asks for the name explicitly.
internal fun iconNameForTag(tag: String): String? {
    val lower = tag.lowercase()
    for ((words, name) in ICON_ALIASES) {
        val hit = words.any { word ->
            // ASCII words must stand alone ("direct" must not match
            // "direction"); Chinese phrases match as substrings.
            if (word.all { it.code < 128 })
                Regex("(?<![a-z])" + Regex.escape(word) + "(?![a-z])").containsMatchIn(lower)
            else word in lower
        }
        if (hit) return name
    }
    // Region codes only count when written as codes (HK, US) or next
    // to Chinese text (hk-专线); "my-node" is a name, not Malaysia.
    val hasCjk = tag.any { it.code > 127 }
    for (segment in tag.split(Regex("[^A-Za-z0-9]+"))) {
        val code = ICON_CODES[segment.lowercase()] ?: continue
        if (hasCjk || (segment.length > 1 && segment == segment.uppercase())) return code
    }
    val clean = tag.filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' }
        .trim().replace(Regex("[\\s-]+"), "_").trim('_')
    if (clean.isEmpty() || clean.any { it.code > 127 }) return null
    return clean.take(64)
}

internal fun iconFirstLetter(title: String): String =
    title.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"

// Byte-bounded LRU. Entries larger than the whole budget are never
// stored, so one huge image cannot flush or blow the cache.
internal class BoundedLru<K, V>(private val maxBytes: Long, private val sizeOf: (V) -> Long) {
    private val map = LinkedHashMap<K, V>(16, 0.75f, true)
    private var bytes = 0L
    @Synchronized fun get(key: K): V? = map[key]
    @Synchronized fun put(key: K, value: V) {
        map.remove(key)?.let { bytes -= sizeOf(it) }
        val size = sizeOf(value)
        if (size > maxBytes) return
        map[key] = value
        bytes += size
        val iterator = map.entries.iterator()
        while (bytes > maxBytes && iterator.hasNext()) {
            val eldest = iterator.next()
            bytes -= sizeOf(eldest.value)
            iterator.remove()
        }
    }
    @Synchronized fun remove(key: K) { map.remove(key)?.let { bytes -= sizeOf(it) } }
    @Synchronized fun size() = map.size
    @Synchronized fun bytes() = bytes
}

internal fun iconCacheFileName(url: String): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
        .digest(url.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) } + ".img"
}

// Delete oldest files until the directory fits the budget. The file
// just written (keep) is never deleted by its own prune pass.
internal fun pruneIconDiskCache(dir: java.io.File, maxBytes: Long, keep: java.io.File? = null) {
    val files = dir.listFiles()?.filter { it.isFile } ?: return
    var total = files.sumOf { it.length() }
    if (total <= maxBytes) return
    for (file in files.sortedBy { it.lastModified() }) {
        if (total <= maxBytes) break
        if (keep != null && file.absolutePath == keep.absolutePath) continue
        val length = file.length()
        if (file.delete()) total -= length
    }
}

// Tag -> icon URL preferences. Capped so a long-lived install cannot
// grow the preference file without bound.
internal class IconPrefs(context: android.content.Context) {
    private val prefs = context.getSharedPreferences("client_icons", android.content.Context.MODE_PRIVATE)
    fun all(): Map<String, String> = prefs.all.entries.mapNotNull { (key, value) ->
        (value as? String)?.let { validateIconUrl(it) }?.let { key to it }
    }.toMap()
    fun put(kind: IconKind, tag: String, url: String): Boolean {
        val clean = validateIconUrl(url) ?: return false
        val key = iconPrefKey(kind, tag)
        if (!prefs.contains(key) && prefs.all.size >= MAX_ENTRIES) return false
        prefs.edit().putString(key, clean).apply()
        return true
    }
    fun remove(kind: IconKind, tag: String) {
        prefs.edit().remove(iconPrefKey(kind, tag)).apply()
    }
    companion object { const val MAX_ENTRIES = 512 }
}

// Bounded icon loading without a third-party image library:
// memory LRU 4 MiB by decoded bytes, disk cache 16 MiB in cacheDir,
// one download capped at 512 KiB, decoded edge capped at 256 px,
// failures remembered for 10 minutes (bounded) so a dead URL is not
// retried on every recomposition. Any failure yields null and the
// caller shows the default glyph / first letter.
internal object IconLoader {
    private const val MEMORY_BYTES = 4L * 1024 * 1024
    private const val DISK_BYTES = 16L * 1024 * 1024
    private const val DOWNLOAD_BYTES = 512 * 1024
    private const val MAX_EDGE = 256
    private const val FAILURE_TTL_MS = 10 * 60 * 1000L
    private val memory = BoundedLru<String, android.graphics.Bitmap>(MEMORY_BYTES) {
        it.byteCount.toLong()
    }
    private val failures = BoundedLru<String, Long>(128L * 64) { 64L }
    private val inFlight = mutableMapOf<String, kotlinx.coroutines.CompletableDeferred<android.graphics.Bitmap?>>()

    fun peek(url: String): android.graphics.Bitmap? =
        validateIconUrl(url)?.let { memory.get(it) }

    // A fresh save may retry a URL that failed moments ago.
    fun forget(url: String) { validateIconUrl(url)?.let { failures.remove(it) } }

    suspend fun load(context: android.content.Context, url: String): android.graphics.Bitmap? {
        val clean = validateIconUrl(url) ?: return null
        memory.get(clean)?.let { return it }
        failures.get(clean)?.let {
            if (System.currentTimeMillis() - it < FAILURE_TTL_MS) return null
            failures.remove(clean)
        }
        val (deferred, owner) = synchronized(inFlight) {
            val existing = inFlight[clean]
            if (existing != null) existing to false
            else kotlinx.coroutines.CompletableDeferred<android.graphics.Bitmap?>()
                .also { inFlight[clean] = it } to true
        }
        if (!owner) return deferred.await()
        try {
            val bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                loadBlocking(context.applicationContext, clean)
            }
            if (bitmap != null) memory.put(clean, bitmap)
            else failures.put(clean, System.currentTimeMillis())
            deferred.complete(bitmap)
            return bitmap
        } catch (e: kotlinx.coroutines.CancellationException) {
            deferred.complete(null)
            throw e
        } catch (_: Exception) {
            failures.put(clean, System.currentTimeMillis())
            deferred.complete(null)
            return null
        } finally {
            synchronized(inFlight) { inFlight.remove(clean) }
        }
    }

    private fun loadBlocking(context: android.content.Context, url: String): android.graphics.Bitmap? {
        val dir = java.io.File(context.cacheDir, "client-icons")
        val file = java.io.File(dir, iconCacheFileName(url))
        if (file.isFile) {
            val cached = runCatching { decode(file.readBytes()) }.getOrNull()
            if (cached != null) {
                file.setLastModified(System.currentTimeMillis())
                return cached
            }
            file.delete()
        }
        val bytes = fetch(url) ?: return null
        val bitmap = decode(bytes) ?: return null
        runCatching {
            dir.mkdirs()
            val tmp = java.io.File(dir, file.name + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) tmp.delete()
            pruneIconDiskCache(dir, DISK_BYTES, keep = file)
        }
        return bitmap
    }

    private fun fetch(url: String): ByteArray? {
        var current = url
        repeat(4) {
            val connection = java.net.URL(current).openConnection()
                as? javax.net.ssl.HttpsURLConnection ?: return null
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 8000
                connection.readTimeout = 10000
                connection.setRequestProperty("Accept", "image/*")
                connection.setRequestProperty("User-Agent", "RsBox")
                when (val code = connection.responseCode) {
                    200 -> {
                        val type = connection.contentType.orEmpty().lowercase()
                        if (type.startsWith("text/")) return null
                        if (connection.contentLengthLong > DOWNLOAD_BYTES) return null
                        return connection.inputStream.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(16384)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                if (out.size() + n > DOWNLOAD_BYTES) return null
                                out.write(buffer, 0, n)
                            }
                            out.toByteArray().takeIf { it.isNotEmpty() }
                        }
                    }
                    in 301..308 -> {
                        val location = connection.getHeaderField("Location") ?: return null
                        current = validateIconUrl(
                            java.net.URL(java.net.URL(current), location).toExternalForm()
                        ) ?: return null
                    }
                    else -> return null
                }
            } finally { connection.disconnect() }
        }
        return null
    }

    private fun decode(bytes: ByteArray): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth > 4096 || bounds.outHeight > 4096) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE) sample *= 2
        val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: return null
        val edge = maxOf(bitmap.width, bitmap.height)
        if (edge <= MAX_EDGE) return bitmap
        val scale = MAX_EDGE.toFloat() / edge
        return android.graphics.Bitmap.createScaledBitmap(
            bitmap,
            maxOf(1, (bitmap.width * scale).toInt()),
            maxOf(1, (bitmap.height * scale).toInt()), true)
    }
}

// Icon slot for a group/node row: the configured image when it loads,
// otherwise the fallback glyph (groups) or the first letter (nodes).
// Tapping the slot opens the icon editor when edit is provided.
@Composable internal fun TagIcon(
    title: String, url: String?, fallback: Glyph? = null, size: Int = 34,
    edit: (() -> Unit)? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bitmap by produceState<android.graphics.Bitmap?>(
        if (url == null) null else IconLoader.peek(url), url) {
        if (url != null && value == null) {
            // Debounce: typing a URL in the editor or flinging the
            // list must not fire a request per intermediate state.
            kotlinx.coroutines.delay(250)
            value = IconLoader.load(context, url)
        }
    }
    val p = palette
    Box(
        Modifier.size(size.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape((size * 0.32f).dp))
            .background(if (bitmap != null) p.dim.copy(.08f) else p.primary.copy(.16f))
            .then(if (edit == null) Modifier else Modifier
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = edit)
                .semantics { contentDescription = "设置图标：$title" }),
        Alignment.Center
    ) {
        when {
            bitmap != null -> Image(
                bitmap!!.asImageBitmap(), contentDescription = null,
                Modifier.fillMaxSize().padding(2.dp),
                contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            fallback != null -> Mark(fallback, (size * 0.62f).toInt(), p.primary)
            else -> Label(iconFirstLetter(title), (size * 0.45f).toInt(), p.primary,
                androidx.compose.ui.text.font.FontWeight.SemiBold)
        }
    }
}

// Full-screen icon editor (no half-screen sheet): paste a URL, or pick
// a public icon set and let the name match fill the URL in. Saving
// only touches client preferences, never the sing-box document.
@Composable internal fun IconEditor(
    target: IconTarget, current: String?,
    save: (String?) -> Boolean, close: () -> Unit
) {
    androidx.activity.compose.BackHandler { close() }
    var url by remember(target) { mutableStateOf(current.orEmpty()) }
    var name by remember(target) {
        mutableStateOf(iconNameForTag(target.title) ?: iconNameForTag(target.tag).orEmpty())
    }
    var error by remember(target) { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        TitleBar("设置图标", back = close)
        ScrollBody {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TagIcon(target.title, validateIconUrl(url),
                    if (target.kind == IconKind.NODE) null else Glyph.LAYERS, size = 56)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Label(target.title, 17, weight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    Label("只保存在本机客户端，按名称对应，不写入 sing-box 配置。",
                        13, palette.dim, lines = 3)
                }
            }
            Gap(18)
            Section("图标 URL")
            Field(url, "https://…/icon.png") { url = it.take(2048); error = "" }
            Hint("只接受 https 图片地址。加载失败或留空时显示默认图标。")
            Gap(14)
            Section("常用公开图标集")
            Field(name, "图标名，如 Hong_Kong / Netflix") { name = it.take(64); error = "" }
            Hint("按上面的图标名拼地址；已按名称自动匹配，可改。图标名大小写敏感，找不到会回退默认图标。")
            Gap(8)
            Group {
                ICON_SETS.forEachIndexed { index, set ->
                    if (index > 0) Rule()
                    FormRow(set.label, set.note, Glyph.GLOBE) {
                        val built = iconSetUrl(set, name)
                        if (built == null) error = "先填图标名（字母、数字、下划线）"
                        else { url = built; error = "" }
                    }
                }
            }
            if (error.isNotEmpty()) Hint(error)
            Gap(18)
            Group {
                FormRow("保存图标", icon = Glyph.CHECK, blue = true, arrow = false) {
                    val clean = validateIconUrl(url)
                    when {
                        clean == null -> error = "请输入有效的 https 图标地址"
                        save(clean) -> close()
                        else -> error = "图标数量已达上限，先清除不用的图标"
                    }
                }
                if (current != null) {
                    Rule()
                    FormRow("清除图标", icon = Glyph.TRASH, arrow = false) {
                        if (save(null)) close()
                    }
                }
            }
        }
    }
}
