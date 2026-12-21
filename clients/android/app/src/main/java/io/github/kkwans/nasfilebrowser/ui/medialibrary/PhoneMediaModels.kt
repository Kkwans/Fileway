package io.github.kkwans.nasfilebrowser.ui.medialibrary

import coil3.request.ImageRequest
import io.github.kkwans.nasfilebrowser.data.MediaCatalogArtwork
import io.github.kkwans.nasfilebrowser.data.MediaCatalogSort
import io.github.kkwans.nasfilebrowser.data.MediaMetadataRefreshPreview
import io.github.kkwans.nasfilebrowser.data.MediaTechnicalObservation

/** Presentation only. IDs are opaque; adapters own authorization, formatting and wire versions.
 * Image requests must already be authorized and scoped to account/instance/asset revision.
 * Never put credentials, upstream URLs or private paths into display strings. */
internal data class MediaArtwork(val request: ImageRequest? = null, val catalog: MediaCatalogArtwork? = null, val endpoint: String? = null)
internal data class MediaProblem(
    val title: String, val message: String, val recoveryLabel: String? = null,
    val failure: io.github.kkwans.nasfilebrowser.data.MediaFailureKind? = null,
)
internal data class MediaSection<T>(val entries: List<T> = emptyList(), val loading: Boolean = false,
    val problem: MediaProblem? = null, val hasMore: Boolean = false)
/** Values/counts include their actual unit. RT metric must say critics/audience; no synthesized
 * aggregate or zero score. Poster priority (Douban/IMDb/RT) belongs in the presentation mapper. */
internal data class MediaRating(val id: String, val source: String, val value: String,
    val metric: String? = null, val count: String? = null, val scope: String? = null,
    val detailValue: String = value)

internal fun mediaPosterRatingLabel(rating: MediaRating): String = rating.value.substringBefore(" / ").trim()

internal fun phoneMediaDetailRatings(ratings: List<MediaRating>): List<MediaRating> {
    val grouped = ratings.filter { it.value.isNotBlank() }.groupBy { it.source }
    return listOf("豆瓣", "IMDb", "烂番茄").mapNotNull { grouped[it]?.firstOrNull() }
}
internal data class MediaPoster(val id: String, val title: String, val subtitle: String,
    val poster: MediaArtwork? = null, val backdrop: MediaArtwork? = null,
    val primaryRating: MediaRating? = null, val availability: String? = null,
    val cornerBadge: String? = null, val gridAnchor: String? = null,
    val metaLine: String? = null, val summaryLine: String? = null,
    val canPlay: Boolean = false, val series: Boolean = false)
internal data class MediaContinue(val id: String, val item: MediaPoster, val progressLabel: String,
    val progress: Float? = null, val playable: Boolean = true, val removing: Boolean = false,
    val canStartOver: Boolean = true, val canRemove: Boolean = true)
internal data class MediaCategory(val id: String, val label: String)
internal enum class PhoneMediaDensity { COMFORTABLE, COMPACT }
internal data class PhoneMediaRefreshTarget(
    val page: PhoneMediaPage,
    val selection: PhoneMediaBrowseSelection,
    val collections: Boolean = false,
)
internal data class PhoneMediaHomeState(val scopeKey: String, val featured: MediaSection<MediaPoster> = MediaSection(),
    val continuing: MediaSection<MediaContinue> = MediaSection(), val catalog: MediaSection<MediaPoster> = MediaSection(),
    val updatedSeries: MediaSection<MediaPoster> = MediaSection(),
    val categories: List<MediaCategory> = emptyList(), val selectedCategory: String? = null,
    val catalogTitle: String = "全部影视", val filterSummary: String? = null, val libraryExists: Boolean = true,
    val canManage: Boolean = false, val canSearch: Boolean = false, val canSearchCollections: Boolean = false,
    val carouselAutoAdvance: Boolean = true, val showFeatured: Boolean = true,
    val catalogSort: MediaCatalogSort = MediaCatalogSort.NEWEST, val density: PhoneMediaDensity = PhoneMediaDensity.COMFORTABLE,
    val facetFilter: io.github.kkwans.nasfilebrowser.data.MediaCatalogFacetFilter = io.github.kkwans.nasfilebrowser.data.MediaCatalogFacetFilter(),
    val interactionBlocked: Boolean = false,
    val selection: PhoneMediaBrowseSelection = PhoneMediaBrowseSelection(),
    val view: PhoneMediaView = PhoneMediaView.POSTERS,
    val filtersExpanded: Boolean = false,
    val queryCapabilities: io.github.kkwans.nasfilebrowser.data.MediaCatalogQueryCapabilities? = null,
    val facets: io.github.kkwans.nasfilebrowser.data.MediaCatalogFacets? = null,
    val facetsLoading: Boolean = false,
    val facetsProblem: MediaProblem? = null,
    val display: PhoneMediaDisplayPreferences = PhoneMediaDisplayPreferences(),
    val capabilitiesLoading: Boolean = false,
    val catalogRefreshing: Boolean = false,
    val canFilterAndSort: Boolean = true,
    val problem: MediaProblem? = null,
    val collectionsSelected: Boolean = false,
    val collectionsSection: MediaSection<io.github.kkwans.nasfilebrowser.data.MediaCatalogCollection> = MediaSection())

internal data class MediaCredit(val id: String, val name: String, val role: String,
    val portrait: MediaArtwork? = null, val personId: String = id)
internal data class MediaSeason(val id: String, val label: String)
internal data class MediaDetailLink(val label: String, val url: String)
internal data class MediaDetailFile(val id: String, val name: String, val summary: String)
internal data class MediaEpisode(val id: String, val numberLabel: String, val title: String,
    val subtitle: String, val image: MediaArtwork? = null, val progress: Float? = null,
    val playable: Boolean = true, val unavailableReason: String? = null, val overview: String? = null)
internal data class PhoneMediaDetailState(val scopeKey: String, val id: String, val revision: String,
    val title: String, val originalTitle: String? = null, val metadata: String = "",
    val backdrop: MediaArtwork? = null, val poster: MediaArtwork? = null,
    val ratings: List<MediaRating> = emptyList(), val overview: String? = null,
    val playLabel: String = "播放", val canPlay: Boolean = false, val canHandoff: Boolean = false,
    val canChangeUserState: Boolean = false, val canReviewMatch: Boolean = false,
    val userStateRevision: Long? = null, val userStateBusy: Boolean = false, val userStateProblem: MediaProblem? = null,
    val favorite: Boolean = false, val watched: Boolean = false, val busy: Boolean = false,
    val watchStatePending: Boolean = false,
    val sourceCount: Int? = null, val sourceSummary: String? = null, val playProblem: MediaProblem? = null,
    val selectedSourceId: String? = null,
    val sourceItemId: String? = null,
    val isSeries: Boolean = false,
    val technical: MediaTechnicalObservation? = null,
    val canSelectSources: Boolean = false,
    val collections: List<String> = emptyList(),
    val credits: MediaSection<MediaCredit> = MediaSection(), val seasons: List<MediaSeason> = emptyList(),
    val seasonsLoading: Boolean = false, val seasonsHasMore: Boolean = false, val seasonsProblem: MediaProblem? = null,
    val selectedSeason: String? = null, val episodes: MediaSection<MediaEpisode> = MediaSection(),
    val episodeSummary: String? = null, val loading: Boolean = false, val problem: MediaProblem? = null,
    val jumpBusy: Boolean = false, val jumpProblem: MediaProblem? = null,
    val downloadBusy: Boolean = false, val downloadProblem: MediaProblem? = null,
    val titleArtwork: MediaArtwork? = null, val links: List<MediaDetailLink> = emptyList(),
    val files: List<MediaDetailFile> = emptyList(), val canDownload: Boolean = canSelectSources,
    val canOpenPeople: Boolean = true, val canOpenEpisodeDetails: Boolean = true,
    val canSelectEpisodeSources: Boolean = true, val canEditMetadata: Boolean = false,
    val canRefreshMetadata: Boolean = false,
    val resumeProgress: Float? = null, val resumeLabel: String? = null,
    val initialLoading: Boolean = false,
    val refreshing: Boolean = false)

internal data class MediaSourceOption(val id: String, val editionId: String, val edition: String,
    val name: String, val library: String, val specifications: String, val audio: String? = null,
    val available: Boolean, val unavailableReason: String? = null, val recoveryLabel: String? = null,
    val current: Boolean = false)
internal data class PhoneMediaSourcesState(val itemId: String, val title: String, val revision: String,
    val entries: List<MediaSourceOption>, val selectedId: String? = null, val loading: Boolean = false,
    val busy: Boolean = false, val problem: MediaProblem? = null, val hasMore: Boolean = false,
    val playOnConfirm: Boolean = false)

internal data class MediaMatchCandidate(val id: String, val title: String, val metadata: String,
    val externalIds: String, val evidence: String? = null, val poster: MediaArtwork? = null, val available: Boolean = true,
    val originalTitle: String? = null, val yearLabel: String? = null, val seasonLabel: String? = null,
    val castLabel: String? = null, val providerLabel: String? = null, val kindLabel: String? = null)
internal data class MediaMatchImpact(val candidateId: String, val expectedRevision: String,
    val summary: String, val consequences: List<String>, val canApply: Boolean)
internal data class PhoneMediaMatchState(val itemId: String, val revision: String, val currentTitle: String,
    val evidence: List<String>, val query: String, val candidates: MediaSection<MediaMatchCandidate>,
    val selectedCandidate: String? = null, val impact: MediaMatchImpact? = null, val busy: Boolean = false,
    val canApply: Boolean = false, val suggestionOnly: Boolean = false, val conflict: MediaProblem? = null,
    val problem: MediaProblem? = null, val canUndo: Boolean = false,
    val canChooseSeries: Boolean = false, val seriesMode: Boolean = false,
    val seasonNumber: String = "1", val episodeNumbers: String = "1", val canUndoMapping: Boolean = false,
    val searched: Boolean = false, val refreshPreview: MediaMetadataRefreshPreview? = null,
    val canRefresh: Boolean = false)

internal data class MediaSourceRoot(val id: String, val name: String, val description: String,
    val available: Boolean, val unavailableReason: String? = null)
internal data class MediaSetupOption(val id: String, val label: String, val description: String? = null,
    val enabled: Boolean = true)
internal data class MediaLibraryDraft(val name: String = "", val sourceRootId: String? = null,
    val languageId: String? = null, val networkPolicyId: String? = null)
internal data class PhoneMediaSetupState(val draft: MediaLibraryDraft, val roots: List<MediaSourceRoot>,
    val languages: List<MediaSetupOption>, val networkPolicies: List<MediaSetupOption>,
    val canCreate: Boolean, val busy: Boolean = false, val loading: Boolean = false,
    val nameError: String? = null, val sourceError: String? = null, val problem: MediaProblem? = null)

/** Each mutation must be dispatched once by the route; never implement persistence in composables.
 * Routes retain drafts, queries, selected seasons and stable-ID list anchors across destinations.
 * Conflicts retain the user's choice and require a fresh preview before another mutation. */
internal enum class MediaTargetKind { ITEM, EPISODE, CONTINUE }
internal enum class MediaSearchMode { WORKS, PEOPLE, FILES, COLLECTIONS }

internal sealed interface PhoneMediaAction {
    data object Back : PhoneMediaAction
    data object Search : PhoneMediaAction
    data object Collections : PhoneMediaAction
    data object CloseSearch : PhoneMediaAction
    data class UpdateSearchQuery(val query: String) : PhoneMediaAction
    data class SearchMode(val mode: MediaSearchMode) : PhoneMediaAction
    data class SubmitSearch(val query: String) : PhoneMediaAction
    data object LoadMoreSearch : PhoneMediaAction
    data class OpenCatalogPerson(val libraryId: String, val personId: String) : PhoneMediaAction
    data object LoadMorePersonWorks : PhoneMediaAction
    data class OpenCollection(val libraryId: String, val collectionId: String) : PhoneMediaAction
    data class OpenCollectionByName(val name: String) : PhoneMediaAction
    data object LoadMoreCollectionWorks : PhoneMediaAction
    data object Settings : PhoneMediaAction
    data object ManageLibraries : PhoneMediaAction
    data object CreateLibrary : PhoneMediaAction
    data object Filters : PhoneMediaAction
    data object Downloads : PhoneMediaAction
    data object ViewFavorites : PhoneMediaAction
    data class BrowseSelection(val selection: PhoneMediaBrowseSelection) : PhoneMediaAction
    data class SetView(val view: PhoneMediaView) : PhoneMediaAction
    data class SetFacetFilter(val filter: io.github.kkwans.nasfilebrowser.data.MediaCatalogFacetFilter) : PhoneMediaAction
    data class Sort(val sort: MediaCatalogSort) : PhoneMediaAction
    data class SetDensity(val density: PhoneMediaDensity) : PhoneMediaAction
    data class SetEpisodeNumbers(val numbers: Boolean) : PhoneMediaAction
    data class SetShowFeatured(val show: Boolean) : PhoneMediaAction
    data class OpenItem(val id: String) : PhoneMediaAction
    data class Category(val id: String) : PhoneMediaAction
    data object ViewAllCatalog : PhoneMediaAction
    data object ViewAllSeries : PhoneMediaAction
    data class Retry(val section: String) : PhoneMediaAction
    data class Refresh(val section: String) : PhoneMediaAction
    data class LoadMore(val section: String) : PhoneMediaAction
    data class SetCarouselAutoAdvance(val enabled: Boolean) : PhoneMediaAction
    data class Play(val id: String, val fromStart: Boolean = false, val kind: MediaTargetKind = MediaTargetKind.ITEM) : PhoneMediaAction
    data class RemoveContinue(val id: String) : PhoneMediaAction
    data class Handoff(val id: String) : PhoneMediaAction
    data class Sources(val id: String, val kind: MediaTargetKind = MediaTargetKind.ITEM) : PhoneMediaAction
    data class SelectSource(val id: String, val expectedRevision: String) : PhoneMediaAction
    data class ConfirmSource(val id: String, val expectedRevision: String) : PhoneMediaAction
    data class RecoverSource(val id: String) : PhoneMediaAction
    data class DownloadSource(val id: String) : PhoneMediaAction
    data object DownloadItem : PhoneMediaAction
    data object DownloadSeason : PhoneMediaAction
    data object DownloadSeries : PhoneMediaAction
    data class Favorite(val id: String, val value: Boolean, val expectedRevision: Long?) : PhoneMediaAction
    data class Watched(val id: String, val value: Boolean, val expectedRevision: Long?) : PhoneMediaAction
    data class OpenPerson(val id: String) : PhoneMediaAction
    data class AllCredits(val id: String) : PhoneMediaAction
    data class SelectSeason(val id: String) : PhoneMediaAction
    data class JumpToEpisode(val seasonId: String, val number: Int) : PhoneMediaAction
    data class ReviewMatch(val id: String) : PhoneMediaAction
    data class EditMetadata(val id: String) : PhoneMediaAction
    data class RefreshMetadata(val id: String) : PhoneMediaAction
    data class MatchQuery(val query: String, val composing: Boolean = false) : PhoneMediaAction
    data class MatchSeriesMode(val series: Boolean) : PhoneMediaAction
    data class MatchSeason(val value: String) : PhoneMediaAction
    data class MatchEpisodes(val value: String) : PhoneMediaAction
    data object PreviewSeriesMapping : PhoneMediaAction
    data object UndoSeriesMapping : PhoneMediaAction
    data class SearchMatches(val query: String) : PhoneMediaAction
    data class PreviewMatch(val candidateId: String, val expectedRevision: String) : PhoneMediaAction
    data class ApplyMatch(val candidateId: String, val expectedRevision: String, val suggestion: Boolean) : PhoneMediaAction
    data class ReloadMatch(val itemId: String) : PhoneMediaAction
    data object UndoMatch : PhoneMediaAction
    data object PreviewMetadataRefresh : PhoneMediaAction
    data object ApplyMetadataRefresh : PhoneMediaAction
    data class SetupDraft(val value: MediaLibraryDraft) : PhoneMediaAction
    data class SubmitLibrary(val value: MediaLibraryDraft) : PhoneMediaAction
}
