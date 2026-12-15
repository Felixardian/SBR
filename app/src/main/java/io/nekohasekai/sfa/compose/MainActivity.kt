package io.nekohasekai.sfa.compose

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.text.font.FontFamily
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
import android.provider.OpenableColumns
import io.nekohasekai.sfa.database.ProfileContent
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.TypedProfile
import io.nekohasekai.sfa.compose.liquid.IosLiquidGlassNavigationBar
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.yukonga.miuix.kmp.basic.NavigationItem
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.flutter.BoxHost
import io.nekohasekai.sfa.flutter.BoxNodeSubscriptions
import io.nekohasekai.sfa.flutter.BoxProfiles
import io.nekohasekai.sfa.flutter.BoxRuleSets
import io.nekohasekai.sfa.flutter.RuleSetUpdateRequest
import io.nekohasekai.sfa.flutter.prepareProfileRuleSetUpdate
import io.nekohasekai.sfa.flutter.validateProfileRuleSetUpdate
import io.nekohasekai.sfa.utils.CommandTarget
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.AddCircle
import top.yukonga.miuix.kmp.icon.extended.Backup
import top.yukonga.miuix.kmp.icon.extended.Copy
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.icon.basic.ArrowUpDown
import top.yukonga.miuix.kmp.icon.extended.File
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Home
import top.yukonga.miuix.kmp.icon.extended.Import
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Layers
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.ListView
import top.yukonga.miuix.kmp.icon.extended.Location
import top.yukonga.miuix.kmp.icon.extended.Lock
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Reply
import top.yukonga.miuix.kmp.icon.extended.Scan
import top.yukonga.miuix.kmp.icon.extended.ScreenMirroring
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Tasks
import top.yukonga.miuix.kmp.icon.extended.Theme
import top.yukonga.miuix.kmp.icon.extended.Timer
import top.yukonga.miuix.kmp.icon.extended.Tune
import top.yukonga.miuix.kmp.menu.OverlayIconDropdownMenu
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    internal lateinit var host: BoxHost

    // Permission / activity-result launchers, registered as properties so
    // they exist before STARTED. Each requestUi call parks on a
    // CompletableDeferred that the launcher callback completes with the
    // real result; BoxHost awaits it before deciding to start or fail.
    private var notificationDeferred: CompletableDeferred<Boolean>? = null
    private val notificationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationDeferred?.complete(granted)
        notificationDeferred = null
    }
    private var locationDeferred: CompletableDeferred<Boolean>? = null
    private val locationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        locationDeferred?.complete(result.values.any { it })
        locationDeferred = null
    }
    private var vpnDeferred: CompletableDeferred<Boolean>? = null
    private val vpnLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        vpnDeferred?.complete(result.resultCode == RESULT_OK)
        vpnDeferred = null
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    /** Real UI bridge for BoxHost: permissions are actually requested and awaited. */
    private suspend fun handleRequestUi(method: String, arg: Any?): Any? = when (method) {
        "permission.notification" -> when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> true
            hasPermission(Manifest.permission.POST_NOTIFICATIONS) -> true
            else -> {
                val deferred = CompletableDeferred<Boolean>()
                notificationDeferred = deferred
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                deferred.await()
            }
        }
        "permission.location" -> when {
            hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
                hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) -> true
            else -> {
                val deferred = CompletableDeferred<Boolean>()
                locationDeferred = deferred
                locationLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ),
                )
                deferred.await()
            }
        }
        "permission.vpn" -> {
            val intent = arg as? Intent
            if (intent == null) {
                false
            } else {
                val deferred = CompletableDeferred<Boolean>()
                vpnDeferred = deferred
                vpnLauncher.launch(intent)
                deferred.await()
            }
        }
        "permission.battery" -> {
            runCatching {
                startActivity(
                    Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName"),
                    ),
                )
            }
            true
        }
        "activity.start" -> {
            (arg as? Intent)?.let { startActivity(it) }
            true
        }
        else -> false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Snack.scope = lifecycleScope
        host = BoxHost(applicationContext) { method, arg -> handleRequestUi(method, arg) }
        // Every start failure (permission, empty config, service alert)
        // must be visible; without this the power button looked dead.
        host.reportError = { message -> Snack.show(friendlyError(IllegalStateException(message), "启动失败")) }
        host.updateForeground(true)
        ThemeState.load(applicationContext)
        setContent {
            // ThemeController drives the whole colorScheme: Monet modes read
            // the system palette (keyColor = null), plain modes use the
            // Stash light/dark schemes tinted by the accent preset.
            val controller = remember(
                ThemeState.mode, ThemeState.monet, ThemeState.accentIndex, ThemeState.pureBlack,
            ) {
                ThemeController(
                    colorSchemeMode = when {
                        ThemeState.monet && ThemeState.mode == "light" -> ColorSchemeMode.MonetLight
                        ThemeState.monet && ThemeState.mode == "dark" -> ColorSchemeMode.MonetDark
                        ThemeState.monet -> ColorSchemeMode.MonetSystem
                        ThemeState.mode == "light" -> ColorSchemeMode.Light
                        ThemeState.mode == "dark" -> ColorSchemeMode.Dark
                        else -> ColorSchemeMode.System
                    },
                    lightColors = lightColorScheme(
                        primary = ThemeState.accent, primaryVariant = ThemeState.accent,
                        background = Color.White, surface = Color(0xFFF2F2F7),
                        surfaceVariant = Color.White, surfaceContainer = Color.White,
                        onSurface = Color.Black, dividerLine = Color(0xFFE5E5EA),
                    ),
                    darkColors = darkColorScheme(
                        primary = ThemeState.accent, primaryVariant = ThemeState.accent,
                        background = Color.Black,
                        surface = if (ThemeState.pureBlack) Color.Black else Color(0xFF242424),
                        surfaceVariant = Color(0xFF242424),
                        surfaceContainer = if (ThemeState.pureBlack) Color(0xFF1C1C1E) else Color(0xFF2C2C2E),
                        onSurface = Color.White, dividerLine = Color(0xFF38383A),
                    ),
                    keyColor = null,
                )
            }
            MiuixTheme(controller = controller) { App(host) }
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
    val dnsRules: List<JSONObject> = emptyList(),
    /** Revision of the exact file content this config was parsed from;
     *  every save must present it or BoxProfiles rejects the write. */
    val revision: String = "",
)

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

internal fun parseConfig(content: String): ConfigInfo {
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
        dnsRules = root.optJSONObject("dns")?.optJSONArray("rules").objects(),
        revision = ProfileContent.revision(content),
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

/** org.json escapes '/' as '\\/'; undo that for display/editing. */
internal fun prettyJson(text: String): String {
    val trimmed = text.trim()
    val formatted = if (trimmed.startsWith("[")) JSONArray(trimmed).toString(2)
        else JSONObject(trimmed).toString(2)
    return formatted.replace("\\/", "/")
}

internal fun prettyJson(root: JSONObject): String = root.toString(2).replace("\\/", "/")

/**
 * Parse pasted rules, one per line. Accepted forms:
 *  - JSON object: {"domain_suffix":["a.com"],"action":"route","outbound":"proxy"}
 *  - Clash style: DOMAIN-SUFFIX,a.com,代理 / IP-CIDR,1.2.3.0/24,DIRECT / MATCH,代理
 *  - shorthand: domain_suffix=a.com,代理
 * Returns parsed rules plus per-line errors (1-based line numbers).
 */
internal fun parseRuleLines(text: String): Pair<List<JSONObject>, List<String>> {
    val clashTypes = mapOf(
        "DOMAIN" to "domain", "DOMAIN-SUFFIX" to "domain_suffix",
        "DOMAIN-KEYWORD" to "domain_keyword", "DOMAIN-REGEX" to "domain_regex",
        "IP-CIDR" to "ip_cidr", "IP-CIDR6" to "ip_cidr",
        "SRC-IP-CIDR" to "source_ip_cidr", "DST-PORT" to "port",
        "SRC-PORT" to "source_port", "PROCESS-NAME" to "process_name",
        "PACKAGE-NAME" to "package_name", "RULE-SET" to "rule_set",
        "NETWORK" to "network", "INBOUND" to "inbound",
        "CLASH-MODE" to "clash_mode", "AUTH-USER" to "auth_user",
    )
    val rules = mutableListOf<JSONObject>()
    val errors = mutableListOf<String>()
    text.lines().forEachIndexed { index, raw ->
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) return@forEachIndexed
        runCatching {
            when {
                line.startsWith("{") -> rules.add(JSONObject(line))
                line.uppercase().startsWith("MATCH") -> {
                    val target = line.substringAfter(",", "").trim()
                    require(target.isNotEmpty()) { "MATCH 缺少目标" }
                    rules.add(ruleWithTarget(JSONObject(), target))
                }
                line.contains("=") && !line.substringBefore("=").contains(",") -> {
                    val key = line.substringBefore("=").trim()
                    val rest = line.substringAfter("=")
                    val value = rest.substringBeforeLast(",").trim()
                    val target = rest.substringAfterLast(",", "").trim()
                    require(key in ruleConditionKeys && value.isNotEmpty() && target.isNotEmpty()) {
                        "格式应为 条件=值,目标"
                    }
                    rules.add(ruleWithTarget(JSONObject().put(key, ruleValue(key, value)), target))
                }
                else -> {
                    val type = line.substringBefore(",").trim().uppercase()
                    val key = clashTypes[type]
                        ?: error(if (type in setOf("GEOIP", "GEOSITE", "SRC-GEOIP"))
                            "$type 不支持，请改用规则集" else "未知规则类型 $type")
                    val rest = line.substringAfter(",")
                    val value = rest.substringBeforeLast(",").trim()
                    val target = rest.substringAfterLast(",", "").trim()
                    require(value.isNotEmpty() && target.isNotEmpty()) { "格式应为 类型,值,目标" }
                    val normalized = if (key == "network") value.lowercase() else value
                    rules.add(ruleWithTarget(JSONObject().put(key, ruleValue(key, normalized)), target))
                }
            }
        }.onFailure { errors.add("第 ${index + 1} 行：${it.message ?: "解析失败"}") }
    }
    return rules to errors
}

private fun ruleValue(key: String, value: String): Any = when (key) {
    "port", "source_port" -> JSONArray().also { arr ->
        value.split("/", ",").mapNotNull { it.trim().toIntOrNull() }.forEach { arr.put(it) }
    }
    "ip_version" -> value.toIntOrNull() ?: 4
    "ip_is_private", "source_ip_is_private", "network_is_expensive" -> value != "false"
    else -> JSONArray().put(value)
}

private fun ruleWithTarget(rule: JSONObject, target: String): JSONObject = when {
    target.equals("DIRECT", true) -> rule.put("action", "route").put("outbound", "direct")
    target.equals("REJECT", true) || target.equals("BLOCK", true) -> rule.put("action", "reject")
    else -> rule.put("action", "route").put("outbound", target)
}

private fun displayProfileName(name: String): String =
    if (name == "Profile file") "默认配置" else name

/** Full-screen navigation destinations. One explicit stack for the whole
 *  app: every page pushes, back (button, gesture, in-page ‹) pops exactly
 *  one level. Nothing dismisses straight to home. */
private sealed interface Dest {
    data object Profiles : Dest
    data object Editor : Dest
    data object Theme : Dest
    data object Nodes : Dest
    data object Groups : Dest
    data object Providers : Dest
    data object Rules : Dest
    data object RuleSets : Dest
    data object Dns : Dest
    data object DnsRules : Dest
    data object RuleImport : Dest
    data class RenameProfile(val id: Long, val name: String) : Dest
    data object General : Dest
    data object JsonEditor : Dest
    data object Traffic : Dest
    data object Connections : Dest
    data object Logs : Dest
    data class Form(val kind: String, val index: Int?) : Dest
    data class ProfileInput(val kind: String) : Dest
    data class NodeImport(val initial: String = "") : Dest
    data class Qr(val target: String) : Dest
    data class Tool(val kind: String) : Dest
    data class Processing(val kind: String) : Dest
    data class GenericList(val title: String, val items: List<String>) : Dest
}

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
    var selectedId by remember { mutableLongStateOf(-1L) }
    var config by remember { mutableStateOf(ConfigInfo()) }
    var providerInfo by remember { mutableStateOf<Map<String, ProviderInfo>>(emptyMap()) }
    val stack = remember { mutableStateListOf<Dest>() }
    var lastStackSize by remember { mutableIntStateOf(0) }
    val forward = stack.size >= lastStackSize
    SideEffect { lastStackSize = stack.size }
    fun push(dest: Dest) { stack.add(dest) }
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
    val testingGroups = remember { mutableStateMapOf<String, Long>() }
    val profilesApi = remember { BoxProfiles(applySelected = { host.applyProfile() }) }
    val subscriptionsApi = remember { BoxNodeSubscriptions(applySelected = { host.applyProfile() }) }
    fun toast(text: String) { Snack.show(text) }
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
            val info = if (selected == -1L) emptyMap() else runCatching {
                val result = subscriptionsApi.providers(selected)
                @Suppress("UNCHECKED_CAST")
                val rows = result["providers"] as? List<Map<String, Any>> ?: emptyList()
                rows.associate { row ->
                    val tag = row["tag"]?.toString() ?: ""
                    tag to ProviderInfo(
                        tag = tag,
                        nodeCount = (row["nodeCount"] as? Number)?.toInt() ?: -1,
                        upload = (row["upload"] as? Number)?.toLong() ?: 0,
                        download = (row["download"] as? Number)?.toLong() ?: 0,
                        total = (row["total"] as? Number)?.toLong() ?: 0,
                        expire = (row["expire"] as? Number)?.toLong() ?: 0,
                        updatedAt = (row["updatedAt"] as? Number)?.toLong() ?: 0,
                        canUpdate = row["canUpdate"] == true,
                        hasInfo = row["hasSubscriptionInfo"] == true,
                    )
                }
            }.getOrDefault(emptyMap())
            withContext(Dispatchers.Main) {
                profiles = list; selectedId = selected; config = parseConfig(content)
                // Keep locally fetched subscription info when runtime has none.
                providerInfo = info.mapValues { (tag, fresh) ->
                    val old = providerInfo[tag]
                    if (!fresh.hasInfo && old?.hasInfo == true) fresh.copy(
                        upload = old.upload, download = old.download, total = old.total,
                        expire = old.expire, hasInfo = true,
                    ) else fresh
                }
            }
          }
        }.onFailure { toast(friendlyError(it, "加载配置失败")) }
    }
    // Saves are serialized and each presents the revision of the config
    // it was derived from. Without the revision BoxProfiles rejects any
    // changed content as "configuration changed" — that was the compose.6
    // save failure on every form and the JSON editor.
    val saveMutex = remember { Mutex() }
    fun saveRoot(root: JSONObject, popAfter: Boolean = false, quiet: Boolean = false, onDone: (() -> Unit)? = null) {
        scope.launch {
            saveMutex.withLock {
                val profile = profiles.firstOrNull { it.id == selectedId }
                if (profile == null) { toast("无选中配置"); return@withLock }
                runCatching {
                    withContext(Dispatchers.IO) {
                        profilesApi.save(mapOf(
                            "id" to profile.id, "name" to profile.name,
                            "content" to root.toString(), "revision" to config.revision,
                            "url" to profile.typed.remoteURL,
                            "autoUpdate" to profile.typed.autoUpdate,
                            "interval" to profile.typed.autoUpdateInterval,
                        ))
                    }
                }.onSuccess { if (!quiet) toast("已保存"); if (popAfter) pop(); reload(); onDone?.invoke() }
                    .onFailure { toast(friendlyError(it, "保存失败")) }
            }
        }
    }
    val ruleSetsApi = remember {
        BoxRuleSets(
            prepare = { request, created ->
                prepareProfileRuleSetUpdate(request, CommandTarget.localSession(), created)
            },
            validate = ::validateProfileRuleSetUpdate,
        )
    }
    fun refreshRuleSet(tag: String) {
        val ruleSet = config.ruleSets.firstOrNull { it.optString("tag") == tag }
        if (ruleSet?.optString("type") != "remote") { toast("本地/直接写入规则集无需更新"); return }
        if (status != Status.Started) { toast("启动服务后可更新规则集"); return }
        toast("更新规则集 $tag 中…")
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    ruleSetsApi.update(RuleSetUpdateRequest(selectedId, config.revision, tag))
                }
            }.onSuccess { toast("规则集 $tag 已更新") }
                .onFailure { toast(friendlyError(it, "规则集更新失败")) }
        }
    }
    fun refreshProvider(tag: String) {
        val provider = config.providers.firstOrNull { it.optString("tag") == tag }
        scope.launch {
            runCatching {
                if (status == Status.Started) {
                    withContext(Dispatchers.IO) { subscriptionsApi.updateProvider(selectedId, tag) }
                    kotlinx.coroutines.delay(1200)
                } else {
                    val url = provider?.optString("url").orEmpty()
                    require(url.isNotEmpty()) { "本地代理集无需刷新" }
                    val info = withContext(Dispatchers.IO) {
                        val connection = URL(url).openConnection() as HttpURLConnection
                        connection.connectTimeout = 10000; connection.readTimeout = 15000
                        connection.setRequestProperty("User-Agent", provider?.optString("user_agent")
                            ?.ifEmpty { "sing-box" } ?: "sing-box")
                        try {
                            val header = connection.getHeaderField("subscription-userinfo")
                            connection.inputStream.use { it.readBytes() }
                            parseSubscriptionUserinfo(header)
                        } finally { connection.disconnect() }
                    }
                    if (info != null) providerInfo = providerInfo + (tag to info.copy(tag = tag,
                        nodeCount = providerInfo[tag]?.nodeCount ?: -1, canUpdate = true))
                }
            }.onSuccess { toast("已刷新 $tag"); reload() }
                .onFailure { toast(friendlyError(it, "刷新失败")) }
        }
    }
    LaunchedEffect(Unit) { runCatching { host.initialize() }; reload() }
    LaunchedEffect(status) { if (status == Status.Started) reload() }
    val selectedProfile = profiles.firstOrNull { it.id == selectedId }

    // System back / edge gesture pops one level; only at the root does the
    // system handle it (exit). Inner pages with their own stack register a
    // later BackHandler and win while they have sub-pages.
    BackHandler(enabled = stack.isNotEmpty()) { pop() }
    SideEffect { Snack.scope = scope }

    // Miuix Scaffold hosts Overlay dropdowns/dialogs + Snackbar for the
    // whole app (root scaffold, popups render above the page stack).
    Scaffold(
        containerColor = StashColors.background,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = {
            // Keep the Snackbar above the overlay bottom bar on tab pages;
            // full-screen stack pages have no bottom bar.
            SnackbarHost(
                Snack.state,
                modifier = Modifier.padding(bottom = if (stack.isEmpty()) 116.dp else 24.dp),
            )
        },
    ) {
    Box(Modifier.fillMaxSize().background(StashColors.background)) {
        // Tab content extends behind the bottom bar and is captured as
        // its glass backdrop (null = opaque bar: blur off, floating
        // style, or API < 33). Tab pages reserve ~116dp at the bottom
        // so the overlay bar never hides the last item.
        val bottomBackdrop = rememberGlassBackdrop(
            ThemeState.blurEnabled && ThemeState.bottomBarStyle in setOf("glass", "edge", "liquid"),
        )
        Box(
            Modifier.fillMaxSize().statusBarsPadding()
                .then(if (bottomBackdrop != null) Modifier.layerBackdrop(bottomBackdrop) else Modifier),
        ) {
                when (tab) {
                    0 -> HomePage(displayProfileName(selectedProfile?.name ?: "配置"), status, config, groupsState.groups,
                        onProfiles = { push(Dest.Profiles) },
                        onToggleService = { if (status == Status.Started || status == Status.Starting) host.stopService() else host.startService() },
                        onOpenPage = { push(it) },
                        onGoProxies = { tab = 1 },
                        onToggleSwitch = { title, value ->
                            val root = config.root.deepCopy()
                            val experimental = root.ensureObject("experimental")
                            if (title == "模块" &&
                                experimental.optJSONArray("modules").toObjects().isEmpty()
                            ) {
                                // No module to enable: say so instead of
                                // silently saving an unchanged config.
                                toast("暂无模块，点「模块」卡片添加后再开启")
                            } else {
                                when (title) {
                                    "模块" -> experimental.optJSONArray("modules").toObjects()
                                        .forEach { it.put("enabled", value) }
                                    "改写" -> experimental.ensureObject("http_rewrite").put("enabled", value)
                                    "MitM" -> experimental.ensureObject("mitm").put("enabled", value)
                                    else -> experimental.ensureObject("scripts").put("enabled", value)
                                }
                                saveRoot(root)
                            }
                        },
                        onMode = { label ->
                            // Kernel mode names are Rule/Global/Direct and
                            // only exist when clash_mode rules define them;
                            // lowercase names with no such rules were
                            // silently ignored (capsule changed nothing).
                            val mode = when (label) { "全局" -> "Global"; "直连" -> "Direct"; else -> "Rule" }
                            val root = config.root.deepCopy()
                            val globalOutbound = config.groups
                                .firstOrNull { it.optString("type") == "selector" }
                                ?.optString("tag")?.ifEmpty { null }
                                ?: config.groups.firstOrNull()?.optString("tag")?.ifEmpty { null }
                            if (!ensureClashModeRules(root, globalOutbound)) {
                                toast("无策略组，无法切换全局模式")
                            } else {
                                root.ensureObject("experimental").ensureObject("clash_api")
                                    .put("default_mode", mode)
                                saveRoot(root, quiet = true) {
                                    if (status == Status.Started) scope.launch(Dispatchers.IO) {
                                        // Save reloads the core with the new
                                        // rules/default; dispatch again so the
                                        // running mode and its cache agree.
                                        runCatching { Libbox.newStandaloneCommandClient().setClashMode(mode) }
                                            .onSuccess { withContext(Dispatchers.Main) { toast("已切换到${label}模式") } }
                                            .onFailure { withContext(Dispatchers.Main) { toast("模式下发失败：${it.message}") } }
                                    } else {
                                        toast("已切换到${label}模式，启动后生效")
                                    }
                                }
                            }
                        })
                    1 -> ProxiesPage(config, groupsState.groups, status, providerInfo,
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
                            push(Dest.Form("group",
                                config.groups.indexOfFirst { it.optString("tag") == tag }.takeIf { it >= 0 }))
                        },
                        onEditProvider = { push(Dest.Form("provider", it)) },
                        onAddProvider = { push(Dest.Form("provider", null)) },
                        onRefreshProvider = ::refreshProvider,
                        onSelectDefault = { group, node ->
                            val root = config.root.deepCopy()
                            root.optJSONArray("outbounds")?.let { outbounds ->
                                for (i in 0 until outbounds.length()) {
                                    val outbound = outbounds.optJSONObject(i) ?: continue
                                    if (outbound.optString("tag") == group) outbound.put("default", node)
                                }
                            }
                            saveRoot(root)
                        }) { group, node ->
                        scope.launch(Dispatchers.IO) {
                            runCatching { Libbox.newStandaloneCommandClient().selectOutbound(group, node) }
                                .onFailure { withContext(Dispatchers.Main) { toast(it.message ?: "选择失败") } }
                        }
                    }
                    else -> ToolsPage(onOpenPage = { push(it) })
                }
        }
        BottomBar(tab = tab, backdrop = bottomBackdrop) { tab = it }

        // Full-screen page stack with directional slide (push from right,
        // pop back to right, matching the edge gesture direction).
        AnimatedContent(
            targetState = stack.lastOrNull(),
            transitionSpec = {
                if (forward) {
                    (slideInHorizontally(tween(260)) { it } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(tween(260)) { -it / 3 } + fadeOut(tween(260)))
                } else {
                    (slideInHorizontally(tween(260)) { -it / 3 } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(tween(260)) { it } + fadeOut(tween(260)))
                }
            },
            label = "nav",
        ) { dest ->
            if (dest != null) {
                Box(Modifier.fillMaxSize().background(StashColors.background)) {
                    DestinationPage(
                        dest = dest, config = config, profiles = profiles, selectedId = selectedId,
                        status = status, providerInfo = providerInfo, profilesApi = profilesApi,
                        onBack = ::pop, onPush = ::push,
                        onSaveRoot = { root, popAfter -> saveRoot(root, popAfter) },
                        onSaveRootQuiet = { root -> saveRoot(root, quiet = true) },
                        onReload = { scope.launch { reload() } },
                        onSelectProfile = { id ->
                            scope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) { profilesApi.select(id) { host.serviceStatus.value } }
                                }.onFailure { toast(friendlyError(it, "切换失败")) }
                                reload()
                            }
                        },
                        onRefreshProvider = ::refreshProvider,
                        onRefreshRuleSet = ::refreshRuleSet,
                        applySelected = { host.applyProfile() },
                        toast = ::toast,
                    )
                }
            }
        }
    }
    }
}

/**
 * Bottom bar in three styles: floating opaque capsule, glass capsule
 * (blurred backdrop + glass stroke), or edge-to-edge full-width bar
 * (blurred when blur is on). Falls back to opaque when [backdrop] is
 * null. Capsule aligns with the 16dp card margin.
 */
@Composable
private fun BoxScope.BottomBar(tab: Int, backdrop: LayerBackdrop?, onSelect: (Int) -> Unit) {
    // Only touch blur classes when a backdrop exists (API 33+).
    val highlight = if (backdrop != null) glassHighlight() else null
    if (ThemeState.bottomBarStyle == "liquid" && backdrop != null) {
        // Liquid-glass capsule (vendored miuix example). Needs the blur
        // backdrop, so API < 33 / blur off falls through to classic below.
        IosLiquidGlassNavigationBar(
            items = listOf(
                NavigationItem("首页", MiuixIcons.Home),
                NavigationItem("代理", MiuixIcons.Layers),
                NavigationItem("工具", MiuixIcons.Tune),
            ),
            selectedIndex = tab,
            onItemClick = onSelect,
            backdrop = backdrop,
            isBlurActive = true,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    } else if (ThemeState.bottomBarStyle == "edge") {
        NavigationBar(
            modifier = Modifier.align(Alignment.BottomCenter)
                .glassBlur(backdrop, RectangleShape, StashColors.card.copy(alpha = 0.8f)),
            color = if (backdrop != null) Color.Transparent else StashColors.card,
            showDivider = true,
        ) {
            BottomBarItems(tab, onSelect)
        }
    } else {
        // Self-drawn capsule: miuix FloatingNavigationBar hard-codes
        // 26dp+inset bottom padding (36dp when inset is 0) on top of
        // ours, which floated the bar far above the bottom edge.
        val navInset = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
            .asPaddingValues().calculateBottomPadding()
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = if (navInset != 0.dp) navInset + 8.dp else 12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .glassBlur(
                        backdrop, RoundedCornerShape(999.dp),
                        StashColors.card.copy(alpha = 0.6f), highlight = highlight,
                    )
                    .then(
                        if (backdrop == null) Modifier.background(
                            StashColors.card, RoundedCornerShape(999.dp),
                        ) else Modifier,
                    )
                    .padding(4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                BottomBarItems(tab, onSelect)
            }
        }
    }
}

@Composable
private fun RowScope.BottomBarItems(tab: Int, onSelect: (Int) -> Unit) {
    listOf(
        "首页" to MiuixIcons.Home,
        "代理" to MiuixIcons.Layers,
        "工具" to MiuixIcons.Tune,
    ).forEachIndexed { index, (label, icon) ->
        Column(
            Modifier.weight(1f).clip(RoundedCornerShape(999.dp))
                .background(if (tab == index) StashColors.blue.copy(alpha = 0.12f) else Color.Transparent)
                .clickable { onSelect(index) }.padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(22.dp),
                tint = if (tab == index) StashColors.blue else StashColors.secondary)
            Text(label, color = if (tab == index) StashColors.blue else StashColors.secondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun DestinationPage(
    dest: Dest, config: ConfigInfo, profiles: List<Profile>, selectedId: Long,
    status: Status, providerInfo: Map<String, ProviderInfo>, profilesApi: BoxProfiles,
    onBack: () -> Unit, onPush: (Dest) -> Unit,
    onSaveRoot: (JSONObject, Boolean) -> Unit, onSaveRootQuiet: (JSONObject) -> Unit,
    onReload: () -> Unit,
    onSelectProfile: (Long) -> Unit, onRefreshProvider: (String) -> Unit,
    onRefreshRuleSet: (String) -> Unit,
    applySelected: suspend (Boolean) -> Unit, toast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Swipe-delete undo: snapshot the pre-delete config; restoring it is
    // queued behind the delete save, so the revision check sees the
    // post-delete revision and passes.
    val makeUndo: () -> (() -> Unit)? = {
        val snapshot = config.root.deepCopy()
        ({ onSaveRootQuiet(snapshot); toast("已恢复") })
    }
    when (dest) {
        Dest.Profiles -> ProfilePage(profiles, selectedId, profilesApi,
            onBack = onBack, onSelect = onSelectProfile, onChanged = onReload,
            onPush = onPush, toast = toast)
        Dest.Editor -> EditorPage(config, onBack = onBack, onPush = onPush)
        Dest.Theme -> ThemePage(onBack = onBack)
        Dest.General -> GeneralPage(config, onBack = onBack) { onSaveRoot(it, true) }
        Dest.Dns -> DnsPage(config, onBack = onBack, onSave = { onSaveRoot(it, false) },
            onEditServer = { onPush(Dest.Form("dns", it)) },
            onOpenRules = { onPush(Dest.DnsRules) },
            onSaveQuiet = onSaveRootQuiet)
        Dest.DnsRules -> EditableList("DNS 规则", config.dnsRules.map {
            ruleLabel(it).substringBefore("  ") to
                it.optString("server").ifEmpty { it.optString("outbound") }
                    .ifEmpty { it.optString("action") }
        }, searchable = true, onBack = onBack, onAdd = { onPush(Dest.Form("dnsrule", null)) },
            onEdit = { onPush(Dest.Form("dnsrule", it)) },
            onDelete = { index ->
                val root = config.root.deepCopy()
                root.optJSONObject("dns")?.optJSONArray("rules")?.remove(index)
                onSaveRootQuiet(root)
            }, makeUndo = makeUndo,
            disabledItems = RuleMetaStore.disabled(context, "dns").map {
                ruleLabel(it.rule).substringBefore("  ") to it.remark
            },
            onEditDisabled = { onPush(Dest.Form("dnsrule-disabled", it)) },
            onDeleteDisabled = { index ->
                val rules = RuleMetaStore.disabled(context, "dns").toMutableList()
                if (index in rules.indices) rules.removeAt(index)
                RuleMetaStore.saveDisabled(context, "dns", rules)
                onReload()
            })
        Dest.RuleImport -> RuleImportPage(config, onBack = onBack) { onSaveRoot(it, true) }
        is Dest.RenameProfile -> RenameProfilePage(dest.id, dest.name, profilesApi,
            onBack = onBack, onDone = { onBack(); onReload() }, toast = toast)
        Dest.Traffic -> TrafficPage(onBack = onBack)
        Dest.Connections -> ConnectionsPage(status, onBack = onBack)
        Dest.Logs -> LogsPage(status, onBack = onBack)
        Dest.JsonEditor -> {
            val current = profiles.firstOrNull { it.id == selectedId }
            val initial = remember(current?.id, config.revision) {
                current?.let { runCatching { File(it.typed.path).readText() }.getOrDefault("{}") } ?: "{}"
            }
            JsonEditorPage(initial = initial, onBack = onBack) { json ->
                scope.launch {
                    runCatching {
                        val profile = current ?: error("无选中配置")
                        withContext(Dispatchers.IO) {
                            profilesApi.save(mapOf(
                                "id" to profile.id, "name" to profile.name,
                                "content" to json,
                                "revision" to ProfileContent.revision(initial),
                                "url" to profile.typed.remoteURL,
                                "autoUpdate" to profile.typed.autoUpdate,
                                "interval" to profile.typed.autoUpdateInterval,
                            ))
                        }
                    }.onSuccess { toast("已保存"); onBack(); onReload() }
                        .onFailure { toast(friendlyError(it, "保存失败")) }
                }
            }
        }
        Dest.Nodes -> EditableList("本地节点", config.nodes.map { it.optString("tag") to it.optString("type") },
            onBack = onBack, onAdd = { onPush(Dest.Form("node", null)) },
            onEdit = { onPush(Dest.Form("node", it)) },
            onDelete = { index ->
                val root = config.root.deepCopy()
                val tag = config.nodes.getOrNull(index)?.optString("tag")
                val outbounds = root.optJSONArray("outbounds")
                if (outbounds != null && tag != null) {
                    for (i in outbounds.length() - 1 downTo 0) {
                        if (outbounds.optJSONObject(i)?.optString("tag") == tag) outbounds.remove(i)
                    }
                }
                onSaveRootQuiet(root)
            }, makeUndo = makeUndo,
            extraActions = listOf(
                "导入链接" to { onPush(Dest.NodeImport()) },
                "扫码" to { onPush(Dest.Qr("node")) },
            ))
        Dest.Groups -> EditableList("策略组", config.groups.map { it.optString("tag") to it.optString("type") },
            onBack = onBack, onAdd = { onPush(Dest.Form("group", null)) },
            onEdit = { onPush(Dest.Form("group", it)) },
            onDelete = { index ->
                val root = config.root.deepCopy()
                val tag = config.groups.getOrNull(index)?.optString("tag")
                val outbounds = root.optJSONArray("outbounds")
                if (outbounds != null && tag != null) {
                    for (i in outbounds.length() - 1 downTo 0) {
                        if (outbounds.optJSONObject(i)?.optString("tag") == tag) outbounds.remove(i)
                    }
                }
                onSaveRootQuiet(root)
            }, makeUndo = makeUndo)
        Dest.Providers -> EditableList("代理集",
            config.providers.map { provider ->
                val info = providerInfoText(providerInfo[provider.optString("tag")])
                provider.optString("tag") to listOf(provider.optString("type"), info)
                    .filter { it.isNotEmpty() }.joinToString(" · ")
            },
            onBack = onBack, onAdd = { onPush(Dest.Form("provider", null)) },
            onEdit = { onPush(Dest.Form("provider", it)) },
            onDelete = { index ->
                val root = config.root.deepCopy()
                root.optJSONArray("providers")?.remove(index)
                onSaveRootQuiet(root)
            }, makeUndo = makeUndo,
            rowActions = config.providers.map { provider ->
                "刷新" to { onRefreshProvider(provider.optString("tag")) }
            })
        Dest.Rules -> EditableList("规则", config.rules.map {
            ruleLabel(it).substringBefore("  ") to ruleLabel(it).substringAfter("  ", "")
        }, searchable = true, onBack = onBack, onAdd = { onPush(Dest.Form("rule", null)) },
            onEdit = { onPush(Dest.Form("rule", it)) },
            onDelete = { index ->
                val root = config.root.deepCopy()
                root.optJSONObject("route")?.optJSONArray("rules")?.remove(index)
                onSaveRootQuiet(root)
            }, makeUndo = makeUndo,
            disabledItems = RuleMetaStore.disabled(context, "route").map {
                ruleLabel(it.rule).substringBefore("  ") to it.remark
            },
            onEditDisabled = { onPush(Dest.Form("rule-disabled", it)) },
            onDeleteDisabled = { index ->
                val rules = RuleMetaStore.disabled(context, "route").toMutableList()
                if (index in rules.indices) rules.removeAt(index)
                RuleMetaStore.saveDisabled(context, "route", rules)
                onReload()
            },
            extraActions = listOf(
                "规则集" to { onPush(Dest.RuleSets) },
                "粘贴导入多条规则" to { onPush(Dest.RuleImport) },
            ))
        Dest.RuleSets -> EditableList("规则集", config.ruleSets.map { it.optString("tag") to it.optString("type") },
            onBack = onBack, onAdd = { onPush(Dest.Form("ruleset", null)) },
            onEdit = { onPush(Dest.Form("ruleset", it)) },
            onDelete = { index ->
                val root = config.root.deepCopy()
                root.optJSONObject("route")?.optJSONArray("rule_set")?.remove(index)
                onSaveRootQuiet(root)
            }, makeUndo = makeUndo,
            rowActions = config.ruleSets.map { ruleSet ->
                "更新" to { onRefreshRuleSet(ruleSet.optString("tag")) }
            })
        is Dest.Form -> when (dest.kind) {
            "node" -> NodeForm(config, dest.index, onClose = onBack) { onSaveRoot(it, true) }
            "provider" -> ProviderForm(config, dest.index, onClose = onBack) { onSaveRoot(it, true) }
            "group" -> GroupForm(config, dest.index, onClose = onBack) { onSaveRoot(it, true) }
            "rule" -> RuleForm(config, dest.index, onClose = onBack, onSave = { onSaveRoot(it, true) })
            "rule-disabled" -> RuleForm(config, null, onClose = onBack,
                onSave = { onSaveRoot(it, true) }, disabledIndex = dest.index)
            "dns" -> DnsServerForm(config, dest.index, onClose = onBack) { onSaveRoot(it, true) }
            "dnsrule" -> DnsRuleForm(config, dest.index, onClose = onBack, onSave = { onSaveRoot(it, true) })
            "dnsrule-disabled" -> DnsRuleForm(config, null, onClose = onBack,
                onSave = { onSaveRoot(it, true) }, disabledIndex = dest.index)
            else -> RuleSetForm(config, dest.index, onClose = onBack) { onSaveRoot(it, true) }
        }
        is Dest.ProfileInput -> ProfileInputPage(dest.kind, profilesApi,
            onBack = onBack, onDone = { onBack(); onReload() }, toast = toast)
        is Dest.NodeImport -> NodeImportPage(config, dest.initial, onBack = onBack,
            onScan = { onPush(Dest.Qr("node-import")) }) { onSaveRoot(it, true) }
        is Dest.Qr -> QrScannerPage(
            title = if (dest.target == "profile") "扫码导入配置" else "扫码导入节点",
            onBack = onBack,
        ) { text ->
            when (dest.target) {
                "profile" -> {
                    // QR content is either a config URL or a subscription link.
                    scope.launch {
                        runCatching {
                          withContext(Dispatchers.IO) {
                            val trimmed = text.trim()
                            if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                                val content = HTTPClient.getString(trimmed)
                                val looksConfig = runCatching { JSONObject(content) }.isSuccess
                                if (looksConfig) {
                                    profilesApi.save(mapOf("name" to "扫码配置", "url" to trimmed,
                                        "content" to content, "autoUpdate" to true))
                                } else {
                                    // Node subscription: create config from default
                                    // template; user adds it as provider in editor.
                                    profilesApi.save(mapOf("name" to "扫码订阅",
                                        "content" to Libbox.getUIDefaultConfig().value))
                                    toast("已创建配置，请在代理集添加订阅链接")
                                }
                            } else {
                                profilesApi.save(mapOf("name" to "扫码配置", "content" to trimmed))
                            }
                          }
                        }.onSuccess { toast("导入成功"); onBack(); onReload() }
                            .onFailure { toast(friendlyError(it, "扫码导入失败")) }
                    }
                }
                "node-import" -> { onBack(); onPush(Dest.NodeImport(text)) }
                else -> onPush(Dest.NodeImport(text))
            }
        }
        is Dest.Tool -> when (dest.kind) {
            "tailscale" -> TailscalePage(config, status, onBack = onBack) { onSaveRoot(it, false) }
            "warp" -> WarpPage(selectedId, config.root.toString(), applySelected,
                onBack = onBack, onChanged = onReload)
            "diagnostics" -> DiagnosticsPage(status, onBack = onBack)
            "settings" -> SettingsPage(onBack = onBack)
            "backup" -> BackupPage(
                displayProfileName(profiles.firstOrNull { it.id == selectedId }?.name ?: "配置"),
                prettyJson(config.root), onBack = onBack,
            ) { name, content ->
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) { profilesApi.save(mapOf("name" to name, "content" to content)) }
                    }.onSuccess { toast("已恢复为新配置"); onReload() }
                        .onFailure { toast(friendlyError(it, "恢复失败")) }
                }
            }
            "remote" -> RemotePage(onBack = onBack)
            else -> AboutPage(onBack = onBack)
        }
        is Dest.Processing -> ProcessingPage(dest.kind, config, onBack = onBack,
            onSave = { onSaveRoot(it, false) }, onSaveQuiet = onSaveRootQuiet)
        is Dest.GenericList -> ListScaffold(dest.title, onBack) {
            Spacer(Modifier.height(12.dp))
            StashCard {
                if (dest.items.isEmpty()) FormRow("暂无内容", "")
                dest.items.forEachIndexed { index, item ->
                    if (index > 0) Hairline()
                    FormRow(item.substringBefore("  "), item.substringAfter("  ", ""))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun JsonEditorPage(initial: String, onBack: () -> Unit, onSave: (String) -> Unit) {
    var json by remember(initial) { mutableStateOf(initial) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusOk by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Line number from org.json ("at character N") or core errors
    // ("line N" / "file:N:M"), when present.
    fun errorLine(error: Throwable, text: String): Int? {
        val message = error.message.orEmpty()
        Regex("""at character (\d+)""").find(message)?.groupValues?.get(1)?.toIntOrNull()?.let { offset ->
            return text.take(offset.coerceIn(0, text.length)).count { it == '\n' } + 1
        }
        Regex("""line (\d+)""", RegexOption.IGNORE_CASE).find(message)
            ?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex(""":(\d+):\d+""").find(message)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return null
    }
    fun report(ok: Boolean, text: String) {
        statusOk = ok
        status = text
        Snack.show(text)
    }
    Box(Modifier.fillMaxSize().background(StashColors.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Capsule("取消") { onBack() }
                Text("编辑 JSON", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = StashColors.text)
                Box(Modifier.clip(RoundedCornerShape(999.dp)).background(StashColors.blue)
                    .clickable { onSave(json) }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("完成", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Capsule("格式化") {
                    runCatching { prettyJson(json) }.onSuccess { formatted ->
                        json = formatted
                        report(true, "已格式化")
                    }.onFailure { error ->
                        val line = errorLine(error, json)
                        report(false, "格式化失败：JSON 语法错误" + (line?.let { "（第 $it 行附近）" } ?: ""))
                    }
                }
                Capsule("验证配置") {
                    val text = json
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                JSONObject(text.trim())
                                Libbox.checkConfig(text)
                            }
                        }.onSuccess {
                            report(true, "配置验证通过")
                        }.onFailure { error ->
                            val line = errorLine(error, text)
                            val syntax = error is org.json.JSONException
                            report(
                                false,
                                (if (syntax) "JSON 语法错误" else "配置验证失败") +
                                    (line?.let { "（第 $it 行附近）" } ?: "，请检查配置内容"),
                            )
                        }
                    }
                }
                status?.let { text ->
                    Text(
                        text,
                        color = if (statusOk) StashColors.green else StashColors.red,
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            StashTextField(
                json, { json = it },
                modifier = Modifier.fillMaxSize(),
                monospace = true,
            )
        }
    }
}

@Composable
private fun ProfileInputPage(kind: String, api: BoxProfiles, onBack: () -> Unit, onDone: () -> Unit, toast: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val title = when (kind) { "url" -> "从 URL 下载"; "subscription" -> "从订阅链接创建"; else -> "空配置" }
    FormScaffold(title, onBack, onDone = {
        if (busy) return@FormScaffold
        busy = true
        scope.launch {
            runCatching {
              withContext(Dispatchers.IO) {
                val profileName = name.ifBlank { "新配置" }
                when (kind) {
                    "empty" -> api.save(mapOf("name" to profileName, "content" to "{}"))
                    "url" -> {
                        val content = HTTPClient.getString(link.trim())
                        api.save(mapOf("name" to profileName, "url" to link.trim(), "content" to content, "autoUpdate" to true))
                    }
                    else -> {
                        // Subscription link: default template + provider entry.
                        val root = JSONObject(Libbox.getUIDefaultConfig().value)
                        val providers = root.optJSONArray("providers") ?: JSONArray().also { root.put("providers", it) }
                        providers.put(JSONObject()
                            .put("type", "remote").put("tag", profileName)
                            .put("url", link.trim()).put("update_interval", "6h"))
                        api.save(mapOf("name" to profileName, "content" to root.toString()))
                    }
                }
              }
            }.onSuccess { toast("已保存"); onDone() }
                .onFailure { toast(friendlyError(it, "保存失败")); busy = false }
        }
    }) {
        GroupTitle(title)
        StashCard {
            Column(Modifier.padding(16.dp)) {
                StashTextField(name, { name = it }, label = "名称", singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                if (kind == "url" || kind == "subscription") {
                    Spacer(Modifier.height(10.dp))
                    StashTextField(link, { link = it }, label = "链接", singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                }
                if (busy) Text("处理中…", color = StashColors.secondary, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 10.dp))
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun HomePage(
    profileName: String, status: Status, config: ConfigInfo, runtimeGroups: List<Group>,
    onProfiles: () -> Unit, onToggleService: () -> Unit,
    onOpenPage: (Dest) -> Unit, onGoProxies: () -> Unit,
    onToggleSwitch: (String, Boolean) -> Unit, onMode: (String) -> Unit,
) {
    var mode by remember(config.revision) {
        mutableStateOf(when (config.root.optJSONObject("experimental")?.optJSONObject("clash_api")
            ?.optString("default_mode")?.lowercase()) { "global" -> "全局"; "direct" -> "直连"; else -> "规则" })
    }
    val experimental = config.root.optJSONObject("experimental")
    val switches = mapOf(
        "模块" to experimental?.optJSONArray("modules").toObjects().any { it.optBoolean("enabled") },
        "改写" to (experimental?.optJSONObject("http_rewrite")?.optBoolean("enabled") == true),
        "MitM" to (experimental?.optJSONObject("mitm")?.optBoolean("enabled") == true),
        "脚本" to (experimental?.optJSONObject("scripts")?.optBoolean("enabled") == true),
    )
    val processingKind = mapOf("模块" to "modules", "改写" to "rewrite", "MitM" to "mitm", "脚本" to "scripts")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 104.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Capsule(profileName) { onProfiles() }
            OverlayIconDropdownMenu(
                entry = DropdownEntry(listOf("规则", "全局", "直连").map { item ->
                    DropdownItem(text = item, selected = item == mode,
                        onClick = { mode = item; onMode(item) })
                }),
                backgroundColor = StashColors.card, cornerRadius = 999.dp,
                minWidth = 0.dp, minHeight = 36.dp,
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(mode, color = StashColors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    // Basic.ArrowUpDown is the dropdown chevron pair;
                    // extended.ExpandMore is a fullscreen-expand glyph
                    // (corners + dot) and looked broken here.
                    Icon(MiuixIcons.Basic.ArrowUpDown, contentDescription = null,
                        tint = StashColors.secondary,
                        modifier = Modifier.width(11.dp).height(17.dp))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        StashCard {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(when (status) { Status.Started -> "运行中"; Status.Starting -> "启动中"; Status.Stopping -> "停止中"; else -> "未连接" },
                        fontSize = 20.sp, fontWeight = FontWeight.Bold, color = StashColors.text,
                        modifier = Modifier.testTag("service-status"))
                    Text(runtimeGroups.firstOrNull()?.let { "${it.tag} → ${it.selected}" } ?: "轻点连接",
                        color = StashColors.secondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.size(56.dp).testTag("service-power").clip(CircleShape)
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
            Triple("模块", MiuixIcons.Layers, StashColors.purple), Triple("改写", MiuixIcons.Edit, StashColors.purple),
            Triple("MitM", MiuixIcons.Lock, StashColors.blue), Triple("脚本", MiuixIcons.Notes, StashColors.blue),
        ).chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (title, icon, color) ->
                    SwitchTile(icon, color, title, switches[title] == true,
                        onToggle = { onToggleSwitch(title, it) },
                        onOpen = { onOpenPage(Dest.Processing(processingKind[title] ?: "modules")) },
                        modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        StashCard {
            FormRow("代理", runtimeGroups.firstOrNull()?.selected ?: "${config.groups.size} 个策略组", chevron = true) {
                onGoProxies()
            }
            Hairline()
            FormRow("本地节点", "${config.nodes.size}", chevron = true) { onOpenPage(Dest.Nodes) }
            Hairline()
            FormRow("网络", if (status == Status.Started) "已连接" else "未连接", chevron = true) {
                onOpenPage(Dest.Connections)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            InfoTile("规则", "${config.rules.size} 条 · ${config.ruleSets.size} 规则集", Modifier.weight(1f)) {
                onOpenPage(Dest.Rules)
            }
            InfoTile("DNS", "${config.dnsServers.size} 个服务器", Modifier.weight(1f)) {
                onOpenPage(Dest.Dns)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            InfoTile("流量统计", "今天", Modifier.weight(1f)) { onOpenPage(Dest.Traffic) }
            InfoTile("日志", "查看", Modifier.weight(1f)) { onOpenPage(Dest.Logs) }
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProxiesPage(
    config: ConfigInfo, runtimeGroups: List<Group>, status: Status,
    providerInfo: Map<String, ProviderInfo>,
    testingGroups: Map<String, Long>, onTest: (String) -> Unit,
    onEditGroup: (String) -> Unit, onEditProvider: (Int) -> Unit, onAddProvider: () -> Unit,
    onRefreshProvider: (String) -> Unit,
    onSelectDefault: (String, String) -> Unit,
    onSelect: (String, String) -> Unit,
) {
    var providerTab by remember { mutableStateOf(false) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 12.dp)) {
        Text("代理", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = StashColors.text)
        Spacer(Modifier.height(10.dp))
        Segmented(listOf("代理", "提供商"), if (providerTab) 1 else 0) { providerTab = it == 1 }
        Spacer(Modifier.height(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 104.dp)) {
            if (!providerTab) {
                if (runtimeGroups.isNotEmpty()) {
                    items(runtimeGroups) { group ->
                        StashCard {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)
                                    .combinedClickable(
                                        onClick = { expanded[group.tag] = expanded[group.tag] != true },
                                        onLongClick = { onEditGroup(group.tag) },
                                    )
                                    .padding(vertical = 7.dp)) {
                                    Text(group.tag, fontSize = 16.sp, color = StashColors.text,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(group.selected, fontSize = 13.sp, color = StashColors.secondary,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(if (testingGroups.containsKey(group.tag)) "测速中…" else "测速",
                                    color = StashColors.blue, fontSize = 14.sp,
                                    modifier = Modifier.clickable { onTest(group.tag) }.padding(8.dp))
                                Text("⋯", color = StashColors.blue, fontSize = 18.sp,
                                    modifier = Modifier.clickable { onEditGroup(group.tag) }.padding(8.dp))
                            }
                            if (expanded[group.tag] == true) {
                                group.items.forEach { item ->
                                    Hairline(32)
                                    Row(Modifier.fillMaxWidth().clickable { onSelect(group.tag, item.tag) }
                                        .padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (item.tag == group.selected) "✓" else "",
                                            color = StashColors.blue, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                            modifier = Modifier.width(20.dp))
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
                    // Service stopped: tapping a group expands its members
                    // (tap a member to set it as default); editing is the
                    // ⋯ button or long-press, never the plain tap.
                    items(config.groups) { group ->
                        val tag = group.optString("tag")
                        val members = group.optJSONArray("outbounds")
                            ?.let { array -> (0 until array.length()).map { array.optString(it) } }
                            ?: emptyList()
                        val providerRefs = group.optJSONArray("providers")
                            ?.let { array -> (0 until array.length()).map { array.optString(it) } }
                            ?: emptyList()
                        val default = group.optString("default")
                        StashCard {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)
                                    .combinedClickable(
                                        onClick = { expanded[tag] = expanded[tag] != true },
                                        onLongClick = { onEditGroup(tag) },
                                    )
                                    .padding(vertical = 7.dp)) {
                                    Text(tag, fontSize = 16.sp, color = StashColors.text,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        listOf(group.optString("type"), default)
                                            .filter { it.isNotEmpty() }.joinToString(" · "),
                                        fontSize = 13.sp, color = StashColors.secondary,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(if (expanded[tag] == true) "⌃" else "⌄",
                                    color = StashColors.secondary, fontSize = 16.sp,
                                    modifier = Modifier.clickable { expanded[tag] = expanded[tag] != true }.padding(8.dp))
                                Text("⋯", color = StashColors.blue, fontSize = 18.sp,
                                    modifier = Modifier.clickable { onEditGroup(tag) }.padding(8.dp))
                            }
                            if (expanded[tag] == true) {
                                if (members.isEmpty() && providerRefs.isEmpty() &&
                                    group.optBoolean("use_all_providers") != true) {
                                    Hairline(32); FormRow("暂无成员，点 ⋯ 编辑添加", "")
                                }
                                members.forEach { member ->
                                    Hairline(32)
                                    Row(Modifier.fillMaxWidth()
                                        .clickable { onSelectDefault(tag, member) }
                                        .padding(horizontal = 16.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (member == default) "✓" else "",
                                            color = StashColors.blue, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                            modifier = Modifier.width(20.dp))
                                        Text(member, fontSize = 15.sp, color = StashColors.text,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("设为默认", color = StashColors.secondary, fontSize = 12.sp)
                                    }
                                }
                                providerRefs.forEach { ref ->
                                    Hairline(32)
                                    FormRow(ref, "代理集 · 启动后显示节点")
                                }
                                if (group.optBoolean("use_all_providers") == true) {
                                    Hairline(32)
                                    FormRow("全部代理集", "启动后显示节点")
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
                    val tag = provider.optString("tag")
                    val info = providerInfo[tag]
                    // Provider nodes surface inside groups as "tag/node".
                    val nodes = runtimeGroups.flatMap { group ->
                        group.items.filter { it.tag.startsWith("$tag/") }
                            .map { group to it }
                    }.distinctBy { it.second.tag }
                    StashCard {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)
                                .combinedClickable(
                                    onClick = { expanded[tag] = expanded[tag] != true },
                                    onLongClick = { onEditProvider(index) },
                                )
                                .padding(vertical = 4.dp)) {
                                Text(tag, fontSize = 16.sp, color = StashColors.text,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val subtitle = providerInfoText(info)
                                Text(subtitle.ifEmpty { provider.optString("type") },
                                    fontSize = 12.sp, color = StashColors.secondary,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (info?.hasInfo == true && info.total > 0) {
                                    Spacer(Modifier.height(6.dp))
                                    val fraction = ((info.upload + info.download).toFloat() / info.total).coerceIn(0f, 1f)
                                    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp))
                                        .background(StashColors.separator)) {
                                        Box(Modifier.fillMaxWidth(fraction).height(5.dp)
                                            .clip(RoundedCornerShape(999.dp)).background(StashColors.blue))
                                    }
                                }
                            }
                            Text("刷新", color = StashColors.blue, fontSize = 14.sp,
                                modifier = Modifier.clickable { onRefreshProvider(tag) }.padding(8.dp))
                            Text("⋯", color = StashColors.blue, fontSize = 18.sp,
                                modifier = Modifier.clickable { onEditProvider(index) }.padding(8.dp))
                        }
                        if (expanded[tag] == true) {
                            if (nodes.isNotEmpty()) {
                                nodes.forEach { (group, item) ->
                                    Hairline(32)
                                    Row(Modifier.fillMaxWidth()
                                        .clickable { onSelect(group.tag, item.tag) }
                                        .padding(horizontal = 16.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (item.tag == group.selected) "✓" else "",
                                            color = StashColors.blue, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                            modifier = Modifier.width(20.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(item.tag.removePrefix("$tag/"), fontSize = 15.sp,
                                                color = StashColors.text, maxLines = 1,
                                                overflow = TextOverflow.Ellipsis)
                                            Text("${group.tag} · ${item.displayType}", fontSize = 12.sp,
                                                color = StashColors.secondary)
                                        }
                                        if (testingGroups.containsKey(group.tag) && item.urlTestDelay <= 0) {
                                            Text("测速中", color = StashColors.secondary, fontSize = 12.sp)
                                        } else DelayChip(item.urlTestDelay)
                                    }
                                }
                            } else {
                                val url = provider.optString("url")
                                if (url.isNotEmpty()) { Hairline(32); FormRow("链接", url) }
                                if ((info?.updatedAt ?: 0) > 0) {
                                    Hairline(32)
                                    FormRow("更新于", SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                                        .format(Date(info!!.updatedAt)))
                                }
                                Hairline(32)
                                FormRow(if (status == Status.Started) "节点在代理组内显示" else "启动后显示节点", "")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolsPage(onOpenPage: (Dest) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 104.dp)) {
        Text("工具", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = StashColors.text)
        GroupTitle("工具")
        StashCard {
            listOf(
                Triple(MiuixIcons.ListView, StashColors.purple, "Tailscale" to "tailscale"),
                Triple(MiuixIcons.Location, StashColors.teal, "WARP" to "warp"),
                Triple(MiuixIcons.Info, StashColors.orange, "诊断" to "diagnostics"),
                Triple(MiuixIcons.ScreenMirroring, StashColors.blue, "远程控制" to "remote"),
                Triple(MiuixIcons.Backup, StashColors.green, "备份与恢复" to "backup"),
            ).forEachIndexed { index, (icon, color, labelKind) ->
                if (index > 0) Hairline(58)
                IconRow(icon, color, labelKind.first) { onOpenPage(Dest.Tool(labelKind.second)) }
            }
        }
        GroupTitle("通用")
        StashCard {
            IconRow(MiuixIcons.Theme, StashColors.purple, "主题", when (ThemeState.mode) { "dark" -> "深色"; "light" -> "浅色"; else -> "跟随系统" }) {
                onOpenPage(Dest.Theme)
            }
            Hairline(58)
            IconRow(MiuixIcons.Settings, StashColors.secondary, "设置") { onOpenPage(Dest.Tool("settings")) }
            Hairline(58)
            IconRow(MiuixIcons.Info, StashColors.blue, "关于", com.sbr.box.BuildConfig.VERSION_NAME) { onOpenPage(Dest.Tool("about")) }
        }
    }
}

/** Configuration list as a full-screen page (Stash sheet), not a bottom sheet. */
@Composable
private fun ProfilePage(
    profiles: List<Profile>, selectedId: Long, api: BoxProfiles,
    onBack: () -> Unit, onSelect: (Long) -> Unit, onChanged: () -> Unit,
    onPush: (Dest) -> Unit, toast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Profile?>(null) }
    val swipeState = rememberSwipeDeleteState()
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            runCatching {
                // Real display name from the provider; lastPathSegment is
                // an opaque document id like "msf:29" on many pickers.
                val displayName = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.query(
                            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0) else null
                        }
                    }.getOrNull()
                }
                val cleaned = displayName?.substringAfterLast('/')?.trim()
                    ?.removeSuffix(".json")?.removeSuffix(".bpf")
                val name = cleaned?.takeIf {
                    it.isNotBlank() && !it.contains(':') && it.length <= 80
                } ?: "导入配置"
                val content = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: error("无法读取文件")
                }
                withContext(Dispatchers.IO) {
                    api.save(mapOf("name" to name, "content" to content))
                }
                name
            }.onSuccess { name ->
                toast(if (name == "导入配置") "导入成功，可点改名修改名称" else "导入成功：$name")
                onChanged()
            }.onFailure { toast(friendlyError(it, "文件导入失败")) }
        }
    }
    fun refreshRemote() {
        if (refreshing) return
        val remote = profiles.filter {
            it.typed.type == TypedProfile.Type.Remote && it.typed.remoteURL.isNotBlank()
        }
        if (remote.isEmpty()) { toast("没有可更新的远程配置"); onChanged(); return }
        refreshing = true
        scope.launch {
            var ok = 0
            var failed = 0
            for (profile in remote) {
                runCatching { withContext(Dispatchers.IO) { api.update(profile.id) } }
                    .onSuccess { ok++ }.onFailure { failed++ }
            }
            refreshing = false
            toast(when {
                failed == 0 -> "已更新 $ok 个远程配置"
                ok == 0 -> "更新失败，请检查网络"
                else -> "已更新 $ok 个，失败 $failed 个"
            })
            onChanged()
        }
    }
    Box(Modifier.fillMaxSize().background(StashColors.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 32.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Capsule("✕") { onBack() }
                Text("配置列表", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = StashColors.text)
                Capsule(if (refreshing) "更新中…" else "↻") { refreshRemote() }
            }
            confirmDelete?.let { target ->
                Spacer(Modifier.height(12.dp))
                StashCard {
                    Column(Modifier.padding(16.dp)) {
                        Text("删除配置「${displayProfileName(target.name)}」？此操作不可恢复。",
                            fontSize = 15.sp, color = StashColors.text)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Capsule("取消") { confirmDelete = null }
                            Box(Modifier.clip(RoundedCornerShape(999.dp)).background(StashColors.red)
                                .clickable {
                                    confirmDelete = null
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) { api.delete(target.id) }
                                        }.onSuccess { toast("已删除"); onChanged() }
                                            .onFailure { toast(friendlyError(it, "删除失败")) }
                                    }
                                }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Text("确认删除", color = Color.White, fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            GroupTitle("配置文件")
            StashCard {
                profiles.forEachIndexed { index, profile ->
                    if (index > 0) Hairline()
                    SwipeDeleteRow(swipeState, key = profile.id, onDelete = {
                        when {
                            profiles.size <= 1 -> toast("至少保留一个配置")
                            profile.id == selectedId ->
                                toast("当前选中的配置不能删除，请先切换到其他配置")
                            else -> confirmDelete = profile
                        }
                    }) {
                    Row(Modifier.fillMaxWidth().clickable { onSelect(profile.id) }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(displayProfileName(profile.name), fontSize = 16.sp, color = StashColors.text,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                (if (profile.typed.type == TypedProfile.Type.Remote) "远程 · " else "") +
                                    "最后修改：${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(profile.typed.lastUpdated.time))}",
                                fontSize = 13.sp, color = StashColors.secondary)
                        }
                        Text("改名", color = StashColors.blue, fontSize = 14.sp,
                            modifier = Modifier.clickable {
                                onPush(Dest.RenameProfile(profile.id, profile.name))
                            }.padding(6.dp))
                        if (profile.id == selectedId) Text("✓", color = StashColors.blue, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                    }
                }
                if (profiles.isEmpty()) FormRow("暂无配置", "")
            }
            GroupTitle("导入")
            StashCard {
                IconRow(MiuixIcons.Download, StashColors.purple, "从 URL 下载", blueLabel = true) { onPush(Dest.ProfileInput("url")) }
                Hairline(58)
                IconRow(MiuixIcons.Scan, StashColors.purple, "从二维码下载", blueLabel = true) { onPush(Dest.Qr("profile")) }
                Hairline(58)
                IconRow(MiuixIcons.Import, StashColors.purple, "从文件中导入", blueLabel = true) { filePicker.launch(arrayOf("*/*")) }
            }
            GroupTitle("编辑")
            StashCard {
                IconRow(MiuixIcons.Edit, StashColors.blue, "编辑", blueLabel = true) { onPush(Dest.JsonEditor) }
                Hairline(58)
                IconRow(MiuixIcons.GridView, StashColors.blue, "可视化编辑器", blueLabel = true) { onPush(Dest.Editor) }
            }
            GroupTitle("创建")
            StashCard {
                IconRow(MiuixIcons.Download, StashColors.teal, "从服务提供商链接创建", blueLabel = true) {
                    onPush(Dest.ProfileInput("subscription"))
                }
                Hairline(58)
                IconRow(MiuixIcons.AddCircle, StashColors.teal, "创建一个空的配置文件", blueLabel = true) {
                    onPush(Dest.ProfileInput("empty"))
                }
                Hairline(58)
                IconRow(MiuixIcons.Copy, StashColors.green, "复制当前配置", blueLabel = true) {
                    val current = profiles.firstOrNull { it.id == selectedId }
                    if (current != null) scope.launch {
                        runCatching {
                            val content = withContext(Dispatchers.IO) { File(current.typed.path).readText() }
                            withContext(Dispatchers.IO) {
                                api.save(mapOf("name" to "${current.name} 副本", "content" to content))
                            }
                        }.onSuccess { toast("已复制"); onChanged() }
                            .onFailure { toast(friendlyError(it, "复制失败")) }
                    }
                }
            }
        }
    }
}


@Composable
private fun RenameProfilePage(
    id: Long, currentName: String, api: BoxProfiles,
    onBack: () -> Unit, onDone: () -> Unit, toast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember(id) { mutableStateOf(currentName) }
    FormScaffold("改名", onBack, onDone = {
        if (name.isBlank()) { toast("请填写配置名称"); return@FormScaffold }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { api.rename(id, name) } }
                .onSuccess { toast("已改名"); onDone() }
                .onFailure { toast(friendlyError(it, "改名失败")) }
        }
    }) {
        GroupTitle("配置名称")
        StashCard {
            Column(Modifier.padding(16.dp)) {
                StashTextField(name, { name = it }, label = "名称", singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun RuleImportPage(config: ConfigInfo, onBack: () -> Unit, onSave: (JSONObject) -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    fun parse() {
        val (rules, errs) = parseRuleLines(text)
        preview = rules; errors = errs
    }
    ListScaffold("粘贴导入规则", onBack) {
        GroupTitle("一行一条")
        StashCard {
            Column(Modifier.padding(16.dp)) {
                StashTextField(
                    text, { text = it },
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                    label = "DOMAIN-SUFFIX,example.com,代理\nIP-CIDR,1.2.3.0/24,DIRECT\n{\"domain_suffix\":[\"a.com\"],\"action\":\"route\",\"outbound\":\"代理\"}",
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Capsule("解析预览") { parse() }
                    Capsule("粘贴") {
                        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                        text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                            ?.getItemAt(0)?.coerceToText(context)?.toString() ?: ""
                        if (text.isNotBlank()) parse()
                    }
                }
                Text("支持 Clash 格式、JSON 对象、条件=值,目标；# 开头为注释。",
                    color = StashColors.secondary, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 8.dp))
            }
        }
        if (errors.isNotEmpty()) {
            GroupTitle("无法解析（${errors.size} 行）")
            StashCard {
                errors.forEachIndexed { index, error ->
                    if (index > 0) Hairline()
                    FormRow(error, "")
                }
            }
        }
        if (preview.isNotEmpty()) {
            GroupTitle("预览（${preview.size} 条，追加到规则末尾）")
            StashCard {
                preview.forEachIndexed { index, rule ->
                    if (index > 0) Hairline()
                    FormRow(ruleLabel(rule).substringBefore("  "),
                        ruleLabel(rule).substringAfter("  ", ""))
                }
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(StashColors.blue)
                .clickable {
                    val root = config.root.deepCopy()
                    val rules = root.ensureObject("route").ensureArray("rules")
                    preview.forEach { rules.put(it) }
                    onSave(root)
                }.padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
                Text("导入 ${preview.size} 条规则", color = Color.White, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Visual editor as a full-screen page; rows push sub-pages on the stack. */
@Composable
private fun EditorPage(config: ConfigInfo, onBack: () -> Unit, onPush: (Dest) -> Unit) {
    val experimental = config.root.optJSONObject("experimental")
    fun count(section: String, key: String): Int =
        experimental?.optJSONObject(section)?.optJSONArray(key)?.length() ?: 0
    val moduleCount = experimental?.optJSONArray("modules")?.length() ?: 0
    val mitmHosts = experimental?.optJSONObject("mitm")?.optJSONArray("hosts")?.length() ?: 0
    Box(Modifier.fillMaxSize().background(StashColors.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 32.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Capsule("‹") { onBack() }
                Text("可视化编辑器", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = StashColors.text)
                Capsule("{ }") { onPush(Dest.JsonEditor) }
            }
            GroupTitle("通用")
            StashCard {
                IconRow(MiuixIcons.Tune, StashColors.secondary, "通用") { onPush(Dest.General) }
                Hairline(58)
                IconRow(MiuixIcons.Location, StashColors.blue, "DNS", "${config.dnsServers.size} 服务器 · ${config.dnsRules.size} 规则") { onPush(Dest.Dns) }
            }
            GroupNote("日志级别和 DNS 设置。")
            GroupTitle("代理")
            StashCard {
                IconRow(MiuixIcons.ListView, StashColors.blue, "本地代理", "${config.nodes.size}") { onPush(Dest.Nodes) }
                Hairline(58)
                IconRow(MiuixIcons.Layers, StashColors.teal, "策略组", "${config.groups.size}") { onPush(Dest.Groups) }
                Hairline(58)
                IconRow(MiuixIcons.Download, StashColors.teal, "代理集", "${config.providers.size}") { onPush(Dest.Providers) }
            }
            GroupNote("策略组可以包含单个代理和代理集中的节点。代理集可以加载本地文件，也可以通过 URL 更新。")
            GroupTitle("规则")
            StashCard {
                IconRow(MiuixIcons.Tasks, StashColors.purple, "规则", "${config.rules.size}") { onPush(Dest.Rules) }
                Hairline(58)
                IconRow(MiuixIcons.File, StashColors.purple, "规则集", "${config.ruleSets.size}") { onPush(Dest.RuleSets) }
            }
            GroupNote("规则决定连接的路由方式。规则集可以汇集大量规则，并可从本地文件或 URL 加载。")
            GroupTitle("模块")
            StashCard {
                IconRow(MiuixIcons.Layers, StashColors.purple, "模块", "$moduleCount") { onPush(Dest.Processing("modules")) }
            }
            GroupTitle("HTTP 引擎")
            StashCard {
                IconRow(MiuixIcons.Lock, Color(0xFF1C3D5A), "CA 证书 / MitM", "$mitmHosts 主机") {
                    onPush(Dest.Processing("mitm"))
                }
                Hairline(58)
                IconRow(MiuixIcons.Lock, StashColors.orange, "MitM 主机", "$mitmHosts") { onPush(Dest.Processing("mitm")) }
            }
            GroupTitle("HTTP 改写")
            StashCard {
                IconRow(MiuixIcons.Link, StashColors.teal, "URL 改写", "${count("http_rewrite", "url_rewrite")}") {
                    onPush(Dest.Processing("rewrite"))
                }
                Hairline(58)
                IconRow(MiuixIcons.Edit, StashColors.teal, "头部改写", "${count("http_rewrite", "header_rewrite")}") {
                    onPush(Dest.Processing("rewrite"))
                }
                Hairline(58)
                IconRow(MiuixIcons.Notes, StashColors.teal, "正文改写", "${count("http_rewrite", "body_rewrite")}") {
                    onPush(Dest.Processing("rewrite"))
                }
                Hairline(58)
                IconRow(MiuixIcons.Reply, StashColors.blue, "模拟响应", "${count("http_rewrite", "map_local")}") {
                    onPush(Dest.Processing("rewrite"))
                }
            }
            GroupTitle("脚本")
            StashCard {
                IconRow(MiuixIcons.Notes, StashColors.purple, "脚本集", "${count("scripts", "generic")}") {
                    onPush(Dest.Processing("scripts"))
                }
                Hairline(58)
                IconRow(MiuixIcons.Edit, StashColors.purple, "脚本改写", "${count("scripts", "http")}") {
                    onPush(Dest.Processing("scripts"))
                }
                Hairline(58)
                IconRow(MiuixIcons.GridView, StashColors.purple, "面板", "0") { onPush(Dest.Processing("scripts")) }
                Hairline(58)
                IconRow(MiuixIcons.Timer, StashColors.red, "定时脚本", "${count("scripts", "cron")}") {
                    onPush(Dest.Processing("scripts"))
                }
            }
        }
    }
}
