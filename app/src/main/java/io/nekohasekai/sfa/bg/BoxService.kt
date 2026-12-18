package io.nekohasekai.sfa.bg

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.MutableLiveData
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.UIScriptNotificationHandler
import io.nekohasekai.sfa.Application
import com.sbr.box.R
import io.nekohasekai.sfa.compose.MainActivity
import io.nekohasekai.sfa.constant.Action
import io.nekohasekai.sfa.constant.Alert
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.ProfileContent
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.flutter.MitmCertificate
import io.nekohasekai.sfa.ktx.hasPermission
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class BoxService(private val service: Service, private val platformInterface: PlatformInterface) : CommandServerHandler {
    internal data class DashboardConfig(
        val server: CommandServer,
        val profileId: Long,
        val content: String,
        val processingGeneration: Long,
    )

    companion object {
        @Volatile private var activeService: BoxService? = null
        internal val currentStatus: Status get() = activeService?.lastStatus ?: Status.Stopped
        internal val isApplyingProfile: Boolean get() = (activeService?.profileApplications?.get() ?: 0) != 0
        private val _processingApplying = MutableStateFlow(false)
        internal val processingApplying = _processingApplying.asStateFlow()
        private val processingGenerations = AtomicLong()
        private val scriptNotificationIds = AtomicInteger(1000)
        @Volatile internal var dashboardServer: CommandServer? = null
            private set
        private val _dashboardConfig = MutableStateFlow<DashboardConfig?>(null)
        internal val dashboardConfig = _dashboardConfig.asStateFlow()
        private const val TAG = "BoxService"
        // Core start blocks on provider/rule-set downloads, DNS and TUN
        // setup inside a native call; without a watchdog an unreachable
        // subscription leaves the UI/notification in Starting forever.
        /**
         * Why Wi-Fi rules (wifi_ssid/wifi_bssid) must block start, or null.
         *
         * The old check required ACCESS_BACKGROUND_LOCATION alone on
         * Android 10+: a user who had already allowed location (even
         * "始终允许" on OEM builds that report background location as
         * denied to checkSelfPermission) was blocked forever, and the
         * permission request flow only ever asked for foreground
         * location, so granting it restarted into the same block.
         *
         * Now: foreground location (fine or coarse) is enough to start.
         * Missing background location only degrades SSID/BSSID reads
         * while the app is backgrounded; it is logged, not fatal.
         * Start is blocked only when no location permission is granted
         * at all, and the message names the exact missing item.
         */
        internal fun wifiLocationBlockReason(
            sdkInt: Int,
            fineGranted: Boolean,
            coarseGranted: Boolean,
            backgroundGranted: Boolean,
        ): String? {
            if (sdkInt < Build.VERSION_CODES.Q) {
                return if (fineGranted) null
                else "需要精确位置权限（Wi-Fi 规则读取 SSID/BSSID），请允许位置信息后重试"
            }
            if (fineGranted || coarseGranted) return null
            return if (backgroundGranted) {
                "需要前台定位权限（Wi-Fi 规则读取 SSID/BSSID）：请在系统设置 > 应用 > Singbox R > 权限 > 位置信息 中允许定位后重试"
            } else {
                "需要定位权限（Wi-Fi 规则读取 SSID/BSSID）：请允许位置信息，后台读取需在系统设置中选择「始终允许」"
            }
        }

        // Generous bound: a first start on a slow network legitimately
        // spends minutes downloading providers/rule-sets. The UI layer
        // warns at 60s without stopping; this watchdog only tears down
        // a start that is still in Starting after the full bound (it
        // never fires once Started is reached).
        private const val START_TIMEOUT_MS = 180_000L
        private const val STOP_JOIN_TIMEOUT_MS = 5_000L

        @OptIn(DelicateCoroutinesApi::class)
        fun start() = GlobalScope.launch(Dispatchers.Main.immediate) {
            // Tile/boot/widget entry point: failures here (service-mode
            // detection, foreground-service start restrictions) must be
            // logged, not crash the process as an uncaught GlobalScope
            // exception. Callers that can prompt (tile) pre-check and
            // surface their own message before calling this.
            try {
                Settings.dataStore.initialize()
                withContext(Dispatchers.IO) {
                    Settings.rebuildServiceMode()
                }
                val intent = Intent(Application.application, Settings.serviceClass())
                ContextCompat.startForegroundService(Application.application, intent)
            } catch (error: Exception) {
                Log.e(TAG, "Unable to start service", error)
            }
        }

        fun stop() {
            Application.application.sendBroadcast(
                Intent(Action.SERVICE_CLOSE).setPackage(
                    Application.application.packageName,
                ),
            )
        }
    }

    var fileDescriptor: ParcelFileDescriptor? = null

    private val status = MutableLiveData(Status.Stopped)
    @Volatile private var lastStatus = Status.Stopped
    private fun updateStatus(value: Status) { lastStatus = value; status.value = value }
    private val binder = ServiceBinder(status)
    private val notification = ServiceNotification(status, service)
    private lateinit var commandServer: CommandServer
    // Always-on traffic accounting for the running core; see TrafficLedger.kt.
    private val trafficRecorder = TrafficRecorder(service)
    private val idleModeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idleModeUpdates = Channel<Boolean>(Channel.UNLIMITED)

    init {
        idleModeScope.launch {
            for (idle in idleModeUpdates) {
                if (idle) {
                    commandServer.pause()
                } else {
                    commandServer.wake()
                }
            }
        }
    }

    private var receiverRegistered = false
    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Action.SERVICE_CLOSE -> {
                        stopService()
                    }

                    PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> {
                        serviceUpdateIdleMode()
                    }
                }
            }
        }

    private fun startCommandServer() {
        Libbox.promoteOOMDraft()
        Libbox.discardPowerReportDraft()
        Libbox.setUIScriptNotificationHandler(object : UIScriptNotificationHandler {
            override fun onScriptNotification(title: String?, subtitle: String?, body: String?, url: String?) {
                sendScriptNotification(title.orEmpty(), subtitle.orEmpty(), body.orEmpty(), url.orEmpty())
            }
        })
        val commandServer = CommandServer(this, platformInterface)
        commandServer.start()
        this.commandServer = commandServer
        dashboardServer = commandServer
    }

    private var lastProfileName = ""
    private var startupJob: Job? = null
    private var watchdogJob: Job? = null
    private var teardownJob: Job? = null
    // Alert waiting for teardown to finish; see stopService().
    @Volatile private var pendingAlert: Pair<Alert, String?>? = null
    @Volatile private var startStage = "读取配置"
    @Volatile private var stopRequested = false
    @Volatile private var serviceGeneration = 0L
    private val profileApplications = AtomicInteger()

    private suspend fun readProfile() = ProfileContent.snapshotMutex.withLock {
        val profile = ProfileManager.get(Settings.selectedProfile) ?: return@withLock null
        val content = File(profile.typed.path).readText()
        if (content.isBlank()) return@withLock null
        profile to content
    }

    private suspend fun startService(generation: Long) {
        try {
            val snapshot = readProfile()
            if (snapshot == null) {
                stopAndAlert(generation, Alert.EmptyConfiguration)
                return
            }
            val (profile, content) = snapshot

            lastProfileName = profile.name
            withContext(Dispatchers.Main) {
                notification.show(lastProfileName, R.string.status_starting)
            }

            DefaultNetworkMonitor.start()
            // Wait (bounded) for the default network to be usable before
            // the core starts downloading providers/rule-sets; starting
            // against a stale/dead interface hung in Starting until an
            // airplane-mode toggle forced a network change. This is a
            // grace period, not a gate: no network, an existing VPN, a
            // restricted or pure-LAN network must not refuse the start
            // outright -- the core can come up (TUN/local rules) and
            // picks the interface up when a network appears, whereas
            // refusing left the user with nothing running at all.
            startStage = "等待网络就绪"
            if (!DefaultNetworkMonitor.awaitReady(3_000)) {
                Log.w(TAG, "No ready default network before core start; starting anyway")
            }
            startStage = "启动内核（订阅/规则集下载、DNS、TUN 建立）"
            val coreServer = try {
                startOrReloadCore(content, generation, File(profile.typed.path).parent.orEmpty())
            } catch (e: Exception) {
                stopAndAlert(generation, Alert.CreateService, e.message, e)
                return
            }
            if (stopRequested || generation != serviceGeneration) {
                // Stop was forced through while the native start was
                // blocked; the core it just brought up would otherwise
                // keep running as an orphan behind a Stopped UI. Close
                // exactly the server instance this start used (a newer
                // generation has its own instance and must not be hit).
                Log.w(TAG, "Start finished after stop was requested; closing orphaned core")
                runCatching { coreServer.closeService() }
                    .onFailure { Log.w(TAG, "Unable to close orphaned core", it) }
                return
            }

            startStage = "检查 Wi-Fi 定位权限"
            if (commandServer.needWIFIState()) {
                val reason = wifiLocationBlockReason(
                    Build.VERSION.SDK_INT,
                    service.hasPermission(android.Manifest.permission.ACCESS_FINE_LOCATION),
                    service.hasPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION),
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        service.hasPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                )
                if (reason != null) {
                    stopAndAlert(generation, Alert.RequestLocationPermission, reason)
                    return
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    !service.hasPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                ) {
                    // Foreground location is granted, so start proceeds;
                    // SSID/BSSID may read as unknown while backgrounded
                    // until the user picks 始终允许 in system settings.
                    Log.w(TAG, "Wi-Fi rules without background location; SSID/BSSID may be unavailable in background")
                }
            }
            publishDashboardConfig(generation, profile.id, content)
            trafficRecorder.start()

            withContext(Dispatchers.Main) {
                if (stopRequested || generation != serviceGeneration) return@withContext
                notification.show(lastProfileName, R.string.status_started)
                notification.start()
                if (!stopRequested) updateStatus(Status.Started)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Throwable: a native load/link Error must settle the
            // service instead of leaving it in Starting until the
            // 180s watchdog (switches then fail with Wait...).
            stopAndAlert(generation, Alert.StartService, e.message ?: e.toString(), e as? Exception)
            return
        }
    }

    override fun serviceStop() {
        trafficRecorder.stop()
        notification.close()
        lastStatus = Status.Starting
        status.postValue(Status.Starting)
        val pfd = fileDescriptor
        fileDescriptor = null
        if (pfd != null) runCatching { pfd.close() }
        if (::commandServer.isInitialized) closeService(commandServer)
    }

    override fun serviceReload() {
        runBlocking {
            serviceReload0()
        }
    }

    suspend fun serviceReload0() {
        profileApplications.incrementAndGet()
        _processingApplying.value = isApplyingProfile
        try {
            reloadProfile()
        } finally {
            profileApplications.decrementAndGet()
            _processingApplying.value = isApplyingProfile
        }
    }

    private suspend fun reloadProfile() {
        val generation = serviceGeneration
        val snapshot = readProfile()
        if (snapshot == null) {
            stopAndAlert(generation, Alert.EmptyConfiguration)
            error("Selected configuration is missing or empty")
        }
        val (profile, content) = snapshot
        lastProfileName = profile.name
        try {
            startOrReloadCore(content, generation, File(profile.typed.path).parent.orEmpty())
        } catch (e: Exception) {
            stopAndAlert(generation, Alert.CreateService, e.message, e)
            // Return reload failures to the command client so configuration
            // editors can restore their previous content instead of reporting success.
            throw e
        }

        if (commandServer.needWIFIState()) {
            val reason = wifiLocationBlockReason(
                Build.VERSION.SDK_INT,
                service.hasPermission(android.Manifest.permission.ACCESS_FINE_LOCATION),
                service.hasPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION),
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    service.hasPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            )
            if (reason != null) {
                // Reload belongs to a save transaction. Report failure so it can restore
                // the previous config; a delayed permission callback must not start it again.
                val error = IllegalStateException(reason)
                stopAndAlert(generation, Alert.CreateService, error.message, error)
                throw error
            }
        }
        publishDashboardConfig(generation, profile.id, content)
        // Idempotent: the accounting subscription normally survives a reload
        // (reconnecting on its own if the stream drops); this covers a
        // recorder stopped by a core-initiated serviceStop during reload.
        trafficRecorder.start()
    }

    private suspend fun publishDashboardConfig(generation: Long, profileId: Long, content: String) = withContext(Dispatchers.Main) {
        check(!stopRequested && generation == serviceGeneration) { "Service stopped while applying configuration" }
        dashboardServer = commandServer
        _dashboardConfig.value = DashboardConfig(commandServer, profileId, content, processingGenerations.incrementAndGet())
    }

    /** Returns the command server instance used, so a start that
     *  finishes after a forced stop can close exactly that core. */
    private fun startOrReloadCore(content: String, generation: Long, profileDirectory: String): CommandServer = synchronized(MitmCertificate.accessLock) {
        check(!stopRequested && generation == serviceGeneration) { "Service start cancelled" }
        val server = commandServer
        val overrides = OverrideOptions().apply {
            autoRedirect = Settings.autoRedirect
            if (Settings.perAppProxyEnabled) {
                val appList = Settings.getEffectivePerAppProxyList()
                if (Settings.getEffectivePerAppProxyMode() == Settings.PER_APP_PROXY_INCLUDE) {
                    includePackage = PlatformInterfaceWrapper.StringArray((appList + Application.application.packageName).iterator())
                } else {
                    excludePackage = PlatformInterfaceWrapper.StringArray((appList - Application.application.packageName).iterator())
                }
            }
            scriptTimezone = TimeZone.getDefault().id
            processingDirectory = File(service.noBackupFilesDir, "http-debug/captures").absolutePath
            processingProfileDirectory = profileDirectory
            if (Libbox.needsUIMITMCA(content)) {
                val material = MitmCertificate(service).material()
                mitmCertificate = material.first
                mitmSigner = material.second
            }
        }
        // The libbox lifecycle prepares the rules/CA, starts the core, then
        // activates profile processing before reporting startup success.
        server.startOrReloadService(content, overrides)
        server
    }

    override fun getSystemProxyStatus(): SystemProxyStatus? {
        val status = SystemProxyStatus()
        if (service is VPNService) {
            status.available = service.systemProxyAvailable
            status.enabled = service.systemProxyEnabled
        }
        return status
    }

    override fun setSystemProxyEnabled(isEnabled: Boolean) {
        serviceReload()
    }

    private fun serviceUpdateIdleMode() {
        if (::commandServer.isInitialized) {
            idleModeUpdates.trySend(Application.powerManager.isDeviceIdleMode)
        }
    }

    private fun broadcastPendingAlert() {
        val alert = pendingAlert ?: return
        pendingAlert = null
        binder.broadcast { callback -> callback.onServiceAlert(alert.first.ordinal, alert.second) }
    }

    @OptIn(DelicateCoroutinesApi::class)
    // Main-thread entry shared by explicit stops and startup/reload errors.
    // Only this job may tear down the current instance. In particular, an RPC
    // failure can wake the UI's recovery while error handling is still running.
    private fun stopService(alert: Pair<Alert, String?>? = null) {
        // An alert must never be silently dropped just because a stop
        // is already in flight (user tapped stop, then startup failed)
        // or the service already settled: park it and let teardown
        // broadcast it, or broadcast immediately if no teardown is
        // running to do so.
        if (alert != null) pendingAlert = alert
        if (stopRequested) {
            if (teardownJob?.isActive != true) broadcastPendingAlert()
            return
        }
        watchdogJob?.cancel()
        if (status.value != Status.Started && status.value != Status.Starting) {
            broadcastPendingAlert()
            return
        }
        stopRequested = true
        updateStatus(Status.Stopping)
        if (receiverRegistered) {
            service.unregisterReceiver(receiver)
            receiverRegistered = false
        }
        notification.close()
        val startupAtStop = startupJob
        val generationAtStop = serviceGeneration
        val serverAtStop = if (::commandServer.isInitialized) commandServer else null
        teardownJob = GlobalScope.launch(Dispatchers.IO) {
            var forced = false
            try {
            // A native core start stuck on downloads must not wedge the
            // stop path in Stopping forever: give it a bounded join,
            // then tear down anyway.
            if (withTimeoutOrNull(STOP_JOIN_TIMEOUT_MS) { startupAtStop?.join() } == null) {
                forced = true
                Log.w(TAG, "Startup still running after ${STOP_JOIN_TIMEOUT_MS}ms; forcing teardown")
            }
            // Only close the fd if it is still the one this generation
            // owned: a forced teardown can publish Stopped and a new
            // start can establish a fresh VPN fd on this same service
            // object before a late teardown step runs.
            val pfd = fileDescriptor
            if (pfd != null && generationAtStop == serviceGeneration) {
                fileDescriptor = null
                runCatching { pfd.close() }
                    .onFailure { Log.w(TAG, "Unable to close VPN fd", it) }
            }
            // Bounded + best-effort: a wedged monitor must not keep
            // the service in Stopping (which then blocks every
            // profile switch with "Wait for the service...").
            runCatching {
                if (withTimeoutOrNull(2_000) { DefaultNetworkMonitor.stop() } == null) {
                    Log.w(TAG, "DefaultNetworkMonitor.stop timed out; continuing teardown")
                }
            }.onFailure { Log.w(TAG, "DefaultNetworkMonitor.stop failed", it) }
            if (serverAtStop != null) {
                // Native close can block behind a stuck start; run it
                // aside with a bound so Stopped is always reached.
                // Identity matters: closeService(serverAtStop), never
                // the mutable commandServer field -- a new generation
                // may already have replaced it, and closing through
                // the field would kill the freshly started core.
                val closing = async(Dispatchers.IO) {
                    closeService(serverAtStop)
                    runCatching { serverAtStop.close() }
                }
                if (withTimeoutOrNull(STOP_JOIN_TIMEOUT_MS) { closing.await() } == null) {
                    forced = true
                    Log.w(TAG, "Core close timed out; continuing teardown")
                }
                runCatching { trafficRecorder.stop() }
            }
            if (forced && serverAtStop != null) {
                // Forced teardown published Stopped while native work
                // may still complete behind it. Once the stuck startup
                // finally returns, close exactly that server instance
                // so no orphan core keeps proxying behind a Stopped UI.
                // A newer generation creates its own CommandServer, so
                // the identity check cannot hit the live core; the
                // start path additionally closes its own core when it
                // notices the stop (see startService).
                GlobalScope.launch(Dispatchers.IO) {
                    startupAtStop?.join()
                    if (!::commandServer.isInitialized || commandServer !== serverAtStop || stopRequested) {
                        Log.w(TAG, "Closing core left behind by forced teardown")
                        runCatching { serverAtStop.closeService() }
                        runCatching { serverAtStop.close() }
                    }
                }
            }
            runCatching { Libbox.discardPowerReportDraft() }
            runCatching { PowerReportManager.refresh() }
            Settings.startedByUser = false
            runCatching { Settings.dataStore.flush() }.onFailure { Log.e(TAG, "Unable to persist stopped state", it) }
            } catch (error: Throwable) {
                // Teardown must always settle: an exception here used
                // to leave the service in Stopping forever, blocking
                // every later start/switch until process death.
                Log.e(TAG, "Teardown failed; settling to Stopped anyway", error)
            } finally {
                withContext(Dispatchers.Main) {
                    // A newer generation may already be Starting on
                    // this same service object (forced teardown +
                    // fast restart); only settle/stopSelf for the
                    // generation this teardown belonged to.
                    if (generationAtStop == serviceGeneration) {
                        broadcastPendingAlert()
                        updateStatus(Status.Stopped)
                        service.stopSelf()
                    } else {
                        broadcastPendingAlert()
                    }
                }
            }
        }
    }

    private fun closeService(server: CommandServer) {
        if (dashboardConfig.value?.server === server) _dashboardConfig.value = null
        if (dashboardServer === server) {
            dashboardServer = null
            Libbox.setUIScriptNotificationHandler(null)
        }
        runCatching {
            server.closeService()
        }.onFailure {
            server.setError("android: close service: ${it.message}")
        }
    }

    private suspend fun stopAndAlert(generation: Long, type: Alert, message: String? = null, cause: Throwable? = null) {
        withContext(Dispatchers.Main) {
            // Do not join teardown here: this can be the startup job that the
            // stop job must join. Recovery waits for its final Stopped callback.
            if (generation == serviceGeneration) {
                // UI alerts are transient. Preserve startup/reload failures
                // in the Android log, including the gomobile exception.
                if (cause != null) Log.e(TAG, "Service $type failed", cause)
                stopService(type to message)
            }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Suppress("SameReturnValue")
    internal fun onStartCommand(): Int {
        if (status.value != Status.Stopped) return Service.START_NOT_STICKY
        val generation = ++serviceGeneration
        stopRequested = false
        activeService = this
        updateStatus(Status.Starting)
        notification.show(lastProfileName, R.string.status_starting)

        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                service,
                receiver,
                IntentFilter().apply {
                    addAction(Action.SERVICE_CLOSE)
                    addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }

        startStage = "初始化内核"
        startupJob = GlobalScope.launch(Dispatchers.IO) {
            Settings.startedByUser = true
            try {
                Application.application.setupLibbox()
                startCommandServer()
            } catch (e: Throwable) {
                stopAndAlert(generation, Alert.StartCommandServer, e.message ?: e.toString(), e as? Exception)
                return@launch
            }
            startService(generation)
        }
        watchdogJob?.cancel()
        watchdogJob = GlobalScope.launch(Dispatchers.IO) {
            delay(START_TIMEOUT_MS)
            if (generation == serviceGeneration && !stopRequested &&
                lastStatus == Status.Starting
            ) {
                Log.e(TAG, "Start timed out at stage: $startStage")
                stopAndAlert(
                    generation, Alert.StartService,
                    "启动超时（${START_TIMEOUT_MS / 1000}秒），卡在「$startStage」。" +
                        "多为订阅/规则集下载或 DNS 不可达，请检查网络（Wi-Fi/移动数据）后重试",
                )
            }
        }
        return Service.START_NOT_STICKY
    }

    internal fun onBind(): IBinder = binder

    internal fun onDestroy() {
        // Final flush; the pending batch is bounded by the flush interval.
        runCatching { trafficRecorder.stop() }
        if (activeService === this) activeService = null
        if (::commandServer.isInitialized && dashboardConfig.value?.server === commandServer) _dashboardConfig.value = null
        if (::commandServer.isInitialized && dashboardServer === commandServer) {
            dashboardServer = null
            Libbox.setUIScriptNotificationHandler(null)
        }
        idleModeUpdates.cancel()
        idleModeScope.cancel()
        binder.close()
    }

    internal fun onRevoke() {
        stopService()
    }

    internal fun sendNotification(notification: Notification) {
        val channel = "notification-${notification.typeID}"
        val builder =
            NotificationCompat.Builder(service, channel).setShowWhen(false)
                .setContentTitle(notification.title).setContentText(notification.body)
                .setOnlyAlertOnce(true).setSmallIcon(R.drawable.ic_menu)
                .setCategory(NotificationCompat.CATEGORY_EVENT)
                .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true)
        if (!notification.subtitle.isNullOrBlank()) {
            builder.setContentInfo(notification.subtitle)
        }
        if (!notification.openURL.isNullOrBlank()) {
            builder.setContentIntent(
                PendingIntent.getActivity(
                    service,
                    0,
                    Intent(
                        service,
                        MainActivity::class.java,
                    ).apply {
                        setAction(Action.OPEN_URL).setData(Uri.parse(notification.openURL))
                        setFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    },
                    ServiceNotification.flags,
                ),
            )
        }
        GlobalScope.launch(Dispatchers.Main) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Application.notification.createNotificationChannel(
                    NotificationChannel(
                        channel,
                        notification.typeName,
                        NotificationManager.IMPORTANCE_HIGH,
                    ),
                )
            }
            Application.notification.notify(notification.identifier, notification.typeID, builder.build())
        }
    }

    internal fun cancelNotification(identifier: String, typeID: Int) {
        GlobalScope.launch(Dispatchers.Main) {
            Application.notification.cancel(identifier, typeID)
        }
    }

    private fun sendScriptNotification(title: String, subtitle: String, body: String, link: String) {
        val channel = "notification-script"
        val resolvedTitle = title.ifBlank { subtitle.ifBlank { "SBR Script" } }
        val builder = NotificationCompat.Builder(service, channel)
            .setContentTitle(resolvedTitle)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSmallIcon(R.drawable.ic_menu)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
        if (subtitle.isNotBlank() && title.isNotBlank()) {
            builder.setSubText(subtitle)
        }
        val parsed = runCatching { Uri.parse(link) }.getOrNull()
        if (parsed != null && parsed.scheme in setOf("http", "https") && !parsed.host.isNullOrBlank()) {
            builder.setContentIntent(
                PendingIntent.getActivity(
                    service,
                    0,
                    Intent(service, MainActivity::class.java).apply {
                        setAction(Action.OPEN_URL).setData(parsed)
                        setFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    },
                    ServiceNotification.flags,
                ),
            )
        }
        val id = 1000 + (scriptNotificationIds.incrementAndGet() and 0x3f)
        GlobalScope.launch(Dispatchers.Main) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Application.notification.createNotificationChannel(
                        NotificationChannel(channel, "Script notifications", NotificationManager.IMPORTANCE_DEFAULT),
                    )
                }
                Application.notification.notify("script", id, builder.build())
            }.onFailure { Log.w(TAG, "Unable to post script notification", it) }
        }
    }

    override fun triggerNativeCrash() {
        Thread {
            Thread.sleep(200)
            throw RuntimeException("debug native crash")
        }.start()
    }

    override fun writeDebugMessage(message: String?) {
        Log.d("sing-box", message!!)
    }

    override fun connectSSHAgent(): Int = -1
}
