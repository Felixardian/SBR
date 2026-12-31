package com.sbr.nativeapp

import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop as recordLens
import com.kyant.backdrop.backdrops.rememberLayerBackdrop as rememberLens
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.lens
import top.yukonga.miuix.kmp.blur.blur as frost
import top.yukonga.miuix.kmp.blur.drawBackdrop as drawFrost
import top.yukonga.miuix.kmp.blur.layerBackdrop as recordFrost
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop as rememberFrost

// The library itself requires RuntimeShader. All calls live behind this API guard.
@RequiresApi(33)
@Composable internal fun Blur33(layer: Modifier, source: Modifier, shape: Shape, p: Palette) {
    val frostLayer = rememberFrost()
    Spacer(layer.recordFrost(frostLayer).then(source))
    val blurred = Modifier.drawFrost(frostLayer, { shape }, effects = {
        frost(if (p.glass == Glass.LENS) 5.dp.toPx() else 12.dp.toPx())
    })
    if (p.glass == Glass.LENS) {
        val refracted = rememberLens()
        Spacer(layer.recordLens(refracted).then(blurred))
        Spacer(layer.drawPlainBackdrop(refracted, { shape }, effects = {
            lens(13.dp.toPx(), 18.dp.toPx(), depthEffect = true, chromaticAberration = true)
        }))
    } else Spacer(layer.then(blurred))
}
