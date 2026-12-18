package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.LocalTvLayout
import io.github.kkwans.fileway.tv.LocalTvMotion
import io.github.kkwans.fileway.tv.TvLoadingSkeleton
import io.github.kkwans.fileway.tv.TvRibbonColors
import io.github.kkwans.fileway.tv.TvSkeleton
import kotlinx.coroutines.delay

internal fun TvMediaEpisode.progressLabel(): String? =
    progress?.takeIf { it.isFinite() && it > 0f && it <= 1f }?.let { "${(it * 100).toInt()}%" }

/** A stale or inaccessible target must never select an unrelated episode by position. */
internal fun episodePreviewIndex(episodes: List<TvMediaEpisode>, target: String?, remembered: String?): Int {
    if (target != null) episodes.indexOfFirst { it.id == target }.takeIf { it >= 0 }?.let { return it }
    if (remembered != null) episodes.indexOfFirst { it.id == remembered }.takeIf { it >= 0 }?.let { return it }
    return episodes.indexOfFirst { it.canPlay }.coerceAtLeast(0)
}

@Composable
internal fun SeasonStrip(state: TvMediaDetailState, list: LazyListState, onSeason: ((String) -> Unit)?,
    onMore: (() -> Unit)?, modifier: Modifier) {
    val selected = state.seasons.indexOfFirst { it.id == state.selectedSeasonId }
    LaunchedEffect(selected, list) {
        if (selected >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == selected }) list.scrollToItem(selected)
    }
    LazyRow(modifier.focusGroup(), state = list, verticalAlignment = Alignment.CenterVertically) {
        if (state.seasons.isEmpty()) item { Text("选集", style = MediaType.sectionTitle, color = TvRibbonColors.text) }
        items(state.seasons, key = { it.id }) { season ->
            if (onSeason == null) Text(season.label, Modifier.padding(8.dp), style = MediaType.itemTitle, color = TvRibbonColors.secondary)
            else MediaQuietAction(season.label, { if (state.selectedSeasonId != season.id) onSeason(season.id) },
                Modifier.tvMediaReturnFocus(season.id, "season"), selected = state.selectedSeasonId == season.id)
        }
        if (onMore != null) item { MediaQuietAction("更多季", onMore, enabled = !state.seasonsLoading) }
    }
}

@Composable
fun TvMediaEpisodes(
    state: TvMediaDetailState,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onSeason: ((String) -> Unit)? = null,
    onMoreSeasons: (() -> Unit)? = null,
    onEpisode: ((String) -> Unit)? = null,
    onEpisodeOptions: ((String) -> Unit)? = null,
    onMoreEpisodes: (() -> Unit)? = null,
    onJumpEpisode: ((Int) -> Unit)? = null,
    onRetryEpisodes: (() -> Unit)? = null,
) {
    val safe = LocalTvLayout.current
    val motion = LocalTvMotion.current
    val focus = LocalTvMediaFocusBinding.current
    val seasonKey = state.selectedSeasonId.orEmpty()
    val item = state.item
    val episodes = state.episodes
    val seasons = rememberLazyListState()
    val grid = rememberLazyGridState()
    var numbers by rememberSaveable(state.scopeKey, item.id) { mutableStateOf(false) }
    var jumping by rememberSaveable(state.scopeKey, item.id) { mutableStateOf(false) }
    val anchors = rememberSaveable(state.scopeKey, item.id, saver = mapSaver(
        save = { map: androidx.compose.runtime.snapshots.SnapshotStateMap<String, String> -> map.toMap() },
        restore = { saved -> mutableStateMapOf<String, String>().apply { saved.forEach { (id, value) -> put(id, value as String) } } }
    )) { mutableStateMapOf<String, String>() }
    val target = focus?.targetId?.takeIf { focus.targetOrigin == "episode" || focus.targetOrigin == "episodes-sources" }
    val index = episodePreviewIndex(episodes, target, anchors[seasonKey])
    val preview = episodes.getOrNull(index)
    val cold = episodes.isEmpty() && state.seasons.isEmpty() && (state.episodesLoading || state.seasonsLoading) && state.episodesError == null
    TvMediaRowLoadMore(seasons, state.seasonsHasMore, state.seasonsLoading, state.seasonsError, onMoreSeasons,
        empty = state.seasons.isEmpty())
    val anchor = target ?: anchors[seasonKey]
    val found = anchor != null && preview?.id == anchor
    LaunchedEffect(seasonKey, numbers, target, episodes.isEmpty(), found) {
        if (episodes.isNotEmpty()) {
            if (target != null && found) anchors[seasonKey] = target
            if (grid.layoutInfo.visibleItemsInfo.none { it.index == index }) grid.scrollToItem(index)
        }
    }
    val load by rememberUpdatedState(onMoreEpisodes)
    // Only a previously visited season or an explicit route request can fetch off-screen pages.
    val findAnchor = anchor != null && !found && !state.episodesLoading && state.episodesError == null
    LaunchedEffect(grid, state.episodesLoading, state.episodesError, onMoreEpisodes != null, episodes.size, findAnchor, seasonKey) {
        if (state.episodesLoading || state.episodesError != null || onMoreEpisodes == null) return@LaunchedEffect
        if (findAnchor) {
            load?.invoke()
            return@LaunchedEffect
        }
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.any { it.key == "more" } }
            .collect { if (it) load?.invoke() }
    }
    Box(modifier.fillMaxSize().background(TvRibbonColors.background)) {
        val candidate = preview?.still ?: item.backdrop
        var shown by remember(state.scopeKey, item.id, seasonKey) { mutableStateOf(candidate) }
        LaunchedEffect(candidate) {
            if (candidate != shown) {
                if (candidate != null) delay(72)
                shown = candidate
            }
        }
        if (cold) TvLoadingSkeleton(TvSkeleton.EPISODES, Modifier.matchParentSize())
        else if (motion.fade) Crossfade(shown, Modifier.matchParentSize(), tween(motion.duration(210)), label = "episode-art") {
            DetailBackdrop(item.copy(backdrop = it), imageLoader, Modifier.fillMaxSize())
        } else DetailBackdrop(item.copy(backdrop = shown), imageLoader, Modifier.matchParentSize())
        Column(Modifier.fillMaxSize().padding(start = safe.horizontal, end = safe.horizontal,
            top = safe.vertical - 4.dp, bottom = safe.vertical), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DetailBackButton("返回作品详情", onBack,
                    Modifier.offset(x = (-4).dp).tvMediaReturnFocus(item.id, "episodes-back"))
                Text(item.title, Modifier.weight(1f), style = MediaType.sectionTitle, color = TvRibbonColors.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (onJumpEpisode != null) MediaQuietAction("跳集", { jumping = true }, enabled = !state.episodesLoading)
                if (preview != null && onEpisodeOptions != null) MediaAction("切换片源", {
                    focus?.onOpen?.invoke(preview.id, "episodes-sources")
                    onEpisodeOptions(preview.id)
                }, Modifier.tvMediaReturnFocus(preview.id, "episodes-sources"), icon = Art.drawable.fileway_ic_expand_more)
            }
            if (cold) return@Column
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (safe.contentWidth >= 630.dp) Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomStart) {
                    if (preview != null) Column(Modifier.widthIn(max = 400.dp).padding(bottom = 34.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(listOfNotNull(state.seasons.firstOrNull { it.id == seasonKey }?.label,
                            preview.numberLabel, preview.extentLabel, preview.progressLabel())
                            .filter(String::isNotBlank).distinct().joinToString("   ·   "),
                            style = MediaType.itemTitle, color = TvRibbonColors.accent)
                        Text(tvMediaEpisodeTitle(preview.numberLabel, preview.title).removePrefix(preview.numberLabel + " · "),
                            style = MediaType.workTitle, color = TvRibbonColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        (preview.availabilityLabel?.takeIf(String::isNotBlank) ?: preview.overview)?.takeIf(String::isNotBlank)?.let {
                            Text(it, style = MediaType.body, color = TvRibbonColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                val shape = RoundedCornerShape(19.dp)
                Column(Modifier.then(if (safe.contentWidth >= 630.dp) Modifier.width(374.dp) else Modifier.weight(1f))
                    .fillMaxHeight().clip(shape).background(Color(0xEE0A1518)).border(1.dp, Color(0x22FFFFFF), shape)
                    .padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SeasonStrip(state, seasons, onSeason, onMoreSeasons, Modifier.weight(1f))
                        if (onMoreEpisodes == null && episodes.isNotEmpty() && state.episodesError == null && !state.episodesLoading)
                            Text("共 ${episodes.size} 集", style = MediaType.secondary, color = TvRibbonColors.secondary)
                        MediaQuietAction(if (numbers) "卡片" else "数字", { numbers = !numbers })
                    }
                    LazyVerticalGrid(GridCells.Fixed(if (numbers) 4 else 1), state = grid,
                        modifier = Modifier.fillMaxWidth().weight(1f).focusGroup(), contentPadding = PaddingValues(5.dp),
                        horizontalArrangement = Arrangement.spacedBy(11.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(episodes, key = { it.id }) { episode ->
                            val title = tvMediaEpisodeTitle(episode.numberLabel, episode.title)
                            val playable = onEpisode != null && episode.canPlay
                            MediaSurface({
                                focus?.onOpen?.invoke(episode.id, "episode")
                                if (playable) onEpisode?.invoke(episode.id) else onEpisodeOptions?.invoke(episode.id)
                            }, Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) anchors[seasonKey] = episode.id }
                                .tvMediaReturnFocus(episode.id, "episode").semantics { contentDescription = title },
                                enabled = playable || onEpisodeOptions != null,
                                container = if (preview?.id == episode.id || numbers) Color(0xFF203031) else Color.Transparent) {
                                if (numbers) {
                                    Box(Modifier.fillMaxWidth().heightIn(min = 57.dp), contentAlignment = Alignment.Center) {
                                        Text(episode.number?.toString() ?: episode.numberLabel, style = MediaType.sectionTitle,
                                            color = if (playable) TvRibbonColors.text else TvRibbonColors.secondary)
                                        MediaProgress(episode.progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                                    }
                                } else Row(Modifier.fillMaxWidth().padding(5.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Box(Modifier.width(119.dp).aspectRatio(16f / 9f).clip(MediaLayout.shape)) {
                                        MediaArtwork(episode.still, imageLoader, Modifier.fillMaxSize())
                                        MediaProgress(episode.progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(title, style = MediaType.itemTitle, color = TvRibbonColors.text,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        val meta = listOfNotNull(episode.availabilityLabel, episode.progressLabel(), episode.extentLabel)
                                            .filter(String::isNotBlank).joinToString(" · ")
                                        if (meta.isNotBlank()) Text(meta, style = MediaType.secondary, color = TvRibbonColors.secondary)
                                    }
                                }
                            }
                        }
                        if (state.episodesLoading) item(span = { GridItemSpan(maxLineSpan) }) {
                            MediaInlineLoading("正在加载更多剧集…")
                        }
                        if (state.episodesError != null) item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(state.episodesError, style = MediaType.body, color = TvRibbonColors.text)
                        }
                        if (state.episodesError != null && onRetryEpisodes != null) item(span = { GridItemSpan(maxLineSpan) }) {
                            MediaAction("重试", onRetryEpisodes)
                        }
                        if (onMoreEpisodes != null && state.episodesError == null && !state.episodesLoading)
                            item("more", span = { GridItemSpan(maxLineSpan) }) { MediaAction("更多剧集", onMoreEpisodes) }
                        if (episodes.isEmpty() && !state.episodesLoading && !state.seasonsLoading && state.episodesError == null && onMoreEpisodes == null)
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text("这一季尚未收录剧集。", style = MediaType.body, color = TvRibbonColors.secondary)
                            }
                    }
                }
            }
        }
    }
    if (jumping && onJumpEpisode != null) TvEpisodeJumpDialog({ jumping = false }) {
        jumping = false
        onJumpEpisode(it)
    }
}
