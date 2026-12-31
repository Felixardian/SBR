package com.sbr.nativeapp

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import kotlin.math.*

@Composable fun Setting(title: String, value: String = "", icon: Glyph? = null, click: (() -> Unit)? = null) {
    SurfacePanel(radius=20.dp,action=click) {
        Row(Modifier.fillMaxWidth().heightIn(min=60.dp).padding(horizontal=16.dp,vertical=8.dp),
            horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
            if (icon!=null) Mark(icon)
            Label(title,15,weight=FontWeight.Medium,modifier=Modifier.weight(1f),lines=2)
            if (value.isNotBlank()) Label(value,14,palette.dim,modifier=Modifier.widthIn(max=178.dp),end=true,lines=2)
            if (click!=null) Mark(Glyph.NEXT,17,palette.dim)
        }
    }
}
@Composable private fun Note(text: String) {
    Label(text,13,palette.dim,modifier=Modifier.padding(horizontal=8.dp,vertical=2.dp),lines=6)
}
@Composable fun Details(a: MainActivity, page: Page) {
    val dock = page == Page.PROXY || page == Page.TOOLS
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp)) {
        Spacer(Modifier.height(12.dp))
        SurfacePanel(radius=24.dp) {
            Row(Modifier.fillMaxWidth().heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
                ButtonIcon(Glyph.BACK,"返回",a::pop)
                Label(page.title,20,weight=FontWeight.Bold,modifier=Modifier.weight(1f))
                if (page==Page.LAYOUT)
                    Box(Modifier.clip(CircleShape).clickable { a.arrange(Tile.entries.toList()) }.padding(14.dp)) {
                        Label("恢复默认",14,palette.primary,FontWeight.SemiBold)
                    }
                else if (page==Page.PROFILES) ButtonIcon(Glyph.PLUS,"导入配置文件",a::browse)
            }
        }
        if (page == Page.NODES) {
            NodeList(a)
            return@Column
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top=16.dp, bottom=if(dock) 110.dp else 40.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            val info = a.profile?.info
            when (page) {
                Page.TOOLS -> {
                    Setting("配置",a.profile?.name ?: "未选择",Glyph.DOC) { a.open(Page.PROFILES) }
                    Setting("主题",a.appearance.glass.label,Glyph.PAINT) { a.open(Page.THEME) }
                    Setting("编辑卡片",a.cards.size.toString(),Glyph.PEN) { a.open(Page.LAYOUT) }
                    Setting("内存信息",icon=Glyph.CHIP) { a.open(Page.MEMORY) }
                    Setting("关于","native.2",Glyph.INFO) { a.open(Page.ABOUT) }
                }
                Page.PROFILES -> {
                    Setting(if (a.loading) "正在校验…" else "导入本地配置","JSON",Glyph.PLUS) { a.browse() }
                    Note(if (a.running) "请先断开 VPN，再切换或删除配置。" else "选择可信的 sing-box JSON 文件，最大 4 MB。仅存储在此设备。")
                    for (profile in a.profiles) key(profile.id) {
                        SwipeDelete(enabled=!a.running && !a.locked, remove={ a.remove(profile) }) {
                            Setting(profile.name, if (a.selected==profile.id) "当前配置" else "",Glyph.DOC) { a.select(profile) }
                        }
                    }
                }
                Page.LAYOUT -> LayoutEditor(a)
                Page.THEME -> ThemeEditor(a)
                Page.PROXY -> {
                    MapCard(a)
                    Modes(a)
                    Setting("当前配置",a.profile?.name ?: "选择配置", Glyph.DOC) { a.open(Page.PROFILES) }
                    Setting("节点列表",info?.nodes?.toString() ?: "—",Glyph.LIST) { a.open(Page.NODES) }
                    Setting("出站组",info?.groups?.toString() ?: "—")
                    Note("地图和定位库均离线读取。标记为出口所在地估计值。")
                }
                Page.MEMORY -> {
                    val m=a.memory
                    Setting("界面 PSS − 图形", amount(m.headline),Glyph.CHIP)
                    Setting("界面 TOTAL PSS", amount(m.pss))
                    Setting("图形内存", amount(m.graphics))
                    Setting("RSS", amount(m.rss))
                    Setting("原生堆已分配", amount(m.heap))
                    Setting("内核进程 PSS", amount(a.state.corePss.takeIf { it > 0 }))
                    Note("仅前台采样。界面进程和 :core 分开统计。")
                }
                Page.DNS -> {
                    Setting("DNS 服务器",info?.dns?.toString() ?: "—",Glyph.DNS)
                    Setting("缓存条目",a.state.dnsCache.takeIf { it>=0 }?.toString() ?: "—")
                    Setting("最近耗时",a.state.dnsMs.takeIf { it>=0 }?.let { "$it ms" } ?: "—")
                    Setting("查询状态",when { a.state.dnsMs<0 -> "待查询"; a.state.dnsFailed -> "异常"; else -> "正常" })
                    Note("仅显示内核实际查询记录，不主动发送测试请求。")
                }
                Page.RULES -> {
                    Setting("路由规则",info?.rules?.toString() ?: "—",Glyph.LIST)
                    Setting("规则集",info?.sets?.toString() ?: "—")
                    Modes(a)
                }
                Page.NETWORK, Page.TRAFFIC -> {
                    val data=a.state
                    val last=data.meter.last
                    if (page==Page.TRAFFIC) Setting("今天", amount(data.today),Glyph.TRAFFIC)
                    else {
                        Setting("网络接口",data.network.ifEmpty { "—" },Glyph.NET)
                        Setting("活动连接",if (data.running) data.connected.toString() else "—")
                    }
                    Setting("本次上行", amount(last?.up))
                    Setting("本次下行", amount(last?.down))
                    Setting("本次总流量", amount(last?.let { it.up+it.down }))
                    if (data.running) {
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xff225e9b)).padding(16.dp)) {
                            Wave(data.meter.history)
                        }
                    }
                }
                Page.LOGS -> {
                    val events=a.state.logs
                    Note("仅显示最近的运行事件。原始地址、配置内容和内核日志正文不写入日志。")
                    if(events.isEmpty()) Setting("暂无运行事件")
                    else SurfacePanel {
                        Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                            events.asReversed().forEach { Label(it,14,lines=3) }
                        }
                    }
                }
                Page.ABOUT -> {
                    Setting("RsBox Native","native.2",Glyph.INFO)
                    Setting("netlab-core","9388a54")
                    Setting("Miuix","0.9.4")
                    Setting("Kyant0 Backdrop","2.0.2")
                    Note("地图数据来自 Natural Earth，公有领域。离线定位使用 DB-IP Lite（2026-12），按 CC BY 4.0 授权，已合并 IP 范围。")
                    Note("https://db-ip.com/ · https://creativecommons.org/licenses/by/4.0/")
                    Note("仅在 VPN 运行后通过当前路由向 ipify 查询公网 IP。无需上传定位查询。")
                }
                Page.HOME, Page.NODES -> Unit
            }
        }
    }
}

@Composable private fun NodeList(a: MainActivity) {
    val profile = a.profile
    val id = profile?.id
    key(id) {
        var entries by remember { mutableStateOf<List<NodePreview>?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(id) {
            if (id != null) {
                try { entries = a.nodes(id) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
            }
        }
        val nodes = entries
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(top=16.dp,bottom=40.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item {
                Setting("当前配置",profile?.name ?: "选择配置",Glyph.DOC) { a.open(Page.PROFILES) }
            }
            when {
                id == null -> item {
                    Note("尚未选择配置。导入本地文件后，即可在这里查看节点。")
                    Setting("导入本地配置","JSON",Glyph.PLUS,a::browse)
                }
                failed -> item { Note("无法读取当前配置，请重新选择配置。") }
                nodes == null -> item { Note("正在读取节点…") }
                nodes.isEmpty() -> item { Note("此配置没有本地节点。直连、拦截、DNS 与出站组不计入节点。") }
                else -> {
                    item { Note("共 ${nodes.size} 个节点 · 仅显示名称与类型") }
                    items(nodes) { node ->
                        val kind = if (node.endpoint) "端点 · ${node.type}" else node.type
                        Setting(node.name,kind,Glyph.ARROWS)
                    }
                }
            }
        }
    }
}

@Composable private fun Choice(title: String, labels: List<String>, index: Int, select: (Int)->Unit) {
    SurfacePanel {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Label(title,16,weight=FontWeight.SemiBold)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                labels.forEachIndexed { i, label ->
                    val active = i==index
                    Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp))
                        .background(palette.primary.copy(if(active) .19f else .05f))
                        .clickable { select(i) }.semantics { selected=active; role=Role.RadioButton },Alignment.Center) {
                        Label(label,15,if(active) palette.primary else palette.dim,FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
@Composable private fun ThemeEditor(a: MainActivity) {
    val look=a.appearance
    Choice("显示模式", Tone.entries.map { it.label }, look.tone.ordinal) { a.change(look.copy(tone=Tone.entries[it])) }
    Choice("玻璃效果", Glass.entries.map { it.label }, look.glass.ordinal) { a.change(look.copy(glass=Glass.entries[it])) }
    if (look.glass==Glass.LENS && Build.VERSION.SDK_INT < 33) Note("此设备使用标准毛玻璃效果。真实折射需要 Android 13 或更高版本。")
    SurfacePanel {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Label("主题色",16,weight=FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                accents.forEachIndexed { i, c ->
                    val name=listOf("海蓝","薄荷","紫罗兰","玫瑰","琥珀","青灰")[i]
                    Box(Modifier.size(40.dp).clip(CircleShape).background(c)
                        .clickable { a.change(look.copy(accent=i)) }
                        .semantics { contentDescription=name; selected=look.accent==i },Alignment.Center) {
                        if (look.accent==i) Mark(Glyph.CHECK,22,Color.White)
                    }
                }
            }
        }
    }
}

@Composable private fun SwipeDelete(enabled: Boolean=true, remove: ()->Unit, content: @Composable ()->Unit) {
    val width=with(LocalDensity.current) { 84.dp.toPx() }
    var offset by remember(enabled) { mutableFloatStateOf(0f) }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))) {
        if (offset < 0f) Box(Modifier.matchParentSize(),Alignment.CenterEnd) {
            Box(Modifier.width(84.dp).fillMaxHeight().background(Color(0xffbc344e))
                .clickable { if (enabled) remove() },Alignment.Center) {
                Label("删除",15,Color.White,FontWeight.SemiBold)
            }
        }
        Box(Modifier.offset { IntOffset(offset.roundToInt(),0) }
            .pointerInput(enabled,width) {
                if (enabled) detectHorizontalDragGestures(
                    onDragEnd={ offset=if (offset < -width*.4f) -width else 0f },
                    onDragCancel={ offset=0f }) { event,dx ->
                        event.consume()
                        offset=(offset+dx).coerceIn(-width,0f)
                    }
            }) { content() }
    }
}
@Composable private fun LayoutEditor(a: MainActivity) {
    Note("拖动右侧手柄调整顺序，左滑卡片可移除。")
    val step = with(LocalDensity.current) { 72.dp.toPx() }
    val current by rememberUpdatedState(a.cards)
    for (item in a.cards) key(item) {
        var drift by remember { mutableFloatStateOf(0f) }
        var dragging by remember { mutableStateOf(false) }
        Box(Modifier.zIndex(if (dragging) 1f else 0f).offset { IntOffset(0,drift.roundToInt()) }) {
            SwipeDelete(remove={ a.arrange(a.cards-item) }) {
                SurfacePanel(radius=20.dp,strong=dragging) {
                    Row(Modifier.fillMaxWidth().height(60.dp).padding(start=18.dp),verticalAlignment=Alignment.CenterVertically) {
                        Label(item.label,16,modifier=Modifier.weight(1f))
                        Box(Modifier.size(60.dp).semantics {
                            contentDescription="拖动"+item.label
                            customActions=listOf(-1 to "上移",1 to "下移").map { (delta,label) ->
                                CustomAccessibilityAction(label) {
                                    val from=a.cards.indexOf(item)
                                    val to=from+delta
                                    if (to !in a.cards.indices) false else {
                                        a.arrange(a.cards.toMutableList().apply { add(to,removeAt(from)) }); true
                                    }
                                }
                            }
                        }.pointerInput(item,step) {
                            var order=current
                            detectVerticalDragGestures(
                                onDragStart={ order=current; dragging=true },
                                onDragEnd={ drift=0f; dragging=false },
                                onDragCancel={ drift=0f; dragging=false }
                            ) { event,dy ->
                                event.consume()
                                drift+=dy
                                while(abs(drift)>step*.5f) {
                                    val from=order.indexOf(item)
                                    val delta=if(drift>0) 1 else -1
                                    val to=from+delta
                                    if(to !in order.indices) { drift=0f; break }
                                    order=order.toMutableList().apply { add(to,removeAt(from)) }
                                    a.arrange(order)
                                    drift-=step*delta
                                }
                            }
                        },Alignment.Center) { Mark(Glyph.GRIP,24,palette.dim) }
                    }
                }
            }
        }
    }
    if (a.cards.size < Tile.entries.size) {
        Note("添加卡片")
        for (item in Tile.entries-a.cards.toSet()) Setting(item.label,"添加",Glyph.PLUS) { a.arrange(a.cards+item) }
    }
    Setting("主题",a.appearance.glass.label,Glyph.PAINT) { a.open(Page.THEME) }
    Setting("离线定位库","DB-IP · 2026-12",Glyph.GLOBE) { a.open(Page.ABOUT) }
}
