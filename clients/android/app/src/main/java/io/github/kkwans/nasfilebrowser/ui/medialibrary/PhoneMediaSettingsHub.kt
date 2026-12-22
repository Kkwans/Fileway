package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.ui.FilewayAlertDialog
import io.github.kkwans.nasfilebrowser.data.MediaCatalogHomeState
import io.github.kkwans.nasfilebrowser.data.MediaLibraryRole
import io.github.kkwans.nasfilebrowser.data.MediaLibrarySummary
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayOrderStepButtons
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayRadius
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayGroupedOptionRow
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusBanner
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusKind
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySwitch
import io.github.kkwans.nasfilebrowser.ui.designsystem.filewaySelectionColors
import kotlinx.coroutines.launch

private enum class SettingsPage(val title: String) {
    NAVIGATION("导航菜单"), HOME("首页管理"), CARDS("内容卡片"), DETAILS("详情信息"),
    MEMBERS("用户权限"), TASKS("后台任务"),
}

private data class SettingsEntry(
    val title: String,
    val icon: Int,
    val page: SettingsPage? = null,
    val description: String? = null,
    val action: (() -> Unit)? = null,
)

@Composable
internal fun PhoneMediaSettingsHub(onBack: () -> Unit, onLibraries: () -> Unit, onProvider: () -> Unit,
    libraries: List<MediaLibrarySummary>, onLibrary: (String) -> Unit, homeState: MediaCatalogHomeState?,
    preferences: PhoneMediaPreferences?, canManageLibraries: Boolean, canConfigureProvider: Boolean,
    onPlaybackSettings: (() -> Unit)?, onDownloadSettings: (() -> Unit)?, onMembers: ((String) -> Unit)?,
    onScanHistory: ((String) -> Unit)?, onExit: (() -> Unit)? = null,
    onFavorites: (() -> Unit)? = null, onDownloads: (() -> Unit)? = null,
    continueCount: Int = 0, downloadCount: Int = 0) {
    val managed = remember(libraries, canManageLibraries) {
        if (canManageLibraries) libraries.filter { it.role == MediaLibraryRole.OWNER } else emptyList()
    }
    val groups = buildList {
        if (preferences != null) add("个性化" to listOf(
            SettingsEntry("导航菜单", R.drawable.media_ic_list_bullets, SettingsPage.NAVIGATION),
            SettingsEntry("首页管理", R.drawable.media_ic_house_simple, SettingsPage.HOME),
            SettingsEntry("内容卡片", R.drawable.media_ic_squares_four, SettingsPage.CARDS),
            SettingsEntry("详情信息", R.drawable.media_ic_info, SettingsPage.DETAILS),
        ))
        val media = buildList {
            if (canManageLibraries) add(SettingsEntry("媒体库", R.drawable.media_ic_film_reel, action = onLibraries))
            if (canConfigureProvider) add(SettingsEntry("数据源", R.drawable.media_ic_link_simple, action = onProvider))
        }
        if (media.isNotEmpty()) add("媒体资料" to media)
        val service = buildList {
            if (managed.isNotEmpty() && onMembers != null) add(SettingsEntry("用户权限", R.drawable.media_ic_user, SettingsPage.MEMBERS))
            if (managed.isNotEmpty() && onScanHistory != null) add(SettingsEntry("后台任务", R.drawable.media_ic_arrows_clockwise, SettingsPage.TASKS))
        }
        if (service.isNotEmpty()) add("服务与管理" to service)
        val watching = buildList {
            if (onPlaybackSettings != null) add(SettingsEntry("播放设置", R.drawable.media_ic_play, action = onPlaybackSettings))
            if (onDownloadSettings != null) add(SettingsEntry("下载目录", R.drawable.media_ic_folder_simple, action = onDownloadSettings))
        }
        if (watching.isNotEmpty()) add("观看与下载" to watching)
    }
    val pages = groups.flatMap { it.second }.mapNotNull { it.page }
    var selectedName by rememberSaveable { mutableStateOf("") }
    val selected = pages.firstOrNull { it.name == selectedName }
    val wide = LocalFilewayWindowLayout.current.useDualPane
    val active = selected ?: if (wide) pages.firstOrNull() else null
    val savedStates = rememberSaveableStateHolder()
    fun back() { if (!wide && selected != null) selectedName = "" else onBack() }
    BackHandler(enabled = !wide && selected != null) { selectedName = "" }
    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val hubCanvas = if (isLight) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.background
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val useRail = LocalFilewayWindowLayout.current.useNavigationRail
    Column(Modifier.fillMaxSize().background(hubCanvas).imePadding()) {
        if (!useRail || (!wide && selected != null)) {
            PhoneMediaTopAppBar(
                if (!wide && selected != null) selected.title else "我的",
                leadingIcon = if (!wide && selected != null) R.drawable.media_ic_caret_left else null,
                leadingDescription = "返回",
                onLeadingClick = if (!wide && selected != null) ::back else null,
                actions = {
                    if (selected == null && onExit != null) {
                        MediaRingExitButton(
                            onClick = onExit,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            overDarkBackdrop = false,
                        )
                    }
                },
            )
        }
        if (wide) {
            val splitState = rememberFilewaySplitWorkspaceState(
                sceneKey = "media-settings-hub",
                spec = SplitPaneSpec(defaultRatio = 0.28f, minLeftDp = 260f, minRightDp = 380f),
            )
            FilewaySplitWorkspace(
                state = splitState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                showDetailInSinglePane = true,
                listPane = {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp + navBottom),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        FilewaySettingsCard(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ProfileStatTile("媒体库", "${libraries.size}", Modifier.weight(1f)) { onLibraries() }
                                    ProfileStatTile("在看", "$continueCount", Modifier.weight(1f)) { onBack() }
                                    ProfileStatTile("下载", "$downloadCount", Modifier.weight(1f)) { onDownloads?.invoke() }
                                }
                                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (onFavorites != null) {
                                        ProfileShortcutButton("我的收藏", R.drawable.ic_bookmark, Modifier.weight(1f), onFavorites)
                                    }
                                    if (onDownloads != null) {
                                        ProfileShortcutButton("我的下载", R.drawable.media_ic_download_simple, Modifier.weight(1f), onDownloads)
                                    }
                                }
                            }
                        }
                        groups.forEach { (title, entries) ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = title,
                                    modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 2.dp).semantics { heading() },
                                    style = phoneMediaTextStyle(12, 16, FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                entries.forEach { entry ->
                                    SidebarNavRow(
                                        title = entry.title,
                                        icon = entry.icon,
                                        selected = entry.page != null && entry.page == active,
                                        trailingChevron = entry.page == null,
                                        onClick = {
                                            if (entry.page != null) selectedName = entry.page.name else entry.action?.invoke()
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
                detailPane = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
                        active?.let { page ->
                            savedStates.SaveableStateProvider(page.name) {
                                Column(
                                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                                        .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 24.dp + navBottom),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    SettingsPageContent(page, preferences, libraries, managed, onMembers, onScanHistory, showTitle = true)
                                }
                            }
                        }
                    }
                },
            )
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                if (selected == null) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp + navBottom), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        // Personal Hub Overview & Primary Shortcuts (My Favorites, My Downloads, Watch Stats)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ProfileStatTile("媒体库", "${libraries.size}", Modifier.weight(1f)) { onLibraries() }
                                    ProfileStatTile("在看", "$continueCount", Modifier.weight(1f)) { onBack() }
                                    ProfileStatTile("本机下载", "$downloadCount", Modifier.weight(1f)) { onDownloads?.invoke() }
                                }
                                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (onFavorites != null) {
                                        ProfileShortcutButton("我的收藏", R.drawable.ic_bookmark, Modifier.weight(1f), onFavorites)
                                    }
                                    if (onDownloads != null) {
                                        ProfileShortcutButton("我的下载", R.drawable.media_ic_download_simple, Modifier.weight(1f), onDownloads)
                                    }
                                }
                            }
                        }
                        groups.forEach { (title, entries) ->
                            SettingsSection(title) {
                                entries.forEach { entry -> SettingsTextRow(entry.title, icon = entry.icon) {
                                    if (entry.page != null) selectedName = entry.page.name else entry.action?.invoke()
                                } }
                            }
                        }
                    }
                } else savedStates.SaveableStateProvider(selected.name) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp + navBottom), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        SettingsPageContent(selected, preferences, libraries, managed, onMembers, onScanHistory, showTitle = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.padding(start = 4.dp).semantics { heading() },
            style = phoneMediaTextStyle(13, 18, FontWeight.Medium), color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilewaySettingsCard(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun SidebarNavRow(
    title: String,
    icon: Int,
    selected: Boolean,
    trailingChevron: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val selection = filewaySelectionColors(selected = false, focused = selected, unselectedColor = Color.Transparent)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FilewayRadius.medium))
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        shape = RoundedCornerShape(FilewayRadius.medium),
        color = selection.containerColor,
        border = selection.border,
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PhoneMediaIcon(
                icon,
                null,
                Modifier.size(20.dp),
                tint = if (selected) colors.primary else colors.onSurfaceVariant,
            )
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = PhoneMediaType.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                color = if (selected) colors.primary else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (trailingChevron) {
                PhoneMediaIcon(
                    R.drawable.media_ic_caret_right,
                    null,
                    Modifier.size(16.dp),
                    tint = colors.onSurfaceVariant.copy(alpha = 0.72f),
                )
            }
        }
    }
}

@Composable
private fun SettingsTextRow(
    title: String,
    icon: Int? = null,
    description: String? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val selection = filewaySelectionColors(selected = false, focused = selected, unselectedColor = Color.Transparent)
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 3.dp)
            .background(selection.containerColor, RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 50.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) {
            PhoneMediaIcon(
                icon,
                null,
                Modifier.size(20.dp),
                tint = if (selected) colors.primary else colors.onSurfaceVariant,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = PhoneMediaType.body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                color = if (selected) colors.primary else colors.onSurface,
            )
            if (description != null) Text(description, style = PhoneMediaType.secondary, color = colors.onSurfaceVariant)
        }
        PhoneMediaIcon(R.drawable.media_ic_caret_right, null, Modifier.size(18.dp),
            tint = if (selected) colors.primary else colors.onSurfaceVariant)
    }
}

@Composable
private fun SettingsPageContent(page: SettingsPage, preferences: PhoneMediaPreferences?,
    libraries: List<MediaLibrarySummary>, managed: List<MediaLibrarySummary>,
    onMembers: ((String) -> Unit)?, onScanHistory: ((String) -> Unit)?,
    showTitle: Boolean = false) {
    if (page == SettingsPage.MEMBERS || page == SettingsPage.TASKS) {
        if (showTitle) {
            Text(page.title, style = PhoneMediaType.pageTitle, modifier = Modifier.semantics { heading() })
        }
        val action = if (page == SettingsPage.MEMBERS) onMembers else onScanHistory
        SettingsSection("我的媒体库") {
            managed.forEach { library -> SettingsTextRow(library.name) { action?.invoke(library.id) } }
        }
        return
    }
    if (preferences == null) return
    val value by preferences.state.collectAsState()
    val failed by preferences.saveFailed.collectAsState()
    val scope = rememberCoroutineScope()
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    fun change(transform: (PhoneMediaDisplayPreferences) -> PhoneMediaDisplayPreferences) {
        scope.launch { preferences.update(transform) }
    }
    if (showTitle) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(page.title, style = PhoneMediaType.pageTitle, modifier = Modifier.semantics { heading() })
            TextButton(onClick = { confirmReset = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Text("恢复默认", style = PhoneMediaType.action)
            }
        }
    }
    if (failed) FilewayStatusBanner("无法保存显示设置，已恢复之前的显示。", FilewayStatusKind.ERROR,
        onAction = { scope.launch { preferences.retry() } }, actionLabel = "重试", onDismiss = preferences::dismissFailure)
    when (page) {
        SettingsPage.NAVIGATION -> {
            SettingsSection("媒体库") {
                SettingsSwitch("显示媒体库快捷导航", value.libraryNavigationEnabled) { enabled ->
                    change { it.copy(libraryNavigationEnabled = enabled) }
                }
                if (libraries.isNotEmpty()) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                }
                val byId = libraries.associateBy { it.id }
                val availableIds = libraries.map { it.id }
                val order = value.orderedLibraryIds(availableIds)
                order.forEachIndexed { index, id ->
                    val library = byId[id] ?: return@forEachIndexed
                    SettingsSortableRow(library.name, id !in value.hiddenLibraryNavigation,
                        canMoveUp = index > 0, canMoveDown = index < order.lastIndex,
                        enabled = value.libraryNavigationEnabled,
                        onCheckedChange = { show -> change { current -> current.copy(hiddenLibraryNavigation =
                            if (show) current.hiddenLibraryNavigation - id else current.hiddenLibraryNavigation + id) } },
                        onMove = { offset -> change { it.moveLibraryNavigation(availableIds, id, offset) } })
                }
                if (libraries.isEmpty()) Text("当前没有可显示的媒体库。", Modifier.padding(16.dp),
                    style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SettingsPage.HOME -> {
            SettingsSection("外观与显示") {
                MediaThemeModeSegmentedRow()
            }
            SettingsSection("轮播图") {
                SettingsSwitch("自动切换", value.carouselAutoAdvance, "操作时和后台会暂停") { enabled ->
                    change { it.copy(carouselAutoAdvance = enabled) }
                }
            }
            SettingsSection("首页模块") {
                value.homeSectionOrder.forEachIndexed { index, section ->
                    SettingsSortableRow(section.label, value.isHomeSectionVisible(section), index > 0,
                        index < value.homeSectionOrder.lastIndex, onCheckedChange = { enabled ->
                            change { it.copy(hiddenHomeSections = if (enabled) it.hiddenHomeSections - section else it.hiddenHomeSections + section) }
                        }, onMove = { offset -> change { it.moveHomeSection(section, offset) } })
                }
            }
        }
        SettingsPage.CARDS -> {
            SettingsSection("海报信息") {
                SettingsSwitch("显示影片评分", value.showCardRatings) { enabled -> change { it.copy(showCardRatings = enabled) } }
            }
            SettingsChoiceGroup("内容视图") {
                SettingsChoice("标准海报", value.catalogView == PhoneMediaView.POSTERS, showDivider = true) { change { it.copy(catalogView = PhoneMediaView.POSTERS) } }
                SettingsChoice("图文列表", value.catalogView == PhoneMediaView.DETAILS, showDivider = false) { change { it.copy(catalogView = PhoneMediaView.DETAILS) } }
            }
            SettingsChoiceGroup("卡片密度") {
                SettingsChoice("舒适", value.density == PhoneMediaDensity.COMFORTABLE, showDivider = true) { change { it.copy(density = PhoneMediaDensity.COMFORTABLE) } }
                SettingsChoice("紧凑", value.density == PhoneMediaDensity.COMPACT, showDivider = false) { change { it.copy(density = PhoneMediaDensity.COMPACT) } }
            }
            SettingsChoiceGroup("影视中心字体") {
                SettingsChoice("跟随系统", !value.useStandardFont, showDivider = true) { change { it.copy(useStandardFont = false) } }
                SettingsChoice("标准无衬线 (Noto Sans SC)", value.useStandardFont, showDivider = false) { change { it.copy(useStandardFont = true) } }
            }
        }
        SettingsPage.DETAILS -> {
            SettingsSection("详情信息") {
                SettingsSwitch("简介", value.showOverview) { enabled -> change { it.copy(showOverview = enabled) } }
                SettingsSwitch("演职人员", value.showCredits) { enabled -> change { it.copy(showCredits = enabled) } }
                SettingsSwitch("评分", value.showRatings) { enabled -> change { it.copy(showRatings = enabled) } }
                SettingsSwitch("技术信息", value.showTechnical) { enabled -> change { it.copy(showTechnical = enabled) } }
                SettingsSwitch("文件源", value.showFiles) { enabled -> change { it.copy(showFiles = enabled) } }
            }
        }
        SettingsPage.MEMBERS, SettingsPage.TASKS -> Unit
    }
    if (!showTitle) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { confirmReset = true }) {
                Text("恢复个人显示默认设置", style = PhoneMediaType.action)
            }
        }
    }
    if (confirmReset) FilewayAlertDialog(onDismissRequest = { confirmReset = false },
        title = { Text("恢复个人显示默认设置？") },
        text = { Text("只恢复影视导航、首页、卡片和详情的显示设置；下载、播放和服务器配置不会改变。") },
        confirmButton = { TextButton(onClick = { confirmReset = false; scope.launch { preferences.reset() } }) { Text("恢复默认") } },
        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("取消") } })
}

@Composable
private fun SettingsSwitch(title: String, checked: Boolean, description: String? = null, enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = PhoneMediaType.body, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f))
            if (description != null) Text(description, style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FilewaySwitch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun SettingsChoiceGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            Modifier.padding(start = 4.dp).semantics { heading() },
            style = phoneMediaTextStyle(13, 18, FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FilewaySettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun SettingsChoice(
    title: String,
    selected: Boolean,
    showDivider: Boolean = false,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    FilewayGroupedOptionRow(
        title = title,
        subtitle = subtitle,
        selected = selected,
        showDivider = showDivider,
        onClick = onClick,
    )
}

@Composable
private fun SettingsSortableRow(title: String, checked: Boolean, canMoveUp: Boolean, canMoveDown: Boolean,
    enabled: Boolean = true, onCheckedChange: (Boolean) -> Unit, onMove: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FilewayOrderStepButtons(
            canMoveUp = enabled && canMoveUp,
            canMoveDown = enabled && canMoveDown,
            onMoveUp = { onMove(-1) },
            onMoveDown = { onMove(1) },
            itemTitle = title,
        )
        Text(
            title,
            Modifier.weight(1f),
            style = PhoneMediaType.body,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f),
        )
        FilewaySwitch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun ProfileStatTile(label: String, value: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = colors.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                value,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = colors.onSurface,
            )
            Text(label, style = PhoneMediaType.badge, color = colors.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun ProfileShortcutButton(label: String, icon: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val isLight = colors.background.luminance() > 0.5f
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        shape = RoundedCornerShape(12.dp),
        color = colors.primary.copy(alpha = if (isLight) 0.08f else 0.14f),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhoneMediaIcon(icon, null, Modifier.size(18.dp), tint = colors.primary)
            Text(label, style = PhoneMediaType.action, color = colors.primary, maxLines = 1)
        }
    }
}

@Composable
private fun MediaThemeModeSegmentedRow() {
    val context = LocalContext.current
    val mode by MediaThemePreference.observe(context).collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val isLight = colors.background.luminance() > 0.5f
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("影视中心主题", style = PhoneMediaType.body, color = colors.onSurface)
                Text(mode.summary, style = PhoneMediaType.secondary, color = colors.onSurfaceVariant)
            }
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = colors.surfaceContainerHigh,
            border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (isLight) 0.55f else 0.35f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                MediaCenterThemeMode.entries.forEach { option ->
                    val selected = option == mode
                    Surface(
                        onClick = { MediaThemePreference.set(context, option) },
                        modifier = Modifier.weight(1f).heightIn(min = 38.dp),
                        shape = RoundedCornerShape(9.dp),
                        color = if (selected) {
                            if (isLight) colors.surface else colors.primary.copy(alpha = 0.22f)
                        } else {
                            Color.Transparent
                        },
                        shadowElevation = if (selected && isLight) 1.dp else 0.dp,
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                            Text(
                                option.label,
                                style = PhoneMediaType.secondary.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (selected) {
                                    if (isLight) colors.onSurface else colors.primary
                                } else {
                                    colors.onSurfaceVariant
                                },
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
