package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.*
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayCenteredEmptyStage

private fun favoriteColor(value: String, fallback: Color): Color = try { Color(android.graphics.Color.parseColor(value)) } catch (_: Exception) { fallback }

@Composable internal fun FavoritesScreen(model: ClientModel, client: ClientState) {
    val state by model.favorites.state.collectAsStateWithLifecycle()
    var filter by rememberSaveable(state.scope) { mutableStateOf<String?>(null) }
    var editing by remember(state.scope) { mutableStateOf<Favorite?>(null) }
    var details by remember(state.scope) { mutableStateOf<Favorite?>(null) }
    var managing by rememberSaveable(state.scope) { mutableStateOf(false) }
    val enabled = !state.loading && !state.changing && !client.busy
    LaunchedEffect(state.scope) { model.favorites.refresh() }
    LaunchedEffect(state.groups) { if (!filter.isNullOrEmpty() && state.groups.none { it.id == filter }) filter = null }
    val items = state.items.filter { filter == null || it.groupId == filter }
    val selection = rememberFilewayTaskSelection(state.scope to filter, items.map { it.id })
    val windowLayout = LocalFilewayWindowLayout.current
    val useDual = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig.current.useWorkspaceDualPane(windowLayout)
    LaunchedEffect(useDual, items) {
        if (useDual && (details == null || items.none { it.id == details?.id })) {
            details = items.firstOrNull()
        }
    }
    LibraryScaffold(model, LibrarySection.FAVORITES, actions = {
        FilewaySelectionToggle(selection, "多选收藏", enabled && items.isNotEmpty())
        FilewayIconButton({ managing = true }, enabled = enabled && state.loaded) { FilewayIcon(R.drawable.ic_settings, "管理收藏分组") }
    }) {
        @Composable fun FavoritesListColumn(modifier: Modifier) {
            Column(modifier) {
            if (selection.active) FilewayTaskSelectionBar(selection, enabled, {
                selection.select(if (selection.ids.size == items.size) emptyList() else items.map { it.id })
            }) {
                FilewayIconButton({ model.favorites.removeSelected(selection.ids, state.scope, selection::close) }, enabled = enabled && selection.ids.isNotEmpty()) {
                    FilewayIcon(R.drawable.ic_bookmark, "取消所选收藏")
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val chipColors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = .10f),
                    selectedLabelColor = MaterialTheme.colorScheme.primary, selectedLeadingIconColor = MaterialTheme.colorScheme.primary)
                FilterChip(filter == null, { filter = null }, { Text("全部 ${state.items.size}") }, colors = chipColors)
                FilterChip(filter == "", { filter = "" }, { Text("未分组") }, colors = chipColors)
                state.groups.forEach { group -> FilterChip(filter == group.id, { filter = group.id }, { Text(group.name) },
                    colors = chipColors,
                    leadingIcon = { Box(Modifier.size(8.dp).background(favoriteColor(group.color, MaterialTheme.colorScheme.primary), CircleShape)) }) }
            }
            if (state.loading || state.changing || client.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            (state.error ?: client.error)?.let { message -> Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                FilewayTextButton(onClick = model.favorites::refresh, enabled = enabled) { Text("刷新") }
            } }
            FilewayToast(state.notice)
            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            if (state.loaded && items.isEmpty() && !state.loading && state.error == null) {
                FilewayCenteredEmptyStage(
                    icon = R.drawable.ic_bookmark,
                    title = if (state.items.isEmpty()) "常用文件，随手收藏" else if (filter == "") "还没有未分组的收藏" else "这个分组还没有收藏",
                    description = if (state.items.isEmpty()) "长按文件或文件夹，在详情中加入收藏。这里与网页端同步。" else "试试其他分组，或在收藏的更多菜单中调整分组。",
                    actionLabel = if (state.items.isEmpty()) "浏览文件" else "查看全部收藏",
                    onAction = { if (state.items.isEmpty()) model.tab("files") else filter = null },
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = navBottom),
                    iconContent = if (state.items.isEmpty()) ({
                        io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusIcon(
                            io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusAnimation.EMPTY_FAVORITES,
                            state.scope,
                            Modifier.size(48.dp),
                            play = LocalFilewayPageActive.current,
                        )
                    }) else null,
                )
            } else LazyColumn(Modifier.weight(1f).semantics { contentDescription = "服务端收藏列表" }, contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 12.dp + navBottom), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(items, key = { it.id }) { favorite ->
                    var menu by remember(favorite.id) { mutableStateOf(false) }
                    val basename = libraryBasename(favorite.path)
                    LibraryObjectCard(favorite.name.ifEmpty { basename }, libraryLocation(favorite.path), R.drawable.ic_bookmark,
                        onOpen = { if (selection.active) selection.toggle(favorite.id) else details = favorite }, enabled = enabled,
                        onDoubleClick = if (favorite.openable) ({ model.openFavorite(favorite, state.scope) }) else null,
                        selected = favorite.id in selection.ids || (useDual && details?.id == favorite.id), selectionMode = selection.active,
                        onLongClick = { selection.start(favorite.id) },
                        summary = if (filter == null) state.groups.firstOrNull { it.id == favorite.groupId }?.name else null,
                        trailing = {
                            if (!selection.active) Box {
                                FilewayIconButton({ menu = true }, enabled = enabled) { FilewayIcon(R.drawable.ic_more_actions, "收藏更多：${favorite.name.ifEmpty { basename }}") }
                                FilewayMenu(menu, { menu = false }, items = listOf(
                                    FilewayMenuEntry("detail", "文件详情", R.drawable.ic_info),
                                    FilewayMenuEntry("edit", "编辑收藏", R.drawable.ic_edit),
                                    FilewayMenuEntry("up", "上移", R.drawable.ic_expand_less, enabled = state.items.firstOrNull()?.id != favorite.id),
                                    FilewayMenuEntry("down", "下移", R.drawable.ic_expand_more, enabled = state.items.lastOrNull()?.id != favorite.id),
                                    FilewayMenuEntry("remove", "取消收藏", R.drawable.ic_bookmark),
                                ), onItemClick = { item ->
                                    menu = false
                                    when (item.key) {
                                        "detail" -> details = favorite
                                        "edit" -> editing = favorite
                                        "up" -> model.favorites.move(favorite, -1)
                                        "down" -> model.favorites.move(favorite, 1)
                                        "remove" -> model.favorites.remove(favorite) {}
                                    }
                                })
                            }
                        }) {
                        if (favorite.name.isNotEmpty() && favorite.name != basename) Text("原名 · $basename", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!favorite.openable) Text("原始路径待确认，打开前请刷新核对", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            }
        }
        val activeFavorite = details?.let { d -> items.firstOrNull { it.id == d.id } }
        if (useDual && (items.isNotEmpty() || activeFavorite != null)) {
            val splitState = rememberFilewaySplitWorkspaceState(
                sceneKey = "library_favorites",
                spec = SplitPaneSpec(defaultRatio = 0.44f, minLeftDp = 300f, minRightDp = 360f),
            )
            FilewaySplitWorkspace(
                state = splitState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                listPane = { FavoritesListColumn(Modifier.fillMaxSize()) },
                detailPane = {
                    if (activeFavorite != null) {
                        FavoriteInlineDetailPane(
                            model = model,
                            favorite = activeFavorite,
                            state = state,
                            enabled = enabled,
                            onEdit = { editing = it },
                            onDismiss = { details = null },
                        )
                    } else {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                FilewayIcon(R.drawable.ic_bookmark, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                                Text("共 ${items.size} 项收藏", style = MaterialTheme.typography.titleMedium)
                                Text("点击左侧收藏项即可在此查看详情、管理分组或快速打开。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                },
            )
        } else {
            FavoritesListColumn(Modifier.weight(1f).fillMaxWidth())
        }
    }
    if (!useDual) details?.let { favorite -> FavoriteDetailsSheet(model, favorite, state, enabled,
        onEdit = { details = null; editing = it }, onDismiss = { details = null }) }
    editing?.let { item ->
        var name by remember(item.id) { mutableStateOf(item.name) }
        var group by remember(item.id) { mutableStateOf(item.groupId) }
        FilewayAlertDialog(onDismissRequest = { if (!state.changing) editing = null }, title = { Text("编辑收藏") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.changing) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedTextField(name, { name = it }, label = { Text("显示名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = enabled)
                Text(item.path, style = MaterialTheme.typography.bodySmall)
                Text("收藏分组", style = MaterialTheme.typography.titleSmall)
                FavoriteGroupChoice("", "未分组", group, enabled) { group = "" }
                state.groups.forEach { folder -> FavoriteGroupChoice(folder.id, folder.name, group, enabled) { group = folder.id } }
                Row {
                    FilewayTextButton(onClick = { model.favorites.move(item, -1) }, enabled = enabled && state.items.firstOrNull()?.id != item.id) { Text("上移") }
                    FilewayTextButton(onClick = { model.favorites.move(item, 1) }, enabled = enabled && state.items.lastOrNull()?.id != item.id) { Text("下移") }
                    FilewayTextButton(onClick = { model.favorites.remove(item) { editing = null } }, enabled = enabled) { Text("取消收藏") }
                }
            }
        }, confirmButton = { FilewayTextButton(onClick = { model.favorites.update(item, name, group) { editing = null } }, enabled = enabled && name.isNotBlank()) { Text(if (state.changing) "正在保存" else "保存") } },
            dismissButton = { FilewayTextButton(onClick = { editing = null }, enabled = !state.changing) { Text("取消") } })
    }
    if (managing) FavoriteGroupsDialog(model) { managing = false }
}

/** Resolve collection records before offering file operations: a favourite does not store type or size. */
@Composable private fun FavoriteDetailsSheet(model: ClientModel, favorite: Favorite, state: FavoritesState,
    enabled: Boolean, onEdit: (Favorite) -> Unit, onDismiss: () -> Unit) {
    if (!LocalFilewayPageActive.current) return
    val sourceScope = remember(favorite.id) { state.scope }
    var resource by remember(favorite.id, sourceScope) { mutableStateOf<ResourceRef?>(null) }
    var error by remember(favorite.id, sourceScope) { mutableStateOf<String?>(null) }
    var attempt by remember(favorite.id, sourceScope) { mutableIntStateOf(0) }
    var loading by remember(favorite.id, sourceScope) { mutableStateOf(true) }
    LaunchedEffect(favorite.id, sourceScope, attempt) {
        loading = true; error = null
        try {
            check(favorite.openable) { "收藏的原始路径无法确认，请先刷新收藏" }
            check(model.favorites.state.value.scope == sourceScope) { "收藏来源已切换" }
            val result = model.resourceMetadata(ResourceRef(favorite.path, favorite.wirePath, libraryBasename(favorite.path), false, "", 0))
            check(model.favorites.state.value.scope == sourceScope) { "收藏来源已切换" }
            resource = result
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            error = failure.message ?: "文件信息暂时无法读取"
        } finally { loading = false }
    }
    LaunchedEffect(state.scope, state.items) {
        if (state.scope != sourceScope || state.loaded && state.items.none { it.id == favorite.id && it.path == favorite.path && it.wirePath == favorite.wirePath }) onDismiss()
    }
    val actions = listOf(
        FilewayMenuEntry("edit", "编辑收藏", R.drawable.ic_edit, enabled = enabled),
        FilewayMenuEntry("remove", "取消收藏", R.drawable.ic_bookmark, enabled = enabled),
        FilewayMenuEntry("location", "所在目录", R.drawable.ic_folder, enabled = enabled && resource != null, accessibilityLabel = "打开所在目录"),
    )
    fun perform(action: String) {
        val current = state.items.firstOrNull { it.id == favorite.id } ?: return
        if (!enabled || state.scope != sourceScope || current.path != favorite.path || current.wirePath != favorite.wirePath) return
        when (action) {
            "edit" -> onEdit(current)
            "remove" -> model.favorites.remove(current, onDismiss)
            "location" -> resource?.let { onDismiss(); model.openContainingDirectory(it) }
        }
    }
    val footer: @Composable RowScope.() -> Unit = { FilewaySheetActions(actions, ::perform) }
    val file = resource ?: ResourceRef(favorite.path, favorite.wirePath, libraryBasename(favorite.path), false, "", 0)
    FileDetailsDialog(file, model = model, readMetadata = false, openEnabled = enabled, footerActions = footer,
        load = FileDetailsLoad(resource, loading, error) { attempt++ },
        actions = { FileActions(model, file, showFavorite = false, onMoved = onDismiss) },
        additionalActions = { state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) } }, onDismiss = onDismiss)
}

@Composable private fun FavoriteInlineDetailPane(
    model: ClientModel,
    favorite: Favorite,
    state: FavoritesState,
    enabled: Boolean,
    onEdit: (Favorite) -> Unit,
    onDismiss: () -> Unit,
) {
    val sourceScope = remember(favorite.id) { state.scope }
    var resource by remember(favorite.id, sourceScope) { mutableStateOf<ResourceRef?>(null) }
    var error by remember(favorite.id, sourceScope) { mutableStateOf<String?>(null) }
    var attempt by remember(favorite.id, sourceScope) { mutableIntStateOf(0) }
    var loading by remember(favorite.id, sourceScope) { mutableStateOf(true) }
    LaunchedEffect(favorite.id, sourceScope, attempt) {
        loading = true; error = null
        try {
            check(favorite.openable) { "收藏的原始路径无法确认，请先刷新收藏" }
            check(model.favorites.state.value.scope == sourceScope) { "收藏来源已切换" }
            val result = model.resourceMetadata(ResourceRef(favorite.path, favorite.wirePath, libraryBasename(favorite.path), false, "", 0))
            check(model.favorites.state.value.scope == sourceScope) { "收藏来源已切换" }
            resource = result
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            error = failure.message ?: "文件信息暂时无法读取"
        } finally { loading = false }
    }
    val file = resource ?: ResourceRef(favorite.path, favorite.wirePath, libraryBasename(favorite.path), false, "", 0)
    val foreground = remember(favorite.id) { FileOperationForeground() }
    DisposableEffect(foreground) { onDispose { foreground.close() } }
    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(favorite.name.ifEmpty { libraryBasename(favorite.path) }, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                FilewayIconButton(onDismiss) { FilewayIcon(R.drawable.ic_close, "关闭详情") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilewayButton({ model.openFavorite(favorite, sourceScope) }, enabled = enabled && favorite.openable, modifier = Modifier.weight(1f)) { Text("打开") }
                FilewayOutlinedButton({ resource?.let { model.openContainingDirectory(it) } }, enabled = enabled && resource != null) { Text("所在目录") }
                FilewayOutlinedButton({ onEdit(favorite) }, enabled = enabled) { Text("编辑") }
                FilewayOutlinedButton({ model.favorites.remove(favorite, onDismiss) }, enabled = enabled) { Text("取消收藏") }
            }
            HorizontalDivider()
            CompositionLocalProvider(LocalFileOperationForeground provides foreground) {
                FileDetailsBody(
                    file = file,
                    model = model,
                    readMetadata = false,
                    openEnabled = enabled,
                    load = FileDetailsLoad(resource, loading, error) { attempt++ },
                    actions = { FileActions(model, file, showFavorite = false, onMoved = onDismiss) },
                    additionalActions = { state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) } },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

@Composable private fun FavoriteGroupChoice(id: String, name: String, selected: String, enabled: Boolean = true, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = id == selected, enabled = enabled, role = Role.RadioButton, onClick = choose), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(id == selected, onClick = null, enabled = enabled); Text(name, Modifier.padding(start = 8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun FavoriteGroupsDialog(model: ClientModel, dismiss: () -> Unit) {
    val state by model.favorites.state.collectAsStateWithLifecycle()
    var create by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<FavoriteGroup?>(null) }
    var deleting by remember { mutableStateOf<FavoriteGroup?>(null) }
    val enabled = !state.changing && !state.loading
    FilewayAlertDialog(onDismissRequest = { if (!state.changing) dismiss() }, title = { Text("收藏分组") }, text = {
        Column {
            if (state.changing) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (state.groups.isEmpty()) Text("用分组整理电影、照片和常用文件夹。", style = MaterialTheme.typography.bodyMedium)
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(state.groups, key = { it.id }) { group ->
                    var menu by remember(group.id) { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(favoriteColor(group.color, MaterialTheme.colorScheme.primary), CircleShape))
                        Text(group.name, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.titleSmall)
                        Box {
                            FilewayIconButton({ menu = true }, enabled = enabled) { FilewayIcon(R.drawable.ic_more_actions, "分组更多：${group.name}") }
                            FilewayMenu(menu, { menu = false }, items = listOf(
                                FilewayMenuEntry("edit", "编辑分组", R.drawable.ic_edit),
                                FilewayMenuEntry("up", "上移", R.drawable.ic_expand_less, enabled = state.groups.firstOrNull()?.id != group.id),
                                FilewayMenuEntry("down", "下移", R.drawable.ic_expand_more, enabled = state.groups.lastOrNull()?.id != group.id),
                                FilewayMenuEntry("delete", "删除分组", R.drawable.ic_trash, destructive = true),
                            )) { item ->
                                menu = false
                                when (item.key) {
                                    "edit" -> editing = group
                                    "up" -> model.favorites.moveGroup(group, -1)
                                    "down" -> model.favorites.moveGroup(group, 1)
                                    "delete" -> deleting = group
                                }
                            }
                        }
                    }
                }
            }
        }
    }, confirmButton = { FilewayTextButton({ create = true }, enabled = enabled) { Text("新建分组") } }, dismissButton = { FilewayTextButton(dismiss, enabled = !state.changing) { Text("完成") } })
    if (create || editing != null) {
        val group = editing
        var name by remember(group) { mutableStateOf(group?.name.orEmpty()) }
        var color by remember(group) { mutableStateOf(group?.color ?: "#3F72D8") }
        val palette = listOf("#E5484D", "#D95876", "#F06A5B", "#F28C28", "#DDAA1D", "#D6BE21", "#86B83E", "#35A867", "#2AA889", "#28AFC0", "#3A9BD9", "#3F72D8", "#5B62D9", "#7656C9", "#9B4DB5", "#C34F90", "#758195")
        FilewayAlertDialog(onDismissRequest = { if (!state.changing) { create = false; editing = null } }, title = { Text(if (group == null) "新建分组" else "编辑分组") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.changing) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedTextField(name, { name = it }, modifier = Modifier.fillMaxWidth(), label = { Text("分组名称") }, singleLine = true, enabled = enabled)
                Text("标记颜色", style = MaterialTheme.typography.titleSmall)
                FlowRow {
                    palette.forEachIndexed { index, value -> Box(Modifier.size(48.dp).selectable(selected = value == color, enabled = enabled, role = Role.RadioButton) { color = value }
                        .semantics { contentDescription = "分组颜色 ${index + 1}" }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(28.dp).border(if (value == color) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .padding(3.dp).background(favoriteColor(value, MaterialTheme.colorScheme.primary), CircleShape))
                    } }
                }
            }
        }, confirmButton = { FilewayTextButton({ model.favorites.saveGroup(group, name, color) { create = false; editing = null } }, enabled = enabled && name.isNotBlank()) { Text(if (state.changing) "正在保存" else "保存") } },
            dismissButton = { FilewayTextButton({ create = false; editing = null }, enabled = !state.changing) { Text("取消") } })
    }
    deleting?.let { group -> FilewayAlertDialog(onDismissRequest = { deleting = null }, title = { Text("删除分组“${group.name}”？") },
        text = { Text("组内收藏将移到“未分组”，文件保持原位。网页端也会同步此变更。") },
        confirmButton = { FilewayTextButton({ model.favorites.removeGroup(group); deleting = null }, enabled = enabled) { Text("删除分组") } },
        dismissButton = { FilewayTextButton({ deleting = null }) { Text("取消") } }) }
}
