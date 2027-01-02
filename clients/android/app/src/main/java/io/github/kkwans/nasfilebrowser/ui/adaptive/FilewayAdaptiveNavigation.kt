package io.github.kkwans.nasfilebrowser.ui.adaptive

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientMainDestination
import io.github.kkwans.nasfilebrowser.app.ClientDestination
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.ClientState
import io.github.kkwans.nasfilebrowser.app.LibrarySection
import io.github.kkwans.nasfilebrowser.app.destination
import io.github.kkwans.nasfilebrowser.data.AppTheme
import io.github.kkwans.nasfilebrowser.ui.FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.FilewayIconButton
import io.github.kkwans.nasfilebrowser.ui.FilewayIconFamily
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayIconFamily
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayNavigationPulse
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme

/** Indicates that a persistent side NavigationRail or expanded sidebar is currently shown. */
internal val LocalFilewayHasSideRail = staticCompositionLocalOf { false }

/**
 * Marks whether an embedded detail pane is currently expanded to fullscreen immersive mode.
 * Used by shell to hide side navigation cleanly without unmounting content.
 */
internal val LocalFilewayDetailFullscreenOwner = staticCompositionLocalOf<(Any, Boolean) -> Unit> { { _, _ -> } }

private val MainNavEntries = listOf(
    Triple(ClientMainDestination.FILES, "文件", R.drawable.ic_nav_files_077),
    Triple(ClientMainDestination.RECENT, "最近", R.drawable.ic_nav_history_077),
    Triple(ClientMainDestination.MEDIA, "影视", R.drawable.ic_file_video_clean),
    Triple(ClientMainDestination.LIBRARY, "资料", R.drawable.ic_library),
    Triple(ClientMainDestination.TASKS, "任务", R.drawable.ic_tasks),
)

private fun railAccountInitial(state: ClientState): String {
    val raw = state.accountName.trim().ifBlank { state.profile?.name?.trim().orEmpty() }
    return raw.firstOrNull()?.uppercaseChar()?.toString() ?: "F"
}

@Composable
private fun RailUserAvatar(
    initial: String,
    online: Boolean,
    active: Boolean,
    surfaceColor: Color,
    size: androidx.compose.ui.unit.Dp = 40.dp,
) {
    val colors = MaterialTheme.colorScheme
    val light = colors.surface.luminance() > 0.5f
    Box(Modifier.size(size)) {
        Surface(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(),
            shape = CircleShape,
            color = if (active) colors.primary.copy(alpha = 0.18f) else colors.primary.copy(alpha = if (light) 0.11f else 0.18f),
            border = BorderStroke(
                0.5.dp,
                colors.primary.copy(alpha = if (active) 0.55f else if (light) 0.24f else 0.34f),
            ),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.primary,
                )
            }
        }
        if (online) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(11.dp)
                    .clip(CircleShape)
                    .background(surfaceColor)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF22C55E)),
            )
        }
    }
}

@Composable
private fun RailNavPill(
    label: String,
    icon: Int,
    selected: Boolean,
    eventKey: Int,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val light = colors.surface.luminance() > 0.5f
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 600f),
        label = "rail_pill_scale",
    )
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = Modifier
            .size(width = 56.dp, height = 50.dp)
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .clip(shape)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .semantics { contentDescription = "${label}导航" },
        shape = shape,
        color = Color.Transparent,
        border = null,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            FilewayIcon(
                icon,
                null,
                Modifier.size(22.dp),
                tint = if (selected) colors.primary else colors.onSurfaceVariant,
                eventKey = eventKey,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (selected) colors.primary else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 80dp side navigation rail for MEDIUM (600-839dp), EXPANDED (840-1199dp), and collapsed LARGE windows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilewayNavigationRail(
    model: ClientModel,
    state: ClientState,
    canToggleExpand: Boolean,
    onMenuOrExpandClick: () -> Unit,
    onOpenTvControl: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = state.destination.main
    val navigationPulse = LocalFilewayNavigationPulse.current
    val appearance by model.appearance.state.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val light = colors.surface.luminance() > 0.5f
    val railSurface = colors.background

    Row(modifier.fillMaxHeight()) {
        CompositionLocalProvider(
            LocalFilewayIconFamily provides FilewayIconFamily.MATERIAL_ROUNDED,
            LocalRippleConfiguration provides null,
        ) {
            NavigationRail(
                modifier = Modifier
                    .width(80.dp)
                    .fillMaxHeight(),
                containerColor = railSurface,
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start),
                header = {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
                    ) {
                        FilewayIconButton(
                            onClick = onMenuOrExpandClick,
                            modifier = Modifier.size(48.dp),
                        ) {
                            FilewayIcon(
                                R.drawable.ic_menu,
                                if (canToggleExpand) "展开侧边栏" else "打开导航菜单",
                                Modifier.size(22.dp),
                                tint = colors.onSurfaceVariant,
                            )
                        }
                        if (state.connected) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button, onClickLabel = "打开我的设置", onClick = onOpenSettings),
                            ) {
                                RailUserAvatar(
                                    initial = railAccountInitial(state),
                                    online = true,
                                    active = state.destination.highlightsSettings,
                                    surfaceColor = railSurface,
                                    size = 38.dp,
                                )
                            }
                        }
                    }
                },
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (state.connected) {
                        val railContext = androidx.compose.ui.platform.LocalContext.current
                        val mediaIconStyle by remember(railContext) {
                            io.github.kkwans.nasfilebrowser.data.MediaTabIconPreference.observe(railContext)
                        }.collectAsStateWithLifecycle()
                        MainNavEntries.forEach { (tab, label, defaultIcon) ->
                            val icon = if (tab == ClientMainDestination.MEDIA) mediaIconStyle.drawableRes else defaultIcon
                            val selected = active == tab && !state.searchDisplayed && !state.destination.highlightsSettings
                            RailNavPill(
                                label = label,
                                icon = icon,
                                selected = selected,
                                eventKey = if (selected && navigationPulse?.value?.first == tab.name) {
                                    navigationPulse.value.second
                                } else {
                                    0
                                },
                                onClick = {
                                    navigationPulse?.let { it.value = tab.name to (it.value.second + 1) }
                                    if (active != tab || state.searchDisplayed || state.destination.highlightsSettings) {
                                        dismissEmbeddedViewersForSwitch(model)
                                    }
                                    model.navigateMain(tab)
                                },
                            )
                        }
                    }
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.navigationBarsPadding().padding(bottom = 8.dp),
                ) {
                    HorizontalDivider(
                        modifier = Modifier.width(40.dp).padding(vertical = 4.dp),
                        color = colors.outlineVariant.copy(alpha = 0.6f),
                    )
                    FilewayIconButton(onClick = onOpenTvControl, modifier = Modifier.size(48.dp)) {
                        FilewayIcon(Art.drawable.fileway_ic_cast, "连接 TV", Modifier.size(22.dp), tint = colors.onSurfaceVariant)
                    }
                    FilewayIconButton(
                        onClick = {
                            if (appearance.loaded && !appearance.saving) {
                                val next = when (appearance.theme) {
                                    AppTheme.SYSTEM -> AppTheme.LIGHT
                                    AppTheme.LIGHT -> AppTheme.DARK
                                    AppTheme.DARK -> AppTheme.SYSTEM
                                }
                                model.appearance.save(next)
                            }
                        },
                        enabled = appearance.loaded && !appearance.saving,
                        modifier = Modifier.size(48.dp),
                    ) {
                        val icon = when (appearance.theme) {
                            AppTheme.SYSTEM -> R.drawable.ic_theme_system
                            AppTheme.LIGHT -> R.drawable.ic_theme_light
                            AppTheme.DARK -> R.drawable.ic_theme_dark
                        }
                        FilewayIcon(icon, "切换主题", Modifier.size(22.dp), tint = colors.onSurfaceVariant)
                    }
                    FilewayIconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                        FilewayIcon(
                            R.drawable.ic_settings,
                            "设置",
                            Modifier.size(22.dp),
                            tint = if (state.destination.highlightsSettings) colors.primary else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        VerticalDivider(
            thickness = 0.5.dp,
            color = colors.outlineVariant.copy(alpha = if (light) 0.55f else 0.40f),
        )
    }
}

/**
 * 232dp persistent collapsible sidebar for LARGE (>= 1200dp) tablets and desktop windows.
 */
@Composable
internal fun FilewayExpandedRail(
    model: ClientModel,
    state: ClientState,
    onCollapse: () -> Unit,
    onOpenTvControl: () -> Unit,
    openSettings: (ClientDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val appearance by model.appearance.state.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val light = colors.surface.luminance() > 0.5f
    val railSurface = colors.background
    val activeMain = state.destination.main

    Row(modifier.fillMaxHeight()) {
        Surface(
            modifier = Modifier
                .width(232.dp)
                .fillMaxHeight(),
            color = railSurface,
            tonalElevation = 0.dp,
        ) {
            Column(
                Modifier
                    .fillMaxHeight()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "栖卷 · Fileway",
                        modifier = Modifier.weight(1f),
                        style = FilewayTheme.text.appBar,
                        color = colors.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FilewayIconButton(onClick = onCollapse, modifier = Modifier.size(44.dp)) {
                        FilewayIcon(R.drawable.ic_menu, "收起侧边栏", Modifier.size(22.dp), tint = colors.onSurfaceVariant)
                    }
                }
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 4.dp),
                ) {
                    ExpandedRailAccountCard(
                        state = state,
                        railSurface = railSurface,
                        onClick = {
                            dismissEmbeddedViewersForSwitch(model)
                            openSettings(ClientDestination.SETTINGS)
                        },
                    )

                    if (state.connected) {
                        val sidebarContext = androidx.compose.ui.platform.LocalContext.current
                        val mediaIconStyle by remember(sidebarContext) {
                            io.github.kkwans.nasfilebrowser.data.MediaTabIconPreference.observe(sidebarContext)
                        }.collectAsStateWithLifecycle()
                        MainNavEntries.forEach { (tab, label, defaultIcon) ->
                            val icon = if (tab == ClientMainDestination.MEDIA) mediaIconStyle.drawableRes else defaultIcon
                            val selected = activeMain == tab && !state.searchDisplayed && !state.destination.highlightsSettings
                            SidebarItem(label, icon, selected) {
                                if (activeMain != tab || state.searchDisplayed || state.destination.highlightsSettings) {
                                    dismissEmbeddedViewersForSwitch(model)
                                }
                                model.navigateMain(tab)
                            }
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = colors.outlineVariant.copy(alpha = 0.6f))
                        SidebarSectionTitle("快捷入口")
                        SidebarQuickItem("连接 TV", Art.drawable.fileway_ic_cast, false, onOpenTvControl)
                        SidebarQuickItem(
                            "收藏夹",
                            R.drawable.ic_bookmark,
                            state.tab == "library" && state.librarySection == LibrarySection.FAVORITES,
                        ) {
                            dismissEmbeddedViewersForSwitch(model)
                            model.navigateMain(ClientMainDestination.LIBRARY)
                            model.librarySection(LibrarySection.FAVORITES)
                        }
                        SidebarQuickItem(
                            "标签",
                            R.drawable.ic_tag,
                            state.tab == "library" && state.librarySection == LibrarySection.TAGS,
                        ) {
                            dismissEmbeddedViewersForSwitch(model)
                            model.navigateMain(ClientMainDestination.LIBRARY)
                            model.librarySection(LibrarySection.TAGS)
                        }
                        SidebarQuickItem(
                            "回收站",
                            R.drawable.ic_trash,
                            state.tab == "library" && state.librarySection == LibrarySection.TRASH,
                        ) {
                            dismissEmbeddedViewersForSwitch(model)
                            model.navigateMain(ClientMainDestination.LIBRARY)
                            model.librarySection(LibrarySection.TRASH)
                        }
                        SidebarQuickItem(
                            "存储工具",
                            R.drawable.ic_storage,
                            state.tab == "library" && state.librarySection == LibrarySection.TOOLS,
                        ) {
                            dismissEmbeddedViewersForSwitch(model)
                            model.navigateMain(ClientMainDestination.LIBRARY)
                            model.librarySection(LibrarySection.TOOLS)
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = colors.outlineVariant.copy(alpha = 0.6f))
                        SidebarSectionTitle("系统与管理")
                        SidebarQuickItem("缓存图片管理", R.drawable.ic_image, state.tab == "cache-images") {
                            dismissEmbeddedViewersForSwitch(model)
                            model.tab("cache-images")
                        }
                        SidebarQuickItem("账户设置", R.drawable.ic_person, state.tab == "account") {
                            dismissEmbeddedViewersForSwitch(model)
                            model.tab("account")
                        }
                        if (state.permissions.admin) {
                            SidebarQuickItem("用户管理", R.drawable.ic_person, state.tab == "admin-users") {
                                dismissEmbeddedViewersForSwitch(model)
                                model.tab("admin-users")
                            }
                            SidebarQuickItem("全局设置", R.drawable.ic_settings, state.tab == "server-settings") {
                                dismissEmbeddedViewersForSwitch(model)
                                model.tab("server-settings")
                            }
                        }
                        if (state.permissions.execute) {
                            SidebarQuickItem("命令", R.drawable.ic_terminal, state.tab == "shell") {
                                dismissEmbeddedViewersForSwitch(model)
                                model.openShell()
                            }
                        }
                    } else {
                        SidebarItem("连接 TV", Art.drawable.fileway_ic_cast, false, onOpenTvControl)
                        SidebarItem("连接服务器", R.drawable.ic_server, false, model::showConnection)
                        SidebarItem("下载文件", R.drawable.ic_download, state.tab == "downloads", model::openDownloads)
                        SidebarItem("缓存图片管理", R.drawable.ic_image, state.tab == "cache-images") { model.tab("cache-images") }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = colors.outlineVariant.copy(alpha = 0.6f))
                    SidebarItem("更新", R.drawable.ic_update, state.tab == "updates") {
                        dismissEmbeddedViewersForSwitch(model)
                        model.openUpdates()
                    }
                    SidebarItem("关于栖卷 · Fileway", R.drawable.ic_info, state.tab == "about") {
                        dismissEmbeddedViewersForSwitch(model)
                        openSettings(ClientDestination.ABOUT)
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.5f))
                val segTrackColor = if (light) colors.surfaceContainerHigh else colors.surface
                val segThumbColor = if (light) colors.surface else colors.surfaceContainerHighest
                val segThumbBorder = if (light) BorderStroke(0.5.dp, Color.Black.copy(alpha = 0.06f)) else BorderStroke(0.5.dp, Color.White.copy(alpha = 0.12f))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(segTrackColor)
                        .padding(3.dp)
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    AppTheme.entries.forEach { mode ->
                        val label = when (mode) {
                            AppTheme.SYSTEM -> "系统"
                            AppTheme.LIGHT -> "浅色"
                            AppTheme.DARK -> "深色"
                        }
                        val icon = when (mode) {
                            AppTheme.SYSTEM -> R.drawable.ic_theme_system
                            AppTheme.LIGHT -> R.drawable.ic_theme_light
                            AppTheme.DARK -> R.drawable.ic_theme_dark
                        }
                        val chosen = appearance.theme == mode
                        Surface(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 36.dp)
                                .then(
                                    if (chosen && light) {
                                        Modifier.shadow(1.dp, RoundedCornerShape(9.dp), ambientColor = Color.Black.copy(alpha = 0.10f), spotColor = Color.Black.copy(alpha = 0.14f))
                                    } else Modifier,
                                )
                                .clip(RoundedCornerShape(9.dp))
                                .selectable(
                                    chosen,
                                    enabled = appearance.loaded && !appearance.saving,
                                    role = Role.RadioButton,
                                ) { model.appearance.save(mode) }
                                .semantics {
                                    contentDescription = if (mode == AppTheme.SYSTEM) "跟随系统主题" else "${label}主题"
                                },
                            shape = RoundedCornerShape(9.dp),
                            color = if (chosen) segThumbColor else Color.Transparent,
                            border = if (chosen) segThumbBorder else null,
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilewayIcon(
                                    icon,
                                    null,
                                    Modifier.size(15.dp),
                                    tint = if (chosen) colors.onSurface else colors.onSurfaceVariant,
                                )
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (chosen) colors.onSurface else colors.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
        VerticalDivider(
            thickness = 0.5.dp,
            color = colors.outlineVariant.copy(alpha = if (light) 0.55f else 0.40f),
        )
    }
}

@Composable
private fun ExpandedRailAccountCard(
    state: ClientState,
    railSurface: Color,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val light = colors.surface.luminance() > 0.5f
    val cardColor = colors.surface
    val title = state.accountName.ifBlank { state.profile?.name?.ifBlank { "未登录" } ?: "未登录" }
    val subtitle = when {
        state.connected && state.profile != null && state.profile.name.isNotBlank() && state.profile.name != title -> state.profile.name
        state.connected -> "已连接服务器"
        else -> "点击管理账户"
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = cardColor,
        border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (light) 0.55f else 0.35f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RailUserAvatar(
                initial = railAccountInitial(state),
                online = state.connected,
                active = state.destination.highlightsSettings,
                surfaceColor = cardColor,
                size = 36.dp,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilewayIcon(
                R.drawable.ic_arrow_forward,
                null,
                Modifier.size(16.dp),
                tint = colors.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}

@Composable
private fun SidebarSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun SidebarItem(
    title: String,
    icon: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val light = colors.surface.luminance() > 0.5f
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 600f),
        label = "sidebar_item_scale",
    )
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp)
            .heightIn(min = 44.dp)
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .clip(shape)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
        shape = shape,
        color = if (selected) colors.primaryContainer else Color.Transparent,
        border = if (selected) BorderStroke(0.5.dp, colors.primary.copy(alpha = if (light) 0.32f else 0.42f)) else null,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilewayIcon(
                icon,
                null,
                Modifier.size(20.dp),
                tint = if (selected) colors.primary else colors.onSurfaceVariant,
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (selected) colors.onPrimaryContainer else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Secondary quick-access item in the expanded sidebar.
 * Uses a subtle accent dot + primary text when active instead of a competing full pill,
 * keeping top-level navigation hierarchy unmistakable.
 */
@Composable
private fun SidebarQuickItem(
    title: String,
    icon: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 40.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FilewayIcon(
            icon,
            null,
            Modifier.size(19.dp),
            tint = if (selected) colors.primary else colors.onSurfaceVariant,
        )
        Text(
            title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) colors.primary else colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (selected) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(colors.primary),
            )
        }
    }
}

/**
 * Hardware keyboard shortcut modifier for tablet + keyboard productivity.
 * Only handles non-typing navigation/action chords so text inputs are never intercepted.
 */
fun Modifier.filewayHardwareShortcuts(
    onSearch: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onToggleFullscreen: (() -> Unit)? = null,
    onMovePrevious: (() -> Unit)? = null,
    onMoveNext: (() -> Unit)? = null,
    onOpenSelected: (() -> Unit)? = null,
): Modifier = onPreviewKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    val ctrlOrMeta = event.isCtrlPressed || event.isMetaPressed
    when {
        ctrlOrMeta && event.key == Key.F && onSearch != null -> {
            onSearch(); true
        }
        event.key == Key.Escape && onBack != null -> {
            onBack(); true
        }
        event.key == Key.F11 && onToggleFullscreen != null -> {
            onToggleFullscreen(); true
        }
        ctrlOrMeta && event.key == Key.DirectionUp && onMovePrevious != null -> {
            onMovePrevious(); true
        }
        ctrlOrMeta && event.key == Key.DirectionDown && onMoveNext != null -> {
            onMoveNext(); true
        }
        ctrlOrMeta && event.key == Key.Enter && onOpenSelected != null -> {
            onOpenSelected(); true
        }
        else -> false
    }
}
