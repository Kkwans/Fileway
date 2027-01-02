package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.*

internal data class TvMediaCollectionResult(
    val libraryId: String,
    val collectionId: String,
    val name: String,
    val preview: TvMediaCard?,
    val itemCount: Int? = null,
) {
    val id: String get() = "$libraryId/$collectionId"
}

@Composable
internal fun TvMediaCollectionShelf(collections: List<TvMediaCollectionResult>, imageLoader: ImageLoader,
    onCollection: (String, String) -> Unit, loading: Boolean, error: String?, hasMore: Boolean, onMore: (() -> Unit)?) {
    if (collections.isEmpty() && !hasMore) return
    val listState = rememberLazyListState()
    TvMediaRowLoadMore(listState, hasMore, loading, error, onMore, empty = collections.isEmpty())
    val target = LocalTvMediaFocusBinding.current?.targetId
    LaunchedEffect(target, collections.size) {
        val index = collections.indexOfFirst { "collection:${it.id}" == target }
        if (index >= 0) listState.scrollToItem(index)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MediaSectionTitle("合集")
        LazyRow(state = listState, modifier = Modifier.focusGroup(), contentPadding = MediaLayout.rowPadding,
            horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap)) {
            items(collections, key = { it.id }) { collection ->
                val focusId = "collection:${collection.id}"
                val focusBinding = LocalTvMediaFocusBinding.current
                MediaSurface({
                    focusBinding?.onOpen?.invoke(focusId, "collection-result")
                    onCollection(collection.libraryId, collection.collectionId)
                }, Modifier.width(360.dp).heightIn(min = 128.dp).tvMediaReturnFocus(focusId, "collection-result"),
                    artworkStyle = MediaArtworkStyle.Library) {
                    Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        MediaArtwork(collection.preview?.backdrop, imageLoader, Modifier.width(128.dp).height(72.dp),
                            fallbackTitle = collection.name)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(collection.name, style = MediaType.itemTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                collection.itemCount?.takeIf { it > 0 }?.let { "共 $it 部" }
                                    ?: if (collection.preview != null) "系列合集" else "暂无内容",
                                style = MediaType.secondary, maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TvMediaCollectionWorksHeader(name: String, countLabel: String? = null, onBack: () -> Unit) {
    val colors = LocalMediaColors.current
    Row(
        Modifier.fillMaxWidth().padding(start = MediaLayout.pageInset, end = MediaLayout.pageInset, top = LocalTvLayout.current.vertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(name, Modifier.weight(1f), style = MediaType.pageTitle, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        countLabel?.takeIf(String::isNotBlank)?.let { label ->
            Box(
                Modifier.clip(RoundedCornerShape(999.dp))
                    .background(Color(0x66162429))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = tvTextStyle(13.5f, 18f, androidx.compose.ui.text.font.FontWeight.Medium), color = colors.text.copy(alpha = .92f))
            }
        }
    }
}

@Composable
internal fun TvMediaCollectionDiscovery(
    collections: List<TvMediaCollectionResult>, imageLoader: ImageLoader, onCollection: (String, String) -> Unit,
    onSearch: () -> Unit, onBack: () -> Unit,
) {
    val layout = LocalTvLayout.current
    val colors = LocalMediaColors.current
    val focus = LocalTvMediaFocusBinding.current
    val grid = rememberLazyGridState()
    val target = collections.indexOfFirst { "collection:${it.id}" == focus?.targetId }
    var activeId by rememberSaveable { mutableStateOf<String?>(null) }
    val active = collections.getOrNull(target) ?: collections.firstOrNull { it.id == activeId } ?: collections.firstOrNull()
    LaunchedEffect(target) {
        if (target >= 0) grid.scrollToItem(target)
    }
    Box(Modifier.fillMaxSize().background(colors.canvas)) {
        active?.preview?.let {
            CinemaBackdrop(cinemaPreview(it, collections.mapNotNull { group -> group.preview }, 75), imageLoader, false)
        }
        Column(Modifier.fillMaxSize().padding(top = layout.vertical)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = layout.horizontal),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("合集", style = MediaType.pageTitle, color = colors.text)
                if (collections.isNotEmpty()) {
                    Text("${collections.size} 个", style = tvTextStyle(14, 19), color = colors.secondary)
                }
                Spacer(Modifier.weight(1f))
                MediaAction("按名称搜索", onSearch, Modifier.tvMediaReturnFocus("collection-query", "search-collection"),
                    icon = Art.drawable.fileway_ic_search)
            }
            Column(Modifier.padding(horizontal = layout.horizontal, vertical = 22.dp)) {
                Text(active?.name ?: "暂未发现合集", style = MediaType.workTitle, color = colors.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                active?.itemCount?.takeIf { it > 0 }?.let { count ->
                    Spacer(Modifier.height(6.dp))
                    Text("共 $count 部影片", style = tvTextStyle(14, 19), color = colors.text.copy(alpha = .78f))
                }
            }
            LazyVerticalGrid(
                GridCells.Fixed(3),
                state = grid,
                modifier = Modifier.focusGroup(),
                contentPadding = PaddingValues(
                    start = layout.horizontal,
                    end = layout.horizontal,
                    top = 12.dp,
                    bottom = layout.vertical + 36.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                items(collections, key = { it.id }) { group ->
                    val id = "collection:${group.id}"
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MediaSurface({
                            focus?.onOpen?.invoke(id, "collection-result")
                            onCollection(group.libraryId, group.collectionId)
                        }, Modifier.fillMaxWidth().aspectRatio(1.78f).tvMediaReturnFocus(id, "collection-result")
                            .onFocusChanged { if (it.isFocused) activeId = group.id }
                            .semantics { contentDescription = group.name }, artworkStyle = MediaArtworkStyle.Library) {
                            Box(Modifier.fillMaxSize()) {
                                MediaArtwork(group.preview?.backdrop ?: group.preview?.poster, imageLoader,
                                    Modifier.fillMaxSize(), fallbackTitle = group.name)
                                Box(Modifier.matchParentSize().background(
                                    Brush.verticalGradient(.45f to Color.Transparent, 1f to Color(0xCC060D10))
                                ))
                                group.itemCount?.takeIf { it > 0 }?.let { count ->
                                    Box(
                                        Modifier.align(Alignment.TopEnd).padding(10.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Color(0x9E0B1418))
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            "共 $count 部",
                                            style = tvTextStyle(12, 16, androidx.compose.ui.text.font.FontWeight.Medium),
                                            color = Color.White.copy(alpha = .94f),
                                        )
                                    }
                                }
                            }
                        }
                        Text(group.name, color = if (active?.id == group.id) colors.accent else colors.text,
                            style = MediaType.action, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
