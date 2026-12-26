package io.nekohasekai.sfa.flutter

import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.database.Profile
import io.nekohasekai.sfa.database.ProfileContent
import io.nekohasekai.sfa.database.ProfileDefaultTemplate
import io.nekohasekai.sfa.database.ProfileFormat
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.ProfileNodeSubscription
import io.nekohasekai.sfa.database.ProfileNodeSubscriptionWarning
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Written when auto update is off. The core must treat a negative
 * update_interval as "never refresh on a timer" (manual update still
 * works); a missing interval means the core default of 24h, so omitting
 * the field cannot express "off". Until the core honours the negative
 * value it still falls back to 24h there.
 */
internal const val PROVIDER_AUTO_UPDATE_DISABLED = "-1s"

/** Upper bound echoed back to the form, so absurd handwritten values stay editable. */
internal const val PROVIDER_INTERVAL_MAX_MINUTES = 60 * 24 * 365

/**
 * Id for an edited subscription record. A hand-written provider has no
 * record and is represented with an empty id while editing; the edited
 * value still goes through ProfileNodeSubscription.read, which requires a
 * UUID, so an empty (or otherwise invalid) previous id gets a fresh one.
 * The record itself is not persisted for hand-written providers.
 */
internal fun subscriptionIdOrNew(previousId: String?): String =
    previousId?.takeIf { runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false) }
        ?: UUID.randomUUID().toString()

/**
 * The stored record that already belongs to the hand-written provider
 * being edited, if any. Provider identity is the config tag: the same
 * URL under two tags is two independent providers with independent
 * names, so a record is only adopted by tag, or by URL when that URL
 * belongs to exactly one config provider and one stored record (a
 * legacy record predating provider tags). With several providers on
 * one URL, URL matching would merge them into one record and rename
 * each other, so it never applies there.
 */
internal fun providerEditOwnSource(sources: List<ProfileNodeSubscription>,
                                   manualTag: String?, originalUrl: String,
                                   editedUrl: String,
                                   sameUrlProviderCount: Int = 1): ProfileNodeSubscription? {
    if (manualTag.isNullOrEmpty()) return null
    sources.firstOrNull { it.providerTag == manualTag }?.let { return it }
    if (editedUrl != originalUrl || sameUrlProviderCount != 1) return null
    return sources.singleOrNull { it.url.isNotEmpty() && it.url == originalUrl }
}

/**
 * The stored record for one config provider entry, matched by tag.
 * URL fallback only when the URL maps to a single config provider and
 * a single record; same-URL providers under different tags stay
 * independent and never share a record or display name.
 */
internal fun providerSourceForEntry(sources: List<ProfileNodeSubscription>,
                                    entries: List<Pair<String, String>>,
                                    tag: String, url: String): ProfileNodeSubscription? {
    sources.firstOrNull { it.isProvider && it.providerTag == tag }?.let { return it }
    if (url.isEmpty() || entries.count { it.second == url } != 1) return null
    return sources.singleOrNull { it.url == url }
}

/**
 * The stored record an import reuses, if any. Re-importing the same
 * URL under the same name/prefix updates that subscription; the same
 * URL under a different name is a new independent provider, so it
 * must not adopt the existing record or its settings.
 */
internal fun importExistingSource(sources: List<ProfileNodeSubscription>, url: String,
                                  name: String, prefix: String?): ProfileNodeSubscription? {
    val candidates = sources.filter { it.url.isNotEmpty() && it.url == url }
    if (!prefix.isNullOrEmpty()) return candidates.firstOrNull { it.providerTag == prefix }
    return candidates.firstOrNull { it.name == name || it.providerTag == name }
}

/**
 * Parse a Go-style duration ("1h30m", "90m", "1.5h", "-1s") into minutes.
 * Returns null for anything that is not a well-formed duration. Huge
 * values saturate instead of overflowing, so one handwritten entry can
 * never break the providers list.
 */
internal fun providerDurationMinutes(value: String): Double? {
    var text = value.trim()
    if (text.isEmpty()) return null
    var sign = 1.0
    if (text.startsWith("-") || text.startsWith("+")) {
        if (text[0] == '-') sign = -1.0
        text = text.substring(1)
    }
    if (text == "0") return 0.0
    val part = Regex("""(\d+(?:\.\d*)?|\.\d+)(ns|us|µs|μs|ms|s|m|h)""")
    var minutes = 0.0
    var index = 0
    while (index < text.length) {
        val match = part.matchAt(text, index) ?: return null
        val amount = match.groupValues[1].toDoubleOrNull() ?: return null
        val factor = when (match.groupValues[2]) {
            "h" -> 60.0
            "m" -> 1.0
            "s" -> 1.0 / 60
            "ms" -> 1.0 / 60_000
            "us", "µs", "μs" -> 1.0 / 60_000_000
            else -> 1.0 / 60_000_000_000.0
        }
        minutes += amount * factor
        if (!minutes.isFinite() || minutes > PROVIDER_INTERVAL_MAX_MINUTES) {
            minutes = PROVIDER_INTERVAL_MAX_MINUTES.toDouble()
        }
        index = match.range.last + 1
    }
    return sign * minutes
}

/**
 * Minutes to echo in the edit form for a handwritten update_interval.
 * Empty means the core default (24h); a disabled (negative) interval
 * echoes a plain default for when auto update is switched back on.
 */
internal fun providerIntervalMinutes(value: String): Int {
    if (value.isBlank()) return 24 * 60
    val minutes = providerDurationMinutes(value) ?: return 60
    if (minutes <= 0) return 60
    return minutes.toInt().coerceIn(15, PROVIDER_INTERVAL_MAX_MINUTES)
}

/**
 * Whether a handwritten update_interval refreshes on a timer. Empty is
 * the core default (on, 24h); only an explicit non-positive value is off.
 */
internal fun providerAutoUpdateEnabled(value: String): Boolean {
    if (value.isBlank()) return true
    val minutes = providerDurationMinutes(value) ?: return true
    return minutes > 0
}

/**
 * Pick the provider tag for an edit/import. [ownTag] is the tag of the
 * entry being edited, so keeping the same prefix never counts as taken
 * by another provider and never silently renames to "<tag>-2". An
 * explicit prefix colliding with a different provider is an error.
 */
internal fun chooseProviderTag(requested: String, name: String, taken: Set<String>,
                               ownTag: String?, explicit: Boolean): String {
    val available = if (ownTag.isNullOrEmpty()) taken else taken - ownTag
    if (requested.isNotEmpty()) {
        require(!explicit || requested !in available) {
            "Node name prefix is already used by another provider"
        }
        if (requested !in available) return requested
    }
    val base = name.lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-')
        .ifEmpty { "provider" }
    var tag = base
    var suffix = 2
    while (tag in available) tag = "$base-${suffix++}"
    return tag
}

/**
 * Merge the form's health_check over the handwritten one. Enabled with
 * blank sub-fields writes no sub-field (core defaults apply, nothing is
 * frozen into the config); disabled keeps the handwritten sub-fields
 * with enabled=false instead of deleting the whole section, so toggling
 * it back on restores them. Unknown handwritten sub-fields survive.
 * [form] is null when the caller did not send health options at all.
 */
internal fun mergedHealthCheck(existing: Map<String, Any?>?,
                               form: Map<String, Any?>?): Map<String, Any?>? {
    if (form == null) return existing
    fun text(map: Map<String, Any?>?, key: String): String =
        (map?.get(key) as? String)?.trim().orEmpty()
    val managed = setOf("enabled", "url", "interval", "timeout")
    val result = linkedMapOf<String, Any?>()
    existing?.forEach { (key, value) -> if (key !in managed) result[key] = value }
    if (form["enabled"] == true) {
        result["enabled"] = true
        for (key in listOf("url", "interval", "timeout")) {
            text(form, key).takeIf(String::isNotEmpty)?.let { result[key] = it }
        }
        return result
    }
    // Disabled: keep whatever sub-fields exist (handwritten first, then
    // anything typed in the form) but mark the check off explicitly.
    for (key in listOf("url", "interval", "timeout")) {
        val value = text(form, key).ifEmpty { text(existing, key) }
        if (value.isNotEmpty()) result[key] = value
    }
    if (result.isEmpty() && existing == null) return null
    result["enabled"] = false
    return result
}

/**
 * Node subscriptions. New sources are kernel provider references: the profile
 * JSON holds one providers entry and the groups the user checked reference it.
 * Sources created before providers keep the legacy behaviour of merging their
 * nodes into the configuration, so existing profiles are not migrated.
 */
internal class BoxNodeSubscriptions(
    private val beforeApply: suspend () -> Unit = { ProfileContent.requireStableService() },
    private val download: suspend (String) -> String = HTTPClient::getString,
    private val applySelected: suspend (recover: Boolean) -> Unit,
) {
    internal data class Snapshot(
        val profileId: Long, val path: String, val revision: String,
        val sources: List<ProfileNodeSubscription>, val source: ProfileNodeSubscription,
        val importing: Boolean, val groups: List<String> = emptyList(),
        val options: Map<String, Any?> = emptyMap(),
        /** Re-import of a known URL whose stored settings were kept as-is. */
        val preservedExisting: Boolean = false,
        /** Tag of a hand-written entry this import adopts, if any. */
        val existingTag: String? = null,
    )
    internal data class ImportMeta(
        val name: String,
        val url: String,
        val autoUpdate: Boolean,
        val interval: Int,
        val nodesOnly: Boolean,
        val groups: List<String> = emptyList(),
        val options: Map<String, Any?> = emptyMap(),
    )
    internal data class PreparedImport(val meta: ImportMeta, val snapshot: Snapshot?)

    private suspend fun profile(id: Long): Profile = ProfileManager.get(id) ?: error("Profile no longer exists")

    suspend fun list(profileId: Long): List<Map<String, Any>> = ProfileContent.mutex.withLock {
        val profile = profile(profileId)
        val content = File(profile.typed.path).readText()
        val configProviders = configProviders(content)
        val rawProviders = rawProviders(content)
        profile.typed.subscriptions.map { source ->
            val wire = source.toWire().toMutableMap()
            val entry = configProviders.firstOrNull { it.optString("tag") == source.providerTag }
            wire["groups"] = entry?.optJSONArray("groups")?.let { groups ->
                (0 until groups.length()).map { groups.getString(it) }
            } ?: emptyList<String>()
            wire["useAllGroups"] = entry?.optJSONArray("useAllGroups")?.let { groups ->
                (0 until groups.length()).map { groups.getString(it) }
            } ?: emptyList<String>()
            wire["options"] = optionsOf(rawProviders[source.providerTag])
            wire
        }
    }

    /** Providers of a profile from its JSON, merged with runtime state when running. */
    suspend fun providers(profileId: Long): Map<String, Any> {
        Settings.dataStore.initialize()
        return ProfileContent.mutex.withLock {
        val profile = profile(profileId)
        val content = File(profile.typed.path).readText()
        val listed = JSONObject(Libbox.listUIConfigProviders(content))
        val runtime = if (profileId == Settings.selectedProfile) {
            runCatching {
                io.nekohasekai.libbox.CoreIpcClient.executeObject("listProviders")
            }.getOrNull()
        } else null
        val runtimeByTag = runtime?.optJSONArray("providers")?.let { array ->
            (0 until array.length()).map { array.getJSONObject(it) }.associateBy { it.optString("tag") }
        }.orEmpty()
        val rawProviders = rawProviders(content)
        val providers = listed.optJSONArray("providers") ?: JSONArray()
        val entries = (0 until providers.length()).map { index ->
            val entry = providers.getJSONObject(index)
            entry.optString("tag") to entry.optString("url")
        }
        val result = (0 until providers.length()).map { index ->
            val entry = providers.getJSONObject(index)
            val tag = entry.optString("tag")
            val live = runtimeByTag[tag]
            // Identity is the config tag. A stored record may predate
            // providers (empty providerTag) yet belong to this entry by
            // URL, but only when that URL is unambiguous: the same URL
            // under two tags is two independent providers and must not
            // share a record, name, or update state.
            val source = providerSourceForEntry(profile.typed.subscriptions,
                entries, tag, entry.optString("url"))
            mapOf<String, Any>(
                "tag" to tag,
                "type" to entry.optString("type"),
                "url" to entry.optString("url"),
                "path" to (rawProviders[tag]?.optString("path") ?: ""),
                // Display name comes from the tag-matched record only;
                // a URL-matched or unmatched entry shows its config tag,
                // so a same-URL sibling can never rename it.
                "name" to (source?.takeIf { it.providerTag == tag }?.name ?: tag),
                "sourceId" to (source?.id ?: ""),
                "updateInterval" to entry.optString("updateInterval"),
                "healthCheckEnabled" to entry.optBoolean("healthCheckEnabled"),
                "groups" to entry.optJSONArray("groups").strings(),
                "useAllGroups" to entry.optJSONArray("useAllGroups").strings(),
                "nodeCount" to (live?.optInt("nodeCount") ?: -1),
                // Node list for the expandable provider card: live nodes
                // while running; inline providers also know theirs from
                // the config while stopped. Remote/local have no cached
                // list to show until the service fetches them.
                "nodes" to providerNodes(live, rawProviders[tag]),
                "updatedAt" to (live?.optLong("updatedAt")?.takeIf { it > 0 } ?: source?.updatedAt ?: 0L),
                "canUpdate" to (live?.optBoolean("canUpdate")?.takeIf { it }
                    ?: entry.optString("type").let { it == "remote" || it.isEmpty() }),
                "running" to (live != null),
                "autoUpdate" to (source?.autoUpdate ?: providerAutoUpdateEnabled(entry.optString("updateInterval"))),
                "interval" to (source?.interval ?: providerIntervalMinutes(entry.optString("updateInterval"))),
                "options" to optionsOf(rawProviders[tag]),
                "hasSubscriptionInfo" to (live?.optBoolean("hasSubscriptionInfo") ?: false),
                "upload" to (live?.optLong("upload") ?: 0L),
                "download" to (live?.optLong("download") ?: 0L),
                "total" to (live?.optLong("total") ?: 0L),
                "expire" to (live?.optLong("expire") ?: 0L),
            )
        }
        val groups = listed.optJSONArray("groups") ?: JSONArray()
        mapOf(
            "providers" to result,
            "groups" to (0 until groups.length()).map { index ->
                val group = groups.getJSONObject(index)
                mapOf<String, Any>(
                    "tag" to group.optString("tag"),
                    "type" to group.optString("type"),
                    "providers" to group.optJSONArray("providers").strings(),
                    "useAllProviders" to group.optBoolean("useAllProviders"),
                )
            },
        )
        }
    }

    /** Manual refresh of one provider in the running core. */
    suspend fun updateProvider(profileId: Long, tag: String): Boolean {
        Settings.dataStore.initialize()
        require(profileId == Settings.selectedProfile) { "Select this profile to refresh its providers" }
        if (!io.nekohasekai.libbox.CoreIpcClient.isBound) {
            error("Start the service to refresh providers")
        }
        io.nekohasekai.libbox.CoreIpcClient.execute(
            "updateProvider",
            JSONObject().put("tag", tag),
        )
        return true
    }

    private fun providerNodes(live: JSONObject?, raw: JSONObject?): List<Map<String, Any>> {
        val liveNodes = live?.optJSONArray("nodes")
        if (liveNodes != null) {
            return (0 until liveNodes.length()).mapNotNull { liveNodes.optJSONObject(it) }
                .map { mapOf<String, Any>("tag" to it.optString("tag"), "type" to it.optString("type")) }
        }
        if (raw?.optString("type") == "inline") {
            val outbounds = raw.optJSONArray("outbounds") ?: return emptyList()
            val prefix = raw.optString("tag")
            return (0 until outbounds.length()).mapNotNull { outbounds.optJSONObject(it) }
                .map {
                    val name = it.optString("tag")
                    mapOf<String, Any>(
                        "tag" to if (prefix.isEmpty() || name.startsWith("$prefix/")) name else "$prefix/$name",
                        "type" to it.optString("type"),
                    )
                }
        }
        return emptyList()
    }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { optString(it) }

    /** Raw providers entries by tag, for echoing optional fields as written. */
    private fun rawProviders(content: String): Map<String, JSONObject> {
        val providers = runCatching { JSONObject(content).optJSONArray("providers") }.getOrNull()
            ?: return emptyMap()
        return (0 until providers.length()).mapNotNull { providers.optJSONObject(it) }
            .associateBy { it.optString("tag") }
    }

    private fun configProviders(content: String): List<JSONObject> {
        val listed = runCatching { JSONObject(Libbox.listUIConfigProviders(content)) }.getOrNull() ?: return emptyList()
        val providers = listed.optJSONArray("providers") ?: return emptyList()
        return (0 until providers.length()).map { providers.getJSONObject(it) }
    }

    private fun metadata(args: Map<String, Any?>, previous: ProfileNodeSubscription? = null): ProfileNodeSubscription {
        val name = (args["name"] as? String)?.trim().orEmpty()
        val url = BoxProfiles.validateUrl((args["url"] as? String)?.trim().orEmpty())
        val interval = args["interval"] as? Number ?: 360
        require(interval.toDouble() == interval.toInt().toDouble() && interval.toInt() >= 15) { "Invalid subscription interval" }
        val source = ProfileNodeSubscription(subscriptionIdOrNew(previous?.id), name, url,
            args["autoUpdate"] == true, interval.toInt(),
            previous?.updatedAt ?: 0L, previous?.tags.orEmpty(), previous?.skipped ?: 0, previous?.warnings.orEmpty(),
            previous?.mode ?: (args["mode"] as? String) ?: ProfileNodeSubscription.MODE_PROVIDER,
            prefixArg(args) ?: previous?.providerTag.orEmpty())
        return ProfileNodeSubscription.read(listOf(source.toWire())).single()
    }

    private fun groupsArg(args: Map<String, Any?>): List<String> =
        (args["groups"] as? List<*>)?.mapNotNull { (it as? String)?.takeIf(String::isNotBlank) }?.distinct().orEmpty()

    @Suppress("UNCHECKED_CAST")
    private fun optionsArg(args: Map<String, Any?>): Map<String, Any?> =
        (args["options"] as? Map<String, Any?>).orEmpty()

    /** Node-name prefix: the provider tag nodes are imported under. */
    private fun prefixArg(args: Map<String, Any?>): String? {
        val prefix = (optionsArg(args)["prefix"] as? String)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        require(!prefix.contains('/') && prefix.none(Char::isWhitespace)) {
            "Node name prefix must not contain spaces or /"
        }
        return prefix
    }

    private fun Map<String, Any?>.text(key: String): String =
        (this[key] as? String)?.trim().orEmpty()

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.section(key: String): Map<String, Any?> =
        (this[key] as? Map<String, Any?>).orEmpty()

    /** Optional subscription fields echoed back to the edit form. */
    private fun optionsOf(entry: JSONObject?): Map<String, Any?> {
        if (entry == null) return emptyMap()
        // Nested override objects (utls, reality, domain_resolver, ...) must
        // become plain maps/lists; JSONObject cannot cross the Flutter channel.
        fun section(name: String): Map<String, Any?> =
            entry.optJSONObject(name)?.let(::jsonObject) ?: emptyMap()
        val health = entry.optJSONObject("health_check")
        return mapOf(
            "prefix" to entry.optString("tag"),
            "path" to entry.optString("path"),
            "healthCheck" to mapOf(
                "enabled" to (health?.optBoolean("enabled") ?: false),
                "url" to (health?.optString("url") ?: ""),
                "interval" to (health?.optString("interval") ?: ""),
                "timeout" to (health?.optString("timeout") ?: ""),
            ),
            "include" to entry.optString("include"),
            "exclude" to entry.optString("exclude"),
            "userAgent" to entry.optString("user_agent"),
            "httpClient" to when (val client = entry.opt("http_client")) {
                is String -> client
                is JSONObject -> client.optString("tag")
                else -> ""
            },
            "downloadDetour" to entry.optString("download_detour"),
            "overrideDialer" to section("override_dialer"),
            "overrideTls" to section("override_tls"),
            "overrideAnytls" to section("override_anytls"),
            "overrideEndpoint" to section("override_endpoint"),
        )
    }

    suspend fun prepareImport(args: Map<String, Any?>): PreparedImport = ProfileContent.mutex.withLock {
        val nodesOnly = args["nodesOnly"] == true
        val parsed = metadata(args)
        val groups = groupsArg(args)
        val meta = ImportMeta(parsed.name, parsed.url, parsed.autoUpdate, parsed.interval, nodesOnly, groups, optionsArg(args))
        val id = (args["profileId"] as? Number)?.toLong()
        val snapshot = if (id != null) {
            require(id == Settings.selectedProfile) { "Selected profile changed; reload it before saving" }
            val profile = profile(id)
            val content = File(profile.typed.path).readText()
            val revision = ProfileContent.revision(content)
            require(args["profileRevision"] == revision) { "Configuration changed; reload it before saving" }
            // Identity is name/tag, not URL alone: the same URL under a
            // different name imports as a new independent provider.
            val existing = importExistingSource(profile.typed.subscriptions,
                parsed.url, parsed.name, prefixArg(args))
            // Re-importing a known URL must not silently reset its group
            // references or options to the form defaults. The form echoes
            // the stored settings and sends overwriteExisting when the
            // user saw them; without that, keep everything stored.
            val preserve = existing != null && args["overwriteExisting"] != true
            if (preserve && existing!!.isProvider) {
                val entry = configProviders(content).firstOrNull { it.optString("tag") == existing.providerTag }
                Snapshot(id, profile.typed.path, revision, profile.typed.subscriptions,
                    existing, importing = true,
                    groups = entry?.optJSONArray("groups").strings(),
                    options = optionsOf(rawProviders(content)[existing.providerTag]),
                    preservedExisting = true)
            } else if (preserve) {
                // Legacy source: form group/option choices do not apply to
                // it, so they are dropped here and reported as kept, not
                // silently half-applied.
                Snapshot(id, profile.typed.path, revision, profile.typed.subscriptions,
                    existing!!, importing = true, preservedExisting = true)
            } else if (existing == null && rawProviders(content).values.firstOrNull {
                    // Adopt a hand-written entry only when it is the same
                    // provider by tag/name; the same URL under a new name
                    // is a separate provider and gets its own entry.
                    it.optString("type") == "remote" && it.optString("url") == parsed.url &&
                        it.optString("tag") == (prefixArg(args) ?: parsed.name)
                } != null) {
                // A hand-written remote provider already serves this URL
                // under this tag: adopt its entry instead of creating a
                // duplicate provider or failing on its tag. Without
                // overwriteExisting its stored settings are kept, like a
                // known source.
                val entry = rawProviders(content).values.first {
                    it.optString("type") == "remote" && it.optString("url") == parsed.url &&
                        it.optString("tag") == (prefixArg(args) ?: parsed.name)
                }
                val tag = entry.optString("tag")
                val overwrite = args["overwriteExisting"] == true
                val adopted = if (overwrite) metadata(args).copy(providerTag =
                        prefixArg(args) ?: tag)
                    else ProfileNodeSubscription.read(listOf(ProfileNodeSubscription(
                        UUID.randomUUID().toString(), tag, parsed.url,
                        providerAutoUpdateEnabled(entry.optString("update_interval")),
                        providerIntervalMinutes(entry.optString("update_interval")),
                        0L, emptyList(), 0, emptyList(),
                        ProfileNodeSubscription.MODE_PROVIDER, tag).toWire())).single()
                val listed = configProviders(content).firstOrNull { it.optString("tag") == tag }
                Snapshot(id, profile.typed.path, revision, profile.typed.subscriptions,
                    adopted, importing = true,
                    groups = if (overwrite) groups else listed?.optJSONArray("groups").strings(),
                    options = if (overwrite) optionsArg(args) else optionsOf(entry),
                    preservedExisting = !overwrite, existingTag = tag)
            } else {
                Snapshot(id, profile.typed.path, revision, profile.typed.subscriptions,
                    metadata(args, existing), importing = true, groups = groups, options = optionsArg(args))
            }
        } else {
            require(!nodesOnly) { "Missing target profile" }
            null
        }
        PreparedImport(meta, snapshot)
    }

    suspend fun downloadImport(prepared: PreparedImport): String = download(prepared.meta.url)

    suspend fun commitImport(prepared: PreparedImport, content: String, beforeCommit: () -> Unit = {}): Map<String, Any> {
        beforeCommit()
        currentCoroutineContext().ensureActive()
        if (!prepared.meta.nodesOnly) {
            when (val detected = ProfileFormat.classify(content)) {
                is ProfileFormat.Result.Config -> {
                    val profiles = BoxProfiles(beforeApply = beforeApply, download = download, applySelected = applySelected)
                    val createdId = profiles.savePrepared(
                        BoxProfiles.PreparedSave(
                            id = 0L,
                            name = prepared.meta.name,
                            url = prepared.meta.url,
                            interval = prepared.meta.interval,
                            autoUpdate = prepared.meta.autoUpdate,
                            content = detected.content,
                            updatedAt = System.currentTimeMillis(),
                            expectedRevision = null,
                        ),
                        beforeCommit = beforeCommit,
                    )
                    return mapOf("kind" to "profile", "profileId" to createdId, "name" to prepared.meta.name)
                }
                is ProfileFormat.Result.InvalidConfig -> throw detected.error
                ProfileFormat.Result.NotConfig -> Unit
            }
        }
        val snapshot = prepared.snapshot ?: bootstrapSnapshot(prepared, beforeCommit)
        return if (snapshot.source.isProvider) commitProvider(snapshot, content, beforeCommit)
        else commit(snapshot, content, beforeCommit)
    }

    /**
     * Importing nodes with no profile at all (for example after deleting
     * every profile, including the default) creates a plain local profile
     * from the template to hold the provider and selects it. No group is
     * bound by default, matching the form's unchecked default.
     */
    private suspend fun bootstrapSnapshot(prepared: PreparedImport, beforeCommit: () -> Unit): Snapshot {
        check(Settings.selectedProfile == -1L) { "Select a profile first" }
        val profiles = BoxProfiles(beforeApply = beforeApply, download = download, applySelected = applySelected)
        val createdId = profiles.savePrepared(
            BoxProfiles.PreparedSave(
                id = 0L, name = "默认配置", url = "", interval = 360, autoUpdate = false,
                content = BoxProfiles.RUST_TEST_SEED_CONFIG, updatedAt = null, expectedRevision = null,
            ),
            beforeCommit = beforeCommit,
        )
        val profile = profile(createdId)
        val content = File(profile.typed.path).readText()
        val groups = prepared.meta.groups
        val meta = prepared.meta
        val source = ProfileNodeSubscription.read(listOf(ProfileNodeSubscription(
            UUID.randomUUID().toString(), meta.name, meta.url, meta.autoUpdate, meta.interval,
            0L, emptyList(), 0, emptyList(), ProfileNodeSubscription.MODE_PROVIDER,
            meta.options.text("prefix"),
        ).toWire())).single()
        return Snapshot(createdId, profile.typed.path, ProfileContent.revision(content),
            profile.typed.subscriptions, source, importing = true, groups = groups, options = meta.options)
    }

    suspend fun importSubscription(args: Map<String, Any?>): Map<String, Any> {
        val prepared = prepareImport(args)
        return commitImport(prepared, downloadImport(prepared))
    }

    suspend fun prepareUpdate(profileId: Long, id: String): Snapshot = ProfileContent.mutex.withLock {
        val profile = profile(profileId)
        val source = profile.typed.subscriptions.firstOrNull { it.id == id } ?: error("Subscription no longer exists")
        Snapshot(profileId, profile.typed.path, ProfileContent.revision(File(profile.typed.path).readText()),
            profile.typed.subscriptions, source, importing = false)
    }

    suspend fun downloadUpdate(snapshot: Snapshot): String = download(snapshot.source.url)

    suspend fun commitUpdate(snapshot: Snapshot, content: String, beforeCommit: () -> Unit = {}): Map<String, Any> =
        if (snapshot.source.isProvider) refreshProvider(snapshot, content, beforeCommit)
        else commit(snapshot, content, beforeCommit)

    suspend fun update(profileId: Long, id: String): Map<String, Any> {
        val snapshot = prepareUpdate(profileId, id)
        return commitUpdate(snapshot, downloadUpdate(snapshot))
    }

    private suspend fun currentLocked(snapshot: Snapshot): Profile {
        if (snapshot.importing) require(snapshot.profileId == Settings.selectedProfile) { "Selected profile changed; reload it before saving" }
        val profile = profile(snapshot.profileId)
        require(profile.typed.path == snapshot.path && profile.typed.subscriptions == snapshot.sources &&
            ProfileContent.revision(File(snapshot.path).readText()) == snapshot.revision) {
            "Profile changed during download; refresh and retry"
        }
        return profile
    }

    /**
     * One providers entry from the subscription form. Every field beyond
     * type/tag/url is optional: blank values are omitted so the core
     * defaults apply, and clearing a field removes it on save.
     */
    private fun providerEntry(source: ProfileNodeSubscription, tag: String,
                              options: Map<String, Any?> = emptyMap(),
                              type: String = "remote", path: String = ""): String {
        val entry = JSONObject()
        entry.put("type", type)
        entry.put("tag", tag)
        if (type == "local") {
            require(path.isNotBlank()) { "Local provider path is required" }
            entry.put("path", path.trim())
        } else {
            entry.put("url", source.url)
            if (source.autoUpdate) {
                // The core clamps provider update intervals to at least one hour.
                entry.put("update_interval", "${maxOf(source.interval, 60)}m")
            } else {
                // Omitting update_interval would mean the core 24h default,
                // so "off" is written explicitly. See the constant.
                entry.put("update_interval", PROVIDER_AUTO_UPDATE_DISABLED)
            }
            options.text("include").takeIf(String::isNotEmpty)?.let { entry.put("include", it) }
            options.text("exclude").takeIf(String::isNotEmpty)?.let { entry.put("exclude", it) }
            val userAgent = options.text("userAgent")
            val httpClient = options.text("httpClient")
            val downloadDetour = options.text("downloadDetour")
            require(httpClient.isEmpty() || downloadDetour.isEmpty()) {
                "Download proxy: use either http_client or detour, not both"
            }
            require(httpClient.isEmpty() || userAgent.isEmpty()) {
                "User-Agent cannot be combined with http_client; set it in the HTTP client headers"
            }
            userAgent.takeIf(String::isNotEmpty)?.let { entry.put("user_agent", it) }
            httpClient.takeIf(String::isNotEmpty)?.let { entry.put("http_client", it) }
            downloadDetour.takeIf(String::isNotEmpty)?.let { entry.put("download_detour", it) }
        }
        // Blank health sub-fields stay unwritten (core defaults apply);
        // merging with a handwritten section happens in mergeProviderEntry.
        val formHealth = if (options.containsKey("healthCheck")) options.section("healthCheck") else null
        mergedHealthCheck(null, formHealth)?.let { entry.put("health_check", JSONObject(it)) }
        overrideEntry(options.section("overrideDialer"))?.let { entry.put("override_dialer", it) }
        overrideEntry(options.section("overrideTls"))?.let { entry.put("override_tls", it) }
        overrideEntry(options.section("overrideAnytls"))?.let { entry.put("override_anytls", it) }
        overrideEntry(options.section("overrideEndpoint"))?.let { entry.put("override_endpoint", it) }
        return entry.toString()
    }

    /** Override sections keep only fields the user actually set. */
    private fun overrideEntry(values: Map<String, Any?>): JSONObject? {
        val entry = JSONObject()
        for ((key, value) in values) {
            when (value) {
                is String -> value.trim().takeIf(String::isNotEmpty)?.let { entry.put(key, it) }
                is Boolean -> entry.put(key, value)
                is Number -> entry.put(key, value)
                is List<*> -> value.mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }
                    .takeIf(List<String>::isNotEmpty)?.let { entry.put(key, JSONArray(it)) }
            }
        }
        return entry.takeIf { it.length() > 0 }
    }

    // Override sub-fields the subscription form manages. Anything else in an
    // existing section (utls, reality, domain_resolver, ...) is preserved.
    private val formManagedOverrideKeys = mapOf(
        "override_dialer" to setOf("detour", "bind_interface", "connect_timeout", "tcp_keep_alive",
            "network_type", "fallback_network_type", "tcp_fast_open", "udp_gso",
            "disable_tcp_keep_alive", "reuse_addr"),
        "override_tls" to setOf("server_name", "certificate_server_name", "certificate_pin_sha256",
            "alpn", "insecure", "disable_sni", "kernel_tx", "kernel_rx"),
        "override_anytls" to setOf("client_metadata", "disable_reuse"),
        "override_endpoint" to setOf("on_demand"),
    )

    /**
     * Merge a form-built entry over the existing one: fields the form does
     * not manage survive the edit, including path/initial_path (also across
     * a prefix rename), unmanaged override sub-fields, and an object-form
     * http_client whose tag the form left unchanged.
     */
    private fun mergeProviderEntry(existing: JSONObject?, built: String,
                                   options: Map<String, Any?> = emptyMap()): String {
        if (existing == null) return built
        val entry = JSONObject(built)
        for (key in listOf("path", "initial_path")) {
            if (!entry.has(key) && existing.has(key)) entry.put(key, existing.get(key))
        }
        // health_check is a managed key for the core apply step, so the
        // merged section must be decided here: disabled keeps handwritten
        // sub-fields, enabled-blank does not resurrect cleared values.
        val formHealth = if (options.containsKey("healthCheck")) options.section("healthCheck") else null
        val mergedHealth = mergedHealthCheck(
            existing.optJSONObject("health_check")?.let(::jsonObject), formHealth)
        if (mergedHealth == null) entry.remove("health_check")
        else entry.put("health_check", JSONObject(mergedHealth))
        val existingClient = existing.optJSONObject("http_client")
        if (existingClient != null && entry.optString("http_client") == existingClient.optString("tag")) {
            entry.put("http_client", existingClient)
        }
        for ((section, managed) in formManagedOverrideKeys) {
            val old = existing.optJSONObject(section) ?: continue
            val merged = JSONObject()
            for (key in old.keys()) {
                if (key !in managed) merged.put(key, old.get(key))
            }
            entry.optJSONObject(section)?.let { fresh ->
                for (key in fresh.keys()) merged.put(key, fresh.get(key))
            }
            if (merged.length() > 0) entry.put(section, merged) else entry.remove(section)
        }
        return entry.toString()
    }

    private fun uniqueProviderTag(source: ProfileNodeSubscription, content: String, sources: List<ProfileNodeSubscription>,
                                  explicit: Boolean = false, ownTag: String? = null): String {
        // The entry being edited (managed or hand-written) never counts
        // as taken by itself; a brand-new import passes no ownTag, so a
        // prefix colliding with an existing provider still errors.
        val own = ownTag ?: sources.firstOrNull { it.id == source.id && source.id.isNotEmpty() }?.providerTag
        val taken = configProviders(content).map { it.optString("tag") }.toSet() +
            sources.filter { it.isProvider && it.id != source.id }.map { it.providerTag }
        return chooseProviderTag(source.providerTag, source.name, taken, own, explicit)
    }

    /** Write the providers entry and the checked group references; nodes stay in the core. */
    private suspend fun commitProvider(snapshot: Snapshot, incoming: String, beforeCommit: () -> Unit): Map<String, Any> =
        ProfileContent.mutex.withLock {
            beforeCommit()
            currentCoroutineContext().ensureActive()
            require(incoming.isNotBlank()) { "Subscription content is empty" }
            val profile = currentLocked(snapshot)
            val content = File(snapshot.path).readText()
            val previous = snapshot.sources.firstOrNull { it.id == snapshot.source.id }
            val oldTag = previous?.providerTag?.takeIf(String::isNotEmpty) ?: snapshot.existingTag
            val tag = uniqueProviderTag(snapshot.source, content, snapshot.sources,
                explicit = snapshot.options.text("prefix").isNotEmpty(),
                ownTag = oldTag)
            // A prefix rename on re-import must not leave the old entry
            // behind as an orphan provider.
            val base = if (!oldTag.isNullOrEmpty() && tag != oldTag)
                Libbox.removeUIProviderSubscription(content, oldTag) else content
            val updated = Libbox.applyUIProviderSubscription(base,
                mergeProviderEntry(rawProviders(content)[oldTag ?: snapshot.source.providerTag],
                    providerEntry(snapshot.source, tag, snapshot.options), snapshot.options),
                JSONArray(snapshot.groups).toString())
            val source = snapshot.source.copy(updatedAt = System.currentTimeMillis(), tags = emptyList(),
                skipped = 0, warnings = emptyList(),
                mode = ProfileNodeSubscription.MODE_PROVIDER, providerTag = tag)
            val sources = if (snapshot.sources.any { it.id == source.id }) snapshot.sources.map { if (it.id == source.id) source else it }
                else snapshot.sources + source
            ProfileNodeSubscription.read(sources.map { it.toWire() })
            ProfileContent.replaceLocked(profile, updated, expectedRevision = snapshot.revision, subscriptions = sources,
                beforeCommit = beforeCommit, beforeSave = beforeApply, applySelected = applySelected)
            mapOf("kind" to "provider", "added" to 0, "skipped" to 0,
                "warnings" to emptyList<Map<String, Any>>(), "source" to source.toWire(), "groups" to snapshot.groups,
                "preservedExisting" to snapshot.preservedExisting)
        }

    /** Refresh a provider source: the running core refetches; stopped, the download only validates. */
    private suspend fun refreshProvider(snapshot: Snapshot, incoming: String, beforeCommit: () -> Unit): Map<String, Any> {
        require(incoming.isNotBlank()) { "Subscription content is empty" }
        if (snapshot.profileId == Settings.selectedProfile) {
            runCatching {
                io.nekohasekai.libbox.CoreIpcClient.execute(
                    "updateProvider",
                    JSONObject().put("tag", snapshot.source.providerTag),
                )
            }.onFailure {
                val message = it.message ?: ""
                if (!message.contains("not running") && !message.contains("not started")) throw it
            }
        }
        return ProfileContent.mutex.withLock {
            beforeCommit()
            currentCoroutineContext().ensureActive()
            val profile = currentLocked(snapshot)
            val source = snapshot.source.copy(updatedAt = System.currentTimeMillis())
            val sources = snapshot.sources.map { if (it.id == source.id) source else it }
            ProfileContent.replaceLocked(profile, File(snapshot.path).readText(),
                expectedRevision = snapshot.revision, subscriptions = sources,
                beforeCommit = beforeCommit, beforeSave = beforeApply, applySelected = applySelected)
            mapOf("kind" to "provider", "added" to 0, "skipped" to 0,
                "warnings" to emptyList<Map<String, Any>>(), "source" to source.toWire())
        }
    }

    private suspend fun commit(snapshot: Snapshot, incoming: String, beforeCommit: () -> Unit): Map<String, Any> = ProfileContent.mutex.withLock {
        beforeCommit()
        currentCoroutineContext().ensureActive()
        val profile = currentLocked(snapshot)
        val content = File(snapshot.path).readText()
        val update = Libbox.applyUISubscriptionNodes(content, incoming, JSONArray(snapshot.source.tags).toString(),
            ProfileDefaultTemplate.usesAutoGroup(profile, content))
        val tags = JSONArray(update.tags)
        val source = snapshot.source.copy(updatedAt = System.currentTimeMillis(), tags = (0 until tags.length()).map { tags.getString(it) },
            skipped = update.skipped, warnings = ProfileNodeSubscriptionWarning.decode(update.warnings))
        val sources = if (snapshot.sources.any { it.id == source.id }) snapshot.sources.map { if (it.id == source.id) source else it }
            else snapshot.sources + source
        ProfileNodeSubscription.read(sources.map { it.toWire() })
        ProfileContent.replaceLocked(profile, update.config, expectedRevision = snapshot.revision, subscriptions = sources,
            beforeCommit = beforeCommit, beforeSave = beforeApply, applySelected = applySelected)
        mapOf("kind" to "subscription", "added" to update.added, "skipped" to source.skipped, "warnings" to source.warnings.map { it.toWire() }, "source" to source.toWire(),
            "preservedExisting" to snapshot.preservedExisting)
    }

    suspend fun save(args: Map<String, Any?>, beforeCommit: () -> Unit = {}) = ProfileContent.mutex.withLock {
        beforeCommit()
        val profileId = (args["profileId"] as? Number)?.toLong() ?: error("Missing target profile")
        val id = (args["id"] as? String)?.takeIf(String::isNotEmpty)
        // A hand-written provider has no subscription record; it is edited
        // by tag straight from the profile JSON.
        val manualTag = (args["providerTag"] as? String)?.takeIf(String::isNotEmpty)
        val profile = profile(profileId)
        val sources = profile.typed.subscriptions
        val content = File(profile.typed.path).readText()
        (args["revision"] as? String)?.let { expectedRevision ->
            require(expectedRevision == ProfileContent.revision(content)) {
                "Configuration changed; reload it before saving"
            }
        }
        // The form sends the provider tag alongside the record id when
        // both are known; the tag identifies the config entry even when
        // the stored record's providerTag is empty or stale.
        val manualEntry = if (manualTag != null)
            rawProviders(content)[manualTag] ?: error("Provider no longer exists") else null
        val manualType = manualEntry?.optString("type")?.takeIf(String::isNotEmpty) ?: "remote"
        val requestedType = (args["type"] as? String)?.takeIf(String::isNotEmpty)
        require(manualEntry == null || requestedType == null || requestedType == manualType) {
            "Provider type changed; reload it before saving"
        }
        val idSource = id?.let { wanted ->
            sources.firstOrNull { it.id == wanted } ?: error("Subscription no longer exists")
        }
        // A record id whose providerTag names a different entry is not
        // this provider's record (same-URL providers once shared one);
        // ignore it and edit by tag so siblings stay independent.
        val effectiveId = idSource?.takeUnless {
            manualEntry != null && it.providerTag.isNotEmpty() && it.providerTag != manualTag
        }?.id
        val source = when {
            effectiveId != null -> idSource!!
            manualEntry != null -> ProfileNodeSubscription("", manualEntry.optString("tag"),
                manualEntry.optString("url"),
                providerAutoUpdateEnabled(manualEntry.optString("update_interval")),
                providerIntervalMinutes(manualEntry.optString("update_interval")),
                0L, emptyList(), 0, emptyList(), ProfileNodeSubscription.MODE_PROVIDER, manualTag!!)
            else -> error("Missing subscription ID")
        }
        val existingTag = manualTag ?: source.providerTag
        val groups = if (args.containsKey("groups")) groupsArg(args) else
            configProviders(content).firstOrNull { it.optString("tag") == existingTag }
                ?.optJSONArray("groups").strings()
        if (manualType == "inline") {
            // Inline providers are read-only in the form: the entry is
            // written back verbatim and only group references change, so
            // it can never be converted into a remote subscription.
            val applied = Libbox.applyUIProviderSubscription(content,
                manualEntry.toString(), JSONArray(groups).toString())
            ProfileContent.replaceLocked(profile, applied, subscriptions = sources,
                beforeCommit = beforeCommit, beforeSave = beforeApply, applySelected = applySelected)
            return@withLock true
        }
        val options = if (args.containsKey("options")) optionsArg(args)
            else optionsOf(rawProviders(content)[existingTag])
        val editedRaw = if (manualType == "local") {
            val name = (args["name"] as? String)?.trim().orEmpty().ifEmpty { existingTag }
            source.copy(name = name, providerTag = prefixArg(args) ?: existingTag)
        } else metadata(args, source)
        // Editing a config provider entry always writes the provider
        // entry, even when the stored record predates providers (legacy
        // mode / empty providerTag); adopt it as a provider record.
        val edited = if (manualEntry != null) editedRaw.copy(
            mode = ProfileNodeSubscription.MODE_PROVIDER,
            providerTag = editedRaw.providerTag.ifEmpty { existingTag }) else editedRaw
        // A hand-written provider may already have a stored record (same
        // tag, or same URL when unambiguous); it is this provider's own
        // record and gets adopted below. The same URL under another tag
        // is an independent provider, never a duplicate: identity is
        // the tag, and tag collisions are rejected by uniqueProviderTag.
        val ownSource = if (effectiveId == null && manualEntry != null)
            providerEditOwnSource(sources, manualTag, manualEntry.optString("url"), edited.url,
                sameUrlProviderCount = rawProviders(content).values.count {
                    it.optString("url") == manualEntry.optString("url")
                })
            else null
        val saved = if (edited.isProvider) {
            val tag = uniqueProviderTag(edited, content, sources,
                explicit = options.text("prefix").isNotEmpty(), ownTag = existingTag)
            val renamed = if (tag != existingTag && existingTag.isNotEmpty())
                Libbox.removeUIProviderSubscription(content, existingTag) else content
            val path = (args["path"] as? String)?.trim()?.takeIf(String::isNotEmpty)
                ?: options.text("path").takeIf(String::isNotEmpty)
                ?: manualEntry?.optString("path").orEmpty()
            val applied = Libbox.applyUIProviderSubscription(renamed,
                mergeProviderEntry(rawProviders(content)[existingTag],
                    providerEntry(edited, tag, options, type = manualType, path = path), options),
                JSONArray(groups).toString())
            edited.copy(providerTag = tag) to applied
        } else edited to content
        ProfileContent.replaceLocked(profile, saved.second,
            subscriptions = when {
                // Adopt the provider's own stored record so later edits
                // find it by id and no duplicate record is created.
                ownSource != null -> sources.map {
                    if (it.id == ownSource.id) saved.first.copy(
                        id = ownSource.id, updatedAt = ownSource.updatedAt,
                        mode = ProfileNodeSubscription.MODE_PROVIDER) else it
                }
                effectiveId == null -> sources
                else -> sources.map { if (it.id == effectiveId) saved.first else it }
            },
            beforeCommit = beforeCommit, beforeSave = beforeApply, applySelected = applySelected)
        true
    }

    /** Removing a hand-written provider drops its entry and group references. */
    suspend fun deleteProvider(
        profileId: Long,
        tag: String,
        beforeCommit: () -> Unit = {},
        expectedRevision: String? = null,
    ) = ProfileContent.mutex.withLock {
        beforeCommit()
        val profile = profile(profileId)
        val previous = File(profile.typed.path).readText()
        expectedRevision?.let {
            require(it == ProfileContent.revision(previous)) { "Configuration changed; reload it before deleting" }
        }
        val content = Libbox.removeUIProviderSubscription(previous, tag)
        ProfileContent.replaceLocked(profile, content, subscriptions = profile.typed.subscriptions,
            beforeCommit = beforeCommit, beforeSave = beforeApply, applySelected = applySelected)
        true
    }

    /** Removing a provider source drops its entry and group references; legacy nodes stay. */
    suspend fun delete(
        profileId: Long,
        id: String,
        beforeCommit: () -> Unit = {},
        expectedRevision: String? = null,
    ) = ProfileContent.mutex.withLock {
        beforeCommit()
        val profile = profile(profileId)
        val sources = profile.typed.subscriptions
        val source = sources.firstOrNull { it.id == id } ?: error("Subscription no longer exists")
        val previous = File(profile.typed.path).readText()
        expectedRevision?.let {
            require(it == ProfileContent.revision(previous)) { "Configuration changed; reload it before deleting" }
        }
        val content = if (source.isProvider) {
            Libbox.removeUIProviderSubscription(previous, source.providerTag)
        } else {
            Libbox.retainUISubscriptionNodes(previous, JSONArray(source.tags).toString()).value
        }
        ProfileContent.replaceLocked(profile, content, subscriptions = sources.filterNot { it.id == id },
            beforeCommit = beforeCommit, beforeSave = beforeApply, applySelected = applySelected)
        true
    }
}

/** JSONObject to plain map (moved from the removed BoxWire dead code). */
internal fun jsonObject(value: org.json.JSONObject): Map<String, Any?> =
    value.keys().asSequence().associateWith { jsonValue(value.get(it)) }

private fun jsonValue(value: Any?): Any? = when (value) {
    org.json.JSONObject.NULL -> null
    is org.json.JSONObject -> jsonObject(value)
    is org.json.JSONArray -> (0 until value.length()).map { jsonValue(value.get(it)) }
    else -> value
}
