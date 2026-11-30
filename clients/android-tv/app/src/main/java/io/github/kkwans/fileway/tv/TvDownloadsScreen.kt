package io.github.kkwans.fileway.tv

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
    val firstFocus = remember { FocusRequester() }
    val works = state.items.filter { it.mediaDownload }.groupBy { it.mediaWorkKey }.toList()
        .map { (key, entries) -> key to sortTvMediaDownloadEntries(entries) }
    LaunchedEffect(works.isEmpty()) { if (works.isNotEmpty()) androidx.compose.runtime.withFrameNanos { firstFocus.requestFocus() } }

    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        state.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
        if (works.isEmpty() && !state.busy) {
            Text("还没有下载影视", style = MaterialTheme.typography.titleLarge)
            Text("在影视中心选择影片、单季或整剧下载，完成后可在这里离线观看。", style = MaterialTheme.typography.bodyMedium)
        }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(works, key = { it.first }) { (key, entries) ->
                val first = entries.first()
                val total = entries.sumOf { it.expectedSize.coerceAtLeast(0) }
                val downloaded = entries.sumOf { it.downloaded.coerceAtLeast(0) }
                val completed = entries.count { it.complete }
                val fraction = if (total > 0) (downloaded.toDouble() / total).toFloat().coerceIn(0f, 1f) else 0f
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(72.dp, 104.dp).clip(MaterialTheme.shapes.small)) {
                        if (first.mediaPosterPath.isNotBlank()) AsyncImage(
                            model = File(first.mediaPosterPath), contentDescription = null,
                            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(first.mediaWorkTitle.ifBlank { first.name }, style = MaterialTheme.typography.titleMedium)
                        Text(if (entries.any { it.mediaEpisodeNumber > 0 }) "$completed / ${entries.size} 集完成" else if (completed > 0) "已完成" else "未完成",
                            style = MaterialTheme.typography.bodySmall)
                        Text("${Formatter.formatShortFileSize(context, downloaded)} / ${Formatter.formatShortFileSize(context, total)}",
                            style = MaterialTheme.typography.bodySmall)
                        if (completed < entries.size) MediaProgress(fraction, Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvButton("查看任务", { selectedWork = key },
                                modifier = if (key == works.firstOrNull()?.first) Modifier.focusRequester(firstFocus) else Modifier)
                            val playable = entries.firstOrNull { it.complete }
                            val pending = entries.firstOrNull { !it.complete }
                            if (playable != null) TvButton("播放", { model.openDownload(playable) }, icon = io.github.kkwans.fileway.design.R.drawable.fileway_ic_play_arrow)
                            else if (pending != null) TvButton("继续下载", { model.downloads.resume(pending) }, enabled = !state.busy)
                        }
                    }
                }
            }
        }
    }

    selectedWork?.let { key ->
        val entries = sortTvMediaDownloadEntries(state.items.filter { it.mediaDownload && it.mediaWorkKey == key })
        if (entries.isNotEmpty()) TvPanel(entries.first().mediaWorkTitle.ifBlank { "影视下载" }, { selectedWork = null }) {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(entries, key = { it.id }) { item ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (item.mediaEpisodeNumber > 0) "第 ${item.mediaEpisodeNumber} 集 · ${item.name}" else item.name,
                            style = MaterialTheme.typography.titleSmall)
                        Text("${Formatter.formatShortFileSize(context, item.downloaded)} / ${Formatter.formatShortFileSize(context, item.expectedSize)} · ${item.status}",
                            style = MaterialTheme.typography.bodySmall)
                        if (!item.complete) MediaProgress(
                            if (item.expectedSize > 0) (item.downloaded.toDouble() / item.expectedSize).toFloat().coerceIn(0f, 1f) else 0f,
                            Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (item.complete) TvButton("播放", { model.openDownload(item) }, icon = io.github.kkwans.fileway.design.R.drawable.fileway_ic_play_arrow)
                            else if (item.active) TvButton("暂停", { model.downloads.pause(item) }, enabled = !state.busy)
                            else TvButton("继续", { model.downloads.resume(item) }, enabled = !state.busy)
                            TvButton("删除", { selectedWork = null; deleteCandidate = item }, enabled = !state.busy)
                        }
                    }
                }
            }
        }
    }

    deleteCandidate?.let { item ->
        TvPanel("删除下载", { deleteCandidate = null }) {
            Text("将删除本机文件和下载记录，服务器原文件保留。", style = MaterialTheme.typography.bodyMedium)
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
