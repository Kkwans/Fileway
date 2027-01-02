package io.github.kkwans.fileway.tv

// Selection-list focus structure adapted from BV, MIT, Copyright (c) 2022 aaa1115910.
// Source: aaa1115910/bv@0e454c06, player/tv/.../component/RadioMenuList.kt.
// Fileway supplies its own row layout, identity keys, touch input and media callbacks.

import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.*
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.ui.designsystem.drawMediaProgressTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal enum class TvPlayerPage(val title: String) {
    STORY("作品详情"), SOURCES("片源"),
    SETTINGS("播放设置"), AUDIO("音轨"), SUBTITLE("字幕"), SUBTITLE_ADJUST("字幕调整"),
    APPEARANCE("字幕外观"), SYNC("字幕同步"), FONT("字幕字体"), SUBTITLE_SOURCE("添加字幕"),
    EXTERNAL("服务器字幕"), LOCAL_SUBTITLE("本机字幕"), SPEED("播放速度"), HDR("动态范围"), RATIO("画面比例"),
    QUEUE("播放列表"), INFO("播放信息"),
}

internal sealed interface TvPlayerRow {
    val key: String

    data class Heading(override val key: String, val title: String) : TvPlayerRow
    data class Choice(
        override val key: String, val title: String, val selected: Boolean = false,
        val enabled: Boolean = true, val supporting: String? = null, val value: String? = null,
        val icon: Int? = null, val destination: Boolean = false, val selectable: Boolean = true,
        val action: () -> Unit, val fontFamily: FontFamily? = null, val accessibilityDetail: String? = null,
    ) : TvPlayerRow
}

internal data class TvQuickLine(val title: String, val detail: String? = null) {
    fun text(detailSize: TextUnit, color: Color = Color.Unspecified) = buildAnnotatedString {
        append(title)
        if (!detail.isNullOrBlank()) withStyle(SpanStyle(fontSize = detailSize, color = color)) {
            append("\u2002\u2002")
            append(detail)
        }
    }
}

internal fun TvPlayerRow.Choice.quickLine(): TvQuickLine {
    val suffix = listOfNotNull(supporting, value).filter { it.isNotBlank() && it != title }
        .joinToString(" · ").ifBlank { null }
    fun singleLine(text: String) = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
    return TvQuickLine(singleLine(title), suffix?.let(::singleLine))
}

internal class TvPlayerPanelFocus(initialKey: String?, val onFocused: (String) -> Unit,
    private val page: TvPlayerPage, private val depth: Int, private val windowFocused: State<Boolean>,
    val header: FocusRequester = FocusRequester(), startInBody: Boolean = true) {
    val body = FocusRequester()
    val section = FocusRequester()
    val appearanceScale = FocusRequester()
    var hasSection = false
    var hasHeader = true
    private val initial = FocusRequester()
    private var lastBodyKey = initialKey
    private var observedKey: String? = null
    var focusedBodyKey by mutableStateOf<String?>(null)
        private set
    var initialKey by mutableStateOf(initialKey)
        private set
    var pending by mutableStateOf(startInBody)
        private set

    fun retarget(key: String?) {
        initialKey = key
        pending = true
    }

    fun claimFocus() {
        pending = false
        focusedBodyKey = null
        observedKey = null
    }

    private fun recordFocus(key: String) {
        if (key.startsWith("header/") || key.startsWith("group/")) focusedBodyKey = null
        else {
            lastBodyKey = key
            focusedBodyKey = key
        }
        onFocused(key)
    }

    // A framework fallback is provisional until the requested target is placed.
    // Actual user input takes ownership so a later async result cannot steal focus.
    fun userInput() {
        if (pending) {
            pending = false
            observedKey?.let(::recordFocus)
            trace("page=$page depth=$depth source=user-input target=provisional")
        }
    }

    fun enterBody() {
        initialKey = lastBodyKey?.takeUnless { it.startsWith("header/") || it.startsWith("group/") }
        pending = true
    }

    @Composable fun target(key: String, preferred: Boolean, modifier: Modifier = Modifier): Modifier {
        var placed by remember { mutableStateOf(false) }
        LaunchedEffect(placed, preferred, pending, windowFocused.value) {
            if (placed && preferred && pending && windowFocused.value) {
                val requested = initial.requestFocus(FocusDirection.Enter)
                trace("page=$page depth=$depth source=request target=preferred result=$requested")
                if (requested) pending = false
            }
        }
        return modifier
            .then(if (preferred) Modifier.focusRequester(initial) else Modifier)
            .onFocusChanged {
                if (it.isFocused) {
                    observedKey = key
                    trace("page=$page depth=$depth source=body-focus preferred=$preferred pending=$pending")
                    if (!pending || preferred) {
                        pending = false
                        recordFocus(key)
                    }
                } else if (observedKey == key) {
                    observedKey = null
                }
            }
            .onGloballyPositioned { placed = it.isAttached }
    }
}

private fun TvPlayerPanelFocus.trace(message: String) {
    if (BuildConfig.DEBUG) android.util.Log.d("FilewayTvPanelFocus", message)
}

private fun Modifier.panelUserInput(focus: TvPlayerPanelFocus): Modifier =
    onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown) focus.userInput()
        false
    }.pointerInput(focus) {
        awaitPointerEventScope {
            while (true) {
                if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }) focus.userInput()
            }
        }
    }

private const val PanelBackKey = "header/back"
private const val PanelCloseKey = "header/close"
// Static neutral translucency: readable against bright footage without a live blur.
internal val PanelSurface = Color(0xFC10191C)
internal val PanelFocus: Color
    @Composable @ReadOnlyComposable get() = TvPlayerDesign.focus
internal val PanelInk: Color
    @Composable @ReadOnlyComposable get() = TvPlayerDesign.onAccent
internal val PanelShape = RoundedCornerShape(20.dp)
internal val PanelOutline: Color
    @Composable @ReadOnlyComposable get() = TvPlayerDesign.focus
private val PanelTabShape = RoundedCornerShape(12.dp)
private val PanelWash = Brush.linearGradient(listOf(Color(0x14FFFFFF), Color.Transparent))
private val PanelScrim = Brush.verticalGradient(0f to Color.Transparent, .35f to Color.Black.copy(alpha = .22f),
    1f to Color.Black.copy(alpha = .62f))

internal fun tvPanelHeight(available: Dp, fontScale: Float): Dp =
    minOf(if (fontScale >= 1.1f) 305.dp else 287.dp, available.coerceAtLeast(0.dp))
private data class PositionReadout(val text: String, val above: Boolean)
private val LocalPositionPreview = staticCompositionLocalOf<(PositionReadout?) -> Unit> { {} }

private val PanelTabs = listOf(
    TvPlayerPage.QUEUE to "队列",
    TvPlayerPage.SOURCES to "片源",
    TvPlayerPage.AUDIO to "音轨",
    TvPlayerPage.SUBTITLE to "字幕",
    TvPlayerPage.SPEED to "倍速",
    TvPlayerPage.SETTINGS to "播放设置",
    TvPlayerPage.INFO to "播放信息",
)
private val SubtitleSections = listOf(
    TvPlayerPage.SUBTITLE to "选择字幕",
    TvPlayerPage.SUBTITLE_SOURCE to "添加字幕",
    TvPlayerPage.SUBTITLE_ADJUST to "字幕调整",
)
internal fun tvSubtitleGroupKey(page: TvPlayerPage) = "group/${page.name}"

/** A quick selection is part of the existing playback window. The HUD is
 * non-interactive until the menu closes. No WindowManager or video relayout. */
@Composable private fun TvQuickPanel(
    page: TvPlayerPage, safePercent: Int, depth: Int, hudHeight: Dp,
    quickAnchor: Rect?, quickLabels: List<TvQuickLine>, initialKey: String?,
    onFocused: (String) -> Unit, onBack: (String) -> Unit,
    feedback: @Composable BoxScope.() -> Unit,
    content: @Composable ColumnScope.(TvPlayerPanelFocus) -> Unit,
) {
    val windowFocused = rememberUpdatedState(LocalWindowInfo.current.isWindowFocused)
    val motion = LocalTvMotion.current
    val entrance = remember(page) { Animatable(if (motion.lite) 1f else 0f) }
    LaunchedEffect(entrance, motion) {
        if (motion.lite) entrance.snapTo(1f)
        else entrance.animateTo(1f, tween(motion.duration(135), easing = TvRibbonEasing))
    }
    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        if (event.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_ESCAPE) false
        else {
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) onBack("quick-keyboard")
            true
        }
    }) {
        val horizontal = tvPlayerSafeInset(maxWidth, safePercent, 35.dp)
        val bottom = tvPlayerSafeInset(maxHeight, safePercent, 28.dp)
        val availableWidth = (maxWidth - horizontal * 2).coerceAtLeast(0.dp)
        val density = LocalDensity.current
        val measure = rememberTextMeasurer()
        val tracks = page == TvPlayerPage.AUDIO || page == TvPlayerPage.SUBTITLE
        val maxPopupWidth = minOf(availableWidth, maxWidth * .5f)
        val minWidth = minOf(maxPopupWidth, if (tracks) 178.dp else 142.dp)
        val width = remember(quickLabels, page, minWidth, maxPopupWidth, density, measure) {
            val style = tvTextStyle(16, 23, FontWeight.Medium)
            val detailSize = tvTextStyle(14, 20).fontSize
            // Both menu gutters, row padding, check slot and the gap before it.
            val inset = if (tracks) 8.dp * 2 + 12.dp * 2 + 24.dp + 12.dp + 2.dp else 78.dp
            val maxTextPx = with(density) { (maxPopupWidth - inset).coerceAtLeast(0.dp).toPx() }
            var longest = 0f
            val footer = TvQuickLine(if (tracks) page.title + "设置" else page.title)
            for (label in sequenceOf(footer) + quickLabels.asSequence()) {
                if (label.title.length + label.detail.orEmpty().length > 256) {
                    longest = maxTextPx
                    break
                }
                longest = maxOf(longest, measure.measure(label.text(detailSize), style,
                    softWrap = false, maxLines = 1).size.width.toFloat())
                if (longest >= maxTextPx) break
            }
            (with(density) { longest.toDp() } + inset).coerceIn(minWidth, maxPopupWidth)
        }
        val anchorX = quickAnchor?.let { with(density) { it.center.x.toDp() } }
        // Audio and subtitles share the same trailing edge as the total time and clock.
        val left = (if (tracks) maxWidth - horizontal - width else anchorX?.minus(width / 2)
            ?: if (page == TvPlayerPage.QUEUE) horizontal else maxWidth - horizontal - width)
            .coerceIn(horizontal, (maxWidth - horizontal - width).coerceAtLeast(horizontal))
        // Clear the entire timeline, including the elapsed and total time slots.
        val popupBottom = (hudHeight.takeIf { it > 0.dp } ?: (bottom + 102.dp))
            .coerceIn(bottom, (maxHeight - 144.dp).coerceAtLeast(bottom))
        val availableBody = (maxHeight - popupBottom - bottom - 44.dp).coerceAtLeast(0.dp)
        // Integral rows avoid a clipped item as the selected track comes into view.
        val footer = if (tracks) 6.dp + 48.dp + 8.dp else 8.dp
        val rowGap = if (tracks) 6.dp else 2.dp
        val rowStride = 48.dp + rowGap
        val room = (availableBody - if (tracks) 50.dp else 26.dp).coerceAtLeast(footer + 48.dp)
        val lines = ((room - footer + rowGap) / rowStride).toInt().coerceIn(1, if (tracks) 4 else 6)
        val bodyHeight = (footer + rowStride * lines - rowGap).coerceAtMost(availableBody)
        val dismiss by rememberUpdatedState { onBack("quick-outside") }
        val overlaySpec = LocalTvDisplay.current.resolvedOverlaySpec()
        val quickTint = remember(overlaySpec.alpha) {
            Brush.verticalGradient(
                listOf(
                    Color(0xFF182224).copy(alpha = (overlaySpec.alpha + 0.04f).coerceAtMost(1f)),
                    Color(0xFF0B1418).copy(alpha = overlaySpec.alpha),
                ),
            )
        }
        Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
        key(page) {
            val focus = remember(page) {
                TvPlayerPanelFocus(initialKey, onFocused, page, depth, windowFocused).apply { hasHeader = false }
            }
            Column(
                Modifier.align(Alignment.BottomStart).padding(start = left, bottom = popupBottom)
                    .width(width).graphicsLayer {
                        val amount = entrance.value
                        alpha = .8f + .2f * amount
                        transformOrigin = TransformOrigin(.5f, 1f)
                        scaleX = .986f + .014f * amount
                        scaleY = scaleX
                        translationY = (1f - amount) * 6.dp.toPx()
                    }.tvOverlayGlassSurface(Color.Transparent, PanelShape, overlaySpec, tintBrush = quickTint)
                    .panelUserInput(focus)
                    .semantics { contentDescription = "${page.title}快捷菜单" }
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                Box(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
                    Text(page.title, style = tvTextStyle(15, 22, FontWeight.Medium), color = TvPlayerDesign.secondary)
                }
                Column(Modifier.fillMaxWidth().heightIn(max = bodyHeight).padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                    .focusRequester(focus.body).focusGroup()) {
                    content(focus)
                }
            }
        }
        feedback()
    }
}

/** The dialog keeps the same native focus window while its bottom panel changes pages. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable internal fun TvPlayerPanel(
    page: TvPlayerPage, safePercent: Int, child: Boolean, depth: Int, audio: Boolean,
    quick: Boolean, hudHeight: androidx.compose.ui.unit.Dp, quickAnchor: Rect?, quickLabels: List<TvQuickLine>,
    parentPage: TvPlayerPage,
    initialKey: String?, stayOnTab: Boolean, onFocused: (String) -> Unit, onTab: (TvPlayerPage, Boolean) -> Unit,
    onSubtitleSection: (TvPlayerPage) -> Unit, onBack: (String) -> Unit, onClose: () -> Unit,
    feedback: @Composable BoxScope.() -> Unit,
    content: @Composable ColumnScope.(TvPlayerPanelFocus) -> Unit,
) {
    if (quick) {
        TvQuickPanel(page, safePercent, depth, hudHeight, quickAnchor, quickLabels,
            initialKey, onFocused, onBack, feedback, content)
        return
    }
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        if (event.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_ESCAPE) false
        else {
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) onBack("dialog-keyboard")
            true
        }
    }) {
        androidx.activity.compose.BackHandler { onBack("dialog-window") }
        TvTheme(dark = true, media = true) {
            TvRemoteDialogKeys { onBack("dialog-phone") }
            val view = LocalView.current
            val windowFocused = remember(view) { mutableStateOf(view.hasWindowFocus()) }
            DisposableEffect(view) {
                val observer = android.view.ViewTreeObserver.OnWindowFocusChangeListener { windowFocused.value = it }
                view.viewTreeObserver.addOnWindowFocusChangeListener(observer)
                windowFocused.value = view.hasWindowFocus()
                onDispose {
                    if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(observer)
                }
            }
            val saveable = rememberSaveableStateHolder()
            val tabFocus = remember { PanelTabs.associate { it.first to FocusRequester() } }
            val catalog = LocalTvPlayerCatalog.current
            val showSheet = LocalTvCatalogSheet.current
            val closeFocus = remember { FocusRequester() }
            val availableTabs = PanelTabs.filterNot { (tab, _) ->
                (audio && (tab == TvPlayerPage.SUBTITLE || tab == TvPlayerPage.SETTINGS)) ||
                    (catalog == null && (tab == TvPlayerPage.STORY || tab == TvPlayerPage.SOURCES))
            }
            var requestedTab by remember { mutableStateOf<TvPlayerPage?>(null) }
            var positionPreview by remember(page) { mutableStateOf<PositionReadout?>(null) }
            LaunchedEffect(positionPreview) {
                if (positionPreview != null) {
                    delay(1250)
                    positionPreview = null
                }
            }
            BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
                val horizontal = tvPlayerSafeInset(maxWidth, safePercent, 35.dp)
                val bottom = tvPlayerSafeInset(maxHeight, safePercent, 28.dp)
                val subtitleSection = SubtitleSections.any { it.first == page }
                val tabPage = PanelTabs.firstOrNull { it.first == page }?.first
                val category = when {
                    subtitleSection -> TvPlayerPage.SUBTITLE
                    else -> tabPage ?: parentPage
                }
                val hasTabs = PanelTabs.any { it.first == category }
                LaunchedEffect(category, stayOnTab, windowFocused.value, child) {
                    if (stayOnTab && windowFocused.value && !child && hasTabs) {
                        withFrameNanos {}
                        tabFocus[category]?.requestFocus()
                    }
                }
                val panelWidth = (maxWidth - horizontal * 2).coerceAtLeast(0.dp)
                val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                // One group geometry for every tab and child. Only viewport/font changes resize it.
                val panelHeight = tvPanelHeight(maxHeight - bottom * 2, fontScale)
                val overlaySpec = LocalTvDisplay.current.resolvedOverlaySpec()
                val dismiss by rememberUpdatedState(if (child) ({ onBack("dialog-outside") }) else onClose)
                Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(panelHeight + bottom + 80.dp)
                    .graphicsLayer { alpha = if (positionPreview == null) (overlaySpec.scrimAlpha / 0.60f).coerceIn(0.28f, 1f) else 0f }
                    .background(PanelScrim))
                run {
                    val focus = remember(page, category, child) { TvPlayerPanelFocus(initialKey, onFocused,
                        page, depth, windowFocused,
                        if (child && !subtitleSection) FocusRequester() else tabFocus[category] ?: FocusRequester(),
                        startInBody = !stayOnTab)
                        .apply { hasSection = subtitleSection } }
                    val reducedMotion = LocalTvMotion.current.reduced
                    val panelEntrance = remember { Animatable(if (reducedMotion) 1f else 0f) }
                    LaunchedEffect(reducedMotion) {
                        if (reducedMotion) panelEntrance.snapTo(1f)
                        else panelEntrance.animateTo(1f, tween(durationMillis = 180))
                    }
                    Column(Modifier.align(Alignment.BottomStart).padding(start = horizontal, bottom = bottom)
                        .width(panelWidth).height(panelHeight)
                        .graphicsLayer {
                            val enter = panelEntrance.value
                            alpha = if (positionPreview == null) enter else 0f
                            translationY = (1f - enter) * 18.dp.toPx()
                        }
                        .tvOverlayGlassSurface(PanelSurface, PanelShape, overlaySpec, tintBrush = PanelWash)
                        .panelUserInput(focus)
                        .pointerInput(Unit) { detectTapGestures { } }) {
                        Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 12.dp, end = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (child && !subtitleSection && !hasTabs) TvPlaybackAction(
                                "返回上一页", Art.drawable.fileway_ic_arrow_back, { onBack("dialog-touch") },
                                focus.target(PanelBackKey, focus.initialKey == PanelBackKey,
                                    (if (!hasTabs) Modifier.focusRequester(focus.header) else Modifier)
                                        .focusProperties { down = focus.body }))
                            if (hasTabs) {
                                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())
                                    .focusRestorer { tabFocus[category] ?: FocusRequester.Default }.focusGroup(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    for ((index, item) in availableTabs.withIndex()) {
                                        val (tab, label) = item
                                        val current = category == tab
                                        TvPlayerPanelButton(if (tab == TvPlayerPage.QUEUE && catalog?.series == true) "选集" else label, current,
                                            onClick = {
                                                if (tab == TvPlayerPage.STORY) showSheet(TvCatalogSheet.STORY)
                                                else if (page != tab || child) onTab(tab, false) else focus.enterBody()
                                            },
                                            description = tab.title.takeIf { tab == TvPlayerPage.QUEUE && catalog?.series != true },
                                            pill = true,
                                            modifier = Modifier.focusRequester(tabFocus.getValue(tab))
                                                .onFocusChanged { state ->
                                                    if (state.isFocused) {
                                                        val movedByRemote = requestedTab == tab
                                                        requestedTab = null
                                                        if (BuildConfig.DEBUG) android.util.Log.d("FilewayTvPanelFocus",
                                                            "page=$page depth=$depth tab=$tab source=${if (movedByRemote) "remote-horizontal" else "focus-system"} pending=${focus.pending}")
                                                        if (!current && tab != TvPlayerPage.STORY && (movedByRemote || !focus.pending)) {
                                                            focus.claimFocus()
                                                            onTab(tab, true)
                                                        } else if (current && !focus.pending) {
                                                            focus.claimFocus()
                                                        }
                                                    }
                                                }
                                                .tvRemoteKeys { event ->
                                                    when (event.nativeKeyEvent.keyCode) {
                                                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                                                            if (event.nativeKeyEvent.repeatCount == 0) {
                                                                if (tab == TvPlayerPage.STORY) focus.header.requestFocus()
                                                                else focus.enterBody()
                                                            }
                                                            true
                                                        }
                                                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                                            val delta = if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                                                            if (index + delta == availableTabs.size || index + delta < 0) {
                                                                closeFocus.requestFocus()
                                                            } else availableTabs.getOrNull(index + delta)?.first?.let { next ->
                                                                if (BuildConfig.DEBUG) android.util.Log.d("FilewayTvPanelFocus",
                                                                    "page=$page depth=$depth source=remote-key key=${event.nativeKeyEvent.keyCode} from=$tab to=$next")
                                                                requestedTab = next
                                                                if (!tabFocus.getValue(next).requestFocus()) requestedTab = null
                                                            }
                                                            true
                                                        }
                                                        else -> false
                                                    }
                                                }
                                                .focusProperties { down = FocusRequester.Cancel })
                                    }
                                }
                            } else Text(page.title, Modifier.weight(1f), style = tvTextStyle(24, 32, FontWeight.Medium),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            TvPlaybackAction("关闭面板", Art.drawable.fileway_ic_close, onClose,
                                focus.target(PanelCloseKey, focus.initialKey == PanelCloseKey,
                                    (if (!hasTabs && !child) Modifier.focusRequester(focus.header) else Modifier)
                                        .focusRequester(closeFocus)
                                        .tvRemoteKeys { event ->
                                            when {
                                                hasTabs && event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> {
                                                    requestedTab = availableTabs.last().first
                                                    tabFocus.getValue(availableTabs.last().first).requestFocus()
                                                    true
                                                }
                                                hasTabs && event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                                    requestedTab = availableTabs.first().first
                                                    tabFocus.getValue(availableTabs.first().first).requestFocus()
                                                    true
                                                }
                                                else -> false
                                            }
                                        }.focusProperties { down = focus.body }))
                        }
                        Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(.75.dp).background(Color.White.copy(alpha = .13f)))
                        Row(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 20.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                            if (subtitleSection) Column(
                                Modifier.width(minOf(164.dp * fontScale, panelWidth * .26f)).fillMaxHeight()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0x45122024))
                                    .border(.75.dp, Color.White.copy(alpha = .09f), RoundedCornerShape(14.dp))
                                    .padding(8.dp)
                                    .verticalScroll(rememberScrollState()).focusGroup(),
                                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
                                SubtitleSections.forEachIndexed { index, (section, label) ->
                                    val current = page == section
                                    val enter = { if (current) focus.enterBody() else onSubtitleSection(section) }
                                    val key = tvSubtitleGroupKey(section)
                                    TvSubtitleRailButton(label, current, { enter() },
                                        modifier = focus.target(key, focus.initialKey == key,
                                            (if (current) Modifier.focusRequester(focus.section) else Modifier).fillMaxWidth()
                                                .focusProperties { if (index == 0) up = focus.header }
                                                .tvRemoteKeys { event ->
                                                    if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                                                        enter(); true
                                                    } else false
                                                }))
                                }
                            }
                            Column(Modifier.weight(1f).fillMaxHeight().focusRequester(focus.body).focusGroup()) {
                                if (child && hasTabs && !subtitleSection && page != TvPlayerPage.EXTERNAL && page != TvPlayerPage.LOCAL_SUBTITLE) Row(
                                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TvPlaybackAction("返回上一页", Art.drawable.fileway_ic_arrow_back,
                                        { onBack("dialog-touch") }, focus.target(PanelBackKey,
                                            focus.initialKey == PanelBackKey, Modifier.focusRequester(focus.header)
                                                .focusProperties {
                                                    up = tabFocus[category] ?: FocusRequester.Cancel
                                                    down = if (page == TvPlayerPage.APPEARANCE) focus.appearanceScale else focus.body
                                                }))
                                    Text(page.title, style = tvTextStyle(20, 28, FontWeight.Medium))
                                }
                                val preview = remember(page) { { value: PositionReadout? -> positionPreview = value } }
                                CompositionLocalProvider(LocalPositionPreview provides preview) {
                                    saveable.SaveableStateProvider(page.name) { content(focus) }
                                }
                            }
                        }
                    }
                }
                positionPreview?.let { value ->
                    // Keep focus and layout intact while the actual caption is visible on the video.
                    TvPlaybackFeedback(value.text, Modifier
                        .align(if (value.above) Alignment.TopCenter else Alignment.BottomCenter)
                        .padding(vertical = bottom + if (value.above) 56.dp else 8.dp))
                    Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { positionPreview = null } })
                }
                feedback()
            }
        }
    }
}

@Composable private fun tvPanelTabWidth(label: String): Dp {
    val density = LocalDensity.current
    val measure = rememberTextMeasurer()
    return remember(label, density, measure) {
        val width = with(density) { measure.measure(AnnotatedString(label), tvTextStyle(16, 23, FontWeight.Medium), maxLines = 1).size.width.toDp() }
        maxOf(66.dp, width + 30.dp)
    }
}

@Composable private fun TvPlayerTabVisual(
    label: String, selected: Boolean, focused: Boolean, hovered: Boolean,
) {
    // Material TV's minimum target does not center shorter custom content.
    // Own the 48dp hit area, then inset the visible surface equally.
    Box(Modifier.fillMaxWidth().height(48.dp).padding(vertical = 4.dp)
        .background(when {
            focused -> TvPlayerDesign.selected
            selected -> TvPlayerDesign.selected.copy(alpha = .78f)
            hovered -> TvPlayerDesign.raised
            else -> Color.Transparent
        }, PanelTabShape)
        .then(when {
            focused -> Modifier.border(1.5.dp, PanelFocus, PanelTabShape)
            selected -> Modifier.border(1.dp, TvPlayerDesign.accent.copy(alpha = .45f), PanelTabShape)
            else -> Modifier
        }),
        contentAlignment = Alignment.Center) {
        Text(label, style = tvTextStyle(16, 22, FontWeight.Medium),
            color = when {
                focused -> TvPlayerDesign.text
                selected -> TvPlayerDesign.accent
                hovered -> TvPlayerDesign.text
                else -> TvPlayerDesign.secondary
            },
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable private fun TvSubtitleRailButton(
    label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(10.dp)
    Button(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier.height(44.dp)
            .border(
                when {
                    focused -> 1.5.dp
                    selected -> .75.dp
                    else -> 0.dp
                },
                when {
                    focused -> PanelFocus
                    selected -> TvPlayerDesign.accent.copy(alpha = .55f)
                    else -> Color.Transparent
                },
                shape,
            )
            .hoverable(interaction)
            .tvTouch(onClick, interaction = interaction)
            .semantics { this.selected = selected },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        border = ButtonDefaults.border(focusedBorder = Border.None),
        colors = ButtonDefaults.colors(
            containerColor = when {
                hovered -> TvPlayerDesign.raised
                selected -> TvPlayerDesign.selected
                else -> Color.Transparent
            },
            contentColor = if (selected) TvPlayerDesign.accent else TvPlayerDesign.secondary,
            focusedContainerColor = PanelFocus,
            focusedContentColor = PanelInk,
            pressedContainerColor = TvPlayerDesign.accent,
            pressedContentColor = PanelInk,
        ),
    ) {
        Box(Modifier.fillMaxSize().padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = tvTextStyle(15.5f, 21f, if (selected || focused) FontWeight.Medium else FontWeight.Normal),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable internal fun TvPlayerPanelButton(
    label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
    description: String? = null, pill: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val shape = if (pill) PanelTabShape else TvShape
    val width = if (pill) tvPanelTabWidth(label) else null
    Button(
        onClick = onClick, interactionSource = interaction,
        modifier = modifier.then(if (width != null) Modifier.width(width) else Modifier)
            .heightIn(min = 48.dp)
            .then(if (!pill) Modifier.border(2.dp, playerFocusColor(focused), TvShape) else Modifier)
            .hoverable(interaction).tvTouch(onClick, interaction = interaction, requestFocusOnTouch = !pill).semantics {
            this.selected = selected
            if (description != null) contentDescription = description
        },
        contentPadding = if (pill) PaddingValues(0.dp) else PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        border = ButtonDefaults.border(focusedBorder = Border.None),
        colors = ButtonDefaults.colors(
            containerColor = if (selected && !pill) TvPlayerDesign.raised else if (!pill && hovered) TvPlayerDesign.raised else Color.Transparent,
            contentColor = if (selected) Color.White else Color.White.copy(alpha = .82f),
            focusedContainerColor = if (pill) Color.Transparent else PanelFocus, focusedContentColor = PanelInk,
            pressedContentColor = PanelInk,
            pressedContainerColor = if (pill) Color.Transparent else PanelFocus,
        ),
    ) {
        if (pill) TvPlayerTabVisual(label, selected, focused, hovered)
        else Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f), style = tvTextStyle(18, 28, FontWeight.Medium),
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Start)
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                if (selected) Icon(painterResource(Art.drawable.fileway_ic_check), null, Modifier.size(20.dp),
                    tint = if (focused) PanelInk else TvPlayerDesign.accent)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable internal fun TvPlayerChoiceList(
    rows: List<TvPlayerRow>, focus: TvPlayerPanelFocus, modifier: Modifier = Modifier,
    afterLast: FocusRequester? = null,
    alignSelectedRow: Boolean = false,
    preferList: Boolean = true,
    quickTrack: Boolean = false,
) {
    val choices = remember(rows) { rows.filterIsInstance<TvPlayerRow.Choice>() }
    val first = choices.firstOrNull { it.enabled }?.key
    val last = choices.lastOrNull { it.enabled }?.key
    val preferred = choices.firstOrNull { it.enabled && it.key == focus.initialKey }?.key
        ?: choices.firstOrNull { it.enabled && it.selected }?.key ?: first
    val index = rows.indexOfFirst { it.key == preferred }
    val prefersChrome = !preferList || focus.initialKey?.let { it.startsWith("header/") || it.startsWith("group/") } == true
    // Common menus fit in the viewport. Mount them in the input frame rather
    // than paying for lazy prefetch, then waiting for a second focus pass.
    if (quickTrack && choices.size == rows.size && rows.size <= 8) {
        val speed = afterLast == null
        CompositionLocalProvider(LocalBringIntoViewSpec provides FullRowVisibility) {
            Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(if (speed) 2.dp else 6.dp)) {
                for (row in choices) key(row.key) {
                    TvPlayerChoiceRow(row, focus.target(row.key, row.key == preferred && !prefersChrome,
                        Modifier.focusProperties {
                            if (row.key == first) up = FocusRequester.Cancel
                            if (row.key == last) down = afterLast ?: FocusRequester.Cancel
                            left = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                        }), quickTrack = true)
                }
            }
        }
        return
    }
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = if (alignSelectedRow || quickTrack) index.coerceAtLeast(0) else 0)
    LaunchedEffect(index, focus.pending, prefersChrome) {
        if (index >= 0 && focus.pending && !prefersChrome) {
            snapshotFlow { scroll.layoutInfo.viewportSize.height }.first { it > 0 }
            if (scroll.layoutInfo.visibleItemsInfo.none { it.index == index }) scroll.scrollToItem(index)
        }
    }
    val listContent: LazyListScope.() -> Unit = {
        items(rows, key = { it.key }, contentType = { if (it is TvPlayerRow.Heading) "title" else "choice" }) { row ->
            when (row) {
                is TvPlayerRow.Heading -> Text(
                    row.title, Modifier.padding(start = 12.dp, top = 8.dp, bottom = 6.dp),
                    style = tvTextStyle(17, 23, FontWeight.Medium), color = Color.White.copy(alpha = .86f),
                )
                is TvPlayerRow.Choice -> TvPlayerChoiceRow(
                    row,
                    focus.target(row.key, row.key == preferred && !prefersChrome,
                        Modifier.focusProperties {
                            if (row.key == first && focus.hasHeader) up = focus.header
                            if (row.key == last && afterLast != null) down = afterLast
                            left = if (focus.hasSection) focus.section else FocusRequester.Cancel
                            right = FocusRequester.Cancel
                        }),
                    quickTrack = quickTrack,
                )
            }
        }
    }
    val visibility = if (alignSelectedRow || quickTrack) FullRowVisibility else LocalBringIntoViewSpec.current
    val fling = if (alignSelectedRow) rememberSnapFlingBehavior(scroll, SnapPosition.Start) else ScrollableDefaults.flingBehavior()
    CompositionLocalProvider(LocalBringIntoViewSpec provides visibility) {
        LazyColumn(modifier.fillMaxWidth(), state = scroll, contentPadding = PaddingValues(0.dp),
            verticalArrangement = Arrangement.spacedBy(if (quickTrack) 6.dp else 8.dp), flingBehavior = fling, content = listContent)
    }
}

// A fully visible row does not need to be repositioned by the TV focus pivot.
internal object FullRowVisibility : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
        containerSize <= 0 -> 0f
        size >= containerSize || offset < 0 -> offset
        offset + size > containerSize -> offset + size - containerSize
        else -> 0f
    }
}

@Composable internal fun TvPlayerChoiceRow(
    row: TvPlayerRow.Choice, modifier: Modifier = Modifier, trackWidth: Dp? = null, settingsRow: Boolean = false,
    quickTrack: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val titleStyle = tvTextStyle(16, 23, FontWeight.Medium)
    val detailStyle = tvTextStyle(14, 20).copy(fontFamily = row.fontFamily)
    val detailColor = if (focused) Color(0xFF344D49) else TvPlayerDesign.secondary
    Button(onClick = row.action, enabled = row.enabled, interactionSource = interaction,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)
            .focusProperties { canFocus = row.enabled }
            .hoverable(interaction, enabled = row.enabled).tvTouch(row.action, row.enabled, interaction)
            .semantics {
                if (row.selectable) selected = row.selected
                if (row.accessibilityDetail != null) contentDescription = "${row.title}，${row.accessibilityDetail}"
            },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
        shape = ButtonDefaults.shape(TvShape), scale = ButtonDefaults.scale(focusedScale = 1f),
        border = ButtonDefaults.border(focusedBorder = Border.None),
        colors = ButtonDefaults.colors(
            containerColor = when {
                hovered -> TvPlayerDesign.raised
                row.selected -> TvPlayerDesign.selected
                quickTrack -> Color.Transparent
                else -> Color.White.copy(alpha = .055f)
            },
            contentColor = TvPlayerDesign.text, focusedContentColor = PanelInk,
            focusedContainerColor = PanelFocus, pressedContentColor = PanelInk,
            pressedContainerColor = TvPlayerDesign.accent,
            disabledContainerColor = Color.Transparent, disabledContentColor = TvPlayerDesign.muted)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 38.dp).offset(y = (-1).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (row.icon != null) Icon(painterResource(row.icon), null, Modifier.size(24.dp))
            if (quickTrack) {
                val line = remember(row.title, row.supporting, row.value) { row.quickLine() }
                val text = remember(line, detailStyle.fontSize, detailColor) { line.text(detailStyle.fontSize, detailColor) }
                val marquee = (focused || hovered) && !LocalTvMotion.current.reduced
                Text(text, Modifier.weight(1f).then(if (marquee) Modifier.basicMarquee() else Modifier),
                    style = titleStyle, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            } else if (trackWidth != null) {
                val measure = rememberTextMeasurer()
                val contentWidth = with(LocalDensity.current) { (trackWidth - 60.dp).toPx() }
                val detail = row.value
                val density = LocalDensity.current
                val inline = remember(row.title, row.supporting, detail, measure, titleStyle, detailStyle, contentWidth, density) {
                    row.supporting.isNullOrBlank() && detail != null &&
                        measure.measure(row.title, titleStyle, maxLines = 1).size.width +
                        measure.measure(detail, detailStyle, maxLines = 1).size.width +
                        with(density) { 12.dp.toPx() } <= contentWidth
                }
                val marquee = (focused || hovered) && !LocalTvMotion.current.reduced
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (inline) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(row.title, Modifier.alignByBaseline(), style = titleStyle, maxLines = 1)
                            Text(detail.orEmpty(), Modifier.alignByBaseline(), style = detailStyle, color = detailColor, maxLines = 1)
                        }
                    } else {
                        Text(row.title, if (marquee) Modifier.basicMarquee() else Modifier,
                            style = titleStyle, maxLines = if (LocalTvMotion.current.reduced) 2 else 1,
                            overflow = TextOverflow.Ellipsis)
                        listOfNotNull(row.supporting, detail).takeIf { it.isNotEmpty() }?.let {
                            Text(it.joinToString(" · "), style = detailStyle, color = detailColor,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            } else if (settingsRow) {
                Text(row.title, Modifier.weight(1f).alignByBaseline(), style = titleStyle,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                row.value?.let {
                    Text(it, Modifier.widthIn(max = 132.dp).alignByBaseline(),
                        style = tvTextStyle(18, 28).copy(fontFeatureSettings = "tnum"),
                        textAlign = TextAlign.End, color = detailColor, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }
            } else {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.title, if (focused) Modifier.basicMarquee() else Modifier,
                        style = titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    row.supporting?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = detailStyle, color = detailColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                row.value?.takeIf { it.isNotBlank() }?.let {
                    Text(it, Modifier.widthIn(max = 132.dp), style = tvTextStyle(18, 24).copy(fontFeatureSettings = "tnum"),
                        textAlign = TextAlign.End, color = detailColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                when {
                    row.selectable && row.selected -> Icon(painterResource(Art.drawable.fileway_ic_check), null, Modifier.size(20.dp),
                        tint = if (focused) PanelInk else TvPlayerDesign.accent)
                    row.destination -> Icon(painterResource(Art.drawable.fileway_ic_expand_more), null, Modifier.size(20.dp).rotate(-90f), tint = detailColor)
                }
            }
        }
    }
}

/** Pointer and D-pad share the live range; the last value always reaches the existing callback. */
@Composable internal fun TvPlayerRange(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float, format: (Float) -> String,
    modifier: Modifier = Modifier, expandTrack: Boolean = false, accelerate: Boolean = false,
    previewOverVideo: Boolean = false,
    trackHeight: Dp = 48.dp, boundsGap: Dp = 8.dp,
    boundsStyle: androidx.compose.ui.text.TextStyle = tvTextStyle(16, 24),
    onCommit: (Float) -> Unit,
) {
    val previewPosition = LocalPositionPreview.current
    var preview by remember { mutableStateOf<Float?>(null) }
    var focused by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val commit by rememberUpdatedState(onCommit)
    val currentValue by rememberUpdatedState(value)
    val scope = rememberCoroutineScope()
    var heldKey by remember { mutableIntStateOf(KeyEvent.KEYCODE_UNKNOWN) }
    var repeatJob by remember { mutableStateOf<Job?>(null) }
    val shown = preview ?: value
    LaunchedEffect(value, dragging, preview) {
        val pending = preview ?: return@LaunchedEffect
        if (dragging) return@LaunchedEffect
        if (kotlin.math.abs(pending - value) >= step / 2) delay(if (accelerate) 800L else 180L)
        preview = null
    }
    fun snap(next: Float): Float {
        val bounded = next.coerceIn(range)
        return (range.start + ((bounded - range.start) / step).roundToInt() * step).coerceIn(range)
    }
    fun set(next: Float) {
        val bounded = snap(next)
        if (bounded == (preview ?: currentValue)) return
        preview = bounded
        commit(bounded)
    }
    fun stopRepeat() {
        repeatJob?.cancel()
        repeatJob = null
        heldKey = KeyEvent.KEYCODE_UNKNOWN
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { stopRepeat(); dragging = false; preview = null }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); repeatJob?.cancel() }
    }
    val span = range.endInclusive - range.start
    val trackInset = if (expandTrack) 12.dp else 10.dp
    val trackShape = TvShape
    @Composable fun Track(trackWidth: Modifier) {
        val trackBg = if (focused) PanelInk.copy(alpha = .25f) else Color.White.copy(alpha = .22f)
        val trackFg = if (focused) PanelInk else TvPlayerDesign.accent
        Canvas(
            modifier.then(trackWidth).height(trackHeight)
                .onFocusChanged {
                    focused = it.isFocused
                    if (!focused) {
                        stopRepeat()
                        if (previewOverVideo) previewPosition(null)
                    }
                }
                .background(if (focused) PanelFocus else Color.Transparent, trackShape)
                .pointerInput(range) {
                    detectTapGestures { point ->
                        val inset = trackInset.toPx()
                        val fraction = ((point.x - inset) / (size.width - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, 1f)
                        set(range.start + span * fraction)
                    }
                }
                .pointerInput(range) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragging = true },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val inset = trackInset.toPx()
                            val fraction = ((change.position.x - inset) / (size.width - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, 1f)
                            set(range.start + span * fraction)
                        },
                        onDragEnd = { dragging = false; preview?.let(commit) },
                        onDragCancel = { dragging = false; preview = null },
                    )
                }
                .then(if (accelerate) Modifier.onPreviewKeyEvent { event ->
                    val key = event.nativeKeyEvent
                    val direction = when (key.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> -1
                        KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                        else -> return@onPreviewKeyEvent false
                    }
                    if (key.action == KeyEvent.ACTION_UP) {
                        if (heldKey == key.keyCode) stopRepeat()
                    } else if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) {
                        stopRepeat()
                        heldKey = key.keyCode
                        set((preview ?: currentValue) + direction * step)
                        val started = SystemClock.uptimeMillis()
                        repeatJob = scope.launch {
                            delay(380)
                            while (true) {
                                val elapsed = SystemClock.uptimeMillis() - started
                                val multiplier = when {
                                    elapsed >= 1_800 -> 10
                                    elapsed >= 700 -> 5
                                    else -> 1
                                }
                                set((preview ?: currentValue) + direction * step * multiplier)
                                delay(85)
                            }
                        }
                    }
                    true
                } else Modifier.tvRemoteKeys { event ->
                    val key = event.nativeKeyEvent
                    val direction = when (key.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> -1
                        KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                        else -> 0
                    }
                    if (direction != 0) {
                        val next = (preview ?: currentValue) + direction * step
                        set(next)
                        if (previewOverVideo) {
                            val position = next.coerceIn(range)
                            previewPosition(PositionReadout("$label  ${format(position)}", position > -.5f))
                        }
                    } else if (previewOverVideo) previewPosition(null)
                    direction != 0
                })
                .semantics {
                    contentDescription = label
                    stateDescription = format(shown)
                    progressBarRangeInfo = ProgressBarRangeInfo(shown, range,
                        steps = if (accelerate) ((span / step).roundToInt() - 1).coerceAtLeast(0) else 0)
                    setProgress { target -> if (target.isFinite()) { set(target); true } else false }
                }
                .focusable().padding(horizontal = trackInset),
        ) {
            drawMediaProgressTrack((shown - range.start) / span,
                trackBg,
                trackFg,
                thickness = if (focused) 4.dp else 3.dp, thumbRadius = if (focused || dragging) 6.dp else 4.dp)
        }
    }
    if (expandTrack) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(boundsGap)) {
            Track(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(horizontal = trackInset), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(format(range.start), style = boundsStyle, color = TvPlayerDesign.secondary)
                Text(format(range.endInclusive), style = boundsStyle, color = TvPlayerDesign.secondary)
            }
        }
    } else {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(if (focused) PanelFocus else Color.White.copy(alpha = .075f), TvShape).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = tvTextStyle(16, 23, FontWeight.Medium), maxLines = 1,
                color = if (focused) PanelInk else TvPlayerDesign.text)
            Track(Modifier.weight(1f))
            Text(format(shown), style = tvTextStyle(15, 22).copy(fontFeatureSettings = "tnum"), maxLines = 1,
                color = if (focused) PanelInk else TvPlayerDesign.text)
        }
    }
}
