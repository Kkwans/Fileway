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
import kotlin.math.abs

/** Fetch at most once per playback generation, only after the first timeline drag. */
@Composable internal fun rememberSeekPreview(model: ClientModel, file: ResourceRef, generation: Long, dragging: Boolean): Pair<VideoSprite, Bitmap>? {
    var requested by remember(file, generation) { mutableStateOf(false) }
    var asset by remember(file, generation) { mutableStateOf<Pair<VideoSprite, Bitmap>?>(null) }
    LaunchedEffect(dragging, file, generation) { if (dragging) requested = true }
    LaunchedEffect(requested, file, generation) {
        if (!requested) return@LaunchedEffect
        try { asset = model.videoSprite(file) }
        catch (error: Exception) { if (error is CancellationException) throw error }
    }
    return asset
}

@Composable internal fun PictureSeekFeedback(targetMs: Long, startMs: Long, durationMs: Long,
    asset: Pair<VideoSprite, Bitmap>?, modifier: Modifier = Modifier) {
    // Keep the time at a stable anchor while the optional sprite is fetched.
    // The actual visible time owns the semantics in the player's active window.
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val thumbnailWidth = minOf(160.dp, (maxHeight - 90.dp) * (8f / 9f), maxWidth * 0.46f)
        if (asset != null && thumbnailWidth >= 72.dp) {
            val offset = 38.dp + thumbnailWidth * (9f / 32f)
            SeekThumbnail(asset, targetMs, thumbnailWidth, Modifier.offset(y = -offset))
        }
        SeekFeedbackContent(targetMs, startMs, durationMs)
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

@Composable private fun SeekFeedbackContent(target: Long, start: Long, duration: Long) {
    val time = clock(target)
    val deltaMs = target - start
    val deltaLabel = formatSeekDeltaChinese(deltaMs)
    val forward = deltaMs >= 0L
    val deltaColor = when {
        abs(deltaMs) < 1000L -> Color.White.copy(alpha = .72f)
        forward -> Color(0xFF9BE7CE)
        else -> Color(0xFFFFC98A)
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.clip(shape)
            .background(Color(0xE00C1519))
            .border(0.75.dp, Color.White.copy(alpha = .14f), shape)
            .clearAndSetSemantics {
                contentDescription = "画面拖动进度"
                stateDescription = if (duration > 0) "$time，共 ${clock(duration)}，$deltaLabel" else "$time，$deltaLabel"
            }
            .padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(time, color = Color.White, fontSize = 17.sp, lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, maxLines = 1)
            if (duration > 0) {
                Text("/", color = Color.White.copy(alpha = .38f),
                    fontSize = 12.sp, lineHeight = 22.sp, maxLines = 1)
                Text(clock(duration), color = Color.White.copy(alpha = .62f),
                    fontSize = 13.sp, lineHeight = 22.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (abs(deltaMs) >= 1000L) {
                FilewayIcon(R.drawable.ic_fast, null, Modifier.size(16.dp).rotate(if (!forward) 180f else 0f),
                    tint = deltaColor)
            }
            Text(deltaLabel, color = deltaColor, fontSize = 12.5f.sp, lineHeight = 17.sp,
                fontWeight = FontWeight.Medium, maxLines = 1)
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
