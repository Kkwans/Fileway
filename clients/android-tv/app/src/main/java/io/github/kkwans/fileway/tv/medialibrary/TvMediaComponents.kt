package io.github.kkwans.fileway.tv.medialibrary

import io.github.kkwans.fileway.tv.LocalTvPalette
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalWindowInfo
import io.github.kkwans.fileway.tv.LocalTvRibbon
import kotlinx.coroutines.ensureActive
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.*
import coil3.ImageLoader
import coil3.request.crossfade
import coil3.compose.AsyncImage
import io.github.kkwans.fileway.tv.LocalTvLayout
import io.github.kkwans.fileway.tv.LocalTvMotion
import io.github.kkwans.fileway.tv.TvLoadingLabel
import androidx.compose.foundation.border
import androidx.compose.ui.text.font.FontWeight
import io.github.kkwans.fileway.tv.tvTextStyle
import io.github.kkwans.fileway.tv.TvRibbonAction
import io.github.kkwans.fileway.tv.TvRibbonColors
import io.github.kkwans.fileway.tv.TvRibbonEasing
import io.github.kkwans.fileway.tv.TvTheme
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaSectionHeader
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaSectionHeaderStyle
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaSpace
import io.github.kkwans.fileway.tv.LocalTvInteractive
import io.github.kkwans.fileway.tv.delayedBusy
import io.github.kkwans.fileway.tv.tvPlayOpticalOffset
import io.github.kkwans.fileway.tv.tvTouch
import io.github.kkwans.fileway.design.R as Art

internal data class TvMediaFocusBinding(
    val targetId: String?, val targetOrigin: String?,
    val onOpen: (String, String) -> Unit, val onRestored: () -> Unit,
)
internal val LocalTvMediaFocusBinding = staticCompositionLocalOf<TvMediaFocusBinding?> { null }

@Composable internal fun Modifier.tvMediaReturnFocus(id: String, origin: String): Modifier {
    val binding = LocalTvMediaFocusBinding.current ?: return this
    val latest by rememberUpdatedState(binding)
    val interactive = LocalTvInteractive.current && LocalTvRibbon.current.bodyActive
    val window = LocalWindowInfo.current
    val requester = remember(id, origin) { FocusRequester() }
    val bringIntoView = remember(id, origin) { BringIntoViewRequester() }
    val requested = binding.targetId == id && binding.targetOrigin == origin
    LaunchedEffect(id, origin, requested, interactive, window.isWindowFocused) {
        if (!requested || !interactive || !window.isWindowFocused) return@LaunchedEffect
        withFrameNanos { }
        bringIntoView.bringIntoView()
        coroutineContext.ensureActive()
        if (window.isWindowFocused && latest.targetId == id && latest.targetOrigin == origin &&
            requester.requestFocus()) latest.onRestored()
    }
    val tracked = onFocusChanged {
        if (it.isFocused && interactive && (latest.targetId == null ||
                latest.targetId == id && latest.targetOrigin == origin)) latest.onOpen(id, origin)
    }
    return if (requested) tracked.focusRequester(requester).bringIntoViewRequester(bringIntoView) else tracked
}

internal val LocalMediaColors = staticCompositionLocalOf { TvRibbonColors.dark }

@Composable
fun TvMediaTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    TvTheme(dark) {
        CompositionLocalProvider(LocalMediaColors provides LocalTvPalette.current,
            content = content)
    }
}

private data class RatingTagStyle(
    val brand: String,
    val chipBg: Color,
    val chipText: Color,
    val scoreColor: Color,
    val pillBg: Color,
    val pillBorder: Color,
)

@Composable
internal fun TvMediaRatingTag(rating: TvMediaRating, compact: Boolean = false) {
    val style = when (rating.source) {
        TvMediaRatingSource.DOUBAN -> RatingTagStyle("豆瓣", Color(0xFF1E9B47), Color.White, Color(0xFF8EF5AE), Color(0x2E1FD158), Color(0x6B2EE56B))
        TvMediaRatingSource.IMDB -> RatingTagStyle("IMDb", Color(0xFFF5C518), Color(0xFF121212), Color(0xFFFFE175), Color(0x29F5C518), Color(0x66F5C518))
        TvMediaRatingSource.ROTTEN_TOMATOES_CRITICS -> RatingTagStyle("烂番茄", Color(0xFFE53935), Color.White, Color(0xFFFF9E94), Color(0x29FA320A), Color(0x66FF5252))
        TvMediaRatingSource.ROTTEN_TOMATOES_AUDIENCE -> RatingTagStyle("爆米花", Color(0xFFF59E0B), Color(0xFF121212), Color(0xFFFFD180), Color(0x29F59E0B), Color(0x66FFB74D))
        TvMediaRatingSource.TMDB -> RatingTagStyle("TMDB", Color(0xFF01B4E4), Color(0xFF04141A), Color(0xFF7CE8FF), Color(0x2901B4E4), Color(0x6601B4E4))
        TvMediaRatingSource.UGREEN -> RatingTagStyle("绿联", Color(0xFF28A39A), Color.White, Color(0xFF8EF0E8), Color(0x2E28A39A), Color(0x663CC8BE))
    }
    val outerShape = RoundedCornerShape(6.dp)
    val innerShape = RoundedCornerShape(4.dp)
    Row(
        Modifier.clip(outerShape)
            .background(style.pillBg)
            .border(.75.dp, style.pillBorder, outerShape)
            .padding(start = 3.dp, end = 7.dp, top = 3.dp, bottom = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.clip(innerShape)
                .background(style.chipBg)
                .padding(horizontal = 6.dp, vertical = 2.5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                style.brand,
                style = tvTextStyle(if (compact) 10.5f else 11f, if (compact) 14f else 15f, FontWeight.SemiBold),
                color = style.chipText,
                maxLines = 1,
            )
        }
        Text(
            rating.valueLabel,
            style = tvTextStyle(if (compact) 12.5f else 13f, if (compact) 16f else 17f, FontWeight.SemiBold)
                .copy(fontFeatureSettings = "tnum"),
            color = style.scoreColor,
            maxLines = 1,
        )
    }
}

@Composable
internal fun MediaAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    primary: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    progress: Float? = null,
) {
    TvRibbonAction(onClick, modifier, enabled, selected, primary = primary, progress = progress) {
        if (icon != null) {
            val iconSize = if (primary) 22.dp else 18.dp
            Icon(painterResource(icon), null,
                Modifier.size(iconSize).then(if (icon == Art.drawable.fileway_ic_play_filled) Modifier.offset(x = tvPlayOpticalOffset(iconSize)) else Modifier))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, style = MediaType.action)
    }
}

internal enum class MediaArtworkStyle(val gap: Dp, val separation: Color) {
    Home(1.5.dp, Color(0xFF0A1012)),
    Library(2.dp, Color(0xFF14201E)),
    Detail(2.dp, Color(0xFF091113)),
}

@Composable
internal fun MediaSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    container: Color = LocalMediaColors.current.surface,
    contentColor: Color = LocalMediaColors.current.text,
    selectionContainer: Boolean = true,
    artworkStyle: MediaArtworkStyle? = null,
    usePosterFrame: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalMediaColors.current
    val interactive = LocalTvInteractive.current && enabled
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val highlighted = focused && interactive
    val shape = MediaLayout.shape
    val motion = LocalTvMotion.current
    val surface by animateColorAsState(
        targetValue = when {
            selected && selectionContainer -> colors.selected
            hovered && interactive -> colors.raised
            else -> container
        },
        animationSpec = tween(motion.duration(120), easing = TvRibbonEasing),
        label = "media-surface-fill",
    )
    val frame = if (artworkStyle == null) {
        val ringAlpha by animateFloatAsState(
            if (highlighted) 1f else 0f,
            animationSpec = tween(motion.duration(120), easing = TvRibbonEasing),
            label = "media-surface-ring",
        )
        Modifier.drawBehind {
            if (ringAlpha > 0.01f) drawRoundRect(colors.focus.copy(alpha = ringAlpha), cornerRadius = CornerRadius(MediaLayout.radius.toPx()),
                style = Stroke(3.5.dp.toPx()))
        }
    } else {
        val scale = animateFloatAsState(
            targetValue = when {
                highlighted && !pressed -> motion.focusScale
                highlighted && pressed && !motion.reduced -> .98f
                else -> 1f
            },
            animationSpec = if (motion.lite) tween(motion.duration(if (pressed) 80 else 130), easing = TvRibbonEasing)
            else spring(dampingRatio = .74f, stiffness = 460f),
            label = "artwork-focus",
        )
        val ringAlpha by animateFloatAsState(
            targetValue = when {
                highlighted -> 1f
                interactive && hovered -> .55f
                else -> 0f
            },
            animationSpec = tween(motion.duration(120), easing = TvRibbonEasing),
            label = "artwork-ring-alpha",
        )
        Modifier.zIndex(if (highlighted) 1f else 0f)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .drawBehind {
                if (ringAlpha > 0.01f) {
                    val ringColor = colors.focus.copy(alpha = ringAlpha)
                    fun frame(outset: Dp, color: Color) {
                        val d = outset.toPx()
                        drawRoundRect(color, Offset(-d, -d), Size(size.width + 2 * d, size.height + 2 * d),
                            CornerRadius(MediaLayout.radius.toPx() + d))
                    }
                    if (highlighted) {
                        frame(3.5.dp, ringColor)
                        frame(artworkStyle.gap, artworkStyle.separation.copy(alpha = ringAlpha))
                    } else frame(1.5.dp, ringColor)
                }
            }
    }
    if (usePosterFrame) {
        // The poster already owns scale, outline and z order. A second focus
        // animation from TV Surface would cause row placement on every frame.
        Box(modifier.then(frame).clip(shape).background(surface)
            .semantics { this.selected = selected }
            .clickable(interactionSource = interaction, indication = null, enabled = interactive,
                role = Role.Button, onClick = onClick), content = content)
        return
    }
    Surface(onClick = onClick, enabled = interactive, interactionSource = interaction,
        modifier = modifier.tvTouch(onClick, interactive, interaction, onLongClick).hoverable(interaction, enabled = interactive)
            .focusProperties { canFocus = interactive }.semantics { this.selected = selected; role = Role.Button }
            .then(frame),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = surface, contentColor = contentColor,
            focusedContainerColor = surface, focusedContentColor = contentColor,
            pressedContainerColor = colors.raised, pressedContentColor = colors.text,
            disabledContainerColor = surface, disabledContentColor = colors.secondary),
        content = content)
}

@Composable
internal fun MediaArtwork(
    artwork: TvMediaArtwork?, imageLoader: ImageLoader, modifier: Modifier,
    fallbackIcon: Int = Art.drawable.fileway_ic_video,
    decorative: Boolean = false,
    fallbackTitle: String? = null,
    imageAlpha: (() -> Float)? = null,
    // Film grids know both dimensions before the item enters the viewport.
    fixedWidth: Dp? = null, fixedHeight: Dp? = null,
    imageAlignment: Alignment = Alignment.Center,
) {
    val colors = LocalMediaColors.current
    val density = LocalDensity.current
    val motion = LocalTvMotion.current
    val fade = if (decorative || motion.lite || imageAlpha != null) 0 else motion.duration(140)
    val base = modifier.background(if (decorative) colors.canvas else colors.surface)
    @Composable fun Cover(w: Dp, h: Dp) {
        val width = with(density) { w.roundToPx() }.coerceIn(1, 1920)
        val height = with(density) { h.roundToPx() }.coerceIn(1, 1080)
        val request = remember(artwork?.request, width, height, fade) {
            artwork?.request?.newBuilder()?.size(width, height)?.crossfade(fade)?.build()
        }
        var failed by remember(request) { mutableStateOf(false) }
        // Keep the same quiet surface until the first bitmap arrives. Never
        // flash a "missing" icon or a second title for an in-flight request.
        if (request == null || failed) {
            if (!decorative && !fallbackTitle.isNullOrBlank()) {
                Column(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(colors.raised, colors.surface, colors.canvas)))
                    .padding(start = FilewayMediaSpace.Tv.content, end = FilewayMediaSpace.Tv.content,
                        top = FilewayMediaSpace.Tv.content + 26.dp, bottom = 36.dp).clearAndSetSemantics { },
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                    Text("暂无海报", style = MediaType.secondary, color = colors.secondary.copy(alpha = .75f))
                    Text(fallbackTitle, style = MediaType.itemTitle, color = colors.text, maxLines = 3,
                        overflow = TextOverflow.Ellipsis)
                }
            } else if (!decorative) Icon(painterResource(fallbackIcon), null, Modifier.size(32.dp), tint = colors.secondary)
        }
        if (request != null) AsyncImage(model = request, imageLoader = imageLoader,
            contentDescription = null, modifier = Modifier.fillMaxSize().then(
                if (imageAlpha == null) Modifier else Modifier.graphicsLayer {
                    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                    alpha = imageAlpha()
                }), contentScale = ContentScale.Crop, alignment = imageAlignment,
            onSuccess = { failed = false }, onError = { failed = true })
    }
    if (fixedWidth != null && fixedHeight != null) {
        Box(base, contentAlignment = Alignment.Center) { Cover(fixedWidth, fixedHeight) }
    } else {
        BoxWithConstraints(base, contentAlignment = Alignment.Center) { Cover(maxWidth, maxHeight) }
    }
}

@Composable
internal fun MediaBackdrop(artwork: TvMediaArtwork?, imageLoader: ImageLoader, modifier: Modifier) {
    val colors = LocalMediaColors.current
    Box(modifier) {
        if (artwork == null) {
            Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(colors.canvas, colors.surface, colors.canvas))))
            return@Box
        }
        MediaArtwork(artwork, imageLoader, Modifier.matchParentSize(), decorative = true)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to colors.canvas.copy(alpha = .98f), .42f to colors.canvas.copy(alpha = .91f),
            .65f to colors.canvas.copy(alpha = .35f), 1f to colors.canvas.copy(alpha = .08f))))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to colors.canvas.copy(alpha = .25f), .4f to Color.Transparent,
            .72f to colors.canvas.copy(alpha = .38f), 1f to colors.canvas)))
    }
}

@Composable
internal fun MediaProgress(progress: Float?, modifier: Modifier = Modifier) {
    if (progress == null || !progress.isFinite()) return
    val colors = LocalMediaColors.current
    Box(modifier.height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .25f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(colors.accent))
    }
}

@Composable
internal fun rememberFittedPosterSubtitle(
    item: TvMediaCard,
    maxWidth: Dp,
    style: androidx.compose.ui.text.TextStyle,
): String {
    val mode = io.github.kkwans.fileway.tv.LocalTvDisplay.current.posterSubtitleMode
    val density = LocalDensity.current
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    return remember(item.yearLabel, item.genreLabel, item.countryLabel, item.availabilityLabel, mode, maxWidth, style, density, measurer) {
        val extras = when (mode) {
            io.github.kkwans.fileway.tv.TvPosterSubtitleMode.YEAR_GENRE -> item.genreLabel.orEmpty().split(" · ", "·", "/", "、").map(String::trim).filter(String::isNotBlank)
            io.github.kkwans.fileway.tv.TvPosterSubtitleMode.YEAR_COUNTRY -> item.countryLabel.orEmpty().split(" · ", "·", "/", "、").map(String::trim).filter(String::isNotBlank)
            io.github.kkwans.fileway.tv.TvPosterSubtitleMode.YEAR_ONLY -> emptyList()
        }
        val candidates = listOfNotNull(item.yearLabel?.takeIf(String::isNotBlank)) + extras +
            listOfNotNull(item.availabilityLabel?.takeIf(String::isNotBlank))
        if (candidates.isEmpty()) return@remember ""
        val maxPx = with(density) { maxWidth.toPx() }
        val built = mutableListOf(candidates.first())
        for (i in 1 until candidates.size) {
            val next = (built + candidates[i]).joinToString(" · ")
            val w = measurer.measure(androidx.compose.ui.text.AnnotatedString(next), style = style, softWrap = false, maxLines = 1).size.width
            if (w <= maxPx) built.add(candidates[i]) else break
        }
        built.joinToString(" · ")
    }
}

@Composable
internal fun MediaPoster(item: TvMediaCard, imageLoader: ImageLoader, onClick: () -> Unit, modifier: Modifier = Modifier,
    width: Dp = 132.dp, onFocused: (() -> Unit)? = null) {
    val colors = LocalMediaColors.current
    val focus = LocalTvMediaFocusBinding.current
    val subtitle = rememberFittedPosterSubtitle(item, width, MediaType.secondary)
    Column(modifier.width(width), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MediaSurface({ focus?.onOpen?.invoke(item.id, "poster"); onClick() }, Modifier.fillMaxWidth().aspectRatio(2f / 3f)
            .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
            .tvMediaReturnFocus(item.id, "poster")
            .semantics { contentDescription = item.title }, artworkStyle = MediaArtworkStyle.Library) {
            MediaArtwork(item.poster, imageLoader, Modifier.fillMaxSize(), fallbackTitle = item.title)
            item.primaryRating?.let { rating ->
                Text("${rating.source.label} ${rating.valueLabel}", Modifier.align(Alignment.TopStart)
                    .padding(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xE60A1417)).padding(horizontal = 6.dp, vertical = 3.dp),
                    style = MediaType.badge, color = colors.score, maxLines = 2)
            }
            item.extentLabel?.takeIf(String::isNotBlank)?.let { label ->
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .85f)))).padding(8.dp)) {
                    Text(label, style = MediaType.secondary, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Text(item.title, style = MediaType.itemTitle, color = colors.text,
            minLines = 1, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, style = MediaType.secondary, color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun MediaShelf(
    shelf: TvMediaShelf, imageLoader: ImageLoader, onItem: (String) -> Unit,
    onRetry: ((String) -> Unit)? = null,
    onMore: (() -> Unit)? = null,
) {
    if (!tvMediaShelfVisible(shelf)) return
    val listState = key(shelf.id) { rememberLazyListState() }
    TvMediaRowLoadMore(listState, shelf.hasMore, shelf.loading, shelf.error, onMore, empty = shelf.items.isEmpty())
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MediaSectionTitle(shelf.title)
        if (shelf.error != null) MediaStatus(shelf.error, onRetry = onRetry?.let { { it(shelf.id) } }, compact = true)
        if (shelf.loading && shelf.items.isEmpty()) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                MediaShelfSkeletonRow()
                if (shelf.error == null) MediaSkeletonStatus()
            }
        } else if (shelf.loading) MediaInlineLoading(if (shelf.hasMore) "正在加载更多…" else "正在加载…")
        if (shelf.items.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = mediaCardWidth(maxWidth, 128.dp, 6)
            LazyRow(state = listState, contentPadding = MediaLayout.rowPadding,
                horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap), modifier = Modifier.focusGroup()) {
                items(shelf.items, key = { it.id }) { item -> MediaPoster(item, imageLoader, { onItem(item.id) }, width = width) }
            }
        }
        if (shelf.hasMore && onMore != null) MediaAction("加载更多",
            onMore, Modifier.padding(horizontal = MediaLayout.pageInset), enabled = !shelf.loading)
    }
}

/** One status per request, outside the grid so lazy cards never own animation clocks. */
@Composable
internal fun MediaSkeletonStatus() {
    Box(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = MediaLayout.pageInset), contentAlignment = Alignment.Center) {
        if (delayedBusy(true)) TvLoadingLabel("正在加载作品")
    }
}

@Composable
internal fun MediaWorksSkeletonCard(modifier: Modifier = Modifier) {
    val colors = LocalMediaColors.current
    val density = LocalDensity.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(colors.raised, MediaLayout.shape))
        Box(Modifier.fillMaxWidth().height(with(density) { MediaType.itemTitle.lineHeight.toDp() })
            .background(colors.raised, RoundedCornerShape(4.dp)))
        Box(Modifier.fillMaxWidth(.55f).height(with(density) { MediaType.secondary.lineHeight.toDp() })
            .background(colors.raised, RoundedCornerShape(4.dp)))
    }
}

@Composable
private fun MediaShelfSkeletonRow() {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = mediaCardWidth(maxWidth, 128.dp, 6)
        val columns = ((maxWidth - MediaLayout.pageInset * 2 + MediaLayout.itemGap) /
            (width + MediaLayout.itemGap)).toInt().coerceAtLeast(1)
        Row(Modifier.fillMaxWidth().padding(MediaLayout.rowPadding),
            horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap)) {
            repeat(columns) {
                MediaWorksSkeletonCard(Modifier.width(width))
            }
        }
    }
}

@Composable
internal fun TvMediaRowLoadMore(state: LazyListState, hasMore: Boolean, loading: Boolean,
    error: String?, onMore: (() -> Unit)?, empty: Boolean = false) {
    val currentOnMore by rememberUpdatedState(onMore)
    LaunchedEffect(state, hasMore, loading, error, onMore != null, empty) {
        if (!hasMore || loading || error != null || onMore == null) return@LaunchedEffect
        if (empty && tvMediaShouldLoadEmptyPage(hasMore, loading, error)) {
            currentOnMore?.invoke()
            return@LaunchedEffect
        }
        snapshotFlow {
            (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) to state.layoutInfo.totalItemsCount
        }.collect { (lastVisible, itemCount) ->
            if (tvMediaShouldLoadMore(lastVisible, itemCount, hasMore, loading, error)) currentOnMore?.invoke()
        }
    }
}

@Composable
internal fun MediaSectionTitle(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    val endPadding = if (action != null && onAction != null) (MediaLayout.pageInset - 14.dp).coerceAtLeast(0.dp) else MediaLayout.pageInset
    FilewayMediaSectionHeader(
        title = title,
        modifier = Modifier.padding(start = MediaLayout.pageInset, end = endPadding),
        style = FilewayMediaSectionHeaderStyle(
            titleStyle = MediaType.sectionTitle,
            titleColor = LocalMediaColors.current.text,
            minHeight = 0.dp,
        ),
    ) {
        if (action != null && onAction != null) TvRibbonAction(onAction, quiet = true) {
            Text(action, style = tvTextStyle(14.5f, 20f, FontWeight.Medium))
            Spacer(Modifier.width(2.dp))
            Icon(
                painterResource(Art.drawable.fileway_ic_expand_more),
                null,
                Modifier.size(17.dp).rotate(-90f),
            )
        }
    }
}

@Composable
internal fun MediaStatus(message: String, onRetry: (() -> Unit)? = null, compact: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(horizontal = MediaLayout.pageInset, vertical = if (compact) 12.dp else 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(message, style = MediaType.body, color = LocalMediaColors.current.secondary)
        if (onRetry != null) MediaAction("重试", onRetry, icon = Art.drawable.fileway_ic_refresh)
    }
}

@Composable
internal fun MediaInlineLoading(message: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(28.dp).padding(horizontal = MediaLayout.pageInset), contentAlignment = Alignment.Center) {
        if (delayedBusy(true)) TvLoadingLabel(message, inline = true)
    }
}

/** The caller keeps this in the loading branch so completion/disposal cancels the pending cue. */
@Composable
internal fun MediaLoadingStatus(message: String, compact: Boolean = false) {
    val slot = if (compact) Modifier.fillMaxWidth().height(48.dp) else Modifier.fillMaxSize()
    Box(slot, contentAlignment = Alignment.Center) {
        key(message) {
            if (delayedBusy(true)) TvLoadingLabel(message)
        }
    }
}

/** Supply only destinations that are actually wired. Selection is not keyboard focus. */
@Composable
fun TvMediaTopBar(
    items: List<TvMediaNavigationItem>, selectedId: String?, onSelect: (String) -> Unit,
    onSearch: (() -> Unit)? = null, onSettings: (() -> Unit)? = null,
    onFilters: (() -> Unit)? = null, filterActive: Boolean = false,
) {
    val colors = LocalMediaColors.current
    Row(Modifier.fillMaxWidth().padding(start = MediaLayout.pageInset, end = MediaLayout.pageInset, top = LocalTvLayout.current.vertical, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Text("栖卷", style = MediaType.pageTitle, color = colors.text)
        LazyRow(Modifier.weight(1f).focusGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(MediaLayout.focusGutter)) {
            items(items, key = { it.id }) { item ->
                Column {
                    if (item.id == selectedId) Text(item.label, Modifier.heightIn(min = FilewayMediaSpace.Tv.remoteTarget)
                        .padding(horizontal = 12.dp, vertical = 12.dp), style = MediaType.action, color = colors.accent)
                    else MediaQuietAction(item.label, { onSelect(item.id) }, Modifier.tvMediaReturnFocus(item.id, "navigation"))
                    if (item.id == selectedId) Box(Modifier.align(Alignment.CenterHorizontally)
                        .width(28.dp).height(2.dp).background(colors.accent, RoundedCornerShape(2.dp)))
                    else Spacer(Modifier.height(2.dp))
                }
            }
        }
        if (onSearch != null) MediaIconAction("搜索", onSearch, Art.drawable.fileway_ic_search,
            modifier = Modifier.tvMediaReturnFocus("search", "navigation"))
        if (onFilters != null) MediaQuietAction(if (filterActive) "已筛选" else "筛选", onFilters,
            Modifier.tvMediaReturnFocus("filters", "navigation"), icon = Art.drawable.fileway_ic_filter,
            selected = filterActive)
        if (onSettings != null) MediaIconAction("设置", onSettings, Art.drawable.fileway_ic_settings)
    }
}

/** Quiet actions retain full native input/focus behavior without creating a wall of pills. */
@Composable
internal fun MediaQuietAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    icon: Int? = null, selected: Boolean = false, enabled: Boolean = true) {
    TvRibbonAction(onClick, modifier, enabled, selected, quiet = true) {
        if (icon != null) {
            Icon(painterResource(icon), null, Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, style = MediaType.action)
    }
}

@Composable
internal fun MediaIconAction(label: String, onClick: () -> Unit, icon: Int, modifier: Modifier = Modifier,
    enabled: Boolean = true) {
    TvRibbonAction(onClick, modifier, enabled, quiet = true, iconLabel = label) {
        Icon(painterResource(icon), null, Modifier.size(21.dp))
    }
}
