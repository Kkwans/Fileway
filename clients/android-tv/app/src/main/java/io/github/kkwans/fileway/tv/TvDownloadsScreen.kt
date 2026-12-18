package io.github.kkwans.fileway.tv

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.text.style.TextOverflow
import io.github.kkwans.fileway.design.R as Art
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import io.github.kkwans.fileway.tv.medialibrary.MediaProgress
import io.github.kkwans.nasfilebrowser.download.DownloadRecord
import java.io.File

internal fun sortTvMediaDownloadEntries(entries: List<DownloadRecord>): List<DownloadRecord> =
    entries.sortedWith(compareBy<DownloadRecord> { it.mediaEpisodeNumber }.thenBy { it.id })

@Composable
internal fun TvDownloadsScreen(model: TvModel) {
    val state by model.downloads.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var selectedWork by remember { mutableStateOf<String?>(null) }
    var deleteCandidate by remember { mutableStateOf<DownloadRecord?>(null) }
    val owner = model.context ?: return
    val layout = LocalTvLayout.current
    val ribbon = LocalTvRibbon.current
    val works = remember(state.items, owner) {
        state.items.filter { it.mediaDownload && it.accountKey == owner.account.key &&
            it.profileId == owner.profile.id && it.sourceRevision == owner.profile.sourceRevision }
            .groupBy { it.mediaWorkKey }.mapValues { sortTvMediaDownloadEntries(it.value) }
    }
    val empty = works.isEmpty()
    LaunchedEffect(selectedWork, works.keys) {
        if (selectedWork?.let { it !in works } == true) selectedWork = null
    }
    val candidate = deleteCandidate?.let { selected -> works[selected.mediaWorkKey]?.firstOrNull { it.id == selected.id } }
    val feedback = state.error ?: state.notice
    var visible by remember(feedback) { mutableStateOf(feedback != null) }
    LaunchedEffect(feedback) {
        if (feedback != null) {
            kotlinx.coroutines.delay(if (state.error == null) 3500 else 7500)
            visible = false
        }
    }
    Column(Modifier.fillMaxSize().padding(layout.horizontal, layout.contentTop, layout.horizontal, layout.vertical),
        verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 41.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("下载管理", Modifier.weight(1f), style = tvTextStyle(24, 32))
            Text("${works.values.sumOf { it.size }} 个任务", style = tvTextStyle(14, 20), color = LocalTvSurfaces.current.secondaryText)
        }
        if (empty) {
            Text(if (state.busy) "正在建立下载任务…" else "还没有下载影视", style = MaterialTheme.typography.titleLarge)
            TvButton("浏览片库", ribbon.showLibrary, Modifier.focusProperties { up = ribbon.up })
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            items(works.entries.toList(), key = { it.key }) { (key, entries) ->
                val first = entries.first()
                val total = if (entries.all { it.expectedSize > 0 }) entries.sumOf { it.expectedSize } else 0L
                val downloaded = entries.sumOf { it.downloaded.coerceAtLeast(0) }
                val completed = entries.count { it.complete }
                val fraction = if (total > 0) (downloaded.toDouble() / total).toFloat().coerceIn(0f, 1f) else null
                val multi = entries.size > 1
                val action = if (key == works.keys.first()) Modifier.focusProperties { up = ribbon.up } else Modifier
                Row(Modifier.fillMaxWidth().background(LocalTvSurfaces.current.chrome, RoundedCornerShape(16.dp)).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(183.dp).aspectRatio(16f / 9).clip(TvShape).background(LocalTvSurfaces.current.raised),
                        contentAlignment = Alignment.Center) {
                        if (first.mediaPosterPath.isNotBlank()) AsyncImage(
                            model = File(first.mediaPosterPath), contentDescription = null,
                            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                        ) else Text("影视", style = tvTextStyle(16, 22))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val episode = if (!multi && first.mediaEpisodeNumber > 0) " · 第 ${first.mediaEpisodeNumber} 集" else ""
                        Text(first.mediaWorkTitle.ifBlank { first.name } + episode, style = tvTextStyle(19, 25),
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val size = Formatter.formatShortFileSize(context, downloaded) +
                            if (total > 0) " / " + Formatter.formatShortFileSize(context, total) else ""
                        Text(size, style = tvTextStyle(14, 19), color = LocalTvSurfaces.current.secondaryText)
                        val status = if (multi) "$completed / ${entries.size} 集完成" else first.downloadLabel()
                        Text(status + if (fraction != null && completed < entries.size) "   ${(fraction * 100).toInt()}%" else "",
                            style = tvTextStyle(14, 20), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (completed < entries.size) MediaProgress(fraction, Modifier.fillMaxWidth())
                    }
                    if (multi) {
                        TvButton("查看任务", { selectedWork = key }, action)
                        entries.firstOrNull { it.complete }?.let { TvButton("播放", { model.openDownload(it) }, action) }
                    } else {
                        when {
                            first.complete -> TvButton("播放", { model.openDownload(first) }, action, icon = Art.drawable.fileway_ic_play_arrow)
                            first.active -> TvButton("暂停", { model.downloads.pause(first) }, action, enabled = !state.busy)
                            else -> TvButton("继续", { model.downloads.resume(first) }, action, enabled = !state.busy)
                        }
                        TvButton("删除", { deleteCandidate = first }, action, enabled = !state.busy)
                    }
                }
            }
        }
        if (visible && feedback != null && selectedWork == null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(feedback, Modifier.weight(1f), color = if (state.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                style = tvTextStyle(15, 21), maxLines = 2, overflow = TextOverflow.Ellipsis)
            TvToolbarAction("关闭提示", Art.drawable.fileway_ic_close, { visible = false })
        }
    }

    if (!LocalTvInteractive.current) return
    selectedWork?.let { key ->
        val entries = works[key].orEmpty()
        if (entries.isNotEmpty()) TvPanel(entries.first().mediaWorkTitle.ifBlank { "影视下载" }, { selectedWork = null }) {
            if (visible && feedback != null) Text(feedback, color = if (state.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, style = tvTextStyle(15, 21))
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(entries, key = { it.id }) { item ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (item.mediaEpisodeNumber > 0) "第 ${item.mediaEpisodeNumber} 集 · ${item.name}" else item.name,
                            style = MaterialTheme.typography.titleSmall)
                        Text(Formatter.formatShortFileSize(context, item.downloaded) +
                            (if (item.expectedSize > 0) " / " + Formatter.formatShortFileSize(context, item.expectedSize) else "") +
                            " · " + item.downloadLabel(),
                            style = MaterialTheme.typography.bodySmall)
                        if (!item.complete) MediaProgress(
                            if (item.expectedSize > 0) (item.downloaded.toDouble() / item.expectedSize).toFloat().coerceIn(0f, 1f) else null,
                            Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (item.complete) TvButton("播放", { selectedWork = null; model.openDownload(item) }, icon = Art.drawable.fileway_ic_play_arrow)
                            else if (item.active) TvButton("暂停", { model.downloads.pause(item) }, enabled = !state.busy)
                            else TvButton("继续", { model.downloads.resume(item) }, enabled = !state.busy)
                            TvButton("删除", { selectedWork = null; deleteCandidate = item }, enabled = !state.busy)
                        }
                    }
                }
            }
        }
    }

    candidate?.let { item ->
        TvPanel("删除下载", { deleteCandidate = null }) {
            Text("将删除「${item.name}」的本机文件和下载记录，服务器原文件保留。", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton("取消", { deleteCandidate = null })
                TvButton("确认删除", {
                    model.downloads.remove(item, deleteFile = true)
                    deleteCandidate = null
                    selectedWork = null
                }, enabled = !state.busy)
            }
        }
    }
}

private fun DownloadRecord.downloadLabel() = when {
    complete -> "已完成"
    status == "queued" -> "等待下载"
    active -> "下载中"
    error.isNotBlank() -> error
    status == "paused" -> "已暂停"
    else -> "下载中断"
}
