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
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.MutableLiveData
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.RustCore
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.sfa.Application
import com.sbr.box.R
import io.nekohasekai.sfa.ui.MainActivity
import io.nekohasekai.sfa.constant.Action
import io.nekohasekai.sfa.constant.Alert
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.ProfileContent
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.ktx.hasPermission
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
import java.util.concurrent.atomic.AtomicInteger

class BoxService(private val service: Service, private val platformInterface: PlatformInterface) : CommandServerHandler {
    internal data class DashboardConfig(
        val server: CommandServer,
        val profileId: Long,
        val content: String,
    )

    companion object {
        @Volatile private var activeService: BoxService? = null
        // True once any BoxService has hosted in this process
        // (:core). Stays true after the service object is
        // destroyed so status reads keep using the authoritative
        // snapshot below instead of the UI-process mirror, which
        // is never updated in :core.
        @Volatile private var hostedInThisProcess = false
        /** True in the :core process hosting the service. */
        internal val hasActiveService: Boolean get() = hostedInThisProcess

        // ---- Serialized, generation-tagged lifecycle state ----
        // All fields below are guarded by lifecycleLock. Start,
        // stop, and reload intents are decided under the lock on
        // the main thread; their bodies run one at a time on
        // lifecycleQueue in intent order. A start accepted while
        // a teardown is still running queues behind it: it does
        // not publish Starting, report the kernel lifecycle, or
        // touch the kernel until the old generation has fully
        // settled. There is no bounded-join escape into
        // concurrency (the old 30s "starting anyway" and 5s
        // forced-teardown Stopped are gone); a hung native call
        // leaves the service honestly in Stopping/Starting, and
        // an explicit stop cancels a queued start.
        private val lifecycleLock = Any()
        private const val MAX_RELOADS = 8
        private val lifecycleQueue = SerialLifecycleQueue { error ->
            Log.e(TAG, "Lifecycle body failed", error)
        }
        @Volatile private var statusSnapshot = ServiceStatusSnapshot.INITIAL
        private val statusLiveData = MutableLiveData(ServiceStatusSnapshot.INITIAL)
        private var generationCounter = 0L
        // Generation currently executing/started (0 = none). A
        // queued start is pendingStartGeneration until its body
        // begins; cancelledGenerations holds generations a stop
        // intent has condemned (active or queued).
        private var activeGeneration = 0L
        private var pendingStartGeneration: Long? = null
        private val cancelledGenerations = mutableSetOf<Long>()
        // Last generation allowed to drive the foreground
        // notification; older generations' late show/close are
        // dropped so teardown cannot remove a newer start's
        // foreground state (or vice versa).
        private var notificationGeneration = 0L

        internal val currentSnapshot: ServiceStatusSnapshot
            get() = if (hostedInThisProcess) statusSnapshot
            else CoreStateMirror.snapshot
        // Process separation: in the UI process these statics are
        // empty, so reads fall back to the IPC-maintained mirror.
        internal val currentStatus: Status
            get() = currentSnapshot.status
        internal val currentGeneration: Long
            get() = currentSnapshot.generation
        /** TUN fd held while status says Stopped = fake-alive icon. */
        internal val hasLiveTunFd: Boolean
            get() = activeService?.let { it.fileDescriptor != null }
                ?: if (hostedInThisProcess) false else CoreStateMirror.hasLiveTunFd
        internal val foregroundPromoted: Boolean
            get() = activeService?.let { it.notification.foregroundPromoted }
                ?: if (hostedInThisProcess) false else CoreStateMirror.foregroundPromoted
        internal val foregroundError: String?
            get() = activeService?.notification?.foregroundError
                ?: if (hostedInThisProcess) null else CoreStateMirror.foregroundError
        internal val isApplyingProfile: Boolean
            get() = activeService?.let { it.profileApplications.get() != 0 }
                ?: if (hostedInThisProcess) false else CoreStateMirror.isApplyingProfile

        /**
         * Publish [status] for [generation] if it is not stale
         * (see acceptsStatus). The snapshot updates synchronously
         * under the lock so intent decisions never read a
         * regressed state; binder/widget/watchdog fan-out is
         * generation-tagged so every surface converges on the
         * same generation. Returns whether it published.
         */
        internal fun publishStatus(
            generation: Long,
            status: Status,
            claimStart: BoxService? = null,
        ): Boolean {
            val next = ServiceStatusSnapshot(status, generation)
            synchronized(lifecycleLock) {
                if (!acceptsStatus(statusSnapshot, next)) {
                    Log.w(TAG, "Dropping stale status $next over $statusSnapshot")
                    return false
                }
                if (claimStart != null) {
                    // A stop must see either the pending intent or its own Starting
                    // snapshot. Never expose an active generation with the old status.
                    check(status == Status.Starting)
                    if (pendingStartGeneration != generation || generation in cancelledGenerations ||
                        activeService !== claimStart || claimStart.destroyed
                    ) return false
                    pendingStartGeneration = null
                    activeGeneration = generation
                }
                statusSnapshot = next
                statusLiveData.postValue(next)
            }
            // Arm/disarm the killed-:core recovery alarm with the
            // real service state (see RecoveryWatchdog). Stopping
            // keeps the alarm armed: if the process dies
            // mid-teardown with a queued restart, recovery must
            // still fire; a manual stop clears startedByUser at
            // intent time, so the alarm cannot resurrect it.
            if (status == Status.Started) {
                RecoveryWatchdog.schedule(Application.application)
            } else if (status == Status.Stopped) {
                RecoveryWatchdog.cancel(Application.application)
            }
            // The home-screen widget has no status subscription;
            // push every transition here so starts/stops from the
            // app, tile, shortcut, or boot do not leave it stale
            // until the next periodic widget update.
            ServiceWidgetProvider.refreshAll(Application.application, status, generation)
            return true
        }

        internal fun isGenerationCancelled(generation: Long): Boolean =
            synchronized(lifecycleLock) { generation in cancelledGenerations }

        internal fun activeGenerationValue(): Long =
            synchronized(lifecycleLock) { activeGeneration }
        /**
         * Monotonic dashboard generation: increments on every
         * publish/clear in the core process. Cross-process
         * replacement for object-identity (===) checks.
         */
        @Volatile internal var dashboardGeneration: Long = 0L
            private set

        internal fun dashboardSnapshot() = synchronized(lifecycleLock) {
            _dashboardConfig.value to dashboardGeneration
        }

        private fun updateDashboard(config: DashboardConfig?, owner: CommandServer) {
            val version = synchronized(lifecycleLock) {
                if (config == null && _dashboardConfig.value?.server !== owner) return
                _dashboardConfig.value = config
                ++dashboardGeneration
            }
            CoreIpcServer.emitDashboardChanged(version)
        }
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

        @OptIn(DelicateCoroutinesApi::class)
        fun start(
            recovery: Boolean = false,
            onFailure: ((Throwable) -> Unit)? = null,
        ) = GlobalScope.launch(Dispatchers.Main.immediate) {
            val requestedAt = SystemClock.elapsedRealtimeNanos()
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
                if (recovery) {
                    val allowed = RecoveryPolicy.canStart(
                        requested = Settings.startedByUser,
                        selected = Settings.selectedProfile,
                        vpn = Settings.serviceMode == io.nekohasekai.sfa.constant.ServiceMode.VPN,
                        authorized = { android.net.VpnService.prepare(Application.application) == null },
                    )
                    if (!allowed) return@launch
                }
                val intent = startIntent(Application.application)
                if (recovery) intent.putExtra(INTENT_TIME, requestedAt)
                ContextCompat.startForegroundService(Application.application, intent)
            } catch (error: Exception) {
                Log.e(TAG, "Unable to start service", error)
                onFailure?.invoke(error)
            }
        }

        // App starts and explicit stops travel via different Android queues.
        // Compare send times (same boot clock across both processes), never
        // wall time or a client-generated kernel generation. Main thread only.
        private const val INTENT_TIME = "serviceIntentElapsedNanos"
        private var lastStopNanos = 0L
        private var lastStartNanos = 0L

        internal fun startIntent(context: Context): Intent =
            Intent(context, Settings.serviceClass())
                .putExtra(INTENT_TIME, SystemClock.elapsedRealtimeNanos())

        internal fun requestTime(intent: Intent?): Long =
            intent?.getLongExtra(INTENT_TIME, 0L) ?: 0L

        fun stop() {
            val app = Application.application
            app.sendBroadcast(
                Intent(app, StopReceiver::class.java).setAction(Action.SERVICE_CLOSE)
                    .putExtra(INTENT_TIME, SystemClock.elapsedRealtimeNanos()),
            )
        }

        private fun receiveStop(sentNanos: Long) {
            if (sentNanos <= lastStopNanos || sentNanos < lastStartNanos) return
            lastStopNanos = sentNanos
            activeService?.stopService()
        }
    }

    // Explicit and non-exported. Available before the service has registered
    // its notification/idle receiver, including during cold process startup.
    class StopReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Action.SERVICE_CLOSE) receiveStop(requestTime(intent))
        }
    }

    // Written by the native openTun callback thread, read/closed
    // from main and teardown IO threads: volatile + lock-guarded
    // take so exactly one closer wins and no close is lost to a
    // stale read. fileDescriptorGeneration records which start
    // generation established the fd, so a stopped generation's
    // late teardown sweep can never close a newer start's fd.
    @Volatile var fileDescriptor: ParcelFileDescriptor? = null
        private set
    @Volatile private var fileDescriptorGeneration = -1L
    // Generation whose native start/reload is currently
    // inside the kernel and may call openTun. Captured
    // before the native call: tagging the fd with
    // serviceGeneration at adopt time mislabelled a late
    // fd from a stopped generation as the new generation's,
    // so the old teardown sweep could not close it and the
    // new start's sweep could close the wrong interface.
    @Volatile private var activeTunGeneration = -1L
    private val vpnFdLock = Any()

    /**
     * Adopt a freshly established VPN fd (openTun callback).
     * Returns false -- closing [pfd] -- if the establishing
     * generation was condemned while establish() was running,
     * so a stopped generation's late interface never becomes
     * the live one. Teardown's generation-guarded sweep is the
     * backstop for any fd adopted before the stop intent.
     */
    internal fun adoptVpnFd(pfd: ParcelFileDescriptor): Boolean {
        // Recheck inside the lock: a stop intent landing
        // between the refusal check and the install must not
        // leave this fd adopted behind its sweep.
        val previous = synchronized(vpnFdLock) {
            if (tunOpenRefusal() != null) {
                runCatching { pfd.close() }
                return false
            }
            val old = fileDescriptor
            fileDescriptor = pfd
            fileDescriptorGeneration = activeTunGeneration
            old
        }
        // Two openTun calls racing (reload during start) must not
        // leak the loser's interface.
        if (previous != null && previous !== pfd) {
            runCatching { previous.close() }
                .onFailure { Log.w(TAG, "Unable to close superseded VPN fd", it) }
        }
        return true
    }

    /**
     * Atomically take and close the VPN fd. With [generation],
     * only closes the fd that generation established; returns
     * whether an fd was closed. Every stop path sweeps through
     * here: an fd established after teardown's first close
     * (start/reload racing the stop) otherwise stays open in
     * this process forever and the VPN icon outlives the stop.
     */
    internal fun closeVpnFd(generation: Long? = null): Boolean {
        val pfd = synchronized(vpnFdLock) {
            val current = fileDescriptor ?: return false
            if (generation != null && fileDescriptorGeneration != generation) return false
            fileDescriptor = null
            fileDescriptorGeneration = -1L
            current
        }
        runCatching { pfd.close() }
            .onFailure { Log.w(TAG, "Unable to close VPN fd", it) }
        return true
    }

    /**
     * Close the VPN fd if it was established by [generation]
     * or an older one (residual sweep): never a newer
     * generation's interface.
     */
    internal fun closeVpnFdThrough(generation: Long): Boolean {
        val pfd = synchronized(vpnFdLock) {
            val current = fileDescriptor ?: return false
            if (fileDescriptorGeneration > generation) return false
            fileDescriptor = null
            fileDescriptorGeneration = -1L
            current
        }
        runCatching { pfd.close() }
            .onFailure { Log.w(TAG, "Unable to close VPN fd", it) }
        return true
    }

    /**
     * Why openTun must refuse right now, or null if the calling
     * generation may establish. The native callback carries no
     * generation, so it is attributed to activeTunGeneration
     * (set immediately before the native start/reload call);
     * with serialized lifecycle bodies that generation is the
     * only one that can be inside the kernel.
     */
    internal fun tunOpenRefusal(): String? {
        val generation = activeTunGeneration
        if (generation <= 0L || generation != activeGenerationValue()) {
            return "no active generation owns TUN establishment (tun generation $generation)"
        }
        if (isGenerationCancelled(generation)) {
            return "generation $generation is stopping"
        }
        val snapshot = currentSnapshot
        if (snapshot.generation == generation &&
            (snapshot.status == Status.Stopping || snapshot.status == Status.Stopped)
        ) {
            return "generation $generation is ${snapshot.status}"
        }
        return null
    }

    /** Generation that may establish TUN right now, or -1. */
    internal fun tunGenerationIfAllowed(): Long =
        if (tunOpenRefusal() == null) activeTunGeneration else -1L

    /**
     * R5 fail-closed protect gate reporting. VPN mode tracks
     * the real TUN lifecycle; proxy mode (and a VPN-mode config
     * with no TUN fd) has no routes capturing egress, reported
     * as STOPPED + routes-withdrawn so the kernel dials direct
     * without consulting protect. RUNNING is reported by
     * VPNService.openTun right after establish() and reaffirmed
     * here once Started with a live TUN fd.
     *
     * Report a VPN lifecycle transition for [generation] only.
     * Scoped to that generation's command server: a late report
     * from an older generation is dropped instead of landing on
     * the newer generation's kernel globals.
     */
    private fun reportVpnLifecycle(state: Int, routesWithdrawn: Boolean, generation: Long) {
        val server = if (::commandServer.isInitialized && serverGeneration == generation) {
            commandServer
        } else {
            null
        }
        RustCore.reportVpnLifecycle(state, routesWithdrawn, server)
    }

    private fun reportStartedLifecycle(generation: Long) {
        if (service is VPNService && fileDescriptor != null) {
            reportVpnLifecycle(RustCore.VpnLifecycle.RUNNING, false, generation)
        } else {
            reportVpnLifecycle(RustCore.VpnLifecycle.STOPPED, true, generation)
        }
    }

    /** Foreground notification, generation-guarded (see companion). */
    private fun notificationShow(generation: Long, contentTextId: Int): Boolean {
        synchronized(lifecycleLock) {
            if (generation < notificationGeneration) return false
            notificationGeneration = generation
        }
        if (destroyed) return false
        return runCatching { notification.show(lastProfileName, contentTextId) }
            .onFailure { Log.w(TAG, "Unable to update foreground notification", it) }
            .getOrDefault(false)
    }

    private fun notificationClose(generation: Long) {
        synchronized(lifecycleLock) {
            if (generation < notificationGeneration) return
            notificationGeneration = generation
        }
        runCatching { notification.close() }
            .onFailure { Log.w(TAG, "Unable to close foreground notification", it) }
    }

    private val binder = ServiceBinder(statusLiveData)
    internal val notification = ServiceNotification(service)
    private lateinit var commandServer: CommandServer
    // Always-on traffic accounting for the running core; see TrafficLedger.kt.
    private val trafficRecorder = TrafficRecorder(service)
    private val idleModeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idleModeUpdates = Channel<Boolean>(Channel.CONFLATED)

    init {
        hostedInThisProcess = true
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

    @Volatile private var destroyed = false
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

    private fun startCommandServer(generation: Long) {
        val commandServer = CommandServer(this, platformInterface)
        // Install the owning generation before start exposes the server
        // to RustCore. A concurrent stop can then report on that same owner.
        this.commandServer = commandServer
        serverGeneration = generation
        commandServer.start()
        dashboardServer = commandServer
    }

    private var lastProfileName = ""
    @Volatile private var watchdogJob: Job? = null
    // Generation owning the current commandServer instance.
    @Volatile private var serverGeneration = 0L
    // Alert waiting for teardown to finish; see stopService().
    private data class PendingAlert(val alert: Alert, val message: String?, val generation: Long)
    @Volatile private var pendingAlert: PendingAlert? = null
    @Volatile private var startStage = "读取配置"
    private val profileApplications = AtomicInteger()

    private suspend fun readProfile() = ProfileContent.snapshotMutex.withLock {
        val profile = ProfileManager.get(Settings.selectedProfile) ?: return@withLock null
        val content = File(profile.typed.path).readText()
        if (content.isBlank()) return@withLock null
        profile to content
    }

    private suspend fun startService(generation: Long) {
        try {
            // Core process: pick up UI-process settings writes
            // (selected profile, per-app proxy, notification).
            runCatching { Settings.dataStore.refresh() }
                .onFailure { Log.w(TAG, "settings refresh failed", it) }
            val snapshot = readProfile()
            if (snapshot == null) {
                stopAndAlert(generation, Alert.EmptyConfiguration)
                return
            }
            val (profile, content) = snapshot
            if (isGenerationCancelled(generation)) return

            lastProfileName = profile.name
            withContext(Dispatchers.Main) {
                notificationShow(generation, R.string.status_starting)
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
            try {
                startOrReloadCore(content, generation)
            } catch (e: Exception) {
                // A stop landing before the native call makes
                // startOrReloadCore refuse; that is the user's
                // stop, not a start failure to alert about. The
                // queued teardown settles the generation.
                if (isGenerationCancelled(generation)) return
                stopAndAlert(generation, Alert.CreateService, e.message, e)
                return
            }
            if (isGenerationCancelled(generation) || generation != activeGenerationValue()) {
                // A stop already owns a queued teardown behind this body.
                // Sweep a late TUN now; let that owner stop and destroy once.
                closeVpnFd(generation)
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
            if (isGenerationCancelled(generation)) return
            trafficRecorder.start()

            withContext(Dispatchers.Main) {
                if (isGenerationCancelled(generation) ||
                    generation != activeGenerationValue()
                ) return@withContext
                if (!notificationShow(generation, R.string.status_started)) {
                    // One immediate retry now the VPN is active
                    // (systemExempted eligibility is judged at
                    // promotion time); persistent failure stays
                    // visible via foregroundError for UI reconcile.
                    Log.e(TAG, "Foreground promotion failed at Started, retrying: ${notification.foregroundError}")
                    notificationShow(generation, R.string.status_started)
                }
                notification.start()
                if (!isGenerationCancelled(generation)) {
                    watchdogJob?.cancel()
                    if (publishStatus(generation, Status.Started)) {
                        reportStartedLifecycle(generation)
                    }
                }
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

    /**
     * Standalone-client stop (IPC "stop" op). The old body was a
     * libbox stop-half: it published Starting, closed the TUN fd
     * and core unguarded, and waited for a restart that might
     * never come -- and a late call could close a newer
     * generation's fd/core and regress its status to Starting.
     * No kernel callback reaches this (the Rust reload path
     * never calls handler.serviceStop); route it as a full,
     * serialized stop intent for the active generation.
     * Duplicates arriving while Stopping/Stopped are ignored.
     */
    override fun serviceStop() {
        val generation = synchronized(lifecycleLock) {
            if (activeService !== this) return
            pendingStartGeneration ?: activeGeneration.takeIf { it > 0L } ?: return
        }
        GlobalScope.launch(Dispatchers.Main.immediate) {
            val current = synchronized(lifecycleLock) { pendingStartGeneration ?: activeGeneration }
            if (current == generation) stopService()
        }
    }

    override fun serviceReload() {
        runBlocking {
            serviceReload0()
        }
    }

    /**
     * Reload is lifecycle work: it queues on the same serial
     * queue as start/teardown, so it can never run native
     * reload concurrently with another generation's start or
     * close. Accepted while Starting (runs once the start body
     * settles, then re-checks) or Started; rejected explicitly
     * while Stopping/Stopped instead of racing teardown. A
     * re-entrant call from inside a lifecycle body (same
     * thread, via a native callback) runs inline -- it is
     * already serialized, and queueing behind itself would
     * deadlock.
     */
    suspend fun serviceReload0() {
        val generation = activeGenerationValue()
        val snapshot = currentSnapshot
        check(generation > 0L && !isGenerationCancelled(generation) &&
            (snapshot.status == Status.Started || snapshot.status == Status.Starting)
        ) { "Wait for the local service to finish starting or stopping" }
        val applications = profileApplications.incrementAndGet()
        try {
            check(applications <= MAX_RELOADS) { "Service reload queue is full" }
            if (lifecycleQueue.isExecutingOnCurrentThread) {
                reloadProfile(generation)
            } else {
                val result = kotlinx.coroutines.CompletableDeferred<Unit>()
                lifecycleQueue.enqueue {
                    try {
                        val now = currentSnapshot
                        check(now.status == Status.Started &&
                            generation == activeGenerationValue() &&
                            !isGenerationCancelled(generation)
                        ) { "Service stopped while reloading" }
                        reloadProfile(generation)
                        result.complete(Unit)
                    } catch (error: Throwable) {
                        result.completeExceptionally(error)
                    }
                }
                result.await()
            }
        } finally {
            profileApplications.decrementAndGet()
        }
    }

    private suspend fun reloadProfile(generation: Long) {
        runCatching { Settings.dataStore.refresh() }
            .onFailure { Log.w(TAG, "settings refresh failed", it) }
        val snapshot = readProfile()
        if (snapshot == null) {
            stopAndAlert(generation, Alert.EmptyConfiguration)
            error("Selected configuration is missing or empty")
        }
        val (profile, content) = snapshot
        lastProfileName = profile.name
        try {
            startOrReloadCore(content, generation)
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
        if (isGenerationCancelled(generation) || generation != activeGenerationValue()) {
            // Reload finished behind a stop: its openTun may have
            // established a fresh TUN fd after the stop intent's
            // fd close. Teardown is queued behind this body and
            // sweeps again; close here too so the icon drops now.
            closeVpnFd(generation)
            error("Service stopped while reloading")
        }
        publishDashboardConfig(generation, profile.id, content)
        reportStartedLifecycle(generation)
        // Idempotent: the accounting subscription normally
        // survives a reload (reconnecting on its own if the
        // stream drops).
        trafficRecorder.start()
    }

    private suspend fun publishDashboardConfig(generation: Long, profileId: Long, content: String) = withContext(Dispatchers.Main) {
        check(!isGenerationCancelled(generation) && generation == activeGenerationValue()) {
            "Service stopped while applying configuration"
        }
        dashboardServer = commandServer
        updateDashboard(DashboardConfig(commandServer, profileId, content), commandServer)
    }

    private fun startOrReloadCore(content: String, generation: Long) {
        check(!isGenerationCancelled(generation) && generation == activeGenerationValue()) {
            "Service start cancelled"
        }
        activeTunGeneration = generation
        val server = commandServer
        val overrides = OverrideOptions().apply {
            if (Settings.perAppProxyEnabled) {
                val appList = Settings.getEffectivePerAppProxyList()
                if (Settings.getEffectivePerAppProxyMode() == Settings.PER_APP_PROXY_INCLUDE) {
                    includePackage = PlatformInterfaceWrapper.StringArray((appList + Application.application.packageName).iterator())
                } else {
                    excludePackage = PlatformInterfaceWrapper.StringArray((appList - Application.application.packageName).iterator())
                }
            }
        }
        server.startOrReloadService(content, overrides)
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
        // Broadcast through the currently hosted instance's
        // binder: this instance may have been recreated while
        // teardown was queued, and its callbacks are dead.
        val target = activeService ?: this
        target.binder.broadcast { callback ->
            callback.onServiceAlert(alert.alert.ordinal, alert.message, alert.generation)
        }
    }

    /**
     * Safe residue cleanup for a stop that lands after the
     * service already settled Stopped (revoke after teardown,
     * duplicate stop): clear the user-started flag so recovery
     * does not resurrect it, and close a residual TUN fd so the
     * VPN interface/icon cannot outlive the stop. Only called
     * with status Stopped on the main thread, so no live
     * generation owns the fd. Routes-withdrawn is only reported
     * when no lifecycle body is outstanding; otherwise the
     * queued teardown/cancelled-start settle reports it once
     * native work has actually finished.
     */
    private fun settleStoppedResidue(generation: Long) {
        Settings.startedByUser = false
        if (closeVpnFdThrough(generation)) {
            Log.w(TAG, "Closed residual VPN fd on settled stop")
            // Only confirm withdrawn if the settled snapshot
            // is still this generation: a newer start may
            // have published meanwhile and owns the gate now.
            if (!lifecycleQueue.isBusy &&
                currentSnapshot == ServiceStatusSnapshot(Status.Stopped, generation)
            ) {
                reportVpnLifecycle(
                    RustCore.VpnLifecycle.STOPPED, true, generation,
                )
            }
        }
    }

    private fun registerStopReceiver() {
        if (destroyed || receiverRegistered) return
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

    private fun unregisterStopReceiver() {
        if (!receiverRegistered) return
        runCatching { service.unregisterReceiver(receiver) }
        receiverRegistered = false
    }

    /**
     * Main-thread stop intent, shared by explicit stops
     * ([alert] == null) and startup/reload failures.
     *
     * The intent itself only condemns generations and publishes
     * Stopping; the teardown body queues behind whatever
     * lifecycle body is running (native start/reload) and runs
     * to completion with no forced timeout. Stopped is
     * published only when teardown has actually finished -- or
     * not at all, if a start is queued behind it, in which case
     * status goes Stopping(old) -> Starting(new) directly.
     *
     * An explicit stop cancels a queued start and clears
     * startedByUser immediately, so neither the recovery alarm
     * nor a queued restart can resurrect a manual stop. A
     * failure alert does not cancel a queued restart, but with
     * none queued it also clears startedByUser at intent time
     * so the alarm cannot resurrect a failed configuration
     * while teardown is still running.
     */
    private fun stopService(alert: Pair<Alert, String?>? = null, alertGeneration: Long = 0L) {
        var teardownGeneration: Long? = null
        var cancelledPending: Long? = null
        var broadcastAlertNow = false
        var settleResidueGeneration: Long? = null
        synchronized(lifecycleLock) {
            if (activeService !== this) return
            if (alert != null) {
                pendingAlert = PendingAlert(alert.first, alert.second, alertGeneration)
            }
            if (alert == null) {
                // Explicit stop cancels a queued start. This is
                // generation-scoped: the old boolean stopRequested
                // let a stop tap during a queued restart be
                // swallowed when the previous generation had
                // already set it.
                pendingStartGeneration?.let { pending ->
                    cancelledGenerations += pending
                    cancelledPending = pending
                    pendingStartGeneration = null
                }
                runCatching { Settings.startedByUser = false }
                    .onFailure { Log.w(TAG, "Unable to record stop intent", it) }
                runCatching { RecoveryWatchdog.cancel(Application.application) }
                    .onFailure { Log.w(TAG, "Unable to cancel recovery", it) }
            } else if (pendingStartGeneration == null) {
                runCatching { Settings.startedByUser = false }
                    .onFailure { Log.w(TAG, "Unable to record failed start", it) }
            }
            val snapshot = statusSnapshot
            val active = activeGeneration
            if (active > 0L && active !in cancelledGenerations &&
                (snapshot.status == Status.Starting || snapshot.status == Status.Started)
            ) {
                cancelledGenerations += active
                teardownGeneration = active
            } else if (snapshot.status == Status.Stopped) {
                // Already settled (revoke after teardown,
                // duplicate stop, failure after settle): no
                // teardown body will run to broadcast/clean up.
                broadcastAlertNow = true
                settleResidueGeneration = snapshot.generation
            }
            // Stopping with teardown already queued: the alert
            // stays parked for teardown to broadcast, and a
            // cancelled pending start is settled by its queued
            // body (which publishes Stopped for its generation).
        }
        val generation = teardownGeneration
        try {
            runCatching { watchdogJob?.cancel() }
            cancelledPending?.let { runCatching { notificationClose(it) } }
            if (generation != null) {
                runCatching { publishStatus(generation, Status.Stopping) }
                    .onFailure { Log.w(TAG, "Stopping publication failed", it) }
                runCatching { closeVpnFd(generation) }
                    .onFailure { Log.w(TAG, "Stop fd sweep failed", it) }
                runCatching {
                    reportVpnLifecycle(RustCore.VpnLifecycle.STOPPING, fileDescriptor == null, generation)
                }.onFailure { Log.w(TAG, "Stopping report failed", it) }
                if (!destroyed) runCatching { notificationShow(generation, R.string.status_stopping) }
                    .onFailure { Log.w(TAG, "Stopping notification failed", it) }
            } else {
                settleResidueGeneration?.let { settleStoppedResidue(it) }
                if (broadcastAlertNow) runCatching { broadcastPendingAlert() }
            }
        } finally {
            // Exactly the intent that cancelled the active generation owns
            // this enqueue, even if foreground or gate delivery throws.
            if (generation != null) lifecycleQueue.enqueue { teardown(generation) }
        }
    }

    /**
     * Teardown body for [generation], running on the serial
     * lifecycle queue after that generation's start/reload
     * bodies have fully settled. No bounded joins and no forced
     * Stopped: native close runs to completion before the next
     * generation may begin.
     */
    private suspend fun teardown(generation: Long) {
        try {
            runCatching { closeVpnFd(generation) }
                .onFailure { Log.w(TAG, "Teardown fd sweep failed", it) }
            val server = if (::commandServer.isInitialized && serverGeneration == generation) {
                commandServer
            } else {
                null
            }
            if (server != null) {
                // Identity matters: close exactly this
                // generation's server, never a successor's.
                runCatching { closeService(server) }
                    .onFailure { Log.w(TAG, "Command service stop failed", it) }
                runCatching { server.close() }
                    .onFailure { Log.w(TAG, "Command server close failed", it) }
            }
            runCatching { trafficRecorder.stop() }
            // Bounded + best-effort: a wedged monitor must not
            // keep the service in Stopping forever. The monitor
            // is not kernel start/stop work; its listener is
            // unregistered by server.close() above.
            runCatching {
                if (withTimeoutOrNull(2_000) { DefaultNetworkMonitor.stop() } == null) {
                    Log.w(TAG, "DefaultNetworkMonitor.stop timed out; continuing teardown")
                }
            }.onFailure { Log.w(TAG, "DefaultNetworkMonitor.stop failed", it) }
            synchronized(lifecycleLock) {
                if (pendingStartGeneration == null) Settings.startedByUser = false
            }
            runCatching { Settings.dataStore.flush() }
                .onFailure { Log.e(TAG, "Unable to persist stopped state", it) }
        } catch (error: Throwable) {
            // Teardown must always settle: an exception here used
            // to leave the service in Stopping forever, blocking
            // every later start/switch until process death.
            Log.e(TAG, "Teardown failed; settling anyway", error)
        } finally {
            runCatching { broadcastPendingAlert() }
                .onFailure { Log.w(TAG, "Failed to deliver pending alert", it) }
            val pending = synchronized(lifecycleLock) {
                if (activeGeneration == generation) {
                    activeGeneration = 0L
                }
                pendingStartGeneration
            }
            // The kernel needs STOPPED even when the UI goes straight from
            // Stopping to Starting. A start cancelled before nativeCreate
            // has no native stop tail, and STOPPING blocks the next generation.
            val swept = runCatching { closeVpnFd(generation) }.isSuccess
            runCatching {
                reportVpnLifecycle(RustCore.VpnLifecycle.STOPPED, swept && fileDescriptor == null, generation)
            }.onFailure { Log.w(TAG, "Stopped report failed", it) }
            if (pending != null) {
                Log.i(TAG, "Teardown of generation $generation done; start $pending queued")
            } else {
                notificationClose(generation)
                if (publishStatus(generation, Status.Stopped)) {
                    withContext(Dispatchers.Main) {
                        // Recheck pending under the lock: a start
                        // intent accepted after Stopped published
                        // must not be stopSelf-ed out from under
                        // its queued body.
                        val stillSettled = synchronized(lifecycleLock) {
                            statusSnapshot == ServiceStatusSnapshot(Status.Stopped, generation) &&
                                pendingStartGeneration == null
                        }
                        if (stillSettled && !destroyed) {
                            unregisterStopReceiver()
                            service.stopSelf()
                        }
                    }
                }
            }
            pruneCancelledGenerations(generation)
        }
    }

    /** Drop condemned generations at or below a settled one. */
    private fun pruneCancelledGenerations(through: Long) {
        synchronized(lifecycleLock) {
            cancelledGenerations.removeAll { it <= through && it != activeGeneration }
        }
    }

    private fun closeService(server: CommandServer) {
        updateDashboard(null, server)
        if (dashboardServer === server) {
            dashboardServer = null
        }
        runCatching {
            server.closeService()
        }.onFailure {
            server.setError("android: close service: ${it.message}")
        }
    }

    private suspend fun stopAndAlert(generation: Long, type: Alert, message: String? = null, cause: Throwable? = null) {
        withContext(Dispatchers.Main) {
            // Do not join teardown here: this can be the startup
            // body teardown is queued behind. Recovery waits for
            // the final Stopped callback. Alerts from a
            // generation that is no longer active/pending are
            // stale and must not stop or alert over a newer one.
            val relevant = synchronized(lifecycleLock) {
                generation == activeGeneration || generation == pendingStartGeneration
            }
            if (relevant) {
                // UI alerts are transient. Preserve startup/reload
                // failures in the Android log, including the
                // gomobile exception.
                if (cause != null) Log.e(TAG, "Service $type failed", cause)
                stopService(type to message, generation)
            } else {
                Log.w(TAG, "Dropping stale alert $type from generation $generation")
            }
        }
    }

    /**
     * Main-thread start intent. Accepted intents get the next
     * generation immediately, but the generation only begins --
     * publishing Starting, reporting the kernel lifecycle,
     * creating its command server -- when its body reaches the
     * front of the serial queue. While a teardown is running
     * the status therefore stays Stopping(old generation) and
     * duplicate intents (recovery alarm, tile + widget, boot)
     * coalesce into the one queued start instead of racing it.
     */
    @OptIn(DelicateCoroutinesApi::class)
    internal fun onStartCommand(sentNanos: Long): Int {
        if (destroyed) return Service.START_NOT_STICKY
        // Untagged system/START_STICKY intents retain the existing behavior.
        val stoppedBeforeDelivery = sentNanos > 0L && sentNanos <= lastStopNanos
        if (!stoppedBeforeDelivery) lastStartNanos = maxOf(lastStartNanos, sentNanos)
        hostedInThisProcess = true
        var queuedGeneration: Long? = null
        var alreadyRunning = false
        synchronized(lifecycleLock) {
            val snapshot = statusSnapshot
            when {
                pendingStartGeneration != null -> alreadyRunning = true
                (snapshot.status == Status.Starting || snapshot.status == Status.Started) &&
                    activeGeneration !in cancelledGenerations -> alreadyRunning = true
                else -> {
                    val generation = ++generationCounter
                    pendingStartGeneration = generation
                    activeService = this
                    queuedGeneration = generation
                }
            }
        }
        if (alreadyRunning) return Service.START_STICKY
        val generation = queuedGeneration ?: return Service.START_STICKY
        // The intent is the user's (or recovery's) wish to be
        // running; record it now so a process kill while queued
        // still recovers. An explicit stop clears it and cancels
        // this generation, so it cannot resurrect a manual stop.
        Settings.startedByUser = !stoppedBeforeDelivery
        // Keep the stop receiver registered while queued: the
        // old code unregistered it at stop intent, so a stop tap
        // during a queued restart was never delivered and the
        // restart resurrected after a manual stop.
        registerStopReceiver()
        // Satisfy the foreground-service deadline for this
        // intent even if execution queues behind a teardown.
        // Status/kernel lifecycle still only move when the body
        // begins; the notification shows stopping while an old
        // generation is still tearing down.
        val stopping = currentSnapshot.status == Status.Stopping
        notificationShow(
            generation,
            if (stopping) R.string.status_stopping else R.string.status_starting,
        )
        if (stopping) {
            Log.i(TAG, "Start generation $generation queued behind teardown")
        }
        // Use the same cancelled-pending settlement (including UI and
        // foreground cleanup). No native start can run before this decision.
        if (stoppedBeforeDelivery) stopService()
        lifecycleQueue.enqueue { executeStart(generation) }
        return if (stoppedBeforeDelivery) Service.START_NOT_STICKY else Service.START_STICKY
    }

    /**
     * Start body for [generation] on the serial queue: every
     * older generation's start/teardown/reload has settled by
     * the time this runs, so touching the kernel here cannot
     * race a previous stop's tail.
     */
    private suspend fun executeStart(generation: Long) {
        if (!publishStatus(generation, Status.Starting, claimStart = this)) {
            // Cancelled while queued (explicit stop). Settle
            // this generation as Stopped so status generation
            // advances past it and no late callback from it can
            // publish; if a newer generation already published,
            // publishStatus drops this as stale.
            Log.i(TAG, "Queued start generation $generation cancelled before execution")
            // Stop already cleared the flag at intent time. A newer start
            // queued since then owns it now.
            runCatching { broadcastPendingAlert() }
                .onFailure { Log.w(TAG, "Cancelled start alert failed", it) }
            if (publishStatus(generation, Status.Stopped)) {
                runCatching { reportVpnLifecycle(RustCore.VpnLifecycle.STOPPED, true, generation) }
                    .onFailure { Log.w(TAG, "Cancelled start report failed", it) }
                notificationClose(generation)
                withContext(Dispatchers.Main) {
                    val stillSettled = synchronized(lifecycleLock) {
                        statusSnapshot == ServiceStatusSnapshot(Status.Stopped, generation) &&
                            pendingStartGeneration == null
                    }
                    if (stillSettled && !destroyed) {
                        unregisterStopReceiver()
                        service.stopSelf()
                    }
                }
            }
            pruneCancelledGenerations(generation)
            return
        }
        startStage = "初始化内核"
        withContext(Dispatchers.Main) {
            if (!isGenerationCancelled(generation)) {
                notificationShow(generation, R.string.status_starting)
                registerStopReceiver()
            }
        }
        if (isGenerationCancelled(generation)) return
        watchdogJob?.cancel()
        watchdogJob = GlobalScope.launch(Dispatchers.IO) {
            delay(START_TIMEOUT_MS)
            val snapshot = currentSnapshot
            if (snapshot == ServiceStatusSnapshot(Status.Starting, generation) &&
                !isGenerationCancelled(generation)
            ) {
                Log.e(TAG, "Start timed out at stage: $startStage")
                stopAndAlert(
                    generation, Alert.StartService,
                    "启动超时（${START_TIMEOUT_MS / 1000}秒），卡在「$startStage」。" +
                        "多为订阅/规则集下载或 DNS 不可达，请检查网络（Wi-Fi/移动数据）后重试",
                )
            }
        }
        // An intent can arrive while installing the watchdog. In that
        // case don't retain this instance for another START_TIMEOUT_MS.
        if (isGenerationCancelled(generation)) {
            watchdogJob?.cancel()
            return
        }
        try {
            Application.application.setupLibbox()
            if (isGenerationCancelled(generation)) return
            startCommandServer(generation)
        } catch (e: Throwable) {
            stopAndAlert(generation, Alert.StartCommandServer, e.message ?: e.toString(), e as? Exception)
            return
        }
        // Kernel lifecycle is reported only now: this generation
        // is executing, its own command server is the active
        // one, and the previous generation has fully settled.
        // Reporting STARTING at intent time (the old behaviour)
        // landed on the old generation's handle/globals while
        // its teardown was still running. First start has no TUN
        // routes yet (providers download before establish), so
        // STARTING + withdrawn dials direct; openTun flips to
        // RUNNING. Proxy mode has no capturing routes at all.
        if (!isGenerationCancelled(generation)) {
            if (service is VPNService) {
                reportVpnLifecycle(
                    RustCore.VpnLifecycle.STARTING, fileDescriptor == null, generation,
                )
            } else {
                reportVpnLifecycle(RustCore.VpnLifecycle.STOPPED, true, generation)
            }
        }
        if (!isGenerationCancelled(generation)) startService(generation)
    }

    internal fun onBind(): IBinder = binder

    /**
     * Task swiped away: on Samsung this often precedes process
     * freeze/kill. If the user had the service running, keep it
     * (START_STICKY covers process death) and, if it already
     * settled Stopped while startedByUser is still set, restart
     * it instead of leaving a fake-alive VPN icon behind.
     */
    internal fun onTaskRemoved() {
        val snapshot = currentSnapshot
        Log.w(TAG, "onTaskRemoved status=$snapshot startedByUser=${Settings.startedByUser}")
        // Stopping with startedByUser still set means teardown
        // was not a manual stop (revoke/system): queue the
        // recovery start behind it instead of waiting for a
        // later foreground/alarm. A manual stop cleared
        // startedByUser at intent time, so this cannot
        // resurrect it; duplicate intents coalesce in
        // onStartCommand.
        if (Settings.startedByUser &&
            (snapshot.status == Status.Stopped || snapshot.status == Status.Stopping)
        ) {
            start()
        }
    }

    internal fun onDestroy() {
        // Same-process destruction is a stop intent, even while native
        // start/reload is blocked. The serial queue owns nativeStop, destroy,
        // the last fd sweep and STOPPED. Never settle ahead of that work.
        val ownsIntent = synchronized(lifecycleLock) {
            if (destroyed) return
            destroyed = true
            activeService === this && (pendingStartGeneration != null ||
                (activeGeneration > 0L && activeGeneration !in cancelledGenerations))
        }
        if (ownsIntent) stopService()
        synchronized(lifecycleLock) {
            if (activeService === this) activeService = null
        }
        // The fd slot is instance-local. A bind-only or superseded service
        // must not touch the new owner's generation, settings or dashboard.
        closeVpnFd()
        watchdogJob?.cancel()
        unregisterStopReceiver()
        idleModeUpdates.cancel()
        idleModeScope.cancel()
        binder.close()
    }

    internal fun onRevoke() {
        if (destroyed || activeService !== this) return
        // Routes are being torn down by the system but not yet
        // confirmed withdrawn: fail closed until teardown
        // closes the fd and reports STOPPED + withdrawn.
        val generation = activeGenerationValue()
        try {
            if (generation > 0L) {
                runCatching { reportVpnLifecycle(RustCore.VpnLifecycle.REVOKED, false, generation) }
                    .onFailure { Log.w(TAG, "Revocation report failed", it) }
            }
        } finally {
            stopService()
        }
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
