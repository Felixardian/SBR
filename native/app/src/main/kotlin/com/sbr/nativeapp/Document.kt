package com.sbr.nativeapp

import org.json.JSONArray
import org.json.JSONObject

/** Indices refer to the original array, never the filtered search results. */
internal data class EntryRef(val section: Page, val index: Int = -1, val endpoint: Boolean = false)
internal data class EntryLabel(val ref: EntryRef, val title: String, val subtitle: String, val detail: String)

internal data class Membership(val index: Int, val tag: String, val type: String, val checked: Boolean)

internal object Document {
    private val groups = setOf("selector", "urltest", "loadbalance")
    private fun keys(ref: EntryRef): Pair<String?, String> = when (ref.section) {
        Page.NODES -> null to if (ref.endpoint) "endpoints" else "outbounds"
        Page.ENDPOINTS -> null to "endpoints"
        Page.SERVICES -> null to "services"
        Page.GROUPS -> null to "outbounds"
        Page.PROVIDERS -> null to "providers"
        Page.ROUTES -> "route" to "rules"
        Page.SETS -> "route" to "rule_set"
        Page.INBOUNDS -> null to "inbounds"
        Page.SERVERS -> "dns" to "servers"
        Page.DNS_RULES -> "dns" to "rules"
        else -> error("Unsupported section")
    }

    private fun array(root: JSONObject, ref: EntryRef, create: Boolean = false): JSONArray {
        val (parent, key) = keys(ref)
        val owner = if (parent == null) root else root.optJSONObject(parent) ?: JSONObject().also {
            require(!root.has(parent))
            if (create) root.put(parent, it)
        }
        return owner.optJSONArray(key) ?: JSONArray().also {
            require(!owner.has(key))
            if (create) owner.put(key, it)
        }
    }

    private fun JSONObject.display(key: String) = (opt(key) as? String).orEmpty().take(96)
        .filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.trim()

    fun entries(root: JSONObject, section: Page): List<EntryLabel> = buildList {
        fun appendEntries(ref: EntryRef) {
            val list = array(root, ref)
            for (index in 0 until list.length()) {
                val obj = list.optJSONObject(index) ?: continue
                val type = obj.display("type")
                if (section == Page.GROUPS && type !in groups) continue
                if (section == Page.NODES && !ref.endpoint && type in groups) continue
                val tag = obj.display("tag")
                val rule = section == Page.ROUTES || section == Page.DNS_RULES
                val title = if (rule) obj.display("action").ifEmpty { "route" } else tag.ifEmpty { type.ifEmpty { "条目 ${index + 1}" } }
                val subtitle = when {
                    rule -> listOf("domain", "domain_suffix", "ip_cidr", "rule_set", "clash_mode", "protocol")
                        .firstOrNull { obj.has(it) } ?: type
                    ref.endpoint -> "端点 · $type"
                    else -> type
                }
                add(EntryLabel(ref.copy(index = index), title, subtitle,
                    if (section == Page.ROUTES) obj.display("outbound") else ""))
            }
        }
        appendEntries(EntryRef(section))
        if (section == Page.NODES) appendEntries(EntryRef(section, endpoint = true))
    }

    fun entry(root: JSONObject, ref: EntryRef): JSONObject {
        if (ref.index >= 0) return array(root, ref).getJSONObject(ref.index)
        return when (ref.section) {
            Page.GROUPS -> JSONObject().put("type", "selector").put("tag", "").put("outbounds", JSONArray())
            Page.NODES -> JSONObject().put("type", "direct").put("tag", "")
            Page.SERVERS -> JSONObject().put("type", "local").put("tag", "")
            Page.ROUTES -> JSONObject().put("action", "route").put("outbound", "")
            Page.DNS_RULES -> JSONObject().put("action", "route").put("server", "")
            Page.INBOUNDS -> JSONObject().put("type", "mixed").put("listen", "127.0.0.1").put("listen_port", 2080)
            else -> JSONObject().put("type", "").put("tag", "")
        }
    }

    fun replace(root: JSONObject, ref: EntryRef, value: JSONObject?) {
        require(ref.index >= -1)
        val list = array(root, ref, create = value != null)
        if (value == null) {
            require(ref.index in 0 until list.length())
            list.remove(ref.index)
        } else {
            val type = value.display("type")
            if (ref.section == Page.GROUPS) require(type in groups)
            if (ref.section == Page.NODES && !ref.endpoint) require(type !in groups)
            if (ref.index == -1) list.put(value)
            else {
                require(ref.index < list.length())
                list.put(ref.index, value)
            }
        }
    }

    // Embedded definitions are separate nodes, not references to the edited tag.
    private fun references(value: Any?, tag: String): Boolean = tag.isNotBlank() &&
        (value == tag || value is JSONObject && !value.has("type") && value.opt("tag") == tag)

    fun memberships(root: JSONObject, ref: EntryRef): List<Membership> {
        val old = if (ref.index < 0) "" else entry(root, ref).optString("tag")
        val out = root.optJSONArray("outbounds") ?: return emptyList()
        return buildList {
            for (index in 0 until out.length()) {
                val group = out.optJSONObject(index) ?: continue
                val type = group.optString("type")
                if (type !in groups) continue
                val members = group.optJSONArray("outbounds")
                val selected = (0 until (members?.length() ?: 0)).any { references(members?.opt(it), old) }
                add(Membership(index, group.display("tag").ifEmpty { "策略组 ${index + 1}" }, type, selected))
            }
        }
    }

    fun saveNode(root: JSONObject, ref: EntryRef, value: JSONObject?, selected: Set<Int>) {
        require(ref.section == Page.NODES || ref.section == Page.ENDPOINTS)
        val old = if (ref.index < 0) "" else entry(root, ref).optString("tag")
        val tag = value?.optString("tag").orEmpty()
        if (value != null) {
            require(tag.isNotBlank())
            if (tag != old) for (key in listOf("outbounds", "endpoints")) {
                require(root.optJSONArray(key).objects().none { it.opt("tag") == tag })
            }
        }
        val options = memberships(root, ref)
        require(selected.all { id -> options.any { it.index == id } })
        fun rename(owner: JSONObject, key: String) {
            val source = owner.opt(key)
            if (!references(source, old)) return
            if (source is JSONObject) source.put("tag", tag) else owner.put(key, tag)
        }
        for (option in options) {
            val group = root.getJSONArray("outbounds").getJSONObject(option.index)
            val keep = value != null && option.index in selected
            if (!keep && !option.checked) continue
            if (keep && option.checked && tag == old) continue
            val members = group.optJSONArray("outbounds") ?: JSONArray().also {
                require(!group.has("outbounds"))
                group.put("outbounds", it)
            }
            for (i in members.length() - 1 downTo 0) {
                val member = members.opt(i)
                if (!references(member, old)) continue
                if (!keep) members.remove(i)
                else if (member is JSONObject) member.put("tag", tag)
                else members.put(i, tag)
            }
            if (keep && !option.checked) members.put(tag)
            if (keep) rename(group, "default")
            else if (references(group.opt("default"), old)) group.remove("default")
        }
        if (value != null && old.isNotBlank() && old != tag) {
            // Follow only declared outbound references, never arbitrary strings.
            val route = root.optJSONObject("route")
            fun updateRules(rules: JSONArray?) {
                for (rule in rules.objects()) {
                    rename(rule, "outbound")
                    updateRules(rule.optJSONArray("rules"))
                }
            }
            route?.let { rename(it, "final"); updateRules(it.optJSONArray("rules")) }
            for (key in listOf("outbounds", "endpoints")) {
                for (node in root.optJSONArray(key).objects()) rename(node, "detour")
            }
            for (dns in root.optJSONObject("dns")?.optJSONArray("servers").objects()) rename(dns, "detour")
        }
        replace(root, ref, value)
    }

    fun move(root: JSONObject, from: EntryRef, to: EntryRef) {
        require(from.section == to.section && from.endpoint == to.endpoint)
        val list = array(root, from)
        val original = list.getJSONObject(from.index)
        val other = list.getJSONObject(to.index)
        list.put(to.index, original)
        list.put(from.index, other)
    }

    fun general(root: JSONObject, level: String, mode: String) {
        fun child(parent: JSONObject, name: String): JSONObject = parent.optJSONObject(name) ?: JSONObject().also {
            require(!parent.has(name))
            parent.put(name, it)
        }
        require(level in levels)
        val modes = Config.summarize(root).modes
        require(mode in modes || (modes.isEmpty() && mode.isEmpty()))
        child(root, "log").put("level", level)
        if (mode.isNotEmpty()) child(child(root, "experimental"), "clash_api").put("default_mode", mode)
    }
    val levels = listOf("trace", "debug", "info", "warn", "error", "fatal", "panic")
}
