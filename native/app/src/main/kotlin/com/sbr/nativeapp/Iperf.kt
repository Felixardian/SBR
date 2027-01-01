package com.sbr.nativeapp

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

internal fun validHost(raw: String): String {
    val value = raw.trim()
    require(value.length in 1..253 && value.none { it.isISOControl() || it.isWhitespace() })
    if (':' in value) {
        val literal = value.removeSurrounding("[", "]")
        require(literal.matches(Regex("[0-9a-fA-F:.]+")))
        require(URI("https://[$literal]/").host != null)
        return literal
    }
    require(value.split('.').all { part ->
        part.length in 1..63 && part.first() != '-' && part.last() != '-' &&
            part.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }
    })
    if (value.all { it.isDigit() || it == '.' }) {
        val parts = value.split('.')
        require(parts.size == 4 && parts.all { it.length <= 3 && it.toInt() in 0..255 && it.toInt().toString() == it })
    }
    return value
}

internal class PerfRequest(host: String, port: String, time: String, flows: String,
                           val reverse: Boolean, udpMbps: String? = null) {
    val seconds = time.toInt().also { require(it in 1..60) }
    val args = buildList {
        addAll(listOf("-c", validHost(host), "-p", port.toInt().also { require(it in 1..65535) }.toString(),
            "-t", seconds.toString(), "-P", flows.toInt().also { require(it in 1..8) }.toString(),
            "-J", "--connect-timeout", "5000"))
        if (reverse) add("-R")
        if (udpMbps != null) {
            val speed = udpMbps.toInt().also { require(it in 1..1000) }
            require(speed * flows.toInt() <= 1000)
            addAll(listOf("-u", "-l", "1200", "-b", "${speed}M"))
        }
    }
}

internal data class PerfResult(val sent: Double, val received: Double, val bytes: Long,
                               val loss: Double?, val jitter: Double?) {
    companion object {
        fun parse(json: String): PerfResult {
            val root = JSONObject(json)
            require(!root.has("error"))
            val end = root.getJSONObject("end")
            val sent = end.optJSONObject("sum_sent") ?: end.getJSONObject("sum")
            val received = end.optJSONObject("sum_received") ?: end.getJSONObject("sum")
            fun rate(value: JSONObject) = value.getDouble("bits_per_second").also {
                require(it.isFinite() && it >= 0)
            } / 1_000_000
            fun metric(name: String) = received.optDouble(name).takeIf { it.isFinite() && it >= 0 }
            return PerfResult(rate(sent), rate(received), received.getLong("bytes").also { require(it >= 0) },
                metric("lost_percent"), metric("jitter_ms"))
        }
    }
}

// Run the packaged PIE as the app UID. No shell, stdin, downloaded code or user-defined flags.
// A separate drain keeps a full stdout pipe from blocking waitFor or cancellation.
internal suspend fun runPerf(context: Context, request: PerfRequest) = runInterruptible(Dispatchers.IO) {
    val exe = File(context.applicationInfo.nativeLibraryDir, "libiperf3.so")
    check(exe.canExecute())
    val builder = ProcessBuilder(listOf(exe.absolutePath) + request.args)
    builder.environment()["TMPDIR"] = context.cacheDir.absolutePath
    builder.redirectError(ProcessBuilder.Redirect.to(File("/dev/null")))
    val process = builder.start()
    val output = ByteArrayOutputStream()
    val drain = kotlin.concurrent.thread(name = "rsbox-iperf", isDaemon = true) {
        try {
            process.inputStream.use { stream ->
                val block = ByteArray(8192)
                while (true) {
                    val n = stream.read(block)
                    if (n < 0) break
                    if (output.size() + n > 1024 * 1024) {
                        process.destroyForcibly()
                        break
                    }
                    output.write(block, 0, n)
                }
            }
        } catch (_: IOException) { /* Interrupted or closed pipe. */ }
    }
    try {
        process.outputStream.close()
        if (!process.waitFor(request.seconds + 15L, TimeUnit.SECONDS)) throw java.net.SocketTimeoutException()
        drain.join(1500)
        if (drain.isAlive || process.exitValue() != 0) throw IOException()
        PerfResult.parse(output.toString("UTF-8"))
    } finally {
        if (process.isAlive) process.destroyForcibly()
        process.inputStream.close()
    }
}

@Composable internal fun ToolButton(label: String, enabled: Boolean = true, action: () -> Unit) {
    val p = palette
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .iosPress(action, enabled = enabled, scale = 0.97f, dim = 0.88f)
        .clip(RoundedCornerShape(16.dp))
        .background(if (enabled) p.primary else p.dim.copy(.12f)), Alignment.Center) {
        Label(label, 16, if (enabled) onAccent(p) else p.dim, FontWeight.SemiBold)
    }
}

@Composable private fun ColumnScope.PerfField(title: String, value: String, change: (String) -> Unit) {
    Label(title, 13, palette.dim)
    Gap(6)
    Field(value, title) { change(it.filter { c -> c in '0'..'9' }.take(6)) }
}

@Composable internal fun IperfPage(a: MainActivity) {
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("5201") }
    var seconds by remember { mutableStateOf("10") }
    var flows by remember { mutableStateOf("1") }
    var speed by remember { mutableStateOf("10") }
    var udp by remember { mutableStateOf(false) }
    var reverse by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<PerfResult?>(null) }
    DisposableEffect(a) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) job?.cancel()
        }
        a.lifecycle.addObserver(observer)
        onDispose { a.lifecycle.removeObserver(observer) }
    }
    var elapsed by remember { mutableIntStateOf(0) }
    var last by remember { mutableStateOf("") }
    LaunchedEffect(job) {
        while (job != null) { delay(1000); elapsed++ }
    }
    fun start() {
        if (job != null) return
        val request = runCatching { PerfRequest(host, port, seconds, flows, reverse, speed.takeIf { udp }) }.getOrNull()
        if (request == null) {
            result = null
            error = "请检查主机、端口（1–65535）、时长（1–60 秒）和并行数（1–8）。UDP 总带宽上限 1000 Mbps。"
            return
        }
        last = (if (udp) "UDP" else "TCP") + (if (reverse) " 下载" else " 上传") + " · $seconds 秒 · $flows 路"
        error = ""
        result = null
        elapsed = 0
        job = scope.launch {
            try { result = runPerf(a.applicationContext, request) }
            catch (e: CancellationException) { error = "已停止测试"; throw e }
            catch (_: java.net.SocketTimeoutException) { error = "测试超时，已停止客户端" }
            catch (_: IllegalStateException) { error = "未找到可运行的 iPerf3 客户端" }
            catch (_: Exception) { error = "测试失败。请检查地址、网络和服务端是否已启动 iPerf3。" }
            finally { job = null }
        }
    }
    Column {
        Header(a, "iPerf3")
        ScrollBody(top = 12) {
            if (job != null || result != null) {
                Group {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Label(last, 15, palette.dim)
                        Gap(12)
                        val r = result
                        if (r != null) {
                            fun number(n: Double) = String.format(Locale.ROOT, "%.2f", n)
                            Label(number(r.received) + " Mbps", 30, palette.primary, FontWeight.Bold)
                            Hint("接收端 · ${amount(r.bytes)}    发送端 · ${number(r.sent)} Mbps")
                            if (r.loss != null) Hint("丢包 ${number(r.loss)}%    抖动 ${r.jitter?.let(::number) ?: "—"} ms")
                        } else {
                            Label("测试中 · $elapsed 秒", 22, palette.primary, FontWeight.SemiBold)
                            Gap(16)
                            ToolButton("停止测试") { job?.cancel() }
                        }
                    }
                }
                Gap(14)
            }
            if (job == null) {
                Group {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Segments(listOf("TCP", "UDP"), if (udp) 1 else 0) { udp = it == 1 }
                        Gap(12)
                        Segments(listOf("上传", "下载"), if (reverse) 1 else 0) { reverse = it == 1 }
                        Gap(16)
                        Label("服务器地址", 13, palette.dim)
                        Gap(6)
                        Field(host, "主机名或 IP 地址") { host = it.take(254) }
                        Gap(12)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f)) { PerfField("端口", port) { port = it } }
                            Column(Modifier.weight(1f)) { PerfField("时长（秒）", seconds) { seconds = it } }
                            Column(Modifier.weight(1f)) { PerfField("并行连接", flows) { flows = it } }
                        }
                        if (udp) {
                            Gap(12)
                            PerfField("每路带宽（Mbps）", speed) { speed = it }
                        }
                        Gap(18)
                        if (error.isNotBlank()) { Label(error, 14, palette.ink, lines = 5); Gap(10) }
                        ToolButton("开始测试") { start() }
                    }
                }
            }
            Hint("请使用已获授权的 iPerf3 服务端。测试可能消耗大量流量，离开此页或切到后台会停止测试。")
            Hint("ESnet iPerf 3.22.2 · 客户端模式")
        }
    }
}
