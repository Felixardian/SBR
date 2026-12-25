package io.nekohasekai.sfa.bg

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.util.Log
import android.widget.RemoteViews
import com.sbr.box.BuildConfig
import com.sbr.box.R
import io.nekohasekai.sfa.ui.MainActivity
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 桌面小组件：显示服务状态，点击切换启停。
 *
 * 状态来源与磁贴（[TileService]）一致：[BoxService.currentStatus]。
 * 服务与小组件在同一进程，进程被杀时 currentStatus 回落为 Stopped，
 * 与服务实际状态一致。
 */
class ServiceWidgetProvider : AppWidgetProvider() {
    companion object {
        private const val TAG = "ServiceWidget"

        /** 必须与 AndroidManifest.xml 中 receiver 的 intent-filter 一致。 */
        const val ACTION_TOGGLE = BuildConfig.APPLICATION_ID + ".WIDGET_TOGGLE"

        /** 把所有已放置的小组件按当前（或指定的乐观）状态刷新一遍。 */
        fun refreshAll(context: Context, optimisticStatus: Status? = null) {
            // Called from BoxService status transitions; a widget
            // failure must never break the service lifecycle.
            runCatching {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, ServiceWidgetProvider::class.java),
                )
                if (ids.isEmpty()) return
                val status = optimisticStatus ?: BoxService.currentStatus
                for (id in ids) {
                    manager.updateAppWidget(id, buildViews(context, status))
                }
            }.onFailure { Log.w(TAG, "Unable to refresh widgets", it) }
        }

        private fun buildViews(context: Context, status: Status): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_service)
            val (text, color) = when (status) {
                Status.Started -> "已连接" to Color.parseColor("#34C759")
                Status.Starting -> "启动中…" to Color.parseColor("#FF9F0A")
                Status.Stopping -> "停止中…" to Color.parseColor("#FF9F0A")
                Status.Stopped -> "未连接" to Color.parseColor("#98989F")
            }
            views.setTextViewText(R.id.widget_status, text)
            views.setTextColor(R.id.widget_status, color)
            val toggleIntent = Intent(context, ServiceWidgetProvider::class.java)
                .setAction(ACTION_TOGGLE)
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                0,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            return views
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val status = BoxService.currentStatus
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, buildViews(context, status))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE) {
            toggle(context)
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun toggle(context: Context) {
        when (BoxService.currentStatus) {
            Status.Started -> {
                BoxService.stop()
                refreshAll(context, optimisticStatus = Status.Stopping)
                pollUntilSettled(context)
            }

            Status.Stopped -> {
                // 先乐观显示「启动中…」，权限检查/真正启动在下面异步完成；
                // 若最终打开主界面或启动失败，轮询会把状态刷回实际值。
                refreshAll(context, optimisticStatus = Status.Starting)
                val pendingResult = goAsync()
                GlobalScope.launch(Dispatchers.IO) {
                    try {
                        // 与 BoxService.start() 内部一致：先按当前配置重算
                        // 服务模式，再判断是否需要 VPN 权限。BoxService.start()
                        // 本身不查权限，缺权限时会在 VPNService.openTun 抛错，
                        // 所以这里提前拦下并打开主界面让用户授权。
                        Settings.dataStore.initialize()
                        Settings.rebuildServiceMode()
                        val needsVpnPermission =
                            Settings.serviceMode == ServiceMode.VPN &&
                                VpnService.prepare(context) != null
                        withContext(Dispatchers.Main) {
                            if (needsVpnPermission) {
                                openMainActivity(context)
                                refreshAll(context)
                            } else {
                                BoxService.start()
                                pollUntilSettled(context)
                            }
                        }
                    } catch (error: Exception) {
                        Log.e(TAG, "Widget toggle start failed", error)
                        withContext(Dispatchers.Main) { refreshAll(context) }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            // 启动中/停止中：忽略点击，只同步一次真实状态。
            Status.Starting, Status.Stopping -> refreshAll(context)
        }
    }

    private fun openMainActivity(context: Context) {
        context.startActivity(
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            },
        )
    }

    /**
     * 状态变化的主刷新路径在 BoxService.updateStatus（所有入口
     * 启停都会经过）；这里的轮询是兜底：小组件自己发起的启动若在
     * 服务创建前就失败（状态从未离开 Stopped），靠轮询把乐观的
     * 「启动中…」刷回实际值。落定（Started/Stopped）或超时后停止。
     * 若进程在落定前被杀，小组件会停留在过渡状态，直到下一次
     * onUpdate（周期刷新/重新放置/再次点击）。
     */
    @OptIn(DelicateCoroutinesApi::class)
    private fun pollUntilSettled(context: Context) {
        val appContext = context.applicationContext
        GlobalScope.launch(Dispatchers.Main) {
            var last = BoxService.currentStatus
            // 最多等约 30 秒；启动慢（拉订阅/规则集）时可能超时，
            // 超时后靠周期 onUpdate 兜底。
            repeat(60) {
                delay(500)
                val current = BoxService.currentStatus
                if (current != last) {
                    last = current
                    refreshAll(appContext)
                }
                if (current == Status.Started || current == Status.Stopped) {
                    refreshAll(appContext)
                    return@launch
                }
            }
            refreshAll(appContext)
        }
    }
}
