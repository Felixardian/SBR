package io.nekohasekai.sfa.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class ProcessMemoryTest {
    @Test fun onlyResidentFieldsAreConvertedFromKiB() {
        val status = sequenceOf(
            "VmRSS:\t 7340032 kB", "RssAnon: 128 kB", "RssFile: broken", "RssShmem: -2 kB",
            "VmSize: 99999 kB", "Pss: 231 kB",
        )
        assertEquals(mapOf("rss" to 7340032L * 1024, "rssAnon" to 131072L), ProcessMemory.residentBytes(status))
    }
}
