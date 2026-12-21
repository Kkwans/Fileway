package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.MediaCatalogPerson
import io.github.kkwans.nasfilebrowser.data.MediaItemKind
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySpace
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTopAppBar as FilewayTopAppBar

internal data class MediaPersonWorkEntry(
    val poster: MediaPoster,
    val kind: MediaItemKind,
)

private enum class PersonWorkFilter(val label: String) {
    ALL("全部"),
    MOVIE("电影"),
    SERIES("剧集"),
}

@Composable
internal fun PhoneMediaPersonResult(person: MediaCatalogPerson, imageLoader: ImageLoader, onOpen: () -> Unit) {
    Card(
        onClick = onOpen,
        shape = RoundedCornerShape(PhoneMediaRadius.card),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(FilewaySpace.content),
            horizontalArrangement = Arrangement.spacedBy(FilewaySpace.content),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhoneMediaPersonAvatar(person.name, person.portraitEndpoint?.let { MediaArtwork(endpoint = it) }, imageLoader, 56.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(person.name, style = PhoneMediaType.itemTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    person.roles.map(::translatePersonRole).distinct().joinToString(" · ").ifBlank { "演职人员" },
                    style = PhoneMediaType.secondary,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val previewTitle = person.previewTitle ?: person.preview.firstOrNull()?.title
                previewTitle?.takeIf(String::isNotBlank)?.let { preview ->
                    Text(
                        "代表作品：${preview.ifBlank { "未命名影视" }}",
                        style = PhoneMediaType.secondary,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

internal fun translatePersonRole(raw: String): String = when (raw.trim().lowercase()) {
    "director" -> "导演"
    "writer", "screenplay", "story" -> "编剧"
    "producer", "executive producer" -> "制片"
    "actor", "actress", "cast" -> "演员"
    else -> raw.trim()
}

internal fun formatCreditRoleLabel(kind: String, role: String, roles: List<String>): String {
    val cleanRole = role.trim()
    val kindLower = kind.trim().lowercase()
    return when {
        kindLower in setOf("cast", "actor", "actress") && cleanRole.isNotBlank() ->
            if (cleanRole.startsWith("饰")) cleanRole else "饰 $cleanRole"
        cleanRole.isNotBlank() -> translatePersonRole(cleanRole)
        roles.isNotEmpty() -> roles.map(::translatePersonRole).distinct().joinToString(" · ")
        kindLower.isNotBlank() -> translatePersonRole(kindLower)
        else -> ""
    }
}

@Composable
private fun PhoneMediaPersonAvatar(name: String, portrait: MediaArtwork?, imageLoader: ImageLoader, size: Dp) {
    Surface(
        Modifier.size(size),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        if (portrait != null) {
            MediaImage(portrait, imageLoader, Modifier.fillMaxSize().clip(CircleShape), person = true)
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    name.trim().firstOrNull()?.uppercase() ?: "影",
                    style = PhoneMediaType.sectionTitle,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
internal fun PhoneMediaPersonWorks(
    name: String,
    roles: List<String>,
    portrait: MediaArtwork?,
    entries: List<MediaPersonWorkEntry>,
    loading: Boolean,
    problem: MediaProblem?,
    hasMore: Boolean,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onAction: (PhoneMediaAction) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var filter by remember(name) { mutableStateOf(PersonWorkFilter.ALL) }
    val movieCount = remember(entries) { entries.count { it.kind == MediaItemKind.MOVIE } }
    val seriesCount = remember(entries) { entries.count { it.kind == MediaItemKind.SERIES } }
    val filteredEntries = remember(entries, filter) {
        when (filter) {
            PersonWorkFilter.ALL -> entries
            PersonWorkFilter.MOVIE -> entries.filter { it.kind == MediaItemKind.MOVIE }
            PersonWorkFilter.SERIES -> entries.filter { it.kind == MediaItemKind.SERIES }
        }
    }
    val translatedRoles = remember(roles) { roles.map(::translatePersonRole).filter { it.isNotBlank() }.distinct() }

    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        val grid = phoneMediaGridSpec(maxWidth)
        val gridState = rememberLazyGridState()
        PhoneMediaGridLoadMore(gridState, hasMore, loading, problem != null) {
            onAction(PhoneMediaAction.LoadMore("person-works"))
        }
        Column(Modifier.fillMaxSize()) {
            FilewayTopAppBar(
                title = "演职人员",
                leadingIcon = Art.drawable.fileway_ic_arrow_back,
                leadingDescription = "返回",
                onLeadingClick = onBack,
            )
            io.github.kkwans.nasfilebrowser.ui.FilewayRefresh(
                refreshing = loading && entries.isNotEmpty(),
                onRefresh = { onAction(PhoneMediaAction.Refresh("person-works")) },
                modifier = Modifier.weight(1f).fillMaxSize(),
            ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(grid.columns),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = grid.pageInset,
                    end = grid.pageInset,
                    top = 6.dp,
                    bottom = FilewaySpace.section,
                ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(key = "person-hero", span = { GridItemSpan(maxLineSpan) }) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(PhoneMediaRadius.hero),
                        color = colors.surfaceContainerLow,
                        border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.5f)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            colors.primary.copy(alpha = 0.08f),
                                            colors.surfaceContainerLow,
                                        ),
                                    ),
                                )
                                .padding(16.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PhoneMediaPersonAvatar(name, portrait, imageLoader, 76.dp)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        name.ifBlank { "演职人员" },
                                        style = phoneMediaTextStyle(21, 27, FontWeight.SemiBold),
                                        color = colors.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (translatedRoles.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            translatedRoles.take(4).forEach { roleLabel ->
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = colors.primary.copy(alpha = 0.12f),
                                                ) {
                                                    Text(
                                                        roleLabel,
                                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                                        style = phoneMediaTextStyle(11, 15, FontWeight.Medium),
                                                        color = colors.primary,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    val stats = buildList {
                                        if (entries.isNotEmpty()) add("共收录 ${entries.size} 部作品")
                                        if (movieCount > 0) add("$movieCount 部电影")
                                        if (seriesCount > 0) add("$seriesCount 部剧集")
                                    }
                                    if (stats.isNotEmpty()) {
                                        Text(
                                            stats.joinToString(" · "),
                                            style = phoneMediaTextStyle(12, 16).copy(fontFeatureSettings = "tnum"),
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (entries.isNotEmpty() && movieCount > 0 && seriesCount > 0) {
                    item(key = "person-filter", span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val tabs = listOf(
                                PersonWorkFilter.ALL to "全部 (${entries.size})",
                                PersonWorkFilter.MOVIE to "电影 ($movieCount)",
                                PersonWorkFilter.SERIES to "剧集 ($seriesCount)",
                            )
                            tabs.forEach { (tab, label) ->
                                val selected = filter == tab
                                Surface(
                                    onClick = { filter = tab },
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) colors.primary.copy(alpha = 0.14f) else colors.surfaceContainerLow,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) colors.primary.copy(alpha = 0.55f) else colors.outlineVariant.copy(alpha = 0.45f),
                                    ),
                                ) {
                                    Text(
                                        label,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        style = phoneMediaTextStyle(12, 16, if (selected) FontWeight.SemiBold else FontWeight.Medium)
                                            .copy(fontFeatureSettings = "tnum"),
                                        color = if (selected) colors.primary else colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                } else if (entries.isNotEmpty()) {
                    item(key = "person-works-heading", span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            "参演作品",
                            style = PhoneMediaType.sectionTitle,
                            color = colors.onBackground,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }

                if (loading && entries.isEmpty()) {
                    items(List(grid.columns * 2) { it }, key = { "person-works-skeleton/$it" }) { PhonePosterSkeleton() }
                }
                problem?.let { issue ->
                    item(key = "problem", span = { GridItemSpan(maxLineSpan) }) {
                        MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("person-works")) })
                    }
                }
                if (filteredEntries.isEmpty() && !loading && problem == null && !hasMore) {
                    item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        FilewayEmptyState(R.drawable.ic_person, "暂无关联作品", "当前筛选条件下没有可浏览的影视作品。")
                    }
                }
                items(filteredEntries, key = { "person-works/${it.poster.id}" }) { entry ->
                    MediaPosterCard(entry.poster, imageLoader) { onAction(PhoneMediaAction.OpenItem(entry.poster.id)) }
                }
                if (loading && entries.isNotEmpty()) {
                    item(key = "loading-more", span = { GridItemSpan(maxLineSpan) }) {
                        PhoneDetailLoading("正在加载更多作品")
                    }
                }
            }
            }
        }
    }
}
