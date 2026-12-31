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
    private val folder by lazy { File(runner.targetContext.getExternalFilesDir(null), if (InstrumentationRegistry.getArguments().getString("batch8") == "true") "batch8" else "batch5").apply { mkdirs() } }
    private lateinit var scenario: ActivityScenario<MainActivity>
    private fun waitUntil(name: String, check: () -> Boolean) {
        repeat(80) {
            if (check()) return
            SystemClock.sleep(150)
        }
        var current = "unknown"
        scenario.onActivity { current = it.page.name }
        fail("Timed out waiting for $name on $current")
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
        waitUntil("scrollable window") {
            ui.rootInActiveWindow?.takeIf { it.packageName == runner.targetContext.packageName }
                ?.also { it.getBoundsInScreen(bounds) } != null && !bounds.isEmpty
        }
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
        // WebDAV intentionally protects the entire window. Keep its semantics only.
        if (page != Page.BACKUP || InstrumentationRegistry.getArguments().getString("batch8") != "true") {
            val image = requireNotNull(ui.takeScreenshot())
            File(folder, "$id.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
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
        if (page.dock == null && InstrumentationRegistry.getArguments().getString("batch8") != "true") assertNull("$id has a tool tab", find("工具"))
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
    /** Dedicated empty emulator only. Each screenshot is paired with its verified route. */
    @Test fun batchEight() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("batch8") == "true")
        val storage = Storage(runner.targetContext)
        check(storage.all().isEmpty() && ServerBook(runner.targetContext).list().isEmpty())
        val original = storage.look
        val ids = mutableSetOf<String>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        fun state(label: String, expected: (MainActivity) -> Boolean) {
            waitUntil(label) { var ok = false; scenario.onActivity { ok = expected(it) }; ok }
        }
        fun route(id: String, page: Page) {
            open(page)
            shot(id, page)
        }
        fun look(value: Appearance) { scenario.onActivity { it.change(value) }; idle() }
        try {
            File(folder, "log.txt").writeText("")
            state("binding") { it.ready && !it.running }
            look(Appearance())
            val part = InstrumentationRegistry.getArguments().getString("part") ?: "all"
            require(part in listOf("all", "start", "runtime", "profile", "theme", "extras"))
            if (part == "all" || part == "start") {
                shot("01-home", Page.HOME)
                tap("打开代理页，可双指缩放地图")
                shot("02-proxy", Page.PROXY)
                tap("提供商")
                shot("03-providers", Page.PROXY)
                tap("工具")
                shot("04-tools", Page.TOOLS)
                visit("05-tailscale", Page.TAILSCALE)
                visit("06-warp", Page.WARP)
                visit("07-diagnostics", Page.DIAGNOSTICS)
                tap("远程控制")
                shot("08-remote", Page.REMOTE)
                tap("返回")
                visit("09-backup", Page.BACKUP)
                tap("主题")
                shot("10-theme", Page.CUSTOM)
                scroll()
                shot("10b-theme", Page.CUSTOM)
                back()
                route("11-settings", Page.SETTINGS)
                open(Page.TOOLS)
                tap("关于")
                shot("12-about", Page.ABOUT)
                back()
                open(Page.HOME)
                tap("切换配置")
                shot("13-profiles", Page.PROFILES)
                route("14-editor", Page.EDITOR)
                back()
                shot("15-return", Page.PROFILES)
                back()
                tap("编辑卡片")
                shot("16-layout", Page.LAYOUT)
                tap("完成")
                state("layout returned home") { it.page == Page.HOME }
                waitUntil("home is visible") { find("编辑卡片") != null && find("拖动网络") == null }
            }
            if (part == "all" || part == "runtime") {
                waitUntil("network card") { find("网络") != null }
                tap("网络")
                shot("17-network", Page.NETWORK)
                back()
                visit("18-rules", Page.RULES)
                visit("19-dns", Page.DNS)
                scroll()
                shot("20-bottom", Page.HOME)
                tap("流量统计")
                shot("21-traffic", Page.TRAFFIC)
                back()
                tap("日志")
                shot("22-logs", Page.LOGS)
                tap("暂停")
                tap("继续")
                tap("清空")
                back()
                tap("内存信息")
                shot("23-memory", Page.MEMORY)
                back()
                scroll(true)
            }
            if (part == "all" || part == "profile" || part == "theme") {
                open(Page.PROFILES)
                waitUntil("profile selector") { find("从 URL 下载") != null }
                if (find("创建一个空的配置文件") == null) scroll()
                tap("创建一个空的配置文件")
                state("create") { !it.locked && it.profiles.size == 1 }
                ids.add(storage.selected)
                idle()
                if (part != "theme") {
                    shot("24-selected", Page.PROFILES)
                    tap("可视化编辑器")
                    shot("25-editor", Page.EDITOR)
                    tap("本地代理")
                    shot("26-nodes", Page.NODES)
                    back()
                    tap("策略组")
                    shot("27-groups", Page.GROUPS)
                    back()
                    tap("代理集")
                    shot("28-sources", Page.PROVIDERS)
                    back()
                    back()
                    open(Page.RAW)
                    tap("格式化")
                    tap("保存")
                    state("save") { !it.locked && it.page == Page.PROFILES }
                    idle()
                    if (find("复制当前配置") == null) scroll()
                    tap("复制当前配置")
                    state("duplicate") { !it.locked && it.profiles.size == 2 }
                    ids.add(storage.selected)
                    assertEquals(2, ids.size)
                    scenario.onActivity { a -> a.select(a.profiles.single { it.id == ids.first() }) }
                    assertEquals(ids.first(), storage.selected)
                    route("29-tools", Page.TOOLS)
                    visit("30-tailscale", Page.TAILSCALE)
                    visit("31-warp", Page.WARP)
                    visit("32-backup", Page.BACKUP)
                    open(Page.PROXY)
                    if (find("添加代理集") == null) tap("提供商")
                    shot("33-providers", Page.PROXY)
                    scenario.onActivity { a -> a.open(Page.HOME) }
                    idle()
                    tap("打开代理页，可双指缩放地图")
                    shot("34-maptap", Page.PROXY)
                    assertNull(find("添加代理集"))
                    waitUntil("selected group") { find("proxy") != null }
                    shot("33a-group", Page.PROXY)
                    tap("全部展开")
                    shot("33b-expanded", Page.PROXY)
                }
                if (part != "profile") {
                    open(Page.CUSTOM)
                    waitUntil("appearance") { find("主题模式") != null || find("液态玻璃") != null }
                    if (find("液态玻璃") == null) scroll()
                    shot("36-theme-options", Page.CUSTOM)
                    shot("41-mode", Page.CUSTOM)
                    tap("液态玻璃")
                    shot("42-glass", Page.GLASS)
                    tap("极致")
                    shot("43-lens", Page.CUSTOM)
                    assertEquals(Glass.LENS, storage.look.glass)
                    route("44-tools-lens", Page.TOOLS)
                    route("45-lens-home", Page.HOME)
                    route("46-lens-proxy", Page.PROXY)
                    open(Page.HOME)
                    visit("47-lens-net", Page.NETWORK)
                    visit("48-lens-config", Page.PROFILES)
                    look(Appearance(tone = Tone.DARK, glass = Glass.LENS))
                    shot("49-dark-home", Page.HOME)
                    route("50-dark-tools", Page.TOOLS)
                    route("51-dark-proxy", Page.PROXY)
                    tap("提供商")
                    shot("52-dark-providers", Page.PROXY)
                    look(Appearance())
                }
            }
            if (part == "all" || part == "extras") {
                if (storage.all().isEmpty()) {
                    scenario.onActivity { it.create() }
                    state("extras") { !it.locked && it.profile != null }
                    ids.add(storage.selected)
                }
                open(Page.TOOLS)
                waitUntil("tools") { find("远程控制") != null || find("iPerf3") != null }
                if (find("iPerf3") == null) scroll()
                tap("iPerf3")
                shot("53-iperf", Page.IPERF)
                tap("开始测试")
                tap("UDP")
                shot("54-udp", Page.IPERF)
                back()
                if (find("终端") == null) scroll()
                tap("终端")
                tap("status")
                shot("55-terminal", Page.TERMINAL)
                tap("查看日志")
                state("logs") { it.page == Page.LOGS }
                back()
                state("terminal") { it.page == Page.TERMINAL }
                tap("清屏")
                shot("56-clear", Page.TERMINAL)
                back()
                visit("57-speed", Page.SPEED)
                visit("58-latency", Page.LATENCY)
                visit("59-system", Page.SYSTEM)
                visit("60-dns-editor", Page.DNS_EDITOR)
                visit("61-general", Page.GENERAL)
                visit("62-routes", Page.ROUTES)
                visit("63-sets", Page.SETS)
                visit("64-inbounds", Page.INBOUNDS)
                visit("65-raw", Page.RAW)
            }
        } finally {
            scenario.close()
            ids.forEach { storage.delete(it) }
            storage.look = original
        }
    }

}
