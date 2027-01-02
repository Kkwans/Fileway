package io.github.kkwans.fileway.tv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import io.github.kkwans.nasfilebrowser.player.SubtitleReadProgress
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.sample

/** Percent belongs to the read phase. An index has no byte-based completion signal. */
internal fun SubtitleReadProgress.readPercent(): Int? {
    val length = total?.takeIf { it > 0 } ?: return null
    return if (bytes in 0L until length) (bytes.toDouble() / length * 100).toInt().coerceIn(0, 99) else null
}

internal enum class TvSubtitleStatusStyle {
    /** Standalone centered card overlay over playing video. */
    CARD,
    /** Full-width frosted capsule banner inside the subtitle track list. */
    BANNER,
    /** Centered modal-like progress overlay inside the subtitle file browser. */
    OVERLAY,
}

@Composable
internal fun TvProgressRing(
    progress: Float,
    modifier: Modifier = Modifier,
    strokeWidth: Dp = 3.dp,
    tint: Color = TvPlayerDesign.accent,
    trackColor: Color = Color.White.copy(alpha = 0.16f),
) {
    val clamped = progress.coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(durationMillis = if (LocalTvMotion.current.reduced) 0 else 180),
        label = "subtitle-progress-ring",
    )
    Canvas(modifier) {
        val strokePx = strokeWidth.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(size.width - strokePx, size.height - strokePx)
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
        if (animated > 0.005f) {
            drawArc(
                color = tint,
                startAngle = -90f,
                sweepAngle = 360f * animated,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }
    }
}

@OptIn(FlowPreview::class)
@Composable
internal fun TvSubtitleStatus(
    detail: String?,
    source: StateFlow<SubtitleReadProgress>?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    style: TvSubtitleStatusStyle = if (compact) TvSubtitleStatusStyle.BANNER else TvSubtitleStatusStyle.CARD,
    onCancel: (() -> Unit)? = null,
) {
    // Observe only the small feedback surface, sampling large files at most six times per second.
    val initialProgress = remember(source) { source?.value }
    val progress = if (source != null && initialProgress != null) remember(source) { source.sample(160L) }
        .collectAsStateWithLifecycle(initialValue = initialProgress).value else null
    val percent = progress?.readPercent()
    val stage = when {
        progress == null || (progress.total == null && progress.bytes == 0L) -> "正在加载字幕"
        else -> progress.phase
    }
    val note = detail?.takeUnless { it.isBlank() || it == stage || it == "正在加载字幕" }
    val counter = remember(progress, note) {
        val read = progress?.bytes ?: 0L
        val size = progress?.total
        when {
            note != null -> note
            size != null && size > 0 && read < size -> tvSize(read) + " / " + tvSize(size)
            read > 0 && size == null -> "已读取 " + tvSize(read)
            else -> null
        }
    }
    val isOverlay = style == TvSubtitleStatusStyle.OVERLAY
    val isBanner = style == TvSubtitleStatusStyle.BANNER
    val cardShape = RoundedCornerShape(if (isBanner) 12.dp else 16.dp)
    val ringSize = when (style) {
        TvSubtitleStatusStyle.OVERLAY -> 36.dp
        TvSubtitleStatusStyle.CARD -> 30.dp
        TvSubtitleStatusStyle.BANNER -> 22.dp
    }
    val stroke = when (style) {
        TvSubtitleStatusStyle.OVERLAY -> 3.5.dp
        TvSubtitleStatusStyle.CARD -> 3.dp
        TvSubtitleStatusStyle.BANNER -> 2.5.dp
    }

    val cardContent: @Composable () -> Unit = {
        Column(
            modifier = when (style) {
                TvSubtitleStatusStyle.BANNER -> Modifier.fillMaxWidth()
                    .clip(cardShape)
                    .background(Color(0xD8112227))
                    .border(.75.dp, TvPlayerDesign.accent.copy(alpha = .32f), cardShape)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                TvSubtitleStatusStyle.OVERLAY -> Modifier.widthIn(min = 320.dp, max = 440.dp)
                    .clip(cardShape)
                    .background(Color(0xF0102026))
                    .border(1.dp, TvPlayerDesign.accent.copy(alpha = .38f), cardShape)
                    .padding(horizontal = 24.dp, vertical = 20.dp)
                TvSubtitleStatusStyle.CARD -> Modifier.widthIn(min = 280.dp, max = 380.dp)
                    .clip(cardShape)
                    .background(TvPlayerDesign.feedback)
                    .border(.75.dp, Color.White.copy(alpha = .16f), cardShape)
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            },
            verticalArrangement = Arrangement.spacedBy(if (isOverlay) 14.dp else 8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isOverlay) 14.dp else 12.dp),
            ) {
                if (percent != null) {
                    Box(Modifier.size(ringSize), contentAlignment = Alignment.Center) {
                        TvProgressRing(
                            progress = percent / 100f,
                            modifier = Modifier.fillMaxSize(),
                            strokeWidth = stroke,
                        )
                    }
                } else {
                    TvWaitArc(Modifier.size(ringSize))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stage,
                        style = tvTextStyle(
                            if (isOverlay) 17f else if (isBanner) 14.5f else 16.5f,
                            if (isOverlay) 23f else 21f,
                            FontWeight.SemiBold,
                        ),
                        color = TvPlayerDesign.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (counter != null) {
                        Text(
                            counter,
                            style = tvTextStyle(if (isBanner) 12.5f else 13.5f, 18f),
                            color = TvPlayerDesign.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (percent != null) {
                    Text(
                        "$percent%",
                        style = tvTextStyle(
                            if (isOverlay) 20 else if (isBanner) 15 else 17,
                            if (isOverlay) 24 else 21,
                            FontWeight.SemiBold,
                        ).copy(fontFeatureSettings = "tnum"),
                        textAlign = TextAlign.End,
                        color = TvPlayerDesign.accent,
                        maxLines = 1,
                    )
                }
            }
            if (percent != null) {
                val trackHeight = if (isBanner) 3.dp else 4.dp
                Box(
                    Modifier.fillMaxWidth().height(trackHeight)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f)),
                ) {
                    Box(
                        Modifier.fillMaxWidth((percent / 100f).coerceIn(0.01f, 1f))
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(TvPlayerDesign.accent),
                    )
                }
            }
            if (isOverlay && onCancel != null) {
                val cancelFocus = remember { FocusRequester() }
                val interaction = remember { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    runCatching { cancelFocus.requestFocus() }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(
                        onClick = onCancel,
                        interactionSource = interaction,
                        shape = ButtonDefaults.shape(CircleShape),
                        scale = ButtonDefaults.scale(focusedScale = 1f),
                        border = ButtonDefaults.border(focusedBorder = Border.None),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 7.dp),
                        colors = ButtonDefaults.colors(
                            containerColor = Color(0x28FFFFFF),
                            contentColor = TvPlayerDesign.text,
                            focusedContainerColor = PanelFocus,
                            focusedContentColor = PanelInk,
                        ),
                        modifier = Modifier.heightIn(min = 36.dp)
                            .focusRequester(cancelFocus)
                            .border(
                                if (focused) 2.dp else .75.dp,
                                if (focused) PanelFocus else Color.White.copy(alpha = .16f),
                                CircleShape,
                            )
                            .tvTouch(onCancel, interaction = interaction),
                    ) {
                        Text("取消", style = tvTextStyle(13.5f, 18f, FontWeight.Medium))
                    }
                }
            }
        }
    }

    if (isOverlay) {
        Box(
            modifier.fillMaxSize()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xB8061014)),
            contentAlignment = Alignment.Center,
        ) {
            cardContent()
        }
    } else {
        Box(modifier) { cardContent() }
    }
}
