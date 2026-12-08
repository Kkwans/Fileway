package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.data.MediaCatalogCollection
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySpace
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTopAppBar as FilewayTopAppBar
import io.github.kkwans.fileway.design.R as Art

@Composable
internal fun PhoneMediaCollectionResult(collection: MediaCatalogCollection, imageLoader: ImageLoader, onOpen: () -> Unit) {
    Card(onClick = onOpen, shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(Modifier.fillMaxWidth().padding(FilewaySpace.content), horizontalArrangement = Arrangement.spacedBy(FilewaySpace.content),
            verticalAlignment = Alignment.CenterVertically) {
            MediaImage(collection.preview.firstOrNull()?.backdrop?.let { MediaArtwork(catalog = it) },
                imageLoader, Modifier.width(96.dp).aspectRatio(16f / 9f))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(collection.name, style = PhoneMediaType.itemTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val preview = collection.preview.take(2).joinToString("、") { it.title.ifBlank { "未命名影视" } }
                Text(preview.ifBlank { "暂无作品预览" }, style = PhoneMediaType.secondary,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun PhoneMediaCollectionWorks(name: String, entries: List<MediaPoster>, loading: Boolean,
    problem: MediaProblem?, hasMore: Boolean, imageLoader: ImageLoader, onBack: () -> Unit,
    onAction: (PhoneMediaAction) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val grid = phoneMediaGridSpec(maxWidth)
        val gridState = rememberLazyGridState()
        PhoneMediaGridLoadMore(gridState, hasMore, loading, problem != null) {
            onAction(PhoneMediaAction.LoadMore("collection-works"))
        }
        Column(Modifier.fillMaxSize()) {
            FilewayTopAppBar(
                title = name.ifBlank { "合集作品" },
                subtitle = if (entries.isNotEmpty()) "共 ${entries.size} 部作品" else null,
                leadingIcon = Art.drawable.fileway_ic_arrow_back,
                leadingDescription = "返回",
                onLeadingClick = onBack,
            )
            LazyVerticalGrid(columns = GridCells.Fixed(grid.columns), state = gridState, modifier = Modifier.weight(1f).fillMaxSize(),
                contentPadding = PaddingValues(start = grid.pageInset, end = grid.pageInset, top = grid.pageInset, bottom = FilewaySpace.section),
                horizontalArrangement = Arrangement.spacedBy(FilewaySpace.content), verticalArrangement = Arrangement.spacedBy(FilewaySpace.page)) {
                if (loading && entries.isEmpty()) {
                    items(List(grid.columns * 2) { it }, key = { "collection-works-skeleton/$it" }) { PhonePosterSkeleton() }
                } else if (loading) {
                    item(key = "loading-more", span = { GridItemSpan(maxLineSpan) }) { PhoneDetailLoading("正在加载更多合集作品") }
                }
                problem?.let { issue -> item(key = "problem", span = { GridItemSpan(maxLineSpan) }) {
                    MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("collection-works")) })
                } }
                if (entries.isEmpty() && !loading && problem == null && !hasMore) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    FilewayEmptyState(Art.drawable.fileway_ic_library, "暂无合集作品", "这个合集暂时没有可浏览的影视。")
                }
                items(entries, key = { "collection-works/${it.id}" }) { entry ->
                    MediaPosterCard(entry, imageLoader) { onAction(PhoneMediaAction.OpenItem(entry.id)) }
                }
                if (hasMore && !loading) item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                    MediaPaging("collection-works", false, true, onAction)
                }
            }
        }
    }
}
