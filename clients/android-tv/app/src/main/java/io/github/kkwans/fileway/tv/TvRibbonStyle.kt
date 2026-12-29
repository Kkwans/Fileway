package io.github.kkwans.fileway.tv

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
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

    fun palette(darkMode: Boolean, focusAccent: TvFocusAccent): io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaColorRoles {
        return if (darkMode) {
            val f = Color(focusAccent.focusColorHex)
            val a = Color(focusAccent.accentColorHex)
            val s = Color(focusAccent.selectedBgHex)
            dark.copy(focus = f, accent = a, selected = s, play = f)
        } else {
            val (fHex, aHex, sHex) = when (focusAccent) {
                TvFocusAccent.MINT -> Triple(0xFF166452L, 0xFF165D51L, 0xFFD0E8DFL)
                TvFocusAccent.MOON -> Triple(0xFF2A3D45L, 0xFF2C424CL, 0xFFDCE5E8L)
                TvFocusAccent.MIST -> Triple(0xFF1F5A82L, 0xFF1D5378L, 0xFFD2E4F2L)
                TvFocusAccent.JADE -> Triple(0xFF1A6B4AL, 0xFF185E42L, 0xFFCFE8DBL)
                TvFocusAccent.CHAMPAGNE -> Triple(0xFF7A5D28L, 0xFF6B5022L, 0xFFEDE3CEL)
            }
            light.copy(focus = Color(fHex), accent = Color(aHex), selected = Color(sHex))
        }
    }
}

internal val LocalTvPalette = staticCompositionLocalOf { TvRibbonColors.dark }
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
    iconLabel: String? = null, progress: Float? = null, fillWidth: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val active = enabled && LocalTvInteractive.current
    val dark = LocalTvRibbonDark.current
    val colors = LocalTvPalette.current
    val display = LocalTvDisplay.current
    val buttonStyle = display.buttonStyle
    val accentColor = colors.accent
    val focusColor = colors.focus
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val motion = LocalTvMotion.current
    val scale = animateFloatAsState(
        targetValue = when {
            active && pressed && motion.focusScale > 1f -> .965f
            active && focused && motion.focusScale > 1f -> 1.035f
            else -> 1f
        },
        animationSpec = if (motion.lite) tween(motion.duration(90), easing = TvRibbonEasing)
        else spring(dampingRatio = .74f, stiffness = 480f),
        label = "action-scale",
    )
    val restingFill = when (buttonStyle) {
        TvButtonStyle.SOFT -> if (dark) Color(0xFF132227).copy(alpha = 0.72f) else Color.White.copy(alpha = 0.78f)
        TvButtonStyle.SOLID -> if (dark) Color(0xFF17262B).copy(alpha = 0.94f) else Color.White.copy(alpha = 0.96f)
        TvButtonStyle.MINIMAL -> if (dark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f)
    }
    val restingBorder = when (buttonStyle) {
        TvButtonStyle.SOFT -> if (dark) Color.White.copy(alpha = 0.12f) else Color(0xFF38515D).copy(alpha = 0.14f)
        TvButtonStyle.SOLID -> if (dark) Color.White.copy(alpha = 0.18f) else Color(0xFF38515D).copy(alpha = 0.22f)
        TvButtonStyle.MINIMAL -> Color.Transparent
    }
    val fill by animateColorAsState(
        targetValue = when {
            !enabled -> if (quiet) Color.Transparent else restingFill.copy(alpha = restingFill.alpha * 0.7f)
            pressed -> if (dark) accentColor else colors.selected
            focused -> if (dark) focusColor else colors.surface
            primary -> if (dark) {
                if (hovered) accentColor.copy(alpha = 0.34f) else accentColor.copy(alpha = 0.24f)
            } else colors.play
            hovered -> if (dark) Color(0xFF21363D).copy(alpha = 0.88f) else colors.raised
            selected -> colors.selected
            quiet -> Color.Transparent
            else -> restingFill
        },
        animationSpec = tween(motion.duration(120), easing = TvRibbonEasing),
        label = "action-fill",
    )
    val foreground by animateColorAsState(
        targetValue = when {
            !enabled -> colors.secondary.copy(alpha = .65f)
            pressed || focused -> if (dark) Color(0xFF0E1A1D) else colors.text
            primary -> if (dark) Color(0xFFF2FBF8) else colors.onPlay
            selected -> accentColor
            else -> colors.text
        },
        animationSpec = tween(motion.duration(120), easing = TvRibbonEasing),
        label = "action-fg",
    )
    val edge by animateColorAsState(
        targetValue = when {
            focused && active -> focusColor
            primary && dark && enabled -> accentColor.copy(alpha = 0.56f)
            selected -> accentColor.copy(alpha = .55f)
            quiet -> Color.Transparent
            else -> restingBorder
        },
        animationSpec = tween(motion.duration(120), easing = TvRibbonEasing),
        label = "action-edge",
    )
    // Use a non-clipping Box instead of TV Surface so the 3dp outer focus halo renders unclipped
    // while keeping the button fill strictly flush-left. Compose clickable owns pointer + D-pad input.
    Box(
        modifier = modifier.then(if (iconLabel != null) Modifier.size(48.dp) else Modifier.heightIn(min = 48.dp))
            .hoverable(interaction, enabled = active)
            .focusProperties { canFocus = active }.semantics {
                this.selected = selected
                if (iconLabel != null) contentDescription = iconLabel
            }
            .clickable(interactionSource = interaction, indication = null, enabled = active,
                role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val buttonShape = if (iconLabel != null && quiet) CircleShape else RoundedCornerShape(10.dp)
        val geometry = when {
            iconLabel != null -> Modifier.wrapContentSize().size(41.5.dp)
            fillWidth -> Modifier.fillMaxWidth().wrapContentHeight().heightIn(min = 41.5.dp)
            else -> Modifier.wrapContentHeight().heightIn(min = 41.5.dp)
        }
        Row(Modifier.align(Alignment.Center).then(geometry)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .drawBehind {
                if (focused && active && primary && dark) {
                    val baseRadius = if (iconLabel != null && quiet) size.height / 2 else 10.dp.toPx()
                    fun halo(outset: Float, color: Color) {
                        drawRoundRect(color, Offset(-outset, -outset),
                            Size(size.width + 2 * outset, size.height + 2 * outset),
                            CornerRadius(baseRadius + outset))
                    }
                    halo(3.dp.toPx(), focusColor)
                    halo(1.5.dp.toPx(), TvRibbonColors.ink)
                }
            }
            .clip(buttonShape)
            .background(fill, buttonShape)
            .then(
                if (!quiet && !focused && dark && buttonStyle == TvButtonStyle.SOLID) {
                    Modifier.background(
                        Brush.verticalGradient(
                            0f to Color.White.copy(alpha = 0.06f),
                            0.45f to Color.Transparent,
                        ),
                        buttonShape,
                    )
                } else Modifier,
            )
            .drawBehind {
                val p = progress?.takeIf { it.isFinite() && it > 0f }?.coerceIn(0f, 1f) ?: return@drawBehind
                val fillW = size.width * p
                val tone = if (primary && dark) {
                    if (focused) accentColor.copy(alpha = .55f) else accentColor.copy(alpha = .28f)
                } else accentColor.copy(alpha = .24f)
                drawRect(tone, size = Size(fillW, size.height))
                if (p < .995f) {
                    val edgeColor = accentColor.copy(alpha = .45f)
                    drawLine(edgeColor, Offset(fillW, 0f), Offset(fillW, size.height), strokeWidth = 1.dp.toPx())
                }
            }
            .border(if (focused) 2.dp else if (primary && dark) 1.dp else .75.dp, edge, buttonShape)
            .then(if (iconLabel == null) Modifier.padding(horizontal = if (quiet) 12.dp else 17.dp, vertical = 6.dp) else Modifier),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides foreground) { content() }
        }
    }
}
