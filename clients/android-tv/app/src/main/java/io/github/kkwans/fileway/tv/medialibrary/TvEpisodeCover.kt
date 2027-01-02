package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import io.github.kkwans.fileway.tv.TvRibbonColors
import io.github.kkwans.fileway.tv.tvTextStyle

/** Combined files have a coverage label, not a duration for each episode. */
internal fun tvEpisodeExtent(coverage: String?, seconds: Double?): String? =
    coverage?.trim()?.takeIf(String::isNotEmpty) ?: seconds?.takeIf { it.isFinite() && it >= 1 }?.let {
        if (it < 60) "${it.toInt()} 秒" else "${(it / 60).toInt()} 分钟"
    }

internal fun TvMediaEpisode.displayTitle(): String {
    val name = title.trim()
    if (name.replace(" ", "") == numberLabel.replace(" ", "") || name == number?.toString()) return numberLabel
    return tvMediaEpisodeTitle(numberLabel, name)
}

internal fun TvMediaEpisode.statusLabel(current: Boolean = false): String? = when {
    current -> "正在播放"
    !availabilityLabel.isNullOrBlank() -> availabilityLabel
    !canPlay -> "不可播放"
    else -> progressLabel()?.let { "已看 $it" }
}

private val EpisodeShade = Brush.verticalGradient(.42f to Color.Transparent, 1f to Color(0xEC030A0C))
private val EpisodeFallback = Brush.linearGradient(listOf(Color(0xFF254142), Color(0xFF14262A)))
private val EpisodeBadgeShape = RoundedCornerShape(7.dp)

/** The caller owns the title, focus, action and progress bar. Keep the image geometry unchanged
 * from the first frame. A missing still can only use the same work's authorized backdrop. */
@Composable
internal fun TvEpisodeCover(
    episode: TvMediaEpisode, loader: ImageLoader, modifier: Modifier,
    badge: String? = null, showNumber: Boolean = false, showExtent: Boolean = false,
    workBackdrop: TvMediaArtwork? = null,
) {
    val still = episode.still?.request
    val fallback = workBackdrop?.request?.takeUnless { it == still }
    var failed by remember(still, fallback) { mutableStateOf(false) }
    val request = if (failed) fallback else still ?: fallback
    var unavailable by remember(request) { mutableStateOf(false) }
    val missing = request == null || unavailable
    val extent = episode.extentLabel.takeIf { showExtent }
    Box(modifier.clearAndSetSemantics { }.background(EpisodeFallback)) {
        if (request != null && !unavailable) key(request) {
            // AsyncImage constrains the existing authorized request to this 16:9 cell.
            AsyncImage(request, contentDescription = null, imageLoader = loader,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = {
                    if (request == still && fallback != null) failed = true else unavailable = true
                })
        }
        if (missing) {
            Text(episode.numberLabel, Modifier.align(Alignment.Center).padding(horizontal = 8.dp),
                style = tvTextStyle(if (showExtent) 22 else 18, 28, FontWeight.Medium), color = TvRibbonColors.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (showNumber && !missing || extent != null) {
            Row(Modifier.matchParentSize().background(EpisodeShade).padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showNumber && !missing) Text(episode.numberLabel, style = tvTextStyle(16, 22, FontWeight.Medium),
                    color = TvRibbonColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (extent != null) Box(Modifier.weight(1f), contentAlignment = Alignment.BottomEnd) {
                    Text(extent, style = MediaType.secondary, color = TvRibbonColors.text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (badge != null) Text(badge,
            Modifier.padding(7.dp).background(Color(0xE00A1719), EpisodeBadgeShape).padding(horizontal = 7.dp, vertical = 2.dp),
            style = MediaType.badge, color = if (episode.canPlay) LocalMediaColors.current.accent else TvRibbonColors.text,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
