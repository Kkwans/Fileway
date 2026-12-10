package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.FileOperationWindowMotion
import io.github.kkwans.nasfilebrowser.ui.LocalFileOperationWindowMotion
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.fileway.design.R as Art

/** The media canvas is content-first; floating surfaces keep Fileway's existing glass. */
@Composable
internal fun PhoneMediaTheme(content: @Composable () -> Unit) {
    val inherited = MaterialTheme.colorScheme
    val font = rememberPhoneMediaFont()
    CompositionLocalProvider(LocalPhoneMediaFont provides font, LocalFileOperationWindowMotion provides FileOperationWindowMotion(
        R.style.MediaSheetWindowAnimation, R.style.MediaDialogWindowAnimation)) {
    MaterialTheme(
        colorScheme = if (inherited.background.luminance() > .5f) inherited.copy(
            background = Color.White, onBackground = Color(0xFF151515), surface = Color.White, onSurface = Color(0xFF151515),
            onSurfaceVariant = Color(0xFF767676), surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F7F7),
            surfaceContainer = Color(0xFFF3F3F3), surfaceContainerHigh = Color(0xFFEFEFEF), surfaceContainerHighest = Color(0xFFE8E8E8),
            secondaryContainer = Color(0xFFF3F3F3), onSecondaryContainer = Color(0xFF767676), outlineVariant = Color(0xFFE7E7E7),
        ) else inherited.copy(background = Color(0xFF101112), surface = Color(0xFF171819), onSurfaceVariant = Color(0xFFADB0B3)),
        typography = PhoneMediaTypography,
        shapes = MaterialTheme.shapes,
        content = content,
    )
    }
}

private data class MediaDestination(val id: String, val label: String, val icon: Int)
private val mediaDestinations = listOf(
    MediaDestination("home", "首页", Art.drawable.fileway_ic_home),
    MediaDestination("libraries", "媒体库", Art.drawable.fileway_ic_library),
    MediaDestination("categories", "分类", Art.drawable.fileway_ic_layout_cover),
    MediaDestination("settings", "我的", R.drawable.ic_person),
)

/** One navigation region; its width is removed before the content computes columns. */
@Composable
internal fun PhoneMediaNavigationLayout(
    selected: String,
    onSelect: (String) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    showSourceSwitcher: Boolean = false,
    activeSource: PhoneMediaServiceSource = PhoneMediaServiceSource.FILEWAY,
    onSelectSource: (PhoneMediaServiceSource) -> Unit = {},
    showChrome: Boolean = true,
    content: @Composable (Modifier) -> Unit,
) {
    val window = LocalFilewayWindowLayout.current
    val colors = MaterialTheme.colorScheme
    if (!showChrome) {
        Box(modifier.fillMaxSize().background(colors.background).navigationBarsPadding()) {
            content(Modifier.fillMaxSize())
        }
        return
    }
    if (window.useNavigationRail) Row(modifier.fillMaxSize().background(colors.background)) {
        val isLight = colors.background.luminance() > 0.5f
        val railBg = if (isLight) Color(0xFFEDF1F7) else Color(0xFF12141A)
        Column(
            modifier = Modifier
                .width(84.dp)
                .fillMaxHeight()
                .background(railBg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(vertical = 14.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showSourceSwitcher) {
                PhoneMediaServiceSourceCapsule(
                    active = activeSource,
                    onSelect = onSelectSource,
                    compact = true,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            mediaDestinations.forEach { destination ->
                val isSelected = destination.id == selected
                val tint = if (isSelected) colors.primary else colors.onSurfaceVariant
                Surface(
                    onClick = { onSelect(destination.id) },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    color = if (isSelected) colors.primary.copy(alpha = 0.12f) else Color.Transparent,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                    ) {
                        FilewayIcon(
                            if (isSelected) phoneMediaSelectedNavigationIcon(destination.icon) else destination.icon,
                            null,
                            Modifier.size(21.dp),
                            tint = tint,
                        )
                        Text(
                            destination.label,
                            style = PhoneMediaType.badge.copy(
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = tint,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Surface(
                onClick = onExit,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                color = Color.Transparent,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    FilewayIcon(R.drawable.media_ic_sign_out, "退出影视中心", Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                    Text("退出", style = PhoneMediaType.badge.copy(fontSize = 10.sp), color = colors.onSurfaceVariant, maxLines = 1)
                }
            }
        }
        VerticalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = .45f))
        content(Modifier.weight(1f).fillMaxHeight().navigationBarsPadding())
    } else Column(modifier.fillMaxSize().background(colors.background)) {
        content(Modifier.weight(1f).fillMaxWidth())
        Surface(
            color = colors.background,
            tonalElevation = 0.dp,
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.55f))
                Row(
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    mediaDestinations.forEach { destination ->
                        val isSelected = destination.id == selected
                        val tint = if (isSelected) colors.primary else colors.onSurfaceVariant
                        val interaction = remember { MutableInteractionSource() }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .semantics { this.selected = isSelected }
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = { onSelect(destination.id) },
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                        ) {
                            FilewayIcon(
                                if (isSelected) phoneMediaSelectedNavigationIcon(destination.icon) else destination.icon,
                                null,
                                Modifier.size(21.dp),
                                tint = tint,
                            )
                            Text(
                                text = destination.label,
                                style = PhoneMediaType.badge.copy(
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = tint,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
