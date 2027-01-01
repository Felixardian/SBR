package io.nekohasekai.sfa.flutter

import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.ensureArray(key: String): JSONArray =
    optJSONArray(key) ?: JSONArray().also { put(key, it) }

/** Index of the first Tailscale endpoint in the raw endpoints array, or -1. */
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
 * Rules injected while Tailscale is enabled so tailnet traffic
 * actually reaches the endpoint: the CGNAT/ULA tailnet ranges
 * and MagicDNS names. Identified by exact shape on removal —
 * no marker field, because the kernel rejects unknown rule
 * fields. A hand-written rule with the identical shape is
 * treated as ours.
 */
internal fun tailscaleInjectedRules(tag: String): List<JSONObject> = listOf(
    JSONObject()
        .put("action", "route")
        .put("outbound", tag)
        .put("ip_cidr", JSONArray(listOf("100.64.0.0/10", "fd7a:115c:a1e0::/48"))),
    JSONObject()
        .put("action", "route")
        .put("outbound", tag)
        .put("domain_suffix", JSONArray(listOf("ts.net"))),
)

private fun JSONObject.sameShapeAs(other: JSONObject): Boolean =
    toString() == other.toString() ||
        keys().asSequence().toSet() == other.keys().asSequence().toSet() &&
        keys().asSequence().all { key -> opt(key)?.toString() == other.opt(key)?.toString() }

/** Prepend the injected rules (once) at the head of route.rules. */
internal fun injectTailscaleRules(root: JSONObject, tag: String) {
    val route = root.optJSONObject("route") ?: JSONObject().also { root.put("route", it) }
    val existing = route.optJSONArray("rules") ?: JSONArray()
    val injected = tailscaleInjectedRules(tag)
    val missing = injected.filter { rule ->
        (0 until existing.length()).none { existing.optJSONObject(it)?.sameShapeAs(rule) == true }
    }
    if (missing.isEmpty()) return
    val rules = JSONArray()
    missing.forEach(rules::put)
    for (i in 0 until existing.length()) rules.put(existing.get(i))
    route.put("rules", rules)
}

/** Remove only the exact-shape injected rules for [tag]. */
internal fun removeTailscaleRules(root: JSONObject, tag: String) {
    val route = root.optJSONObject("route") ?: return
    val existing = route.optJSONArray("rules") ?: return
    val injected = tailscaleInjectedRules(tag)
    val kept = JSONArray()
    for (i in 0 until existing.length()) {
        val rule = existing.optJSONObject(i)
        if (rule != null && injected.any { rule.sameShapeAs(it) }) continue
        kept.put(existing.get(i))
    }
    if (kept.length() == existing.length()) return
    if (kept.length() == 0) route.remove("rules") else route.put("rules", kept)
    if (route.length() == 0) root.remove("route")
}

/**
 * Enable/disable Tailscale on a deep-copied root. Disabling removes the
 * endpoint and returns it as the stash so re-enabling restores exact values.
 * Enabling also injects the tailnet route rules; disabling removes
 * exactly those injected rules and nothing else.
 */
internal fun setTailscaleEnabled(
    root: JSONObject,
    enabled: Boolean,
    stash: JSONObject?,
): JSONObject? {
    val index = tailscaleEndpointIndex(root)
    if (enabled) {
        if (index >= 0) {
            val tag = root.optJSONArray("endpoints")
                ?.optJSONObject(index)?.optString("tag").orEmpty()
            if (tag.isNotEmpty()) injectTailscaleRules(root, tag)
            return null
        }
        val endpoint = stash?.let { JSONObject(it.toString()) }
            ?: JSONObject().put("type", "tailscale").put("tag", "tailscale")
        if (endpoint.optString("type") != "tailscale") endpoint.put("type", "tailscale")
        if (endpoint.optString("tag").isEmpty()) endpoint.put("tag", "tailscale")
        root.ensureArray("endpoints").put(endpoint)
        injectTailscaleRules(root, endpoint.optString("tag"))
        return null
    }
    if (index < 0) return stash
    val endpoints = root.optJSONArray("endpoints") ?: return stash
    val removed = endpoints.optJSONObject(index)
    removed?.optString("tag")?.takeIf { it.isNotEmpty() }
        ?.let { removeTailscaleRules(root, it) }
    endpoints.remove(index)
    if (endpoints.length() == 0) root.remove("endpoints")
    return removed?.let { JSONObject(it.toString()) }
}

/**
 * Detour candidates for the settings-page picker: outbound and
 * non-Tailscale endpoint tags from the same profile, groups first
 * (selector/urltest/loadbalance), then nodes, each in config order.
 */
internal fun tailscaleDetourTargets(root: JSONObject): List<Map<String, String>> {
    val groups = mutableListOf<Map<String, String>>()
    val nodes = mutableListOf<Map<String, String>>()
    for (key in listOf("outbounds", "endpoints")) {
        val array = root.optJSONArray(key) ?: continue
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val type = item.optString("type")
            val tag = item.optString("tag")
            if (tag.isEmpty() || type == "tailscale") continue
            val entry = mapOf("tag" to tag, "type" to type)
            if (type in setOf("selector", "urltest", "loadbalance")) groups += entry else nodes += entry
        }
    }
    return (groups + nodes).distinctBy { it["tag"] }
}

/**
 * Edit one field on the stashed endpoint while Tailscale is disabled
 * (the FlClash settings page edits stored settings before enabling).
 * Unknown fields in the stash are preserved exactly.
 */
internal fun updateTailscaleStashField(stash: JSONObject?, key: String, value: Any?): JSONObject {
    val endpoint = stash?.let { JSONObject(it.toString()) }
        ?: JSONObject().put("type", "tailscale").put("tag", "tailscale")
    if (endpoint.optString("type") != "tailscale") endpoint.put("type", "tailscale")
    if (endpoint.optString("tag").isEmpty()) endpoint.put("tag", "tailscale")
    when {
        value == null || value == false || (value is String && value.isBlank()) ->
            endpoint.remove(key)
        value is String -> endpoint.put(key, value.trim())
        else -> endpoint.put(key, value)
    }
    return endpoint
}

/** Set one field on the managed endpoint; blank strings and false remove the key. */
internal fun updateTailscaleField(root: JSONObject, key: String, value: Any?) {
    val index = tailscaleEndpointIndex(root)
    if (index < 0) return
    val endpoint = root.optJSONArray("endpoints")?.optJSONObject(index) ?: return
    when {
        value == null || value == false || (value is String && value.isBlank()) ->
            endpoint.remove(key)
        value is String -> endpoint.put(key, value.trim())
        else -> endpoint.put(key, value)
    }
}
