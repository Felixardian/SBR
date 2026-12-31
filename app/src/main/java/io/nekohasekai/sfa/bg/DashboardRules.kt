package io.nekohasekai.sfa.bg

import org.json.JSONArray
import org.json.JSONObject

/** Project only routing conditions and actions from the effective running
 * document in :core. No profile, endpoint, key or subscription crosses IPC. */
internal object DashboardRules {
    private val fields = setOf(
        "type", "mode", "invert", "inbound", "ip_version", "network", "protocol", "domain",
        "domain_suffix", "domain_keyword", "domain_regex", "source_ip_cidr", "ip_cidr",
        "source_port", "source_port_range", "port", "port_range", "process_name", "package_name",
        "ip_is_private", "source_ip_is_private", "clash_mode", "network_type", "rule_set",
        "rule_set_ip_cidr_match_source", "action", "outbound", "server", "geoip", "geosite",
        "network_is_expensive", "network_is_constrained", "client", "query_type", "sniffer",
    )

    private fun describe(rule: JSONObject, depth: Int = 0): String = buildString {
        for (key in rule.keys()) {
            if (length >= 2048) break
            val value = rule.opt(key) ?: continue
            if (key == "rules" && depth < 8 && value is JSONArray) {
                for (index in 0 until value.length()) {
                    if (length >= 2048) break
                    val child = value.optJSONObject(index) ?: continue
                    append(" (").append(describe(child, depth + 1)).append(")")
                }
            } else if (key in fields) {
                val text = if (value is JSONArray) {
                    (0 until minOf(value.length(), 48)).mapNotNull {
                        value.opt(it)?.takeUnless { item -> item is JSONObject || item is JSONArray }
                    }.joinToString(", ") + if (value.length() > 48) "…" else ""
                } else if (value is JSONObject) continue else value.toString()
                if (isNotEmpty()) append(" · ")
                append(key).append('=').append(text.take(2048))
            }
        }
    }.trim().ifBlank { "∗" }.let { if (it.length > 2048) it.take(2048) + "…" else it }

    fun snapshot(config: String, offset: Int, limit: Int): JSONObject {
        require(offset >= 0 && limit in 0..128)
        val rules = JSONObject(config).optJSONObject("route")?.optJSONArray("rules") ?: JSONArray()
        val rows = JSONArray()
        for (i in offset until minOf(rules.length().toLong(), offset.toLong() + limit.toLong()).toInt()) {
            rows.put(describe(rules.getJSONObject(i)))
        }
        return JSONObject().put("total", rules.length()).put("entries", rows)
    }
}
