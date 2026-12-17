package io.nekohasekai.libbox

import android.util.Log
import com.sbr.box.core.SingBoxNative
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * libbox entry points shimmed over the Rust kernel.
 *
 * Implemented for real: checkConfig, version, hasTunInbound
 * (config JSON), formatConfig (JSON reformat only, no option
 * normalization), listUIConfigProviders (config JSON), HTTP task
 * (HttpURLConnection), zip archive (plain zip), formatBytes,
 * proxyDisplayType, standalone local command client, processing
 * status (when running).
 *
 * ui_* config transforms call the kernel JNI surface.
 * MitM CA generation,
 * remote command, shell/bridge/auto-redirect/neighbor sessions
 * throws [unsupported] with an explicit message. The UI entries
 * stay; they fail loudly instead of silently doing nothing.
 */
object Libbox {
    private const val TAG = "LibboxShim"

    // Command types (CommandClientOptions.addCommand)
    const val CommandStatus: Long = 1
    const val CommandGroup: Long = 2
    const val CommandLog: Long = 3
    const val CommandClashMode: Long = 4
    const val CommandConnections: Long = 5
    const val CommandOutbounds: Long = 6

    // Connection event types
    const val ConnectionEventNew: Long = 0
    const val ConnectionEventUpdate: Long = 1
    const val ConnectionEventClosed: Long = 2

    // Interface types (kernel get_interfaces JSON contract)
    const val InterfaceTypeWIFI: Long = 0
    const val InterfaceTypeCellular: Long = 1
    const val InterfaceTypeEthernet: Long = 2
    const val InterfaceTypeOther: Long = 3

    const val DNSModeDisabled: String = "disabled"

    const val ProfileTypeLocal: Long = 0
    const val ProfileTypeRemote: Long = 1

    const val STUNDefaultServer: String = "stun.l.google.com:19302"
    const val STUNPhaseDone: Long = 4

    @Volatile
    private var setupOptions: SetupOptions? = null

    val workingPath: String get() = setupOptions?.workingPath.orEmpty()

    fun setLocale(locale: String) {
        Log.d(TAG, "setLocale($locale): Rust 测试包无 locale JNI，忽略")
    }

    fun setup(options: SetupOptions) {
        setupOptions = options
        listOf(options.basePath, options.workingPath, options.tempPath)
            .filter { it.isNotEmpty() }
            .forEach { runCatching { File(it).mkdirs() } }
    }

    fun reloadSetupOptions(options: SetupOptions) {
        setup(options)
    }

    fun version(): String = runCatching { SingBoxNative.nativeVersion() }
        .getOrElse { "sing-box-rust (native library unavailable: ${it.message})" }

    fun goVersion(): String = "n/a (Rust kernel, no Go runtime)"

    fun checkConfig(config: String) {
        try {
            SingBoxNative.nativeCheckConfig(config)
        } catch (error: UnsatisfiedLinkError) {
            throw IllegalStateException("Rust 内核库 libsingbox_ffi.so 未加载：${error.message}", error)
        }
    }

    /**
     * JSON reformat only. Unlike libbox FormatConfig this does not
     * re-marshal through option structs, so defaults/field order
     * are not normalized. Throws on invalid JSON (callers use that
     * to distinguish complete configs from node lists).
     */
    fun formatConfig(config: String): StringBox {
        val stripped = stripJsonComments(config).trim()
        val root = JSONObject(stripped)
        return StringBox(root.toString(2))
    }

    fun hasTunInbound(config: String): Boolean {
        val root = JSONObject(stripJsonComments(config))
        val inbounds = root.optJSONArray("inbounds") ?: return false
        for (index in 0 until inbounds.length()) {
            if (inbounds.optJSONObject(index)?.optString("type") == "tun") return true
        }
        return false
    }

    /**
     * Whether starting this config needs a MitM CA injected. The
     * Rust JNI layer has no CA generation/injection surface yet, so
     * a config that needs one fails start with an explicit message
     * instead of running MitM without a CA.
     */
    fun needsUIMITMCA(config: String): Boolean {
        val root = runCatching { JSONObject(stripJsonComments(config)) }.getOrNull() ?: return false
        val experimental = root.optJSONObject("experimental") ?: return false
        val mitm = experimental.optJSONObject("mitm")
        val mitmActive = mitm?.optBoolean("enabled") == true &&
            (mitm.optJSONArray("hosts")?.length() ?: 0) > 0
        val modules = experimental.optJSONArray("modules")
        var moduleMitmActive = false
        if (modules != null) {
            for (index in 0 until modules.length()) {
                val module = modules.optJSONObject(index) ?: continue
                if (module.optBoolean("enabled", true) == false) continue
                val moduleHosts = module.optJSONObject("mitm")?.optJSONArray("hosts")?.length() ?: 0
                if (moduleHosts > 0) moduleMitmActive = true
            }
        }
        if (mitmActive || moduleMitmActive) {
            unsupported("MitM（CA 生成/注入未接 JNI，请先关闭 MitM/模块的 MitM 主机）")
        }
        return false
    }

    fun setUIScriptNotificationHandler(handler: UIScriptNotificationHandler?) {
        RustCore.scriptNotificationHandler = handler
    }

    fun promoteOOMDraft() {
        Log.d(TAG, "promoteOOMDraft: Rust 测试包无 OOM 报告草稿，忽略")
    }

    fun discardPowerReportDraft() {
        Log.d(TAG, "discardPowerReportDraft: Rust 测试包无功耗报告草稿，忽略")
    }

    fun stopUICapture() {
        Log.d(TAG, "stopUICapture: Rust 测试包无 capture 会话，忽略")
    }

    fun readUICaptureStatus(): String {
        val server = RustCore.activeServer
        if (server != null && server.running) {
            return runCatching {
                SingBoxNative.nativeProcessingStatus(server.requireRunningHandle())
            }.getOrElse { """{"active":false,"mitmActive":false}""" }
        }
        return """{"active":false,"mitmActive":false}"""
    }

    fun generateUICaptureCA(publicKey: ByteArray, signer: UICaptureSigner): String =
        unsupported("MitM CA 生成")

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return if (value >= 100) {
            "${value.toInt()} ${units[unit]}"
        } else {
            String.format(java.util.Locale.US, "%.1f %s", value, units[unit])
        }
    }

    fun proxyDisplayType(type: String): String = when (type) {
        "selector" -> "Selector"
        "urltest" -> "URLTest"
        "loadbalance" -> "LoadBalance"
        "direct" -> "Direct"
        "block" -> "Block"
        "dns" -> "DNS"
        "socks" -> "SOCKS"
        "http" -> "HTTP"
        "shadowsocks" -> "Shadowsocks"
        "vmess" -> "VMess"
        "vless" -> "VLESS"
        "trojan" -> "Trojan"
        "hysteria" -> "Hysteria"
        "hysteria2" -> "Hysteria2"
        "tuic" -> "TUIC"
        "wireguard" -> "WireGuard"
        "ssh" -> "SSH"
        "anytls" -> "AnyTLS"
        "shadowtls" -> "ShadowTLS"
        "naive" -> "Naive"
        "snell" -> "Snell"
        "tor" -> "Tor"
        else -> type
    }

    fun formatNATMapping(code: Int): String = "未知($code)"
    fun formatNATFiltering(code: Int): String = "未知($code)"

    fun createZipArchive(sourceDir: String, destination: String, useAgeEncryption: Boolean) {
        if (useAgeEncryption) unsupported("报告 age 加密打包（可改用未加密 zip）")
        val source = File(sourceDir)
        val target = File(destination)
        target.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            source.walkTopDown().filter { it.isFile }.forEach { file ->
                val name = file.relativeTo(source).path
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /**
     * Provider entries + referencing groups parsed from the config
     * JSON (shape read by BoxNodeSubscriptions.providers).
     */
    fun listUIConfigProviders(content: String): String {
        val root = JSONObject(stripJsonComments(content))
        val outbounds = root.optJSONArray("outbounds") ?: JSONArray()
        val groups = JSONArray()
        val groupRefs = mutableMapOf<String, MutableList<String>>()
        val useAllGroups = mutableMapOf<String, MutableList<String>>()
        for (index in 0 until outbounds.length()) {
            val outbound = outbounds.optJSONObject(index) ?: continue
            val type = outbound.optString("type")
            if (type !in setOf("selector", "urltest", "loadbalance")) continue
            val tag = outbound.optString("tag")
            val providers = outbound.optJSONArray("providers")
            val providerTags = if (providers == null) {
                emptyList()
            } else {
                (0 until providers.length()).map { providers.optString(it) }.filter { it.isNotEmpty() }
            }
            val useAll = outbound.optBoolean("use_all_providers", false)
            if (providerTags.isEmpty() && !useAll) continue
            groups.put(
                JSONObject()
                    .put("tag", tag)
                    .put("type", type)
                    .put("providers", JSONArray(providerTags))
                    .put("useAllProviders", useAll),
            )
            providerTags.forEach { providerTag ->
                groupRefs.getOrPut(providerTag) { mutableListOf() }.add(tag)
            }
            if (useAll) {
                // Filled in per provider below once tags are known.
                useAllGroups[tag] = mutableListOf()
            }
        }
        val providersArray = root.optJSONArray("providers") ?: JSONArray()
        val providers = JSONArray()
        for (index in 0 until providersArray.length()) {
            val entry = providersArray.optJSONObject(index) ?: continue
            val tag = entry.optString("tag")
            providers.put(
                JSONObject()
                    .put("tag", tag)
                    .put("type", entry.optString("type"))
                    .put("url", entry.optString("url"))
                    .put("updateInterval", entry.optString("update_interval"))
                    .put(
                        "healthCheckEnabled",
                        entry.optJSONObject("health_check")?.optBoolean("enabled", true) ?: false,
                    )
                    .put("groups", JSONArray(groupRefs[tag].orEmpty()))
                    .put("useAllGroups", JSONArray(useAllGroups.keys.toList())),
            )
        }
        return JSONObject().put("providers", providers).put("groups", groups).toString()
    }

    fun newStandaloneCommandClient(): CommandClient = CommandClient(null, null, null)

    fun newStandaloneRemoteCommandClient(options: RemoteConnectionOptions): CommandClient =
        CommandClient(null, null, options)

    fun newRemoteCommandClient(
        handler: CommandClientHandler,
        options: CommandClientOptions,
        remoteOptions: RemoteConnectionOptions,
    ): CommandClient = CommandClient(handler, options, remoteOptions)

    fun newUIHTTPTask(): UIHTTPTask = HttpURLConnectionTask()

    private class HttpURLConnectionTask : UIHTTPTask {
        @Volatile
        private var connection: HttpURLConnection? = null

        override fun profileGet(url: String, userAgent: String): StringBox {
            val conn = URL(url).openConnection() as HttpURLConnection
            connection = conn
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = true
            if (userAgent.isNotEmpty()) conn.setRequestProperty("User-Agent", userAgent)
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code for $url")
                }
                val body = conn.inputStream.use { it.readBytes() }
                return StringBox(body.toString(Charsets.UTF_8))
            } finally {
                conn.disconnect()
                connection = null
            }
        }

        override fun close() {
            runCatching { connection?.disconnect() }
        }
    }

    // --------------------------------------------------------------
    // Explicitly unsupported surfaces
    // --------------------------------------------------------------

    fun getUIDefaultConfig(): StringBox = StringBox(SingBoxNative.nativeUiDefaultConfig())
    fun parseUINodes(content: String): StringBox = StringBox(SingBoxNative.nativeUiParseNodes(content))
    fun addUIConfigNodes(config: String, nodes: String, normalizeAuto: Boolean): UIConfigNodesUpdate {
        val root = JSONObject(SingBoxNative.nativeUiAddConfigNodes(config, nodes, normalizeAuto))
        return UIConfigNodesUpdate(root.optString("config"), root.optInt("added"), root.optInt("skipped"), root.optJSONArray("warnings")?.toString() ?: "[]")
    }

    fun preserveUIConfigNodes(previous: String, next: String): StringBox =
        StringBox(SingBoxNative.nativeUiPreserveConfigNodes(previous, next))

    fun removeUIRetiredCaptureOptions(config: String): String =
        SingBoxNative.nativeUiRemoveRetiredCaptureOptions(config)

    fun removeUIConfigNodes(config: String, tags: String, normalizeAuto: Boolean): StringBox =
        StringBox(SingBoxNative.nativeUiRemoveConfigNodes(config, tags, normalizeAuto))

    fun setUIConfigNode(config: String, tag: String, node: String): StringBox =
        StringBox(SingBoxNative.nativeUiSetConfigNode(config, tag, node))

    fun setUILANProxyEnabled(config: String, enabled: Boolean, initialPort: Int): StringBox =
        StringBox(SingBoxNative.nativeUiSetLanProxyEnabled(config, enabled, initialPort))

    fun describeProfileModule(content: String, moduleId: String): String =
        SingBoxNative.nativeUiDescribeProfileModule(content, moduleId)

    fun describeProfileModulePanels(content: String): String =
        SingBoxNative.nativeUiDescribeProfileModulePanels(content)

    fun decodeProfileContent(data: ByteArray): ProfileContentResult {
        val root = JSONObject(SingBoxNative.nativeUiDecodeProfileContent(data))
        return ProfileContentResult(
            root.optLong("type"), root.optString("name"), root.optString("config"),
            root.optString("remotePath"), root.optBoolean("autoUpdate"),
            root.optInt("autoUpdateInterval"), root.optLong("lastUpdated"),
        )
    }

    fun applyUIProviderSubscription(config: String, entry: String, groups: String): String =
        SingBoxNative.nativeUiApplyProviderSubscription(config, entry, groups)

    fun removeUIProviderSubscription(config: String, tag: String): String =
        SingBoxNative.nativeUiRemoveProviderSubscription(config, tag)

    fun applyUISubscriptionNodes(
        config: String,
        incoming: String,
        previousTags: String,
        normalizeAuto: Boolean,
    ): UISubscriptionUpdate {
        val root = JSONObject(SingBoxNative.nativeUiApplySubscriptionNodes(config, incoming, previousTags, normalizeAuto))
        return UISubscriptionUpdate(
            root.optString("config"), root.optJSONArray("tags")?.toString() ?: "[]",
            root.optInt("added"), root.optInt("skipped"),
            root.optJSONArray("warnings")?.toString() ?: "[]",
        )
    }

    fun retainUISubscriptionNodes(config: String, tags: String): StringBox =
        StringBox(SingBoxNative.nativeUiRetainSubscriptionNodes(config, tags))

    fun newUIWARPRegistrationTask(): UIWARPRegistrationTask {
        val task = SingBoxNative.nativeUiWarpTaskCreate()
        return object : UIWARPRegistrationTask {
            override fun register(name: String, version: Int): String =
                SingBoxNative.nativeUiWarpTaskRegister(task, name, version)
            override fun registerWireGuard(name: String): String =
                SingBoxNative.nativeUiWarpTaskRegisterWireGuard(task, name)
            override fun close() {
                runCatching { SingBoxNative.nativeUiWarpTaskClose(task) }
                runCatching { SingBoxNative.nativeUiWarpTaskDestroy(task) }
            }
        }
    }

    fun newSTUNTest(): STUNTest = STUNTest()

    fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner = unsupported("旧版 Android 连接归属查询（findConnectionOwner）")

    fun openNativePipeSession(
        shell: String,
        homeDir: String,
        args: StringIterator,
        environ: StringIterator,
        uid: Int,
        gid: Int,
        groups: Int32Iterator?,
    ): ShellSession = unsupported("原生 shell 会话（openNativePipeSession）")

    fun openNativeShellSession(
        shell: String,
        homeDir: String,
        args: StringIterator,
        environ: StringIterator,
        term: String?,
        rows: Int,
        cols: Int,
        uid: Int,
        gid: Int,
        groups: Int32Iterator?,
    ): ShellSession = unsupported("原生 shell 会话（openNativeShellSession）")

    fun subscribeNeighborTable(listener: NeighborUpdateListener): NeighborSubscription =
        unsupported("邻居表订阅（subscribeNeighborTable）")

    fun newBridgeService(options: BridgeOptions): BridgeSession =
        unsupported("bridge 服务（newBridgeService）")

    fun newAutoRedirectService(options: ByteArray, handler: AutoRedirectHandler): AutoRedirectSession =
        unsupported("auto-redirect 服务（newAutoRedirectService）")

    /** Strips // and /* */ JSONC comments outside string literals. */
    internal fun stripJsonComments(input: String): String {
        val out = StringBuilder(input.length)
        var i = 0
        var inString = false
        var escaped = false
        while (i < input.length) {
            val ch = input[i]
            if (inString) {
                out.append(ch)
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                i++
                continue
            }
            if (ch == '"') {
                inString = true
                out.append(ch)
                i++
            } else if (ch == '/' && i + 1 < input.length && input[i + 1] == '/') {
                i += 2
                while (i < input.length && input[i] != '\n') i++
            } else if (ch == '/' && i + 1 < input.length && input[i + 1] == '*') {
                i += 2
                while (i + 1 < input.length && !(input[i] == '*' && input[i + 1] == '/')) i++
                i = if (i + 1 < input.length) i + 2 else input.length
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }
}
