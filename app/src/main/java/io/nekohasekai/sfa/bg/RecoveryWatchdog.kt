package io.nekohasekai.sfa.bg

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log

/**
 * Last-resort recovery for a killed :core process.
 *
 * START_STICKY is supposed to restart the foreground service
 * after process death, and the UI binder death recipient
 * recovers while the UI process lives. Neither fired in the
 * 2026-12-27 reverse fake-alive (battery unrestricted, FGS
 * notification present, then VPN icon gone, no restart): the
 * UI process was frozen/dead too, and Samsung deferred the
 * sticky restart indefinitely.
 *
 * While the user has the service running, a repeating
 * allow-while-idle alarm wakes the main process every few
 * minutes; [BootReceiver] then re-issues the start if
 * startedByUser is still set. Starting an already-running
 * service is a no-op in BoxService.onStartCommand, so the
 * alarm is safe to fire unconditionally. It is cancelled on
 * manual stop / teardown.
 */
internal object RecoveryWatchdog {
    private const val TAG = "RecoveryWatchdog"
    const val ACTION = "io.nekohasekai.sfa.action.RECOVERY_WATCHDOG"
    private const val INTERVAL_MS = 5 * 60 * 1000L

    private fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, BootReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    fun schedule(context: Context) {
        runCatching {
            val alarm = context.getSystemService(AlarmManager::class.java) ?: return
            alarm.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + INTERVAL_MS,
                pendingIntent(context),
            )
        }.onFailure { Log.w(TAG, "schedule failed", it) }
    }

    fun cancel(context: Context) {
        runCatching {
            val alarm = context.getSystemService(AlarmManager::class.java) ?: return
            alarm.cancel(pendingIntent(context))
        }.onFailure { Log.w(TAG, "cancel failed", it) }
    }
}
