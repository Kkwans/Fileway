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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.medialibrary.TvMediaRating
import io.github.kkwans.fileway.tv.medialibrary.tvRating
import io.github.kkwans.fileway.tv.medialibrary.tvCountryLabel
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.data.MediaCredit
import io.github.kkwans.nasfilebrowser.player.PlayerState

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
        // Keep a director and lead cast visible even when credits are grouped by occupation.
        val director = people.firstOrNull { it.kind == "director" }
        val featured = (listOfNotNull(director) + people.filter { it.kind == "actor" } + people)
            .distinctBy { it.personId.ifBlank { it.id }.ifBlank { it.name } }.take(6)
        PauseInfo(chapter, rating, metadata, overview?.trim()?.takeIf(String::isNotBlank), featured)
    }
}

@Composable
private fun PauseMetadata(info: PauseInfo) {
    if (!info.hasScoreLine) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        info.rating?.let { rating ->
            val gold = TvRibbonColors.dark.score
            // Align the star's optical centre to the rating's cap height, not the line box.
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
private val creditLeading = 48.dp // portrait plus label gap

/** Share spare width between longer labels. A short or incomplete row stays left-packed. */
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
private fun PauseCredits(model: TvModel, catalog: TvPlayerCatalog, people: List<MediaCredit>,
    widths: List<Dp> = emptyList(), nameLines: List<Int> = emptyList()) {
    if (people.isEmpty()) return
    val sidebar = widths.isEmpty()
    val cardShape = RoundedCornerShape(12.dp)
    @Composable fun Credit(person: MediaCredit, modifier: Modifier, minNameLines: Int = 1) {
        val rowModifier = if (sidebar) modifier
        else modifier
            .clip(cardShape)
            .background(Color(0x52111F22))
            .border(.75.dp, Color.White.copy(alpha = .11f), cardShape)
            .padding(horizontal = 10.dp, vertical = 7.dp)
        Row(rowModifier, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (sidebar) 10.dp else creditLeading - 40.dp)) {
            val endpoint = person.portraitEndpoint
            if (!endpoint.isNullOrBlank()) {
                val request = remember(catalog, endpoint) { catalog.art.forEndpoint(endpoint).request }
                AsyncImage(request, contentDescription = null, imageLoader = model.imageLoader,
                    modifier = Modifier.size(40.dp).clip(CircleShape).background(TvPlayerDesign.raised),
                    error = painterResource(Art.drawable.fileway_ic_person), contentScale = ContentScale.Crop)
            } else {
                Box(Modifier.size(40.dp).clip(CircleShape).background(TvPlayerDesign.raised),
                    contentAlignment = Alignment.Center) {
                    Icon(painterResource(Art.drawable.fileway_ic_person), null, Modifier.size(22.dp),
                        tint = TvPlayerDesign.secondary)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(person.name, color = TvPlayerDesign.text,
                    style = tvTextStyle(16, 22, FontWeight.Medium), minLines = minNameLines,
                    maxLines = if (sidebar) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis)
                val role = tvCreditRole(person)
                if (role.isNotBlank()) Text(role, color = TvPlayerDesign.secondary,
                    style = tvTextStyle(14, 20), maxLines = if (sidebar) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (sidebar) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (person in people) Credit(person, Modifier.fillMaxWidth())
        }
    } else {
        val rows = remember(people, widths) { people.chunked(widths.size) }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(creditRowGap)) {
            rows.forEachIndexed { index, row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(creditGap)) {
                    row.forEachIndexed { column, person ->
                        Credit(person, Modifier.width(widths[column]), nameLines[index])
                    }
                }
            }
        }
    }
}

/** Measure against the actual device viewport and minimize dead space above the controls. */
@Composable
internal fun TvPlayerPauseSummary(
    model: TvModel,
    catalog: TvPlayerCatalog,
    mode: TvPauseInfoMode,
    bottomReserve: Dp,
) {
    if (mode == TvPauseInfoMode.ICON_ONLY) return
    val info = rememberPauseInfo(catalog)
    val layout = LocalTvLayout.current
    val density = LocalDensity.current
    val scale = density.fontScale
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val top = layout.playerVertical + if (maxHeight >= 480.dp) 58.dp else 50.dp
        val bottom = bottomReserve + 14.dp
        val available = (maxHeight - top - bottom).coerceAtLeast(0.dp)
        if (available < 30.dp * scale) return@BoxWithConstraints
        val full = mode == TvPauseInfoMode.FULL
        val width = minOf(660.dp * scale, maxWidth * .68f - layout.playerHorizontal).coerceAtLeast(1.dp)
        val chapterHeight = if (info.chapter != null) 28.dp * scale + 8.dp else 0.dp
        val metaHeight = if (info.hasScoreLine) 28.dp * scale + 12.dp else 0.dp
        val body = available - chapterHeight - metaHeight
        val lineHeight = 26.dp * scale
        val overviewStyle = tvTextStyle(17, 26)
        val measurer = rememberTextMeasurer()
        val widthPx = with(density) { width.roundToPx().coerceAtLeast(1) }
        val naturalLines = remember(info.overview, overviewStyle, widthPx, measurer) {
            info.overview?.let { text ->
                measurer.measure(text, style = overviewStyle, maxLines = 20,
                    constraints = Constraints(maxWidth = widthPx)).lineCount
            } ?: 0
        }
        val nameStyle = tvTextStyle(16, 22, FontWeight.Medium)
        val widths = remember(full, info.credits, width, density, measurer) {
            if (!full) emptyList() else with(density) {
                val pillPadding = 20.dp
                tvCreditWidths(width, scale, info.credits.map {
                    maxOf(measurer.measure(it.name, nameStyle, maxLines = 1).size.width,
                        measurer.measure(tvCreditRole(it), tvTextStyle(14, 20), maxLines = 1).size.width).toDp() + pillPadding
                })
            }
        }
        val rowNameLines = remember(info.credits, widths, density, measurer) {
            if (widths.isEmpty()) emptyList() else with(density) {
                info.credits.chunked(widths.size).take(2).map { row ->
                    row.mapIndexed { column, person ->
                        val pixels = widths[column].roundToPx() - 40.dp.roundToPx() - 8.dp.roundToPx() - 20.dp.roundToPx()
                        measurer.measure(person.name, nameStyle, maxLines = 2,
                            constraints = Constraints(maxWidth = pixels.coerceAtLeast(1))).lineCount
                    }.max()
                }
            }
        }
        // Reserve comfortable plot readability before adding credit rows; give unused space back to the plot.
        val rowHeights = rowNameLines.map { maxOf(40.dp, (22.dp * it + 20.dp) * scale) + 16.dp }
        val reservedPlotLines = if (naturalLines == 0) 0 else minOf(naturalLines, maxOf(3, ((body * .55f) / lineHeight).toInt()))
        val rows = if (full) tvCreditRows(body, lineHeight * reservedPlotLines, rowHeights) else 0
        var remaining = body
        repeat(rows) { index ->
            remaining -= rowHeights[index] + if (index == 0) creditTopGap else creditRowGap
        }
        val lines = (remaining / lineHeight).toInt().coerceIn(0, naturalLines)
        val visibleCredits = remember(info.credits, rows, widths) { info.credits.take(rows * widths.size) }
        Column(Modifier.padding(start = layout.playerHorizontal, top = top, bottom = bottom)
            .width(width).heightIn(min = minOf(available, 180.dp), max = available),
            verticalArrangement = if (visibleCredits.isNotEmpty()) Arrangement.SpaceBetween else Arrangement.Top) {
            Column(Modifier.fillMaxWidth()) {
                info.chapter?.let {
                    Text(it, style = tvTextStyle(19, 28, FontWeight.Medium), color = TvPlayerDesign.accent,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                }
                if (info.hasScoreLine && available - chapterHeight >= 26.dp * scale) {
                    Box(Modifier.clip(RoundedCornerShape(8.dp))
                        .background(Color(0x52111F22))
                        .border(.75.dp, Color.White.copy(alpha = .10f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)) {
                        PauseMetadata(info)
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (lines > 0 && info.overview != null) {
                    Text(info.overview, style = overviewStyle, color = TvPlayerDesign.text,
                        maxLines = lines, overflow = TextOverflow.Ellipsis)
                }
            }
            if (visibleCredits.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().padding(top = creditTopGap)) {
                    PauseCredits(model, catalog, visibleCredits, widths, rowNameLines)
                }
            }
        }
    }
}

/** Pause summary card for ordinary (non-catalog) files showing specs and local badge. */
@Composable
internal fun TvPlayerFilePauseSummary(
    file: ResourceRef,
    state: TvMediaState,
    player: PlayerState,
    mode: TvPauseInfoMode,
    bottomReserve: Dp,
) {
    if (mode == TvPauseInfoMode.ICON_ONLY) return
    val layout = LocalTvLayout.current
    val density = LocalDensity.current
    val scale = density.fontScale
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val top = layout.playerVertical + if (maxHeight >= 480.dp) 58.dp else 50.dp
        val bottom = bottomReserve + 14.dp
        val available = (maxHeight - top - bottom).coerceAtLeast(0.dp)
        if (available < 30.dp * scale) return@BoxWithConstraints
        val full = mode == TvPauseInfoMode.FULL
        val width = minOf(640.dp * scale, maxWidth * .68f - layout.playerHorizontal).coerceAtLeast(1.dp)
        val specs = remember(state.downloadSource, player.width, player.height, player.sourceVideoCodec, player.sourceDynamicRange, file.size, state.compatible) {
            buildList {
                if (state.downloadSource) add("本地离线")
                if (player.width > 0 && player.height > 0) add("${player.width}×${player.height}")
                tvCodecLabel(player.sourceVideoCodec)?.let { add(it) }
                if (state.compatible) add("SDR 兼容")
                else tvKnownSpec(player.sourceDynamicRange)?.let { add(it) }
                if (file.size > 0L) add(tvSize(file.size))
            }
        }
        val parentPath = file.path.substringBeforeLast('/').takeIf { full && it.isNotBlank() && !state.downloadSource }
        val pillShape = RoundedCornerShape(8.dp)
        Column(
            Modifier.padding(start = layout.playerHorizontal, top = top, bottom = bottom)
                .width(width).heightIn(max = available),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(file.name, style = tvTextStyle(21, 29, FontWeight.Medium), color = TvPlayerDesign.text,
                maxLines = if (full) 2 else 1, overflow = TextOverflow.Ellipsis)
            if (specs.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    specs.forEach { badge ->
                        val localBadge = badge == "本地离线"
                        Box(Modifier.clip(pillShape)
                            .background(if (localBadge) TvPlayerDesign.accent.copy(alpha = .18f) else Color(0x52111F22))
                            .border(.75.dp, if (localBadge) TvPlayerDesign.accent.copy(alpha = .55f) else Color.White.copy(alpha = .12f), pillShape)
                            .padding(horizontal = 10.dp, vertical = 4.dp)) {
                            Text(badge, style = tvTextStyle(13.5f, 19f, FontWeight.Medium),
                                color = if (localBadge) TvPlayerDesign.accent else TvPlayerDesign.text, maxLines = 1)
                        }
                    }
                }
            }
            if (parentPath != null) {
                Text(parentPath, style = tvTextStyle(14, 20), color = TvPlayerDesign.secondary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** One scroll owner for the entire article. Surrounding controls stay reachable on short and long titles. */
@Composable
internal fun TvPlayerStoryArticle(model: TvModel, catalog: TvPlayerCatalog, scroll: ScrollState, modifier: Modifier = Modifier) {
    val info = rememberPauseInfo(catalog)
    val scrollable by remember(scroll) { derivedStateOf { scroll.maxValue in 1 until Int.MAX_VALUE } }
    var focused by remember { mutableStateOf(false) }
    val step = with(LocalDensity.current) { 72.dp.toPx() * fontScale }
    Column(modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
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
                if (!scrollable || scroll.maxValue <= 0) return@onDrawWithContent
                val x = size.width - 2.dp.toPx()
                val thumb = (size.height * size.height / (size.height + scroll.maxValue))
                    .coerceIn(minOf(size.height, 22.dp.toPx()), size.height)
                val top = (size.height - thumb) * scroll.value / scroll.maxValue
                drawLine(TvPlayerDesign.divider, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                drawLine(if (focused) TvPlayerDesign.accent else TvPlayerDesign.muted,
                    Offset(x, top), Offset(x, top + thumb), if (focused) 3.dp.toPx() else 2.dp.toPx(), StrokeCap.Round)
            }
        }
        .padding(end = 10.dp).verticalScroll(scroll).padding(vertical = 8.dp),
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
