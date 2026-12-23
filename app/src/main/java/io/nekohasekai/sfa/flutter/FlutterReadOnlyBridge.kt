package io.nekohasekai.sfa.flutter

import android.content.Context
import android.net.Uri
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.backend.connections.ConnectionsViewModel
import io.nekohasekai.sfa.backend.log.LogViewModel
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
    connectionsViewModel: ConnectionsViewModel,
    logViewModel: LogViewModel,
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
    private var remoteJob: Job? = null
    private val warpProfiles = BoxWarpProfiles(applySelected = { recover -> host.applyProfile(recover = recover) })
    private val warp = BoxWarp(prepare = warpProfiles::prepare, commit = warpProfiles::commit)
    private val ruleMetadata = FlutterRuleMetadata(context, profiles)
    private val remoteControl = FlutterRemoteControl()
    private val runtimeSubscriptions = FlutterRuntimeSubscriptions(
        host = host,
        groupsViewModel = groupsViewModel,
        connectionsViewModel = connectionsViewModel,
        logViewModel = logViewModel,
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
    private val tailscaleBridge = FlutterTailscaleBridge(context, host, profiles, tailscaleStatusViewModel, scope)

    init {
        methods.setMethodCallHandler(::handleMethodCall)
        events.setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, sink: EventChannel.EventSink) {
                eventSink = sink
                (pendingExternalImports() + synchronized(pendingExternalEvents) {
                    pendingExternalEvents.toList().also { pendingExternalEvents.clear() }
                }).forEach(::enqueueExternalImport)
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
            synchronized(pendingExternalEvents) { pendingExternalEvents.add(payload) }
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
            "home.snapshot" -> scope.launch {
                // Capture the sequence before reading state. Events emitted
                // during the snapshot have a larger sequence and remain valid
                // for the client instead of being accidentally discarded.
                val snapshotSequence = sequence.get()
                runCatching {
                    val profileSnapshot = profiles.snapshot()
                    val groupState = groupsViewModel.uiState.value
                    mapOf(
                        "schemaVersion" to SCHEMA_VERSION,
                        "sequence" to snapshotSequence,
                        "runtimeStatus" to host.serviceStatus.value.name,
                        "groups" to groupsToWire(groupState.groups, groupState.isLoading),
                        "profiles" to profileSnapshot.toWire(),
                    )
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("snapshot_failed", error.message ?: "Unable to read Home snapshot", null)
                    }
                }
            }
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
            "service.start" -> {
                host.startService()
                result.success(true)
            }
            "service.stop" -> {
                host.stopService()
                result.success(true)
            }
            "groups.select" -> scope.launch {
                runCatching {
                    val group = requireNotNull(call.argument<String>("group")) { "Proxy group is required" }
                    val outbound = requireNotNull(call.argument<String>("outbound")) { "Outbound is required" }
                    validateGroupSelection(groupsViewModel.uiState.value.groups, group, outbound)
                    withContext(Dispatchers.IO) {
                        CommandTarget.standaloneClient().selectOutbound(group, outbound)
                    }
                }.onSuccess {
                    withContext(Dispatchers.Main.immediate) { result.success(true) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("group_select_failed", error.message ?: "Unable to select outbound", null)
                    }
                }
            }
            "connections.start" -> {
                runtimeSubscriptions.startConnections()
                result.success(true)
            }
            "connections.stop" -> {
                runtimeSubscriptions.stopConnections()
                result.success(true)
            }
            "connections.snapshot" -> result.success(runtimeSubscriptions.connectionsSnapshot())
            "logs.start" -> {
                runtimeSubscriptions.startLogs()
                result.success(true)
            }
            "logs.stop" -> {
                runtimeSubscriptions.stopLogs()
                result.success(true)
            }
            "logs.snapshot" -> result.success(runtimeSubscriptions.logsSnapshot())
            "logs.clear" -> {
                runtimeSubscriptions.clearLogs()
                result.success(true)
            }
            "traffic.snapshot" -> scope.launch {
                val period = runCatching { trafficPeriodFromWire(call.argument("period")) }
                period.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("invalid_period", error.message ?: "Invalid traffic period", null)
                    }
                }.onSuccess { selectedPeriod ->
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val database = context.getDatabasePath(TRAFFIC_DATABASE_NAME)
                            if (!database.isFile) null
                            else TrafficStore(context).use { store ->
                                store.stats(selectedPeriod, TrafficGroup.HOST, System.currentTimeMillis())
                            }
                        }
                    }.onSuccess { stats ->
                        withContext(Dispatchers.Main.immediate) {
                            result.success(
                                mapOf(
                                    "schemaVersion" to SCHEMA_VERSION,
                                    "period" to selectedPeriod.name.lowercase(),
                                    "available" to (stats != null),
                                    "stats" to stats,
                                ),
                            )
                        }
                    }.onFailure { error ->
                        withContext(Dispatchers.Main.immediate) {
                            result.error("traffic_snapshot_failed", error.message ?: "Unable to read traffic snapshot", null)
                        }
                    }
                }
            }
            "remote.snapshot" -> scope.launch {
                runCatching { withContext(Dispatchers.IO) { remoteControl.snapshot() } }
                    .onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_snapshot_failed", error.message ?: "Unable to read remote servers", null)
                    } }
            }
            "remote.start" -> {
                remoteJob?.cancel()
                remoteJob = remoteControl.observe(scope) { payload -> emitEvent("remote.snapshot", payload) }
                result.success(true)
            }
            "remote.stop" -> { remoteJob?.cancel(); remoteJob = null; result.success(true) }
            "remote.save" -> scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        remoteControl.save(
                            id = call.argument<Number>("id")?.toLong() ?: 0L,
                            name = call.argument<String>("name")?.trim().orEmpty(),
                            url = call.argument<String>("url")?.trim().orEmpty(),
                            secret = call.argument<String>("secret"),
                            clearSecret = call.argument<Boolean>("clearSecret") == true,
                        )
                    }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_save_failed", error.message ?: "Unable to save remote server", null)
                    } }
            }
            "remote.delete" -> scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        remoteControl.delete(
                            requireNotNull(call.argument<Number>("id")) { "Remote server ID is required" }.toLong(),
                        )
                    }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_delete_failed", error.message ?: "Unable to delete remote server", null)
                    } }
            }
            "remote.connect" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("id")) { "Remote server ID is required" }.toLong()
                    remoteControl.connect(id)
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_connect_failed", error.message ?: "Unable to connect to remote server", null)
                    } }
            }
            "remote.restore" -> scope.launch {
                runCatching {
                    val token = requireNotNull(call.argument<String>("undoToken")) { "Undo token is required" }
                    withContext(Dispatchers.IO) { remoteControl.restore(token) }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_restore_failed", error.message ?: "Unable to restore remote server", null)
                    } }
            }
            "remote.disconnect" -> {
                remoteControl.disconnect()
                scope.launch {
                    runCatching { remoteControl.snapshot() }
                        .onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                        .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                            result.error("remote_disconnect_failed", error.message ?: "Unable to disconnect", null)
                        } }
                }
            }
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
            else -> if (!configurationBridge.handleMethodCall(call, result)) result.notImplemented()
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
        eventSink = null
        runtimeSubscriptions.close()
        remoteJob?.cancel(); remoteJob = null
        remoteControl.close()
        diagnosticsBridge.close()
        tailscaleBridge.close()
        warp.close()
        ruleSets.close()
        methods.setMethodCallHandler(null)
        events.setStreamHandler(null)
    }

    companion object {
        const val SCHEMA_VERSION = FlutterWireFormat.SCHEMA_VERSION
        const val METHOD_CHANNEL = "sbr/host.v1"
        const val EVENT_CHANNEL = "sbr/events.v1"
        const val TRAFFIC_DATABASE_NAME = "traffic.db"
        val READ_CAPABILITIES = listOf("theme.snapshot", "settings.snapshot", "home.snapshot", "profiles.snapshot", "profiles.detail", "providers.snapshot", "traffic.snapshot", "connections.snapshot", "logs.snapshot", "rules.metadata", "remote.snapshot", "stun.snapshot", "tailscale.snapshot", "warp.snapshot", "about.snapshot")
        val WRITE_CAPABILITIES = listOf("theme.update", "settings.update", "service.start", "service.stop", "logs.clear", "groups.select", "profiles.select", "profiles.rename", "profiles.delete", "profiles.update", "profiles.create", "profiles.importUrl", "profiles.copy", "profiles.saveContent", "profiles.saveGeneral", "profiles.importFile", "profiles.exportFile", "profiles.importSharedText", "profiles.importNodeLinks", "providers.save", "providers.import", "providers.delete", "providers.update", "rulesets.update", "dns.saveOptions", "dns.saveServer", "dns.deleteServer", "rules.setEnabled", "rules.saveRemark", "rules.deleteDisabled", "remote.start", "remote.stop", "remote.save", "remote.delete", "remote.restore", "remote.connect", "remote.disconnect", "stun.start", "stun.update", "stun.cancel", "diagnostics.execute", "tailscale.update", "tailscale.start", "tailscale.stop", "tailscale.openAuthUrl", "warp.register")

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
