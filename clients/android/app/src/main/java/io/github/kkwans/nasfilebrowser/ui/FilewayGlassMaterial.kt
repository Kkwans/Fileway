package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme

/** Root-level HazeState provided by the active window shell for in-window glass overlays. */
internal val LocalFilewayHazeState = staticCompositionLocalOf<HazeState?> { null }

/** Acrylic-style material roles, shared by native windows, Haze overlays, and the Compose drawer. */
@Composable internal fun filewayGlassBorder(inner: Boolean = false): BorderStroke {
    val light = FilewayTheme.colors.surface.luminance() > .5f
    val colors = if (light) {
        listOf(
            Color.White.copy(alpha = if (inner) .42f else .82f),
            Color(0xFF8292A6).copy(alpha = if (inner) .12f else .24f),
        )
    } else {
        listOf(
            Color.White.copy(alpha = if (inner) .16f else .28f),
            Color.White.copy(alpha = if (inner) .04f else .07f),
        )
    }
    return BorderStroke(1.dp, Brush.verticalGradient(colors))
}

@Composable internal fun Modifier.filewayGlassFrame(shape: Shape = RoundedCornerShape(16.dp)): Modifier =
    border(filewayGlassBorder(), shape)

@Composable internal fun filewayGlassLayerColor(): Color =
    if (FilewayTheme.colors.surface.luminance() > .5f) Color.White.copy(alpha = .46f)
    else Color.White.copy(alpha = .065f)

/** A translucent secondary layer; it reuses the already blurred backdrop. */
@Composable internal fun FilewayGlassSection(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(modifier, color = filewayGlassLayerColor(), shape = RoundedCornerShape(12.dp),
        border = filewayGlassBorder(inner = true), tonalElevation = 0.dp, content = content)
}

@Composable internal fun filewayDrawerGlassStyle(): HazeBlurStyle {
    val light = FilewayTheme.colors.surface.luminance() > .5f
    val tint = if (light) Color(0xFFF6F9FF).copy(alpha = .78f) else Color(0xFF161A22).copy(alpha = .76f)
    val fallback = if (light) Color(0xFFFAFCFF).copy(alpha = .92f) else Color(0xFF161A22).copy(alpha = .88f)
    return HazeBlurStyle {
        blurRadius(34.dp)
        noiseFactor(.03f)
        backgroundColor(fallback)
        colorEffects(listOf(HazeColorEffect.tint(tint)))
        fallbackColorEffect(HazeColorEffect.tint(fallback))
    }
}

/** High-craft in-window Haze style for dialogs and menus when LocalFilewayHazeState is available. */
@Composable internal fun filewayOverlayGlassStyle(): HazeBlurStyle {
    val light = FilewayTheme.colors.surface.luminance() > .5f
    val tint = if (light) Color(0xFFF6F9FF).copy(alpha = .78f) else Color(0xFF161B24).copy(alpha = .74f)
    val fallback = if (light) Color(0xFFFAFCFF).copy(alpha = .92f) else Color(0xFF161A22).copy(alpha = .88f)
    return HazeBlurStyle {
        blurRadius(34.dp)
        noiseFactor(.03f)
        backgroundColor(fallback)
        colorEffects(listOf(HazeColorEffect.tint(tint)))
        fallbackColorEffect(HazeColorEffect.tint(fallback))
    }
}

@Composable internal fun filewayOverlayScrimColor(isDialog: Boolean): Color {
    val light = FilewayTheme.colors.surface.luminance() > .5f
    return if (isDialog) {
        Color.Black.copy(alpha = if (light) .28f else .40f)
    } else {
        Color.Black.copy(alpha = if (light) .04f else .10f)
    }
}
