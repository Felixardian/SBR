@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.sbr.nativeapp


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

internal data class ProviderCard(
    val ref: EntryRef, val tag: String, val type: String,
    val interval: String, val groups: List<String>
)

internal fun providerCards(root: JSONObject): List<ProviderCard> {
    val list = root.optJSONArray("providers") ?: return emptyList()
    return buildList {
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            val tag = item.optString("tag").ifBlank { "未命名代理集" }
            val joined = root.optJSONArray("outbounds").objects()
                .filter { group ->
                    group.optString("type") in Document.groupTypes &&
                        (group.opt("use_all_providers") == true ||
                            (0 until (group.optJSONArray("providers")?.length() ?: 0))
                                .any { group.optJSONArray("providers")?.opt(it) == tag })
                }
                .map { it.optString("tag") }.filter(String::isNotBlank)
            add(ProviderCard(EntryRef(Page.PROVIDERS, index), tag,
                item.optString("type").ifBlank { "未知类型" },
                item.optString("update_interval"), joined))
        }
    }
}

@Composable internal fun EntryList(a: MainActivity, page: Page) {
    val profile = a.profile
    var query by rememberSaveable { mutableStateOf("") }
    var entries by remember(profile, page) { mutableStateOf<List<EntryLabel>?>(null) }
    var cards by remember(profile, page) { mutableStateOf<List<ProviderCard>?>(null) }
    var error by remember(profile, page) { mutableStateOf(false) }
    var options by remember(profile, page) { mutableStateOf<EntryRef?>(null) }
    var addNode by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var expanded by rememberSaveable(profile?.id, page) { mutableStateOf(arrayListOf<String>()) }
    var refreshing by remember { mutableStateOf(emptySet<String>()) }
    var live by remember(a.state.since) { mutableStateOf(emptyMap<String, DelayGroup>()) }
    LaunchedEffect(profile, page, revision) {
        if (profile != null) try {
            val raw = a.profileJson(profile.id)
            val parsed = withContext(Dispatchers.Default) {
                val root = JSONObject(raw)
                Document.entries(root, page) to
                    if (page == Page.PROVIDERS) providerCards(root) else null
            }
            entries = parsed.first
            cards = parsed.second
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    LaunchedEffect(page, a.state.since, a.ready, revision) {
        if (page == Page.PROVIDERS && a.running && a.ready) while (true) {
            live = a.rows("group").map(DelayGroup::read).associateBy { it.name }
            delay(3000)
        }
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
        if (page == Page.PROVIDERS && !cards.isNullOrEmpty()) {
            val text = query.trim()
            val visible = cards.orEmpty().filter {
                text.isEmpty() || it.tag.contains(text, true) || it.type.contains(text, true) ||
                    it.groups.any { group -> group.contains(text, true) }
            }
            if (visible.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 24.dp), Alignment.Center) {
                    Label("没有匹配的 Provider", 15, palette.dim)
                }
            } else LazyColumn(Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(visible, key = { _, card -> card.ref.index }) { _, card ->
                    val show = card.tag in expanded
                    val nodes = if (a.running) providerNodes(card.tag, live.values)
                        else emptyList()
                    val subtitle = listOf(card.type,
                        if (card.interval.isBlank()) "手动更新" else "每 ${card.interval} 更新",
                        if (a.running) "${nodes.size} 节点" else "启动后显示节点数")
                        .joinToString(" · ")
                    Group {
                        Row(Modifier.fillMaxWidth().heightIn(min = 70.dp)
                            .clickable { expanded = ArrayList(toggled(expanded, card.tag)) }
                            .semantics { stateDescription = if (show) "已展开" else "已折叠" }
                            .padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Label(card.tag, 16)
                                Label(subtitle, 12, palette.dim)
                            }
                            RowAction(if (card.tag in refreshing) "更新中…" else "立即更新",
                                enabled = a.running && card.tag !in refreshing) {
                                refreshing = refreshing + card.tag
                                a.command("refresh", card.tag,
                                    failed = { refreshing = refreshing - card.tag },
                                    done = { refreshing = refreshing - card.tag; revision++ })
                            }
                            Pill(Glyph.MORE, "条目选项") { options = card.ref }
                            Mark(if (show) Glyph.DOWN else Glyph.NEXT, 24, palette.dim)
                        }
                        if (show) {
                            Rule(16)
                            FormRow("策略组",
                                card.groups.joinToString("、").ifBlank { "未加入" },
                                arrow = false)
                            if (nodes.isEmpty()) {
                                Hint(if (a.running) "节点在代理组内显示。" else "启动后显示节点。")
                                Gap(8)
                            }
                            nodes.forEach { (group, member) ->
                                Rule(16)
                                FormRow(member.removePrefix("${card.tag}/"),
                                    group.label(member), arrow = false)
                            }
                            Rule(16)
                            FormRow("编辑", blue = true) { a.edit(card.ref) }
                        }
                    }
                }
                item { Hint("保存前会校验配置。立即更新需要先连接 VPN。") }
                item { Gap(20) }
            }
        } else if (filtered.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 24.dp), Alignment.Center) {
                Label(when {
                    error -> "读取失败，请检查配置文件。"
                    profile == null -> "请先选择配置。"
                    entries == null -> "正在加载…"
                    query.isNotBlank() -> "没有匹配的条目"
                    else -> "暂无条目，轻点右上角的加号添加。"
                }, 15, palette.dim, lines = 3)
            }
        } else LazyColumn(Modifier.fillMaxWidth().weight(1f).iosOverscroll(),
            flingBehavior = rememberIosFling(),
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
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).press(action)
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Mark(icon, 21)
        Spacer(Modifier.width(16.dp))
        Label(title, 16)
    }
}

@Composable internal fun GeneralEditor(a: MainActivity) {
    val profile = a.profile
    var fields by remember(profile) { mutableStateOf<List<GeneralField>?>(null) }
    var initial by remember(profile) { mutableStateOf<Map<String, Any?>>(emptyMap()) }
    var error by remember(profile) { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<GeneralField?>(null) }
    // Only fields the user actually touched are written back; a null
    // value removes the field so kernel defaults apply again.
    val changes = remember(profile) { mutableStateMapOf<String, Any?>() }
    val texts = remember(profile) { mutableStateMapOf<String, String>() }
    LaunchedEffect(profile) {
        if (profile == null) return@LaunchedEffect
        try {
            val raw = a.profileJson(profile.id)
            val loaded = withContext(Dispatchers.Default) {
                val root = JSONObject(raw)
                fun tags(key: String, parent: JSONObject? = root) =
                    parent?.optJSONArray(key).objects()
                        .mapNotNull { (it.opt("tag") as? String)?.trim()?.takeIf(String::isNotBlank) }
                        .distinct()
                val list = generalFieldList(
                    tags("servers", root.optJSONObject("dns")),
                    tags("outbounds") + tags("endpoints"),
                    Config.summarize(root).modes)
                list to list.associate { it.path to generalValue(root, it.path) }
            }
            fields = loaded.first
            initial = loaded.second
            texts.clear()
            loaded.first.filter { it.kind == GeneralKind.TEXT }.forEach { field ->
                texts[field.path] = (loaded.second[field.path] as? String).orEmpty()
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    fun current(field: GeneralField): Any? =
        if (changes.containsKey(field.path)) changes[field.path] else initial[field.path]
    Column {
        Header(a, "通用") {
            TextAction(if (a.loading) "校验中" else "保存") {
                if (profile == null || fields == null) {
                    a.message("请先选择可用的配置")
                } else {
                    val pending = LinkedHashMap(changes)
                    texts.forEach { (path, text) ->
                        val value = text.trim()
                        val before = (initial[path] as? String).orEmpty()
                        if (value != before) pending[path] = value.ifEmpty { null }
                    }
                    if (pending.isEmpty()) a.message("没有修改")
                    else {
                        val mode = pending["experimental.clash_api.default_mode"] as? String
                        a.saveProfile(profile, mode?.takeIf(String::isNotBlank),
                            done = { if (it && a.page == Page.GENERAL) a.pop() }) { raw ->
                            strictObject(raw).apply { Document.generalFields(this, pending) }
                                .toString(2)
                        }
                    }
                }
            }
        }
        ScrollBody(top = 16) {
            if (error) Hint("无法读取配置")
            else if (profile == null) Hint("请先选择配置")
            else if (fields == null) Hint("正在读取…")
            fields.orEmpty().groupBy { it.section }.forEach { (section, rows) ->
                Caption(section, 16)
                Group {
                    rows.forEachIndexed { i, field ->
                        if (i > 0) Rule(16)
                        when (field.kind) {
                            GeneralKind.BOOL -> SwitchRow(field.title,
                                current(field) == true) { changes[field.path] = it }
                            GeneralKind.ENUM -> {
                                val value = (current(field) as? String).orEmpty()
                                // Keep a hand-written value selectable even
                                // when it is outside the known options.
                                SelectRow(field.title, value) { sheet = field }
                            }
                            GeneralKind.TEXT -> ValueRow(field.title,
                                texts[field.path].orEmpty(), masked = field.masked) {
                                texts[field.path] = it
                            }
                        }
                    }
                }
                Gap(18)
            }
            if (fields != null) {
                Caption("来源", 16)
                Group { FormRow("当前配置", profile?.name.orEmpty(), arrow = true) { a.open(Page.RAW) } }
                Hint("只保存本页修改的字段，清空即移除该字段，未展示字段保持不变。保存前会由内核校验。")
            }
        }
    }
    sheet?.let { field ->
        val value = (current(field) as? String).orEmpty()
        val options = (field.options + value).filter(String::isNotBlank).distinct()
        OptionsSheet(field.title, options, value, clearLabel = "未设置",
            close = { sheet = null }) { chosen ->
            changes[field.path] = chosen.ifEmpty { null }
        }
    }
}

@Composable internal fun DropdownField(name: String, value: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).press(click, scale = 0.985f)
        .border(1.dp, palette.dim.copy(.5f), RoundedCornerShape(12.dp))
        .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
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

internal data class EditorLoad(
    val draft: String,
    val memberships: List<Membership> = emptyList(),
    val detours: List<String> = emptyList(),
    val resolvers: List<String> = emptyList(),
    val candidates: List<RefOption> = emptyList(),
    val providerTags: List<String> = emptyList(),
    val providerGroups: List<ProviderGroup> = emptyList(),
    val original: JSONObject? = null
)

private fun fields(section: Page): List<Pair<String, String>> = when (section) {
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
    val isGroup = ref?.section == Page.GROUPS
    val isProvider = ref?.section == Page.PROVIDERS
    var endpoint by remember(profile, ref) { mutableStateOf(ref?.endpoint == true || ref?.section == Page.ENDPOINTS) }
    var memberships by remember(profile, ref) { mutableStateOf(emptyList<Membership>()) }
    var detours by remember(profile, ref) { mutableStateOf(emptyList<String>()) }
    var resolvers by remember(profile, ref) { mutableStateOf(emptyList<String>()) }
    var candidates by remember(profile, ref) { mutableStateOf(emptyList<RefOption>()) }
    var providerTagList by remember(profile, ref) { mutableStateOf(emptyList<String>()) }
    var providerGroupList by remember(profile, ref) { mutableStateOf(emptyList<ProviderGroup>()) }
    var groupState by remember(profile, ref) { mutableStateOf<GroupFormState?>(null) }
    var providerState by remember(profile, ref) { mutableStateOf<ProviderFormState?>(null) }
    var selected by remember(profile, ref) { mutableStateOf(emptySet<Int>()) }
    val scope = rememberCoroutineScope()
    val savedFeedback = rememberThock()
    LaunchedEffect(profile, ref) {
        if (profile == null) return@LaunchedEffect
        try {
            val source = a.profileJson(profile.id)
            val loaded = withContext(Dispatchers.Default) {
                if (ref == null) EditorLoad(source)
                else {
                    val root = JSONObject(source)
                    val node = if (isNode && ref.index < 0) {
                        (if (endpoint) NodeSchemas.endpoints else NodeSchemas.outbounds).first().initial()
                    } else Document.entry(root, ref)
                    fun tags(array: org.json.JSONArray?) = array.objects()
                        .mapNotNull { (it.opt("tag") as? String)?.takeIf(String::isNotBlank) }
                    val self = node.optString("tag")
                    EditorLoad(
                        draft = prettyJson(node.toString()),
                        memberships = if (isNode) Document.memberships(root, ref) else emptyList(),
                        detours = (tags(root.optJSONArray("outbounds")) +
                            tags(root.optJSONArray("endpoints")))
                            .filter { it != self }.distinct(),
                        resolvers = tags(root.optJSONObject("dns")?.optJSONArray("servers")).distinct(),
                        candidates = if (isGroup) Document.refOptions(root, self) else emptyList(),
                        providerTags = if (isGroup) Document.providerTags(root) else emptyList(),
                        providerGroups = if (isProvider) Document.providerGroups(root, ref)
                            else emptyList(),
                        original = if (isGroup || isProvider) JSONObject(node.toString()) else null)
                }
            }
            draft = loaded.draft
            memberships = loaded.memberships
            detours = loaded.detours
            resolvers = loaded.resolvers
            candidates = loaded.candidates
            providerTagList = loaded.providerTags
            providerGroupList = loaded.providerGroups
            groupState = if (isGroup) loaded.original?.let(::GroupFormState) else null
            providerState = if (isProvider) loaded.original?.let {
                ProviderFormState(it, loaded.providerGroups)
            } else null
            selected = loaded.memberships.filter { it.checked }.map { it.index }.toSet()
            ready = true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failure = "未能读取配置。请返回并重新打开。" }
    }
    fun back() { if (!a.loading) { if (dirty) confirm = "放弃未保存的修改？" else a.pop() } }
    // Claim the predictive-back gesture only when there is something
    // to lose: the page springs back and the prompt appears. Clean
    // editors fall through to the follow-finger pop in MainActivity.
    val guardState by rememberUpdatedState(dirty to a.loading)
    DisposableEffect(a) {
        a.backGuard = {
            val (isDirty, isLoading) = guardState
            if (isDirty && !isLoading) {
                confirm = "放弃未保存的修改？"
                true
            } else false
        }
        onDispose { a.backGuard = null }
    }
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
        val text = when {
            remove -> ""
            isNode && !json -> nodeText(true) ?: return
            isGroup && !json -> {
                val state = groupState ?: return
                state.problem()?.let { failure = it; return }
                state.build().toString(2)
            }
            isProvider && !json -> {
                val state = providerState ?: return
                state.problem()?.let { failure = it; return }
                state.build().toString(2)
            }
            else -> updated()
        }
        val nodeRef = ref?.copy(endpoint = endpoint)
        val checked = selected
        val joined = providerState?.joined ?: emptySet()
        a.saveProfile(profile, done = { ok ->
            if (ok && page == a.page) {
                savedFeedback()
                a.pop()
            } else if (!ok) failure = "未保存。请检查 JSON 语法、字段类型与引用。"
        }) { original ->
            if (ref == null) text else strictObject(original).apply {
                val value = if (remove) null else strictObject(text)
                when {
                    isNode -> Document.saveNode(this, checkNotNull(nodeRef), value, checked)
                    // Rename/membership sync applies even when the entry
                    // was finished in the JSON editor.
                    isGroup -> Document.saveGroup(this, ref, value)
                    isProvider -> Document.saveProvider(this, ref, value, joined)
                    else -> Document.replace(this, ref, value)
                }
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
                Modifier.weight(1f).fillMaxWidth().imeNestedScroll()
                    .padding(horizontal = 12.dp)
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
        } else if (ref != null && isGroup && groupState != null) {
            val state = groupState!!
            val obj = remember(draft) { JSONObject(draft) }
            GroupForm(state, obj, candidates, providerTagList,
                edit = { dirty = true; failure = "" },
                raw = {
                    val problem = state.problem()
                    if (problem != null) failure = problem
                    else { draft = state.build().toString(2); json = true; failure = "" }
                })
        } else if (ref != null && isProvider && providerState != null) {
            val state = providerState!!
            val obj = remember(draft) { JSONObject(draft) }
            ProviderForm(state, obj, ref.index < 0, providerGroupList,
                edit = { dirty = true; failure = "" },
                raw = {
                    val problem = state.problem()
                    if (problem != null) failure = problem
                    else { draft = state.build().toString(2); json = true; failure = "" }
                })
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
