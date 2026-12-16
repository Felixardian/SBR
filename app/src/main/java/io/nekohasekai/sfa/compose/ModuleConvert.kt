package io.nekohasekai.sfa.compose

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * Converts Surge .sgmodule / Loon .plugin / Quantumult X rewrite text
 * (and native .sbrmd JSON; legacy .bbmd documents are accepted and
 * normalized) into the kernel's .sbrmd module document:
 * {format:"sbr-module", version:1, name, description,
 *  route:{rules}, mitm:{hosts}, http_rewrite:{...}, scripts:{...}, panels}.
 *
 * Conversion is best-effort per line: anything that cannot be mapped is
 * reported in [ModuleConversion.unsupported] instead of failing the whole
 * module. Only a module with nothing convertible at all throws.
 * Script bodies are never inlined; script-path references are kept as
 * URLs (relative paths resolved against [sourceUrl] when given).
 */
internal data class ModuleConversion(
    val sbrmd: JSONObject,
    val formatName: String,
    val counts: Map<String, Int>,
    val unsupported: List<String>,
    val warnings: List<String>,
    val unmappedPolicies: List<String>,
    val needsMitm: Boolean,
    val needsRewrite: Boolean,
    val needsScripts: Boolean,
    /** #!arguments keys to their defaults (null = no default). */
    val arguments: Map<String, String?> = emptyMap(),
)

/**
 * @param fallbackName module name when the text carries no #!name.
 * @param sourceUrl URL the text was fetched from, for resolving relative
 *   script-path references.
 * @param knownOutbounds outbound tags present in the current config.
 * @param policyMap rule policy replacements chosen by the user; values
 *   "REJECT" become action reject, "DIRECT"/"direct" become direct.
 */
internal fun convertModuleText(
    content: String,
    fallbackName: String,
    sourceUrl: String?,
    knownOutbounds: Set<String>,
    policyMap: Map<String, String> = emptyMap(),
    argumentOverrides: Map<String, String> = emptyMap(),
): ModuleConversion {
    val trimmed = content.trim()
    require(trimmed.isNotEmpty()) { "模块内容为空，请先粘贴内容或从 URL 拉取" }
    if (trimmed.startsWith("{")) {
        return convertSbrmd(trimmed, fallbackName, knownOutbounds, policyMap)
    }
    return ModuleTextConverter(fallbackName, sourceUrl, knownOutbounds, policyMap, argumentOverrides)
        .convert(trimmed)
}

// ---------------------------------------------------------------------------
// .sbrmd passthrough
// ---------------------------------------------------------------------------

private fun convertSbrmd(
    text: String,
    fallbackName: String,
    knownOutbounds: Set<String>,
    policyMap: Map<String, String>,
): ModuleConversion {
    val json = runCatching { JSONObject(text) }
        .getOrElse { throw IllegalArgumentException("模块 JSON 解析失败：${it.message}") }
    val legacy = json.optString("format") == "b-box-module"
    require(legacy || json.optString("format") == "sbr-module") {
        "JSON 模块缺少 format: sbr-module（内核只认 .sbrmd 格式，旧 .bbmd 可兼容导入；或粘贴 Surge/Loon/QX 模块文本自动转换）"
    }
    // Normalize legacy documents so saved modules carry the SBR format.
    json.put("format", "sbr-module")
    require(json.optInt("version") == 1) { "模块 version 必须是 1" }
    if (json.optString("name").isBlank()) {
        json.put("name", fallbackName.ifBlank { "模块" })
    }
    val rules = json.optJSONObject("route")?.optJSONArray("rules").objects()
    rules.forEach { applyPolicyMap(it, policyMap) }
    val rewrite = json.optJSONObject("http_rewrite")
    val scripts = json.optJSONObject("scripts")
    val counts = linkedMapOf(
        "rules" to rules.size,
        "url_rewrite" to rewrite?.optJSONArray("url_rewrite").size(),
        "header_rewrite" to rewrite?.optJSONArray("header_rewrite").size(),
        "body_rewrite" to rewrite?.optJSONArray("body_rewrite").size(),
        "map_local" to rewrite?.optJSONArray("map_local").size(),
        "map_remote" to rewrite?.optJSONArray("map_remote").size(),
        "scripts" to listOf("http", "stream", "cron", "event", "generic")
            .sumOf { scripts?.optJSONArray(it).size() },
        "panels" to json.optJSONArray("panels").size(),
        "mitm_hosts" to json.optJSONObject("mitm")?.optJSONArray("hosts").size(),
    )
    // An empty but well-formed module passes through (kernel accepts it).
    val patterns = mutableListOf<String>()
    listOf("url_rewrite", "header_rewrite", "body_rewrite", "map_local", "map_remote")
        .forEach { key -> rewrite?.optJSONArray(key).objects().forEach { patterns.add(it.optString("pattern")) } }
    scripts?.optJSONArray("http").objects().forEach { patterns.add(it.optString("pattern")) }
    val warnings = mutableListOf<String>()
    if ((counts["scripts"] ?: 0) > 0) warnings.add(SCRIPT_API_WARNING)
    return ModuleConversion(
        sbrmd = json,
        formatName = if (legacy) ".bbmd" else ".sbrmd",
        counts = counts,
        unsupported = emptyList(),
        warnings = warnings,
        unmappedPolicies = unmappedPolicies(rules, knownOutbounds),
        needsMitm = (counts["mitm_hosts"] ?: 0) > 0 || patterns.any { it.contains("https") },
        needsRewrite = listOf("url_rewrite", "header_rewrite", "body_rewrite", "map_local", "map_remote")
            .any { (counts[it] ?: 0) > 0 },
        needsScripts = (counts["scripts"] ?: 0) > 0,
    )
}

private const val SCRIPT_API_WARNING =
    "脚本按 URL 引用保留、不内嵌；\$notification、WebView 等 Surge/Loon/QX 专有 API 内核不支持，相关脚本可能无法完整运行"

private fun JSONArray?.size(): Int = this?.length() ?: 0

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList()
    else (0 until length()).mapNotNull { optJSONObject(it) }

/** Applies the user's policy mapping to one converted route rule. */
private fun applyPolicyMap(rule: JSONObject, policyMap: Map<String, String>) {
    val outbound = rule.optString("outbound")
    if (outbound.isEmpty()) return
    val mapped = policyMap[outbound] ?: return
    when {
        mapped.equals("REJECT", true) || mapped.equals("BLOCK", true) ->
            rule.put("action", "reject").remove("outbound")
        mapped.equals("DIRECT", true) ->
            rule.put("action", "route").put("outbound", "direct")
        else -> rule.put("action", "route").put("outbound", mapped)
    }
}

private fun unmappedPolicies(rules: List<JSONObject>, knownOutbounds: Set<String>): List<String> =
    rules.map { it.optString("outbound") }
        .filter { it.isNotEmpty() && it != "direct" && it != "block" && it !in knownOutbounds }
        .distinct()

// ---------------------------------------------------------------------------
// Text formats (Surge / Loon / Quantumult X), dispatched by section name
// ---------------------------------------------------------------------------

private class ModuleTextConverter(
    private val fallbackName: String,
    private val sourceUrl: String?,
    private val knownOutbounds: Set<String>,
    private val policyMap: Map<String, String>,
    private val argumentOverrides: Map<String, String> = emptyMap(),
) {
    private var name = ""
    private var description = ""
    private val preservedMeta = mutableListOf<String>()
    private val argumentDefaults = linkedMapOf<String, String?>()
    private val filledArguments = linkedSetOf<String>()
    private val missingArguments = linkedSetOf<String>()

    private val rules = mutableListOf<JSONObject>()
    private val urlRewrite = mutableListOf<JSONObject>()
    private val headerRewrite = mutableListOf<JSONObject>()
    private val bodyRewrite = mutableListOf<JSONObject>()
    private val mapLocal = mutableListOf<JSONObject>()
    private val mapRemote = mutableListOf<JSONObject>()
    private val scripts = linkedMapOf<String, MutableList<JSONObject>>()
    private val panels = mutableListOf<JSONObject>()
    private val hosts = mutableListOf<String>()

    private val unsupported = linkedSetOf<String>()
    private val warnings = linkedSetOf<String>()
    private val unknownSections = linkedMapOf<String, Int>()
    private val ignoredScriptKeys = linkedSetOf<String>()
    private val nameCounters = mutableMapOf<String, Int>()
    private var headerPhaseAssumed = false
    private var mitmAppend = false

    fun convert(text: String): ModuleConversion {
        val formatName = detectFormat(text)
        // First pass: #! metadata (arguments must be known before the body
        // lines that reference {{{key}}} are parsed).
        val bodyLines = mutableListOf<String>()
        text.lines().forEach { raw ->
            val line = raw.trim()
            if (line.startsWith("#!")) parseMeta(line) else bodyLines.add(raw)
        }
        var section = ""
        var sectionLabel = ""
        bodyLines.forEach { raw ->
            val line = substituteArguments(raw.trim())
            when {
                line.isEmpty() -> Unit
                line.startsWith("#") || line.startsWith("//") || line.startsWith(";") -> Unit
                line.startsWith("[") && line.endsWith("]") -> {
                    sectionLabel = line.trim('[', ']').trim()
                    section = sectionLabel.lowercase()
                }
                section.isEmpty() -> unsupported.add("（无段落）${line.truncate()}")
                else -> dispatch(section, sectionLabel, line)
            }
        }
        unknownSections.forEach { (label, count) ->
            unsupported.add("[$label] 段落暂不支持转换（共 $count 行）")
        }
        if (filledArguments.isNotEmpty()) {
            warnings.add("已用 #!arguments 默认值填充参数：${filledArguments.joinToString("、")}")
        }
        missingArguments.forEach { key ->
            unsupported.add("参数 {{{$key}}} 没有默认值，已保留原文，请手动替换")
        }
        if (headerPhaseAssumed) {
            warnings.add("[Header Rewrite] 未注明 request-/response- 前缀的行按响应头（response）转换，请确认")
        }
        if (mitmAppend) {
            warnings.add("MITM hostname 原为 %APPEND% 追加模式，已按普通域名列表转换")
        }
        if (ignoredScriptKeys.isNotEmpty()) {
            warnings.add("脚本参数 ${ignoredScriptKeys.joinToString("、")} 内核无对应字段，已忽略")
        }
        val scriptCount = scripts.values.sumOf { it.size }
        if (scriptCount > 0) warnings.add(SCRIPT_API_WARNING)

        val counts = linkedMapOf(
            "rules" to rules.size,
            "url_rewrite" to urlRewrite.size,
            "header_rewrite" to headerRewrite.size,
            "body_rewrite" to bodyRewrite.size,
            "map_local" to mapLocal.size,
            "map_remote" to mapRemote.size,
            "scripts" to scriptCount,
            "panels" to panels.size,
            "mitm_hosts" to hosts.size,
        )
        require(counts.values.sum() > 0) {
            "没有可转换的内容" + if (unsupported.isEmpty()) "（未识别到 Surge/Loon/QX 模块段落）"
            else "：${unsupported.take(3).joinToString("；")}"
        }
        val patterns = (urlRewrite + headerRewrite + bodyRewrite + mapLocal + mapRemote)
            .map { it.optString("pattern") } +
            scripts["http"].orEmpty().map { it.optString("pattern") }
        val needsMitm = hosts.isNotEmpty() || patterns.any { it.contains("https") }
        if (needsMitm && hosts.isEmpty()) {
            warnings.add("改写/脚本匹配 HTTPS，但模块未声明 MITM hostname，需另行在 MitM 中添加对应域名")
        }
        return ModuleConversion(
            sbrmd = buildSbrmd(),
            formatName = formatName,
            counts = counts,
            unsupported = unsupported.toList(),
            warnings = warnings.toList(),
            unmappedPolicies = unmappedPolicies(rules, knownOutbounds),
            needsMitm = needsMitm,
            needsRewrite = urlRewrite.isNotEmpty() || headerRewrite.isNotEmpty() ||
                bodyRewrite.isNotEmpty() || mapLocal.isNotEmpty() || mapRemote.isNotEmpty(),
            needsScripts = scriptCount > 0,
            arguments = argumentDefaults.toMap(),
        )
    }

    private fun buildSbrmd(): JSONObject {
        val module = JSONObject()
            .put("format", "sbr-module").put("version", 1)
            .put("name", name.ifBlank { fallbackName }.ifBlank { "模块" })
        (listOf(description) + preservedMeta).filter { it.isNotBlank() }
            .joinToString("\n").takeIf { it.isNotEmpty() }
            ?.let { module.put("description", it) }
        if (rules.isNotEmpty()) {
            module.put("route", JSONObject().put("rules", rules.toJsonArray()))
        }
        if (hosts.isNotEmpty()) {
            module.put("mitm", JSONObject().put("hosts", JSONArray().also { arr ->
                hosts.distinct().forEach { arr.put(it) }
            }))
        }
        val rewrite = JSONObject()
        if (urlRewrite.isNotEmpty()) rewrite.put("url_rewrite", urlRewrite.toJsonArray())
        if (headerRewrite.isNotEmpty()) rewrite.put("header_rewrite", headerRewrite.toJsonArray())
        if (bodyRewrite.isNotEmpty()) rewrite.put("body_rewrite", bodyRewrite.toJsonArray())
        if (mapLocal.isNotEmpty()) rewrite.put("map_local", mapLocal.toJsonArray())
        if (mapRemote.isNotEmpty()) rewrite.put("map_remote", mapRemote.toJsonArray())
        if (rewrite.length() > 0) module.put("http_rewrite", rewrite)
        val scriptObject = JSONObject()
        scripts.forEach { (category, entries) ->
            if (entries.isNotEmpty()) scriptObject.put(category, entries.toJsonArray())
        }
        if (scriptObject.length() > 0) module.put("scripts", scriptObject)
        if (panels.isNotEmpty()) module.put("panels", panels.toJsonArray())
        return module
    }

    private fun List<JSONObject>.toJsonArray(): JSONArray =
        JSONArray().also { arr -> forEach { arr.put(it) } }

    // -- format detection ---------------------------------------------------

    private fun detectFormat(text: String): String {
        val hint = (sourceUrl ?: fallbackName).lowercase().substringBefore('?')
        when {
            hint.endsWith(".sgmodule") -> return "Surge"
            hint.endsWith(".plugin") -> return "Loon"
            hint.endsWith(".snippet") || hint.endsWith(".conf") -> return "Quantumult X"
        }
        val sections = text.lines().map { it.trim() }
            .filter { it.startsWith("[") && it.endsWith("]") }
            .map { it.trim('[', ']').trim().lowercase() }.toSet()
        return when {
            sections.any { it in setOf("rewrite_local", "filter_local", "task_local") } ->
                "Quantumult X"
            "rewrite" in sections -> "Loon"
            sections.any {
                it in setOf("url rewrite", "header rewrite", "body rewrite", "map local", "panel")
            } -> "Surge"
            text.contains("type=http-") || text.contains("type=cron") ||
                text.contains("type=generic") || text.contains("type=event") ||
                text.contains("type=dns") -> "Surge"
            Regex("""(?m)^\s*(http-request|http-response|cron|generic)\s+\S+.*script-path=""")
                .containsMatchIn(text) -> "Loon"
            else -> "Surge"
        }
    }

    // -- metadata & arguments ------------------------------------------------

    private fun parseMeta(line: String) {
        val body = line.removePrefix("#!").trim()
        val key = body.substringBefore("=").trim().lowercase()
        val value = body.substringAfter("=", "").trim()
        when (key) {
            "name" -> if (value.isNotEmpty()) name = value
            "desc", "description" -> description = value
            "arguments" -> value.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                .forEach { item ->
                    val argKey = item.substringBefore(":").trim()
                    val default = if (item.contains(":")) item.substringAfter(":").trim() else null
                    if (argKey.isNotEmpty()) argumentDefaults[argKey] = default
                }
            else -> if (body.isNotEmpty()) preservedMeta.add(
                if (value.isEmpty()) body else "$key: $value"
            )
        }
    }

    private fun substituteArguments(line: String): String =
        Regex("""\{\{\{([^{}]+)\}\}\}""").replace(line) { match ->
            val key = match.groupValues[1].trim()
            val default = argumentOverrides[key] ?: argumentDefaults[key]
            if (default != null) {
                filledArguments.add(key)
                default
            } else {
                missingArguments.add(key)
                match.value
            }
        }

    // -- section dispatch -----------------------------------------------------

    private fun dispatch(section: String, label: String, line: String) {
        when (section) {
            "rule" -> parseRule(line)
            "url rewrite" -> parseUrlRewrite(line, label)
            "header rewrite" -> parseHeaderRewriteLine(line, label)
            "body rewrite" -> parseBodyRewriteLine(line, label)
            "map local" -> parseMapLocal(line, label)
            "map remote" -> parseMapRemote(line, label)
            "script" -> parseScriptLine(line, label)
            "panel" -> parsePanel(line, label)
            "rewrite" -> parseLoonRewrite(line, label)
            "rewrite_local" -> parseQxRewrite(line, label)
            "filter_local" -> parseQxFilter(line, label)
            "task_local" -> parseQxTask(line, label)
            "mitm" -> parseMitm(line, label)
            else -> unknownSections[label] = (unknownSections[label] ?: 0) + 1
        }
    }

    // -- rules ----------------------------------------------------------------

    /** Trailing Surge/Loon rule options have no sing-box equivalent here. */
    private val ruleOptions = listOf(
        "no-resolve", "extended-matching", "dns-failed", "force-remote-dns",
        "pre-matching", "enhanced-mode",
    )

    /** Removes trailing `,no-resolve`-style options (spaces tolerated). */
    private fun stripTrailingRuleOptions(text: String): String {
        var result = text.trim()
        val pattern = Regex(
            """\s*,\s*(?:${ruleOptions.joinToString("|") { Regex.escape(it) }})\s*$""",
            RegexOption.IGNORE_CASE,
        )
        while (true) {
            val match = pattern.find(result) ?: return result
            result = result.substring(0, match.range.first).trim()
        }
    }

    private fun parseRule(rawLine: String) {
        var line = stripTrailingRuleOptions(rawLine)
        val type = line.substringBefore(",").trim().uppercase()
        when {
            type == "FINAL" -> line = "MATCH" + line.substringAfter(",", "").let {
                if (it.isEmpty()) "" else ",$it"
            }
            type in setOf("AND", "OR", "NOT") -> {
                parseLogicalRule(line, rawLine)
                return
            }
            type in setOf("RULE-SET", "DOMAIN-SET") &&
                line.substringAfter(",").trim().startsWith("http", ignoreCase = true) -> {
                unsupported.add("[Rule] $type 远程规则集暂不支持转换：${rawLine.truncate()}")
                return
            }
            type == "DEST-PORT" -> line = "DST-PORT," + line.substringAfter(",")
            type == "SRC-IP" -> line = "SRC-IP-CIDR," + line.substringAfter(",")
        }
        // Bare IPs need a prefix length for ip_cidr / source_ip_cidr.
        val normalizedType = line.substringBefore(",").trim().uppercase()
        if (normalizedType in setOf("IP-CIDR", "IP-CIDR6", "SRC-IP-CIDR")) {
            val parts = line.split(",").map { it.trim() }
            if (parts.size >= 3 && !parts[1].contains("/")) {
                val suffix = if (normalizedType == "IP-CIDR6" || parts[1].contains(":")) "/128" else "/32"
                line = (listOf(parts[0], parts[1] + suffix) + parts.drop(2)).joinToString(",")
            }
        }
        val (parsed, errors) = parseRuleLines(line)
        if (parsed.isEmpty()) {
            val reason = errors.firstOrNull()
                ?.replace(Regex("""^第 \d+ 行："""), "") ?: "解析失败"
            unsupported.add("[Rule] ${rawLine.truncate()}（$reason）")
            return
        }
        parsed.forEach { rule ->
            applyPolicyMap(rule, policyMap)
            rules.add(rule)
        }
    }

    // -- logical rules (AND / OR / NOT) ---------------------------------------
    //
    // Surge/Loon spelling:
    //   AND,((DOMAIN-SUFFIX,example.com),(NETWORK,UDP)),DIRECT
    //   OR,((DOMAIN,a.example.com),(DOMAIN-KEYWORD,b)),Proxy
    //   NOT,((DOMAIN-SUFFIX,ads.com)),REJECT
    // Sub-conditions are parenthesised, may nest AND/OR/NOT, and carry no
    // policy of their own; the policy (spaces / Chinese allowed) follows
    // the closing parenthesis. Output is the sing-box logical rule
    // {type:"logical", mode:"and"/"or", rules:[...], action/outbound};
    // NOT becomes a logical-and wrapper with invert:true around its single
    // sub-condition (the rule model already round-trips invert on logical
    // nodes, see parseRuleCond/buildRuleCond). A malformed line lands in
    // unsupported with a Chinese reason; the rest of the module converts.

    private fun parseLogicalRule(line: String, rawLine: String) {
        try {
            val (rule, end) = parseLogicalAt(line, 0, depth = 0)
            val rest = line.substring(end).trim()
            if (rest.isEmpty()) {
                throw IllegalArgumentException("逻辑规则缺少策略，格式应为 AND,((子条件),(子条件)),策略")
            }
            if (!rest.startsWith(",")) {
                throw IllegalArgumentException("逻辑规则括号后应为 ,策略，实际为「${rest.truncate()}」")
            }
            // Everything after the closing parenthesis is the policy, so
            // spaces and Chinese in policy names survive intact.
            val policy = unquote(rest.substring(1).trim())
            if (policy.isEmpty()) {
                throw IllegalArgumentException("逻辑规则缺少策略，格式应为 AND,((子条件),(子条件)),策略")
            }
            rules.add(ruleForPolicy(rule, policy))
        } catch (error: IllegalArgumentException) {
            unsupported.add("[Rule] ${rawLine.trim().truncate()}（${error.message ?: "逻辑规则解析失败"}）")
        }
    }

    /** AND/OR/NOT keyword at [start], or null. Word-boundary checked so a
     *  leaf type like NOTIFY is not mistaken for NOT. */
    private fun logicalKeywordAt(text: String, start: Int): String? {
        val match = Regex("""(AND|OR|NOT)(?=[\s,(])""", RegexOption.IGNORE_CASE)
            .matchAt(text, start) ?: return null
        return match.groupValues[1].uppercase()
    }

    /** Index of the ')' matching the '(' at [open], or -1. Escaped
     *  parentheses (DOMAIN-REGEX `\(`) do not count. */
    private fun matchingParen(text: String, open: Int): Int {
        var depth = 0
        var index = open
        while (index < text.length) {
            when (text[index]) {
                '\\' -> index++
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
            index++
        }
        return -1
    }

    /**
     * Parses `AND,((...),(...))` starting at [start]; returns the logical
     * rule object (no action/outbound) and the index just past its closing
     * parenthesis. The caller decides what may follow (policy at the top
     * level, a comma inside a sub-condition list, nothing inside parens).
     */
    private fun parseLogicalAt(text: String, start: Int, depth: Int): Pair<JSONObject, Int> {
        if (depth > 16) throw IllegalArgumentException("逻辑规则嵌套过深（超过 16 层）")
        val keyword = logicalKeywordAt(text, start)
            ?: throw IllegalArgumentException("逻辑规则应以 AND、OR 或 NOT 开头")
        val head = Regex("""$keyword\s*,\s*\(""", RegexOption.IGNORE_CASE)
            .matchAt(text, start)
            ?: throw IllegalArgumentException(
                "$keyword 逻辑规则格式应为 $keyword,((子条件),(子条件)),策略",
            )
        val open = head.range.last
        val close = matchingParen(text, open)
        if (close < 0) throw IllegalArgumentException("$keyword 逻辑规则括号不匹配，缺少右括号")
        val children = parseConditionList(text.substring(open + 1, close), depth + 1)
        if (children.isEmpty()) {
            throw IllegalArgumentException("$keyword 逻辑规则缺少子条件")
        }
        val rule = JSONObject().put("type", "logical")
        when (keyword) {
            "NOT" -> {
                if (children.size != 1) {
                    throw IllegalArgumentException(
                        "NOT 只支持单个子条件，实际有 ${children.size} 个；多个条件请改用 AND/OR 组合后再取反",
                    )
                }
                rule.put("mode", "and").put("invert", true)
            }
            else -> rule.put("mode", keyword.lowercase())
        }
        rule.put("rules", JSONArray().also { array -> children.forEach { array.put(it) } })
        return rule to close + 1
    }

    /** Parses the inside of a logical group: `(子条件),(子条件)` — bare
     *  `类型,值,类型,值` and unwrapped nested `AND,((...))` are also
     *  accepted, since modules in the wild spell all three. */
    private fun parseConditionList(content: String, depth: Int): List<JSONObject> {
        val children = mutableListOf<JSONObject>()
        var index = 0
        fun skipSpaces() {
            while (index < content.length && content[index].isWhitespace()) index++
        }
        skipSpaces()
        if (index >= content.length) return children
        while (true) {
            if (content[index] == ',') {
                throw IllegalArgumentException("逻辑子条件为空（连续逗号或逗号开头），每个子条件应写成 (类型,值)")
            }
            val (child, end) = parseConditionAt(content, index, depth)
            children.add(child)
            index = end
            skipSpaces()
            if (index >= content.length) return children
            if (content[index] != ',') {
                throw IllegalArgumentException(
                    "逻辑子条件之间应以逗号分隔，实际为「${content.substring(index).trim().truncate()}」",
                )
            }
            index++
            skipSpaces()
            if (index >= content.length) {
                throw IllegalArgumentException("逻辑子条件列表以逗号结尾，缺少最后一个子条件")
            }
        }
    }

    /** One sub-condition at [start] inside a list; returns it plus the
     *  index just past it. */
    private fun parseConditionAt(
        content: String,
        start: Int,
        depth: Int,
    ): Pair<JSONObject, Int> {
        if (depth > 16) throw IllegalArgumentException("逻辑规则嵌套过深（超过 16 层）")
        return when {
            content[start] == '(' -> {
                val close = matchingParen(content, start)
                if (close < 0) throw IllegalArgumentException("逻辑子条件括号不匹配，缺少右括号")
                val inner = content.substring(start + 1, close)
                if (inner.isBlank()) throw IllegalArgumentException("逻辑子条件为空，应写成 (类型,值)")
                parseConditionText(inner, depth) to close + 1
            }
            logicalKeywordAt(content, start) != null ->
                parseLogicalAt(content, start, depth)
            else -> {
                val end = bareLeafEnd(content, start)
                parseLeafCondition(content.substring(start, end)) to end
            }
        }
    }

    /** End of a bare `类型,值` leaf in a list: the comma before the next
     *  sub-condition. Trailing options (`类型,值,no-resolve`) belong to
     *  the leaf; commas inside parentheses (regex) do not split it. */
    private fun bareLeafEnd(content: String, start: Int): Int {
        var depth = 0
        var index = start
        var commas = 0
        while (index < content.length) {
            when (content[index]) {
                '\\' -> index++
                '(' -> depth++
                ')' -> depth--
                ',' -> if (depth == 0) {
                    commas++
                    if (commas == 2) {
                        // Second comma starts either a trailing option of
                        // this leaf or the next sub-condition.
                        val tokenEnd = content.indexOf(',', index + 1)
                            .let { if (it < 0) content.length else it }
                        val token = content.substring(index + 1, tokenEnd).trim()
                        if (token.lowercase() !in ruleOptions) return index
                        commas = 1
                    }
                }
            }
            index++
        }
        return content.length
    }

    /** A whole sub-condition text (the inside of one pair of parentheses):
     *  a leaf, a nested logical rule, or a redundantly parenthesised one. */
    private fun parseConditionText(text: String, depth: Int): JSONObject {
        if (depth > 16) throw IllegalArgumentException("逻辑规则嵌套过深（超过 16 层）")
        val trimmed = text.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("逻辑子条件为空，应写成 (类型,值)")
        if (trimmed.startsWith("(")) {
            val close = matchingParen(trimmed, 0)
            if (close < 0) throw IllegalArgumentException("逻辑子条件括号不匹配，缺少右括号")
            if (close != trimmed.length - 1) {
                throw IllegalArgumentException(
                    "逻辑子条件括号后有多余内容「${trimmed.substring(close + 1).trim().truncate()}」，" +
                        "多个子条件请用 AND/OR 组合",
                )
            }
            return parseConditionText(trimmed.substring(1, close), depth + 1)
        }
        if (logicalKeywordAt(trimmed, 0) != null) {
            val (rule, end) = parseLogicalAt(trimmed, 0, depth)
            val rest = trimmed.substring(end).trim()
            if (rest.isNotEmpty()) {
                throw IllegalArgumentException(
                    if (rest.startsWith(",")) {
                        "逻辑子条件不能带策略，策略只能写在最外层逻辑规则之后"
                    } else {
                        "逻辑子条件后有多余内容「${rest.truncate()}」"
                    },
                )
            }
            return rule
        }
        return parseLeafCondition(trimmed)
    }

    /**
     * One leaf sub-condition `类型,值` (no policy). Reuses the existing
     * Clash-style mapping in parseRuleLines via a placeholder target that
     * is stripped afterwards, so children never carry action/outbound.
     * DEST-PORT/SRC-IP aliases and bare-IP prefixes match the top-level
     * rule handling.
     */
    private fun parseLeafCondition(text: String): JSONObject {
        val comma = text.indexOf(',')
        if (comma < 0) {
            val type = text.trim().uppercase()
            throw IllegalArgumentException(
                if (type in setOf("FINAL", "MATCH")) {
                    "$type 是兜底规则，不能作为逻辑子条件"
                } else {
                    "逻辑子条件「${text.trim().truncate()}」格式应为 类型,值"
                },
            )
        }
        var type = text.substring(0, comma).trim().uppercase()
        if (type in setOf("FINAL", "MATCH")) {
            throw IllegalArgumentException("$type 是兜底规则，不能作为逻辑子条件")
        }
        if (type in setOf("AND", "OR", "NOT")) {
            throw IllegalArgumentException(
                "$type 逻辑规则格式应为 $type,((子条件),(子条件)),策略",
            )
        }
        var value = stripTrailingRuleOptions(text.substring(comma + 1))
        value = unquote(value)
        if (value.isEmpty()) throw IllegalArgumentException("逻辑子条件 $type 缺少值")
        // (DOMAIN-SUFFIX,x,NETWORK,UDP) or (DOMAIN-SUFFIX,x,DIRECT): a
        // second condition or a policy smuggled into one pair of parens
        // would otherwise be silently swallowed into the value.
        val knownTypes = listOf(
            "DOMAIN", "DOMAIN-SUFFIX", "DOMAIN-KEYWORD", "DOMAIN-REGEX",
            "IP-CIDR", "IP-CIDR6", "SRC-IP", "SRC-IP-CIDR", "DST-PORT",
            "DEST-PORT", "SRC-PORT", "PROCESS-NAME", "PACKAGE-NAME",
            "RULE-SET", "DOMAIN-SET", "NETWORK", "PROTOCOL", "INBOUND", "CLASH-MODE",
            "AUTH-USER", "GEOIP", "GEOSITE", "AND", "OR", "NOT",
            "FINAL", "MATCH",
        )
        if (Regex(""",\s*(?:${knownTypes.joinToString("|")})\s*,""", RegexOption.IGNORE_CASE)
                .containsMatchIn(value)
        ) {
            throw IllegalArgumentException(
                "逻辑子条件 $type 的值中混入了另一个子条件，每个子条件需单独用括号包裹，如 (DOMAIN-SUFFIX,example.com)",
            )
        }
        val trailing = value.substringAfterLast(",", "").trim()
        if (value.contains(",") &&
            (trailing.equals("DIRECT", true) || trailing.equals("REJECT", true) ||
                trailing.equals("BLOCK", true) || trailing in knownOutbounds)
        ) {
            throw IllegalArgumentException(
                "逻辑子条件不能带策略「$trailing」，策略只能写在最外层逻辑规则之后",
            )
        }
        when (type) {
            "DEST-PORT" -> type = "DST-PORT"
            "SRC-IP" -> type = "SRC-IP-CIDR"
        }
        if (type in setOf("RULE-SET", "DOMAIN-SET") &&
            value.startsWith("http", ignoreCase = true)
        ) {
            throw IllegalArgumentException("$type 远程规则集暂不支持转换")
        }
        if (type in setOf("IP-CIDR", "IP-CIDR6", "SRC-IP-CIDR")) {
            value = normalizeIpCidr(type, value)
        }
        if (type in setOf("DST-PORT", "SRC-PORT")) {
            val ports = value.split("/").map { it.trim() }
            if (ports.any { (it.toIntOrNull() ?: -1) !in 1..65535 }) {
                throw IllegalArgumentException(
                    "逻辑子条件 $type 的端口值「$value」无效（应为 1-65535 的端口，多个用 / 分隔，暂不支持端口范围）",
                )
            }
        }
        // Surge/Loon write the transport as PROTOCOL,UDP; Clash writes
        // NETWORK,UDP. Both are sing-box `network`. PROTOCOL with a
        // sniffed value (HTTP/TLS/QUIC/…) is sing-box `protocol` instead.
        if (type == "PROTOCOL") {
            val values = value.split("/").map { it.trim().lowercase() }
            val sniffed = setOf(
                "tls", "http", "quic", "dns", "stun", "bittorrent",
                "dtls", "ssh", "rdp", "ntp",
            )
            when {
                values.all { it in setOf("tcp", "udp", "icmp") } -> type = "NETWORK"
                values.all { it in sniffed } -> return JSONObject().put(
                    "protocol",
                    JSONArray().also { array -> values.forEach { array.put(it) } },
                )
                else -> throw IllegalArgumentException(
                    "逻辑子条件 PROTOCOL 的值「$value」无效" +
                        "（应为 TCP、UDP、ICMP 或 HTTP、TLS、QUIC 等探测协议）",
                )
            }
        }
        if (type == "NETWORK") {
            val networks = value.split("/").map { it.trim().lowercase() }
            if (networks.any { it !in setOf("tcp", "udp", "icmp") }) {
                throw IllegalArgumentException(
                    "逻辑子条件 NETWORK 的值「$value」无效（应为 TCP、UDP 或 ICMP）",
                )
            }
            if (networks.size > 1) {
                return JSONObject().put(
                    "network",
                    JSONArray().also { array -> networks.forEach { array.put(it) } },
                )
            }
        }
        val (parsed, errors) = parseRuleLines("$type,$value,DIRECT")
        val rule = parsed.firstOrNull() ?: throw IllegalArgumentException(
            "逻辑子条件（${text.trim().truncate()}）转换失败：" +
                (errors.firstOrNull()?.replace(Regex("""^第 \d+ 行："""), "") ?: "解析失败"),
        )
        rule.remove("action")
        rule.remove("outbound")
        if (rule.length() == 0) {
            throw IllegalArgumentException("逻辑子条件（${text.trim().truncate()}）转换失败：没有可用的条件")
        }
        return rule
    }

    /** Bare IPs get a host prefix; malformed addresses fail the line
     *  instead of producing a rule the kernel would reject wholesale. */
    private fun normalizeIpCidr(type: String, value: String): String {
        val address = value.substringBefore("/").trim()
        val prefix = value.substringAfter("/", "").trim()
        val isV6 = type == "IP-CIDR6" || address.contains(":")
        val validAddress = if (isV6) {
            address.contains(":") &&
                address.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
        } else {
            val octets = address.split(".")
            octets.size == 4 && octets.all { octet ->
                octet.isNotEmpty() && octet.all { it.isDigit() } &&
                    (octet.toIntOrNull() ?: -1) in 0..255
            }
        }
        val maxPrefix = if (isV6) 128 else 32
        val validPrefix = prefix.isEmpty() ||
            (prefix.toIntOrNull() ?: -1) in 0..maxPrefix
        if (!validAddress || !validPrefix) {
            throw IllegalArgumentException("逻辑子条件 $type 的 IP 地址「$value」无效")
        }
        return if (prefix.isEmpty()) "$address/$maxPrefix" else "$address/$prefix"
    }

    private fun parseQxFilter(line: String, label: String) {
        val parts = line.split(",").map { it.trim() }
        val type = parts.getOrNull(0)?.lowercase().orEmpty()
        if (type == "final") {
            val policy = parts.getOrNull(1).orEmpty()
            if (policy.isEmpty()) {
                unsupported.add("[$label] ${line.truncate()}（final 缺少策略）")
                return
            }
            rules.add(ruleForPolicy(JSONObject(), policy))
            return
        }
        val key = mapOf(
            "host" to "domain",
            "host-suffix" to "domain_suffix",
            "host-keyword" to "domain_keyword",
            "host-regex" to "domain_regex",
            "ip-cidr" to "ip_cidr",
            "ip6-cidr" to "ip_cidr",
        )[type]
        val value = parts.getOrNull(1).orEmpty()
        val policy = parts.getOrNull(2).orEmpty()
        if (key == null || value.isEmpty() || policy.isEmpty()) {
            unsupported.add("[$label] ${line.truncate()}（${if (key == null) "$type 暂不支持" else "格式不完整"}）")
            return
        }
        val normalized = if (key == "ip_cidr" && !value.contains("/")) {
            value + if (value.contains(":")) "/128" else "/32"
        } else value
        rules.add(ruleForPolicy(
            JSONObject().put(key, JSONArray().put(normalized)), policy,
        ))
    }

    /** Builds action/outbound for a policy name, honouring policyMap. */
    private fun ruleForPolicy(rule: JSONObject, policy: String): JSONObject {
        when {
            policy.equals("DIRECT", true) ->
                rule.put("action", "route").put("outbound", "direct")
            policy.equals("REJECT", true) || policy.equals("BLOCK", true) ->
                rule.put("action", "reject")
            else -> rule.put("action", "route").put("outbound", policy)
        }
        applyPolicyMap(rule, policyMap)
        return rule
    }

    // -- MITM -----------------------------------------------------------------

    private fun parseMitm(line: String, label: String) {
        val key = line.substringBefore("=").trim().lowercase()
        if (key == "hostname" || key == "hostname-append") {
            val value = line.substringAfter("=", "")
            if (value.contains("%APPEND%", ignoreCase = true) ||
                value.contains("%INSERT%", ignoreCase = true) || key == "hostname-append"
            ) mitmAppend = true
            value.split(Regex("""[,\s]+"""))
                .map { it.trim() }
                .filter {
                    it.isNotEmpty() &&
                        !it.equals("%APPEND%", true) && !it.equals("%INSERT%", true)
                }
                .forEach { hosts.add(it) }
        } else {
            // Only the key: values here can be cert passphrases.
            unsupported.add("[$label] $key 暂不支持转换")
        }
    }

    // -- URL / header / body rewrite shared pieces ----------------------------

    private val urlActions = setOf(
        "header", "302", "307", "reject", "reject-200", "reject-dict", "reject-tinygif",
    )

    private fun addUrlRewrite(pattern: String, replacement: String?, action: String) {
        val entry = JSONObject()
            .put("name", nextName("url-rewrite"))
            .put("pattern", pattern)
            .put("action", action)
        if (!replacement.isNullOrEmpty() && replacement != "-") {
            entry.put("replacement", replacement)
        }
        urlRewrite.add(entry)
    }

    /** Surge [URL Rewrite] / Loon plain rewrite: pattern replacement action. */
    private fun parseUrlRewrite(line: String, label: String) {
        val (pattern, rest) = splitFirst(line)
        val tokens = rest.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        when {
            tokens.size >= 2 && tokens.last().lowercase() in urlActions ->
                addUrlRewrite(pattern, tokens.dropLast(1).joinToString(" "), tokens.last().lowercase())
            tokens.size == 1 && tokens[0].lowercase() in urlActions ->
                addUrlRewrite(pattern, null, tokens[0].lowercase())
            else -> unsupported.add("[$label] ${line.truncate()}（无法识别的 URL Rewrite）")
        }
    }

    private fun addHeaderRewrite(
        pattern: String, phase: String, operation: String,
        header: String, value: String?, regex: String?, replacement: String?,
    ) {
        val entry = JSONObject()
            .put("name", nextName("header-rewrite"))
            .put("pattern", pattern)
            .put("phase", phase)
            .put("operation", operation)
            .put("header", header)
        if (value != null) entry.put("value", value)
        if (regex != null) entry.put("regex", regex)
        if (replacement != null) entry.put("replacement", replacement)
        headerRewrite.add(entry)
    }

    /**
     * Parses a header operation token plus its remainder, e.g.
     * `header-del X-Track`, `request-header-add X-Token abc`,
     * `response-header-replace-regex X-A old new`,
     * QX style `request-header-add User-Agent: Foo`.
     * Returns false when the token is not a header operation.
     */
    private fun parseHeaderOp(pattern: String, op: String, rest: String): Boolean {
        var phase: String? = null
        var body = op.lowercase()
        when {
            body.startsWith("request-") -> { phase = "request"; body = body.removePrefix("request-") }
            body.startsWith("response-") -> { phase = "response"; body = body.removePrefix("response-") }
        }
        if (!body.startsWith("header-")) return false
        val operation = when (body.removePrefix("header-")) {
            "add" -> "add"
            "del", "delete" -> "delete"
            "replace" -> "replace"
            "replace-regex" -> "replace_regex"
            else -> return false
        }
        if (phase == null) {
            phase = "response"
            headerPhaseAssumed = true
        }
        when (operation) {
            "delete" -> {
                val header = rest.trim().split(Regex("""\s+""")).firstOrNull()
                    ?.trimEnd(':').orEmpty()
                if (header.isEmpty()) return false
                addHeaderRewrite(pattern, phase, operation, header, null, null, null)
            }
            "replace_regex" -> {
                val (header, afterHeader) = splitFirst(rest)
                val (regex, replacement) = splitFirst(afterHeader)
                if (header.isEmpty() || regex.isEmpty()) return false
                addHeaderRewrite(
                    pattern, phase, operation, header.trimEnd(':'),
                    null, regex, unquote(replacement),
                )
            }
            else -> { // add / replace
                val colon = Regex("""^([A-Za-z0-9-]+):\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)
                    .find(rest.trim())
                val (header, value) = if (colon != null) {
                    colon.groupValues[1] to colon.groupValues[2]
                } else {
                    val (h, v) = splitFirst(rest)
                    h.trimEnd(':') to v
                }
                if (header.isEmpty()) return false
                addHeaderRewrite(pattern, phase, operation, header, unquote(value), null, null)
            }
        }
        return true
    }

    private fun parseHeaderRewriteLine(line: String, label: String) {
        val (pattern, rest) = splitFirst(line)
        val (op, opRest) = splitFirst(rest)
        // Newer Surge spells the phase as its own token:
        // `pattern http-request header-del X-Track`.
        val handled = if (op.lowercase() in setOf("http-request", "http-response")) {
            val (subOp, subRest) = splitFirst(opRest)
            parseHeaderOp(pattern, op.lowercase().removePrefix("http-") + "-" + subOp, subRest)
        } else {
            parseHeaderOp(pattern, op, opRest)
        }
        if (!handled) {
            unsupported.add("[$label] ${line.truncate()}（无法识别的 Header Rewrite）")
        }
    }

    private fun addBodyRewrite(
        pattern: String, phase: String,
        regex: String?, replacement: String?, jq: String?,
    ) {
        val entry = JSONObject()
            .put("name", nextName("body-rewrite"))
            .put("pattern", pattern)
            .put("phase", phase)
        if (jq != null) entry.put("jq", jq)
        if (regex != null) entry.put("regex", regex)
        if (replacement != null) entry.put("replacement", replacement)
        bodyRewrite.add(entry)
    }

    /**
     * Parses a body operation token plus remainder. Covers Surge
     * `http-response-replace-regex` / `http-response-jq`, Loon/QX
     * `response-body-replace-regex`. Returns false when not a body op;
     * json-* variants return false so callers report them unsupported.
     */
    private fun parseBodyOp(pattern: String, op: String, rest: String): Boolean {
        val token = op.lowercase()
        val phase = when {
            token.contains("request") -> "request"
            token.contains("response") -> "response"
            else -> return false
        }
        return when {
            token.endsWith("replace-regex") -> {
                val (regex, replacement) = splitFirst(rest)
                if (regex.isEmpty()) return false
                addBodyRewrite(pattern, phase, regex, unquote(replacement), null)
                true
            }
            token.endsWith("-jq") || token == "jq" -> {
                val expr = unquote(rest.trim())
                if (expr.isEmpty()) return false
                addBodyRewrite(pattern, phase, null, null, expr)
                true
            }
            else -> false
        }
    }

    private fun parseBodyRewriteLine(line: String, label: String) {
        val (pattern, rest) = splitFirst(line)
        val (op, opRest) = splitFirst(rest)
        if (!parseBodyOp(pattern, op, opRest)) {
            unsupported.add("[$label] ${line.truncate()}（无法识别的 Body Rewrite）")
        }
    }

    // -- Map Local / Map Remote ------------------------------------------------

    private fun parseMapLocal(line: String, label: String) {
        val (pattern, rest) = splitFirst(line)
        val kv = parseKnownKvMulti(
            rest,
            listOf("data", "data-type", "status-code", "status", "header", "binary-mode"),
        )
        if (kv.isEmpty()) {
            unsupported.add("[$label] ${line.truncate()}（无法识别的 Map Local）")
            return
        }
        val dataType = kv["data-type"]?.firstOrNull()?.lowercase() ?: "text"
        if (dataType !in setOf("text", "base64", "tiny-gif", "file")) {
            unsupported.add("[$label] ${line.truncate()}（data-type=$dataType 暂不支持）")
            return
        }
        val entry = JSONObject()
            .put("name", nextName("map-local"))
            .put("pattern", pattern)
            .put("status", kv["status-code"]?.firstOrNull()?.toIntOrNull()
                ?: kv["status"]?.firstOrNull()?.toIntOrNull() ?: 200)
            .put("data_type", dataType)
        kv["data"]?.firstOrNull()?.let { data ->
            entry.put("data", if (dataType == "file") resolveScriptPath(data) else data)
        }
        val headers = kv["header"].orEmpty().mapNotNull { raw ->
            val colon = raw.indexOf(':')
            if (colon <= 0) null
            else JSONObject()
                .put("name", raw.substring(0, colon).trim())
                .put("value", raw.substring(colon + 1).trim())
        }
        if (headers.isNotEmpty()) entry.put("headers", headers.toJsonArray())
        mapLocal.add(entry)
    }

    private fun parseMapRemote(line: String, label: String) {
        val (pattern, rest) = splitFirst(line)
        val tokens = rest.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val replacement = tokens.firstOrNull().orEmpty()
        if (replacement.isEmpty()) {
            unsupported.add("[$label] ${line.truncate()}（无法识别的 Map Remote）")
            return
        }
        val entry = JSONObject()
            .put("name", nextName("map-remote"))
            .put("pattern", pattern)
            .put("replacement", replacement)
        if (tokens.any { it.equals("preserve-host", true) }) {
            entry.put("preserve_host", true)
        }
        mapRemote.add(entry)
    }

    // -- Loon [Rewrite] ---------------------------------------------------------

    private fun parseLoonRewrite(line: String, label: String) {
        val (pattern, rest) = splitFirst(line)
        val (op, opRest) = splitFirst(rest)
        when {
            parseHeaderOp(pattern, op, opRest) -> Unit
            parseBodyOp(pattern, op, opRest) -> Unit
            op.lowercase().contains("-body-json") || op.lowercase().contains("json-") ->
                unsupported.add("[$label] ${line.truncate()}（body JSON 改写暂不支持）")
            else -> parseUrlRewrite(line, label)
        }
    }

    // -- Quantumult X ------------------------------------------------------------

    private fun parseQxRewrite(line: String, label: String) {
        val (pattern, rest) = splitFirst(line)
        val (urlKeyword, afterUrl) = splitFirst(rest)
        if (!urlKeyword.equals("url", true)) {
            unsupported.add("[$label] ${line.truncate()}（无法识别的 rewrite_local）")
            return
        }
        val (op, opRest) = splitFirst(afterUrl)
        when (op.lowercase()) {
            "302", "307" -> {
                val replacement = opRest.trim().split(Regex("""\s+""")).firstOrNull().orEmpty()
                if (replacement.isEmpty()) {
                    unsupported.add("[$label] ${line.truncate()}（$op 缺少目标 URL）")
                } else addUrlRewrite(pattern, replacement, op)
            }
            "reject", "reject-200", "reject-dict" ->
                addUrlRewrite(pattern, null, op.lowercase())
            "reject-img" -> addUrlRewrite(pattern, null, "reject-tinygif")
            "header" -> {
                val replacement = opRest.trim().split(Regex("""\s+""")).firstOrNull().orEmpty()
                if (replacement.isEmpty()) {
                    unsupported.add("[$label] ${line.truncate()}（header 缺少目标 URL）")
                } else addUrlRewrite(pattern, replacement, "header")
            }
            "script-request-header", "script-request-body",
            "script-response-header", "script-response-body" -> {
                val scriptPath = opRest.trim().split(Regex("""\s+""")).firstOrNull().orEmpty()
                if (scriptPath.isEmpty()) {
                    unsupported.add("[$label] ${line.truncate()}（脚本缺少 URL）")
                } else {
                    val phase = if (op.contains("request")) "request" else "response"
                    addScript("http", JSONObject()
                        .put("name", scriptNameFromPath(scriptPath))
                        .put("pattern", pattern)
                        .put("phase", phase)
                        .put("requires_body", op.endsWith("body"))
                        .put("script_path", resolveScriptPath(scriptPath)))
                }
            }
            else -> when {
                parseHeaderOp(pattern, op, opRest) -> Unit
                parseBodyOp(pattern, op, opRest) -> Unit
                op.lowercase().contains("echo-response") ->
                    unsupported.add("[$label] ${line.truncate()}（echo-response 暂不支持）")
                op.lowercase().contains("-body-json") || op.lowercase().contains("json-") ->
                    unsupported.add("[$label] ${line.truncate()}（body JSON 改写暂不支持）")
                else ->
                    unsupported.add("[$label] ${line.truncate()}（$op 暂不支持）")
            }
        }
    }

    private fun parseQxTask(line: String, label: String) {
        // `0 8 * * * https://…/task.js, tag=签到, enabled=true`
        val tokens = line.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val urlIndex = tokens.indexOfFirst {
            it.startsWith("http://", true) || it.startsWith("https://", true) ||
                it.endsWith(".js", true) || it.endsWith(".js,", true)
        }
        if (urlIndex <= 0) {
            unsupported.add("[$label] ${line.truncate()}（无法识别的 task_local）")
            return
        }
        val cron = tokens.take(urlIndex).joinToString(" ").trim('"', '\'')
        val scriptPath = tokens[urlIndex].trimEnd(',')
        val kv = parseKnownKv(
            tokens.drop(urlIndex + 1).joinToString(" "),
            listOf("tag", "enabled", "img-url", "argument"),
        )
        val entry = JSONObject()
            .put("name", kv["tag"]?.ifBlank { null } ?: scriptNameFromPath(scriptPath))
            .put("cron", cron)
            .put("script_path", resolveScriptPath(scriptPath))
        kv["argument"]?.takeIf { it.isNotEmpty() }?.let { entry.put("argument", it) }
        if (kv["enabled"]?.equals("false", true) == true) entry.put("disabled", true)
        addScript("cron", entry)
    }

    // -- Scripts (Surge / Loon) ---------------------------------------------------

    private fun addScript(category: String, entry: JSONObject) {
        scripts.getOrPut(category) { mutableListOf() }.add(entry)
    }

    private fun parseScriptLine(line: String, label: String) {
        val first = line.substringBefore(" ").trim().lowercase()
        when {
            // Loon: http-request <pattern> script-path=…,tag=…
            first in setOf("http-request", "http-response") -> parseLoonHttpScript(line, label, first)
            first == "cron" -> parseLoonCronScript(line, label)
            first == "generic" -> parseLoonGenericScript(line, label)
            first == "network-changed" -> parseLoonEventScript(line, label)
            // Surge: name = type=…,pattern=…,script-path=…
            line.contains("type=") -> parseSurgeScript(line, label)
            else -> unsupported.add("[$label] ${line.truncate()}（无法识别的脚本）")
        }
    }

    private val scriptKvKeys = listOf(
        "type", "pattern", "requires-body", "script-path", "argument", "timeout",
        "cronexp", "cron", "event-name", "tag", "max-size", "engine", "debug",
        "img-url", "enabled", "binary-body-mode",
    )

    private fun noteIgnoredScriptKeys(kv: Map<String, String>) {
        listOf("max-size", "engine", "debug", "img-url", "binary-body-mode")
            .filter { it in kv }.forEach { ignoredScriptKeys.add(it) }
    }

    private fun parseSurgeScript(line: String, label: String) {
        val nameMatch = Regex("""^([^=]+?)\s*=\s*(type=.*)$""").find(line)
        if (nameMatch == null) {
            unsupported.add("[$label] ${line.truncate()}（无法识别的脚本）")
            return
        }
        val scriptName = nameMatch.groupValues[1].trim()
        val kv = parseKnownKv(nameMatch.groupValues[2], scriptKvKeys)
        noteIgnoredScriptKeys(kv)
        val type = kv["type"]?.lowercase().orEmpty()
        val scriptPath = kv["script-path"].orEmpty()
        if (type == "dns") {
            unsupported.add("[$label] $scriptName：dns 类型脚本暂不支持")
            return
        }
        if (scriptPath.isEmpty()) {
            unsupported.add("[$label] $scriptName：缺少 script-path")
            return
        }
        val entry = JSONObject()
            .put("name", scriptName)
            .put("script_path", resolveScriptPath(scriptPath))
        kv["argument"]?.takeIf { it.isNotEmpty() }?.let { entry.put("argument", it) }
        timeoutMs(kv["timeout"])?.let { entry.put("timeout_ms", it) }
        if (kv["enabled"]?.equals("false", true) == true) entry.put("disabled", true)
        when (type) {
            "http-request", "http-response" -> {
                val pattern = kv["pattern"].orEmpty()
                if (pattern.isEmpty()) {
                    unsupported.add("[$label] $scriptName：缺少 pattern")
                    return
                }
                entry.put("pattern", pattern)
                    .put("phase", if (type == "http-request") "request" else "response")
                    .put("requires_body", truthy(kv["requires-body"]))
                addScript("http", entry)
            }
            "cron" -> {
                val cron = kv["cronexp"] ?: kv["cron"].orEmpty()
                if (cron.isEmpty()) {
                    unsupported.add("[$label] $scriptName：缺少 cronexp")
                    return
                }
                entry.put("cron", cron)
                addScript("cron", entry)
            }
            "event" -> {
                val event = kv["event-name"]?.lowercase().orEmpty()
                if (event !in setOf("network-changed", "engine-started", "profile-reloaded")) {
                    unsupported.add("[$label] $scriptName：event-name=$event 暂不支持")
                    return
                }
                entry.put("event", event)
                addScript("event", entry)
            }
            "generic" -> addScript("generic", entry)
            else -> unsupported.add("[$label] $scriptName：type=$type 暂不支持")
        }
    }

    private fun parseLoonHttpScript(line: String, label: String, type: String) {
        val (_, rest) = splitFirst(line)
        val (pattern, kvText) = splitFirst(rest)
        val kv = parseKnownKv(kvText, scriptKvKeys)
        noteIgnoredScriptKeys(kv)
        val scriptPath = kv["script-path"].orEmpty()
        if (pattern.isEmpty() || scriptPath.isEmpty()) {
            unsupported.add("[$label] ${line.truncate()}（脚本缺少 pattern 或 script-path）")
            return
        }
        val entry = JSONObject()
            .put("name", kv["tag"]?.ifBlank { null } ?: scriptNameFromPath(scriptPath))
            .put("pattern", pattern)
            .put("phase", if (type == "http-request") "request" else "response")
            .put("requires_body", truthy(kv["requires-body"]))
            .put("script_path", resolveScriptPath(scriptPath))
        kv["argument"]?.takeIf { it.isNotEmpty() }?.let { entry.put("argument", it) }
        timeoutMs(kv["timeout"])?.let { entry.put("timeout_ms", it) }
        addScript("http", entry)
    }

    private fun parseLoonCronScript(line: String, label: String) {
        val rest = line.substringAfter("cron", "").trim()
        val (cron, kvText) = if (rest.startsWith("\"") || rest.startsWith("'")) {
            val quote = rest[0]
            val end = rest.indexOf(quote, 1)
            if (end < 0) "" to rest else rest.substring(1, end) to rest.substring(end + 1).trim()
        } else {
            val marker = rest.indexOf("script-path=")
            if (marker < 0) "" to rest
            else rest.substring(0, marker).trim().trimEnd(',') to rest.substring(marker)
        }
        val kv = parseKnownKv(kvText, scriptKvKeys)
        noteIgnoredScriptKeys(kv)
        val scriptPath = kv["script-path"].orEmpty()
        if (cron.isEmpty() || scriptPath.isEmpty()) {
            unsupported.add("[$label] ${line.truncate()}（cron 脚本缺少表达式或 script-path）")
            return
        }
        val entry = JSONObject()
            .put("name", kv["tag"]?.ifBlank { null } ?: scriptNameFromPath(scriptPath))
            .put("cron", cron)
            .put("script_path", resolveScriptPath(scriptPath))
        kv["argument"]?.takeIf { it.isNotEmpty() }?.let { entry.put("argument", it) }
        timeoutMs(kv["timeout"])?.let { entry.put("timeout_ms", it) }
        addScript("cron", entry)
    }

    private fun parseLoonGenericScript(line: String, label: String) {
        val kv = parseKnownKv(line.substringAfter("generic", ""), scriptKvKeys)
        noteIgnoredScriptKeys(kv)
        val scriptPath = kv["script-path"].orEmpty()
        if (scriptPath.isEmpty()) {
            unsupported.add("[$label] ${line.truncate()}（generic 脚本缺少 script-path）")
            return
        }
        val entry = JSONObject()
            .put("name", kv["tag"]?.ifBlank { null } ?: scriptNameFromPath(scriptPath))
            .put("script_path", resolveScriptPath(scriptPath))
        kv["argument"]?.takeIf { it.isNotEmpty() }?.let { entry.put("argument", it) }
        timeoutMs(kv["timeout"])?.let { entry.put("timeout_ms", it) }
        addScript("generic", entry)
    }

    private fun parseLoonEventScript(line: String, label: String) {
        val kv = parseKnownKv(line.substringAfter("network-changed", ""), scriptKvKeys)
        noteIgnoredScriptKeys(kv)
        val scriptPath = kv["script-path"].orEmpty()
        if (scriptPath.isEmpty()) {
            unsupported.add("[$label] ${line.truncate()}（事件脚本缺少 script-path）")
            return
        }
        addScript("event", JSONObject()
            .put("name", kv["tag"]?.ifBlank { null } ?: scriptNameFromPath(scriptPath))
            .put("event", "network-changed")
            .put("script_path", resolveScriptPath(scriptPath)))
    }

    // -- Panels --------------------------------------------------------------------

    private fun parsePanel(line: String, label: String) {
        val nameMatch = Regex("""^([^=]+?)\s*=\s*(.*)$""").find(line)
        if (nameMatch == null) {
            unsupported.add("[$label] ${line.truncate()}（无法识别的 Panel）")
            return
        }
        val panelName = nameMatch.groupValues[1].trim()
        val kv = parseKnownKv(
            nameMatch.groupValues[2],
            listOf(
                "script-name", "title", "content", "style", "update-interval",
                "icon", "icon-color", "argument",
            ),
        )
        val entry = JSONObject().put("name", panelName)
        kv["title"]?.takeIf { it.isNotEmpty() }?.let { entry.put("title", it) }
        kv["content"]?.takeIf { it.isNotEmpty() }?.let { entry.put("content", it) }
        kv["style"]?.lowercase()?.takeIf { it.isNotEmpty() }?.let { style ->
            if (style in setOf("good", "info", "alert", "error")) entry.put("style", style)
            else warnings.add("Panel $panelName 的 style=$style 内核不支持，已丢弃")
        }
        kv["script-name"]?.takeIf { it.isNotEmpty() }?.let { entry.put("script", it) }
        kv["update-interval"]?.toIntOrNull()?.let { entry.put("update_interval", it) }
        panels.add(entry)
    }

    // -- small helpers ---------------------------------------------------------------

    private fun nextName(prefix: String): String {
        val next = (nameCounters[prefix] ?: 0) + 1
        nameCounters[prefix] = next
        return "$prefix-$next"
    }

    private fun scriptNameFromPath(path: String): String {
        val base = path.substringBefore('?').substringAfterLast('/')
            .removeSuffix(".js").ifBlank { "script" }
        val used = scripts.values.flatten().map { it.optString("name") }.toSet()
        if (base !in used) return base
        var index = 2
        while ("$base-$index" in used) index++
        return "$base-$index"
    }

    private fun resolveScriptPath(path: String): String {
        val trimmedPath = unquote(path.trim())
        if (trimmedPath.startsWith("http://", true) ||
            trimmedPath.startsWith("https://", true)
        ) return trimmedPath
        val base = sourceUrl?.takeIf { it.isNotBlank() }
        if (base == null) {
            warnings.add("相对路径且无来源 URL 可解析，已保留原文：$trimmedPath")
            return trimmedPath
        }
        return runCatching { URI(base).resolve(trimmedPath).toString() }
            .getOrElse {
                warnings.add("脚本路径无法按来源 URL 解析，已保留原文：$trimmedPath")
                trimmedPath
            }
    }

    private fun truthy(value: String?): Boolean =
        value?.trim()?.lowercase() in setOf("1", "true", "yes")

    /** Surge/Loon timeout is in seconds; the kernel wants milliseconds. */
    private fun timeoutMs(value: String?): Long? =
        value?.trim()?.toDoubleOrNull()?.let { (it * 1000).toLong() }

    private fun String.truncate(): String =
        if (length <= 120) this else take(120) + "…"
}

/** Splits `first rest…` on the first run of whitespace. */
private fun splitFirst(text: String): Pair<String, String> {
    val trimmed = text.trim()
    val match = Regex("""\s+""").find(trimmed) ?: return trimmed to ""
    return trimmed.substring(0, match.range.first) to
        trimmed.substring(match.range.last + 1).trim()
}

private fun unquote(value: String): String {
    val trimmed = value.trim()
    if (trimmed.length >= 2 &&
        (trimmed.first() == '"' || trimmed.first() == '\'') &&
        trimmed.last() == trimmed.first()
    ) {
        return trimmed.substring(1, trimmed.length - 1)
            .replace("\\\"", "\"").replace("\\'", "'")
            .replace("\\n", "\n").replace("\\\\", "\\")
    }
    return trimmed
}

/**
 * Parses `key=value, key=value` text where values may themselves contain
 * commas, `=` and spaces (script arguments, panel content, map-local
 * data). Only [keys] act as separators, so a value runs until the next
 * known key. Repeated keys (map-local header=) keep every value.
 */
private fun parseKnownKvMulti(text: String, keys: List<String>): Map<String, List<String>> {
    val alternation = keys.sortedByDescending { it.length }
        .joinToString("|") { Regex.escape(it) }
    val keyPattern = Regex("""(?:^|[\s,])($alternation)\s*=""")
    val matches = keyPattern.findAll(text).toList()
    val result = linkedMapOf<String, MutableList<String>>()
    matches.forEachIndexed { index, match ->
        val valueEnd = if (index + 1 < matches.size) matches[index + 1].range.first else text.length
        var value = text.substring(match.range.last + 1, valueEnd).trim()
        if (!value.startsWith("\"") && !value.startsWith("'")) {
            value = value.trimEnd(',').trim()
        }
        result.getOrPut(match.groupValues[1]) { mutableListOf() }.add(unquote(value))
    }
    return result
}

private fun parseKnownKv(text: String, keys: List<String>): Map<String, String> =
    parseKnownKvMulti(text, keys).mapValues { it.value.last() }
