package io.github.kkwans.nasfilebrowser.ui.medialibrary

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import coil3.compose.AsyncImage
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.MediaAccountScope
import io.github.kkwans.nasfilebrowser.download.*
import io.github.kkwans.nasfilebrowser.ui.FileOperationSheet
import io.github.kkwans.nasfilebrowser.ui.FilewayAlertDialog
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusBanner
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusKind
import io.github.kkwans.nasfilebrowser.ui.downloadDirectoryLabel
import io.github.kkwans.nasfilebrowser.ui.readableSize
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class PhoneMediaDownloadChoice(
    val request: MediaDownloadRequest, val title: String, val version: String, val size: Long,
    val resolution: String? = null,
) { val id get() = "${request.itemId}/${request.editionId}/${request.variantId}/${request.bindingId}" }

internal data class PhoneMediaDownloadProposal(val title: String, val choices: List<PhoneMediaDownloadChoice>)

/** A view over the existing durable downloads, never a second queue or a copy of the files. */
@Composable internal fun PhoneMediaDownloads(
    controller: DownloadController, accountKey: String, onBack: () -> Unit,
    onOpen: (DownloadRecord) -> Unit, modifier: Modifier = Modifier,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val all = state.items.filter { it.mediaDownload && it.accountKey == accountKey }
    var completed by rememberSaveable { mutableStateOf(all.none { !it.complete } && all.any { it.complete }) }
    var openedWork by rememberSaveable { mutableStateOf<String?>(null) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selection by remember { mutableStateOf(emptySet<String>()) }
    var deletion by remember { mutableStateOf<List<DownloadRecord>?>(null) }
    var menu by remember { mutableStateOf<String?>(null) }
    var directory by rememberSaveable { mutableStateOf(false) }
    var reauthorizing by rememberSaveable { mutableStateOf<String?>(null) }
    val recover = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val id = reauthorizing; reauthorizing = null
        if (uri != null && id != null) controller.reauthorizeDirectory(id, uri)
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.error, state.notice) {
        (state.error ?: state.notice)?.let { snackbar.showSnackbar(it, withDismissAction = true) }
    }
    LifecycleStartEffect(controller) {
        controller.visible(true, "media-downloads")
        onStopOrDispose { controller.visible(false, "media-downloads") }
    }
    val records = all.filter { it.complete == completed }
    val works = records.groupBy { it.mediaWorkKey }.toList()
    val selected = records.filter { it.id in selection }
    LaunchedEffect(records.map { it.id }) { selection = selection.intersect(records.map { it.id }.toSet()) }
    fun choose(item: DownloadRecord) { selection = if (item.id in selection) selection - item.id else selection + item.id }
    fun androidx.compose.foundation.lazy.LazyListScope.episodeItems(entries: List<DownloadRecord>, showTitle: Boolean) {
        val prefix = entries.first().mediaWorkKey
        val seasons = entries.groupBy { it.mediaSeasonId }.values.sortedBy { mediaDownloadSeasonNumber(it.first()) ?: Long.MAX_VALUE }
        if (showTitle) item(key = "title/$prefix") {
            Text(entries.first().mediaWorkTitle.ifBlank { "影视下载" }, Modifier.padding(horizontal = 23.dp, vertical = 8.dp),
                style = PhoneMediaType.sectionTitle)
        }
        item(key = "count/$prefix") {
            Text("${entries.size} 项 · 按季、集数排列", Modifier.padding(horizontal = 23.dp, vertical = 8.dp),
                style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        seasons.forEach { season ->
            val sorted = season.sortedWith(compareBy<DownloadRecord> {
                it.mediaEpisodeNumber.takeIf { number -> number > 0 } ?: Long.MAX_VALUE
            }.thenBy { it.createdAt })
            if (season.first().mediaSeasonId.isNotBlank()) item(key = "season/$prefix/${season.first().mediaSeasonId}") {
                Text(mediaDownloadSeasonLabel(season.first()) ?: "其他集数",
                    Modifier.padding(start = 23.dp, end = 23.dp, top = 12.dp, bottom = 4.dp), style = PhoneMediaType.itemTitle)
            }
            items(sorted, key = { "entry/${it.id}" }) { item ->
                MediaDownloadEntry(item, selecting, item.id in selection, state.busy, state.speeds[item.id],
                    onSelect = { choose(item) }, onOpen = { onOpen(item) }, onMenu = { menu = item.id },
                    onPause = { controller.pause(item) }, onResume = { controller.resume(item) })
            }
        }
    }
    @Composable fun entries(entries: List<DownloadRecord>) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
            episodeItems(entries, showTitle = true)
        }
    }
    fun leave() {
        when {
            selecting -> { selecting = false; selection = emptySet() }
            openedWork != null -> openedWork = null
            else -> onBack()
        }
    }
    androidx.activity.compose.BackHandler(enabled = menu == null && deletion == null && !directory && (selecting || openedWork != null)) { leave() }
    Box(modifier.background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            PhoneMediaTopAppBar("我的下载", leadingIcon = R.drawable.media_ic_caret_left, leadingDescription = "返回", onLeadingClick = ::leave) {
                TextButton({ selecting = !selecting; selection = emptySet() }, enabled = records.isNotEmpty() && !state.busy) { Text(if (selecting) "完成" else "选择") }
                IconButton({ directory = true }) { PhoneMediaIcon(R.drawable.media_ic_folder_simple, "下载目录") }
            }
            Row(Modifier.fillMaxWidth()) {
                listOf(false to "下载中", true to "已下载").forEach { (value, label) ->
                    Column(Modifier.weight(1f).clickable { completed = value; selecting = false; selection = emptySet(); openedWork = null }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, Modifier.padding(vertical = 14.dp), style = PhoneMediaType.itemTitle,
                            color = if (completed == value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(Modifier.width(20.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(
                            if (completed == value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background))
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (selecting) LazyRow(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, contentPadding = PaddingValues(horizontal = 12.dp)) {
                item { TextButton({ selection = if (selected.size == records.size) emptySet() else records.map { it.id }.toSet() }, enabled = !state.busy) { Text("${if (selected.size == records.size) "取消全选" else "全选"} (${selected.size})") } }
                item { TextButton({ controller.batch(selected.filter { it.active }, "pause") }, enabled = !state.busy && selected.any { it.active }) { Text("暂停") } }
                item { TextButton({ controller.batch(selected.filter { !it.active && !it.complete }, "resume") }, enabled = !state.busy && selected.any { !it.active && !it.complete }) { Text("继续") } }
                item { TextButton({ deletion = selected }, enabled = !state.busy && selected.isNotEmpty()) { Text("删除本机下载", color = MaterialTheme.colorScheme.error) } }
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            BoxWithConstraints(Modifier.weight(1f)) {
                val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
                val dual = maxWidth >= 840.dp && maxWidth >= (300.dp + 360.dp) * fontScale
                LaunchedEffect(dual, works.firstOrNull()?.first) {
                    if (dual && (openedWork == null || works.none { it.first == openedWork }) && works.isNotEmpty()) {
                        openedWork = works.first().first
                    }
                }
                val expanded = works.firstOrNull { it.first == openedWork }?.second
                Row(Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.weight(if (dual) .42f else 1f).fillMaxHeight(), contentPadding = PaddingValues(vertical = 8.dp)) {
                        if (works.isEmpty()) item { PhoneMediaEmptyState(R.drawable.media_ic_download_simple,
                            if (completed) "暂无已下载内容" else "暂无下载任务", "从影片详情选择版本或集数，下载后可在这里查看。") }
                        works.forEach { (key, work) ->
                            item(key = "work/$key") {
                                MediaDownloadWork(work, selecting, selection, openedWork == key, state.busy,
                                    { openedWork = if (openedWork == key) null else key },
                                    { selection = if (work.all { it.id in selection }) selection - work.map { it.id }.toSet() else selection + work.map { it.id } })
                            }
                            if (!dual && openedWork == key) episodeItems(work, showTitle = false)
                        }
                    }
                    if (dual) {
                        VerticalDivider(Modifier.fillMaxHeight())
                        Box(Modifier.weight(.58f).fillMaxHeight()) {
                            if (expanded != null) entries(expanded)
                            else PhoneMediaEmptyState(R.drawable.media_ic_film_reel, "选择一部作品", "查看集数、播放和管理本机下载。")
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
    val menuItem = all.firstOrNull { it.id == menu }
    if (menuItem != null) FileOperationSheet(if (menuItem.mediaEpisodeNumber > 0) "第 ${menuItem.mediaEpisodeNumber} 集" else menuItem.name, { menu = null }) {
        Text(menuItem.name, style = PhoneMediaType.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (menuItem.localUri.isNotBlank() && (menuItem.complete || menuItem.downloaded > 0)) PhoneMediaMenuItem(if (menuItem.complete) "播放" else "边下边播", { menu = null; onOpen(menuItem) }, R.drawable.media_ic_play)
        if (!menuItem.complete) PhoneMediaMenuItem(if (menuItem.active) "暂停下载" else "继续下载", {
            menu = null; if (menuItem.active) controller.pause(menuItem) else controller.resume(menuItem)
        }, if (menuItem.active) R.drawable.media_ic_pause else R.drawable.media_ic_play, enabled = !state.busy)
        if (menuItem.treeUri.isNotBlank() && !menuItem.active) PhoneMediaMenuItem("重新授权原目录", {
            menu = null; reauthorizing = menuItem.id
            try { recover.launch(controller.target.directoryUri(menuItem.treeUri)) }
            catch (_: Exception) { reauthorizing = null; controller.reportError("无法打开目录选择器") }
        }, R.drawable.media_ic_folder_simple, enabled = !state.busy)
        PhoneMediaMenuItem("删除本机下载", { menu = null; deletion = listOf(menuItem) }, R.drawable.media_ic_trash, enabled = !state.busy)
    }
    deletion?.let { items -> FilewayAlertDialog(onDismissRequest = { deletion = null }, title = { Text("删除本机下载？") },
        text = { Text("将停止所选 ${items.size} 项下载并删除本机文件与记录，已下载进度无法恢复。服务器原文件保留。") },
        confirmButton = { TextButton({ controller.batch(items, "delete"); deletion = null }, enabled = !state.busy) { Text("删除本机下载", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ deletion = null }) { Text("取消") } }) }
    if (directory) PhoneMediaDownloadDirectory(controller) { directory = false }
}

@Composable
private fun MediaDownloadEntry(item: DownloadRecord, selecting: Boolean, selected: Boolean, busy: Boolean, speed: Long?,
    onSelect: () -> Unit, onOpen: () -> Unit, onMenu: () -> Unit, onPause: () -> Unit, onResume: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = if (selecting) Modifier.toggleable(selected, enabled = !busy, role = Role.Checkbox) { onSelect() }
        else Modifier.clickable(enabled = !busy) {
            if (item.localUri.isNotBlank() && (item.complete || item.downloaded > 0)) onOpen() else onMenu()
        }
    val displayTitle = if (item.mediaEpisodeNumber > 0) "第 ${item.mediaEpisodeNumber} 集"
        else item.mediaWorkTitle.ifBlank { item.name.substringBeforeLast('.') }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        color = colors.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(Modifier.fillMaxWidth().then(interaction).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (selecting) Checkbox(selected, onCheckedChange = null, enabled = !busy)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        displayTitle,
                        style = PhoneMediaType.itemTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metaText = if (item.complete) {
                        val sizeStr = if (item.expectedSize > 0) readableSize(item.expectedSize) else readableSize(item.downloaded)
                        "已下载 · $sizeStr"
                    } else {
                        buildString {
                            append(mediaDownloadStatus(item))
                            append(" · ${readableSize(item.downloaded)} / ${readableSize(item.expectedSize)}")
                            speed?.takeIf { it > 0 }?.let { append(" · ${readableSize(it)}/s") }
                        }
                    }
                    Text(
                        metaText,
                        style = PhoneMediaType.badge.copy(fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!selecting) {
                    if (item.complete) {
                        FilledTonalIconButton(
                            onClick = onOpen,
                            enabled = !busy && item.localUri.isNotBlank(),
                            modifier = Modifier.size(36.dp),
                        ) {
                            PhoneMediaIcon(R.drawable.media_ic_play_fill, "播放", Modifier.size(16.dp))
                        }
                    } else if (item.status in setOf("queued", "running", "paused", "interrupted", "failed")) {
                        FilledTonalIconButton(
                            onClick = if (item.active) onPause else onResume,
                            enabled = !busy,
                            modifier = Modifier.size(36.dp),
                        ) {
                            PhoneMediaIcon(
                                if (item.active) R.drawable.media_ic_pause else R.drawable.media_ic_play,
                                if (item.active) "暂停下载" else "继续下载",
                                Modifier.size(16.dp),
                            )
                        }
                    }
                    IconButton(onMenu, enabled = !busy, modifier = Modifier.size(36.dp)) {
                        PhoneMediaIcon(R.drawable.media_ic_dots_three_vertical, "下载操作", Modifier.size(18.dp))
                    }
                }
            }
            if (!item.complete && item.expectedSize > 0) {
                LinearProgressIndicator(
                    progress = { (item.downloaded.toDouble() / item.expectedSize).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp)),
                )
            } else if (!item.complete && item.active && item.expectedSize < 0) {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp)))
            }
            if (item.error.isNotBlank()) {
                Text(item.error, style = PhoneMediaType.badge, color = colors.error)
            }
        }
    }
}

@Composable private fun MediaDownloadWork(entries: List<DownloadRecord>, selecting: Boolean, selection: Set<String>, expanded: Boolean, busy: Boolean,
    onClick: () -> Unit, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val first = entries.first()
    val poster = entries.firstOrNull { it.mediaPosterPath.isNotBlank() }?.mediaPosterPath
    val allSelected = entries.all { it.id in selection }
    val interaction = if (selecting) Modifier.toggleable(allSelected, enabled = !busy, role = Role.Checkbox) { onSelect() }
        else Modifier.clickable(enabled = !busy, onClick = onClick).semantics { stateDescription = if (expanded) "已展开" else "已收起" }
    val status = when {
        entries.all { it.complete } -> "已下载" to androidx.compose.ui.graphics.Color(0xFF1F9D55)
        entries.any { it.status == "failed" } -> "下载失败" to colors.error
        entries.any { it.active } -> "下载中" to colors.primary
        entries.any { it.status == "interrupted" } -> "已中断" to androidx.compose.ui.graphics.Color(0xFFD97706)
        entries.all { it.status == "paused" } -> "已暂停" to colors.onSurfaceVariant
        else -> "待查看" to colors.onSurfaceVariant
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        border = androidx.compose.foundation.BorderStroke(
            if (expanded) 1.dp else 0.5.dp,
            if (expanded) colors.primary.copy(alpha = 0.45f) else colors.outlineVariant.copy(alpha = 0.65f),
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().then(interaction).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) Checkbox(allSelected, onCheckedChange = null, enabled = !busy)
            Box(
                Modifier.size(72.dp, 102.dp).clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                if (poster != null && File(poster).exists()) {
                    AsyncImage(File(poster), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    PhoneMediaIcon(R.drawable.media_ic_film_reel, null, Modifier.size(26.dp), tint = colors.onSurfaceVariant)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    first.mediaWorkTitle.ifBlank { first.name.substringBeforeLast('.') },
                    style = PhoneMediaType.itemTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = status.second.copy(alpha = 0.12f),
                    ) {
                        Text(
                            status.first,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            style = PhoneMediaType.badge,
                            color = status.second,
                        )
                    }
                    if (entries.any { it.mediaEpisodeNumber > 0 }) {
                        Text(
                            "共 ${entries.size} 集",
                            style = PhoneMediaType.badge.copy(fontFeatureSettings = "tnum"),
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                val downloaded = entries.sumOf { it.downloaded.coerceAtLeast(0) }
                val total = if (entries.any { it.expectedSize < 0 }) "大小未知" else readableSize(entries.sumOf { it.expectedSize })
                Text(
                    if (entries.all { it.complete }) "占用空间 $total" else "${readableSize(downloaded)} / $total",
                    style = PhoneMediaType.badge.copy(fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant,
                )
            }
            if (!selecting) {
                PhoneMediaIcon(
                    if (expanded) R.drawable.media_ic_caret_up else R.drawable.media_ic_caret_down,
                    null,
                    Modifier.size(18.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
        }
    }
}

private fun mediaDownloadStatus(item: DownloadRecord) = when (item.status) {
    "completed" -> "已下载"; "queued" -> "等待下载"; "running" -> "正在下载"; "paused" -> "已暂停"
    "interrupted" -> "下载中断"; "failed" -> "下载失败"; else -> "状态未知"
}

private fun mediaDownloadSeasonLabel(item: DownloadRecord): String? {
    if (item.mediaSeasonId.isBlank()) return null
    // The original queue stores the season in its durable relative directory; older rows may lack it.
    return mediaDownloadSeasonNumber(item)?.let { if (it == 0L) "特别篇" else "第 $it 季" } ?: "其他集数"
}

private fun mediaDownloadSeasonNumber(item: DownloadRecord) =
    Regex("(?:^|/)Season (\\d+)$").find(item.relativeDirectory)?.groupValues?.get(1)?.toLongOrNull()

@Composable internal fun PhoneMediaDownloadDirectory(controller: DownloadController, onDismiss: () -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    var requested by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var feedbackError by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { requested = true; controller.selectDirectory(uri) }
    }
    LaunchedEffect(requested, state.busy, state.notice, state.error) {
        if (requested && !state.busy && (state.error != null || state.notice != null)) {
            feedback = state.error ?: state.notice
            feedbackError = state.error != null
            requested = false
        }
    }
    LaunchedEffect(feedback) { if (feedback != null) { delay(5_000); feedback = null } }
    FileOperationSheet("下载目录", onDismiss) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(downloadDirectoryLabel(state.tree), style = PhoneMediaType.itemTitle)
            Text("更改仅影响新下载；现有文件留在原目录。", style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
            feedback?.let { message -> FilewayStatusBanner(message,
                if (feedbackError) FilewayStatusKind.ERROR else FilewayStatusKind.SUCCESS, onDismiss = { feedback = null }) }
            Button({ try { picker.launch(controller.target.directoryUri(state.tree)) } catch (_: Exception) {
                feedback = "无法打开下载目录选择器"; feedbackError = true
            } }, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(9.dp)) {
                Text("选择下载目录")
            }
            if (state.tree.isNotBlank()) TextButton({ requested = true; controller.selectDirectory(null) }, enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("恢复默认 · Download/fileway") }
        }
    }
}

private data class PhoneDownloadIdentity(
    val library: String, val item: String, val edition: String, val variant: String, val binding: String,
    val revision: Long, val epoch: Long,
)

private fun phoneDownloadIdentity(request: MediaDownloadRequest) = PhoneDownloadIdentity(
    request.libraryId, request.itemId, request.editionId, request.variantId, request.bindingId, request.fileRevision, request.identityEpoch,
)

private fun phoneDownloadIdentity(record: DownloadRecord) = PhoneDownloadIdentity(
    record.mediaLibraryId, record.mediaItemId, record.mediaEditionId, record.mediaVariantId, record.mediaBindingId,
    record.mediaFileRevision, record.mediaIdentityEpoch,
)

private data class PhoneDownloadFileKey(val id: String, val uri: String, val tree: String, val size: Long)
private fun phoneDownloadFileKey(record: DownloadRecord) = PhoneDownloadFileKey(record.id, record.localUri, record.treeUri, record.expectedSize)
private enum class PhoneDownloadFileState { PRESENT, MISSING, UNREADABLE, CHANGED }
private data class PhoneDownloadDirectoryState(val accessible: Boolean? = null, val available: Long? = null)

private fun phoneDownloadFileState(context: Context, controller: DownloadController, file: PhoneDownloadFileKey): PhoneDownloadFileState {
    if (file.uri.isBlank()) return PhoneDownloadFileState.MISSING
    return try {
        if (!controller.target.hasAccess(file.tree)) PhoneDownloadFileState.UNREADABLE
        else context.contentResolver.openFileDescriptor(Uri.parse(file.uri), "r")?.use { descriptor ->
            if (descriptor.statSize >= 0 && file.size > 0 && descriptor.statSize != file.size) PhoneDownloadFileState.CHANGED
            else PhoneDownloadFileState.PRESENT
        } ?: PhoneDownloadFileState.UNREADABLE
    } catch (_: FileNotFoundException) {
        PhoneDownloadFileState.MISSING
    } catch (_: Exception) {
        PhoneDownloadFileState.UNREADABLE
    }
}

private fun phoneDownloadResolution(value: String?): String? {
    val text = value?.trim()?.uppercase() ?: return null
    if (text.matches(Regex("(?:480|720|1080|1440|2160)P|4K"))) return text
    val dimensions = Regex("(\\d{3,5})[X×](\\d{3,5})").matchEntire(text) ?: return null
    val width = dimensions.groupValues[1].toIntOrNull() ?: return null
    val height = dimensions.groupValues[2].toIntOrNull() ?: return null
    if (width <= 0 || height <= 0) return null
    return when {
        width >= 3840 && height == 2160 -> "4K"
        width == 1920 && height == 1080 -> "1080P"
        width == 1280 && height == 720 -> "720P"
        else -> "$width×$height"
    }
}

@Composable internal fun PhoneMediaDownloadConfirmation(
    proposal: PhoneMediaDownloadProposal?, controller: DownloadController, account: MediaAccountScope,
    operationScope: CoroutineScope, loading: Boolean, problem: MediaProblem?, onRetry: () -> Unit,
    onDismiss: () -> Unit, onProgress: () -> Unit, onConfirm: (List<MediaDownloadRequest>) -> Unit,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    LifecycleStartEffect(controller) {
        controller.visible(true, "media-download-confirmation")
        onStopOrDispose { controller.visible(false, "media-download-confirmation") }
    }
    val context = LocalContext.current
    val directory = state.tree
    val directoryState by key(directory) {
        produceState(PhoneDownloadDirectoryState(), controller) {
            while (isActive) {
                value = withContext(Dispatchers.IO) {
                    val accessible = try { controller.target.hasAccess(directory) } catch (_: Exception) { false }
                    PhoneDownloadDirectoryState(accessible, if (accessible) controller.target.availableBytes(directory) else null)
                }
                delay(5_000)
            }
        }
    }
    val choices = proposal?.choices.orEmpty()
    val records = remember(state.items, account) {
        state.items.asReversed().asSequence().filter {
            it.mediaDownload && it.accountKey == account.accountKey && it.profileId == account.profileId && it.sourceRevision == account.sourceRevision
        }.associateBy(::phoneDownloadIdentity)
    }
    val completeFiles = remember(choices, records) {
        choices.mapNotNull { records[phoneDownloadIdentity(it.request)]?.takeIf(DownloadRecord::complete)?.let(::phoneDownloadFileKey) }.distinct()
    }
    val checkedFiles by produceState<Map<PhoneDownloadFileKey, PhoneDownloadFileState>>(emptyMap(), completeFiles, controller) {
        while (isActive) {
            value = withContext(Dispatchers.IO) { completeFiles.associateWith { phoneDownloadFileState(context, controller, it) } }
            delay(5_000)
        }
    }
    var processing by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Set<PhoneDownloadIdentity>>(emptySet()) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var feedbackError by remember { mutableStateOf(false) }
    LaunchedEffect(feedback) { if (feedback != null) { delay(5_000); feedback = null } }
    val busy = state.busy || processing || loading
    val available = directoryState.available
    val newChoices = choices.filter { records[phoneDownloadIdentity(it.request)] == null }
    val eligibleNew = newChoices.filter { directoryState.accessible == true && (available == null || it.size < 0 || it.size <= available) }
    val resumable = choices.mapNotNull { records[phoneDownloadIdentity(it.request)] }
        .filter { !it.complete && !it.active && it.status in setOf("paused", "failed", "interrupted") }.distinctBy { it.id }
    val required = newChoices.takeIf { it.all { choice -> choice.size >= 0 } }?.fold(0L) { total, choice ->
        if (Long.MAX_VALUE - total < choice.size) Long.MAX_VALUE else total + choice.size
    }
    val resolution = choices.map { phoneDownloadResolution(it.resolution) }.takeIf { it.isNotEmpty() && it.all { value -> value != null } }
        ?.distinct()?.singleOrNull()

    fun start(requests: List<MediaDownloadRequest>, resume: List<DownloadRecord>) {
        if (processing || controller.state.value.busy || requests.isEmpty() && resume.isEmpty()) return
        processing = true; feedback = null
        pending = requests.map(::phoneDownloadIdentity).toSet() + resume.map(::phoneDownloadIdentity)
        operationScope.launch {
            val failures = mutableListOf<String>()
            var notice: String? = null
            try {
                if (requests.isNotEmpty()) {
                    onConfirm(requests)
                    val result = controller.state.first { !it.busy }
                    result.error?.let(failures::add); notice = result.notice
                }
                if (resume.isNotEmpty()) {
                    controller.batch(resume, "resume")
                    val result = controller.state.first { !it.busy }
                    result.error?.let(failures::add); if (result.notice != null) notice = result.notice
                }
                if (failures.isNotEmpty()) {
                    feedbackError = true; feedback = failures.distinct().joinToString("；")
                    controller.reportError(feedback.orEmpty())
                } else {
                    feedbackError = false; feedback = notice
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                feedbackError = true; feedback = failure.message ?: "下载操作失败，请重试"
                controller.reportError(feedback.orEmpty())
            } finally { processing = false; pending = emptySet() }
        }
    }

    FileOperationSheet("选择下载", onDismiss, headerActions = {
        Text(listOfNotNull("原画", resolution).joinToString(" "), style = PhoneMediaType.secondary,
            color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }, footer = {
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onProgress, Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface)) { Text("查看进度", style = PhoneMediaType.action, maxLines = 1) }
                Button({ start(eligibleNew.map { it.request }, resumable) }, Modifier.weight(1f).heightIn(min = 48.dp),
                    enabled = !busy && problem == null && (eligibleNew.isNotEmpty() || resumable.isNotEmpty()),
                    shape = RoundedCornerShape(12.dp)) { Text("下载全部", style = PhoneMediaType.action, maxLines = 1) }
            }
            Text(available?.let { "可用 ${readableSize(it)}" } ?: "可用空间未知", style = PhoneMediaType.secondary,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }) {
        if (loading) Row(Modifier.fillMaxWidth().heightIn(min = 96.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp)); Text("正在读取可下载的集数与文件…", style = PhoneMediaType.secondary)
        }
        if (problem != null) MediaProblemCard(problem, onRetry)
        feedback?.takeIf { feedbackError }?.let { message -> FilewayStatusBanner(message,
            if (feedbackError) FilewayStatusKind.ERROR else FilewayStatusKind.SUCCESS, onDismiss = { feedback = null }) }
        if (directoryState.accessible == false) Text("下载目录权限不可用，请在下载管理中重新选择目录。",
            style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.error)
        if (required != null && available != null && required > available) Text("剩余文件总大小超过可用空间，可按集分批下载。",
            style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.error)
        if (proposal != null) LazyColumn(Modifier.fillMaxWidth().heightIn(max = 620.dp).weight(1f, fill = false)) {
            items(choices, key = { it.id }) { choice ->
                val record = records[phoneDownloadIdentity(choice.request)]
                val preparing = phoneDownloadIdentity(choice.request) in pending && record?.active != true
                val fileState = record?.takeIf { it.complete }?.let { checkedFiles[phoneDownloadFileKey(it)] }
                val status = when {
                    preparing -> "正在准备下载"
                    record == null && directoryState.accessible == null -> "正在检查下载目录"
                    record == null && directoryState.accessible == false -> "下载目录不可用"
                    record == null && available != null && choice.size > available -> "可用空间不足"
                    record == null -> null
                    record.complete && fileState == null -> "正在检查本机文件"
                    record.complete && fileState == PhoneDownloadFileState.PRESENT -> "已下载"
                    record.complete && fileState == PhoneDownloadFileState.CHANGED -> "本机文件大小异常，请在下载管理中处理"
                    record.complete -> "本机文件不存在或无法读取，请在下载管理中处理"
                    record.status == "queued" -> "等待下载"
                    record.status == "running" -> if (record.expectedSize > 0)
                        "正在下载 ${(record.downloaded.toDouble() * 100 / record.expectedSize).toInt().coerceIn(0, 100)}%" else "正在下载"
                    record.status == "paused" -> "已暂停"
                    record.status == "failed" -> "下载失败，点按继续"
                    record.status == "interrupted" -> "下载中断，点按继续"
                    else -> "状态待查看"
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(choice.title, style = PhoneMediaType.itemTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(readableSize(choice.size), status).joinToString(" · "), style = PhoneMediaType.secondary,
                            color = if (record?.complete == true && fileState != null && fileState != PhoneDownloadFileState.PRESENT ||
                                record == null && (directoryState.accessible == false || available != null && choice.size > available))
                                MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    when {
                        preparing -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                        record?.active == true -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp).semantics { stateDescription = status.orEmpty() }, strokeWidth = 2.dp)
                        }
                        record?.complete == true && fileState == PhoneDownloadFileState.PRESENT -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            PhoneMediaIcon(R.drawable.media_ic_check, "${choice.title}已下载", Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
                        }
                        record?.complete == true && fileState == null -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                        record?.complete == true -> Spacer(Modifier.size(48.dp))
                        else -> IconButton(onClick = {
                            if (record == null) start(listOf(choice.request), emptyList()) else start(emptyList(), listOf(record))
                        }, enabled = !busy && problem == null && (if (record == null) choice in eligibleNew else record in resumable),
                            modifier = Modifier.size(48.dp)) {
                            PhoneMediaIcon(R.drawable.media_ic_download_simple, if (record == null) "下载${choice.title}" else "继续下载${choice.title}")
                        }
                    }
                }
            }
        }
    }
}
