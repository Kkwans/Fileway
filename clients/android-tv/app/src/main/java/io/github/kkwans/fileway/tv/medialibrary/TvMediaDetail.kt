package io.github.kkwans.fileway.tv.medialibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Icon
import io.github.kkwans.fileway.tv.LocalTvLayout
import androidx.compose.foundation.basicMarquee
import io.github.kkwans.fileway.tv.LocalTvMotion
import io.github.kkwans.fileway.tv.TvLoadingLabel
import io.github.kkwans.fileway.tv.delayedBusy
import io.github.kkwans.fileway.tv.TvLoadingSkeleton
import io.github.kkwans.fileway.tv.TvRibbonAction
import io.github.kkwans.fileway.tv.TvRibbonColors
import io.github.kkwans.fileway.tv.TvSkeleton
import io.github.kkwans.fileway.tv.LocalTvRibbonDark
import io.github.kkwans.fileway.tv.tvRibbonBackdrop
import io.github.kkwans.fileway.tv.tvTextStyle
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import io.github.kkwans.fileway.tv.LocalTvDisplay
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.data.MediaTechnicalFormatter
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.LocalTvInteractive

// Only mounted actions are valid destinations for the shell's one-shot playback return.
internal val LocalDetailActions = staticCompositionLocalOf<MutableMap<TvMediaFocusTarget, FocusRequester>?> { null }

/** Callbacks express actual granted actions. A missing callback never produces an inert entry. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun TvMediaDetail(
    state: TvMediaDetailState,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onPlay: (() -> Unit)? = null,
    onPlayFromStart: (() -> Unit)? = null,
    onSources: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    onDownloadSeason: (() -> Unit)? = null,
    onDownloadSeries: (() -> Unit)? = null,
    onToggleFavorite: (() -> Unit)? = null,
    onToggleWatched: (() -> Unit)? = null,
    onPerson: ((String) -> Unit)? = null,
    onAllPeople: (() -> Unit)? = null,
    onSeason: ((String) -> Unit)? = null,
    onMoreSeasons: (() -> Unit)? = null,
    onEpisode: ((String) -> Unit)? = null,
    onEpisodeOptions: ((String) -> Unit)? = null,
    onMoreEpisodes: (() -> Unit)? = null,
    onJumpEpisode: ((Int) -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onRetryUserState: (() -> Unit)? = null,
    onRetryEpisodes: (() -> Unit)? = null,
    scrollState: LazyListState = rememberLazyListState(),
    onAllEpisodes: (() -> Unit)? = null,
    onCollection: ((String) -> Unit)? = null,
    onRetrySeasons: (() -> Unit)? = null,
    onCancelJump: (() -> Unit)? = null,
    onAutoMatch: (() -> Unit)? = null,
    onManualMatch: (() -> Unit)? = null,
    fallbackBackdrop: androidx.compose.ui.graphics.ImageBitmap? = null,
) {
    val colors = LocalMediaColors.current
    val focus = LocalTvMediaFocusBinding.current
    var jumpOpen by rememberSaveable(state.scopeKey, state.item.id) { mutableStateOf(false) }
    val seasonListState = rememberLazyListState()
    SeasonDemand(state, seasonListState, onMoreSeasons)
    val seasonFocus = remember(state.scopeKey, state.item.id) { MediaPageFocus() }
    val episodeFocus = remember(state.scopeKey, state.item.id, state.selectedSeasonId) { MediaPageFocus() }
    val episodeListState = key(state.selectedSeasonId) { rememberLazyListState() }
    MediaPageDemand(episodeListState, state.episodesPageVersion, state.episodesLoading, state.episodesError,
        state.episodesPaused || jumpOpen || state.jump != null, onMoreEpisodes) {
        state.episodes.isEmpty() || episodeListState.nearMediaEnd()
    }
    val safe = LocalTvLayout.current
    val motion = LocalTvMotion.current
    val fontScale = LocalDensity.current.fontScale
    val backInset = Modifier.padding(start = safe.horizontal - 4.dp, top = safe.vertical - 4.dp)
    val item = state.item
    val playable = onPlay != null && (item.canPlay || onAllEpisodes != null)
    val selectEpisodes = !playable && onAllEpisodes != null
    val scope = rememberCoroutineScope()
    val hero = remember { FocusRequester() }
    val rememberedActions = LocalDetailActions.current
        ?: remember(state.scopeKey, item.id) { mutableMapOf<TvMediaFocusTarget, FocusRequester>() }
    var lastAction by rememberSaveable(state.scopeKey, item.id) { mutableStateOf("") }
    fun returnToAction() {
        if (rememberedActions[TvMediaFocusTarget(item.id, lastAction)]?.requestFocus() == true) return
        scope.launch {
            if (scrollState.firstVisibleItemIndex > 0) scrollState.scrollToItem(0)
            hero.requestFocus()
        }
    }
    @Composable
    fun actionFocus(id: String): Modifier {
        val requester = remember(id) { FocusRequester() }
        DisposableEffect(item.id, id, requester, rememberedActions) {
            val target = TvMediaFocusTarget(item.id, id)
            rememberedActions[target] = requester
            onDispose {
                if (rememberedActions[target] === requester) rememberedActions.remove(target)
            }
        }
        val origin = if (id == "detail-play" && selectEpisodes && focus?.targetOrigin == "detail-all-episodes")
            "detail-all-episodes" else id
        return Modifier.focusRequester(requester).onFocusChanged { if (it.isFocused) lastAction = id }
            .tvMediaReturnFocus(item.id, origin)
    }
    val casts = rememberLazyListState()
    val links = rememberLazyListState()
    val collections = state.collectionItems.takeIf { onCollection != null }.orEmpty()
    val hasEpisodes = onAllEpisodes != null || state.seasons.isNotEmpty() || state.seasonsHasMore ||
        state.episodes.isNotEmpty() || state.episodesLoading || state.episodesError != null ||
        state.seasonsLoading || state.seasonsError != null
    val episodeSkeleton = hasEpisodes && state.needsEpisodeSkeleton(onMoreEpisodes != null)
    val cold = state.loading && !item.canPlay && state.people.isEmpty() && !hasEpisodes &&
        item.backdrop == null && item.poster == null && item.metadataLabel.isBlank() && state.error == null
    var info by rememberSaveable(state.scopeKey, item.id) { mutableStateOf("") }
    val interactive = LocalTvInteractive.current
    LaunchedEffect(interactive) {
        if (!interactive) {
            info = ""
            jumpOpen = false
        }
    }
    val ratings = remember(item.ratings) { item.ratings.filter { it.valueLabel.isNotBlank() } }
    val badges = remember(state.technical) { state.technical?.let(MediaTechnicalFormatter::badges).orEmpty() }
    val techTags = remember(badges) { tvDetailTechTags(badges) }
    val lines = remember(state.technical) { state.technical?.let(MediaTechnicalFormatter::lines).orEmpty() }
    val overview = item.overview?.trim()?.takeIf(String::isNotBlank)
    val progress = (state.progress ?: item.progress)?.takeIf { it.isFinite() && it > 0f && it < 1f }
    val overviewIndex = if (hasEpisodes) 2 else 1
    val peopleIndex = overviewIndex + if (overview == null) 0 else 1
    val linkIndex = peopleIndex + if (state.people.isEmpty()) 0 else 1
    LaunchedEffect(focus?.targetOrigin, focus?.targetId, cold, state.episodes.size, state.people.size, linkIndex, selectEpisodes) {
        val id = focus?.targetId ?: return@LaunchedEffect
        if (cold) return@LaunchedEffect
        suspend fun reveal(section: Int, row: LazyListState, index: Int) {
            if (index < 0) return
            if (scrollState.layoutInfo.visibleItemsInfo.none { it.index == section }) scrollState.scrollToItem(section)
            if (row.layoutInfo.visibleItemsInfo.none { it.index == index }) row.scrollToItem(index)
        }
        when (focus.targetOrigin) {
            "episode", "episode-options" -> reveal(1, episodeListState, state.episodes.indexOfFirst { it.id == id })
            "person" -> reveal(peopleIndex, casts, state.people.indexOfFirst { it.id == id })
            "detail-collection" -> reveal(linkIndex, links, collections.indexOfFirst { it.id == id })
            "detail-all-episodes", "season" -> {
                val section = if (selectEpisodes && focus.targetOrigin == "detail-all-episodes") 0 else 1
                if (hasEpisodes && scrollState.layoutInfo.visibleItemsInfo.none { it.index == section }) scrollState.scrollToItem(section)
            }
            else -> if (focus.targetOrigin?.startsWith("detail-") == true && scrollState.firstVisibleItemIndex > 0) scrollState.scrollToItem(0)
        }
    }
    var heroFocused by remember(item.id) { mutableStateOf(false) }
    val below by remember(scrollState) { derivedStateOf { scrollState.firstVisibleItemIndex > 0 || scrollState.firstVisibleItemScrollOffset > 0 } }
    LaunchedEffect(heroFocused) {
        if (heroFocused && (scrollState.firstVisibleItemIndex > 0 || scrollState.firstVisibleItemScrollOffset > 0)) {
            if (motion.reduced) scrollState.scrollToItem(0, 0) else scrollState.animateScrollToItem(0, 0)
        }
    }
    BackHandler(enabled = below && !heroFocused && LocalTvInteractive.current && !jumpOpen && info.isEmpty()) {
        scope.launch {
            scrollState.scrollToItem(0, 0)
            withFrameNanos { }
            if (rememberedActions[TvMediaFocusTarget(item.id, lastAction)]?.requestFocus() != true) hero.requestFocus()
        }
    }
    Box(modifier.fillMaxSize().background(colors.canvas)) {
        if (cold) {
            TvLoadingSkeleton(TvSkeleton.DETAIL, Modifier.fillMaxSize())
            return@Box
        }
        val showBackdrop by remember(scrollState) { derivedStateOf { scrollState.firstVisibleItemIndex == 0 } }
        if (showBackdrop) {
            val framePreview: (@Composable BoxScope.() -> Unit)? = if (item.backdrop == null && item.poster == null && fallbackBackdrop != null) {
                {
                    androidx.compose.foundation.Image(
                        bitmap = fallbackBackdrop,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                }
            } else null
            DetailBackdrop(item, imageLoader, Modifier.matchParentSize().offset { androidx.compose.ui.unit.IntOffset(0, -scrollState.firstVisibleItemScrollOffset) }, preview = framePreview)
        }
        CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides io.github.kkwans.fileway.tv.FullRowVisibility) {
        LazyColumn(state = scrollState, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = safe.vertical + 44.dp)) {
            item(key = "hero:${item.id}", contentType = "hero") {
                Column(Modifier.fillMaxWidth()
                    .onFocusChanged { heroFocused = it.hasFocus }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp &&
                            (scrollState.firstVisibleItemIndex > 0 || scrollState.firstVisibleItemScrollOffset > 0)) {
                            scope.launch {
                                if (motion.reduced) scrollState.scrollToItem(0, 0)
                                else scrollState.animateScrollToItem(0, 0)
                            }
                            true
                        } else false
                    }
                    .focusGroup()) {
                    // Generous upper backdrop framing showcasing more cinema artwork than the home hero.
                    val heroTop = (safe.height * if (hasEpisodes) .24f else .35f)
                        .coerceIn(if (hasEpisodes) 132.dp else 184.dp, if (hasEpisodes) 208.dp else 292.dp)
                    Box(Modifier.fillMaxWidth()) {
                        if (delayedBusy(state.userStateBusy || (state.loading && !episodeSkeleton))) {
                            Box(Modifier.align(Alignment.TopEnd).padding(top = safe.vertical, end = safe.horizontal)) {
                                TvLoadingLabel(if (state.userStateBusy) "正在更新观看状态" else "正在更新影视资料")
                            }
                        }
                        Column(Modifier.padding(start = safe.horizontal, end = safe.horizontal, top = heroTop, bottom = 12.dp)
                            .widthIn(max = minOf(560.dp, safe.width * .60f)).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        var overflow by remember(item.title) { mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            CinemaTitleArtwork(state.titleArtwork, item.title, imageLoader,
                                Modifier.weight(1f).height(maxOf(if (state.titleArtwork != null) 60.dp else 48.dp, 46.dp * fontScale))) {
                                Text(item.title, style = MediaType.workTitle, color = colors.text, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, onTextLayout = {
                                        overflow = it.didOverflowWidth || it.lineCount > 0 && it.isLineEllipsized(0)
                                    })
                            }
                            if (overflow) MediaIconAction("完整片名", { info = "片名" }, Art.drawable.fileway_ic_info)
                        }
                        item.originalTitle?.takeIf { it.isNotBlank() && !it.equals(item.title, true) }?.let {
                            Text(it, style = MediaType.secondary, color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val metadata = listOfNotNull(item.yearLabel, item.countryLabel, item.genreLabel, item.kindLabel, item.extentLabel)
                            .filter(String::isNotBlank).distinct().joinToString(" · ")
                        if (metadata.isNotBlank()) Text(metadata, style = tvTextStyle(15, 22), color = colors.text,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val unavailableLabel = item.availabilityLabel?.takeIf { !item.canPlay && it.isNotBlank() }
                        if (ratings.isNotEmpty() || techTags.isNotEmpty() || lines.isNotEmpty() || state.offlineReady || unavailableLabel != null) FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                            itemVerticalAlignment = Alignment.CenterVertically) {
                            if (state.offlineReady) Box(Modifier.clip(RoundedCornerShape(6.dp))
                                .background(colors.accent.copy(alpha = .18f))
                                .border(.75.dp, colors.accent.copy(alpha = .55f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp)) {
                                Text("本地已离线", style = MediaType.badge, color = colors.accent, maxLines = 1)
                            }
                            if (unavailableLabel != null) Box(Modifier.clip(RoundedCornerShape(6.dp))
                                .background(Color(0x8A101D20))
                                .border(.75.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp)) {
                                Text(unavailableLabel, style = tvTextStyle(12.5f, 16f, FontWeight.Medium), color = colors.secondary, maxLines = 1)
                            }
                            if (ratings.isNotEmpty()) DetailRatings(ratings) { info = "评分" }
                            if (techTags.isNotEmpty() || lines.isNotEmpty()) DetailTechTags(techTags.ifEmpty { listOf("技术信息") }) { info = "技术信息" }
                        }
                    }
                    }
                    FlowRow(Modifier.fillMaxWidth().focusGroup()
                        .padding(horizontal = safe.horizontal, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        // A late episode checkpoint changes the action in place, preserving D-pad focus.
                        val primary = if (selectEpisodes) onAllEpisodes else onPlay.takeIf { playable }
                        if (primary != null) key("play") {
                            val percent = progress?.let { " · ${(it * 100).toInt()}%" }.orEmpty()
                            MediaAction(if (selectEpisodes) "选集" else state.playLabel + percent,
                                { focus?.onOpen?.invoke(item.id, "detail-play"); primary() },
                                Modifier.focusRequester(hero).then(actionFocus("detail-play")),
                                primary = true, icon = if (selectEpisodes) Art.drawable.fileway_ic_playlist_play
                                    else Art.drawable.fileway_ic_play_filled,
                                progress = if (playable) progress else null)
                        }
                        if (onSources != null) key("sources") {
                            MediaAction(if (state.sourceCount > 1) "切换片源 (${state.sourceCount})" else "查看片源",
                                { focus?.onOpen?.invoke(item.id, "detail-sources"); onSources() },
                                Modifier.then(if (!playable && !selectEpisodes) Modifier.focusRequester(hero) else Modifier)
                                    .then(actionFocus("detail-sources")), icon = Art.drawable.fileway_ic_high_quality)
                        }
                        if (onToggleFavorite != null) key("favorite") {
                            MediaAction(if (state.favorite) "取消收藏" else "收藏", onToggleFavorite,
                                actionFocus("detail-favorite"), icon = Art.drawable.fileway_ic_bookmark,
                                selected = state.favorite, enabled = !state.userStateBusy)
                        }
                        if (onToggleWatched != null) key("watched") {
                            MediaAction(if (state.watched) "标记未看" else "标记已看", onToggleWatched, actionFocus("detail-watched"),
                                selected = state.watched, enabled = !state.userStateBusy, icon = Art.drawable.fileway_ic_visibility)
                        }
                        if (onDownload != null) key("download") {
                            MediaAction("下载", { focus?.onOpen?.invoke(item.id, "detail-download"); onDownload() },
                                actionFocus("detail-download"), icon = Art.drawable.fileway_ic_download)
                        }
                        if (onPlayFromStart != null && playable) key("restart") {
                            MediaAction("从头播放", {
                                focus?.onOpen?.invoke(item.id, "detail-restart")
                                onPlayFromStart()
                            }, actionFocus("detail-restart"), icon = Art.drawable.fileway_ic_restart)
                        }
                        if (onDownloadSeason != null) key("download-season") {
                            MediaAction("下载本季", onDownloadSeason, actionFocus("detail-download-season"), icon = Art.drawable.fileway_ic_download)
                        }
                        if (onDownloadSeries != null) key("download-series") {
                            MediaAction("下载整剧", onDownloadSeries, actionFocus("detail-download-series"), icon = Art.drawable.fileway_ic_download)
                        }
                        if (onAutoMatch != null) key("auto-match") {
                            MediaAction("自动匹配", onAutoMatch, actionFocus("detail-auto-match"), icon = Art.drawable.fileway_ic_refresh)
                        }
                        if (onManualMatch != null) key("manual-match") {
                            MediaAction("手动匹配", onManualMatch, actionFocus("detail-manual-match"), icon = Art.drawable.fileway_ic_search)
                        }
                    }
                    if (state.error != null) MediaStatus(state.error, onRetry, compact = true)
                    if (state.userStateError != null) MediaStatus(state.userStateError, onRetryUserState, compact = true)
                }
            }
            if (hasEpisodes) item(key = "episodes", contentType = "episodes") {
                Column {
                    val loading = episodeSkeleton
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp).padding(horizontal = safe.horizontal),
                        verticalAlignment = Alignment.CenterVertically) {
                        SeasonStrip(state, seasonListState, onSeason, onMoreSeasons, Modifier.weight(1f),
                            onRetrySeasons, seasonFocus, loading, ::returnToAction)
                        Spacer(Modifier.width(8.dp))
                        if (onJumpEpisode != null) MediaQuietAction("跳集", { jumpOpen = true },
                            enabled = state.selectedSeasonId != null && !state.episodesLoading, icon = Art.drawable.fileway_ic_skip_next)
                        if (!selectEpisodes && onAllEpisodes != null) MediaQuietAction(
                            if (onMoreEpisodes == null && !state.episodesLoading && state.episodes.isNotEmpty()) "全部 ${state.episodes.size} 集" else "全部剧集",
                            { focus?.onOpen?.invoke(item.id, "detail-all-episodes"); onAllEpisodes() },
                            Modifier.tvMediaReturnFocus(item.id, "detail-all-episodes"), icon = Art.drawable.fileway_ic_playlist_play)
                        // The full cast is always available below. Keep a direct shortcut only
                        // when it leaves room for the season strip and jump action.
                        if (onAllPeople != null && state.people.isNotEmpty() &&
                            safe.width - safe.horizontal * 2 >= 680.dp * fontScale) {
                            MediaQuietAction("演职人员", onAllPeople, icon = Art.drawable.fileway_ic_person)
                        }
                    }
                    if (state.seasonsError != null) Text(state.seasonsError, Modifier.padding(horizontal = safe.horizontal),
                        style = MediaType.secondary, color = colors.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (state.episodes.isEmpty() && !loading && state.episodesError == null && state.seasonsError == null &&
                        onMoreEpisodes == null && !(state.selectedSeasonId == null && state.seasonsHasMore))
                        MediaStatus("这一季尚未收录剧集。", compact = true)
                    val width = mediaCardWidth(safe.width, 171.dp, 4)
                    val titleHeight = with(LocalDensity.current) { tvTextStyle(16, 23).lineHeight.toDp() }
                    val episodeRow = remember { BringIntoViewRequester() }
                    var focusedEpisode by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(focusedEpisode) {
                        if (focusedEpisode != null) {
                            withFrameNanos { }
                            episodeRow.bringIntoView()
                        }
                    }
                    LazyRow(
                        state = episodeListState,
                        modifier = Modifier.bringIntoViewRequester(episodeRow)
                            .onFocusChanged { if (!it.hasFocus) focusedEpisode = null }
                            .focusGroup(),
                        contentPadding = MediaLayout.rowPadding,
                        horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap),
                    ) {
                        if (loading) items(4, key = { "placeholder/$it" }, contentType = { "episode-placeholder" }) { index ->
                            Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(colors.raised, MediaLayout.shape),
                                    contentAlignment = Alignment.Center) {
                                    if (index == 0 && delayedBusy(true)) TvLoadingLabel("正在加载剧集")
                                }
                                Box(Modifier.height(titleHeight).fillMaxWidth(.63f), contentAlignment = Alignment.CenterStart) {
                                    Spacer(Modifier.fillMaxWidth().height(11.dp).background(colors.raised, CircleShape))
                                }
                                if (onEpisodeOptions != null) Spacer(Modifier.height(48.dp))
                            }
                        }
                        items(state.episodes, key = { it.id }, contentType = { "episode" }) { episode ->
                            val title = episode.displayTitle()
                            val status = episode.statusLabel()
                            val description = listOfNotNull(title, status, episode.extentLabel).joinToString("，")
                            var focused by remember { mutableStateOf(false) }
                            Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                MediaSurface({ focus?.onOpen?.invoke(episode.id, "episode"); onEpisode?.invoke(episode.id) },
                                    episodeFocus.anchor(episode.id).fillMaxWidth().aspectRatio(16f / 9f).tvMediaReturnFocus(episode.id, "episode")
                                        .onFocusChanged {
                                            focused = it.isFocused
                                            if (it.isFocused) focusedEpisode = episode.id
                                        }.semantics { contentDescription = description },
                                    enabled = onEpisode != null && episode.canPlay,
                                    artworkStyle = MediaArtworkStyle.Detail, usePosterFrame = true) {
                                    TvEpisodeCover(episode, imageLoader, Modifier.fillMaxSize(), badge = status,
                                        showNumber = title != episode.numberLabel, showExtent = true, workBackdrop = item.backdrop)
                                    MediaProgress(episode.progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                                }
                                Text(title.removePrefix(episode.numberLabel + " · "),
                                    Modifier.fillMaxWidth().then(if (focused && !motion.reduced) Modifier.basicMarquee() else Modifier),
                                    style = tvTextStyle(16, 23), color = if (focused) colors.accent else colors.text,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (onEpisodeOptions != null) MediaQuietAction("查看片源", {
                                    focus?.onOpen?.invoke(episode.id, "episode-options")
                                    onEpisodeOptions(episode.id)
                                }, episodeFocus.anchor("options/${episode.id}").offset(x = (-8).dp).tvMediaReturnFocus(episode.id, "episode-options")
                                    .semantics { contentDescription = "查看片源，$title" }, icon = Art.drawable.fileway_ic_high_quality)
                            }
                        }
                        if (!loading && (onMoreEpisodes != null || state.episodesError != null || state.episodesLoading))
                            item("more", contentType = "more") {
                                MediaPageTail("正在加载剧集", state.episodesError, state.episodesLoading, state.episodesPaused,
                                    onRetryEpisodes, onMoreEpisodes, {
                                        if (!episodeFocus.restore() && !seasonFocus.restore()) returnToAction()
                                    }, Modifier.width(width).heightIn(min = width * (9f / 16f)))
                        }
                    }
                }
            }
            if (overview == null && state.people.isEmpty() && !hasEpisodes && state.fileInfoSummary != null) {
                val fileInfo = state.fileInfoSummary
                item("unmatched-file-info", contentType = "unmatched-file-info") {
                    Column(Modifier.padding(horizontal = safe.horizontal).padding(top = 18.dp)) {
                        Text("文件与片源信息", style = MediaType.sectionTitle, color = colors.text,
                            modifier = Modifier.padding(bottom = 10.dp))
                        Column(
                            Modifier.fillMaxWidth()
                                .widthIn(max = 760.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xA6101B20))
                                .border(.75.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(fileInfo.fileName, style = tvTextStyle(15, 22, FontWeight.Medium), color = colors.text,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (fileInfo.specTags.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    fileInfo.specTags.forEach { tag ->
                                        Box(
                                            Modifier.clip(RoundedCornerShape(6.dp))
                                                .background(colors.accent.copy(alpha = .16f))
                                                .border(.75.dp, colors.accent.copy(alpha = .35f), RoundedCornerShape(6.dp))
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                        ) {
                                            Text(tag, style = tvTextStyle(12, 16, FontWeight.Medium), color = colors.accent)
                                        }
                                    }
                                }
                            }
                            val metaLine = listOfNotNull(fileInfo.sizeLabel, fileInfo.durationLabel, fileInfo.sourceLabel)
                                .filter(String::isNotBlank)
                                .joinToString(" · ")
                            if (metaLine.isNotBlank()) {
                                Text(metaLine, style = tvTextStyle(13.5f, 19f), color = colors.secondary)
                            }
                        }
                    }
                }
            }
            if (overview != null) item("overview", contentType = "overview") {
                val overviewInteraction = remember { MutableInteractionSource() }
                val overviewFocused by overviewInteraction.collectIsFocusedAsState()
                val overviewHovered by overviewInteraction.collectIsHoveredAsState()
                val overviewShape = RoundedCornerShape(10.dp)
                Column(Modifier.padding(top = 12.dp)) {
                    MediaSectionTitle("剧情简介", "完整简介", { if (interactive) info = "剧情简介" })
                    Box(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = (safe.horizontal - 12.dp).coerceAtLeast(0.dp), vertical = 2.dp)
                            .clip(overviewShape)
                            .background(
                                when {
                                    overviewFocused -> Color.White.copy(alpha = .09f)
                                    overviewHovered -> Color.White.copy(alpha = .05f)
                                    else -> Color.Transparent
                                },
                            )
                            .border(
                                if (overviewFocused) 1.5.dp else 0.dp,
                                if (overviewFocused) colors.focus else Color.Transparent,
                                overviewShape,
                            )
                            .hoverable(overviewInteraction)
                            .clickable(
                                enabled = interactive,
                                interactionSource = overviewInteraction,
                                indication = null,
                                role = androidx.compose.ui.semantics.Role.Button,
                                onClick = { info = "剧情简介" },
                            )
                            .semantics { contentDescription = "展开剧情简介，$overview" },
                    ) {
                        Text(
                            overview,
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            style = tvTextStyle(15.5f, 24f),
                            color = if (overviewFocused) colors.text else colors.text.copy(alpha = .88f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (state.people.isNotEmpty()) item("people", contentType = "people") {
                val circleAvatar = LocalTvDisplay.current.castAvatarCircle
                Column(Modifier.padding(top = 12.dp)) {
                    MediaSectionTitle("演职人员", if (onAllPeople != null) "查看全部" else null, onAllPeople)
                    val castGap = 16.dp
                    val maxAvatar = if (circleAvatar) 136.dp else 142.dp
                    val targetCols = kotlin.math.ceil(((safe.contentWidth + castGap) / (maxAvatar + castGap)).toDouble()).toInt().coerceAtLeast(5)
                    val width = ((safe.contentWidth - castGap * (targetCols - 1)) / targetCols).coerceAtLeast(96.dp)
                    val castRow = remember { BringIntoViewRequester() }
                    var focusedPerson by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(focusedPerson) {
                        if (focusedPerson != null) {
                            withFrameNanos { }
                            castRow.bringIntoView()
                        }
                    }
                    val visiblePeople = remember(state.people, targetCols) { state.people.take(targetCols) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .bringIntoViewRequester(castRow)
                            .onFocusChanged { if (!it.hasFocus) focusedPerson = null }
                            .focusGroup()
                            .padding(horizontal = safe.horizontal, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(castGap),
                    ) {
                        visiblePeople.forEach { person ->
                            key(person.id) {
                                DetailPortrait(person, imageLoader, onPerson, width, circleAvatar) { focusedPerson = person.id }
                            }
                        }
                    }
                }
            }
            if (collections.isNotEmpty()) item("links", contentType = "links") {
                val linksRow = remember { BringIntoViewRequester() }
                var focusedLink by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(focusedLink) {
                    if (focusedLink != null) {
                        withFrameNanos { }
                        linksRow.bringIntoView()
                    }
                }
                Column(
                    Modifier.bringIntoViewRequester(linksRow)
                        .onFocusChanged { if (!it.hasFocus) focusedLink = null }
                        .padding(top = 20.dp, bottom = 12.dp),
                ) {
                    MediaSectionTitle("所属系列")
                    val width = mediaCardWidth(safe.width, 171.dp, 4)
                    LazyRow(state = links, modifier = Modifier.focusGroup(), contentPadding = MediaLayout.rowPadding,
                        horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap)) {
                        items(collections, key = { it.id }, contentType = { "collection" }) { card ->
                            Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                MediaSurface({
                                    focus?.onOpen?.invoke(card.id, "detail-collection")
                                    onCollection?.invoke(card.id)
                                }, Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                                    .onFocusChanged { if (it.isFocused) focusedLink = card.id }
                                    .tvMediaReturnFocus(card.id, "detail-collection"),
                                    artworkStyle = MediaArtworkStyle.Detail) {
                                    MediaArtwork(card.backdrop ?: card.poster, imageLoader, Modifier.fillMaxSize())
                                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(.3f to Color.Transparent, 1f to Color(0xE6071012))))
                                    Text(card.title, Modifier.align(Alignment.BottomStart).padding(10.dp), style = MediaType.itemTitle,
                                        color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Text(card.metadataLabel.ifBlank { "查看合集" },
                                    style = MediaType.secondary, color = colors.secondary)
                            }
                        }
                    }
                }
            }
            if (collections.isEmpty() && state.collections.isNotEmpty()) item("collections", contentType = "collections") {
                Column(Modifier.padding(horizontal = safe.horizontal).padding(top = 20.dp)) {
                    Text("合集", style = MediaType.sectionTitle, color = colors.text)
                    state.collections.forEach { Text(it, style = MediaType.body, color = colors.secondary) }
                }
            }
        }
        }
    }
    if (info.isNotEmpty() && interactive) {
        val entries = when (info) {
            "评分" -> ratings.map { listOfNotNull(it.source.label, it.detailValueLabel, it.countLabel).joinToString(" · ") }
            "技术信息" -> listOf(badges.joinToString(" · ")) + lines
            "片名" -> listOfNotNull(item.title, item.originalTitle).distinct()
            else -> listOfNotNull(item.overview)
        }
        TvMediaTextPopup(info, entries) { info = "" }
    }
    if (jumpOpen && onJumpEpisode != null && interactive) TvEpisodeJumpDialog(
        state.jump, onCancelJump, { jumpOpen = false }, onJumpEpisode,
    )
}

@Composable
fun TvMediaCredits(
    title: String,
    people: List<TvMediaPerson>,
    loading: Boolean,
    error: String?,
    hasMore: Boolean,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onPerson: (String) -> Unit,
    onRetry: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: TvMediaArtwork? = null,
) {
    val colors = LocalMediaColors.current
    val firstFocus = remember { FocusRequester() }
    val gridState = rememberLazyGridState()
    val focus = LocalTvMediaFocusBinding.current
    val interactive = LocalTvInteractive.current
    val restorePerson = focus?.targetId?.takeIf { focus.targetOrigin == "person" }
    val directors = remember(people) {
        people.filter { it.kind == "director" || (it.kind.isBlank() && it.roleLabel.contains("导演")) }
    }
    val actors = remember(people) {
        val dirIds = directors.mapTo(mutableSetOf()) { it.id }
        people.filter { it.id !in dirIds && (it.kind == "actor" || (it.kind.isBlank() && it.roleLabel.contains("演员"))) }
    }
    val writersAndOthers = remember(people, directors, actors) {
        val taken = (directors + actors).mapTo(mutableSetOf()) { it.id }
        people.filterNot { it.id in taken }
    }
    val sections = remember(directors, actors, writersAndOthers) {
        if (directors.isEmpty() && actors.isEmpty()) {
            if (writersAndOthers.isNotEmpty()) listOf("" to writersAndOthers) else emptyList()
        } else {
            listOf(
                "导演" to directors,
                "演员" to actors,
                "编剧与其他" to writersAndOthers,
            ).filter { it.second.isNotEmpty() }
        }
    }
    val firstPersonId = sections.firstOrNull()?.second?.firstOrNull()?.id
    LaunchedEffect(interactive, firstPersonId) {
        if (interactive && restorePerson == null && firstPersonId != null) {
            withFrameNanos { runCatching { firstFocus.requestFocus() } }
        }
    }
    LaunchedEffect(hasMore, loading, error) {
        // Automatically load remaining credit pages so directors, actors, and writers are grouped completely.
        if (hasMore && !loading && error == null) onMore()
    }
    Box(modifier.fillMaxSize().tvRibbonBackdrop(LocalTvRibbonDark.current)) {
        if (backdrop != null) {
            MediaArtwork(backdrop, imageLoader, Modifier.fillMaxSize(), decorative = true)
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to colors.canvas.copy(alpha = 0.78f),
                        0.45f to colors.canvas.copy(alpha = 0.88f),
                        1f to colors.canvas.copy(alpha = 0.96f),
                    ),
                ),
            )
        }
        Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(
                start = MediaLayout.pageInset,
                end = MediaLayout.pageInset,
                top = LocalTvLayout.current.vertical,
                bottom = 12.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("演职人员", style = MediaType.pageTitle, color = colors.text)
                Text(title, style = MediaType.secondary, color = colors.secondary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        if (loading && people.isEmpty() && error == null) {
            MediaLoadingStatus("正在加载演职人员")
            return@Column
        }
        val circleAvatar = LocalTvDisplay.current.castAvatarCircle
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = if (circleAvatar) 144.dp else 150.dp),
            state = gridState,
            modifier = Modifier.focusGroup(),
            contentPadding = PaddingValues(
                start = MediaLayout.pageInset,
                end = MediaLayout.pageInset,
                top = 12.dp,
                bottom = LocalTvLayout.current.vertical + 44.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            sections.forEach { (sectionTitle, members) ->
                if (sectionTitle.isNotBlank()) {
                    item(key = "section:$sectionTitle", span = { GridItemSpan(maxLineSpan) }, contentType = "section") {
                        Text(
                            sectionTitle,
                            Modifier.padding(top = 6.dp, bottom = 2.dp),
                            style = tvTextStyle(18, 24, FontWeight.SemiBold),
                            color = colors.text.copy(alpha = .92f),
                        )
                    }
                }
                items(members, key = { "$sectionTitle:${it.id}" }, contentType = { "person" }) { person ->
                    val cleanedRole = remember(person.roleLabel, sectionTitle) {
                        when (sectionTitle) {
                            "演员" -> person.roleLabel.split(" · ")
                                .filterNot { it == "演员" }
                                .map { it.removePrefix("饰").trim() }
                                .filter(String::isNotBlank)
                                .joinToString(" · ")
                            "导演" -> person.roleLabel.split(" · ")
                                .filterNot { it == "导演" }
                                .joinToString(" · ")
                            else -> person.roleLabel
                        }
                    }
                    TvCreditCard(
                        person = person.copy(roleLabel = cleanedRole),
                        imageLoader = imageLoader,
                        circleAvatar = circleAvatar,
                        onClick = { onPerson(person.id) },
                        modifier = Modifier.fillMaxWidth().then(if (person.id == firstPersonId) Modifier.focusRequester(firstFocus) else Modifier),
                    )
                }
            }
            if (loading) item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                MediaLoadingStatus("正在加载演职人员", compact = true)
            }
            if (error != null) item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(error, style = MediaType.body, color = colors.secondary)
                    MediaAction("重试", onRetry, icon = Art.drawable.fileway_ic_refresh)
                }
            }
            if (people.isEmpty() && !hasMore && !loading && error == null) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                Text("暂无演职员资料", style = MediaType.body, color = colors.secondary)
            }
        }
        }
    }
}

@Composable
private fun TvCreditCard(person: TvMediaPerson, imageLoader: ImageLoader, circleAvatar: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val colors = LocalMediaColors.current
    val focus = LocalTvMediaFocusBinding.current
    val motion = LocalTvMotion.current
    val shape = if (circleAvatar) CircleShape else RoundedCornerShape(12.dp)
    val align = if (circleAvatar) TextAlign.Center else TextAlign.Start
    val interaction = remember { MutableInteractionSource() }
    val cardFocused by interaction.collectIsFocusedAsState()
    val scale = androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (cardFocused && !motion.lite) motion.focusScale else 1f,
        animationSpec = if (motion.lite) androidx.compose.animation.core.tween(motion.duration(90))
        else androidx.compose.animation.core.spring(dampingRatio = .74f, stiffness = 460f),
        label = "credit-avatar-scale",
    )
    Column(
        modifier
            .zIndex(if (cardFocused) 1f else 0f)
            .focusProperties { canFocus = true }
            .clickable(interactionSource = interaction, indication = null) {
                focus?.onOpen?.invoke(person.id, "person")
                onClick()
            }
            .tvMediaReturnFocus(person.id, "person")
            .semantics { contentDescription = "${person.name} ${person.roleLabel}" }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = if (circleAvatar) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            Modifier.fillMaxWidth(.86f).aspectRatio(if (circleAvatar) 1f else 3f / 4f)
                .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
                .clip(shape)
                .background(Color(0xFF1A282D))
                .border(
                    width = if (cardFocused) 3.dp else 1.dp,
                    color = if (cardFocused) colors.focus else Color.White.copy(alpha = .12f),
                    shape = shape,
                ),
        ) {
            MediaArtwork(
                person.portrait,
                imageLoader,
                Modifier.fillMaxSize(),
                Art.drawable.fileway_ic_person,
                imageAlignment = androidx.compose.ui.BiasAlignment(0f, -0.45f),
            )
        }
        Text(
            person.name,
            Modifier.fillMaxWidth(),
            style = tvTextStyle(14.5f, 20f, if (cardFocused) FontWeight.SemiBold else FontWeight.Medium),
            color = if (cardFocused) colors.accent else colors.text,
            textAlign = align,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (person.roleLabel.isNotBlank()) Text(
            person.roleLabel,
            Modifier.fillMaxWidth(),
            style = tvTextStyle(12.5f, 17f),
            color = if (cardFocused) colors.text.copy(alpha = .85f) else colors.secondary,
            textAlign = align,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun DetailBackButton(label: String, onBack: () -> Unit, modifier: Modifier) {
    TvRibbonAction(onBack, modifier, iconLabel = label) {
        Icon(painterResource(Art.drawable.fileway_ic_arrow_back), null, Modifier.size(19.dp))
    }
}

@Composable
internal fun DetailBackdrop(item: TvMediaCard, imageLoader: ImageLoader, modifier: Modifier,
    preview: (@Composable BoxScope.() -> Unit)? = null) {
    val colors = LocalMediaColors.current
    Box(modifier) {
        if (preview != null) preview()
        else if (item.backdrop == null) MediaHeroCanvas(item, imageLoader, Modifier.matchParentSize())
        else MediaArtwork(item.backdrop, imageLoader, Modifier.matchParentSize().offset(y = (-22).dp), decorative = true)
        val side = remember(colors.canvas) { Brush.horizontalGradient(
            0f to colors.canvas.copy(alpha = .78f), .22f to colors.canvas.copy(alpha = .44f), .44f to Color.Transparent) }
        val floor = remember(colors.canvas) { Brush.verticalGradient(
            0f to colors.canvas.copy(alpha = .18f), .14f to Color.Transparent,
            .48f to Color.Transparent, .70f to colors.canvas.copy(alpha = .74f), .92f to colors.canvas) }
        Box(Modifier.matchParentSize().background(side).background(floor))
    }
}

private val rawPixelFormatRegex = Regex("(?i)^yuv.*|^nv12$|^rgb.*|^bgr.*")

internal fun tvDetailTechTags(badges: List<String>): List<String> {
    val mapped = badges.mapNotNull { raw ->
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return@mapNotNull null
        when (trimmed.lowercase().replace('×', 'x')) {
            "3840x2160", "4096x2160" -> "4K"
            "2560x1440" -> "2K"
            "1920x1080" -> "1080P"
            "1280x720" -> "720P"
            else -> trimmed
        }
    }.distinct()
    val readable = mapped.filterNot { rawPixelFormatRegex.matches(it) }
    return (if (readable.isNotEmpty()) readable else mapped).take(3)
}

@Composable
private fun DetailRatings(ratings: List<TvMediaRating>, onClick: () -> Unit) {
    val summary = remember(ratings) {
        ratings.take(3).joinToString(" · ") { "${it.source.label} ${it.valueLabel}" }
    }
    MediaSurface(onClick, Modifier.semantics { contentDescription = "全部评分，$summary" },
        container = Color.Transparent) {
        Row(
            Modifier.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ratings.take(3).forEach { rating -> TvMediaRatingTag(rating) }
        }
    }
}

@Composable
private fun DetailTechTags(tags: List<String>, onClick: () -> Unit) {
    val summary = remember(tags) { tags.joinToString(" · ") }
    val pillShape = RoundedCornerShape(6.dp)
    MediaSurface(onClick, Modifier.semantics { contentDescription = "技术信息，$summary" },
        container = Color.Transparent) {
        Row(
            Modifier.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            tags.forEach { tag ->
                Box(
                    Modifier.clip(pillShape)
                        .background(Color(0x8A101D20))
                        .border(.75.dp, Color.White.copy(alpha = .14f), pillShape)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tag, style = tvTextStyle(12.5f, 16f, FontWeight.Medium), color = Color(0xFFDDE7E7), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun DetailPortrait(person: TvMediaPerson, imageLoader: ImageLoader, onPerson: ((String) -> Unit)?,
    width: Dp, circleAvatar: Boolean, onFocused: () -> Unit) {
    val colors = LocalMediaColors.current
    val focus = LocalTvMediaFocusBinding.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val interactive = LocalTvInteractive.current && onPerson != null
    val ring = when {
        interactive && focused -> colors.focus
        interactive && hovered -> colors.secondary.copy(alpha = .6f)
        else -> Color.Transparent
    }
    val innerShape = if (circleAvatar) CircleShape else RoundedCornerShape(10.dp)
    val outerShape = if (circleAvatar) CircleShape else RoundedCornerShape(12.5.dp)
    val align = if (circleAvatar) TextAlign.Center else TextAlign.Start
    Column(Modifier.width(width).onFocusChanged { if (it.isFocused) onFocused() }.tvMediaReturnFocus(person.id, "person")
        .semantics { contentDescription = "${person.name} ${person.roleLabel}" }
        .clickable(interactionSource = source, indication = null, enabled = interactive) {
            focus?.onOpen?.invoke(person.id, "person")
            onPerson?.invoke(person.id)
        }, horizontalAlignment = if (circleAvatar) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(if (circleAvatar) 1f else 3f / 4f)
            .border(if (focused && interactive) 2.5.dp else 0.dp, ring, outerShape)
            .padding(2.dp)
            .clip(innerShape)) {
            MediaArtwork(person.portrait, imageLoader, Modifier.fillMaxSize(), Art.drawable.fileway_ic_person,
                imageAlignment = androidx.compose.ui.BiasAlignment(0f, -0.45f))
        }
        Text(person.name, Modifier.fillMaxWidth(), style = tvTextStyle(14f, 19f, FontWeight.Medium),
            textAlign = align,
            color = if (focused && interactive) LocalMediaColors.current.accent else LocalMediaColors.current.text,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (person.roleLabel.isNotBlank()) Text(person.roleLabel, Modifier.fillMaxWidth(),
            style = tvTextStyle(12f, 16.5f), color = LocalMediaColors.current.secondary,
            textAlign = align, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
