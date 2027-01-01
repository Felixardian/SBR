package com.sbr.nativeapp

import kotlin.math.abs
import kotlin.math.roundToInt

/** One logical unit is one tab, independent of screen density and layout direction. */
internal class TabTrack(width: Float, count: Int, private val rtl: Boolean) {
    private val step = width / count
    private val last = count - 1
    init { require(width > 0 && count > 0) }

    fun grab(position: Float, x: Float): Boolean {
        val center = (if (rtl) last - position else position) + .5f
        return abs(x / step - center) <= .5f
    }

    /**
     * Finger-following position in tab units. Past either end the
     * capsule keeps moving but with rubber-band resistance, so it
     * stretches against the edge instead of stopping dead.
     */
    fun drag(start: Float, delta: Float): Float {
        val raw = start + (if (rtl) -delta else delta) / step
        return when {
            raw < 0f -> rubberBand(raw, 1f)
            raw > last -> last + rubberBand(raw - last, 1f)
            else -> raw
        }
    }
    fun nearest(position: Float): Int = position.roundToInt().coerceIn(0,last)
}
