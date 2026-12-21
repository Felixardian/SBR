package com.sbr.box.core

/**
 * Host callbacks invoked by the Rust kernel (sing-box-rust ffi crate,
 * `ffi/src/jni.rs`). The JNI layer resolves these methods by name and
 * signature on the concrete object, so names/signatures must match
 * jni.rs exactly and R8 must keep them (see proguard-rules.pro).
 *
 * Callbacks run on kernel worker threads. Implementations must never
 * synchronously call back into [SingBoxNative] snapshot/control
 * methods: the native service lock is held across start/stop/reload
 * and snapshot calls, so a synchronous re-entry deadlocks. Queue the
 * work onto another thread instead.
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
     * return its fd, or -1 on failure. Ownership of the fd transfers
     * to the kernel (it detaches/closes it); the host must not close
     * the same fd number afterwards.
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
    fun onLog(level: Int, message: String)
    fun onClashMode(mode: String)
    fun onSelect(group: String, member: String)
}

/**
 * Direct JNI bindings to libsingbox_ffi.so (sing-box-rust `ffi`
 * crate). Method names are hard-coded in jni.rs as
 * `Java_com_sbr_box_core_SingBoxNative_*`; the Kotlin package must
 * stay `com.sbr.box.core` even though the test package's
 * applicationId is isolated.
 *
 * Errors throw IllegalStateException with the kernel message.
 * Blocking calls (nativeStart/Stop/Reload/UrlTest/Refresh*) must run
 * on a background thread.
 */
object SingBoxNative {
    init {
        System.loadLibrary("singbox_ffi")
    }

    external fun nativeVersion(): String
    external fun nativeCheckConfig(config: String)
    external fun nativeCreate(config: String, callbacks: PlatformCallbacks?): Long
    external fun nativeStart(handle: Long)
    external fun nativeStop(handle: Long)
    external fun nativeReload(handle: Long, config: String)
    external fun nativeDestroy(handle: Long)
    external fun nativeSelectOutbound(handle: Long, group: String, member: String)
    external fun nativeUrlTest(handle: Long, group: String): String
    external fun nativeSetClashMode(handle: Long, mode: String)
    external fun nativeClashMode(handle: Long): String
    external fun nativeGroups(handle: Long): String
    external fun nativeOutbounds(handle: Long): String
    external fun nativeProviders(handle: Long): String
    external fun nativeRefreshProvider(handle: Long, tag: String)
    external fun nativeProviderHealthCheck(handle: Long, tag: String): String
    external fun nativeRuleSets(handle: Long): String
    external fun nativeRefreshRuleSet(handle: Long, tag: String)
    external fun nativeConnections(handle: Long): String
    external fun nativeCloseConnection(handle: Long, id: String)
    external fun nativeCloseConnections(handle: Long)
    external fun nativeStatus(handle: Long): String
    external fun nativeClearLogs(handle: Long)
    external fun nativeUpdateHostEnvironment(handle: Long, json: String)
    external fun nativeRefreshPlatformState(handle: Long)
    external fun nativeUpdateDefaultInterface(
        handle: Long,
        name: String,
        index: Int,
        type: Int,
        expensive: Boolean,
        constrained: Boolean,
    )

    external fun nativeSetWorkingDirectory(handle: Long, directory: String)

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
     */
    external fun nativeSetVpnLifecycle(handle: Long, state: Int, routesWithdrawn: Boolean)

    // SBR ui_* config transforms (kernel ffi sbffi_ui_*).
    external fun nativeUiDefaultConfig(): String
    external fun nativeUiParseNodes(content: String): String
    external fun nativeUiAddConfigNodes(config: String, nodes: String, defaultProfile: Boolean): String
    external fun nativeUiSetConfigNode(config: String, tag: String, node: String): String
    external fun nativeUiRemoveConfigNodes(config: String, tags: String, defaultProfile: Boolean): String
    external fun nativeUiPreserveConfigNodes(previous: String, edited: String): String
    external fun nativeUiApplySubscriptionNodes(config: String, subscription: String, previousTags: String, defaultProfile: Boolean): String
    external fun nativeUiRetainSubscriptionNodes(config: String, tags: String): String
    external fun nativeUiApplyProviderSubscription(config: String, provider: String, groups: String): String
    external fun nativeUiRemoveProviderSubscription(config: String, tag: String): String
    external fun nativeUiListConfigProviders(config: String): String
    external fun nativeUiSetLanProxyEnabled(config: String, enabled: Boolean, initialPort: Int): String
    external fun nativeUiDecodeProfileContent(data: ByteArray): String
    external fun nativeUiWarpTaskCreate(): Long
    external fun nativeUiWarpTaskRegister(task: Long, name: String, httpVersion: Int): String
    external fun nativeUiWarpTaskRegisterWireGuard(task: Long, name: String): String
    external fun nativeUiWarpTaskClose(task: Long)
    external fun nativeUiWarpTaskDestroy(task: Long)
}
