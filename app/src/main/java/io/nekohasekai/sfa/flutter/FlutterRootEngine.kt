package io.nekohasekai.sfa.flutter

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.FlutterEngineCache
import io.flutter.embedding.engine.dart.DartExecutor
import io.nekohasekai.sfa.backend.connections.ConnectionsViewModel
import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.backend.log.LogViewModel
import io.nekohasekai.sfa.backend.tools.STUNTestViewModel
import io.nekohasekai.sfa.backend.tools.TailscaleStatusViewModel
import io.nekohasekai.sfa.utils.CommandTarget
import io.nekohasekai.sfa.ui.MainActivity

/**
 * Owns the cached Flutter root engine and its versioned host bridge.
 *
 * Activity-result APIs and permission prompts remain owned by MainActivity;
 * this class only binds those callbacks to the engine and manages its lifetime.
 */
internal class FlutterRootEngine(
    private val activity: MainActivity,
) {
    companion object {
        const val ENGINE_ID = "sbr-root-engine"
    }

    private var engine: FlutterEngine? = null
    private var bridge: FlutterReadOnlyBridge? = null
    private val pendingExternalImports = mutableListOf<Map<String, String?>>()

    fun enqueueExternalImport(text: String, nameHint: String?) {
        val payload = mapOf("text" to text, "nameHint" to nameHint)
        val activeBridge = bridge
        if (activeBridge != null) {
            activeBridge.enqueueExternalImport(payload)
        } else {
            synchronized(pendingExternalImports) {
                pendingExternalImports.offerImport(payload)
            }
        }
    }

    private fun takePendingExternalImports(): List<Map<String, String?>> =
        synchronized(pendingExternalImports) {
            pendingExternalImports.toList().also { pendingExternalImports.clear() }
        }

    fun obtain(host: BoxHost): FlutterEngine {
        engine?.let { return it }
        check(activity.host === host) {
            "Flutter root must use the Activity's existing BoxHost"
        }

        val renderArgs = FlutterRenderPolicy.startupArgs(activity)
        val createdEngine = FlutterEngine(activity, renderArgs)
        // Explicit plugin registration: this engine is created
        // manually (cached-engine host, no FlutterActivity), so
        // do not rely solely on the constructor's reflective
        // auto-registration of GeneratedPluginRegistrant. If that
        // reflection ever fails (R8/obfuscation), every pub
        // plugin silently dies -- mobile_scanner QR scanning
        // included. Double registration is a logged no-op in
        // FlutterEngineConnectionRegistry.
        io.flutter.embedding.engine.plugins.util.GeneratedPluginRegister
            .registerGeneratedPlugins(createdEngine)
        val profilesApi = BoxProfiles(applySelected = { host.applyProfile() })
        val subscriptionsApi = BoxNodeSubscriptions(applySelected = { host.applyProfile() })
        val ruleSetsApi = BoxRuleSets<RuleSetUpdateProfile>(
            prepare = { request, created ->
                prepareProfileRuleSetUpdate(request, CommandTarget.localSession(), created)
            },
            validate = ::validateProfileRuleSetUpdate,
        )
        val createdBridge = FlutterReadOnlyBridge(
            messenger = createdEngine.dartExecutor.binaryMessenger,
            pendingExternalImports = ::takePendingExternalImports,
            context = activity.applicationContext,
            host = host,
            groupsViewModel = ViewModelProvider(activity)[GroupsViewModel::class.java],
            connectionsViewModel = ViewModelProvider(activity)[ConnectionsViewModel::class.java],
            logViewModel = ViewModelProvider(activity)[LogViewModel::class.java],
            profiles = profilesApi,
            subscriptions = subscriptionsApi,
            ruleSets = ruleSetsApi,
            importProfileFile = activity::pickProfileFile,
            exportProfileFile = activity::pickProfileExportFile,
            stunTestViewModel = ViewModelProvider(activity)[STUNTestViewModel::class.java],
            tailscaleStatusViewModel = ViewModelProvider(activity)[TailscaleStatusViewModel::class.java],
            scope = activity.lifecycleScope,
        )

        engine = createdEngine
        bridge = createdBridge
        FlutterEngineCache.getInstance().put(ENGINE_ID, createdEngine)
        createdEngine.dartExecutor.executeDartEntrypoint(
            DartExecutor.DartEntrypoint.createDefault(),
            if (renderArgs == null) null else listOf("sbr-glass-paint"),
        )
        if (activity.lifecycle.currentState.isAtLeast(
                androidx.lifecycle.Lifecycle.State.RESUMED,
            )
        ) {
            createdEngine.lifecycleChannel.appIsResumed()
        }
        return createdEngine
    }

    fun release() {
        val currentEngine = engine ?: return
        bridge?.close()
        bridge = null
        FlutterEngineCache.getInstance().remove(ENGINE_ID)
        currentEngine.destroy()
        engine = null
    }
}
