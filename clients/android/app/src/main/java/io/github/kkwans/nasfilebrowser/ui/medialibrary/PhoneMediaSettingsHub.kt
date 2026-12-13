package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.MediaCatalogHomeState
import io.github.kkwans.nasfilebrowser.data.MediaLibraryRole
import io.github.kkwans.nasfilebrowser.data.MediaLibrarySummary
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusBanner
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusKind
import kotlinx.coroutines.launch

private enum class SettingsPage(val title: String) {
    NAVIGATION("导航菜单"), HOME("首页管理"), CARDS("内容卡片"), DETAILS("详情信息"),
    MEMBERS("用户权限"), TASKS("后台任务"),
}

private data class SettingsEntry(val title: String, val page: SettingsPage? = null,
    val description: String? = null, val action: (() -> Unit)? = null)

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
            SettingsEntry("导航菜单", SettingsPage.NAVIGATION), SettingsEntry("首页管理", SettingsPage.HOME),
            SettingsEntry("内容卡片", SettingsPage.CARDS), SettingsEntry("详情信息", SettingsPage.DETAILS)))
        val media = buildList {
            if (canManageLibraries) add(SettingsEntry("媒体库", action = onLibraries))
            if (canConfigureProvider) add(SettingsEntry("数据源", action = onProvider))
        }
        if (media.isNotEmpty()) add("媒体资料" to media)
        val service = buildList {
            if (managed.isNotEmpty() && onMembers != null) add(SettingsEntry("用户权限", SettingsPage.MEMBERS))
            if (managed.isNotEmpty() && onScanHistory != null) add(SettingsEntry("后台任务", SettingsPage.TASKS))
        }
        if (service.isNotEmpty()) add("服务与管理" to service)
        val watching = buildList {
            if (onPlaybackSettings != null) add(SettingsEntry("播放设置", action = onPlaybackSettings))
            if (onDownloadSettings != null) add(SettingsEntry("下载目录", action = onDownloadSettings))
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
                        IconButton(onClick = onExit) {
                            PhoneMediaIcon(R.drawable.media_ic_sign_out, "退出影视中心")
                        }
                    }
                },
            )
        }
        if (wide) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.width(288.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isLight) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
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
                        SettingsSection(title) {
                            entries.forEach { entry -> SettingsTextRow(entry.title, selected = entry.page != null && entry.page == active) {
                                if (entry.page != null) selectedName = entry.page.name else entry.action?.invoke()
                            } }
                        }
                    }
                }
                VerticalDivider(Modifier.fillMaxHeight(), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f))
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    active?.let { page -> savedStates.SaveableStateProvider(page.name) {
                        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            Text(page.title, style = PhoneMediaType.pageTitle, modifier = Modifier.semantics { heading() })
                            SettingsPageContent(page, preferences, libraries, managed, onMembers, onScanHistory)
                        }
                    } }
                }
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                if (selected == null) {
                    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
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
                                entries.forEach { entry -> SettingsTextRow(entry.title) {
                                    if (entry.page != null) selectedName = entry.page.name else entry.action?.invoke()
                                } }
                            }
                        }
                    }
                } else savedStates.SaveableStateProvider(selected.name) {
                    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        SettingsPageContent(selected, preferences, libraries, managed, onMembers, onScanHistory)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val cardColor = if (isLight) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLow
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.padding(start = 4.dp).semantics { heading() },
            style = phoneMediaTextStyle(13, 18, FontWeight.Medium), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(PhoneMediaRadius.hero), color = cardColor) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun SettingsTextRow(title: String, description: String? = null, selected: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = PhoneMediaType.body, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            if (description != null) Text(description, style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        PhoneMediaIcon(R.drawable.media_ic_caret_right, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsPageContent(page: SettingsPage, preferences: PhoneMediaPreferences?,
    libraries: List<MediaLibrarySummary>, managed: List<MediaLibrarySummary>,
    onMembers: ((String) -> Unit)?, onScanHistory: ((String) -> Unit)?) {
    if (page == SettingsPage.MEMBERS || page == SettingsPage.TASKS) {
        val action = if (page == SettingsPage.MEMBERS) onMembers else onScanHistory
        Text(if (page == SettingsPage.MEMBERS) "选择要管理成员权限的媒体库。" else "选择媒体库，查看扫描和资料任务。",
            style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    if (failed) FilewayStatusBanner("无法保存显示设置，已恢复之前的显示。", FilewayStatusKind.ERROR,
        onAction = { scope.launch { preferences.retry() } }, actionLabel = "重试", onDismiss = preferences::dismissFailure)
    when (page) {
        SettingsPage.NAVIGATION -> {
            Text("设置媒体库快捷导航的显示和排序，仅影响当前账号在本机的显示，不改变媒体库权限。",
                style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SettingsSection("媒体库") {
                SettingsSwitch("显示媒体库快捷导航", value.libraryNavigationEnabled) { enabled ->
                    change { it.copy(libraryNavigationEnabled = enabled) }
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
            SettingsSection("内容视图") {
                SettingsChoice("标准海报", value.catalogView == PhoneMediaView.POSTERS) { change { it.copy(catalogView = PhoneMediaView.POSTERS) } }
                SettingsChoice("图文列表", value.catalogView == PhoneMediaView.DETAILS) { change { it.copy(catalogView = PhoneMediaView.DETAILS) } }
            }
            SettingsSection("卡片密度") {
                SettingsChoice("舒适", value.density == PhoneMediaDensity.COMFORTABLE) { change { it.copy(density = PhoneMediaDensity.COMFORTABLE) } }
                SettingsChoice("紧凑", value.density == PhoneMediaDensity.COMPACT) { change { it.copy(density = PhoneMediaDensity.COMPACT) } }
            }
            SettingsSection("影视中心字体") {
                SettingsChoice("跟随系统", !value.useStandardFont) { change { it.copy(useStandardFont = false) } }
                SettingsChoice("标准无衬线 (Noto Sans SC)", value.useStandardFont) { change { it.copy(useStandardFont = true) } }
            }
        }
        SettingsPage.DETAILS -> {
            Text("片名、返回、播放和必要的季集选择始终可用。", style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    TextButton(onClick = { confirmReset = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text("恢复个人显示默认设置", style = PhoneMediaType.action)
    }
    if (confirmReset) AlertDialog(onDismissRequest = { confirmReset = false },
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
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun SettingsChoice(title: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick)
        .heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = PhoneMediaType.body)
        RadioButton(selected, onClick = null)
    }
}

@Composable
private fun SettingsSortableRow(title: String, checked: Boolean, canMoveUp: Boolean, canMoveDown: Boolean,
    enabled: Boolean = true, onCheckedChange: (Boolean) -> Unit, onMove: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = PhoneMediaType.body, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f))
            Switch(checked, onCheckedChange = null, enabled = enabled)
        }
        IconButton(onClick = { onMove(-1) }, enabled = enabled && canMoveUp, modifier = Modifier.size(48.dp)) {
            PhoneMediaIcon(R.drawable.media_ic_arrow_up, "上移$title", Modifier.size(20.dp))
        }
        IconButton(onClick = { onMove(1) }, enabled = enabled && canMoveDown, modifier = Modifier.size(48.dp)) {
            PhoneMediaIcon(R.drawable.media_ic_arrow_down, "下移$title", Modifier.size(20.dp))
        }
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
    Surface(
        onClick = onClick,
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(12.dp),
        color = colors.primary.copy(alpha = 0.09f),
        border = androidx.compose.foundation.BorderStroke(0.5.dp, colors.primary.copy(alpha = 0.28f)),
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
