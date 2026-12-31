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
    fun drag(start: Float, delta: Float): Float =
        (start + (if (rtl) -delta else delta) / step).coerceIn(0f,last.toFloat())
    fun nearest(position: Float): Int = position.roundToInt().coerceIn(0,last)
}
