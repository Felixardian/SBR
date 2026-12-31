package com.sbr.nativeapp

import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

// Compose exposes a virtual view hierarchy. Walk its children so the test
// does not depend on framework text lookup in a particular ViewProvider.
internal fun android.app.Instrumentation.findNode(label: String, partial: Boolean = false): AccessibilityNodeInfo? {
    fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val text = node.text?.toString()
        val description = node.contentDescription?.toString()
        if (text == label || description == label || (partial && description?.contains(label) == true)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            visit(child)?.let { return it }
        }
        return null
    }
    return uiAutomation.rootInActiveWindow?.let(::visit)
}

class DeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun rejectedCandidateDoesNotReplaceOriginal() {
        val context = instrumentation.targetContext
        val storage = Storage(context)
        val id = UUID.randomUUID().toString()
        val dir = File(context.noBackupFilesDir, "profiles").apply { mkdirs() }
        val target = File(dir, "$id.json")
        val old = """{"outbounds":[]}"""
        val next = """{"outbounds":[{"type":"direct","tag":"test"}]}"""
        try {
            target.writeText(old)
            val stamp = target.lastModified()
            val fail = runCatching {
                storage.update(id, stamp, next) { ticket ->
                    assertNotEquals(id, ticket)
                    assertTrue(storage.validateRuntime(ticket).contains("direct"))
                    assertEquals(old, storage.read(id))
                    "rejected"
                }
            }
            assertTrue(fail.exceptionOrNull() is IllegalArgumentException)
            assertEquals(old, target.readText())
            assertEquals(stamp, target.lastModified())
            storage.update(id, stamp, next) { "" }
            assertEquals(next, storage.read(id))
            assertTrue(runCatching { storage.update(id, -1, old) { "" } }.isFailure)
            assertEquals(next, storage.read(id))
        } finally { target.delete() }
    }

    @Test fun editorDoesNotSilentlyNormalizeBrokenDocuments() {
        listOf("{x:2}", """{"x":1,"x":2}""", """{"x":1} true""", "[]", "{}{}",
            """{"x":[1,2,]}""", "{").forEach {
            assertTrue(runCatching { strictObject(it) }.isFailure)
        }
        assertEquals("ok", strictObject("""{"x":"ok","items":[null,3,false]}""").getString("x"))
    }

    @Test fun twoPointersScaleAndResetMap() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val ui = instrumentation.uiAutomation
            fun map() = instrumentation.findNode("双指缩放地图", partial = true)
            fun waitFor(test: () -> Boolean) {
                repeat(50) { if (test()) return; SystemClock.sleep(120) }
                fail("Map state did not settle")
            }
            waitFor { map() != null }
            val rect = Rect()
            map()!!.getBoundsInScreen(rect)
            val start = SystemClock.uptimeMillis()
            fun event(action: Int, n: Int, radius: Float) {
                val props = Array(n) { id -> MotionEvent.PointerProperties().apply {
                    this.id = id
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                } }
                val points = Array(n) { id -> MotionEvent.PointerCoords().apply {
                    x = rect.centerX() + (if (id == 0) -1 else 1) * radius
                    y = rect.centerY().toFloat()
                    pressure = 1f
                    size = 1f
                } }
                val input = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, n,
                    props, points, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                try { assertTrue(ui.injectInputEvent(input, true)) } finally { input.recycle() }
                SystemClock.sleep(16)
            }
            val radius = rect.width() * .08f
            event(MotionEvent.ACTION_DOWN, 1, radius)
            event(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, radius)
            for (i in 1..12) event(MotionEvent.ACTION_MOVE, 2, radius * (1 + i / 6f))
            event(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, radius * 3)
            event(MotionEvent.ACTION_UP, 1, radius * 3)
            fun reset() = instrumentation.findNode("复位地图")
            waitFor { reset() != null }
            scenario.onActivity { assertEquals(Page.HOME, it.page) }
            val resetRect = Rect()
            reset()!!.getBoundsInScreen(resetRect)
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val touch = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action,
                    resetRect.exactCenterX(), resetRect.exactCenterY(), 0)
                touch.source = InputDevice.SOURCE_TOUCHSCREEN
                try { assertTrue(ui.injectInputEvent(touch, true)) } finally { touch.recycle() }
            }
            SystemClock.sleep(700)
            if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
            waitFor { map()?.apply { refresh() } != null && reset()?.refresh() != true }
            // Use a single real touch immediately after the multi-touch sequence.
            // The page must respond without requiring a second tap.
            val stamp = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val tap = MotionEvent.obtain(stamp, SystemClock.uptimeMillis(), action,
                    rect.exactCenterX(), rect.exactCenterY(), 0)
                tap.source = InputDevice.SOURCE_TOUCHSCREEN
                try { assertTrue(ui.injectInputEvent(tap, true)) } finally { tap.recycle() }
            }
            waitFor { instrumentation.findNode("远程资源") != null }
            scenario.onActivity { assertEquals(Page.PROXY, it.page) }
        }
    }
}
