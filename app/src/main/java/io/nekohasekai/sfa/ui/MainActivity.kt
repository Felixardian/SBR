package io.nekohasekai.sfa.ui

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import io.flutter.embedding.android.FlutterFragment
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.FlutterEngineCache
import io.flutter.embedding.engine.dart.DartExecutor
import io.nekohasekai.sfa.backend.connections.ConnectionsViewModel
import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.backend.log.LogViewModel
import io.nekohasekai.sfa.backend.tools.STUNTestViewModel
import io.nekohasekai.sfa.backend.tools.TailscaleStatusViewModel
import io.nekohasekai.sfa.flutter.BoxHost
import io.nekohasekai.sfa.flutter.BoxNodeSubscriptions
import io.nekohasekai.sfa.flutter.BoxProfiles
import io.nekohasekai.sfa.flutter.BoxRuleSets
import io.nekohasekai.sfa.flutter.FlutterReadOnlyBridge
import io.nekohasekai.sfa.flutter.ThemeState
import io.nekohasekai.sfa.flutter.RuleSetUpdateProfile
import io.nekohasekai.sfa.flutter.prepareProfileRuleSetUpdate
import io.nekohasekai.sfa.flutter.validateProfileRuleSetUpdate
import io.nekohasekai.sfa.utils.CommandTarget
import io.nekohasekai.sfa.utils.friendlyError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : FlutterFragmentActivity() {
    companion object { private const val FLUTTER_ENGINE_ID = "sbr-root-engine" }
    internal lateinit var host: BoxHost
    private var flutterEngine: FlutterEngine? = null
    private var flutterBridge: FlutterReadOnlyBridge? = null
    private val pendingFlutterImports = mutableListOf<Map<String, String?>>()

    internal fun queueFlutterImport(text: String, nameHint: String?) {
        val payload = mapOf("text" to text, "nameHint" to nameHint)
        val bridge = flutterBridge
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
    internal fun obtainFlutterEngine(host: BoxHost): FlutterEngine {
        flutterEngine?.let { return it }
        check(this::host.isInitialized && this.host === host) {
            "Flutter root must use the Activity's existing BoxHost"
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
        flutterEngine = engine
        flutterBridge = bridge
        FlutterEngineCache.getInstance().put(FLUTTER_ENGINE_ID, engine)
        engine.dartExecutor.executeDartEntrypoint(DartExecutor.DartEntrypoint.createDefault())
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            engine.lifecycleChannel.appIsResumed()
        }
        return engine
    }

    internal fun releaseFlutterEngine(engine: FlutterEngine) {
        if (flutterEngine !== engine) return
        flutterBridge?.close()
        flutterBridge = null
        FlutterEngineCache.getInstance().remove(FLUTTER_ENGINE_ID)
        engine.destroy()
        flutterEngine = null
    }

    private fun handleExternalIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        val scheme = intent.data?.scheme
        if (action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE ||
            (action == Intent.ACTION_VIEW && scheme in setOf("sing-box", "file", "content"))
        ) {
            val incoming = Intent(intent)
            setIntent(Intent(Intent.ACTION_MAIN))
            lifecycleScope.launch {
                handleExternalImport(
                    this@MainActivity,
                    incoming,
                    onSharedContent = ::queueFlutterImport,
                    onError = { error ->
                        android.widget.Toast.makeText(
                            this@MainActivity,
                            friendlyError(error, "导入失败"),
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                    },
                )
            }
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
        host.reportError = { message ->
            android.widget.Toast.makeText(
                this,
                friendlyError(IllegalStateException(message), "启动失败"),
                android.widget.Toast.LENGTH_LONG,
            ).show()
        }
        host.updateForeground(true)
        ThemeState.load(applicationContext)
        obtainFlutterEngine(host)
        val flutterRoot: FlutterFragment = FlutterFragment.withCachedEngine(FLUTTER_ENGINE_ID)
            .destroyEngineWithFragment(false)
            .build()
        supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, flutterRoot, "sbr_flutter_root")
            .commit()
        // Only a fresh create handles the launching intent; recreation
        // after rotation/process death must not re-import the same share.
        if (savedInstanceState == null) handleExternalIntent(intent)
    }
    override fun onResume() {
        super.onResume()
        if (::host.isInitialized) host.updateForeground(true)
    }

    override fun onPause() {
        super.onPause()
        if (::host.isInitialized) host.updateForeground(false)
    }


    override fun onDestroy() {
        super.onDestroy()
        flutterEngine?.let(::releaseFlutterEngine)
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
