package io.nekohasekai.sfa.flutter

import android.content.Context
import android.net.Uri
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.backend.base.GlobalEventBus
import io.nekohasekai.sfa.backend.base.UiEvent
import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.backend.tools.STUNTestViewModel
import io.nekohasekai.sfa.backend.tools.TailscaleStatusViewModel
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.backend.model.Connection
import io.nekohasekai.sfa.backend.model.Group
import io.nekohasekai.sfa.bg.TrafficGroup
import io.nekohasekai.sfa.bg.TrafficPeriod
import io.nekohasekai.sfa.bg.TrafficStore
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong
import java.util.UUID

/**
 * Narrow UI bridge. Profile edits are revision-checked and delegated to the
 * existing BoxProfiles API; service controls and Android-owned actions remain
 * outside Flutter.
 *
 * The Activity owns this bridge and supplies the existing BoxHost and
 * GroupsViewModel instances; the bridge never creates a service binding or
 * CommandClient of its own.
 */
internal class FlutterReadOnlyBridge(
    messenger: BinaryMessenger,
    private val context: Context,
    private val host: BoxHost,
    private val groupsViewModel: GroupsViewModel,
    private val profiles: BoxProfiles,
    private val subscriptions: BoxNodeSubscriptions,
    private val ruleSets: BoxRuleSets<RuleSetUpdateProfile>,
    private val importProfileFile: suspend () -> Pair<String, String>?,
    private val exportProfileFile: suspend (String) -> Uri?,
    stunTestViewModel: STUNTestViewModel,
    tailscaleStatusViewModel: TailscaleStatusViewModel,
    private val scope: CoroutineScope,
    private val pendingExternalImports: () -> List<Map<String, String?>> = { emptyList() },
) : Closeable {
    private val methods = MethodChannel(messenger, METHOD_CHANNEL)
    private val events = EventChannel(messenger, EVENT_CHANNEL)
    private val sequence = AtomicLong(0)
    @Volatile private var eventSink: EventChannel.EventSink? = null
    private val pendingExternalEvents = mutableListOf<Map<String, String?>>()
    // Backend errors (GlobalEventBus) that arrived before the
    // Dart side subscribed; flushed on listen so they are not
    // lost like they were when the bus had zero collectors.
    private val pendingGlobalErrors = mutableListOf<String>()
    private var globalErrorJob: Job? = null
    private val warpProfiles = BoxWarpProfiles(applySelected = { recover -> host.applyProfile(recover = recover) })
    private val warp = BoxWarp(prepare = warpProfiles::prepare, commit = warpProfiles::commit)
    private val ruleMetadata = FlutterRuleMetadata(context, profiles)
    private val runtimeSubscriptions = FlutterRuntimeSubscriptions(
        host = host,
        groupsViewModel = groupsViewModel,
        scope = scope,
        emitEvent = ::emitEvent,
    )
    private val diagnosticsBridge = FlutterDiagnosticsBridge(host, stunTestViewModel, scope)
    private val configurationBridge = FlutterConfigurationBridge(
        context = context,
        host = host,
        profiles = profiles,
        subscriptions = subscriptions,
        ruleSets = ruleSets,
        importProfileFile = importProfileFile,
        exportProfileFile = exportProfileFile,
        ruleMetadata = ruleMetadata,
        scope = scope,
    )
    private val remoteBridge = FlutterRemoteMethodBridge(FlutterRemoteControl(), scope, ::emitEvent)
    private val dashboardBridge = FlutterDashboardBridge(context, host, groupsViewModel, profiles, scope)
    private val runtimeMethodBridge = FlutterRuntimeMethodBridge(host, groupsViewModel, runtimeSubscriptions, scope)
    private val tailscaleBridge = FlutterTailscaleBridge(context, host, profiles, tailscaleStatusViewModel, scope)

    init {
        methods.setMethodCallHandler(::handleMethodCall)
        // GlobalEventBus previously had zero collectors: STUN,
        // Tailscale and remote-control failures emitted into it
        // and vanished. Forward every error to Dart as a
        // global.error event (shown as a SnackBar there),
        // queueing while no Dart listener is attached.
        globalErrorJob = scope.launch {
            GlobalEventBus.events.collect { event ->
                when (event) {
                    is UiEvent.ErrorMessage -> {
                        val message = event.message.trim()
                        if (message.isEmpty()) return@collect
                        if (eventSink == null) {
                            synchronized(pendingGlobalErrors) {
                                if (pendingGlobalErrors.size < MAX_PENDING_GLOBAL_ERRORS) {
                                    pendingGlobalErrors.add(message)
                                }
                            }
                        } else {
                            emitEvent("global.error", mapOf("message" to message))
                        }
                    }
                }
            }
        }
        events.setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, sink: EventChannel.EventSink) {
                eventSink = sink
                (pendingExternalImports() + synchronized(pendingExternalEvents) {
                    pendingExternalEvents.toList().also { pendingExternalEvents.clear() }
                }).forEach(::enqueueExternalImport)
                synchronized(pendingGlobalErrors) {
                    pendingGlobalErrors.toList().also { pendingGlobalErrors.clear() }
                }.forEach { message -> emitEvent("global.error", mapOf("message" to message)) }
                runtimeSubscriptions.onListen()
            }

            override fun onCancel(arguments: Any?) {
                eventSink = null
                runtimeSubscriptions.onCancel()
            }
        })
    }

    fun enqueueExternalImport(payload: Map<String, String?>) {
        val text = payload["text"]?.takeIf { it.isNotBlank() } ?: return
        if (eventSink == null) {
            synchronized(pendingExternalEvents) { pendingExternalEvents.offerImport(payload) }
            return
        }
        emitEvent("external.import", mapOf("text" to text, "nameHint" to payload["nameHint"]))
    }

    private fun handleMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "capabilities.get" -> result.success(
                mapOf(
                    "schemaVersion" to SCHEMA_VERSION,
                    "readCapabilities" to READ_CAPABILITIES,
                    "writeCapabilities" to WRITE_CAPABILITIES,
                ),
            )
            "home.snapshot" -> dashboardBridge.handleHomeSnapshot(sequence::get, result)
            "theme.snapshot" -> result.success(themeToWire())
            "settings.snapshot" -> scope.launch {
                runCatching { withContext(Dispatchers.IO) { settingsToWire() } }
                    .onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("settings_snapshot_failed", error.message ?: "Unable to read settings", null)
                    } }
            }
            "settings.update" -> scope.launch {
                runCatching {
                    val values = requireNotNull(call.argument<Map<String, Any?>>("values")) { "Settings values are required" }
                    withContext(Dispatchers.IO) { applySettingsUpdate(values); settingsToWire() }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("settings_update_failed", error.message ?: "Unable to update settings", null)
                    } }
            }
            "theme.update" -> {
                runCatching {
                    val values = requireNotNull(call.argument<Map<String, Any?>>("values")) { "Theme values are required" }
                    applyThemeUpdate(values)
                    themeToWire()
                }.onSuccess { result.success(it) }
                    .onFailure { result.error("theme_update_failed", it.message ?: "Unable to update theme", null) }
            }
            "traffic.todayBytes" -> dashboardBridge.handleTodayBytes(result)
            "traffic.snapshot" -> dashboardBridge.handleTrafficSnapshot(call, result)
            "dashboard.exitInfo", "dashboard.metrics", "dashboard.layout", "dashboard.saveLayout",
            "dashboard.rules", "dashboard.dns" -> dashboardBridge.handleDashboard(call, result)
            "stun.snapshot" -> result.success(diagnosticsBridge.snapshot())
            "stun.update" -> result.success(
                diagnosticsBridge.update(
                    server = call.argument<String>("server"),
                    outbound = call.argument<String>("outbound"),
                ),
            )
            "stun.start" -> result.success(
                diagnosticsBridge.start { payload -> emitEvent("stun.snapshot", payload) },
            )
            "stun.cancel" -> result.success(diagnosticsBridge.cancel())
            "diagnostics.execute" -> scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val operation = requireNotNull(call.argument<String>("operation")) {
                            "Diagnostic operation is required"
                        }
                        diagnosticsBridge.execute(
                            operation = operation,
                            target = call.argument<String>("target")?.trim().orEmpty(),
                            domain = call.argument<String>("domain")?.trim().orEmpty(),
                        )
                    }
                }.onSuccess { output -> withContext(Dispatchers.Main.immediate) { result.success(output) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("diagnostics_failed", error.message ?: "Diagnostic failed", null)
                    } }
            }
            "tailscale.snapshot" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                    withContext(Dispatchers.IO) { tailscaleBridge.configSnapshot(id) }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("tailscale_snapshot_failed", error.message ?: "Unable to read Tailscale configuration", null)
                    } }
            }
            "tailscale.update" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                    val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                    val enabled = call.argument<Boolean>("enabled")
                    val key = call.argument<String>("field")
                    val value = call.argument<Any?>("value")
                    withContext(Dispatchers.IO) {
                        tailscaleBridge.updateConfig(id, revision, enabled, key, value)
                    }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("tailscale_update_failed", error.message ?: "Unable to update Tailscale configuration", null)
                    } }
            }
            "tailscale.start" -> result.success(
                tailscaleBridge.start { payload -> emitEvent("tailscale.snapshot", payload) },
            )
            "tailscale.stop" -> {
                tailscaleBridge.stop()
                result.success(true)
            }
            "tailscale.openAuthUrl" -> {
                runCatching {
                    val url = requireNotNull(call.argument<String>("url")) { "Authorization URL is required" }
                    tailscaleBridge.openAuthUrl(url)
                    true
                }.onSuccess { result.success(it) }
                    .onFailure { error -> result.error("tailscale_open_auth_failed", error.message ?: "Unable to open authorization URL", null) }
            }
            "warp.snapshot" -> result.success(mapOf("schemaVersion" to SCHEMA_VERSION) + warp.snapshot())
            "warp.register" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                    val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                    val name = requireNotNull(call.argument<String>("name")) { "WARP node name is required" }
                    val transport = requireNotNull(call.argument<String>("transport")) { "WARP transport is required" }
                    withContext(Dispatchers.IO) { warp.register(UUID.randomUUID().toString(), id, revision, name, transport) }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) {
                    result.success(mapOf("schemaVersion" to SCHEMA_VERSION, "registration" to payload))
                } }.onFailure { error -> withContext(Dispatchers.Main.immediate) {
                    val code = (error as? BoxWarpException)?.code ?: "warp_register_failed"
                    result.error(code, error.message ?: "WARP registration failed", (error as? BoxWarpException)?.details)
                } }
            }
            "about.snapshot" -> result.success(mapOf(
                "schemaVersion" to SCHEMA_VERSION, "appVersion" to com.sbr.box.BuildConfig.VERSION_NAME,
                "coreVersion" to Libbox.version(), "ui" to "Flutter + Prism UI",
                "repository" to "https://github.com/Felixardian/SBR",
            ))
            else -> if (!runtimeMethodBridge.handleMethodCall(call, result) && !configurationBridge.handleMethodCall(call, result) && !remoteBridge.handleMethodCall(call, result)) result.notImplemented()
        }
    }

    private fun emitEvent(name: String, payload: Map<String, Any?>) {
        val envelope = mapOf(
            "schemaVersion" to SCHEMA_VERSION,
            "sequence" to sequence.incrementAndGet(),
            "event" to name,
            "payload" to payload,
        )
        eventSink?.success(envelope)
    }

    override fun close() {
        globalErrorJob?.cancel()
        globalErrorJob = null
        eventSink = null
        runtimeSubscriptions.close()
        remoteBridge.close()
        diagnosticsBridge.close()
        tailscaleBridge.close()
        warp.close()
        ruleSets.close()
        methods.setMethodCallHandler(null)
        events.setStreamHandler(null)
    }

    companion object {
        private const val MAX_PENDING_GLOBAL_ERRORS = 10
        const val SCHEMA_VERSION = FlutterWireFormat.SCHEMA_VERSION
        const val METHOD_CHANNEL = "sbr/host.v1"
        const val EVENT_CHANNEL = "sbr/events.v1"
        const val TRAFFIC_DATABASE_NAME = "traffic.db"
        val READ_CAPABILITIES = listOf("theme.snapshot", "settings.snapshot", "home.snapshot", "profiles.snapshot", "profiles.overview", "profiles.detail", "providers.snapshot", "traffic.snapshot", "traffic.todayBytes", "connections.snapshot", "logs.snapshot", "rules.metadata", "remote.snapshot", "stun.snapshot", "tailscale.snapshot", "warp.snapshot", "about.snapshot", "dashboard.exitInfo", "dashboard.metrics", "dashboard.layout", "dashboard.rules", "dashboard.dns")
        val WRITE_CAPABILITIES = listOf("dashboard.saveLayout", "theme.update", "settings.update", "service.start", "service.stop", "logs.clear", "app.memoryClear", "app.batteryRequest", "groups.select", "groups.urlTest", "mode.set", "profiles.select", "profiles.rename", "profiles.delete", "profiles.update", "profiles.create", "profiles.importUrl", "profiles.copy", "profiles.saveContent", "profiles.saveGeneral", "profiles.importFile", "profiles.exportFile", "profiles.importSharedText", "profiles.importNodeLinks", "providers.save", "providers.import", "providers.delete", "providers.update", "rulesets.update", "dns.saveOptions", "dns.saveServer", "dns.deleteServer", "rules.setEnabled", "rules.saveRemark", "rules.deleteDisabled", "remote.start", "remote.stop", "remote.save", "remote.delete", "remote.restore", "remote.connect", "remote.disconnect", "remote.refreshSnapshot", "remote.select", "remote.urltest", "remote.setMode", "remote.closeConnection", "remote.closeAllConnections", "remote.clearLogs", "stun.start", "stun.update", "stun.cancel", "diagnostics.execute", "tailscale.update", "tailscale.start", "tailscale.stop", "tailscale.openAuthUrl", "warp.register")

        internal suspend fun settingsToWire(): Map<String, Any> =
            FlutterSettingsBridge.settingsToWire()

        internal suspend fun applySettingsUpdate(values: Map<String, Any?>) =
            FlutterSettingsBridge.applySettingsUpdate(values)

        internal fun themeToWire(): Map<String, Any> =
            FlutterSettingsBridge.themeToWire()

        internal fun applyThemeUpdate(values: Map<String, Any?>) =
            FlutterSettingsBridge.applyThemeUpdate(values)

        internal fun connectionsToWire(
            connections: Map<String, Connection>,
            isLoading: Boolean,
        ): Map<String, Any?> = FlutterWireFormat.connectionsToWire(connections, isLoading)

        internal fun logsToWire(
            logs: List<io.nekohasekai.sfa.backend.log.ProcessedLogEntry>,
            defaultLevel: String?,
        ): Map<String, Any?> = FlutterWireFormat.logsToWire(logs, defaultLevel)

        internal fun trafficPeriodFromWire(value: String?): TrafficPeriod =
            FlutterWireFormat.trafficPeriodFromWire(value)

        internal fun validateGroupSelection(
            groups: List<Group>,
            groupTag: String,
            outboundTag: String,
        ) = FlutterWireFormat.validateGroupSelection(groups, groupTag, outboundTag)

        internal fun groupsToWire(
            groups: List<Group>,
            isLoading: Boolean,
        ): Map<String, Any> = FlutterWireFormat.groupsToWire(groups, isLoading)
    }
}
