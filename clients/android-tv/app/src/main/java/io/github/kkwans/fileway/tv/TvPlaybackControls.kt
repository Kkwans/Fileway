package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput
import io.github.kkwans.nasfilebrowser.player.PlayerState
import io.github.kkwans.nasfilebrowser.player.renderedVideoFormat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.ui.designsystem.drawMediaProgressTrack
import java.util.Locale

private val PlaybackFocus = TvPlayerDesign.raised
internal fun tvPlayerSafeInset(dimension: Dp, safePercent: Int, minimum: Dp) =
    (dimension * (safePercent.coerceIn(0, 8) / 100f)).coerceAtLeast(minimum)

@Composable internal fun TvPlaybackAction(
    label: String, icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    showLabel: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val size = if (showLabel) Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp) else Modifier.size(48.dp)
    Button(
        onClick = onClick, enabled = enabled, interactionSource = interaction,
        modifier = modifier.then(size).tvTouch(onClick, enabled, interaction).semantics { contentDescription = label },
        contentPadding = if (showLabel) PaddingValues(horizontal = 10.dp, vertical = 4.dp) else PaddingValues(0.dp),
        shape = ButtonDefaults.shape(TvShape), scale = ButtonDefaults.scale(focusedScale = 1f),
        border = ButtonDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, TvPlayerDesign.focus), shape = TvShape),
        ),
        colors = ButtonDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Color.White,
            focusedContainerColor = PlaybackFocus.copy(alpha = .96f),
            focusedContentColor = Color.White,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color.White.copy(alpha = .34f),
        ),
    ) {
        Row(Modifier.heightIn(min = if (showLabel) 40.dp else 48.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), null, Modifier.size(24.dp))
            if (showLabel) {
                Spacer(Modifier.width(6.dp))
                Text(label, style = tvTextStyle(16, 22), maxLines = 1)
            }
        }
    }
}

internal fun tvSpeed(bytes: Long): String = when {
    bytes >= 1_073_741_824 -> "%.1f GB/s".format(Locale.ROOT, bytes / 1_073_741_824.0)
    bytes >= 1_048_576 -> "%.1f MB/s".format(Locale.ROOT, bytes / 1_048_576.0)
    bytes in 1L..1023L -> "$bytes B/s"
    else -> "${bytes.coerceAtLeast(0) / 1024} KB/s"
}

private val sourceDimensions = Regex("""(\d{2,5})\s*[X×]\s*(\d{2,5})""")
private val sourceDefinition = Regex("""(?:[1-9]\d{2,3}[PI]|[248]K)""")

/** The selected track describes the source, independently of renderer or display HDR support. */
internal fun tvSourceQuality(width: Int, height: Int, resolution: String?, dynamicRange: String?): String? {
    fun dimensions(w: Int, h: Int): String? = when {
        w <= 0 || h <= 0 -> null
        maxOf(w, h) == 7680 || maxOf(w, h) == 8192 -> "8K"
        maxOf(w, h) == 3840 || maxOf(w, h) == 4096 -> "4K"
        else -> "${minOf(w, h)}P"
    }
    val definition = dimensions(width, height) ?: tvKnownSpec(resolution)?.uppercase(Locale.ROOT)?.let { label ->
        when (label) {
            "2160P", "4K UHD", "UHD" -> "4K"
            "4320P" -> "8K"
            else -> label.takeIf(sourceDefinition::matches) ?: sourceDimensions.matchEntire(label)?.let {
                dimensions(it.groupValues[1].toInt(), it.groupValues[2].toInt())
            }
        }
    }
    val range = when (tvKnownSpec(dynamicRange)?.uppercase(Locale.ROOT)) {
        "HDR", "HDR10", "HDR10+", "HDR（PQ）", "PQ", "HDR（HLG）", "HLG" -> "HDR"
        "杜比视界", "DOLBY-VISION", "DOLBY VISION", "DV" -> "DV"
        else -> null
    }
    return listOfNotNull(definition, range).joinToString(" ").ifBlank { null }
}

/** Confirmed active HDR output badge: source is HDR, display supports that HDR type, and not tone-mapped to SDR. */
internal fun tvActiveHdrBadge(
    player: PlayerState,
    supportedHdrTypes: IntArray?,
    sdrActive: Boolean,
): String? {
    if (sdrActive || !player.firstFrameRendered) return null
    val types = supportedHdrTypes ?: return null
    if (types.isEmpty()) return null
    return when (renderedVideoFormat(player.videoOutput, player.firstFrameRendered)) {
        ActiveVideoOutput.DOLBY_VISION ->
            if (android.view.Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in types) "Dolby Vision"
            else if (android.view.Display.HdrCapabilities.HDR_TYPE_HDR10 in types) "HDR10"
            else null
        ActiveVideoOutput.HDR10 ->
            if (android.view.Display.HdrCapabilities.HDR_TYPE_HDR10 in types ||
                android.view.Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS in types) "HDR10" else null
        ActiveVideoOutput.HLG ->
            if (android.view.Display.HdrCapabilities.HDR_TYPE_HLG in types) "HLG" else null
        ActiveVideoOutput.HDR -> "HDR"
        else -> null
    }
}

internal class TvHudFocus {
    val back = FocusRequester()
    val story = FocusRequester()
    val timeline = FocusRequester()
    val play = FocusRequester()
    val previous = FocusRequester()
    val next = FocusRequester()
    val pages = TvPlayerPage.entries.associateWith { FocusRequester() }
    var lastAction by mutableStateOf<FocusRequester?>(null)
}

@Composable
internal fun TvHudAction(
    description: String, icon: Int?, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, label: String? = null,
    primary: Boolean = false, size: Dp = 21.dp, fontSize: Float = 15.5f,
    circle: Boolean = false, glass: Boolean = false, header: Boolean = false,
    valueDescription: String? = null, titleAction: Boolean = false, allowHint: Boolean = true,
    quickTrigger: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val motion = LocalTvMotion.current
    val scale by animateFloatAsState(when {
        pressed && motion.focusScale > 1f -> .97f
        primary && focused -> motion.focusScale.coerceAtMost(1.045f)
        else -> 1f
    }, tween(motion.duration(if (pressed) 80 else 125)), label = "player-button")
    val accentColor = TvPlayerDesign.accent
    val focusColor = TvPlayerDesign.focus
    val onAccentColor = TvPlayerDesign.onAccent
    val selectedBg = TvPlayerDesign.selected
    val foreground = when {
        !enabled -> Color.White.copy(alpha = .32f)
        quickTrigger && (focused || pressed) -> accentColor
        focused || pressed -> onAccentColor
        else -> TvPlayerDesign.text
    }
    val fill = when {
        !enabled -> if (primary) Color.White.copy(alpha = .08f) else Color.Transparent
        quickTrigger && (pressed || focused) -> selectedBg
        pressed -> accentColor
        focused -> focusColor
        hovered && enabled -> accentColor.copy(alpha = .24f)
        primary -> accentColor.copy(alpha = .16f)
        glass -> Color(0x990E1C1F)
        else -> Color.Transparent
    }
    val primaryCircleSize = 43.dp
    Surface(onClick = onClick, enabled = enabled, interactionSource = interaction,
        modifier = modifier.height(48.dp).drawBehind {
            if (primary && focused) {
                val radius = (primaryCircleSize.toPx() * scale) / 2f
                drawCircle(focusColor.copy(alpha = .28f), radius + 4.dp.toPx())
            }
        }.tvTouch(onClick, enabled, interaction, requestFocusOnTouch = !quickTrigger)
            .hoverable(interaction, enabled = enabled).focusProperties { canFocus = enabled }
            .semantics {
                contentDescription = description
                if (valueDescription != null) stateDescription = valueDescription
                role = Role.Button
                if (!enabled) disabled()
            },
        shape = ClickableSurfaceDefaults.shape(RectangleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent,
            pressedContainerColor = Color.Transparent, disabledContainerColor = Color.Transparent),
    ) {
        val shell = if (titleAction) Modifier.height(44.dp)
            else if (circle) Modifier.size(if (primary) primaryCircleSize else if (glass) 40.dp else 44.dp)
            else Modifier.fillMaxWidth().height(if (header) 42.dp else 44.dp)
        Row(shell.align(Alignment.Center).graphicsLayer { scaleX = scale; scaleY = scale }
            .background(fill, CircleShape)
            .then(when {
                quickTrigger && enabled && focused -> Modifier.border(1.5.dp, focusColor, CircleShape)
                (primary && !focused) || (glass && !focused) -> Modifier.border(.75.dp, Color.White.copy(alpha = .2f), CircleShape)
                else -> Modifier
            })
            .then(if (titleAction) Modifier.padding(horizontal = 14.dp)
                else if (header && label != null) Modifier.padding(end = 2.dp) else Modifier),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (titleAction && label != null && icon != null) {
                // Balance the trailing chevron so the title itself is centred.
                Spacer(Modifier.width(size + 4.dp))
                Text(label, Modifier.weight(1f, fill = false), style = tvTextStyle(fontSize, 29f, FontWeight.Medium),
                    color = if (enabled) foreground else TvPlayerDesign.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(4.dp))
                Icon(painterResource(icon), null, Modifier.size(size), tint = foreground.copy(alpha = .84f))
            } else {
                if (icon != null) Icon(painterResource(icon), null,
                    Modifier.size(size).then(if (icon == Art.drawable.fileway_ic_play_filled && label == null) Modifier.offset(x = tvPlayOpticalOffset(size)) else Modifier),
                    tint = foreground)
                if (label != null) {
                    if (icon != null) Spacer(Modifier.width(if (LocalDensity.current.fontScale >= 1.1f) 5.dp else 6.5.dp))
                    Text(label, style = tvTextStyle(fontSize, 20f, FontWeight.Medium), color = foreground,
                        maxLines = if ('\n' in label) 2 else 1, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val hint = if (valueDescription == null) description else "$description，$valueDescription"
        val explain = enabled && allowHint && label != hint && (hovered ||
            focused && (titleAction || ((header || !circle) && (label == null || hint.contains('，')))))
        var showHint by remember { mutableStateOf(false) }
        LaunchedEffect(explain, hovered, hint) {
            showHint = false
            if (explain) {
                delay(280)
                showHint = true
                if (!hovered) {
                    delay(2_000)
                    showHint = false
                }
            }
        }
        if (showHint && explain) {
            val offset = with(LocalDensity.current) { (if (header) 44.dp else (-91).dp).roundToPx() }
            Popup(alignment = Alignment.Center, offset = IntOffset(0, offset)) {
                Text(hint, style = tvTextStyle(13, 19, FontWeight.Medium), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = TvPlayerDesign.text,
                    modifier = Modifier.widthIn(max = 340.dp).background(TvPlayerDesign.feedback, CircleShape)
                        .padding(horizontal = 12.dp, vertical = 5.dp).clearAndSetSemantics { })
            }
        }
    }
}

@Composable
internal fun TvPlaybackControls(
    mediaGeneration: Long,
    focus: TvHudFocus, playing: Boolean, ended: Boolean, enabled: Boolean, seekable: Boolean,
    audio: Boolean, rate: Float, series: Boolean, sequence: Boolean, previous: Boolean, next: Boolean,
    catalog: Boolean, quality: String?, audioLabel: String?, subtitleLabel: String?, readingSubtitle: Boolean,
    position: Long, duration: Long, buffered: Long, cachedRanges: List<TvCachedRange>,
    onToggle: () -> Unit, onSeek: (Long) -> Unit, onSeekTo: (Long) -> Unit,
    onPrevious: () -> Unit, onNext: () -> Unit, onSources: () -> Unit,
    onPanel: (TvPlayerPage, Boolean, FocusRequester) -> Unit,
    onQuickAnchor: (TvPlayerPage, Rect) -> Unit, interactive: Boolean,
    seekStepSeconds: Int, cue: TvSeekCue?, onDragging: (Boolean) -> Unit,
    hdrBadge: String? = null, modifier: Modifier = Modifier,
) {
    val layout = LocalTvLayout.current
    val density = LocalDensity.current
    val geo = TvPlayerGeometry(layout.width, layout.playerHorizontal, density.fontScale >= 1.1f)
    val pages = focus.pages
    val queue = pages.getValue(TvPlayerPage.QUEUE)
    val picture = pages.getValue(if (catalog) TvPlayerPage.SOURCES else TvPlayerPage.RATIO)
    val settings = pages.getValue(TvPlayerPage.SETTINGS)
    val speed = pages.getValue(TvPlayerPage.SPEED)
    val tracks = pages.getValue(TvPlayerPage.AUDIO)
    val subtitles = pages.getValue(TvPlayerPage.SUBTITLE)
    val top = if (catalog) focus.story else pages.getValue(TvPlayerPage.INFO)
    val order = listOfNotNull(queue, picture.takeUnless { audio }, settings, focus.previous.takeIf { previous },
        focus.play.takeIf { enabled }, focus.next.takeIf { next }, speed, tracks, subtitles.takeUnless { audio })
    val resume = focus.lastAction?.takeIf { it in order } ?: if (enabled) focus.play else settings
    fun action(requester: FocusRequester, page: TvPlayerPage): Modifier {
        val index = order.indexOf(requester)
        return Modifier.focusRequester(requester)
            .onFocusChanged { if (it.hasFocus) focus.lastAction = requester }
            .focusProperties {
                up = if (seekable) focus.timeline else top
                left = order.getOrNull(index - 1) ?: FocusRequester.Cancel
                right = order.getOrNull(index + 1) ?: FocusRequester.Cancel
            }
            .tvRemoteKeys {
                if (it.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_DPAD_DOWN) false else {
                    if (it.nativeKeyEvent.repeatCount == 0) onPanel(page, false, requester)
                    true
                }
            }
    }
    @Composable fun RowScope.wing(
        name: String, icon: Int, requester: FocusRequester, page: TvPlayerPage,
        text: String = name, quick: Boolean = false, detail: String? = null,
        font: Float = 15.5f, size: Dp = 21.dp,
    ) {
        val task = if (page == TvPlayerPage.SPEED || page == TvPlayerPage.RATIO) TvPlayerPage.SETTINGS else page
        val full = listOfNotNull(name, detail ?: text.takeIf { it != name }).joinToString("，")
        val short = if (geo.slot.value < size.value + 6 + font * density.fontScale * 2) null
            else if (text.length > 4 && geo.slot.value < 87 * density.fontScale) name else text
        TvHudAction(full, icon, { onPanel(page, quick, requester) },
            action(requester, task).weight(1f).then(if (quick) Modifier.onGloballyPositioned {
                onQuickAnchor(page, it.boundsInWindow())
            } else Modifier), interactive, short, size = size, fontSize = font,
            allowHint = page != TvPlayerPage.SUBTITLE || !readingSubtitle, quickTrigger = quick)
    }
    Column(modifier.fillMaxWidth().padding(bottom = layout.playerVertical)
        .then(if (!interactive) Modifier.clearAndSetSemantics { } else Modifier)) {
        TvPlayerMainFrame(geo, seeker = {
            Column(Modifier.fillMaxWidth()) {
                if (hdrBadge != null && !audio) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = layout.playerHorizontal, vertical = 2.dp),
                        horizontalArrangement = Arrangement.Start, verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.clip(RoundedCornerShape(6.dp))
                            .background(Color(0x28E5B85C))
                            .border(.75.dp, Color(0x88E5B85C), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp)) {
                            Text(hdrBadge, style = tvTextStyle(11.5f, 15f, FontWeight.SemiBold),
                                color = Color(0xFFF5D78E), maxLines = 1)
                        }
                    }
                }
                key(focus) {
                    TvTimeline(position, duration, buffered, onSeek,
                        Modifier.fillMaxWidth().padding(horizontal = layout.playerHorizontal)
                            .focusRequester(focus.timeline).focusProperties { up = top; down = resume },
                        cachedRanges, onSeekTo, seekStepSeconds, seekable && interactive, onToggle, cue, onDragging,
                        mediaGeneration)
                }
            }
        }, leftActions = {
            wing(if (series) "选集" else "队列", Art.drawable.fileway_ic_playlist_play,
                queue, TvPlayerPage.QUEUE, size = 23.dp)
            when {
                audio -> Unit
                catalog -> {
                    val label = quality ?: "片源"
                    val measurer = rememberTextMeasurer()
                    val style = tvTextStyle(14.5f, 20f, FontWeight.Medium)
                    val width = remember(label, style, density, measurer) {
                        with(density) { measurer.measure(label, style, maxLines = 1).size.width.toDp() }
                    }
                    // Preserve equal wing slots. Shed the HQ glyph before truncating a source label.
                    val icon = Art.drawable.fileway_ic_high_quality.takeIf { width + 31.dp <= geo.slot || quality == null }
                    val text = when {
                        quality == null && width + 31.dp > geo.slot -> null
                        width <= geo.slot -> label
                        else -> label.replace(' ', '\n')
                    }
                    TvHudAction("片源", icon, onSources, action(picture, TvPlayerPage.SOURCES).weight(1f),
                        enabled = interactive, label = text, size = 23.dp, fontSize = 14.5f, valueDescription = quality)
                }
                else -> wing("画面", Art.drawable.fileway_ic_fit_screen, picture, TvPlayerPage.RATIO)
            }
            wing("设置", Art.drawable.fileway_ic_settings, settings, TvPlayerPage.SETTINGS)
        }, transport = {
            val unit = if (series) "集" else "项"
            TvHudAction(if (sequence) "上一$unit" else "后退 $seekStepSeconds 秒",
                if (sequence) Art.drawable.fileway_ic_skip_previous else Art.drawable.fileway_ic_fast_rewind,
                onPrevious, action(focus.previous, TvPlayerPage.QUEUE).width(48.dp),
                previous && interactive, circle = true, size = 27.dp)
            TvHudAction(if (ended) "重播" else if (playing) "暂停播放" else "继续播放",
                when { ended -> Art.drawable.fileway_ic_refresh; playing -> Art.drawable.fileway_ic_pause_filled
                    else -> Art.drawable.fileway_ic_play_filled },
                onToggle, action(focus.play, TvPlayerPage.QUEUE).width(48.dp),
                enabled && interactive, primary = true, circle = true, size = 27.dp)
            TvHudAction(if (sequence) "下一$unit" else "快进 $seekStepSeconds 秒",
                if (sequence) Art.drawable.fileway_ic_skip_next else Art.drawable.fileway_ic_fast_forward,
                onNext, action(focus.next, TvPlayerPage.QUEUE).width(48.dp),
                next && interactive, circle = true, size = 27.dp)
        }, rightActions = {
            wing("倍速", Art.drawable.fileway_ic_speed, speed, TvPlayerPage.SPEED,
                if (rate == 1f) "1.0×" else tvPlaybackRate(rate), quick = true, font = 16.5f)
            wing("音轨", Art.drawable.fileway_ic_audio_track, tracks, TvPlayerPage.AUDIO, quick = true, detail = audioLabel)
            if (!audio) wing("字幕", Art.drawable.fileway_ic_subtitles, subtitles, TvPlayerPage.SUBTITLE,
                quick = true, detail = if (readingSubtitle) "正在加载" else subtitleLabel ?: "关闭")
        })
    }
}

internal fun tvHudTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0L) / 1000
    val mm = (seconds / 60 % 60).toString().padStart(2, '0')
    val ss = (seconds % 60).toString().padStart(2, '0')
    return if (seconds >= 3600) "${seconds / 3600}:$mm:$ss" else "$mm:$ss"
}

@Composable
internal fun TvTimeline(
    position: Long, duration: Long, buffered: Long, onSeekBy: (Long) -> Unit, modifier: Modifier,
    cachedRanges: List<TvCachedRange>, onSeekTo: (Long) -> Unit, seekStepSeconds: Int, enabled: Boolean,
    onToggle: () -> Unit, cue: TvSeekCue? = null, onDragging: (Boolean) -> Unit = {},
    mediaGeneration: Long = 0,
) {
    var focused by remember { mutableStateOf(false) }
    var preview by remember(mediaGeneration, duration, enabled) { mutableStateOf<Long?>(null) }
    val seek by rememberUpdatedState(onSeekTo)
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val notifyDragging by rememberUpdatedState(onDragging)
    DisposableEffect(preview != null) {
        if (preview != null) notifyDragging(true)
        onDispose { notifyDragging(false) }
    }
    val hint = preview?.let { TvSeekCue(position, it) } ?: cue
    val shown = hint?.target ?: position
    val style = tvTextStyle(15.5f, 22f, FontWeight.Medium).copy(color = TvPlayerDesign.text)
    val measure = rememberTextMeasurer()
    val elapsed = remember(shown / 1000) { tvHudTime(shown) }
    val total = remember(duration) { if (duration > 0) tvHudTime(duration) else "--:--" }
    val hours = maxOf(duration, shown) >= 3_600_000L
    val widest = if (hours) "0".repeat((maxOf(duration, shown) / 3_600_000L).toString().length) + ":00:00" else "00:00"
    val density = LocalDensity.current
    val width = remember(widest, style, density, measure) {
        with(density) {
            maxOf(measure.measure(widest, style, maxLines = 1).size.width.toDp() + 1.dp,
                (if (hours) 70.5.dp else 47.dp) * fontScale)
        }
    }
    val side = with(density) { (width.roundToPx() + 14.dp.roundToPx()).toFloat() }
    val ranges = remember(duration, cachedRanges) { tvDiskCoverage(duration, cachedRanges) }
    val coverage = remember(duration, position, buffered, ranges) {
        tvTimelineCoverage(duration, position, buffered, ranges)
    }
    val ahead = tvBufferAheadMs(position, buffered, duration)
    val bufferLabel = remember(ahead / 1000, ahead > 0, hint != null) {
        if (hint == null) tvBufferLabel(ahead) else null
    }
    fun target(x: Float, w: Int) = (duration * ((x - side) / (w - side * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)).toLong()
    Row(modifier.height(48.dp).onFocusChanged { focused = it.isFocused }.hoverable(hover, enabled)
        .pointerInput(mediaGeneration, duration, enabled, side) {
            if (duration > 0 && enabled) detectTapGestures { seek(target(it.x, size.width)) }
        }.pointerInput(mediaGeneration, duration, enabled, side) {
            if (duration > 0 && enabled) detectHorizontalDragGestures(
                onDragStart = { preview = target(it.x, size.width) },
                onHorizontalDrag = { change, _ -> change.consume(); preview = target(change.position.x, size.width) },
                onDragEnd = { preview?.let(seek); preview = null }, onDragCancel = { preview = null })
        }.tvRemoteKeys { event ->
            when (event.nativeKeyEvent.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val direction = if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                    if (enabled) onSeekBy(direction * tvSeekDelta(event.nativeKeyEvent, seekStepSeconds))
                    true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    if (enabled && event.nativeKeyEvent.repeatCount == 0) onToggle()
                    true
                }
                else -> false
            }
        }.semantics(mergeDescendants = true) {
            contentDescription = "播放进度"
            stateDescription = listOfNotNull("$elapsed / $total", bufferLabel,
                "含磁盘缓存区间".takeIf { ranges.isNotEmpty() }).joinToString("，")
            if (!enabled) disabled()
            if (duration > 0) progressBarRangeInfo = ProgressBarRangeInfo((shown.toFloat() / duration).coerceIn(0f, 1f), 0f..1f)
            if (enabled) setProgress { value ->
                if (duration > 0 && value.isFinite()) { seek((duration * value.coerceIn(0f, 1f)).toLong()); true } else false
            }
        }.focusable(enabled), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(elapsed, Modifier.width(width), style = style, textAlign = TextAlign.Start, maxLines = 1)
        val timelineAccent = TvPlayerDesign.accent
        val timelineFocus = TvPlayerDesign.focus
        Box(Modifier.weight(1f).fillMaxHeight().drawBehind {
            val progress = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            val cursor = hint?.fraction(duration) ?: progress
            val active = focused || hovered || hint != null
            val thickness = if (active) 4.dp else 3.dp
            val y = size.height / 2
            drawLine(TvPlayerDesign.feedback, Offset(0f, y), Offset(size.width, y),
                strokeWidth = (thickness + 2.dp).toPx(), cap = StrokeCap.Round)
            drawMediaProgressTrack(progress, Color(0xFF484B4C), timelineAccent,
                cachedRanges = coverage, downloadedColor = Color(0xFFABADAE), thickness = thickness)
            if (duration > 0) {
                val center = Offset(size.width * cursor, y)
                if (active) drawCircle(timelineFocus.copy(alpha = .30f), 10.dp.toPx(), center)
                val radius = (if (active) 6.dp else 4.5.dp).toPx()
                drawCircle(TvPlayerDesign.feedback, radius + 1.dp.toPx(), center)
                drawCircle(timelineFocus, radius, center)
            }
        }) {
            if (hint != null && duration > 0) {
                TvSeekHint(hint, duration, Modifier.matchParentSize())
            }
        }
        Text(total, Modifier.width(width), style = style, textAlign = TextAlign.End, maxLines = 1)
    }
}
