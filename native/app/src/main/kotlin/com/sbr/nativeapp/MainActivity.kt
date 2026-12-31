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
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File

enum class Page(val title: String) {
    HOME("首页"), PROXY("代理"), TOOLS("工具"), LAYOUT("编辑卡片"), THEME("主题"),
    PROFILES("配置列表"), NODES("本地节点"), NETWORK("连接"), RULES("运行规则"), DNS("DNS 缓存"), TRAFFIC("流量统计"),
    LOGS("日志"), MEMORY("内存信息"), ABOUT("关于"), SETTINGS("系统设置"),
    TAILSCALE("Tailscale"), WARP("WARP 注册"), DIAGNOSTICS("诊断"), REMOTE("远程控制"),
    BACKUP("备份与恢复"), EDITOR("可视化编辑器"), GROUPS("策略组管理"), PROVIDERS("节点订阅"),
    SETS("规则集"), GENERAL("通用设置"), DNS_EDITOR("DNS"), ROUTES("路由规则"), INBOUNDS("入站");

    // The Flutter shell maps the profile selector to Home. Detail routes
    // hosted by the Tools tab keep the dock even when opened from Home.
    val dock: Page? get() = when (this) {
        HOME, PROFILES -> HOME
        PROXY -> PROXY
        THEME, LAYOUT, DNS, RULES, GENERAL, DNS_EDITOR, ROUTES, INBOUNDS -> null
        else -> TOOLS
    }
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
    var chosen by mutableStateOf("Rule")
        private set
    var loading by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    private var lastError = ""
    private var startPending by mutableStateOf(false)
    private var pendingStop by mutableStateOf(false)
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
                val details = page == Page.LOGS
                val readMem = (page == Page.MEMORY || page == Page.HOME && Tile.MEMORY in cards) &&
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
                    if (data.running && data.mode.isNotBlank() && data.mode != chosen) {
                        chosen = data.mode
                        storage.setMode(selected,chosen)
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        route = savedInstanceState?.getStringArrayList("route")?.map(Page::valueOf) ?: listOf(Page.HOME)
        providersTab = savedInstanceState?.getBoolean("providers") ?: false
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
                // One AndroidX back consumer. At the root the system handles Home itself.
                PredictiveBackHandler(enabled = route.size > 1) { events ->
                    try {
                        events.collect { back.snapTo(it.progress) }
                        if (back.value > 0f) back.animateTo(1f, tween(100))
                        pop()
                    } finally { withContext(NonCancellable) { back.snapTo(0f) } }
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val bounds = IntSize(constraints.maxWidth,constraints.maxHeight)
                    val field = remember(p,bounds) {
                        if (p.refracts) LightField(p,bounds) else null
                    }
                    CompositionLocalProvider(LocalField provides field) {
                        val background = Modifier.sceneBackground()
                        val preview = back.value > 0f && route.size > 1
                        val top = page
                        if (preview) key("preview", route.size) {
                            Box(Modifier.fillMaxSize().then(background)) {
                                Screen(this@MainActivity, route[route.lastIndex - 1], homeScroll)
                            }
                        }
                        // Keep the dock in composition across tabs. The page body
                        // owns its own key so each detail still starts at the top.
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            translationX = size.width * back.value
                            alpha = 1f - .25f * back.value
                        }.then(background)) {
                            Screen(this@MainActivity, top, homeScroll)
                        }
                    }
                }
            }
        }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("providers", providersTab)
        outState.putStringArrayList("route", ArrayList(route.map { it.name }))
        super.onSaveInstanceState(outState)
    }
    val parentPage get() = route.getOrNull(route.lastIndex - 1) ?: Page.HOME
    var providersTab by mutableStateOf(false)
    fun openProxy() {
        providersTab = false
        open(Page.PROXY)
    }
    fun open(to: Page) {
        if (page == to) return
        route = when (to) {
            Page.HOME -> listOf(Page.HOME)
            Page.PROXY, Page.TOOLS -> listOf(Page.HOME, to)
            else -> route + to
        }
    }
    fun pop() { if (route.size > 1) route = route.dropLast(1) }
    fun message(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    fun change(look: Appearance) { appearance = look; storage.look = look }
    fun arrange(next: List<Tile>) { cards = next.distinct(); storage.cards = cards }
    fun chooseMode(value: String) {
        if (locked || profile == null || value !in profile!!.info.modes) return
        if (running) runCatching { endpoint?.setMode(value) }.onFailure { message("无法切换模式") }
        else { chosen = value; storage.setMode(selected, value) }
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
    private fun importFile(uri: Uri) {
        if (loading || running) return
        loading = true
        lifecycleScope.launch {
            try {
                withTimeout(8000) { while (endpoint == null || !ready) delay(60) }
                val binder = checkNotNull(endpoint)
                check(!state.running && !state.busy)
                withContext(Dispatchers.IO) { storage.importProfile(uri, binder::validate) }
                reload()
                open(Page.HOME)
                message("已导入配置")
            } catch (_: Exception) { message("无法导入，请检查文件或内核兼容性") }
            finally { loading = false }
        }
    }

    fun toggle() {
        if (locked) return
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
            startForegroundService(Intent(this, TunnelService::class.java)
                .putExtra("profile",selected).putExtra("mode",chosen))
            lifecycleScope.launch { delay(5000); startPending = false }
        }.onFailure { startPending = false; message("无法启动 VPN") }
    }
}
