@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.sbr.nativeapp


import androidx.compose.animation.core.animate
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

// The group owns the surface. Rows own their interaction and semantics.
internal object Tint {
    val blue = Color(0xff0066cc)
    val purple = Color(0xff8e2fb8)
    val green = Color(0xff1e7a34)
    val orange = Color(0xffb25e00)
    val teal = Color(0xff007a75)
    val grey = Color(0xff636366)
}

@Composable internal fun Gap(height: Int) = Spacer(Modifier.height(height.dp))
@Composable internal fun Section(text: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 43.dp).padding(start = 6.dp, top = 2.dp),
        Alignment.CenterStart) { Label(text, 14, palette.primary, FontWeight.Medium) }
}
@Composable internal fun Hint(text: String, inset: Int = 4) {
    Label(text, 13, palette.dim, modifier = Modifier.padding(start = inset.dp, top = 8.dp), lines = 8)
}

@Composable internal fun Group(radius: Int = 26, content: @Composable ColumnScope.() -> Unit) {
    SurfacePanel(radius = radius.dp) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}
@Composable internal fun Rule(inset: Int = 62) {
    Box(Modifier.padding(start = inset.dp).fillMaxWidth().height(1.dp), Alignment.Center) {
        Spacer(Modifier.fillMaxWidth().height(.5.dp).background(palette.dim.copy(.23f)))
    }
}
/**
 * Row press feedback: full-width rows dim like an iOS list highlight;
 * inset blocks pass a [scale] below 1 to shrink as a card would.
 * Place before clip/background so the whole surface moves together.
 */
@Composable internal fun Modifier.press(action: (() -> Unit)?, scale: Float = 1f): Modifier =
    iosPress(action, scale = scale, dim = if (scale < 1f) 0.9f else 0.62f)

@Composable internal fun FormRow(
    title: String, value: String = "", icon: Glyph? = null, tint: Color = Tint.blue,
    blue: Boolean = false, arrow: Boolean = icon != null, click: (() -> Unit)? = null
) {
    val p = palette
    Row(Modifier.fillMaxWidth().press(click).heightIn(min = if (icon == null) 48.dp else 52.dp)
        .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            val bg = if (tint == Tint.green || tint == Tint.teal) p.mint else p.primary
            Box(Modifier.size(32.dp).background(if (p.filled) bg.copy(.16f) else Color.Transparent, RoundedCornerShape(10.dp)), Alignment.Center) {
                Mark(icon, 21, bg)
            }
            Spacer(Modifier.width(14.dp))
        }
        Label(title, 16, if (blue) p.primary else p.ink, modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) Label(value, 16, p.dim, modifier = Modifier.widthIn(max = 152.dp), end = true)
        if (arrow) Mark(Glyph.NEXT, 18, p.dim)
    }
}

/**
 * iOS segmented control: the capsule springs between segments, can be
 * grabbed and dragged with rubber-band resistance past either end,
 * and snaps to the velocity-projected segment on release.
 */
@Composable internal fun Segments(options: List<String>, active: Int, choose: (Int) -> Unit) {
    val p = palette
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    var position by remember { mutableFloatStateOf(active.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var settleVelocity by remember { mutableFloatStateOf(0f) }
    val currentActive by rememberUpdatedState(active)
    val currentChoose by rememberUpdatedState(choose)
    fun settle(target: Int, velocity: Float = 0f) {
        settleJob?.cancel()
        if (position == target.toFloat()) return
        settleJob = scope.launch {
            animate(position, target.toFloat(), initialVelocity = velocity,
                animationSpec = IosMotion.snap) { value, _ -> position = value }
        }
    }
    LaunchedEffect(active) {
        if (!dragging) settle(active, settleVelocity)
        settleVelocity = 0f
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(44.dp).clip(CircleShape)
        .background(p.dim.copy(.12f)).padding(4.dp).selectableGroup()) {
        val cell = maxWidth / options.size
        val held by animateFloatAsState(if (dragging) 1.05f else 1f, IosMotion.control,
            label = "segment-held")
        Box(Modifier.fillMaxSize().pointerInput(options.size, rtl) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (size.width <= 0) return@awaitEachGesture
                val track = TabTrack(size.width.toFloat(), options.size, rtl)
                val from = position
                if (!track.grab(from, down.position.x)) return@awaitEachGesture
                var target = currentActive
                var velocity = 0f
                var lastPosition = from
                var lastTime = down.uptimeMillis
                var nearest = track.nearest(from)
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val finger = event.changes.singleOrNull() ?: break
                        if (finger.id != down.id || finger.isConsumed) break
                        val delta = finger.position - down.position
                        if (!dragging) {
                            val slop = viewConfiguration.touchSlop
                            if (!finger.pressed ||
                                (abs(delta.y) > slop && abs(delta.y) > abs(delta.x))) break
                            if (abs(delta.x) < slop) continue
                            settleJob?.cancel()
                            dragging = true
                        }
                        finger.consume()
                        position = track.drag(from, delta.x)
                        val now = finger.uptimeMillis
                        if (now > lastTime) {
                            val instant = (position - lastPosition) * 1000f / (now - lastTime)
                            velocity = velocity * 0.55f + instant * 0.45f
                            lastPosition = position
                            lastTime = now
                        }
                        val crossed = track.nearest(position)
                        if (crossed != nearest) { nearest = crossed; tick() }
                        if (!finger.pressed) {
                            target = track.nearest(projected(position, velocity))
                            settleVelocity = velocity
                            break
                        }
                    }
                } finally {
                    if (dragging) {
                        dragging = false
                        if (target == currentActive) settle(target, settleVelocity)
                    }
                }
                if (target != currentActive) {
                    tick()
                    currentChoose(target)
                }
            }
        }) {
            Spacer(Modifier.offset { IntOffset((cell.toPx() * position).roundToInt(), 0) }
                .width(cell).fillMaxHeight()
                .graphicsLayer { scaleX = held; scaleY = 2f - held }
                .background(p.primary, CircleShape))
            Row(Modifier.fillMaxSize()) {
                options.forEachIndexed { index, text ->
                    val selected = index == active
                    val focus = position.roundToInt().coerceIn(options.indices) == index
                    val ink by animateColorAsState(
                        if (focus) onAccent(p) else p.dim, IosMotion.color,
                        label = "segment-ink")
                    Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                        .selectable(selected, role = Role.Tab, interactionSource = null,
                            indication = null) { if (!dragging) choose(index) },
                        Alignment.Center) {
                        Label(text, 15, ink,
                            if (selected) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}
/**
 * iOS switch: the thumb springs across with a slight overshoot,
 * stretches toward its destination while pressed, and the track
 * colour cross-fades on the same curve.
 */
@Composable internal fun IosSwitch(checked: Boolean, pressed: Boolean = false) {
    val p = palette
    val thumb by animateFloatAsState(if (checked) 22f else 2f, IosMotion.control,
        label = "switch-thumb")
    val stretch by animateFloatAsState(if (pressed) 7f else 0f, IosMotion.control,
        label = "switch-stretch")
    val track by animateColorAsState(
        if (checked) p.primary else p.dim.copy(.35f), IosMotion.color,
        label = "switch-track")
    Box(Modifier.size(52.dp, 32.dp).clip(CircleShape).background(track)) {
        Spacer(Modifier.offset {
                IntOffset((thumb - if (checked) stretch else 0f).dp.roundToPx(),
                    2.dp.roundToPx())
            }
            .size((28f + stretch).dp, 28.dp)
            .shadow(2.dp, CircleShape, clip = false)
            .background(Color.White, CircleShape))
    }
}

@Composable internal fun SwitchRow(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val tick = rememberTick()
    Row(Modifier.fillMaxWidth().heightIn(min = 57.dp)
        .toggleable(checked, interactionSource = interaction, indication = null,
            role = Role.Switch) { tick(); change(it) }
        .semantics { contentDescription = title }
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(title, 16, modifier = Modifier.weight(1f))
        IosSwitch(checked, pressed)
    }
}
internal fun onAccent(p: Palette) = if (p.primary.luminance() > .18f) Color(0xff092341) else Color.White

@Composable internal fun Pill(
    icon: Glyph, description: String, size: Int = 48, width: Int = size,
    onClick: () -> Unit
) {
    Box(Modifier.size(width.dp, size.dp)
        .iosPress(onClick, scale = 0.88f, dim = 0.75f)
        .clip(CircleShape).semantics { contentDescription = description },
        Alignment.Center) {
        Mark(icon,24,palette.ink)
    }
}
@Composable internal fun TitleBar(title: String, back: (() -> Unit)? = null,
    size: Int = 24, weight: FontWeight = FontWeight.SemiBold,
    actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 16.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (back != null) {
            SurfacePanel(radius = 24.dp, bar = BarKind.TOP, fill = false) {
                Pill(Glyph.BACK, "返回", onClick = back)
            }
            Spacer(Modifier.width(12.dp))
        }
        Label(title, size, weight = weight, modifier = Modifier.weight(1f))
        actions()
    }
}

// Text-only header action (测速 / 刷新 / ⋯): 17sp, no background fill,
// matching the Flutter proxy page. Disabled keeps its slot so the
// header does not jump when state flips.
@Composable internal fun RowAction(text: String, enabled: Boolean = true,
    description: String = text, click: () -> Unit) {
    val ink by animateColorAsState(
        if (enabled) palette.primary else palette.dim, IosMotion.color,
        label = "row-action-ink")
    Box(Modifier.heightIn(min = 44.dp)
        .iosPress(if (enabled) click else null, scale = 0.92f, dim = 0.7f)
        .clip(CircleShape)
        .then(if (enabled) Modifier else Modifier.semantics { disabled() })
        .semantics { contentDescription = description }
        .padding(horizontal = 8.dp), Alignment.Center) {
        Label(text, 17, ink)
    }
}

// Delay tiers shared by the proxy and latency pages:
// <200ms green, <500ms orange, otherwise red.
internal fun delayTier(ms: Int): Int = when {
    ms < 200 -> 0
    ms < 500 -> 1
    else -> 2
}

@Composable internal fun DelayChip(ms: Int) {
    // Semantic tiers from the Flutter page: <200 green #1E7A34,
    // <500 orange #B25E00, otherwise red #D70015, on a 15% tint;
    // resolved through the colour style, animated on change.
    val target = palette.semantic(when (delayTier(ms)) {
        0 -> Color(0xff1e7a34)
        1 -> Color(0xffb25e00)
        else -> Color(0xffd70015)
    })
    val color by animateColorAsState(target, IosMotion.color, label = "delay-color")
    // A fresh result pops once so a finished test is visible at a glance.
    var pop by remember { mutableFloatStateOf(0.8f) }
    LaunchedEffect(ms) {
        pop = 0.8f
        animate(pop, 1f, animationSpec = IosMotion.control) { value, _ -> pop = value }
    }
    Box(Modifier.graphicsLayer { scaleX = pop; scaleY = pop }
        .clip(CircleShape).background(color.copy(.15f))
        .padding(horizontal = 6.dp, vertical = 1.dp), Alignment.Center) {
        Label("${ms}ms", 12, color, FontWeight.Medium)
    }
}

// Inset node block inside a group card, matching the Flutter page:
// margin 12x4, padding 12, radius 12; the selected block takes the
// primary-container tint plus a primary 55% ring, and a 20dp-wide
// check slot keeps titles aligned whether selected or not.
@Composable internal fun NodeRow(
    title: String, subtitle: String, selected: Boolean,
    click: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}
) {
    val p = palette
    // Selection tint and ring fade on the spring curve so switching
    // nodes reads as one surface handing over to the next.
    val fill by animateColorAsState(
        if (selected) p.primary.copy(.16f) else p.dim.copy(.08f),
        IosMotion.color, label = "node-fill")
    val ring by animateColorAsState(
        if (selected) p.primary.copy(.55f) else Color.Transparent,
        IosMotion.color, label = "node-ring")
    val badge by animateFloatAsState(if (selected) 1f else 0f, IosMotion.control,
        label = "node-badge")
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
        .press(click, scale = 0.98f)
        .clip(RoundedCornerShape(12.dp))
        .background(fill)
        .border(1.dp, ring, RoundedCornerShape(12.dp))
        .semantics { stateDescription = if (selected) "已选中" else "未选中" }
        .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(20.dp)) {
            if (badge > 0.01f) Label("✓", 15, p.primary, FontWeight.Bold,
                modifier = Modifier.graphicsLayer {
                    scaleX = badge; scaleY = badge; alpha = badge
                })
        }
        Column(Modifier.weight(1f)) {
            Label(title, 15, weight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            if (subtitle.isNotEmpty()) Label(subtitle, 12, p.dim)
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}
@Composable internal fun Header(a: MainActivity, title: String, actions: @Composable RowScope.() -> Unit = {}) {
    TitleBar(title, a::pop, actions = actions)
}

/**
 * Full-screen choice page (never a half-screen sheet): slides up on
 * the page spring, and the header can be dragged down following the
 * finger — release past the threshold or with a flick to dismiss,
 * otherwise it springs back.
 */
@Composable internal fun ChoiceSheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    var height by remember { mutableFloatStateOf(0f) }
    var travel by remember { mutableFloatStateOf(1f) }
    var drag by remember { mutableFloatStateOf(0f) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        animate(travel, 0f, animationSpec = IosMotion.page) { value, _ -> travel = value }
    }
    fun dismiss(velocity: Float = 0f) {
        if (leaving) return
        leaving = true
        scope.launch {
            animate(travel, 1f,
                initialVelocity = if (height > 0f) velocity / height else 0f,
                animationSpec = IosMotion.page) { value, _ -> travel = value }
            close()
        }
    }
    androidx.compose.ui.window.Dialog(::dismiss, properties = androidx.compose.ui.window.DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f * (1f - travel)))
            .clickable(interactionSource = null, indication = null, onClick = ::dismiss),
            contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 620.dp).fillMaxSize().imePadding()
                .onSizeChanged { height = it.height.toFloat() }
                .graphicsLayer {
                    translationY = travel * (if (height > 0f) height else 1200f) +
                        if (drag > 0f) drag else rubberBand(drag, 240f)
                }
                .background(palette.card)
                .clickable(interactionSource = null, indication = null) {}
                .statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth()
                    .pointerInput(Unit) {
                        var velocity = 0f
                        var lastTime = 0L
                        var lastDrag = 0f
                        detectVerticalDragGestures(
                            onDragStart = { velocity = 0f; lastTime = 0L; lastDrag = drag },
                            onDragEnd = {
                                if (drag > 150.dp.toPx() || velocity > 900f) dismiss(velocity)
                                else scope.launch {
                                    animate(drag, 0f, initialVelocity = velocity,
                                        animationSpec = IosMotion.page) { value, _ ->
                                        drag = value
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    animate(drag, 0f, animationSpec = IosMotion.page) { value, _ ->
                                        drag = value
                                    }
                                }
                            },
                        ) { event, dy ->
                            event.consume()
                            drag += dy
                            val now = event.uptimeMillis
                            if (lastTime > 0L && now > lastTime) {
                                val instant = (drag - lastDrag) * 1000f / (now - lastTime)
                                velocity = velocity * 0.55f + instant * 0.45f
                            }
                            lastTime = now
                            lastDrag = drag
                        }
                    }
                    .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Label(title, 21, weight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    Pill(Glyph.CLOSE, "关闭") { dismiss() }
                }
                Column(Modifier.weight(1f).iosOverscroll()
                    .verticalScroll(rememberScrollState(), flingBehavior = rememberIosFling())
                    .padding(horizontal = 16.dp, vertical = 8.dp), content = content)
            }
        }
    }
}

@Composable internal fun Caption(title: String, inset: Int = 0) {
    Box(Modifier.fillMaxWidth().heightIn(min = 28.dp).padding(start = inset.dp), Alignment.TopStart) {
        Label(title,14,palette.primary,FontWeight.Medium)
    }
}

@Composable internal fun BackRow(a: MainActivity, title: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.iosPress({ a.pop() }, scale = 0.94f, dim = 0.8f)
            .clip(CircleShape).background(palette.card)
            .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Mark(Glyph.BACK, 20, palette.ink)
            Label(a.parentPage.title)
        }
        if (title.isNotEmpty()) Label(title, 17, weight = FontWeight.Bold)
    }
}

@Composable internal fun Search(value: String, hint: String, change: (String) -> Unit) {
    val p = palette
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(p.card, CircleShape)
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Mark(Glyph.SEARCH, 24, p.dim)
        BasicTextField(value, change, Modifier.weight(1f).semantics { contentDescription = hint },
            textStyle = TextStyle(color = p.ink, fontSize = 16.sp, fontFamily = LocalFontFamily.current),
            cursorBrush = SolidColor(p.primary),
            singleLine = true, decorationBox = { field ->
                Box {
                    if (value.isEmpty()) Label(hint, 16, p.dim)
                    field()
                }
            })
        if (value.isNotEmpty()) Box(Modifier.iosPress({ change("") }, scale = 0.85f, dim = 0.7f)
            .semantics { contentDescription = "清除搜索" }) {
            Mark(Glyph.CLOSE, 19, p.dim)
        }
    }
}

@Composable internal fun Chip(text: String, accent: Boolean = false, action: (() -> Unit)? = null) {
    val fill by animateColorAsState(
        if (accent) palette.primary.copy(.18f) else palette.card,
        IosMotion.color, label = "chip-fill")
    val ink by animateColorAsState(
        if (accent) palette.primary else palette.ink,
        IosMotion.color, label = "chip-ink")
    Box(Modifier.press(action, scale = 0.93f).clip(CircleShape).background(fill)
        .padding(horizontal = 16.dp, vertical = 8.dp), Alignment.Center) {
        Label(text, 15, ink, FontWeight.SemiBold)
    }
}

@Composable internal fun Empty(label: String, explanation: String) {
    Column(Modifier.fillMaxWidth().heightIn(min = 320.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        val ink = palette.primary
        Canvas(Modifier.size(126.dp)) {
            val center = androidx.compose.ui.geometry.Offset(size.width * .45f, size.height * .44f)
            val radial = Brush.radialGradient(listOf(ink.copy(.12f), ink.copy(0f)))
            drawCircle(radial)
            drawCircle(ink.copy(.12f), size.width * .31f, center)
            drawCircle(ink.copy(.66f), size.width * .26f, center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx()))
            drawLine(ink.copy(.66f), center + androidx.compose.ui.geometry.Offset(size.width * .19f, size.width * .19f),
                center + androidx.compose.ui.geometry.Offset(size.width * .36f, size.width * .36f), 6.dp.toPx(), StrokeCap.Round)
            for (x in listOf(-.10f, 0f, .10f)) drawCircle(ink.copy(.54f), 3.dp.toPx(),
                center + androidx.compose.ui.geometry.Offset(size.width * x, 0f))
        }
        Gap(28)
        Label(label, 17, weight = FontWeight.SemiBold)
        Gap(8)
        Label(explanation, 14, palette.dim, lines = 3)
    }
}

/**
 * Standard page scroll: rubber-band overscroll, exponential-decay
 * inertia, and IME-aware nested scrolling so the keyboard pushes
 * the focused field into view instead of covering it.
 */
@Composable internal fun ScrollBody(top: Int = 12, sides: Int = 16, bottom: Int = 28,
    content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().imeNestedScroll().iosOverscroll()
        .verticalScroll(rememberScrollState(), flingBehavior = rememberIosFling())
        .padding(sides.dp, top.dp, sides.dp, bottom.dp), content = content)
}
