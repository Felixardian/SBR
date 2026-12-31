package com.sbr.nativeapp

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

@Composable internal fun EntryList(a: MainActivity, page: Page) {
    val profile = a.profile
    var query by rememberSaveable { mutableStateOf("") }
    var entries by remember(profile, page) { mutableStateOf<List<EntryLabel>?>(null) }
    var error by remember(profile, page) { mutableStateOf(false) }
    var options by remember(profile, page) { mutableStateOf<EntryRef?>(null) }
    var addNode by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(profile, page, revision) {
        if (profile != null) try {
            val raw = a.profileJson(profile.id)
            entries = withContext(Dispatchers.Default) { Document.entries(JSONObject(raw), page) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    val filtered = remember(entries, query) {
        val text = query.trim()
        entries.orEmpty().filter { it.title.contains(text, true) || it.subtitle.contains(text, true) || it.detail.contains(text, true) }
    }
    Column {
        Header(a, when (page) {
            Page.GROUPS -> "策略组管理"
            Page.PROVIDERS -> "节点订阅"
            else -> page.title
        }) {
            Pill(Glyph.REFRESH, "刷新") { error = false; revision++ }
            if (page == Page.NODES) Pill(Glyph.ACTIVITY, "节点测速") { a.open(Page.LATENCY) }
            Pill(Glyph.PLUS, "添加") {
                if (profile == null) a.open(Page.PROFILES)
                else if (page == Page.NODES) addNode = true
                else a.edit(EntryRef(page))
            }
        }
        if (page == Page.PROVIDERS && entries?.isEmpty() == true) {
            ScrollBody(top = 12) {
                Group { FormRow("当前配置没有 Provider。") }
                Hint("保存前会校验配置。")
            }
            return@Column
        }
        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { Search(query, "搜索") { query = it } }
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 24.dp), Alignment.Center) {
                Label(when {
                    error -> "读取失败，请检查配置文件。"
                    profile == null -> "请先选择配置。"
                    entries == null -> "正在加载…"
                    query.isNotBlank() -> "没有匹配的条目"
                    else -> "暂无条目，轻点右上角的加号添加。"
                }, 15, palette.dim, lines = 3)
            }
        } else LazyColumn(Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(filtered) { _, row ->
                SurfacePanel(radius = 16.dp, action = { a.edit(row.ref) }) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Label(row.title, 16)
                            if (row.subtitle.isNotEmpty()) Label(row.subtitle, 12, palette.dim)
                        }
                        if (row.detail.isNotEmpty()) Label(row.detail, 14, palette.primary, modifier = Modifier.widthIn(max = 112.dp))
                        Pill(Glyph.MORE, "条目选项") { options = row.ref }
                    }
                }
            }
            item { Hint("轻点条目可编辑，更多选项中可调整顺序。") }
            item { Gap(20) }
        }
    }
    if (addNode) Dialog({ addNode = false }) {
        Box(Modifier.padding(bottom = 40.dp)) { Group {
            Label("添加代理", 21, modifier = Modifier.padding(20.dp))
            AddOption("手动输入", Glyph.PEN) { addNode = false; a.edit(EntryRef(Page.NODES)) }
            AddOption("从二维码导入", Glyph.QR) { addNode = false; a.open(Page.SCAN) }
            AddOption("编辑配置 JSON", Glyph.DOC) { addNode = false; a.open(Page.RAW) }
        } }
    }
    options?.let { ref ->
        val siblings = entries.orEmpty().map { it.ref }.filter { it.endpoint == ref.endpoint }
        val position = siblings.indexOf(ref)
        ChoiceSheet("调整顺序", { options = null }) {
            listOf(-1 to "上移", 1 to "下移").forEach { (step, label) ->
                val target = siblings.getOrNull(position + step)
                if (target != null && profile != null) FormRow(label, blue = true) {
                    options = null
                    a.saveProfile(profile, done = {}) { raw ->
                        strictObject(raw).apply { Document.move(this, ref, target) }.toString(2)
                    }
                }
            }
            FormRow("编辑", blue = true) { options = null; a.edit(ref) }
        }
    }
}

@Composable private fun AddOption(title: String, icon: Glyph, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = action)
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Mark(icon, 21)
        Spacer(Modifier.width(16.dp))
        Label(title, 16)
    }
}

@Composable internal fun GeneralEditor(a: MainActivity) {
    val profile = a.profile
    var level by remember(profile) { mutableStateOf("") }
    var mode by remember(profile) { mutableStateOf(profile?.info?.preferred.orEmpty()) }
    var menu by remember { mutableStateOf("") }
    var error by remember(profile) { mutableStateOf(false) }
    LaunchedEffect(profile) {
        if (profile == null) return@LaunchedEffect
        try {
            val raw = a.profileJson(profile.id)
            level = withContext(Dispatchers.Default) { JSONObject(raw).optJSONObject("log")?.optString("level") }
                .orEmpty().ifBlank { "info" }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    Column {
        Header(a, "通用") {
            TextAction("保存") {
                if (profile != null && level.isNotEmpty()) {
                    a.saveProfile(profile, mode, done = { if (it && a.page == Page.GENERAL) a.pop() }) { raw ->
                        strictObject(raw).apply { Document.general(this, level, mode) }.toString(2)
                    }
                } else a.message("请先选择可用的配置")
            }
        }
        ScrollBody(top = 16) {
            Caption("行为", 16)
            Group {
                Column(Modifier.padding(16.dp)) {
                    if (mode.isEmpty()) Label("当前配置未设置出站模式", 14, palette.dim)
                    else DropdownField("模式", mode) { menu = "模式" }
                    Gap(12)
                    DropdownField("日志级别", level) { menu = "日志级别" }
                }
            }
            Gap(20)
            Caption("来源", 16)
            Group { FormRow("当前配置", profile?.name.orEmpty(), arrow = true) { a.open(Page.RAW) } }
            Hint(if (error) "无法读取配置" else "出站模式取自配置中的 clash_mode 条件。保存前会由内核校验。")
        }
    }
    if (menu.isNotEmpty()) Dialog({ menu = "" }) {
        Column(Modifier.widthIn(max = 280.dp).padding(bottom = 70.dp).background(palette.card, RoundedCornerShape(20.dp))
            .verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        val modes = menu == "模式"
        (if (modes) profile?.info?.modes.orEmpty() else Document.levels).forEach { option ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
                if (modes) mode = option else level = option
                menu = ""
            }.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(option, 16, modifier = Modifier.weight(1f))
                if (option == (if (modes) mode else level)) Mark(Glyph.CHECK)
            }
        }
        }
    }
}

@Composable internal fun DropdownField(name: String, value: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).border(1.dp, palette.dim.copy(.5f), RoundedCornerShape(12.dp))
        .clickable(onClick = click).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(name, 12, palette.dim)
            Label(value, 16)
        }
        Mark(Glyph.DOWN, 20, palette.dim)
    }
}

@Composable internal fun DnsEditor(a: MainActivity) {
    val info = a.profile?.info
    Column {
        Header(a, "DNS") { Pill(Glyph.PEN, "编辑 JSON") { a.open(Page.RAW) } }
        ScrollBody(top = 16) {
            Caption("服务", 16)
            Group {
                FormRow("查询状态", if (a.running) "运行中" else "未连接")
                Rule(16)
                FormRow("缓存记录", a.state.dnsCache.takeIf { it >= 0 }?.toString() ?: "—", arrow = true) { a.open(Page.DNS) }
                Rule(16)
                FormRow("最近耗时", a.state.dnsMs.takeIf { it >= 0 }?.let { "$it ms" } ?: "—")
            }
            Gap(12)
            Hint("缓存统计来自运行中的隧道，服务器与规则保存在本地配置。")
            Gap(16)
            Caption("名称服务器", 16)
            Group {
                FormRow("DNS 服务器", (info?.dns ?: 0).toString(), Glyph.DNS) { a.open(Page.SERVERS) }
                Rule()
                FormRow("DNS 规则", (info?.dnsRules ?: 0).toString(), Glyph.LIST) { a.open(Page.DNS_RULES) }
            }
            Hint("修改服务器或规则后，保存时会检查整个配置。")
        }
    }
}

private fun fields(section: Page): List<Pair<String, String>> = when (section) {
    Page.GROUPS -> listOf("tag" to "名称", "type" to "类型", "outbounds" to "成员（用逗号分隔）", "default" to "默认出站")
    Page.ROUTES -> listOf("action" to "动作", "outbound" to "出站", "domain_suffix" to "域名后缀（用逗号分隔）")
    Page.DNS_RULES -> listOf("action" to "动作", "server" to "服务器", "domain_suffix" to "域名后缀（用逗号分隔）")
    Page.SERVERS -> listOf("tag" to "名称", "type" to "类型", "server" to "服务器")
    else -> listOf("tag" to "名称", "type" to "类型")
}

@Composable internal fun SourceEditor(a: MainActivity) {
    val page = a.page
    val ref = if (page == Page.RAW) null else a.entry
    val profile = a.profile
    // Raw content must never be stored in a Bundle, event log or navigation route.
    var draft by remember(profile, ref) { mutableStateOf("") }
    var ready by remember(profile, ref) { mutableStateOf(false) }
    var json by remember(ref) { mutableStateOf(ref == null) }
    var dirty by remember(profile, ref) { mutableStateOf(false) }
    var failure by remember(profile, ref) { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val edits = remember(profile, ref) { mutableStateMapOf<String, String>() }
    val isNode = ref?.section == Page.NODES || ref?.section == Page.ENDPOINTS
    var endpoint by remember(profile, ref) { mutableStateOf(ref?.endpoint == true || ref?.section == Page.ENDPOINTS) }
    var memberships by remember(profile, ref) { mutableStateOf(emptyList<Membership>()) }
    var detours by remember(profile, ref) { mutableStateOf(emptyList<String>()) }
    var resolvers by remember(profile, ref) { mutableStateOf(emptyList<String>()) }
    var selected by remember(profile, ref) { mutableStateOf(emptySet<Int>()) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(profile, ref) {
        if (profile == null) return@LaunchedEffect
        try {
            val source = a.profileJson(profile.id)
            val loaded = withContext(Dispatchers.Default) {
                if (ref == null) Triple(source, emptyList<Membership>(), emptyList<String>() to emptyList<String>())
                else {
                    val root = JSONObject(source)
                    val node = if (isNode && ref.index < 0) {
                        (if (endpoint) NodeSchemas.endpoints else NodeSchemas.outbounds).first().initial()
                    } else Document.entry(root, ref)
                    fun tags(array: org.json.JSONArray?) = array.objects()
                        .mapNotNull { (it.opt("tag") as? String)?.takeIf(String::isNotBlank) }
                    val self = node.optString("tag")
                    val refs = (tags(root.optJSONArray("outbounds")) + tags(root.optJSONArray("endpoints")))
                        .filter { it != self }.distinct() to
                        tags(root.optJSONObject("dns")?.optJSONArray("servers")).distinct()
                    Triple(prettyJson(node.toString()),
                        if (isNode) Document.memberships(root, ref) else emptyList(), refs)
                }
            }
            draft = loaded.first
            memberships = loaded.second
            detours = loaded.third.first
            resolvers = loaded.third.second
            selected = loaded.second.filter { it.checked }.map { it.index }.toSet()
            ready = true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failure = "未能读取配置。请返回并重新打开。" }
    }
    fun back() { if (!a.loading) { if (dirty) confirm = "放弃未保存的修改？" else a.pop() } }
    BackHandler { back() }
    fun nodeText(validate: Boolean): String? {
        val obj = JSONObject(draft)
        val spec = NodeSchemas.find(obj.optString("type"), endpoint)
        return try {
            spec.applyEdits(obj, edits, validate, ::strictObject).toString(2)
        } catch (e: Exception) {
            val field = spec.required.find { it.title == e.message }
            val safe = e.message?.takeIf { it.startsWith("端口") || it.startsWith("数值") || it.startsWith("JSON") }
            failure = if (field != null) "请填写${field.title}" else safe ?: "请检查端口、数值和 JSON 设置项。"
            null
        }
    }
    fun updated(): String {
        if (edits.isEmpty()) return draft
        val item = strictObject(draft)
        edits.forEach { (name, value) ->
            if (value.isBlank()) item.remove(name)
            else if (name in listOf("outbounds", "domain_suffix"))
                item.put(name, JSONArray(value.split(',').map { it.trim() }.filter { it.isNotBlank() }))
            else item.put(name, value.trim())
        }
        return item.toString(2)
    }
    fun save(remove: Boolean = false) {
        if (!ready || profile == null || a.loading) return
        val text = if (remove) "" else if (isNode && !json) nodeText(true) ?: return else updated()
        val nodeRef = ref?.copy(endpoint = endpoint)
        val checked = selected
        a.saveProfile(profile, done = { ok ->
            if (ok && page == a.page) a.pop() else if (!ok) failure = "未保存。请检查 JSON 语法、字段类型与引用。"
        }) { original ->
            if (ref == null) text else strictObject(original).apply {
                val value = if (remove) null else strictObject(text)
                if (isNode) Document.saveNode(this, checkNotNull(nodeRef), value, checked)
                else Document.replace(this, ref, value)
            }.toString(2)
        }
    }
    Column {
        val heading = if (ref == null) "编辑" else if (ref.index < 0) "添加" else ref.section.title
        TitleBar(heading, ::back) {
            if (ref != null && ref.index >= 0) Pill(Glyph.TRASH, "删除条目") { confirm = "删除此条目？" }
            if (json) Pill(Glyph.GRIP, "格式化") {
                val snapshot = draft
                scope.launch {
                    try {
                        val formatted = withContext(Dispatchers.Default) { strictObject(snapshot); prettyJson(snapshot) }
                        if (snapshot == draft) { draft = formatted; dirty = true; failure = "" }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failure = "JSON 格式无效，请先修正语法。" }
                }
            }
            TextAction(if (a.loading) "校验中" else "保存") { save() }
        }
        if (failure.isNotEmpty()) Label(failure, 14, palette.primary, modifier = Modifier.padding(16.dp), lines = 3)
        if (!ready) Hint(if (profile == null) "请先选择配置" else "正在读取…")
        else if (json) {
            BasicTextField(draft, { draft = it; dirty = true; failure = "" },
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp)
                    .background(palette.card, RoundedCornerShape(12.dp)).padding(14.dp)
                    .semantics { contentDescription = "sing-box JSON 配置编辑器" },
                enabled = !a.loading, textStyle = TextStyle(color = palette.ink, fontSize = 14.sp,
                    lineHeight = 20.sp, fontFamily = FontFamily.Monospace), cursorBrush = SolidColor(palette.primary))
            Label("sing-box JSON  ·  ${draft.count { it == '\n' } + 1} 行", 12, palette.dim,
                modifier = Modifier.padding(16.dp))
        } else if (ref != null && isNode) {
            val obj = remember(draft) { JSONObject(draft) }
            val spec = NodeSchemas.find(obj.optString("type"), endpoint)
            key(spec.type, endpoint) {
                NodeForm(spec, obj, ref, edits, memberships, selected, detours, resolvers, select = { index ->
                    selected = if (index in selected) selected - index else selected + index
                    dirty = true
                }, changeType = { next ->
                    val tag = edits["tag"] ?: obj.optString("tag")
                    val common = setOf("server", "server_port", "username", "user", "password",
                        "uuid", "private_key", "network", "detour")
                    val retained = (edits + spec.fields.associate { it.key to it.read(obj) }
                        .filterValues(String::isNotBlank))
                        .filterKeys { it in common && next.fields.any { f -> f.key == it } }
                    draft = next.initial().put("tag", tag).toString(2)
                    endpoint = next.endpoint
                    edits.clear()
                    edits.putAll(retained)
                    dirty = true
                    failure = ""
                }, edit = { name, value ->
                    edits[name] = value
                    dirty = true
                    failure = ""
                }, raw = {
                    nodeText(false)?.let {
                        draft = it
                        edits.clear()
                        json = true
                        failure = ""
                    }
                })
            }
        } else if (ref != null) ScrollBody(top = 16) {
            val obj = remember(draft) { JSONObject(draft) }
            Caption("基本信息", 16)
            Group {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    fields(ref.section).forEach { (name, label) ->
                        val old = obj.opt(name)
                        val value = if (old is JSONArray) obj.strings(name).joinToString(", ") else old as? String ?: ""
                        Column {
                            Box {
                                Field(edits[name] ?: value, label) { edits[name] = it; dirty = true; failure = "" }
                                if ((edits[name] ?: value).isNotEmpty()) Label(label, 12, palette.dim,
                                    modifier = Modifier.offset(x = 12.dp, y = (-8).dp).background(palette.card)
                                        .padding(horizontal = 4.dp))
                            }
                        }
                    }
                }
            }
            Gap(20)
            Group {
                FormRow("编辑此条目的 JSON", icon = Glyph.DOC) {
                    draft = updated()
                    edits.clear()
                    json = true
                }
            }
            Hint("表单外的字段会保留。保存时将检查整个配置。")
        }
    }
    if (confirm.isNotEmpty()) Confirm(confirm, "此操作无法撤销。", { confirm = "" }) {
        val deleting = confirm.startsWith("删除")
        confirm = ""
        if (deleting) save(true) else a.pop()
    }
}
