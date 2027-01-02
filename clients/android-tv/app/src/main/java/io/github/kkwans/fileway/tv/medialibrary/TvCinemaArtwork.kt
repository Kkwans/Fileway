package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import coil3.request.allowRgb565
import coil3.request.crossfade
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

internal data class TvCinemaPreviewDetails(val plot: String?, val titleArtwork: TvMediaArtwork?)
internal val LocalTvSynopsis = compositionLocalOf<(suspend (String) -> TvCinemaPreviewDetails?)?> { null }

private data class TvPreviewDetailsState(val ready: Boolean = false, val details: TvCinemaPreviewDetails? = null)

/** The plot and optional title image share one authorized detail lookup. */
@Composable
private fun previewDetails(card: TvMediaCard): TvPreviewDetailsState {
    val lookup = LocalTvSynopsis.current
    val interactive = LocalTvInteractive.current
    var value by remember(card.id, card.poster, card.backdrop) {
        mutableStateOf(TvPreviewDetailsState(ready = lookup == null))
    }
    val latest by rememberUpdatedState(lookup)
    LaunchedEffect(card.id, card.poster, card.backdrop, interactive, lookup != null) {
        if (!interactive || value.ready) return@LaunchedEffect
        val fn = latest
        if (fn == null) {
            value = TvPreviewDetailsState(ready = true, details = null)
            return@LaunchedEffect
        }
        delay(380)
        try {
            val details = fn(card.id)
            ensureActive()
            value = TvPreviewDetailsState(ready = true, details = details)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = TvPreviewDetailsState(ready = true, details = null)
        }
    }
    return value
}

/** A decoded title image may replace the text without changing the heading slot or its label. */
@Composable
internal fun CinemaTitleArtwork(
    artwork: TvMediaArtwork?, title: String, loader: ImageLoader, modifier: Modifier, fallback: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterStart) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.roundToPx() }.coerceIn(1, 1280)
        val height = with(density) { maxHeight.roundToPx() }.coerceIn(1, 320)
        val request = remember(artwork, width, height) {
            artwork?.request?.newBuilder()?.size(width, height)?.allowRgb565(false)?.crossfade(false)?.build()
        }
        var ready by remember(request, loader) { mutableStateOf(false) }
        if (!ready) fallback()
        if (request != null) key(request, loader) {
            AsyncImage(model = request, imageLoader = loader, contentDescription = title.takeIf { ready },
                alignment = Alignment.CenterStart, contentScale = ContentScale.Fit,
                modifier = Modifier.matchParentSize().then(if (ready) Modifier.semantics { heading() } else Modifier.alpha(0f)),
                onSuccess = { ready = true }, onError = { ready = false })
        }
    }
}

/** A delayed identity, never a retained payload. Revoked cards disappear immediately. */
@Composable
internal fun cinemaPreview(current: TvMediaCard, authorized: List<TvMediaCard>, dwell: Long): TvMediaCard {
    var id by remember { mutableStateOf(current.id) }
    LaunchedEffect(current.id) {
        if (current.id != id) { delay(dwell); id = current.id }
    }
    return if (current.id == id) current else authorized.firstOrNull { it.id == id } ?: current
}

// Only light and shade are rasterized. Artwork and typography stay at display resolution.
private fun cinemaShade(library: Boolean): ImageBitmap {
    val shade = if (library) Brush.verticalGradient(
        0f to Color(0x5A041316),
        .16f to Color.Transparent,
        .42f to Color(0x18071012),
        .58f to Color(0xB80B1415),
        .78f to Color(0xFF0B1415),
    ) else Brush.verticalGradient(
        0f to Color(0x55050A0B),
        .14f to Color.Transparent,
        .48f to Color.Transparent,
        .72f to Color(0x8A071012),
        .95f to Color(0xFF090F11),
    )
    val side = if (library) Brush.horizontalGradient(
        0f to Color(0xCC071114),
        .26f to Color(0x6E091316),
        .52f to Color.Transparent,
    ) else Brush.horizontalGradient(
        0f to Color(0xBC070C10),
        .30f to Color(0x58070C10),
        .52f to Color.Transparent,
    )
    val bitmap = ImageBitmap(384, 216)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(384f, 216f)) {
        drawRect(side)
        drawRect(shade)
    }
    return bitmap
}
private val libraryShade by lazy { cinemaShade(true) }
private val homeShade by lazy { cinemaShade(false) }

private data class CinemaImage(val artwork: TvMediaArtwork, val painter: Painter)

/** Never bridge a load with an image from a removed card or a previous authorization scope. */
@Composable
internal fun CinemaBackdrop(
    card: TvMediaCard, loader: ImageLoader, library: Boolean, authorized: Set<TvMediaArtwork> = emptySet(),
) {
    val layout = LocalTvLayout.current
    val motion = LocalTvMotion.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val (width, height) = tvBackdropTargetSize(
        with(density) { layout.width.roundToPx() },
        with(density) { layout.height.roundToPx() },
        library = library,
        lite = motion.lite,
    )
    val duration = if (motion.fade) motion.duration(if (library) 190 else 220) else 0
    val shade = if (library) libraryShade else homeShade
    val artwork = card.backdrop
    val request = remember(artwork, width, height, duration) {
        artwork?.request?.newBuilder()?.size(width, height)?.crossfade(duration)?.build()
    }
    var previous by remember(loader) { mutableStateOf<CinemaImage?>(null) }
    var failed by remember(request) { mutableStateOf(false) }
    val placeholder = previous?.takeIf { it.artwork != artwork && it.artwork in authorized }?.painter
    if (previous != null && (artwork == null || previous?.artwork !in authorized)) {
        SideEffect { previous = null }
    }
    val colors = LocalMediaColors.current
    val background = remember(colors.canvas, colors.surface) { Brush.linearGradient(listOf(colors.canvas, colors.surface)) }
    Box(Modifier.fillMaxSize().background(background)) {
        if (artwork != null && request != null && !failed) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(if (library) .82f else .96f).clipToBounds()) {
                key(request) {
                    AsyncImage(model = request, imageLoader = loader, contentDescription = null,
                        placeholder = placeholder, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                            .height(layout.height).offset(y = -layout.height * if (library) .09f else .04f),
                        onSuccess = {
                            if (!motion.lite) previous = CinemaImage(artwork, it.result.image.asPainter(context))
                        },
                        onError = { previous = null; failed = true })
                }
            }
        } else if (card.poster != null) {
            val posterWidth = minOf(layout.contentWidth * .2f, layout.height * .25f)
            val posterHeight = posterWidth * 1.5f
            val pw = with(density) { posterWidth.roundToPx() }.coerceIn(1, 1024)
            val ph = with(density) { posterHeight.roundToPx() }.coerceIn(1, 1536)
            val fallbackRequest = remember(card.poster, pw, ph, duration) {
                card.poster.request.newBuilder().size(pw, ph).crossfade(duration).build()
            }
            var posterReady by remember(fallbackRequest) { mutableStateOf(false) }
            key(fallbackRequest) {
                AsyncImage(
                    model = fallbackRequest,
                    imageLoader = loader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.align(Alignment.TopEnd)
                        .padding(end = layout.horizontal, top = layout.vertical + 55.dp)
                        .width(posterWidth)
                        .aspectRatio(2f / 3f)
                        .clip(MediaLayout.shape)
                        .alpha(if (posterReady) 1f else 0f),
                    onSuccess = { posterReady = true },
                    onError = { posterReady = false },
                )
            }
        }
        Box(Modifier.matchParentSize().drawBehind {
            drawImage(shade, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
        })
    }
}

@Composable
internal fun CinemaSummary(
    card: TvMediaCard, library: Boolean, compact: Boolean, loader: ImageLoader? = null,
    titleHeight: Dp = if (compact) 48.dp else 60.dp, showMetadata: Boolean = true,
) {
    val colors = LocalMediaColors.current
    val enlarged = LocalTvDisplay.current.fontPercent >= 110 || LocalDensity.current.fontScale >= 1.1f
    val hasDetailTags = !card.countryLabel.isNullOrBlank() || !card.genreLabel.isNullOrBlank()
    val line = listOfNotNull(
        if (!library || !hasDetailTags) card.kindLabel else null,
        card.yearLabel,
        if (library) card.countryLabel else null,
        card.genreLabel,
        if (library) card.extentLabel else null,
    ).filter(String::isNotBlank).joinToString("   ·   ")
    val rating = card.primaryRating ?: card.ratings.firstOrNull()
    @Composable fun Metadata() {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (rating != null) {
                TvMediaRatingTag(rating, compact = true)
            }
            Text(line, style = tvTextStyle(14, 21, FontWeight.Medium), color = Color(0xFFE2E9EA),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val previewState = if (library && compact) TvPreviewDetailsState(ready = true) else previewDetails(card)
    val details = previewState.details
    val plot = card.overview?.takeIf { it.isNotBlank() } ?: details?.plot
    // Never flash originalTitle (English name) in the synopsis slot while the Chinese plot loads.
    val supporting = plot?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
        ?: if (!previewState.ready || library) null else listOfNotNull(
            card.countryLabel, card.extentLabel,
            rating?.let { it.source.label + " " + it.valueLabel },
        ).joinToString(" · ").ifBlank { null }
    Column(Modifier.fillMaxWidth(if (library) .71f else .62f)) {
        val titleStyle = when {
            library && (compact || enlarged) -> tvTextStyle(30, 39, FontWeight.Medium)
            !library && titleHeight < 50.dp * LocalDensity.current.fontScale -> tvTextStyle(30, 38, FontWeight.Medium)
            !library && card.title.length <= 10 -> tvTextStyle(42, 50, FontWeight.Medium)
            else -> MediaType.workTitle
        }
        val title: @Composable () -> Unit = {
            Text(card.title, Modifier.semantics { heading() }, style = titleStyle.copy(shadow = androidx.compose.ui.graphics.Shadow(
                Color(0x5401090D), androidx.compose.ui.geometry.Offset(0f, 2f), 12f)),
                color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val slot = Modifier.fillMaxWidth().height(titleHeight)
        if (loader != null) CinemaTitleArtwork(details?.titleArtwork, card.title, loader, slot, title)
        else Box(slot, contentAlignment = Alignment.CenterStart) { title() }
        if (library) {
            Metadata()
        } else if (showMetadata) {
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier.height(26.dp * LocalDensity.current.fontScale),
                contentAlignment = Alignment.CenterStart,
            ) { Metadata() }
        }
        if (!compact) {
            // Late plot responses must not move the title or the action row.
            Spacer(Modifier.height(if (library) 7.dp else 6.dp))
            Box(Modifier.height(with(LocalDensity.current) { MediaType.body.lineHeight.toDp() })) {
                if (!supporting.isNullOrBlank()) Text(supporting, style = MediaType.body,
                    color = Color(0xFFD8E2E7), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun CinemaTile(card: TvMediaCard, loader: ImageLoader, width: Dp, resume: TvMediaContinueItem?,
    library: Boolean, picked: Boolean, modifier: Modifier, home: Boolean = false,
    onHold: (() -> Unit)? = null, onClick: () -> Unit) {
    val colors = LocalMediaColors.current
    val wide = resume != null && !home
    var focused by remember { mutableStateOf(false) }
    val fittedMeta = if (resume == null && library) rememberFittedPosterSubtitle(card, width, MediaType.secondary) else ""
    val status = when {
        resume?.removing == true -> "正在移出…"
        resume != null -> listOfNotNull(resume.episodeLabel, resume.remainingLabel, card.availabilityLabel).joinToString(" · ")
        else -> fittedMeta
    }
    Column((if (home) Modifier.fillMaxWidth() else Modifier.width(width)).alpha(if (library || picked || focused) 1f else .8f)) {
        MediaSurface(onClick, modifier.fillMaxWidth().aspectRatio(if (wide) 16f / 9f else 2f / 3f)
            .onFocusChanged { focused = it.isFocused }.semantics {
                contentDescription = "${card.title} $status"
                if (onHold != null) onLongClick(if (resume == null) "作品操作" else "更多续播操作") {
                    onHold(); true
                }
            },
            artworkStyle = if (library) MediaArtworkStyle.Library else MediaArtworkStyle.Home,
            usePosterFrame = library, selected = home && picked, selectionContainer = false, onLongClick = onHold) {
            MediaArtwork(if (wide) card.backdrop ?: card.poster else card.poster ?: card.backdrop,
                loader, Modifier.fillMaxSize(), fallbackTitle = if (wide || resume != null) null else card.title,
                fixedWidth = width, fixedHeight = width * if (wide) 9f / 16f else 1.5f)
            if (wide) {
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    .48f to Color.Transparent, 1f to Color(0xDA050A10))))
                Text(card.title, Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 10.dp),
                    color = colors.text, style = tvTextStyle(16.5f, 23f, FontWeight.Medium), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            } else if (resume != null && status.isNotBlank()) {
                val caption = if (resume.removing) status else card.availabilityLabel ?:
                    listOfNotNull(resume.episodeLabel, resume.remainingLabel).joinToString("\n")
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(
                    listOf(Color.Transparent, Color(0xD7050A10), Color(0xF0050A10))))
                    .padding(start = 8.dp, end = 8.dp, top = 20.dp, bottom = 8.dp)) {
                    Text(caption, style = MediaType.secondary, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            MediaProgress(if (resume != null) resume.progress else card.progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
            if (home && picked && !focused) Box(Modifier.matchParentSize()
                .border(1.5.dp, colors.accent.copy(alpha = .8f), MediaLayout.shape))
        }
        Spacer(Modifier.height(if (library) 9.dp else 8.dp))
        if (!wide) Text(card.title, style = tvTextStyle(if (library) 16 else 15, 22, FontWeight.Medium),
            color = if (focused || home && picked) colors.accent else colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (wide || library) Text(status, style = MediaType.secondary, color = if (focused) colors.text else colors.secondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
