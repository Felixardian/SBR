package io.nekohasekai.sfa.utils

import android.os.Debug
import android.os.Process
import java.io.File

/** Call locally in each process. TOTAL PSS includes Android's system accounting.
 * RSS and its components describe resident pages, not additive process costs. */
internal object ProcessMemory {
    private val residentKeys = mapOf(
        "VmRSS" to "rss",
        "RssAnon" to "rssAnon",
        "RssFile" to "rssFile",
        "RssShmem" to "rssShmem",
    )

    class Sample(val memoryInfo: Debug.MemoryInfo, val fields: Map<String, Long>)

    fun read(): Sample {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        val resident = runCatching {
            File("/proc/self/status").useLines { residentBytes(it) }
        }.getOrDefault(emptyMap())
        return Sample(
            info,
            resident + mapOf(
                "pss" to info.totalPss * 1024L,
                "cpuMs" to Process.getElapsedCpuTime(),
            ),
        )
    }

    // Vendor builds can omit summary counters. Missing is distinct from zero.
    internal fun summaryBytes(kib: String?): Long? =
        kib?.toLongOrNull()?.takeIf { it in 0..Long.MAX_VALUE / 1024L }?.times(1024L)

    internal fun residentBytes(lines: Sequence<String>): Map<String, Long> = buildMap {
        for (line in lines) {
            val name = residentKeys[line.substringBefore(':')] ?: continue
            val kib = line.substringAfter(':').trim().removeSuffix("kB").trim().toLongOrNull() ?: continue
            if (kib in 0..Long.MAX_VALUE / 1024L) put(name, kib * 1024L)
        }
    }
}
