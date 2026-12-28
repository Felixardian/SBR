package io.nekohasekai.sfa.bg

import android.app.KeyguardManager
import android.content.Context
import android.net.VpnService
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import io.nekohasekai.sfa.constant.Alert
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@RequiresApi(24)
class TileService :
    TileService(),
    ServiceConnection.Callback {
    private val connection = ServiceConnection(this, this)

    override fun onServiceStatusChanged(status: Status, generation: Long) {
        qsTile?.apply {
            state =
                when (status) {
                    Status.Started -> Tile.STATE_ACTIVE
                    Status.Stopped -> Tile.STATE_INACTIVE
                    else -> Tile.STATE_UNAVAILABLE
                }
            updateTile()
        }
    }

    override fun onServiceAlert(type: Alert, message: String?, generation: Long) {
        // Alerts used to fall into the empty default callback, so a
        // tile-initiated start could fail with no visible reason.
        val text = message ?: when (type) {
            Alert.RequestVPNPermission -> "需要 VPN 权限，请打开 Singbox R 授权后重试"
            Alert.RequestNotificationPermission -> "通知已关闭，不显示实时速度通知"
            Alert.RequestLocationPermission -> "需要定位权限，请打开 Singbox R 授权后重试"
            Alert.EmptyConfiguration -> "尚未选择配置，请打开 Singbox R 选择配置"
            else -> "启动失败，请打开 Singbox R 查看详情"
        }
        Log.w("TileService", "Service alert $type: $text")
        toast(text)
    }

    override fun onStartListening() {
        super.onStartListening()
        runCatching { connection.connect() }
            .onFailure { Log.e("TileService", "Unable to connect to service", it) }
    }

    override fun onStopListening() {
        runCatching { connection.disconnect() }
            .onFailure { Log.e("TileService", "Unable to disconnect from service", it) }
        super.onStopListening()
    }

    override fun onClick() {
        try {
            val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            if (keyguardManager.isKeyguardLocked) {
                unlockAndRun {
                    toggleService()
                }
            } else {
                toggleService()
            }
        } catch (error: Exception) {
            Log.e("TileService", "Tile click failed", error)
            toast("操作失败，请打开 Singbox R 重试")
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun toast(text: String) {
        // Tile callbacks and the IO pre-check below are not guaranteed
        // a Looper thread; always post to Main.
        GlobalScope.launch(Dispatchers.Main) {
            runCatching { Toast.makeText(this@TileService, text, Toast.LENGTH_LONG).show() }
                .onFailure { Log.w("TileService", "Unable to show toast", it) }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun toggleService() {
        when (connection.status) {
            Status.Started -> BoxService.stop()
            Status.Starting -> toast("服务正在启动，请稍候")
            // Stopping: queue the start in the core behind
            // teardown (same pre-checks as a cold start) instead
            // of dropping the tap; it begins once the old
            // generation has fully settled.
            Status.Stopping, Status.Stopped -> {
                // The tile cannot show permission dialogs, so pre-check
                // what BoxService.start() would otherwise fail on
                // silently (no profile, missing VPN permission) and
                // tell the user to open the app instead. Settings/DB
                // reads run on IO, never the tile's main thread.
                GlobalScope.launch(Dispatchers.IO) {
                    try {
                        Settings.dataStore.initialize()
                        if (Settings.selectedProfile == -1L) {
                            toast("尚未选择配置，请打开 Singbox R 选择配置")
                            return@launch
                        }
                        Settings.rebuildServiceMode()
                        if (Settings.serviceMode == ServiceMode.VPN &&
                            VpnService.prepare(this@TileService) != null
                        ) {
                            toast("需要 VPN 权限，请打开 Singbox R 授权后重试")
                            return@launch
                        }
                        withContext(Dispatchers.Main) { BoxService.start() }
                        if (connection.status == Status.Stopping) {
                            toast("服务正在停止，停止完成后将自动启动")
                        }
                    } catch (error: Exception) {
                        Log.e("TileService", "Tile start failed", error)
                        toast("启动失败：${error.message ?: error}")
                    }
                }
            }
        }
    }
}
