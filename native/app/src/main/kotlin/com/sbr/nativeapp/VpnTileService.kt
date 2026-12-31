package com.sbr.nativeapp

import android.app.Activity
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.*
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.*
import android.service.quicksettings.Tile as SystemTile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

internal const val TILE_REFRESH = "com.sbr.box.native.VPN_PHASE"
internal const val OPEN_PROFILES = "com.sbr.box.native.OPEN_PROFILES"

internal fun Context.startTunnel(id: String, mode: String?) {
    startForegroundService(Intent(this, TunnelService::class.java)
        .putExtra("profile", id).putExtra("mode", mode))
}

internal fun MainActivity.addVpnTile() {
    val manual = "请在系统快捷设置中点编辑，添加 RsBox VPN"
    if (Build.VERSION.SDK_INT < 33) return message(manual)
    runCatching {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, VpnTileService::class.java), "RsBox VPN",
            Icon.createWithResource(this, R.drawable.ic_tile), mainExecutor
        ) { result ->
            message(when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "已添加快捷磁贴"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "已在快捷设置中"
                else -> manual
            })
        }
    }.onFailure { message(manual) }
}

// Only this private activity can resume a tile start after system consent.
// An exported launcher intent never carries a connect/disconnect command.
class TileConsentActivity : ComponentActivity() {
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) connect() else finish()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        runCatching {
            val request = VpnService.prepare(this)
            if (request == null) connect() else consent.launch(request)
        }.onFailure { finish() }
    }
    private fun connect() {
        runCatching {
            val storage = Storage(applicationContext)
            val id = storage.selected
            if (id.isNotEmpty() && VpnService.prepare(this) == null) startTunnel(id, storage.mode(id))
        }.onFailure { Toast.makeText(this, "请在应用内连接 VPN", Toast.LENGTH_SHORT).show() }
        finish()
    }
}

// Passive tile. Keep a connection only while SystemUI listens. A broadcast
// just invalidates the display, never supplies state or triggers a command.
class VpnTileService : TileService(), ServiceConnection {
    private var bound = false
    private var core: ICore? = null
    private var pending = false
    private var lastClick = -1000L
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = sync()
    }
    override fun onStartListening() {
        super.onStartListening()
        if (bound) return sync()
        bound = bindService(Intent(this, CoreBinderService::class.java), this, BIND_AUTO_CREATE)
        if (bound) ContextCompat.registerReceiver(this, refresh, IntentFilter(TILE_REFRESH),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        sync()
    }
    override fun onStopListening() {
        if (bound) {
            unregisterReceiver(refresh)
            unbindService(this)
        }
        bound = false
        pending = false
        core = null
        handler.removeCallbacksAndMessages(null)
        super.onStopListening()
    }
    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        if (!bound) return
        core = ICore.Stub.asInterface(service)
        sync()
    }
    override fun onServiceDisconnected(name: ComponentName) {
        core = null
        render(Phase.OFF)
    }
    override fun onBindingDied(name: ComponentName) {
        if (bound) { onStopListening(); onStartListening() }
    }
    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { clickUnlocked() } else clickUnlocked()
    }
    private fun clickUnlocked() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastClick < 750) return
        lastClick = now
        pending = true
        sync()
    }
    private fun sync() {
        val service = core ?: return
        runCatching {
            val phase = Phase.valueOf(service.phase())
            render(phase)
            if (!pending) return
            pending = false
            when (phase) {
                Phase.RUNNING -> { service.disconnect(); render(Phase.STOPPING) }
                Phase.OFF -> {
                    val storage = Storage(applicationContext)
                    val id = storage.selected
                    when {
                        id.isEmpty() -> launch(Intent(this, MainActivity::class.java).setAction(OPEN_PROFILES))
                        VpnService.prepare(this) != null -> launch(Intent(this, TileConsentActivity::class.java))
                        else -> {
                            runCatching { startTunnel(id, storage.mode(id)); render(Phase.STARTING) }
                                .onFailure { launch(Intent(this, TileConsentActivity::class.java)) }
                        }
                    }
                }
                else -> Unit
            }
            handler.postDelayed({ sync() }, 1500)
        }.onFailure { pending = false; render(Phase.OFF) }
    }
    private fun render(phase: Phase) {
        val tile = qsTile ?: return
        val status = when (phase) {
            Phase.OFF -> "未连接"
            Phase.STARTING -> "连接中"
            Phase.RUNNING -> "已连接"
            Phase.STOPPING -> "断开中"
        }
        tile.state = when (phase) {
            Phase.OFF -> SystemTile.STATE_INACTIVE
            Phase.RUNNING -> SystemTile.STATE_ACTIVE
            else -> SystemTile.STATE_UNAVAILABLE
        }
        tile.label = "RsBox VPN"
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = status
        tile.contentDescription = "RsBox VPN，$status"
        tile.updateTile()
    }
    private fun launch(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(
            this, 7, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else launchLegacy(intent)
    }

    // API 26–33 have only the Intent overload. Never call it on API 34+.
    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launchLegacy(intent: Intent) {
        check(Build.VERSION.SDK_INT < 34)
        startActivityAndCollapse(intent)
    }
}
