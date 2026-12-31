package com.sbr.nativeapp

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import top.yukonga.miuix.kmp.basic.Text
import kotlin.math.*

@Composable fun Label(s: String, size: Int = 15, color: Color = palette.ink,
                      weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier,
                      end: Boolean = false, lines: Int = 1) {
    Text(s, modifier, color = color, fontSize = size.sp, fontWeight = weight,
        lineHeight = (size * 1.28f).sp, maxLines = lines, overflow = TextOverflow.Ellipsis,
        textAlign = if (end) TextAlign.End else TextAlign.Start)
}
@Composable fun Heading(icon: Glyph, text: String, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Mark(icon); Label(text,16,weight=FontWeight.SemiBold)
    }
}
@Composable fun ButtonIcon(icon: Glyph, description: String, click: () -> Unit) {
    Box(Modifier.size(46.dp).clip(CircleShape).clickable(onClick = click)
        .semantics { contentDescription = description; role = Role.Button }, Alignment.Center) {
        Mark(icon,22,palette.ink)
    }
}

@Composable fun Screen(a: MainActivity, page: Page, scroll: LazyListState) {
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),Alignment.TopCenter) {
        Box(Modifier.widthIn(max=620.dp).fillMaxSize()) {
            if (page == Page.HOME) Home(a,scroll) else Details(a,page)
            if (page in listOf(Page.HOME,Page.PROXY,Page.TOOLS)) {
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom=12.dp).widthIn(max=344.dp).fillMaxWidth(.88f)) {
                    SurfacePanel(radius=34.dp) {
                        Row(Modifier.padding(5.dp)) {
                            for ((p,icon) in listOf(Page.HOME to Glyph.HOME,Page.PROXY to Glyph.ARROWS,Page.TOOLS to Glyph.APPS)) {
                                val active = p == page
                                val ink = if (active) palette.primary else palette.dim
                                val fill by animateColorAsState(if (active) ink.copy(.13f) else Color.Transparent)
                                Column(Modifier.weight(1f).height(54.dp).clip(CircleShape).background(fill)
                                    .clickable { a.open(p) }.semantics { selected=active; role=Role.Tab },
                                    horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.Center) {
                                    Mark(icon,23,ink)
                                    Label(p.title,11,ink,FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun Top(a: MainActivity) {
    Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f)) {
            SurfacePanel(radius=23.dp, action={ a.open(Page.PROFILES) }) {
                Row(Modifier.heightIn(min=46.dp).padding(horizontal=15.dp),
                    verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                    Mark(Glyph.DOC,20)
                    Label(a.profile?.name ?: "尚未选择配置",16,weight=FontWeight.SemiBold, modifier=Modifier.weight(1f))
                    Mark(Glyph.DOWN,18,palette.dim)
                }
            }
        }
        Box(Modifier.size(46.dp)) {
            SurfacePanel(radius=23.dp) { ButtonIcon(Glyph.PEN,"编辑卡片") { a.open(Page.LAYOUT) } }
        }
    }
}
@Composable private fun Home(a: MainActivity, scroll: LazyListState) {
    val rows = remember(a.cards) {
        buildList<List<Tile>> {
            for (item in a.cards) {
                val short = setOf(Tile.LOG,Tile.TRAFFIC)
                if (item in short && lastOrNull()?.singleOrNull() in short) {
                    val first = removeAt(lastIndex)
                    add(first+item)
                } else add(listOf(item))
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = scroll, verticalArrangement=Arrangement.spacedBy(14.dp),
        contentPadding=PaddingValues(16.dp,12.dp,16.dp,104.dp)) {
        item("header") { Top(a) }
        items(rows, key={ it.first().name }) { row ->
            when(row.first()) {
                Tile.LINK -> LinkCard(a)
                Tile.MAP -> MapCard(a)
                Tile.MODE -> Modes(a)
                Tile.NET -> NetworkCard(a)
                Tile.INSIGHTS -> Insights(a)
                Tile.MEMORY -> MemoryCard(a)
                else -> Row(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    row.forEach { tile ->
                        val traffic = tile == Tile.TRAFFIC
                        SurfacePanel(Modifier.weight(1f), action={ a.open(if (traffic) Page.TRAFFIC else Page.LOGS) }) {
                            Column(Modifier.padding(16.dp).fillMaxWidth().heightIn(min=76.dp),verticalArrangement=Arrangement.SpaceBetween) {
                                Heading(if (traffic) Glyph.TRAFFIC else Glyph.DOC,tile.label)
                                Label(if (traffic) "今天 " + amount(a.state.today) else "查看",13,palette.dim,
                                    modifier=Modifier.align(Alignment.End))
                            }
                        }
                    }
                }
            }
        }
        if (rows.isEmpty()) item { Setting("添加卡片",icon=Glyph.PLUS) { a.open(Page.LAYOUT) } }
    }
}

@Composable private fun LinkCard(a: MainActivity) {
    val d = a.state
    val active = d.running
    val ink = if (active) Color.White else palette.ink
    val status = when (d.phase) {
        Phase.OFF -> "未连接"
        Phase.STARTING -> "连接中"
        Phase.RUNNING -> "已连接"
        Phase.STOPPING -> "断开中"
    }
    val p = palette
    SurfacePanel(Modifier.fillMaxWidth().semantics(mergeDescendants=true) {
        role = Role.Button; contentDescription = if (active) "停止代理服务" else "启动代理服务"
    }, action=a::toggle, strong=true) {
        val overlay = if (active) Brush.linearGradient(listOf(
            lerp(Color(0xff1964db),p.primary,.24f).copy(.96f),Color(0xff007e80).copy(.92f)))
            else Brush.linearGradient(listOf(p.primary.copy(.04f),p.mint.copy(.10f)))
        Column(Modifier.fillMaxWidth().heightIn(min=132.dp).background(overlay).padding(horizontal=22.dp,vertical=16.dp),
            verticalArrangement=Arrangement.Center, horizontalAlignment=if (active) Alignment.End else Alignment.Start) {
            Label(status,30,ink,FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            if (active) {
                Label(uptime((SystemClock.elapsedRealtime()-d.since)/1000),19,ink,FontWeight.Medium)
                Spacer(Modifier.height(3.dp))
                Label(d.exit.ip.ifEmpty { if (d.exit.pending) "获取出口 IP…" else "出口 IP 暂不可用" },14,
                    ink.copy(.92f),modifier=Modifier.fillMaxWidth(),end=true)
                Spacer(Modifier.height(10.dp))
                Wave(d.meter.history)
            } else Label(if (d.busy) "请稍候" else "轻点连接",14,p.dim)
        }
    }
}

@Composable fun Wave(history: List<FlowPoint>) {
    Canvas(Modifier.fillMaxWidth().height(36.dp).semantics { contentDescription="上行与下行实时采样" }) {
        if (history.size < 2) return@Canvas
        val peak = history.maxOf { max(it.up,it.down) }.coerceAtLeast(1)
        fun trace(color: Color, value: (FlowPoint) -> Long) {
            val line = Path()
            val left = (48-history.size)*size.width/47
            history.forEachIndexed { i, point ->
                val x = left+i*size.width/47
                val y = size.height-2f-(size.height-4f)*value(point).toFloat()/peak
                if (i == 0) line.moveTo(x,y) else line.lineTo(x,y)
            }
            drawPath(line, color, style=Stroke(1.5.dp.toPx(),join=StrokeJoin.Round))
            line.lineTo(size.width,size.height); line.lineTo(left,size.height); line.close()
            drawPath(line,Brush.verticalGradient(listOf(color.copy(.28f),Color.Transparent)))
        }
        trace(Color(0xff84ffe5)) { it.down }
        trace(Color.White) { it.up }
    }
}

@Composable fun MapCard(a: MainActivity) {
    val exit = a.state.exit
    val night = palette.dark
    val resources = LocalContext.current.assets
    SurfacePanel(action={ a.open(Page.PROXY) }) {
        var size by remember { mutableStateOf(IntSize.Zero) }
        val key = remember(size,exit.lat,exit.lon,night) { Earth.Key(size.width,size.height,exit.lat,exit.lon,night) }
        val image by produceState<ImageBitmap?>(null,key) {
            value = null
            if (size.width > 0 && size.height > 0)
                value = withContext(Dispatchers.Default) { runCatching { Earth.image(resources,key).asImageBitmap() }.getOrNull() }
        }
        Box(Modifier.fillMaxWidth().height(166.dp).onSizeChanged { size=it }) {
            image?.let { Image(it,"离线地图",Modifier.matchParentSize(),contentScale=ContentScale.FillBounds,alpha=.87f) }
            val card = palette.card
            Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent,card.copy(.12f),card.copy(.92f)))))
            if (image != null && exit.lat != null && exit.lon != null) {
                val c = palette.primary
                Canvas(Modifier.align(Alignment.Center).size(34.dp)) {
                    drawCircle(c.copy(.19f)); drawCircle(Color.White,9.dp.toPx()); drawCircle(c,6.dp.toPx())
                }
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(18.dp),
                verticalAlignment=Alignment.Bottom, horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Column {
                    Label("代理",19,weight=FontWeight.Bold)
                    Label("总计 " + (a.profile?.info?.nodes ?: "—"),14)
                }
                Column(Modifier.weight(1f),horizontalAlignment=Alignment.End) {
                    Label(exit.country.ifEmpty { if (exit.pending) "定位中…" else "位置未知" },18,weight=FontWeight.SemiBold)
                    if (exit.org.isNotEmpty() || exit.country.isNotEmpty()) Label(exit.org.ifEmpty { "未知服务商" },13)
                }
            }
        }
    }
}
@Composable fun Modes(a: MainActivity) {
    SurfacePanel {
        Column(Modifier.padding(16.dp)) {
            Heading(Glyph.ROUTE,"出站")
            Spacer(Modifier.height(4.dp))
            val modes = a.profile?.info?.modes ?: listOf("Rule")
            for (group in modes.chunked(3)) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    for (mode in group) {
                        val chosen = a.chosen == mode
                        val ink = if (chosen) Color.White else palette.dim
                        val label = when(mode) { "Rule" -> "规则"; "Global" -> "全局"; "Direct" -> "直连"; else -> mode }
                        val icon = when(mode) { "Rule" -> Glyph.LIST; "Global" -> Glyph.GLOBE; "Direct" -> Glyph.REPLY; else -> Glyph.ROUTE }
                        val color = if (chosen) lerp(palette.primary,Color.Black,if (palette.dark) .31f else 0f) else palette.primary.copy(.08f)
                        Row(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp)).background(color)
                            .clickable { a.chooseMode(mode) }.semantics { selected = chosen; role=Role.RadioButton },
                            horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                            Mark(icon,17,ink); Spacer(Modifier.width(5.dp)); Label(label,15,ink,FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
@Composable fun NetworkCard(a: MainActivity) {
    val state=a.state
    val rate=state.meter.current
    SurfacePanel(action={ a.open(Page.NETWORK) }) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Heading(Glyph.NET,"网络",Modifier.weight(1f))
                Label(if (state.running) state.network.ifBlank { "已连接" } else "未连接",13,palette.dim)
            }
            Spacer(Modifier.height(14.dp))
            Row {
                val total=state.meter.last?.let { it.up+it.down }
                listOf("上行" to rate?.up,"下行" to rate?.down,"总流量" to total).forEachIndexed { i,(title,n) ->
                    Column(Modifier.weight(1f), horizontalAlignment=Alignment.End) {
                        Label(title,13,palette.dim)
                        Spacer(Modifier.height(4.dp))
                        Label(amount(n)+if(i<2 && n!=null) "/s" else "",14,weight=FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
@Composable private fun Insights(a: MainActivity) {
    val state=a.state
    val info=a.profile?.info
    Row(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        for (dns in listOf(false,true)) {
            SurfacePanel(Modifier.weight(1f), action={a.open(if(dns) Page.DNS else Page.RULES)}) {
                Column(Modifier.fillMaxWidth().padding(16.dp).heightIn(min=80.dp),horizontalAlignment=Alignment.End) {
                    Heading(if(dns) Glyph.DNS else Glyph.LIST,if(dns) "DNS" else "规则",Modifier.align(Alignment.Start))
                    Spacer(Modifier.height(10.dp))
                    Label(if (!dns) info?.rules?.toString() ?: "—" else when {
                        state.dnsMs<0 -> "—"; state.dnsMs==0L -> "<1 ms"; else -> state.dnsMs.toString()+" ms"
                    },18,weight=FontWeight.Bold)
                    Label(if (!dns) "集合 " + (info?.sets ?: "—") else if(state.dnsCache<0) "等待查询"
                        else (if(state.dnsFailed) "异常" else if(state.dnsMs<0) "待查询" else "正常")+" · 总计 "+state.dnsCache,
                        12,palette.dim)
                }
            }
        }
    }
}
@Composable private fun MemoryCard(a: MainActivity) {
    val m=a.memory
    SurfacePanel(action={a.open(Page.MEMORY)}) {
        Row(Modifier.padding(16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Heading(Glyph.CHIP,"内存信息")
                Spacer(Modifier.height(6.dp))
                Label("RSS "+amount(m.rss)+"  原生堆 "+amount(m.heap),11,palette.dim,lines=2)
            }
            Column(horizontalAlignment=Alignment.End) {
                Label(amount(m.headline),15,weight=FontWeight.Bold)
                Label("PSS − 图形",11,palette.dim)
            }
            Mark(Glyph.NEXT,18,palette.dim)
        }
    }
}
