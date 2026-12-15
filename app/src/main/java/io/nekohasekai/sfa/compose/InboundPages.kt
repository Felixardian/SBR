package io.nekohasekai.sfa.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

// ---------- inbound registry (sing-box / reF1nd core) ----------
/**
 * Inbound types registered by the kernel. `cloudflared` exists since
 * sing-box 1.14 (the bundled core is 1.15) but is behind the
 * `with_cloudflared` build tag upstream; if the core was built without
 * it, creating one fails at service start, everything else is unaffected.
 */
internal val inboundTypes = listOf(
    "direct", "mixed", "socks", "http", "shadowsocks", "vmess", "trojan",
    "naive", "hysteria", "shadowtls", "vless", "tuic", "hysteria2",
    "anytls", "tun", "redirect", "tproxy", "cloudflared",
)

internal val inboundTypeMeta: Map<String, String> = mapOf(
    "direct" to "Direct · 直接转发到固定目标",
    "mixed" to "Mixed · SOCKS + HTTP 混合代理",
    "socks" to "SOCKS · SOCKS5 代理",
    "http" to "HTTP · HTTP 代理",
    "shadowsocks" to "Shadowsocks · 经典加密代理",
    "vmess" to "VMess · V2Ray 协议",
    "trojan" to "Trojan · TLS 伪装协议",
    "naive" to "NaiveProxy · Chromium 网络栈",
    "hysteria" to "Hysteria · UDP 加速协议",
    "shadowtls" to "ShadowTLS · TLS 伪装握手",
    "vless" to "VLESS · Xray 轻量协议",
    "tuic" to "TUIC · 基于 QUIC 的协议",
    "hysteria2" to "Hysteria2 · UDP 加速协议二代",
    "anytls" to "AnyTLS · TLS 隧道协议",
    "tun" to "TUN · 虚拟网卡（VPN 模式）",
    "redirect" to "Redirect · iptables REDIRECT 转发",
    "tproxy" to "TProxy · 透明代理",
    "cloudflared" to "Cloudflared · Cloudflare Tunnel",
)

/** Types with listen fields (listen / listen_port / detour / …). */
private val listenInboundTypes = inboundTypes.toSet() - setOf("tun", "cloudflared")
/** Types whose users array the form edits as text. */
private val userInboundTypes = setOf(
    "mixed", "socks", "http", "shadowsocks", "vmess", "trojan", "naive",
    "hysteria", "shadowtls", "vless", "tuic", "hysteria2", "anytls",
)
/** Types that accept an inbound TLS object. */
private val tlsInboundTypes = setOf(
    "http", "vmess", "trojan", "naive", "hysteria", "vless", "tuic",
    "hysteria2", "anytls",
)
/** Types that cannot work without TLS (toggle defaults on). */
private val tlsRequiredInboundTypes = tlsInboundTypes - setOf("http", "vmess", "vless")
/** Types with a V2Ray transport object. */
private val transportInboundTypes = setOf("vmess", "vless", "trojan")

internal fun defaultInboundTag(type: String): String = "$type-in"

internal fun defaultInboundPort(type: String): Int? = when (type) {
    "direct" -> 5353
    "mixed" -> 2080
    "socks" -> 1080
    "http" -> 8080
    "shadowsocks" -> 8388
    "redirect", "tproxy" -> 12345
    "tun", "cloudflared" -> null
    else -> 443
}

private fun defaultInboundListen(type: String): String = when (type) {
    "direct", "mixed", "socks", "http", "redirect", "tproxy" -> "127.0.0.1"
    else -> "::"
}

// ---------- field specs ----------
private fun listenFields(): List<FieldSpec> = listOf(
    FieldSpec("listen", "监听地址", placeholder = "127.0.0.1 / ::"),
    FieldSpec("listen_port", "监听端口", FieldKind.NUMBER, placeholder = "必填"),
    FieldSpec("tcp_fast_open", "TCP Fast Open", FieldKind.BOOL),
    FieldSpec("tcp_multi_path", "TCP Multi Path", FieldKind.BOOL),
    FieldSpec("udp_fragment", "UDP 分片", FieldKind.BOOL),
    FieldSpec("udp_timeout", "UDP 超时", placeholder = "如 5m"),
    // Rendered as an outbound picker row, applied through applyFields.
    FieldSpec("detour", "前置代理"),
)

private fun inboundTlsFields(type: String): List<FieldSpec> = buildList {
    add(FieldSpec("tls.server_name", "SNI"))
    add(FieldSpec("tls.certificate_path", "证书路径"))
    add(FieldSpec("tls.key_path", "私钥路径"))
    add(FieldSpec("tls.alpn", "ALPN", FieldKind.LIST))
    add(FieldSpec("tls.min_version", "最低 TLS 版本", FieldKind.ENUM, listOf("1.0", "1.1", "1.2", "1.3")))
    add(FieldSpec("tls.max_version", "最高 TLS 版本", FieldKind.ENUM, listOf("1.0", "1.1", "1.2", "1.3")))
    add(FieldSpec("tls.cipher_suites", "Cipher Suites", FieldKind.LIST))
    add(FieldSpec("tls.client_authentication", "客户端认证", FieldKind.ENUM,
        listOf("no", "request", "require-any", "verify-if-given", "require-and-verify")))
    if (type == "vless") {
        add(FieldSpec("tls.reality.enabled", "Reality", FieldKind.BOOL))
        add(FieldSpec("tls.reality.private_key", "Reality 私钥"))
        add(FieldSpec("tls.reality.short_id", "Reality ShortId", FieldKind.LIST))
        add(FieldSpec("tls.reality.handshake.server", "Reality 握手服务器"))
        add(FieldSpec("tls.reality.handshake.server_port", "Reality 握手端口", FieldKind.NUMBER))
    }
}

private fun inboundTransportFields(): List<FieldSpec> = listOf(
    FieldSpec("transport.type", "传输类型", FieldKind.ENUM,
        listOf("ws", "grpc", "http", "httpupgrade", "quic", "xhttp")),
    FieldSpec("transport.path", "路径"),
    FieldSpec("transport.service_name", "gRPC 服务名"),
    // transport.headers is not form-edited; it survives via deepCopy.
)

/** Type-specific fields, excluding listen / users / tls / transport. */
internal fun inboundTypeFields(type: String): List<FieldSpec> = when (type) {
    "direct" -> listOf(
        FieldSpec("network", "网络协议", FieldKind.LIST, placeholder = "tcp, udp"),
        FieldSpec("override_address", "覆盖目标地址"),
        FieldSpec("override_port", "覆盖目标端口", FieldKind.NUMBER),
    )
    "mixed", "http" -> listOf(FieldSpec("set_system_proxy", "设置系统代理", FieldKind.BOOL))
    "socks", "redirect" -> emptyList()
    "shadowsocks" -> listOf(
        FieldSpec("method", "加密方式", FieldKind.ENUM, listOf(
            "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm",
            "2022-blake3-chacha20-poly1305", "aes-128-gcm", "aes-192-gcm",
            "aes-256-gcm", "chacha20-ietf-poly1305", "xchacha20-ietf-poly1305", "none")),
        FieldSpec("password", "密码"),
        FieldSpec("network", "网络协议", FieldKind.LIST, placeholder = "tcp, udp"),
        FieldSpec("multiplex.enabled", "多路复用", FieldKind.BOOL),
        FieldSpec("multiplex.padding", "多路复用填充", FieldKind.BOOL),
    )
    "vmess" -> emptyList()
    "trojan" -> listOf(
        FieldSpec("fallback.server", "Fallback 服务器"),
        FieldSpec("fallback.server_port", "Fallback 端口", FieldKind.NUMBER),
    )
    "naive" -> listOf(FieldSpec("network", "网络协议", FieldKind.LIST, placeholder = "tcp, udp"))
    "hysteria" -> listOf(
        FieldSpec("up_mbps", "上行 Mbps", FieldKind.NUMBER),
        FieldSpec("down_mbps", "下行 Mbps", FieldKind.NUMBER),
        FieldSpec("obfs", "混淆密码"),
        FieldSpec("disable_mtu_discovery", "禁用 MTU 探测", FieldKind.BOOL),
    )
    "shadowtls" -> listOf(
        // Kernel expects a number, so NUMBER rather than ENUM text.
        FieldSpec("version", "版本", FieldKind.NUMBER, placeholder = "1 / 2 / 3"),
        FieldSpec("password", "密码"),
        FieldSpec("strict_mode", "严格模式", FieldKind.BOOL),
        FieldSpec("handshake.server", "握手服务器"),
        FieldSpec("handshake.server_port", "握手端口", FieldKind.NUMBER),
        // Rendered as an outbound picker row.
        FieldSpec("handshake_detour", "握手前置代理"),
    )
    "vless" -> emptyList()
    "tuic" -> listOf(
        FieldSpec("congestion_control", "拥塞控制", FieldKind.ENUM,
            listOf("cubic", "new_reno", "bbr")),
        FieldSpec("auth_timeout", "认证超时", placeholder = "如 3s"),
        FieldSpec("zero_rtt_handshake", "0-RTT", FieldKind.BOOL),
        FieldSpec("heartbeat", "心跳间隔", placeholder = "如 10s"),
    )
    "hysteria2" -> listOf(
        FieldSpec("up_mbps", "上行 Mbps", FieldKind.NUMBER),
        FieldSpec("down_mbps", "下行 Mbps", FieldKind.NUMBER),
        FieldSpec("obfs.type", "混淆类型", FieldKind.ENUM, listOf("salamander", "gecko")),
        FieldSpec("obfs.password", "混淆密码"),
        FieldSpec("ignore_client_bandwidth", "忽略客户端带宽", FieldKind.BOOL),
        FieldSpec("masquerade", "伪装站点", placeholder = "https://…"),
    )
    "anytls" -> listOf(FieldSpec("padding_scheme", "填充方案", FieldKind.LIST))
    "tun" -> listOf(
        FieldSpec("interface_name", "接口名称", placeholder = "tun0"),
        FieldSpec("address", "TUN 地址", FieldKind.LIST, placeholder = "172.19.0.1/30"),
        FieldSpec("mtu", "MTU", FieldKind.NUMBER, placeholder = "9000"),
        FieldSpec("auto_route", "自动路由", FieldKind.BOOL),
        FieldSpec("strict_route", "严格路由", FieldKind.BOOL),
        FieldSpec("stack", "协议栈", FieldKind.ENUM, listOf("system", "gvisor", "mixed")),
        FieldSpec("endpoint_independent_nat", "端点无关 NAT", FieldKind.BOOL),
        FieldSpec("route_address", "路由地址", FieldKind.LIST),
        FieldSpec("route_exclude_address", "排除路由地址", FieldKind.LIST),
        FieldSpec("include_package", "包含应用包名", FieldKind.LIST),
        FieldSpec("exclude_package", "排除应用包名", FieldKind.LIST),
    )
    "tproxy" -> listOf(FieldSpec("network", "网络协议", FieldKind.LIST, placeholder = "tcp, udp"))
    "cloudflared" -> listOf(
        FieldSpec("token", "Tunnel Token", placeholder = "必填"),
        FieldSpec("protocol", "边缘协议", FieldKind.ENUM, listOf("quic", "http2")),
        FieldSpec("ha_connections", "高可用连接数", FieldKind.NUMBER),
        FieldSpec("post_quantum", "后量子密钥交换", FieldKind.BOOL),
        // Kernel expects a number (0 = automatic).
        FieldSpec("edge_ip_version", "边缘 IP 版本", FieldKind.NUMBER, placeholder = "0 自动 / 4 / 6"),
        FieldSpec("datagram_version", "数据报版本", FieldKind.ENUM, listOf("v2", "v3")),
        FieldSpec("region", "边缘区域"),
        FieldSpec("grace_period", "优雅关闭窗口", placeholder = "如 30s"),
    )
    else -> emptyList()
}

/** Every spec the form may load, for initial value population. */
private fun allInboundFields(): List<FieldSpec> =
    (listenFields() + inboundTypes.flatMap { inboundTypeFields(it) } +
        inboundTypes.flatMap { inboundTlsFields(it) } + inboundTransportFields())
        .distinctBy { it.key }

// ---------- users text <-> users array ----------
/**
 * Users are edited as one entry per line (semicolons also separate):
 * `name:secret`, with a type-specific third segment where needed —
 * vmess `name:uuid:alterId`, vless `name:uuid:flow`,
 * tuic `name:uuid:password`. Only the first colon splits the name, so
 * passwords may contain colons (tuic: everything after the uuid).
 * Unchanged text keeps the original users array verbatim, including
 * per-user fields the text form cannot represent.
 */
private fun userNameKey(type: String): String =
    if (type in setOf("mixed", "socks", "http", "naive")) "username" else "name"

private fun userSecretKey(type: String): String = when (type) {
    "vmess", "vless", "tuic" -> "uuid"
    "hysteria" -> "auth_str"
    else -> "password"
}

internal fun inboundUsersText(existing: JSONObject?, type: String): String {
    val users = existing?.optJSONArray("users") ?: return ""
    return (0 until users.length()).joinToString("\n") { index ->
        val user = users.optJSONObject(index)
            ?: return@joinToString users.opt(index)?.toString() ?: ""
        val name = user.optString(userNameKey(type))
        val secret = user.optString(userSecretKey(type))
        val extra = when (type) {
            "vmess" -> if (user.has("alterId")) user.opt("alterId")?.toString() ?: "" else ""
            "vless" -> user.optString("flow")
            "tuic" -> user.optString("password")
            else -> ""
        }
        when {
            secret.isEmpty() && extra.isEmpty() -> name
            extra.isEmpty() -> "$name:$secret"
            else -> "$name:$secret:$extra"
        }
    }
}

internal fun parseInboundUsers(text: String, type: String): JSONArray {
    val users = JSONArray()
    text.split('\n', ';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { entry ->
        val name = entry.substringBefore(':').trim()
        if (name.isEmpty()) return@forEach
        val rest = if (':' in entry) entry.substringAfter(':') else ""
        val user = JSONObject().put(userNameKey(type), name)
        when (type) {
            "vmess", "vless" -> {
                val secret = rest.substringBefore(':').trim()
                val extra = if (':' in rest) rest.substringAfter(':').trim() else ""
                if (secret.isNotEmpty()) user.put(userSecretKey(type), secret)
                if (extra.isNotEmpty()) {
                    if (type == "vmess") {
                        extra.toIntOrNull()?.let { user.put("alterId", it) }
                            ?: user.put("alterId", extra)
                    } else user.put("flow", extra)
                }
            }
            "tuic" -> {
                val uuid = rest.substringBefore(':').trim()
                val password = if (':' in rest) rest.substringAfter(':') else ""
                if (uuid.isNotEmpty()) user.put("uuid", uuid)
                if (password.isNotEmpty()) user.put("password", password)
            }
            else -> if (rest.isNotEmpty()) user.put(userSecretKey(type), rest)
        }
        users.put(user)
    }
    return users
}

private fun inboundUsersNote(type: String): String = when (type) {
    "mixed", "socks", "http", "naive" -> "每行一个用户，格式 用户名:密码；留空表示不认证。"
    "vmess" -> "每行一个用户，格式 名称:UUID，可选第三段 AlterId（名称:UUID:0）。"
    "vless" -> "每行一个用户，格式 名称:UUID，可选第三段 Flow（名称:UUID:xtls-rprx-vision）。"
    "tuic" -> "每行一个用户，格式 名称:UUID:密码。"
    "hysteria" -> "每行一个用户，格式 名称:认证字符串。"
    else -> "每行一个用户，格式 名称:密码。"
}

// ---------- pure build / validation ----------
/** Chinese error for a tag problem, or null when the tag is usable. */
internal fun inboundTagError(tags: List<String>, selfIndex: Int?, tag: String): String? = when {
    tag.isBlank() -> "请填写入站名称"
    tags.withIndex().any { (index, other) -> index != selfIndex && other == tag } ->
        "已存在同名入站「$tag」"
    else -> null
}

internal fun isValidListenPort(text: String): Boolean =
    text.trim().toIntOrNull()?.let { it in 1..65535 } == true

/**
 * Merge form [values]/[bools] into an inbound entry. Starts from a deep
 * copy of [existing] so fields the form does not show (multiplex
 * brutal options, tls certificate/ech, transport headers, dial fields,
 * per-user extras while the users text is untouched) survive. An
 * unknown [type] is read-only: only tag/detour may change, everything
 * else is preserved verbatim. On a type switch, the old type's known
 * fields that the new type does not use are dropped. For a new entry,
 * keys absent from the maps (not merely blank) get type defaults:
 * tag `<type>-in`, a conventional listen address/port, and for tun
 * address/mtu/auto_route/strict_route/stack.
 */
internal fun buildInbound(
    existing: JSONObject?,
    type: String,
    values: Map<String, String>,
    bools: Map<String, Boolean>,
): JSONObject {
    val entry = existing?.deepCopy() ?: JSONObject()
    val tag = values["tag"]?.trim().orEmpty()
    if (type !in inboundTypes) {
        if (tag.isNotEmpty()) entry.put("tag", tag)
        values["detour"]?.trim()?.let { detour ->
            if (detour.isEmpty()) entry.remove("detour") else entry.put("detour", detour)
        }
        return entry
    }
    val existingType = existing?.optString("type") ?: ""
    val typeSpecs = inboundTypeFields(type)
    val listenSpecs = if (type in listenInboundTypes) listenFields() else emptyList()
    if (existing != null && existingType.isNotEmpty() && existingType != type) {
        val keep = (listenSpecs + typeSpecs).map { it.key.substringBefore(".") }.toSet() +
            setOf("tag", "type") +
            (if (type in userInboundTypes) setOf("users") else emptySet()) +
            (if (type in tlsInboundTypes) setOf("tls") else emptySet()) +
            (if (type in transportInboundTypes) setOf("transport") else emptySet())
        val known = allInboundFields().map { it.key.substringBefore(".") }.toSet() +
            setOf("users", "tls", "transport", "listen", "listen_port", "detour")
        (known - keep).forEach { entry.remove(it) }
    }
    entry.put("type", type)
    entry.put("tag", tag.ifEmpty { existing?.optString("tag")?.ifEmpty { null }
        ?: defaultInboundTag(type) })
    applyFields(entry, listenSpecs + typeSpecs, values, bools, emptyMap())

    if (type in userInboundTypes) {
        val text = values["users"]
        if (text != null) {
            val untouched = existing?.optJSONArray("users") != null &&
                text.trim() == inboundUsersText(existing, type).trim()
            if (!untouched) {
                val users = parseInboundUsers(text, type)
                if (users.length() == 0) entry.remove("users") else entry.put("users", users)
            }
        }
    }

    if (type in tlsInboundTypes) {
        val existingTls = existing?.optJSONObject("tls")
        val existingTlsOn = existingTls?.let {
            if (it.has("enabled")) it.optBoolean("enabled") else true
        } ?: false
        val tlsOn = bools["tls.enabled"] ?: (existingTlsOn ||
            inboundTlsFields(type).any { values[it.key]?.isNotBlank() == true })
        if (tlsOn || existingTls != null) {
            applyFields(entry, inboundTlsFields(type), values, bools, emptyMap())
            if (tlsOn) entry.ensureObject("tls").put("enabled", true)
            else entry.optJSONObject("tls")?.put("enabled", false)
        }
    }

    if (type in transportInboundTypes) {
        val transportType = values["transport.type"]?.trim().orEmpty()
        val hadTransportType = existing?.optJSONObject("transport")
            ?.optString("type").orEmpty().isNotEmpty()
        when {
            transportType.isNotEmpty() ->
                applyFields(entry, inboundTransportFields(), values, bools, emptyMap())
            // The user explicitly cleared the transport type.
            hadTransportType && "transport.type" in values -> entry.remove("transport")
            // Never shown as editable; leave exactly as it was.
            else -> Unit
        }
    }

    if (existing == null) {
        if ("listen" !in values && type in listenInboundTypes && !entry.has("listen")) {
            entry.put("listen", defaultInboundListen(type))
        }
        if ("listen_port" !in values && !entry.has("listen_port")) {
            defaultInboundPort(type)?.let { entry.put("listen_port", it) }
        }
        if (type == "tun") {
            if ("address" !in values && !entry.has("address")) {
                entry.put("address", JSONArray().put("172.19.0.1/30"))
            }
            if ("mtu" !in values && !entry.has("mtu")) entry.put("mtu", 9000)
            if ("auto_route" !in bools && !entry.has("auto_route")) {
                entry.put("auto_route", true)
            }
            if ("strict_route" !in bools && !entry.has("strict_route")) {
                entry.put("strict_route", true)
            }
            if ("stack" !in values && !entry.has("stack")) entry.put("stack", "mixed")
        }
    }
    return entry
}

/**
 * After an inbound is renamed in [root], rewrite `inbound` references
 * (string or array, recursing into logical sub-rules) in route and DNS
 * rules. Returns false without rewriting when another inbound still
 * carries the old tag, since the references would be ambiguous.
 */
internal fun renameInboundReferences(root: JSONObject, oldTag: String, newTag: String): Boolean {
    if (oldTag.isEmpty() || oldTag == newTag) return true
    val duplicates = root.optJSONArray("inbounds").toObjects()
        .count { it.optString("tag") == oldTag }
    if (duplicates > 0) return false
    fun rewrite(rule: JSONObject) {
        when (val ref = rule.opt("inbound")) {
            oldTag -> rule.put("inbound", newTag)
            is JSONArray -> if ((0 until ref.length()).any { ref.optString(it) == oldTag }) {
                rule.put("inbound", JSONArray().also { array ->
                    for (index in 0 until ref.length()) {
                        val item = ref.opt(index)
                        array.put(if (item == oldTag) newTag else item)
                    }
                })
            }
        }
        rule.optJSONArray("rules")?.toObjects()?.forEach { rewrite(it) }
    }
    root.optJSONObject("route")?.optJSONArray("rules")?.toObjects()?.forEach { rewrite(it) }
    root.optJSONObject("dns")?.optJSONArray("rules")?.toObjects()?.forEach { rewrite(it) }
    return true
}

// ---------- form ----------
@Composable
internal fun InboundForm(config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit) {
    val existing = index?.let { config.inbounds.getOrNull(it) }
    val existingType = existing?.optString("type") ?: ""
    // A type the form does not know is read-only apart from tag/detour,
    // so its real fields are never stripped by a form that cannot show
    // them (same contract as NodeForm's unknown protocol).
    val unknownType = existing != null && existingType !in inboundTypes
    var type by remember {
        mutableStateOf(if (unknownType) existingType else existingType.ifEmpty { "mixed" })
    }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    val values = remember {
        mutableStateMapOf<String, String>().also { map ->
            val base = existing ?: JSONObject()
            loadFields(base, allInboundFields(), map, mutableMapOf(), headers)
            map["tag"] = base.optString("tag")
            map["detour"] = base.optString("detour")
            map["users"] = inboundUsersText(existing, type)
            if (existing == null) {
                val taken = config.inbounds.map { it.optString("tag") }.toSet()
                var candidate = defaultInboundTag(type)
                var suffix = 2
                while (candidate in taken) candidate = "${defaultInboundTag(type)}-${suffix++}"
                map["tag"] = candidate
                map["listen"] = defaultInboundListen(type)
                map["listen_port"] = defaultInboundPort(type)?.toString() ?: ""
                if (type == "tun") {
                    map["address"] = "172.19.0.1/30"
                    map["mtu"] = "9000"
                    map["stack"] = "mixed"
                }
            }
        }
    }
    val bools = remember {
        mutableStateMapOf<String, Boolean>().also { map ->
            loadFields(existing ?: JSONObject(), allInboundFields(), mutableMapOf(), map, headers)
            val tls = existing?.optJSONObject("tls")
            map["tls.enabled"] = tls?.let {
                if (it.has("enabled")) it.optBoolean("enabled") else true
            } ?: (type in tlsRequiredInboundTypes)
            if (existing == null && type == "tun") {
                map["auto_route"] = true
                map["strict_route"] = true
            }
        }
    }

    FormScaffold(if (existing == null) "新建入站" else "编辑入站", onClose, onDone = {
        val newTag = values["tag"].orEmpty().trim()
        inboundTagError(config.inbounds.map { it.optString("tag") }, index, newTag)?.let {
            Snack.show(it); return@FormScaffold
        }
        if (!unknownType) {
            if (type in listenInboundTypes && !isValidListenPort(values["listen_port"].orEmpty())) {
                Snack.show("请填写有效监听端口（1-65535）"); return@FormScaffold
            }
            if (type == "tun" && values["address"].orEmpty().isBlank()) {
                Snack.show("请填写 TUN 地址"); return@FormScaffold
            }
            if (type == "tun" && values["mtu"].orEmpty().isNotBlank() &&
                values["mtu"].orEmpty().trim().toIntOrNull()?.let { it in 1..65535 } != true) {
                Snack.show("请填写有效 MTU（1-65535）"); return@FormScaffold
            }
            if (type == "cloudflared" && values["token"].orEmpty().isBlank()) {
                Snack.show("请填写 Cloudflare Tunnel Token"); return@FormScaffold
            }
            if (type == "shadowsocks" && values["password"].orEmpty().isBlank() &&
                values["users"].orEmpty().isBlank()) {
                Snack.show("请填写 Shadowsocks 密码"); return@FormScaffold
            }
        }
        val root = config.root.deepCopy()
        val inbounds = root.ensureArray("inbounds")
        val entry = buildInbound(existing, type, values, bools)
        if (index == null) inbounds.put(entry) else {
            val rawIndex = config.inboundsRaw.getOrNull(index)
                ?: inbounds.rawIndexOfObject(index)
            inbounds.putAtRawOrAppend(rawIndex, entry)
        }
        val oldTag = existing?.optString("tag") ?: ""
        if (oldTag.isNotEmpty() && oldTag != newTag &&
            !renameInboundReferences(root, oldTag, newTag)) {
            Snack.show("有多个入站同名「$oldTag」，规则引用未自动同步")
        }
        onSave(root)
    }) {
        GroupTitle("入站")
        StashCard {
            if (unknownType) {
                FormRow("类型", existingType.ifEmpty { "（无类型）" })
            } else {
                DropdownRow("类型", inboundTypes,
                    inboundTypes.indexOf(type).coerceAtLeast(0),
                    descriptions = inboundTypes.map { inboundTypeMeta[it].orEmpty() }) { selected ->
                    val newType = inboundTypes[selected]
                    if (newType != type) {
                        val loadedValues = mutableMapOf<String, String>()
                        val loadedBools = mutableMapOf<String, Boolean>()
                        loadFields(existing ?: JSONObject(), allInboundFields(),
                            loadedValues, loadedBools, mutableMapOf())
                        loadedValues.forEach { (key, value) ->
                            if (key !in values) values[key] = value
                        }
                        loadedBools.forEach { (key, value) ->
                            if (key !in bools) bools[key] = value
                        }
                        // Untouched users text follows the new type's
                        // field names; edited text is kept as typed.
                        if (values["users"].orEmpty().trim() ==
                            inboundUsersText(existing, type).trim()) {
                            values["users"] = inboundUsersText(existing, newType)
                        }
                        if (existing == null) {
                            val taken = config.inbounds.map { it.optString("tag") }.toSet()
                            if (values["tag"].isNullOrBlank() ||
                                values["tag"] == defaultInboundTag(type) ||
                                values["tag"]?.startsWith("${defaultInboundTag(type)}-") == true) {
                                var candidate = defaultInboundTag(newType)
                                var suffix = 2
                                while (candidate in taken) {
                                    candidate = "${defaultInboundTag(newType)}-${suffix++}"
                                }
                                values["tag"] = candidate
                            }
                            if (values["listen_port"].isNullOrBlank() ||
                                values["listen_port"] == defaultInboundPort(type)?.toString()) {
                                values["listen_port"] =
                                    defaultInboundPort(newType)?.toString() ?: ""
                            }
                            if (values["listen"].isNullOrBlank() ||
                                values["listen"] == defaultInboundListen(type)) {
                                values["listen"] = defaultInboundListen(newType)
                            }
                            if (newType == "tun") {
                                if (values["address"].isNullOrBlank()) {
                                    values["address"] = "172.19.0.1/30"
                                }
                                if (values["mtu"].isNullOrBlank()) values["mtu"] = "9000"
                                if (values["stack"].isNullOrBlank()) values["stack"] = "mixed"
                                if ("auto_route" !in bools) bools["auto_route"] = true
                                if ("strict_route" !in bools) bools["strict_route"] = true
                            }
                        } else if (newType in listenInboundTypes) {
                            if (values["listen_port"].isNullOrBlank()) {
                                values["listen_port"] =
                                    defaultInboundPort(newType)?.toString() ?: ""
                            }
                            if (values["listen"].isNullOrBlank()) {
                                values["listen"] = defaultInboundListen(newType)
                            }
                        }
                        bools["tls.enabled"] = if (newType == existingType) {
                            existing?.optJSONObject("tls")?.let { tls ->
                                if (tls.has("enabled")) tls.optBoolean("enabled") else true
                            } ?: (newType in tlsRequiredInboundTypes)
                        } else newType in tlsRequiredInboundTypes
                        type = newType
                    }
                }
            }
            Hairline()
            FieldRows(listOf(FieldSpec("tag", "名称", placeholder = "必填")), values, bools, headers)
        }
        if (unknownType) {
            GroupNote("未知入站类型，表单不编辑其字段；保存时原样保留，仅名称与前置代理可改。")
            GroupTitle("路由")
            StashCard {
                SingleRefRow("前置代理", values["detour"].orEmpty(),
                    outboundSelectorOptions(config)) { values["detour"] = it }
            }
        } else {
            if (type in listenInboundTypes) {
                GroupTitle("监听")
                StashCard {
                    FieldRows(listenFields().filter { it.key != "detour" }, values, bools, headers)
                    Hairline()
                    SingleRefRow("前置代理", values["detour"].orEmpty(),
                        outboundSelectorOptions(config)) { values["detour"] = it }
                }
            }
            val typeSpecs = inboundTypeFields(type)
            if (typeSpecs.isNotEmpty()) {
                GroupTitle("协议")
                StashCard {
                    typeSpecs.forEachIndexed { specIndex, spec ->
                        if (specIndex > 0) Hairline()
                        if (spec.key == "handshake_detour") {
                            SingleRefRow(spec.label, values[spec.key].orEmpty(),
                                outboundSelectorOptions(config)) { values[spec.key] = it }
                        } else {
                            FieldRows(listOf(spec), values, bools, headers)
                        }
                    }
                }
            }
            if (type in userInboundTypes) {
                GroupTitle("用户")
                StashCard {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text("用户列表", fontSize = 16.sp, color = StashColors.text)
                        Spacer(Modifier.height(6.dp))
                        StashTextField(values["users"].orEmpty(),
                            { values["users"] = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = "每行一个用户", minLines = 2)
                    }
                }
                GroupNote(inboundUsersNote(type) +
                    "未修改时原样保留用户条目的其他字段。")
            }
            if (type in tlsInboundTypes) {
                GroupTitle("TLS")
                StashCard {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("启用 TLS", fontSize = 16.sp, color = StashColors.text,
                            modifier = Modifier.weight(1f))
                        IosSwitch(bools["tls.enabled"] == true) { bools["tls.enabled"] = it }
                    }
                    if (bools["tls.enabled"] == true) {
                        Hairline()
                        FieldRows(inboundTlsFields(type), values, bools, headers)
                    }
                }
                if (type in tlsRequiredInboundTypes) {
                    GroupNote("该协议需要 TLS 证书（证书路径/私钥路径），" +
                        "或在原始 JSON 中配置 tls.certificate 等字段。")
                }
            }
            if (type in transportInboundTypes) {
                GroupTitle("传输")
                StashCard {
                    FieldRows(inboundTransportFields(), values, bools, headers)
                }
                GroupNote("传输 Headers 等未显示字段保存时原样保留。")
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
