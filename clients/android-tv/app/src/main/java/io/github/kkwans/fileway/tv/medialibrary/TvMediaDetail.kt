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
import io.github.kkwans.fileway.tv.tvTextStyle
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.data.MediaTechnicalFormatter
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.LocalTvInteractive

/** Callbacks express actual granted actions. A missing callback never produces an inert entry. */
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
    val rememberedActions = remember(state.scopeKey, item.id) { mutableMapOf<String, FocusRequester>() }
    var lastAction by rememberSaveable(state.scopeKey, item.id) { mutableStateOf("") }
    fun returnToAction() {
        if (rememberedActions[lastAction]?.requestFocus() == true) return
        scope.launch {
            if (scrollState.firstVisibleItemIndex > 0) scrollState.scrollToItem(0)
            hero.requestFocus()
        }
    }
    @Composable
    fun actionFocus(id: String): Modifier {
        val requester = remember(id) { FocusRequester() }
        DisposableEffect(id, requester) {
            rememberedActions[id] = requester
            onDispose { rememberedActions.remove(id) }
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
    val cold = state.loading && !item.canPlay && state.people.isEmpty() && !hasEpisodes &&
        item.backdrop == null && item.poster == null && item.metadataLabel.isBlank() && state.error == null
    var info by rememberSaveable(state.scopeKey, item.id) { mutableStateOf("") }
    val ratings = item.ratings.filter { it.valueLabel.isNotBlank() }
    val badges = state.technical?.let(MediaTechnicalFormatter::badges).orEmpty()
    val lines = state.technical?.let(MediaTechnicalFormatter::lines).orEmpty()
    val progress = (state.progress ?: item.progress)?.takeIf { it.isFinite() && it > 0f && it < 1f }
    val peopleIndex = if (hasEpisodes) 2 else 1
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
    BackHandler(enabled = below && !heroFocused && LocalTvInteractive.current && !jumpOpen && info.isEmpty()) {
        scope.launch {
            scrollState.scrollToItem(0)
            withFrameNanos { }
            if (rememberedActions[lastAction]?.requestFocus() != true) hero.requestFocus()
        }
    }
    Box(modifier.fillMaxSize().background(TvRibbonColors.background)) {
        if (cold) {
            TvLoadingSkeleton(TvSkeleton.DETAIL, Modifier.fillMaxSize())
            DetailBackButton("返回", onBack, backInset.tvMediaReturnFocus(item.id, "detail-back"))
            return@Box
        }
        if (scrollState.firstVisibleItemIndex == 0) {
            DetailBackdrop(item, imageLoader, Modifier.matchParentSize().offset { androidx.compose.ui.unit.IntOffset(0, -scrollState.firstVisibleItemScrollOffset) })
        }
        LazyColumn(state = scrollState, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = safe.vertical + MediaLayout.focusGutter)) {
            item(key = "hero:${item.id}") {
                Column(Modifier.fillMaxWidth().onFocusChanged { heroFocused = it.hasFocus }.focusGroup()) {
                    Row(backInset.fillMaxWidth().padding(end = safe.horizontal), verticalAlignment = Alignment.CenterVertically) {
                        DetailBackButton("返回", onBack,
                            Modifier.then(if (!playable && !selectEpisodes && onSources == null) Modifier.focusRequester(hero) else Modifier)
                                .tvMediaReturnFocus(item.id, "detail-back"))
                        Spacer(Modifier.weight(1f))
                        if (delayedBusy(state.userStateBusy || state.loading)) {
                            TvLoadingLabel(if (state.userStateBusy) "正在更新观看状态" else "正在更新影视资料")
                        }
                    }
                    // Reserve space for the copy only. The back control stays on the safe edge
                    // even when metadata arrives late, and long titles grow down into the list.
                    val actionTop = if (hasEpisodes) 264.dp else 258.dp
                    val copyHeight = actionTop - minOf(safe.vertical, 36.dp) - 44.dp
                    Column(Modifier.padding(horizontal = safe.horizontal).widthIn(max = 500.dp).fillMaxWidth()
                        .heightIn(min = copyHeight).padding(top = 6.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)) {
                        var overflow by remember(item.title) { mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            CinemaTitleArtwork(state.titleArtwork, item.title, imageLoader,
                                Modifier.weight(1f).height(maxOf(52.dp, 46.dp * fontScale))) {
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
                        if (ratings.isNotEmpty() || badges.isNotEmpty() || lines.isNotEmpty()) Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (ratings.isNotEmpty()) DetailInfo(ratings.take(2).joinToString("   ") { "${it.source.label}  ${it.valueLabel}" },
                                "全部评分", Modifier.widthIn(max = 215.dp)) { info = "评分" }
                            if (badges.isNotEmpty() || lines.isNotEmpty()) DetailInfo(badges.take(3).joinToString("   ·   ").ifBlank { "技术信息" },
                                "技术信息", Modifier.widthIn(max = 225.dp)) { info = "技术信息" }
                        }
                        item.overview?.takeIf(String::isNotBlank)?.let { plot ->
                            DetailInfo(plot, "展开简介", Modifier.widthIn(max = 407.dp), overview = true) { info = "剧情简介" }
                        }
                        val sourceInfo = listOfNotNull(item.availabilityLabel, state.sourceSummary).filter(String::isNotBlank)
                            .joinToString(" · ")
                        if (sourceInfo.isNotEmpty()) Text(sourceInfo, style = MediaType.secondary, color = colors.secondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FlowRow(Modifier.fillMaxWidth().focusGroup()
                        .padding(horizontal = safe.horizontal, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        // A late episode checkpoint changes the action in place, preserving D-pad focus.
                        val primary = if (selectEpisodes) onAllEpisodes else onPlay.takeIf { playable }
                        if (primary != null) key("play") {
                            Box {
                                val percent = progress?.let { " · ${(it * 100).toInt()}%" }.orEmpty()
                                MediaAction(if (selectEpisodes) "选集" else state.playLabel + percent,
                                    { focus?.onOpen?.invoke(item.id, "detail-play"); primary() },
                                    Modifier.focusRequester(hero).then(actionFocus("detail-play")),
                                    primary = true, icon = if (selectEpisodes) Art.drawable.fileway_ic_playlist_play
                                        else Art.drawable.fileway_ic_play_filled)
                                if (playable && progress != null) Box(Modifier.matchParentSize().padding(horizontal = 19.dp, vertical = 4.dp)) {
                                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(3.dp)
                                        .background(Color(0xFF45977B), CircleShape))
                                }
                            }
                        }
                        if (onSources != null) key("sources") {
                            MediaAction(if (state.sourceCount > 1) "切换片源" else "查看片源",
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
                            MediaAction("从头播放", onPlayFromStart, actionFocus("detail-restart"), icon = Art.drawable.fileway_ic_restart)
                        }
                        if (onDownloadSeason != null) key("download-season") {
                            MediaAction("下载本季", onDownloadSeason, actionFocus("detail-download-season"), icon = Art.drawable.fileway_ic_download)
                        }
                        if (onDownloadSeries != null) key("download-series") {
                            MediaAction("下载整剧", onDownloadSeries, actionFocus("detail-download-series"), icon = Art.drawable.fileway_ic_download)
                        }
                    }
                    if (state.error != null) MediaStatus(state.error, onRetry, compact = true)
                    if (state.userStateError != null) MediaStatus(state.userStateError, onRetryUserState, compact = true)
                }
            }
            if (hasEpisodes) item(key = "episodes", contentType = "episodes") {
                Column {
                    val loading = state.needsEpisodeSkeleton(onMoreEpisodes != null)
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = safe.horizontal),
                        verticalAlignment = Alignment.CenterVertically) {
                        SeasonStrip(state, seasonListState, onSeason, onMoreSeasons, Modifier.weight(1f),
                            onRetrySeasons, seasonFocus, ::returnToAction)
                        Spacer(Modifier.width(8.dp))
                        if (onJumpEpisode != null) MediaQuietAction("跳集", { jumpOpen = true },
                            enabled = state.selectedSeasonId != null && !state.episodesLoading, icon = Art.drawable.fileway_ic_skip_next)
                        if (!selectEpisodes && onAllEpisodes != null) MediaQuietAction(
                            if (onMoreEpisodes == null && !state.episodesLoading && state.episodes.isNotEmpty()) "全部 ${state.episodes.size} 集" else "全部剧集",
                            { focus?.onOpen?.invoke(item.id, "detail-all-episodes"); onAllEpisodes() },
                            Modifier.tvMediaReturnFocus(item.id, "detail-all-episodes"), icon = Art.drawable.fileway_ic_playlist_play)
                        if (onAllPeople != null && state.people.isNotEmpty()) MediaQuietAction("演职人员", onAllPeople,
                            icon = Art.drawable.fileway_ic_person)
                    }
                    if (state.seasonsError != null) Text(state.seasonsError, Modifier.padding(horizontal = safe.horizontal),
                        style = MediaType.secondary, color = colors.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (state.episodes.isEmpty() && !loading && state.episodesError == null && state.seasonsError == null &&
                        onMoreEpisodes == null && !(state.selectedSeasonId == null && state.seasonsHasMore))
                        MediaStatus("这一季尚未收录剧集。", compact = true)
                    val width = mediaCardWidth(safe.width, 171.dp, 4)
                    val titleHeight = with(LocalDensity.current) { tvTextStyle(16, 23).lineHeight.toDp() }
                    LazyRow(state = episodeListState, modifier = Modifier.focusGroup(), contentPadding = MediaLayout.rowPadding,
                        horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap)) {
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
                                        .onFocusChanged { focused = it.isFocused }.semantics { contentDescription = description },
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
            if (state.people.isNotEmpty()) item("people") {
                Column(Modifier.padding(top = 20.dp)) {
                    MediaSectionTitle("演职人员", if (onAllPeople != null) "查看全部" else null, onAllPeople)
                    val width = mediaCardWidth(safe.width, 82.dp, 8)
                    LazyRow(state = casts, modifier = Modifier.focusGroup(), contentPadding = MediaLayout.rowPadding,
                        horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap)) {
                        items(state.people, key = { it.id }) { person ->
                            Column(Modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                DetailPortrait(person, imageLoader, onPerson, minOf(width, 76.dp))
                                Text(person.name, style = MediaType.itemTitle, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(person.roleLabel, style = MediaType.secondary, color = colors.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            if (collections.isNotEmpty()) item("links") {
                Column(Modifier.padding(top = 20.dp)) {
                    MediaSectionTitle("所属系列")
                    val width = mediaCardWidth(safe.width, 171.dp, 4)
                    LazyRow(state = links, modifier = Modifier.focusGroup(), contentPadding = MediaLayout.rowPadding,
                        horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap)) {
                        items(collections, key = { it.id }, contentType = { "collection" }) { card ->
                            Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                MediaSurface({
                                    focus?.onOpen?.invoke(card.id, "detail-collection")
                                    onCollection?.invoke(card.id)
                                }, Modifier.fillMaxWidth().aspectRatio(16f / 9f).tvMediaReturnFocus(card.id, "detail-collection"),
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
            if (collections.isEmpty() && state.collections.isNotEmpty()) item("collections") {
                Column(Modifier.padding(horizontal = safe.horizontal).padding(top = 20.dp)) {
                    Text("合集", style = MediaType.sectionTitle, color = colors.text)
                    state.collections.forEach { Text(it, style = MediaType.body, color = colors.secondary) }
                }
            }
        }
    }
    if (info.isNotEmpty()) {
        val entries = when (info) {
            "评分" -> ratings.map { listOfNotNull(it.source.label, it.detailValueLabel, it.countLabel).joinToString(" · ") }
            "技术信息" -> listOf(badges.joinToString(" · ")) + lines
            "片名" -> listOfNotNull(item.title, item.originalTitle).distinct()
            else -> listOfNotNull(item.overview)
        }
        TvMediaTextPopup(info, entries) { info = "" }
    }
    if (jumpOpen && onJumpEpisode != null) TvEpisodeJumpDialog(
        state.jump, onCancelJump, { jumpOpen = false }, onJumpEpisode,
    )
}

internal fun TvEpisodeJumpState?.failureFor(number: Int?): TvEpisodeJumpState? =
    this?.takeIf { !it.loading && it.number == number && it.error != null }

/** The same callback can outlive several edits and receive both IME and remote confirmation. */
internal class EpisodeJumpSubmit(
    private val text: () -> String,
    private val edit: () -> Unit,
    private val send: (Int) -> Unit,
) : () -> Unit {
    private var current: TvEpisodeJumpState? = null
    private var interactive = false
    private var sent = false

    fun update(state: TvEpisodeJumpState?, enabled: Boolean) {
        if (state !== current) sent = false
        current = state
        interactive = enabled
    }

    override fun invoke() {
        val state = current
        if (!interactive || sent || state?.loading == true || state?.resultId != null) return
        if (state?.error != null && !state.canEdit && !state.canRetry) return
        val input = text()
        if (input.length !in 1..4 || !input.all(Char::isDigit)) return
        val number = input.toIntOrNull()?.takeIf { it in 1..9999 } ?: return
        if (state.failureFor(number)?.canEdit == true) return edit()
        sent = true
        send(number)
    }
}

@Composable
internal fun TvEpisodeJumpDialog(jump: TvEpisodeJumpState?, onCancelJump: (() -> Unit)?,
    close: () -> Unit, onSubmit: (Int) -> Unit) {
    fun dismiss() {
        close()
        onCancelJump?.invoke()
    }
    if (jump?.resultId != null) {
        SideEffect { dismiss() }
        return
    }
    val colors = LocalMediaColors.current
    val interactive = LocalTvInteractive.current
    val input = rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(jump?.number?.toString().orEmpty()))
    }
    var value by input
    val number = value.text.toIntOrNull()
    val valid = number != null && number in 1..9999
    val busy = jump?.loading == true
    val failure = jump.failureFor(number)
    val edit = failure?.canEdit == true
    val blocked = failure != null && !edit && !failure.canRetry
    val inputFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val latestSend = rememberUpdatedState<(Int) -> Unit> { submitted ->
        if (onCancelJump == null) close() else inputFocus.requestFocus()
        onSubmit(submitted)
    }
    val submit = remember(input, inputFocus, latestSend) {
        EpisodeJumpSubmit({ input.value.text }, {
            input.value = input.value.copy(selection = TextRange(0, input.value.text.length))
            inputFocus.requestFocus()
        }, { latestSend.value(it) })
    }
    SideEffect { submit.update(jump, interactive) }
    TvMediaPopup("跳到第几集", 416.dp, ::dismiss, Modifier.imePadding(), initialFocus = inputFocus) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicTextField(value, { next -> if (next.text.length <= 4 && next.text.all(Char::isDigit)) value = next },
                Modifier.fillMaxWidth().focusRequester(inputFocus).onFocusChanged { focused = it.isFocused }
                    .semantics { contentDescription = "集数" }.clip(MediaLayout.shape).background(colors.raised)
                    .border(if (focused) 2.dp else 1.dp,
                        if (focused) colors.focus else colors.secondary.copy(alpha = .25f), MediaLayout.shape)
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                enabled = interactive, readOnly = busy || blocked, singleLine = true,
                textStyle = MediaType.sectionTitle.copy(color = colors.text), cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                decorationBox = { field ->
                    if (value.text.isEmpty()) Text("输入集数", style = MediaType.sectionTitle, color = colors.secondary)
                    field()
                })
            val invalid = value.text.isNotEmpty() && !valid
            if (delayedBusy(busy)) TvLoadingLabel("正在查找第 ${jump?.number} 集")
            else Text(failure?.error ?: if (invalid) "请输入 1–9999 之间的集数" else "在当前季内查找",
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MediaType.secondary, color = if (invalid || failure != null) colors.text else colors.secondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                MediaAction(if (blocked) "关闭" else "取消", ::dismiss)
                if (!blocked) MediaAction(if (edit) "重新输入" else if (failure != null) "重试" else "跳转",
                    submit, primary = true, enabled = valid && !busy,
                    icon = if (failure?.canRetry == true) Art.drawable.fileway_ic_refresh else Art.drawable.fileway_ic_arrow_forward)
            }
        }
    }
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
) {
    val colors = LocalMediaColors.current
    val closeFocus = remember { FocusRequester() }
    val gridState = rememberLazyGridState()
    val focus = LocalTvMediaFocusBinding.current
    val interactive = LocalTvInteractive.current
    val restorePerson = focus?.targetId?.takeIf { focus.targetOrigin == "person" }
    LaunchedEffect(interactive) {
        if (interactive && restorePerson == null) withFrameNanos { closeFocus.requestFocus() }
    }
    LaunchedEffect(restorePerson, people.size) {
        if (restorePerson == null) return@LaunchedEffect
        val index = people.indexOfFirst { it.id == restorePerson }
        if (index >= 0 && gridState.layoutInfo.visibleItemsInfo.none { it.index == index }) gridState.scrollToItem(index)
    }
    val currentOnMore by rememberUpdatedState(onMore)
    LaunchedEffect(gridState, hasMore, loading, error, people.isEmpty()) {
        if (!hasMore || loading || error != null) return@LaunchedEffect
        if (people.isEmpty() && tvMediaShouldLoadEmptyPage(hasMore, loading, error)) {
            currentOnMore()
            return@LaunchedEffect
        }
        snapshotFlow {
            (gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) to gridState.layoutInfo.totalItemsCount
        }.collect { (lastVisible, itemCount) ->
            if (tvMediaShouldLoadMore(lastVisible, itemCount, hasMore, loading, error)) currentOnMore()
        }
    }
    Column(modifier.fillMaxSize().background(colors.canvas)) {
        Row(Modifier.fillMaxWidth().padding(start = MediaLayout.pageInset, end = MediaLayout.pageInset,
            top = LocalTvLayout.current.vertical, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            MediaIconAction("返回", onBack, Art.drawable.fileway_ic_arrow_back, Modifier.focusRequester(closeFocus))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("演职人员", style = MediaType.pageTitle, color = colors.text)
                Text(title, style = MediaType.secondary, color = colors.secondary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        LazyVerticalGrid(columns = GridCells.Adaptive(minSize = 160.dp), state = gridState,
            contentPadding = PaddingValues(start = MediaLayout.pageInset, end = MediaLayout.pageInset,
                bottom = LocalTvLayout.current.vertical + 12.dp), horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            items(people, key = { it.id }) { person -> TvCreditCard(person, imageLoader, { onPerson(person.id) }, Modifier.fillMaxWidth()) }
            if (loading) item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                Text("正在加载演职人员…", style = MediaType.body, color = colors.secondary)
            }
            if (error != null) item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(error, style = MediaType.body, color = colors.secondary)
                    MediaAction("重试", onRetry, icon = Art.drawable.fileway_ic_refresh)
                }
            }
            if (hasMore) item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                MediaAction(if (loading) "正在加载…" else "加载更多演职人员", onMore, enabled = !loading)
            }
            if (people.isEmpty() && !hasMore && !loading && error == null) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                Text("暂无演职员资料", style = MediaType.body, color = colors.secondary)
            }
        }
    }
}

@Composable
private fun TvCreditCard(person: TvMediaPerson, imageLoader: ImageLoader, onClick: () -> Unit, modifier: Modifier) {
    val colors = LocalMediaColors.current
    val focus = LocalTvMediaFocusBinding.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MediaSurface({ focus?.onOpen?.invoke(person.id, "person"); onClick() },
            Modifier.fillMaxWidth().aspectRatio(1f).tvMediaReturnFocus(person.id, "person").semantics { contentDescription = "${person.name} ${person.roleLabel}" }, artworkStyle = MediaArtworkStyle.Detail) {
            MediaArtwork(person.portrait, imageLoader, Modifier.fillMaxSize(), Art.drawable.fileway_ic_person)
        }
        Text(person.name, style = MediaType.itemTitle, color = colors.text, minLines = 1, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
        Text(person.roleLabel, style = MediaType.secondary, color = colors.secondary, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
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
    Box(modifier) {
        if (preview != null) preview()
        else if (item.backdrop == null) MediaHeroCanvas(item, imageLoader, Modifier.matchParentSize())
        else MediaArtwork(item.backdrop, imageLoader, Modifier.matchParentSize().offset(y = (-22).dp), decorative = true)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to Color(0xE3040A0D), .26f to Color(0xBD050D10), .48f to Color(0x70081214), .7f to Color.Transparent))
            .background(Brush.verticalGradient(0f to Color(0xD6050B0E), .21f to Color.Transparent,
                .45f to Color.Transparent, .57f to Color(0x4F071013), .93f to TvRibbonColors.background)))
    }
}

@Composable
private fun DetailInfo(label: String, action: String, modifier: Modifier, overview: Boolean = false, onClick: () -> Unit) {
    MediaSurface(onClick, modifier.semantics { contentDescription = "$action，$label" },
        container = if (overview) Color.Transparent else Color(0xA60A1417)) {
        Row(Modifier.padding(horizontal = if (overview) 2.dp else 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f, fill = false), style = if (overview) tvTextStyle(15f, 23.25f) else MediaType.badge,
                maxLines = if (overview) 2 else 1, color = TvRibbonColors.text, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(5.dp))
            Icon(painterResource(Art.drawable.fileway_ic_arrow_forward), null, Modifier.size(16.dp), tint = TvRibbonColors.secondary)
        }
    }
}

@Composable
private fun DetailPortrait(person: TvMediaPerson, imageLoader: ImageLoader, onPerson: ((String) -> Unit)?, size: Dp) {
    val focus = LocalTvMediaFocusBinding.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val interactive = LocalTvInteractive.current && onPerson != null
    val ring = when {
        interactive && focused -> Color(0xFFDDFFF1)
        interactive && hovered -> TvRibbonColors.secondary
        else -> Color.Transparent
    }
    Box(Modifier.size(size + 10.dp).tvMediaReturnFocus(person.id, "person")
        .semantics { contentDescription = "${person.name} ${person.roleLabel}" }
        .border(2.5.dp, ring, CircleShape).clip(CircleShape)
        .clickable(interactionSource = source, indication = null, enabled = interactive) {
            focus?.onOpen?.invoke(person.id, "person")
            onPerson?.invoke(person.id)
        }, contentAlignment = Alignment.Center) {
        MediaArtwork(person.portrait, imageLoader, Modifier.size(size).clip(CircleShape), Art.drawable.fileway_ic_person)
    }
}
