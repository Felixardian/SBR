package com.sbr.nativeapp

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntSize

// Shared paths and brushes only. No window bitmap, frame loop or content capture.
// The same coordinates are replayed into each local lens, including when it moves.
internal class LightField(p: Palette, bounds: IntSize) {
    private val w = bounds.width.toFloat().coerceAtLeast(1f)
    private val h = bounds.height.toFloat().coerceAtLeast(1f)
    private val canvas = Size(w,h)
    private val span = minOf(w,h)
    private val dusk = p.dark
    private val water = if (dusk) Color(0xff12adb7) else Color(0xff3dded5)
    private val iris = if (dusk) Color(0xff7066ef) else Color(0xff907bff)
    private val blue = if (dusk) lerp(p.primary, Color(0xff1953bf),.60f) else p.primary
    private val light = if (dusk) Color(0xff89edff) else Color(0xfff4ffff)
    private val base = Brush.linearGradient(listOf(p.sky, lerp(p.sky,p.sea,.44f),p.sea), end=Offset(w,h))

    private class Glow(val center: Offset, val radius: Float, val brush: Brush)
    private fun glow(x: Float, y: Float, r: Float, color: Color, strength: Float): Glow {
        val center = Offset(x*w,y*h)
        val radius = r*span
        val a = strength * if (dusk) .55f else .70f
        return Glow(center,radius,Brush.radialGradient(
            0f to color.copy(a), .42f to color.copy(a*.68f), .76f to color.copy(a*.19f),
            1f to color.copy(0f), center=center, radius=radius))
    }
    private val lights = listOf(
        glow(.08f,.025f,.53f,water,.58f), glow(.90f,.105f,.49f,iris,.62f),
        glow(.72f,.197f,.22f,light,.87f), glow(.84f,.192f,.11f,water,.87f), glow(.99f,.34f,.50f,water,.67f),
        glow(.03f,.446f,.48f,blue,.51f), glow(.32f,.55f,.27f,light,.70f), glow(.15f,.59f,.12f,iris,.49f),
        glow(1.04f,.625f,.60f,iris,.54f), glow(.04f,.728f,.42f,water,.76f),
        glow(.32f,.855f,.39f,blue,.48f), glow(.92f,.975f,.42f,water,.74f),
        glow(.63f,.933f,.23f,light,.78f), glow(.55f,.937f,.096f,water,.72f)
    )

    // Three sloping ribbons with a narrow caustic on the lit side. Gradients
    // are expressed in window units so the ribbons continue across card gaps.
    private class Ribbon(val path: Path, val colors: Brush, val edge: Brush) {
        val bounds = path.getBounds()
    }
    private fun ribbon(y: Float, slope: Float, color: Color): Ribbon {
        val path = Path().apply {
            moveTo(-.12f*w,(y+slope)*h)
            cubicTo(.29f*w,(y+slope*.96f)*h,.58f*w,(y-slope*1.27f)*h,1.12f*w,(y-slope*.78f)*h)
        }
        val start = Offset(0f, y*h)
        val end = Offset(w, y*h)
        return Ribbon(path,
            Brush.linearGradient(listOf(color.copy(.30f),light.copy(if (dusk) .16f else .48f),
                color.copy(.34f)),start,end),
            Brush.linearGradient(listOf(light.copy(.08f),light.copy(if (dusk) .44f else .92f),
                light.copy(.09f)),start,end))
    }
    private val ribbons = listOf(ribbon(.169f,.082f,blue),ribbon(.50f,-.105f,water),ribbon(.854f,.123f,iris))
    private val broad = Stroke(width=span*.073f)
    private val narrow = Stroke(width=span*.009f)

    fun paint(scope: DrawScope, origin: Offset = Offset.Zero) = with(scope) {
        val top = origin.y
        val bottom = top+size.height
        translate(-origin.x,-origin.y) {
            drawRect(base,size=canvas)
            for (g in lights) {
                if (g.center.y+g.radius < top || g.center.y-g.radius > bottom) continue
                drawCircle(g.brush,g.radius,g.center)
            }
            for (r in ribbons) {
                val box = r.bounds
                if (box.bottom+broad.width < top || box.top-broad.width > bottom) continue
                drawPath(r.path,r.colors,alpha=.28f,style=broad)
                translate(top=-span*.035f) { drawPath(r.path,r.edge,alpha=.22f,style=narrow) }
            }
        }
    }
}

internal val LocalField = staticCompositionLocalOf<LightField?> { null }

@Composable internal fun Modifier.sceneBackground(): Modifier {
    val p = palette
    val field = LocalField.current
    val gradient = remember(p) {
        val middle = if (!p.dark && p.primary == accents.first()) Color(0xffd3eee6) else lerp(p.sky,p.sea,.5f)
        Brush.linearGradient(listOf(p.sky, middle, p.sea))
    }
    return drawBehind {
        if (field != null) field.paint(this) else drawRect(gradient)
    }
}
