package com.sbr.nativeapp

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val tabs = listOf(
    Page.HOME to Glyph.HOME,
    Page.PROXY to Glyph.ARROWS,
    Page.TOOLS to Glyph.APPS,
    Page.SETTINGS to Glyph.GEAR,
)

@Stable
private class DockMotion(start: Int, private val scope: CoroutineScope) {
    var position by mutableFloatStateOf(start.toFloat())
        private set
    var dragging by mutableStateOf(false)
        private set
    /** Capsule velocity in tabs/second, drives the liquid stretch. */
    var velocity by mutableFloatStateOf(0f)
        private set
    private var springJob: Job? = null
    fun move(value: Float, velocity: Float) {
        if (!dragging) {
            springJob?.cancel()
            dragging = true
        }
        position = value
        this.velocity = velocity
    }
    fun settle(index: Int, velocity: Float = 0f) {
        dragging = false
        springJob?.cancel()
        if (position == index.toFloat() && velocity == 0f) {
            this.velocity = 0f
            return
        }
        // Spring snap carrying the release velocity, with a slight
        // overshoot past the target tab before it settles.
        springJob = scope.launch {
            animate(position, index.toFloat(), initialVelocity = velocity,
                animationSpec = IosMotion.snap) { x, v ->
                position = x
                this@DockMotion.velocity = v
            }
            this@DockMotion.velocity = 0f
        }
    }
}

@Composable internal fun Dock(page: Page, open: (Page) -> Unit) {
    val selected = tabs.indexOfFirst { it.first == page }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val motion = remember { DockMotion(selected, scope) }
    val navigate by rememberUpdatedState(open)
    val tick = rememberTick()
    var releaseVelocity by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(selected) {
        motion.settle(selected, releaseVelocity)
        releaseVelocity = 0f
    }
    val gestures = Modifier.pointerInput(selected, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed=false)
            if (size.width <= 0) return@awaitEachGesture
            val track = TabTrack(size.width.toFloat(), tabs.size, rtl)
            val from = motion.position
            // Leave a down/up pair to selectable, including accessibility clicks.
            if (!track.grab(from,down.position.x)) return@awaitEachGesture
            var target = selected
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
                    if (!motion.dragging) {
                        val slop = viewConfiguration.touchSlop
                        if (!finger.pressed || (abs(delta.y) > slop && abs(delta.y) > abs(delta.x))) break
                        if (abs(delta.x) < slop) continue
                    }
                    finger.consume()
                    val next = track.drag(from, delta.x)
                    val now = finger.uptimeMillis
                    if (now > lastTime) {
                        val instant = (next - lastPosition) * 1000f / (now - lastTime)
                        velocity = velocity * 0.55f + instant * 0.45f
                        lastPosition = next
                        lastTime = now
                    }
                    motion.move(next, velocity)
                    val crossed = track.nearest(next)
                    if (crossed != nearest) { nearest = crossed; tick() }
                    if (!finger.pressed) {
                        // Flicks carry through: snap where the capsule
                        // is heading, not just where it was let go.
                        target = track.nearest(projected(motion.position, velocity))
                        releaseVelocity = velocity
                        break
                    }
                }
            } finally {
                // Cancellation, a second finger, or losing the gesture restores
                // the committed selection. Only a real release navigates.
                if (motion.dragging && target == selected) {
                    motion.settle(selected, releaseVelocity)
                    releaseVelocity = 0f
                }
            }
            if (target != selected) {
                tick()
                navigate(tabs[target].first)
            }
        }
    }
    val p = palette
    BoxWithConstraints(Modifier.fillMaxWidth().height(64.dp)
        .selectableGroup().then(gestures)) {
            val cell = maxWidth / tabs.size
            val held by animateFloatAsState(if (motion.dragging) 1.06f else 1f,
                IosMotion.control, label = "dock-held")
            // Liquid stretch: the faster the capsule travels, the more
            // it elongates along its direction of motion.
            val stretch by animateFloatAsState(
                1f + (abs(motion.velocity) * 0.045f).coerceAtMost(0.16f),
                IosMotion.control, label = "dock-stretch")
            val backdrop = LocalBarBackdrop.current
            val liquid = p.blur && p.bottomBar == BottomBarStyle.LIQUID &&
                Build.VERSION.SDK_INT >= 33 && backdrop != null
            Box(Modifier.offset { IntOffset((motion.position * cell.toPx()).roundToInt(), 0) }
                .width(cell).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                // Capsule geometry matches BoxProxy: 64dp bar, 56dp
                // indicator inset 4dp, spanning icon and label. The
                // solid fallback keeps the same shape so the capsule
                // does not shrink to an icon-only pill.
                val capsule = Modifier.padding(top = 4.dp).width(cell - 8.dp).height(56.dp)
                    .graphicsLayer {
                        scaleX = held * stretch
                        scaleY = (2f - held) / stretch
                    }
                if (liquid) {
                    LiquidBubble33(capsule, backdrop!!, RoundedCornerShape(28.dp), 28.dp)
                    Spacer(capsule.background(p.card.copy(.08f), RoundedCornerShape(28.dp)))
                } else {
                    Spacer(capsule.background(
                        Brush.horizontalGradient(listOf(p.primary.copy(.16f), p.mint.copy(.18f))),
                        RoundedCornerShape(28.dp)))
                }
            }
            Row(Modifier.fillMaxSize()) {
                tabs.forEachIndexed { index, (tab,icon) ->
                    val active = selected == index
                    val focus by remember(index) { derivedStateOf {
                        motion.position.roundToInt().coerceIn(tabs.indices) == index } }
                    val ink by animateColorAsState(
                        if (focus) p.primary else p.dim, IosMotion.color,
                        label = "dock-ink")
                    val labelInk by animateColorAsState(
                        if (active) p.ink else p.dim, IosMotion.color,
                        label = "dock-label")
                    Column(Modifier.weight(1f).fillMaxHeight()
                        .selectable(selected=active, role=Role.Tab, interactionSource=null, indication=null) {
                            if (!motion.dragging) { tick(); open(tab) }
                        }, horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.Center) {
                        val iconScale by animateFloatAsState(
                            if (focus && liquid) 1.15f else 1f, IosMotion.control,
                            label = "dock-icon")
                        Box(Modifier.height(32.dp).graphicsLayer {
                            scaleX = iconScale; scaleY = iconScale
                        }, Alignment.Center) { Mark(icon,24,ink) }
                        Gap(4)
                        Label(tab.dockLabel,12,labelInk,FontWeight.Medium)
                    }
                }
            }
    }
}
