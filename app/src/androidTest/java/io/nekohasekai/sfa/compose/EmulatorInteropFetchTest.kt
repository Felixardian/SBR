package io.nekohasekai.sfa.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Emulator interop traffic source. Runs in the test app process
 * (its own uid, not excluded from the VPN like the app itself), so
 * its DNS resolution and TCP connection really enter the TUN --
 * unlike adb shell (uid 2000), whose sockets Android may route
 * around the VPN despite `ip route get` showing tun0.
 *
 * Driven by scripts/emulator-interop/run.py:
 *   am instrument -w -e class ...EmulatorInteropFetchTest \
 *     -e host interop.test -e port 18080 -e path /proto-ss2022-x \
 *     -e expect x com.sbr.box.rusttest.test/androidx.test.runner.AndroidJUnitRunner
 *
 * Raw socket (not HttpURLConnection) to avoid cleartext policy;
 * InetAddress resolution still goes through the system resolver
 * and therefore the VPN DNS hijack address.
 */
@RunWith(AndroidJUnit4::class)
class EmulatorInteropFetchTest {
    @Test
    fun fetch() {
        val args = InstrumentationRegistry.getArguments()
        // Smoke suite runs every androidTest without interop
        // arguments; the interop harness always passes them.
        assumeTrue("interop fetch arguments present", args.getString("host") != null)
        val host = args.getString("host")!!
        val port = (args.getString("port") ?: "18080").toInt()
        val path = args.getString("path") ?: "/"
        val expect = args.getString("expect") ?: error("missing expect argument")
        val hostHeader = args.getString("hostHeader") ?: host
        val address = java.net.InetAddress.getByName(host)
        println("INTEROP_FETCH resolved $host -> ${address.hostAddress}")
        Socket().use { socket ->
            socket.connect(InetSocketAddress(address, port), 15_000)
            socket.soTimeout = 15_000
            val request = "GET $path HTTP/1.0\r\nHost: $hostHeader\r\n\r\n"
            socket.getOutputStream().write(request.toByteArray())
            socket.getOutputStream().flush()
            val body = socket.getInputStream().readBytes().decodeToString()
            println("INTEROP_FETCH body=$body")
            assertTrue("expected '$expect' in response: $body", body.contains(expect))
        }
    }
}
