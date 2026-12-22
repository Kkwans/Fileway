package io.github.kkwans.nasfilebrowser.ui.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kkwans.nasfilebrowser.data.AppSkin

internal val BlueLightColors = lightColorScheme(
    primary = FilewayPalette.blue, onPrimary = Color.White,
    primaryContainer = Color(0xFFEAF2FF), onPrimaryContainer = Color(0xFF154EA9),
    secondary = Color(0xFF526178), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9EEF6), onSecondaryContainer = Color(0xFF24354B),
    tertiary = Color(0xFF6B647E), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF0ECF7), onTertiaryContainer = Color(0xFF494057),
    background = FilewayPalette.lightCanvas, onBackground = FilewayPalette.lightText,
    surface = Color.White, onSurface = FilewayPalette.lightText,
    surfaceDim = Color(0xFFE1E6EE), surfaceBright = Color.White,
    surfaceContainerLowest = Color.White, surfaceContainerLow = FilewayPalette.lightCanvas,
    surfaceContainer = Color(0xFFF0F3F8), surfaceContainerHigh = Color(0xFFEAF0F7),
    surfaceContainerHighest = Color(0xFFE2E9F2),
    surfaceVariant = Color(0xFFF0F3F8), onSurfaceVariant = FilewayPalette.lightSecondary,
    outline = Color(0xFF7A8799), outlineVariant = Color(0xFFDEE5EF),
    inverseSurface = Color(0xFF243246), inverseOnSurface = Color(0xFFEEF3FA),
    inversePrimary = FilewayPalette.darkAccent, surfaceTint = FilewayPalette.blue,
    error = Color(0xFFB33835), onError = Color.White,
    errorContainer = Color(0xFFF9E6E2), onErrorContainer = Color(0xFF7E2525),
    scrim = FilewayPalette.darkCanvas,
)

internal val BlueDarkColors = darkColorScheme(
    primary = FilewayPalette.darkAccent, onPrimary = Color(0xFF102D5B),
    primaryContainer = Color(0xFF203A61), onPrimaryContainer = Color(0xFFCDDEFF),
    secondary = Color(0xFFB7C6DD), onSecondary = Color(0xFF293B54),
    secondaryContainer = Color(0xFF304158), onSecondaryContainer = Color(0xFFDCE6F5),
    tertiary = Color(0xFFCFC3E1), onTertiary = Color(0xFF383047),
    tertiaryContainer = Color(0xFF4C415D), onTertiaryContainer = Color(0xFFEADFF5),
    background = FilewayPalette.darkCanvas, onBackground = FilewayPalette.darkText,
    surface = FilewayPalette.darkSurface, onSurface = FilewayPalette.darkText,
    surfaceDim = FilewayPalette.darkCanvas, surfaceBright = Color(0xFF34445B),
    surfaceContainerLowest = Color(0xFF0C1119), surfaceContainerLow = Color(0xFF151E2B),
    surfaceContainer = Color(0xFF1E2B3C), surfaceContainerHigh = Color(0xFF243246),
    surfaceContainerHighest = Color(0xFF2A3B51),
    surfaceVariant = Color(0xFF243246), onSurfaceVariant = FilewayPalette.darkSecondary,
    outline = Color(0xFF8396B1), outlineVariant = Color(0xFF354760),
    inverseSurface = FilewayPalette.darkText, inverseOnSurface = FilewayPalette.lightText,
    inversePrimary = FilewayPalette.blue, surfaceTint = FilewayPalette.darkAccent,
    error = Color(0xFFFFB4AA), onError = Color(0xFF571D19),
    errorContainer = Color(0xFF4E2926), onErrorContainer = Color(0xFFFFDAD3),
    scrim = Color.Black,
)

object FilewayRadius {
    val small = 8.dp
    val medium = 12.dp
    val large = 16.dp
    val extraLarge = 20.dp
}

private val FilewayShapes = Shapes(
    extraSmall = RoundedCornerShape(FilewayRadius.small),
    small = RoundedCornerShape(FilewayRadius.medium),
    medium = RoundedCornerShape(FilewayRadius.large),
    large = RoundedCornerShape(FilewayRadius.extraLarge),
    extraLarge = RoundedCornerShape(24.dp),
)

/** Stable neutral player roles; artwork is allowed to occupy tertiary accents only. */
internal val FilewayPlayerColors = BlueDarkColors.copy(
    background = FilewayPalette.playerCanvas, onBackground = Color(0xFFF1F3F5),
    surface = FilewayPalette.playerSurface, onSurface = Color(0xFFF1F3F5),
    surfaceDim = FilewayPalette.playerCanvas, surfaceBright = Color(0xFF242A34),
    surfaceContainerLowest = FilewayPalette.playerCanvas, surfaceContainerLow = FilewayPalette.playerSurface,
    surfaceContainer = FilewayPalette.playerSurface, surfaceContainerHigh = Color(0xFF242A34),
    surfaceContainerHighest = Color(0xFF242A34),
    surfaceVariant = Color(0xFF242A34), onSurfaceVariant = Color(0xFFADB4BE),
    outline = Color(0xFF59626E), outlineVariant = Color(0xFF39424E),
    inverseSurface = Color(0xFFF1F3F5), inverseOnSurface = FilewayPalette.playerCanvas,
    secondary = Color(0xFFADB4BE), onSecondary = FilewayPalette.playerSurface,
    secondaryContainer = Color(0xFF333B47), onSecondaryContainer = Color(0xFFDCE1E7),
    tertiary = BlueDarkColors.primary, onTertiary = BlueDarkColors.onPrimary,
    tertiaryContainer = BlueDarkColors.primaryContainer, onTertiaryContainer = BlueDarkColors.onPrimaryContainer,
)

private val FilewayTypography = Typography(
    displayLarge = filewayTextStyle(36, 44, FontWeight.SemiBold),
    displayMedium = filewayTextStyle(32, 40, FontWeight.SemiBold),
    displaySmall = filewayTextStyle(28, 36, FontWeight.SemiBold),
    headlineLarge = filewayTextStyle(26, 34, FontWeight.SemiBold),
    headlineMedium = filewayTextStyle(24, 32, FontWeight.SemiBold),
    headlineSmall = filewayTextStyle(22, 30, FontWeight.SemiBold),
    titleLarge = filewayTextStyle(20, 28, FontWeight.SemiBold),
    titleMedium = filewayTextStyle(15, 22, FontWeight.SemiBold),
    titleSmall = filewayTextStyle(14, 20, FontWeight.Medium),
    bodyLarge = filewayTextStyle(17, 28),
    bodyMedium = filewayTextStyle(15, 22),
    bodySmall = filewayTextStyle(12, 18),
    labelLarge = filewayTextStyle(14, 20, FontWeight.Medium),
    labelMedium = filewayTextStyle(12, 16, FontWeight.Medium),
    labelSmall = filewayTextStyle(11, 16, FontWeight.Medium),
)

@Immutable data class FilewayTextRoles(
    val appBar: TextStyle = filewayTextStyle(18, 26, FontWeight.SemiBold),
    val fileName: TextStyle = filewayTextStyle(15, 22, FontWeight.Medium),
    val compactName: TextStyle = filewayTextStyle(14, 20, FontWeight.Medium),
    val metadata: TextStyle = filewayTextStyle(12, 18),
    val technical: TextStyle = filewayTextStyle(12, 18, mono = true).copy(fontFeatureSettings = "tnum"),
    val clock: TextStyle = filewayTextStyle(13, 18, mono = true).copy(fontFeatureSettings = "tnum"),
    val numeric: TextStyle = filewayTextStyle(13, 18, FontWeight.Medium).copy(fontFeatureSettings = "tnum"),
    val reading: TextStyle = filewayTextStyle(17, 28),
)

@Immutable data class FilewayStatusColors(
    val success: Color, val successContainer: Color, val onSuccessContainer: Color,
    val warning: Color, val warningContainer: Color, val onWarningContainer: Color,
    val mediaCanvas: Color = FilewayMediaPalette.player.canvas,
    val mediaSurface: Color = FilewayMediaPalette.player.surface,
    val mediaContent: Color = FilewayMediaPalette.player.text,
    val mediaSecondary: Color = FilewayMediaPalette.player.secondary,
)

private val LightStatus = FilewayStatusColors(
    Color(0xFF26774F), Color(0xFFE5F0E6), Color(0xFF1E593A),
    Color(0xFF855D1C), Color(0xFFF5EAD2), Color(0xFF694912),
)
private val DarkStatus = FilewayStatusColors(
    Color(0xFF92D2AA), Color(0xFF243F2E), Color(0xFFBCEBCA),
    Color(0xFFE7C581), Color(0xFF493B22), Color(0xFFF1D698),
)
private val LocalFilewayColors = staticCompositionLocalOf { BlueLightColors }
private val LocalAppSkin = staticCompositionLocalOf { AppSkin.BLUE }
private val LocalFilewayText = staticCompositionLocalOf { FilewayTextRoles() }
private val LocalFilewayStatus = staticCompositionLocalOf { LightStatus }
internal val LocalFilewayReducedMotion = staticCompositionLocalOf { false }

object FilewayTheme {
    internal val skin: AppSkin @Composable get() = LocalAppSkin.current
    /** Root roles remain available while legacy page palettes are migrated. */
    val colors: ColorScheme @Composable get() = LocalFilewayColors.current
    val text: FilewayTextRoles @Composable get() = LocalFilewayText.current
    val status: FilewayStatusColors @Composable get() = LocalFilewayStatus.current
}

object FilewaySpace {
    val tiny get() = FilewayMediaSpace.Phone.tiny
    val small get() = FilewayMediaSpace.Phone.small
    val content get() = FilewayMediaSpace.Phone.content
    val page get() = FilewayMediaSpace.Phone.pageInset
    val section get() = FilewayMediaSpace.Phone.sectionGap
    val target get() = FilewayMediaSpace.Phone.touchTarget
    val appBar = 56.dp
    val navigation = 56.dp
}

object FilewayMotion {
    const val press = 100
    const val selection = 140
    const val menu = 160
    const val dialog = 180
    const val sheet = 250
    const val navigation = 210
}

@Composable fun FilewayTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    // Image and audio viewers own a fixed scheme, while still respecting the user's reduced-motion preference.
    FilewayAppTheme(darkTheme, skin = null, reducedMotion = LocalFilewayReducedMotion.current, content = content)
}

@Composable internal fun FilewayAppTheme(
    darkTheme: Boolean,
    skin: AppSkin?,
    fontScale: Float = 1f,
    reducedMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = skin?.colors(darkTheme) ?: if (darkTheme) BlueDarkColors else BlueLightColors
    val baseDensity = LocalDensity.current
    val effectiveFontScale = (baseDensity.fontScale * fontScale).coerceIn(0.85f, 2.2f)
    val effectiveReducedMotion = reducedMotion || !android.animation.ValueAnimator.areAnimatorsEnabled()
    CompositionLocalProvider(
        LocalAppSkin provides (skin ?: AppSkin.BLUE),
        LocalFilewayColors provides colors,
        LocalFilewayText provides FilewayTextRoles(),
        LocalFilewayStatus provides if (darkTheme) DarkStatus else LightStatus,
        LocalFilewayReducedMotion provides effectiveReducedMotion,
        LocalDensity provides Density(baseDensity.density, effectiveFontScale),
        LocalTextSelectionColors provides TextSelectionColors(colors.primary, colors.primary.copy(alpha = .22f)),
    ) {
        MaterialTheme(
            colorScheme = colors, typography = FilewayTypography,
            shapes = skin?.shapes ?: FilewayShapes,
            content = content,
        )
    }
}

@Composable fun FilewayCustomColorTheme(
    colorScheme: ColorScheme,
    dark: Boolean,
    content: @Composable () -> Unit,
) {
    val paletteColors = FilewayTheme.skin.colors(dark)
    CompositionLocalProvider(
        LocalFilewayColors provides paletteColors,
        LocalFilewayText provides FilewayTextRoles(),
        LocalFilewayStatus provides if (dark) DarkStatus else LightStatus,
        LocalTextSelectionColors provides TextSelectionColors(colorScheme.primary, colorScheme.primary.copy(alpha = .22f)),
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = FilewayTypography,
            shapes = FilewayTheme.skin.shapes,
            content = content,
        )
    }
}

/** Player content uses one graphite scheme unless harmonized with the tablet host theme. */
@Composable fun FilewayMediaTheme(
    colors: ColorScheme,
    fullscreen: Boolean,
    harmoniousHostScheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    val playerColors = remember(colors, harmoniousHostScheme) {
        if (harmoniousHostScheme) colors
        else FilewayPlayerColors.copy(
            tertiary = colors.tertiary,
            tertiaryContainer = colors.tertiaryContainer,
        )
    }
    val parentStatus = FilewayTheme.status
    val status = remember(parentStatus, playerColors, fullscreen, harmoniousHostScheme) {
        if (harmoniousHostScheme) {
            parentStatus.copy(
                mediaCanvas = Color(0xFF0A0D12),
                mediaSurface = playerColors.surface,
                mediaContent = Color.White,
                mediaSecondary = Color(0xFFD0D6E0),
            )
        } else {
            parentStatus.copy(
                mediaCanvas = playerColors.background,
                mediaSurface = playerColors.surface.copy(alpha = if (fullscreen) .88f else 1f),
                mediaContent = playerColors.onSurface,
                mediaSecondary = playerColors.onSurfaceVariant,
            )
        }
    }
    CompositionLocalProvider(
        LocalFilewayColors provides playerColors,
        LocalFilewayStatus provides status,
        LocalTextSelectionColors provides TextSelectionColors(playerColors.primary, playerColors.primary.copy(alpha = .22f)),
    ) {
        MaterialTheme(colorScheme = playerColors, typography = FilewayTypography, shapes = FilewayShapes, content = content)
    }
}

/** Translucent controls over the system compositor's live video blur. */
@Composable internal fun FilewayPlayerPanelTheme(
    blurred: Boolean,
    light: Boolean = false,
    sheltered: Boolean = false,
    ambientTint: Color = Color.Unspecified,
    content: @Composable () -> Unit,
) {
    val colors = remember(blurred, light, sheltered, ambientTint) {
        if (light) BlueLightColors.copy(surface = Color.White.copy(alpha = if (blurred) { if (sheltered) .92f else .78f } else 1f))
        else {
            val charcoalBase = Color(0xFF101319)
            val tintedBase = if (ambientTint != Color.Unspecified) {
                lerp(charcoalBase, ambientTint.copy(alpha = 1f), 0.10f)
            } else {
                charcoalBase
            }
            if (blurred) FilewayPlayerColors.copy(
                surface = tintedBase.copy(alpha = if (sheltered) .80f else .70f),
                surfaceContainerLow = Color.White.copy(alpha = .045f),
                surfaceContainer = Color.White.copy(alpha = .06f),
                surfaceContainerHigh = Color.White.copy(alpha = .09f),
                surfaceContainerHighest = Color.White.copy(alpha = .12f),
                surfaceVariant = Color.White.copy(alpha = .07f),
                primaryContainer = FilewayPlayerColors.primary.copy(alpha = .16f),
            ) else FilewayPlayerColors.copy(surface = tintedBase.copy(alpha = .94f))
        }
    }
    val parent = FilewayTheme.status
    val status = remember(parent, colors) { parent.copy(mediaSurface = colors.surface,
        mediaContent = colors.onSurface, mediaSecondary = colors.onSurfaceVariant) }
    CompositionLocalProvider(LocalFilewayColors provides colors, LocalFilewayStatus provides status) {
        MaterialTheme(colorScheme = colors, typography = FilewayTypography, shapes = FilewayShapes, content = content)
    }
}
