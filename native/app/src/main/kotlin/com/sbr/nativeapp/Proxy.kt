package com.sbr.nativeapp

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

// Only project display tags. Never keep a document, provider URL, server
// address, or authentication options in the Compose state.
data class ProxyGroup(val tag: String, val kind: String, val default: String,
    val members: List<String>, val providers: List<String>, val all: Boolean)
data class ProxyPreview(val groups: List<ProxyGroup>, val providers: List<String>)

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
    return ProxyPreview(groups, root.optJSONArray("providers").objects().map {
        it.name("tag").ifEmpty { "未命名代理集" }
    })
}

@Composable internal fun ProxyPage(a: MainActivity) {
    val profile = a.profile
    var data by remember(profile) { mutableStateOf<ProxyPreview?>(null) }
    var failed by remember(profile) { mutableStateOf(false) }
    LaunchedEffect(profile) {
        if (profile != null) try { data = a.preview(profile.id) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    var live by remember(a.state.since) { mutableStateOf(emptyMap<String, DelayGroup>()) }
    var sort by rememberSaveable { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(a.state.since, a.ready, revision) {
        if (a.running && a.ready) while (true) {
            live = a.rows("group").map(DelayGroup::read).associateBy { it.name }
            kotlinx.coroutines.delay(if (live.values.any { it.status == "testing" }) 650 else 3000)
        }
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable(profile?.id) { mutableStateOf(intArrayOf()) }
    var providers by rememberSaveable { mutableStateOf(false) }
    var lastMapVisit by rememberSaveable { mutableIntStateOf(a.mapVisits) }
    LaunchedEffect(a.mapVisits) {
        if (lastMapVisit != a.mapVisits) {
            providers = false
            lastMapVisit = a.mapVisits
            list.scrollToItem(0)
        }
    }
    val groups = data?.groups.orEmpty()
    val all = groups.isNotEmpty() && expanded.size == groups.size
    Column {
        TitleBar("代理") {
            Pill(Glyph.ACTIVITY, "节点测速") { a.open(Page.LATENCY) }
            Pill(Glyph.TARGET, "定位选中节点") {
                if (groups.isNotEmpty()) {
                    val index = expanded.firstOrNull() ?: 0
                    if (expanded.isEmpty()) expanded = intArrayOf(index)
                    scope.launch { list.animateScrollToItem(index) }
                } else a.message("暂无策略组")
            }
            Pill(Glyph.CLOUD, "远程资源") { a.open(Page.RESOURCES) }
            Pill(if (all) Glyph.DOWN else Glyph.EXPAND, if (all) "全部折叠" else "全部展开") {
                expanded = if (all) intArrayOf() else groups.indices.toList().toIntArray()
            }
        }
        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Segments(listOf("代理", "提供商"), if (providers) 1 else 0) { providers = it == 1 }
        }
        if (providers) {
            ScrollBody(top = 0) {
                Group {
                    FormRow("添加代理集", icon = Glyph.PLUS) {
                        if (profile == null) a.open(Page.PROFILES) else a.edit(EntryRef(Page.PROVIDERS))
                    }
                    data?.providers.orEmpty().forEach { name ->
                        Rule()
                        FormRow(name, icon = Glyph.CLOUD) { a.open(Page.PROVIDERS) }
                    }
                }
                if (profile == null) Hint("请先创建并选择一个配置。")
                else if (data?.providers.isNullOrEmpty()) Hint("当前配置没有 Provider。")
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (groups.isEmpty()) item {
                Group {
                    FormRow(when {
                        failed -> "读取失败，请重新选择配置"
                        profile == null -> "选择或创建配置"
                        data == null -> "正在加载…"
                        else -> "添加策略组"
                    }, icon = Glyph.LAYERS) { a.open(if (profile == null || failed) Page.PROFILES else Page.GROUPS) }
                }
            }
            itemsIndexed(groups) { index, group ->
                val show = index in expanded
                val results = live[group.tag]
                val members = results?.ordered(sort) ?: group.members
                val selected = if (a.running) results?.selected.orEmpty()
                    else group.default.ifBlank { group.members.firstOrNull().orEmpty() }
                Group {
                    Row(Modifier.fillMaxWidth().heightIn(min = 70.dp).clickable {
                        expanded = if (show) expanded.filterNot { it == index }.toIntArray() else expanded + index
                    }.semantics { stateDescription = if (show) "已展开" else "已折叠" }
                        .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Badge(Glyph.LAYERS)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Label(group.tag, 17, weight = FontWeight.Medium)
                            Label("${group.kind} · ${selected.ifBlank { "自动" }}", 14, palette.dim)
                        }
                        Label(results?.delays?.get(selected)?.let { "$it ms" } ?: members.size.toString(), 12, palette.dim)
                        Spacer(Modifier.width(12.dp))
                        Mark(if (show) Glyph.DOWN else Glyph.NEXT, 24, palette.dim)
                    }
                    if (show) {
                        Rule()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextAction(if (results?.status == "testing") "测速中…" else "手动测速") {
                                a.command("urltest", group.tag, a.state.since.toString()) { revision++ }
                            }
                            TextAction(if (sort) "恢复配置顺序" else "按延迟排序") { sort = !sort }
                        }
                        if (results?.status == "failed") Hint("测速失败，请检查连接后重试。")
                        if (results != null && results.total > members.size) Hint("受系统传输限制，仅显示部分成员。")
                        members.forEach { member ->
                            Rule()
                            FormRow(member, listOfNotNull(
                                if (member == selected) (if (a.running) "已选" else "默认") else null,
                                results?.label(member)
                            ).joinToString(" · "), icon = if (member == selected) Glyph.CHECK else Glyph.GLOBE, arrow = false) {
                                if (!a.running) a.message("连接后可切换节点")
                                else if (group.kind == "selector") a.command("select", group.tag, member) { revision++ }
                                else a.message("此组由内核自动选择")
                            }
                        }
                        if (group.all || group.providers.isNotEmpty()) {
                            Rule()
                            FormRow("代理集", group.providers.joinToString(), Glyph.DOWNLOAD) { a.open(Page.RESOURCES) }
                        }
                        Rule()
                        FormRow("管理策略组", icon = Glyph.PEN) { a.open(Page.GROUPS) }
                    }
                }
            }
        }
    }
}

@Composable internal fun LatencyPage(a: MainActivity) {
    var groups by remember(a.state.since) { mutableStateOf<List<DelayGroup>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableStateOf(true) }
    val testing = groups?.any { it.status == "testing" } == true
    LaunchedEffect(a.state.since, a.ready, revision) {
        if (a.running && a.ready) while (true) {
            groups = a.rows("group").map(DelayGroup::read)
            kotlinx.coroutines.delay(if (groups.orEmpty().any { it.status == "testing" }) 650 else 3000)
        }
    }
    Column {
        Header(a, "节点测速")
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp)) {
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
                            group.status == "testing" -> "测速中…"
                            testing -> "请等待其他组完成"
                            group.status == "failed" -> "测速失败，重试"
                            else -> "手动测速"
                        }, icon = Glyph.ACTIVITY, arrow = false, blue = !testing, click = if (testing) null else ({
                            a.command("urltest", group.name, a.state.since.toString()) { revision++ }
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
                        Label(group.label(name), 15, if (name in group.delays) palette.primary else palette.dim)
                    }
                    Rule(16)
                }
            }
        }
    }
}
