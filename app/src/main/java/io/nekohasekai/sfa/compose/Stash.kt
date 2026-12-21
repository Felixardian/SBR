package io.nekohasekai.sfa.compose

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.SwitchDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SearchBar
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.SnackbarResult
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Persisted theme choice: mode system/light/dark plus Miuix accent preset. */
object ThemeState {
    var mode by mutableStateOf("system")
        private set
    var accentIndex by mutableIntStateOf(0)
        private set
    var monet by mutableStateOf(false)
        private set
    var pureBlack by mutableStateOf(true)
        private set
    /** 0 = off, 1 = standard, 2 = strong. */
    var haptic by mutableIntStateOf(1)
        private set
    /** Master blur switch for the glass top/bottom bars (API 33+ only). */
    var blurEnabled by mutableStateOf(true)
        private set
    /** "liquid" (liquid glass) or "opaque". Old "glass" migrates. */
    var topBarStyle by mutableStateOf("liquid")
        private set
    /** "floating" (classic), "liquid" (liquid-glass capsule,
     *  API 33+ else classic) or "edge". Old "glass" migrates to liquid. */
    var bottomBarStyle by mutableStateOf("liquid")
        private set
    /** "normal" (Miuix Switch) or "liquid" (self-made glass switch;
     *  miuix example has no liquid Switch). */
    var switchStyle by mutableStateOf("liquid")
        private set
    private var prefs: android.content.SharedPreferences? = null
    val accents = listOf(
        "Miuix 蓝" to Color(0xFF3482FF), "iOS 蓝" to Color(0xFF0A84FF),
        "紫" to Color(0xFF5856D6), "绿" to Color(0xFF34C759),
        "橙" to Color(0xFFFF9500), "红" to Color(0xFFFF3B30), "青" to Color(0xFF30B0C7),
    )
    val accent: Color get() = accents[accentIndex.coerceIn(accents.indices)].second
    fun load(context: Context) {
        prefs = context.getSharedPreferences("sbr_theme", Context.MODE_PRIVATE)
        mode = prefs?.getString("mode", "system") ?: "system"
        accentIndex = prefs?.getInt("accent", 0) ?: 0
        monet = prefs?.getBoolean("monet", false) ?: false
        pureBlack = prefs?.getBoolean("pure_black", true) ?: true
        haptic = prefs?.getInt("haptic", 1) ?: 1
        blurEnabled = prefs?.getBoolean("blur_enabled", true) ?: true
        // compose.18: glass bars became liquid glass; migrate old values.
        topBarStyle = when (prefs?.getString("top_bar_style", "liquid")) {
            "opaque" -> "opaque"; else -> "liquid"
        }
        // compose.22: liquid-glass bottom bar restored (compose.21
        // forced floating; that value migrates back to liquid).
        bottomBarStyle = when (prefs?.getString("bottom_bar_style", "liquid")) {
            "edge" -> "edge"; else -> "liquid"
        }
        prefs?.edit()?.putString("top_bar_style", topBarStyle)
            ?.putString("bottom_bar_style", bottomBarStyle)?.apply()
        switchStyle = prefs?.getString("switch_style", "liquid") ?: "liquid"
    }
    fun updateMode(value: String) { mode = value; prefs?.edit()?.putString("mode", value)?.apply() }
    fun setAccent(index: Int) { accentIndex = index; prefs?.edit()?.putInt("accent", index)?.apply() }
    fun updateMonet(value: Boolean) { monet = value; prefs?.edit()?.putBoolean("monet", value)?.apply() }
    fun updatePureBlack(value: Boolean) { pureBlack = value; prefs?.edit()?.putBoolean("pure_black", value)?.apply() }
    fun updateHaptic(value: Int) { haptic = value; prefs?.edit()?.putInt("haptic", value)?.apply() }
    fun updateBlurEnabled(value: Boolean) { blurEnabled = value; prefs?.edit()?.putBoolean("blur_enabled", value)?.apply() }
    fun updateTopBarStyle(value: String) { topBarStyle = if (value == "opaque") value else "liquid"; prefs?.edit()?.putString("top_bar_style", topBarStyle)?.apply() }
    fun updateBottomBarStyle(value: String) { bottomBarStyle = if (value in setOf("liquid","floating","edge")) value else "liquid"; prefs?.edit()?.putString("bottom_bar_style", bottomBarStyle)?.apply() }
    fun updateSwitchStyle(value: String) { switchStyle = value; prefs?.edit()?.putString("switch_style", value)?.apply() }
}

/** iOS design tokens (compose.21 preview): squircle 28 cards/tiles,
 *  system grey scale, 34/20/16/13 type hierarchy. */
object IosTokens {
    val cardRadius = 28.dp
    val tileRadius = 28.dp
    val pagePadding = 16.dp
    val cardPadding = 20.dp
    val cardSpacing = 14.dp
    val largeTitle = 34.sp
    val cardTitle = 20.sp
    val rowTitle = 16.sp
    val secondaryText = 13.sp
    val lightBackground = Color(0xFFF0F7FA)
    val lightCard = Color(0xCCFFFFFF)
    val lightSecondary = Color(0x9E3C3C43)
    val lightSeparator = Color(0xFFC6C6C8)
    val darkBackground = Color.Black
    val darkCard = Color(0xFF1C1C1E)
    val darkSecondary = Color(0x99EBEBF5)
    val darkSeparator = Color(0xFF38383A)
}

object StashColors {
    val dark: Boolean @Composable get() = when (ThemeState.mode) {
        "dark" -> true; "light" -> false; else -> isSystemInDarkTheme()
    }
    // Page colors read the live Miuix colorScheme (ThemeController), so
    // Monet / accent changes repaint the whole app, not just blue text.
    val background: Color @Composable get() = when {
        ThemeState.monet -> if (dark && ThemeState.pureBlack) Color.Black else MiuixTheme.colorScheme.surface
        dark -> if (ThemeState.pureBlack) IosTokens.darkBackground else Color(0xFF242424)
        else -> IosTokens.lightBackground
    }
    val card: Color @Composable get() = when {
        ThemeState.monet -> MiuixTheme.colorScheme.surfaceContainer
        dark -> if (ThemeState.pureBlack) IosTokens.darkCard else Color(0xFF2C2C2E)
        else -> IosTokens.lightCard
    }
    val text: Color @Composable get() =
        if (ThemeState.monet) MiuixTheme.colorScheme.onSurface else if (dark) Color.White else Color.Black
    val secondary: Color @Composable get() = when {
        ThemeState.monet -> MiuixTheme.colorScheme.onSurfaceVariantSummary
        dark -> IosTokens.darkSecondary
        else -> IosTokens.lightSecondary
    }
    val separator: Color @Composable get() = when {
        ThemeState.monet -> MiuixTheme.colorScheme.dividerLine
        dark -> IosTokens.darkSeparator
        else -> IosTokens.lightSeparator
    }
    val blue: Color @Composable get() = MiuixTheme.colorScheme.primary
    val green = Color(0xFF34C759)
    val orange = Color(0xFFFF9500)
    val red = Color(0xFFFF3B30)
    val purple = Color(0xFF5856D6)
    val teal = Color(0xFF30B0C7)
}

/**
 * Page background: soft pale blue-to-mint gradient with a blue-cyan
 * glow at the top-right (reference screenshot), cards translucent
 * white above it. Dark / Monet keep their solid scheme colors.
 */
@Composable
fun Modifier.pageBackground(): Modifier {
    if (StashColors.dark || ThemeState.monet) return background(StashColors.background)
    return drawBehind {
        drawRect(
            Brush.linearGradient(
                listOf(Color(0xFFF5FAFC), Color(0xFFEDF6F7), Color(0xFFE9F5F0)),
                start = Offset(0f, 0f), end = Offset(size.width, size.height),
            ),
        )
        drawRect(
            Brush.radialGradient(
                listOf(Color(0xFFAFDDF0).copy(alpha = 0.55f), Color.Transparent),
                center = Offset(size.width * 0.88f, 0f), radius = size.width * 0.62f,
            ),
        )
        drawRect(
            Brush.radialGradient(
                listOf(Color(0xFFBDEBDD).copy(alpha = 0.35f), Color.Transparent),
                center = Offset(size.width * 0.05f, size.height * 0.55f), radius = size.width * 0.55f,
            ),
        )
    }
}

/**
 * Application-lifetime scope for saves and other persistence work.
 *
 * A page's rememberCoroutineScope is cancelled when the page leaves
 * composition (AnimatedContent pop, tab switch, activity recreate).
 * Saving on it therefore aborted in-flight writes, and the surrounding
 * runCatching turned the CancellationException ("The coroutine was
 * canceled because it left the composition") into a 保存失败 toast —
 * one per queued save, i.e. the toast spam seen on device. Work that
 * must finish once the user tapped save runs here instead; it only
 * ends with the process.
 */
internal object AppScope {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
}

/**
 * runCatching that never swallows cancellation: a cancelled coroutine
 * is not a failure to report, and catching CancellationException also
 * breaks structured concurrency (the block keeps running past its
 * cancellation point and reports a bogus error).
 */
internal suspend inline fun <T> runCatchingNotCancelled(
    block: suspend () -> T,
): Result<T> = try {
    Result.success(block())
} catch (error: CancellationException) {
    throw error
} catch (error: Throwable) {
    Result.failure(error)
}

/** App-wide Miuix Snackbar host state, shown from [AppScope]. */
object Snack {
    val state = SnackbarHostState()
    // SnackbarHostState queues every showSnackbar call, so N identical
    // failures used to replay as N toasts back to back. Collapse repeats
    // of the same kind of message (text before the first ：) arriving
    // within one display window into a single toast.
    private const val DEDUPE_WINDOW_MS = 4000L
    private var lastKey: String? = null
    private var lastAtMs: Long = 0L
    fun show(message: String) {
        if (message.isBlank()) return
        val key = message.substringBefore("：")
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (key == lastKey && now - lastAtMs < DEDUPE_WINDOW_MS) return
            lastKey = key
            lastAtMs = now
        }
        AppScope.scope.launch { runCatching { state.showSnackbar(message) } }
    }
    /** Delete feedback with an undo action (long duration so it is tappable). */
    fun showUndo(message: String, onUndo: () -> Unit) {
        AppScope.scope.launch {
            val result = runCatching {
                state.showSnackbar(message, actionLabel = "撤销", duration = SnackbarDuration.Long)
            }.getOrNull()
            if (result == SnackbarResult.ActionPerformed) onUndo()
        }
    }
}

/**
 * Shared open-row state for one swipe-to-delete list: at most one row
 * reveals its delete button; opening or tapping another row closes it.
 */
class SwipeDeleteState {
    var openKey by mutableStateOf<Any?>(null)
}

@Composable
fun rememberSwipeDeleteState(): SwipeDeleteState = remember { SwipeDeleteState() }

/**
 * iOS-style swipe-to-delete row: swipe left to reveal a red delete
 * button, swipe right / tap elsewhere to close, tap delete to delete.
 * The row content keeps its own click handling; while any row of the
 * list is open, taps are swallowed to close it instead of activating
 * the row underneath. Horizontal-only drag with touch-slop direction
 * lock, so vertical scrolling, the system edge back gesture and the
 * liquid bottom-bar drag (separate area) do not fight it.
 */
@Composable
fun SwipeDeleteRow(
    state: SwipeDeleteState,
    key: Any,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val revealWidth = 76.dp
    val revealPx = with(LocalDensity.current) { revealWidth.toPx() }
    val offset = remember(key) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val isOpen = state.openKey == key
    // Close (or finish opening) when another row takes over / tap elsewhere.
    LaunchedEffect(isOpen) {
        val target = if (isOpen) -revealPx else 0f
        if (offset.value != target) offset.animateTo(target, tween(220))
    }
    Box(
        modifier.fillMaxWidth().pointerInput(key) {
            // Tap-elsewhere-to-close, observed in the Initial pass without
            // consuming drags: a tap while any row is open closes it and
            // swallows the tap; swipes pass through to the drag detector
            // below (right-swipe on the open row still closes it).
            awaitPointerEventScope {
                while (true) {
                    val down = awaitPointerEvent(PointerEventPass.Initial).changes
                        .firstOrNull { it.changedToDown() } ?: continue
                    val wasOpen = state.openKey != null
                    val downPosition = down.position
                    var moved = false
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes
                            .firstOrNull { it.id == down.id } ?: break
                        if ((change.position - downPosition).getDistance() >
                            viewConfiguration.touchSlop
                        ) moved = true
                        if (!change.pressed) {
                            if (wasOpen && !moved) {
                                val onDeleteButton = state.openKey == key &&
                                    downPosition.x > size.width - revealPx
                                if (!onDeleteButton) {
                                    state.openKey = null
                                    change.consume()
                                }
                            }
                            break
                        }
                    }
                }
            }
        },
    ) {
        // Delete button behind the content, revealed by the left swipe.
        // Only composed while the row is actually offset: the card color
        // is translucent (gradient theme), so an always-drawn red layer
        // would show through as a permanent pink block at rest.
        if (offset.value < 0f) Box(Modifier.matchParentSize()) {
            Box(
                Modifier.align(Alignment.CenterEnd).width(revealWidth).fillMaxHeight()
                    .background(StashColors.red)
                    .clickable(enabled = isOpen) {
                        state.openKey = null
                        onDelete()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("删除", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Box(
            Modifier.fillMaxWidth()
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                // Opaque composite of the (translucent) card color over the
                // page background: same resting look, but the red delete
                // layer cannot tint through during a partial swipe.
                .background(StashColors.card.compositeOver(StashColors.background))
                .pointerInput(key) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            // Starting a swipe on any row closes the open one.
                            if (state.openKey != null && state.openKey != key) state.openKey = null
                        },
                        onDragEnd = {
                            val open = offset.value < -revealPx / 2
                            state.openKey = if (open) key else null
                            scope.launch {
                                offset.animateTo(if (open) -revealPx else 0f, tween(220))
                            }
                        },
                        onDragCancel = {
                            val open = state.openKey == key
                            scope.launch {
                                offset.animateTo(if (open) -revealPx else 0f, tween(220))
                            }
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        scope.launch {
                            offset.snapTo((offset.value + dragAmount).coerceIn(-revealPx, 0f))
                        }
                    }
                },
        ) { content() }
    }
}

/**
 * Glass top-bar backdrop: captures page content behind GlassTopAppBar.
 * Returns null when blur is off or the device lacks runtime-shader
 * support (API < 33); the bar then uses its opaque fallback fill.
 */
@Composable
fun rememberGlassBackdrop(active: Boolean): LayerBackdrop? {
    if (!active || !isRuntimeShaderSupported()) return null
    return rememberLayerBackdrop(backgroundColor = StashColors.background)
}

/** True when the device can render the glass blur at all (API 33+). */
fun glassBlurSupported(): Boolean = isRuntimeShaderSupported()

/** iOS press feedback: spring scale to 0.975 while pressed. */
@Composable
fun Modifier.pressScale(): Modifier {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.975f else 1f,
        spring(dampingRatio = 0.8f, stiffness = 500f), label = "pressScale",
    )
    return this.graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable
fun GroupTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, color = StashColors.secondary, fontSize = 13.sp, modifier = modifier.padding(start = 4.dp, top = 18.dp, bottom = 6.dp))
}

@Composable
fun GroupNote(text: String) {
    Text(text, color = StashColors.secondary, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
}

@Composable
fun StashCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // Miuix Card (squircleSurface internally in 0.9.5) at iOS 28 radius.
    Card(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = IosTokens.cardRadius,
        insideMargin = PaddingValues(0.dp),
        colors = CardDefaults.defaultColors(color = StashColors.card, contentColor = StashColors.text),
        content = content,
    )
}

@Composable
fun Hairline(inset: Int = 16) {
    HorizontalDivider(Modifier.padding(start = inset.dp), thickness = 0.5.dp, color = StashColors.separator)
}

/** Grouped form row: Miuix BasicComponent, label left, value right-aligned. */
@Composable
fun FormRow(
    label: String,
    value: String = "",
    valueColor: Color = StashColors.secondary,
    labelColor: Color = StashColors.text,
    chevron: Boolean = false,
    menu: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    BasicComponent(
        title = label,
        titleColor = BasicComponentDefaults.titleColor(color = labelColor),
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        onClick = onClick,
        endActions = {
            if (value.isNotEmpty()) {
                Text(value, color = valueColor, fontSize = 16.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
            }
            if (menu) Text(" \u21c5", color = StashColors.blue, fontSize = 15.sp)
            if (chevron) Text(" \u203a", color = Color(0xFFC7C7CC), fontSize = 18.sp)
        },
    )
}

@Composable
fun IconRow(icon: ImageVector, iconColor: Color, label: String, value: String = "", blueLabel: Boolean = false, onClick: () -> Unit) {
    BasicComponent(
        title = label,
        titleColor = BasicComponentDefaults.titleColor(
            color = if (blueLabel) StashColors.blue else StashColors.text),
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
        onClick = onClick,
        startAction = {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(iconColor),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(12.dp))
        },
        endActions = {
            if (value.isNotEmpty()) {
                Text(value, color = StashColors.secondary, fontSize = 16.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
            }
            Text(" \u203a", color = StashColors.secondary, fontSize = 18.sp)
        },
    )
}

/**
 * Whole-row dropdown. Short lists keep the Miuix floating menu; long
 * lists (more than 6 options, or [forceFullScreen]) open a full-screen
 * selection page with search, grouping and Chinese descriptions —
 * never a floating mini-menu or half-screen sheet.
 */
@Composable
fun DropdownRow(
    label: String, options: List<String>, selectedIndex: Int,
    descriptions: List<String>? = null,
    groups: List<String>? = null,
    forceFullScreen: Boolean = false,
    onSelect: (Int) -> Unit,
) {
    val selected = selectedIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0))
    if (!forceFullScreen && options.size <= 6) {
        OverlayDropdownPreference(
            items = options,
            selectedIndex = selected,
            title = label,
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
            onSelectedIndexChange = onSelect,
        )
        return
    }
    var showPicker by remember { mutableStateOf(false) }
    FormRow(label, options.getOrElse(selected) { "" }, valueColor = StashColors.blue,
        menu = true) { showPicker = true }
    if (showPicker) {
        FullScreenPicker(
            title = label,
            options = options,
            descriptions = descriptions,
            groups = groups,
            selectedIndex = selected,
            onDismiss = { showPicker = false },
            onSelect = { index ->
                showPicker = false
                onSelect(index)
            },
        )
    }
}

/**
 * Full-screen selection page (Stash layout): back capsule + centered
 * title, search bar, grouped white cards, label + small description,
 * blue checkmark right-aligned on the selected row. Gesture back and
 * the back capsule both dismiss without changing the value.
 */
@Composable
fun FullScreenPicker(
    title: String,
    options: List<String>,
    descriptions: List<String>? = null,
    groups: List<String>? = null,
    selectedIndex: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val visible = options.withIndex().filter { (index, option) ->
        query.isBlank() || option.contains(query, ignoreCase = true) ||
            descriptions?.getOrNull(index)?.contains(query, ignoreCase = true) == true ||
            groups?.getOrNull(index)?.contains(query, ignoreCase = true) == true
    }
    // Preserve first-seen group order; ungrouped options form one card.
    val grouped = LinkedHashMap<String, MutableList<IndexedValue<String>>>()
    visible.forEach { item ->
        grouped.getOrPut(groups?.getOrNull(item.index).orEmpty()) { mutableListOf() }.add(item)
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().pageBackground()) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    .padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 16.dp),
            ) {
                Box(Modifier.fillMaxWidth()) {
                    IconCapsule(MiuixIcons.Back, "返回") { onDismiss() }
                    Text(
                        title, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        color = StashColors.text,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                Spacer(Modifier.height(12.dp))
                SearchBar(
                    inputField = {
                        InputField(
                            query = query, onQueryChange = { query = it },
                            onSearch = {}, expanded = false, onExpandedChange = {},
                            label = "搜索",
                        )
                    },
                    onExpandedChange = {}, expanded = false,
                ) {}
                LazyColumn(Modifier.fillMaxSize()) {
                    if (visible.isEmpty()) {
                        item {
                            Spacer(Modifier.height(12.dp))
                            StashCard { FormRow("无匹配结果", "") }
                        }
                    }
                    grouped.forEach { (group, items) ->
                        item(key = "group-$group") {
                            if (group.isNotEmpty()) GroupTitle(group)
                            else Spacer(Modifier.height(12.dp))
                        }
                        item(key = "card-$group") {
                            StashCard {
                                items.forEachIndexed { position, (index, option) ->
                                    if (position > 0) Hairline()
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clickable { onSelect(index) }
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                option, fontSize = 16.sp,
                                                color = StashColors.text,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            )
                                            val description = descriptions?.getOrNull(index).orEmpty()
                                            if (description.isNotEmpty()) {
                                                Text(
                                                    description, fontSize = 13.sp,
                                                    color = StashColors.secondary,
                                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (index == selectedIndex) {
                                            Spacer(Modifier.width(12.dp))
                                            Text(
                                                "✓", color = StashColors.blue, fontSize = 18.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}

@Composable
fun IconCapsule(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(
        onClick = onClick, backgroundColor = StashColors.card,
        cornerRadius = 999.dp, minWidth = 40.dp, minHeight = 36.dp,
    ) {
        Icon(icon, contentDescription = description, tint = StashColors.text, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun IosSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val toggle: (Boolean) -> Unit = { value ->
        when (ThemeState.haptic) {
            1 -> haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
            2 -> haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        onCheckedChange(value)
    }
    if (ThemeState.switchStyle == "liquid") {
        LiquidGlassSwitch(checked, toggle)
    } else {
        // Miuix Switch, iOS-green checked track per Stash spec.
        Switch(
            checked = checked,
            onCheckedChange = toggle,
            colors = SwitchDefaults.switchColors(
                checkedTrackColor = StashColors.green, checkedThumbColor = Color.White,
                uncheckedTrackColor = if (StashColors.dark) Color(0xFF48484A) else Color(0xFFC7C7CC),
                uncheckedThumbColor = Color.White,
            ),
        )
    }
}

/**
 * Home service power switch, iOS capsule style: grey track with a
 * white thumb when off, blue track with the thumb slid right when on.
 * While the service is starting/stopping the track pulses so the
 * transition state is visible; tapping still toggles (same logic as
 * the old power button).
 */
@Composable
fun PowerSwitch(checked: Boolean, busy: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    val dark = StashColors.dark
    val offset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 500f),
        label = "powerSwitchThumb",
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) StashColors.blue
            else if (dark) Color(0xFF48484A) else Color(0xFFC7CDD6),
        label = "powerSwitchTrack",
    )
    val pulse = if (busy) {
        val transition = rememberInfiniteTransition(label = "powerSwitchBusy")
        transition.animateFloat(
            initialValue = 1f, targetValue = 0.45f,
            animationSpec = infiniteRepeatable(tween(450), RepeatMode.Reverse),
            label = "powerSwitchPulse",
        ).value
    } else 1f
    Box(
        modifier.size(width = 51.dp, height = 31.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(trackColor.copy(alpha = pulse))
            .clickable { onToggle() },
    ) {
        Box(
            Modifier.offset(x = offset, y = 2.dp)
                .size(27.dp)
                .shadow(3.dp, RoundedCornerShape(999.dp), clip = false)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White),
        )
    }
}

/**
 * Self-made liquid-glass switch (miuix example has no liquid Switch):
 * translucent track with a glass-stroke gradient border, glass thumb
 * with top highlight and soft shadow, spring thumb travel and a
 * press-stretch. No runtime shader, so it renders on every API level;
 * the translucency lets the card colour show through like glass.
 */
@Composable
private fun LiquidGlassSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val dark = StashColors.dark
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val offset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "liquidSwitchThumb",
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) StashColors.green.copy(alpha = 0.72f)
            else if (dark) Color.White.copy(alpha = 0.16f) else Color(0xFF8E8E93).copy(alpha = 0.32f),
        label = "liquidSwitchTrack",
    )
    Box(
        Modifier.size(width = 52.dp, height = 32.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(trackColor)
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = if (dark) 0.45f else 0.85f),
                        Color.White.copy(alpha = 0.08f)),
                ),
                shape = RoundedCornerShape(999.dp),
            )
            .clickable(interactionSource = interaction, indication = null) { onCheckedChange(!checked) },
    ) {
        Box(
            Modifier.offset(x = offset, y = 2.dp)
                .size(width = if (pressed) 34.dp else 28.dp, height = 28.dp)
                .shadow(4.dp, RoundedCornerShape(999.dp), clip = false)
                .clip(RoundedCornerShape(999.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.96f), Color.White.copy(alpha = 0.62f)),
                    ),
                )
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(Color.White, Color.White.copy(alpha = 0.25f)),
                    ),
                    shape = RoundedCornerShape(999.dp),
                ),
        )
    }
}

@Composable
fun Capsule(text: String, onClick: () -> Unit) {
    // Miuix TextButton as Stash top capsule.
    TextButton(
        text = text, onClick = onClick, cornerRadius = 999.dp,
        minWidth = 0.dp, minHeight = 36.dp,
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        colors = ButtonDefaults.textButtonColors(
            color = StashColors.card, textColor = StashColors.text),
    )
}

/** Primary filled action: Miuix Button. */
@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = modifier, cornerRadius = 999.dp,
        colors = ButtonDefaults.buttonColors(
            color = StashColors.blue, contentColor = Color.White),
    ) { Text(text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

/** Text input: Miuix TextField with Stash card fill. */
@Composable
fun StashTextField(
    value: String, onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier, label: String = "",
    singleLine: Boolean = false, minLines: Int = 1,
    monospace: Boolean = false,
) {
    TextField(
        value = value, onValueChange = onValueChange, modifier = modifier,
        label = label, useLabelAsPlaceholder = label.isNotEmpty(),
        cornerRadius = 14.dp,
        textStyle = if (monospace) {
            TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = StashColors.text)
        } else {
            TextStyle(fontSize = 16.sp, color = StashColors.text)
        },
        colors = TextFieldDefaults.textFieldColors(
            backgroundColor = if (StashColors.dark) Color(0xFF2C2C2E) else Color(0xFFF2F2F7),
            labelColor = StashColors.secondary, borderColor = StashColors.blue),
    )
}

@Composable
fun DelayChip(delay: Int) {
    if (delay <= 0) return
    val color = when { delay < 60 -> StashColors.green; delay < 120 -> Color(0xFFFFCC00); else -> StashColors.orange }
    Box(Modifier.clip(RoundedCornerShape(999.dp)).background(color.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text("${delay}ms", color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * User-facing error text: always Chinese and actionable, never a raw
 * exception message / obfuscated stack fragment. [fallback] is the
 * operation-specific message (e.g. "导入失败").
 */
fun friendlyError(error: Throwable, fallback: String): String {
    // Cancellation is not an error to surface: the page leaving
    // composition used to produce "保存失败：The coroutine was canceled
    // because it left the composition" toasts. Blank is dropped by
    // Snack.show and renders as no error in inline error slots. This
    // is the safety net for call sites still using plain runCatching.
    var cause: Throwable? = error
    while (cause != null) {
        if (cause is CancellationException) return ""
        cause = cause.cause
    }
    val message = error.message.orEmpty()
    if (message.contains("left the composition") ||
        message.contains("coroutine was canceled") ||
        message.contains("coroutine was cancelled")
    ) return ""
    // Precise phrases / word boundaries only: bare substrings misfire on
    // config content, e.g. "geosite-geolocation-!cn" contains "location",
    // a rule-set URL may contain "permission", and core errors may mention
    // a "module" that has nothing to do with module documents.
    // Anything not matched precisely falls through to the original cause.
    fun matches(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(message)
    return when {
        matches("""\bon the main thread\b""") ->
            "$fallback：内部线程错误，请重试"
        error is java.net.UnknownHostException || error is java.net.ConnectException ||
            error is java.net.SocketTimeoutException ->
            "$fallback：网络连接失败，请检查网络后重试"
        // Our notification string ("...permission to send notifications...")
        // or an explicit notification-permission phrase; a config field or
        // script merely mentioning notifications must not land here.
        matches("""\bpermission to send notifications\b|\bnotifications?\s+permission\b|\bPOST_NOTIFICATIONS\b""") ->
            "需要通知权限才能显示实时速度通知，请授权后重试"
        // "Missiong/Missing VPN permission", "android: missing vpn permission".
        matches("""\b(missing|missiong|denied|no)\b[^.]*\bvpn\s+permission\b|\bvpn\s+permission\b[^.]*\b(missing|denied|required|not granted)\b""") ->
            "需要 VPN 权限才能启动，请授权后重试"
        message.contains("定位权限") || message.contains("位置权限") ||
            message.contains("精确位置") -> message
        // \blocation\b excludes "geolocation"; a permission context is
        // required so e.g. a missing location.json file is not misreported.
        matches("""\bACCESS_(FINE|COARSE|BACKGROUND)_LOCATION\b|\blocation\s+permission\b|\bpermission\b[^.]*\blocation\b|\blocation\b[^.]*\b(denied|not granted|is required)\b""") ->
            "需要定位权限（Wi-Fi 规则读取 SSID/BSSID）：请允许位置信息，后台读取需在系统设置中选择「始终允许」"
        matches("""^\s*Empty configuration\s*$""") ->
            "尚未选择配置，请先导入或选择配置"
        // Generic permission failures keep the original wording so the
        // user can tell root / storage / etc. apart.
        matches("""\bpermission\b[^.]*\b(denied|missing|required|not granted)\b|\b(missing|denied|no)\b[^.]*\bpermission\b""") ->
            "$fallback：缺少所需权限（${message.take(100)}）"
        // Only profile/configuration subjects; "Report/Peer/Session no
        // longer exists" must keep its own cause below.
        matches("""\b(profile|configuration)\b[^.]*\bno longer exists\b""") ->
            "$fallback：配置已不存在，请刷新后重试"
        matches("""\b(configuration|profile)\b[^.]*\bchanged; reload\b""") ->
            "$fallback：配置已被修改，请重新打开后重试"
        matches("""\bselected profile cannot be deleted\b""") ->
            "当前选中的配置不能删除，请先切换到其他配置"
        matches("""\bat least one profile\b""") ->
            "至少保留一个配置"
        matches("""\bprofile name is required\b""") ->
            "$fallback：请填写配置名称"
        matches("""\bHTTP or HTTPS URL\b""") ->
            "$fallback：链接格式不正确，需要 http/https 链接"
        // Already-Chinese messages from our own code pass through.
        message.any { it in '\u4e00'..'\u9fff' } && message.length <= 60 -> message
        // Never hide the concrete cause behind a bare fallback.
        message.isNotEmpty() -> "$fallback：${message.take(140)}"
        else -> fallback
    }
}
