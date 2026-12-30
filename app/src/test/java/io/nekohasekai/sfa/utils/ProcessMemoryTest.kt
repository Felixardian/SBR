package io.nekohasekai.sfa.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class ProcessMemoryTest {
    @Test fun summaryKiBPreservesMissingAndZero() {
        assertEquals(0L, ProcessMemory.summaryBytes("0"))
        assertEquals(4194304L, ProcessMemory.summaryBytes("4096"))
        for (invalid in listOf(null, "-1", "unknown", Long.MAX_VALUE.toString())) {
            assertEquals(null, ProcessMemory.summaryBytes(invalid))
        }
    }

    @Test fun onlyResidentFieldsAreConvertedFromKiB() {
        val status = sequenceOf(
            "VmRSS:\t 7340032 kB", "RssAnon: 128 kB", "RssFile: broken", "RssShmem: -2 kB",
            "VmSize: 99999 kB", "Pss: 231 kB",
        )
        assertEquals(mapOf("rss" to 7340032L * 1024, "rssAnon" to 131072L), ProcessMemory.residentBytes(status))
    }
}
