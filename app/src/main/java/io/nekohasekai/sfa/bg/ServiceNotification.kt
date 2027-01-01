package io.nekohasekai.sfa.bg

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.sfa.Application
import com.sbr.box.R
import io.nekohasekai.sfa.ui.MainActivity
import io.nekohasekai.sfa.constant.Action
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.utils.CommandClient
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.withContext

class ServiceNotification(private val service: Service) :
    BroadcastReceiver(),
    CommandClient.Handler {
    companion object {
        private const val notificationId = 1
        private const val notificationChannel = "service"
        val flags = PendingIntent.FLAG_IMMUTABLE

        /**
         * Whether notifications will actually be shown. This is
         * areNotificationsEnabled(), not just the POST_NOTIFICATIONS
         * runtime grant: a user who turned notifications off in system
         * settings reports false here even with the grant, and asking
         * for the runtime permission again cannot change that. Callers
         * must degrade (no dynamic speed notification), never block
         * service start on this.
         */
        fun checkPermission(): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                return true
            }
            return Application.notification.areNotificationsEnabled()
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    private val commandClient =
        CommandClient(GlobalScope, CommandClient.ConnectionType.Status, this, localOnly = true)
    private var receiverRegistered = false

    private val notificationBuilder by lazy {
        NotificationCompat.Builder(service, notificationChannel).setShowWhen(false).setOngoing(true)
            .setContentTitle("RsBox").setOnlyAlertOnce(true)
            .setSmallIcon(R.drawable.ic_menu)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(
                PendingIntent.getActivity(
                    service,
                    0,
                    Intent(
                        service,
                        MainActivity::class.java,
                    ).setFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                    flags,
                ),
            )
            .setPriority(NotificationCompat.PRIORITY_LOW).apply {
                addAction(
                    NotificationCompat.Action.Builder(
                        0,
                        service.getText(R.string.stop),
                        PendingIntent.getBroadcast(
                            service,
                            0,
                            Intent(Action.SERVICE_CLOSE).setPackage(service.packageName),
                            flags,
                        ),
                    ).build(),
                )
            }
    }

    @Volatile var foregroundPromoted: Boolean = false
        private set
    @Volatile var foregroundError: String? = null
        private set

    /**
     * Promote to foreground with an explicit FGS type. Returns
     * whether promotion succeeded; failures are recorded in
     * [foregroundError] instead of only being swallowed in logcat
     * (a silently unpromoted service is what screen-off power
     * management kills first, leaving a fake-alive VPN icon).
     * VPN tries specialUse (subtype vpn, like other VPN clients)
     * first, then systemExempted; proxy is specialUse only.
     */
    fun show(lastProfileName: String, @StringRes contentTextId: Int): Boolean = try {
        promote(lastProfileName, contentTextId)
    } catch (failure: Exception) {
        foregroundPromoted = false
        foregroundError = failure.javaClass.simpleName
        Log.w("ServiceNotification", "Foreground setup failed: $foregroundError")
        false
    }

    private fun promote(lastProfileName: String, @StringRes contentTextId: Int): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Application.notification.createNotificationChannel(
                NotificationChannel(
                    notificationChannel,
                    "Service Notifications",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        val notification = notificationBuilder
            .setContentTitle(lastProfileName.takeIf { it.isNotBlank() } ?: "RsBox")
            .setContentText(service.getString(contentTextId)).build()
        val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (service is VPNService) {
                intArrayOf(
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED,
                )
            } else {
                intArrayOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            }
        } else {
            intArrayOf(0)
        }
        var lastError: Throwable? = null
        for (type in types) {
            val result = runCatching {
                if (type == 0) {
                    service.startForeground(notificationId, notification)
                } else {
                    ServiceCompat.startForeground(service, notificationId, notification, type)
                }
            }
            if (result.isSuccess) {
                foregroundPromoted = true
                foregroundError = null
                return true
            }
            lastError = result.exceptionOrNull()
            Log.w("ServiceNotification", "startForeground type=$type failed", lastError)
        }
        foregroundPromoted = false
        foregroundError = lastError?.message ?: lastError?.toString()
        Log.e("ServiceNotification", "Unable to promote to foreground service", lastError)
        return false
    }

    suspend fun start() {
        if (Settings.dynamicNotification && checkPermission()) {
            withContext(Dispatchers.Main) {
                // Register first. A service started or reloaded while the
                // screen is already off receives no initial SCREEN_OFF.
                registerReceiver()
                if (service.getSystemService(PowerManager::class.java)?.isInteractive == true) {
                    commandClient.connect()
                } else {
                    commandClient.disconnect()
                }
            }
        }
    }

    private fun registerReceiver() {
        if (receiverRegistered) return
        service.registerReceiver(
            this,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
        )
        receiverRegistered = true
    }

    override fun updateStatus(status: StatusMessage) {
        val content =
            Libbox.formatBytes(status.uplink) + "/s ↑\t" + Libbox.formatBytes(status.downlink) + "/s ↓"
        Application.notificationManager.notify(
            notificationId,
            notificationBuilder.setContentText(content).build(),
        )
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SCREEN_ON -> {
                commandClient.connect()
            }

            Intent.ACTION_SCREEN_OFF -> {
                commandClient.disconnect()
            }
        }
    }

    fun close() {
        foregroundPromoted = false
        commandClient.disconnect()
        runCatching { ServiceCompat.stopForeground(service, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            .onFailure { Log.w("ServiceNotification", "Unable to stop foreground state", it) }
        if (receiverRegistered) {
            runCatching { service.unregisterReceiver(this) }
                .onFailure { Log.w("ServiceNotification", "Unable to unregister receiver", it) }
            receiverRegistered = false
        }
    }
}
