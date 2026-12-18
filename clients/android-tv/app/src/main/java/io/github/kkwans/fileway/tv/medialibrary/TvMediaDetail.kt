package io.github.kkwans.fileway.tv.medialibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Icon
import io.github.kkwans.fileway.tv.LocalTvLayout
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.data.MediaTechnicalFormatter
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.LocalTvInteractive
import io.github.kkwans.fileway.tv.TvRemoteDialogKeys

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
    onRelated: ((String) -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onRetryUserState: (() -> Unit)? = null,
    onRetryEpisodes: (() -> Unit)? = null,
    scrollState: LazyListState = rememberLazyListState(),
    onAllEpisodes: (() -> Unit)? = null,
    onCollection: ((String) -> Unit)? = null,
) {
    val colors = LocalMediaColors.current
    val focus = LocalTvMediaFocusBinding.current
    var jumpOpen by rememberSaveable(state.scopeKey, state.item.id) { mutableStateOf(false) }
    val seasonListState = rememberLazyListState()
    TvMediaRowLoadMore(seasonListState, state.seasonsHasMore, state.seasonsLoading, state.seasonsError,
        onMoreSeasons, empty = state.seasons.isEmpty())
    val episodeListState = key(state.selectedSeasonId) { rememberLazyListState() }
    TvMediaRowLoadMore(episodeListState, onMoreEpisodes != null, state.episodesLoading, state.episodesError,
        onMoreEpisodes, empty = state.episodes.isEmpty())
    val safe = LocalTvLayout.current
    val backInset = Modifier.padding(start = safe.horizontal - 4.dp, top = safe.vertical - 4.dp)
    val item = state.item
    val scope = rememberCoroutineScope()
    val hero = remember { FocusRequester() }
    val rememberedActions = remember(state.scopeKey, item.id) { mutableMapOf<String, FocusRequester>() }
    var lastAction by rememberSaveable(state.scopeKey, item.id) { mutableStateOf("") }
    @Composable
    fun actionFocus(id: String): Modifier {
        val requester = remember(id) { FocusRequester() }
        DisposableEffect(id, requester) {
            rememberedActions[id] = requester
            onDispose { rememberedActions.remove(id) }
        }
        return Modifier.focusRequester(requester).onFocusChanged { if (it.isFocused) lastAction = id }
            .tvMediaReturnFocus(item.id, id)
    }
    val casts = rememberLazyListState()
    val links = rememberLazyListState()
    val collections = state.collectionItems.takeIf { onCollection != null }.orEmpty()
    val related = state.related.takeIf { onRelated != null }.orEmpty()
    val hasEpisodes = state.seasons.isNotEmpty() || state.seasonsHasMore || state.episodes.isNotEmpty() ||
        state.episodesLoading || state.episodesError != null || state.seasonsLoading
    val cold = state.loading && !item.canPlay && state.people.isEmpty() && !hasEpisodes &&
        item.backdrop == null && item.poster == null && item.metadataLabel.isBlank() && state.error == null
    var info by rememberSaveable(state.scopeKey, item.id) { mutableStateOf("") }
    val ratings = item.ratings.filter { it.valueLabel.isNotBlank() }
    val badges = state.technical?.let(MediaTechnicalFormatter::badges).orEmpty()
    val lines = state.technical?.let(MediaTechnicalFormatter::lines).orEmpty()
    val progress = (state.progress ?: item.progress)?.takeIf { it.isFinite() && it > 0f && it < 1f }
    val peopleIndex = if (hasEpisodes) 2 else 1
    val linkIndex = peopleIndex + if (state.people.isEmpty()) 0 else 1
    LaunchedEffect(focus?.targetOrigin, focus?.targetId, cold, state.episodes.size, state.people.size, linkIndex) {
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
            "poster" -> reveal(linkIndex, links, related.indexOfFirst { it.id == id }.let { if (it < 0) -1 else it + collections.size })
            "detail-all-episodes", "season" -> if (hasEpisodes && scrollState.layoutInfo.visibleItemsInfo.none { it.index == 1 }) scrollState.scrollToItem(1)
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
                    val playable = onPlay != null && item.canPlay
                    DetailBackButton("返回", onBack,
                        backInset.then(if (!playable && onSources == null) Modifier.focusRequester(hero) else Modifier)
                            .tvMediaReturnFocus(item.id, "detail-back"))
                    // Reserve space for the copy only. The back control stays on the safe edge
                    // even when metadata arrives late, and long titles grow down into the list.
                    val sparse = item.overview.isNullOrBlank() && ratings.isEmpty() && badges.isEmpty() && lines.isEmpty()
                    val actionTop = if (sparse && !hasEpisodes) 234.dp else if (hasEpisodes) 270.dp else 258.dp
                    val copyHeight = actionTop - minOf(safe.vertical, 36.dp) - 44.dp
                    Column(Modifier.padding(horizontal = safe.horizontal).widthIn(max = 465.dp).fillMaxWidth()
                        .heightIn(min = copyHeight).padding(top = 6.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)) {
                        var overflow by remember(item.title) { mutableStateOf(false) }
                        Text(item.title, style = MediaType.workTitle, color = colors.text, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, onTextLayout = { overflow = it.hasVisualOverflow })
                        if (overflow) MediaQuietAction("完整片名", { info = "片名" })
                        item.originalTitle?.takeIf { it.isNotBlank() && !it.equals(item.title, true) }?.let {
                            Text(it, style = MediaType.secondary, color = colors.secondary)
                        }
                        val metadata = listOfNotNull(item.yearLabel, item.countryLabel, item.genreLabel, item.kindLabel, item.extentLabel)
                            .filter(String::isNotBlank).distinct().joinToString(" · ")
                        if (metadata.isNotBlank()) Text(metadata, style = tvTextStyle(14, 20), color = colors.text)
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
                        listOfNotNull(item.availabilityLabel, state.sourceSummary).filter(String::isNotBlank).forEach {
                            Text(it, style = MediaType.secondary, color = colors.secondary)
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).focusGroup()
                        .padding(horizontal = safe.horizontal, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (playable && onPlay != null) key("play") {
                            Box {
                                val percent = progress?.let { " · ${(it * 100).toInt()}%" }.orEmpty()
                                MediaAction(state.playLabel + percent, { focus?.onOpen?.invoke(item.id, "detail-play"); onPlay() },
                                    Modifier.focusRequester(hero).then(actionFocus("detail-play")),
                                    primary = true, icon = Art.drawable.fileway_ic_play_filled)
                                if (progress != null) Box(Modifier.matchParentSize().padding(horizontal = 19.dp, vertical = 4.dp)) {
                                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(3.dp)
                                        .background(Color(0xFF45977B), CircleShape))
                                }
                            }
                        }
                        if (onSources != null) key("sources") {
                            MediaAction(if (state.sourceCount > 1) "切换片源" else "查看片源",
                                { focus?.onOpen?.invoke(item.id, "detail-sources"); onSources() },
                                Modifier.then(if (!playable) Modifier.focusRequester(hero) else Modifier)
                                    .then(actionFocus("detail-sources")), icon = Art.drawable.fileway_ic_expand_more)
                        }
                        if (onToggleFavorite != null) key("favorite") {
                            TvRibbonAction(onToggleFavorite, actionFocus("detail-favorite"), enabled = !state.userStateBusy, selected = state.favorite,
                                iconLabel = if (state.favorite) "取消收藏" else "收藏") {
                                Icon(painterResource(Art.drawable.fileway_ic_bookmark), null, Modifier.size(21.dp))
                            }
                        }
                        if (onDownload != null) key("download") {
                            TvRibbonAction({ focus?.onOpen?.invoke(item.id, "detail-download"); onDownload() },
                                actionFocus("detail-download"), iconLabel = "下载") {
                                Icon(painterResource(Art.drawable.fileway_ic_download), null, Modifier.size(21.dp))
                            }
                        }
                        if (onToggleWatched != null) key("watched") {
                            MediaQuietAction(if (state.watched) "已看" else "标记已看", onToggleWatched, actionFocus("detail-watched"),
                                selected = state.watched, enabled = !state.userStateBusy, icon = Art.drawable.fileway_ic_visibility)
                        }
                        if (onPlayFromStart != null && playable) key("restart") {
                            MediaQuietAction("从头播放", onPlayFromStart, actionFocus("detail-restart"), icon = Art.drawable.fileway_ic_restart)
                        }
                        if (onDownloadSeason != null) key("download-season") {
                            MediaAction("下载本季", onDownloadSeason, actionFocus("detail-download-season"))
                        }
                        if (onDownloadSeries != null) key("download-series") {
                            MediaAction("下载整剧", onDownloadSeries, actionFocus("detail-download-series"))
                        }
                    }
                    if (state.error != null) MediaStatus(state.error, onRetry, compact = true)
                    if (state.userStateBusy) MediaInlineLoading("正在更新观看状态…")
                    if (state.userStateError != null) MediaStatus(state.userStateError, onRetryUserState, compact = true)
                    if (state.loading) MediaInlineLoading("正在更新影视资料…")
                }
            }
            if (hasEpisodes) item(key = "episodes") {
                Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = safe.horizontal), verticalAlignment = Alignment.CenterVertically) {
                        SeasonStrip(state, seasonListState, onSeason, onMoreSeasons, Modifier.weight(1f))
                        if (onJumpEpisode != null) MediaQuietAction("跳集", { jumpOpen = true },
                            enabled = !state.episodesLoading)
                        if (onAllEpisodes != null) MediaQuietAction(
                            if (onMoreEpisodes == null && !state.episodesLoading && state.episodes.isNotEmpty()) "全部 ${state.episodes.size} 集" else "全部剧集",
                            { focus?.onOpen?.invoke(item.id, "detail-all-episodes"); onAllEpisodes() },
                            Modifier.tvMediaReturnFocus(item.id, "detail-all-episodes"))
                        if (onAllPeople != null && state.people.isNotEmpty()) MediaQuietAction("演职人员", onAllPeople)
                    }
                    if (state.episodesLoading) MediaInlineLoading("正在加载剧集…")
                    if (state.episodesError != null) MediaStatus(state.episodesError, onRetryEpisodes, compact = true)
                    if (state.episodes.isEmpty() && !state.episodesLoading && state.episodesError == null && !state.seasonsLoading)
                        MediaStatus("这一季尚未收录剧集。", compact = true)
                    val width = mediaCardWidth(safe.width, 171.dp, 4)
                    LazyRow(state = episodeListState, modifier = Modifier.focusGroup(), contentPadding = MediaLayout.rowPadding,
                        horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap)) {
                        items(state.episodes, key = { it.id }) { episode ->
                            val title = tvMediaEpisodeTitle(episode.numberLabel, episode.title)
                            Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                MediaSurface({ focus?.onOpen?.invoke(episode.id, "episode"); onEpisode?.invoke(episode.id) },
                                    Modifier.fillMaxWidth().aspectRatio(16f / 9f).tvMediaReturnFocus(episode.id, "episode")
                                        .semantics { contentDescription = title }, enabled = onEpisode != null && episode.canPlay,
                                    artworkStyle = MediaArtworkStyle.Detail) {
                                    MediaArtwork(episode.still, imageLoader, Modifier.fillMaxSize())
                                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(.4f to Color.Transparent, 1f to Color(0xD9050A10))))
                                    Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp)) {
                                        Text(episode.numberLabel, Modifier.weight(1f), style = MediaType.itemTitle, color = colors.text)
                                        episode.progressLabel()?.let { Text(it, style = MediaType.badge, color = colors.accent) }
                                    }
                                    MediaProgress(episode.progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(title.removePrefix(episode.numberLabel + " · "), Modifier.weight(1f), style = MediaType.itemTitle,
                                        color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    episode.extentLabel?.let { Text(it, Modifier.widthIn(max = width * .5f),
                                        style = MediaType.secondary, color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                }
                                episode.availabilityLabel?.takeIf(String::isNotBlank)?.let {
                                    Text(it, style = MediaType.secondary, color = colors.secondary)
                                }
                                if (onEpisodeOptions != null) MediaQuietAction("版本与资料", { onEpisodeOptions(episode.id) },
                                    Modifier.tvMediaReturnFocus(episode.id, "episode-options"), icon = Art.drawable.fileway_ic_more_horiz)
                            }
                        }
                        if (onMoreEpisodes != null) item("more") {
                            MediaAction("更多剧集", onMoreEpisodes, enabled = !state.episodesLoading)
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
            if (collections.isNotEmpty() || related.isNotEmpty()) item("links") {
                Column(Modifier.padding(top = 20.dp)) {
                    MediaSectionTitle(when {
                        collections.isEmpty() -> "相关推荐"
                        related.isEmpty() -> "所属系列"
                        else -> "所属系列与推荐"
                    })
                    val width = mediaCardWidth(safe.width, 171.dp, 4)
                    LazyRow(state = links, modifier = Modifier.focusGroup(), contentPadding = MediaLayout.rowPadding,
                        horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap)) {
                        items(collections + related, key = { (if (it in collections) "collection:" else "work:") + it.id }) { card ->
                            val collection = card in collections
                            val origin = if (collection) "detail-collection" else "poster"
                            Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                MediaSurface({
                                    focus?.onOpen?.invoke(card.id, origin)
                                    (if (collection) onCollection else onRelated)?.invoke(card.id)
                                }, Modifier.fillMaxWidth().aspectRatio(16f / 9f).tvMediaReturnFocus(card.id, origin),
                                    artworkStyle = MediaArtworkStyle.Detail) {
                                    MediaArtwork(card.backdrop ?: card.poster, imageLoader, Modifier.fillMaxSize())
                                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(.3f to Color.Transparent, 1f to Color(0xE6071012))))
                                    Text(card.title, Modifier.align(Alignment.BottomStart).padding(10.dp), style = MediaType.itemTitle,
                                        color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Text(card.metadataLabel.ifBlank { if (collection) "查看合集" else "作品详情" },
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
        val close = remember { FocusRequester() }
        val interactive = LocalTvInteractive.current
        val textScroll = rememberScrollState()
        Dialog(onDismissRequest = { if (interactive) info = "" }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            if (interactive) TvRemoteDialogKeys { info = "" }
            LaunchedEffect(interactive) { if (interactive) withFrameNanos { close.requestFocus() } }
            Column(Modifier.padding(safe.horizontal, safe.vertical).widthIn(max = 570.dp)
                .onPreviewKeyEvent { event ->
                    if (!interactive || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val delta = when (event.key) {
                        Key.DirectionDown -> 1f
                        Key.DirectionUp -> -1f
                        else -> return@onPreviewKeyEvent false
                    }
                    scope.launch { textScroll.scrollBy(delta * textScroll.viewportSize * .65f) }
                    true
                }
                .background(colors.canvas, RoundedCornerShape(19.dp)).padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(info, Modifier.weight(1f), style = MediaType.pageTitle, color = colors.text)
                    MediaIconAction("关闭", { info = "" }, Art.drawable.fileway_ic_close, Modifier.focusRequester(close))
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(textScroll), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val entries = when (info) {
                        "评分" -> ratings.map { listOfNotNull(it.source.label, it.detailValueLabel, it.countLabel).joinToString("   ") }
                        "技术信息" -> listOf(badges.joinToString(" · ")) + lines
                        "片名" -> listOf(item.title)
                        else -> listOfNotNull(item.overview)
                    }
                    entries.filter(String::isNotBlank).forEach { Text(it, style = MediaType.body, color = colors.text) }
                }
            }
        }
    }
    if (jumpOpen && onJumpEpisode != null) TvEpisodeJumpDialog(
        onDismiss = { jumpOpen = false },
        onSubmit = { number -> onJumpEpisode(number); jumpOpen = false },
    )
}

@Composable
internal fun TvEpisodeJumpDialog(onDismiss: () -> Unit, onSubmit: (Int) -> Unit) {
    val colors = LocalMediaColors.current
    val interactive = LocalTvInteractive.current
    var value by remember { mutableStateOf("") }
    val number = value.toIntOrNull()
    val valid = number != null && number in 1..9999
    val inputFocus = remember { FocusRequester() }
    Dialog(onDismissRequest = { if (interactive) onDismiss() }, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        if (interactive) TvRemoteDialogKeys(onDismiss)
        LaunchedEffect(interactive) { if (interactive) withFrameNanos { inputFocus.requestFocus() } }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 420.dp).padding(24.dp).clip(MediaLayout.shape).background(colors.canvas)
                .padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("跳到第几集", style = MediaType.sectionTitle, color = colors.text)
                Text("集数", style = MediaType.secondary, color = colors.secondary)
                Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(MediaLayout.shape).background(colors.raised)
                    .padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                    BasicTextField(value, { next -> if (next.length <= 4 && next.all(Char::isDigit)) value = next },
                        Modifier.fillMaxWidth().focusRequester(inputFocus), singleLine = true,
                        textStyle = MediaType.body.copy(color = colors.text), cursorBrush = SolidColor(colors.accent),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (number != null && number in 1..9999) onSubmit(number) }),
                        decorationBox = { field ->
                            if (value.isEmpty()) Text("例如 42", style = MediaType.body, color = colors.secondary)
                            field()
                        })
                }
                Text(if (value.isNotEmpty() && !valid) "请输入 1–9999" else "将在当前季内查找",
                    style = MediaType.secondary, color = if (value.isNotEmpty() && !valid) colors.text else colors.secondary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MediaQuietAction("取消", onDismiss, Modifier.weight(1f))
                    MediaAction("跳转", { if (number != null && number in 1..9999) onSubmit(number) }, Modifier.weight(1f),
                        primary = true, enabled = valid)
                }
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
internal fun DetailBackdrop(item: TvMediaCard, imageLoader: ImageLoader, modifier: Modifier) {
    Box(modifier) {
        if (item.backdrop == null) MediaHeroCanvas(item, imageLoader, Modifier.matchParentSize())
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
            Icon(painterResource(Art.drawable.fileway_ic_expand_more), null, Modifier.size(15.dp), tint = TvRibbonColors.secondary)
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
