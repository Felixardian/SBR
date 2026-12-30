package io.nekohasekai.sfa.bg

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.sbr.box.R
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.ui.MainActivity
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    @OptIn(DelicateCoroutinesApi::class)
    override fun onReceive(context: Context, intent: Intent) {
        val watchdog = intent.action == RecoveryWatchdog.ACTION
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            RecoveryWatchdog.ACTION -> {
            }

            else -> return
        }
        val pendingResult = goAsync()
        GlobalScope.launch(Dispatchers.IO) {
            try {
                Settings.dataStore.initialize()
                if (Settings.startedByUser) {
                    if (watchdog) {
                        // Keep the chain alive while running; a
                        // start against a live service is a no-op,
                        // against a killed :core it is the recovery.
                        RecoveryWatchdog.schedule(context)
                    } else {
                        CrashReportManager.refresh()
                        if (CrashReportManager.unreadCount.value > 0) {
                            // Skip only this boot. Leave the persisted user intent intact.
                            notifySkipped(context)
                            return@launch
                        }
                    }
                    BoxService.start(recovery = true) { error ->
                        notifyRecoveryFailed(context, error)
                    }.join()
                }
            } catch (error: Exception) {
                Log.e("BootReceiver", "Auto-start failed", error)
                notifyRecoveryFailed(context, error)
            } finally {
                try {
                    Settings.dataStore.flush()
                } catch (error: Exception) {
                    Log.e("BootReceiver", "Unable to persist service state", error)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    private fun notifyRecoveryFailed(context: Context, error: Throwable) {
        runCatching {
            val channel = "service"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Application.notification.createNotificationChannel(
                    NotificationChannel(
                        channel,
                        "Service Notifications",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ),
                )
            }
            val reason = if (error is RecoveryPolicy.Blocked) error.message else "打开应用可手动重新连接"
            val text = "后台恢复启动失败：$reason"
            val notification = NotificationCompat.Builder(context, channel)
                .setContentTitle("Singbox R 连接已断开")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setSmallIcon(R.drawable.ic_menu)
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context,
                        1,
                        Intent(context, MainActivity::class.java)
                            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                        ServiceNotification.flags,
                    ),
                )
                .build()
            Application.notification.notify("recovery-failed", 3, notification)
        }.onFailure { Log.w("BootReceiver", "Unable to notify recovery failure", it) }
    }

    private fun notifySkipped(context: Context) {
        runCatching {
            val channel = "service"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Application.notification.createNotificationChannel(
                    NotificationChannel(
                        channel,
                        "Service Notifications",
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
            val text = "有未读崩溃报告，本次开机跳过自启；" +
                "打开应用在日志页查看崩溃报告后，下次开机恢复自启"
            val notification = NotificationCompat.Builder(context, channel)
                .setContentTitle("Singbox R 未自启")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setSmallIcon(R.drawable.ic_menu)
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context,
                        0,
                        Intent(context, MainActivity::class.java)
                            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                        ServiceNotification.flags,
                    ),
                )
                .build()
            Application.notification.notify("boot-skipped", 2, notification)
        }.onFailure { Log.w("BootReceiver", "Unable to notify skipped auto-start", it) }
    }
}
