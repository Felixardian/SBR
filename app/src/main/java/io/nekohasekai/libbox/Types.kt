package io.nekohasekai.libbox

import com.sbr.box.core.SingBoxNative
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Kotlin shim for the gomobile libbox surface the SBR client uses.
 *
 * The Rust test package replaces libbox.aar (Go) with the Rust
 * kernel (sing-box-rust) over JNI. This package keeps the exact
 * type/method names the client already calls; implementations live
 * in Libbox.kt / CommandServer.kt / CommandClient.kt and delegate
 * to com.sbr.box.core.SingBoxNative. Surfaces the Rust JNI layer
 * does not expose yet (remote command, STUN/Tailscale status,
 * shell/bridge/auto-redirect
 * sessions, ...) throw [Unsupported] with an explicit message
 * instead of silently pretending to work.
 */
internal fun unsupported(feature: String): Nothing =
    throw IllegalStateException("Rust 测试包暂不支持$feature，等 ui_* 补齐")

// ------------------------------------------------------------------
// Iterators (gomobile shape: len/hasNext/next)
// ------------------------------------------------------------------

interface StringIterator {
    fun len(): Int
    fun hasNext(): Boolean
    fun next(): String
}

interface Int32Iterator {
    fun len(): Int
    fun hasNext(): Boolean
    fun next(): Int
}

interface LogIterator {
    fun hasNext(): Boolean
    fun next(): LogEntry
}

interface ConnectionIterator {
    fun hasNext(): Boolean
    fun next(): Connection
}

interface OutboundGroupIterator {
    fun hasNext(): Boolean
    fun next(): OutboundGroup
}

interface OutboundGroupItemIterator {
    fun hasNext(): Boolean
    fun next(): OutboundGroupItem
}

interface NetworkInterfaceIterator {
    fun hasNext(): Boolean
    fun next(): NetworkInterface
}

interface NeighborEntryIterator {
    fun hasNext(): Boolean
    fun next(): NeighborEntry
}

interface RoutePrefixIterator {
    fun hasNext(): Boolean
    fun next(): RoutePrefix
}

internal class ListStringIterator(private val items: List<String>) : StringIterator {
    private var index = 0
    override fun len(): Int = items.size
    override fun hasNext(): Boolean = index < items.size
    override fun next(): String = items[index++]
}

internal fun StringIterator.drain(): List<String> {
    val out = mutableListOf<String>()
    while (hasNext()) out.add(next())
    return out
}

internal class ListIterator<T>(private val items: List<T>) {
    private var index = 0
    fun hasNext(): Boolean = index < items.size
    fun next(): T = items[index++]
}

// ------------------------------------------------------------------
// Plain option / value types
// ------------------------------------------------------------------

class StringBox {
    var value: String = ""
    constructor()
    constructor(value: String) {
        this.value = value
    }
}

class SetupOptions {
    var basePath: String = ""
    var workingPath: String = ""
    var tempPath: String = ""
    var fixAndroidStack: Boolean = false
    var logMaxLines: Int = 0
    var debug: Boolean = false
    var crashReportSource: String = ""
    var appVersion: String = ""
    var appMarketingVersion: String = ""
    var oomKillerEnabled: Boolean = false
    var oomKillerDisabled: Boolean = false
    var oomMemoryLimit: Long = 0
    var powerReportEnabled: Boolean = false
    var platformMetadata: String = ""
}

class OverrideOptions {
    var includePackage: StringIterator? = null
    var excludePackage: StringIterator? = null
}

class RemoteConnectionOptions {
    private var url: String = ""
    var secret: String = ""
    fun setURL(url: String) {
        this.url = url
    }

    fun getURL(): String = url
}

class CommandClientOptions {
    internal val commands = mutableListOf<Long>()
    var statusInterval: Long = 0
    fun addCommand(command: Long) {
        commands.add(command)
    }
}

class Notification {
    var identifier: String = ""
    var typeName: String = ""
    var typeID: Int = 0
    var title: String = ""
    var subtitle: String = ""
    var body: String = ""
    var openURL: String = ""
}

class SystemProxyStatus {
    var available: Boolean = false
    var enabled: Boolean = false
}

class WIFIState(val ssid: String, val bssid: String)

class ConnectionOwner {
    var userId: Int = -1
    var userName: String = ""
    var processPath: String = ""
    private var packageNames: List<String> = emptyList()
    fun setAndroidPackageNames(names: StringIterator) {
        packageNames = names.drain()
    }

    fun androidPackageNames(): List<String> = packageNames
}

class PlatformUser {
    var username: String = ""
    var uid: Int = 0
    var gid: Int = 0
    var homeDir: String = ""
}

class NetworkInterface {
    var index: Int = 0
    var mtu: Int = 0
    var name: String? = null
    var addresses: StringIterator? = null
    var flags: Int = 0
    var type: Long = 0
    var dnsServer: StringIterator? = null
    var dnsSearchDomain: StringIterator? = null
    var gateway: StringIterator? = null
    var metered: Boolean = false
}

class NeighborEntry {
    var address: String = ""
    var macAddress: String = ""
    var hostname: String = ""
}

class RoutePrefix internal constructor(private val address: String, private val prefix: Int) {
    fun address(): String = address
    fun prefix(): Int = prefix
}

/**
 * TUN options handed to PlatformInterface.openTun. Iterator
 * properties return a fresh iterator on every access (the client
 * consumes inet4Address for addAddress and then re-reads it to
 * decide the default route).
 */
class TunOptions internal constructor(
    val mtu: Int,
    private val inet4: List<RoutePrefix>,
    private val inet6: List<RoutePrefix>,
    val autoRoute: Boolean,
    dnsModeValue: String,
    private val dnsServers: List<String>,
    private val inet4Routes: List<RoutePrefix>,
    private val inet6Routes: List<RoutePrefix>,
    private val inet4ExcludeRoutes: List<RoutePrefix>,
    private val inet6ExcludeRoutes: List<RoutePrefix>,
    private val includePackages: List<String>,
    private val excludePackages: List<String>,
    val isHTTPProxyEnabled: Boolean,
    val httpProxyServer: String,
    val httpProxyServerPort: Int,
    private val httpProxyBypassDomains: List<String>,
) {
    val inet4Address: RoutePrefixIterator get() = RoutePrefixListIterator(inet4)
    val inet6Address: RoutePrefixIterator get() = RoutePrefixListIterator(inet6)
    val dnsMode: StringBox = StringBox(dnsModeValue)
    val dnsServerAddress: StringIterator get() = ListStringIterator(dnsServers)
    val inet4RouteAddress: RoutePrefixIterator get() = RoutePrefixListIterator(inet4Routes)
    val inet6RouteAddress: RoutePrefixIterator get() = RoutePrefixListIterator(inet6Routes)
    val inet4RouteExcludeAddress: RoutePrefixIterator get() = RoutePrefixListIterator(inet4ExcludeRoutes)
    val inet6RouteExcludeAddress: RoutePrefixIterator get() = RoutePrefixListIterator(inet6ExcludeRoutes)
    // Pre-Android-13 route ranges: same lists, no exclude support.
    val inet4RouteRange: RoutePrefixIterator get() = RoutePrefixListIterator(inet4Routes)
    val inet6RouteRange: RoutePrefixIterator get() = RoutePrefixListIterator(inet6Routes)
    val includePackage: StringIterator get() = ListStringIterator(includePackages)
    val excludePackage: StringIterator get() = ListStringIterator(excludePackages)
    val httpProxyBypassDomain: StringIterator get() = ListStringIterator(httpProxyBypassDomains)

    private class RoutePrefixListIterator(private val items: List<RoutePrefix>) : RoutePrefixIterator {
        private var index = 0
        override fun hasNext(): Boolean = index < items.size
        override fun next(): RoutePrefix = items[index++]
    }
}

class BridgeOptions {
    var bridgeName: String = ""
    var mtu: Int = 0
    var inet4Port: String = ""
    var inet6Port: String = ""
    var ruleIndex: Int = 0
    var routeTable: Int = 0
}

// ------------------------------------------------------------------
// Command stream model types
// ------------------------------------------------------------------

class LogEntry {
    var level: Int = 0
    var message: String = ""
    constructor()
    constructor(level: Int, message: String) {
        this.level = level
        this.message = message
    }
}

class StatusMessage {
    var memory: Long = 0
    var goroutines: Int = 0
    var connectionsIn: Int = 0
    var connectionsOut: Int = 0
    var trafficAvailable: Boolean = false
    var uplink: Long = 0
    var downlink: Long = 0
    var uplinkTotal: Long = 0
    var downlinkTotal: Long = 0
}

class OutboundGroupItem {
    var tag: String = ""
    var type: String = ""
    var urlTestTime: Long = 0
    var urlTestDelay: Int = 0
}

class OutboundGroup {
    var tag: String = ""
    var type: String = ""
    var selectable: Boolean = false
    var selected: String = ""
    var isExpand: Boolean = false
    internal var itemList: List<OutboundGroupItem> = emptyList()
    val items: OutboundGroupItemIterator
        get() {
            val delegate = ListIterator(itemList)
            return object : OutboundGroupItemIterator {
                override fun hasNext(): Boolean = delegate.hasNext()
                override fun next(): OutboundGroupItem = delegate.next()
            }
        }
}

class ProcessInfo {
    var processID: Long = 0
    var userID: Int = 0
    var userName: String? = null
    var processPath: String? = null
    internal var packageNameList: List<String> = emptyList()
    fun packageNames(): StringIterator = ListStringIterator(packageNameList)
}

class Connection {
    var id: String = ""
    var inbound: String = ""
    var inboundType: String = ""
    var ipVersion: Int = 0
    var network: String = ""
    var source: String = ""
    var destination: String = ""
    var domain: String = ""
    var protocol: String = ""
    var user: String = ""
    var fromOutbound: String = ""
    var createdAt: Long = 0
    var closedAt: Long = 0
    var uplink: Long = 0
    var downlink: Long = 0
    var uplinkTotal: Long = 0
    var downlinkTotal: Long = 0
    var rule: String = ""
    var outbound: String = ""
    var outboundType: String = ""
    var processInfo: ProcessInfo? = null
    internal var chainList: List<String> = emptyList()
    fun chain(): StringIterator = ListStringIterator(chainList)
    fun displayDestination(): String = if (domain.isNotEmpty()) domain else destination
}

class ConnectionEvent {
    var type: Int = 0
    var id: String = ""
    var connection: Connection? = null
    var uplinkDelta: Long = 0
    var downlinkDelta: Long = 0
    var closedAt: Long = 0
}

interface ConnectionEventIterator {
    fun hasNext(): Boolean
    fun next(): ConnectionEvent
}

class ConnectionEvents internal constructor(
    val reset: Boolean,
    private val events: List<ConnectionEvent>,
) {
    fun iterator(): ConnectionEventIterator {
        val delegate = ListIterator(events)
        return object : ConnectionEventIterator {
            override fun hasNext(): Boolean = delegate.hasNext()
            override fun next(): ConnectionEvent = delegate.next()
        }
    }
}

// ------------------------------------------------------------------
// Platform interface (implemented by the client)
// ------------------------------------------------------------------

interface InterfaceUpdateListener {
    fun updateDefaultInterface(interfaceName: String, interfaceIndex: Int, isExpensive: Boolean, isConstrained: Boolean)
}

interface NeighborUpdateListener {
    fun updateNeighborTable(entries: NeighborEntryIterator?)
}

interface NeighborSubscription {
    fun close()
}

interface ExchangeContext {
    fun onCancel(handler: () -> Unit)
    fun success(result: String)
    fun rawSuccess(result: ByteArray)
    fun errorCode(code: Int)
    fun errnoCode(code: Int)
}

interface LocalDNSTransport {
    fun raw(): Boolean
    fun exchange(ctx: ExchangeContext, message: ByteArray)
    fun lookup(ctx: ExchangeContext, network: String, domain: String)
}

interface ShellSession {
    fun masterFD(): Int
    fun resize(rows: Int, cols: Int)
    fun signal(signal: Int)
    fun waitExit(): Int
    fun close()
}

interface BridgeSession {
    fun fileDescriptor(): Int
    fun name(): String
    fun inet6Active(): Boolean
    fun setEgress(interfaceName: String?)
    fun close()
}

interface AutoRedirectHandler {
    fun judgeFlowFileDescriptor(): Int
    fun writeLog(level: Int, message: String?)
    fun redirectListenerFileDescriptor(): Int
    fun routeAddressSetFileDescriptor(): Int
}

interface AutoRedirectSession {
    fun close()
    fun updateRouteAddressSet()
}

/**
 * The client's platform implementation (VPNService/ProxyService via
 * PlatformInterfaceWrapper). Only the subset the Rust kernel calls
 * through PlatformCallbacks is wired; the rest keeps compiling and
 * is never invoked by the shim.
 */
interface PlatformInterface {
    fun usePlatformAutoDetectInterfaceControl(): Boolean
    fun autoDetectInterfaceControl(fd: Int): Boolean
    fun openTun(options: TunOptions): Int
    fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner

    fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener)
    fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener)
    fun getInterfaces(): NetworkInterfaceIterator
    fun underNetworkExtension(): Boolean
    fun underAppStore(): Boolean
    fun includeAllNetworks(): Boolean
    fun clearDNSCache()
    fun readWIFIState(): WIFIState?
    fun localDNSTransport(): LocalDNSTransport?
    fun startNeighborMonitor(listener: NeighborUpdateListener?)
    fun closeNeighborMonitor(listener: NeighborUpdateListener?)
    fun usePlatformShell(): Boolean
    fun checkPlatformShell()
    fun openShellSession(
        user: PlatformUser?,
        command: String?,
        environ: StringIterator?,
        term: String?,
        rows: Int,
        cols: Int,
    ): ShellSession

    fun readSystemSSHHostKey(): String
    fun lookupSFTPServer(): String
    fun tailscaleHostname(): String
    fun usePlatformBridge(): Boolean
    fun createBridge(options: BridgeOptions?): BridgeSession
    fun usePlatformAutoRedirect(): Boolean
    fun createAutoRedirectListener(inet6: Boolean): Int
    fun createAutoRedirect(options: ByteArray?, handler: AutoRedirectHandler?): AutoRedirectSession
    fun lookupUser(username: String?): PlatformUser
    fun registerMyInterface(name: String?)
    fun sendNotification(notification: Notification)
    fun cancelNotification(identifier: String, typeID: Int)
}

interface CommandServerHandler {
    fun serviceStop()
    fun serviceReload()
    fun getSystemProxyStatus(): SystemProxyStatus?
    fun setSystemProxyEnabled(isEnabled: Boolean)
    fun triggerNativeCrash()
    fun writeDebugMessage(message: String?)
    fun connectSSHAgent(): Int
}

interface CommandClientHandler {
    fun connected()
    fun disconnected(message: String?)
    fun writeGroups(message: OutboundGroupIterator?)
    fun writeOutbounds(message: OutboundGroupItemIterator?)
    fun setDefaultLogLevel(level: Int)
    fun clearLogs()
    fun writeLogs(messageList: LogIterator?)
    fun writeStatus(message: StatusMessage)
    fun initializeClashMode(modeList: StringIterator, currentMode: String)
    fun updateClashMode(newMode: String)
    fun writeConnectionEvents(events: ConnectionEvents?)
}

// ------------------------------------------------------------------
// STUN (hub service.stunTest) / Tailscale
// (hub service.tailscaleStatus snapshot, polled by CommandClient)
// ------------------------------------------------------------------

interface STUNTestHandler {
    fun onProgress(progress: STUNTestProgress?)
    fun onResult(result: STUNTestResult?)
    fun onError(message: String?)
}

class STUNTestProgress {
    var phase: Long = 0
    var externalAddr: String = ""
    var latencyMs: Long = 0
    var natMapping: Long = 0
    var natFiltering: Long = 0
}

class STUNTestResult {
    var externalAddr: String = ""
    var latencyMs: Long = 0
    var natMapping: Long = 0
    var natFiltering: Long = 0
    var natTypeSupported: Boolean = false
}

interface STUNTestSession {
    fun close()
}

/**
 * Shared STUN execution over the hub `service.stunTest` method
 * (see SingBoxNative.nativeStunTest for the assumed contract).
 * Blocking; callers run it on IO/background threads. The hub
 * call itself cannot be interrupted, so cancellation only
 * suppresses the handler callbacks when it eventually returns.
 */
internal object StunRunner {
    fun run(
        handle: Long,
        server: String,
        outbound: String,
        handler: STUNTestHandler,
        cancelled: AtomicBoolean,
    ) {
        if (cancelled.get()) return
        handler.onProgress(STUNTestProgress().apply { phase = 0 })
        try {
            val root = SingBoxNative.nativeStunTest(handle, server, outbound)
            if (cancelled.get()) return
            handler.onResult(parseResult(root))
        } catch (error: Exception) {
            if (cancelled.get()) return
            handler.onError(error.message ?: error.toString())
        }
    }

    private fun parseResult(root: JSONObject): STUNTestResult {
        fun string(vararg keys: String): String =
            keys.firstNotNullOfOrNull { key ->
                root.optString(key).takeIf { it.isNotEmpty() }
            }.orEmpty()

        fun long(vararg keys: String): Long =
            keys.firstNotNullOfOrNull { key ->
                if (root.has(key)) root.optLong(key) else null
            } ?: 0L

        fun boolean(vararg keys: String): Boolean =
            keys.any { key -> root.optBoolean(key) }

        return STUNTestResult().apply {
            externalAddr = string("external_addr", "externalAddr")
            latencyMs = long("latency_ms", "latencyMs")
            natMapping = long("nat_mapping", "natMapping")
            natFiltering = long("nat_filtering", "natFiltering")
            natTypeSupported = boolean("nat_type_supported", "natTypeSupported")
        }
    }
}

/**
 * Standalone STUN test (service stopped): spins up a temporary
 * direct-only kernel service, runs service.stunTest against it
 * and destroys it. Blocking; the ViewModel calls this on IO.
 */
class STUNTest internal constructor() {
    private val cancelled = AtomicBoolean(false)

    fun start(server: String, handler: STUNTestHandler) {
        cancelled.set(false)
        var handle = 0L
        try {
            handle = SingBoxNative.nativeCreate(STANDALONE_CONFIG, null)
            SingBoxNative.nativeStart(handle)
            StunRunner.run(handle, server, "", handler, cancelled)
        } catch (error: Exception) {
            if (!cancelled.get()) {
                handler.onError(error.message ?: error.toString())
            }
        } finally {
            if (handle != 0L) {
                runCatching { SingBoxNative.nativeDestroy(handle) }
            }
        }
    }

    fun cancel() {
        cancelled.set(true)
    }

    private companion object {
        const val STANDALONE_CONFIG =
            """{"log":{"level":"warn"},"outbounds":[{"type":"direct","tag":"direct"}],"route":{"final":"direct"}}"""
    }
}

interface TailscaleStatusHandler {
    fun onStatusUpdate(status: TailscaleStatusUpdate)
    fun onError(message: String)
}

interface TailscaleStatusSubscription {
    fun close()
}

interface TailscaleEndpointStatusIterator {
    fun hasNext(): Boolean
    fun next(): TailscaleEndpointStatus
}

interface TailscaleUserGroupIterator {
    fun hasNext(): Boolean
    fun next(): TailscaleUserGroup
}

interface TailscalePeerIterator {
    fun hasNext(): Boolean
    fun next(): TailscalePeer
}

class TailscaleStatusUpdate(
    private val endpointList: List<TailscaleEndpointStatus> = emptyList(),
) {
    fun endpoints(): TailscaleEndpointStatusIterator {
        val delegate = endpointList.iterator()
        return object : TailscaleEndpointStatusIterator {
            override fun hasNext(): Boolean = delegate.hasNext()
            override fun next(): TailscaleEndpointStatus = delegate.next()
        }
    }
}

class TailscaleEndpointStatus {
    var endpointTag: String = ""
    var backendState: String = ""
    var stateText: String = ""
    var authURL: String = ""
    var networkName: String = ""
    var magicDNSSuffix: String = ""
    var exitNode: TailscalePeer? = null
    var keyAuth: Boolean = false
    var canShareFiles: Boolean = false
    var waitingFileCount: Int = 0
    var receivingFileCount: Int = 0
    var unreadFileCount: Int = 0
    var selfPeer: TailscalePeer? = null
    var groups: List<TailscaleUserGroup> = emptyList()
    fun userGroups(): TailscaleUserGroupIterator {
        val delegate = groups.iterator()
        return object : TailscaleUserGroupIterator {
            override fun hasNext(): Boolean = delegate.hasNext()
            override fun next(): TailscaleUserGroup = delegate.next()
        }
    }
    fun getSelf(): TailscalePeer? = selfPeer
}

class TailscaleUserGroup {
    var userID: Long = 0
    var loginName: String = ""
    var displayName: String = ""
    var profilePicURL: String = ""
    var peerList: List<TailscalePeer> = emptyList()
    fun peers(): TailscalePeerIterator {
        val delegate = peerList.iterator()
        return object : TailscalePeerIterator {
            override fun hasNext(): Boolean = delegate.hasNext()
            override fun next(): TailscalePeer = delegate.next()
        }
    }
}

class TailscalePeer {
    var stableID: String = ""
    var hostName: String = ""
    var dnsName: String = ""
    var osName: String = ""
    var ips: List<String> = emptyList()
    var sshKeys: List<String> = emptyList()
    var online: Boolean = false
    var exitNode: Boolean = false
    var exitNodeOption: Boolean = false
    var shareeNode: Boolean = false
    var expired: Boolean = false
    var active: Boolean = false
    var rxBytes: Long = 0
    var txBytes: Long = 0
    var keyExpiry: Long = 0
    var lastSeen: Long = 0
    var canReceiveFiles: Boolean = false
    fun tailscaleIPs(): StringIterator = ListStringIterator(ips)
    fun sshHostKeys(): StringIterator = ListStringIterator(sshKeys)
    fun getDNSName(): String = dnsName
    fun getOS(): String = osName
}

// ------------------------------------------------------------------
// ui_* task / result types
// ------------------------------------------------------------------

/** Result of addUIConfigNodes. */
class UIConfigNodesUpdate internal constructor(
    val config: String,
    val added: Int = 0,
    val skipped: Int = 0,
    val warnings: String = "[]",
)

/** Result of applyUISubscriptionNodes. */
class UISubscriptionUpdate internal constructor(
    val config: String,
    val tags: String,
    val added: Int = 0,
    val skipped: Int = 0,
    val warnings: String = "[]",
)

/** Result of decodeProfileContent. */
class ProfileContentResult internal constructor(
    val type: Long,
    val name: String,
    val config: String,
    val remotePath: String,
    val autoUpdate: Boolean,
    val autoUpdateInterval: Int,
    val lastUpdated: Long,
)

interface UIHTTPTask {
    fun profileGet(url: String, userAgent: String): StringBox
    fun close()
}

interface UIWARPRegistrationTask {
    fun register(name: String, version: Int): String
    fun registerWireGuard(name: String): String
    fun close()
}

interface UIRuleSetUpdateTask {
    fun run()
    fun close()
    fun join()
}
