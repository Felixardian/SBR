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
    var live by remember(a.state.since) { mutableStateOf(emptyMap<String,String>()) }
    LaunchedEffect(a.state.since, a.ready) {
        if (a.running && a.ready) while (true) {
            live = a.rows("group").associate { it.optString(0) to it.optString(1) }
            kotlinx.coroutines.delay(3000)
        }
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable(profile?.id) { mutableStateOf(intArrayOf()) }
    val groups = data?.groups.orEmpty()
    val all = groups.isNotEmpty() && expanded.size == groups.size
    Column {
        TitleBar("代理") {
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
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(16.dp, 20.dp, 16.dp, 28.dp),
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
                val selected = if (a.running) live[group.tag].orEmpty()
                    else group.default.ifBlank { group.members.firstOrNull().orEmpty() }
                Group {
                    Row(Modifier.fillMaxWidth().heightIn(min = 92.dp).clickable {
                        expanded = if (show) expanded.filterNot { it == index }.toIntArray() else expanded + index
                    }.semantics { stateDescription = if (show) "已展开" else "已折叠" }
                        .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Badge(Glyph.LAYERS)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Label(group.tag, 17, weight = FontWeight.Medium)
                            Label(selected.ifBlank { "自动" }, 14)
                            Label("${group.kind} · ${group.members.size} 项", 12, palette.dim)
                        }
                        Label(group.members.size.toString(), 12, palette.dim)
                        Spacer(Modifier.width(12.dp))
                        Mark(if (show) Glyph.DOWN else Glyph.NEXT, 24, palette.dim)
                    }
                    if (show) {
                        group.members.forEach { member ->
                            Rule()
                            FormRow(member, when {
                                member != selected -> ""
                                a.running -> "已选"
                                else -> "默认"
                            }, icon = if (member == selected) Glyph.CHECK else Glyph.GLOBE, arrow = false) {
                                if (!a.running) a.message("连接后可切换节点")
                                else if (group.kind == "selector") a.command("select", group.tag, member) { live = live + (group.tag to member) }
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
