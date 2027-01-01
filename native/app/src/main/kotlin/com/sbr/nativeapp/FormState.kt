package com.sbr.nativeapp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

// Form state for the dedicated editors. build() copies the original entry
// and applies only managed fields: blank optionals are removed, unknown
// fields survive verbatim, and type-inapplicable known fields drop out.

internal class GroupFormState(private val original: JSONObject) {
    var tag by mutableStateOf(original.optString("tag"))
    var type by mutableStateOf(original.optString("type").ifBlank { "selector" })
    var members by mutableStateOf(
        (0 until (original.optJSONArray("outbounds")?.length() ?: 0))
            .mapNotNull { original.optJSONArray("outbounds")?.opt(it) as? String }
            .filter(String::isNotBlank).toSet())
    var providers by mutableStateOf(
        (0 until (original.optJSONArray("providers")?.length() ?: 0))
            .mapNotNull { original.optJSONArray("providers")?.opt(it) as? String }
            .filter(String::isNotBlank).toSet())
    var useAll by mutableStateOf(original.opt("use_all_providers") == true)
    var defaultTag by mutableStateOf(original.optString("default"))
    var url by mutableStateOf(original.optString("url"))
    var interval by mutableStateOf(original.optString("interval"))
    var tolerance by mutableStateOf(
        if (original.has("tolerance")) original.opt("tolerance").toString() else "")
    var idleTimeout by mutableStateOf(original.optString("idle_timeout"))
    var ttl by mutableStateOf(original.optString("ttl"))
    var strategy by mutableStateOf(original.optString("strategy"))
    var interrupt by mutableStateOf(original.opt("interrupt_exist_connections") == true)
    var interruptSet by mutableStateOf(original.has("interrupt_exist_connections"))

    /** Embedded (non-string) members the selector cannot manage. */
    val embedded: Int = (0 until (original.optJSONArray("outbounds")?.length() ?: 0))
        .count { original.optJSONArray("outbounds")?.opt(it) !is String }

    fun problem(): String? = Document.groupProblem(type, tag,
        members.size + embedded, providers.size, useAll,
        url, interval, tolerance, idleTimeout, ttl)

    fun build(): JSONObject {
        val item = JSONObject(original.toString())
        item.put("type", type)
        item.put("tag", tag.trim())
        // Keep original member order and embedded definitions; append new
        // selections after them. Deselected string refs drop out.
        val kept = JSONArray()
        val seen = hashSetOf<String>()
        val source = original.optJSONArray("outbounds")
        for (i in 0 until (source?.length() ?: 0)) {
            val member = source?.opt(i)
            if (member is String) {
                if (member in members && seen.add(member)) kept.put(member)
            } else if (member != null) kept.put(member)
        }
        for (member in members) if (seen.add(member)) kept.put(member)
        if (kept.length() > 0) item.put("outbounds", kept) else item.remove("outbounds")
        if (providers.isNotEmpty()) item.put("providers", JSONArray(providers.toList()))
        else item.remove("providers")
        if (useAll) item.put("use_all_providers", true) else item.remove("use_all_providers")
        // A default pointing outside the member list would dangle.
        val fallback = defaultTag.trim().takeIf { it.isNotEmpty() && it in members }
        if (fallback != null) item.put("default", fallback) else item.remove("default")
        fun text(key: String, value: String, applies: Boolean) {
            if (applies && value.isNotBlank()) item.put(key, value.trim()) else item.remove(key)
        }
        text("url", url, type != "selector")
        text("interval", interval, type != "selector")
        text("idle_timeout", idleTimeout, type != "selector")
        text("ttl", ttl, type == "loadbalance")
        text("strategy", strategy, type == "loadbalance")
        if (type == "urltest" && tolerance.isNotBlank())
            item.put("tolerance", tolerance.trim().toLong())
        else item.remove("tolerance")
        if (type != "loadbalance" && interruptSet)
            item.put("interrupt_exist_connections", interrupt)
        else item.remove("interrupt_exist_connections")
        return item
    }

    companion object {
        val known = setOf("tag", "type", "outbounds", "providers", "use_all_providers",
            "default", "url", "interval", "tolerance", "idle_timeout", "ttl", "strategy",
            "interrupt_exist_connections")
    }
}

internal class ProviderFormState(private val original: JSONObject, groups: List<ProviderGroup>) {
    val knownType: Boolean = original.optString("type") in Document.providerTypes
    var tag by mutableStateOf(original.optString("tag"))
    var type by mutableStateOf(original.optString("type").ifBlank { "remote" })
    var url by mutableStateOf(original.optString("url"))
    var path by mutableStateOf(original.optString("path"))
    private val originalInterval = original.optString("update_interval")
    var intervalMinutes by mutableStateOf(
        Document.durationMinutes(originalInterval)?.takeIf { it > 0 }?.toString().orEmpty())
    var joined by mutableStateOf(groups.filter { it.checked && !it.all }.map { it.index }.toSet())

    fun problem(): String? =
        if (!knownType) null
        else Document.providerProblem(type, tag, url, path, intervalMinutes)

    fun build(): JSONObject {
        val item = JSONObject(original.toString())
        if (!knownType) return item
        item.put("type", type)
        item.put("tag", tag.trim())
        if (type == "remote") {
            item.put("url", url.trim())
            val minutes = intervalMinutes.trim().toLongOrNull()
            when {
                minutes == null -> item.remove("update_interval")
                // Unchanged interval keeps its original spelling ("6h").
                minutes == Document.durationMinutes(originalInterval) ->
                    item.put("update_interval", originalInterval)
                else -> item.put("update_interval", "${minutes}m")
            }
        } else {
            item.put("path", path.trim())
        }
        return item
    }

    companion object {
        val known = setOf("tag", "type", "url", "path", "update_interval")
    }
}

// ---------------------------------------------------------------- general

internal enum class GeneralKind { ENUM, BOOL, TEXT }

internal data class GeneralField(
    val section: String, val title: String, val path: String,
    val kind: GeneralKind, val options: List<String> = emptyList(),
    val masked: Boolean = false
)

/** The 26 general fields, mirroring the Flutter general config editor. */
internal fun generalFieldList(
    dnsTags: List<String>, outboundTags: List<String>, modes: List<String>
): List<GeneralField> = listOf(
    GeneralField("日志", "日志级别", "log.level", GeneralKind.ENUM,
        listOf("panic", "fatal", "error", "warn", "info", "debug", "trace")),
    GeneralField("日志", "日志时间戳", "log.timestamp", GeneralKind.BOOL),
    GeneralField("日志", "禁用日志", "log.disabled", GeneralKind.BOOL),
    GeneralField("日志", "输出文件", "log.output", GeneralKind.TEXT),
    GeneralField("DNS", "最终服务器", "dns.final", GeneralKind.ENUM, dnsTags),
    GeneralField("DNS", "策略", "dns.strategy", GeneralKind.ENUM,
        listOf("prefer_ipv4", "prefer_ipv6", "ipv4_only", "ipv6_only")),
    GeneralField("DNS", "禁用缓存", "dns.disable_cache", GeneralKind.BOOL),
    GeneralField("DNS", "禁用过期", "dns.disable_expire", GeneralKind.BOOL),
    GeneralField("DNS", "独立缓存", "dns.independent_cache", GeneralKind.BOOL),
    GeneralField("DNS", "反向映射", "dns.reverse_mapping", GeneralKind.BOOL),
    GeneralField("DNS", "客户端子网", "dns.client_subnet", GeneralKind.TEXT),
    GeneralField("路由", "最终出站", "route.final", GeneralKind.ENUM,
        (outboundTags + listOf("direct", "block")).distinct()),
    GeneralField("路由", "自动检测网络接口", "route.auto_detect_interface", GeneralKind.BOOL),
    GeneralField("路由", "默认域名解析器", "route.default_domain_resolver",
        GeneralKind.ENUM, dnsTags),
    GeneralField("路由", "默认接口", "route.default_interface", GeneralKind.TEXT),
    GeneralField("路由", "覆写 Android VPN", "route.override_android_vpn", GeneralKind.BOOL),
    GeneralField("Clash API", "默认模式", "experimental.clash_api.default_mode",
        GeneralKind.ENUM, modes),
    GeneralField("Clash API", "外部控制", "experimental.clash_api.external_controller",
        GeneralKind.TEXT),
    GeneralField("Clash API", "外部 UI", "experimental.clash_api.external_ui",
        GeneralKind.TEXT),
    GeneralField("Clash API", "密钥", "experimental.clash_api.secret",
        GeneralKind.TEXT, masked = true),
    GeneralField("V2Ray API", "监听", "experimental.v2ray_api.listen", GeneralKind.TEXT),
    GeneralField("缓存文件", "启用缓存文件", "experimental.cache_file.enabled",
        GeneralKind.BOOL),
    GeneralField("缓存文件", "保存 FakeIP", "experimental.cache_file.store_fakeip",
        GeneralKind.BOOL),
    GeneralField("缓存文件", "保存 RDRC", "experimental.cache_file.store_rdrc",
        GeneralKind.BOOL),
    GeneralField("缓存文件", "缓存路径", "experimental.cache_file.path", GeneralKind.TEXT),
    GeneralField("缓存文件", "缓存 ID", "experimental.cache_file.cache_id", GeneralKind.TEXT)
)

internal fun generalValue(root: JSONObject, path: String): Any? {
    var value: Any? = root
    for (part in path.split('.')) {
        value = (value as? JSONObject)?.opt(part) ?: return null
    }
    return value.takeUnless { it === JSONObject.NULL }
}
