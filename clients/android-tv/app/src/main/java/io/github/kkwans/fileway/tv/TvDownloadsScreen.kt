package io.github.kkwans.fileway.tv

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.medialibrary.CinemaChip
import io.github.kkwans.fileway.tv.medialibrary.MediaProgress
import io.github.kkwans.nasfilebrowser.download.DownloadRecord
import java.io.File

internal fun sortTvMediaDownloadEntries(entries: List<DownloadRecord>): List<DownloadRecord> =
    entries.sortedWith(compareBy<DownloadRecord> { it.mediaEpisodeNumber }.thenBy { it.id })

private enum class TvDownloadFilter { ALL, ACTIVE, COMPLETED }

@Composable
internal fun TvDownloadsScreen(model: TvModel, onMediaDownloads: (() -> Unit)? = null) {
    val state by model.downloads.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var filter by remember { mutableStateOf(TvDownloadFilter.ALL) }
    var deleteCandidate by remember { mutableStateOf<DownloadRecord?>(null) }
    val owner = model.context ?: return
    val layout = LocalTvLayout.current
    val ribbon = LocalTvRibbon.current
    val allItems = remember(state.items, owner) {
        state.items.filter {
            it.accountKey == owner.account.key &&
                it.profileId == owner.profile.id &&
                it.sourceRevision == owner.profile.sourceRevision
        }.sortedWith(
            compareByDescending<DownloadRecord> { it.active }
                .thenByDescending { it.status == "queued" }
                .thenBy { it.complete }
                .thenByDescending { it.updatedAt },
        )
    }
    val activeCount = remember(allItems) { allItems.count { !it.complete } }
    val completedCount = remember(allItems) { allItems.count { it.complete } }
    val visibleItems = remember(allItems, filter) {
        when (filter) {
            TvDownloadFilter.ALL -> allItems
            TvDownloadFilter.ACTIVE -> allItems.filter { !it.complete }
            TvDownloadFilter.COMPLETED -> allItems.filter { it.complete }
        }
    }
    val totalDownloaded = remember(allItems) { allItems.sumOf { it.downloaded.coerceAtLeast(0L) } }
    val candidate = deleteCandidate?.let { selected -> allItems.firstOrNull { it.id == selected.id } }
    val feedback = state.error ?: state.notice
    var visible by remember(feedback) { mutableStateOf(feedback != null) }
    LaunchedEffect(feedback) {
        if (feedback != null) {
            kotlinx.coroutines.delay(if (state.error == null) 3500 else 7500)
            visible = false
        }
    }
    Column(
        Modifier.fillMaxSize().padding(
            start = layout.horizontal,
            top = (layout.contentTop - 12.dp).coerceAtLeast(layout.vertical + 52.dp),
            end = layout.horizontal,
            bottom = layout.vertical,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("下载任务", style = tvTextStyle(24, 32, FontWeight.Medium))
                Text(
                    if (allItems.isEmpty()) "全部任务与离线文件"
                    else "共 ${allItems.size} 个任务 · 已占用 ${Formatter.formatShortFileSize(context, totalDownloaded)}",
                    style = tvTextStyle(13, 18),
                    color = LocalTvSurfaces.current.secondaryText,
                )
            }
            CinemaChip("全部 (${allItems.size})", { filter = TvDownloadFilter.ALL },
                Modifier.focusProperties { up = ribbon.up }, selected = filter == TvDownloadFilter.ALL)
            CinemaChip("进行中 ($activeCount)", { filter = TvDownloadFilter.ACTIVE },
                Modifier.focusProperties { up = ribbon.up }, selected = filter == TvDownloadFilter.ACTIVE)
            CinemaChip("已完成 ($completedCount)", { filter = TvDownloadFilter.COMPLETED },
                Modifier.focusProperties { up = ribbon.up }, selected = filter == TvDownloadFilter.COMPLETED)
            if (onMediaDownloads != null) {
                TvButton("影视下载", onMediaDownloads, Modifier.focusProperties { up = ribbon.up },
                    icon = Art.drawable.fileway_ic_movie)
            }
        }
        if (visibleItems.isEmpty()) {
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(painterResource(Art.drawable.fileway_ic_download), null, Modifier.size(36.dp),
                    tint = LocalTvSurfaces.current.secondaryText)
                if (allItems.isEmpty() && state.busy) {
                    TvLoadingLabel("正在建立下载任务")
                } else {
                    Text(
                        when {
                            allItems.isEmpty() -> "还没有下载任务"
                            filter == TvDownloadFilter.ACTIVE -> "当前没有进行中的任务"
                            else -> "暂无已完成的下载文件"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (allItems.isNotEmpty() && filter != TvDownloadFilter.ALL) {
                        TvButton("查看全部", { filter = TvDownloadFilter.ALL })
                    }
                    TvButton("浏览片库", ribbon.showLibrary, icon = Art.drawable.fileway_ic_movie)
                    if (onMediaDownloads != null) {
                        TvButton("影视下载", onMediaDownloads)
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).focusGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                items(visibleItems, key = { it.id }) { item ->
                    val fraction = if (item.expectedSize > 0L) {
                        (item.downloaded.toDouble() / item.expectedSize).toFloat().coerceIn(0f, 1f)
                    } else null
                    val sourceTag = when {
                        item.mediaDownload -> {
                            val title = item.mediaWorkTitle.ifBlank { "影视" }
                            val ep = if (item.mediaEpisodeNumber > 0) " · 第 ${item.mediaEpisodeNumber} 集" else ""
                            "影视 · 《$title》$ep"
                        }
                        item.path.isNotBlank() -> "文件 · ${item.path.substringBeforeLast('/').ifBlank { "/" }}"
                        else -> "文件下载"
                    }
                    val sizeText = Formatter.formatShortFileSize(context, item.downloaded.coerceAtLeast(0L)) +
                        if (item.expectedSize > 0L) " / " + Formatter.formatShortFileSize(context, item.expectedSize) else ""
                    val percent = if (fraction != null && !item.complete) " · ${(fraction * 100).toInt()}%" else ""
                    val thumbShape = RoundedCornerShape(8.dp)
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(LocalTvSurfaces.current.chrome)
                            .border(.75.dp, LocalTvSurfaces.current.outline.copy(alpha = .5f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(if (item.mediaPosterPath.isNotBlank()) 52.dp else 64.dp, 68.dp)
                                .clip(thumbShape)
                                .background(LocalTvSurfaces.current.raised),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (item.mediaPosterPath.isNotBlank()) {
                                AsyncImage(
                                    model = File(item.mediaPosterPath),
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            } else if (item.type == "video") {
                                TvVideoFallbackArtwork(Modifier.fillMaxSize(), compact = true)
                            } else {
                                val icon = when (item.type) {
                                    "audio" -> Art.drawable.fileway_ic_music
                                    "image" -> Art.drawable.fileway_ic_image
                                    else -> Art.drawable.fileway_ic_file
                                }
                                Icon(painterResource(icon), null, Modifier.size(26.dp),
                                    tint = LocalTvSurfaces.current.secondaryText)
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                item.name,
                                style = tvTextStyle(16.5f, 22f, FontWeight.Medium),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                sourceTag,
                                style = tvTextStyle(13, 18),
                                color = if (item.mediaDownload) MaterialTheme.colorScheme.primary else LocalTvSurfaces.current.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "$sizeText · ${item.downloadLabel()}$percent",
                                style = tvTextStyle(13, 18),
                                color = LocalTvSurfaces.current.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!item.complete) MediaProgress(fraction, Modifier.fillMaxWidth())
                        }
                        when {
                            item.complete -> TvButton(
                                if (item.type == "video" || item.type == "audio") "播放" else "打开",
                                { model.openDownload(item) },
                                icon = Art.drawable.fileway_ic_play_arrow,
                            )
                            item.active -> TvButton("暂停", { model.downloads.pause(item) }, enabled = !state.busy)
                            else -> TvButton("继续", { model.downloads.resume(item) }, enabled = !state.busy)
                        }
                        TvButton("删除", { deleteCandidate = item }, enabled = !state.busy)
                    }
                }
            }
        }
        if (visible && feedback != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                feedback,
                Modifier.weight(1f),
                color = if (state.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                style = tvTextStyle(15, 21),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TvToolbarAction("关闭提示", Art.drawable.fileway_ic_close, { visible = false })
        }
    }

    if (!LocalTvInteractive.current) return
    candidate?.let { item ->
        TvPanel("删除下载", { deleteCandidate = null }) {
            Text("将删除「${item.name}」的本机文件和下载记录，服务器原文件保留。", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton("取消", { deleteCandidate = null })
                TvButton("确认删除", {
                    model.downloads.remove(item, deleteFile = true)
                    deleteCandidate = null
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
