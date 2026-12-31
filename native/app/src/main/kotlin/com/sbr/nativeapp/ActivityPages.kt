package com.sbr.nativeapp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.*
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
    var descending by rememberSaveable { mutableStateOf(true) }
    ScrollBody(top = 4) {
        BackRow(a, "连接")
        Gap(16)
        Search(query, "搜索主机、出站、规则或应用") { query = it }
        Gap(12)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Chip("活动 ${if (d.running) d.connected else 0}", true)
            Chip("全部网络") { a.message("暂无可筛选的网络明细") }
            Chip(if (descending) "时间 ↓" else "时间 ↑") { descending = !descending }
        }
        if (d.running) {
            Section(d.network.ifEmpty { "网络" })
            Group {
                FormRow("本次上行", amount(d.meter.last?.up))
                Rule(16)
                FormRow("本次下行", amount(d.meter.last?.down))
                Rule(16)
                FormRow("本次总流量", amount(d.meter.last?.let { it.up + it.down }))
            }
            Hint("当前内核仅提供汇总，无法按连接明细搜索或排序。")
        } else Empty("暂无连接", "运行服务后连接会显示在这里")
    }
}

@Composable internal fun RuntimeList(a: MainActivity, page: Page) {
    val dns = page == Page.DNS
    val d = a.state
    var query by remember { mutableStateOf("") }
    Column {
        Header(a, page.title) {
            Pill(Glyph.REFRESH, "刷新") { a.message(if (d.running) "运行数据自动刷新" else "连接后可查看") }
            if (dns) Pill(Glyph.TRASH, "清空缓存") { a.message("原生版暂不支持清空 DNS 缓存") }
            Pill(Glyph.PEN, if (dns) "编辑 DNS" else "编辑规则") {
                if (a.profile == null) a.message("请先创建并选择一个配置。")
                else a.open(if (dns) Page.DNS_EDITOR else Page.ROUTES)
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 16.dp).padding(top = 10.dp)) {
            Search(query, if (dns) "搜索域名、地址或类型" else "搜索条件、动作或出站") { query = it }
            Gap(19)
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Label(if (dns) "内存缓存" else "运行中配置 · 只读", 13, palette.dim)
                Label(if (d.running) "仅汇总" else "0 / 0", 13, palette.dim)
            }
            if (d.running) Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Gap(14)
                Group {
                    if (dns) {
                        FormRow("缓存条目", d.dnsCache.takeIf { it >= 0 }?.toString() ?: "—")
                        Rule(16)
                        FormRow("最近耗时", d.dnsMs.takeIf { it >= 0 }?.let { "$it ms" } ?: "—")
                        Rule(16)
                        FormRow("查询状态", when { d.dnsMs < 0 -> "待查询"; d.dnsFailed -> "异常"; else -> "正常" })
                    } else {
                        FormRow("路由规则", a.profile?.info?.rules?.toString() ?: "—")
                        Rule(16)
                        FormRow("规则集", a.profile?.info?.sets?.toString() ?: "—")
                    }
                }
                Hint("当前内核仅返回汇总，无法检索明细。")
            } else Box(Modifier.fillMaxWidth().weight(1f).padding(top = 20.dp), Alignment.Center) {
                Label("连接后可查看", 16, palette.dim)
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
    ScrollBody(top = 20, sides = 20, bottom = 20) {
        BackRow(a)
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

@Composable internal fun Traffic(a: MainActivity) {
    var period by rememberSaveable { mutableIntStateOf(0) }
    val d = a.state
    ScrollBody(top = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp().value.toInt() } + 8) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Pill(Glyph.BACK, "返回", 40, onClick = a::pop)
            Label("流量统计", 17, weight = FontWeight.Bold)
        }
        Gap(16)
        Segments(listOf("日", "周", "月"), period) { period = it }
        Gap(16)
        Group {
            if (period > 0 || d.today == 0L) {
                Label(if (period == 0) "暂无流量记录，运行服务后开始统计" else "原生版仅保留今日流量",
                    15, palette.dim, modifier = Modifier.padding(horizontal = 18.dp, vertical = 32.dp), lines = 2)
            } else {
                Column(Modifier.padding(18.dp)) {
                    Label("累计流量", 12, palette.dim)
                    Gap(3)
                    Label(amount(d.today), 34, weight = FontWeight.Bold)
                }
                FormRow("本次上行", amount(d.meter.last?.up))
                Rule(16)
                FormRow("本次下行", amount(d.meter.last?.down))
            }
        }
        if (d.running && period == 0) {
            Gap(16)
            Box(Modifier.fillMaxWidth().background(palette.primary, RoundedCornerShape(30.dp)).padding(18.dp)) {
                Wave(d.meter.history)
            }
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
