package io.nekohasekai.sfa.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SearchBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Add
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.content.Context
import java.security.MessageDigest
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import io.nekohasekai.sfa.compose.liquid.lens
import io.nekohasekai.sfa.compose.liquid.vibrancy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

// ---------- JSON helpers ----------
internal fun JSONObject.deepCopy(): JSONObject = JSONObject(toString())
internal fun JSONArray?.toObjects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
internal fun JSONObject.ensureArray(key: String): JSONArray =
    optJSONArray(key) ?: JSONArray().also { put(key, it) }
internal fun JSONObject.ensureObject(key: String): JSONObject =
    optJSONObject(key) ?: JSONObject().also { put(key, it) }
internal fun JSONObject.getPath(path: String): Any? {
    var cur: Any? = this
    for (part in path.split(".")) cur = (cur as? JSONObject)?.opt(part) ?: return null
    return cur
}
internal fun JSONObject.putPath(path: String, value: Any?) {
    if (value == null) { removePath(path); return }
    val parts = path.split(".")
    var cur = this
    for (part in parts.dropLast(1)) cur = cur.ensureObject(part)
    cur.put(parts.last(), value)
}

/**
 * Remove a dotted path without creating parent objects on the way
 * (the old remove-via-putPath materialised empty shells such as
 * "health_check": {} or "experimental": {"cache_file": {}}), and prune
 * ancestors that this removal left empty.
 */
internal fun JSONObject.removePath(path: String) {
    fun JSONObject.removeParts(parts: List<String>) {
        if (parts.size == 1) { remove(parts[0]); return }
        val child = optJSONObject(parts[0]) ?: return
        child.removeParts(parts.drop(1))
        if (child.length() == 0) remove(parts[0])
    }
    removeParts(path.split("."))
}

/** Quote a list element for display/editing when it could not survive a
 *  plain comma split (contains a comma, quote, backslash, newline, or
 *  leading/trailing space — e.g. a regex like a{1,3}). */
private fun quoteListItem(text: String): String =
    if (text.isEmpty() || text.first().isWhitespace() || text.last().isWhitespace() ||
        text.any { it == ',' || it == '\n' || it == '"' || it == '\\' }
    ) "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
    else text

internal fun valueToText(value: Any?): String = when (value) {
    null, JSONObject.NULL -> ""
    is JSONArray -> (0 until value.length()).joinToString(", ") {
        val item = value.opt(it)
        quoteListItem(if (item == null || item == JSONObject.NULL) "" else item.toString())
    }
    else -> value.toString()
}

/**
 * Split list text on commas/newlines, honouring double-quoted elements
 * (commas and spaces inside quotes are kept, \" \\ \n are unescaped)
 * and backslash-escaped commas outside quotes. Unquoted elements are
 * trimmed; quoted elements keep their exact content. Other backslash
 * sequences (regex \d, \.) pass through untouched.
 */
internal fun splitListText(text: String): List<String> {
    val items = mutableListOf<String>()
    val current = StringBuilder()
    var inQuotes = false
    var quoted = false
    fun finish() {
        val item = if (quoted) current.toString() else current.toString().trim()
        if (item.isNotEmpty() || quoted) items.add(item)
        current.clear(); quoted = false
    }
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            inQuotes && c == '\\' && i + 1 < text.length -> {
                when (val next = text[i + 1]) {
                    'n' -> current.append('\n')
                    't' -> current.append('\t')
                    else -> current.append(next)
                }
                i += 2
            }
            inQuotes && c == '"' -> { inQuotes = false; i++ }
            inQuotes -> { current.append(c); i++ }
            c == '"' && current.isBlank() -> {
                current.clear(); inQuotes = true; quoted = true; i++
            }
            c == '\\' && i + 1 < text.length && text[i + 1] in ",\"\\" -> {
                current.append(text[i + 1]); i += 2
            }
            c == ',' || c == '\n' -> { finish(); i++ }
            else -> { current.append(c); i++ }
        }
    }
    finish()
    return items
}

internal fun textToArray(text: String): JSONArray? {
    val items = splitListText(text)
    if (items.isEmpty()) return null
    return JSONArray().also { arr -> items.forEach { arr.put(it) } }
}

/** Structural JSON equality (object key order ignored, number text exact). */
internal fun jsonEquals(a: Any?, b: Any?): Boolean = when {
    a == null || a == JSONObject.NULL -> b == null || b == JSONObject.NULL
    b == null || b == JSONObject.NULL -> false
    a is JSONObject && b is JSONObject ->
        a.length() == b.length() && a.keys().asSequence().all { b.has(it) && jsonEquals(a.opt(it), b.opt(it)) }
    a is JSONArray && b is JSONArray ->
        a.length() == b.length() && (0 until a.length()).all { jsonEquals(a.opt(it), b.opt(it)) }
    a is Number && b is Number -> a.toString() == b.toString()
    else -> a == b
}

/**
 * Raw index of the [filteredIndex]-th object element matching
 * [predicate], or null. ConfigInfo lists drop non-object elements (and
 * outbounds are split into nodes/groups), so a filtered list index is
 * not a raw array index; saving by filtered index — or by first
 * matching tag — overwrites the wrong element when the raw array holds
 * non-objects or duplicate tags.
 */
internal fun JSONArray?.rawIndexOfObject(
    filteredIndex: Int, predicate: (JSONObject) -> Boolean = { true },
): Int? {
    if (this == null) return null
    var seen = -1
    for (i in 0 until length()) {
        val obj = optJSONObject(i) ?: continue
        if (predicate(obj)) {
            seen++
            if (seen == filteredIndex) return i
        }
    }
    return null
}

internal fun JSONArray.putAtRawOrAppend(rawIndex: Int?, value: JSONObject) {
    if (rawIndex != null && rawIndex in 0 until length()) put(rawIndex, value) else put(value)
}

// ---------- form field engine ----------
internal enum class FieldKind { TEXT, NUMBER, BOOL, ENUM, LIST, HEADERS }
internal data class FieldSpec(
    val key: String, val label: String, val kind: FieldKind = FieldKind.TEXT,
    val options: List<String> = emptyList(), val placeholder: String = "可选",
    // Pointer booleans (override_*): absent means "do not override", so
    // an untouched switch must not materialise an explicit false.
    val explicitBool: Boolean = false,
)

/**
 * Full-screen page scaffold with an overlay top bar. The scroll content
 * extends behind the bar and is captured as the glass backdrop, so with
 * blur on (API 33+) the bar shows the blurred content scrolling under
 * it; with blur off / unsupported / opaque style the bar is solid and
 * the layout is identical to the pre-glass version. The content top
 * reserve is the measured bar height, so GroupTitle spacing is kept.
 */
@Composable
private fun GlassTopScaffold(
    title: String,
    navigationIcon: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val backdrop = rememberGlassBackdrop(
        ThemeState.blurEnabled && ThemeState.topBarStyle == "liquid",
    )
    val density = LocalDensity.current
    var barHeight by remember { mutableStateOf(96.dp) }
    Box(Modifier.fillMaxSize().background(StashColors.background)) {
        Column(
            Modifier.fillMaxSize()
                .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(barHeight))
            content()
        }
        val topShape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)
        val topBlend = StashColors.background.copy(alpha = 0.55f)
        val topHighlight = if (backdrop != null) glassHighlight() else null
        Box(
            Modifier.fillMaxWidth()
                .then(
                    if (backdrop != null) {
                        // Liquid glass top bar: same vibrancy + blur + lens
                        // refraction + highlight as the liquid bottom bar.
                        Modifier.drawBackdrop(
                            backdrop = backdrop,
                            shape = { topShape },
                            effects = {
                                padding = maxOf(padding, 24.dp.toPx())
                                vibrancy()
                                blur(4.dp.toPx(), 4.dp.toPx())
                                lens(
                                    refractionHeight = 16.dp.toPx(),
                                    refractionAmount = 16.dp.toPx(),
                                )
                            },
                            highlight = { topHighlight!! },
                            onDrawSurface = { drawRect(topBlend) },
                        )
                    } else Modifier.background(StashColors.background)
                )
                .onSizeChanged { barHeight = with(density) { it.height.toDp() } }
                .statusBarsPadding()
                .padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 8.dp),
        ) {
            SmallTopAppBar(
                title = title, color = Color.Transparent, titleColor = StashColors.text,
                defaultWindowInsetsPadding = false,
                navigationIcon = navigationIcon,
                actions = actions,
            )
        }
    }
}

@Composable
internal fun FormScaffold(title: String, onCancel: () -> Unit, onDone: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    GlassTopScaffold(
        title = title,
        navigationIcon = { Capsule("取消") { onCancel() } },
        actions = { PrimaryButton("完成") { onDone() } },
        content = content,
    )
}

@Composable
internal fun ListScaffold(title: String, onBack: () -> Unit, onAdd: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    GlassTopScaffold(
        title = title,
        navigationIcon = { IconCapsule(MiuixIcons.Back, "返回") { onBack() } },
        actions = { if (onAdd != null) IconCapsule(MiuixIcons.Add, "添加") { onAdd() } },
        content = content,
    )
}

@Composable
internal fun FieldRows(
    specs: List<FieldSpec>, values: MutableMap<String, String>, bools: MutableMap<String, Boolean>,
    headers: MutableMap<String, MutableList<Pair<String, String>>>,
) {
    specs.forEachIndexed { index, spec ->
        if (index > 0) Hairline()
        when (spec.kind) {
            FieldKind.BOOL -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(spec.label, fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f))
                IosSwitch(bools[spec.key] == true) { bools[spec.key] = it }
            }
            FieldKind.ENUM -> {
                // Keep an existing value the option list does not know
                // (hand-written config) selectable instead of silently
                // showing 未设置 and dropping it on save.
                val current = values[spec.key].orEmpty()
                val options = listOf("") + spec.options +
                    (if (current.isNotEmpty() && current !in spec.options) listOf(current)
                    else emptyList())
                DropdownRow(
                    label = spec.label,
                    options = options.map { it.ifEmpty { "未设置" } },
                    selectedIndex = options.indexOf(values[spec.key].orEmpty()).coerceAtLeast(0),
                ) { values[spec.key] = options[it] }
            }
            FieldKind.HEADERS -> HeadersEditor(spec.label, headers.getOrPut(spec.key) { mutableStateListOf() })
            else -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(spec.label, fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(12.dp))
                BasicField(values[spec.key].orEmpty(), spec.placeholder, Modifier.weight(1.2f)) { values[spec.key] = it }
            }
        }
    }
}

@Composable
internal fun BasicField(value: String, placeholder: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    StashTextField(
        value, onChange, modifier = modifier, singleLine = true,
        label = placeholder,
    )
}

@Composable
internal fun HeadersEditor(label: String, rows: MutableList<Pair<String, String>>) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(label, fontSize = 16.sp, color = StashColors.text)
        Spacer(Modifier.height(6.dp))
        rows.forEachIndexed { index, (name, value) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicField(name, "名称", Modifier.weight(1f)) { rows[index] = it to value }
                BasicField(value, "值", Modifier.weight(1.4f)) { rows[index] = name to it }
                Text("✕", color = StashColors.red, fontSize = 15.sp,
                    modifier = Modifier.clickable { rows.removeAt(index) }.padding(6.dp))
            }
        }
        Text("＋ 添加一条", color = StashColors.blue, fontSize = 15.sp,
            modifier = Modifier.clickable { rows.add("" to "") }.padding(vertical = 6.dp))
    }
}

/**
 * Checkbox rows bound straight to the caller's observable list. The old
 * snapshot-set bridge (toMutableSet + remember(snapshot) + delegation)
 * let a tap join the group on save while the checkmark never showed:
 * the wrapper set was recreated per recomposition and its contains()
 * read a stale snapshot. Reading [checked] (a SnapshotStateList) here
 * subscribes this row to the same list the toggle mutates.
 */
@Composable
internal fun CheckRows(
    title: String, options: List<String>, checked: List<String>,
    onToggle: (String) -> Unit,
) {
    GroupTitle(title)
    StashCard {
        if (options.isEmpty()) FormRow("暂无可选项", "")
        options.forEachIndexed { index, option ->
            if (index > 0) Hairline()
            Row(Modifier.fillMaxWidth().clickable { onToggle(option) }
                .padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(option, fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (option in checked) Text("✓", color = StashColors.blue, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ---------- reference selectors (outbound / detour / rule_set / …) ----------
/** One selectable reference target from the current config. */
internal data class RefOption(val tag: String, val group: String, val description: String = "")

/** Reference options available to rule-condition editors. */
internal data class CondRefOptions(
    val ruleSets: List<RefOption> = emptyList(),
    val outbounds: List<RefOption> = emptyList(),
    val inbounds: List<RefOption> = emptyList(),
)

internal fun outboundSelectorOptions(config: ConfigInfo, includeBlock: Boolean = false): List<RefOption> =
    config.groups.map { RefOption(it.optString("tag"), "策略组", it.optString("type")) } +
        config.nodes.map {
            RefOption(it.optString("tag"), "节点",
                listOf(it.optString("type"), it.optString("server"))
                    .filter { part -> part.isNotEmpty() }.joinToString(" · "))
        } +
        listOf(RefOption("direct", "内置", "直连")) +
        (if (includeBlock) listOf(RefOption("block", "内置", "拦截")) else emptyList())

internal fun ruleSetSelectorOptions(config: ConfigInfo): List<RefOption> {
    // Read route.rule_set straight from the root (the parsed list can be
    // stale while a reload is in flight) and include rule-sets that
    // enabled modules contribute, which rules may also reference.
    val own = config.root.optJSONObject("route")?.optJSONArray("rule_set").toObjects()
        .ifEmpty { config.ruleSets }
    val fromModules = config.root.optJSONObject("experimental")?.optJSONArray("modules")
        .toObjects().filter { it.optBoolean("enabled") }.flatMap { module ->
            val content = runCatching { JSONObject(module.optString("content")) }.getOrNull()
            content?.optJSONObject("route")?.optJSONArray("rule_set").toObjects()
                .map { it to module.optString("name") }
        }
    return own.map {
        RefOption(it.optString("tag"), "规则集",
            listOf(it.optString("type"), it.optString("url").ifEmpty { it.optString("path") })
                .filter { part -> part.isNotEmpty() }.joinToString(" · "))
    } + fromModules.map { (set, moduleName) ->
        RefOption(set.optString("tag"), "模块规则集",
            listOf(set.optString("type"), moduleName)
                .filter { part -> part.isNotEmpty() }.joinToString(" · "))
    }
}

internal fun inboundSelectorOptions(config: ConfigInfo): List<RefOption> =
    config.root.optJSONArray("inbounds").toObjects().map {
        RefOption(it.optString("tag"), "入站",
            listOf(it.optString("type"), it.optString("listen"))
                .filter { part -> part.isNotEmpty() }.joinToString(" · "))
    }

internal fun dnsServerSelectorOptions(config: ConfigInfo): List<RefOption> =
    config.dnsServers.map {
        RefOption(it.optString("tag"), "DNS 服务器",
            listOf(it.optString("type"), it.optString("server"))
                .filter { part -> part.isNotEmpty() }.joinToString(" · "))
    }

/** Options plus any already-referenced tags missing from the config,
 *  so an old reference stays visible/checked instead of being dropped. */
private fun withLegacyRefs(options: List<RefOption>, referenced: Collection<String>): List<RefOption> {
    val known = options.map { it.tag }.toSet()
    val legacy = referenced.filter { it.isNotEmpty() && it !in known }.distinct()
        .map { RefOption(it, "已有引用（配置中不存在）", "保留原引用，取消选择才会移除") }
    return (options.filter { it.tag.isNotEmpty() }.distinctBy { it.tag } + legacy)
}

/**
 * Single-reference row (outbound target, detour, default, DNS server):
 * opens the existing full-screen picker; the saved value is the tag
 * string, "" when 未设置. A referenced tag missing from the config is
 * shown and remains selectable.
 */
@Composable
internal fun SingleRefRow(
    label: String, value: String, options: List<RefOption>,
    allowEmpty: Boolean = true, emptyLabel: String = "未设置",
    onChange: (String) -> Unit,
) {
    var showPicker by remember { mutableStateOf(false) }
    FormRow(label, value.ifEmpty { emptyLabel }, valueColor = StashColors.blue, menu = true) {
        showPicker = true
    }
    if (showPicker) {
        val refs = withLegacyRefs(options, listOf(value))
        val pickerOptions = (if (allowEmpty) listOf(RefOption("", emptyLabel)) else emptyList()) + refs
        FullScreenPicker(
            title = label,
            options = pickerOptions.map { it.tag.ifEmpty { emptyLabel } },
            descriptions = pickerOptions.map { it.description },
            groups = pickerOptions.map { it.group },
            selectedIndex = pickerOptions.indexOfFirst { it.tag == value }.coerceAtLeast(0),
            onDismiss = { showPicker = false },
            onSelect = { index ->
                showPicker = false
                onChange(pickerOptions[index].tag)
            },
        )
    }
}

/**
 * Multi-reference row (rule_set / inbound conditions): opens a
 * full-screen multi-select page in the same style as FullScreenPicker
 * (search, grouped cards, blue checkmarks, 完成 to confirm, back to
 * discard). Already-referenced tags missing from the config appear
 * checked under 已有引用 and survive unless explicitly unchecked.
 */
@Composable
internal fun MultiRefRow(
    label: String, selected: List<String>, options: List<RefOption>,
    onChange: (List<String>) -> Unit,
) {
    var showPicker by remember { mutableStateOf(false) }
    FormRow(label, if (selected.isEmpty()) "未选择" else selected.joinToString(", "),
        valueColor = StashColors.blue, menu = true) { showPicker = true }
    if (showPicker) {
        FullScreenMultiPicker(
            title = label,
            options = withLegacyRefs(options, selected),
            initialChecked = selected.toSet(),
            onDismiss = { showPicker = false },
            onConfirm = { checked ->
                showPicker = false
                // Keep the picker's option order for stable output.
                val ordered = withLegacyRefs(options, selected)
                    .map { it.tag }.filter { it in checked }
                onChange(ordered + checked.filter { it !in ordered })
            },
        )
    }
}

@Composable
private fun FullScreenMultiPicker(
    title: String, options: List<RefOption>, initialChecked: Set<String>,
    onDismiss: () -> Unit, onConfirm: (Set<String>) -> Unit,
) {
    val checked = remember { mutableStateListOf<String>().also { it.addAll(initialChecked) } }
    var query by remember { mutableStateOf("") }
    val visible = options.filter {
        query.isBlank() || it.tag.contains(query, ignoreCase = true) ||
            it.description.contains(query, ignoreCase = true) ||
            it.group.contains(query, ignoreCase = true)
    }
    val grouped = LinkedHashMap<String, MutableList<RefOption>>()
    visible.forEach { grouped.getOrPut(it.group) { mutableListOf() }.add(it) }
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(StashColors.background)) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    .padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 16.dp),
            ) {
                Box(Modifier.fillMaxWidth()) {
                    IconCapsule(MiuixIcons.Back, "返回") { onDismiss() }
                    Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        color = StashColors.text, modifier = Modifier.align(Alignment.Center))
                    Box(Modifier.align(Alignment.CenterEnd)) {
                        Capsule("完成") { onConfirm(checked.toSet()) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                SearchBar(
                    inputField = {
                        InputField(
                            query = query, onQueryChange = { query = it },
                            onSearch = {}, expanded = false, onExpandedChange = {},
                            label = "搜索",
                        )
                    },
                    onExpandedChange = {}, expanded = false,
                ) {}
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    if (visible.isEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        StashCard {
                            FormRow(
                                if (options.isEmpty()) "配置里暂无可选项" else "无匹配结果", "")
                        }
                    }
                    grouped.forEach { (group, items) ->
                        if (group.isNotEmpty()) GroupTitle(group)
                        else Spacer(Modifier.height(12.dp))
                        StashCard {
                            items.forEachIndexed { position, option ->
                                if (position > 0) Hairline()
                                Row(
                                    Modifier.fillMaxWidth().clickable {
                                        if (option.tag in checked) checked.remove(option.tag)
                                        else checked.add(option.tag)
                                    }.padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(option.tag, fontSize = 16.sp,
                                            color = StashColors.text,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (option.description.isNotEmpty()) {
                                            Text(option.description, fontSize = 13.sp,
                                                color = StashColors.secondary,
                                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    if (option.tag in checked) {
                                        Text("✓", color = StashColors.blue, fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                    GroupNote("已选 ${checked.size} 项，点「完成」保存，返回不修改。")
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

internal fun loadFields(obj: JSONObject, specs: List<FieldSpec>,
    values: MutableMap<String, String>, bools: MutableMap<String, Boolean>,
    headers: MutableMap<String, MutableList<Pair<String, String>>>) {
    specs.forEach { spec ->
        when (spec.kind) {
            FieldKind.BOOL -> {
                val value = obj.getPath(spec.key)
                if (spec.explicitBool && value !is Boolean) bools.remove(spec.key)
                else bools[spec.key] = value == true
            }
            FieldKind.HEADERS -> {
                val rows = mutableStateListOf<Pair<String, String>>()
                (obj.getPath(spec.key) as? JSONObject)?.let { map ->
                    map.keys().forEach { name ->
                        val v = map.opt(name)
                        if (v is JSONArray) (0 until v.length()).forEach { rows.add(name to v.optString(it)) }
                        else rows.add(name to (v?.toString() ?: ""))
                    }
                }
                headers[spec.key] = rows
            }
            else -> values[spec.key] = valueToText(obj.getPath(spec.key))
        }
    }
}

/** Parse a number keeping full precision: Int, then Long, then
 *  BigDecimal (never Double, which silently rounded large values and
 *  accepted NaN/Infinity). Returns null for non-numeric text. */
internal fun parseNumberText(text: String): Number? {
    text.toIntOrNull()?.let { return it }
    text.toLongOrNull()?.let { return it }
    val decimal = runCatching { BigDecimal(text) }.getOrNull() ?: return null
    // Normalise integral decimals (1e3, 5.0) back to Long when they fit.
    return runCatching { decimal.longValueExact() }.getOrNull() ?: decimal
}

/** Regex-valued fields: leading/trailing spaces are part of the pattern. */
internal fun isRegexFieldKey(key: String): Boolean {
    val leaf = key.substringAfterLast(".")
    return leaf.contains("regex") || leaf in setOf("include", "exclude", "pattern")
}

/**
 * Merge form values into [obj] (which starts as a deep copy of the
 * existing entry, so fields the form does not show survive). Rules:
 * - a field whose text is unchanged from the loaded value is not
 *   rewritten at all, so object/array/number forms the text field
 *   cannot represent (domain_resolver object, socks version number,
 *   large integers) round-trip exactly;
 * - blank removes the key and prunes empty parents — no empty shells;
 * - an explicit false is written when the key existed before or its
 *   parent object exists with other content (health_check can really
 *   be switched off); a never-set false writes nothing;
 * - invalid numbers keep the original value and say so, instead of
 *   deleting the field.
 * Non-bool fields apply first so sibling fields create the parent
 * object before the explicit-false decision.
 */
internal fun applyFields(obj: JSONObject, specs: List<FieldSpec>,
    values: Map<String, String>, bools: Map<String, Boolean>,
    headers: Map<String, List<Pair<String, String>>>) {
    val originalText = specs.associate { it.key to valueToText(obj.getPath(it.key)) }
    val originalExists = specs.associate {
        val value = obj.getPath(it.key)
        it.key to (value != null && value != JSONObject.NULL)
    }
    val originalValue = specs.associate { it.key to obj.getPath(it.key) }
    val ordered = specs.filter { it.kind != FieldKind.BOOL } +
        specs.filter { it.kind == FieldKind.BOOL }
    ordered.forEach { spec ->
        val existed = originalExists[spec.key] == true
        when (spec.kind) {
            FieldKind.BOOL -> {
                if (spec.explicitBool && spec.key !in bools) {
                    // Untouched pointer boolean: keep the original
                    // (absent stays absent, explicit stays explicit).
                } else if (bools[spec.key] == true) obj.putPath(spec.key, true)
                else {
                    val parentPath = spec.key.substringBeforeLast(".", "")
                    val parent = if (parentPath.isEmpty()) null
                        else obj.getPath(parentPath) as? JSONObject
                    if (existed || (parent != null && parent.length() > 0)) {
                        obj.putPath(spec.key, false)
                    } else obj.removePath(spec.key)
                }
            }
            FieldKind.HEADERS -> {
                val rows = headers[spec.key].orEmpty().filter { it.first.isNotBlank() }
                if (rows.isEmpty()) {
                    // A non-object headers value the editor cannot show
                    // is preserved, not deleted for looking empty.
                    if (!existed || originalValue[spec.key] is JSONObject) {
                        obj.removePath(spec.key)
                    }
                } else {
                    val map = JSONObject()
                    rows.groupBy { it.first.trim() }.forEach { (name, list) ->
                        if (list.size == 1) map.put(name, list[0].second)
                        else map.put(name, JSONArray().also { arr -> list.forEach { arr.put(it.second) } })
                    }
                    if (!jsonEquals(map, originalValue[spec.key])) obj.putPath(spec.key, map)
                }
            }
            FieldKind.LIST -> {
                val text = values[spec.key].orEmpty()
                if (existed && text == originalText[spec.key]) {
                    // Untouched: keep scalar/array/element types as-is.
                } else {
                    val items = splitListText(text)
                    when {
                        items.isEmpty() -> obj.removePath(spec.key)
                        // A scalar stays a scalar (transport.host string).
                        originalValue[spec.key] is String && items.size == 1 ->
                            obj.putPath(spec.key, items[0])
                        else -> obj.putPath(spec.key,
                            JSONArray().also { arr -> items.forEach { arr.put(it) } })
                    }
                }
            }
            FieldKind.NUMBER -> {
                val text = values[spec.key].orEmpty().trim()
                when {
                    text.isEmpty() -> obj.removePath(spec.key)
                    existed && text == originalText[spec.key] -> Unit
                    else -> {
                        val number = parseNumberText(text)
                        if (number != null) obj.putPath(spec.key, number)
                        else Snack.show(
                            if (existed) "「${spec.label}」不是有效数字，已保留原值"
                            else "「${spec.label}」不是有效数字，未写入")
                    }
                }
            }
            else -> {
                val raw = values[spec.key].orEmpty()
                val text = if (isRegexFieldKey(spec.key)) raw else raw.trim()
                when {
                    text.isEmpty() -> obj.removePath(spec.key)
                    existed && text == originalText[spec.key] -> Unit
                    else -> {
                        // Keep the original scalar type when the new
                        // text still parses as that type (socks
                        // version 5 stays a number, not "5").
                        val original = originalValue[spec.key]
                        val number = if (original is Number) parseNumberText(text) else null
                        when {
                            number != null -> obj.putPath(spec.key, number)
                            original is Boolean && text in setOf("true", "false") ->
                                obj.putPath(spec.key, text == "true")
                            else -> obj.putPath(spec.key, text)
                        }
                    }
                }
            }
        }
    }
}

// ---------- picker metadata (group / Chinese label / description) ----------
/** key -> (group, Chinese label, description) for rule condition types. */
internal val conditionMeta: Map<String, Triple<String, String, String>> = mapOf(
    "domain" to Triple("域名", "域名", "domain · 精确匹配完整域名"),
    "domain_suffix" to Triple("域名", "域名后缀", "domain_suffix · 匹配域名及其子域名"),
    "domain_keyword" to Triple("域名", "域名关键词", "domain_keyword · 域名包含关键词"),
    "domain_regex" to Triple("域名", "域名正则", "domain_regex · 正则匹配域名"),
    "query_type" to Triple("域名", "查询类型", "query_type · DNS 查询类型，如 A / AAAA"),
    "ip_cidr" to Triple("IP 与端口", "目标 IP 段", "ip_cidr · 目标 IP 属于该网段"),
    "source_ip_cidr" to Triple("IP 与端口", "来源 IP 段", "source_ip_cidr · 来源 IP 属于该网段"),
    "ip_is_private" to Triple("IP 与端口", "目标为私有 IP", "ip_is_private · 目标是局域网地址"),
    "source_ip_is_private" to Triple("IP 与端口", "来源为私有 IP", "source_ip_is_private · 来源是局域网地址"),
    "ip_version" to Triple("IP 与端口", "IP 版本", "ip_version · 4 或 6"),
    "port" to Triple("IP 与端口", "目标端口", "port · 目标端口号"),
    "port_range" to Triple("IP 与端口", "目标端口范围", "port_range · 如 1000:2000"),
    "source_port" to Triple("IP 与端口", "来源端口", "source_port · 来源端口号"),
    "source_port_range" to Triple("IP 与端口", "来源端口范围", "source_port_range · 如 1000:2000"),
    "inbound" to Triple("入站与协议", "入站", "inbound · 入站标签，如 tun-in / mixed-in"),
    "network" to Triple("入站与协议", "网络协议", "network · tcp / udp / icmp"),
    "protocol" to Triple("入站与协议", "探测协议", "protocol · 嗅探出的 tls / http / quic"),
    "client" to Triple("入站与协议", "客户端", "client · 探测到的客户端类型"),
    "auth_user" to Triple("入站与协议", "认证用户", "auth_user · 入站认证用户名"),
    "package_name" to Triple("应用", "应用包名", "package_name · Android 应用包名"),
    "package_name_regex" to Triple("应用", "包名正则", "package_name_regex · 正则匹配包名"),
    "clash_mode" to Triple("网络", "Clash 模式", "clash_mode · Rule / Global / Direct"),
    "network_type" to Triple("网络", "网络类型", "network_type · wifi / cellular / ethernet"),
    "network_is_expensive" to Triple("网络", "计费网络", "network_is_expensive · 当前网络计费"),
    "wifi_ssid" to Triple("网络", "Wi-Fi 名称", "wifi_ssid · 当前 Wi-Fi 的 SSID"),
    "wifi_bssid" to Triple("网络", "Wi-Fi BSSID", "wifi_bssid · 当前 Wi-Fi 的 BSSID"),
    "preferred_by" to Triple("网络", "优先出站", "preferred_by · 该出站被优先选择时"),
    "rule_set" to Triple("规则集与组合", "规则集", "rule_set · 命中指定规则集"),
    "logical" to Triple("规则集与组合", "逻辑组合", "logical · and / or 组合多个条件"),
    "none" to Triple("规则集与组合", "无条件", "无条件 · 匹配全部流量"),
)

internal val protocolMeta: Map<String, String> = mapOf(
    "shadowsocks" to "Shadowsocks · 经典加密代理",
    "snell" to "Snell · Surge 系协议",
    "socks" to "SOCKS · SOCKS5 代理",
    "http" to "HTTP · HTTP 代理",
    "vmess" to "VMess · V2Ray 协议",
    "vless" to "VLESS · Xray 轻量协议",
    "trojan" to "Trojan · TLS 伪装协议",
    "hysteria" to "Hysteria · UDP 加速协议",
    "hysteria2" to "Hysteria2 · UDP 加速协议二代",
    "tuic" to "TUIC · 基于 QUIC 的协议",
    "anytls" to "AnyTLS · TLS 隧道协议",
    "shadowtls" to "ShadowTLS · TLS 伪装握手",
    "naive" to "NaiveProxy · Chromium 网络栈",
    "ssh" to "SSH · SSH 隧道",
    "cns" to "CNS · 弱 XOR 混淆（非加密）",
    "tor" to "Tor · 洋葱路由",
)

internal val actionMeta: Map<String, Pair<String, String>> = mapOf(
    "route" to ("路由" to "route · 转发到目标出站"),
    "reject" to ("拒绝" to "reject · 拒绝连接"),
    "sniff" to ("嗅探" to "sniff · 探测协议与域名"),
    "hijack-dns" to ("劫持 DNS" to "hijack-dns · 接管 DNS 查询"),
    "resolve" to ("解析" to "resolve · 先解析域名再匹配"),
    "predefined" to ("预定义响应" to "predefined · 返回预设 DNS 响应"),
    "route-options" to ("路由选项" to "route-options · 只设置 DNS 路由选项"),
)

// ---------- node form (16 protocols) ----------
internal val nodeProtocols = listOf(
    "shadowsocks", "snell", "socks", "http", "vmess", "vless", "trojan",
    "hysteria", "hysteria2", "tuic", "anytls", "shadowtls", "naive", "ssh", "cns", "tor",
)
private val tlsRequired = setOf("trojan", "hysteria", "hysteria2", "tuic", "anytls", "shadowtls", "naive")
private val tlsCapable = tlsRequired + setOf("vmess", "vless", "http")
private val transportCapable = setOf("vmess", "vless", "trojan")

/** network == tcp only (string or single-element array). */
private fun isTcpOnlyNetwork(value: Any?): Boolean = when (value) {
    "tcp" -> true
    is JSONArray -> value.length() == 1 && value.optString(0) == "tcp"
    else -> false
}

internal fun protocolFields(type: String): List<FieldSpec> = when (type) {
    "shadowsocks" -> listOf(
        FieldSpec("method", "加密方式", FieldKind.ENUM, listOf("2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305", "aes-128-gcm", "aes-256-gcm", "chacha20-ietf-poly1305", "none")),
        FieldSpec("password", "密码"), FieldSpec("plugin", "插件"), FieldSpec("plugin_opts", "插件选项"),
        FieldSpec("udp_forward", "UDP 转发", FieldKind.BOOL),
        FieldSpec("udp_over_tcp", "UDP over TCP", FieldKind.BOOL))
    "snell" -> listOf(
        FieldSpec("version", "版本", FieldKind.NUMBER), FieldSpec("psk", "PSK"), FieldSpec("userkey", "UserKey"),
        FieldSpec("reuse", "连接复用", FieldKind.BOOL),
        FieldSpec("obfs_mode", "混淆", FieldKind.ENUM, listOf("http", "tls")), FieldSpec("obfs_host", "混淆 Host"))
    "socks" -> listOf(
        FieldSpec("version", "版本", FieldKind.ENUM, listOf("4", "4a", "5")),
        FieldSpec("username", "用户名"), FieldSpec("password", "密码"),
        FieldSpec("udp_forward", "UDP 转发", FieldKind.BOOL),
        FieldSpec("udp_over_tcp", "UDP over TCP", FieldKind.BOOL))
    "http" -> listOf(
        FieldSpec("username", "用户名"), FieldSpec("password", "密码"), FieldSpec("path", "路径"),
        FieldSpec("version", "HTTP 版本", FieldKind.ENUM, listOf("1", "2", "3")),
        FieldSpec("headers", "Headers", FieldKind.HEADERS))
    "vmess" -> listOf(
        FieldSpec("uuid", "UUID"), FieldSpec("security", "加密", FieldKind.ENUM, listOf("auto", "none", "zero", "aes-128-gcm", "chacha20-poly1305")),
        FieldSpec("alter_id", "AlterId", FieldKind.NUMBER), FieldSpec("packet_encoding", "包编码", FieldKind.ENUM, listOf("packetaddr", "xudp")),
        FieldSpec("global_padding", "全局填充", FieldKind.BOOL), FieldSpec("authenticated_length", "认证长度", FieldKind.BOOL),
        FieldSpec("udp_forward", "UDP 转发", FieldKind.BOOL))
    "vless" -> listOf(
        FieldSpec("uuid", "UUID"), FieldSpec("flow", "Flow", FieldKind.ENUM, listOf("xtls-rprx-vision")),
        FieldSpec("packet_encoding", "包编码", FieldKind.ENUM, listOf("packetaddr", "xudp")),
        FieldSpec("udp_forward", "UDP 转发", FieldKind.BOOL))
    "trojan" -> listOf(FieldSpec("password", "密码"), FieldSpec("udp_forward", "UDP 转发", FieldKind.BOOL))
    "hysteria" -> listOf(
        FieldSpec("auth_str", "认证字符串"),
        FieldSpec("up_mbps", "上行 Mbps", FieldKind.NUMBER), FieldSpec("down_mbps", "下行 Mbps", FieldKind.NUMBER),
        FieldSpec("obfs", "混淆密码"), FieldSpec("udp_forward", "UDP 转发", FieldKind.BOOL))
    "hysteria2" -> listOf(
        FieldSpec("password", "密码"), FieldSpec("up_mbps", "上行 Mbps", FieldKind.NUMBER),
        FieldSpec("down_mbps", "下行 Mbps", FieldKind.NUMBER),
        FieldSpec("obfs.type", "混淆类型", FieldKind.ENUM, listOf("salamander", "gecko")), FieldSpec("obfs.password", "混淆密码"),
        FieldSpec("udp_forward", "UDP 转发", FieldKind.BOOL))
    "tuic" -> listOf(
        FieldSpec("uuid", "UUID"), FieldSpec("password", "密码"),
        FieldSpec("congestion_control", "拥塞控制", FieldKind.ENUM, listOf("cubic", "new_reno", "bbr")),
        FieldSpec("udp_relay_mode", "UDP 中继", FieldKind.ENUM, listOf("native", "quic")),
        FieldSpec("zero_rtt_handshake", "0-RTT", FieldKind.BOOL), FieldSpec("heartbeat", "心跳"),
        FieldSpec("udp_forward", "UDP 转发", FieldKind.BOOL))
    "anytls" -> listOf(
        FieldSpec("password", "密码"), FieldSpec("idle_session_check_interval", "空闲检查间隔"),
        FieldSpec("idle_session_timeout", "空闲超时"), FieldSpec("min_idle_session", "最小空闲会话", FieldKind.NUMBER),
        FieldSpec("disable_reuse", "禁用复用", FieldKind.BOOL), FieldSpec("client_metadata", "客户端标识"))
    "shadowtls" -> listOf(
        FieldSpec("version", "版本", FieldKind.ENUM, listOf("1", "2", "3")), FieldSpec("password", "密码"))
    "naive" -> listOf(
        FieldSpec("username", "用户名"), FieldSpec("password", "密码"),
        FieldSpec("extra_headers", "额外 Headers", FieldKind.HEADERS),
        FieldSpec("insecure_concurrency", "不安全并发", FieldKind.NUMBER),
        FieldSpec("quic", "QUIC", FieldKind.BOOL),
        FieldSpec("quic_congestion_control", "QUIC 拥塞控制", FieldKind.ENUM, listOf("bbr", "bbr2", "cubic", "reno")))
    "ssh" -> listOf(
        FieldSpec("user", "用户"), FieldSpec("password", "密码"), FieldSpec("private_key", "私钥"),
        FieldSpec("private_key_passphrase", "私钥口令"), FieldSpec("host_key", "Host Key", FieldKind.LIST),
        FieldSpec("client_version", "客户端版本"))
    "cns" -> listOf(
        FieldSpec("key", "Key（目标地址头名）"), FieldSpec("password", "密码（XOR）"),
        FieldSpec("flag", "UDP 标记"), FieldSpec("udp_forward", "UDP 转发", FieldKind.BOOL),
        FieldSpec("headers", "Headers", FieldKind.HEADERS))
    "tor" -> listOf(FieldSpec("executable_path", "可执行文件路径"), FieldSpec("extra_args", "额外参数", FieldKind.LIST))
    // Unknown protocol: no form fields. The form treats it as read-only
    // and preserves the entry verbatim instead of rebuilding it as tor.
    else -> emptyList()
}

private fun tlsFields(type: String): List<FieldSpec> = buildList {
    add(FieldSpec("tls.server_name", "SNI"))
    add(FieldSpec("tls.insecure", "跳过证书验证", FieldKind.BOOL))
    add(FieldSpec("tls.alpn", "ALPN", FieldKind.LIST))
    if (type !in setOf("hysteria", "hysteria2", "tuic", "naive")) {
        add(FieldSpec("tls.utls.fingerprint", "uTLS 指纹", FieldKind.ENUM,
            listOf("chrome", "firefox", "edge", "safari", "360", "qq", "ios", "android", "random", "randomized")))
    }
    if (type == "vless") {
        add(FieldSpec("tls.reality.enabled", "Reality", FieldKind.BOOL))
        add(FieldSpec("tls.reality.public_key", "Reality 公钥"))
        add(FieldSpec("tls.reality.short_id", "Reality ShortId"))
    }
}

/** Transports with a Host concept shown as its own row. grpc/quic have
 *  none, and protocols without transport support show no transport
 *  section at all. */
internal val hostTransportTypes = setOf("ws", "http", "httpupgrade", "xhttp")

/**
 * Transport fields per kernel V2Ray transport type: only fields the
 * selected type supports are shown. Host is its own row: for
 * ws/httpupgrade/xhttp it saves into headers.Host (the Host entry is
 * pulled out of the Headers editor, other headers are added manually
 * there); http is the exception — its kernel host field is a separate
 * list and is edited as such.
 */
private fun transportFields(transportType: String = ""): List<FieldSpec> = buildList {
    add(FieldSpec("transport.type", "传输类型", FieldKind.ENUM,
        listOf("ws", "grpc", "http", "httpupgrade", "quic", "xhttp")))
    when (transportType) {
        "grpc" -> add(FieldSpec("transport.service_name", "gRPC 服务名"))
        "quic" -> Unit
        "http" -> {
            add(FieldSpec("transport.host", "Host", FieldKind.LIST,
                placeholder = "如 example.com，多个逗号分隔"))
            add(FieldSpec("transport.path", "路径"))
            add(FieldSpec("transport.headers", "Headers", FieldKind.HEADERS))
        }
        "ws", "httpupgrade", "xhttp" -> {
            add(FieldSpec("transport.host_ui", "Host", placeholder = "如 example.com"))
            add(FieldSpec("transport.path", "路径"))
            add(FieldSpec("transport.headers", "Headers", FieldKind.HEADERS))
        }
        // No type picked yet: show nothing type-specific.
        else -> Unit
    }
}

/**
 * Pull the Host value out of the loaded form state into the dedicated
 * Host row: headers.Host/host leaves the Headers editor, and a legacy
 * transport.host (string or list) on non-http transports becomes the
 * row value. http keeps its kernel host list untouched.
 */
internal fun extractTransportHost(
    base: JSONObject,
    values: MutableMap<String, String>,
    headers: MutableMap<String, MutableList<Pair<String, String>>>,
) {
    val transport = base.optJSONObject("transport") ?: return
    if (transport.optString("type") == "http") return
    val rows = headers["transport.headers"]
    val fromHeaders = rows?.firstOrNull { it.first.equals("host", ignoreCase = true) }?.second
    rows?.removeAll { it.first.equals("host", ignoreCase = true) }
    val legacy = when (val host = transport.opt("host")) {
        is String -> host
        is JSONArray -> host.optString(0)
        else -> ""
    }
    values["transport.host_ui"] = fromHeaders?.takeIf { it.isNotBlank() } ?: legacy
}

/**
 * Write the dedicated Host row back: ws/httpupgrade/xhttp store it as
 * headers.Host and drop any legacy transport.host; http/grpc/quic are
 * left to their own fields (http host list, no Host row otherwise).
 */
internal fun applyTransportHost(node: JSONObject, transportType: String, host: String) {
    if (transportType !in setOf("ws", "httpupgrade", "xhttp")) return
    val transport = node.optJSONObject("transport") ?: return
    transport.remove("host")
    val trimmed = host.trim()
    val hdrs = transport.optJSONObject("headers") ?: JSONObject()
    hdrs.remove("host")
    if (trimmed.isEmpty()) {
        hdrs.remove("Host")
    } else {
        hdrs.put("Host", trimmed)
    }
    if (hdrs.length() == 0) transport.remove("headers") else transport.put("headers", hdrs)
}

/** Union of every transport type's fields, for load/apply only. */
private fun allTransportFields(): List<FieldSpec> =
    listOf("ws", "grpc", "http", "httpupgrade", "quic", "xhttp")
        .flatMap { transportFields(it) }.distinctBy { it.key }

// ---------- rename / group-membership synchronisation ----------
internal val groupOutboundTypes = setOf("selector", "urltest", "loadbalance")

/** Replace [oldTag] with [newTag] in a string-or-array reference value. */
private fun renamedRef(value: Any?, oldTag: String, newTag: String): Any? = when (value) {
    oldTag -> newTag
    is JSONArray -> if ((0 until value.length()).any { value.optString(it) == oldTag }) {
        JSONArray().also { arr ->
            for (i in 0 until value.length()) {
                val item = value.opt(i)
                arr.put(if (item == oldTag) newTag else item)
            }
        }
    } else value
    else -> value
}

/** Rewrite rule references (outbound / preferred_by / rule_set) in a
 *  rule tree, recursing into logical sub-rules. Returns true if changed. */
private fun renameInRule(rule: JSONObject, oldTag: String, newTag: String, kind: String): Boolean {
    var changed = false
    val keys = when (kind) {
        "ruleset" -> listOf("rule_set")
        else -> listOf("outbound", "preferred_by")
    }
    keys.forEach { key ->
        if (rule.has(key)) {
            val renamed = renamedRef(rule.opt(key), oldTag, newTag)
            if (!jsonEquals(renamed, rule.opt(key))) { rule.put(key, renamed); changed = true }
        }
    }
    rule.optJSONArray("rules")?.toObjects()?.forEach {
        if (renameInRule(it, oldTag, newTag, kind)) changed = true
    }
    return changed
}

/**
 * After a node/group/provider/rule-set is renamed in [root], update
 * every reference to the old tag: group members and defaults, detour
 * fields, route.final, rule outbound/preferred_by/rule_set (including
 * locally disabled rules and their remarks). When several entries
 * share the old tag the references are ambiguous, so nothing is
 * rewritten and false is returned for the caller to warn about.
 * [kind] is "outbound" (node/group), "provider", or "ruleset".
 */
internal fun renameReferences(
    context: Context?, root: JSONObject, oldTag: String, newTag: String, kind: String,
): Boolean {
    if (oldTag.isEmpty() || oldTag == newTag) return true
    val outbounds = root.optJSONArray("outbounds").toObjects()
    val duplicates = when (kind) {
        "provider" -> root.optJSONArray("providers").toObjects().count { it.optString("tag") == oldTag }
        "ruleset" -> root.optJSONObject("route")?.optJSONArray("rule_set").toObjects()
            .count { it.optString("tag") == oldTag }
        else -> outbounds.count { it.optString("tag") == oldTag }
    }
    // The renamed entry is already replaced in root, so any
    // remaining old tag belongs to a different entry: ambiguous.
    if (duplicates > 0) return false
    val groups = outbounds.filter { it.optString("type") in groupOutboundTypes }
    when (kind) {
        "provider" -> groups.forEach { group ->
            if (group.has("providers")) {
                group.put("providers", renamedRef(group.opt("providers"), oldTag, newTag))
            }
        }
        "outbound" -> {
            groups.forEach { group ->
                if (group.has("outbounds")) {
                    group.put("outbounds", renamedRef(group.opt("outbounds"), oldTag, newTag))
                }
                if (group.optString("default") == oldTag) group.put("default", newTag)
            }
            outbounds.forEach { outbound ->
                listOf("detour", "handshake_detour").forEach { key ->
                    if (outbound.optString(key) == oldTag) outbound.put(key, newTag)
                }
            }
            root.optJSONArray("endpoints").toObjects().forEach {
                if (it.optString("detour") == oldTag) it.put("detour", newTag)
            }
            root.optJSONObject("dns")?.optJSONArray("servers").toObjects().forEach {
                if (it.optString("detour") == oldTag) it.put("detour", newTag)
            }
            root.optJSONArray("providers").toObjects().forEach { provider ->
                if (provider.optString("download_detour") == oldTag) {
                    provider.put("download_detour", newTag)
                }
                provider.optJSONObject("override_dialer")?.let { dialer ->
                    if (dialer.optString("detour") == oldTag) dialer.put("detour", newTag)
                }
            }
            root.optJSONObject("route")?.let { route ->
                if (route.optString("final") == oldTag) route.put("final", newTag)
                route.optJSONArray("rule_set").toObjects().forEach {
                    if (it.optString("download_detour") == oldTag) it.put("download_detour", newTag)
                }
            }
        }
    }
    if (kind == "outbound" || kind == "ruleset") {
        val ruleArrays = listOf(
            "route" to root.optJSONObject("route")?.optJSONArray("rules"),
            "dns" to root.optJSONObject("dns")?.optJSONArray("rules"),
        )
        ruleArrays.forEach { (ruleKind, array) ->
            array.toObjects().forEach { rule ->
                val before = rule.deepCopy()
                if (renameInRule(rule, oldTag, newTag, kind) && context != null) {
                    // Remarks are keyed by rule content hash; move the
                    // remark to the renamed rule instead of orphaning it.
                    val remark = RuleMetaStore.remark(context, ruleKind, before)
                    if (remark.isNotEmpty()) {
                        RuleMetaStore.saveRemark(context, ruleKind, rule, remark)
                        RuleMetaStore.saveRemark(context, ruleKind, before, "")
                    }
                }
            }
            if (context != null) {
                val disabled = RuleMetaStore.disabled(context, ruleKind)
                var changed = false
                disabled.forEach {
                    if (renameInRule(it.rule, oldTag, newTag, kind)) changed = true
                }
                if (changed) RuleMetaStore.saveDisabled(context, ruleKind, disabled)
            }
        }
    }
    return true
}

/**
 * Apply join-group checkboxes for [tag] under member key [memberKey]
 * ("outbounds" for nodes/groups, "providers" for providers). Only
 * groups whose membership actually changes are rewritten, member
 * order is preserved, and no empty outbounds: [] is materialised on
 * pure-provider groups (or providers: [] anywhere).
 */
internal fun syncGroupMembership(
    root: JSONObject, tag: String, joined: Set<String>, memberKey: String,
) {
    if (tag.isEmpty()) return
    root.optJSONArray("outbounds").toObjects()
        .filter { it.optString("type") in groupOutboundTypes }
        .forEach { group ->
            val array = group.optJSONArray(memberKey)
            val current: List<Any?> = if (array == null) emptyList()
                else (0 until array.length()).map { array.opt(it) }
            val isMember = current.any { it == tag }
            val shouldJoin = group.optString("tag") in joined
            val updated: List<Any?> = when {
                shouldJoin && !isMember -> current + tag
                !shouldJoin && isMember -> current.filter { it != tag }
                else -> return@forEach
            }
            when {
                updated.isEmpty() && memberKey == "providers" -> group.remove("providers")
                updated.isEmpty() &&
                    (group.optJSONArray("providers")?.length() ?: 0) > 0 ->
                    group.remove("outbounds")
                else -> group.put(memberKey,
                    JSONArray().also { arr -> updated.forEach { arr.put(it) } })
            }
        }
}

@Composable
internal fun NodeForm(config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit) {
    val context = LocalContext.current
    val existing = index?.let { config.nodes.getOrNull(it) }
    val existingType = existing?.optString("type") ?: ""
    // A protocol the form does not know is read-only: rebuilding it from
    // form fields (previously as tor) deleted its real fields. Only the
    // tag, detour and group membership stay editable; everything else
    // is preserved verbatim.
    val unknownProtocol = existing != null && existingType !in nodeProtocols
    var type by remember { mutableStateOf(if (unknownProtocol) existingType else existingType.ifEmpty { "vless" }) }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    val initialTlsOn = existing?.optJSONObject("tls")?.let { tls ->
        // A tls object without an enabled key was written by hand and
        // meant to be on; treating it as off deleted the whole object.
        if (tls.has("enabled")) tls.optBoolean("enabled") else true
    } ?: (type in tlsRequired)
    var tlsOn by remember { mutableStateOf(initialTlsOn) }
    val joinGroups = remember {
        mutableStateListOf<String>().also { list ->
            val tag = existing?.optString("tag") ?: ""
            config.groups.forEach { group ->
                val members = group.optJSONArray("outbounds")
                if (tag.isNotEmpty() && members != null && (0 until members.length()).any { members.optString(it) == tag }) {
                    list.add(group.optString("tag"))
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        val base = existing ?: JSONObject()
        values["tag"] = base.optString("tag"); values["server"] = base.optString("server")
        // No silent 443: a blank port is an error on save (ssh prefills 22).
        values["server_port"] = when {
            base.has("server_port") -> valueToText(base.opt("server_port"))
            type == "ssh" -> "22"
            else -> ""
        }
        values["detour"] = base.optString("detour")
        if (!unknownProtocol) {
            val specs = protocolFields(type) + tlsFields(type) + allTransportFields()
            loadFields(base, specs, values, bools, headers)
            extractTransportHost(base, values, headers)
            bools["udp_forward"] = !isTcpOnlyNetwork(base.opt("network"))
            if (existing != null && type == "vmess" && !base.has("security")) values["security"] = ""
        }
    }
    FormScaffold(if (existing == null) "新建节点" else "编辑节点", onClose, onDone = {
        val newTag = values["tag"].orEmpty().trim()
        if (newTag.isEmpty()) { Snack.show("请填写节点名称"); return@FormScaffold }
        val needsServer = !unknownProtocol && type != "tor"
        val server = values["server"].orEmpty().trim()
        val port = values["server_port"].orEmpty().trim().toIntOrNull()
        if (needsServer && server.isEmpty()) { Snack.show("请填写服务器"); return@FormScaffold }
        if (needsServer && (port == null || port !in 1..65535)) {
            Snack.show("请填写有效端口（1-65535）"); return@FormScaffold
        }
        val root = config.root.deepCopy()
        val outbounds = root.ensureArray("outbounds")
        // Merge into a deep copy of the existing node: fields the form
        // does not show (tls certificate/ech/cipher_suites, transport
        // max_early_data/xhttp options, dial fields such as
        // domain_resolver/bind_interface/routing_mark/network_type/
        // fallback_*) survive untouched.
        val node = existing?.deepCopy() ?: JSONObject()
        if (!unknownProtocol) {
            if (existing != null && existingType != type) {
                // Protocol switch: drop only the old protocol's own
                // fields that the new protocol does not use.
                val newKeys = protocolFields(type).map { it.key.substringBefore(".") }.toSet() +
                    setOf("tag", "type", "server", "server_port", "detour")
                protocolFields(existingType).map { it.key.substringBefore(".") }
                    .filter { it !in newKeys }.forEach { node.remove(it) }
                if (type !in tlsCapable) node.remove("tls")
                if (type !in transportCapable) node.remove("transport")
            }
            node.put("type", type)
            if (needsServer) {
                node.put("server", server)
                node.put("server_port", port)
            } else {
                node.remove("server"); node.remove("server_port")
            }
            applyFields(node, protocolFields(type).filter { it.key != "udp_forward" },
                values, bools, headers)
            if (protocolFields(type).any { it.key == "udp_forward" }) {
                // UDP 转发开 = network 不写（tcp+udp）；关 = 仅 tcp。
                // An existing udp-only network stays udp-only while on.
                if (bools["udp_forward"] == false) {
                    node.put("network", JSONArray().put("tcp"))
                } else if (isTcpOnlyNetwork(node.opt("network"))) {
                    node.remove("network")
                }
            }
            if (type in tlsCapable) {
                if (tlsOn) {
                    node.ensureObject("tls").put("enabled", true)
                    applyFields(node, tlsFields(type), values, bools, headers)
                    if (values["tls.utls.fingerprint"].orEmpty().isNotEmpty()) {
                        node.optJSONObject("tls")?.ensureObject("utls")?.put("enabled", true)
                    }
                } else if (node.optJSONObject("tls") != null) {
                    // Switching TLS off keeps the tls object (certificate
                    // etc.) with enabled=false instead of deleting it.
                    applyFields(node, tlsFields(type), values, bools, headers)
                    node.optJSONObject("tls")?.put("enabled", false)
                }
            }
            if (type in transportCapable) {
                val transportType = values["transport.type"].orEmpty()
                val hadTransportType = existing?.optJSONObject("transport")
                    ?.optString("type").orEmpty().isNotEmpty()
                when {
                    transportType.isNotEmpty() -> {
                        applyFields(node,
                            allTransportFields().filter { it.key != "transport.host_ui" },
                            values, bools, headers)
                        // Dedicated Host row: ws/httpupgrade/xhttp save
                        // into headers.Host; http keeps its host list.
                        applyTransportHost(node, transportType,
                            values["transport.host_ui"].orEmpty())
                    }
                    // The user explicitly cleared the transport type.
                    hadTransportType -> node.remove("transport")
                    // A transport object without a type was never shown
                    // as editable; leave it exactly as it was.
                    else -> Unit
                }
            }
        }
        node.put("tag", newTag)
        val detour = values["detour"].orEmpty().trim()
        if (detour.isEmpty()) node.remove("detour") else node.put("detour", detour)
        if (existing == null) outbounds.put(node) else {
            val rawIndex = outbounds.rawIndexOfObject(index ?: -1) {
                it.optString("type") !in groupOutboundTypes &&
                    it.optString("type") !in setOf("direct", "block", "dns")
            }
            outbounds.putAtRawOrAppend(rawIndex, node)
        }
        val oldTag = existing?.optString("tag") ?: ""
        if (oldTag.isNotEmpty() && oldTag != newTag &&
            !renameReferences(context, root, oldTag, newTag, "outbound")) {
            Snack.show("有多个出站同名「$oldTag」，引用未自动同步")
        }
        syncGroupMembership(root, newTag, joinGroups.toSet(), "outbounds")
        onSave(root)
    }) {
        GroupTitle("节点")
        StashCard {
            if (unknownProtocol) {
                FormRow("协议", existingType.ifEmpty { "（无类型）" })
            } else {
                DropdownRow("协议", nodeProtocols, nodeProtocols.indexOf(type).coerceAtLeast(0),
                    descriptions = nodeProtocols.map { protocolMeta[it].orEmpty() }) { selected ->
                    val newType = nodeProtocols[selected]
                    if (newType != type) {
                        val loadedValues = mutableMapOf<String, String>()
                        val loadedBools = mutableMapOf<String, Boolean>()
                        val loadedHeaders =
                            mutableMapOf<String, MutableList<Pair<String, String>>>()
                        loadFields(existing ?: JSONObject(),
                            protocolFields(newType) + tlsFields(newType) + allTransportFields(),
                            loadedValues, loadedBools, loadedHeaders)
                        extractTransportHost(existing ?: JSONObject(), loadedValues, loadedHeaders)
                        loadedValues.forEach { (key, value) ->
                            if (key !in values) values[key] = value
                        }
                        loadedBools.forEach { (key, value) ->
                            if (key !in bools) bools[key] = value
                        }
                        loadedHeaders.forEach { (key, value) ->
                            if (key !in headers) headers[key] = value
                        }
                        type = newType
                        tlsOn = if (newType == existingType) initialTlsOn else newType in tlsRequired
                        if (newType == "ssh" && values["server_port"].isNullOrEmpty()) {
                            values["server_port"] = "22"
                        }
                    }
                }
            }
            Hairline()
            FieldRows(listOf(FieldSpec("tag", "名称", placeholder = "必填")), values, bools, headers)
            if (!unknownProtocol && type != "tor") {
                Hairline()
                FieldRows(listOf(
                    FieldSpec("server", "服务器", placeholder = "必填"),
                    FieldSpec("server_port", "端口", FieldKind.NUMBER, placeholder = "必填"),
                ), values, bools, headers)
            }
        }
        if (unknownProtocol) {
            GroupNote("未知协议，表单不编辑其字段；保存时原样保留，仅名称、前置代理与加入策略组可改。")
        } else {
            GroupTitle("协议")
            StashCard {
                val specs = protocolFields(type).filter { spec ->
                    // Snell obfs exists only in v1-v5 (v6 dropped it).
                    !(type == "snell" && spec.key.startsWith("obfs_") &&
                        values["version"] == "6")
                }
                specs.forEachIndexed { specIndex, spec ->
                    if (specIndex > 0) Hairline()
                    if (spec.key == "handshake_detour") {
                        SingleRefRow(spec.label, values[spec.key].orEmpty(),
                            outboundSelectorOptions(config).filter { it.tag != values["tag"] }) {
                            values[spec.key] = it
                        }
                    } else {
                        FieldRows(listOf(spec), values, bools, headers)
                    }
                }
            }
            if (type in tlsCapable) {
                GroupTitle("TLS")
                StashCard {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("启用 TLS", fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f))
                        IosSwitch(tlsOn) { tlsOn = it }
                    }
                    if (tlsOn) { Hairline(); FieldRows(tlsFields(type), values, bools, headers) }
                }
            }
            if (type in transportCapable) {
                GroupTitle("传输")
                StashCard { FieldRows(transportFields(values["transport.type"].orEmpty()), values, bools, headers) }
            }
        }
        GroupTitle("路由")
        StashCard {
            SingleRefRow("前置代理", values["detour"].orEmpty(),
                outboundSelectorOptions(config).filter { it.tag != values["tag"] }) {
                values["detour"] = it
            }
        }
        CheckRows("加入策略组", config.groups.map { it.optString("tag") }, joinGroups) { option ->
            if (option in joinGroups) joinGroups.remove(option) else joinGroups.add(option)
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- provider / subscription form ----------
/**
 * override_dialer: dial options forced onto every node the provider
 * yields (kernel option.OverrideDialerOptions; remote and local
 * providers both support it). Every field is a pointer in the kernel:
 * absent = do not override, so blanks stay unwritten and untouched
 * switches write nothing. The deprecated domain_strategy is not
 * offered (domain_resolver replaces it); a hand-written one survives
 * a form save untouched.
 */
internal fun overrideDialerFields(): List<FieldSpec> = listOf(
    FieldSpec("override_dialer.detour", "前置代理"),
    FieldSpec("override_dialer.bind_interface", "绑定接口"),
    FieldSpec("override_dialer.inet4_bind_address", "IPv4 绑定地址"),
    FieldSpec("override_dialer.inet6_bind_address", "IPv6 绑定地址"),
    FieldSpec("override_dialer.protect_path", "Protect 路径"),
    FieldSpec("override_dialer.routing_mark", "路由标记", placeholder = "如 0x1234 或数字"),
    FieldSpec("override_dialer.reuse_addr", "复用地址 reuse_addr", FieldKind.BOOL, explicitBool = true),
    FieldSpec("override_dialer.connect_timeout", "连接超时", placeholder = "如 5s"),
    FieldSpec("override_dialer.tcp_fast_open", "TCP Fast Open", FieldKind.BOOL, explicitBool = true),
    FieldSpec("override_dialer.tcp_multi_path", "TCP MultiPath", FieldKind.BOOL, explicitBool = true),
    FieldSpec("override_dialer.tcp_keep_alive", "TCP KeepAlive", placeholder = "如 30s"),
    FieldSpec("override_dialer.tcp_keep_alive_interval", "KeepAlive 间隔", placeholder = "如 15s"),
    FieldSpec("override_dialer.tcp_keep_alive_count", "KeepAlive 次数", FieldKind.NUMBER),
    FieldSpec("override_dialer.disable_tcp_keep_alive", "禁用 TCP KeepAlive", FieldKind.BOOL, explicitBool = true),
    FieldSpec("override_dialer.udp_gso", "UDP GSO", FieldKind.BOOL, explicitBool = true),
    FieldSpec("override_dialer.udp_fragment", "UDP 分片", FieldKind.BOOL, explicitBool = true),
    FieldSpec("override_dialer.domain_resolver.server", "域名解析服务器"),
    FieldSpec("override_dialer.domain_resolver.strategy", "解析策略", FieldKind.ENUM,
        listOf("prefer_ipv4", "prefer_ipv6", "ipv4_only", "ipv6_only")),
    FieldSpec("override_dialer.domain_resolver.timeout", "解析超时", placeholder = "如 5s"),
    FieldSpec("override_dialer.domain_resolver.disable_cache", "禁用解析缓存", FieldKind.BOOL, explicitBool = true),
    FieldSpec("override_dialer.domain_resolver.disable_optimistic_cache", "禁用乐观缓存", FieldKind.BOOL, explicitBool = true),
    FieldSpec("override_dialer.domain_resolver.rewrite_ttl", "改写 TTL", FieldKind.NUMBER),
    FieldSpec("override_dialer.domain_resolver.client_subnet", "客户端子网", placeholder = "如 1.2.3.0/24"),
    FieldSpec("override_dialer.network_strategy", "网络策略", FieldKind.ENUM,
        listOf("default", "fallback", "hybrid")),
    FieldSpec("override_dialer.network_type", "网络类型", FieldKind.LIST,
        placeholder = "wifi, cellular, ethernet, other"),
    FieldSpec("override_dialer.fallback_network_type", "回退网络类型", FieldKind.LIST,
        placeholder = "wifi, cellular, ethernet, other"),
    FieldSpec("override_dialer.fallback_delay", "回退延迟", placeholder = "如 300ms"),
)

internal fun providerFields(type: String): List<FieldSpec> = buildList {
    if (type == "remote") {
        add(FieldSpec("url", "订阅链接", placeholder = "https://…"))
        add(FieldSpec("user_agent", "User-Agent"))
        add(FieldSpec("update_interval", "自动更新间隔", placeholder = "如 6h，-1s 关闭"))
        add(FieldSpec("include", "包含关键词（正则）"))
        add(FieldSpec("exclude", "排除关键词（正则）"))
    }
    add(FieldSpec("path", if (type == "local") "文件路径" else "缓存路径"))
    // download_detour exists only on remote providers in the kernel.
    if (type == "remote") add(FieldSpec("download_detour", "下载前置代理"))
    add(FieldSpec("health_check.enabled", "健康检查", FieldKind.BOOL))
    add(FieldSpec("health_check.interval", "检查间隔", placeholder = "如 5m"))
    add(FieldSpec("health_check.url", "检查链接"))
    addAll(overrideDialerFields())
}

@Composable
internal fun ProviderForm(config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit) {
    val context = LocalContext.current
    val existing = index?.let { config.providers.getOrNull(it) }
    val existingType = existing?.optString("type") ?: ""
    // Unknown provider type: read-only apart from tag/membership, so
    // url/update_interval etc. are not stripped by a form that does
    // not understand them.
    val unknownType = existing != null && existingType !in setOf("remote", "local")
    var type by remember { mutableStateOf(if (unknownType) existingType else existingType.ifEmpty { "remote" }) }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    val joinGroups = remember {
        mutableStateListOf<String>().also { list ->
            val tag = existing?.optString("tag") ?: ""
            config.groups.forEach { group ->
                val refs = group.optJSONArray("providers")
                if (tag.isNotEmpty() && refs != null && (0 until refs.length()).any { refs.optString(it) == tag }) {
                    list.add(group.optString("tag"))
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        val base = existing ?: JSONObject()
        values["tag"] = base.optString("tag")
        if (!unknownType) {
            loadFields(base, providerFields("remote") + providerFields("local"), values, bools, headers)
            // domain_resolver may be a bare server string; the dotted
            // subfield load above cannot see into it.
            val resolver = base.optJSONObject("override_dialer")?.opt("domain_resolver")
            if (resolver is String) {
                values["override_dialer.domain_resolver.server"] = resolver
            }
        }
    }
    FormScaffold(if (existing == null) "新建代理集" else "编辑代理集", onClose, onDone = {
        val newTag = values["tag"].orEmpty().trim()
        if (newTag.isEmpty()) { Snack.show("请填写代理集名称"); return@FormScaffold }
        if (!unknownType && type == "remote" && values["url"].orEmpty().isBlank()) {
            Snack.show("请填写订阅链接"); return@FormScaffold
        }
        if (!unknownType && type == "local" && values["path"].orEmpty().isBlank()) {
            Snack.show("请填写文件路径"); return@FormScaffold
        }
        val root = config.root.deepCopy()
        val providers = root.ensureArray("providers")
        val provider = existing?.deepCopy() ?: JSONObject()
        if (!unknownType) {
            provider.put("type", type)
            applyFields(provider, providerFields(type), values, bools, headers)
            // Canonical form: a resolver with only a server is the
            // bare string; a resolver object without a server is
            // rejected by the kernel, so drop it instead of saving
            // a config that will not start.
            provider.optJSONObject("override_dialer")?.let { dialer ->
                val resolver = dialer.optJSONObject("domain_resolver")
                if (resolver != null) {
                    when {
                        resolver.optString("server").isEmpty() -> {
                            dialer.remove("domain_resolver")
                            if (dialer.length() == 0) provider.remove("override_dialer")
                            Snack.show("域名解析未选服务器，已不写入 domain_resolver")
                        }
                        resolver.length() == 1 ->
                            dialer.put("domain_resolver", resolver.optString("server"))
                    }
                }
            }
            // Remote-only fields are dropped only on an actual
            // remote -> local conversion, not on every save.
            if (type == "local" && existingType == "remote") {
                listOf("url", "user_agent", "update_interval", "include", "exclude")
                    .forEach { provider.remove(it) }
            }
        }
        provider.put("tag", newTag)
        if (existing == null) providers.put(provider) else {
            providers.putAtRawOrAppend(providers.rawIndexOfObject(index ?: -1), provider)
        }
        val oldTag = existing?.optString("tag") ?: ""
        if (oldTag.isNotEmpty() && oldTag != newTag &&
            !renameReferences(context, root, oldTag, newTag, "provider")) {
            Snack.show("有多个代理集同名「$oldTag」，引用未自动同步")
        }
        syncGroupMembership(root, newTag, joinGroups.toSet(), "providers")
        onSave(root)
    }) {
        GroupTitle("代理集")
        StashCard {
            if (unknownType) {
                FormRow("类型", existingType.ifEmpty { "（无类型）" })
            } else {
                DropdownRow("类型", listOf("订阅链接", "本地文件"), if (type == "remote") 0 else 1) {
                    type = if (it == 0) "remote" else "local"
                }
            }
            Hairline()
            FieldRows(listOf(FieldSpec("tag", "名称", placeholder = "必填")), values, bools, headers)
        }
        if (unknownType) {
            GroupNote("未知代理集类型，表单不编辑其字段；保存时原样保留，仅名称与加入策略组可改。")
        } else {
            GroupTitle("订阅")
            StashCard {
                val specs = providerFields(type)
                    .filter { !it.key.startsWith("override_dialer.") }
                specs.forEachIndexed { specIndex, spec ->
                    if (specIndex > 0) Hairline()
                    if (spec.key == "download_detour") {
                        SingleRefRow(spec.label, values[spec.key].orEmpty(),
                            outboundSelectorOptions(config)) { values[spec.key] = it }
                    } else {
                        FieldRows(listOf(spec), values, bools, headers)
                    }
                }
            }
            GroupTitle("节点拨号覆写 override_dialer")
            StashCard {
                overrideDialerFields().forEachIndexed { specIndex, spec ->
                    if (specIndex > 0) Hairline()
                    when (spec.key) {
                        "override_dialer.detour" -> SingleRefRow(
                            spec.label, values[spec.key].orEmpty(),
                            outboundSelectorOptions(config),
                        ) { values[spec.key] = it }
                        "override_dialer.domain_resolver.server" -> SingleRefRow(
                            spec.label, values[spec.key].orEmpty(),
                            dnsServerSelectorOptions(config),
                        ) { values[spec.key] = it }
                        else -> FieldRows(listOf(spec), values, bools, headers)
                    }
                }
            }
            GroupNote("覆写项作用于该代理集的全部节点；空白与未触碰的开关不写入，表示不覆写。")
        }
        CheckRows("加入策略组", config.groups.map { it.optString("tag") }, joinGroups) { option ->
            if (option in joinGroups) joinGroups.remove(option) else joinGroups.add(option)
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- group form ----------
@Composable
internal fun GroupForm(config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit) {
    val context = LocalContext.current
    val existing = index?.let { config.groups.getOrNull(it) }
    var type by remember { mutableStateOf(existing?.optString("type")?.ifEmpty { "selector" } ?: "selector") }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    val members = remember {
        mutableStateListOf<String>().also { list ->
            existing?.optJSONArray("outbounds")?.let { arr -> (0 until arr.length()).forEach { list.add(arr.optString(it)) } }
        }
    }
    val providerRefs = remember {
        mutableStateListOf<String>().also { list ->
            existing?.optJSONArray("providers")?.let { arr -> (0 until arr.length()).forEach { list.add(arr.optString(it)) } }
        }
    }
    val specs = listOf(
        FieldSpec("default", "默认节点"), FieldSpec("url", "测速链接"),
        FieldSpec("interval", "测速间隔", placeholder = "如 3m"), FieldSpec("tolerance", "容差 ms", FieldKind.NUMBER),
        FieldSpec("idle_timeout", "空闲超时"), FieldSpec("interrupt_exist_connections", "切换断开连接", FieldKind.BOOL),
        FieldSpec("use_all_providers", "引用全部代理集", FieldKind.BOOL),
    )
    LaunchedEffect(Unit) {
        values["tag"] = existing?.optString("tag") ?: ""
        loadFields(existing ?: JSONObject(), specs, values, bools, headers)
    }
    FormScaffold(if (existing == null) "新建策略组" else "编辑策略组", onClose, onDone = {
        val newTag = values["tag"].orEmpty().trim()
        if (newTag.isEmpty()) { Snack.show("请填写策略组名称"); return@FormScaffold }
        if (members.isEmpty() && providerRefs.isEmpty() && bools["use_all_providers"] != true) {
            Snack.show("请至少选择成员节点或代理集"); return@FormScaffold
        }
        val root = config.root.deepCopy()
        val outbounds = root.ensureArray("outbounds")
        val group = existing?.deepCopy() ?: JSONObject()
        group.put("type", type)
        group.put("tag", newTag)
        // A pure-provider group has no outbounds key at all; writing
        // outbounds: [] made the kernel reject/empty the group.
        if (members.isEmpty()) group.remove("outbounds")
        else group.put("outbounds", JSONArray().also { arr -> members.forEach { arr.put(it) } })
        if (providerRefs.isEmpty()) group.remove("providers")
        else group.put("providers", JSONArray().also { arr -> providerRefs.forEach { arr.put(it) } })
        applyFields(group, specs, values, bools, headers)
        if (existing == null) outbounds.put(group) else {
            val rawIndex = outbounds.rawIndexOfObject(index ?: -1) {
                it.optString("type") in groupOutboundTypes
            }
            outbounds.putAtRawOrAppend(rawIndex, group)
        }
        val oldTag = existing?.optString("tag") ?: ""
        if (oldTag.isNotEmpty() && oldTag != newTag &&
            !renameReferences(context, root, oldTag, newTag, "outbound")) {
            Snack.show("有多个出站同名「$oldTag」，引用未自动同步")
        }
        onSave(root)
    }) {
        GroupTitle("策略组")
        StashCard {
            DropdownRow("类型", listOf("selector", "urltest", "loadbalance"),
                listOf("selector", "urltest", "loadbalance").indexOf(type).coerceAtLeast(0)) {
                type = listOf("selector", "urltest", "loadbalance")[it]
            }
            Hairline()
            FieldRows(listOf(FieldSpec("tag", "名称", placeholder = "必填")), values, bools, headers)
        }
        val memberOptions = (config.nodes.map { it.optString("tag") } +
            config.groups.map { it.optString("tag") }.filter { it != values["tag"] } +
            listOf("direct", "block")).filter { it.isNotEmpty() }.distinct()
        // Members that are not pickable options (provider node names,
        // old references) stay in the list and are written back.
        CheckRows("成员节点", (memberOptions + members).distinct(), members) { option ->
            if (option in members) members.remove(option) else members.add(option)
        }
        CheckRows("代理集", (config.providers.map { it.optString("tag") } + providerRefs)
            .filter { it.isNotEmpty() }.distinct(), providerRefs) { option ->
            if (option in providerRefs) providerRefs.remove(option) else providerRefs.add(option)
        }
        GroupTitle("选项")
        StashCard {
            specs.forEachIndexed { specIndex, spec ->
                if (specIndex > 0) Hairline()
                if (spec.key == "default") {
                    // Default is chosen from members first, then any
                    // outbound; an old default missing from the config
                    // stays visible via the legacy option.
                    val memberRefs = members.distinct()
                        .map { RefOption(it, "成员节点") }
                    val rest = outboundSelectorOptions(config, includeBlock = true)
                        .filter { ref -> memberRefs.none { it.tag == ref.tag } }
                    SingleRefRow(spec.label, values[spec.key].orEmpty(), memberRefs + rest) {
                        values[spec.key] = it
                    }
                } else {
                    FieldRows(listOf(spec), values, bools, headers)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}


// ---------- recursive rule condition tree ----------
// A rule condition is a tree: a leaf holds one (or several parallel)
// condition keys, a logical node holds mode + child conditions, and
// children may themselves be logical. The old form flattened one level,
// so and[wifi, or[keyword, rule_set]] lost the inner or entirely.
internal data class CondEntry(
    val key: String, val value: String, val scalar: Boolean = false,
    val invert: Boolean = false,
)

internal data class RuleCondData(
    val key: String,
    val mode: String = "and",
    val value: String = "",
    val scalar: Boolean = false,
    val invert: Boolean = false,
    val children: List<RuleCondData> = emptyList(),
    val extraEntries: List<CondEntry> = emptyList(),
    val rawExtra: JSONObject? = null,
    /** Non-object elements of a logical rules array, kept verbatim at
     *  their original positions instead of being dropped. */
    val rawChildren: List<Pair<Int, Any?>> = emptyList(),
)

private val boolCondKeys = setOf(
    "ip_is_private", "source_ip_is_private", "network_is_expensive", "network_is_constrained",
)

/** Condition keys whose value is a reference list (selector-edited). */
internal val multiRefCondKeys = setOf("rule_set", "inbound")

internal fun parseRuleCond(obj: JSONObject, conditionTypes: List<String>): RuleCondData {
    val raw = obj.deepCopy()
    val invert = obj.optBoolean("invert")
    raw.remove("type"); raw.remove("mode"); raw.remove("rules"); raw.remove("invert")
    if (obj.optString("type") == "logical") {
        val rules = obj.optJSONArray("rules")
        if (rules == null && obj.has("rules")) {
            // Malformed (non-array) rules: keep it in rawExtra so the
            // rebuild writes it back instead of dropping it.
            raw.put("rules", obj.opt("rules"))
        }
        val children = mutableListOf<RuleCondData>()
        val rawChildren = mutableListOf<Pair<Int, Any?>>()
        if (rules != null) {
            for (i in 0 until rules.length()) {
                val child = rules.optJSONObject(i)
                if (child != null) children.add(parseRuleCond(child, conditionTypes))
                else rawChildren.add(i to rules.opt(i))
            }
        }
        return RuleCondData(
            key = "logical",
            mode = obj.optString("mode").ifEmpty { "and" },
            invert = invert,
            children = children,
            rawExtra = raw.takeIf { it.length() > 0 },
            rawChildren = rawChildren,
        )
    }
    val present = conditionTypes.filter { it != "logical" && obj.has(it) }
    present.forEach { raw.remove(it) }
    fun entry(key: String): CondEntry {
        val value = obj.opt(key)
        // Remember scalar vs array so port: 443 stays a number and
        // ip_version: [4, 6] does not collapse to a single version.
        val scalar = value !is JSONArray && key !in boolCondKeys
        return CondEntry(key, valueToText(value), scalar)
    }
    if (present.isEmpty()) {
        return RuleCondData(key = "none", invert = invert,
            rawExtra = raw.takeIf { it.length() > 0 })
    }
    val first = entry(present.first())
    return RuleCondData(
        key = first.key, value = first.value, scalar = first.scalar, invert = invert,
        extraEntries = present.drop(1).map { entry(it) },
        rawExtra = raw.takeIf { it.length() > 0 },
    )
}

private fun condValueJson(entry: CondEntry): Any? {
    if (entry.key in boolCondKeys) return entry.value.trim() != "false"
    if (entry.value.isBlank()) return null
    val items = splitListText(entry.value)
    if (items.isEmpty()) return null
    return when (entry.key) {
        // [4, 6] stays an array, scalar 4 stays a number.
        "ip_version" -> {
            val versions = items.map { it.toIntOrNull() ?: it }
            if (entry.scalar && versions.size == 1) versions[0]
            else JSONArray().also { arr -> versions.forEach { arr.put(it) } }
        }
        "port", "source_port", "query_type" -> {
            val parsed = items.map { it.toIntOrNull() ?: it }
            if (entry.scalar && parsed.size == 1) parsed[0]
            else JSONArray().also { arr -> parsed.forEach { arr.put(it) } }
        }
        // Reference lists are written as tag arrays; a condition that
        // was a single scalar tag stays scalar while it has one tag.
        in multiRefCondKeys ->
            if (entry.scalar && items.size == 1) items[0]
            else JSONArray().also { arr -> items.forEach { arr.put(it) } }
        // Regex patterns keep leading/trailing spaces and commas
        // (array elements were quoted on load when they contain any).
        else -> if (entry.scalar) {
            if (isRegexFieldKey(entry.key)) entry.value else entry.value.trim()
        } else {
            JSONArray().also { arr -> items.forEach { arr.put(it) } }
        }
    }
}

/** Known rule action fields. They live on the rule object itself
 *  (preserved by the caller's deep copy), never inside a condition,
 *  so they are stripped from a condition's preserved unknown fields
 *  when wrapping/nesting would otherwise duplicate them into a
 *  sub-rule. Unknown action fields are not in this set and survive. */
internal val ruleActionKeys = setOf(
    "action", "outbound", "server", "timeout", "rcode", "rewrite_ttl",
    "client_subnet", "disable_cache", "method", "no_drop", "sniffer",
)

internal fun buildRuleCond(data: RuleCondData, nested: Boolean = false): JSONObject {
    val obj = data.rawExtra?.deepCopy() ?: JSONObject()
    // At the rule root the preserved action fields belong on the rule
    // object; inside a logical sub-rule they would be duplicated
    // unknown fields, so nested builds strip the known action keys.
    if (nested) ruleActionKeys.forEach { obj.remove(it) }
    if (data.key == "logical") {
        obj.put("type", "logical")
        obj.put("mode", data.mode.ifEmpty { "and" })
        val built = data.children.map { buildRuleCond(it, nested = true) }
        val rules = JSONArray()
        var childIndex = 0
        val total = built.size + data.rawChildren.size
        for (position in 0 until total) {
            val rawChild = data.rawChildren.firstOrNull { it.first == position }
            if (rawChild != null) rules.put(rawChild.second)
            else if (childIndex < built.size) rules.put(built[childIndex++])
        }
        while (childIndex < built.size) rules.put(built[childIndex++])
        if (built.isNotEmpty() || data.rawChildren.isNotEmpty() || !obj.has("rules")) {
            obj.put("rules", rules)
        }
        if (data.invert) obj.put("invert", true)
        return obj
    }
    if (data.key == "none") {
        if (data.invert) obj.put("invert", true)
        return obj
    }
    val main = CondEntry(data.key, data.value, data.scalar)
    condValueJson(main)?.let { obj.put(main.key, it) }
    val invertedExtras = data.extraEntries.filter { it.invert }
    data.extraEntries.filter { !it.invert }.forEach { entry ->
        condValueJson(entry)?.let { obj.put(entry.key, it) }
    }
    if (data.invert) obj.put("invert", true)
    if (invertedExtras.isEmpty()) return obj
    // A parallel condition with its own invert cannot live in the same
    // object (invert there applies to the whole conjunction), so it
    // becomes an inverted child of a logical-and wrapper. The rawExtra
    // unknown fields stay with the main condition object, not copied
    // into the wrapper or the children.
    ruleActionKeys.forEach { obj.remove(it) }
    val rules = JSONArray().put(obj)
    invertedExtras.forEach { entry ->
        val child = JSONObject()
        condValueJson(entry)?.let { child.put(entry.key, it) }
        child.put("invert", true)
        rules.put(child)
    }
    return JSONObject()
        .put("type", "logical")
        .put("mode", "and")
        .put("rules", rules)
}

internal class CondEntryState(entry: CondEntry) {
    var key by mutableStateOf(entry.key)
    var value by mutableStateOf(entry.value)
    var scalar = entry.scalar
    var invert by mutableStateOf(entry.invert)
    fun toEntry() = CondEntry(key, value, scalar, invert)
}

internal class CondState(data: RuleCondData) {
    var key by mutableStateOf(data.key)
    var mode by mutableStateOf(data.mode)
    var value by mutableStateOf(data.value)
    var scalar = data.scalar
    var invert by mutableStateOf(data.invert)
    val children = mutableStateListOf<CondState>().also { list ->
        data.children.forEach { list.add(CondState(it)) }
    }
    val extraEntries = mutableStateListOf<CondEntryState>().also { list ->
        data.extraEntries.forEach { list.add(CondEntryState(it)) }
    }
    private var rawExtra = data.rawExtra
    private var rawChildren = data.rawChildren
    /** Drop the preserved unknown fields (used when this condition is
     *  wrapped into a logical and the child inherits them, so they are
     *  not duplicated at both levels). */
    fun clearRawExtra() { rawExtra = null }
    fun restore(data: RuleCondData) {
        key = data.key; mode = data.mode; value = data.value; scalar = data.scalar
        invert = data.invert
        children.clear(); data.children.forEach { children.add(CondState(it)) }
        extraEntries.clear(); data.extraEntries.forEach { extraEntries.add(CondEntryState(it)) }
        rawExtra = data.rawExtra
        rawChildren = data.rawChildren
    }
    fun toData(): RuleCondData = RuleCondData(
        key = key, mode = mode, value = value, scalar = scalar, invert = invert,
        children = children.map { it.toData() },
        extraEntries = extraEntries.map { it.toEntry() },
        rawExtra = rawExtra,
        rawChildren = rawChildren,
    )
}

// ---------- rule form: four-page flow ----------
// 1) Rule page: 已启用 / 类型 / 值（条件列表）/ 目标 / 备注（仅本机）
// 2) Condition page: 类型行 + 说明 + 值, opened by 添加条件 or tapping
//    a condition row (value on top, type as small grey text, chevron).
// 3) Condition-type full-screen picker, opened from the type row.
// 4) Back on the rule page the condition shows value-over-type.
// Nested logical conditions recurse through the same pages with plain
// indentation only: no red crosses, no thick vertical bars; long-press
// a condition row to delete it. A new rule starts blank (logical and,
// no conditions) instead of pre-filled empty domain_suffix rows.

internal fun condTypeLabel(key: String): String = when (key) {
    "logical" -> "逻辑组合"
    "none" -> "无条件"
    else -> conditionMeta[key]?.second ?: key
}

internal fun condDisplayValue(state: CondState): String = when {
    state.key == "logical" -> if (state.mode == "or") "任一条件命中" else "同时满足多个条件"
    state.key == "none" -> "无条件"
    state.key in boolCondKeys -> if (state.value.trim() == "false") "否" else "是"
    state.value.isBlank() -> "未填写"
    state.key == "network" -> state.value.trim().uppercase()
    else -> state.value.trim()
}

private val condEnumOptions: Map<String, List<String>> = mapOf(
    "network" to listOf("tcp", "udp", "icmp"),
    "protocol" to listOf("tls", "http", "quic", "dns", "stun", "bittorrent", "dtls", "ssh", "rdp", "ntp"),
    "network_type" to listOf("wifi", "cellular", "ethernet", "other"),
    "clash_mode" to listOf("Rule", "Global", "Direct"),
    "ip_version" to listOf("4", "6"),
    "query_type" to listOf("A", "AAAA", "CNAME", "MX", "TXT", "HTTPS", "SVCB", "PTR", "SRV", "NS"),
)

/** Local-only rule metadata: remarks and disabled rules never enter the
 *  config JSON (the kernel rejects unknown rule fields), so a disabled
 *  rule is removed from the config and kept here until re-enabled. */
internal object RuleMetaStore {
    /** [raw] is the stored sidecar entry verbatim (object with possible
     *  unknown fields, or a non-object element), preserved on rewrite. */
    data class DisabledRule(
        val rule: JSONObject, val remark: String, val index: Int,
        val raw: Any? = null,
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences("sbr_rule_meta", Context.MODE_PRIVATE)

    /** Key-order-independent JSON text, so a remark survives the rule
     *  being re-serialised with its keys in a different order. */
    private fun canonical(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> value.keys().asSequence().sorted()
            .joinToString(",", "{", "}") { key ->
                JSONObject.quote(key) + ":" + canonical(value.opt(key))
            }
        is JSONArray -> (0 until value.length())
            .joinToString(",", "[", "]") { canonical(value.opt(it)) }
        is String -> JSONObject.quote(value)
        else -> value.toString()
    }

    private fun hash(rule: JSONObject): String =
        MessageDigest.getInstance("SHA-256").digest(canonical(rule).toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun legacyHash(rule: JSONObject): String =
        MessageDigest.getInstance("SHA-256").digest(rule.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun remark(context: Context, kind: String, rule: JSONObject): String {
        val prefs = prefs(context)
        return prefs.getString("remark:$kind:${hash(rule)}", null)
            ?: prefs.getString("remark:$kind:${legacyHash(rule)}", "") ?: ""
    }

    fun saveRemark(context: Context, kind: String, rule: JSONObject, remark: String) {
        val key = "remark:$kind:${hash(rule)}"
        val legacyKey = "remark:$kind:${legacyHash(rule)}"
        // commit(), not apply(): the sidecar must be durable before the
        // caller proceeds, or a crash between config save and the
        // async prefs flush loses/duplicates the rule state.
        prefs(context).edit().apply {
            if (remark.isBlank()) remove(key) else putString(key, remark)
            if (legacyKey != key) remove(legacyKey)
        }.commit()
    }

    fun disabled(context: Context, kind: String): List<DisabledRule> {
        val raw = prefs(context).getString("disabled:$kind", null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val entry = array.optJSONObject(i)
                if (entry != null) {
                    DisabledRule(entry.optJSONObject("rule") ?: JSONObject(),
                        entry.optString("remark"), entry.optInt("index"), entry)
                } else {
                    // Keep non-object elements so a rewrite does not
                    // silently drop them or shift the other indices.
                    DisabledRule(JSONObject(), "", i, array.opt(i))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveDisabled(context: Context, kind: String, rules: List<DisabledRule>): Boolean {
        val array = JSONArray()
        rules.forEach { entry ->
            when (val raw = entry.raw) {
                is JSONObject -> array.put(raw.deepCopy()
                    .put("rule", entry.rule).put("remark", entry.remark)
                    .put("index", entry.index))
                null -> array.put(JSONObject().put("rule", entry.rule)
                    .put("remark", entry.remark).put("index", entry.index))
                else -> array.put(raw)
            }
        }
        return prefs(context).edit().putString("disabled:$kind", array.toString()).commit()
    }
}

/**
 * Clash-mode switching only affects rules carrying a clash_mode
 * condition: the kernel builds its mode list from those rules and
 * silently ignores SetMode for anything else. That was why the home
 * capsule menu changed nothing. Inject Global/Direct rules (after the
 * leading sniff / hijack-dns system rules) the first time the user
 * switches mode, unless the config already defines them. Returns
 * false when Global is requested but no group exists to route to.
 */
internal fun ensureClashModeRules(root: JSONObject, globalOutbound: String?): Boolean {
    val route = root.ensureObject("route")
    val rules = route.ensureArray("rules")
    val existing = mutableSetOf<String>()
    rules.toObjects().forEach { rule ->
        when (val value = rule.opt("clash_mode")) {
            is JSONArray -> (0 until value.length()).forEach { existing.add(value.optString(it)) }
            is String -> existing.add(value)
        }
    }
    val outbounds = root.ensureArray("outbounds")
    if (outbounds.toObjects().none { it.optString("tag") == "direct" }) {
        outbounds.put(JSONObject().put("type", "direct").put("tag", "direct"))
    }
    val additions = mutableListOf<JSONObject>()
    if ("Global" !in existing) {
        if (globalOutbound.isNullOrBlank()) return false
        additions.add(JSONObject().put("clash_mode", "Global")
            .put("action", "route").put("outbound", globalOutbound))
    }
    if ("Direct" !in existing) {
        additions.add(JSONObject().put("clash_mode", "Direct")
            .put("action", "route").put("outbound", "direct"))
    }
    if (additions.isEmpty()) return true
    var insertAt = 0
    while (insertAt < rules.length()) {
        val action = rules.optJSONObject(insertAt)?.optString("action")
        if (action == "sniff" || action == "hijack-dns") insertAt++ else break
    }
    val rebuilt = JSONArray()
    for (i in 0 until rules.length()) {
        if (i == insertAt) additions.forEach { rebuilt.put(it) }
        rebuilt.put(rules.opt(i))
    }
    if (insertAt >= rules.length()) additions.forEach { rebuilt.put(it) }
    route.put("rules", rebuilt)
    return true
}

private sealed class CondPageTarget {
    class EditNode(val state: CondState) : CondPageTarget()
    class AddNode(val parent: CondState?) : CondPageTarget() // null parent = wrap root
    class EditExtra(val entry: CondEntryState) : CondPageTarget()
    class AddExtra(val parent: CondState) : CondPageTarget()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConditionRow(
    value: String, typeLabel: String, depth: Int,
    onClick: () -> Unit, onLongPress: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(start = 16.dp + (depth * 16).dp, end = 16.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(value, fontSize = 16.sp, color = StashColors.text,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(typeLabel, fontSize = 13.sp, color = StashColors.secondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        Text("›", color = Color(0xFFC7C7CC), fontSize = 18.sp)
    }
}

@Composable
private fun AddConditionRow(depth: Int, label: String = "添加条件", onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }
            .padding(start = 16.dp + (depth * 16).dp, end = 16.dp, top = 13.dp, bottom = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("＋", color = StashColors.blue, fontSize = 17.sp)
        Spacer(Modifier.width(14.dp))
        Text(label, color = StashColors.blue, fontSize = 16.sp)
    }
}

/** Condition rows of a logical node, recursing into nested logicals. */
@Composable
private fun ConditionRows(
    parent: CondState, depth: Int,
    onEdit: (CondState) -> Unit, onAddTo: (CondState) -> Unit,
) {
    parent.children.forEachIndexed { index, child ->
        if (index > 0) Hairline()
        ConditionRow(condDisplayValue(child), condTypeLabel(child.key), depth,
            onClick = { onEdit(child) },
            onLongPress = { parent.children.removeAt(index) })
        if (child.key == "logical") {
            ConditionRows(child, depth + 1, onEdit, onAddTo)
            Hairline()
            AddConditionRow(depth + 1) { onAddTo(child) }
        }
    }
}

/** Page 2/3 host: edit or add one condition; type row opens page 3. */
@Composable
private fun ConditionPage(
    initial: CondState, options: List<String>, isNew: Boolean,
    refs: CondRefOptions = CondRefOptions(),
    onDismiss: () -> Unit, onConfirm: (CondState) -> Unit,
) {
    val state = remember { CondState(initial.toData()) }
    var showTypePicker by remember { mutableStateOf(false) }
    var childTarget by remember { mutableStateOf<CondPageTarget?>(null) }
    if (showTypePicker) {
        FullScreenPicker(
            title = "条件类型",
            options = options.map { condTypeLabel(it) },
            descriptions = options.map { conditionMeta[it]?.third.orEmpty() },
            groups = options.map { conditionMeta[it]?.first.orEmpty() },
            selectedIndex = options.indexOf(state.key),
            onDismiss = { showTypePicker = false },
            onSelect = { index ->
                showTypePicker = false
                val key = options[index]
                if (key != state.key) {
                    state.key = key
                    state.value = condEnumOptions[key]?.firstOrNull() ?: ""
                    state.scalar = false
                    if (key != "logical") state.children.clear()
                    if (key == "logical") state.extraEntries.clear()
                }
            },
        )
    }
    when (val target = childTarget) {
        is CondPageTarget.EditNode -> ConditionPage(target.state, options, false, refs,
            onDismiss = { childTarget = null },
            onConfirm = { edited -> target.state.restore(edited.toData()); childTarget = null })
        is CondPageTarget.AddNode -> ConditionPage(
            CondState(RuleCondData("domain_suffix")), options, true, refs,
            onDismiss = { childTarget = null },
            onConfirm = { added -> target.parent?.children?.add(added); childTarget = null })
        is CondPageTarget.EditExtra -> ExtraConditionPage(target.entry, options, false, refs,
            onDismiss = { childTarget = null },
            onConfirm = { edited ->
                target.entry.key = edited.key; target.entry.value = edited.value
                target.entry.scalar = edited.scalar; target.entry.invert = edited.invert
                childTarget = null
            })
        is CondPageTarget.AddExtra -> ExtraConditionPage(
            CondEntryState(CondEntry("domain_suffix", "")), options, true, refs,
            onDismiss = { childTarget = null },
            onConfirm = { added -> target.parent.extraEntries.add(added); childTarget = null })
        null -> Unit
    }
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(StashColors.background)) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    .padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Box(Modifier.fillMaxWidth()) {
                    IconCapsule(MiuixIcons.Back, "返回") { onDismiss() }
                    Text("条件", fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        color = StashColors.text, modifier = Modifier.align(Alignment.Center))
                    Box(Modifier.align(Alignment.CenterEnd)) {
                        Capsule(if (isNew) "添加" else "完成") {
                            when {
                                state.key == "logical" && state.children.isEmpty() ->
                                    Snack.show("请至少添加一个条件")
                                state.key != "logical" && state.key != "none" &&
                                    state.key !in boolCondKeys && state.value.isBlank() ->
                                    Snack.show("请填写条件值")
                                else -> onConfirm(state)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                StashCard {
                    FormRow("类型", condTypeLabel(state.key), chevron = true) { showTypePicker = true }
                }
                GroupNote(conditionMeta[state.key]?.third?.substringAfter("· ")?.trim()
                    ?: "匹配全部流量。")
                if (state.key == "logical") {
                    GroupTitle("值")
                    StashCard {
                        DropdownRow("逻辑", listOf("同时满足多个条件", "任一条件命中"),
                            if (state.mode == "or") 1 else 0) {
                            state.mode = if (it == 1) "or" else "and"
                        }
                        if (state.children.isNotEmpty()) {
                            Hairline()
                            ConditionRows(state, 0,
                                onEdit = { childTarget = CondPageTarget.EditNode(it) },
                                onAddTo = { childTarget = CondPageTarget.AddNode(it) })
                        }
                        Hairline()
                        AddConditionRow(0) { childTarget = CondPageTarget.AddNode(state) }
                    }
                    GroupNote(if (state.mode == "or") "任一条件命中即可。长按条件可删除。"
                        else "所有条件都需匹配。长按条件可删除。")
                } else if (state.key != "none") {
                    GroupTitle("值")
                    StashCard {
                        when {
                            state.key in multiRefCondKeys -> MultiRefRow(
                                "值",
                                splitListText(state.value),
                                if (state.key == "rule_set") refs.ruleSets else refs.inbounds,
                            ) { selected ->
                                state.value = selected.joinToString(", ") { quoteListItem(it) }
                            }
                            state.key == "preferred_by" -> SingleRefRow(
                                "值", state.value.trim(), refs.outbounds,
                            ) { state.value = it }
                            state.key in boolCondKeys -> Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("值", fontSize = 16.sp, color = StashColors.text,
                                    modifier = Modifier.weight(1f))
                                IosSwitch(state.value.trim() != "false") {
                                    state.value = if (it) "true" else "false"
                                }
                            }
                            condEnumOptions[state.key] != null -> {
                                val enumOptions = condEnumOptions.getValue(state.key)
                                DropdownRow("值", enumOptions,
                                    enumOptions.indexOf(state.value.trim()).coerceAtLeast(0)) {
                                    state.value = enumOptions[it]
                                }
                            }
                            else -> Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("值", fontSize = 16.sp, color = StashColors.text)
                                Spacer(Modifier.width(12.dp))
                                BasicField(state.value, "逗号分隔，含逗号的值用引号包住", Modifier.weight(1f)) {
                                    state.value = it
                                }
                            }
                        }
                        state.extraEntries.forEachIndexed { index, entry ->
                            Hairline()
                            ConditionRow(
                                if (entry.value.isBlank()) "未填写" else entry.value.trim(),
                                condTypeLabel(entry.key) + if (entry.invert) "（反选）" else "", 0,
                                onClick = { childTarget = CondPageTarget.EditExtra(entry) },
                                onLongPress = { state.extraEntries.removeAt(index) })
                        }
                        Hairline()
                        AddConditionRow(0, "添加并列条件") {
                            childTarget = CondPageTarget.AddExtra(state)
                        }
                    }
                    GroupNote("并列条件需同时匹配。长按条件可删除。")
                }
                Spacer(Modifier.height(16.dp))
                StashCard {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("反选 invert", fontSize = 16.sp, color = StashColors.text,
                            modifier = Modifier.weight(1f))
                        IosSwitch(state.invert) { state.invert = it }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** Parallel (extra) condition page: leaf only, no logical. Its invert
 *  switch is real: buildRuleCond emits an inverted logical child. */
@Composable
private fun ExtraConditionPage(
    initial: CondEntryState, options: List<String>, isNew: Boolean,
    refs: CondRefOptions = CondRefOptions(),
    onDismiss: () -> Unit, onConfirm: (CondEntryState) -> Unit,
) {
    val leafOptions = options.filter { it != "logical" }
    val state = remember {
        CondState(RuleCondData(initial.key, value = initial.value,
            scalar = initial.scalar, invert = initial.invert))
    }
    ConditionPage(state, leafOptions, isNew, refs, onDismiss = onDismiss) { edited ->
        onConfirm(CondEntryState(
            CondEntry(edited.key, edited.value, edited.scalar, edited.invert)))
    }
}

/** Page 1: rule page shared by route rules and DNS rules. */
@Composable
private fun RulePageScaffold(
    title: String, groupLabel: String, cond: CondState, options: List<String>,
    refs: CondRefOptions = CondRefOptions(),
    initialEnabled: Boolean, initialRemark: String,
    onClose: () -> Unit, onDone: (Boolean, String) -> Unit,
    targetContent: @Composable ColumnScope.() -> Unit,
) {
    var enabled by remember { mutableStateOf(initialEnabled) }
    var remark by remember { mutableStateOf(initialRemark) }
    var showRootTypePicker by remember { mutableStateOf(false) }
    var pageTarget by remember { mutableStateOf<CondPageTarget?>(null) }
    if (showRootTypePicker) {
        // Root type = every kernel condition type plus and/or logical.
        // A single-condition rule can switch to any type here, not
        // only between and/or.
        val leafKeys = options.filter { it != "logical" }
        val rootKeys = listOf("logical:and", "logical:or") + leafKeys + "none"
        FullScreenPicker(
            title = "类型",
            options = rootKeys.map {
                when (it) {
                    "logical:and" -> "同时满足多个条件"
                    "logical:or" -> "任一条件命中"
                    else -> condTypeLabel(it)
                }
            },
            descriptions = rootKeys.map {
                when (it) {
                    "logical:and" -> "logical and · 仅当列出的每个条件都匹配时命中。"
                    "logical:or" -> "logical or · 任一条件命中时命中。"
                    else -> conditionMeta[it]?.third.orEmpty()
                }
            },
            groups = rootKeys.map {
                if (it.startsWith("logical:")) "组合"
                else conditionMeta[it]?.first.orEmpty()
            },
            selectedIndex = rootKeys.indexOf(
                if (cond.key == "logical") "logical:${cond.mode}" else cond.key),
            onDismiss = { showRootTypePicker = false },
            onSelect = { index ->
                showRootTypePicker = false
                val picked = rootKeys[index]
                when {
                    picked.startsWith("logical:") -> {
                        val mode = picked.substringAfter(":")
                        if (cond.key == "logical") {
                            cond.mode = mode
                        } else {
                            // Wrap the current single condition into a
                            // logical; the child inherits preserved
                            // unknown fields, wrapper keeps no copy.
                            val child = CondState(cond.toData())
                            cond.clearRawExtra()
                            cond.key = "logical"; cond.mode = mode; cond.value = ""
                            cond.invert = false; cond.extraEntries.clear()
                            cond.children.clear()
                            if (child.key != "none") cond.children.add(child)
                        }
                    }
                    picked == cond.key -> Unit
                    else -> {
                        // Switch to a single condition type. Keep the
                        // typed value when coming from another leaf so
                        // it can be edited in place; from logical/none
                        // start blank (enum types get their first value).
                        val keepValue = cond.key != "logical" && cond.key != "none"
                        cond.key = picked
                        cond.value = if (keepValue) cond.value
                            else condEnumOptions[picked]?.firstOrNull() ?: ""
                        cond.scalar = false
                        cond.children.clear()
                        if (picked == "none") cond.extraEntries.clear()
                    }
                }
            },
        )
    }
    when (val target = pageTarget) {
        is CondPageTarget.EditNode -> ConditionPage(target.state, options, false, refs,
            onDismiss = { pageTarget = null },
            onConfirm = { edited ->
                if (target.state === cond) cond.restore(edited.toData())
                else target.state.restore(edited.toData())
                pageTarget = null
            })
        is CondPageTarget.AddNode -> ConditionPage(
            CondState(RuleCondData("domain_suffix")), options, true, refs,
            onDismiss = { pageTarget = null },
            onConfirm = { added ->
                val parent = target.parent
                if (parent != null) {
                    parent.children.add(added)
                } else {
                    // Root was a single condition: wrap both into logical and.
                    val child = CondState(cond.toData())
                    cond.clearRawExtra()
                    cond.key = "logical"; cond.mode = "and"; cond.value = ""
                    cond.invert = false; cond.extraEntries.clear(); cond.children.clear()
                    if (child.key != "none") cond.children.add(child)
                    cond.children.add(added)
                }
                pageTarget = null
            })
        is CondPageTarget.EditExtra -> ExtraConditionPage(target.entry, options, false, refs,
            onDismiss = { pageTarget = null },
            onConfirm = { edited ->
                target.entry.key = edited.key; target.entry.value = edited.value
                target.entry.scalar = edited.scalar; target.entry.invert = edited.invert
                pageTarget = null
            })
        is CondPageTarget.AddExtra -> ExtraConditionPage(
            CondEntryState(CondEntry("domain_suffix", "")), options, true, refs,
            onDismiss = { pageTarget = null },
            onConfirm = { added -> target.parent.extraEntries.add(added); pageTarget = null })
        null -> Unit
    }
    FormScaffold(title, onClose, onDone = { onDone(enabled, remark) }) {
        GroupTitle(groupLabel)
        StashCard {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("已启用", fontSize = 16.sp, color = StashColors.text,
                    modifier = Modifier.weight(1f))
                IosSwitch(enabled) { enabled = it }
            }
            Hairline()
            FormRow("类型",
                if (cond.key == "logical") condDisplayValue(cond) else condTypeLabel(cond.key),
                chevron = true) { showRootTypePicker = true }
        }
        GroupNote(when {
            cond.key == "logical" && cond.mode == "or" -> "任一条件命中时命中。"
            cond.key == "logical" -> "仅当列出的每个条件都匹配时命中。"
            cond.key == "none" -> "无条件，匹配全部流量。"
            else -> conditionMeta[cond.key]?.third?.substringAfter("· ")?.trim() ?: ""
        })
        GroupTitle("值")
        StashCard {
            when {
                cond.key == "logical" -> {
                    if (cond.children.isNotEmpty()) {
                        ConditionRows(cond, 0,
                            onEdit = { pageTarget = CondPageTarget.EditNode(it) },
                            onAddTo = { pageTarget = CondPageTarget.AddNode(it) })
                        Hairline()
                    }
                    AddConditionRow(0) { pageTarget = CondPageTarget.AddNode(cond) }
                }
                cond.key == "none" -> AddConditionRow(0) {
                    pageTarget = CondPageTarget.AddNode(null)
                }
                else -> {
                    ConditionRow(condDisplayValue(cond), condTypeLabel(cond.key), 0,
                        onClick = { pageTarget = CondPageTarget.EditNode(cond) },
                        onLongPress = { cond.restore(RuleCondData("none")) })
                    cond.extraEntries.forEachIndexed { index, entry ->
                        Hairline()
                        ConditionRow(
                            if (entry.value.isBlank()) "未填写" else entry.value.trim(),
                            condTypeLabel(entry.key) + if (entry.invert) "（反选）" else "", 0,
                            onClick = { pageTarget = CondPageTarget.EditExtra(entry) },
                            onLongPress = { cond.extraEntries.removeAt(index) })
                    }
                    Hairline()
                    AddConditionRow(0) { pageTarget = CondPageTarget.AddNode(null) }
                }
            }
        }
        GroupNote(if (cond.key == "logical" && cond.mode == "or")
            "任一条件命中即可。长按条件可删除。"
            else "所有条件都需匹配。长按条件可删除。")
        targetContent()
        GroupTitle("备注")
        StashCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                StashTextField(remark, { remark = it },
                    label = "可选备注，仅保存在本机", singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
        }
        GroupNote("不会写进配置")
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * Prepare an enabled/disabled rule save: mutate [root]'s rule array
 * now, and return the sidecar (disabled list + remark) commit for the
 * caller to run AFTER dispatching the config save. Previously the
 * sidecar was written first (with async apply()), so a failed config
 * save left a disabled copy next to the still-enabled rule, or lost a
 * re-enabled rule from both places. The config write itself is async
 * in the parent with no failure callback, so this ordering plus
 * synchronous commit() and de-duplication is the strongest guarantee
 * available here; a config-write failure after dispatch can still
 * desync the sidecar (needs a save-result callback to fix fully).
 *
 * [rawIndex] is the rule's index in the raw config array (not the
 * filtered object list). [originalRule] identifies the disabled entry
 * being edited, so a double-tap or stale page cannot remove a
 * different entry. Returns null when the disabled entry is already
 * gone/changed — the caller must abort without saving.
 */
private fun prepareRuleSave(
    context: Context, kind: String, root: JSONObject, arrayPath: Pair<String, String>,
    rule: JSONObject, rawIndex: Int?, disabledIndex: Int?, enabled: Boolean,
    remark: String, originalRule: JSONObject?,
): (() -> Unit)? {
    val array = root.ensureObject(arrayPath.first).ensureArray(arrayPath.second)
    val disabled = RuleMetaStore.disabled(context, kind).toMutableList()
    if (disabledIndex != null) {
        val entry = disabled.getOrNull(disabledIndex)
        if (entry == null) return null
        if (originalRule != null && !jsonEquals(entry.rule, originalRule)) return null
    }
    when {
        enabled -> {
            if (disabledIndex != null) {
                val entry = disabled.removeAt(disabledIndex)
                val insertAt = entry.index.coerceIn(0, array.length())
                val rebuilt = JSONArray()
                for (i in 0 until array.length()) {
                    if (i == insertAt) rebuilt.put(rule)
                    rebuilt.put(array.opt(i))
                }
                if (insertAt >= array.length()) rebuilt.put(rule)
                root.ensureObject(arrayPath.first).put(arrayPath.second, rebuilt)
            } else if (rawIndex == null || rawIndex !in 0 until array.length()) {
                array.put(rule)
            } else {
                array.put(rawIndex, rule)
            }
        }
        disabledIndex != null -> {
            val entry = disabled[disabledIndex]
            disabled[disabledIndex] =
                RuleMetaStore.DisabledRule(rule, remark, entry.index, entry.raw)
        }
        else -> {
            if (rawIndex != null && rawIndex in 0 until array.length()) {
                array.remove(rawIndex)
            }
            // De-duplicate: retrying/double-tapping a disable must not
            // stack identical disabled copies.
            val alreadyDisabled = disabled.any {
                it.index == (rawIndex ?: array.length()) && jsonEquals(it.rule, rule)
            }
            if (!alreadyDisabled) {
                disabled.add(RuleMetaStore.DisabledRule(
                    rule, remark, rawIndex ?: array.length()))
            }
        }
    }
    return {
        if (!RuleMetaStore.saveDisabled(context, kind, disabled)) {
            Snack.show("禁用规则保存失败")
        }
        RuleMetaStore.saveRemark(context, kind, rule, remark)
        if (originalRule != null && !jsonEquals(originalRule, rule)) {
            // The remark moved to the edited rule's hash; clear the old.
            RuleMetaStore.saveRemark(context, kind, originalRule, "")
        }
    }
}

// ---------- route rule form ----------
internal val ruleConditionTypes = listOf(
    "domain", "domain_suffix", "domain_keyword", "domain_regex", "ip_cidr", "source_ip_cidr",
    "port", "port_range", "source_port", "source_port_range", "inbound", "network", "protocol",
    "client", "ip_version", "ip_is_private", "source_ip_is_private", "package_name", "package_name_regex",
    "auth_user", "clash_mode", "network_type", "network_is_expensive", "wifi_ssid", "wifi_bssid",
    "preferred_by", "rule_set", "logical",
)
internal val ruleActions = listOf("route", "reject", "sniff", "hijack-dns", "resolve")

@Composable
internal fun RuleForm(
    config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit,
    disabledIndex: Int? = null,
) {
    val context = LocalContext.current
    val disabledEntry = disabledIndex?.let { RuleMetaStore.disabled(context, "route").getOrNull(it) }
    val existing = disabledEntry?.rule ?: index?.let { config.rules.getOrNull(it) }
    val cond = remember {
        CondState(if (existing == null) RuleCondData("logical", mode = "and")
            else parseRuleCond(existing, ruleConditionTypes))
    }
    val existingAction = existing?.optString("action") ?: ""
    // An action the form does not know is preserved with all its
    // fields; only known actions get their fields cleaned up.
    val unknownAction = existingAction.isNotEmpty() && existingAction !in ruleActions
    var action by remember { mutableStateOf(existingAction.ifEmpty { "route" }) }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    LaunchedEffect(Unit) {
        values["outbound"] = existing?.optString("outbound") ?: ""
        values["timeout"] = existing?.optString("timeout") ?: ""
    }
    RulePageScaffold(
        title = if (existing == null) "添加规则" else "编辑规则",
        groupLabel = "规则", cond = cond, options = ruleConditionTypes,
        refs = CondRefOptions(
            ruleSets = ruleSetSelectorOptions(config),
            outbounds = outboundSelectorOptions(config, includeBlock = true),
            inbounds = inboundSelectorOptions(config),
        ),
        initialEnabled = disabledIndex == null,
        initialRemark = disabledEntry?.remark
            ?: existing?.let { RuleMetaStore.remark(context, "route", it) } ?: "",
        onClose = onClose,
        onDone = { enabled, remark ->
            if (!unknownAction && action == "route" &&
                values["outbound"].orEmpty().isBlank()) {
                Snack.show("请选择目标出站"); return@RulePageScaffold
            }
            val root = config.root.deepCopy()
            val rule = existing?.deepCopy() ?: JSONObject()
            ruleConditionTypes.filter { it != "logical" }.forEach { rule.remove(it) }
            rule.remove("type"); rule.remove("mode"); rule.remove("rules"); rule.remove("invert")
            val built = buildRuleCond(cond.toData())
            built.keys().forEach { rule.put(it, built.opt(it)) }
            if (!unknownAction) {
                rule.put("action", action)
                if (action == "route") rule.put("outbound", values["outbound"].orEmpty().trim())
                else rule.remove("outbound")
                if (action == "sniff" || action == "resolve") {
                    val timeout = values["timeout"].orEmpty().trim()
                    if (timeout.isEmpty()) rule.remove("timeout") else rule.put("timeout", timeout)
                } else rule.remove("timeout")
                if (action != "reject") { rule.remove("method"); rule.remove("no_drop") }
                if (action != "sniff") rule.remove("sniffer")
            }
            val rawIndex = if (index == null || disabledIndex != null) null else
                config.root.optJSONObject("route")?.optJSONArray("rules")
                    .rawIndexOfObject(index)
            val commit = prepareRuleSave(context, "route", root, "route" to "rules",
                rule, rawIndex, disabledIndex, enabled, remark, existing)
            if (commit == null) {
                Snack.show("该规则已被修改，请返回刷新")
            } else {
                onSave(root)
                commit()
            }
        },
    ) {
        GroupTitle("目标")
        StashCard {
            if (unknownAction) {
                FormRow("动作", existingAction)
            } else {
                DropdownRow("动作", ruleActions.map { actionMeta[it]?.first ?: it },
                    ruleActions.indexOf(action).coerceAtLeast(0),
                    descriptions = ruleActions.map { actionMeta[it]?.second.orEmpty() },
                    forceFullScreen = true) {
                    action = ruleActions[it]
                }
            }
            if (!unknownAction && action == "route") {
                Hairline()
                SingleRefRow("目标", values["outbound"].orEmpty(),
                    outboundSelectorOptions(config, includeBlock = true)) {
                    values["outbound"] = it
                }
            }
            if (!unknownAction && (action == "sniff" || action == "resolve")) {
                Hairline()
                FieldRows(listOf(FieldSpec("timeout", "超时", placeholder = "如 1s")), values, bools, headers)
            }
        }
        if (unknownAction) GroupNote("未知动作，保存时原样保留其字段。")
    }
}

// ---------- DNS rule form ----------
internal val dnsRuleConditionTypes = listOf(
    "domain", "domain_suffix", "domain_keyword", "domain_regex", "query_type",
    "ip_cidr", "source_ip_cidr", "port", "source_port", "inbound", "network",
    "protocol", "client", "ip_version", "ip_is_private", "source_ip_is_private",
    "package_name", "auth_user", "clash_mode", "network_type", "network_is_expensive",
    "wifi_ssid", "wifi_bssid", "rule_set", "logical",
)
internal val dnsRuleActions = listOf("route", "reject", "predefined", "route-options")

@Composable
internal fun DnsRuleForm(
    config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit,
    disabledIndex: Int? = null,
) {
    val context = LocalContext.current
    val disabledEntry = disabledIndex?.let { RuleMetaStore.disabled(context, "dns").getOrNull(it) }
    val existing = disabledEntry?.rule ?: index?.let { config.dnsRules.getOrNull(it) }
    val cond = remember {
        CondState(if (existing == null) RuleCondData("logical", mode = "and")
            else parseRuleCond(existing, dnsRuleConditionTypes))
    }
    // Legacy rules carry server/outbound with no action; keep editing them
    // as route and write server (unknown fields survive via deepCopy).
    // A present-but-unknown action (e.g. evaluate) is preserved as-is.
    val existingAction = existing?.optString("action") ?: ""
    val unknownAction = existingAction.isNotEmpty() && existingAction !in dnsRuleActions
    var action by remember { mutableStateOf(existingAction.ifEmpty { "route" }) }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    LaunchedEffect(Unit) {
        values["server"] = existing?.optString("server")?.ifEmpty { existing.optString("outbound") } ?: ""
        values["rcode"] = existing?.optString("rcode") ?: ""
        values["rewrite_ttl"] = existing?.optString("rewrite_ttl") ?: ""
        values["client_subnet"] = existing?.optString("client_subnet") ?: ""
        bools["disable_cache"] = existing?.optBoolean("disable_cache") == true
    }
    RulePageScaffold(
        title = if (existing == null) "添加 DNS 规则" else "编辑 DNS 规则",
        groupLabel = "DNS 规则", cond = cond, options = dnsRuleConditionTypes,
        refs = CondRefOptions(
            ruleSets = ruleSetSelectorOptions(config),
            outbounds = outboundSelectorOptions(config, includeBlock = true),
            inbounds = inboundSelectorOptions(config),
        ),
        initialEnabled = disabledIndex == null,
        initialRemark = disabledEntry?.remark
            ?: existing?.let { RuleMetaStore.remark(context, "dns", it) } ?: "",
        onClose = onClose,
        onDone = { enabled, remark ->
            if (!unknownAction && action == "route" &&
                values["server"].orEmpty().isBlank()) {
                Snack.show("请选择目标 DNS 服务器"); return@RulePageScaffold
            }
            val root = config.root.deepCopy()
            val rule = existing?.deepCopy() ?: JSONObject()
            dnsRuleConditionTypes.filter { it != "logical" }.forEach { rule.remove(it) }
            rule.remove("type"); rule.remove("mode"); rule.remove("rules"); rule.remove("invert")
            val built = buildRuleCond(cond.toData())
            built.keys().forEach { rule.put(it, built.opt(it)) }
            if (!unknownAction) {
                rule.put("action", action)
                if (action == "route") {
                    rule.put("server", values["server"].orEmpty().trim())
                    // Legacy outbound was converted to server above.
                    rule.remove("outbound")
                } else {
                    rule.remove("server")
                }
                if (action == "predefined") {
                    val rcode = values["rcode"].orEmpty().trim()
                    if (rcode.isEmpty()) rule.remove("rcode") else rule.put("rcode", rcode)
                } else rule.remove("rcode")
                val ttlText = values["rewrite_ttl"].orEmpty().trim()
                val ttl = ttlText.toIntOrNull()
                when {
                    ttlText.isEmpty() -> rule.remove("rewrite_ttl")
                    ttl != null -> rule.put("rewrite_ttl", ttl)
                    else -> Snack.show("「改写 TTL」不是有效数字，已保留原值")
                }
                val subnet = values["client_subnet"].orEmpty().trim()
                if (subnet.isEmpty()) rule.remove("client_subnet") else rule.put("client_subnet", subnet)
                if (bools["disable_cache"] == true) rule.put("disable_cache", true)
                else if (existing?.has("disable_cache") == true) rule.put("disable_cache", false)
                else rule.remove("disable_cache")
            }
            val rawIndex = if (index == null || disabledIndex != null) null else
                config.root.optJSONObject("dns")?.optJSONArray("rules")
                    .rawIndexOfObject(index)
            val commit = prepareRuleSave(context, "dns", root, "dns" to "rules",
                rule, rawIndex, disabledIndex, enabled, remark, existing)
            if (commit == null) {
                Snack.show("该规则已被修改，请返回刷新")
            } else {
                onSave(root)
                commit()
            }
        },
    ) {
        GroupTitle("目标")
        StashCard {
            if (unknownAction) {
                FormRow("动作", existingAction)
            } else {
                DropdownRow("动作", dnsRuleActions.map { actionMeta[it]?.first ?: it },
                    dnsRuleActions.indexOf(action).coerceAtLeast(0),
                    descriptions = dnsRuleActions.map { actionMeta[it]?.second.orEmpty() },
                    forceFullScreen = true) {
                    action = dnsRuleActions[it]
                }
            }
            if (!unknownAction && action == "route") {
                Hairline()
                SingleRefRow("目标", values["server"].orEmpty(),
                    dnsServerSelectorOptions(config)) { values["server"] = it }
            }
            if (!unknownAction && action == "predefined") {
                Hairline()
                FieldRows(listOf(FieldSpec("rcode", "响应码 rcode", placeholder = "如 NXDOMAIN")), values, bools, headers)
            }
            if (!unknownAction) {
                Hairline()
                FieldRows(listOf(
                    FieldSpec("disable_cache", "禁用缓存", FieldKind.BOOL),
                    FieldSpec("rewrite_ttl", "改写 TTL（秒）", FieldKind.NUMBER),
                    FieldSpec("client_subnet", "客户端子网"),
                ), values, bools, headers)
            }
        }
        if (unknownAction) GroupNote("未知动作，保存时原样保留其字段。")
    }
}

// ---------- rule-set form (Stash style) ----------
@Composable
internal fun RuleSetForm(config: ConfigInfo, index: Int?, onClose: () -> Unit, onSave: (JSONObject) -> Unit) {
    val context = LocalContext.current
    val existing = index?.let { config.ruleSets.getOrNull(it) }
    val existingType = existing?.optString("type") ?: ""
    // Unknown rule-set type: read-only apart from the tag, so
    // url/update_interval are not stripped by an uncomprehending form.
    val unknownType = existing != null && existingType !in setOf("remote", "local", "inline")
    var type by remember { mutableStateOf(if (unknownType) existingType else existingType.ifEmpty { "remote" }) }
    val values = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    val headers = remember { mutableStateMapOf<String, MutableList<Pair<String, String>>>() }
    val specs = listOf(
        FieldSpec("format", "文件格式", FieldKind.ENUM, listOf("source", "binary")),
        FieldSpec("url", "链接", placeholder = "https://example.com/rules.yaml"),
        FieldSpec("path", "文件路径"),
        FieldSpec("update_interval", "更新间隔", placeholder = "如 24h"),
        FieldSpec("download_detour", "下载前置代理"),
    )
    // Inline rule-set content is editable as a JSON array of headless
    // rules; untouched text keeps the original rules object verbatim.
    val initialInlineText = remember {
        existing?.optJSONArray("rules")?.toString(2)?.replace("\\/", "/") ?: "[]"
    }
    var inlineText by remember { mutableStateOf(initialInlineText) }
    LaunchedEffect(Unit) {
        values["tag"] = existing?.optString("tag") ?: ""
        if (!unknownType) loadFields(existing ?: JSONObject(), specs, values, bools, headers)
    }
    FormScaffold(if (existing == null) "添加规则集" else "编辑规则集", onClose, onDone = {
        val newTag = values["tag"].orEmpty().trim()
        if (newTag.isEmpty()) { Snack.show("请填写规则集名称"); return@FormScaffold }
        if (!unknownType && type == "remote" && values["url"].orEmpty().isBlank()) {
            Snack.show("请填写规则集链接"); return@FormScaffold
        }
        if (!unknownType && type == "local" && values["path"].orEmpty().isBlank()) {
            Snack.show("请填写文件路径"); return@FormScaffold
        }
        val inlineRules = if (!unknownType && type == "inline" &&
            inlineText != initialInlineText) {
            val parsed = runCatching { JSONArray(inlineText.trim()) }.getOrNull()
            if (parsed == null || (0 until parsed.length()).any {
                    parsed.optJSONObject(it) == null
                }) {
                Snack.show("直接写入内容必须是 JSON 规则数组")
                return@FormScaffold
            }
            parsed
        } else null
        val root = config.root.deepCopy()
        val ruleSets = root.ensureObject("route").ensureArray("rule_set")
        val ruleSet = existing?.deepCopy() ?: JSONObject()
        if (!unknownType) {
            ruleSet.put("type", type)
            if (type == "inline") {
                if (inlineRules != null) ruleSet.put("rules", inlineRules)
                else if (existingType != "inline") ruleSet.put("rules", JSONArray())
                if (existingType != "inline" && existing != null) {
                    // Conversion to inline: remote/local fields go away.
                    listOf("format", "url", "path", "update_interval", "download_detour")
                        .forEach { ruleSet.remove(it) }
                }
            } else {
                applyFields(ruleSet, specs.filter {
                    when (it.key) {
                        "url", "update_interval", "download_detour" -> type == "remote"
                        else -> true
                    }
                }, values, bools, headers)
                if (existingType == "inline") ruleSet.remove("rules")
                if (type == "local" && existingType == "remote") {
                    listOf("url", "update_interval", "download_detour")
                        .forEach { ruleSet.remove(it) }
                }
            }
        }
        ruleSet.put("tag", newTag)
        if (existing == null) ruleSets.put(ruleSet) else {
            val rawIndex = ruleSets.rawIndexOfObject(index ?: -1)
            ruleSets.putAtRawOrAppend(rawIndex, ruleSet)
        }
        val oldTag = existing?.optString("tag") ?: ""
        if (oldTag.isNotEmpty() && oldTag != newTag &&
            !renameReferences(context, root, oldTag, newTag, "ruleset")) {
            Snack.show("有多个规则集同名「$oldTag」，引用未自动同步")
        }
        onSave(root)
    }) {
        GroupTitle("规则集")
        StashCard {
            FieldRows(listOf(FieldSpec("tag", "名称", placeholder = "必填")), values, bools, headers)
            Hairline()
            if (unknownType) {
                FormRow("类型", existingType.ifEmpty { "（无类型）" })
            } else {
                DropdownRow("类型", listOf("链接", "文件", "直接写入"),
                    listOf("remote", "local", "inline").indexOf(type).coerceAtLeast(0)) {
                    type = listOf("remote", "local", "inline")[it]
                }
            }
            if (!unknownType && type != "inline") {
                val visibleSpecs = specs.filter {
                    when (it.key) {
                        "url", "update_interval", "download_detour" -> type == "remote"
                        else -> true
                    }
                }
                visibleSpecs.forEach { spec ->
                    Hairline()
                    if (spec.key == "download_detour") {
                        SingleRefRow(spec.label, values[spec.key].orEmpty(),
                            outboundSelectorOptions(config)) { values[spec.key] = it }
                    } else {
                        FieldRows(listOf(spec), values, bools, headers)
                    }
                }
            }
        }
        if (unknownType) {
            GroupNote("未知规则集类型，表单不编辑其字段；保存时原样保留，仅名称可改。")
        } else if (type == "inline") {
            GroupTitle("内容")
            StashCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text("规则 JSON（数组）", fontSize = 16.sp, color = StashColors.text)
                    Spacer(Modifier.height(6.dp))
                    StashTextField(
                        inlineText, { inlineText = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 10,
                        label = "[{\"domain_suffix\":[\"example.com\"]}]",
                    )
                }
            }
            GroupNote("每条规则是一个 JSON 对象，如 {\"domain_suffix\":[\"example.com\"]}。")
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- editable list pages ----------
@Composable
internal fun EditableList(
    title: String, items: List<Pair<String, String>>, searchable: Boolean = false, onBack: () -> Unit,
    onAdd: () -> Unit, onEdit: (Int) -> Unit, onDelete: (Int) -> Unit,
    extraActions: List<Pair<String, () -> Unit>> = emptyList(),
    rowActions: List<Pair<String, () -> Unit>> = emptyList(),
    // Called before onDelete; returns an undo action (config snapshot
    // restore) shown in the delete Snackbar, or null for no undo.
    makeUndo: (() -> (() -> Unit)?)? = null,
    // Locally disabled rules (removed from config, kept on device):
    // shown in their own section, tap to edit / re-enable, swipe delete.
    disabledItems: List<Pair<String, String>> = emptyList(),
    onEditDisabled: (Int) -> Unit = {},
    onDeleteDisabled: (Int) -> Unit = {},
) {
    val swipeState = rememberSwipeDeleteState()
    var query by remember { mutableStateOf("") }
    val visible = items.withIndex().filter { (_, item) ->
        query.isBlank() || item.first.contains(query, ignoreCase = true) ||
            item.second.contains(query, ignoreCase = true)
    }
    ListScaffold(title, onBack, onAdd) {
        if (searchable) {
            SearchBar(
                inputField = {
                    InputField(
                        query = query, onQueryChange = { query = it },
                        onSearch = {}, expanded = false, onExpandedChange = {},
                        label = "搜索规则",
                    )
                },
                onExpandedChange = {}, expanded = false,
            ) {}
        }
        Spacer(Modifier.height(12.dp))
        StashCard {
            if (visible.isEmpty()) FormRow(
                if (items.isEmpty()) "暂无内容，点右上 ＋ 添加" else "无匹配结果", "")
            visible.forEachIndexed { position, (index, item) ->
                val (label, value) = item
                if (position > 0) Hairline()
                SwipeDeleteRow(swipeState, key = index, onDelete = {
                    val undo = makeUndo?.invoke()
                    onDelete(index)
                    if (undo != null) Snack.showUndo("已删除", undo)
                }) {
                    Row(Modifier.fillMaxWidth().clickable { onEdit(index) }
                        .padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1.4f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (value.isNotEmpty()) {
                            Spacer(Modifier.width(12.dp))
                            Text(value, fontSize = 15.sp, color = StashColors.secondary, modifier = Modifier.weight(1f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.End)
                        }
                        rowActions.getOrNull(index)?.let { (label, action) ->
                            Text(label, color = StashColors.blue, fontSize = 14.sp,
                                modifier = Modifier.clickable { action() }.padding(start = 12.dp))
                        }
                        Text("  ›", color = Color(0xFFC7C7CC), fontSize = 18.sp)
                    }
                }
            }
        }
        if (disabledItems.isNotEmpty()) {
            GroupTitle("已禁用（仅本机）")
            StashCard {
                disabledItems.forEachIndexed { index, (label, value) ->
                    if (index > 0) Hairline()
                    SwipeDeleteRow(swipeState, key = "disabled-$index",
                        onDelete = { onDeleteDisabled(index) }) {
                        Row(Modifier.fillMaxWidth().clickable { onEditDisabled(index) }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(label, fontSize = 16.sp, color = StashColors.secondary,
                                modifier = Modifier.weight(1.4f), maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            if (value.isNotEmpty()) {
                                Spacer(Modifier.width(12.dp))
                                Text(value, fontSize = 15.sp, color = StashColors.secondary,
                                    modifier = Modifier.weight(1f), maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.End)
                            }
                            Text("  ›", color = Color(0xFFC7C7CC), fontSize = 18.sp)
                        }
                    }
                }
            }
        }
        if (extraActions.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            StashCard {
                extraActions.forEachIndexed { index, (label, action) ->
                    if (index > 0) Hairline()
                    FormRow(label, "", valueColor = StashColors.blue) { action() }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- theme page ----------
@Composable
internal fun ThemePage(onBack: () -> Unit) {
    ListScaffold("主题设置", onBack) {
        GroupTitle("外观")
        StashCard {
            val modes = listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色")
            OverlayDropdownPreference(
                items = modes.map { it.second },
                selectedIndex = modes.indexOfFirst { it.first == ThemeState.mode }.coerceAtLeast(0),
                title = "主题模式",
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
                onSelectedIndexChange = { ThemeState.updateMode(modes[it].first) },
            )
            Hairline()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("使用 Monet 取色", fontSize = 16.sp, color = StashColors.text)
                    Text("按系统壁纸生成配色", fontSize = 13.sp, color = StashColors.secondary)
                }
                IosSwitch(ThemeState.monet) { ThemeState.updateMonet(it) }
            }
            Hairline()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("深色使用纯黑背景", fontSize = 16.sp, color = StashColors.text)
                }
                IosSwitch(ThemeState.pureBlack) { ThemeState.updatePureBlack(it) }
            }
        }
        GroupTitle("主题色")
        StashCard {
            ThemeState.accents.forEachIndexed { index, (label, color) ->
                if (index > 0) Hairline()
                Row(Modifier.fillMaxWidth().clickable { ThemeState.setAccent(index) }
                    .padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(26.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(12.dp))
                    Text(label, fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f))
                    if (ThemeState.accentIndex == index) Text("✓", color = StashColors.blue, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (ThemeState.monet) GroupNote("Monet 开启时配色来自系统壁纸，主题色不生效。")
        GroupTitle("玻璃栏")
        StashCard {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("模糊", fontSize = 16.sp, color = StashColors.text)
                    Text("顶栏与底栏透出背景内容", fontSize = 13.sp, color = StashColors.secondary)
                }
                IosSwitch(ThemeState.blurEnabled) { ThemeState.updateBlurEnabled(it) }
            }
            Hairline()
            val topStyles = listOf("liquid" to "液态玻璃", "opaque" to "不透明")
            OverlayDropdownPreference(
                items = topStyles.map { it.second },
                selectedIndex = topStyles.indexOfFirst { it.first == ThemeState.topBarStyle }.coerceAtLeast(0),
                title = "顶栏样式",
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
                onSelectedIndexChange = { ThemeState.updateTopBarStyle(topStyles[it].first) },
            )
            Hairline()
            val bottomStyles = listOf("floating" to "经典",
                "liquid" to "液态玻璃", "edge" to "贴边")
            OverlayDropdownPreference(
                items = bottomStyles.map { it.second },
                selectedIndex = bottomStyles.indexOfFirst { it.first == ThemeState.bottomBarStyle }.coerceAtLeast(0),
                title = "底栏样式",
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
                onSelectedIndexChange = { ThemeState.updateBottomBarStyle(bottomStyles[it].first) },
            )
        }
        if (!glassBlurSupported()) GroupNote("当前系统版本不支持模糊（需 Android 13+），液态玻璃栏自动回退不透明/经典。")
        GroupTitle("开关")
        StashCard {
            val switchStyles = listOf("normal" to "普通", "liquid" to "液态玻璃")
            OverlayDropdownPreference(
                items = switchStyles.map { it.second },
                selectedIndex = switchStyles.indexOfFirst { it.first == ThemeState.switchStyle }.coerceAtLeast(0),
                title = "开关样式",
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
                onSelectedIndexChange = { ThemeState.updateSwitchStyle(switchStyles[it].first) },
            )
            Hairline()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("预览", fontSize = 16.sp, color = StashColors.text, modifier = Modifier.weight(1f))
                var preview by remember { mutableStateOf(true) }
                IosSwitch(preview) { preview = it }
            }
        }
        GroupTitle("触觉反馈")
        StashCard {
            OverlayDropdownPreference(
                items = listOf("关闭", "标准", "强"),
                selectedIndex = ThemeState.haptic.coerceIn(0, 2),
                title = "触觉反馈",
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
                onSelectedIndexChange = { ThemeState.updateHaptic(it) },
            )
        }
        GroupNote("选择立即生效并保存。")
        Spacer(Modifier.height(24.dp))
    }
}
