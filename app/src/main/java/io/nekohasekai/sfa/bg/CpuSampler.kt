package io.nekohasekai.sfa.bg

import android.content.Context
import android.os.Build
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.sbr.box.BuildConfig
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
        Log.i(TAG, "sampling started proc=$label pid=$pid file=${file.name}")

        val startNs = System.nanoTime()
        var prev = snapshot()
        var prevNs = startNs
        val cumulative = HashMap<Int, Long>()
        val names = HashMap<Int, String>()
        prev.values.forEach { names[it.tid] = it.name }
        emit("t=+0.0s threads=${prev.size} (baseline)")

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
            prev = cur
            prevNs = nowNs
        }

        emit("=== cumulative top threads (whole sampling window) ===")
        cumulative.entries.sortedByDescending { it.value }.take(30).forEach { (tid, ticks) ->
            emit("${names[tid] ?: "?"}[$tid] ${ticksToMs(ticks)}ms")
        }
        emit("=== done proc=$label ===")
        Log.i(TAG, "sampling done proc=$label file=${file.name}")
    }
}
