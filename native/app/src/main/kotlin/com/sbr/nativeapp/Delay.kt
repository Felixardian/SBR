package com.sbr.nativeapp

import org.json.JSONArray
import org.json.JSONObject

internal data class DelayGroup(
    val name: String, val selected: String, val members: List<String>,
    val delays: Map<String, Int>, val total: Int, val status: String
) {
    fun label(member: String): String = delays[member]?.let { "$it ms" } ?: when (status) {
        "done" -> "未响应"
        "testing" -> "测速中"
        else -> "未测速"
    }
    fun ordered(sort: Boolean) = if (sort) members.sortedBy { delays[it] ?: Int.MAX_VALUE } else members

    companion object {
        fun read(row: JSONArray): DelayGroup {
            val members = row.getJSONArray(2)
            val tags = mutableListOf<String>()
            val times = mutableMapOf<String, Int>()
            for (i in 0 until members.length()) {
                val tuple = members.getJSONArray(i)
                val name = tuple.getString(0)
                tags.add(name)
                val ms = tuple.optInt(1, -1)
                if (ms in 0..65535) times[name] = ms
            }
            return DelayGroup(row.getString(0), row.getString(1), tags, times, row.getInt(3), row.getString(4))
        }
    }
}

// Provider usage projection: [tag, upload, download, total, expire,
// updated_at, nodeCount]. Only bounded numbers cross Binder — never the
// provider URL or its node names. Absent subscription is -1 in all four
// usage slots so the UI can tell "no data" from a real zero.
internal fun providerRows(input: JSONArray): String {
    val rows = JSONArray()
    for (item in input.objects().take(100)) {
        val tag = (item.opt("tag") as? String)?.takeIf {
            it.length in 1..96 && it == it.trim() && it.none { c -> c.isISOControl() || c.category == CharCategory.FORMAT }
        } ?: continue
        val sub = item.optJSONObject("subscription")
        fun bytes(key: String) = if (sub == null) -1L else sub.optLong(key).coerceAtLeast(0)
        rows.put(JSONArray().put(tag)
            .put(bytes("upload")).put(bytes("download")).put(bytes("total"))
            .put(if (sub == null) -1L else sub.optLong("expire"))
            .put(item.optLong("updated_at").coerceAtLeast(0))
            .put(item.optJSONArray("nodes")?.length() ?: 0))
    }
    return rows.toString()
}

// Wire format is positional to keep even large provider lists below Binder's
// transaction limit. Skip invalid tags instead of issuing commands on prefixes.
internal fun groupRows(input: JSONArray, states: Map<String, String>): String {
    val rows = JSONArray()
    var remaining = 100_000
    fun tag(value: JSONObject, key: String) = (value.opt(key) as? String)?.takeIf {
        it.length in 1..96 && it == it.trim() && it.none { c -> c.isISOControl() || c.category == CharCategory.FORMAT }
    }
    for (item in input.objects().take(100)) {
        val name = tag(item, "tag") ?: continue
        val members = item.optJSONArray("members") ?: JSONArray()
        val tuples = JSONArray()
        for (i in 0 until minOf(members.length(), 2000)) {
            val entry = members.optJSONObject(i) ?: continue
            val member = tag(entry, "tag") ?: continue
            val tuple = JSONArray().put(member)
            if (!entry.isNull("delay_ms")) tuple.put(entry.optInt("delay_ms", -1))
            val cost = tuple.toString().length + 1
            if (cost > remaining) break
            remaining -= cost
            tuples.put(tuple)
        }
        rows.put(JSONArray().put(name).put(tag(item, "selected").orEmpty()).put(tuples)
            .put(members.length()).put(states[name].orEmpty()))
    }
    return rows.toString()
}
