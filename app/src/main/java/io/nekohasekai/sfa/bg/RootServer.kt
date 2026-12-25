package io.nekohasekai.sfa.bg

import android.content.Intent
import android.content.pm.PackageInfo
import android.os.IBinder
import com.topjohnwu.superuser.ipc.RootService
import io.nekohasekai.sfa.vendor.PrivilegedServiceUtils

/**
 * Root process service. Only installed-package listing remains (root
 * package query for per-app proxy); the former shell/bridge/
 * auto-redirect/neighbor surface was removed because the Rust kernel
 * never calls those platform methods.
 */
class RootServer : RootService() {

    private val binder = object : IRootService.Stub() {
        override fun destroy() {
            stopSelf()
        }

        override fun getInstalledPackages(flags: Int, userId: Int): ParceledListSlice<PackageInfo> {
            val allPackages = PrivilegedServiceUtils.getInstalledPackages(flags, userId)
            return ParceledListSlice(allPackages)
        }
    }

    override fun onBind(intent: Intent): IBinder = binder
}
