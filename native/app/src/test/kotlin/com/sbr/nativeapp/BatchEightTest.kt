package com.sbr.nativeapp

import org.junit.Assert.*
import org.junit.Test

class BatchEightTest {
    private fun reject(block: () -> Unit) { assertTrue(runCatching(block).isFailure) }

    @Test fun acceptsIpAndDns() {
        assertEquals("::1", validHost("[::1]"))
        assertEquals("127.0.0.1", validHost(" 127.0.0.1 "))
        assertEquals("box.example", validHost("box.example"))
    }

    @Test fun rejectsInvalidTargets() {
        for (s in listOf(" ", "--help", "a b", "a/b", "bad:3", "http://a", "127.1", "01.0.0.1",
                "300.3.4.5", "a\nb", ".a", "a..b", "a-", "[::1]:5201", "a".repeat(64))) reject { validHost(s) }
    }

    @Test fun tcpArgumentsAreBounded() {
        val req = PerfRequest("localhost", "5201", "2", "2", true)
        assertEquals(listOf("-c", "localhost", "-p", "5201", "-t", "2", "-P", "2", "-J", "--connect-timeout", "5000", "-R"), req.args)
        for (p in listOf("-1", "0", "65536", "1 -s")) reject { PerfRequest("localhost", p, "1", "1", false) }
        for (t in listOf("0", "61", "")) reject { PerfRequest("localhost", "5201", t, "1", false) }
        for (n in listOf("-1", "0", "9")) reject { PerfRequest("localhost", "5201", "1", n, false) }
    }

    @Test fun udpPacingIsPerStream() {
        assertEquals(listOf("-u", "-l", "1200", "-b", "500M"), PerfRequest("::1", "5201", "10", "2", false, "500").args.takeLast(5))
        for (n in listOf("0", "-1", "501")) reject { PerfRequest("::1", "5201", "10", "2", false, n) }
    }

    @Test fun parsesBothDirections() {
        val report = PerfResult.parse("""{"end":{"sum_sent":{"bits_per_second":2300000},
            "sum_received":{"bits_per_second":2000000,"bytes":250000}}}""")
        assertEquals(2.3, report.sent, .0001)
        assertEquals(2.0, report.received, .0001)
        assertNull(report.loss)
        assertEquals(250000L, report.bytes)
    }

    @Test fun udpSummaryFallback() {
        val report = PerfResult.parse("""{"end":{"sum":{"bits_per_second":100,"bytes":12,"lost_percent":0,"jitter_ms":2.25}}}""")
        assertEquals(2.25, requireNotNull(report.jitter), .0001)
        assertEquals(0.0, requireNotNull(report.loss), .0001)
    }

    @Test fun noInventedResults() {
        for (s in listOf("{}", "bad", """{"error":"failed"}""", """{"end":{"sum":{"bits_per_second":-1,"bytes":0}}}"""))
            reject { PerfResult.parse(s) }
    }

    @Test fun normalizesServerAddresses() {
        assertEquals("https://box.example:9090", remoteAddress("Box.example:9090"))
        assertEquals("http://[::1]:9090", remoteAddress("http://[::1]:9090/"))
        assertEquals("https://localhost", remoteAddress("https://localhost"))
    }

    @Test fun excludesEmbeddedSecretsAndPaths() {
        listOf("http://a:1/path","https://b?x","https://b#f","http://u@localhost:99","ftp://b",
            "file:///x", "localhost", "b:0", "localhost:70000", "https://a:").forEach { reject { remoteAddress(it) } }
    }

    @Test fun consoleHasNoAccessToSensitiveFields() {
        val marker = "private-example"
        val state = Dashboard(profile = marker, error = marker, logs = listOf(marker))
        listOf("help", "mem", "logs", "profile", "traffic", "dns", "clear", "status", marker).forEach {
            assertFalse(consoleReply(it, state, null, Footprint()).contains(marker))
        }
        assertTrue(consoleReply(" STATUS ", state, null, Footprint()).contains("OFF"))
        assertTrue(consoleReply("status && other", state, null, Footprint()).startsWith("未知"))
        assertEquals("", consoleReply("clear", state, null, Footprint()))
    }

    @Test fun toolsReturnToCaller() {
        val root = listOf(Page.HOME, Page.TOOLS)
        listOf(Page.IPERF, Page.TERMINAL, Page.REMOTE, Page.CUSTOM).forEach {
            assertEquals(root, nextRoute(root, it).dropLast(1))
        }
        val stack = root + Page.TERMINAL + Page.LOGS
        assertEquals(root + Page.TERMINAL, nextRoute(stack, Page.TERMINAL))
    }
}
