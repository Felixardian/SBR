package com.sbr.box.core

import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Host callbacks invoked by the Rust kernel. The reverse
 * platform calls (protect/openTun/interfaces/wifi/owner/
 * notification/local DNS) are resolved by name+signature in
 * the kernel's JNI layer, so names/signatures must match
 * exactly and R8 must keep them (see proguard-rules.pro).
 * onLog/onClashMode/onSelect are no longer JNI callbacks:
 * they arrive as hub event notifications (events.log /
 * events.clash_mode / events.select) routed by [SingBoxNative].
 *
 * Callbacks run on kernel worker threads. Implementations
 * must never synchronously call back into [SingBoxNative]
 * snapshot/control methods: the native service lock is held
 * across start/stop/reload and snapshot calls, so a
 * synchronous re-entry deadlocks. Queue the work onto
 * another thread instead. (nativeSetVpnLifecycle is the one
 * exception: it takes no service lock.)
 */
interface PlatformCallbacks {
    /**
     * Protect an egress socket before connect/send; true when
     * protected. [destination] is the dial destination IP when
     * the kernel knows it: protect() alone binds the socket to
     * the default network, so LAN destinations must first be
     * explicitly bound to the network holding their connected
     * route or they die whenever the default network is
     * cellular.
     */
    fun protectSocket(fd: Int, destination: String?): Boolean

    /**
     * Create the TUN interface from the kernel's TunOptions JSON and
     * return its fd, or -1 on failure. The host keeps ownership
     * of the fd (ParcelFileDescriptor) and closes it on stop;
     * the kernel dups it.
     */
    fun openTun(tag: String, optionsJson: String): Int

    /** JSON array of interfaces, or null when unavailable. */
    fun getInterfacesJson(): String?

    /** [ssid, bssid], or null when unavailable. */
    fun readWifiState(): Array<String>?

    /** JSON {user_id,user_name,process_path,package_names[]}, or null. */
    fun findConnectionOwnerJson(
        ipProtocol: Int,
        source: String,
        sourcePort: Int,
        destination: String,
        destinationPort: Int,
    ): String?

    fun sendNotification(
        identifier: String,
        typeName: String,
        typeId: Int,
        title: String,
        body: String,
        openUrl: String,
    ): Boolean

    fun clearDnsCache()
    fun localDnsRaw(): Boolean?
    fun localDnsExchange(query: ByteArray): ByteArray?
    fun localDnsLookup(network: String, domain: String): String?

    /**
     * Seal Tailscale identity state with the host Keystore
     * AEAD key (AES/GCM), binding [aad] as additional
     * authenticated data so a sealed blob cannot be replayed
     * under a different identity/record. Returns the sealed
     * bytes, or null on any failure. Failure must never fall
     * back to storing/returning plaintext: the kernel treats
     * null as a hard error. Default null = host does not
     * provide sealed storage (kernel then refuses to persist
     * the Rust Tailscale identity rather than writing it
     * unprotected).
     */
    fun tailscaleSeal(aad: ByteArray, clear: ByteArray): ByteArray? = null

    /**
     * Open bytes produced by [tailscaleSeal] under the same
     * [aad]. Returns the plaintext, or null on any failure
     * (including a permanently invalidated Keystore key, in
     * which case the identity is unrecoverable and must be
     * re-registered). Never returns unauthenticated bytes.
     */
    fun tailscaleOpen(aad: ByteArray, sealed: ByteArray): ByteArray? = null

    fun onLog(level: Int, message: String)
    fun onClashMode(mode: String)
    fun onSelect(group: String, member: String)
}

/** Hub session receiver; the kernel resolves onMessage by name. */
interface HubReceiver {
    fun onMessage(message: String): Boolean
}

/**
 * Hub client for libsingbox_ffi.so (netlab-core ffi crate).
 *
 * Forward calls use the kernel JNI. SBR owns the reverse callbacks via
 * the Hub C API so their references have bounded lifetimes. Every operation
 * below is a JSON hub message (`{"id","method","params"}`)
 * dispatched by the kernel, with responses and subscribed
 * events delivered to [HubReceiver.onMessage] on kernel
 * threads. The public API keeps the pre-hub shapes (handle
 * Long, JSON String results, IllegalStateException on error)
 * so call sites did not change; blocking calls still block
 * the calling thread and must run in the background.
 *
 * The Kotlin package must stay `com.sbr.box.core`: JNI names
 * are hard-coded in the kernel even though the test
 * package's applicationId is isolated.
 */
object SingBoxNative {
    init {
        System.loadLibrary("singbox_ffi")
        System.loadLibrary("sbr_jni")
    }

    private external fun nativeOpenScoped(receiver: HubReceiver): Long
    private external fun nativeHubSend(session: Long, message: String): Boolean
    private external fun nativeHubClose(session: Long)
    private external fun nativeRegisterScoped(callbacks: PlatformCallbacks): Long
    private external fun nativeRetireScoped(token: Long)
    private external fun nativeHubAdoptFd(fd: Int): Long

    private const val TAG = "SingBoxNative"

    private class Registration(val callbacks: PlatformCallbacks, val token: Long)

    private val createLock = Any()
    private val handleCallbacks = ConcurrentHashMap<Long, Registration>()
    @Volatile private var eventTarget: Registration? = null

    /**
     * Hub session state machine (pending waiters, session
     * invalidation/reopen, request timeout, close semantics:
     * E8) lives in [HubClient]; this object only wires the
     * JNI transport and event routing into it.
     */
    private val hub = HubClient(
        openSession = { onMessage ->
            nativeOpenScoped(object : HubReceiver {
                override fun onMessage(message: String): Boolean = onMessage(message)
            })
        },
        sendMessage = { session, message -> nativeHubSend(session, message) },
        closeSession = { session -> nativeHubClose(session) },
        onEvent = { topic, params -> routeEvent(topic, params) },
        onSessionError = { message -> Log.w(TAG, "hub session error: $message") },
    )

    private fun routeEvent(topic: String, params: JSONObject) {
        val handle = params.optLong("service", 0L)
        val target = (if (handle > 0L) handleCallbacks[handle] else eventTarget)?.callbacks ?: return
        when (topic) {
            "log" -> target.onLog(params.optInt("level"), params.optString("message"))
            "clash_mode" -> target.onClashMode(params.optString("mode"))
            "select" -> target.onSelect(params.optString("group"), params.optString("member"))
            else -> Log.w(TAG, "unrouted hub event topic: $topic")
        }
    }

    private fun request(method: String, params: JSONObject): Any? =
        hub.request(method, params)

    private fun request(method: String, params: JSONObject, timeoutMs: Long): Any? =
        hub.request(method, params, timeoutMs)

    private fun callVoid(method: String, params: JSONObject) {
        request(method, params)
    }

    private fun callString(method: String, params: JSONObject): String =
        request(method, params) as? String
            ?: throw IllegalStateException("hub method $method returned no string result")

    private fun serviceParams(handle: Long): JSONObject = JSONObject().put("service", handle)

    fun nativeVersion(): String =
        (request("core.version", JSONObject()) as JSONObject).optString("version")

    fun nativeCheckConfig(config: String) =
        callVoid("config.check", JSONObject().put("config", config))

    fun nativeCreate(config: String, callbacks: PlatformCallbacks?): Long = synchronized(createLock) {
        // service.create copies the process host. Serialize registration through
        // the reply, but never block reverse calls or Hub delivery on this lock.
        val params = JSONObject().put("config", config)
        val registration = if (callbacks == null) {
            params.put("platform", "none")
            null
        } else {
            val token = nativeRegisterScoped(callbacks)
            check(token != 0L) { "unable to register platform host" }
            Registration(callbacks, token)
        }
        try {
            val handle = (request("service.create", params) as JSONObject).optLong("service")
            check(handle != 0L) { "service.create returned no handle" }
            if (registration != null) {
                handleCallbacks[handle] = registration
                eventTarget = registration
            }
            handle
        } catch (failure: Throwable) {
            registration?.let { nativeRetireScoped(it.token) }
            throw failure
        }
    }

    /**
     * Start/reload/stop return the kernel service generation
     * claimed by the start (netlab-core 8748389), for tagging
     * VPN lifecycle reports; 0 when the kernel predates the
     * interface and returns no generation (reports then stay
     * untagged, the legacy behaviour). See KernelGeneration.kt.
     */
    fun nativeStart(handle: Long): Long =
        parseKernelGeneration(request("service.start", serviceParams(handle)))

    fun nativeStop(handle: Long): Long =
        parseKernelGeneration(request("service.stop", serviceParams(handle)))

    fun nativeReload(handle: Long, config: String): Long =
        parseKernelGeneration(
            request("service.reload", serviceParams(handle).put("config", config))
        )

    fun nativeDestroy(handle: Long) {
        try {
            callVoid("service.destroy", serviceParams(handle))
        } finally {
            // Even an ambiguous destroy must not leave a dead Service reachable.
            // Late calls on the retired token fail closed. Calls that already
            // acquired a local reference can finish without borrowing a new host.
            synchronized(createLock) {
                handleCallbacks.remove(handle)?.let { registration ->
                    // Mirror the native host restore: if this
                    // was the event target but another service
                    // is still registered, hand untagged events
                    // to it instead of dropping them.
                    if (eventTarget === registration) {
                        eventTarget = handleCallbacks.values.firstOrNull()
                    }
                    nativeRetireScoped(registration.token)
                }
            }
        }
    }

    fun nativeSelectOutbound(handle: Long, group: String, member: String) =
        callVoid(
            "service.selectOutbound",
            serviceParams(handle).put("group", group).put("member", member)
        )

    fun nativeUrlTest(handle: Long, group: String): String =
        callString("service.urlTest", serviceParams(handle).put("group", group))

    /** GET [url] through the named outbound/group's current leaf. */
    fun nativeFetchViaOutbound(handle: Long, outbound: String, url: String): String =
        callString(
            "service.fetchViaOutbound",
            serviceParams(handle).put("outbound", outbound).put("url", url),
        )

    /** GET [url] through the actual route rules. */
    fun nativeFetchRouted(handle: Long, url: String): String =
        callString(
            "service.fetchRouted",
            serviceParams(handle).put("url", url),
        )

    fun nativeSetClashMode(handle: Long, mode: String) =
        callVoid("service.setClashMode", serviceParams(handle).put("mode", mode))

    fun nativeClashMode(handle: Long): String =
        callString("service.clashMode", serviceParams(handle))

    fun nativeGroups(handle: Long): String =
        callString("service.groups", serviceParams(handle))

    fun nativeOutbounds(handle: Long): String =
        callString("service.outbounds", serviceParams(handle))

    fun nativeProviders(handle: Long): String =
        callString("service.providers", serviceParams(handle))

    fun nativeRefreshProvider(handle: Long, tag: String) =
        callVoid("service.refreshProvider", serviceParams(handle).put("tag", tag))

    fun nativeProviderHealthCheck(handle: Long, tag: String): String =
        callString("service.providerHealthCheck", serviceParams(handle).put("tag", tag))

    fun nativeRuleSets(handle: Long): String =
        callString("service.ruleSets", serviceParams(handle))

    fun nativeRefreshRuleSet(handle: Long, tag: String) =
        callVoid("service.refreshRuleSet", serviceParams(handle).put("tag", tag))

    fun nativeConnections(handle: Long): String =
        callString("service.connections", serviceParams(handle))

    fun nativeCloseConnection(handle: Long, id: String) =
        callVoid("service.closeConnection", serviceParams(handle).put("id", id))

    fun nativeCloseConnections(handle: Long) =
        callVoid("service.closeConnections", serviceParams(handle))

    fun nativeStatus(handle: Long): String =
        callString("service.status", serviceParams(handle))

    fun nativeLogs(handle: Long): String = callString("service.logs", serviceParams(handle))

    fun nativeClearLogs(handle: Long) = callVoid("service.clearLogs", serviceParams(handle))

    /** Kernel memory statistics JSON (connections/DNS/rules/fakeip...). */
    fun nativeMemoryStats(handle: Long): String =
        callString("service.memoryStats", serviceParams(handle))

    /** Tailscale endpoint status snapshot JSON (hub service.tailscaleStatus). */
    fun nativeTailscaleStatus(handle: Long): String =
        callString("service.tailscaleStatus", serviceParams(handle))

    fun nativeTrimMemory(handle: Long, level: Int) =
        callVoid("service.trimMemory", serviceParams(handle).put("level", level))

    /** Clear releasable kernel caches; returns JSON describing what was freed. */
    fun nativeClearMemoryCaches(handle: Long): String =
        callString("service.clearMemoryCaches", serviceParams(handle))

    fun nativeUpdateHostEnvironment(handle: Long, json: String) =
        callVoid("service.updateHostEnvironment", serviceParams(handle).put("environment_json", json))

    fun nativeRefreshPlatformState(handle: Long) =
        callVoid("service.refreshPlatformState", serviceParams(handle))

    fun nativeUpdateDefaultInterface(
        handle: Long,
        name: String,
        index: Int,
        type: Int,
        expensive: Boolean,
        constrained: Boolean,
    ) = callVoid(
        "service.updateDefaultInterface",
        serviceParams(handle)
            .put("interface_name", name)
            .put("interface_index", index)
            .put("interface_type", type)
            .put("is_expensive", expensive)
            .put("is_constrained", constrained)
    )

    fun nativeSetWorkingDirectory(handle: Long, directory: String) =
        callVoid("service.setWorkingDirectory", serviceParams(handle).put("directory", directory))

    /**
     * Reset kernel network bindings after the underlying
     * network identity changed under an unchanged interface
     * name/type (Wi-Fi roam, cellular reconnect): the
     * interface update alone looks like a duplicate to the
     * kernel, so stale sockets/DNS bindings survive without
     * this. Hub method `service.resetNetwork` (kernel side
     * added in parallel; on an older kernel this errors and
     * the caller retries bounded, then logs).
     */
    fun nativeResetNetwork(handle: Long) =
        callVoid("service.resetNetwork", serviceParams(handle))

    /**
     * Lifecycle reporter with old-kernel degradation: a
     * generation-tagged report rejected as unknown-param
     * (kernel predating 8748389) is retried untagged and
     * tagging disabled for the process. See
     * [VpnLifecycleReporter].
     */
    private val vpnLifecycleReporter = VpnLifecycleReporter { handle, state, routesWithdrawn, generation ->
        val params = serviceParams(handle)
            .put("state", state)
            .put("routes_withdrawn", routesWithdrawn)
        if (generation > 0L) params.put("generation", generation)
        val result = request("service.setVpnLifecycle", params) as? JSONObject
        // Older kernels reply with an empty object. A policy rejection is
        // final and never triggers the unknown-generation compatibility path.
        if (result?.optBoolean("accepted", true) == false) throw VpnReportRejected()
    }

    /**
     * R5 fail-closed protect gate: report VPN lifecycle to the
     * kernel. state: 1 starting, 2 running, 3 stopping,
     * 4 stopped, 5 revoked. routesWithdrawn confirms VPN
     * routes no longer capture egress. Takes no kernel service
     * lock, so it is safe inside openTun and while a blocking
     * start/stop runs on another thread; handle may be 0.
     * RUNNING requires protectSocket success per socket
     * (false blocks the dial), STOPPING refuses new dials,
     * STOPPED/REVOKED allow direct only when routesWithdrawn.
     *
     * [generation] is the kernel generation this report
     * belongs to (from the start/reload/stop result or
     * service.status, held per CommandServer); the kernel
     * ignores late reports from older generations. 0 =
     * unknown (report issued before the generation could be
     * captured, or an old kernel): sent untagged and still
     * applied, the legacy behaviour.
     */
    fun nativeSetVpnLifecycle(
        handle: Long,
        state: Int,
        routesWithdrawn: Boolean,
        generation: Long = 0L,
    ) = vpnLifecycleReporter.report(handle, state, routesWithdrawn, generation)

    // SBR ui_* config transforms (hub ui.* methods).

    fun nativeUiDefaultConfig(): String = callString("ui.defaultConfig", JSONObject())

    fun nativeUiParseNodes(content: String): String =
        callString("ui.parseNodes", JSONObject().put("content", content))

    fun nativeUiAddConfigNodes(config: String, nodes: String, defaultProfile: Boolean): String =
        callString(
            "ui.addConfigNodes",
            JSONObject().put("config", config).put("nodes", nodes)
                .put("default_profile", defaultProfile)
        )

    fun nativeUiSetConfigNode(config: String, tag: String, node: String): String =
        callString(
            "ui.setConfigNode",
            JSONObject().put("config", config).put("tag", tag).put("node", node)
        )

    fun nativeUiRemoveConfigNodes(config: String, tags: String, defaultProfile: Boolean): String =
        callString(
            "ui.removeConfigNodes",
            JSONObject().put("config", config).put("tags", tags)
                .put("default_profile", defaultProfile)
        )

    fun nativeUiPreserveConfigNodes(previous: String, edited: String): String =
        callString(
            "ui.preserveConfigNodes",
            JSONObject().put("previous", previous).put("edited", edited)
        )

    fun nativeUiApplySubscriptionNodes(
        config: String,
        subscription: String,
        previousTags: String,
        defaultProfile: Boolean,
    ): String = callString(
        "ui.applySubscriptionNodes",
        JSONObject().put("config", config).put("subscription", subscription)
            .put("previous_tags", previousTags).put("default_profile", defaultProfile)
    )

    fun nativeUiRetainSubscriptionNodes(config: String, tags: String): String =
        callString(
            "ui.retainSubscriptionNodes",
            JSONObject().put("config", config).put("tags", tags)
        )

    fun nativeUiApplyProviderSubscription(config: String, provider: String, groups: String): String =
        callString(
            "ui.applyProviderSubscription",
            JSONObject().put("config", config).put("provider", provider).put("groups", groups)
        )

    fun nativeUiRemoveProviderSubscription(config: String, tag: String): String =
        callString(
            "ui.removeProviderSubscription",
            JSONObject().put("config", config).put("tag", tag)
        )

    fun nativeUiListConfigProviders(config: String): String =
        callString("ui.listConfigProviders", JSONObject().put("config", config))

    fun nativeUiSetLanProxyEnabled(config: String, enabled: Boolean, initialPort: Int): String =
        callString(
            "ui.setLanProxyEnabled",
            JSONObject().put("config", config).put("enabled", enabled)
                .put("initial_port", initialPort)
        )

    fun nativeUiDecodeProfileContent(data: ByteArray): String =
        callString(
            "ui.decodeProfileContent",
            JSONObject().put("data_base64", Base64.encodeToString(data, Base64.NO_WRAP))
        )

    // Dashboard diagnostics against the running service (hub
    // ui.* methods; request JSON shapes are the kernel's:
    // testRouteMatch/probeEndpoint take {target,...}, queryDns
    // takes {domain,...}; results are JSON strings).

    fun nativeUiTestRouteMatch(handle: Long, requestJson: String): String =
        callString(
            "ui.testRouteMatch",
            serviceParams(handle).put("request", requestJson),
        )

    fun nativeUiProbeEndpoint(handle: Long, requestJson: String): String =
        callString(
            "ui.probeEndpoint",
            serviceParams(handle).put("request", requestJson),
        )

    fun nativeUiQueryDns(handle: Long, requestJson: String): String =
        callString(
            "ui.queryDns",
            serviceParams(handle).put("request", requestJson),
        )

    fun nativeUiDnsCache(handle: Long, offset: Int, limit: Int): String =
        callString("ui.dnsCache", serviceParams(handle).put("offset", offset).put("limit", limit))

    /** Clear the kernel DNS cache of the running service. */
    fun nativeUiClearDnsCache(handle: Long) =
        callVoid("ui.clearDnsCache", serviceParams(handle))

    fun nativeUiWarpTaskCreate(): Long =
        (request("warpTask.create", JSONObject()) as JSONObject).optLong("task")

    /**
     * WARP registration task routed through the running service
     * (hub ui.serviceWarpTaskCreate): registration traffic goes
     * through the service's outbounds instead of the device
     * network. The returned task id is used with the same
     * warpTask.register/registerWireGuard/close/destroy methods
     * as the standalone task.
     */
    fun nativeUiServiceWarpTaskCreate(handle: Long): Long =
        (request("ui.serviceWarpTaskCreate", serviceParams(handle)) as JSONObject)
            .optLong("task")

    /**
     * STUN/NAT test through the running service.
     *
     * ASSUMED hub contract (kernel side added in parallel,
     * agreed name): method `service.stunTest`, params
     * `{service, server, outbound}` (outbound "" = automatic,
     * matching service.fetchViaOutbound's `outbound` param),
     * blocking until done. Result is either a JSON string or an
     * object with external_addr/latency_ms/nat_mapping/
     * nat_filtering/nat_type_supported (camelCase tolerated).
     * If the kernel lands a different param/result shape, this
     * is the single place to align.
     */
    fun nativeStunTest(handle: Long, server: String, outbound: String): JSONObject {
        val result = request(
            "service.stunTest",
            serviceParams(handle).put("server", server).put("outbound", outbound),
        )
        val root = when (result) {
            is JSONObject -> result
            is String -> JSONObject(result)
            else -> throw IllegalStateException("service.stunTest returned no result")
        }
        val error = root.optString("error")
        if (error.isNotEmpty()) throw IllegalStateException(error)
        return root
    }

    fun nativeUiWarpTaskRegister(task: Long, name: String, httpVersion: Int): String =
        callString(
            "warpTask.register",
            JSONObject().put("task", task).put("name", name).put("http_version", httpVersion)
        )

    fun nativeUiWarpTaskRegisterWireGuard(task: Long, name: String): String =
        callString(
            "warpTask.registerWireGuard",
            JSONObject().put("task", task).put("name", name)
        )

    fun nativeUiWarpTaskClose(task: Long) =
        callVoid("warpTask.close", JSONObject().put("task", task))

    fun nativeUiWarpTaskDestroy(task: Long) =
        callVoid("warpTask.destroy", JSONObject().put("task", task))

    /**
     * Hand a TUN fd to the kernel (ownership transfers; the
     * kernel closes it) and attach it to a service inbound
     * tag, as an alternative to the openTun callback. Returns
     * the fd handle named by tun.adoptFd.
     */
    fun hubAdoptFd(fd: Int): Long = nativeHubAdoptFd(fd)

    fun hubAdoptTunFd(handle: Long, tag: String, fdHandle: Long) =
        callVoid(
            "tun.adoptFd",
            serviceParams(handle).put("tag", tag).put("fd_handle", fdHandle)
        )

    // Remote control (hub remote.* methods): a handle-less
    // kernel-side client session to another sing-box instance's
    // api service, like ui.* above. These run in the UI process
    // on purpose: the UI already loads the kernel library for
    // ui.* transforms, remote control must work while the local
    // VPN service is stopped, and the session must not die with
    // the :core process on a VPN toggle. The secret goes only
    // into the hub params; it is never logged or echoed back.
    // On a kernel without remote.* the hub replies with an
    // unknown-method error, which the caller classifies as
    // "kernel does not support remote control".
    //
    // Routing note: this app is not excluded from its own VPN,
    // so while the local VPN runs, the remote connection from
    // this process enters the TUN and follows the local routing
    // rules (a LAN remote server needs a direct/private rule;
    // a public one may egress via a proxy outbound). There is
    // no protect() path here: protect belongs to the :core
    // service's platform registration.

    private fun remoteSnapshotResult(method: String, result: Any?): JSONObject =
        when (result) {
            is JSONObject -> result
            is String -> JSONObject(result)
            else -> throw IllegalStateException("hub method $method returned no snapshot")
        }

    /** Connect and return the full remote snapshot. */
    fun nativeRemoteConnect(url: String, secret: String): JSONObject =
        remoteSnapshotResult(
            "remote.connect",
            request(
                "remote.connect",
                JSONObject().put("url", url).put("secret", secret),
                REMOTE_CONNECT_TIMEOUT_MS,
            ),
        )

    fun nativeRemoteSnapshot(): JSONObject =
        remoteSnapshotResult(
            "remote.snapshot",
            request("remote.snapshot", JSONObject(), REMOTE_SNAPSHOT_TIMEOUT_MS),
        )

    fun nativeRemoteSelect(group: String, outbound: String) =
        request(
            "remote.select",
            JSONObject().put("group", group).put("outbound", outbound),
            REMOTE_ACTION_TIMEOUT_MS,
        )

    fun nativeRemoteUrlTest(group: String) =
        request(
            "remote.urltest",
            JSONObject().put("group", group),
            REMOTE_URLTEST_TIMEOUT_MS,
        )

    fun nativeRemoteSetMode(mode: String) =
        request(
            "remote.set_mode",
            JSONObject().put("mode", mode),
            REMOTE_ACTION_TIMEOUT_MS,
        )

    fun nativeRemoteCloseConnection(id: String) =
        request(
            "remote.close_connection",
            JSONObject().put("id", id),
            REMOTE_ACTION_TIMEOUT_MS,
        )

    fun nativeRemoteCloseAllConnections() =
        request("remote.close_all_connections", JSONObject(), REMOTE_ACTION_TIMEOUT_MS)

    fun nativeRemoteClearLogs() =
        request("remote.clear_logs", JSONObject(), REMOTE_ACTION_TIMEOUT_MS)

    fun nativeRemoteDisconnect() =
        request("remote.disconnect", JSONObject(), REMOTE_ACTION_TIMEOUT_MS)

    private const val REMOTE_CONNECT_TIMEOUT_MS: Long = 20_000
    private const val REMOTE_SNAPSHOT_TIMEOUT_MS: Long = 10_000
    private const val REMOTE_ACTION_TIMEOUT_MS: Long = 15_000
    private const val REMOTE_URLTEST_TIMEOUT_MS: Long = 90_000

    /**
     * Close the hub session (process teardown / tests).
     * Pending waiters are completed exceptionally instead of
     * hanging (E8); a later request reopens a fresh session.
     */
    fun closeHub() = hub.close()
}

internal class VpnReportRejected : IllegalStateException("VPN gate rejected transition")
