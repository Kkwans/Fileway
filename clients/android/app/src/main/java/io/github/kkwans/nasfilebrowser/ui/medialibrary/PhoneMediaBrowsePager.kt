package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.data.MediaLibrarySummary
import io.github.kkwans.nasfilebrowser.ui.FilewayPhoneTabs
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

internal class MediaBrowseSource(
    val history: MediaBrowseHistory,
    val project: (PhoneMediaHomeState, MediaBrowsePage) -> PhoneMediaHomeState,
    val preview: (MediaBrowsePage?) -> Unit,
    val select: (MediaBrowsePage) -> Unit,
    val posterIndex: (String, List<MediaPoster>) -> Int = { key, posters ->
        posters.indexOfFirst { (it.gridAnchor ?: it.id) == key }
    },
)

private class BrowseClick(val page: MediaBrowsePage)

/** A lazy item provider can finish a nearest-range lookup after its host has switched
 * tabs. Its count, key lookup and page content must all refer to the same snapshot. */
internal class MediaBrowseTopology(scopeKey: String, source: List<MediaBrowsePage>) {
    val pages = source.toList()
    private val keys = pages.map { "$scopeKey/${it.key}" }
    val pageCount get() = pages.size
    fun keyAt(index: Int): String = keys[index]
}

internal class MediaBrowsePager(
    val tabs: List<MediaBrowseTab>,
    val active: MediaBrowsePage,
    val topology: MediaBrowseTopology,
    val state: PagerState,
) {
    val settled get() = !state.isScrollInProgress && topology.pages.getOrNull(state.settledPage) == active
}

@Composable
internal fun rememberMediaBrowsePager(
    state: PhoneMediaHomeState,
    root: PhoneMediaPage,
    libraries: List<MediaLibrarySummary>,
    library: String?,
    preferences: PhoneMediaDisplayPreferences,
): MediaBrowsePager {
    val tabs = remember(root, libraries, library, state.categories, state.canSearchCollections, preferences) {
        mediaBrowseTabs(root, libraries, library, state.categories, state.canSearchCollections, preferences)
            .distinctBy { it.page.key }
    }
    val active = mediaBrowsePage(root, library, state.selectedCategory, state.collectionsSelected)
    val pages = remember(tabs) { tabs.map { it.page } }
    val topology = remember(state.scopeKey, pages) { MediaBrowseTopology(state.scopeKey, pages) }
    val pager = remember(topology) {
        PagerState(currentPage = topology.pages.indexOf(active).coerceAtLeast(0)) { topology.pageCount }
    }
    return remember(tabs, active, topology, pager) { MediaBrowsePager(tabs, active, topology, pager) }
}

internal fun browseDestination(
    pages: List<MediaBrowsePage>, active: MediaBrowsePage, settled: Int, scrolling: Boolean,
    requested: MediaBrowsePage?,
): MediaBrowsePage? {
    if (scrolling || active !in pages) return null
    return pages.getOrNull(settled)?.takeIf { it != active && (requested == null || it == requested) }
}

@Composable
internal fun MediaBrowsePagerContent(
    browse: MediaBrowsePager,
    source: MediaBrowseSource,
    state: PhoneMediaHomeState,
    enabled: Boolean,
    onAction: (PhoneMediaAction) -> Unit,
    modifier: Modifier,
    content: @Composable (MediaBrowsePage, PhoneMediaHomeState, Boolean) -> Unit,
) {
    key(browse.topology) {
        val index = browse.topology.pages.indexOf(browse.active)
        if (index < 0) {
            // Waiting for permissions or a restored library. Never alias an old index to a new library.
            val canAct = enabled && (browse.tabs.isEmpty() || state.catalog.problem != null || state.problem != null)
            Box(modifier) { content(browse.active, state, canAct) }
        } else {
            BoundMediaBrowsePager(browse, index, source, state, enabled, onAction, modifier, content)
        }
    }
}

@Composable
private fun BoundMediaBrowsePager(
    browse: MediaBrowsePager,
    index: Int,
    source: MediaBrowseSource,
    state: PhoneMediaHomeState,
    enabled: Boolean,
    onAction: (PhoneMediaAction) -> Unit,
    modifier: Modifier,
    content: @Composable (MediaBrowsePage, PhoneMediaHomeState, Boolean) -> Unit,
) {
    val tabs = browse.tabs
    val pager = browse.state
    val active = browse.active
    val pages = browse.topology.pages
    val scope = rememberCoroutineScope()
    val currentSource by rememberUpdatedState(source)
    val currentBrowse by rememberUpdatedState(browse)
    var requested by remember(pager, pages, active, enabled) { mutableStateOf<BrowseClick?>(null) }

    DisposableEffect(pager) {
        onDispose { currentSource.preview(null) }
    }
    LaunchedEffect(pager, pages, active, enabled) {
        currentSource.preview(null)
        if (pager.currentPage != index || pager.currentPageOffsetFraction != 0f || pager.isScrollInProgress) {
            // Permission/order changes can arrive in the middle of a user drag. A normal
            // scroll mutation would lose to that drag and cancel this observer.
            pager.requestScrollToPage(index)
            snapshotFlow { !pager.isScrollInProgress && pager.settledPage == index }.first { it }
        }
        if (enabled) {
            // Only a change in neighbor or a completed gesture reaches the adapter. No offset per frame.
            snapshotFlow {
                val scrolling = pager.isScrollInProgress
                val destination = browseDestination(pages, active, pager.settledPage, scrolling, requested?.page)
                val neighbor = if (!scrolling) null else requested?.page
                    ?: pages.getOrNull(pager.targetPage)?.takeUnless { it == active }
                    ?: pager.layoutInfo.visiblePagesInfo.firstNotNullOfOrNull { pages.getOrNull(it.index)?.takeUnless { p -> p == active } }
                destination to neighbor
            }.collect { (destination, neighbor) ->
                if (destination != null) currentSource.select(destination)
                else currentSource.preview(neighbor)
            }
        }
    }
    Column(modifier) {
        MediaBrowseToolbar(state, browse, enabled, onAction) { target ->
            val tab = tabs.getOrNull(target)
            if (enabled && tab != null) {
                val destination = if (tab.clearOnReselect && tab.page == active) 0 else target
                val next = BrowseClick(pages[destination])
                requested = next
                scope.launch {
                    try {
                        if (currentBrowse === browse && requested === next) pager.animateScrollToPage(destination)
                    } finally {
                        if (requested === next) requested = null
                    }
                }
            }
        }
        HorizontalPager(
            state = pager, modifier = Modifier.fillMaxWidth().weight(1f),
            userScrollEnabled = enabled,
            key = browse.topology::keyAt,
        ) { pageIndex ->
            val target = pages[pageIndex]
            val selected = target == active
            val interactive = enabled && selected && browse.settled
            val projection = if (selected) state else source.project(state, target)
            val pageModifier = if (interactive) Modifier else Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false }
            Box(pageModifier.fillMaxSize()) { content(target, projection, interactive) }
        }
    }
}

@Composable
private fun MediaBrowseToolbar(
    state: PhoneMediaHomeState,
    browse: MediaBrowsePager,
    enabled: Boolean,
    onAction: (PhoneMediaAction) -> Unit,
    onSelect: (Int) -> Unit,
) {
    val phone = LocalFilewayWindowLayout.current.isCompact
    val labels = remember(browse.tabs, browse.active) {
        browse.tabs.map { if (it.clearOnReselect && it.page == browse.active) "${it.label} · 清除" else it.label }
    }
    val pager = browse.state
    val count = state.collectionsSection.entries.size
    val countLabel = when {
        !state.collectionsSelected || count == 0 -> null
        state.collectionsSection.hasMore || state.collectionsSection.loading || state.collectionsSection.problem != null -> "已加载 $count 个"
        else -> "共 $count 个合集"
    }
    Row(Modifier.fillMaxWidth().padding(start = if (phone) 6.dp else PhoneMediaSpace.gutterTablet, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (phone) {
            FilewayPhoneTabs(labels, pager.settledPage, Modifier.weight(1f), enabled = enabled,
                pinned = browse.tabs.indexOfFirst { it.page.collections }, pager = pager, onSelect = onSelect)
        } else {
            TabletBrowseTabs(labels, browse, enabled, Modifier.weight(1f), onSelect)
        }
        if (state.catalogControlsAvailable) {
            IconToggleButton(checked = state.filtersExpanded, enabled = enabled && browse.settled,
                onCheckedChange = { if (browse.settled) onAction(PhoneMediaAction.Filters) },
                modifier = Modifier.size(48.dp).semantics { contentDescription = if (state.filtersExpanded) "收起影片筛选" else "展开影片筛选" }) {
                PhoneMediaIcon(Art.drawable.fileway_ic_filter, null, Modifier.size(24.dp),
                    tint = if (state.filtersExpanded || state.selection.filtered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (!phone && countLabel != null) {
            Text(countLabel, Modifier.padding(end = 12.dp), style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (phone && countLabel != null) {
        Text(countLabel, Modifier.padding(start = 16.dp, top = 4.dp), style = PhoneMediaType.secondary,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TabletBrowseTabs(
    labels: List<String>, browse: MediaBrowsePager, enabled: Boolean, modifier: Modifier, onSelect: (Int) -> Unit,
) {
    val pager = browse.state
    val selected = pager.settledPage.coerceIn(labels.indices)
    val list = rememberLazyListState()
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(list, labels, selected) {
        val info = list.layoutInfo
        if (info.visibleItemsInfo.none { it.index == selected && it.offset >= info.viewportStartOffset &&
                it.offset + it.size <= info.viewportEndOffset }) list.scrollToItem(selected)
    }
    LazyRow(modifier.selectableGroup().drawBehind {
        val items = list.layoutInfo.visibleItemsInfo
        val page = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, labels.lastIndex.toFloat())
        val start = page.toInt()
        fun center(index: Int): Float {
            val item = items.firstOrNull { it.index == index }
            return when {
                item != null -> item.offset + item.size / 2f
                index < (items.firstOrNull()?.index ?: 0) -> 0f
                else -> size.width
            }
        }
        val position = center(start) + (center(start + 1) - center(start)) * (page - start)
        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - position else position
        val height = 3.dp.toPx()
        drawRoundRect(colors.primary, Offset(x - 10.dp.toPx(), size.height - height),
            Size(20.dp.toPx(), height), CornerRadius(height / 2))
    }, state = list, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        itemsIndexed(labels, key = { i, _ -> browse.tabs[i].page.key }, contentType = { _, _ -> "media-tab" }) { i, label ->
            Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 51.dp)
                .selectable(i == selected, enabled, Role.Tab) { onSelect(i) }.padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center) {
                BasicText(label, style = PhoneMediaType.action, color = ColorProducer {
                    lerp(colors.onSurfaceVariant, colors.primary, (1f - abs(pager.currentPage + pager.currentPageOffsetFraction - i)).coerceIn(0f, 1f))
                }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
