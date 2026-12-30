package io.nekohasekai.sfa.flutter

import android.content.Context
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

    /**
     * Dual exit IPs (domestic/foreign by routing rules). Only meaningful
     * while the service runs; the Dart side hides the rows when stopped
     * and re-queries on start, selector change, and tap. A row that
     * fails every endpoint comes back null rather than erroring.
     */
    fun handleExitInfo(result: MethodChannel.Result) {
        scope.launch {
            runCatching { FlutterExitInfo.snapshot() }
                .onSuccess { payload ->
                    withContext(Dispatchers.Main.immediate) { result.success(payload) }
                }
                .onFailure { error ->
                    withContext(Dispatchers.Main.immediate) {
                        result.error("exit_info_failed", error.message ?: "Unable to query exit IP", null)
                    }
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
