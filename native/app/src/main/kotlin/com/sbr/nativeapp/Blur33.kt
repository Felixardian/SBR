package com.sbr.nativeapp

import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import top.yukonga.miuix.kmp.blur.blur as frost
import top.yukonga.miuix.kmp.blur.drawBackdrop as drawFrost
import top.yukonga.miuix.kmp.blur.layerBackdrop as recordFrost
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop as rememberFrost

// Keep RuntimeShader dependencies out of class loading on older Android versions.
@RequiresApi(33)
@Composable internal fun Frost33(modifier: Modifier, source: Modifier, shape: Shape) {
    val patch = rememberFrost()
    Spacer(modifier.recordFrost(patch).then(source))
    Spacer(modifier.drawFrost(patch, { shape }, effects = { frost(12.dp.toPx()) }))
}

internal enum class LensKind { CARD, DOCK, THUMB }

@RequiresApi(33)
@Composable internal fun Lens33(modifier: Modifier, shape: Shape, kind: LensKind) {
    val field = LocalField.current ?: return
    var origin by remember { mutableStateOf(Offset.Zero) }
    // Only the draw phase observes movement. Never record a LazyColumn, map,
    // waveform, tab labels, or even a second copy of the panel's content.
    val patch = rememberCanvasBackdrop { field.paint(this, origin) }
    val (rim, bend) = when (kind) {
        LensKind.CARD -> 12.dp to 20.dp
        LensKind.DOCK -> 15.dp to 25.dp
        LensKind.THUMB -> 10.dp to 18.dp
    }
    Spacer(modifier.onGloballyPositioned { origin = it.positionInRoot() }
        .drawPlainBackdrop(patch, { shape }, effects = {
            blur(.8.dp.toPx())
            lens(rim.toPx(), bend.toPx(), depthEffect = false, chromaticAberration = false)
        }))
}
