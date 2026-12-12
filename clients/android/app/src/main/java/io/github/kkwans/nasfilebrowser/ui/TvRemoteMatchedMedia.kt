package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kkwans.fileway.remote.RemoteSnapshot
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.ui.medialibrary.LocalMediaArtworkBinding
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaArtwork
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaArtworkBinding
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaImage
import kotlinx.coroutines.CancellationException
import java.util.Locale

internal data class TvMatchedMediaInfo(
    val title: String,
    val originalTitle: String?,
    val kindLabel: String,
    val year: Long?,
    val rating: String?,
    val genres: List<String>,
    val countries: List<String>,
    val overview: String?,
    val backdrop: MediaArtwork?,
    val binding: MediaArtworkBinding,
    val episode: TvCatalogEpisodeContext? = null,
    val episodeTitle: String? = null,
)

internal data class TvCatalogEpisodeContext(val playing: MediaCatalogRef, val parents: MediaCatalogEpisodeContext)

internal suspend fun resolveTvMatchedMedia(
    phone: ClientModel,
    snapshot: RemoteSnapshot,
    mediaName: String,
): TvMatchedMediaInfo? {
    if (snapshot.scene != "VIDEO" || mediaName.isBlank()) return null
    val bound = phone.tvAuthorizationContext() ?: return null
    val tvOrigin = snapshot.content.optJSONObject("session")?.optString("origin").orEmpty().trimEnd('/')
    if (tvOrigin.isNotBlank() && !tvOrigin.equals(bound.profile.address.trimEnd('/'), ignoreCase = true)) {
        return null
    }
    return try {
        val repo = phone.mediaLibraryRepository(bound)
        val catalog = snapshot.content.optJSONObject("catalog")
        val targetRef = if (catalog != null) {
            if (tvOrigin.isBlank()) return null
            repo.catalogRef(catalog.getString("libraryId"), catalog.getString("itemId"))
        } else {
            findMatchedRefByFileName(repo, mediaName)
        } ?: return null
        val detailResult = repo.catalogDetail(targetRef)
        val complete = (detailResult as? MediaReadResult.Success)?.value as? MediaCatalogDetail.Complete ?: return null
        val episode = if (catalog != null && complete.detail.item.kind == MediaItemKind.EPISODE) {
            (repo.episodeContext(targetRef) as? MediaReadResult.Success)?.value?.let { TvCatalogEpisodeContext(targetRef, it) }
        } else null
        val series = episode?.let {
            (repo.catalogDetail(it.parents.series) as? MediaReadResult.Success)?.value as? MediaCatalogDetail.Complete
        }
        val card = series?.card ?: complete.card ?: return null
        if (catalog == null && card.matchState == MediaCatalogMatchState.UNMATCHED) return null
        val fields = series?.detail?.fields ?: complete.detail.fields
        val kindLabel = when (card.structureKind) {
            MediaItemKind.MOVIE -> "电影"
            MediaItemKind.SERIES -> "剧集"
            else -> "影视"
        }
        val rating = card.primaryRating?.takeIf { it.value > 0.0 }?.let {
            String.format(Locale.US, "%.1f", it.value)
        }
        val genres = fields["genres"]?.values.orEmpty().filter { it.isNotBlank() }.take(3)
        val overview = fields["overview"]?.values?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
        val artwork = card.backdrop?.let { MediaArtwork(catalog = it) }
            ?: card.artwork?.let { MediaArtwork(catalog = it) }
        TvMatchedMediaInfo(
            title = card.title,
            originalTitle = card.originalTitle?.takeIf { it.isNotBlank() && !it.equals(card.title, ignoreCase = true) },
            kindLabel = kindLabel,
            year = card.year,
            rating = rating,
            genres = genres,
            countries = card.countries.filter { it.isNotBlank() }.take(2),
            overview = overview,
            backdrop = artwork,
            binding = MediaArtworkBinding(bound, repo),
            episode = episode,
            episodeTitle = complete.detail.item.title.takeIf { episode != null && it != card.title },
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

private suspend fun findMatchedRefByFileName(repo: MediaLibraryRepository, mediaName: String): MediaCatalogRef? {
    val queries = buildList {
        add(mediaName.trim().take(120))
        val stem = mediaName.substringBeforeLast('.').trim()
        if (stem.isNotBlank() && stem != mediaName.trim()) add(stem.take(120))
        val lead = stem.split('.', '_', ' ', '·').firstOrNull { it.length >= 2 }?.trim()
        if (!lead.isNullOrBlank() && lead.length < stem.length) add(lead.take(60))
    }.distinct().filter { it.isNotBlank() }

    for (q in queries) {
        val result = repo.searchFiles(q, limit = 8)
        val items = (result as? MediaReadResult.Success)?.value?.items.orEmpty()
            .filter { it.card.matchState != MediaCatalogMatchState.UNMATCHED }
        if (items.isEmpty()) continue
        val exactWorks = items.filter { it.fileName.equals(mediaName, ignoreCase = true) }.map { it.card.ref }.distinct()
        if (exactWorks.isNotEmpty()) return exactWorks.singleOrNull()
    }
    return null
}

@Composable
internal fun TvMatchedMediaInfoSection(
    info: TvMatchedMediaInfo,
    phone: ClientModel,
    fallbackArtwork: @Composable () -> Unit,
) {
    var expanded by remember(info.title, info.overview) { mutableStateOf(false) }
    val loader = phone.previewImageLoader
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            if (info.backdrop != null && loader != null) {
                CompositionLocalProvider(LocalMediaArtworkBinding provides info.binding) {
                    MediaImage(
                        artwork = info.backdrop,
                        loader = loader,
                        modifier = Modifier.fillMaxSize(),
                        description = info.title,
                        framed = false,
                        scale = ContentScale.Crop,
                        fallback = fallbackArtwork,
                    )
                }
            } else {
                fallbackArtwork()
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                        ),
                    ),
            )
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                shape = RoundedCornerShape(999.dp),
                color = Color.Black.copy(alpha = 0.52f),
            ) {
                Text(
                    text = "影视中心 · ${info.kindLabel}",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = Color.White,
                )
            }
            if (info.rating != null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.52f),
                ) {
                    Text(
                        text = "★ ${info.rating}",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = Color(0xFFFFD580),
                    )
                }
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = info.title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!info.originalTitle.isNullOrBlank()) {
                Text(
                    text = info.originalTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            info.episodeTitle?.let { title ->
                Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val metaParts = buildList {
                info.year?.let { add(it.toString()) }
                if (info.countries.isNotEmpty()) add(info.countries.joinToString(" / "))
                if (info.genres.isNotEmpty()) add(info.genres.joinToString(" · "))
            }
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString("  ·  "),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!info.overview.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { expanded = !expanded }
                        .padding(vertical = 2.dp),
                ) {
                    Text(
                        text = info.overview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (expanded) 10 else 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (info.overview.length > 72) {
                        Text(
                            text = if (expanded) "收起简介" else "展开简介",
                            modifier = Modifier.padding(top = 2.dp),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    }
}
