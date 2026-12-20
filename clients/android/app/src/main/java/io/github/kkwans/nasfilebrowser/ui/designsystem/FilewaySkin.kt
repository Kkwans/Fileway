package io.github.kkwans.nasfilebrowser.ui.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.data.AppSkin

/** The two modes share a silhouette. Type, icon family and content density remain independent. */
private class Skin(
    radius: Int,
    val light: ColorScheme,
    val dark: ColorScheme,
) {
    val shapes = Shapes(
        extraSmall = RoundedCornerShape((radius - 4).dp),
        small = RoundedCornerShape(radius.dp),
        medium = RoundedCornerShape((radius + 4).dp),
        large = RoundedCornerShape((radius + 8).dp),
        extraLarge = RoundedCornerShape((radius + 12).dp),
    )
}

private val skins = mapOf(
    AppSkin.BLUE to Skin(
        radius = 12,
        light = BlueLightColors.copy(inversePrimary = Color(0xFF93C1FF)),
        dark = BlueDarkColors.copy(
            background = Color(0xFF0A121F), surfaceDim = Color(0xFF0A121F),
            primary = Color(0xFF93C1FF), surfaceTint = Color(0xFF93C1FF), surface = Color(0xFF182332),
        ),
    ),
    AppSkin.TUNDRA to Skin(
        radius = 17,
        light = scheme(
            dark = false, canvas = Color(0xFFF1F5EF), surface = Color(0xFFFCFEFB),
            text = Color(0xFF15342E), muted = Color(0xFF4E695F), outline = Color(0xFF6A8279),
            accent = Color(0xFF106B57), inverse = Color(0xFF86DDC0),
            selection = Color(0xFFDDF3E9), selectionText = Color(0xFF074F42),
            tertiary = Color(0xFF566724),
        ),
        dark = scheme(
            dark = true, canvas = Color(0xFF101E1C), surface = Color(0xFF1A2C28),
            text = Color(0xFFE6F5EE), muted = Color(0xFFB6CCC2), outline = Color(0xFF8DA89E),
            accent = Color(0xFF86DDC0), inverse = Color(0xFF106B57),
            selection = Color(0xFF17493D), selectionText = Color(0xFFB2F6DF),
            tertiary = Color(0xFFC5D999),
        ),
    ),
    AppSkin.TERRACOTTA to Skin(
        radius = 10,
        light = scheme(
            dark = false, canvas = Color(0xFFF7F2EC), surface = Color(0xFFFFFDF8),
            text = Color(0xFF3E2A23), muted = Color(0xFF755D52), outline = Color(0xFF92796A),
            accent = Color(0xFFA04627), inverse = Color(0xFFFFAE86),
            selection = Color(0xFFFFEBDE), selectionText = Color(0xFF783018),
            tertiary = Color(0xFF73552A),
        ),
        dark = scheme(
            dark = true, canvas = Color(0xFF221917), surface = Color(0xFF322522),
            text = Color(0xFFFFEEE6), muted = Color(0xFFDAC0B4), outline = Color(0xFFB3988B),
            accent = Color(0xFFFFAE86), inverse = Color(0xFFA04627),
            selection = Color(0xFF603727), selectionText = Color(0xFFFFD9C8),
            tertiary = Color(0xFFEBC48B),
        ),
    ),
    AppSkin.DUSK to Skin(
        radius = 21,
        light = scheme(
            dark = false, canvas = Color(0xFFF3F2FA), surface = Color.White,
            text = Color(0xFF25203E), muted = Color(0xFF685F80), outline = Color(0xFF817798),
            accent = Color(0xFF6551B9), inverse = Color(0xFFC8B6FF),
            selection = Color(0xFFEFEAFE), selectionText = Color(0xFF493694),
            tertiary = Color(0xFF824467),
        ),
        dark = scheme(
            dark = true, canvas = Color(0xFF17152A), surface = Color(0xFF23213D),
            text = Color(0xFFF2EFFF), muted = Color(0xFFC8C0E3), outline = Color(0xFFA297C3),
            accent = Color(0xFFC8B6FF), inverse = Color(0xFF6551B9),
            selection = Color(0xFF423664), selectionText = Color(0xFFEAE2FF),
            tertiary = Color(0xFFF1B5D4),
        ),
    ),
)

internal val AppSkin.shapes: Shapes get() = skins.getValue(this).shapes
internal fun AppSkin.colors(dark: Boolean): ColorScheme =
    skins.getValue(this).let { if (dark) it.dark else it.light }

/** Bake opaque surfaces once per palette. Error, warning, success and media roles stay independent. */
private fun scheme(
    dark: Boolean,
    canvas: Color, surface: Color, text: Color, muted: Color, outline: Color,
    accent: Color, inverse: Color, selection: Color, selectionText: Color, tertiary: Color,
): ColorScheme {
    val base = if (dark) BlueDarkColors else BlueLightColors
    val contrast = if (dark) canvas else Color.White
    fun tone(alpha: Float) = text.copy(alpha = alpha).compositeOver(surface)
    val high = tone(.065f)
    val highest = tone(.10f)
    return base.copy(
        primary = accent, onPrimary = contrast, inversePrimary = inverse, surfaceTint = accent,
        primaryContainer = selection, onPrimaryContainer = selectionText,
        secondary = muted, onSecondary = contrast, secondaryContainer = highest, onSecondaryContainer = text,
        tertiary = tertiary, onTertiary = contrast,
        tertiaryContainer = tertiary.copy(alpha = .14f).compositeOver(surface), onTertiaryContainer = text,
        background = canvas, onBackground = text, surface = surface, onSurface = text,
        surfaceDim = if (dark) canvas else highest, surfaceBright = if (dark) tone(.14f) else surface,
        surfaceContainerLowest = if (dark) canvas else surface, surfaceContainerLow = canvas,
        surfaceContainer = if (dark) tone(.025f) else tone(.045f),
        surfaceContainerHigh = high, surfaceContainerHighest = highest,
        surfaceVariant = high, onSurfaceVariant = muted,
        outline = outline, outlineVariant = tone(if (dark) .20f else .14f),
        inverseSurface = text, inverseOnSurface = surface,
    )
}
