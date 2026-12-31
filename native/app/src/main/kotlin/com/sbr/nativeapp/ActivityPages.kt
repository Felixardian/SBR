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
import androidx.compose.ui.draw.clip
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
            if (results.isEmpty()) Column(Modifier.fillMaxSize().padding(bottom = 64.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Label(if (query.isBlank()) "暂无连接" else "无匹配连接", 17, weight = FontWeight.SemiBold)
                Gap(8)
                Label(if (d.running) "等待活动连接" else "运行服务后连接会显示在这里", 14, palette.dim)
            }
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
            } else LazyColumn {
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
    var hidden by remember { mutableStateOf<List<String>>(emptyList()) }
    val levels = listOf("全部级别", "trace", "debug", "info", "warn", "error", "fatal")
    var level by rememberSaveable { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    val events = (paused ?: a.state.logs).filter {
        it !in hidden && it.contains(query.trim(), true) && (level == 0 || it.contains(levels[level], true))
    }.asReversed()
    Column {
        Header(a, "日志") { Pill(Glyph.DOC, "会话日志") { a.message("仅保留本次会话事件") } }
        ScrollBody(top = 0, sides = 20, bottom = 20) {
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
                Label(event, 14, modifier = Modifier.padding(16.dp), lines = 6)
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
        ScrollBody(top = 28) {
            Segments(listOf("今天", "本月", "上个月"), period) { period = it }
            Gap(12)
            DestinationUsage(a, period, d.today)
            Gap(16)
            SessionUsage(a)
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
            Hint("用量为本机隧道累计（上行 + 下行），按日记账；本月含今天，上个月为完整自然月。")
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
                // Up/down share bar, so the split is visible at a glance.
                Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
                    val upShare = up.toFloat() / total
                    if (upShare > 0f) Box(Modifier.weight(upShare).fillMaxHeight().background(palette.primary))
                    if (upShare < 1f) Box(Modifier.weight(1f - upShare).fillMaxHeight().background(palette.mint))
                }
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
