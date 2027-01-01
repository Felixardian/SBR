package com.sbr.nativeapp

import android.app.Activity
import android.content.*
import android.net.Uri
import android.net.VpnService
import android.os.*
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File

enum class Page(val title: String) {
    SCAN("扫码导入"), LATENCY("节点测速"), HOME("首页"), PROXY("代理"), TOOLS("工具"), LAYOUT("编辑卡片"), THEME("主题"), GLASS("玻璃效果"),
    PROFILES("配置文件"), NODES("本地节点"), NETWORK("连接"), RULES("规则"), DNS("DNS 缓存"), TRAFFIC("流量统计"),
    LOGS("日志"), MEMORY("内存信息"), ABOUT("关于"), SETTINGS("设置"),
    TAILSCALE("Tailscale"), WARP("WARP 注册"), DIAGNOSTICS("诊断"), REMOTE("远程控制"),
    BACKUP("备份与恢复"), EDITOR("可视化编辑器"), GROUPS("策略组"), PROVIDERS("代理集"),
    SETS("规则集"), GENERAL("通用设置"), DNS_EDITOR("DNS"), ROUTES("路由规则"), INBOUNDS("入站"),
    RAW("编辑"), ENTRY("编辑条目"), SERVERS("DNS 服务器"), DNS_RULES("DNS 规则"),
    RESOURCES("远程资源"), PER_APP("分应用代理"), OVERRIDE("覆写"), TUNNEL("隧道设置"),
    BACKGROUND("后台运行"), NETWORK_SETTINGS("网络设置"), UPDATES("资源更新"), NOTIFICATIONS("通知设置"),
    IPERF("iPerf3"), TERMINAL("终端"), QUALITY("网络质量"),
    SYSTEM("系统信息"), ENDPOINTS("端点"), SERVICES("服务"), MORE("更多设置"), CUSTOM("个性化"), LANGUAGE("语言"), ACCESS("外部访问");

    // The four primary destinations stay in the bottom bar. Detail routes
    // are pushed above the current destination and do not select Tools.
    val dock: Page? get() = when (this) {
        HOME -> HOME
        PROXY -> PROXY
        TOOLS -> TOOLS
        SETTINGS -> SETTINGS
        else -> null
    }
    val dockLabel: String get() = when (this) {
        HOME -> "首页"
        PROXY -> "代理"
        TOOLS -> "工具"
        SETTINGS -> "设置"
        else -> title
    }
}
internal fun nextRoute(stack: List<Page>, to: Page): List<Page> = when {
    to == stack.lastOrNull() -> stack
    to == Page.HOME -> listOf(Page.HOME)
    to.dock != null -> listOf(Page.HOME, to)
    to in stack -> stack.take(stack.indexOf(to) + 1)
    else -> stack + to
}

internal enum class NavKind { PUSH, POP, TAB }
internal data class NavTransition(val from: Page, val to: Page, val kind: NavKind, val id: Long)

internal fun navKind(from: Page, to: Page, before: List<Page>, after: List<Page>): NavKind = when {
    from.dock != null && to.dock != null -> NavKind.TAB
    after.size < before.size -> NavKind.POP
    else -> NavKind.PUSH
}

data class Footprint(val pss: Long = 0, val graphics: Long = 0, val rss: Long = 0, val heap: Long = 0) {
    val headline get() = (pss - graphics).coerceAtLeast(0)
    companion object {
        fun read(): Footprint {
            val mem = Debug.MemoryInfo()
            Debug.getMemoryInfo(mem)
            val rss = File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("VmRSS:") }?.filter(Char::isDigit)?.toLongOrNull() ?: 0
            }
            return Footprint(mem.totalPss * 1024L, (mem.getMemoryStat("summary.graphics")?.toLongOrNull() ?: 0)*1024L,
                rss * 1024L, Debug.getNativeHeapAllocatedSize())
        }
    }
}

class MainActivity : ComponentActivity() {
    private val storage by lazy { Storage(applicationContext) }
    private var endpoint: ICore? = null
    private var bound = false
    private var polling: Job? = null
    private var route by mutableStateOf(listOf(Page.HOME))
    val page get() = route.last()
    var state by mutableStateOf(Dashboard())
        private set
    var memory by mutableStateOf(Footprint())
        private set
    var profiles by mutableStateOf(emptyList<Profile>())
        private set
    var selected by mutableStateOf("")
        private set
    val profile get() = profiles.firstOrNull { it.id == selected }
    var cards by mutableStateOf(emptyList<Tile>())
        private set
    var appearance by mutableStateOf(Appearance())
        private set
    var chosen by mutableStateOf("")
        private set
    var loading by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    private var lastError = ""
    private var startPending by mutableStateOf(false)
    private var pendingStop by mutableStateOf(false)
    internal var transition by mutableStateOf<NavTransition?>(null)
        private set
    private var transitionSeq = 0L
    private var suppressTransition = false
    /**
     * A page may claim the back gesture (unsaved-changes prompt).
     * Returning true keeps the page and springs it back into place.
     */
    internal var backGuard: (() -> Boolean)? = null
    private var pendingMode = ""
    private var pendingModeUntil = 0L
    private var lastToggleAt = 0L
    val locked get() = !ready || startPending || pendingStop || state.busy || loading
    val running get() = state.running

    private val vpn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) connect() else {
            startPending = false
            message("未获得 VPN 授权")
        }
    }
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importFile(uri)
    }
    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            endpoint = ICore.Stub.asInterface(service)
            poll()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            endpoint = null
            ready = false
            state = Dashboard()
            polling?.cancel()
        }
        override fun onBindingDied(name: ComponentName) {
            if (bound) { unbindService(this); bind() }
        }
    }
    private fun poll() {
        polling?.cancel()
        polling = lifecycleScope.launch {
            var lastMemory = -6000L
            while (isActive) {
                val service = endpoint ?: break
                val details = page == Page.LOGS || page == Page.TERMINAL
                val readMem = (page == Page.MEMORY || page == Page.TERMINAL || page == Page.SYSTEM || page == Page.HOME && Tile.MEMORY in cards) &&
                    SystemClock.elapsedRealtime() - lastMemory >= 5000
                val previous = state
                try {
                    val (data, mem) = withContext(Dispatchers.IO) {
                        previous.update(JSONObject(service.snapshot(details))) to if (readMem) Footprint.read() else null
                    }
                    if (mem != null) { memory = mem; lastMemory = SystemClock.elapsedRealtime() }
                    state = data
                    if (!data.running) pendingStop = false
                    ready = true
                    if (data.phase != Phase.OFF || data.error.isNotEmpty()) startPending = false
                    if (data.running && data.profile.isNotEmpty() && data.profile != selected) pick(data.profile)
                    if (data.running && data.mode in profile?.info?.modes.orEmpty()) {
                        // The capsule already moved optimistically; do
                        // not let a stale snapshot bounce it back while
                        // the core is still applying the switch.
                        if (data.mode == pendingMode) pendingMode = ""
                        if (data.mode != chosen &&
                            (pendingMode.isEmpty() ||
                                SystemClock.elapsedRealtime() > pendingModeUntil)) {
                            chosen = data.mode
                            pendingMode = ""
                            storage.setMode(selected, chosen)
                        }
                    }
                    if (data.error.isNotBlank() && data.error != lastError) message(data.error)
                    lastError = data.error
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { ready = false }
                delay(if (state.busy || startPending) 250 else 1000)
            }
        }
    }
    private fun bind() {
        bound = bindService(Intent(this, CoreBinderService::class.java), conn, BIND_AUTO_CREATE)
    }
    override fun onStart() { super.onStart(); bind() }
    override fun onStop() {
        polling?.cancel()
        if (bound) unbindService(conn)
        endpoint = null
        ready = false
        bound = false
        super.onStop()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == OPEN_PROFILES) open(Page.PROFILES)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // native.16 removed client icon sets. Drop the legacy tag->URL
        // preferences and image cache left by older installs; after the
        // first cleanup both are already gone, so this is a no-op.
        lifecycleScope.launch(Dispatchers.IO) {
            deleteSharedPreferences("client_icons")
            File(cacheDir, "client-icons").deleteRecursively()
        }
        enableEdgeToEdge()
        route = savedInstanceState?.getStringArrayList("route")?.mapNotNull { runCatching { Page.valueOf(it) }.getOrNull() }?.takeIf { it.isNotEmpty() } ?: listOf(Page.HOME)
        if (savedInstanceState == null && intent.action == OPEN_PROFILES) open(Page.PROFILES)
        exportId = savedInstanceState?.getString("exportId")
        if (page == Page.ENTRY) {
            val section = savedInstanceState?.getString("entryPage")
            if (section == null) { suppressTransition = true; pop() }
            else entry = EntryRef(Page.valueOf(section), savedInstanceState.getInt("entryIndex"),
                savedInstanceState.getBoolean("endpoint"))
        }
        appearance = storage.look
        cards = storage.cards
        lifecycleScope.launch { reload() }
        setContent {
            NativeTheme(appearance) {
                val p = palette
                SideEffect {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !p.dark
                        isAppearanceLightNavigationBars = !p.dark
                    }
                }
                val back = remember { Animatable(0f) }
                val homeScroll = rememberLazyListState()
                // System predictive back only — no custom edge gesture
                // stacked on top of it. The page follows the finger
                // with iOS parallax: the page beneath sits 30% behind
                // under a dim veil, the top page carries an edge
                // shadow, cancelling springs it back, completing
                // springs it off. A page guard (unsaved changes)
                // claims the gesture and springs the page back.
                PredictiveBackHandler(enabled = route.size > 1 && transition == null) { events ->
                    var cancelled = false
                    try {
                        events.collect { back.snapTo(it.progress) }
                    } catch (_: CancellationException) {
                        cancelled = true
                    }
                    withContext(NonCancellable) {
                        when {
                            cancelled -> back.animateTo(0f, IosMotion.page)
                            backGuard?.invoke() == true ->
                                back.animateTo(0f, IosMotion.page)
                            else -> {
                                if (back.value > 0.05f) {
                                    // Gesture already moved the page:
                                    // spring it the rest of the way off.
                                    back.animateTo(1f, IosMotion.page)
                                    suppressTransition = true
                                    pop()
                                    back.snapTo(0f)
                                } else {
                                    // Back button: no drag happened, so
                                    // run the normal pop transition.
                                    pop()
                                }
                            }
                        }
                    }
                }
                // Home root: the same swipe leaves to the launcher
                // with the task (and the VPN in :core) still running,
                // instead of finishing the activity.
                PredictiveBackHandler(enabled = route.size == 1 && transition == null) { events ->
                    var cancelled = false
                    try {
                        events.collect { back.snapTo(it.progress) }
                    } catch (_: CancellationException) {
                        cancelled = true
                    }
                    withContext(NonCancellable) {
                        if (cancelled) {
                            back.animateTo(0f, IosMotion.page)
                        } else {
                            moveTaskToBack(true)
                            back.snapTo(0f)
                        }
                    }
                }
                val nav = transition
                val navProgress = remember(nav?.id) {
                    Animatable(if (nav == null) 1f else 0f)
                }
                LaunchedEffect(nav?.id) {
                    if (nav != null) {
                        navProgress.animateTo(1f, IosMotion.page)
                        if (transition?.id == nav.id) transition = null
                    }
                }
                Box(Modifier.fillMaxSize().clipToBounds().sceneBackground()) {
                    val background = Modifier.sceneBackground()
                    val top = page
                    when {
                        back.value > 0f && route.size > 1 -> {
                            val progress = back.value
                            key("preview", route.size) {
                                Box(Modifier.fillMaxSize().graphicsLayer {
                                    translationX = -size.width * 0.30f * (1f - progress)
                                }.then(background)) {
                                    Screen(this@MainActivity,
                                        route[route.lastIndex - 1], homeScroll)
                                }
                                Box(Modifier.fillMaxSize().background(
                                    Color.Black.copy(alpha = 0.18f * (1f - progress))))
                            }
                            Box(Modifier.fillMaxSize().graphicsLayer {
                                translationX = size.width * progress
                                shadowElevation = 28.dp.toPx() * progress
                            }.then(background)) {
                                Screen(this@MainActivity, top, homeScroll)
                                Box(Modifier.align(androidx.compose.ui.Alignment.CenterStart)
                                    .width(18.dp).fillMaxHeight().background(
                                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                                            listOf(Color.Black.copy(alpha = 0.16f * progress),
                                                Color.Transparent))))
                            }
                        }
                        back.value > 0f -> {
                            val progress = back.value
                            Box(Modifier.fillMaxSize().graphicsLayer {
                                translationX = size.width * 0.92f * progress
                                scaleX = 1f - 0.04f * progress
                                scaleY = 1f - 0.04f * progress
                                alpha = 1f - 0.12f * progress
                                shape = RoundedCornerShape((28f * progress).dp)
                                clip = true
                                shadowElevation = 28.dp.toPx() * progress
                            }.then(background)) {
                                Screen(this@MainActivity, top, homeScroll)
                            }
                        }
                        nav != null -> {
                            val t = navProgress.value
                            val dockOrder = listOf(Page.HOME, Page.PROXY, Page.TOOLS, Page.SETTINGS)
                            val direction = (dockOrder.indexOf(nav.to) -
                                dockOrder.indexOf(nav.from)).coerceIn(-1, 1)
                                .takeIf { it != 0 } ?: 1
                            val under = if (nav.kind == NavKind.POP) nav.to else nav.from
                            val over = if (nav.kind == NavKind.POP) nav.from else nav.to
                            Box(Modifier.fillMaxSize().graphicsLayer {
                                when (nav.kind) {
                                    NavKind.PUSH ->
                                        translationX = -size.width * 0.30f * t
                                    NavKind.POP ->
                                        translationX = -size.width * 0.30f * (1f - t)
                                    NavKind.TAB ->
                                        translationX = -direction * size.width * t
                                }
                            }.then(background)) {
                                Screen(this@MainActivity, under, homeScroll,
                                    showDock = nav.kind != NavKind.TAB)
                            }
                            if (nav.kind != NavKind.TAB) {
                                Box(Modifier.fillMaxSize().background(Color.Black.copy(
                                    alpha = 0.18f * if (nav.kind == NavKind.PUSH) t else 1f - t)))
                            }
                            Box(Modifier.fillMaxSize().graphicsLayer {
                                when (nav.kind) {
                                    NavKind.PUSH -> {
                                        translationX = size.width * (1f - t)
                                        shadowElevation = 28.dp.toPx() * t
                                    }
                                    NavKind.POP -> {
                                        translationX = size.width * t
                                        shadowElevation = 28.dp.toPx() * (1f - t)
                                    }
                                    NavKind.TAB ->
                                        translationX = direction * size.width * (1f - t)
                                }
                            }.then(background)) {
                                Screen(this@MainActivity, over, homeScroll,
                                    showDock = nav.kind != NavKind.TAB)
                            }
                            if (nav.kind == NavKind.TAB) {
                                nav.to.dock?.let { DockOverlay(this@MainActivity, it) }
                            }
                        }
                        else -> Box(Modifier.fillMaxSize().then(background)) {
                            Screen(this@MainActivity, top, homeScroll)
                        }
                    }
                }
            }
        }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("exportId", exportId)
        entry?.let {
            outState.putString("entryPage", it.section.name)
            outState.putInt("entryIndex", it.index)
            outState.putBoolean("endpoint", it.endpoint)
        }
        outState.putStringArrayList("route", ArrayList(route.map { it.name }))
        super.onSaveInstanceState(outState)
    }
    val parentPage get() = route.getOrNull(route.lastIndex - 1) ?: Page.HOME
    fun open(to: Page) {
        if (page == to) return
        val before = route
        val after = nextRoute(route, to)
        if (after == before) return
        transition = NavTransition(page, to, navKind(page, to, before, after),
            ++transitionSeq)
        route = after
    }
    fun pop() {
        if (route.size <= 1) return
        val from = page
        val before = route
        route = route.dropLast(1)
        if (suppressTransition) {
            suppressTransition = false
            transition = null
        } else {
            transition = NavTransition(from, page,
                navKind(from, page, before, route), ++transitionSeq)
        }
    }
    fun message(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    fun change(look: Appearance) { appearance = look; storage.look = look }
    fun arrange(next: List<Tile>) { cards = next.distinct(); storage.cards = cards }
    internal suspend fun traffic(offset: Int): Long {
        val binder = endpoint ?: return 0
        return withContext(Dispatchers.IO) {
            runCatching { binder.traffic(offset) }.getOrDefault(0L)
        }
    }

    internal suspend fun dnsPage(since: Long, offset: Int): String {
        val service = checkNotNull(endpoint)
        return withContext(Dispatchers.IO) { service.dnsPage(since, offset) }
    }

    internal suspend fun rows(kind: String): List<org.json.JSONArray> {
        val binder = endpoint ?: return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching {
                val array = org.json.JSONArray(binder.rows(kind))
                List(array.length()) { array.getJSONArray(it) }
            }.getOrDefault(emptyList())
        }
    }

    // Oneway into :core, where the log ring lives. Works stopped or running;
    // the page keeps its watermark until a shrunken snapshot confirms it.
    internal fun clearLogs() { runCatching { endpoint?.clearLogs() } }

    internal fun command(action: String, group: String = "", member: String = "",
                         failed: () -> Unit = {}, done: () -> Unit = {}) {
        val binder = endpoint
        if (binder == null || !running || locked) {
            failed()
            message("请先连接并等待服务就绪")
            return
        }
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { binder.operate(action, group, member) }.getOrDefault(false)
            }
            if (ok) {
                // A node switch takes effect in the core at once;
                // mark the exit lookup pending immediately so the
                // home card and map refresh instead of showing the
                // previous node's address until the next poll.
                if (action == "select") state = state.copy(exit = Exit(pending = true))
                done()
                if (action !in setOf("urltest", "select")) message("操作完成")
            } else {
                failed()
                message(if (action == "urltest") "请等待当前测速完成或重新连接" else "内核未能完成此操作")
            }
        }
    }

    fun chooseMode(value: String) {
        if (locked || profile == null || value !in profile!!.info.modes) return
        if (value == chosen) return
        if (running) {
            // Move the capsule now; the poll confirms against the
            // core and only reverts if it never applies.
            val previous = chosen
            chosen = value
            pendingMode = value
            pendingModeUntil = SystemClock.elapsedRealtime() + 2500
            state = state.copy(exit = Exit(pending = true))
            storage.setMode(selected, value)
            runCatching { checkNotNull(endpoint).setMode(value) }
                .onFailure {
                    chosen = previous
                    pendingMode = ""
                    storage.setMode(selected, previous)
                    message("无法切换模式")
                }
        } else { chosen = value; storage.setMode(selected, value) }
    }
    private fun pick(id: String) {
        selected = id
        storage.selected = id
        val info = profile?.info ?: Summary()
        chosen = storage.mode(id)?.takeIf { it in info.modes } ?: info.preferred
    }
    private suspend fun reload() {
        profiles = withContext(Dispatchers.IO) { storage.all() }
        pick(storage.selected.takeIf { id -> profiles.any { it.id == id } } ?: profiles.firstOrNull()?.id.orEmpty())
    }
    fun select(p: Profile) {
        if (locked || running) { message("请先断开 VPN"); return }
        pick(p.id)
    }
    fun remove(p: Profile) {
        if (locked || running) return
        if (profiles.size <= 1 || selected == p.id) {
            message("请先切换到其他配置")
            return
        }
        loading = true
        lifecycleScope.launch {
            try { withContext(Dispatchers.IO) { storage.delete(p.id) }; reload() }
            catch (_: Exception) { message("删除失败") }
            finally { loading = false }
        }
    }
    suspend fun nodes(id: String): List<NodePreview> = withContext(Dispatchers.IO) { storage.nodes(id) }

    suspend fun profileJson(id: String): String = withContext(Dispatchers.IO) { storage.read(id) }

    internal var entry by mutableStateOf<EntryRef?>(null)
        private set
    internal fun edit(ref: EntryRef) {
        entry = ref
        open(Page.ENTRY)
    }
    private var exportId: String? = null
    private val exporter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val id = exportId
        exportId = null
        if (uri != null && id != null) lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val bytes = storage.read(id).toByteArray()
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                }
                message("配置已导出")
            } catch (_: Exception) { message("无法导出配置") }
        }
    }
    fun exportProfile() {
        exportId = profile?.id ?: return message("请先选择配置")
        exporter.launch("RsBox.json")
    }

    internal fun saveProfile(original: Profile, mode: String? = null, done: (Boolean) -> Unit,
        compose: (String) -> String) {
        if (original.id != selected || locked || running) {
            message("请先断开 VPN 并等待配置就绪")
            done(false)
            return
        }
        val binder = endpoint ?: return done(false)
        loading = true
        lifecycleScope.launch {
            var saved = false
            try {
                withContext(Dispatchers.IO) {
                    val text = compose(storage.read(original.id))
                    storage.update(original.id, original.modified, text, binder::validate)
                    if (!mode.isNullOrEmpty()) storage.setMode(original.id, mode)
                }
                reload()
                saved = true
                message("配置已保存")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message("保存失败，请检查 JSON、引用及内核兼容性") }
            finally {
                loading = false
                done(saved)
            }
        }
    }

    suspend fun preview(id: String) = withContext(Dispatchers.IO) { storage.groups(id) }
    fun rename(p: Profile) {
        val field = android.widget.EditText(this).apply {
            setText(p.name)
            setSingleLine()
            filters = arrayOf(android.text.InputFilter.LengthFilter(48))
            selectAll()
        }
        android.app.AlertDialog.Builder(this).setTitle("改名").setView(field)
            .setNegativeButton("取消", null).setPositiveButton("确定") { _, _ ->
                val label = field.text.toString().trim()
                if (label.isNotEmpty() && !locked) lifecycleScope.launch {
                    loading = true
                    try {
                        withContext(Dispatchers.IO) { storage.rename(p.id, label) }
                        reload()
                    } catch (_: Exception) { message("改名失败") }
                    finally { loading = false }
                }
            }.show()
    }
    fun create(copy: Profile? = null) {
        if (locked || running) { message("请先断开 VPN 或等待当前操作完成"); return }
        val binder = endpoint ?: return message("内核尚未就绪")
        loading = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    storage.duplicate(copy?.id, copy?.let { it.name.take(45) + " 副本" } ?: "新配置", binder::validate)
                }
                reload()
            } catch (_: Exception) { message("创建失败，请检查内核兼容性") }
            finally { loading = false }
        }
    }

    fun sampleMemory() {
        lifecycleScope.launch { memory = withContext(Dispatchers.IO) { Footprint.read() } }
    }

    private var pendingEvents: String? = null
    private val eventDestination = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val events = pendingEvents
        pendingEvents = null
        if (uri != null && events != null) lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    checkNotNull(contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(events) }
                }
                message("已保存运行事件")
            } catch (_: Exception) { message("保存失败") }
        }
    }

    fun saveEvents(text: String) {
        pendingEvents = text
        eventDestination.launch("RsBox-events.txt")
    }

    fun browse() {
        if (loading) return
        if (running || state.busy) { message("请先断开 VPN"); return }
        picker.launch(arrayOf("application/json", "text/*", "application/octet-stream", "*/*"))
    }
    fun download(source: String, name: String): Boolean {
        val url = runCatching { subscriptionUrl(source) }.getOrNull()
        if (url == null) {
            message("请提供有效的 HTTPS 地址")
            return false
        }
        if (locked || running) {
            message("请先断开 VPN 或等待当前操作完成")
            return false
        }
        importDocument { core ->
            storage.download(url, name, core::validate) { text ->
                prepareImport(applicationContext, core, text, null).json
            }
        }
        return true
    }

    internal suspend fun restoreBackup(json: String): String {
        if (locked || running) return "请先断开 VPN 并等待服务就绪"
        val binder = checkNotNull(endpoint)
        loading = true
        try {
            withContext(NonCancellable) {
                withContext(Dispatchers.IO) {
                    check(binder.phase() == Phase.OFF.name)
                    storage.importJson(json, "WebDAV 恢复", binder::validate)
                }
                reload()
            }
            return "恢复成功，已选中新配置"
        } finally { loading = false }
    }

    internal suspend fun prepareScan(text: String, target: Profile?): PreparedImport {
        val core = checkNotNull(endpoint)
        return withContext(Dispatchers.IO) { prepareImport(applicationContext, core, text, target) }
    }

    internal fun acceptScan(document: PreparedImport) {
        if (locked || running) return message("请先断开 VPN 并等待服务就绪")
        if (document.target != null) {
            saveProfile(document.target, done = { if (it && page == Page.SCAN) pop() }) { document.json }
        } else importDocument { core ->
            storage.importJson(document.json, if (document.isConfig) "扫码配置" else "扫码节点", core::validate)
        }
    }

    internal fun refreshSubscriptions(targets: List<Profile>) {
        val remote = targets.filter { it.subscription != null }.distinctBy { it.id }
        if (remote.isEmpty()) return message("没有可更新的订阅")
        if (locked || running) return message("请先断开 VPN 并等待配置就绪")
        val binder = endpoint ?: return message("服务未就绪")
        loading = true
        lifecycleScope.launch {
            var success = 0
            try {
                for (item in remote) {
                    try {
                        withContext(Dispatchers.IO) { storage.refresh(item, binder::validate) { text -> prepareImport(applicationContext, binder, text, null).json } }
                        success++
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Never surface request URLs or response text. */ }
                }
                reload()
                message(if (success == remote.size) "已更新 $success 份订阅"
                    else "成功 $success 份，失败 ${remote.size - success} 份。失败的订阅保留原配置。")
            } finally { loading = false }
        }
    }

    private fun importFile(uri: Uri) = importDocument { storage.importProfile(uri, it::validate) }
    private fun importDocument(load: (ICore) -> String) {
        if (loading || running) return
        loading = true
        lifecycleScope.launch {
            try {
                withTimeout(8000) { while (endpoint == null || !ready) delay(60) }
                val binder = checkNotNull(endpoint)
                check(!state.running && !state.busy)
                withContext(Dispatchers.IO) { load(binder) }
                reload()
                open(Page.HOME)
                message("已导入配置")
            } catch (_: Exception) { message("无法导入，请检查文件或内核兼容性") }
            finally { loading = false }
        }
    }

    fun toggle() {
        if (locked) return
        // The card already disables while busy; this also absorbs a
        // double-tap landing before the busy state composes.
        val now = SystemClock.elapsedRealtime()
        if (now - lastToggleAt < 600) return
        lastToggleAt = now
        if (running) {
            pendingStop = true
            runCatching { checkNotNull(endpoint).disconnect() }
                .onFailure { pendingStop = false; message("无法断开，请使用系统 VPN 设置") }
            lifecycleScope.launch { delay(5000); pendingStop = false }
        } else if (profile == null) open(Page.PROFILES)
        else {
            startPending = true
            val intent = VpnService.prepare(this)
            if (intent != null) vpn.launch(intent) else connect()
        }
    }
    private fun connect() {
        runCatching {
            startTunnel(selected, chosen)
            lifecycleScope.launch { delay(5000); startPending = false }
        }.onFailure { startPending = false; message("无法启动 VPN") }
    }
}
