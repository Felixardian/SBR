package io.nekohasekai.sfa.flutter

import android.content.Context
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Owns profile, provider, rule-set, rule metadata and DNS configuration
 * MethodChannel operations. The bridge delegates persistence and revision
 * validation to the existing native configuration owners.
 */
internal class FlutterConfigurationBridge(
    private val context: Context,
    private val host: BoxHost,
    private val profiles: BoxProfiles,
    private val subscriptions: BoxNodeSubscriptions,
    private val ruleSets: BoxRuleSets<RuleSetUpdateProfile>,
    private val importProfileFile: suspend () -> Pair<String, String>?,
    private val exportProfileFile: suspend (String) -> android.net.Uri?,
    private val ruleMetadata: FlutterRuleMetadata,
    private val scope: CoroutineScope,
) {
    fun handleMethodCall(call: io.flutter.plugin.common.MethodCall, result: io.flutter.plugin.common.MethodChannel.Result): Boolean {
        when (call.method) {
            "providers.snapshot" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("profileId")) { "Profile ID is required" }.toLong()
                    withContext(Dispatchers.IO) {
                        mapOf(
                            "schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION,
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
                            "schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION,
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
                        mapOf("schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION, "profiles" to profiles.snapshot().toWire())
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
                    if (uri == null) mapOf("schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION, "exported" to false)
                    else {
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                                ?: error("Unable to open the selected export destination")
                        }
                        mapOf("schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION, "exported" to true)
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
                            "schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION,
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
                        mapOf("schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION, "profiles" to profiles.snapshot().toWire())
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
                    withContext(Dispatchers.IO) { ruleMetadata.snapshot(id, kind) }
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
                        ruleMetadata.setEnabled(id, revision, kind, enabled, rawIndex, disabledIndex, expectedRule, remark)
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
                    withContext(Dispatchers.IO) { ruleMetadata.saveRemark(kind, rule, remark) }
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
                        ruleMetadata.deleteDisabled(kind, disabledIndex, expectedRule)
                    }
                }.onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("rule_delete_disabled_failed", error.message ?: "Unable to delete disabled rule", null)
                    }
                }
            }
            "profiles.overview" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("id")).toLong()
                    withContext(Dispatchers.IO) { profiles.overview(id) }
                }.onSuccess { result.success(it) }
                    .onFailure { result.error("profile_overview_failed", "Unable to read summary", null) }
            }
            "profiles.detail" -> scope.launch {
                runCatching {
                    val id = requireNotNull(call.argument<Number>("id")) { "Profile ID is required" }.toLong()
                    val document = withContext(Dispatchers.IO) { profiles.config(id) }
                    mapOf("schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION, "document" to document)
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
                        "schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION,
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
            else -> return false
        }
        return true
    }

    private fun profileMutation(result: io.flutter.plugin.common.MethodChannel.Result, action: suspend () -> Unit) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    action()
                    mapOf("schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION, "profiles" to profiles.snapshot().toWire())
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
}
