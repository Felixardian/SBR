package com.sbr.nativeapp

import org.json.JSONArray
import org.json.JSONObject

/** Indices refer to the original array, never the filtered search results. */
internal data class EntryRef(val section: Page, val index: Int = -1, val endpoint: Boolean = false)
internal data class EntryLabel(val ref: EntryRef, val title: String, val subtitle: String, val detail: String)

internal data class Membership(val index: Int, val tag: String, val type: String, val checked: Boolean)

/** A selectable reference target: an outbound or endpoint tag. */
internal data class RefOption(val tag: String, val type: String)

/** One strategy group as seen from a provider's join selector. */
internal data class ProviderGroup(val index: Int, val tag: String, val type: String,
    val checked: Boolean, val all: Boolean)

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
                    section == Page.GROUPS -> listOf(type,
                        "成员 ${(obj.optJSONArray("outbounds")?.length() ?: 0) +
                            (obj.optJSONArray("providers")?.length() ?: 0)}",
                        obj.display("default").takeIf(String::isNotEmpty)?.let { "默认 $it" })
                        .filterNotNull().joinToString(" · ")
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
            Page.PROVIDERS -> JSONObject().put("type", "remote").put("tag", "")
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

    val groupTypes = listOf("selector", "urltest", "loadbalance")
    val providerTypes = listOf("remote", "local")

    /** Selectable outbound/endpoint tags, config order, first tag wins. */
    fun refOptions(root: JSONObject, excludeTag: String = ""): List<RefOption> {
        val seen = hashSetOf<String>()
        return buildList {
            for (key in listOf("outbounds", "endpoints")) {
                for (item in root.optJSONArray(key).objects()) {
                    val tag = (item.opt("tag") as? String)?.trim().orEmpty()
                    if (tag.isEmpty() || tag == excludeTag || !seen.add(tag)) continue
                    add(RefOption(tag, item.display("type")))
                }
            }
        }
    }

    fun providerTags(root: JSONObject): List<String> =
        root.optJSONArray("providers").objects()
            .mapNotNull { (it.opt("tag") as? String)?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()

    /** Groups a provider can join; use_all_providers groups already include it. */
    fun providerGroups(root: JSONObject, ref: EntryRef): List<ProviderGroup> {
        val tag = if (ref.index < 0) "" else entry(root, ref).optString("tag")
        val out = root.optJSONArray("outbounds") ?: return emptyList()
        return buildList {
            for (index in 0 until out.length()) {
                val group = out.optJSONObject(index) ?: continue
                val type = group.optString("type")
                if (type !in groups) continue
                val all = group.opt("use_all_providers") == true
                val checked = all || (tag.isNotEmpty() &&
                    group.optJSONArray("providers").let { refs ->
                        (0 until (refs?.length() ?: 0)).any { refs?.opt(it) == tag }
                    })
                add(ProviderGroup(index, group.display("tag").ifEmpty { "策略组 ${index + 1}" },
                    type, checked, all))
            }
        }
    }

    private fun renameRef(owner: JSONObject, key: String, old: String, tag: String?) {
        val source = owner.opt(key)
        if (!references(source, old)) return
        if (tag == null) owner.remove(key)
        else if (source is JSONObject) source.put("tag", tag) else owner.put(key, tag)
    }

    /**
     * Save or delete a strategy group. A rename follows declared references
     * (other groups' members/default, route final and rule outbounds,
     * detours); a delete strips member/default/final/detour references so
     * no dangling group reference survives. Route rules are left alone:
     * kernel validation then refuses the save until they are fixed, the
     * same contract as the Flutter group page.
     */
    fun saveGroup(root: JSONObject, ref: EntryRef, value: JSONObject?) {
        require(ref.section == Page.GROUPS)
        val old = if (ref.index < 0) "" else entry(root, ref).optString("tag")
        val tag = value?.optString("tag")?.trim().orEmpty()
        if (value != null) {
            require(tag.isNotBlank() && value.optString("type") in groups)
            value.put("tag", tag)
            if (tag != old) for (key in listOf("outbounds", "endpoints")) {
                val list = root.optJSONArray(key) ?: continue
                for (i in 0 until list.length()) {
                    if (key == "outbounds" && i == ref.index) continue
                    require(list.optJSONObject(i)?.opt("tag") != tag)
                }
            }
        }
        if (old.isNotBlank() && old != tag) {
            val next = tag.takeIf { value != null }
            for (item in root.optJSONArray("outbounds").objects()) {
                if (item.optString("type") in groups && item.optString("tag") != old) {
                    val members = item.optJSONArray("outbounds")
                    if (members != null) for (i in members.length() - 1 downTo 0) {
                        if (!references(members.opt(i), old)) continue
                        if (next == null) members.remove(i)
                        else if (members.opt(i) is JSONObject)
                            (members.opt(i) as JSONObject).put("tag", next)
                        else members.put(i, next)
                    }
                    renameRef(item, "default", old, next)
                }
                renameRef(item, "detour", old, next)
            }
            for (item in root.optJSONArray("endpoints").objects()) renameRef(item, "detour", old, next)
            root.optJSONObject("route")?.let { route ->
                renameRef(route, "final", old, next)
                if (next != null) {
                    fun updateRules(rules: JSONArray?) {
                        for (rule in rules.objects()) {
                            renameRef(rule, "outbound", old, next)
                            updateRules(rule.optJSONArray("rules"))
                        }
                    }
                    updateRules(route.optJSONArray("rules"))
                }
            }
        }
        replace(root, ref, value)
    }

    /**
     * Save or delete a provider and sync group membership: exactly the
     * checked groups (by outbound index) reference the provider tag.
     * use_all_providers groups are never given a redundant explicit ref.
     * A rename rewrites existing refs before syncing.
     */
    fun saveProvider(root: JSONObject, ref: EntryRef, value: JSONObject?, joined: Set<Int>) {
        require(ref.section == Page.PROVIDERS)
        val old = if (ref.index < 0) "" else entry(root, ref).optString("tag")
        val tag = value?.optString("tag")?.trim().orEmpty()
        if (value != null) {
            require(tag.isNotBlank())
            value.put("tag", tag)
            if (tag != old) {
                val list = root.optJSONArray("providers")
                for (i in 0 until (list?.length() ?: 0)) {
                    if (i == ref.index) continue
                    require(list?.optJSONObject(i)?.opt("tag") != tag)
                }
            }
        }
        val options = providerGroups(root, ref)
        require(joined.all { id -> options.any { it.index == id } })
        val out = root.optJSONArray("outbounds")
        for (option in options) {
            val group = out?.optJSONObject(option.index) ?: continue
            val keep = value != null && !option.all && option.index in joined
            val refs = group.optJSONArray("providers") ?: JSONArray().also {
                require(!group.has("providers"))
                if (keep) group.put("providers", it)
            }
            for (i in refs.length() - 1 downTo 0) {
                val item = refs.opt(i)
                if (item != old && item != tag) continue
                if (!keep) refs.remove(i)
                else if (item == old && old != tag) refs.put(i, tag)
            }
            if (keep && (0 until refs.length()).none { refs.opt(it) == tag }) refs.put(tag)
            if (!keep && refs.length() == 0 && group.has("providers") &&
                group.optJSONArray("providers") === refs) group.remove("providers")
        }
        replace(root, ref, value)
    }

    private val durationPattern = Regex("""^(\d+(?:\.\d+)?)(ms|s|m|h|d)((\d+(?:\.\d+)?)(ms|s|m|h|d))*$""")

    /** Go-style duration to whole minutes; null when unparseable. */
    fun durationMinutes(text: String): Long? {
        val value = text.trim()
        if (!durationPattern.matches(value)) return null
        var seconds = 0.0
        for (match in Regex("""(\d+(?:\.\d+)?)(ms|s|m|h|d)""").findAll(value)) {
            val amount = match.groupValues[1].toDouble()
            seconds += amount * when (match.groupValues[2]) {
                "ms" -> 0.001; "s" -> 1.0; "m" -> 60.0; "h" -> 3600.0; else -> 86400.0
            }
        }
        return (seconds / 60).toLong()
    }

    fun validDuration(text: String): Boolean =
        text.isBlank() || (durationPattern.matches(text.trim()) && durationMinutes(text) != null)

    fun validHttpUrl(text: String): Boolean {
        val value = text.trim()
        val rest = when {
            value.startsWith("https://") -> value.removePrefix("https://")
            value.startsWith("http://") -> value.removePrefix("http://")
            else -> return false
        }
        val host = rest.substringBefore('/').substringBefore('?').substringAfter('@')
        return host.isNotBlank() && host.none { it.isWhitespace() }
    }

    /** First provider form problem, or null. Interval is minutes, blank = manual. */
    fun providerProblem(type: String, tag: String, url: String, path: String,
                        intervalMinutes: String): String? = when {
        tag.isBlank() -> "请填写 Tag"
        type == "remote" && !validHttpUrl(url) -> "请输入有效的 HTTP(S) URL"
        type == "local" && path.isBlank() -> "本地 Provider 必须填写文件路径"
        intervalMinutes.isNotBlank() &&
            (intervalMinutes.trim().toLongOrNull()?.let { it < 60 } ?: true) ->
            "更新间隔至少 60 分钟，留空表示手动更新"
        else -> null
    }

    /** First strategy-group form problem, or null. Blank optionals are fine. */
    fun groupProblem(type: String, tag: String, members: Int, providers: Int, all: Boolean,
                     url: String, interval: String, tolerance: String,
                     idleTimeout: String, ttl: String): String? = when {
        tag.isBlank() -> "请填写名称"
        type !in groups -> "请选择策略组类型"
        members == 0 && providers == 0 && !all -> "至少选择一个成员或 Provider"
        url.isNotBlank() && !validHttpUrl(url) -> "测试 URL 必须是有效的 HTTP(S) 地址"
        !validDuration(interval) -> "测试间隔格式不正确，例如 3m"
        tolerance.isNotBlank() &&
            (tolerance.trim().toLongOrNull()?.let { it < 0 } ?: true) -> "容差必须是非负整数（毫秒）"
        !validDuration(idleTimeout) -> "空闲超时格式不正确，例如 30m"
        !validDuration(ttl) -> "TTL 格式不正确，例如 10m"
        else -> null
    }

    /**
     * Apply general-settings field changes by dotted path. A null value
     * removes the field and prunes parents left empty; untouched paths and
     * unknown fields are preserved verbatim.
     */
    fun generalFields(root: JSONObject, changes: Map<String, Any?>) {
        for ((path, value) in changes) {
            val parts = path.split('.')
            require(parts.all(String::isNotBlank))
            if (value == null) {
                val parents = mutableListOf<Pair<JSONObject, String>>()
                var owner: JSONObject? = root
                for (part in parts.dropLast(1)) {
                    val next = owner?.optJSONObject(part) ?: break
                    parents.add(owner to part)
                    owner = next
                }
                if (owner != null && parents.size == parts.size - 1) {
                    owner.remove(parts.last())
                    for ((parent, key) in parents.asReversed()) {
                        val child = parent.optJSONObject(key)
                        if (child != null && child.length() == 0) parent.remove(key) else break
                    }
                }
            } else {
                var owner = root
                for (part in parts.dropLast(1)) {
                    owner = owner.optJSONObject(part) ?: JSONObject().also {
                        require(!owner.has(part))
                        owner.put(part, it)
                    }
                }
                owner.put(parts.last(), value)
            }
        }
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
