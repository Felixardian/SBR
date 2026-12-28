// Desktop regression against the real host JNI library and Hub, no Android / TUN.
package com.sbr.box.core

import java.lang.ref.WeakReference
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private fun invokeNative(name: String, vararg args: Any): Any? {
    val method = SingBoxNative::class.java.declaredMethods.single { it.name == name }
    method.isAccessible = true
    return method.invoke(SingBoxNative, *args)
}

private fun retained(refs: List<WeakReference<*>>): Int {
    repeat(8) {
        System.gc()
        Thread.sleep(45)
        if (refs.none { it.get() != null }) return 0
    }
    return refs.count { it.get() != null }
}

private fun deliveries(): Int {
    val samples = mutableListOf<WeakReference<String>>()
    val replies = CountDownLatch(2049)
    val receiver = object : HubReceiver {
        override fun onMessage(message: String): Boolean {
            samples += WeakReference(message)
            replies.countDown()
            if (samples.size == 2) error("intentional delivery exception")
            return true
        }
    }
    val open = if (SingBoxNative::class.java.declaredMethods.any { it.name == "nativeOpenScoped" })
        "nativeOpenScoped" else "nativeHubOpen"
    val session = invokeNative(open, receiver) as Long
    check(session != 0L)
    try {
        repeat(2049) { i ->
            check(invokeNative("nativeHubSend", session,
                """{"jsonrpc":"2.0","id":$i,"method":"core.version","params":{}}""") == true)
            if (i % 32 == 31) {
                val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (replies.count > 2048L - i && System.nanoTime() < limit) Thread.sleep(1)
                check(replies.count <= 2048L - i)
            }
        }
        check(replies.await(10, TimeUnit.SECONDS))
        // Keep session and delivery thread live. Exclude the last delivery.
        return retained(samples.dropLast(1))
    } finally {
        invokeNative("nativeHubClose", session)
    }
}

private fun cycle(): WeakReference<PlatformCallbacks> {
    val marker = AtomicInteger()
    val cb = Proxy.newProxyInstance(PlatformCallbacks::class.java.classLoader,
        arrayOf(PlatformCallbacks::class.java)) { _, m, _ ->
        marker.incrementAndGet()
        when (m.name) {
            "protectSocket" -> false
            "openTun" -> -1
            "getInterfacesJson" -> "[]"
            else -> null
        }
    } as PlatformCallbacks
    val handle = SingBoxNative.nativeCreate("""{"log":{"disabled":true}}""", cb)
    SingBoxNative.nativeDestroy(handle)
    return WeakReference(cb)
}

fun main() {
    val locals = deliveries()
    println("retained messages=$locals/2048 (open session)")
    val owners = retained(List(16) { cycle() })
    println("retained callbacks=$owners/16 (after destroy)")
    check(locals == 0 && owners == 0) { "JNI references outlived delivery or service" }
}
