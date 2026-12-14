package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.FileLayout
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.ClientState
import io.github.kkwans.nasfilebrowser.app.mediaKey
import io.github.kkwans.nasfilebrowser.app.FileCategory
import io.github.kkwans.nasfilebrowser.data.SearchEnding
import io.github.kkwans.nasfilebrowser.data.SearchResult
import io.github.kkwans.nasfilebrowser.data.SearchScope
import io.github.kkwans.nasfilebrowser.data.CompactGridSize
import io.github.kkwans.nasfilebrowser.ui.adaptive.FileDetailWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayWorkspaceHost
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWorkspaceHost
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletClickAction
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletDirectoryOverview
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletWorkspacePolicy
import io.github.kkwans.nasfilebrowser.ui.adaptive.dismissEmbeddedViewersForSwitch
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme

@Composable internal fun SearchScreen(model: ClientModel, client: ClientState) {
    val state by model.search.state.collectAsStateWithLifecycle()
    val displayed = remember(state.items, state.category, state.categories, state.order) { state.visibleItems }
    val selection = rememberFilewayTaskSelection(listOf(client.previewScope, state.resultBaseWirePath, state.query, state.scope), displayed.map { it.relativePath })
    val chosen = displayed.filter { it.relativePath in selection.ids }.mapNotNull { it.resource(state.resultBasePath, state.resultBaseWirePath) }
    val trash by model.trash.state.collectAsStateWithLifecycle()
    var pendingTrash by remember(client.previewScope) { mutableStateOf<List<io.github.kkwans.nasfilebrowser.app.ResourceRef>?>(null) }
    val colors = FilewayTheme.colors
    val focus = LocalFocusManager.current
    val onBack = LocalFilewayBack.current ?: { model.back(); Unit }
    var details by remember(state.resultBaseWirePath) { mutableStateOf<SearchResult?>(null) }
    val windowLayout = LocalFilewayWindowLayout.current
    val tabletConfig = LocalTabletLayoutConfig.current
    val useDual = tabletConfig.useWorkspaceDualPane(windowLayout)
    val ownHost = remember(client.previewScope) { FilewayWorkspaceHost() }
    val workspaceHost = LocalFilewayWorkspaceHost.current ?: if (useDual) ownHost else null
    val splitController = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalSplitWorkspaceController.current
    val hasSearchedOrResults = state.running || state.items.isNotEmpty() || state.ending != null || state.message != null || client.error != null
    LaunchedEffect(workspaceHost, displayed, hasSearchedOrResults) {
        if (workspaceHost != null && hasSearchedOrResults && workspaceHost.inspectedFile == null && workspaceHost.activeViewerKey == null) {
            val firstRes = displayed.firstOrNull()?.resource(state.resultBasePath, state.resultBaseWirePath)
            if (firstRes != null && !firstRes.directory) {
                val firstResult = displayed.first()
                workspaceHost.inspect(
                    firstRes,
                    onOpen = { model.search.openResult(firstResult) },
                    onLocation = { model.openContainingDirectory(firstRes) },
                )
            }
        }
    }
    LaunchedEffect(workspaceHost, state.query, state.resultBasePath, displayed.size) {
        if (workspaceHost != null) {
            workspaceHost.batchSummary = null
            workspaceHost.directoryOverview = TabletDirectoryOverview(
                title = if (state.query.isBlank()) "搜索文件" else "搜索：${state.query}",
                path = state.resultBasePath,
                totalCount = displayed.size,
                folderCount = 0,
                imageCount = 0,
                videoCount = 0,
                documentCount = 0,
                quickActions = emptyList(),
            )
        }
    }
    fun submit() { if (!model.state.value.busy) { focus.clearFocus(); model.search.submit() } }
    MaterialTheme(colorScheme = colors) {
        Scaffold(containerColor = colors.background) { insets ->
            val layoutDirection = LocalLayoutDirection.current
            val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val topInsets = PaddingValues(
                start = insets.calculateStartPadding(layoutDirection),
                top = insets.calculateTopPadding(),
                end = insets.calculateEndPadding(layoutDirection),
            )
            AnimatedContent(
                targetState = hasSearchedOrResults,
                modifier = Modifier.fillMaxSize().padding(topInsets).consumeWindowInsets(insets).imePadding(),
                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
                label = "searchStageTransition",
            ) { showResultsWorkspace ->
                if (!showResultsWorkspace) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = if (useDual) 16.dp else 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilewayIconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                                FilewayIcon(R.drawable.ic_arrow_back, "返回文件", Modifier.size(22.dp), tint = colors.onBackground)
                            }
                        }
                        Box(
                            Modifier.weight(1f).fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 16.dp + navBottomPadding),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                            ) {
                                Surface(
                                    modifier = Modifier.size(56.dp),
                                    shape = RoundedCornerShape(16.dp),
                                    color = colors.primary.copy(alpha = 0.10f),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        FilewayIcon(R.drawable.ic_search, null, Modifier.size(26.dp), tint = colors.primary)
                                    }
                                }
                                Text(
                                    if (state.scope == SearchScope.GLOBAL) "全局文件搜索" else "搜索当前目录",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = colors.onBackground,
                                    textAlign = TextAlign.Center,
                                )
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(18.dp),
                                    color = colors.surface,
                                    border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.65f)),
                                    shadowElevation = 2.dp,
                                ) {
                                    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                                        FilewaySearchField(
                                            state.query,
                                            { if (!model.state.value.busy) model.search.query(it) },
                                            "输入文件名关键词搜索",
                                            Modifier.fillMaxWidth(),
                                            enabled = !client.busy,
                                            submit = ::submit,
                                        )
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SearchScope.entries.forEach { value ->
                                        FilterChip(
                                            selected = state.scope == value,
                                            onClick = { if (!model.state.value.busy) model.search.scope(value) },
                                            label = { Text(value.label) },
                                            enabled = !client.busy,
                                            colors = libraryChipColors(),
                                        )
                                    }
                                }
                                if (state.scope != SearchScope.GLOBAL && state.resultBasePath.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = colors.surfaceContainer,
                                    ) {
                                        Text(
                                            state.resultBasePath,
                                            style = FilewayTheme.text.metadata,
                                            color = colors.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = if (useDual) 16.dp else 8.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                FilewayIconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                                    FilewayIcon(R.drawable.ic_arrow_back, "返回文件", Modifier.size(22.dp), tint = colors.onBackground)
                                }
                                FilewaySearchField(state.query, { if (!model.state.value.busy) model.search.query(it) },
                                    "搜索文件名", Modifier.weight(1f), enabled = !client.busy, submit = ::submit)
                                if (displayed.isNotEmpty()) {
                                    FilewaySelectionToggle(selection, "多选搜索结果", !client.busy)
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SearchScope.entries.forEach { value ->
                                    FilterChip(
                                        selected = state.scope == value,
                                        onClick = { if (!model.state.value.busy) model.search.scope(value) },
                                        label = { Text(value.label) },
                                        enabled = !client.busy,
                                        colors = libraryChipColors(),
                                    )
                                }
                                if (state.scope != SearchScope.GLOBAL && state.resultBasePath.isNotBlank()) {
                                    Text(
                                        state.resultBasePath,
                                        style = FilewayTheme.text.metadata,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(start = 4.dp),
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                    @Composable
                    fun SearchResultsListPane(modifier: Modifier) {
                        FilewayRefresh(state.running, { if (!state.running && !client.busy && state.query.isNotBlank()) model.search.refresh() }, modifier) {
                            Column(Modifier.fillMaxSize()) {
                                if (selection.active) FilewayTaskSelectionBar(selection, !client.busy && !trash.changing, {
                                    selection.select(if (selection.ids.size == displayed.size) emptyList() else displayed.map { it.relativePath })
                                }) {
                                    if (client.permissions.download) FilewayIconButton({ model.downloadFiles(chosen) }, enabled = !client.busy && chosen.isNotEmpty() && chosen.size == selection.ids.size) {
                                        FilewayIcon(R.drawable.ic_download, "下载所选文件")
                                    }
                                    if (client.permissions.delete) FilewayIconButton({ pendingTrash = chosen }, enabled = !client.busy && !trash.changing && chosen.isNotEmpty() && chosen.size == selection.ids.size) {
                                        FilewayIcon(R.drawable.ic_trash, "将所选文件移入回收站")
                                    }
                                }
                                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    FileCategoryMenu(state.categories.ifEmpty { if (state.category == FileCategory.ALL) emptySet() else setOf(state.category) }, !client.busy, model.search::categories)
                                    Spacer(Modifier.weight(1f))
                                    FileOrderMenu(state.order, enabled = !client.busy, select = model.search::order)
                                    FileLayoutMenu(client.fileLayout, enabled = !client.busy, compactGridSize = client.compactGridSize,
                                        onCompactGridSize = model::compactGridSize, select = model::fileLayout)
                                }
                                FileCollection(displayed, client.fileLayout, Modifier.weight(1f), "搜索结果",
                                    resetKey = listOf(client.previewScope, state.resultBaseWirePath, state.query, state.scope, state.categories, state.category, state.order), keyOf = { it.relativePath }, compactGridSize = client.compactGridSize, header = {
                                    Column {
                                        val active = state.running || state.openingPath != null || client.busy
                                        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            if (active) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.primary)
                                            val label = when {
                                                client.busy -> client.stage.ifBlank { "正在加载" }
                                                state.openingPath != null -> "正在确认文件"
                                                state.running -> if (state.items.isEmpty()) "正在搜索" else "已收到 ${state.items.size} 项，正在搜索"
                                                state.ending == SearchEnding.COMPLETED -> "找到 ${state.items.size} 项"
                                                state.items.isNotEmpty() -> "已保留 ${state.items.size} 项"
                                                else -> if (state.scope == SearchScope.GLOBAL) "搜索全部文件" else "搜索这个目录"
                                            }
                                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = colors.onBackground)
                                            if (active) FilewayTextButton(onClick = { model.search.cancel(); if (client.busy) model.cancel() }) { Text("取消") }
                                        }
                                        val message = client.error ?: state.message
                                        if (message != null) Text(message, style = MaterialTheme.typography.bodyLarge,
                                            color = if (state.ending == SearchEnding.FAILED || client.error != null) MaterialTheme.colorScheme.error else colors.onSurfaceVariant,
                                            modifier = Modifier.padding(bottom = 8.dp))
                                        if (!active && state.ending in setOf(SearchEnding.FAILED, SearchEnding.TIMEOUT, SearchEnding.LIMIT, SearchEnding.CANCELED)) {
                                            FilewayTextButton(onClick = ::submit) { Text("重新搜索") }
                                        }
                                        if (!active && state.items.isEmpty() && state.message == null && client.error == null) {
                                            Text("没有匹配的文件。试试更短的关键词或扩大范围。",
                                                style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, modifier = Modifier.padding(bottom = 16.dp))
                                        }
                                        if (!active && state.items.isNotEmpty() && displayed.isEmpty()) {
                                            Text("当前搜索结果中没有此类型的文件。", color = colors.onSurfaceVariant)
                                            FilewayTextButton(onClick = { model.search.category(FileCategory.ALL) }) { Text("显示全部结果") }
                                        }
                                    }
                                },
                                    footer = if (navBottomPadding > 0.dp) {
                                        { Spacer(Modifier.height(navBottomPadding)) }
                                    } else null,
                                ) { result ->
                                    val resource = result.resource(state.resultBasePath, state.resultBaseWirePath)
                                    SearchResultRow(model, result, state.resultBasePath, state.resultBaseWirePath, client.fileLayout,
                                        state.scope, state.openingPath == result.relativePath, enabled = !client.busy, compactGridSize = client.compactGridSize,
                                        open = { if (selection.active) selection.toggle(result.relativePath) else if (!model.state.value.busy) { focus.clearFocus(); workspaceHost?.clearInspection(); model.search.openResult(result) } },
                                        details = {
                                            if (workspaceHost != null && resource != null) {
                                                focus.clearFocus()
                                                when (tabletConfig.resolveClickAction(TabletWorkspacePolicy.actionFor(resource))) {
                                                    TabletClickAction.ENTER_DIRECTORY -> {
                                                        workspaceHost.clearInspection()
                                                        model.search.openResult(result)
                                                    }
                                                    TabletClickAction.STAGE_VIDEO, TabletClickAction.INSPECT_FILE -> {
                                                        dismissEmbeddedViewersForSwitch(model)
                                                        workspaceHost.inspect(
                                                            resource,
                                                            onOpen = { model.search.openResult(result) },
                                                            onLocation = { model.openContainingDirectory(resource) },
                                                        )
                                                    }
                                                    TabletClickAction.OPEN_EMBEDDED -> {
                                                        workspaceHost.clearInspection()
                                                        dismissEmbeddedViewersForSwitch(model)
                                                        model.search.openResult(result)
                                                    }
                                                    TabletClickAction.OPEN_FULLSCREEN -> {
                                                        workspaceHost.clearInspection()
                                                        dismissEmbeddedViewersForSwitch(model)
                                                        splitController?.setDetailFullscreen(true)
                                                        model.search.openResult(result)
                                                    }
                                                }
                                            } else {
                                                details = result
                                            }
                                        },
                                        onMoreClick = if (workspaceHost != null && resource != null) {
                                            {
                                                focus.clearFocus()
                                                dismissEmbeddedViewersForSwitch(model)
                                                workspaceHost.inspect(
                                                    resource,
                                                    onOpen = { model.search.openResult(result) },
                                                    onLocation = { model.openContainingDirectory(resource) },
                                                )
                                            }
                                        } else null,
                                        focused = workspaceHost != null && resource != null && workspaceHost.focusedFileKey == resource.mediaKey,
                                        selected = if (selection.active) result.relativePath in selection.ids else null,
                                        onSelect = { selection.start(result.relativePath) })
                                }
                            }
                        }
                    }
                    if (useDual && workspaceHost != null) {
                        val splitState = rememberFilewaySplitWorkspaceState(
                            sceneKey = "search",
                            spec = SplitPaneSpec(defaultRatio = tabletConfig.primaryWorkspaceDefaultRatio(), minLeftDp = 300f, minRightDp = 360f),
                        )
                        CompositionLocalProvider(LocalFilewayWorkspaceHost provides workspaceHost) {
                            FilewaySplitWorkspace(
                                state = splitState,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                listPane = { SearchResultsListPane(Modifier.fillMaxSize()) },
                                detailPane = {
                                    FileDetailWorkspace(
                                        model = model,
                                        state = client,
                                        host = workspaceHost,
                                        splitState = splitState,
                                        onRequestBack = onBack,
                                    )
                                },
                            )
                        }
                    } else {
                        SearchResultsListPane(Modifier.weight(1f).fillMaxWidth())
                    }
                    }
                }
            }
        }
        pendingTrash?.let { files -> FilewayAlertDialog(onDismissRequest = { if (!trash.changing) pendingTrash = null }, title = { Text("将 ${files.size} 项移入回收站？") },
            text = { Column { Text("可从回收站恢复，收藏和标签会同步更新。"); trash.error?.let { Text(it, color = colors.error) } } },
            confirmButton = { FilewayButton({ model.trash.moveAll(files, { file ->
                val removed = displayed.filter { it.resource(state.resultBasePath, state.resultBaseWirePath)?.mediaKey == file.mediaKey }.map { it.relativePath }.toSet()
                selection.select(selection.ids - removed)
            }, { pendingTrash = null; selection.close(); model.search.refresh() }) }, enabled = !trash.changing) { Text("移入回收站") } },
            dismissButton = { FilewayOutlinedButton({ pendingTrash = null }, enabled = !trash.changing) { Text("取消") } }) }
        details?.let { result ->
            val resource = result.resource(state.resultBasePath, state.resultBaseWirePath)
            if (resource != null) FileDetailsDialog(resource, model = model, openEnabled = !client.busy,
                actions = { FileActions(model, resource) { details = null } },
                onLocation = { details = null; model.openContainingDirectory(resource) },
                onOpen = { if (!model.state.value.busy) { details = null; model.search.openResult(result) } }, onDismiss = { details = null })
            else FilewayAlertDialog(onDismissRequest = { details = null }, shape = RoundedCornerShape(12.dp), containerColor = colors.background,
                title = { Text("文件详情", style = MaterialTheme.typography.titleLarge) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()).semantics { contentDescription = "文件详情内容" }, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(result.name, style = MaterialTheme.typography.bodyLarge)
                        Text(state.resultBasePath.trimEnd('/') + "/" + result.relativePath, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                },
                confirmButton = { FilewayTextButton(onClick = { if (!model.state.value.busy) { details = null; model.search.openResult(result) } }, enabled = !client.busy) { Text("打开") } },
                dismissButton = { FilewayTextButton(onClick = { details = null }) { Text("关闭") } })
        }
    }
}

@Composable private fun SearchResultRow(model: ClientModel, result: SearchResult, basePath: String, baseWirePath: String,
    layout: FileLayout, scope: SearchScope, opening: Boolean, enabled: Boolean, compactGridSize: CompactGridSize, open: () -> Unit, details: () -> Unit,
    onMoreClick: (() -> Unit)? = null, focused: Boolean = false, selected: Boolean?, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val resource = remember(result, basePath, baseWirePath) { result.resource(basePath, baseWirePath) }
    Column(Modifier.fillMaxWidth()) {
        if (resource != null) FileEntry(model, resource, layout,
            enabled, open, details, location = when (scope) {
                SearchScope.CURRENT -> null
                SearchScope.RECURSIVE -> result.relativePath.substringBeforeLast('/', "").ifBlank { null }
                SearchScope.GLOBAL -> resource.path.substringBeforeLast('/', "").ifEmpty { "/" }
            }, compactGridSize = compactGridSize, selected = selected, onSelect = onSelect, focused = focused, onMoreClick = onMoreClick)
        else Column(Modifier.fillMaxWidth().combinedClickable(onClick = if (selected != null) open else details, onDoubleClick = if (selected == null) open else null, onLongClick = onSelect,
            onLongClickLabel = "多选文件", role = Role.Button, enabled = enabled).padding(vertical = 12.dp)) {
            Text(result.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("文件名编码无法确认", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (opening) Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text("正在确认文件", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}
