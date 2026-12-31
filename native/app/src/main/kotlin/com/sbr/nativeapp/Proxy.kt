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

@Composable internal fun ProxyPage(a: MainActivity, page: Page) {
    val id = a.profile?.id
    var data by remember(id) { mutableStateOf<ProxyPreview?>(null) }
    var failed by remember(id) { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(id, revision) {
        failed = false
        if (id != null) try {
            data = a.preview(id)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val root = page == Page.PROXY
    val providers = if (root) a.providersTab else page == Page.PROVIDERS
    val preview = data
    Column {
        if (!root) Header(a, page.title) {
            Pill(Glyph.REFRESH, "刷新") { revision++ }
            Chip("添加", true) { a.message("当前仅支持预览本地配置") }
        }
        var query by remember { mutableStateOf("") }
        if (!root && !providers) Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Search(query, "搜索策略组") { query = it }
        }
        key(id, providers) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(16.dp, if (root) 12.dp else 6.dp, 16.dp, 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (root) {
                    item { Label("代理", 34, weight = FontWeight.Bold) }
                    item { Segments(listOf("代理", "提供商"), if (providers) 1 else 0) { a.providersTab = it == 1 } }
                }
                if (providers && root) item {
                    Group {
                        FormRow("＋ 添加代理集", blue = true,
                            click = if (id == null) null else ({ a.open(Page.PROVIDERS) }))
                    }
                }
                when {
                    failed -> item { Hint("配置读取失败，请重新选择配置。") }
                    id != null && preview == null -> item { Hint("正在读取配置…") }
                    providers && id == null -> item { Group { Label("请先创建并选择一个配置。", 15, palette.dim, modifier = Modifier.padding(18.dp)) } }
                    providers -> {
                        val names = preview?.providers.orEmpty()
                        if (names.isEmpty() && !root) item { Group { FormRow("当前配置没有 Provider。") } }
                        items(names) { name ->
                            Group { FormRow(name, icon = Glyph.DOWNLOAD, tint = Tint.teal, arrow = root,
                                click = if (root) ({ a.open(Page.PROVIDERS) }) else null) }
                        }
                    }
                    preview == null || preview.groups.isEmpty() -> item {
                        Group { FormRow("暂无策略组，在可视化编辑器添加") }
                    }
                    else -> {
                        itemsIndexed(preview.groups.filter { it.tag.contains(query.trim(), true) }) { index, group ->
                            var expanded by rememberSaveable(id, index, group.tag) { mutableStateOf(false) }
                            Group {
                                Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }
                                    .semantics { stateDescription = if (expanded) "已展开" else "已折叠" }
                                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f).padding(vertical = if (root) 8.dp else 4.dp)) {
                                        Label(group.tag, 16)
                                        Label(listOf(group.kind, if (root) group.default else "成员 ${group.members.size}").filter(String::isNotBlank)
                                            .joinToString(" · "), 13, palette.dim)
                                    }
                                    if (root) Box(Modifier.size(64.dp, 48.dp).clickable { a.open(Page.GROUPS) }
                                        .semantics { contentDescription = "管理策略组" }, Alignment.Center) {
                                        Label("⋯", 17, palette.primary)
                                    }
                                }
                                if (expanded) {
                                    if (group.members.isEmpty() && !group.all && group.providers.isEmpty()) {
                                        Rule(32)
                                        FormRow("暂无成员，点 ⋯ 编辑添加")
                                    }
                                    group.members.forEach { member ->
                                        Rule(32)
                                        Member(member, member == group.default)
                                    }
                                    group.providers.forEach { ref ->
                                        Rule(32)
                                        FormRow(ref, "代理集 · 启动后显示节点")
                                    }
                                    if (group.all) { Rule(32); FormRow("全部代理集", "启动后显示节点") }
                                }
                            }
                        }
                    }
                }
                if (!root && id != null) item { Hint("仅显示本地配置，不写入配置或切换运行中的节点。") }
            }
        }
    }
}

@Composable private fun Member(name: String, selected: Boolean) {
    val p = palette
    val shape = RoundedCornerShape(12.dp)
    val ring = if (selected) Modifier.border(1.dp, p.primary.copy(.55f), shape) else Modifier
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(shape)
        .background(if (selected) p.primary.copy(.15f) else p.dim.copy(.06f)).then(ring)
        .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(20.dp)) { if (selected) Mark(Glyph.CHECK, 15) }
        Label(name, 15, weight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f))
        Label(if (selected) "默认 · 只读" else "只读", 12, p.dim)
    }
}
