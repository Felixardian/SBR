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

@RequiresApi(33)
@Composable internal fun rememberPageBackdrop(): LayerBackdrop = rememberFrost()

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

// Self-written lens refraction: edge band bends the sampled backdrop
// toward the centre with a chromatic split, a tilt-driven rim glow on
// the light side and a soft shade opposite. Centre stays clear; the
// bubble variant also magnifies what sits under it.
private const val LENS_SHADER = """
uniform shader child;
uniform float2 origin;
uniform float2 rectSize;
uniform float corner;
uniform float band;
uniform float amount;
uniform float magnify;
uniform float2 lightDir;
half4 main(float2 xy) {
    float2 p = xy - origin;
    float2 center = rectSize * 0.5;
    float2 q = abs(p - center) - (center - corner);
    float d = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - corner;
    float t = clamp(-d / band, 0.0, 1.0);
    float bend = (1.0 - t) * (1.0 - t);
    float2 dir = p - center;
    dir = dir / max(length(dir), 1.0);
    float2 offset = dir * bend * amount + (p - center) * magnify;
    half4 c = child.eval(xy - offset);
    float ca = bend * amount * 0.12;
    c.r = child.eval(xy - offset - dir * ca).r;
    c.b = child.eval(xy - offset + dir * ca).b;
    float glow = bend * max(dot(dir, lightDir), 0.0);
    float shade = bend * max(dot(dir, -lightDir), 0.0);
    c.rgb += half3(glow * 0.16);
    c.rgb -= half3(shade * 0.08);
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
    val bandPx = with(density) { 18.dp.toPx() }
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
                // Lens first at full resolution so pixel uniforms match
                // the shader coordinate space, then a light blur and
                // vibrancy on the refracted result.
                val pad = padding
                val w = size.width - pad * 2f
                val h = size.height - pad * 2f
                runtimeShaderEffect("rsbox-lens-v1", LENS_SHADER, "child") {
                    setFloatUniform("origin", pad, pad)
                    setFloatUniform("rectSize", w, h)
                    setFloatUniform("corner", radiusPx)
                    setFloatUniform("band", bandPx)
                    setFloatUniform("amount", amountPx)
                    setFloatUniform("magnify", magnify)
                    setFloatUniform("lightDir", lx, ly)
                }
                frost(3.dp.toPx())
                colorControls(saturation = 1.5f)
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
