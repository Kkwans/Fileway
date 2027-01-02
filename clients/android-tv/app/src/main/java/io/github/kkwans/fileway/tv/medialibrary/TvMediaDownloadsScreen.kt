package io.github.kkwans.fileway.tv.medialibrary

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.*
import io.github.kkwans.nasfilebrowser.download.DownloadRecord
import java.io.File

@Composable
internal fun TvMediaDownloadsScreen(
    downloads: TvDownloadController,
    accountKey: String,
    profileId: String,
    sourceRevision: Long,
    onBack: () -> Unit,
    onOpenDownload: (DownloadRecord) -> Unit,
    onAllDownloads: () -> Unit,
) {
    val state by downloads.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val layout = LocalTvLayout.current
    val colors = LocalMediaColors.current
    val scoped = remember(state.items, accountKey, profileId, sourceRevision) {
        state.items.filter {
            it.mediaDownload && it.accountKey == accountKey &&
                it.profileId == profileId && it.sourceRevision == sourceRevision
        }
    }
    var showCompleted by remember { mutableStateOf(scoped.none { !it.complete } && scoped.any { it.complete }) }
    var selectedWorkKey by remember { mutableStateOf<String?>(null) }
    var deleteCandidate by remember { mutableStateOf<DownloadRecord?>(null) }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; backFocus.requestFocus() }

    val filtered = remember(scoped, showCompleted) { scoped.filter { it.complete == showCompleted } }
    val works = remember(filtered) {
        filtered.groupBy { it.mediaWorkKey }.mapValues { sortTvMediaDownloadEntries(it.value) }.entries.toList()
    }
    val allWorks = remember(scoped) {
        scoped.groupBy { it.mediaWorkKey }.mapValues { sortTvMediaDownloadEntries(it.value) }
    }
    val openedEntries = selectedWorkKey?.let { allWorks[it] }
    LaunchedEffect(selectedWorkKey, allWorks.keys) {
        if (selectedWorkKey != null && selectedWorkKey !in allWorks) selectedWorkKey = null
    }
    val totalBytes = remember(scoped) { scoped.sumOf { it.downloaded.coerceAtLeast(0L) } }

    BackHandler(selectedWorkKey != null) { selectedWorkKey = null }

    Column(
        Modifier.fillMaxSize()
            .padding(start = layout.horizontal, end = layout.horizontal, top = layout.vertical, bottom = layout.vertical),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    openedEntries?.firstOrNull()?.mediaWorkTitle?.ifBlank { "影视下载" } ?: "影视下载",
                    style = MediaType.pageTitle, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (openedEntries != null) "共 ${openedEntries.size} 集 · ${Formatter.formatShortFileSize(context, openedEntries.sumOf { it.downloaded.coerceAtLeast(0L) })}"
                    else "共 ${allWorks.size} 部作品 · ${Formatter.formatShortFileSize(context, totalBytes)}",
                    style = MediaType.secondary, color = colors.secondary, maxLines = 1,
                )
            }
            if (openedEntries == null) {
                CinemaChip("已下载 (${scoped.count { it.complete }})", { showCompleted = true },
                    Modifier.focusRequester(backFocus), selected = showCompleted)
                CinemaChip("下载中 (${scoped.count { !it.complete }})", { showCompleted = false }, selected = !showCompleted)
                CinemaChip("全部任务", onAllDownloads)
            }
        }

        if (openedEntries != null) {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().focusGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = LocalTvLayout.current.vertical + 36.dp),
            ) {
                items(openedEntries, key = { it.id }) { entry ->
                    val fraction = if (entry.expectedSize > 0) (entry.downloaded.toDouble() / entry.expectedSize).toFloat().coerceIn(0f, 1f) else null
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surface)
                            .border(.75.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (entry.mediaEpisodeNumber > 0) "第 ${entry.mediaEpisodeNumber} 集 · ${entry.name}" else entry.name,
                                style = tvTextStyle(17, 24, FontWeight.Medium), color = colors.text,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                Formatter.formatShortFileSize(context, entry.downloaded) +
                                    (if (entry.expectedSize > 0) " / " + Formatter.formatShortFileSize(context, entry.expectedSize) else "") +
                                    " · " + entry.mediaDownloadStatus(),
                                style = MediaType.secondary, color = colors.secondary, maxLines = 1,
                            )
                            if (!entry.complete) MediaProgress(fraction, Modifier.fillMaxWidth())
                        }
                        if (entry.complete) MediaAction("播放", { onOpenDownload(entry) }, icon = Art.drawable.fileway_ic_play_filled, primary = true)
                        else if (entry.active) MediaAction("暂停", { downloads.pause(entry) }, enabled = !state.busy)
                        else MediaAction("继续", { downloads.resume(entry) }, enabled = !state.busy)
                        MediaAction("删除", { deleteCandidate = entry }, enabled = !state.busy)
                    }
                }
            }
        } else if (works.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(Art.drawable.fileway_ic_download), null, Modifier.size(36.dp), tint = colors.secondary)
                    Text(
                        if (showCompleted) "暂无已下载完成的影视" else "当前没有正在下载的任务",
                        style = MediaType.body, color = colors.secondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MediaAction("返回片库", onBack, primary = true)
                        MediaAction("查看全部任务", onAllDownloads)
                    }
                }
            }
        } else {
            val columns = ((layout.contentWidth + 16.dp) / 140.dp).toInt().coerceIn(3, 6)
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.weight(1f).fillMaxWidth().focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
            ) {
                items(works, key = { it.key }) { (workKey, entries) ->
                    val first = entries.first()
                    val allForWork = allWorks[workKey].orEmpty()
                    val isSeries = allForWork.size > 1 || allForWork.any { it.mediaEpisodeNumber > 0 }
                    val completedCount = allForWork.count { it.complete }
                    val downloaded = entries.sumOf { it.downloaded.coerceAtLeast(0L) }
                    val total = if (entries.all { it.expectedSize > 0 }) entries.sumOf { it.expectedSize } else 0L
                    val fraction = if (total > 0) (downloaded.toDouble() / total).toFloat().coerceIn(0f, 1f) else null
                    val badge = if (isSeries) "已下 $completedCount / ${allForWork.size} 集" else first.mediaDownloadStatus()
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MediaSurface(
                            onClick = {
                                if (isSeries || !first.complete) selectedWorkKey = workKey
                                else onOpenDownload(first)
                            },
                            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                            artworkStyle = MediaArtworkStyle.Library,
                            usePosterFrame = true,
                        ) {
                            if (first.mediaPosterPath.isNotBlank()) AsyncImage(
                                model = File(first.mediaPosterPath),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            ) else TvVideoFallbackArtwork(Modifier.fillMaxSize(), compact = false)
                            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDF050A10))))
                                .padding(horizontal = 8.dp, vertical = 7.dp)) {
                                Text(badge, style = MediaType.badge, color = colors.accent, maxLines = 1)
                            }
                            if (completedCount < allForWork.size) {
                                MediaProgress(fraction, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                            }
                        }
                        Text(first.mediaWorkTitle.ifBlank { first.name }, style = tvTextStyle(15.5f, 21f, FontWeight.Medium),
                            color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Formatter.formatShortFileSize(context, downloaded), style = MediaType.secondary,
                            color = colors.secondary, maxLines = 1)
                    }
                }
            }
        }
    }

    deleteCandidate?.let { item ->
        val overlaySpec = io.github.kkwans.fileway.tv.LocalTvDisplay.current.resolvedOverlaySpec()
        val cancelFocus = remember { FocusRequester() }
        Dialog(onDismissRequest = { deleteCandidate = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            io.github.kkwans.fileway.tv.TvApplyDialogBlur(overlaySpec.blurDp)
            TvRemoteDialogKeys { deleteCandidate = null }
            LaunchedEffect(item) {
                withFrameNanos {}
                runCatching { cancelFocus.requestFocus() }
            }
            Box(Modifier.fillMaxSize().background(Color(0xFF03090C).copy(alpha = overlaySpec.scrimAlpha)), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.widthIn(max = 460.dp).fillMaxWidth(0.88f)
                        .tvOverlayGlassSurface(colors.surface, RoundedCornerShape(18.dp), overlaySpec)
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text("删除下载", style = MediaType.pageTitle, color = colors.text)
                    Text("将删除「${item.name}」的本机文件和下载记录，服务器原文件保留。",
                        style = MediaType.body, color = colors.secondary)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                        MediaAction("取消", { deleteCandidate = null }, Modifier.focusRequester(cancelFocus))
                        MediaAction("确认删除", {
                            downloads.remove(item, deleteFile = true)
                            deleteCandidate = null
                        }, primary = true, enabled = !state.busy)
                    }
                }
            }
        }
    }
}

private fun DownloadRecord.mediaDownloadStatus() = when {
    complete -> "已完成"
    status == "queued" -> "等待下载"
    active -> "下载中"
    error.isNotBlank() -> error
    status == "paused" -> "已暂停"
    else -> "下载中断"
}
