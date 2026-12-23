package io.nekohasekai.sfa.flutter

import android.content.Context
import android.content.Intent
import android.net.Uri
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.compose.RuleMetaStore
import io.nekohasekai.sfa.compose.tailscaleEndpointIndex
import io.nekohasekai.sfa.compose.tailscaleEndpointCount
import io.nekohasekai.sfa.compose.setTailscaleEnabled
import io.nekohasekai.sfa.compose.updateTailscaleField
import io.nekohasekai.sfa.compose.ThemeState
import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.backend.connections.ConnectionsViewModel
import io.nekohasekai.sfa.backend.log.LogViewModel
import io.nekohasekai.sfa.backend.tools.STUNTestViewModel
import io.nekohasekai.sfa.backend.tools.TailscaleStatusViewModel
import io.nekohasekai.sfa.backend.tools.STUNTestState
import io.nekohasekai.sfa.backend.tools.TailscaleStatusState
import io.nekohasekai.sfa.bg.BoxService
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.RemoteServer
import io.nekohasekai.sfa.database.RemoteServerManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.utils.RemoteControlManager
import io.nekohasekai.sfa.backend.model.Connection
import io.nekohasekai.sfa.backend.model.Group
import io.nekohasekai.sfa.bg.TrafficGroup
import io.nekohasekai.sfa.bg.TrafficPeriod
import io.nekohasekai.sfa.bg.TrafficStore
import io.nekohasekai.sfa.utils.CommandTarget
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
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
    private val connectionsViewModel: ConnectionsViewModel,
    private val logViewModel: LogViewModel,
    private val profiles: BoxProfiles,
    private val subscriptions: BoxNodeSubscriptions,
    private val ruleSets: BoxRuleSets<RuleSetUpdateProfile>,
    private val importProfileFile: suspend () -> Pair<String, String>?,
    private val exportProfileFile: suspend (String) -> Uri?,
    private val stunTestViewModel: STUNTestViewModel,
    private val tailscaleStatusViewModel: TailscaleStatusViewModel,
    private val scope: CoroutineScope,
    private val pendingExternalImports: () -> List<Map<String, String?>> = { emptyList() },
) : Closeable {
    private val methods = MethodChannel(messenger, METHOD_CHANNEL)
    private val events = EventChannel(messenger, EVENT_CHANNEL)
    private val sequence = AtomicLong(0)
    @Volatile private var eventSink: EventChannel.EventSink? = null
    private val pendingExternalEvents = mutableListOf<Map<String, String?>>()
    private var statusJob: Job? = null
    private var groupsJob: Job? = null
    private var connectionsJob: Job? = null
    private var logsJob: Job? = null
    private var remoteJob: Job? = null
    @Volatile private var deletedRemoteUndo: Pair<String, RemoteServer>? = null
    private var stunJob: Job? = null
    private var tailscaleJob: Job? = null
    private val warpProfiles = BoxWarpProfiles(applySelected = { recover -> host.applyProfile(recover = recover) })
    private val warp = BoxWarp(prepare = warpProfiles::prepare, commit = warpProfiles::commit)
    private var connectionsVisible = false
    private var logsVisible = false

    init {
        methods.setMethodCallHandler(::handleMethodCall)
        events.setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, sink: EventChannel.EventSink) {
                eventSink = sink
                (pendingExternalImports() + synchronized(pendingExternalEvents) {
                    pendingExternalEvents.toList().also { pendingExternalEvents.clear() }
                }).forEach(::enqueueExternalImport)
                statusJob?.cancel()
                groupsJob?.cancel()
                statusJob = scope.launch {
                    host.serviceStatus.collect { status ->
                        connectionsViewModel.updateServiceStatus(status)
                        logViewModel.updateServiceStatus(status)
                        emitEvent("runtime.status", mapOf("status" to status.name))
                    }
                }
                groupsJob = scope.launch {
                    groupsViewModel.uiState.collect { state ->
                        emitEvent("groups.snapshot", groupsToWire(state.groups, state.isLoading))
                    }
                }
            }

            override fun onCancel(arguments: Any?) {
                eventSink = null
                statusJob?.cancel()
                groupsJob?.cancel()
                statusJob = null
                groupsJob = null
                connectionsJob?.cancel()
                logsJob?.cancel()
                connectionsJob = null
                logsJob = null
                if (connectionsVisible) { connectionsVisible = false; connectionsViewModel.setVisible(false) }
                if (logsVisible) { logsVisible = false; logViewModel.setVisible(false) }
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
            "providers.snapshot" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                    withContext(Dispatchers.IO) {
                        mapOf(
                            "schemaVersion" to SCHEMA_VERSION,
                            "providers" to subscriptions.providers(id),
                            "subscriptions" to subscriptions.list(id),
                        )
                    }
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("providers_snapshot_failed", error.message ?: "Unable to read providers", null)
                    }
                }
            }
            "providers.save" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                val args = call.arguments as? Map<String, Any?> ?: error("Provider fields are required")
                require(args["profileId"] == id && args["revision"] == revision) { "Invalid provider request" }
                subscriptions.save(args)
            }
            "providers.import" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                val args = call.arguments as? Map<String, Any?> ?: error("Provider import fields are required")
                require((args["profileId"] as? Number)?.toLong() == id) { "Invalid provider target" }
                subscriptions.importSubscription(args + ("profileRevision" to revision))
                Unit
            }
            "providers.delete" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                val sourceId = call.argument<String>("sourceId")?.takeIf(String::isNotBlank)
                val tag = call.argument<String>("tag")?.takeIf(String::isNotBlank)
                if (sourceId != null) subscriptions.delete(id, sourceId, expectedRevision = revision)
                else subscriptions.deleteProvider(
                    id,
                    requireNotNull(tag) { "Provider tag is required" },
                    expectedRevision = revision,
                )
            }
            "providers.update" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                    val tag = requireNotNull(call.argument<String>("tag")) { "Provider tag is required" }
                    withContext(Dispatchers.IO) {
                        subscriptions.updateProvider(id, tag)
                        mapOf(
                            "schemaVersion" to SCHEMA_VERSION,
                            "providers" to subscriptions.providers(id),
                        )
                    }
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("provider_update_failed", error.message ?: "Unable to update provider", null)
                    }
                }
            }
            "rulesets.update" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                    val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                    val tag = requireNotNull(call.argument<String>("tag")) { "Rule set tag is required" }
                    withContext(Dispatchers.IO) {
                        ruleSets.update(RuleSetUpdateRequest(id, revision, tag))
                        mapOf("schemaVersion" to SCHEMA_VERSION, "profiles" to profiles.snapshot().toWire())
                    }
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("ruleset_update_failed", error.message ?: "Unable to update rule set", null)
                    }
                }
            }
            "profiles.exportFile" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                    val fileName = call.argument<String>("fileName")?.trim()?.takeIf { it.isNotEmpty() } ?: "profile.json"
                    val content = withContext(Dispatchers.IO) {
                        val raw = profiles.read(id)
                        require(raw.toByteArray().size <= 64 * 1024 * 1024) { "Configuration is too large to export" }
                        JSONObject(raw).toString(2)
                    }
                    val uri = exportProfileFile(fileName)
                    if (uri == null) mapOf("schemaVersion" to SCHEMA_VERSION, "exported" to false)
                    else {
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                                ?: error("Unable to open the selected export destination")
                        }
                        mapOf("schemaVersion" to SCHEMA_VERSION, "exported" to true)
                    }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("profile_export_failed", error.message ?: "Unable to export profile", null)
                    } }
            }
            "profiles.importFile" -> scope.launch {
                runCatching {
                    val picked = importProfileFile()
                    withContext(Dispatchers.IO) {
                        if (picked != null) {
                            val (name, content) = picked
                            require(name.isNotBlank()) { "Profile name is required" }
                            org.json.JSONObject(content.trim())
                            profiles.save(mapOf("name" to name, "content" to content))
                        }
                        mapOf(
                            "schemaVersion" to SCHEMA_VERSION,
                            "imported" to (picked != null),
                            "profiles" to profiles.snapshot().toWire(),
                        )
                    }
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("profile_import_failed", error.message ?: "Unable to import profile file", null)
                    }
                }
            }
            "profiles.importSharedText" -> scope.launch {
                runCatching {
                    val text = requireNotNull(call.argument<String>("text")) { "Shared content is required" }.trim()
                    require(text.isNotEmpty()) { "分享内容为空，未导入" }
                    withContext(Dispatchers.IO) {
                        when {
                            text.startsWith("{") -> {
                                org.json.JSONObject(text)
                                val name = call.argument<String>("nameHint")?.takeIf { it.isNotBlank() } ?: "导入配置"
                                profiles.save(mapOf("name" to name, "content" to text))
                            }
                            (text.startsWith("http://") || text.startsWith("https://")) &&
                                !text.contains('\n') && !text.contains(' ') -> {
                                val body = HTTPClient.getString(text)
                                if (runCatching { org.json.JSONObject(body) }.isSuccess) {
                                    val name = call.argument<String>("nameHint")?.takeIf { it.isNotBlank() }
                                        ?: runCatching { java.net.URL(text).host }.getOrNull()?.ifBlank { null } ?: "远程配置"
                                    profiles.save(mapOf("name" to name, "url" to text, "content" to body, "autoUpdate" to true))
                                } else {
                                    val name = call.argument<String>("nameHint")?.takeIf { it.isNotBlank() }
                                        ?: runCatching { java.net.URL(text).host }.getOrNull()?.ifBlank { null } ?: "订阅"
                                    val root = org.json.JSONObject(BoxProfiles.RUST_TEST_SEED_CONFIG)
                                    val providers = root.optJSONArray("providers") ?: org.json.JSONArray().also { root.put("providers", it) }
                                    providers.put(org.json.JSONObject().put("type", "remote").put("tag", name)
                                        .put("url", text).put("update_interval", "6h"))
                                    profiles.save(mapOf("name" to name, "content" to root.toString(2)))
                                }
                            }
                            else -> {
                                val parsed = org.json.JSONObject(Libbox.parseUINodes(text).value)
                                val nodes = parsed.optJSONArray("nodes") ?: org.json.JSONArray()
                                require(nodes.length() > 0) { "没有解析到节点" }
                                return@withContext mapOf(
                                    "kind" to "nodes", "text" to text,
                                    "nodes" to (0 until nodes.length()).mapNotNull { index ->
                                        nodes.optJSONObject(index)?.let { node ->
                                            mapOf("tag" to node.optString("tag"), "type" to node.optString("type"))
                                        }
                                    },
                                    "skipped" to (parsed.optJSONArray("skipped")?.length() ?: 0),
                                )
                            }
                        }
                        mapOf("kind" to "profiles", "profiles" to profiles.snapshot().toWire())
                    }
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("shared_import_failed", error.message ?: "Unable to import shared content", null)
                    }
                }
            }
            "profiles.importNodeLinks" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                    val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                    val text = requireNotNull(call.argument<String>("text")) { "Node links are required" }
                    withContext(Dispatchers.IO) {
                        val document = profiles.config(id)
                        val content = requireNotNull(document["content"] as? String)
                        require(document["revision"] == revision) { "Configuration changed; reload it before saving" }
                        val parsed = org.json.JSONObject(Libbox.parseUINodes(text).value)
                        val nodes = parsed.optJSONArray("nodes") ?: org.json.JSONArray()
                        require(nodes.length() > 0) { "没有解析到节点" }
                        val merged = Libbox.addUIConfigNodes(content, nodes.toString(), false).config
                        profiles.writeContent(id, merged, revision)
                        mapOf("schemaVersion" to SCHEMA_VERSION, "profiles" to profiles.snapshot().toWire())
                    }
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("node_import_failed", error.message ?: "Unable to import nodes", null)
                    }
                }
            }
            "rules.metadata" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                    val kind = requireNotNull(call.argument<String>("kind")) { "Rule kind is required" }
                    withContext(Dispatchers.IO) { ruleMetadataWire(id, kind) }
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("rule_metadata_failed", error.message ?: "Unable to read rule metadata", null)
                    }
                }
            }
            "rules.setEnabled" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                    val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                    val kind = requireNotNull(call.argument<String>("kind")) { "Rule kind is required" }
                    val enabled = requireNotNull(call.argument<Boolean>("enabled")) { "Enabled state is required" }
                    val remark = call.argument<String>("remark").orEmpty()
                    val rawIndex = call.argument<Number>("rawIndex")?.toInt()
                    val disabledIndex = call.argument<Number>("disabledIndex")?.toInt()
                    val expectedRule = call.argument<String>("ruleJson")?.let { org.json.JSONObject(it) }
                    require((rawIndex != null) xor (disabledIndex != null)) { "Exactly one rule index is required" }
                    withContext(Dispatchers.IO) {
                        setRuleEnabled(id, revision, kind, enabled, rawIndex, disabledIndex, expectedRule, remark)
                    }
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("rule_toggle_failed", error.message ?: "Unable to change rule state", null)
                    }
                }
            }
            "rules.saveRemark" -> scope.launch {
                runCatching {
                    val kind = requireNotNull(call.argument<String>("kind")) { "Rule kind is required" }
                    require(kind == "route" || kind == "dns") { "Unsupported rule kind" }
                    val rule = JSONObject(requireNotNull(call.argument<String>("ruleJson")) { "Rule JSON is required" })
                    val remark = call.argument<String>("remark").orEmpty()
                    withContext(Dispatchers.IO) { RuleMetaStore.saveRemark(context, kind, rule, remark) }
                    true
                }.onSuccess { value ->
                    withContext(Dispatchers.Main.immediate) { result.success(value) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("rule_remark_failed", error.message ?: "Unable to save rule remark", null)
                    }
                }
            }
            "rules.deleteDisabled" -> scope.launch {
                runCatching {
                    val kind = requireNotNull(call.argument<String>("kind")) { "Rule kind is required" }
                    val disabledIndex = requireNotNull(call.argument<Number>("disabledIndex")) { "Disabled rule index is required" }.toInt()
                    val expectedRule = JSONObject(requireNotNull(call.argument<String>("ruleJson")) { "Rule JSON is required" })
                    withContext(Dispatchers.IO) {
                        require(kind == "route" || kind == "dns") { "Unsupported rule kind" }
                        val current = RuleMetaStore.disabled(context, kind).toMutableList()
                        val entry = current.getOrNull(disabledIndex) ?: error("Disabled rule no longer exists")
                        require(entry.rule.toString() == expectedRule.toString()) { "Disabled rule changed; refresh and retry" }
                        current.removeAt(disabledIndex)
                        check(RuleMetaStore.saveDisabled(context, kind, current)) { "Unable to persist disabled rule metadata" }
                        ruleMetadataWireForKind(kind)
                    }
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("rule_delete_disabled_failed", error.message ?: "Unable to delete disabled rule", null)
                    }
                }
            }
            "profiles.detail" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                    val document = withContext(Dispatchers.IO) { profiles.config(id) }
                    mapOf("schemaVersion" to SCHEMA_VERSION, "document" to document)
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("profile_detail_failed", error.message ?: "Unable to read profile", null)
                    }
                }
            }
            "dns.saveOptions" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                val fields = requireNotNull(call.argument<Map<String, Any?>>("fields")) { "DNS fields are required" }
                profiles.saveDnsOptions(id, revision, fields)
            }
            "dns.saveServer" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                val index = call.argument<Number>("index")?.toInt()
                val type = requireNotNull(call.argument<String>("type")) { "DNS server type is required" }
                val fields = requireNotNull(call.argument<Map<String, Any?>>("fields")) { "DNS server fields are required" }
                profiles.saveDnsServer(id, revision, index, type, fields)
            }
            "dns.deleteServer" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                val index = requireNotNull(call.argument<Number>("index")) { "DNS server index is required" }.toInt()
                profiles.deleteDnsServer(id, revision, index)
            }
            "profiles.saveGeneral" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                val fields = requireNotNull(call.argument<Map<String, Any?>>("fields")) { "General fields are required" }
                profiles.saveGeneralOptions(id, revision, fields)
            }
            "profiles.saveContent" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                val content = requireNotNull(call.argument<String>("content")) { "Profile content is required" }
                val revision = requireNotNull(call.argument<String>("revision")) { "Profile revision is required" }
                val profile = profiles.get(id)
                profiles.save(mapOf(
                    "id" to id,
                    "name" to profile.name,
                    "url" to profile.typed.remoteURL,
                    "autoUpdate" to profile.typed.autoUpdate,
                    "interval" to profile.typed.autoUpdateInterval,
                    "content" to content,
                    "revision" to revision,
                ))
            }
            "profiles.snapshot" -> scope.launch {
                runCatching {
                    mapOf(
                        "schemaVersion" to SCHEMA_VERSION,
                        "profiles" to profiles.snapshot().toWire(),
                    )
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("snapshot_failed", error.message ?: "Unable to read profile snapshot", null)
                    }
                }
            }
            "profiles.select" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                profiles.select(id) { host.serviceStatus.value }
            }
            "profiles.rename" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                val name = requireNotNull(call.argument<String>("name")) { "Profile name is required" }
                profiles.rename(id, name)
            }
            "profiles.delete" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                profiles.delete(id)
            }
            "profiles.update" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                profiles.update(id)
            }
            "profiles.create" -> profileMutation(result) {
                val name = requireNotNull(call.argument<String>("name")) { "Profile name is required" }
                profiles.save(mapOf("name" to name))
            }
            "profiles.importUrl" -> profileMutation(result) {
                val name = requireNotNull(call.argument<String>("name")) { "Profile name is required" }
                val url = requireNotNull(call.argument<String>("url")) { "Profile URL is required" }
                val interval = call.argument<Number>("interval")?.toInt() ?: 360
                require(url.startsWith("https://") || url.startsWith("http://")) { "Profile URL must use HTTP(S)" }
                val body = HTTPClient.getString(url)
                profiles.save(mapOf(
                    "name" to name,
                    "url" to url,
                    "content" to body,
                    "autoUpdate" to true,
                    "interval" to interval,
                ))
            }
            "profiles.copy" -> profileMutation(result) {
                val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                val name = requireNotNull(call.argument<String>("name")) { "Profile name is required" }
                val content = profiles.read(id)
                profiles.save(mapOf("name" to name, "content" to content))
            }
            "connections.start" -> {
                connectionsViewModel.updateServiceStatus(host.serviceStatus.value)
                if (!connectionsVisible) { connectionsVisible = true; connectionsViewModel.setVisible(true) }
                connectionsJob?.cancel()
                connectionsJob = scope.launch {
                    connectionsViewModel.uiState.collect { state ->
                        emitEvent("connections.snapshot", connectionsToWire(state.allConnections, state.isLoading))
                    }
                }
                result.success(true)
            }
            "connections.stop" -> {
                connectionsJob?.cancel()
                connectionsJob = null
                if (connectionsVisible) { connectionsVisible = false; connectionsViewModel.setVisible(false) }
                result.success(true)
            }
            "connections.snapshot" -> result.success(connectionsToWire(
                connectionsViewModel.uiState.value.allConnections,
                connectionsViewModel.uiState.value.isLoading,
            ))
            "logs.start" -> {
                logViewModel.updateServiceStatus(host.serviceStatus.value)
                if (!logsVisible) { logsVisible = true; logViewModel.setVisible(true) }
                logsJob?.cancel()
                logsJob = scope.launch {
                    logViewModel.uiState.collect { state ->
                        emitEvent("logs.snapshot", logsToWire(state.logs, state.defaultLogLevel?.label))
                    }
                }
                result.success(true)
            }
            "logs.stop" -> {
                logsJob?.cancel()
                logsJob = null
                if (logsVisible) { logsVisible = false; logViewModel.setVisible(false) }
                result.success(true)
            }
            "logs.snapshot" -> result.success(logsToWire(
                logViewModel.uiState.value.logs,
                logViewModel.uiState.value.defaultLogLevel?.label,
            ))
            "logs.clear" -> {
                logViewModel.requestClearLogs()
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
                runCatching { withContext(Dispatchers.IO) { remoteSnapshot() } }
                    .onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_snapshot_failed", error.message ?: "Unable to read remote servers", null)
                    } }
            }
            "remote.start" -> {
                remoteJob?.cancel()
                remoteJob = scope.launch {
                    combine(RemoteControlManager.remoteServer, RemoteControlManager.isConnected) { _, _ -> Unit }
                        .collect { runCatching { remoteSnapshot() }.onSuccess { emitEvent("remote.snapshot", it) } }
                }
                result.success(true)
            }
            "remote.stop" -> { remoteJob?.cancel(); remoteJob = null; result.success(true) }
            "remote.save" -> scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        Settings.dataStore.initialize()
                        val id = call.argument<Number>("id")?.toLong() ?: 0L
                        val name = call.argument<String>("name")?.trim().orEmpty()
                        val url = call.argument<String>("url")?.trim().orEmpty()
                        require(name.length <= 128 && !name.any { it.isISOControl() }) { "Invalid server name" }
                        require(url.isNotEmpty()) { "Server address is required" }
                        val normalized = RemoteServer.validateURL(url) ?: error("Server address must be a valid HTTP(S) host and port")
                        val server = if (id > 0) RemoteServerManager.get(id) ?: error("Remote server no longer exists") else RemoteServer()
                        server.name = name
                        server.url = normalized
                        val secret = call.argument<String>("secret")
                        if (secret != null && secret.isNotEmpty()) server.secret = secret
                        if (call.argument<Boolean>("clearSecret") == true) server.secret = ""
                        require(server.secret.length <= 4096) { "Server secret is too long" }
                        if (id > 0) check(RemoteServerManager.update(server) == 1) { "Remote server no longer exists" }
                        else RemoteServerManager.create(server)
                        remoteSnapshot()
                    }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_save_failed", error.message ?: "Unable to save remote server", null)
                    } }
            }
            "remote.delete" -> scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val id = requireNotNull(call.argument<Number>("id")) { "Remote server ID is required" }.toLong()
                        require(RemoteControlManager.remoteServer.value?.id != id) { "Disconnect the active remote server before deleting it" }
                        val server = RemoteServerManager.get(id) ?: error("Remote server no longer exists")
                        check(RemoteServerManager.delete(server) == 1) { "Remote server could not be deleted" }
                        val token = UUID.randomUUID().toString()
                        deletedRemoteUndo = token to server
                        remoteSnapshot() + mapOf("undoToken" to token)
                    }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_delete_failed", error.message ?: "Unable to delete remote server", null)
                    } }
            }
            "remote.connect" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("id")) { "Remote server ID is required" }.toLong()
                    val server = withContext(Dispatchers.IO) { RemoteServerManager.get(id) } ?: error("Remote server no longer exists")
                    RemoteControlManager.enterRemoteControl(server)
                    remoteSnapshot()
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_connect_failed", error.message ?: "Unable to connect to remote server", null)
                    } }
            }
            "remote.restore" -> scope.launch {
                runCatching {
                    val token = requireNotNull(call.argument<String>("undoToken")) { "Undo token is required" }
                    withContext(Dispatchers.IO) {
                        val pending = deletedRemoteUndo
                        require(pending != null && pending.first == token) { "The delete action can no longer be undone" }
                        RemoteServerManager.create(RemoteServer().apply {
                            name = pending.second.name
                            url = pending.second.url
                            secret = pending.second.secret
                        })
                        deletedRemoteUndo = null
                        remoteSnapshot()
                    }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("remote_restore_failed", error.message ?: "Unable to restore remote server", null)
                    } }
            }
            "remote.disconnect" -> {
                RemoteControlManager.exitRemoteControl()
                scope.launch {
                    runCatching { remoteSnapshot() }
                        .onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                        .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                            result.error("remote_disconnect_failed", error.message ?: "Unable to disconnect", null)
                        } }
                }
            }
            "stun.snapshot" -> result.success(stunToWire(stunTestViewModel.uiState.value))
            "stun.update" -> {
                call.argument<String>("server")?.let(stunTestViewModel::updateServer)
                call.argument<String>("outbound")?.let(stunTestViewModel::selectOutbound)
                result.success(stunToWire(stunTestViewModel.uiState.value))
            }
            "stun.start" -> {
                stunJob?.cancel()
                stunJob = scope.launch { stunTestViewModel.uiState.collect { emitEvent("stun.snapshot", stunToWire(it)) } }
                stunTestViewModel.startTest(host.serviceStatus.value == Status.Started)
                result.success(stunToWire(stunTestViewModel.uiState.value))
            }
            "stun.cancel" -> {
                stunTestViewModel.cancelTest()
                stunJob?.cancel(); stunJob = null
                result.success(stunToWire(stunTestViewModel.uiState.value))
            }
            "diagnostics.execute" -> scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val operation = requireNotNull(call.argument<String>("operation")) { "Diagnostic operation is required" }
                        when (operation) {
                            "routeMatch" -> {
                                val target = call.argument<String>("target")?.trim().orEmpty()
                                require(target.isNotEmpty()) { "Enter a domain or IP address" }
                                val server = BoxService.dashboardServer ?: error("Start the service first")
                                server.testUIRouteMatch(JSONObject().put("target", target).toString())
                            }
                            "endpointProbe" -> {
                                val target = call.argument<String>("target")?.trim().orEmpty()
                                require(target.isNotEmpty()) { "Enter a domain or IP address" }
                                val server = BoxService.dashboardServer ?: error("Start the service first")
                                server.probeUIEndpoint(JSONObject().put("target", target).toString())
                            }
                            "dnsQuery" -> {
                                val domain = call.argument<String>("domain")?.trim().orEmpty()
                                require(domain.isNotEmpty()) { "Enter a domain name" }
                                val server = BoxService.dashboardServer ?: error("Start the service first")
                                server.queryUIDNS(JSONObject().put("domain", domain).toString())
                            }
                            "dnsClear" -> {
                                val server = BoxService.dashboardServer ?: error("Start the service first")
                                server.clearUIDNSCache()
                                "DNS cache cleared"
                            }
                            else -> error("Unsupported diagnostic operation")
                        }
                    }
                }.onSuccess { output -> withContext(Dispatchers.Main.immediate) { result.success(output) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("diagnostics_failed", error.message ?: "Diagnostic failed", null)
                    } }
            }
            "tailscale.snapshot" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                    withContext(Dispatchers.IO) { tailscaleConfigSnapshot(id) }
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
                    withContext(Dispatchers.IO) { updateTailscaleConfig(id, revision, enabled, key, value) }
                }.onSuccess { payload -> withContext(Dispatchers.Main.immediate) { result.success(payload) } }
                    .onFailure { error -> withContext(Dispatchers.Main.immediate) {
                        result.error("tailscale_update_failed", error.message ?: "Unable to update Tailscale configuration", null)
                    } }
            }
            "tailscale.start" -> {
                tailscaleJob?.cancel()
                if (host.serviceStatus.value == Status.Started) tailscaleStatusViewModel.subscribe()
                tailscaleJob = scope.launch { tailscaleStatusViewModel.uiState.collect { emitEvent("tailscale.snapshot", tailscaleToWire(it)) } }
                result.success(tailscaleToWire(tailscaleStatusViewModel.uiState.value))
            }
            "tailscale.stop" -> {
                tailscaleJob?.cancel(); tailscaleJob = null
                tailscaleStatusViewModel.cancel()
                result.success(true)
            }
            "tailscale.openAuthUrl" -> {
                runCatching {
                    val url = requireNotNull(call.argument<String>("url")) { "Authorization URL is required" }
                    val uri = Uri.parse(url)
                    require(uri.scheme == "https" || uri.scheme == "http") { "Authorization URL must use HTTP or HTTPS" }
                    context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
            else -> result.notImplemented()
        }
    }

    private fun ruleArray(root: org.json.JSONObject, kind: String): org.json.JSONArray {
        require(kind == "route" || kind == "dns") { "Unsupported rule kind" }
        val sectionKey = if (kind == "route") "route" else "dns"
        val section = root.optJSONObject(sectionKey) ?: org.json.JSONObject().also { root.put(sectionKey, it) }
        return section.optJSONArray("rules") ?: org.json.JSONArray().also { section.put("rules", it) }
    }

    private suspend fun ruleMetadataWire(id: Long, kind: String): Map<String, Any?> {
        require(kind == "route" || kind == "dns") { "Unsupported rule kind" }
        val root = org.json.JSONObject(profiles.read(id))
        val rules = ruleArray(root, kind)
        val active = (0 until rules.length()).mapNotNull { index ->
            val rule = rules.optJSONObject(index) ?: return@mapNotNull null
            mapOf("rawIndex" to index, "remark" to RuleMetaStore.remark(context, kind, rule))
        }
        return mapOf(
            "schemaVersion" to SCHEMA_VERSION,
            "kind" to kind,
            "active" to active,
            "disabled" to ruleMetadataWireForKind(kind)["disabled"],
        )
    }

    private fun ruleMetadataWireForKind(kind: String): Map<String, Any?> {
        require(kind == "route" || kind == "dns") { "Unsupported rule kind" }
        val disabled = RuleMetaStore.disabled(context, kind).mapIndexedNotNull { index, entry ->
            if (entry.raw !is org.json.JSONObject) return@mapIndexedNotNull null
            mapOf(
                "disabledIndex" to index,
                "rawIndex" to entry.index,
                "remark" to entry.remark,
                "ruleJson" to entry.rule.toString(),
            )
        }
        return mapOf("kind" to kind, "disabled" to disabled)
    }

    private suspend fun setRuleEnabled(
        id: Long,
        revision: String,
        kind: String,
        enabled: Boolean,
        rawIndex: Int?,
        disabledIndex: Int?,
        expectedRule: org.json.JSONObject?,
        remark: String,
    ): Map<String, Any?> {
        require(kind == "route" || kind == "dns") { "Unsupported rule kind" }
        val oldDisabled = RuleMetaStore.disabled(context, kind)
        val nextDisabled = oldDisabled.toMutableList()
        val root = org.json.JSONObject(profiles.read(id))
        val rules = ruleArray(root, kind)
        val changedRule: org.json.JSONObject
        if (enabled) {
            val index = requireNotNull(disabledIndex)
            val entry = nextDisabled.getOrNull(index) ?: error("Disabled rule no longer exists")
            if (expectedRule != null) {
                require(entry.rule.toString() == expectedRule.toString()) { "Disabled rule changed; refresh and retry" }
            }
            changedRule = entry.rule
            nextDisabled.removeAt(index)
            val insertAt = entry.index.coerceIn(0, rules.length())
            val rebuilt = org.json.JSONArray()
            for (i in 0 until rules.length()) {
                if (i == insertAt) rebuilt.put(changedRule)
                rebuilt.put(rules.opt(i))
            }
            if (insertAt >= rules.length()) rebuilt.put(changedRule)
            val section = root.optJSONObject(if (kind == "route") "route" else "dns")!!
            section.put("rules", rebuilt)
        } else {
            val index = requireNotNull(rawIndex)
            require(index in 0 until rules.length()) { "Rule no longer exists; refresh and retry" }
            changedRule = rules.optJSONObject(index) ?: error("Rule entry is not an object")
            if (expectedRule != null) {
                require(changedRule.toString() == expectedRule.toString()) { "Rule changed; refresh and retry" }
            }
            rules.remove(index)
            nextDisabled.add(RuleMetaStore.DisabledRule(changedRule, remark, index))
        }
        check(RuleMetaStore.saveDisabled(context, kind, nextDisabled)) { "Unable to persist disabled rule metadata" }
        val content = root.toString()
        try {
            profiles.writeContent(id, content, revision)
        } catch (error: Throwable) {
            RuleMetaStore.saveDisabled(context, kind, oldDisabled)
            throw error
        }
        if (enabled) RuleMetaStore.saveRemark(context, kind, changedRule, remark)
        return mapOf(
            "schemaVersion" to SCHEMA_VERSION,
            "profiles" to profiles.snapshot().toWire(),
            "metadata" to ruleMetadataWire(id, kind),
        )
    }


    private suspend fun remoteSnapshot(): Map<String, Any?> {
        Settings.dataStore.initialize()
        val active = RemoteControlManager.remoteServer.value
        return mapOf(
            "schemaVersion" to SCHEMA_VERSION,
            "servers" to RemoteServerManager.list().map { server ->
                mapOf("id" to server.id, "name" to server.name, "displayName" to server.displayName,
                    "url" to server.url, "hasSecret" to server.secret.isNotEmpty(), "isActive" to (active?.id == server.id))
            },
            "activeId" to (active?.id ?: 0L),
            "connected" to RemoteControlManager.isConnected.value,
            "startedAt" to (RemoteControlManager.startedAt.value ?: 0L),
        )
    }

    private fun stunToWire(state: STUNTestState): Map<String, Any?> = mapOf(
        "schemaVersion" to SCHEMA_VERSION, "phase" to state.phase, "externalAddr" to state.externalAddr,
        "latencyMs" to state.latencyMs, "natMapping" to state.natMapping, "natFiltering" to state.natFiltering,
        "natTypeSupported" to state.natTypeSupported, "isRunning" to state.isRunning, "server" to state.server,
        "selectedOutbound" to state.selectedOutbound,
        "natMappingText" to runCatching { Libbox.formatNATMapping(state.natMapping) }.getOrDefault("-"),
        "natFilteringText" to runCatching { Libbox.formatNATFiltering(state.natFiltering) }.getOrDefault("-"),
    )

    private fun tailscalePeerToWire(peer: io.nekohasekai.sfa.backend.tools.TailscalePeerData): Map<String, Any?> = mapOf(
        "id" to peer.id, "hostName" to peer.hostName, "dnsName" to peer.dnsName, "os" to peer.os,
        "tailscaleIPs" to peer.tailscaleIPs, "online" to peer.online, "exitNode" to peer.exitNode,
    )

    private fun tailscaleToWire(state: TailscaleStatusState): Map<String, Any?> = mapOf(
        "schemaVersion" to SCHEMA_VERSION, "isSubscribed" to state.isSubscribed, "hasUpdate" to state.hasUpdate,
        "supportsReauthenticate" to state.supportsReauthenticate,
        "endpoints" to state.endpoints.map { endpoint ->
            mapOf("endpointTag" to endpoint.endpointTag, "backendState" to endpoint.backendState,
                "stateText" to endpoint.stateText, "authURL" to endpoint.authURL, "networkName" to endpoint.networkName,
                "magicDNSSuffix" to endpoint.magicDNSSuffix,
                "selfPeer" to endpoint.selfPeer?.let(::tailscalePeerToWire),
                "exitNode" to endpoint.exitNode?.let(::tailscalePeerToWire),
                "peers" to endpoint.userGroups.flatMap { it.peers }.map(::tailscalePeerToWire),
                "keyAuth" to endpoint.keyAuth, "canShareFiles" to endpoint.canShareFiles)
        },
    )

    private suspend fun tailscaleConfigSnapshot(id: Long): Map<String, Any?> {
        val document = profiles.config(id)
        val content = document["content"] as? String ?: error("Profile content is unavailable")
        val root = JSONObject(content)
        val endpoints = root.optJSONArray("endpoints") ?: org.json.JSONArray()
        val index = (0 until endpoints.length()).firstOrNull { endpoints.optJSONObject(it)?.optString("type") == "tailscale" }
        val prefs = context.getSharedPreferences("sbr_tailscale", Context.MODE_PRIVATE)
        val stashText = prefs.getString("endpoint_stash", null)
        val raw = index?.let { endpoints.optJSONObject(it)?.let { item -> JSONObject(item.toString()) } }
            ?: stashText?.let { runCatching { JSONObject(it) }.getOrNull() }
        val safe = raw?.let { JSONObject(it.toString()).apply { remove("auth_key") } }
        val tailscaleCount = (0 until endpoints.length()).count { endpoints.optJSONObject(it)?.optString("type") == "tailscale" }
        return mapOf(
            "schemaVersion" to SCHEMA_VERSION, "profileId" to id,
            "revision" to (document["revision"] as? String ?: ""), "enabled" to (index != null),
            "endpointJson" to safe?.toString(), "hasAuthKey" to (raw?.optString("auth_key").orEmpty().isNotEmpty()),
            "extraEndpointCount" to (tailscaleCount - if (index != null) 1 else 0).coerceAtLeast(0),
        )
    }

    private suspend fun updateTailscaleConfig(
        id: Long, expectedRevision: String, enabled: Boolean?, field: String?, value: Any?,
    ): Map<String, Any?> {
        require((enabled != null) xor (field != null)) { "Specify either enabled or one Tailscale field" }
        val document = profiles.config(id)
        val previous = document["content"] as? String ?: error("Profile content is unavailable")
        val revision = document["revision"] as? String ?: error("Profile revision is unavailable")
        require(revision == expectedRevision) { "Configuration changed; reload it before saving" }
        val root = JSONObject(previous)
        val prefs = context.getSharedPreferences("sbr_tailscale", Context.MODE_PRIVATE)
        if (enabled != null) {
            val stash = prefs.getString("endpoint_stash", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            val nextStash = setTailscaleEnabled(root, enabled, stash)
            profiles.writeContent(id, root.toString(), expectedRevision)
            if (enabled) prefs.edit().remove("endpoint_stash").apply()
            else if (nextStash != null) prefs.edit().putString("endpoint_stash", nextStash.toString()).apply()
        } else {
            val allowed = setOf("detour", "hostname", "ephemeral", "accept_routes",
                "exit_node_allow_lan_access", "advertise_exit_node", "control_url", "auth_key")
            require(field in allowed) { "Unsupported Tailscale field" }
            if (field in setOf("ephemeral", "accept_routes", "exit_node_allow_lan_access", "advertise_exit_node")) {
                require(value is Boolean) { "Tailscale switch values must be boolean" }
            } else {
                val text = value as? String ?: error("Tailscale value must be text")
                require(text.length <= 4096 && !text.any { it.isISOControl() }) {
                    "Tailscale value is too long or contains control characters"
                }
                if (field == "control_url") {
                    require(text.isBlank() || text.startsWith("https://") || text.startsWith("http://")) {
                        "Control server must use HTTP or HTTPS"
                    }
                }
            }
            require(tailscaleEndpointIndex(root) >= 0) { "Enable Tailscale before editing its settings" }
            updateTailscaleField(root, field!!, value)
            profiles.writeContent(id, root.toString(), expectedRevision)
        }
        return tailscaleConfigSnapshot(id)
    }

    private fun profileMutation(result: MethodChannel.Result, action: suspend () -> Unit) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    action()
                    mapOf("schemaVersion" to SCHEMA_VERSION, "profiles" to profiles.snapshot().toWire())
                }
            }.onSuccess { payload ->
                withContext(Dispatchers.Main.immediate) { result.success(payload) }
            }.onFailure { error ->
                withContext(Dispatchers.Main.immediate) {
                    result.error("profile_operation_failed", error.message ?: "Profile operation failed", null)
                }
            }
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
        statusJob?.cancel()
        groupsJob?.cancel()
        statusJob = null
        groupsJob = null
        connectionsJob?.cancel()
        logsJob?.cancel()
        connectionsJob = null
        logsJob = null
        remoteJob?.cancel(); remoteJob = null
        deletedRemoteUndo = null
        stunJob?.cancel(); stunJob = null
        tailscaleJob?.cancel(); tailscaleJob = null
        stunTestViewModel.cancelTest()
        tailscaleStatusViewModel.cancel()
        warp.close()
        ruleSets.close()
        if (connectionsVisible) { connectionsVisible = false; connectionsViewModel.setVisible(false) }
        if (logsVisible) { logsVisible = false; logViewModel.setVisible(false) }
        methods.setMethodCallHandler(null)
        events.setStreamHandler(null)
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val METHOD_CHANNEL = "sbr/host.v1"
        const val EVENT_CHANNEL = "sbr/events.v1"
        const val TRAFFIC_DATABASE_NAME = "traffic.db"
        val READ_CAPABILITIES = listOf("theme.snapshot", "settings.snapshot", "home.snapshot", "profiles.snapshot", "profiles.detail", "providers.snapshot", "traffic.snapshot", "connections.snapshot", "logs.snapshot", "rules.metadata", "remote.snapshot", "stun.snapshot", "tailscale.snapshot", "warp.snapshot", "about.snapshot")
        val WRITE_CAPABILITIES = listOf("theme.update", "settings.update", "service.start", "service.stop", "logs.clear", "groups.select", "profiles.select", "profiles.rename", "profiles.delete", "profiles.update", "profiles.create", "profiles.importUrl", "profiles.copy", "profiles.saveContent", "profiles.saveGeneral", "profiles.importFile", "profiles.exportFile", "profiles.importSharedText", "profiles.importNodeLinks", "providers.save", "providers.import", "providers.delete", "providers.update", "rulesets.update", "dns.saveOptions", "dns.saveServer", "dns.deleteServer", "rules.setEnabled", "rules.saveRemark", "rules.deleteDisabled", "remote.start", "remote.stop", "remote.save", "remote.delete", "remote.restore", "remote.connect", "remote.disconnect", "stun.start", "stun.update", "stun.cancel", "diagnostics.execute", "tailscale.update", "tailscale.start", "tailscale.stop", "tailscale.openAuthUrl", "warp.register")

        internal suspend fun settingsToWire(): Map<String, Any> {
            io.nekohasekai.sfa.database.Settings.dataStore.initialize()
            return mapOf(
                "serviceMode" to io.nekohasekai.sfa.database.Settings.detectServiceMode(),
                "dynamicNotification" to io.nekohasekai.sfa.database.Settings.dynamicNotification,
                "systemProxyEnabled" to io.nekohasekai.sfa.database.Settings.systemProxyEnabled,
                "allowBypass" to io.nekohasekai.sfa.database.Settings.allowBypass,
                "autoRedirect" to io.nekohasekai.sfa.database.Settings.autoRedirect,
            )
        }

        internal suspend fun applySettingsUpdate(values: Map<String, Any?>) {
            val settings = io.nekohasekai.sfa.database.Settings
            require(values.isNotEmpty()) { "No settings supplied" }
            values.forEach { (key, value) ->
                when (key) {
                    "dynamicNotification" -> settings.dynamicNotification = value as? Boolean
                        ?: error("dynamicNotification must be boolean")
                    "systemProxyEnabled" -> settings.systemProxyEnabled = value as? Boolean
                        ?: error("systemProxyEnabled must be boolean")
                    "allowBypass" -> settings.allowBypass = value as? Boolean
                        ?: error("allowBypass must be boolean")
                    "autoRedirect" -> settings.autoRedirect = value as? Boolean
                        ?: error("autoRedirect must be boolean")
                    else -> error("Unknown setting: $key")
                }
            }
        }

        internal fun themeToWire(): Map<String, Any> = mapOf(
            "mode" to ThemeState.mode,
            "accentIndex" to ThemeState.accentIndex,
            "monet" to ThemeState.monet,
            "pureBlack" to ThemeState.pureBlack,
            "haptic" to ThemeState.haptic,
            "blurEnabled" to ThemeState.blurEnabled,
            "topBarStyle" to ThemeState.topBarStyle,
            "bottomBarStyle" to ThemeState.bottomBarStyle,
            "switchStyle" to ThemeState.switchStyle,
        )

        internal fun applyThemeUpdate(values: Map<String, Any?>) {
            values.forEach { (key, value) ->
                when (key) {
                    "mode" -> {
                        val mode = value as? String ?: error("mode must be a string")
                        require(mode in setOf("system", "light", "dark")) { "Unsupported theme mode" }
                        ThemeState.updateMode(mode)
                    }
                    "accentIndex" -> {
                        val index = value as? Int ?: error("accentIndex must be an integer")
                        require(index in 0..6) { "Unsupported accent index" }
                        ThemeState.setAccent(index)
                    }
                    "monet" -> ThemeState.updateMonet(value as? Boolean ?: error("monet must be boolean"))
                    "pureBlack" -> ThemeState.updatePureBlack(value as? Boolean ?: error("pureBlack must be boolean"))
                    "haptic" -> {
                        val level = value as? Int ?: error("haptic must be an integer")
                        require(level in 0..2) { "Unsupported haptic level" }
                        ThemeState.updateHaptic(level)
                    }
                    "blurEnabled" -> ThemeState.updateBlurEnabled(value as? Boolean ?: error("blurEnabled must be boolean"))
                    "topBarStyle" -> {
                        val style = value as? String ?: error("topBarStyle must be a string")
                        require(style in setOf("liquid", "opaque")) { "Unsupported top bar style" }
                        ThemeState.updateTopBarStyle(style)
                    }
                    "bottomBarStyle" -> {
                        val style = value as? String ?: error("bottomBarStyle must be a string")
                        require(style in setOf("liquid", "floating", "edge")) { "Unsupported bottom bar style" }
                        ThemeState.updateBottomBarStyle(style)
                    }
                    "switchStyle" -> {
                        val style = value as? String ?: error("switchStyle must be a string")
                        require(style in setOf("normal", "liquid")) { "Unsupported switch style" }
                        ThemeState.updateSwitchStyle(style)
                    }
                    else -> error("Unknown theme setting: $key")
                }
            }
        }

        internal fun connectionsToWire(connections: Map<String, Connection>, isLoading: Boolean): Map<String, Any?> =
            mapOf(
                "isLoading" to isLoading,
                "connections" to connections.values.filter { it.closedAt == null }
                    .sortedByDescending { it.createdAt }.take(200).map { connection ->
                        mapOf(
                            "id" to connection.id,
                            "displayDestination" to connection.displayDestination,
                            "destination" to connection.destination,
                            "network" to connection.network,
                            "outbound" to connection.outbound,
                            "rule" to connection.rule,
                            "chain" to connection.chain,
                            "createdAt" to connection.createdAt,
                            "uploadTotal" to connection.uploadTotal,
                            "downloadTotal" to connection.downloadTotal,
                            "packageName" to connection.processInfo?.packageNames?.firstOrNull().orEmpty(),
                        )
                    },
            )

        internal fun logsToWire(logs: List<io.nekohasekai.sfa.backend.log.ProcessedLogEntry>, defaultLevel: String?): Map<String, Any?> =
            mapOf(
                "defaultLevel" to defaultLevel,
                "logs" to logs.takeLast(500).map { log ->
                    mapOf(
                        "id" to log.id,
                        "level" to log.entry.level.label,
                        "message" to log.entry.message,
                        "receivedAt" to log.receivedAt,
                    )
                },
            )

        internal fun trafficPeriodFromWire(value: String?): TrafficPeriod = when (value) {
            "today" -> TrafficPeriod.TODAY
            "week" -> TrafficPeriod.WEEK
            "month" -> TrafficPeriod.MONTH
            else -> error("Unsupported traffic period: $value")
        }

        internal fun validateGroupSelection(groups: List<Group>, groupTag: String, outboundTag: String) {
            require(groupTag.isNotBlank()) { "Proxy group is required" }
            require(outboundTag.isNotBlank()) { "Outbound is required" }
            val group = groups.firstOrNull { it.tag == groupTag }
                ?: error("Proxy group no longer exists; refresh and retry")
            require(group.selectable) { "This proxy group does not support selection" }
            require(group.items.any { it.tag == outboundTag }) {
                "Outbound is not a member of the selected proxy group"
            }
        }
        internal fun groupsToWire(groups: List<Group>, isLoading: Boolean): Map<String, Any> =
            mapOf(
                "isLoading" to isLoading,
                "groups" to groups.map { group ->
                    mapOf(
                        "tag" to group.tag,
                        "type" to group.type,
                        "displayType" to group.displayType,
                        "selectable" to group.selectable,
                        "selected" to group.selected,
                        "isExpand" to group.isExpand,
                        "items" to group.items.map { item ->
                            mapOf(
                                "tag" to item.tag,
                                "type" to item.type,
                                "displayType" to item.displayType,
                                "urlTestTime" to item.urlTestTime,
                                "urlTestDelay" to item.urlTestDelay,
                            )
                        },
                    )
                },
            )
    }
}
