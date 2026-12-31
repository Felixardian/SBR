package com.sbr.nativeapp

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import java.text.SimpleDateFormat
import java.util.*

@Composable private fun ConfigAction(label: String, icon: Glyph, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = click)
        .heightIn(min = 64.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Badge(icon, tint = if (icon == Glyph.PEN || icon == Glyph.APPS) palette.primary else palette.mint)
        Spacer(Modifier.width(22.dp))
        Label(label, 16, modifier = Modifier.weight(1f))
        Mark(Glyph.NEXT, 18, palette.dim)
    }
}

@Composable internal fun Profiles(a: MainActivity) {
    val date = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT) }
    var menu by remember { mutableStateOf<Profile?>(null) }
    var remove by remember { mutableStateOf<Profile?>(null) }
    var refresh by remember { mutableStateOf(emptyList<Profile>()) }
    var download by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    fun open(page: Page) {
        if (a.profile == null) a.message("请先导入或创建配置") else a.open(page)
    }
    Column {
        Header(a, Page.PROFILES.title) {
            if (a.loading) Label("处理中…", 14, palette.dim)
            else Pill(Glyph.REFRESH, "全部更新") {
                refresh = a.profiles.filter { it.subscription != null }
                if (refresh.isEmpty()) a.message("没有可更新的订阅")
            }
        }
        ScrollBody(top = 28, bottom = 39) {
            Caption("配置")
            Group {
                if (a.profiles.isEmpty()) FormRow(if (a.loading) "正在校验…" else "暂无配置")
                a.profiles.forEachIndexed { i, profile ->
                    if (i > 0) Rule(16)
                    val active = a.selected == profile.id
                    Row(Modifier.fillMaxWidth().background(palette.primary.copy(if (active) .10f else 0f))
                        .clickable { a.select(profile) }.semantics { selected = active }
                        .heightIn(min = 68.5.dp).padding(start = 12.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp), Alignment.Center) {
                            if (active) Mark(Glyph.CHECK, 20)
                            else Spacer(Modifier.size(18.dp).border(1.dp, palette.dim, CircleShape))
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Label(profile.name, 16, weight = FontWeight.Medium)
                            val quota = profile.subscription
                            if (quota == null) Label("修改时间 " + date.format(Date(profile.modified)), 12, palette.dim)
                            else {
                                Gap(5)
                                Label(quota.usage, 13, palette.primary, lines = 2)
                                quota.fraction?.let { fraction ->
                                    Gap(6)
                                    Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(palette.dim.copy(.12f))) {
                                        Spacer(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(palette.mint))
                                    }
                                }
                                Gap(5)
                                Label(quota.expiry(), 13, palette.dim)
                                Label("更新于 " + date.format(Date(quota.refreshed)), 12, palette.dim)
                            }
                        }
                        Pill(Glyph.MORE, "更多选项") { menu = profile }
                    }
                }
            }
            Gap(36)
            Caption("导入")
            Group {
                ConfigAction("从 URL 下载", Glyph.DOWNLOAD) { download = true }
                ConfigAction("扫码导入", Glyph.QR) { a.open(Page.SCAN) }
                ConfigAction("从服务提供商链接创建", Glyph.CLOUD) { download = true }
                ConfigAction("从文件中导入", Glyph.DOC, a::browse)
                Row(Modifier.fillMaxWidth().heightIn(min = 80.5.dp).padding(start = 72.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label("检测已复制的链接", 16)
                        Label("仅在粘贴链接后读取，打开应用时不会访问剪贴板。", 14, palette.dim, lines = 3)
                    }
                    Label("手动", 13, palette.dim)
                }
            }
            Gap(36)
            Caption("编辑")
            Group {
                ConfigAction("编辑", Glyph.PEN) { open(Page.RAW) }
                ConfigAction("可视化编辑器", Glyph.APPS) { open(Page.EDITOR) }
            }
            Gap(36)
            Caption("创建")
            Group {
                ConfigAction("创建一个空的配置文件", Glyph.PLUS) { a.create() }
                ConfigAction("复制当前配置", Glyph.COPY) {
                    a.profile?.let { a.create(it) } ?: a.message("请先选择配置")
                }
            }
            Gap(36)
            Caption("导出")
            Group { ConfigAction("导出", Glyph.REPLY) { export = true } }
        }
    }
    menu?.let { profile ->
        ChoiceSheet(profile.name, { menu = null }) {
            fun edit(page: Page) {
                menu = null
                if (a.selected != profile.id) a.select(profile)
                if (a.selected == profile.id) a.open(page)
            }
            if (profile.subscription != null) FormRow("更新订阅", icon = Glyph.REFRESH, arrow = false) {
                menu = null
                refresh = listOf(profile)
            }
            FormRow("编辑", icon = Glyph.PEN, arrow = false) { edit(Page.RAW) }
            FormRow("可视化编辑器", icon = Glyph.APPS, arrow = false) { edit(Page.EDITOR) }
            FormRow("改名", icon = Glyph.DOC, arrow = false) { menu = null; a.rename(profile) }
            Rule(16)
            FormRow("删除", icon = Glyph.TRASH, arrow = false) { menu = null; remove = profile }
            Gap(7)
        }
    }
    if (refresh.isNotEmpty()) Confirm("更新订阅", "重新下载 ${refresh.size} 份订阅。通过校验的内容将覆盖本机修改，是否继续？",
        { refresh = emptyList() }) {
        a.refreshSubscriptions(refresh)
        refresh = emptyList()
    }
    remove?.let { profile ->
        Confirm("删除配置", "确定删除本机的“${profile.name}”？", { remove = null }) {
            remove = null
            a.remove(profile)
        }
    }
    if (export) Confirm("导出配置", "JSON 可能包含节点凭据。请保存到可信位置。", { export = false }) {
        export = false
        a.exportProfile()
    }
    if (download) Download(a) { download = false }
}

@Composable internal fun Confirm(title: String, body: String, close: () -> Unit, accept: () -> Unit) {
    Dialog(close) {
        Group {
            Column(Modifier.padding(24.dp)) {
                Label(title, 21, weight = FontWeight.Medium)
                Gap(16)
                Label(body, 15, palette.dim, lines = 6)
                Gap(18)
                Row(Modifier.align(Alignment.End)) {
                    TextAction("取消", close)
                    TextAction("确定", accept)
                }
            }
        }
    }
}

@Composable internal fun TextAction(text: String, click: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = click)
        .padding(horizontal = 14.dp), Alignment.Center) { Label(text, 15, palette.primary, FontWeight.Medium) }
}

@Composable internal fun Field(value: String, hint: String, masked: Boolean = false, change: (String) -> Unit) {
    BasicTextField(value, change, Modifier.fillMaxWidth().heightIn(min = 56.dp)
        .border(1.dp, palette.dim.copy(.55f), RoundedCornerShape(12.dp)).padding(14.dp)
        .semantics { contentDescription = hint }, singleLine = true,
        visualTransformation = if (masked) androidx.compose.ui.text.input.PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
        textStyle = TextStyle(color = palette.ink, fontSize = 16.sp), cursorBrush = SolidColor(palette.primary),
        decorationBox = { input -> Box { if (value.isEmpty()) Label(hint, 15, palette.dim); input() } })
}

@Composable private fun Download(a: MainActivity, close: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    Dialog(close) {
        Box(Modifier.padding(top = 36.dp)) { Group {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
                Label("下载配置", 22)
                Gap(18)
                Field(url, "配置 URL", masked = true) { url = it }
                Gap(12)
                Field(name, "文件名（可选）") { name = it.take(48) }
                Gap(14)
                Label("通过 HTTPS 下载 sing-box JSON 或节点订阅，校验后导入。链接保存在本机供手动更新，不随配置导出。", 14, palette.dim, lines = 4)
                Gap(36)
                Row(Modifier.align(Alignment.End)) {
                    TextAction("取消", close)
                    TextAction("下载") { if (a.download(url.trim(), name.trim())) close() }
                }
            }
        } }
    }
}

@Composable internal fun Editor(a: MainActivity) {
    val info = a.profile?.info
    Column {
        Header(a, "可视化编辑器") { Pill(Glyph.DOC, "编辑 JSON") { a.open(Page.RAW) } }
        ScrollBody(top = 8, bottom = 24) {
            Caption("通用", 16)
            Group {
                FormRow("通用", icon = Glyph.GEAR) { a.open(Page.GENERAL) }
                Rule()
                FormRow("DNS", icon = Glyph.DNS) { a.open(Page.DNS_EDITOR) }
            }
            Box(Modifier.heightIn(min = 36.dp).padding(horizontal = 16.dp), Alignment.CenterStart) {
                Label("日志级别与 DNS 设置。", 14, palette.dim)
            }
            Gap(16)
            Caption("代理", 16)
            Group {
                FormRow("本地代理", (info?.nodes ?: 0).toString(), Glyph.GLOBE) { a.open(Page.NODES) }
                Rule()
                FormRow("策略组", (info?.groups ?: 0).toString(), Glyph.LAYERS, Tint.teal) { a.open(Page.GROUPS) }
                Rule()
                FormRow("代理集", (info?.providers ?: 0).toString(), Glyph.CLOUD) { a.open(Page.PROVIDERS) }
            }
            Footer("管理出站节点、策略组与代理集。在代理页展开策略组，可查看组内成员与当前选择。")
            Caption("规则", 16)
            Group {
                FormRow("规则", (info?.rules ?: 0).toString(), Glyph.LIST) { a.open(Page.ROUTES) }
                Rule()
                FormRow("规则集", (info?.sets ?: 0).toString(), Glyph.DOC) { a.open(Page.SETS) }
            }
            Footer("从上到下依次匹配规则。条件与动作采用 sing-box 的路由字段，未匹配的连接使用默认出站。")
            Caption("入站", 16)
            Group {
                FormRow("入站", (info?.inbounds ?: 0).toString(), Glyph.DOWNLOAD) { a.open(Page.INBOUNDS) }
                Rule()
                FormRow("端点", icon = Glyph.PIN) { a.open(Page.ENDPOINTS) }
                Rule()
                FormRow("服务", icon = Glyph.DNS) { a.open(Page.SERVICES) }
            }
        }
    }
}

@Composable private fun Footer(text: String) {
    Box(Modifier.heightIn(min = 92.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Label(text, 14, palette.dim, lines = 4)
    }
}
