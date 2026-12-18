package io.github.kkwans.fileway.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import coil3.compose.AsyncImage
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.player.PlayerState
import kotlinx.coroutines.delay
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Omit missing probe values from the compact header. Never infer SDR or HDR. */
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
        Brush.horizontalGradient(0f to Color(0xE6071113), .38f to Color(0xBC071113), .65f to Color.Transparent)
    }
    Box(Modifier.matchParentSize().background(top)
        .then(if (showBottom) Modifier.background(bottom) else Modifier)
        .then(if (paused) Modifier.background(left) else Modifier))
}

@Composable
internal fun TvPlayerCredits(model: TvModel, catalog: TvPlayerCatalog, compact: Boolean = false) {
    val credits = catalog.detail?.detail?.credits?.items.orEmpty()
    if (credits.isEmpty()) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 14.dp)) {
        credits.take(if (LocalDensity.current.fontScale > 1.15f) 2 else 3).forEach { person ->
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                person.portraitEndpoint?.let { endpoint ->
                    val request = remember(catalog, endpoint) { catalog.art.forEndpoint(endpoint).request }
                    AsyncImage(request, contentDescription = null, imageLoader = model.imageLoader,
                        modifier = Modifier.size(if (compact) 33.dp else 38.dp).clip(CircleShape),
                        contentScale = ContentScale.Crop)
                }
                Column(Modifier.weight(1f)) {
                    Text(person.name, color = TvPlayerDesign.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = tvTextStyle(if (compact) 13 else 14, 19, FontWeight.Medium))
                    val role = person.role.ifBlank { person.roles.joinToString(" · ") }
                    if (role.isNotBlank()) Text(role, color = TvPlayerDesign.secondary,
                        style = tvTextStyle(12, 17), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun TvPlayerScore(catalog: TvPlayerCatalog) {
    val card = catalog.detail?.card ?: return
    val rating = card.primaryRating
    val meta = listOfNotNull(card.year?.toString(), card.countries.firstOrNull(),
        catalog.detail?.detail?.fields?.get("genre")?.values?.take(2)?.joinToString(" · ")).joinToString(" · ")
    if (rating == null && meta.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (rating != null) {
            val gold = Color(0xFFFFDA94)
            Icon(painterResource(Art.drawable.fileway_ic_star), null, Modifier.size(16.dp), tint = gold)
            val value = if (rating.scale == 10.0) rating.value.toString() else "${rating.value}/${rating.scale}"
            Text(value, color = gold, style = tvTextStyle(17, 23, FontWeight.Medium), maxLines = 1)
            Text(rating.provider, color = TvPlayerDesign.text, style = tvTextStyle(14, 21), maxLines = 1)
            Spacer(Modifier.width(6.dp))
        }
        Text(meta, color = TvPlayerDesign.text, style = tvTextStyle(14, 21),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun TvPlayerPauseSummary(model: TvModel, catalog: TvPlayerCatalog) {
    val layout = LocalTvLayout.current
    val y = maxOf(layout.playerVertical + 78.dp, layout.height * .244f)
    val bottom = layout.playerVertical + 114.dp
    val available = (layout.height - y - bottom).coerceAtLeast(0.dp)
    val scale = LocalDensity.current.fontScale
    if (available < 64.dp * scale) return
    Column(Modifier.padding(start = layout.playerHorizontal, top = y).width(minOf(layout.width * .45f, 405.dp))
        .heightIn(max = available), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        TvPlayerScore(catalog)
        catalog.overview?.let { plot ->
            Text(plot, style = tvTextStyle(17, 27), color = TvPlayerDesign.text,
                maxLines = if (available >= 202.dp * scale) 3 else 2, overflow = TextOverflow.Ellipsis)
        }
        if (available >= 160.dp * scale) TvPlayerCredits(model, catalog)
    }
}

@Composable
internal fun BoxScope.TvPlaybackHeader(
    state: TvMediaState, player: PlayerState, catalog: TvPlayerCatalog?, focus: TvHudFocus,
    visible: Boolean, interactive: Boolean, side: Boolean, paused: Boolean, canSeek: Boolean,
    showTime: Boolean, showSpeed: Boolean, bytesPerSecond: Long, onExit: () -> Unit, onDetails: () -> Unit,
    onInfo: () -> Unit,
) {
    if (!visible && !showTime && !(showSpeed && state.fileSource)) return
    val layout = LocalTvLayout.current
    var time by remember { mutableStateOf("") }
    LaunchedEffect(showTime) {
        if (showTime) while (true) {
            time = ZonedDateTime.now(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("HH:mm"))
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }
    val details = catalog != null
    val info = focus.pages.getValue(TvPlayerPage.INFO)
    val destination = if (canSeek) focus.timeline else focus.pages.getValue(TvPlayerPage.SETTINGS)
    fun nav(target: FocusRequester, before: FocusRequester?, after: FocusRequester?) =
        Modifier.focusRequester(target).focusProperties {
            up = FocusRequester.Cancel
            down = destination
            left = before ?: FocusRequester.Cancel
            right = after ?: FocusRequester.Cancel
        }
    val small = layout.width.value / LocalDensity.current.fontScale < 700f
    val area = if (side) layout.stageWidth() else layout.width - layout.playerHorizontal * 2
    Row(Modifier.align(Alignment.TopStart).padding(start = layout.playerHorizontal, top = layout.playerVertical)
        .width(area), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (visible && interactive) TvHudAction("退出播放", Art.drawable.fileway_ic_arrow_back, onExit,
            nav(focus.back, null, if (details) focus.story else info).width(48.dp), circle = true, glass = true, header = true)
        if (visible) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val chapter = catalog?.chapter
                Text(catalog?.title ?: state.file?.name.orEmpty(),
                    if (chapter != null) Modifier.widthIn(max = area * .3f) else Modifier,
                    style = tvTextStyle(if (side) 20 else 22, 29, FontWeight.Medium), color = TvPlayerDesign.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (chapter != null) {
                    Box(Modifier.size(1.dp, 19.dp).background(Color.White.copy(alpha = .4f)))
                    Text(chapter, style = tvTextStyle(16, 22), color = TvPlayerDesign.text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val specs = listOfNotNull(
                when { state.ugreenSource -> "绿联影视"; state.catalogSource -> "片库"; state.downloadSource -> "本机下载"; else -> "文件" },
                catalog?.takeIf { it.accessible }?.variant?.editionName?.takeIf { it.isNotBlank() },
                catalog?.quality ?: if (player.width > 0 && player.height > 0) "${player.width} × ${player.height}" else null,
                tvKnownSpec(state.info?.optString("dynamicRange")) ?: tvKnownSpec(player.sourceDynamicRange),
                tvCodecLabel(state.info?.optString("videoCodec")) ?: tvCodecLabel(player.sourceVideoCodec),
                if (state.compatible) "SDR 兼容" else null,
                tvCodecLabel(player.audio.firstOrNull { it.id >= 0 && it.id == player.selectedAudio }?.codec),
            )
            Text(specs.joinToString(" · "), style = tvTextStyle(13, 19), color = Color(0xFFDAE2E2),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End,
            modifier = if (visible) Modifier else Modifier.background(Color(0x9903090B), TvShape).padding(horizontal = 8.dp, vertical = 4.dp)) {
            if (showTime) Text(time, style = tvTextStyle(18, 24, FontWeight.Medium), color = TvPlayerDesign.text)
            val status = when {
                visible && paused -> "已暂停"
                visible && player.ended -> "已结束"
                showSpeed && state.fileSource -> tvSpeed(bytesPerSecond)
                visible && state.downloadSource -> "离线播放"
                visible && player.waitingForBuffer -> "缓冲中"
                visible && player.playing -> "播放中"
                else -> null
            }
            if (status != null) Text(status, style = tvTextStyle(12.5f, 18f), color = TvPlayerDesign.text)
        }
        if (visible && interactive) Row(Modifier.background(Color(0xAA0D1B1D), CircleShape)
            .border(.75.dp, Color.White.copy(alpha = .16f), CircleShape)) {
            val button = if (small) 48.dp else 112.dp * LocalDensity.current.fontScale
            if (details) TvHudAction("作品详情", Art.drawable.fileway_ic_movie, onDetails,
                nav(focus.story, focus.back, info).width(button), label = if (small) null else "作品详情",
                fontSize = 14.5f, size = 19.dp, header = true)
            TvHudAction("播放信息", Art.drawable.fileway_ic_info, onInfo,
                nav(info, if (details) focus.story else focus.back, null).width(button),
                label = if (small) null else "播放信息", fontSize = 14.5f, size = 19.dp, header = true)
        }
    }
}
