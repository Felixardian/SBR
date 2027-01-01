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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.theme.*

val accents = listOf(0xFF0066CC, 0xFF0A84FF, 0xFF8E2FB8, 0xFF1E7A34, 0xFFB25E00, 0xFFD70015, 0xFF007A75).map { Color(it) }

@Immutable
data class Palette(val dark: Boolean, val blur: Boolean, val topBar: TopBarStyle,
    val bottomBar: BottomBarStyle, val primary: Color, val black: Boolean = false, val filled: Boolean = true) {
    val ink = if (dark) Color(0xffedf6ff) else Color(0xff191c22)
    val dim = if (dark) Color(0xffafc6d8) else Color(0xff424752)
    val mint = if (dark) Color(0xff63e3c7) else Color(0xff008a7a)
    val sky = if (dark && black) Color.Black else if (dark) lerp(Color(0xff0d192d),primary,.07f) else if (primary == accents.first()) Color(0xffc9e7f1) else lerp(Color.White,primary,.22f)
    val sea = if (dark && black) Color.Black else if (dark) Color(0xff0d272a) else if (primary == accents.first()) Color(0xffd9f1df) else lerp(Color.White,primary,.14f)
    val card = if (dark) lerp(Color(0xff172838),primary,.065f) else lerp(Color.White, primary, .047f)
}
val LocalPalette = staticCompositionLocalOf<Palette> { error("Missing palette") }
val palette: Palette @Composable get() = LocalPalette.current
// Page capture the floating bottom bar samples (Android 13+ only).
val LocalBarBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable fun NativeTheme(look: Appearance, content: @Composable () -> Unit) {
    val dark = look.tone == Tone.DARK || look.tone == Tone.AUTO && isSystemInDarkTheme()
    val p = remember(dark, look) {
        val hue = accents[look.accent.coerceIn(accents.indices)]
        Palette(dark, look.blur, look.topBar, look.bottomBar, if (dark) lerp(hue, Color.White, .47f) else hue, look.black, look.filled)
    }
    val colors = remember(p) {
        if (dark) darkColorScheme(primary = p.primary, background = p.sky, onBackground = p.ink)
        else lightColorScheme(primary = p.primary, background = p.sky, onBackground = p.ink)
    }
    MiuixTheme(colors = colors) { CompositionLocalProvider(LocalPalette provides p, content = content) }
}

@Composable fun SurfacePanel(
    modifier: Modifier = Modifier,
    radius: Dp = 30.dp,
    action: (() -> Unit)? = null,
    strong: Boolean = false,
    bar: BarKind = BarKind.NONE,
    fill: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val p = palette
    val shape = remember(radius) { RoundedCornerShape(radius) }
    val touch = if (action != null) Modifier.clickable(role = Role.Button, onClick = action) else Modifier
    // Glass belongs to the bars only: progressive glass on top, frost or
    // liquid glass on the floating bottom bar. Cards stay solid tinted
    // surfaces in every setting; blur off or a solid style is plain.
    // Cards (never the bars) carry the shared frame: radius 30 by
    // default, a tight contact shadow plus a soft lifted shadow in
    // navy at low alpha, and a hairline edge over the fill so the
    // boundary stays visible on the gradient in both themes.
    val frame = if (bar != BarKind.NONE) Modifier else Modifier
        .shadow(1.dp, shape, clip = false,
            ambientColor = Color(0x10102840), spotColor = Color(0x10102840))
        .shadow(10.dp, shape, clip = false,
            ambientColor = Color(0x12102840), spotColor = Color(0x12102840))
        .drawWithContent {
            drawContent()
            val inset = .25.dp.toPx()
            drawRoundRect(p.ink.copy(.055f), Offset(inset, inset),
                Size(size.width - 2 * inset, size.height - 2 * inset),
                CornerRadius((radius.toPx() - inset).coerceAtLeast(0f)),
                style = Stroke(.5.dp.toPx()))
        }
    Box((if (fill) modifier.fillMaxWidth() else modifier).then(frame).clip(shape).then(touch)) {
        val layer = Modifier.matchParentSize()
        val surface = if (strong) lerp(p.card,p.primary,.025f) else p.card
        val solid = bar == BarKind.NONE || !p.blur ||
            (bar == BarKind.TOP && p.topBar == TopBarStyle.SOLID) ||
            (bar == BarKind.BOTTOM && p.bottomBar == BottomBarStyle.SOLID)
        if (solid) {
            Spacer(layer.background(surface))
        } else {
            val source = Modifier.drawWithCache {
                val span = size.minDimension
                val fillBrush = Brush.linearGradient(listOf(p.sky, surface, p.sea))
                val tint = p.primary.copy(.08f)
                val glint = Color.White.copy(if (p.dark) .09f else .48f)
                onDrawBehind {
                    drawRect(fillBrush)
                    drawCircle(tint, span * .83f, Offset(size.width * .85f, -span * .39f))
                    drawCircle(glint, span * .75f, Offset(size.width * .18f, size.height * 1.28f))
                }
            }
            val backdrop = LocalBarBackdrop.current
            if (Build.VERSION.SDK_INT >= 33) {
                when {
                    bar == BarKind.TOP -> {
                        TopGlass33(layer, source, shape, surface)
                        Spacer(layer.background(surface.copy(.18f)))
                    }
                    p.bottomBar == BottomBarStyle.LIQUID -> {
                        if (backdrop != null) Liquid33(layer, backdrop, shape, radius)
                        else LiquidSynthetic33(layer, source, shape, radius)
                        // Transparent liquid: only a light tint over the
                        // refracted page, not a near-white wash.
                        Spacer(layer.background(surface.copy(if (p.dark) .30f else .16f)))
                    }
                    else -> Frost33(layer, backdrop, source, shape, surface)
                }
            } else if (Build.VERSION.SDK_INT >= 31) {
                // No RuntimeShader below Android 13: plain frost fallback.
                Spacer(layer.blur(12.dp).then(source))
                Spacer(layer.background(surface.copy(.58f)))
            } else {
                val blurred = remember(p, surface) { legacyPatch(p, surface) }
                Spacer(layer.drawWithCache {
                    val bounds = androidx.compose.ui.unit.IntSize(size.width.toInt(),size.height.toInt())
                    onDrawBehind { drawImage(blurred, dstSize = bounds) }
                })
            }
        }
        content()
    }
}

internal fun Palette.sceneBrush(): Brush {
    val middle = if (!dark && primary == accents.first()) Color(0xffd3eee6) else lerp(sky,sea,.5f)
    return Brush.linearGradient(listOf(sky, middle, sea))
}

@Composable internal fun Modifier.sceneBackground(): Modifier {
    val p = palette
    val gradient = remember(p) { p.sceneBrush() }
    return drawBehind { drawRect(gradient) }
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
