package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import io.github.kkwans.nasfilebrowser.ui.FilewayPhoneTabs

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import coil3.compose.AsyncImage
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.MediaAccountScope
import io.github.kkwans.nasfilebrowser.data.operationFeedback
import io.github.kkwans.nasfilebrowser.download.*
import io.github.kkwans.nasfilebrowser.ui.FileOperationSheet
import io.github.kkwans.nasfilebrowser.ui.FilewayAlertDialog
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusBanner
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusKind
import io.github.kkwans.nasfilebrowser.ui.designsystem.filewaySelectionColors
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
        (state.error ?: state.notice)?.let { snackbar.showSnackbar(it, withDismissAction = false) }
    }
    LifecycleStartEffect(controller) {
        controller.visible(true, "media-downloads")
        onStopOrDispose { controller.visible(false, "media-downloads") }
    }
    val records = all.filter { it.complete == completed }
    val works = records.groupBy { it.mediaWorkKey }.toList()
    val selected = records.filter { it.id in selection }
    val totalCachedBytes = remember(all) { all.sumOf { it.downloaded.coerceAtLeast(0L) } }
    val totalWorksCount = remember(all) { all.groupBy { it.mediaWorkKey }.size }
    var selectedSeasonId by rememberSaveable(openedWork, completed) { mutableStateOf<String?>(null) }
    LaunchedEffect(records.map { it.id }) { selection = selection.intersect(records.map { it.id }.toSet()) }
    fun choose(item: DownloadRecord) { selection = if (item.id in selection) selection - item.id else selection + item.id }
    fun androidx.compose.foundation.lazy.LazyListScope.episodeItems(entries: List<DownloadRecord>, showBanner: Boolean) {
        val prefix = entries.first().mediaWorkKey
        val seasons = entries.groupBy { it.mediaSeasonId }.values.sortedBy { mediaDownloadSeasonNumber(it.first()) ?: Long.MAX_VALUE }
        val filteredSeasons = if (selectedSeasonId != null && seasons.any { it.first().mediaSeasonId == selectedSeasonId }) {
            seasons.filter { it.first().mediaSeasonId == selectedSeasonId }
        } else seasons
        if (showBanner) {
            item(key = "banner/$prefix") {
                MediaDownloadStageBanner(
                    entries = entries,
                    busy = state.busy,
                    onPlayOffline = {
                        val target = sortMediaDownloadEntriesForPlayback(entries).firstOrNull {
                            it.localUri.isNotBlank() && (it.complete || it.downloaded > 0)
                        }
                        if (target != null) onOpen(target)
                    },
                    onPauseAll = { controller.batch(entries.filter { it.active }, "pause") },
                    onResumeAll = { controller.batch(entries.filter { !it.complete && !it.active }, "resume") },
                )
            }
        }
        if (seasons.size > 1) {
            item(key = "season-filter/$prefix") {
                LazyRow(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "season-all") {
                        MediaSeasonFilterPill(
                            label = "全部季 (${entries.size})",
                            selected = selectedSeasonId == null,
                            onClick = { selectedSeasonId = null },
                        )
                    }
                    items(seasons, key = { "pill/${it.first().mediaSeasonId}" }) { season ->
                        val sId = season.first().mediaSeasonId
                        val label = mediaDownloadSeasonLabel(season.first()) ?: "其他集数"
                        MediaSeasonFilterPill(
                            label = "$label (${season.size})",
                            selected = selectedSeasonId == sId,
                            onClick = { selectedSeasonId = sId },
                        )
                    }
                }
            }
        }
        filteredSeasons.forEach { season ->
            val sorted = season.sortedWith(compareBy<DownloadRecord> {
                it.mediaEpisodeNumber.takeIf { number -> number > 0 } ?: Long.MAX_VALUE
            }.thenBy { it.createdAt })
            if (season.first().mediaSeasonId.isNotBlank() && seasons.size == 1) {
                item(key = "season/$prefix/${season.first().mediaSeasonId}") {
                    Text(
                        mediaDownloadSeasonLabel(season.first()) ?: "其他集数",
                        Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
                        style = PhoneMediaType.itemTitle.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            }
            items(sorted, key = { "entry/${it.id}" }) { item ->
                MediaDownloadEntry(
                    item = item,
                    fallbackPoster = resolveDownloadPosterModel(entries),
                    selecting = selecting,
                    selected = item.id in selection,
                    busy = state.busy,
                    speed = state.speeds[item.id],
                    onSelect = { choose(item) },
                    onOpen = { onOpen(item) },
                    onMenu = { menu = item.id },
                    onPause = { controller.pause(item) },
                    onResume = { controller.resume(item) },
                )
            }
        }
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    @Composable fun entries(entries: List<DownloadRecord>) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp + navBottom), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            episodeItems(entries, showBanner = true)
        }
    }
    val windowLayout = LocalFilewayWindowLayout.current
    val dual = LocalTabletLayoutConfig.current.useWorkspaceDualPane(windowLayout)
    // A tablet's auto-selected right pane is not a navigation entry.
    val expandedInline = !dual && openedWork != null && works.any { it.first == openedWork }
    fun leave() {
        when {
            selecting -> { selecting = false; selection = emptySet() }
            expandedInline -> openedWork = null
            else -> onBack()
        }
    }
    io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler(
        enabled = menu == null && deletion == null && !directory && (selecting || expandedInline),
        onBack = ::leave,
    )
    val downloadPager = rememberPagerState(initialPage = if (completed) 1 else 0) { 2 }
    val downloadPagerScope = rememberCoroutineScope()
    fun selectDownloadTab(value: Boolean) {
        if (completed == value) return
        completed = value
        selecting = false
        selection = emptySet()
        openedWork = null
        val target = if (value) 1 else 0
        if (downloadPager.currentPage != target) {
            downloadPagerScope.launch { downloadPager.animateScrollToPage(target) }
        }
    }
    LaunchedEffect(completed) {
        val target = if (completed) 1 else 0
        if (downloadPager.currentPage != target && !downloadPager.isScrollInProgress) {
            downloadPager.animateScrollToPage(target)
        }
    }
    LaunchedEffect(downloadPager) {
        snapshotFlow { downloadPager.settledPage }.collect { page ->
            val target = page == 1
            if (target != completed) {
                completed = target
                selecting = false
                selection = emptySet()
                openedWork = null
            }
        }
    }
    @Composable
    fun DownloadsSegmentedCapsule() {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Row(Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf(false to "下载中", true to "已下载").forEach { (value, label) ->
                    val active = completed == value
                    val count = all.count { it.complete == value }
                    Surface(
                        onClick = { selectDownloadTab(value) },
                        shape = RoundedCornerShape(8.dp),
                        color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent,
                        shadowElevation = if (active) 1.dp else 0.dp,
                    ) {
                        Text(
                            text = "$label ($count)",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = PhoneMediaType.badge.copy(
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                fontFeatureSettings = "tnum",
                            ),
                            color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
    @Composable
    fun DownloadsStatsPill() {
        if (all.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Text(
                    text = "共 $totalWorksCount 部 · ${readableSize(totalCachedBytes)}",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = PhoneMediaType.badge.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            if (dual) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(58.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconButton(::leave) { PhoneMediaIcon(R.drawable.media_ic_caret_left, "返回") }
                    Text(
                        "我的下载",
                        style = PhoneMediaType.pageTitle,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(4.dp))
                    DownloadsSegmentedCapsule()
                    Spacer(Modifier.weight(1f))
                    DownloadsStatsPill()
                    TextButton({ selecting = !selecting; selection = emptySet() }, enabled = records.isNotEmpty() && !state.busy) {
                        Text(if (selecting) "完成" else "选择")
                    }
                    IconButton({ directory = true }) { PhoneMediaIcon(R.drawable.media_ic_folder_simple, "下载目录") }
                }
            } else {
                PhoneMediaTopAppBar("我的下载", leadingIcon = R.drawable.media_ic_caret_left, leadingDescription = "返回", onLeadingClick = ::leave) {
                    TextButton({ selecting = !selecting; selection = emptySet() }, enabled = records.isNotEmpty() && !state.busy) {
                        Text(if (selecting) "完成" else "选择")
                    }
                    IconButton({ directory = true }) { PhoneMediaIcon(R.drawable.media_ic_folder_simple, "下载目录") }
                }
                if (windowLayout.isCompact) {
                    FilewayPhoneTabs(
                        listOf("下载中 (${all.count { !it.complete }})", "已下载 (${all.count { it.complete }})"),
                        selected = if (completed) 1 else 0,
                        pager = downloadPager,
                    ) { selectDownloadTab(it == 1) }
                    if (all.isNotEmpty()) {
                        Text("共 $totalWorksCount 部 · ${readableSize(totalCachedBytes)}",
                            modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp),
                            style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    DownloadsSegmentedCapsule()
                    DownloadsStatsPill()
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            if (selecting) LazyRow(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, contentPadding = PaddingValues(horizontal = 16.dp)) {
                item { TextButton({ selection = if (selected.size == records.size) emptySet() else records.map { it.id }.toSet() }, enabled = !state.busy) { Text("${if (selected.size == records.size) "取消全选" else "全选"} (${selected.size})") } }
                item { TextButton({ controller.batch(selected.filter { it.active }, "pause") }, enabled = !state.busy && selected.any { it.active }) { Text("暂停") } }
                item { TextButton({ controller.batch(selected.filter { !it.active && !it.complete }, "resume") }, enabled = !state.busy && selected.any { !it.active && !it.complete }) { Text("继续") } }
                item { TextButton({ deletion = selected }, enabled = !state.busy && selected.isNotEmpty()) { Text("删除本机下载", color = MaterialTheme.colorScheme.error) } }
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            @Composable fun WorksListPane(paneModifier: Modifier) {
                LazyColumn(
                    modifier = paneModifier,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp + navBottom),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    works.forEach { (key, work) ->
                        item(key = "work/$key") {
                            MediaDownloadWork(
                                entries = work,
                                selecting = selecting,
                                selection = selection,
                                focused = dual && openedWork == key,
                                expanded = !dual && openedWork == key,
                                busy = state.busy,
                                onClick = { openedWork = if (dual) key else if (openedWork == key) null else key },
                                onSelect = {
                                    selection = if (work.all { it.id in selection }) selection - work.map { it.id }.toSet()
                                    else selection + work.map { it.id }
                                },
                            )
                        }
                        if (!dual && openedWork == key) episodeItems(work, showBanner = false)
                    }
                }
            }

            if (dual) {
                if (works.isEmpty()) {
                    val alternate = all.any { it.complete != completed }
                    io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayCenteredEmptyStage(
                        icon = R.drawable.media_ic_download_simple,
                        title = if (completed) "暂无已下载内容" else "暂无下载任务",
                        description = when {
                            !alternate -> "从影片详情选择片源或剧集，下载后即可离线观看。"
                            completed -> "下载完成后，影片会出现在这里。"
                            else -> "已完成的影片可以离线观看。"
                        },
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = navBottom),
                        actionLabel = if (!alternate) "返回浏览" else if (completed) "查看下载中" else "查看已下载",
                        onAction = { if (alternate) selectDownloadTab(!completed) else onBack() },
                    )
                } else {
                    LaunchedEffect(dual, works.firstOrNull()?.first) {
                        if ((openedWork == null || works.none { it.first == openedWork }) && works.isNotEmpty()) {
                            openedWork = works.first().first
                        }
                    }
                    val expanded = works.firstOrNull { it.first == openedWork }?.second
                    val splitState = rememberFilewaySplitWorkspaceState(
                        sceneKey = "media_downloads",
                        spec = SplitPaneSpec(defaultRatio = 0.38f, minLeftDp = 300f, minRightDp = 360f),
                    )
                    FilewaySplitWorkspace(
                        state = splitState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        listPane = { WorksListPane(Modifier.fillMaxSize()) },
                        detailPane = {
                            Box(Modifier.fillMaxSize()) {
                                if (expanded != null) {
                                    entries(expanded)
                                } else {
                                    MediaDownloadsEmptyStage(
                                        icon = R.drawable.media_ic_film_reel,
                                        title = "选择一部作品",
                                        subtitle = "在左侧选择已缓存的影视作品，即可查看分季集数、离线播放或管理下载。",
                                    )
                                }
                            }
                        },
                    )
                }
            } else {
                HorizontalPager(
                    state = downloadPager,
                    userScrollEnabled = !selecting && openedWork == null,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) { pageIndex ->
                    val pageCompleted = pageIndex == 1
                    val pageRecords = all.filter { it.complete == pageCompleted }
                    val pageWorks = pageRecords.groupBy { it.mediaWorkId.ifBlank { it.id } }.entries.toList()
                    if (pageWorks.isEmpty()) {
                        val alternate = all.any { it.complete != pageCompleted }
                        io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayCenteredEmptyStage(
                            icon = R.drawable.media_ic_download_simple,
                            title = if (pageCompleted) "暂无已下载内容" else "暂无下载任务",
                            description = when {
                                !alternate -> "从影片详情选择片源或剧集，下载后即可离线观看。"
                                pageCompleted -> "下载完成后，影片会出现在这里。"
                                else -> "已完成的影片可以离线观看。"
                            },
                            modifier = Modifier.fillMaxSize().padding(bottom = navBottom),
                            actionLabel = if (!alternate) "返回浏览" else if (pageCompleted) "查看下载中" else "查看已下载",
                            onAction = { if (alternate) selectDownloadTab(!pageCompleted) else onBack() },
                        )
                    } else if (pageCompleted == completed) {
                        WorksListPane(Modifier.fillMaxSize())
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp + navBottom),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            pageWorks.forEach { (key, work) ->
                                item(key = "preview-work/$pageIndex/$key") {
                                    MediaDownloadWork(
                                        entries = work,
                                        selecting = false,
                                        selection = emptySet(),
                                        focused = false,
                                        expanded = false,
                                        busy = state.busy,
                                        onClick = { selectDownloadTab(pageCompleted) },
                                        onSelect = {},
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        io.github.kkwans.nasfilebrowser.ui.FilewayGlassSnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 16.dp),
        )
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
private fun MediaDownloadsEmptyStage(icon: Int, title: String, subtitle: String) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 360.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(72.dp).clip(CircleShape).background(colors.primary.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier.size(50.dp).clip(CircleShape).background(colors.primary.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    PhoneMediaIcon(icon, null, Modifier.size(26.dp), tint = colors.primary)
                }
            }
            Text(
                text = title,
                style = PhoneMediaType.sectionTitle.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onSurface,
            )
            Text(
                text = subtitle,
                style = PhoneMediaType.secondary,
                color = colors.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

@Composable
private fun MediaSeasonFilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        border = if (selected) BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f))
        else BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = PhoneMediaType.badge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
        )
    }
}

private fun resolveDownloadPosterModel(entries: List<DownloadRecord>): Any? {
    for (entry in entries) {
        val raw = entry.mediaPosterPath.trim()
        if (raw.isEmpty()) continue
        if (raw.startsWith("http://", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true) ||
            raw.startsWith("content://", ignoreCase = true)
        ) return raw
        val file = File(raw.removePrefix("file://"))
        if (file.exists()) return file
    }
    return null
}

@Composable
private fun MediaDownloadStageBanner(
    entries: List<DownloadRecord>,
    busy: Boolean,
    onPlayOffline: () -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val first = entries.first()
    val poster = remember(entries) { resolveDownloadPosterModel(entries) }
    val completedCount = entries.count { it.complete }
    val totalBytes = entries.sumOf { it.expectedSize.coerceAtLeast(0L) }
    val downloadedBytes = entries.sumOf { it.downloaded.coerceAtLeast(0L) }
    val hasPlayable = entries.any { it.localUri.isNotBlank() && (it.complete || it.downloaded > 0) }
    val hasActive = entries.any { it.active }
    val hasResumable = entries.any { !it.complete && !it.active && it.status in setOf("paused", "interrupted", "failed") }

    FilewaySettingsCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
        shape = RoundedCornerShape(18.dp),
        contentPadding = PaddingValues(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(76.dp, 108.dp).clip(RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (poster != null) {
                    AsyncImage(poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    EditorialArtworkPlaceholder(
                        title = first.mediaWorkTitle.ifBlank { first.name.substringBeforeLast('.') },
                        style = EditorialArtworkStyle.POSTER,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = first.mediaWorkTitle.ifBlank { first.name.substringBeforeLast('.') },
                    style = PhoneMediaType.sectionTitle.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "已完成 $completedCount / ${entries.size} 集 · ${readableSize(downloadedBytes)}${if (totalBytes > 0) " / ${readableSize(totalBytes)}" else ""}",
                    style = PhoneMediaType.badge.copy(fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant,
                )
                val hasFailed = entries.any { it.status == "failed" }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (completedCount == 0 && !hasPlayable && hasResumable) {
                        Button(
                            onClick = onResumeAll,
                            enabled = !busy,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(start = 14.dp, end = 18.dp, top = 8.dp, bottom = 8.dp),
                        ) {
                            PhoneMediaIcon(
                                if (hasFailed) R.drawable.ic_refresh else R.drawable.media_ic_play,
                                null,
                                Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (hasFailed) "重试全部" else "全部继续", style = PhoneMediaType.action)
                        }
                    } else {
                        Button(
                            onClick = onPlayOffline,
                            enabled = !busy && hasPlayable,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(start = 14.dp, end = 18.dp, top = 8.dp, bottom = 8.dp),
                        ) {
                            PhoneMediaIcon(R.drawable.media_ic_play_fill, null, Modifier.size(16.dp).offset(x = 1.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("继续离线播放", style = PhoneMediaType.action)
                        }
                        if (hasActive) {
                            OutlinedButton(
                                onClick = onPauseAll,
                                enabled = !busy,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Text("全部暂停", style = PhoneMediaType.action)
                            }
                        } else if (hasResumable) {
                            OutlinedButton(
                                onClick = onResumeAll,
                                enabled = !busy,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Text(if (hasFailed) "重试全部" else "全部继续", style = PhoneMediaType.action)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaDownloadEntry(item: DownloadRecord, fallbackPoster: Any?, selecting: Boolean, selected: Boolean, busy: Boolean, speed: Long?,
    onSelect: () -> Unit, onOpen: () -> Unit, onMenu: () -> Unit, onPause: () -> Unit, onResume: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = if (selecting) Modifier.toggleable(selected, enabled = !busy, role = Role.Checkbox) { onSelect() }
        else Modifier.clickable(enabled = !busy) {
            if (item.localUri.isNotBlank() && (item.complete || item.downloaded > 0)) onOpen() else onMenu()
        }
    val isEpisode = item.mediaEpisodeNumber > 0
    val cleanFileStem = remember(item.name) { item.name.substringBeforeLast('.') }
    val displayTitle = when {
        isEpisode -> "第 ${item.mediaEpisodeNumber} 集"
        cleanFileStem.isNotBlank() -> cleanFileStem
        else -> item.mediaWorkTitle.ifBlank { item.name }
    }
    val resolution = remember(item.name) { extractMediaResolution(item.name) }
    val isFailed = item.status == "failed"
    val isInterrupted = item.status == "interrupted"
    val statusColor = when {
        item.complete -> Color(0xFF1F9D55)
        isFailed -> colors.error
        isInterrupted -> Color(0xFFD97706)
        item.active -> colors.primary
        else -> colors.onSurfaceVariant
    }
    val statusText = if (item.complete) "已下载" else mediaDownloadStatus(item)
    val sizeSummary = if (item.complete) {
        if (item.expectedSize > 0) readableSize(item.expectedSize) else readableSize(item.downloaded)
    } else {
        buildString {
            append("${readableSize(item.downloaded)} / ${readableSize(item.expectedSize)}")
            speed?.takeIf { it > 0 }?.let { append(" · ${readableSize(it)}/s") }
        }
    }
    val selectionColors = filewaySelectionColors(selected = selecting && selected, focused = false, unselectedColor = colors.surfaceContainerLow)
    val border = selectionColors.border ?: BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (colors.background.luminance() > 0.5f) 0.55f else 0.32f))
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        shape = RoundedCornerShape(14.dp),
        color = selectionColors.containerColor,
        border = border,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().then(interaction).padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Row 1: Title (+ inline resolution badge) + subtle overflow icon
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selecting) Checkbox(selected, onCheckedChange = null, enabled = !busy, modifier = Modifier.padding(top = 2.dp))
                Column(
                    modifier = Modifier.weight(1f).padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = displayTitle,
                        style = PhoneMediaType.itemTitle.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // Row 2: Status dot + status + size + optional resolution chip (full width, never crushed)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor))
                        Text(
                            text = statusText,
                            style = PhoneMediaType.badge.copy(fontWeight = FontWeight.Medium),
                            color = statusColor,
                            maxLines = 1,
                        )
                        Text(
                            text = sizeSummary,
                            style = PhoneMediaType.badge.copy(fontFeatureSettings = "tnum"),
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (resolution != null) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = colors.primary.copy(alpha = 0.11f),
                            ) {
                                Text(
                                    text = resolution,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    style = PhoneMediaType.badge.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.primary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                if (!selecting) {
                    IconButton(onMenu, enabled = !busy, modifier = Modifier.size(44.dp)) {
                        PhoneMediaIcon(
                            R.drawable.media_ic_dots_three_vertical,
                            "下载操作",
                            Modifier.size(18.dp),
                            tint = colors.onSurfaceVariant,
                        )
                    }
                }
            }
            // Row 3: Progress bar + compact single-action pill (no giant round buttons!)
            if (!item.complete || (!selecting && item.localUri.isNotBlank())) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!item.complete && item.expectedSize > 0) {
                        val fraction = (item.downloaded.toDouble() / item.expectedSize).toFloat().coerceIn(0f, 0.99f)
                        val progressColor = downloadProgressColor(item.status, colors)
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(999.dp)),
                            color = progressColor,
                            trackColor = progressColor.copy(alpha = 0.16f),
                            gapSize = 0.dp,
                            drawStopIndicator = {},
                        )
                        Text(
                            text = "${(fraction * 100).toInt()}%",
                            style = PhoneMediaType.badge.copy(
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum",
                            ),
                            color = colors.onSurfaceVariant,
                        )
                    } else if (!item.complete && item.active) {
                        LinearProgressIndicator(
                            modifier = Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(999.dp)),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (!selecting) {
                        val actionSpec = when {
                            item.complete -> Triple("播放", R.drawable.media_ic_play_fill, colors.primary to onOpen)
                            item.active -> Triple("暂停", R.drawable.media_ic_pause, colors.primary to onPause)
                            isFailed -> Triple("重试", R.drawable.ic_refresh, colors.error to onResume)
                            item.status in setOf("queued", "running", "paused", "interrupted") ->
                                Triple("继续", R.drawable.media_ic_play, colors.primary to onResume)
                            else -> null
                        }
                        if (actionSpec != null) {
                            val (label, iconRes, pair) = actionSpec
                            val (tint, onAction) = pair
                            Surface(
                                onClick = onAction,
                                enabled = !busy && (!item.complete || item.localUri.isNotBlank()),
                                shape = RoundedCornerShape(999.dp),
                                color = tint.copy(alpha = if (colors.background.luminance() > 0.5f) 0.11f else 0.18f),
                                border = BorderStroke(0.5.dp, tint.copy(alpha = 0.28f)),
                            ) {
                                Row(
                                    modifier = Modifier.heightIn(min = 32.dp).padding(horizontal = 12.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    PhoneMediaIcon(iconRes, null, Modifier.size(13.dp), tint = tint)
                                    Text(
                                        text = label,
                                        style = PhoneMediaType.badge.copy(fontWeight = FontWeight.SemiBold),
                                        color = tint,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (item.error.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = colors.error.copy(alpha = if (colors.background.luminance() > 0.5f) 0.08f else 0.14f),
                    border = BorderStroke(0.5.dp, colors.error.copy(alpha = 0.22f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PhoneMediaIcon(R.drawable.media_ic_info, null, Modifier.size(14.dp), tint = colors.error)
                        Text(
                            text = io.github.kkwans.nasfilebrowser.ui.formatFriendlyDownloadError(item.error),
                            style = PhoneMediaType.badge,
                            color = colors.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable private fun MediaDownloadWork(
    entries: List<DownloadRecord>,
    selecting: Boolean,
    selection: Set<String>,
    focused: Boolean,
    expanded: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val first = entries.first()
    val poster = remember(entries) { resolveDownloadPosterModel(entries) }
    val allSelected = entries.all { it.id in selection }
    val interaction = if (selecting) Modifier.toggleable(allSelected, enabled = !busy, role = Role.Checkbox) { onSelect() }
        else Modifier.clickable(enabled = !busy, onClick = onClick).semantics { stateDescription = if (expanded || focused) "已选中" else "未选中" }
    val status = when {
        entries.all { it.complete } -> "已下载" to Color(0xFF1F9D55)
        entries.any { it.status == "failed" } -> "下载失败" to colors.error
        entries.any { it.active } -> "下载中" to colors.primary
        entries.any { it.status == "interrupted" } -> "已中断" to Color(0xFFD97706)
        entries.all { it.status == "paused" } -> "已暂停" to colors.onSurfaceVariant
        else -> "待查看" to colors.onSurfaceVariant
    }
    val downloaded = entries.sumOf { it.downloaded.coerceAtLeast(0) }
    val totalBytes = entries.sumOf { it.expectedSize.coerceAtLeast(0) }
    val knownTotal = totalBytes > 0 && entries.none { it.expectedSize <= 0 && !it.complete }
    val fraction = if (knownTotal) (downloaded.toDouble() / totalBytes).toFloat().coerceIn(0f, 0.99f) else 0f
    val selectionColors = filewaySelectionColors(
        selected = selecting && allSelected,
        focused = !selecting && (focused || expanded),
        unselectedColor = colors.surfaceContainerLow,
    )
    val border = selectionColors.border ?: if (!focused && !expanded && !(selecting && allSelected)) {
        BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (colors.background.luminance() > 0.5f) 0.55f else 0.32f))
    } else null
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = selectionColors.containerColor,
        border = border,
    ) {
        Row(
            Modifier.fillMaxWidth().then(interaction).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) Checkbox(allSelected, onCheckedChange = null, enabled = !busy)
            Box(
                Modifier.size(64.dp, 94.dp).clip(RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (poster != null) {
                    AsyncImage(poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    EditorialArtworkPlaceholder(
                        title = first.mediaWorkTitle.ifBlank { first.name.substringBeforeLast('.') },
                        style = EditorialArtworkStyle.POSTER,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    first.mediaWorkTitle.ifBlank { first.name.substringBeforeLast('.') },
                    style = PhoneMediaType.itemTitle.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = status.second.copy(alpha = 0.14f),
                    ) {
                        Text(
                            status.first,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = PhoneMediaType.badge,
                            color = status.second,
                        )
                    }
                    if (entries.any { it.mediaEpisodeNumber > 0 }) {
                        val completedCount = entries.count { it.complete }
                        Text(
                            "$completedCount / ${entries.size} 集",
                            style = PhoneMediaType.badge.copy(fontFeatureSettings = "tnum"),
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                val total = if (entries.any { it.expectedSize < 0 }) "大小未知" else readableSize(entries.sumOf { it.expectedSize })
                Text(
                    if (entries.all { it.complete }) "占用空间 $total" else "${readableSize(downloaded)} / $total",
                    style = PhoneMediaType.badge.copy(fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant,
                )
                if (!knownTotal && entries.any { !it.complete }) {
                    if (entries.any { it.active }) LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp))
                } else if (!entries.all { it.complete }) {
                    val dominantStatus = when {
                        entries.any { it.status == "failed" } -> "failed"
                        entries.any { it.active } -> "running"
                        entries.any { it.status == "interrupted" } -> "interrupted"
                        entries.all { it.status == "paused" } -> "paused"
                        else -> "queued"
                    }
                    val progressColor = downloadProgressColor(dominantStatus, colors)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(999.dp)),
                            color = progressColor,
                            trackColor = progressColor.copy(alpha = 0.16f),
                            gapSize = 0.dp,
                            drawStopIndicator = {},
                        )
                        Text(
                            "${(fraction * 100).toInt()}%",
                            style = PhoneMediaType.badge.copy(
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum",
                            ),
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
            if (!selecting && !focused) {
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

private fun downloadProgressColor(status: String, colors: ColorScheme): Color = when (status) {
    "failed" -> colors.error
    "interrupted" -> Color(0xFFD97706)
    "paused" -> colors.outline
    else -> colors.primary
}

private fun sortMediaDownloadEntriesForPlayback(entries: List<DownloadRecord>): List<DownloadRecord> =
    entries.sortedWith(compareBy<DownloadRecord> { mediaDownloadSeasonNumber(it) ?: Long.MAX_VALUE }
        .thenBy { it.mediaEpisodeNumber.takeIf { number -> number > 0 } ?: Long.MAX_VALUE }
        .thenBy { it.createdAt })

private fun extractMediaResolution(name: String): String? =
    Regex("(?i)(?:^|[._\\-\\s\\[(])(2160p|4k|1440p|1080p|720p|480p)(?:$|[._\\-\\s\\])])")
        .find(name)?.groupValues?.get(1)?.uppercase()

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
                feedbackError = true; feedback = operationFeedback(failure, "下载操作失败，请重试")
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
