package com.sbr.nativeapp

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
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
    private var springJob: Job? = null
    fun move(value: Float) {
        if (!dragging) {
            springJob?.cancel()
            dragging = true
        }
        position = value
    }
    fun settle(index: Int) {
        dragging = false
        springJob?.cancel()
        if (position == index.toFloat()) return
        springJob = scope.launch {
            animate(position, index.toFloat(), animationSpec = spring(dampingRatio=.78f, stiffness=490f)) { x, _ ->
                position = x.coerceIn(0f, tabs.lastIndex.toFloat())
            }
        }
    }
}

@Composable internal fun Dock(page: Page, open: (Page) -> Unit) {
    val selected = tabs.indexOfFirst { it.first == page }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val motion = remember { DockMotion(selected, scope) }
    val navigate by rememberUpdatedState(open)
    LaunchedEffect(selected) { motion.settle(selected) }
    val gestures = Modifier.pointerInput(selected, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed=false)
            if (size.width <= 0) return@awaitEachGesture
            val track = TabTrack(size.width.toFloat(), tabs.size, rtl)
            val from = motion.position
            // Leave a down/up pair to selectable, including accessibility clicks.
            if (!track.grab(from,down.position.x)) return@awaitEachGesture
            var target = selected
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
                    motion.move(track.drag(from,delta.x))
                    if (!finger.pressed) {
                        target = track.nearest(motion.position)
                        break
                    }
                }
            } finally {
                // Cancellation, a second finger, or losing the gesture restores
                // the committed selection. Only a real release navigates.
                if (motion.dragging && target == selected) motion.settle(selected)
            }
            if (target != selected) navigate(tabs[target].first)
        }
    }
    val p = palette
    BoxWithConstraints(Modifier.fillMaxWidth().height(58.dp)
        .selectableGroup().then(gestures)) {
            val cell = maxWidth / tabs.size
            val held by animateFloatAsState(if (motion.dragging) 1.06f else 1f, spring(.72f, 540f))
            val backdrop = LocalBarBackdrop.current
            val liquid = p.blur && p.bottomBar == BottomBarStyle.LIQUID &&
                Build.VERSION.SDK_INT >= 33 && backdrop != null
            Box(Modifier.offset { IntOffset((motion.position * cell.toPx()).roundToInt(), 0) }
                .width(cell).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                if (liquid) {
                    // Magnifying liquid bubble over the bar, taller than
                    // the plain pill and deforming while dragged.
                    LiquidBubble33(
                        Modifier.padding(top = 3.dp).width(cell - 8.dp).height(52.dp)
                            .graphicsLayer { scaleX = held; scaleY = 2f - held },
                        backdrop!!, RoundedCornerShape(26.dp), 26.dp
                    )
                    Spacer(Modifier.padding(top = 3.dp).width(cell - 8.dp).height(52.dp)
                        .graphicsLayer { scaleX = held; scaleY = 2f - held }
                        .background(p.card.copy(.18f), RoundedCornerShape(26.dp)))
                } else {
                    Spacer(Modifier.padding(top = 3.dp).widthIn(max = 64.dp).fillMaxWidth().height(32.dp)
                        .graphicsLayer { scaleX = held }
                        .background(Brush.horizontalGradient(listOf(p.primary.copy(.20f), p.mint.copy(.22f))), CircleShape))
                }
            }
            Row(Modifier.fillMaxSize()) {
                tabs.forEachIndexed { index, (tab,icon) ->
                    val active = selected == index
                    val focus by remember(index) { derivedStateOf { motion.position.roundToInt() == index } }
                    val ink = if (focus) p.primary else p.dim
                    Column(Modifier.weight(1f).fillMaxHeight()
                        .selectable(selected=active, role=Role.Tab, interactionSource=null, indication=null) {
                            if (!motion.dragging) open(tab)
                        }, horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.Center) {
                        val iconScale by animateFloatAsState(
                            if (focus && liquid) 1.15f else 1f, spring(.72f, 540f))
                        Box(Modifier.height(32.dp).graphicsLayer {
                            scaleX = iconScale; scaleY = iconScale
                        }, Alignment.Center) { Mark(icon,24,ink) }
                        Gap(4)
                        Label(tab.dockLabel,12,if (active) p.ink else p.dim,FontWeight.Medium)
                    }
                }
            }
    }
}
