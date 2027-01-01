package io.nekohasekai.sfa.flutter

import android.content.Context
import android.content.Intent
import android.net.Uri
import io.nekohasekai.sfa.backend.tools.TailscaleStatusViewModel
import io.nekohasekai.sfa.constant.Status
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Native Tailscale profile configuration and runtime bridge. */
internal class FlutterTailscaleBridge(
    private val context: Context,
    private val host: BoxHost,
    private val profiles: BoxProfiles,
    private val tailscaleStatusViewModel: TailscaleStatusViewModel,
    private val scope: CoroutineScope,
) {
    private var tailscaleJob: Job? = null

    fun runtimeSnapshot(): Map<String, Any?> =
        FlutterWireFormat.tailscaleToWire(tailscaleStatusViewModel.uiState.value)

    fun start(onSnapshot: (Map<String, Any?>) -> Unit): Map<String, Any?> {
        tailscaleJob?.cancel()
        if (host.serviceStatus.value == Status.Started) tailscaleStatusViewModel.subscribe()
        tailscaleJob = scope.launch {
            tailscaleStatusViewModel.uiState.collect { state ->
                onSnapshot(FlutterWireFormat.tailscaleToWire(state))
            }
        }
        return runtimeSnapshot()
    }

    fun stop() {
        tailscaleJob?.cancel()
        tailscaleJob = null
        tailscaleStatusViewModel.cancel()
    }

    fun openAuthUrl(url: String) {
        val uri = Uri.parse(url)
        require(uri.scheme == "https" || uri.scheme == "http") {
            "Authorization URL must use HTTP or HTTPS"
        }
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    suspend fun configSnapshot(id: Long): Map<String, Any?> {
        val document = profiles.config(id)
        val content = document["content"] as? String ?: error("Profile content is unavailable")
        val root = JSONObject(content)
        val endpoints = root.optJSONArray("endpoints") ?: org.json.JSONArray()
        val index = (0 until endpoints.length())
            .firstOrNull { endpoints.optJSONObject(it)?.optString("type") == "tailscale" }
        val prefs = context.getSharedPreferences("sbr_tailscale", Context.MODE_PRIVATE)
        val stashText = prefs.getString("endpoint_stash", null)
        val raw = index?.let {
            endpoints.optJSONObject(it)?.let { item -> JSONObject(item.toString()) }
        } ?: stashText?.let { runCatching { JSONObject(it) }.getOrNull() }
        val safe = raw?.let { JSONObject(it.toString()).apply { remove("auth_key") } }
        val tailscaleCount = (0 until endpoints.length())
            .count { endpoints.optJSONObject(it)?.optString("type") == "tailscale" }
        return mapOf(
            "schemaVersion" to FlutterWireFormat.SCHEMA_VERSION,
            "profileId" to id,
            "profileName" to runCatching { profiles.get(id).name }.getOrDefault(""),
            "revision" to (document["revision"] as? String ?: ""),
            "enabled" to (index != null),
            "endpointJson" to safe?.toString(),
            "hasAuthKey" to (raw?.optString("auth_key").orEmpty().isNotEmpty()),
            "extraEndpointCount" to (tailscaleCount - if (index != null) 1 else 0).coerceAtLeast(0),
            "detourTargets" to tailscaleDetourTargets(root),
        )
    }

    suspend fun updateConfig(
        id: Long,
        expectedRevision: String,
        enabled: Boolean?,
        field: String?,
        value: Any?,
    ): Map<String, Any?> {
        require((enabled != null) xor (field != null)) {
            "Specify either enabled or one Tailscale field"
        }
        val document = profiles.config(id)
        val previous = document["content"] as? String ?: error("Profile content is unavailable")
        val revision = document["revision"] as? String ?: error("Profile revision is unavailable")
        require(revision == expectedRevision) {
            "Configuration changed; reload it before saving"
        }
        val root = JSONObject(previous)
        val prefs = context.getSharedPreferences("sbr_tailscale", Context.MODE_PRIVATE)
        if (enabled != null) {
            val stash = prefs.getString("endpoint_stash", null)
                ?.let { runCatching { JSONObject(it) }.getOrNull() }
            val nextStash = setTailscaleEnabled(root, enabled, stash)
            profiles.writeContent(id, root.toString(), expectedRevision)
            if (enabled) prefs.edit().remove("endpoint_stash").apply()
            else if (nextStash != null) {
                prefs.edit().putString("endpoint_stash", nextStash.toString()).apply()
            }
        } else {
            val allowed = setOf(
                "detour", "hostname", "ephemeral", "accept_routes", "exit_node",
                "exit_node_allow_lan_access", "advertise_exit_node", "control_url", "auth_key",
            )
            require(field in allowed) { "Unsupported Tailscale field" }
            if (field in setOf(
                    "ephemeral", "accept_routes", "exit_node_allow_lan_access", "advertise_exit_node",
                )
            ) {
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
            if (tailscaleEndpointIndex(root) >= 0) {
                updateTailscaleField(root, field!!, value)
                profiles.writeContent(id, root.toString(), expectedRevision)
            } else {
                // Disabled: edit the stashed endpoint so settings can be
                // prepared before enabling (FlClash behaviour). The
                // profile content itself is untouched.
                val stash = prefs.getString("endpoint_stash", null)
                    ?.let { runCatching { JSONObject(it) }.getOrNull() }
                val next = updateTailscaleStashField(stash, field!!, value)
                prefs.edit().putString("endpoint_stash", next.toString()).apply()
            }
        }
        return configSnapshot(id)
    }

    fun close() = stop()
}
