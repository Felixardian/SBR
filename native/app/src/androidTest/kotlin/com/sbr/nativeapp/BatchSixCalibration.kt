package com.sbr.nativeapp

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Optional, synthetic-only audits. Use an isolated clean emulator. */
class BatchSixCalibration {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private fun waitFor(label: String, test: () -> Boolean) {
        repeat(100) {
            if (test()) return
            SystemClock.sleep(120)
        }
        val info = mutableListOf<String>()
        fun scan(n: AccessibilityNodeInfo?) {
            if (n == null || info.size >= 60) return
            val safeLabels = listOf("添加","协议","点击","直连","保存","新配置","高级设置","搜索协议","网络类型","添加设置项",
                "名称","认证","手动输入","出站模式","proxy","New","direct","Shadowsocks","域名策略","移除域名策略","连接超时","确定","组归属 · 已选 0","组归属 · 已选 1")
            val title = listOf(n.text, n.contentDescription).firstOrNull { it?.toString() in safeLabels }
            if (title != null || n.isEditable) info.add(if (n.isEditable) "input" else title.toString())
            for (i in 0 until n.childCount) scan(n.getChild(i))
        }
        scan(runner.uiAutomation.rootInActiveWindow)
        fail("Timeout: $label ($info)")
    }
    private fun node(label: String): AccessibilityNodeInfo {
        waitFor(label) { runner.findNode(label) != null }
        return requireNotNull(runner.findNode(label))
    }
    private fun click(label: String) {
        // Route state changes before the previous screen has left the
        // accessibility tree. A field containing the new name may still
        // exist briefly while the clickable list row is being composed.
        waitFor("click $label") {
            var n = runner.findNode(label)
            while (n != null && !n.isClickable) n = n.parent
            n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        runner.waitForIdleSync()
        SystemClock.sleep(400)
    }
    private fun type(label: String, value: String) {
        node(label)
        fun editable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            if (n.isEditable) return n
            for (i in 0 until n.childCount) editable(n.getChild(i))?.let { return it }
            return null
        }
        // Decorated fields expose a second, non-editable placeholder node.
        // Search and the node name are the first input of their own window.
        waitFor("editable $label") {
            val field = editable(runner.uiAutomation.rootInActiveWindow)
            field?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }) == true
        }
        runner.waitForIdleSync()
        SystemClock.sleep(400)
    }
    private fun clean() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("calibrate") == "true")
        check(Storage(runner.targetContext).all().isEmpty()) { "Requires a clean emulator" }
    }

    @Test fun auditLightAndDarkForms() {
        clean()
        val folder = File(runner.targetContext.cacheDir, "calibration").apply { mkdirs() }
        val specs = NodeSchemas.outbounds + NodeSchemas.endpoints
        var current by mutableStateOf(0)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val index = current
                    val spec = specs[index % specs.size]
                    val tone = if (index < specs.size) Tone.LIGHT else Tone.DARK
                    NativeTheme(Appearance(tone = tone)) {
                        key(index) {
                            Column(Modifier.fillMaxSize().then(Modifier.sceneBackground()).systemBarsPadding()) {
                                TitleBar("添加") { TextAction("保存") {} }
                                val edits = remember { mutableStateMapOf<String, String>() }
                                val original = remember { spec.initial() }
                                NodeForm(spec, original, EntryRef(Page.NODES), edits,
                                    listOf(Membership(0, "测试组", "selector", false)), emptySet(),
                                    {}, {}, { k, v -> edits[k] = v }, {})
                            }
                        }
                    }
                }
            }
            for (i in 0 until specs.size * 2) {
                val spec = specs[i % specs.size]
                scenario.onActivity { current = i }
                runner.waitForIdleSync()
                val title = node(spec.name)
                val name = node("名称")
                val bounds = Rect().also { name.getBoundsInScreen(it) }
                val selector = Rect().also { title.getBoundsInScreen(it) }
                assertTrue("layout $i", !bounds.isEmpty && !selector.isEmpty && bounds.top > selector.top)
                assertNull(runner.findNode("添加高级设置项"))
                if (spec.type in setOf("block", "pass", "direct")) {
                    assertNull(runner.findNode("密码"))
                    assertNull(runner.findNode("服务器"))
                }
                SystemClock.sleep(120)
                val image = requireNotNull(runner.uiAutomation.takeScreenshot())
                assertTrue(image.width >= bounds.right && bounds.left >= 0)
                File(folder, "%02d-%s.png".format(i, spec.type)).outputStream().use {
                    assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                image.recycle()
            }
        }
        assertEquals(specs.size * 2, folder.listFiles().orEmpty().count { it.extension == "png" })
    }

    @Test fun createEditAndReopen() {
        clean()
        val storage = Storage(runner.targetContext)
        var created: String? = null
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                fun awaitState(description: String, condition: (MainActivity) -> Boolean) = waitFor(description) {
                    var ok = false
                    scenario.onActivity { ok = condition(it) }
                    ok
                }
                awaitState("binding") { it.ready }
                scenario.onActivity { it.create() }
                awaitState("profile") { !it.locked && it.profile != null }
                created = storage.selected
                click("出站模式")
                node("当前配置未设置出站模式")
                assertNull(runner.findNode("全局"))
                assertNull(runner.findNode("直连"))
                runner.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                scenario.onActivity { it.open(Page.NODES) }
                click("添加")
                click("手动输入")
                node("Shadowsocks")
                node("加密方式")
                click("协议")
                type("搜索协议", "direct")
                click("直连")
                click("添加设置项")
                node("域名策略")
                assertNull(runner.findNode("加密方式"))
                click("域名策略")
                node("移除域名策略")
                click("高级设置")
                click("添加高级设置项")
                node("连接超时")
                click("连接超时")
                click("移除连接超时")
                click("高级设置")
                type("名称", "New")
                node("组归属 · 已选 0")
                click("proxy")
                node("组归属 · 已选 1")
                click("保存")
                awaitState("save") { !it.locked && it.page == Page.NODES }
                val root = org.json.JSONObject(storage.read(storage.selected))
                val node = root.getJSONArray("outbounds").objects().single { it.optString("tag") == "New" }
                assertFalse(node.has("direct_domain_strategy") || node.has("connect_timeout"))
                node("添加")
                click("New")
                node("组归属 · 已选 1")
                click("proxy")
                click("保存")
                awaitState("second save") { !it.locked && it.page == Page.NODES }
                node("添加")
                click("New")
                node("组归属 · 已选 0")
            }
        } finally {
            created?.let { storage.delete(it) }
        }
    }
}
