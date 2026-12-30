package io.nekohasekai.libbox

import android.net.Network
import android.os.ParcelFileDescriptor
import android.util.Log
import com.sbr.box.core.PlatformCallbacks
import com.sbr.box.core.SingBoxNative
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.bg.DefaultNetworkMonitor
import java.net.InetAddress
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Process-wide bridge between the libbox-shaped shim and the Rust
 * kernel. SBR is same-process, so the "command server" is just the
 * one live Rust service handle and "command clients" subscribe to
 * snapshot polling + push callbacks in-process. No gRPC/IPC.
 *
 * Threading rules (kernel contract):
 * - Blocking native calls run on background threads (callers do).
 * - PlatformCallbacks must not synchronously call native snapshot/
 *   control methods (native service lock is held across them);
 *   pushes are fanned out to subscribers directly, and anything
 *   needing a snapshot is queued on [pushExecutor].
 * - After stop, snapshot polling must not run: the kernel lazily
 *   recreates an empty engine for snapshot calls on a stopped
 *   service. Pollers check [running] before every snapshot.
 */
internal object RustCore {
    private const val TAG = "RustCore"
    private val logRevision = java.util.concurrent.atomic.AtomicLong()

    @Volatile
    var activeServer: CommandServer? = null

    // The default-interface publisher is the only producer. Superseded
    // generations are stale, so retain the newest work during native stalls.
    val pushExecutor = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(8),
        java.util.concurrent.ThreadFactory { task ->
            Thread(task, "rust-core-push").apply { isDaemon = true }
        },
        ThreadPoolExecutor.DiscardOldestPolicy(),
    )

    internal interface Subscriber {
        fun onClashMode(mode: String) {}
        fun onSelect(group: String, member: String) {}
        fun onLogsCleared() {}
        fun onServiceStopped() {}
    }

    private val subscribers = CopyOnWriteArrayList<Subscriber>()

    fun subscribe(subscriber: Subscriber) {
        subscribers.addIfAbsent(subscriber)
    }

    fun unsubscribe(subscriber: Subscriber) {
        subscribers.remove(subscriber)
    }

    // Callback threads must never call back into the kernel. Only signal a change.
    internal fun dispatchLog(level: Int, message: String) {
        Log.i(TAG, "[$level] $message")
        logRevision.incrementAndGet()
    }

    fun readLogs(server: CommandServer, since: Long): JSONObject {
        val handle = server.requireRunningHandle()
        val version = logRevision.get()
        return LogTail.snapshot(version, since, server.logLevel) {
            SingBoxNative.nativeLogs(handle)
        }
    }

    internal fun dispatchClashMode(mode: String) {
        for (subscriber in subscribers) runCatching { subscriber.onClashMode(mode) }
    }

    internal fun dispatchSelect(group: String, member: String) {
        for (subscriber in subscribers) runCatching { subscriber.onSelect(group, member) }
    }

    internal fun dispatchLogsCleared() {
        logRevision.incrementAndGet()
        for (subscriber in subscribers) runCatching { subscriber.onLogsCleared() }
    }

    internal fun dispatchServiceStopped() {
        for (subscriber in subscribers) runCatching { subscriber.onServiceStopped() }
    }

    fun requireServer(): CommandServer =
        activeServer ?: throw IllegalStateException("service is not started")

    /** VPN lifecycle codes for the kernel R5 protect gate. */
    object VpnLifecycle {
        const val STARTING = 1
        const val RUNNING = 2
        const val STOPPING = 3
        const val STOPPED = 4
        const val REVOKED = 5
    }

    /**
     * Report a VPN lifecycle transition to the kernel protect
     * gate. Never throws into lifecycle paths: a kernel build
     * without the symbol logs loudly (gate unavailable, legacy
     * protect behaviour) instead of crashing the service.
     */
    /**
     * Report for one generation's server. A report from an older
     * generation must never land on a newer generation's kernel
     * globals (the restart-no-network race): if a different
     * server is now active, the report is stale and dropped.
     * When no server is active (teardown already destroyed the
     * handle), the report goes to the global gate with handle 0
     * so routes-withdrawn is still confirmed.
     *
     * The report is tagged with the kernel generation captured
     * on [server] (from its start/reload/stop result or
     * service.status), so the kernel itself also ignores a
     * late report from a superseded generation that slips past
     * the identity check above (e.g. issued after destroy,
     * when no server is active to compare against). Only the
     * scoped server's generation is used, never the active
     * server's: borrowing a newer generation would tag an old
     * report as current and have it applied. Unknown
     * generation (0: old kernel, or a report issued before the
     * start/reload result could be captured, such as openTun
     * RUNNING) goes untagged and is still applied -- the
     * legacy behaviour.
     */
    fun reportVpnLifecycle(state: Int, routesWithdrawn: Boolean, server: CommandServer? = null) {
        val active = activeServer
        if (server != null && active != null && active !== server) {
            Log.w(TAG, "Dropping stale VPN lifecycle report state=$state for superseded server")
            return
        }
        if (server == null && active != null) {
            // An unscoped report while a server is active is a
            // late report from a generation that never owned
            // (or no longer owns) that server. Borrowing the
            // active handle with generation 0 would apply it
            // untagged to the current generation, bypassing
            // the kernel's stale-generation check. The owning
            // generation's teardown/settle re-reports scoped.
            Log.w(TAG, "Dropping unscoped VPN lifecycle report state=$state while a server is active")
            return
        }
        val handle = server?.handle ?: 0L
        val generation = server?.kernelGeneration() ?: 0L
        runCatching {
            SingBoxNative.nativeSetVpnLifecycle(handle, state, routesWithdrawn, generation)
        }.onFailure {
            val outcome = if (it is com.sbr.box.core.VpnReportRejected) "rejected" else "unconfirmed"
            val line = "VPN lifecycle $outcome state=$state generation=$generation"
            Log.w(TAG, line)
            runCatching { dispatchLog(2, line) }
        }
    }

    /** Configured log level (0 panic .. 6 trace) from the running config, default info. */
    fun configuredLogLevel(config: String?): Int {
        // Kernel default with no log.level is trace (common/log.rs);
        // defaulting to info here silently filtered debug/trace.
        if (config.isNullOrEmpty()) return 6
        val level = runCatching {
            JSONObject(config).optJSONObject("log")?.optString("level").orEmpty()
        }.getOrDefault("")
        return logLevel(level)
    }

    internal fun logLevel(level: String): Int =
        when (level.lowercase()) {
            "panic" -> 0
            "fatal" -> 1
            "error" -> 2
            "warn", "warning" -> 3
            "debug" -> 5
            "trace" -> 6
            "info" -> 4
            else -> 6
        }
}

/**
 * Adapts the client's PlatformInterface to the Rust
 * PlatformCallbacks. Every method is called on a kernel worker
 * thread; none of them call back into native code.
 */
internal class PlatformCallbacksAdapter(
    private val platform: PlatformInterface,
    private val server: CommandServer,
) : PlatformCallbacks {

    private val protectFailures = java.util.concurrent.atomic.AtomicInteger(0)
    private val protectCalls = java.util.concurrent.atomic.AtomicInteger(0)

    override fun protectSocket(fd: Int, destination: String?): Boolean {
        // Fail closed: no platform protect control means the
        // socket is NOT protected. Returning true here (the old
        // behaviour) let dials leak into the TUN while the
        // kernel believed they were protected. Proxy/no-TUN
        // mode never reaches here: the lifecycle gate allows
        // direct egress only after routes-withdrawn is
        // reported, without consulting protect.
        if (!platform.usePlatformAutoDetectInterfaceControl()) return false
        // Synchronous Binder call (VpnService.protect) on a kernel
        // worker thread, before connect. Time it: a slow/blocking
        // protect stalls every dial on that worker, and success
        // was previously invisible in logs, so "is protect even
        // running for TCP?" could not be answered from a log.
        val started = System.nanoTime()
        // LAN destination: explicitly bind the socket to the
        // network holding its connected route BEFORE protect.
        // protect() alone pins the socket to the default
        // network (netd FwmarkServer: explicitlySelected=false
        // -> getDefaultNetwork()), so a same-subnet host is
        // unreachable whenever the default network is cellular
        // while public destinations work -- the 2026-12-22
        // iperf3-to-Mac failure in direct mode. An explicit
        // bindSocket selection is not overridden by protect.
        bindLanNetwork(fd, destination)
        val ok = runCatching {
            platform.autoDetectInterfaceControl(fd)
        }.getOrElse {
            Log.w("RustCore", "protectSocket($fd) failed", it)
            false
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val call = protectCalls.incrementAndGet()
        if (call <= 3 || elapsedMs >= 100) {
            Log.i("RustCore", "protectSocket#$call fd=$fd ok=$ok ${elapsedMs}ms")
            if (elapsedMs >= 100) {
                RustCore.dispatchLog(3, "rust-core: protectSocket slow fd=$fd ok=$ok ${elapsedMs}ms")
            }
        }
        if (!ok && protectFailures.incrementAndGet() <= 5) {
            RustCore.dispatchLog(2, "rust-core: protectSocket failed fd=$fd (dial blocked, fail-closed)")
        }
        return ok
    }

    /**
     * Bind [fd] to the network whose connected (non-default)
     * route contains the private/link-local [destination].
     * Public destinations keep the default-network behaviour
     * (node dials must stay free to use cellular). Best
     * effort: any failure is logged and protect still runs,
     * degrading to the previous behaviour instead of failing
     * the dial here.
     */
    private fun bindLanNetwork(fd: Int, destination: String?) {
        if (destination.isNullOrEmpty()) return
        runCatching {
            val address = InetAddress.getByName(destination)
            if (!address.isSiteLocalAddress && !address.isLinkLocalAddress) return
            val connectivity = Application.connectivity
            var best: Network? = null
            var bestPrefix = -1
            for (network in connectivity.allNetworks) {
                val properties = connectivity.getLinkProperties(network) ?: continue
                for (route in properties.routes) {
                    val prefix = route.destination
                    if (prefix.prefixLength == 0) continue
                    if (prefix.address.javaClass != address.javaClass) continue
                    if (prefix.contains(address) && prefix.prefixLength > bestPrefix) {
                        best = network
                        bestPrefix = prefix.prefixLength
                    }
                }
            }
            val network = best ?: run {
                Log.w("RustCore", "bindLanNetwork: no network route contains $destination")
                return
            }
            // fromFd dups the fd; binding the dup binds the
            // shared socket, and closing the dup afterwards
            // leaves the kernel's fd untouched.
            ParcelFileDescriptor.fromFd(fd).use { dup ->
                network.bindSocket(dup.fileDescriptor)
            }
            Log.i("RustCore", "bindLanNetwork fd=$fd dst=$destination network=$network")
        }.onFailure {
            Log.w("RustCore", "bindLanNetwork fd=$fd dst=$destination failed", it)
            RustCore.dispatchLog(3, "rust-core: LAN network bind failed dst=$destination: ${it.message}")
        }
    }

    override fun openTun(tag: String, optionsJson: String): Int {
        val options = parseTunOptions(optionsJson)
        // VPNService returns the ParcelFileDescriptor's fd;
        // the kernel dups it and owns only the dup, while
        // BoxService keeps and closes the original handle.
        // Log the failure here: the JNI callback swallows
        // the exception into a bare code 1, which made
        // restart-after-stop failures undiagnosable.
        return try {
            platform.openTun(options)
        } catch (error: Throwable) {
            Log.e("RustCore", "openTun failed tag=$tag", error)
            RustCore.dispatchLog(2, "rust-core: openTun failed: ${error.message}")
            throw error
        }
    }

    override fun getInterfacesJson(): String? = runCatching {
        val array = JSONArray()
        // Mark the monitor-selected default interface: several
        // interfaces can be up at once (Wi-Fi + cellular), and
        // the kernel derives network_type from this mark during
        // its pre-start platform refresh (cold start).
        val defaultName = DefaultNetworkMonitor.currentDefaultInterface()?.name
        val iterator = platform.getInterfaces()
        while (iterator.hasNext()) {
            val iface = iterator.next()
            array.put(
                JSONObject()
                    .put("index", iface.index)
                    .put("mtu", iface.mtu)
                    .put("name", iface.name ?: "")
                    .put("addresses", JSONArray(iface.addresses?.drain().orEmpty()))
                    .put("flags", iface.flags)
                    .put("type", iface.type)
                    .put("dns_server", JSONArray(iface.dnsServer?.drain().orEmpty()))
                    .put("dns_search_domain", JSONArray(iface.dnsSearchDomain?.drain().orEmpty()))
                    .put("gateway", JSONArray(iface.gateway?.drain().orEmpty()))
                    .put("metered", iface.metered)
                    .put("default", iface.name != null && iface.name == defaultName),
            )
        }
        array.toString()
    }.getOrElse {
        Log.w("RustCore", "getInterfaces failed", it)
        null
    }

    override fun readWifiState(): Array<String>? = runCatching {
        platform.readWIFIState()?.let { arrayOf(it.ssid, it.bssid) }
    }.getOrNull()

    override fun findConnectionOwnerJson(
        ipProtocol: Int,
        source: String,
        sourcePort: Int,
        destination: String,
        destinationPort: Int,
    ): String? = runCatching {
        val owner = platform.findConnectionOwner(ipProtocol, source, sourcePort, destination, destinationPort)
        JSONObject()
            .put("user_id", owner.userId)
            .put("user_name", owner.userName)
            .put("process_path", owner.processPath)
            .put("package_names", JSONArray(owner.androidPackageNames()))
            .toString()
    }.getOrElse {
        // Unknown owner is a normal outcome (kernel treats null as
        // no process info); the client already logged it.
        null
    }

    override fun sendNotification(
        identifier: String,
        typeName: String,
        typeId: Int,
        title: String,
        body: String,
        openUrl: String,
    ): Boolean = runCatching {
        platform.sendNotification(
            Notification().apply {
                this.identifier = identifier
                this.typeName = typeName
                this.typeID = typeId
                this.title = title
                this.body = body
                this.openURL = openUrl
            },
        )
        true
    }.getOrDefault(false)

    override fun clearDnsCache() {
        runCatching { platform.clearDNSCache() }
    }

    override fun localDnsRaw(): Boolean? =
        runCatching { platform.localDNSTransport()?.raw() }.getOrNull()

    override fun localDnsExchange(query: ByteArray): ByteArray? {
        val transport = runCatching { platform.localDNSTransport() }.getOrNull() ?: return null
        var answer: ByteArray? = null
        val ctx = object : ExchangeContext {
            override fun onCancel(handler: () -> Unit) {}
            override fun success(result: String) {}
            override fun rawSuccess(result: ByteArray) { answer = result }
            override fun errorCode(code: Int) {}
            override fun errnoCode(code: Int) {}
        }
        return runCatching { transport.exchange(ctx, query); answer }.getOrNull()
    }

    override fun localDnsLookup(network: String, domain: String): String? {
        val transport = runCatching { platform.localDNSTransport() }.getOrNull() ?: return null
        var answer: String? = null
        val ctx = object : ExchangeContext {
            override fun onCancel(handler: () -> Unit) {}
            override fun success(result: String) { answer = result }
            override fun rawSuccess(result: ByteArray) {}
            override fun errorCode(code: Int) {}
            override fun errnoCode(code: Int) {}
        }
        return runCatching { transport.lookup(ctx, network, domain); answer }.getOrNull()
    }

    override fun onLog(level: Int, message: String) {
        RustCore.dispatchLog(level, message)
    }

    override fun onClashMode(mode: String) {
        server.noteClashMode(mode)
        RustCore.dispatchClashMode(mode)
    }

    override fun onSelect(group: String, member: String) {
        RustCore.dispatchSelect(group, member)
    }

    private fun parseTunOptions(json: String): TunOptions {
        val root = JSONObject(json)
        fun prefixes(key: String): List<RoutePrefix> {
            val array = root.optJSONArray(key) ?: return emptyList()
            return (0 until array.length()).mapNotNull { index ->
                val text = array.optString(index)
                val slash = text.lastIndexOf('/')
                if (slash <= 0) {
                    null
                } else {
                    val prefix = text.substring(slash + 1).toIntOrNull() ?: return@mapNotNull null
                    RoutePrefix(text.substring(0, slash), prefix)
                }
            }
        }

        fun strings(key: String): List<String> {
            val array = root.optJSONArray(key) ?: return emptyList()
            return (0 until array.length()).map { array.optString(it) }.filter { it.isNotEmpty() }
        }

        val address = prefixes("address")
        val inet4 = address.filter { !it.address().contains(':') }
        val inet6 = address.filter { it.address().contains(':') }
        val routeAddress = prefixes("route_address")
        val routeExclude = prefixes("route_exclude_address")
        val dnsMode = root.optString("dns_mode", "disabled")
        // dns_address entries may carry a port (host:port); the
        // Android builder wants bare addresses.
        val rawDnsServers = strings("dns_address").map { entry ->
            val trimmed = entry.trim().removePrefix("[").removeSuffix("]")
            if (trimmed.count { it == ':' } == 1) trimmed.substringBefore(':') else trimmed
        }
        // Official libbox dnsServerAddress returns the hijack
        // addresses (tun address + 1) when dns_address is unset;
        // the Rust ffi passes the raw empty list, so synthesize
        // here or Builder.addDnsServer is never called and Android
        // gives apps no DNS server at all.
        val dnsServers = if (rawDnsServers.isNotEmpty() || dnsMode == "disabled") {
            rawDnsServers
        } else {
            listOfNotNull(
                inet4.firstOrNull()?.let { nextAddress(it) },
                inet6.firstOrNull()?.let { nextAddress(it) },
            )
        }
        RustCore.dispatchLog(
            4,
            "rust-core: openTun dns_mode=$dnsMode dns_servers=$dnsServers " +
                "address=${address.map { it.address() + "/" + it.prefix() }} " +
                "auto_route=${root.optBoolean("auto_route", false)}",
        )
        return TunOptions(
            mtu = root.optInt("effective_mtu", root.optInt("mtu", 9000)).takeIf { it > 0 } ?: 9000,
            inet4 = inet4,
            inet6 = inet6,
            autoRoute = root.optBoolean("auto_route", false),
            dnsModeValue = dnsMode,
            dnsServers = dnsServers,
            inet4Routes = routeAddress.filter { !it.address().contains(':') },
            inet6Routes = routeAddress.filter { it.address().contains(':') },
            inet4ExcludeRoutes = routeExclude.filter { !it.address().contains(':') },
            inet6ExcludeRoutes = routeExclude.filter { it.address().contains(':') },
            includePackages = strings("include_package"),
            excludePackages = strings("exclude_package"),
            isHTTPProxyEnabled = root.optBoolean("http_proxy_enabled", false),
            httpProxyServer = root.optString("http_proxy_server", ""),
            httpProxyServerPort = root.optInt("http_proxy_server_port", 0),
            httpProxyBypassDomains = strings("http_proxy_bypass_domain"),
        )
    }
}

/** Next address inside a tun prefix (hijack DNS address). */
private fun nextAddress(prefix: RoutePrefix): String? {
    val address = prefix.address()
    return runCatching {
        val bytes = java.net.InetAddress.getByName(address).address
        var carry = 1
        for (index in bytes.indices.reversed()) {
            val value = (bytes[index].toInt() and 0xff) + carry
            bytes[index] = (value and 0xff).toByte()
            carry = value shr 8
            if (carry == 0) break
        }
        if (carry != 0) null else java.net.InetAddress.getByAddress(bytes).hostAddress
    }.getOrNull()
}

/** Snapshot JSON helpers shared by CommandServer/CommandClient. */
internal object Snapshots {
    fun groups(handle: Long): List<OutboundGroup> = groupsFromJson(
        JSONArray(SingBoxNative.nativeGroups(handle)),
        runCatching { JSONArray(SingBoxNative.nativeOutbounds(handle)) }.getOrNull(),
    )

    /** Parse groups from snapshot JSON (direct native or core IPC). */
    fun groupsFromJson(array: JSONArray, outbounds: JSONArray?): List<OutboundGroup> {
        val outboundsByTag = outbounds?.let {
            (0 until it.length()).associate { index ->
                val item = it.getJSONObject(index)
                item.optString("tag") to item.optString("type")
            }
        } ?: emptyMap()
        return (0 until array.length()).map { index ->
            val group = array.getJSONObject(index)
            val members = group.optJSONArray("members") ?: JSONArray()
            OutboundGroup().apply {
                tag = group.optString("tag")
                type = group.optString("type")
                selectable = type == "selector"
                selected = group.optString("selected", "")
                isExpand = false
                itemList = (0 until members.length()).map { memberIndex ->
                    val member = members.getJSONObject(memberIndex)
                    val memberTag = member.optString("tag")
                    OutboundGroupItem().apply {
                        this.tag = memberTag
                        this.type = outboundsByTag[memberTag] ?: ""
                        urlTestDelay = if (member.isNull("delay_ms")) 0 else member.optInt("delay_ms", 0)
                        urlTestTime = 0
                    }
                }
            }
        }
    }

    fun outbounds(handle: Long): List<OutboundGroupItem> =
        outboundsFromJson(JSONArray(SingBoxNative.nativeOutbounds(handle)))

    fun outboundsFromJson(array: JSONArray): List<OutboundGroupItem> {
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            OutboundGroupItem().apply {
                tag = item.optString("tag")
                type = item.optString("type")
            }
        }
    }

    fun status(handle: Long, previous: StatusMessage?): StatusMessage =
        statusFromJson(JSONObject(SingBoxNative.nativeStatus(handle)), previous)

    fun statusFromJson(root: JSONObject, previous: StatusMessage?): StatusMessage {
        val up = root.optLong("traffic_up", 0)
        val down = root.optLong("traffic_down", 0)
        return StatusMessage().apply {
            connectionsIn = root.optInt("connections", 0)
            connectionsOut = root.optInt("connections", 0)
            trafficAvailable = true
            uplinkTotal = up
            downlinkTotal = down
            // Snapshot totals only; per-second rates are the delta
            // since the previous poll (poll interval is 1s).
            uplink = if (previous == null) 0 else (up - previous.uplinkTotal).coerceAtLeast(0)
            downlink = if (previous == null) 0 else (down - previous.downlinkTotal).coerceAtLeast(0)
        }
    }

    fun connections(handle: Long): List<Connection> =
        connectionsFromJson(JSONArray(SingBoxNative.nativeConnections(handle)))

    fun connectionsFromJson(array: JSONArray): List<Connection> {
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val host = item.optString("host", "")
            val port = item.optInt("destination_port", 0)
            val outbound = item.optString("outbound", "")
            Connection().apply {
                id = item.optString("id", "")
                inbound = item.optString("inbound", "")
                network = item.optString("network", "")
                source = item.optString("source", "")
                domain = if (isIpLiteral(host)) "" else host
                destination = if (port > 0) "$host:$port" else host
                createdAt = item.optLong("start", 0) * 1000
                uplink = item.optLong("upload", 0)
                downlink = item.optLong("download", 0)
                uplinkTotal = uplink
                downlinkTotal = downlink
                this.outbound = outbound
                chainList = if (outbound.isEmpty()) emptyList() else listOf(outbound)
                processInfo = resolveProcessInfo(item, network)
            }
        }
    }

    // Connection-owner cache by connection id (bounded LRU).
    // processInfo was never filled, so connection icons were
    // letter placeholders and traffic app ranking was all
    // "unknown". Resolve UID via ConnectivityManager with the
    // real destination IP exported by the kernel, then map UID
    // to packages. Failures cache as null for this connection.
    private val processInfoCache =
        object : LinkedHashMap<String, ProcessInfo?>(64, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, ProcessInfo?>,
            ): Boolean = size > 512
        }

    private fun resolveProcessInfo(item: JSONObject, network: String): ProcessInfo? {
        val id = item.optString("id", "")
        synchronized(processInfoCache) {
            if (processInfoCache.containsKey(id)) return processInfoCache[id]
        }
        val resolved = runCatching {
            val processPath = item.optString("process_path", "")
            val sourceIp = item.optString("source_ip", "")
            val sourcePort = item.optInt("source_port", 0)
            val destIp = item.optString("destination_ip", "")
            val destPort = item.optInt("destination_port", 0)
            var uid = item.optInt("user_id", -1)
            val kernelPackage = item.optString("package_name", "")
            var packages = if (kernelPackage.isNotEmpty()) {
                listOf(kernelPackage)
            } else {
                emptyList()
            }
            if (packages.isEmpty() &&
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
                sourceIp.isNotEmpty() && sourcePort > 0 &&
                destIp.isNotEmpty() && destPort > 0
            ) {
                val protocol = if (network.equals("udp", true)) 17 else 6
                uid = Application.connectivity.getConnectionOwnerUid(
                    protocol,
                    java.net.InetSocketAddress(sourceIp, sourcePort),
                    java.net.InetSocketAddress(destIp, destPort),
                )
                if (uid > 0) {
                    packages = io.nekohasekai.sfa.vendor.PackageQueryManager
                        .getPackagesForUid(uid)
                }
            }
            if (packages.isEmpty() && processPath.isEmpty()) {
                null
            } else {
                ProcessInfo().apply {
                    userID = uid
                    userName = packages.firstOrNull() ?: ""
                    this.processPath = processPath
                    packageNameList = packages
                }
            }
        }.getOrNull()
        synchronized(processInfoCache) { processInfoCache[id] = resolved }
        return resolved
    }

    private fun isIpLiteral(host: String): Boolean {
        if (host.contains(':')) return true
        val parts = host.split('.')
        return parts.size == 4 && parts.all { part -> part.isNotEmpty() && part.all { it.isDigit() } }
    }
}