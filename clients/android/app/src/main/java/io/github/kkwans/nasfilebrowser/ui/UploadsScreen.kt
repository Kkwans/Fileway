package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewaySplitWorkspace
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.SplitPaneSpec
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewaySplitWorkspaceState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayCenteredEmptyStage
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard
import io.github.kkwans.nasfilebrowser.upload.UploadRecord

@Composable internal fun UploadsScreen(model: ClientModel, reselectSource: (UploadRecord, Boolean) -> Unit) {
    val state by model.uploads.state.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf("全部") }
    var remove by remember { mutableStateOf<UploadRecord?>(null) }
    var cancel by remember { mutableStateOf<UploadRecord?>(null) }
    val client by model.state.collectAsStateWithLifecycle()
    val account = model.cacheAccount()
    val accountItems = state.items.filter { it.accountKey == account && client.connected }
    val items = accountItems.filter { when (filter) { "已完成" -> it.complete; "未完成" -> !it.complete; else -> true } }
    val selection = rememberFilewayTaskSelection(account to filter, items.map { it.id })
    val chosen = items.filter { it.id in selection.ids }
    var clearSelected by remember(account, filter) { mutableStateOf(false) }
    var infoId by remember(account) { mutableStateOf<String?>(null) }
    fun actionsFor(item: UploadRecord) = buildList {
        add(FilewayTaskAction("detail", "任务详情", R.drawable.ic_info, enabled = !state.busy))
        if (item.canResume) add(FilewayTaskAction("toggle", if (item.active) "暂停" else "继续", if (item.active) R.drawable.art_pause else R.drawable.art_play, enabled = !state.busy))
        if (item.status == "cancel_failed") add(FilewayTaskAction("cleanup", "重试清理", R.drawable.ic_refresh, enabled = !state.busy))
        else if (!item.complete && item.status !in setOf("canceled", "canceling", "restarted")) add(FilewayTaskAction("cancel", "取消上传", R.drawable.ic_close, enabled = !state.busy))
        if (item.canReselectSource) add(FilewayTaskAction("reselect", "重新选择上传原文件", R.drawable.ic_refresh, enabled = !state.busy))
        if (item.canRestart) add(FilewayTaskAction("restart", "重新开始上传", R.drawable.ic_refresh, enabled = !state.busy))
        if (item.complete) add(FilewayTaskAction("open", "打开所在目录", R.drawable.ic_folder, enabled = !state.busy))
        if (item.complete || item.status in setOf("canceled", "restarted")) add(FilewayTaskAction("remove", "删除记录", R.drawable.ic_trash, enabled = !state.busy))
    }
    fun perform(item: UploadRecord, action: String) {
        val current = state.items.firstOrNull { it.id == item.id && it.accountKey == account } ?: return
        if (state.busy) return
        if (action in setOf("open", "remove", "cancel", "reselect", "restart")) infoId = null
        when (action) {
            "detail" -> infoId = current.id
            "toggle" -> if (current.active) model.uploads.pause(current) else model.uploads.resume(current)
            "cleanup" -> model.uploads.cancel(current)
            "cancel" -> cancel = current
            "reselect" -> reselectSource(current, false)
            "restart" -> reselectSource(current, true)
            "open" -> model.openUploadedFile(current)
            "remove" -> remove = current
        }
    }
    val windowLayout = LocalFilewayWindowLayout.current
    val useDual = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig.current.useWorkspaceDualPane(windowLayout)
    LaunchedEffect(useDual, items) {
        if (useDual && (infoId == null || items.none { it.id == infoId })) {
            val preferred = items.firstOrNull { it.active } ?: items.firstOrNull()
            if (preferred != null) infoId = preferred.id
        }
    }
    TaskCenterHeaderActions {
        FilewaySelectionToggle(selection, "多选上传", !state.busy && items.isNotEmpty())
    }
    @Composable fun UploadsListPane(modifier: Modifier) {
        FilewayRefresh(false, model.uploads::refresh, modifier) {
Column(Modifier.fillMaxSize()) {
        if (selection.active) FilewayTaskSelectionBar(selection, !state.busy, {
            selection.select(if (selection.ids.size == items.size) emptyList() else items.map { it.id })
        }) {
            FilewayIconButton({ model.uploads.batch(chosen.filter { it.active }, "pause") }, enabled = !state.busy && chosen.any { it.active }) { FilewayIcon(R.drawable.art_pause, "暂停所选运行中上传") }
            FilewayIconButton({ model.uploads.batch(chosen.filter { it.canResume && !it.active }, "resume") }, enabled = !state.busy && chosen.any { it.canResume && !it.active }) { FilewayIcon(R.drawable.art_play, "继续所选可恢复上传") }
            FilewayIconButton({ if (chosen.size == items.size) clearSelected = true else model.uploads.batch(chosen, "remove") },
                enabled = !state.busy && chosen.isNotEmpty() && chosen.all { it.complete || it.status in setOf("canceled", "restarted") }) { FilewayIcon(R.drawable.ic_trash, "移除所选已结束记录") }
        } else {
            val totalActiveSpeed = items.filter { it.active }.sumOf { state.speeds[it.id]?.coerceAtLeast(0L) ?: 0L }
            TaskFilterPillBar(
                options = listOf("全部", "未完成", "已完成"),
                selected = filter,
                onSelect = { filter = it },
                trailing = {
                    if (totalActiveSpeed > 0L) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        ) {
                            Text(
                                text = "↑ ${readableSize(totalActiveSpeed)}/s",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
            )
        }
        state.error?.let { Text(formatTransferFailure(it, "上传"), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
        FilewayToast(state.notice)
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        if (items.isEmpty()) {
            FilewayCenteredEmptyStage(
                icon = R.drawable.ic_upload,
                title = if (accountItems.isEmpty()) "把本机文件带回文件库" else "这里还没有${filter}的上传",
                description = if (accountItems.isEmpty()) {
                    "在文件页选择目录即可发起上传，本机原文件保持不变。"
                } else {
                    "试试切换上方的筛选条件，或在文件页发起新的上传。"
                },
                actionLabel = if (accountItems.isEmpty()) "选择服务器目录" else "查看全部上传",
                onAction = { if (accountItems.isEmpty()) model.tab("files") else filter = "全部" },
                modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = navBottom),
            )
        } else {
        LazyColumn(Modifier.weight(1f).semantics { contentDescription = "本机上传列表" }, contentPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 16.dp + navBottom), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.id }) { item ->
                val transferred = maxOf(item.uploaded, state.sent[item.id] ?: 0).coerceAtMost(item.expectedSize)
                val fraction = if (item.expectedSize > 0) (transferred.toDouble() / item.expectedSize).toFloat().coerceIn(0f, 1f) else if (item.complete) 1f else 0f
                val (statusLabel, statusTone) = uploadStatusPresentation(item)
                val progress = if (item.complete) readableSize(item.expectedSize) else "${(fraction * 100).toInt().coerceAtMost(99)}% · ${readableSize(transferred)} / ${readableSize(item.expectedSize)}"
                val speed = if (item.active) state.speeds[item.id]?.let { readableSize(it) + "/s" } else null
                val progressLine = if (!item.complete && item.canResume) listOfNotNull(progress, speed).joinToString(" · ") else null
                val metaText = buildString {
                    if (item.complete) {
                        append(readableSize(item.expectedSize))
                        if (item.createdAt > 0) append(" · ${serverTime(item.createdAt)}")
                    } else {
                        append(serverTime(item.createdAt))
                    }
                }
                val cardActions = actionsFor(item).filterNot { it.key == "toggle" }
                TaskListEntryCard(
                    title = item.name,
                    statusLabel = statusLabel,
                    statusTone = statusTone,
                    metaText = metaText,
                    leading = {
                        if (!item.complete && item.canResume && !selection.active) {
                            TransferPrimaryControl(
                                running = item.active,
                                label = if (item.active) "暂停上传" else "继续上传",
                                enabled = !state.busy,
                            ) {
                                if (item.active) model.uploads.pause(item) else model.uploads.resume(item)
                            }
                        } else {
                            FileTypeIcon(
                                name = item.name,
                                directory = false,
                                modifier = Modifier.size(40.dp),
                            )
                        }
                    },
                    selected = item.id in selection.ids,
                    focused = useDual && infoId == item.id && !selection.active,
                    progressFraction = if (!item.complete && item.canResume) fraction else null,
                    progressLabel = progressLine,
                    errorText = item.error.takeIf { it.isNotEmpty() }?.let { formatTransferFailure(it, "上传") },
                    trailing = {
                        if (!selection.active) {
                            FilewayTaskActionStrip(
                                cardActions,
                                alwaysMenu = true,
                                onAction = { action -> perform(item, action) },
                                moreLabel = "上传操作：${item.name}",
                            )
                        }
                    },
                    onClick = { if (selection.active) selection.toggle(item.id) else infoId = item.id },
                    onDoubleClick = if (!selection.active && item.complete) ({ perform(item, "open") }) else null,
                    onLongClick = { if (!state.busy) selection.start(item.id) },
                )
            }
        }
        }
    }
}
    }
    val activeRow = state.items.firstOrNull { it.id == infoId && it.accountKey == account }
    if (useDual && (items.isNotEmpty() || activeRow != null)) {
        val splitState = rememberFilewaySplitWorkspaceState(
            sceneKey = "tasks_uploads",
            spec = SplitPaneSpec(defaultRatio = 0.42f, minLeftDp = 320f, minRightDp = 360f),
        )
        FilewaySplitWorkspace(
            state = splitState,
            modifier = Modifier.fillMaxSize(),
            listPane = { UploadsListPane(Modifier.fillMaxSize()) },
            detailPane = {
                if (activeRow != null) {
                    val transferred = maxOf(activeRow.uploaded, state.sent[activeRow.id] ?: 0).coerceAtMost(activeRow.expectedSize)
                    val fraction = if (activeRow.expectedSize > 0) (transferred.toDouble() / activeRow.expectedSize).toFloat().coerceIn(0f, 1f) else if (activeRow.complete) 1f else 0f
                    val (statusLabel, statusTone) = uploadStatusPresentation(activeRow)
                    val speed = if (activeRow.active) state.speeds[activeRow.id]?.let { readableSize(it) + "/s" } else null
                    val avgSpeed = io.github.kkwans.nasfilebrowser.data.transferAverageBytesPerSecond(activeRow.uploaded, activeRow.activeMillis, activeRow.timingComplete)?.let { readableSize(it) + "/s" }
                    val headline = if (activeRow.complete) readableSize(activeRow.expectedSize)
                    else "${(fraction * 100).toInt().coerceAtMost(99)}% · ${readableSize(transferred)} / ${readableSize(activeRow.expectedSize)}"
                    val footer = actionsFor(activeRow).filterNot { it.key == "detail" }.map {
                        FilewayMenuEntry(it.key, when (it.key) { "open" -> "所在目录"; "reselect" -> "选择原文件"; "restart" -> "重新开始"; else -> it.label }, it.icon, enabled = it.enabled,
                            destructive = it.key in setOf("cancel", "remove"), accessibilityLabel = it.label)
                    }
                    val metrics = listOf(
                        TaskDetailMetric("传输大小", "${readableSize(transferred)} / ${readableSize(activeRow.expectedSize)}"),
                        TaskDetailMetric(if (activeRow.active) "实时速率" else "平均速率", speed ?: avgSpeed ?: "未记录"),
                        TaskDetailMetric("创建时间", serverTime(activeRow.createdAt)),
                        TaskDetailMetric("最近更新", serverTime(activeRow.updatedAt)),
                    )
                    TaskDetailStage(
                        headerTitle = "上传任务详情",
                        itemTitle = activeRow.name,
                        statusLabel = statusLabel,
                        statusTone = statusTone,
                        icon = fileArtworkIcon(activeRow.name, false),
                        leadingContent = {
                            FileTypeIcon(
                                name = activeRow.name,
                                directory = false,
                                modifier = Modifier.size(48.dp),
                            )
                        },
                        onClose = { infoId = null },
                        metrics = metrics,
                        progressFraction = fraction,
                        progressHeadline = listOfNotNull(headline, speed).joinToString(" · "),
                        errorText = (activeRow.error.takeIf { it.isNotEmpty() } ?: state.error?.takeIf { it != activeRow.error })?.let { formatTransferFailure(it, "上传") },
                        extraContent = {
                            FilewaySettingsCard(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(16.dp),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    FileOperationLocation("目标位置", activeRow.targetPath, showBasename = false)
                                    Text(
                                        transferSummary(activeRow.uploaded, activeRow.activeMillis, activeRow.timingComplete),
                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (!activeRow.timingComplete) {
                                        Text(
                                            "旧任务仅累计升级后的运行时间，暂停与离线时间不计入。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        },
                        footerActions = footer,
                        onAction = { action -> perform(activeRow, action) },
                    )
                } else {
                    val accountAll = state.items.filter { it.accountKey == account && client.connected }
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                TaskIconTray(R.drawable.ic_upload, size = 48.dp, iconSize = 24.dp)
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("上传任务概览", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold))
                                    Text("管理本机文件到服务器目录的断点续传队列", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TaskOverviewMetricTile("进行中", "${accountAll.count { it.active }}", Modifier.weight(1f))
                                TaskOverviewMetricTile("已完成", "${accountAll.count { it.complete }}", Modifier.weight(1f))
                                TaskOverviewMetricTile("全部", "${accountAll.size}", Modifier.weight(1f))
                            }
                            FilewayButton({ model.tab("files") }, Modifier.fillMaxWidth()) { Text("选择服务器目录上传") }
                        }
                    }
                }
            },
        )
    } else {
        UploadsListPane(Modifier.fillMaxSize())
    }

    if (!useDual) state.items.firstOrNull { it.id == infoId && it.accountKey == account }?.let { row ->
        val footer = actionsFor(row).filterNot { it.key == "detail" }.map {
            FilewayMenuEntry(it.key, when (it.key) { "open" -> "所在目录"; "reselect" -> "选择原文件"; "restart" -> "重新开始"; else -> it.label }, it.icon, enabled = it.enabled,
                destructive = it.key in setOf("cancel", "remove"), accessibilityLabel = it.label)
        }
        FileOperationSheet("上传任务详情", { infoId = null }, footer = if (footer.isEmpty()) null else {{
            FilewaySheetActions(footer) { action -> perform(row, action) }
        }}) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(row.name, style = MaterialTheme.typography.titleMedium)
            Text("创建：${serverTime(row.createdAt)}", style = MaterialTheme.typography.bodySmall)
            Text("更新：${serverTime(row.updatedAt)}", style = MaterialTheme.typography.bodySmall)
            Text(transferSummary(row.uploaded, row.activeMillis, row.timingComplete), style = MaterialTheme.typography.bodySmall)
            if (!row.timingComplete) Text("旧任务仅累计升级后的运行时间，暂停与离线时间不计入。", style = MaterialTheme.typography.bodySmall)
            FileOperationLocation("目标位置", row.targetPath, showBasename = false)
            Text("${readableSize(row.uploaded)} / ${readableSize(row.expectedSize)}", style = MaterialTheme.typography.bodyMedium)
            if (row.error.isNotEmpty()) Text(row.error, color = MaterialTheme.colorScheme.error)
            state.error?.takeIf { it != row.error }?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    } }
    if (clearSelected) FilewayAlertDialog(onDismissRequest = { clearSelected = false }, title = { Text("删除当前列表的全部已结束记录？") },
        text = { Text("所选 ${chosen.size} 条上传记录将删除，本机原文件和服务器文件保留。") },
        confirmButton = { FilewayButton({ model.uploads.batch(chosen, "remove"); clearSelected = false }, enabled = !state.busy) { Text("删除记录") } },
        dismissButton = { FilewayOutlinedButton({ clearSelected = false }) { Text("取消") } })
    state.restart?.let { draft -> FilewayAlertDialog(onDismissRequest = { model.uploads.dismissRestart() }, title = { Text("从零重新开始上传？") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("本机文件：${draft.source.name} · ${readableSize(draft.source.size)}")
            Text("目标：${draft.record.targetPath}")
            Text("确认后将清理本次未完成片段，放弃原上传进度，从零建立新任务。本机原文件和服务器已发布的完整文件保留。")
        } },
        confirmButton = { FilewayTextButton(model.uploads::restart, enabled = !state.busy) { Text(if (state.busy) "正在处理" else "确认重新开始") } },
        dismissButton = { FilewayTextButton(model.uploads::dismissRestart, enabled = !state.busy) { Text("保留原任务") } }) }
    remove?.let { item -> FilewayAlertDialog(onDismissRequest = { remove = null }, title = { Text("删除上传记录？") }, text = { Text("${item.name}\n\n本机原文件和服务器上的文件均保留。") },
        confirmButton = { FilewayTextButton({ model.uploads.remove(item); remove = null }) { Text("删除记录") } }, dismissButton = { FilewayTextButton({ remove = null }) { Text("取消") } }) }
    cancel?.let { item -> FilewayAlertDialog(onDismissRequest = { cancel = null }, title = { Text("取消这项上传？") },
        text = { Text("${item.name}\n\n将停止上传并清理原服务器上的本次未完成片段。本机原文件和服务器已经收到的完整文件保留。暂停后继续，请选择“暂停”。") },
        confirmButton = { FilewayTextButton({ cancel = null; model.uploads.cancel(item) }) { Text("取消上传") } },
        dismissButton = { FilewayTextButton({ cancel = null }) { Text("保留任务") } }) }
}

private fun uploadStatusPresentation(item: UploadRecord): Pair<String, TaskStatusTone> = when (item.status) {
    "completed" -> "上传完成" to TaskStatusTone.SUCCESS
    "queued" -> "等待上传" to TaskStatusTone.ACTIVE
    "running" -> "正在上传" to TaskStatusTone.ACTIVE
    "paused" -> "已暂停" to TaskStatusTone.WARNING
    "interrupted" -> "上传中断" to TaskStatusTone.WARNING
    "expired" -> "片段过期" to TaskStatusTone.ERROR
    "canceling" -> "正在清理" to TaskStatusTone.NEUTRAL
    "cancel_failed" -> "清理待重试" to TaskStatusTone.WARNING
    "canceled" -> "已取消" to TaskStatusTone.NEUTRAL
    "restarted" -> "已重启" to TaskStatusTone.NEUTRAL
    else -> "上传失败" to TaskStatusTone.ERROR
}
