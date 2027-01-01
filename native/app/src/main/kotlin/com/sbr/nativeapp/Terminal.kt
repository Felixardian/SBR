package com.sbr.nativeapp

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.*

// A bounded set of local read-only commands. Never run arbitrary text or echo unknown input.
internal fun consoleReply(command: String, state: Dashboard, summary: Summary?, memory: Footprint): String =
    when (command.trim().lowercase()) {
        "help" -> "status  服务状态\nprofile 配置统计\ntraffic 流量\ndns     DNS 缓存\nmem     内存\nlogs    事件数量\nclear   清屏"
        "status" -> "服务 ${state.phase.name} · 活动连接 ${state.connected}"
        "profile" -> if (summary == null) "未选择配置" else "节点 ${summary.nodes} · 策略组 ${summary.groups} · 规则 ${summary.rules}"
        "traffic" -> "今日 ${amount(state.today)} · 上传 ${amount(state.meter.last?.up)} · 下载 ${amount(state.meter.last?.down)}"
        "dns" -> "缓存 ${state.dnsCache.takeIf { it >= 0 } ?: "—"} · 延迟 ${state.dnsMs.takeIf { it >= 0 } ?: "—"} ms"
        "mem" -> "界面 PSS ${amount(memory.pss)} · 内核 ${amount(state.corePss)}"
        "logs" -> "运行事件 ${state.logs.size} 条 · 点右上角查看详情"
        "clear" -> ""
        else -> "未知命令，输入 help 查看支持的命令"
    }

@Composable internal fun TerminalPage(a: MainActivity) {
    var input by remember { mutableStateOf("") }
    var lines by remember { mutableStateOf(listOf(consoleReply("help", a.state, null, a.memory))) }
    val scroll = rememberScrollState()
    val style = TextStyle(color = palette.ink, fontSize = 15.sp, lineHeight = 23.sp, fontFamily = FontFamily.Monospace)
    fun run(value: String) {
        val cmd = value.trim().lowercase()
        val response = consoleReply(cmd, a.state, a.profile?.info, a.memory)
        input = ""
        lines = if (response.isEmpty()) emptyList()
            else (lines + if (response.startsWith("未知")) response else "› $cmd\n$response").takeLast(60)
    }
    LaunchedEffect(lines, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Column {
        Header(a, "终端") {
            Pill(Glyph.DOC, "查看日志") { a.open(Page.LOGS) }
            Pill(Glyph.TRASH, "清屏") { run("clear") }
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Label("本地诊断 · 只读命令，不支持系统 Shell 或 SSH", 13, palette.dim, lines = 2)
            Gap(12)
            Box(Modifier.weight(1f)) {
                Group {
                    Column(Modifier.fillMaxSize().iosOverscroll()
                        .verticalScroll(scroll, flingBehavior = rememberIosFling())
                        .padding(16.dp)) {
                        lines.forEach { BasicText(it, Modifier.padding(bottom = 12.dp), style = style) }
                    }
                }
            }
            Gap(12)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("help", "status", "profile", "traffic", "dns", "mem", "logs").forEach { Chip(it, true) { run(it) } }
            }
            Gap(10)
            Group {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("›", 22, palette.primary)
                    BasicTextField(input, { input = it.take(32) },
                        Modifier.weight(1f).padding(12.dp).semantics { contentDescription = "输入命令" },
                        textStyle = style, cursorBrush = SolidColor(palette.primary), singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onSend = { run(input) }))
                    TextAction("执行") { run(input) }
                }
            }
        }
    }
}
