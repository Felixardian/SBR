package io.nekohasekai.sfa.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Persisted theme choice: mode system/light/dark plus Miuix accent preset. */
object ThemeState {
    var mode by mutableStateOf("system")
        private set
    var accentIndex by mutableIntStateOf(0)
        private set
    private var prefs: android.content.SharedPreferences? = null
    val accents = listOf(
        "Miuix 蓝" to Color(0xFF3482FF), "iOS 蓝" to Color(0xFF0A84FF),
        "紫" to Color(0xFF5856D6), "绿" to Color(0xFF34C759),
        "橙" to Color(0xFFFF9500), "红" to Color(0xFFFF3B30), "青" to Color(0xFF30B0C7),
    )
    val accent: Color get() = accents[accentIndex.coerceIn(accents.indices)].second
    fun load(context: Context) {
        prefs = context.getSharedPreferences("sbr_theme", Context.MODE_PRIVATE)
        mode = prefs?.getString("mode", "system") ?: "system"
        accentIndex = prefs?.getInt("accent", 0) ?: 0
    }
    fun updateMode(value: String) { mode = value; prefs?.edit()?.putString("mode", value)?.apply() }
    fun setAccent(index: Int) { accentIndex = index; prefs?.edit()?.putInt("accent", index)?.apply() }
}

object StashColors {
    val dark: Boolean @Composable get() = when (ThemeState.mode) {
        "dark" -> true; "light" -> false; else -> isSystemInDarkTheme()
    }
    val background: Color @Composable get() = if (dark) Color.Black else Color(0xFFF2F2F7)
    val card: Color @Composable get() = if (dark) Color(0xFF1C1C1E) else Color.White
    val text: Color @Composable get() = if (dark) Color.White else Color.Black
    val secondary = Color(0xFF8E8E93)
    val separator: Color @Composable get() = if (dark) Color(0xFF38383A) else Color(0xFFE5E5EA)
    val blue: Color get() = ThemeState.accent
    val green = Color(0xFF34C759)
    val orange = Color(0xFFFF9500)
    val red = Color(0xFFFF3B30)
    val purple = Color(0xFF5856D6)
    val teal = Color(0xFF30B0C7)
}

@Composable
fun GroupTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, color = StashColors.secondary, fontSize = 13.sp, modifier = modifier.padding(start = 4.dp, top = 18.dp, bottom = 6.dp))
}

@Composable
fun GroupNote(text: String) {
    Text(text, color = StashColors.secondary, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
}

@Composable
fun StashCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(StashColors.card),
        content = content,
    )
}

@Composable
fun Hairline(inset: Int = 16) {
    HorizontalDivider(Modifier.padding(start = inset.dp), thickness = 0.5.dp, color = StashColors.separator)
}

/** Grouped form row: label left, value right-aligned. */
@Composable
fun FormRow(
    label: String,
    value: String = "",
    valueColor: Color = StashColors.secondary,
    chevron: Boolean = false,
    menu: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = StashColors.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.4f))
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(12.dp))
            Text(value, color = valueColor, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
        if (menu) Text(" ⇅", color = StashColors.blue, fontSize = 15.sp)
        if (chevron) Text(" ›", color = Color(0xFFC7C7CC), fontSize = 18.sp)
    }
}

@Composable
fun IconRow(icon: String, iconColor: Color, label: String, value: String = "", blueLabel: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(iconColor),
            contentAlignment = Alignment.Center,
        ) { Text(icon, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(12.dp))
        Text(label, color = if (blueLabel) StashColors.blue else StashColors.text, fontSize = 16.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1.4f))
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(12.dp))
            Text(value, color = StashColors.secondary, fontSize = 16.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
        Text(" ›", color = Color(0xFFC7C7CC), fontSize = 18.sp)
    }
}

@Composable
fun IosSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(
        checked = checked, onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedTrackColor = StashColors.green, checkedThumbColor = Color.White,
            uncheckedTrackColor = if (StashColors.dark) Color(0xFF48484A) else Color(0xFFC7C7CC), uncheckedThumbColor = Color.White,
            uncheckedBorderColor = Color.Transparent, checkedBorderColor = Color.Transparent,
        ),
    )
}

@Composable
fun Capsule(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp)).background(StashColors.card)
            .clickable { onClick() }.padding(horizontal = 14.dp, vertical = 8.dp),
    ) { Text(text, color = StashColors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun DelayChip(delay: Int) {
    if (delay <= 0) return
    val color = when { delay < 60 -> StashColors.green; delay < 120 -> Color(0xFFFFCC00); else -> StashColors.orange }
    Box(Modifier.clip(RoundedCornerShape(999.dp)).background(color.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text("${delay}ms", color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SwitchTile(icon: String, iconColor: Color, title: String, checked: Boolean, onToggle: (Boolean) -> Unit, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.height(104.dp).clip(RoundedCornerShape(20.dp)).background(StashColors.card)
            .clickable { onOpen() }.padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(iconColor), contentAlignment = Alignment.Center) {
                Text(icon, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            IosSwitch(checked, onToggle)
        }
        Text(title, color = StashColors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}
