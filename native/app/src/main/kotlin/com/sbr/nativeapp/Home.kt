package com.sbr.nativeapp

import android.os.Build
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
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.*
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import top.yukonga.miuix.kmp.basic.Text
import kotlin.math.*

@Composable fun Label(s: String, size: Int = 15, color: Color = palette.ink,
                      weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier,
                      end: Boolean = false, lines: Int = 1) {
    // Tabular figures everywhere a Label is used, so ticking timers,
    // rates and counts keep a fixed digit width instead of jittering.
    Text(s, modifier, color = color, fontSize = size.sp, fontWeight = weight,
        lineHeight = (size * 1.28f).sp, maxLines = lines, overflow = TextOverflow.Ellipsis,
        textAlign = if (end) TextAlign.End else TextAlign.Start,
        style = TextStyle(fontFeatureSettings = "tnum", fontFamily = LocalFontFamily.current))
}
@Composable fun Heading(icon: Glyph, text: String, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Mark(icon); Label(text,16,weight=FontWeight.SemiBold)
    }
}
@Composable fun ButtonIcon(icon: Glyph, description: String, click: () -> Unit) {
    Box(Modifier.size(46.dp).iosPress(click, scale = 0.88f, dim = 0.75f)
        .clip(CircleShape)
        .semantics { contentDescription = description; role = Role.Button }, Alignment.Center) {
        Mark(icon,22,palette.ink)
    }
}

// Busy spinner for the connection card: a 20dp arc, matching the
// size of the reference activity indicator, in the card's ink.
@Composable private fun Spinner(color: Color) {
    val turn = rememberInfiniteTransition(label = "busy")
    val angle by turn.animateFloat(0f, 360f,
        infiniteRepeatable(tween(900, easing = LinearEasing)), label = "busy-angle")
    Canvas(Modifier.size(20.dp).semantics { contentDescription = "处理中" }) {
        drawArc(color, angle, 270f, false,
            topLeft = Offset(1.5.dp.toPx(), 1.5.dp.toPx()),
            size = androidx.compose.ui.geometry.Size(size.width - 3.dp.toPx(), size.height - 3.dp.toPx()),
            style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}

// Elapsed label without a leading hour field until an hour passes:
// "07:42" first, then "1:07:42".
internal fun homeUptime(seconds: Long): String {
    val total = seconds.coerceAtLeast(0)
    fun two(v: Long) = v.toString().padStart(2, '0')
    val rest = "${two(total / 60 % 60)}:${two(total % 60)}"
    return if (total >= 3600) "${total / 3600}:$rest" else rest
}

// "City · Country" when a city is known and differs from the country,
// otherwise the country alone. City comes from the bundled SBRGEO2
// database (DB-IP Lite city, CC BY 4.0); the map marker uses the city
// coordinates, falling back to the country centroid.
internal fun placeLabel(country: String, city: String = ""): String =
    if (city.isNotBlank() && city != country) "$city · $country" else country

// The dashboard state carries the physical interface name; the card
// shows its type instead of the raw name.
internal fun networkTypeLabel(iface: String, running: Boolean): String = when {
    iface.startsWith("wlan") || iface.startsWith("wifi") -> "Wi-Fi"
    iface.startsWith("rmnet") || iface.startsWith("ccmni") ||
        iface.startsWith("pdp") || iface.startsWith("wwan") -> "蜂窝数据"
    iface.startsWith("eth") -> "以太网"
    iface.isNotBlank() -> "已连接"
    running -> "检测中"
    else -> "未连接"
}

@Composable fun Screen(a: MainActivity, page: Page, scroll: LazyListState,
    showDock: Boolean = true) {
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),Alignment.TopCenter) {
        Box(Modifier.widthIn(max=620.dp).fillMaxSize()) {
            val saved = rememberSaveableStateHolder()
            // The floating bottom bar samples the page under it, so the
            // page body is captured and the bar overlays it; tab pages
            // carry extra bottom content padding to scroll clear.
            val backdrop = if (Build.VERSION.SDK_INT >= 33) rememberPageBackdrop(palette) else null
            CompositionLocalProvider(LocalBarBackdrop provides backdrop) {
                Box(Modifier.fillMaxSize()) {
                    val capture = if (backdrop != null && palette.blur &&
                        palette.bottomBar != BottomBarStyle.SOLID)
                        Modifier.capturePage(backdrop) else Modifier
                    // Tab transition per theme setting: slide in from
                    // the direction of travel, or fade. Detail pages
                    // (no dock tab) keep the last tab so returning to
                    // it does not replay the transition.
                    val tabOrder = listOf(Page.HOME, Page.PROXY, Page.TOOLS, Page.SETTINGS)
                    var shownTab by remember { mutableStateOf(page.dock) }
                    var direction by remember { mutableIntStateOf(1) }
                    val progress = remember { Animatable(1f) }
                    LaunchedEffect(page.dock) {
                        val next = page.dock ?: return@LaunchedEffect
                        val previous = shownTab
                        shownTab = next
                        if (previous != null && previous != next) {
                            direction = if (tabOrder.indexOf(next) >
                                tabOrder.indexOf(previous)) 1 else -1
                            progress.snapTo(0f)
                            progress.animateTo(1f, tween(240, easing = FastOutSlowInEasing))
                        }
                    }
                    val slide = a.appearance.tabAnimation == TabAnimation.SLIDE
                    Box(Modifier.fillMaxSize().then(capture)) {
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            val p = progress.value
                            if (slide) translationX = direction * (1f - p) * size.width * .12f
                            else alpha = p
                        }) {
                            saved.SaveableStateProvider(page.name) {
                                if (page == Page.HOME) Home(a, scroll) else Details(a, page)
                            }
                        }
                    }
                    val tab = page.dock
                    if (tab != null && showDock) {
                        if (a.appearance.barFloating) {
                            Box(Modifier.align(Alignment.BottomCenter).padding(vertical = 8.dp)
                                .widthIn(max = 344.dp).fillMaxWidth(.88f)) {
                                SurfacePanel(radius = 32.dp, bar = BarKind.BOTTOM) { Dock(tab, a::open) }
                            }
                        } else {
                            // Fixed bar: full width, square corners,
                            // flush with the bottom edge.
                            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                                SurfacePanel(radius = 0.dp, bar = BarKind.BOTTOM) { Dock(tab, a::open) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun Top(a: MainActivity) {
    // No mode capsule here: the outbound card below owns mode switching
    // (the top copy duplicated it, e.g. AllowAds twice). The top bar is
    // just the profile switcher and card editor, in top-bar glass.
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            SurfacePanel(
                Modifier.semantics { contentDescription = "切换配置" },
                radius = 21.dp, bar = BarKind.TOP, fill = false,
                action = { a.open(Page.PROFILES) }
            ) {
                Row(Modifier.width(IntrinsicSize.Max).height(42.dp).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Mark(Glyph.LAYERS, 19, palette.primary)
                    Spacer(Modifier.width(8.dp))
                    Label(a.profile?.name ?: "尚未选择配置", 16, weight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(6.dp))
                    Mark(Glyph.DOWN, 18, palette.dim)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        SurfacePanel(radius = 24.dp, bar = BarKind.TOP, fill = false) {
            Box(Modifier.size(48.dp)
                .iosPress({ a.open(Page.LAYOUT) }, scale = 0.88f, dim = 0.75f)
                .clip(CircleShape)
                .semantics { contentDescription = "编辑卡片"; role = Role.Button },
                Alignment.Center) {
                Mark(Glyph.PEN, 21, palette.ink)
            }
        }
    }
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
    LazyColumn(Modifier.fillMaxSize().iosOverscroll(), state = scroll,
        flingBehavior = rememberIosFling(),
        verticalArrangement=Arrangement.spacedBy(14.dp),
        contentPadding=PaddingValues(top=12.dp, bottom=104.dp)) {
        item("header") { Top(a) }
        items(rows, key={ it.first().name }) { row ->
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .animateItem(placementSpec = spring(dampingRatio = 0.88f, stiffness = 250f))) {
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
                            Column(Modifier.padding(horizontal=20.dp,vertical=18.dp).fillMaxWidth().height(76.dp),verticalArrangement=Arrangement.SpaceBetween) {
                                Heading(if (traffic) Glyph.TRAFFIC else Glyph.DOC,tile.label)
                                Label(if (traffic && a.state.today > 0) "今天 " + amount(a.state.today) else "查看",
                                    13,palette.dim,FontWeight.Medium,modifier=Modifier.align(Alignment.End))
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
    // Busy covers the tap-pending window before the phase flips, not
    // just STARTING/STOPPING: the card is disabled and spins meanwhile.
    val busy = a.locked
    val ink = if (active) Color.White else palette.ink
    val status = when (d.phase) {
        Phase.OFF -> "未连接"
        Phase.STARTING -> "连接中"
        Phase.RUNNING -> "已连接"
        Phase.STOPPING -> "断开中"
    }
    val p = palette
    // The state meter keeps 48 samples; the card accumulates its own
    // 60-sample window (seeded from the meter, reset per session) so
    // the waveform spans a full minute at the 1 s cadence.
    val samples = remember(d.since) {
        mutableStateListOf<FlowPoint>().apply { addAll(d.meter.history.takeLast(60)) }
    }
    var seen by remember(d.since) { mutableLongStateOf(d.meter.last?.time ?: 0L) }
    LaunchedEffect(d.meter.last?.time) {
        val at = d.meter.last?.time ?: return@LaunchedEffect
        val point = d.meter.current ?: return@LaunchedEffect
        if (at > seen) {
            seen = at
            samples.add(point)
            while (samples.size > 60) samples.removeAt(0)
        }
    }
    val thock = rememberThock()
    SurfacePanel(Modifier.fillMaxWidth().semantics(mergeDescendants=true) {
        role = Role.Button; contentDescription = if (active) "停止代理服务" else "启动代理服务"
        if (busy) disabled()
    }, action=if (busy) null else ({ thock(); a.toggle() }), strong=true) {
        val overlay = if (active) Brush.linearGradient(listOf(
            lerp(Color(0xff1964db),p.primary,.24f).copy(.96f),Color(0xff007e80).copy(.92f)))
            else Brush.linearGradient(listOf(p.primary.copy(.055f),p.mint.copy(.065f)))
        Column(Modifier.fillMaxWidth().heightIn(min=132.dp)
            .animateContentSize(spring(dampingRatio = 0.88f, stiffness = 250f))
            .background(overlay)
            .padding(horizontal=22.dp,vertical=16.dp), verticalArrangement=Arrangement.Center) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f),
                    horizontalAlignment=if (active) Alignment.End else Alignment.Start) {
                    Crossfade(status, animationSpec = IosMotion.page,
                        label = "link-status") { text ->
                        Label(text,30,ink,FontWeight.Bold)
                    }
                    Spacer(Modifier.height(4.dp))
                    if (active) {
                        Label(if (d.since > 0) homeUptime((SystemClock.elapsedRealtime()-d.since)/1000) else "—",
                            19,ink,FontWeight.SemiBold)
                        Spacer(Modifier.height(3.dp))
                        Crossfade(d.exit.ip.ifEmpty {
                                if (d.exit.pending) "获取出口 IP…" else "出口 IP 暂不可用" },
                            animationSpec = IosMotion.page, label = "link-exit") { text ->
                            Label(text,14,ink,FontWeight.Medium,
                                modifier=Modifier.fillMaxWidth(),end=true)
                        }
                    } else Label(if (busy) "请稍候" else "轻点连接",14,p.dim)
                }
                if (busy) {
                    Spacer(Modifier.width(12.dp))
                    Spinner(ink)
                }
            }
            if (active) {
                Spacer(Modifier.height(10.dp))
                Wave(samples, onDark=true)
            }
        }
    }
}

// Two sampled-rate lines over a 60-sample window, normalised to the
// window peak (floored at 1 KB/s so idle noise stays flat). No area
// fill. On the connection gradient both lines are white (download
// stronger); on a solid card they take the theme colours instead.
@Composable fun Wave(history: List<FlowPoint>, onDark: Boolean = false) {
    val downColor = if (onDark) Color.White.copy(.92f) else palette.primary
    val upColor = if (onDark) Color.White.copy(.5f) else palette.mint
    Canvas(Modifier.fillMaxWidth().height(36.dp).semantics { contentDescription="上行与下行实时采样" }) {
        val points = history.takeLast(60)
        if (points.size < 2) return@Canvas
        val peak = points.maxOf { max(it.up,it.down) }.coerceAtLeast(1024)
        fun trace(color: Color, value: (FlowPoint) -> Long) {
            val line = Path()
            points.forEachIndexed { i, point ->
                val x = size.width*(i+60-points.size)/59
                val y = size.height-2f-(size.height-6f)*value(point).toFloat()/peak
                if (i == 0) line.moveTo(x,y) else line.lineTo(x,y)
            }
            drawPath(line, color, style=Stroke(1.8.dp.toPx(),cap=StrokeCap.Round,join=StrokeJoin.Round))
        }
        trace(downColor) { it.down }
        trace(upColor) { it.up }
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
            .clip(RoundedCornerShape(30.dp))
            .semantics {
                role = Role.Button
                onClick("打开本地节点") { a.open(Page.NODES); true }
                contentDescription = "打开本地节点页，可双指缩放地图"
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
            }.clickable(interactionSource = null, indication = null,
                onClickLabel = "打开本地节点") { a.open(Page.NODES) }) {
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
            // Diagonal haze: strongest behind the bottom-left title and
            // the top-right place label, clear through the middle.
            Spacer(Modifier.matchParentSize().background(Brush.linearGradient(
                listOf(card.copy(.96f),card.copy(.04f),card.copy(.92f)),
                start=Offset(0f,1000f), end=Offset(1000f,0f))))
            if (a.running) Column(Modifier.align(Alignment.TopEnd)
                .padding(top=14.dp,end=20.dp).fillMaxWidth(.86f),
                horizontalAlignment=Alignment.End) {
                val place = placeLabel(exit.country, exit.city)
                Crossfade(place.ifEmpty { if (exit.pending) "定位中…" else "位置未知" },
                    animationSpec = IosMotion.page, label = "map-place") { text ->
                    // City names run long ("San Francisco · 美国");
                    // step down so the label fits instead of ellipsising.
                    Label(text,
                        if (place.isEmpty()) 16 else if (exit.city.isNotBlank()) 22 else 26,
                        weight=FontWeight.Bold,
                        modifier=Modifier.fillMaxWidth(), end=true)
                }
                Spacer(Modifier.height(3.dp))
                val org = exit.org.ifEmpty {
                    if (exit.lat != null && exit.lon != null) "未知服务商" else ""
                }
                if (org.isNotEmpty()) Label(org,13,weight=FontWeight.Medium,
                    modifier=Modifier.fillMaxWidth(), end=true)
            }
            Column(Modifier.align(Alignment.BottomStart).padding(start=20.dp,bottom=16.dp)) {
                Label("代理",19,weight=FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Label("总计 " + (a.profile?.info?.nodes?.toString() ?: "—"),14)
            }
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
    val tick = rememberTick()
    SurfacePanel {
        Column(Modifier.heightIn(min = 113.dp)
            .animateContentSize(spring(dampingRatio = 0.88f, stiffness = 250f))
            .padding(horizontal=20.dp,vertical=18.dp)) {
            Heading(Glyph.ROUTE,"出站")
            Spacer(Modifier.height(4.dp))
            val modes = a.profile?.info?.modes.orEmpty()
            if (modes.isEmpty()) Hint("当前配置未设置出站模式")
            for (group in modes.chunked(3)) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    for (mode in group) key(mode) {
                        val chosen = a.chosen == mode
                        // The capsule fill and ink cross-fade on the
                        // spring curve as selection hands over, and
                        // the button scales under the finger.
                        val ink by animateColorAsState(
                            if (chosen) Color.White else palette.dim,
                            IosMotion.color, label = "mode-ink")
                        val label = when(mode) { "Rule" -> "规则"; "Global" -> "全局"; "Direct" -> "直连"; else -> mode }
                        val icon = when(mode) { "Rule" -> Glyph.LIST; "Global" -> Glyph.GLOBE; "Direct" -> Glyph.REPLY; else -> Glyph.ROUTE }
                        val color by animateColorAsState(
                            if (chosen) lerp(palette.primary,Color.Black,if (palette.dark) .31f else 0f)
                            else palette.primary.copy(.08f),
                            IosMotion.color, label = "mode-fill")
                        Row(Modifier.weight(1f).height(44.dp)
                            .iosPress({ if (!chosen) tick(); a.chooseMode(mode) },
                                scale = 0.94f, dim = 0.88f, role = Role.RadioButton)
                            .clip(RoundedCornerShape(14.dp)).background(color)
                            .semantics { selected = chosen; role=Role.RadioButton },
                            horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                            Mark(icon,18,ink); Spacer(Modifier.width(5.dp)); Label(label,15,ink,FontWeight.SemiBold)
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
        Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=18.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Heading(Glyph.NET,"网络",Modifier.weight(1f))
                Label(networkTypeLabel(state.network,state.running),13,palette.dim)
            }
            Spacer(Modifier.height(14.dp))
            Row {
                val total=state.meter.last?.let { it.up+it.down }
                listOf("上行" to rate?.up,"下行" to rate?.down,"总流量" to total).forEachIndexed { i,(title,n) ->
                    if (i > 0) Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f), horizontalAlignment=Alignment.End) {
                        Label(title,13,palette.dim)
                        Spacer(Modifier.height(4.dp))
                        Label(amount(n)+if(i<2 && n!=null) "/s" else "",17,weight=FontWeight.SemiBold)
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
                // Value block on top, heading row pinned to the bottom.
                // Disconnected, the value block disappears entirely and
                // only the heading remains at the bottom of the card.
                Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=18.dp).height(76.dp),
                    verticalArrangement=Arrangement.SpaceBetween) {
                    if (state.running) Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.End) {
                        Label(if (!dns) info?.rules?.toString() ?: "—" else when {
                            state.dnsMs<0 -> "—"; state.dnsMs==0L -> "<1 ms"; else -> state.dnsMs.toString()+" ms"
                        },25,weight=FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        Label(if (!dns) "总计" else if(state.dnsCache<0) "接口不可用"
                            else (if(state.dnsFailed) "异常" else if(state.dnsMs<0) "待查询" else "正常")+" · 总计 "+state.dnsCache,
                            12,if (dns && state.dnsFailed) Color(0xffd70015) else palette.dim,
                            FontWeight.Medium)
                    } else Spacer(Modifier.height(1.dp))
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Heading(if(dns) Glyph.DNS else Glyph.LIST,if(dns) "DNS" else "规则",Modifier.weight(1f))
                        if (!dns && state.running)
                            Label("集合 " + (info?.sets?.toString() ?: "—"),12,palette.dim,FontWeight.Medium)
                    }
                }
            }
        }
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun MemoryCard(a: MainActivity) {
    val m=a.memory
    SurfacePanel(action={a.open(Page.MEMORY)}) {
        Row(Modifier.padding(horizontal=20.dp,vertical=18.dp),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(palette.ink.copy(if (palette.dark) .10f else .06f),
                RoundedCornerShape(12.dp)),Alignment.Center) {
                Mark(Glyph.CHIP,22,palette.primary)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Label("内存信息",16,weight=FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp),
                    verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    MetaChip("RSS "+amount(m.rss),accent=true)
                    MetaChip("原生堆 "+amount(m.heap))
                }
            }
            Column(horizontalAlignment=Alignment.End) {
                Label(amount(m.headline),15,weight=FontWeight.Bold)
                Label("PSS − 图形",11,palette.dim)
            }
            Spacer(Modifier.width(4.dp))
            Mark(Glyph.NEXT,20,palette.dim)
        }
    }
}

@Composable private fun MetaChip(text: String, accent: Boolean = false) {
    Box(Modifier.clip(RoundedCornerShape(999.dp))
        .background(if (accent) palette.primary.copy(.14f) else palette.ink.copy(.06f))
        .padding(horizontal=8.dp,vertical=4.dp)) {
        Label(text,11,if (accent) palette.primary else palette.dim,FontWeight.Medium)
    }
}
