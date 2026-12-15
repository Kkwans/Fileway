package io.github.kkwans.nasfilebrowser.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.BuildConfig
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.ClientState
import io.github.kkwans.nasfilebrowser.app.ClientDestination
import io.github.kkwans.nasfilebrowser.app.ClientMainDestination
import io.github.kkwans.nasfilebrowser.app.destination
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayGroupedOptionRow
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayRadius
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySelectionRow
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySwitch
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTopAppBar
import io.github.kkwans.nasfilebrowser.ui.designsystem.filewaySelectionColors
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.data.AppTheme
import io.github.kkwans.nasfilebrowser.data.BackendKind
import io.github.kkwans.nasfilebrowser.data.ConnectionMode
import io.github.kkwans.nasfilebrowser.data.PlayerHudCorner
import io.github.kkwans.nasfilebrowser.data.PlayerHudMode
import io.github.kkwans.nasfilebrowser.data.PlayerHudSettings
import io.github.kkwans.nasfilebrowser.core.NetworkState
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalPredictiveBackEnabled
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig
import io.github.kkwans.nasfilebrowser.ui.adaptive.PredictiveBackPreferences
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletContentDensity
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletLayoutConfig
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletLayoutPreferences
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletLayoutStore
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletSidebarStyle
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletSplitMode
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletSplitPreset
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletVideoTapBehavior
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaCenterThemeMode
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaThemePreference
import io.github.kkwans.nasfilebrowser.update.UpdatePolicy
import kotlinx.coroutines.launch

/** Compatibility boundary: every library page now inherits the single application theme. */
@Composable internal fun LibraryTheme(content: @Composable () -> Unit) = content()

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ClientNavigation(model: ClientModel, selected: String, activeOverride: ClientMainDestination? = null) {
    if (LocalSkipBottomNavigation.current) return
    val state by model.state.collectAsStateWithLifecycle()
    val active = activeOverride ?: state.destination.main ?: ClientDestination.forRoute(selected)?.main
    val navigationPulse = LocalFilewayNavigationPulse.current
    val labelStyle = MaterialTheme.typography.labelMedium
    val canvasColor = MaterialTheme.colorScheme.background
    CompositionLocalProvider(LocalFilewayIconFamily provides FilewayIconFamily.MATERIAL_ROUNDED, LocalRippleConfiguration provides null) {
        Surface(
            color = canvasColor,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            NavigationBar(
                containerColor = Color.Transparent,
                tonalElevation = 0.dp,
                windowInsets = WindowInsets(0, 0, 0, 0),
                modifier = Modifier
                    .navigationBarsPadding()
                    .height(68.dp),
            ) {
                listOf(
                    Triple(ClientMainDestination.FILES, "文件", R.drawable.ic_nav_files_077),
                    Triple(ClientMainDestination.RECENT, "最近", R.drawable.ic_nav_history_077),
                    Triple(ClientMainDestination.MEDIA, "影视", R.drawable.ic_video),
                    Triple(ClientMainDestination.LIBRARY, "资料", R.drawable.ic_library),
                    Triple(ClientMainDestination.TASKS, "任务", R.drawable.ic_tasks),
                ).forEach { (tab, label, icon) ->
                    NavigationBarItem(
                        selected = active == tab,
                        onClick = {
                            navigationPulse?.let { it.value = tab.name to (it.value.second + 1) }
                            model.navigateMain(tab)
                        },
                        modifier = Modifier.semantics { contentDescription = "${label}导航" },
                        icon = {
                            FilewayIcon(
                                icon,
                                null,
                                Modifier.size(24.dp),
                                eventKey = if (active == tab && navigationPulse?.value?.first == tab.name) navigationPulse.value.second else 0,
                            )
                        },
                        label = { Text(label, style = labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = Color.Transparent,
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SettingsScreen(model: ClientModel, state: ClientState, openAbout: Boolean = false, onBack: () -> Unit = { model.back() }) {
    var profileDetails by remember { mutableStateOf(false) }
    var licenses by remember { mutableStateOf(false) }
    var repositoryError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    var networkDetails by remember { mutableStateOf(false) }
    val network by model.networkState.collectAsStateWithLifecycle()
    val supportsPictureInPicture = LocalPlayerPictureInPicture.current?.supported == true
    val windowLayout = LocalFilewayWindowLayout.current
    val tabletConfig = LocalTabletLayoutConfig.current
    val predictiveBackEnabled = LocalPredictiveBackEnabled.current
    var activeCategory by remember(state.connected, openAbout) {
        mutableStateOf(
            when {
                openAbout -> "about"
                state.connected -> "account"
                else -> "appearance"
            }
        )
    }
    LaunchedEffect(openAbout) {
        if (openAbout) activeCategory = "about"
    }
    val singlePaneListState = rememberLazyListState()
    LaunchedEffect(openAbout, windowLayout.useDualPane) {
        if (openAbout && !windowLayout.useDualPane) {
            singlePaneListState.animateScrollToItem(singlePaneListState.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1)
        }
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val skipBottomNav = LocalSkipBottomNavigation.current
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        bottomBar = { ClientNavigation(model, "settings") },
        topBar = {
            if (!windowLayout.useDualPane || !state.connected) {
                Column(Modifier.statusBarsPadding()) {
                    if (state.connected) FilewayPageHeader("我的")
                    else FilewayTopAppBar("本机设置", leadingIcon = R.drawable.ic_arrow_back, leadingDescription = "返回连接页面", onLeadingClick = onBack)
                    if (windowLayout.useDualPane) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
            }
        }) { insets ->
        if (windowLayout.useDualPane) {
            val splitState = rememberFilewaySplitWorkspaceState(
                sceneKey = "settings",
                spec = SplitPaneSpec(defaultRatio = 0.27f, minLeftDp = 248f, minRightDp = 400f),
            )
            val categoryGroups = remember(state.connected, state.permissions.admin, state.permissions.execute) {
                buildList {
                    add(
                        "连接与管理" to buildList {
                            if (state.connected) add(Triple("account", "服务器与账户", R.drawable.ic_server))
                            add(Triple("network", "应用内 Tailscale", R.drawable.ic_network))
                            if (state.connected && (state.permissions.admin || state.permissions.execute)) {
                                add(Triple("admin", "服务器管理", R.drawable.ic_config))
                            }
                        }
                    )
                    add(
                        "体验与存储" to listOf(
                            Triple("appearance", "外观与平板布局", R.drawable.ic_theme_system),
                            Triple("playback_cache", "播放与本机缓存", R.drawable.ic_pip),
                        )
                    )
                    add(
                        "应用" to listOf(
                            Triple("about", "更新与关于", R.drawable.ic_update),
                        )
                    )
                }
            }
            val categories = categoryGroups.flatMap { it.second }
            if (categories.none { it.first == activeCategory }) {
                activeCategory = categories.first().first
            }
            val sidebarColors = MaterialTheme.colorScheme
            val lightSidebar = sidebarColors.surface.luminance() > 0.5f
            FilewaySplitWorkspace(
                state = splitState,
                modifier = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets),
                listPane = {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = if (lightSidebar) Color(0xFFF1F4F9) else Color(0xFF101521),
                    ) {
                        LazyColumn(
                            Modifier.fillMaxSize().semantics { contentDescription = "设置分类" },
                            contentPadding = PaddingValues(start = 12.dp, top = 16.dp, end = 12.dp, bottom = 16.dp + navBottom),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (state.connected) {
                                item(key = "sidebar-title") {
                                    Text(
                                        "设置",
                                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = sidebarColors.onSurface,
                                        modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 10.dp),
                                    )
                                }
                            }
                            categoryGroups.forEachIndexed { groupIdx, (groupTitle, itemsInGroup) ->
                                item(key = "header/$groupTitle") {
                                    Text(
                                        groupTitle,
                                        modifier = Modifier.padding(
                                            start = 12.dp,
                                            top = if (groupIdx == 0) 2.dp else 12.dp,
                                            bottom = 4.dp,
                                        ),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = sidebarColors.onSurfaceVariant.copy(alpha = 0.80f),
                                    )
                                }
                                items(itemsInGroup.size, key = { itemsInGroup[it].first }) { idx ->
                                    val (key, title, icon) = itemsInGroup[idx]
                                    val selected = activeCategory == key
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .selectable(selected = selected, role = Role.Tab) { activeCategory = key },
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (selected) {
                                            sidebarColors.primary.copy(alpha = if (lightSidebar) 0.12f else 0.18f)
                                        } else {
                                            Color.Transparent
                                        },
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(11.dp),
                                        ) {
                                            FilewayIcon(
                                                icon,
                                                null,
                                                Modifier.size(20.dp),
                                                tint = if (selected) sidebarColors.primary else sidebarColors.onSurfaceVariant,
                                            )
                                            Text(
                                                title,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                ),
                                                color = if (selected) sidebarColors.primary else sidebarColors.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                detailPane = {
                    LazyColumn(
                        Modifier.fillMaxSize().semantics { contentDescription = "设置内容" },
                        contentPadding = PaddingValues(start = 28.dp, top = 20.dp, end = 28.dp, bottom = 24.dp + navBottom),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                            when (activeCategory) {
                                "account" -> if (state.connected) {
                                    item {
                                        AccountSettingsGroup(model = model, state = state) { profileDetails = true }
                                    }
                                }
                                "appearance" -> {
                                    item {
                                        AppearanceThemeSettingsGroup(model = model)
                                    }
                                    item {
                                        FileListDisplaySettingsGroup(context = context)
                                    }
                                    item {
                                        DirectoryRiskSettingsGroup(context = context)
                                    }
                                    item {
                                        PredictiveBackSettingsGroup(context = context, enabled = predictiveBackEnabled)
                                    }
                                    item {
                                        TabletLayoutCustomizationGroups(context = context, config = tabletConfig)
                                    }
                                }
                                "playback_cache" -> {
                                    item {
                                        VideoPlaybackSettingsGroup(
                                            model = model,
                                            context = context,
                                            supportsPictureInPicture = supportsPictureInPicture,
                                        )
                                    }
                                    item { CacheSettingsPanel(model) { message ->
                                        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                                    } }
                                }
                                "network" -> {
                                    item {
                                        TailscaleSettingsGroup(model = model, network = network)
                                    }
                                }
                                "admin" -> if (state.permissions.admin || state.permissions.execute) {
                                    item {
                                        AdminSettingsGroup(model = model, state = state, compact = false)
                                    }
                                }
                                else -> {
                                    item(key = "embedded-updates") {
                                        EmbeddedAppUpdatesSection(model)
                                    }
                                    item(key = "about-card") {
                                        AboutFilewayCard(
                                            repositoryError = repositoryError,
                                            onOpenRepository = {
                                                try {
                                                    context.startActivity(
                                                        Intent(Intent.ACTION_VIEW, Uri.parse(UpdatePolicy.REPOSITORY))
                                                            .addCategory(Intent.CATEGORY_BROWSABLE)
                                                    )
                                                    repositoryError = null
                                                } catch (_: ActivityNotFoundException) {
                                                    repositoryError = "没有可打开链接的浏览器"
                                                } catch (_: SecurityException) {
                                                    repositoryError = "系统未允许打开浏览器，请稍后重试"
                                                }
                                            },
                                            onOpenLicenses = { licenses = true },
                                        )
                                    }
                                }
                            }
                            state.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
                        }
                },
            )
        } else Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 840.dp).fillMaxSize().semantics { contentDescription = "设置内容" },
                state = singlePaneListState,
                contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 24.dp + if (skipBottomNav) navBottom else 0.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.connected) item {
                    AccountSettingsGroup(model = model, state = state) { profileDetails = true }
                }
                item {
                    VideoPlaybackSettingsGroup(
                        model = model,
                        context = context,
                        supportsPictureInPicture = supportsPictureInPicture,
                    )
                }
                item { CacheSettingsPanel(model) { message ->
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                } }
                item {
                    AppearanceThemeSettingsGroup(model = model)
                }
                item {
                    FileListDisplaySettingsGroup(context = context)
                }
                item {
                    DirectoryRiskSettingsGroup(context = context)
                }
                item {
                    SettingsGroup("网络连接") {
                        SettingsAction("应用内 Tailscale", network.label, R.drawable.ic_network) { networkDetails = true }
                    }
                }
                item {
                    PredictiveBackSettingsGroup(context = context, enabled = predictiveBackEnabled)
                }
                if (!windowLayout.isCompact) item {
                    TabletLayoutCustomizationGroups(context = context, config = tabletConfig)
                }
                if (state.permissions.admin || state.permissions.execute) item {
                    AdminSettingsGroup(model = model, state = state, compact = windowLayout.isCompact)
                }
                item(key = "about_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        EmbeddedAppUpdatesSection(model)
                        AboutFilewayCard(
                            repositoryError = repositoryError,
                            onOpenRepository = {
                                try {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(UpdatePolicy.REPOSITORY))
                                            .addCategory(Intent.CATEGORY_BROWSABLE)
                                    )
                                    repositoryError = null
                                } catch (_: ActivityNotFoundException) {
                                    repositoryError = "没有可打开链接的浏览器"
                                } catch (_: SecurityException) {
                                    repositoryError = "系统未允许打开浏览器，请稍后重试"
                                }
                            },
                            onOpenLicenses = { licenses = true },
                        )
                    }
                }
                state.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            }
        }
    }
    if (networkDetails) FileOperationSheet("应用内 Tailscale", { networkDetails = false }) {
        Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState())) { NetworkSection(model) }
    }
    if (profileDetails) FileOperationSheet("服务器档案", { profileDetails = false }) {
        Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(state.profile?.name.orEmpty()); Text(state.profile?.address.orEmpty()); Text("服务类型：${if (state.profile?.backend == BackendKind.WINDOWS) "Windows" else "NAS"}"); Text("账号：${state.accountName}")
            Text(if (state.profile?.network == ConnectionMode.TAILNET) "连接方式：内嵌 Tailscale" else "连接方式：直接连接")
        }
    }
    if (licenses) FilewayLicensesSheet { licenses = false }

}

@Composable
private fun AboutFilewayCard(
    repositoryError: String?,
    onOpenRepository: () -> Unit,
    onOpenLicenses: () -> Unit,
) {
    SettingsGroup("关于栖卷 · Fileway") {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    FilewayIcon(R.drawable.ic_info, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "栖卷 · Fileway ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        "构建 ${BuildConfig.VERSION_CODE} · 原生 Android · GPL-3.0",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            SettingsAction(
                "GitHub 开源仓库",
                "Kkwans/Fileway",
                R.drawable.ic_github_repo,
                action = onOpenRepository,
            )
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            SettingsAction(
                "鸣谢与许可证",
                "开源组件与第三方许可声明",
                R.drawable.ic_license_doc,
                action = onOpenLicenses,
            )
            repositoryError?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun VideoPlaybackSettingsGroup(
    model: ClientModel,
    context: android.content.Context,
    supportsPictureInPicture: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val autoPip by model.playbackPreferences.autoPictureInPicture.collectAsStateWithLifecycle()
    val hudSettings by model.playbackPreferences.hudSettings.collectAsStateWithLifecycle()
    val preferenceScope = rememberCoroutineScope()

    fun saveHud(next: PlayerHudSettings) {
        preferenceScope.launch {
            try {
                model.playbackPreferences.saveHudSettings(next)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                android.widget.Toast.makeText(context, "无法保存画面信息设置，请重试", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    SettingsGroup("视频播放") {
        if (supportsPictureInPicture) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = autoPip,
                        role = Role.Switch,
                        onValueChange = { enabled ->
                            preferenceScope.launch {
                                try {
                                    model.playbackPreferences.saveAutoPictureInPicture(enabled)
                                } catch (error: Exception) {
                                    if (error is kotlinx.coroutines.CancellationException) throw error
                                    android.widget.Toast.makeText(context, "无法保存画中画设置，请重试", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                    .heightIn(min = 58.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingsIconBadge(R.drawable.ic_pip)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("离开应用时自动画中画", style = MaterialTheme.typography.bodyMedium)
                    Text("仅在视频正在播放时开启", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                FilewaySwitch(checked = autoPip, onCheckedChange = null)
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.45f))
        }

        HudModeSelectorBlock(
            title = "实时加载速度",
            mode = hudSettings.speedMode,
            corner = hudSettings.speedCorner,
            summaryOf = { mode ->
                when (mode) {
                    PlayerHudMode.OFF -> "不显示速率"
                    PlayerHudMode.WITH_CONTROLS -> "随顶栏显示"
                    PlayerHudMode.ALWAYS -> "角落常驻显示"
                }
            },
            onSelectMode = { mode ->
                saveHud(hudSettings.copy(speedMode = mode))
            },
            onSelectCorner = { corner ->
                val adjustedClockCorner = if (hudSettings.clockCorner == corner) {
                    if (corner == PlayerHudCorner.TOP_START) PlayerHudCorner.TOP_END else PlayerHudCorner.TOP_START
                } else {
                    hudSettings.clockCorner
                }
                saveHud(hudSettings.copy(speedCorner = corner, clockCorner = adjustedClockCorner))
            },
        )

        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.45f))

        HudModeSelectorBlock(
            title = "画面时间显示",
            mode = hudSettings.clockMode,
            corner = hudSettings.clockCorner,
            summaryOf = { mode ->
                when (mode) {
                    PlayerHudMode.OFF -> "不显示时间"
                    PlayerHudMode.WITH_CONTROLS -> "随顶栏显示"
                    PlayerHudMode.ALWAYS -> "角落常驻显示"
                }
            },
            onSelectMode = { mode ->
                saveHud(hudSettings.copy(clockMode = mode))
            },
            onSelectCorner = { corner ->
                val adjustedSpeedCorner = if (hudSettings.speedCorner == corner) {
                    if (corner == PlayerHudCorner.TOP_START) PlayerHudCorner.TOP_END else PlayerHudCorner.TOP_START
                } else {
                    hudSettings.speedCorner
                }
                saveHud(hudSettings.copy(clockCorner = corner, speedCorner = adjustedSpeedCorner))
            },
        )
    }
}

@Composable
private fun HudModeSelectorBlock(
    title: String,
    mode: PlayerHudMode,
    corner: PlayerHudCorner,
    summaryOf: (PlayerHudMode) -> String,
    onSelectMode: (PlayerHudMode) -> Unit,
    onSelectCorner: (PlayerHudCorner) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Max).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PlayerHudMode.entries.forEach { option ->
                val selected = mode == option
                TabletOptionTile(
                    title = option.label,
                    subtitle = summaryOf(option),
                    selected = selected,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    singleLineSubtitle = true,
                    onClick = { onSelectMode(option) },
                )
            }
        }
        if (mode == PlayerHudMode.ALWAYS) {
            HudCornerSelectorRow(
                selectedCorner = corner,
                onSelectCorner = onSelectCorner,
            )
        }
    }
}

@Composable
private fun HudCornerSelectorRow(
    selectedCorner: PlayerHudCorner,
    onSelectCorner: (PlayerHudCorner) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "常驻位置",
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        Row(
            Modifier.weight(1f).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PlayerHudCorner.entries.forEach { corner ->
                val selected = selectedCorner == corner
                val selectionColors = filewaySelectionColors(
                    selected = false,
                    focused = selected,
                    unselectedColor = colors.surfaceContainer.copy(alpha = 0.55f),
                )
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(FilewayRadius.medium))
                        .selectable(selected = selected, role = Role.RadioButton) { onSelectCorner(corner) },
                    shape = RoundedCornerShape(FilewayRadius.medium),
                    color = selectionColors.containerColor,
                    border = if (selected) {
                        BorderStroke(1.5.dp, colors.primary)
                    } else {
                        selectionColors.border ?: BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.5f))
                    },
                ) {
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            corner.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (selected) colors.primary else colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountSettingsGroup(
    model: ClientModel,
    state: ClientState,
    onOpenProfile: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val initial = state.accountName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "F"
    val backendLabel = if (state.profile?.backend == BackendKind.WINDOWS) "Windows" else "NAS"
    val networkLabel = if (state.profile?.network == ConnectionMode.TAILNET) "内嵌 Tailscale" else "直接连接"
    SettingsGroup("当前服务器与账户") {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.size(44.dp)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(colors.primary.copy(alpha = 0.14f))
                        .border(0.5.dp, colors.primary.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        initial,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.primary,
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF10B981))
                        .border(1.5.dp, colors.surface, CircleShape),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    state.accountName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    state.profile?.name.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(backendLabel, networkLabel).forEach { tag ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.surfaceContainerHigh,
                            border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.5f)),
                        ) {
                            Text(
                                tag,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.45f))
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Max).padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AccountActionTile(
                title = "切换登录",
                subtitle = "切换服务器或账号",
                icon = R.drawable.ic_server,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onClick = model::disconnect,
            )
            AccountActionTile(
                title = "退出登录",
                subtitle = "清除凭据，保留档案",
                icon = R.drawable.ic_logout,
                tint = colors.error,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onClick = model::signOut,
            )
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.45f))
        SettingsAction("账户安全", "当前账号与密码", R.drawable.ic_lock) { model.tab("account") }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.45f))
        SettingsAction("服务器档案", "$backendLabel · $networkLabel", R.drawable.ic_storage, action = onOpenProfile)
    }
}

@Composable
private fun AccountActionTile(
    title: String,
    subtitle: String,
    icon: Int,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(FilewayRadius.medium))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(FilewayRadius.medium),
        color = colors.surfaceContainer.copy(alpha = 0.55f),
        border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilewayIcon(icon, null, Modifier.size(20.dp), tint = tint)
            Text(
                title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TailscaleSettingsGroup(
    model: ClientModel,
    network: NetworkState,
) {
    val colors = MaterialTheme.colorScheme
    val dotColor = when {
        network.connected -> Color(0xFF10B981)
        network.state == "Error" -> colors.error
        network.state == "Starting" || network.state.startsWith("Needs") -> Color(0xFFF59E0B)
        else -> colors.outlineVariant
    }
    SettingsGroup("应用内 Tailscale") {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "连接状态 · ${network.label}",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                )
                Text(
                    if (network.ips.isNotEmpty()) "虚拟 IP：${network.ips.joinToString(" · ")}"
                    else "无需系统 VPN，直接穿透访问内网服务器",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.45f))
        Box(Modifier.fillMaxWidth().padding(12.dp)) {
            NetworkSection(model)
        }
    }
}

@Composable
private fun AdminSettingsGroup(
    model: ClientModel,
    state: ClientState,
    compact: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    SettingsGroup("服务器管理") {
        if (compact) {
            if (state.permissions.admin) {
                SettingsAction("用户管理", "账号、权限与访问规则", R.drawable.ic_person) { model.tab("admin-users") }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.45f))
                SettingsAction("服务器全局设置", "影响所有用户的配置与默认策略", R.drawable.ic_storage) { model.tab("server-settings") }
            }
            if (state.permissions.execute) {
                if (state.permissions.admin) {
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.45f))
                }
                SettingsAction("服务器命令", "在当前目录运行允许的单条命令", R.drawable.ic_code, action = model::openShell)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Max).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.permissions.admin) {
                    AdminActionTile(
                        title = "用户管理",
                        subtitle = "账号、权限与访问规则",
                        icon = R.drawable.ic_person,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onClick = { model.tab("admin-users") },
                    )
                    AdminActionTile(
                        title = "服务器全局设置",
                        subtitle = "配置与默认策略",
                        icon = R.drawable.ic_storage,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onClick = { model.tab("server-settings") },
                    )
                }
                if (state.permissions.execute) {
                    AdminActionTile(
                        title = "服务器命令",
                        subtitle = "运行允许的单条命令",
                        icon = R.drawable.ic_code,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onClick = model::openShell,
                    )
                }
            }
        }
    }
}

@Composable
private fun AdminActionTile(
    title: String,
    subtitle: String,
    icon: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(FilewayRadius.medium))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(FilewayRadius.medium),
        color = colors.surfaceContainer.copy(alpha = 0.55f),
        border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilewayIcon(icon, null, Modifier.size(20.dp), tint = colors.primary)
            Text(
                title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AppearanceThemeSettingsGroup(model: ClientModel) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val appearance by model.appearance.state.collectAsStateWithLifecycle()
    val mediaThemeMode by remember(context) { MediaThemePreference.observe(context) }.collectAsStateWithLifecycle()
    val themeEnabled = appearance.loaded && !appearance.saving
    SettingsGroup("外观主题") {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("全局主题", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Max).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AppTheme.entries.forEach { mode ->
                        val selected = appearance.theme == mode
                        ThemePreviewOptionCard(
                            mode = mode,
                            selected = selected,
                            enabled = themeEnabled,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = { model.appearance.save(mode) },
                        )
                    }
                }
                appearance.error?.let { message ->
                    Text(message, color = colors.error, style = MaterialTheme.typography.bodySmall)
                    if (!appearance.loaded) FilewayTextButton(onClick = model.appearance::reload) { Text("重试读取") }
                }
            }

            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("影视中心主题", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Max).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MediaCenterThemeMode.entries.forEach { mode ->
                        val selected = mediaThemeMode == mode
                        TabletOptionTile(
                            title = mode.label,
                            subtitle = mode.summary,
                            selected = selected,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = { MediaThemePreference.set(context, mode) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemePreviewOptionCard(
    mode: AppTheme,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val selectionColors = filewaySelectionColors(
        selected = false,
        focused = selected,
        unselectedColor = colors.surfaceContainer.copy(alpha = 0.55f),
    )
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(FilewayRadius.medium))
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            ),
        shape = RoundedCornerShape(FilewayRadius.medium),
        color = selectionColors.containerColor,
        border = if (selected) {
            BorderStroke(1.5.dp, colors.primary)
        } else {
            selectionColors.border ?: BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.5f))
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeMiniaturePreview(
                mode = mode,
                accent = colors.primary,
                outline = colors.outlineVariant,
            )
            Text(
                text = when (mode) {
                    AppTheme.SYSTEM -> "跟随系统"
                    AppTheme.LIGHT -> "浅色纯净"
                    AppTheme.DARK -> "深色沉浸"
                },
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (selected) colors.primary else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ThemeMiniaturePreview(
    mode: AppTheme,
    accent: Color,
    outline: Color,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(shape)
            .border(0.5.dp, outline.copy(alpha = 0.55f), shape),
    ) {
        when (mode) {
            AppTheme.LIGHT -> ThemeMiniatureHalf(
                isDark = false,
                accent = accent,
                modifier = Modifier.fillMaxSize(),
            )
            AppTheme.DARK -> ThemeMiniatureHalf(
                isDark = true,
                accent = accent,
                modifier = Modifier.fillMaxSize(),
            )
            AppTheme.SYSTEM -> Row(Modifier.fillMaxSize()) {
                ThemeMiniatureHalf(
                    isDark = false,
                    accent = accent,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                Box(
                    Modifier
                        .width(0.5.dp)
                        .fillMaxHeight()
                        .background(outline.copy(alpha = 0.55f)),
                )
                ThemeMiniatureHalf(
                    isDark = true,
                    accent = accent,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun ThemeMiniatureHalf(
    isDark: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val bg = if (isDark) Color(0xFF0E131F) else Color(0xFFF4F7FB)
    val rail = if (isDark) Color(0xFF151C2C) else Color(0xFFE8EEF6)
    val card = if (isDark) Color(0xFF1C2538) else Color.White
    val line = if (isDark) Color(0xFF34425E) else Color(0xFFD5DDE9)
    Row(
        modifier = modifier.background(bg).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(
            Modifier
                .width(10.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(3.dp))
                .background(rail),
        ) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 4.dp)
                    .size(width = 6.dp, height = 3.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.85f)),
            )
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(3.dp))
                .background(card)
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.58f)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.78f)),
            )
            Box(
                Modifier
                    .fillMaxWidth(0.9f)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(line),
            )
            Box(
                Modifier
                    .fillMaxWidth(0.7f)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(line.copy(alpha = 0.7f)),
            )
        }
    }
}

@Composable
private fun FileListDisplaySettingsGroup(context: android.content.Context) {
    val colors = MaterialTheme.colorScheme
    val mode by remember(context) { FileVisibilityRules.mode(context) }.collectAsStateWithLifecycle()
    val folderColor by remember(context) { FileVisibilityRules.folderColorEnabled(context) }.collectAsStateWithLifecycle()
    SettingsGroup("文件列表显示") {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("系统与隐藏文件", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Max).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FileVisibilityMode.entries.forEach { option ->
                    val selected = mode == option
                    TabletOptionTile(
                        title = option.shortTitle,
                        subtitle = option.shortSummary,
                        selected = selected,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        singleLineSubtitle = true,
                        onClick = { FileVisibilityRules.setMode(context, option) },
                    )
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.45f))
        TabletSwitchRow(
            title = "文件夹颜色区分",
            subtitle = "按标签与目录语义区分普通文件夹颜色",
            checked = folderColor,
            onCheckedChange = { FileVisibilityRules.setFolderColorEnabled(context, it) },
        )
    }
}

@Composable
private fun DirectoryRiskSettingsGroup(context: android.content.Context) {
    val colors = MaterialTheme.colorScheme
    val riskMode by remember(context) { FileVisibilityRules.riskDisplayMode(context) }.collectAsStateWithLifecycle()
    SettingsGroup("目录风险提示") {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("风险标识样式", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Max).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RiskDisplayMode.entries.forEach { option ->
                    RiskOptionTile(
                        option = option,
                        selected = riskMode == option,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onClick = { FileVisibilityRules.setRiskDisplayMode(context, option) },
                    )
                }
            }
        }
    }
}

@Composable
private fun RiskOptionTile(
    option: RiskDisplayMode,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val selectionColors = filewaySelectionColors(
        selected = false,
        focused = selected,
        unselectedColor = colors.surfaceContainer.copy(alpha = 0.55f),
    )
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(FilewayRadius.medium))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(FilewayRadius.medium),
        color = selectionColors.containerColor,
        border = if (selected) {
            BorderStroke(1.5.dp, colors.primary)
        } else {
            selectionColors.border ?: BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.5f))
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    option.shortTitle,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = if (selected) colors.primary else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (option == RiskDisplayMode.OFF) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .border(1.dp, colors.outlineVariant, CircleShape),
                        )
                    } else {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFF59E0B)),
                        )
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFEF4444)),
                        )
                    }
                }
            }
            Text(
                option.shortSummary,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** One category per card; its actions remain full-width selectable rows. */
@Composable internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            Modifier.padding(start = 4.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FilewaySettingsCard(
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "${title}设置分组" },
            content = content,
        )
    }
}

@Composable private fun SettingsIconBadge(icon: Int, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Box(
        modifier = Modifier.size(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        FilewayIcon(icon, null, Modifier.size(20.dp), tint = tint)
    }
}

@Composable internal fun SettingsAction(title: String, subtitle: String, icon: Int, enabled: Boolean = true, navigation: Boolean = true, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = action).heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsIconBadge(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (navigation) FilewayIcon(R.drawable.ic_arrow_forward, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun AppTheme.label() = when (this) {
    AppTheme.SYSTEM -> "跟随系统"
    AppTheme.LIGHT -> "明色"
    AppTheme.DARK -> "暗色"
}

@Composable
private fun TabletLayoutCustomizationGroups(
    context: android.content.Context,
    config: TabletLayoutConfig,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroup("工作区与排版布局") {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // 1. Split Mode
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("分栏工作模式", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Max).selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TabletSplitMode.entries.forEach { mode ->
                            val selected = config.splitMode == mode
                            val conciseSummary = when (mode) {
                                TabletSplitMode.AUTO -> "横屏双栏预览，竖屏自动单栏"
                                TabletSplitMode.ALWAYS_SINGLE -> "全宽大网格，点击全屏打开"
                            }
                            TabletOptionTile(
                                title = mode.label,
                                subtitle = conciseSummary,
                                selected = selected,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                onClick = {
                                    TabletLayoutPreferences.update(context) { it.copy(splitMode = mode) }
                                },
                            )
                        }
                    }
                }

                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                // 2. Default Split Preset with visual miniature ratio preview bars
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("默认分栏比例预设", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    Row(
                        Modifier.fillMaxWidth().selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TabletSplitPreset.entries.forEach { preset ->
                            val selected = config.splitPreset == preset
                            val selectionColors = filewaySelectionColors(
                                selected = false,
                                focused = selected,
                                unselectedColor = colors.surfaceContainer.copy(alpha = 0.55f),
                            )
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(FilewayRadius.medium))
                                    .selectable(selected = selected, role = Role.RadioButton) {
                                        TabletLayoutPreferences.applySplitPreset(context, preset)
                                    },
                                shape = RoundedCornerShape(FilewayRadius.medium),
                                color = selectionColors.containerColor,
                                border = selectionColors.border ?: BorderStroke(
                                    0.5.dp,
                                    colors.outlineVariant.copy(alpha = if (selected) 0.35f else 0.5f),
                                ),
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    // Miniature two-pane window schematic
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .height(24.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(colors.background.copy(alpha = 0.7f))
                                            .padding(3.dp),
                                    ) {
                                        Row(
                                            Modifier.fillMaxSize(),
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Box(
                                                Modifier
                                                    .weight(preset.ratio)
                                                    .fillMaxHeight()
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(
                                                        if (selected) colors.primary
                                                        else colors.onSurfaceVariant.copy(alpha = 0.48f),
                                                    ),
                                            )
                                            Box(
                                                Modifier
                                                    .weight(1f - preset.ratio)
                                                    .fillMaxHeight()
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(
                                                        if (selected) colors.primary.copy(alpha = 0.28f)
                                                        else colors.onSurfaceVariant.copy(alpha = 0.18f),
                                                    ),
                                            )
                                        }
                                    }
                                    Text(
                                        preset.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) colors.primary else colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        preset.ratioText,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = if (selected) colors.primary.copy(alpha = 0.85f) else colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                // 3. Sidebar Style
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("侧边导航栏形态", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Max).selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TabletSidebarStyle.entries.forEach { style ->
                            val selected = config.sidebarStyle == style
                            TabletOptionTile(
                                title = style.label,
                                subtitle = style.summary,
                                selected = selected,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                onClick = {
                                    TabletLayoutPreferences.update(context) { it.copy(sidebarStyle = style) }
                                },
                            )
                        }
                    }
                }

                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                // 4. Content Density
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("文件网格与列表密度", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Max).selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TabletContentDensity.entries.forEach { density ->
                            val selected = config.density == density
                            TabletOptionTile(
                                title = density.label,
                                subtitle = density.summary,
                                selected = selected,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                onClick = {
                                    TabletLayoutPreferences.update(context) { it.copy(density = density) }
                                },
                            )
                        }
                    }
                }
            }
        }

        SettingsGroup("平板交互与分栏细节") {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("双栏单击视频文件", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Max).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TabletVideoTapBehavior.entries.forEach { behavior ->
                        val selected = config.videoTapBehavior == behavior
                        TabletOptionTile(
                            title = behavior.label,
                            subtitle = behavior.summary,
                            selected = selected,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = {
                                TabletLayoutPreferences.update(context) { it.copy(videoTapBehavior = behavior) }
                            },
                        )
                    }
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.45f))
            TabletSwitchRow(
                title = "拖动分割线显示实时比例气泡",
                subtitle = "拖动中间手柄时浮现当前左右栏占比与磁吸状态",
                checked = config.showDragRatioHud,
                onCheckedChange = { enabled ->
                    TabletLayoutPreferences.update(context) { it.copy(showDragRatioHud = enabled) }
                },
            )
            TabletSwitchRow(
                title = "分栏磁吸刻度与触觉反馈",
                subtitle = "拖动经过 35% / 50% / 65% 时轻震吸附，关闭则完全自由无级调节",
                checked = config.magneticSnapEnabled,
                onCheckedChange = { enabled ->
                    TabletLayoutPreferences.update(context) { it.copy(magneticSnapEnabled = enabled) }
                },
            )
            TabletSwitchRow(
                title = "允许拖至最左折叠左侧列表",
                subtitle = "将分割线继续左拉可临时隐藏列表，随时可点左边缘拉手恢复",
                checked = config.allowEdgeCollapse,
                onCheckedChange = { enabled ->
                    TabletLayoutPreferences.update(context) { it.copy(allowEdgeCollapse = enabled) }
                },
            )
            TabletSwitchRow(
                title = "工作台显示快捷键与操作提示",
                subtitle = "在空闲目录总览页底部展示键盘快捷键与拖拽提示",
                checked = config.showWorkspaceHints,
                onCheckedChange = { enabled ->
                    TabletLayoutPreferences.update(context) { it.copy(showWorkspaceHints = enabled) }
                },
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.45f))
            SettingsAction(
                "重置全部平板布局与分栏比例",
                "恢复默认双栏模式、黄金比例、侧栏形态、网格密度与所有辅助开关",
                R.drawable.ic_refresh,
                navigation = false,
            ) {
                TabletLayoutStore.resetAll(context)
                android.widget.Toast.makeText(context, "已恢复默认平板布局与分栏比例", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
private fun TabletOptionTile(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    singleLineSubtitle: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val selectionColors = filewaySelectionColors(
        selected = false,
        focused = selected,
        unselectedColor = colors.surfaceContainer.copy(alpha = 0.55f),
    )
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(FilewayRadius.medium))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(FilewayRadius.medium),
        color = selectionColors.containerColor,
        border = if (selected) {
            BorderStroke(1.5.dp, colors.primary)
        } else {
            selectionColors.border ?: BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.5f))
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (selected) colors.primary else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = if (singleLineSubtitle) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TabletSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 58.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        FilewaySwitch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun PredictiveBackSettingsGroup(
    context: android.content.Context,
    enabled: Boolean,
) {
    SettingsGroup("交互体验") {
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(
                    value = enabled,
                    role = Role.Switch,
                    onValueChange = { PredictiveBackPreferences.setEnabled(context, it) },
                )
                .heightIn(min = 58.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                FilewayIcon(R.drawable.ic_gesture_back, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("预测性返回手势动画", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "侧滑返回时预览上一页",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilewaySwitch(checked = enabled, onCheckedChange = null)
        }
    }
}

@Composable internal fun FilewayAboutDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var repositoryError by remember { mutableStateOf<String?>(null) }
    var licenses by remember { mutableStateOf(false) }
    if (licenses) { FilewayLicensesSheet { licenses = false }; return }
    FileOperationDialog("关于栖卷 · Fileway", onDismiss) {
        Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("版本 ${BuildConfig.VERSION_NAME} · 构建 ${BuildConfig.VERSION_CODE}")
            Text("原生 Android 客户端 · GPL-3.0-or-later", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilewayTextButton(onClick = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdatePolicy.REPOSITORY))
                        .addCategory(Intent.CATEGORY_BROWSABLE))
                    repositoryError = null
                } catch (_: ActivityNotFoundException) { repositoryError = "没有可打开链接的浏览器" }
                catch (_: SecurityException) { repositoryError = "系统未允许打开浏览器，请稍后重试" }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .semantics { contentDescription = "打开 GitHub 仓库" }) {
                Text("GitHub · Kkwans/Fileway")
            }
            FilewayTextButton(onClick = { licenses = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("鸣谢与许可证") }
            repositoryError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
