package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import io.github.kkwans.nasfilebrowser.data.AppSkin
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMotion
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import io.github.kkwans.nasfilebrowser.ui.designsystem.colors

/** Root-level HazeState provided by the active window shell for in-window glass overlays. */
internal val LocalFilewayHazeState = staticCompositionLocalOf<HazeState?> { null }

/** Acrylic-style material roles, shared by native windows, Haze overlays, and the Compose drawer. */
@Composable internal fun filewayGlassBorder(inner: Boolean = false): BorderStroke {
    val light = FilewayTheme.colors.surface.luminance() > .5f
    val color = if (light) {
        Color(0xFF8292A6).copy(alpha = if (inner) .16f else .22f)
    } else {
        Color.White.copy(alpha = if (inner) .09f else .13f)
    }
    return BorderStroke(0.5.dp, color)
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

/** Preserve the original acrylic on blue and on dedicated image, audio and player palettes. */
@Composable internal fun filewayGlassBase(light: Boolean, original: Color): Color {
    val skin = FilewayTheme.skin
    val colors = FilewayTheme.colors
    return if (skin != AppSkin.BLUE && colors === skin.colors(dark = !light)) colors.surface else original
}

@Composable internal fun filewayDrawerGlassStyle(): HazeBlurStyle = filewayHazeStyle(drawer = true)

/** High-craft in-window Haze style for dialogs and menus when LocalFilewayHazeState is available. */
@Composable internal fun filewayOverlayGlassStyle(): HazeBlurStyle = filewayHazeStyle(drawer = false)

@Composable private fun filewayHazeStyle(drawer: Boolean): HazeBlurStyle {
    val light = FilewayTheme.colors.surface.luminance() > .5f
    val tint = filewayGlassBase(light, when {
        light -> Color(0xFFF6F9FF)
        drawer -> Color(0xFF161A22)
        else -> Color(0xFF161B24)
    }).copy(alpha = if (light) .78f else if (drawer) .76f else .74f)
    val fallback = filewayGlassBase(light, if (light) Color(0xFFFAFCFF) else Color(0xFF161A22))
        .copy(alpha = if (light) .92f else .88f)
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

/** Flat frosted acrylic capsule button for player acrylic panels. */
@Composable internal fun PlayerGlassCapsuleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(999.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.98f else 1f,
        animationSpec = tween(FilewayMotion.press),
        label = "capsuleScale",
    )
    val fillColor = Color.White.copy(alpha = if (pressed && enabled) 0.13f else 0.065f)
    val borderColor = Color.White.copy(alpha = if (pressed && enabled) 0.22f else 0.12f)
    val contentColor = Color.White.copy(alpha = if (enabled) 0.94f else 0.38f)
    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .background(fillColor, shape)
            .border(BorderStroke(0.5.dp, borderColor), shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .alpha(if (enabled) 1f else 0.55f)
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                content()
            }
        }
    }
}

/** Matching circular flat frosted acrylic icon button for player acrylic panels. */
@Composable internal fun PlayerGlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.95f else 1f,
        animationSpec = tween(FilewayMotion.press),
        label = "glassIconScale",
    )
    val fillColor = Color.White.copy(alpha = if (pressed && enabled) 0.13f else 0.065f)
    val borderColor = Color.White.copy(alpha = if (pressed && enabled) 0.22f else 0.12f)
    Box(
        modifier = modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(fillColor, CircleShape)
            .border(BorderStroke(0.5.dp, borderColor), CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .alpha(if (enabled) 1f else 0.55f),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White.copy(alpha = if (enabled) 0.94f else 0.38f)) {
            content()
        }
    }
}
