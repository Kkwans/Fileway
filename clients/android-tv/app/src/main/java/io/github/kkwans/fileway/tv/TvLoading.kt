package io.github.kkwans.fileway.tv

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.kkwans.fileway.tv.medialibrary.CinemaHomeLayout
import io.github.kkwans.fileway.tv.medialibrary.TvFavoriteGrid
import io.github.kkwans.fileway.tv.medialibrary.cinemaHomeLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.roundToInt

// One set of design-space coordinates for the static title and its moving light.
internal enum class TvSkeleton(val title: Rect? = null) {
    HOME,
    LIBRARY(Rect(Offset(0f, 89f), Size(155f, 36f))),
    DETAIL(Rect(Offset(0f, 146f), Size(220f, 44f))),
    EPISODES, FILES, PHOTOS, FAVORITES, MEDIA_FAVORITES, HISTORY, SEARCH,
}

private const val CONTENT_WIDTH = 864f
private const val CONTENT_HEIGHT = 435f
private const val CONTENT_TOP = 78f

/** The last frame of an iteration may be one Float below 1. Avoid inverting a cubic there. */
internal fun tvSweepPosition(fraction: Float): Float {
    val x = fraction.coerceIn(0f, 1f)
    val near = if (x <= .5f) x else 1f - x
    val eased = near * near * (3f - 2f * near)
    return if (x <= .5f) eased else 1f - eased
}

internal fun tvLoadingFrameMillis(motion: TvMotionPolicy, visible: Boolean): Long = when {
    !visible || motion.reduced -> 0L
    motion.lite -> 64L
    else -> 40L
}

/** Elapsed time keeps a busy device in phase without trying to replay missed frames. */
internal fun tvLoadingPhase(elapsedMillis: Long, periodMillis: Int): Float =
    if (periodMillis <= 0) 0f else (elapsedMillis % periodMillis) / periodMillis.toFloat()

/** The app's motion policy also disables animation outside the resumed lifecycle. */
@Composable
internal fun rememberTvLoadingPhase(visible: Boolean, periodMillis: Int): FloatState {
    val motion = LocalTvMotion.current
    val active = visible && LocalTvInteractive.current && LocalWindowInfo.current.isWindowFocused
    val frame = tvLoadingFrameMillis(motion, active)
    val period = motion.duration(periodMillis)
    val phase = remember { mutableFloatStateOf(0f) }
    if (frame > 0L && period > 0) LaunchedEffect(frame, period) {
        val start = SystemClock.uptimeMillis()
        while (isActive) {
            delay(frame)
            phase.floatValue = tvLoadingPhase(SystemClock.uptimeMillis() - start, period)
        }
    }
    return phase
}

// The three fixed segments share one highlight, including across the loop boundary.
internal fun tvLoadingHighlight(phase: Float, index: Int): Float {
    val distance = abs(phase * 3f - index)
    return tvSweepPosition(1f - minOf(distance, 3f - distance))
}

/** A separate draw layer keeps the three changing marks out of the static skeleton. */
@Composable
private fun TvLoadingPulse(color: Color, phase: FloatState, compact: Boolean = false) {
    val w = if (compact) 26.dp else 44.dp
    val h = if (compact) 5.dp else 5.dp
    Spacer(Modifier.size(w, h)
        .graphicsLayer().drawBehind {
            val t = phase.floatValue
            val dot = size.height
            val step = (size.width - dot) / 2f
            val radius = CornerRadius(dot / 2f)
            repeat(3) { i ->
                val light = tvLoadingHighlight(t, i)
                val sizeNow = dot * (.62f + .38f * light)
                val x = i * step + (dot - sizeNow) / 2f
                val y = (size.height - sizeNow) / 2f
                drawRoundRect(color, Offset(x, y), Size(sizeNow, sizeNow), radius, alpha = .28f + .72f * light)
            }
        })
}

/** Clip and translate a recorded gradient only within the title, never over the poster grid. */
@Composable
private fun TvTitleLight(title: Rect, phase: FloatState, measuredTop: Float?) {
    Spacer(Modifier.layout { measurable, constraints ->
        val sx = if (measuredTop != null) density else constraints.maxWidth / CONTENT_WIDTH
        val sy = if (measuredTop != null) density else constraints.maxHeight / CONTENT_HEIGHT
        val light = measurable.measure(Constraints.fixed(
            (title.width * sx).roundToInt(), (title.height * sy).roundToInt(),
        ))
        layout(constraints.maxWidth, constraints.maxHeight) {
            light.place((title.left * sx).roundToInt(), ((title.top - (measuredTop ?: CONTENT_TOP)) * sy).roundToInt())
        }
    }.graphicsLayer {
        clip = true
        shape = RoundedCornerShape(6f * minOf(size.width / title.width, size.height / title.height))
    }.graphicsLayer {
        translationX = (2f * phase.floatValue - 1f) * size.width
    }.drawWithCache {
        val mint = TvRibbonColors.accent
        val clear = mint.copy(alpha = 0f)
        val light = Brush.horizontalGradient(listOf(clear, mint.copy(alpha = .29f), clear))
        onDrawBehind { drawRect(light) }
    })
}

/** Call inside the owning request's delayed busy branch. No focus or input target. */
@Composable
internal fun TvLoadingLabel(message: String, modifier: Modifier = Modifier, inline: Boolean = false) {
    var visible by remember { mutableStateOf(false) }
    TvLoadingLabel(message, modifier.onVisibilityChanged { visible = it }, LocalTvRibbonDark.current,
        rememberTvLoadingPhase(visible, 1500), inline)
}

@Composable
private fun TvLoadingLabel(
    message: String, modifier: Modifier, dark: Boolean, phase: FloatState, inline: Boolean = false,
) {
    val palette = if (dark) TvRibbonColors.dark else TvRibbonColors.light
    val reduced = LocalTvMotion.current.reduced
    Row(
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (inline) 7.dp else 9.dp),
    ) {
        if (!reduced) TvLoadingPulse(palette.accent, phase, compact = true)
        Text(
            message,
            style = tvTextStyle(if (inline) 13f else 13.5f, if (inline) 18f else 19f),
            color = palette.text.copy(alpha = if (inline) .82f else .90f),
            maxLines = 1,
            textAlign = TextAlign.Start,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The shell owns the header and focus. SEARCH receives only the result viewport. */
@Composable
internal fun TvLoadingSkeleton(layout: TvSkeleton, modifier: Modifier = Modifier, message: String = "正在加载") {
    val safe = LocalTvLayout.current
    val search = layout == TvSkeleton.SEARCH
    val circleAvatar = LocalTvDisplay.current.castAvatarCircle
    val scale = LocalDensity.current.fontScale
    // These pages use the live grid metrics in dp. Scaling a 16:9 reference independently on
    // the two axes would produce a different poster ratio and a visible jump on first load.
    val measuredTop = (safe.contentTop - 16.dp).value.takeIf {
        layout == TvSkeleton.HOME || layout == TvSkeleton.MEDIA_FAVORITES
    }
    val home = if (layout == TvSkeleton.HOME) cinemaHomeLayout(safe, scale) else null
    val homePosters = home?.let { safe.height - safe.vertical - 8.dp - 22.dp * scale - it.posterWidth * 1.5f }
    val heading = homePosters?.let { it - CinemaHomeLayout.headingGap - 27.dp * scale }
    val actionsTop = if (heading != null && home != null) heading - home.shelfGap - 48.dp else null
    val title = if (actionsTop != null && home != null) {
        val bottom = actionsTop - home.actionGap - (if (home.showPlot) 4.dp + 24.dp * scale else 0.dp)
        val height = minOf(47.dp, home.titleHeight * .7f)
        Rect(Offset(0f, (bottom - (home.titleHeight + height) / 2).value),
            Size(minOf(safe.contentWidth.value * .45f, 213.5f), height.value))
    } else layout.title
    val cinema = when (layout) {
        TvSkeleton.HOME, TvSkeleton.LIBRARY, TvSkeleton.DETAIL, TvSkeleton.EPISODES -> true
        else -> false
    }
    val dark = cinema || LocalTvRibbonDark.current
    val backdrop = if (cinema) Modifier.tvRibbonBackdrop(true) else Modifier
    val inset = if (search) Modifier else Modifier.padding(
        start = safe.horizontal, end = safe.horizontal, top = safe.contentTop - 16.dp, bottom = safe.vertical,
    )
    var visible by remember { mutableStateOf(false) }
    val reduced = LocalTvMotion.current.reduced
    val shimmerPhase = rememberTvLoadingPhase(visible && !reduced, 1800)
    Box(modifier.fillMaxSize().then(backdrop).then(inset).onVisibilityChanged { visible = it }.drawWithCache {
        val copy = Path()
        val tiles = Path()
        val sx = if (measuredTop != null) density else size.width / CONTENT_WIDTH
        val sy = if (search || measuredTop != null) sx else size.height / CONTENT_HEIGHT
        // The status overlays results, so only reserve the live grid's content padding.
        val gridInset = if (search) 4.dp.toPx() else 0f
        val origin = measuredTop ?: if (search) 0f else CONTENT_TOP
        fun block(x: Float, y: Float, w: Float, h: Float, radius: Float = 6f, tile: Boolean = false) {
            val top = gridInset + (y - origin) * sy
            if (top >= size.height || top + h * sy <= 0f) return
            val rect = RoundRect(x * sx, top, (x + w) * sx, top + h * sy,
                CornerRadius(radius * minOf(sx, sy)))
            if (tile) tiles.addRoundRect(rect) else copy.addRoundRect(rect)
        }
        fun picture(x: Float, y: Float, w: Float, h: Float) = block(x, y, w, h, 11f, true)
        fun actions(x: Float, y: Float, vararg widths: Int) {
            var left = x
            for (w in widths) {
                block(left, y, w.toFloat(), 42f, 10f, true)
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
        title?.let { block(it.left, it.top, it.width, it.height) }
        when (layout) {
            TvSkeleton.HOME -> if (home != null && actionsTop != null && homePosters != null && heading != null) {
                val bottom = (actionsTop - home.actionGap).value
                if (home.showPlot) block(0f, bottom - 18f * scale, 293f, 12.5f)
                if (home.showMetadata) block(0f, bottom - home.titleHeight.value -
                    (if (home.showPlot) 4f + 24f * scale else 0f) - 16f * scale, 182.5f, 11.5f)
                actions(0f, actionsTop.value + 3f, 138, 118, 42)
                block(0f, heading.value + 1f * scale, 248f, 26f, 13f, true)
                block((safe.contentWidth.value - 100f).coerceAtLeast(260f), heading.value + 1f * scale, 100f, 26f, 13f, true)
                val width = home.posterWidth * home.columns + CinemaHomeLayout.posterGap * (home.columns - 1)
                cards(0f, homePosters.value, width.value, home.columns, CinemaHomeLayout.posterGap.value, 2f / 3f)
            }
            TvSkeleton.LIBRARY -> {
                block(0f, 147f, 245f, 12f)
                block(0f, 176f, 280f, 11f)
                cards(0f, 254f, 864f, 6, 16f, 2f / 3, subtitle = true)
            }
            TvSkeleton.DETAIL -> {
                block(0f, 198f, 148f, 12f)
                block(0f, 218f, 268f, 14f)
                block(0f, 241f, 74f, 22f, 6f, true)
                block(82f, 241f, 68f, 22f, 6f, true)
                block(158f, 241f, 52f, 22f, 6f, true)
                block(218f, 241f, 50f, 22f, 6f, true)
                actions(0f, 276f, 152, 102, 76, 94, 76)
                block(0f, 336f, 78f, 16f)
                block(788f, 337f, 76f, 14f)
                block(0f, 362f, 830f, 13f)
                block(0f, 384f, 670f, 13f)
                block(0f, 416f, 78f, 16f)
                block(788f, 417f, 76f, 14f)
                val avatarW = 84f
                val avatarGap = if (circleAvatar) 14f else 12f
                val avatarH = if (circleAvatar) avatarW else avatarW * (4f / 3f)
                val avatarRadius = if (circleAvatar) avatarW / 2f else 10f
                repeat(7) { i ->
                    val left = (avatarW + avatarGap) * i
                    block(left, 442f, avatarW, avatarH, avatarRadius, tile = true)
                    block(left, 442f + avatarH + 8f, avatarW * .7f, 10f)
                }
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
                    block(14f, y - 4f, 48f, 30f, 6f, true)
                    block(72f, y + 5f, 510f * names[i], 11f)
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
            TvSkeleton.MEDIA_FAVORITES -> {
                val columns = TvFavoriteGrid.columns(safe, scale)
                val poster = (safe.contentWidth - TvFavoriteGrid.gap * (columns - 1)) / columns
                val stride = poster * 1.5f + 9.dp + 42.dp * scale + TvFavoriteGrid.rowGap
                var top = safe.contentTop + TvFavoriteGrid.header + TvFavoriteGrid.spacing + TvFavoriteGrid.inset
                while (top < safe.height - safe.vertical) {
                    cards(0f, top.value, safe.contentWidth.value, columns, TvFavoriteGrid.gap.value,
                        2f / 3f, subtitle = true)
                    top += stride
                }
            }
            TvSkeleton.HISTORY -> repeat(2) { cards(0f, 155f + 159f * it, 864f, 4, 15f, 16f / 9) }
            TvSkeleton.SEARCH -> repeat(2) { cards(0f, 120f * it, 864f, 6, 13f, 16f / 9, caption = false) }
        }
        val shimmerMask = Path().apply {
            addPath(copy)
            addPath(tiles)
        }
        val vein = if (dark) Color(0xFFE5F9F3) else Color(0xFF123A3D)
        val ghost = if (dark) Color(0xFFCFEDE6) else Color(0xFF173F44)
        val fill = Brush.linearGradient(listOf(vein.copy(alpha = .18f), ghost.copy(alpha = .105f)))
        val shimmerTint = if (dark) Color(0xFFE8FBF5) else Color(0xFF174548)
        val shimmerAlpha = if (dark) .30f else .18f
        val edge = Stroke(.75.dp.toPx())
        onDrawBehind {
            clipRect {
                drawPath(copy, vein, alpha = .17f)
                drawPath(tiles, fill)
                drawPath(tiles, vein, alpha = .065f, style = edge)
                if (!reduced) {
                    val p = tvSweepPosition(shimmerPhase.floatValue)
                    val bandW = (size.width * 0.34f).coerceAtLeast(1f)
                    val slant = size.height * 0.32f
                    val startX = -bandW - slant + (size.width + bandW * 2f + slant) * p
                    val shimmerBrush = Brush.linearGradient(
                        colors = listOf(
                            shimmerTint.copy(alpha = 0f),
                            shimmerTint.copy(alpha = shimmerAlpha * 0.45f),
                            shimmerTint.copy(alpha = shimmerAlpha),
                            shimmerTint.copy(alpha = shimmerAlpha * 0.45f),
                            shimmerTint.copy(alpha = 0f),
                        ),
                        start = Offset(startX, 0f),
                        end = Offset(startX + bandW, slant),
                    )
                    clipPath(shimmerMask) {
                        drawRect(shimmerBrush)
                    }
                }
            }
        }
    }) {
        key(layout) {
            if (delayedBusy(true)) {
                val pillBg = if (dark) Color(0xA6081215) else Color(0xCCF2F7F6)
                val pillEdge = if (dark) Color.White.copy(alpha = .12f) else Color(0xFF13383B).copy(alpha = .14f)
                TvLoadingLabel(
                    message,
                    Modifier.align(Alignment.TopEnd)
                        .padding(top = 6.dp)
                        .background(pillBg, CircleShape)
                        .border(.75.dp, pillEdge, CircleShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    dark,
                    shimmerPhase,
                )
            }
        }
    }
}
