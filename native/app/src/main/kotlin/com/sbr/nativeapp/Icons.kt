package com.sbr.nativeapp

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser

enum class Glyph(val path: String) {
    MORE("M5 12H5.5M11.75 12H12.25M18.5 12H19"),
    TARGET("M20 12A8 8 0 1 1 4 12A8 8 0 1 1 20 12M12 2V6M12 18V22M2 12H6M18 12H22M11 12H13"),
    EXPAND("M6 9L12 3L18 9M6 15L12 21L18 15"),
    ACTIVITY("M2 13H7L10 4L14 20L17 13H22"),
    TERMINAL("M4 6L10 12L4 18M12 18H20"),
    SHIELD("M12 3L20 6V11Q20 18 12 22Q4 18 4 11V6ZM8 12L11 15L16 9"),
    BELL("M4 17L6 14V9A6 6 0 1 1 18 9V14L20 17ZM10 20Q12 22 14 20"),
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
    CLOSE("M6 6L18 18M6 18L18 6"),
    REFRESH("M20 11A8 8 0 1 0 19 16M20 5V11H14"),
    PIN("M19 10C19 15 12 21 12 21S5 15 5 10A7 7 0 1 1 19 10M14 10A2 2 0 1 1 10 10A2 2 0 1 1 14 10"),
    MONITOR("M3 4H21V17H3ZM12 17V21M8 21H16"),
    CLOUD("M8 18H6A4 4 0 0 1 6 10A6 6 0 0 1 18 10A4 4 0 0 1 18 18H16M12 19V10M9 13L12 10L15 13"),
    DOWNLOAD("M12 4V15M7 10L12 15L17 10M5 19H19"),
    COPY("M8 7H20V21H8ZM4 17V3H16"),
    QR("M4 8V4H8M16 4H20V8M4 16V20H8M16 20H20V16M8 8H10V10H8ZM14 8H16V10H14ZM8 14H10V16H8ZM14 14L16 16"),
    GEAR("M10 3H14L15 6L18 5L21 9L19 12L21 15L18 19L15 18L14 21H10L9 18L6 19L3 15L5 12L3 9L6 5L9 6ZM15 12A3 3 0 1 1 9 12A3 3 0 1 1 15 12"),
    LAYERS("M3 8L12 3L21 8L12 13ZM3 12L12 17L21 12M3 16L12 21L21 16"),
    SEARCH("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10M15 15L21 21"),
    TRASH("M4 6H20M9 6V3H15V6M6 6L7 21H17L18 6M10 10V17M14 10V17"),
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

internal fun iconFirstLetter(title: String): String =
    title.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"

// Default icon slot for a group/provider/node row: the fallback glyph
// (groups, providers) or the first letter of the title (nodes).
@Composable internal fun TagIcon(title: String, fallback: Glyph? = null, size: Int = 34) {
    val p = palette
    Box(
        Modifier.size(size.dp)
            .clip(RoundedCornerShape((size * 0.32f).dp))
            .background(p.primary.copy(.16f)),
        Alignment.Center
    ) {
        if (fallback != null) Mark(fallback, (size * 0.62f).toInt(), p.primary)
        else Label(iconFirstLetter(title), (size * 0.45f).toInt(), p.primary, FontWeight.SemiBold)
    }
}
