package io.nekohasekai.sfa.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SearchBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Add
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.content.Context
import java.security.MessageDigest
import top.yukonga.miuix.kmp.blur.layerBackdrop
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

// ---------- JSON helpers ----------
internal fun JSONObject.deepCopy(): JSONObject = JSONObject(toString())
internal fun JSONArray?.toObjects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
internal fun JSONObject.ensureArray(key: String): JSONArray =
    optJSONArray(key) ?: JSONArray().also { put(key, it) }
internal fun JSONObject.ensureObject(key: String): JSONObject =
    optJSONObject(key) ?: JSONObject().also { put(key, it) }
internal fun JSONObject.getPath(path: String): Any? {
    var cur: Any? = this
    for (part in path.split(".")) cur = (cur as? JSONObject)?.opt(part) ?: return null
    return cur
}
internal fun JSONObject.putPath(path: String, value: Any?) {
    val parts = path.split(".")
    var cur = this
    for (part in parts.dropLast(1)) cur = cur.ensureObject(part)
    if (value == null) cur.remove(parts.last()) else cur.put(parts.last(), value)
}
internal fun JSONObject.removePath(path: String) = putPath(path, null)
internal fun valueToText(value: Any?): String = when (value) {
    null, JSONObject.NULL -> ""
    is JSONArray -> (0 until value.length()).joinToString(", ") { value.opt(it)?.toString() ?: "" }
    else -> value.toString()
}
internal fun textToArray(text: String): JSONArray? {
    val items = text.split(",", "\n").map { it.trim() }.filter { it.isNotEmpty() }
    if (items.isEmpty()) return null
    return JSONArray().also { arr -> items.forEach { arr.put(it) } }
}

// ---------- form field engine ----------
internal enum class FieldKind { TEXT, NUMBER, BOOL, ENUM, LIST, HEADERS }
internal data class FieldSpec(
    val key: String, val label: String, val kind: FieldKind = FieldKind.TEXT,
    val options: List<String> = emptyList(), val placeholder: String = "可选",
)

/**
 * Full-screen page scaffold with an overlay top bar. The scroll content
 * extends behind the bar and is captured as the glass backdrop, so with
 * blur on (API 33+) the bar shows the blurred content scrolling under
 * it; with blur off / unsupported / opaque style the bar is solid and
 * the layout is identical to the pre-glass version. The content top
 * reserve is the measured bar height, so GroupTitle spacing is kept.
 */
@Composable
private fun GlassTopScaffold(
    title: String,
    navigationIcon: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val backdrop = rememberGlassBackdrop(
        ThemeState.blurEnabled && ThemeState.topBarStyle == "glass",
    )
    val density = LocalDensity.current
    var barHeight by remember { mutableStateOf(96.dp) }
    Box(Modifier.fillMaxSize().background(StashColors.background)) {
        Column(
            Modifier.fillMaxSize()
                .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(barHeight))
            content()
        }
        Box(
            Modifier.fillMaxWidth()
                .glassBlur(backdrop, RectangleShape, StashColors.background.copy(alpha = 0.8f))
                .then(if (backdrop == null) Modifier.background(StashColors.background) else Modifier)
                .onSizeChanged { barHeight = with(density) { it.height.toDp() } }
                .statusBarsPadding()
                .padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 8.dp),
        ) {
            SmallTopAppBar(
                title = title, color = Color.Transparent, titleColor = StashColors.text,
                defaultWindowInsetsPadding = false,
                navigationIcon = navigationIcon,
                actions = actions,
            )
        }
    }
}

@Composable
internal fun FormScaffold(title: String, onCancel: () -> Unit, onDone: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    GlassTopScaffold(
        title = title,
        navigationIcon = { Capsule("取消") { onCancel() } },
        actions = { PrimaryButton("完成") { onDone() } },
        content = content,
    )
}

@Composable
internal fun ListScaffold(title: String, onBack: () -> Unit, onAdd: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    GlassTopScaffold(
        title = title,
        navigationIcon = { IconCapsule(MiuixIcons.Back, "返回") { onBack() } },
        actions = { if (onAdd != null) IconCapsule(MiuixIcons.Add, "添加") { onAdd() } },
        content = content,
    )
}

@Composable
internal fun FieldRows(
    specs: List<FieldSpec>, values: MutableMap<String, String>, bools: MutableMap<String, Boolean>,
    headers: MutableMap<String, MutableList<Pair<String, String>>>,
) {
    specs.forEachIndexed { index, spec ->
        if (index > 0) Hairline()
        when (spec.kind) {
            FieldKind.BOOL -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(spec.label, fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f))
                IosSwitch(bools[spec.key] == true) { bools[spec.key] = it }
            }
            FieldKind.ENUM -> {
                val options = listOf("") + spec.options
                DropdownRow(
                    label = spec.label,
                    options = options.map { it.ifEmpty { "未设置" } },
                    selectedIndex = options.indexOf(values[spec.key].orEmpty()).coerceAtLeast(0),
                ) { values[spec.key] = options[it] }
            }
            FieldKind.HEADERS -> HeadersEditor(spec.label, headers.getOrPut(spec.key) { mutableStateListOf() })
            else -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(spec.label, fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(12.dp))
                BasicField(values[spec.key].orEmpty(), spec.placeholder, Modifier.weight(1.2f)) { values[spec.key] = it }
            }
        }
    }
}

@Composable
internal fun BasicField(value: String, placeholder: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    StashTextField(
        value, onChange, modifier = modifier, singleLine = true,
        label = placeholder,
    )
}

@Composable
internal fun HeadersEditor(label: String, rows: MutableList<Pair<String, String>>) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(label, fontSize = 16.sp, color = StashColors.text)
        Spacer(Modifier.height(6.dp))
        rows.forEachIndexed { index, (name, value) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicField(name, "名称", Modifier.weight(1f)) { rows[index] = it to value }
                BasicField(value, "值", Modifier.weight(1.4f)) { rows[index] = name to it }
                Text("✕", color = StashColors.red, fontSize = 15.sp,
                    modifier = Modifier.clickable { rows.removeAt(index) }.padding(6.dp))
            }
        }
        Text("＋ 添加一条", color = StashColors.blue, fontSize = 15.sp,
            modifier = Modifier.clickable { rows.add("" to "") }.padding(vertical = 6.dp))
    }
}

@Composable
internal fun CheckRows(title: String, options: List<String>, checked: MutableSet<String>) {
    GroupTitle(title)
    StashCard {
        if (options.isEmpty()) FormRow("暂无可选项", "")
        options.forEachIndexed { index, option ->
            if (index > 0) Hairline()
            Row(Modifier.fillMaxWidth().clickable {
                if (option in checked) checked.remove(option) else checked.add(option)
            }.padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(option, fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (option in checked) Text("✓", color = StashColors.blue, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

internal fun loadFields(obj: JSONObject, specs: List<FieldSpec>,
    values: MutableMap<String, String>, bools: MutableMap<String, Boolean>,
    headers: MutableMap<String, MutableList<Pair<String, String>>>) {
    specs.forEach { spec ->
        when (spec.kind) {
            FieldKind.BOOL -> bools[spec.key] = obj.getPath(spec.key) == true
            FieldKind.HEADERS -> {
                val rows = mutableStateListOf<Pair<String, String>>()
                (obj.getPath(spec.key) as? JSONObject)?.let { map ->
                    map.keys().forEach { name ->
                        val v = map.opt(name)
                        if (v is JSONArray) (0 until v.length()).forEach { rows.add(name to v.optString(it)) }
                        else rows.add(name to (v?.toString() ?: ""))
                    }
                }
                headers[spec.key] = rows
            }
            else -> values[spec.key] = valueToText(obj.getPath(spec.key))
        }
    }
}

internal fun applyFields(obj: JSONObject, specs: List<FieldSpec>,
    values: Map<String, String>, bools: Map<String, Boolean>,
    headers: Map<String, List<Pair<String, String>>>) {
    specs.forEach { spec ->
        when (spec.kind) {
            FieldKind.BOOL -> if (bools[spec.key] == true) obj.putPath(spec.key, true) else obj.removePath(spec.key)
            FieldKind.HEADERS -> {
                val rows = headers[spec.key].orEmpty().filter { it.first.isNotBlank() }
                if (rows.isEmpty()) obj.removePath(spec.key) else {
                    val map = JSONObject()
                    rows.groupBy { it.first.trim() }.forEach { (name, list) ->
                        if (list.size == 1) map.put(name, list[0].second)
                        else map.put(name, JSONArray().also { arr -> list.forEach { arr.put(it.second) } })
                    }
                    obj.putPath(spec.key, map)
                }
            }
            FieldKind.LIST -> {
                val arr = textToArray(values[spec.key].orEmpty())
                if (arr == null) obj.removePath(spec.key) else obj.putPath(spec.key, arr)
            }
            FieldKind.NUMBER -> {
                val text = values[spec.key].orEmpty().trim()
                val number = text.toIntOrNull() ?: text.toDoubleOrNull()
                if (number == null) obj.removePath(spec.key) else obj.putPath(spec.key, number)
            }
            else -> {
                val text = values[spec.key].orEmpty().trim()
                if (text.isEmpty()) obj.removePath(spec.key) else obj.putPath(spec.key, text)
            }
        }
    }
}

// ---------- picker metadata (group / Chinese label / description) ----------
/** key -> (group, Chinese label, description) for rule condition types. */
internal val conditionMeta: Map<String, Triple<String, String, String>> = mapOf(
    "domain" to Triple("域名", "域名", "domain · 精确匹配完整域名"),
    "domain_suffix" to Triple("域名", "域名后缀", "domain_suffix · 匹配域名及其子域名"),
    "domain_keyword" to Triple("域名", "域名关键词", "domain_keyword · 域名包含关键词"),
    "domain_regex" to Triple("域名", "域名正则", "domain_regex · 正则匹配域名"),
    "query_type" to Triple("域名", "查询类型", "query_type · DNS 查询类型，如 A / AAAA"),
    "ip_cidr" to Triple("IP 与端口", "目标 IP 段", "ip_cidr · 目标 IP 属于该网段"),
    "source_ip_cidr" to Triple("IP 与端口", "来源 IP 段", "source_ip_cidr · 来源 IP 属于该网段"),
    "ip_is_private" to Triple("IP 与端口", "目标为私有 IP", "ip_is_private · 目标是局域网地址"),
    "source_ip_is_private" to Triple("IP 与端口", "来源为私有 IP", "source_ip_is_private · 来源是局域网地址"),
    "ip_version" to Triple("IP 与端口", "IP 版本", "ip_version · 4 或 6"),
    "port" to Triple("IP 与端口", "目标端口", "port · 目标端口号"),
    "port_range" to Triple("IP 与端口", "目标端口范围", "port_range · 如 1000:2000"),
    "source_port" to Triple("IP 与端口", "来源端口", "source_port · 来源端口号"),
    "source_port_range" to Triple("IP 与端口", "来源端口范围", "source_port_range · 如 1000:2000"),
    "inbound" to Triple("入站与协议", "入站", "inbound · 入站标签，如 tun-in / mixed-in"),
    "network" to Triple("入站与协议", "网络协议", "network · tcp / udp / icmp"),
    "protocol" to Triple("入站与协议", "探测协议", "protocol · 嗅探出的 tls / http / quic"),
    "client" to Triple("入站与协议", "客户端", "client · 探测到的客户端类型"),
    "auth_user" to Triple("入站与协议", "认证用户", "auth_user · 入站认证用户名"),
    "package_name" to Triple("应用", "应用包名", "package_name · Android 应用包名"),
    "package_name_regex" to Triple("应用", "包名正则", "package_name_regex · 正则匹配包名"),
    "clash_mode" to Triple("网络", "Clash 模式", "clash_mode · Rule / Global / Direct"),
    "network_type" to Triple("网络", "网络类型", "network_type · wifi / cellular / ethernet"),
    "network_is_expensive" to Triple("网络", "计费网络", "network_is_expensive · 当前网络计费"),
    "wifi_ssid" to Triple("网络", "Wi-Fi 名称", "wifi_ssid · 当前 Wi-Fi 的 SSID"),
    "wifi_bssid" to Triple("网络", "Wi-Fi BSSID", "wifi_bssid · 当前 Wi-Fi 的 BSSID"),
    "preferred_by" to Triple("网络", "优先出站", "preferred_by · 该出站被优先选择时"),
    "rule_set" to Triple("规则集与组合", "规则集", "rule_set · 命中指定规则集"),
    "logical" to Triple("规则集与组合", "逻辑组合", "logical · and / or 组合多个条件"),
    "none" to Triple("规则集与组合", "无条件", "无条件 · 匹配全部流量"),
)

internal val protocolMeta: Map<String, String> = mapOf(
    "shadowsocks" to "Shadowsocks · 经典加密代理",
    "snell" to "Snell · Surge 系协议",
    "socks" to "SOCKS · SOCKS5 代理",
    "http" to "HTTP · HTTP 代理",
    "vmess" to "VMess · V2Ray 协议",
    "vless" to "VLESS · Xray 轻量协议",
    "trojan" to "Trojan · TLS 伪装协议",
    "hysteria" to "Hysteria · UDP 加速协议",
    "hysteria2" to "Hysteria2 · UDP 加速协议二代",
    "tuic" to "TUIC · 基于 QUIC 的协议",
    "anytls" to "AnyTLS · TLS 隧道协议",
    "shadowtls" to "ShadowTLS · TLS 伪装握手",
    "naive" to "NaiveProxy · Chromium 网络栈",
    "ssh" to "SSH · SSH 隧道",
    "cns" to "CNS · 弱 XOR 混淆（非加密）",
    "tor" to "Tor · 洋葱路由",
)

internal val actionMeta: Map<String, Pair<String, String>> = mapOf(
    "route" to ("路由" to "route · 转发到目标出站"),
    "reject" to ("拒绝" to "reject · 拒绝连接"),
    "sniff" to ("嗅探" to "sniff · 探测协议与域名"),
    "hijack-dns" to ("劫持 DNS" to "hijack-dns · 接管 DNS 查询"),
    "resolve" to ("解析" to "resolve · 先解析域名再匹配"),
    "predefined" to ("预定义响应" to "predefined · 返回预设 DNS 响应"),
    "route-options" to ("路由选项" to "route-options · 只设置 DNS 路由选项"),
)

// ---------- node form (16 protocols) ----------
internal val nodeProtocols = listOf(
    "shadowsocks", "snell", "socks", "http", "vmess", "vless", "trojan",
    "hysteria", "hysteria2", "tuic", "anytls", "shadowtls", "naive", "ssh", "cns", "tor",
)
private val tlsRequired = setOf("trojan", "hysteria", "hysteria2", "tuic", "anytls", "shadowtls", "naive")
private val tlsCapable = tlsRequired + setOf("vmess", "vless", "http")
private val transportCapable = setOf("vmess", "vless", "trojan")

internal fun protocolFields(type: String): List<FieldSpec> = when (type) {
    "shadowsocks" -> listOf(
        FieldSpec("method", "加密方式", FieldKind.ENUM, listOf("2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305", "aes-128-gcm", "aes-256-gcm", "chacha20-ietf-poly1305", "none")),
        FieldSpec("password", "密码"), FieldSpec("plugin", "插件"), FieldSpec("plugin_opts", "插件选项"),
        FieldSpec("network", "网络", FieldKind.ENUM, listOf("tcp", "udp")),
        FieldSpec("udp_over_tcp", "UDP over TCP", FieldKind.BOOL))
    "snell" -> listOf(
        FieldSpec("version", "版本", FieldKind.NUMBER), FieldSpec("psk", "PSK"), FieldSpec("userkey", "UserKey"),
        FieldSpec("reuse", "连接复用", FieldKind.BOOL),
        FieldSpec("obfs_mode", "混淆", FieldKind.ENUM, listOf("http", "tls")), FieldSpec("obfs_host", "混淆 Host"))
    "socks" -> listOf(
        FieldSpec("version", "版本", FieldKind.ENUM, listOf("4", "4a", "5")),
        FieldSpec("username", "用户名"), FieldSpec("password", "密码"))
    "http" -> listOf(
        FieldSpec("username", "用户名"), FieldSpec("password", "密码"), FieldSpec("path", "路径"),
        FieldSpec("headers", "Headers", FieldKind.HEADERS))
    "vmess" -> listOf(
        FieldSpec("uuid", "UUID"), FieldSpec("security", "加密", FieldKind.ENUM, listOf("auto", "none", "zero", "aes-128-gcm", "chacha20-poly1305")),
        FieldSpec("alter_id", "AlterId", FieldKind.NUMBER), FieldSpec("packet_encoding", "包编码", FieldKind.ENUM, listOf("packetaddr", "xudp")),
        FieldSpec("global_padding", "全局填充", FieldKind.BOOL), FieldSpec("authenticated_length", "认证长度", FieldKind.BOOL),
        FieldSpec("network", "网络", FieldKind.ENUM, listOf("tcp", "udp")))
    "vless" -> listOf(
        FieldSpec("uuid", "UUID"), FieldSpec("flow", "Flow", FieldKind.ENUM, listOf("xtls-rprx-vision")),
        FieldSpec("packet_encoding", "包编码", FieldKind.ENUM, listOf("packetaddr", "xudp")),
        FieldSpec("network", "网络", FieldKind.ENUM, listOf("tcp", "udp")))
    "trojan" -> listOf(FieldSpec("password", "密码"), FieldSpec("network", "网络", FieldKind.ENUM, listOf("tcp", "udp")))
    "hysteria" -> listOf(
        FieldSpec("version", "版本", FieldKind.NUMBER), FieldSpec("auth_str", "认证字符串"),
        FieldSpec("up_mbps", "上行 Mbps", FieldKind.NUMBER), FieldSpec("down_mbps", "下行 Mbps", FieldKind.NUMBER),
        FieldSpec("obfs", "混淆密码"), FieldSpec("network", "网络", FieldKind.ENUM, listOf("tcp", "udp")))
    "hysteria2" -> listOf(
        FieldSpec("password", "密码"), FieldSpec("up_mbps", "上行 Mbps", FieldKind.NUMBER),
        FieldSpec("down_mbps", "下行 Mbps", FieldKind.NUMBER),
        FieldSpec("obfs.type", "混淆类型", FieldKind.ENUM, listOf("salamander", "gecko")), FieldSpec("obfs.password", "混淆密码"),
        FieldSpec("network", "网络", FieldKind.ENUM, listOf("tcp", "udp")))
    "tuic" -> listOf(
        FieldSpec("uuid", "UUID"), FieldSpec("password", "密码"),
        FieldSpec("congestion_control", "拥塞控制", FieldKind.ENUM, listOf("cubic", "new_reno", "bbr")),
        FieldSpec("udp_relay_mode", "UDP 中继", FieldKind.ENUM, listOf("native", "quic")),
        FieldSpec("zero_rtt_handshake", "0-RTT", FieldKind.BOOL), FieldSpec("heartbeat", "心跳"),
        FieldSpec("network", "网络", FieldKind.ENUM, listOf("tcp", "udp")))
    "anytls" -> listOf(
        FieldSpec("password", "密码"), FieldSpec("idle_session_check_interval", "空闲检查间隔"),
        FieldSpec("idle_session_timeout", "空闲超时"), FieldSpec("min_idle_session", "最小空闲会话", FieldKind.NUMBER))
    "shadowtls" -> listOf(
        FieldSpec("version", "版本", FieldKind.NUMBER), FieldSpec("password", "密码"),
        FieldSpec("handshake_detour", "握手前置代理"))
    "naive" -> listOf(
        FieldSpec("username", "用户名"), FieldSpec("password", "密码"),
        FieldSpec("extra_headers", "额外 Headers", FieldKind.HEADERS),
        FieldSpec("insecure_concurrency", "不安全并发", FieldKind.NUMBER))
    "ssh" -> listOf(
        FieldSpec("user", "用户"), FieldSpec("password", "密码"), FieldSpec("private_key", "私钥"),
        FieldSpec("private_key_passphrase", "私钥口令"), FieldSpec("host_key", "Host Key", FieldKind.LIST),
        FieldSpec("client_version", "客户端版本"))
    "cns" -> listOf(
        FieldSpec("key", "Key（目标地址头名）"), FieldSpec("password", "密码（XOR）"),
        FieldSpec("flag", "UDP 标记"), FieldSpec("network", "网络", FieldKind.ENUM, listOf("tcp", "udp")),
        FieldSpec("headers", "Headers", FieldKind.HEADERS))
    else -> listOf(FieldSpec("executable_path", "可执行文件路径"), FieldSpec("extra_args", "额外参数", FieldKind.LIST))
}

private fun tlsFields(type: String): List<FieldSpec> = buildList {
    add(FieldSpec("tls.server_name", "SNI"))
    add(FieldSpec("tls.insecure", "跳过证书验证", FieldKind.BOOL))
    add(FieldSpec("tls.alpn", "ALPN", FieldKind.LIST))
    add(FieldSpec("tls.utls.fingerprint", "uTLS 指纹", FieldKind.ENUM,
        listOf("chrome", "firefox", "edge", "safari", "360", "qq", "ios", "android", "random", "randomized")))
    if (type == "vless") {
        add(FieldSpec("tls.reality.enabled", "Reality", FieldKind.BOOL))
        add(FieldSpec("tls.reality.public_key", "Reality 公钥"))
        add(FieldSpec("tls.reality.short_id", "Reality ShortId"))
    }
}

private fun transportFields(): List<FieldSpec> = listOf(
    FieldSpec("transport.type", "传输类型", FieldKind.ENUM, listOf("ws", "grpc", "http", "httpupgrade", "quic", "xhttp")),
    FieldSpec("transport.path", "路径"), FieldSpec("transport.host", "Host", FieldKind.LIST),
    FieldSpec("transport.service_name", "gRPC 服务名"), FieldSpec("transport.headers", "Headers", FieldKind.HEADERS),
)

@Composable
internal fun NodeForm(config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit) {
    val existing = index?.let { config.nodes.getOrNull(it) }
    var type by remember { mutableStateOf(existing?.optString("type")?.ifEmpty { "vless" } ?: "vless") }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    var tlsOn by remember { mutableStateOf(existing?.optJSONObject("tls")?.optBoolean("enabled") ?: (type in tlsRequired)) }
    val joinGroups = remember {
        mutableStateListOf<String>().also { list ->
            val tag = existing?.optString("tag") ?: ""
            config.groups.forEach { group ->
                val members = group.optJSONArray("outbounds")
                if (tag.isNotEmpty() && members != null && (0 until members.length()).any { members.optString(it) == tag }) {
                    list.add(group.optString("tag"))
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        val base = existing ?: JSONObject()
        values["tag"] = base.optString("tag"); values["server"] = base.optString("server")
        values["server_port"] = if (base.has("server_port")) base.optInt("server_port").toString()
            else if (type == "ssh") "22" else "443"
        values["detour"] = base.optString("detour")
        val specs = protocolFields(type) + tlsFields(type) + transportFields()
        loadFields(base, specs, values, bools, headers)
        if (existing != null && type == "vmess" && !base.has("security")) values["security"] = ""
    }
    FormScaffold(if (existing == null) "新建节点" else "编辑节点", onClose, onDone = {
        val root = config.root.deepCopy()
        val outbounds = root.ensureArray("outbounds")
        val node = existing?.deepCopy() ?: JSONObject()
        // Drop fields of other protocols so switching type leaves no stale keys.
        val keep = setOf("tag", "type", "server", "server_port", "detour")
        val known = nodeProtocols.flatMap { protocolFields(it) }.map { it.key.substringBefore(".") }.toSet() +
            setOf("tls", "transport", "domain_resolver", "bind_interface", "routing_mark", "reuse_addr", "connect_timeout", "tcp_fast_open", "tcp_multi_path", "udp_fragment", "network_strategy", "network_type", "fallback_network_type", "fallback_delay")
        known.filter { it !in keep }.forEach { node.remove(it) }
        node.put("type", type)
        node.put("tag", values["tag"].orEmpty().trim())
        node.put("server", values["server"].orEmpty().trim())
        node.put("server_port", values["server_port"].orEmpty().trim().toIntOrNull() ?: 443)
        val detour = values["detour"].orEmpty().trim()
        if (detour.isEmpty()) node.remove("detour") else node.put("detour", detour)
        applyFields(node, protocolFields(type), values, bools, headers)
        if (type in tlsCapable && tlsOn) {
            node.ensureObject("tls").put("enabled", true)
            applyFields(node, tlsFields(type), values, bools, headers)
            if (bools["tls.reality.enabled"] == true) node.optJSONObject("tls")?.ensureObject("reality")?.put("enabled", true)
        } else node.remove("tls")
        if (type in transportCapable && values["transport.type"].orEmpty().isNotEmpty()) {
            applyFields(node, transportFields(), values, bools, headers)
        } else node.remove("transport")
        if (existing == null) outbounds.put(node) else {
            val tag = existing.optString("tag")
            for (i in 0 until outbounds.length()) {
                if (outbounds.optJSONObject(i)?.optString("tag") == tag) { outbounds.put(i, node); break }
            }
        }
        // Join-group checkboxes: only checked groups gain the node, unchecked lose it.
        val newTag = node.optString("tag")
        root.optJSONArray("outbounds").toObjects()
            .filter { it.optString("type") in setOf("selector", "urltest", "loadbalance") }
            .forEach { group ->
                val members = group.ensureArray("outbounds")
                val current = (0 until members.length()).map { members.optString(it) }.toMutableList()
                current.remove(existing?.optString("tag") ?: newTag)
                if (group.optString("tag") in joinGroups && newTag !in current) current.add(newTag)
                group.put("outbounds", JSONArray().also { arr -> current.forEach { arr.put(it) } })
            }
        onSave(root)
    }) {
        GroupTitle("节点")
        StashCard {
            DropdownRow("协议", nodeProtocols, nodeProtocols.indexOf(type).coerceAtLeast(0),
                descriptions = nodeProtocols.map { protocolMeta[it].orEmpty() }) { index ->
                type = nodeProtocols[index]
                tlsOn = type in tlsRequired
                if (type == "ssh" && values["server_port"].isNullOrEmpty()) values["server_port"] = "22"
            }
            Hairline()
            FieldRows(listOf(
                FieldSpec("tag", "名称", placeholder = "必填"),
                FieldSpec("server", "服务器", placeholder = "必填"),
                FieldSpec("server_port", "端口", FieldKind.NUMBER, placeholder = "必填"),
            ), values, bools, headers)
        }
        GroupTitle("协议")
        StashCard { FieldRows(protocolFields(type), values, bools, headers) }
        if (type in tlsCapable) {
            GroupTitle("TLS")
            StashCard {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("启用 TLS", fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f))
                    IosSwitch(tlsOn) { tlsOn = it }
                }
                if (tlsOn) { Hairline(); FieldRows(tlsFields(type), values, bools, headers) }
            }
        }
        if (type in transportCapable) {
            GroupTitle("传输")
            StashCard { FieldRows(transportFields(), values, bools, headers) }
        }
        GroupTitle("路由")
        StashCard {
            val detourOptions = (config.nodes + config.groups).map { it.optString("tag") }
                .filter { it.isNotEmpty() && it != values["tag"] } + listOf("direct")
            FieldRows(listOf(FieldSpec("detour", "前置代理", FieldKind.ENUM, detourOptions)), values, bools, headers)
        }
        CheckRows("加入策略组", config.groups.map { it.optString("tag") }, joinGroups.toMutableSet().also {
            // bridge snapshot set back into observable list on toggle via recomposition key
            LaunchedEffect(it.toList()) { }
        }.let { snapshot ->
            remember(snapshot) { object : MutableSet<String> by snapshot {
                override fun add(element: String): Boolean { joinGroups.add(element); return snapshot.add(element) }
                override fun remove(element: String): Boolean { joinGroups.remove(element); return snapshot.remove(element) }
            } }
        })
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- provider / subscription form ----------
internal fun providerFields(type: String): List<FieldSpec> = buildList {
    if (type == "remote") {
        add(FieldSpec("url", "订阅链接", placeholder = "https://…"))
        add(FieldSpec("user_agent", "User-Agent"))
        add(FieldSpec("update_interval", "自动更新间隔", placeholder = "如 6h，-1s 关闭"))
        add(FieldSpec("include", "包含关键词（正则）"))
        add(FieldSpec("exclude", "排除关键词（正则）"))
    }
    add(FieldSpec("path", if (type == "local") "文件路径" else "缓存路径"))
    add(FieldSpec("download_detour", "下载前置代理"))
    add(FieldSpec("health_check.enabled", "健康检查", FieldKind.BOOL))
    add(FieldSpec("health_check.interval", "检查间隔", placeholder = "如 5m"))
    add(FieldSpec("health_check.url", "检查链接"))
}

@Composable
internal fun ProviderForm(config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit) {
    val existing = index?.let { config.providers.getOrNull(it) }
    var type by remember { mutableStateOf(existing?.optString("type")?.ifEmpty { "remote" } ?: "remote") }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    val joinGroups = remember {
        mutableStateListOf<String>().also { list ->
            val tag = existing?.optString("tag") ?: ""
            config.groups.forEach { group ->
                val refs = group.optJSONArray("providers")
                if (tag.isNotEmpty() && refs != null && (0 until refs.length()).any { refs.optString(it) == tag }) {
                    list.add(group.optString("tag"))
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        val base = existing ?: JSONObject()
        values["tag"] = base.optString("tag")
        loadFields(base, providerFields("remote") + providerFields("local"), values, bools, headers)
    }
    FormScaffold(if (existing == null) "新建代理集" else "编辑代理集", onClose, onDone = {
        val root = config.root.deepCopy()
        val providers = root.ensureArray("providers")
        val provider = existing?.deepCopy() ?: JSONObject()
        provider.put("type", type)
        provider.put("tag", values["tag"].orEmpty().trim())
        applyFields(provider, providerFields(type), values, bools, headers)
        if (type != "remote") listOf("url", "user_agent", "update_interval", "include", "exclude").forEach { provider.remove(it) }
        if (existing == null) providers.put(provider) else providers.put(index, provider)
        val newTag = provider.optString("tag")
        root.optJSONArray("outbounds").toObjects()
            .filter { it.optString("type") in setOf("selector", "urltest", "loadbalance") }
            .forEach { group ->
                val refs = group.ensureArray("providers")
                val current = (0 until refs.length()).map { refs.optString(it) }.toMutableList()
                current.remove(existing?.optString("tag") ?: newTag)
                if (group.optString("tag") in joinGroups && newTag !in current) current.add(newTag)
                if (current.isEmpty()) group.remove("providers")
                else group.put("providers", JSONArray().also { arr -> current.forEach { arr.put(it) } })
            }
        onSave(root)
    }) {
        GroupTitle("代理集")
        StashCard {
            DropdownRow("类型", listOf("订阅链接", "本地文件"), if (type == "remote") 0 else 1) {
                type = if (it == 0) "remote" else "local"
            }
            Hairline()
            FieldRows(listOf(FieldSpec("tag", "名称", placeholder = "必填")), values, bools, headers)
        }
        GroupTitle("订阅")
        StashCard { FieldRows(providerFields(type), values, bools, headers) }
        GroupNote("所有字段可选，空白不写入。")
        CheckRows("加入策略组", config.groups.map { it.optString("tag") }, joinGroups.toMutableSet().let { snapshot ->
            remember(snapshot) { object : MutableSet<String> by snapshot {
                override fun add(element: String): Boolean { joinGroups.add(element); return snapshot.add(element) }
                override fun remove(element: String): Boolean { joinGroups.remove(element); return snapshot.remove(element) }
            } }
        })
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- group form ----------
@Composable
internal fun GroupForm(config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit) {
    val existing = index?.let { config.groups.getOrNull(it) }
    var type by remember { mutableStateOf(existing?.optString("type")?.ifEmpty { "selector" } ?: "selector") }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    val members = remember {
        mutableStateListOf<String>().also { list ->
            existing?.optJSONArray("outbounds")?.let { arr -> (0 until arr.length()).forEach { list.add(arr.optString(it)) } }
        }
    }
    val providerRefs = remember {
        mutableStateListOf<String>().also { list ->
            existing?.optJSONArray("providers")?.let { arr -> (0 until arr.length()).forEach { list.add(arr.optString(it)) } }
        }
    }
    val specs = listOf(
        FieldSpec("default", "默认节点"), FieldSpec("url", "测速链接"),
        FieldSpec("interval", "测速间隔", placeholder = "如 3m"), FieldSpec("tolerance", "容差 ms", FieldKind.NUMBER),
        FieldSpec("idle_timeout", "空闲超时"), FieldSpec("interrupt_exist_connections", "切换断开连接", FieldKind.BOOL),
        FieldSpec("use_all_providers", "引用全部代理集", FieldKind.BOOL),
    )
    LaunchedEffect(Unit) {
        values["tag"] = existing?.optString("tag") ?: ""
        loadFields(existing ?: JSONObject(), specs, values, bools, headers)
    }
    FormScaffold(if (existing == null) "新建策略组" else "编辑策略组", onClose, onDone = {
        val root = config.root.deepCopy()
        val outbounds = root.ensureArray("outbounds")
        val group = existing?.deepCopy() ?: JSONObject()
        group.put("type", type)
        group.put("tag", values["tag"].orEmpty().trim())
        group.put("outbounds", JSONArray().also { arr -> members.forEach { arr.put(it) } })
        if (providerRefs.isEmpty()) group.remove("providers")
        else group.put("providers", JSONArray().also { arr -> providerRefs.forEach { arr.put(it) } })
        applyFields(group, specs, values, bools, headers)
        if (existing == null) outbounds.put(group) else {
            val tag = existing.optString("tag")
            for (i in 0 until outbounds.length()) {
                if (outbounds.optJSONObject(i)?.optString("tag") == tag) { outbounds.put(i, group); break }
            }
        }
        onSave(root)
    }) {
        GroupTitle("策略组")
        StashCard {
            DropdownRow("类型", listOf("selector", "urltest", "loadbalance"),
                listOf("selector", "urltest", "loadbalance").indexOf(type).coerceAtLeast(0)) {
                type = listOf("selector", "urltest", "loadbalance")[it]
            }
            Hairline()
            FieldRows(listOf(FieldSpec("tag", "名称", placeholder = "必填")), values, bools, headers)
        }
        val memberOptions = (config.nodes.map { it.optString("tag") } +
            config.groups.map { it.optString("tag") }.filter { it != values["tag"] } +
            listOf("direct", "block")).filter { it.isNotEmpty() }.distinct()
        CheckRows("成员节点", memberOptions, members.toMutableSet().let { snapshot ->
            remember(snapshot) { object : MutableSet<String> by snapshot {
                override fun add(element: String): Boolean { members.add(element); return snapshot.add(element) }
                override fun remove(element: String): Boolean { members.remove(element); return snapshot.remove(element) }
            } }
        })
        CheckRows("代理集", config.providers.map { it.optString("tag") }, providerRefs.toMutableSet().let { snapshot ->
            remember(snapshot) { object : MutableSet<String> by snapshot {
                override fun add(element: String): Boolean { providerRefs.add(element); return snapshot.add(element) }
                override fun remove(element: String): Boolean { providerRefs.remove(element); return snapshot.remove(element) }
            } }
        })
        GroupTitle("选项")
        StashCard { FieldRows(specs, values, bools, headers) }
        Spacer(Modifier.height(24.dp))
    }
}


// ---------- recursive rule condition tree ----------
// A rule condition is a tree: a leaf holds one (or several parallel)
// condition keys, a logical node holds mode + child conditions, and
// children may themselves be logical. The old form flattened one level,
// so and[wifi, or[keyword, rule_set]] lost the inner or entirely.
internal data class CondEntry(val key: String, val value: String, val scalar: Boolean = false)

internal data class RuleCondData(
    val key: String,
    val mode: String = "and",
    val value: String = "",
    val scalar: Boolean = false,
    val invert: Boolean = false,
    val children: List<RuleCondData> = emptyList(),
    val extraEntries: List<CondEntry> = emptyList(),
    val rawExtra: JSONObject? = null,
)

private val boolCondKeys = setOf(
    "ip_is_private", "source_ip_is_private", "network_is_expensive", "network_is_constrained",
)

internal fun parseRuleCond(obj: JSONObject, conditionTypes: List<String>): RuleCondData {
    val raw = obj.deepCopy()
    val invert = obj.optBoolean("invert")
    raw.remove("type"); raw.remove("mode"); raw.remove("rules"); raw.remove("invert")
    if (obj.optString("type") == "logical") {
        return RuleCondData(
            key = "logical",
            mode = obj.optString("mode").ifEmpty { "and" },
            invert = invert,
            children = obj.optJSONArray("rules").toObjects().map { parseRuleCond(it, conditionTypes) },
            rawExtra = raw.takeIf { it.length() > 0 },
        )
    }
    val present = conditionTypes.filter { it != "logical" && obj.has(it) }
    present.forEach { raw.remove(it) }
    fun entry(key: String): CondEntry {
        val value = obj.opt(key)
        val scalar = value !is JSONArray && key !in boolCondKeys && key != "ip_version"
        return CondEntry(key, valueToText(value), scalar)
    }
    if (present.isEmpty()) {
        return RuleCondData(key = "none", invert = invert,
            rawExtra = raw.takeIf { it.length() > 0 })
    }
    val first = entry(present.first())
    return RuleCondData(
        key = first.key, value = first.value, scalar = first.scalar, invert = invert,
        extraEntries = present.drop(1).map { entry(it) },
        rawExtra = raw.takeIf { it.length() > 0 },
    )
}

private fun condValueJson(entry: CondEntry): Any? = when {
    entry.value.isBlank() && entry.key !in boolCondKeys -> null
    entry.key in boolCondKeys -> entry.value.trim() != "false"
    entry.key == "ip_version" -> entry.value.trim().toIntOrNull() ?: 4
    entry.key in setOf("port", "source_port", "query_type") -> {
        val items = entry.value.split(",", "\n").map { it.trim() }.filter { it.isNotEmpty() }
        JSONArray().also { arr ->
            items.forEach { item -> item.toIntOrNull()?.let { arr.put(it) } ?: arr.put(item) }
        }
    }
    entry.scalar -> entry.value.trim()
    else -> textToArray(entry.value)
}

internal fun buildRuleCond(data: RuleCondData): JSONObject {
    val obj = data.rawExtra?.deepCopy() ?: JSONObject()
    if (data.key == "logical") {
        obj.put("type", "logical")
        obj.put("mode", data.mode.ifEmpty { "and" })
        obj.put("rules", JSONArray().also { arr ->
            data.children.forEach { arr.put(buildRuleCond(it)) }
        })
    } else if (data.key != "none") {
        (listOf(CondEntry(data.key, data.value, data.scalar)) + data.extraEntries).forEach { entry ->
            condValueJson(entry)?.let { obj.put(entry.key, it) }
        }
    }
    if (data.invert) obj.put("invert", true)
    return obj
}

internal class CondEntryState(entry: CondEntry) {
    var key by mutableStateOf(entry.key)
    var value by mutableStateOf(entry.value)
    var scalar = entry.scalar
    fun toEntry() = CondEntry(key, value, scalar)
}

internal class CondState(data: RuleCondData) {
    var key by mutableStateOf(data.key)
    var mode by mutableStateOf(data.mode)
    var value by mutableStateOf(data.value)
    var scalar = data.scalar
    var invert by mutableStateOf(data.invert)
    val children = mutableStateListOf<CondState>().also { list ->
        data.children.forEach { list.add(CondState(it)) }
    }
    val extraEntries = mutableStateListOf<CondEntryState>().also { list ->
        data.extraEntries.forEach { list.add(CondEntryState(it)) }
    }
    private val rawExtra = data.rawExtra
    fun restore(data: RuleCondData) {
        key = data.key; mode = data.mode; value = data.value; scalar = data.scalar
        invert = data.invert
        children.clear(); data.children.forEach { children.add(CondState(it)) }
        extraEntries.clear(); data.extraEntries.forEach { extraEntries.add(CondEntryState(it)) }
    }
    fun toData(): RuleCondData = RuleCondData(
        key = key, mode = mode, value = value, scalar = scalar, invert = invert,
        children = children.map { it.toData() },
        extraEntries = extraEntries.map { it.toEntry() },
        rawExtra = rawExtra,
    )
}

// ---------- rule form: four-page flow ----------
// 1) Rule page: 已启用 / 类型 / 值（条件列表）/ 目标 / 备注（仅本机）
// 2) Condition page: 类型行 + 说明 + 值, opened by 添加条件 or tapping
//    a condition row (value on top, type as small grey text, chevron).
// 3) Condition-type full-screen picker, opened from the type row.
// 4) Back on the rule page the condition shows value-over-type.
// Nested logical conditions recurse through the same pages with plain
// indentation only: no red crosses, no thick vertical bars; long-press
// a condition row to delete it. A new rule starts blank (logical and,
// no conditions) instead of pre-filled empty domain_suffix rows.

internal fun condTypeLabel(key: String): String = when (key) {
    "logical" -> "逻辑组合"
    "none" -> "无条件"
    else -> conditionMeta[key]?.second ?: key
}

internal fun condDisplayValue(state: CondState): String = when {
    state.key == "logical" -> if (state.mode == "or") "任一条件命中" else "同时满足多个条件"
    state.key == "none" -> "无条件"
    state.key in boolCondKeys -> if (state.value.trim() == "false") "否" else "是"
    state.value.isBlank() -> "未填写"
    state.key == "network" -> state.value.trim().uppercase()
    else -> state.value.trim()
}

private val condEnumOptions: Map<String, List<String>> = mapOf(
    "network" to listOf("tcp", "udp", "icmp"),
    "protocol" to listOf("tls", "http", "quic", "dns", "stun", "bittorrent", "dtls", "ssh", "rdp", "ntp"),
    "network_type" to listOf("wifi", "cellular", "ethernet", "other"),
    "clash_mode" to listOf("Rule", "Global", "Direct"),
    "ip_version" to listOf("4", "6"),
    "query_type" to listOf("A", "AAAA", "CNAME", "MX", "TXT", "HTTPS", "SVCB", "PTR", "SRV", "NS"),
)

/** Local-only rule metadata: remarks and disabled rules never enter the
 *  config JSON (the kernel rejects unknown rule fields), so a disabled
 *  rule is removed from the config and kept here until re-enabled. */
internal object RuleMetaStore {
    data class DisabledRule(val rule: JSONObject, val remark: String, val index: Int)

    private fun prefs(context: Context) =
        context.getSharedPreferences("sbr_rule_meta", Context.MODE_PRIVATE)

    private fun hash(rule: JSONObject): String =
        MessageDigest.getInstance("SHA-256").digest(rule.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun remark(context: Context, kind: String, rule: JSONObject): String =
        prefs(context).getString("remark:$kind:${hash(rule)}", "") ?: ""

    fun saveRemark(context: Context, kind: String, rule: JSONObject, remark: String) {
        val key = "remark:$kind:${hash(rule)}"
        prefs(context).edit().apply {
            if (remark.isBlank()) remove(key) else putString(key, remark)
        }.apply()
    }

    fun disabled(context: Context, kind: String): List<DisabledRule> {
        val raw = prefs(context).getString("disabled:$kind", null) ?: return emptyList()
        return runCatching {
            JSONArray(raw).toObjects().map {
                DisabledRule(it.optJSONObject("rule") ?: JSONObject(),
                    it.optString("remark"), it.optInt("index"))
            }
        }.getOrDefault(emptyList())
    }

    fun saveDisabled(context: Context, kind: String, rules: List<DisabledRule>) {
        val array = JSONArray()
        rules.forEach {
            array.put(JSONObject().put("rule", it.rule).put("remark", it.remark).put("index", it.index))
        }
        prefs(context).edit().putString("disabled:$kind", array.toString()).apply()
    }
}

/**
 * Clash-mode switching only affects rules carrying a clash_mode
 * condition: the kernel builds its mode list from those rules and
 * silently ignores SetMode for anything else. That was why the home
 * capsule menu changed nothing. Inject Global/Direct rules (after the
 * leading sniff / hijack-dns system rules) the first time the user
 * switches mode, unless the config already defines them. Returns
 * false when Global is requested but no group exists to route to.
 */
internal fun ensureClashModeRules(root: JSONObject, globalOutbound: String?): Boolean {
    val route = root.ensureObject("route")
    val rules = route.ensureArray("rules")
    val existing = mutableSetOf<String>()
    rules.toObjects().forEach { rule ->
        when (val value = rule.opt("clash_mode")) {
            is JSONArray -> (0 until value.length()).forEach { existing.add(value.optString(it)) }
            is String -> existing.add(value)
        }
    }
    val outbounds = root.ensureArray("outbounds")
    if (outbounds.toObjects().none { it.optString("tag") == "direct" }) {
        outbounds.put(JSONObject().put("type", "direct").put("tag", "direct"))
    }
    val additions = mutableListOf<JSONObject>()
    if ("Global" !in existing) {
        if (globalOutbound.isNullOrBlank()) return false
        additions.add(JSONObject().put("clash_mode", "Global")
            .put("action", "route").put("outbound", globalOutbound))
    }
    if ("Direct" !in existing) {
        additions.add(JSONObject().put("clash_mode", "Direct")
            .put("action", "route").put("outbound", "direct"))
    }
    if (additions.isEmpty()) return true
    var insertAt = 0
    while (insertAt < rules.length()) {
        val action = rules.optJSONObject(insertAt)?.optString("action")
        if (action == "sniff" || action == "hijack-dns") insertAt++ else break
    }
    val rebuilt = JSONArray()
    for (i in 0 until rules.length()) {
        if (i == insertAt) additions.forEach { rebuilt.put(it) }
        rebuilt.put(rules.opt(i))
    }
    if (insertAt >= rules.length()) additions.forEach { rebuilt.put(it) }
    route.put("rules", rebuilt)
    return true
}

private sealed class CondPageTarget {
    class EditNode(val state: CondState) : CondPageTarget()
    class AddNode(val parent: CondState?) : CondPageTarget() // null parent = wrap root
    class EditExtra(val entry: CondEntryState) : CondPageTarget()
    class AddExtra(val parent: CondState) : CondPageTarget()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConditionRow(
    value: String, typeLabel: String, depth: Int,
    onClick: () -> Unit, onLongPress: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(start = 16.dp + (depth * 16).dp, end = 16.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(value, fontSize = 16.sp, color = StashColors.text,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(typeLabel, fontSize = 13.sp, color = StashColors.secondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        Text("›", color = Color(0xFFC7C7CC), fontSize = 18.sp)
    }
}

@Composable
private fun AddConditionRow(depth: Int, label: String = "添加条件", onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }
            .padding(start = 16.dp + (depth * 16).dp, end = 16.dp, top = 13.dp, bottom = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("＋", color = StashColors.blue, fontSize = 17.sp)
        Spacer(Modifier.width(14.dp))
        Text(label, color = StashColors.blue, fontSize = 16.sp)
    }
}

/** Condition rows of a logical node, recursing into nested logicals. */
@Composable
private fun ConditionRows(
    parent: CondState, depth: Int,
    onEdit: (CondState) -> Unit, onAddTo: (CondState) -> Unit,
) {
    parent.children.forEachIndexed { index, child ->
        if (index > 0) Hairline()
        ConditionRow(condDisplayValue(child), condTypeLabel(child.key), depth,
            onClick = { onEdit(child) },
            onLongPress = { parent.children.removeAt(index) })
        if (child.key == "logical") {
            ConditionRows(child, depth + 1, onEdit, onAddTo)
            Hairline()
            AddConditionRow(depth + 1) { onAddTo(child) }
        }
    }
}

/** Page 2/3 host: edit or add one condition; type row opens page 3. */
@Composable
private fun ConditionPage(
    initial: CondState, options: List<String>, isNew: Boolean,
    onDismiss: () -> Unit, onConfirm: (CondState) -> Unit,
) {
    val state = remember { CondState(initial.toData()) }
    var showTypePicker by remember { mutableStateOf(false) }
    var childTarget by remember { mutableStateOf<CondPageTarget?>(null) }
    if (showTypePicker) {
        FullScreenPicker(
            title = "条件类型",
            options = options.map { condTypeLabel(it) },
            descriptions = options.map { conditionMeta[it]?.third.orEmpty() },
            groups = options.map { conditionMeta[it]?.first.orEmpty() },
            selectedIndex = options.indexOf(state.key),
            onDismiss = { showTypePicker = false },
            onSelect = { index ->
                showTypePicker = false
                val key = options[index]
                if (key != state.key) {
                    state.key = key
                    state.value = condEnumOptions[key]?.firstOrNull() ?: ""
                    state.scalar = false
                    if (key != "logical") state.children.clear()
                    if (key == "logical") state.extraEntries.clear()
                }
            },
        )
    }
    when (val target = childTarget) {
        is CondPageTarget.EditNode -> ConditionPage(target.state, options, false,
            onDismiss = { childTarget = null },
            onConfirm = { edited -> target.state.restore(edited.toData()); childTarget = null })
        is CondPageTarget.AddNode -> ConditionPage(
            CondState(RuleCondData("domain_suffix")), options, true,
            onDismiss = { childTarget = null },
            onConfirm = { added -> target.parent?.children?.add(added); childTarget = null })
        is CondPageTarget.EditExtra -> ExtraConditionPage(target.entry, options, false,
            onDismiss = { childTarget = null },
            onConfirm = { edited ->
                target.entry.key = edited.key; target.entry.value = edited.value
                target.entry.scalar = edited.scalar; childTarget = null
            })
        is CondPageTarget.AddExtra -> ExtraConditionPage(
            CondEntryState(CondEntry("domain_suffix", "")), options, true,
            onDismiss = { childTarget = null },
            onConfirm = { added -> target.parent.extraEntries.add(added); childTarget = null })
        null -> Unit
    }
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(StashColors.background)) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    .padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Box(Modifier.fillMaxWidth()) {
                    IconCapsule(MiuixIcons.Back, "返回") { onDismiss() }
                    Text("条件", fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        color = StashColors.text, modifier = Modifier.align(Alignment.Center))
                    Box(Modifier.align(Alignment.CenterEnd)) {
                        Capsule(if (isNew) "添加" else "完成") {
                            when {
                                state.key == "logical" && state.children.isEmpty() ->
                                    Snack.show("请至少添加一个条件")
                                state.key != "logical" && state.key != "none" &&
                                    state.key !in boolCondKeys && state.value.isBlank() ->
                                    Snack.show("请填写条件值")
                                else -> onConfirm(state)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                StashCard {
                    FormRow("类型", condTypeLabel(state.key), chevron = true) { showTypePicker = true }
                }
                GroupNote(conditionMeta[state.key]?.third?.substringAfter("· ")?.trim()
                    ?: "匹配全部流量。")
                if (state.key == "logical") {
                    GroupTitle("值")
                    StashCard {
                        DropdownRow("逻辑", listOf("同时满足多个条件", "任一条件命中"),
                            if (state.mode == "or") 1 else 0) {
                            state.mode = if (it == 1) "or" else "and"
                        }
                        if (state.children.isNotEmpty()) {
                            Hairline()
                            ConditionRows(state, 0,
                                onEdit = { childTarget = CondPageTarget.EditNode(it) },
                                onAddTo = { childTarget = CondPageTarget.AddNode(it) })
                        }
                        Hairline()
                        AddConditionRow(0) { childTarget = CondPageTarget.AddNode(state) }
                    }
                    GroupNote(if (state.mode == "or") "任一条件命中即可。长按条件可删除。"
                        else "所有条件都需匹配。长按条件可删除。")
                } else if (state.key != "none") {
                    GroupTitle("值")
                    StashCard {
                        when {
                            state.key in boolCondKeys -> Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("值", fontSize = 16.sp, color = StashColors.text,
                                    modifier = Modifier.weight(1f))
                                IosSwitch(state.value.trim() != "false") {
                                    state.value = if (it) "true" else "false"
                                }
                            }
                            condEnumOptions[state.key] != null -> {
                                val enumOptions = condEnumOptions.getValue(state.key)
                                DropdownRow("值", enumOptions,
                                    enumOptions.indexOf(state.value.trim()).coerceAtLeast(0)) {
                                    state.value = enumOptions[it]
                                }
                            }
                            else -> Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("值", fontSize = 16.sp, color = StashColors.text)
                                Spacer(Modifier.width(12.dp))
                                BasicField(state.value, "逗号分隔", Modifier.weight(1f)) {
                                    state.value = it
                                }
                            }
                        }
                        state.extraEntries.forEachIndexed { index, entry ->
                            Hairline()
                            ConditionRow(
                                if (entry.value.isBlank()) "未填写" else entry.value.trim(),
                                condTypeLabel(entry.key), 0,
                                onClick = { childTarget = CondPageTarget.EditExtra(entry) },
                                onLongPress = { state.extraEntries.removeAt(index) })
                        }
                        Hairline()
                        AddConditionRow(0, "添加并列条件") {
                            childTarget = CondPageTarget.AddExtra(state)
                        }
                    }
                    GroupNote("并列条件需同时匹配。长按条件可删除。")
                }
                Spacer(Modifier.height(16.dp))
                StashCard {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("反选 invert", fontSize = 16.sp, color = StashColors.text,
                            modifier = Modifier.weight(1f))
                        IosSwitch(state.invert) { state.invert = it }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** Parallel (extra) condition page: leaf only, no logical / invert. */
@Composable
private fun ExtraConditionPage(
    initial: CondEntryState, options: List<String>, isNew: Boolean,
    onDismiss: () -> Unit, onConfirm: (CondEntryState) -> Unit,
) {
    val leafOptions = options.filter { it != "logical" }
    val state = remember {
        CondState(RuleCondData(initial.key, value = initial.value, scalar = initial.scalar))
    }
    // Reuse the condition page without logical in the type picker; the
    // invert row it shows is dropped on confirm for parallel entries.
    ConditionPage(state, leafOptions, isNew, onDismiss = onDismiss) { edited ->
        onConfirm(CondEntryState(CondEntry(edited.key, edited.value, edited.scalar)))
    }
}

/** Page 1: rule page shared by route rules and DNS rules. */
@Composable
private fun RulePageScaffold(
    title: String, groupLabel: String, cond: CondState, options: List<String>,
    initialEnabled: Boolean, initialRemark: String,
    onClose: () -> Unit, onDone: (Boolean, String) -> Unit,
    targetContent: @Composable ColumnScope.() -> Unit,
) {
    var enabled by remember { mutableStateOf(initialEnabled) }
    var remark by remember { mutableStateOf(initialRemark) }
    var showRootTypePicker by remember { mutableStateOf(false) }
    var pageTarget by remember { mutableStateOf<CondPageTarget?>(null) }
    if (showRootTypePicker) {
        val rootOptions = listOf("同时满足多个条件", "任一条件命中")
        FullScreenPicker(
            title = "类型", options = rootOptions,
            descriptions = listOf("仅当列出的每个条件都匹配时命中。", "任一条件命中时命中。"),
            selectedIndex = if (cond.key == "logical" && cond.mode == "or") 1 else 0,
            onDismiss = { showRootTypePicker = false },
            onSelect = { index ->
                showRootTypePicker = false
                val mode = if (index == 1) "or" else "and"
                if (cond.key == "logical") {
                    cond.mode = mode
                } else {
                    // Wrap the current single condition into a logical.
                    val child = CondState(cond.toData())
                    cond.key = "logical"; cond.mode = mode; cond.value = ""
                    cond.invert = false; cond.extraEntries.clear()
                    cond.children.clear()
                    if (child.key != "none") cond.children.add(child)
                }
            },
        )
    }
    when (val target = pageTarget) {
        is CondPageTarget.EditNode -> ConditionPage(target.state, options, false,
            onDismiss = { pageTarget = null },
            onConfirm = { edited ->
                if (target.state === cond) cond.restore(edited.toData())
                else target.state.restore(edited.toData())
                pageTarget = null
            })
        is CondPageTarget.AddNode -> ConditionPage(
            CondState(RuleCondData("domain_suffix")), options, true,
            onDismiss = { pageTarget = null },
            onConfirm = { added ->
                val parent = target.parent
                if (parent != null) {
                    parent.children.add(added)
                } else {
                    // Root was a single condition: wrap both into logical and.
                    val child = CondState(cond.toData())
                    cond.key = "logical"; cond.mode = "and"; cond.value = ""
                    cond.invert = false; cond.extraEntries.clear(); cond.children.clear()
                    if (child.key != "none") cond.children.add(child)
                    cond.children.add(added)
                }
                pageTarget = null
            })
        is CondPageTarget.EditExtra -> ExtraConditionPage(target.entry, options, false,
            onDismiss = { pageTarget = null },
            onConfirm = { edited ->
                target.entry.key = edited.key; target.entry.value = edited.value
                target.entry.scalar = edited.scalar; pageTarget = null
            })
        is CondPageTarget.AddExtra -> ExtraConditionPage(
            CondEntryState(CondEntry("domain_suffix", "")), options, true,
            onDismiss = { pageTarget = null },
            onConfirm = { added -> target.parent.extraEntries.add(added); pageTarget = null })
        null -> Unit
    }
    FormScaffold(title, onClose, onDone = { onDone(enabled, remark) }) {
        GroupTitle(groupLabel)
        StashCard {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("已启用", fontSize = 16.sp, color = StashColors.text,
                    modifier = Modifier.weight(1f))
                IosSwitch(enabled) { enabled = it }
            }
            Hairline()
            FormRow("类型",
                if (cond.key == "logical") condDisplayValue(cond) else condTypeLabel(cond.key),
                chevron = true) { showRootTypePicker = true }
        }
        GroupNote(when {
            cond.key == "logical" && cond.mode == "or" -> "任一条件命中时命中。"
            cond.key == "logical" -> "仅当列出的每个条件都匹配时命中。"
            cond.key == "none" -> "无条件，匹配全部流量。"
            else -> conditionMeta[cond.key]?.third?.substringAfter("· ")?.trim() ?: ""
        })
        GroupTitle("值")
        StashCard {
            when {
                cond.key == "logical" -> {
                    if (cond.children.isNotEmpty()) {
                        ConditionRows(cond, 0,
                            onEdit = { pageTarget = CondPageTarget.EditNode(it) },
                            onAddTo = { pageTarget = CondPageTarget.AddNode(it) })
                        Hairline()
                    }
                    AddConditionRow(0) { pageTarget = CondPageTarget.AddNode(cond) }
                }
                cond.key == "none" -> AddConditionRow(0) {
                    pageTarget = CondPageTarget.AddNode(null)
                }
                else -> {
                    ConditionRow(condDisplayValue(cond), condTypeLabel(cond.key), 0,
                        onClick = { pageTarget = CondPageTarget.EditNode(cond) },
                        onLongPress = { cond.restore(RuleCondData("none")) })
                    cond.extraEntries.forEachIndexed { index, entry ->
                        Hairline()
                        ConditionRow(
                            if (entry.value.isBlank()) "未填写" else entry.value.trim(),
                            condTypeLabel(entry.key), 0,
                            onClick = { pageTarget = CondPageTarget.EditExtra(entry) },
                            onLongPress = { cond.extraEntries.removeAt(index) })
                    }
                    Hairline()
                    AddConditionRow(0) { pageTarget = CondPageTarget.AddNode(null) }
                }
            }
        }
        GroupNote(if (cond.key == "logical" && cond.mode == "or")
            "任一条件命中即可。长按条件可删除。"
            else "所有条件都需匹配。长按条件可删除。")
        targetContent()
        GroupTitle("备注")
        StashCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                StashTextField(remark, { remark = it },
                    label = "可选备注，仅保存在本机", singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
        }
        GroupNote("不会写进配置")
        Spacer(Modifier.height(24.dp))
    }
}

/** Applies an enabled/disabled save to the config root + local sidecar. */
private fun applyRuleSave(
    context: Context, kind: String, root: JSONObject, arrayPath: Pair<String, String>,
    rule: JSONObject, index: Int?, disabledIndex: Int?, enabled: Boolean, remark: String,
) {
    val array = root.ensureObject(arrayPath.first).ensureArray(arrayPath.second)
    val disabled = RuleMetaStore.disabled(context, kind).toMutableList()
    when {
        enabled -> {
            if (disabledIndex != null) {
                val entry = disabled.getOrNull(disabledIndex)
                if (entry != null) disabled.removeAt(disabledIndex)
                val insertAt = (entry?.index ?: array.length()).coerceIn(0, array.length())
                val rebuilt = JSONArray()
                for (i in 0 until array.length()) {
                    if (i == insertAt) rebuilt.put(rule)
                    rebuilt.put(array.opt(i))
                }
                if (insertAt >= array.length()) rebuilt.put(rule)
                root.ensureObject(arrayPath.first).put(arrayPath.second, rebuilt)
            } else if (index == null) {
                array.put(rule)
            } else {
                array.put(index, rule)
            }
            RuleMetaStore.saveRemark(context, kind, rule, remark)
        }
        disabledIndex != null -> {
            val entry = disabled.getOrNull(disabledIndex)
            val updated = RuleMetaStore.DisabledRule(rule, remark, entry?.index ?: array.length())
            if (entry != null) disabled[disabledIndex] = updated else disabled.add(updated)
        }
        else -> {
            if (index != null && index in 0 until array.length()) array.remove(index)
            disabled.add(RuleMetaStore.DisabledRule(rule, remark, index ?: array.length()))
        }
    }
    RuleMetaStore.saveDisabled(context, kind, disabled)
}

// ---------- route rule form ----------
internal val ruleConditionTypes = listOf(
    "domain", "domain_suffix", "domain_keyword", "domain_regex", "ip_cidr", "source_ip_cidr",
    "port", "port_range", "source_port", "source_port_range", "inbound", "network", "protocol",
    "client", "ip_version", "ip_is_private", "source_ip_is_private", "package_name", "package_name_regex",
    "auth_user", "clash_mode", "network_type", "network_is_expensive", "wifi_ssid", "wifi_bssid",
    "preferred_by", "rule_set", "logical",
)
internal val ruleActions = listOf("route", "reject", "sniff", "hijack-dns", "resolve")

@Composable
internal fun RuleForm(
    config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit,
    disabledIndex: Int? = null,
) {
    val context = LocalContext.current
    val disabledEntry = disabledIndex?.let { RuleMetaStore.disabled(context, "route").getOrNull(it) }
    val existing = disabledEntry?.rule ?: index?.let { config.rules.getOrNull(it) }
    val cond = remember {
        CondState(if (existing == null) RuleCondData("logical", mode = "and")
            else parseRuleCond(existing, ruleConditionTypes))
    }
    var action by remember { mutableStateOf(existing?.optString("action")?.ifEmpty { "route" } ?: "route") }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    LaunchedEffect(Unit) {
        values["outbound"] = existing?.optString("outbound") ?: ""
        values["timeout"] = existing?.optString("timeout") ?: ""
    }
    RulePageScaffold(
        title = if (existing == null) "添加规则" else "编辑规则",
        groupLabel = "规则", cond = cond, options = ruleConditionTypes,
        initialEnabled = disabledIndex == null,
        initialRemark = disabledEntry?.remark
            ?: existing?.let { RuleMetaStore.remark(context, "route", it) } ?: "",
        onClose = onClose,
        onDone = { enabled, remark ->
            val root = config.root.deepCopy()
            val rule = existing?.deepCopy() ?: JSONObject()
            ruleConditionTypes.filter { it != "logical" }.forEach { rule.remove(it) }
            rule.remove("type"); rule.remove("mode"); rule.remove("rules"); rule.remove("invert")
            val built = buildRuleCond(cond.toData())
            built.keys().forEach { rule.put(it, built.opt(it)) }
            rule.put("action", action)
            if (action == "route") {
                val outbound = values["outbound"].orEmpty().trim()
                if (outbound.isEmpty()) rule.remove("outbound") else rule.put("outbound", outbound)
            } else rule.remove("outbound")
            val timeout = values["timeout"].orEmpty().trim()
            if (timeout.isEmpty()) rule.remove("timeout") else rule.put("timeout", timeout)
            applyRuleSave(context, "route", root, "route" to "rules",
                rule, index, disabledIndex, enabled, remark)
            onSave(root)
        },
    ) {
        GroupTitle("目标")
        StashCard {
            DropdownRow("动作", ruleActions.map { actionMeta[it]?.first ?: it },
                ruleActions.indexOf(action).coerceAtLeast(0),
                descriptions = ruleActions.map { actionMeta[it]?.second.orEmpty() },
                forceFullScreen = true) {
                action = ruleActions[it]
            }
            if (action == "route") {
                Hairline()
                val outboundOptions = (config.groups + config.nodes).map { it.optString("tag") } + listOf("direct", "block")
                FieldRows(listOf(FieldSpec("outbound", "目标", FieldKind.ENUM, outboundOptions.distinct())), values, bools, headers)
            }
            if (action == "sniff" || action == "resolve") {
                Hairline()
                FieldRows(listOf(FieldSpec("timeout", "超时", placeholder = "如 1s")), values, bools, headers)
            }
        }
    }
}

// ---------- DNS rule form ----------
internal val dnsRuleConditionTypes = listOf(
    "domain", "domain_suffix", "domain_keyword", "domain_regex", "query_type",
    "ip_cidr", "source_ip_cidr", "port", "source_port", "inbound", "network",
    "protocol", "client", "ip_version", "ip_is_private", "source_ip_is_private",
    "package_name", "auth_user", "clash_mode", "network_type", "network_is_expensive",
    "wifi_ssid", "wifi_bssid", "rule_set", "logical",
)
internal val dnsRuleActions = listOf("route", "reject", "predefined", "route-options")

@Composable
internal fun DnsRuleForm(
    config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit,
    disabledIndex: Int? = null,
) {
    val context = LocalContext.current
    val disabledEntry = disabledIndex?.let { RuleMetaStore.disabled(context, "dns").getOrNull(it) }
    val existing = disabledEntry?.rule ?: index?.let { config.dnsRules.getOrNull(it) }
    val cond = remember {
        CondState(if (existing == null) RuleCondData("logical", mode = "and")
            else parseRuleCond(existing, dnsRuleConditionTypes))
    }
    // Legacy rules carry server/outbound with no action; keep editing them
    // as route and write server (unknown fields survive via deepCopy).
    var action by remember {
        mutableStateOf(existing?.optString("action")?.ifEmpty { "route" } ?: "route")
    }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    LaunchedEffect(Unit) {
        values["server"] = existing?.optString("server")?.ifEmpty { existing.optString("outbound") } ?: ""
        values["rcode"] = existing?.optString("rcode") ?: ""
        values["rewrite_ttl"] = existing?.optString("rewrite_ttl") ?: ""
        values["client_subnet"] = existing?.optString("client_subnet") ?: ""
        bools["disable_cache"] = existing?.optBoolean("disable_cache") == true
    }
    RulePageScaffold(
        title = if (existing == null) "添加 DNS 规则" else "编辑 DNS 规则",
        groupLabel = "DNS 规则", cond = cond, options = dnsRuleConditionTypes,
        initialEnabled = disabledIndex == null,
        initialRemark = disabledEntry?.remark
            ?: existing?.let { RuleMetaStore.remark(context, "dns", it) } ?: "",
        onClose = onClose,
        onDone = { enabled, remark ->
            val root = config.root.deepCopy()
            val rule = existing?.deepCopy() ?: JSONObject()
            dnsRuleConditionTypes.filter { it != "logical" }.forEach { rule.remove(it) }
            rule.remove("type"); rule.remove("mode"); rule.remove("rules"); rule.remove("invert")
            val built = buildRuleCond(cond.toData())
            built.keys().forEach { rule.put(it, built.opt(it)) }
            rule.put("action", action)
            rule.remove("outbound")
            if (action == "route" || action == "evaluate") {
                val server = values["server"].orEmpty().trim()
                if (server.isEmpty()) rule.remove("server") else rule.put("server", server)
            } else rule.remove("server")
            if (action == "predefined") {
                val rcode = values["rcode"].orEmpty().trim()
                if (rcode.isEmpty()) rule.remove("rcode") else rule.put("rcode", rcode)
            }
            val ttl = values["rewrite_ttl"].orEmpty().trim().toIntOrNull()
            if (ttl == null) rule.remove("rewrite_ttl") else rule.put("rewrite_ttl", ttl)
            val subnet = values["client_subnet"].orEmpty().trim()
            if (subnet.isEmpty()) rule.remove("client_subnet") else rule.put("client_subnet", subnet)
            if (bools["disable_cache"] == true) rule.put("disable_cache", true) else rule.remove("disable_cache")
            applyRuleSave(context, "dns", root, "dns" to "rules",
                rule, index, disabledIndex, enabled, remark)
            onSave(root)
        },
    ) {
        GroupTitle("目标")
        StashCard {
            DropdownRow("动作", dnsRuleActions.map { actionMeta[it]?.first ?: it },
                dnsRuleActions.indexOf(action).coerceAtLeast(0),
                descriptions = dnsRuleActions.map { actionMeta[it]?.second.orEmpty() },
                forceFullScreen = true) {
                action = dnsRuleActions[it]
            }
            if (action == "route") {
                Hairline()
                FieldRows(listOf(FieldSpec("server", "目标", FieldKind.ENUM,
                    config.dnsServers.map { it.optString("tag") }.distinct())), values, bools, headers)
            }
            if (action == "predefined") {
                Hairline()
                FieldRows(listOf(FieldSpec("rcode", "响应码 rcode", placeholder = "如 NXDOMAIN")), values, bools, headers)
            }
            Hairline()
            FieldRows(listOf(
                FieldSpec("disable_cache", "禁用缓存", FieldKind.BOOL),
                FieldSpec("rewrite_ttl", "改写 TTL（秒）", FieldKind.NUMBER),
                FieldSpec("client_subnet", "客户端子网"),
            ), values, bools, headers)
        }
    }
}

// ---------- rule-set form (Stash style) ----------
@Composable
internal fun RuleSetForm(config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit) {
    val existing = index?.let { config.ruleSets.getOrNull(it) }
    var type by remember { mutableStateOf(existing?.optString("type")?.ifEmpty { "remote" } ?: "remote") }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    val specs = listOf(
        FieldSpec("format", "文件格式", FieldKind.ENUM, listOf("source", "binary")),
        FieldSpec("url", "链接", placeholder = "https://example.com/rules.yaml"),
        FieldSpec("path", "文件路径"),
        FieldSpec("update_interval", "更新间隔", placeholder = "如 24h"),
        FieldSpec("download_detour", "下载前置代理"),
    )
    LaunchedEffect(Unit) {
        values["tag"] = existing?.optString("tag") ?: ""
        loadFields(existing ?: JSONObject(), specs, values, bools, headers)
    }
    FormScaffold(if (existing == null) "添加规则集" else "编辑规则集", onClose, onDone = {
        val root = config.root.deepCopy()
        val ruleSets = root.ensureObject("route").ensureArray("rule_set")
        val ruleSet = existing?.deepCopy() ?: JSONObject()
        ruleSet.put("type", type)
        ruleSet.put("tag", values["tag"].orEmpty().trim())
        applyFields(ruleSet, specs, values, bools, headers)
        if (type != "remote") { ruleSet.remove("url"); ruleSet.remove("update_interval"); ruleSet.remove("download_detour") }
        if (existing == null) ruleSets.put(ruleSet) else ruleSets.put(index, ruleSet)
        onSave(root)
    }) {
        GroupTitle("规则集")
        StashCard {
            FieldRows(listOf(FieldSpec("tag", "名称", placeholder = "必填")), values, bools, headers)
            Hairline()
            DropdownRow("类型", listOf("链接", "文件", "直接写入"),
                listOf("remote", "local", "inline").indexOf(type).coerceAtLeast(0)) {
                type = listOf("remote", "local", "inline")[it]
            }
            Hairline()
            FieldRows(specs.filter {
                when (it.key) {
                    "url", "update_interval", "download_detour" -> type == "remote"
                    "path" -> type != "inline"
                    else -> true
                }
            }, values, bools, headers)
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- editable list pages ----------
@Composable
internal fun EditableList(
    title: String, items: List<Pair<String, String>>, searchable: Boolean = false, onBack: () -> Unit,
    onAdd: () -> Unit, onEdit: (Int) -> Unit, onDelete: (Int) -> Unit,
    extraActions: List<Pair<String, () -> Unit>> = emptyList(),
    rowActions: List<Pair<String, () -> Unit>> = emptyList(),
    // Called before onDelete; returns an undo action (config snapshot
    // restore) shown in the delete Snackbar, or null for no undo.
    makeUndo: (() -> (() -> Unit)?)? = null,
    // Locally disabled rules (removed from config, kept on device):
    // shown in their own section, tap to edit / re-enable, swipe delete.
    disabledItems: List<Pair<String, String>> = emptyList(),
    onEditDisabled: (Int) -> Unit = {},
    onDeleteDisabled: (Int) -> Unit = {},
) {
    val swipeState = rememberSwipeDeleteState()
    var query by remember { mutableStateOf("") }
    val visible = items.withIndex().filter { (_, item) ->
        query.isBlank() || item.first.contains(query, ignoreCase = true) ||
            item.second.contains(query, ignoreCase = true)
    }
    ListScaffold(title, onBack, onAdd) {
        if (searchable) {
            SearchBar(
                inputField = {
                    InputField(
                        query = query, onQueryChange = { query = it },
                        onSearch = {}, expanded = false, onExpandedChange = {},
                        label = "搜索规则",
                    )
                },
                onExpandedChange = {}, expanded = false,
            ) {}
        }
        Spacer(Modifier.height(12.dp))
        StashCard {
            if (visible.isEmpty()) FormRow(
                if (items.isEmpty()) "暂无内容，点右上 ＋ 添加" else "无匹配结果", "")
            visible.forEachIndexed { position, (index, item) ->
                val (label, value) = item
                if (position > 0) Hairline()
                SwipeDeleteRow(swipeState, key = index, onDelete = {
                    val undo = makeUndo?.invoke()
                    onDelete(index)
                    if (undo != null) Snack.showUndo("已删除", undo)
                }) {
                    Row(Modifier.fillMaxWidth().clickable { onEdit(index) }
                        .padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1.4f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (value.isNotEmpty()) {
                            Spacer(Modifier.width(12.dp))
                            Text(value, fontSize = 15.sp, color = StashColors.secondary, modifier = Modifier.weight(1f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.End)
                        }
                        rowActions.getOrNull(index)?.let { (label, action) ->
                            Text(label, color = StashColors.blue, fontSize = 14.sp,
                                modifier = Modifier.clickable { action() }.padding(start = 12.dp))
                        }
                        Text("  ›", color = Color(0xFFC7C7CC), fontSize = 18.sp)
                    }
                }
            }
        }
        if (disabledItems.isNotEmpty()) {
            GroupTitle("已禁用（仅本机）")
            StashCard {
                disabledItems.forEachIndexed { index, (label, value) ->
                    if (index > 0) Hairline()
                    SwipeDeleteRow(swipeState, key = "disabled-$index",
                        onDelete = { onDeleteDisabled(index) }) {
                        Row(Modifier.fillMaxWidth().clickable { onEditDisabled(index) }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(label, fontSize = 16.sp, color = StashColors.secondary,
                                modifier = Modifier.weight(1.4f), maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            if (value.isNotEmpty()) {
                                Spacer(Modifier.width(12.dp))
                                Text(value, fontSize = 15.sp, color = StashColors.secondary,
                                    modifier = Modifier.weight(1f), maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.End)
                            }
                            Text("  ›", color = Color(0xFFC7C7CC), fontSize = 18.sp)
                        }
                    }
                }
            }
        }
        if (extraActions.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            StashCard {
                extraActions.forEachIndexed { index, (label, action) ->
                    if (index > 0) Hairline()
                    FormRow(label, "", valueColor = StashColors.blue) { action() }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- theme page ----------
@Composable
internal fun ThemePage(onBack: () -> Unit) {
    ListScaffold("主题设置", onBack) {
        GroupTitle("外观")
        StashCard {
            val modes = listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色")
            OverlayDropdownPreference(
                items = modes.map { it.second },
                selectedIndex = modes.indexOfFirst { it.first == ThemeState.mode }.coerceAtLeast(0),
                title = "主题模式",
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
                onSelectedIndexChange = { ThemeState.updateMode(modes[it].first) },
            )
            Hairline()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("使用 Monet 取色", fontSize = 16.sp, color = StashColors.text)
                    Text("按系统壁纸生成配色", fontSize = 13.sp, color = StashColors.secondary)
                }
                IosSwitch(ThemeState.monet) { ThemeState.updateMonet(it) }
            }
            Hairline()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("深色使用纯黑背景", fontSize = 16.sp, color = StashColors.text)
                }
                IosSwitch(ThemeState.pureBlack) { ThemeState.updatePureBlack(it) }
            }
        }
        GroupTitle("主题色")
        StashCard {
            ThemeState.accents.forEachIndexed { index, (label, color) ->
                if (index > 0) Hairline()
                Row(Modifier.fillMaxWidth().clickable { ThemeState.setAccent(index) }
                    .padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(26.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(12.dp))
                    Text(label, fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f))
                    if (ThemeState.accentIndex == index) Text("✓", color = StashColors.blue, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (ThemeState.monet) GroupNote("Monet 开启时配色来自系统壁纸，主题色不生效。")
        GroupTitle("玻璃栏")
        StashCard {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("模糊", fontSize = 16.sp, color = StashColors.text)
                    Text("顶栏与底栏透出背景内容", fontSize = 13.sp, color = StashColors.secondary)
                }
                IosSwitch(ThemeState.blurEnabled) { ThemeState.updateBlurEnabled(it) }
            }
            Hairline()
            val topStyles = listOf("glass" to "玻璃", "opaque" to "不透明")
            OverlayDropdownPreference(
                items = topStyles.map { it.second },
                selectedIndex = topStyles.indexOfFirst { it.first == ThemeState.topBarStyle }.coerceAtLeast(0),
                title = "顶栏样式",
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
                onSelectedIndexChange = { ThemeState.updateTopBarStyle(topStyles[it].first) },
            )
            Hairline()
            val bottomStyles = listOf("floating" to "经典", "glass" to "玻璃",
                "liquid" to "液态玻璃", "edge" to "贴边")
            OverlayDropdownPreference(
                items = bottomStyles.map { it.second },
                selectedIndex = bottomStyles.indexOfFirst { it.first == ThemeState.bottomBarStyle }.coerceAtLeast(0),
                title = "底栏样式",
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
                onSelectedIndexChange = { ThemeState.updateBottomBarStyle(bottomStyles[it].first) },
            )
        }
        if (!glassBlurSupported()) GroupNote("当前系统版本不支持模糊（需 Android 13+），玻璃/液态玻璃底栏自动回退经典。")
        GroupTitle("开关")
        StashCard {
            val switchStyles = listOf("normal" to "普通", "liquid" to "液态玻璃")
            OverlayDropdownPreference(
                items = switchStyles.map { it.second },
                selectedIndex = switchStyles.indexOfFirst { it.first == ThemeState.switchStyle }.coerceAtLeast(0),
                title = "开关样式",
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
                onSelectedIndexChange = { ThemeState.updateSwitchStyle(switchStyles[it].first) },
            )
            Hairline()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("预览", fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f))
                var preview by remember { mutableStateOf(true) }
                IosSwitch(preview) { preview = it }
            }
        }
        GroupTitle("触觉反馈")
        StashCard {
            OverlayDropdownPreference(
                items = listOf("关闭", "标准", "强"),
                selectedIndex = ThemeState.haptic.coerceIn(0, 2),
                title = "触觉反馈",
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
                onSelectedIndexChange = { ThemeState.updateHaptic(it) },
            )
        }
        GroupNote("选择立即生效并保存。")
        Spacer(Modifier.height(24.dp))
    }
}
