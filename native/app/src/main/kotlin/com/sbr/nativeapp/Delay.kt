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
