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
 * Enable/disable Tailscale on a deep-copied root. Disabling removes the
 * endpoint and returns it as the stash so re-enabling restores exact values.
 */
internal fun setTailscaleEnabled(
    root: JSONObject,
    enabled: Boolean,
    stash: JSONObject?,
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
    val endpoints = root.optJSONArray("endpoints") ?: return stash
    val removed = endpoints.optJSONObject(index)
    endpoints.remove(index)
    if (endpoints.length() == 0) root.remove("endpoints")
    return removed?.let { JSONObject(it.toString()) }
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
