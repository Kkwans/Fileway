package io.github.kkwans.fileway.tv

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.tv.material3.*
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaPalette

internal object TvRibbonColors {
    val ink = Color(0xFF0D1D1A)
    val paper = Color(0xFFF2FBF7)
    val accent = Color(0xFFCBF2DF)
    val background = Color(0xFF081114)
    val surface = Color(0xFF172428)
    val secondary = Color(0xFFCAD6D6)
    val text = Color(0xFFF7F9F8)
    val lightBackground = Color(0xFFECF3F2)
    val lightText = Color(0xFF102228)
    val lightSecondary = Color(0xFF405759)
    val lightAccent = Color(0xFF165D51)

    val dark = FilewayMediaPalette.dark.copy(
        canvas = background, surface = surface, raised = Color(0xFF26383B),
        text = text, secondary = secondary, focus = Color(0xFFE6FFF5),
        accent = accent, score = Color(0xFFFFDA94), selected = Color(0xFF304844),
        onAccent = ink, play = Color(0xFFEFF8F3), onPlay = Color(0xFF0E1816),
        scrim = Color(0xFF03090C),
    )
    val light = FilewayMediaPalette.light.copy(
        canvas = lightBackground, surface = Color.White, raised = Color(0xFFE1ECE9),
        text = lightText, secondary = lightSecondary, focus = Color(0xFF166452),
        accent = lightAccent, selected = Color(0xFFD0E8DF),
        play = Color(0xFF153739), onPlay = Color(0xFFF5FBFB),
    )
    val darkSurfaces = TvSurfaceRoles(Color(0xFF121F23).copy(alpha = .88f), dark.raised, secondary,
        Color.White.copy(alpha = .145f))
    val lightSurfaces = TvSurfaceRoles(Color.White.copy(alpha = .78f), light.raised, lightSecondary,
        Color(0xFF38515D).copy(alpha = .15f))
}

internal val LocalTvRibbonDark = staticCompositionLocalOf { true }
internal val TvRibbonEasing = CubicBezierEasing(.2f, .72f, .17f, 1f)

// This is a soft light field, with no text, contours or artwork. Rasterize it once
// at 384 × 216 (324 KiB) instead of recomputing three full-screen gradients for
// every frame of every focus transition. All destinations share the same pixels.
private val ribbonLightField by lazy {
    val bitmap = ImageBitmap(384, 216)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(384f, 216f)) {
        val sky = Brush.radialGradient(listOf(Color(0xFF2E5D63).copy(alpha = .66f), Color.Transparent),
            center = Offset(size.width * .73f, size.height * -.03f), radius = (size.width * .68f).coerceAtLeast(1f))
        val moss = Brush.radialGradient(listOf(Color(0xFF203632).copy(alpha = .56f), Color.Transparent),
            center = Offset(size.width * .15f, size.height * .6f), radius = (size.width * .55f).coerceAtLeast(1f))
        val shade = Brush.linearGradient(listOf(Color(0x66051114), Color.Transparent, Color(0x99061115)))
        drawRect(Color(0xFF081013))
        drawRect(sky)
        drawRect(moss)
        drawRect(shade)
    }
    bitmap
}

internal fun Modifier.tvRibbonBackdrop(dark: Boolean): Modifier =
    if (!dark) background(TvRibbonColors.lightBackground) else drawBehind {
        drawImage(ribbonLightField, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    }

/** The outer surface owns focus, semantics and touch. Only the visible pill moves. */
@Composable
internal fun TvRibbonAction(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    selected: Boolean = false, primary: Boolean = false, quiet: Boolean = false,
    iconLabel: String? = null, progress: Float? = null, content: @Composable RowScope.() -> Unit,
) {
    val active = enabled && LocalTvInteractive.current
    val dark = LocalTvRibbonDark.current
    val colors = if (dark) TvRibbonColors.dark else TvRibbonColors.light
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val motion = LocalTvMotion.current
    val scale = animateFloatAsState(
        if (active && pressed && motion.focusScale > 1f) .975f else 1f,
        tween(motion.duration(80), easing = TvRibbonEasing), label = "action-press",
    )
    val fill = when {
        !enabled -> if (quiet) Color.Transparent else colors.surface
        pressed -> if (dark) colors.accent else colors.selected
        focused -> if (dark) Color(0xFFF6FBFA) else colors.surface
        primary -> if (hovered && dark) Color.White else colors.play
        hovered -> colors.raised
        selected -> colors.selected
        quiet -> Color.Transparent
        else -> LocalTvSurfaces.current.chrome
    }
    val foreground = when {
        !enabled -> colors.secondary.copy(alpha = .65f)
        pressed || focused -> if (dark) Color(0xFF101D20) else colors.text
        primary -> colors.onPlay
        selected -> colors.accent
        else -> colors.text
    }
    val edge = when {
        focused && active -> colors.focus
        selected -> colors.accent.copy(alpha = .55f)
        quiet || primary -> Color.Transparent
        else -> LocalTvSurfaces.current.outline
    }
    Surface(
        onClick = onClick, enabled = active, interactionSource = interaction,
        modifier = modifier.then(if (iconLabel != null) Modifier.size(48.dp) else Modifier.heightIn(min = 48.dp))
            .tvTouch(onClick, active, interaction).hoverable(interaction, enabled = active)
            .focusProperties { canFocus = active }.semantics {
                role = Role.Button
                this.selected = selected
                if (iconLabel != null) contentDescription = iconLabel
            },
        shape = ClickableSurfaceDefaults.shape(RectangleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = foreground,
            focusedContainerColor = Color.Transparent, focusedContentColor = foreground,
            pressedContainerColor = Color.Transparent, pressedContentColor = foreground,
            disabledContainerColor = Color.Transparent, disabledContentColor = foreground,
        ),
    ) {
        val buttonShape = if (iconLabel != null) CircleShape else RoundedCornerShape(10.dp)
        val geometry = if (iconLabel != null) Modifier.wrapContentSize().size(41.5.dp) else
            Modifier.wrapContentHeight().padding(horizontal = if (primary) 3.dp else 0.dp).heightIn(min = 41.5.dp)
        Row(Modifier.align(Alignment.Center).then(geometry)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .drawBehind {
                if (focused && active && primary && dark) {
                    val baseRadius = if (iconLabel != null) size.height / 2 else 10.dp.toPx()
                    fun halo(outset: Float, color: Color) {
                        drawRoundRect(color, Offset(-outset, -outset),
                            Size(size.width + 2 * outset, size.height + 2 * outset),
                            CornerRadius(baseRadius + outset))
                    }
                    halo(3.dp.toPx(), colors.focus)
                    halo(1.5.dp.toPx(), TvRibbonColors.ink)
                }
            }
            .clip(buttonShape)
            .background(fill, buttonShape)
            .drawBehind {
                val p = progress?.takeIf { it.isFinite() && it > 0f }?.coerceIn(0f, 1f) ?: return@drawBehind
                val fillW = size.width * p
                val tone = if (primary && dark) {
                    if (focused) Color(0xFFB4E2CE) else Color(0xFFBCE6D3)
                } else colors.accent.copy(alpha = .24f)
                drawRect(tone, size = Size(fillW, size.height))
                if (p < .995f) {
                    val edgeColor = if (primary && dark) Color(0xFF3E8C72).copy(alpha = .32f)
                    else colors.accent.copy(alpha = .45f)
                    drawLine(edgeColor, Offset(fillW, 0f), Offset(fillW, size.height), strokeWidth = 1.dp.toPx())
                }
            }
            .border(if (focused) 2.dp else .75.dp, edge, buttonShape)
            .then(if (iconLabel == null) Modifier.padding(horizontal = if (quiet) 12.dp else 17.dp, vertical = 6.dp) else Modifier),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides foreground) { content() }
        }
    }
}
