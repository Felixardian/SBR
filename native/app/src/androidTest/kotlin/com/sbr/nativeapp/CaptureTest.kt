package com.sbr.nativeapp

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.util.Xml
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Optional visual audit on an empty emulator. No screenshots in routine test runs. */
class CaptureTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val ui get() = runner.uiAutomation
    private val folder by lazy { File(runner.targetContext.getExternalFilesDir(null), "batch5").apply { mkdirs() } }
    private lateinit var scenario: ActivityScenario<MainActivity>
    private fun waitUntil(name: String, check: () -> Boolean) {
        repeat(80) {
            if (check()) return
            SystemClock.sleep(150)
        }
        fail("Timed out waiting for $name")
    }
    private fun find(label: String) = runner.findNode(label)
    private fun tap(label: String) {
        File(folder, "log.txt").appendText("tap $label\n")
        waitUntil(label) { find(label) != null }
        var node = find(label)
        while (node != null && !node.isClickable) node = node.parent
        if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
            val box = Rect()
            requireNotNull(find(label)).getBoundsInScreen(box)
            val start = SystemClock.uptimeMillis()
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val input = android.view.MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                    box.exactCenterX(), box.exactCenterY(), 0)
                input.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                try { assertTrue(ui.injectInputEvent(input, true)) } finally { input.recycle() }
            }
        }
        idle()
    }
    private fun idle() {
        runner.waitForIdleSync()
        SystemClock.sleep(650)
    }
    private fun open(page: Page) {
        scenario.onActivity { it.open(page) }
        idle()
    }
    private fun back() {
        runner.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        idle()
    }
    private fun scroll(reverse: Boolean = false) {
        val bounds = Rect()
        ui.rootInActiveWindow.getBoundsInScreen(bounds)
        val x = bounds.centerX().toFloat()
        val start = SystemClock.uptimeMillis()
        for (i in 0..18) {
            val action = when (i) {
                0 -> android.view.MotionEvent.ACTION_DOWN
                18 -> android.view.MotionEvent.ACTION_UP
                else -> android.view.MotionEvent.ACTION_MOVE
            }
            val fraction = (if (reverse) i else 18 - i) / 18f
            val y = bounds.top + bounds.height() * (.20f + .56f * fraction)
            val input = android.view.MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
            input.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            try { assertTrue(ui.injectInputEvent(input, true)) } finally { input.recycle() }
            SystemClock.sleep(16)
        }
        SystemClock.sleep(1200)
    }
    private fun shot(id: String, page: Page) {
        waitUntil(id) { var current = false; scenario.onActivity { current = it.page == page }; current }
        scenario.onActivity { assertEquals(id, page, it.page) }
        waitUntil(id) { ui.rootInActiveWindow?.packageName == "com.sbr.box.native" }
        idle()
        val root = requireNotNull(ui.rootInActiveWindow)
        assertEquals("com.sbr.box.native", root.packageName)
        val image = requireNotNull(ui.takeScreenshot())
        File(folder, "$id.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        File(folder, "$id.xml").outputStream().use { stream ->
            val xml = Xml.newSerializer()
            xml.setOutput(stream, "UTF-8")
            xml.startDocument("UTF-8", true)
            fun node(n: AccessibilityNodeInfo) {
                val box = Rect()
                n.getBoundsInScreen(box)
                xml.startTag(null, "node")
                xml.attribute(null, "bounds", "[${box.left},${box.top}][${box.right},${box.bottom}]")
                xml.attribute(null, "text", if (n.isEditable) "" else n.text?.toString().orEmpty())
                xml.attribute(null, "content-desc", n.contentDescription?.toString().orEmpty())
                xml.attribute(null, "selected", n.isSelected.toString())
                xml.attribute(null, "clickable", n.isClickable.toString())
                for (i in 0 until n.childCount) n.getChild(i)?.let(::node)
                xml.endTag(null, "node")
            }
            node(root)
            xml.endDocument()
        }
        if (page.dock == null) assertNull("$id has a tool tab", find("工具"))
        File(folder, "log.txt").appendText("$id ${page.name}\n")
    }
    private fun visit(id: String, page: Page) { open(page); shot(id, page); back() }

    @Test fun compare() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("batch5") == "true")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            File(folder, "log.txt").writeText("")
            waitUntil("service") { var ready = false; scenario.onActivity { ready = it.ready }; ready }
            idle()
            scenario.onActivity {
                assertFalse(it.running)
                assertTrue("Use a clean emulator", it.profiles.isEmpty() ||
                    (it.profiles.size == 1 && it.profile?.name == "新配置" && it.profile?.info?.nodes == 0))
            }
            shot("00-before", Page.HOME)
            var empty = false
            scenario.onActivity { empty = it.profile == null }
            if (empty) {
                open(Page.PROFILES)
                scroll()
                if (find("创建一个空的配置文件") != null) tap("创建一个空的配置文件")
                else scenario.onActivity { it.create() }
                waitUntil("test configuration") { var ok = false; scenario.onActivity { ok = it.profile != null }; ok }
                scroll(true)
                open(Page.HOME)
            }
            SystemClock.sleep(1600)
            shot("01-home", Page.HOME)
            tap("出站模式"); shot("21-mode", Page.HOME); back()
            tap("打开代理页，可双指缩放地图"); shot("02-policy", Page.PROXY)
            tap("全部展开"); shot("24-expanded", Page.PROXY)
            tap("远程资源"); shot("25-resources", Page.RESOURCES); back()
            open(Page.HOME)
            tap("网络"); shot("05-network-detail", Page.NETWORK); back()
            open(Page.RULES); shot("22-rules", Page.RULES); back()
            tap("DNS"); shot("23-dns", Page.DNS); back()
            open(Page.PROFILES)
            if (find("更多选项") == null) scroll(true)
            shot("06-profile-selector", Page.PROFILES)
            tap("更多选项"); shot("09-config-menu", Page.PROFILES); back()
            tap("从 URL 下载"); shot("10-url", Page.PROFILES); back()
            open(Page.RAW); shot("63-source", Page.RAW)
            tap("格式化"); idle(); tap("保存")
            waitUntil("validated JSON") { var ok = false; scenario.onActivity { ok = it.page == Page.PROFILES }; ok }
            SystemClock.sleep(2200)
            open(Page.EDITOR); shot("11-visual", Page.EDITOR)
            open(Page.GENERAL); shot("13-general", Page.GENERAL)
            tap("日志级别"); shot("58-level", Page.GENERAL); back(); back()
            open(Page.DNS_EDITOR); shot("14-dnsedit", Page.DNS_EDITOR)
            visit("64-servers", Page.SERVERS); visit("65-dnsrules", Page.DNS_RULES)
            back()
            open(Page.NODES); shot("15-nodes", Page.NODES)
            tap("添加"); shot("53-nodeadd", Page.NODES); back(); back()
            open(Page.GROUPS); shot("16-groups", Page.GROUPS)
            scenario.onActivity { it.edit(EntryRef(Page.GROUPS, 0)) }; idle(); shot("50-groupform", Page.ENTRY); back()
            scenario.onActivity { it.edit(EntryRef(Page.GROUPS)) }; idle(); shot("51-groupadd", Page.ENTRY); back(); back()
            visit("17-providers", Page.PROVIDERS)
            open(Page.ROUTES); shot("18-rulesedit", Page.ROUTES)
            scenario.onActivity { it.edit(EntryRef(Page.ROUTES)) }; idle(); shot("52-ruleadd", Page.ENTRY); back(); back()
            visit("19-sets", Page.SETS)
            scroll(); shot("12-visual-bottom", Page.EDITOR); back()
            scroll(); shot("20-configbottom", Page.PROFILES); scroll(true); back()
            open(Page.SETTINGS); shot("04-settings", Page.SETTINGS)
            tap("配置文件"); shot("08-config-file", Page.PROFILES); back()
            scenario.onActivity { assertEquals(Page.SETTINGS, it.page) }
            visit("37-approuting", Page.PER_APP)
            visit("38-override", Page.OVERRIDE)
            visit("39-tunnel", Page.TUNNEL)
            visit("40-background", Page.BACKGROUND)
            visit("41-networksettings", Page.NETWORK_SETTINGS)
            visit("42-updates", Page.UPDATES)
            visit("43-backup", Page.BACKUP)
            visit("44-notification", Page.NOTIFICATIONS)
            scroll(); scroll(); shot("36-settingsbottom", Page.SETTINGS)
            visit("45-appearance", Page.THEME)
            visit("54-more", Page.MORE)
            visit("56-language", Page.LANGUAGE)
            visit("55-custom", Page.CUSTOM)
            visit("66-layout", Page.LAYOUT)
            visit("67-about", Page.ABOUT)
            open(Page.TOOLS); shot("03-utilities", Page.TOOLS)
            visit("28-routetable", Page.TABLE)
            visit("29-speed", Page.SPEED)
            visit("30-iperf", Page.IPERF)
            visit("31-traffic", Page.TRAFFIC)
            visit("35-remote", Page.REMOTE)
            scroll(); scroll(); shot("26-toolbottom", Page.TOOLS)
            visit("47-geosite", Page.GEOSITE)
            visit("48-logs", Page.LOGS)
            visit("49-system", Page.SYSTEM)
            open(Page.HOME)
            val original = scenario.let { var look = Appearance(); it.onActivity { a -> look = a.appearance }; look }
            try {
                scenario.onActivity { it.change(original.copy(tone = Tone.DARK)) }
                shot("68-dark", Page.HOME)
                open(Page.SETTINGS)
                shot("69-darksettings", Page.SETTINGS)
            } finally { scenario.onActivity { it.change(original) } }
        } finally { scenario.close() }
    }
}
