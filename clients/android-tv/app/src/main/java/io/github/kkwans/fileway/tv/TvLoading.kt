package io.github.kkwans.fileway.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos

internal enum class TvSkeleton { HOME, LIBRARY, DETAIL, EPISODES, FILES, PHOTOS, FAVORITES, HISTORY, SEARCH }

/** The last frame of an iteration may be one Float below 1. Avoid inverting a cubic there. */
internal fun tvSweepPosition(fraction: Float): Float {
    val x = fraction.coerceIn(0f, 1f)
    val near = if (x <= .5f) x else 1f - x
    val eased = near * near * (3f - 2f * near)
    return if (x <= .5f) eased else 1f - eased
}

/** The shell owns the header and focus. SEARCH receives only the result viewport. */
@Composable
internal fun TvLoadingSkeleton(layout: TvSkeleton, modifier: Modifier = Modifier) {
    val safe = LocalTvLayout.current
    val motion = LocalTvMotion.current
    val search = layout == TvSkeleton.SEARCH
    val dark = LocalTvRibbonDark.current || layout in setOf(
        TvSkeleton.HOME, TvSkeleton.LIBRARY, TvSkeleton.DETAIL, TvSkeleton.EPISODES,
    )
    val duration = if (motion.lite) 0 else motion.duration(if (search) 1450 else 2150)
    val time = remember(layout, duration) { Animatable(0f) }
    LaunchedEffect(time) {
        if (duration == 0) return@LaunchedEffect
        delay(300)
        // Two passes, then leave a static placeholder even on a stalled request.
        time.animateTo(2f, tween(duration * 2, easing = LinearEasing))
    }
    val inset = if (search) Modifier else Modifier.padding(
        start = safe.horizontal, end = safe.horizontal, top = safe.contentTop - 16.dp, bottom = safe.vertical,
    )
    Spacer(modifier.fillMaxSize().then(inset).drawWithCache {
        val copy = Path()
        val tiles = Path()
        val art = Path()
        val sx = size.width / 864f
        val sy = if (search) sx else size.height / 435f
        val origin = if (search) 0f else 78f
        fun block(x: Float, y: Float, w: Float, h: Float, radius: Float = 6f, tile: Boolean = false) {
            val top = (y - origin) * sy
            if (top >= size.height || top + h * sy <= 0f) return
            val rect = RoundRect(x * sx, top, (x + w) * sx, top + h * sy,
                CornerRadius(radius * minOf(sx, sy)))
            if (tile) tiles.addRoundRect(rect) else copy.addRoundRect(rect)
            if (tile && h > 50f) art.addRoundRect(rect)
        }
        fun picture(x: Float, y: Float, w: Float, h: Float) = block(x, y, w, h, 11f, true)
        fun actions(x: Float, y: Float, vararg widths: Int) {
            var left = x
            for (w in widths) {
                block(left, y, w.toFloat(), 42f, 21f, true)
                left += w + 9f
            }
        }
        fun cards(x: Float, y: Float, width: Float, count: Int, gap: Float, ratio: Float,
                  caption: Boolean = true, subtitle: Boolean = false) {
            val w = (width - gap * (count - 1)) / count
            val h = w / ratio
            val lengths = floatArrayOf(.42f, .31f, .47f, .36f)
            repeat(count) { i ->
                val left = x + (w + gap) * i
                picture(left, y, w, h)
                if (caption) block(left, y + h + 11f, w * lengths[i % 4] * (if (subtitle) 1.45f else 1f), 11f)
                if (subtitle) block(left, y + h + 34f, w * .4f, 9f)
            }
        }
        // Reference coordinates inside the calibrated content bounds, in a 960 x 540 viewport.
        when (layout) {
            TvSkeleton.HOME -> {
                block(0f, 115f, 182.5f, 11.5f)
                block(0f, 148f, 213.5f, 47f)
                block(0f, 225f, 293f, 12.5f)
                actions(0f, 261f, 138, 118, 42)
                cards(0f, 371f, 864f, 4, 15f, 16f / 9)
            }
            TvSkeleton.LIBRARY -> {
                block(0f, 89f, 155f, 36f)
                block(0f, 147f, 245f, 12f)
                block(0f, 176f, 280f, 11f)
                cards(0f, 254f, 864f, 6, 16f, 2f / 3, subtitle = true)
            }
            TvSkeleton.DETAIL -> {
                block(0f, 78f, 199f, 45f)
                block(0f, 138f, 130f, 8.5f)
                block(0f, 162f, 279f, 11.5f)
                block(0f, 187f, 242.5f, 17.5f)
                block(0f, 221f, 358f, 11.5f)
                block(0f, 246f, 244f, 11.5f)
                actions(0f, 277f, 192, 109, 42, 42)
                block(0f, 329f, 151f, 35f, 18f, true)
                block(687f, 341f, 148f, 11f)
                cards(0f, 372f, 864f, 4, 15f, 16f / 9)
            }
            TvSkeleton.EPISODES -> {
                block(0f, 389f, 260f, 32.5f)
                block(0f, 454f, 340f, 14f)
                block(508f, 100f, 151f, 35f, 18f, true)
                repeat(4) { i ->
                    val y = 153f + i * 89f
                    picture(513f, y, 123f, 69f)
                    block(647f, y + 29f, floatArrayOf(72f, 109f, 92f, 72f)[i], 11f)
                }
            }
            TvSkeleton.FILES -> {
                val names = floatArrayOf(.23f, .32f, .18f, .49f, .41f, .38f, .27f)
                repeat(7) { i ->
                    val y = 198f + i * 44f
                    block(19f, y, 22f, 22f, 6f, true)
                    block(54f, y + 5f, 535f * names[i], 11f)
                    block(399f, y + 6f, 36f, 10f)
                    block(463f, y + 6f, 67.5f, 10f)
                }
                picture(570f, 148f, 294f, 158f)
                block(586f, 322f, 176f, 10.5f)
                block(586f, 347f, 243f, 9.5f)
                block(586f, 365f, 160f, 9.5f)
                actions(586f, 398f, 116, 42)
            }
            TvSkeleton.PHOTOS -> {
                picture(9f, 156f, 446f, 289f)
                block(16f, 459f, 107f, 14.5f)
                block(16f, 485f, 264f, 10.5f)
                repeat(4) { cards(487f, 147f + 87f * it, 377f, 3, 12f, 1.56f, caption = false) }
            }
            TvSkeleton.FAVORITES -> {
                picture(0f, 147f, 354f, 190f)
                block(16f, 352f, 178f, 11.5f)
                block(16f, 394f, 291f, 11f)
                actions(16f, 432f, 116, 42)
                cards(377f, 155f, 487f, 3, 16f, 2f / 3)
            }
            TvSkeleton.HISTORY -> repeat(2) { cards(0f, 155f + 159f * it, 864f, 4, 15f, 16f / 9) }
            TvSkeleton.SEARCH -> repeat(2) { cards(0f, 120f * it, 864f, 6, 13f, 16f / 9, caption = false) }
        }
        val vein = if (dark) Color(0xFFE5F9F3).copy(alpha = .145f) else Color(0xFF123A3D).copy(alpha = .15f)
        val ghost = if (dark) Color(0xFFCFEDE6).copy(alpha = .115f) else Color(0xFF173F44).copy(alpha = .125f)
        val fill = Brush.linearGradient(listOf(vein, ghost))
        val peak = if (dark) Color(0xFFDCFFF4) else TvRibbonColors.lightAccent
        val ray = Brush.linearGradient(listOf(peak.copy(alpha = 0f), peak.copy(alpha = .085f), peak.copy(alpha = 0f)),
            Offset(100f * sx, 0f), Offset(425f * sx, 68f * sx))
        onDrawBehind {
            val t = time.value
            val active = t > 0f && t < 2f
            val phase = t * (if (search) 1f else 2150f / 1650f)
            val strength = if (active) .235f * (1f - cos(phase * 2f * PI).toFloat()) *
                ((2f - t) * 4f).coerceAtMost(1f) else 0f
            clipRect {
                drawPath(copy, vein, alpha = 1f - strength)
                drawPath(tiles, fill, alpha = 1f - strength)
                if (active && !search) clipPath(art) {
                    translate((-455f + 1500f * tvSweepPosition(t % 1f)) * sx) {
                        drawRect(ray, size = androidx.compose.ui.geometry.Size(455f * sx, size.height))
                    }
                }
            }
        }
    })
}
