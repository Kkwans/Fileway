package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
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
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

internal val LocalTvSynopsis = compositionLocalOf<(suspend (String) -> String?)?> { null }

/** Only the settled, visible hero requests a plot. Changing focus cancels the request. */
@Composable
private fun plotFor(card: TvMediaCard): String? {
    val lookup = LocalTvSynopsis.current
    val interactive = LocalTvInteractive.current
    var value by remember(card.id, card.overview) { mutableStateOf(card.overview) }
    val latest by rememberUpdatedState(lookup)
    LaunchedEffect(card.id, card.overview, interactive, lookup != null) {
        if (!interactive || !value.isNullOrBlank() || lookup == null) return@LaunchedEffect
        delay(380)
        try {
            val plot = latest?.invoke(card.id)
            ensureActive()
            value = plot
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The title and card actions remain usable without supplementary metadata.
        }
    }
    return value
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
    val shade = if (library) Brush.verticalGradient(0f to Color(0xC0041316), .21f to Color.Transparent,
        .35f to Color(0x85071012), .47f to Color(0xDE0B1415), .69f to Color(0xFF0B1415))
        else Brush.verticalGradient(0f to Color(0xF0050A0B), .17f to Color(0x33080E14),
            .36f to Color.Transparent, .63f to Color(0x87071012), .94f to Color(0xFF090F11))
    val side = if (library) Brush.horizontalGradient(0f to Color(0xED071114), .32f to Color(0xA6091316), .69f to Color.Transparent)
        else Brush.horizontalGradient(0f to Color(0xD0070C10), .64f to Color.Transparent)
    val bitmap = ImageBitmap(384, 216)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(384f, 216f)) {
        drawRect(side)
        drawRect(shade)
    }
    return bitmap
}
private val libraryShade by lazy { cinemaShade(true) }
private val homeShade by lazy { cinemaShade(false) }

@Composable
internal fun CinemaBackdrop(card: TvMediaCard, loader: ImageLoader, library: Boolean) {
    val layout = LocalTvLayout.current
    val motion = LocalTvMotion.current
    val fade = remember { Animatable(1f) }
    var displayed by remember { mutableStateOf(card.id) }
    LaunchedEffect(card.id, motion.fade) {
        val changed = displayed != card.id
        displayed = card.id
        if (motion.fade && changed) {
            fade.snapTo(.5f)
            fade.animateTo(1f, tween(motion.duration(if (library) 250 else 305), easing = TvRibbonEasing))
        } else fade.snapTo(1f)
    }
    val shade = if (library) libraryShade else homeShade
    val backing = if (card.backdrop != null) Modifier else Modifier.background(remember {
        Brush.linearGradient(listOf(Color(0xFF081114), Color(0xFF244247)))
    })
    Box(Modifier.fillMaxSize().then(backing)) {
        key(card.id) {
            if (card.backdrop != null) Box(Modifier.fillMaxWidth()
                .fillMaxHeight(if (library) .70f else .94f).clipToBounds()) {
                MediaArtwork(card.backdrop, loader, Modifier.fillMaxWidth()
                    .wrapContentHeight(Alignment.Top, unbounded = true).height(layout.height)
                    .offset(y = -layout.height * if (library) .176f else .061f),
                    decorative = true, imageAlpha = { fade.value })
            }
            else if (card.poster != null) MediaArtwork(card.poster, loader,
                Modifier.align(Alignment.TopEnd).padding(end = layout.horizontal, top = layout.vertical + 55.dp)
                    .width(layout.contentWidth * .2f).aspectRatio(2f / 3f).clip(MediaLayout.shape), decorative = true)
        }
        Box(Modifier.matchParentSize().drawBehind {
            drawImage(shade, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
        })
    }
}

@Composable
internal fun CinemaSummary(card: TvMediaCard, library: Boolean, compact: Boolean, wide: Boolean = false) {
    val colors = LocalMediaColors.current
    val enlarged = LocalTvDisplay.current.fontPercent >= 110 || LocalDensity.current.fontScale >= 1.1f
    val line = listOfNotNull(if (library) null else card.kindLabel, card.yearLabel,
        if (library) card.countryLabel else null, card.genreLabel,
        if (library) card.extentLabel else null).filter(String::isNotBlank).joinToString("   ·   ")
    val rating = card.primaryRating ?: card.ratings.firstOrNull()
    @Composable fun Metadata() {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (library && rating != null) {
                Icon(painterResource(Art.drawable.fileway_ic_star), null, Modifier.size(16.dp), tint = Color(0xFFFFDA94))
                Text("${rating.source.label} ${rating.valueLabel}", style = MediaType.itemTitle, color = Color(0xFFFFDA94))
            }
            Text(line, style = tvTextStyle(14, 21, FontWeight.Medium), color = Color(0xFFE2E9EA),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val plot = if (compact) null else plotFor(card)
    val supporting = plot?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
        ?: card.originalTitle?.takeUnless { it.equals(card.title, ignoreCase = true) }
        ?: if (library) null else listOfNotNull(card.countryLabel, card.extentLabel,
            rating?.let { it.source.label + " " + it.valueLabel }).joinToString(" · ").ifBlank { null }
    Column(Modifier.fillMaxWidth(if (library) .71f else .58f)) {
        if (!library && !compact) Metadata()
        val titleStyle = when {
            compact || enlarged -> tvTextStyle(30, 39, FontWeight.Medium)
            !library && card.title.length <= 10 -> tvTextStyle(44, 55, FontWeight.Medium)
            else -> MediaType.workTitle
        }
        Box(Modifier.height(if (compact) 48.dp else if (library) 60.dp else if (wide) 79.dp else 62.dp),
            contentAlignment = Alignment.CenterStart) {
            Text(card.title, style = titleStyle.copy(shadow = androidx.compose.ui.graphics.Shadow(
                Color(0x5401090D), androidx.compose.ui.geometry.Offset(0f, 2f), 12f)),
                color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (library) Metadata()
        if (!compact) {
            // Late plot responses must not move the title or the action row.
            Spacer(Modifier.height(7.dp))
            Box(Modifier.height(with(LocalDensity.current) { MediaType.body.lineHeight.toDp() })) {
                if (!supporting.isNullOrBlank()) Text(supporting, style = MediaType.body,
                    color = Color(0xFFD8E2E7), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun CinemaTile(card: TvMediaCard, loader: ImageLoader, width: Dp, resume: TvMediaContinueItem?,
    library: Boolean, picked: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = LocalMediaColors.current
    val wide = resume != null
    var focused by remember { mutableStateOf(false) }
    val status = when {
        resume?.removing == true -> "正在移出…"
        resume != null -> listOfNotNull(resume.episodeLabel, resume.remainingLabel, card.availabilityLabel).joinToString(" · ")
        card.availabilityLabel != null -> card.availabilityLabel
        card.progress?.isFinite() == true -> "已看 ${(card.progress.coerceIn(0f, 1f) * 100).toInt()}%"
        else -> listOfNotNull(card.yearLabel, card.kindLabel ?: card.genreLabel).joinToString(" · ")
    }
    Column(Modifier.width(width).alpha(if (library || picked || focused) 1f else .8f)) {
        MediaSurface(onClick, modifier.fillMaxWidth().aspectRatio(if (wide) 16f / 9f else 2f / 3f)
            .onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "${card.title} $status" },
            artworkStyle = if (library) MediaArtworkStyle.Library else MediaArtworkStyle.Home,
            usePosterFrame = library) {
            MediaArtwork(if (wide) card.backdrop ?: card.poster else card.poster ?: card.backdrop,
                loader, Modifier.fillMaxSize(), fallbackTitle = if (wide) null else card.title)
            if (wide) {
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    .48f to Color.Transparent, 1f to Color(0xDA050A10))))
                Text(card.title, Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 10.dp),
                    color = colors.text, style = tvTextStyle(16.5f, 23f, FontWeight.Medium), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            MediaProgress(resume?.progress ?: card.progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
        }
        Spacer(Modifier.height(if (library) 9.dp else 8.dp))
        if (!wide) Text(card.title, style = tvTextStyle(if (library) 16 else 14, 22, FontWeight.Medium),
            color = if (focused) colors.accent else colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (wide || library) Text(status, style = MediaType.secondary, color = if (focused) colors.text else colors.secondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
