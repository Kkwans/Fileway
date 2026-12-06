package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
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
    MediaDestination("settings", "设置", Art.drawable.fileway_ic_settings),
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
    content: @Composable (Modifier) -> Unit,
) {
    val window = LocalFilewayWindowLayout.current
    if (window.useNavigationRail) Row(modifier.fillMaxSize()) {
        if (window.usePermanentDrawerDefault) Column(
            Modifier.width(200.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLow)
                .statusBarsPadding().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onExit, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                FilewayIcon(Art.drawable.fileway_ic_arrow_back, null, Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
                Text("返回 Fileway", Modifier.weight(1f), style = PhoneMediaType.action)
            }
            if (showSourceSwitcher) {
                PhoneMediaServiceSourceCapsule(
                    active = activeSource,
                    onSelect = onSelectSource,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            mediaDestinations.forEach { destination ->
                NavigationDrawerItem(
                    label = { Text(destination.label, style = PhoneMediaType.itemTitle) },
                    icon = { FilewayIcon(if (selected == destination.id) phoneMediaSelectedNavigationIcon(destination.icon) else destination.icon, null, Modifier.size(24.dp)) },
                    selected = destination.id == selected,
                    onClick = { onSelect(destination.id) },
                    shape = MaterialTheme.shapes.medium,
                )
            }
        } else NavigationRail(
            modifier = Modifier.fillMaxHeight().statusBarsPadding(),
            containerColor = MaterialTheme.colorScheme.background,
            windowInsets = WindowInsets(0, 0, 0, 0),
            header = {
                MediaIconAction(Art.drawable.fileway_ic_arrow_back, "返回 Fileway", onExit)
                if (showSourceSwitcher) {
                    Spacer(Modifier.height(8.dp))
                    PhoneMediaServiceSourceCapsule(
                        active = activeSource,
                        onSelect = onSelectSource,
                        compact = true,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
            },
        ) {
            mediaDestinations.forEach { destination ->
                NavigationRailItem(
                    selected = destination.id == selected,
                    onClick = { onSelect(destination.id) },
                    icon = { FilewayIcon(if (selected == destination.id) phoneMediaSelectedNavigationIcon(destination.icon) else destination.icon, null, Modifier.size(24.dp)) },
                    label = { Text(destination.label) },
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                    ),
                )
            }
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
        content(Modifier.weight(1f).fillMaxHeight().navigationBarsPadding())
    } else Column(modifier.fillMaxSize()) {
        content(Modifier.weight(1f).fillMaxWidth())
        NavigationBar(containerColor = MaterialTheme.colorScheme.background, tonalElevation = 0.dp) {
            mediaDestinations.forEach { destination ->
                NavigationBarItem(
                    selected = destination.id == selected,
                    onClick = { onSelect(destination.id) },
                    icon = { FilewayIcon(if (selected == destination.id) phoneMediaSelectedNavigationIcon(destination.icon) else destination.icon, null, Modifier.size(24.dp)) },
                    label = { Text(destination.label) },
                    colors = NavigationBarItemDefaults.colors(
                        indicatorColor = Color.Transparent,
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                    ),
                )
            }
        }
    }
}
