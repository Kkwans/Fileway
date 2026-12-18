package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.data.MediaCatalogRowId
import kotlinx.coroutines.delay
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.LocalTvLayout
import io.github.kkwans.fileway.tv.TvLoadingSkeleton
import io.github.kkwans.fileway.tv.TvSkeleton

private val MediaHeroHeight = 380.dp

/** Stateless navigation/playback boundary. Keep scrollState in the owning route for return restoration. */
@Composable
fun TvMediaHome(
    state: TvMediaHomeState,
    imageLoader: ImageLoader,
    onItem: (String) -> Unit,
    onContinue: (String) -> Unit,
    modifier: Modifier = Modifier,
    onPlay: ((String) -> Unit)? = null,
    onContinueOptions: ((String) -> Unit)? = null,
    onRetryContinue: (() -> Unit)? = null,
    onMoreContinue: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onRetryShelf: ((String) -> Unit)? = null,
    onMoreShelf: ((String) -> Unit)? = null,
    onRetryRow: ((MediaCatalogRowId) -> Unit)? = null,
    onMoreRow: ((MediaCatalogRowId) -> Unit)? = null,
    onCategory: ((String) -> Unit)? = null,
    onManageLibrary: (() -> Unit)? = null,
    autoRotate: Boolean = true,
    interactionPaused: Boolean = false,
    scrollState: LazyListState = rememberLazyListState(),
    libraryOnly: Boolean = false,
    navigation: @Composable () -> Unit = {},
) {
    val colors = LocalMediaColors.current
    val catalog = state.shelves.firstOrNull { it.id == "catalog" }
    val showCatalog = catalog != null && tvMediaCatalogShelfVisible(catalog, state.categories)
    val shelves = state.shelves.mapNotNull { shelf ->
        if (shelf.id == "catalog") shelf.takeIf { showCatalog } else shelf.takeIf(::tvMediaShelfVisible)
    }
    val rows = state.rows.mapNotNull { row -> tvMediaHomeRowShelf(row)?.let { row.rowId to it } }
        .filter { (_, shelf) -> tvMediaShelfVisible(shelf) }
    val hasContent = state.featured.isNotEmpty() || state.continuing.isNotEmpty() || rows.isNotEmpty() || shelves.isNotEmpty()
    val initialLoading = state.loading
    val layout = LocalTvLayout.current
    if (initialLoading && !hasContent && state.error == null) {
        TvLoadingSkeleton(if (libraryOnly) TvSkeleton.LIBRARY else TvSkeleton.HOME, modifier.fillMaxSize())
        return
    }
    val currentOnMoreShelf by rememberUpdatedState(onMoreShelf)
    LaunchedEffect(scrollState, catalog?.hasMore, catalog?.loading, catalog?.error, onMoreShelf != null) {
        if (catalog?.hasMore != true || catalog.loading || catalog.error != null || onMoreShelf == null) return@LaunchedEffect
        snapshotFlow { scrollState.layoutInfo.visibleItemsInfo.any { it.key == "shelf:catalog:more" } }.collect { visible ->
            if (visible) currentOnMoreShelf?.invoke("catalog")
        }
    }
    BoxWithConstraints(modifier.fillMaxSize().background(colors.canvas)) {
        val catalogWidth = mediaCardWidth(maxWidth, 128.dp, 6)
        val catalogColumns = ((maxWidth - MediaLayout.pageInset * 2 + MediaLayout.itemGap) /
            (catalogWidth + MediaLayout.itemGap)).toInt().coerceAtLeast(1)
        val catalogRows = catalog?.let { tvMediaCatalogRows(it.items, catalogColumns) }.orEmpty()
        LazyColumn(state = scrollState, modifier = Modifier.fillMaxSize().padding(top = layout.contentTop),
            contentPadding = PaddingValues(bottom = layout.vertical), verticalArrangement = Arrangement.spacedBy(MediaLayout.sectionGap)) {
            if (libraryOnly) item(key = "navigation", contentType = "filters") { navigation() }
            if (!libraryOnly) {
            if (state.featured.isNotEmpty()) item(key = "featured") {
                MediaFeaturedCarousel(state.scopeKey, state.featured.take(5), imageLoader, onItem, onPlay,
                    autoRotate, interactionPaused)
            } else if (initialLoading) item(key = "featured-skeleton") {
                MediaHeroSkeleton()
            }
            if (state.error != null) item(key = "status-error") { MediaStatus(state.error, onRetry, compact = hasContent) }
            if (state.continuing.isNotEmpty() || state.continueLoading || state.continueError != null || state.continueHasMore || initialLoading) item(key = "continue") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MediaSectionTitle("继续观看")
                    state.continueError?.let { MediaStatus(it, onRetryContinue, compact = true) }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val cardWidth = mediaCardWidth(maxWidth, 200.dp, 4)
                        LazyRow(Modifier.focusGroup(), contentPadding = MediaLayout.rowPadding,
                            horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap)) {
                            items(state.continuing, key = { it.id }) { entry ->
                                MediaContinueCard(entry, imageLoader, { onContinue(entry.id) },
                                    onContinueOptions?.let { { it(entry.id) } }, cardWidth)
                            }
                            if (state.continueHasMore && onMoreContinue != null) item(key = "more") {
                                MediaAction(if (state.continueLoading) "正在加载…" else "查看更多",
                                    onMoreContinue, enabled = !state.continueLoading)
                            }
                        }
                    }
                    if (state.continuing.isEmpty() && (initialLoading || state.continueLoading)) MediaContinueSkeleton()
                }
            }
            items(rows, key = { "row:${it.first}" }) { (rowId, shelf) ->
                if (shelf.items.isEmpty() && shelf.loading) {
                    MediaShelfSkeleton(shelf.title, mediaCardWidth(maxWidth, 128.dp, 6))
                } else MediaShelf(shelf, imageLoader, onItem,
                    onRetry = onRetryRow?.let { { it(rowId) } },
                    onMore = onMoreRow?.let { { it(rowId) } })
            }
            if (initialLoading) {
                val presentRows = rows.mapTo(mutableSetOf()) { it.first }
                listOf(MediaCatalogRowId.RECENTLY_ADDED, MediaCatalogRowId.RECENTLY_UPDATED_SERIES)
                    .filterNot(presentRows::contains)
                    .forEach { rowId ->
                        item(key = "row:$rowId") {
                            MediaShelfSkeleton(if (rowId == MediaCatalogRowId.RECENTLY_ADDED) "最近入库" else "最近更新剧集",
                                mediaCardWidth(maxWidth, 128.dp, 6))
                        }
                    }
            }
            if (initialLoading && !showCatalog) item(key = "shelf:catalog:header") {
                MediaCatalogSkeleton(catalogWidth)
            }
            }
            state.shelves.forEach { shelf ->
                if (shelf.id == "catalog") {
                    if (showCatalog) {
                        item(key = "shelf:catalog:header") {
                            if (shelf.items.isEmpty() && shelf.loading) MediaCatalogSkeleton(catalogWidth)
                            else MediaCatalogHeader(shelf, state.categories, state.selectedCategory,
                                onRetryShelf?.let { { it(shelf.id) } }, onCategory)
                        }
                        catalogRows.forEachIndexed { index, row ->
                            item(key = "shelf:catalog:row:$index") {
                                MediaCatalogGridRow(row, catalogWidth, imageLoader, onItem)
                            }
                        }
                        if (shelf.hasMore && onMoreShelf != null) item(key = "shelf:catalog:more") {
                            MediaAction(if (shelf.loading) "正在加载…" else "加载更多影视",
                                { onMoreShelf(shelf.id) }, Modifier.padding(horizontal = MediaLayout.pageInset),
                                enabled = !shelf.loading)
                        }
                    }
                } else if (tvMediaShelfVisible(shelf)) item(key = "shelf:${shelf.id}") {
                    MediaShelf(shelf, imageLoader, onItem, onRetryShelf)
                }
            }
            if (!hasContent && !state.loading && state.error == null) item(key = "empty") {
                Column(Modifier.fillMaxWidth().padding(horizontal = MediaLayout.pageInset, vertical = 64.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(state.emptyTitle, style = MediaType.pageTitle, color = colors.text)
                    Text(state.emptyMessage, Modifier.widthIn(max = 520.dp), style = MediaType.body, color = colors.secondary)
                    if (onManageLibrary != null) MediaAction("管理片库", onManageLibrary,
                        primary = true, icon = Art.drawable.fileway_ic_library)
                }
            }
        }
    }
}

@Composable
private fun MediaHeroSkeleton() {
    val colors = LocalMediaColors.current
    Column(
        Modifier.fillMaxWidth().height(MediaHeroHeight).background(colors.surface, MediaLayout.shape).padding(MediaLayout.pageInset),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.width(96.dp).height(14.dp).background(colors.raised, RoundedCornerShape(4.dp)))
        Box(Modifier.width(300.dp).height(38.dp).background(colors.raised, RoundedCornerShape(6.dp)))
        Box(Modifier.width(420.dp).height(18.dp).background(colors.raised, RoundedCornerShape(4.dp)))
        Box(Modifier.width(360.dp).height(18.dp).background(colors.raised, RoundedCornerShape(4.dp)))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(148.dp).height(48.dp).background(colors.raised, MediaLayout.shape))
            Box(Modifier.width(112.dp).height(48.dp).background(colors.raised, MediaLayout.shape))
        }
    }
}

@Composable
private fun MediaContinueSkeleton() {
    val colors = LocalMediaColors.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = mediaCardWidth(maxWidth, 200.dp, 4)
        Row(Modifier.fillMaxWidth().padding(horizontal = MediaLayout.pageInset),
            horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap)) {
            repeat(4) {
                Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(colors.raised, MediaLayout.shape))
                    Box(Modifier.fillMaxWidth(.72f).height(40.dp).background(colors.raised, RoundedCornerShape(4.dp)))
                    Box(Modifier.fillMaxWidth(.46f).height(20.dp).background(colors.raised, RoundedCornerShape(4.dp)))
                    Box(Modifier.fillMaxWidth(.58f).height(16.dp).background(colors.raised, RoundedCornerShape(4.dp)))
                }
            }
        }
    }
}

@Composable
private fun MediaShelfSkeleton(title: String, width: Dp) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MediaSectionTitle(title)
        MediaPosterSkeletonRow(width, 6)
    }
}

@Composable
private fun MediaCatalogSkeleton(width: Dp) {
    val colors = LocalMediaColors.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MediaSectionTitle("我的片库")
        Row(Modifier.fillMaxWidth().padding(horizontal = MediaLayout.pageInset),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(4) {
                Box(Modifier.width(88.dp).height(48.dp).background(colors.raised, MediaLayout.shape))
            }
        }
        repeat(2) { MediaPosterSkeletonRow(width, 6) }
    }
}

@Composable
private fun MediaPosterSkeletonRow(width: Dp, count: Int) {
    val colors = LocalMediaColors.current
    Row(Modifier.fillMaxWidth().padding(horizontal = MediaLayout.pageInset),
        horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap)) {
        repeat(count) {
            Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth().height(width * 1.5f).background(colors.raised, MediaLayout.shape))
                Box(Modifier.fillMaxWidth(.82f).height(40.dp).background(colors.raised, RoundedCornerShape(4.dp)))
                Box(Modifier.fillMaxWidth(.48f).height(20.dp).background(colors.raised, RoundedCornerShape(4.dp)))
            }
        }
    }
}

@Composable
private fun MediaCatalogHeader(
    shelf: TvMediaShelf,
    categories: List<TvMediaCategory>,
    selectedCategory: String?,
    onRetry: (() -> Unit)?,
    onCategory: ((String) -> Unit)?,
) {
    val colors = LocalMediaColors.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MediaSectionTitle("我的片库")
        if (categories.isNotEmpty() && onCategory != null) LazyRow(Modifier.fillMaxWidth().focusGroup(),
            contentPadding = MediaLayout.rowPadding, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(categories, key = { it.id }) { category ->
                val active = category.id == selectedCategory
                val focus = LocalTvMediaFocusBinding.current
                Column {
                    MediaSurface({
                        focus?.onOpen?.invoke(category.id, "category")
                        onCategory(category.id)
                    }, Modifier.heightIn(min = 48.dp).tvMediaReturnFocus(category.id, "category"), selected = active,
                        container = Color.Transparent, selectionContainer = false,
                        contentColor = if (active) colors.accent else colors.secondary) {
                        Text(category.label, Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            style = MediaType.action, maxLines = 1)
                    }
                    Box(Modifier.align(Alignment.CenterHorizontally).width(if (active) 24.dp else 0.dp).height(2.dp)
                        .background(if (active) colors.accent else Color.Transparent))
                }
            }
        }
        shelf.error?.let { MediaStatus(it, onRetry, compact = true) }
        if (shelf.items.isEmpty() && shelf.loading) MediaLoadingStatus("正在加载片库…", compact = true)
        if (shelf.items.isEmpty() && !shelf.loading && shelf.error == null && !shelf.hasMore) {
            Text("这个分类还没有内容。", Modifier.padding(horizontal = MediaLayout.pageInset),
                style = MediaType.body, color = colors.secondary)
        }
    }
}

@Composable
private fun MediaCatalogGridRow(items: List<TvMediaCard>, width: Dp, imageLoader: ImageLoader, onItem: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = MediaLayout.pageInset).focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap)) {
        items.forEach { item -> MediaPoster(item, imageLoader, { onItem(item.id) }, width = width) }
    }
}

@Composable
private fun MediaFeaturedCarousel(
    scopeKey: String, entries: List<TvMediaCard>, imageLoader: ImageLoader,
    onItem: (String) -> Unit, onPlay: ((String) -> Unit)?, autoRotate: Boolean, interactionPaused: Boolean,
) {
    val colors = LocalMediaColors.current
    var activeId by rememberSaveable(scopeKey) { mutableStateOf(tvMediaFeaturedInitialId(entries)) }
    // A reordered list must not retarget the focused action. Disappearance is treated
    // as invalidation, including both a top-five eviction and permission revocation:
    // never retain an old artwork/payload or silently fall back to another work.
    val index = entries.indexOfFirst { it.id == activeId }
    val current = entries.getOrNull(index)
    var containsFocus by remember(scopeKey) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val clearInvalidatedFocus = current == null && containsFocus
    LaunchedEffect(scopeKey, activeId, current == null) {
        if (clearInvalidatedFocus) focusManager.clearFocus(force = true)
    }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val ids = entries.map { it.id }
    val mayRotate = autoRotate && !interactionPaused && !containsFocus && windowFocused &&
        lifecycle.isAtLeast(Lifecycle.State.RESUMED) && entries.size > 1 && current != null
    LaunchedEffect(scopeKey, ids, activeId, mayRotate) {
        if (mayRotate) {
            delay(8_000)
            activeId = entries[(index + 1) % entries.size].id
        }
    }
    if (current == null) {
        // This is a different action node from the former Details/Play buttons. A
        // pending press cannot become an action on the replacement work. Recovery
        // requires an explicit new selection; auto-rotation stays paused meanwhile.
        key(scopeKey, "invalidated-feature") {
            Column(Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.padding(horizontal = MediaLayout.pageInset, vertical = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("最近入库内容已更新", style = MediaType.sectionTitle, color = colors.text)
                    Text("当前影视已不在此列表中，请重新选择。", style = MediaType.body, color = colors.secondary)
                    if (entries.isNotEmpty()) MediaAction("重新浏览", {
                        tvMediaFeaturedInitialId(entries)?.let { activeId = it }
                    }, icon = Art.drawable.fileway_ic_refresh)
                }
            }
        }
        return
    }
    Box(Modifier.fillMaxWidth().onFocusChanged { containsFocus = it.hasFocus }.focusGroup()) {
        MediaHeroCanvas(current, imageLoader, Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().height(MediaHeroHeight)
            .padding(start = MediaLayout.pageInset, end = MediaLayout.pageInset, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.width(3.dp).height(17.dp).background(colors.accent, RoundedCornerShape(2.dp)))
                Text("最近入库", style = MediaType.secondary, color = colors.secondary)
            }
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(current.title, style = MediaType.workTitle, color = colors.text,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                current.originalTitle?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MediaType.secondary, color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (current.metadataLabel.isNotBlank()) Text(current.metadataLabel, Modifier.alignByBaseline(),
                        style = MediaType.body, color = colors.text)
                    current.primaryRating?.let {
                        Text("${it.source.label} ${it.valueLabel}", Modifier.alignByBaseline(), style = MediaType.badge, color = colors.score)
                    }
                }
                current.overview?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MediaType.body, color = colors.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
            key(scopeKey, current.id) {
                val focus = LocalTvMediaFocusBinding.current
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MediaAction("查看详情", { focus?.onOpen?.invoke(current.id, "hero"); onItem(current.id) },
                        Modifier.tvMediaReturnFocus(current.id, "hero"), primary = true)
                    if (onPlay != null && current.canPlay) MediaQuietAction("播放", {
                        focus?.onOpen?.invoke(current.id, "hero-play"); onPlay(current.id)
                    }, Modifier.tvMediaReturnFocus(current.id, "hero-play"), icon = Art.drawable.fileway_ic_play_arrow)
                }
            }
            if (entries.size > 1) Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                MediaIconAction("上一部", { activeId = entries[(index - 1 + entries.size) % entries.size].id },
                    Art.drawable.fileway_ic_arrow_back)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(entries.size) { dot ->
                        Box(Modifier.width(if (dot == index) 18.dp else 10.dp).height(3.dp)
                            .background(if (dot == index) colors.accent else colors.secondary.copy(alpha = .35f), RoundedCornerShape(2.dp)))
                    }
                }
                Text("${index + 1} / ${entries.size}", style = MediaType.secondary, color = colors.secondary)
                MediaIconAction("下一部", { activeId = entries[(index + 1) % entries.size].id }, Art.drawable.fileway_ic_arrow_forward)
            }
            }
        }
        }
    }
}

@Composable
private fun MediaContinueCard(
    entry: TvMediaContinueItem, imageLoader: ImageLoader, onClick: () -> Unit, onOptions: (() -> Unit)?,
    width: androidx.compose.ui.unit.Dp,
) {
    val colors = LocalMediaColors.current
    val focus = LocalTvMediaFocusBinding.current
    Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MediaSurface({ focus?.onOpen?.invoke(entry.id, "continue"); onClick() },
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).tvMediaReturnFocus(entry.id, "continue")
            .semantics { contentDescription = "继续观看 ${entry.item.title} ${entry.episodeLabel.orEmpty()}" },
            enabled = entry.item.canPlay && !entry.removing) {
            MediaArtwork(entry.item.backdrop ?: entry.item.poster, imageLoader, Modifier.fillMaxSize(),
                fallbackIcon = Art.drawable.fileway_ic_play_arrow)
            MediaProgress(entry.progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(7.dp))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(entry.item.title, style = MediaType.itemTitle, color = colors.text,
                    minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                listOfNotNull(entry.episodeLabel, if (entry.removing) "正在移出…" else entry.remainingLabel, entry.item.availabilityLabel)
                    .filter(String::isNotBlank).forEach { label ->
                        Text(label, style = MediaType.secondary, color = colors.secondary,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
            }
            if (onOptions != null) MediaIconAction("${entry.item.title} · 更多", {
                focus?.onOpen?.invoke(entry.id, "continue"); onOptions()
            }, Art.drawable.fileway_ic_more_horiz, enabled = !entry.removing)
        }
    }
}
