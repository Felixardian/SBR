package com.sbr.nativeapp

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import top.yukonga.miuix.kmp.theme.*

val accents = listOf(0xFF0066CC, 0xFF0A84FF, 0xFF8E2FB8, 0xFF1E7A34, 0xFFB25E00, 0xFFD70015, 0xFF007A75).map { Color(it) }

@Immutable
data class Palette(val dark: Boolean, val glass: Glass, val primary: Color, val black: Boolean = false, val filled: Boolean = true) {
    val ink = if (dark) Color(0xffedf6ff) else Color(0xff191c22)
    val dim = if (dark) Color(0xffafc6d8) else Color(0xff424752)
    val mint = if (dark) Color(0xff63e3c7) else Color(0xff008a7a)
    val sky = if (dark && black) Color.Black else if (dark) lerp(Color(0xff0d192d),primary,.07f) else if (primary == accents.first()) Color(0xffc9e7f1) else lerp(Color.White,primary,.22f)
    val sea = if (dark && black) Color.Black else if (dark) Color(0xff0d272a) else if (primary == accents.first()) Color(0xffd9f1df) else lerp(Color.White,primary,.14f)
    val card = if (dark) lerp(Color(0xff172838),primary,.065f) else lerp(Color.White, primary, .047f)
    val refracts get() = glass == Glass.LENS && Build.VERSION.SDK_INT >= 33
}
val LocalPalette = staticCompositionLocalOf<Palette> { error("Missing palette") }
val palette: Palette @Composable get() = LocalPalette.current

@Composable fun NativeTheme(look: Appearance, content: @Composable () -> Unit) {
    val dark = look.tone == Tone.DARK || look.tone == Tone.AUTO && isSystemInDarkTheme()
    val p = remember(dark, look) {
        val hue = accents[look.accent.coerceIn(accents.indices)]
        Palette(dark, look.glass, if (dark) lerp(hue, Color.White, .47f) else hue, look.black, look.filled)
    }
    val colors = remember(p) {
        if (dark) darkColorScheme(primary = p.primary, background = p.sky, onBackground = p.ink)
        else lightColorScheme(primary = p.primary, background = p.sky, onBackground = p.ink)
    }
    MiuixTheme(colors = colors) { CompositionLocalProvider(LocalPalette provides p, content = content) }
}

@Composable fun SurfacePanel(
    modifier: Modifier = Modifier,
    radius: Dp = 28.dp,
    action: (() -> Unit)? = null,
    strong: Boolean = false,
    dock: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val p = palette
    val shape = remember(radius) { RoundedCornerShape(radius) }
    val touch = if (action != null) Modifier.clickable(onClick = action) else Modifier
    // One silhouette for the tint and its content. A stroke here would show
    // through the coloured link card, especially at its antialiased corners.
    Box(modifier.fillMaxWidth().clip(shape).then(touch)) {
        val layer = Modifier.matchParentSize()
        val surface = if (strong) lerp(p.card,p.primary,.025f) else p.card
        when {
            p.glass == Glass.OFF -> Spacer(layer.background(surface))
            p.glass == Glass.LENS && Build.VERSION.SDK_INT >= 33 -> {
                Lens33(layer, shape, if (dock) LensKind.DOCK else LensKind.CARD)
                Spacer(layer.polish(p, surface, dock))
            }
            else -> {
                val source = Modifier.drawWithCache {
                    val span = size.minDimension
                    val fill = Brush.linearGradient(listOf(p.sky, surface, p.sea))
                    val tint = p.primary.copy(.08f)
                    val glint = Color.White.copy(if (p.dark) .09f else .48f)
                    onDrawBehind {
                        drawRect(fill)
                        drawCircle(tint, span * .83f, Offset(size.width * .85f, -span * .39f))
                        drawCircle(glint, span * .75f, Offset(size.width * .18f, size.height * 1.28f))
                    }
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    Frost33(layer, source, shape)
                } else if (Build.VERSION.SDK_INT >= 31) {
                    Spacer(layer.blur(12.dp).then(source))
                } else {
                    val blurred = remember(p, surface) { legacyPatch(p, surface) }
                    Spacer(layer.drawWithCache {
                        val bounds = androidx.compose.ui.unit.IntSize(size.width.toInt(),size.height.toInt())
                        onDrawBehind { drawImage(blurred, dstSize = bounds) }
                    })
                }
                Spacer(layer.background(surface.copy(if (dock) .58f else .94f)))
            }
        }
        content()
    }
}

// Soft coloured highlights occupy patches of the surface, never the perimeter.
internal fun Modifier.polish(p: Palette, tint: Color, dock: Boolean) = drawWithCache {
    val gleam = if (p.dark) Color(0xffb2f1ff) else Color(0xfff5ffff)
    val opacity = if (p.dark) .25f else .58f
    val veil = Brush.verticalGradient(
        0f to tint.copy(if (dock) .28f else .21f),
        .20f to tint.copy(if (dock) .33f else .17f),
        .50f to tint.copy(if (dock) .28f else .10f),
        .80f to tint.copy(if (dock) .32f else .16f),
        1f to tint.copy(.18f))
    val start = Offset(size.width*.22f,0f)
    val end = Offset(size.width*.83f,size.height)
    val north = Brush.radialGradient(listOf(gleam.copy(opacity),gleam.copy(0f)),
        start, size.width*.33f)
    val south = Brush.radialGradient(listOf(gleam.copy(opacity*.83f),gleam.copy(0f)),
        end, size.width*.25f)
    val thickness = minOf(size.height*.43f,size.width*.25f,14.dp.toPx())
    onDrawBehind {
        drawRect(veil)
        scale(1f,thickness/(size.width*.33f),start) { drawRect(north) }
        scale(1f,thickness/(size.width*.25f),end) { drawRect(south) }
    }
}

private fun legacyPatch(p: Palette, surface: Color): ImageBitmap {
    val w = 80
    val h = 36
    val bitmap = androidx.core.graphics.createBitmap(w, h)
    val pixels = IntArray(w*h) { i ->
        val x = (i % w).toFloat()/w
        val y = (i / w).toFloat()/h
        val c = lerp(p.sky,p.sea,(x+y)/2)
        lerp(c, surface, if ((x-.84f)*(x-.84f)+y*y < .2f) .14f else .52f).toArgb()
    }
    repeat(2) {
        val original = pixels.copyOf()
        for (y in 0 until h) for (x in 0 until w) {
            var r=0; var g=0; var b=0
            for (dy in -2..2) for (dx in -2..2) {
                val c=original[(y+dy).coerceIn(0,h-1)*w+(x+dx).coerceIn(0,w-1)]
                r+=c shr 16 and 255; g+=c shr 8 and 255; b+=c and 255
            }
            pixels[y*w+x]=android.graphics.Color.rgb(r/25,g/25,b/25)
        }
    }
    bitmap.setPixels(pixels,0,w,0,0,w,h)
    return bitmap.asImageBitmap()
}
