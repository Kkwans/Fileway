package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.fileway.design.R as Art

/** Use Fileway's native system face; the web prototype supplies the hierarchy, not a separate Android font. */
internal val LocalPhoneMediaFont = staticCompositionLocalOf<FontFamily> { FontFamily.SansSerif }

@Composable internal fun rememberPhoneMediaFont(): FontFamily = FontFamily.Default

@Composable internal fun phoneMediaTextStyle(size: Int, height: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = LocalPhoneMediaFont.current, fontWeight = weight, fontSize = size.sp, lineHeight = height.sp,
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
    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        .heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (leadingIcon != null && onLeadingClick != null) IconButton(onLeadingClick, Modifier.size(48.dp)) {
            PhoneMediaIcon(leadingIcon, leadingDescription, Modifier.size(24.dp))
        } else Spacer(Modifier.width(19.dp))
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(title, Modifier.semantics { heading() }, style = PhoneMediaType.pageTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) Text(subtitle, style = PhoneMediaType.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

@Composable internal fun PhoneMediaMenuItem(text: String, onClick: () -> Unit, icon: Int? = null, selected: Boolean = false, enabled: Boolean = true) =
    io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMenuItem(text, onClick, icon?.let(::phoneMediaIconResource), selected, enabled)

@Composable internal fun PhoneMediaEmptyState(icon: Int, title: String, description: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PhoneMediaIcon(icon, null, Modifier.size(36.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = PhoneMediaType.sectionTitle)
        Text(description, style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (actionLabel != null && onAction != null) TextButton(onAction, Modifier.heightIn(min = 48.dp)) { Text(actionLabel) }
    }
}
