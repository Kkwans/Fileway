package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.FileLayout
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.ClientState
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.app.FileCategory
import io.github.kkwans.nasfilebrowser.app.mediaKind
import io.github.kkwans.nasfilebrowser.data.collectionPath
import io.github.kkwans.nasfilebrowser.data.FileTransferAction
import io.github.kkwans.nasfilebrowser.data.DirectoryCrumb
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWorkspaceHost
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletBatchAction
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletBatchSummary
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletClickAction
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletDirectoryOverview
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletQuickAction
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletWorkspacePolicy
import io.github.kkwans.nasfilebrowser.ui.adaptive.dismissEmbeddedViewersForSwitch
import io.github.kkwans.nasfilebrowser.ui.adaptive.filewayHardwareShortcuts
import io.github.kkwans.nasfilebrowser.app.MediaKind
import io.github.kkwans.nasfilebrowser.app.mediaKey
import io.github.kkwans.nasfilebrowser.data.DocumentPreviewKind
import io.github.kkwans.nasfilebrowser.data.documentPreviewKind
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme

/** Official reference: restrained chrome, cover-led content and compact directory entries. */
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun BrowserScreen(model: ClientModel, state: ClientState, onOpenLocalVideo: () -> Unit) {
    val colors = FilewayTheme.colors
    val layout = state.fileLayout
    val tags by model.tags.state.collectAsStateWithLifecycle()
    LaunchedEffect(tags.scope) { if (tags.scope.isNotEmpty()) model.tags.refresh() }
    val browserContext = androidx.compose.ui.platform.LocalContext.current
    val visibilityMode by remember(browserContext) { FileVisibilityRules.mode(browserContext) }.collectAsStateWithLifecycle()
    LaunchedEffect(state.previewScope, state.wirePath) {
        val dirKey = "${state.previewScope}|${state.wirePath}"
        val savedName = FileVisibilityRules.directorySortOrder(browserContext, dirKey)
        val restored = io.github.kkwans.nasfilebrowser.app.FileOrder.entries.firstOrNull { it.name == savedName }
            ?: io.github.kkwans.nasfilebrowser.app.FileOrder.NEWEST
        if (state.fileOrder != restored) {
            model.restoreFileOrder(restored)
        }
    }
    var foldedExpanded by remember(state.previewScope, state.wirePath) { mutableStateOf(false) }
    val rawDisplayed = remember(state.files, state.fileCategory, state.fileCategories, state.fileOrder, tags.items, tags.filterId, tags.globalFilter) { model.directoryItems() }
    val partition = remember(rawDisplayed, visibilityMode) {
        FileVisibilityRules.split(rawDisplayed, visibilityMode) { it.name }
    }
    val normalDisplayed = partition.normal
    val hiddenDisplayed = if (foldedExpanded) partition.hidden else emptyList()
    val foldedCount = partition.hidden.size
    val displayed = remember(normalDisplayed, hiddenDisplayed) { normalDisplayed + hiddenDisplayed }
    var details by remember(state.previewScope, state.wirePath) { mutableStateOf<ResourceRef?>(null) }
    var createMenu by remember(state.previewScope, state.wirePath) { mutableStateOf(false) }
    var selecting by remember(state.previewScope, state.wirePath) { mutableStateOf(false) }
    var selected by remember(state.previewScope, state.wirePath) { mutableStateOf(emptySet<String>()) }
    fun key(file: ResourceRef) = file.wirePath.ifEmpty { file.path }
    val shownKeys = displayed.map(::key).toSet()
    LaunchedEffect(shownKeys) { selected = selected.intersect(shownKeys) }
    val chosen = displayed.filter { key(it) in selected }
    val downloads by model.downloads.state.collectAsStateWithLifecycle()
    val trash by model.trash.state.collectAsStateWithLifecycle()
    val operations by model.fileOperations.state.collectAsStateWithLifecycle()
    val uploads by model.uploads.state.collectAsStateWithLifecycle()
    var browserMenu by remember(state.previewScope, state.wirePath) { mutableStateOf(false) }
    val uploadFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) model.uploads.prepare(files = uris) else model.uploads.cancelSelection()
    }
    val uploadFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) model.uploads.prepare(tree = uri) else model.uploads.cancelSelection()
    }
    LaunchedEffect(operations.lastTask?.id) {
        if (operations.lastTask != null) {
            selected = selected - operations.lastSources.map(::key).toSet()

        }
    }
    LaunchedEffect(operations.scope, operations.batchCompletion) {
        selected = selected - operations.lastBatchSources.map(::key).toSet()
        if (operations.lastBatchSources.isNotEmpty() && selected.isEmpty()) selecting = false
    }
    var batchKind by remember(state.previewScope, state.wirePath) { mutableStateOf("") }
    var pendingTrash by remember(state.previewScope, state.wirePath) { mutableStateOf<List<ResourceRef>?>(null) }
    var trashAttempted by remember(state.previewScope, state.wirePath) { mutableStateOf(false) }
    val selectionBusy = downloads.busy || trash.changing || operations.changing
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val workspaceHost = LocalFilewayWorkspaceHost.current
    val tabletConfig = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig.current
    val splitController = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalSplitWorkspaceController.current

    LaunchedEffect(state.files.isEmpty(), state.error, workspaceHost) {
        if (state.files.isEmpty() && state.error != null) {
            details = null
            pendingTrash = null
            selected = emptySet()
            selecting = false
            workspaceHost?.clearInspection()
        }
    }

    fun handleWorkspaceTap(file: ResourceRef) {
        val host = workspaceHost ?: return
        when (tabletConfig.resolveClickAction(TabletWorkspacePolicy.actionFor(file))) {
            TabletClickAction.ENTER_DIRECTORY -> {
                host.clearInspection()
                model.open(file)
            }
            TabletClickAction.STAGE_VIDEO, TabletClickAction.INSPECT_FILE -> {
                dismissEmbeddedViewersForSwitch(model)
                host.inspect(file, onOpen = { model.open(file) })
            }
            TabletClickAction.OPEN_EMBEDDED -> {
                host.clearInspection()
                dismissEmbeddedViewersForSwitch(model)
                model.open(file)
            }
            TabletClickAction.OPEN_FULLSCREEN -> {
                host.clearInspection()
                dismissEmbeddedViewersForSwitch(model)
                splitController?.setDetailFullscreen(true)
                model.open(file)
            }
        }
    }

    fun stepFocusedFile(delta: Int) {
        val host = workspaceHost ?: return
        if (selecting || displayed.isEmpty() || state.busy) return
        val currentIdx = displayed.indexOfFirst { it.mediaKey == host.focusedFileKey }
        val nextIdx = if (currentIdx < 0) 0 else (currentIdx + delta).coerceIn(displayed.indices)
        val target = displayed[nextIdx]
        if (target.directory) {
            dismissEmbeddedViewersForSwitch(model)
            host.inspect(target, onOpen = { model.open(target) })
        } else {
            handleWorkspaceTap(target)
        }
    }

    // Publish directory overview & multi-select batch summary to the right tablet workspace (zero-I/O category counts only).
    LaunchedEffect(workspaceHost, state.path, state.wirePath, displayed, state.permissions, state.busy, selectionBusy, uploads.busy, uploads.selecting) {
        if (workspaceHost != null) {
            val dirName = state.path.trimEnd('/').substringAfterLast('/').ifBlank { "根目录" }
            val folderCount = displayed.count { it.directory }
            val imageCount = displayed.count { !it.directory && it.mediaKind() == MediaKind.IMAGE }
            val videoCount = displayed.count { !it.directory && it.mediaKind() == MediaKind.VIDEO }
            val audioCount = displayed.count { !it.directory && it.mediaKind() == MediaKind.AUDIO }
            val otherCount = (displayed.size - folderCount - imageCount - videoCount - audioCount).coerceAtLeast(0)
            val docCount = displayed.count { !it.directory && documentPreviewKind(it) != DocumentPreviewKind.OTHER }
            val canUpload = !uploads.busy && !uploads.selecting && !selectionBusy
            val canCreate = !state.busy && !selectionBusy && operations.transfer == null && operations.creation == null && operations.batchRename == null
            workspaceHost.directoryOverview = TabletDirectoryOverview(
                title = dirName,
                path = state.path,
                totalCount = displayed.size,
                folderCount = folderCount,
                imageCount = imageCount,
                videoCount = videoCount,
                documentCount = docCount,
                audioCount = audioCount,
                otherCount = otherCount,
                sizeBytes = null,
                sizeMeasuring = false,
                quickActions = buildList {
                    if (state.permissions.create) {
                        add(TabletQuickAction("上传文件", R.drawable.ic_upload, enabled = canUpload) {
                            if (model.beginUploadSelection()) try { uploadFiles.launch(arrayOf("*/*")) }
                            catch (_: Exception) { model.uploads.cancelSelection(); model.uploads.reportError("无法打开系统文件选择器") }
                        })
                        add(TabletQuickAction("新建文件夹", R.drawable.ic_folder, enabled = canCreate) {
                            model.startDirectoryCreation(state.previewScope)
                        })
                        add(TabletQuickAction("新建文件", io.github.kkwans.fileway.design.R.drawable.fileway_ic_create_file, enabled = canCreate) {
                            model.startFileCreation(state.previewScope)
                        })
                    }
                    add(TabletQuickAction("搜索文件", R.drawable.ic_search, enabled = !state.busy) { model.openSearch() })
                },
            )
        }
    }
    LaunchedEffect(workspaceHost, selecting, chosen, state.busy, selectionBusy, operations.transfer, operations.creation, operations.batchRename, downloads.folderPlan) {
        if (workspaceHost != null) {
            workspaceHost.batchSummary = if (!selecting) null else TabletBatchSummary(
                title = "批量操作",
                items = chosen,
                actions = buildList {
                    if (state.permissions.create) add(TabletBatchAction("copy", "批量复制", R.drawable.ic_copy,
                        enabled = !state.busy && !selectionBusy && operations.transfer == null && operations.batchRename == null && chosen.isNotEmpty()) {
                        model.startFileTransfer(chosen, FileTransferAction.COPY, state.previewScope)
                    })
                    if (state.permissions.create && state.permissions.rename) add(TabletBatchAction("move", "批量移动", R.drawable.ic_move,
                        enabled = !state.busy && !selectionBusy && operations.transfer == null && operations.batchRename == null && chosen.isNotEmpty()) {
                        model.startFileTransfer(chosen, FileTransferAction.MOVE, state.previewScope)
                    })
                    if (state.permissions.rename) add(TabletBatchAction("rename", "批量重命名", R.drawable.ic_edit,
                        enabled = !state.busy && !selectionBusy && operations.transfer == null && operations.creation == null && operations.batchRename == null && chosen.size in 1..500) {
                        batchKind = "rename"
                        model.fileOperations.startBatchRename(chosen, DirectoryCrumb("原目录", state.path, state.wirePath), state.previewScope)
                    })
                    if (state.permissions.download) add(TabletBatchAction("zip", "打包为 ZIP", R.drawable.ic_folder,
                        enabled = !state.busy && !selectionBusy && chosen.isNotEmpty()) {
                        model.startZipExport(chosen, state.previewScope)
                    })
                    if (state.permissions.download) add(TabletBatchAction("download", "批量下载", R.drawable.ic_download,
                        enabled = !state.busy && !selectionBusy && downloads.folderPlan == null && chosen.isNotEmpty()) {
                        batchKind = "download"
                        model.downloadFiles(chosen) { file -> selected = selected - key(file) }
                        if (chosen.none { it.directory } && android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    })
                    if (state.permissions.delete) add(TabletBatchAction("trash", "移入回收站", R.drawable.ic_trash,
                        enabled = !state.busy && !selectionBusy && chosen.isNotEmpty(), destructive = true) {
                        pendingTrash = chosen.toList(); trashAttempted = false
                    })
                },
                onSelectAll = { selected = if (selected == shownKeys) emptySet() else shownKeys },
                onInvert = { selected = shownKeys - selected },
                onExit = { selecting = false; selected = emptySet(); batchKind = "" },
                onRemoveFromSelection = { item -> selected = selected - key(item) },
            )
        }
    }
    DisposableEffect(workspaceHost) {
        onDispose { workspaceHost?.batchSummary = null }
    }
    BackHandler(selecting) { selecting = false; selected = emptySet() }
    MaterialTheme(colorScheme = colors) {
        Scaffold(
            modifier = Modifier.filewayHardwareShortcuts(
                onMovePrevious = if (workspaceHost != null) { { stepFocusedFile(-1) } } else null,
                onMoveNext = if (workspaceHost != null) { { stepFocusedFile(1) } } else null,
            ),
            containerColor = colors.background,
            bottomBar = { ClientNavigation(model, "files") },
        ) { insets ->
            val skipBottomNav = LocalSkipBottomNavigation.current
            val layoutDirection = LocalLayoutDirection.current
            val navBottomPadding = if (skipBottomNav) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp
            val contentInsets = if (skipBottomNav) {
                PaddingValues(
                    start = insets.calculateStartPadding(layoutDirection),
                    top = insets.calculateTopPadding(),
                    end = insets.calculateEndPadding(layoutDirection),
                )
            } else {
                insets
            }
            FilewayRefresh(state.busy, model::retry, Modifier.fillMaxSize().padding(contentInsets).consumeWindowInsets(insets)) {
Column(Modifier.fillMaxSize()) {
                FilewayPageHeader("文件") {
                    if (state.permissions.create) Box {
                        FilewayIconButton({ createMenu = true }, enabled = !state.busy && !selectionBusy && operations.transfer == null && operations.creation == null && operations.batchRename == null) {
                            FilewayIcon(R.drawable.ic_add, "新建文件或文件夹", Modifier.size(24.dp), tint = colors.onSurfaceVariant)
                        }
                        FilewayMenu(createMenu, { createMenu = false }, items = listOf(
                            FilewayMenuEntry("file", "新建文件", io.github.kkwans.fileway.design.R.drawable.fileway_ic_create_file),
                            FilewayMenuEntry("directory", "新建文件夹", R.drawable.ic_folder),
                        ), onItemClick = { item ->
                            createMenu = false
                            if (item.key == "file") model.startFileCreation(state.previewScope)
                            else model.startDirectoryCreation(state.previewScope)
                        })
                    }
                    FilewayIconButton(onClick = model::openSearch, enabled = !state.busy) {
                        FilewayIcon(R.drawable.ic_search, "搜索文件", Modifier.size(24.dp), tint = colors.onSurfaceVariant)
                    }
                    FilewayIconButton({ selecting = !selecting; selected = emptySet(); batchKind = "" }, enabled = selecting || !state.busy && displayed.isNotEmpty() && !selectionBusy) {
                        FilewayIcon(if (selecting) R.drawable.ic_close else R.drawable.ic_select_multiple,
                            if (selecting) "退出文件多选" else "多选文件", Modifier.size(24.dp), tint = colors.onSurfaceVariant)
                    }
                    Box {
                        FilewayIconButton({ browserMenu = true }, enabled = !state.busy) {
                            FilewayIcon(R.drawable.ic_more_actions, "更多文件操作", Modifier.size(24.dp), tint = colors.onSurfaceVariant)
                        }
                        FilewayMenu(browserMenu, { browserMenu = false }, items = buildList {
                            if (state.permissions.create) {
                                val canUpload = !uploads.busy && !uploads.selecting && !selectionBusy
                                add(FilewayMenuEntry("upload", "上传文件", R.drawable.ic_upload, enabled = canUpload))
                                add(FilewayMenuEntry("uploadFolder", "上传文件夹", R.drawable.ic_folder, enabled = canUpload))
                            }
                            add(FilewayMenuEntry("localVideo", "播放本机视频", R.drawable.media_ic_play))
                            add(FilewayMenuEntry("refresh", "刷新", R.drawable.ic_refresh))
                        }, onItemClick = { item ->
                            browserMenu = false
                            when (item.key) {
                                "upload" -> if (model.beginUploadSelection()) try { uploadFiles.launch(arrayOf("*/*")) }
                                    catch (_: Exception) { model.uploads.cancelSelection(); model.uploads.reportError("无法打开系统文件选择器") }
                                "uploadFolder" -> if (model.beginUploadSelection()) try { uploadFolder.launch(null) }
                                    catch (_: Exception) { model.uploads.cancelSelection(); model.uploads.reportError("无法打开系统文件夹选择器") }
                                "localVideo" -> onOpenLocalVideo()
                                "refresh" -> { model.retry(); model.tags.refresh() }
                                "select" -> { selecting = true; selected = emptySet(); batchKind = "" }
                            }
                        })
                    }
                }
                if (state.path != "/") DirectoryBreadcrumbs(state.path, state.wirePath, state.busy, { model.back() }, model::jumpDirectory)
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FileCategoryMenu(state.fileCategories.ifEmpty { if (state.fileCategory == FileCategory.ALL) emptySet() else setOf(state.fileCategory) }, !state.busy, model::fileCategories)
                    Spacer(Modifier.weight(1f))
                    FileOrderMenu(state.fileOrder, !state.busy, model::fileOrder)
                    FileLayoutMenu(layout, !state.busy, select = model::fileLayout,
                        compactGridSize = state.compactGridSize, onCompactGridSize = model::compactGridSize)
                }
                if (selecting) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (workspaceHost != null) "已选 ${chosen.size} 项（请在右侧操作）" else "已选 ${chosen.size} 项",
                            Modifier.weight(1f).padding(start = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        FileActionIcon(R.drawable.ic_select_all, "全选或取消全选", !selectionBusy && !state.busy) { selected = if (selected == shownKeys) emptySet() else shownKeys }
                        FileActionIcon(R.drawable.ic_invert_selection, "反选", !selectionBusy && !state.busy) { selected = shownKeys - selected }
                    }
                    if (workspaceHost == null) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (state.permissions.create) FileActionIcon(R.drawable.ic_copy, "批量复制", !state.busy && !selectionBusy && operations.transfer == null && operations.batchRename == null && chosen.isNotEmpty()) {
                                model.startFileTransfer(chosen, FileTransferAction.COPY, state.previewScope)
                            }
                            if (state.permissions.create && state.permissions.rename) FileActionIcon(R.drawable.ic_move, "批量移动", !state.busy && !selectionBusy && operations.transfer == null && operations.batchRename == null && chosen.isNotEmpty()) {
                                model.startFileTransfer(chosen, FileTransferAction.MOVE, state.previewScope)
                            }
                            if (state.permissions.rename) FileActionIcon(R.drawable.ic_edit, "批量重命名", !state.busy && !selectionBusy && operations.transfer == null && operations.creation == null && operations.batchRename == null && chosen.size in 1..500) {
                                batchKind = "rename"
                                model.fileOperations.startBatchRename(chosen, DirectoryCrumb("原目录", state.path, state.wirePath), state.previewScope)
                            }
                            if (state.permissions.download) FileActionIcon(R.drawable.ic_folder, "打包下载为 ZIP", !state.busy && !selectionBusy && chosen.isNotEmpty()) { model.startZipExport(chosen, state.previewScope) }
                            FileActionIcon(R.drawable.ic_download, "批量下载", !state.busy && !selectionBusy && downloads.folderPlan == null && chosen.isNotEmpty() && state.permissions.download) {
                                batchKind = "download"
                                model.downloadFiles(chosen) { file ->
                                    selected = selected - key(file)
                                }
                                if (chosen.none { it.directory } && android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                                    notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            }
                            if (state.permissions.delete) FileActionIcon(R.drawable.ic_trash, "批量移入回收站", !state.busy && !selectionBusy && chosen.isNotEmpty()) {
                                pendingTrash = chosen.toList(); trashAttempted = false
                            }
                        }
                    }
                    if (state.permissions.rename && chosen.size > 500) Text("批量重命名最多 500 项，请减少选择。", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    if (selectionBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val error = if (batchKind == "trash") trash.error else if (batchKind == "download") downloads.error else if (batchKind == "rename") operations.error else null
                    val notice = if (batchKind == "trash") trash.notice else if (batchKind == "download") downloads.notice else if (batchKind == "rename") operations.notice else null
                    FilewayToast(notice)
                    error?.let { Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = colors.error) }
                }
                if (!selecting) TransferTaskBanner(model)
                state.error?.let { message ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, modifier = Modifier.weight(1f), color = colors.error, style = MaterialTheme.typography.bodyMedium)
                        FilewayTextButton(onClick = model::retry) { Text("重试") }
                    }
                }
                tags.items.firstOrNull { it.id == tags.filterId }?.let { tag -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("标签：${tag.name} · ${if (tags.globalFilter) "含目录关联" else "直接标记"}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    FilewayTextButton({ model.tags.filter(null) }) { Text("清除筛选") }
                } }
                val showFileSkeleton = rememberAntiFlashVisible(
                    active = state.busy && state.files.isEmpty(),
                    showDelayMs = 160L,
                    minShowMs = 360L,
                )
                val showSlowCancel = rememberAntiFlashVisible(
                    active = state.busy && state.files.isEmpty(),
                    showDelayMs = 1400L,
                    minShowMs = 300L,
                )
                if (showSlowCancel) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(state.stage.ifBlank { "正在加载目录…" }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    FilewayTextButton(onClick = model::cancel) { Text("取消") }
                }
                if (showFileSkeleton) {
                    if (layout == FileLayout.COVER || layout == FileLayout.COMPACT || layout == FileLayout.UNBOUNDED) {
                        FileGridSkeleton(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            columns = if (layout == FileLayout.COMPACT) 3 else 2,
                            rows = 4,
                        )
                    } else {
                        FileListSkeleton(modifier = Modifier.weight(1f).fillMaxWidth(), count = 9)
                    }
                } else if (!state.busy && displayed.isEmpty() && foldedCount == 0 && state.error == null) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (state.files.isEmpty()) "这个目录还没有文件。" else "当前目录没有此类型的文件。", color = colors.onSurfaceVariant)
                        if (state.fileCategory != FileCategory.ALL || state.fileCategories.isNotEmpty()) FilewayTextButton(onClick = { model.fileCategory(FileCategory.ALL) }) { Text("显示全部文件") }
                    }
                } else FileCollection(
                    normalDisplayed,
                    layout,
                    Modifier.weight(1f).fillMaxWidth(),
                    layout.collectionDescription(),
                    resetKey = listOf(state.previewScope, state.wirePath, state.fileCategory, state.fileCategories, state.fileOrder,
                        tags.filterId, tags.globalFilter, visibilityMode),
                    keyOf = { it.wirePath.ifEmpty { it.path } },
                    compactGridSize = state.compactGridSize,
                    secondaryEntries = hiddenDisplayed,
                    secondaryHeader = if (hiddenDisplayed.isNotEmpty()) {
                        { HiddenFilesSectionDivider(hiddenDisplayed.size) }
                    } else null,
                    footer = if (foldedCount > 0 || navBottomPadding > 0.dp) {
                        {
                            Column {
                                if (foldedCount > 0) FoldedSystemFilesBar(foldedCount, foldedExpanded) { foldedExpanded = !foldedExpanded }
                                if (navBottomPadding > 0.dp) Spacer(Modifier.height(navBottomPadding))
                            }
                        }
                    } else null,
                ) { file ->
                    FileEntry(
                        model = model,
                        file = file,
                        layout = layout,
                        enabled = !state.busy && (!selecting || !selectionBusy),
                        open = {
                            if (selecting) selected = if (key(file) in selected) selected - key(file) else selected + key(file)
                            else {
                                workspaceHost?.clearInspection()
                                model.open(file)
                            }
                        },
                        details = {
                            if (workspaceHost != null) handleWorkspaceTap(file)
                            else details = file
                        },
                        selected = if (selecting) key(file) in selected else null,
                        compactGridSize = state.compactGridSize,
                        onSelect = { if (!selectionBusy) { selecting = true; selected = selected + key(file) } },
                        focused = workspaceHost != null && workspaceHost.focusedFileKey == file.mediaKey,
                        onMoreClick = if (workspaceHost != null) {
                            {
                                dismissEmbeddedViewersForSwitch(model)
                                workspaceHost.inspect(file, onOpen = { model.open(file) })
                            }
                        } else null,
                    )
                }
            }
}

        }
        details?.let { file -> FileDetailsDialog(file, model = model, actions = { FileActions(model, file) { details = null } }, onDismiss = { details = null }) }
        operations.batchRename?.let { rename -> BatchRenameSheet(model.fileOperations) {
            selected = emptySet(); selecting = false
            model.openContainingDirectory(rename.files.first())
        } }
        pendingTrash?.let { pending -> FilewayAlertDialog(onDismissRequest = { if (!trash.changing) pendingTrash = null },
            title = { Text("将 ${pending.size} 项移入回收站？") }, text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        pending.forEach { Text(it.name, style = MaterialTheme.typography.bodyMedium) }
                    }
                    Text("可从回收站恢复，收藏和标签会随服务端操作同步。", style = MaterialTheme.typography.bodySmall)
                    if (trashAttempted) trash.error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }
                }
            }, confirmButton = { FilewayTextButton({
                batchKind = "trash"; trashAttempted = true
                model.trash.moveAll(pending, { file ->
                    selected = selected - key(file)

                    pendingTrash = pendingTrash?.filterNot { key(it) == key(file) }
                }, { pendingTrash = null })
            }, enabled = !selectionBusy && pending.isNotEmpty()) { Text(if (trash.changing) "正在移动" else "移入回收站") } },
            dismissButton = { FilewayTextButton({ pendingTrash = null }, enabled = !trash.changing) { Text("取消") } }) }
    }
}
