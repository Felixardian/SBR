package com.sbr.nativeapp

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import kotlin.math.*

@Composable fun Setting(title: String, value: String = "", icon: Glyph? = null, click: (() -> Unit)? = null) {
    Group { FormRow(title, value, icon, arrow = click != null, click = click) }
}

@Composable fun Details(a: MainActivity, page: Page) {
    when (page) {
        Page.IPERF -> IperfPage(a)
        Page.TERMINAL -> TerminalPage(a)
        Page.REMOTE -> RemotePage(a)
        Page.PROXY -> ProxyPage(a)
        Page.LATENCY -> LatencyPage(a)
        Page.TOOLS -> Tools(a)
        Page.PROFILES -> Profiles(a)
        Page.SCAN -> ScanPage(a)
        Page.EDITOR -> Editor(a)
        Page.ENTRY, Page.RAW -> SourceEditor(a)
        Page.NODES, Page.GROUPS, Page.PROVIDERS, Page.SETS, Page.ROUTES, Page.INBOUNDS,
        Page.SERVERS, Page.DNS_RULES, Page.ENDPOINTS, Page.SERVICES -> EntryList(a, page)
        Page.GENERAL -> GeneralEditor(a)
        Page.DNS_EDITOR -> DnsEditor(a)
        Page.SETTINGS -> SettingsIndex(a)
        Page.CUSTOM, Page.THEME -> ThemeEditor(a)
        Page.GLASS -> Column {
            Header(a, page.title)
            ScrollBody(top = 16) {
                Group {
                    SwitchRow("模糊效果", a.appearance.blur) {
                        a.change(a.appearance.copy(blur = it))
                    }
                }
                Gap(16)
                Section("顶栏样式")
                Group {
                    TopBarStyle.entries.forEachIndexed { i, item ->
                        if (i > 0) Rule(16)
                        val active = item == a.appearance.topBar
                        Row(Modifier.fillMaxWidth().heightIn(min = 57.dp)
                            .clickable { a.change(a.appearance.copy(topBar = item)) }
                            .semantics { selected = active }.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Label(item.label, 16, modifier = Modifier.weight(1f))
                            if (active) Mark(Glyph.CHECK)
                        }
                    }
                }
                Gap(16)
                Section("底栏样式")
                Group {
                    BottomBarStyle.entries.forEachIndexed { i, item ->
                        if (i > 0) Rule(16)
                        val active = item == a.appearance.bottomBar
                        Row(Modifier.fillMaxWidth().heightIn(min = 57.dp)
                            .clickable { a.change(a.appearance.copy(bottomBar = item)) }
                            .semantics { selected = active }.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Label(item.label, 16, modifier = Modifier.weight(1f))
                            if (active) Mark(Glyph.CHECK)
                        }
                    }
                }
                Hint("玻璃只用于顶栏与底栏，卡片保持实色。液态玻璃需安卓 13+，以下自动降级毛玻璃。")
            }
        }
        Page.LAYOUT -> Column {
            Header(a, page.title) {
                Label("完成", 16, palette.primary, modifier = Modifier.clickable { a.pop() }.padding(10.dp))
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LayoutEditor(a)
            }
        }
        Page.NETWORK -> Connections(a)
        Page.LOGS -> Logs(a)
        Page.TRAFFIC -> Traffic(a)
        Page.MEMORY -> Memory(a)
        Page.RULES -> RuntimeRules(a)
        Page.DNS -> DnsCachePage(a)
        Page.ABOUT, Page.TAILSCALE, Page.WARP ->
            ToolDetail(a, page)
        Page.HOME -> Unit
        else -> Destination(a, page)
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
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.SpaceBetween) {
        Label("拖动右侧手柄排序",14,palette.dim)
        Label("恢复默认",15,palette.primary,modifier=Modifier.clickable { a.arrange(Tile.restore(null)) }.padding(8.dp))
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
