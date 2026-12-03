package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.MediaCatalogPerson
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySpace
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTopAppBar as FilewayTopAppBar
import io.github.kkwans.fileway.design.R as Art

@Composable
internal fun PhoneMediaPersonResult(person: MediaCatalogPerson, imageLoader: ImageLoader, onOpen: () -> Unit) {
    Card(onClick = onOpen, shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(Modifier.fillMaxWidth().padding(FilewaySpace.content), horizontalArrangement = Arrangement.spacedBy(FilewaySpace.content),
            verticalAlignment = Alignment.CenterVertically) {
            PhoneMediaPersonAvatar(person.name, person.portraitEndpoint?.let { MediaArtwork(endpoint = it) }, imageLoader, 56.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(person.name, style = PhoneMediaType.itemTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(person.roles.joinToString(" · ").ifBlank { "演职人员" }, style = PhoneMediaType.secondary,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                val previewTitle = person.previewTitle ?: person.preview.firstOrNull()?.title
                previewTitle?.takeIf(String::isNotBlank)?.let { preview ->
                    Text("作品：${preview.ifBlank { "未命名影视" }}", style = PhoneMediaType.secondary,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun PhoneMediaPersonAvatar(name: String, portrait: MediaArtwork?, imageLoader: ImageLoader, size: Dp) {
    Surface(Modifier.size(size), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        if (portrait != null) {
            MediaImage(portrait, imageLoader, Modifier.size(size).clip(CircleShape), person = true)
        } else {
            Box(Modifier.size(size), contentAlignment = Alignment.Center) {
                Text(name.trim().firstOrNull()?.uppercase() ?: "影", style = PhoneMediaType.sectionTitle,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
internal fun PhoneMediaPersonWorks(name: String, roles: List<String>, portrait: MediaArtwork?, entries: List<MediaPoster>,
    loading: Boolean, problem: MediaProblem?, hasMore: Boolean, imageLoader: ImageLoader,
    onBack: () -> Unit, onAction: (PhoneMediaAction) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val grid = phoneMediaGridSpec(maxWidth)
        val gridState = rememberLazyGridState()
        PhoneMediaGridLoadMore(gridState, hasMore, loading, problem != null) {
            onAction(PhoneMediaAction.LoadMore("person-works"))
        }
        Column(Modifier.fillMaxSize()) {
            FilewayTopAppBar("人物作品", leadingIcon = Art.drawable.fileway_ic_arrow_back,
                leadingDescription = "返回人物搜索", onLeadingClick = onBack)
            Row(Modifier.fillMaxWidth().padding(horizontal = grid.pageInset), horizontalArrangement = Arrangement.spacedBy(FilewaySpace.content),
                verticalAlignment = Alignment.CenterVertically) {
                PhoneMediaPersonAvatar(name, portrait, imageLoader, 72.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name, style = PhoneMediaType.pageTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(roles.joinToString(" · ").ifBlank { "演职人员" }, style = PhoneMediaType.secondary,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            LazyVerticalGrid(columns = GridCells.Fixed(grid.columns), state = gridState, modifier = Modifier.weight(1f).fillMaxSize(),
                contentPadding = PaddingValues(start = grid.pageInset, end = grid.pageInset, top = grid.pageInset, bottom = FilewaySpace.section),
                horizontalArrangement = Arrangement.spacedBy(FilewaySpace.content), verticalArrangement = Arrangement.spacedBy(FilewaySpace.page)) {
                if (loading && entries.isEmpty()) {
                    items(List(grid.columns * 2) { it }, key = { "person-works-skeleton/$it" }) { PhonePosterSkeleton() }
                } else if (loading) {
                    item(key = "loading-more", span = { GridItemSpan(maxLineSpan) }) { PhoneDetailLoading("正在加载更多人物作品") }
                }
                problem?.let { issue -> item(key = "problem", span = { GridItemSpan(maxLineSpan) }) {
                    MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("person-works")) })
                } }
                if (entries.isEmpty() && !loading && problem == null && !hasMore) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    FilewayEmptyState(R.drawable.ic_person, "暂无人物作品", "这个人物暂时没有可浏览的影视。")
                }
                items(entries, key = { "person-works/${it.id}" }) { entry ->
                    MediaPosterCard(entry, imageLoader) { onAction(PhoneMediaAction.OpenItem(entry.id)) }
                }
                if (hasMore && !loading) item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                    MediaPaging("person-works", false, true, onAction)
                }
            }
        }
    }
}
