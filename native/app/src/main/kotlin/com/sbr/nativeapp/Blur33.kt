package com.sbr.nativeapp

import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.ProgressiveBlur
import top.yukonga.miuix.kmp.blur.blur as frost
import top.yukonga.miuix.kmp.blur.colorControls
import top.yukonga.miuix.kmp.blur.drawBackdrop as drawFrost
import top.yukonga.miuix.kmp.blur.highlight.BloomStroke
import top.yukonga.miuix.kmp.blur.highlight.Highlight
import top.yukonga.miuix.kmp.blur.highlight.LightPosition
import top.yukonga.miuix.kmp.blur.highlight.LightSource
import top.yukonga.miuix.kmp.blur.layerBackdrop as recordFrost
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop as rememberFrost
import top.yukonga.miuix.kmp.blur.runtimeShaderEffect
import top.yukonga.miuix.kmp.blur.sensor.rememberDeviceTilt
import top.yukonga.miuix.kmp.blur.textureBlur
import kotlin.math.abs
import kotlin.math.hypot

// Bar glass on Miuix Blur (Android 13+ RuntimeShader path). Only the top
// bar and the floating bottom bar sample a backdrop; cards stay solid.
// Keep RuntimeShader dependencies out of class loading on older Android.

// The capture must carry the page background itself: the scene gradient
// is drawn outside the captured box, so without this fill the bar samples
// transparency under the page padding and the liquid effect is invisible.
@RequiresApi(33)
@Composable internal fun rememberPageBackdrop(p: Palette): LayerBackdrop =
    rememberFrost {
        drawRect(p.sceneBrush())
        drawContent()
    }

@RequiresApi(33)
internal fun Modifier.capturePage(backdrop: LayerBackdrop): Modifier = recordFrost(backdrop)

private fun glassHighlight(alpha: Float) = Highlight(
    width = 1.dp,
    alpha = alpha,
    style = BloomStroke(
        color = Color.White.copy(alpha = .12f),
        blendMode = BlendMode.Plus,
        innerBlurRadius = 2.dp,
        primaryLight = LightSource(LightPosition(-.5f, -1f, 1f), Color.White, 1f),
        secondaryLight = LightSource(LightPosition(.6f, 1f, 1f), Color.White, .4f),
        dualPeak = true
    )
)

// Top bar: progressive texture blur, strongest at the top edge and fading
// down, over the page gradient source (the capsule scrolls with the page,
// so it cannot sample the page capture that contains itself).
@RequiresApi(33)
@Composable internal fun TopGlass33(modifier: Modifier, source: Modifier, shape: Shape, surface: Color) {
    val patch = rememberFrost()
    Spacer(modifier.recordFrost(patch).then(source))
    Spacer(
        modifier.progressiveTextureBlur(
            backdrop = patch,
            shape = shape,
            blurRadius = 16f,
            gradient = ProgressiveBlur.Top.copy(endFraction = 2f),
            colors = BlurColors(
                blendColors = listOf(BlendColorEntry(surface.copy(alpha = .35f), BlurBlendMode.SrcOver)),
                saturation = 1.2f
            ),
            highlight = Highlight.GlassStrokeMiddleLight
        )
    )
}

// Bottom bar, frost style: texture blur over the real page capture.
@RequiresApi(33)
@Composable internal fun Frost33(
    modifier: Modifier, backdrop: Backdrop?, source: Modifier, shape: Shape, surface: Color
) {
    val patch = rememberFrost()
    if (backdrop == null) Spacer(modifier.recordFrost(patch).then(source))
    Spacer(
        modifier.textureBlur(
            backdrop = backdrop ?: patch,
            shape = shape,
            blurRadius = 12f,
            colors = BlurColors(
                blendColors = listOf(BlendColorEntry(surface.copy(alpha = .68f), BlurBlendMode.SrcOver)),
                saturation = 1.2f
            ),
            highlight = Highlight.GlassStrokeMiddleLight
        )
    )
}

// Self-written lens refraction in the backdrop texture space, following
// the BoxProxy/Miuix sample geometry: the effect layer is padded by the
// refraction amount and may be recorded downscaled, so every pixel
// uniform is divided by downscaleFactor and the rect origin sits at
// (-padding, -padding). Edge band bends the sampled page toward the
// centre with a chromatic split; centre stays clear. The bubble variant
// also magnifies what sits under it.
private const val LENS_SHADER = """
uniform shader child;
uniform float2 size;
uniform float2 offset;
uniform float corner;
uniform float band;
uniform float amount;
uniform float magnify;
uniform float2 lightDir;

float sdRoundRect(float2 coord, float2 halfSize, float radius) {
    float2 q = abs(coord) - (halfSize - radius);
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - radius;
}

float2 gradRoundRect(float2 coord, float2 halfSize, float radius) {
    float2 q = abs(coord) - (halfSize - radius);
    if (q.x >= 0.0 || q.y >= 0.0) {
        return sign(coord) * normalize(max(q, float2(0.0)) + float2(0.0001));
    }
    float pickX = step(q.y, q.x);
    return sign(coord) * float2(pickX, 1.0 - pickX);
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centered = (coord + offset) - halfSize;
    float radius = min(corner, min(halfSize.x, halfSize.y));
    float sd = sdRoundRect(centered, halfSize, radius);
    float2 magnified = coord - centered * magnify;
    if (-sd >= band) {
        return child.eval(magnified);
    }
    float t = clamp(-sd / band, 0.0, 1.0);
    float bend = 1.0 - sqrt(max(1.0 - (1.0 - t) * (1.0 - t), 0.0));
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = gradRoundRect(centered, halfSize, gradRadius);
    if (magnify > 0.0) {
        grad = normalize(grad + normalize(centered + float2(0.0001)));
    }
    float2 refracted = magnified - grad * bend * amount;
    float ca = bend * amount * 0.12;
    half4 c = child.eval(refracted);
    c.r = child.eval(refracted - grad * ca).r;
    c.b = child.eval(refracted + grad * ca).b;
    float glow = bend * max(dot(grad, lightDir), 0.0);
    float shade = bend * max(dot(grad, -lightDir), 0.0);
    c.rgb += half3(glow * 0.14);
    c.rgb -= half3(shade * 0.06);
    return c;
}
"""

@RequiresApi(33)
@Composable internal fun Liquid33(
    modifier: Modifier, backdrop: Backdrop, shape: Shape, radius: Dp,
    amount: Dp = 18.dp, magnify: Float = 0f, tilt: Boolean = true
) {
    val density = LocalDensity.current
    val radiusPx = with(density) { radius.toPx() }
    val amountPx = with(density) { amount.toPx() }
    val bandPx = amountPx
    val tiltState = if (tilt) rememberDeviceTilt(.1f) else null
    fun axis(value: Float): Float {
        val scaled = if (abs(value) > 1.5f) value / 9.8f else value
        return scaled.coerceIn(-1f, 1f)
    }
    val gx = axis(tiltState?.value?.gravityX ?: 0f)
    val gy = axis(tiltState?.value?.gravityY ?: 0f)
    var lx = -.55f + gx * .45f
    var ly = -.83f + gy * .45f
    val norm = hypot(lx, ly).coerceAtLeast(.001f)
    lx /= norm; ly /= norm
    Spacer(
        modifier.drawFrost(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                // BoxProxy order: vibrancy, light blur, lens last so the
                // refracted edge stays sharp.
                colorControls(saturation = 1.5f)
                frost(3.dp.toPx())
                if (padding < amountPx) padding = kotlin.math.ceil(amountPx).toInt()
                val scale = downscaleFactor.coerceAtLeast(1f)
                runtimeShaderEffect("rsbox-lens-v2", LENS_SHADER, "child") {
                    setFloatUniform("size", size.width / scale, size.height / scale)
                    setFloatUniform("offset", -padding / scale, -padding / scale)
                    setFloatUniform("corner", radiusPx / scale)
                    setFloatUniform("band", bandPx / scale)
                    setFloatUniform("amount", amountPx / scale)
                    setFloatUniform("magnify", magnify)
                    setFloatUniform("lightDir", lx, ly)
                }
            },
            highlight = { glassHighlight(1f) }
        )
    )
}

// Liquid bar without a page capture (fallback): refract the gradient
// source instead of page content.
@RequiresApi(33)
@Composable internal fun LiquidSynthetic33(
    modifier: Modifier, source: Modifier, shape: Shape, radius: Dp
) {
    val patch = rememberFrost()
    Spacer(modifier.recordFrost(patch).then(source))
    Liquid33(modifier, patch, shape, radius)
}

// Selected-tab bubble: stronger lens plus centre magnification.
@RequiresApi(33)
@Composable internal fun LiquidBubble33(modifier: Modifier, backdrop: Backdrop, shape: Shape, radius: Dp) {
    Liquid33(modifier, backdrop, shape, radius, amount = 10.dp, magnify = .12f, tilt = false)
}
