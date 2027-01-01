package com.sbr.nativeapp

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.*
import android.os.*
import android.system.OsConstants
import com.sbr.box.core.PlatformCallbacks
import com.sbr.box.core.SingBoxNative as Native
import io.nekohasekai.sfa.flutter.ExitDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

// This singleton is referenced exclusively by the two services in :core.
// Never call a Hub method from a reverse JNI callback, except the lifecycle gate.
private object Bus {
    val worker = Executors.newSingleThreadScheduledExecutor()
    val prober = Executors.newSingleThreadExecutor()
    val resolver = Executors.newSingleThreadExecutor()
    @Volatile var tunnel: TunnelService? = null
    @Volatile var packet = JSONObject().put("state", "OFF").toString()
    @Volatile var observedUntil = 0L
    private val events = ArrayDeque<String>()
    @Synchronized fun event(message: String) = add("[info] $message")
    // Real kernel log line: level label + message, credential shapes stripped.
    @Synchronized fun log(level: Int, message: String) {
        val label = listOf("panic", "fatal", "error", "warn", "info", "debug", "trace")
            .getOrElse(level) { "info" }
        val clean = message
            .replace(Regex("\u001B\\[[;\\d]*m"), "")
            .replace(Regex("[a-zA-Z][a-zA-Z0-9+.-]*://\\S+"), "<url>")
            .replace(Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"), "<id>")
            .replace(Regex("[A-Za-z0-9+/=_-]{40,}"), "<token>")
            .trim().take(400)
        if (clean.isNotEmpty()) add("[$label] $clean")
    }
    @Synchronized private fun add(line: String) {
        if (events.size >= 500) events.removeFirst()
        events.addLast(LocalTime.now().withNano(0).toString() + "  " + line)
    }
    @Synchronized fun history() = JSONArray(events.toList())
    @Synchronized fun clear() = events.clear()
}

class CoreBinderService : Service() {
    private val endpoint = object : ICore.Stub() {
        override fun phase(): String = JSONObject(Bus.packet).getString("state")
        override fun snapshot(details: Boolean): String {
            Bus.observedUntil = SystemClock.elapsedRealtime() + 2400L
            val o = JSONObject(Bus.packet)
            if (details) o.put("logs", Bus.history())
            if (!o.has("today")) o.put("today", ledger().getLong(LocalDate.now().toString(), 0))
            return o.toString()
        }
        override fun parseNodes(source: ParcelFileDescriptor, destination: ParcelFileDescriptor, profile: String): IntArray =
            runCatching {
                ParcelFileDescriptor.AutoCloseInputStream(source).use { input ->
                    ParcelFileDescriptor.AutoCloseOutputStream(destination).use { output ->
                        val original = if (profile.isEmpty()) null else Storage(applicationContext).read(profile)
                        val (raw, added, skipped) = parseSubscription(readLimited(input), original)
                        val bytes = raw.toByteArray()
                        require(bytes.size in 1..Config.LIMIT)
                        output.write(bytes)
                        intArrayOf(bytes.size, added, skipped)
                    }
                }
            }.getOrDefault(intArrayOf())
        override fun validate(id: String): String = try {
            Native.nativeCheckConfig(Storage(applicationContext).validateRuntime(id))
            ""
        } catch (_: Throwable) { "内核校验失败" }
        override fun setMode(mode: String) { Bus.worker.execute { Bus.tunnel?.changeMode(mode) } }
        override fun traffic(offset: Int): Long {
            if (offset !in 0..1) return 0
            val now = LocalDate.now()
            val key = java.time.YearMonth.from(now).minusMonths(offset.toLong()).toString() + "-"
            val logs = ledger().all
            val previous = logs.entries.filter { it.key.startsWith(key) && it.key != now.toString() }
                .sumOf { it.value as? Long ?: 0L }
            if (offset != 0) return previous
            return previous + JSONObject(Bus.packet).optLong("today", logs[now.toString()] as? Long ?: 0L)
        }
        override fun dnsPage(since: Long, offset: Int): String {
            val owner = Bus.tunnel ?: return ""
            return runCatching {
                Bus.worker.submit<String> { owner.dnsPage(since, offset) }.get(3, TimeUnit.SECONDS)
            }.getOrDefault("")
        }
        override fun rows(kind: String): String {
            val owner = Bus.tunnel ?: return "[]"
            return runCatching {
                Bus.worker.submit<String> { owner.rows(kind) }.get(3, TimeUnit.SECONDS)
            }.getOrDefault("[]")
        }
        override fun operate(action: String, group: String, member: String): Boolean {
            val owner = Bus.tunnel ?: return false
            return runCatching {
                Bus.worker.submit<Boolean> { owner.operate(action, group, member) }.get(5, TimeUnit.SECONDS)
            }.getOrDefault(false)
        }
        // The ring lives here, not in the tunnel: clearing works while
        // stopped too, and no later snapshot can resurrect cleared lines.
        override fun clearLogs() = Bus.clear()
        override fun disconnect() { Bus.tunnel?.requestStop() }
    }
    override fun onBind(intent: Intent) = endpoint
}
private fun Context.ledger() = getSharedPreferences("traffic", Context.MODE_PRIVATE)

class TunnelService : VpnService(), PlatformCallbacks {
    private var timer: ScheduledFuture<*>? = null
    @Volatile private var handle = 0L
    @Volatile private var generation = 0L
    @Volatile private var closing = false
    @Volatile private var descriptor: ParcelFileDescriptor? = null
    @Volatile private var phase = Phase.OFF
    private var id = ""
    private var modes = emptyList<String>()
    private var selectedMode = ""
    private var since = 0L
    private var lastBytes = 0L
    private var day = ""
    private var today = 0L
    private var exit = JSONObject()
    private var exitVersion = 0
    private var dns = JSONObject()
    private var pss = 0L
    private var lastDetail = -10000L
    private var lastSample = -20000L
    private var failures = 0
    private var stage = "配置检查"
    private var previousInterface = ""
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    // cacheDir lets the SBRGEO2 reader memory-map the encoded city
    // section instead of holding it on the heap (see ExitDatabase).
    private val db by lazy { ExitDatabase(cacheDir = cacheDir) {
        try { assets.open("geo/exit-geo.bin") } catch (_: java.io.IOException) { assets.open("geo/exit-geo.bin.gz") }
    } }
    private val networkChange = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = queuedNetworkUpdate()
        override fun onLost(network: Network) = queuedNetworkUpdate()
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = queuedNetworkUpdate()
    }
    private fun queuedNetworkUpdate() {
        Bus.worker.execute { if (phase == Phase.RUNNING && !closing) runCatching { updateNetwork() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            requestStop()
            if (Bus.tunnel !== this) stopSelf()
            return START_NOT_STICKY
        }
        if (Bus.tunnel != null) return START_NOT_STICKY
        Bus.tunnel = this
        closing = false
        id = intent?.getStringExtra("profile").orEmpty()
        val desired = intent?.getStringExtra("mode")
        phase = Phase.STARTING
        emit()
        try {
            foreground("正在建立 VPN")
            Bus.worker.execute {
                try { startEngine(desired) }
                catch (_: Throwable) { shutdown(if (closing) "" else "启动失败 · $stage，请检查配置与网络") }
            }
        } catch (_: Throwable) { Bus.worker.execute { shutdown("无法启动前台 VPN 服务") } }
        return START_NOT_STICKY
    }

    private fun foreground(message: String) {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(NotificationChannel("vpn", "VPN 连接", NotificationManager.IMPORTANCE_LOW))
        val home = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, TunnelService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, "vpn").setSmallIcon(R.drawable.ic_rs)
            .setContentTitle("RsBox Native").setContentText(message).setContentIntent(home)
            .setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "断开", stop).build()).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        else startForeground(7, n)
    }

    private fun startEngine(desired: String?) {
        check(!closing && prepare(this) == null)
        val json = Storage(applicationContext).runtime(id, desired)
        val summary = Config.summarize(JSONObject(json))
        modes = summary.modes
        selectedMode = summary.preferred
        Bus.event("配置已读入，正在创建内核")
        Native.nativeCheckConfig(json)
        stage = "创建内核"
        handle = Native.nativeCreate(json, this)
        check(handle != 0L)
        Native.nativeSetWorkingDirectory(handle, java.io.File(noBackupFilesDir, "runtime/$id").apply { mkdirs() }.path)
        // nativeStart claims a fresh protect generation. Sending an untagged
        // STARTING here would try to resurrect the previous STOPPED generation.
        stage = "网络接口"
        updateNetwork()
        stage = "启动内核"
        generation = Native.nativeStart(handle)
        stage = "核实 TUN"
        check(!closing && descriptor != null)
        val status = JSONObject(Native.nativeStatus(handle))
        check((status.optJSONArray("tun_inbounds")?.length() ?: 0) > 0)
        Native.nativeSetVpnLifecycle(handle, 2, false, generation)
        stage = "读取出站模式"
        if (selectedMode.isNotEmpty() && JSONObject(Native.nativeClashMode(handle)).optString("mode") != selectedMode)
            Native.nativeSetClashMode(handle, selectedMode)
        stage = "监听网络"
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        connectivity.registerNetworkCallback(request, networkChange)
        since = SystemClock.elapsedRealtime()
        phase = Phase.RUNNING
        stage = "启动前台采样"
        Bus.event("已连接 · TUN 已建立")
        foreground("已连接")
        resolveExit()
        tick()
        timer = Bus.worker.scheduleWithFixedDelay({
            if (phase == Phase.RUNNING && !closing) {
                try { tick(); failures = 0 } catch (_: Throwable) {
                    if (++failures >= 3) shutdown("内核状态不可用，VPN 已断开")
                }
            }
        }, 1, 1, TimeUnit.SECONDS)
    }

    private var lastExitResolve = 0L
    private fun resolveExit(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastExitResolve < 1500) return
        lastExitResolve = now
        val token = ++exitVersion
        val running = handle
        exit = JSONObject().put("pending", true)
        Bus.resolver.execute {
            val result = JSONObject()
            for (host in listOf("api64.ipify.org", "api.ipify.org")) {
                if (closing || handle != running) break
                val addr = runCatching {
                    val ip = JSONObject(Native.nativeFetchRouted(running, "https://$host?format=json")).getString("ip")
                    require(ip.matches(Regex("[a-fA-F0-9:.]{3,45}")) && (ip.contains(':') || ip.count { it == '.' } == 3))
                    InetAddress.getByName(ip)
                }.getOrNull() ?: continue
                result.put("ip", addr.hostAddress)
                db.lookup(addr).forEach { (k, v) -> result.put(k, v) }
                break
            }
            Bus.worker.execute {
                if (!closing && token == exitVersion && phase == Phase.RUNNING) {
                    exit = result
                    Bus.event(if (result.has("ip")) "已通过路由获取出口" else "出口 IP 暂不可用")
                }
            }
        }
    }

    fun dnsPage(session: Long, offset: Int): String {
        check(Bus.tunnel === this && !closing && phase == Phase.RUNNING && since == session && offset >= 0)
        // The Hub caps names, answers and transports. Keep individual Binder
        // transactions small even for escaped Unicode in transport labels.
        return Native.nativeUiDnsCache(handle, offset, 48).also { check(it.length < 160_000) }
    }

    fun rows(kind: String): String {
        if (Bus.tunnel !== this || closing || phase != Phase.RUNNING || handle == 0L) return "[]"
        // Bound both field sizes and row count before crossing the Binder boundary.
        val input = when (kind) {
            "network" -> JSONArray(Native.nativeConnections(handle))
            "group" -> JSONArray(Native.nativeGroups(handle))
            "provider" -> JSONArray(Native.nativeProviders(handle))
            else -> return "[]"
        }
        if (kind == "group") return groupRows(input, probes)
        if (kind == "provider") return providerRows(input)
        val result = JSONArray()
        for (i in 0 until minOf(input.length(), 100)) {
            val item = input.optJSONObject(i) ?: continue
            fun field(key: String) = (item.opt(key) as? String).orEmpty().take(128)
            val row = JSONArray().put(field("host")).put(field("outbound")).put(field("network"))
                    .put(item.optLong("upload")).put(item.optLong("download"))
            result.put(row)
        }
        return result.toString()
    }

    // Only Bus.worker mutates this per-tunnel map. A blocking probe runs on
    // its own executor, as with exit lookup. Never delay stop, tick or select.
    private val probes = mutableMapOf<String, String>()
    private fun probe(group: String, session: String): Boolean {
        if (session != since.toString() || "testing" in probes.values || group.length !in 1..96) return false
        val running = handle
        probes[group] = "testing"
        Bus.prober.execute {
            val ok = runCatching {
                check(!closing && handle == running)
                JSONObject(Native.nativeUrlTest(running, group))
            }.isSuccess
            Bus.worker.execute {
                if (Bus.tunnel === this && !closing && handle == running) {
                    probes[group] = if (ok) "done" else "failed"
                }
            }
        }
        return true
    }

    // Run only on Bus.worker. Never enqueue a command against a replacement tunnel.
    fun operate(action: String, group: String, member: String): Boolean {
        if (Bus.tunnel !== this || closing || phase != Phase.RUNNING || handle == 0L) return false
        when (action) {
            "urltest" -> return probe(group, member)
            "select" -> {
                Native.nativeSelectOutbound(handle, group, member)
                // Exit IP / map must follow the new node, same as mode switch.
                resolveExit(force = true)
                tick()
            }
            "removeDns" -> {
                if (group.toLongOrNull() != since) return false
                val id = member.toLongOrNull()?.takeIf { it > 0 } ?: return false
                if (!Native.nativeUiRemoveDnsCacheEntry(handle, id)) return false
                lastDetail = -10000L
            }
            "flush" -> {
                if (group.toLongOrNull() != since) return false
                Native.nativeUiClearDnsCache(handle)
                lastDetail = -10000L
            }
            "close" -> Native.nativeCloseConnections(handle)
            "refresh" -> Native.nativeRefreshProvider(handle, group)
            else -> return false
        }
        return true
    }

    fun changeMode(mode: String) {
        if (phase != Phase.RUNNING || closing || mode !in modes || mode == selectedMode) return
        runCatching {
            Native.nativeSetClashMode(handle, mode)
            check(JSONObject(Native.nativeClashMode(handle)).optString("mode") == mode)
            selectedMode = mode
            Bus.event("出站模式已更改")
            resolveExit()
            tick()
        }.onFailure { Bus.event("出站模式更改失败") }
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        val visible = now < Bus.observedUntil
        if (!visible && now - lastSample < 15000) return
        lastSample = now
        val status = JSONObject(Native.nativeStatus(handle))
        val up = status.optLong("traffic_up")
        val down = status.optLong("traffic_down")
        val date = LocalDate.now().toString()
        if (date != day) { day = date; today = ledger().getLong(day, 0L) }
        today += (up + down - lastBytes).coerceAtLeast(0)
        lastBytes = up + down
        if (now - lastDetail >= 5000) {
            lastDetail = now
            ledger().edit().putLong(day, today).apply()
            if (visible) {
                pss = Debug.getPss() * 1024L
                dns = runCatching { JSONObject(Native.nativeUiDnsCache(handle, 0, 0)) }.getOrDefault(JSONObject())
            }
        }
        emit(status)
    }

    private var announced: Phase? = null
    private fun emit(status: JSONObject = JSONObject(), error: String = "") {
        val out = JSONObject().put("state", phase.name).put("error", error)
        if (phase == Phase.RUNNING) {
            out.put("since", since).put("profile", id).put("mode", selectedMode)
                .put("time", SystemClock.elapsedRealtime()).put("connections", status.optInt("connections"))
                .put("up", status.optLong("traffic_up")).put("down", status.optLong("traffic_down"))
                .put("net", previousInterface.substringBefore('#')).put("today", today).put("corePss", pss)
                .put("cache", dns.optInt("total", -1)).put("ms", dns.optLong("latencyMs", -1))
                .put("failed", dns.optBoolean("failed"))
            exit.keys().forEach { out.put(it, exit.get(it)) }
        }
        Bus.packet = out.toString()
        if (announced != phase) {
            announced = phase
            runCatching { sendBroadcast(Intent(TILE_REFRESH).setPackage(packageName)) }
        }
    }

    @Synchronized fun requestStop() {
        if (closing) return
        closing = true
        Bus.worker.execute { shutdown("") }
    }

    private fun shutdown(error: String) {
        if (Bus.tunnel !== this) return
        closing = true
        timer?.cancel(false)
        runCatching { connectivity.unregisterNetworkCallback(networkChange) }
        phase = Phase.STOPPING
        emit()
        exitVersion++
        val h = handle
        if (h != 0L) {
            runCatching { Native.nativeSetVpnLifecycle(h, 3, false, generation) }
            if (day.isNotBlank()) {
                runCatching {
                    val status = JSONObject(Native.nativeStatus(h))
                    today += (status.optLong("traffic_up") + status.optLong("traffic_down") - lastBytes).coerceAtLeast(0)
                }
                ledger().edit().putLong(day, today).apply()
            }
            runCatching { generation = Native.nativeStop(h) }
        }
        runCatching { descriptor?.close() }
        descriptor = null
        if (h != 0L) {
            runCatching { Native.nativeSetVpnLifecycle(h, 4, true, generation) }
            runCatching { Native.nativeDestroy(h) }
        }
        handle = 0
        generation = 0
        lastBytes = 0
        previousInterface = ""
        lastDetail = -10000L
        lastSample = -20000L
        phase = Phase.OFF
        Bus.event(error.ifBlank { "VPN 已断开" })
        emit(error = error)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        Bus.tunnel = null
    }
    override fun onRevoke() { requestStop() }
    override fun onDestroy() { if (Bus.tunnel === this) requestStop(); super.onDestroy() }

    override fun protectSocket(fd: Int, destination: String?) = !closing && runCatching { protect(fd) }.getOrDefault(false)

    override fun openTun(tag: String, optionsJson: String): Int {
        check(!closing && phase == Phase.STARTING && prepare(this) == null)
        val o = JSONObject(optionsJson)
        val b = Builder().setSession("RsBox Native").setBlocking(true)
            .setMtu(o.optInt("effective_mtu", o.optInt("mtu", 1500)).takeIf { it > 0 } ?: 1500)
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)
        val addresses = o.strings("address")
        check(addresses.isNotEmpty() && o.optBoolean("auto_route"))
        for (addr in addresses) b.addAddress(addr.substringBefore('/'), addr.substringAfter('/').toInt())
        for (dns in o.strings("dns_address")) b.addDnsServer(dns)
        val routes = o.strings("route_address")
        val exclude = o.strings("route_exclude_address")
        val range = Build.VERSION.SDK_INT < 33 && o.has("route_range")
        require(Build.VERSION.SDK_INT >= 33 || exclude.isEmpty() || range)
        if (range) {
            for (cidr in o.strings("route_range")) b.addRoute(cidr.substringBefore('/'), cidr.substringAfter('/').toInt())
        } else {
            for (v6 in addresses.map { it.contains(':') }.distinct()) {
                val included = routes.filter { it.contains(':') == v6 }
                for (cidr in included.ifEmpty { listOf(if (v6) "::/0" else "0.0.0.0/0") })
                    b.addRoute(cidr.substringBefore('/'), cidr.substringAfter('/').toInt())
            }
            if (Build.VERSION.SDK_INT >= 33)
                for (cidr in exclude) b.excludeRoute(IpPrefix(InetAddress.getByName(cidr.substringBefore('/')), cidr.substringAfter('/').toInt()))
        }
        val include = o.strings("include_package")
        val excluded = o.strings("exclude_package")
        require(include.isEmpty() || excluded.isEmpty())
        for (pkg in include) b.addAllowedApplication(pkg)
        for (pkg in excluded) b.addDisallowedApplication(pkg)
        if (Build.VERSION.SDK_INT >= 29 && o.optBoolean("http_proxy_enabled")) {
            b.setHttpProxy(ProxyInfo.buildDirectProxy(o.getString("http_proxy_server"), o.getInt("http_proxy_server_port"),
                o.strings("http_proxy_bypass_domain")))
        }
        check(!closing)
        stage = "建立 TUN"
        var tunnel = b.establish()
        repeat(8) {
            if (tunnel == null && !closing && prepare(this) == null) {
                Thread.sleep(80)
                tunnel = b.establish()
            }
        }
        val pfd = checkNotNull(tunnel)
        descriptor = pfd
        check(!closing)
        stage = "保护套接字"
        Native.nativeSetVpnLifecycle(handle, 2, false)
        return pfd.fd
    }

    private fun physical() = connectivity.allNetworks.filter { n ->
        connectivity.getNetworkCapabilities(n)?.run {
            hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        } == true
    }.sortedByDescending { it == connectivity.activeNetwork }
    private fun kind(c: NetworkCapabilities) = when {
        c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 0
        c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 1
        c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 2
        else -> 3
    }
    private fun updateNetwork() {
        val n = physical().firstOrNull() ?: return
        val caps = connectivity.getNetworkCapabilities(n) ?: return
        val name = connectivity.getLinkProperties(n)?.interfaceName ?: return
        val iface = NetworkInterface.getByName(name) ?: return
        val key = "$name#${n.networkHandle}"
        if (key == previousInterface) return
        Native.nativeUpdateDefaultInterface(handle, name, iface.index, kind(caps),
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED), false)
        previousInterface = key
        if (descriptor != null) setUnderlyingNetworks(arrayOf(n))
    }

    override fun getInterfacesJson(): String = JSONArray().apply {
        for ((i,n) in physical().withIndex()) {
            val lp = connectivity.getLinkProperties(n) ?: continue
            val caps = connectivity.getNetworkCapabilities(n) ?: continue
            val iface = NetworkInterface.getByName(lp.interfaceName ?: continue) ?: continue
            put(JSONObject().put("index", iface.index).put("name", iface.name).put("mtu", iface.mtu)
                .put("flags", OsConstants.IFF_UP or OsConstants.IFF_RUNNING or OsConstants.IFF_MULTICAST)
                .put("type", kind(caps)).put("addresses", JSONArray(lp.linkAddresses.map { it.toString() }))
                .put("dns_server", JSONArray(lp.dnsServers.map { it.hostAddress }))
                .put("gateway", JSONArray(lp.routes.mapNotNull { it.gateway?.hostAddress }.distinct()))
                .put("dns_search_domain", JSONArray()).put("default", i == 0)
                .put("metered", !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)))
        }
    }.toString()

    override fun findConnectionOwnerJson(ipProtocol: Int, source: String, sourcePort: Int, destination: String,
        destinationPort: Int): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        return runCatching {
            val uid = connectivity.getConnectionOwnerUid(ipProtocol,
                InetSocketAddress(source, sourcePort), InetSocketAddress(destination, destinationPort))
            if (uid < 0) return null
            JSONObject().put("user_id", uid).put("user_name", "").put("process_path", "")
                .put("package_names", JSONArray(packageManager.getPackagesForUid(uid).orEmpty().toList())).toString()
        }.getOrNull()
    }
    override fun localDnsRaw() = false
    override fun localDnsExchange(query: ByteArray): ByteArray? = null
    override fun localDnsLookup(network: String, domain: String): String? = runCatching {
        physical().firstOrNull()?.getAllByName(domain)?.filter {
            when (network) { "ip4" -> it is Inet4Address; "ip6" -> it is Inet6Address; else -> true }
        }?.joinToString("\n") { it.hostAddress.orEmpty() }
    }.getOrNull()
    override fun readWifiState(): Array<String>? = null
    override fun sendNotification(identifier: String, typeName: String, typeId: Int, title: String,
        body: String, openUrl: String) = false
    override fun clearDnsCache() = Unit
    override fun onClashMode(mode: String) = Unit
    override fun onSelect(group: String, member: String) {
        // Selection changed outside the proxy page (e.g. clash API): refresh
        // exit IP / map. Coalesced with the select command's own refresh.
        Bus.worker.execute {
            if (phase == Phase.RUNNING && !closing) { resolveExit(); tick() }
        }
    }
    override fun onLog(level: Int, message: String) = Bus.log(level, message)
    companion object { const val STOP = "com.sbr.box.native.STOP" }
}
