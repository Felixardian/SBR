#!/bin/sh
# Run with a JDK, kotlinc and COROUTINES_JAR pointing to kotlinx-coroutines-core-jvm.
# Compile the actual teardown and queue on the JVM. Only the Android surroundings
# are substituted. No VPN, external service or Android main looper is required.
set -eu
cd "$(dirname "$0")/.."
: "${COROUTINES_JAR:?Set COROUTINES_JAR to kotlinx-coroutines-core-jvm.jar}"
tmp=$(mktemp -d "${TMPDIR:-/tmp}/sbr-teardown.XXXXXX")
trap 'rm -rf "$tmp"' EXIT
src=app/src/main/java/io/nekohasekai/sfa
testfile="$tmp/QueuedTeardown.kt"
cat > "$testfile" <<'KT'
@file:Suppress("UNUSED_PARAMETER")
package io.nekohasekai.sfa.bg

import io.nekohasekai.sfa.constant.Status
import kotlinx.coroutines.*

private const val TAG = "test"
private object Log {
    fun i(tag: String, message: String) = Unit
    fun w(tag: String, message: String, error: Throwable? = null) = Unit
    fun e(tag: String, message: String, error: Throwable): Nothing = throw error
}
private object RustCore { object VpnLifecycle { const val STOPPED = 4 } }
private object DefaultNetworkMonitor { fun stop() = Unit }
private object Settings {
    var startedByUser = true
    object dataStore { fun flush() = Unit }
}

private class Scenario(val queued: Boolean, val nativeHandle: Boolean) {
    private val events = mutableListOf("STOPPING:7")
    private val lifecycleLock = Any()
    private val destroyed = false
    private var activeGeneration = 7L
    private val pendingStartGeneration = if (queued) 8L else null
    private val statusSnapshot = ServiceStatusSnapshot(Status.Stopping, 7L)
    private val serverGeneration = 7L
    private lateinit var commandServer: Server
    private inner class Server { fun close() { events += "close" } }
    private var fileDescriptor: Long? = if (nativeHandle) 7L else null
    private val trafficRecorder = DefaultNetworkMonitor
    private val service = object { fun stopSelf(): Unit = error("unexpected stopSelf") }
    private fun unregisterStopReceiver() = Unit
    private fun broadcastPendingAlert() = Unit
    private fun pruneCancelledGenerations(generation: Long) = Unit
    private fun closeVpnFd(generation: Long) {
        if (fileDescriptor == generation) fileDescriptor = null
    }
    private fun closeService(server: Server) {
        // Like CommandServer.closeService, skip nativeStop before nativeCreate.
        if (nativeHandle) events += "nativeStop"
    }
    private fun reportVpnLifecycle(state: Int, routesWithdrawn: Boolean, generation: Long) {
        check(state == RustCore.VpnLifecycle.STOPPED && routesWithdrawn && fileDescriptor == null)
        events += "STOPPED:$generation"
    }
    private fun notificationClose(generation: Long) { events += "dismiss:$generation" }
    private fun publishStatus(generation: Long, status: Status): Boolean {
        events += "UI:$status:$generation"
        return false // Record the request without dispatching to Android's main thread.
    }
KT
# Match the complete method at class indentation. A rename or missing method
# fails compilation instead of silently running a copy of production logic.
sed -n '/^    private suspend fun teardown(generation: Long) {$/,/^    }$/p' \
    "$src/bg/BoxService.kt" >> "$testfile"
cat >> "$testfile" <<'KT'

    suspend fun run() {
        val errors = mutableListOf<Throwable>()
        val queue = SerialLifecycleQueue { errors += it }
        commandServer = Server()
        val release = CompletableDeferred<Unit>()
        queue.enqueue { release.await() }
        val teardownJob = queue.enqueue { teardown(7L) }
        val last = if (queued) queue.enqueue { events += "STARTING:8" } else teardownJob
        release.complete(Unit)
        withTimeout(5000) { last.join() }
        errors.firstOrNull()?.let { throw it }
        val expected = buildList {
            add("STOPPING:7")
            if (nativeHandle) add("nativeStop")
            add("close")
            add("STOPPED:7")
            if (queued) add("STARTING:8") else {
                add("dismiss:7")
                add("UI:Stopped:7")
            }
        }
        println("queued=$queued nativeHandle=$nativeHandle events=$events")
        check(events == expected) { "Expected $expected, got $events" }
    }
}

fun main() = runBlocking {
    for (queued in listOf(false, true)) {
        for (nativeHandle in listOf(false, true)) Scenario(queued, nativeHandle).run()
    }
}
KT
set --
cp="$COROUTINES_JAR"
if [ -n "${KOTLIN_STDLIB:-}" ]; then
    cp="$cp:$KOTLIN_STDLIB"
else
    set -- -include-runtime
fi
"${KOTLINC:-kotlinc}" "$@" -classpath "$cp" -d "$tmp/test.jar" \
    "$src/constant/Status.kt" "$src/bg/ServiceLifecycleState.kt" "$testfile"
java -cp "$tmp/test.jar:$cp" io.nekohasekai.sfa.bg.QueuedTeardownKt
