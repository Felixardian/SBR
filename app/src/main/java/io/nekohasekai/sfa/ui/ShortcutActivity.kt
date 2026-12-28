package io.nekohasekai.sfa.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.core.content.getSystemService
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.sbr.box.R
import io.nekohasekai.sfa.bg.BoxService
import io.nekohasekai.sfa.bg.ServiceConnection
import io.nekohasekai.sfa.constant.Alert
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Launcher shortcut toggle. It used to fire BoxService.start()/stop()
 * and finish() immediately, so every failure (no profile, missing
 * VPN permission, kernel start error, already transitioning) was
 * silent. Now it stays alive until the service settles, an alert
 * arrives, or a timeout expires, and always tells the user the
 * outcome before exiting.
 */
class ShortcutActivity :
    Activity(),
    ServiceConnection.Callback {
    companion object {
        private const val SHORTCUT_TOGGLE = "toggle"
        private const val CONNECT_TIMEOUT_MS = 10_000L
        // A first start can spend a while downloading providers /
        // rule-sets; past this the user is told to check in the app
        // instead of the shortcut claiming failure.
        private const val START_TIMEOUT_MS = 60_000L
        private const val STOP_TIMEOUT_MS = 15_000L
    }

    // Registered (not one-shot) so status/alert broadcasts for the
    // toggle this activity started actually reach it.
    private val connection = ServiceConnection(this, this)
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { onTimeout() }

    // Main-thread state (callbacks are posted to the UI thread).
    private var decided = false
    private var awaiting: Status? = null
    private var sawTransition = false
    private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action == Intent.ACTION_CREATE_SHORTCUT) {
            setResult(
                RESULT_OK,
                ShortcutManagerCompat.createShortcutResultIntent(
                    this,
                    ShortcutInfoCompat.Builder(this, SHORTCUT_TOGGLE)
                        .setIntent(Intent(this, ShortcutActivity::class.java).setAction(Intent.ACTION_MAIN))
                        .setIcon(IconCompat.createWithResource(this, R.mipmap.ic_launcher))
                        .setShortLabel(getString(R.string.action_toggle))
                        .build(),
                ),
            )
            finish()
            return
        }
        val keyguardManager = getSystemService<KeyguardManager>()!!
        if (!keyguardManager.isKeyguardLocked) {
            toggle()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            keyguardManager.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        toggle()
                    }

                    override fun onDismissCancelled() {
                        fail("已取消：设备未解锁")
                    }

                    override fun onDismissError() {
                        fail("解锁失败，请解锁设备后重试")
                    }
                },
            )
        } else {
            fail("请先解锁设备再试")
        }
    }

    private fun toggle() {
        ShortcutManagerCompat.reportShortcutUsed(this, SHORTCUT_TOGGLE)
        scheduleTimeout(CONNECT_TIMEOUT_MS)
        connection.connect()
    }

    override fun onServiceStatusChanged(status: Status, generation: Long) {
        // Binder thread; all state below is main-thread only.
        runOnUiThread { handleStatus(status) }
    }

    private fun handleStatus(status: Status) {
        if (finished) return
        val target = awaiting
        if (target == null) {
            if (decided) return
            decided = true
            when (status) {
                Status.Started -> {
                    awaiting = Status.Stopped
                    sawTransition = false
                    scheduleTimeout(STOP_TIMEOUT_MS)
                    BoxService.stop()
                }

                Status.Stopped -> startWithPrecheck()
                Status.Starting -> fail("服务正在启动，请稍候再试")
                Status.Stopping -> fail("服务正在停止，请稍候再试")
            }
            return
        }
        when {
            status == target ->
                succeed(if (target == Status.Started) "已启动" else "已停止")

            status == Status.Starting || status == Status.Stopping ->
                sawTransition = true

            // Opposite terminal state after a transition: the toggle
            // settled back where it started, i.e. it failed. Without
            // a transition this is a stale duplicate of the initial
            // status and is ignored.
            sawTransition -> fail(
                if (target == Status.Started) {
                    "启动失败，请打开 Singbox R 查看详情"
                } else {
                    "停止失败，请打开 Singbox R 查看详情"
                },
            )
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun startWithPrecheck() {
        awaiting = Status.Started
        sawTransition = false
        scheduleTimeout(START_TIMEOUT_MS)
        // The shortcut cannot show permission dialogs, so pre-check
        // what BoxService.start() would otherwise fail on silently
        // (same checks as the QS tile) and tell the user instead.
        GlobalScope.launch(Dispatchers.IO) {
            try {
                Settings.dataStore.initialize()
                if (Settings.selectedProfile == -1L) {
                    fail("尚未选择配置，请打开 Singbox R 选择配置")
                    return@launch
                }
                val modeBefore = Settings.serviceMode
                Settings.rebuildServiceMode()
                if (Settings.serviceMode == ServiceMode.VPN &&
                    VpnService.prepare(this@ShortcutActivity) != null
                ) {
                    fail("需要 VPN 权限，请打开 Singbox R 授权后重试")
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    if (finished) return@withContext
                    // Bound to the old service class; rebind so the
                    // new class's status broadcasts reach us.
                    if (Settings.serviceMode != modeBefore) {
                        connection.reconnect()
                    }
                    BoxService.start()
                }
            } catch (error: Exception) {
                Log.e("ShortcutActivity", "Shortcut start failed", error)
                fail("启动失败：${error.message ?: error}")
            }
        }
    }

    override fun onServiceAlert(type: Alert, message: String?, generation: Long) {
        runOnUiThread {
            if (finished || awaiting == null) return@runOnUiThread
            val text = message ?: when (type) {
                Alert.RequestVPNPermission -> "需要 VPN 权限，请打开 Singbox R 授权后重试"
                Alert.RequestNotificationPermission -> "通知已关闭，不显示实时速度通知"
                Alert.RequestLocationPermission -> "需要定位权限，请打开 Singbox R 授权后重试"
                Alert.EmptyConfiguration -> "尚未选择配置，请打开 Singbox R 选择配置"
                else -> "启动失败，请打开 Singbox R 查看详情"
            }
            Log.w("ShortcutActivity", "Service alert $type: $text")
            fail(text)
        }
    }

    private fun onTimeout() {
        if (finished) return
        fail(
            when (awaiting) {
                Status.Started -> "启动仍在进行，请打开 Singbox R 查看状态"
                Status.Stopped -> "停止仍在进行，请打开 Singbox R 查看状态"
                else -> "连接服务超时，请打开 Singbox R 重试"
            },
        )
    }

    private fun scheduleTimeout(delayMs: Long) {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, delayMs)
    }

    private fun succeed(text: String) = showAndFinish(text, Toast.LENGTH_SHORT)

    private fun fail(text: String) = showAndFinish(text, Toast.LENGTH_LONG)

    private fun showAndFinish(text: String, duration: Int) {
        runOnUiThread {
            if (finished) return@runOnUiThread
            finished = true
            handler.removeCallbacks(timeout)
            runCatching { Toast.makeText(this, text, duration).show() }
                .onFailure { Log.w("ShortcutActivity", "Unable to show toast", it) }
            finish()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeout)
        connection.disconnect()
        super.onDestroy()
    }
}
