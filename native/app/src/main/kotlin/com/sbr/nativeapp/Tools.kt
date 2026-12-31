package com.sbr.nativeapp

import android.content.*
import android.os.PowerManager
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

@Composable internal fun Tools(a: MainActivity) {
    ScrollBody {
        Label("工具", 34, weight = FontWeight.Bold)
        Section("工具")
        Group {
            FormRow("Tailscale", icon = Glyph.LIST, tint = Tint.purple) { a.open(Page.TAILSCALE) }
            Rule()
            FormRow("WARP", icon = Glyph.PIN, tint = Tint.teal) { a.open(Page.WARP) }
            Rule()
            FormRow("诊断", icon = Glyph.INFO, tint = Tint.orange) { a.open(Page.DIAGNOSTICS) }
            Rule()
            FormRow("远程控制", icon = Glyph.MONITOR) { a.open(Page.REMOTE) }
            Rule()
            FormRow("备份与恢复", icon = Glyph.CLOUD, tint = Tint.green) { a.open(Page.BACKUP) }
        }
        Section("通用")
        Group {
            FormRow("主题", seedNames.getOrElse(a.appearance.accent) { seedNames.first() }, Glyph.PAINT, Tint.purple) {
                a.open(Page.THEME)
            }
            Rule()
            FormRow("设置", icon = Glyph.GEAR, tint = Tint.grey) { a.open(Page.SETTINGS) }
            Rule()
            FormRow("关于", "native.4", Glyph.INFO) { a.open(Page.ABOUT) }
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
    if (profile == null && page in listOf(Page.BACKUP, Page.WARP, Page.TAILSCALE)) {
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
        ScrollBody(top = if (page == Page.SETTINGS) 4 else 13) {
            when (page) {
                Page.ABOUT -> {
                    Section("RsBox")
                    Group {
                        FormRow("应用版本", "native.4")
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
                Page.SETTINGS -> {
                    val exempt = remember(revision) {
                        a.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(a.packageName)
                    }
                    Group { Description("服务模式", "VPN（运行时使用 TUN 入站）") }
                    Gap(16)
                    Group {
                        Description("忽略电池优化", if (exempt) "已豁免，息屏保活正常。"
                            else "未豁免，息屏可能被系统停止。点按前往系统设置允许。三星另需电池设为不受限制、关闭深度睡眠。",
                            if (exempt) "已豁免" else "未豁免") {
                            runCatching { a.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                                .onFailure { a.message("无法打开电池设置") }
                        }
                    }
                    Gap(16)
                    Group {
                        Description("动态通知", "控制前台服务通知的动态信息。", "暂未接入")
                        Rule(16)
                        Description("系统代理", "系统代理开关，修改后重启服务生效。", "暂未接入")
                        Rule(16)
                        Description("允许绕过 VPN", "允许应用通过 Android VPN bypass 机制绕过隧道。", "暂未接入")
                    }
                }
                Page.DIAGNOSTICS -> {
                    Section("STUN / NAT")
                    Group {
                        ReadOnlyField("STUN 服务器")
                        Rule(16)
                        ReadOnlyField("指定出站（留空为自动）")
                        listOf("外部地址", "延迟", "NAT 映射", "NAT 过滤").forEach { key ->
                            Rule(16)
                            FormRow(key, "—")
                        }
                        Rule(16)
                        FormRow("开始 STUN 测试", "暂未接入")
                    }
                    Section("路由匹配 / DNS 查询")
                    Group {
                        FormRow("目标（域名或 IP）")
                        Rule(16)
                        FormRow("路由匹配", "只读", arrow = true) { a.open(Page.RULES) }
                        Rule(16)
                        FormRow("DNS 查询", "只读", arrow = true) { a.open(Page.DNS) }
                    }
                }
                Page.REMOTE -> {
                    Group { Label("远程连接尚未实装。当前原生版不保存服务器地址和密钥，也不会连接远程服务器。", 14, palette.dim,
                        modifier = Modifier.padding(16.dp), lines = 4) }
                    Section("服务器")
                    Group { FormRow("暂无远程服务器") }
                    Section("添加服务器")
                    Group {
                        ReadOnlyField("名称")
                        Rule(16)
                        ReadOnlyField("地址（host:port 或 HTTP(S) URL）")
                        Rule(16)
                        ReadOnlyField("密钥（编辑时留空表示不修改）")
                        Rule(16)
                        FormRow("清除已保存的密钥", "不可用")
                        Rule(16)
                        FormRow("保存服务器", "暂未接入")
                    }
                }
                Page.BACKUP -> {
                    Section("当前配置")
                    Group {
                        Description(profile?.name.orEmpty(), "本地配置")
                        Rule(16)
                        Description("导出当前配置 JSON", "通过 Android 文件选择器选择保存位置", "暂未接入")
                        Rule(16)
                        Description("从文件恢复为新配置", "不会覆盖现有配置", action = a::browse)
                    }
                    Hint("导出的配置可能包含节点凭据，请妥善保管。恢复操作不会覆盖当前配置。")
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
        ScrollBody(top = 8, bottom = 32) {
            Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                PreviewPhone(p.dark, 91, 166)
                Column(Modifier.weight(1f)) {
                    Label("系统默认", 21, weight = FontWeight.Bold)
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
                FormRow("配色风格", "鲜明")
                Rule(16)
                FormRow("底栏", "悬浮")
                Rule(16)
                FormRow("选项卡动画", "滑动")
                Rule(16)
                var showGlass by remember { mutableStateOf(false) }
                FormRow("液态玻璃", look.glass.label, arrow = true) { showGlass = !showGlass }
                if (showGlass) Box(Modifier.padding(12.dp)) {
                    Segments(Glass.entries.map { it.label }, look.glass.ordinal) {
                        a.change(look.copy(glass = Glass.entries[it]))
                    }
                }
                if (look.glass == Glass.LENS && !p.refracts) Hint("此设备使用标准毛玻璃效果。真实折射需要 Android 13 或更高版本。")
                Rule(16)
                FormRow("填充列表图标", if (look.filled) "开" else "关") { a.change(look.copy(filled = !look.filled)) }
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
