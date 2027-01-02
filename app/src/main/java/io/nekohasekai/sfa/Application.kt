package io.nekohasekai.sfa

import com.sbr.box.BuildConfig
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.getSystemService
import androidx.work.WorkManager
import io.nekohasekai.libbox.CoreIpcClient
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.RustCore
import io.nekohasekai.sfa.flutter.AppIconCache
import io.nekohasekai.sfa.utils.MemoryPressure
import kotlinx.coroutines.CoroutineScope
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.sfa.bg.AppChangeReceiver
import io.nekohasekai.sfa.bg.CpuSampler
import io.nekohasekai.sfa.bg.CrashReportManager
import io.nekohasekai.sfa.bg.UpdateProfileWork
import io.nekohasekai.sfa.constant.Bugs
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.utils.AppLifecycleObserver
import io.nekohasekai.sfa.utils.RemoteControlManager
import io.nekohasekai.sfa.vendor.PackageQueryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.util.Locale
import io.nekohasekai.sfa.Application as BoxApplication

class Application : Application() {
    private val pressureScope = CoroutineScope(Dispatchers.IO)
    private val pressure = MemoryPressure(
        schedule = { work -> pressureScope.launch { work() } },
        trim = { level ->
            if (isCoreProcess) {
                RustCore.activeServer?.trimMemory(level)
            } else if (CoreIpcClient.isBound) {
                CoreIpcClient.execute("trimMemory", JSONObject().put("level", level))
            }
        },
    )

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!isCoreProcess && level >= 5) AppIconCache.clear()
        pressure.offer(level)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        if (!isCoreProcess) AppIconCache.clear()
        pressure.offer(80)
    }

    private val setupAccess = Mutex()
    private var workingDir: File? = null
    private var setupCompleted = false

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        application = this
    }

    override fun onCreate() {
        super.onCreate()
        // MLKit is NOT initialized here (.51 memory governance):
        // eager init paid model/runtime cost in every process
        // start, including pure VPN background. The scanner
        // plugin creates its BarcodeScanning client lazily on
        // first scan, which initializes MLKit then.
        // Process separation: VPN/Proxy services run in :core,
        // everything else in the main (UI) process. UI-only
        // init must not run in :core (WorkManager in particular
        // is main-process only and getInstance throws elsewhere).
        if (!isCoreProcess) {
            AppLifecycleObserver.register(this)
        }
        // .110 startup CPU diagnostic: sample this process's threads
        // (UI and :core each) for the first 3 minutes.
        CpuSampler.start(this, if (isCoreProcess) "core" else "ui")

//        Seq.setContext(this)
        runCatching {
            Libbox.setLocale(Locale.getDefault().toLanguageTag())
        }.onFailure {
            Log.d("Application", "set locale: ${it.message}")
        }

        filesDir.mkdirs()
        cacheDir.mkdirs()
        installWorkingDir()

        @Suppress("OPT_IN_USAGE")
        GlobalScope.launch(Dispatchers.IO) {
            // An uncaught exception in GlobalScope kills the process; startup
            // housekeeping must never crash the UI before the first frame.
            runCatching {
                Settings.dataStore.initialize()
                if (!isCoreProcess) {
                    RemoteControlManager.restore()
                    PackageQueryManager.registerListeners()
                    WorkManager.getInstance(this@Application).cancelUniqueWork("AutoUpdate")
                    WorkManager.getInstance(this@Application).cancelUniqueWork("UpdateNodes")
                }
                runCatching {
                    setupLibbox()
                }.onFailure {
                    Log.w("Application", "setup libbox: ${it.message}")
                }
                if (!isCoreProcess) {
                    UpdateProfileWork.reconfigureUpdater()
                }
            }.onFailure {
                Log.w("Application", "startup init: ${it.message}")
            }
        }

        // App-change rescans/toasts are UI-process work; the core
        // only needs its package cache invalidated, which the
        // next query rebuilds.
        if (isCoreProcess) return
        val appChangeFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(AppChangeReceiver(), appChangeFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(AppChangeReceiver(), appChangeFilter)
        }
    }

    private fun installWorkingDir(): File? {
        workingDir?.let { return it }
        val dir = getExternalFilesDir(null) ?: return null
        dir.mkdirs()
        CrashReportManager.install(dir, filesDir)
        workingDir = dir
        return dir
    }

    suspend fun setupLibbox() = setupAccess.withLock {
        if (setupCompleted) return@withLock
        val dir = installWorkingDir() ?: error("android: external storage unavailable")
        Libbox.setup(createSetupOptions(filesDir, dir, cacheDir))
        setupCompleted = true
    }

    fun reloadSetupOptions() {
        val dir = getExternalFilesDir(null) ?: return
        Libbox.reloadSetupOptions(createSetupOptions(filesDir, dir, cacheDir))
    }

    private fun createSetupOptions(baseDir: File, workingDir: File, tempDir: File): SetupOptions = SetupOptions().also {
        it.basePath = baseDir.path
        it.workingPath = workingDir.path
        it.tempPath = tempDir.path
        it.fixAndroidStack = Bugs.fixAndroidStack
        it.logMaxLines = 3000
        it.debug = BuildConfig.DEBUG
        it.crashReportSource = "Application"
        it.appVersion = BuildConfig.VERSION_CODE.toString()
        it.appMarketingVersion = BuildConfig.VERSION_NAME
        it.platformMetadata = JSONObject().apply {
            put("os", "Android " + Build.VERSION.RELEASE)
            put("sdk", Build.VERSION.SDK_INT)
            put("manufacturer", Build.MANUFACTURER)
            put("model", Build.MODEL)
        }.toString()
    }

    companion object {
        lateinit var application: BoxApplication

        /** True in the :core process hosting VPN/Proxy services. */
        val isCoreProcess: Boolean by lazy {
            val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                getProcessName()
            } else {
                runCatching {
                    val pid = android.os.Process.myPid()
                    val manager = application.getSystemService<android.app.ActivityManager>()
                    manager?.runningAppProcesses
                        ?.firstOrNull { it.pid == pid }?.processName
                }.getOrNull()
            }
            name?.endsWith(":core") == true
        }
        val notification by lazy { application.getSystemService<NotificationManager>()!! }
        val connectivity by lazy { application.getSystemService<ConnectivityManager>()!! }
        val packageManager by lazy { application.packageManager }
        val powerManager by lazy { application.getSystemService<PowerManager>()!! }
        val notificationManager by lazy { application.getSystemService<NotificationManager>()!! }
        val wifiManager by lazy { application.getSystemService<WifiManager>()!! }
    }
}
