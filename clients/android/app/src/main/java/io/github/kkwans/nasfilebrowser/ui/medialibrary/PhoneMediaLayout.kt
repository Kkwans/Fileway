package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.FileOperationWindowMotion
import io.github.kkwans.nasfilebrowser.ui.LocalFileOperationWindowMotion
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayLightStatusIconsOwner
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

@Composable
private fun PhoneMediaTopNavigation(
    selected: String,
    onSelect: (String) -> Unit,
    onExit: () -> Unit,
    showSourceSwitcher: Boolean,
    activeSource: PhoneMediaServiceSource,
    onSelectSource: (PhoneMediaServiceSource) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val window = LocalFilewayWindowLayout.current
    val showIcons = !window.isMedium && LocalDensity.current.fontScale <= 1.3f
    val statusIcons = LocalFilewayLightStatusIconsOwner.current
    val statusOwner = remember { Any() }
    SideEffect { statusIcons(statusOwner, colors.surface.luminance() < 0.5f) }
    DisposableEffect(statusIcons, statusOwner) { onDispose { statusIcons(statusOwner, null) } }
    Column(Modifier.fillMaxWidth().background(colors.surface)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = PhoneMediaSpace.gutterTablet, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showSourceSwitcher) {
                PhoneMediaServiceSourceCapsule(activeSource, onSelectSource, modifier = Modifier.heightIn(min = 48.dp))
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Row(
                    Modifier.widthIn(max = 520.dp).fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    mediaDestinations.forEach { destination ->
                        val isSelected = destination.id == selected
                        val tint = if (isSelected) colors.primary else colors.onSurfaceVariant
                        Row(
                            Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) colors.primary.copy(alpha = 0.10f) else Color.Transparent)
                                .selectable(isSelected, role = Role.Tab, onClick = { onSelect(destination.id) })
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showIcons) FilewayIcon(destination.icon, null, Modifier.size(18.dp), tint)
                            Text(
                                destination.label,
                                style = PhoneMediaType.action.copy(fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium),
                                color = tint, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            IconButton(onClick = onExit, modifier = Modifier.size(48.dp)) {
                FilewayIcon(Art.drawable.fileway_ic_close, "退出影视中心", Modifier.size(21.dp), colors.onSurfaceVariant)
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
    }
}

/** One navigation region per workspace, with a full-width canvas on larger windows. */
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
    val windowStatusIcons = LocalFilewayLightStatusIconsOwner.current
    val topNavigation = showChrome && !window.isCompact
    Column(modifier.fillMaxSize().background(colors.background)) {
        if (topNavigation) {
            PhoneMediaTopNavigation(selected, onSelect, onExit, showSourceSwitcher, activeSource, onSelectSource)
        }
        val bodyInsets = when {
            topNavigation -> Modifier.consumeWindowInsets(WindowInsets.statusBars).navigationBarsPadding()
            !showChrome -> Modifier.navigationBarsPadding()
            else -> Modifier
        }
        // Keep one composition slot when opening an embedded detail or rotating.
        // GreenLink owns its selection and scroll state below this slot.
        Box(Modifier.weight(1f).fillMaxWidth().then(bodyInsets)) {
            val bodyStatusIcons: (Any, Boolean?) -> Unit = if (topNavigation) suppressBodyStatusIcons else windowStatusIcons
            CompositionLocalProvider(LocalFilewayLightStatusIconsOwner provides bodyStatusIcons) {
                content(Modifier.fillMaxSize())
            }
        }
        if (showChrome && window.isCompact) PhoneMediaBottomNavigation(selected, onSelect)
    }
}

private val suppressBodyStatusIcons: (Any, Boolean?) -> Unit = { _, _ -> }

@Composable
private fun PhoneMediaBottomNavigation(selected: String, onSelect: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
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
