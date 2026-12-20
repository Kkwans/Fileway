package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kkwans.fileway.remote.RemoteSnapshot
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.ui.medialibrary.LocalMediaArtworkBinding
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaArtwork
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaArtworkBinding
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaImage
import io.github.kkwans.nasfilebrowser.ui.medialibrary.phoneMediaGenreLabels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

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
    val episodeOverview: String? = null,
    val metadata: String,
    val ratings: List<String>,
    val credits: List<TvWorkCredit>,
)

internal data class TvCatalogEpisodeContext(val playing: MediaCatalogRef, val parents: MediaCatalogEpisodeContext)

@Composable
internal fun rememberTvMatchedMedia(phone: ClientModel, snapshot: RemoteSnapshot, mediaName: String): TvMatchedMediaInfo? {
    val state by phone.state.collectAsState()
    if (!state.connected || snapshot.scene != "VIDEO") return null
    val bound = phone.tvAuthorizationContext() ?: return null
    val session = snapshot.content.optJSONObject("session") ?: return null
    val catalog = snapshot.content.optJSONObject("catalog") ?: return null
    if (!tvWorkSessionMatches(session.opt("origin") as? String, session.opt("username") as? String,
            bound.profile.address, bound.api.identity.username)) return null
    val library = (catalog.opt("libraryId") as? String)?.takeIf { it.isNotBlank() } ?: return null
    val item = (catalog.opt("itemId") as? String)?.takeIf { it.isNotBlank() } ?: return null
    // Progress revisions do not change identity. A new owner discards the previous value synchronously.
    return key(snapshot.connectionId, snapshot.sessionEpoch, snapshot.mediaEpoch, bound.owner, bound.generation,
        state.permissions, library, item, mediaName) {
        var info by remember { mutableStateOf<TvMatchedMediaInfo?>(null) }
        LaunchedEffect(Unit) {
            try {
                val repo = phone.mediaLibraryRepository(bound)
                val result = resolveTvMatchedMedia(bound, repo, repo.catalogRef(library, item))
                if (phone.tvAuthorizationContext() === bound) info = result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Invalid or stale catalog references leave the TV's original file controls available.
            }
        }
        info
    }
}

internal fun tvWorkSessionMatches(origin: String?, username: String?, localOrigin: String, localUser: String): Boolean =
    !origin.isNullOrBlank() && origin.trimEnd('/') == localOrigin.trimEnd('/') &&
        !username.isNullOrBlank() && username == localUser

private suspend fun MediaLibraryRepository.workDetail(ref: MediaCatalogRef): MediaCatalogDetail.Complete? {
    var result = catalogDetail(ref)
    if ((result as? MediaReadResult.Failure)?.error?.kind in setOf(MediaFailureKind.NETWORK, MediaFailureKind.UNAVAILABLE)) {
        delay(900)
        result = catalogDetail(ref)
    }
    val complete = (result as? MediaReadResult.Success)?.value as? MediaCatalogDetail.Complete ?: return null
    return complete.takeUnless { it.detail.item.metadataState == MediaItemMetadataState.RESTRICTED ||
        it.card?.metadataState == MediaCatalogMetadataState.RESTRICTED }
}

private suspend fun resolveTvMatchedMedia(
    bound: SessionContext, repo: MediaLibraryRepository, target: MediaCatalogRef,
): TvMatchedMediaInfo? {
    val playing = repo.workDetail(target) ?: return null
    val isEpisode = playing.detail.item.kind == MediaItemKind.EPISODE
    val season = if (isEpisode) {
        val ref = target.withItemId(playing.detail.item.parentId ?: return null)
        repo.workDetail(ref)?.takeIf { it.detail.item.kind == MediaItemKind.SEASON } ?: return null
    } else null
    val work = if (season != null) {
        val ref = target.withItemId(season.detail.item.parentId ?: return null)
        repo.workDetail(ref)?.takeIf { it.detail.item.kind == MediaItemKind.SERIES } ?: return null
    } else playing
    val card = work.card ?: return null
    val detail = work.detail
    val episode = season?.let {
        TvCatalogEpisodeContext(target, MediaCatalogEpisodeContext(card.ref, target.withItemId(it.detail.item.id)))
    }
    val fields = detail.fields
    val genres = phoneMediaGenreLabels(fields["genre"]?.values ?: fields["genres"]?.values.orEmpty())
    val countries = card.countries.ifEmpty { fields["country"]?.values.orEmpty() }.filter(String::isNotBlank)
    val overview = fields.tvWorkPlot()
    val ratings = tvWorkRatings(detail.ratings.items, card.primaryRating)
    val minutes = card.duration?.seconds?.div(60)?.toInt() ?: fields["runtime"]?.values?.firstOrNull()?.toIntOrNull()
    return TvMatchedMediaInfo(
        title = card.title.ifBlank { detail.item.title },
        originalTitle = card.originalTitle?.takeIf { it.isNotBlank() && !it.equals(card.title, ignoreCase = true) },
        kindLabel = when (card.structureKind) {
            MediaItemKind.MOVIE -> "电影"
            MediaItemKind.SERIES -> "剧集"
            else -> "影视"
        },
        year = card.year,
        rating = ratings.firstOrNull(),
        genres = genres,
        countries = countries,
        overview = overview,
        backdrop = (card.backdrop ?: card.artwork)?.let { MediaArtwork(catalog = it) },
        binding = MediaArtworkBinding(bound, repo),
        episode = episode,
        episodeTitle = season?.let { tvWorkEpisodeLabel(it.detail, playing.detail, card.title) },
        episodeOverview = if (isEpisode) playing.detail.fields.tvWorkPlot()?.takeUnless { it == overview } else null,
        metadata = listOfNotNull(card.year?.toString(), countries.joinToString(" / ").ifBlank { null },
            genres.joinToString(" · ").ifBlank { null }, minutes?.takeIf { it > 0 }?.let { "$it 分钟" },
            card.episodes?.total?.takeIf { it > 0 }?.let { "共 $it 集" }
                ?: card.episodes?.collected?.takeIf { it > 0 }?.let { "已收录 $it 集" }).joinToString("  ·  "),
        ratings = ratings,
        credits = tvWorkCredits(detail),
    )
}

@Composable
internal fun TvMatchedMediaInfoSection(
    info: TvMatchedMediaInfo,
    phone: ClientModel,
    fallbackArtwork: @Composable () -> Unit,
) {
    val loader = phone.previewImageLoader
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 204.dp)
                .remoteArtworkAspect(16f / 9f)
                .clip(TvRemoteStyle.shape)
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
                        scale = if (info.backdrop.catalog?.role == "poster") ContentScale.Fit else ContentScale.Crop,
                        fallback = fallbackArtwork,
                    )
                }
            } else {
                fallbackArtwork()
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(Modifier.weight(1f, fill = false), shape = TvRemoteStyle.shape, color = Color.Black.copy(alpha = .6f)) {
                    Text("影视中心 · ${info.kindLabel}", Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (info.rating != null) {
                    Surface(shape = TvRemoteStyle.shape, color = Color.Black.copy(alpha = .6f)) {
                        Text("★ ${info.rating}", Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                            color = Color(0xFFFFD580), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = info.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TvWorkDetailsButton(info, phone)
            }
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
                if (info.countries.isNotEmpty()) add(info.countries.take(2).joinToString(" / "))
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
        }
    }
}

@Composable
internal fun TvRemoteOverview(overview: String) {
    var expanded by remember(overview) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(TvRemoteStyle.shape)
            .clickable(onClickLabel = if (expanded) "收起简介" else "展开简介") { expanded = !expanded }
            .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("简介", style = MaterialTheme.typography.labelLarge)
            Text(if (expanded) "收起" else "展开", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary)
        }
        Text(overview, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
    }
}
