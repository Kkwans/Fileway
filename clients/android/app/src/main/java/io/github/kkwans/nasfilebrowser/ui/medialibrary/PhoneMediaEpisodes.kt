package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.ui.FileOperationSheet

private data class SeasonEpisodes(val season: String?, val section: MediaSection<MediaEpisode>, val numbers: Boolean)

private fun shortEpisodeNumber(label: String): String {
    val cleaned = label.trim()
        .removePrefix("第")
        .removeSuffix("集")
        .trim()
    return cleaned.ifBlank { label.trim() }
}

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
                    Box(Modifier.width(22.dp).height(3.dp).clip(RoundedCornerShape(2.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent))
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
                val cardWidth = if (maxWidth >= 600.dp) {
                    (maxWidth * 0.34f).coerceIn(216.dp, 260.dp)
                } else {
                    (maxWidth * 0.58f).coerceIn(196.dp, 232.dp)
                }
                LazyRow(
                    state = scroll,
                    contentPadding = PaddingValues(horizontal = inset),
                    horizontalArrangement = Arrangement.spacedBy(if (snapshot.numbers) 10.dp else 12.dp),
                ) {
                    items(section.entries, key = { it.id }) { episode ->
                        val enabled = !state.busy && snapshot.season == state.selectedSeason &&
                            (episode.playable || state.canSelectEpisodeSources || state.canOpenEpisodeDetails)
                        if (snapshot.numbers) {
                            EpisodeNumberTile(
                                episode = episode,
                                enabled = enabled,
                                modifier = Modifier.width(56.dp).height(48.dp),
                                onClick = { action(episodeAction(episode, state)) },
                            )
                        } else {
                            Surface(
                                onClick = { action(episodeAction(episode, state)) },
                                enabled = enabled,
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                modifier = Modifier.width(cardWidth),
                            ) {
                                Column {
                                    EpisodeThumbnail(
                                        episode = episode,
                                        loader = loader,
                                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                                        rounded = false,
                                    )
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = phoneMediaEpisodeTitle(episode.numberLabel, episode.title),
                                            style = PhoneDetailType.item.copy(fontWeight = FontWeight.SemiBold),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        episode.overview?.takeIf(String::isNotBlank)?.let {
                                            Text(
                                                text = it,
                                                style = PhoneDetailType.metadata,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (!episode.playable) {
                                            episode.unavailableReason?.let {
                                                Text(
                                                    text = it,
                                                    style = PhoneDetailType.metadata,
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (section.loading) item(key = "loading") {
                        Box(Modifier.width(cardWidth).aspectRatio(16f / 9f), contentAlignment = Alignment.Center) {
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

@Composable private fun EpisodeNumberTile(
    episode: MediaEpisode,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val progress = episode.progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    val inProgress = progress != null && progress > 0.02f && progress < 0.92f
    val watched = progress != null && progress >= 0.92f
    val containerColor = when {
        inProgress -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        watched -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (inProgress) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }
    val textColor = when {
        inProgress -> MaterialTheme.colorScheme.primary
        watched -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    val shape = RoundedCornerShape(10.dp)
    Surface(
        modifier = modifier
            .clip(shape)
            .combinedClickable(
                enabled = enabled,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .semantics { contentDescription = "${episode.numberLabel}，${episode.title}" },
        shape = shape,
        color = containerColor,
        border = BorderStroke(0.75.dp, borderColor),
    ) {
        Box(Modifier.fillMaxSize()) {
            Text(
                text = shortEpisodeNumber(episode.numberLabel),
                style = phoneMediaTextStyle(15, 20, if (inProgress) FontWeight.SemiBold else FontWeight.Medium, tabularNumerals = true),
                color = textColor,
                maxLines = 1,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 4.dp),
            )
            if (progress != null && progress > 0.01f) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(progress)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
    }
}

@Composable private fun EpisodeThumbnail(
    episode: MediaEpisode,
    loader: ImageLoader,
    modifier: Modifier,
    rounded: Boolean = true,
) {
    val progress = episode.progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    Box(modifier.then(if (rounded) Modifier.clip(RoundedCornerShape(10.dp)) else Modifier)) {
        MediaImage(episode.image, loader, Modifier.matchParentSize(), framed = false)
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(36.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)))),
        )
        Surface(
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 7.dp, bottom = 7.dp),
            shape = RoundedCornerShape(5.dp),
            color = Color.Black.copy(alpha = 0.62f),
        ) {
            Text(
                text = episode.numberLabel.trim(),
                color = Color.White,
                fontSize = 10.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        if (progress != null && progress > 0.02f) {
            val statusText = if (progress >= 0.92f) "已看" else "${(progress * 100).toInt()}%"
            Surface(
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 7.dp, bottom = 7.dp),
                shape = RoundedCornerShape(5.dp),
                color = if (progress >= 0.92f) Color.Black.copy(alpha = 0.62f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.88f),
            ) {
                Text(
                    text = statusText,
                    color = Color.White,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color.White.copy(alpha = 0.24f)),
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress)
                        .background(MaterialTheme.colorScheme.primary),
                )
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
        val canMore = state.canOpenEpisodeDetails || state.canSelectEpisodeSources
        FileOperationSheet("选集", onDismiss, stableHeight = holdHeight,
            headerDetail = if (!state.episodes.hasMore && episodes.isNotEmpty()) "共 ${episodes.size} 集" else null,
            headerActions = {
                listOf(false to R.drawable.media_ic_list, true to R.drawable.media_ic_squares_four).forEach { (value, icon) ->
                    IconButton({ mode(value) }, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (grid == value) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else Color.Transparent)
                        .semantics { selected = grid == value }) {
                        PhoneMediaIcon(icon, if (value) "数字选集" else "详细列表", Modifier.size(20.dp),
                            tint = if (grid == value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }) {
            PhoneMediaSeasonTabs(state, action)
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            if (grid) LazyVerticalGrid(GridCells.Adaptive(58.dp * fontScale), state = numbers,
                modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp).weight(1f, fill = false),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 12.dp)) {
                items(episodes, key = { it.id }) { episode ->
                    EpisodeNumberTile(
                        episode = episode,
                        enabled = !state.busy && (episode.playable || canMore),
                        modifier = Modifier.height(50.dp),
                        onClick = { onAnchor(episode.id); action(episodeAction(episode, state)); onDismiss() },
                        onLongClick = if (canMore) ({ more = episode }) else null,
                    )
                }
                if (state.episodes.loading) item(span = { GridItemSpan(maxLineSpan) }) { PhoneDetailLoading("正在读取剧集") }
                state.episodes.problem?.let { issue -> item(span = { GridItemSpan(maxLineSpan) }) {
                    MediaProblemCard(issue, { action(PhoneMediaAction.Retry("episodes")) }) } }
            } else LazyColumn(state = list, modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp).weight(1f, fill = false),
                contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(episodes, key = { it.id }) { episode ->
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val thumbnailWidth = if (maxWidth >= 460.dp) 164.dp else (maxWidth * 0.38f).coerceIn(112.dp, 144.dp)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).combinedClickable(
                                enabled = !state.busy && (episode.playable || canMore),
                                onClick = { onAnchor(episode.id); action(episodeAction(episode, state)); onDismiss() },
                                onLongClickLabel = "剧集操作",
                                onLongClick = if (canMore) ({ more = episode }) else null,
                            ),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                EpisodeThumbnail(episode, loader, Modifier.width(thumbnailWidth).aspectRatio(16f / 9f))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = phoneMediaEpisodeTitle(episode.numberLabel, episode.title),
                                        style = PhoneDetailType.item.copy(fontWeight = FontWeight.SemiBold),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (episode.subtitle.isNotBlank()) {
                                        Text(
                                            text = episode.subtitle,
                                            style = PhoneDetailType.metadata,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    episode.overview?.takeIf(String::isNotBlank)?.let {
                                        Text(
                                            text = it,
                                            style = PhoneDetailType.metadata,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (!episode.playable) {
                                        episode.unavailableReason?.let {
                                            Text(
                                                text = it,
                                                style = PhoneDetailType.metadata,
                                                color = MaterialTheme.colorScheme.error,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                                if (canMore) {
                                    IconButton(
                                        onClick = { more = episode },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        PhoneMediaIcon(R.drawable.ic_more_vert, "更多操作", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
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
