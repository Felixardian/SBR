package com.sbr.nativeapp

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
                            .press({ a.change(a.appearance.copy(topBar = item)) })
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
                            .press({ a.change(a.appearance.copy(bottomBar = item)) })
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
                Label("完成", 16, palette.primary,
                    modifier = Modifier.iosPress({ a.pop() }, scale = 0.92f, dim = 0.7f)
                        .padding(10.dp))
            }
            Box(Modifier.weight(1f)) { LayoutEditor(a) }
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

/**
 * iOS swipe-to-delete: the row follows the finger, rubber-bands past
 * the action width, the delete button stretches with the swipe, and
 * releasing springs to revealed or closed by projected position.
 * A full swipe (or a hard flick from revealed) deletes outright.
 */
@Composable private fun SwipeDelete(enabled: Boolean = true, remove: () -> Unit,
    content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val width = with(density) { 84.dp.toPx() }
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    var raw by remember(enabled) { mutableFloatStateOf(0f) }
    var offset by remember(enabled) { mutableFloatStateOf(0f) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun visual(value: Float): Float = when {
        value > 0f -> rubberBand(value, width * 0.6f)
        value < -width -> -width - rubberBand(-(value + width), width * 1.15f)
        else -> value
    }
    fun settle(target: Float, velocity: Float, thenRemove: Boolean = false) {
        job?.cancel()
        job = scope.launch {
            animate(offset, target, initialVelocity = velocity,
                animationSpec = IosMotion.snap) { value, _ ->
                offset = value
                raw = value
            }
            if (thenRemove) remove()
        }
    }
    val fullSwipe = offset < -width * 1.35f
    val buttonColor by animateColorAsState(
        if (fullSwipe) Color(0xffd70015) else Color(0xffbc344e),
        IosMotion.color, label = "swipe-delete-color")
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))) {
        if (offset < 0f) Box(Modifier.matchParentSize(), Alignment.CenterEnd) {
            Box(Modifier.width(with(density) { (-offset).coerceAtLeast(width).toDp() })
                .fillMaxHeight().background(buttonColor)
                .iosPress(if (enabled) remove else null, scale = 1f, dim = 0.8f),
                Alignment.Center) {
                Label("删除", 15, Color.White, FontWeight.SemiBold)
            }
        }
        Box(Modifier.offset { IntOffset(offset.roundToInt(), 0) }
            .pointerInput(enabled, width) {
                if (!enabled) return@pointerInput
                var velocity = 0f
                var lastTime = 0L
                var lastRaw = 0f
                var revealed = false
                detectHorizontalDragGestures(
                    onDragStart = {
                        job?.cancel()
                        velocity = 0f
                        lastTime = 0L
                        lastRaw = raw
                        revealed = raw < -width * 0.4f
                    },
                    onDragEnd = {
                        when {
                            offset < -width * 1.35f ||
                                (offset < -width && velocity < -1600f) -> {
                                tick()
                                settle(-width * 2.4f, velocity, thenRemove = true)
                            }
                            projected(offset, velocity) < -width * 0.4f ->
                                settle(-width, velocity)
                            else -> settle(0f, velocity)
                        }
                    },
                    onDragCancel = { settle(0f, 0f) },
                ) { event, dx ->
                    event.consume()
                    raw += dx
                    offset = visual(raw)
                    val now = event.uptimeMillis
                    if (lastTime > 0L && now > lastTime) {
                        val instant = (raw - lastRaw) * 1000f / (now - lastTime)
                        velocity = velocity * 0.55f + instant * 0.45f
                    }
                    lastTime = now
                    lastRaw = raw
                    val nowRevealed = offset < -width * 0.4f
                    if (nowRevealed != revealed) {
                        revealed = nowRevealed
                        tick()
                    }
                }
            }) { content() }
    }
}

/**
 * Card layout editor: long-press anywhere on a row (or drag the grip)
 * picks it up — it lifts with scale and shadow, follows the finger,
 * ticks as it swaps places, and the other rows spring out of the way.
 */
@Composable private fun LayoutEditor(a: MainActivity) {
    val step = with(LocalDensity.current) { 66.dp.toPx() }
    val current by rememberUpdatedState(a.cards)
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    val thock = rememberThock()
    var draggingItem by remember { mutableStateOf<Tile?>(null) }
    LazyColumn(Modifier.fillMaxSize().iosOverscroll(),
        flingBehavior = rememberIosFling(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item("hint") {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Label("长按拖动排序，左滑删除", 14, palette.dim)
                Label("恢复默认", 15, palette.primary,
                    modifier = Modifier.iosPress({ a.arrange(Tile.restore(null)) },
                        scale = 0.92f, dim = 0.7f).padding(8.dp))
            }
        }
        items(a.cards, key = { it.name }) { item ->
            val dragging = draggingItem == item
            var drift by remember(item) { mutableFloatStateOf(0f) }
            var order by remember(item) { mutableStateOf(a.cards) }
            val lift by animateFloatAsState(if (dragging) 1.03f else 1f,
                IosMotion.control, label = "reorder-lift")
            fun pickup() {
                order = current
                draggingItem = item
                thock()
            }
            fun dragBy(dy: Float) {
                drift += dy
                while (abs(drift) > step * 0.5f) {
                    val from = order.indexOf(item)
                    val delta = if (drift > 0) 1 else -1
                    val to = from + delta
                    if (to !in order.indices) { drift = 0f; break }
                    order = order.toMutableList().apply { add(to, removeAt(from)) }
                    a.arrange(order)
                    drift -= step * delta
                    tick()
                }
            }
            fun drop() {
                draggingItem = null
                val from = drift
                scope.launch {
                    animate(from, 0f, animationSpec = IosMotion.snap) { value, _ ->
                        drift = value
                    }
                }
            }
            Box(Modifier
                .animateItem(placementSpec = if (dragging) snap()
                    else spring(dampingRatio = 0.88f, stiffness = 250f))
                .zIndex(if (dragging) 1f else 0f)
                .offset { IntOffset(0, drift.roundToInt()) }
                .graphicsLayer {
                    scaleX = lift
                    scaleY = lift
                    alpha = if (dragging) 0.97f else 1f
                    shadowElevation = if (dragging) 18.dp.toPx() else 0f
                    shape = RoundedCornerShape(30.dp)
                    clip = false
                }
                .pointerInput(item, step) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { pickup() },
                        onDragEnd = { drop() },
                        onDragCancel = { drop() },
                    ) { event, amount ->
                        event.consume()
                        dragBy(amount.y)
                    }
                }) {
                SwipeDelete(enabled = !dragging, remove = { a.arrange(a.cards - item) }) {
                    SurfacePanel(strong = dragging) {
                        Row(Modifier.fillMaxWidth().height(58.dp)
                            .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(48.dp)
                                .iosPress({ a.arrange(a.cards - item) },
                                    scale = 0.88f, dim = 0.75f)
                                .clip(CircleShape)
                                .semantics { contentDescription = "移除" + item.label },
                                Alignment.Center) {
                                Box(Modifier.size(20.dp)
                                    .border(2.dp, Color(0xffc73242), CircleShape),
                                    Alignment.Center) {
                                    Spacer(Modifier.size(10.dp, 2.dp)
                                        .background(Color(0xffc73242)))
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Label(item.label, 16, weight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f))
                            Box(Modifier.size(46.dp).semantics {
                                contentDescription = "拖动" + item.label
                                customActions = listOf(-1 to "上移", 1 to "下移")
                                    .map { (delta, label) ->
                                        CustomAccessibilityAction(label) {
                                            val from = a.cards.indexOf(item)
                                            val to = from + delta
                                            if (to !in a.cards.indices) false else {
                                                a.arrange(a.cards.toMutableList().apply {
                                                    add(to, removeAt(from))
                                                })
                                                true
                                            }
                                        }
                                    }
                            }.pointerInput(item, step) {
                                detectVerticalDragGestures(
                                    onDragStart = { pickup() },
                                    onDragEnd = { drop() },
                                    onDragCancel = { drop() },
                                ) { event, dy ->
                                    event.consume()
                                    dragBy(dy)
                                }
                            }, Alignment.Center) { Mark(Glyph.GRIP, 24, palette.dim) }
                        }
                    }
                }
            }
        }
        if (a.cards.size < Tile.entries.size) {
            item("add-title") { Section("添加卡片") }
            items(Tile.entries - a.cards.toSet(), key = { "add-" + it.name }) { item ->
                Box(Modifier.animateItem(
                    placementSpec = spring(dampingRatio = 0.88f, stiffness = 250f))) {
                    Setting(item.label, "添加", Glyph.PLUS) { a.arrange(a.cards + item) }
                }
            }
        }
        item("geo") {
            Group {
                Column(Modifier.padding(18.dp)) {
                    Label("离线定位库", 16, weight = FontWeight.SemiBold)
                    Hint("内置 2026-12 · 本机离线查询出口国家、服务商和位置，位置为国家中心估算值")
                    Hint("地图数据 Natural Earth\nIP 数据 DB-IP.com · CC BY 4.0")
                }
            }
        }
    }
}
