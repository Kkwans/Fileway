package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import io.github.kkwans.nasfilebrowser.data.MediaCredit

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
            Icon(painterResource(Art.drawable.fileway_ic_star), null, Modifier.size(17.dp), tint = gold)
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

@Composable
private fun PauseCredits(model: TvModel, catalog: TvPlayerCatalog, people: List<MediaCredit>, columns: Int = 1,
    sidebar: Boolean = false) {
    if (people.isEmpty()) return
    @Composable fun Credit(person: MediaCredit, modifier: Modifier) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    style = tvTextStyle(16, 22, FontWeight.Medium), maxLines = if (sidebar) Int.MAX_VALUE else 2,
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
        val rows = remember(people, columns) { people.chunked(columns) }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    row.forEach { Credit(it, Modifier.weight(1f)) }
                    if (row.size < columns) Spacer(Modifier.weight((columns - row.size).toFloat()))
                }
            }
        }
    }
}

/** Leave the lower band free for subtitles raised above the transport. The sheet owns the full text. */
@Composable
internal fun TvPlayerPauseSummary(
    model: TvModel,
    catalog: TvPlayerCatalog,
    mode: TvPauseInfoMode,
    controlsReserve: Dp? = null,
) {
    if (mode == TvPauseInfoMode.ICON_ONLY) return
    val info = rememberPauseInfo(catalog)
    val layout = LocalTvLayout.current
    val density = LocalDensity.current
    val scale = density.fontScale
    val top = layout.playerVertical + if (layout.height >= 480.dp) 66.dp else 56.dp
    val bottom = (controlsReserve ?: (layout.playerVertical + 102.dp)) + 14.dp + 48.dp * scale
    val available = layout.height - top - bottom
    if (available < 30.dp * scale) return
    val full = mode == TvPauseInfoMode.FULL
    val width = minOf(544.dp * scale, layout.width * .56f - layout.playerHorizontal).coerceAtLeast(1.dp)
    val chapterHeight = if (info.chapter != null) 28.dp * scale + 8.dp else 0.dp
    val metaHeight = if (info.hasScoreLine) 26.dp * scale + 12.dp else 0.dp
    val body = available - chapterHeight - metaHeight
    val cols = if (width >= (50.dp + 148.dp * scale) * 2 + 18.dp) 2 else 1
    val creditRowGap = 10.dp
    val creditTopGap = 14.dp
    val lineHeight = 26.dp * scale
    val overviewStyle = tvTextStyle(17, 26)
    val measurer = rememberTextMeasurer()
    val widthPx = with(density) { width.roundToPx().coerceAtLeast(1) }
    val naturalLines = remember(info.overview, overviewStyle, widthPx, measurer, full) {
        info.overview?.let { text ->
            measurer.measure(text, style = overviewStyle, maxLines = if (full) 6 else 3,
                constraints = Constraints(maxWidth = widthPx)).lineCount
        } ?: 0
    }
    // Reserve only complete rows. A two-line name costs a line of plot, never half a role.
    val rowHeights = remember(full, info.credits, width, density, measurer, cols) {
        if (!full) emptyList() else with(density) {
            val textWidth = ((width - 18.dp * (cols - 1)) / cols - 50.dp).toPx().toInt().coerceAtLeast(1)
            info.credits.chunked(cols).map { row ->
                val nameLines = row.maxOf {
                    measurer.measure(it.name, tvTextStyle(16, 22, FontWeight.Medium), maxLines = 2,
                        constraints = Constraints(maxWidth = textWidth)).lineCount
                }
                maxOf(40.dp, (22.dp * nameLines + 20.dp) * scale) + 1.dp
            }
        }
    }
    var remaining = body
    var rows = 0
    for (height in rowHeights) {
        val cost = height + if (rows == 0) creditTopGap else creditRowGap
        val keepLines = minOf(naturalLines, if (rows == 0) 2 else 4)
        if (remaining < cost + lineHeight * keepLines) break
        remaining -= cost
        rows++
    }
    val lines = (remaining / lineHeight).toInt().coerceIn(0, naturalLines)
    val visibleCredits = remember(info.credits, rows, cols) { info.credits.take(rows * cols) }
    Column(Modifier.padding(start = layout.playerHorizontal, top = top)
        .width(width).heightIn(max = available)) {
        info.chapter?.let {
            Text(it, style = tvTextStyle(19, 28, FontWeight.Medium), color = TvPlayerDesign.accent,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
        }
        if (info.hasScoreLine && available - chapterHeight >= 26.dp * scale) {
            PauseMetadata(info)
            Spacer(Modifier.height(12.dp))
        }
        if (lines > 0 && info.overview != null) {
            Text(info.overview, style = overviewStyle, color = TvPlayerDesign.text,
                maxLines = lines, overflow = TextOverflow.Ellipsis)
        }
        if (visibleCredits.isNotEmpty()) {
            Spacer(Modifier.height(creditTopGap))
            PauseCredits(model, catalog, visibleCredits, columns = cols)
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
            PauseCredits(model, catalog, info.credits, sidebar = true)
        }
    }
}
