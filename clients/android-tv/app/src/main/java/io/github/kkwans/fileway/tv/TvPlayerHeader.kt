package io.github.kkwans.fileway.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.data.formatPlaybackProgressReadout
import io.github.kkwans.nasfilebrowser.player.PlaybackAhead
import io.github.kkwans.nasfilebrowser.player.PrefetchActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Missing probe values are not evidence of SDR or HDR. */
internal fun tvKnownSpec(raw: String?): String? = raw?.trim()?.takeUnless {
    it.isEmpty() || it == "未知" || it.equals("unknown", true) || it.equals("null", true) ||
        it.equals("n/a", true) || it.equals("unspecified", true)
}

/** Describe only codecs we can identify. The information panel retains the raw track format. */
internal fun tvCodecLabel(raw: String?): String? {
    val codec = tvKnownSpec(raw) ?: return null
    return when (codec.lowercase(java.util.Locale.ROOT).substringAfter('/').substringBefore('.')) {
        "avc", "avc1", "avc3", "h264" -> "H.264"
        "hevc", "hvc1", "hev1", "h265" -> "HEVC"
        "av1", "av01", "av01-main" -> "AV1"
        "vp09", "vp9" -> "VP9"
        "aac", "mp4a-latm" -> "AAC"
        "ac3", "ac-3" -> "Dolby Digital"
        "eac3", "ec-3" -> "Dolby Digital Plus"
        "true-hd", "truehd" -> "TrueHD"
        "flac" -> "FLAC"
        "opus" -> "Opus"
        "dts" -> "DTS"
        else -> when (codec.lowercase(java.util.Locale.ROOT)) {
            "video/x-vnd.on2.vp9" -> "VP9"
            "audio/vnd.dts" -> "DTS"
            else -> codec
        }
    }
}

internal fun TvLayout.storyWidth() = minOf(371.dp, (width - playerHorizontal * 2) * .42f)
internal fun TvLayout.stageWidth() = (width - playerHorizontal * 2 - storyWidth() - 12.dp).coerceAtLeast(1.dp)
internal fun TvLayout.stageHeight() = minOf(stageWidth() * (9f / 16f), height - playerVertical * 2 - 132.dp).coerceAtLeast(1.dp)

@Composable
internal fun BoxScope.TvPlayerScrim(showBottom: Boolean, pauseMode: TvPauseInfoMode? = null) {
    val top = remember(pauseMode) {
        if (pauseMode == TvPauseInfoMode.COMPACT) {
            Brush.verticalGradient(0f to Color(0x9E020909), .12f to Color(0x4A030B0C), .24f to Color.Transparent)
        } else {
            Brush.verticalGradient(0f to Color(0xED020909), .13f to Color(0xC4030B0C), .31f to Color.Transparent)
        }
    }
    val bottom = remember(pauseMode) {
        if (pauseMode == TvPauseInfoMode.COMPACT) {
            // Keep upper/center 70% of paused frame unobstructed; smooth floor gradient for lower-third anchor.
            Brush.verticalGradient(.44f to Color.Transparent, .68f to Color(0x9E040B0E),
                .84f to Color(0xDB030A0C), 1f to Color(0xF502090B))
        } else {
            Brush.verticalGradient(.56f to Color.Transparent, .74f to Color(0x80040B0C),
                .86f to Color(0xD9030A0C), 1f to Color(0xFA02090B))
        }
    }
    val left = remember {
        Brush.horizontalGradient(0f to Color(0xED050C0F), .38f to Color(0xD2060F12),
            .64f to Color(0x6E060F12), .88f to Color.Transparent)
    }
    Box(Modifier.matchParentSize().background(top)
        .then(if (showBottom) Modifier.background(bottom) else Modifier)
        .then(if (pauseMode == TvPauseInfoMode.FULL) Modifier.background(left) else Modifier))
}

internal fun tvBufferSpeedText(
    bytesPerSecond: Long,
    cache: TvCacheState?,
    positionMs: Long,
    durationMs: Long,
    downloadSource: Boolean,
): String? {
    if (downloadSource) return null
    if (bytesPerSecond > 0L) return tvSpeed(bytesPerSecond)
    if (cache != null) {
        val fullyBuffered = cache.io.activity == PrefetchActivity.COMPLETE ||
            cache.io.ahead == PlaybackAhead.BUFFERED_TO_END ||
            (durationMs > 0L && cache.ranges.any { it.startMs <= positionMs + 1_500L && it.endMs >= durationMs - 2_000L })
        if (fullyBuffered) return "已缓冲完"
        val capped = cache.io.activity == PrefetchActivity.WINDOW_FULL ||
            cache.io.activity == PrefetchActivity.STORAGE_LOW ||
            cache.io.ahead == PlaybackAhead.WAITING_FOR_SPACE ||
            cache.prefetchPaused ||
            (cache.limitBytes > 0L && cache.usedBytes >= (cache.limitBytes * 95L) / 100L)
        if (capped) return "缓冲已达上限"
        if (cache.io.activity == PrefetchActivity.DISABLED) return "预缓冲关闭"
    }
    return "0 KB/s"
}

@Composable
internal fun TvPersistentBottomProgressBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    cachedRanges: List<TvCachedRange> = emptyList(),
    modifier: Modifier = Modifier,
) {
    if (durationMs <= 0L) return
    val progress = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    val coverage = remember(durationMs, positionMs, bufferedMs, cachedRanges) {
        tvTimelineCoverage(durationMs, positionMs, bufferedMs, cachedRanges)
    }
    val accentColor = TvPlayerDesign.accent.copy(alpha = .84f)
    Canvas(modifier.fillMaxWidth().height(2.5.dp)) {
        drawRect(Color.Black.copy(alpha = .42f))
        drawRect(Color.White.copy(alpha = .14f))
        for ((start, end) in coverage) {
            val s = start.coerceIn(0f, 1f)
            val e = end.coerceIn(s, 1f)
            if (e > s) {
                drawRect(
                    color = Color.White.copy(alpha = .42f),
                    topLeft = Offset(size.width * s, 0f),
                    size = Size(size.width * (e - s), size.height),
                )
            }
        }
        if (progress > 0f) {
            drawRect(
                color = accentColor,
                topLeft = Offset.Zero,
                size = Size(size.width * progress, size.height),
            )
        }
    }
}

private val beijingTimeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(ZoneId.of("Asia/Shanghai"))

@Composable
private fun tvBeijingTime(): String {
    var time by remember { mutableStateOf(beijingTimeFormat.format(Instant.now())) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = System.currentTimeMillis()
            time = beijingTimeFormat.format(Instant.ofEpochMilli(now))
            delay(60_000 - now % 60_000)
        }
    }
    return time
}

internal fun tvPlaybackProgressAnnotated(text: String, baseColor: Color, baseSizeSp: Float): AnnotatedString {
    val sep = " / "
    val split = text.indexOf(sep)
    if (split <= 0) return AnnotatedString(text)
    val current = text.substring(0, split)
    val total = text.substring(split + sep.length)
    return buildAnnotatedString {
        withStyle(SpanStyle(color = baseColor.copy(alpha = .98f), fontWeight = FontWeight.Medium)) {
            append(current)
        }
        withStyle(SpanStyle(color = baseColor.copy(alpha = .55f), fontWeight = FontWeight.Normal, fontSize = (baseSizeSp * .90f).sp)) {
            append(sep)
        }
        withStyle(SpanStyle(color = baseColor.copy(alpha = .78f), fontWeight = FontWeight.Medium, fontSize = (baseSizeSp * .92f).sp)) {
            append(total)
        }
    }
}

@Composable
internal fun TvPlayerReadout(
    left: Boolean, clock: TvReadoutMode, speed: TvReadoutMode, size: Int, controls: Boolean,
    bytesPerSecond: Long, directSpeed: StateFlow<Long>?, overVideo: Boolean = false,
    timeKind: TvTimeReadoutKind = TvTimeReadoutKind.CLOCK, positionMs: Long = 0L, durationMs: Long = 0L,
    cache: TvCacheState? = null, downloadSource: Boolean = false,
) {
    val showTimeSlot = clock.placed(left, controls, naturalLeft = true)
    val showSpeed = speed.placed(left, controls, naturalLeft = false)
    val timeText = if (!showTimeSlot) null else when (timeKind) {
        TvTimeReadoutKind.CLOCK -> tvBeijingTime()
        TvTimeReadoutKind.PLAYBACK_PROGRESS -> formatPlaybackProgressReadout(positionMs, durationMs)
    }
    if (timeText == null && !showSpeed) return
    val density = LocalDensity.current
    val shadow = remember(density) {
        with(density) { Shadow(Color(0xEB000000), Offset(0f, 1.dp.toPx()), 3.5.dp.toPx()) }
    }
    val style = tvTextStyle(size, size + 6, FontWeight.Medium).copy(
        shadow = shadow,
        fontFeatureSettings = "tnum",
        letterSpacing = 0.25.sp,
    )
    @Composable fun TimeValue(text: String) {
        if (timeKind == TvTimeReadoutKind.PLAYBACK_PROGRESS && text.contains(" / ")) {
            Text(
                tvPlaybackProgressAnnotated(text, TvPlayerDesign.text, size.toFloat()),
                style = style,
                maxLines = 1,
                softWrap = false,
            )
        } else {
            Text(text, style = style, color = TvPlayerDesign.text, maxLines = 1, softWrap = false)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (timeText != null && left) TimeValue(timeText)
        if (showSpeed) {
            val rate = directSpeed?.collectAsStateWithLifecycle()?.value ?: bytesPerSecond
            val speedLabel = remember(rate, cache, positionMs, durationMs, downloadSource) {
                tvBufferSpeedText(rate, cache, positionMs, durationMs, downloadSource)
            }
            if (speedLabel != null) Text(speedLabel,
                Modifier.then(if (timeText != null) Modifier.padding(
                    start = if (left) 14.dp else 0.dp, end = if (left) 0.dp else 14.dp
                ) else Modifier), textAlign = if (left) TextAlign.Start else TextAlign.End,
                color = TvPlayerDesign.text, maxLines = 1, softWrap = false, style = style)
        }
        if (timeText != null && !left) TimeValue(timeText)
    }
}

internal fun tvReadoutInset(axis: Dp, percent: Int): Dp =
    maxOf(6.dp, axis * (percent.coerceIn(0, 12) / 100f))

@Composable
internal fun BoxScope.TvPlaybackHeader(
    title: String, details: Boolean, focus: TvHudFocus,
    visible: Boolean, interactive: Boolean, holdActions: Boolean, side: Boolean, canSeek: Boolean,
    clock: TvReadoutMode, speed: TvReadoutMode, textSize: Int, bytesPerSecond: Long, directSpeed: StateFlow<Long>?,
    corners: TvReadoutCorners,
    onExit: () -> Unit, onDetails: () -> Unit, onInfo: () -> Unit,
    showTitle: Boolean = true,
    timeKind: TvTimeReadoutKind = TvTimeReadoutKind.CLOCK, positionMs: Long = 0L, durationMs: Long = 0L,
    cache: TvCacheState? = null, downloadSource: Boolean = false,
) {
    if (!visible && !clock.persistent && !speed.persistent) return
    val layout = LocalTvLayout.current
    if (!visible) {
        // Neither the action slots nor the title participate in the persistent overlay.
        for (left in listOf(true, false)) {
            if (!clock.placed(left, false, true) && !speed.placed(left, false, false)) continue
            val x = tvReadoutInset(layout.width, if (left) corners.leftX else corners.rightX)
            val y = tvReadoutInset(layout.height, if (left) corners.leftY else corners.rightY)
            Box(Modifier.align(if (left) Alignment.TopStart else Alignment.TopEnd)
                .padding(horizontal = x, vertical = y)) {
                TvPlayerReadout(left, clock, speed, textSize, false, bytesPerSecond, directSpeed, overVideo = true,
                    timeKind = timeKind, positionMs = positionMs, durationMs = durationMs,
                    cache = cache, downloadSource = downloadSource)
            }
        }
        return
    }
    val info = focus.pages.getValue(TvPlayerPage.INFO)
    val destination = if (canSeek) focus.timeline else focus.pages.getValue(TvPlayerPage.SETTINGS)
    fun nav(target: FocusRequester, before: FocusRequester?, after: FocusRequester?) =
        Modifier.focusRequester(target).focusProperties {
            up = FocusRequester.Cancel
            down = destination
            left = before ?: FocusRequester.Cancel
            right = after ?: FocusRequester.Cancel
        }
    val showActions = interactive || holdActions
    val showCenterTitle = showTitle && details
    // In the 960-unit vectors the back arrow starts at 177 and the info ring ends at 880.
    // Expand the row around the original axis, keeping both complete 48dp focus targets.
    val backOutset = if (showActions) 24.dp - 23.dp * ((480 - 177) / 960f) else 0.dp
    val infoOutset = if (showActions) 24.dp - 21.dp * ((880 - 480) / 960f) else 0.dp
    val area = (if (side) layout.stageWidth() else layout.width - layout.playerHorizontal * 2) +
        backOutset + infoOutset
    val density = LocalDensity.current
    val meter = rememberTextMeasurer()
    val readoutStyle = tvTextStyle(textSize, textSize + 6, FontWeight.Medium).copy(fontFeatureSettings = "tnum")
    val timeSample = if (timeKind == TvTimeReadoutKind.PLAYBACK_PROGRESS) "0:00:00 / 0:00:00" else "00:00"
    val timeWidth = remember(meter, density, readoutStyle, timeSample) {
        with(density) { meter.measure(timeSample, readoutStyle).size.width.toDp() }
    }
    val rateWidth = remember(meter, density, readoutStyle) {
        with(density) { meter.measure("1024.0 MB/s", readoutStyle).size.width.toDp() }
    }
    fun slot(left: Boolean): Dp {
        val time = clock.placed(left, visible, true)
        val rate = speed.placed(left, visible, false)
        return (if (time) timeWidth else 0.dp) + (if (rate) rateWidth else 0.dp) +
            (if (time && rate) 14.dp else 0.dp) + (if (!showActions) 0.dp else if (time || rate) 58.dp else 48.dp)
    }
    val reserve = maxOf(slot(true) - backOutset, slot(false) - infoOutset)
    val symmetric = area - backOutset - infoOutset >= reserve * 2 + 150.dp * density.fontScale
    @Composable fun LeftSlot() {
        val width = if (symmetric) reserve + backOutset else slot(true)
        Row(Modifier.widthIn(min = width), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showActions) TvHudAction("退出播放", Art.drawable.fileway_ic_arrow_back, onExit,
                nav(focus.back, null, if (showCenterTitle) focus.story else info).width(48.dp),
                enabled = interactive, circle = true, header = true, size = 23.dp)
            TvPlayerReadout(true, clock, speed, textSize, true, bytesPerSecond, directSpeed,
                timeKind = timeKind, positionMs = positionMs, durationMs = durationMs,
                cache = cache, downloadSource = downloadSource)
        }
    }
    @Composable fun RightSlot() {
        val width = if (symmetric) reserve + infoOutset else slot(false)
        Row(Modifier.widthIn(min = width), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            TvPlayerReadout(false, clock, speed, textSize, true, bytesPerSecond, directSpeed,
                timeKind = timeKind, positionMs = positionMs, durationMs = durationMs,
                cache = cache, downloadSource = downloadSource)
            if (showActions) TvHudAction("播放信息", Art.drawable.fileway_ic_info, onInfo,
                nav(info, if (showCenterTitle) focus.story else focus.back, null).width(48.dp),
                enabled = interactive, circle = true, size = 21.dp, header = true)
        }
    }
    Row(Modifier.align(Alignment.TopStart).padding(start = layout.playerHorizontal - backOutset, top = layout.playerVertical)
        .width(area).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        LeftSlot()
        if (!showTitle) {
            Spacer(Modifier.weight(1f))
        } else {
            Box(Modifier.weight(1f).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                if (showActions && details) {
                    TvHudAction("作品详情", Art.drawable.fileway_ic_expand_more, onDetails,
                        nav(focus.story, focus.back, info).widthIn(max = 560.dp),
                        enabled = interactive, label = title, valueDescription = title, fontSize = if (side) 19f else 21f,
                        size = 20.dp, header = true, titleAction = true)
                } else {
                    Text(title, style = tvTextStyle(if (side) 19 else 21, 29, FontWeight.Medium),
                        color = TvPlayerDesign.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center)
                }
            }
        }
        RightSlot()
    }
}
