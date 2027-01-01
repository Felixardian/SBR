package com.sbr.nativeapp

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class DnsRow(
    val id: Long, val name: String, val type: Int, val transport: String,
    val ttl: Long, val answers: List<String>, val rcode: Int
) {
    val record get() = when (type) {
        1 -> "A"
        2 -> "NS"
        5 -> "CNAME"
        6 -> "SOA"
        12 -> "PTR"
        15 -> "MX"
        16 -> "TXT"
        28 -> "AAAA"
        33 -> "SRV"
        64 -> "SVCB"
        65 -> "HTTPS"
        else -> "TYPE$type"
    }
    fun matches(q: String) = name.contains(q, true) || transport.contains(q, true) ||
        record.contains(q, true) || answers.any { it.contains(q, true) }
}

internal data class DnsSnapshot(val total: Int, val rows: List<DnsRow>, val next: Int) {
    // A moving MRU can repeat keys between pages. The offset counts raw rows,
    // while display and deletion are keyed by the kernel's insertion id.
    fun append(raw: String): DnsSnapshot {
        val page = JSONObject(raw)
        val count = page.getInt("total")
        val entries = page.getJSONArray("entries")
        require(count >= 0 && entries.length() <= 128 && (entries.length() > 0 || next >= count))
        val fresh = entries.objects().map { row ->
            DnsRow(row.getLong("id").also { require(it > 0) }, row.getString("name"), row.getInt("type"),
                row.optString("transport"), row.getLong("ttl"), row.strings("answers"), row.optInt("rcode"))
        }
        return DnsSnapshot(count, (rows + fresh).distinctBy { it.id }, next + entries.length())
    }
}

@Composable internal fun DnsCachePage(a: MainActivity) {
    val state = a.state
    val session = state.since
    var query by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var limit by remember(session) { mutableIntStateOf(1024) }
    var snapshot by remember(session, state.running) { mutableStateOf(DnsSnapshot(0, emptyList(), 0)) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var removing by remember(session) { mutableStateOf(false) }
    var pending by remember(session) { mutableStateOf<DnsRow?>(null) }
    var flush by remember(session) { mutableStateOf(false) }
    LaunchedEffect(session, state.running, a.ready, revision, limit) {
        failed = false
        loading = false
        if (!state.running || !a.ready) return@LaunchedEffect
        loading = true
        try {
            var result = DnsSnapshot(0, emptyList(), 0)
            do {
                val raw = a.dnsPage(session, result.next)
                result = withContext(Dispatchers.Default) { result.append(raw) }
            } while (result.next < result.total && result.next < limit)
            snapshot = result
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    val visible = remember(query, snapshot) { snapshot.rows.filter { it.matches(query.trim()) } }
    fun remove(row: DnsRow?) {
        if (removing || !state.running) return
        removing = true
        val reload = { removing = false; revision++; Unit }
        a.command(if (row == null) "flush" else "removeDns", session.toString(),
            row?.id?.toString().orEmpty(), failed = reload, done = reload)
    }
    Column {
        Header(a, "DNS 缓存") {
            Pill(Glyph.REFRESH, "刷新缓存") { if (!loading && !removing) revision++ }
            Pill(Glyph.TRASH, "清空 DNS 缓存") {
                if (!state.running) a.message("请先连接 VPN")
                else if (!removing) flush = true
            }
            Pill(Glyph.PEN, "编辑 DNS") { a.open(if (a.profile == null) Page.PROFILES else Page.DNS_EDITOR) }
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Gap(16)
            Search(query, "搜索域名或 IP") { query = it }
            Gap(12)
            if (!state.running) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Label("内存缓存", 14, palette.dim)
                    Label("0 / 0", 14, palette.dim)
                }
                Box(Modifier.fillMaxSize(), Alignment.Center) { Label("连接后可查看", 15, palette.dim) }
            } else Label(when {
                failed -> "读取失败，请刷新重试"
                removing -> "正在清理…"
                loading || !a.ready -> "正在读取…"
                else -> "显示 ${visible.size} 条 · 共 ${snapshot.total} 条缓存记录"
            }, 13, palette.dim, modifier = Modifier.padding(start = 4.dp))
            Gap(12)
            LazyColumn(Modifier.fillMaxWidth().weight(1f).iosOverscroll(),
                flingBehavior = rememberIosFling(),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.running && !loading && !failed && visible.isEmpty()) item {
                    Hint(if (query.isBlank()) "暂无 DNS 记录" else "已读取的记录中没有匹配项")
                }
                items(visible, key = { it.id }) { row ->
                    Group {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Label(row.name, 16, weight = FontWeight.Medium, lines = 3)
                                Gap(4)
                                Label(row.answers.joinToString(" · ").ifEmpty {
                                    if (row.rcode == 0) "无地址记录" else "RCODE ${row.rcode}"
                                }, 14, palette.primary, lines = 6)
                                Gap(4)
                                Label(listOf(row.record, row.transport, "TTL ${row.ttl} s")
                                    .filter { it.isNotBlank() }.joinToString("  ·  "), 12, palette.dim, lines = 2)
                            }
                            Pill(Glyph.TRASH, "清理此记录") { if (!removing) pending = row }
                        }
                    }
                }
                if (snapshot.next < snapshot.total && !loading) item {
                    TextAction("加载更多缓存继续搜索") { limit += 1024 }
                }
                item { Gap(20) }
            }
        }
    }
    pending?.let { row ->
        Confirm("清理此记录？", "${row.name} · ${row.record} · ${row.transport}", { pending = null }) {
            pending = null
            remove(row)
        }
    }
    if (flush) Confirm("清空 DNS 缓存？", "将清理当前隧道的所有缓存，包括搜索结果之外的记录。", { flush = false }) {
        flush = false
        remove(null)
    }
}
