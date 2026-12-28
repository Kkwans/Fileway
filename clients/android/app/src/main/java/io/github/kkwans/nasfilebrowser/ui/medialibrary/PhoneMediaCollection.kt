package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.data.MediaCatalogArtwork
import io.github.kkwans.nasfilebrowser.data.MediaCatalogCollection
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayDarkCanvasOwner
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayLightStatusIconsOwner
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayCustomColorTheme
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySpace
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTopAppBar as FilewayTopAppBar
import io.github.kkwans.fileway.design.R as Art
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PhoneMediaCollectionResult(
    collection: MediaCatalogCollection,
    imageLoader: ImageLoader,
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isLight = colors.background.luminance() > 0.5f
    Card(
        onClick = onOpen,
        shape = RoundedCornerShape(PhoneMediaRadius.card),
        border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (isLight) 0.75f else 0.45f)),
        colors = CardDefaults.cardColors(containerColor = if (isLight) colors.surface else colors.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CollectionPosterCollage(
                collection = collection,
                imageLoader = imageLoader,
                modifier = Modifier.height(76.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = collection.name,
                        style = PhoneMediaType.itemTitle,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                val preview = collection.preview.take(3).joinToString(" · ") { it.title.ifBlank { "未命名影视" } }
                Text(
                    text = preview.ifBlank { "暂无作品预览" },
                    style = PhoneMediaType.secondary,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CollectionPosterCollage(
    collection: MediaCatalogCollection,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
) {
    val binding = LocalMediaArtworkBinding.current
    var unavailable by remember(binding, collection) { mutableStateOf(emptySet<MediaCatalogArtwork>()) }
    // A preview may contain fewer than three items. A failed poster can use
    // the same item's backdrop, but never borrow an unrelated item's artwork.
    val covers = remember(collection, unavailable) {
        collection.preview.asSequence().distinctBy { it.ref }.mapNotNull { card ->
            card.artwork?.takeUnless { it in unavailable }
                ?: card.backdrop?.takeUnless { it in unavailable }
        }.take(3).toList()
    }
    val fraction = if (LocalDensity.current.fontScale > 1.2f) 0.28f else 0.34f
    val singlePoster = covers.size == 1 && covers.first().role != "backdrop"
    val width = if (singlePoster || covers.isEmpty()) Modifier.width(51.dp)
        else Modifier.fillMaxWidth(fraction)
    Row(
        modifier = modifier.then(width).clip(RoundedCornerShape(9.dp)),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (covers.isEmpty()) {
            EditorialArtworkPlaceholder(
                title = collection.name,
                style = EditorialArtworkStyle.COLLAGE,
                modifier = Modifier.fillMaxSize(),
            )
        }
        covers.forEach { art ->
            key(art) {
                MediaImage(
                    MediaArtwork(catalog = art),
                    imageLoader,
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(6.dp)),
                    framed = false,
                    placeholderTitle = collection.name,
                    placeholderStyle = EditorialArtworkStyle.COLLAGE,
                    onUnavailable = { unavailable = unavailable + art },
                )
            }
        }
    }
}

@Composable
internal fun PhoneMediaCollectionGrid(
    collections: List<MediaCatalogCollection>,
    loading: Boolean,
    problem: MediaProblem?,
    hasMore: Boolean,
    imageLoader: ImageLoader,
    onAction: (PhoneMediaAction) -> Unit,
    modifier: Modifier = Modifier,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState = rememberLazyGridState(),
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxSize()) {
        val boxWidth = maxWidth
        val grid = phoneMediaGridSpec(boxWidth)
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        PhoneMediaGridLoadMore(gridState, hasMore, loading, problem != null) {
            onAction(PhoneMediaAction.LoadMore("collection-hub"))
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = if (boxWidth >= 600.dp) 320.dp else 280.dp),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = grid.pageInset,
                end = grid.pageInset,
                top = FilewaySpace.content,
                bottom = 24.dp + navBottom,
            ),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (loading && collections.isEmpty()) {
                items(List(6) { it }, key = { "collection-hub-skeleton/$it" }) {
                    CollectionHubCardSkeleton()
                }
            }
            problem?.let { issue ->
                item(key = "hub-problem", span = { GridItemSpan(maxLineSpan) }) {
                    MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("collection-hub")) })
                }
            }
            if (collections.isEmpty() && !loading && problem == null && !hasMore) {
                item(key = "hub-empty", span = { GridItemSpan(maxLineSpan) }) {
                    FilewayEmptyState(
                        Art.drawable.fileway_ic_library,
                        "暂无系列合集",
                        "当媒体库中收录多部同系列电影时，会自动聚合成系列合集。",
                    )
                }
            }
            items(collections, key = { "hub/${it.ref.libraryId}/${it.ref.collectionId}" }) { item ->
                PhoneMediaCollectionResult(item, imageLoader) {
                    onAction(PhoneMediaAction.OpenCollection(item.ref.libraryId, item.ref.collectionId))
                }
            }
            if (hasMore && !loading) {
                item(key = "hub-more", span = { GridItemSpan(maxLineSpan) }) {
                    MediaPaging("collection-hub", false, true, onAction)
                }
            } else if (loading && collections.isNotEmpty()) {
                item(key = "hub-loading-more", span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.primary)
                        Text("正在加载更多合集…", style = PhoneMediaType.secondary, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PhoneMediaCollectionWorks(
    name: String,
    entries: List<MediaPoster>,
    loading: Boolean,
    problem: MediaProblem?,
    hasMore: Boolean,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onAction: (PhoneMediaAction) -> Unit,
    collectionKey: String = name,
) {
    val heroArt = entries.firstOrNull { it.backdrop != null }?.backdrop ?: entries.firstOrNull()?.poster
    val toneScope = rememberCoroutineScope()
    var heroTone by remember(
        collectionKey,
        heroArt?.catalog?.assetId,
        heroArt?.catalog?.revision,
        heroArt?.endpoint,
    ) { mutableStateOf<Color?>(null) }
    val animatedTone by animateColorAsState(
        targetValue = heroTone ?: PhoneMediaInk.defaultHeroTone,
        animationSpec = tween(380),
        label = "collectionHeroTone",
    )
    val canvas = lerp(Color(0xFF0E1015), animatedTone, 0.36f)
    val darkScheme = immersiveCinemaDarkColorScheme(canvas, MaterialTheme.colorScheme)
    val statusIcons = LocalFilewayLightStatusIconsOwner.current
    val statusOwner = remember { Any() }
    SideEffect { statusIcons(statusOwner, true) }
    DisposableEffect(statusIcons, statusOwner) { onDispose { statusIcons(statusOwner, null) } }
    val registerDarkCanvas = LocalFilewayDarkCanvasOwner.current
    val canvasOwner = remember { Any() }
    DisposableEffect(registerDarkCanvas, canvasOwner) {
        registerDarkCanvas(canvasOwner, true)
        onDispose { registerDarkCanvas(canvasOwner, false) }
    }

    FilewayCustomColorTheme(colorScheme = darkScheme, dark = true) {
        CompositionLocalProvider(LocalContentColor provides darkScheme.onBackground) {
            BoxWithConstraints(Modifier.fillMaxSize().background(canvas)) {
                val boxWidth = maxWidth
                val grid = phoneMediaGridSpec(boxWidth)
                val gridState = rememberLazyGridState()
                val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val heroHeight = when {
                    maxHeight < 480.dp -> 164.dp
                    heroArt == null && !(loading && entries.isEmpty()) -> if (boxWidth < 600.dp) 184.dp else 210.dp
                    boxWidth < 600.dp -> (boxWidth * 0.76f).coerceIn(222.dp, 342.dp)
                    else -> (maxHeight * 0.50f).coerceIn(280.dp, 460.dp)
                }
                PhoneMediaGridLoadMore(gridState, hasMore, loading, problem != null) {
                    onAction(PhoneMediaAction.LoadMore("collection-works"))
                }
                io.github.kkwans.nasfilebrowser.ui.FilewayRefresh(
                    refreshing = loading && entries.isNotEmpty(),
                    onRefresh = { onAction(PhoneMediaAction.Refresh("collection-works")) },
                    modifier = Modifier.fillMaxSize(),
                ) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(grid.columns),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = grid.pageInset,
                        end = grid.pageInset,
                        top = 0.dp,
                        bottom = 24.dp + navBottom,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(FilewaySpace.content),
                    verticalArrangement = Arrangement.spacedBy(FilewaySpace.page),
                ) {
                    item(key = "collection-hero", span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.requiredWidth(boxWidth).height(heroHeight + statusBarTop)) {
                            if (heroArt == null && loading && entries.isEmpty()) {
                                io.github.kkwans.nasfilebrowser.ui.FilewaySkeletonBox(
                                    modifier = Modifier.fillMaxSize(),
                                    shape = RoundedCornerShape(0.dp),
                                    darkOverride = true,
                                )
                            } else if (heroArt != null) {
                                MediaImage(
                                    heroArt,
                                    imageLoader,
                                    Modifier.fillMaxSize(),
                                    framed = false,
                                    alignment = BiasAlignment(0f, -0.35f),
                                    showPlaceholder = false,
                                    onBitmapLoaded = { bmp ->
                                        if (heroTone == null) {
                                            toneScope.launch {
                                                heroTone = withContext(Dispatchers.Default) {
                                                    extractDominantHeroTone(bmp)
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                            Box(
                                Modifier.fillMaxSize().background(
                                    Brush.horizontalGradient(
                                        0.00f to canvas.copy(alpha = 0.72f),
                                        0.38f to canvas.copy(alpha = 0.28f),
                                        0.72f to Color.Transparent,
                                    ),
                                ),
                            )
                            Box(
                                Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(
                                        0.00f to Color.Black.copy(alpha = 0.34f),
                                        0.28f to Color.Transparent,
                                        0.56f to Color.Transparent,
                                        0.76f to canvas.copy(alpha = 0.58f),
                                        0.90f to canvas.copy(alpha = 0.88f),
                                        1.00f to canvas,
                                    ),
                                ),
                            )
                            Row(
                                Modifier.fillMaxWidth()
                                    .statusBarsPadding()
                                    .padding(horizontal = grid.pageInset, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    onClick = onBack,
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.36f),
                                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.22f)),
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        FilewayIcon(Art.drawable.fileway_ic_arrow_back, "返回", Modifier.size(20.dp), tint = Color.White)
                                    }
                                }
                            }
                            Column(
                                Modifier.align(Alignment.BottomStart)
                                    .widthIn(max = 560.dp)
                                    .padding(horizontal = grid.pageInset, vertical = 22.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(PhoneMediaRadius.pill),
                                color = Color.White.copy(alpha = 0.16f),
                                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.24f)),
                            ) {
                                Text(
                                    text = "系列合集",
                                    style = phoneMediaTextStyle(11, 14, FontWeight.SemiBold),
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                            if (entries.isNotEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(PhoneMediaRadius.pill),
                                    color = Color.Black.copy(alpha = 0.40f),
                                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.20f)),
                                ) {
                                    Text(
                                        text = if (hasMore || loading || problem != null) "已加载 ${entries.size} 部" else "共 ${entries.size} 部作品",
                                        style = phoneMediaTextStyle(11, 14, FontWeight.Medium, tabularNumerals = true),
                                        color = Color.White.copy(alpha = 0.92f),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            } else if (loading) {
                                io.github.kkwans.nasfilebrowser.ui.FilewaySkeletonBox(
                                    modifier = Modifier.width(68.dp).height(22.dp),
                                    shape = RoundedCornerShape(PhoneMediaRadius.pill),
                                    darkOverride = true,
                                )
                            }
                        }
                        Text(
                            text = name.ifBlank { "合集作品" },
                            style = phoneMediaTextStyle(if (boxWidth >= 600.dp) 30 else 24, if (boxWidth >= 600.dp) 36 else 30, FontWeight.Bold),
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                            }
                        }
                    }
            if (loading && entries.isEmpty()) {
                items(List(grid.columns * 2) { it }, key = { "collection-works-skeleton/$it" }) {
                    PhonePosterSkeleton()
                }
            } else if (loading) {
                item(key = "loading-more", span = { GridItemSpan(maxLineSpan) }) {
                    PhoneDetailLoading("正在加载更多合集作品")
                }
            }
            problem?.let { issue ->
                item(key = "problem", span = { GridItemSpan(maxLineSpan) }) {
                    MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("collection-works")) })
                }
            }
            if (entries.isEmpty() && !loading && problem == null && !hasMore) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    FilewayEmptyState(Art.drawable.fileway_ic_library, "暂无合集作品", "这个合集暂时没有可浏览的影视。")
                }
            }
            items(entries, key = { "collection-works/${it.id}" }) { entry ->
                MediaPosterCard(entry, imageLoader) { onAction(PhoneMediaAction.OpenItem(entry.id)) }
            }
            if (hasMore && !loading) {
                item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                    MediaPaging("collection-works", false, true, onAction)
                }
            }
        }
                }
            }
        }
    }
}

@Composable
private fun CollectionHubCardSkeleton() {
    val colors = MaterialTheme.colorScheme
    val isLight = colors.background.luminance() > 0.5f
    val shimmer = io.github.kkwans.nasfilebrowser.ui.rememberFilewayShimmerBrush()
    Card(
        shape = RoundedCornerShape(PhoneMediaRadius.card),
        border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (isLight) 0.75f else 0.45f)),
        colors = CardDefaults.cardColors(containerColor = if (isLight) colors.surface else colors.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.width(96.dp).height(76.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(shimmer),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth(0.58f).height(15.dp).clip(RoundedCornerShape(6.dp)).background(shimmer))
                Box(Modifier.fillMaxWidth(0.86f).height(11.dp).clip(RoundedCornerShape(5.dp)).background(shimmer))
                Box(Modifier.fillMaxWidth(0.48f).height(11.dp).clip(RoundedCornerShape(5.dp)).background(shimmer))
            }
        }
    }
}
