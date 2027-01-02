package io.nekohasekai.sfa.bg

import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import com.sbr.box.BuildConfig
import com.sbr.box.core.SingBoxNative
import io.nekohasekai.libbox.RustCore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter

/** Read only when explicitly requested through dumpsys on a debug build.
 * No polling, new IPC endpoint, logs, command lines or raw service status.
 */
internal object PowerSnapshot {
    fun dump(out: PrintWriter, args: Array<out String>?): Boolean {
        if (!BuildConfig.DEBUG || args?.singleOrNull() != "rsbox-power") return false
        val data = runCatching { collect() }.getOrNull()
        out.println("RSBOX_POWER " + (data?.toString() ?: "unavailable"))
        return true
    }

    private fun collect(): JSONObject {
        val handle = RustCore.requireServer().requireRunningHandle()
        val status = JSONObject(SingBoxNative.nativeStatus(handle))
        val native = status.getJSONObject("power")
        val counters = JSONObject()
        val keyPattern = Regex("[a-z_]{1,48}")
        native.keys().forEach { key ->
            if (keyPattern.matches(key) && native.get(key) is Number) {
                counters.put(key, native.getLong(key))
            }
        }
        check(counters.has("tun_read") && counters.has("dial_suppressed"))
        val uid = Process.myUid()
        val result = JSONObject()
            .put("pid", Process.myPid())
            .put("generation", status.getLong("generation"))
            .put("started", status.getLong("started_at"))
            .put("hz", Os.sysconf(OsConstants._SC_CLK_TCK))
            .put("elapsed_ms", SystemClock.elapsedRealtime())
            .put("cpu_ms", Process.getElapsedCpuTime())
            .put("uid_rx", TrafficStats.getUidRxPackets(uid))
            .put("uid_tx", TrafficStats.getUidTxPackets(uid))
            .put("power", counters)
        val tasks = JSONArray()
        var missed = 0
        File("/proc/self/task").listFiles().orEmpty().forEach { dir ->
            val row = runCatching { thread(File(dir, "stat").readText()) }.getOrNull()
            if (row == null) missed++ else tasks.put(row)
        }
        val process = thread(File("/proc/self/stat").readText())
        check(tasks.length() > 0)
        return result.put("start_ticks", process.getLong(1))
            .put("tasks", tasks).put("missed", missed)
    }

    /** Linux stat fields 1, 22, 14 + 15. A comm can contain ')' and spaces. */
    internal fun thread(raw: String, pid: Int = Process.myPid()): JSONArray {
        val a = raw.indexOf('(')
        val b = raw.lastIndexOf(')')
        val tid = raw.substring(0, a).trim().toInt()
        val rest = raw.substring(b + 1).trim().split(' ')
        val name = when (val comm = raw.substring(a + 1, b)) {
            "sb-tun-read", "sb-tun-write", "singbox-ffi", "RenderThread",
            "HeapTaskDaemon", "FinalizerDaemon", "Signal Catcher" -> comm
            else -> when {
                tid == pid -> "main"
                comm.startsWith("Binder:") || comm.startsWith("binder:") -> "binder"
                comm.startsWith("DefaultDispatch") -> "coroutine"
                comm.startsWith("tokio-runtime") -> "tokio"
                comm.matches(Regex("sb-w\\d+")) -> comm
                comm.matches(Regex("sb-wg\\d+")) -> comm
                comm.startsWith("sbffi-hub") -> "hub"
                else -> "other"
            }
        }
        return JSONArray().put(tid).put(rest[19].toLong())
            .put(rest[11].toLong() + rest[12].toLong()).put(name)
    }
}
