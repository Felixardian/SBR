package com.sbr.nativeapp

import android.content.*
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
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
        ScrollBody(top = 0, bottom = 24) {
            IndexGroup(a, "工具", Page.TAILSCALE to Glyph.LAYERS, Page.WARP to Glyph.SHIELD,
                Page.DIAGNOSTICS to Glyph.ACTIVITY, Page.REMOTE to Glyph.MONITOR, Page.BACKUP to Glyph.CLOUD)
            Section("通用")
            Group {
                FormRow("主题", seedNames.getOrElse(a.appearance.accent) { seedNames.first() }, Glyph.PAINT) { a.open(Page.CUSTOM) }
                Rule()
                FormRow("设置", icon = Glyph.GEAR) { a.open(Page.SETTINGS) }
                Rule()
                FormRow("关于", "native.8", Glyph.INFO) { a.open(Page.ABOUT) }
            }
            IndexGroup(a, "网络工具", Page.IPERF to Glyph.TRAFFIC, Page.TERMINAL to Glyph.TERMINAL,
                Page.LATENCY to Glyph.ACTIVITY, Page.SPEED to Glyph.NET, Page.TRAFFIC to Glyph.TRAFFIC,
                Page.TRACE to Glyph.ROUTE, Page.TABLE to Glyph.LIST, Page.HTTP to Glyph.GLOBE,
                Page.DNS_TOOL to Glyph.DNS, Page.GEOSITE to Glyph.PIN)
            IndexGroup(a, "资源", Page.RESOURCES to Glyph.DOWNLOAD)
            IndexGroup(a, "信息", Page.LOGS to Glyph.DOC, Page.SYSTEM to Glyph.CHIP)
        }
    }
}

@Composable internal fun SettingsIndex(a: MainActivity) {
    Column {
        TitleBar("设置")
        ScrollBody(top = 8, bottom = 6) {
            IndexGroup(a, "隧道", Page.PER_APP to Glyph.APPS, Page.OVERRIDE to Glyph.LAYERS,
                Page.TUNNEL to Glyph.SHIELD, Page.BACKGROUND to Glyph.POWER)
            IndexGroup(a, "网络", Page.NETWORK_SETTINGS to Glyph.GLOBE)
            IndexGroup(a, "资源", Page.PROFILES to Glyph.DOC, Page.UPDATES to Glyph.REFRESH, Page.BACKUP to Glyph.CLOUD)
            IndexGroup(a, "外部", Page.NOTIFICATIONS to Glyph.BELL, Page.ACCESS to Glyph.MONITOR)
            IndexGroup(a, "外观", Page.CUSTOM to Glyph.PAINT, Page.THEME to Glyph.PAINT, Page.LANGUAGE to Glyph.GLOBE)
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
                        FormRow("应用版本", "native.8")
                        Rule(16)
                        Description("内核", "netlab-core · 1326c50")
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

@Composable internal fun ThemeEditor(a: MainActivity) {
    val look = a.appearance
    val p = palette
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
                        Chip("鲜明")
                        Chip("悬浮")
                    }
                    Gap(7)
                    Chip("跟随系统")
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
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                .clickable { a.change(look.copy(tone = tone)) }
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
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                .clickable { a.change(look.copy(black = index == 1)) }.semantics { selected = active },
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
                        Label(seedNames.getOrElse(look.accent) { seedNames.first() }, 13, p.dim)
                    }
                    Gap(14)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        accents.forEachIndexed { index, color ->
                            Box(Modifier.weight(1f).padding(2.dp).aspectRatio(1f).clip(CircleShape).background(color)
                                .clickable { a.change(look.copy(accent = index)) }
                                .semantics { contentDescription = seedNames[index]; selected = look.accent == index },
                                Alignment.Center) {
                                if (look.accent == index) Mark(Glyph.CHECK, 21, Color.White)
                            }
                        }
                    }
                }
            }
            Gap(16)
            Group {
                Gap(8)
                FormRow("配色风格", "鲜明")
                Rule(16)
                FormRow("底栏", "悬浮")
                Rule(16)
                FormRow("选项卡动画", "滑动")
                Rule(16)
                FormRow("液态玻璃", look.glass.label, arrow = true) { a.open(Page.GLASS) }
                if (look.glass == Glass.LENS && !p.refracts) Hint("当前设备使用标准毛玻璃，真实折射需要 Android 13 或更高版本。")
                Rule(16)
                FormRow("填充列表图标", if (look.filled) "开" else "关") { a.change(look.copy(filled = !look.filled)) }
                Gap(10)
            }
            Gap(16)
            Group {
                FormRow("字体", "系统默认")
                Rule(16)
                FormRow("文本缩放", "跟随系统")
                Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Chip("跟随系统", true)
                    Chip("自定义") { a.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }
                }
            }
        }
    }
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
