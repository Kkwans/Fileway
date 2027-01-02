package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import coil3.request.crossfade
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.LocalTvLayout
import io.github.kkwans.fileway.tv.FullRowVisibility
import io.github.kkwans.fileway.tv.TvRibbonAction
import io.github.kkwans.fileway.tv.LocalTvMotion
import io.github.kkwans.fileway.tv.TvLoadingSkeleton
import io.github.kkwans.fileway.tv.TvLoadingLabel
import io.github.kkwans.fileway.tv.delayedBusy
import io.github.kkwans.fileway.tv.TvRibbonColors
import io.github.kkwans.fileway.tv.TvSkeleton
import kotlinx.coroutines.delay

internal fun TvMediaEpisode.progressLabel(): String? =
    progress?.takeIf { it.isFinite() && it > 0f && it <= 1f }?.let { "${(it * 100).toInt()}%" }

internal fun TvMediaDetailState.needsEpisodeSkeleton(moreEpisodes: Boolean = false) =
    episodes.isEmpty() && episodesError == null && seasonsError == null && error == null &&
        (loading || seasonsLoading || episodesLoading || moreEpisodes && !episodesPaused ||
            selectedSeasonId == null && seasonsHasMore && !seasonsPaused)

/** A stale or inaccessible target must never select an unrelated episode by position. */
internal fun episodePreviewIndex(episodes: List<TvMediaEpisode>, target: String?, remembered: String?): Int {
    if (target != null) episodes.indexOfFirst { it.id == target }.takeIf { it >= 0 }?.let { return it }
    if (remembered != null) episodes.indexOfFirst { it.id == remembered }.takeIf { it >= 0 }?.let { return it }
    return episodes.indexOfFirst { it.canPlay }.coerceAtLeast(0)
}

private data class EpisodePreview(val art: TvMediaArtwork, val painter: Painter)

/** Only a settled preview decodes a larger still. The last image can bridge a load only while
 * that exact scoped request is still present in this season. Keep one painter, never a chain
 * of crossfades or two full-screen Compose trees. */
@Composable
private fun EpisodeBackdrop(state: TvMediaDetailState, still: TvMediaArtwork?, loader: ImageLoader, modifier: Modifier) {
    val motion = LocalTvMotion.current
    val item = state.item
    if (motion.lite || still == null || still == item.backdrop) {
        DetailBackdrop(item, loader, modifier)
        return
    }
    val layout = LocalTvLayout.current
    val density = LocalDensity.current
    val context = LocalContext.current
    val width = with(density) { layout.width.roundToPx().coerceIn(1, 1280) }
    val height = with(density) { layout.height.roundToPx().coerceIn(1, 720) }
    val fadeMillis = if (motion.fade) motion.duration(175) else 0
    key(state.scopeKey, item.id, state.selectedSeasonId) {
        var previous by remember { mutableStateOf<EpisodePreview?>(null) }
        var settled by remember { mutableStateOf(still) }
        val allowed = remember(state.episodes) { state.episodes.mapNotNullTo(hashSetOf()) { it.still } }
        LaunchedEffect(still) {
            if (still != settled) {
                delay(150)
                settled = still
            }
        }
        val target = settled.takeIf { it in allowed } ?: still
        val placeholder = previous?.takeIf { it.art != target && it.art in allowed }?.painter
        val request = remember(target, width, height, fadeMillis) {
            target.request.newBuilder().size(width, height).crossfade(fadeMillis).build()
        }
        var failed by remember(request) { mutableStateOf(false) }
        if (failed) DetailBackdrop(item, loader, modifier)
        else DetailBackdrop(item, loader, modifier) {
            key(request) {
                AsyncImage(model = request, imageLoader = loader, contentDescription = null,
                    modifier = Modifier.matchParentSize().offset(y = (-22).dp), contentScale = ContentScale.Crop,
                    placeholder = placeholder, onError = { previous = null; failed = true }, onSuccess = {
                        previous = EpisodePreview(target, it.result.image.asPainter(context))
                    })
            }
        }
    }
}

// Round in pixels. A fractional slot accumulated over several buttons can expose the next glyph.
internal data class SeasonSlots(val width: Int, val count: Int) {
    val viewport get() = width * count
}

internal fun seasonSlots(available: Int, preferred: Int, items: Int): SeasonSlots {
    val minimum = preferred.coerceIn(1, available.coerceAtLeast(1))
    val count = (available / minimum).coerceAtLeast(1)
    return if (items > count) SeasonSlots(available / count, count)
    else SeasonSlots(minimum, items.coerceAtLeast(1))
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun SeasonStrip(state: TvMediaDetailState, list: LazyListState, onSeason: ((String) -> Unit)?,
    onMore: (() -> Unit)?, modifier: Modifier, retry: (() -> Unit)?, focus: MediaPageFocus, episodeSkeleton: Boolean, fallback: () -> Unit) {
    val binding = LocalTvMediaFocusBinding.current
    val target = binding?.targetId?.takeIf { binding.targetOrigin == "season" }
    val selected = state.seasons.indexOfFirst { it.id == (target ?: state.selectedSeasonId) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val preferred = remember(state.seasons, measurer, density) {
        val widest = state.seasons.maxOfOrNull {
            measurer.measure(it.label, MediaType.action, maxLines = 1).size.width
        } ?: 0
        val moreWidth = measurer.measure("更多季", MediaType.action, maxLines = 1).size.width
        maxOf(widest, moreWidth) + with(density) { 12.dp.roundToPx() * 2 } + 1
    }
    val tail = onMore != null || state.seasonsError != null && retry != null
    val items = state.seasons.size.coerceAtLeast(1) + if (tail) 1 else 0
    val focusedId = remember(list) { mutableStateOf<String?>(null) }
    BoxWithConstraints(modifier) {
        val slots = seasonSlots(constraints.maxWidth, preferred, items)
        LaunchedEffect(selected, list, slots) {
            // Appending a wider season label can change the capacity while focus is ahead of selection.
            val active = focusedId.value?.takeIf { target == null }
            val anchor = if (active != null) state.seasons.indexOfFirst { it.id == active } else selected
            if (anchor < 0) return@LaunchedEffect
            val first = list.firstVisibleItemIndex.coerceIn((anchor - slots.count + 1).coerceAtLeast(0), anchor)
            if (first != list.firstVisibleItemIndex || list.firstVisibleItemScrollOffset != 0) list.scrollToItem(first)
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides FullRowVisibility) {
            SeasonButtons(state, list, onSeason, onMore, retry, focus, fallback, episodeSkeleton, focusedId,
                with(density) { slots.width.toDp() }, with(density) { slots.viewport.toDp() })
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SeasonButtons(state: TvMediaDetailState, list: LazyListState, onSeason: ((String) -> Unit)?,
    onMore: (() -> Unit)?, retry: (() -> Unit)?, focus: MediaPageFocus, fallback: () -> Unit,
    episodeSkeleton: Boolean, focusedId: MutableState<String?>, slot: Dp, viewport: Dp) {
    LazyRow(Modifier.width(viewport).focusGroup(), state = list, verticalAlignment = Alignment.CenterVertically,
        flingBehavior = rememberSnapFlingBehavior(list, SnapPosition.Start)) {
        if (state.seasons.isEmpty()) item("empty", contentType = "heading") {
            Text("选集", Modifier.width(slot), style = MediaType.sectionTitle, color = TvRibbonColors.text)
        }
        items(state.seasons, key = { "season/${it.id}" }, contentType = { "season" }) { season ->
            if (onSeason == null) Text(season.label, Modifier.width(slot).padding(8.dp), style = MediaType.itemTitle,
                color = TvRibbonColors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            else TvRibbonAction({ if (state.selectedSeasonId != season.id) onSeason(season.id) },
                focus.anchor(season.id).width(slot).onFocusChanged {
                    if (it.isFocused) focusedId.value = season.id
                    else if (focusedId.value == season.id) focusedId.value = null
                }.tvMediaReturnFocus(season.id, "season"),
                selected = state.selectedSeasonId == season.id, quiet = true) {
                Text(season.label, style = MediaType.action, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onMore != null || state.seasonsError != null && retry != null) item("more", contentType = "more") {
            fun leave() {
                if (!focus.restore() && state.seasons.lastOrNull()?.let { focus.focus(it.id) } != true) fallback()
            }
            when {
                state.seasonsLoading || state.seasonsError == null && !state.seasonsPaused ->
                    Box(Modifier.width(slot).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                        if (!episodeSkeleton && delayedBusy(true)) TvLoadingLabel("加载中")
                    }
                state.seasonsError != null -> {
                    if (retry != null) MediaQuietAction("重试", { leave(); retry() },
                        Modifier.width(slot).semantics { contentDescription = "重试季列表" })
                }
                onMore != null -> MediaQuietAction("更多季", { leave(); onMore() }, Modifier.width(slot))
            }
        }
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
    onRetrySeasons: (() -> Unit)? = null,
    onCancelJump: (() -> Unit)? = null,
) {
    val safe = LocalTvLayout.current
    val focus = LocalTvMediaFocusBinding.current
    val seasonKey = state.selectedSeasonId.orEmpty()
    val item = state.item
    val episodes = state.episodes
    val seasons = rememberLazyListState()
    val grid = key(seasonKey) { rememberLazyGridState() }
    val seasonFocus = remember(state.scopeKey, item.id) { MediaPageFocus() }
    val episodeFocus = remember(state.scopeKey, item.id, seasonKey) { MediaPageFocus() }
    val mode = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val modeWidth = remember(measurer, density) {
        val label = maxOf(measurer.measure("数字", MediaType.action, maxLines = 1).size.width,
            measurer.measure("卡片", MediaType.action, maxLines = 1).size.width)
        // Quiet action padding, icon and gap, rounded separately as in TvRibbonAction.
        with(density) { (label + 12.dp.roundToPx() * 2 + 20.dp.roundToPx() + 6.dp.roundToPx() + 1).toDp() }
    }
    val total = if (onMoreEpisodes == null && episodes.isNotEmpty() && state.episodesError == null && !state.episodesLoading)
        "共 ${episodes.size} 集" else null
    val compactCount = state.seasons.size <= 2 && !state.seasonsHasMore && state.seasonsError == null
    var numbers by rememberSaveable(state.scopeKey, item.id) { mutableStateOf(false) }
    var jumping by rememberSaveable(state.scopeKey, item.id) { mutableStateOf(false) }
    val anchors = rememberSaveable(state.scopeKey, item.id, saver = mapSaver(
        save = { map: androidx.compose.runtime.snapshots.SnapshotStateMap<String, String> -> map.toMap() },
        restore = { saved -> mutableStateMapOf<String, String>().apply { saved.forEach { (id, value) -> put(id, value as String) } } }
    )) { mutableStateMapOf<String, String>() }
    val target = focus?.targetId?.takeIf { focus.targetOrigin == "episode" || focus.targetOrigin == "episodes-sources" }
    val index = episodePreviewIndex(episodes, target, anchors[seasonKey])
    val preview = episodes.getOrNull(index)
    val skeleton = state.needsEpisodeSkeleton(onMoreEpisodes != null)
    val cold = skeleton && state.seasons.isEmpty()
    SeasonDemand(state, seasons, onMoreSeasons)
    val anchor = target ?: anchors[seasonKey]
    val found = anchor != null && preview?.id == anchor
    LaunchedEffect(seasonKey, numbers, target, episodes.isEmpty(), found) {
        if (episodes.isNotEmpty()) {
            if (target != null && found) anchors[seasonKey] = target
            if (grid.layoutInfo.visibleItemsInfo.none { it.index == index }) grid.scrollToItem(index)
        }
    }
    // Only a previously visited season or an explicit route request can fetch off-screen pages.
    val findAnchor = anchor != null && !found && !state.episodesLoading && state.episodesError == null
    val columns = if (numbers) 4 else 1
    MediaPageDemand(grid, state.episodesPageVersion, state.episodesLoading, state.episodesError,
        state.episodesPaused || jumping || state.jump != null, onMoreEpisodes) {
        findAnchor || episodes.isEmpty() || (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >=
            (episodes.size - columns).coerceAtLeast(0)
    }
    Box(modifier.fillMaxSize().background(LocalMediaColors.current.canvas)) {
        if (cold) TvLoadingSkeleton(TvSkeleton.EPISODES, Modifier.matchParentSize())
        else EpisodeBackdrop(state, preview?.still, imageLoader, Modifier.matchParentSize())
        Column(Modifier.fillMaxSize().padding(start = safe.horizontal, end = safe.horizontal,
            top = safe.vertical - 4.dp, bottom = safe.vertical), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DetailBackButton("返回作品详情", onBack,
                    Modifier.offset(x = (-4).dp).focusRequester(back).tvMediaReturnFocus(item.id, "episodes-back"))
                Text(item.title, Modifier.weight(1f), style = MediaType.sectionTitle, color = TvRibbonColors.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!compactCount && total != null && safe.contentWidth < 630.dp)
                    Text(total, style = MediaType.secondary, color = TvRibbonColors.secondary, maxLines = 1)
                if (onJumpEpisode != null) MediaQuietAction("跳集", { jumping = true },
                    enabled = state.selectedSeasonId != null && !state.episodesLoading, icon = Art.drawable.fileway_ic_skip_next)
                if (preview != null && onEpisodeOptions != null) MediaAction("查看片源", {
                    focus?.onOpen?.invoke(preview.id, "episodes-sources")
                    onEpisodeOptions(preview.id)
                }, Modifier.tvMediaReturnFocus(preview.id, "episodes-sources"), icon = Art.drawable.fileway_ic_high_quality)
            }
            if (cold) return@Column
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (safe.contentWidth >= 630.dp) Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomStart) {
                    if (preview != null) Column(Modifier.widthIn(max = 400.dp).padding(bottom = 34.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(listOfNotNull(state.seasons.firstOrNull { it.id == seasonKey }?.label,
                            preview.numberLabel, total.takeUnless { compactCount }, preview.extentLabel, preview.progressLabel())
                            .filter(String::isNotBlank).distinct().joinToString("   ·   "),
                            style = MediaType.itemTitle, color = LocalMediaColors.current.accent)
                        Text(preview.displayTitle().removePrefix(preview.numberLabel + " · "),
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
                    Row(Modifier.heightIn(min = 48.dp).onPreviewKeyEvent {
                        it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown &&
                            preview != null && episodeFocus.focus(preview.id)
                    }, verticalAlignment = Alignment.CenterVertically) {
                        SeasonStrip(state, seasons, onSeason, onMoreSeasons, Modifier.weight(1f),
                            onRetrySeasons, seasonFocus, skeleton) { if (state.seasons.isEmpty()) back.requestFocus() else mode.requestFocus() }
                        if (compactCount && total != null)
                            Text(total, style = MediaType.secondary, color = TvRibbonColors.secondary, maxLines = 1)
                        Spacer(Modifier.width(8.dp))
                        MediaQuietAction(if (numbers) "卡片" else "数字", {
                            if (preview != null) grid.requestScrollToItem(index)
                            numbers = !numbers
                        }, Modifier.width(modeWidth).focusRequester(mode),
                            icon = if (numbers) Art.drawable.fileway_ic_layout_list else Art.drawable.fileway_ic_layout_compact)
                    }
                    if (state.seasonsError != null) Text(state.seasonsError, Modifier.padding(horizontal = 5.dp),
                        style = MediaType.secondary, color = TvRibbonColors.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    LazyVerticalGrid(GridCells.Fixed(columns), state = grid,
                        modifier = Modifier.fillMaxWidth().weight(1f).focusGroup(),
                        contentPadding = PaddingValues(start = 5.dp, end = 5.dp, top = 5.dp, bottom = safe.vertical + 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(11.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (skeleton) items(if (numbers) 16 else 4, key = { "placeholder/$it" },
                            contentType = { "episode-placeholder" }) { index ->
                            if (numbers) {
                                Box(Modifier.fillMaxWidth().height(57.dp).background(TvRibbonColors.surface, MediaLayout.shape),
                                    contentAlignment = Alignment.Center) {
                                    if (index == 0 && delayedBusy(true)) TvLoadingLabel("加载中")
                                }
                            } else Row(Modifier.fillMaxWidth().padding(5.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Spacer(Modifier.width(119.dp).aspectRatio(16f / 9f).background(TvRibbonColors.surface, MediaLayout.shape))
                                if (index == 0 && delayedBusy(true)) TvLoadingLabel("正在加载", Modifier.weight(1f))
                                else Spacer(Modifier.fillMaxWidth(.65f).height(12.dp).background(TvRibbonColors.surface, CircleShape))
                            }
                        }
                        itemsIndexed(episodes, key = { _, ep -> ep.id }, contentType = { _, _ -> if (numbers) "number" else "episode" }) { i, episode ->
                            val title = episode.displayTitle()
                            val meta = listOfNotNull(episode.statusLabel(), episode.extentLabel).joinToString(" · ")
                            val playable = onEpisode != null && episode.canPlay
                            MediaSurface({
                                focus?.onOpen?.invoke(episode.id, "episode")
                                if (playable) onEpisode?.invoke(episode.id) else onEpisodeOptions?.invoke(episode.id)
                            }, episodeFocus.anchor(episode.id).fillMaxWidth()
                                .then(if (numbers) episodeFocus.vertical(i, columns, episodes.size) { episodes[it].id } else Modifier)
                                .onFocusChanged { if (it.isFocused) anchors[seasonKey] = episode.id }
                                .tvMediaReturnFocus(episode.id, "episode").semantics {
                                    contentDescription = if (meta.isEmpty()) title else "$title，$meta"
                                },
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
                                        TvEpisodeCover(episode, imageLoader, Modifier.fillMaxSize(), workBackdrop = item.backdrop)
                                        MediaProgress(episode.progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(title, style = MediaType.itemTitle, color = TvRibbonColors.text,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (meta.isNotBlank()) Text(meta, style = MediaType.secondary,
                                            color = TvRibbonColors.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        if (!skeleton && (state.episodesLoading || state.episodesError != null || onMoreEpisodes != null))
                            item("more", contentType = "more", span = { GridItemSpan(maxLineSpan) }) {
                                MediaPageTail("正在加载剧集", state.episodesError, state.episodesLoading, state.episodesPaused,
                                    onRetryEpisodes, onMoreEpisodes, {
                                        if (!episodeFocus.restore() && !seasonFocus.restore()) mode.requestFocus()
                                    }, Modifier.fillMaxWidth())
                        }
                        if (episodes.isEmpty() && !skeleton && state.seasonsError == null && state.episodesError == null &&
                            onMoreEpisodes == null && !(state.selectedSeasonId == null && state.seasonsHasMore))
                            item("empty", contentType = "message", span = { GridItemSpan(maxLineSpan) }) {
                                Text("这一季尚未收录剧集。", style = MediaType.body, color = TvRibbonColors.secondary)
                            }
                    }
                }
            }
        }
    }
    if (jumping && onJumpEpisode != null)
        TvEpisodeJumpDialog(state.jump, onCancelJump, { jumping = false }, onJumpEpisode)
}
