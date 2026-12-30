package io.nekohasekai.sfa.flutter

import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.Profile
import io.nekohasekai.sfa.database.ProfileChange
import io.nekohasekai.sfa.database.ProfileContent
import io.nekohasekai.sfa.database.ProfileDefaultTemplate
import io.nekohasekai.sfa.database.ProfileFormat
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.ProfileNodeSubscription
import io.nekohasekai.sfa.database.ProfileSubscription
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.database.TypedProfile
import io.nekohasekai.sfa.utils.CommandTarget
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.Date
import java.util.UUID

internal class BoxProfiles(
    private val beforeApply: suspend () -> Unit = { ProfileContent.requireStableService() },
    private val download: suspend (String) -> String = HTTPClient::getString,
    private val applySelected: suspend (recover: Boolean) -> Unit,
) {
    private val mutex = ProfileContent.mutex

    suspend fun get(id: Long): Profile = ProfileManager.get(id) ?: error("Profile no longer exists")

    /**
     * A real local profile stays available even when subscriptions already exist.
     * Returns -1 without creating anything once the user has deleted the
     * default profile; the deletion is remembered in Settings.
     */
    suspend fun ensureDefault(): Long {
        Settings.dataStore.initialize()
        mutex.withLock {
            ProfileManager.list().firstOrNull { it.typed.isDefault }?.also { profile ->
                if (profile.name == "Default profile") {
                    profile.name = "默认配置"
                    check(ProfileManager.update(profile) == 1) { "Profile no longer exists" }
                }
            }?.id?.let { return it }
            if (Settings.defaultProfileDeleted) return -1L
        }
        return savePrepared(PreparedSave(
            id = 0L, name = "默认配置", url = "", interval = 360, autoUpdate = false,
            content = RUST_TEST_SEED_CONFIG, updatedAt = null, expectedRevision = null, isDefault = true,
        ))
    }

    suspend fun list(): List<Map<String, Any>> {
        ensureDefault()
        return ProfileManager.list().map { it.toWire() }
    }

    /**
     * Side-effect-free projection for read-only UI clients.
     *
     * Unlike list(), this deliberately does not call ensureDefault(): opening
     * a dashboard must never create/rename a profile or repair selection.
     * initialize() only loads the existing preference cache from Room.
     */
    suspend fun snapshot(): ProfileSnapshot {
        Settings.dataStore.initialize()
        val selectedId = Settings.selectedProfile
        return buildProfileSnapshot(ProfileManager.list(), selectedId)
    }

    suspend fun read(id: Long): String = mutex.withLock { File(get(id).typed.path).readText() }

    suspend fun config(id: Long): Map<String, Any?> = mutex.withLock { configLocked(id) }

    suspend fun overview(id: Long): Map<String, Any?> = mutex.withLock {
        val content = File(get(id).typed.path).readText()
        val root = JSONObject(Libbox.stripJsonComments(content))
        ProfileOverview.from(root, revision(content), statsFromRoot(root))
    }

    private fun statsFromRoot(root: JSONObject): Map<String, Any> {
        val outbounds = root.optJSONArray("outbounds")
        var groupCount = 0
        for (index in 0 until (outbounds?.length() ?: 0)) {
            if (outbounds?.optJSONObject(index)?.optString("type") in setOf("selector", "urltest", "loadbalance")) groupCount++
        }
        val route = root.optJSONObject("route")
        return mapOf(
            "groups" to groupCount, "outbounds" to (outbounds?.length() ?: 0),
            "rules" to (route?.optJSONArray("rules")?.length() ?: 0),
            "ruleSets" to (route?.optJSONArray("rule_set")?.length() ?: 0),
            "dnsServers" to (root.optJSONObject("dns")?.optJSONArray("servers")?.length() ?: 0),
            "endpoints" to (root.optJSONArray("endpoints")?.length() ?: 0),
            "logLevel" to (root.optJSONObject("log")?.optString("level")?.ifEmpty { "info" } ?: "info"),
            "providers" to (root.optJSONArray("providers")?.length() ?: 0),
            "inbounds" to (root.optJSONArray("inbounds")?.length() ?: 0),
            "dnsRules" to (root.optJSONObject("dns")?.optJSONArray("rules")?.length() ?: 0),
        )
    }

    private suspend fun configLocked(id: Long): Map<String, Any?> {
        val content = File(get(id).typed.path).readText()
        // Rust test package: formatConfig is a JSON reformat only and
        // can fail on JSONC; fall back to the raw content for display
        // instead of failing to open the profile.
        val formatted = runCatching { Libbox.formatConfig(content).value }.getOrDefault(content)
        val root = runCatching { JSONObject(formatted) }.getOrDefault(JSONObject())
        return mapOf("content" to content, "formatted" to formatted, "revision" to revision(content), "stats" to statsFromRoot(root))
    }

    suspend fun stats(id: Long): Any? = mutex.withLock {
        val file = File(get(id).typed.path)
        if (file.length() > 64L * 1024 * 1024) return@withLock null
        runCatching { statsFromRoot(JSONObject(file.readText())) }.getOrNull()
    }

    suspend fun <T> withRevision(id: Long, expectedRevision: String, use: (String) -> T): T = mutex.withLock {
        val content = File(get(id).typed.path).readText()
        require(revision(content) == expectedRevision) { "Configuration changed; reload it before saving" }
        use(content)
    }

    suspend fun writeContent(id: Long, content: String, expectedRevision: String): Map<String, Any?> = mutex.withLock {
        writeContentLocked(id, content, expectedRevision, normalizeTemplateAuto = true)
    }

    /**
     * Applies only explicitly changed General-page fields to the existing
     * JSON document. Parsing and merging stay native so Dart never
     * round-trips unrelated numeric values or unknown configuration fields.
     */
    suspend fun saveGeneralOptions(
        id: Long,
        expectedRevision: String,
        fields: Map<String, Any?>,
    ): Map<String, Any?> = mutex.withLock {
        val profile = get(id)
        val file = File(profile.typed.path)
        val previous = file.readText()
        require(revision(previous) == expectedRevision) {
            "Configuration changed; reload it before saving"
        }
        val root = JSONObject(previous)
        val allowed = setOf(
            "log.level", "log.timestamp", "log.disabled", "log.output",
            "dns.final", "dns.strategy", "dns.disable_cache", "dns.disable_expire",
            "dns.independent_cache", "dns.reverse_mapping", "dns.client_subnet",
            "route.final", "route.auto_detect_interface",
            "route.default_domain_resolver", "route.default_interface",
            "route.override_android_vpn",
            "experimental.clash_api.default_mode",
            "experimental.clash_api.external_controller",
            "experimental.clash_api.external_ui", "experimental.clash_api.secret",
            "experimental.v2ray_api.listen",
            "experimental.cache_file.enabled", "experimental.cache_file.path",
            "experimental.cache_file.cache_id",
            "experimental.cache_file.store_fakeip", "experimental.cache_file.store_rdrc",
        )
        fields.forEach { (path, value) ->
            require(path in allowed) { "Unsupported General field: $path" }
            when (value) {
                is Boolean -> {
                    if (value) putGeneralPath(root, path, true)
                    else {
                        val existed = getGeneralPath(root, path) != null
                        val parentPath = path.substringBeforeLast(".", "")
                        val parent = parentPath.takeIf { it.isNotEmpty() }
                            ?.let { getGeneralPath(root, it) as? JSONObject }
                        if (existed || (parent != null && parent.length() > 0)) {
                            putGeneralPath(root, path, false)
                        } else removeGeneralPath(root, path)
                    }
                }
                is String -> {
                    if (value.isBlank()) removeGeneralPath(root, path)
                    else putGeneralPath(root, path, value)
                }
                else -> error("Invalid value for General field: $path")
            }
        }
        val mode = (getGeneralPath(root, "experimental.clash_api.default_mode") as? String).orEmpty()
        if (mode.isNotEmpty() && mode != "Rule") {
            require(containsGeneralClashMode(root.optJSONObject("route")?.optJSONArray("rules"), mode)) {
                "配置没有 clash_mode=$mode 规则，默认模式不会生效"
            }
        }
        writeContentLocked(id, root.toString(), expectedRevision, normalizeTemplateAuto = true)
    }


    suspend fun saveDnsOptions(id: Long, expectedRevision: String, fields: Map<String, Any?>): Map<String, Any?> = mutex.withLock {
        val file = File(get(id).typed.path)
        val previous = file.readText()
        require(revision(previous) == expectedRevision) { "Configuration changed; reload it before saving" }
        val root = JSONObject(previous)
        val allowed = setOf("dns.final", "dns.strategy", "dns.disable_cache", "dns.disable_expire",
            "dns.independent_cache", "dns.reverse_mapping", "dns.client_subnet")
        fields.forEach { (path, value) ->
            require(path in allowed) { "Unsupported DNS option: $path" }
            when (value) {
                is Boolean -> if (value) putGeneralPath(root, path, true) else {
                    val parent = getGeneralPath(root, "dns") as? JSONObject
                    if (getGeneralPath(root, path) != null || (parent != null && parent.length() > 0)) putGeneralPath(root, path, false)
                    else removeGeneralPath(root, path)
                }
                is String -> if (value.isBlank()) removeGeneralPath(root, path) else putGeneralPath(root, path, value)
                else -> error("Invalid DNS option value: $path")
            }
        }
        writeContentLocked(id, root.toString(), expectedRevision, normalizeTemplateAuto = true)
    }

    suspend fun saveDnsServer(
        id: Long, expectedRevision: String, filteredIndex: Int?, type: String, fields: Map<String, Any?>,
    ): Map<String, Any?> = mutex.withLock {
        require(type in setOf("local", "hosts", "udp", "tcp", "tls", "https", "quic", "h3",
            "dhcp", "mdns", "fakeip", "group",
            "tailscale", "ikev2", "openconnect", "openvpn", "sstp", "resolved")) {
            "Unsupported DNS server type"
        }
        val allowed = setOf("tag", "server", "server_port", "path", "tls.server_name", "tls.insecure",
            "detour", "domain_resolver", "interface", "prefer_go", "neighbor_domain",
            "inet4_range", "inet6_range", "predefined", "servers", "endpoint", "service",
            "accept_default_resolvers", "accept_search_domain")
        fields.forEach { (path, value) ->
            require(path in allowed) { "Unsupported DNS server field: $path" }
            require(value == null || value is String || value is Boolean || value is List<*>) {
                "Invalid DNS server field: $path"
            }
            if (path == "server_port" && value is String && value.isNotBlank()) {
                require(value.toLongOrNull()?.let { it in 1L..65535L } == true) { "DNS server port must be between 1 and 65535" }
            }
        }
        val tag = (fields["tag"] as? String).orEmpty().trim()
        require(tag.isNotEmpty()) { "DNS server name is required" }
        val file = File(get(id).typed.path)
        val previous = file.readText()
        require(revision(previous) == expectedRevision) { "Configuration changed; reload it before saving" }
        val root = JSONObject(previous)
        val dns = root.optJSONObject("dns") ?: JSONObject().also { root.put("dns", it) }
        val servers = dns.optJSONArray("servers") ?: JSONArray().also { dns.put("servers", it) }
        val rawIndex = if (filteredIndex == null) null else {
            require(filteredIndex >= 0) { "DNS server index is invalid" }
            var visible = -1
            (0 until servers.length()).firstOrNull { raw ->
                if (servers.optJSONObject(raw) != null) visible++
                visible == filteredIndex
            } ?: throw IllegalStateException("DNS server list changed; reload and retry")
        }
        val server = rawIndex?.let { servers.optJSONObject(it)?.let { obj -> JSONObject(obj.toString()) } } ?: JSONObject()
        server.put("type", type)
        fields.forEach { (path, value) ->
            if (path == "tag") server.put("tag", tag)
            else when (value) {
                null -> removeGeneralPath(server, path)
                is String -> if (value.isBlank()) removeGeneralPath(server, path) else if (path == "server_port") {
                    putGeneralPath(server, path, value.toLong())
                } else if (path == "domain_resolver" && value.trimStart().startsWith("{")) {
                    putGeneralPath(server, path, JSONObject(value))
                } else if (path == "predefined") {
                    putGeneralPath(server, path, JSONObject(value))
                } else putGeneralPath(server, path, value)
                is Boolean -> putGeneralPath(server, path, value)
                is List<*> -> if (value.isEmpty()) removeGeneralPath(server, path)
                    else putGeneralPath(server, path, JSONArray(value))
            }
        }
        // Strip known DNS-server keys the (possibly switched) type
        // does not have, so e.g. a group never keeps server/tls.
        val typeKeys = when (type) {
            "udp", "tcp" -> setOf("server", "server_port", "detour", "domain_resolver")
            "tls", "quic" -> setOf("server", "server_port", "tls", "detour", "domain_resolver")
            "https", "h3" -> setOf("server", "server_port", "path", "method", "headers", "tls", "detour", "domain_resolver")
            "local" -> setOf("detour", "domain_resolver", "prefer_go", "neighbor_domain")
            "dhcp", "mdns" -> setOf("interface", "detour", "domain_resolver", "prefer_go", "neighbor_domain")
            "hosts" -> setOf("path", "predefined")
            "fakeip" -> setOf("inet4_range", "inet6_range")
            "group" -> setOf("servers")
            "resolved" -> setOf("service", "accept_default_resolvers")
            else -> setOf("endpoint", "accept_default_resolvers", "accept_search_domain")
        }
        listOf("server", "server_port", "path", "method", "headers", "tls", "detour",
            "domain_resolver", "interface", "prefer_go", "neighbor_domain",
            "inet4_range", "inet6_range", "predefined", "servers", "endpoint",
            "service", "accept_default_resolvers", "accept_search_domain",
            "strategy", "client_subnet")
            .filter { it !in typeKeys }.forEach { server.remove(it) }
        if (rawIndex == null) servers.put(server) else servers.put(rawIndex, server)
        writeContentLocked(id, root.toString(), expectedRevision, normalizeTemplateAuto = true)
    }

    suspend fun deleteDnsServer(id: Long, expectedRevision: String, filteredIndex: Int): Map<String, Any?> = mutex.withLock {
        val file = File(get(id).typed.path)
        val previous = file.readText()
        require(revision(previous) == expectedRevision) { "Configuration changed; reload it before saving" }
        val root = JSONObject(previous)
        val servers = root.optJSONObject("dns")?.optJSONArray("servers") ?: error("DNS server list is empty")
        var visible = -1
        val rawIndex = (0 until servers.length()).firstOrNull { raw ->
            if (servers.optJSONObject(raw) != null) visible++
            visible == filteredIndex
        } ?: error("DNS server list changed; reload and retry")
        servers.remove(rawIndex)
        writeContentLocked(id, root.toString(), expectedRevision, normalizeTemplateAuto = true)
    }

    private fun getGeneralPath(root: JSONObject, path: String): Any? {
        var current: Any? = root
        for (part in path.split(".")) current = (current as? JSONObject)?.opt(part)
        return current
    }

    private fun putGeneralPath(root: JSONObject, path: String, value: Any) {
        val parts = path.split(".")
        var current = root
        for (part in parts.dropLast(1)) {
            val child = current.optJSONObject(part) ?: JSONObject().also { current.put(part, it) }
            current = child
        }
        current.put(parts.last(), value)
    }

    private fun removeGeneralPath(root: JSONObject, path: String) {
        val parts = path.split(".")
        val parents = mutableListOf<Pair<JSONObject, String>>()
        var current = root
        for (part in parts.dropLast(1)) {
            val child = current.optJSONObject(part) ?: return
            parents += current to part
            current = child
        }
        current.remove(parts.last())
        for ((parent, key) in parents.asReversed()) {
            val child = parent.optJSONObject(key) ?: break
            if (child.length() == 0) parent.remove(key) else break
        }
    }

    private fun containsGeneralClashMode(value: Any?, mode: String): Boolean = when (value) {
        is JSONObject -> {
            (value.opt("clash_mode") == mode) ||
                value.keys().asSequence().any { containsGeneralClashMode(value.opt(it), mode) }
        }
        is JSONArray -> (0 until value.length()).any { containsGeneralClashMode(value.opt(it), mode) }
        else -> false
    }

    /** Network edits target the opened profile, including one that is not selected. */
    suspend fun setNode(id: Long, tag: String, content: String, expectedRevision: String): Map<String, Any?> = mutex.withLock {
        require(tag.isNotEmpty()) { "A node name is required" }
        val previous = File(get(id).typed.path).readText()
        require(revision(previous) == expectedRevision) { "Configuration changed; reload it before saving" }
        val edited = Libbox.setUIConfigNode(previous, tag, content).value
        writeContentLocked(id, edited, expectedRevision, normalizeTemplateAuto = true,
            renamedNode = tag to JSONObject(content).getString("tag"))
    }

    suspend fun removeNode(id: Long, tag: String, expectedRevision: String): Map<String, Any?> = mutex.withLock {
        require(tag.isNotEmpty()) { "A node name is required" }
        val profile = get(id)
        val previous = File(profile.typed.path).readText()
        require(revision(previous) == expectedRevision) { "Configuration changed; reload it before saving" }
        val edited = Libbox.removeUIConfigNodes(previous, JSONArray(listOf(tag)).toString(),
            ProfileDefaultTemplate.usesAutoGroup(profile, previous)).value
        writeContentLocked(id, edited, expectedRevision)
    }

    suspend fun setLanProxy(id: Long, expectedRevision: String, enabled: Boolean, initialPort: Int): Map<String, Any?> = mutex.withLock {
        require(!CommandTarget.isRemote) { "Disconnect remote session to edit local profiles" }
        require(id == Settings.selectedProfile) { "Selected profile changed; reload it before saving" }
        val previous = File(get(id).typed.path).readText()
        require(revision(previous) == expectedRevision) { "Configuration changed; reload it before saving" }
        val content = Libbox.setUILANProxyEnabled(previous, enabled, initialPort).value
        val saved = writeContentLocked(id, content, expectedRevision)
        if (previous == content && id == Settings.selectedProfile) applySelected(false)
        saved
    }

    private suspend fun writeContentLocked(id: Long, content: String, expectedRevision: String,
        normalizeTemplateAuto: Boolean = false, renamedNode: Pair<String, String>? = null): Map<String, Any?> {
        val profile = get(id)
        ProfileContent.replaceLocked(profile, content, expectedRevision = expectedRevision, beforeSave = beforeApply,
            normalizeTemplateAuto = normalizeTemplateAuto, renamedNode = renamedNode, applySelected = applySelected)
        cleanupOrphanResources(File(profile.typed.path).parentFile)
        return configLocked(id)
    }

    suspend fun select(id: Long, serviceStatus: () -> Status): Unit {
        Settings.dataStore.initialize()
        mutex.withLock {
        get(id)
        // Wait out a normal start/stop transition instead of
        // failing the switch tap with "Wait for the service...".
        ProfileContent.awaitStableService(uiStatus = serviceStatus)
        val previous = Settings.selectedProfile
        val previousMode = Settings.serviceMode
        ProfileChange.apply(
            save = {
                ProfileContent.snapshotMutex.withLock {
                    ProfileContent.requireStableService(serviceStatus())
                    Settings.saveProfileSelection(id)
                }
            },
            restore = listOf<suspend () -> Unit>({
                Settings.saveProfileSelection(previous, previousMode)
            }),
            restoreBarrier = { work -> ProfileContent.snapshotMutex.withLock { work() } },
            applyService = applySelected,
        )
        }
    }

    internal data class PreparedSave(
        val id: Long, val name: String, val url: String, val interval: Int, val autoUpdate: Boolean,
        val content: String?, val updatedAt: Long?, val expectedRevision: String?,
        val isDefault: Boolean = false,
    )

    /** URL-only node imports use BoxNodeSubscriptions; this accepts complete profile files. */
    suspend fun prepareSave(args: Map<String, Any?>): PreparedSave {
        val id = (args["id"] as? Number)?.toLong() ?: 0L
        require(id >= 0L) { "Invalid profile ID" }
        val name = (args["name"] as? String)?.trim().orEmpty()
        require(name.isNotEmpty()) { "A profile name is required" }
        val url = (args["url"] as? String)?.trim().orEmpty()
        if (url.isNotEmpty()) validateUrl(url)
        val interval = (args["interval"] as? Number)?.toInt() ?: 360
        require(interval >= 15) { "Update interval must be at least 15 minutes" }
        val content = (args["content"] as? String)?.let(ProfileFormat::stripBom) ?: if (id == 0L) {
            require(url.isEmpty()) { "Import node subscriptions into the selected profile" }
            // Rust test package: no ui_* default template; new local
            // profiles start from the minimal seed config.
            RUST_TEST_SEED_CONFIG
        } else null
        content?.let { validate(it) }
        return PreparedSave(id, name, url, interval, url.isNotEmpty() && args["autoUpdate"] == true,
            content, (args["updatedAt"] as? Number)?.toLong()?.takeIf { it >= 0L && args["content"] is String },
            args["revision"] as? String)
    }

    suspend fun save(args: Map<String, Any?>): Long = savePrepared(prepareSave(args))

    suspend fun savePrepared(request: PreparedSave, beforeCommit: () -> Unit = {}): Long {
        // Settings getters read a Room-backed cache whose first load must
        // not happen on the caller's (possibly main) thread.
        Settings.dataStore.initialize()
        return mutex.withLock {
        beforeCommit()
        val id = request.id
        if (request.isDefault) {
            ProfileManager.list().firstOrNull { it.typed.isDefault }?.let { return@withLock it.id }
            // A concurrent delete may have set the marker after ensureDefault
            // checked it; never recreate a default the user deleted.
            if (Settings.defaultProfileDeleted) return@withLock -1L
        }
        val previousProfile = if (id == 0L) null else get(id)
        require(previousProfile?.typed?.isDefault != true || request.url.isEmpty()) { "The default profile must remain local" }
        val file = if (id == 0L) File(Application.application.filesDir, "configs/${UUID.randomUUID()}.json")
            else File(previousProfile!!.typed.path)
        val oldContent = if (file.exists()) file.readText() else null
        // Rust test package direct pass-through (see ProfileContent):
        // complete configs are validated and saved as supplied; ui_*
        // node preservation/template normalization is unavailable.
        val supplied = ProfileFormat.stripBom(request.content ?: oldContent ?: error("Profile file is missing"))
        val profileType = if (request.url.isEmpty()) TypedProfile.Type.Local else TypedProfile.Type.Remote
        val defaultProfile = previousProfile?.typed?.isDefault ?: request.isDefault
        val content = supplied
        validate(content)
        val changed = content != oldContent
        val previousSubscriptions = previousProfile?.typed?.subscriptions.orEmpty()
        val existingTags = if (previousSubscriptions.isNotEmpty()) ProfileNodeSubscription.proxyTags(content).toSet() else emptySet()
        if (id != 0L && request.content != null && changed) {
            require(oldContent != null && request.expectedRevision == revision(oldContent)) { "Configuration changed; reload it before saving" }
        }
        val oldSelection = Settings.selectedProfile
        val oldMode = Settings.serviceMode
        val select = id == 0L && oldSelection == -1L
        val apply = changed && (id == oldSelection || select)
        if (apply) beforeApply()
        val profile = Profile(id, previousProfile?.userOrder ?: ProfileManager.nextOrder(), request.name, previousProfile?.icon,
            TypedProfile().apply {
                path = file.path
                type = profileType
                remoteURL = request.url
                autoUpdate = request.autoUpdate
                autoUpdateInterval = request.interval
                isDefault = defaultProfile
                subscriptions = previousSubscriptions.map { source -> source.copy(tags = source.tags.filter { it in existingTags }) }
                lastUpdated = when {
                    id == 0L -> Date(if (request.url.isNotEmpty()) request.updatedAt ?: System.currentTimeMillis() else System.currentTimeMillis())
                    changed && type == TypedProfile.Type.Local -> Date()
                    else -> Date(previousProfile!!.typed.lastUpdated.time)
                }
            })
        val restore = listOf<suspend () -> Unit>(
            { if (oldContent != null) write(file, oldContent) else check(!file.exists() || file.delete()) { "Unable to remove profile file" } },
            { if (previousProfile != null) check(ProfileManager.update(previousProfile) == 1) else if (profile.id != 0L) ProfileManager.delete(profile) },
            { if (apply) Settings.saveProfileSelection(oldSelection, oldMode) },
        )
        ProfileChange.apply(
            save = {
                ProfileContent.snapshotMutex.withLock {
                    beforeCommit()
                    if (apply) beforeApply()
                    check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs()) { "Unable to create configuration directory" }
                    if (changed) write(file, content)
                    if (id == 0L) ProfileManager.create(profile) else check(ProfileManager.update(profile) == 1) { "Profile no longer exists" }
                    if (select) Settings.saveProfileSelection(profile.id)
                }
            },
            restore = restore,
            restoreBarrier = { work -> ProfileContent.snapshotMutex.withLock { work() } },
            applyService = { recover -> if (apply) applySelected(recover) },
        )
        if (request.isDefault) Settings.saveDefaultProfileDeleted(false)
        profile.id
        }
    }

    suspend fun prepareUpdate(id: Long): ProfileSubscription = mutex.withLock {
        ProfileSubscription.captureLocked(get(id)).also { validateUrl(it.url) }
    }

    suspend fun downloadUpdate(snapshot: ProfileSubscription): String = download(snapshot.url)

    suspend fun commitUpdate(snapshot: ProfileSubscription, content: String, beforeCommit: () -> Unit = {}) = mutex.withLock {
        beforeCommit()
        val profile = snapshot.currentLocked()
        val resolved = snapshot.resolvedContentLocked(profile, content)
        ProfileContent.replaceLocked(profile, resolved.content, updatedAt = Date(),
            preserveLocalNodes = !resolved.fullConfig,
            beforeSave = { beforeCommit(); beforeApply() }, applySelected = applySelected)
    }

    suspend fun update(id: Long) {
        val snapshot = prepareUpdate(id)
        val content = downloadUpdate(snapshot)
        commitUpdate(snapshot, content)
    }

    /**
     * The bundled default profile can be deleted like any other, and the
     * deletion is remembered so it is not recreated. The selected profile
     * cannot be deleted, and at least one profile must remain, so there is
     * never a zero-profile state.
     */
    suspend fun delete(id: Long): Unit {
        Settings.dataStore.initialize()
        mutex.withLock {
        val profile = get(id)
        require(id != Settings.selectedProfile) { "The selected profile cannot be deleted" }
        require(ProfileManager.list().size > 1) { "At least one profile must remain" }
        val previousDeleted = Settings.defaultProfileDeleted
        val profileFile = File(profile.typed.path)
        val oldContent = if (profileFile.isFile) profileFile.readText() else null
        ProfileChange.apply(
            save = {
                ProfileContent.snapshotMutex.withLock {
                    require(id != Settings.selectedProfile) { "The selected profile cannot be deleted" }
                    require(ProfileManager.list().size > 1) { "At least one profile must remain" }
                    ProfileManager.delete(profile)
                    if (profile.typed.isDefault) Settings.saveDefaultProfileDeleted(true)
                    profileFile.delete()
                }
            },
            restore = listOf<suspend () -> Unit>(
                { if (oldContent != null) write(profileFile, oldContent) },
                { if (ProfileManager.get(id) == null) ProfileManager.create(profile) },
                { Settings.saveDefaultProfileDeleted(previousDeleted) },
            ),
            restoreBarrier = { work -> ProfileContent.snapshotMutex.withLock { work() } },
            applyService = {},
        )
        cleanupOrphanResources(profileFile.parentFile)
        }
    }

    private suspend fun cleanupOrphanResources(directory: File?) {
        if (directory == null || !directory.isDirectory) return
        val candidates = directory.listFiles { file ->
            file.isFile && managedResourceFile.matches(file.name)
        }.orEmpty()
        if (candidates.isEmpty()) return
        val referenced = mutableSetOf<String>()
        for (profile in ProfileManager.list()) {
            val file = File(profile.typed.path)
            if (!file.isFile) continue
            val names = runCatching { collectReferencedResources(file.readText()) }.getOrNull() ?: return
            referenced.addAll(names)
        }
        for (file in candidates) {
            if (file.name !in referenced) file.delete()
        }
    }

    /** Rename only; content, URL and type are untouched. */
    suspend fun rename(id: Long, name: String): Unit {
        require(name.trim().isNotEmpty()) { "A profile name is required" }
        mutex.withLock {
            val profile = get(id)
            profile.name = name.trim()
            check(ProfileManager.update(profile) == 1) { "Profile no longer exists" }
        }
    }

    suspend fun reorder(ids: List<Long>) = mutex.withLock {
        val profiles = ProfileManager.list()
        require(ids.size == profiles.size && ids.toSet() == profiles.map { it.id }.toSet()) { "Profile list changed; refresh and retry" }
        val byId = profiles.associateBy { it.id }
        ProfileManager.update(ids.mapIndexed { index, id -> byId.getValue(id).apply { userOrder = index.toLong() } })
    }

    fun decode(data: ByteArray, name: String): Map<String, Any?> {
        val text = ProfileFormat.stripBom(data.toString(Charsets.UTF_8))
        if (ProfileFormat.looksLikeJsonDocument(text)) {
            when (val detected = ProfileFormat.classify(text)) {
                is ProfileFormat.Result.Config -> return mapOf("name" to name.substringBeforeLast('.'), "content" to detected.content)
                is ProfileFormat.Result.InvalidConfig -> throw detected.error
                ProfileFormat.Result.NotConfig -> throw IllegalArgumentException("Not a complete sing-box configuration")
            }
        }
        val profile = Libbox.decodeProfileContent(data)
        validate(profile.config)
        require(profile.type == Libbox.ProfileTypeLocal || profile.type == Libbox.ProfileTypeRemote) { "Unsupported profile type" }
        val remote = profile.type == Libbox.ProfileTypeRemote
        val url = if (remote) validateUrl(profile.remotePath) else ""
        return mapOf("name" to profile.name, "content" to profile.config,
            "remote" to remote, "url" to url, "autoUpdate" to (remote && profile.autoUpdate),
            "interval" to if (remote) profile.autoUpdateInterval.coerceAtLeast(15) else 360,
            "updatedAt" to if (remote) profile.lastUpdated.coerceAtLeast(0) else 0L)
    }

    companion object {
        /**
         * Minimal seed replacing the ui_* default template in the
         * Rust test package. Validated against the Rust kernel
         * (sing-box check). TUN + mixed inbound, selector/direct/
         * block outbounds; import a complete config to do real work.
         */
        internal const val RUST_TEST_SEED_CONFIG = """{
  "log": {"level": "info", "timestamp": true},
  "inbounds": [
    {"type": "tun", "tag": "tun-in", "address": ["172.19.0.1/24"], "mtu": 9000, "auto_route": true, "strict_route": true},
    {"type": "mixed", "tag": "mixed-in", "listen": "127.0.0.1", "listen_port": 2080}
  ],
  "outbounds": [
    {"type": "selector", "tag": "proxy", "outbounds": ["direct"], "default": "direct"},
    {"type": "direct", "tag": "direct"},
    {"type": "block", "tag": "block"}
  ],
  "route": {"final": "proxy"},
  "experimental": {"clash_api": {"default_mode": "Rule"}}
}"""

        fun revision(content: String): String = ProfileContent.revision(content)
        fun validate(content: String) = ProfileContent.validate(content)

        private val managedResourceFile = Regex("^resource-[0-9a-fA-F-]+(?:\\.[A-Za-z0-9]+)?$")

        /**
         * Legacy only: rewrite/scripts are deleted, but a saved
         * profile may still reference managed resource files from
         * those sections; orphan cleanup must not delete files the
         * (unmodified) saved config still names.
         */
        internal fun collectReferencedResources(content: String): Set<String> {
            val result = mutableSetOf<String>()
            val experimental = JSONObject(content).optJSONObject("experimental") ?: return result
            for (sectionName in listOf("http_rewrite", "scripts")) {
                val resources = experimental.optJSONObject(sectionName)?.optJSONObject("resources") ?: continue
                for (key in resources.keys()) {
                    val entry = resources.optJSONObject(key) ?: continue
                    val data = entry.optString("data")
                    if (managedResourceFile.matches(data)) result.add(data)
                }
            }
            return result
        }

        fun validateUrl(value: String): String {
            val uri = URI(value)
            require(uri.scheme in listOf("https", "http") && !uri.host.isNullOrBlank()) { "Enter an HTTP or HTTPS URL" }
            return value
        }

        fun write(file: File, content: String) = ProfileContent.write(file, content)
    }
}

internal fun Profile.toWire(): Map<String, Any> = mapOf(
    "id" to id,
    "name" to name,
    "remote" to (typed.type == TypedProfile.Type.Remote),
    "default" to typed.isDefault,
    "url" to typed.remoteURL,
    "updatedAt" to typed.lastUpdated.time,
    "autoUpdate" to typed.autoUpdate,
    "interval" to typed.autoUpdateInterval,
    "subscriptions" to typed.subscriptions.map { it.toWire() },
)
