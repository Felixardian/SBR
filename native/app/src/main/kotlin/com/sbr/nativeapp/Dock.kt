package com.sbr.nativeapp

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val tabs = listOf(Page.HOME to Glyph.HOME, Page.PROXY to Glyph.ARROWS, Page.TOOLS to Glyph.APPS)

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
    val lift = if (p.refracts) Modifier.shadow(8.dp,CircleShape,clip=false,
        ambientColor=p.primary.copy(.40f), spotColor=p.ink.copy(.35f)) else Modifier
    SurfacePanel(lift, radius=34.dp, dock=true) {
        Box(Modifier.padding(5.dp).fillMaxWidth().height(54.dp).selectableGroup().then(gestures)) {
            Thumb(motion)
            Row(Modifier.fillMaxSize()) {
                tabs.forEachIndexed { index, (tab,icon) ->
                    val active = selected == index
                    val focus by remember(index) { derivedStateOf { motion.position.roundToInt() == index } }
                    val ink = when {
                        !focus -> p.dim
                        !p.refracts -> p.primary
                        p.dark -> Color(0xff09233b)
                        else -> Color.White
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                        .selectable(selected=active, role=Role.Tab, interactionSource=null, indication=null) {
                            if (!motion.dragging) open(tab)
                        }, horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.Center) {
                        Mark(icon,23,ink)
                        Label(tab.title,11,ink,FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable private fun Thumb(motion: DockMotion) {
    val p = palette
    val held by animateFloatAsState(if (motion.dragging) 1f else 0f, spring(.64f,540f))
    val lift = Modifier.graphicsLayer {
        val x = motion.position
        val stretch = abs(x-x.roundToInt()) * 2f
        scaleX = 1f + held*.04f + stretch*.115f
        scaleY = 1f + held*.085f - stretch*.06f
    }
    Box(Modifier.fillMaxWidth(1f/tabs.size).fillMaxHeight()
        .layout { measurable, constraints ->
            val child = measurable.measure(constraints)
            layout(child.width,child.height) {
                child.placeRelative((motion.position*child.width).roundToInt(),0)
            }
        }
        .then(lift).clip(CircleShape)) {
        val layer = Modifier.matchParentSize()
        if (p.glass == Glass.LENS && android.os.Build.VERSION.SDK_INT >= 33) {
            Lens33(layer,CircleShape,LensKind.THUMB)
            // Leave the refracted ends translucent. The centre under the
            // icon has a stronger tint to keep its contrast across all hues.
            Spacer(layer.drawWithCache {
                val dye = if (p.dark) lerp(p.primary,Color.White,.28f)
                    else lerp(p.primary,Color(0xff082047),.32f)
                val tip = lerp(dye,if (p.dark) Color(0xff8efff1) else Color(0xff42dcea),.38f)
                val band = Brush.horizontalGradient(
                    0f to tip.copy(.57f),.28f to dye.copy(.94f),.72f to dye.copy(.94f),1f to tip.copy(.57f))
                val flare = Brush.radialGradient(listOf(Color(0xffeaffff).copy(.72f),Color.Transparent),
                    Offset(size.width*.22f,-size.height*.08f),size.height*.50f)
                val glow = Brush.radialGradient(listOf(Color(0xff9ff6ff).copy(.66f),Color.Transparent),
                    Offset(size.width*.84f,size.height*1.13f),size.height*.54f)
                onDrawBehind { drawRect(band); drawRect(flare); drawRect(glow) }
            })
        } else Spacer(layer.background(p.primary.copy(.13f)))
    }
}
