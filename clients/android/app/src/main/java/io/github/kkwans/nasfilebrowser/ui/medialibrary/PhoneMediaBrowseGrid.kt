package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.ui.FilewayRefresh
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState
import kotlinx.coroutines.delay

@Composable
internal fun MediaBrowseGrid(
    page: MediaBrowsePage, state: PhoneMediaHomeState, source: MediaBrowseSource,
    interactive: Boolean, selected: Boolean, refreshing: Boolean, onRefresh: (() -> Unit)?,
    imageLoader: ImageLoader, columns: Int, horizontalInset: Dp, navBottom: Dp, canvasWidth: Dp,
    dispatch: (PhoneMediaAction) -> Unit,
) {
    val history = source.history
    val selection = if (page.collections) page.queryFrom(state.selection) else state.selection
    val position = remember(history, page, selection) { history.position(page, selection) }
    val grid = position.grid
    val section = if (page.collections) state.collectionsSection else state.catalog
    val currentAction by rememberUpdatedState(dispatch)
    val canAct by rememberUpdatedState(interactive)
    val onAction: (PhoneMediaAction) -> Unit = { if (canAct) currentAction(it) }
    // Keep a committed filter even if the user leaves before its first response.
    if (selected && !state.capabilitiesLoading) SideEffect { history.record(page, position) }
    val catalog = state.catalog.entries
    val awaiting = section.loading && section.entries.isEmpty()
    val refreshKey = PhoneMediaRefreshTarget(page.root, selection, page.collections)
    // An uncached neighbor must have its own geometry as soon as it enters the viewport.
    var showSkeleton by remember(refreshKey, awaiting) { mutableStateOf(!selected) }
    if (awaiting && !showSkeleton) LaunchedEffect(refreshKey) {
        delay(150)
        showSkeleton = true
    }
    val anchor = position.pending
    val busy = section.loading || refreshing || !page.collections && state.catalogRefreshing
    val showFirstLibrary = !state.libraryExists && state.problem == null && state.catalog.problem == null && !state.catalog.loading
    val headerItems = if (page.collections) 0 else
        (if (state.filtersExpanded) 1 else 0) + (if (state.problem != null) 1 else 0) + (if (showFirstLibrary) 1 else 0)
    if (interactive && anchor != null && !busy && section.problem == null && state.problem == null) {
        LaunchedEffect(position, anchor, section, headerItems) {
            val index = if (page.collections) state.collectionsSection.entries.indexOfFirst {
                "hub/${it.ref.libraryId}/${it.ref.collectionId}" == anchor.key
            } else source.posterIndex(anchor.key.removePrefix("poster/"), catalog)
            when {
                index >= 0 -> {
                    grid.scrollToItem(index + headerItems, anchor.offset)
                    position.pending = null
                }
                section.hasMore -> onAction(PhoneMediaAction.LoadMore(if (page.collections) "collection-hub" else "catalog"))
                else -> position.pending = null
            }
        }
    }
    if (interactive && anchor == null) {
        DisposableEffect(position) { onDispose { position.lastAnchor = position.anchor() } }
    }
    val pagingEnabled = interactive && anchor == null && !refreshing
    if (!page.collections) PhoneMediaGridLoadMore(grid, section.hasMore, section.loading, section.problem != null,
        enabled = pagingEnabled) { onAction(PhoneMediaAction.LoadMore("catalog")) }
    val refreshLabel = when {
        page.collections -> "刷新系列合集"
        page.root == PhoneMediaPage.LIBRARIES -> "刷新媒体库"
        else -> "刷新分类"
    }
    Column(Modifier.fillMaxSize()) {
        if (interactive && anchor != null) Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("正在恢复浏览位置…", Modifier.weight(1f), style = PhoneMediaType.secondary)
            TextButton({ position.pending = null }) { Text("停止恢复") }
        }
        FilewayRefresh(refreshing, { if (canAct) onRefresh?.invoke() }, Modifier.weight(1f).fillMaxWidth(),
            refreshLabel = refreshLabel, enabled = interactive && onRefresh != null, refreshKey = refreshKey) {
            if (page.collections) {
                if (!awaiting || showSkeleton) PhoneMediaCollectionGrid(
                    collections = state.collectionsSection.entries,
                    gridState = grid,
                    loading = section.loading && (!refreshing || section.entries.isEmpty()),
                    problem = section.problem,
                    hasMore = section.hasMore && pagingEnabled,
                    imageLoader = imageLoader,
                    onAction = onAction,
                )
                return@FilewayRefresh
            }
            LazyVerticalGrid(columns = GridCells.Fixed(columns), state = grid,
                modifier = Modifier.fillMaxSize(), userScrollEnabled = interactive,
                contentPadding = PaddingValues(start = horizontalInset, end = horizontalInset, top = 4.dp, bottom = 24.dp + navBottom),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (state.filtersExpanded) item(key = "browse-filters", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.requiredWidth(canvasWidth)) {
                        PhoneMediaInlineFilters(state.selection, state.queryCapabilities, state.facets,
                            state.facetsLoading, state.facetsProblem,
                            onRetry = { onAction(PhoneMediaAction.Retry("facets")) },
                            onChange = { onAction(PhoneMediaAction.BrowseSelection(it)) })
                    }
                }
                state.problem?.let { issue -> item(key = "problem", span = { GridItemSpan(maxLineSpan) }) {
                    MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("home")) })
                } }
                if (showFirstLibrary) item(key = "first-library", span = { GridItemSpan(maxLineSpan) }) {
                    FilewayEmptyState(R.drawable.ic_library, "还没有媒体库", "创建媒体库后，就能在这里浏览和观看。",
                        if (state.canManage) "创建媒体库" else null,
                        if (state.canManage) ({ onAction(PhoneMediaAction.CreateLibrary) }) else null)
                }
                val details = state.view == PhoneMediaView.DETAILS
                if (showSkeleton && state.catalog.loading && catalog.isEmpty()) gridItems(List(if (details) 6 else columns * 2) { it }, key = { "skeleton/$it" }, contentType = { "skeleton" }) {
                    if (details) PhonePosterRowSkeleton() else PhonePosterSkeleton()
                }
                gridItems(catalog, key = { "poster/${it.gridAnchor ?: it.id}" }, contentType = { if (details) "detail-row" else "poster" }) { entry ->
                    if (state.view == PhoneMediaView.DETAILS) MediaPosterListRow(entry, imageLoader, state.display.showCardRatings) {
                        onAction(PhoneMediaAction.OpenItem(entry.id))
                    } else MediaPosterCard(entry, imageLoader, state.display.showCardRatings) { onAction(PhoneMediaAction.OpenItem(entry.id)) }
                }
                if (state.problem == null && state.libraryExists && catalog.isEmpty() && !state.catalog.loading && !state.catalog.hasMore && state.catalog.problem == null) {
                    item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        val clearable = state.canFilterAndSort && state.selection.filtered
                        FilewayEmptyState(R.drawable.ic_video, "没有符合条件的影视",
                            when {
                                clearable -> "可以调整或清除筛选条件。"
                                !state.canFilterAndSort -> "可以切换标签或下拉刷新。"
                                else -> "扫描完成后，已收录的作品会出现在这里。"
                            },
                            if (clearable) "清除筛选" else null,
                            if (clearable) ({ onAction(PhoneMediaAction.BrowseSelection(state.selection.clearFilters())) }) else null)
                    }
                }
                state.catalog.problem?.let { issue ->
                    item(key = "catalog-error", span = { GridItemSpan(maxLineSpan) }) {
                        MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("catalog")) })
                    }
                }
                if (state.catalog.problem == null && (catalog.isNotEmpty() || state.catalog.hasMore)) item(key = "catalog-paging", span = { GridItemSpan(maxLineSpan) }) {
                    MediaPaging("catalog", state.catalog.loading, state.catalog.hasMore, onAction)
                }
            }
        }
    }
}
