package com.sbr.nativeapp

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.max

enum class Tile(val label: String) {
    LINK("连接"), MAP("代理"), MODE("出站"), NET("网络"), INSIGHTS("规则 / DNS"),
    TRAFFIC("流量统计"), LOG("日志"), MEMORY("内存信息");

    companion object {
        private val dashboard = entries.toList()
        fun restore(raw: String?): List<Tile> {
            val parsed = raw?.split(',')?.mapNotNull { name ->
            entries.find { it.name == name }
            }?.distinct().orEmpty()
            return parsed.ifEmpty { dashboard }
        }
    }
}
enum class TopBarStyle(val label: String) { GLASS("玻璃"), SOLID("实色") }
enum class BottomBarStyle(val label: String) { LIQUID("液态玻璃"), FROST("毛玻璃"), SOLID("实色") }
enum class BarKind { NONE, TOP, BOTTOM }
enum class Tone(val label: String) { AUTO("自动"), LIGHT("浅色"), DARK("深色") }
// Colour style semantics mirror the Flutter theme (prism_editor_kit):
// vivid keeps the seed, tinted deepens surface tint, soft desaturates
// the seed, monochrome greys seed and semantics.
enum class ColorStyle(val label: String) {
    VIVID("鲜明"), TINTED("染色"), SOFT("柔和"), MONOCHROME("单色")
}
enum class TabAnimation(val label: String) { SLIDE("滑动"), FADE("淡入") }
// BoxProxy-style bar settings: blur master switch, glass top bar,
// liquid-glass bottom bar. Cards never take glass. accent indexes the
// preset seeds; accent == seed count means the custom colour below.
// Every field here is consumed by NativeTheme/Screen (Palette, dock
// placement, tab animation, font family, text scale).
data class Appearance(val tone: Tone = Tone.AUTO, val blur: Boolean = true,
    val topBar: TopBarStyle = TopBarStyle.GLASS, val bottomBar: BottomBarStyle = BottomBarStyle.LIQUID,
    val accent: Int = 0, val black: Boolean = false, val filled: Boolean = true,
    val colorStyle: ColorStyle = ColorStyle.VIVID, val barFloating: Boolean = true,
    val tabAnimation: TabAnimation = TabAnimation.SLIDE, val font: Int = 0,
    val followScale: Boolean = true, val textPercent: Int = 100,
    val customColor: Int = 0x0066CC)

// One-time reset to the BoxProxy bar defaults. The old three-tier glass
// value could be OFF (the pre-12 full-screen lens was turned off), and
// migrating it verbatim left the new bars solid with no glass at all.
internal fun barStyles(reset: Boolean, blur: Boolean, top: TopBarStyle, bottom: BottomBarStyle) =
    if (reset) Triple(true, TopBarStyle.GLASS, BottomBarStyle.LIQUID) else Triple(blur, top, bottom)

fun JSONArray?.objects() = (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }
fun JSONObject.strings(key: String): List<String> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).map { array.getString(it) }.filter(String::isNotBlank)
}
data class Summary(
    val modes: List<String> = emptyList(),
    val preferred: String = "",
    val rules: Int = 0, val sets: Int = 0, val dns: Int = 0, val nodes: Int = 0,
    val groups: Int = 0, val dnsRules: Int = 0, val inbounds: Int = 0, val providers: Int = 0
)
data class Profile(val id: String, val name: String, val info: Summary, val modified: Long = 0,
                   val subscription: Subscription? = null)
data class NodePreview(val name: String, val type: String, val endpoint: Boolean)
object Config {
    const val LIMIT = 4 * 1024 * 1024
    private val groups = setOf("selector", "urltest", "loadbalance")
    private val utilities = setOf("direct", "block", "dns")

    // Counting and previewing share one filter. Never retain a profile's JSON
    // in view state, or use an address as the fallback display name.
    private fun visit(config: JSONObject, node: (JSONObject, String, Boolean) -> Unit): Int {
        var groupCount = 0
        for (key in listOf("outbounds", "endpoints")) {
            val items = config.optJSONArray(key) ?: continue
            val endpoint = key == "endpoints"
            for (i in 0 until items.length()) {
                val entry = items.optJSONObject(i) ?: continue
                val type = (entry.opt("type") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                when {
                    !endpoint && type in groups -> groupCount++
                    endpoint || type !in utilities -> node(entry,type,endpoint)
                }
            }
        }
        return groupCount
    }

    fun nodes(config: JSONObject): List<NodePreview> = buildList {
        visit(config) { entry, type, endpoint ->
            val tag = (entry.opt("tag") as? String)?.take(96)?.filterNot {
                it.isISOControl() || it.category == CharCategory.FORMAT
            }?.trim().orEmpty()
            add(NodePreview(tag.ifEmpty { "未命名节点 ${size+1}" }, type.take(32), endpoint))
        }
    }

    // The editor, unlike the dashboard counter, also lists direct/block
    // utilities. Keep the previous node count and fallback labels unchanged.
    fun editorNodes(config: JSONObject): List<NodePreview> {
        val utilityRows = config.optJSONArray("outbounds").objects().mapNotNull { item ->
            val kind = item.optString("type")
            if (kind !in utilities) return@mapNotNull null
            val tag = (item.opt("tag") as? String)?.take(96)?.filterNot {
                it.isISOControl() || it.category == CharCategory.FORMAT
            }?.trim().orEmpty()
            NodePreview(tag.ifEmpty { kind }, kind, false)
        }
        return nodes(config) + utilityRows
    }

    fun summarize(config: JSONObject): Summary {
        val route = config.optJSONObject("route")
        val dns = config.optJSONObject("dns")
        val modes = mutableListOf<String>()
        val seen = hashSetOf<String>()
        // Only rule conditions participate. A default, extension or server
        // containing a similarly named property cannot introduce a choice.
        fun collect(rules: JSONArray?, depth: Int) {
            if (rules == null) return
            require(depth <= 64)
            for (i in 0 until rules.length()) {
                val rule = rules.optJSONObject(i) ?: continue
                fun include(value: Any?) {
                    val name = value as? String ?: return
                    if (name.isNotBlank() && seen.add(name.lowercase(Locale.ROOT))) {
                        if (name.equals("Rule", true)) modes.add(0, name) else modes.add(name)
                    }
                }
                val condition = rule.opt("clash_mode")
                if (condition is JSONArray) for (k in 0 until condition.length()) include(condition.opt(k))
                else include(condition)
                collect(rule.optJSONArray("rules"), depth + 1)
            }
        }
        collect(route?.optJSONArray("rules"), 0)
        collect(dns?.optJSONArray("rules"), 0)
        // Rule is the kernel's base mode: clash_mode rules only add modes on
        // top of it, so a config naming AllowAds/Direct still has Rule.
        if (modes.isNotEmpty() && modes.none { it.equals("Rule", true) }) modes.add(0, "Rule")
        var count = 0
        val groupCount = visit(config) { _, _, _ -> count++ }
        val preferred = config.optJSONObject("experimental")?.optJSONObject("clash_api")?.opt("default_mode") as? String
        return Summary(
            modes, modes.find { it.equals(preferred, true) } ?: modes.firstOrNull().orEmpty(),
            route?.optJSONArray("rules")?.length() ?: 0, route?.optJSONArray("rule_set")?.length() ?: 0,
            dns?.optJSONArray("servers")?.length() ?: 0,
            count, groupCount, dns?.optJSONArray("rules")?.length() ?: 0,
            config.optJSONArray("inbounds")?.length() ?: 0, config.optJSONArray("providers")?.length() ?: 0
        )
    }

    // Only the runtime copy is changed. The source file is immutable.
    fun runtime(raw: String, mode: String?): String {
        require(raw.toByteArray().size in 1..LIMIT)
        val root = JSONObject(raw.removePrefix("\uFEFF"))
        require(root.has("outbounds") || root.has("endpoints"))
        val inbounds = root.optJSONArray("inbounds") ?: JSONArray().also { root.put("inbounds", it) }
        val requested = inbounds.objects().filter { it.optString("type") == "tun" }
        require(requested.size <= 1)
        val tun = requested.firstOrNull() ?: JSONObject().put("type", "tun").also { inbounds.put(it) }
        if (!tun.has("address")) tun.put("address", JSONArray().put("172.19.0.1/30").put("fdfe:dcba:9876::1/126"))
        tun.put("auto_route", true)
        val chosen = summarize(root).let { mode?.takeIf(it.modes::contains) ?: it.preferred }
        if (chosen.isEmpty()) return root.toString()
        val experimental = root.optJSONObject("experimental") ?: JSONObject().also { root.put("experimental", it) }
        val clash = experimental.optJSONObject("clash_api") ?: JSONObject().also { experimental.put("clash_api", it) }
        clash.put("default_mode", chosen)
        return root.toString()
    }
}

enum class Phase { OFF, STARTING, RUNNING, STOPPING }
data class Exit(val ip: String = "", val country: String = "", val org: String = "",
                val lat: Double? = null, val lon: Double? = null, val pending: Boolean = false,
                val city: String = "")
data class FlowPoint(val up: Long, val down: Long)
data class Reading(val time: Long, val up: Long, val down: Long)
data class Meter(val last: Reading? = null, val history: List<FlowPoint> = emptyList()) {
    val current get() = history.lastOrNull()
    fun sample(next: Reading): Meter {
        val p = last ?: return Meter(next)
        val elapsed = next.time - p.time
        if (elapsed <= 0L) return this
        if (elapsed > 3500 || next.up < p.up || next.down < p.down) return Meter(next)
        val rate = FlowPoint((next.up - p.up) * 1000 / elapsed, (next.down - p.down) * 1000 / elapsed)
        return Meter(next, history.takeLast(47) + rate)
    }
}

data class Dashboard(
    val phase: Phase = Phase.OFF, val since: Long = 0, val profile: String = "",
    val mode: String = "", val exit: Exit = Exit(), val error: String = "",
    val meter: Meter = Meter(), val connected: Int = 0, val network: String = "",
    val dnsCache: Int = -1, val dnsMs: Long = -1, val dnsFailed: Boolean = false,
    val today: Long = 0, val logs: List<String> = emptyList(), val corePss: Long = 0,
) {
    val running get() = phase == Phase.RUNNING
    val busy get() = phase == Phase.STARTING || phase == Phase.STOPPING
    fun update(o: JSONObject): Dashboard {
        val state = Phase.valueOf(o.getString("state"))
        val start = o.optLong("since")
        val live = state == Phase.RUNNING
        val point = Reading(o.optLong("time"), o.optLong("up"), o.optLong("down"))
        return Dashboard(
            state, start, o.optString("profile"), o.optString("mode"),
            if (live) Exit(o.optString("ip"), o.optString("country"), o.optString("org"),
                o.optDouble("latitude").takeIf { it in -90.0..90.0 },
                o.optDouble("longitude").takeIf { it in -180.0..180.0 }, o.optBoolean("pending"),
                o.optString("city")) else Exit(),
            o.optString("error"),
            if (!live) Meter() else (if (since == start) meter else Meter()).sample(point),
            o.optInt("connections"), o.optString("net"), o.optInt("cache", -1),
            o.optLong("ms", -1), o.optBoolean("failed"), o.optLong("today"),
            o.strings("logs"), o.optLong("corePss")
        )
    }
}
fun amount(n: Long?): String {
    if (n == null || n < 0) return "—"
    if (n < 1024) return "$n B"
    var value = n.toDouble()
    var unit = 0
    while (value >= 1024 && unit < 4) { value /= 1024; unit++ }
    return "%.1f %s".format(Locale.ROOT, value, listOf("B", "KB", "MB", "GB", "TB")[unit])
}
fun uptime(seconds: Long) = max(0, seconds).let { "%02d:%02d:%02d".format(Locale.ROOT, it / 3600, it / 60 % 60, it % 60) }

/** Distances are relative to the viewport centre. Keep the pinch anchor
 * under the fingers even when the previous transform already had a pan. */
internal data class MapView(val zoom: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    fun transform(width: Int, height: Int, cx: Float, cy: Float, dx: Float, dy: Float, factor: Float): MapView {
        if (width <= 0 || height <= 0 || !factor.isFinite() || factor <= 0) return this
        val next = (zoom * factor).coerceIn(1f, 3.5f)
        if (next == 1f) return MapView()
        fun axis(size: Int, pan: Float, focus: Float, drag: Float): Float {
            val limit = size * (next - 1) / 2
            return (focus + (pan - focus) * (next / zoom) + drag).coerceIn(-limit, limit)
        }
        return MapView(next, axis(width, x, cx, dx), axis(height, y, cy, dy))
    }
}
