package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.ui.FileOperationSheet

private data class SeasonEpisodes(val season: String?, val section: MediaSection<MediaEpisode>, val numbers: Boolean)

@Composable internal fun PhoneMediaSeasonTabs(state: PhoneMediaDetailState, action: (PhoneMediaAction) -> Unit,
    modifier: Modifier = Modifier) {
    if (state.seasons.isEmpty() && !state.seasonsHasMore && !state.seasonsLoading && state.seasonsProblem == null) return
    val scroll = rememberLazyListState()
    LaunchedEffect(scroll, state.seasonsHasMore, state.seasonsLoading, state.seasonsProblem) {
        if (state.seasonsHasMore && !state.seasonsLoading && state.seasonsProblem == null) snapshotFlow {
            (scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) to scroll.layoutInfo.totalItemsCount
        }.collect { (last, count) -> if (count > 0 && last >= count - 3) action(PhoneMediaAction.LoadMore("seasons")) }
    }
    Column(modifier) {
        LazyRow(state = scroll, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            items(state.seasons, key = { it.id }) { season ->
                val selected = state.selectedSeason == season.id
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TextButton({ if (!selected) action(PhoneMediaAction.SelectSeason(season.id)) },
                        Modifier.heightIn(min = 44.dp).semantics { this.selected = selected },
                        contentPadding = PaddingValues(horizontal = 2.dp)) {
                        Text(season.label, style = phoneMediaTextStyle(15, 22, if (selected) FontWeight.SemiBold else FontWeight.Medium),
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Box(Modifier.width(20.dp).height(3.dp).clip(RoundedCornerShape(2.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent))
                }
            }
        }
        state.seasonsProblem?.let { MediaProblemCard(it, { action(PhoneMediaAction.Retry("seasons")) }) }
        if (state.seasonsLoading) PhoneDetailLoading("正在读取季信息")
        if (state.seasons.isEmpty() && state.seasonsHasMore && !state.seasonsLoading && state.seasonsProblem == null)
            TextButton({ action(PhoneMediaAction.LoadMore("seasons")) }) { Text("继续读取季信息") }
    }
}

@Composable internal fun PhoneMediaEpisodeRail(state: PhoneMediaDetailState, loader: ImageLoader,
    action: (PhoneMediaAction) -> Unit, inset: Dp, numbers: Boolean = false) {
    AnimatedContent(SeasonEpisodes(state.selectedSeason, state.episodes, numbers),
        contentKey = { it.season to it.numbers }, label = "切换季与选集布局",
        transitionSpec = { (fadeIn(tween(180)) + slideInHorizontally(tween(220)) { it / 14 }) togetherWith
            (fadeOut(tween(100)) + slideOutHorizontally(tween(180)) { -it / 14 }) }) { snapshot ->
        val section = snapshot.section
        val scroll = rememberLazyListState()
        LaunchedEffect(scroll, section.hasMore, section.loading, section.problem, snapshot.season) {
            if (section.hasMore && !section.loading && section.problem == null) snapshotFlow {
                (scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) to scroll.layoutInfo.totalItemsCount
            }.collect { (last, count) -> if (count > 0 && last >= count - 3 && snapshot.season == state.selectedSeason)
                action(PhoneMediaAction.LoadMore("episodes")) }
        }
        Column {
            if (section.entries.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
                val width = (maxWidth * .35f).coerceIn(128.dp, 200.dp)
                LazyRow(state = scroll, contentPadding = PaddingValues(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(section.entries, key = { it.id }) { episode ->
                        if (snapshot.numbers) {
                            Surface(onClick = { action(episodeAction(episode, state)) },
                                enabled = !state.busy && snapshot.season == state.selectedSeason && (episode.playable || state.canSelectEpisodeSources || state.canOpenEpisodeDetails),
                                modifier = Modifier.width(52.dp).heightIn(min = 48.dp).semantics { contentDescription = "${episode.numberLabel}，${episode.title}" },
                                shape = RoundedCornerShape(PhoneMediaRadius.chip), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                Box(Modifier.padding(6.dp), contentAlignment = Alignment.Center) {
                                    Text(episode.numberLabel.removePrefix("第 ").removeSuffix(" 集"),
                                        style = phoneMediaTextStyle(17, 22, FontWeight.Medium, tabularNumerals = true))
                                }
                            }
                        } else {
                        Column(Modifier.width(width).clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !state.busy && snapshot.season == state.selectedSeason && (episode.playable || state.canSelectEpisodeSources || state.canOpenEpisodeDetails)) {
                                action(episodeAction(episode, state))
                            }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            EpisodeThumbnail(episode, loader, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                            Text(phoneMediaEpisodeTitle(episode.numberLabel, episode.title), style = PhoneDetailType.item,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            episode.overview?.takeIf(String::isNotBlank)?.let { Text(it, style = PhoneDetailType.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                            if (!episode.playable) episode.unavailableReason?.let { Text(it, style = PhoneDetailType.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        }
                    }
                    if (section.loading) item(key = "loading") {
                        Box(Modifier.width(width).aspectRatio(16f / 9f), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }
                }
            }
            if (section.loading && section.entries.isEmpty()) PhoneDetailLoading("正在读取剧集", Modifier.padding(horizontal = inset))
            section.problem?.let { MediaProblemCard(it, { action(PhoneMediaAction.Retry("episodes")) }, Modifier.padding(horizontal = inset)) }
            if (section.entries.isEmpty() && !section.hasMore && !section.loading && section.problem == null) Text("本季暂无剧集",
                Modifier.padding(horizontal = inset, vertical = 8.dp), style = PhoneDetailType.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (section.entries.isEmpty() && section.hasMore && !section.loading && section.problem == null)
                TextButton({ action(PhoneMediaAction.LoadMore("episodes")) }, Modifier.padding(horizontal = inset)) { Text("继续读取剧集") }
        }
    }
}

private fun episodeAction(episode: MediaEpisode, state: PhoneMediaDetailState): PhoneMediaAction = when {
    episode.playable -> PhoneMediaAction.Play(episode.id, kind = MediaTargetKind.EPISODE)
    state.canSelectEpisodeSources -> PhoneMediaAction.Sources(episode.id, MediaTargetKind.EPISODE)
    else -> PhoneMediaAction.OpenItem(episode.id)
}

@Composable private fun EpisodeThumbnail(episode: MediaEpisode, loader: ImageLoader, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(PhoneMediaRadius.poster))) {
        MediaImage(episode.image, loader, Modifier.matchParentSize(), framed = false)
        episode.progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)?.let { progress ->
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = .18f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(MaterialTheme.colorScheme.primary))
            }
        }
    }
}

@Composable internal fun PhoneMediaEpisodePicker(state: PhoneMediaDetailState, loader: ImageLoader,
    action: (PhoneMediaAction) -> Unit, grid: Boolean, onGrid: (Boolean) -> Unit,
    anchor: String?, onAnchor: (String) -> Unit, onDismiss: () -> Unit) {
    key(state.scopeKey, state.id) {
        val episodes = state.episodes.entries
        val initial = episodes.indexOfFirst { it.id == anchor }.coerceAtLeast(0)
        val list = key(state.selectedSeason) { rememberLazyListState(initialFirstVisibleItemIndex = initial) }
        val numbers = key(state.selectedSeason) { rememberLazyGridState(initialFirstVisibleItemIndex = initial) }
        var holdHeight by remember { mutableStateOf(episodes.isNotEmpty()) }
        LaunchedEffect(episodes.isNotEmpty()) { if (episodes.isNotEmpty()) holdHeight = true }
        var pending by remember(state.selectedSeason) { mutableStateOf<Pair<Boolean, Int>?>(null) }
        var more by remember(state.selectedSeason) { mutableStateOf<MediaEpisode?>(null) }
        LaunchedEffect(grid, pending) { pending?.takeIf { it.first == grid }?.let { (_, index) ->
            if (grid) numbers.scrollToItem(index) else list.scrollToItem(index)
            pending = null
        } }
        LaunchedEffect(grid, list, numbers, episodes, state.episodes.hasMore, state.episodes.loading, state.episodes.problem) {
            snapshotFlow { if (grid) numbers.firstVisibleItemIndex to (numbers.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1)
                else list.firstVisibleItemIndex to (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) }.collect { (first, last) ->
                episodes.getOrNull(first)?.let { onAnchor(it.id) }
                if (last >= 0 && last >= episodes.size - 3 && state.episodes.hasMore && !state.episodes.loading && state.episodes.problem == null)
                    action(PhoneMediaAction.LoadMore("episodes"))
            }
        }
        fun mode(value: Boolean) { if (value != grid) {
            pending = value to if (grid) numbers.firstVisibleItemIndex else list.firstVisibleItemIndex
            onGrid(value)
        } }
        FileOperationSheet("选集", onDismiss, stableHeight = holdHeight,
            headerDetail = if (!state.episodes.hasMore && episodes.isNotEmpty()) "共${episodes.size}集" else null,
            headerActions = {
                listOf(false to R.drawable.media_ic_list, true to R.drawable.media_ic_squares_four).forEach { (value, icon) ->
                    IconButton({ mode(value) }, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (grid == value) MaterialTheme.colorScheme.surfaceContainerHigh else androidx.compose.ui.graphics.Color.Transparent)
                        .semantics { selected = grid == value }) {
                        PhoneMediaIcon(icon, if (value) "数字选集" else "详细列表", Modifier.size(22.dp),
                            tint = if (grid == value) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }) {
            PhoneMediaSeasonTabs(state, action)
            val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            if (grid) LazyVerticalGrid(GridCells.Adaptive(48.dp * fontScale), state = numbers,
                modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp).weight(1f, fill = false),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 12.dp)) {
                items(episodes, key = { it.id }) { episode ->
                    Surface(onClick = { onAnchor(episode.id); action(episodeAction(episode, state)); onDismiss() },
                        enabled = !state.busy && (episode.playable || state.canSelectEpisodeSources || state.canOpenEpisodeDetails),
                        modifier = Modifier.heightIn(min = 52.dp).semantics { contentDescription = "${episode.numberLabel}，${episode.title}" },
                        shape = RoundedCornerShape(5.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(6.dp)) {
                            Text(episode.numberLabel.removePrefix("第 ").removeSuffix(" 集"), style = phoneMediaTextStyle(20, 28))
                        }
                    }
                }
                if (state.episodes.loading) item(span = { GridItemSpan(maxLineSpan) }) { PhoneDetailLoading("正在读取剧集") }
                state.episodes.problem?.let { issue -> item(span = { GridItemSpan(maxLineSpan) }) {
                    MediaProblemCard(issue, { action(PhoneMediaAction.Retry("episodes")) }) } }
            } else LazyColumn(state = list, modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp).weight(1f, fill = false),
                contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                items(episodes, key = { it.id }) { episode ->
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val thumbnailWidth = (maxWidth * .39f).coerceIn(72.dp, 160.dp)
                    Row(Modifier.fillMaxWidth().combinedClickable(
                        enabled = !state.busy && (episode.playable || state.canSelectEpisodeSources || state.canOpenEpisodeDetails),
                        onClick = { onAnchor(episode.id); action(episodeAction(episode, state)); onDismiss() },
                        onLongClickLabel = "剧集操作", onLongClick = if (state.canOpenEpisodeDetails || state.canSelectEpisodeSources) ({ more = episode }) else null),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                        EpisodeThumbnail(episode, loader, Modifier.width(thumbnailWidth).aspectRatio(16f / 9f))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(phoneMediaEpisodeTitle(episode.numberLabel, episode.title), style = PhoneDetailType.item, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (episode.subtitle.isNotBlank()) Text(episode.subtitle, style = PhoneDetailType.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            episode.overview?.takeIf(String::isNotBlank)?.let { Text(it, style = PhoneDetailType.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                            episode.progress?.let { Text("已看 ${(it.coerceIn(0f, 1f) * 100).toInt()}%", style = PhoneDetailType.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            if (!episode.playable) episode.unavailableReason?.let { Text(it, style = PhoneDetailType.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                    }
                }
                if (state.episodes.loading) item { PhoneDetailLoading("正在读取剧集") }
                state.episodes.problem?.let { issue -> item { MediaProblemCard(issue, { action(PhoneMediaAction.Retry("episodes")) }) } }
            }
            if (episodes.isEmpty() && !state.episodes.hasMore && !state.episodes.loading && state.episodes.problem == null)
                Text("本季暂无剧集", Modifier.padding(vertical = 16.dp), style = PhoneDetailType.metadata)
            if (episodes.isEmpty() && state.episodes.hasMore && !state.episodes.loading && state.episodes.problem == null)
                TextButton({ action(PhoneMediaAction.LoadMore("episodes")) }) { Text("继续读取剧集") }
        }
        more?.let { episode -> FileOperationSheet(episode.numberLabel, { more = null }) {
            if (state.canOpenEpisodeDetails) PhoneMediaMenuItem("单集详情", { more = null; onDismiss(); action(PhoneMediaAction.OpenItem(episode.id)) }, R.drawable.media_ic_info)
            if (state.canSelectEpisodeSources) PhoneMediaMenuItem("文件源", { more = null; onDismiss(); action(PhoneMediaAction.Sources(episode.id, MediaTargetKind.EPISODE)) }, R.drawable.media_ic_folder_simple)
        } }
    }
}
