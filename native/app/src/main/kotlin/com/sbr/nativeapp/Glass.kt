package com.sbr.nativeapp

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.theme.*

val accents = listOf(0xFF0066CC, 0xFF0A84FF, 0xFF8E2FB8, 0xFF1E7A34, 0xFFB25E00, 0xFFD70015, 0xFF007A75).map { Color(it) }

// Page gradient stops per preset seed, shared with the Flutter theme
// (prism_editor_kit _sbrGradients): sky -> mid -> sea.
private val gradients = listOf(
    listOf(0xFFC9E7F1, 0xFFD3EEE6, 0xFFD9F1DF),
    listOf(0xFFBFDDF8, 0xFFCBE6FA, 0xFFD8EFFC),
    listOf(0xFFDCCFF5, 0xFFE3D9F7, 0xFFEADFF5),
    listOf(0xFFC2EACD, 0xFFCFF0D8, 0xFFDCF5E0),
    listOf(0xFFF6D9B8, 0xFFF9E3C4, 0xFFFBEED3),
    listOf(0xFFF6CACA, 0xFFF9D8D8, 0xFFFBE4E4),
    listOf(0xFFB8E6E2, 0xFFC4EDE9, 0xFFD2F2EE),
).map { stops -> stops.map { Color(it) } }

val themeFonts = listOf(FontFamily.Default, FontFamily.SansSerif, FontFamily.Serif, FontFamily.Monospace)
val LocalFontFamily = staticCompositionLocalOf<FontFamily> { FontFamily.Default }

@Immutable
data class Palette(val dark: Boolean, val blur: Boolean, val topBar: TopBarStyle,
    val bottomBar: BottomBarStyle, val primary: Color, val black: Boolean = false,
    val filled: Boolean = true, val style: ColorStyle = ColorStyle.VIVID,
    val ink: Color, val dim: Color, val mint: Color,
    val sky: Color, val mid: Color, val sea: Color, val card: Color) {
    // Semantic colours (status/delay) resolved through the colour
    // style, as in Flutter's SbrSemantic: monochrome greys by
    // luminance, soft desaturates, dark lightens.
    fun semantic(base: Color): Color {
        var color = when (style) {
            ColorStyle.MONOCHROME -> {
                val v = (90 + base.luminance() * 110).toInt().coerceIn(0, 255)
                Color(0xFF000000L or (v.toLong() shl 16) or (v.toLong() shl 8) or v.toLong())
            }
            ColorStyle.SOFT -> lerp(base, Color(0xFF808080), .30f)
            else -> base
        }
        if (dark) color = lerp(color, Color.White, .22f)
        return color
    }
}
val LocalPalette = staticCompositionLocalOf<Palette> { error("Missing palette") }
val palette: Palette @Composable get() = LocalPalette.current
// Page capture the floating bottom bar samples (Android 13+ only).
val LocalBarBackdrop = staticCompositionLocalOf<Backdrop?> { null }

private fun styleSeed(seed: Color, style: ColorStyle): Color = when (style) {
    ColorStyle.SOFT -> lerp(seed, Color(0xFF808080), .45f)
    ColorStyle.MONOCHROME -> Color(0xFF808080)
    else -> seed
}

// Seed with HSL lightness forced, so a near-white custom colour still
// yields gradient stops below the card (Flutter _gradientStops).
private fun withLightness(color: Color, lightness: Float): Color {
    val r = color.red; val g = color.green; val b = color.blue
    val max = maxOf(r, g, b); val min = minOf(r, g, b)
    val delta = max - min
    val hue = when {
        delta == 0f -> 0f
        max == r -> ((g - b) / delta % 6f + 6f) % 6f
        max == g -> (b - r) / delta + 2f
        else -> (r - g) / delta + 4f
    } * 60f
    val sat = if (delta == 0f) 0f else delta / (1f - kotlin.math.abs(max + min - 1f))
    val c = (1f - kotlin.math.abs(2f * lightness - 1f)) * sat
    val x = c * (1f - kotlin.math.abs(hue / 60f % 2f - 1f))
    val m = lightness - c / 2f
    val (rr, gg, bb) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(rr + m, gg + m, bb + m)
}

internal fun paletteFor(look: Appearance, dark: Boolean): Palette {
    val custom = look.accent >= accents.size
    val rawSeed = if (custom) Color(0xFF000000 or (look.customColor.toLong() and 0xFFFFFF))
        else accents[look.accent.coerceIn(accents.indices)]
    val seed = styleSeed(rawSeed, look.colorStyle)
    val primary = if (dark) lerp(seed, Color.White, .47f) else seed
    val ink = if (dark) Color(0xffedf6ff) else Color(0xff191c22)
    val dim = if (dark) Color(0xffafc6d8) else Color(0xff424752)
    val mintBase = if (dark) Color(0xff63e3c7) else Color(0xff008a7a)
    val mint = when (look.colorStyle) {
        ColorStyle.MONOCHROME -> {
            val v = (90 + mintBase.luminance() * 110).toInt().coerceIn(0, 255)
            Color(0xFF000000L or (v.toLong() shl 16) or (v.toLong() shl 8) or v.toLong())
        }
        ColorStyle.SOFT -> lerp(mintBase, Color(0xFF808080), .30f)
        else -> mintBase
    }
    val stops = when {
        dark && look.black -> listOf(Color.Black, Color.Black, Color.Black)
        dark -> {
            val sky = lerp(Color(0xff0d192d), primary, .07f)
            val sea = lerp(Color(0xff0d272a), primary, .05f)
            listOf(sky, lerp(sky, sea, .5f), sea)
        }
        look.colorStyle == ColorStyle.MONOCHROME ->
            listOf(Color(0xFFD9D9D9), Color(0xFFE2E2E2), Color(0xFFE8E8E8))
        else -> {
            val base = if (custom) {
                val tint = withLightness(rawSeed, .46f)
                listOf(.69f, .75f, .81f).map { lerp(tint, Color.White, it) }
            } else gradients[look.accent.coerceIn(gradients.indices)]
            when (look.colorStyle) {
                ColorStyle.TINTED -> base.map { lerp(it, rawSeed, .10f) }
                ColorStyle.SOFT -> base.map { lerp(it, Color.White, .35f) }
                else -> base
            }
        }
    }
    // Card fill factors shared with Flutter sbrCardColor: tinted
    // deepest, soft/monochrome palest, always lighter than the page.
    val card = if (dark) lerp(Color(0xFF242424), seed,
            if (look.colorStyle == ColorStyle.TINTED) .17f else .10f)
        else lerp(seed, Color.White, when (look.colorStyle) {
            ColorStyle.TINTED -> .85f
            ColorStyle.SOFT -> .93f
            ColorStyle.MONOCHROME -> .92f
            ColorStyle.VIVID -> .90f
        })
    return Palette(dark, look.blur, look.topBar, look.bottomBar, primary,
        look.black, look.filled, look.colorStyle, ink, dim, mint,
        stops[0], stops[1], stops[2], card)
}

@Composable fun NativeTheme(look: Appearance, content: @Composable () -> Unit) {
    val dark = look.tone == Tone.DARK || look.tone == Tone.AUTO && isSystemInDarkTheme()
    val p = remember(dark, look) { paletteFor(look, dark) }
    val colors = remember(p) {
        if (dark) darkColorScheme(primary = p.primary, background = p.sky, onBackground = p.ink)
        else lightColorScheme(primary = p.primary, background = p.sky, onBackground = p.ink)
    }
    // Text scale: follow the system font scale, or pin it to the
    // chosen percent of the base size (slider 80-130%).
    val density = LocalDensity.current
    val scaled = remember(density, look.followScale, look.textPercent) {
        if (look.followScale) density
        else Density(density.density, look.textPercent.coerceIn(80, 130) / 100f)
    }
    MiuixTheme(colors = colors) {
        CompositionLocalProvider(LocalPalette provides p, LocalDensity provides scaled,
            LocalFontFamily provides themeFonts[look.font.coerceIn(themeFonts.indices)],
            content = content)
    }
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
    // iOS card press: the whole panel (frame, fill and content) scales
    // down slightly while held and springs back on release, no ripple.
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val held = pressed && action != null
    val pressScale by animateFloatAsState(
        if (held) 0.982f else 1f,
        if (held) IosMotion.pressIn else IosMotion.pressOut, label = "card-press")
    val touch = if (action != null) Modifier.clickable(
        interactionSource = interaction, indication = null,
        role = Role.Button, onClick = action) else Modifier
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
    Box((if (fill) modifier.fillMaxWidth() else modifier)
        .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
        .then(frame).clip(shape).then(touch)) {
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

internal fun Palette.sceneBrush(): Brush =
    Brush.linearGradient(listOf(sky, mid, sea))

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
