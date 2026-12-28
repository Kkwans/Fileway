package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.data.ReducedMotionPreference
import kotlinx.coroutines.delay

/**
 * Prevents 1–2 frame loading flashes on fast operations.
 * - Delays showing until [active] persists for [showDelayMs].
 * - Once shown, stays visible for at least [minShowMs] so transitions read smoothly.
 */
@Composable
internal fun rememberAntiFlashVisible(
    active: Boolean,
    showDelayMs: Long = 180L,
    minShowMs: Long = 380L,
): Boolean {
    var visible by remember { mutableStateOf(false) }
    var shownAtMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(active, showDelayMs, minShowMs) {
        if (active) {
            if (!visible) {
                if (showDelayMs > 0L) delay(showDelayMs)
                shownAtMs = System.currentTimeMillis()
                visible = true
            }
        } else if (visible) {
            val elapsed = (System.currentTimeMillis() - shownAtMs).coerceAtLeast(0L)
            val remaining = (minShowMs - elapsed).coerceAtLeast(0L)
            if (remaining > 0L) delay(remaining)
            visible = false
            shownAtMs = 0L
        }
    }
    return visible
}

/**
 * Unified calm, luminous diagonal skeleton sweep calibrated separately for light
 * and dark themes. Falls back to a quiet static tonal fill when reduced motion is enabled.
 */
@Composable
internal fun rememberFilewayShimmerBrush(darkOverride: Boolean? = null): Brush {
    val context = LocalContext.current
    val reducedMotion by remember(context) { ReducedMotionPreference.observe(context) }.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val isDark = darkOverride ?: (colors.background.luminance() < 0.45f)
    val base = if (isDark) {
        colors.surfaceContainerHighest.copy(alpha = 0.56f)
    } else {
        colors.surfaceContainerHighest.copy(alpha = 0.78f)
    }
    val highlight = if (isDark) {
        Color.White.copy(alpha = 0.11f)
    } else {
        colors.surfaceContainerLowest.copy(alpha = 0.96f)
    }
    if (reducedMotion) {
        return remember(base) { SolidColor(base) }
    }
    val transition = rememberInfiniteTransition(label = "filewaySkeletonSweep")
    val progress by transition.animateFloat(
        initialValue = -0.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "filewaySkeletonOffset",
    )
    val startX = progress * 900f
    return Brush.linearGradient(
        colorStops = arrayOf(
            0.0f to base,
            0.28f to base,
            0.5f to highlight,
            0.72f to base,
            1.0f to base,
        ),
        start = Offset(startX - 280f, startX * 0.12f - 120f),
        end = Offset(startX + 280f, startX * 0.12f + 160f),
    )
}

@Composable
internal fun FilewaySkeletonBox(
    modifier: Modifier,
    shape: Shape = RoundedCornerShape(8.dp),
    darkOverride: Boolean? = null,
) {
    val brush = rememberFilewayShimmerBrush(darkOverride = darkOverride)
    Box(modifier = modifier.clip(shape).background(brush))
}

@Composable
internal fun FilewaySkeletonCrossfade(
    loading: Boolean,
    modifier: Modifier = Modifier,
    showDelayMs: Long = 160L,
    minShowMs: Long = 360L,
    durationMs: Int = 240,
    skeleton: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val showSkeleton = rememberAntiFlashVisible(
        active = loading,
        showDelayMs = showDelayMs,
        minShowMs = minShowMs,
    )
    Crossfade(
        targetState = showSkeleton,
        animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing),
        modifier = modifier,
        label = "filewaySkeletonCrossfade",
    ) { isSkeleton ->
        if (isSkeleton) skeleton() else content()
    }
}

@Composable
internal fun FileListSkeleton(
    modifier: Modifier = Modifier,
    count: Int = 8,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    rowGap: Dp = 10.dp,
) {
    val brush = rememberFilewayShimmerBrush()
    Column(
        modifier = modifier.fillMaxWidth().padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(rowGap),
    ) {
        repeat(count) { idx ->
            val titleFraction = when (idx % 3) {
                0 -> 0.62f
                1 -> 0.48f
                else -> 0.72f
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(56.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(brush),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        Modifier.fillMaxWidth(titleFraction)
                            .height(14.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(brush),
                    )
                    Box(
                        Modifier.fillMaxWidth(0.32f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(brush),
                    )
                }
            }
        }
    }
}

@Composable
internal fun FileGridSkeleton(
    modifier: Modifier = Modifier,
    columns: Int = 2,
    rows: Int = 3,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
) {
    val brush = rememberFilewayShimmerBrush()
    Column(
        modifier = modifier.fillMaxWidth().padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                repeat(columns) {
                    Column(
                        modifier = Modifier.weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(0.62f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(brush),
                        )
                        Box(
                            Modifier.fillMaxWidth(0.72f)
                                .height(13.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(brush),
                        )
                        Box(
                            Modifier.fillMaxWidth(0.45f)
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(brush),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReleaseNotesSkeleton(modifier: Modifier = Modifier) {
    val brush = rememberFilewayShimmerBrush()
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.width(120.dp).height(15.dp).clip(RoundedCornerShape(6.dp)).background(brush))
        Spacer(Modifier.height(2.dp))
        listOf(0.92f, 0.84f, 0.76f, 0.62f).forEach { fraction ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(5.dp).clip(RoundedCornerShape(999.dp)).background(brush))
                Box(
                    Modifier.fillMaxWidth(fraction)
                        .height(12.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(brush),
                )
            }
        }
    }
}
