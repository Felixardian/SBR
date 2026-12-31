package com.sbr.nativeapp

import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.blur as frost
import top.yukonga.miuix.kmp.blur.drawBackdrop as drawFrost
import top.yukonga.miuix.kmp.blur.layerBackdrop as recordFrost
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop as rememberFrost

// Miuix Blur (the BoxProxy glass): bars only, never cards.
// Keep RuntimeShader dependencies out of class loading on older Android versions.
@RequiresApi(33)
@Composable internal fun Frost33(modifier: Modifier, source: Modifier, shape: Shape, radius: Dp = 12.dp) {
    val patch = rememberFrost()
    Spacer(modifier.recordFrost(patch).then(source))
    Spacer(modifier.drawFrost(patch, { shape }, effects = { frost(radius.toPx()) }))
}
