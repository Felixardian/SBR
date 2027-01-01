package io.nekohasekai.sfa.flutter

import android.content.Context
import io.nekohasekai.libbox.CoreIpcClient
import org.json.JSONObject
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.nekohasekai.sfa.backend.dashboard.groups.GroupsViewModel
import io.nekohasekai.sfa.bg.TrafficMeta
import io.nekohasekai.sfa.bg.TrafficGroup
import io.nekohasekai.sfa.bg.TrafficStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Home snapshot and traffic statistics operations for the Flutter dashboard domain. */
internal class FlutterDashboardBridge(
    private val context: Context,
    private val host: BoxHost,
    private val groupsViewModel: GroupsViewModel,
    private val profiles: BoxProfiles,
    private val scope: CoroutineScope,
) {
    fun handleHomeSnapshot(sequence: () -> Long, result: MethodChannel.Result) {
        scope.launch {
            runCatching {
                val profileSnapshot = profiles.snapshot()
                val groupState = groupsViewModel.uiState.value
                mapOf(
                    "schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION,
                    "sequence" to sequence(),
                    "runtimeStatus" to host.serviceStatus.value.name,
                    "startedAtSeconds" to FlutterRuntimeInfo.startedAtSeconds(host.serviceStatus.value),
                    "networkType" to FlutterRuntimeInfo.networkType(context),
                    "groups" to FlutterWireFormat.groupsToWire(groupState.groups, groupState.isLoading),
                    "profiles" to profileSnapshot.toWire(),
                )
            }.onSuccess { payload ->
                withContext(Dispatchers.Main.immediate) { result.success(payload) }
            }.onFailure { error ->
                withContext(Dispatchers.Main.immediate) {
                    result.error("snapshot_failed", error.message ?: "Unable to read Home snapshot", null)
                }
            }
        }
    }

    // AAPT strips the .gz suffix and unpacks the asset into the APK as
    // exit-geo.bin; fall back to that name when the source name is absent.
    private val geo by lazy {
        ExitDatabase(
            openAsset = {
                runCatching { context.assets.open(ExitDatabase.ASSET) }
                    .getOrElse { context.assets.open(ExitDatabase.ASSET.removeSuffix(".gz")) }
            },
            cacheDir = context.cacheDir,
            assetVersion = java.io.File(context.applicationInfo.sourceDir).lastModified(),
        )
    }
    private val layout by lazy { context.getSharedPreferences("dashboard", Context.MODE_PRIVATE) }

    fun handleDashboard(call: MethodCall, result: MethodChannel.Result) {
        scope.launch {
            val reply = runCatching {
                withContext(Dispatchers.IO) {
                    when (call.method) {
                        "dashboard.exitInfo" -> FlutterExitInfo.snapshot(geo)
                        "dashboard.layout" -> mapOf("cards" to layout.getString("cards", null), "edition" to geo.edition())
                        "dashboard.saveLayout" -> {
                            val cards = requireNotNull(call.argument<String>("cards"))
                            require(cards.length <= 256)
                            check(layout.edit().putString("cards", cards).commit())
                            true
                        }
                        "dashboard.metrics" -> CoreIpcClient.executeObject("dashboardMetrics").toString()
                        "dashboard.rules", "dashboard.dns" -> {
                            val params = JSONObject().put("offset", call.argument<Int>("offset") ?: 0)
                                .put("limit", call.argument<Int>("limit") ?: 128)
                            val op = if (call.method == "dashboard.rules") "dashboardRules" else "dashboardDns"
                            CoreIpcClient.executeObject(op, params).toString()
                        }
                        else -> error("Unknown dashboard method")
                    }
                }
            }
            withContext(Dispatchers.Main.immediate) {
                reply.fold({ result.success(it) }, { result.error("dashboard_unavailable", "Dashboard data unavailable", null) })
            }
        }
    }

    // Do not rebuild the daily rankings, chart and app list for a one-line tile.
    fun handleTodayBytes(result: MethodChannel.Result) {
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching {
                    val file = context.getDatabasePath(FlutterReadOnlyBridge.TRAFFIC_DATABASE_NAME)
                    if (!file.isFile) return@runCatching null
                    TrafficStore(context).use { store ->
                        val day = TrafficMeta.dayHour(System.currentTimeMillis()).first
                        val totals = store.todayTotals(day)
                        (totals["up"] as Long) + (totals["down"] as Long)
                    }
                }.getOrNull()
            }
            withContext(Dispatchers.Main.immediate) { result.success(bytes) }
        }
    }

    fun handleTrafficSnapshot(call: MethodCall, result: MethodChannel.Result) {
        scope.launch {
            val period = runCatching { FlutterWireFormat.trafficPeriodFromWire(call.argument("period")) }
            period.onFailure { error ->
                withContext(Dispatchers.Main.immediate) {
                    result.error("invalid_period", error.message ?: "Invalid traffic period", null)
                }
            }.onSuccess { selectedPeriod ->
                runCatching {
                    withContext(Dispatchers.IO) {
                        val database = context.getDatabasePath(FlutterReadOnlyBridge.TRAFFIC_DATABASE_NAME)
                        if (!database.isFile) null
                        else TrafficStore(context).use { store ->
                            store.stats(selectedPeriod, TrafficGroup.HOST, System.currentTimeMillis())
                        }
                    }
                }.onSuccess { stats ->
                    withContext(Dispatchers.Main.immediate) {
                        result.success(
                            mapOf(
                                "schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION,
                                "period" to selectedPeriod.name.lowercase(),
                                "available" to (stats != null),
                                "stats" to stats,
                            ),
                        )
                    }
                }.onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("traffic_snapshot_failed", error.message ?: "Unable to read traffic snapshot", null)
                    }
                }
            }
        }
    }
}
