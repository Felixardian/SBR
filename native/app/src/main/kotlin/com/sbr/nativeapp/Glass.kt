package com.sbr.nativeapp

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.theme.*

val accents = listOf(0xFF2065D5, 0xFF007E75, 0xFF7251CD, 0xFFC14B70, 0xFFB85B24, 0xFF36617B).map { Color(it) }

@Immutable
data class Palette(val dark: Boolean, val glass: Glass, val primary: Color) {
    val ink = if (dark) Color(0xffedf6ff) else Color(0xff12283f)
    val dim = if (dark) Color(0xffafc6d8) else Color(0xff4c6379)
    val mint = if (dark) Color(0xff63e3c7) else Color(0xff008a7a)
    val sky = if (dark) lerp(Color(0xff0d192d),primary,.07f) else lerp(Color(0xffd8eeff),primary,.095f)
    val sea = if (dark) Color(0xff0d272a) else Color(0xffc0f6e8)
    val card = if (dark) lerp(Color(0xff172838),primary,.065f) else lerp(Color(0xffeaf8ff),primary,.04f)
    val stroke = if (dark) Color.White.copy(.12f) else Color.White.copy(.66f)
}
val LocalPalette = staticCompositionLocalOf<Palette> { error("Missing palette") }
val palette: Palette @Composable get() = LocalPalette.current

@Composable fun NativeTheme(look: Appearance, content: @Composable () -> Unit) {
    val dark = look.tone == Tone.DARK || look.tone == Tone.AUTO && isSystemInDarkTheme()
    val p = remember(dark, look) {
        val hue = accents[look.accent.coerceIn(accents.indices)]
        Palette(dark, look.glass, if (dark) lerp(hue, Color.White, .47f) else hue)
    }
    val colors = remember(p) {
        if (dark) darkColorScheme(primary = p.primary, background = p.sky, onBackground = p.ink)
        else lightColorScheme(primary = p.primary, background = p.sky, onBackground = p.ink)
    }
    MiuixTheme(colors = colors) { CompositionLocalProvider(LocalPalette provides p, content = content) }
}

@Composable fun SurfacePanel(
    modifier: Modifier = Modifier,
    radius: Dp = 25.dp,
    action: (() -> Unit)? = null,
    strong: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val p = palette
    val shape = remember(radius) { RoundedCornerShape(radius) }
    val touch = if (action != null) Modifier.clickable(onClick = action) else Modifier
    Card(modifier = modifier.clip(shape).then(touch), insideMargin = PaddingValues(0.dp),
        colors = CardDefaults.defaultColors(Color.Transparent, p.ink), cornerRadius = radius) {
        Box(Modifier.fillMaxWidth()) {
            val layer = Modifier.matchParentSize()
            val surface = if (strong) lerp(p.card,p.primary,.09f) else p.card
            if (p.glass == Glass.OFF) {
                Spacer(layer.background(surface))
            } else {
                // A local gradient patch, exactly this panel's size. Never attach a recorder
                // to the window, scroll container, text, atlas, waveform or another panel.
                val source = layer.drawWithCache {
                    val span = size.minDimension
                    val fill = Brush.linearGradient(listOf(p.sky, surface, p.sea))
                    val tint = p.primary.copy(.14f)
                    val glint = p.stroke.copy(alpha = if (p.dark) .09f else .48f)
                    onDrawBehind {
                        drawRect(fill)
                        drawCircle(tint, span * .83f, Offset(size.width * .85f, -span * .39f))
                        drawCircle(glint, span * .75f, Offset(size.width * .18f, size.height * 1.28f))
                    }
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    Blur33(layer, source, shape, p)
                } else if (Build.VERSION.SDK_INT >= 31) {
                    Spacer(layer.blur(12.dp).then(source))
                } else {
                    // The small software source is blurred once, never on a frame clock.
                    val blurred = remember(p, surface) { legacyPatch(p, surface) }
                    Spacer(layer.drawWithCache {
                        val bounds = androidx.compose.ui.unit.IntSize(size.width.toInt(),size.height.toInt())
                        onDrawBehind { drawImage(blurred, dstSize = bounds) }
                    })
                }
                val veil = if (p.glass == Glass.LENS && Build.VERSION.SDK_INT >= 33) .26f else .43f
                Spacer(layer.background(surface.copy(veil)).border(1.dp, p.stroke, shape))
            }
            content()
        }
    }
}

private fun legacyPatch(p: Palette, surface: Color): ImageBitmap {
    val w = 80
    val h = 36
    val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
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
