package io.nekohasekai.sfa.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import androidx.fragment.app.FragmentActivity
import io.flutter.embedding.android.FlutterFragment
import io.flutter.embedding.android.RenderMode
import io.flutter.embedding.android.TransparencyMode
import io.flutter.embedding.engine.FlutterEngineCache
import io.flutter.plugin.common.MethodChannel
import io.nekohasekai.sfa.flutter.BoxHost
import io.nekohasekai.sfa.flutter.ClientLog
import io.nekohasekai.sfa.flutter.FlutterRootEngine
import io.nekohasekai.sfa.flutter.ThemeState
import io.nekohasekai.sfa.utils.friendlyError
import kotlinx.coroutines.launch

// FragmentActivity, NOT FlutterFragmentActivity: the latter
// auto-creates its own FlutterFragment (and a second engine) in
// super.onCreate, which our manual cached-engine fragment below
// never removed -- two engines/two full-screen surfaces stacked,
// Graphics 300+MB at cold start. We own the single engine via
// FlutterRootEngine and attach exactly one FlutterFragment.
class MainActivity : FragmentActivity() {
    private companion object {
        const val TAG = "SbrBack"
    }

    internal lateinit var host: BoxHost
    private val flutterRootEngine = FlutterRootEngine(this)

    // Back (edge gesture or button) is forwarded to Flutter as a
    // single popRoute and never finishes the activity here: Dart
    // pops one level (pushed editor route, or the root PopScope
    // state machine) and only calls SystemNavigator.pop at the
    // home root.
    //
    // This MUST go through OnBackPressedDispatcher, not a plain
    // android.window.OnBackInvokedCallback (.38 bug): AndroidX's
    // dispatcher owns a system OnBackAnimationCallback at
    // PRIORITY_DEFAULT and re-registers it whenever its callback
    // set changes, so it ends up topmost at that priority and
    // shadows any plain callback we register ourselves. With no
    // enabled dispatcher callback it fell back to
    // ComponentActivity.super.onBackPressed(), moving the task to
    // the launcher from secondary pages; Dart never saw popRoute
    // (reopening showed the same page, state intact). An always-
    // enabled dispatcher callback is invoked instead of the
    // fallback on every API level, predictive gesture included.
    // Both edges forward (user 2026-12-24: right-edge
    // right-to-left returns one level, home root exits; .43
    // ignoring the right edge made back feel completely dead).
    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            forwardBackToFlutter()
        }
    }

    // SystemNavigator.pop is a no-op for this cached-engine
    // FlutterFragment host (home root swipe did nothing), so Dart
    // asks native to move the task to the launcher instead. The
    // VPN service keeps running; only the UI leaves.
    private fun installNavigationChannel() {
        val engine = FlutterEngineCache.getInstance().get(FlutterRootEngine.ENGINE_ID) ?: return
        MethodChannel(engine.dartExecutor.binaryMessenger, "sbr/navigation")
            .setMethodCallHandler { call, result ->
                if (call.method == "moveToBack") {
                    Log.d(TAG, "moveToBack")
                    result.success(moveTaskToBack(true))
                } else if (call.method == "shareText") {
                    val text = call.argument<String>("text").orEmpty()
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    startActivity(Intent.createChooser(intent, "分享日志"))
                    result.success(true)
                } else if (call.method == "saveText") {
                    val text = call.argument<String>("text").orEmpty()
                    val name = call.argument<String>("name") ?: "sbr-log.txt"
                    runCatching {
                        val dir = getExternalFilesDir(null) ?: filesDir
                        val file = java.io.File(dir, name)
                        file.writeText(text)
                        android.widget.Toast.makeText(this, "已保存到 ${file.absolutePath}", android.widget.Toast.LENGTH_LONG).show()
                        result.success(file.absolutePath)
                    }.onFailure { result.error("save_failed", it.message, null) }
                } else {
                    result.notImplemented()
                }
            }
    }

    private fun forwardBackToFlutter() {
        val engine = FlutterEngineCache.getInstance().get(FlutterRootEngine.ENGINE_ID)
        Log.d(TAG, "back -> popRoute (engine=${engine != null})")
        engine?.navigationChannel?.popRoute()
    }

    // Dispatcher callbacks run LIFO; re-adding on resume keeps ours
    // ahead of FragmentManager's callback whatever registered later.
    private fun installBackCallback() {
        backCallback.remove()
        onBackPressedDispatcher.addCallback(this, backCallback)
    }

    internal fun queueFlutterImport(text: String, nameHint: String?) =
        flutterRootEngine.enqueueExternalImport(text, nameHint)
    private val profileDocumentPicker = ProfileDocumentPicker(this)
    private val permissionGateway = AndroidPermissionGateway(this)

    internal suspend fun pickProfileExportFile(fileName: String): Uri? =
        profileDocumentPicker.pickExportFile(fileName)

    internal suspend fun pickProfileFile(): Pair<String, String>? =
        profileDocumentPicker.pickImportFile()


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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ClientLog.init(applicationContext)
        host = BoxHost(applicationContext) { method, arg -> permissionGateway.handleRequestUi(method, arg) }
        // Every start failure (permission, empty config, service alert)
        // must be visible; without this the power button looked dead.
        host.reportError = { message ->
            ClientLog.append("error", message)
            // Callers run on IO (start path battery guidance,
            // failStart): Toast on a thread without a Looper throws
            // and, re-thrown from failStart's own report, crashed
            // the Activity on every .54 start while the sticky
            // service survived. Always hop to the main thread.
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    android.widget.Toast.makeText(
                        this,
                        friendlyError(IllegalStateException(message), "启动失败"),
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
        host.updateForeground(true)
        ThemeState.load(applicationContext)
        flutterRootEngine.obtain(host)
        val flutterRoot: FlutterFragment = FlutterFragment.withCachedEngine(FlutterRootEngine.ENGINE_ID)
            // This Activity has one full-screen Flutter root and no native
            // content below it. Cached fragments otherwise default to a
            // transparent, topmost surface. Dart handles in-app translucency.
            .renderMode(RenderMode.surface)
            .transparencyMode(TransparencyMode.opaque)
            .destroyEngineWithFragment(false)
            .build()
        // android.R.id.content is the decor content frame; stable
        // across recreation so FragmentManager restore finds it.
        supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, flutterRoot, "sbr_flutter_root")
            .commit()
        installBackCallback()
        installNavigationChannel()
        // Only a fresh create handles the launching intent; recreation
        // after rotation/process death must not re-import the same share.
        if (savedInstanceState == null) handleExternalIntent(intent)
    }
    override fun onResume() {
        super.onResume()
        installBackCallback()
        installNavigationChannel()
        if (::host.isInitialized) host.updateForeground(true)
    }

    override fun onPause() {
        super.onPause()
        if (::host.isInitialized) host.updateForeground(false)
    }


    // Memory pressure: drop host-side icon PNG cache (Dart side
    // clears its decoded bitmaps via didHaveMemoryPressure).
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            io.nekohasekai.sfa.flutter.AppIconCache.clear()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        io.nekohasekai.sfa.flutter.AppIconCache.clear()
    }

    override fun onDestroy() {
        backCallback.remove()
        super.onDestroy()
        flutterRootEngine.release()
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
