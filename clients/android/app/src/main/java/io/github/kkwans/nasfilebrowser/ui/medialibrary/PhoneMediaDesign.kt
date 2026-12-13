package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.fileway.design.R as Art

/** Strict concentric radius scale for Phone/Tablet Media Center. */
internal object PhoneMediaRadius {
    val chip: Dp = 6.dp
    val poster: Dp = 10.dp
    val card: Dp = 12.dp
    val hero: Dp = 16.dp
    val sheet: Dp = 20.dp
    val pill: Dp = 999.dp

    fun concentricInner(outer: Dp, padding: Dp): Dp = (outer - padding).coerceAtLeast(4.dp)
}

/** 4dp / 8dp spatial rhythm tokens with equal outer gutters. */
internal object PhoneMediaSpace {
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 12.dp
    val lg: Dp = 16.dp
    val xl: Dp = 20.dp
    val xxl: Dp = 24.dp
    val gutterPhone: Dp = 16.dp
    val gutterTablet: Dp = 24.dp
}

/** Perceptual ink & accent tokens calibrated for light/dark media surfaces. */
internal object PhoneMediaInk {
    val ratingAmber = Color(0xFFF5A623)
    val doubanGreen = Color(0xFF00B51D)
    val imdbYellow = Color(0xFFF5C518)
    val rottenRed = Color(0xFFFA320A)
    val defaultHeroTone = Color(0xFF2A3441)

    @Composable fun glassTint(onDarkBackdrop: Boolean = false): Color {
        val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
        return when {
            onDarkBackdrop -> Color.Black.copy(alpha = 0.34f)
            light -> Color.White.copy(alpha = 0.78f)
            else -> Color(0xFF1F2228).copy(alpha = 0.72f)
        }
    }

    @Composable fun glassBorder(onDarkBackdrop: Boolean = false): Color {
        val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
        return when {
            onDarkBackdrop -> Color.White.copy(alpha = 0.22f)
            light -> Color.Black.copy(alpha = 0.08f)
            else -> Color.White.copy(alpha = 0.14f)
        }
    }
}

/**
 * Extracts a calm, cinema-grade dark dominant tone from artwork for the Home hero backdrop.
 * Clamps saturation and luminance so white status bar icons and header text always maintain >= 7:1 contrast.
 */
internal fun extractDominantHeroTone(bitmap: android.graphics.Bitmap): Color {
    if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return PhoneMediaInk.defaultHeroTone
    val steps = 16
    val stepX = (bitmap.width / steps).coerceAtLeast(1)
    val stepY = (bitmap.height / steps).coerceAtLeast(1)
    var rSum = 0.0
    var gSum = 0.0
    var bSum = 0.0
    var weightSum = 0.0
    val hsv = FloatArray(3)
    var y = stepY / 2
    while (y < bitmap.height) {
        var x = stepX / 2
        while (x < bitmap.width) {
            val pixel = bitmap.getPixel(x, y)
            val a = android.graphics.Color.alpha(pixel)
            if (a >= 180) {
                android.graphics.Color.colorToHSV(pixel, hsv)
                val s = hsv[1]
                val v = hsv[2]
                if (v in 0.10f..0.92f) {
                    val weight = 0.4 + s * 1.6
                    rSum += android.graphics.Color.red(pixel) * weight
                    gSum += android.graphics.Color.green(pixel) * weight
                    bSum += android.graphics.Color.blue(pixel) * weight
                    weightSum += weight
                }
            }
            x += stepX
        }
        y += stepY
    }
    if (weightSum <= 0.0) return PhoneMediaInk.defaultHeroTone
    val avgColor = android.graphics.Color.rgb(
        (rSum / weightSum).toInt().coerceIn(0, 255),
        (gSum / weightSum).toInt().coerceIn(0, 255),
        (bSum / weightSum).toInt().coerceIn(0, 255),
    )
    android.graphics.Color.colorToHSV(avgColor, hsv)
    hsv[1] = hsv[1].coerceIn(0.16f, 0.44f)
    hsv[2] = hsv[2].coerceIn(0.22f, 0.34f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/** Static Noto Sans SC instances avoid vendor system-font substitution and variable-axis defaults. */
private val PhoneMediaFontFamily = FontFamily(
    Font(R.font.media_sans_regular, FontWeight.Normal),
    Font(R.font.media_sans_medium, FontWeight.Medium),
    Font(R.font.media_sans_semibold, FontWeight.SemiBold),
    Font(R.font.media_sans_semibold, FontWeight.Bold),
)

internal val LocalPhoneMediaFont = staticCompositionLocalOf<FontFamily> { FontFamily.Default }

@Composable internal fun rememberPhoneMediaFont(): FontFamily = FontFamily.Default
internal fun standardPhoneMediaFont(): FontFamily = PhoneMediaFontFamily

@Composable internal fun phoneMediaTextStyle(
    size: Int,
    height: Int,
    weight: FontWeight = FontWeight.Normal,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    tabularNumerals: Boolean = false,
) = TextStyle(
    fontFamily = LocalPhoneMediaFont.current,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = height.sp,
    letterSpacing = letterSpacing,
    fontFeatureSettings = if (tabularNumerals) "tnum" else null,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

internal val PhoneMediaTypography: Typography @Composable get() = Typography(
    displayLarge = phoneMediaTextStyle(36, 44, FontWeight.SemiBold),
    displayMedium = phoneMediaTextStyle(32, 40, FontWeight.SemiBold),
    displaySmall = phoneMediaTextStyle(28, 36, FontWeight.SemiBold),
    headlineLarge = phoneMediaTextStyle(28, 36, FontWeight.SemiBold),
    headlineMedium = phoneMediaTextStyle(24, 32, FontWeight.SemiBold),
    headlineSmall = phoneMediaTextStyle(22, 30, FontWeight.SemiBold),
    titleLarge = phoneMediaTextStyle(20, 28, FontWeight.SemiBold),
    titleMedium = phoneMediaTextStyle(16, 24, FontWeight.Medium),
    titleSmall = phoneMediaTextStyle(14, 20, FontWeight.Medium),
    bodyLarge = phoneMediaTextStyle(15, 24), bodyMedium = phoneMediaTextStyle(14, 22), bodySmall = phoneMediaTextStyle(12, 18),
    labelLarge = phoneMediaTextStyle(15, 22, FontWeight.Medium), labelMedium = phoneMediaTextStyle(13, 18, FontWeight.Medium),
    labelSmall = phoneMediaTextStyle(11, 16, FontWeight.Medium),
)

private val phoneMediaIconResources = mapOf(
    Art.drawable.fileway_ic_arrow_back to R.drawable.media_ic_caret_left,
    Art.drawable.fileway_ic_arrow_forward to R.drawable.media_ic_caret_right,
    Art.drawable.fileway_ic_bookmark to R.drawable.media_ic_heart,
    Art.drawable.fileway_ic_cast to R.drawable.media_ic_television,
    Art.drawable.fileway_ic_check to R.drawable.media_ic_check,
    Art.drawable.fileway_ic_close to R.drawable.media_ic_x,
    Art.drawable.fileway_ic_download to R.drawable.media_ic_download_simple,
    Art.drawable.fileway_ic_expand_less to R.drawable.media_ic_caret_up,
    Art.drawable.fileway_ic_expand_more to R.drawable.media_ic_caret_down,
    Art.drawable.fileway_ic_filter to R.drawable.media_ic_funnel_simple,
    Art.drawable.fileway_ic_home to R.drawable.media_ic_house_simple,
    Art.drawable.fileway_ic_layout_cover to R.drawable.media_ic_squares_four,
    Art.drawable.fileway_ic_layout_list to R.drawable.media_ic_list,
    Art.drawable.fileway_ic_library to R.drawable.media_ic_film_reel,
    Art.drawable.fileway_ic_link to R.drawable.media_ic_link_simple,
    Art.drawable.fileway_ic_more_vert to R.drawable.media_ic_dots_three_vertical,
    Art.drawable.fileway_ic_pause to R.drawable.media_ic_pause,
    Art.drawable.fileway_ic_play_arrow to R.drawable.media_ic_play,
    Art.drawable.fileway_ic_playlist_play to R.drawable.media_ic_list_checks,
    Art.drawable.fileway_ic_refresh to R.drawable.media_ic_arrows_clockwise,
    Art.drawable.fileway_ic_restore to R.drawable.media_ic_arrow_counter_clockwise,
    Art.drawable.fileway_ic_search to R.drawable.media_ic_magnifying_glass,
    Art.drawable.fileway_ic_settings to R.drawable.media_ic_nut,
    Art.drawable.fileway_ic_sort to R.drawable.media_ic_list_bullets,
    Art.drawable.fileway_ic_video to R.drawable.media_ic_video_camera,
    Art.drawable.fileway_ic_visibility to R.drawable.media_ic_eye,
    R.drawable.ic_arrow_back to R.drawable.media_ic_caret_left,
    R.drawable.ic_arrow_forward to R.drawable.media_ic_caret_right,
    R.drawable.ic_edit to R.drawable.media_ic_pencil_simple,
    R.drawable.ic_folder to R.drawable.media_ic_folder_simple,
    R.drawable.ic_info to R.drawable.media_ic_info,
    R.drawable.ic_library to R.drawable.media_ic_film_reel,
    R.drawable.ic_more_vert to R.drawable.media_ic_dots_three_vertical,
    R.drawable.ic_person to R.drawable.media_ic_user,
    R.drawable.ic_search to R.drawable.media_ic_magnifying_glass,
    R.drawable.ic_settings to R.drawable.media_ic_nut,
    R.drawable.ic_video to R.drawable.media_ic_video_camera,
    R.drawable.ic_visibility to R.drawable.media_ic_eye,
    R.drawable.ic_visibility_off to R.drawable.media_ic_eye_slash,
)

internal fun phoneMediaIconResource(resource: Int): Int = phoneMediaIconResources[resource] ?: resource

internal fun phoneMediaSelectedNavigationIcon(resource: Int): Int = when (resource) {
    Art.drawable.fileway_ic_home -> R.drawable.media_ic_house_simple_fill
    Art.drawable.fileway_ic_library -> R.drawable.media_ic_film_reel_fill
    Art.drawable.fileway_ic_layout_cover -> R.drawable.media_ic_squares_four_fill
    Art.drawable.fileway_ic_settings -> R.drawable.media_ic_nut_fill
    else -> phoneMediaIconResource(resource)
}

@Composable internal fun PhoneMediaIcon(resource: Int, contentDescription: String?, modifier: Modifier = Modifier.size(24.dp),
    tint: Color = LocalContentColor.current) = io.github.kkwans.nasfilebrowser.ui.FilewayIcon(
    phoneMediaIconResource(resource), contentDescription, modifier, tint,
)

/** Page chrome consumes the same native type/icon roles as the contents, rather than the file browser's roles. */
@Composable internal fun PhoneMediaTopAppBar(title: String, subtitle: String? = null, leadingIcon: Int?,
    leadingDescription: String = "", onLeadingClick: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val ink = MaterialTheme.colorScheme.onSurface
    CompositionLocalProvider(LocalContentColor provides ink) {
        Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (leadingIcon != null && onLeadingClick != null) IconButton(onLeadingClick, Modifier.size(48.dp)) {
                PhoneMediaIcon(leadingIcon, leadingDescription, Modifier.size(24.dp), tint = ink)
            } else Spacer(Modifier.width(19.dp))
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(title, Modifier.semantics { heading() }, style = PhoneMediaType.pageTitle, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) Text(subtitle, style = PhoneMediaType.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

@Composable internal fun PhoneMediaGlassPill(
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onDarkBackdrop: Boolean = false,
    shape: Shape = RoundedCornerShape(PhoneMediaRadius.pill),
    content: @Composable RowScope.() -> Unit,
) {
    val container = PhoneMediaInk.glassTint(onDarkBackdrop)
    val border = BorderStroke(0.5.dp, PhoneMediaInk.glassBorder(onDarkBackdrop))
    val contentColor = if (onDarkBackdrop) Color.White else MaterialTheme.colorScheme.onSurface
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = shape,
            color = container,
            contentColor = contentColor,
            border = border,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, content = content)
        }
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = container,
            contentColor = contentColor,
            border = border,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, content = content)
        }
    }
}

@Composable internal fun PhoneMediaServiceSourceCapsule(
    active: PhoneMediaServiceSource,
    onSelect: (PhoneMediaServiceSource) -> Unit,
    modifier: Modifier = Modifier,
    onDarkBackdrop: Boolean = false,
    compact: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    val fg = if (onDarkBackdrop) Color.White else MaterialTheme.colorScheme.onSurface
    Box(modifier) {
        PhoneMediaGlassPill(
            onClick = { expanded = true },
            onDarkBackdrop = onDarkBackdrop,
            modifier = Modifier.heightIn(min = if (compact) 36.dp else 38.dp),
        ) {
            Spacer(Modifier.width(if (compact) 10.dp else 12.dp))
            Text(
                text = active.label,
                style = if (compact) PhoneMediaType.badge else PhoneMediaType.action,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(4.dp))
            PhoneMediaIcon(
                Art.drawable.fileway_ic_expand_more,
                "切换影视服务源",
                Modifier.size(if (compact) 14.dp else 16.dp),
                tint = fg.copy(alpha = 0.82f),
            )
            Spacer(Modifier.width(if (compact) 8.dp else 10.dp))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            PhoneMediaServiceSource.entries.forEach { source ->
                PhoneMediaMenuItem(
                    text = source.fullLabel,
                    icon = if (source == PhoneMediaServiceSource.FILEWAY) Art.drawable.fileway_ic_library else Art.drawable.fileway_ic_cast,
                    selected = source == active,
                    onClick = {
                        expanded = false
                        if (source != active) onSelect(source)
                    },
                )
            }
        }
    }
}

@Composable internal fun PhoneMediaMenuItem(text: String, onClick: () -> Unit, icon: Int? = null, selected: Boolean = false, enabled: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        DropdownMenuItem(
            text = { Text(text, style = PhoneMediaType.body, color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f)) },
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp),
            leadingIcon = icon?.let { res ->
                {
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        PhoneMediaIcon(res, null, Modifier.size(20.dp),
                            tint = if (selected) colors.primary else colors.onSurfaceVariant)
                    }
                }
            },
            trailingIcon = if (selected) {
                {
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        PhoneMediaIcon(Art.drawable.fileway_ic_check, null, Modifier.size(18.dp), tint = colors.primary)
                    }
                }
            } else null,
            colors = MenuDefaults.itemColors(
                textColor = colors.onSurface,
                leadingIconColor = colors.onSurfaceVariant,
                trailingIconColor = colors.primary,
                disabledTextColor = colors.onSurface.copy(alpha = 0.38f),
                disabledLeadingIconColor = colors.onSurface.copy(alpha = 0.38f),
                disabledTrailingIconColor = colors.onSurface.copy(alpha = 0.38f),
            ),
        )
    }
}

@Composable internal fun PhoneMediaEmptyState(icon: Int, title: String, description: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            shape = RoundedCornerShape(PhoneMediaRadius.hero),
            color = colors.surfaceContainerLow,
            border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.50f)),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(52.dp).background(colors.surfaceContainerHigh, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    PhoneMediaIcon(icon, null, Modifier.size(26.dp), colors.onSurfaceVariant)
                }
                Text(
                    title,
                    style = PhoneMediaType.sectionTitle,
                    color = colors.onSurface,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Text(
                    description,
                    style = PhoneMediaType.secondary,
                    color = colors.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                if (actionLabel != null && onAction != null) {
                    Spacer(Modifier.height(2.dp))
                    FilledTonalButton(onAction, Modifier.heightIn(min = 44.dp), shape = RoundedCornerShape(PhoneMediaRadius.card)) {
                        Text(actionLabel, style = PhoneMediaType.action)
                    }
                }
            }
        }
    }
}
