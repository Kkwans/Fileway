package io.github.kkwans.nasfilebrowser.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.*
import io.github.kkwans.nasfilebrowser.download.*
import io.github.kkwans.nasfilebrowser.data.DocumentPreviewKind
import io.github.kkwans.nasfilebrowser.data.documentPreviewKind
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard
import io.github.kkwans.nasfilebrowser.ui.designsystem.filewaySelectionColors
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun DownloadsScreen(model: ClientModel) {
    val state by model.downloads.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var filter by rememberSaveable { mutableStateOf("全部") }
    var settings by rememberSaveable { mutableStateOf(false) }
    var remove by remember { mutableStateOf<DownloadRecord?>(null) }
    var detailsId by remember { mutableStateOf<String?>(null) }
    var mediaWork by remember { mutableStateOf<String?>(null) }
    var deleteFile by remember { mutableStateOf(false) }
    var reauthorizing by rememberSaveable { mutableStateOf<String?>(null) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) model.downloads.selectDirectory(uri) }
    val recoverFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val id = reauthorizing; reauthorizing = null
        if (id != null && uri != null) model.downloads.reauthorizeDirectory(id, uri)
    }
    val folderFallback = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.downloads.reportNotice("目录浏览已结束，下载位置未更改")
    }
    fun openFolder(tree: String, relativeDirectory: String = "") {
        fun browseFolder() = scope.launch {
            try {
                model.downloads.reportNotice("使用系统目录浏览器查看文件，不会更改下载位置")
                val intent = withContext(Dispatchers.IO) { model.downloads.target.directoryPicker(tree, relativeDirectory) }
                folderFallback.launch(intent)
            } catch (_: Exception) { model.downloads.reportError("此设备没有可用的目录浏览器，请检查系统文件管理器") }
        }
        scope.launch {
            try {
                val intent = withContext(Dispatchers.IO) { model.downloads.target.directoryIntent(tree, relativeDirectory) }
                context.startActivity(intent)
            } catch (_: android.content.ActivityNotFoundException) { browseFolder() }
            catch (_: SecurityException) { browseFolder() }
            catch (_: Exception) { model.downloads.reportError("无法打开目录，请检查文件管理器及目录授权") }
        }
    }
    fun kindOf(item: DownloadRecord) = ResourceRef(item.path, item.wirePath, item.name, false, item.type, item.expectedSize, item.modified, item.id).mediaKind()
    fun canOpenDownload(item: DownloadRecord) = item.localUri.isNotEmpty() && (item.complete || kindOf(item) == MediaKind.VIDEO)
    fun actionsFor(item: DownloadRecord) = buildList {
        if (!item.mediaDownload) add(FilewayTaskAction("detail", "任务详情", R.drawable.ic_info, enabled = !state.busy))
        if (canOpenDownload(item)) add(FilewayTaskAction("open", if (item.complete) "打开文件" else "边下边播", R.drawable.ic_visibility, enabled = !state.busy))
        if (!item.complete) add(FilewayTaskAction("toggle", if (item.active) "暂停" else "继续", if (item.active) R.drawable.art_pause else R.drawable.art_play, enabled = !state.busy))
        add(FilewayTaskAction("folder", "打开所在目录", R.drawable.ic_folder, enabled = !state.busy))
        if (item.treeUri.isNotEmpty()) add(FilewayTaskAction("reauthorize", "重新授权目录", R.drawable.ic_restore, enabled = !state.busy && !item.active))
        if (item.complete) add(FilewayTaskAction("remove", "移除记录", R.drawable.ic_trash, enabled = !state.busy))
        add(FilewayTaskAction("delete", "删除文件与记录", R.drawable.ic_trash, enabled = !state.busy))
    }
    fun perform(item: DownloadRecord, action: String) {
        val current = state.items.firstOrNull { it.id == item.id } ?: return
        if (state.busy) return
        if (action in setOf("open", "folder", "remove", "delete", "reauthorize")) detailsId = null
        when (action) {
            "detail" -> detailsId = current.id
            "open" -> if (canOpenDownload(current)) openDownloaded(context, model, current, kindOf(current))
            "toggle" -> if (current.active) model.downloads.pause(current) else model.downloads.resume(current)
            "folder" -> openFolder(current.treeUri, current.relativeDirectory)
            "reauthorize" -> {
                reauthorizing = current.id
                try { recoverFolder.launch(model.downloads.target.directoryUri(current.treeUri)) }
                catch (_: Exception) { reauthorizing = null; model.downloads.reportError("无法打开目录选择器，请检查系统文件管理器") }
            }
            "remove" -> { deleteFile = false; remove = current }
            "delete" -> { deleteFile = true; remove = current }
        }
    }
    val records = state.items.filter { when (filter) { "已完成" -> it.complete; "下载中" -> !it.complete; else -> true } }
    val mediaRecords = records.filter { it.mediaDownload }
    val fileRecords = records.filterNot { it.mediaDownload }
    val mediaWorks = mediaRecords.groupBy { it.mediaWorkKey }.toList()
    val totalActiveSpeed = remember(state.items, state.speeds) {
        state.items.filter { it.active }.sumOf { state.speeds[it.id]?.coerceAtLeast(0L) ?: 0L }
    }
    val selection = rememberFilewayTaskSelection("downloads" to filter, fileRecords.map { it.id })
    val chosen = fileRecords.filter { it.id in selection.ids }
    var clearSelected by remember(filter) { mutableStateOf(false) }
    val windowLayout = LocalFilewayWindowLayout.current
    val useDual = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig.current.useWorkspaceDualPane(windowLayout)
    val navBottomPadding = if (LocalSkipBottomNavigation.current) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp
    LaunchedEffect(useDual, fileRecords, mediaWorks) {
        if (useDual && state.items.isNotEmpty()) {
            val validFile = detailsId != null && fileRecords.any { it.id == detailsId }
            val validMedia = mediaWork != null && mediaWorks.any { it.first == mediaWork }
            if (!validFile && !validMedia) {
                val preferredFile = fileRecords.firstOrNull { it.active } ?: fileRecords.firstOrNull()
                if (preferredFile != null) {
                    detailsId = preferredFile.id
                    mediaWork = null
                } else if (mediaWorks.isNotEmpty()) {
                    mediaWork = mediaWorks.first().first
                    detailsId = null
                }
            }
        }
    }
    TaskCenterHeaderActions {
        FilewaySelectionToggle(selection, "多选下载", !state.busy && fileRecords.isNotEmpty())
    }
    @Composable fun DownloadsListPane(modifier: Modifier) {
    FilewayRefresh(false, model.downloads::refresh, modifier) {
Column(Modifier.fillMaxSize()) {
        if (selection.active) FilewayTaskSelectionBar(selection, !state.busy, {
            selection.select(if (selection.ids.size == fileRecords.size) emptyList() else fileRecords.map { it.id })
        }) {
            FilewayIconButton({ model.downloads.batch(chosen.filter { it.active }, "pause") }, enabled = !state.busy && chosen.any { it.active }) { FilewayIcon(R.drawable.art_pause, "暂停所选运行中下载") }
            FilewayIconButton({ model.downloads.batch(chosen.filter { !it.active && !it.complete }, "resume") }, enabled = !state.busy && chosen.any { !it.active && !it.complete }) { FilewayIcon(R.drawable.art_play, "继续所选未完成下载") }
            FilewayIconButton({ clearSelected = true }, enabled = !state.busy && chosen.isNotEmpty()) { FilewayIcon(R.drawable.ic_trash, "删除所选下载") }
        } else {
            TaskFilterPillBar(
                options = listOf("全部", "下载中", "已完成"),
                selected = filter,
                onSelect = { filter = it },
                trailing = {
                    if (totalActiveSpeed > 0L) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        ) {
                            Text(
                                text = "↓ ${readableSize(totalActiveSpeed)}/s",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    Surface(
                        onClick = { settings = true },
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FilewayIcon(R.drawable.ic_folder, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                            Text("下载目录", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                },
            )
        }
        state.error?.let { message -> Text(message, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error) }
        FilewayToast(state.notice)
        LazyColumn(Modifier.weight(1f).semantics { contentDescription = "本机下载列表" }, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp + navBottomPadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (records.isEmpty()) item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    FilewaySettingsCard(
                        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(vertical = 16.dp),
                        contentPadding = PaddingValues(28.dp),
                    ) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            TaskIconTray(R.drawable.ic_download, size = 56.dp, iconSize = 26.dp)
                            Text(if (state.items.isEmpty()) "把文件带在身边" else "这里还没有${filter}的文件", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                            Text("从影视中心或文件详情中下载。下载中的视频可边下边播，完成的图片和视频可离线打开。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FilewayTonalButton({ model.tab("files") }) { Text("浏览服务器文件") }
                        }
                    }
                }
            }
            if (mediaWorks.isNotEmpty()) {
                item(key = "media-heading") {
                    Text(
                        "影视下载",
                        Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
                items(mediaWorks, key = { "media/" + it.first }) { (key, entries) ->
                    val workSpeed = entries.filter { it.active }.sumOf { state.speeds[it.id]?.coerceAtLeast(0L) ?: 0L }
                    MediaDownloadWorkCard(
                        entries = entries,
                        activeSpeed = workSpeed,
                        focused = useDual && mediaWork == key,
                        onClick = {
                            mediaWork = key
                            if (useDual) detailsId = null
                        },
                    )
                }
            }
            if (fileRecords.isNotEmpty() && mediaWorks.isNotEmpty()) {
                item(key = "files-heading") {
                    Text(
                        "文件下载",
                        Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            }
            items(fileRecords, key = { it.id }) { item ->
                var completionObserved by remember(item.id) { mutableStateOf(item.active) }
                LaunchedEffect(item.active) { if (item.active) completionObserved = true }
                LaunchedEffect(item.complete) { if (item.complete && completionObserved) { kotlinx.coroutines.delay(2500); completionObserved = false } }
                val file = ResourceRef(item.path, item.wirePath, item.name, false, item.type, item.expectedSize, item.modified, item.id)
                val kind = file.mediaKind()
                val canOpen = item.localUri.isNotEmpty() && (item.complete || kind == MediaKind.VIDEO)
                val fraction = if (item.expectedSize > 0) (item.downloaded.toDouble() / item.expectedSize).toFloat().coerceIn(0f, 1f) else 0f
                val unknownZip = item.zipExport && !item.complete
                val (statusLabel, statusTone) = downloadStatusPresentation(item, unknownZip)
                val progress = if (item.complete) readableSize(item.expectedSize)
                else if (unknownZip) "已接收 ${readableSize(item.downloaded)}"
                else "${(fraction * 100).toInt().coerceAtMost(99)}% · ${readableSize(item.downloaded)} / ${readableSize(item.expectedSize)}"
                val speed = if (item.active) state.speeds[item.id]?.let { readableSize(it) + "/s" } else null
                val avgSpeed = if (item.complete) io.github.kkwans.nasfilebrowser.data.transferAverageBytesPerSecond(item.downloaded, item.activeMillis, item.timingComplete)?.let { readableSize(it) + "/s" } else null
                val progressLine = if (!item.complete) listOfNotNull(progress, speed ?: if (item.active) "0 B/s" else null).joinToString(" · ") else null
                val metaText = if (item.complete) {
                    listOfNotNull(
                        readableSize(item.expectedSize),
                        avgSpeed?.let { "平均 $it" },
                        item.createdAt.takeIf { it > 0 }?.let(::serverTime),
                    ).joinToString(" · ")
                } else {
                    listOfNotNull(
                        speed,
                        item.createdAt.takeIf { it > 0 }?.let(::serverTime),
                    ).joinToString(" · ")
                }
                val cardActions = actionsFor(item).filterNot { it.key == "toggle" }
                TaskListEntryCard(
                    title = item.name,
                    statusLabel = statusLabel,
                    statusTone = statusTone,
                    metaText = metaText,
                    leading = {
                        if (!item.complete && !selection.active) {
                            TransferPrimaryControl(
                                running = item.active,
                                label = if (item.active) "暂停下载" else if (item.zipExport) "重新打包" else "继续下载",
                                enabled = !state.busy,
                            ) {
                                if (item.active) model.downloads.pause(item) else model.downloads.resume(item)
                            }
                        } else if (item.complete && completionObserved) {
                            io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusIcon(
                                io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusAnimation.COMPLETE,
                                item.id,
                                Modifier.size(24.dp),
                                play = completionObserved && LocalFilewayPageActive.current,
                            )
                        } else {
                            FileTypeIcon(
                                name = item.name,
                                directory = false,
                                type = item.type,
                                modifier = Modifier.size(40.dp),
                            )
                        }
                    },
                    selected = item.id in selection.ids,
                    focused = useDual && detailsId == item.id && !selection.active,
                    progressFraction = if (!item.complete && !(unknownZip && item.active)) fraction else null,
                    progressIndeterminate = !item.complete && unknownZip && item.active,
                    progressLabel = progressLine,
                    errorText = item.error.takeIf { it.isNotEmpty() }?.let(::formatFriendlyDownloadError),
                    trailing = {
                        if (!selection.active) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (canOpen) {
                                    FilewayIconButton(
                                        onClick = { perform(item, "open") },
                                        enabled = !state.busy,
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        FilewayIcon(R.drawable.ic_visibility, if (item.complete) "打开文件" else "边下边播", Modifier.size(18.dp))
                                    }
                                }
                                FilewayTaskActionStrip(
                                    cardActions,
                                    alwaysMenu = true,
                                    onAction = { action -> perform(item, action) },
                                    moreLabel = "下载操作：${item.name}",
                                )
                            }
                        }
                    },
                    onDoubleClick = if (!selection.active && canOpen) ({ openDownloaded(context, model, item, kind) }) else null,
                    onClick = {
                        if (selection.active) selection.toggle(item.id)
                        else {
                            detailsId = item.id
                            if (useDual) mediaWork = null
                        }
                    },
                    onLongClick = { if (!state.busy) selection.start(item.id) },
                )
            }
        }
    }
}
    }
    if (useDual && state.items.isNotEmpty()) {
        val splitState = rememberFilewaySplitWorkspaceState(
            sceneKey = "tasks_downloads",
            spec = SplitPaneSpec(defaultRatio = 0.42f, minLeftDp = 320f, minRightDp = 360f),
        )
        FilewaySplitWorkspace(
            state = splitState,
            modifier = Modifier.fillMaxSize(),
            listPane = { DownloadsListPane(Modifier.fillMaxSize()) },
            detailPane = {
                val activeItem = state.items.firstOrNull { it.id == detailsId }
                val activeMediaEntries = mediaWork?.let { key ->
                    sortMediaDownloadEntries(state.items.filter { it.mediaDownload && it.mediaWorkKey == key })
                }.orEmpty()
                if (activeItem != null) {
                    val unknownZip = activeItem.zipExport && !activeItem.complete
                    val fraction = if (activeItem.expectedSize > 0) (activeItem.downloaded.toDouble() / activeItem.expectedSize).toFloat().coerceIn(0f, 1f) else if (activeItem.complete) 1f else 0f
                    val (statusLabel, statusTone) = downloadStatusPresentation(activeItem, unknownZip)
                    val speed = if (activeItem.active) state.speeds[activeItem.id]?.let { readableSize(it) + "/s" } else null
                    val avgSpeed = io.github.kkwans.nasfilebrowser.data.transferAverageBytesPerSecond(activeItem.downloaded, activeItem.activeMillis, activeItem.timingComplete)?.let { readableSize(it) + "/s" }
                    val headline = if (activeItem.complete) readableSize(activeItem.expectedSize)
                    else if (unknownZip) "已接收 ${readableSize(activeItem.downloaded)}"
                    else "${(fraction * 100).toInt().coerceAtMost(99)}% · ${readableSize(activeItem.downloaded)} / ${readableSize(activeItem.expectedSize)}"
                    val footer = actionsFor(activeItem).filter { it.key in setOf("open", "toggle", "folder", "delete") }.map {
                        FilewayMenuEntry(it.key, when (it.key) { "folder" -> "所在目录"; "delete" -> "删除"; else -> it.label }, it.icon,
                            enabled = it.enabled, destructive = it.key == "delete", accessibilityLabel = it.label)
                    }
                    val metrics = buildList {
                        add(TaskDetailMetric("传输大小", if (unknownZip) "${readableSize(activeItem.downloaded)} (ZIP待定)" else "${readableSize(activeItem.downloaded)} / ${readableSize(activeItem.expectedSize)}"))
                        add(
                            TaskDetailMetric(
                                if (activeItem.active) "实时速率" else "平均速率",
                                if (activeItem.active) (speed ?: "0 B/s")
                                else (avgSpeed ?: if (activeItem.timingComplete || activeItem.activeMillis > 0) transferRuntime(activeItem.activeMillis, activeItem.timingComplete) else "未记录"),
                            ),
                        )
                        add(TaskDetailMetric("创建时间", serverTime(activeItem.createdAt)))
                        add(TaskDetailMetric("最近更新", serverTime(activeItem.updatedAt)))
                    }
                    TaskDetailStage(
                        headerTitle = "下载任务详情",
                        itemTitle = activeItem.name,
                        statusLabel = statusLabel,
                        statusTone = statusTone,
                        icon = fileArtworkIcon(activeItem.name, false, activeItem.type),
                        iconTint = fileArtworkTint(activeItem.name, false, activeItem.type),
                        leadingContent = {
                            FileTypeIcon(
                                name = activeItem.name,
                                directory = false,
                                type = activeItem.type,
                                modifier = Modifier.size(48.dp),
                            )
                        },
                        onClose = { detailsId = null },
                        metrics = metrics,
                        progressFraction = if (!unknownZip) fraction else null,
                        progressIndeterminate = unknownZip && activeItem.active,
                        progressHeadline = listOfNotNull(headline, speed).joinToString(" · "),
                        errorText = (activeItem.error.takeIf { it.isNotEmpty() } ?: state.error?.takeIf { it != activeItem.error })?.let(::formatFriendlyDownloadError),
                        extraContent = {
                            FilewaySettingsCard(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(16.dp),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    FileOperationLocation("服务器原位置", activeItem.path, showBasename = false)
                                    if (activeItem.relativeDirectory.isNotEmpty()) {
                                        FileOperationLocation("本机子目录", activeItem.relativeDirectory, showBasename = false)
                                    }
                                    if (activeItem.timingComplete || activeItem.activeMillis > 0) {
                                        Text(
                                            transferSummary(activeItem.downloaded, activeItem.activeMillis, activeItem.timingComplete),
                                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (!activeItem.timingComplete) {
                                        Text(
                                            "旧任务仅累计升级后的运行时间，暂停与离线时间不计入。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (unknownZip) {
                                        Text(
                                            "ZIP总大小生成中；恢复时从零重新打包，旧的未完成输出会被截断。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        },
                        footerActions = footer,
                        onAction = { action -> perform(activeItem, action) },
                    )
                } else if (activeMediaEntries.isNotEmpty()) {
                    val firstMedia = activeMediaEntries.first()
                    val totalBytes = activeMediaEntries.sumOf { it.expectedSize.coerceAtLeast(0L) }
                    val downloadedBytes = activeMediaEntries.sumOf { it.downloaded.coerceAtLeast(0L) }
                    val completedCount = activeMediaEntries.count { it.complete }
                    val overallFraction = if (totalBytes > 0) (downloadedBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f) else if (completedCount == activeMediaEntries.size) 1f else 0f
                    Box(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), contentAlignment = Alignment.TopCenter) {
                        Column(Modifier.widthIn(max = 640.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            FilewaySettingsCard(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(16.dp),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        val firstMediaPoster = remember(activeMediaEntries) {
                                            activeMediaEntries.firstNotNullOfOrNull { entry ->
                                                entry.mediaPosterPath.takeIf { it.isNotBlank() && File(it).exists() }
                                            }
                                        }
                                        var detailPosterFailed by remember(firstMediaPoster) { mutableStateOf(false) }
                                        Box(
                                            Modifier.size(56.dp, 82.dp).clip(RoundedCornerShape(10.dp))
                                                .background(
                                                    Brush.verticalGradient(
                                                        listOf(
                                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                                                            MaterialTheme.colorScheme.surfaceContainerHighest,
                                                        ),
                                                    ),
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (firstMediaPoster != null && !detailPosterFailed) AsyncImage(
                                                model = File(firstMediaPoster),
                                                contentDescription = null,
                                                modifier = Modifier.fillMaxSize(),
                                                contentScale = ContentScale.Crop,
                                                onError = { detailPosterFailed = true },
                                            ) else VideoPlaceholderFrame(
                                                modifier = Modifier.fillMaxSize(),
                                                compact = false,
                                                loading = false,
                                                showPlayGlyph = true,
                                            )
                                        }
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(firstMedia.mediaWorkTitle.ifBlank { "影视下载" }, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                TaskStatusPill(
                                                    "$completedCount / ${activeMediaEntries.size} 集已完成",
                                                    if (completedCount == activeMediaEntries.size) TaskStatusTone.SUCCESS else TaskStatusTone.ACTIVE,
                                                )
                                                Text(
                                                    "${readableSize(downloadedBytes)} / ${readableSize(totalBytes)}",
                                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        FilewayIconButton({ mediaWork = null }) { FilewayIcon(R.drawable.ic_close, "关闭详情") }
                                    }
                                    if (completedCount < activeMediaEntries.size) {
                                        LinearProgressIndicator(
                                            progress = { overallFraction },
                                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                                            gapSize = 0.dp,
                                            drawStopIndicator = {},
                                        )
                                    }
                                }
                            }
                            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp + navBottomPadding)) {
                                items(activeMediaEntries, key = { it.id }) { item ->
                                    val fraction = if (item.expectedSize > 0) (item.downloaded.toDouble() / item.expectedSize).toFloat().coerceIn(0f, 1f) else 0f
                                    val (epLabel, epTone) = downloadStatusPresentation(item, false)
                                    val epSpeed = if (item.active) state.speeds[item.id]?.let { "${readableSize(it)}/s" } else null
                                    val epMeta = listOfNotNull("${readableSize(item.downloaded)} / ${readableSize(item.expectedSize)}", epSpeed).joinToString(" · ")
                                    FilewaySettingsCard(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        contentPadding = PaddingValues(14.dp),
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Text(
                                                        if (item.mediaEpisodeNumber > 0) "第 ${item.mediaEpisodeNumber} 集 · ${item.name}" else item.name,
                                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        TaskStatusPill(epLabel, epTone)
                                                        Text(
                                                            epMeta,
                                                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        )
                                                    }
                                                }
                                                FilewayTaskActionStrip(
                                                    actionsFor(item),
                                                    alwaysMenu = false,
                                                    onAction = { action -> perform(item, action) },
                                                    moreLabel = "下载操作：${item.name}",
                                                )
                                            }
                                            if (!item.complete) {
                                                LinearProgressIndicator(
                                                    progress = { fraction },
                                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp)),
                                                    gapSize = 0.dp,
                                                    drawStopIndicator = {},
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    DownloadsOverviewDashboard(
                        totalCount = state.items.size,
                        activeCount = state.items.count { it.active },
                        completedCount = state.items.count { it.complete },
                        directoryLabel = downloadDirectoryLabel(state.tree),
                        busy = state.busy,
                        onOpenSettings = { settings = true },
                        onOpenFolder = { openFolder(state.tree) },
                        onBrowseFiles = { model.tab("files") },
                    )
                }
            },
        )
    } else {
        DownloadsListPane(Modifier.fillMaxSize())
    }

    if (!useDual) state.items.firstOrNull { it.id == detailsId }?.let { item ->
        val footer = actionsFor(item).filter { it.key in setOf("toggle", "open", "folder", "delete") }.map {
            FilewayMenuEntry(it.key, when (it.key) { "folder" -> "所在目录"; "delete" -> "删除"; else -> it.label }, it.icon,
                enabled = it.enabled, destructive = it.key == "delete", accessibilityLabel = it.label)
        }
        FileOperationSheet("下载任务详情", { detailsId = null }, footer = {
            FilewaySheetActions(footer) { action -> perform(item, action) }
        }) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(item.name, style = MaterialTheme.typography.titleMedium)
                        Text("创建：${serverTime(item.createdAt)}", style = MaterialTheme.typography.bodySmall)
                        Text("更新：${serverTime(item.updatedAt)}", style = MaterialTheme.typography.bodySmall)
                        if (item.timingComplete || item.activeMillis > 0) Text(transferSummary(item.downloaded, item.activeMillis, item.timingComplete), style = MaterialTheme.typography.bodySmall)
                        if (!item.timingComplete) Text("旧任务仅累计升级后的运行时间，暂停与离线时间不计入。", style = MaterialTheme.typography.bodySmall)
                        Text("服务器原位置：${item.path}", style = MaterialTheme.typography.bodySmall)
                        if (item.relativeDirectory.isNotEmpty()) Text("本机子目录：${item.relativeDirectory}", style = MaterialTheme.typography.bodySmall)
                        Text(if (item.zipExport && !item.complete) "已接收 ${readableSize(item.downloaded)} · ZIP 总量待生成" else "${readableSize(item.downloaded)} / ${readableSize(item.expectedSize)}", style = MaterialTheme.typography.bodySmall)
                        if (item.zipExport && !item.complete) Text("ZIP总大小生成中；恢复时从零重新打包，旧的未完成输出会被截断。", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (item.error.isNotEmpty()) Text(formatFriendlyDownloadError(item.error), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        state.error?.takeIf { it != item.error }?.let { Text(formatFriendlyDownloadError(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
    if (!useDual) mediaWork?.let { key ->
        val entries = sortMediaDownloadEntries(state.items.filter { it.mediaDownload && it.mediaWorkKey == key })
        if (entries.isNotEmpty()) FileOperationSheet(entries.first().mediaWorkTitle.ifBlank { "影视下载" }, { mediaWork = null }) {
            LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(entries, key = { it.id }) { item ->
                    val fraction = if (item.expectedSize > 0) (item.downloaded.toDouble() / item.expectedSize).toFloat().coerceIn(0f, 1f) else 0f
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (item.mediaEpisodeNumber > 0) "第 ${item.mediaEpisodeNumber} 集 · ${item.name}" else item.name,
                            style = MaterialTheme.typography.titleSmall)
                        Text("${readableSize(item.downloaded)} / ${readableSize(item.expectedSize)} · ${if (item.complete) "已完成" else item.status}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (item.error.isNotEmpty()) {
                            Text(formatFriendlyDownloadError(item.error), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        if (!item.complete) LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
                        FilewayTaskActionStrip(actionsFor(item), alwaysMenu = false, onAction = { action -> perform(item, action) },
                            moreLabel = "下载操作：${item.name}")
                    }
                }
            }
        }
    }
    state.zipPlan?.let { plan ->
        var name by remember(plan) { mutableStateOf(plan.suggestedName) }
        val error = zipExportNameError(name)
        FilewayAlertDialog(onDismissRequest = model.downloads::cancelZipExport, title = { Text("ZIP打包下载") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${plan.files.size} 个所选项目 · ${plan.parentPath}", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("ZIP文件名") }, singleLine = true,
                    enabled = !state.busy, isError = error != null, supportingText = { Text(error ?: "保留 .zip 扩展名") })
                Text("保存到：${downloadDirectoryLabel(state.tree)}", style = MaterialTheme.typography.bodySmall)
                FilewayTextButton({ try { folder.launch(model.downloads.target.directoryUri(state.tree)) } catch (_: Exception) { model.downloads.reportError("无法打开下载目录选择器") } }, enabled = !state.busy) { Text("更改下载目录") }
                Text("即时生成ZIP；暂停、断网或进程恢复后会从零重新打包，不支持断点追加。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = { FilewayTextButton({ model.downloads.confirmZipExport(name) }, enabled = !state.busy && error == null) { Text("开始打包下载") } },
            dismissButton = { FilewayTextButton(model.downloads::cancelZipExport, enabled = !state.busy) { Text("取消") } })
    }
    if (settings) FileOperationSheet("下载目录", { settings = false }) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(downloadDirectoryLabel(state.tree), style = MaterialTheme.typography.bodyLarge)
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            FilewayToast(state.notice)
            Text("更改目录只影响新下载。现有文件留在原目录，不会自动移动或删除。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilewayButton({ try { folder.launch(model.downloads.target.directoryUri(state.tree)) } catch (_: Exception) { model.downloads.reportError("无法打开目录选择器") } }, Modifier.fillMaxWidth(), enabled = !state.busy) { Text("选择下载目录") }
            FilewayOutlinedButton({ openFolder(state.tree) }, Modifier.fillMaxWidth()) { Text("打开下载目录") }
            if (state.tree.isNotEmpty()) FilewayTextButton({ model.downloads.selectDirectory(null) }, Modifier.fillMaxWidth(), enabled = !state.busy) { Text("恢复默认 · Download/fileway") }
        }
    }
    if (clearSelected) {
        val unfinished = chosen.any { !it.complete }
        FilewayAlertDialog(onDismissRequest = { clearSelected = false }, title = { Text(if (unfinished) "删除所选下载？" else "移除所选下载记录？") },
            text = { Text(if (unfinished) "将停止所选 ${chosen.size} 项下载并删除本机文件与记录，下载进度无法恢复。服务器原文件保留。" else "将移除所选 ${chosen.size} 条记录，本机文件和服务器原文件保留。") },
            confirmButton = { FilewayButton({ model.downloads.batch(chosen, if (unfinished) "delete" else "remove"); clearSelected = false }, enabled = !state.busy) { Text(if (unfinished) "删除本机文件与记录" else "移除记录") } },
            dismissButton = { FilewayOutlinedButton({ clearSelected = false }) { Text("取消") } })
    }
    remove?.let { item -> FilewayAlertDialog(onDismissRequest = { remove = null }, title = { Text(if (deleteFile) "删除本机文件？" else "移除下载记录？") },
        text = { Text(item.name + "\n\n" + if (deleteFile) "将先停止下载，再删除本机文件与记录。已下载进度无法恢复；服务器原文件保留。" else if (item.complete) "仅移除记录，本机文件仍保留，可通过系统文件管理器查看。" else "仅移除记录会留下未完成文件，且无法继续下载。建议选择删除文件与记录。") },
        confirmButton = { FilewayTextButton({ model.downloads.remove(item, deleteFile); remove = null }) { Text(if (deleteFile) "删除" else "移除记录") } },
        dismissButton = { FilewayTextButton({ remove = null }) { Text("取消") } }) }
}

@Composable
private fun DownloadsOverviewDashboard(
    totalCount: Int,
    activeCount: Int,
    completedCount: Int,
    directoryLabel: String,
    busy: Boolean,
    onOpenSettings: () -> Unit,
    onOpenFolder: () -> Unit,
    onBrowseFiles: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val availableBytes = remember {
        runCatching {
            val stat = android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path)
            stat.availableBytes
        }.getOrDefault(0L)
    }
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 540.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TaskIconTray(R.drawable.ic_download, size = 48.dp, iconSize = 24.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("传输与存储概览", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold))
                    Text("管理本机离线文件、下载目录与可用存储空间", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TaskOverviewMetricTile("进行中", activeCount.toString(), Modifier.weight(1f))
                TaskOverviewMetricTile("已完成", completedCount.toString(), Modifier.weight(1f))
                TaskOverviewMetricTile("全部记录", totalCount.toString(), Modifier.weight(1f))
            }
            FilewaySettingsCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("本机下载目录", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    Text(directoryLabel, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                    if (availableBytes > 0L) {
                        Text(
                            "设备可用空间：${readableSize(availableBytes)}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilewayOutlinedButton(onClick = onOpenSettings, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Text("更改目录")
                        }
                        FilewayOutlinedButton(onClick = onOpenFolder, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Text("打开目录")
                        }
                    }
                }
            }
            FilewayButton(onClick = onBrowseFiles, modifier = Modifier.fillMaxWidth()) {
                Text("前往文件库选择下载内容")
            }
        }
    }
}

@Composable
private fun MediaDownloadWorkCard(entries: List<DownloadRecord>, activeSpeed: Long = 0L, focused: Boolean = false, onClick: () -> Unit) {
    val first = entries.first()
    val total = entries.sumOf { it.expectedSize.coerceAtLeast(0) }
    val downloaded = entries.sumOf { it.downloaded.coerceAtLeast(0) }
    val completed = entries.count { it.complete }
    val active = entries.count { it.active }
    val fraction = if (total > 0) (downloaded.toDouble() / total).toFloat().coerceIn(0f, 1f) else if (completed == entries.size) 1f else 0f
    val colors = MaterialTheme.colorScheme
    val selectionColors = filewaySelectionColors(
        selected = false,
        focused = focused,
        unselectedColor = colors.surfaceContainerLow,
    )
    val border = selectionColors.border ?: if (!focused) {
        BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (colors.background.luminance() > 0.5f) 0.55f else 0.32f))
    } else null
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = selectionColors.containerColor,
        border = border,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val posterPath = remember(entries) {
                entries.firstNotNullOfOrNull { entry ->
                    entry.mediaPosterPath.takeIf { it.isNotBlank() && File(it).exists() }
                }
            }
            var posterFailed by remember(posterPath) { mutableStateOf(false) }
            Box(
                Modifier.size(68.dp, 98.dp).clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                colors.primary.copy(alpha = 0.24f),
                                colors.surfaceContainerHighest,
                            ),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (posterPath != null && !posterFailed) AsyncImage(
                    model = File(posterPath),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    onError = { posterFailed = true },
                ) else {
                    VideoPlaceholderFrame(
                        modifier = Modifier.fillMaxSize(),
                        compact = false,
                        loading = false,
                        showPlayGlyph = true,
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    first.mediaWorkTitle.ifBlank { first.name },
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val label = if (entries.any { it.mediaEpisodeNumber > 0 }) "$completed / ${entries.size} 集已完成"
                else if (completed > 0) "已完成" else if (active > 0) "正在下载" else "未完成"
                val tone = when {
                    completed == entries.size -> TaskStatusTone.SUCCESS
                    active > 0 -> TaskStatusTone.ACTIVE
                    entries.any { it.status == "failed" } -> TaskStatusTone.ERROR
                    else -> TaskStatusTone.NEUTRAL
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TaskStatusPill(label, tone)
                    if (completed < entries.size) {
                        Text(
                            "${(fraction * 100).toInt().coerceAtMost(99)}%",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum",
                            ),
                            color = colors.primary,
                        )
                    }
                }
                Text(
                    listOfNotNull(
                        "${readableSize(downloaded)} / ${readableSize(total)}",
                        activeSpeed.takeIf { it > 0L }?.let { "↓ ${readableSize(it)}/s" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant,
                )
                if (completed < entries.size) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                }
            }
        }
    }
}

private fun downloadStatusPresentation(item: DownloadRecord, unknownZip: Boolean): Pair<String, TaskStatusTone> = when (item.status) {
    "completed" -> "已完成" to TaskStatusTone.SUCCESS
    "queued" -> (if (unknownZip) "等待打包" else "等待下载") to TaskStatusTone.ACTIVE
    "running" -> (if (unknownZip) "正在打包" else "正在下载") to TaskStatusTone.ACTIVE
    "paused" -> "已暂停" to TaskStatusTone.WARNING
    "interrupted" -> "下载中断" to TaskStatusTone.WARNING
    else -> "下载失败" to TaskStatusTone.ERROR
}

internal fun formatFriendlyDownloadError(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "下载失败，请稍后重试"
    val lower = trimmed.lowercase(Locale.ROOT)
    return when {
        lower.contains("sockettimeoutexception") || lower.contains("timeout") || lower.contains("timed out") ->
            "连接超时，请检查网络后重试"
        lower.contains("unknownhostexception") || lower.contains("unable to resolve host") ->
            "无法连接服务器，请检查网络或 Tailscale"
        lower.contains("connectexception") || lower.contains("econnrefused") || lower.contains("connection refused") ->
            "服务器连接被拒绝，请确认服务是否在线"
        lower.contains("enospc") || lower.contains("no space left") ->
            "设备存储空间不足"
        Regex("\\b(401|403)\\b").containsMatchIn(lower) ->
            "访问权限已失效，请重新登录"
        Regex("\\b404\\b").containsMatchIn(lower) ->
            "源文件不存在或已被移动"
        trimmed.any { it in '\u4e00'..'\u9fff' } &&
            !lower.contains("exception") &&
            !lower.contains("java.") &&
            !lower.contains("okhttp") &&
            !lower.contains("errno") -> trimmed
        else -> "下载失败，请稍后重试"
    }
}

internal fun sortMediaDownloadEntries(entries: List<DownloadRecord>): List<DownloadRecord> =
    entries.sortedWith(compareBy<DownloadRecord> { it.mediaEpisodeNumber }.thenBy { it.id })

internal fun downloadDirectoryLabel(tree: String): String = if (tree.isEmpty()) "Download/fileway" else runCatching {
    DocumentsContract.getTreeDocumentId(Uri.parse(tree)).replace("primary:", "本机存储 / ")
}.getOrDefault("已授权的自定义目录")

private fun openDownloaded(context: Context, model: ClientModel, item: DownloadRecord, kind: MediaKind?) {
    val file = ResourceRef(item.path, item.wirePath, item.name, false, item.type, item.expectedSize, item.modified, item.id)
    if (kind != null || documentPreviewKind(file) != DocumentPreviewKind.OTHER) { model.openDownload(item); return }
    try {
        val uri = Uri.parse(item.localUri)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)) ?: "application/octet-stream"
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(item.name, uri) })
    } catch (_: Exception) { model.downloads.reportError("没有可打开此文件的应用，请通过文件管理器查看") }
}
