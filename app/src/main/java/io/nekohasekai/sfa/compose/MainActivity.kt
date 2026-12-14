package io.nekohasekai.sfa.compose

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.backend.model.Group
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.Profile
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.flutter.BoxHost
import io.nekohasekai.sfa.flutter.BoxProfiles
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    internal lateinit var host: BoxHost
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        host = BoxHost(applicationContext) { method, arg ->
            if (method == "permission.vpn" || method == "activity.start") {
                (arg as? Intent)?.let { startActivity(it) }
            }
            true
        }
        host.updateForeground(true)
        ThemeState.load(applicationContext)
        setContent {
            val dark = StashColors.dark
            MiuixTheme(colors = if (dark) darkColorScheme(primary = ThemeState.accent)
                else lightColorScheme(primary = ThemeState.accent)) { App(host) }
        }
    }
    override fun onResume() { super.onResume(); if (::host.isInitialized) host.updateForeground(true) }
    override fun onPause() { super.onPause(); if (::host.isInitialized) host.updateForeground(false) }
}

class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, MainActivity::class.java).apply { action = intent.action; data = intent.data })
        finish()
    }
}

internal data class ConfigInfo(
    val root: JSONObject = JSONObject(),
    val nodes: List<JSONObject> = emptyList(),
    val groups: List<JSONObject> = emptyList(),
    val providers: List<JSONObject> = emptyList(),
    val rules: List<JSONObject> = emptyList(),
    val ruleSets: List<JSONObject> = emptyList(),
    val dnsServers: List<JSONObject> = emptyList(),
)

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun parseConfig(content: String): ConfigInfo {
    val root = runCatching { JSONObject(content) }.getOrElse { JSONObject() }
    val outbounds = root.optJSONArray("outbounds").objects()
    val groupTypes = setOf("selector", "urltest", "loadbalance")
    return ConfigInfo(
        root = root,
        nodes = outbounds.filter { it.optString("type") !in groupTypes && it.optString("type") !in setOf("direct", "block", "dns") },
        groups = outbounds.filter { it.optString("type") in groupTypes },
        providers = root.optJSONArray("providers").objects(),
        rules = root.optJSONObject("route")?.optJSONArray("rules").objects(),
        ruleSets = root.optJSONObject("route")?.optJSONArray("rule_set").objects(),
        dnsServers = root.optJSONObject("dns")?.optJSONArray("servers").objects(),
    )
}

private val ruleConditionKeys = listOf(
    "inbound", "ip_version", "network", "auth_user", "protocol", "client",
    "domain", "domain_suffix", "domain_keyword", "domain_regex",
    "source_ip_cidr", "source_ip_is_private", "ip_cidr", "ip_is_private",
    "source_port", "source_port_range", "port", "port_range",
    "process_name", "process_path", "package_name", "package_name_regex",
    "clash_mode", "network_type", "network_is_expensive", "wifi_ssid", "wifi_bssid",
    "preferred_by", "rule_set", "invert",
)

private fun ruleValueText(value: Any?): String =
    value?.toString()?.removeSurrounding("[", "]")?.replace("\"", "") ?: ""

private fun ruleSummary(rule: JSONObject): String {
    if (rule.optString("type") == "logical") {
        val mode = rule.optString("mode", "and")
        val subs = rule.optJSONArray("rules").objects()
        val inner = subs.joinToString("; ") { ruleSummary(it) }
        return "LOGICAL $mode" + if (inner.isNotEmpty()) " · $inner" else ""
    }
    val parts = ruleConditionKeys.filter { rule.has(it) }
        .map { "${it.uppercase()} ${ruleValueText(rule.opt(it))}" }
    return if (parts.isEmpty()) "RULE" else parts.joinToString(" · ")
}

internal fun ruleLabel(rule: JSONObject): String {
    val target = rule.optString("outbound").ifEmpty { rule.optString("action") }
    return "${ruleSummary(rule)}  $target"
}

/** Legacy default profile was created with an English name; show Chinese. */
private fun displayProfileName(name: String): String =
    if (name == "Profile file") "默认配置" else name

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(host: BoxHost) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by host.serviceStatus.collectAsState()
    val groupsVm: GroupsViewModel = viewModel()
    val groupsState by groupsVm.uiState.collectAsState()
    LaunchedEffect(status) { groupsVm.updateServiceStatus(status) }
    var tab by remember { mutableIntStateOf(0) }
    var profiles by remember { mutableStateOf<List<Profile>>(emptyList()) }
    // Never read Settings (Room) during composition: the data store is
    // initialized asynchronously on IO, and a synchronous DAO read on the
    // main thread throws IllegalStateException, crashing on launch.
    var selectedId by remember { mutableLongStateOf(-1L) }
    var config by remember { mutableStateOf(ConfigInfo()) }
    var showProfiles by remember { mutableStateOf(false) }
    var showEditor by remember { mutableStateOf(false) }
    var listPage by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    var page by remember { mutableStateOf<String?>(null) }
    var form by remember { mutableStateOf<Pair<String, Int?>?>(null) }
    val testingGroups = remember { mutableStateMapOf<String, Long>() }
    val profilesApi = remember { BoxProfiles(applySelected = { host.applyProfile() }) }
    fun toast(text: String) { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    suspend fun reload() {
        runCatching {
          withContext(Dispatchers.IO) {
            Settings.dataStore.initialize()
            runCatching { profilesApi.ensureDefault() }
            val list = ProfileManager.list()
            var selected = Settings.selectedProfile
            if (list.none { it.id == selected }) {
                selected = list.firstOrNull()?.id ?: -1L
                if (selected != -1L) Settings.saveProfileSelection(selected)
            }
            val content = list.firstOrNull { it.id == selected }
                ?.let { runCatching { File(it.typed.path).readText() }.getOrDefault("{}") } ?: "{}"
            withContext(Dispatchers.Main) { profiles = list; selectedId = selected; config = parseConfig(content) }
          }
        }.onFailure { toast(it.message ?: "加载配置失败") }
    }
    fun saveRoot(root: JSONObject) {
        val profile = profiles.firstOrNull { it.id == selectedId } ?: run { toast("无选中配置"); return }
        scope.launch {
            runCatching { profilesApi.save(mapOf("id" to profile.id, "name" to profile.name, "content" to root.toString())) }
                .onSuccess { toast("已保存"); form = null; reload() }
                .onFailure { toast(it.message ?: "保存失败") }
        }
    }
    LaunchedEffect(Unit) { runCatching { host.initialize() }; reload() }
    val selectedProfile = profiles.firstOrNull { it.id == selectedId }
    Box(Modifier.fillMaxSize().background(StashColors.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> HomePage(displayProfileName(selectedProfile?.name ?: "配置"), status, config, groupsState.groups,
                        onProfiles = { showProfiles = true },
                        onToggleService = { if (status == Status.Started) host.stopService() else host.startService() },
                        onOpenList = { t, i -> listPage = t to i },
                        onOpenPage = { page = it },
                        onToggleSwitch = { title, value ->
                            val root = config.root.deepCopy()
                            val experimental = root.ensureObject("experimental")
                            when (title) {
                                "模块" -> experimental.optJSONArray("modules").toObjects()
                                    .forEach { it.put("enabled", value) }
                                "改写" -> experimental.ensureObject("http_rewrite").put("enabled", value)
                                "MitM" -> experimental.ensureObject("mitm").put("enabled", value)
                                else -> experimental.ensureObject("scripts").put("enabled", value)
                            }
                            saveRoot(root)
                        },
                        onMode = { label ->
                            val mode = when (label) { "全局" -> "global"; "直连" -> "direct"; else -> "rule" }
                            if (status == Status.Started) scope.launch(Dispatchers.IO) {
                                runCatching { Libbox.newStandaloneCommandClient().setClashMode(mode) }
                                    .onFailure { withContext(Dispatchers.Main) { toast("模式下发失败：${it.message}") } }
                            }
                            val root = config.root.deepCopy()
                            root.ensureObject("experimental").ensureObject("clash_api").put("default_mode", mode)
                            saveRoot(root)
                        })
                    1 -> ProxiesPage(config, groupsState.groups, status,
                        testingGroups = testingGroups,
                        onTest = { tag ->
                            testingGroups[tag] = System.currentTimeMillis()
                            scope.launch(Dispatchers.IO) {
                                runCatching { Libbox.newStandaloneCommandClient().urlTest(tag) }
                                    .onFailure { withContext(Dispatchers.Main) { toast(it.message ?: "测速失败") } }
                                kotlinx.coroutines.delay(15000)
                                withContext(Dispatchers.Main) { testingGroups.remove(tag) }
                            }
                        },
                        onEditGroup = { tag ->
                            form = "group" to config.groups.indexOfFirst { it.optString("tag") == tag }.takeIf { it >= 0 }
                        },
                        onEditProvider = { form = "provider" to it },
                        onAddProvider = { form = "provider" to null }) { group, node ->
                        scope.launch(Dispatchers.IO) {
                            runCatching { Libbox.newStandaloneCommandClient().selectOutbound(group, node) }
                                .onFailure { withContext(Dispatchers.Main) { toast(it.message ?: "选择失败") } }
                        }
                    }
                    else -> ToolsPage(onTheme = { page = "theme" }) { t, i -> listPage = t to i }
                }
            }
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 48.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(999.dp)).background(StashColors.card).padding(6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                listOf("首页" to "▦", "代理" to "◎", "工具" to "⚒").forEachIndexed { index, (label, icon) ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(999.dp))
                            .background(if (tab == index) StashColors.blue.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable { tab = index }.padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(icon, color = if (tab == index) StashColors.blue else StashColors.secondary, fontSize = 18.sp)
                        Text(label, color = if (tab == index) StashColors.blue else StashColors.secondary, fontSize = 12.sp)
                    }
                }
            }
        }
    }
    if (showProfiles) {
        ProfileSheet(profiles, selectedId, profilesApi,
            onDismiss = { showProfiles = false },
            onSelect = { id ->
                scope.launch {
                    runCatching { profilesApi.select(id) { host.serviceStatus.value } }
                        .onFailure { toast(it.message ?: "切换失败") }
                    reload()
                }
            },
            onChanged = { scope.launch { reload() } },
            onEditor = { showProfiles = false; showEditor = true },
            toast = ::toast)
    }
    if (showEditor) {
        EditorSheet(config, onDismiss = { showEditor = false },
            onOpenPage = { showEditor = false; page = it }) { t, i -> showEditor = false; listPage = t to i }
    }

    when (page) {
        "theme" -> ThemePage { page = null }
        "nodes" -> EditableList("本地节点", config.nodes.map { it.optString("tag") to it.optString("type") },
            onBack = { page = null }, onAdd = { form = "node" to null },
            onEdit = { form = "node" to it },
            onDelete = { index ->
                val root = config.root.deepCopy()
                val tag = config.nodes.getOrNull(index)?.optString("tag")
                val outbounds = root.optJSONArray("outbounds")
                if (outbounds != null && tag != null) {
                    for (i in outbounds.length() - 1 downTo 0) {
                        if (outbounds.optJSONObject(i)?.optString("tag") == tag) outbounds.remove(i)
                    }
                }
                saveRoot(root)
            })
        "groups" -> EditableList("策略组", config.groups.map { it.optString("tag") to it.optString("type") },
            onBack = { page = null }, onAdd = { form = "group" to null },
            onEdit = { form = "group" to it },
            onDelete = { index ->
                val root = config.root.deepCopy()
                val tag = config.groups.getOrNull(index)?.optString("tag")
                val outbounds = root.optJSONArray("outbounds")
                if (outbounds != null && tag != null) {
                    for (i in outbounds.length() - 1 downTo 0) {
                        if (outbounds.optJSONObject(i)?.optString("tag") == tag) outbounds.remove(i)
                    }
                }
                saveRoot(root)
            })
        "providers" -> EditableList("代理集", config.providers.map { it.optString("tag") to it.optString("type") },
            onBack = { page = null }, onAdd = { form = "provider" to null },
            onEdit = { form = "provider" to it },
            onDelete = { index ->
                val root = config.root.deepCopy()
                root.optJSONArray("providers")?.remove(index)
                saveRoot(root)
            })
        "rules" -> EditableList("规则", config.rules.map {
            ruleLabel(it).substringBefore("  ") to ruleLabel(it).substringAfter("  ", "")
        }, onBack = { page = null }, onAdd = { form = "rule" to null },
            onEdit = { form = "rule" to it },
            onDelete = { index ->
                val root = config.root.deepCopy()
                root.optJSONObject("route")?.optJSONArray("rules")?.remove(index)
                saveRoot(root)
            })
        "rulesets" -> EditableList("规则集", config.ruleSets.map { it.optString("tag") to it.optString("type") },
            onBack = { page = null }, onAdd = { form = "ruleset" to null },
            onEdit = { form = "ruleset" to it },
            onDelete = { index ->
                val root = config.root.deepCopy()
                root.optJSONObject("route")?.optJSONArray("rule_set")?.remove(index)
                saveRoot(root)
            })
    }
    form?.let { (kind, index) ->
        when (kind) {
            "node" -> NodeForm(config, index, onClose = { form = null }, onSave = ::saveRoot)
            "provider" -> ProviderForm(config, index, onClose = { form = null }, onSave = ::saveRoot)
            "group" -> GroupForm(config, index, onClose = { form = null }, onSave = ::saveRoot)
            "rule" -> RuleForm(config, index, onClose = { form = null }, onSave = ::saveRoot)
            else -> RuleSetForm(config, index, onClose = { form = null }, onSave = ::saveRoot)
        }
    }
    listPage?.let { (title, items) ->
        ModalBottomSheet(onDismissRequest = { listPage = null }, containerColor = StashColors.background) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = StashColors.text,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp))
                StashCard {
                    if (items.isEmpty()) FormRow("暂无内容", "")
                    items.forEachIndexed { index, item ->
                        if (index > 0) Hairline()
                        FormRow(item.substringBefore("  "), item.substringAfter("  ", ""))
                    }
                }
            }
        }
    }
}

@Composable
private fun HomePage(
    profileName: String, status: Status, config: ConfigInfo, runtimeGroups: List<Group>,
    onProfiles: () -> Unit, onToggleService: () -> Unit, onOpenList: (String, List<String>) -> Unit,
    onOpenPage: (String) -> Unit, onToggleSwitch: (String, Boolean) -> Unit, onMode: (String) -> Unit,
) {
    var mode by remember {
        mutableStateOf(when (config.root.optJSONObject("experimental")?.optJSONObject("clash_api")
            ?.optString("default_mode")) { "global" -> "全局"; "direct" -> "直连"; else -> "规则" })
    }
    var modeMenu by remember { mutableStateOf(false) }
    val experimental = config.root.optJSONObject("experimental")
    val switches = mapOf(
        "模块" to experimental?.optJSONArray("modules").toObjects().any { it.optBoolean("enabled") },
        "改写" to (experimental?.optJSONObject("http_rewrite")?.optBoolean("enabled") == true),
        "MitM" to (experimental?.optJSONObject("mitm")?.optBoolean("enabled") == true),
        "脚本" to (experimental?.optJSONObject("scripts")?.optBoolean("enabled") == true),
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Capsule("▤ $profileName") { onProfiles() }
            Box {
                Capsule("$mode ⌄") { modeMenu = true }
                DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                    listOf("规则", "全局", "直连").forEach { item ->
                        DropdownMenuItem(text = { Text(if (item == mode) "✓ $item" else item) },
                            onClick = { mode = item; modeMenu = false; onMode(item) })
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        StashCard {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(when (status) { Status.Started -> "运行中"; Status.Starting -> "启动中"; Status.Stopping -> "停止中"; else -> "未连接" },
                        fontSize = 20.sp, fontWeight = FontWeight.Bold, color = StashColors.text)
                    Text(runtimeGroups.firstOrNull()?.let { "${it.tag} → ${it.selected}" } ?: "轻点连接",
                        color = StashColors.secondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.size(56.dp).clip(CircleShape)
                    .background(if (status == Status.Started) StashColors.blue else StashColors.separator)
                    .clickable { onToggleService() }, contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(26.dp)) {
                        val stroke = 2.6.dp.toPx()
                        drawArc(
                            color = Color.White, startAngle = -55f, sweepAngle = 290f, useCenter = false,
                            topLeft = Offset(stroke, stroke),
                            size = Size(size.width - stroke * 2, size.height - stroke * 2),
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                        drawLine(
                            color = Color.White,
                            start = Offset(size.width / 2, stroke / 2),
                            end = Offset(size.width / 2, size.height * 0.42f),
                            strokeWidth = stroke, cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        listOf(
            Triple("模块", "★", StashColors.purple), Triple("改写", "🔨", StashColors.purple),
            Triple("MitM", "🔒", StashColors.blue), Triple("脚本", "f", StashColors.blue),
        ).chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (title, icon, color) ->
                    SwitchTile(icon, color, title, switches[title] == true,
                        onToggle = { onToggleSwitch(title, it) }, onOpen = { onOpenList(title, emptyList()) },
                        modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        StashCard {
            FormRow("代理", runtimeGroups.firstOrNull()?.selected ?: "${config.groups.size} 个策略组", chevron = true) {
                onOpenList("策略组", config.groups.map { "${it.optString("tag")}  ${it.optString("type")}" })
            }
            Hairline()
            FormRow("本地节点", "${config.nodes.size}", chevron = true) { onOpenPage("nodes") }
            Hairline()
            FormRow("网络", if (status == Status.Started) "已连接" else "未连接", chevron = true) { onOpenList("连接", emptyList()) }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            InfoTile("规则", "${config.rules.size} 条 · ${config.ruleSets.size} 规则集", Modifier.weight(1f)) {
                onOpenPage("rules")
            }
            InfoTile("DNS", "${config.dnsServers.size} 个服务器", Modifier.weight(1f)) {
                onOpenList("DNS", config.dnsServers.map { "${it.optString("tag")}  ${it.optString("type")}" })
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            InfoTile("流量统计", "今天", Modifier.weight(1f)) { onOpenList("流量统计", emptyList()) }
            InfoTile("日志", "查看", Modifier.weight(1f)) { onOpenList("日志", emptyList()) }
        }
    }
}

@Composable
private fun InfoTile(title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(84.dp).clip(RoundedCornerShape(20.dp)).background(StashColors.card)
        .clickable { onClick() }.padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = StashColors.text)
        Text(subtitle, fontSize = 13.sp, color = StashColors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ProxiesPage(
    config: ConfigInfo, runtimeGroups: List<Group>, status: Status,
    testingGroups: Map<String, Long>, onTest: (String) -> Unit,
    onEditGroup: (String) -> Unit, onEditProvider: (Int) -> Unit, onAddProvider: () -> Unit,
    onSelect: (String, String) -> Unit,
) {
    var providerTab by remember { mutableStateOf(false) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 12.dp)) {
        Text("代理", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = StashColors.text)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(StashColors.separator.copy(alpha = 0.5f)).padding(3.dp)) {
            listOf(false to "代理", true to "提供商").forEach { (value, label) ->
                Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .background(if (providerTab == value) StashColors.card else Color.Transparent)
                    .clickable { providerTab = value }.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                    Text(label, fontSize = 15.sp, color = StashColors.text)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (!providerTab) {
                if (runtimeGroups.isNotEmpty()) {
                    items(runtimeGroups) { group ->
                        StashCard {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickable { expanded[group.tag] = expanded[group.tag] != true }
                                    .padding(vertical = 7.dp)) {
                                    Text(group.tag, fontSize = 16.sp, color = StashColors.text,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(group.selected, fontSize = 13.sp, color = StashColors.secondary,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(if (testingGroups.containsKey(group.tag)) "测速中…" else "测速",
                                    color = StashColors.blue, fontSize = 14.sp,
                                    modifier = Modifier.clickable { onTest(group.tag) }.padding(8.dp))
                                Text("编辑", color = StashColors.blue, fontSize = 14.sp,
                                    modifier = Modifier.clickable { onEditGroup(group.tag) }.padding(8.dp))
                            }
                            if (expanded[group.tag] == true) {
                                group.items.forEach { item ->
                                    Hairline(32)
                                    Row(Modifier.fillMaxWidth().clickable { onSelect(group.tag, item.tag) }
                                        .padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (item.tag == group.selected) "●" else "○",
                                            color = if (item.tag == group.selected) StashColors.blue else StashColors.secondary, fontSize = 12.sp)
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(item.tag, fontSize = 15.sp, color = StashColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(item.displayType, fontSize = 12.sp, color = StashColors.secondary)
                                        }
                                        if (testingGroups.containsKey(group.tag) && item.urlTestDelay <= 0) {
                                            Text("测速中", color = StashColors.secondary, fontSize = 12.sp)
                                        } else DelayChip(item.urlTestDelay)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    items(config.groups) { group ->
                        StashCard {
                            FormRow(group.optString("tag"), group.optString("type"), chevron = true) {
                                onEditGroup(group.optString("tag"))
                            }
                            if (expanded[group.optString("tag")] == true) {
                                val array = group.optJSONArray("outbounds")
                                (0 until (array?.length() ?: 0)).forEach { index ->
                                    Hairline(32); FormRow(array?.optString(index) ?: "", "")
                                }
                            }
                        }
                    }
                }
            } else {
                item {
                    StashCard { FormRow("＋ 添加代理集", "", valueColor = StashColors.blue) { onAddProvider() } }
                }
                items(config.providers.size) { index ->
                    val provider = config.providers[index]
                    StashCard {
                        FormRow(provider.optString("tag"), provider.optString("type"), chevron = true) {
                            onEditProvider(index)
                        }
                        val url = provider.optString("url")
                        if (url.isNotEmpty()) { Hairline(32); FormRow("链接", url) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolsPage(onTheme: () -> Unit, onOpenList: (String, List<String>) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 16.dp)) {
        Text("工具", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = StashColors.text)
        GroupTitle("工具")
        StashCard {
            listOf(
                Triple("⌘", StashColors.purple, "终端"), Triple("◎", StashColors.teal, "WARP"),
                Triple("⚕", StashColors.orange, "诊断"), Triple("⇄", StashColors.blue, "远程控制"),
                Triple("⤓", StashColors.green, "备份与恢复"),
            ).forEachIndexed { index, (icon, color, label) ->
                if (index > 0) Hairline(58)
                IconRow(icon, color, label) { onOpenList(label, emptyList()) }
            }
        }
        GroupTitle("通用")
        StashCard {
            IconRow("◐", StashColors.purple, "主题", when (ThemeState.mode) { "dark" -> "深色"; "light" -> "浅色"; else -> "跟随系统" }) { onTheme() }
            Hairline(58)
            IconRow("⚙", StashColors.secondary, "设置") { onOpenList("设置", listOf("服务模式", "日志级别", "检查更新")) }
            Hairline(58)
            IconRow("ⓘ", StashColors.blue, "关于", "2.0.0-compose.3") {
                onOpenList("关于", listOf("Singbox R  2.0.0-compose.3", "内核  sing-box 1.15.0-beta.1 + reF1nd"))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileSheet(
    profiles: List<Profile>, selectedId: Long, api: BoxProfiles,
    onDismiss: () -> Unit, onSelect: (Long) -> Unit, onChanged: () -> Unit,
    onEditor: () -> Unit, toast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            runCatching {
                val content = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: error("无法读取文件")
                }
                api.save(mapOf("name" to (uri.lastPathSegment ?: "导入配置"), "content" to content))
            }.onSuccess { toast("导入成功"); onChanged() }.onFailure { toast(it.message ?: "导入失败") }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = StashColors.background) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Capsule("✕") { onDismiss() }
                Text("配置列表", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = StashColors.text)
                Capsule("↻") { onChanged() }
            }
            GroupTitle("配置文件")
            StashCard {
                profiles.forEachIndexed { index, profile ->
                    if (index > 0) Hairline()
                    Row(Modifier.fillMaxWidth().clickable { onSelect(profile.id) }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(displayProfileName(profile.name), fontSize = 16.sp, color = StashColors.text)
                            Text("最后修改：${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(profile.typed.lastUpdated.time))}",
                                fontSize = 13.sp, color = StashColors.secondary)
                        }
                        if (profile.id == selectedId) Text("✓", color = StashColors.blue, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (profiles.isEmpty()) FormRow("暂无配置", "")
            }
            GroupTitle("导入")
            StashCard {
                IconRow("⤓", StashColors.purple, "从 URL 下载", blueLabel = true) { dialog = "url" }
                Hairline(58)
                IconRow("▦", StashColors.purple, "从二维码下载", blueLabel = true) { toast("扫码导入下一版接入") }
                Hairline(58)
                IconRow("⤒", StashColors.purple, "从文件中导入", blueLabel = true) { filePicker.launch(arrayOf("*/*")) }
            }
            GroupTitle("编辑")
            StashCard {
                IconRow("✎", StashColors.blue, "编辑", blueLabel = true) { dialog = "json" }
                Hairline(58)
                IconRow("☺", StashColors.blue, "可视化编辑器", blueLabel = true) { onEditor() }
            }
            GroupTitle("创建")
            StashCard {
                IconRow("⤓", StashColors.teal, "从服务提供商链接创建", blueLabel = true) { dialog = "subscription" }
                Hairline(58)
                IconRow("＋", StashColors.teal, "创建一个空的配置文件", blueLabel = true) { dialog = "empty" }
                Hairline(58)
                IconRow("⧉", StashColors.green, "复制当前配置", blueLabel = true) {
                    val current = profiles.firstOrNull { it.id == selectedId }
                    if (current != null) scope.launch {
                        runCatching {
                            val content = withContext(Dispatchers.IO) { File(current.typed.path).readText() }
                            api.save(mapOf("name" to "${current.name} 副本", "content" to content))
                        }.onSuccess { toast("已复制"); onChanged() }.onFailure { toast(it.message ?: "复制失败") }
                    }
                }
            }
        }
    }
    if (dialog == "json") {
        val current = profiles.firstOrNull { it.id == selectedId }
        var json by remember(current?.id) {
            mutableStateOf(current?.let { runCatching { File(it.typed.path).readText() }.getOrDefault("{}") } ?: "{}")
        }
        // Full-screen editor with Stash cancel/done capsules, not a small dialog.
        Box(Modifier.fillMaxSize().background(StashColors.background)) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Capsule("取消") { dialog = null }
                    Text("编辑 JSON", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = StashColors.text)
                    Box(Modifier.clip(RoundedCornerShape(999.dp)).background(StashColors.blue)
                        .clickable {
                            scope.launch {
                                runCatching {
                                    val profile = current ?: error("无选中配置")
                                    api.save(mapOf("id" to profile.id, "name" to profile.name, "content" to json))
                                }.onSuccess { toast("已保存"); dialog = null; onChanged() }
                                    .onFailure { toast(it.message ?: "失败") }
                            }
                        }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text("完成", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    json, { json = it },
                    modifier = Modifier.fillMaxSize(),
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = StashColors.card,
                        unfocusedContainerColor = StashColors.card,
                        focusedBorderColor = StashColors.separator,
                        unfocusedBorderColor = StashColors.separator,
                    ),
                    shape = RoundedCornerShape(16.dp),
                )
            }
        }
    }
    dialog?.takeIf { it != "json" }?.let { kind ->
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(when (kind) { "url" -> "从 URL 下载"; "subscription" -> "从订阅链接创建"; else -> "空配置" }) },
            text = {
                Column {
                    OutlinedTextField(nameInput, { nameInput = it }, label = { Text("名称") }, singleLine = true)
                    if (kind == "url" || kind == "subscription") {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(input, { input = it }, label = { Text("链接") }, singleLine = true)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = nameInput.ifBlank { "新配置" }
                    scope.launch {
                        runCatching {
                            when (kind) {
                                "empty" -> api.save(mapOf("name" to name, "content" to "{}"))
                                "url" -> {
                                    val content = HTTPClient.getString(input.trim())
                                    api.save(mapOf("name" to name, "url" to input.trim(), "content" to content, "autoUpdate" to true))
                                }
                                else -> api.save(mapOf("name" to name, "content" to Libbox.getUIDefaultConfig().value))
                            }
                        }.onSuccess { toast("已保存"); dialog = null; input = ""; nameInput = ""; onChanged() }
                            .onFailure { toast(it.message ?: "失败") }
                    }
                }) { Text("完成", color = StashColors.blue) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("取消", color = StashColors.blue) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorSheet(config: ConfigInfo, onDismiss: () -> Unit, onOpenPage: (String) -> Unit,
    onOpenList: (String, List<String>) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = StashColors.background) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Capsule("‹") { onDismiss() }
                Text("可视化编辑器", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = StashColors.text)
                Capsule("{ }") { onOpenList("原始 JSON", listOf(config.root.toString(2).take(2000))) }
            }
            GroupTitle("通用")
            StashCard {
                IconRow("☰", StashColors.secondary, "通用") {
                    onOpenList("通用", listOf("日志级别  ${config.root.optJSONObject("log")?.optString("level") ?: "info"}"))
                }
                Hairline(58)
                IconRow("◎", StashColors.blue, "DNS", "${config.dnsServers.size}") {
                    onOpenList("DNS", config.dnsServers.map { "${it.optString("tag")}  ${it.optString("type")}" })
                }
            }
            GroupNote("日志级别和 DNS 设置。")
            GroupTitle("代理")
            StashCard {
                IconRow("▤", StashColors.blue, "本地代理", "${config.nodes.size}") { onOpenPage("nodes") }
                Hairline(58)
                IconRow("⛓", StashColors.teal, "策略组", "${config.groups.size}") { onOpenPage("groups") }
                Hairline(58)
                IconRow("⤓", StashColors.teal, "代理集", "${config.providers.size}") { onOpenPage("providers") }
            }
            GroupNote("策略组可以包含单个代理和代理集中的节点。代理集可以加载本地文件，也可以通过 URL 更新。")
            GroupTitle("规则")
            StashCard {
                IconRow("☷", StashColors.purple, "规则", "${config.rules.size}") { onOpenPage("rules") }
                Hairline(58)
                IconRow("▤", StashColors.purple, "规则集", "${config.ruleSets.size}") { onOpenPage("rulesets") }
            }
            GroupNote("规则决定连接的路由方式。规则集可以汇集大量规则，并可从本地文件或 URL 加载。")
            GroupTitle("HTTP 引擎")
            StashCard {
                IconRow("▣", Color(0xFF1C3D5A), "CA 证书", "未配置") { onOpenList("CA 证书", emptyList()) }
                Hairline(58)
                IconRow("🔒", StashColors.orange, "MitM 主机", "0") { onOpenList("MitM 主机", emptyList()) }
                Hairline(58)
                IconRow("⚡", StashColors.orange, "强制 HTTP 引擎", "0") { onOpenList("强制 HTTP 引擎", emptyList()) }
            }
            GroupTitle("HTTP 改写")
            StashCard {
                listOf("URL 改写", "头部改写", "正文改写", "模拟响应").forEachIndexed { index, label ->
                    if (index > 0) Hairline(58)
                    IconRow("✎", StashColors.teal, label, "0") { onOpenList(label, emptyList()) }
                }
            }
            GroupTitle("脚本")
            StashCard {
                listOf("脚本集", "脚本改写", "面板", "定时脚本").forEachIndexed { index, label ->
                    if (index > 0) Hairline(58)
                    IconRow("⌘", StashColors.purple, label, "0") { onOpenList(label, emptyList()) }
                }
            }
        }
    }
}
