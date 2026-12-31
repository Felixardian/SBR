package com.sbr.nativeapp

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import top.yukonga.miuix.kmp.basic.Text
import kotlin.math.*

@Composable fun Label(s: String, size: Int = 15, color: Color = palette.ink,
                      weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier,
                      end: Boolean = false, lines: Int = 1) {
    Text(s, modifier, color = color, fontSize = size.sp, fontWeight = weight,
        lineHeight = (size * 1.28f).sp, maxLines = lines, overflow = TextOverflow.Ellipsis,
        textAlign = if (end) TextAlign.End else TextAlign.Start)
}
@Composable fun Heading(icon: Glyph, text: String, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Mark(icon); Label(text,16,weight=FontWeight.SemiBold)
    }
}
@Composable fun ButtonIcon(icon: Glyph, description: String, click: () -> Unit) {
    Box(Modifier.size(46.dp).clip(CircleShape).clickable(onClick = click)
        .semantics { contentDescription = description; role = Role.Button }, Alignment.Center) {
        Mark(icon,22,palette.ink)
    }
}

@Composable fun Screen(a: MainActivity, page: Page, scroll: LazyListState) {
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),Alignment.TopCenter) {
        Box(Modifier.widthIn(max=620.dp).fillMaxSize()) {
            val saved = rememberSaveableStateHolder()
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f)) {
                    saved.SaveableStateProvider(page.name) {
                        if (page == Page.HOME) Home(a, scroll) else Details(a, page)
                    }
                }
                val tab = page.dock
                if (tab != null) {
                    Box(Modifier.padding(vertical = 8.dp).widthIn(max = 344.dp).fillMaxWidth(.88f)) {
                        SurfacePanel(radius = 32.dp, dock = true) { Dock(tab, a::open) }
                    }
                }
            }
        }
    }
}

@Composable private fun Top(a: MainActivity) {
    var modes by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
        Row(Modifier.clip(CircleShape)
            .clickable(role = Role.Button) { a.open(Page.PROFILES) }
            .semantics { contentDescription = "切换配置" }
            .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Mark(Glyph.LAYERS, 22, palette.ink)
            Label(a.profile?.name ?: "尚未选择配置", 16, weight = FontWeight.Medium)
        }
        }
        Row(Modifier.heightIn(min = 48.dp).clip(CircleShape).background(palette.card)
            .clickable(role = Role.Button) { modes = true }.semantics { contentDescription = "出站模式" }
            .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(modeName(a.chosen).ifEmpty { "出站" }, 14, weight = FontWeight.Medium, modifier = Modifier.widthIn(max = 82.dp))
            Spacer(Modifier.width(5.dp))
            Mark(Glyph.DOWN, 16, palette.ink)
        }
        ButtonIcon(Glyph.PEN, "编辑卡片") { a.open(Page.LAYOUT) }
    }
    if (modes) Dialog({ modes = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { modes = false }
            .padding(horizontal = 8.dp).padding(top = 62.dp), contentAlignment = Alignment.TopEnd) {
            Column(Modifier.widthIn(max = 280.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp))
                .background(palette.card).clickable(interactionSource = null, indication = null) {}
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp)) {
                val available = a.profile?.info?.modes.orEmpty()
                Label(when {
                    a.profile == null -> "请先选择配置"
                    available.isEmpty() -> "当前配置未设置出站模式"
                    else -> "当前配置支持的模式可以直接切换。"
                }, 13, palette.dim, lines = 2)
                Gap(8)
                available.forEach { mode ->
                    val enabled = !a.locked
                    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp)
                        .clickable(enabled = enabled, role = Role.RadioButton) { modes = false; a.chooseMode(mode) }
                        .semantics { selected = mode == a.chosen }, verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(32.dp), Alignment.CenterStart) {
                            if (mode == a.chosen) Mark(Glyph.CHECK, 19)
                            else Spacer(Modifier.size(16.dp).border(1.dp, palette.dim, CircleShape))
                        }
                        Column {
                            Label(modeName(mode), 16, if (enabled) palette.ink else palette.dim)
                            Label(when {
                                mode == "Rule" -> "按路由规则选择出站"
                                mode == "Global" -> "按全局规则转发流量"
                                mode == "Direct" -> "按直连规则转发流量"
                                else -> "自定义模式"
                            }, 13, palette.dim, lines = 2)
                        }
                    }
                }
                Gap(12)
                Rule(0)
                TextAction(if (available.isEmpty()) "查看配置" else "更改默认模式") {
                    modes = false
                    a.open(if (available.isEmpty()) Page.PROFILES else Page.GENERAL)
                }
            }
        }
    }
}

private fun modeName(mode: String) = when (mode) {
    "Rule" -> "规则"
    "Global" -> "全局"
    "Direct" -> "直连"
    else -> mode
}

@Composable private fun Home(a: MainActivity, scroll: LazyListState) {
    val rows = remember(a.cards) {
        buildList<List<Tile>> {
            for (item in a.cards) {
                val short = setOf(Tile.LOG,Tile.TRAFFIC)
                if (item in short && lastOrNull()?.singleOrNull() in short) {
                    val first = removeAt(lastIndex)
                    add(first+item)
                } else add(listOf(item))
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = scroll, verticalArrangement=Arrangement.spacedBy(14.dp),
        contentPadding=PaddingValues(top=12.dp, bottom=28.dp)) {
        item("header") { Top(a) }
        items(rows, key={ it.first().name }) { row ->
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            when(row.first()) {
                Tile.LINK -> LinkCard(a)
                Tile.MAP -> MapCard(a)
                Tile.MODE -> Modes(a)
                Tile.NET -> NetworkCard(a)
                Tile.INSIGHTS -> Insights(a)
                Tile.MEMORY -> MemoryCard(a)
                else -> Row(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    row.forEach { tile ->
                        val traffic = tile == Tile.TRAFFIC
                        SurfacePanel(Modifier.weight(1f), action={ a.open(if (traffic) Page.TRAFFIC else Page.LOGS) }) {
                            Column(Modifier.padding(horizontal=20.dp,vertical=18.dp).fillMaxWidth().heightIn(min=76.dp),verticalArrangement=Arrangement.SpaceBetween) {
                                Heading(if (traffic) Glyph.TRAFFIC else Glyph.DOC,tile.label)
                                Label(if (traffic) "今天 " + amount(a.state.today) else "查看",13,palette.dim,
                                    modifier=Modifier.align(Alignment.End))
                            }
                        }
                    }
                }
            }
            }
        }
        if (rows.isEmpty()) item { Setting("添加卡片",icon=Glyph.PLUS) { a.open(Page.LAYOUT) } }
    }
}

@Composable private fun LinkCard(a: MainActivity) {
    val d = a.state
    val active = d.running
    val ink = if (active) Color.White else palette.ink
    val status = when (d.phase) {
        Phase.OFF -> "未连接"
        Phase.STARTING -> "连接中"
        Phase.RUNNING -> "已连接"
        Phase.STOPPING -> "断开中"
    }
    val p = palette
    SurfacePanel(Modifier.fillMaxWidth().semantics(mergeDescendants=true) {
        role = Role.Button; contentDescription = if (active) "停止代理服务" else "启动代理服务"
    }, action=a::toggle, strong=true) {
        val overlay = if (active && p.refracts) Brush.linearGradient(listOf(
            lerp(Color(0xff07449e),p.primary,.12f).copy(.66f), Color(0xff005560).copy(.72f)))
            else if (active) Brush.linearGradient(listOf(
            lerp(Color(0xff1964db),p.primary,.24f).copy(.96f),Color(0xff007e80).copy(.92f)))
            else Brush.linearGradient(listOf(p.primary.copy(.055f),p.mint.copy(.065f)))
        Column(Modifier.fillMaxWidth().heightIn(min=132.dp).background(overlay).padding(16.dp),
            verticalArrangement=Arrangement.Center, horizontalAlignment=if (active) Alignment.End else Alignment.Start) {
            Label(status,24,ink,FontWeight.SemiBold)
            if (active) {
                Label(uptime((SystemClock.elapsedRealtime()-d.since)/1000),19,ink,FontWeight.Medium)
                Spacer(Modifier.height(3.dp))
                Label(d.exit.ip.ifEmpty { if (d.exit.pending) "获取出口 IP…" else "出口 IP 暂不可用" },14,
                    ink.copy(.92f),modifier=Modifier.fillMaxWidth(),end=true)
                Spacer(Modifier.height(10.dp))
                Wave(d.meter.history)
            } else Label(if (d.busy) "请稍候" else "轻点连接",14,p.dim)
        }
    }
}

@Composable fun Wave(history: List<FlowPoint>) {
    Canvas(Modifier.fillMaxWidth().height(36.dp).semantics { contentDescription="上行与下行实时采样" }) {
        if (history.size < 2) return@Canvas
        val peak = history.maxOf { max(it.up,it.down) }.coerceAtLeast(1)
        fun trace(color: Color, value: (FlowPoint) -> Long) {
            val line = Path()
            val left = (48-history.size)*size.width/47
            history.forEachIndexed { i, point ->
                val x = left+i*size.width/47
                val y = size.height-2f-(size.height-4f)*value(point).toFloat()/peak
                if (i == 0) line.moveTo(x,y) else line.lineTo(x,y)
            }
            drawPath(line, color, style=Stroke(1.5.dp.toPx(),join=StrokeJoin.Round))
            line.lineTo(size.width,size.height); line.lineTo(left,size.height); line.close()
            drawPath(line,Brush.verticalGradient(listOf(color.copy(.28f),Color.Transparent)))
        }
        trace(Color(0xff84ffe5)) { it.down }
        trace(Color.White) { it.up }
    }
}

@Composable fun MapCard(a: MainActivity) {
    val exit = a.state.exit
    val night = palette.dark
    val resources = LocalContext.current.assets
    var view by remember(exit.lat, exit.lon) { mutableStateOf(MapView()) }
    SurfacePanel {
        var size by remember { mutableStateOf(IntSize.Zero) }
        val key = remember(size,exit.lat,exit.lon,night) { Earth.Key(size.width,size.height,exit.lat,exit.lon,night) }
        val image by produceState<ImageBitmap?>(null,key) {
            value = null
            if (size.width > 0 && size.height > 0)
                value = withContext(Dispatchers.Default) { runCatching { Earth.image(resources,key).asImageBitmap() }.getOrNull() }
        }
        fun zoomBy(factor: Float) {
            view = view.transform(size.width, size.height, 0f, 0f, 0f, 0f, factor)
        }
        Box(Modifier.fillMaxWidth().height(166.dp).onSizeChanged { size=it }
            .clip(RoundedCornerShape(28.dp))
            .semantics {
                role = Role.Button
                onClick("打开代理") { a.openProxy(); true }
                contentDescription = "打开代理页，可双指缩放地图"
                stateDescription = "地图缩放 ${(view.zoom * 100).roundToInt()}%"
                customActions = listOf(
                    CustomAccessibilityAction("放大地图") { zoomBy(1.5f); true },
                    CustomAccessibilityAction("缩小地图") { zoomBy(1f / 1.5f); true },
                    CustomAccessibilityAction("重置地图") { view = MapView(); true }
                )
            }
            .pointerInput(size) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var transforming = false
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val count = event.changes.count { it.pressed }
                        val pan = event.calculatePan()
                        if (count >= 2 || (view.zoom > 1f && pan != Offset.Zero)) transforming = true
                        if (transforming) {
                            val center = event.calculateCentroid(useCurrent = false)
                            if (center.isSpecified) {
                                view = view.transform(size.width, size.height, center.x - size.width / 2f,
                                    center.y - size.height / 2f, pan.x, pan.y, event.calculateZoom())
                            }
                            event.changes.forEach { it.consume() }
                        }
                    } while (count > 0)
                }
            }.clickable(onClickLabel = "打开代理") { a.openProxy() }) {
            Box(Modifier.matchParentSize().graphicsLayer {
                scaleX = view.zoom
                scaleY = view.zoom
                translationX = view.x
                translationY = view.y
            }) {
                image?.let { Image(it,"离线地图",Modifier.matchParentSize(),
                    contentScale=ContentScale.FillBounds,alpha=if (a.running || view.zoom > 1) .90f else .42f) }
                if (image != null && exit.lat != null && exit.lon != null) {
                    val c = palette.primary
                    Canvas(Modifier.align(Alignment.Center).size(30.dp)) {
                        val dot = 5.dp.toPx() / view.zoom
                        drawCircle(c.copy(.22f), 3 * dot)
                        drawCircle(Color.White, 1.5f * dot)
                        drawCircle(c, dot)
                    }
                }
            }
            val card = palette.card
            Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                card.copy(.1f),Color.Transparent,card.copy(.82f)))))
            Badge(Glyph.GLOBE, Modifier.align(Alignment.TopStart).padding(16.dp))
            Column(Modifier.align(Alignment.TopEnd).padding(16.dp).fillMaxWidth(.7f),
                horizontalAlignment=Alignment.End) {
                Label(if (a.running) exit.country.ifEmpty { if (exit.pending) "定位中…" else "位置未知" }
                    else a.profile?.name ?: "未选择配置", 23, weight=FontWeight.SemiBold)
                Label(if (a.running) exit.org.ifEmpty { "未知服务商" }
                    else "${a.profile?.info?.nodes ?: 0} 个节点", 14)
            }
            Label("代理", 17, weight=FontWeight.Medium,
                modifier=Modifier.align(Alignment.BottomStart).padding(start=16.dp, bottom=32.dp))
        }
        // This is a sibling, so neither the map click nor its pan recognizer
        // can intercept reset. Accessibility also sees two independent actions.
        if (view.zoom > 1f) Box(Modifier.align(Alignment.BottomEnd).padding(6.dp)) {
            ButtonIcon(Glyph.REFRESH, "复位地图") { view = MapView() }
        }
    }
}

@Composable internal fun Badge(icon: Glyph, modifier: Modifier = Modifier, tint: Color = palette.primary) {
    Box(modifier.size(34.dp).background(tint.copy(.16f), RoundedCornerShape(11.dp)), Alignment.Center) {
        Mark(icon, 21, tint)
    }
}

@Composable fun Modes(a: MainActivity) {
    SurfacePanel {
        Column(Modifier.heightIn(min = 113.dp).padding(horizontal=20.dp,vertical=18.dp)) {
            Heading(Glyph.ROUTE,"出站")
            Spacer(Modifier.height(4.dp))
            val modes = a.profile?.info?.modes.orEmpty()
            if (modes.isEmpty()) Hint("当前配置未设置出站模式")
            for (group in modes.chunked(3)) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    for (mode in group) {
                        val chosen = a.chosen == mode
                        val ink = if (chosen) Color.White else palette.dim
                        val label = when(mode) { "Rule" -> "规则"; "Global" -> "全局"; "Direct" -> "直连"; else -> mode }
                        val icon = when(mode) { "Rule" -> Glyph.LIST; "Global" -> Glyph.GLOBE; "Direct" -> Glyph.REPLY; else -> Glyph.ROUTE }
                        val color = if (chosen) lerp(palette.primary,Color.Black,if (palette.dark) .31f else 0f) else palette.primary.copy(.08f)
                        Row(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp)).background(color)
                            .clickable { a.chooseMode(mode) }.semantics { selected = chosen; role=Role.RadioButton },
                            horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                            Mark(icon,17,ink); Spacer(Modifier.width(5.dp)); Label(label,15,ink,FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
@Composable fun NetworkCard(a: MainActivity) {
    val state=a.state
    val rate=state.meter.current
    SurfacePanel(action={ a.open(Page.NETWORK) }) {
        Column(Modifier.fillMaxWidth().heightIn(min=115.dp).padding(horizontal=20.dp,vertical=16.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Heading(Glyph.NET,"网络",Modifier.weight(1f))
                Label(if (state.running) state.network.ifBlank { "已连接" } else "未连接",13,palette.dim)
            }
            Spacer(Modifier.height(14.dp))
            Row {
                val total=state.meter.last?.let { it.up+it.down }
                listOf("上行" to rate?.up,"下行" to rate?.down,"总流量" to total).forEachIndexed { i,(title,n) ->
                    Column(Modifier.weight(1f), horizontalAlignment=Alignment.End) {
                        Label(title,13,palette.dim)
                        Spacer(Modifier.height(4.dp))
                        Label(amount(n)+if(i<2 && n!=null) "/s" else "",16,weight=FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
@Composable private fun Insights(a: MainActivity) {
    val state=a.state
    val info=a.profile?.info
    Row(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        for (dns in listOf(false,true)) {
            SurfacePanel(Modifier.weight(1f), action={a.open(if(dns) Page.DNS else Page.RULES)}) {
                Column(Modifier.fillMaxWidth().padding(16.dp).heightIn(min=80.dp),horizontalAlignment=Alignment.End) {
                    Heading(if(dns) Glyph.DNS else Glyph.LIST,if(dns) "DNS" else "规则",Modifier.align(Alignment.Start))
                    Spacer(Modifier.height(10.dp))
                    Label(if (!dns) info?.rules?.toString() ?: "—" else when {
                        state.dnsFailed -> "异常"; state.dnsMs<0 -> "—"; state.dnsMs==0L -> "<1 ms"; else -> state.dnsMs.toString()+" ms"
                    },18,weight=FontWeight.Bold)
                    Label(if (!dns) "集合 " + (info?.sets ?: "—") else if(state.dnsCache<0) "等待查询"
                        else (if(state.dnsFailed) "异常" else if(state.dnsMs<0) "待查询" else "正常")+" · 总计 "+state.dnsCache,
                        12,palette.dim)
                }
            }
        }
    }
}
@Composable private fun MemoryCard(a: MainActivity) {
    val m=a.memory
    SurfacePanel(action={a.open(Page.MEMORY)}) {
        Row(Modifier.heightIn(min = 112.dp).padding(16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Heading(Glyph.CHIP,"内存信息")
                Spacer(Modifier.height(6.dp))
                Label("RSS "+amount(m.rss)+"  原生堆 "+amount(m.heap),11,palette.dim,lines=2)
            }
            Column(horizontalAlignment=Alignment.End) {
                Label(amount(m.headline),15,weight=FontWeight.Bold)
                Label("PSS − 图形",11,palette.dim)
            }
            Mark(Glyph.NEXT,18,palette.dim)
        }
    }
}
