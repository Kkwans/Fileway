package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.size.Precision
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal data class MediaArtworkBinding(val session: SessionContext, val repository: MediaLibraryRepository)
internal val LocalMediaArtworkBinding = staticCompositionLocalOf<MediaArtworkBinding?> { null }

internal object PhoneMediaType {
    val workTitle @Composable get() = phoneMediaTextStyle(28, 35, FontWeight.SemiBold, letterSpacing = (-0.3).sp)
    val heroTitle @Composable get() = phoneMediaTextStyle(24, 30, FontWeight.SemiBold, letterSpacing = (-0.3).sp)
    val pageTitle @Composable get() = phoneMediaTextStyle(20, 28, FontWeight.SemiBold)
    val sectionTitle @Composable get() = phoneMediaTextStyle(18, 25, FontWeight.SemiBold)
    val itemTitle @Composable get() = phoneMediaTextStyle(15, 22, FontWeight.Medium)
    val body @Composable get() = phoneMediaTextStyle(15, 23)
    val action @Composable get() = phoneMediaTextStyle(14, 20, FontWeight.Medium)
    val secondary @Composable get() = phoneMediaTextStyle(13, 19)
    val badge @Composable get() = phoneMediaTextStyle(12, 16, FontWeight.Medium, tabularNumerals = true)
    val rating @Composable get() = phoneMediaTextStyle(14, 18, FontWeight.SemiBold, tabularNumerals = true)
}

internal data class PhoneMediaGridSpec(val columns: Int, val pageInset: Dp)

internal fun phoneMediaGridSpec(width: Dp, fontScale: Float = 1f): PhoneMediaGridSpec {
    val pageInset = if (width >= 600.dp) PhoneMediaSpace.gutterTablet else PhoneMediaSpace.gutterPhone
    val columns = if (width < 600.dp) {
        if (width < 360.dp || fontScale > 1.2f) 2 else 3
    } else {
        val minimumPoster = (if (width >= 840.dp) 136.dp else 132.dp) * fontScale.coerceIn(1f, 1.65f)
        val maximumColumns = when {
            width >= 1040.dp -> 7
            width >= 840.dp -> 6
            else -> 4
        }
        ((width - pageInset * 2 + 12.dp) / (minimumPoster + 12.dp)).toInt().coerceIn(2, maximumColumns)
    }
    return PhoneMediaGridSpec(columns, pageInset)
}

internal enum class EditorialArtworkStyle { POSTER, LANDSCAPE, COLLAGE, AVATAR }

private data class EditorialTonePair(val top: Color, val bottom: Color, val glow: Color)

private val lightEditorialPalettes = listOf(
    EditorialTonePair(Color(0xFFDCE4F0), Color(0xFFC2CEDF), Color(0xFFFFFFFF)),
    EditorialTonePair(Color(0xFFE4E7EE), Color(0xFFCACFD9), Color(0xFFFFFFFF)),
    EditorialTonePair(Color(0xFFDEE2F0), Color(0xFFC3C8DF), Color(0xFFF6F7FC)),
    EditorialTonePair(Color(0xFFDCE7E3), Color(0xFFBFD2CB), Color(0xFFF6FBF9)),
    EditorialTonePair(Color(0xFFEAE3DA), Color(0xFFD4C9BA), Color(0xFFFCF9F5)),
    EditorialTonePair(Color(0xFFE6E0EC), Color(0xFFCDC3DA), Color(0xFFFAF7FC)),
)

private val darkEditorialPalettes = listOf(
    EditorialTonePair(Color(0xFF1A2538), Color(0xFF0E1420), Color(0xFF3A5278)),
    EditorialTonePair(Color(0xFF222734), Color(0xFF12151E), Color(0xFF424C63)),
    EditorialTonePair(Color(0xFF1F233A), Color(0xFF101324), Color(0xFF454E7A)),
    EditorialTonePair(Color(0xFF1A2827), Color(0xFF0E1616), Color(0xFF385754)),
    EditorialTonePair(Color(0xFF29231F), Color(0xFF151210), Color(0xFF5A4B40)),
    EditorialTonePair(Color(0xFF251E30), Color(0xFF130F1B), Color(0xFF51416B)),
)

@Composable
internal fun EditorialArtworkPlaceholder(
    title: String = "",
    subtitle: String = "",
    style: EditorialArtworkStyle = EditorialArtworkStyle.POSTER,
    shimmer: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val palettes = if (light) lightEditorialPalettes else darkEditorialPalettes
    val idx = (title.hashCode() and 0x7FFFFFFF) % palettes.size
    val tone = palettes[idx]
    val ink = if (light) Color(0xFF242B38) else Color.White.copy(alpha = 0.90f)
    val subInk = if (light) Color(0xFF535E72) else Color.White.copy(alpha = 0.60f)

    Box(
        modifier
            .background(Brush.linearGradient(listOf(tone.top, tone.bottom)))
            .background(
                Brush.radialGradient(
                    colors = listOf(tone.glow.copy(alpha = if (light) 0.42f else 0.16f), Color.Transparent),
                    center = Offset(180f, 120f),
                    radius = 420f,
                ),
            ),
    ) {
        if (shimmer) {
            val transition = rememberInfiniteTransition(label = "editorialShimmer")
            val progress by transition.animateFloat(
                initialValue = -0.5f,
                targetValue = 1.5f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1500, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "shimmerOffset",
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.linearGradient(
                        colorStops = arrayOf(
                            (progress - 0.35f).coerceIn(0f, 1f) to Color.Transparent,
                            progress.coerceIn(0f, 1f) to Color.White.copy(alpha = if (light) 0.24f else 0.08f),
                            (progress + 0.35f).coerceIn(0f, 1f) to Color.Transparent,
                        ),
                        start = Offset.Zero,
                        end = Offset(600f, 600f),
                    ),
                ),
            )
        }

        val ringSize = when (style) {
            EditorialArtworkStyle.COLLAGE -> 26.dp
            EditorialArtworkStyle.LANDSCAPE -> 38.dp
            EditorialArtworkStyle.AVATAR -> 46.dp
            EditorialArtworkStyle.POSTER -> 44.dp
        }
        val iconSize = when (style) {
            EditorialArtworkStyle.COLLAGE -> 12.dp
            EditorialArtworkStyle.LANDSCAPE -> 17.dp
            EditorialArtworkStyle.AVATAR -> 22.dp
            EditorialArtworkStyle.POSTER -> 20.dp
        }
        Box(
            Modifier
                .align(Alignment.Center)
                .size(ringSize)
                .background(ink.copy(alpha = if (light) 0.07f else 0.10f), CircleShape)
                .border(0.75.dp, ink.copy(alpha = if (light) 0.16f else 0.20f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            FilewayIcon(
                if (style == EditorialArtworkStyle.AVATAR) R.drawable.ic_person else R.drawable.ic_video,
                null,
                Modifier.size(iconSize),
                tint = ink.copy(alpha = 0.72f),
            )
        }
    }
}

/** Shares the project's editorial placeholder geometry and 260ms crossfade. Requests and
 * loader are supplied by the authorized image pipeline, never built from provider URLs here. */
@Composable internal fun MediaImage(artwork: MediaArtwork?, loader: ImageLoader, modifier: Modifier,
    description: String? = null, person: Boolean = false, framed: Boolean = true,
    scale: ContentScale = ContentScale.Crop, alignment: Alignment = Alignment.Center,
    maxDecodePx: Int = 960,
    placeholderTitle: String? = null,
    placeholderSubtitle: String? = null,
    placeholderStyle: EditorialArtworkStyle = if (person) EditorialArtworkStyle.AVATAR else EditorialArtworkStyle.POSTER,
    onLoadedChange: ((Boolean) -> Unit)? = null,
    fallback: (@Composable () -> Unit)? = null,
    onBitmapLoaded: ((android.graphics.Bitmap) -> Unit)? = null) {
    val binding = LocalMediaArtworkBinding.current
    val context = LocalContext.current
    val currentOnBitmap by rememberUpdatedState(onBitmapLoaded)
    val currentOnLoadedChange by rememberUpdatedState(onLoadedChange)
    val needSoftwareBitmap = onBitmapLoaded != null
    val resolvedEndpoint = remember(artwork?.catalog, artwork?.endpoint, binding) {
        val owner = binding ?: return@remember null
        artwork?.catalog?.let { owner.repository.artworkEndpoint(it) } ?: artwork?.endpoint
    }
    val baseDiskKey = remember(resolvedEndpoint, binding) {
        val owner = binding ?: return@remember null
        val endpoint = resolvedEndpoint ?: return@remember null
        "media-artwork|${owner.session.owner}|$endpoint"
    }
    val memoryKey = remember(baseDiskKey, needSoftwareBitmap) {
        baseDiskKey?.let { if (needSoftwareBitmap) "$it|sw" else it }
    }
    val memoryCachedRequest = remember(memoryKey, loader, needSoftwareBitmap, artwork?.request, maxDecodePx) {
        if (artwork?.request != null || memoryKey == null) return@remember null
        if (loader.memoryCache?.get(MemoryCache.Key(memoryKey)) != null) {
            ImageRequest.Builder(context).data(memoryKey)
                .memoryCacheKey(memoryKey)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .size(maxDecodePx, maxDecodePx)
                .precision(Precision.INEXACT)
                .crossfade(false)
                .apply { if (needSoftwareBitmap) allowHardware(false) }
                .build()
        } else null
    }
    var leasedRequest by remember(baseDiskKey, memoryKey, binding, needSoftwareBitmap, maxDecodePx) { mutableStateOf<ImageRequest?>(null) }
    var leaseFailed by remember(baseDiskKey, binding) { mutableStateOf(false) }
    LaunchedEffect(baseDiskKey, memoryKey, resolvedEndpoint, binding, needSoftwareBitmap, memoryCachedRequest, maxDecodePx) {
        if (artwork?.request != null || memoryCachedRequest != null) return@LaunchedEffect
        val owner = binding ?: return@LaunchedEffect
        val endpoint = resolvedEndpoint ?: return@LaunchedEffect
        val diskKey = baseDiskKey ?: return@LaunchedEffect
        val memKey = memoryKey ?: return@LaunchedEffect
        var lease: PreviewLease? = null
        var snapshot: DiskCache.Snapshot? = null
        try {
            snapshot = withContext(Dispatchers.IO) { runCatching { loader.diskCache?.openSnapshot(diskKey) }.getOrNull() }
            if (snapshot != null) {
                leasedRequest = ImageRequest.Builder(context).data(snapshot.data.toFile())
                    .memoryCacheKey(memKey)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .size(maxDecodePx, maxDecodePx)
                    .precision(Precision.INEXACT)
                    .crossfade(260)
                    .apply { if (needSoftwareBitmap) allowHardware(false) }
                    .build()
                awaitCancellation()
            }
            lease = owner.session.api.assetLease(endpoint)
            leasedRequest = ImageRequest.Builder(context).data(lease.url)
                .memoryCacheKey(memKey)
                .diskCacheKey(diskKey)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .size(maxDecodePx, maxDecodePx)
                .precision(Precision.INEXACT)
                .crossfade(260)
                .apply { if (needSoftwareBitmap) allowHardware(false) }
                .build()
            awaitCancellation()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { leaseFailed = true }
        finally {
            leasedRequest = null
            runCatching { snapshot?.close() }
            runCatching { lease?.release() }
        }
    }
    val rawRequest = artwork?.request ?: memoryCachedRequest ?: leasedRequest
    val request = remember(rawRequest, needSoftwareBitmap) {
        if (rawRequest != null && needSoftwareBitmap && artwork?.request != null) {
            rawRequest.newBuilder().allowHardware(false).build()
        } else rawRequest
    }
    var loaded by remember(request) { mutableStateOf(false) }
    var failed by remember(request) { mutableStateOf(false) }
    LaunchedEffect(loaded) { currentOnLoadedChange?.invoke(loaded) }
    val isLoading = !loaded && !failed && !leaseFailed && (request != null || (binding != null && resolvedEndpoint != null))
    val imageAlpha by animateFloatAsState(
        targetValue = if (loaded) 1f else 0f,
        animationSpec = tween(durationMillis = 260),
        label = "mediaImageCrossfade",
    )
    val colors = MaterialTheme.colorScheme
    val shape = if (framed) RoundedCornerShape(PhoneMediaRadius.poster) else RectangleShape
    Box(modifier.clip(shape).then(if (scale == ContentScale.Fit && !framed) Modifier else Modifier.background(colors.surfaceContainerLow)),
        contentAlignment = alignment) {
        if (!loaded) {
            if (fallback != null && !isLoading) {
                fallback()
            } else {
                EditorialArtworkPlaceholder(
                    title = placeholderTitle.orEmpty(),
                    subtitle = placeholderSubtitle.orEmpty(),
                    style = placeholderStyle,
                    shimmer = isLoading,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        request?.let {
            AsyncImage(model = request, imageLoader = loader, contentDescription = description,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = imageAlpha }, contentScale = scale, alignment = alignment,
                onSuccess = { state ->
                    loaded = true; failed = false
                    currentOnBitmap?.let { callback ->
                        (state.result.image as? BitmapImage)?.bitmap?.let(callback)
                    }
                }, onError = { loaded = false; failed = true })
        }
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
        if (actionLabel != null && onAction != null) TextButton(
            onClick = onAction,
            modifier = Modifier.heightIn(min = FilewayMediaSpace.Phone.touchTarget),
            contentPadding = PaddingValues(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        ) {
            Text(actionLabel, style = PhoneMediaType.secondary)
            Spacer(Modifier.width(2.dp))
            FilewayIcon(Art.drawable.fileway_ic_arrow_forward, null, Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable internal fun MediaProblemCard(problem: MediaProblem, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(),
            shape = RoundedCornerShape(PhoneMediaRadius.hero),
            color = colors.surfaceContainerLow,
            border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.55f)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier.size(44.dp).background(colors.errorContainer.copy(alpha = 0.45f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    FilewayIcon(R.drawable.media_ic_info, null, Modifier.size(22.dp), tint = colors.error)
                }
                Text(
                    problem.title,
                    style = PhoneMediaType.itemTitle.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Text(
                    problem.message,
                    style = PhoneMediaType.secondary,
                    color = colors.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                problem.recoveryLabel?.let { label ->
                    Spacer(Modifier.height(2.dp))
                    FilledTonalButton(
                        onClick = onRetry,
                        modifier = Modifier.heightIn(min = 42.dp),
                        shape = RoundedCornerShape(PhoneMediaRadius.card),
                    ) {
                        Text(label, style = PhoneMediaType.action)
                    }
                }
            }
        }
    }
}

@Composable internal fun MediaLoading(label: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(vertical = 36.dp)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = label
            },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            strokeWidth = 2.2.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.80f),
        )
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
    var artLoaded by remember(item.id, item.backdrop, item.poster) { mutableStateOf(false) }
    Box(modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape)) {
    if (item.backdrop != null) {
        MediaImage(
            item.backdrop,
            loader,
            Modifier.fillMaxSize(),
            maxDecodePx = 960,
            placeholderTitle = item.title,
            placeholderSubtitle = mediaPosterSubtitle(item),
            placeholderStyle = EditorialArtworkStyle.LANDSCAPE,
            onLoadedChange = { artLoaded = it },
        )
    } else if (item.poster != null) {
        EditorialArtworkPlaceholder(
            title = item.title,
            subtitle = mediaPosterSubtitle(item).orEmpty(),
            style = EditorialArtworkStyle.LANDSCAPE,
            modifier = Modifier.fillMaxSize(),
        )
        MediaImage(
            item.poster,
            loader,
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().aspectRatio(2f / 3f).padding(12.dp),
            maxDecodePx = 540,
            placeholderTitle = item.title,
            onLoadedChange = { artLoaded = it },
        )
    } else {
        EditorialArtworkPlaceholder(
            title = item.title,
            subtitle = mediaPosterSubtitle(item).orEmpty(),
            style = EditorialArtworkStyle.LANDSCAPE,
            modifier = Modifier.fillMaxSize(),
        )
    }
        if (artLoaded) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                Color.Transparent, Color.Transparent, Color.Black.copy(alpha = .84f)))))
        }
        item.primaryRating?.let { rating ->
            Surface(Modifier.align(Alignment.TopEnd).padding(10.dp),
                color = Color.Black.copy(alpha = .58f), shape = MaterialTheme.shapes.small) {
                Text(mediaPosterRatingLabel(rating), Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    color = Color.White, style = PhoneMediaType.badge, maxLines = 1)
            }
        }
        if (artLoaded) {
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 16.dp)) {
                Text(item.title, color = Color.White, style = PhoneMediaType.itemTitle,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                mediaPosterSubtitle(item)?.let { subtitle ->
                    Text(subtitle, color = Color.White.copy(alpha = .78f), style = PhoneMediaType.secondary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        MediaProgress(progress, Modifier.align(Alignment.BottomStart))
    }
}

@Composable internal fun MediaIconAction(icon: Int, label: String, onClick: () -> Unit, enabled: Boolean = true,
    tint: Color = LocalContentColor.current) {
    FilewayIconButton(onClick, Modifier.size(48.dp), enabled = enabled) { FilewayIcon(icon, label, tint = tint) }
}

@Composable internal fun MediaRingExitButton(
    onClick: () -> Unit,
    tint: Color,
    overDarkBackdrop: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val ringFill = when {
        overDarkBackdrop -> Color.Black.copy(alpha = 0.28f)
        isLight -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f)
        else -> Color.White.copy(alpha = 0.08f)
    }
    val ringBorder = when {
        overDarkBackdrop -> Color.White.copy(alpha = 0.28f)
        isLight -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
        else -> Color.White.copy(alpha = 0.18f)
    }
    Box(modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = ringFill,
            border = BorderStroke(0.75.dp, ringBorder),
            modifier = Modifier.size(34.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                FilewayIcon(R.drawable.media_ic_sign_out, "退出影视中心", Modifier.size(17.dp), tint = tint)
            }
        }
    }
}

internal fun mediaPosterSubtitle(item: MediaPoster): String? {
    val raw = item.subtitle.takeIf { it.isNotBlank() && it != item.title } ?: return null
    val badge = item.cornerBadge?.trim().orEmpty()
    if (badge.isBlank()) return raw
    val episodeCountFromBadge = Regex("^共(\\d+)集$").matchEntire(badge)?.groupValues?.getOrNull(1)
    val filtered = raw.split(" · ")
        .map { it.trim() }
        .filter { part ->
            if (part.isBlank() || part == badge) return@filter false
            if (episodeCountFromBadge != null && part == "收录${episodeCountFromBadge}集") return@filter false
            true
        }
    return filtered.joinToString(" · ").takeIf { it.isNotBlank() && it != item.title }
}

@Composable internal fun MediaPosterCard(item: MediaPoster, loader: ImageLoader, showRating: Boolean = true, onClick: () -> Unit) {
    val posterShape = RoundedCornerShape(PhoneMediaRadius.poster)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "posterPress",
    )
    var posterLoaded by remember(item.id, item.poster) { mutableStateOf(false) }
    Card(
        onClick = onClick,
        interactionSource = interaction,
        modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale },
        shape = posterShape,
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(posterShape)
                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f), posterShape),
        ) {
        MediaImage(
            item.poster,
            loader,
            Modifier.fillMaxSize(),
            framed = false,
            maxDecodePx = 540,
            placeholderTitle = item.title,
            placeholderSubtitle = item.subtitle,
            placeholderStyle = EditorialArtworkStyle.POSTER,
            onLoadedChange = { posterLoaded = it },
        )
            item.primaryRating?.takeIf { showRating }?.let { rating ->
                if (posterLoaded) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .fillMaxWidth()
                            .height(42.dp)
                            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.44f), Color.Transparent))),
                    )
                }
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 6.dp)
                        .semantics { contentDescription = listOfNotNull(rating.source, rating.metric, rating.value).joinToString(" ") },
                    shape = RoundedCornerShape(PhoneMediaRadius.chip),
                    color = Color.Black.copy(alpha = 0.56f),
                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.16f)),
                ) {
                    Text(
                        mediaPosterRatingLabel(rating),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        color = PhoneMediaInk.ratingAmber,
                        style = PhoneMediaType.badge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                }
            }
            item.cornerBadge?.takeIf(String::isNotBlank)?.let { badge ->
                if (posterLoaded) {
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                        0.70f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.62f))))
                    Text(
                        badge,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 7.dp, bottom = 6.dp),
                        color = Color.White.copy(alpha = 0.94f),
                        style = PhoneMediaType.badge.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                } else {
                    Surface(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 6.dp),
                        shape = RoundedCornerShape(PhoneMediaRadius.chip),
                        color = Color.Black.copy(alpha = 0.48f),
                    ) {
                        Text(
                            badge,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            color = Color.White.copy(alpha = 0.94f),
                            style = PhoneMediaType.badge.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Text(
            item.title,
            Modifier.padding(top = 6.dp).fillMaxWidth(),
            style = PhoneMediaType.action,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        mediaPosterSubtitle(item)?.let { subtitle ->
            Text(
                subtitle,
                Modifier.padding(top = 2.dp),
                style = PhoneMediaType.badge.copy(fontWeight = FontWeight.Normal),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        item.availability?.takeIf(String::isNotBlank)?.let {
            Text(it, style = PhoneMediaType.badge, color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// UnidentifiedPosterArt replaced by EditorialArtworkPlaceholder

@Composable internal fun MediaPosterListRow(item: MediaPoster, loader: ImageLoader, showRating: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, color = Color.Transparent, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            MediaImage(item.poster, loader, Modifier.width(82.dp).aspectRatio(2f / 3f),
                placeholderTitle = item.title, placeholderSubtitle = item.subtitle)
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

/** Low-priority silent prefetcher for uncached poster/backdrop artworks (concurrency <= 3). */
internal suspend fun prefetchMediaArtworks(
    context: android.content.Context,
    artworks: List<MediaArtwork?>,
    loader: ImageLoader,
    binding: MediaArtworkBinding,
    maxCount: Int = 12,
    maxDecodePx: Int = 540,
) {
    val targets = artworks.asSequence()
        .mapNotNull { art -> art?.catalog?.let { binding.repository.artworkEndpoint(it) } ?: art?.endpoint }
        .distinct()
        .take(maxCount)
        .toList()
    if (targets.isEmpty()) return
    val semaphore = Semaphore(3)
    withContext(Dispatchers.IO) {
        coroutineScope {
            targets.forEach { endpoint ->
                launch {
                    semaphore.withPermit {
                        val diskKey = "media-artwork|${binding.session.owner}|$endpoint"
                        if (loader.memoryCache?.get(MemoryCache.Key(diskKey)) != null) return@withPermit
                        val onDisk = runCatching { loader.diskCache?.openSnapshot(diskKey)?.use { true } == true }.getOrDefault(false)
                        if (onDisk) return@withPermit
                        var lease: PreviewLease? = null
                        try {
                            lease = binding.session.api.assetLease(endpoint)
                            val request = ImageRequest.Builder(context)
                                .data(lease.url)
                                .memoryCacheKey(diskKey)
                                .diskCacheKey(diskKey)
                                .memoryCachePolicy(CachePolicy.ENABLED)
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .size(maxDecodePx, maxDecodePx)
                                .precision(Precision.INEXACT)
                                .build()
                            loader.execute(request)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                        } finally {
                            runCatching { lease?.release() }
                        }
                    }
                }
            }
        }
    }
}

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
