package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.medialibrary.MediaArtwork
import io.github.kkwans.fileway.tv.medialibrary.TvCatalogArtworkRequests
import io.github.kkwans.fileway.tv.medialibrary.TvMediaArtwork
import io.github.kkwans.fileway.tv.medialibrary.TvMediaRating
import io.github.kkwans.fileway.tv.medialibrary.TvMediaRatingTag
import io.github.kkwans.fileway.tv.medialibrary.tvCountryLabel
import io.github.kkwans.fileway.tv.medialibrary.tvDetailTechTags
import io.github.kkwans.fileway.tv.medialibrary.tvRating
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.data.MediaCredit
import io.github.kkwans.nasfilebrowser.player.PlayerState

internal data class TvPauseDisplayData(
    val title: String,
    val chapter: String?,
    val poster: TvMediaArtwork?,
    val ratings: List<TvMediaRating>,
    val metadata: String,
    val techTags: List<String>,
    val offline: Boolean,
    val overview: String?,
    val credits: List<MediaCredit>,
)

private data class PauseInfo(
    val chapter: String?,
    val rating: TvMediaRating?,
    val metadata: String,
    val overview: String?,
    val credits: List<MediaCredit>,
) {
    val hasScoreLine get() = rating != null || metadata.isNotEmpty()
}

@Composable
private fun rememberPauseInfo(catalog: TvPlayerCatalog): PauseInfo {
    val detail = catalog.detail
    val chapter = catalog.chapter
    val overview = catalog.overview
    return remember(detail, chapter, overview) {
        val card = detail?.card
        val rating = tvRating(card?.primaryRating) ?: detail?.detail?.ratings?.items?.firstNotNullOfOrNull {
            val observation = it.rating
            observation.value?.let { score ->
                tvRating(observation.provider ?: observation.rawSource, observation.metric, score, observation.scale,
                    observation.count, observation.countPrecision)
            }
        }
        val metadata = listOfNotNull(card?.year?.toString(), card?.countries?.let { tvCountryLabel(it.take(1)) },
            detail?.detail?.fields?.get("genre")?.values?.take(2)?.joinToString(" · "))
            .filter(String::isNotBlank).joinToString(" · ")
        val people = detail?.detail?.credits?.items.orEmpty().filter { it.name.isNotBlank() }
        val director = people.firstOrNull { it.kind == "director" }
        val featured = (listOfNotNull(director) + people.filter { it.kind == "actor" } + people)
            .distinctBy { it.personId.ifBlank { it.id }.ifBlank { it.name } }.take(6)
        PauseInfo(chapter, rating, metadata, overview?.trim()?.takeIf(String::isNotBlank), featured)
    }
}

@Composable
private fun rememberPauseDisplayData(
    catalog: TvPlayerCatalog, state: TvMediaState?, player: PlayerState?,
): TvPauseDisplayData {
    val detail = catalog.detail
    val chapter = catalog.chapter
    val overview = catalog.overview
    val title = catalog.title.ifBlank { detail?.card?.title.orEmpty() }.ifBlank { catalog.variant.displayName }
    val width = player?.width ?: 0
    val height = player?.height ?: 0
    val codec = player?.sourceVideoCodec
    val range = player?.sourceDynamicRange
    val compatible = state?.compatible == true
    val offline = state?.downloadSource == true
    return remember(detail, chapter, overview, title, width, height, codec, range, compatible, offline) {
        val card = detail?.card
        val parsedRatings = buildList {
            tvRating(card?.primaryRating)?.let(::add)
            detail?.detail?.ratings?.items.orEmpty().forEach { entry ->
                val obs = entry.rating
                val score = obs.value ?: return@forEach
                tvRating(obs.provider ?: obs.rawSource, obs.metric, score, obs.scale, obs.count, obs.countPrecision)
                    ?.let(::add)
            }
        }.distinctBy { it.source }.take(3)
        val rawBadges = buildList {
            if (width > 0 && height > 0) add("${width}×${height}")
            tvCodecLabel(codec)?.let(::add)
            if (compatible) add("SDR") else tvKnownSpec(range)?.let(::add)
        }
        val techTags = tvDetailTechTags(rawBadges)
        val metadata = listOfNotNull(
            card?.year?.toString(),
            card?.countries?.let { tvCountryLabel(it.take(1)) },
            detail?.detail?.fields?.get("genre")?.values?.take(3)?.joinToString(" · "),
        ).filter(String::isNotBlank).joinToString(" · ")
        val people = detail?.detail?.credits?.items.orEmpty().filter { it.name.isNotBlank() }
        val director = people.firstOrNull { it.kind == "director" }
        val featured = (listOfNotNull(director) + people.filter { it.kind == "actor" } + people)
            .distinctBy { it.personId.ifBlank { it.id }.ifBlank { it.name } }.take(8)
        val poster = catalog.art.forArtwork(card?.artwork)
        TvPauseDisplayData(
            title = title,
            chapter = chapter,
            poster = poster,
            ratings = parsedRatings,
            metadata = metadata,
            techTags = techTags,
            offline = offline,
            overview = overview?.trim()?.takeIf(String::isNotBlank),
            credits = featured,
        )
    }
}

@Composable
private fun PauseMetadata(info: PauseInfo) {
    if (!info.hasScoreLine) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        info.rating?.let { rating ->
            val gold = TvRibbonColors.dark.score
            Icon(painterResource(Art.drawable.fileway_ic_star), null,
                Modifier.size(17.dp * LocalDensity.current.fontScale).alignBy { (it.measuredHeight * .83f).toInt() },
                tint = gold)
            Text(rating.valueLabel, Modifier.alignByBaseline(), color = gold,
                style = tvTextStyle(18, 24, FontWeight.Medium), maxLines = 1)
            Text(rating.source.label, Modifier.alignByBaseline(), color = TvPlayerDesign.text,
                style = tvTextStyle(14, 21), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (info.metadata.isNotEmpty()) {
            Text(info.metadata, Modifier.alignByBaseline().padding(start = if (info.rating == null) 0.dp else 8.dp),
                color = TvPlayerDesign.text, style = tvTextStyle(14, 21), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal fun tvCreditRole(person: MediaCredit): String {
    val role = person.role.trim().ifBlank { person.roles.filter(String::isNotBlank).joinToString(" · ") }
    return when (person.kind) {
        "director" -> "导演"
        "writer" -> "编剧"
        "actor" -> when {
            role.isBlank() -> "演员"
            role.startsWith("饰") -> role
            else -> "饰 $role"
        }
        else -> role
    }
}

private val creditGap = 16.dp
private val creditRowGap = 8.dp
private val creditTopGap = 12.dp
private val creditLeading = 48.dp

internal fun tvCreditWidths(width: Dp, scale: Float, labels: List<Dp>): List<Dp> {
    if (labels.isEmpty()) return emptyList()
    val minimum = creditLeading + 64.dp * scale
    val count = (minOf(3, labels.size) downTo 1).firstOrNull {
        minimum * it + creditGap * (it - 1) <= width
    } ?: 1
    val extra = List(count) { column ->
        val longest = labels.getOrElse(column + count) { 0.dp }.coerceAtLeast(labels[column])
        (longest + 2.dp).coerceIn(64.dp * scale, 148.dp * scale) - 64.dp * scale
    }
    val spare = (width - creditGap * (count - 1) - minimum * count).coerceAtLeast(0.dp)
    val fraction = minOf(1f, spare / extra.fold(1.dp) { total, item -> total + item })
    return extra.map { minOf(width, minimum + it * fraction) }
}

internal fun tvCreditRows(body: Dp, plotHeight: Dp, rowHeights: List<Dp>): Int {
    var remaining = body - plotHeight
    for ((index, height) in rowHeights.take(2).withIndex()) {
        remaining -= height + if (index == 0) creditTopGap else creditRowGap
        if (remaining < 0.dp) return index
    }
    return minOf(2, rowHeights.size)
}

@Composable
private fun PauseTechPill(label: String, accent: Boolean = false) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.clip(shape)
            .background(if (accent) TvPlayerDesign.accent.copy(alpha = .18f) else Color(0x80101D20))
            .border(.75.dp, if (accent) TvPlayerDesign.accent.copy(alpha = .55f) else Color.White.copy(alpha = .14f), shape)
            .padding(horizontal = 8.dp, vertical = 3.5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = tvTextStyle(12f, 16f, FontWeight.Medium),
            color = if (accent) TvPlayerDesign.accent else Color(0xFFDDE7E7), maxLines = 1)
    }
}

@Composable
private fun PauseCredits(model: TvModel, catalog: TvPlayerCatalog, people: List<MediaCredit>) {
    if (people.isEmpty()) return
    val circleAvatar = LocalTvDisplay.current.castAvatarCircle
    val avatarShape = if (circleAvatar) CircleShape else RoundedCornerShape(7.dp)
    val avatarW = 36.dp
    val avatarH = if (circleAvatar) 36.dp else 48.dp
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (person in people) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val endpoint = person.portraitEndpoint
                if (!endpoint.isNullOrBlank()) {
                    val request = remember(catalog, endpoint) { catalog.art.forEndpoint(endpoint).request }
                    AsyncImage(request, contentDescription = null, imageLoader = model.imageLoader,
                        modifier = Modifier.size(avatarW, avatarH).clip(avatarShape).background(TvPlayerDesign.raised),
                        error = painterResource(Art.drawable.fileway_ic_person), contentScale = ContentScale.Crop,
                        alignment = BiasAlignment(0f, -0.45f))
                } else {
                    Box(Modifier.size(avatarW, avatarH).clip(avatarShape).background(TvPlayerDesign.raised),
                        contentAlignment = Alignment.Center) {
                        Icon(painterResource(Art.drawable.fileway_ic_person), null, Modifier.size(20.dp),
                            tint = TvPlayerDesign.secondary)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(person.name, color = TvPlayerDesign.text,
                        style = tvTextStyle(15.5f, 21f, FontWeight.Medium), overflow = TextOverflow.Ellipsis)
                    val role = tvCreditRole(person)
                    if (role.isNotBlank()) Text(role, color = TvPlayerDesign.secondary,
                        style = tvTextStyle(13.5f, 19f), overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * Redesigned dual pause overlays:
 * - FULL: asymmetric editorial cinema showcase anchored CenterStart (zero dead middle void, frameless cast strip).
 * - COMPACT: floating unobstructed lower-third anchor keeping upper/center 70%+ of the paused frame completely clear.
 */
@Composable
internal fun TvPlayerPauseOverlay(
    data: TvPauseDisplayData,
    mode: TvPauseInfoMode,
    bottomReserve: Dp,
    imageLoader: ImageLoader,
    creditArtwork: (MediaCredit) -> TvMediaArtwork?,
) {
    if (mode == TvPauseInfoMode.ICON_ONLY) return
    val layout = LocalTvLayout.current
    val density = LocalDensity.current
    val scale = density.fontScale.coerceAtLeast(1f)

    if (mode == TvPauseInfoMode.COMPACT) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val largeScreen = maxWidth >= 1100.dp && maxHeight >= 620.dp
            val maxBlockWidth = ((maxWidth - layout.playerHorizontal * 2) * if (largeScreen) .70f else .76f).coerceAtLeast(320.dp)
            val overviewLines = if (maxHeight >= 660.dp) 3 else 2
            val minPosterH = if (largeScreen) 104.dp else 88.dp
            val maxPosterH = if (largeScreen) 156.dp else 132.dp
            val hasPoster = data.poster != null
            CompactPauseAlignedRow(
                hasPoster = hasPoster,
                gap = if (largeScreen) 16.dp else 14.dp,
                minPosterH = minPosterH,
                maxPosterH = maxPosterH,
                modifier = Modifier.align(Alignment.BottomStart)
                    .padding(start = layout.playerHorizontal, bottom = bottomReserve + if (largeScreen) 18.dp else 14.dp)
                    .widthIn(max = maxBlockWidth),
            ) {
                // Emit text column first, optional poster second (2-pass measure avoids IntrinsicSize + SubcomposeLayout crash).
                Column(verticalArrangement = Arrangement.spacedBy(if (largeScreen) 6.dp else 5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(data.title, Modifier.weight(1f, fill = false),
                            style = if (largeScreen) tvTextStyle(26, 33, FontWeight.SemiBold) else tvTextStyle(22, 28, FontWeight.SemiBold),
                            color = TvPlayerDesign.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!data.chapter.isNullOrBlank()) {
                            Text(data.chapter, style = tvTextStyle(if (largeScreen) 15f else 13.5f, if (largeScreen) 20f else 18f, FontWeight.Medium),
                                color = TvPlayerDesign.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (data.ratings.isNotEmpty() || data.metadata.isNotBlank() || data.techTags.isNotEmpty() || data.offline) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            if (data.offline) PauseTechPill("本地离线", accent = true)
                            data.ratings.firstOrNull()?.let { TvMediaRatingTag(it, compact = true) }
                            if (data.metadata.isNotBlank()) {
                                Text(data.metadata, Modifier.weight(1f, fill = false),
                                    style = tvTextStyle(if (largeScreen) 14.5f else 13.5f, if (largeScreen) 20f else 18f), color = Color(0xDCE8EFEF),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            data.techTags.take(if (largeScreen) 3 else 2).forEach { PauseTechPill(it) }
                        }
                    }
                    if (!data.overview.isNullOrBlank()) {
                        Text(data.overview, style = tvTextStyle(if (largeScreen) 15.5f else 14.5f, if (largeScreen) 23f else 21f),
                            color = Color(0xD9EBF2F2), maxLines = overviewLines, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (data.poster != null) {
                    val posterShape = RoundedCornerShape(if (largeScreen) 9.dp else 8.dp)
                    Box(
                        Modifier.clip(posterShape)
                            .border(.75.dp, Color.White.copy(alpha = .20f), posterShape),
                    ) {
                        MediaArtwork(data.poster, imageLoader, Modifier.fillMaxSize(), decorative = true)
                    }
                }
            }
        }
        return
    }

    // FULL: Asymmetric editorial cinema showcase scaled dynamically for large TVs & projectors.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val largeScreen = maxWidth >= 1100.dp && maxHeight >= 620.dp
        val top = layout.playerVertical + if (largeScreen) 60.dp else if (maxHeight >= 480.dp) 52.dp else 44.dp
        val bottom = bottomReserve + if (largeScreen) 24.dp else 18.dp
        val available = (maxHeight - top - bottom).coerceAtLeast(0.dp)
        if (available < 40.dp * scale) return@BoxWithConstraints
        val contentWidth = ((maxWidth - layout.playerHorizontal * 2) * if (largeScreen) .74f else .78f).coerceAtLeast(320.dp)
        val hasCast = data.credits.isNotEmpty() && available >= 240.dp * scale
        val posterW = if (largeScreen) 92.dp else 70.dp
        val posterH = if (largeScreen) 138.dp else 105.dp
        val sectionGap = if (largeScreen) 18.dp else 12.dp
        val heroHeight = if (data.poster != null) posterH else if (largeScreen) 114.dp else 90.dp
        val portraitW = if (largeScreen) 46.dp else 38.dp
        val portraitH = if (largeScreen) 62.dp else 50.dp
        val castHeight = if (hasCast) (portraitH + 26.dp * scale) else 0.dp
        val ruleHeight = 1.dp
        val extraGaps = sectionGap * (if (hasCast) 3 else 1)
        val plotBudget = (available - heroHeight - castHeight - ruleHeight - extraGaps).coerceAtLeast(0.dp)
        val plotFontSp = if (largeScreen) 16.5f else 15f
        val plotLineSp = if (largeScreen) 26f else 23f
        val lineHeight = plotLineSp.dp * scale
        val plotLines = (plotBudget / lineHeight).toInt().coerceIn(0, if (largeScreen) 9 else 5)
        val castGap = if (largeScreen) 18.dp else 14.dp
        val minCreditWidth = (if (largeScreen) 168.dp else 152.dp) * scale
        val visibleCredits = if (hasCast) {
            val maxItems = ((contentWidth + castGap) / (minCreditWidth + castGap)).toInt().coerceIn(2, 6)
            data.credits.take(maxItems)
        } else emptyList()
        val measurer = rememberTextMeasurer()
        val plotStyle = tvTextStyle(plotFontSp, plotLineSp)
        val plotCount = remember(data.overview, contentWidth, plotLines, plotStyle, density, measurer) {
            if (plotLines <= 0 || data.overview.isNullOrBlank()) 0
            else minOf(plotLines, measurer.measure(
                data.overview,
                style = plotStyle,
                maxLines = plotLines,
                constraints = Constraints(maxWidth = with(density) { contentWidth.roundToPx().coerceAtLeast(1) }),
            ).lineCount)
        }

        Box(Modifier.fillMaxSize().padding(start = layout.playerHorizontal, top = top, bottom = bottom)) {
            Column(
                Modifier.align(Alignment.CenterStart).width(contentWidth),
                verticalArrangement = Arrangement.spacedBy(sectionGap),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(if (largeScreen) 20.dp else 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (data.poster != null) {
                        val posterShape = RoundedCornerShape(if (largeScreen) 11.dp else 10.dp)
                        Box(
                            Modifier.size(posterW, posterH).clip(posterShape)
                                .border(.75.dp, Color.White.copy(alpha = .20f), posterShape),
                        ) {
                            MediaArtwork(data.poster, imageLoader, Modifier.fillMaxSize(), decorative = true)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (largeScreen) 8.dp else 6.dp)) {
                        if (!data.chapter.isNullOrBlank() || data.offline) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (!data.chapter.isNullOrBlank()) {
                                    Text(data.chapter, style = tvTextStyle(if (largeScreen) 15 else 14, if (largeScreen) 20 else 19, FontWeight.Medium),
                                        color = TvPlayerDesign.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (data.offline) PauseTechPill("本地已离线", accent = true)
                            }
                        }
                        Text(data.title,
                            style = if (largeScreen) tvTextStyle(34, 42, FontWeight.SemiBold) else tvTextStyle(28, 36, FontWeight.SemiBold),
                            color = TvPlayerDesign.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (data.metadata.isNotBlank()) {
                            Text(data.metadata, style = tvTextStyle(if (largeScreen) 15.5f else 14f, if (largeScreen) 22f else 20f),
                                color = Color(0xDCE8EFEF), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (data.ratings.isNotEmpty() || data.techTags.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                data.ratings.take(3).forEach { TvMediaRatingTag(it, compact = !largeScreen) }
                                data.techTags.take(if (largeScreen) 4 else 3).forEach { PauseTechPill(it) }
                            }
                        }
                    }
                }
                if (plotCount > 0 || visibleCredits.isNotEmpty()) {
                    Box(Modifier.fillMaxWidth(.90f).height(.75.dp).background(
                        Brush.horizontalGradient(listOf(Color.White.copy(alpha = .20f), Color.Transparent)),
                    ))
                }
                if (plotCount > 0 && !data.overview.isNullOrBlank()) {
                    Text(data.overview, style = plotStyle,
                        color = Color(0xEBEFF5F5), maxLines = plotCount, overflow = TextOverflow.Ellipsis)
                }
                if (visibleCredits.isNotEmpty()) {
                    val circleAvatar = LocalTvDisplay.current.castAvatarCircle
                    val castShape = if (circleAvatar) CircleShape else RoundedCornerShape(8.dp)
                    val castH = if (circleAvatar) portraitW else portraitH
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (largeScreen) 10.dp else 8.dp)) {
                        Text("演职人员", style = tvTextStyle(if (largeScreen) 13.5f else 12.5f, if (largeScreen) 18f else 16f, FontWeight.Medium),
                            color = Color.White.copy(alpha = .58f))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(castGap)) {
                            visibleCredits.forEach { person ->
                                val artwork = remember(person) { creditArtwork(person) }
                                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(if (largeScreen) 10.dp else 8.dp)) {
                                    Box(
                                        Modifier.size(portraitW, castH).clip(castShape)
                                            .background(Color(0x66162428)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (artwork != null) {
                                            MediaArtwork(artwork, imageLoader, Modifier.fillMaxSize(),
                                                fallbackIcon = Art.drawable.fileway_ic_person,
                                                imageAlignment = BiasAlignment(0f, -0.45f))
                                        } else {
                                            Icon(painterResource(Art.drawable.fileway_ic_person), null,
                                                Modifier.size(if (largeScreen) 22.dp else 18.dp), tint = TvPlayerDesign.secondary)
                                        }
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(person.name, style = tvTextStyle(if (largeScreen) 14.5f else 13.5f, if (largeScreen) 20f else 18f, FontWeight.Medium),
                                            color = TvPlayerDesign.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val role = tvCreditRole(person)
                                        if (role.isNotBlank()) Text(role, style = tvTextStyle(if (largeScreen) 12.5f else 11.5f, if (largeScreen) 17f else 15.5f),
                                            color = TvPlayerDesign.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactPauseAlignedRow(
    hasPoster: Boolean,
    gap: Dp,
    minPosterH: Dp,
    maxPosterH: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val minH = minPosterH.roundToPx()
        val maxH = maxPosterH.roundToPx()
        if (!hasPoster || measurables.size < 2) {
            val text = measurables[0].measure(constraints.copy(minWidth = 0, minHeight = 0))
            layout(text.width, text.height) { text.placeRelative(0, 0) }
        } else {
            val estPosterW = (maxH * 2f / 3f).roundToInt()
            val textMaxW = (constraints.maxWidth - estPosterW - gapPx).coerceAtLeast(120)
            val text = measurables[0].measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = textMaxW))
            val posterH = text.height.coerceIn(minH, maxH)
            val posterW = (posterH * 2f / 3f).roundToInt()
            val poster = measurables[1].measure(Constraints.fixed(posterW, posterH))
            val totalH = maxOf(posterH, text.height)
            val totalW = (posterW + gapPx + text.width).coerceAtMost(constraints.maxWidth)
            layout(totalW, totalH) {
                poster.placeRelative(0, (totalH - posterH) / 2)
                text.placeRelative(posterW + gapPx, (totalH - text.height) / 2)
            }
        }
    }
}

@Composable
internal fun TvPlayerPauseSummary(
    model: TvModel,
    catalog: TvPlayerCatalog,
    mode: TvPauseInfoMode,
    bottomReserve: Dp,
    state: TvMediaState? = null,
    player: PlayerState? = null,
) {
    if (mode == TvPauseInfoMode.ICON_ONLY) return
    val data = rememberPauseDisplayData(catalog, state, player)
    TvPlayerPauseOverlay(
        data = data,
        mode = mode,
        bottomReserve = bottomReserve,
        imageLoader = model.imageLoader,
        creditArtwork = { person -> person.portraitEndpoint?.takeIf(String::isNotBlank)?.let { catalog.art.forEndpoint(it) } },
    )
}

@Composable
internal fun TvPlayerUGreenPauseSummary(
    model: TvModel,
    meta: TvUGreenPlaybackMeta,
    state: TvMediaState,
    player: PlayerState,
    mode: TvPauseInfoMode,
    bottomReserve: Dp,
) {
    if (mode == TvPauseInfoMode.ICON_ONLY) return
    val owner = model.context ?: return
    val context = androidx.compose.ui.platform.LocalContext.current
    val art = remember(owner, meta.repo, context) {
        TvCatalogArtworkRequests(owner, meta.repo, context)
    }
    val video = meta.video
    val activeFile = meta.activeFile
    val data = remember(meta, player.width, player.height, player.sourceVideoCodec, player.sourceDynamicRange, state.compatible) {
        val poster = (video.poster ?: video.backdrop)?.let { art.forEndpoint(it.url) }
        val ratings = if (video.score > 0.0 && video.score.isFinite()) {
            val scoreLabel = if (video.score % 1.0 == 0.0) String.format(java.util.Locale.US, "%.0f", video.score)
            else String.format(java.util.Locale.US, "%.1f", video.score)
            listOf(TvMediaRating(io.github.kkwans.fileway.tv.medialibrary.TvMediaRatingSource.UGREEN, scoreLabel))
        } else emptyList()
        val metadata = listOfNotNull(
            video.year.takeIf { it > 0 }?.toString(),
            if (video.type == 2) "剧集" else "电影",
            (activeFile.durationMs / 60_000L).takeIf { it > 0L }?.let { "$it 分钟" },
        ).joinToString(" · ")
        val rawBadges = buildList {
            if (player.width > 0 && player.height > 0) add("${player.width}×${player.height}")
            else io.github.kkwans.nasfilebrowser.data.ugreenClarityLabel(activeFile.clarity).takeIf(String::isNotBlank)?.let(::add)
            tvCodecLabel(player.sourceVideoCodec)?.let(::add)
            if (state.compatible) add("SDR") else tvKnownSpec(player.sourceDynamicRange)?.let(::add)
        }
        val techTags = tvDetailTechTags(rawBadges)
        val chapter = if (video.type == 2 && activeFile.episode > 0) {
            val epName = activeFile.episodeName.trim().takeIf(String::isNotBlank)
            if (epName != null) "第 ${activeFile.episode} 集 · $epName" else "第 ${activeFile.episode} 集"
        } else null
        val credits = meta.detail.actors.take(8).mapIndexed { index, actor ->
            val dept = actor.department.trim()
            val kind = when {
                dept.contains("Direct", ignoreCase = true) || dept.contains("导演") -> "director"
                dept.contains("Writ", ignoreCase = true) || dept.contains("编剧") -> "writer"
                dept.contains("Act", ignoreCase = true) || dept.contains("演") -> "actor"
                else -> "actor"
            }
            MediaCredit(
                id = if (actor.id > 0L) actor.id.toString() else "ug:$index",
                personId = if (actor.id > 0L) actor.id.toString() else "ug:$index",
                kind = kind,
                name = actor.name,
                role = actor.role.trim().removePrefix("饰").trim(),
                roles = emptyList(),
                portraitEndpoint = actor.avatar?.url,
                position = index.toLong(),
            )
        }
        TvPauseDisplayData(
            title = video.name,
            chapter = chapter,
            poster = poster,
            ratings = ratings,
            metadata = metadata,
            techTags = techTags,
            offline = false,
            overview = video.introduction.trim().takeIf(String::isNotBlank),
            credits = credits,
        )
    }
    TvPlayerPauseOverlay(
        data = data,
        mode = mode,
        bottomReserve = bottomReserve,
        imageLoader = model.imageLoader,
        creditArtwork = { person -> person.portraitEndpoint?.takeIf(String::isNotBlank)?.let { art.forEndpoint(it) } },
    )
}

/** Pause summary for plain (non-catalog) files matching the dual FULL / COMPACT philosophy. */
@Composable
internal fun TvPlayerFilePauseSummary(
    model: TvModel,
    file: ResourceRef,
    state: TvMediaState,
    player: PlayerState,
    mode: TvPauseInfoMode,
    bottomReserve: Dp,
) {
    if (mode == TvPauseInfoMode.ICON_ONLY) return
    val layout = LocalTvLayout.current
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val specs = remember(state.downloadSource, player.width, player.height, player.sourceVideoCodec, player.sourceDynamicRange, file.size, state.compatible) {
        val raw = buildList {
            if (player.width > 0 && player.height > 0) add("${player.width}×${player.height}")
            tvCodecLabel(player.sourceVideoCodec)?.let(::add)
            if (state.compatible) add("SDR")
            else tvKnownSpec(player.sourceDynamicRange)?.let(::add)
        }
        tvDetailTechTags(raw) + listOfNotNull(tvSize(file.size).takeIf { file.size > 0L })
    }
    val parentPath = file.path.substringBeforeLast('/').takeIf { it.isNotBlank() && !state.downloadSource }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val largeScreen = maxWidth >= 1100.dp && maxHeight >= 620.dp
        val width = ((maxWidth - layout.playerHorizontal * 2) * if (largeScreen) .74f else .78f).coerceAtLeast(320.dp)
        if (mode == TvPauseInfoMode.COMPACT) {
            Column(
                Modifier.align(Alignment.BottomStart)
                    .padding(start = layout.playerHorizontal, bottom = bottomReserve + 14.dp)
                    .widthIn(max = width),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text(file.name, style = tvTextStyle(21, 28, FontWeight.SemiBold),
                    color = TvPlayerDesign.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (specs.isNotEmpty() || state.downloadSource) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (state.downloadSource) PauseTechPill("本地离线", accent = true)
                        specs.forEach { PauseTechPill(it) }
                    }
                }
            }
        } else {
            val top = layout.playerVertical + if (maxHeight >= 480.dp) 52.dp else 44.dp
            val bottom = bottomReserve + 18.dp
            Box(Modifier.fillMaxSize().padding(start = layout.playerHorizontal, top = top, bottom = bottom)) {
                Row(
                    Modifier.align(Alignment.CenterStart).widthIn(max = width),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val thumbShape = RoundedCornerShape(10.dp)
                    Box(
                        Modifier.size(156.dp, 88.dp).clip(thumbShape)
                            .border(.75.dp, Color.White.copy(alpha = .16f), thumbShape),
                    ) {
                        TvThumbnail(model, file, Modifier.fillMaxSize(), shape = thumbShape, contentScale = ContentScale.Crop)
                    }
                    Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(file.name, style = tvTextStyle(22, 30, FontWeight.SemiBold),
                            color = TvPlayerDesign.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (specs.isNotEmpty() || state.downloadSource) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                if (state.downloadSource) PauseTechPill("本地离线", accent = true)
                                specs.forEach { PauseTechPill(it) }
                            }
                        }
                        if (parentPath != null) {
                            Text(parentPath, style = tvTextStyle(13.5f, 19f), color = TvPlayerDesign.secondary,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** One scroll owner for the entire article. Surrounding controls stay reachable on short and long titles. */
@Composable
internal fun TvPlayerStoryArticle(model: TvModel, catalog: TvPlayerCatalog, scroll: ScrollState, modifier: Modifier = Modifier) {
    val info = rememberPauseInfo(catalog)
    val scrollable by remember(scroll) { derivedStateOf { scroll.maxValue in 1 until Int.MAX_VALUE } }
    val step = with(LocalDensity.current) { 72.dp.toPx() * fontScale }
    Column(modifier.fillMaxWidth()
        .tvRemoteKeys { event ->
            if (!scrollable) return@tvRemoteKeys false
            when (event.nativeKeyEvent.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> scroll.dispatchRawDelta(-step) != 0f
                KeyEvent.KEYCODE_DPAD_DOWN -> scroll.dispatchRawDelta(step) != 0f
                else -> false
            }
        }
        .focusable(enabled = scrollable)
        .drawWithCache {
            val fade = minOf(18.dp.toPx(), size.height / 4)
            val shade = Brush.verticalGradient(listOf(Color.Transparent, PanelSurface),
                startY = size.height - fade, endY = size.height)
            onDrawWithContent {
                drawContent()
                if (scroll.canScrollForward && fade > 0f) {
                    drawRect(shade, topLeft = Offset(0f, size.height - fade), size = Size(size.width, fade))
                }
            }
        }
        .verticalScroll(scroll).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(catalog.title.ifBlank { catalog.variant.displayName },
            style = tvTextStyle(21, 29, FontWeight.Medium), color = TvPlayerDesign.text)
        info.chapter?.let { Text(it, style = tvTextStyle(16, 23, FontWeight.Medium), color = TvPlayerDesign.accent) }
        PauseMetadata(info)
        info.overview?.let { Text(it, style = tvTextStyle(16, 25), color = TvPlayerDesign.text) }
        if (info.credits.isNotEmpty()) {
            Text("演职人员", Modifier.padding(top = 6.dp), color = TvPlayerDesign.accent,
                style = tvTextStyle(16, 23, FontWeight.Medium))
            PauseCredits(model, catalog, info.credits)
        }
    }
}
