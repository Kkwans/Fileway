package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.designsystem.filewaySelectionColors
import io.github.kkwans.nasfilebrowser.ui.serverTime
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTopAppBar as FilewayTopAppBar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun PhoneMediaScanHistory(
    repository: MediaLibraryRepository,
    libraryId: String,
    reviewScanId: String?,
    onSelect: (String?) -> Unit,
    onBack: () -> Unit,
    onReviewItem: (MediaCatalogRef) -> Unit,
    onCatalogChanged: () -> Unit,
    reviewInitiallyOpen: Boolean = false,
    onBrowse: () -> Unit,
) {
    var scans by remember(repository, libraryId) { mutableStateOf(emptyList<MediaScan>()) }
    var next by remember(repository, libraryId) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<MediaFailure?>(null) }
    val scope = rememberCoroutineScope()
    suspend fun load(cursor: String? = null) {
        busy = true
        problem = null
        try {
            when (val result = repository.listScans(libraryId, cursor = cursor)) {
                is MediaReadResult.Success -> {
                    scans = (if (cursor == null) result.value.items else scans + result.value.items).distinctBy { it.id }
                    next = result.value.nextCursor
                }
                is MediaReadResult.Failure -> {
                    if (result.error.invalidatesVisibleData()) { scans = emptyList(); next = null }
                    problem = result.error
                }
            }
        } finally { busy = false }
    }
    val dualPane = LocalFilewayWindowLayout.current.useDualPane
    LaunchedEffect(repository, libraryId, reviewScanId, dualPane) {
        if (reviewScanId == null || dualPane) load()
    }
    LaunchedEffect(dualPane, scans, reviewScanId) {
        if (dualPane && reviewScanId == null && scans.isNotEmpty()) {
            onSelect(scans.first().id)
        }
    }
    if (dualPane) {
        BackHandler(onBack = onBack)
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            FilewayTopAppBar("扫描记录", leadingIcon = R.drawable.ic_arrow_back, leadingDescription = "返回", onLeadingClick = onBack, actions = {
                TextButton(onClick = { scope.launch { load() } }, enabled = !busy) { Text("刷新") }
            })
            Box(Modifier.fillMaxWidth().height(2.dp)) {
                if (busy) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    )
                }
            }
            val splitState = rememberFilewaySplitWorkspaceState(
                sceneKey = "media-scan-history",
                spec = SplitPaneSpec(defaultRatio = 0.32f, minLeftDp = 280f, minRightDp = 380f),
            )
            FilewaySplitWorkspace(
                state = splitState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                showDetailInSinglePane = true,
                listPane = {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (problem != null) item(key = "problem") {
                            MediaProblemCard(MediaProblem("无法读取扫描记录", providerProblem(problem!!), "刷新"), { scope.launch { load() } })
                        }
                        if (!busy && problem == null && scans.isEmpty()) item(key = "empty") {
                            PhoneMediaEmptyState(R.drawable.ic_search, "暂无扫描记录", "在媒体库页面发起扫描后，这里会完整记录每次扫描的时间、耗时与匹配结果。")
                        }
                        items(scans, key = { it.id }) { scan ->
                            ScanHistoryCard(scan = scan, selected = scan.id == reviewScanId, onClick = { onSelect(scan.id) })
                        }
                        if (next != null) item(key = "more") {
                            TextButton(
                                onClick = { val cursor = next; scope.launch { load(cursor) } },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                            ) { Text("加载更多记录") }
                        }
                    }
                },
                detailPane = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val activeScanId = reviewScanId ?: scans.firstOrNull()?.id
                        if (activeScanId != null) {
                            PhoneMediaScanProgress(
                                repository = repository,
                                libraryId = libraryId,
                                scanId = activeScanId,
                                onBack = onBack,
                                onHistory = { onSelect(null) },
                                onReviewItem = onReviewItem,
                                onCatalogChanged = onCatalogChanged,
                                reviewInitiallyOpen = reviewInitiallyOpen,
                                onBrowse = onBrowse,
                                embedded = true,
                            )
                        } else if (!busy) {
                            PhoneMediaEmptyState(R.drawable.ic_search, "选择一次扫描记录", "在左侧选择任意扫描任务，查看识别结果、文件变化与待确认条目。")
                        }
                    }
                },
            )
        }
    } else if (reviewScanId != null) {
        PhoneMediaScanProgress(
            repository = repository,
            libraryId = libraryId,
            scanId = reviewScanId,
            onBack = onBack,
            onHistory = { onSelect(null) },
            onReviewItem = onReviewItem,
            onCatalogChanged = onCatalogChanged,
            reviewInitiallyOpen = reviewInitiallyOpen,
            onBrowse = onBrowse,
        )
    } else {
        ScanHistoryPage("扫描记录", onBack, refresh = { scope.launch { load() } }, busy = busy) {
            if (problem != null) item(key = "problem") {
                MediaProblemCard(MediaProblem("无法读取扫描记录", providerProblem(problem!!), "刷新"), { scope.launch { load() } })
            }
            if (!busy && problem == null && scans.isEmpty()) item(key = "empty") {
                PhoneMediaEmptyState(R.drawable.ic_search, "暂无扫描记录", "在媒体库页面发起扫描后，这里会完整记录每次扫描的时间、耗时与匹配结果。")
            }
            items(scans, key = { it.id }) { scan ->
                ScanHistoryCard(scan = scan, onClick = { onSelect(scan.id) })
            }
            if (next != null) item(key = "more") {
                TextButton(
                    onClick = { val cursor = next; scope.launch { load(cursor) } },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                ) { Text("加载更多记录") }
            }
        }
    }
}

@Composable
private fun ScanHistoryCard(scan: MediaScan, selected: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val (statusText, statusColor) = scanStatusBadge(scan.status)
    val timeText = when {
        scan.createdAt > 0 -> serverTime(scan.createdAt)
        scan.updatedAt > 0 -> serverTime(scan.updatedAt)
        else -> "时间未知"
    }
    val durationText = mediaScanDurationLabel(scan)
    val isLight = colors.background.luminance() > 0.5f
    val unselectedColor = if (isLight) colors.surface else colors.surfaceContainerLow
    val selection = filewaySelectionColors(selected = false, focused = selected, unselectedColor = unselectedColor)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = selection.containerColor,
        border = selection.border ?: if (selected) null else BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (isLight) 0.7f else 0.5f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = scan.sourceLabel?.takeIf(String::isNotBlank) ?: "媒体文件夹",
                    style = PhoneMediaType.itemTitle.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ScanStatusPill(statusText, statusColor)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = timeText,
                    style = PhoneMediaType.badge,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
                if (durationText != null) {
                    Text("·", style = PhoneMediaType.badge, color = colors.onSurfaceVariant.copy(alpha = 0.5f))
                    Text(durationText, style = PhoneMediaType.badge, color = colors.onSurfaceVariant, maxLines = 1)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = colors.surfaceContainerLow,
                ) {
                    Text(
                        text = mediaScanModeLabel(scan.mode),
                        style = PhoneMediaType.badge,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Text(
                    text = "已处理 ${scan.processed} 项",
                    style = PhoneMediaType.badge,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${mediaScanHistoryActionLabel(scan.status)} ›",
                    style = PhoneMediaType.badge.copy(fontWeight = FontWeight.Medium),
                    color = colors.primary,
                )
            }
        }
    }
}

@Composable
private fun ScanStatusPill(label: String, tint: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = tint.copy(alpha = 0.12f),
    ) {
        Text(
            text = label,
            style = PhoneMediaType.badge.copy(fontWeight = FontWeight.SemiBold),
            color = tint,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun scanStatusBadge(status: MediaScanStatus): Pair<String, Color> {
    val colors = MaterialTheme.colorScheme
    return when (status) {
        MediaScanStatus.COMPLETED -> "已完成" to Color(0xFF1F9D55)
        MediaScanStatus.RUNNING -> "扫描中" to colors.primary
        MediaScanStatus.QUEUED -> "排队中" to colors.primary
        MediaScanStatus.INTERRUPTED -> "待恢复" to Color(0xFFD97706)
        MediaScanStatus.FAILED -> "失败" to colors.error
        MediaScanStatus.CANCELED -> "已取消" to colors.onSurfaceVariant
        MediaScanStatus.UNKNOWN -> "未知" to colors.onSurfaceVariant
    }
}

@Composable
private fun PhoneMediaScanProgress(
    repository: MediaLibraryRepository,
    libraryId: String,
    scanId: String,
    onBack: () -> Unit,
    onHistory: () -> Unit,
    onReviewItem: (MediaCatalogRef) -> Unit,
    onCatalogChanged: () -> Unit,
    reviewInitiallyOpen: Boolean = false,
    onBrowse: () -> Unit,
    embedded: Boolean = false,
) {
    var scan by remember(repository, scanId) { mutableStateOf<MediaScan?>(null) }
    var metadata by remember(repository, scanId) { mutableStateOf<MediaMetadataJob?>(null) }
    var problem by remember(repository, scanId) { mutableStateOf<String?>(null) }
    var retrying by remember(repository, scanId) { mutableStateOf(false) }
    var reviewProblem by remember(repository, scanId) { mutableStateOf<String?>(null) }
    var items by remember(repository, scanId, metadata?.generation) { mutableStateOf(emptyList<MediaMetadataReviewItem>()) }
    var next by remember(repository, scanId, metadata?.generation) { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var changing by remember { mutableStateOf(false) }
    var paging by remember { mutableStateOf(false) }
    var activeSection by rememberSaveable(scanId) {
        mutableStateOf(if (reviewInitiallyOpen) "review" else "results")
    }
    var resultFilter by remember(repository, scanId) { mutableStateOf("all") }
    var resultItems by remember(repository, scanId, resultFilter, metadata?.generation) { mutableStateOf(emptyList<MediaMetadataResultItem>()) }
    var resultNext by remember(repository, scanId, resultFilter, metadata?.generation) { mutableStateOf<String?>(null) }
    var resultLoading by remember { mutableStateOf(false) }
    var resultProblem by remember { mutableStateOf<String?>(null) }
    var fileFilter by remember(repository, scanId) { mutableStateOf("all") }
    var fileItems by remember(repository, scanId, fileFilter, scan?.generation) { mutableStateOf(emptyList<MediaScanFileResult>()) }
    var fileCounts by remember(repository, scanId, scan?.generation) { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var fileNext by remember(repository, scanId, fileFilter, scan?.generation) { mutableStateOf<String?>(null) }
    var fileLoading by remember { mutableStateOf(false) }
    var fileProblem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var reviewRequest by remember(repository, scanId) { mutableLongStateOf(0) }
    var resultRequest by remember(repository, scanId) { mutableLongStateOf(0) }
    var fileRequest by remember(repository, scanId) { mutableLongStateOf(0) }

    suspend fun loadReview(cursor: String? = null) {
        val request = ++reviewRequest
        val generation = metadata?.generation
        paging = true; reviewProblem = null
        try {
            val result = repository.metadataReview(libraryId, scanId, cursor = cursor)
            if (request != reviewRequest || generation != metadata?.generation) return
            when (result) {
                is MediaReadResult.Success -> {
                    items = (if (cursor == null) result.value.items else items + result.value.items).distinctBy { it.ref }
                    next = result.value.nextCursor
                }
                is MediaReadResult.Failure -> {
                    if (result.error.invalidatesVisibleData()) { items = emptyList(); next = null }
                    reviewProblem = providerProblem(result.error)
                }
            }
        } finally { if (request == reviewRequest) paging = false }
    }
    suspend fun loadResults(cursor: String? = null) {
        val request = ++resultRequest
        val generation = metadata?.generation
        val filter = resultFilter
        resultLoading = true; resultProblem = null
        try {
            val result = repository.metadataResults(libraryId, scanId, filter, cursor = cursor)
            if (request != resultRequest || filter != resultFilter || generation != metadata?.generation) return
            when (result) {
                is MediaReadResult.Success -> {
                    resultItems = (if (cursor == null) result.value.items else resultItems + result.value.items).distinctBy { it.ref }
                    resultNext = result.value.nextCursor
                }
                is MediaReadResult.Failure -> {
                    if (result.error.invalidatesVisibleData()) { resultItems = emptyList(); resultNext = null }
                    resultProblem = providerProblem(result.error)
                }
            }
        } finally { if (request == resultRequest) resultLoading = false }
    }
    suspend fun loadFiles(cursor: String? = null) {
        val request = ++fileRequest
        val generation = scan?.generation
        val filter = fileFilter
        fileLoading = true; fileProblem = null
        try {
            val result = repository.scanFileResults(libraryId, scanId, filter, cursor = cursor)
            if (request != fileRequest || filter != fileFilter || generation != scan?.generation) return
            when (result) {
                is MediaReadResult.Success -> {
                    val preservePages = cursor == null && scan?.status == MediaScanStatus.RUNNING && fileItems.size > 20
                    fileItems = when {
                        cursor != null -> (fileItems + result.value.items).distinctBy { it.sourceFileId }
                        preservePages -> (result.value.items + fileItems).distinctBy { it.sourceFileId }
                        else -> result.value.items
                    }
                    fileCounts = result.value.counts
                    if (!preservePages) fileNext = result.value.nextCursor
                }
                is MediaReadResult.Failure -> {
                    if (result.error.invalidatesVisibleData()) {
                        fileItems = emptyList(); fileNext = null; fileCounts = emptyMap()
                    }
                    fileProblem = providerProblem(result.error)
                }
            }
        } finally { if (request == fileRequest) fileLoading = false }
    }
    LaunchedEffect(repository, scanId, refresh) {
        busy = true; problem = null
        var attempts = 0
        suspend fun retry(failure: MediaFailure): Boolean {
            val wait = scanRefreshDelay(failure.kind, attempts) ?: return false
            attempts++
            busy = false
            retrying = true
            delay(wait)
            return true
        }
        try {
            do {
                val previous = scan
                when (val result = repository.getScan(libraryId, scanId)) {
                    is MediaReadResult.Success -> scan = result.value
                    is MediaReadResult.Failure -> {
                        if (retry(result.error)) continue
                        if (result.error.invalidatesVisibleData()) { scan = null; metadata = null; items = emptyList(); next = null }
                        problem = providerProblem(result.error)
                        break
                    }
                }
                val entry = scan ?: break
                if (entry.status == MediaScanStatus.COMPLETED) {
                    if (previous?.status != MediaScanStatus.COMPLETED) onCatalogChanged()
                    val old = metadata
                    val pipeline = entry.pipeline
                    if (pipeline != null) {
                        metadata = pipeline.metadata
                    } else {
                        when (val result = repository.metadataJob(libraryId, scanId)) {
                            is MediaReadResult.Success -> metadata = result.value
                            is MediaReadResult.Failure -> {
                                if (retry(result.error)) continue
                                if (result.error.kind == MediaFailureKind.NOT_FOUND || result.error.invalidatesVisibleData()) {
                                    metadata = null; items = emptyList(); next = null
                                }
                                if (result.error.kind != MediaFailureKind.NOT_FOUND) problem = providerProblem(result.error)
                            }
                        }
                    }
                    if ((metadata?.matched ?: 0) > (old?.matched ?: 0)) onCatalogChanged()
                } else {
                    metadata = null
                }
                attempts = 0
                retrying = false
                busy = false
                if (problem != null || (scan?.status !in activeScanStates && metadata?.status !in activeScanStates)) break
                delay(2_500)
            } while (true)
        } finally { busy = false; retrying = false }
    }
    val reviewCount = metadata?.review ?: 0
    val selectedSection = if (metadata == null) "files" else activeSection
    LaunchedEffect(repository, scanId, selectedSection, reviewCount, metadata?.generation, refresh) {
        if (selectedSection == "review") loadReview()
    }
    LaunchedEffect(repository, scanId, selectedSection, resultFilter, scan?.pipeline?.resultRevision, metadata, refresh) {
        if (selectedSection == "results") loadResults()
    }
    LaunchedEffect(repository, scanId, selectedSection, fileFilter, scan?.status, scan?.generation, scan?.processed, refresh) {
        if (selectedSection == "files" && scan != null && scan?.status != MediaScanStatus.QUEUED) loadFiles()
    }

    val scanning = scan?.status in activeScanStates
    val recognizing = metadata?.status in activeScanStates
    val resultTitle = if (scan?.status == MediaScanStatus.COMPLETED && !recognizing) "扫描结果" else "扫描进度"
    val anyLoading = busy || changing || resultLoading || fileLoading || paging
    ScanHistoryPage(resultTitle, onBack, refresh = { refresh++ }, busy = anyLoading, embedded = embedded) {
        if (retrying) item(key = "reconnecting") {
            Text("正在重新获取扫描进度", style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        problem?.let { message ->
            item(key = "problem") { MediaProblemCard(MediaProblem("无法更新状态", message, "刷新"), { refresh++ }) }
        }
        scan?.let { entry ->
            item(key = "overview") {
                val colors = MaterialTheme.colorScheme
                val (statusText, statusColor) = when (metadata?.status) {
                    MediaScanStatus.QUEUED -> "资料待补齐" to colors.primary
                    MediaScanStatus.RUNNING -> "正在补齐资料" to colors.primary
                    else -> scanStatusBadge(entry.status)
                }
                val timeText = when {
                    entry.createdAt > 0 -> serverTime(entry.createdAt)
                    entry.updatedAt > 0 -> serverTime(entry.updatedAt)
                    else -> null
                }
                val durationText = mediaScanDurationLabel(entry)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surface,
                    border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.65f)),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    entry.sourceLabel?.takeIf(String::isNotBlank) ?: "媒体文件夹",
                                    style = PhoneMediaType.itemTitle.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    listOfNotNull(
                                        mediaScanModeLabel(entry.mode),
                                        "已处理 ${entry.processed} 项",
                                        durationText,
                                    ).joinToString(" · "),
                                    style = PhoneMediaType.badge,
                                    color = colors.onSurfaceVariant,
                                )
                                if (timeText != null) {
                                    Text(
                                        "时间：$timeText",
                                        style = PhoneMediaType.badge,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                            ScanStatusPill(statusText, statusColor)
                        }

                        if (entry.status == MediaScanStatus.FAILED) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = colors.errorContainer.copy(alpha = 0.55f),
                                border = BorderStroke(0.5.dp, colors.error.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    mediaScanFailureReason(entry),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    style = PhoneMediaType.secondary,
                                    color = colors.onErrorContainer,
                                )
                            }
                        }

                        metadata?.let { job ->
                            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.5f))
                            MediaScanResultSummaryCard(job)
                            if (job.status in activeScanStates || job.status in setOf(MediaScanStatus.FAILED, MediaScanStatus.CANCELED)) {
                                val cancel = job.status in activeScanStates
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    TextButton(
                                        onClick = {
                                            changing = true
                                            scope.launch {
                                                try {
                                                    when (repository.changeMetadataJob(libraryId, scanId, job.generation, cancel)) {
                                                        is MediaReadResult.Success -> refresh++
                                                        is MediaReadResult.Failure -> problem = "操作结果请以刷新后的状态为准。"
                                                    }
                                                } finally { changing = false }
                                            }
                                        },
                                        enabled = !changing && !busy,
                                    ) { Text(if (cancel) "取消补全" else "重试补全") }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            mediaDirectoryScanAction(entry.status)?.let { action ->
                                OutlinedButton(
                                    onClick = {
                                        changing = true
                                        scope.launch {
                                            val operation = repository.newOperation()
                                            try {
                                                val result = if (action == MediaDirectoryScanAction.CANCEL) {
                                                    repository.cancelScan(operation, libraryId, scanId, entry.generation)
                                                } else repository.retryScan(operation, libraryId, scanId, entry.generation)
                                                when (result) {
                                                    is MediaWriteResult.Success -> if (result.scope == repository.scope) {
                                                        repository.forgetResolvedOperation(operation)
                                                        refresh++
                                                    }
                                                    is MediaWriteResult.Failure -> if (result.scope == repository.scope) {
                                                        if (!result.error.mutationMayHaveCommitted) repository.forgetResolvedOperation(operation)
                                                        problem = if (result.error.mutationMayHaveCommitted) "操作结果请以刷新后的状态为准。"
                                                        else providerProblem(result.error)
                                                    }
                                                }
                                            } finally { changing = false }
                                        }
                                    },
                                    enabled = !changing && !busy,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (action == MediaDirectoryScanAction.CANCEL) "取消扫描" else "重试扫描")
                                }
                            }
                            if (entry.status == MediaScanStatus.COMPLETED) {
                                Button(
                                    onClick = onBrowse,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f),
                                ) { Text("浏览已收录影片") }
                            }
                            OutlinedButton(
                                onClick = onHistory,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text("历史记录") }
                        }
                    }
                }
            }
        }

        scan?.takeIf { scanning || recognizing }?.let { entry ->
            item(key = "live-progress") {
                val colors = MaterialTheme.colorScheme
                val phaseLabel = if (recognizing) "已入库的影片可浏览，识别结果会持续更新。" else when (entry.phase) {
                    MediaScanPhase.ENUMERATE -> "正在遍历目录与识别媒体文件…"
                    MediaScanPhase.RECONCILE -> "正在核对文件变更记录…"
                    MediaScanPhase.READY -> "正在写入索引并准备资料补全…"
                    MediaScanPhase.UNKNOWN -> "正在执行扫描任务…"
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surface,
                    border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.65f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("实时进度", style = PhoneMediaType.itemTitle.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
                            Text(
                                if (recognizing) "待处理 ${metadata?.pending ?: 0} 项" else "已处理 ${entry.processed} 项",
                                style = PhoneMediaType.badge.copy(fontFeatureSettings = "tnum"),
                                color = colors.primary,
                            )
                        }
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)))
                        Text(phaseLabel, style = PhoneMediaType.secondary, color = colors.onSurfaceVariant)
                    }
                }
            }
        }

        if (scan != null && scan?.status != MediaScanStatus.QUEUED) {
            item(key = "section-tabs") {
                val tabs = buildList {
                    if (metadata != null) add("results" to "识别结果")
                    add("files" to "文件变化")
                    if (metadata != null) add("review" to if (reviewCount > 0) "待确认 ($reviewCount)" else "待确认")
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    tabs.forEach { (id, label) ->
                        MediaSettingsChip(label, selectedSection == id, enabled = true) { activeSection = id }
                    }
                }
            }

            when (selectedSection) {
                "results" -> if (metadata != null) {
                    item(key = "result-filters") {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("all" to "全部", "matched" to "已匹配", "review" to "待确认", "skipped" to "已跳过", "failed" to "失败").forEach { (value, label) ->
                                FilterChip(resultFilter == value, onClick = { resultFilter = value }, label = { Text(label) })
                            }
                        }
                    }
                    resultProblem?.let { error ->
                        item(key = "result-problem") { MediaProblemCard(MediaProblem("无法读取本次条目", error, "重试"), { scope.launch { loadResults() } }) }
                    }
                    if (resultItems.isEmpty() && !resultLoading && resultProblem == null) {
                        item(key = "result-empty") {
                            Text("该分类暂无条目", style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
                        }
                    }
                    items(resultItems, key = { it.ref.itemId }) { result ->
                        val reviewable = result.outcome in setOf("needs_review", "no_match")
                        ScanResultRowCard(
                            title = result.title.ifBlank { "未命名影片" },
                            subtitle = scanResultReason(result.reason, result.outcome),
                            badge = scanOutcomeLabel(result.outcome),
                            badgeColor = scanOutcomeColor(result.outcome),
                            clickable = reviewable,
                            onClick = { if (reviewable) onReviewItem(result.ref) },
                        )
                    }
                    if (resultNext != null) item(key = "result-more") {
                        TextButton(onClick = { val cursor = resultNext; scope.launch { loadResults(cursor) } }, enabled = !resultLoading, modifier = Modifier.fillMaxWidth()) {
                            Text("加载更多")
                        }
                    }
                }

                "files" -> {
                    item(key = "file-filters") {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("all" to "全部", "added" to "新增", "changed" to "有变化", "unchanged" to "未变化").forEach { (value, label) ->
                                val count = if (value == "all") fileCounts.values.sum() else fileCounts[value] ?: 0
                                FilterChip(fileFilter == value, onClick = { fileFilter = value }, label = { Text("$label $count") })
                            }
                        }
                    }
                    fileProblem?.let { error ->
                        item(key = "file-problem") { MediaProblemCard(MediaProblem("无法读取目录文件", error, "重试"), { scope.launch { loadFiles() } }) }
                    }
                    if (fileItems.isEmpty() && !fileLoading && fileProblem == null && !scanning) {
                        item(key = "file-empty") {
                            Text("该分类暂无文件", style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
                        }
                    }
                    items(fileItems, key = { "file-" + it.sourceFileId }) { result ->
                        val (label, tint) = when (result.outcome) {
                            "added" -> "新增" to Color(0xFF1F9D55)
                            "changed" -> "变化" to MaterialTheme.colorScheme.primary
                            else -> "未变" to MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        ScanResultRowCard(
                            title = result.title.ifBlank { "未命名媒体文件" },
                            subtitle = when (result.outcome) {
                                "added" -> "本次新发现的媒体文件"
                                "changed" -> "文件大小或修改时间已更新"
                                else -> "文件内容未变化，已复用已有索引"
                            },
                            badge = label,
                            badgeColor = tint,
                            clickable = false,
                            onClick = {},
                        )
                    }
                    if (fileNext != null) item(key = "file-more") {
                        TextButton(onClick = { val cursor = fileNext; scope.launch { loadFiles(cursor) } }, enabled = !fileLoading, modifier = Modifier.fillMaxWidth()) {
                            Text("加载更多文件")
                        }
                    }
                }

                "review" -> {
                    reviewProblem?.let { error ->
                        item(key = "review-problem") { MediaProblemCard(MediaProblem("无法读取待确认条目", error, "重试"), { scope.launch { loadReview() } }) }
                    }
                    if (items.isEmpty() && !paging && reviewProblem == null) {
                        item(key = "review-empty") {
                            Text("没有待确认的影片", style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
                        }
                    }
                    items(items, key = { "review-" + it.ref.itemId }) { item ->
                        ScanResultRowCard(
                            title = item.title.ifBlank { "待确认影片" },
                            subtitle = reviewReason(item.reason),
                            badge = "去匹配",
                            badgeColor = Color(0xFFD97706),
                            clickable = true,
                            onClick = { onReviewItem(item.ref) },
                        )
                    }
                    if (next != null) item(key = "review-more") {
                        TextButton(onClick = { val cursor = next; scope.launch { loadReview(cursor) } }, enabled = !paging, modifier = Modifier.fillMaxWidth()) {
                            Text("加载更多")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScanResultRowCard(
    title: String,
    subtitle: String,
    badge: String,
    badgeColor: Color,
    clickable: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = clickable,
        shape = RoundedCornerShape(12.dp),
        color = colors.surface,
        border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilewayIcon(R.drawable.ic_video, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = PhoneMediaType.itemTitle, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = PhoneMediaType.badge, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            ScanStatusPill(badge, badgeColor)
        }
    }
}

@Composable
private fun scanOutcomeColor(outcome: String): Color {
    val colors = MaterialTheme.colorScheme
    return when (outcome) {
        "matched" -> Color(0xFF1F9D55)
        "needs_review", "no_match" -> Color(0xFFD97706)
        "failed" -> colors.error
        else -> colors.onSurfaceVariant
    }
}

@Composable
private fun ScanHistoryPage(
    title: String,
    onBack: () -> Unit,
    refresh: () -> Unit,
    busy: Boolean,
    embedded: Boolean = false,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    if (!embedded) BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (!embedded) {
            FilewayTopAppBar(title, leadingIcon = R.drawable.ic_arrow_back, leadingDescription = "返回", onLeadingClick = onBack, actions = {
                TextButton(onClick = refresh, enabled = !busy) { Text("刷新") }
            })
        }
        Box(Modifier.fillMaxWidth().height(2.dp)) {
            if (busy) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                )
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = if (embedded) 760.dp else 640.dp).fillMaxWidth(),
                contentPadding = PaddingValues(if (embedded) 24.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

internal data class MediaScanResultSummary(
    val total: Long, val completed: Long, val matched: Long, val review: Long,
    val skipped: Long, val failed: Long, val pending: Long,
)

internal fun mediaScanResultSummary(job: MediaMetadataJob): MediaScanResultSummary {
    val total = job.matched + job.review + job.skipped + job.failed + job.pending
    return MediaScanResultSummary(total, total - job.pending, job.matched, job.review, job.skipped, job.failed, job.pending)
}

@Composable
private fun MediaScanResultSummaryCard(job: MediaMetadataJob) {
    val summary = mediaScanResultSummary(job)
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(metadataStatus(job), style = PhoneMediaType.action.copy(fontWeight = FontWeight.SemiBold), color = colors.onSurface)
                Text("资料补全进度 · ${summary.completed} / ${summary.total} 项", style = PhoneMediaType.badge, color = colors.onSurfaceVariant)
            }
            if (summary.pending > 0) Text("待处理 ${summary.pending}", style = PhoneMediaType.badge.copy(fontWeight = FontWeight.SemiBold), color = colors.primary)
        }
        if (summary.total > 0) LinearProgressIndicator(
            progress = { (summary.completed.toFloat() / summary.total.toFloat()).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ScanResultStat("已匹配", summary.matched, Color(0xFF1F9D55), Modifier.weight(1f))
            ScanResultStat("待确认", summary.review, Color(0xFFD97706), Modifier.weight(1f))
            ScanResultStat("已跳过", summary.skipped, colors.onSurfaceVariant, Modifier.weight(1f))
            ScanResultStat("失败", summary.failed, colors.error, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ScanResultStat(label: String, value: Long, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = color.copy(alpha = 0.08f),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(value.toString(), style = PhoneMediaType.sectionTitle.copy(fontWeight = FontWeight.SemiBold), color = color)
            Text(label, style = PhoneMediaType.badge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

internal fun mediaScanModeLabel(mode: MediaScanMode): String = when (mode) {
    MediaScanMode.INCREMENTAL -> "增量扫描"
    MediaScanMode.FULL_FILL -> "全量补齐"
    MediaScanMode.FULL_COVER -> "全量覆盖"
}

internal fun mediaScanModeDescription(mode: MediaScanMode): String = when (mode) {
    MediaScanMode.INCREMENTAL -> "复用未变化视频的技术信息，只处理新增或变化内容；不会移除已消失的条目。"
    MediaScanMode.FULL_FILL -> "遍历全部目录补齐新增和变化内容；不会移除已消失的条目。"
    MediaScanMode.FULL_COVER -> "遍历全部目录更新内容，并将确认已消失的条目标记为缺失。"
}

internal enum class MediaDirectoryScanAction { CANCEL, RETRY }

internal fun mediaDirectoryScanAction(status: MediaScanStatus): MediaDirectoryScanAction? = when (status) {
    MediaScanStatus.QUEUED, MediaScanStatus.RUNNING -> MediaDirectoryScanAction.CANCEL
    MediaScanStatus.FAILED, MediaScanStatus.CANCELED, MediaScanStatus.INTERRUPTED -> MediaDirectoryScanAction.RETRY
    else -> null
}

private val activeScanStates = setOf(MediaScanStatus.QUEUED, MediaScanStatus.RUNNING, MediaScanStatus.INTERRUPTED)
internal fun mediaScanHistoryActionLabel(status: MediaScanStatus): String =
    if (status == MediaScanStatus.COMPLETED) "查看结果" else "查看进度"

internal fun mediaScanHistorySubtitle(scan: MediaScan): String = buildList {
    add(directoryStatus(scan.status))
    add(mediaScanModeLabel(scan.mode))
    add("已处理 ${scan.processed} 项")
    mediaScanDurationLabel(scan)?.let(::add)
    if (scan.updatedAt > 0) add(serverTime(scan.updatedAt))
}.joinToString(" · ")

internal fun mediaScanDurationLabel(scan: MediaScan): String? {
    if (scan.status !in setOf(MediaScanStatus.COMPLETED, MediaScanStatus.FAILED, MediaScanStatus.CANCELED) ||
        scan.createdAt <= 0 || scan.updatedAt < scan.createdAt) return null
    val seconds = (scan.updatedAt - scan.createdAt + 500) / 1000
    return if (seconds < 60) "耗时 $seconds 秒" else "耗时 ${seconds / 60} 分 ${seconds % 60} 秒"
}

private fun mediaScanFailureReason(scan: MediaScan): String {
    val phaseLabel = when (scan.phase) {
        MediaScanPhase.ENUMERATE -> "目录遍历阶段"
        MediaScanPhase.RECONCILE -> "文件核对阶段"
        MediaScanPhase.READY -> "收尾阶段"
        MediaScanPhase.UNKNOWN -> "扫描阶段"
    }
    val detail = when (scan.errorCode?.trim().orEmpty()) {
        "scan_failed" -> "目录文件在核对期间发生变化或无法读取，建议重试扫描"
        "source_unavailable", "rebind_required" -> "媒体目录暂不可访问或需要重新确认绑定"
        "rules_unavailable" -> "服务端扫描规则版本不匹配，请刷新后重试"
        "" -> "任务异常中断，请点击重试"
        else -> "错误码：${scan.errorCode}"
    }
    return "失败原因（$phaseLabel）：$detail"
}

private fun directoryStatus(status: MediaScanStatus) = when (status) {
    MediaScanStatus.QUEUED -> "扫描排队中"
    MediaScanStatus.RUNNING -> "正在扫描"
    MediaScanStatus.COMPLETED -> "扫描完成"
    MediaScanStatus.FAILED -> "扫描失败"
    MediaScanStatus.CANCELED -> "扫描已取消"
    MediaScanStatus.INTERRUPTED -> "等待恢复扫描"
    MediaScanStatus.UNKNOWN -> "扫描状态未知"
}
private fun metadataStatus(job: MediaMetadataJob) = when (job.status) {
    MediaScanStatus.QUEUED -> if (job.failureCode == "rate_limited") "TMDB 限流，等待重试" else "等待补全"
    MediaScanStatus.RUNNING -> "正在补全资料"
    MediaScanStatus.COMPLETED -> "补全处理完毕"
    MediaScanStatus.FAILED -> when (job.failureCode) {
        "configuration_changed", "provider_unauthorized" -> "请检查 TMDB 连接后重试"
        "source_changed" -> "媒体来源已变化"
        else -> "补全暂时失败"
    }
    MediaScanStatus.CANCELED -> "补全已取消"
    MediaScanStatus.INTERRUPTED -> "等待恢复补全"
    MediaScanStatus.UNKNOWN -> "补全状态未知"
}
private fun scanOutcomeLabel(outcome: String) = when (outcome) {
    "matched" -> "已匹配"
    "needs_review", "no_match" -> "待确认"
    "already_matched", "source_changed", "skipped" -> "已跳过"
    "failed" -> "失败"
    "pending" -> "待处理"
    else -> "已处理"
}

private fun scanResultReason(reason: String, outcome: String) = when (reason) {
    "typed_identifier_required" -> "需要按片名确认作品"
    "identifier_conflict", "entity_type_conflict", "year_conflict", "ambiguous_evidence" -> "识别依据有冲突"
    "identifier_not_found" -> "TMDB 未找到此编号"
    "movie_below_minimum_duration" -> "低于电影最小时长"
    "series_below_minimum_duration" -> "低于剧集最小时长"
    "already_matched" -> "已有匹配结果"
    "source_changed" -> "媒体来源已变化"
    "" -> if (outcome == "matched") "已完成匹配" else "无额外说明"
    else -> if (outcome == "failed") "处理失败，可重试" else "已按扫描规则处理"
}

private fun reviewReason(reason: String) = when (reason) {
    "typed_identifier_required" -> "需要按片名确认作品"
    "identifier_conflict", "entity_type_conflict", "year_conflict", "ambiguous_evidence" -> "识别依据有冲突"
    "identifier_not_found" -> "TMDB 未找到此编号"
    else -> "请检查影片信息"
}
