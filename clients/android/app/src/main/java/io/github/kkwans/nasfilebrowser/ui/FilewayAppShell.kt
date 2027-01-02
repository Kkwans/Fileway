package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.app.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.data.AppTheme
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTopAppBar
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayExpandedRail
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayNavigationRail
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayDetailFullscreenOwner
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayHasSideRail
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletLayoutStore
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletSidebarStyle
import io.github.kkwans.nasfilebrowser.ui.adaptive.dismissEmbeddedViewersForSwitch
import io.github.kkwans.nasfilebrowser.ui.adaptive.filewayHardwareShortcuts
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import dev.chrisbanes.haze.blur.hazeBlur

internal val LocalFilewayPageActive = staticCompositionLocalOf { true }
internal val LocalSkipBottomNavigation = staticCompositionLocalOf { false }
internal val LocalFilewayBottomBarClearance = staticCompositionLocalOf { 0.dp }

@Composable
internal fun filewayContentBottomClearance(): androidx.compose.ui.unit.Dp =
    maxOf(
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        LocalFilewayBottomBarClearance.current,
    )
internal val LocalFilewayDrawer = staticCompositionLocalOf<() -> Unit> { {} }
internal val LocalFilewayBack = staticCompositionLocalOf<(() -> Unit)?> { null }
internal val LocalFilewaySessionModel = staticCompositionLocalOf<ClientModel?> { null }
internal val LocalFilewayDarkCanvasOwner = staticCompositionLocalOf<(Any, Boolean) -> Unit> { { _, _ -> } }

/** Drawer chrome exists only around library pages, never around a native content surface. */
@Composable
internal fun FilewayAppShell(
    model: ClientModel,
    state: ClientState,
    onBack: () -> Unit,
    openSettings: (ClientDestination) -> Unit,
    content: @Composable (ClientMainDestination?) -> Unit,
) {
    val appearance by model.appearance.state.collectAsStateWithLifecycle()
    val network by model.networkState.collectAsStateWithLifecycle()
    val windowLayout = LocalFilewayWindowLayout.current
    val tabletConfig = LocalTabletLayoutConfig.current
    val context = LocalContext.current
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val navigationPulse = remember { mutableStateOf("" to 0) }
    val glass = rememberHazeState()
    val glassActive = drawer.isOpen || drawer.targetValue == DrawerValue.Open
    val glassStyle = filewayDrawerGlassStyle()
    val isMediaCenter = state.connected && state.destination.main == ClientMainDestination.MEDIA && !state.searchDisplayed
    val gestures = !windowLayout.useNavigationRail && state.destination.main != null && !isMediaCenter && !state.searchDisplayed
    val openTvControl = LocalOpenTvControl.current
    val canExpandSidebar = tabletConfig.canToggleExpandedSidebar(windowLayout)
    var largeRailExpanded by remember(windowLayout.windowClass, tabletConfig.sidebarStyle, tabletConfig.resetRevision) {
        mutableStateOf(
            when (tabletConfig.sidebarStyle) {
                TabletSidebarStyle.RAIL -> false
                TabletSidebarStyle.EXPANDED -> canExpandSidebar
                TabletSidebarStyle.AUTO -> if (canExpandSidebar) {
                    TabletLayoutStore.readLargeRailExpanded(context, defaultExpanded = tabletConfig.defaultSidebarExpanded(windowLayout))
                } else {
                    false
                }
            },
        )
    }
    val parentFullscreenOwner = LocalFilewayDetailFullscreenOwner.current
    val localFullscreenOwners = remember { mutableStateMapOf<Any, Unit>() }
    val registerFullscreen = remember(parentFullscreenOwner) {
        { owner: Any, active: Boolean ->
            if (active) localFullscreenOwners[owner] = Unit else localFullscreenOwners.remove(owner)
            parentFullscreenOwner(owner, active)
        }
    }
    val detailFullscreen = localFullscreenOwners.isNotEmpty()
    val useRailBranch = windowLayout.useNavigationRail && state.connected && !isMediaCenter
    val showSideRail = useRailBranch && !detailFullscreen
    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .filewayHardwareShortcuts(
                onSearch = if (state.connected && !isMediaCenter && !state.searchDisplayed) model::openSearch else null,
                onBack = if (drawer.isOpen) { { scope.launch { drawer.close() } } } else null,
            ),
    ) {
        val drawerWidth = minOf(320.dp, (maxWidth - 56.dp).coerceAtLeast(0.dp))
        ModalNavigationDrawer(
            drawerState = drawer,
            // Disabling edge-opening must not disable the open drawer's scrim
            // or its closing swipe on Settings/search/media pages.
            gesturesEnabled = gestures || drawer.isOpen || drawer.targetValue == DrawerValue.Open,
            drawerContent = {
                val drawerShape = RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp)
                ModalDrawerSheet(Modifier.width(drawerWidth).clip(drawerShape)
                    .then(if (glassActive) Modifier.hazeBlur(HazeInput.Sources(glass), glassStyle) else Modifier)
                    .filewayGlassFrame(drawerShape), drawerShape = drawerShape,
                    drawerContainerColor = Color.Transparent, drawerTonalElevation = 0.dp) {
                    var navigating by remember { mutableStateOf(false) }
                    fun navigate(action: () -> Unit) {
                        if (navigating) return
                        navigating = true
                        scope.launch {
                            try {
                                drawer.close()
                                dismissEmbeddedViewersForSwitch(model)
                                action()
                            } finally {
                                navigating = false
                            }
                        }
                    }
                    Column(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                            FilewayDrawerAccount(state, network, enabled = !navigating,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                navigate { openSettings(ClientDestination.SETTINGS) }
                            }
                            FilewayDrawerItem("连接 TV", Art.drawable.fileway_ic_cast) { navigate(openTvControl) }
                    FilewayDrawerItem("本机文件", R.drawable.ic_folder, state.tab == "local-files") { navigate(model::openLocalDeviceBrowser) }
                            if (!state.connected) {
                                FilewayDrawerItem("连接服务器", R.drawable.ic_server) { navigate(model::showConnection) }
                            }
                            if (state.connected) {
                                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                                RecentSection.entries.forEach { section ->
                                    FilewayDrawerItem(section.label, if (section == RecentSection.PLAYBACK) R.drawable.ic_playlist_play else R.drawable.ic_nav_history_077,
                                        state.tab == "recent" && state.recentSection == section) {
                                        navigate { model.navigateMain(ClientMainDestination.RECENT); model.recentSection(section) }
                                    }
                                }
                                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                                listOf(Triple(LibrarySection.FAVORITES, "收藏", R.drawable.ic_bookmark),
                                    Triple(LibrarySection.TAGS, "标签", R.drawable.ic_tag),
                                    Triple(LibrarySection.TRASH, "回收站", R.drawable.ic_trash),
                                    Triple(LibrarySection.TOOLS, "存储工具", R.drawable.ic_storage)).forEach { (section, title, icon) ->
                                    FilewayDrawerItem(title, icon, state.tab == "library" && state.librarySection == section) {
                                        navigate { model.navigateMain(ClientMainDestination.LIBRARY); model.librarySection(section) }
                                    }
                                }
                                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                                TaskCenterSection.entries.forEach { section ->
                                    val icon = when (section) {
                                        TaskCenterSection.DOWNLOADS -> R.drawable.ic_download
                                        TaskCenterSection.UPLOADS -> R.drawable.ic_upload
                                        TaskCenterSection.BACKGROUND -> R.drawable.ic_tasks
                                        TaskCenterSection.HISTORY -> R.drawable.ic_history
                                    }
                                    FilewayDrawerItem(section.label, icon, state.destination.main == ClientMainDestination.TASKS && state.taskCenterSection == section) {
                                        navigate { model.navigateMain(ClientMainDestination.TASKS); model.taskCenterSection(section) }
                                    }
                                }
                            } else {
                                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                                FilewayDrawerItem("下载文件", R.drawable.ic_download) { navigate(model::openDownloads) }
                            }
                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                            FilewayDrawerItem("缓存图片管理", R.drawable.ic_image, state.tab == "cache-images") { navigate { model.tab("cache-images") } }
                            if (state.connected) {
                                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                                FilewayDrawerItem("账户设置", R.drawable.ic_person) { navigate { model.tab("account") } }
                                if (state.permissions.admin) {
                                    FilewayDrawerItem("用户管理", R.drawable.ic_person) { navigate { model.tab("admin-users") } }
                                    FilewayDrawerItem("全局设置", R.drawable.ic_settings) { navigate { model.tab("server-settings") } }
                                }
                                if (state.permissions.execute) FilewayDrawerItem("命令", R.drawable.ic_terminal) { navigate(model::openShell) }
                            }
                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                            FilewayDrawerItem("更新", R.drawable.ic_update, state.tab == "updates") { navigate(model::openUpdates) }
                            FilewayDrawerItem("关于栖卷 · Fileway", R.drawable.ic_info, state.tab == "about") {
                                navigate { openSettings(ClientDestination.ABOUT) }
                            }
                        }
                        HorizontalDivider()
                        // ModalDrawerSheet already owns the system-bar insets.
                        Row(Modifier.fillMaxWidth().padding(12.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppTheme.entries.forEach { mode ->
                                val label = when (mode) { AppTheme.SYSTEM -> "系统"; AppTheme.LIGHT -> "浅色"; AppTheme.DARK -> "深色" }
                                val icon = when (mode) { AppTheme.SYSTEM -> R.drawable.ic_theme_system; AppTheme.LIGHT -> R.drawable.ic_theme_light; AppTheme.DARK -> R.drawable.ic_theme_dark }
                                val chosen = appearance.theme == mode
                                Surface(Modifier.weight(1f).heightIn(min = 56.dp).clip(MaterialTheme.shapes.medium)
                                    .selectable(chosen, enabled = appearance.loaded && !appearance.saving, role = Role.RadioButton) { model.appearance.save(mode) }
                                    .semantics { contentDescription = if (mode == AppTheme.SYSTEM) "跟随系统主题" else "${label}主题" },
                                    shape = MaterialTheme.shapes.medium,
                                    color = if (chosen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent) {
                                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                                        FilewayIcon(icon, null, Modifier.size(22.dp), tint = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(label, style = MaterialTheme.typography.labelSmall, color = if (chosen) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            },
        ) {
            Box(Modifier.fillMaxSize().hazeSource(glass)) {
            CompositionLocalProvider(
                LocalFilewayHazeState provides glass,
                LocalFilewayNavigationPulse provides navigationPulse,
                LocalFilewayDrawer provides { scope.launch { drawer.open() }; Unit },
                LocalFilewayBack provides onBack,
                LocalFilewaySessionModel provides model,
                LocalFilewayHasSideRail provides showSideRail,
                LocalFilewayDetailFullscreenOwner provides registerFullscreen,
            ) {
                if (isMediaCenter) {
                    CompositionLocalProvider(LocalSkipBottomNavigation provides true, LocalFilewayPageActive provides true) {
                        content(ClientMainDestination.MEDIA)
                    }
                } else if (useRailBranch) {
                    val destination = state.destination.main
                    Row(Modifier.fillMaxSize()) {
                        if (!detailFullscreen) {
                            if (canExpandSidebar && largeRailExpanded) {
                                FilewayExpandedRail(
                                    model = model,
                                    state = state,
                                    onCollapse = {
                                        largeRailExpanded = false
                                        TabletLayoutStore.saveLargeRailExpanded(context, false)
                                    },
                                    onOpenTvControl = openTvControl,
                                    openSettings = openSettings,
                                )
                            } else {
                                FilewayNavigationRail(
                                    model = model,
                                    state = state,
                                    canToggleExpand = canExpandSidebar,
                                    onMenuOrExpandClick = {
                                        if (canExpandSidebar) {
                                            largeRailExpanded = true
                                            TabletLayoutStore.saveLargeRailExpanded(context, true)
                                        } else {
                                            scope.launch { drawer.open() }
                                        }
                                    },
                                    onOpenTvControl = openTvControl,
                                    onOpenSettings = {
                                        dismissEmbeddedViewersForSwitch(model)
                                        openSettings(ClientDestination.SETTINGS)
                                    },
                                )
                            }
                        }
                        key("fileway_rail_content_slot") {
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                CompositionLocalProvider(
                                    LocalSkipBottomNavigation provides true,
                                    LocalFilewayPageActive provides true,
                                ) {
                                    content(if (state.searchDisplayed) null else destination)
                                }
                            }
                        }
                    }
                } else if (state.connected && state.destination.main != null && !state.searchDisplayed) {
                    val destination = state.destination.main!!
                    val navAppearance by remember(context) {
                        io.github.kkwans.nasfilebrowser.data.NavBarAppearancePreference.observe(context)
                    }.collectAsStateWithLifecycle()
                    val navHazeState = rememberHazeState()
                    val navBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    val bottomClearance = (if (navAppearance.navBarStyle == io.github.kkwans.nasfilebrowser.data.FilewayNavBarStyle.FLOATING_PILL) 88.dp else 68.dp) + navBottomInset
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().hazeSource(navHazeState)) {
                            CompositionLocalProvider(
                                LocalSkipBottomNavigation provides true,
                                LocalFilewayPageActive provides true,
                                LocalFilewayBottomBarClearance provides bottomClearance,
                            ) { content(destination) }
                        }
                        ClientNavigation(
                            model = model,
                            selected = destination.route,
                            activeOverride = destination,
                            hazeState = navHazeState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                } else CompositionLocalProvider(LocalSkipBottomNavigation provides (!state.connected || windowLayout.useNavigationRail)) { content(null) }
            }
            }
        }
    }
}

@Composable
private fun FilewayDrawerItem(title: String, icon: Int, selected: Boolean = false, onClick: () -> Unit) {
    NavigationDrawerItem(
        colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            unselectedContainerColor = Color.Transparent, selectedIconColor = MaterialTheme.colorScheme.primary, selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer),
        label = { Text(title, style = MaterialTheme.typography.bodyMedium) }, selected = selected, onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        icon = { FilewayIcon(icon, null, Modifier.size(22.dp)) },
        modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp),
    )
}

@Composable
internal fun FilewayPageHeader(title: String, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val openDrawer = LocalFilewayDrawer.current
    val model = LocalFilewaySessionModel.current
    val hasSideRail = LocalFilewayHasSideRail.current
    Column(Modifier.fillMaxWidth()) {
        if (hasSideRail) {
            FilewayTopAppBar(title, subtitle, leadingIcon = null, actions = actions)
        } else {
            FilewayTopAppBar(title, subtitle, R.drawable.ic_menu, "打开导航菜单", openDrawer, actions = actions)
        }
        model?.let { FilewaySessionNotice(it) }
    }
}
