package com.sbr.nativeapp

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// Only project display tags and protocol/provider kinds. Never keep a
// document, provider URL, server address, or authentication options in
// the Compose state. Runtime provider usage (upload/download/total/
// expire) comes from :core rows, never from the document.
data class ProxyGroup(val tag: String, val kind: String, val default: String,
    val members: List<String>, val providers: List<String>, val all: Boolean)
data class ProviderInfo(val tag: String, val kind: String,
    val used: Long = 0, val total: Long = 0)
data class ProxyPreview(val groups: List<ProxyGroup>, val providers: List<ProviderInfo>,
    val types: Map<String, String> = emptyMap())

fun proxyPreview(root: JSONObject): ProxyPreview {
    fun String.tag() = take(96).filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.trim()
    fun JSONObject.name(key: String) = (opt(key) as? String).orEmpty().tag()
    fun JSONObject.tags(key: String): List<String> {
        val list = optJSONArray(key) ?: return emptyList()
        return (0 until list.length()).mapNotNull { (list.opt(it) as? String)?.tag()?.takeIf(String::isNotBlank) }
    }
    val groups = root.optJSONArray("outbounds").objects().mapNotNull { item ->
        val kind = item.name("type")
        if (kind !in setOf("selector", "urltest", "loadbalance")) return@mapNotNull null
        ProxyGroup(item.name("tag").ifBlank { "未命名策略组" }, kind, item.name("default"),
            item.tags("outbounds"), item.tags("providers"), item.optBoolean("use_all_providers"))
    }
    // Protocol kind per member tag, for the node-row subtitle. Provider
    // nodes only exist at runtime, so they simply have no entry here.
    val types = mutableMapOf<String, String>()
    for (key in listOf("outbounds", "endpoints")) {
        for (item in root.optJSONArray(key).objects()) {
            val tag = item.name("tag")
            val kind = item.name("type")
            if (tag.isNotEmpty() && kind.isNotEmpty() &&
                kind !in setOf("selector", "urltest", "loadbalance")) types.putIfAbsent(tag, kind)
        }
    }
    // Traffic fields are not in the config document; used/total stay
    // zero here and the header takes the real numbers from the :core
    // provider rows (ProviderUsage) instead.
    val providers = root.optJSONArray("providers").objects().map { item ->
        ProviderInfo(item.name("tag").ifEmpty { "未命名代理集" }, item.name("type"),
            item.optLong("upload") + item.optLong("download"), item.optLong("total"))
    }
    return ProxyPreview(groups, providers, types)
}

// Expansion is keyed by tag, never by position: reordering or editing
// the config must not move an open card onto a different group.
internal fun toggled(tags: List<String>, tag: String): List<String> =
    if (tag in tags) tags - tag else tags + tag

// Stopped service: point a config group's default at one of its members.
// Returns false when no such group exists, so the caller can refuse to
// save instead of writing an unchanged document back.
internal fun setGroupDefault(root: JSONObject, groupTag: String, member: String): Boolean {
    for (item in root.optJSONArray("outbounds").objects()) {
        if (item.optString("tag") == groupTag &&
            item.optString("type") in setOf("selector", "urltest", "loadbalance")) {
            item.put("default", member)
            return true
        }
    }
    return false
}

// Runtime members belonging to one provider, deduplicated across the
// groups that include them. Each entry keeps its group so the row can
// switch that group's selection.
internal fun providerNodes(tag: String, live: Collection<DelayGroup>): List<Pair<DelayGroup, String>> {
    val seen = mutableSetOf<String>()
    return buildList {
        for (group in live) for (member in group.members) {
            if (member.startsWith("$tag/") && seen.add(member)) add(group to member)
        }
    }
}


// Runtime provider usage as projected by :core (providerRows): positional
// [tag, upload, download, total, expire, updated_at, nodeCount], where -1
// marks "the provider reported no subscription". expire/updated_at are
// Unix seconds; 0 or negative means unknown, never a fabricated date.
internal data class ProviderUsage(
    val tag: String, val upload: Long, val download: Long, val total: Long,
    val expire: Long, val updatedAt: Long, val nodeCount: Int
) {
    val hasSubscription get() = upload >= 0 || download >= 0 || total > 0 || expire > 0
    val used get() = upload.coerceAtLeast(0) + download.coerceAtLeast(0)
    // Null when there is no total to measure against (unlimited/unknown):
    // the tab then shows the used amount with no bar.
    val fraction: Float? get() = if (total > 0) (used.toFloat() / total).coerceIn(0f, 1f) else null

    companion object {
        fun read(row: JSONArray): ProviderUsage = ProviderUsage(
            row.optString(0), row.optLong(1, -1), row.optLong(2, -1), row.optLong(3, -1),
            row.optLong(4, -1), row.optLong(5), row.optInt(6))
    }
}

private val expiryFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val updatedFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm")
// Bounded to 1970..2100: a provider reporting milliseconds (or garbage)
// must hide the date, not crash composition.
internal fun expiryLabel(expire: Long): String? = if (expire !in 1..4_102_444_800) null else
    "到期 " + expiryFormat.format(Instant.ofEpochSecond(expire).atZone(ZoneId.systemDefault()))
internal fun updatedLabel(updatedAt: Long): String? = if (updatedAt !in 1..4_102_444_800) null else
    "更新 " + updatedFormat.format(Instant.ofEpochSecond(updatedAt).atZone(ZoneId.systemDefault()))

@Composable internal fun ProxyPage(a: MainActivity) {
    val profile = a.profile
    var data by remember(profile) { mutableStateOf<ProxyPreview?>(null) }
    var failed by remember(profile) { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(profile, revision) {
        if (profile != null) try { data = a.preview(profile.id); failed = false }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    var live by remember(a.state.since) { mutableStateOf(emptyMap<String, DelayGroup>()) }
    var sort by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(a.state.since, a.ready, revision) {
        if (a.running && a.ready) while (true) {
            live = a.rows("group").map(DelayGroup::read).associateBy { it.name }
            kotlinx.coroutines.delay(if (live.values.any { it.status == "testing" }) 650 else 3000)
        }
    }
    // Provider usage changes on refresh, not per packet: a fixed 3s poll,
    // separate from the group loop so urltest bursts don't multiply it.
    var usage by remember(a.state.since) { mutableStateOf(emptyMap<String, ProviderUsage>()) }
    LaunchedEffect(a.state.since, a.ready, revision) {
        if (a.running && a.ready) while (true) {
            usage = a.rows("provider").map(ProviderUsage::read).associateBy { it.tag }
            kotlinx.coroutines.delay(3000)
        }
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable(profile?.id) { mutableStateOf(arrayListOf<String>()) }
    var openProviders by rememberSaveable(profile?.id) { mutableStateOf(arrayListOf<String>()) }
    var providers by rememberSaveable { mutableStateOf(false) }
    var savingDefault by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(emptySet<String>()) }
    // Optimistic selection: the check mark moves the instant a node
    // is tapped; the core confirms on the next group snapshot, and a
    // failed command rolls the mark back.
    var optimistic by remember(profile?.id, a.state.since) {
        mutableStateOf(emptyMap<String, String>())
    }
    var pendingTests by remember { mutableStateOf(emptySet<String>()) }
    val tick = rememberTick()
    LaunchedEffect(live) {
        optimistic = optimistic.filter { (tag, member) ->
            live[tag]?.selected != member
        }
        pendingTests = pendingTests.filter { live[it]?.status != "testing" }.toSet()
    }
    fun selectNode(group: String, member: String) {
        optimistic = optimistic + (group to member)
        tick()
        a.command("select", group, member,
            failed = { optimistic = optimistic - group },
            done = { revision++ })
    }
    fun testGroup(tag: String) {
        pendingTests = pendingTests + tag
        tick()
        scope.launch {
            kotlinx.coroutines.delay(6000)
            pendingTests = pendingTests - tag
        }
        a.command("urltest", tag, a.state.since.toString(),
            failed = { pendingTests = pendingTests - tag },
            done = { revision++ })
    }
    // Which card's ⋯ menu is open ("group:<tag>" / "provider:<tag>").
    // The old top-bar icon buttons and the floating round button are
    // gone; their actions live in this menu instead.
    var menu by rememberSaveable(profile?.id) { mutableStateOf<String?>(null) }
    val groups = data?.groups.orEmpty()
    val all = groups.isNotEmpty() && groups.all { it.tag in expanded }

    // Page margins follow Flutter (16 / 12 / 16 / 28); the bottom
    // adds clearance for the floating dock that overlays the page,
    // so the last card can still scroll clear of it.
    LazyColumn(Modifier.fillMaxSize().iosOverscroll(), state = list,
        flingBehavior = rememberIosFling(),
        contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Label("代理", 34, weight = FontWeight.Bold) }
        item {
            Segments(listOf("代理", "提供商"), if (providers) 1 else 0) {
                providers = it == 1; menu = null
            }
        }
        if (providers) {
            providerItems(a, data, profile == null, live, usage, optimistic, openProviders, menu,
                setMenu = { menu = it },
                toggle = { openProviders = ArrayList(toggled(openProviders, it)) },
                refreshing = refreshing,
                refresh = { name ->
                    refreshing = refreshing + name
                    a.command("refresh", name,
                        failed = { refreshing = refreshing - name },
                        done = { refreshing = refreshing - name; revision++ })
                },
                select = { group, member -> selectNode(group, member) })
            return@LazyColumn
        }
        if (groups.isEmpty()) item {
            Group(radius = 30) {
                FormRow(when {
                    failed -> "读取失败，请重新选择配置"
                    profile == null -> "选择或创建配置"
                    data == null -> "正在加载…"
                    else -> "添加策略组"
                }) { a.open(if (profile == null || failed) Page.PROFILES else Page.GROUPS) }
            }
        }
        itemsIndexed(groups, key = { index, group -> "$index:${group.tag}" }) { index, group ->
            val show = group.tag in expanded
            val results = if (a.running) live[group.tag] else null
            val members = results?.ordered(sort) ?: group.members
            val selected = if (a.running)
                optimistic[group.tag] ?: results?.selected.orEmpty()
                else group.default.ifBlank { group.members.firstOrNull().orEmpty() }
            val testing = results?.status == "testing" || group.tag in pendingTests
            Group(radius = 30) {
              Column(Modifier.animateContentSize(
                  spring(dampingRatio = 0.88f, stiffness = 250f))) {
                // Header: no icon box, no delay chip, no arrow.
                Row(Modifier.fillMaxWidth().press({
                    expanded = ArrayList(toggled(expanded, group.tag))
                }).semantics { stateDescription = if (show) "已展开" else "已折叠" }
                    .padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Label(group.tag, 16)
                        Label(if (a.running) selected.ifBlank { "自动" }
                            else listOf(group.kind, selected)
                                .filter(String::isNotEmpty).joinToString(" · "),
                            13, palette.dim)
                    }
                    RowAction(if (testing) "测速中…" else "测速",
                        enabled = a.running && !testing) {
                        testGroup(group.tag)
                    }
                    RowAction("⋯", description = "更多操作") {
                        menu = if (menu == "group:${group.tag}") null else "group:${group.tag}"
                    }
                }
                if (menu == "group:${group.tag}") {
                    Rule(16)
                    FormRow("编辑策略组") { menu = null; a.open(Page.GROUPS) }
                    FormRow("节点测速") { menu = null; a.open(Page.LATENCY) }
                    FormRow("定位选中节点") {
                        menu = null
                        if (!show) expanded = ArrayList(expanded + group.tag)
                        // +2 skips the title and segment items.
                        scope.launch { list.animateScrollToItem(index + 2) }
                    }
                    FormRow("远程资源") { menu = null; a.open(Page.RESOURCES) }
                    FormRow(if (all) "全部折叠" else "全部展开") {
                        menu = null
                        expanded = if (all) arrayListOf() else ArrayList(groups.map { it.tag })
                    }
                    FormRow(if (sort) "恢复配置顺序" else "按延迟排序") {
                        menu = null; sort = !sort
                    }
                }
                if (show) {
                    if (results?.status == "failed") Hint("测速失败，请检查连接后重试。", 16)
                    if (results != null && results.total > members.size)
                        Hint("受系统传输限制，仅显示部分成员。", 16)
                    if (members.isEmpty() && group.providers.isEmpty() && !group.all)
                        Hint("暂无成员，点 ⋯ 编辑添加。", 16)
                    members.forEach { member ->
                        val isSelected = member == selected
                        NodeRow(member, data?.types?.get(member).orEmpty(), isSelected, click = {
                            when {
                                a.running && group.kind == "selector" ->
                                    if (!isSelected) selectNode(group.tag, member)
                                a.running -> a.message("此组由内核自动选择")
                                profile == null -> a.message("请先选择配置")
                                isSelected || savingDefault != null -> Unit
                                else -> {
                                    savingDefault = "${group.tag}::$member"
                                    a.saveProfile(profile, done = { ok ->
                                        savingDefault = null
                                        if (ok) revision++
                                    }) { raw ->
                                        val root = strictObject(raw)
                                        check(setGroupDefault(root, group.tag, member)) {
                                            "策略组不存在"
                                        }
                                        root.toString(2)
                                    }
                                }
                            }
                        }) {
                            val ms = results?.delays?.get(member)
                            when {
                                ms != null -> DelayChip(ms)
                                testing -> Label("测速中", 12, palette.dim)
                                a.running && results?.status == "done" ->
                                    Label("未响应", 12, palette.dim)
                                savingDefault == "${group.tag}::$member" ->
                                    Label("保存中…", 12, palette.dim)
                                !a.running && !isSelected -> Label("设为默认", 12, palette.dim)
                            }
                        }
                    }
                    if (!a.running) {
                        group.providers.forEach { ref ->
                            FormRow(ref, "代理集 · 启动后显示节点", arrow = false)
                        }
                        if (group.all)
                            FormRow("全部代理集", "启动后显示节点", arrow = false)
                    }
                    Gap(4)
                }
              }
            }
        }
    }
}

private fun LazyListScope.providerItems(
    a: MainActivity, data: ProxyPreview?, noProfile: Boolean,
    live: Map<String, DelayGroup>, usage: Map<String, ProviderUsage>,
    optimistic: Map<String, String>,
    open: List<String>, menu: String?,
    setMenu: (String?) -> Unit, toggle: (String) -> Unit,
    refreshing: Set<String>, refresh: (String) -> Unit,
    select: (String, String) -> Unit
) {
    val providers = data?.providers.orEmpty()
    item {
        Group(radius = 30) {
            FormRow("＋ 添加代理集", blue = true, arrow = false) {
                if (noProfile) a.open(Page.PROFILES) else a.edit(EntryRef(Page.PROVIDERS))
            }
        }
    }
    if (noProfile) item { Hint("请先创建并选择一个配置。") }
    else if (data == null) item { Hint("正在读取代理集…") }
    else if (providers.isEmpty()) item { Hint("当前配置没有 Provider。") }
    itemsIndexed(providers, key = { index, provider -> "$index:${provider.tag}" }) { _, provider ->
        val name = provider.tag
        val show = name in open
        val nodes = if (a.running) providerNodes(name, live.values) else emptyList()
        val subtitle = listOf(provider.kind,
            if (a.running) "${nodes.size} 节点" else "启动后显示节点"
        ).filter(String::isNotEmpty).joinToString(" · ")
        Group(radius = 30) {
          Column(Modifier.animateContentSize(
              spring(dampingRatio = 0.88f, stiffness = 250f))) {
            Row(Modifier.fillMaxWidth().press({ toggle(name) })
                .semantics { stateDescription = if (show) "已展开" else "已折叠" }
                .padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    Label(name, 16)
                    Label(subtitle, 12, palette.dim)
                    // Subscription usage from :core, only when the
                    // kernel reported it; no invented numbers.
                    val info = if (a.running) usage[name]?.takeIf { it.hasSubscription } else null
                    if (info != null) {
                        Gap(4)
                        Label("已用 ${amount(info.used)}" +
                            (if (info.total > 0) " / ${amount(info.total)}" else "") +
                            (info.fraction?.let { " · ${(it * 100).toInt()}%" } ?: ""),
                            12, palette.dim)
                        info.fraction?.let { fraction ->
                            Gap(6)
                            Box(Modifier.fillMaxWidth().height(5.dp)
                                .clip(CircleShape)
                                .background(palette.dim.copy(.25f))) {
                                Box(Modifier.fillMaxWidth(fraction)
                                    .fillMaxHeight()
                                    .background(palette.primary,
                                        CircleShape))
                            }
                        }
                        val meta = listOfNotNull(expiryLabel(info.expire),
                            updatedLabel(info.updatedAt))
                        if (meta.isNotEmpty()) {
                            Gap(4)
                            Label(meta.joinToString(" · "), 12, palette.dim)
                        }
                    }
                }
                RowAction(if (name in refreshing) "刷新中…" else "刷新",
                    enabled = a.running && name !in refreshing) { refresh(name) }
                RowAction("⋯", description = "更多操作") {
                    setMenu(if (menu == "provider:$name") null else "provider:$name")
                }
            }
            if (menu == "provider:$name") {
                Rule(16)
                FormRow("编辑代理集") { setMenu(null); a.open(Page.PROVIDERS) }
                FormRow("远程资源") { setMenu(null); a.open(Page.RESOURCES) }
            }
            if (show) {
                if (nodes.isEmpty()) {
                    Hint(if (a.running) "节点在代理组内显示。" else "启动后显示节点。", 16)
                    Gap(8)
                }
                nodes.forEach { (group, member) ->
                    val isSelected = member ==
                        (optimistic[group.name] ?: group.selected)
                    val selectable = data?.groups?.firstOrNull { it.tag == group.name }
                        ?.kind == "selector"
                    NodeRow(member.removePrefix("$name/"),
                        listOf(group.name, data?.types?.get(member).orEmpty())
                            .filter(String::isNotEmpty).joinToString(" · "),
                        isSelected, click = {
                            when {
                                selectable && !isSelected -> select(group.name, member)
                                selectable -> Unit
                                else -> a.message("此组由内核自动选择")
                            }
                        }) {
                        val ms = group.delays[member]
                        if (ms != null) DelayChip(ms)
                        else Label(group.label(member), 12, palette.dim)
                    }
                }
                if (nodes.isNotEmpty()) Gap(4)
            }
          }
        }
    }
}

@Composable internal fun LatencyPage(a: MainActivity) {
    var groups by remember(a.state.since) { mutableStateOf<List<DelayGroup>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableStateOf(true) }
    var pending by remember { mutableStateOf(emptySet<String>()) }
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    val testing = groups?.any { it.status == "testing" } == true || pending.isNotEmpty()
    LaunchedEffect(groups) {
        pending = pending.filter { name ->
            groups.orEmpty().firstOrNull { it.name == name }?.status != "testing"
        }.toSet()
    }
    LaunchedEffect(a.state.since, a.ready, revision) {
        if (a.running && a.ready) while (true) {
            groups = a.rows("group").map(DelayGroup::read)
            kotlinx.coroutines.delay(if (groups.orEmpty().any { it.status == "testing" }) 650 else 3000)
        }
    }
    Column {
        Header(a, "节点测速")
        LazyColumn(Modifier.fillMaxSize().iosOverscroll(),
            flingBehavior = rememberIosFling(),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp)) {
            item {
                Segments(listOf("配置顺序", "延迟升序"), if (sort) 1 else 0) { sort = it == 1 }
                Hint("由内核通过组内各成员访问测试地址。仅改变显示顺序，不改写配置。")
                Gap(14)
            }
            if (!a.running) item {
                Group { FormRow(if (a.profile == null) "选择配置" else "连接 VPN 后测速", icon = Glyph.POWER) {
                    a.toggle()
                } }
            } else if (groups == null) item { Hint("正在获取策略组…") }
            else if (groups.isNullOrEmpty()) item {
                Group { FormRow("请先建立策略组", icon = Glyph.LAYERS) { a.open(Page.GROUPS) } }
            }
            if (a.running) groups.orEmpty().forEach { group ->
                item {
                    Gap(12)
                    Group {
                        FormRow(group.name, "${group.delays.size} / ${group.total} 可达", Glyph.LAYERS, Tint.teal, arrow = false)
                        Rule()
                        FormRow(when {
                            group.status == "testing" || group.name in pending -> "测速中…"
                            testing -> "请等待其他组完成"
                            group.status == "failed" -> "测速失败，重试"
                            else -> "手动测速"
                        }, icon = Glyph.ACTIVITY, arrow = false, blue = !testing, click = if (testing) null else ({
                            pending = pending + group.name
                            tick()
                            scope.launch {
                                kotlinx.coroutines.delay(6000)
                                pending = pending - group.name
                            }
                            a.command("urltest", group.name, a.state.since.toString(),
                                failed = { pending = pending - group.name },
                                done = { revision++ })
                        }))
                    }
                    if (group.members.size < group.total) Hint("受系统传输限制，仅展示部分成员。")
                }
                items(group.ordered(sort)) { name ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Label(name, 16, modifier = Modifier.weight(1f))
                        if (name == group.selected) Mark(Glyph.CHECK, 18, palette.mint)
                        Spacer(Modifier.width(12.dp))
                        val ms = group.delays[name]
                        if (ms != null) DelayChip(ms)
                        else Label(group.label(name), 15, palette.dim)
                    }
                    Rule(16)
                }
            }
        }
    }
}
