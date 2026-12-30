package io.nekohasekai.sfa.flutter

import org.json.JSONArray
import org.json.JSONObject

/** The dashboard needs counts, mode labels and the stopped-service group picker only. */
internal object ProfileOverview {
    private val groupTypes = setOf("selector", "urltest", "loadbalance")
    private val builtins = setOf("direct", "block", "dns")
    private val sections = listOf("endpoints", "http_clients", "certificate_providers", "services", "network_namespaces")

    fun from(root: JSONObject, revision: String, stats: Map<String, Any>): Map<String, Any?> {
        val modes = linkedSetOf("Rule")
        fun collect(value: Any?) {
            when (value) {
                is JSONObject -> {
                    (value.opt("clash_mode") as? String)?.takeIf { it.isNotEmpty() }?.let(modes::add)
                    value.keys().forEach { collect(value.opt(it)) }
                }
                is JSONArray -> for (i in 0 until value.length()) collect(value.opt(i))
            }
        }
        collect(root.opt("route"))
        collect(root.opt("dns"))
        val groups = mutableListOf<Map<String, Any?>>()
        var localCount = 0
        val items = root.optJSONArray("outbounds")
        for (i in 0 until (items?.length() ?: 0)) {
            val item = items?.optJSONObject(i) ?: continue
            val type = item.opt("type") as? String ?: continue
            if (type in groupTypes) {
                groups += mapOf(
                    "tag" to item.optString("tag"),
                    "type" to type,
                    "default" to item.optString("default"),
                    "outbounds" to strings(item.optJSONArray("outbounds")),
                    "use_all_providers" to (item.opt("use_all_providers") == true),
                    "providers" to strings(item.optJSONArray("providers")),
                )
            } else if (type !in builtins) {
                localCount++
            }
        }
        val counts = stats.filterValues { it is Int }.toMutableMap()
        for (section in sections) counts[section] = root.optJSONArray(section)?.length() ?: 0
        for (section in listOf("ntp", "certificate")) counts[section] = if (root.optJSONObject(section) == null) 0 else 1
        counts["localNodes"] = localCount
        return mapOf(
            "revision" to revision,
            "modes" to modes.toList(),
            "defaultMode" to root.optJSONObject("experimental")?.optJSONObject("clash_api")?.optString("default_mode"),
            "groups" to groups,
            "stats" to counts,
        )
    }

    private fun strings(array: JSONArray?): List<String> =
        (0 until (array?.length() ?: 0)).mapNotNull { array?.opt(it) as? String }
}
