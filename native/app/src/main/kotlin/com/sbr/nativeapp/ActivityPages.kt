package com.sbr.nativeapp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Debug
import androidx.compose.foundation.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

// One activity row as the core reports it: host, outbound, network and the
// cumulative up/down bytes. The core sends no creation time, so the page
// stamps first-seen time itself; that stamp drives sorting and the
// per-minute grouping.
internal data class ConnRow(val host: String, val outbound: String, val network: String,
    val up: Long, val down: Long, val seenAt: Long) {
    val key get() = "$host\u0000$outbound\u0000$network"
    val total get() = up + down
    val direct get() = outbound.isBlank() || outbound.equals("direct", true) || outbound == "直连"
}

internal enum class ConnSort(val label: String) { NEWEST("时间 ↓"), OLDEST("时间 ↑"), TRAFFIC("流量 ↓") }

internal fun minuteLabel(epochMillis: Long): String {
    val time = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalTime()
    return "%02d:%02d".format(Locale.ROOT, time.hour, time.minute)
}

/** Filter by query + network, sort, then group by first-seen minute.
 *  Group order follows the sort: newest minute first for NEWEST/TRAFFIC,
 *  oldest first for OLDEST. */
internal fun connectionGroups(rows: List<ConnRow>, query: String, network: String,
    sort: ConnSort): List<Pair<String, List<ConnRow>>> {
    val needle = query.trim()
    val filtered = rows.filter { row ->
        (network.isEmpty() || row.network.equals(network, true)) &&
            (needle.isEmpty() || listOf(row.host, row.outbound, row.network)
                .any { it.contains(needle, true) })
    }
    val sorted = when (sort) {
        ConnSort.NEWEST -> filtered.sortedWith(compareByDescending<ConnRow> { it.seenAt }.thenByDescending { it.total })
        ConnSort.OLDEST -> filtered.sortedWith(compareBy<ConnRow> { it.seenAt }.thenByDescending { it.total })
        ConnSort.TRAFFIC -> filtered.sortedByDescending { it.total }
    }
    val groups = LinkedHashMap<String, MutableList<ConnRow>>()
    for (row in sorted) groups.getOrPut(minuteLabel(row.seenAt)) { mutableListOf() }.add(row)
    val entries = groups.entries.map { it.key to it.value.toList() }
    // TRAFFIC sorts rows by bytes, which interleaves minutes; present the
    // minute groups themselves newest-first so headers stay chronological.
    return if (sort == ConnSort.TRAFFIC) entries.sortedByDescending { it.first } else entries
}

internal data class Usage(val name: String, val up: Long, val down: Long) {
    val total get() = up + down
}

/** Proxy/direct split plus per-outbound and per-host rankings from the
 *  connection rows seen so far. Direct is the blank/direct outbound. */
internal fun usageSplit(rows: List<ConnRow>): Triple<Usage, Usage, List<Usage>> {
    fun sum(name: String, part: List<ConnRow>) =
        Usage(name, part.sumOf { it.up }, part.sumOf { it.down })
    val direct = sum("直连", rows.filter { it.direct })
    val proxy = sum("代理", rows.filter { !it.direct })
    val ranking = rows.groupBy { if (it.direct) "direct" else it.outbound }
        .map { (name, part) -> sum(name, part) }
        .sortedByDescending { it.total }
    return Triple(proxy, direct, ranking)
}

internal fun hostRanking(rows: List<ConnRow>, limit: Int = 8): List<Usage> =
    rows.groupBy { it.host.ifBlank { "—" } }
        .map { (name, part) -> Usage(name, part.sumOf { it.up }, part.sumOf { it.down }) }
        .sortedByDescending { it.total }
        .take(limit)

// Log lines arrive as "HH:mm:ss  [level] message". Match the bracketed
// level exactly so a message mentioning "error" is not an error line.
internal val logLevels = listOf("all", "trace", "debug", "info", "warn", "error", "fatal", "panic")
internal val logLevelLabels = listOf("全部级别", "Trace", "Debug", "Info", "Warn", "Error", "Fatal", "Panic")

internal fun logLevelOf(line: String): String {
    val open = line.indexOf('[')
    val close = if (open >= 0) line.indexOf(']', open) else -1
    if (open < 0 || close < 0) return ""
    return line.substring(open + 1, close).lowercase(Locale.ROOT)
}

internal fun filterLogs(lines: List<String>, level: String, query: String): List<String> {
    val needle = query.trim()
    return lines.filter { line ->
        (level == "all" || logLevelOf(line) == level) &&
            (needle.isEmpty() || line.contains(needle, true))
    }
}

/** Lines that arrived after a clear. The core keeps a 500-line ring and
 *  re-sends it whole, so clearing drops the longest suffix of the cleared
 *  snapshot that still prefixes the new one: appended lines survive,
 *  ring-evicted or restarted buffers do not resurrect cleared lines, and
 *  a new line identical to a cleared one still shows. */
internal fun logsAfterClear(snapshot: List<String>, cleared: List<String>): List<String> {
    if (cleared.isEmpty() || snapshot.isEmpty()) return snapshot
    var keep = minOf(cleared.size, snapshot.size)
    while (keep > 0 && cleared.takeLast(keep) != snapshot.take(keep)) keep--
    return snapshot.drop(keep)
}

/** The watermark only guards the window before :core confirms the clear.
 *  Appends grow the ring and eviction holds it at 500, so a snapshot
 *  smaller than the watermark means the core buffer really was emptied
 *  (or the process restarted): drop the watermark so lines arriving
 *  after the clear — even one identical to a cleared line — all show. */
internal fun watermarkAfter(snapshot: List<String>, cleared: List<String>): List<String> =
    if (cleared.isNotEmpty() && snapshot.size < cleared.size) emptyList() else cleared

@Composable internal fun Connections(a: MainActivity) {
    val d = a.state
    var query by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var network by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(ConnSort.NEWEST) }
    var rows by remember(d.since) { mutableStateOf(emptyList<ConnRow>()) }
    // First-seen stamps survive row refreshes for the whole session; a
    // connection that closes and reopens keeps its original minute, which
    // matches "when did this destination first appear" grouping.
    val seen = remember(d.since) { mutableMapOf<String, Long>() }
    LaunchedEffect(d.since, a.ready) {
        if (a.ready && d.running) while (true) {
            val now = System.currentTimeMillis()
            rows = a.rows("network").map { row ->
                val parsed = ConnRow(row.optString(0), row.optString(1), row.optString(2),
                    row.optLong(3), row.optLong(4), 0)
                parsed.copy(seenAt = seen.getOrPut(parsed.key) { now })
            }
            if (seen.size > 2000) {
                val live = rows.mapTo(HashSet()) { it.key }
                seen.keys.retainAll(live)
            }
            kotlinx.coroutines.delay(1500)
        }
    }
    val networks = rows.map { it.network.lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct().sorted()
    val groups = connectionGroups(rows, query, network, sort)
    val shown = groups.sumOf { it.second.size }
    Column {
        Header(a, "连接") {
            Pill(Glyph.CLOSE, "全部关闭") { if (d.running && d.connected > 0) confirm = true else a.message("暂无活动连接") }
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Gap(4)
            Search(query, "搜索主机、出站或网络") { query = it }
            Gap(12)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("活动 $shown", true)
                Chip(if (network.isEmpty()) "全部网络" else network.uppercase(Locale.ROOT)) {
                    val options = listOf("") + networks
                    network = options[(options.indexOf(network) + 1).mod(options.size)]
                }
                Chip(sort.label) {
                    sort = ConnSort.entries[(sort.ordinal + 1) % ConnSort.entries.size]
                }
            }
            Gap(12)
            Label("${d.connected} 个连接  ·  ↑ ${amount(d.meter.last?.up ?: 0)}  ·  ↓ ${amount(d.meter.last?.down ?: 0)}", 12, palette.dim)
            if (groups.isEmpty()) Column(Modifier.fillMaxSize().padding(bottom = 64.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Label(if (query.isBlank() && network.isEmpty()) "暂无连接" else "无匹配连接", 17, weight = FontWeight.SemiBold)
                Gap(8)
                Label(if (d.running) "等待活动连接" else "运行服务后连接会显示在这里", 14, palette.dim)
            }
            else LazyColumn(Modifier.iosOverscroll(), flingBehavior = rememberIosFling(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 28.dp)) {
                if (d.connected > 100) item { Hint("仅列出前 100 个连接") }
                items(groups, key = { it.first }) { (minute, members) ->
                    Column {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Label(minute, 13, palette.dim, FontWeight.SemiBold)
                            Label("${members.size} 个 · ${amount(members.sumOf { it.total })}", 13, palette.dim)
                        }
                        Group {
                            members.forEachIndexed { index, row ->
                                if (index > 0) Rule(16)
                                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Label(row.host.ifBlank { "—" }, 16, modifier = Modifier.weight(1f))
                                        Label(amount(row.total), 15, weight = FontWeight.SemiBold)
                                    }
                                    Gap(4)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Label("${row.outbound.ifBlank { "direct" }} · ${row.network.uppercase(Locale.ROOT)}",
                                            13, palette.dim, modifier = Modifier.weight(1f))
                                        Label("↑ ${amount(row.up)}  ↓ ${amount(row.down)}", 13, palette.dim)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirm) Confirm("关闭全部连接", "活动请求会中断，隧道将继续运行。", { confirm = false }) {
        confirm = false
        a.command("close")
    }
}

@Composable internal fun RuntimeRules(a: MainActivity) {
    val d = a.state
    var query by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var entries by remember(a.profile, d.since) { mutableStateOf(emptyList<EntryLabel>()) }
    LaunchedEffect(a.profile, d.since, revision) {
        if (d.running) a.profile?.let { profile ->
            val text = a.profileJson(profile.id)
            entries = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                Document.entries(org.json.JSONObject(text), Page.ROUTES)
            }
        }
    }
    Column {
        Header(a, "运行规则") {
            Pill(Glyph.REFRESH, "刷新规则") { revision++ }
            Pill(Glyph.PEN, "编辑规则") { a.open(if (a.profile == null) Page.PROFILES else Page.ROUTES) }
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Gap(16)
            Search(query, "搜索规则") { query = it }
            Gap(12)
            val visible = entries.filter { listOf(it.title, it.subtitle, it.detail).any { s -> s.contains(query, true) } }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label("运行中配置 · 只读", 14, palette.dim)
                Label("${visible.size} / ${entries.size}", 14, palette.dim)
            }
            if (visible.isEmpty()) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Label(if (!d.running) "连接后可查看" else if (entries.isEmpty()) "暂无规则" else "没有匹配的规则", 15, palette.dim)
                }
            } else LazyColumn(Modifier.iosOverscroll(), flingBehavior = rememberIosFling()) {
                items(visible) {
                    FormRow(it.subtitle.ifBlank { it.title }, it.detail)
                    Rule(0)
                }
            }
        }
    }
}

@Composable internal fun Logs(a: MainActivity) {
    var paused by remember { mutableStateOf<List<String>?>(null) }
    // The cleared snapshot is the page buffer's watermark: clearing empties
    // the buffer (paused copy included) and only lines arriving afterwards
    // are kept, instead of hiding matching strings forever.
    var cleared by remember { mutableStateOf<List<String>>(emptyList()) }
    // Once a snapshot comes back smaller than the watermark, :core has
    // emptied its ring and the watermark has done its job.
    LaunchedEffect(a.state.logs) { cleared = watermarkAfter(a.state.logs, cleared) }
    var level by rememberSaveable { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    val buffer = logsAfterClear(paused ?: a.state.logs, cleared)
    val events = filterLogs(buffer, logLevels[level], query).asReversed()
    Column {
        Header(a, "日志") { Pill(Glyph.DOC, "会话日志") { a.message("仅保留本次会话事件") } }
        ScrollBody(top = 0, sides = 20, bottom = 20) {
        Search(query, "搜索日志内容或级别") { query = it }
        Gap(12)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                Group { FormRow("级别", logLevelLabels[level], arrow = true) { level = (level + 1) % logLevels.size } }
            }
            Chip(if (paused == null) "暂停" else "继续") { paused = if (paused == null) buffer else null }
            Chip("清空") {
                // Clear the ring in :core over IPC so no later snapshot
                // resurrects these lines. The watermark (always the full
                // current snapshot, even while paused) covers the window
                // until a shrunken snapshot confirms the core clear.
                cleared = a.state.logs
                paused = null
                a.clearLogs()
            }
        }
        Gap(12)
        Label("日志（${events.size}）", 15, palette.dim)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
            listOf("复制", "分享", "保存", "崩溃报告").forEach { action ->
                Label(action, 15, palette.primary, modifier = Modifier.iosPress({
                    val text = events.joinToString("\n")
                    when {
                        action == "崩溃报告" -> a.message("暂无崩溃报告")
                        text.isEmpty() -> a.message("暂无日志")
                        action == "复制" -> a.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("运行事件", text))
                        action == "分享" -> a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                            .setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "分享运行事件"))
                        else -> a.saveEvents(text)
                    }
                }, scale = 0.9f, dim = 0.7f).padding(vertical = 12.dp))
            }
        }
        if (events.isEmpty()) Empty("暂无日志", "调整级别或搜索词")
        else Group {
            events.forEachIndexed { index, event ->
                if (index > 0) Rule(16)
                Label(event, 14, modifier = Modifier.padding(16.dp), lines = 6)
            }
        }
    }
    }
}

@Composable internal fun Traffic(a: MainActivity) {
    var period by rememberSaveable { mutableIntStateOf(0) }
    val d = a.state
    // Peak up/down per connection identity seen while this page is open, so
    // a connection that closes keeps its final bytes in the split/ranking
    // instead of dropping out. The core exposes no per-outbound ledger, so
    // this is a page-session view, labelled as such below.
    var peaks by remember(d.since) { mutableStateOf(emptyMap<String, ConnRow>()) }
    LaunchedEffect(d.since, a.ready) {
        if (a.ready && d.running) while (true) {
            val fresh = a.rows("network").map { row ->
                ConnRow(row.optString(0), row.optString(1), row.optString(2),
                    row.optLong(3), row.optLong(4), 0)
            }
            if (fresh.isNotEmpty()) {
                val next = peaks.toMutableMap()
                for (row in fresh) {
                    val old = next[row.key]
                    next[row.key] = if (old == null) row else old.copy(
                        up = maxOf(old.up, row.up), down = maxOf(old.down, row.down))
                }
                peaks = next
            }
            kotlinx.coroutines.delay(1500)
        }
    }
    Column {
        Header(a, "流量统计") { Pill(Glyph.MORE, "统计选项") { a.message("当前仅保留本机累计流量") } }
        ScrollBody(top = 28) {
            Segments(listOf("今天", "本月", "上个月"), period) { period = it }
            Gap(12)
            DestinationUsage(a, period, d.today)
            Gap(16)
            SessionUsage(a)
            Gap(16)
            SplitUsage(peaks.values.toList(), d.running)
            Gap(16)
            Group {
                Column(Modifier.padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Label("实时速率", 15, weight = FontWeight.Medium)
                        val rate = d.meter.current
                        Label("↑ ${amount(rate?.up ?: 0)}/s  ↓ ${amount(rate?.down ?: 0)}/s", 13, palette.dim)
                    }
                    Gap(8)
                    if (d.meter.history.size >= 2) Wave(d.meter.history)
                    else Label(if (d.running) "正在采样…" else "连接后显示实时速率曲线", 14, palette.dim,
                        modifier = Modifier.padding(vertical = 12.dp))
                }
            }
            Gap(16)
            Group { FormRow("连接", d.connected.toString(), Glyph.NET) { a.open(Page.NETWORK) } }
            Hint("用量为本机隧道累计（上行 + 下行），按日记账；本月含今天，上个月为完整自然月。代理/直连拆分与排行基于本页打开后见到的活动连接（前 100 个，已关闭的保留峰值），与上方记账口径不同。")
        }
    }
}

@Composable private fun ShareBar(first: Long, second: Long) {
    val total = first + second
    if (total <= 0) return
    Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
        val share = first.toFloat() / total
        if (share > 0f) Box(Modifier.weight(share).fillMaxHeight().background(palette.primary))
        if (share < 1f) Box(Modifier.weight(1f - share).fillMaxHeight().background(palette.mint))
    }
}

@Composable private fun UsageLine(usage: Usage, top: Long) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Label(usage.name, 15, modifier = Modifier.weight(1f))
            Label(amount(usage.total), 15, weight = FontWeight.SemiBold)
        }
        Gap(3)
        Label("↑ ${amount(usage.up)}  ↓ ${amount(usage.down)}", 12, palette.dim)
        if (top > 0 && usage.total > 0) {
            Gap(6)
            Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
                .background(palette.dim.copy(.15f))) {
                Box(Modifier.fillMaxWidth(usage.total.toFloat() / top).fillMaxHeight()
                    .background(palette.primary, RoundedCornerShape(3.dp)))
            }
        }
    }
}

@Composable private fun SplitUsage(rows: List<ConnRow>, running: Boolean) {
    val (proxy, direct, ranking) = usageSplit(rows)
    val hosts = hostRanking(rows)
    Section("代理 / 直连")
    Group {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label("代理", 14, palette.dim)
                Label(amount(proxy.total), 16, weight = FontWeight.SemiBold)
            }
            Label("↑ ${amount(proxy.up)}  ↓ ${amount(proxy.down)}", 12, palette.dim)
            Gap(8)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label("直连", 14, palette.dim)
                Label(amount(direct.total), 16, weight = FontWeight.SemiBold)
            }
            Label("↑ ${amount(direct.up)}  ↓ ${amount(direct.down)}", 12, palette.dim)
            if (proxy.total + direct.total > 0) {
                Gap(12)
                ShareBar(proxy.total, direct.total)
                Gap(6)
                val total = proxy.total + direct.total
                Label("代理占 ${proxy.total * 100 / total}% · 直连占 ${direct.total * 100 / total}%", 12, palette.dim)
            } else {
                Gap(6)
                Label(if (running) "暂无活动连接流量" else "未连接，连接后统计代理与直连", 13, palette.dim)
            }
        }
    }
    if (ranking.isNotEmpty()) {
        Section("出站排行")
        Group {
            ranking.take(8).forEachIndexed { index, usage ->
                if (index > 0) Rule(16)
                UsageLine(usage, ranking.first().total)
            }
        }
    }
    if (hosts.isNotEmpty()) {
        Section("主机排行")
        Group {
            hosts.forEachIndexed { index, usage ->
                if (index > 0) Rule(16)
                UsageLine(usage, hosts.first().total)
            }
        }
    }
}

@Composable private fun SessionUsage(a: MainActivity) {
    val d = a.state
    val up = d.meter.last?.up ?: 0
    val down = d.meter.last?.down ?: 0
    val total = up + down
    Group {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Label("本次会话", 14, palette.dim)
            Gap(4)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label("上行", 14, palette.dim)
                Label(amount(up), 16, weight = FontWeight.SemiBold)
            }
            Gap(6)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label("下行", 14, palette.dim)
                Label(amount(down), 16, weight = FontWeight.SemiBold)
            }
            if (total > 0) {
                Gap(12)
                ShareBar(up, down)
                Gap(6)
                Label("上行占 ${up * 100 / total}% · 下行占 ${down * 100 / total}%", 12, palette.dim)
            } else {
                Gap(6)
                Label(if (d.running) "暂无会话流量" else "未连接，连接后统计本次会话", 13, palette.dim)
            }
        }
    }
}

@Composable private fun DestinationUsage(a: MainActivity, period: Int, today: Long) {
    var total by remember(period) { mutableLongStateOf(0L) }
    var loaded by remember(period) { mutableStateOf(period == 0) }
    LaunchedEffect(period, today) {
        total = if (period == 0) today else a.traffic(period - 1)
        loaded = true
    }
    Group {
        Column(Modifier.fillMaxWidth().heightIn(min = 126.dp).padding(16.dp)) {
            Label(listOf("今日用量", "本月用量", "上月用量")[period], 14, palette.dim)
            Label(if (loaded) amount(total) else "…", 26, weight = FontWeight.SemiBold)
            Gap(6)
            Label(when {
                !loaded -> "正在读取本机记账…"
                total == 0L && !a.running -> "暂无流量记录，运行服务后开始统计"
                total == 0L -> "暂无流量记录"
                period == 0 -> "今天累计，含本次会话"
                period == 1 -> "本月累计，含今天"
                else -> "上个自然月累计"
            }, 14, palette.dim)
        }
    }
}

@Composable internal fun Memory(a: MainActivity) {
    val m = a.memory
    val ink = palette.primary
    var history by remember { mutableStateOf(emptyList<Long>()) }
    LaunchedEffect(m) { history = (history + m.headline).takeLast(48) }
    // Component breakdown comes straight from the platform summary stats,
    // refreshed whenever the headline footprint is resampled.
    val parts = remember(m) {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        fun stat(key: String) = (info.getMemoryStat(key)?.toLongOrNull() ?: 0L) * 1024L
        listOf(
            "Java 堆" to stat("summary.java-heap"),
            "原生堆" to stat("summary.native-heap"),
            "代码" to stat("summary.code"),
            "栈" to stat("summary.stack"),
            "Graphics" to stat("summary.graphics"),
            "其他私有" to stat("summary.private-other"),
            "系统" to stat("summary.system"),
        )
    }
    val core = a.state.corePss
    ScrollBody(top = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp().value.toInt() } + 8) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Pill(Glyph.BACK, "返回", 44, onClick = a::pop)
            Label("内存信息", 17, weight = FontWeight.Bold)
            Pill(Glyph.REFRESH, "刷新内存", 44) { a.sampleMemory() }
        }
        Gap(24)
        Label("界面 PSS（已扣 Graphics）", 16, palette.dim)
        Gap(4)
        Label(amount(m.headline), 38, weight = FontWeight.Bold)
        Gap(12)
        Canvas(Modifier.fillMaxWidth().height(122.dp)) {
            val top = (history.maxOrNull() ?: 1).coerceAtLeast(1)
            val path = Path()
            for (i in history.indices) {
                val x = size.width * i / (history.size - 1).coerceAtLeast(1)
                val y = size.height * (1f - .8f * history[i] / top)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, ink, style = Stroke(2.dp.toPx()))
        }
        Section("合计")
        Group {
            FormRow("界面 TOTAL PSS", amount(m.pss))
            Rule(16)
            FormRow("服务 TOTAL PSS", amount(core.takeIf { it > 0 }))
            Rule(16)
            FormRow("总计", amount(if (core > 0) m.pss + core else null))
        }
        Section("界面进程分项")
        Group {
            parts.forEachIndexed { i, (name, value) ->
                if (i > 0) Rule(16)
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Label(name, 15, modifier = Modifier.weight(1f))
                        Label(amount(value), 15, weight = FontWeight.SemiBold)
                    }
                    if (m.pss > 0 && value > 0) {
                        Gap(6)
                        Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
                            .background(palette.dim.copy(.15f))) {
                            Box(Modifier.fillMaxWidth((value.toFloat() / m.pss).coerceIn(0f, 1f))
                                .fillMaxHeight().background(palette.primary, RoundedCornerShape(3.dp)))
                        }
                        Gap(3)
                        Label("占界面 TOTAL PSS ${value * 100 / m.pss}%", 12, palette.dim)
                    }
                }
            }
        }
        Section("界面进程")
        Group {
            listOf("RSS" to m.rss, "PSS − 图形" to m.headline, "TOTAL PSS" to m.pss,
                "Graphics" to m.graphics, "原生堆已用" to m.heap,
                "原生堆已分配" to Debug.getNativeHeapSize(),
                "Java 堆已用" to (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()),
                "Java 堆上限" to Runtime.getRuntime().maxMemory()).forEachIndexed { i, (name, value) ->
                if (i > 0) Rule(16)
                FormRow(name, amount(value))
            }
        }
        Section("服务进程 · :core")
        Group { FormRow("TOTAL PSS", amount(core.takeIf { it > 0 })) }
        Hint("分项为界面进程的平台统计；服务进程当前只上报 TOTAL PSS 总量，无分项。界面与服务分开统计，总计为两者相加。")
    }
}
