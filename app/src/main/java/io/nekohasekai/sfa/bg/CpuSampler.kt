package io.nekohasekai.sfa.bg

import android.content.Context
import android.os.Build
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.sbr.box.BuildConfig
import com.sbr.box.core.SingBoxNative
import io.nekohasekai.libbox.RustCore
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Startup CPU diagnostic (.110): samples every thread of the current
 * process from /proc/self/task for the first minutes after process
 * start, so a startup CPU spike can be attributed to a named thread
 * instead of guessed at. Runs in both the UI process and :core
 * (Application.onCreate), each writing its own file under
 * externalFilesDir/cpu-sample/; the log page shares both files.
 *
 * Cost: one /proc scan per interval (500ms for 60s, then 2s to
 * 180s), then the sampler thread exits. The sampler's own thread
 * (cpu-sampler) is included in the output so its cost is visible.
 *
 * .111: the :core sampler also polls the kernel power counters
 * each interval and appends per-second rates (TUN packets/bytes
 * in/out, DNS queries vs upstream sends, dial attempts/failures).
 * The .110 sample showed the data plane burning ~1.9 cores with
 * tun read/write and all workers hot together, which fits a
 * packet loop; packet+byte rates separate a small-packet loop
 * (huge pkt/s, tiny B/s) from real traffic or expensive
 * per-packet work (normal pkt/s, still hot).
 */
object CpuSampler {
    private const val TAG = "RsBoxCpu"
    private val started = AtomicBoolean(false)

    data class ThreadStat(val tid: Int, val name: String, val state: String, val ticks: Long)

    /** Parse one /proc/<pid>/task/<tid>/stat line. comm may contain
     * spaces and parentheses, so fields are taken after the last ')':
     * remainder[0] is state (field 3), utime is field 14 and stime
     * field 15, i.e. remainder indices 11 and 12. */
    internal fun parseStat(tid: Int, line: String): ThreadStat? {
        val close = line.lastIndexOf(')')
        val open = line.indexOf('(')
        if (open < 0 || close <= open) return null
        val name = line.substring(open + 1, close)
        val rest = line.substring(close + 1).trim().split(Regex("\\s+"))
        if (rest.size < 13) return null
        val utime = rest[11].toLongOrNull() ?: return null
        val stime = rest[12].toLongOrNull() ?: return null
        return ThreadStat(tid, name, rest[0], utime + stime)
    }

    /** Kernel power-counter fields reported as per-second rates. */
    internal val counterFields = listOf(
        "tun_read", "tun_read_bytes", "tun_written", "tun_written_bytes",
        "tun_dns_read", "tun_dns_written", "tun_write_dropped",
        "dns_query", "dns_udp_sent", "dns_stream_written",
        "dns_https_submitted", "dns_quic_submitted",
        "dial_attempts", "dial_failures", "dial_suppressed",
    )

    /** Format counter deltas as per-second rates. Pure function
     * over plain maps so it is unit-testable without Android JSON.
     * Missing fields count as 0 (older kernel without the field). */
    internal fun counterRates(
        prev: Map<String, Long>,
        cur: Map<String, Long>,
        intervalMs: Long,
    ): String {
        fun rate(field: String): Long {
            val delta = ((cur[field] ?: 0L) - (prev[field] ?: 0L)).coerceAtLeast(0L)
            return delta * 1000L / intervalMs.coerceAtLeast(1L)
        }
        val dnsUpstream = rate("dns_udp_sent") + rate("dns_stream_written") +
            rate("dns_https_submitted") + rate("dns_quic_submitted")
        return "counters/s tunR=${rate("tun_read")}pkt/${rate("tun_read_bytes")}B" +
            " tunW=${rate("tun_written")}pkt/${rate("tun_written_bytes")}B" +
            " tunDnsR=${rate("tun_dns_read")} tunDnsW=${rate("tun_dns_written")}" +
            " tunDropW=${rate("tun_write_dropped")}" +
            " dnsQ=${rate("dns_query")} dnsUp=$dnsUpstream" +
            " dial=${rate("dial_attempts")} dialFail=${rate("dial_failures")}" +
            " dialSupp=${rate("dial_suppressed")}"
    }

    /** Poll kernel power counters; null when the service is not
     * running (never call nativeStatus on a stopped service: the
     * kernel lazily recreates an empty engine for snapshots). */
    private fun pollCounters(): Map<String, Long>? = runCatching {
        val handle = RustCore.requireServer().requireRunningHandle()
        val power = JSONObject(SingBoxNative.nativeStatus(handle)).getJSONObject("power")
        counterFields.associateWith { field -> power.optLong(field, 0L) }
    }.getOrNull()

    fun start(context: Context, label: String) {
        if (!started.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        Thread({ runCatching { sample(appContext, label) }
            .onFailure { Log.w(TAG, "sampler failed: ${it.message}") } }, "cpu-sampler")
            .apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1; start() }
    }

    private fun snapshot(): Map<Int, ThreadStat> {
        val out = HashMap<Int, ThreadStat>()
        val tasks = File("/proc/self/task").listFiles() ?: return out
        for (task in tasks) {
            val tid = task.name.toIntOrNull() ?: continue
            val line = runCatching { File(task, "stat").readText() }.getOrNull() ?: continue
            parseStat(tid, line)?.let { out[tid] = it }
        }
        return out
    }

    private fun sample(context: Context, label: String) {
        val ticksPerSecond = runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }
            .getOrDefault(100L).coerceAtLeast(1L)
        fun ticksToMs(ticks: Long) = ticks * 1000L / ticksPerSecond

        val dir = File(context.getExternalFilesDir(null), "cpu-sample").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val pid = Process.myPid()
        val file = File(dir, "cpu-sample-$label-$stamp-pid$pid.log")
        val latest = File(dir, "latest-$label.log")
        val out = StringBuilder()
        fun emit(line: String) {
            out.append(line).append('\n')
            runCatching { file.writeText(out.toString()); latest.writeText(out.toString()) }
        }

        emit("RsBox CPU sample proc=$label pid=$pid version=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        emit("device=${Build.MANUFACTURER} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT} cores=${Runtime.getRuntime().availableProcessors()} ticksPerSecond=$ticksPerSecond start=$stamp")
        emit("interval: 500ms x 60s, then 2s to 180s; cpu% is percent of one core")
        if (label == "core") {
            emit("counters/s: kernel power-counter rates per interval (na = service not running)")
        }
        Log.i(TAG, "sampling started proc=$label pid=$pid file=${file.name}")

        val startNs = System.nanoTime()
        var prev = snapshot()
        var prevNs = startNs
        val cumulative = HashMap<Int, Long>()
        val names = HashMap<Int, String>()
        prev.values.forEach { names[it.tid] = it.name }
        emit("t=+0.0s threads=${prev.size} (baseline)")
        // Counter baseline: first successful poll only sets the
        // baseline (rates start next interval) so a service that
        // was already running does not fake a huge first rate.
        var prevCounters: Map<String, Long>? = if (label == "core") pollCounters() else null
        var firstCounters: Map<String, Long>? = prevCounters
        var lastCounters: Map<String, Long>? = prevCounters

        while (true) {
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            if (elapsedMs >= 180_000L) break
            Thread.sleep(if (elapsedMs < 60_000L) 500L else 2_000L)
            val nowNs = System.nanoTime()
            val intervalMs = ((nowNs - prevNs) / 1_000_000L).coerceAtLeast(1L)
            val cur = snapshot()
            val deltas = ArrayList<Triple<ThreadStat, Long, Long>>() // stat, deltaTicks, cumulativeTicks
            var totalDelta = 0L
            for ((tid, stat) in cur) {
                names[tid] = stat.name
                val before = prev[tid]?.ticks
                // New threads count from their own start (ticks since
                // creation); that is exactly the startup cost we want.
                val delta = if (before == null) stat.ticks else (stat.ticks - before).coerceAtLeast(0L)
                if (delta > 0L) {
                    cumulative[tid] = (cumulative[tid] ?: 0L) + delta
                    totalDelta += delta
                    deltas.add(Triple(stat, delta, cumulative[tid] ?: delta))
                }
            }
            deltas.sortByDescending { it.second }
            val tSec = (nowNs - startNs) / 1_000_000_000.0
            val totalMs = ticksToMs(totalDelta)
            val top = deltas.take(12).joinToString(" | ") { (stat, delta, cum) ->
                val ms = ticksToMs(delta)
                "${stat.name}[${stat.tid},${stat.state}] ${ms}ms ${ms * 100 / intervalMs}% cum=${ticksToMs(cum)}ms"
            }
            emit("t=+%.1fs threads=%d total=%dms %d%% %s".format(Locale.US, tSec, cur.size, totalMs, totalMs * 100 / intervalMs, top))
            if (label == "core") {
                val curCounters = pollCounters()
                when {
                    curCounters == null -> {
                        emit("t=+%.1fs counters/s na (service not running)".format(Locale.US, tSec))
                        prevCounters = null
                    }
                    prevCounters == null -> {
                        emit("t=+%.1fs counters baseline (rates from next interval)".format(Locale.US, tSec))
                        if (firstCounters == null) firstCounters = curCounters
                        prevCounters = curCounters
                        lastCounters = curCounters
                    }
                    else -> {
                        emit("t=+%.1fs %s".format(Locale.US, tSec, counterRates(prevCounters!!, curCounters, intervalMs)))
                        prevCounters = curCounters
                        lastCounters = curCounters
                    }
                }
            }
            prev = cur
            prevNs = nowNs
        }

        val first = firstCounters
        val last = lastCounters
        if (label == "core" && first != null && last != null && first !== last) {
            emit("=== counter totals over sampling window ===")
            emit(counterFields.joinToString(" ") { field ->
                "$field=${((last[field] ?: 0L) - (first[field] ?: 0L)).coerceAtLeast(0L)}"
            })
        }
        emit("=== cumulative top threads (whole sampling window) ===")
        cumulative.entries.sortedByDescending { it.value }.take(30).forEach { (tid, ticks) ->
            emit("${names[tid] ?: "?"}[$tid] ${ticksToMs(ticks)}ms")
        }
        emit("=== done proc=$label ===")
        Log.i(TAG, "sampling done proc=$label file=${file.name}")
    }
}
