package io.github.kkwans.fileway.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import io.github.kkwans.fileway.design.R as Art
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
internal fun BoxScope.TvPlayerScrim(showBottom: Boolean, paused: Boolean) {
    val top = remember {
        Brush.verticalGradient(0f to Color(0xE8020909), .13f to Color(0xAD030B0C), .31f to Color.Transparent)
    }
    val bottom = remember {
        Brush.verticalGradient(.56f to Color.Transparent, .74f to Color(0x80040B0C),
            .86f to Color(0xD9030A0C), 1f to Color(0xFA02090B))
    }
    val left = remember {
        Brush.horizontalGradient(0f to Color(0xED071113), .35f to Color(0xCE071113),
            .49f to Color(0xA8071113), .72f to Color.Transparent)
    }
    Box(Modifier.matchParentSize().background(top)
        .then(if (showBottom) Modifier.background(bottom) else Modifier)
        .then(if (paused) Modifier.background(left) else Modifier))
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

@Composable
internal fun TvPlayerReadout(
    left: Boolean, clock: TvReadoutMode, speed: TvReadoutMode, size: Int, controls: Boolean,
    bytesPerSecond: Long, directSpeed: StateFlow<Long>?, overVideo: Boolean = false,
) {
    val showTime = clock.placed(left, controls, naturalLeft = true)
    val showSpeed = speed.placed(left, controls, naturalLeft = false)
    if (!showTime && !showSpeed) return
    val density = LocalDensity.current
    val shadow = remember(density) {
        with(density) { Shadow(Color(0xED000000), Offset(0f, 1.dp.toPx()), 2.5.dp.toPx()) }
    }
    val backing = if (!overVideo) Modifier else Modifier.drawWithCache {
        val center = Offset(this.size.width * (if (left) .25f else .75f), this.size.height / 2f)
        val radius = maxOf(this.size.width * 1.25f, 110.dp.toPx())
        val shade = Brush.radialGradient(0f to Color(0xA3030A0C), .45f to Color(0x73030A0C),
            1f to Color.Transparent, center = center, radius = radius)
        onDrawBehind { drawCircle(shade, radius, center) }
    }
    val style = tvTextStyle(size, size + 6, FontWeight.Medium).copy(shadow = shadow)
    Row(backing, verticalAlignment = Alignment.CenterVertically) {
        if (showTime && left) Text(tvBeijingTime(), style = style, color = TvPlayerDesign.text, maxLines = 1)
        if (showSpeed) {
            val rate = directSpeed?.collectAsStateWithLifecycle()?.value ?: bytesPerSecond
            Text(remember(rate) { tvSpeed(rate) },
                Modifier.then(if (showTime) Modifier.padding(
                    start = if (left) 14.dp else 0.dp, end = if (left) 0.dp else 14.dp
                ) else Modifier), textAlign = if (left) TextAlign.Start else TextAlign.End,
                color = TvPlayerDesign.text, maxLines = 1, softWrap = false, style = style)
        }
        if (showTime && !left) Text(tvBeijingTime(), style = style, color = TvPlayerDesign.text, maxLines = 1)
    }
}

@Composable
internal fun BoxScope.TvPlaybackHeader(
    title: String, details: Boolean, focus: TvHudFocus,
    visible: Boolean, interactive: Boolean, holdActions: Boolean, side: Boolean, canSeek: Boolean,
    clock: TvReadoutMode, speed: TvReadoutMode, textSize: Int, bytesPerSecond: Long, directSpeed: StateFlow<Long>?,
    onExit: () -> Unit, onDetails: () -> Unit, onInfo: () -> Unit,
) {
    if (!visible && !clock.persistent && !speed.persistent) return
    val layout = LocalTvLayout.current
    val info = focus.pages.getValue(TvPlayerPage.INFO)
    val destination = if (canSeek) focus.timeline else focus.pages.getValue(TvPlayerPage.SETTINGS)
    fun nav(target: FocusRequester, before: FocusRequester?, after: FocusRequester?) =
        Modifier.focusRequester(target).focusProperties {
            up = FocusRequester.Cancel
            down = destination
            left = before ?: FocusRequester.Cancel
            right = after ?: FocusRequester.Cancel
        }
    val area = if (side) layout.stageWidth() else layout.width - layout.playerHorizontal * 2
    val scale = LocalDensity.current.fontScale * textSize / 16f
    val showActions = visible && (interactive || holdActions)
    fun readoutWidth(left: Boolean): Float {
        val time = clock.placed(left, visible, true)
        val rate = speed.placed(left, visible, false)
        return ((if (time) 48f else 0f) + (if (rate) 107f else 0f)) * scale +
            if (time && rate) 14f else 0f
    }
    fun slot(left: Boolean): Float {
        val readout = readoutWidth(left)
        val action = if (showActions) 48f else 0f
        return action + readout + if (action > 0f && readout > 0f) 10f else 0f
    }
    val reserve = maxOf(slot(true), slot(false)).dp
    val symmetric = area >= reserve * 2 + 220.dp
    @Composable fun LeftSlot() {
        val width = if (symmetric) reserve else slot(true).dp
        Row(Modifier.widthIn(min = width), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showActions) TvHudAction("退出播放", Art.drawable.fileway_ic_arrow_back, onExit,
                nav(focus.back, null, if (details) focus.story else info).width(48.dp),
                enabled = interactive, circle = true, header = true, size = 23.dp)
            TvPlayerReadout(true, clock, speed, textSize, visible, bytesPerSecond, directSpeed, overVideo = !visible)
        }
    }
    @Composable fun RightSlot() {
        val width = if (symmetric) reserve else slot(false).dp
        Row(Modifier.widthIn(min = width), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            TvPlayerReadout(false, clock, speed, textSize, visible, bytesPerSecond, directSpeed, overVideo = !visible)
            if (showActions) TvHudAction("播放信息", Art.drawable.fileway_ic_info, onInfo,
                nav(info, if (details) focus.story else focus.back, null).width(48.dp),
                enabled = interactive, circle = true, size = 21.dp, header = true)
        }
    }
    Row(Modifier.align(Alignment.TopStart).padding(start = layout.playerHorizontal, top = layout.playerVertical)
        .width(area).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        LeftSlot()
        Box(Modifier.weight(1f).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            if (visible) {
                if (showActions && details) {
                    TvHudAction("作品详情", Art.drawable.fileway_ic_expand_more, onDetails,
                        nav(focus.story, focus.back, info).widthIn(max = 560.dp),
                        enabled = interactive, label = title, fontSize = if (side) 19f else 21f,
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
