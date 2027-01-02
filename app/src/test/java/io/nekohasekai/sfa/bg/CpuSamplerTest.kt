package io.nekohasekai.sfa.bg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CpuSamplerTest {
    @Test
    fun parseStatReadsUtimePlusStime() {
        // fields: pid (comm) state ppid pgrp session tty tpgid flags
        // minflt cminflt majflt cmajflt utime stime ...
        val line = "1234 (tokio-runtime-w) R 1 2 3 0 -1 4194560 100 0 0 0 250 50 0 0 20 0 8 0 999"
        val stat = CpuSampler.parseStat(1234, line)!!
        assertEquals("tokio-runtime-w", stat.name)
        assertEquals("R", stat.state)
        assertEquals(300L, stat.ticks)
    }

    @Test
    fun parseStatHandlesSpacesAndParensInComm() {
        val line = "77 (a b)c) S 1 2 3 0 -1 0 0 0 0 0 10 5 0 0 20 0 1 0 1"
        val stat = CpuSampler.parseStat(77, line)!!
        assertEquals("a b)c", stat.name)
        assertEquals(15L, stat.ticks)
    }

    @Test
    fun counterRatesNormalizesPerSecond() {
        val prev = mapOf("tun_read" to 100L, "tun_read_bytes" to 6400L, "dns_query" to 10L)
        val cur = mapOf(
            "tun_read" to 1100L, "tun_read_bytes" to 70400L,
            "tun_written" to 500L, "tun_written_bytes" to 32000L,
            "dns_query" to 60L, "dns_udp_sent" to 25L,
            "dial_attempts" to 40L, "dial_failures" to 30L,
        )
        // 500ms interval: rates are 2x the deltas.
        val line = CpuSampler.counterRates(prev, cur, 500L)
        assertEquals(
            "counters/s tunR=2000pkt/128000B tunW=1000pkt/64000B" +
                " tunDnsR=0 tunDnsW=0 tunDropW=0 dnsQ=100 dnsUp=50" +
                " dial=80 dialFail=60 dialSupp=0",
            line,
        )
    }

    @Test
    fun parseStatRejectsGarbage() {
        assertNull(CpuSampler.parseStat(1, "not a stat line"))
        assertNull(CpuSampler.parseStat(1, "1 (x) R 1 2"))
    }
}
