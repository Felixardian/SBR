package com.sbr.nativeapp

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

// The group owns the surface. Rows own their interaction and semantics.
internal object Tint {
    val blue = Color(0xff0066cc)
    val purple = Color(0xff8e2fb8)
    val green = Color(0xff1e7a34)
    val orange = Color(0xffb25e00)
    val teal = Color(0xff007a75)
    val grey = Color(0xff636366)
}

@Composable internal fun Gap(height: Int) = Spacer(Modifier.height(height.dp))
@Composable internal fun Section(text: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 43.dp).padding(start = 6.dp, top = 2.dp),
        Alignment.CenterStart) { Label(text, 14, palette.primary, FontWeight.Medium) }
}
@Composable internal fun Hint(text: String) {
    Label(text, 13, palette.dim, modifier = Modifier.padding(start = 4.dp, top = 8.dp), lines = 8)
}

@Composable internal fun Group(content: @Composable ColumnScope.() -> Unit) {
    SurfacePanel(radius = 26.dp) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}
@Composable internal fun Rule(inset: Int = 62) {
    Box(Modifier.padding(start = inset.dp).fillMaxWidth().height(1.dp), Alignment.Center) {
        Spacer(Modifier.fillMaxWidth().height(.5.dp).background(palette.dim.copy(.23f)))
    }
}
internal fun Modifier.press(action: (() -> Unit)?) =
    if (action == null) this else clickable(role = Role.Button, onClick = action)

@Composable internal fun FormRow(
    title: String, value: String = "", icon: Glyph? = null, tint: Color = Tint.blue,
    blue: Boolean = false, arrow: Boolean = icon != null, click: (() -> Unit)? = null
) {
    val p = palette
    Row(Modifier.fillMaxWidth().press(click).heightIn(min = if (icon == null) 48.dp else 52.dp)
        .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            val bg = if (tint == Tint.green || tint == Tint.teal) p.mint else p.primary
            Box(Modifier.size(32.dp).background(if (p.filled) bg.copy(.16f) else Color.Transparent, RoundedCornerShape(10.dp)), Alignment.Center) {
                Mark(icon, 21, bg)
            }
            Spacer(Modifier.width(14.dp))
        }
        Label(title, 16, if (blue) p.primary else p.ink, modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) Label(value, 16, p.dim, modifier = Modifier.widthIn(max = 152.dp), end = true)
        if (arrow) Mark(Glyph.NEXT, 18, p.dim)
    }
}

@Composable internal fun Segments(options: List<String>, active: Int, choose: (Int) -> Unit) {
    val p = palette
    val left by animateFloatAsState(active.toFloat(), tween(250))
    BoxWithConstraints(Modifier.fillMaxWidth().height(44.dp).clip(CircleShape).background(p.dim.copy(.12f))
        .padding(4.dp).selectableGroup()) {
        val cell = maxWidth / options.size
        Spacer(Modifier.offset { IntOffset((cell.toPx() * left).toInt(), 0) }
            .width(cell).fillMaxHeight().background(p.primary, CircleShape))
        Row {
            options.forEachIndexed { index, text ->
                val selected = index == active
                Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                    .selectable(selected, role = Role.Tab) { choose(index) }, Alignment.Center) {
                    Label(text, 15, if (selected) onAccent(p) else p.dim,
                        if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}
@Composable internal fun SwitchRow(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    val p = palette
    val thumb by animateFloatAsState(if (checked) 22f else 2f, tween(180))
    Row(Modifier.fillMaxWidth().heightIn(min = 57.dp)
        .toggleable(checked, role = Role.Switch) { change(it) }
        .semantics { contentDescription = title }
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(title, 16, modifier = Modifier.weight(1f))
        Box(Modifier.size(52.dp, 32.dp).clip(CircleShape)
            .background(if (checked) p.primary else p.dim.copy(.35f))) {
            Spacer(Modifier.offset { IntOffset(thumb.dp.roundToPx(), 2.dp.roundToPx()) }
                .size(28.dp).background(Color.White, CircleShape))
        }
    }
}
internal fun onAccent(p: Palette) = if (p.primary.luminance() > .18f) Color(0xff092341) else Color.White

@Composable internal fun Pill(
    icon: Glyph, description: String, size: Int = 48, width: Int = size,
    onClick: () -> Unit
) {
    Box(Modifier.size(width.dp, size.dp).clip(CircleShape)
        .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        Alignment.Center) {
        Mark(icon,24,palette.ink)
    }
}
@Composable internal fun TitleBar(title: String, back: (() -> Unit)? = null,
    size: Int = 24, weight: FontWeight = FontWeight.SemiBold,
    actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 16.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (back != null) {
            SurfacePanel(radius = 24.dp, bar = BarKind.TOP, fill = false) {
                Pill(Glyph.BACK, "返回", onClick = back)
            }
            Spacer(Modifier.width(12.dp))
        }
        Label(title, size, weight = weight, modifier = Modifier.weight(1f))
        actions()
    }
}

// Compact text button for card headers (测速 / 刷新 / ⋯ neighbours).
// Disabled keeps its slot so the header does not jump when state flips.
@Composable internal fun RowAction(text: String, enabled: Boolean = true, click: () -> Unit) {
    Box(Modifier.heightIn(min = 44.dp).clip(CircleShape)
        .then(if (enabled) Modifier.clickable(role = Role.Button, onClick = click)
              else Modifier.semantics { disabled() })
        .padding(horizontal = 10.dp), Alignment.Center) {
        Label(text, 15, if (enabled) palette.primary else palette.dim, FontWeight.Medium)
    }
}

// Delay tiers shared by the proxy and latency pages:
// <200ms green, <500ms orange, otherwise red.
internal fun delayTier(ms: Int): Int = when {
    ms < 200 -> 0
    ms < 500 -> 1
    else -> 2
}

@Composable internal fun DelayChip(ms: Int) {
    val p = palette
    // Base tiers resolved through the colour style (monochrome greys,
    // soft desaturates); semantic() also lightens for dark.
    val color = p.semantic(when (delayTier(ms)) {
        0 -> Tint.green
        1 -> Tint.orange
        else -> Color(0xffc62828)
    })
    Box(Modifier.clip(CircleShape).background(color.copy(.15f))
        .padding(horizontal = 8.dp, vertical = 3.dp), Alignment.Center) {
        Label("${ms}ms", 12, color, FontWeight.Medium)
    }
}

// Inset node block inside a group card. The selected block takes the
// theme tint plus a ring and a check badge on the icon slot; the icon
// slot (client-side icon, else first letter) keeps titles aligned and
// tapping it opens the icon editor without selecting the node.
@Composable internal fun NodeRow(
    title: String, subtitle: String, selected: Boolean,
    iconUrl: String? = null, editIcon: (() -> Unit)? = null,
    click: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}
) {
    val p = palette
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(if (selected) p.primary.copy(.16f) else p.dim.copy(.08f))
        .then(if (selected) Modifier.border(1.dp, p.primary.copy(.55f), RoundedCornerShape(12.dp))
              else Modifier)
        .press(click)
        .semantics { stateDescription = if (selected) "已选中" else "未选中" }
        .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box {
            TagIcon(title, iconUrl, size = 30, edit = editIcon)
            if (selected) Box(
                Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp)
                    .size(15.dp).clip(CircleShape).background(p.primary),
                Alignment.Center) { Mark(Glyph.CHECK, 10, Color.White) }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Label(title, 15, weight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            if (subtitle.isNotEmpty()) Label(subtitle, 12, p.dim)
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}
@Composable internal fun Header(a: MainActivity, title: String, actions: @Composable RowScope.() -> Unit = {}) {
    TitleBar(title, a::pop, actions = actions)
}

@Composable internal fun ChoiceSheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.window.Dialog(close, properties = androidx.compose.ui.window.DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null, onClick = close),
            contentAlignment = Alignment.BottomCenter) {
            Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().imePadding()
                .background(palette.card, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .clickable(interactionSource = null, indication = null) {}
                .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
                Spacer(Modifier.align(Alignment.CenterHorizontally).size(32.dp, 4.dp)
                    .background(palette.dim.copy(.45f), CircleShape))
                Label(title, 19, weight = FontWeight.Medium, modifier = Modifier.padding(16.dp))
                content()
            }
        }
    }
}

@Composable internal fun Caption(title: String, inset: Int = 0) {
    Box(Modifier.fillMaxWidth().heightIn(min = 28.dp).padding(start = inset.dp), Alignment.TopStart) {
        Label(title,14,palette.primary,FontWeight.Medium)
    }
}

@Composable internal fun BackRow(a: MainActivity, title: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.clip(CircleShape).background(palette.card).clickable { a.pop() }
            .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Mark(Glyph.BACK, 20, palette.ink)
            Label(a.parentPage.title)
        }
        if (title.isNotEmpty()) Label(title, 17, weight = FontWeight.Bold)
    }
}

@Composable internal fun Search(value: String, hint: String, change: (String) -> Unit) {
    val p = palette
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(p.card, CircleShape)
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Mark(Glyph.SEARCH, 24, p.dim)
        BasicTextField(value, change, Modifier.weight(1f).semantics { contentDescription = hint },
            textStyle = TextStyle(color = p.ink, fontSize = 16.sp, fontFamily = LocalFontFamily.current),
            cursorBrush = SolidColor(p.primary),
            singleLine = true, decorationBox = { field ->
                Box {
                    if (value.isEmpty()) Label(hint, 16, p.dim)
                    field()
                }
            })
        if (value.isNotEmpty()) Box(Modifier.clickable { change("") }.semantics { contentDescription = "清除搜索" }) {
            Mark(Glyph.CLOSE, 19, p.dim)
        }
    }
}

@Composable internal fun Chip(text: String, accent: Boolean = false, action: (() -> Unit)? = null) {
    Box(Modifier.clip(CircleShape).background(if (accent) palette.primary.copy(.18f) else palette.card).press(action)
        .padding(horizontal = 16.dp, vertical = 8.dp), Alignment.Center) {
        Label(text, 15, if (accent) palette.primary else palette.ink, FontWeight.SemiBold)
    }
}

@Composable internal fun Empty(label: String, explanation: String) {
    Column(Modifier.fillMaxWidth().heightIn(min = 320.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        val ink = palette.primary
        Canvas(Modifier.size(126.dp)) {
            val center = androidx.compose.ui.geometry.Offset(size.width * .45f, size.height * .44f)
            val radial = Brush.radialGradient(listOf(ink.copy(.12f), ink.copy(0f)))
            drawCircle(radial)
            drawCircle(ink.copy(.12f), size.width * .31f, center)
            drawCircle(ink.copy(.66f), size.width * .26f, center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx()))
            drawLine(ink.copy(.66f), center + androidx.compose.ui.geometry.Offset(size.width * .19f, size.width * .19f),
                center + androidx.compose.ui.geometry.Offset(size.width * .36f, size.width * .36f), 6.dp.toPx(), StrokeCap.Round)
            for (x in listOf(-.10f, 0f, .10f)) drawCircle(ink.copy(.54f), 3.dp.toPx(),
                center + androidx.compose.ui.geometry.Offset(size.width * x, 0f))
        }
        Gap(28)
        Label(label, 17, weight = FontWeight.SemiBold)
        Gap(8)
        Label(explanation, 14, palette.dim, lines = 3)
    }
}

@Composable internal fun ScrollBody(top: Int = 12, sides: Int = 16, bottom: Int = 28,
    content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(sides.dp, top.dp, sides.dp, bottom.dp), content = content)
}
