package com.sbr.nativeapp

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

@Composable private fun DescriptionRow(name: String, hint: String, value: String = "", min: Int = 72, top: Int? = null,
    action: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().press(action).heightIn(min = min.dp).padding(horizontal = 16.dp, vertical = if (min == 54) 3.dp else 10.dp),
        verticalAlignment = if (top == null) Alignment.CenterVertically else Alignment.Top) {
        Column(Modifier.weight(1f).padding(top = (top ?: 0).dp)) {
            Label(name, 16, weight = FontWeight.Medium)
            if (hint.isNotEmpty()) { Gap(4); Label(hint, 14, palette.dim, lines = 6) }
        }
        if (value.isNotEmpty()) Label(value, 14, palette.dim)
        if (action != null) Mark(Glyph.NEXT, 19, palette.dim)
    }
}

@Composable private fun DestinationCard(block: @Composable ColumnScope.() -> Unit) {
    Group { Column(Modifier.fillMaxWidth().padding(16.dp), content = block) }
    Gap(12)
}

@Composable internal fun Destination(a: MainActivity, page: Page) {
    val profile = a.profile
    var revision by remember { mutableIntStateOf(0) }
    var providers by remember { mutableStateOf<List<String>>(emptyList()) }
    var export by remember { mutableStateOf(false) }
    fun settings(intent: Intent) {
        runCatching { a.startActivity(intent) }.onFailure { a.message("无法打开系统设置") }
    }
    fun edit(to: Page) { a.open(if (profile == null) Page.PROFILES else to) }
    fun appSettings() = settings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))
    if (page == Page.RESOURCES) LaunchedEffect(profile, revision) {
        if (profile != null) try { providers = a.preview(profile.id).providers }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { a.message("读取代理集失败") }
    }
    Column {
        Header(a, page.title) {
            if (page == Page.TABLE || page == Page.RESOURCES) Pill(Glyph.REFRESH, "刷新") { revision++ }
            if (page == Page.OVERRIDE) Pill(Glyph.PLUS, "导入") { a.open(Page.PROFILES) }
        }
        ScrollBody(top = when (page) {
            Page.SYSTEM -> 13
            Page.THEME -> 30
            Page.TABLE, Page.MORE, Page.PER_APP, Page.LANGUAGE, Page.OVERRIDE -> 16
            Page.REMOTE -> 44
            Page.IPERF -> 8
            else -> 24
        }) {
            when (page) {
                Page.THEME -> Group {
                    Caption("外观", 16)
                    Tone.entries.forEachIndexed { i, tone ->
                        if (i > 0) Rule(16)
                        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp)
                            .clickable { a.change(a.appearance.copy(tone = tone)) }
                            .semantics { selected = tone == a.appearance.tone }
                            .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Label(tone.label, 16)
                                Label(listOf("跟随系统的外观设置", "始终使用浅色外观", "始终使用深色外观")[i], 14, palette.dim)
                            }
                            if (tone == a.appearance.tone) Mark(Glyph.CHECK)
                        }
                    }
                }
                Page.BACKGROUND -> {
                    Group { DescriptionRow("快捷磁贴", "在系统快捷设置中点按 RsBox VPN，连接当前配置或断开。", "添加") { a.addVpnTile() } }
                    Gap(12)
                    val exempt = a.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(a.packageName)
                    DestinationCard {
                        Box(Modifier.fillMaxWidth().height(76.dp), Alignment.Center) { Badge(Glyph.POWER) }
                        Label("电池优化", 18, weight = FontWeight.Medium)
                        Gap(20)
                        Label(if (exempt) "系统已允许 RsBox 忽略电池优化。" else "系统可能在待机时限制 RsBox，影响隧道在后台运行。", 14, palette.dim, lines = 3)
                        Gap(10)
                        Gap(6)
                        TextAction("打开电池设置") { settings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }
                    DestinationCard {
                        Label("自启动与后台活动", 18, weight = FontWeight.Medium)
                        Gap(10)
                        Label("设备系统  Android ${android.os.Build.VERSION.RELEASE}", 14, palette.dim)
                        Gap(12)
                        Label("在应用信息中检查后台运行和耗电限制。具体选项随系统而异。", 14, palette.dim, lines = 4)
                        Gap(12)
                        TextAction("打开系统设置", ::appSettings)
                    }
                }
                Page.PER_APP -> PerApp(a)
                Page.OVERRIDE -> {
                    DestinationCard {
                        Label("尚未安装覆写模块", 16)
                        Gap(24)
                        Label("当前内核使用 sing-box JSON，可在配置文件中编辑。", 14, palette.dim, lines = 3)
                        TextAction("编辑配置") { edit(Page.RAW) }
                    }
                }
                Page.TUNNEL -> {
                    Hint("隧道接口与路由由所选配置的 TUN 入站控制。")
                    Gap(18)
                    Group {
                        DescriptionRow("绕过隧道", "查看或修改 route_exclude_address 中的排除网段。", min = 120, top = 9) { edit(Page.INBOUNDS) }
                    }
                    Gap(12)
                    Group {
                        DescriptionRow("IPv6 隧道", "根据 TUN 地址族分配 IPv6 路由。默认入站包含 IPv4 和 IPv6。", min = 198, top = 16) { edit(Page.INBOUNDS) }
                    }
                    Gap(12)
                    Group {
                        DescriptionRow("兼容模式", "根据系统版本自动选择可用的路由方式。", "自动", min = 136, top = 29)
                        Rule(16)
                        DescriptionRow("回环路由", "在配置文件中查看 loopback_address。", min = 116) { edit(Page.RAW) }
                    }
                }
                Page.NETWORK_SETTINGS -> {
                    listOf("域名嗅探" to "在路由规则中使用 sniff 动作识别域名。",
                        "并发模式" to "在出站配置中设置并行连接策略。",
                        "混合网络" to "根据系统网络与出站策略选择接口。",
                        "中断连接" to "查看当前连接并管理活动会话。").forEachIndexed { i, (label, hint) ->
                        Group { DescriptionRow(label, hint, min = listOf(131, 115, 131, 92)[i], top = 0) {
                            if (i == 3) a.open(Page.NETWORK) else edit(if (i == 0) Page.ROUTES else Page.RAW)
                        } }
                        Gap(12)
                    }
                    Group { FormRow("连通性测试", icon = Glyph.ACTIVITY) { a.open(Page.DIAGNOSTICS) } }
                }
                Page.NOTIFICATIONS -> {
                    Group { DescriptionRow("应用通知", "打开系统设置以修改 RsBox 的通知权限。", min = 92, top = 0) {
                        settings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName))
                    } }
                    Gap(12)
                    DestinationCard {
                        Label("通知类型", 16)
                        DescriptionRow("网络变更", "网络发生变化时，核心自动更新默认接口。", min = 54)
                        DescriptionRow("网络质量", "可在应用中查看网络和 DNS 状态。", min = 62)
                        DescriptionRow("流量速率", "上下行速率显示在首页网络卡片。", min = 65)
                    }
                }
                Page.RESOURCES -> {
                    if (providers.isEmpty()) {
                        Box(Modifier.fillMaxWidth().height(360.dp), Alignment.BottomCenter) {
                            Label("暂无远程资源", 15, palette.dim)
                        }
                        Box(Modifier.fillMaxWidth(), Alignment.Center) {
                            TextAction("管理代理集") { edit(Page.PROVIDERS) }
                        }
                    } else Group {
                        providers.forEach { name ->
                            FormRow(name, "更新", Glyph.CLOUD) { a.command("refresh", name) { revision++ } }
                        }
                    }
                }
                Page.UPDATES -> {
                    Group { DescriptionRow("自动更新订阅", "本地 JSON 不保存来源链接。已配置的代理集可在连接后手动刷新。", "手动", min = 186, top = 0) { a.open(Page.RESOURCES) } }
                    Gap(12)
                    Group { DescriptionRow("更新 GeoIP", "随 RsBox 版本更新内置离线数据。", "内置", min = 126, top = 0) }
                    Gap(12)
                    Group { DescriptionRow("按延迟排序", "测速后按组内延迟从低到高查看，未响应的成员排在末尾。", "节点测速", min = 118, top = 0) { a.open(Page.LATENCY) } }
                }
                Page.BACKUP -> {
                    DavPanel(a)
                    DestinationCard {
                        Label("本地备份", 17)
                        Gap(12)
                        Label("通过 Android 文件选择器保存或恢复 sing-box JSON。文件可能包含节点凭据，请使用可信存储。", 14, palette.dim, lines = 5)
                        Gap(18)
                        DropdownField("配置文件", profile?.name ?: "未选择") { a.open(Page.PROFILES) }
                        Gap(18)
                        TextAction("导出当前配置") { export = true }
                    }
                    Group { DescriptionRow("恢复备份", "从文件创建新配置并校验，保留现有配置。", action = a::browse) }
                }
                Page.MORE -> DestinationCard {
                    Label("维护", 16)
                    Gap(12)
                    TextAction("清理地图缓存") { Earth.clear(); a.message("地图缓存已清理") }
                    TextAction("恢复默认卡片") { a.arrange(Tile.restore(null)); a.message("已恢复默认卡片") }
                    TextAction("恢复外观设置") { a.change(Appearance()) }
                    Hint("这些操作只影响本地显示，不会删除配置文件。")
                }
                Page.ACCESS -> Group { DescriptionRow("外部访问", "在入站列表中检查监听地址、端口及访问范围。") { edit(Page.INBOUNDS) } }
                Page.LANGUAGE -> DestinationCard {
                    Label("应用语言", 17)
                    Gap(12)
                    Label("当前语言  简体中文", 15, palette.dim)
                    Gap(16)
                    Label("RsBox 当前使用简体中文界面。设备语言可在系统设置中调整。", 14, palette.dim, lines = 3)
                    TextAction("打开系统语言设置") { settings(Intent(Settings.ACTION_LOCALE_SETTINGS)) }
                }
                Page.TABLE -> Routes(a, revision)
                Page.DIAGNOSTICS, Page.QUALITY -> {
                    Group {
                        DescriptionRow("网络", a.state.network.ifEmpty { "无运行中的隧道" }) { a.open(Page.NETWORK) }
                        Rule(16)
                        DescriptionRow("DNS", a.state.dnsMs.takeIf { it >= 0 }?.let { "$it ms" } ?: "等待查询") { a.open(Page.DNS) }
                        Rule(16)
                        DescriptionRow("路由表", "查看系统当前网络的路由条目。") { a.open(Page.TABLE) }
                    }
                }
                Page.REMOTE -> DestinationCard {
                    Label("远程控制", 18)
                    Gap(12)
                    Label("当前版本仅连接本机内核，未启用远程控制。不会保存服务器凭据。", 14, palette.dim, lines = 4)
                    Gap(26)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.weight(2f)) { ReadOnly("主机") }
                        Box(Modifier.weight(1f)) { ReadOnly("端口") }
                    }
                    Gap(12)
                    ReadOnly("密钥")
                    Gap(24)
                    Label("本机服务", 16)
                    Hint(if (a.ready) "内核服务已就绪" else "内核正在启动")
                }
                Page.IPERF -> DestinationCard {
                    Label("TCP 吞吐量测试", 16)
                    Hint("未集成 iPerf3 引擎。")
                    Gap(7)
                    listOf("服务器地址", "端口  5201", "时长（秒）  10", "并行连接  1").forEach { ReadOnly(it); Gap(12) }
                    FormRow("下载方向", "下载")
                    FormRow("持续运行", "关闭")
                    FormRow("本地服务器", "关闭")
                }
                Page.GEOSITE -> {
                    var query by remember { mutableStateOf("") }
                    var sets by remember(profile) { mutableStateOf(emptyList<EntryLabel>()) }
                    LaunchedEffect(profile) {
                        if (profile != null) try {
                            val text = a.profileJson(profile.id)
                            sets = withContext(Dispatchers.Default) { Document.entries(JSONObject(text), Page.SETS) }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { a.message("规则集读取失败") }
                    }
                    Search(query, "搜索 GeoSite") { query = it }
                    Gap(18)
                    val results = sets.filter { it.title.contains(query, true) }
                    if (results.isEmpty()) Group {
                        DescriptionRow("本地规则集", "没有匹配的规则集。此处仅列出配置中的规则集。") { edit(Page.SETS) }
                    }
                    results.forEach { row -> FormRow(row.title, row.subtitle, arrow = true) { a.edit(row.ref) } }
                }
                Page.SYSTEM -> {
                    val manager = a.getSystemService(ConnectivityManager::class.java)
                    val caps = manager.getNetworkCapabilities(manager.activeNetwork)
                    val network = when {
                        caps == null -> "—"
                        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动网络"
                        else -> "其他网络"
                    }
                    val link = manager.getLinkProperties(manager.activeNetwork)
                    val addresses = link?.linkAddresses.orEmpty()
                    val memory = android.app.ActivityManager.MemoryInfo()
                    a.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(memory)
                    DestinationCard {
                        Label("当前设备", 15, weight = FontWeight.Medium)
                        Gap(6)
                        InfoLine("网络类型", network)
                        InfoLine("网络接口", link?.interfaceName ?: "—")
                        InfoLine("IPv4", "${addresses.count { it.address is java.net.Inet4Address }} 个地址")
                        InfoLine("IPv6", "${addresses.count { it.address is java.net.Inet6Address }} 个地址", 50)
                        InfoLine("前缀长度", addresses.map { "/${it.prefixLength}" }.distinct().joinToString().ifBlank { "—" })
                        InfoLine("设备", android.os.Build.MODEL, 50)
                        InfoLine("系统版本", android.os.Build.VERSION.RELEASE)
                        InfoLine("内存", amount(memory.totalMem - memory.availMem) + " / " + amount(memory.totalMem))
                        InfoLine("RsBox 进程内存", amount(a.memory.pss)) { a.open(Page.MEMORY) }
                    }
                    DestinationCard {
                        Label("软件", 15, weight = FontWeight.Medium)
                        Gap(6)
                        InfoLine("应用版本", "native.7")
                        InfoLine("构建版本", "5")
                        InfoLine("应用包名", a.packageName)
                        InfoLine("Android SDK", android.os.Build.VERSION.SDK_INT.toString())
                        InfoLine("内核版本", "1326c50")
                    }
                }
                Page.SPEED -> Group { DescriptionRow("速度测试", "没有集成第三方测速服务。运行隧道时可从流量统计查看速率。") { a.open(Page.TRAFFIC) } }
                Page.TRACE -> Group { DescriptionRow("路由追踪", "暂不支持逐跳探测，可查看系统路由表。") { a.open(Page.TABLE) } }
                Page.HTTP -> Group { DescriptionRow("HTTP 检查", "暂不支持抓取报文，可查看当前连接。") { a.open(Page.NETWORK) } }
                Page.TERMINAL -> Group { DescriptionRow("终端", "未提供命令执行功能，可查看内核运行事件。") { a.open(Page.LOGS) } }
                else -> Unit
            }
        }
    }
    if (export) Confirm("备份配置", "确认将完整 JSON 保存到所选位置？", { export = false }) {
        export = false
        a.exportProfile()
    }
}

@Composable private fun InfoLine(label: String, value: String, height: Int = 30, click: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = height.dp).press(click),
        verticalAlignment = Alignment.Top) {
        Label(label, 14, modifier = Modifier.weight(1f).padding(top = 5.dp))
        Label(value, 14, if (click == null) palette.dim else palette.primary,
            modifier = Modifier.weight(1.15f).padding(top = 5.dp), end = true, lines = 2)
    }
}

@Composable private fun ReadOnly(name: String) {
    Box(Modifier.fillMaxWidth().height(56.dp).border(1.dp, palette.dim.copy(.4f), RoundedCornerShape(12.dp))
        .padding(horizontal = 14.dp).semantics { disabled() }, Alignment.CenterStart) { Label(name, 16, palette.dim) }
}

@Composable private fun Routes(a: MainActivity, revision: Int) {
    val routes = remember(revision) {
        val cm = a.getSystemService(ConnectivityManager::class.java)
        cm.getLinkProperties(cm.activeNetwork)?.routes.orEmpty().map { it.destination }
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val v4 = routes.filter { it.address is java.net.Inet4Address }
    val v6 = routes - v4.toSet()
    DestinationCard {
        Label("活动网络路由", 17)
        Gap(12)
        Label("${v4.size} 条 IPv4 路由 · ${v6.size} 条 IPv6 路由", 14, palette.dim)
        Gap(18)
        Segments(listOf("IPv4", "IPv6"), tab) { tab = it }
    }
    Section(if (tab == 0) "IPv4 路由" else "IPv6 路由")
    Group {
        val list = if (tab == 0) v4 else v6
        if (list.isEmpty()) FormRow("暂无路由")
        list.forEach { FormRow(it.toString()) }
    }
}

@Composable private fun PerApp(a: MainActivity) {
    val profile = a.profile
    var mode by remember(profile) { mutableIntStateOf(0) }
    var packages by remember(profile) { mutableStateOf("") }
    var ready by remember(profile) { mutableStateOf(false) }
    LaunchedEffect(profile) {
        if (profile != null) try {
            val raw = a.profileJson(profile.id)
            val tun = withContext(Dispatchers.Default) {
                JSONObject(raw).optJSONArray("inbounds").objects().firstOrNull { it.optString("type") == "tun" }
            }
            val include = tun?.strings("include_package").orEmpty()
            val exclude = tun?.strings("exclude_package").orEmpty()
            mode = if (include.isNotEmpty()) 1 else if (exclude.isNotEmpty()) 2 else 0
            packages = (include + exclude).joinToString(", ")
            ready = true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { a.message("配置读取失败") }
    }
    DestinationCard {
        Label("路由模式", 14, palette.dim)
        Gap(8)
        Segments(listOf("全部应用", "仅所选", "排除所选"), mode) { mode = it }
        Gap(10)
        Label(listOf("所有应用都通过隧道。", "只有以下应用通过隧道。", "以下应用不经过隧道。")[mode], 14, palette.dim)
        if (mode != 0) { Gap(12); Field(packages, "应用包名，用逗号分隔") { packages = it } }
        TextAction(if (profile == null) "选择配置" else "保存") {
            if (profile == null) a.open(Page.PROFILES)
            else if (ready) {
                val selected = mode
                val names = packages.split(',').map { it.trim() }.filter(String::isNotEmpty).distinct()
                if (selected != 0 && names.isEmpty()) a.message("请填写应用包名")
                else a.saveProfile(profile, done = { if (it && a.page == Page.PER_APP) a.pop() }) { raw ->
                    val root = strictObject(raw)
                    val inputs = root.optJSONArray("inbounds") ?: JSONArray().also { root.put("inbounds", it) }
                    val tun = inputs.objects().firstOrNull { it.optString("type") == "tun" }
                        ?: JSONObject().put("type", "tun").also { inputs.put(it) }
                    tun.remove("include_package")
                    tun.remove("exclude_package")
                    if (selected != 0) tun.put(if (selected == 1) "include_package" else "exclude_package", JSONArray(names))
                    root.toString(2)
                }
            }
        }
    }
}
