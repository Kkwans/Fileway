package io.github.kkwans.fileway.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.kkwans.fileway.design.R as Art
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class TvSeekCue(val origin: Long, val target: Long, val waiting: Boolean = false) {
    fun fraction(duration: Long): Float =
        if (duration <= 0L) 0f else (target.toDouble() / duration).coerceIn(0.0, 1.0).toFloat()
    fun percent(duration: Long): String {
        if (duration <= 0L) return ""
        val tenths = (fraction(duration) * 1000).roundToInt()
            .coerceAtMost(if (target < duration) 999 else 1000)
        return if (tenths % 10 == 0) "${tenths / 10}%" else "${tenths / 10}.${tenths % 10}%"
    }
    val delta get() = abs(target - origin)
    val jump: String get() = when {
        delta < 1_000 -> "定位"
        delta < 60_000 -> "${delta / 1000} 秒"
        else -> tvHudTime(delta)
    }
    val direction get() = when {
        target > origin -> "快进"
        target < origin -> "快退"
        else -> "定位"
    }
}

internal data class TvSeekAccumulator(
    val originMs: Long? = null,
    val pendingTargetMs: Long? = null,
    val cue: TvSeekCue? = null,
) {
    fun step(deltaMs: Long, livePositionMs: Long, durationMs: Long): TvSeekAccumulator {
        val origin = originMs ?: livePositionMs
        val base = pendingTargetMs ?: cue?.target ?: livePositionMs
        val clamped = (base + deltaMs).coerceIn(0L, durationMs.coerceAtLeast(0L))
        return TvSeekAccumulator(origin, clamped, TvSeekCue(origin, clamped))
    }

    fun jumpTo(targetMs: Long, livePositionMs: Long, durationMs: Long): TvSeekAccumulator {
        val clamped = targetMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
        return TvSeekAccumulator(livePositionMs, null, TvSeekCue(livePositionMs, clamped))
    }

    fun committed(): TvSeekAccumulator = copy(pendingTargetMs = null)

    fun cleared(): TvSeekAccumulator = TvSeekAccumulator()
}

internal fun tvSeekHintLeft(railPx: Int, hintPx: Int, fraction: Float): Int =
    (railPx * fraction.coerceIn(0f, 1f) - hintPx / 2f).roundToInt().coerceIn(0, (railPx - hintPx).coerceAtLeast(0))

/** Only the small inner arc changes while waiting. Its angle never purports
 * to report how much decoding the platform has completed. */
@Composable
internal fun TvWaitArc(modifier: Modifier, tint: Color = TvPlayerDesign.accent) {
    val motion = LocalTvMotion.current
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(motion, resumed) {
        if (!resumed || motion.reduced) return@LaunchedEffect
        val interval = if (motion.lite) 83L else 33L
        val period = motion.duration(1100).coerceAtLeast(700)
        while (true) {
            phase.floatValue = (android.os.SystemClock.uptimeMillis() % period) * 360f / period
            delay(interval)
        }
    }
    Canvas(modifier) {
        val width = size.minDimension * .12f
        val inset = Offset(width / 2f, width / 2f)
        val ring = Size(size.width - width, size.height - width)
        val stroke = Stroke(width, cap = StrokeCap.Round)
        drawArc(tint.copy(alpha = .25f), 0f, 360f, false, inset, ring, style = stroke)
        drawArc(tint, phase.floatValue - 90f, 105f, false, inset, ring, style = stroke)
    }
}

@Composable
private fun TvSeekPill(cue: TvSeekCue, duration: Long, compact: Boolean, modifier: Modifier = Modifier) {
    val motion = LocalTvMotion.current
    val enter = remember { Animatable(if (motion.reduced) 1f else 0f) }
    LaunchedEffect(motion) { enter.animateTo(1f, tween(motion.duration(115), easing = TvRibbonEasing)) }
    val surface = if (compact) TvRibbonColors.paper else Color(0xF109171B)
    val ink = if (compact) TvRibbonColors.ink else TvPlayerDesign.text
    val accent = if (compact) LocalTvPalette.current.accent else TvPlayerDesign.accent
    val time = tvHudTime(cue.target)
    val percent = cue.percent(duration)
    val label = if (cue.delta < 1_000) "定位" else "${cue.direction} ${cue.jump}"
    val glyph = if (cue.target < cue.origin) Art.drawable.fileway_ic_fast_rewind else Art.drawable.fileway_ic_fast_forward
    Row(modifier.graphicsLayer {
        alpha = enter.value
        if (!motion.lite) translationY = (1f - enter.value) * 4.dp.toPx()
    }.background(surface, CircleShape)
        .border(1.dp, if (compact) Color(0x22101D20) else Color.White.copy(.19f), CircleShape)
        .clearAndSetSemantics {
            contentDescription = listOfNotNull(label, time, percent.takeIf { it.isNotBlank() }?.let { "全片 $it" },
                "正在跳转".takeIf { cue.waiting }).joinToString("，")
            liveRegion = LiveRegionMode.Polite
        }
        .padding(horizontal = if (compact) 14.dp else 22.dp, vertical = if (compact) 6.dp else 13.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 9.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val iconSize = if (compact) 18.dp else 24.dp
        if (cue.waiting) TvWaitArc(Modifier.size(iconSize), accent)
        else if (cue.delta >= 1_000) Icon(painterResource(glyph), null, Modifier.size(iconSize), tint = accent)
        if (!compact || cue.delta >= 1_000) {
            val signedDelta = (if (cue.target < cue.origin) "−" else "+") + cue.jump
            Text(if (compact) signedDelta else label, color = accent, maxLines = 1,
                style = tvTextStyle(if (compact) 14 else 17, if (compact) 20 else 24, FontWeight.Medium))
            Box(Modifier.width(1.dp).height(if (compact) 13.dp else 18.dp).background(ink.copy(alpha = .23f)))
        }
        Text(time, color = ink, style = tvTextStyle(if (compact) 17 else 22, if (compact) 22 else 30, FontWeight.Medium), maxLines = 1)
        if (percent.isNotEmpty()) Text(percent, color = accent, maxLines = 1,
            style = tvTextStyle(if (compact) 14 else 17, if (compact) 20 else 24, FontWeight.Medium))
    }
}

@Composable
internal fun TvSeekOverlay(cue: TvSeekCue, duration: Long, modifier: Modifier) {
    TvSeekPill(cue, duration, compact = false, modifier = modifier)
}

/** The track owns the coordinate system. Keep the bubble inside both rail
 * edges even for a long runtime, without moving the elapsed/total slots. */
@Composable
internal fun TvSeekHint(cue: TvSeekCue, duration: Long, modifier: Modifier) {
    Layout(content = { TvSeekPill(cue, duration, compact = true) }, modifier = modifier) { children, constraints ->
        val text = children.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val x = tvSeekHintLeft(constraints.maxWidth, text.width, cue.fraction(duration))
            text.place(x, constraints.maxHeight / 2 - text.height - 16.dp.roundToPx())
        }
    }
}
