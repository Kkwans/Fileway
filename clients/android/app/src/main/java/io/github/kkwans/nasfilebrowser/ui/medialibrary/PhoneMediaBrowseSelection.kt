package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.runtime.saveable.Saver
import io.github.kkwans.nasfilebrowser.data.*

internal enum class PhoneMediaView { POSTERS, DETAILS }

/** Small restoration arguments only. Authorized pages and opaque cursors remain session-bound. */
internal data class PhoneMediaBrowseSelection(
    val libraryId: String? = null,
    val kind: String = "all",
    val sort: MediaCatalogSort = MediaCatalogSort.NEWEST,
    val direction: MediaCatalogDirection? = null,
    val facets: MediaCatalogFacetFilter = MediaCatalogFacetFilter(),
    val watchState: MediaCatalogWatchState? = null,
    val identificationSource: MediaCatalogIdentificationSource? = null,
    val favorite: Boolean = false,
) {
    val filtered: Boolean get() = kind != "all" || facets.active || watchState != null || identificationSource != null || favorite

    fun clearFilters() = copy(kind = "all", facets = MediaCatalogFacetFilter(), watchState = null, identificationSource = null, favorite = false)

    fun query(search: String? = null, limit: Int = 24): MediaCatalogQuery = facets.apply(MediaCatalogQuery(
        libraryId = libraryId,
        structureKind = when (kind) {
            "movie" -> MediaCatalogFilterKind.MOVIE
            "series" -> MediaCatalogFilterKind.SERIES
            "video" -> MediaCatalogFilterKind.VIDEO
            else -> null
        },
        sort = sort, direction = direction, watchState = watchState,
        identificationSource = identificationSource, favorite = favorite, query = search, limit = limit,
    ))

    val scrollKey: String get() = listOf(libraryId.orEmpty(), kind, sort.name, direction?.name.orEmpty(),
        facets.genre.orEmpty(), facets.country.orEmpty(), facets.yearFrom?.toString().orEmpty(),
        facets.yearTo?.toString().orEmpty(), watchState?.name.orEmpty(), identificationSource?.name.orEmpty(), favorite.toString())
        .joinToString("\u0000")

    companion object {
        fun saver(accountScope: String) = Saver<PhoneMediaBrowseSelection, List<String>>(
            save = { value -> listOf("1", accountScope, value.libraryId.orEmpty(), value.kind, value.sort.name,
                value.direction?.name.orEmpty(), value.facets.genre.orEmpty(), value.facets.country.orEmpty(),
                value.facets.yearFrom?.toString().orEmpty(), value.facets.yearTo?.toString().orEmpty(),
                value.watchState?.name.orEmpty(), value.identificationSource?.name.orEmpty(), value.favorite.toString()) },
            restore = { saved ->
                if (saved.size != 13 || saved[0] != "1" || saved[1] != accountScope) null else runCatching {
                    PhoneMediaBrowseSelection(
                        libraryId = saved[2].ifEmpty { null }, kind = saved[3].also { require(it in setOf("all", "movie", "series", "video")) },
                        sort = MediaCatalogSort.valueOf(saved[4]),
                        direction = saved[5].takeIf(String::isNotEmpty)?.let(MediaCatalogDirection::valueOf),
                        facets = MediaCatalogFacetFilter(saved[6].ifEmpty { null }, saved[7].ifEmpty { null },
                            saved[8].takeIf(String::isNotEmpty)?.toInt(), saved[9].takeIf(String::isNotEmpty)?.toInt()),
                        watchState = saved[10].takeIf(String::isNotEmpty)?.let(MediaCatalogWatchState::valueOf),
                        identificationSource = saved[11].takeIf(String::isNotEmpty)?.let(MediaCatalogIdentificationSource::valueOf),
                        favorite = saved[12].toBooleanStrict(),
                    ).also { it.query() }
                }.getOrNull()
            },
        )
    }
}
