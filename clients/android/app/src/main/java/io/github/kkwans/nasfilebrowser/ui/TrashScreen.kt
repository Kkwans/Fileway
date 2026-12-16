package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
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
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayFilterPillBar
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayFilterPillItem
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard

@Composable internal fun TrashScreen(model: ClientModel, client: ClientState) {
    val state by model.trash.state.collectAsStateWithLifecycle()
    var selecting by remember(state.scope) { mutableStateOf(false) }
    var selected by remember(state.scope) { mutableStateOf<Set<String>>(emptySet()) }
    BackHandler(selecting && LocalFilewayPageActive.current) { selecting = false; selected = emptySet() }
    var status by rememberSaveable(state.scope) { mutableStateOf("all") }
    var order by rememberSaveable(state.scope) { mutableStateOf("deleted") }
    var clearing by remember(state.scope) { mutableStateOf(false) }
    var deleting by remember(state.scope) { mutableStateOf<List<String>?>(null) }
    var details by remember(state.scope) { mutableStateOf<TrashItem?>(null) }
    val enabled = !state.loading && !state.changing && !client.busy
    val canDelete = state.permissions.delete
    val canRestore = state.permissions.admin || state.permissions.create
    LaunchedEffect(state.scope) { model.trash.refresh() }
    LaunchedEffect(state.items) { selected = selected.intersect(state.items.map { it.id }.toSet()) }
    val filtered = state.items.filter { when (status) { "available" -> it.status == "available"; "working" -> it.status in setOf("pending", "restoring") || it.sizeState == "calculating"; "failed" -> it.status == "failed" || it.sizeState == "failed"; else -> true } }
    val displayed = when (order) { "name" -> filtered.sortedBy { it.name.lowercase(java.util.Locale.ROOT) }; "size" -> filtered.sortedByDescending { it.size }; else -> filtered.sortedByDescending { it.deletedAt } }
    val windowLayout = LocalFilewayWindowLayout.current
    val useDual = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig.current.useWorkspaceDualPane(windowLayout)
    LaunchedEffect(useDual, displayed) {
        if (useDual && (details == null || displayed.none { it.id == details?.id })) {
            details = displayed.firstOrNull()
        }
    }
    LibraryScaffold(model, LibrarySection.TRASH, actions = {
        if (canDelete || canRestore) FilewayIconButton({ selecting = !selecting; selected = emptySet() }, enabled = enabled) {
            FilewayIcon(if (selecting) R.drawable.ic_close else R.drawable.ic_select_multiple, if (selecting) "退出回收站多选" else "多选回收项目")
        }
        FilewayIconButton({ clearing = true }, enabled = enabled && canDelete && state.items.isNotEmpty()) {
            FilewayIcon(R.drawable.ic_trash, "清空回收站", tint = MaterialTheme.colorScheme.error)
        }
    }) {
        @Composable fun TrashListColumn(modifier: Modifier) {
            Column(modifier) {
        LibraryMessage(state.error, state.notice, state.loading || state.changing) { model.trash.refresh() }
        state.lastTask?.let { task ->
            Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = .08f)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${task.title} · ${task.statusLabel}", style = MaterialTheme.typography.bodyMedium)
                    Text(when {
                        task.pendingDeletion -> "服务端撤销窗口内可取消删除；任务开始后内容将无法恢复。"
                        task.active -> "正在永久删除。停止请求可能无法阻止已经处理的项目。"
                        task.status == "canceled" -> "任务已取消，请刷新核对仍在回收站中的项目。"
                        task.status in setOf("failed", "interrupted") -> "删除未完整结束，请打开任务核对已处理项目。"
                        else -> "请在任务详情核对逐项结果。"
                    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row {
                        if (task.active && task.type in setOf("trash.clear", "trash.delete.permanent")) FilewayTextButton({ model.trash.undo() }, enabled = enabled) { Text(if (task.pendingDeletion) "撤销删除" else "停止删除任务") }
                        FilewayTextButton({ model.showServerTask(task.id) }) { Text("查看任务") }
                    }
                }
            }
        }
        FilewayFilterPillBar(
            items = listOf(
                FilewayFilterPillItem("all", "全部"),
                FilewayFilterPillItem("available", "可恢复"),
                FilewayFilterPillItem("working", "处理中"),
                FilewayFilterPillItem("failed", "异常"),
            ),
            selected = status,
            onSelect = { status = it },
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${displayed.size} / ${state.items.size} 项", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            var orders by remember { mutableStateOf(false) }
            Box {
                FilewayTextButton({ orders = true }) { Text(when (order) { "name" -> "按名称"; "size" -> "按大小"; else -> "最新删除" }) }
                FilewayMenu(orders, { orders = false }, items = listOf("deleted" to "最新删除", "name" to "按名称", "size" to "按大小").map { (id, label) ->
                    FilewayMenuEntry(id, label, selected = order == id)
                }, selection = FilewayMenuSelection.Single) { item -> order = item.key; orders = false }
            }
            if (selecting) {
                val eligible = displayed.filter { it.status != "restoring" }.map { it.id }.toSet()
                FilewayIconButton({ selected = if (selected.containsAll(eligible)) selected - eligible else selected + eligible }, enabled = enabled) {
                    FilewayIcon(R.drawable.ic_select_all, "全选或取消全选")
                }
                FilewayIconButton({ selected = eligible - selected }, enabled = enabled) { FilewayIcon(R.drawable.ic_invert_selection, "反选回收项目") }
                if (canRestore) FilewayIconButton({ model.trash.restoreAll(state.items.filter { it.id in selected }) },
                    enabled = enabled && selected.isNotEmpty() && state.items.filter { it.id in selected }.all { it.status == "available" }) {
                    FilewayIcon(R.drawable.ic_restore, "还原所选项目")
                }
                if (canDelete) FilewayIconButton({ deleting = selected.toList() }, enabled = enabled && selected.isNotEmpty()) {
                    FilewayIcon(R.drawable.ic_trash, "永久删除所选项目", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        if (state.loaded && displayed.isEmpty() && !state.loading && state.error == null) {
            FilewayCenteredEmptyStage(
                icon = R.drawable.ic_trash,
                title = if (state.items.isEmpty()) "回收站是空的" else "没有匹配的项目",
                description = if (state.items.isEmpty()) "从文件详情移入的内容会出现在这里，可恢复到原位置。" else "试试切换状态筛选，查看其他回收记录。",
                actionLabel = if (state.items.isEmpty()) null else "查看全部",
                onAction = if (state.items.isEmpty()) null else ({ status = "all" }),
                modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = navBottom),
            )
        } else LazyColumn(Modifier.weight(1f).semantics { contentDescription = "服务端回收站列表" }, contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 12.dp + navBottom), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(displayed, key = { it.id }) { item ->
                LibraryObjectCard(item.name, libraryLocation(item.path), fileArtworkIcon(item.name, item.directory),
                    summary = "${trashSize(item)} · ${serverTime(item.deletedAt)}",
                    artwork = {
                        FileTypeIcon(
                            name = item.name,
                            directory = item.directory,
                            modifier = Modifier.size(38.dp),
                        )
                    },
                    onOpen = { if (selecting) { if (enabled && item.status != "restoring") selected = if (item.id in selected) selected - item.id else selected + item.id } else details = item },
                    enabled = enabled && (!selecting || item.status != "restoring"),
                    selected = item.id in selected || (useDual && details?.id == item.id), selectionMode = selecting,
                    onLongClick = if (canDelete || canRestore) ({ if (enabled && item.status != "restoring") { selecting = true; selected = selected + item.id } }) else null,
                    trailing = {
                        if (!selecting) {
                            if (canRestore) FilewayIconButton({ model.trash.restore(item) }, enabled = enabled && item.status == "available") {
                                FilewayIcon(R.drawable.ic_restore, "还原：${item.name}", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }) {
                    if (item.status != "available") Text(when (item.status) { "pending" -> "等待完成移入"; "restoring" -> "正在恢复"; "failed" -> "处理失败"; else -> "状态暂不可用" },
                        color = if (item.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    item.error.takeIf { it.isNotEmpty() }?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
            }
        }
        val activeItem = details?.let { d -> displayed.firstOrNull { it.id == d.id } }
        if (useDual && (displayed.isNotEmpty() || activeItem != null)) {
            val splitState = rememberFilewaySplitWorkspaceState(
                sceneKey = "library_trash",
                spec = SplitPaneSpec(defaultRatio = 0.44f, minLeftDp = 300f, minRightDp = 360f),
            )
            FilewaySplitWorkspace(
                state = splitState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                listPane = { TrashListColumn(Modifier.fillMaxSize()) },
                detailPane = {
                    if (activeItem != null) {
                        Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.TopCenter) {
                            FilewaySettingsCard(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text("回收站详情", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                                        FilewayIconButton({ details = null }) { FilewayIcon(R.drawable.ic_close, "关闭详情") }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    SelectionContainer(Modifier.weight(1f, fill = false)) {
                                        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Text(activeItem.name, style = MaterialTheme.typography.titleMedium)
                                            FileOperationLocation("原位置", activeItem.path, showBasename = false)
                                            Text("${if (activeItem.directory) "文件夹" else "文件"} · ${trashSize(activeItem)}", style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
                                            Text("删除时间：${serverTime(activeItem.deletedAt)}", style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
                                            if (activeItem.directory && activeItem.status == "available" && activeItem.sizeState !in setOf("accurate", "calculating") && (canDelete || state.permissions.admin)) {
                                                FilewayOutlinedButton({ model.trash.measure(activeItem) }, enabled = enabled) { Text("统计大小") }
                                            }
                                            if (activeItem.sizeTaskId.isNotEmpty() && activeItem.sizeState in setOf("calculating", "failed", "incomplete")) {
                                                FilewayOutlinedButton({ model.showServerTask(activeItem.sizeTaskId) }) { Text("查看大小统计任务") }
                                            }
                                            if (activeItem.error.isNotEmpty()) Text(activeItem.error, color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                    if (canDelete || canRestore) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        if (canDelete) FilewayOutlinedButton({ deleting = listOf(activeItem.id); details = null }, enabled = enabled && activeItem.status != "restoring", modifier = Modifier.weight(1f)) {
                                            FilewayIcon(R.drawable.ic_trash, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("永久删除")
                                        }
                                        if (canRestore) FilewayButton({ model.trash.restore(activeItem); details = null }, enabled = enabled && activeItem.status == "available", modifier = Modifier.weight(1f)) {
                                            FilewayIcon(R.drawable.ic_restore, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("还原")
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                FilewayIcon(R.drawable.ic_trash, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("回收站共 ${state.items.size} 项", style = MaterialTheme.typography.titleMedium)
                                Text("点击左侧项目即可查看原位置、统计大小、还原或永久删除。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                },
            )
        } else {
            TrashListColumn(Modifier.weight(1f).fillMaxWidth())
        }
    }
    if (clearing || deleting != null) FilewayAlertDialog(onDismissRequest = { clearing = false; deleting = null }, title = { Text(if (clearing) "清空回收站？" else "永久删除所选 ${deleting!!.size} 项？") },
        text = { Text(if (clearing) "将删除当前账号可见回收站的所有项目。任务开始后无法恢复；提交后会先提供服务端撤销窗口。" else "所选内容将无法恢复。提交后会先提供服务端撤销窗口，可在任务开始前取消。") },
        confirmButton = { FilewayTextButton({ model.trash.permanentlyDelete(deleting.orEmpty(), clearing); clearing = false; deleting = null; selected = emptySet() }, enabled = enabled && canDelete) { Text("提交删除") } },
        dismissButton = { FilewayTextButton({ clearing = false; deleting = null }) { Text("取消") } })
    state.conflict?.let { item -> FilewayAlertDialog(onDismissRequest = model.trash::closeConflict, title = { Text("恢复遇到冲突") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.path)
            Text("原位置已有同名目标。保留两者会由服务器另起名称；替换将覆盖原位置现有目标；跳过会保留此回收记录。", style = MaterialTheme.typography.bodySmall)
            FilewayTextButton({ model.trash.restore(item, "keep-both") }, enabled = enabled && canRestore) { Text("保留两者") }
            if (state.permissions.admin || canDelete) FilewayTextButton({ model.trash.restore(item, "replace") }, enabled = enabled && canRestore) { Text("替换原位置文件") }
            FilewayTextButton({ model.trash.restore(item, "skip") }, enabled = enabled && canRestore) { Text("跳过恢复") }
        }
    }, confirmButton = { FilewayTextButton(model.trash::closeConflict) { Text("取消") } }) }
    if (!useDual) details?.let { item -> FileOperationSheet("回收站详情", { details = null }, footer = if (!canDelete && !canRestore) null else {{
        if (canDelete) FilewayOutlinedButton({ deleting = listOf(item.id); details = null }, enabled = enabled && item.status != "restoring", modifier = Modifier.weight(1f)) {
            FilewayIcon(R.drawable.ic_trash, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("永久删除")
        }
        if (canRestore) FilewayButton({ model.trash.restore(item); details = null }, enabled = enabled && item.status == "available", modifier = Modifier.weight(1f)) {
            FilewayIcon(R.drawable.ic_restore, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("还原")
        }
    }}) {
        SelectionContainer(Modifier.weight(1f, fill = false)) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleMedium)
                FileOperationLocation("原位置", item.path, showBasename = false)
                Text("${if (item.directory) "文件夹" else "文件"} · ${trashSize(item)}", style = MaterialTheme.typography.bodyMedium)
                Text("删除时间：${serverTime(item.deletedAt)}", style = MaterialTheme.typography.bodyMedium)
                if (item.directory && item.status == "available" && item.sizeState !in setOf("accurate", "calculating") && (canDelete || state.permissions.admin))
                    FilewayOutlinedButton({ model.trash.measure(item) }, enabled = enabled) { Text("统计大小") }
                if (item.sizeTaskId.isNotEmpty() && item.sizeState in setOf("calculating", "failed", "incomplete"))
                    FilewayOutlinedButton({ model.showServerTask(item.sizeTaskId) }) { Text("查看大小统计任务") }
                if (item.error.isNotEmpty()) Text(item.error, color = MaterialTheme.colorScheme.error)
            }
        }
    } }
}

private fun trashSize(item: TrashItem): String = when (item.sizeState) {
    "accurate" -> readableSize(item.size)
    "calculating" -> "正在统计大小"
    "incomplete" -> "至少 ${readableSize(item.size)}，统计未完整"
    "failed" -> "大小统计失败"
    else -> "大小待统计"
}
