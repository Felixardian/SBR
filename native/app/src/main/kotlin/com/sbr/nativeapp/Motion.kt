package com.sbr.nativeapp

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/**
 * Shared iOS-style motion physics, implemented from first principles:
 * spring timing (response/damping), rubber-band resistance past an
 * edge, exponential-decay inertia, and press scale/dim feedback.
 * No platform code is copied; the constants are tuned to feel like
 * UIKit's defaults (damping near 0.85, response near 0.4 s).
 */
internal object IosMotion {
    /** Page push/pop and bounce-back: near-critical, no visible overshoot. */
    val page: SpringSpec<Float> = spring(dampingRatio = 0.88f, stiffness = 250f)
    /** Capsule / segment snap: a hint of overshoot. */
    val snap: SpringSpec<Float> = spring(dampingRatio = 0.82f, stiffness = 330f)
    /** Switch thumb and small controls. */
    val control: SpringSpec<Float> = spring(dampingRatio = 0.78f, stiffness = 430f)
    /** Press-in is fast and critically damped; release springs back. */
    val pressIn: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 950f)
    val pressOut: SpringSpec<Float> = spring(dampingRatio = 0.66f, stiffness = 360f)
    /** Colour cross-fades ride the same curve as the geometry. */
    val color: AnimationSpec<Color> = spring(dampingRatio = 0.9f, stiffness = 300f)
}

/**
 * Rubber-band resistance: [offset] past an edge is compressed toward
 * [dimension] with diminishing returns, so the further you pull the
 * harder it resists, and it can never reach [dimension].
 */
internal fun rubberBand(offset: Float, dimension: Float, constant: Float = 0.55f): Float {
    if (dimension <= 0f || offset == 0f) return offset
    val x = abs(offset)
    return sign(offset) * (x * dimension * constant) / (dimension + constant * x)
}

/** Where a flick would land, for velocity-aware snapping. */
internal fun projected(position: Float, velocity: Float, horizon: Float = 0.12f): Float =
    position + velocity * horizon

/** Subtle selection tick, the closest Android analogue of a taptic tap. */
@Composable internal fun rememberTick(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    return remember(haptics) {
        { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    }
}

/** Stronger thock for pick-up / toggle moments. */
@Composable internal fun rememberThock(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    return remember(haptics) {
        { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    }
}

/**
 * iOS press feedback: the surface scales down a touch and dims while
 * held, then springs back on release. No ripple. Place this modifier
 * before clip/background in the chain so the whole surface scales.
 * A [scale] of 1 gives dim-only feedback for full-width list rows.
 */
@Composable internal fun Modifier.iosPress(
    action: (() -> Unit)?,
    enabled: Boolean = true,
    scale: Float = 0.97f,
    dim: Float = 0.86f,
    role: Role = Role.Button,
    tick: Boolean = false,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val held = pressed && enabled && action != null
    val factor by animateFloatAsState(
        if (held) scale else 1f,
        if (held) IosMotion.pressIn else IosMotion.pressOut, label = "press-scale")
    val alpha by animateFloatAsState(
        if (held) dim else 1f,
        if (held) IosMotion.pressIn else IosMotion.pressOut, label = "press-dim")
    val feedback = rememberTick()
    if (action == null) return this
    return this
        .graphicsLayer { scaleX = factor; scaleY = factor; this.alpha = alpha }
        .clickable(interactionSource = interaction, indication = null,
            enabled = enabled, role = role) {
            if (tick) feedback()
            action()
        }
}

/**
 * Exponential-decay inertia: velocity bleeds off at a constant rate
 * (the iOS scroll feel) instead of Android's spline curve, with a
 * low-velocity cutoff so the tail does not crawl.
 */
private class IosFlingBehavior : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        if (abs(initialVelocity) < 60f) return initialVelocity
        val scope = this
        var remaining = initialVelocity
        var last = 0f
        try {
            Animatable(0f).animateDecay(
                initialVelocity,
                exponentialDecay(frictionMultiplier = 0.82f, absVelocityThreshold = 26f),
            ) {
                val delta = value - last
                last = value
                remaining = velocity
                val consumed = scope.scrollBy(delta)
                // Edge reached: stop decaying and hand the leftover
                // velocity back for the overscroll bounce.
                if (abs(consumed) < abs(delta) - 0.5f)
                    throw kotlinx.coroutines.CancellationException()
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
            // remaining already holds the velocity at the edge.
        }
        return remaining
    }
}

@Composable internal fun rememberIosFling(): FlingBehavior = remember { IosFlingBehavior() }

/**
 * Rubber-band overscroll for a scrollable that follows this modifier
 * in the chain. Dragging past either edge translates the content with
 * [rubberBand] resistance; releasing springs it back carrying the
 * flick velocity, and a hard flick into an edge bounces off it.
 * Deltas and velocities here are in finger space: positive y means
 * the finger is moving down (content pulled toward the top edge).
 */
@Composable internal fun Modifier.iosOverscroll(): Modifier {
    val scope = rememberCoroutineScope()
    val dimension = with(LocalDensity.current) { 340.dp.toPx() }
    var raw by remember { mutableFloatStateOf(0f) }
    var offset by remember { mutableFloatStateOf(0f) }
    var job by remember { mutableStateOf<Job?>(null) }
    val connection = remember(scope, dimension) {
        object : NestedScrollConnection {
            fun springBack(velocity: Float) {
                job?.cancel()
                val from = offset
                job = scope.launch {
                    animate(from, 0f, initialVelocity = velocity,
                        animationSpec = IosMotion.page) { value, _ ->
                        offset = value
                        raw = value
                    }
                }
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || raw == 0f) return Offset.Zero
                job?.cancel()
                if (sign(available.y) == sign(raw) || available.y == 0f) return Offset.Zero
                // Finger pushing back toward the edge: unwind the
                // overscroll first, hand any remainder to the list.
                val next = raw + available.y
                return if (sign(next) != sign(raw) && next != 0f) {
                    val consumed = -raw
                    raw = 0f
                    offset = 0f
                    Offset(0f, consumed)
                } else {
                    raw = next
                    offset = rubberBand(raw, dimension)
                    available
                }
            }

            override fun onPostScroll(
                consumed: Offset, available: Offset, source: NestedScrollSource,
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f &&
                    (raw == 0f || sign(available.y) == sign(raw))) {
                    job?.cancel()
                    raw += available.y
                    offset = rubberBand(raw, dimension)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (offset == 0f) return Velocity.Zero
                val velocity = available.y
                return if (sign(velocity) != sign(offset) && abs(velocity) > 900f) {
                    // Hard flick back into the list: let it scroll,
                    // just spring the bounce away underneath.
                    springBack(0f)
                    Velocity.Zero
                } else {
                    springBack(if (sign(velocity) == sign(offset)) velocity else 0f)
                    available
                }
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (offset != 0f) {
                    springBack(0f)
                } else if (abs(available.y) > 500f) {
                    // Inertia ran into an edge: carry a slice of the
                    // remaining velocity into a bounce, then spring.
                    raw = (available.y * 0.09f).coerceIn(-dimension, dimension)
                    offset = rubberBand(raw, dimension)
                    springBack(available.y * 0.45f)
                }
                return Velocity.Zero
            }
        }
    }
    return this
        .clipToBounds()
        .graphicsLayer { translationY = offset }
        .nestedScroll(connection)
}
