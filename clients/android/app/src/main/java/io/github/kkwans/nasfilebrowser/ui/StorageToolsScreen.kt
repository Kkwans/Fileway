package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayRadius
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard
import io.github.kkwans.nasfilebrowser.ui.designsystem.filewaySelectionColors
import org.json.JSONArray
import org.json.JSONObject

private fun jsonRows(value: JSONObject, key: String): List<JSONObject> = value.optJSONArray(key)?.let { rows -> (0 until rows.length()).map { rows.getJSONObject(it) } }.orEmpty()
private fun cleanable(report: JSONObject, group: JSONObject): Boolean {
    val files = jsonRows(group, "files")
    return files.all { favoritePathIdentity(it.optString("path"), null, null).openable } &&
        duplicateGroupCanBeCleaned(report.optInt("schemaVersion"), group.optInt("totalFiles"), group.optString("keepReason"), files.map {
            val identity = it.optJSONObject("identity")
            identity?.let { value -> value.optLong("links") to value.optLong("mode").toInt() }
        })
}

@Composable internal fun StorageToolsScreen(model: ClientModel, client: ClientState) {
    val state by model.storageTools.state.collectAsStateWithLifecycle()
    val recordedKeepers = remember(state.cleanupResult) {
        state.cleanupResult?.let { DuplicateCleanupPresentation.from(it) }?.groups?.associate { it.sha256 to it.keepPath }.orEmpty()
    }
    var scan by remember(state.scope) { mutableStateOf(false) }
    var keepers by remember(state.scope, state.reportId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var selecting by remember(state.scope, state.reportId) { mutableStateOf<JSONObject?>(null) }
    var confirmCleanup by remember(state.scope, state.reportId) { mutableStateOf(false) }
    var visibleGroups by remember(state.reportId) { mutableIntStateOf(20) }
    var selectedStorageItem by remember(state.scope, state.reportId) { mutableStateOf<Pair<Boolean, JSONObject>?>(null) }
    var selectedDuplicateHash by remember(state.scope, state.reportId) { mutableStateOf<String?>(null) }
    val enabled = !state.loading && !state.changing && !client.busy
    val windowLayout = LocalFilewayWindowLayout.current
    val useDual = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig.current.useWorkspaceDualPane(windowLayout)
    LaunchedEffect(state.scope) { model.storageTools.refresh() }
    BackHandler(state.reportId != null && LocalFilewayPageActive.current) { model.storageTools.closeReport() }
    LibraryScaffold(model, LibrarySection.TOOLS,
        title = if (!useDual && state.reportId != null) (if (state.tool == "storage") "存储分析报告" else "重复文件报告") else null,
        back = if (!useDual && state.reportId != null) ({ model.storageTools.closeReport() }) else null,
        tabs = useDual || state.reportId == null, actions = {
        if (state.reportId != null) FilewayIconButton({ state.reportId?.let { model.storageTools.openReport(it) } }, enabled = !state.reportLoading && !state.changing) {
            FilewayIcon(R.drawable.ic_refresh, "刷新报告", Modifier.size(24.dp))
        }
        if (useDual || state.reportId == null) FilewayIconButton({ scan = true }, enabled = enabled && state.permissions.download) { FilewayIcon(R.drawable.ic_add, "新建扫描", Modifier.size(24.dp)) }
    }) {
        @Composable fun ToolsOverviewList(modifier: Modifier) {
            Column(modifier) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(state.tool == "storage", { model.storageTools.tool("storage") }, { Text("存储占用") }, enabled = enabled, colors = libraryChipColors())
                    FilterChip(state.tool == "duplicates", { model.storageTools.tool("duplicates") }, { Text("重复文件") }, enabled = enabled, colors = libraryChipColors())
                }
                LibraryMessage(state.error, state.notice, state.loading || state.changing) { model.storageTools.refresh() }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 320.dp),
                    modifier = Modifier.weight(1f).semantics { contentDescription = "存储工具内容" },
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("选择扫描范围，查看空间占用或内容相同的文件。扫描由当前服务器执行。", Modifier.padding(4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (state.volumes.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Text("磁盘概览", style = MaterialTheme.typography.titleMedium) }
                    gridItems(state.volumes, key = { "volume/" + it.getString("path") }) { volume ->
                        val total = volume.optLong("totalSpace")
                        val used = volume.optLong("usedSpace")
                        val free = volume.optLong("freeSpace", (total - used).coerceAtLeast(0))
                        FilewaySettingsCard(Modifier.fillMaxWidth().heightIn(min = 172.dp)) {
                            Column(
                                Modifier.fillMaxSize().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Box(
                                        Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.11f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        FilewayIcon(R.drawable.ic_storage, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                    }
                                    Text(
                                        volume.optString("name"),
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (total > 0) {
                                    LinearProgressIndicator(
                                        progress = { (used.toDouble() / total).coerceIn(0.0, 1.0).toFloat() },
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                                        gapSize = 0.dp,
                                        drawStopIndicator = {},
                                    )
                                } else {
                                    Spacer(Modifier.height(5.dp))
                                }
                                Text(
                                    "已用 ${readableSize(used)}" + if (total > 0) " / ${readableSize(total)}\n可用 ${readableSize(free)}" else "\n总容量未知",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    minLines = 2,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.weight(1f))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilewayOutlinedButton({ model.openRemotePath(volume.getString("path")) }, Modifier.weight(1f), enabled = !client.busy) {
                                        Text("打开存储卷", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    FilewayButton({ scan = true }, Modifier.weight(1f), enabled = enabled && state.permissions.download) {
                                        Text("扫描范围", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    state.volumeError?.let { item(span = { GridItemSpan(maxLineSpan) }) { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                    item(span = { GridItemSpan(maxLineSpan) }) { Text("最近分析", style = MaterialTheme.typography.titleMedium) }
                    if (state.recent.isEmpty() && !state.loading) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("还没有分析记录。从当前目录开始一次扫描。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    gridItems(state.recent, key = { "scan/" + it.getString("id") }) { row ->
                        val rowId = row.getString("id")
                        val statusText = when (row.optString("status")) {
                            "completed" -> "已完成"
                            "failed" -> "失败"
                            "canceled" -> "已取消"
                            "interrupted" -> "已中断"
                            "running" -> "进行中"
                            else -> "排队中"
                        }
                        val statusColor = when (row.optString("status")) {
                            "completed" -> MaterialTheme.colorScheme.primary
                            "failed" -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val scopes = row.optJSONArray("scopes")
                        val scopeTitle = scopes?.let { (0 until it.length()).joinToString(" · ") { i -> libraryBasename(it.getString(i)) } }.orEmpty().ifBlank { "全盘扫描" }
                        val scopePath = scopes?.let { (0 until it.length()).joinToString(" · ") { i -> it.getString(i) } }.orEmpty()
                        FilewaySettingsCard(Modifier.fillMaxWidth().heightIn(min = 180.dp)) {
                            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        scopeTitle,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleSmall,
                                        minLines = 1,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Surface(shape = CircleShape, color = statusColor.copy(alpha = 0.12f)) {
                                        Text(
                                            statusText,
                                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = statusColor,
                                        )
                                    }
                                }
                                Text(
                                    scopePath.ifBlank { "服务器目录" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    minLines = 1,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    serverTime(row.optLong("createdAt")),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.weight(1f))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilewayOutlinedButton({ model.showServerTask(rowId) }, Modifier.weight(1f)) {
                                        Text("任务详情", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    FilewayButton({ model.storageTools.openReport(rowId, row.getString("tool")) }, Modifier.weight(1f)) {
                                        Text(if (row.optBoolean("resultReady")) "查看报告" else "查看进度", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    if (state.nextCursor.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { FilewayOutlinedButton({ model.storageTools.refresh(more = true) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("加载更多分析记录") } }
                }
            }
        }
        @Composable fun ToolsReportList(modifier: Modifier) {
            LazyColumn(modifier.semantics { contentDescription = "存储工具报告内容" }, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (useDual && state.reportId != null) {
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (state.tool == "storage") "存储分析报告" else "重复文件报告", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                            FilewayIconButton({ model.storageTools.closeReport() }) { FilewayIcon(R.drawable.ic_close, "关闭报告") }
                        }
                    }
                }
                if (state.reportLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                state.reportError?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                state.task?.takeIf { state.report == null }?.let { task -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${task.title} · ${task.statusLabel}", style = MaterialTheme.typography.titleMedium)
                        if (task.active) TaskProgress(task)
                        else Text("完成时间 · ${serverTime(task.finishedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FilewayOutlinedButton({ model.showServerTask(task.id) }) { Text("查看分析任务") }
                    }
                } }
                state.report?.let { report ->
                    item { AnalysisSummary(report, state.tool, state.task) { state.reportId?.let(model::showServerTask) } }
                    if (state.cleanup != null) item { Text("此报告保留清理前的分析结果，清理结果见下方。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (report.optBoolean("truncated")) item { Text("结果达到服务端上限，报告未包含所有条目。", color = MaterialTheme.colorScheme.error) }
                    if (report.optInt("skippedCount") > 0) item { Text("${report.optInt("skippedCount")} 项跳过或无法读取。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (state.tool == "storage") {
                        item { Text("最大的文件夹", style = MaterialTheme.typography.titleMedium) }
                        items(jsonRows(report, "largestDirectories"), key = { "dir/" + it.getString("path") }) { value -> AnalysisPathRow(value.getString("path"), value.optLong("bytes"), "${value.optLong("files")} 个文件", model, directory = true, enabled = !client.busy, maximum = jsonRows(report, "largestDirectories").maxOfOrNull { it.optLong("bytes") } ?: 0) }
                        item { Text("最大的文件", style = MaterialTheme.typography.titleMedium) }
                        items(jsonRows(report, "largestFiles"), key = { "file/" + it.getString("path") }) { value -> AnalysisPathRow(value.getString("path"), value.optLong("size"), serverTime(value.optLong("modified")), model, enabled = !client.busy, maximum = jsonRows(report, "largestFiles").maxOfOrNull { it.optLong("size") } ?: 0) }
                        if (jsonRows(report, "largestFiles").isEmpty() && jsonRows(report, "largestDirectories").isEmpty()) item { Text("这个范围没有可列出的文件。", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    } else {
                        val groups = jsonRows(report, "groups")
                        items(groups.take(visibleGroups), key = { it.getString("sha256") }) { group ->
                            val hash = group.getString("sha256"); val keep = keepers[hash]
                            val recordedKeep = recordedKeepers[hash]
                            val displayedKeep = keep ?: recordedKeep
                            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val members = jsonRows(group, "files")
                                    Text(members.firstOrNull()?.optString("path")?.let(::libraryBasename) ?: "重复文件组", style = MaterialTheme.typography.titleSmall)
                                    Text("${group.optInt("totalFiles")} 份 · 每份 ${readableSize(group.optLong("size"))} · 可回收 ${readableSize(group.optLong("reclaimableBytes"))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    members.take(3).forEach { file -> Text(libraryLocation(file.getString("path")), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                    if (members.size > 3) Text("另 ${members.size - 3} 项 · 点下方查看全部", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (displayedKeep != null) Text("保留：${libraryBasename(displayedKeep)}\n${libraryLocation(displayedKeep)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                    else Text("尚未选择保留文件", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (!cleanable(report, group)) Text("这组缺少完整、安全的文件身份信息，可查看但不能清理。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    FilewayOutlinedButton({ selecting = group }, Modifier.fillMaxWidth(), enabled = !state.changing) { Text(if (state.cleanup != null) "查看组内文件" else if (keep == null) "选择保留文件" else "修改保留文件") }
                                }
                            }
                        }
                        if (visibleGroups < groups.size) item { FilewayOutlinedButton({ visibleGroups += 20 }, Modifier.fillMaxWidth()) { Text("显示更多重复组") } }
                        if (keepers.isNotEmpty() && state.cleanup == null && state.permissions.delete && state.task?.userId == state.userId) item { FilewayButton({ confirmCleanup = true }, Modifier.fillMaxWidth(), enabled = enabled && state.cleanupLookupKnown && !state.cleanupLoading) { Text("清理已选择的 ${keepers.size} 组") } }
                    }
                }
                state.cleanup?.let { task -> item {
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("清理记录", style = MaterialTheme.typography.titleSmall)
                                    Text("${task.statusLabel} · ${serverTime(if (task.finishedAt > 0) task.finishedAt else task.createdAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                FilewayIconButton({ model.showServerTask(task.id) }) { FilewayIcon(R.drawable.ic_info, "查看清理任务", Modifier.size(24.dp)) }
                            }
                            if (task.active) TaskProgress(task)
                        }
                    }
                } }
                state.cleanupError?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
                state.cleanupResult?.let { raw ->
                    val result = DuplicateCleanupPresentation.from(raw)
                    if (result == null) item { Text("清理结果无法确认，请刷新报告核对。", color = MaterialTheme.colorScheme.error) }
                    else {
                        item { val count = result.counts; Text("已移入回收站 ${count.success} · 跳过 ${count.skipped} · 失败 ${count.failed} · 待确认 ${count.unknown}", style = MaterialTheme.typography.bodyMedium) }
                        items(result.groups.sortedBy { if (it.counts.failed > 0) 0 else if (it.counts.unknown > 0) 1 else 2 }, key = { "cleanup/" + it.sha256 }) { group ->
                            Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SelectionContainer { Text("保留：${group.keepPath}", style = MaterialTheme.typography.bodyMedium) }
                                    group.filesForDisplay.forEach { file ->
                                        Text(libraryBasename(file.path) + " · " + when (file.outcome) {
                                            DuplicateCleanupOutcome.SUCCESS -> "已移入回收站"; DuplicateCleanupOutcome.SKIPPED -> "已跳过"
                                            DuplicateCleanupOutcome.FAILED -> "失败"; DuplicateCleanupOutcome.UNKNOWN -> "结果待确认"
                                        }, style = MaterialTheme.typography.bodySmall, color = if (file.outcome == DuplicateCleanupOutcome.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                                        SelectionContainer { Text(file.path + file.reason?.let { "\n$it" }.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (useDual && state.reportId != null) {
            val splitState = rememberFilewaySplitWorkspaceState(
                sceneKey = "library_tools",
                spec = SplitPaneSpec(defaultRatio = 0.38f, minLeftDp = 280f, minRightDp = 380f),
            )
            val report = state.report
            val dirs = remember(report) { report?.let { jsonRows(it, "largestDirectories") }.orEmpty() }
            val files = remember(report) { report?.let { jsonRows(it, "largestFiles") }.orEmpty() }
            val groups = remember(report) { report?.let { jsonRows(it, "groups") }.orEmpty() }
            LaunchedEffect(state.reportId, state.tool, dirs, files, groups) {
                if (state.tool == "storage") {
                    if (selectedStorageItem == null) {
                        dirs.firstOrNull()?.let { selectedStorageItem = true to it }
                            ?: files.firstOrNull()?.let { selectedStorageItem = false to it }
                    }
                } else {
                    if (selectedDuplicateHash == null || groups.none { it.optString("sha256") == selectedDuplicateHash }) {
                        selectedDuplicateHash = groups.firstOrNull()?.optString("sha256")
                    }
                }
            }
            FilewaySplitWorkspace(
                state = splitState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                listPane = {
                    LazyColumn(
                        Modifier.fillMaxSize().semantics { contentDescription = "存储工具报告内容" },
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilewayIconButton({ model.storageTools.closeReport() }) {
                                    FilewayIcon(R.drawable.ic_arrow_back, "返回存储工具概览")
                                }
                                Text(
                                    if (state.tool == "storage") "存储分析报告" else "重复文件报告",
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (state.reportLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        state.reportError?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                        state.task?.takeIf { state.report == null }?.let { task ->
                            item {
                                FilewaySettingsCard(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("${task.title} · ${task.statusLabel}", style = MaterialTheme.typography.titleMedium)
                                        if (task.active) TaskProgress(task)
                                        else Text("完成时间 · ${serverTime(task.finishedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        FilewayOutlinedButton({ model.showServerTask(task.id) }) { Text("查看分析任务") }
                                    }
                                }
                            }
                        }
                        if (report != null) {
                            item { AnalysisSummary(report, state.tool, state.task) { state.reportId?.let(model::showServerTask) } }
                            if (state.tool == "storage") {
                                if (dirs.isNotEmpty()) {
                                    item { Text("最大的文件夹", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    val maxDir = dirs.maxOfOrNull { it.optLong("bytes") } ?: 0
                                    items(dirs, key = { "dir/" + it.getString("path") }) { value ->
                                        val path = value.getString("path")
                                        val active = selectedStorageItem?.first == true && selectedStorageItem?.second?.optString("path") == path
                                        val rowColors = filewaySelectionColors(selected = false, focused = active)
                                        Surface(
                                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(FilewayRadius.medium)).selectable(selected = active, role = Role.Tab) {
                                                selectedStorageItem = true to value
                                            },
                                            shape = RoundedCornerShape(FilewayRadius.medium),
                                            color = rowColors.containerColor,
                                            border = rowColors.border,
                                        ) {
                                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text(libraryBasename(path), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("${readableSize(value.optLong("bytes"))} · ${value.optLong("files")} 个文件", style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                if (maxDir > 0) LinearProgressIndicator(progress = { (value.optLong("bytes").toDouble() / maxDir).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(3.dp), gapSize = 0.dp, drawStopIndicator = {})
                                            }
                                        }
                                    }
                                }
                                if (files.isNotEmpty()) {
                                    item { Text("最大的文件", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    val maxFile = files.maxOfOrNull { it.optLong("size") } ?: 0
                                    items(files, key = { "file/" + it.getString("path") }) { value ->
                                        val path = value.getString("path")
                                        val active = selectedStorageItem?.first == false && selectedStorageItem?.second?.optString("path") == path
                                        val rowColors = filewaySelectionColors(selected = false, focused = active)
                                        Surface(
                                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(FilewayRadius.medium)).selectable(selected = active, role = Role.Tab) {
                                                selectedStorageItem = false to value
                                            },
                                            shape = RoundedCornerShape(FilewayRadius.medium),
                                            color = rowColors.containerColor,
                                            border = rowColors.border,
                                        ) {
                                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text(libraryBasename(path), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("${readableSize(value.optLong("size"))} · ${serverTime(value.optLong("modified"))}", style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                if (maxFile > 0) LinearProgressIndicator(progress = { (value.optLong("size").toDouble() / maxFile).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(3.dp), gapSize = 0.dp, drawStopIndicator = {})
                                            }
                                        }
                                    }
                                }
                            } else {
                                items(groups.take(visibleGroups), key = { it.getString("sha256") }) { group ->
                                    val hash = group.getString("sha256")
                                    val keep = keepers[hash] ?: recordedKeepers[hash]
                                    val active = selectedDuplicateHash == hash
                                    val rowColors = filewaySelectionColors(selected = false, focused = active)
                                    val members = jsonRows(group, "files")
                                    Surface(
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(FilewayRadius.medium)).selectable(selected = active, role = Role.Tab) {
                                            selectedDuplicateHash = hash
                                        },
                                        shape = RoundedCornerShape(FilewayRadius.medium),
                                        color = rowColors.containerColor,
                                        border = rowColors.border,
                                    ) {
                                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Text(members.firstOrNull()?.optString("path")?.let(::libraryBasename) ?: "重复文件组", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                if (keep != null) {
                                                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) {
                                                        Text("已选保留", Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                                    }
                                                }
                                            }
                                            Text("${group.optInt("totalFiles")} 份 · 可回收 ${readableSize(group.optLong("reclaimableBytes"))}", style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                if (visibleGroups < groups.size) item {
                                    FilewayOutlinedButton({ visibleGroups += 20 }, Modifier.fillMaxWidth()) { Text("显示更多重复组") }
                                }
                            }
                        }
                    }
                },
                detailPane = {
                    LazyColumn(
                        Modifier.fillMaxSize().padding(horizontal = 8.dp),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (report == null) {
                            item {
                                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                    Text("正在加载报告详情…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        } else if (state.tool == "storage") {
                            val selected = selectedStorageItem
                            if (selected != null) {
                                val isDir = selected.first
                                val obj = selected.second
                                val path = obj.getString("path")
                                val size = if (isDir) obj.optLong("bytes") else obj.optLong("size")
                                val safe = !client.busy && favoritePathIdentity(path, null, null).openable
                                item {
                                    FilewaySettingsCard(Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                Box(
                                                    Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    FilewayIcon(fileArtworkIcon(libraryBasename(path), isDir), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                                                }
                                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(libraryBasename(path), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                    Text(if (isDir) "文件夹 · ${obj.optLong("files")} 个文件" else "文件 · ${serverTime(obj.optLong("modified"))}", style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                            Text("占用空间：${readableSize(size)}", style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"))
                                            FileOperationLocation("完整路径", path, showBasename = false)
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                FilewayOutlinedButton({ model.openRemotePath(libraryParent(path)) }, Modifier.weight(1f), enabled = safe) {
                                                    Text("打开所在目录")
                                                }
                                                FilewayButton({ model.openRemotePath(path) }, Modifier.weight(1f), enabled = safe) {
                                                    Text(if (isDir) "进入目录" else "打开文件")
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                item {
                                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                        Text("点击左侧文件夹或文件即可查看占用详情与快捷操作。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        } else {
                            val activeGroup = groups.firstOrNull { it.optString("sha256") == selectedDuplicateHash }
                            if (activeGroup != null) {
                                val hash = activeGroup.getString("sha256")
                                val keep = keepers[hash]
                                val safe = cleanable(report, activeGroup)
                                val members = jsonRows(activeGroup, "files")
                                item {
                                    FilewaySettingsCard(Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Text(members.firstOrNull()?.optString("path")?.let(::libraryBasename) ?: "重复文件组", style = MaterialTheme.typography.titleMedium)
                                            Text("${activeGroup.optInt("totalFiles")} 份副本 · 每份 ${readableSize(activeGroup.optLong("size"))} · 可回收 ${readableSize(activeGroup.optLong("reclaimableBytes"))}", style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            activeGroup.optString("suggestedKeepPath").takeIf { it.isNotEmpty() }?.let {
                                                Text("服务端建议保留：$it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                            }
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                            members.forEach { file ->
                                                val path = file.getString("path")
                                                val isKept = (keep ?: recordedKeepers[hash]) == path
                                                val itemColors = filewaySelectionColors(selected = false, focused = isKept)
                                                Surface(
                                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(FilewayRadius.medium)).selectable(selected = isKept, enabled = safe && state.cleanup == null, role = Role.RadioButton) {
                                                        keepers = keepers + (hash to path)
                                                    },
                                                    shape = RoundedCornerShape(FilewayRadius.medium),
                                                    color = itemColors.containerColor,
                                                    border = itemColors.border,
                                                ) {
                                                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                        RadioButton(selected = isKept, onClick = null, enabled = safe && state.cleanup == null)
                                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                            Text(libraryBasename(path), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                            Text(path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                        }
                                                        FilewayOutlinedButton({ model.openRemotePath(path) }, enabled = !client.busy && favoritePathIdentity(path, null, null).openable) {
                                                            Text("打开")
                                                        }
                                                    }
                                                }
                                            }
                                            if (!safe) Text("这组缺少完整、安全的文件身份信息，可查看但不能清理。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                            if (keepers.containsKey(hash) && state.cleanup == null) {
                                                FilewayOutlinedButton({ keepers = keepers - hash }, Modifier.fillMaxWidth()) { Text("取消此组清理选择") }
                                            }
                                        }
                                    }
                                }
                            }
                            if (keepers.isNotEmpty() && state.cleanup == null && state.permissions.delete && state.task?.userId == state.userId) {
                                item {
                                    FilewaySettingsCard(Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text("一键清理待处理队列", style = MaterialTheme.typography.titleSmall)
                                            Text("已选择 ${keepers.size} 组保留文件，其余副本将移入回收站。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            FilewayButton({ confirmCleanup = true }, Modifier.fillMaxWidth(), enabled = enabled && state.cleanupLookupKnown && !state.cleanupLoading) {
                                                Text("一键清理已选择的 ${keepers.size} 组")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        state.cleanup?.let { task ->
                            item {
                                FilewaySettingsCard(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text("清理记录", style = MaterialTheme.typography.titleSmall)
                                                Text("${task.statusLabel} · ${serverTime(if (task.finishedAt > 0) task.finishedAt else task.createdAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            FilewayIconButton({ model.showServerTask(task.id) }) { FilewayIcon(R.drawable.ic_info, "查看清理任务", Modifier.size(24.dp)) }
                                        }
                                        if (task.active) TaskProgress(task)
                                    }
                                }
                            }
                        }
                        state.cleanupError?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
                        state.cleanupResult?.let { raw ->
                            val result = DuplicateCleanupPresentation.from(raw)
                            if (result == null) item { Text("清理结果无法确认，请刷新报告核对。", color = MaterialTheme.colorScheme.error) }
                            else {
                                item { val count = result.counts; Text("已移入回收站 ${count.success} · 跳过 ${count.skipped} · 失败 ${count.failed} · 待确认 ${count.unknown}", style = MaterialTheme.typography.bodyMedium) }
                                items(result.groups.sortedBy { if (it.counts.failed > 0) 0 else if (it.counts.unknown > 0) 1 else 2 }, key = { "cleanup/" + it.sha256 }) { group ->
                                    FilewaySettingsCard(Modifier.fillMaxWidth()) {
                                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            SelectionContainer { Text("保留：${group.keepPath}", style = MaterialTheme.typography.bodyMedium) }
                                            group.filesForDisplay.forEach { file ->
                                                Text(libraryBasename(file.path) + " · " + when (file.outcome) {
                                                    DuplicateCleanupOutcome.SUCCESS -> "已移入回收站"; DuplicateCleanupOutcome.SKIPPED -> "已跳过"
                                                    DuplicateCleanupOutcome.FAILED -> "失败"; DuplicateCleanupOutcome.UNKNOWN -> "结果待确认"
                                                }, style = MaterialTheme.typography.bodySmall, color = if (file.outcome == DuplicateCleanupOutcome.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
            )
        } else {
            if (state.reportId == null) ToolsOverviewList(Modifier.weight(1f).fillMaxWidth())
            else {
                LibraryMessage(state.error, state.notice, state.loading || state.changing) { model.storageTools.refresh() }
                ToolsReportList(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
    if (scan) {
        var input by remember { mutableStateOf(client.path) }
        val targets = input.lines().filter { it.isNotBlank() }.distinct()
        FilewayAlertDialog(onDismissRequest = { scan = false }, title = { Text(if (state.tool == "storage") "分析存储占用" else "查找重复文件") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("选择有权访问的服务器路径。扫描只在你提交后开始。", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(input, { input = it }, label = { Text("扫描路径，每行一个") }, modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 3, shape = RoundedCornerShape(12.dp))
                FilewayOutlinedButton({ input = client.path }) { Text("使用当前目录") }
                if (targets.any { !it.startsWith('/') }) Text("请输入以 / 开始的服务器路径", color = MaterialTheme.colorScheme.error)
                if (targets.size > 32) Text("一次最多选择32个范围", color = MaterialTheme.colorScheme.error)
                if ("/" in targets) Text("根目录可能包含大量文件，扫描会占用服务器资源。", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { FilewayOutlinedButton({ model.storageTools.start(targets); scan = false }, enabled = targets.isNotEmpty() && targets.size <= 32 && targets.all { it.startsWith('/') } && enabled) { Text("提交扫描") } },
            dismissButton = { FilewayOutlinedButton({ scan = false }) { Text("取消") } })
    }
    selecting?.let { group ->
        val report = state.report ?: return@let
        var keep by remember(group) { mutableStateOf(keepers[group.getString("sha256")].orEmpty()) }
        val safe = cleanable(report, group)
        FilewayAlertDialog(onDismissRequest = { selecting = null }, title = { Text("选择要保留的文件") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                group.optString("suggestedKeepPath").takeIf { it.isNotEmpty() }?.let { Text("服务端建议：$it", style = MaterialTheme.typography.bodySmall) }
                jsonRows(group, "files").forEach { file ->
                    val path = file.getString("path")
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(path == keep, enabled = safe && state.cleanup == null, role = Role.RadioButton) { keep = path }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(path == keep, null, enabled = safe && state.cleanup == null)
                        Column(Modifier.weight(1f).padding(start = 8.dp)) { Text(libraryBasename(path)); Text(path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("${readableSize(file.optLong("size"))} · ${serverTime(file.optLong("modified"))}", style = MaterialTheme.typography.bodySmall) }
                    }
                    FilewayOutlinedButton({ model.openRemotePath(path) }, enabled = !client.busy && favoritePathIdentity(path, null, null).openable) { Text("打开文件") }
                }
                if (!safe) Text("报告被截断，或文件是链接/身份信息缺失。请重新扫描或手动查看文件。", color = MaterialTheme.colorScheme.error)
                if (keepers.containsKey(group.getString("sha256"))) FilewayOutlinedButton({ keepers = keepers - group.getString("sha256"); selecting = null }) { Text("取消此组清理") }
            }
        }, confirmButton = { FilewayOutlinedButton({ keepers = keepers + (group.getString("sha256") to keep); selecting = null }, enabled = safe && keep.isNotEmpty() && state.cleanup == null) { Text("保留此文件") } },
            dismissButton = { FilewayOutlinedButton({ selecting = null }) { Text("取消") } })
    }
    if (confirmCleanup) FilewayAlertDialog(onDismissRequest = { confirmCleanup = false }, title = { Text("将重复副本移入回收站？") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val groups = state.report?.let { jsonRows(it, "groups") }.orEmpty()
            val copies = groups.filter { it.optString("sha256") in keepers }.sumOf { (it.optInt("totalFiles") - 1).coerceAtLeast(0) }
            Text("${keepers.size} 个组 · $copies 份副本将移入回收站")
            keepers.values.forEach { path -> FileOperationLocation("保留文件", path) }
            Text("服务端会重新检查文件身份，逐项结果可在任务中心查看。", style = MaterialTheme.typography.bodySmall)
        } },
        confirmButton = { FilewayButton({ model.storageTools.cleanup(keepers.toMap()); confirmCleanup = false }, enabled = enabled && state.cleanupLookupKnown && !state.cleanupLoading) { Text("提交清理") } },
        dismissButton = { FilewayOutlinedButton({ confirmCleanup = false }) { Text("取消") } })
}

@Composable private fun AnalysisPathRow(path: String, size: Long, info: String, model: ClientModel, directory: Boolean = false, enabled: Boolean = true, maximum: Long = 0) {
    var inspecting by remember(path) { mutableStateOf(false) }
    val safe = enabled && favoritePathIdentity(path, null, null).openable
    Surface(Modifier.fillMaxWidth().combinedClickable(onClick = { inspecting = true },
        onDoubleClick = if (safe) ({ model.openRemotePath(path) }) else null),
        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilewayIcon(fileArtworkIcon(libraryBasename(path), directory), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(libraryBasename(path), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${readableSize(size)} · $info", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(libraryParent(path), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (maximum > 0) LinearProgressIndicator(progress = { (size.toDouble() / maximum).toFloat().coerceIn(0f,1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp), gapSize = 0.dp, drawStopIndicator = {})
            }
            FilewayIconButton({ inspecting = true }) { FilewayIcon(R.drawable.ic_more_actions, "文件操作", Modifier.size(24.dp)) }
        }
    }
    if (inspecting) FileDetailsDialog(ResourceRef(path, "", libraryBasename(path), directory, "", size), model = if (safe) model else null,
        openEnabled = safe, onOpen = if (safe) ({ inspecting = false; model.openRemotePath(path) }) else null,
        onLocation = if (safe) ({ inspecting = false; model.openRemotePath(libraryParent(path)) }) else null,
        onDismiss = { inspecting = false })
}

@Composable private fun AnalysisSummary(report: JSONObject, tool: String, task: ServerTask?, onTask: () -> Unit) {
    var expanded by remember(report) { mutableStateOf(false) }
    val scopes = report.optJSONArray("scopes")
    val paths = scopes?.let { (0 until it.length()).mapNotNull { i -> when(val value = it.opt(i)) {
        is String -> value; is JSONObject -> value.optString("path"); else -> null
    } }.joinToString("\n") }.orEmpty()
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("扫描概况", style = MaterialTheme.typography.titleMedium)
                    task?.let { Text("${it.statusLabel} · ${serverTime(if (it.finishedAt > 0) it.finishedAt else it.createdAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                FilewayIconButton(onTask, enabled = task != null) { FilewayIcon(R.drawable.ic_tasks, "查看分析任务", Modifier.size(24.dp)) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                AnalysisMetric("扫描文件", "${report.optLong("scannedFiles")} 个", Modifier.weight(1f))
                AnalysisMetric("扫描大小", readableSize(report.optLong("scannedBytes")), Modifier.weight(1f))
            }
            if (tool == "duplicates") Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                AnalysisMetric("重复文件组", "${report.optInt("duplicateGroups")} 组", Modifier.weight(1f))
                AnalysisMetric("可回收空间", readableSize(report.optLong("reclaimableBytes")), Modifier.weight(1f))
            }
            if (paths.isNotBlank()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha=.5f))
                Row(Modifier.fillMaxWidth().combinedClickable(onClick = { expanded = !expanded }), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilewayIcon(R.drawable.ic_folder, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("扫描范围", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SelectionContainer { Text(paths, style = MaterialTheme.typography.bodyMedium, maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis) }
                    }
                    FilewayIcon(R.drawable.ic_arrow_forward, if (expanded) "收起范围" else "展开范围", Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable private fun AnalysisMetric(label: String, value: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}
