package com.sbr.nativeapp

import android.content.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.unit.dp

private val seedNames = listOf("蓝薄荷", "iOS 蓝", "紫", "绿", "橙", "红", "青")

private typealias Link = Pair<Page, Glyph>

@Composable private fun IndexGroup(a: MainActivity, name: String, vararg links: Link) {
    Section(name)
    Group {
        links.forEachIndexed { index, (page, glyph) ->
            if (index > 0) Rule()
            FormRow(page.title, icon = glyph, tint = if (index % 2 == 0) Tint.blue else Tint.teal) { a.open(page) }
        }
    }
}

@Composable internal fun Tools(a: MainActivity) {
    Column {
        TitleBar("工具")
        ScrollBody(top = 0, bottom = 104) {
            IndexGroup(a, "工具", Page.TAILSCALE to Glyph.LAYERS, Page.WARP to Glyph.SHIELD,
                Page.DIAGNOSTICS to Glyph.ACTIVITY, Page.REMOTE to Glyph.MONITOR, Page.BACKUP to Glyph.CLOUD)
            Section("通用")
            Group {
                FormRow("主题", if (a.appearance.accent == seedNames.size) "自定义" else seedNames.getOrElse(a.appearance.accent) { seedNames.first() }, Glyph.PAINT) { a.open(Page.CUSTOM) }
                Rule()
                FormRow("设置", icon = Glyph.GEAR) { a.open(Page.SETTINGS) }
                Rule()
                FormRow("关于", "native.16", Glyph.INFO) { a.open(Page.ABOUT) }
            }
            IndexGroup(a, "网络工具", Page.IPERF to Glyph.TRAFFIC, Page.TERMINAL to Glyph.TERMINAL)
            IndexGroup(a, "资源", Page.RESOURCES to Glyph.DOWNLOAD)
            IndexGroup(a, "信息", Page.LOGS to Glyph.DOC, Page.SYSTEM to Glyph.CHIP)
        }
    }
}

@Composable internal fun SettingsIndex(a: MainActivity) {
    Column {
        TitleBar("设置")
        ScrollBody(top = 8, bottom = 104) {
            IndexGroup(a, "隧道", Page.PER_APP to Glyph.APPS, Page.OVERRIDE to Glyph.LAYERS,
                Page.TUNNEL to Glyph.SHIELD, Page.BACKGROUND to Glyph.POWER)
            IndexGroup(a, "网络", Page.NETWORK_SETTINGS to Glyph.GLOBE)
            IndexGroup(a, "资源", Page.PROFILES to Glyph.DOC, Page.UPDATES to Glyph.REFRESH, Page.BACKUP to Glyph.CLOUD)
            IndexGroup(a, "外部", Page.NOTIFICATIONS to Glyph.BELL, Page.ACCESS to Glyph.MONITOR)
            IndexGroup(a, "外观", Page.CUSTOM to Glyph.PAINT, Page.LANGUAGE to Glyph.GLOBE)
            IndexGroup(a, "更多", Page.MORE to Glyph.GEAR, Page.LAYOUT to Glyph.APPS, Page.ABOUT to Glyph.INFO)
        }
    }
}

@Composable private fun Description(title: String, text: String, value: String = "", action: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().press(action).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(title, 16)
            Gap(3)
            Label(text, 13, palette.dim, lines = 5)
        }
        if (value.isNotEmpty()) Label(value, 14, palette.dim)
        if (action != null) Mark(Glyph.NEXT, 17, palette.dim)
    }
}

@Composable private fun ReadOnlyField(label: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 94.dp).padding(16.dp), Alignment.CenterStart) {
        Column(Modifier.fillMaxWidth()) {
            Label(label, 14, palette.dim, lines = 2)
            Gap(8)
            Label("暂未接入", 16, palette.dim)
        }
    }
}

@Composable internal fun ToolDetail(a: MainActivity, page: Page) {
    val profile = a.profile
    if (profile == null && page in listOf(Page.WARP, Page.TAILSCALE)) {
        ScrollBody(top = 20, sides = 20) {
            BackRow(a)
            Gap(12)
            Group { Label("请先创建并选择一个配置。", 15, palette.dim, modifier = Modifier.padding(18.dp)) }
        }
        return
    }
    var revision by remember { mutableIntStateOf(0) }
    Column {
        Header(a, page.title) { Pill(Glyph.REFRESH, "刷新") { revision++ } }
        ScrollBody(top = 13) {
            when (page) {
                Page.ABOUT -> {
                    Section("RsBox")
                    Group {
                        FormRow("应用版本", "native.16")
                        Rule(16)
                        Description("内核", "netlab-core · e398db9")
                        Rule(16)
                        FormRow("界面", "Compose + Miuix")
                        Rule(16)
                        val url = "https://github.com/Felixardian/SBR"
                        Description("项目仓库", url) {
                            a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("RsBox", url))
                        }
                    }
                    Hint("地图数据 Natural Earth · 离线定位 DB-IP Lite（2026-12），CC BY 4.0。")
                    Hint("https://db-ip.com/ · https://creativecommons.org/licenses/by/4.0/")
                    Hint("仅在 VPN 运行后通过当前路由向 ipify 查询公网 IP。")
                }
                Page.WARP -> {
                    Section("注册 WARP 节点")
                    Group {
                        Description("节点名称", "WARP")
                        Rule(16)
                        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                            listOf("WireGuard", "HTTP/2", "HTTP/3").forEach { Label(it, 14, palette.dim) }
                        }
                        Rule(16)
                        FormRow("注册并添加到当前配置", "暂未接入")
                    }
                }
                Page.TAILSCALE -> {
                    Section("Tailscale")
                    Group {
                        FormRow("启用 Tailscale", "暂未接入")
                        Rule(16)
                        FormRow("状态", "—")
                    }
                    Section("前置代理")
                    Group { FormRow("当前", "—"); Rule(16); ReadOnlyField("前置代理（tag，留空直连）") }
                    Section("本机")
                    Group { ReadOnlyField("设备名称"); Rule(16); FormRow("临时设备", "—"); Rule(16); FormRow("接受子网路由", "—") }
                }
                else -> Unit
            }
        }
    }
}

// Appearance reset support: the theme-page choices now live on
// Appearance (Storage.look persists them under these same keys), and
// clearing them plus change(Appearance()) restores every default.
internal object ThemePrefs {
    val keys = listOf("colorStyle", "barFloating", "tabAnimation", "font",
        "followScale", "textPercent", "customColor")
    fun prefs(a: MainActivity) = a.getSharedPreferences("dashboard", Context.MODE_PRIVATE)
    fun clear(a: MainActivity) {
        prefs(a).edit().apply { keys.forEach { remove(it) } }.apply()
    }
}

private val colorStyles = ColorStyle.entries.map { it.label }
private val barPlacements = listOf("悬浮", "固定")
private val tabAnimations = TabAnimation.entries.map { it.label }
private val fontNames = listOf("系统默认", "无衬线", "衬线", "等宽")

@Composable private fun OptionRow(title: String, options: List<String>, active: Int, choose: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    FormRow(title, options.getOrElse(active) { options.first() }, arrow = true) { open = true }
    if (open) ChoiceSheet(title, { open = false }) {
        options.forEachIndexed { index, name ->
            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
                .press({ choose(index); open = false })
                .semantics { selected = index == active }
                .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(name, 16, modifier = Modifier.weight(1f))
                if (index == active) Mark(Glyph.CHECK)
            }
            if (index < options.lastIndex) Rule(8)
        }
    }
}

/** 0..1 slider with tap + drag; foundation only, no material dependency. */
@Composable private fun ValueSlider(value: Float, label: String, change: (Float) -> Unit) {
    val p = palette
    var held by remember { mutableStateOf(false) }
    val thumbScale by androidx.compose.animation.core.animateFloatAsState(
        if (held) 1.28f else 1f, IosMotion.control, label = "slider-thumb")
    val trackHeight by androidx.compose.animation.core.animateFloatAsState(
        if (held) 9f else 6f, IosMotion.control, label = "slider-track")
    BoxWithConstraints(Modifier.fillMaxWidth().height(36.dp)
        .semantics { contentDescription = label }
        .pointerInput(Unit) {
            detectTapGestures(
                onPress = { offset ->
                    held = true
                    change((offset.x / size.width).coerceIn(0f, 1f))
                    tryAwaitRelease()
                    held = false
                },
            )
        }
        .pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { held = true },
                onDragEnd = { held = false },
                onDragCancel = { held = false },
            ) { event, _ ->
                event.consume()
                change((event.position.x / size.width).coerceIn(0f, 1f))
            }
        }, contentAlignment = Alignment.CenterStart) {
        val fraction = value.coerceIn(0f, 1f)
        Box(Modifier.fillMaxWidth().height(trackHeight.dp)
            .clip(RoundedCornerShape(trackHeight.dp / 2))
            .background(p.dim.copy(.2f)))
        Box(Modifier.fillMaxWidth(fraction).height(trackHeight.dp)
            .clip(RoundedCornerShape(trackHeight.dp / 2))
            .background(p.primary))
        Box(Modifier.offset(x = (maxWidth - 26.dp) * fraction).size(26.dp)
            .graphicsLayer { scaleX = thumbScale; scaleY = thumbScale }
            .shadow(3.dp, CircleShape, clip = false)
            .clip(CircleShape).background(Color.White)
            .border(1.dp, p.dim.copy(.35f), CircleShape))
    }
}

@Composable private fun CustomColorSheet(a: MainActivity, initial: Int, close: () -> Unit) {
    var red by remember { mutableFloatStateOf(((initial shr 16) and 0xff) / 255f) }
    var green by remember { mutableFloatStateOf(((initial shr 8) and 0xff) / 255f) }
    var blue by remember { mutableFloatStateOf((initial and 0xff) / 255f) }
    val rgb = ((red * 255).toInt() shl 16) or ((green * 255).toInt() shl 8) or (blue * 255).toInt()
    ChoiceSheet("自定义颜色", close) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(CircleShape).background(Color(0xff000000 or rgb.toLong())))
            Spacer(Modifier.width(16.dp))
            Label("#%06X".format(rgb), 17, weight = FontWeight.SemiBold)
        }
        Gap(8)
        listOf("红" to red, "绿" to green, "蓝" to blue).forEachIndexed { index, (name, value) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(name, 15, modifier = Modifier.width(28.dp))
                Box(Modifier.weight(1f)) {
                    ValueSlider(value, name) {
                        when (index) { 0 -> red = it; 1 -> green = it; else -> blue = it }
                    }
                }
                Label("${(value * 255).toInt()}", 14, palette.dim, modifier = Modifier.width(40.dp), end = true)
            }
        }
        Gap(12)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Chip("取消") { close() }
            Chip("使用此颜色", true) {
                a.change(a.appearance.copy(accent = seedNames.size, customColor = rgb))
                close()
            }
        }
        Gap(8)
    }
}

@Composable internal fun ThemeEditor(a: MainActivity) {
    val look = a.appearance
    val p = palette
    // Every choice below writes through Appearance, so NativeTheme,
    // the dock and the tab transition consume it immediately.
    val colorStyle = look.colorStyle.ordinal
    val barFloating = if (look.barFloating) 0 else 1
    val tabAnimation = look.tabAnimation.ordinal
    val font = look.font.coerceIn(fontNames.indices)
    val followScale = look.followScale
    val textPercent = look.textPercent.coerceIn(80, 130)
    val customColor = look.customColor
    var editingColor by remember { mutableStateOf(false) }
    val customActive = look.accent == seedNames.size
    Column {
        Header(a, "主题")
        ScrollBody(top = 15, bottom = 56) {
            Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                PreviewPhone(p.dark, 91, 166)
                Column(Modifier.weight(1f)) {
                    Label(if (look.tone == Tone.AUTO) "系统默认" else look.tone.label, 21, weight = FontWeight.Bold)
                    Gap(12)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Chip(colorStyles[colorStyle])
                        Chip(barPlacements[barFloating])
                    }
                    Gap(7)
                    Chip(if (followScale) "跟随系统" else "字号 $textPercent%")
                }
            }
            Gap(20)
            Group {
                Column(Modifier.padding(18.dp)) {
                    Label("主题模式", 17, weight = FontWeight.SemiBold)
                    Gap(14)
                    Row {
                        Tone.entries.forEach { tone ->
                            val active = look.tone == tone
                            Column(Modifier.weight(1f).press({ a.change(look.copy(tone = tone)) }, scale = 0.96f)
                                .clip(RoundedCornerShape(14.dp))
                                .semantics { selected = active }, horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.height(99.dp).fillMaxWidth(.94f)
                                    .border(2.dp, if (active) p.primary else Color.Transparent, RoundedCornerShape(14.dp)),
                                    Alignment.Center) {
                                    PreviewPhone(tone == Tone.DARK, 52, 86, tone == Tone.AUTO)
                                    if (active) Box(Modifier.align(Alignment.BottomEnd).padding(5.dp)
                                        .background(p.primary, CircleShape).padding(2.dp)) { Mark(Glyph.CHECK, 15, onAccent(p)) }
                                }
                                Gap(6)
                                Label(tone.label, 14, if (active) p.primary else p.ink)
                            }
                        }
                    }
                }
            }
            Gap(16)
            Group {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                    Label("纯黑模式", 17, weight = FontWeight.SemiBold)
                    Gap(14)
                    Row {
                        listOf("标准", "纯黑").forEachIndexed { index, name ->
                            val active = (index == 1) == look.black
                            Column(Modifier.weight(1f).press({ a.change(look.copy(black = index == 1)) }, scale = 0.96f)
                                .clip(RoundedCornerShape(14.dp)).semantics { selected = active },
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.fillMaxWidth(.95f).height(99.dp).border(2.dp,
                                    if (active) p.primary else Color.Transparent, RoundedCornerShape(14.dp)),
                                    Alignment.Center) { PreviewPhone(true, 52, 86, black = index == 1) }
                                Gap(6)
                                Label(name, 14, if (active) p.primary else p.ink)
                            }
                        }
                    }
                    Hint("仅在深色模式下生效")
                }
            }
            Gap(16)
            Group {
                Column(Modifier.padding(18.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Label("主题色彩", 17, weight = FontWeight.SemiBold)
                        Label(if (customActive) "自定义" else seedNames.getOrElse(look.accent) { seedNames.first() }, 13, p.dim)
                    }
                    Gap(14)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        accents.forEachIndexed { index, color ->
                            Box(Modifier.weight(1f).padding(2.dp).aspectRatio(1f)
                                .press({ a.change(look.copy(accent = index)) }, scale = 0.86f)
                                .clip(CircleShape).background(color)
                                .semantics { contentDescription = seedNames[index]; selected = look.accent == index },
                                Alignment.Center) {
                                if (look.accent == index) Mark(Glyph.CHECK, 21, Color.White)
                            }
                        }
                        Box(Modifier.weight(1f).padding(2.dp).aspectRatio(1f)
                            .press({ editingColor = true }, scale = 0.86f)
                            .clip(CircleShape)
                            .background(Color(0xff000000 or customColor.toLong()))
                            .border(1.dp, p.dim.copy(.4f), CircleShape)
                            .semantics { contentDescription = "自定义颜色"; selected = customActive },
                            Alignment.Center) {
                            if (customActive) Mark(Glyph.CHECK, 21, Color.White)
                            else Mark(Glyph.PLUS, 18, Color.White)
                        }
                    }
                }
            }
            Gap(16)
            Group {
                Gap(8)
                OptionRow("配色风格", colorStyles, colorStyle) {
                    a.change(look.copy(colorStyle = ColorStyle.entries[it]))
                }
                Rule(16)
                OptionRow("底栏", barPlacements, barFloating) {
                    a.change(look.copy(barFloating = it == 0))
                }
                Rule(16)
                OptionRow("选项卡动画", tabAnimations, tabAnimation) {
                    a.change(look.copy(tabAnimation = TabAnimation.entries[it]))
                }
                Rule(16)
                SwitchRow("模糊效果", look.blur) { a.change(look.copy(blur = it)) }
                Rule(16)
                FormRow("顶栏样式", look.topBar.label, arrow = true) { a.open(Page.GLASS) }
                Rule(16)
                FormRow("底栏样式", look.bottomBar.label, arrow = true) { a.open(Page.GLASS) }
                Hint("玻璃只用于顶栏与底栏，卡片保持实色。")
                Rule(16)
                FormRow("填充列表图标", if (look.filled) "开" else "关") { a.change(look.copy(filled = !look.filled)) }
                Gap(10)
            }
            Gap(16)
            Group {
                OptionRow("字体", fontNames, font) {
                    a.change(look.copy(font = it))
                }
                Rule(16)
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Label("文本缩放", 16)
                        Label(if (followScale) "跟随系统" else "$textPercent%", 15, p.dim)
                    }
                    Gap(10)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("跟随系统", followScale) {
                            a.change(look.copy(followScale = true))
                        }
                        Chip("自定义", !followScale) {
                            a.change(look.copy(followScale = false))
                        }
                    }
                    if (!followScale) {
                        Gap(6)
                        ValueSlider((textPercent - 80) / 50f, "文本缩放") { fraction ->
                            val percent = 80 + (fraction * 50).toInt().coerceIn(0, 50)
                            if (percent != textPercent)
                                a.change(look.copy(textPercent = percent))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Label("80%", 13, p.dim)
                            Label("130%", 13, p.dim)
                        }
                    }
                    Gap(10)
                    // Font and scale come from NativeTheme now, so
                    // the preview renders exactly like the app text.
                    BasicText("预览 Preview 123",
                        style = TextStyle(color = p.ink,
                            fontFamily = LocalFontFamily.current, fontSize = 16.sp))
                }
            }
        }
    }
    if (editingColor) CustomColorSheet(a, customColor) { editingColor = false }
}

@Composable private fun PreviewPhone(dark: Boolean, width: Int, height: Int, split: Boolean = false, black: Boolean = false) {
    val color = palette.primary
    Canvas(Modifier.size(width.dp, height.dp).clip(RoundedCornerShape(18))) {
        val w = size.width
        val h = size.height
        val light = Color(0xffd3eaff)
        val night = if (black) Color.Black else Color(0xff172131)
        drawRect(if (dark) night else light)
        if (split) drawRect(night, topLeft = androidx.compose.ui.geometry.Offset(w / 2, 0f))
        fun block(x: Float, y: Float, dx: Float, dy: Float, fill: Color) {
            drawRoundRect(fill, androidx.compose.ui.geometry.Offset(x*w, y*h),
                androidx.compose.ui.geometry.Size(dx*w, dy*h), androidx.compose.ui.geometry.CornerRadius(.07f*w))
        }
        val face = if (dark) Color.White.copy(.15f) else Color.White.copy(.77f)
        block(.30f,.05f,.4f,.04f, color)
        block(.09f,.15f,.82f,.24f, color)
        block(.09f,.44f,.82f,.14f, face)
        block(.09f,.62f,.39f,.16f, face)
        block(.52f,.62f,.39f,.16f, face)
        block(.15f,.84f,.70f,.09f, face)
        block(.18f,.855f,.22f,.06f, color)
    }
}
