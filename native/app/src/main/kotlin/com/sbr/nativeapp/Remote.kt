@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.sbr.nativeapp


import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

internal fun remoteAddress(raw: String): String {
    val input = raw.trim()
    require(input.length in 1..300)
    val explicit = "://" in input
    val uri = URI(if (explicit) input else "https://$input")
    require(uri.scheme.lowercase() in setOf("https", "http"))
    require(uri.rawUserInfo == null && uri.rawQuery == null && uri.fragment == null)
    require(uri.rawPath.isNullOrEmpty() || uri.rawPath == "/")
    require(uri.port in 1..65535 || explicit && uri.port == -1 && !uri.rawAuthority.endsWith(':'))
    val host = validHost(requireNotNull(uri.host)).lowercase()
    return uri.scheme.lowercase() + "://" + (if (':' in host) "[$host]" else host) +
        (if (uri.port > 0) ":${uri.port}" else "")
}

internal data class ServerInfo(val id: String, val name: String, val address: String, val protected: Boolean)

// UI receives only labels and a presence bit. Credentials are never placed in saved state.
internal class ServerBook(context: Context, alias: String = "rsbox.servers.v1") {
    private val vault = LocalVault(context, alias)
    private companion object { val lock = Any() }
    private fun rows() = vault.read()?.getJSONArray("servers").objects()
    private fun write(rows: List<JSONObject>) {
        if (rows.isEmpty()) vault.clear()
        else vault.save(JSONObject().put("servers", JSONArray(rows)))
    }
    fun list(): List<ServerInfo> = synchronized(lock) {
        rows().map { ServerInfo(it.getString("id"), it.getString("name"), it.getString("address"),
            it.optString("secret").isNotEmpty()) }
    }
    fun update(id: String?, name: String, raw: String, secret: String, clear: Boolean) = synchronized(lock) {
        val address = remoteAddress(raw)
        require(name.length <= 128 && name.none { it.isISOControl() || it.category == CharCategory.FORMAT })
        require(secret.length <= 4096 && secret.none(Char::isISOControl))
        val current = rows().toMutableList()
        val row = if (id == null) {
            require(current.size < 32)
            JSONObject().put("id", UUID.randomUUID().toString()).also { current.add(it) }
        } else current.single { it.getString("id") == id }
        require(current.none { it !== row && it.getString("address") == address })
        if (clear || row.optString("address") != address) row.remove("secret")
        if (!clear && secret.isNotEmpty()) row.put("secret", secret)
        row.put("name", name.trim()).put("address", address)
        write(current)
    }
    fun remove(id: String) = synchronized(lock) {
        val rows = rows()
        check(rows.any { it.getString("id") == id })
        write(rows.filterNot { it.getString("id") == id })
    }
}

@Composable internal fun RemotePage(a: MainActivity) {
    val book = remember { ServerBook(a.applicationContext) }
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    var list by remember { mutableStateOf(emptyList<ServerInfo>()) }
    var editing by remember { mutableStateOf<ServerInfo?>(null) }
    var delete by remember { mutableStateOf<ServerInfo?>(null) }
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var clear by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    fun edit(item: ServerInfo?) {
        editing = item
        name = item?.name.orEmpty()
        address = item?.address.orEmpty()
        secret = ""
        clear = false
        error = ""
    }
    fun perform(modify: (() -> Unit)? = null) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                list = withContext(Dispatchers.IO) { modify?.invoke(); book.list() }
                error = ""
                if (modify != null) { edit(null); scroll.animateScrollTo(0) }
            } catch (e: CancellationException) { throw e }
            catch (_: IllegalArgumentException) { error = "请检查地址、端口和重复记录，最多保存 32 台服务器。" }
            catch (_: Exception) { error = "无法读写加密记录，请检查设备密钥库后刷新。" }
            finally { busy = false }
        }
    }
    LaunchedEffect(book) { perform() }
    Column {
        Header(a, "远程控制") { Pill(Glyph.REFRESH, "刷新") { perform() } }
        Column(Modifier.fillMaxSize().imeNestedScroll().iosOverscroll()
            .verticalScroll(scroll, flingBehavior = rememberIosFling())
            .padding(horizontal = 16.dp, vertical = 12.dp)) {
            Group {
                Label("可在本机加密保存和编辑服务器。当前内核尚未提供远程控制连接，节点切换与测速仅作用于本机。",
                    14, palette.dim, modifier = Modifier.padding(16.dp), lines = 6)
            }
            Section("服务器")
            Group {
                if (list.isEmpty()) FormRow(if (busy) "读取中…" else "暂无远程服务器")
                list.forEachIndexed { i, item ->
                    if (i > 0) Rule(16)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).press(if (busy) null else ({ edit(item); scope.launch { scroll.animateScrollTo(scroll.maxValue) } }))
                            .padding(16.dp)) {
                            Label(item.name.ifBlank { item.address }, 16)
                            Label(if (item.protected) "已配置密钥 · 未连接" else "无密钥 · 未连接", 13, palette.dim)
                        }
                        Pill(Glyph.TRASH, "删除服务器") { if (!busy) delete = item }
                    }
                }
            }
            Section(if (editing == null) "添加服务器" else "编辑服务器")
            Group {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Label("名称", 14, palette.dim)
                    Gap(6)
                    Field(name, "名称（可选）") { if (!busy) name = it }
                    Gap(10)
                    Label("服务器地址", 14, palette.dim)
                    Gap(6)
                    Field(address, "地址（host:port 或 HTTP(S) URL）") { if (!busy) address = it }
                    Gap(10)
                    Label("访问密钥", 14, palette.dim)
                    Gap(6)
                    Field(secret, "密钥（可选）", masked = true) { if (!busy) { secret = it; clear = false } }
                    if (editing?.protected != true) {
                        Hint("密钥用 Android Keystore 加密保存。留空也可添加服务器。")
                    }
                    if (editing?.protected == true) {
                        Hint("留空保留原密钥。更换地址将清除原密钥。")
                        FormRow("清除已保存的密钥", if (clear) "是" else "否") {
                            if (!busy) { clear = !clear; secret = "" }
                        }
                    }
                    if (error.isNotEmpty()) Hint(error)
                    Gap(20)
                    ToolButton(if (busy) "处理中…" else "保存服务器", !busy) {
                        val id = editing?.id
                        perform { book.update(id, name, address, secret, clear) }
                    }
                    if (editing != null) TextAction("取消编辑") { if (!busy) edit(null) }
                }
            }
            Hint("点按记录可编辑。服务器地址和密钥仅保存在此设备，不随配置导出。")
            Gap(20)
        }
    }
    delete?.let { item ->
        Confirm("删除远程服务器？", "将同时删除该服务器的密钥。", { delete = null }) {
            delete = null
            perform { book.remove(item.id) }
        }
    }
}
