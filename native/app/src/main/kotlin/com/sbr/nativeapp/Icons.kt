package com.sbr.nativeapp

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser

enum class Glyph(val path: String) {
    HOME("M3 10L12 3L21 10V19Q21 21 19 21H15V14H9V21H5Q3 21 3 19Z"),
    ARROWS("M3 8H20L16 4M21 16H4L8 20"),
    APPS("M4 4H10V10H4ZM14 4H20V10H14ZM4 14H10V20H4ZM14 14H20V20H14Z"),
    DOC("M5 3H14L19 8V21H5ZM14 3V8H19M9 12H15M9 16H15"),
    PEN("M4 16L16 4Q17 3 18 4L20 6Q21 7 20 8L8 20L3 21ZM14 6L18 10M13 20H21"),
    DOWN("M6 9L12 15L18 9"),
    BACK("M15 4L7 12L15 20"),
    NEXT("M9 5L16 12L9 19"),
    CHECK("M4 12L10 18L20 6"),
    PLUS("M5 12H19M12 5V19"),
    GRIP("M5 8H19M5 12H19M5 16H19"),
    ROUTE("M12 21V14Q12 9 5 6L3 5M3 10V4H9M12 14Q12 9 19 6L21 5M15 4H21V10"),
    LIST("M4 6H5M9 6H20M4 12H5M9 12H20M4 18H5M9 18H20"),
    NET("M7 20V4L3 8M7 4L11 8M17 4V20L13 16M17 20L21 16"),
    DNS("M3 5Q3 3 5 3H19Q21 3 21 5V10H3ZM3 14H21V19Q21 21 19 21H5Q3 21 3 19ZM7 6V7M7 17V18"),
    TRAFFIC("M4 20H20M6 16V11M12 16V4M18 16V7"),
    CHIP("M5 5H19V19H5ZM9 9H15V15H9ZM9 2V5M15 2V5M9 19V22M15 19V22M2 9H5M2 15H5M19 9H22M19 15H22"),
    GLOBE("M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12M3 12H21M12 3Q4 12 12 21Q20 12 12 3"),
    REPLY("M20 18Q19 10 8 10H4M10 4L4 10L10 16"),
    PAINT("M12 3Q2 3 3 13Q4 20 11 21Q15 21 14 17Q13 14 17 14Q22 14 21 10Q20 3 12 3ZM7 11H8M10 7H11M15 7H16"),
    POWER("M12 2V11M6 5A9 9 0 1 0 18 5"),
    INFO("M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12M12 11V16M12 7V8")
}
@Composable fun Mark(icon: Glyph, size: Int = 21, tint: Color = palette.primary) {
    val path = remember(icon) { PathParser.createPathFromPathData(icon.path).asComposePath() }
    Canvas(Modifier.size(size.dp)) {
        scale(this.size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(path, tint, style = Stroke(1.85f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
