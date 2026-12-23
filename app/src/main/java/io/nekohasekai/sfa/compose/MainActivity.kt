package io.nekohasekai.sfa.compose

import android.Manifest
import android.content.ClipData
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
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.ViewModelProvider
import io.nekohasekai.sfa.backend.connections.ConnectionsViewModel
import io.nekohasekai.sfa.backend.log.LogViewModel
import io.nekohasekai.sfa.backend.tools.STUNTestViewModel
import io.nekohasekai.sfa.backend.tools.TailscaleStatusViewModel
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
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.animation.core.spring
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.flutter.BoxHost
import io.nekohasekai.sfa.flutter.FlutterReadOnlyBridge
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.dart.DartExecutor
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.sfa.flutter.BoxNodeSubscriptions
import io.nekohasekai.sfa.flutter.BoxProfiles
import io.nekohasekai.sfa.flutter.BoxRuleSets
import io.nekohasekai.sfa.flutter.RuleSetUpdateRequest
import io.nekohasekai.sfa.flutter.RuleSetUpdateProfile
import io.nekohasekai.sfa.flutter.prepareProfileRuleSetUpdate
import io.nekohasekai.sfa.flutter.validateProfileRuleSetUpdate
import io.nekohasekai.sfa.bg.TrafficGroup
import io.nekohasekai.sfa.bg.TrafficPeriod
import io.nekohasekai.sfa.bg.TrafficStore
import io.nekohasekai.sfa.utils.CommandTarget
import io.nekohasekai.sfa.utils.RemoteControlManager
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.AddCircle
import top.yukonga.miuix.kmp.icon.extended.Backup
import top.yukonga.miuix.kmp.icon.extended.Copy
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.icon.extended.File
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Home
import top.yukonga.miuix.kmp.icon.extended.Import
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Layers
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.ListView
import top.yukonga.miuix.kmp.icon.extended.Location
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
import top.yukonga.miuix.kmp.theme.defaultTextStyles
import top.yukonga.miuix.kmp.squircle.squircleSurface
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.em
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    internal lateinit var host: BoxHost
    private var prismPreviewEngine: FlutterEngine? = null
    private var prismPreviewBridge: FlutterReadOnlyBridge? = null
    private val pendingFlutterImports = mutableListOf<Map<String, String?>>()

    internal fun queueFlutterImport(text: String, nameHint: String?) {
        val payload = mapOf("text" to text, "nameHint" to nameHint)
        val bridge = prismPreviewBridge
        if (bridge != null) bridge.enqueueExternalImport(payload)
        else synchronized(pendingFlutterImports) { pendingFlutterImports.add(payload) }
    }

    internal fun takePendingFlutterImports(): List<Map<String, String?>> =
        synchronized(pendingFlutterImports) {
            pendingFlutterImports.toList().also { pendingFlutterImports.clear() }
        }
    private var profileFileDeferred: CompletableDeferred<Pair<String, String>?>? = null
    private var profileExportDeferred: CompletableDeferred<Uri?>? = null
    private val profileExportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val deferred = profileExportDeferred
        profileExportDeferred = null
        deferred?.complete(uri)
    }
    private val profileFileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val deferred = profileFileDeferred
        profileFileDeferred = null
        if (uri == null) {
            deferred?.complete(null)
        } else {
            lifecycleScope.launch {
                runCatching {
                    val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                        ?.takeIf { it.isNotBlank() } ?: "导入配置"
                    val content = withContext(Dispatchers.IO) {
                        contentResolver.openInputStream(uri)?.use { stream ->
                            val bytes = stream.readBytes()
                            require(bytes.size <= 16 * 1024 * 1024) { "配置文件过大（最大 16 MiB）" }
                            bytes.decodeToString()
                        } ?: error("无法读取配置文件")
                    }
                    name to content
                }.onSuccess { deferred?.complete(it) }
                    .onFailure { deferred?.completeExceptionally(it) }
            }
        }
    }

    internal suspend fun pickProfileExportFile(fileName: String): Uri? {
        check(profileExportDeferred == null) { "A profile export picker is already open" }
        val deferred = CompletableDeferred<Uri?>()
        profileExportDeferred = deferred
        profileExportLauncher.launch(fileName)
        return deferred.await()
    }

    internal suspend fun pickProfileFile(): Pair<String, String>? {
        check(profileFileDeferred == null) { "A profile file picker is already open" }
        val deferred = CompletableDeferred<Pair<String, String>?>()
        profileFileDeferred = deferred
        profileFileLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        return deferred.await()
    }


    /** The Activity owns the Flutter engine and every host-side dependency. */
    internal fun obtainPrismPreviewEngine(host: BoxHost): FlutterEngine {
        prismPreviewEngine?.let { return it }
        check(this::host.isInitialized && this.host === host) {
            "Prism preview must use the Activity's existing BoxHost"
        }
        val engine = FlutterEngine(this)
        val profilesApi = BoxProfiles(applySelected = { host.applyProfile() })
        val subscriptionsApi = BoxNodeSubscriptions(applySelected = { host.applyProfile() })
        val ruleSetsApi = BoxRuleSets<RuleSetUpdateProfile>(
            prepare = { request, created ->
                prepareProfileRuleSetUpdate(request, CommandTarget.localSession(), created)
            },
            validate = ::validateProfileRuleSetUpdate,
        )
        val bridge = FlutterReadOnlyBridge(
            messenger = engine.dartExecutor.binaryMessenger,
            pendingExternalImports = ::takePendingFlutterImports,
            context = applicationContext,
            host = host,
            groupsViewModel = ViewModelProvider(this)[GroupsViewModel::class.java],
            connectionsViewModel = ViewModelProvider(this)[ConnectionsViewModel::class.java],
            logViewModel = ViewModelProvider(this)[LogViewModel::class.java],
            profiles = profilesApi,
            subscriptions = subscriptionsApi,
            ruleSets = ruleSetsApi,
            importProfileFile = ::pickProfileFile,
            exportProfileFile = ::pickProfileExportFile,
            stunTestViewModel = ViewModelProvider(this)[STUNTestViewModel::class.java],
            tailscaleStatusViewModel = ViewModelProvider(this)[TailscaleStatusViewModel::class.java],
            scope = lifecycleScope,
        )
        prismPreviewEngine = engine
        prismPreviewBridge = bridge
        engine.dartExecutor.executeDartEntrypoint(DartExecutor.DartEntrypoint.createDefault())
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            engine.lifecycleChannel.appIsResumed()
        }
        return engine
    }

    internal fun releasePrismPreviewEngine(engine: FlutterEngine) {
        if (prismPreviewEngine !== engine) return
        prismPreviewBridge?.close()
        prismPreviewBridge = null
        engine.lifecycleChannel.appIsDetached()
        engine.destroy()
        prismPreviewEngine = null
    }

    /** External entry points (share sheet, file open, sing-box:// deep
     *  link) land here; App collects and really imports them. A flow (not
     *  a one-shot read of [intent]) so onNewIntent while running works. */
    internal val externalIntents = MutableStateFlow<Intent?>(null)

    private fun handleExternalIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        val scheme = intent.data?.scheme
        if (action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE ||
            (action == Intent.ACTION_VIEW && scheme in setOf("sing-box", "file", "content"))
        ) {
            externalIntents.value = Intent(intent)
            // Consume so a config-change recreation does not import twice.
            setIntent(Intent(Intent.ACTION_MAIN))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleExternalIntent(intent)
    }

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
    private var localNetworkDeferred: CompletableDeferred<Boolean>? = null
    private val localNetworkLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        localNetworkDeferred?.complete(granted)
        localNetworkDeferred = null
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
        // Android 17 (API 37): targetSdk 37 apps need the
        // runtime ACCESS_LOCAL_NETWORK grant or the system
        // blocks this app's own sockets to LAN addresses --
        // TUN-captured LAN traffic is re-originated by this
        // UID, so direct-to-LAN died while public worked.
        // Declared in the manifest but never requested before.
        "permission.local_network" -> when {
            Build.VERSION.SDK_INT < 37 -> true
            hasPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) -> true
            else -> {
                val deferred = CompletableDeferred<Boolean>()
                localNetworkDeferred = deferred
                localNetworkLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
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
                        background = Color(0xFFF0F7FA), surface = Color(0xFFF0F7FA),
                        surfaceVariant = Color.White, surfaceContainer = Color.White,
                        surfaceContainerHigh = Color.White,
                        onSurface = Color.Black, onSurfaceVariantSummary = IosTokens.lightSecondary,
                        dividerLine = IosTokens.lightSeparator,
                    ),
                    darkColors = darkColorScheme(
                        primary = ThemeState.accent, primaryVariant = ThemeState.accent,
                        background = Color.Black,
                        surface = if (ThemeState.pureBlack) Color.Black else Color(0xFF242424),
                        surfaceVariant = Color(0xFF242424),
                        surfaceContainer = if (ThemeState.pureBlack) Color(0xFF1C1C1E) else Color(0xFF2C2C2E),
                        surfaceContainerHigh = Color(0xFF2C2C2E),
                        onSurface = Color.White, onSurfaceVariantSummary = IosTokens.darkSecondary,
                        dividerLine = IosTokens.darkSeparator,
                    ),
                    keyColor = null,
                )
            }
            MiuixTheme(
                controller = controller,
                textStyles = defaultTextStyles(
                    main = TextStyle(fontSize = 16.sp),
                    paragraph = TextStyle(fontSize = 16.sp, lineHeight = 1.25f.em),
                    body1 = TextStyle(fontSize = 16.sp),
                    body2 = TextStyle(fontSize = 14.sp),
                    button = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    footnote1 = TextStyle(fontSize = 13.sp),
                    footnote2 = TextStyle(fontSize = 11.sp),
                    headline1 = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                    headline2 = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
                    subtitle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                    title1 = TextStyle(fontSize = IosTokens.largeTitle, fontWeight = FontWeight.Bold, letterSpacing = (-0.02f).em),
                    title2 = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02f).em),
                    title3 = TextStyle(fontSize = IosTokens.cardTitle, fontWeight = FontWeight.SemiBold),
                    title4 = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                ),
            ) { App(host, externalIntents) }
        }
        // Only a fresh create handles the launching intent; recreation
        // after rotation/process death must not re-import the same share.
        if (savedInstanceState == null) handleExternalIntent(intent)
    }
    override fun onResume() {
        super.onResume()
        if (::host.isInitialized) host.updateForeground(true)
        prismPreviewEngine?.lifecycleChannel?.appIsResumed()
    }

    override fun onPause() {
        prismPreviewEngine?.lifecycleChannel?.appIsInactive()
        super.onPause()
        if (::host.isInitialized) host.updateForeground(false)
    }

    override fun onStop() {
        prismPreviewEngine?.lifecycleChannel?.appIsPaused()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        prismPreviewEngine?.lifecycleChannel?.let { channel ->
            if (hasFocus) channel.aWindowIsFocused() else channel.noWindowsAreFocused()
        }
    }

    override fun onDestroy() {
        prismPreviewEngine?.let(::releasePrismPreviewEngine)
        super.onDestroy()
    }
}

class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Forward the whole share payload, not just action/data: the
        // text, stream URIs, clip data and read grant are the import.
        val forwarded = Intent(this, MainActivity::class.java).apply {
            action = intent.action
            data = intent.data
            type = intent.type
            intent.extras?.let { putExtras(it) }
            clipData = intent.clipData ?: run {
                val uris = when (intent.action) {
                    Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(
                        intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                    else -> listOfNotNull(IntentCompat.getParcelableExtra(
                        intent, Intent.EXTRA_STREAM, Uri::class.java))
                }
                uris.firstOrNull()?.let { first ->
                    ClipData.newUri(contentResolver, "shared", first).also { clip ->
                        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
                    }
                }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(forwarded)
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
    val inbounds: List<JSONObject> = emptyList(),
    /** Raw-array index of each filtered entry, parallel to the lists
     *  above. Filtering (node vs group, non-object entries) shifts
     *  positions, so deletes/edits must address the raw array through
     *  these, never the filtered position. */
    val nodesRaw: List<Int> = emptyList(),
    val groupsRaw: List<Int> = emptyList(),
    val providersRaw: List<Int> = emptyList(),
    val rulesRaw: List<Int> = emptyList(),
    val ruleSetsRaw: List<Int> = emptyList(),
    val dnsServersRaw: List<Int> = emptyList(),
    val dnsRulesRaw: List<Int> = emptyList(),
    val inboundsRaw: List<Int> = emptyList(),
    /** Revision of the exact file content this config was parsed from;
     *  every save must present it or BoxProfiles rejects the write. */
    val revision: String = "",
    /** Non-null when the file content is not valid JSON. [root] is then
     *  an empty placeholder for display only: saving it would overwrite
     *  the whole profile, so every save path must refuse. */
    val parseError: String? = null,
    /** org.json round-trip risks found in the source text (duplicate
     *  keys collapse, integers beyond 2^53 lose precision). Saving via
     *  the visual editor re-serializes through org.json, so the user is
     *  warned once per revision before the first such save. */
    val lossyWarnings: List<String> = emptyList(),
)

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONArray?.indexedObjects(): List<Pair<Int, JSONObject>> =
    if (this == null) emptyList()
    else (0 until length()).mapNotNull { index -> optJSONObject(index)?.let { index to it } }

/**
 * Scan raw JSON text for what org.json silently destroys on a
 * parse/serialize round-trip: duplicate object keys (last wins) and
 * numbers it cannot represent exactly (integers past 2^53, long
 * decimals). Best-effort lexical scan; strings are skipped properly.
 */
internal fun jsonLossyWarnings(text: String): List<String> {
    val warnings = mutableListOf<String>()
    // Frame: keys seen in this object (null for arrays) + expecting a key.
    class Frame(val keys: MutableSet<String>?) { var expectingKey = keys != null }
    val stack = ArrayDeque<Frame>()
    var i = 0
    fun readString(): String {
        val out = StringBuilder()
        i++ // opening quote
        while (i < text.length) {
            val c = text[i]
            when {
                c == '"' -> { i++; return out.toString() }
                c == '\\' && i + 1 < text.length -> {
                    when (val esc = text[i + 1]) {
                        'u' -> {
                            text.substring(i + 2, minOf(i + 6, text.length))
                                .toIntOrNull(16)?.let { out.append(it.toChar()) }
                            i += 6
                        }
                        'n' -> { out.append('\n'); i += 2 }
                        't' -> { out.append('\t'); i += 2 }
                        'r' -> { out.append('\r'); i += 2 }
                        else -> { out.append(esc); i += 2 }
                    }
                }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }
    var duplicateKeys = 0
    var bigNumbers = 0
    while (i < text.length) {
        when (val c = text[i]) {
            '{' -> { stack.addLast(Frame(mutableSetOf())); i++ }
            '[' -> { stack.addLast(Frame(null)); i++ }
            '}', ']' -> { if (stack.isNotEmpty()) stack.removeLast(); i++ }
            ',' -> { stack.lastOrNull()?.let { if (it.keys != null) it.expectingKey = true }; i++ }
            '"' -> {
                val value = readString()
                val frame = stack.lastOrNull()
                if (frame?.keys != null && frame.expectingKey) {
                    if (!frame.keys.add(value)) duplicateKeys++
                    frame.expectingKey = false
                }
            }
            '-', in '0'..'9' -> {
                var j = i
                while (j < text.length && text[j] in "-+0123456789.eE") j++
                val number = text.substring(i, j)
                val digits = number.filter { it.isDigit() }.trimStart('0')
                val integer = !number.contains('.') && !number.contains('e', true)
                if ((integer && digits.length > 15) || digits.length > 17) bigNumbers++
                i = j
            }
            else -> i++
        }
    }
    if (duplicateKeys > 0) warnings.add("存在 $duplicateKeys 个重复键，保存后只保留最后一个")
    if (bigNumbers > 0) warnings.add("存在 $bigNumbers 个超大数字，保存后可能丢失精度")
    return warnings
}

internal fun parseConfig(content: String): ConfigInfo {
    val revision = ProfileContent.revision(content)
    val root = runCatching { JSONObject(content) }.getOrElse { error ->
        // Never fall back to an empty object that a later save would
        // write over the real profile: flag it and let saves refuse.
        return ConfigInfo(revision = revision, parseError = error.message ?: "JSON 解析失败")
    }
    val outbounds = root.optJSONArray("outbounds").indexedObjects()
    val groupTypes = setOf("selector", "urltest", "loadbalance")
    val nodes = outbounds.filter {
        it.second.optString("type") !in groupTypes &&
            it.second.optString("type") !in setOf("direct", "block", "dns")
    }
    val groups = outbounds.filter { it.second.optString("type") in groupTypes }
    val providers = root.optJSONArray("providers").indexedObjects()
    val rules = root.optJSONObject("route")?.optJSONArray("rules").indexedObjects()
    val ruleSets = root.optJSONObject("route")?.optJSONArray("rule_set").indexedObjects()
    val dnsServers = root.optJSONObject("dns")?.optJSONArray("servers").indexedObjects()
    val dnsRules = root.optJSONObject("dns")?.optJSONArray("rules").indexedObjects()
    val inbounds = root.optJSONArray("inbounds").indexedObjects()
    return ConfigInfo(
        root = root,
        nodes = nodes.map { it.second }, nodesRaw = nodes.map { it.first },
        groups = groups.map { it.second }, groupsRaw = groups.map { it.first },
        providers = providers.map { it.second }, providersRaw = providers.map { it.first },
        rules = rules.map { it.second }, rulesRaw = rules.map { it.first },
        ruleSets = ruleSets.map { it.second }, ruleSetsRaw = ruleSets.map { it.first },
        dnsServers = dnsServers.map { it.second }, dnsServersRaw = dnsServers.map { it.first },
        dnsRules = dnsRules.map { it.second }, dnsRulesRaw = dnsRules.map { it.first },
        inbounds = inbounds.map { it.second }, inboundsRaw = inbounds.map { it.first },
        revision = revision,
        lossyWarnings = jsonLossyWarnings(content),
    )
}


/** Display name from a content provider; lastPathSegment is an opaque
 *  document id like "msf:29" on many pickers and must never become a
 *  profile name. Returns null when no usable name exists. */
internal suspend fun displayNameForUri(context: android.content.Context, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
    }?.substringAfterLast('/')?.trim()
        ?.removeSuffix(".json")?.removeSuffix(".bpf")
        ?.takeIf { it.isNotBlank() && !it.contains(':') && it.length <= 80 }

/**
 * Create a profile whose provider really points at [url]: default
 * template + remote provider entry, so the subscription link is saved
 * in the config instead of being dropped after creating an empty shell.
 */
internal suspend fun importSubscriptionProfile(api: BoxProfiles, name: String, url: String) {
    withContext(Dispatchers.IO) {
        val root = JSONObject(BoxProfiles.RUST_TEST_SEED_CONFIG)
        val providers = root.optJSONArray("providers") ?: JSONArray().also { root.put("providers", it) }
        providers.put(JSONObject()
            .put("type", "remote").put("tag", name)
            .put("url", url).put("update_interval", "6h"))
        api.save(mapOf("name" to name, "content" to prettyJson(root)))
    }
}

private val nodeLinkSchemes = listOf(
    "vmess://", "vless://", "trojan://", "ss://", "ssr://", "hysteria://",
    "hysteria2://", "hy2://", "tuic://", "wireguard://", "socks://", "http://", "https://",
)

/** Import shared/opened text: config JSON, a config/subscription URL, or
 *  node links (opened in node import for preview). Nothing is discarded
 *  silently: unrecognized content is reported. */
private suspend fun importSharedText(
    text: String, nameHint: String?, profilesApi: BoxProfiles,
    toast: (String) -> Unit, onImported: () -> Unit, onNodeLinks: (String) -> Unit,
) {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) { toast("分享内容为空，未导入"); return }
    runCatchingNotCancelled {
        when {
            trimmed.startsWith("{") -> {
                JSONObject(trimmed) // validate before saving anything
                withContext(Dispatchers.IO) {
                    profilesApi.save(mapOf("name" to (nameHint ?: "导入配置"), "content" to trimmed))
                }
                toast("已导入配置"); onImported()
            }
            (trimmed.startsWith("http://") || trimmed.startsWith("https://")) &&
                !trimmed.contains('\n') && !trimmed.contains(' ') -> {
                val content = HTTPClient.getString(trimmed)
                if (runCatching { JSONObject(content) }.isSuccess) {
                    val name = nameHint ?: runCatching { URL(trimmed).host }.getOrNull() ?: "远程配置"
                    withContext(Dispatchers.IO) {
                        profilesApi.save(mapOf("name" to name, "url" to trimmed,
                            "content" to content, "autoUpdate" to true))
                    }
                    toast("已导入远程配置"); onImported()
                } else {
                    // Subscription body: keep the link as a provider.
                    val name = nameHint ?: runCatching { URL(trimmed).host }.getOrNull() ?: "订阅"
                    importSubscriptionProfile(profilesApi, name, trimmed)
                    toast("已导入订阅，启动后拉取节点"); onImported()
                }
            }
            nodeLinkSchemes.any { trimmed.contains(it) } -> onNodeLinks(trimmed)
            else -> toast("无法识别分享内容，未导入")
        }
    }.onFailure { toast(friendlyError(it, "导入失败")) }
}

private suspend fun handleExternalImport(
    context: android.content.Context, intent: Intent,
    onSharedContent: (text: String, nameHint: String?) -> Unit,
    onError: (Throwable) -> Unit,
) {
    val data = intent.data
    when {
        data?.scheme == "sing-box" -> {
            // sing-box://import-remote-profile?url=<encoded>&name=<name>
            // (name may also ride in the fragment).
            val url = data.getQueryParameter("url")?.trim().orEmpty()
            val name = data.getQueryParameter("name")?.trim()?.ifEmpty { null }
                ?: data.fragment?.trim()?.ifEmpty { null }
            if (url.isNotEmpty()) onSharedContent(url, name)
            else onError(IllegalArgumentException("深链缺少 url 参数，未导入"))
        }
        intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE -> {
            val uris = when (intent.action) {
                Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(
                    intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                else -> listOfNotNull(IntentCompat.getParcelableExtra(
                    intent, Intent.EXTRA_STREAM, Uri::class.java))
            }.ifEmpty {
                intent.clipData?.let { clip ->
                    (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
                } ?: emptyList()
            }
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            if (uris.isEmpty() && text.isNullOrBlank()) {
                onError(IllegalArgumentException("分享内容为空，未导入")); return
            }
            uris.forEach { uri ->
                runCatchingNotCancelled {
                    val name = displayNameForUri(context, uri)
                    val content = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            val bytes = stream.readBytes()
                            require(bytes.size <= 16 * 1024 * 1024) { "文件过大" }
                            bytes.decodeToString()
                        } ?: error("无法读取分享文件")
                    }
                    onSharedContent(content, name)
                }.onFailure(onError)
            }
            if (!text.isNullOrBlank()) {
                onSharedContent(text, null)
            }
        }
        data != null && data.scheme in setOf("file", "content") -> {
            runCatchingNotCancelled {
                val name = displayNameForUri(context, data)
                val content = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(data)?.use { stream ->
                        val bytes = stream.readBytes()
                        require(bytes.size <= 16 * 1024 * 1024) { "文件过大" }
                        bytes.decodeToString()
                    } ?: error("无法读取文件")
                }
                onSharedContent(content, name)
            }.onFailure(onError)
        }
    }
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
        "NETWORK" to "network", "PROTOCOL" to "network", "INBOUND" to "inbound",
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
                    var key = clashTypes[type]
                        ?: error(if (type in setOf("GEOIP", "GEOSITE", "SRC-GEOIP"))
                            "$type 不支持，请改用规则集" else "未知规则类型 $type")
                    val rest = line.substringAfter(",")
                    val value = rest.substringBeforeLast(",").trim()
                    val target = rest.substringAfterLast(",", "").trim()
                    require(value.isNotEmpty() && target.isNotEmpty()) { "格式应为 类型,值,目标" }
                    // Surge PROTOCOL,UDP is transport (network);
                    // PROTOCOL,HTTP/TLS/QUIC is the sniffed protocol.
                    if (type == "PROTOCOL") {
                        val lowered = value.lowercase()
                        key = when (lowered) {
                            "tcp", "udp", "icmp" -> "network"
                            "tls", "http", "quic", "dns", "stun", "bittorrent",
                            "dtls", "ssh", "rdp", "ntp" -> "protocol"
                            else -> error(
                                "PROTOCOL 的值「$value」无效" +
                                    "（应为 TCP、UDP、ICMP 或 HTTP、TLS、QUIC 等探测协议）",
                            )
                        }
                    }
                    if (type == "NETWORK") {
                        require(value.lowercase() in setOf("tcp", "udp", "icmp")) {
                            "NETWORK 的值「$value」无效（应为 TCP、UDP 或 ICMP）"
                        }
                    }
                    val normalized =
                        if (key == "network" || key == "protocol") value.lowercase() else value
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
    data object Inbounds : Dest
    data object RuleImport : Dest
    data class RenameProfile(val id: Long, val name: String) : Dest
    data object General : Dest
    data object JsonEditor : Dest
    data object Traffic : Dest
    data object Connections : Dest
    data object Logs : Dest
    data object PrismPreview : Dest
    data class Form(val kind: String, val index: Int?) : Dest
    data class ProfileInput(val kind: String) : Dest
    data class NodeImport(val initial: String = "") : Dest
    data class Qr(val target: String) : Dest
    data class Tool(val kind: String) : Dest
    data class GenericList(val title: String, val items: List<String>) : Dest
}

@Composable
private fun App(host: BoxHost, externalIntents: MutableStateFlow<Intent?>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by host.serviceStatus.collectAsState()
    val remoteServer by RemoteControlManager.remoteServer.collectAsState()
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
    // Optimistic node selection: tapping during a speed test must
    // respond instantly even before the runtime groups snapshot
    // catches up (the kernel no longer holds its service lock
    // during probes, so the select itself is not queued either).
    val optimisticSelections = remember { mutableStateMapOf<String, String>() }
    val profilesApi = remember { BoxProfiles(applySelected = { host.applyProfile() }) }
    val subscriptionsApi = remember { BoxNodeSubscriptions(applySelected = { host.applyProfile() }) }
    fun toast(text: String) { Snack.show(text) }
    // Only the newest reload may publish: a slow stale read finishing
    // after a newer one used to overwrite fresh config with old state.
    val reloadGeneration = remember { java.util.concurrent.atomic.AtomicLong(0) }
    suspend fun reload() {
        val generation = reloadGeneration.incrementAndGet()
        runCatchingNotCancelled {
          withContext(Dispatchers.IO) {
            Settings.dataStore.initialize()
            runCatching { profilesApi.ensureDefault() }
            val list = ProfileManager.list()
            var selected = Settings.selectedProfile
            if (list.none { it.id == selected }) {
                selected = list.firstOrNull()?.id ?: -1L
                if (selected != -1L) Settings.saveProfileSelection(selected)
            }
            // A read failure is not an empty config: keep the previous
            // state and say so, instead of showing "{}" that a save
            // could then write back over the real file.
            val content = list.firstOrNull { it.id == selected }?.let { profile ->
                runCatching { File(profile.typed.path).readText() }
                    .getOrElse { throw IllegalStateException("读取配置失败：${it.message}") }
            } ?: "{}"
            val parsed = parseConfig(content)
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
                if (generation != reloadGeneration.get()) return@withContext
                profiles = list; selectedId = selected; config = parsed
                // Keep locally fetched subscription info when runtime has none.
                providerInfo = info.mapValues { (tag, fresh) ->
                    val old = providerInfo[tag]
                    if (!fresh.hasInfo && old?.hasInfo == true) fresh.copy(
                        upload = old.upload, download = old.download, total = old.total,
                        expire = old.expire, hasInfo = true,
                    ) else fresh
                }
                parsed.parseError?.let {
                    toast("当前配置 JSON 解析失败，已禁止可视化保存，请在 JSON 编辑器修复：$it")
                }
            }
          }
        }.onFailure {
            if (generation == reloadGeneration.get()) toast(friendlyError(it, "加载配置失败"))
        }
    }
    // Saves are serialized and each presents the revision of the config
    // it was derived from. Without the revision BoxProfiles rejects any
    // changed content as "configuration changed" — that was the compose.6
    // save failure on every form and the JSON editor.
    val saveMutex = remember { Mutex() }
    // Revision whose org.json lossy warnings the user already confirmed.
    var lossyAckRevision by remember { mutableStateOf<String?>(null) }
    fun saveRoot(root: JSONObject, popAfter: Boolean = false, quiet: Boolean = false, onDone: (() -> Unit)? = null) {
        // Capture identity now: the root was derived from this config, so
        // presenting a newer revision (after a reload/switch) would
        // silently overwrite newer content with a stale derivation.
        val baseConfig = config
        val profile = profiles.firstOrNull { it.id == selectedId }
        if (baseConfig.parseError != null) {
            toast("配置 JSON 解析失败，已禁止保存以免覆盖原配置，请先在 JSON 编辑器修复")
            return
        }
        if (baseConfig.lossyWarnings.isNotEmpty() && lossyAckRevision != baseConfig.revision) {
            lossyAckRevision = baseConfig.revision
            toast("注意：${baseConfig.lossyWarnings.joinToString("；")}。再次操作确认保存")
            return
        }
        // AppScope, not the composition scope: popping the page (or the
        // activity being recreated) must not cancel a save the user
        // already confirmed, nor turn that cancellation into a
        // 保存失败 toast per queued save.
        AppScope.scope.launch {
            saveMutex.withLock {
                if (profile == null) { toast("无选中配置"); return@withLock }
                runCatchingNotCancelled {
                    withContext(Dispatchers.IO) {
                        profilesApi.save(mapOf(
                            "id" to profile.id, "name" to profile.name,
                            "content" to prettyJson(root), "revision" to baseConfig.revision,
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
        AppScope.scope.launch {
            runCatchingNotCancelled {
                withContext(Dispatchers.IO) {
                    ruleSetsApi.update(RuleSetUpdateRequest(selectedId, config.revision, tag))
                }
            }.onSuccess { toast("规则集 $tag 已更新") }
                .onFailure { toast(friendlyError(it, "规则集更新失败")) }
        }
    }
    fun refreshProvider(tag: String) {
        val provider = config.providers.firstOrNull { it.optString("tag") == tag }
        AppScope.scope.launch {
            var stoppedNote: String? = null
            runCatchingNotCancelled {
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
                            // A 404/500 body is not a subscription: never
                            // report it as refreshed.
                            val code = connection.responseCode
                            require(code in 200..299) { "订阅链接返回 HTTP $code" }
                            val header = connection.getHeaderField("subscription-userinfo")
                            val body = connection.inputStream.use { it.readBytes() }
                            require(body.isNotEmpty()) { "订阅链接返回空内容" }
                            parseSubscriptionUserinfo(header)
                        } finally { connection.disconnect() }
                    }
                    if (info != null) providerInfo = providerInfo + (tag to info.copy(tag = tag,
                        nodeCount = providerInfo[tag]?.nodeCount ?: -1, canUpdate = true))
                    stoppedNote = if (info != null) "已更新 $tag 流量信息，节点启动后刷新"
                        else "订阅可达，节点启动服务后刷新"
                }
            }.onSuccess { toast(stoppedNote ?: "已刷新 $tag"); reload() }
                .onFailure { toast(friendlyError(it, "刷新失败")) }
        }
    }
    LaunchedEffect(Unit) {
        runCatching { host.initialize() }
            .onFailure { toast(friendlyError(it, "初始化失败")) }
        reload()
    }
    // Android reads granted content/file URIs natively. Flutter receives only
    // bounded UTF-8 content, never an opaque content:// URI.
    LaunchedEffect(Unit) {
        externalIntents.collect { intent ->
            if (intent == null) return@collect
            externalIntents.value = null
            handleExternalImport(context, intent, onSharedContent = { text, nameHint ->
                (context as? MainActivity)?.queueFlutterImport(text, nameHint)
                if (stack.lastOrNull() != Dest.PrismPreview) push(Dest.PrismPreview)
            }, onError = { toast(friendlyError(it, "导入失败")) })
        }
    }
    LaunchedEffect(status) { if (status == Status.Started) reload() }
    val selectedProfile = profiles.firstOrNull { it.id == selectedId }

    // System back / edge gesture pops one level; only at the root does the
    // system handle it (exit). Inner pages with their own stack register a
    // later BackHandler and win while they have sub-pages.
    BackHandler(enabled = stack.isNotEmpty()) { pop() }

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
    Box(Modifier.fillMaxSize().pageBackground()) {
        // Tab content extends behind the bottom bar and is captured as
        // its glass backdrop (null = opaque bar: blur off, floating
        // style, or API < 33). Tab pages reserve ~116dp at the bottom
        // so the overlay bar never hides the last item.
        val bottomBackdrop = rememberGlassBackdrop(
            ThemeState.blurEnabled && ThemeState.bottomBarStyle in setOf("edge", "liquid"),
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
                        onMode = { label ->
                            if (CommandTarget.isRemote) {
                                toast("远程控制中，模式切换只作用于本机配置，已取消")
                            } else {
                            // "Rule" is the kernel's built-in default
                            // mode and always exists, rule or not; every
                            // other mode must be defined by a clash_mode
                            // rule in the config. The capsule label
                            // derives from saved config, so a failed
                            // save/dispatch never shows the new mode as
                            // if it took effect.
                            val mode = label
                            val base = config
                            AppScope.scope.launch(Dispatchers.Default) {
                                val root = base.root.deepCopy()
                                if (mode != "Rule" && mode !in clashModeValues(root)) {
                                    withContext(Dispatchers.Main) { toast("配置无 clash_mode=$mode 规则，未切换") }
                                } else {
                                    root.ensureObject("experimental").ensureObject("clash_api")
                                        .put("default_mode", mode)
                                    withContext(Dispatchers.Main) {
                                        saveRoot(root, quiet = true) {
                                            if (status == Status.Started) AppScope.scope.launch(Dispatchers.IO) {
                                                // Save reloads the core with the new
                                                // rules/default; dispatch again so the
                                                // running mode and its cache agree.
                                                runCatchingNotCancelled { Libbox.newStandaloneCommandClient().setClashMode(mode) }
                                                    .onSuccess { withContext(Dispatchers.Main) { toast("已切换到 $label 模式") } }
                                                    .onFailure { error ->
                                                        // Revert default_mode so the
                                                        // capsule does not claim a
                                                        // mode the core rejected.
                                                        withContext(Dispatchers.Main) {
                                                            toast("模式下发失败，已恢复原模式：${error.message}")
                                                            saveRoot(base.root.deepCopy(), quiet = true)
                                                        }
                                                    }
                                            } else {
                                                toast("已切换到 $label 模式，启动后生效")
                                            }
                                        }
                                    }
                                }
                            }
                            }
                        })
                    1 -> ProxiesPage(config, groupsState.groups, status, providerInfo,
                        groupsLoading = groupsState.isLoading,
                        remoteActive = remoteServer != null,
                        onRetryGroups = { AppScope.scope.launch { reload() } },
                        testingGroups = testingGroups,
                        optimisticSelections = optimisticSelections,
                        onTest = { tag ->
                            if (!testingGroups.containsKey(tag)) {
                            testingGroups[tag] = System.currentTimeMillis()
                            scope.launch(Dispatchers.IO) {
                                // CommandTarget routes to the remote server
                                // in remote control; a fresh local client
                                // tested the wrong (local) core.
                                // urlTest blocks until probes finish;
                                // clear the testing state as soon as
                                // it returns (success or failure).
                                runCatchingNotCancelled { CommandTarget.standaloneClient().urlTest(tag) }
                                    .onFailure { withContext(Dispatchers.Main) { toast(it.message ?: "测速失败") } }
                                withContext(Dispatchers.Main) {
                                    testingGroups.remove(tag)
                                    reload()
                                }
                            }
                            }
                        },
                        onEditGroup = { tag ->
                            if (CommandTarget.isRemote) toast("远程控制中，不能编辑本机策略组")
                            else push(Dest.Form("group",
                                config.groups.indexOfFirst { it.optString("tag") == tag }.takeIf { it >= 0 }))
                        },
                        onEditProvider = { push(Dest.Form("provider", it)) },
                        onAddProvider = { push(Dest.Form("provider", null)) },
                        onRefreshProvider = ::refreshProvider,
                        onSelectDefault = { group, node ->
                            if (CommandTarget.isRemote) {
                                // Runtime selection on the remote core,
                                // not a local config edit.
                                scope.launch(Dispatchers.IO) {
                                    runCatchingNotCancelled { CommandTarget.standaloneClient().selectOutbound(group, node) }
                                        .onFailure { withContext(Dispatchers.Main) { toast(it.message ?: "选择失败") } }
                                }
                            } else {
                                val base = config
                                AppScope.scope.launch(Dispatchers.Default) {
                                    val root = base.root.deepCopy()
                                    // Only the first same-tag group is the
                                    // target; setting default on every
                                    // duplicate rewrote unrelated groups.
                                    val outbounds = root.optJSONArray("outbounds")
                                    if (outbounds != null) {
                                        for (i in 0 until outbounds.length()) {
                                            val outbound = outbounds.optJSONObject(i) ?: continue
                                            if (outbound.optString("tag") == group) {
                                                outbound.put("default", node); break
                                            }
                                        }
                                    }
                                    withContext(Dispatchers.Main) { saveRoot(root) }
                                }
                            }
                        }) { group, node ->
                        optimisticSelections[group] = node
                        scope.launch(Dispatchers.IO) {
                            runCatchingNotCancelled { CommandTarget.standaloneClient().selectOutbound(group, node) }
                                .onFailure {
                                    withContext(Dispatchers.Main) {
                                        if (optimisticSelections[group] == node) {
                                            optimisticSelections.remove(group)
                                        }
                                        toast(it.message ?: "选择失败")
                                    }
                                }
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
                    (slideInHorizontally(spring(dampingRatio = 0.92f, stiffness = 380f)) { it } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(spring(dampingRatio = 0.92f, stiffness = 380f)) { -it / 3 } + fadeOut(tween(260)))
                } else {
                    (slideInHorizontally(spring(dampingRatio = 0.92f, stiffness = 380f)) { -it / 3 } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(spring(dampingRatio = 0.92f, stiffness = 380f)) { it } + fadeOut(tween(260)))
                }
            },
            label = "nav",
        ) { dest ->
            if (dest != null) {
                Box(Modifier.fillMaxSize().pageBackground()) {
                    DestinationPage(
                        dest = dest, host = host, groupsViewModel = groupsVm,
                        config = config, profiles = profiles, selectedId = selectedId,
                        status = status, providerInfo = providerInfo, profilesApi = profilesApi,
                        onBack = ::pop, onPush = ::push,
                        onSaveRoot = { root, popAfter -> saveRoot(root, popAfter) },
                        onSaveRootQuiet = { root -> saveRoot(root, quiet = true) },
                        onReload = { AppScope.scope.launch { reload() } },
                        onSelectProfile = { id ->
                            AppScope.scope.launch {
                                runCatchingNotCancelled {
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
 * Bottom bar (compose.22): liquid-glass capsule with drag/slide
 * selection by default; floating opaque capsule and edge bar remain
 * theme options. Liquid needs the blur backdrop (API 33+), otherwise
 * falls back to the floating capsule.
 */
@Composable
private fun BoxScope.BottomBar(tab: Int, backdrop: LayerBackdrop?, onSelect: (Int) -> Unit) {
    if (ThemeState.bottomBarStyle == "liquid" && backdrop != null) {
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
            modifier = Modifier.align(Alignment.BottomCenter),
            color = StashColors.card.copy(alpha = if (backdrop != null) 0.85f else 1f),
            showDivider = true,
        ) {
            BottomBarItems(tab, onSelect)
        }
    } else {
        val navInset = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
            .asPaddingValues().calculateBottomPadding()
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(horizontal = 34.dp)
                .padding(bottom = if (navInset != 0.dp) navInset + 8.dp else 20.dp),
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .shadow(12.dp, RoundedCornerShape(999.dp), clip = false)
                    .background(StashColors.card, RoundedCornerShape(999.dp))
                    .padding(5.dp),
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
                .background(if (tab == index) (if (StashColors.dark) Color(0xFF2C2C2E) else Color(0xFFE9E9EE)) else Color.Transparent)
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
    dest: Dest, host: BoxHost, groupsViewModel: GroupsViewModel,
    config: ConfigInfo, profiles: List<Profile>, selectedId: Long,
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
    // Swipe-delete undo: keep the pre-delete root by reference (every
    // mutation deep-copies before touching, so it is never modified in
    // place) instead of deep-copying the whole config on the main
    // thread at swipe time. Restoring is queued behind the delete save,
    // so the revision check sees the post-delete revision and passes.
    val makeUndo: () -> (() -> Unit)? = {
        val snapshot = config.root
        ({ onSaveRootQuiet(snapshot); toast("已恢复") })
    }
    // Delete exactly the tapped entry: filtered position -> raw array
    // index, so same-tag duplicates and non-object entries cannot shift
    // the deletion onto a neighbour. Deep copy off the main thread.
    fun deleteRaw(rawIndex: Int?, arrayOf: (JSONObject) -> JSONArray?) {
        val base = config
        if (rawIndex == null) { toast("条目已变化，请刷新后重试"); return }
        AppScope.scope.launch(Dispatchers.Default) {
            val root = base.root.deepCopy()
            val array = arrayOf(root)
            if (array == null || rawIndex !in 0 until array.length()) {
                withContext(Dispatchers.Main) { toast("条目已变化，请刷新后重试") }
                return@launch
            }
            array.remove(rawIndex)
            withContext(Dispatchers.Main) { onSaveRootQuiet(root) }
        }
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
                deleteRaw(config.dnsRulesRaw.getOrNull(index)) {
                    it.optJSONObject("dns")?.optJSONArray("rules")
                }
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
        Dest.PrismPreview -> FlutterPreviewPage(host, onBack)
        Dest.JsonEditor -> {
            val current = profiles.firstOrNull { it.id == selectedId }
            // Read off the main thread; a failed read is shown as such,
            // never as an empty "{}" the user could save over the file.
            var initial by remember(current?.id, config.revision) { mutableStateOf<String?>(null) }
            var loadError by remember(current?.id, config.revision) { mutableStateOf<String?>(null) }
            var jsonSaving by remember(current?.id, config.revision) { mutableStateOf(false) }
            LaunchedEffect(current?.id, config.revision) {
                if (current == null) { loadError = "无选中配置"; return@LaunchedEffect }
                runCatching { withContext(Dispatchers.IO) { File(current.typed.path).readText() } }
                    .onSuccess { initial = it }
                    .onFailure { loadError = "读取配置失败：${it.message}" }
            }
            val loaded = initial
            when {
                loadError != null -> ListScaffold("编辑 JSON", onBack) {
                    GroupTitle("无法打开")
                    StashCard { FormRow(loadError!!, "") }
                    GroupNote("原配置未被修改。")
                }
                loaded == null -> ListScaffold("编辑 JSON", onBack) {
                    GroupTitle("加载中")
                    StashCard { FormRow("正在读取配置…", "") }
                }
                else -> JsonEditorPage(initial = loaded, onBack = onBack) { json ->
                    // Ignore repeat taps while a save is in flight: each
                    // extra tap used to queue another save, and popping
                    // after the first success cancelled the rest into a
                    // stack of 保存失败 toasts.
                    if (jsonSaving) return@JsonEditorPage
                    jsonSaving = true
                    AppScope.scope.launch {
                        runCatchingNotCancelled {
                            val profile = current ?: error("无选中配置")
                            // Refuse syntactically invalid JSON here with a
                            // clear message instead of a core save error.
                            withContext(Dispatchers.Default) { JSONObject(json.trim()) }
                            withContext(Dispatchers.IO) {
                                profilesApi.save(mapOf(
                                    "id" to profile.id, "name" to profile.name,
                                    "content" to json,
                                    "revision" to ProfileContent.revision(loaded),
                                    "url" to profile.typed.remoteURL,
                                    "autoUpdate" to profile.typed.autoUpdate,
                                    "interval" to profile.typed.autoUpdateInterval,
                                ))
                            }
                        }.onSuccess { toast("已保存"); onBack(); onReload() }
                            .onFailure { jsonSaving = false; toast(friendlyError(it, "保存失败")) }
                    }
                }
            }
        }
        Dest.Inbounds -> EditableList("入站", config.inbounds.map {
            it.optString("tag") to listOf(it.optString("type"),
                it.optString("listen").ifEmpty { "" },
                if (it.has("listen_port")) it.optInt("listen_port").toString() else "")
                .filter { part -> part.isNotEmpty() }.joinToString(" · ")
        }, onBack = onBack, onAdd = { onPush(Dest.Form("inbound", null)) },
            onEdit = { onPush(Dest.Form("inbound", it)) },
            onDelete = { index ->
                deleteRaw(config.inboundsRaw.getOrNull(index)) { it.optJSONArray("inbounds") }
            }, makeUndo = makeUndo)
        Dest.Nodes -> EditableList("本地节点", config.nodes.map { it.optString("tag") to it.optString("type") },
            onBack = onBack, onAdd = { onPush(Dest.Form("node", null)) },
            onEdit = { onPush(Dest.Form("node", it)) },
            onDelete = { index ->
                // Raw index, not tag: deleting by tag removed every
                // same-tag duplicate at once.
                deleteRaw(config.nodesRaw.getOrNull(index)) { it.optJSONArray("outbounds") }
            }, makeUndo = makeUndo,
            extraActions = listOf(
                "导入链接" to { onPush(Dest.NodeImport()) },
                "扫码" to { onPush(Dest.Qr("node")) },
            ))
        Dest.Groups -> EditableList("策略组", config.groups.map { it.optString("tag") to it.optString("type") },
            onBack = onBack, onAdd = { onPush(Dest.Form("group", null)) },
            onEdit = { onPush(Dest.Form("group", it)) },
            onDelete = { index ->
                // Raw index, not tag: deleting by tag removed every
                // same-tag duplicate at once.
                deleteRaw(config.groupsRaw.getOrNull(index)) { it.optJSONArray("outbounds") }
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
                deleteRaw(config.providersRaw.getOrNull(index)) { it.optJSONArray("providers") }
            }, makeUndo = makeUndo,
            rowActions = config.providers.map { provider ->
                "刷新" to { onRefreshProvider(provider.optString("tag")) }
            })
        Dest.Rules -> EditableList("规则", config.rules.map {
            ruleLabel(it).substringBefore("  ") to ruleLabel(it).substringAfter("  ", "")
        }, searchable = true, onBack = onBack, onAdd = { onPush(Dest.Form("rule", null)) },
            onEdit = { onPush(Dest.Form("rule", it)) },
            onDelete = { index ->
                deleteRaw(config.rulesRaw.getOrNull(index)) {
                    it.optJSONObject("route")?.optJSONArray("rules")
                }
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
                deleteRaw(config.ruleSetsRaw.getOrNull(index)) {
                    it.optJSONObject("route")?.optJSONArray("rule_set")
                }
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
            "inbound" -> InboundForm(config, dest.index, onClose = onBack) { onSaveRoot(it, true) }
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
                    // Config URL, subscription link, raw JSON or node
                    // links: the shared importer saves the subscription
                    // as a provider instead of dropping the link.
                    AppScope.scope.launch {
                        importSharedText(
                            text = text, nameHint = null, profilesApi = profilesApi,
                            toast = toast,
                            onImported = { onBack(); onReload() },
                            onNodeLinks = { links -> onBack(); onPush(Dest.NodeImport(links)) },
                        )
                    }
                }
                "node-import" -> { onBack(); onPush(Dest.NodeImport(text)) }
                else -> onPush(Dest.NodeImport(text))
            }
        }
        is Dest.Tool -> when (dest.kind) {
            "tailscale" -> TailscalePage(config, status, onBack = onBack) { onSaveRoot(it, false) }
            "warp" -> WarpPage(selectedId, config.revision, applySelected,
                onBack = onBack, onChanged = onReload)
            "diagnostics" -> DiagnosticsPage(status, onBack = onBack)
            "settings" -> SettingsPage(onBack = onBack)
            "backup" -> BackupPage(
                displayProfileName(profiles.firstOrNull { it.id == selectedId }?.name ?: "配置"),
                config.root, onBack = onBack,
            ) { name, content ->
                AppScope.scope.launch {
                    runCatchingNotCancelled {
                        withContext(Dispatchers.IO) { profilesApi.save(mapOf("name" to name, "content" to content)) }
                    }.onSuccess { toast("已恢复为新配置"); onReload() }
                        .onFailure { toast(friendlyError(it, "恢复失败")) }
                }
            }
            "remote" -> RemotePage(onBack = onBack)
            else -> AboutPage(onBack = onBack)
        }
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
    // Open formatted (2-space, no \/ escapes) even if the file was
    // saved compressed by an older version; invalid JSON stays as-is
    // so it can be fixed by hand.
    LaunchedEffect(initial) {
        runCatching { withContext(Dispatchers.Default) { prettyJson(initial) } }
            .onSuccess { if (json == initial) json = it }
    }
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
    Box(Modifier.fillMaxSize().pageBackground()) {
        // imePadding: edge-to-edge + adjustResize does not shrink
        // the Compose window, so without it the keyboard covers
        // the cursor line at the bottom of the editor.
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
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
                    val text = json
                    scope.launch {
                        // Whole-config parse/serialize off the main thread.
                        runCatching { withContext(Dispatchers.Default) { prettyJson(text) } }
                            .onSuccess { formatted ->
                                json = formatted
                                val warnings = withContext(Dispatchers.Default) {
                                    jsonLossyWarnings(text)
                                }
                                report(true, if (warnings.isEmpty()) "已格式化"
                                    else "已格式化；注意：${warnings.joinToString("；")}")
                            }.onFailure { error ->
                                val line = errorLine(error, text)
                                report(false, "格式化失败：JSON 语法错误" + (line?.let { "（第 $it 行附近）" } ?: ""))
                            }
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
        AppScope.scope.launch {
            runCatchingNotCancelled {
              withContext(Dispatchers.IO) {
                val profileName = name.ifBlank { "新配置" }
                when (kind) {
                    "empty" -> api.save(mapOf("name" to profileName, "content" to "{}"))
                    "url" -> {
                        val content = HTTPClient.getString(link.trim())
                        api.save(mapOf("name" to profileName, "url" to link.trim(), "content" to content, "autoUpdate" to true))
                    }
                    else -> importSubscriptionProfile(api, profileName, link.trim())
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
    onMode: (String) -> Unit,
) {
    // Derived from saved config only: tapping a mode does not relabel
    // the capsule until the save (and core dispatch) actually succeeds,
    // so a failure never displays the new mode as active.
    // "Rule" is the kernel default and always offered first; the rest
    // of the menu is exactly the clash_mode values the config defines.
    val clashModes = capsuleClashModes(config.root)
    val mode = config.root.optJSONObject("experimental")?.optJSONObject("clash_api")
        ?.optString("default_mode")?.ifEmpty { null } ?: "Rule"
    val context = LocalContext.current
    var networkLabel by remember { mutableStateOf("检测中") }
    var todayTraffic by remember { mutableStateOf<String?>(null) }
    var exitInfo by remember { mutableStateOf<ExitInfo?>(null) }
    var exitLoading by remember { mutableStateOf(false) }
    var exitFailed by remember { mutableStateOf(false) }
    var exitRefresh by remember { mutableStateOf(0) }
    var uptimeSeconds by remember { mutableStateOf<Long?>(null) }
    val selectedNode = runtimeGroups.firstOrNull()?.selected
    LaunchedEffect(status, selectedNode, exitRefresh) {
        // Always show the real exit: proxy exit while running, direct
        // exit while stopped (reference screenshot shows the direct
        // exit IP under 未运行). Re-queries on every status change.
        exitLoading = true; exitFailed = false
        // Real query through the current outbound path (system stack,
        // so it follows TUN routing unless this app is excluded).
        // Failure is shown as failure; nothing is fabricated.
        val info = runCatching { fetchExitInfo() }.getOrNull()
        exitLoading = false
        if (info == null) exitFailed = true else exitInfo = info
    }
    LaunchedEffect(status) {
        if (status != Status.Started) { uptimeSeconds = null; return@LaunchedEffect }
        while (true) {
            val startedAt = withContext(Dispatchers.IO) {
                runCatching { CommandTarget.standaloneClient().startedAt }.getOrNull()
            }
            uptimeSeconds = startedAt?.takeIf { it > 0 }
                ?.let { (System.currentTimeMillis() / 1000 - it).coerceAtLeast(0) }
            kotlinx.coroutines.delay(1_000)
        }
    }
    LaunchedEffect(status) {
        networkLabel = withContext(Dispatchers.IO) {
            runCatching {
                val manager = context.getSystemService(android.net.ConnectivityManager::class.java)
                val capabilities = manager?.activeNetwork?.let { manager.getNetworkCapabilities(it) }
                when {
                    capabilities == null -> "无网络"
                    capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                    capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "蜂窝数据"
                    capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "以太网"
                    capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                    else -> "已连接"
                }
            }.getOrDefault("未知")
        }
        // Refresh periodically while running; a one-shot read on
        // status change left the home tile at 0 B all session.
        while (true) {
            todayTraffic = runCatching {
                withContext(Dispatchers.IO) {
                    TrafficStore(context).use { store ->
                        val stats = store.stats(TrafficPeriod.TODAY, TrafficGroup.HOST,
                            System.currentTimeMillis())
                        formatBytes((stats["totalUp"] as? Long ?: 0) + (stats["totalDown"] as? Long ?: 0))
                    }
                }
            }.getOrNull()
            if (status != Status.Started) break
            kotlinx.coroutines.delay(5_000)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 104.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Capsule(profileName) { onProfiles() }
            PowerSwitch(
                checked = status == Status.Started || status == Status.Starting,
                busy = status == Status.Starting || status == Status.Stopping,
                modifier = Modifier.testTag("service-power"),
            ) { onToggleService() }
        }
        Spacer(Modifier.height(IosTokens.cardSpacing))
        StashCard {
            Column(
                Modifier.fillMaxWidth()
                    .pointerInput(status) {
                        detectTapGestures { exitRefresh++ }
                    }
                    .padding(IosTokens.cardPadding),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(30.dp).clip(RoundedCornerShape(9.dp))
                            .background(StashColors.blue.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(MiuixIcons.Location, contentDescription = null,
                            tint = StashColors.blue, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(9.dp))
                    Text("状态", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = StashColors.text)
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(
                                when (status) {
                                    Status.Started -> StashColors.green.copy(alpha = 0.15f)
                                    Status.Starting, Status.Stopping -> Color(0xFFFF9500).copy(alpha = 0.15f)
                                    else -> StashColors.separator.copy(alpha = 0.5f)
                                },
                            )
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        Text(
                            when (status) {
                                Status.Started -> "运行中"; Status.Starting -> "启动中"
                                Status.Stopping -> "停止中"; else -> "未运行"
                            },
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            color = when (status) {
                                Status.Started -> StashColors.green
                                Status.Starting, Status.Stopping -> Color(0xFFFF9500)
                                else -> StashColors.secondary
                            },
                            modifier = Modifier.testTag("service-status"),
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(56.dp).clip(RoundedCornerShape(999.dp))
                            .background(if (StashColors.dark) Color(0xFF2C2C2E) else Color(0xFFF0F0F3)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(exitInfo?.flagEmoji ?: "🌐", fontSize = 34.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                exitLoading && exitInfo == null -> "查询中…"
                                exitFailed && exitInfo == null -> "查询失败，点卡片重试"
                                else -> exitInfo?.ip ?: "—"
                            },
                            fontSize = 25.sp, fontWeight = FontWeight.Bold,
                            color = if (StashColors.dark) StashColors.text else Color(0xFF16324F),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusBadge(exitInfo?.typeLabel ?: "类型未知")
                            StatusBadge(
                                exitInfo?.qualityLabel ?: "质量未知",
                                color = when (exitInfo?.qualityLabel) {
                                    "优" -> StashColors.green; "良" -> StashColors.blue
                                    "差" -> StashColors.red; else -> StashColors.secondary
                                },
                                filled = exitInfo?.qualityLabel == "优",
                            )
                        }
                        exitInfo?.let { listOf(it.country, it.city).filter { v -> v.isNotEmpty() }.joinToString(" · ") }
                            ?.ifEmpty { null }?.let { place ->
                                Spacer(Modifier.height(5.dp))
                                Text(place, color = StashColors.secondary, fontSize = 13.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("运行时间", color = StashColors.secondary, fontSize = 13.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(uptimeSeconds?.let { formatUptime(it) } ?: "—",
                            color = StashColors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Column(Modifier.weight(1.4f)) {
                        Text("组织", color = StashColors.secondary, fontSize = 13.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(exitInfo?.org?.ifEmpty { null } ?: "—",
                            color = StashColors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Hairline()
                StatusRow(
                    "出站",
                    runtimeGroups.firstOrNull()?.let { "${it.tag} → ${it.selected}" } ?: "轻点右上角开关连接",
                )
            }
        }
        Spacer(Modifier.height(IosTokens.cardSpacing))
        // Outbound mode card: options are exactly the clash_mode
        // values the config defines ("Rule" always first/default);
        // modes the config does not contain are never offered.
        StashCard {
            Column(Modifier.fillMaxWidth().padding(IosTokens.cardPadding)) {
                Text("出站", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = StashColors.text)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    clashModes.forEach { item ->
                        val selected = item == mode
                        val label = when (item) {
                            "Rule" -> "规则"; "Global" -> "全局"; "Direct" -> "直连"; else -> item
                        }
                        val icon = when (item) {
                            "Rule" -> MiuixIcons.ListView
                            "Global" -> MiuixIcons.Location
                            "Direct" -> MiuixIcons.Reply
                            else -> MiuixIcons.Tune
                        }
                        Row(
                            Modifier.weight(1f).height(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .then(
                                    if (selected) Modifier.background(
                                        Brush.horizontalGradient(
                                            listOf(Color(0xFF2E7CF6), Color(0xFF19B8C9)),
                                        ),
                                    ) else Modifier.background(
                                        if (StashColors.dark) Color(0xFF2C2C2E) else Color(0xFFF0F0F3),
                                    )
                                )
                                .clickable { if (!selected) onMode(item) },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(icon, contentDescription = null,
                                tint = if (selected) Color.White else StashColors.secondary,
                                modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                color = if (selected) Color.White else StashColors.secondary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(IosTokens.cardSpacing))
        StashCard {
            FormRow("代理", runtimeGroups.firstOrNull()?.selected ?: "${config.groups.size} 个策略组", chevron = true) {
                onGoProxies()
            }
            Hairline()
            FormRow("本地节点", "${config.nodes.size}", chevron = true) { onOpenPage(Dest.Nodes) }
            Hairline()
            FormRow("网络", networkLabel + if (status == Status.Started) " · 运行中" else "", chevron = true) {
                onOpenPage(Dest.Connections)
            }
        }
        Spacer(Modifier.height(IosTokens.cardSpacing))
        Row(horizontalArrangement = Arrangement.spacedBy(IosTokens.cardSpacing)) {
            InfoTile("规则", "${config.rules.size} 条 · ${config.ruleSets.size} 规则集", Modifier.weight(1f)) {
                onOpenPage(Dest.Rules)
            }
            InfoTile("DNS", "${config.dnsServers.size} 个服务器", Modifier.weight(1f)) {
                onOpenPage(Dest.Dns)
            }
        }
        Spacer(Modifier.height(IosTokens.cardSpacing))
        Row(horizontalArrangement = Arrangement.spacedBy(IosTokens.cardSpacing)) {
            InfoTile("流量统计", todayTraffic?.let { "今天 $it" } ?: "查看", Modifier.weight(1f)) { onOpenPage(Dest.Traffic) }
            InfoTile("日志", "查看", Modifier.weight(1f)) { onOpenPage(Dest.Logs) }
        }
    }
}


private data class ExitInfo(
    val ip: String, val country: String, val city: String, val org: String,
    val flagEmoji: String, val typeLabel: String, val qualityLabel: String,
)

/**
 * Exit IP / country / organisation from ipwho.is, connection type
 * from proxycheck.io (type + proxy + risk fields). Type and quality
 * are derived only from those fields; when the type lookup is
 * unavailable they stay 未知 instead of being invented.
 * Quality rule: residential & not proxy = 优, hosting/mobile & not
 * proxy = 良, proxy/VPN flagged or high risk = 差.
 */
private suspend fun fetchExitInfo(): ExitInfo {
    val root = JSONObject(HTTPClient.getString("https://ipwho.is/"))
    check(root.optBoolean("success", true)) { "ipwho.is lookup failed" }
    val ip = root.optString("ip").ifEmpty { error("no ip in response") }
    val code = root.optString("country_code")
    val flag = if (code.length == 2) {
        code.uppercase().map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }
            .joinToString("")
    } else "🌐"
    var typeLabel = "类型未知"
    var qualityLabel = "质量未知"
    runCatching {
        val check = JSONObject(
            HTTPClient.getString("https://proxycheck.io/v2/$ip?vpn=1&risk=1"),
        )
        val entry = check.optJSONObject(ip)
        if (entry != null) {
            val type = entry.optString("type")
            val proxy = entry.optString("proxy") == "yes"
            val risk = entry.optInt("risk", -1)
            typeLabel = when {
                type.contains("Residential", true) -> "住宅"
                type.contains("Hosting", true) || type.contains("Business", true) -> "机房"
                type.contains("Mobile", true) || type.contains("Wireless", true) -> "移动网络"
                type.isNotEmpty() -> type
                else -> "类型未知"
            }
            qualityLabel = when {
                proxy || risk >= 66 -> "差"
                typeLabel == "住宅" -> "优"
                typeLabel == "机房" || typeLabel == "移动网络" -> "良"
                else -> "质量未知"
            }
        }
    }
    return ExitInfo(
        ip = ip,
        country = root.optString("country"),
        city = root.optString("city"),
        org = root.optJSONObject("connection")?.optString("org").orEmpty(),
        flagEmoji = flag,
        typeLabel = typeLabel,
        qualityLabel = qualityLabel,
    )
}

private fun formatUptime(totalSeconds: Long): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val sec = totalSeconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

@Composable
private fun StatusBadge(text: String, color: Color? = null, filled: Boolean = false) {
    val badgeColor = color ?: StashColors.secondary
    Box(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (filled) badgeColor else badgeColor.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (filled) Color.White else badgeColor)
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = StashColors.secondary, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        Text(value, color = StashColors.text, fontSize = 14.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(2f, fill = false))
    }
}

@Composable
private fun InfoTile(title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(96.dp).pressScale().squircleSurface(StashColors.card, IosTokens.tileRadius)
        .clickable { onClick() }.padding(IosTokens.cardPadding), verticalArrangement = Arrangement.SpaceBetween) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = StashColors.text)
        Text(subtitle, fontSize = 13.sp, color = StashColors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProxiesPage(
    config: ConfigInfo, runtimeGroups: List<Group>, status: Status,
    providerInfo: Map<String, ProviderInfo>,
    groupsLoading: Boolean = false, remoteActive: Boolean = false,
    onRetryGroups: () -> Unit = {},
    testingGroups: Map<String, Long>, onTest: (String) -> Unit,
    optimisticSelections: Map<String, String> = emptyMap(),
    onEditGroup: (String) -> Unit, onEditProvider: (Int) -> Unit, onAddProvider: () -> Unit,
    onRefreshProvider: (String) -> Unit,
    onSelectDefault: (String, String) -> Unit,
    onSelect: (String, String) -> Unit,
) {
    var providerTab by remember { mutableStateOf(false) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 12.dp)) {
        Text("代理", fontSize = IosTokens.largeTitle, fontWeight = FontWeight.Bold, color = StashColors.text)
        Spacer(Modifier.height(10.dp))
        Segmented(listOf("代理", "提供商"), if (providerTab) 1 else 0) { providerTab = it == 1 }
        Spacer(Modifier.height(12.dp))
        // Runtime groups are authoritative while the service (or a
        // remote server) is connected. Falling back to the stopped
        // config list then made a loading/failed core look like a
        // stopped one, and an empty config looked like a blank page.
        val runtimeExpected = remoteActive || status == Status.Started || status == Status.Starting
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 104.dp)) {
            if (!providerTab) {
                if (runtimeExpected && runtimeGroups.isEmpty()) {
                    item {
                        StashCard {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    when {
                                        groupsLoading || status == Status.Starting -> "正在加载代理组…"
                                        remoteActive -> "远程服务器未返回代理组"
                                        else -> "服务运行中，但未收到代理组"
                                    },
                                    fontSize = 16.sp, color = StashColors.text,
                                )
                                Text(
                                    if (groupsLoading || status == Status.Starting) "内核启动后自动显示"
                                    else "内核连接可能已断开，可重试；仍无结果请重启服务或查看日志",
                                    fontSize = 13.sp, color = StashColors.secondary,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                                Spacer(Modifier.height(10.dp))
                                Capsule("重试") { onRetryGroups() }
                            }
                        }
                    }
                } else if (runtimeGroups.isNotEmpty()) {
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
                                    Text(optimisticSelections[group.tag] ?: group.selected, fontSize = 13.sp, color = StashColors.secondary,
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
                                        Text(if (item.tag == (optimisticSelections[group.tag] ?: group.selected)) "✓" else "",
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
                    if (config.groups.isEmpty()) {
                        item {
                            StashCard {
                                FormRow(
                                    if (config.parseError != null) "配置解析失败，无法显示策略组"
                                    else "暂无策略组，在可视化编辑器添加",
                                    "",
                                )
                            }
                        }
                    }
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
                                        Text(if (item.tag == (optimisticSelections[group.tag] ?: group.selected)) "✓" else "",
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
        Text("工具", fontSize = IosTokens.largeTitle, fontWeight = FontWeight.Bold, color = StashColors.text)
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
            Hairline(58)
            IconRow(MiuixIcons.Info, StashColors.blue, "Prism UI 预览", "只读实验页面") {
                onOpenPage(Dest.PrismPreview)
            }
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
        if (uri != null) AppScope.scope.launch {
            runCatchingNotCancelled {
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
        AppScope.scope.launch {
            var ok = 0
            var failed = 0
            for (profile in remote) {
                runCatchingNotCancelled { withContext(Dispatchers.IO) { api.update(profile.id) } }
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
    Box(Modifier.fillMaxSize().pageBackground()) {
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
                                    AppScope.scope.launch {
                                        runCatchingNotCancelled {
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
                    if (current != null) AppScope.scope.launch {
                        runCatchingNotCancelled {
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
        AppScope.scope.launch {
            runCatchingNotCancelled { withContext(Dispatchers.IO) { api.rename(id, name) } }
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
                    val base = config; val additions = preview
                    AppScope.scope.launch(Dispatchers.Default) {
                        val root = base.root.deepCopy()
                        val rules = root.ensureObject("route").ensureArray("rules")
                        additions.forEach { rules.put(it) }
                        withContext(Dispatchers.Main) { onSave(root) }
                    }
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
    Box(Modifier.fillMaxSize().pageBackground()) {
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
            GroupTitle("入站")
            StashCard {
                IconRow(MiuixIcons.Download, StashColors.blue, "入站", "${config.inbounds.size}") { onPush(Dest.Inbounds) }
            }
            GroupNote("入站接收本机或局域网连接，如 TUN、混合端口、SOCKS、HTTP。")
        }
    }
}

/**
 * Modes offered by the home capsule: the kernel default "Rule" first
 * (it exists whether or not any rule names it), then every other
 * clash_mode value defined by the config, in config order.
 */
internal fun capsuleClashModes(root: JSONObject): List<String> =
    listOf("Rule") + clashModeValues(root).filter { it != "Rule" }

/** All clash_mode values defined by route/DNS rules (recursive). */
internal fun clashModeValues(root: JSONObject): List<String> {
    val values = LinkedHashSet<String>()
    fun walk(rule: JSONObject) {
        when (val v = rule.opt("clash_mode")) {
            is String -> if (v.isNotEmpty()) values.add(v)
            is org.json.JSONArray -> for (i in 0 until v.length()) {
                v.optString(i).takeIf { it.isNotEmpty() }?.let { values.add(it) }
            }
        }
        rule.optJSONArray("rules")?.let { sub ->
            for (i in 0 until sub.length()) sub.optJSONObject(i)?.let { walk(it) }
        }
    }
    listOf("route", "dns").forEach { section ->
        root.optJSONObject(section)?.optJSONArray("rules")?.let { rules ->
            for (i in 0 until rules.length()) rules.optJSONObject(i)?.let { walk(it) }
        }
    }
    return values.toList()
}
