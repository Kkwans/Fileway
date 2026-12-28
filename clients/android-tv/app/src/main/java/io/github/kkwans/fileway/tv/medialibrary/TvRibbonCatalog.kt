package io.github.kkwans.fileway.tv.medialibrary

import io.github.kkwans.nasfilebrowser.data.*

internal val tvLibraryCategories = listOf(
    TvMediaCategory("all", "全部"), TvMediaCategory("movie", "电影"),
    TvMediaCategory("series", "剧集"), TvMediaCategory("documentary", "纪录片"),
    TvMediaCategory("video", "视频"), TvMediaCategory("unmatched", "未匹配"),
)

internal fun tvSortOptions(features: MediaCatalogQueryCapabilities?): List<TvMediaCategory> = buildList {
    add(TvMediaCategory(MediaCatalogSort.NEWEST.name, "最近入库"))
    val supported = features?.sorts.orEmpty()
    if (MediaCatalogSort.RELEASED in supported) add(TvMediaCategory(MediaCatalogSort.RELEASED.name, "上映时间"))
    if (MediaCatalogSort.RATING in supported) add(TvMediaCategory(MediaCatalogSort.RATING.name, "评分"))
    if (MediaCatalogSort.TITLE in supported) add(TvMediaCategory(MediaCatalogSort.TITLE.name, "片名"))
}

/** Cursors belong to exactly this query. An empty media search is never used to list collections. */
internal fun tvLibraryQuery(category: String, facets: MediaCatalogFacetFilter, sort: MediaCatalogSort): MediaCatalogQuery {
    val kind = when (category) {
        "movie" -> MediaCatalogFilterKind.MOVIE
        "series" -> MediaCatalogFilterKind.SERIES
        "video" -> MediaCatalogFilterKind.VIDEO
        else -> null
    }
    val applied = if (category == "documentary") facets.copy(genre = "纪录片") else facets
    return applied.apply(MediaCatalogQuery(
        structureKind = kind,
        matchState = MediaCatalogMatchFilter.UNMATCHED.takeIf { category == "unmatched" },
        sort = sort, limit = 24,
    ))
}

internal fun tvKindLabel(kind: MediaItemKind): String? = when (kind) {
    MediaItemKind.SERIES, MediaItemKind.SEASON, MediaItemKind.EPISODE -> "剧集"
    MediaItemKind.MOVIE -> "电影"
    MediaItemKind.VIDEO -> "视频"
    MediaItemKind.UNKNOWN -> null
}

internal fun tvCountryLabel(countries: List<String>): String? =
    countries.asSequence().filter(String::isNotBlank).map { code ->
        MediaCatalogFilterPresets.countries.firstOrNull { it.value == code }?.label ?: code
    }.distinct().take(3).joinToString(" · ").ifBlank { null }

internal fun tvEpisodeProgress(episode: MediaCatalogEpisode): Float? {
    if (episode.card.effectiveWatchState == MediaCatalogEffectiveWatchState.WATCHED) return 1f
    return episode.progress?.takeIf { it.isFinite() && it in 0f..1f }
}

internal fun tvSideCollections(cards: List<MediaCatalogCard>, toCard: (MediaCatalogCard) -> TvMediaCard): List<TvMediaCollectionResult> {
    val grouped = linkedMapOf<MediaCatalogCollectionRef, MutableList<MediaCatalogCard>>()
    cards.forEach { card ->
        val collection = card.officialCollection ?: return@forEach
        val ref = collection.ref
        if (card.ref.libraryId == ref.libraryId) {
            grouped.getOrPut(ref) { mutableListOf() }.add(card)
        }
    }
    return grouped.map { (ref, members) ->
        val first = members.first()
        val name = first.officialCollection?.name ?: "合集"
        TvMediaCollectionResult(ref.libraryId, ref.collectionId, name, toCard(first), itemCount = members.size.takeIf { it > 0 })
    }
}
private val partNumber = Regex("""第\s*\d+\s*集""")

/** Extract presentation text only. The server ref and variant remain the playback identity. */
internal fun tvContinueLabels(display: String, title: String, kind: MediaItemKind): Pair<String, String?> {
    if (kind != MediaItemKind.EPISODE) return title to null
    val parts = display.split(" · ")
    val index = parts.indices.firstOrNull { it > 0 && partNumber.matches(parts[it]) } ?: return title to null
    return parts.take(index).joinToString(" · ").ifBlank { title } to parts[index]
}
/** Only an authoritative absence or permission change expires the last visible library scope. */
internal fun tvLibraryAccessChanged(
    previous: Set<String>, current: Set<String>, state: MediaCatalogHomeState,
): Boolean = when (state) {
    MediaCatalogHomeState.RESTRICTED, MediaCatalogHomeState.NO_LIBRARIES, MediaCatalogHomeState.EMPTY_LIBRARY -> true
    MediaCatalogHomeState.SERVICE_UNAVAILABLE -> false
    else -> !current.containsAll(previous)
}

internal fun tvHasCatalogContent(state: MediaCatalogHomeState?): Boolean = when (state) {
    MediaCatalogHomeState.RESTRICTED, MediaCatalogHomeState.NO_LIBRARIES, MediaCatalogHomeState.EMPTY_LIBRARY -> false
    else -> true
}
