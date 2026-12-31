package com.sbr.nativeapp

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.*
import kotlinx.coroutines.CancellationException

@Composable fun Setting(title: String, value: String = "", icon: Glyph? = null, click: (() -> Unit)? = null) {
    Group { FormRow(title, value, icon, arrow = click != null, click = click) }
}

@Composable fun Details(a: MainActivity, page: Page) {
    when (page) {
        Page.PROXY, Page.GROUPS, Page.PROVIDERS -> ProxyPage(a, page)
        Page.TOOLS -> Tools(a)
        Page.PROFILES -> Profiles(a)
        Page.EDITOR -> Editor(a)
        Page.NODES -> NodeList(a)
        Page.THEME -> ThemeEditor(a)
        Page.LAYOUT -> Column {
            Header(a, page.title) {
                Label("完成", 16, palette.primary, modifier = Modifier.clickable { a.pop() }.padding(10.dp))
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LayoutEditor(a)
            }
        }
        Page.NETWORK -> Connections(a)
        Page.LOGS -> Logs(a)
        Page.TRAFFIC -> Traffic(a)
        Page.MEMORY -> Memory(a)
        Page.RULES, Page.DNS -> RuntimeList(a, page)
        Page.ABOUT, Page.SETTINGS, Page.DIAGNOSTICS, Page.REMOTE, Page.TAILSCALE, Page.BACKUP, Page.WARP ->
            ToolDetail(a, page)
        Page.SETS, Page.DNS_EDITOR, Page.GENERAL, Page.ROUTES, Page.INBOUNDS -> ConfigSummary(a, page)
        Page.HOME -> Unit
    }
}

@Composable private fun Profiles(a: MainActivity) {
    val current = a.profile
    val date = remember { SimpleDateFormat("MM-dd HH:mm", Locale.ROOT) }
    fun unavailable() = a.message("原生版暂不支持远程导入，请从文件中导入")
    ScrollBody {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Pill(Glyph.CLOSE, "关闭", 48, 50) { a.open(Page.HOME) }
            Label("配置列表", 17, weight = FontWeight.Bold)
            Pill(Glyph.REFRESH, "更新远程配置", 48, 50) { a.message("没有可更新的远程配置") }
        }
        Section("配置文件")
        Group {
            if (a.profiles.isEmpty()) FormRow(if (a.loading) "正在校验…" else "暂无配置")
            a.profiles.forEachIndexed { index, profile -> key(profile.id) {
                if (index > 0) Rule(16)
                val selected = a.selected == profile.id
                SwipeDelete(enabled = !a.running && !a.locked && !selected, remove = { a.remove(profile) }) {
                    Row(Modifier.fillMaxWidth().clickable(enabled = !selected) { a.select(profile) }
                        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Label(profile.name, 16)
                            Label("最后修改：" + date.format(Date(profile.modified)), 13, palette.dim)
                        }
                        Label("改名", 15, palette.primary,
                            modifier = Modifier.clickable(enabled = !a.locked) { a.rename(profile) }.padding(10.dp))
                        if (selected) Mark(Glyph.CHECK, 17)
                    }
                }
            } }
        }
        Section("导入")
        Group {
            FormRow("从 URL 下载", icon = Glyph.DOWNLOAD, tint = Tint.purple, blue = true, click = ::unavailable)
            Rule()
            FormRow("从二维码下载", icon = Glyph.QR, tint = Tint.purple, blue = true, click = ::unavailable)
            Rule()
            FormRow("从文件中导入", icon = Glyph.DOWNLOAD, tint = Tint.purple, blue = true, click = a::browse)
        }
        Section("编辑")
        Group {
            FormRow("编辑", icon = Glyph.PEN, blue = true,
                click = current?.let { { a.message("原生版暂不支持修改配置正文") } })
            Rule()
            FormRow("可视化编辑器", icon = Glyph.APPS, blue = true) { a.open(Page.EDITOR) }
        }
        Section("创建")
        Group {
            FormRow("从服务提供商链接创建", icon = Glyph.DOWNLOAD, tint = Tint.teal, blue = true, click = ::unavailable)
            Rule()
            FormRow("创建一个空的配置文件", icon = Glyph.PLUS, tint = Tint.teal, blue = true) { a.create() }
            Rule()
            FormRow("复制当前配置", icon = Glyph.COPY, tint = Tint.green, blue = true,
                click = current?.let { { a.create(it) } })
        }
    }
}

@Composable private fun Editor(a: MainActivity) {
    val info = a.profile?.info
    fun Int?.count() = this?.toString() ?: "—"
    fun go(page: Page) {
        if (info == null) a.message("请先创建并选择一个配置。") else a.open(page)
    }
    ScrollBody(top = 4) {
        BackRow(a)
        Section("通用")
        Group {
            FormRow("通用", icon = Glyph.GEAR, tint = Tint.grey) { go(Page.GENERAL) }
            Rule()
            FormRow("DNS", "${info?.dns.count()} 服务器 · ${info?.dnsRules.count()} 规则", Glyph.PIN) { go(Page.DNS_EDITOR) }
        }
        Hint("日志级别和 DNS 设置。")
        Section("代理")
        Group {
            FormRow("本地代理", info?.nodes.count(), Glyph.LIST) { go(Page.NODES) }
            Rule()
            FormRow("策略组", info?.groups.count(), Glyph.LAYERS, Tint.teal) { go(Page.GROUPS) }
            Rule()
            FormRow("代理集", info?.providers.count(), Glyph.DOWNLOAD, Tint.teal) { go(Page.PROVIDERS) }
        }
        Hint("策略组与代理集。")
        Section("规则")
        Group {
            FormRow("规则", info?.rules.count(), Glyph.CHECK, Tint.purple) { go(Page.ROUTES) }
            Rule()
            FormRow("规则集", info?.sets.count(), Glyph.DOC, Tint.purple) { go(Page.SETS) }
        }
        Hint("路由规则与规则集。")
        Section("入站")
        Group { FormRow("入站", info?.inbounds.count(), Glyph.DOWNLOAD) { go(Page.INBOUNDS) } }
        Hint("入站接收本机或局域网连接，如 TUN、混合端口、SOCKS、HTTP。")
        var advanced by rememberSaveable { mutableStateOf(false) }
        Gap(16)
        Group {
            FormRow("高级", "7", arrow = true) { advanced = !advanced }
            if (advanced) listOf("端点", "HTTP 客户端", "NTP", "证书", "证书提供商", "服务", "网络命名空间").forEach {
                Rule(16)
                FormRow(it, "暂未接入")
            }
        }
    }
}

@Composable private fun ConfigSummary(a: MainActivity, page: Page) {
    val info = a.profile?.info
    Column {
        Header(a, page.title)
        ScrollBody(top = 4) {
            Section(a.profile?.name ?: "请先选择配置")
            Group {
                when (page) {
                    Page.DNS_EDITOR -> {
                        FormRow("DNS 服务器", info?.dns?.toString() ?: "—")
                        Rule(16)
                        FormRow("DNS 规则", info?.dnsRules?.toString() ?: "—")
                    }
                    Page.GENERAL -> FormRow("出站模式", a.chosen)
                    Page.ROUTES -> FormRow("路由规则", info?.rules?.toString() ?: "—")
                    Page.SETS -> FormRow("规则集", info?.sets?.toString() ?: "—")
                    Page.INBOUNDS -> FormRow("入站", info?.inbounds?.toString() ?: "—")
                    else -> Unit
                }
            }
            Hint("仅显示当前配置摘要。")
        }
    }
}

@Composable private fun NodeList(a: MainActivity) {
    val id = a.profile?.id
    var entries by remember(id) { mutableStateOf<List<NodePreview>?>(null) }
    var failed by remember(id) { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var query by rememberSaveable(id) { mutableStateOf("") }
    LaunchedEffect(id, revision) {
        failed = false
        if (id != null) try { entries = a.nodes(id) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val nodes = remember(query, entries) {
        entries?.filter { it.name.contains(query.trim(), true) || it.type.contains(query.trim(), true) }
    }
    Column {
        Header(a, Page.NODES.title) {
            Pill(Glyph.REFRESH, "刷新") { revision++ }
            Pill(Glyph.DOWNLOAD, "导入链接") { a.message("原生版仅支持从配置列表导入文件") }
            Chip("添加", true) { a.message("本地节点暂为只读") }
        }
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Search(query, "搜索 Tag、类型") { query = it }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 28.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)) {
            when {
                id == null -> item { Setting("请先选择配置", click = { a.pop() }) }
                failed -> item { Hint("无法读取当前配置，请重新选择配置。") }
                nodes == null -> item { Hint("正在读取节点…") }
                nodes.isEmpty() -> item {
                    Group { FormRow(if (query.isBlank()) "当前配置没有本地节点。" else "没有匹配的节点。") }
                }
                else -> {
                    itemsIndexed(nodes) { index, node ->
                        val first = if (index == 0) 26.dp else 0.dp
                        val last = if (index == nodes.lastIndex) 26.dp else 0.dp
                        Column(Modifier.fillMaxWidth().background(palette.card, RoundedCornerShape(first, first, last, last))) {
                            if (index > 0) Rule(16)
                            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Label(node.name, 16)
                                    Label(if (node.endpoint) "端点 · ${node.type}" else node.type, 13, palette.dim)
                                }
                                Label("只读", 13, palette.dim)
                            }
                        }
                    }
                    item { Hint("仅显示名称与类型，其他字段保持不变。") }
                }
            }
        }
    }
}
@Composable private fun SwipeDelete(enabled: Boolean=true, remove: ()->Unit, content: @Composable ()->Unit) {
    val width=with(LocalDensity.current) { 84.dp.toPx() }
    var offset by remember(enabled) { mutableFloatStateOf(0f) }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))) {
        if (offset < 0f) Box(Modifier.matchParentSize(),Alignment.CenterEnd) {
            Box(Modifier.width(84.dp).fillMaxHeight().background(Color(0xffbc344e))
                .clickable { if (enabled) remove() },Alignment.Center) {
                Label("删除",15,Color.White,FontWeight.SemiBold)
            }
        }
        Box(Modifier.offset { IntOffset(offset.roundToInt(),0) }
            .pointerInput(enabled,width) {
                if (enabled) detectHorizontalDragGestures(
                    onDragEnd={ offset=if (offset < -width*.4f) -width else 0f },
                    onDragCancel={ offset=0f }) { event,dx ->
                        event.consume()
                        offset=(offset+dx).coerceIn(-width,0f)
                    }
            }) { content() }
    }
}
@Composable private fun LayoutEditor(a: MainActivity) {
    Row(Modifier.fillMaxWidth().heightIn(min=40.dp), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.SpaceBetween) {
        Label("拖动右侧手柄排序",14,palette.dim)
        Label("恢复默认",15,palette.primary,modifier=Modifier.clickable { a.arrange(Tile.entries.toList()) }.padding(8.dp))
    }
    val step = with(LocalDensity.current) { 66.dp.toPx() }
    val current by rememberUpdatedState(a.cards)
    for (item in a.cards) key(item) {
        var drift by remember { mutableFloatStateOf(0f) }
        var dragging by remember { mutableStateOf(false) }
        Box(Modifier.zIndex(if (dragging) 1f else 0f).offset { IntOffset(0,drift.roundToInt()) }) {
            SwipeDelete(remove={ a.arrange(a.cards-item) }) {
                SurfacePanel(strong=dragging) {
                    Row(Modifier.fillMaxWidth().height(58.dp).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp).clip(CircleShape).clickable { a.arrange(a.cards-item) }
                            .semantics { contentDescription = "移除"+item.label }, Alignment.Center) {
                            Box(Modifier.size(20.dp).border(2.dp, Color(0xffc73242), CircleShape), Alignment.Center) {
                                Spacer(Modifier.size(10.dp, 2.dp).background(Color(0xffc73242)))
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Label(item.label,16,weight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                        Box(Modifier.size(46.dp).semantics {
                            contentDescription="拖动"+item.label
                            customActions=listOf(-1 to "上移",1 to "下移").map { (delta,label) ->
                                CustomAccessibilityAction(label) {
                                    val from=a.cards.indexOf(item)
                                    val to=from+delta
                                    if (to !in a.cards.indices) false else {
                                        a.arrange(a.cards.toMutableList().apply { add(to,removeAt(from)) }); true
                                    }
                                }
                            }
                        }.pointerInput(item,step) {
                            var order=current
                            detectVerticalDragGestures(
                                onDragStart={ order=current; dragging=true },
                                onDragEnd={ drift=0f; dragging=false },
                                onDragCancel={ drift=0f; dragging=false }
                            ) { event,dy ->
                                event.consume()
                                drift+=dy
                                while(abs(drift)>step*.5f) {
                                    val from=order.indexOf(item)
                                    val delta=if(drift>0) 1 else -1
                                    val to=from+delta
                                    if(to !in order.indices) { drift=0f; break }
                                    order=order.toMutableList().apply { add(to,removeAt(from)) }
                                    a.arrange(order)
                                    drift-=step*delta
                                }
                            }
                        },Alignment.Center) { Mark(Glyph.GRIP,24,palette.dim) }
                    }
                }
            }
        }
    }
    if (a.cards.size < Tile.entries.size) {
        Section("添加卡片")
        for (item in Tile.entries-a.cards.toSet()) Setting(item.label,"添加",Glyph.PLUS) { a.arrange(a.cards+item) }
    }
    Group {
        Column(Modifier.padding(18.dp)) {
            Label("离线定位库", 16, weight = FontWeight.SemiBold)
            Hint("内置 2026-12 · 本机离线查询出口国家、服务商和位置，位置为国家中心估算值")
            Hint("地图数据 Natural Earth\nIP 数据 DB-IP.com · CC BY 4.0")
        }
    }
}
