package io.nekohasekai.sfa.compose

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Import
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.backend.connections.ConnectionsViewModel
import io.nekohasekai.sfa.backend.log.LogViewModel
import io.nekohasekai.sfa.backend.tools.STUNTestViewModel
import io.nekohasekai.sfa.backend.tools.TailscaleStatusViewModel
import io.nekohasekai.sfa.bg.BoxService
import io.nekohasekai.sfa.bg.TrafficGroup
import io.nekohasekai.sfa.bg.TrafficPeriod
import io.nekohasekai.sfa.bg.TrafficStore
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.RemoteServer
import io.nekohasekai.sfa.database.RemoteServerManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.flutter.BoxWarp
import io.nekohasekai.sfa.flutter.BoxWarpProfiles
import io.nekohasekai.sfa.utils.RemoteControlManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

internal data class ProviderInfo(
    val tag: String, val nodeCount: Int = -1, val upload: Long = 0, val download: Long = 0,
    val total: Long = 0, val expire: Long = 0, val updatedAt: Long = 0,
    val canUpdate: Boolean = false, val hasInfo: Boolean = false,
)

internal fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble(); var unit = 0
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
    return if (unit == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", value, units[unit])
}

internal fun formatExpire(epochSeconds: Long): String =
    if (epochSeconds <= 0) "" else SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(epochSeconds * 1000))

@Composable
internal fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    // Miuix TabRowWithContour as Stash segmented control.
    top.yukonga.miuix.kmp.basic.TabRowWithContour(
        tabs = options, selectedTabIndex = selected, onTabSelected = onSelect,
        modifier = Modifier.fillMaxWidth(), cornerRadius = 10.dp,
    )
}

// ---------- general / DNS ----------
/** Outbound tags a reference field may point at: groups, nodes,
 *  endpoints (tailscale/wireguard) and the built-ins. */
private fun outboundRefOptions(config: ConfigInfo): List<String> {
    val endpoints = config.root.optJSONArray("endpoints").toObjects()
        .map { it.optString("tag") }
    return (config.groups.map { it.optString("tag") } +
        config.nodes.map { it.optString("tag") } + endpoints +
        listOf("direct", "block")).filter { it.isNotEmpty() }.distinct()
}

private fun dnsRefOptions(config: ConfigInfo, excludeTag: String? = null): List<String> =
    config.dnsServers.map { it.optString("tag") }
        .filter { it.isNotEmpty() && it != excludeTag }.distinct()

@Composable
internal fun GeneralPage(config: ConfigInfo, onBack: () -> Unit, onSave: (JSONObject) -> Unit) {
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    val scope = rememberCoroutineScope()
    // Kernel mode names are Rule/Global/Direct; lowercase values written
    // by older versions were silently ignored by the core.
    val specs = listOf(
        FieldSpec("log.level", "日志级别", FieldKind.ENUM, listOf("panic", "fatal", "error", "warn", "info", "debug", "trace")),
        FieldSpec("log.timestamp", "日志时间戳", FieldKind.BOOL),
        FieldSpec("route.final", "最终出站", FieldKind.ENUM, outboundRefOptions(config)),
        FieldSpec("route.auto_detect_interface", "自动检测接口", FieldKind.BOOL),
        FieldSpec("route.default_domain_resolver", "默认域名解析器", FieldKind.ENUM, dnsRefOptions(config)),
        FieldSpec("experimental.clash_api.default_mode", "默认模式", FieldKind.ENUM, capsuleClashModes(config.root)),
        FieldSpec("experimental.cache_file.enabled", "缓存文件", FieldKind.BOOL),
        FieldSpec("experimental.cache_file.store_fakeip", "保存 FakeIP", FieldKind.BOOL),
        FieldSpec("experimental.cache_file.store_rdrc", "保存 RDRC", FieldKind.BOOL),
    )
    // Raw object-form resolver, restored verbatim if unchanged.
    val rawResolver = remember {
        config.root.optJSONObject("route")?.opt("default_domain_resolver")
            ?.takeIf { it is JSONObject }
    }
    LaunchedEffect(Unit) {
        loadFields(config.root, specs, values, bools, headers)

    }
    FormScaffold("通用", onBack, onDone = {
        val base = config
        val snapshotValues = values.toMap(); val snapshotBools = bools.toMap()
        val snapshotHeaders = headers.toMap()
        AppScope.scope.launch(Dispatchers.Default) {
            val root = base.root.deepCopy()
            applyFields(root, specs, snapshotValues, snapshotBools, snapshotHeaders)
            if (rawResolver != null &&
                snapshotValues["route.default_domain_resolver"] == rawResolver.toString()
            ) {
                root.optJSONObject("route")?.put("default_domain_resolver", rawResolver)
            }
            // "Rule" is the kernel default and always valid; any other
            // default_mode must be defined by a clash_mode rule. Never
            // inject rules the user did not write.
            val mode = root.optJSONObject("experimental")?.optJSONObject("clash_api")
                ?.optString("default_mode").orEmpty()
            if (mode.isNotEmpty() && mode != "Rule" && mode !in clashModeValues(root)) {
                withContext(Dispatchers.Main) {
                    Snack.show("配置无 clash_mode=$mode 规则，默认模式不会生效，未保存")
                }
                return@launch
            }
            withContext(Dispatchers.Main) { onSave(root) }
        }
    }) {
        GroupTitle("通用")
        StashCard { FieldRows(specs, values, bools, headers) }
        GroupNote("Rule 为内核默认模式始终可选；其余模式来自配置 clash_mode 规则，不会自动注入规则；保存后重启服务生效。")
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun DnsPage(config: ConfigInfo, onBack: () -> Unit, onSave: (JSONObject) -> Unit, onEditServer: (Int?) -> Unit, onOpenRules: () -> Unit = {},
    onSaveQuiet: (JSONObject) -> Unit = onSave) {
    val swipeState = rememberSwipeDeleteState()
    val scope = rememberCoroutineScope()
    val dns = config.root.optJSONObject("dns") ?: JSONObject()
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    val specs = listOf(
        FieldSpec("final", "最终服务器", FieldKind.ENUM, dnsRefOptions(config)),
        FieldSpec("strategy", "解析策略", FieldKind.ENUM, listOf("prefer_ipv4", "prefer_ipv6", "ipv4_only", "ipv6_only")),
        FieldSpec("disable_cache", "禁用缓存", FieldKind.BOOL),
        FieldSpec("disable_expire", "禁用过期", FieldKind.BOOL),
        FieldSpec("independent_cache", "独立缓存", FieldKind.BOOL),
        FieldSpec("reverse_mapping", "反向映射", FieldKind.BOOL),
        FieldSpec("client_subnet", "客户端子网"),
    )
    LaunchedEffect(Unit) { loadFields(dns, specs, values, bools, headers) }
    ListScaffold("DNS", onBack, onAdd = { onEditServer(null) }) {
        GroupTitle("服务器")
        StashCard {
            if (config.dnsServers.isEmpty()) FormRow("暂无服务器，点右上 ＋ 添加", "")
            config.dnsServers.forEachIndexed { index, server ->
                if (index > 0) Hairline()
                SwipeDeleteRow(swipeState, key = index, onDelete = {
                    // Raw index: filtered position shifts when the raw
                    // array holds non-object entries. Undo keeps the
                    // pre-delete root by reference (mutations copy).
                    val snapshot = config.root
                    val base = config
                    val rawIndex = config.dnsServersRaw.getOrNull(index)
                    if (rawIndex == null) {
                        Snack.show("条目已变化，请刷新后重试")
                    } else {
                        AppScope.scope.launch(Dispatchers.Default) {
                            val root = base.root.deepCopy()
                            root.optJSONObject("dns")?.optJSONArray("servers")?.remove(rawIndex)
                            withContext(Dispatchers.Main) { onSaveQuiet(root) }
                        }
                        Snack.showUndo("已删除") { onSaveQuiet(snapshot); Snack.show("已恢复") }
                    }
                }) {
                    Row(Modifier.fillMaxWidth().clickable { onEditServer(index) }
                        .padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(server.optString("tag"), fontSize = 16.sp, color = StashColors.text)
                            Text(listOf(server.optString("type"), server.optString("server")).filter { it.isNotEmpty() }.joinToString(" · "),
                                fontSize = 13.sp, color = StashColors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(" ›", color = Color(0xFFC7C7CC), fontSize = 18.sp)
                    }
                }
            }
        }
        GroupTitle("规则")
        StashCard {
            FormRow("DNS 规则", "${config.dnsRules.size} 条") { onOpenRules() }
        }
        GroupNote("按域名、查询类型、网络等条件选择 DNS 服务器。")
        GroupTitle("选项")
        StashCard { FieldRows(specs, values, bools, headers) }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(StashColors.blue)
            .clickable {
                val base = config
                val snapshotValues = values.toMap(); val snapshotBools = bools.toMap()
                val snapshotHeaders = headers.toMap()
                AppScope.scope.launch(Dispatchers.Default) {
                    val root = base.root.deepCopy()
                    applyFields(root.ensureObject("dns"), specs, snapshotValues, snapshotBools, snapshotHeaders)
                    withContext(Dispatchers.Main) { onSave(root) }
                }
            }.padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
            Text("保存 DNS 选项", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun DnsServerForm(config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit) {
    val existing = index?.let { config.dnsServers.getOrNull(it) }
    var type by remember { mutableStateOf(existing?.optString("type")?.ifEmpty { "https" } ?: "https") }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    val specs = listOf(
        FieldSpec("server", "服务器地址", placeholder = "如 8.8.8.8 / dns.google"),
        FieldSpec("server_port", "端口", FieldKind.NUMBER),
        FieldSpec("path", "路径（DoH）", placeholder = "/dns-query"),
        FieldSpec("tls.server_name", "TLS SNI"),
        FieldSpec("tls.insecure", "跳过证书验证", FieldKind.BOOL),
        FieldSpec("detour", "前置代理", FieldKind.ENUM, outboundRefOptions(config)),
        FieldSpec("domain_resolver", "域名解析器", FieldKind.ENUM,
            dnsRefOptions(config, excludeTag = existing?.optString("tag"))),
        FieldSpec("strategy", "解析策略", FieldKind.ENUM, listOf("prefer_ipv4", "prefer_ipv6", "ipv4_only", "ipv6_only")),
        FieldSpec("client_subnet", "客户端子网"),
    )
    val rawResolver = remember {
        existing?.opt("domain_resolver")?.takeIf { it is JSONObject }
    }
    LaunchedEffect(Unit) {
        values["tag"] = existing?.optString("tag") ?: ""
        loadFields(existing ?: JSONObject(), specs, values, bools, headers)
    }
    val scope = rememberCoroutineScope()
    FormScaffold(if (existing == null) "新建 DNS 服务器" else "编辑 DNS 服务器", onClose, onDone = {
        val base = config; val existingSnapshot = existing; val typeSnapshot = type
        val snapshotValues = values.toMap(); val snapshotBools = bools.toMap()
        val snapshotHeaders = headers.toMap()
        // Filtered index -> raw array index for the replacement.
        val rawIndex = index?.let { config.dnsServersRaw.getOrNull(it) }
        AppScope.scope.launch(Dispatchers.Default) {
            val root = base.root.deepCopy()
            val servers = root.ensureObject("dns").ensureArray("servers")
            val server = existingSnapshot?.deepCopy() ?: JSONObject()
            server.put("type", typeSnapshot); server.put("tag", snapshotValues["tag"].orEmpty().trim())
            applyFields(server, specs, snapshotValues, snapshotBools, snapshotHeaders)
            if (rawResolver != null &&
                snapshotValues["domain_resolver"] == rawResolver.toString()
            ) {
                server.put("domain_resolver", rawResolver)
            }
            if (typeSnapshot in setOf("local", "dhcp", "mdns", "fakeip")) {
                listOf("server", "server_port", "path", "tls").forEach { server.remove(it) }
            }
            if (existingSnapshot == null || rawIndex == null) servers.put(server)
            else servers.put(rawIndex, server)
            withContext(Dispatchers.Main) { onSave(root) }
        }
    }) {
        GroupTitle("服务器")
        StashCard {
            val dnsTypes = listOf("local", "udp", "tcp", "tls", "https", "quic", "h3", "dhcp", "mdns", "fakeip")
            DropdownRow("类型", dnsTypes, dnsTypes.indexOf(type).coerceAtLeast(0)) { type = dnsTypes[it] }
            Hairline()
            FieldRows(listOf(FieldSpec("tag", "名称", placeholder = "必填")), values, bools, headers)
            Hairline()
            FieldRows(specs, values, bools, headers)
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- node import ----------
@Composable
internal fun NodeImportPage(
    config: ConfigInfo, initial: String, onBack: () -> Unit,
    onScan: () -> Unit, onSave: (JSONObject) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember(initial) { mutableStateOf(initial) }
    var preview by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var skipped by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    fun parse() {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { JSONObject(Libbox.parseUINodes(text.trim()).value) }
            }.onSuccess { parsed ->
                val nodes = parsed.optJSONArray("nodes").toObjects()
                preview = nodes.map { it.optString("tag") to it.optString("type") }
                skipped = parsed.optJSONArray("skipped")?.length() ?: 0
                error = if (nodes.isEmpty()) "没有解析到节点" else ""
            }.onFailure { error = it.message ?: "解析失败"; preview = emptyList() }
        }
    }
    LaunchedEffect(initial) { if (initial.isNotBlank()) parse() }
    ListScaffold("导入节点", onBack) {
        GroupTitle("链接 / 订阅内容")
        StashCard {
            Column(Modifier.padding(16.dp)) {
                StashTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().height(140.dp),
                    label = "粘贴 vmess:// vless:// trojan:// ss:// 等链接，或 Base64 订阅")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Capsule("解析预览") { parse() }
                    Capsule("扫码导入") { onScan() }
                    Capsule("粘贴") {
                        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                        text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                            ?.getItemAt(0)?.coerceToText(context)?.toString() ?: ""
                        if (text.isNotBlank()) parse()
                    }
                }
                if (error.isNotEmpty()) Text(error, color = StashColors.red, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 8.dp))
            }
        }
        if (preview.isNotEmpty()) {
            GroupTitle("预览（${preview.size} 个节点${if (skipped > 0) "，跳过 $skipped" else ""}）")
            StashCard {
                preview.forEachIndexed { index, (tag, type) ->
                    if (index > 0) Hairline()
                    FormRow(tag, type)
                }
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(StashColors.blue)
                .clickable {
                    AppScope.scope.launch {
                        runCatchingNotCancelled {
                            withContext(Dispatchers.IO) {
                                val parsed = JSONObject(Libbox.parseUINodes(text.trim()).value)
                                val nodes = parsed.optJSONArray("nodes") ?: JSONArray()
                                JSONObject(Libbox.addUIConfigNodes(config.root.toString(), nodes.toString(), false).config)
                            }
                        }.onSuccess { onSave(it) }
                            .onFailure { Snack.show(it.message ?: "导入失败") }
                    }
                }.padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
                Text("导入到当前配置", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- traffic ----------
private data class TrafficRankRow(
    val name: String, val up: Long, val down: Long, val requests: Long,
    val isUnknownHistory: Boolean = false,
) {
    val total: Long get() = up + down
}

private data class TrafficAppInfo(val label: String, val icon: ImageBitmap?)

/** APP tab only: fold every unknown/blank-name row (historical rows with
 *  no app dimension) into one summed row, then re-sort so the merged
 *  row lands at its true rank before max/take(100) are computed. */
private fun mergeUnknownAppRows(rows: List<TrafficRankRow>): List<TrafficRankRow> {
    val (unknown, known) = rows.partition {
        it.name.isBlank() || it.name.equals("unknown", ignoreCase = true)
    }
    if (unknown.isEmpty()) return rows.sortedByDescending { it.total }
    val merged = TrafficRankRow(
        name = "unknown",
        up = unknown.sumOf { it.up },
        down = unknown.sumOf { it.down },
        requests = unknown.sumOf { it.requests },
        isUnknownHistory = true,
    )
    return (known + merged).sortedByDescending { it.total }
}

/** Resolve one package to its display label + icon. Label and icon are
 *  looked up independently so one failing does not lose the other;
 *  an uninstalled/unknown package keeps its package name, no icon. */
private fun loadTrafficAppInfo(pm: PackageManager, packageName: String): TrafficAppInfo {
    val label = runCatching {
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: packageName
    val icon = runCatching {
        val drawable = pm.getApplicationIcon(packageName).mutate()
        // 144px covers the 36dp slot up to xxxhdpi; drawing through a
        // canvas handles BitmapDrawable and AdaptiveIconDrawable alike.
        val bitmap = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, bitmap.width, bitmap.height)
        drawable.draw(AndroidCanvas(bitmap))
        bitmap.asImageBitmap()
    }.getOrNull()
    return TrafficAppInfo(label, icon)
}

@Composable
internal fun TrafficPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var period by remember { mutableIntStateOf(0) }
    var rankTab by remember { mutableIntStateOf(0) }
    var stats by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var error by remember { mutableStateOf("") }
    // APP ranking: package name -> label/icon, resolved once per package
    // on IO and cached for the page's lifetime (period switches reuse it),
    // never queried from row composition.
    var appInfo by remember { mutableStateOf<Map<String, TrafficAppInfo>>(emptyMap()) }
    val appPackages = remember(stats) {
        @Suppress("UNCHECKED_CAST")
        val rankings = stats?.get("rankings") as? Map<String, List<Map<String, Any?>>> ?: emptyMap()
        (rankings["APP"] ?: emptyList())
            .mapNotNull { it["name"]?.toString()?.trim() }
            .filter { it.isNotEmpty() && !it.equals("unknown", ignoreCase = true) }
            .distinct()
    }
    LaunchedEffect(appPackages) {
        val missing = appPackages.filter { it !in appInfo }
        if (missing.isEmpty()) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            missing.associateWith { loadTrafficAppInfo(context.packageManager, it) }
        }
        appInfo = appInfo + loaded
    }
    LaunchedEffect(period) {
        runCatching {
            withContext(Dispatchers.IO) {
                TrafficStore(context).use { store ->
                    store.stats(
                        listOf(TrafficPeriod.TODAY, TrafficPeriod.WEEK, TrafficPeriod.MONTH)[period],
                        TrafficGroup.HOST,
                        System.currentTimeMillis(),
                    )
                }
            }
        }.onSuccess { stats = it; error = "" }
            .onFailure { error = "流量统计暂时不可用，请稍后再试" }
    }
    ListScaffold("流量统计", onBack) {
        Spacer(Modifier.height(12.dp))
        Segmented(listOf("日", "周", "月"), period) { period = it }
        val data = stats
        if (error.isNotEmpty()) {
            GroupTitle("提示"); StashCard { FormRow(error, "") }
        } else if (data == null) {
            GroupTitle("加载中"); StashCard { FormRow("正在读取…", "") }
        } else {
            val totalUp = data["totalUp"] as? Long ?: 0L
            val totalDown = data["totalDown"] as? Long ?: 0L
            val proxy = (data["proxyUp"] as? Long ?: 0) + (data["proxyDown"] as? Long ?: 0)
            val direct = (data["directUp"] as? Long ?: 0) + (data["directDown"] as? Long ?: 0)
            val total = totalUp + totalDown
            GroupTitle("总览")
            StashCard {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(110.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.fillMaxSize()) {
                            val stroke = 14.dp.toPx()
                            drawArc(Color(0xFF34C759), -90f, 360f, false,
                                topLeft = Offset(stroke / 2, stroke / 2),
                                size = Size(size.width - stroke, size.height - stroke),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                            if (total > 0) drawArc(Color(0xFF0A84FF), -90f,
                                360f * proxy.toFloat() / total.toFloat(), false,
                                topLeft = Offset(stroke / 2, stroke / 2),
                                size = Size(size.width - stroke, size.height - stroke),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(formatBytes(total), fontSize = 17.sp, fontWeight = FontWeight.Bold,
                                color = StashColors.text)
                            Text("总流量", fontSize = 12.sp, color = StashColors.secondary)
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        FormRow("↑ 上传", formatBytes(totalUp))
                        Hairline(); FormRow("↓ 下载", formatBytes(totalDown))
                        Hairline()
                        FormRow("代理占比", if (total > 0) "${proxy * 100 / total}%" else "0%")
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StashCard(Modifier.weight(1f)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("代理", fontSize = 14.sp, color = Color(0xFF0A84FF))
                        Text(formatBytes(proxy), fontSize = 20.sp, fontWeight = FontWeight.Bold,
                            color = StashColors.text)
                        Text("↑ ${formatBytes(data["proxyUp"] as? Long ?: 0)} · ↓ ${formatBytes(data["proxyDown"] as? Long ?: 0)}",
                            fontSize = 12.sp, color = StashColors.secondary)
                    }
                }
                StashCard(Modifier.weight(1f)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("直连", fontSize = 14.sp, color = Color(0xFF34C759))
                        Text(formatBytes(direct), fontSize = 20.sp, fontWeight = FontWeight.Bold,
                            color = StashColors.text)
                        Text("↑ ${formatBytes(data["directUp"] as? Long ?: 0)} · ↓ ${formatBytes(data["directDown"] as? Long ?: 0)}",
                            fontSize = 12.sp, color = StashColors.secondary)
                    }
                }
            }
            @Suppress("UNCHECKED_CAST")
            val buckets = data["buckets"] as? List<Map<String, Any?>> ?: emptyList()
            if (buckets.isNotEmpty()) {
                GroupTitle(when (period) { 0 -> "时段（蓝=代理，绿=直连）"; 1 -> "近 7 天"; else -> "本月每日" })
                StashCard {
                    Column(Modifier.padding(16.dp)) {
                        val maxValue = buckets.maxOfOrNull {
                            ((it["proxy"] as? Long ?: 0) + (it["direct"] as? Long ?: 0)).toFloat()
                        }?.coerceAtLeast(1f) ?: 1f
                        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
                            val slot = size.width / buckets.size.coerceAtLeast(1)
                            val barWidth = (slot * 0.62f).coerceAtLeast(2f)
                            buckets.forEachIndexed { index, bucket ->
                                val proxyV = (bucket["proxy"] as? Long ?: 0).toFloat()
                                val directV = (bucket["direct"] as? Long ?: 0).toFloat()
                                val x = index * slot + (slot - barWidth) / 2
                                val proxyHeight = proxyV / maxValue * size.height
                                val directHeight = directV / maxValue * size.height
                                drawRect(Color(0xFF0A84FF), Offset(x, size.height - proxyHeight), Size(barWidth, proxyHeight))
                                drawRect(Color(0xFF34C759), Offset(x, size.height - proxyHeight - directHeight), Size(barWidth, directHeight))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(buckets.first()["label"]?.toString() ?: "", fontSize = 11.sp, color = StashColors.secondary)
                            Text(buckets.last()["label"]?.toString() ?: "", fontSize = 11.sp, color = StashColors.secondary)
                        }
                    }
                }
            }
            GroupTitle("排行")
            Segmented(listOf("应用", "域名", "节点"), rankTab) { rankTab = it }
            Spacer(Modifier.height(10.dp))
            @Suppress("UNCHECKED_CAST")
            val rankings = data["rankings"] as? Map<String, List<Map<String, Any?>>> ?: emptyMap()
            val isAppTab = rankTab == 0
            val rawRows = (rankings[listOf("APP", "HOST", "POLICY")[rankTab]] ?: emptyList())
                .map { row ->
                    TrafficRankRow(
                        name = row["name"]?.toString()?.trim() ?: "",
                        up = (row["up"] as? Number)?.toLong() ?: 0L,
                        down = (row["down"] as? Number)?.toLong() ?: 0L,
                        requests = (row["requests"] as? Number)?.toLong() ?: 0L,
                    )
                }
            // APP: merge unknown history before sorting/max/take below;
            // HOST/POLICY keep the store's order and rendering as-is.
            val rows = if (isAppTab) mergeUnknownAppRows(rawRows) else rawRows
            val maxRow = rows.maxOfOrNull { it.total }?.coerceAtLeast(1L) ?: 1L
            StashCard {
                if (rows.isEmpty()) FormRow("暂无数据，运行服务后开始记账", "")
                rows.take(100).forEachIndexed { index, row ->
                    if (index > 0) Hairline()
                    val rowTotal = row.total
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isAppTab) {
                                val info = if (row.isUnknownHistory) null else appInfo[row.name]
                                val icon = info?.icon
                                // Fixed 36dp slot keeps names aligned whether
                                // the icon is loading, missing, or the row is
                                // the icon-less historical merge.
                                if (icon != null) {
                                    Image(icon, contentDescription = null,
                                        modifier = Modifier.size(36.dp)
                                            .clip(RoundedCornerShape(8.dp)),
                                        contentScale = ContentScale.Crop)
                                } else {
                                    Box(Modifier.size(36.dp))
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (row.isUnknownHistory) "历史数据（无应用维度）"
                                        else info?.label ?: row.name,
                                        fontSize = 15.sp, color = StashColors.text,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (!row.isUnknownHistory && info != null &&
                                        info.label != row.name) {
                                        Text(row.name, fontSize = 12.sp,
                                            color = StashColors.secondary,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            } else {
                                Text(row.name, fontSize = 15.sp, color = StashColors.text,
                                    modifier = Modifier.weight(1f), maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(formatBytes(rowTotal), fontSize = 15.sp, color = StashColors.text)
                        }
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                            .background(StashColors.separator)) {
                            Box(Modifier.fillMaxWidth(rowTotal.toFloat() / maxRow.toFloat())
                                .height(6.dp).clip(RoundedCornerShape(3.dp))
                                .background(Color(0xFF0A84FF)))
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("请求 ${row.requests} · ↑ ${formatBytes(row.up)} · ↓ ${formatBytes(row.down)}" +
                            if (total > 0) " · ${rowTotal * 100 / total}%" else "",
                            fontSize = 12.sp, color = StashColors.secondary)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- connections / logs ----------
@Composable
internal fun ConnectionsPage(status: Status, onBack: () -> Unit) {
    val vm: ConnectionsViewModel = viewModel()
    val state by vm.uiState.collectAsState()
    LaunchedEffect(status) { vm.updateServiceStatus(status) }
    DisposableEffect(Unit) {
        vm.setVisible(true)
        onDispose { vm.setVisible(false) }
    }
    var query by remember { mutableStateOf("") }
    val connections = state.allConnections.values
        .filter { it.closedAt == null }
        .filter { query.isBlank() || it.displayDestination.contains(query, true) || it.outbound.contains(query, true) }
        .sortedByDescending { it.createdAt }
    ListScaffold("连接", onBack) {
        Spacer(Modifier.height(12.dp))
        StashTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = "搜索主机 / 出站",)
        GroupTitle("活动连接（${connections.size}）")
        StashCard {
            if (status != Status.Started) FormRow("服务未运行", "")
            else if (connections.isEmpty()) FormRow(if (state.isLoading) "加载中…" else "暂无连接", "")
            connections.take(200).forEachIndexed { index, connection ->
                if (index > 0) Hairline()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(connection.displayDestination.ifEmpty { connection.destination },
                            fontSize = 15.sp, color = StashColors.text, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(formatBytes(connection.uploadTotal + connection.downloadTotal),
                            fontSize = 13.sp, color = StashColors.secondary)
                    }
                    Text("${connection.network} · ${connection.chain.joinToString(" → ").ifEmpty { connection.outbound }} · ${connection.rule}",
                        fontSize = 12.sp, color = StashColors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("↑ ${formatBytes(connection.uploadTotal)} · ↓ ${formatBytes(connection.downloadTotal)}" +
                        (connection.processInfo?.packageNames?.firstOrNull()?.let { " · $it" } ?: ""),
                        fontSize = 12.sp, color = StashColors.secondary)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun LogsPage(status: Status, onBack: () -> Unit) {
    val vm: LogViewModel = viewModel()
    val state by vm.uiState.collectAsState()
    LaunchedEffect(status) { vm.updateServiceStatus(status) }
    DisposableEffect(vm) {
        vm.setVisible(true)
        onDispose { vm.setVisible(false) }
    }
    var query by remember { mutableStateOf("") }
    var paused by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf(state.logs) }
    LaunchedEffect(state.logs, paused) { if (!paused) snapshot = state.logs }
    val logs = snapshot.filter { query.isBlank() || it.entry.message.contains(query, true) }.takeLast(500).reversed()
    ListScaffold("日志", onBack) {
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            StashTextField(query, { query = it }, modifier = Modifier.weight(1f), singleLine = true,
                label = "搜索日志",)
            Capsule(if (paused) "继续" else "暂停") { paused = !paused }
            Capsule("清空") { vm.requestClearLogs(); snapshot = emptyList() }
        }
        GroupTitle(if (status == Status.Started) "日志（${logs.size}）" +
            (state.defaultLogLevel?.let { " · 级别 ${it.label.lowercase()}" } ?: "") else "服务未运行")
        StashCard {
            if (logs.isEmpty()) FormRow("暂无日志", "")
            logs.forEachIndexed { index, log ->
                if (index > 0) Hairline()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(log.receivedAt))} · ${log.entry.level.label}",
                        fontSize = 11.sp, color = StashColors.secondary)
                    Text(log.entry.message, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = StashColors.text)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- tools ----------
/** Index of the first tailscale endpoint in the raw endpoints array, -1 when absent. */
internal fun tailscaleEndpointIndex(root: JSONObject): Int {
    val array = root.optJSONArray("endpoints") ?: return -1
    for (i in 0 until array.length()) {
        if (array.optJSONObject(i)?.optString("type") == "tailscale") return i
    }
    return -1
}

internal fun tailscaleEndpointCount(root: JSONObject): Int {
    val array = root.optJSONArray("endpoints") ?: return 0
    return (0 until array.length()).count {
        array.optJSONObject(it)?.optString("type") == "tailscale"
    }
}

/**
 * Enable/disable Tailscale on a deep-copied root. Disabling removes the
 * endpoint and returns it as the stash so re-enabling restores the exact
 * original values; enabling inserts the stash (or a minimal default).
 */
internal fun setTailscaleEnabled(
    root: JSONObject, enabled: Boolean, stash: JSONObject?,
): JSONObject? {
    val index = tailscaleEndpointIndex(root)
    if (enabled) {
        if (index >= 0) return null
        val endpoint = stash?.let { JSONObject(it.toString()) }
            ?: JSONObject().put("type", "tailscale").put("tag", "tailscale")
        if (endpoint.optString("type") != "tailscale") endpoint.put("type", "tailscale")
        if (endpoint.optString("tag").isEmpty()) endpoint.put("tag", "tailscale")
        root.ensureArray("endpoints").put(endpoint)
        return null
    }
    if (index < 0) return stash
    val removed = root.optJSONArray("endpoints")!!.optJSONObject(index)
    root.optJSONArray("endpoints")!!.remove(index)
    if (root.optJSONArray("endpoints")?.length() == 0) root.remove("endpoints")
    return removed?.let { JSONObject(it.toString()) }
}

/** Set one field on the managed endpoint; blank/false removes the key. */
internal fun updateTailscaleField(root: JSONObject, key: String, value: Any?) {
    val index = tailscaleEndpointIndex(root)
    if (index < 0) return
    val endpoint = root.optJSONArray("endpoints")!!.optJSONObject(index) ?: return
    when {
        value == null || value == false || (value is String && value.isBlank()) ->
            endpoint.remove(key)
        value is String -> endpoint.put(key, value.trim())
        else -> endpoint.put(key, value)
    }
}

/** Full-screen single-value editor (no half-screen sheets). */
@Composable
private fun TailscaleTextEditPage(
    title: String, initial: String, placeholder: String, note: String,
    onDismiss: () -> Unit, onDone: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().pageBackground()) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    .padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 16.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Capsule("取消") { onDismiss() }
                    Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        color = StashColors.text)
                    PrimaryButton("完成") { onDone(text) }
                }
                Spacer(Modifier.height(20.dp))
                StashCard {
                    Column(Modifier.padding(16.dp)) {
                        StashTextField(text, { text = it }, label = placeholder,
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                }
                GroupNote(note)
            }
        }
    }
}

/**
 * Tailscale settings, reference layout: enable switch, front proxy
 * (detour), this device (hostname/ephemeral), routes (accept_routes,
 * exit_node_allow_lan_access, advertise_exit_node), login (control
 * server official/custom, auth key or browser login). The switch
 * writes/removes the tailscale endpoint in the current config; the
 * removed endpoint is stashed locally so re-enabling restores it.
 * Only the first tailscale endpoint is managed here; extra endpoints
 * stay untouched (edit them in raw JSON). Runtime status below shows
 * the core stream when running; nothing is faked when stopped.
 */
@Composable
internal fun TailscalePage(
    config: ConfigInfo, status: Status, onBack: () -> Unit,
    onSave: (JSONObject) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember {
        context.getSharedPreferences("sbr_tailscale", android.content.Context.MODE_PRIVATE)
    }
    var stash by remember(config.revision) {
        mutableStateOf(prefs.getString("endpoint_stash", null)?.let {
            runCatching { JSONObject(it) }.getOrNull()
        })
    }
    val index = tailscaleEndpointIndex(config.root)
    val endpoint = if (index >= 0) {
        config.root.optJSONArray("endpoints")?.optJSONObject(index)
    } else null
    val enabled = endpoint != null
    // Values shown come from the live endpoint, or the stash while off.
    val shown = endpoint ?: stash
    val extraCount = (tailscaleEndpointCount(config.root) - 1).coerceAtLeast(0)
    var editing by remember { mutableStateOf<String?>(null) }
    var formError by remember { mutableStateOf("") }

    fun saveRoot(transform: (JSONObject) -> Unit) {
        val base = config
        AppScope.scope.launch(Dispatchers.Default) {
            val root = base.root.deepCopy()
            transform(root)
            withContext(Dispatchers.Main) { onSave(root) }
        }
    }
    fun setEnabled(value: Boolean) {
        formError = ""
        val base = config
        val currentStash = stash
        AppScope.scope.launch(Dispatchers.Default) {
            val root = base.root.deepCopy()
            val newStash = setTailscaleEnabled(root, value, currentStash)
            withContext(Dispatchers.Main) {
                if (!value) {
                    stash = newStash
                    prefs.edit().putString("endpoint_stash", newStash?.toString()).apply()
                }
                onSave(root)
            }
        }
    }
    fun setField(key: String, value: Any?) {
        if (!enabled) return
        formError = ""
        saveRoot { updateTailscaleField(it, key, value) }
    }

    val statusVm: TailscaleStatusViewModel = viewModel()
    val runtime by statusVm.uiState.collectAsState()
    DisposableEffect(status) {
        if (status == Status.Started) statusVm.subscribe()
        onDispose { statusVm.cancel() }
    }

    ListScaffold("Tailscale 设置", onBack) {
        Spacer(Modifier.height(12.dp))
        StashCard {
            SwitchRow("启用 Tailscale", enabled) { setEnabled(it) }
        }
        GroupNote(
            "endpoint 写入当前配置（tag ${shown?.optString("tag")?.ifEmpty { "tailscale" } ?: "tailscale"}），" +
                "重启服务后生效；关闭时原值保留，重新开启恢复。" +
                if (extraCount > 0) "另有 $extraCount 个 tailscale endpoint 未在此页管理，可在原始 JSON 编辑。" else ""
        )

        // Disabled state greys the sections out, like the reference.
        val sectionAlpha = if (enabled) 1f else 0.45f
        Column(Modifier.alpha(sectionAlpha)) {
            Spacer(Modifier.height(8.dp))
            StashCard {
                SingleRefRow(
                    "前置代理", shown?.optString("detour").orEmpty(),
                    outboundSelectorOptions(config), emptyLabel = "直连",
                ) { setField("detour", it) }
            }
            if (!enabled) GroupNote("开启 Tailscale 后可设置")

            GroupTitle("本机")
            StashCard {
                FormRow(
                    "设备名称",
                    shown?.optString("hostname")?.ifEmpty { "未设置" } ?: "未设置",
                    chevron = true,
                ) { if (enabled) editing = "hostname" }
                Hairline()
                SwitchRow("临时设备", shown?.optBoolean("ephemeral") == true) {
                    setField("ephemeral", it)
                }
            }

            GroupTitle("路由")
            StashCard {
                SwitchRow("接受子网路由", shown?.optBoolean("accept_routes") == true) {
                    setField("accept_routes", it)
                }
                Hairline()
                SwitchRow(
                    "使用出口节点时允许访问局域网",
                    shown?.optBoolean("exit_node_allow_lan_access") == true,
                ) { setField("exit_node_allow_lan_access", it) }
                Hairline()
                SwitchRow("宣告为出口节点", shown?.optBoolean("advertise_exit_node") == true) {
                    setField("advertise_exit_node", it)
                }
            }

            GroupTitle("登录")
            StashCard {
                FormRow(
                    "控制服务器",
                    shown?.optString("control_url")?.ifEmpty { "Tailscale 官方" }
                        ?: "Tailscale 官方",
                    chevron = true,
                ) { if (enabled) editing = "control_url" }
                Hairline()
                FormRow(
                    "认证密钥",
                    if (shown?.optString("auth_key").isNullOrEmpty()) "使用浏览器登录"
                    else "已设置",
                    chevron = true,
                ) { if (enabled) editing = "auth_key" }
            }
            GroupNote("控制服务器留空用 Tailscale 官方，自建 Headscale 填地址；认证密钥留空则启动后浏览器授权，密钥只写入配置不在本页回显。")
        }
        if (formError.isNotEmpty()) {
            Text(formError, color = Color(0xFFFF3B30), fontSize = 13.sp,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp))
        }

        GroupTitle("运行状态")
        StashCard {
            when {
                status != Status.Started ->
                    FormRow("服务未运行", "启动后显示状态与节点")
                !enabled ->
                    FormRow("未启用", "开启并重启服务")
                runtime.endpoints.isEmpty() ->
                    FormRow("等待内核状态…", "")
                else -> runtime.endpoints.forEachIndexed { position, runtimeEndpoint ->
                    if (position > 0) Hairline()
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(runtimeEndpoint.endpointTag, fontSize = 16.sp, color = StashColors.text)
                        Text(
                            listOf(runtimeEndpoint.stateText.ifEmpty { runtimeEndpoint.backendState },
                                runtimeEndpoint.networkName, runtimeEndpoint.magicDNSSuffix)
                                .filter { it.isNotEmpty() }.joinToString(" · "),
                            fontSize = 13.sp, color = StashColors.secondary)
                        runtimeEndpoint.selfPeer?.let { self ->
                            Text("本机 ${self.displayName} · ${self.tailscaleIPs.joinToString(", ")}",
                                fontSize = 13.sp, color = StashColors.secondary)
                        }
                        if (runtimeEndpoint.authURL.isNotEmpty()) {
                            Text("打开授权链接", color = StashColors.blue, fontSize = 15.sp,
                                modifier = Modifier.padding(top = 6.dp).clickable {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(runtimeEndpoint.authURL)))
                                    }.onFailure { Snack.show("无法打开授权链接") }
                                })
                        }
                        val peers = runtimeEndpoint.userGroups.flatMap { it.peers }
                        if (peers.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            peers.forEach { peer ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(peer.displayName, fontSize = 15.sp, color = StashColors.text,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(peer.tailscaleIPs.joinToString(", "),
                                            fontSize = 12.sp, color = StashColors.secondary,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(
                                        listOf(
                                            if (peer.online) "在线" else "离线",
                                            if (peer.exitNode) "出口节点" else null,
                                        ).filterNotNull().joinToString(" · "),
                                        fontSize = 12.sp,
                                        color = if (peer.online) StashColors.green else StashColors.secondary)
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    when (editing) {
        "hostname" -> TailscaleTextEditPage(
            "设备名称", shown?.optString("hostname").orEmpty(),
            "hostname（留空用默认）", "设备在 Tailscale 网络中的名称，重启服务后生效。",
            onDismiss = { editing = null },
        ) { editing = null; setField("hostname", it) }
        "control_url" -> TailscaleTextEditPage(
            "控制服务器", shown?.optString("control_url").orEmpty(),
            "control_url（留空用 Tailscale 官方）",
            "自建 Headscale 时填 http/https 地址，留空使用 Tailscale 官方。",
            onDismiss = { editing = null },
        ) { value ->
            val trimmed = value.trim()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("http://") &&
                !trimmed.startsWith("https://")
            ) {
                formError = "control_url 需要 http/https 链接"
                editing = null
            } else {
                editing = null; setField("control_url", trimmed)
            }
        }
        "auth_key" -> TailscaleTextEditPage(
            "认证密钥", "",
            "auth_key（留空则浏览器登录）",
            "填入后替换现有密钥；留空完成则清除密钥，改用浏览器登录。现有密钥不在此回显。",
            onDismiss = { editing = null },
        ) { editing = null; setField("auth_key", it) }
    }
}

@Composable
internal fun WarpPage(
    profileId: Long, revision: String, applySelected: suspend (Boolean) -> Unit,
    onBack: () -> Unit, onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("WARP") }
    var transport by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    ListScaffold("WARP", onBack) {
        GroupTitle("注册 WARP 节点")
        StashCard {
            Column(Modifier.padding(16.dp)) {
                StashTextField(name, { name = it }, label = "节点名称", singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                Segmented(listOf("WireGuard", "HTTP/2", "HTTP/3"), transport) { transport = it }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (busy) StashColors.secondary else StashColors.blue)
                    .clickable {
                        if (!busy) {
                            busy = true; result = ""
                            AppScope.scope.launch {
                                runCatchingNotCancelled {
                                    val profiles = BoxWarpProfiles(applySelected = applySelected)
                                    val warp = BoxWarp(prepare = profiles::prepare, commit = profiles::commit)
                                    try {
                                        warp.register(UUID.randomUUID().toString(), profileId,
                                            revision, name.trim(),
                                            listOf("wireguard", "http2", "http3")[transport])
                                    } finally { warp.close() }
                                }.onSuccess {
                                    result = "已注册并加入当前配置：${it["tag"] ?: name}"
                                    onChanged()
                                }.onFailure { result = it.message ?: "注册失败" }
                                busy = false
                            }
                        }
                    }.padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
                    Text(if (busy) "注册中…" else "注册并添加节点", color = Color.White,
                        fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                if (result.isNotEmpty()) Text(result, fontSize = 13.sp, color = StashColors.secondary,
                    modifier = Modifier.padding(top = 10.dp))
            }
        }
        GroupNote("向 Cloudflare 注册免费 WARP 账号，节点写入当前配置（WireGuard 为端点，HTTP/2·3 为 MASQUE）。")
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun DiagnosticsPage(status: Status, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stun: STUNTestViewModel = viewModel()
    val stunState by stun.uiState.collectAsState()
    var target by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    fun run(label: String, block: suspend () -> String) {
        scope.launch {
            output = "$label 运行中…"
            output = runCatching { withContext(Dispatchers.IO) { block() } }
                .getOrElse { "$label 失败：${it.message}" }
        }
    }
    ListScaffold("诊断", onBack) {
        GroupTitle("STUN / NAT")
        StashCard {
            FormRow("服务器", stunState.server)
            Hairline()
            FormRow("外部地址", stunState.externalAddr.ifEmpty { "—" })
            Hairline()
            FormRow("延迟", if (stunState.latencyMs > 0) "${stunState.latencyMs} ms" else "—")
            Hairline()
            FormRow("NAT 映射 / 过滤",
                "${runCatching { Libbox.formatNATMapping(stunState.natMapping) }.getOrDefault("-")} / " +
                    runCatching { Libbox.formatNATFiltering(stunState.natFiltering) }.getOrDefault("-"))
            Hairline()
            FormRow(if (stunState.isRunning) "停止测试" else "开始 STUN 测试", "", valueColor = StashColors.blue) {
                if (stunState.isRunning) stun.cancelTest() else stun.startTest(status == Status.Started)
            }
        }
        GroupTitle("路由匹配 / DNS 查询")
        StashCard {
            Column(Modifier.padding(16.dp)) {
                StashTextField(target, { target = it }, label = "目标（域名或 IP）",
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Capsule("路由匹配") {
                        run("路由匹配") {
                            val server = BoxService.dashboardServer ?: error("先启动服务")
                            server.testUIRouteMatch(JSONObject().put("target", target.trim()).toString())
                        }
                    }
                    Capsule("端点探测") {
                        run("端点探测") {
                            val server = BoxService.dashboardServer ?: error("先启动服务")
                            server.probeUIEndpoint(JSONObject().put("target", target.trim()).toString())
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                StashTextField(domain, { domain = it }, label = "DNS 查询域名",
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Capsule("DNS 查询") {
                        run("DNS 查询") {
                            val server = BoxService.dashboardServer ?: error("先启动服务")
                            server.queryUIDNS(JSONObject().put("domain", domain.trim()).toString())
                        }
                    }
                    Capsule("清 DNS 缓存") {
                        run("清 DNS 缓存") {
                            val server = BoxService.dashboardServer ?: error("先启动服务")
                            server.clearUIDNSCache(); "已清除"
                        }
                    }
                }
                if (output.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(output, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = StashColors.text)
                }
            }
        }
        GroupNote(if (status == Status.Started) "服务运行中，可做路由/DNS 诊断。" else "STUN 可离线测；路由/DNS 诊断需先启动服务。")
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun SettingsPage(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf("") }
    // Effective service mode is derived from the selected config (TUN
    // inbound -> VPN) and rebuildServiceMode overwrites the stored
    // value on every start, so an editable dropdown here was fake: it
    // showed a choice the next start silently replaced. Show the real
    // detected mode instead.
    var effectiveMode by remember { mutableStateOf("") }
    var dynamicNotification by remember { mutableStateOf(true) }
    var systemProxy by remember { mutableStateOf(true) }
    var allowBypass by remember { mutableStateOf(false) }
    var autoRedirect by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        runCatching {
            withContext(Dispatchers.IO) {
                Settings.dataStore.initialize()
                listOf(
                    Settings.detectServiceMode(),
                    Settings.dynamicNotification.toString(),
                    Settings.systemProxyEnabled.toString(),
                    Settings.allowBypass.toString(),
                    Settings.autoRedirect.toString(),
                )
            }
        }.onSuccess { values ->
            effectiveMode = values[0]; dynamicNotification = values[1].toBoolean()
            systemProxy = values[2].toBoolean(); allowBypass = values[3].toBoolean()
            autoRedirect = values[4].toBoolean(); loaded = true
        }.onFailure { loadError = "设置加载失败：${it.message}"; loaded = true }
    }
    // Persist with failure surfaced and the switch reverted, instead of
    // silently keeping an optimistic value that was never saved.
    fun save(label: String, revert: () -> Unit, block: () -> Unit) {
        AppScope.scope.launch {
            runCatchingNotCancelled { withContext(Dispatchers.IO) { block() } }
                .onFailure {
                    revert()
                    Snack.show(friendlyError(it, "$label 保存失败"))
                }
        }
    }
    ListScaffold("设置", onBack) {
        GroupTitle("服务")
        StashCard {
            FormRow(
                "服务模式",
                when (effectiveMode) {
                    "vpn" -> "VPN（配置含 TUN 入站）"
                    "normal" -> "普通（无 TUN 入站）"
                    else -> "检测中"
                },
            )
            Hairline()
            SwitchRow("动态通知", dynamicNotification) { value ->
                val old = dynamicNotification; dynamicNotification = value
                save("动态通知", { dynamicNotification = old }) { Settings.dynamicNotification = value }
            }
            Hairline()
            SwitchRow("系统代理", systemProxy) { value ->
                val old = systemProxy; systemProxy = value
                save("系统代理", { systemProxy = old }) { Settings.systemProxyEnabled = value }
            }
            Hairline()
            SwitchRow("允许绕过 VPN", allowBypass) { value ->
                val old = allowBypass; allowBypass = value
                save("允许绕过 VPN", { allowBypass = old }) { Settings.allowBypass = value }
            }
            Hairline()
            SwitchRow("自动重定向（Root）", autoRedirect) { value ->
                val old = autoRedirect; autoRedirect = value
                save("自动重定向", { autoRedirect = old }) { Settings.autoRedirect = value }
            }
        }
        if (!loaded) GroupNote("加载中…")
        if (loadError.isNotEmpty()) GroupNote(loadError)
        GroupNote("服务模式由当前配置是否含 TUN 入站自动决定，启动时检测，不能在此手动指定。其他修改重启服务生效。")
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f))
        IosSwitch(checked, onChange)
    }
}

@Composable
internal fun BackupPage(profileName: String, root: JSONObject, onBack: () -> Unit, onImport: (String, String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) AppScope.scope.launch {
            runCatchingNotCancelled {
                withContext(Dispatchers.IO) {
                    // Serialize the whole config off the main thread.
                    val content = prettyJson(root)
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(content.toByteArray()) }
                        ?: error("无法写入")
                }
            }.onSuccess { Snack.show("已导出") }
                .onFailure { Snack.show(friendlyError(it, "导出失败")) }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) AppScope.scope.launch {
            runCatchingNotCancelled {
                // Real display name; lastPathSegment is an opaque id
                // like "msf:29" on many pickers.
                val name = displayNameForUri(context, uri) ?: "导入配置"
                val content = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: error("无法读取")
                }
                JSONObject(content.trim()) // refuse non-config files clearly
                name to content
            }.onSuccess { (name, content) -> onImport(name, content) }
                .onFailure { Snack.show(friendlyError(it, "恢复失败")) }
        }
    }
    ListScaffold("备份与恢复", onBack) {
        GroupTitle("当前配置：$profileName")
        StashCard {
            IconRow(MiuixIcons.Download, StashColors.green, "导出当前配置 JSON", blueLabel = true) {
                exporter.launch("$profileName.json")
            }
            Hairline(58)
            IconRow(MiuixIcons.Import, StashColors.blue, "从文件恢复（新建配置）", blueLabel = true) {
                importer.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
        }
        GroupNote("导出包含节点凭据，请妥善保管。恢复会新建一份配置，不覆盖现有。")
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun RemotePage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var servers by remember { mutableStateOf<List<RemoteServer>>(emptyList()) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    val swipeState = rememberSwipeDeleteState()
    val active by RemoteControlManager.remoteServer.collectAsState()
    val connected by RemoteControlManager.isConnected.collectAsState()
    var loadError by remember { mutableStateOf("") }
    fun reload() {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    Settings.dataStore.initialize(); RemoteServerManager.list()
                }
            }.onSuccess { servers = it; loadError = "" }
                .onFailure { loadError = "服务器列表加载失败：${it.message}" }
        }
    }
    LaunchedEffect(Unit) { reload() }
    ListScaffold("远程控制", onBack) {
        GroupTitle("服务器")
        StashCard {
            if (loadError.isNotEmpty()) {
                FormRow(loadError, "重试", valueColor = StashColors.blue) { reload() }
                Hairline()
            }
            if (servers.isEmpty() && loadError.isEmpty()) FormRow("暂无服务器", "")
            servers.forEachIndexed { index, server ->
                if (index > 0) Hairline()
                SwipeDeleteRow(swipeState, key = server.id, onDelete = {
                    AppScope.scope.launch {
                        runCatchingNotCancelled {
                            withContext(Dispatchers.IO) { RemoteServerManager.delete(server) }
                        }.onSuccess {
                            reload()
                            Snack.showUndo("已删除") {
                                AppScope.scope.launch {
                                    runCatchingNotCancelled {
                                        withContext(Dispatchers.IO) {
                                            RemoteServerManager.create(RemoteServer().apply {
                                                name = server.name; url = server.url; secret = server.secret
                                            })
                                        }
                                    }.onSuccess { reload(); Snack.show("已恢复") }
                                        .onFailure { Snack.show(friendlyError(it, "恢复失败")) }
                                }
                            }
                        }.onFailure { Snack.show(friendlyError(it, "删除失败")) }
                    }
                }) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(server.displayName, fontSize = 16.sp, color = StashColors.text)
                        Text(server.url, fontSize = 12.sp, color = StashColors.secondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (active?.id == server.id) {
                        Text(if (connected) "已连接" else "连接中", color = StashColors.green, fontSize = 13.sp)
                        Text("断开", color = StashColors.blue, fontSize = 14.sp,
                            modifier = Modifier.clickable {
                                runCatching { RemoteControlManager.exitRemoteControl() }
                                    .onFailure { Snack.show(friendlyError(it, "断开失败")) }
                            }.padding(8.dp))
                    } else {
                        Text("连接", color = StashColors.blue, fontSize = 14.sp,
                            modifier = Modifier.clickable {
                                scope.launch {
                                    runCatching { RemoteControlManager.enterRemoteControl(server) }
                                        .onFailure { Snack.show(friendlyError(it, "连接远程服务器失败")) }
                                }
                            }.padding(8.dp))
                    }
                }
                }
            }
        }
        GroupTitle("添加服务器")
        StashCard {
            Column(Modifier.padding(16.dp)) {
                StashTextField(name, { name = it }, label = "名称", singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                StashTextField(url, { url = it }, label = "地址（host:port）", singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                StashTextField(secret, { secret = it }, label = "密钥（可选）", singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                Capsule("添加") {
                    val error = RemoteServer.validateURL(url)
                    if (error != null) Snack.show(error)
                    else AppScope.scope.launch {
                        runCatchingNotCancelled {
                            withContext(Dispatchers.IO) {
                                RemoteServerManager.create(RemoteServer().apply {
                                    this.name = name.trim(); this.url = RemoteServer.normalizeURL(url); this.secret = secret
                                })
                            }
                        }.onSuccess { name = ""; url = ""; secret = ""; reload() }
                            .onFailure { Snack.show(friendlyError(it, "添加服务器失败")) }
                    }
                }
            }
        }
        GroupNote("连接后代理页的选节点与测速作用于远程服务器；本机配置编辑会被拒绝。")
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun AboutPage(onBack: () -> Unit) {
    ListScaffold("关于", onBack) {
        GroupTitle("Singbox R")
        StashCard {
            FormRow("版本", com.sbr.box.BuildConfig.VERSION_NAME)
            Hairline(); FormRow("内核", remember {
                runCatching { "sing-box ${Libbox.version()} + reF1nd" }
                    .getOrDefault("sing-box + reF1nd")
            })
            Hairline(); FormRow("界面", "Kotlin Compose + Miuix")
            Hairline(); FormRow("仓库", "github.com/Felixardian/SBR")
        }
        GroupNote("sing-box 分支客户端：providers、规则集、network_type、CNS 等 reF1nd 功能，全可视化配置。")
        Spacer(Modifier.height(24.dp))
    }
}

internal fun providerInfoText(info: ProviderInfo?): String {
    if (info == null) return ""
    val parts = mutableListOf<String>()
    if (info.nodeCount >= 0) parts += "${info.nodeCount} 节点"
    if (info.hasInfo && info.total > 0) {
        parts += "↑${formatBytes(info.upload)} ↓${formatBytes(info.download)} / ${formatBytes(info.total)}"
    }
    if (info.expire > 0) parts += "到期 ${formatExpire(info.expire)}"
    return parts.joinToString(" · ")
}

internal fun parseSubscriptionUserinfo(header: String?): ProviderInfo? {
    if (header.isNullOrBlank()) return null
    val map = header.split(";").mapNotNull {
        val parts = it.trim().split("=", limit = 2)
        if (parts.size == 2) parts[0].trim() to parts[1].trim().toLongOrNull() else null
    }.toMap()
    if (map.isEmpty()) return null
    return ProviderInfo("", upload = map["upload"] ?: 0, download = map["download"] ?: 0,
        total = map["total"] ?: 0, expire = map["expire"] ?: 0, hasInfo = true)
}
