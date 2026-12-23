package io.nekohasekai.sfa.flutter

import android.content.Context
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.compose.RuleMetaStore
import io.nekohasekai.sfa.compose.ThemeState
import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.backend.connections.ConnectionsViewModel
import io.nekohasekai.sfa.backend.log.LogViewModel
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong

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
    private val scope: CoroutineScope,
) : Closeable {
    private val methods = MethodChannel(messenger, METHOD_CHANNEL)
    private val events = EventChannel(messenger, EVENT_CHANNEL)
    private val sequence = AtomicLong(0)
    @Volatile private var eventSink: EventChannel.EventSink? = null
    private var statusJob: Job? = null
    private var groupsJob: Job? = null
    private var connectionsJob: Job? = null
    private var logsJob: Job? = null
    private var connectionsVisible = false
    private var logsVisible = false

    init {
        methods.setMethodCallHandler(::handleMethodCall)
        events.setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, sink: EventChannel.EventSink) {
                eventSink = sink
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
                                profiles.save(mapOf("name" to "导入配置", "content" to text))
                            }
                            (text.startsWith("http://") || text.startsWith("https://")) &&
                                !text.contains('\n') && !text.contains(' ') -> {
                                val body = HTTPClient.getString(text)
                                if (runCatching { org.json.JSONObject(body) }.isSuccess) {
                                    val name = runCatching { java.net.URL(text).host }.getOrNull()?.ifBlank { null } ?: "远程配置"
                                    profiles.save(mapOf("name" to name, "url" to text, "content" to body, "autoUpdate" to true))
                                } else {
                                    val name = runCatching { java.net.URL(text).host }.getOrNull()?.ifBlank { null } ?: "订阅"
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
        val READ_CAPABILITIES = listOf("theme.snapshot", "settings.snapshot", "home.snapshot", "profiles.snapshot", "profiles.detail", "providers.snapshot", "traffic.snapshot", "connections.snapshot", "logs.snapshot", "rules.metadata")
        val WRITE_CAPABILITIES = listOf("theme.update", "settings.update", "service.start", "service.stop", "logs.clear", "groups.select", "profiles.select", "profiles.rename", "profiles.delete", "profiles.update", "profiles.create", "profiles.importUrl", "profiles.copy", "profiles.saveContent", "profiles.saveGeneral", "profiles.importFile", "profiles.importSharedText", "profiles.importNodeLinks", "providers.save", "providers.import", "providers.delete", "providers.update", "rulesets.update", "dns.saveOptions", "dns.saveServer", "dns.deleteServer", "rules.setEnabled", "rules.saveRemark", "rules.deleteDisabled")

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
