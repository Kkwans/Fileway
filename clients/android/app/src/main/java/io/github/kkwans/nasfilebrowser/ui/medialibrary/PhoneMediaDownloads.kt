package io.github.kkwans.nasfilebrowser.ui.medialibrary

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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import coil3.compose.AsyncImage
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.download.*
import io.github.kkwans.nasfilebrowser.ui.FileOperationSheet
import io.github.kkwans.nasfilebrowser.ui.FilewayAlertDialog
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusBanner
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusKind
import io.github.kkwans.nasfilebrowser.ui.downloadDirectoryLabel
import io.github.kkwans.nasfilebrowser.ui.readableSize
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class PhoneMediaDownloadChoice(
    val request: MediaDownloadRequest, val title: String, val version: String, val size: Long,
) { val id get() = "${request.itemId}/${request.editionId}/${request.variantId}/${request.bindingId}" }

internal data class PhoneMediaDownloadProposal(val title: String, val choices: List<PhoneMediaDownloadChoice>)

private data class PhoneDownloadScopeSelection(val defaultSelected: Boolean = true, val exceptions: Set<String> = emptySet()) {
    fun contains(id: String): Boolean = if (defaultSelected) id !in exceptions else id in exceptions
    fun toggle(id: String): PhoneDownloadScopeSelection = copy(exceptions =
        if (id in exceptions) exceptions - id else exceptions + id)
}

/** A view over the existing durable downloads, never a second queue or a copy of the files. */
@Composable internal fun PhoneMediaDownloads(
    controller: DownloadController, accountKey: String, onBack: () -> Unit,
    onOpen: (DownloadRecord) -> Unit, modifier: Modifier = Modifier,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    var completed by rememberSaveable { mutableStateOf(false) }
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
    val all = state.items.filter { it.mediaDownload && it.accountKey == accountKey }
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
    val interaction = if (selecting) Modifier.toggleable(selected, enabled = !busy, role = Role.Checkbox) { onSelect() }
        else Modifier.clickable(enabled = !busy) {
            if (item.localUri.isNotBlank() && (item.complete || item.downloaded > 0)) onOpen() else onMenu()
        }
    Column(Modifier.fillMaxWidth().padding(horizontal = 23.dp)) {
        Row(Modifier.fillMaxWidth().then(interaction).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) Checkbox(selected, onCheckedChange = null, enabled = !busy)
            Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(if (item.mediaEpisodeNumber > 0) "第 ${item.mediaEpisodeNumber} 集" else item.name,
                    style = PhoneMediaType.itemTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (item.mediaEpisodeNumber > 0) Text(item.name, style = PhoneMediaType.secondary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(mediaDownloadStatus(item), style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!item.complete) Text(buildString {
                    append("${readableSize(item.downloaded)} / ${readableSize(item.expectedSize)}")
                    speed?.takeIf { it > 0 }?.let { append(" · ${readableSize(it)}/s") }
                }, style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!selecting) {
                if (item.complete) TextButton(onOpen, enabled = !busy && item.localUri.isNotBlank()) { Text("播放") }
                else if (item.status in setOf("queued", "running", "paused", "interrupted", "failed")) {
                    IconButton(if (item.active) onPause else onResume, enabled = !busy) {
                        PhoneMediaIcon(if (item.active) R.drawable.media_ic_pause else R.drawable.media_ic_play,
                            if (item.active) "暂停下载" else "继续下载")
                    }
                }
                IconButton(onMenu, enabled = !busy) { PhoneMediaIcon(R.drawable.media_ic_dots_three_vertical, "下载操作") }
            }
        }
        if (!item.complete && item.expectedSize > 0) LinearProgressIndicator(
            { (item.downloaded.toDouble() / item.expectedSize).toFloat().coerceIn(0f, 1f) },
            Modifier.fillMaxWidth().height(2.dp))
        else if (!item.complete && item.active && item.expectedSize < 0) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        if (item.error.isNotBlank()) Text(item.error, Modifier.padding(vertical = 6.dp), style = PhoneMediaType.secondary,
            color = MaterialTheme.colorScheme.error)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable private fun MediaDownloadWork(entries: List<DownloadRecord>, selecting: Boolean, selection: Set<String>, expanded: Boolean, busy: Boolean,
    onClick: () -> Unit, onSelect: () -> Unit) {
    val first = entries.first()
    val poster = entries.firstOrNull { it.mediaPosterPath.isNotBlank() }?.mediaPosterPath
    val allSelected = entries.all { it.id in selection }
    val interaction = if (selecting) Modifier.toggleable(allSelected, enabled = !busy, role = Role.Checkbox) { onSelect() }
        else Modifier.clickable(enabled = !busy, onClick = onClick).semantics { stateDescription = if (expanded) "已展开" else "已收起" }
    Row(Modifier.fillMaxWidth().then(interaction).padding(horizontal = 23.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (selecting) Checkbox(allSelected, onCheckedChange = null, enabled = !busy)
        Box(Modifier.size(84.dp, 118.dp).clip(RoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
            if (poster != null) AsyncImage(File(poster), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else PhoneMediaIcon(R.drawable.media_ic_film_reel, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(first.mediaWorkTitle.ifBlank { first.name }, style = PhoneMediaType.sectionTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val status = when {
                entries.all { it.complete } -> "已下载"
                entries.any { it.status == "failed" } -> "部分下载失败"
                entries.any { it.active } -> "正在下载"
                entries.any { it.status == "interrupted" } -> "下载中断"
                entries.all { it.status == "paused" } -> "已暂停"
                else -> "状态待查看"
            }
            Text(if (entries.any { it.mediaEpisodeNumber > 0 }) "${entries.size} 集 · $status" else status,
                style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val downloaded = entries.sumOf { it.downloaded.coerceAtLeast(0) }
            val total = if (entries.any { it.expectedSize < 0 }) "总大小未知" else readableSize(entries.sumOf { it.expectedSize })
            Text("${readableSize(downloaded)} / $total",
                style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!selecting) PhoneMediaIcon(if (expanded) R.drawable.media_ic_caret_up else R.drawable.media_ic_caret_down,
            null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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

@Composable internal fun PhoneMediaDownloadConfirmation(proposal: PhoneMediaDownloadProposal?, controller: DownloadController,
    loading: Boolean, problem: MediaProblem?, onlySeason: Boolean?, currentSeason: String?, onScope: (Boolean) -> Unit,
    onRetry: () -> Unit, onDismiss: () -> Unit, onConfirm: (List<MediaDownloadRequest>) -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    val directory = state.tree
    val available by produceState<Long?>(null, directory) { value = withContext(Dispatchers.IO) { controller.target.availableBytes(directory) } }
    val choices = proposal?.choices.orEmpty()
    val scopeKey = when (onlySeason) {
        true -> "season/${currentSeason.orEmpty()}"
        false -> "series"
        null -> "item"
    }
    // The proposal itself is route-owned transient state. Keep only user changes in
    // memory, so a large series never serializes every candidate into a Bundle.
    val selections = remember { mutableStateMapOf<String, PhoneDownloadScopeSelection>() }
    val selection = selections[scopeKey] ?: PhoneDownloadScopeSelection()
    val selected = choices.filter { selection.contains(it.id) }
    val total = if (selected.any { it.size < 0 }) null else selected.sumOf { it.size }
    FileOperationSheet("下载", onDismiss, footer = {
        TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("取消", style = PhoneMediaType.action) }
        if (proposal != null) Button(onClick = {
            val current = selections[scopeKey] ?: PhoneDownloadScopeSelection()
            val requests = choices.filter { current.contains(it.id) }.map { it.request }
            if (requests.isNotEmpty()) onConfirm(requests)
        },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(9.dp),
            enabled = selected.isNotEmpty() && !state.busy && !loading && problem == null) {
            Text("下载 ${selected.size} 项", style = PhoneMediaType.action, maxLines = 1)
        }
    }) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (proposal != null) Text(proposal.title, style = PhoneMediaType.itemTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (onlySeason != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton({ if (!onlySeason) onScope(true) }, enabled = currentSeason != null, modifier = Modifier.weight(1f)) {
                    Text(currentSeason ?: "本季", color = if (onlySeason) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton({ if (onlySeason) onScope(false) }, modifier = Modifier.weight(1f)) {
                    Text("整剧", color = if (!onlySeason) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (loading) Row(Modifier.fillMaxWidth().heightIn(min = 96.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp)); Text("正在读取可下载的集数与文件…", style = PhoneMediaType.secondary)
            }
            if (problem != null) MediaProblemCard(problem, onRetry)
            if (proposal != null) {
                Text("保存到：${downloadDirectoryLabel(directory)}", style = PhoneMediaType.secondary,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("已选择 ${selected.size} 项 · " + (total?.let(::readableSize) ?: "总大小未知"),
                    style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                available?.let { bytes ->
                    Text("当前可用 ${readableSize(bytes)}" + if (total != null && total > bytes)
                        "，所选总量超出可用空间，可减少集数或分批下载。" else "",
                        style = PhoneMediaType.secondary, color = if (total != null && total > bytes)
                            MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = {
                    val current = selections[scopeKey] ?: PhoneDownloadScopeSelection()
                    selections[scopeKey] = PhoneDownloadScopeSelection(defaultSelected = !choices.all { current.contains(it.id) })
                },
                    enabled = choices.isNotEmpty() && !loading && !state.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (choices.isNotEmpty() && selected.size == choices.size) "取消全选" else "全选", style = PhoneMediaType.action)
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).weight(1f, fill = false)) {
                    items(choices, key = { it.id }) { choice ->
                        val checked = choice in selected
                        Row(Modifier.fillMaxWidth().toggleable(checked, enabled = !loading && !state.busy, role = Role.Checkbox) {
                            selections[scopeKey] = (selections[scopeKey] ?: PhoneDownloadScopeSelection()).toggle(choice.id)
                        }.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, onCheckedChange = null, enabled = !loading && !state.busy)
                            Column(Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(choice.title, style = PhoneMediaType.itemTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(listOf(choice.version, readableSize(choice.size)).filter { it.isNotBlank() }.joinToString(" · "),
                                    style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
