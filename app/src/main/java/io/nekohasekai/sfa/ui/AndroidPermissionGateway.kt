package io.nekohasekai.sfa.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred

/**
 * Owns Android runtime-permission and activity-result requests needed by BoxHost.
 *
 * The launchers are registered while MainActivity is being constructed; each
 * suspended request is completed only by its matching Activity Result callback.
 */
internal class AndroidPermissionGateway(
    private val activity: ComponentActivity,
) {
    private var notificationDeferred: CompletableDeferred<Boolean>? = null
    private val notificationLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationDeferred?.complete(granted)
        notificationDeferred = null
    }

    private var locationDeferred: CompletableDeferred<Boolean>? = null
    private val locationLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        locationDeferred?.complete(result.values.any { it })
        locationDeferred = null
    }

    private var localNetworkDeferred: CompletableDeferred<Boolean>? = null
    private val localNetworkLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        localNetworkDeferred?.complete(granted)
        localNetworkDeferred = null
    }

    private var vpnDeferred: CompletableDeferred<Boolean>? = null
    private val vpnLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        vpnDeferred?.complete(result.resultCode == Activity.RESULT_OK)
        vpnDeferred = null
    }

    private var batteryDeferred: CompletableDeferred<Unit>? = null
    private val batteryLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        batteryDeferred?.complete(Unit)
        batteryDeferred = null
    }

    private suspend fun openBatterySettings(): Boolean {
        batteryDeferred?.let {
            it.await()
            return true
        }
        val app = Uri.parse("package:${activity.packageName}")
        for (intent in listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app),
        )) {
            val returned = CompletableDeferred<Unit>()
            batteryDeferred = returned
            try {
                try {
                    batteryLauncher.launch(intent)
                } catch (_: android.content.ActivityNotFoundException) {
                    continue
                } catch (_: SecurityException) {
                    continue
                }
                returned.await()
                return true
            } finally {
                if (batteryDeferred === returned) batteryDeferred = null
            }
        }
        return false
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED

    /** Real UI bridge for BoxHost: permissions are actually requested and awaited. */
    suspend fun handleRequestUi(method: String, arg: Any?): Any? = when (method) {
        "permission.notification" -> when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> true
            hasPermission(Manifest.permission.POST_NOTIFICATIONS) -> true
            else -> {
                val deferred = CompletableDeferred<Boolean>()
                notificationDeferred = deferred
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                deferred.await()
            }
        }
        "permission.location" -> when {
            hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
                hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) -> true
            else -> {
                val deferred = CompletableDeferred<Boolean>()
                locationDeferred = deferred
                locationLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ),
                )
                deferred.await()
            }
        }
        // Android 17 (API 37): targetSdk 37 apps need the runtime
        // ACCESS_LOCAL_NETWORK grant or the system blocks this app's
        // own sockets to LAN addresses.
        "permission.local_network" -> when {
            Build.VERSION.SDK_INT < 37 -> true
            hasPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) -> true
            else -> {
                val deferred = CompletableDeferred<Boolean>()
                localNetworkDeferred = deferred
                localNetworkLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                deferred.await()
            }
        }
        "permission.vpn" -> {
            val intent = arg as? Intent
            if (intent == null) {
                false
            } else {
                val deferred = CompletableDeferred<Boolean>()
                vpnDeferred = deferred
                vpnLauncher.launch(intent)
                deferred.await()
            }
        }
        "permission.battery" -> openBatterySettings()
        "activity.start" -> {
            (arg as? Intent)?.let { activity.startActivity(it) }
            true
        }
        else -> false
    }
}
