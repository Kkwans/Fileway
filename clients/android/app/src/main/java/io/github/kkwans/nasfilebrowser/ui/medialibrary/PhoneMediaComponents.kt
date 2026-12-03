package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.MediaLibraryRepository
import io.github.kkwans.nasfilebrowser.data.PreviewLease
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.FilewayIconButton
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaSectionHeader
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaSectionHeaderStyle
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaSpace
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusBanner
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayStatusKind
import io.github.kkwans.nasfilebrowser.ui.designsystem.filewayTextStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CancellationException

internal data class MediaArtworkBinding(val session: SessionContext, val repository: MediaLibraryRepository)
internal val LocalMediaArtworkBinding = staticCompositionLocalOf<MediaArtworkBinding?> { null }

internal object PhoneMediaType {
    val workTitle @Composable get() = phoneMediaTextStyle(30, 38, FontWeight.SemiBold)
    val pageTitle @Composable get() = phoneMediaTextStyle(20, 28, FontWeight.SemiBold)
    val sectionTitle @Composable get() = phoneMediaTextStyle(18, 26, FontWeight.SemiBold)
    val itemTitle @Composable get() = phoneMediaTextStyle(16, 23, FontWeight.Medium)
    val body @Composable get() = phoneMediaTextStyle(15, 24)
    val action @Composable get() = phoneMediaTextStyle(15, 22, FontWeight.Medium)
    val secondary @Composable get() = phoneMediaTextStyle(14, 21)
    val badge @Composable get() = phoneMediaTextStyle(12, 17, FontWeight.Medium)
}

internal data class PhoneMediaGridSpec(val columns: Int, val pageInset: Dp)

internal fun phoneMediaGridSpec(width: Dp, fontScale: Float = 1f): PhoneMediaGridSpec {
    val pageInset = if (width >= 600.dp) 24.dp else 23.dp
    val columns = if (width < 600.dp) {
        if (width < 360.dp || fontScale > 1.2f) 2 else 3
    } else {
        val minimumPoster = (if (width >= 840.dp) 144.dp else 136.dp) * fontScale.coerceIn(1f, 1.65f)
        val maximumColumns = if (width >= 840.dp) 6 else 4
        ((width - pageInset * 2 + 12.dp) / (minimumPoster + 12.dp)).toInt().coerceIn(2, maximumColumns)
    }
    return PhoneMediaGridSpec(columns, pageInset)
}

/** Shares the project's 350ms delayed centered ring and placeholder geometry. Requests and
 * loader are supplied by the authorized image pipeline, never built from provider URLs here. */
@Composable internal fun MediaImage(artwork: MediaArtwork?, loader: ImageLoader, modifier: Modifier,
    description: String? = null, person: Boolean = false, framed: Boolean = true,
    scale: ContentScale = ContentScale.Crop, fallback: (@Composable () -> Unit)? = null) {
    val binding = LocalMediaArtworkBinding.current
    val context = LocalContext.current
    var leasedRequest by remember(artwork?.catalog, artwork?.endpoint, binding) { mutableStateOf<ImageRequest?>(null) }
    var leaseFailed by remember(artwork?.catalog, artwork?.endpoint, binding) { mutableStateOf(false) }
    LaunchedEffect(artwork?.catalog, artwork?.endpoint, binding) {
        val owner = binding ?: return@LaunchedEffect
        val endpoint = artwork?.catalog?.let { owner.repository.artworkEndpoint(it) } ?: artwork?.endpoint ?: return@LaunchedEffect
        var lease: PreviewLease? = null
        try {
            lease = owner.session.api.assetLease(endpoint)
            leasedRequest = ImageRequest.Builder(context).data(lease.url)
                .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
            awaitCancellation()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { leaseFailed = true }
        finally { leasedRequest = null; runCatching { lease?.release() } }
    }
    val request = artwork?.request ?: leasedRequest
    var loaded by remember(request) { mutableStateOf(false) }
    var failed by remember(request) { mutableStateOf(false) }
    var showLoading by remember(request) { mutableStateOf(false) }
    LaunchedEffect(request, loaded, failed) {
        showLoading = false
        if (request != null && !loaded && !failed) { delay(350); showLoading = true }
    }
    val colors = MaterialTheme.colorScheme
    val shape = if (framed) RoundedCornerShape(8.dp) else RectangleShape
    Box(modifier.clip(shape).then(if (scale == ContentScale.Fit && !framed) Modifier else Modifier.background(colors.surfaceContainerLow)),
        contentAlignment = Alignment.Center) {
        if (!loaded && !showLoading && (request == null || failed || leaseFailed)) {
            if (fallback != null) fallback() else Box(Modifier.size(if (person) 52.dp else 60.dp),
                contentAlignment = Alignment.Center) {
                FilewayIcon(if (person) R.drawable.ic_person else R.drawable.ic_video, null,
                    Modifier.size(if (person) 36.dp else 28.dp),
                    tint = colors.onSurfaceVariant.copy(alpha = .72f))
            }
        }
        request?.let {
            AsyncImage(model = request, imageLoader = loader, contentDescription = description,
                modifier = Modifier.fillMaxSize(), contentScale = scale,
                onSuccess = { loaded = true; failed = false }, onError = { failed = true })
        }
        if (showLoading) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 2.dp)
    }
}

@Composable internal fun MediaHeading(title: String, modifier: Modifier = Modifier,
    actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    FilewayMediaSectionHeader(
        title = title,
        modifier = modifier,
        style = FilewayMediaSectionHeaderStyle(
            titleStyle = PhoneDetailType.section,
            titleColor = MaterialTheme.colorScheme.onBackground,
            minHeight = FilewayMediaSpace.Phone.touchTarget,
        ),
    ) {
        if (actionLabel != null && onAction != null) TextButton(onClick = onAction,
            modifier = Modifier.heightIn(min = FilewayMediaSpace.Phone.touchTarget)) { Text(actionLabel, style = PhoneMediaType.action) }
    }
}

@Composable internal fun MediaProblemCard(problem: MediaProblem, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(problem.title, style = PhoneMediaType.itemTitle)
        Text(problem.message, style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
        problem.recoveryLabel?.let { label -> TextButton(onRetry, Modifier.heightIn(min = 48.dp)) { Text(label) } }
    }
}

@Composable internal fun MediaLoading(label: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 48.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        CircularProgressIndicator(Modifier.size(36.dp), strokeWidth = 3.dp)
        Spacer(Modifier.height(16.dp))
        Text(label, style = PhoneMediaType.body, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable internal fun MediaSearchEntry(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "搜索影片、剧集、人物",
) {
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilewayIcon(R.drawable.ic_search, null, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(placeholder, Modifier.weight(1f), style = PhoneMediaType.body,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable internal fun MediaSearchPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(onClick = onClick, modifier = modifier.heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilewayIcon(R.drawable.ic_search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("搜索", style = PhoneMediaType.action, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable internal fun MediaBackdrop(item: MediaPoster, loader: ImageLoader, modifier: Modifier = Modifier,
    progress: Float? = null) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    Box(modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(Brush.linearGradient(listOf(
        colors.surfaceContainerHighest, colors.surfaceContainer, colors.surfaceContainerLow)))) {
        if (item.backdrop != null) {
            MediaImage(item.backdrop, loader, Modifier.fillMaxSize())
        } else {
            item.poster?.let { MediaImage(it, loader, Modifier.align(Alignment.CenterEnd)
                .fillMaxHeight().aspectRatio(2f / 3f).padding(12.dp)) }
            if (item.poster == null) Box(Modifier.align(Alignment.CenterEnd).padding(18.dp).size(48.dp)
                .background(colors.surface.copy(alpha = .52f), CircleShape), contentAlignment = Alignment.Center) {
                FilewayIcon(Art.drawable.fileway_ic_play_arrow, null, Modifier.size(26.dp), tint = colors.onSurfaceVariant.copy(alpha = .58f))
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
            Color.Transparent, Color.Transparent, Color.Black.copy(alpha = .84f)))))
        item.primaryRating?.let { rating ->
            Surface(Modifier.align(Alignment.TopEnd).padding(10.dp),
                color = Color.Black.copy(alpha = .58f), shape = MaterialTheme.shapes.small) {
                Text(mediaPosterRatingLabel(rating), Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    color = Color.White, style = PhoneMediaType.badge, maxLines = 1)
            }
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 16.dp)) {
            Text(item.title, color = Color.White, style = PhoneMediaType.itemTitle,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            mediaPosterSubtitle(item)?.let { subtitle ->
                Text(subtitle, color = Color.White.copy(alpha = .78f), style = PhoneMediaType.secondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        MediaProgress(progress, Modifier.align(Alignment.BottomStart))
    }
}

@Composable internal fun MediaIconAction(icon: Int, label: String, onClick: () -> Unit, enabled: Boolean = true) {
    FilewayIconButton(onClick, Modifier.size(48.dp), enabled = enabled) { FilewayIcon(icon, label) }
}

internal fun mediaPosterSubtitle(item: MediaPoster): String? =
    item.subtitle.takeIf { it.isNotBlank() && it != item.title }

@Composable internal fun MediaPosterCard(item: MediaPoster, loader: ImageLoader, showRating: Boolean = true, onClick: () -> Unit) {
    Card(onClick = onClick, shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background)) {
        Box {
            MediaImage(item.poster, loader, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            item.primaryRating?.takeIf { showRating }?.let { rating ->
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    .7f to Color.Transparent, 1f to Color.Black.copy(alpha = .48f))))
                Text(mediaPosterRatingLabel(rating), Modifier.align(Alignment.BottomEnd).padding(end = 7.dp, bottom = 6.dp)
                    .semantics { contentDescription = listOfNotNull(rating.source, rating.metric, rating.value).joinToString(" ") },
                    color = Color(0xFFF0A226), style = phoneMediaTextStyle(16, 22, FontWeight.Medium), maxLines = 1)
            }
        }
        Text(item.title, Modifier.padding(top = 6.dp).fillMaxWidth(), style = PhoneMediaType.action,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (item.subtitle.isNotBlank()) Text(item.subtitle, style = phoneMediaTextStyle(12, 18),
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        item.availability?.takeIf(String::isNotBlank)?.let { Text(it, style = PhoneMediaType.badge,
            color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable internal fun MediaPosterListRow(item: MediaPoster, loader: ImageLoader, showRating: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, color = Color.Transparent, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            MediaImage(item.poster, loader, Modifier.width(82.dp).aspectRatio(2f / 3f))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.title, style = PhoneMediaType.itemTitle, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (item.subtitle.isNotBlank()) Text(item.subtitle, style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (showRating) item.primaryRating?.let { Text("${it.source}  ${it.value}", style = PhoneMediaType.badge, color = MaterialTheme.colorScheme.primary) }
                item.availability?.let { Text(it, style = PhoneMediaType.badge, color = MaterialTheme.colorScheme.error) }
            }
            FilewayIcon(Art.drawable.fileway_ic_arrow_forward, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable internal fun MediaProgress(progress: Float?, modifier: Modifier = Modifier) {
    // Unknown or invalid durations must not turn into a made-up percentage.
    if (progress != null && progress.isFinite()) LinearProgressIndicator(
        progress = { progress.coerceIn(0f, 1f) }, modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
}

@Composable internal fun MediaPaging(section: String, loading: Boolean, hasMore: Boolean,
    onAction: (PhoneMediaAction) -> Unit) {
    if (loading) PhoneDetailLoading("正在加载更多…")
    else if (hasMore) TextButton(onClick = { onAction(PhoneMediaAction.LoadMore(section)) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("加载更多", style = PhoneMediaType.action) }
}

internal fun phoneMediaShouldLoadMore(lastVisibleIndex: Int, itemCount: Int, hasMore: Boolean,
    loading: Boolean, problem: Boolean = false): Boolean =
    hasMore && !loading && !problem && itemCount > 0 && lastVisibleIndex >= 0 &&
        lastVisibleIndex >= itemCount - 7

@Composable internal fun PhoneMediaGridLoadMore(state: LazyGridState, hasMore: Boolean, loading: Boolean,
    problem: Boolean, enabled: Boolean = true, onLoadMore: () -> Unit) {
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(state, hasMore, loading, problem, enabled) {
        if (!enabled || !hasMore || loading || problem) return@LaunchedEffect
        snapshotFlow {
            (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) to state.layoutInfo.totalItemsCount
        }.collect { (lastVisible, itemCount) ->
            if (phoneMediaShouldLoadMore(lastVisible, itemCount, hasMore, loading, problem)) currentOnLoadMore()
        }
    }
}
