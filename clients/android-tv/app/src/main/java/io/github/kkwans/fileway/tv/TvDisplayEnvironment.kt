package io.github.kkwans.fileway.tv

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Root-window coordinates. Do not apply them again inside a padded body. */
internal data class TvLayout(
    val width: Dp,
    val height: Dp,
    val safePercent: Int,
) {
    private val fraction = safePercent.coerceIn(0, 8) / 100f
    val overscanX = width * fraction
    val overscanY = height * fraction
    val horizontal = maxOf(25.dp, overscanX)
    val vertical = maxOf(16.dp, overscanY)
    val contentTop = vertical + 67.dp
    val playerHorizontal = maxOf(35.dp, horizontal)
    val playerVertical = maxOf(28.dp, vertical)
    val contentWidth = (width - horizontal * 2).coerceAtLeast(1.dp)
}

internal val LocalTvLayout = staticCompositionLocalOf { TvLayout(960.dp, 540.dp, 5) }
internal val LocalTvDisplay = staticCompositionLocalOf { TvDisplayPreferences() }

/** Single activity-wide provider. The platform render surface retains its physical density. */
@Composable
internal fun TvDisplayEnvironment(
    display: TvDisplayPreferences,
    safePercent: Int,
    playing: Boolean,
    content: @Composable () -> Unit,
) {
    val platform = LocalDensity.current
    val density = remember(platform, display.fontPercent) {
        if (display.fontPercent == 100) platform
        else Density(platform.density, platform.fontScale * display.fontPercent / 100f)
    }
    val motion = rememberTvMotion(display, playing)
    val currentMotion = rememberUpdatedState(motion)
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) motion.onInteraction()
                false
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.any { it.pressed && !it.previousPressed }) {
                            currentMotion.value.onInteraction()
                        }
                    }
                }
            },
    ) {
        val layout = remember(maxWidth, maxHeight, safePercent) { TvLayout(maxWidth, maxHeight, safePercent) }
        CompositionLocalProvider(
            LocalDensity provides density,
            LocalTvLayout provides layout,
            LocalTvDisplay provides display,
            LocalTvMotion provides motion,
            content = content,
        )
    }
}
