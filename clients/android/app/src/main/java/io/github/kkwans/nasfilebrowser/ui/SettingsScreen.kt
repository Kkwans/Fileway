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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayPredictiveBackContainer
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneMath
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayGroupedOptionRow
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayRadius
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
import io.github.kkwans.nasfilebrowser.data.PlayerTimeReadoutKind
import io.github.kkwans.nasfilebrowser.data.ReducedMotionPreference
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
import io.github.kkwans.nasfilebrowser.update.UpdatePolicy
import kotlinx.coroutines.launch

/** Compatibility boundary: every library page now inherits the single application theme. */
@Composable internal fun LibraryTheme(content: @Composable () -> Unit) = content()

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ClientNavigation(
    model: ClientModel,
    selected: String,
    activeOverride: ClientMainDestination? = null,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
) {
    if (LocalSkipBottomNavigation.current) return
    val state by model.state.collectAsStateWithLifecycle()
    val active = activeOverride ?: state.destination.main ?: ClientDestination.forRoute(selected)?.main
    val navigationPulse = LocalFilewayNavigationPulse.current
    val context = LocalContext.current
    val mediaIconStyle by remember(context) {
        io.github.kkwans.nasfilebrowser.data.MediaTabIconPreference.observe(context)
    }.collectAsStateWithLifecycle()
    val navAppearance by remember(context) {
        io.github.kkwans.nasfilebrowser.data.NavBarAppearancePreference.observe(context)
    }.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val isDark = colors.surface.luminance() < 0.5f
    val glassSpec = remember(navAppearance, colors.surface, colors.outlineVariant, isDark) {
        io.github.kkwans.nasfilebrowser.data.FilewayGlassConfig.specFor(
            style = navAppearance.glassStyle,
            surfaceColor = colors.surface,
            outlineColor = colors.outlineVariant,
            isDark = isDark,
            customOpacity = navAppearance.customOpacity,
            customBlur = navAppearance.customBlur,
        )
    }
    val useHaze = glassSpec.blurEnabled && hazeState != null
    val labelStyle = MaterialTheme.typography.labelMedium
    val entries = listOf(
        Triple(ClientMainDestination.FILES, "文件", R.drawable.ic_nav_files_077),
        Triple(ClientMainDestination.RECENT, "最近", R.drawable.ic_nav_history_077),
        Triple(ClientMainDestination.MEDIA, "影视", mediaIconStyle.drawableRes),
        Triple(ClientMainDestination.LIBRARY, "资料", R.drawable.ic_library),
        Triple(ClientMainDestination.TASKS, "任务", R.drawable.ic_tasks),
    )

    CompositionLocalProvider(LocalFilewayIconFamily provides FilewayIconFamily.MATERIAL_ROUNDED, LocalRippleConfiguration provides null) {
        if (navAppearance.navBarStyle == io.github.kkwans.nasfilebrowser.data.FilewayNavBarStyle.FLOATING_PILL) {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp),
            ) {
                val shape = CircleShape
                val surfaceModifier = Modifier
                    .fillMaxWidth()
                    .height(62.dp)
                    .shadow(
                        elevation = 10.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.14f),
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.52f else 0.16f),
                    )
                    .clip(shape)
                    .then(
                        if (useHaze) {
                            val blurStyle = remember(glassSpec) {
                                io.github.kkwans.nasfilebrowser.data.FilewayGlassConfig.toHazeBlurStyle(glassSpec)
                            }
                            Modifier.hazeBlur(HazeInput.Sources(hazeState), blurStyle)
                        } else {
                            Modifier.background(
                                color = if (navAppearance.glassStyle == io.github.kkwans.nasfilebrowser.data.FilewayGlassStyle.SOLID) glassSpec.tintColor else glassSpec.fallbackColor,
                                shape = shape,
                            )
                        },
                    )
                    .border(BorderStroke(glassSpec.borderWidth, glassSpec.borderColor), shape)
                Box(modifier = surfaceModifier) {
                    if (glassSpec.blurEnabled) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .align(Alignment.TopCenter)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            Color.Transparent,
                                            Color.White.copy(alpha = if (isDark) 0.20f else 0.72f),
                                            Color.Transparent,
                                        ),
                                    ),
                                ),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        entries.forEach { (tab, label, icon) ->
                            val isSelected = active == tab
                            val tint = if (isSelected) colors.primary else colors.onSurfaceVariant
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .clickable {
                                        navigationPulse?.let { it.value = tab.name to (it.value.second + 1) }
                                        model.navigateMain(tab)
                                    }
                                    .semantics { contentDescription = "${label}导航" },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                            ) {
                                FilewayIcon(
                                    icon,
                                    null,
                                    Modifier.size(23.dp),
                                    tint = tint,
                                    eventKey = if (isSelected && navigationPulse?.value?.first == tab.name) navigationPulse.value.second else 0,
                                )
                                Text(
                                    label,
                                    style = labelStyle.copy(fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium),
                                    color = tint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            val barModifier = modifier
                .fillMaxWidth()
                .then(
                    if (useHaze) {
                        val blurStyle = remember(glassSpec) {
                            io.github.kkwans.nasfilebrowser.data.FilewayGlassConfig.toHazeBlurStyle(glassSpec)
                        }
                        Modifier.hazeBlur(HazeInput.Sources(hazeState), blurStyle)
                    } else {
                        Modifier.background(
                            if (navAppearance.glassStyle == io.github.kkwans.nasfilebrowser.data.FilewayGlassStyle.SOLID) glassSpec.tintColor else glassSpec.fallbackColor,
                        )
                    },
                )
            Column(modifier = barModifier) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.6f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .height(66.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    entries.forEach { (tab, label, icon) ->
                        val isSelected = active == tab
                        val tint = if (isSelected) colors.primary else colors.onSurfaceVariant
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable {
                                    navigationPulse?.let { it.value = tab.name to (it.value.second + 1) }
                                    model.navigateMain(tab)
                                }
                                .semantics { contentDescription = "${label}导航" },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                        ) {
                            FilewayIcon(
                                icon,
                                null,
                                Modifier.size(24.dp),
                                tint = tint,
                                eventKey = if (isSelected && navigationPulse?.value?.first == tab.name) navigationPulse.value.second else 0,
                            )
                            Text(
                                label,
                                style = labelStyle.copy(fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium),
                                color = tint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsScreen(
    model: ClientModel,
    state: ClientState,
    initialCategory: String? = null,
    onBack: () -> Unit = { model.back() },
) {
    val window = LocalFilewayWindowLayout.current
    val imeVisible = WindowInsets.isImeVisible
    val directoryScroll = rememberScrollState()
    val sidebarScroll = rememberScrollState()
    val details = rememberSaveableStateHolder()
    var selected by rememberSaveable(initialCategory) { mutableStateOf(initialCategory) }
    var restoreFocus by rememberSaveable { mutableStateOf<String?>(null) }
    var showNetworkDiagnostics by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // The app rail and cutouts may leave much less space than the window class suggests.
        val areaWidth = maxWidth.value
        val spec = SplitPaneSpec(defaultRatio = .27f, minLeftDp = 248f,
            minRightDp = maxOf(400f, areaWidth - 320f - 12f))
        val dual = window.useDualPane && areaWidth >= SplitPaneMath.minimumSplitWidthDp(spec)
        val catalog = remember(dual, state.connected, state.permissions.admin, state.permissions.execute) {
            SettingsCatalog(state.connected, state.permissions.admin, state.permissions.execute, dual)
        }
        val active = catalog.active(selected)
        LaunchedEffect(catalog, selected) {
            if (catalog.resolve(selected) == null) selected = null
        }
        val localBack = !dual && active != null && initialCategory == null
        val goBack: () -> Unit = {
            if (localBack && !imeVisible) {
                restoreFocus = selected
                selected = null
            } else onBack()
        }
        // Single-pane subpage back is owned by its FilewayPredictiveBackContainer to avoid competing handlers.

        val rootTitle = if (state.connected) "设置" else "本机设置"
        val directory: @Composable () -> Unit = {
            SettingsDirectory(
                model, state, catalog, selected = if (dual) active else null,
                scroll = if (dual) sidebarScroll else directoryScroll,
                restoreFocus = if (dual) null else restoreFocus,
                onSelect = { selected = it; restoreFocus = null },
            )
        }
        val content: @Composable () -> Unit = {
            if (active != null) {
                details.SaveableStateProvider(active.key) {
                    SettingsDetail(model, state, active, catalog.managementInAccount, dual, initialCategory,
                        onOpenDiagnostics = { showNetworkDiagnostics = true })
                }
            }
        }
        if (dual) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                FilewayTopAppBar(
                    title = rootTitle,
                    leadingIcon = R.drawable.ic_arrow_back,
                    leadingDescription = "返回来源页面",
                    onLeadingClick = goBack,
                )
                if (state.connected) FilewaySessionNotice(model)
                FilewaySplitWorkspace(
                    state = rememberFilewaySplitWorkspaceState("settings", spec),
                    modifier = Modifier.weight(1f),
                    listPane = directory,
                    detailPane = content,
                )
            }
        } else {
            // Double-layer stack so predictive back reveals the real settings directory underneath.
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    FilewayTopAppBar(
                        title = rootTitle,
                        leadingIcon = R.drawable.ic_arrow_back,
                        leadingDescription = "返回来源页面",
                        onLeadingClick = onBack,
                    ) {
                        FilewayTextButton(onClick = model::openUpdates, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("检查更新", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (state.connected) FilewaySessionNotice(model)
                    Box(Modifier.weight(1f).widthIn(max = 680.dp).align(Alignment.CenterHorizontally)) {
                        directory()
                    }
                }
                AnimatedContent(
                    targetState = active,
                    contentKey = { it?.key },
                    transitionSpec = {
                        if (targetState != null && initialState == null) {
                            (fadeIn(tween(210)) + slideInHorizontally(tween(230)) { it / 8 }) togetherWith fadeOut(tween(150))
                        } else if (targetState == null && initialState != null) {
                            fadeIn(tween(150)) togetherWith (fadeOut(tween(180)) + slideOutHorizontally(tween(200)) { it / 6 })
                        } else {
                            fadeIn(tween(180)) togetherWith fadeOut(tween(150))
                        }
                    },
                    label = "settingsSubpage",
                ) { page ->
                    if (page != null) {
                        FilewayPredictiveBackContainer(
                            active = !showNetworkDiagnostics && !imeVisible && page.key == active?.key,
                            onBack = goBack,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
                                FilewayTopAppBar(
                                    title = page.title,
                                    leadingIcon = R.drawable.ic_arrow_back,
                                    leadingDescription = "返回$rootTitle",
                                    onLeadingClick = goBack,
                                )
                                if (state.connected) FilewaySessionNotice(model)
                                Box(Modifier.weight(1f).widthIn(max = 680.dp).align(Alignment.CenterHorizontally)) {
                                    details.SaveableStateProvider(page.key) {
                                        SettingsDetail(model, state, page, catalog.managementInAccount, dual = false, initialCategory,
                                            onOpenDiagnostics = { showNetworkDiagnostics = true })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Network diagnostics overlaid on top of settings so predictive back reveals the real settings page underneath.
        AnimatedContent(
            targetState = showNetworkDiagnostics,
            transitionSpec = {
                if (targetState) {
                    (fadeIn(tween(210)) + slideInHorizontally(tween(230)) { it / 8 }) togetherWith fadeOut(tween(150))
                } else {
                    fadeIn(tween(150)) togetherWith (fadeOut(tween(180)) + slideOutHorizontally(tween(210)) { it / 8 })
                }
            },
            label = "networkDiagnosticsOverlay",
        ) { visible ->
            if (visible) {
                FilewayPredictiveBackContainer(
                    active = showNetworkDiagnostics,
                    onBack = { showNetworkDiagnostics = false },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    NetworkDiagnosticsScreen(model = model, onBack = { showNetworkDiagnostics = false })
                }
            }
        }
    }
}

@Composable
private fun SettingsDetail(
    model: ClientModel,
    state: ClientState,
    category: SettingsCategory,
    managementInAccount: Boolean,
    dual: Boolean,
    initialCategory: String?,
    onOpenDiagnostics: () -> Unit = {},
) {
    val context = LocalContext.current
    var profileDetails by remember(state.previewScope) { mutableStateOf(false) }
    var licenses by rememberSaveable { mutableStateOf(false) }
    var repositoryError by remember { mutableStateOf<String?>(null) }
    val showTabletControls = !LocalFilewayWindowLayout.current.isCompact
    val gutter = if (dual) 24.dp else 16.dp
    // A direct link can point at a section folded into its parent.
    val start = when {
        category == SettingsCategory.ACCOUNT && initialCategory == "admin" && managementInAccount -> 2
        category == SettingsCategory.APPEARANCE && initialCategory == "motion" -> 2
        else -> 0
    }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = start)
    Column(Modifier.fillMaxSize().semantics { paneTitle = category.title }) {
        if (dual) {
            Text(
                category.title, modifier = Modifier.padding(start = gutter, top = 12.dp, bottom = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
            )
        }
        LazyColumn(
            Modifier.fillMaxSize().semantics { contentDescription = "设置内容" },
            state = list,
            contentPadding = PaddingValues(start = gutter, top = 12.dp, end = gutter, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (category) {
                SettingsCategory.ACCOUNT -> {
                    if (state.connected) item("account") {
                        AccountSettingsGroup(model, state) { profileDetails = true }
                    }
                    item("network") {
                        val network by model.networkState.collectAsStateWithLifecycle()
                        TailscaleSettingsGroup(model, network, onOpenDiagnostics)
                    }
                    if (managementInAccount) item("management") {
                        AdminSettingsGroup(model, state)
                    }
                }
                SettingsCategory.APPEARANCE -> {
                    item("themes") { AppearanceThemeSettingsGroup(model) }
                    item("navbar-glass") { AppearanceNavBarGlassGroup() }
                    item("typography") { AppearanceReadingAndDensityGroup(showDensityControl = !showTabletControls) }
                    item("motion") { PredictiveBackSettingsGroup(context, LocalPredictiveBackEnabled.current) }
                    item("toast") { ToastPreferencesSettingsGroup(context) }
                    if (showTabletControls) item("layout") {
                        TabletLayoutCustomizationGroups(context, LocalTabletLayoutConfig.current)
                    }
                }
                SettingsCategory.FILES -> {
                    item("visibility") { FileListDisplaySettingsGroup(context) }
                    item("risk") { DirectoryRiskSettingsGroup(context) }
                }
                SettingsCategory.PLAYBACK -> {
                    item("video") {
                        VideoPlaybackSettingsGroup(model, context, LocalPlayerPictureInPicture.current?.supported == true)
                    }
                    item("subtitles") { SettingsSubtitleAppearance(model) }
                }
                SettingsCategory.CACHE -> item("cache") {
                    CacheSettingsPanel(model) { context.showFilewayFeedback(it) }
                }
                SettingsCategory.ADMIN -> item("management") { AdminSettingsGroup(model, state) }
                SettingsCategory.ABOUT -> item("about") {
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
            state.error?.let { message -> item("error") { Text(message, color = MaterialTheme.colorScheme.error) } }
        }
    }
    if (profileDetails && state.connected && category == SettingsCategory.ACCOUNT) {
        FileOperationSheet("服务器档案", { profileDetails = false }) {
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(state.profile?.name.orEmpty())
                Text(state.profile?.address.orEmpty())
                Text("服务类型：${if (state.profile?.backend == BackendKind.WINDOWS) "Windows" else "NAS"}")
                Text("账号：${state.accountName}")
                Text(if (state.profile?.network == ConnectionMode.TAILNET) "连接方式：内嵌 Tailscale" else "连接方式：直接连接")
            }
        }
    }
    if (licenses && category == SettingsCategory.ABOUT) FilewayLicensesSheet { licenses = false }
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
                        "${if (BuildConfig.VERSION_NAME.contains("preview")) "预览版" else "正式版"} · 构建 ${BuildConfig.VERSION_CODE} · GPL-3.0-or-later",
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
                context.showFilewayFeedback("无法保存画面信息设置，请重试")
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
                                    context.showFilewayFeedback("无法保存画中画设置，请重试")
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
        if (hudSettings.clockMode != PlayerHudMode.OFF) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("时间内容", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(end = 4.dp))
                PlayerTimeReadoutKind.entries.forEach { kind ->
                    val selected = hudSettings.timeKind == kind
                    TabletOptionTile(
                        title = kind.label,
                        subtitle = if (kind == PlayerTimeReadoutKind.SYSTEM_TIME) "当前系统时间" else "播放 / 总时长",
                        selected = selected,
                        onClick = { saveHud(hudSettings.copy(timeKind = kind)) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.45f))

        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(
                    value = hudSettings.bottomProgressBar,
                    role = Role.Switch,
                    onValueChange = { enabled ->
                        saveHud(hudSettings.copy(bottomProgressBar = enabled))
                    },
                )
                .heightIn(min = 58.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("底部常驻进度条", style = MaterialTheme.typography.bodyMedium)
                Text("隐藏控件时在画面底部显示细进度条", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            FilewaySwitch(checked = hudSettings.bottomProgressBar, onCheckedChange = null)
        }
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
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            corner.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (selected) colors.primary else colors.onSurface,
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
    onOpenDiagnostics: () -> Unit = {},
) {
    SettingsGroup("应用内 Tailscale") {
        Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)) {
            NetworkSection(model, network, onOpenDiagnostics = onOpenDiagnostics)
        }
    }
}

@Composable
private fun AdminSettingsGroup(model: ClientModel, state: ClientState) {
    val divider = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f)
    SettingsGroup("服务器管理") {
        if (state.permissions.admin) {
            SettingsAction("用户管理", "账号、权限与访问规则", R.drawable.ic_person) { model.tab("admin-users") }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = divider)
            SettingsAction("服务器全局设置", "影响所有用户的配置与默认策略", R.drawable.ic_storage) { model.tab("server-settings") }
        }
        if (state.permissions.execute) {
            if (state.permissions.admin) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = divider)
            SettingsAction("服务器命令", "在当前目录运行允许的单条命令", R.drawable.ic_code, action = model::openShell)
        }
    }
}

@Composable
private fun FileListDisplaySettingsGroup(context: android.content.Context) {
    val colors = MaterialTheme.colorScheme
    val mode by remember(context) { FileVisibilityRules.mode(context) }.collectAsStateWithLifecycle()
    val folderColor by remember(context) { FileVisibilityRules.folderColorEnabled(context) }.collectAsStateWithLifecycle()
    SettingsGroup("文件列表显示") {
        Text("系统与隐藏文件", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.titleSmall)
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            FileVisibilityMode.entries.forEach { option ->
                FilewayGroupedOptionRow(
                    title = option.title,
                    subtitle = option.subtitle,
                    selected = mode == option,
                    showDivider = option != FileVisibilityMode.entries.last(),
                    onClick = { FileVisibilityRules.setMode(context, option) },
                )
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
    val mode by remember(context) { FileVisibilityRules.riskDisplayMode(context) }.collectAsStateWithLifecycle()
    SettingsGroup("目录风险提示") {
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            RiskDisplayMode.entries.forEachIndexed { index, option ->
                if (index > 0) HorizontalDivider(
                    Modifier.padding(start = 72.dp), thickness = .5.dp, color = colors.outlineVariant.copy(alpha = .65f),
                )
                val selected = mode == option
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (selected) colors.primary.copy(alpha = .08f) else Color.Transparent)
                        .selectable(selected, role = Role.RadioButton) { FileVisibilityRules.setRiskDisplayMode(context, option) }
                        .heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RiskFolderPreview(option)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            option.shortTitle, style = MaterialTheme.typography.titleSmall,
                            color = if (selected) colors.primary else colors.onSurface,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                        Text(
                            when (option) {
                                RiskDisplayMode.FOLDER_OVERLAY -> "文件夹右上角叠加极简圆点，无文字不占空间"
                                RiskDisplayMode.ICON_BADGE -> "右上角显示低饱和文字胶囊"
                                RiskDisplayMode.FOLDER_COLOR -> "高风险文件夹显示为红色，中风险显示为黄色"
                                RiskDisplayMode.OFF -> "隐藏列表中的风险标识，仍保留危险操作确认"
                            },
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        )
                    }
                    RadioButton(selected = selected, onClick = null)
                }
            }
        }
    }
}

@Composable
private fun RiskFolderPreview(mode: RiskDisplayMode) {
    val colors = MaterialTheme.colorScheme
    val previewBg = colors.surfaceContainerHighest.copy(alpha = 0.45f)
    Box(
        Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(previewBg)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Box(contentAlignment = Alignment.Center) {
            FileTypeIcon(
                name = "", directory = true, modifier = Modifier.size(30.dp),
                folderTint = androidx.compose.ui.graphics.Color(0xFFD1434B).takeIf { mode == RiskDisplayMode.FOLDER_COLOR },
            )
            if (mode == RiskDisplayMode.FOLDER_OVERLAY) {
                FolderRiskOverlayGlyph(
                    risk = FileRisk.HIGH,
                    iconSize = 30.dp,
                    ringColor = colors.surfaceContainerHighest,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
        }
        if (mode == RiskDisplayMode.ICON_BADGE) {
            FileRiskBadge(
                FileRisk.HIGH,
                compactIconOnly = true,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp),
            )
        }
    }
}

/** One category per card; its actions remain full-width selectable rows. */
@Composable internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            Modifier.padding(start = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FilewaySettingsCard(
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "${title}设置分组" },
            shape = MaterialTheme.shapes.small,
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
        if (navigation) FilewayIcon(R.drawable.ic_chevron_right, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f))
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
                context.showFilewayFeedback("已恢复默认平板布局与分栏比例")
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
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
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
    val reducedMotion by remember(context) { ReducedMotionPreference.observe(context) }.collectAsStateWithLifecycle()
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
        HorizontalDivider(
            Modifier.padding(start = 52.dp, end = 16.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(
                    value = reducedMotion,
                    role = Role.Switch,
                    onValueChange = { ReducedMotionPreference.set(context, it) },
                )
                .heightIn(min = 58.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                FilewayIcon(R.drawable.ic_info, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("减少动态效果", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "关闭播放氛围流体、弹窗缩放与过渡动画，降低视觉干扰和功耗",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilewaySwitch(checked = reducedMotion, onCheckedChange = null)
        }
    }
}

@Composable
private fun ToastPreferencesSettingsGroup(context: android.content.Context) {
    val colors = MaterialTheme.colorScheme
    val config by remember(context) {
        io.github.kkwans.nasfilebrowser.data.ToastPreferences.observe(context)
    }.collectAsStateWithLifecycle()

    SettingsGroup("提示与通知") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "提示出现位置",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    modifier = Modifier
                        .width(148.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(colors.surfaceContainerHighest.copy(alpha = 0.6f))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    io.github.kkwans.nasfilebrowser.data.ToastPosition.entries.forEach { pos ->
                        val selected = config.position == pos
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (selected) colors.surface else Color.Transparent)
                                .clickable(role = Role.RadioButton) {
                                    io.github.kkwans.nasfilebrowser.data.ToastPreferences.setPosition(context, pos)
                                }
                                .padding(vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = pos.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (selected) colors.primary else colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            ToastDurationSliderRow(
                label = "普通提示时长",
                valueMs = config.normalDurationMs,
                minMs = io.github.kkwans.nasfilebrowser.data.ToastPreferences.MIN_NORMAL_MS,
                maxMs = io.github.kkwans.nasfilebrowser.data.ToastPreferences.MAX_NORMAL_MS,
                onChange = { io.github.kkwans.nasfilebrowser.data.ToastPreferences.setNormalDurationMs(context, it) },
            )
            ToastDurationSliderRow(
                label = "警告与错误时长",
                valueMs = config.alertDurationMs,
                minMs = io.github.kkwans.nasfilebrowser.data.ToastPreferences.MIN_ALERT_MS,
                maxMs = io.github.kkwans.nasfilebrowser.data.ToastPreferences.MAX_ALERT_MS,
                onChange = { io.github.kkwans.nasfilebrowser.data.ToastPreferences.setAlertDurationMs(context, it) },
            )
            ToastDurationSliderRow(
                label = "重要交互时长",
                valueMs = config.importantDurationMs,
                minMs = io.github.kkwans.nasfilebrowser.data.ToastPreferences.MIN_IMPORTANT_MS,
                maxMs = io.github.kkwans.nasfilebrowser.data.ToastPreferences.MAX_IMPORTANT_MS,
                onChange = { io.github.kkwans.nasfilebrowser.data.ToastPreferences.setImportantDurationMs(context, it) },
            )

            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "预览",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                ToastPreviewChip("普通") {
                    context.showFilewayFeedback("已复制文件路径", kind = FilewayToastKind.INFO)
                }
                ToastPreviewChip("成功") {
                    context.showFilewayFeedback("设置已保存", kind = FilewayToastKind.SUCCESS)
                }
                ToastPreviewChip("警告") {
                    context.showFilewayFeedback("当前为中继通道，建议重试 P2P", kind = FilewayToastKind.WARNING)
                }
                ToastPreviewChip("撤回示例") {
                    context.showFilewayFeedback(
                        message = "永久删除即将执行",
                        kind = FilewayToastKind.ERROR,
                        actionLabel = "撤回",
                        onAction = {
                            context.showFilewayFeedback("已撤回永久删除", kind = FilewayToastKind.SUCCESS)
                        },
                        showCountdown = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun ToastDurationSliderRow(
    label: String,
    valueMs: Long,
    minMs: Long,
    maxMs: Long,
    onChange: (Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
            Text(
                text = String.format(java.util.Locale.ROOT, "%.1f 秒", valueMs / 1000.0),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = colors.primary,
            )
        }
        io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySlider(
            value = valueMs.toFloat(),
            onValueChange = { onChange(it.toLong()) },
            valueRange = minMs.toFloat()..maxMs.toFloat(),
            steps = ((maxMs - minMs) / 500L).toInt().coerceAtLeast(1) - 1,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ToastPreviewChip(label: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = colors.surfaceContainerHighest.copy(alpha = 0.65f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = colors.onSurface,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            maxLines = 1,
        )
    }
}
