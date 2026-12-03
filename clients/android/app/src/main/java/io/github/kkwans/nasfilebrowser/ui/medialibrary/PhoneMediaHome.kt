package io.github.kkwans.nasfilebrowser.ui.medialibrary

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.MediaCatalogSort
import io.github.kkwans.nasfilebrowser.data.MediaCatalogQueryCapabilities
import io.github.kkwans.nasfilebrowser.data.MediaLibraryKind
import io.github.kkwans.nasfilebrowser.data.MediaLibrarySummary
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaMenuItem as FilewayMenuItem
import io.github.kkwans.fileway.design.R as Art

internal enum class PhoneMediaPage { HOME, LIBRARIES, CATEGORIES }

private const val PHONE_HOME_PREVIEW_ROWS = 3

internal fun phoneMediaShowsBack(page: PhoneMediaPage): Boolean = page != PhoneMediaPage.HOME

internal fun phoneMediaHomeUsesCompactHeader(page: PhoneMediaPage): Boolean = page == PhoneMediaPage.HOME

internal fun phoneMediaPageForTab(tab: String): PhoneMediaPage = when (tab) {
    "libraries" -> PhoneMediaPage.LIBRARIES
    "categories" -> PhoneMediaPage.CATEGORIES
    else -> PhoneMediaPage.HOME
}

internal fun phoneMediaLibraryCatalogTitle(
    page: PhoneMediaPage,
    selectedLibraryId: String?,
    libraries: List<MediaLibrarySummary>,
    fallback: String,
): String = if (page == PhoneMediaPage.LIBRARIES) {
    libraries.firstOrNull { it.id == selectedLibraryId }?.name ?: "全部媒体库"
} else fallback

internal fun phoneMediaCatalogForPage(entries: List<MediaPoster>, page: PhoneMediaPage, columns: Int = 2): List<MediaPoster> =
    if (page == PhoneMediaPage.HOME) entries.take(columns * PHONE_HOME_PREVIEW_ROWS) else entries

internal fun phoneMediaCatalogColumns(base: Int, density: PhoneMediaDensity): Int =
    if (density == PhoneMediaDensity.COMPACT) (base + 1).coerceAtMost(6) else base

internal fun phoneMediaHomeShowsFeatured(showFeatured: Boolean, hasEntries: Boolean, loading: Boolean = false): Boolean =
    showFeatured && (hasEntries || loading)

internal fun phoneMediaHomeSectionOrder(): List<String> = listOf("continue", "catalog", "updated", "featured")

internal fun phoneMediaCatalogSortOptions(filter: String, capabilities: MediaCatalogQueryCapabilities? = null): List<MediaCatalogSort> =
    (listOf(MediaCatalogSort.NEWEST, MediaCatalogSort.ID) +
        (if (filter == "series") listOf(MediaCatalogSort.UPDATED) else emptyList()) +
        capabilities?.sorts.orEmpty().filter { it in setOf(MediaCatalogSort.TITLE, MediaCatalogSort.RELEASED, MediaCatalogSort.RATING) }).distinct()

internal fun phoneMediaCatalogSortLabel(sort: MediaCatalogSort): String = when (sort) {
    MediaCatalogSort.NEWEST -> "最新加入"
    MediaCatalogSort.ID -> "目录顺序"
    MediaCatalogSort.UPDATED -> "最近更新"
    MediaCatalogSort.TITLE -> "名称"
    MediaCatalogSort.RELEASED -> "上映时间"
    MediaCatalogSort.RATING -> "评分"
}

internal fun phoneMediaCatalogGridKey(page: String, libraryId: String?, category: String, sort: MediaCatalogSort): String =
    listOf(page, libraryId.orEmpty(), category, sort.name).joinToString("\u0000")

internal fun phoneMediaCatalogHeading(sort: MediaCatalogSort): String = when (sort) {
    MediaCatalogSort.NEWEST -> "最近加入"
    MediaCatalogSort.ID -> "全部影视"
    MediaCatalogSort.UPDATED -> "最近更新"
    else -> "全部影视"
}

/** The route owns insets and the actual query. Every visible filter changes that query. */
@Composable internal fun PhoneMediaHome(state: PhoneMediaHomeState, imageLoader: ImageLoader,
    onAction: (PhoneMediaAction) -> Unit, modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(), page: PhoneMediaPage = PhoneMediaPage.HOME,
    libraries: List<MediaLibrarySummary> = emptyList(),
    selectedLibrary: String? = null, onLibrary: (String?) -> Unit = {}, onBack: () -> Unit = {},
    onExit: () -> Unit = {}, navigationPreferences: PhoneMediaDisplayPreferences = PhoneMediaDisplayPreferences()) {
    key(state.scopeKey) {
        var sortOpen by remember { mutableStateOf(false) }
        var continueMenuOpen by remember { mutableStateOf(false) }
        if (page != PhoneMediaPage.HOME) PhoneMediaGridLoadMore(gridState, state.catalog.hasMore,
            state.catalog.loading, state.catalog.problem != null) { onAction(PhoneMediaAction.LoadMore("catalog")) }
        BoxWithConstraints(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            val spec = phoneMediaGridSpec(maxWidth, fontScale)
            val columns = if (state.view == PhoneMediaView.DETAILS && page != PhoneMediaPage.HOME) 1
                else phoneMediaCatalogColumns(spec.columns, state.density).coerceAtMost(if (maxWidth < 360.dp || fontScale > 1.2f) spec.columns else 6)
            val catalog = phoneMediaCatalogForPage(state.catalog.entries, page, columns)
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(start = 23.dp, end = 8.dp).heightIn(min = 60.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(when (page) {
                        PhoneMediaPage.HOME -> "影视中心"
                        PhoneMediaPage.LIBRARIES -> "媒体库"
                        PhoneMediaPage.CATEGORIES -> "分类"
                    }, Modifier.weight(1f).semantics { heading() }, style = PhoneMediaType.pageTitle,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (state.canSearch || state.capabilitiesLoading) MediaIconAction(Art.drawable.fileway_ic_search, "搜索影视",
                        { onAction(PhoneMediaAction.Search) }, enabled = state.canSearch)
                    if (page != PhoneMediaPage.HOME) MediaIconAction(Art.drawable.fileway_ic_sort, "视图与排序", { sortOpen = true })
                    if (page == PhoneMediaPage.HOME) MediaIconAction(Art.drawable.fileway_ic_download, "我的下载", { onAction(PhoneMediaAction.Downloads) })
                    MediaIconAction(R.drawable.media_ic_arrow_counter_clockwise,
                        if (page == PhoneMediaPage.HOME) "返回 Fileway" else "返回首页",
                        if (page == PhoneMediaPage.HOME) onExit else onBack)
                }
                if (page != PhoneMediaPage.HOME) {
                    MediaBrowseToolbar(state, page, libraries, selectedLibrary, onLibrary, onAction, navigationPreferences)
                    androidx.compose.animation.AnimatedVisibility(state.filtersExpanded) {
                        PhoneMediaInlineFilters(state.selection, state.queryCapabilities, state.facets,
                            state.facetsLoading, state.facetsProblem,
                            onRetry = { onAction(PhoneMediaAction.Retry("facets")) },
                            onChange = { onAction(PhoneMediaAction.BrowseSelection(it)) })
                    }
                }
                LazyVerticalGrid(columns = GridCells.Fixed(columns), state = gridState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = spec.pageInset, end = spec.pageInset, top = 16.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    state.problem?.let { issue -> item(key = "problem", span = { GridItemSpan(maxLineSpan) }) {
                        MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("home")) })
                    } }
                    if (!state.libraryExists && state.problem == null) item(key = "first-library", span = { GridItemSpan(maxLineSpan) }) {
                        FilewayEmptyState(R.drawable.ic_library, "还没有媒体库", "创建媒体库后，就能在这里浏览和观看。",
                            if (state.canManage) "创建媒体库" else null,
                            if (state.canManage) ({ onAction(PhoneMediaAction.CreateLibrary) }) else null)
                    }
                    if (page == PhoneMediaPage.HOME) {
                        if (state.queryCapabilities?.favorites == true) item(key = "favorites-entry", span = { GridItemSpan(maxLineSpan) }) {
                            TextButton({ onAction(PhoneMediaAction.ViewFavorites) }, Modifier.heightIn(min = 48.dp)) {
                                FilewayIcon(Art.drawable.fileway_ic_bookmark, null, Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp)); Text("我的收藏", style = PhoneMediaType.action)
                            }
                        }
                        state.display.homeSectionOrder.filter(state.display::isHomeSectionVisible).forEach { section ->
                            when (section) {
                                PhoneMediaHomeSection.FEATURED -> if (state.showFeatured &&
                                    (state.featured.entries.isNotEmpty() || state.featured.loading || state.featured.problem != null)) {
                                    item(key = "featured", span = { GridItemSpan(maxLineSpan) }) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (state.featured.entries.isEmpty() && state.featured.loading) PhoneFeaturedSkeleton()
                                            else if (state.featured.entries.isNotEmpty()) FeaturedCarousel(state, imageLoader,
                                                gridState.isScrollInProgress || continueMenuOpen, onAction)
                                            state.featured.problem?.let { MediaProblemCard(it, { onAction(PhoneMediaAction.Retry("featured")) }) }
                                        }
                                    }
                                }
                                PhoneMediaHomeSection.CONTINUE -> if (state.continuing.entries.isNotEmpty() || state.continuing.loading ||
                                    state.continuing.problem != null || state.continuing.hasMore) {
                                    item(key = "continue", span = { GridItemSpan(maxLineSpan) }) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            MediaHeading("继续观看")
                                            state.continuing.problem?.let { MediaProblemCard(it, { onAction(PhoneMediaAction.Retry("continue")) }) }
                                            if (state.continuing.loading && state.continuing.entries.isEmpty()) PhoneContinueSkeleton()
                                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                items(state.continuing.entries, key = { it.id }) { entry ->
                                                    ContinueCard(entry, imageLoader, onAction) { continueMenuOpen = it }
                                                }
                                            }
                                            MediaPaging("continue", state.continuing.loading, state.continuing.hasMore, onAction)
                                        }
                                    }
                                }
                                PhoneMediaHomeSection.RECENTLY_ADDED -> {
                                    if (state.catalog.entries.isNotEmpty() || state.catalog.loading || state.catalog.problem != null) {
                                        item(key = "recent-title", span = { GridItemSpan(maxLineSpan) }) {
                                            MediaHeading("最近添加", actionLabel = "查看全部") { onAction(PhoneMediaAction.ViewAllCatalog) }
                                        }
                                        state.catalog.problem?.let { issue -> item(key = "catalog-error", span = { GridItemSpan(maxLineSpan) }) {
                                            MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("catalog")) })
                                        } }
                                        if (state.catalog.loading && catalog.isEmpty()) gridItems(List(columns * 2) { it }, key = { "skeleton/$it" }) {
                                            PhonePosterSkeleton()
                                        }
                                        gridItems(catalog, key = { "poster/${it.id}" }) { entry ->
                                            MediaPosterCard(entry, imageLoader, state.display.showCardRatings) { onAction(PhoneMediaAction.OpenItem(entry.id)) }
                                        }
                                    }
                                }
                                PhoneMediaHomeSection.RECENTLY_UPDATED_SERIES -> if (state.updatedSeries.entries.isNotEmpty() || state.updatedSeries.loading) {
                                    item(key = "updated", span = { GridItemSpan(maxLineSpan) }) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            MediaHeading("最近更新剧集", actionLabel = "查看全部") { onAction(PhoneMediaAction.ViewAllSeries) }
                                            if (state.updatedSeries.entries.isEmpty()) PhoneLandscapeSkeletonRow()
                                            else LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                items(state.updatedSeries.entries, key = { it.id }) { entry ->
                                                    Card(onClick = { onAction(PhoneMediaAction.OpenItem(entry.id)) },
                                                        modifier = Modifier.width(264.dp), shape = MaterialTheme.shapes.medium) {
                                                        MediaBackdrop(entry, imageLoader)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        state.catalog.problem?.let { issue -> item(key = "catalog-error", span = { GridItemSpan(maxLineSpan) }) {
                            MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("catalog")) })
                        } }
                        if (state.catalog.loading && catalog.isEmpty()) gridItems(List(columns * 2) { it }, key = { "skeleton/$it" }) {
                            PhonePosterSkeleton()
                        }
                        gridItems(catalog, key = { "poster/${it.id}" }) { entry ->
                            if (state.view == PhoneMediaView.DETAILS) MediaPosterListRow(entry, imageLoader, state.display.showCardRatings) {
                                onAction(PhoneMediaAction.OpenItem(entry.id))
                            } else MediaPosterCard(entry, imageLoader, state.display.showCardRatings) { onAction(PhoneMediaAction.OpenItem(entry.id)) }
                        }
                        if (state.libraryExists && catalog.isEmpty() && !state.catalog.loading && !state.catalog.hasMore && state.catalog.problem == null) {
                            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                                FilewayEmptyState(R.drawable.ic_video, "没有符合条件的影视",
                                    if (state.selection.filtered) "可以调整或清除筛选条件。" else "扫描完成后，已收录的作品会出现在这里。",
                                    if (state.selection.filtered) "清除筛选" else null,
                                    if (state.selection.filtered) ({ onAction(PhoneMediaAction.BrowseSelection(state.selection.clearFilters())) }) else null)
                            }
                        }
                        item(key = "catalog-paging", span = { GridItemSpan(maxLineSpan) }) {
                            MediaPaging("catalog", state.catalog.loading, state.catalog.hasMore, onAction)
                        }
                    }
                }
            }
            if (sortOpen) PhoneMediaViewSortSheet(state, { sortOpen = false }, onAction)
        }
    }
}

internal fun mediaLibraryFilterLabels(name: String, kind: MediaLibraryKind): List<String> {
    val title = name.trim().ifBlank { "媒体库" }
    val type = mediaLibraryKindLabel(kind)
    return if (title == type) listOf(title) else listOf(title, type)
}

@Composable private fun MediaBrowseToolbar(state: PhoneMediaHomeState, page: PhoneMediaPage,
    libraries: List<MediaLibrarySummary>, selectedLibrary: String?, onLibrary: (String?) -> Unit,
    onAction: (PhoneMediaAction) -> Unit, preferences: PhoneMediaDisplayPreferences) {
    val byId = libraries.associateBy { it.id }
    val shortcuts = preferences.visibleLibraryIds(libraries.map { it.id }).mapNotNull(byId::get)
    Row(Modifier.fillMaxWidth().padding(start = 23.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (page == PhoneMediaPage.LIBRARIES) {
                item { MediaBrowseTab("全部", selectedLibrary == null) { onLibrary(null) } }
                if (selectedLibrary != null && shortcuts.none { it.id == selectedLibrary }) item(key = "selected-library") {
                    MediaBrowseTab("${byId[selectedLibrary]?.name ?: "当前媒体库"} · 清除", true) { onLibrary(null) }
                }
                items(shortcuts, key = { it.id }) { library ->
                    MediaBrowseTab(library.name, selectedLibrary == library.id) { onLibrary(library.id) }
                }
            } else items(state.categories, key = { it.id }) { category ->
                MediaBrowseTab(category.label, state.selectedCategory == category.id) { onAction(PhoneMediaAction.Category(category.id)) }
            }
        }
        IconToggleButton(checked = state.filtersExpanded, onCheckedChange = { onAction(PhoneMediaAction.Filters) },
            modifier = Modifier.size(48.dp).semantics { contentDescription = if (state.filtersExpanded) "收起影片筛选" else "展开影片筛选" }) {
            FilewayIcon(Art.drawable.fileway_ic_filter, null, Modifier.size(24.dp),
                tint = if (state.filtersExpanded || state.selection.filtered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun MediaBrowseTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        TextButton(onClick, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text(label, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                style = PhoneMediaType.action, maxLines = 1)
        }
        Box(Modifier.width(20.dp).height(3.dp).background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
            MaterialTheme.shapes.small))
    }
}

@Composable internal fun PhonePosterSkeleton() {
    Column {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.medium))
        Box(Modifier.padding(top = 8.dp).fillMaxWidth(.86f).height(48.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small))
        Box(Modifier.fillMaxWidth(.55f).height(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small))
        Box(Modifier.fillMaxWidth(.32f).height(16.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small))
    }
}

@Composable private fun PhoneContinueSkeleton() {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(end = 8.dp)) {
        repeat(3) {
            item {
                Column(Modifier.width(272.dp)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.medium))
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.fillMaxWidth(.72f).height(20.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small))
                            Box(Modifier.fillMaxWidth(.48f).height(16.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small))
                        }
                        Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small))
                    }
                }
            }
        }
    }
}

@Composable private fun PhoneLandscapeSkeletonRow() {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(end = 8.dp)) {
        repeat(3) {
            item {
                Box(Modifier.width(264.dp).aspectRatio(16f / 9f)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.medium))
            }
        }
    }
}

@Composable private fun PhoneFeaturedSkeleton() {
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)
        .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.medium))
}

@Composable private fun FeaturedCarousel(state: PhoneMediaHomeState, loader: ImageLoader,
    parentScrolling: Boolean, onAction: (PhoneMediaAction) -> Unit) {
    val entries = state.featured.entries.take(5)
    val pager = rememberPagerState { entries.size }
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    var hovered by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    val accessibility = LocalContext.current.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    var accessible by remember(accessibility) { mutableStateOf(accessibility.isEnabled) }
    DisposableEffect(accessibility) {
        val listener = AccessibilityManager.AccessibilityStateChangeListener { accessible = it }
        accessibility.addAccessibilityStateChangeListener(listener)
        onDispose { accessibility.removeAccessibilityStateChangeListener(listener) }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ -> resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val canAdvance = state.carouselAutoAdvance && resumed && !accessible && !focused && !pressed && !hovered &&
        !parentScrolling && !state.interactionBlocked && !pager.isScrollInProgress && entries.size > 1
    LaunchedEffect(canAdvance, pager.currentPage, entries.map { it.id }) {
        if (canAdvance) { kotlinx.coroutines.delay(8_000); pager.animateScrollToPage((pager.currentPage + 1) % entries.size) }
    }
    Box(Modifier.fillMaxWidth()) {
        HorizontalPager(pager, key = { entries[it].id }, modifier = Modifier.fillMaxWidth()
            .onFocusChanged { focused = it.hasFocus }.focusGroup().pointerInput(Unit) {
                try { awaitPointerEventScope { while (true) {
                    val event = awaitPointerEvent()
                    pressed = event.changes.any { it.pressed }
                    if (event.type == PointerEventType.Enter) hovered = true
                    if (event.type == PointerEventType.Exit) hovered = false
                } } } finally { pressed = false; hovered = false }
            }) { index ->
            val entry = entries[index]
            Card(onClick = { onAction(PhoneMediaAction.OpenItem(entry.id)) }, shape = MaterialTheme.shapes.medium) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    .clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainer)) {
                    if (entry.backdrop != null) {
                        MediaImage(entry.backdrop, loader, Modifier.fillMaxSize())
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .88f)))))
                    } else if (entry.poster != null) {
                        MediaImage(entry.poster, loader, Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                            .aspectRatio(2f / 3f).padding(12.dp))
                        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(
                            MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.surfaceContainer.copy(alpha = .9f), Color.Transparent))))
                    } else {
                        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(
                            MaterialTheme.colorScheme.surfaceContainerHighest,
                            MaterialTheme.colorScheme.surfaceContainer,
                            MaterialTheme.colorScheme.surfaceContainerLow))))
                        FilewayIcon(R.drawable.ic_video, null, Modifier.align(Alignment.CenterEnd)
                            .padding(24.dp).size(64.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .32f))
                    }
                    val darkArtwork = entry.backdrop != null || entry.poster != null
                    val titleColor = if (darkArtwork) Color.White else MaterialTheme.colorScheme.onSurface
                    val subtitleColor = if (darkArtwork) Color.White.copy(alpha = .78f) else MaterialTheme.colorScheme.onSurfaceVariant
                    Surface(Modifier.align(Alignment.TopStart).padding(12.dp),
                        color = if (darkArtwork) Color.Black.copy(alpha = .48f) else MaterialTheme.colorScheme.surface.copy(alpha = .72f),
                        shape = MaterialTheme.shapes.small) {
                        Text("最近入库", Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = PhoneMediaType.badge, color = titleColor)
                    }
                    entry.primaryRating?.let { rating ->
                        Surface(Modifier.align(Alignment.TopEnd).padding(12.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = .94f), shape = MaterialTheme.shapes.small) {
                            Text(mediaPosterRatingLabel(rating), Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = PhoneMediaType.badge, maxLines = 1)
                        }
                    }
                    Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = if (entries.size > 1) 132.dp else 16.dp, bottom = 16.dp)) {
                        Text(entry.title, color = titleColor, style = PhoneMediaType.workTitle,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (entry.subtitle.isNotBlank() && entry.subtitle != entry.title) {
                            Text(entry.subtitle, color = subtitleColor, style = PhoneMediaType.secondary,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (entries.size > 1) Surface(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 12.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = .9f), shape = MaterialTheme.shapes.small) {
            Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                repeat(entries.size) { index ->
                    Box(Modifier.size(if (index == pager.currentPage) 16.dp else 6.dp).clip(CircleShape).background(
                        if (index == pager.currentPage) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant))
                }
                MediaIconAction(if (state.carouselAutoAdvance) Art.drawable.fileway_ic_pause else Art.drawable.fileway_ic_play_arrow,
                    if (state.carouselAutoAdvance) "暂停轮播" else "自动轮播",
                    { onAction(PhoneMediaAction.SetCarouselAutoAdvance(!state.carouselAutoAdvance)) })
            }
        }
    }
}

@Composable private fun ContinueCard(entry: MediaContinue, loader: ImageLoader, onAction: (PhoneMediaAction) -> Unit,
    onMenuChanged: (Boolean) -> Unit) {
    var menu by remember(entry.id) { mutableStateOf(false) }
    val updateMenu by rememberUpdatedState(onMenuChanged)
    DisposableEffect(entry.id) { onDispose { if (menu) updateMenu(false) } }
    val setMenu: (Boolean) -> Unit = { menu = it; updateMenu(it) }
    Column(Modifier.width(272.dp)) {
        Card(onClick = { onAction(if (entry.playable) PhoneMediaAction.Play(entry.id, kind = MediaTargetKind.CONTINUE) else PhoneMediaAction.OpenItem(entry.item.id)) },
            enabled = !entry.removing,
            modifier = Modifier.semantics { contentDescription = "继续观看 ${entry.item.title}，${entry.progressLabel}" },
            shape = MaterialTheme.shapes.medium) {
            MediaBackdrop(entry.item, loader, Modifier.fillMaxWidth(), entry.progress)
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (entry.removing) "正在移出…" else entry.progressLabel, style = PhoneMediaType.secondary,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                entry.item.availability?.let { Text(it, style = PhoneMediaType.badge,
                    color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Box {
                MediaIconAction(R.drawable.ic_more_vert, "${entry.item.title}的更多操作", { setMenu(true) })
                DropdownMenu(menu, { setMenu(false) }) {
                    FilewayMenuItem("查看详情", { setMenu(false); onAction(PhoneMediaAction.OpenItem(entry.item.id)) })
                    if (entry.canStartOver) FilewayMenuItem("从头播放", {
                        setMenu(false); onAction(PhoneMediaAction.Play(entry.id, true, MediaTargetKind.CONTINUE))
                    }, enabled = entry.playable && !entry.removing)
                    if (entry.canRemove) FilewayMenuItem("移出继续观看", {
                        setMenu(false); onAction(PhoneMediaAction.RemoveContinue(entry.id))
                    }, enabled = !entry.removing)
                }
            }
        }
    }
}
