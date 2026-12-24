package io.nekohasekai.sfa.flutter

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.utils.CommandTarget

/**
 * Runtime facts the home status card needs: when the service started
 * (for the uptime row) and the underlying network type (for the 网络
 * row). Both were missing from home.snapshot, so the card showed
 * 宿主未提供 / 未提供 placeholders.
 */
internal object FlutterRuntimeInfo {
    /** Unix seconds the service started, 0 unless it is running. */
    fun startedAtSeconds(status: Status): Long {
        if (status != Status.Started) return 0L
        return runCatching { CommandTarget.standaloneClient().startedAt }
            .getOrDefault(0L)
            .coerceAtLeast(0L)
    }

    /**
     * Underlying transport: wifi / cellular / ethernet / other / none.
     * The active network is the VPN itself while the service runs, so
     * scan all networks for a non-VPN internet network instead;
     * Wi-Fi wins over cellular when both are up (it carries the
     * default route in that case).
     */
    fun networkType(context: Context): String = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java)
            ?: return "none"
        var cellular = false
        var ethernet = false
        var other = false
        for (network in manager.allNetworks) {
            val capabilities = manager.getNetworkCapabilities(network) ?: continue
            if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
            if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            when {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> return "wifi"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> cellular = true
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> ethernet = true
                else -> other = true
            }
        }
        when {
            ethernet -> "ethernet"
            cellular -> "cellular"
            other -> "other"
            else -> "none"
        }
    }.getOrDefault("none")
}
