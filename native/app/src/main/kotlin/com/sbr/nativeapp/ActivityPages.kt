package com.sbr.nativeapp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

@Composable internal fun Connections(a: MainActivity) {
    val d = a.state
    var query by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var rows by remember(d.since) { mutableStateOf(emptyList<org.json.JSONArray>()) }
    LaunchedEffect(d.since, a.ready) {
        if (a.ready && d.running) while (true) {
            rows = a.rows("network")
            kotlinx.coroutines.delay(1500)
        }
    }
    val results = rows.filter { row -> (0..2).any { row.optString(it).contains(query.trim(), true) } }
    Column {
        Header(a, "连接") {
            Pill(Glyph.CLOSE, "全部关闭") { if (d.running && d.connected > 0) confirm = true else a.message("暂无活动连接") }
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Gap(4)
            Search(query, "搜索主机、规则或代理") { query = it }
            Gap(12)
            Label("${d.connected} 个连接  ·  ↑ ${amount(d.meter.last?.up ?: 0)}  ·  ↓ ${amount(d.meter.last?.down ?: 0)}", 12, palette.dim)
            Gap(32)
            if (results.isEmpty()) Label(if (query.isBlank()) "暂无活动连接" else "无匹配连接", 14, palette.dim)
            else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (d.connected > 100) item { Hint("仅列出前 100 个连接") }
                items(results) { row ->
                    Group {
                        Column(Modifier.padding(16.dp)) {
                            Label(row.optString(0).ifBlank { "—" }, 16)
                            Label(row.optString(2) + " · " + row.optString(1), 13, palette.dim)
                            Label("↑ ${amount(row.optLong(3))}  ↓ ${amount(row.optLong(4))}", 13, palette.dim)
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

@Composable internal fun RuntimeList(a: MainActivity, page: Page) {
    val dns = page == Page.DNS
    val d = a.state
    var query by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var entries by remember(a.profile, d.since) { mutableStateOf(emptyList<EntryLabel>()) }
    LaunchedEffect(a.profile, d.since, revision) {
        if (d.running && !dns) a.profile?.let { profile ->
            val text = a.profileJson(profile.id)
            entries = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                Document.entries(org.json.JSONObject(text), Page.ROUTES)
            }
        }
    }
    Column {
        Header(a, if (dns) "DNS 检查" else "规则") {
            if (dns) {
                Pill(Glyph.GEAR, "DNS 设置") { a.open(if (a.profile == null) Page.PROFILES else Page.DNS_EDITOR) }
                Pill(Glyph.TRASH, "清空 DNS 缓存") { a.command("flush") }
            } else Pill(Glyph.REFRESH, "刷新规则") { revision++ }
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Gap(4)
            Search(query, if (dns) "搜索域名或 IP" else "搜索规则") { query = it }
            Gap(12)
            if (dns) {
                Label("${d.dnsCache.coerceAtLeast(0)} 条缓存记录", 12, palette.dim)
                Gap(32)
                Label(if (d.dnsCache <= 0) "暂无 DNS 记录" else "当前仅显示缓存总数", 14, palette.dim)
            } else if (entries.isEmpty()) {
                Gap(80)
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Mark(Glyph.LIST, 36, palette.dim)
                    Gap(12)
                    Label("暂无规则", 18, weight = FontWeight.Medium)
                    Gap(10)
                    Label("连接后将在这里显示当前配置的规则。", 14, palette.dim, lines = 3)
                }
            } else LazyColumn {
                items(entries.filter { listOf(it.title, it.subtitle, it.detail).any { s -> s.contains(query, true) } }) {
                    FormRow(it.subtitle.ifBlank { it.title }, it.detail)
                    Rule(0)
                }
            }
        }
    }
}

@Composable internal fun Logs(a: MainActivity) {
    var paused by remember { mutableStateOf<List<String>?>(null) }
    var hidden by remember { mutableStateOf<List<String>>(emptyList()) }
    val levels = listOf("全部级别", "trace", "debug", "info", "warn", "error", "fatal")
    var level by rememberSaveable { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    val events = (paused ?: a.state.logs).filter {
        it !in hidden && it.contains(query.trim(), true) && (level == 0 || it.contains(levels[level], true))
    }.asReversed()
    Column {
        Header(a, "日志") { Pill(Glyph.DOC, "会话日志") { a.message("仅保留本次会话事件") } }
        if (a.state.logs.isEmpty() && paused == null) {
            Box(Modifier.fillMaxSize().padding(horizontal = 32.dp), Alignment.Center) {
                Label("暂无会话日志。启动服务后会在此记录运行事件。", 15, palette.dim, lines = 4)
            }
            return@Column
        }
        ScrollBody(top = 20, sides = 20, bottom = 20) {
        Search(query, "搜索日志内容或级别") { query = it }
        Gap(12)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                Group { FormRow("级别", levels[level], arrow = true) { level = (level + 1) % levels.size } }
            }
            Chip(if (paused == null) "暂停" else "继续") { paused = if (paused == null) a.state.logs else null }
            Chip("清空") { hidden = paused ?: a.state.logs }
        }
        Gap(12)
        Label("日志（${events.size}）", 15, palette.dim)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
            listOf("复制", "分享", "保存", "崩溃报告").forEach { action ->
                Label(action, 15, palette.primary, modifier = Modifier.clickable {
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
                }.padding(vertical = 12.dp))
            }
        }
        if (events.isEmpty()) Empty("暂无日志", "调整级别或搜索词")
        else Group {
            events.forEachIndexed { index, event ->
                if (index > 0) Rule(16)
                Label(event, 14, modifier = Modifier.padding(16.dp), lines = 3)
            }
        }
    }
    }
}

@Composable internal fun Traffic(a: MainActivity) {
    var period by rememberSaveable { mutableIntStateOf(0) }
    val d = a.state
    Column {
        Header(a, "流量统计") { Pill(Glyph.MORE, "统计选项") { a.message("当前仅保留本机累计流量") } }
        ScrollBody(top = 2) {
            Segments(listOf("今天", "本月", "上个月"), period) { period = it }
            Gap(12)
            DestinationUsage(a, period, d.today)
            Gap(16)
            if (d.running && period == 0) Group { Column(Modifier.padding(16.dp)) { Wave(d.meter.history) } }
        }
    }
}

@Composable private fun DestinationUsage(a: MainActivity, period: Int, today: Long) {
    var total by remember(period) { mutableLongStateOf(0L) }
    LaunchedEffect(period, today) { total = if (period == 0) today else a.traffic(period - 1) }
    Group {
        Column(Modifier.fillMaxWidth().heightIn(min = 216.dp).padding(16.dp)) {
            Label("用量", 14, palette.dim)
            Label(amount(total), 26, weight = FontWeight.SemiBold)
            Gap(6)
            Label("本次上行  ${amount(a.state.meter.last?.up ?: 0)}    下行  ${amount(a.state.meter.last?.down ?: 0)}", 14)
            Gap(24)
            if (total == 0L) Hint("暂无流量记录")
        }
    }
    Gap(16)
    Group { FormRow("连接", a.state.connected.toString(), Glyph.NET) { a.open(Page.NETWORK) } }
}

@Composable internal fun Memory(a: MainActivity) {
    val m = a.memory
    val ink = palette.primary
    var history by remember { mutableStateOf(emptyList<Long>()) }
    LaunchedEffect(m) { history = (history + m.headline).takeLast(48) }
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
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            val top = (history.maxOrNull() ?: 1).coerceAtLeast(1)
            val path = Path()
            for (i in history.indices) {
                val x = size.width * i / (history.size - 1).coerceAtLeast(1)
                val y = size.height * (1f - .8f * history[i] / top)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, ink, style = Stroke(2.dp.toPx()))
        }
        Gap(20)
        Group {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                FormRow("规则程序（含主表）", "—", Glyph.LIST, Tint.purple, arrow = false)
                Rule()
                FormRow("共享空闲缓冲", "—", Glyph.CHIP, Color(0xffd70015), arrow = false)
            }
        }
        Section("界面进程")
        Group {
            listOf("RSS" to m.rss, "PSS − 图形" to m.headline, "TOTAL PSS" to m.pss, "Graphics" to m.graphics,
                "原生堆已用" to m.heap).forEachIndexed { i, (name, value) ->
                if (i > 0) Rule(16)
                FormRow(name, amount(value))
            }
        }
        Section("服务进程 · :core")
        Group { FormRow("TOTAL PSS", amount(a.state.corePss.takeIf { it > 0 })) }
    }
}
