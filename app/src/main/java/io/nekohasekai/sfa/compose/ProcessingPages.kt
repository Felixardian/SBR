package io.nekohasekai.sfa.compose

import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.ListView
import top.yukonga.miuix.kmp.icon.extended.Location
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Reply
import top.yukonga.miuix.kmp.icon.extended.Timer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

// ---------- internal navigation ----------

/** Sub-pages inside one processing page: root -> category list -> entry form. */
private sealed interface ProcRoute {
    data object Root : ProcRoute
    data class Category(val key: String) : ProcRoute
    /** category == null is the module form; "limits"/"hosts" are singleton forms. */
    data class Form(val category: String?, val index: Int?) : ProcRoute
}

private data class ProcCategory(val key: String, val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val color: Color)

private val rewriteCategories = listOf(
    ProcCategory("url_rewrite", "URL 改写", MiuixIcons.Link, StashColors.teal),
    ProcCategory("header_rewrite", "头部改写", MiuixIcons.ListView, StashColors.purple),
    ProcCategory("body_rewrite", "正文改写", MiuixIcons.Edit, StashColors.orange),
    ProcCategory("map_local", "模拟响应", MiuixIcons.Reply, StashColors.green),
    ProcCategory("map_remote", "远程映射", MiuixIcons.Download, Color(0xFF0A84FF)),
)

private val scriptCategories = listOf(
    ProcCategory("generic", "通用脚本", MiuixIcons.Notes, StashColors.purple),
    ProcCategory("http", "HTTP 脚本", MiuixIcons.Location, Color(0xFF0A84FF)),
    ProcCategory("stream", "流脚本", MiuixIcons.GridView, StashColors.teal),
    ProcCategory("event", "事件脚本", MiuixIcons.Timer, StashColors.orange),
    ProcCategory("cron", "定时脚本", MiuixIcons.Timer, StashColors.green),
)

// ---------- config access / mutation helpers ----------

private fun sectionOf(config: ConfigInfo, section: String): JSONObject? =
    config.root.optJSONObject("experimental")?.optJSONObject(section)

private fun entriesOf(config: ConfigInfo, section: String, category: String): List<JSONObject> =
    entriesIndexedOf(config, section, category).map { it.second }

/** Filtered position -> raw array index. Non-object entries in the raw
 *  array shift positions, so edits/deletes must address raw indices. */
private fun entriesIndexedOf(
    config: ConfigInfo, section: String, category: String,
): List<Pair<Int, JSONObject>> {
    val array = sectionOf(config, section)?.optJSONArray(category) ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        array.optJSONObject(index)?.let { index to it }
    }
}

private fun modulesOf(config: ConfigInfo): List<JSONObject> =
    modulesIndexedOf(config).map { it.second }

private fun modulesIndexedOf(config: ConfigInfo): List<Pair<Int, JSONObject>> {
    val array = config.root.optJSONObject("experimental")?.optJSONArray("modules")
        ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        array.optJSONObject(index)?.let { index to it }
    }
}

// Whole-config deep copies run on one background thread: off the main
// thread, but in click order so saves reach the parent sequentially.
private val procMutationScope = CoroutineScope(
    SupervisorJob() +
        java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "sbr-proc-mutate")
        }.asCoroutineDispatcher(),
)

/** Deep-copy the root, mutate the copy, hand it to the parent (which reloads). */
private fun mutate(config: ConfigInfo, onSave: (JSONObject) -> Unit, block: (JSONObject) -> Unit) {
    val base = config
    procMutationScope.launch {
        val root = base.root.deepCopy()
        block(root)
        withContext(Dispatchers.Main) { onSave(root) }
    }
}

private fun setSectionBool(config: ConfigInfo, onSave: (JSONObject) -> Unit, section: String, key: String, value: Boolean) =
    mutate(config, onSave) { it.ensureObject("experimental").ensureObject(section).put(key, value) }

/** [rawIndex] addresses the raw array (see entriesIndexedOf). */
private fun upsertEntry(
    config: ConfigInfo, onSave: (JSONObject) -> Unit,
    section: String, category: String, rawIndex: Int?, entry: JSONObject,
) = mutate(config, onSave) { root ->
    val array = root.ensureObject("experimental").ensureObject(section).ensureArray(category)
    if (rawIndex != null && rawIndex in 0 until array.length()) array.put(rawIndex, entry)
    else array.put(entry)
}

private fun deleteEntry(
    config: ConfigInfo, onSave: (JSONObject) -> Unit,
    section: String, category: String, rawIndex: Int,
) = mutate(config, onSave) { root ->
    val array = root.optJSONObject("experimental")?.optJSONObject(section)?.optJSONArray(category)
    if (array != null && rawIndex in 0 until array.length()) array.remove(rawIndex)
}

// ---------- small shared widgets ----------

@Composable
private fun ProcSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        IosSwitch(checked, onChange)
    }
}

@Composable
private fun MultilineField(
    label: String, value: String, placeholder: String, minLines: Int = 8,
    onChange: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(label, fontSize = 16.sp, color = StashColors.text)
        Spacer(Modifier.height(6.dp))
        StashTextField(
            value, onChange,
            modifier = Modifier.fillMaxWidth(),
            minLines = minLines,
            label = placeholder,
        )
    }
}

// ---------- entry form specs ----------

private data class MultilineSpec(val key: String, val label: String, val placeholder: String, val minLines: Int = 8)

private fun rewriteSpecs(category: String): List<FieldSpec> = buildList {
    add(FieldSpec("name", "名称"))
    add(FieldSpec("pattern", "URL 正则", placeholder = "^https?://example\\.com/(.*)"))
    add(FieldSpec("disabled", "停用", FieldKind.BOOL))
    when (category) {
        "url_rewrite" -> {
            add(FieldSpec("action", "动作", FieldKind.ENUM,
                listOf("header", "302", "307", "reject", "reject-200", "reject-dict", "reject-tinygif")))
            add(FieldSpec("replacement", "替换为", placeholder = "https://example.com/\$1"))
        }
        "header_rewrite" -> {
            add(FieldSpec("phase", "阶段", FieldKind.ENUM, listOf("request", "response")))
            add(FieldSpec("operation", "操作", FieldKind.ENUM, listOf("add", "delete", "replace", "replace_regex")))
            add(FieldSpec("header", "头部名称", placeholder = "X-Example"))
            add(FieldSpec("value", "值"))
            add(FieldSpec("regex", "正则"))
            add(FieldSpec("replacement", "替换为"))
        }
        "body_rewrite" -> {
            add(FieldSpec("phase", "阶段", FieldKind.ENUM, listOf("request", "response")))
            add(FieldSpec("regex", "正则"))
            add(FieldSpec("replacement", "替换为"))
        }
        "map_local" -> {
            add(FieldSpec("status", "状态码", FieldKind.NUMBER, placeholder = "200"))
            add(FieldSpec("data_type", "数据类型", FieldKind.ENUM, listOf("text", "base64", "tiny-gif", "file")))
        }
        "map_remote" -> add(FieldSpec("replacement", "目标 URL", placeholder = "https://example.net/\$1"))
    }
}

private fun scriptSpecs(category: String): List<FieldSpec> = buildList {
    add(FieldSpec("name", "名称", placeholder = "必填"))
    add(FieldSpec("disabled", "停用", FieldKind.BOOL))
    when (category) {
        "http" -> {
            add(FieldSpec("pattern", "URL 正则", placeholder = "^https?://example\\.com/"))
            add(FieldSpec("phase", "阶段", FieldKind.ENUM, listOf("request", "response")))
            add(FieldSpec("requires_body", "需要正文", FieldKind.BOOL))
        }
        "stream" -> {
            add(FieldSpec("type", "类型", FieldKind.ENUM, listOf("websocket", "tcp")))
            add(FieldSpec("pattern", "URL 正则", placeholder = "^wss?://example\\.com/"))
            add(FieldSpec("direction", "方向（空为双向）", FieldKind.ENUM, listOf("client", "server")))
        }
        "event" -> add(FieldSpec("event", "触发事件", FieldKind.ENUM,
            listOf("network-changed", "engine-started", "profile-reloaded")))
        "cron" -> add(FieldSpec("cron", "Cron 表达式", placeholder = "0 2 * * *"))
    }
    add(FieldSpec("timeout_ms", "超时 ms", FieldKind.NUMBER, placeholder = "如 5000"))
}

private fun entryDefaults(kind: String, category: String): Map<String, String> = when {
    kind == "rewrite" && category == "url_rewrite" -> mapOf("action" to "header")
    kind == "rewrite" && category == "header_rewrite" -> mapOf("phase" to "request", "operation" to "add")
    kind == "rewrite" && category == "body_rewrite" -> mapOf("phase" to "response")
    kind == "rewrite" && category == "map_local" -> mapOf("status" to "200", "data_type" to "text")
    kind == "scripts" && category == "http" -> mapOf("phase" to "response")
    kind == "scripts" && category == "stream" -> mapOf("type" to "websocket")
    kind == "scripts" && category == "event" -> mapOf("event" to "network-changed")
    kind == "scripts" && category == "cron" -> mapOf("cron" to "0 2 * * *")
    else -> emptyMap()
}

private fun entryMultiline(kind: String, category: String): List<MultilineSpec> = when {
    kind == "rewrite" && category == "map_local" ->
        listOf(MultilineSpec("data", "响应正文", "{}", minLines = 6))
    kind == "scripts" ->
        listOf(MultilineSpec("source", "脚本源码", "\$done({});", minLines = 12))
    else -> emptyList()
}

/**
 * Generic entry form. Unknown keys of an existing entry are preserved: the
 * form starts from a deep copy and only applies the fields it shows.
 * [headersArray] edits map_local's `headers: [{name, value}]` array format.
 */
@Composable
private fun EntryForm(
    title: String,
    existing: JSONObject?,
    specs: List<FieldSpec>,
    defaults: Map<String, String> = emptyMap(),
    multiline: List<MultilineSpec> = emptyList(),
    headersArray: Boolean = false,
    onCancel: () -> Unit,
    onDone: (JSONObject) -> Unit,
) {
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    val headerRows = remember {
        mutableStateListOf<Pair<String, String>>().also { rows ->
            val raw = existing?.opt("headers")
            when (raw) {
                is JSONArray -> raw.toObjects().forEach { rows.add(it.optString("name") to it.optString("value")) }
                is JSONObject -> raw.keys().forEach { rows.add(it to raw.optString(it)) }
            }
        }
    }
    LaunchedEffect(Unit) {
        loadFields(existing ?: JSONObject(), specs, values, bools, headers)
        multiline.forEach { values[it.key] = existing?.optString(it.key) ?: "" }
        if (existing == null) defaults.forEach { (key, value) -> values[key] = value }
    }
    FormScaffold(title, onCancel, onDone = {
        val entry = existing?.deepCopy() ?: JSONObject()
        applyFields(entry, specs, values, bools, headers)
        multiline.forEach { spec ->
            val text = values[spec.key].orEmpty()
            if (text.isBlank()) entry.remove(spec.key) else entry.put(spec.key, text)
        }
        if (headersArray) {
            val rows = headerRows.filter { it.first.isNotBlank() }
            if (rows.isEmpty()) entry.remove("headers") else entry.put("headers", JSONArray().also { array ->
                rows.forEach { (name, value) ->
                    array.put(JSONObject().put("name", name.trim()).put("value", value))
                }
            })
        }
        onDone(entry)
    }) {
        GroupTitle(title)
        StashCard {
            FieldRows(specs, values, bools, headers)
            if (headersArray) {
                Hairline()
                HeadersEditor("响应头部", headerRows)
            }
            multiline.forEach { spec ->
                Hairline()
                MultilineField(spec.label, values[spec.key].orEmpty(), spec.placeholder, spec.minLines) {
                    values[spec.key] = it
                }
            }
        }
        GroupNote("空白字段不写入；未在此页显示的已有字段会原样保留。")
        Spacer(Modifier.height(24.dp))
    }
}


/**
 * Kernel modules are B-box JSON documents (.bbmd: format b-box-module,
 * version 1); Surge .sgmodule text is rejected by checkConfig, which
 * used to surface as a bare 保存失败. Convert the supported sgmodule
 * sections ([Rule], [MITM] hostname) to .bbmd on save, pass .bbmd JSON
 * through, and name anything unsupported instead of failing silently.
 */
internal fun convertModuleContent(content: String, fallbackName: String): String {
    val trimmed = content.trim()
    require(trimmed.isNotEmpty()) { "模块内容为空，请先粘贴内容或从 URL 拉取" }
    if (trimmed.startsWith("{")) {
        val json = runCatching { JSONObject(trimmed) }
            .getOrElse { throw IllegalArgumentException("模块 JSON 解析失败：${it.message}") }
        require(json.optString("format") == "b-box-module") {
            "JSON 模块缺少 format: b-box-module（内核只认 .bbmd 格式，或粘贴 .sgmodule 文本自动转换）"
        }
        require(json.optInt("version") == 1) { "模块 version 必须是 1" }
        return trimmed
    }
    var name = fallbackName
    var description = ""
    // #! metadata the .bbmd format has no fields for (author, homepage,
    // icon, …) and MITM %APPEND% semantics are preserved in the
    // description instead of being silently dropped on conversion.
    val preservedMeta = mutableListOf<String>()
    var mitmAppend = false
    var section = ""
    val ruleLines = mutableListOf<String>()
    val hosts = mutableListOf<String>()
    val unsupported = mutableSetOf<String>()
    trimmed.lines().forEach { raw ->
        val line = raw.trim()
        when {
            line.isEmpty() || line.startsWith("#") && !line.startsWith("#!") -> Unit
            line.startsWith("#!name=") -> name = line.substringAfter("=").trim().ifEmpty { name }
            line.startsWith("#!desc=") -> description = line.substringAfter("=").trim()
            line.startsWith("#!") -> preservedMeta.add(line.removePrefix("#!").trim())
            line.startsWith("[") && line.endsWith("]") ->
                section = line.trim('[', ']').trim().lowercase()
            section == "rule" -> ruleLines.add(line)
            section == "mitm" -> {
                if (line.lowercase().startsWith("hostname")) {
                    if (line.contains("%APPEND%", ignoreCase = true)) mitmAppend = true
                    line.substringAfter("=", "").split(",")
                        .map { it.trim().removePrefix("%APPEND%").trim() }
                        .filter { it.isNotEmpty() }.forEach { hosts.add(it) }
                } else unsupported.add("[MITM] $line")
            }
            section.isEmpty() -> unsupported.add(line)
            else -> unsupported.add("[$section] $line")
        }
    }
    require(unsupported.isEmpty()) {
        "暂不支持转换的 sgmodule 内容：${unsupported.take(3).joinToString("；")}" +
            if (unsupported.size > 3) " 等 ${unsupported.size} 行" else ""
    }
    val (rules, errors) = parseRuleLines(ruleLines.joinToString("\n"))
    require(errors.isEmpty()) { "规则解析失败：${errors.take(3).joinToString("；")}" }
    require(rules.isNotEmpty() || hosts.isNotEmpty()) { "模块里没有可转换的 [Rule] 或 [MITM] 内容" }
    val module = JSONObject()
        .put("format", "b-box-module").put("version", 1)
        .put("name", name.ifEmpty { "模块" })
    val fullDescription = listOf(description) +
        preservedMeta.filter { it.isNotEmpty() } +
        (if (mitmAppend) listOf("MITM hostname 原为 %APPEND% 追加模式") else emptyList())
    fullDescription.filter { it.isNotEmpty() }.joinToString("\n")
        .takeIf { it.isNotEmpty() }?.let { module.put("description", it) }
    if (rules.isNotEmpty()) {
        module.put("route", JSONObject().put("rules", JSONArray().also { arr ->
            rules.forEach { arr.put(it) }
        }))
    }
    if (hosts.isNotEmpty()) {
        module.put("mitm", JSONObject().put("hosts", JSONArray().also { arr ->
            hosts.distinct().forEach { arr.put(it) }
        }))
    }
    return module.toString(2)
}

// ---------- module form ----------

@Composable
private fun ModuleForm(
    existing: JSONObject?,
    onCancel: () -> Unit,
    onDone: (JSONObject) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(existing?.optString("name") ?: "") }
    var url by remember { mutableStateOf(existing?.optString("url") ?: "") }
    var content by remember { mutableStateOf(existing?.optString("content") ?: "") }
    var enabled by remember { mutableStateOf(existing?.optBoolean("enabled") ?: true) }
    var fetching by remember { mutableStateOf(false) }
    var fetchError by remember { mutableStateOf("") }
    val updatedAt = existing?.optLong("updated_at") ?: 0L
    FormScaffold(if (existing == null) "新建模块" else "编辑模块", onCancel, onDone = {
        val contentSnapshot = content; val nameSnapshot = name
        scope.launch {
        runCatching {
            withContext(Dispatchers.Default) { convertModuleContent(contentSnapshot, nameSnapshot.trim()) }
        }
            .onSuccess { converted ->
                val entry = existing?.deepCopy() ?: JSONObject()
                if (entry.optString("id").isEmpty()) entry.put("id", UUID.randomUUID().toString())
                val moduleName = name.trim().ifEmpty {
                    runCatching { JSONObject(converted).optString("name") }.getOrDefault("")
                }
                entry.put("name", moduleName.ifEmpty { "模块" })
                if (url.trim().isEmpty()) entry.remove("url") else entry.put("url", url.trim())
                entry.put("content", converted)
                entry.put("enabled", enabled)
                entry.put("updated_at", System.currentTimeMillis())
                onDone(entry)
            }
            .onFailure { fetchError = it.message ?: "模块内容不正确" }
        }
    }) {
        GroupTitle("模块")
        StashCard {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("名称", fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                BasicField(name, "模块名称", Modifier.weight(1.2f)) { name = it }
            }
            Hairline()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("URL", fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                BasicField(url, "https://…（可选）", Modifier.weight(1.2f)) { url = it }
            }
            Hairline()
            ProcSwitchRow("启用", enabled) { enabled = it }
            if (updatedAt > 0) {
                Hairline()
                FormRow("最后更新",
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(updatedAt)))
            }
        }
        GroupTitle("内容")
        StashCard {
            MultilineField("模块内容", content, "粘贴模块内容，或从 URL 拉取", minLines = 12) { content = it }
            Hairline()
            FormRow(
                if (fetching) "拉取中…" else "从 URL 拉取内容", "",
                valueColor = StashColors.blue,
            ) {
                val target = url.trim()
                if (!fetching && target.isNotEmpty()) {
                    fetching = true; fetchError = ""
                    scope.launch {
                        runCatching { HTTPClient.getString(target) }
                            .onSuccess { fetched ->
                                content = fetched
                                if (name.isBlank()) {
                                    name = runCatching { java.net.URI(target).host }.getOrNull() ?: name
                                }
                                Snack.show("已拉取，点完成保存")
                            }
                            .onFailure { fetchError = it.message ?: "拉取失败" }
                        fetching = false
                    }
                }
            }
        }
        if (fetchError.isNotEmpty()) {
            Text(fetchError, color = StashColors.red, fontSize = 13.sp,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp))
        }
        GroupNote("支持 .bbmd JSON 与 .sgmodule 文本（[Rule]/[MITM] 自动转换）；拉取只填充内容，点右上「完成」才写入配置。")
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- MitM hosts form ----------

@Composable
private fun MitmHostsForm(
    existing: List<String>,
    onCancel: () -> Unit,
    onDone: (List<String>) -> Unit,
) {
    var text by remember { mutableStateOf(existing.joinToString("\n")) }
    FormScaffold("MitM 主机", onCancel, onDone = {
        onDone(text.split("\n", ",").map { it.trim() }.filter { it.isNotEmpty() }.distinct())
    }) {
        GroupTitle("解密域名")
        StashCard {
            MultilineField("主机列表", text, "每行一个域名，如 example.com\n*.example.com", minLines = 10) { text = it }
        }
        GroupNote("每行一个主机，支持 *.example.com 通配；空白行忽略。")
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- list item labels ----------

private fun rewriteItem(entry: JSONObject, category: String): Pair<String, String> {
    val label = entry.optString("name").ifEmpty { entry.optString("pattern") }.ifEmpty { "（无 pattern）" }
    val detail = when (category) {
        "url_rewrite" -> entry.optString("action")
        "header_rewrite" -> listOf(entry.optString("phase"), entry.optString("operation"), entry.optString("header"))
            .filter { it.isNotEmpty() }.joinToString(" · ")
        "body_rewrite" -> entry.optString("phase")
        "map_local" -> listOf(
            if (entry.has("status")) entry.optInt("status").toString() else "",
            entry.optString("data_type"),
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        else -> entry.optString("replacement")
    }
    return label to if (entry.optBoolean("disabled")) "已停用" else detail
}

private fun scriptItem(entry: JSONObject, category: String): Pair<String, String> {
    val label = entry.optString("name").ifEmpty { "未命名脚本" }
    val detail = when (category) {
        "http", "stream" -> entry.optString("pattern")
        "event" -> entry.optString("event")
        "cron" -> entry.optString("cron")
        else -> if (entry.has("timeout_ms")) "${entry.optInt("timeout_ms")}ms" else ""
    }
    return label to if (entry.optBoolean("disabled")) "已停用" else detail
}

// ---------- main entry ----------

/**
 * Full-screen processing page. [kind] is one of modules/rewrite/mitm/scripts.
 * Internal stack: category list -> entry list -> entry form. Saving calls
 * [onSave] with a mutated deep copy of the root and pops one level; the page
 * itself stays open while the parent reloads [config].
 */
@Composable
internal fun ProcessingPage(
    kind: String,
    config: ConfigInfo,
    onBack: () -> Unit,
    onSave: (JSONObject) -> Unit,
    onSaveQuiet: (JSONObject) -> Unit = onSave,
) {
    val swipeState = rememberSwipeDeleteState()
    val stack = remember(kind) { mutableStateListOf<ProcRoute>(ProcRoute.Root) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else onBack() }
    // Registered inside the page, so it wins over the parent's BackHandler
    // and walks the internal stack one level at a time.
    BackHandler { pop() }

    val section = when (kind) {
        "rewrite" -> "http_rewrite"
        "mitm" -> "mitm"
        "scripts" -> "scripts"
        else -> ""
    }
    val categories = when (kind) {
        "rewrite" -> rewriteCategories
        "scripts" -> scriptCategories
        else -> emptyList()
    }

    when (val route = stack.last()) {
        ProcRoute.Root -> when (kind) {
            "modules" -> {
                val modulesIndexed = modulesIndexedOf(config)
                val modules = modulesIndexed.map { it.second }
                ListScaffold("模块", onBack = { pop() }, onAdd = { stack.add(ProcRoute.Form(null, null)) }) {
                    GroupTitle("模块")
                    StashCard {
                        if (modules.isEmpty()) FormRow("暂无模块，点右上 ＋ 添加", "")
                        modules.forEachIndexed { index, module ->
                            if (index > 0) Hairline()
                            SwipeDeleteRow(swipeState, key = index, onDelete = {
                                val snapshot = config.root
                                val rawIndex = modulesIndexed[index].first
                                mutate(config, onSaveQuiet) { root ->
                                    root.optJSONObject("experimental")?.optJSONArray("modules")?.remove(rawIndex)
                                }
                                Snack.showUndo("已删除") {
                                    onSaveQuiet(snapshot); Snack.show("已恢复")
                                }
                            }) {
                            Row(
                                Modifier.fillMaxWidth().clickable { stack.add(ProcRoute.Form(null, index)) }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(module.optString("name").ifEmpty { "未命名模块" },
                                        fontSize = 16.sp, color = StashColors.text,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val subtitle = module.optString("url")
                                        .ifEmpty { if (module.optBoolean("enabled")) "本地模块" else "已停用" }
                                    Text(subtitle, fontSize = 13.sp, color = StashColors.secondary,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.width(8.dp))
                                IosSwitch(module.optBoolean("enabled")) { value ->
                                    val rawIndex = modulesIndexed[index].first
                                    mutate(config, onSave) { root ->
                                        root.optJSONObject("experimental")?.optJSONArray("modules")
                                            ?.optJSONObject(rawIndex)?.put("enabled", value)
                                    }
                                }
                            }
                            }
                        }
                    }
                    GroupNote("点条目编辑名称、URL 与内容；开关直接启用或停用。")
                    Spacer(Modifier.height(24.dp))
                }
            }
            "rewrite", "scripts" -> {
                val obj = sectionOf(config, section)
                ListScaffold(if (kind == "rewrite") "改写" else "脚本", onBack = { pop() }) {
                    GroupTitle(if (kind == "rewrite") "HTTP 改写" else "脚本")
                    StashCard {
                        ProcSwitchRow(if (kind == "rewrite") "启用改写" else "启用脚本",
                            obj?.optBoolean("enabled") == true) { value ->
                            setSectionBool(config, onSave, section, "enabled", value)
                        }
                        if (kind == "rewrite") {
                            Hairline()
                            val hasLimits = obj != null && listOf(
                                "max_body_bytes", "max_request_body_bytes", "max_response_body_bytes",
                            ).any { obj.has(it) }
                            FormRow("正文体积限制", if (hasLimits) "已自定义" else "默认", chevron = true) {
                                stack.add(ProcRoute.Form("limits", null))
                            }
                        }
                    }
                    if (kind == "rewrite" && obj?.optBoolean("enabled") == true &&
                        sectionOf(config, "mitm")?.optBoolean("enabled") != true
                    ) {
                        GroupNote("HTTPS 链接需要同时启用 MitM 解密。")
                    }
                    GroupTitle(if (kind == "rewrite") "规则" else "分类")
                    StashCard {
                        categories.forEachIndexed { index, category ->
                            if (index > 0) Hairline(58)
                            IconRow(category.icon, category.color, category.title,
                                "${entriesOf(config, section, category.key).size}") {
                                stack.add(ProcRoute.Category(category.key))
                            }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
            "mitm" -> {
                val obj = sectionOf(config, "mitm")
                val hosts = obj?.optJSONArray("hosts")?.let { array ->
                    (0 until array.length()).map { array.optString(it) }.filter { it.isNotEmpty() }
                } ?: emptyList()
                ListScaffold("MitM", onBack = { pop() }) {
                    GroupTitle("解密")
                    StashCard {
                        ProcSwitchRow("解密 HTTPS", obj?.optBoolean("enabled") == true) { value ->
                            setSectionBool(config, onSave, "mitm", "enabled", value)
                        }
                        Hairline()
                        FormRow("主机列表", "${hosts.size}", chevron = true) {
                            stack.add(ProcRoute.Form("hosts", null))
                        }
                    }
                    GroupTitle("选项")
                    StashCard {
                        // h2 / block_quic default to true when the key is absent;
                        // toggling writes the explicit boolean either way.
                        ProcSwitchRow("HTTP/2 解密", obj?.optBoolean("h2", true) ?: true) { value ->
                            setSectionBool(config, onSave, "mitm", "h2", value)
                        }
                        Hairline()
                        ProcSwitchRow("HTTP/3 解密", obj?.optBoolean("h3") == true) { value ->
                            setSectionBool(config, onSave, "mitm", "h3", value)
                        }
                        Hairline()
                        ProcSwitchRow("跳过服务器证书验证", obj?.optBoolean("skip_server_cert_verify") == true) { value ->
                            setSectionBool(config, onSave, "mitm", "skip_server_cert_verify", value)
                        }
                        Hairline()
                        ProcSwitchRow("解密 TCP", obj?.optBoolean("tcp") == true) { value ->
                            setSectionBool(config, onSave, "mitm", "tcp", value)
                        }
                        Hairline()
                        ProcSwitchRow("QUIC 回退 TCP", obj?.optBoolean("block_quic", true) ?: true) { value ->
                            setSectionBool(config, onSave, "mitm", "block_quic", value)
                        }
                    }
                    if (obj?.optBoolean("h3") == true) {
                        GroupNote("HTTP/3 解密启用时，QUIC 回退 TCP 不生效。")
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
            else -> ListScaffold("处理", onBack = { pop() }) {
                GroupTitle("未知页面")
                StashCard { FormRow("未知类型：$kind", "") }
            }
        }

        is ProcRoute.Category -> {
            val category = categories.firstOrNull { it.key == route.key }
            val entries = entriesOf(config, section, route.key)
            EditableList(
                title = category?.title ?: route.key,
                items = entries.map {
                    if (kind == "rewrite") rewriteItem(it, route.key) else scriptItem(it, route.key)
                },
                onBack = { pop() },
                onAdd = { stack.add(ProcRoute.Form(route.key, null)) },
                onEdit = { stack.add(ProcRoute.Form(route.key, it)) },
                onDelete = { position ->
                    val rawIndex = entriesIndexedOf(config, section, route.key)
                        .getOrNull(position)?.first
                    if (rawIndex == null) Snack.show("条目已变化，请刷新后重试")
                    else deleteEntry(config, onSaveQuiet, section, route.key, rawIndex)
                },
                makeUndo = {
                    val snapshot = config.root
                    ({ onSaveQuiet(snapshot); Snack.show("已恢复") })
                },
            )
        }

        is ProcRoute.Form -> key(route) {
            when {
                kind == "modules" -> ModuleForm(
                    existing = route.index?.let { modulesOf(config).getOrNull(it) },
                    onCancel = { pop() },
                    onDone = { entry ->
                        val rawIndex = route.index?.let {
                            modulesIndexedOf(config).getOrNull(it)?.first
                        }
                        mutate(config, onSave) { root ->
                            val array = root.ensureObject("experimental").ensureArray("modules")
                            if (rawIndex != null && rawIndex in 0 until array.length()) {
                                array.put(rawIndex, entry)
                            } else array.put(entry)
                        }
                        pop()
                    },
                )
                route.category == "limits" -> EntryForm(
                    title = "正文体积限制",
                    existing = sectionOf(config, "http_rewrite"),
                    specs = listOf(
                        FieldSpec("max_body_bytes", "正文上限（字节）", FieldKind.NUMBER, placeholder = "默认"),
                        FieldSpec("max_request_body_bytes", "请求正文上限（字节）", FieldKind.NUMBER, placeholder = "默认"),
                        FieldSpec("max_response_body_bytes", "响应正文上限（字节）", FieldKind.NUMBER, placeholder = "默认"),
                    ),
                    onCancel = { pop() },
                    onDone = { entry ->
                        // entry started as a copy of http_rewrite, so rule arrays survive.
                        mutate(config, onSave) { root ->
                            root.ensureObject("experimental").put("http_rewrite", entry)
                        }
                        pop()
                    },
                )
                route.category == "hosts" -> MitmHostsForm(
                    existing = sectionOf(config, "mitm")?.optJSONArray("hosts")?.let { array ->
                        (0 until array.length()).map { array.optString(it) }.filter { it.isNotEmpty() }
                    } ?: emptyList(),
                    onCancel = { pop() },
                    onDone = { hosts ->
                        mutate(config, onSave) { root ->
                            root.ensureObject("experimental").ensureObject("mitm")
                                .put("hosts", JSONArray().also { array -> hosts.forEach { array.put(it) } })
                        }
                        pop()
                    },
                )
                else -> {
                    val categoryKey = route.category ?: ""
                    val categoryTitle = categories.firstOrNull { it.key == categoryKey }?.title ?: categoryKey
                    EntryForm(
                        title = (if (route.index == null) "新建" else "编辑") + categoryTitle,
                        existing = route.index?.let { entriesOf(config, section, categoryKey).getOrNull(it) },
                        specs = if (kind == "rewrite") rewriteSpecs(categoryKey) else scriptSpecs(categoryKey),
                        defaults = entryDefaults(kind, categoryKey),
                        multiline = entryMultiline(kind, categoryKey),
                        headersArray = kind == "rewrite" && categoryKey == "map_local",
                        onCancel = { pop() },
                        onDone = { entry ->
                            val rawIndex = route.index?.let {
                                entriesIndexedOf(config, section, categoryKey).getOrNull(it)?.first
                            }
                            upsertEntry(config, onSave, section, categoryKey, rawIndex, entry)
                            pop()
                        },
                    )
                }
            }
        }
    }
}
