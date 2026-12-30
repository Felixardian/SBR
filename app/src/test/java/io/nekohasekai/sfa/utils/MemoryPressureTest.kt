package io.nekohasekai.sfa.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryPressureTest {
    @Test fun onlySupportedAndroidLevelsReachTheKernel() {
        val delivered = mutableListOf<Int>()
        val pressure = MemoryPressure({ it() }) { delivered.add(it) }
        listOf(-1, 0, 5, 10, 15, 20, 40, 60, 80, 100).forEach(pressure::offer)
        assertEquals(listOf(5, 10, 15, 20, 40, 60, 80), delivered)
    }

    @Test fun burstsKeepOneWorkerAndTheHighestSeverity() {
        val tasks = mutableListOf<() -> Unit>()
        val delivered = mutableListOf<Int>()
        val pressure = MemoryPressure({ tasks.add(it) }) { delivered.add(it) }
        repeat(1000) { listOf(5, 10, 15, 20, 40).forEach(pressure::offer) }
        assertEquals(1, tasks.size)
        tasks.single().invoke()
        assertEquals(listOf(15), delivered)
    }

    @Test fun escalationDuringFailedDeliveryIsNotLost() {
        val delivered = mutableListOf<Int>()
        lateinit var pressure: MemoryPressure
        pressure = MemoryPressure({ it() }) {
            delivered.add(it)
            if (it == 5) {
                pressure.offer(80)
                error("service detached")
            }
        }
        pressure.offer(5)
        pressure.offer(40)
        assertEquals(listOf(5, 80, 40), delivered)
    }
}
