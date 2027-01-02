package io.nekohasekai.sfa.bg

import android.content.Intent
import android.content.pm.PackageManager.NameNotFoundException
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.IBinder
import android.system.Os
import android.system.OsConstants
import android.util.Log
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.RustCore
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.ktx.toIpPrefix
import io.nekohasekai.sfa.ktx.toList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

class VPNService :
    VpnService(),
    PlatformInterfaceWrapper {
    companion object {
        private const val TAG = "VPNService"
    }

    private val service = BoxService(this, this)

    override fun dump(fd: java.io.FileDescriptor, writer: java.io.PrintWriter, args: Array<out String>?) {
        if (!PowerSnapshot.dump(writer, args)) super.dump(fd, writer, args)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) =
        service.onStartCommand(BoxService.requestTime(intent))

    override fun onBind(intent: Intent): IBinder {
        val binder = super.onBind(intent)
        if (binder != null) {
            return binder
        }
        return service.onBind()
    }

    override fun onTaskRemoved(rootIntent: Intent?) = service.onTaskRemoved()

    override fun onDestroy() {
        service.onDestroy()
    }

    override fun onRevoke() {
        runBlocking {
            withContext(Dispatchers.Main) {
                service.onRevoke()
            }
        }
    }

    override fun autoDetectInterfaceControl(fd: Int): Boolean = protect(fd)

    var systemProxyAvailable = false
    var systemProxyEnabled = false

    override fun openTun(options: TunOptions): Int {
        // A start/reload racing a stop must not establish a fresh
        // VPN interface behind teardown: nobody would close that
        // fd and the VPN icon would outlive the stop. Failing the
        // callback fails that start, which is already being torn
        // down. The check is generation-scoped: only the active,
        // uncancelled generation that entered the native
        // start/reload may establish, so a stopped generation's
        // late callback cannot hijack a newer generation's TUN.
        val tunGeneration = service.tunGenerationIfAllowed()
        if (tunGeneration < 0L) {
            Log.w(TAG, "openTun refused: ${service.tunOpenRefusal()}")
            error("android: service is stopping")
        }
        // Server owning this generation, for scoped lifecycle
        // reports below: a stale report must not land on a newer
        // generation's kernel globals.
        val tunServer = RustCore.activeServer
        if (prepare(this) != null) {
            Log.w(TAG, "openTun refused: missing vpn permission")
            error("android: missing vpn permission")
        }

        val builder =
            Builder()
                .setSession("sing-box")
                .setMtu(options.mtu)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        if (Settings.allowBypass) {
            builder.allowBypass()
        }

        val inet4Address = options.inet4Address
        while (inet4Address.hasNext()) {
            val address = inet4Address.next()
            builder.addAddress(address.address(), address.prefix())
        }

        val inet6Address = options.inet6Address
        while (inet6Address.hasNext()) {
            val address = inet6Address.next()
            builder.addAddress(address.address(), address.prefix())
        }

        if (options.autoRoute) {
            if (options.dnsMode.value != Libbox.DNSModeDisabled) {
                val dnsServerAddress = options.dnsServerAddress
                while (dnsServerAddress.hasNext()) {
                    builder.addDnsServer(dnsServerAddress.next())
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val inet4RouteAddress = options.inet4RouteAddress
                if (inet4RouteAddress.hasNext()) {
                    while (inet4RouteAddress.hasNext()) {
                        builder.addRoute(inet4RouteAddress.next().toIpPrefix())
                    }
                } else if (options.inet4Address.hasNext()) {
                    builder.addRoute("0.0.0.0", 0)
                }

                val inet6RouteAddress = options.inet6RouteAddress
                if (inet6RouteAddress.hasNext()) {
                    while (inet6RouteAddress.hasNext()) {
                        builder.addRoute(inet6RouteAddress.next().toIpPrefix())
                    }
                } else if (options.inet6Address.hasNext()) {
                    builder.addRoute("::", 0)
                }

                val inet4RouteExcludeAddress = options.inet4RouteExcludeAddress
                while (inet4RouteExcludeAddress.hasNext()) {
                    builder.excludeRoute(inet4RouteExcludeAddress.next().toIpPrefix())
                }

                val inet6RouteExcludeAddress = options.inet6RouteExcludeAddress
                while (inet6RouteExcludeAddress.hasNext()) {
                    builder.excludeRoute(inet6RouteExcludeAddress.next().toIpPrefix())
                }
            } else {
                check(options.hasRouteRanges ||
                    (!options.inet4RouteExcludeAddress.hasNext() && !options.inet6RouteExcludeAddress.hasNext())) {
                    "Android < 13 requires a core with route_range for route exclusions"
                }
                val inet4RouteAddress = options.inet4RouteRange
                if (inet4RouteAddress.hasNext()) {
                    while (inet4RouteAddress.hasNext()) {
                        val address = inet4RouteAddress.next()
                        builder.addRoute(address.address(), address.prefix())
                    }
                } else if (!options.hasRouteRanges && options.inet4Address.hasNext()) {
                    builder.addRoute("0.0.0.0", 0)
                }

                val inet6RouteAddress = options.inet6RouteRange
                if (inet6RouteAddress.hasNext()) {
                    while (inet6RouteAddress.hasNext()) {
                        val address = inet6RouteAddress.next()
                        builder.addRoute(address.address(), address.prefix())
                    }
                } else if (!options.hasRouteRanges && options.inet6Address.hasNext()) {
                    builder.addRoute("::", 0)
                }
            }

            // Two channels, kept separate:
            //  - Business traffic from this app (exit-IP query,
            //    profile/subscription downloads) enters the TUN
            //    like any other app, so it follows routing rules
            //    and shows up in kernel logs. This app is NOT
            //    excluded from its own VPN (config exclude_package
            //    naming it is still honoured below).
            //  - Kernel upstream sockets never enter the TUN:
            //    every egress socket is protect()ed before
            //    connect/send (R5 fail-closed: a failed protect
            //    blocks the dial), and `dns local` resolves via
            //    the LocalDNSTransport host callback on the
            //    underlying NOT_VPN default network, so neither
            //    can loop back into the TUN.
            val includePackage = options.includePackage
            if (includePackage.hasNext()) {
                while (includePackage.hasNext()) {
                    val nextPackage = includePackage.next()
                    try {
                        builder.addAllowedApplication(nextPackage)
                        Log.d("VPNService", "addAllowedApplication: $nextPackage")
                    } catch (e: NameNotFoundException) {
                        Log.e("VPNService", "addAllowedApplication failed", e)
                    }
                }
            } else {
                val excluded = mutableSetOf<String>()
                val excludePackage = options.excludePackage
                while (excludePackage.hasNext()) {
                    excluded.add(excludePackage.next())
                }
                for (nextPackage in excluded) {
                    try {
                        builder.addDisallowedApplication(nextPackage)
                        Log.d("VPNService", "addDisallowedApplication: $nextPackage")
                    } catch (e: NameNotFoundException) {
                        Log.e("VPNService", "addDisallowedApplication failed", e)
                    }
                }
            }
        }

        if (options.isHTTPProxyEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            systemProxyAvailable = true
            systemProxyEnabled = Settings.systemProxyEnabled
            if (systemProxyEnabled) {
                builder.setHttpProxy(
                    ProxyInfo.buildDirectProxy(
                        options.httpProxyServer,
                        options.httpProxyServerPort,
                        options.httpProxyBypassDomain.toList(),
                    ),
                )
            }
        } else {
            systemProxyAvailable = false
            systemProxyEnabled = false
        }

        // Reload/switch re-enters openTun on the same service object
        // while the previous VPN fd is still open (the Rust reload
        // path never calls handler.serviceStop, which is what closed
        // it in libbox). Close the previous interface first: leaving
        // it open leaks one fd per reload and can make establish()
        // return null ("not prepared or revoked") while the old
        // interface is still the active VPN.
        if (service.closeVpnFd()) {
            // Previous routes withdrawn; until the new
            // interface establishes, egress is not captured.
            // Same generation only (reload re-entry): re-check
            // before reporting so a stop landing in between is
            // not overwritten back to STARTING.
            if (service.tunGenerationIfAllowed() == tunGeneration) {
                RustCore.reportVpnLifecycle(
                    RustCore.VpnLifecycle.STARTING, true, tunServer,
                )
            }
        }
        // establish() returns null transiently while the
        // previous generation's interface is still being
        // released (stop-during-start then immediate
        // restart). Retry briefly instead of failing the
        // whole start with an opaque open_tun code 1; a
        // stop landing during the retry still refuses.
        var pfd = builder.establish()
        var establishAttempt = 0
        while (pfd == null && establishAttempt < 10 &&
            service.tunGenerationIfAllowed() == tunGeneration
        ) {
            establishAttempt++
            Log.w(TAG, "openTun establish returned null, retry $establishAttempt")
            Thread.sleep(200)
            pfd = builder.establish()
        }
        if (pfd == null) {
            Log.e(TAG, "openTun establish failed after $establishAttempt retries")
            error("android: the application is not prepared or is revoked")
        }
        if (!service.adoptVpnFd(pfd)) {
            // Generation condemned while establish() ran; the
            // fd is already closed by adoptVpnFd.
            Log.w(TAG, "openTun fd refused: generation $tunGeneration no longer active")
            error("android: service is stopping")
        }
        // Routes now capture egress: every kernel socket must
        // protect() successfully before connect/send, or the
        // dial is blocked (R5 fail-closed). Reported here,
        // inside the openTun callback, before the kernel
        // resumes dialling; the native call takes no service
        // lock, so this cannot deadlock against nativeStart.
        // Generation re-checked: a stop landing during
        // establish() already reported STOPPING and must not be
        // overwritten back to RUNNING; teardown's fd sweep
        // closes this interface.
        if (service.tunGenerationIfAllowed() == tunGeneration) {
            RustCore.reportVpnLifecycle(
                RustCore.VpnLifecycle.RUNNING, false, tunServer,
            )
        }
        // Hand the pfd's own fd number to the kernel WITHOUT
        // dup+detach: packet_channel_from_fd dups it again inside
        // the kernel and owns only that dup, assuming the host
        // keeps (and closes) its original handle. The old
        // dup+detach here leaked the detached fd forever -- nobody
        // ever closed it -- so the VPN interface (and the
        // status-bar VPN icon) stayed alive after every stop even
        // though stopSelf ran and both other fds closed.
        // The kernel's TUN fd reader is a blocking-read thread that
        // exits on the first read error. Android hands out the VPN
        // fd in non-blocking mode (the Go libbox stack set it up
        // for its netpoller itself), so a bare fd makes the reader
        // die on EAGAIN before any packet arrives and the whole
        // TUN data plane silently blackholes while the service
        // reports Started. Clear O_NONBLOCK before handing over
        // (file status flags are shared with the kernel's dup).
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val flags = Os.fcntlInt(pfd.fileDescriptor, OsConstants.F_GETFL, 0)
            Log.i(TAG, "openTun fd flags=$flags nonblock=${flags and OsConstants.O_NONBLOCK != 0}")
            if (flags and OsConstants.O_NONBLOCK != 0) {
                Os.fcntlInt(
                    pfd.fileDescriptor,
                    OsConstants.F_SETFL,
                    flags and OsConstants.O_NONBLOCK.inv(),
                )
            }
        } else {
            Log.w(TAG, "openTun: API <30 cannot clear O_NONBLOCK (Os.fcntlInt), TUN may blackhole")
        }
        return pfd.fd
    }

    override fun sendNotification(notification: Notification) = service.sendNotification(notification)

    override fun cancelNotification(identifier: String, typeID: Int) = service.cancelNotification(identifier, typeID)
}
