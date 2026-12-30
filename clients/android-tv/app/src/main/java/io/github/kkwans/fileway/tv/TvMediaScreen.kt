package io.github.kkwans.fileway.tv

import android.view.KeyEvent as AndroidKey
import androidx.media3.common.C
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.tv.material3.*
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.medialibrary.MediaArtwork
import io.github.kkwans.nasfilebrowser.app.MediaKind
import io.github.kkwans.nasfilebrowser.app.mediaKind
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.player.*
import kotlinx.coroutines.*
import kotlin.math.roundToInt

private val subtitlePages = setOf(
    TvPlayerPage.SUBTITLE, TvPlayerPage.SUBTITLE_SOURCE, TvPlayerPage.SUBTITLE_ADJUST,
    TvPlayerPage.EXTERNAL, TvPlayerPage.LOCAL_SUBTITLE, TvPlayerPage.APPEARANCE, TvPlayerPage.SYNC, TvPlayerPage.FONT,
)

private data class TvPlaybackIssue(val message: String, val page: TvPlayerPage? = null, val seek: Boolean = false) {
    fun belongsTo(activePage: TvPlayerPage) =
        page == activePage || (page == TvPlayerPage.SUBTITLE && activePage in subtitlePages)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable fun TvMediaScreen(model: TvModel) {
    val state by model.media.state.collectAsStateWithLifecycle()
    val file = state.file ?: return
    if (file.mediaKind() == MediaKind.IMAGE) { TvImageScreen(model); return }
    val player by model.media.player.state.collectAsStateWithLifecycle()
    val interfaceState by model.state.collectAsStateWithLifecycle()
    val cache by model.media.cache.state.collectAsStateWithLifecycle()
    val textAppearance by model.media.subtitleAppearance.collectAsStateWithLifecycle()
    val audio = file.mediaKind() == MediaKind.AUDIO
    val iconOnly = !audio && interfaceState.pauseInfoMode == TvPauseInfoMode.ICON_ONLY
    val mediaEpoch = state.mediaEpoch
    val layout = LocalTvLayout.current
    val catalog = rememberTvPlayerCatalog(model, mediaEpoch, !state.busy && state.error == null)
    val hud = remember(mediaEpoch) { TvHudFocus() }
    var story by remember(mediaEpoch) { mutableStateOf(false) }
    var sheetMenu by remember(mediaEpoch) { mutableStateOf(false) }
    val sheet = TvCatalogSheet.STORY.takeIf { story && !sheetMenu && catalog != null }
    val side = sheet == TvCatalogSheet.STORY
    val series = catalog?.series == true
    val sequence = series || (state.queue?.items?.size ?: 0) > 1
    val notices = listOf(state.subtitleNotice, player.subtitleFontNotice, state.notice,
        if (sheet == null && catalog?.switching == false && !catalog.loading) catalog.error else null)
    var previousNotices by remember(mediaEpoch) { mutableStateOf<List<String?>>(emptyList()) }
    var transientNotice by remember(mediaEpoch) { mutableStateOf<String?>(null) }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(mediaEpoch, notices) {
        val newNotice = notices.indices.firstNotNullOfOrNull { index ->
            notices[index]?.takeIf { it != previousNotices.getOrNull(index) }
        }
        previousNotices = notices
        if (newNotice != null) transientNotice = newNotice
        else if (transientNotice !in notices) transientNotice = null
    }
    var lastTrackOperation by remember(mediaEpoch) { mutableStateOf<TvPlayerPage?>(null) }
    val operationIssue = remember(mediaEpoch, player.operationError) {
        player.operationError?.let { message ->
            val page = when {
                message.contains("字幕") -> TvPlayerPage.SUBTITLE
                message.contains("音轨") -> TvPlayerPage.AUDIO
                message == "轨道已变化，请重新选择" -> lastTrackOperation
                else -> null
            }
            TvPlaybackIssue(message, page)
        }
    }
    val issues = listOfNotNull(
        state.subtitleError?.let { TvPlaybackIssue(it, TvPlayerPage.SUBTITLE) },
        player.seekError?.let { TvPlaybackIssue(it, seek = true) },
        operationIssue,
    ).distinct()
    val dismissedIssues = remember(mediaEpoch) { mutableStateListOf<TvPlaybackIssue>() }
    LaunchedEffect(issues) { dismissedIssues.retainAll(issues.toSet()) }
    var controls by remember(mediaEpoch) { mutableStateOf(audio) }
    var exitPrompt by remember(mediaEpoch) { mutableStateOf(false) }
    val pages = remember(mediaEpoch) { mutableStateListOf<TvPlayerPage>() }
    val panel = pages.lastOrNull().takeIf { sheet == null }
    var stayOnTab by remember(mediaEpoch) { mutableStateOf(false) }
    var quickPanel by remember(mediaEpoch) { mutableStateOf(false) }
    var quickOrigin by remember(mediaEpoch) { mutableStateOf<TvPlayerPage?>(null) }
    val quickAnchors = remember(mediaEpoch) { mutableStateMapOf<TvPlayerPage, Rect>() }
    var returnToHud by remember(mediaEpoch) { mutableStateOf(false) }
    val focusMemory = remember(mediaEpoch) { mutableMapOf<TvPlayerPage, String>() }
    var restoring by remember(mediaEpoch) { mutableStateOf(false) }
    var browserBack by remember(mediaEpoch) { mutableStateOf<(() -> Unit)?>(null) }
    var controlsHeight by remember{mutableFloatStateOf(0f)}
    var pulse by remember { mutableIntStateOf(0) }
    var pointerHeld by remember(mediaEpoch) { mutableStateOf(false) }
    var seekState by remember(mediaEpoch) { mutableStateOf(TvSeekAccumulator()) }
    val seekTarget = seekState.pendingTargetMs
    val seekFeedback = seekState.cue
    var draggingTimeline by remember(mediaEpoch) { mutableStateOf(false) }
    var seekPulse by remember { mutableIntStateOf(0) }
    val resize by model.media.ratioIndex.collectAsStateWithLifecycle()
    val stage = remember { FocusRequester() }
    val play = hud.play
    val timeline = hud.timeline
    var returnToTimeline by remember(mediaEpoch) { mutableStateOf(false) }
    val pauseAction = remember { FocusRequester() }
    var resumePending by remember(mediaEpoch, player.mediaGeneration) { mutableStateOf(false) }
    val playbackError = state.error ?: player.error.takeUnless { state.busy }
    val paused = !audio && !state.busy && playbackError == null && !player.ended &&
        !player.playing && (player.firstFrameRendered || player.durationMs > 0) &&
        (!model.media.player.playWhenReady || resumePending)
    LaunchedEffect(paused, player.ended, iconOnly) {
        if ((paused || player.ended) && !resumePending && panel == null && sheet == null) {
            controls = !paused || !iconOnly
            returnToTimeline = false
            if (controls && hud.lastAction != null) {
                withFrameNanos {}
                if (controls && pages.isEmpty() && !story) runCatching { play.requestFocus() }
            }
        }
    }
    LaunchedEffect(player.playing, player.ended, playbackError, model.media.player.wantsPlay) {
        if (player.playing || player.ended || playbackError != null || !model.media.player.wantsPlay) resumePending = false
    }
    fun togglePlayback() {
        if (resumePending) return
        if (paused) resumePending = true
        else if (!audio && !iconOnly) controls = true
        exitPrompt = false
        model.media.togglePlayback()
        pulse++
    }
    val toggleLatest by rememberUpdatedState(::togglePlayback)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mediaEpoch) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                exitPrompt = false
                seekState = seekState.cleared()
                seekPulse++
                resumePending = false
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(player.mediaGeneration, resize) {
        withFrameNanos {}
        model.media.player.resizeMode(listOf(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_FILL,
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM)[resize])
    }
    val retry = remember { FocusRequester() }
    val actions = hud.pages
    var trigger by remember(mediaEpoch) { mutableStateOf<FocusRequester?>(null) }
    fun showPanel(page: TvPlayerPage, quick: Boolean = false, origin: FocusRequester? = null) {
        if (story) sheetMenu = true
        browserBack = null
        focusMemory.clear()
        stayOnTab = false
        pages.clear()
        pages.add(page)
        quickPanel = quick
        quickOrigin = null
        if (!story) {
            returnToHud = controls
            trigger = if (returnToHud) origin ?: actions.getValue(if (quick) page else TvPlayerPage.SETTINGS) else null
        }
        exitPrompt = false
        pulse++
    }
    fun showSheet(target: TvCatalogSheet, origin: FocusRequester? = null) {
        if (catalog == null) return
        when (target) {
            TvCatalogSheet.EPISODES -> showPanel(TvPlayerPage.QUEUE, origin = origin)
            TvCatalogSheet.SOURCES -> showPanel(TvPlayerPage.SOURCES, origin = origin)
            TvCatalogSheet.STORY -> {
                if (!story && pages.isEmpty()) {
                    returnToHud = controls
                    trigger = origin
                }
                story = true
                sheetMenu = false
                exitPrompt = false
                pulse++
            }
        }
    }
    fun navigatePanel(page: TvPlayerPage) {
        browserBack = null
        stayOnTab = false
        if (quickPanel) {
            quickOrigin = pages.firstOrNull()
            quickPanel = false
            pages.clear()
        }
        pages.add(page)
        if (BuildConfig.DEBUG) android.util.Log.d("FilewayTvPanelFocus", "action=navigate page=$page depth=${pages.size}")
        pulse++
    }
    fun switchPanelTab(page: TvPlayerPage, keepTabFocus: Boolean) {
        val current = pages.lastOrNull()
        if (current == page && pages.size == 1) return
        if (keepTabFocus && page == TvPlayerPage.SUBTITLE && current in subtitlePages) return
        browserBack = null
        stayOnTab = keepTabFocus
        pages.clear()
        pages.add(page)
        if (BuildConfig.DEBUG) android.util.Log.d("FilewayTvPanelFocus",
            "action=switch-tab page=$page depth=${pages.size} keepTabFocus=$keepTabFocus")
        pulse++
    }
    fun selectSubtitleSection(page: TvPlayerPage) {
        browserBack = null
        stayOnTab = false
        while (pages.size > 1) pages.removeAt(pages.lastIndex)
        if (page == TvPlayerPage.SUBTITLE) {
            // An explicit group activation enters the choices; Back restores the group itself.
            if (focusMemory[page]?.startsWith("group/") == true) focusMemory.remove(page)
        } else {
            focusMemory[TvPlayerPage.SUBTITLE] = tvSubtitleGroupKey(page)
            if (focusMemory[page]?.startsWith("group/") == true) focusMemory.remove(page)
            pages.add(page)
        }
        pulse++
    }
    fun closePanel() {
        browserBack = null
        pages.clear()
        sheetMenu = false
        controls = returnToHud
        restoring = controls
        quickPanel = false
        quickOrigin = null
        pulse++
    }
    fun closeSheet() {
        story = false
        if (pages.isEmpty()) closePanel()
    }
    LaunchedEffect(catalog) {
        if (catalog == null && (story || panel == TvPlayerPage.SOURCES)) {
            story = false
            closePanel()
            trigger = actions.getValue(TvPlayerPage.INFO)
        }
    }
    fun traceBack(source: String, action: String) {
        if (BuildConfig.DEBUG) android.util.Log.d("FilewayTvBack",
            "source=$source action=$action panel=${pages.lastOrNull()?.name ?: "none"} depth=${pages.size} hud=$controls exitPrompt=$exitPrompt")
    }
    fun backPanel(source: String) {
        transientNotice = null
        val browser = browserBack
        when {
            pages.isEmpty() -> traceBack(source, "dialog-already-closed")
            browser != null -> { traceBack(source, "parent-directory"); browser() }
            pages.size > 1 -> {
                traceBack(source, "parent-page")
                stayOnTab = false
                pages.removeAt(pages.lastIndex)
                pulse++
            }
            quickOrigin != null -> {
                pages.clear()
                pages.add(requireNotNull(quickOrigin))
                quickOrigin = null
                stayOnTab = false
                quickPanel = true
                pulse++
            }
            else -> { traceBack(source, if (returnToHud) "restore-hud" else "return-to-video"); closePanel() }
        }
    }
    fun back(source: String) {
        transientNotice = null
        when {
            sheet != null -> closeSheet()
            pages.isNotEmpty() -> backPanel(source)
            controls -> { traceBack(source, "hide-hud"); controls = false; exitPrompt = false }
            exitPrompt -> { traceBack(source, "exit-player"); model.media.close() }
            else -> { traceBack(source, "arm-exit"); exitPrompt = true }
        }
    }
    BackHandler { back("activity-dispatcher") }
    LaunchedEffect(exitPrompt) { if(exitPrompt) { delay(2000);exitPrompt=false } }
    LaunchedEffect(textAppearance, player.mediaGeneration) {
        model.media.player.textSubtitleAppearance(textAppearance)
    }
    val playEnabled = !state.busy || state.compatible && player.durationMs > 0
    val hudVisible = controls && sheet == null && (panel == null || quickPanel) && state.error == null && player.error == null
    val switching = catalog?.switching == true
    val busyFeedback = key(mediaEpoch) {
        delayedPlayerFeedback(switching || state.busy || ((player.waitingForBuffer || player.seeking) && player.seekError == null),
            player.mediaGeneration, seekPulse)
    }
    val waitingForSeek = seekTarget == null && (state.busy || player.seeking || player.waitingForBuffer)
    val visibleSeek = seekFeedback?.takeIf { player.seekError == null && !exitPrompt && !switching }
        ?.copy(waiting = waitingForSeek && busyFeedback)
    val centerSeekFeedback = visibleSeek != null && !hudVisible
    val subtitleLoading = key(mediaEpoch) {
        delayedPlayerFeedback(state.subtitleLoading || player.subtitleLoading, player.mediaGeneration, 0)
    }
    val activeIssue = issues.firstOrNull { it !in dismissedIssues }
    val recovery = activeIssue.takeIf { sheet == null && panel == null && playbackError == null && !exitPrompt && !state.busy }
    val panelIssues = if (panel == null) emptyList() else issues.filter {
        it.belongsTo(panel)
    }
    val otherPanelIssue = panel?.let { current ->
        issues.firstOrNull { it !in dismissedIssues && !it.belongsTo(current) }
    }
    LaunchedEffect(controls, player.playing, panel, sheet, recovery, pointerHeld, pulse, interfaceState.controlsTimeoutSeconds, visibleSeek != null) {
        if (controls && !pointerHeld && player.playing && sheet == null && panel == null && recovery == null && !audio && visibleSeek == null) {
            delay(interfaceState.controlsTimeoutSeconds * 1000L)
            controls = false
        }
    }
    val subtitleLoadingInline = panel == TvPlayerPage.SUBTITLE || panel == TvPlayerPage.EXTERNAL ||
        panel == TvPlayerPage.LOCAL_SUBTITLE
    val standaloneSubtitleLoading = subtitleLoading && !subtitleLoadingInline
    val noticeVisible = transientNotice != null && playbackError == null &&
        !exitPrompt && recovery == null && otherPanelIssue == null &&
        !busyFeedback && !centerSeekFeedback && !standaloneSubtitleLoading
    LaunchedEffect(mediaEpoch, transientNotice, noticeVisible) {
        if (noticeVisible) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(3_000, containsText = true, containsControls = true) ?: 3_000)
            transientNotice = null
        }
    }
    val pauseVisible = paused && !hudVisible && sheet == null && panel == null && !exitPrompt && !busyFeedback && !centerSeekFeedback &&
        !noticeVisible && recovery == null && !subtitleLoading
    LaunchedEffect(mediaEpoch, hudVisible, panel, sheet, playbackError, pauseVisible, recovery) {
        if (panel != null || sheet != null || recovery != null) return@LaunchedEffect
        withFrameNanos {}
        when {
            !state.busy && playbackError != null -> retry.requestFocus()
            hudVisible -> {
                val fallback = if (playEnabled) play else actions.getValue(TvPlayerPage.SETTINGS)
                val target = when {
                    returnToTimeline && model.media.canSeek -> timeline
                    restoring -> trigger ?: fallback
                    else -> fallback
                }
                if (!runCatching { target.requestFocus() }.getOrDefault(false)) fallback.requestFocus()
                returnToTimeline = false
                restoring = false
            }
            pauseVisible -> pauseAction.requestFocus()
            else -> stage.requestFocus()
        }
    }
    val sharedFeedback: @Composable BoxScope.() -> Unit = {
        when {
            panel != null && playbackError != null && !state.busy -> TvPlaybackFeedback(
                playbackError, Modifier.align(Alignment.Center))
            busyFeedback -> TvPlaybackWaiting(
                if (switching) "正在切换分集" else if (state.busy) "正在准备播放" else if (player.seeking) "正在跳转" else "正在缓冲",
                Modifier.align(Alignment.Center))
            otherPanelIssue != null -> TvPlaybackFeedback(otherPanelIssue.message, Modifier.align(Alignment.Center))
            standaloneSubtitleLoading -> TvSubtitleStatus(state.subtitleLoadDetail,
                model.media.player.subtitleReadProgress.takeIf { player.subtitleLoading }, Modifier.align(Alignment.Center))
            noticeVisible -> TvPlaybackNotice(transientNotice.orEmpty(), { transientNotice = null },
                Modifier.align(Alignment.Center))
        }
    }
    LaunchedEffect(mediaEpoch, model) {
        model.media.remoteSeeks.collect { (epoch, cue) ->
            if (epoch == mediaEpoch && model.media.controlEpoch == mediaEpoch) {
                seekState = TvSeekAccumulator(originMs = cue.origin, pendingTargetMs = null, cue = cue)
                seekPulse++
                exitPrompt = false
            }
        }
    }
    LaunchedEffect(mediaEpoch, seekPulse) {
        val target = seekTarget ?: return@LaunchedEffect
        delay(480)
        if (model.media.controlEpoch != mediaEpoch) return@LaunchedEffect
        model.media.seek(target, previewed = true)
        seekState = seekState.committed()
    }
    LaunchedEffect(mediaEpoch, seekPulse, waitingForSeek, seekTarget != null, player.seekError, playbackError) {
        if (seekFeedback == null) return@LaunchedEffect
        if (player.seekError != null || playbackError != null) {
            seekState = seekState.cleared()
            return@LaunchedEffect
        }
        if (seekTarget != null || waitingForSeek) return@LaunchedEffect
        delay(1_050)
        seekState = seekState.cleared()
    }
    fun seekDirect(target: Long) {
        if (!model.media.canSeek) return
        val live = model.media.sourcePosition()
        val next = seekState.jumpTo(target, live, state.sourceDurationMs)
        seekState = next
        model.media.seek(next.cue!!.target, previewed = true)
        seekPulse++
        exitPrompt = false
        pulse++
    }
    val requestSeek: (Long) -> Unit = { delta ->
        if (model.media.canSeek) {
            seekState = seekState.step(delta, model.media.sourcePosition(), state.sourceDurationMs)
            seekPulse++
            exitPrompt = false
            pulse++
        }
    }
    fun travel(delta: Int) {
        when {
            series -> catalog?.move(delta)
            sequence -> model.media.navigateQueue(delta)
            else -> requestSeek(delta * interfaceState.seekStepSeconds * 1000L)
        }
    }
    fun available(delta: Int) = when {
        series -> catalog?.canMove(delta) == true
        !sequence -> model.media.canSeek
        delta < 0 -> state.queue?.hasPrevious == true
        else -> state.queue?.hasNext == true
    }
    val timelineClearance = if (visibleSeek != null || draggingTimeline) 48.dp else 14.dp
    val bottomInset = with(LocalDensity.current) {
        when {
            side || audio -> 0
            hudVisible -> (controlsHeight + timelineClearance.toPx()).roundToInt()
            else -> 0
        }
    }
    // The HUD and story share confirmed selections. Position and buffer ticks do not change their labels.
    val showSelections = hudVisible || side
    val currentAudio = when {
        !showSelections -> null
        state.compatible && state.sourceAudioOff -> "关闭"
        state.compatible -> remember(state.sourceAudio, state.selectedSourceAudio) {
            state.sourceAudio.firstOrNull { it.index == state.selectedSourceAudio }
                ?.let { tvTrackTitle(it.title, it.language) }
        }
        player.selectedAudio == -1 && player.audio.isNotEmpty() -> "关闭"
        else -> remember(player.audio, player.selectedAudio) {
            player.audio.firstOrNull { it.id == player.selectedAudio }?.let { tvTrackTitle(it.title, it.language) }
        }
    }
    val currentSubtitle = if (showSelections) {
        remember(state.sourceText, state.selectedSourceSubtitle, player.subtitles, player.selectedSubtitle) {
            state.sourceText.firstOrNull { it.index == state.selectedSourceSubtitle }
                ?.let { tvTrackTitle(it.title, it.language) }
                ?: player.subtitles.firstOrNull { it.id >= 0 && it.id == player.selectedSubtitle }
                    ?.let { tvTrackTitle(it.title, it.language) }
        }
    } else null
    val quality = if (showSelections && catalog?.accessible == true && !state.busy) {
        remember(player.width, player.height, player.sourceDynamicRange, catalog.quality) {
            tvSourceQuality(player.width, player.height, catalog.quality, player.sourceDynamicRange)
        }
    } else null
    Box(Modifier.fillMaxSize().background(if (side) TvRibbonColors.background else Color.Black).focusRequester(stage)
        .focusProperties { canFocus = sheet == null && panel == null && recovery == null && !hudVisible }
        // Back has one owner: Activity's dispatcher (also used by the phone remote).
        // A separate key-up callback here can hide the HUD and then arm exit for the same press.
        .tvRemoteKeys { event ->
        if (sheet != null || panel != null || recovery != null || playbackError != null || event.nativeKeyEvent.keyCode == AndroidKey.KEYCODE_BACK) return@tvRemoteKeys false
        run {
            pulse++
            if (event.nativeKeyEvent.keyCode != AndroidKey.KEYCODE_ESCAPE) exitPrompt = false
            when(event.nativeKeyEvent.keyCode) {
                AndroidKey.KEYCODE_SPACE, AndroidKey.KEYCODE_MEDIA_PLAY_PAUSE -> { if(event.nativeKeyEvent.repeatCount==0)togglePlayback(); true }
                AndroidKey.KEYCODE_MEDIA_PLAY -> { if(!model.media.player.playWhenReady) togglePlayback(); true }
                AndroidKey.KEYCODE_MEDIA_PAUSE -> { model.media.player.pause(); true }
                AndroidKey.KEYCODE_MEDIA_NEXT -> { if (event.nativeKeyEvent.repeatCount == 0) travel(1); true }
                AndroidKey.KEYCODE_MEDIA_PREVIOUS -> { if (event.nativeKeyEvent.repeatCount == 0) travel(-1); true }
                AndroidKey.KEYCODE_MEDIA_FAST_FORWARD -> {requestSeek(tvSeekDelta(event.nativeKeyEvent,interfaceState.seekStepSeconds));true}
                AndroidKey.KEYCODE_MEDIA_REWIND -> {requestSeek(-tvSeekDelta(event.nativeKeyEvent,interfaceState.seekStepSeconds));true}
                AndroidKey.KEYCODE_DPAD_LEFT -> if(!controls){requestSeek(-tvSeekDelta(event.nativeKeyEvent,interfaceState.seekStepSeconds));true}else false
                AndroidKey.KEYCODE_DPAD_RIGHT -> if(!controls){requestSeek(tvSeekDelta(event.nativeKeyEvent,interfaceState.seekStepSeconds));true}else false
                AndroidKey.KEYCODE_DPAD_UP -> if (!controls) { showPanel(TvPlayerPage.QUEUE); true } else false
                AndroidKey.KEYCODE_DPAD_DOWN -> if (!controls) { returnToTimeline = true; controls = true; true } else false
                AndroidKey.KEYCODE_MENU -> { showPanel(TvPlayerPage.SETTINGS); true }
                AndroidKey.KEYCODE_INFO -> { showPanel(TvPlayerPage.INFO, origin = actions.getValue(TvPlayerPage.INFO)); true }
                AndroidKey.KEYCODE_ESCAPE -> { if (event.nativeKeyEvent.repeatCount == 0) back("keyboard"); true }
                AndroidKey.KEYCODE_DPAD_CENTER, AndroidKey.KEYCODE_ENTER, AndroidKey.KEYCODE_NUMPAD_ENTER, AndroidKey.KEYCODE_BUTTON_A -> {
                    if (controls) false else {
                        if (event.nativeKeyEvent.repeatCount == 0) {
                            val nativePlayer = model.media.player
                            val before = if (BuildConfig.DEBUG) "${nativePlayer.wantsPlay}/${nativePlayer.state.value.playing}" else null
                            togglePlayback()
                            if (before != null) android.util.Log.d("FilewayTvInput",
                                "hidden toggle wantsPlay/playing $before -> ${nativePlayer.wantsPlay}/${nativePlayer.state.value.playing}")
                        }
                        true
                    }
                }
                else -> false
            }
        }
    }.pointerInput(mediaEpoch, sheet, panel, playbackError) {
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    pointerHeld = event.changes.any { it.pressed }
                    if (event.type == PointerEventType.Move && event.changes.any { it.type == PointerType.Mouse } &&
                        sheet == null && panel == null && playbackError == null) {
                        pulse++
                        controls = true
                        exitPrompt = false
                    }
                }
            }
        } finally {
            pointerHeld = false
        }
    }.focusable()) {
        if (!audio) AndroidView(
            factory = { context -> PlayerViewport(context).also(model.media.player::attach) },
            modifier = if (side) Modifier.align(Alignment.CenterStart).padding(start = layout.playerHorizontal)
                .size(layout.stageWidth(), layout.stageHeight()) else Modifier.fillMaxSize(),
            update = { it.subtitleBottomInset(bottomInset) },
            onRelease = { model.media.player.detach(it) },
        )
        else Row(Modifier.fillMaxSize().padding(start=48.dp,end=48.dp,top=80.dp,bottom=190.dp),horizontalArrangement=Arrangement.spacedBy(32.dp),verticalAlignment=Alignment.CenterVertically) {
            TvThumbnail(model,file,Modifier.size(220.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(state.info?.optString("title")?.ifBlank{file.name} ?: file.name,style=MaterialTheme.typography.titleLarge)
                state.info?.optString("artist")?.takeIf{it.isNotBlank()}?.let{Text(it,style=MaterialTheme.typography.titleMedium)}
                state.info?.optString("album")?.takeIf{it.isNotBlank()}?.let{Text(it,style=MaterialTheme.typography.bodyMedium)}

            }
        }
        if (sheet == null && panel == null && recovery == null && playbackError == null) Box(Modifier.matchParentSize().pointerInput(mediaEpoch) {
            detectTapGestures(onTap = { controls = !controls; exitPrompt = false; pulse++ }, onDoubleTap = { toggleLatest() })
        })
        val showHeader = hudVisible || panel != null || side
        val showCatalogSummary = paused && !iconOnly && hudVisible && panel == null && catalog?.detail != null
        val showFileSummary = paused && !iconOnly && hudVisible && panel == null && catalog?.detail == null
        val showSummary = showCatalogSummary || showFileSummary
        if (showHeader && !side) TvPlayerScrim(hudVisible, interfaceState.pauseInfoMode.takeIf { showSummary })
        val showEndedCover = !audio && !state.busy && playbackError == null && player.ended
        val androidContext = LocalContext.current
        if (showEndedCover) {
            val endedArt = catalog?.detail?.card?.let { it.backdrop ?: it.artwork }?.let { catalog.art.forArtwork(it) }
            Box(Modifier.matchParentSize().background(Color(0xFF0A0F12))) {
                if (endedArt != null) {
                    MediaArtwork(endedArt, model.imageLoader, Modifier.matchParentSize(), decorative = true)
                } else {
                    TvThumbnail(model, file, Modifier.matchParentSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                }
                Box(Modifier.matchParentSize().background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        0f to Color(0x88080D10),
                        .45f to Color(0x66080D10),
                        1f to Color(0xE8080D10),
                    )
                ))
                Column(Modifier.align(Alignment.Center).padding(bottom = 72.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(catalog?.title?.takeIf(String::isNotBlank) ?: file.name,
                        style = tvTextStyle(26, 34, FontWeight.SemiBold), color = Color.White,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 720.dp).padding(horizontal = 32.dp))
                    Box(Modifier.clip(CircleShape)
                        .background(Color(0x66101B20))
                        .border(.75.dp, Color.White.copy(alpha = .18f), CircleShape)
                        .padding(horizontal = 14.dp, vertical = 4.dp)) {
                        Text("已播放完毕", style = tvTextStyle(13.5f, 18f, FontWeight.Medium), color = Color.White.copy(alpha = .9f))
                    }
                }
            }
        }
        var autoNextCancelled by remember(mediaEpoch, player.mediaGeneration) { mutableStateOf(false) }
        var autoNextSeconds by remember(mediaEpoch, player.mediaGeneration) { mutableIntStateOf(0) }
        val shouldAutoNext = showEndedCover && interfaceState.display.autoPlayNext &&
            player.naturalEnd && available(1) && panel == null && sheet == null && !autoNextCancelled
        LaunchedEffect(shouldAutoNext) {
            if (!shouldAutoNext) {
                autoNextSeconds = 0
                return@LaunchedEffect
            }
            for (sec in 5 downTo 1) {
                autoNextSeconds = sec
                delay(1000)
            }
            autoNextSeconds = 0
            travel(1)
        }
        if (shouldAutoNext && autoNextSeconds > 0) {
            val nextLabel = if (series) "下一集" else "下一条"
            Row(
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = layout.playerHorizontal, bottom = layout.playerVertical + 132.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xE0101B20))
                    .border(1.dp, Color.White.copy(alpha = .18f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("${autoNextSeconds} 秒后自动播放$nextLabel",
                    style = tvTextStyle(15, 20, FontWeight.Medium), color = Color.White)
                TvButton("立即播放", { autoNextCancelled = true; travel(1) })
                TvButton("取消", { autoNextCancelled = true })
            }
        }
        val activeHdrBadge = remember(player.videoOutput, player.firstFrameRendered, state.compatible, androidContext) {
            val display = androidContext.getSystemService(android.hardware.display.DisplayManager::class.java)
                ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
            tvActiveHdrBadge(player, display?.hdrCapabilities?.supportedHdrTypes, state.compatible)
        }
        val ugreenMeta = state.ugreenMeta
        if (showCatalogSummary && catalog != null) {
            val controlsReserve = with(LocalDensity.current) { controlsHeight.toDp() }.takeIf { it > 0.dp }
                ?: (layout.playerVertical + 102.dp)
            TvPlayerPauseSummary(model, catalog, interfaceState.pauseInfoMode, controlsReserve, state, player)
        } else if (showFileSummary && ugreenMeta != null) {
            val controlsReserve = with(LocalDensity.current) { controlsHeight.toDp() }.takeIf { it > 0.dp }
                ?: (layout.playerVertical + 102.dp)
            TvPlayerUGreenPauseSummary(model, ugreenMeta, state, player, interfaceState.pauseInfoMode, controlsReserve)
        } else if (showFileSummary) {
            val controlsReserve = with(LocalDensity.current) { controlsHeight.toDp() }.takeIf { it > 0.dp }
                ?: (layout.playerVertical + 102.dp)
            TvPlayerFilePauseSummary(model, file, state, player, interfaceState.pauseInfoMode, controlsReserve)
        }
        // Keep the playhead and buffer end on the same player tick, including SDR window offsets.
        val needsTimeline = hudVisible || side || interfaceState.bottomProgressBar ||
            (interfaceState.clockDisplay.persistent && interfaceState.timeReadoutKind == TvTimeReadoutKind.PLAYBACK_PROGRESS)
        val sourceTimeline = if (needsTimeline && state.sourceDurationMs > 0 &&
            state.sourceOffsetMs in 0..state.sourceDurationMs) {
            SourceTimeline(state.sourceDurationMs, state.sourceOffsetMs,
                player.durationMs.takeIf { it > 0 } ?: state.sourceDurationMs)
        } else null
        val confirmed = !switching && !state.busy
        val buffered = if (confirmed && !player.seeking) sourceTimeline?.toSource(player.bufferedPositionMs) ?: 0L else 0L
        val sourcePosition = sourceTimeline?.toSource(player.positionMs) ?: 0L
        val ranges = if (confirmed) cache.ranges else emptyList()
        if (hudVisible) {
            TvPlaybackControls(
                mediaGeneration = player.mediaGeneration,
                focus = hud, playing = !player.ended && (player.playing || model.media.player.playWhenReady),
                ended = player.ended, enabled = playEnabled, seekable = model.media.canSeek, audio = audio, rate = player.rate,
                series = series, sequence = sequence, previous = available(-1), next = available(1),
                catalog = catalog != null, quality = quality, audioLabel = currentAudio, subtitleLabel = currentSubtitle,
                readingSubtitle = state.subtitleLoading || player.subtitleLoading,
                position = sourcePosition, duration = state.sourceDurationMs,
                cue = visibleSeek.takeIf { panel == null }, onDragging = { draggingTimeline = it },
                buffered = buffered, cachedRanges = ranges,
                onToggle = ::togglePlayback, onSeek = requestSeek, onSeekTo = ::seekDirect,
                onPrevious = { travel(-1) }, onNext = { travel(1) },
                onSources = { showSheet(TvCatalogSheet.SOURCES, actions.getValue(TvPlayerPage.SOURCES)) },
                onPanel = ::showPanel,
                onQuickAnchor = { page, bounds -> if (quickAnchors[page] != bounds) quickAnchors[page] = bounds },
                interactive = panel == null && recovery == null,
                modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { controlsHeight = it.height.toFloat() },
                seekStepSeconds = interfaceState.seekStepSeconds,
                hdrBadge = activeHdrBadge,
            )
        }
        TvPlaybackHeader(
            catalog?.title?.takeIf(String::isNotBlank) ?: file.name, catalog != null, hud, visible = showHeader,
            interactive = hudVisible && panel == null && recovery == null, holdActions = hudVisible && quickPanel,
            side = side, canSeek = model.media.canSeek,
            clock = interfaceState.clockDisplay, speed = if (audio) TvReadoutMode.OFF else interfaceState.speedDisplay,
            textSize = interfaceState.hudTextSize, corners = interfaceState.readoutCorners,
            bytesPerSecond = cache.bytesPerSecond, directSpeed = null,
            onExit = model.media::close,
            onDetails = { showSheet(TvCatalogSheet.STORY, hud.story) },
            onInfo = { showPanel(TvPlayerPage.INFO, origin = actions.getValue(TvPlayerPage.INFO)) },
            showTitle = !showSummary,
            timeKind = interfaceState.timeReadoutKind, positionMs = sourcePosition, durationMs = state.sourceDurationMs,
            cache = cache, downloadSource = state.downloadSource,
        )
        AnimatedVisibility(
            visible = !audio && !side && !hudVisible && panel == null && interfaceState.bottomProgressBar && state.sourceDurationMs > 0L,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        ) {
            TvPersistentBottomProgressBar(sourcePosition, state.sourceDurationMs, buffered, ranges)
        }
        if (side) TvTimeline(
            sourcePosition, state.sourceDurationMs, buffered,
            requestSeek, Modifier.align(Alignment.BottomStart)
                .padding(start = layout.playerHorizontal, bottom = layout.playerVertical + 10.dp).width(layout.stageWidth()),
            ranges, ::seekDirect, interfaceState.seekStepSeconds, enabled = false, onToggle = ::togglePlayback,
        )
        if (sheet == null && panel == null && playbackError != null && !state.busy) Column(
            Modifier.align(Alignment.Center).widthIn(min = 380.dp, max = 640.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xEC101B20))
                .border(1.dp, Color.White.copy(alpha = .16f), RoundedCornerShape(18.dp))
                .padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(Color(0x28F28B82)),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(Art.drawable.fileway_ic_info), null, Modifier.size(24.dp),
                    tint = Color(0xFFF28B82))
            }
            Text(playbackError, color = Color.White, style = tvTextStyle(18, 26, FontWeight.Medium),
                textAlign = TextAlign.Center)
            if (player.decoderRecovery != null) {
                Text(player.decoderRecovery.orEmpty(), color = Color.White.copy(alpha = .72f),
                    style = tvTextStyle(13.5f, 19f), textAlign = TextAlign.Center)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                TvButton("重试", model.media::retry, Modifier.focusRequester(retry))
                if (state.fileSource) TvButton("原生播放", { model.media.switchMode(TvHdrMode.NATIVE) })
                if (!state.compatible && (!state.fileSource || state.sdrAvailable)) TvButton("SDR 兼容", { model.media.switchMode(TvHdrMode.SDR) })
                TvButton("返回", model.media::close)
            }
        }
        if (sheet == null && panel == null && playbackError == null) {
            when {
                exitPrompt -> TvPlaybackFeedback("再按一次返回退出播放", Modifier.align(Alignment.Center))
                recovery != null -> Unit
                visibleSeek != null && !hudVisible ->
                    TvSeekOverlay(visibleSeek, state.sourceDurationMs, Modifier.align(Alignment.Center))
                busyFeedback && visibleSeek == null -> sharedFeedback()
                standaloneSubtitleLoading || noticeVisible -> sharedFeedback()
                pauseVisible -> TvPausedPlayback(::togglePlayback, resumePending,
                    Modifier.align(Alignment.Center).focusRequester(pauseAction))
            }
        }
    }
    recovery?.let { issue ->
        val dismiss: () -> Unit = {
            if (issue !in dismissedIssues) dismissedIssues.add(issue)
        }
        Dialog(onDismissRequest = dismiss) {
            TvTheme(dark = true, media = true) {
                TvRemoteDialogKeys(dismiss)
                val primary = remember { FocusRequester() }
                LaunchedEffect(issue) { withFrameNanos {}; primary.requestFocus() }
                Column(Modifier.widthIn(max = 560.dp).background(TvPlayerDesign.feedback, TvShape)
                    .padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(issue.message, style = tvTextStyle(18, 28), color = TvPlayerDesign.text)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (issue.seek || issue.page != null) {
                            TvButton(if (issue.seek) "重新选择进度" else "打开${issue.page?.title}", {
                                dismiss()
                                if (issue.seek) {
                                    controls = true
                                    returnToTimeline = true
                                } else issue.page?.let { showPanel(it) }
                            }, Modifier.focusRequester(primary))
                            TvButton("关闭提示", dismiss)
                        } else TvButton("关闭提示", dismiss, Modifier.focusRequester(primary))
                    }
                }
            }
        }
    }
    CompositionLocalProvider(LocalTvPlayerCatalog provides catalog,
        LocalTvCatalogSheet provides { target -> showSheet(target) }) {
        if (story && catalog != null) {
            // A child menu temporarily removes the dialog. Retain only this visit's position and trigger.
            val article = rememberScrollState()
            var storyOrigin by remember(catalog) { mutableStateOf(TvPlayerPage.INFO) }
            if (sheet != null) TvPlayerCatalogSheet(model, catalog, article, storyOrigin,
                audioLabel = currentAudio, subtitleLabel = currentSubtitle, quality = quality, onBack = ::closeSheet) { target ->
                storyOrigin = target
                when (target) {
                    TvPlayerPage.SOURCES -> showSheet(TvCatalogSheet.SOURCES)
                    TvPlayerPage.QUEUE -> showSheet(TvCatalogSheet.EPISODES)
                    else -> showPanel(target)
                }
            }
        }
        panel?.let { page ->
            val trackRows = remember(
                page, state.compatible, state.sourceAudio, state.selectedSourceAudio, state.sourceAudioOff,
                state.sourceText, state.selectedSourceSubtitle, player.audio, player.selectedAudio,
                player.subtitles, player.selectedSubtitle, quickPanel,
            ) {
                tvPlayerTrackRows(model, page, state, player) { select ->
                    lastTrackOperation = page
                    select()
                    if (quickPanel) backPanel("dialog-choice")
                }
            }
            val quickLabels = if (!quickPanel) emptyList() else when (page) {
                TvPlayerPage.QUEUE -> state.queue?.items.orEmpty().map { TvQuickLine(it.name) }
                TvPlayerPage.AUDIO, TvPlayerPage.SUBTITLE -> trackRows.map { it.quickLine() }
                TvPlayerPage.SPEED -> listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f).map { TvQuickLine(tvPlaybackRate(it)) }
                else -> emptyList()
            }
            TvPlayerPanel(
                page = page, safePercent = interfaceState.safePercent,
                child = pages.size > 1, depth = pages.size, audio = audio,
                quick = quickPanel, hudHeight = with(LocalDensity.current) { controlsHeight.toDp() },
                quickAnchor = quickAnchors[page], quickLabels = quickLabels,
                parentPage = pages.firstOrNull() ?: page,
                initialKey = focusMemory[page]?.takeUnless { quickPanel && (it.startsWith("group/") ||
                    it.startsWith("header/") || it.startsWith("adjust/")) },
                stayOnTab = stayOnTab, onFocused = { key -> focusMemory[page] = key },
                onTab = ::switchPanelTab, onSubtitleSection = ::selectSubtitleSection,
                onBack = ::backPanel, onClose = ::closePanel, feedback = sharedFeedback,
            ) { focus ->
                TvPlayerMenuContent(
                    model, page, state, player, cache, resize, quickPanel, trackRows, focus,
                    onResize = model.media::setRatio,
                    onNavigate = ::navigatePanel, onBack = { backPanel("dialog-choice") }, onClose = ::closePanel,
                    onBrowserBack = { browserBack = it },
                    operationErrors = panelIssues.map { it.message }.distinct().takeUnless {
                        page == TvPlayerPage.LOCAL_SUBTITLE
                    }.orEmpty(),
                    subtitleLoading = subtitleLoading,
                    onTrackOperation = { lastTrackOperation = it },
                )
            }
        }
    }
}

internal fun tvSeekDelta(event:AndroidKey,stepSeconds:Int):Long {
    val held=(event.eventTime-event.downTime).coerceAtLeast(0)
    val multiplier=when { held>=6000->16;held>=3500->8;held>=2000->4;held>=1000->2;else->1 }
    return stepSeconds.coerceIn(3,30)*1000L*multiplier
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun tvOutputSignal(player:PlayerState):String {
    val output=player.videoOutput?:return "尚未报告"
    val color=when(output.colorSpace){C.COLOR_SPACE_BT2020->"BT.2020";C.COLOR_SPACE_BT709->"BT.709";else->"色域未知"}
    val transfer=when(output.colorTransfer){C.COLOR_TRANSFER_ST2084->"PQ";C.COLOR_TRANSFER_HLG->"HLG";C.COLOR_TRANSFER_SDR->"SDR";else->"传递函数未知"}
    return "$color / $transfer${if(player.firstFrameRendered)"" else "（等待首帧）"}"
}
