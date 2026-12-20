package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.ui.medialibrary.LocalMediaArtworkBinding
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaImage
import io.github.kkwans.nasfilebrowser.ui.medialibrary.formatCreditRoleLabel

internal fun Map<String, MediaMetadataField>.tvWorkPlot(): String? =
    (get("plot") ?: get("overview"))?.takeUnless { it.explicitClear }?.values
        ?.map(String::trim)?.firstOrNull(String::isNotBlank)

internal fun tvWorkEpisodeLabel(season: MediaItemDetail, episode: MediaItemDetail, series: String): String? {
    fun MediaItemDetail.number(key: String) = fields[key]?.values?.firstOrNull()?.toLongOrNull()?.takeIf { it >= 0 }
    val seasonNumber = episode.number("season") ?: season.number("seasonnumber") ?: season.number("season")
    val episodeNumber = episode.number("episode")
    val seasonLabel = seasonNumber?.let { if (it == 0L) "特别篇" else "第 $it 季" } ?: season.item.title
    val numberLabel = episodeNumber?.let { "第 $it 集" }
    val title = episode.item.title.trim().takeUnless {
        it == series || (episodeNumber != null && (it.equals("Episode $episodeNumber", ignoreCase = true) ||
            it.replace(" ", "") == "第${episodeNumber}集"))
    }
    return listOfNotNull(seasonLabel, numberLabel, title).filter(String::isNotBlank)
        .distinct().joinToString(" · ").ifBlank { null }
}

internal fun tvWorkRatings(rows: List<MediaRating>, primary: MediaCatalogRating?): List<String> {
    val scores = linkedMapOf<String, String>()
    fun add(source: String, metric: MediaRatingMetric, value: Double?, scale: Double?) {
        if (value == null || !value.isFinite() || value <= 0 || (scale != null && value > scale)) return
        val provider = when (source.trim().lowercase()) {
            "douban", "豆瓣" -> "豆瓣"
            "imdb" -> "IMDb"
            "tmdb" -> "TMDB"
            "rottentomatoes", "rotten_tomatoes", "烂番茄" -> "烂番茄"
            "metacritic" -> "Metacritic"
            else -> return
        }
        val label = provider + when (metric) {
            MediaRatingMetric.CRITIC_APPROVAL -> "影评人好评率"
            MediaRatingMetric.AUDIENCE_APPROVAL -> "观众好评率"
            MediaRatingMetric.CRITIC_AVERAGE -> "影评人"
            else -> ""
        }
        val score = formatMediaRating(value, scale, metric)
        val unit = if (!score.endsWith("%") && scale != null && scale != 10.0) " / ${scale.toString().removeSuffix(".0")}" else ""
        scores.putIfAbsent(label, "$label $score$unit")
    }
    rows.forEach { row -> with(row.rating) { add(provider ?: rawSource, metric, value, scale) } }
    primary?.let { add(it.provider, it.metric, it.value, it.scale) }
    return scores.values.sortedBy { !it.startsWith("豆瓣") }
}

internal data class TvWorkCredit(val name: String, val role: String)

internal fun tvWorkCredits(detail: MediaItemDetail): List<TvWorkCredit> {
    val directors = detail.fields["director"]?.values.orEmpty().map { TvWorkCredit(it.trim(), "导演") }
    val credits = detail.credits.items.sortedBy { it.position }.map {
        TvWorkCredit(it.name.trim(), formatCreditRoleLabel(it.kind, it.role, it.roles))
    }
    return (directors + credits).filter { it.name.isNotBlank() }.distinct().sortedBy { it.role != "导演" }
}

@Composable
internal fun TvWorkDetailsButton(info: TvMatchedMediaInfo, phone: ClientModel) {
    var visible by remember(info) { mutableStateOf(false) }
    TextButton(onClick = { visible = true }, modifier = Modifier.heightIn(min = 48.dp), shape = TvRemoteStyle.shape) {
        Text("作品详情")
    }
    if (!visible || phone.tvAuthorizationContext() !== info.binding.session) return
    val loader = phone.previewImageLoader
    val typography = MaterialTheme.typography
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    FileOperationSheet("作品详情", onDismiss = { visible = false }) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (info.backdrop != null && loader != null) {
                item {
                    CompositionLocalProvider(LocalMediaArtworkBinding provides info.binding) {
                        MediaImage(info.backdrop, loader,
                            Modifier.fillMaxWidth().heightIn(max = 232.dp).remoteArtworkAspect(16f / 9f).clip(TvRemoteStyle.shape),
                            framed = false, placeholderTitle = info.title,
                            scale = if (info.backdrop.catalog?.role == "poster") ContentScale.Fit else ContentScale.Crop)
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(info.title, style = typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    info.originalTitle?.let { Text(it, style = typography.bodyMedium, color = muted) }
                    Text(listOf(info.kindLabel, info.metadata).filter(String::isNotBlank).joinToString("  ·  "),
                        style = typography.bodyMedium, color = muted)
                    if (info.ratings.isNotEmpty()) {
                        Text(info.ratings.joinToString("    "), style = typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            if (info.episodeTitle != null || info.episodeOverview != null) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("正在播放", style = typography.titleMedium)
                        info.episodeTitle?.let { Text(it, style = typography.bodyLarge) }
                        info.episodeOverview?.let { Text(it, style = typography.bodyMedium, color = muted) }
                    }
                }
            }
            info.overview?.let { plot ->
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("剧情简介", style = typography.titleMedium)
                        Text(plot, style = typography.bodyLarge)
                    }
                }
            }
            if (info.credits.isNotEmpty()) {
                item { Text("主要演职员", style = typography.titleMedium) }
                items(info.credits) { credit ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top) {
                        Text(credit.name, Modifier.weight(1f), style = typography.bodyLarge)
                        if (credit.role.isNotBlank()) Text(credit.role, Modifier.weight(1f),
                            style = typography.bodyMedium, color = muted)
                    }
                }
            }
        }
    }
}
