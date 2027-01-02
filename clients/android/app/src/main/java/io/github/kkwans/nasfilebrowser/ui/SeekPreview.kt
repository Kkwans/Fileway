package io.github.kkwans.nasfilebrowser.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.res.painterResource
import io.github.kkwans.nasfilebrowser.R
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.data.VideoSprite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** Prefetch silently after first frame renders so the very first drag shows a sprite preview immediately. */
@Composable internal fun rememberSeekPreview(
    model: ClientModel,
    file: ResourceRef,
    generation: Long,
    dragging: Boolean,
    preloadReady: Boolean = false,
): Pair<VideoSprite, Bitmap>? {
    var attempt by remember(file, generation) { mutableIntStateOf(0) }
    var loading by remember(file, generation) { mutableStateOf(false) }
    var asset by remember(file, generation) { mutableStateOf<Pair<VideoSprite, Bitmap>?>(null) }
    LaunchedEffect(dragging, file, generation) {
        if (dragging && asset == null && !loading) attempt += 1
    }
    LaunchedEffect(preloadReady, file, generation) {
        if (preloadReady && attempt == 0) {
            delay(800L)
            if (attempt == 0) attempt = 1
        }
    }
    LaunchedEffect(attempt, file, generation) {
        if (attempt == 0 || asset != null) return@LaunchedEffect
        loading = true
        try { asset = model.videoSprite(file) }
        catch (error: Exception) { if (error is CancellationException) throw error }
        finally { loading = false }
    }
    return asset
}

@Composable internal fun PictureSeekFeedback(targetMs: Long, startMs: Long, durationMs: Long,
    asset: Pair<VideoSprite, Bitmap>?, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val thumbnailWidth = minOf(176.dp, (maxHeight - 108.dp) * (16f / 9f), maxWidth * 0.56f)
        val showSprite = asset != null && thumbnailWidth >= 88.dp
        SeekFeedbackContent(
            target = targetMs,
            start = startMs,
            duration = durationMs,
            asset = if (showSprite) asset else null,
            thumbnailWidth = thumbnailWidth,
        )
    }
}

internal fun formatSeekDeltaChinese(deltaMs: Long): String {
    val totalSeconds = (abs(deltaMs) / 1000L)
    if (totalSeconds <= 0L) return "原位"
    val prefix = if (deltaMs > 0L) "快进 " else "倒退 "
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    val span = when {
        hours > 0L -> "${hours}小时${minutes.toString().padStart(2, '0')}分${seconds.toString().padStart(2, '0')}秒"
        minutes > 0L && seconds > 0L -> "${minutes}分${seconds}秒"
        minutes > 0L -> "${minutes}分钟"
        else -> "${seconds}秒"
    }
    return prefix + span
}

@Composable private fun SeekFeedbackContent(
    target: Long,
    start: Long,
    duration: Long,
    asset: Pair<VideoSprite, Bitmap>? = null,
    thumbnailWidth: Dp = 168.dp,
) {
    val time = clock(target)
    val deltaMs = target - start
    val deltaLabel = formatSeekDeltaChinese(deltaMs)
    val forward = deltaMs >= 0L
    val fraction = if (duration > 0L) (target.toDouble() / duration.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
    val percentLabel = if (duration > 0L) {
        val tenths = (fraction * 1000f).roundToInt().coerceAtMost(if (target < duration) 999 else 1000)
        if (tenths % 10 == 0) "${tenths / 10}%" else "${tenths / 10}.${tenths % 10}%"
    } else ""
    val deltaColor = when {
        abs(deltaMs) < 1000L -> Color.White.copy(alpha = .72f)
        forward -> Color(0xFF9BE7CE)
        else -> Color(0xFFFFC98A)
    }
    val shape = RoundedCornerShape(14.dp)
    val contentW = if (asset != null) thumbnailWidth else 160.dp
    Column(
        Modifier
            .shadow(12.dp, shape)
            .clip(shape)
            .background(Color(0xEB0C141A))
            .border(0.75.dp, Color.White.copy(alpha = .15f), shape)
            .clearAndSetSemantics {
                contentDescription = "画面拖动进度"
                stateDescription = listOfNotNull(
                    time,
                    if (duration > 0) "共 ${clock(duration)}" else null,
                    percentLabel.takeIf { it.isNotEmpty() },
                    deltaLabel,
                ).joinToString("，")
            }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (asset != null) {
            SeekThumbnail(
                asset = asset,
                positionMs = target,
                width = thumbnailWidth,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .border(0.5.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(8.dp)),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(time, color = Color.White, fontSize = 16.5.sp, lineHeight = 21.sp,
                    fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, maxLines = 1)
                if (duration > 0) {
                    Text("/", color = Color.White.copy(alpha = .38f),
                        fontSize = 12.sp, lineHeight = 21.sp, maxLines = 1)
                    Text(clock(duration), color = Color.White.copy(alpha = .62f),
                        fontSize = 12.5.sp, lineHeight = 21.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                }
                if (percentLabel.isNotEmpty()) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color.White.copy(alpha = .12f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text(percentLabel, color = Color.White.copy(alpha = .92f),
                            fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace, maxLines = 1)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (abs(deltaMs) >= 1000L) {
                    FilewayIcon(R.drawable.ic_fast, null, Modifier.size(14.dp).rotate(if (!forward) 180f else 0f),
                        tint = deltaColor)
                }
                Text(deltaLabel, color = deltaColor, fontSize = 12.sp, lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
        if (duration > 0L) {
            Box(
                Modifier
                    .width(contentW)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = .16f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(deltaColor),
                )
            }
        }
    }
}

@Composable internal fun SeekThumbnail(asset: Pair<VideoSprite, Bitmap>, positionMs: Long, width: Dp, modifier: Modifier) {
    Box(modifier.width(width).height(width * 9f / 16f).clip(RoundedCornerShape(12.dp))
        .background(Color.White.copy(alpha = .06f)), contentAlignment = Alignment.Center) {
        val (sprite, bitmap) = asset
        val image = remember(bitmap) { bitmap.asImageBitmap() }
        val (x, y) = sprite.tileAt(positionMs)
        Canvas(Modifier.matchParentSize().semantics { contentDescription = "当前拖动时间附近的视频缩略图" }) {
            val scale = minOf(size.width / sprite.width, size.height / sprite.height)
            val widthPx = (sprite.width * scale).toInt()
            val heightPx = (sprite.height * scale).toInt()
            drawImage(image, srcOffset = IntOffset(x, y), srcSize = IntSize(sprite.width, sprite.height),
                dstOffset = IntOffset((size.width.toInt() - widthPx) / 2, (size.height.toInt() - heightPx) / 2),
                dstSize = IntSize(widthPx, heightPx))
        }
    }
}

/** Compact neutral glass feedback. Percent remains available to accessibility. */
@Composable internal fun PlayerLevelFeedback(brightness: Boolean, level: Float, modifier: Modifier = Modifier, vertical: Boolean = false) {
    val amount = level.coerceIn(0f, 1f)
    PlayerFeedbackWindow(modifier) {
        if (vertical) Column(Modifier.width(52.dp).padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FilewayIcon(if (brightness) R.drawable.ic_theme_light else R.drawable.art_volume, null, Modifier.size(20.dp), tint = Color.White)
            Box(Modifier.width(4.dp).height(96.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .22f))) {
                Box(Modifier.fillMaxWidth().fillMaxHeight(amount).align(Alignment.BottomCenter).background(Color.White))
            }
            Text("${(amount * 100).toInt()}%", color = Color.White, fontSize = 12.sp, maxLines = 1)
        } else
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilewayIcon(if (brightness) R.drawable.ic_theme_light else R.drawable.art_volume, null,
                Modifier.size(24.dp), tint = Color.White)
            LinearProgressIndicator(progress = { amount }, modifier = Modifier.width(104.dp).height(4.dp),
                color = Color.White, trackColor = Color.White.copy(alpha=.22f), gapSize = 0.dp, drawStopIndicator = {})
            Text("${(amount * 100).toInt()}%", Modifier.widthIn(min=36.dp), color = Color.White, fontSize = 13.sp)
        }
    }
}

@Composable internal fun PlayerActionFeedback(message: String, icon: Int, modifier: Modifier = Modifier) {
    PlayerFeedbackWindow(modifier) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilewayIcon(icon, null, Modifier.size(24.dp), tint = Color.White)
            Text(message, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** Holding can last throughout a scene; this tag leaves the image centre unobstructed. */
@Composable internal fun PlayerHoldFeedback(rate: Float, modifier: Modifier = Modifier) {
    val label = rate.toString().trimEnd('0').trimEnd('.')
    PlayerFeedbackWindow(modifier, topAligned = true) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilewayIcon(R.drawable.ic_fast, null, Modifier.size(16.dp), tint = Color.White)
            Text("${label}× 倍速中", color = Color.White, fontSize = 12.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}
