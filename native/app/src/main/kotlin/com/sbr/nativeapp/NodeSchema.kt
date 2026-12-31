package com.sbr.nativeapp

import org.json.JSONArray
import org.json.JSONObject

internal enum class ValueKind { TEXT, SECRET, PORT, NUMBER, FLAG, LIST, OBJECT, ARRAY }

internal data class NodeField(val key: String, val title: String, val kind: ValueKind = ValueKind.TEXT,
    val choices: List<String> = emptyList()) {
    /** Inline validation for the form; null means acceptable (blank optional included). */
    fun problem(raw: String, required: Boolean): String? {
        val text = raw.trim()
        if (text.isEmpty()) return if (required) "必填" else null
        return when (kind) {
            ValueKind.PORT -> if (text.toIntOrNull()?.let { it in 1..65535 } == true) null else "端口需为 1–65535"
            ValueKind.NUMBER -> if ((text.toLongOrNull() ?: -1) >= 0) null else "需为非负整数"
            ValueKind.OBJECT -> if (runCatching { JSONObject(text) }.isSuccess) null else "JSON 对象无效"
            ValueKind.ARRAY -> if (runCatching { JSONArray(text) }.isSuccess) null else "JSON 数组无效"
            ValueKind.LIST -> if (text.split(',').map(String::trim).filter(String::isNotEmpty)
                .distinct().size == text.split(',').map(String::trim).count(String::isNotEmpty)) null else "有重复项"
            else -> null
        }
    }
    val parent get() = key.substringBeforeLast('.', "")
    val leaf get() = key.substringAfterLast('.')
    fun read(node: JSONObject): String {
        val owner = if (parent.isEmpty()) node else node.optJSONObject(parent) ?: return ""
        if (owner.isNull(leaf)) return ""
        val value = owner.opt(leaf) ?: return ""
        return when {
            value is JSONArray && kind == ValueKind.LIST -> owner.strings(leaf).joinToString(", ")
            value is JSONObject && kind == ValueKind.FLAG -> value.optBoolean("enabled").toString()
            value is JSONObject || value is JSONArray ->
                runCatching { prettyJson(value.toString()).trim() }.getOrDefault(value.toString())
            else -> value.toString()
        }
    }

    fun write(node: JSONObject, raw: String, parse: (String) -> JSONObject) {
        val text = raw.trim()
        val obj = if (parent.isEmpty()) node else node.optJSONObject(parent) ?: run {
            if (text.isEmpty()) return
            require(!node.has(parent) || node.isNull(parent))
            JSONObject().also { node.put(parent, it) }
        }
        val value: Any? = if (text.isEmpty()) null else when (kind) {
            ValueKind.TEXT -> text
            ValueKind.SECRET -> raw
            ValueKind.PORT -> text.toIntOrNull()?.also { require(it in 1..65535) { "端口需为 1–65535" } }
                ?: throw IllegalArgumentException("端口需为 1–65535")
            ValueKind.NUMBER -> text.toLongOrNull()?.also { require(it >= 0) { "数值需为非负整数" } }
                ?: throw IllegalArgumentException("数值需为非负整数")
            ValueKind.FLAG -> obj.optJSONObject(leaf)?.put("enabled", text.toBooleanStrict())
                ?: text.toBooleanStrict()
            ValueKind.LIST -> text.split(',').map(String::trim).filter(String::isNotEmpty)
                .takeIf { it.isNotEmpty() }?.let { JSONArray(it) }
            ValueKind.OBJECT -> parse(text)
            ValueKind.ARRAY -> parse("{\"items\":$text}").also { require(it.length() == 1) }.getJSONArray("items")
        }
        if (value == null) obj.remove(leaf) else obj.put(leaf, value)
        if (parent.isNotEmpty() && obj.length() == 0) node.remove(parent)
    }
}

internal data class NodeSpec(
    val type: String, val name: String, val required: List<NodeField>, val auth: List<NodeField>,
    val optional: List<NodeField>, val advanced: List<NodeField>, val endpoint: Boolean = false
) {
    val fields = required + auth + optional + advanced
    fun initial(): JSONObject = JSONObject().put("type", type).apply {
        if (required.any { it.key == "tls.enabled" }) put("tls", JSONObject().put("enabled", true))
    }

    // Start with a copy of the original. Never reconstruct an existing node
    // from the visible fields, nor coerce untouched listable/reference values.
    fun applyEdits(original: JSONObject, edits: Map<String, String>, validate: Boolean,
                   parse: (String) -> JSONObject = { JSONObject(it) }): JSONObject {
        val node = JSONObject(original.toString())
        require(node.optString("type") == type)
        for (field in fields) {
            val text = edits[field.key]
            if (text != null) field.write(node, text, parse)
            else if (field !in required && field.read(node).isBlank()) {
                val owner = if (field.parent.isEmpty()) node else node.optJSONObject(field.parent)
                if (owner?.has(field.leaf) == true) field.write(node, "", parse)
            }
        }
        // The name and port must not be silently defaulted by a decoder.
        // A field which was already absent on an imported node may have a
        // protocol-specific alternative (e.g. hopping ports or realm).
        if (validate) for (field in required) {
            if (field.key == "server_port" && (node.strings("server_ports").isNotEmpty() ||
                (node.opt("server_ports") as? String)?.isNotBlank() == true)) continue
            if (type == "hysteria2" && node.has("realm") && field.key in listOf("server", "server_port")) continue
            if (type == "hysteria" && field.key.endsWith("_mbps") && node.has(field.key.substringBefore('_'))) continue
            if (type == "openvpn-client" && node.has("servers") && field.key in listOf("server", "server_port")) continue
            require(field.read(node).isNotBlank()) { field.title }
            if (field.key == "tls.enabled") require(node.getJSONObject("tls").getBoolean("enabled")) { field.title }
        }
        return node
    }
}

/** Whitelists follow the pinned option/outbound and endpoint decoders.
 * No catch-all set of proxy credentials, transports or TLS flags. */
internal object NodeSchemas {
    private fun text(key: String, title: String) = NodeField(key, title)
    private fun secret(key: String, title: String) = NodeField(key, title, ValueKind.SECRET)
    private fun number(key: String, title: String) = NodeField(key, title, ValueKind.NUMBER)
    private fun flag(key: String, title: String) = NodeField(key, title, ValueKind.FLAG)
    private fun list(key: String, title: String) = NodeField(key, title, ValueKind.LIST)
    private fun obj(key: String, title: String) = NodeField(key, title, ValueKind.OBJECT)
    private fun array(key: String, title: String) = NodeField(key, title, ValueKind.ARRAY)
    private fun choice(key: String, title: String, vararg values: String) =
        NodeField(key, title, ValueKind.TEXT, values.toList())

    private val tag = text("tag", "名称")
    private val server = text("server", "服务器")
    private val port = NodeField("server_port", "端口", ValueKind.PORT)
    private val host = listOf(server, port)
    private val user = text("username", "用户名")
    private val password = secret("password", "密码")
    private val credentials = listOf(user, password)
    private val uuid = secret("uuid", "UUID")
    private val version = number("version", "协议版本")
    private val network = NodeField("network", "网络类型", ValueKind.LIST, listOf("tcp", "udp"))
    private val tls = flag("tls.enabled", "启用 TLS")
    private val sni = text("tls.server_name", "服务器名称 · SNI")
    private val tlsOptions = listOf(sni, list("tls.alpn", "ALPN"), flag("tls.insecure", "跳过证书验证"))
    private val transport = obj("transport", "传输层")
    private val multiplex = obj("multiplex", "多路复用")
    private val uot = flag("udp_over_tcp", "UDP over TCP")
    private val packet = choice("packet_encoding", "数据包编码", "packetaddr", "xudp")
    private val v2 = listOf(network, tls) + tlsOptions + listOf(transport, multiplex)
    private val hop = listOf(list("server_ports", "跳跃端口范围"), text("hop_interval", "跳跃间隔"))
    private val speed = listOf(number("up_mbps", "上传速率 · Mbps"), number("down_mbps", "下载速率 · Mbps"))
    private val dial = listOf(text("detour", "前置出站"), text("connect_timeout", "连接超时"),
        text("bind_interface", "绑定接口"), text("domain_resolver", "域名解析器"))
    private val client = listOf(number("mtu", "MTU"), text("udp_timeout", "UDP 超时"), flag("on_demand", "按需连接"))

    private fun protocol(type: String, name: String, base: List<NodeField> = host,
        auth: List<NodeField> = emptyList(), options: List<NodeField> = emptyList(),
        extra: List<NodeField> = emptyList(), dialer: Boolean = true, endpoint: Boolean = false) =
        NodeSpec(type, name, listOf(tag) + base, auth, options, extra + if (dialer) dial else emptyList(), endpoint)

    val outbounds = listOf(
        protocol("shadowsocks", "Shadowsocks", host + choice("method", "加密方式", "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305", "aes-128-gcm", "aes-256-gcm", "chacha20-ietf-poly1305", "xchacha20-ietf-poly1305", "none"), listOf(password),
            listOf(text("plugin", "插件"), text("plugin_opts", "插件参数"), network, uot, multiplex)),
        protocol("vless", "VLESS", host + uuid, options = listOf(choice("flow", "流控", "xtls-rprx-vision"), packet) + v2,
            extra = listOf(obj("tls.reality", "REALITY"), obj("tls.utls", "uTLS"))),
        protocol("vmess", "VMess", host + uuid, options = listOf(choice("security", "加密方式", "auto", "aes-128-gcm", "chacha20-poly1305", "none", "zero"),
            number("alter_id", "额外 ID"), packet) + v2,
            extra = listOf(flag("global_padding", "全局填充"), flag("authenticated_length", "认证长度"))),
        protocol("trojan", "Trojan", host + password, options = v2),
        protocol("hysteria2", "Hysteria 2", host + tls, listOf(password),
            tlsOptions + obj("obfs", "混淆") + speed + hop + network, listOf(choice("bbr_profile", "BBR 配置", "standard", "conservative", "aggressive"))),
        protocol("tuic", "TUIC", host + uuid + tls, listOf(password),
            tlsOptions + listOf(choice("congestion_control", "拥塞控制", "cubic", "new_reno", "bbr"), choice("udp_relay_mode", "UDP 转发模式", "native", "quic"),
                flag("udp_over_stream", "UDP 流传输"), text("heartbeat", "心跳间隔"), network),
            listOf(flag("zero_rtt_handshake", "零往返握手"))),
        protocol("anytls", "AnyTLS", host + password + tls, options = tlsOptions,
            extra = listOf(text("idle_session_check_interval", "空闲检查间隔"),
                text("idle_session_timeout", "空闲会话超时"), number("min_idle_session", "最少空闲会话"))),
        protocol("socks", "SOCKS", auth = credentials, options = listOf(choice("version", "SOCKS 版本", "4", "4a", "5"), network, uot)),
        protocol("http", "HTTP", auth = credentials,
            options = listOf(version, text("path", "路径"), obj("headers", "请求头"), tls) + tlsOptions),
        protocol("ssh", "SSH", listOf(server), listOf(text("user", "用户"), password,
            secret("private_key", "私钥"), text("private_key_path", "私钥路径"), secret("private_key_passphrase", "私钥口令")),
            listOf(port, list("host_key", "主机密钥")), listOf(list("host_key_algorithms", "主机密钥算法"),
                text("client_version", "客户端版本"))),
        protocol("shadowtls", "ShadowTLS", host + tls, listOf(password), listOf(version) + tlsOptions),
        protocol("hysteria", "Hysteria", host + speed + tls, listOf(secret("auth_str", "认证字符串"), secret("auth", "认证数据")),
            tlsOptions + text("obfs", "混淆") + hop + network, listOf(flag("disable_mtu_discovery", "禁用 MTU 探测"))),
        protocol("naive", "Naive", host + tls, credentials,
            listOf(sni, obj("extra_headers", "附加请求头"), flag("quic", "QUIC"), uot)),
        protocol("snell", "Snell", host + version + secret("psk", "预共享密钥"), listOf(secret("userkey", "用户密钥")),
            listOf(choice("obfs_mode", "混淆模式", "http", "tls"), text("obfs_host", "混淆主机"), network, flag("reuse", "复用连接"))),
        protocol("cns", "CNS", auth = listOf(secret("key", "密钥"), password),
            options = listOf(text("flag", "标记"), network, obj("headers", "请求头"))),
        protocol("tailcat", "Tailcat", listOf(secret("private_key", "私钥"), text("server_public_key", "服务端公钥"),
            text("server_disco_key", "服务端发现密钥")), listOf(secret("pre_shared_key", "预共享密钥")),
            listOf(text("derp_map_url", "DERP 地图地址"), number("derp_region", "DERP 区域"))),
        protocol("tor", "Tor", emptyList(), options = listOf(text("executable_path", "可执行文件路径"),
            text("data_directory", "数据目录"), list("extra_args", "额外参数"), obj("torrc", "Tor 设置"))),
        protocol("bridge", "Bridge", listOf(text("interface", "接口")), options = listOf(text("bridge_name", "网桥名称")),
            extra = listOf(number("iproute2_table_index", "路由表索引"), number("iproute2_rule_index", "路由规则索引")), dialer = false),
        protocol("direct", "直连", emptyList(), options = listOf(choice("direct_domain_strategy", "域名策略", "prefer_ipv4", "prefer_ipv6", "ipv4_only", "ipv6_only"),
            number("proxy_protocol", "代理协议版本"))),
        protocol("block", "阻断", emptyList(), dialer = false),
        protocol("pass", "放行", emptyList(), dialer = false)
    )
    val endpoints = listOf(
        protocol("wireguard", "WireGuard", listOf(list("address", "本机地址"), secret("private_key", "私钥"),
            array("peers", "对端")), options = client + number("listen_port", "监听端口") + flag("system", "系统接口"),
            extra = listOf(number("workers", "工作线程")), endpoint = true),
        protocol("tailscale", "Tailscale", emptyList(), listOf(secret("auth_key", "认证密钥")),
            listOf(text("hostname", "主机名"), text("control_url", "控制服务地址"), text("exit_node", "出口节点"),
                flag("accept_routes", "接受路由"), flag("ephemeral", "临时设备")),
            listOf(flag("on_demand", "按需连接"), text("state_directory", "状态目录")), endpoint = true),
        protocol("openvpn-client", "OpenVPN", host, credentials,
            client + listOf(text("network", "网络类型"), text("cipher", "加密算法"), obj("tls", "TLS")), endpoint = true),
        protocol("masque-client", "MASQUE", host, credentials,
            client + listOf(text("path", "路径"), obj("headers", "请求头"), tls, sni), endpoint = true),
        protocol("ikev2-client", "IKEv2", host, credentials + secret("pre_shared_key", "预共享密钥"),
            client + listOf(text("local_id", "本地标识"), text("remote_id", "远端标识")), endpoint = true),
        protocol("sstp-client", "SSTP", host, credentials, client + listOf(text("host", "主机名"), tls, sni), endpoint = true),
        protocol("openconnect", "OpenConnect", listOf(server), credentials + secret("cookie", "Cookie"),
            client + listOf(text("flavor", "类型"), text("auth_group", "认证组")), endpoint = true)
    )
    fun find(type: String, endpoint: Boolean) = (if (endpoint) endpoints else outbounds).find { it.type == type }
        ?: NodeSpec(type, type, listOf(tag), emptyList(), emptyList(), emptyList(), endpoint)
}
