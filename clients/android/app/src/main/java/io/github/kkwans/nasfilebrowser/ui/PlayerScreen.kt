package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.ui.designsystem.drawMediaProgressTrack

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.Display
import android.view.accessibility.AccessibilityManager
import android.os.SystemClock
import android.media.AudioManager
import android.provider.Settings
import android.provider.OpenableColumns
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackMotion
import io.github.kkwans.nasfilebrowser.ui.adaptive.filewayBackMotion
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import io.github.kkwans.nasfilebrowser.data.parsePlaybackRate
import io.github.kkwans.nasfilebrowser.data.TextSubtitleAppearance
import io.github.kkwans.nasfilebrowser.data.VideoDecodePolicy
import io.github.kkwans.nasfilebrowser.data.PlayerHudCorner
import io.github.kkwans.nasfilebrowser.data.PlayerHudMode
import io.github.kkwans.nasfilebrowser.data.PlayerHudSettings
import io.github.kkwans.nasfilebrowser.data.PlayerTimeReadoutKind
import io.github.kkwans.nasfilebrowser.data.formatPlaybackProgressReadout
import io.github.kkwans.nasfilebrowser.data.PlayerLevelLayout
import io.github.kkwans.nasfilebrowser.data.VideoPictureAdjustments
import io.github.kkwans.nasfilebrowser.data.VideoPicturePhase
import io.github.kkwans.nasfilebrowser.data.isExternalSubtitle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import io.github.kkwans.nasfilebrowser.player.PrefetchActivity
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.roundToInt
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.app.isHdrSource
import io.github.kkwans.nasfilebrowser.app.mediaKey
import io.github.kkwans.nasfilebrowser.player.SeekGestureAccumulator
import io.github.kkwans.nasfilebrowser.player.SeekDragSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import io.github.kkwans.nasfilebrowser.player.PlayerViewport
import io.github.kkwans.nasfilebrowser.download.DownloadIndex
import io.github.kkwans.nasfilebrowser.download.DownloadRuntime
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayDetailFullscreenOwner
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTopAppBar
import androidx.compose.foundation.BorderStroke

private enum class PlayerSheet { AUDIO, SUBTITLE, SUBTITLE_ADJUST, SUBTITLE_FONT, SPEED, SPEED_EDIT, SPEED_PRESETS, SOURCE, DECODER, PICTURE, EXTERNAL, QUEUE }
private enum class PlayerDisplayMode { AUTOMATIC, PORTRAIT_FULLSCREEN, LANDSCAPE_FULLSCREEN }
private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable internal fun PlayerScreen(
    model: ClientModel,
    file: ResourceRef,
    embedded: Boolean = false,
    onToggleFullscreen: (() -> Unit)? = null,
    onExpandLeftPane: (() -> Unit)? = null,
) {
    val pictureInPicture = LocalPlayerPictureInPicture.current
    val pipMode = pictureInPicture?.let { it.active || it.preparing } == true
    val hostColors = FilewayTheme.colors
    val windowLayout = LocalFilewayWindowLayout.current
    // Rotation must not turn a wide phone into a tablet and transfer orientation ownership.
    val isTabletWindow = minOf(windowLayout.widthDp, windowLayout.heightDp) >= 600
    val state by model.player.state.collectAsStateWithLifecycle()
    val streamCache by model.videoStreamCache.state.collectAsStateWithLifecycle()
    val cacheState = model.cache.state.collectAsStateWithLifecycle()
    val playbackBudgetMB by remember(cacheState) { derivedStateOf { cacheState.value.settings.playbackMB } }
    val client by model.state.collectAsStateWithLifecycle()
    val downloads by model.downloads.state.collectAsStateWithLifecycle()
    val queue = client.mediaQueue
    val liveState by rememberUpdatedState(state)
    val holdRate by model.playbackPreferences.holdRate.collectAsStateWithLifecycle()
    val ratePresets by model.playbackPreferences.ratePresets.collectAsStateWithLifecycle()
    val savedSubtitleAppearance by model.playbackPreferences.textSubtitleAppearance.collectAsStateWithLifecycle()
    val picture by model.player.pictureState.collectAsStateWithLifecycle()
    val sdrToneMapping by model.player.sdrToneMappingRequested.collectAsStateWithLifecycle()
    val toneMapping by model.player.sdrToneMappingState.collectAsStateWithLifecycle()
    val levelLayout by model.playbackPreferences.levelLayout.collectAsStateWithLifecycle()
    val hdrSettings by model.playbackPreferences.hdrDisplaySettings.collectAsStateWithLifecycle()
    var savingHdrBrightnessLock by remember { mutableStateOf(false) }
    // Follow the saved style until the viewer edits this video. A late
    // acknowledgement can only retire its own draft, never a newer edit.
    var subtitleDraft by remember(file.mediaKey) { mutableStateOf<TextSubtitleAppearance?>(null) }
    val subtitlePreview = subtitleDraft ?: savedSubtitleAppearance
    var savingSubtitle by remember { mutableStateOf(false) }
    fun previewSubtitle(value: TextSubtitleAppearance) {
        subtitleDraft = value.takeUnless { !savingSubtitle && it == savedSubtitleAppearance }
    }
    LaunchedEffect(file.mediaKey, savedSubtitleAppearance) {
        if (subtitleDraft == savedSubtitleAppearance) subtitleDraft = null
    }
    LaunchedEffect(file.mediaKey, subtitlePreview) { model.player.textSubtitleAppearance(subtitlePreview) }
    val liveHoldRate by rememberUpdatedState(holdRate)
    var holding by remember(file) { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()
    var customRate by remember { mutableStateOf("") }
    var editingHoldRate by remember { mutableStateOf(false) }
    var savingHoldRate by remember { mutableStateOf(false) }
    var speedEditRevision by remember { mutableIntStateOf(0) }
    var savingPresets by remember { mutableStateOf(false) }
    var presetError by remember { mutableStateOf<String?>(null) }
    var speedError by remember { mutableStateOf<String?>(null) }
    var changingDecoder by remember { mutableStateOf(false) }
    var subtitleOffset by remember(file) { mutableStateOf("") }
    var subtitleOffsetError by remember(file) { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    var activeViewport by remember { mutableStateOf<PlayerViewport?>(null) }
    var lastSnapshotMs by remember(file.mediaKey) { mutableLongStateOf(0L) }
    fun snapshotCurrentFrame() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastSnapshotMs < 400L) return
        val current = liveState
        if (current.width <= 0 || current.height <= 0) return
        lastSnapshotMs = now
        capturePlaybackFrameSnapshot(context, activeViewport, file.mediaKey, current.width, current.height)
    }
    var wasPlaying by remember(file.mediaKey) { mutableStateOf(false) }
    LaunchedEffect(file.mediaKey, state.playing) {
        if (wasPlaying && !state.playing) snapshotCurrentFrame()
        wasPlaying = state.playing
    }
    val download = downloads.items.firstOrNull { it.id == file.downloadId }
    val deviceVideo = model.isDeviceVideo(file)
    val catalog = model.isCatalogContent(file)
    val playbackSourceLabel = when {
        deviceVideo -> "设备本机视频"
        catalog -> "影视库原画"
        file.downloadId.isEmpty() -> "服务器原文件"
        download == null -> "本机下载 · 下载状态待确认"
        download.complete -> "本机下载 · 离线读取"
        else -> "本机下载 · 未下载片段按需读取服务器"
    }
    val downloadIndex by produceState<DownloadIndex.Info?>(null, download?.id, download?.complete, client.busy) {
        val item = download
        value = if (item == null || item.complete) null else withContext(Dispatchers.IO) {
            runCatching { DownloadIndex.get(context).info(item) }.getOrNull()
        }
    }
    val downloadedBytes = download?.let { item ->
        (if (item.complete) item.expectedSize else maxOf(item.downloaded, DownloadRuntime.get(context).prefix(item))).coerceIn(0, item.expectedSize.coerceAtLeast(0))
    } ?: 0L
    val downloadedUntil = download?.let { item ->
        if (item.complete && state.durationMs > 0) state.durationMs
        else downloadIndex?.takeIf { it.points.isNotEmpty() }?.availableMs(downloadedBytes)
    }
    val audioManager = remember(context) { context.getSystemService(AudioManager::class.java) }
    val maximumVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    var mediaVolume by remember { mutableIntStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var gestureForeground by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    val gestureEdge = with(LocalDensity.current) { 24.dp.toPx() }
    var draggingVertical by remember(file) { mutableStateOf(false) }
    var gestureRevision by remember(file) { mutableIntStateOf(0) }
    var dragLeft by remember(file) { mutableStateOf(false) }
    var dragStart by remember(file) { mutableFloatStateOf(0f) }
    val landscapeOrientation = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var displayMode by rememberSaveable { mutableStateOf(PlayerDisplayMode.AUTOMATIC) }
    val fullscreen = if (onToggleFullscreen != null) {
        pipMode || !embedded
    } else if (isTabletWindow) {
        pipMode || displayMode != PlayerDisplayMode.AUTOMATIC
    } else {
        pipMode || landscapeOrientation || displayMode != PlayerDisplayMode.AUTOMATIC
    }
    val useTabletTheater = !fullscreen && (embedded || isTabletWindow)
    val useHostChrome = useTabletTheater && embedded && !isTabletWindow
    val nativeOutput = io.github.kkwans.nasfilebrowser.player.renderedVideoFormat(state.videoOutput, state.firstFrameRendered)
    val activeOutput = nativeOutput
    val artworkHdrActive = isHdrSource(state.sourceDynamicRange) ||
        (activeOutput != io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput.UNKNOWN &&
            activeOutput != io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput.SDR)
    val artwork = rememberPlayerArtwork(
        model, file, state.firstFrameRendered, state.mediaGeneration,
        active = gestureForeground && !fullscreen && !useHostChrome,
        playing = state.playing,
        hdrActive = artworkHdrActive,
        reducedMotion = io.github.kkwans.nasfilebrowser.ui.designsystem.LocalFilewayReducedMotion.current,
    )
    val pageColors = artwork.scheme
    val view = LocalView.current
    val hdrDisplay = rememberPlayerHdrDisplay(view)
    val outputLabel = pictureOutputLabel(activeOutput, state.videoOutput?.glToneMapped == true)
    val accessibility = remember(context) { context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager }
    var exploration by remember { mutableStateOf(accessibility.isTouchExplorationEnabled) }
    var visible by remember(file) { mutableStateOf(true) }
    var touchLocked by remember(file) { mutableStateOf(false) }
    var unlockVisible by remember(file) { mutableStateOf(false) }
    var lockInteraction by remember(file) { mutableIntStateOf(0) }
    var playerPosition by remember { mutableStateOf(Offset.Zero) }
    var touchLockPosition by remember { mutableStateOf(Offset.Zero) }
    var pictureBounds by remember { mutableStateOf(android.graphics.Rect()) }
    val gestureSeek = remember(file) { SeekGestureAccumulator() }
    var gestureMessage by remember(file) { mutableStateOf<String?>(null) }
    var gestureMeter by remember(file) { mutableStateOf<Pair<Boolean, Float>?>(null) }
    var interaction by remember { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<PlayerSheet?>(null) }
    var seek by remember(file) { mutableStateOf<Float?>(null) }
    var timelineStart by remember(file) { mutableLongStateOf(0L) }
    var pictureSeek by remember(file, state.mediaGeneration) { mutableStateOf<Long?>(null) }
    var dragSession by remember(file, state.mediaGeneration) { mutableStateOf<SeekDragSession?>(null) }
    val seekPreview = rememberSeekPreview(model, file, state.mediaGeneration, seek != null || pictureSeek != null)
    val showControls = !pipMode && visible && sheet == null && !holding && !draggingVertical && pictureSeek == null && !touchLocked
    val controlsEnabled = !client.busy && !touchLocked
    var showRequest by remember(file) { mutableStateOf(false) }
    var showBuffering by remember(file) { mutableStateOf(false) }
    // Transfer statistics describe actual upstream reads, including prebuffering
    // while playback is smooth. Buffering state must not hide real activity.
    val isRemoteStream = !deviceVideo && file.downloadId.isEmpty()
    // The broker and media source may observe the same bytes. Prefer upstream
    // measurements over loopback traffic and never add the counters together.
    val activeTransferBps = (client.downloadBytesPerSecond ?: streamCache.bytesPerSecond).coerceAtLeast(0)
    val networkStatus = when {
        isRemoteStream && activeTransferBps > 0L -> formatTransferSpeed(activeTransferBps)
        isRemoteStream -> {
            val fullyBuffered = streamCache.io.activity == io.github.kkwans.nasfilebrowser.player.PrefetchActivity.COMPLETE ||
                streamCache.io.ahead == io.github.kkwans.nasfilebrowser.player.PlaybackAhead.BUFFERED_TO_END ||
                (state.durationMs > 0L && streamCache.ranges.any { it.startMs <= state.positionMs + 1_500L && it.endMs >= state.durationMs - 2_000L })
            val capped = streamCache.io.activity == io.github.kkwans.nasfilebrowser.player.PrefetchActivity.WINDOW_FULL ||
                streamCache.io.activity == io.github.kkwans.nasfilebrowser.player.PrefetchActivity.STORAGE_LOW ||
                streamCache.io.ahead == io.github.kkwans.nasfilebrowser.player.PlaybackAhead.WAITING_FOR_SPACE ||
                streamCache.prefetchPaused ||
                (streamCache.limitBytes > 0L && streamCache.usedBytes >= (streamCache.limitBytes * 95L) / 100L)
            when {
                fullyBuffered -> "已缓冲完"
                capped -> "缓冲已达上限"
                streamCache.io.activity == io.github.kkwans.nasfilebrowser.player.PrefetchActivity.DISABLED -> "预缓冲关闭"
                else -> formatTransferSpeed(0L)
            }
        }
        !deviceVideo && (client.downloadBytesPerSecond ?: 0L) > 0L -> formatTransferSpeed(activeTransferBps)
        else -> null
    }
    val hudSettings by model.playbackPreferences.hudSettings.collectAsStateWithLifecycle()
    val deviceTime = rememberPlayerClock()
    val resolvedTimeText = when (hudSettings.timeKind) {
        PlayerTimeReadoutKind.SYSTEM_TIME -> deviceTime
        PlayerTimeReadoutKind.PLAYBACK_PROGRESS -> formatPlaybackProgressReadout(state.positionMs, state.durationMs)
    }
    val feedback = remember(file.mediaKey) { SnackbarHostState() }
    val notices = rememberFilewayNotices(feedback)
    var subtitleFooterHeight by remember { mutableIntStateOf(0) }
    var documentGeneration by rememberSaveable { mutableStateOf<Long?>(null) }
    var readingDocument by remember(file) { mutableStateOf(false) }
    val subtitleDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val requestedGeneration = documentGeneration
        documentGeneration = null
        if (uri != null && requestedGeneration == model.player.state.value.mediaGeneration) {
            uiScope.launch {
                readingDocument = true
                try {
                    // Only the URI selected by the user is read. No storage-wide
                    // permission or persisted URI grant is needed for this session.
                    val name = withContext(Dispatchers.IO) {
                        require(uri.scheme == "content")
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
                        } ?: error("Missing subtitle filename")
                    }
                    if (requestedGeneration != model.player.state.value.mediaGeneration) return@launch
                    if (!isExternalSubtitle(name)) {
                        notices.show("请选择 SRT、VTT、ASS、SSA、TTML/DFXP、SAMI/SMI 或 SUP 字幕")
                    } else if (!model.player.canAddExternalSubtitle) notices.show("视频仍在加载，请稍后再添加字幕")
                    else model.player.addSubtitle(uri.toString(), name)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (requestedGeneration == model.player.state.value.mediaGeneration) notices.show("无法读取所选字幕，请重新选择文件")
                } finally { readingDocument = false }
            }
        }
    }
    LaunchedEffect(state.operationError, sheet) {
        if (sheet != PlayerSheet.EXTERNAL) state.operationError?.let { message ->
            model.player.clearOperationError(message)
            notices.show(message)
        }
    }
    LaunchedEffect(state.subtitleFontNotice) {
        state.subtitleFontNotice?.let { notices.show(it) }
    }
    LaunchedEffect(client.busy, file) {
        showRequest = false
        if (client.busy) { delay(350); showRequest = true }
    }
    LaunchedEffect(state.waitingForBuffer, file) {
        showBuffering = false
        if (state.waitingForBuffer) { delay(350); showBuffering = true }
    }
    LaunchedEffect(client.progressStatus, feedback) {
        if (client.progressStatus == "续播保存失败，请重试" &&
            feedback.showSnackbar("续播未能保存", actionLabel = "重试", withDismissAction = true, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
            model.retryProgress()
        }
    }
    val blocked = state.error != null || client.error != null || client.busy
    val liveBlocked by rememberUpdatedState(blocked)
    fun touch() { visible = true; interaction++ }
    fun cancelGesture() {
        gestureRevision++
        gestureSeek.reset(); seek = null; pictureSeek = null; dragSession = null; draggingVertical = false
        gestureMessage = null; gestureMeter = null
        if (holding) model.player.restoreRate(model.player.state.value.mediaGeneration)
        holding = false
    }
    fun lockTouch() {
        cancelGesture(); sheet = null; touchLocked = true; unlockVisible = true; lockInteraction++
    }
    fun unlockTouch() { touchLocked = false; unlockVisible = false; touch() }
    fun toggleUnlock() { unlockVisible = !unlockVisible; lockInteraction++ }
    fun changeDisplay(mode: PlayerDisplayMode) {
        touch()
        sheet = null
        if (onToggleFullscreen != null) {
            val wantFullscreen = mode != PlayerDisplayMode.AUTOMATIC
            if (wantFullscreen == embedded) onToggleFullscreen()
            return
        }
        displayMode = mode
        if (!isTabletWindow) {
            context.activity()?.takeUnless { it.isInMultiWindowMode }?.let { owner ->
                owner.requestedOrientation = if (mode == PlayerDisplayMode.LANDSCAPE_FULLSCREEN)
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
        }
    }
    BackHandler(fullscreen && !touchLocked) { changeDisplay(PlayerDisplayMode.AUTOMATIC) }
    BackHandler(touchLocked) { unlockTouch() }
    LaunchedEffect(exploration) { if (exploration) { cancelGesture(); unlockTouch() } }
    LaunchedEffect(touchLocked, unlockVisible, lockInteraction, exploration) {
        if (touchLocked && unlockVisible && !exploration) {
            val timeout = accessibility.getRecommendedTimeoutMillis(3000,
                AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_ICONS)
            delay(timeout.toLong()); unlockVisible = false
        }
    }
    LaunchedEffect(sheet, touchLocked, gestureForeground) {
        if (sheet != null || touchLocked || !gestureForeground) cancelGesture()
    }
    LaunchedEffect(pipMode) { if (pipMode) { cancelGesture(); sheet = null; visible = false } }
    LaunchedEffect(gestureMessage, gestureMeter, interaction, draggingVertical) { if (!draggingVertical && (gestureMessage != null || gestureMeter != null)) { delay(1_000); gestureMessage = null; gestureMeter = null } }
    DisposableEffect(accessibility) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { exploration = it }
        accessibility.addTouchExplorationStateChangeListener(listener)
        onDispose { accessibility.removeTouchExplorationStateChangeListener(listener) }
    }
    DisposableEffect(lifecycle, file.mediaKey) {
        val observer = LifecycleEventObserver { _, event ->
            gestureForeground = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (event == Lifecycle.Event.ON_PAUSE && liveState.width > 0 && liveState.height > 0) {
                snapshotCurrentFrame()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            snapshotCurrentFrame()
            lifecycle.removeObserver(observer)
        }
    }
    LaunchedEffect(file, state.playing, pipMode, touchLocked) {
        // A pause can arrive after the auto-hide timeout, e.g. via a headset.
        if (!state.playing && !pipMode && !touchLocked) touch()
    }
    LaunchedEffect(visible, interaction, sheet, seek != null, pictureSeek != null, blocked, state.playing, exploration, draggingVertical) {
        if (draggingVertical) visible = false
        else if (blocked || exploration || sheet != null || seek != null || pictureSeek != null) visible = true
        else if (visible && state.playing) {
            val timeout = accessibility.getRecommendedTimeoutMillis(3000,
                AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_ICONS)
            delay(timeout.toLong())
            visible = false
        }
    }
    val window = context.activity()?.window
    var brightness by remember(window) { mutableFloatStateOf(window?.attributes?.screenBrightness ?: -1f) }
    var hdrBrightnessLocked by remember(window) { mutableStateOf(false) }
    var beforeHdrBrightness by remember(window) { mutableFloatStateOf(-1f) }
    fun actualBrightness(): Float {
        brightness.takeIf { it >= 0f }?.let { return it }
        val floatVal = runCatching {
            Settings.System.getFloat(context.contentResolver, "screen_brightness_float", Float.NaN)
        }.getOrDefault(Float.NaN)
        if (floatVal.isFinite() && floatVal in 0f..1f) return floatVal.coerceIn(.02f, 1f)
        val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        val maxInt = runCatching {
            val resId = context.resources.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
            if (resId != 0) context.resources.getInteger(resId) else 255
        }.getOrDefault(255).let { configured ->
            when {
                raw > 4095 -> maxOf(configured, 16383)
                raw > 255 -> maxOf(configured, 4095)
                configured > 0 -> configured
                else -> 255
            }
        }
        return (raw.toFloat() / maxInt.toFloat()).coerceIn(.02f, 1f)
    }
    fun changeBrightness(value: Float, hdrLock: Boolean = false) {
        if (!hdrLock) hdrBrightnessLocked = false
        window?.let { owner ->
            brightness = if (value < 0) -1f else value.coerceIn(.02f, 1f)
            owner.attributes = owner.attributes.apply { screenBrightness = brightness }
        }
    }
    val hdrFrame = nativeOutput != io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput.UNKNOWN &&
        nativeOutput != io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput.SDR
    LaunchedEffect(window, hdrSettings.brightnessLock, nativeOutput) {
        if (window != null && hdrFrame && hdrSettings.brightnessLock && brightness < 0f) {
            beforeHdrBrightness = brightness
            changeBrightness(actualBrightness(), hdrLock = true)
            hdrBrightnessLocked = true
        } else if ((!hdrSettings.brightnessLock || nativeOutput == io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput.SDR) && hdrBrightnessLocked) {
            changeBrightness(beforeHdrBrightness)
        }
    }
    // Apply Android 15+ (API 35) desired HDR headroom directly to the video SurfaceView
    // so SDR chrome and panels never flicker or shift brightness during HDR playback.
    // Capture/restore original window headroom exactly once per window lifecycle.
    DisposableEffect(window, model.player) {
        val originalWindowHeadroom = if (android.os.Build.VERSION.SDK_INT >= 35 && window != null) {
            runCatching { window.attributes.desiredHdrHeadroom }.getOrDefault(0f)
        } else 0f
        onDispose {
            model.player.videoHeadroom(0f)
            if (android.os.Build.VERSION.SDK_INT >= 35 && window != null) {
                runCatching {
                    val attrs = window.attributes
                    if (attrs.desiredHdrHeadroom != originalWindowHeadroom) {
                        attrs.desiredHdrHeadroom = originalWindowHeadroom
                        window.attributes = attrs
                    }
                }
            }
        }
    }
    LaunchedEffect(window, model.player, hdrFrame, hdrSettings.policy, hdrSettings.headroom) {
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            if (window != null) {
                runCatching {
                    val attrs = window.attributes
                    if (attrs.desiredHdrHeadroom != 0f) {
                        attrs.desiredHdrHeadroom = 0f
                        window.attributes = attrs
                    }
                }
            }
            val targetHeadroom = if (hdrFrame && hdrSettings.policy == io.github.kkwans.nasfilebrowser.data.HdrDisplayPolicy.STABLE_HDR) {
                hdrSettings.headroom.coerceIn(1.2f, 6.0f)
            } else {
                0f
            }
            model.player.videoHeadroom(targetHeadroom)
        }
    }
    fun changeVolume(value: Float) {
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, value.roundToInt().coerceIn(0, maximumVolume), 0)
        mediaVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
    }
    LaunchedEffect(audioManager, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { mediaVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC); delay(500) }
        }
    }
    DisposableEffect(window) {
        val previous = window?.attributes?.screenBrightness
        val owner = context.activity()
        val oldStream = owner?.volumeControlStream
        owner?.volumeControlStream = AudioManager.STREAM_MUSIC
        onDispose {
            if (window != null && previous != null) window.attributes = window.attributes.apply { screenBrightness = previous }
            if (owner != null && oldStream != null) owner.volumeControlStream = oldStream
        }
    }
    DisposableEffect(window, model.player) {
        val oldKeep = view.keepScreenOn
        onDispose {
            model.player.detach()
            view.keepScreenOn = oldKeep
        }
    }
    SideEffect { view.keepScreenOn = state.playing }
    val registerDarkCanvas = LocalFilewayDarkCanvasOwner.current
    val darkCanvasToken = remember { Any() }
    DisposableEffect(registerDarkCanvas, darkCanvasToken, embedded, fullscreen, useHostChrome) {
        registerDarkCanvas(darkCanvasToken, !embedded && (fullscreen || !useHostChrome))
        onDispose { registerDarkCanvas(darkCanvasToken, false) }
    }
    val registerTabletFullscreen = LocalFilewayDetailFullscreenOwner.current
    val standaloneFsToken = remember { Any() }
    LaunchedEffect(registerTabletFullscreen, standaloneFsToken, onToggleFullscreen, isTabletWindow, fullscreen) {
        registerTabletFullscreen(standaloneFsToken, onToggleFullscreen == null && isTabletWindow && fullscreen)
    }
    DisposableEffect(registerTabletFullscreen, standaloneFsToken) {
        onDispose { registerTabletFullscreen(standaloneFsToken, false) }
    }
    if (!embedded) {
        val hostIsDark = hostColors.background.luminance() < .5f
        PlayerWindowBars(
            window,
            fullscreen && !exploration,
            fullscreen || !useHostChrome || hostIsDark,
        )
    }
    // A phone may enter landscape or portrait fullscreen several times. Restore
    // the host's policy when leaving playback, not the last player orientation.
    val orientationOwner = context.activity()?.takeIf { onToggleFullscreen == null && !isTabletWindow }
    DisposableEffect(orientationOwner) {
        val original = orientationOwner?.requestedOrientation
        onDispose {
            if (orientationOwner != null && original != null && orientationOwner.requestedOrientation != original) {
                orientationOwner.requestedOrientation = original
            }
        }
    }
    val activeThemeScheme = if (useHostChrome) hostColors else pageColors
    val activeContentColor = when {
        fullscreen -> FilewayTheme.status.mediaContent
        useHostChrome -> hostColors.onBackground
        else -> pageColors.onBackground
    }
    io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaTheme(
        activeThemeScheme,
        fullscreen,
        harmoniousHostScheme = useHostChrome,
    ) {
        CompositionLocalProvider(LocalContentColor provides activeContentColor, LocalPlayerHdrFeedback provides
            (isHdrSource(state.sourceDynamicRange) || hdrFrame)) {
            // Retain one movable PlayerViewport node across tablet-theater / phone-portrait / fullscreen transitions
            // so switching display modes never detaches Media3's Surface or causes black-frame flicker.
            val latestFullscreen by rememberUpdatedState(fullscreen)
            val latestUseTabletTheater by rememberUpdatedState(useTabletTheater)
            val latestPipMode by rememberUpdatedState(pipMode)
            val latestShowControls by rememberUpdatedState(showControls)
            val latestControlsEnabled by rememberUpdatedState(controlsEnabled)
            val latestShowRequest by rememberUpdatedState(showRequest)
            val latestShowBuffering by rememberUpdatedState(showBuffering)
            val latestDownload by rememberUpdatedState(download)
            val latestNetworkStatus by rememberUpdatedState(networkStatus)
            val latestIsRemoteStream by rememberUpdatedState(isRemoteStream)
            val latestHudSettings by rememberUpdatedState(hudSettings)
            val latestDeviceTime by rememberUpdatedState(deviceTime)
            val latestLandscapeOrientation by rememberUpdatedState(landscapeOrientation)
            val latestHoldMarginPx = with(LocalDensity.current) { 12.dp.roundToPx() }
            val latestTopControlInsetPx = if (fullscreen) {
                (if (exploration) WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
                else WindowInsets.displayCutout.union(WindowInsets.captionBar)).getTop(LocalDensity.current)
            } else {
                0
            }

            // On Android 14 tablets a SurfaceView moved from the scrolling theater
            // into fullscreen can retain the old compositor crop. Rebind the
            // viewport at that boundary while keeping the same playback engine.
            val rebindTabletSurface = android.os.Build.VERSION.SDK_INT == 34 && isTabletWindow && fullscreen
            val videoSurfaceStage = remember(file.mediaKey, rebindTabletSurface) {
                movableContentOf<Modifier> { stageModifier ->
                    val isFullscreen = latestFullscreen
                    val isTabletStage = latestUseTabletTheater
                    val isPip = latestPipMode
                    val controlsVisibleNow = latestShowControls
                    val holdTop = maxOf(
                        pictureBounds.top + latestHoldMarginPx,
                        if (isFullscreen) latestTopControlInsetPx + latestHoldMarginPx else 0,
                    )
                    val tapControlInsets = if (exploration) {
                        WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
                    } else {
                        WindowInsets.displayCutout.union(WindowInsets.captionBar)
                    }
                    Box(stageModifier.background(Color.Black)) {
                        AndroidView(
                            factory = {
                                PlayerViewport(it, synchronizeComposeSurface = true).apply {
                                    onPictureBoundsChanged = { bounds -> pictureBounds = bounds }
                                }.also {
                                    activeViewport = it
                                    model.player.attach(it)
                                }
                            },
                            onReset = null,
                            onRelease = { viewport ->
                                if (activeViewport === viewport) activeViewport = null
                                model.player.detach(viewport)
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .onGloballyPositioned { coordinates ->
                                    val rectangle = coordinates.localToWindow(Offset.Zero)
                                    pictureInPicture?.videoBounds(
                                        android.graphics.Rect(
                                            rectangle.x.roundToInt(),
                                            rectangle.y.roundToInt(),
                                            (rectangle.x + coordinates.size.width).roundToInt(),
                                            (rectangle.y + coordinates.size.height).roundToInt(),
                                        ),
                                    )
                                },
                        )
                        if (!isFullscreen && !isTabletStage) {
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(16.dp)
                                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .38f)))),
                            )
                        }
                        Box(
                            Modifier
                                .fillMaxSize()
                                .semantics {
                                    contentDescription = "视频画面"
                                    onClick("显示播放控制") { touch(); true }
                                }
                                .playerGestures(
                                    Triple(file.mediaKey, state.mediaGeneration, isFullscreen to latestLandscapeOrientation),
                                    gestureForeground && !exploration && !touchLocked && !holding && !client.busy && sheet == null,
                                    gestureEdge,
                                    start = { left ->
                                        dragLeft = left; draggingVertical = true; visible = false
                                        dragStart = if (left) actualBrightness()
                                        else audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maximumVolume
                                    },
                                    change = { delta ->
                                        val next = (dragStart + delta).coerceIn(0f, 1f)
                                        if (dragLeft) {
                                            changeBrightness(next)
                                            gestureMessage = null; gestureMeter = true to brightness
                                        } else if (!audioManager.isVolumeFixed) {
                                            changeVolume(next * maximumVolume)
                                            gestureMessage = null; gestureMeter = false to (mediaVolume.toFloat() / maximumVolume)
                                        } else gestureMessage = "此设备使用固定音量"
                                        interaction++
                                    },
                                    finish = { draggingVertical = false; interaction++ },
                                    seekStart = {
                                        val current = model.player.state.value
                                        if (!current.seekable || current.durationMs <= 0 || model.state.value.selected != file) false
                                        else {
                                            gestureSeek.reset()
                                            dragSession = SeekDragSession(current.mediaGeneration, current.positionMs, current.durationMs)
                                            pictureSeek = dragSession?.startMs
                                            touch()
                                            true
                                        }
                                    },
                                    seekChange = { fraction -> pictureSeek = dragSession?.preview(fraction) },
                                    seekFinish = { released ->
                                        val current = model.player.state.value
                                        val target = dragSession?.finish(
                                            current.mediaGeneration,
                                            released,
                                            current.seekable && !model.state.value.busy && model.state.value.selected == file,
                                        )
                                        dragSession = null; pictureSeek = null; touch()
                                        target?.let(model.player::seek)
                                    },
                                )
                                .pointerInput(file, exploration, touchLocked, gestureForeground, isFullscreen, isTabletStage) {
                                    detectTapGestures(
                                        onTap = {
                                            if (!liveBlocked && !exploration) visible = !visible else touch()
                                            interaction++
                                        },
                                        onDoubleTap = { point ->
                                            if (!exploration && !touchLocked && !model.state.value.busy && model.state.value.selected == file) {
                                                touch()
                                                val delta = when {
                                                    point.x < size.width / 3f -> -10_000L
                                                    point.x > size.width * 2f / 3f -> 10_000L
                                                    else -> 0L
                                                }
                                                if (delta == 0L) {
                                                    if (isTabletStage) changeDisplay(PlayerDisplayMode.LANDSCAPE_FULLSCREEN)
                                                    else { gestureSeek.reset(); model.togglePlayback() }
                                                } else if (liveState.seekable && liveState.durationMs > 0) {
                                                    val target = gestureSeek.next(liveState.positionMs, liveState.durationMs, delta, SystemClock.elapsedRealtime())
                                                    model.player.seek(target)
                                                    gestureMeter = null
                                                    gestureMessage = (if (delta < 0) "−" else "+") + "10 s"
                                                }
                                            }
                                        },
                                        onLongPress = {},
                                        onPress = {
                                            if (!exploration && !touchLocked && model.state.value.selected == file && liveState.playing && !model.state.value.busy) coroutineScope {
                                                val pressRevision = gestureRevision
                                                var temporaryEpoch: Long? = null
                                                val hold = launch {
                                                    delay(viewConfiguration.longPressTimeoutMillis)
                                                    if (pressRevision == gestureRevision && model.state.value.selected == file && liveState.playing && !model.state.value.busy &&
                                                        !touchLocked && sheet == null && gestureForeground && !exploration) {
                                                        temporaryEpoch = model.player.beginTemporaryRate(liveHoldRate)
                                                        holding = temporaryEpoch != null
                                                    }
                                                }
                                                try { tryAwaitRelease() }
                                                finally {
                                                    hold.cancel()
                                                    temporaryEpoch?.let(model.player::restoreRate)
                                                    holding = false
                                                }
                                            }
                                        },
                                    )
                                },
                        )
                        val feedbackSeek = seek?.toLong() ?: pictureSeek
                        val feedbackMeter = gestureMeter
                        val feedbackMessage = gestureMessage
                        if (!isPip) when {
                            feedbackSeek != null -> PictureSeekFeedback(
                                feedbackSeek,
                                if (seek != null) timelineStart else dragSession?.startMs ?: state.positionMs,
                                state.durationMs,
                                seekPreview,
                                Modifier.align(Alignment.Center),
                            )
                            holding -> PlayerHoldFeedback(
                                holdRate,
                                Modifier.align(Alignment.TopCenter).offset { IntOffset(0, holdTop) },
                            )
                            feedbackMeter != null -> PlayerLevelFeedback(feedbackMeter.first, feedbackMeter.second,
                                if (levelLayout == PlayerLevelLayout.VERTICAL) Modifier
                                    .align(if (feedbackMeter.first) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft)
                                    .absoluteOffset(x = if (feedbackMeter.first) (-36).dp else 36.dp)
                                else Modifier.align(Alignment.Center), vertical = levelLayout == PlayerLevelLayout.VERTICAL)
                            feedbackMessage != null -> PlayerActionFeedback(
                                feedbackMessage,
                                when {
                                    feedbackMessage.startsWith("−") -> R.drawable.ic_skip_back
                                    feedbackMessage.startsWith("+") -> R.drawable.ic_skip_forward
                                    else -> R.drawable.art_volume
                                },
                                Modifier.align(Alignment.Center),
                            )
                        }
                        val failure = if (client.busy) null else client.error ?: state.error
                        if (failure != null && isPip) {
                            Text(
                                "播放中断",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .background(Color.Black.copy(alpha = .7f), RoundedCornerShape(8.dp))
                                    .padding(8.dp),
                            )
                        } else if (failure != null) {
                            val errorSubtitle = if (failure.trim() == "无法打开片源") {
                                "请检查网络连接或片源地址是否可用后重试"
                            } else {
                                failure
                            }
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(horizontal = 24.dp)
                                    .widthIn(max = 380.dp)
                                    .fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp),
                                color = Color(0xFF141822).copy(alpha = 0.88f),
                                border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.14f)),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 22.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        Modifier.size(44.dp).background(Color(0xFFEF4444).copy(alpha = 0.16f), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        FilewayIcon(
                                            R.drawable.media_ic_info,
                                            null,
                                            Modifier.size(22.dp),
                                            tint = Color(0xFFFCA5A5),
                                        )
                                    }
                                    Text(
                                        "无法打开片源",
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    )
                                    Text(
                                        errorSubtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.72f),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    )
                                    if (isFullscreen) FilewaySessionNotice(model)
                                    Spacer(Modifier.height(2.dp))
                                    Button(
                                        onClick = { model.retryPlayback() },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color.White,
                                            contentColor = Color(0xFF141519),
                                        ),
                                        modifier = Modifier.heightIn(min = 42.dp).widthIn(min = 136.dp),
                                    ) {
                                        Text(
                                            "重新加载",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        )
                                    }
                                }
                            }
                        } else if (client.busy && latestShowRequest || !client.busy && state.waitingForBuffer && latestShowBuffering) {
                            val bufferPct = if (client.busy) 0 else state.buffering.toInt().coerceIn(0, 99)
                            val bufferLabel = when {
                                client.busy -> "正在打开片源"
                                !state.firstFrameRendered -> "启动缓冲"
                                else -> "正在缓冲"
                            } + if (bufferPct > 0) " $bufferPct%" else ""
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(horizontal = 24.dp)
                                    .semantics { contentDescription = bufferLabel },
                                shape = RoundedCornerShape(16.dp),
                                color = Color(0xFF10141C).copy(alpha = 0.80f),
                                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.14f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    CircularProgressIndicator(
                                        Modifier.size(26.dp),
                                        color = Color.White,
                                        strokeWidth = 2.5.dp,
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            bufferLabel,
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontFeatureSettings = "tnum",
                                            ),
                                            color = Color.White,
                                        )
                                        latestNetworkStatus?.takeIf { latestIsRemoteStream }?.let { speedText ->
                                            Text(
                                                speedText,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                                color = Color.White.copy(alpha = 0.76f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        val topBarHeight = if (isFullscreen && controlsVisibleNow) 56.dp else 0.dp
                        if (!isPip) {
                            val cornerInsets = if (isFullscreen) {
                                Modifier.windowInsetsPadding(tapControlInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                            } else {
                                Modifier
                            }
                            if (latestHudSettings.speedMode == PlayerHudMode.ALWAYS && latestIsRemoteStream) {
                                latestNetworkStatus?.let { speedText ->
                                    PlayerCornerReadout(
                                        text = speedText,
                                        modifier = Modifier
                                            .align(if (latestHudSettings.speedCorner == PlayerHudCorner.TOP_START) Alignment.TopStart else Alignment.TopEnd)
                                            .then(cornerInsets)
                                            .padding(horizontal = 14.dp).padding(top = topBarHeight + 10.dp),
                                    )
                                }
                            }
                            if (latestHudSettings.clockMode == PlayerHudMode.ALWAYS) {
                                val cornerTimeText = when (latestHudSettings.timeKind) {
                                    PlayerTimeReadoutKind.SYSTEM_TIME -> latestDeviceTime
                                    PlayerTimeReadoutKind.PLAYBACK_PROGRESS -> formatPlaybackProgressReadout(liveState.positionMs, liveState.durationMs)
                                }
                                cornerTimeText?.let { text ->
                                    PlayerCornerReadout(
                                        text = text,
                                        modifier = Modifier
                                            .align(if (latestHudSettings.clockCorner == PlayerHudCorner.TOP_START) Alignment.TopStart else Alignment.TopEnd)
                                            .then(cornerInsets)
                                            .padding(horizontal = 14.dp).padding(top = topBarHeight + 10.dp),
                                    )
                                }
                            }
                            androidx.compose.animation.AnimatedVisibility(
                                visible = !controlsVisibleNow && latestHudSettings.bottomProgressBar && liveState.durationMs > 0L,
                                enter = fadeIn(tween(150)),
                                exit = fadeOut(tween(120)),
                                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                            ) {
                                val duration = liveState.durationMs
                                val progress = (liveState.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                                val buffered = (liveState.bufferedPositionMs.toFloat() / duration.toFloat()).coerceIn(progress, 1f)
                                val cachedRanges = streamCache.ranges
                                Canvas(Modifier.fillMaxWidth().height(2.5.dp)) {
                                    drawRect(Color.Black.copy(alpha = 0.42f))
                                    drawRect(Color.White.copy(alpha = 0.14f))
                                    if (buffered > progress) {
                                        drawRect(
                                            color = Color.White.copy(alpha = 0.42f),
                                            topLeft = androidx.compose.ui.geometry.Offset(size.width * progress, 0f),
                                            size = androidx.compose.ui.geometry.Size(size.width * (buffered - progress), size.height),
                                        )
                                    }
                                    for (span in cachedRanges) {
                                        val s = (span.startMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                                        val e = (span.endMs.toFloat() / duration.toFloat()).coerceIn(s, 1f)
                                        if (e > s) {
                                            drawRect(
                                                color = Color.White.copy(alpha = 0.42f),
                                                topLeft = androidx.compose.ui.geometry.Offset(size.width * s, 0f),
                                                size = androidx.compose.ui.geometry.Size(size.width * (e - s), size.height),
                                            )
                                        }
                                    }
                                    if (progress > 0f) {
                                        drawRect(
                                            color = Color.White.copy(alpha = 0.84f),
                                            topLeft = androidx.compose.ui.geometry.Offset.Zero,
                                            size = androidx.compose.ui.geometry.Size(size.width * progress, size.height),
                                        )
                                    }
                                }
                            }
                        }
                        if (!isPip && (isFullscreen || !isTabletStage) && (controlsVisibleNow || touchLocked)) {
                            Box(
                                Modifier
                                    .align(AbsoluteAlignment.CenterLeft)
                                    .then(if (isFullscreen) Modifier.windowInsetsPadding(tapControlInsets.only(WindowInsetsSides.Left)) else Modifier)
                                    .absolutePadding(left = 8.dp),
                            ) {
                                // Retain this anchor while locked, including after a real window rotation.
                                PlayerLockIcon(
                                    R.drawable.ic_lock_open,
                                    "锁定触控",
                                    "触控未锁定",
                                    false,
                                    ::lockTouch,
                                    enabled = !exploration,
                                    modifier = Modifier
                                        .alpha(if (touchLocked) 0f else 1f)
                                        .onGloballyPositioned { touchLockPosition = it.positionInRoot() },
                                )
                            }
                        }
                        if (!isFullscreen && isTabletStage) {
                            Box(
                                Modifier
                                    .matchParentSize()
                                    .border(
                                        width = 0.8.dp,
                                        brush = Brush.verticalGradient(
                                            listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.04f)),
                                        ),
                                        shape = RoundedCornerShape(14.dp),
                                    ),
                            )
                        }
                    }
                }
            }

            val transportDock: @Composable (Boolean) -> Unit = { dockedInTabletCard ->
                val isFullscreenNow = latestFullscreen
                val isMediaSurface = isFullscreenNow
                val downloadItem = latestDownload
                val iconAlphaEnabled = latestControlsEnabled
                val docThemeScheme = when {
                    isFullscreenNow || dockedInTabletCard -> MaterialTheme.colorScheme
                    else -> pageColors
                }
                val docContentColor = when {
                    isFullscreenNow -> FilewayTheme.status.mediaContent
                    dockedInTabletCard -> docThemeScheme.onSurface
                    else -> pageColors.onBackground
                }
                val dockPaddingHorizontal = if (dockedInTabletCard) 4.dp else if (latestLandscapeOrientation) 20.dp else 12.dp
                MaterialTheme(colorScheme = docThemeScheme) {
                    CompositionLocalProvider(LocalContentColor provides docContentColor) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .then(
                                    if (isFullscreenNow) {
                                        val insets = if (exploration) WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
                                        else WindowInsets.displayCutout.union(WindowInsets.captionBar)
                                        Modifier
                                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                                            .windowInsetsPadding(insets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(
                                    start = dockPaddingHorizontal,
                                    end = dockPaddingHorizontal,
                                    bottom = if (isFullscreenNow) 8.dp else 0.dp,
                                )
                                .alpha(if (!isFullscreenNow && touchLocked) .55f else 1f),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    clock((seek ?: pictureSeek?.toFloat() ?: state.positionMs.toFloat()).toLong()),
                                    color = LocalContentColor.current.copy(alpha = .72f),
                                    style = TextStyle(
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    maxLines = 1,
                                    modifier = Modifier.offset(y = if (isFullscreenNow) 4.dp else 0.dp),
                                )
                                Box(Modifier.weight(1f)) {
                                    PlayerSlider(
                                        seek ?: pictureSeek?.toFloat() ?: state.positionMs.toFloat().coerceIn(0f, state.durationMs.toFloat().coerceAtLeast(1f)),
                                        state.durationMs.toFloat().coerceAtLeast(1f),
                                        "播放进度",
                                        iconAlphaEnabled && state.seekable && state.durationMs > 0,
                                        {
                                            if (seek == null) timelineStart = state.positionMs
                                            gestureSeek.reset(); seek = it; touch()
                                        },
                                        { seek?.let { model.player.seek(it.toLong()) }; seek = null; touch() },
                                        clock((seek ?: pictureSeek?.toFloat() ?: state.positionMs.toFloat()).toLong()) + "，共 " + clock(state.durationMs),
                                        downloadedValue = downloadedUntil?.toFloat(),
                                        bufferedValue = state.bufferedPositionMs.toFloat(),
                                        bufferedStartValue = state.positionMs.toFloat(),
                                        cachedRanges = if (state.durationMs > 0) streamCache.ranges.map {
                                            (it.startMs.toFloat() / state.durationMs).coerceIn(0f, 1f) to
                                                (it.endMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
                                        } else emptyList(),
                                        mediaSurface = isMediaSurface,
                                        visualTrackOffset = if (isFullscreenNow) 4.dp else 0.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                Text(
                                    if (state.durationMs > 0) clock(state.durationMs) else "--:--",
                                    color = LocalContentColor.current.copy(alpha = .72f),
                                    style = TextStyle(
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    maxLines = 1,
                                    modifier = Modifier.offset(y = if (isFullscreenNow) 4.dp else 0.dp),
                                )
                            }
                            downloadItem?.let { item ->
                                val percent = when {
                                    item.complete -> 100
                                    item.expectedSize > 0 -> (downloadedBytes.toDouble() * 100 / item.expectedSize).toInt().coerceIn(0, 99)
                                    else -> null
                                }
                                val downloadedLabel = if (percent == null) "已下载 ${readableSize(downloadedBytes)}" else "已下载 $percent%"
                                val coverage = if (item.complete) "已全部下载" else downloadedUntil?.let { "可离线播放至 ${clock(it)}" } ?: "可播放范围暂未知"
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 16.dp)
                                        .padding(horizontal = 8.dp)
                                        .semantics {
                                            contentDescription = "文件下载进度"
                                            stateDescription = "$downloadedLabel，$coverage"
                                            progressBarRangeInfo = if (percent == null) ProgressBarRangeInfo.Indeterminate
                                                else ProgressBarRangeInfo(percent / 100f, 0f..1f)
                                        },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(downloadedLabel, color = LocalContentColor.current.copy(alpha = .72f), fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, modifier = Modifier.weight(1f))
                                    Text(coverage, color = LocalContentColor.current.copy(alpha = .72f), fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1)
                                }
                            }
                            BoxWithConstraints(Modifier.fillMaxWidth()) {
                                // Reserve a full touch target per control. On narrow phones the
                                // range badge shares the shorter options row, not the six icons.
                                val badgeOnOptionsRow = maxWidth < 360.dp
                                val transport: @Composable RowScope.() -> Unit = {
                                    Box(
                                        modifier = Modifier.size(48.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Surface(
                                            onClick = { touch(); model.togglePlayback() },
                                            enabled = iconAlphaEnabled,
                                            modifier = Modifier.size(40.dp),
                                            shape = CircleShape,
                                            color = if (useHostChrome) MaterialTheme.colorScheme.primaryContainer else Color.White.copy(alpha = 0.16f),
                                            border = if (useHostChrome) null else BorderStroke(0.5.dp, Color.White.copy(alpha = 0.22f)),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                FilewayIcon(
                                                    if (state.playing) R.drawable.art_pause else R.drawable.art_play,
                                                    if (state.playing) "暂停播放" else "开始播放",
                                                    Modifier.size(22.dp),
                                                    tint = if (useHostChrome) MaterialTheme.colorScheme.onPrimaryContainer else Color.White,
                                                )
                                            }
                                        }
                                    }
                                    PlayerIcon(
                                        R.drawable.ic_skip_next,
                                        "下一个视频",
                                        { touch(); model.nextMedia() },
                                        iconAlphaEnabled && queue?.hasNext == true,
                                    )
                                    PlayerIcon(
                                        R.drawable.ic_playlist_play,
                                        "播放列表",
                                        { touch(); sheet = PlayerSheet.QUEUE },
                                        iconAlphaEnabled && queue != null,
                                        description = queue?.let { "第 ${it.index + 1} 项，共 ${it.items.size} 项" } ?: "无播放列表",
                                    )
                                    if (!badgeOnOptionsRow) PlayerRangeBadge(activeOutput, Modifier.padding(horizontal = 6.dp))
                                }
                                val options: @Composable RowScope.() -> Unit = {
                                    val audioTitle = state.audio.firstOrNull { it.id == state.selectedAudio }?.title ?: "暂无音轨"
                                    val subtitleTitle = state.subtitles.firstOrNull { it.id == state.selectedSubtitle }?.title ?: "关闭"
                                    if (badgeOnOptionsRow) PlayerRangeBadge(activeOutput)
                                    PlayerLabel("${state.rate}×", "播放速度", iconAlphaEnabled) { touch(); sheet = PlayerSheet.SPEED }
                                    PlayerIcon(
                                        R.drawable.ic_audio_track,
                                        "选择音轨",
                                        { touch(); sheet = PlayerSheet.AUDIO },
                                        iconAlphaEnabled && state.audio.isNotEmpty(),
                                        description = (if (state.pendingAudio != null) "正在切换，当前音轨：" else "当前音轨：") + audioTitle,
                                    )
                                    PlayerIcon(
                                        R.drawable.ic_subtitles,
                                        "选择字幕",
                                        { touch(); sheet = PlayerSheet.SUBTITLE },
                                        iconAlphaEnabled,
                                        description = (if (state.pendingSubtitle != null) "正在切换，当前字幕：" else "当前字幕：") + subtitleTitle,
                                    )
                                    PlayerIcon(R.drawable.ic_settings, "画面与播放设置", { touch(); sheet = PlayerSheet.PICTURE }, iconAlphaEnabled && !changingDecoder)
                                }
                                val display: @Composable RowScope.() -> Unit = {
                                    if (pictureInPicture?.supported == true) {
                                        PlayerIcon(
                                            R.drawable.ic_pip,
                                            "画中画",
                                            {
                                                cancelGesture(); sheet = null
                                                if (!pictureInPicture.enter()) notices.show("暂时无法进入画中画，请检查系统画中画权限")
                                            },
                                            iconAlphaEnabled && state.firstFrameRendered,
                                        )
                                    }
                                    if (!isFullscreenNow && onToggleFullscreen == null && !isTabletWindow) {
                                        PlayerIcon(R.drawable.ic_portrait_fullscreen, "竖屏全屏", { changeDisplay(PlayerDisplayMode.PORTRAIT_FULLSCREEN) }, !touchLocked)
                                    }
                                    PlayerIcon(
                                        if (isFullscreenNow) R.drawable.art_fullscreen_off else R.drawable.art_fullscreen_on,
                                        if (isFullscreenNow) "退出全屏" else "全屏播放",
                                        { changeDisplay(if (isFullscreenNow) PlayerDisplayMode.AUTOMATIC else PlayerDisplayMode.LANDSCAPE_FULLSCREEN) },
                                        !touchLocked,
                                    )
                                }
                                val singleRowThreshold = if (dockedInTabletCard) 552.dp else 600.dp
                                if (maxWidth >= singleRowThreshold) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        transport()
                                        Spacer(Modifier.weight(1f))
                                        options()
                                        display()
                                    }
                                } else {
                                    Column(Modifier.fillMaxWidth()) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            transport()
                                            Spacer(Modifier.weight(1f))
                                            display()
                                        }
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceEvenly,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) { options() }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Paint first, then inset only interactive content.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        when {
                            fullscreen -> FilewayTheme.status.mediaCanvas
                            useHostChrome -> hostColors.background
                            else -> pageColors.background
                        },
                    ),
            ) {
                if (!fullscreen && !useHostChrome) {
                    PlayerAmbient(artwork.atmosphere, state.playing && gestureForeground, Modifier.fillMaxSize())
                }
                BoxWithConstraints(
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (fullscreen) Modifier
                            else {
                                val sides = if (embedded) WindowInsetsSides.End + WindowInsetsSides.Bottom
                                else WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
                                Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(sides))
                            },
                        )
                        .onGloballyPositioned { playerPosition = it.positionInRoot() },
                ) {
                    val landscape = maxWidth > maxHeight
                    val controlInsets = if (exploration) WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
                    else WindowInsets.displayCutout.union(WindowInsets.captionBar)
                    val headerDensity = LocalDensity.current
                    val controlPadding = if (landscape) 20.dp else 12.dp
                    val downloadCoverageHeight = with(headerDensity) { 16.sp.toDp() }
                    val portraitControlsReserve = (if (maxWidth - controlPadding * 2 >= 600.dp) 96.dp else 144.dp) +
                        if (download != null) downloadCoverageHeight else 0.dp
                    val portraitStageHeight = maxWidth / (16f / 9f) + portraitControlsReserve

                    if (useTabletTheater) {
                        val theaterAvailableWidth = this.maxWidth
                        val theaterAvailableHeight = this.maxHeight
                        val standaloneCinema = !embedded && theaterAvailableWidth >= 800.dp
                        val hasQueue = queue != null && queue.items.size > 1
                        var rightPaneExpanded by rememberSaveable(file.mediaKey) { mutableStateOf(true) }
                        var userRightRatio by rememberSaveable { mutableStateOf<Float?>(null) }
                        val defaultRightRatio = if (hasQueue) 0.30f else 0.24f
                        val activeRightRatio = (userRightRatio ?: defaultRightRatio).coerceIn(0.20f, 0.42f)
                        val maxVideoHeight = (theaterAvailableHeight * if (landscape) 0.64f else 0.46f).coerceIn(200.dp, 580.dp)
                        val videoAspect = if (state.width > 0 && state.height > 0) {
                            (state.width.toFloat() / state.height.toFloat()).coerceIn(0.75f, 2.35f)
                        } else {
                            16f / 9f
                        }

                        val theaterStageCard: @Composable () -> Unit = {
                            Column(
                                Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                BoxWithConstraints(
                                    Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val innerMaxW = this.maxWidth
                                    val idealW = minOf(innerMaxW, maxVideoHeight * videoAspect)
                                    val stageH = (idealW / videoAspect).coerceIn(160.dp, maxVideoHeight)
                                    val stageW = (stageH * videoAspect).coerceAtMost(innerMaxW)
                                    val stageShape = RoundedCornerShape(14.dp)
                                    videoSurfaceStage(
                                        Modifier
                                            .width(stageW)
                                            .height(stageH)
                                            .shadow(
                                                elevation = 16.dp,
                                                shape = stageShape,
                                                ambientColor = Color.Black.copy(alpha = 0.50f),
                                                spotColor = Color.Black.copy(alpha = 0.55f),
                                            )
                                            .clip(stageShape),
                                    )
                                }
                                transportDock(true)
                            }
                        }

                        Column(Modifier.fillMaxSize().then(if (touchLocked) Modifier.clearAndSetSemantics {} else Modifier)) {
                            val topSides = if (embedded) WindowInsetsSides.Top + WindowInsetsSides.End
                            else WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                            Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(topSides))) {
                                FilewayTopAppBar(
                                    title = file.name,
                                    subtitle = if (state.width > 0 && state.height > 0) "${state.width} × ${state.height}" else null,
                                    leadingIcon = if (onExpandLeftPane != null) R.drawable.ic_menu else if (embedded) R.drawable.ic_close else R.drawable.ic_arrow_back,
                                    leadingDescription = if (onExpandLeftPane != null) "展开文件列表" else if (embedded) "关闭视频播放" else "返回文件",
                                    onLeadingClick = if (onExpandLeftPane != null) onExpandLeftPane else model::leavePlayer,
                                    containerColor = if (useHostChrome) hostColors.background else Color.Transparent,
                                    actions = {
                                        if (hudSettings.speedMode == PlayerHudMode.WITH_CONTROLS) {
                                            networkStatus?.let { PlayerNetworkStatus(it) }
                                        }
                                        if (hudSettings.clockMode == PlayerHudMode.WITH_CONTROLS) {
                                            resolvedTimeText?.let { timeText ->
                                                PlayerHudClockText(
                                                    time = timeText,
                                                    color = if (useHostChrome) hostColors.onSurfaceVariant else Color.White.copy(alpha = 0.88f),
                                                )
                                            }
                                        }
                                        if (onExpandLeftPane != null) {
                                            PlayerIcon(R.drawable.ic_close, "关闭视频播放", model::leavePlayer)
                                        }
                                        if (standaloneCinema && landscape) {
                                            PlayerLabel(
                                                text = if (rightPaneExpanded) "收起侧栏" else "展开侧栏",
                                                label = if (rightPaneExpanded) "收起右侧信息栏" else "展开右侧信息栏",
                                                enabled = !touchLocked,
                                            ) {
                                                rightPaneExpanded = !rightPaneExpanded
                                                touch()
                                            }
                                        }
                                        PlayerTvHandoffIcon(model, file, client.previewScope, enabled = controlsEnabled)
                                        PlayerIcon(R.drawable.ic_info, "播放信息", { touch(); sheet = PlayerSheet.SOURCE })
                                    },
                                )
                                HorizontalDivider(
                                    color = if (useHostChrome) hostColors.outlineVariant.copy(alpha = 0.55f)
                                    else Color.White.copy(alpha = 0.12f),
                                )
                                FilewaySessionNotice(model)
                            }

                            if (standaloneCinema) {
                                val usableWidth = (theaterAvailableWidth - 40.dp).coerceAtLeast(320.dp)
                                val targetRightWidth = if (landscape) {
                                    if (rightPaneExpanded) (usableWidth * activeRightRatio).coerceIn(236.dp, 420.dp) else 0.dp
                                } else {
                                    (theaterAvailableWidth - 60.dp) / 2.75f
                                }
                                val animatedRightWidth by animateDpAsState(
                                    targetValue = targetRightWidth,
                                    animationSpec = spring(
                                        stiffness = Spring.StiffnessMediumLow,
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                    ),
                                    label = "theaterRightPaneWidth",
                                )
                                val showRightPane = animatedRightWidth > 8.dp
                                val rightListState = rememberLazyListState(
                                    initialFirstVisibleItemIndex = if (hasQueue) (queue?.index ?: 0).coerceAtLeast(0) else 0,
                                )

                                Row(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(if (landscape && showRightPane) 4.dp else 0.dp),
                                ) {
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight(),
                                        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                                    ) {
                                        if (landscape) {
                                            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                                val pictureWidth = minOf(maxWidth, maxHeight * videoAspect)
                                                val pictureHeight = pictureWidth / videoAspect
                                                val stageShape = RoundedCornerShape(14.dp)
                                                videoSurfaceStage(
                                                    Modifier
                                                        .width(pictureWidth)
                                                        .height(pictureHeight)
                                                        .shadow(
                                                            elevation = 18.dp,
                                                            shape = stageShape,
                                                            ambientColor = Color.Black.copy(alpha = 0.55f),
                                                            spotColor = Color.Black.copy(alpha = 0.60f),
                                                        )
                                                        .clip(stageShape),
                                                )
                                            }
                                            transportDock(true)
                                        } else {
                                            Column(Modifier.verticalScroll(rememberScrollState())) { theaterStageCard() }
                                        }
                                    }
                                    if (landscape && rightPaneExpanded) {
                                        val dragDensity = LocalDensity.current
                                        Box(
                                            Modifier
                                                .fillMaxHeight()
                                                .width(16.dp)
                                                .draggable(
                                                    orientation = Orientation.Horizontal,
                                                    state = rememberDraggableState { deltaPx ->
                                                        val totalPx = with(dragDensity) { usableWidth.toPx() }.coerceAtLeast(1f)
                                                        val current = userRightRatio ?: defaultRightRatio
                                                        userRightRatio = (current - deltaPx / totalPx).coerceIn(0.20f, 0.42f)
                                                    },
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Box(
                                                Modifier
                                                    .width(3.dp)
                                                    .height(40.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.22f)),
                                            )
                                        }
                                    }
                                    if (showRightPane) {
                                        LazyColumn(
                                            state = rightListState,
                                            modifier = Modifier
                                                .width(animatedRightWidth)
                                                .fillMaxHeight()
                                                .semantics { contentDescription = "播放详情与队列" },
                                            verticalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            if (hasQueue && landscape) {
                                                queue?.let { snapshot ->
                                                    item(key = "upcoming-header") {
                                                        Row(
                                                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                        ) {
                                                            Text("选集 / 播放列表", style = MaterialTheme.typography.titleSmall)
                                                            Text(
                                                                "${snapshot.index + 1} / ${snapshot.items.size}",
                                                                style = FilewayTheme.text.metadata.copy(fontFeatureSettings = "tnum"),
                                                                color = activeThemeScheme.onSurfaceVariant,
                                                            )
                                                        }
                                                    }
                                                    itemsIndexed(snapshot.items, key = { _, next -> next.mediaKey }) { index, next ->
                                                        val playing = index == snapshot.index
                                                        val itemShape = RoundedCornerShape(12.dp)
                                                        val progress = if (playing && state.durationMs > 0) {
                                                            (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
                                                        } else 0f
                                                        Surface(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .clip(itemShape)
                                                                .clickable(enabled = !playing && !client.busy && !touchLocked, role = Role.Button) {
                                                                    model.navigateMedia(index); touch()
                                                                },
                                                            shape = itemShape,
                                                            color = if (playing) activeThemeScheme.primary.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.055f),
                                                            border = BorderStroke(
                                                                if (playing) 1.dp else 0.75.dp,
                                                                if (playing) activeThemeScheme.primary.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.10f),
                                                            ),
                                                        ) {
                                                            Column(Modifier.fillMaxWidth()) {
                                                                Row(
                                                                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(8.dp),
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                                ) {
                                                                    Box(
                                                                        Modifier
                                                                            .width(84.dp)
                                                                            .aspectRatio(16f / 9f)
                                                                            .clip(RoundedCornerShape(8.dp)),
                                                                    ) {
                                                                        if (next.path.startsWith("catalog-ep:")) {
                                                                            Box(
                                                                                Modifier
                                                                                    .matchParentSize()
                                                                                    .background(
                                                                                        if (playing) activeThemeScheme.primary.copy(alpha = 0.24f)
                                                                                        else Color.White.copy(alpha = 0.08f),
                                                                                    ),
                                                                                contentAlignment = Alignment.Center,
                                                                            ) {
                                                                                Text(
                                                                                    "E${(index + 1).toString().padStart(2, '0')}",
                                                                                    style = MaterialTheme.typography.labelLarge.copy(
                                                                                        fontFamily = FontFamily.Monospace,
                                                                                        fontFeatureSettings = "tnum",
                                                                                        fontWeight = FontWeight.SemiBold,
                                                                                    ),
                                                                                    color = if (playing) activeThemeScheme.primary else Color.White.copy(alpha = 0.85f),
                                                                                )
                                                                            }
                                                                        } else if (next.path.startsWith("device-file:")) {
                                                                            val localFile = remember(next.path) { java.io.File(next.path.removePrefix("device-file:")) }
                                                                            LocalVideoThumbnail(localFile, Modifier.matchParentSize(), ContentScale.Crop)
                                                                        } else {
                                                                            MediaThumbnail(model, next, Modifier.matchParentSize(), showStatusText = false)
                                                                        }
                                                                        Box(
                                                                            Modifier
                                                                                .align(Alignment.TopStart)
                                                                                .padding(4.dp)
                                                                                .clip(RoundedCornerShape(4.dp))
                                                                                .background(Color.Black.copy(alpha = 0.62f))
                                                                                .padding(horizontal = 5.dp, vertical = 1.dp),
                                                                        ) {
                                                                            Text(
                                                                                "${index + 1}",
                                                                                style = TextStyle(
                                                                                    fontSize = 10.sp,
                                                                                    fontFamily = FontFamily.Monospace,
                                                                                    fontFeatureSettings = "tnum",
                                                                                ),
                                                                                color = Color.White,
                                                                            )
                                                                        }
                                                                    }
                                                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                                        PlayerFileName(
                                                                            next.name,
                                                                            style = FilewayTheme.text.compactName,
                                                                            color = if (playing) activeThemeScheme.primary else activeThemeScheme.onSurface,
                                                                            maxLines = 2,
                                                                        )
                                                                        if (playing) {
                                                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                                                FilewayIcon(
                                                                                    if (state.playing) R.drawable.art_play else R.drawable.art_pause,
                                                                                    null,
                                                                                    Modifier.size(12.dp),
                                                                                    tint = activeThemeScheme.primary,
                                                                                )
                                                                                Text(
                                                                                    if (state.playing) "正在播放" else "当前",
                                                                                    style = MaterialTheme.typography.labelSmall,
                                                                                    color = activeThemeScheme.primary,
                                                                                )
                                                                            }
                                                                        }
                                                                    }
                                                                }
                                                                if (progress > 0f) {
                                                                    Box(
                                                                        Modifier
                                                                            .fillMaxWidth()
                                                                            .height(2.5.dp)
                                                                            .background(Color.White.copy(alpha = 0.08f)),
                                                                    ) {
                                                                        Box(
                                                                            Modifier
                                                                                .fillMaxWidth(progress)
                                                                                .fillMaxHeight()
                                                                                .background(activeThemeScheme.primary),
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            if (!hasQueue) {
                                                item(key = "video-information") {
                                                    PlayerInformation(
                                                        model, file, client.previewScope, state, activeOutput,
                                                        harmoniousSurface = useHostChrome,
                                                    )
                                                }
                                                item(key = "track-information") {
                                                    PlayerTrackInformation(
                                                        state,
                                                        controlsEnabled,
                                                        audio = { touch(); sheet = PlayerSheet.AUDIO },
                                                        subtitles = { touch(); sheet = PlayerSheet.SUBTITLE },
                                                        harmoniousSurface = useHostChrome,
                                                        picture = { touch(); sheet = PlayerSheet.PICTURE },
                                                        pictureLabel = outputLabel,
                                                    )
                                                }
                                            } else {
                                                item(key = "track-information") {
                                                    PlayerTrackInformation(
                                                        state,
                                                        controlsEnabled,
                                                        audio = { touch(); sheet = PlayerSheet.AUDIO },
                                                        subtitles = { touch(); sheet = PlayerSheet.SUBTITLE },
                                                        harmoniousSurface = useHostChrome,
                                                        picture = { touch(); sheet = PlayerSheet.PICTURE },
                                                        pictureLabel = outputLabel,
                                                    )
                                                }
                                                item(key = "video-information") {
                                                    PlayerInformation(
                                                        model, file, client.previewScope, state, activeOutput,
                                                        harmoniousSurface = useHostChrome,
                                                    )
                                                }
                                                if (!landscape) {
                                                    queue?.takeIf { it.hasNext }?.let { snapshot ->
                                                        val firstIndex = snapshot.index + 1
                                                        val rows = snapshot.items.subList(firstIndex, snapshot.items.size)
                                                        item(key = "upcoming-header") {
                                                            Row(
                                                                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                            ) {
                                                                Text("接下来", style = MaterialTheme.typography.titleSmall)
                                                                Text(
                                                                    "${rows.size} 项",
                                                                    style = FilewayTheme.text.metadata.copy(fontFeatureSettings = "tnum"),
                                                                    color = activeThemeScheme.onSurfaceVariant,
                                                                )
                                                            }
                                                        }
                                                        itemsIndexed(rows, key = { _, next -> next.mediaKey }) { offset, next ->
                                                            val index = firstIndex + offset
                                                            PlayerInformationCard(
                                                                modifier = Modifier
                                                                    .clip(RoundedCornerShape(12.dp))
                                                                    .clickable(enabled = !client.busy && !touchLocked, role = Role.Button) {
                                                                        model.navigateMedia(index); touch()
                                                                    },
                                                                contentPadding = 8.dp,
                                                                harmoniousSurface = useHostChrome,
                                                            ) {
                                                                Row(
                                                                    Modifier.fillMaxWidth().heightIn(min = 56.dp),
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                                ) {
                                                                    MediaThumbnail(
                                                                        model, next,
                                                                        Modifier.width(84.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)),
                                                                        showStatusText = false,
                                                                    )
                                                                    PlayerFileName(
                                                                        next.name,
                                                                        style = FilewayTheme.text.fileName,
                                                                        color = activeThemeScheme.onSurface,
                                                                        modifier = Modifier.weight(1f),
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                val twoColCards = theaterAvailableWidth >= 560.dp
                                LazyColumn(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .semantics { contentDescription = "播放详情" },
                                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    item(key = "theater-stage") { theaterStageCard() }
                                    item(key = "video-and-track-info") {
                                        if (twoColCards) {
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                PlayerInformation(
                                                    model,
                                                    file,
                                                    client.previewScope,
                                                    state,
                                                    activeOutput,
                                                    modifier = Modifier.weight(1f),
                                                    harmoniousSurface = useHostChrome,
                                                )
                                                PlayerTrackInformation(
                                                    state,
                                                    controlsEnabled,
                                                    audio = { touch(); sheet = PlayerSheet.AUDIO },
                                                    subtitles = { touch(); sheet = PlayerSheet.SUBTITLE },
                                                    modifier = Modifier.weight(1f),
                                                    harmoniousSurface = useHostChrome,
                                                )
                                            }
                                        } else {
                                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                                PlayerInformation(
                                                    model,
                                                    file,
                                                    client.previewScope,
                                                    state,
                                                    activeOutput,
                                                    harmoniousSurface = useHostChrome,
                                                )
                                                PlayerTrackInformation(
                                                    state,
                                                    controlsEnabled,
                                                    audio = { touch(); sheet = PlayerSheet.AUDIO },
                                                    subtitles = { touch(); sheet = PlayerSheet.SUBTITLE },
                                                    harmoniousSurface = useHostChrome,
                                                )
                                            }
                                        }
                                    }
                                    queue?.takeIf { it.hasNext }?.let { snapshot ->
                                        val upcoming = snapshot.items.drop(snapshot.index + 1)
                                        item(key = "upcoming-header") {
                                            Row(
                                                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text("接下来", style = MaterialTheme.typography.titleSmall)
                                                Text("${upcoming.size} 项", style = FilewayTheme.text.metadata, color = activeThemeScheme.onSurfaceVariant)
                                            }
                                        }
                                        itemsIndexed(upcoming, key = { _, next -> next.mediaKey }) { offset, next ->
                                            PlayerInformationCard(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable(enabled = !client.busy && !touchLocked, role = Role.Button) {
                                                        model.navigateMedia(snapshot.index + offset + 1); touch()
                                                    },
                                                contentPadding = 8.dp,
                                                harmoniousSurface = useHostChrome,
                                            ) {
                                                Row(
                                                    Modifier.fillMaxWidth().heightIn(min = 56.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                ) {
                                                    MediaThumbnail(
                                                        model,
                                                        next,
                                                        Modifier.width(84.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)),
                                                        showStatusText = false,
                                                    )
                                                    PlayerFileName(
                                                        next.name,
                                                        style = FilewayTheme.text.fileName,
                                                        color = activeThemeScheme.onSurface,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxSize().then(if (touchLocked) Modifier.clearAndSetSemantics {} else Modifier)) {
                            if (!fullscreen) Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
                                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                    .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    PlayerIcon(R.drawable.ic_arrow_back, "返回文件", model::leavePlayer)
                                    Text(file.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                                    if (hudSettings.speedMode == PlayerHudMode.WITH_CONTROLS) {
                                        networkStatus?.let { PlayerNetworkStatus(it) }
                                    }
                                    if (hudSettings.clockMode == PlayerHudMode.WITH_CONTROLS) {
                                        resolvedTimeText?.let { timeText ->
                                            PlayerHudClockText(timeText, color = Color.White.copy(alpha = 0.88f))
                                        }
                                    }
                                    PlayerTvHandoffIcon(model, file, client.previewScope, enabled = controlsEnabled)
                                        PlayerIcon(R.drawable.ic_info, "播放信息", { touch(); sheet = PlayerSheet.SOURCE })
                                }
                                FilewaySessionNotice(model)
                            }
                            // Portrait keeps transport below the picture. Fullscreen uses the entire viewport with controls over the video.
                            val stage = if (fullscreen) Modifier.weight(1f) else Modifier.fillMaxWidth().height(portraitStageHeight)
                            CompositionLocalProvider(LocalContentColor provides FilewayTheme.status.mediaContent) {
                                Box(stage.background(if (fullscreen) Color.Black else Color.Transparent)) {
                                    if (!fullscreen) Box(
                                        Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .height(portraitControlsReserve)
                                            .background(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), endY = with(headerDensity) { 72.dp.toPx() })),
                                    )
                                    videoSurfaceStage(
                                        Modifier
                                            .fillMaxSize()
                                            .padding(bottom = if (fullscreen) 0.dp else portraitControlsReserve),
                                    )
                                    androidx.compose.animation.AnimatedVisibility(
                                        showControls && fullscreen,
                                        enter = fadeIn(tween(140)),
                                        exit = fadeOut(tween(if (!fullscreen || sheet != null || touchLocked || holding) 0 else 140)),
                                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                                    ) {
                                        Box(
                                            Modifier
                                                .fillMaxWidth()
                                                .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
                                                .windowInsetsPadding(controlInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
                                        ) {
                                            Row(
                                                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                PlayerIcon(R.drawable.ic_arrow_back, "退出全屏并返回详情", { changeDisplay(PlayerDisplayMode.AUTOMATIC) })
                                                Text(file.name, style = FilewayTheme.text.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                                                if (hudSettings.speedMode == PlayerHudMode.WITH_CONTROLS) {
                                                    networkStatus?.let { PlayerNetworkStatus(it) }
                                                }
                                                if (hudSettings.clockMode == PlayerHudMode.WITH_CONTROLS) {
                                                    resolvedTimeText?.let { timeText ->
                                                        PlayerHudClockText(timeText, color = Color.White)
                                                    }
                                                }
                                                PlayerTvHandoffIcon(model, file, client.previewScope, enabled = controlsEnabled)
                                                PlayerIcon(R.drawable.ic_info, "播放信息", { touch(); sheet = PlayerSheet.SOURCE })
                                            }
                                        }
                                    }
                                    androidx.compose.animation.AnimatedVisibility(
                                        !fullscreen || showControls,
                                        enter = fadeIn(tween(140)),
                                        exit = fadeOut(tween(if (sheet != null || touchLocked || holding) 0 else 140)),
                                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                                    ) {
                                        transportDock(false)
                                    }
                                }
                            }
                            if (!fullscreen) LazyColumn(
                                Modifier
                                    .weight(1f)
                                    .semantics { contentDescription = "播放详情" }
                                    .padding(horizontal = 16.dp),
                                contentPadding = PaddingValues(vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                item(key = "video-information") { PlayerInformation(model, file, client.previewScope, state, activeOutput) }
                                if (queue?.hasNext != true) item(key = "track-information") {
                                    PlayerTrackInformation(
                                        state,
                                        controlsEnabled,
                                        audio = { touch(); sheet = PlayerSheet.AUDIO },
                                        subtitles = { touch(); sheet = PlayerSheet.SUBTITLE },
                                    )
                                }
                                queue?.takeIf { it.hasNext }?.let { snapshot ->
                                    val upcoming = snapshot.items.drop(snapshot.index + 1)
                                    item(key = "upcoming-header") {
                                        Row(
                                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text("接下来", style = MaterialTheme.typography.titleSmall)
                                            Text("${upcoming.size} 项", style = FilewayTheme.text.metadata, color = pageColors.onSurfaceVariant)
                                        }
                                    }
                                    itemsIndexed(upcoming, key = { _, next -> next.mediaKey }) { offset, next ->
                                        PlayerInformationCard(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable(enabled = !client.busy && !touchLocked, role = Role.Button) {
                                                    model.navigateMedia(snapshot.index + offset + 1); touch()
                                                },
                                            contentPadding = 8.dp,
                                        ) {
                                            Row(
                                                Modifier.fillMaxWidth().heightIn(min = 56.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                MediaThumbnail(model, next, Modifier.width(80.dp).aspectRatio(16f / 9f), showStatusText = false)
                                                PlayerFileName(
                                                    next.name,
                                                    style = FilewayTheme.text.fileName,
                                                    color = FilewayTheme.status.mediaContent,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                if (sheet == null) PlayerSnackbarHost(feedback, Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp)
                    .then(if (touchLocked) Modifier.clearAndSetSemantics {} else Modifier))
                if (touchLocked && !pipMode) {
                    // The topmost input layer covers controls as well as the picture. System Back unlocks first.
                    Box(Modifier.fillMaxSize()
                        .clearAndSetSemantics {
                            contentDescription = "触控已锁定"
                            onClick("显示或隐藏解锁按钮") { toggleUnlock(); true }
                        }
                        .pointerInput(Unit) { detectTapGestures(onTap = { toggleUnlock() }) })
                    androidx.compose.animation.AnimatedVisibility(unlockVisible, enter = fadeIn(tween(140)), exit = fadeOut(tween(140)),
                        modifier = Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset {
                            val position = touchLockPosition - playerPosition
                            IntOffset(position.x.roundToInt(), position.y.roundToInt())
                        }) {
                        PlayerLockIcon(R.drawable.ic_lock, "解除触控锁定", "触控已锁定", true, ::unlockTouch,
                            enabled = unlockVisible)
                    }
                }
                if (sheet != null && !pipMode) io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaTheme(
                    pageColors, fullscreen) { PlayerPanel(windowLayout.widthDp > windowLayout.heightDp, fullscreen && !exploration, when (sheet) { PlayerSheet.AUDIO -> "音轨"; PlayerSheet.SUBTITLE -> "字幕"; PlayerSheet.SUBTITLE_ADJUST -> "字幕调整"; PlayerSheet.SUBTITLE_FONT -> "字幕字体"; PlayerSheet.SPEED -> "播放速度"; PlayerSheet.SPEED_PRESETS -> "倍速预设"; PlayerSheet.SPEED_EDIT -> if (editingHoldRate) "长按倍速" else "自定义倍速"; PlayerSheet.EXTERNAL -> "外挂字幕"; PlayerSheet.QUEUE -> "播放列表"; PlayerSheet.DECODER -> "播放设置"; PlayerSheet.PICTURE -> "画面设置"; else -> "播放信息" }, { sheet = null; touch() }, back = if (sheet == PlayerSheet.SUBTITLE_ADJUST) {
                    { sheet = PlayerSheet.SUBTITLE; touch() }
                } else if (sheet == PlayerSheet.DECODER) {
                    { sheet = PlayerSheet.PICTURE; touch() }
                } else if (sheet == PlayerSheet.SUBTITLE_FONT) {
                    { sheet = PlayerSheet.SUBTITLE_ADJUST; touch() }
                } else if (sheet == PlayerSheet.SPEED_EDIT || sheet == PlayerSheet.SPEED_PRESETS) {
                    { sheet = PlayerSheet.SPEED; speedError = null; touch() }
                } else null, feedback = feedback, backLabel = when (sheet) { PlayerSheet.DECODER -> "返回画面设置"; PlayerSheet.SPEED_EDIT, PlayerSheet.SPEED_PRESETS -> "返回播放速度"; PlayerSheet.SUBTITLE_FONT -> "返回字幕调整"; else -> "返回字幕轨道" },
                    floating = useTabletTheater && isTabletWindow,
                    lightPanel = useHostChrome && isTabletWindow && hostColors.background.luminance() > .5f,
                    ambientTint = artwork.atmosphere.firstOrNull() ?: Color.Unspecified,
                    headerDetail = if (sheet == PlayerSheet.QUEUE) queue?.let { "${it.index + 1} / ${it.items.size}" } else null,
                    feedbackBottomInset = if (sheet == PlayerSheet.SUBTITLE_ADJUST) with(LocalDensity.current) { subtitleFooterHeight.toDp() } else 0.dp) {
                    val pictureMode = playerPictureMode(
                        state, activeOutput, picture, sdrToneMapping, toneMapping,
                        sdk = android.os.Build.VERSION.SDK_INT,
                        busy = client.busy || changingDecoder,
                        temporaryPreview = !deviceVideo && !catalog && model.isTemporaryContent(file),
                    )
                    when (sheet) {
                        PlayerSheet.QUEUE -> queue?.let { snapshot ->
                            PlayerQueuePanel(model, snapshot, state.playing, state.durationMs, choose = { index ->
                                model.navigateMedia(index); sheet = null; touch()
                            })
                        }
                        PlayerSheet.AUDIO, PlayerSheet.SUBTITLE -> {
                            val audio = sheet == PlayerSheet.AUDIO
                            PlayerTrackList(
                                tracks = if (audio) state.audio else state.subtitles,
                                selected = if (audio) state.selectedAudio else state.selectedSubtitle,
                                pending = if (audio) state.pendingAudio else state.pendingSubtitle,
                                subtitle = !audio,
                                header = if (audio) null else { {
                                    PlayerSubtitleHomeActions(
                                        downloadLocal = !model.canBrowseServerSubtitles,
                                        loading = state.subtitleLoading,
                                        readingDocument = readingDocument,
                                        onAdjust = { sheet = PlayerSheet.SUBTITLE_ADJUST; touch() },
                                        onServerSubtitle = {
                                            if (model.canBrowseServerSubtitles) { sheet = PlayerSheet.EXTERNAL; touch() }
                                            else notices.show(model.serverSubtitleUnavailableReason ?: "请先连接视频原来的服务器")
                                        },
                                        onLocalSubtitle = {
                                            documentGeneration = model.player.state.value.mediaGeneration
                                            touch()
                                            try { subtitleDocument.launch(arrayOf("*/*")) }
                                            catch (_: android.content.ActivityNotFoundException) {
                                                documentGeneration = null
                                                notices.show("此设备没有可用的文件选择器")
                                            }
                                        },
                                    )
                                } },
                            ) {
                                if (audio) model.player.audio(it) else model.player.subtitle(it)
                                touch()
                            }
                        }
                        PlayerSheet.SUBTITLE_ADJUST -> PlayerSubtitleAdjustments(
                            delayMs = state.subtitleDelayMs,
                            codec = state.subtitles.firstOrNull { it.id == state.selectedSubtitle }?.codec.orEmpty(),
                            offsetText = subtitleOffset,
                            onOffsetText = { subtitleOffset = it; subtitleOffsetError = null },
                            offsetError = subtitleOffsetError,
                            onDelay = model.player::subtitleDelay,
                            onApplyOffset = {
                                val delay = io.github.kkwans.nasfilebrowser.data.parseSubtitleDelayMillis(subtitleOffset)
                                if (delay == null) subtitleOffsetError = "请输入 -600 到 600 秒"
                                else { model.player.subtitleDelay(delay); subtitleOffsetError = null }
                            },
                            appearance = subtitlePreview,
                            onAppearance = ::previewSubtitle,
                            onChooseFont = { sheet = PlayerSheet.SUBTITLE_FONT; touch() },
                            canSave = subtitlePreview != savedSubtitleAppearance,
                            saving = savingSubtitle,
                            onFooterHeight = { subtitleFooterHeight = it },
                            onSaveAppearance = {
                                if (!savingSubtitle) {
                                    savingSubtitle = true
                                    val value = subtitlePreview
                                    uiScope.launch {
                                        val success = try { model.playbackPreferences.saveTextSubtitleAppearance(value); true }
                                            catch (cancelled: CancellationException) { throw cancelled }
                                            catch (_: Exception) { false }
                                            finally { savingSubtitle = false }
                                        notices.show(if (success) "已设为默认字幕外观" else "字幕外观保存失败，请重试")
                                    }
                                }
                            },
                        )
                        PlayerSheet.SUBTITLE_FONT -> PlayerSubtitleFontPicker(subtitlePreview,
                            defaultFontKey = savedSubtitleAppearance.fontKey, saving = savingSubtitle,
                            onChoose = { previewSubtitle(it); touch() },
                            onUseOnce = { sheet = PlayerSheet.SUBTITLE_ADJUST; touch() },
                            onSetDefault = {
                                if (!savingSubtitle) {
                                    savingSubtitle = true
                                    val fontKey = subtitlePreview.fontKey
                                    val sourceKey = file.mediaKey
                                    uiScope.launch {
                                        val success = try { model.playbackPreferences.saveDefaultSubtitleFont(fontKey); true }
                                            catch (cancelled: CancellationException) { throw cancelled }
                                            catch (_: Exception) { false }
                                            finally { savingSubtitle = false }
                                        if (model.state.value.selected?.mediaKey == sourceKey) {
                                            if (success && sheet == PlayerSheet.SUBTITLE_FONT && subtitlePreview.fontKey == fontKey)
                                                sheet = PlayerSheet.SUBTITLE_ADJUST
                                            notices.show(if (success) "已设为默认字幕字体" else "默认字体保存失败，请重试")
                                        }
                                    }
                                }
                            })
                        PlayerSheet.EXTERNAL -> model.subtitleServerFile?.let { source ->
                            NasSubtitlePicker(model, source, chosen = { sheet = PlayerSheet.SUBTITLE; touch() })
                        } ?: Text(model.serverSubtitleUnavailableReason ?: "请先连接视频原来的服务器", Modifier.padding(24.dp))
                        PlayerSheet.SPEED -> PlayerSpeedHome(
                            rate = state.rate, holdRate = holdRate, presets = ratePresets,
                            onPreset = { model.player.rate(it); sheet = null; touch() },
                            onEditPresets = {
                                speedEditRevision += 1
                                presetError = null
                                sheet = PlayerSheet.SPEED_PRESETS
                                touch()
                            },
                            onEdit = { hold ->
                                speedEditRevision += 1
                                editingHoldRate = hold
                                customRate = (if (hold) holdRate else state.rate).toString()
                                speedError = null
                                sheet = PlayerSheet.SPEED_EDIT
                                touch()
                            },
                        )
                        PlayerSheet.SPEED_PRESETS -> PlayerSpeedPresetsEditor(
                            presets = ratePresets, saving = savingPresets, saveError = presetError,
                            onSave = { values ->
                                if (!savingPresets) {
                                    savingPresets = true
                                    presetError = null
                                    val editRevision = speedEditRevision
                                    uiScope.launch {
                                        try {
                                            model.playbackPreferences.saveRatePresets(values)
                                            if (sheet == PlayerSheet.SPEED_PRESETS && speedEditRevision == editRevision) sheet = PlayerSheet.SPEED
                                        } catch (cancelled: CancellationException) { throw cancelled }
                                        catch (_: Exception) {
                                            if (sheet == PlayerSheet.SPEED_PRESETS && speedEditRevision == editRevision) presetError = "倍速预设未能保存，请重试"
                                            else notices.show("倍速预设未能保存，请重试")
                                        } finally { savingPresets = false }
                                    }
                                }
                            },
                        )
                        PlayerSheet.SPEED_EDIT -> PlayerSpeedEditor(
                            value = customRate, hold = editingHoldRate, error = speedError,
                            saving = savingHoldRate,
                            onValue = { customRate = it; speedError = null },
                            onApply = {
                                val value = parsePlaybackRate(customRate)
                                if (value == null) speedError = "请输入 0.1–5 之间的倍速"
                                else if (!editingHoldRate) {
                                    model.player.rate(value); sheet = null; touch()
                                } else if (!savingHoldRate) {
                                    savingHoldRate = true
                                    val editRevision = speedEditRevision
                                    uiScope.launch {
                                        try {
                                            model.playbackPreferences.saveHoldRate(value)
                                            if (sheet == PlayerSheet.SPEED_EDIT && editingHoldRate && speedEditRevision == editRevision) sheet = PlayerSheet.SPEED
                                        } catch (cancelled: CancellationException) { throw cancelled }
                                        catch (_: Exception) {
                                            if (speedEditRevision == editRevision) speedError = "长按倍速未能保存，请重试"
                                            else notices.show("长按倍速未能保存，请重试")
                                        }
                                        finally { savingHoldRate = false }
                                    }
                                }
                            },
                        )
                        PlayerSheet.DECODER -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Choice("画面设置", "亮度、对比度与动态范围", false) { sheet = PlayerSheet.PICTURE; touch() }
                            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("当前解码器", style = FilewayTheme.text.metadata, color = FilewayTheme.status.mediaSecondary)
                                    SelectionContainer {
                                        Text(state.videoDecoder.ifBlank { "引擎尚未报告" }, style = MaterialTheme.typography.bodyMedium,
                                            fontFamily = FontFamily.Monospace)
                                    }
                                }
                                if (state.videoDecoderKind.isNotBlank()) Text(state.videoDecoderKind,
                                    Modifier.clip(MaterialTheme.shapes.medium).background(FilewayTheme.colors.surfaceContainerHigh)
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    style = FilewayTheme.text.metadata, color = FilewayTheme.status.mediaContent)
                            }
                            VideoDecodePolicy.entries.forEach { policy ->
                                Choice(policy.label, when (policy) {
                                    VideoDecodePolicy.AUTO -> "解码故障时尝试可用的软件解码器"
                                    VideoDecodePolicy.HARDWARE -> "不自动回退到软件解码"
                                    VideoDecodePolicy.SOFTWARE -> "使用设备提供的软件视频解码器"
                                }, state.videoDecodePolicy == policy, enabled = !catalog && !changingDecoder && !client.busy && picture.phase in setOf(VideoPicturePhase.ORIGINAL, VideoPicturePhase.ACTIVE)) {
                                    if (state.videoDecodePolicy != policy) {
                                        changingDecoder = true
                                        uiScope.launch {
                                            try { model.changeVideoDecoder(policy); sheet = null }
                                            catch (cancelled: CancellationException) { throw cancelled }
                                            catch (_: Exception) { notices.show("无法切换解码策略，请重试") }
                                            finally { changingDecoder = false }
                                        }
                                    }
                                }
                            }
                            Text(if (catalog) "此片源使用打开时的解码策略。" else if (changingDecoder) "正在切换解码器…" else "切换将保留进度并重新打开视频，后续视频沿用此策略。",
                                Modifier.padding(horizontal = 24.dp), style = FilewayTheme.text.metadata, color = FilewayTheme.status.mediaSecondary)
                        }
                        PlayerSheet.PICTURE -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            PlayerPictureModePanel(activeOutput, outputLabel, state.sourceDynamicRange, pictureMode) { enable ->
                                model.setSdrToneMapping(enable, state.mediaGeneration)
                            }
                            val hdrSource = isHdrSource(state.sourceDynamicRange)
                            val showSdrAdjustments = state.sourceDynamicRange == "SDR" || sdrToneMapping ||
                                (!hdrSource && activeOutput == io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput.SDR)
                            if (showSdrAdjustments && picture.mediaGeneration == state.mediaGeneration) PlayerPictureSettings(picture,
                                mode = pictureMode,
                                onEnabledChange = { model.setVideoPictureAdjustments(it, picture.adjustments, picture.mediaGeneration) },
                                onAdjust = { model.setVideoPictureAdjustments(true, it, picture.mediaGeneration) },
                                onReset = { model.setVideoPictureAdjustments(true, VideoPictureAdjustments(), picture.mediaGeneration) })
                            if (hdrSource && !sdrToneMapping) {
                                PlayerHdrAdvancedSettings(
                                    settings = hdrSettings,
                                    display = hdrDisplay,
                                    busy = savingHdrBrightnessLock,
                                    canDarkBoost = pictureMode.canRequest,
                                    darkBoostBlockedReason = pictureMode.blocked ?: pictureMode.sdrUnavailable,
                                    onEnableDarkBoost = { model.enableHdrDarkBoost(state.mediaGeneration) },
                                    onPolicyAndHeadroomChange = { policy, headroom ->
                                        uiScope.launch {
                                            try {
                                                model.playbackPreferences.saveHdrPolicyAndHeadroom(policy, headroom.coerceIn(1.2f, 6.0f))
                                            } catch (cancelled: CancellationException) { throw cancelled }
                                            catch (_: Exception) { notices.show("HDR 策略未能保存，请重试") }
                                        }
                                    },
                                    onBrightnessLockChange = { value ->
                                        savingHdrBrightnessLock = true
                                        uiScope.launch {
                                            try { model.playbackPreferences.saveHdrBrightnessLock(value) }
                                            catch (cancelled: CancellationException) { throw cancelled }
                                            catch (_: Exception) { notices.show("亮度设置未能保存，请重试") }
                                            finally { savingHdrBrightnessLock = false }
                                        }
                                    },
                                )
                            }
                            PlayerHudPictureCard(
                                settings = hudSettings,
                                onUpdate = { next ->
                                    uiScope.launch {
                                        try { model.playbackPreferences.saveHudSettings(next) }
                                        catch (cancelled: CancellationException) { throw cancelled }
                                        catch (_: Exception) { notices.show("画面信息设置未能保存，请重试") }
                                    }
                                },
                            )
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = Color.White.copy(alpha = 0.045f),
                                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.10f)),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        "交互与解码",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White.copy(alpha = 0.94f),
                                    )
                                    Text(
                                        "音量与亮度手势提示位置",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White.copy(alpha = 0.64f),
                                    )
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PlayerLevelLayout.entries.forEach { layout ->
                                            val selected = levelLayout == layout
                                            Surface(
                                                onClick = {
                                                    uiScope.launch {
                                                        try { model.playbackPreferences.saveLevelLayout(layout) }
                                                        catch (cancelled: CancellationException) { throw cancelled }
                                                        catch (_: Exception) { notices.show("提示位置未能保存，请重试") }
                                                    }
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (selected) FilewayTheme.colors.primary.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.045f),
                                                border = BorderStroke(0.5.dp, if (selected) FilewayTheme.colors.primary.copy(alpha = 0.48f) else Color.White.copy(alpha = 0.10f)),
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Box(Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                                    Text(
                                                        if (layout == PlayerLevelLayout.VERTICAL) "两侧竖向" else "居中横向",
                                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                                                        color = if (selected) Color.White else Color.White.copy(alpha = 0.80f),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                    Surface(
                                        onClick = { sheet = PlayerSheet.DECODER; touch() },
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color.White.copy(alpha = 0.05f),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text("解码与硬件加速设置", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.90f), modifier = Modifier.weight(1f))
                                            Text("进入 ›", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.60f))
                                        }
                                    }
                                }
                            }
                        }
                        PlayerSheet.SOURCE -> LazyColumn(contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            item { SourceField("文件", file.name) }
                            if (isRemoteStream) {
                                val io = streamCache.io
                                val bps = streamCache.bytesPerSecond.coerceAtLeast(0L)
                                val rateText = if (bps == 0L) "0 B/s" else {
                                    val mbps = bps * 8.0 / 1_000_000.0
                                    "${readableSize(bps)}/s · ${String.format(java.util.Locale.US, "%.1f", mbps)} Mb/s"
                                }
                                val aheadSeconds = ((state.bufferedPositionMs - state.positionMs).coerceAtLeast(0L)) / 1000.0
                                val totalRead = io.foregroundBytes + io.cacheReadBytes
                                val hitText = if (totalRead > 0L) {
                                    "${(io.cacheReadBytes * 100L / totalRead).coerceIn(0L, 100L)}%（${readableSize(io.cacheReadBytes)}）"
                                } else readableSize(io.cacheReadBytes)
                                val activeNet = model.networkState.value
                                val routeText = if (activeNet.connected) {
                                    val conns = activeNet.activeConnections
                                    when {
                                        conns == null -> "Tailscale 已连接（路径未确认）"
                                        conns.direct > 0 && conns.derp == 0 && conns.peerRelay == 0 -> "Tailscale · UDP 直连"
                                        conns.peerRelay > 0 && conns.derp == 0 -> "Tailscale · Peer Relay 中继"
                                        conns.derp > 0 -> "Tailscale · 含 DERP 中继"
                                        else -> "Tailscale · 模式未知"
                                    }
                                } else "直连 / 局域网"
                                item { SourceField("连接路径", routeText) }
                                item { SourceField("实时接收速率", rateText) }
                                item { SourceField("前方可播缓冲", String.format(java.util.Locale.US, "%.1f 秒", aheadSeconds)) }
                                item { SourceField("后台预读", when (io.activity) {
                                    PrefetchActivity.STARTING -> "等待播放就绪"
                                    PrefetchActivity.READING -> "预读中"
                                    PrefetchActivity.WINDOW_FULL -> when {
                                        state.durationMs > 0 && state.positionMs >= state.durationMs - 500L -> "已到片尾"
                                        streamCache.usedBytes >= streamCache.limitBytes -> "缓存已满，随播放继续预读"
                                        else -> "等待下一段可预读内容"
                                    }
                                    PrefetchActivity.COMPLETE -> "已完整缓存"
                                    PrefetchActivity.SEEKING -> "正在定位"
                                    PrefetchActivity.STORAGE_LOW -> "存储空间不足"
                                    PrefetchActivity.RETRYING -> "正在重试"
                                    PrefetchActivity.NO_LENGTH -> "片源长度未知"
                                    PrefetchActivity.BACKGROUND -> "后台已暂停"
                                    PrefetchActivity.PAUSED -> "已暂停"
                                    PrefetchActivity.DISABLED -> "已关闭"
                                }) }
                                item { SourceField("播放读取 / 后台预读", "${readableSize(io.foregroundBytes)} / ${readableSize(io.prefetchBytes)}") }
                                item { SourceField("缓存命中读取", hitText) }
                                item { SourceField("预读额度剩余", readableSize((streamCache.limitBytes - streamCache.usedBytes).coerceAtLeast(0))) }
                                item { SourceField("视频缓存总上限", readableSize(playbackBudgetMB * 1024L * 1024L)) }
                                streamCache.error?.let { message -> item { Text(message, style = MaterialTheme.typography.bodySmall) } }
                            }
                            item { SourceField("读取来源", playbackSourceLabel) }
                            if (!catalog && !deviceVideo) item { SourceField("路径", file.path) }
                            if (file.downloadId.isEmpty() && !deviceVideo && !model.isTemporaryContent(file)) item {
                                PlayerGlassCapsuleButton(
                                    onClick = { sheet = null; model.openContainingDirectory(file) },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = client.connected && !client.busy,
                                ) {
                                    FilewayIcon(R.drawable.ic_folder, null, Modifier.size(20.dp))
                                    Spacer(Modifier.width(8.dp)); Text("打开所在目录")
                                }
                            }
                            item { SourceField("播放方式", "原生播放 · Media3") }
                            if (state.width > 0) item { SourceField("源分辨率", "${state.width} × ${state.height}") }
                            item { SourceField("视频编码", state.sourceVideoCodec) }
                            item { SourceField("实际视频解码方式", state.videoDecoderKind) }
                            item { SourceField("实际视频解码器", state.videoDecoder) }
                            item { SourceField("实际音频解码器", state.audioDecoder) }
                            state.decoderRecovery?.let { recovery -> item { SourceField("解码恢复", recovery) } }
                            item { SourceField("片源动态范围", state.sourceDynamicRange) }
                            item { SourceField("片源色彩空间", state.sourceColorSpace) }
                            item { SourceField("画面模式", pictureMode.status.label) }
                            if (picture.phase == VideoPicturePhase.ACTIVE && picture.mediaGeneration == state.mediaGeneration) {
                                item { SourceField("SDR 画面增强", "已启用") }
                            }
                            pictureMode.message?.let { message -> item { SourceField("画面处理提示", message) } }
                            item { SourceField("播放器输出格式", outputLabel) }
                            state.videoOutput?.let { output ->
                                item { SourceField("实际解码配置", output.configuredMime) }
                                item { SourceField(if (output.glToneMapped) "图形管线推定色彩" else "解码输出色彩",
                                    io.github.kkwans.nasfilebrowser.player.videoOutputColors(output)) }
                            }
                            item {
                                val supported = view.display?.hdrCapabilities?.supportedHdrTypes
                                val names = supported?.map { type -> when (type) {
                                    Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
                                    Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                                    Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                                    Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
                                    else -> "类型 $type"
                                } }
                                SourceField("当前屏幕 HDR 能力", names?.joinToString(" / ")?.ifEmpty { "系统未报告 HDR 支持" } ?: "未知")
                            }
                            item { SourceField("屏幕实际呈现", "未确认") }
                            hdrDisplay.ratio?.let { ratio ->
                                item { SourceField("系统 HDR 亮度比", String.format(java.util.Locale.ROOT, "%.2f×", ratio)) }
                            }
                            item { SourceField("引擎报告的缓冲位置", if (state.bufferedPositionMs > 0) clock(state.bufferedPositionMs) else "未知") }
                            if (state.durationMs > 0) item { SourceField("全片时长", clock(state.durationMs)) }
                            client.progressStatus?.let { item { SourceField("续播", it) } }
                        }
                        null -> Unit
                    }
                }
                }
            }
            }
        }
    }
}


@Composable private fun PlayerLockIcon(icon: Int, label: String, state: String, locked: Boolean, click: () -> Unit,
    enabled: Boolean = true, modifier: Modifier = Modifier) {
    FilewayIconButton(onClick = click, enabled = enabled, modifier = modifier.size(48.dp)
        .background(Color.Black.copy(alpha = .28f), CircleShape).clearAndSetSemantics {
            contentDescription = label
            stateDescription = state
            selected = locked
            role = Role.Button
            if (enabled) onClick { click(); true } else disabled()
        }) {
        FilewayIcon(icon, null, Modifier.size(22.dp),
            tint = if (!enabled) Color.White.copy(alpha = .38f) else if (locked) FilewayTheme.colors.primary else Color.White.copy(alpha = .94f))
    }
}

@Composable private fun PlayerIcon(icon: Int, label: String, click: () -> Unit, enabled: Boolean = true, description: String? = null) {
    FilewayIconButton(onClick = click, enabled = enabled, modifier = Modifier.size(48.dp).clearAndSetSemantics {
        contentDescription = label
        description?.let { stateDescription = it }
        role = Role.Button
        if (enabled) onClick { click(); true } else disabled()
    }) {
        FilewayIcon(icon, null, Modifier.size(20.dp), tint = LocalContentColor.current.copy(alpha = if (enabled) 0.94f else 0.38f))
    }
}
@Composable private fun PlayerLabel(text: String, label: String, enabled: Boolean = true, click: () -> Unit) {
    val contentTint = LocalContentColor.current.copy(alpha = if (enabled) 0.94f else 0.38f)
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = click)
            .clearAndSetSemantics {
                contentDescription = label
                stateDescription = text
                role = Role.Button
                if (enabled) onClick { click(); true } else disabled()
            }.padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = Color.White.copy(alpha = if (enabled) 0.10f else 0.04f),
            border = BorderStroke(1.dp, contentTint.copy(alpha = 0.42f)),
        ) {
            Box(Modifier.height(22.dp).padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
                Text(
                    text,
                    fontSize = 11.5.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = contentTint,
                    maxLines = 1,
                )
            }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun PlayerSlider(value: Float, maximum: Float, label: String, enabled: Boolean, change: (Float) -> Unit, finish: () -> Unit = {}, description: String = "${value.toInt()}%", downloadedValue: Float? = null, modifier: Modifier = Modifier, bufferedValue: Float? = null, mediaSurface: Boolean = true, minimum: Float = 0f, visualTrackOffset: Dp = 0.dp,
    cachedRanges: List<Pair<Float, Float>> = emptyList(), bufferedStartValue: Float = minimum) {
    // Preserve Material's drag and keyboard handling. Export one named range
    // with meaningful time/volume state, rather than split label/range nodes
    // and the default raw millisecond number. Accessibility uses the same
    // change/finish callbacks as direct manipulation.
    val accent = FilewayTheme.colors.primary
    val secondary = if (mediaSurface) FilewayTheme.status.mediaSecondary else MaterialTheme.colorScheme.onSurfaceVariant
    val contentColor = if (mediaSurface) FilewayTheme.status.mediaContent else MaterialTheme.colorScheme.onSurface
    val span = maximum - minimum
    Box(modifier.fillMaxWidth().clearAndSetSemantics {
        contentDescription = label
        stateDescription = description
        progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(minimum, maximum), minimum..maximum)
        if (!enabled) disabled()
        setProgress { target ->
            val next = target.coerceIn(minimum, maximum)
            if (!enabled || !next.isFinite() || next == value) false else { change(next); finish(); true }
        }
    }) {
        Slider(value = value.coerceIn(minimum, maximum), onValueChange = change, onValueChangeFinished = finish, valueRange = minimum..maximum, enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        // Equal slot heights give track and thumb the same vertical origin;
        // the visible 3dp line and 10dp circle are drawn around that centre.
        thumb = { Canvas(Modifier.width(10.dp).height(48.dp)) {
            drawCircle(if (enabled) accent else secondary, radius = 5.dp.toPx(), center = center + Offset(0f, visualTrackOffset.toPx()))
        } },
        track = { Canvas(Modifier.fillMaxWidth().height(48.dp)) {
            drawMediaProgressTrack(
                progress = (value - minimum) / span,
                trackColor = contentColor.copy(alpha = .24f),
                progressColor = if (enabled) accent else secondary,
                downloaded = downloadedValue?.let { (it - minimum) / span },
                downloadedColor = accent.copy(alpha = .35f),
                buffered = bufferedValue?.let { (it - minimum) / span },
                bufferedColor = secondary.copy(alpha = .8f),
                cachedRanges = cachedRanges,
                bufferedFrom = (bufferedStartValue - minimum) / span,
                yOffset = visualTrackOffset,
            )
        } })
    }
}
@Composable private fun PlayerNetworkStatus(value: String) {
    Text(value, Modifier.padding(horizontal = 8.dp).semantics { contentDescription = "实际网络读取速度 $value" },
        style = FilewayTheme.text.metadata.copy(fontFeatureSettings = "tnum"), fontFamily = FontFamily.Monospace,
        color = FilewayTheme.status.mediaSecondary, maxLines = 1)
}

internal fun formatTransferSpeed(bps: Long): String = when {
    bps <= 0L -> "0 KB/s"
    bps >= 1_000_000L -> String.format(java.util.Locale.ROOT, "%.1f MB/s", bps / 1_000_000.0)
    bps >= 1_000L -> String.format(java.util.Locale.ROOT, "%.1f KB/s", bps / 1_000.0)
    else -> "$bps B/s"
}

private fun formatProgressAnnotated(text: String, baseColor: Color, baseSizeSp: Float): androidx.compose.ui.text.AnnotatedString {
    val sep = " / "
    val split = text.indexOf(sep)
    if (split <= 0) return androidx.compose.ui.text.AnnotatedString(text)
    val current = text.substring(0, split)
    val total = text.substring(split + sep.length)
    return androidx.compose.ui.text.buildAnnotatedString {
        pushStyle(androidx.compose.ui.text.SpanStyle(color = baseColor.copy(alpha = 0.96f), fontWeight = FontWeight.Medium))
        append(current)
        pop()
        pushStyle(androidx.compose.ui.text.SpanStyle(color = baseColor.copy(alpha = 0.38f), fontWeight = FontWeight.Normal, fontSize = (baseSizeSp * 0.88f).sp))
        append(sep)
        pop()
        pushStyle(androidx.compose.ui.text.SpanStyle(color = baseColor.copy(alpha = 0.60f), fontWeight = FontWeight.Normal, fontSize = (baseSizeSp * 0.90f).sp))
        append(total)
        pop()
    }
}

@Composable private fun PlayerHudClockText(time: String, color: Color) {
    val isProgress = time.contains(" / ")
    Text(
        text = if (isProgress) formatProgressAnnotated(time, color, 12f) else androidx.compose.ui.text.AnnotatedString(time),
        color = color,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum", letterSpacing = 0.2.sp),
        maxLines = 1,
        modifier = Modifier
            .padding(horizontal = 8.dp)
            .clearAndSetSemantics {
                contentDescription = if (isProgress) "播放进度" else "设备时间"
                stateDescription = time
            },
    )
}

@Composable private fun PlayerCornerReadout(text: String, modifier: Modifier = Modifier) {
    val isProgress = text.contains(" / ")
    val baseSizeSp = MaterialTheme.typography.labelMedium.fontSize.value.takeIf { it > 0f } ?: 12f
    Text(
        text = if (isProgress) formatProgressAnnotated(text, Color.White, baseSizeSp) else androidx.compose.ui.text.AnnotatedString(text),
        modifier = modifier,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium.copy(
            fontFamily = if (isProgress) FontFamily.Default else FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = "tnum",
            letterSpacing = 0.2.sp,
            shadow = Shadow(Color.Black.copy(alpha = 0.78f), Offset(0f, 0.75f), 2.5f),
        ),
        maxLines = 1,
    )
}

@Composable private fun PlayerHudPictureCard(
    settings: PlayerHudSettings,
    onUpdate: (PlayerHudSettings) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        shape = RoundedCornerShape(14.dp),
        color = Color.White.copy(alpha = 0.045f),
        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.10f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "画面信息显示",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White.copy(alpha = 0.94f),
            )
            PlayerHudOptionBlock(
                title = "实时网速与预缓冲",
                mode = settings.speedMode,
                corner = settings.speedCorner,
                onMode = { onUpdate(settings.copy(speedMode = it)) },
                onCorner = { corner ->
                    val other = if (corner == PlayerHudCorner.TOP_START) PlayerHudCorner.TOP_END else PlayerHudCorner.TOP_START
                    onUpdate(
                        settings.copy(
                            speedCorner = corner,
                            clockCorner = if (settings.clockCorner == corner) other else settings.clockCorner,
                        ),
                    )
                },
            )
            HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
            PlayerHudOptionBlock(
                title = "画面时间",
                mode = settings.clockMode,
                corner = settings.clockCorner,
                onMode = { onUpdate(settings.copy(clockMode = it)) },
                onCorner = { corner ->
                    val other = if (corner == PlayerHudCorner.TOP_START) PlayerHudCorner.TOP_END else PlayerHudCorner.TOP_START
                    onUpdate(
                        settings.copy(
                            clockCorner = corner,
                            speedCorner = if (settings.speedCorner == corner) other else settings.speedCorner,
                        ),
                    )
                },
            )
            if (settings.clockMode != PlayerHudMode.OFF) {
                val primary = FilewayTheme.colors.primary
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "时间内容",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.56f),
                        modifier = Modifier.padding(end = 4.dp),
                    )
                    PlayerTimeReadoutKind.entries.forEach { option ->
                        val selected = option == settings.timeKind
                        Surface(
                            onClick = { onUpdate(settings.copy(timeKind = option)) },
                            modifier = Modifier.weight(1f).heightIn(min = 34.dp),
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) primary.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.04f),
                            border = BorderStroke(0.5.dp, if (selected) primary.copy(alpha = 0.52f) else Color.White.copy(alpha = 0.08f)),
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                                Text(
                                    option.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                    color = if (selected) Color.White else Color.White.copy(alpha = 0.68f),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
            Surface(
                onClick = { onUpdate(settings.copy(bottomProgressBar = !settings.bottomProgressBar)) },
                shape = RoundedCornerShape(10.dp),
                color = Color.White.copy(alpha = 0.035f),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text("底部常驻进度条", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), color = Color.White.copy(alpha = 0.90f))
                        Text("隐藏控件时显示细进度条", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.55f))
                    }
                    Switch(checked = settings.bottomProgressBar, onCheckedChange = null)
                }
            }
        }
    }
}

@Composable private fun PlayerHudOptionBlock(
    title: String,
    mode: PlayerHudMode,
    corner: PlayerHudCorner,
    onMode: (PlayerHudMode) -> Unit,
    onCorner: (PlayerHudCorner) -> Unit,
) {
    val primary = FilewayTheme.colors.primary
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.64f),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PlayerHudMode.entries.forEach { option ->
                val selected = option == mode
                Surface(
                    onClick = { onMode(option) },
                    modifier = Modifier.weight(1f).heightIn(min = 38.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) primary.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.05f),
                    border = BorderStroke(0.5.dp, if (selected) primary.copy(alpha = 0.52f) else Color.White.copy(alpha = 0.10f)),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
                        Text(
                            option.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (selected) Color.White else Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        if (mode == PlayerHudMode.ALWAYS) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "常驻位置",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.56f),
                    modifier = Modifier.padding(end = 4.dp),
                )
                PlayerHudCorner.entries.forEach { option ->
                    val selected = option == corner
                    Surface(
                        onClick = { onCorner(option) },
                        modifier = Modifier.weight(1f).heightIn(min = 34.dp),
                        shape = RoundedCornerShape(8.dp),
                        color = if (selected) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.04f),
                        border = BorderStroke(0.5.dp, if (selected) Color.White.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.08f)),
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                            Text(
                                option.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (selected) Color.White else Color.White.copy(alpha = 0.68f),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun PlayerPanel(landscape: Boolean, immersive: Boolean, title: String, dismiss: () -> Unit, back: (() -> Unit)? = null, feedback: SnackbarHostState, backLabel: String = "返回字幕轨道", headerDetail: String? = null, feedbackBottomInset: Dp = 0.dp, floating: Boolean = false, lightPanel: Boolean = false, ambientTint: Color = Color.Unspecified, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val viewport = LocalWindowInfo.current.containerSize
    val configuration = LocalConfiguration.current
    // Only stable viewport/system-bar geometry comes from the Activity.
    // The focused native dialog fits its own IME; do not subtract an Activity IME snapshot.
    val panelInsets = if (immersive)
        WindowInsets.displayCutout.union(WindowInsets.navigationBarsIgnoringVisibility).union(WindowInsets.captionBar)
        else WindowInsets.safeDrawing
    val left = panelInsets.getLeft(density, direction)
    val right = panelInsets.getRight(density, direction)
    val top = panelInsets.getTop(density)
    val bottom = panelInsets.getBottom(density)
    val viewportWidth = viewport.width.takeIf { it > 0 } ?: with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val viewportHeight = viewport.height.takeIf { it > 0 } ?: with(density) { configuration.screenHeightDp.dp.roundToPx() }
    val panelRight = if (android.os.Build.VERSION.SDK_INT >= 30)
        (right - WindowInsets.displayCutout.getRight(density, direction)).coerceAtLeast(0) else right
    val panelWidth = (viewportWidth - left - right).coerceAtLeast(1).let {
        if (floating) minOf((it - with(density) { 48.dp.roundToPx() }).coerceAtLeast(1), with(density) { 540.dp.roundToPx() })
        else if (landscape) minOf(it, with(density) { 360.dp.roundToPx() }) else it
    }
    val availableHeight = (viewportHeight - top).coerceAtLeast(1)
    val panelHeight = if (landscape || back != null) availableHeight else (availableHeight * .85f).roundToInt()
    val useInlineHdrPanel = LocalPlayerHdrFeedback.current
    val panelContent: @Composable (panelBlurred: Boolean, imeVisible: Boolean, backMotion: FilewayBackMotion) -> Unit = { panelBlurred, imeVisible, backMotion ->
        val panelCorner = 20.dp
        Box(Modifier.requiredWidth(with(density) { panelWidth.toDp() })
            .filewayBackMotion(backMotion, panel = true, bottom = !landscape && !floating)
            .heightIn(max = with(density) { panelHeight.toDp() })
            .semantics { contentDescription = "播放设置" }) {
            val panel = Modifier.fillMaxWidth().then(if (landscape && !floating) Modifier.fillMaxHeight() else Modifier)
            val panelShape = if (landscape || floating) RoundedCornerShape(panelCorner) else RoundedCornerShape(topStart = panelCorner, topEnd = panelCorner)
            io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayPlayerPanelTheme(panelBlurred, light = lightPanel,
                sheltered = configuration.smallestScreenWidthDp >= 600, ambientTint = ambientTint) {
            CompositionLocalProvider(LocalContentColor provides FilewayTheme.status.mediaContent) {
            val borderColor = if (lightPanel) Color.Black.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.13f)
            Column(panel.clip(panelShape).background(FilewayTheme.status.mediaSurface)
                // Inset the 0.5.dp flat hairline rim so decorView.clipToOutline never clips corner anti-aliasing.
                .drawWithContent {
                    drawContent()
                    val strokePx = 0.5.dp.toPx()
                    val insetPx = 0.5.dp.toPx()
                    val innerRadiusPx = (panelCorner - 0.5.dp).toPx().coerceAtLeast(0f)
                    val topCorner = CornerRadius(innerRadiusPx, innerRadiusPx)
                    val bottomCorner = if (landscape || floating) topCorner else CornerRadius.Zero
                    val outlinePath = Path().apply {
                        addRoundRect(
                            RoundRect(
                                left = insetPx,
                                top = insetPx,
                                right = size.width - insetPx,
                                bottom = if (landscape || floating) size.height - insetPx else size.height + strokePx,
                                topLeftCornerRadius = topCorner,
                                topRightCornerRadius = topCorner,
                                bottomLeftCornerRadius = bottomCorner,
                                bottomRightCornerRadius = bottomCorner,
                            ),
                        )
                    }
                    drawPath(outlinePath, borderColor, style = Stroke(width = strokePx))
                }
                .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                .padding(bottom = with(density) { (if (imeVisible) 0 else bottom).toDp() })) {
                Row(
                    Modifier.fillMaxWidth().padding(start = if (back != null) 6.dp else 20.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (back != null) PlayerIcon(R.drawable.ic_arrow_back, backLabel, back)
                    Text(
                        title,
                        style = FilewayTheme.text.appBar,
                        color = FilewayTheme.status.mediaContent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    headerDetail?.let { Text(it, Modifier.padding(horizontal = 8.dp), style = FilewayTheme.text.metadata.copy(fontFeatureSettings = "tnum"),
                        fontFamily = FontFamily.Monospace, color = FilewayTheme.status.mediaSecondary, maxLines = 1) }
                    PlayerIcon(R.drawable.art_close, "关闭播放设置", dismiss)
                }
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    thickness = 0.5.dp,
                    color = if (lightPanel) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.10f),
                )
                Box(Modifier.weight(1f, fill = false).fillMaxWidth()) { content() }
            }
            }
            }
            // The active panel owns feedback while open; keep the same state
            // so failed track requests remain visible and accessible above it.
            PlayerSnackbarHost(feedback, Modifier.align(if (landscape) Alignment.BottomEnd else Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = with(density) { (if (imeVisible) 0 else bottom).toDp() })
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = feedbackBottomInset + 16.dp))
        }
    }
    if (useInlineHdrPanel) {
        // Under HDR playback, avoid creating a separate Dialog Window or cross-window blur
        // compositor layer, which triggers SurfaceFlinger HDR/brightness renegotiation flicker.
        val keyboard = LocalSoftwareKeyboardController.current
        val imeVisible = WindowInsets.isImeVisible
        val hostView = LocalView.current
        var imeDismissRequested by remember { mutableStateOf(false) }
        LaunchedEffect(imeVisible) {
            if (imeVisible && androidx.core.view.ViewCompat.getRootWindowInsets(hostView)
                    ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true) {
                imeDismissRequested = false
            }
        }
        val backMotion = remember { FilewayBackMotion() }
        BackHandler(motion = backMotion, animate = !imeVisible) {
            val rootIme = androidx.core.view.ViewCompat.getRootWindowInsets(hostView)
                ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())
            val hideIme = when (rootIme) {
                true -> true
                false -> imeVisible && !imeDismissRequested
                null -> imeVisible && !imeDismissRequested
            }
            if (hideIme) { imeDismissRequested = true; keyboard?.hide() }
            else (back ?: dismiss)()
        }
        Box(
            Modifier.fillMaxSize()
                .pointerInput(dismiss) { detectTapGestures(onTap = { dismiss() }) }
                .imePadding()
                .padding(
                    top = with(density) { (if (!floating && landscape) top else 0).toDp() },
                    end = with(density) { (if (!floating && landscape) panelRight else 0).toDp() },
                ),
            contentAlignment = if (floating) Alignment.Center
                else if (landscape) Alignment.TopEnd
                else Alignment.BottomCenter,
        ) {
            panelContent(false, imeVisible, backMotion)
        }
        return
    }
    // A floating native window is required for region-bounded background blur.
    // The material helper then explicitly applies edge-to-edge and panel gravity.
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(dismissOnBackPress = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = true)) {
        val keyboard = LocalSoftwareKeyboardController.current
        val imeVisible = WindowInsets.isImeVisible
        val dialogView = LocalView.current
        var imeDismissRequested by remember { mutableStateOf(false) }
        LaunchedEffect(imeVisible) {
            // Compose visibility can briefly bounce false -> true while IME
            // hides. Only a genuinely visible native IME starts a new cycle.
            if (imeVisible && androidx.core.view.ViewCompat.getRootWindowInsets(dialogView)
                    ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true) {
                imeDismissRequested = false
            }
        }
        // This dialog owns its Back dispatcher and IME insets. Keep an edit's
        // first Back local to the keyboard, then return through the panel.
        val backMotion = remember { FilewayBackMotion() }
        BackHandler(motion = backMotion, animate = !imeVisible) {
            val rootIme = androidx.core.view.ViewCompat.getRootWindowInsets(dialogView)
                ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())
            // Native insets hide before Compose's IME animation finishes. The
            // first Back still belongs to that IME; later Back must not be eaten
            // by its old visible snapshot. Keep this acknowledgement across pages.
            val hideIme = when (rootIme) {
                true -> true
                false -> imeVisible && !imeDismissRequested
                null -> imeVisible && !imeDismissRequested
            }
            if (hideIme) { imeDismissRequested = true; keyboard?.hide() }
            else (back ?: dismiss)()
        }
        val panelCorner = 20.dp
        val panelWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        val panelBlurred = rememberPlayerPanelBlur(panelWindow, landscape, panelWidth, panelRight, top, floating, cornerRadius = panelCorner)
        PlayerWindowBars(panelWindow, immersive, !lightPanel)
        SideEffect {
            @Suppress("DEPRECATION")
            panelWindow?.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (android.os.Build.VERSION.SDK_INT >= 29) panelWindow?.isNavigationBarContrastEnforced = false
        }
        panelContent(panelBlurred, imeVisible, backMotion)
    }
}
@Composable private fun Choice(title: String, detail: String, selected: Boolean, enabled: Boolean = true, choose: () -> Unit) {
    val primary = FilewayTheme.colors.primary
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.5.dp).fillMaxWidth()
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = choose)
            .alpha(if (enabled) 1f else .38f),
        shape = shape,
        color = if (selected) primary.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.045f),
        border = BorderStroke(0.5.dp, if (selected) primary.copy(alpha = 0.48f) else Color.White.copy(alpha = 0.10f)),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = if (selected) Color.White else FilewayTheme.status.mediaContent)
                if (detail.isNotBlank()) Text(detail, style = FilewayTheme.text.metadata, color = FilewayTheme.status.mediaSecondary)
            }
            Box(
                Modifier.size(22.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) FilewayIcon(R.drawable.art_check, null, Modifier.size(18.dp), tint = lerp(primary, Color.White, 0.20f))
            }
        }
    }
}
@Composable private fun SourceField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = FilewayTheme.text.metadata, color = FilewayTheme.status.mediaSecondary)
        SelectionContainer { Text(value.ifBlank { "尚未提供" }, fontSize = 15.sp, lineHeight = 22.sp) }
    }
}

@Composable private fun PlayerSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier) { data ->
        Snackbar(data, containerColor = FilewayTheme.colors.surfaceContainerHigh.copy(alpha = .92f),
            contentColor = FilewayTheme.colors.onSurface, actionColor = FilewayTheme.colors.primary,
            dismissActionContentColor = FilewayTheme.colors.onSurfaceVariant,
            shape = RoundedCornerShape(12.dp))
    }
}

private val PlaybackFrameSnapshotScope = kotlinx.coroutines.CoroutineScope(
    kotlinx.coroutines.SupervisorJob() + Dispatchers.IO,
)

private fun playbackFrameSha256Hex(input: String): String =
    java.security.MessageDigest.getInstance("SHA-256")
        .digest(input.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

private fun capturePlaybackFrameSnapshot(
    context: Context,
    viewport: PlayerViewport?,
    mediaKey: String,
    videoWidth: Int,
    videoHeight: Int,
) {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) return
    if (viewport == null || mediaKey.isBlank() || videoWidth <= 0 || videoHeight <= 0) return
    if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return
    val appContext = context.applicationContext
    try {
        val surfaceView = viewport.video
        if (surfaceView.visibility == android.view.View.VISIBLE) {
            if (!surfaceView.isAttachedToWindow) return
            val surface = surfaceView.holder?.surface ?: return
            if (!surface.isValid || surfaceView.width <= 0 || surfaceView.height <= 0) return
            val srcW = surfaceView.width
            val srcH = surfaceView.height
            val targetW = minOf(480, srcW).coerceAtLeast(1)
            val targetH = ((targetW.toFloat() / srcW) * srcH).roundToInt().coerceAtLeast(1)
            val bitmap = android.graphics.Bitmap.createBitmap(targetW, targetH, android.graphics.Bitmap.Config.ARGB_8888)
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            android.view.PixelCopy.request(
                surfaceView,
                bitmap,
                { result ->
                    if (result == android.view.PixelCopy.SUCCESS) {
                        savePlaybackFrameBitmapAsync(appContext, mediaKey, bitmap)
                    } else {
                        runCatching { bitmap.recycle() }
                    }
                },
                handler,
            )
        } else {
            val textureView = viewport.sdrTexture
            if (textureView.visibility != android.view.View.VISIBLE || !textureView.isAvailable ||
                textureView.width <= 0 || textureView.height <= 0) return
            val targetW = minOf(480, textureView.width).coerceAtLeast(1)
            val targetH = ((targetW.toFloat() / textureView.width) * textureView.height).roundToInt().coerceAtLeast(1)
            val bitmap = textureView.getBitmap(targetW, targetH) ?: return
            savePlaybackFrameBitmapAsync(appContext, mediaKey, bitmap)
        }
    } catch (_: Throwable) {
        // Silently ignore unsupported hardware/DRM surfaces or transient disposal states.
    }
}

private fun savePlaybackFrameBitmapAsync(
    appContext: Context,
    mediaKey: String,
    bitmap: android.graphics.Bitmap,
) {
    PlaybackFrameSnapshotScope.launch {
        try {
            val dir = java.io.File(appContext.filesDir, "playback-frames")
            if (!dir.exists()) dir.mkdirs()
            val hash = playbackFrameSha256Hex(mediaKey)
            val target = java.io.File(dir, "$hash.jpg")
            val temp = java.io.File(dir, "$hash.jpg.tmp")
            java.io.FileOutputStream(temp).use { out ->
                bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
                out.flush()
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        } catch (_: Throwable) {
            // Ignore all disk/IO errors silently.
        } finally {
            runCatching { bitmap.recycle() }
        }
    }
}
