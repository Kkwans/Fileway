package io.github.kkwans.nasfilebrowser.ui.medialibrary

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.data.MediaCredit as CatalogCredit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

internal object PhoneMediaCatalogCacheHolder {
    @Volatile private var instance: MediaCatalogLocalCache? = null
    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun get(context: Context): MediaCatalogLocalCache =
        instance ?: synchronized(this) {
            instance ?: MediaCatalogLocalCache(context.applicationContext, cacheScope).also { instance = it }
        }
}

/** Only live, session-bound values and opaque cursors are kept here. */
internal data class PhoneEpisodeJumpLookup(val episode: MediaCatalogEpisode?, val problem: MediaProblem?)

internal class PhoneMediaRouteState(
    private val session: SessionContext,
    private val repository: MediaLibraryRepository,
    private val scope: CoroutineScope,
    private val localCache: MediaCatalogLocalCache? = null,
) {
    val watch = ContinueWatching(repository, scope)
    var refreshingTarget by mutableStateOf<PhoneMediaRefreshTarget?>(null); private set
    private var refreshObserver: Job? = null
    var checking by mutableStateOf(true); private set
    var homeRefreshing by mutableStateOf(false); private set
    var supported by mutableStateOf(false); private set
    var home by mutableStateOf<MediaCatalogHome?>(null); private set
    val canBrowseCollections get() = home?.let {
        it.state != MediaCatalogHomeState.NO_LIBRARIES && it.libraries.isNotEmpty() && it.capabilities["collections"] == true
    } == true
    var homeProblem by mutableStateOf<MediaProblem?>(null); private set
    var homeStale by mutableStateOf(false); private set
    var catalogStale by mutableStateOf(false); private set
    var catalogRefreshing by mutableStateOf(false); private set
    var catalog by mutableStateOf<List<MediaCatalogCard>>(emptyList()); private set
    var catalogLoading by mutableStateOf(false); private set
    var catalogProblem by mutableStateOf<MediaProblem?>(null); private set
    var catalogCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var catalogPageState by mutableStateOf<MediaCatalogPageState?>(null); private set
    var catalogInvalidated by mutableStateOf(false); private set
    var searchQuery by mutableStateOf(""); private set
    var searchedQuery by mutableStateOf(""); private set
    var searchResults by mutableStateOf<List<MediaCatalogCard>>(emptyList()); private set
    var searchLoading by mutableStateOf(false); private set
    var searchProblem by mutableStateOf<MediaProblem?>(null); private set
    var searchCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var searchMode by mutableStateOf(MediaSearchMode.WORKS); private set
    var people by mutableStateOf<List<MediaCatalogPerson>>(emptyList()); private set
    var peopleLoading by mutableStateOf(false); private set
    var peopleProblem by mutableStateOf<MediaProblem?>(null); private set
    var peopleCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var files by mutableStateOf<List<MediaCatalogFileMatch>>(emptyList()); private set
    var filesLoading by mutableStateOf(false); private set
    var filesProblem by mutableStateOf<MediaProblem?>(null); private set
    var filesCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var collections by mutableStateOf<List<MediaCatalogCollection>>(emptyList()); private set
    var collectionsLoading by mutableStateOf(false); private set
    var collectionsProblem by mutableStateOf<MediaProblem?>(null); private set
    var collectionsCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var collectionHub by mutableStateOf<List<MediaCatalogCollection>>(emptyList()); private set
    var collectionHubLoading by mutableStateOf(false); private set
    var collectionHubProblem by mutableStateOf<MediaProblem?>(null); private set
    var collectionHubCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var collection by mutableStateOf<MediaCatalogCollectionRef?>(null); private set
    var collectionName by mutableStateOf(""); private set
    var collectionWorks by mutableStateOf<List<MediaCatalogCard>>(emptyList()); private set
    var collectionWorksLoading by mutableStateOf(false); private set
    var collectionWorksProblem by mutableStateOf<MediaProblem?>(null); private set
    var collectionWorksCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var person by mutableStateOf<MediaCatalogPersonRef?>(null); private set
    var personName by mutableStateOf(""); private set
    var personWorks by mutableStateOf<List<MediaCatalogCard>>(emptyList()); private set
    var personWorksLoading by mutableStateOf(false); private set
    var personWorksProblem by mutableStateOf<MediaProblem?>(null); private set
    var personWorksCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var credits by mutableStateOf<List<CatalogCredit>>(emptyList()); private set
    var creditsCursor by mutableStateOf<String?>(null); private set
    var creditsLoading by mutableStateOf(false); private set
    var creditsProblem by mutableStateOf<MediaProblem?>(null); private set
    var selection by mutableStateOf(PhoneMediaBrowseSelection()); private set
    val filter get() = selection.kind
    val facetFilter get() = selection.facets
    val libraryFilter get() = selection.libraryId
    val catalogSort get() = selection.sort
    var facets by mutableStateOf<MediaCatalogFacets?>(null); private set
    var facetsLoading by mutableStateOf(false); private set
    var facetsProblem by mutableStateOf<MediaProblem?>(null); private set
    var detail by mutableStateOf<MediaCatalogDetail.Complete?>(null); private set
    var technical by mutableStateOf<MediaTechnicalObservation?>(null); private set
    var detailLoading by mutableStateOf(false); private set
    var detailProblem by mutableStateOf<MediaProblem?>(null); private set
    var userStateBusy by mutableStateOf(false); private set
    var pendingUserState by mutableStateOf<MediaOperation?>(null); private set
    var userStateProblem by mutableStateOf<MediaProblem?>(null); private set
    var seasons by mutableStateOf<List<MediaCatalogSeason>>(emptyList()); private set
    var seasonsLoading by mutableStateOf(false); private set
    var seasonsProblem by mutableStateOf<MediaProblem?>(null); private set
    var seasonsCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var selectedSeason by mutableStateOf<String?>(null); private set
    var episodes by mutableStateOf<List<MediaCatalogEpisode>>(emptyList()); private set
    var episodesLoading by mutableStateOf(false); private set
    var episodesProblem by mutableStateOf<MediaProblem?>(null); private set
    var episodesCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var sourceRef by mutableStateOf<MediaCatalogRef?>(null); private set
    var variants by mutableStateOf<List<MediaCatalogVariant>>(emptyList()); private set
    var sourcesLoading by mutableStateOf(false); private set
    var sourcesRecovering by mutableStateOf(false); private set
    var sourcesProblem by mutableStateOf<MediaProblem?>(null); private set
    var sourcesCursor by mutableStateOf<MediaCatalogCursor?>(null); private set

    private var detailRef by mutableStateOf<MediaCatalogRef?>(null)
    private var episodeRevision = 0L
    private var detailCursor: MediaCatalogCursor? = null
    private var desiredSeason: String? = null
    private var resolvedEpisode: MediaCatalogEpisode? = null
    private var homeJob: Job? = null
    private val rowJobs = mutableMapOf<MediaCatalogRowId, Job>()
    private var rowProblems by mutableStateOf<Map<MediaCatalogRowId, MediaProblem>>(emptyMap())
    private var capabilityKnown = false
    private var retryCatalogPage = false
    private var replacingCatalog = false
    private var catalogAppending = false
    private var catalogRevision: String? = null
    // Every replacement gets a new identity. Returning to the exact same authorized
    // page restores its identity; moving between tabs is not a replacement read.
    private var nextCatalogGeneration = 0L
    private var catalogGeneration = 0L
    val filterReturnGeneration get() = catalogGeneration.takeIf {
        supported && !catalogInvalidated && (!catalogRefreshing || catalogAppending)
    }
    private var catalogJob: Job? = null
    private var facetsJob: Job? = null
    private data class CatalogPageCache(
        val items: List<MediaCatalogCard>, val cursor: MediaCatalogCursor?, val state: MediaCatalogPageState?,
        val problem: MediaProblem?, val revision: String?, val retryPage: Boolean, val replacing: Boolean, val stale: Boolean,
        val generation: Long,
    ) {
        // Invalidated rows and disk-only snapshots are displayable but cannot establish
        // the end of a query. A real empty READY page and a preparation cursor are valid.
        val needsFirstPage get() = state == null && cursor == null && items.isNotEmpty()
    }
    private data class CatalogKey(val root: PhoneMediaPage, val selection: PhoneMediaBrowseSelection)
    private var catalogRoot = PhoneMediaPage.HOME
    private val catalogPages = linkedMapOf<CatalogKey, CatalogPageCache>()

    fun previewFilterGeneration(page: MediaBrowsePage, query: PhoneMediaBrowseSelection): Long? {
        if (!supported || catalogInvalidated || page.collections) return null
        if (page.root == catalogRoot && query == selection) return filterReturnGeneration
        return catalogPages[CatalogKey(page.root, query)]?.takeUnless { it.needsFirstPage }?.generation
    }

    private class CatalogPreview(val key: CatalogKey, val owner: MediaSessionScope) {
        var items by mutableStateOf<List<MediaCatalogCard>>(emptyList())
        var result by mutableStateOf<MediaReadResult<MediaCatalogPage<MediaCatalogCard>>?>(null)
        var job: Job? = null
    }
    private var preview by mutableStateOf<CatalogPreview?>(null)
    private data class HubPage(
        val entries: List<MediaCatalogCollection>, val cursor: MediaCatalogCursor?,
        val problem: MediaProblem?, val retryReset: Boolean,
    )
    private val hubPages = mutableMapOf<MediaBrowsePage, HubPage>()
    private val hubKey get() = MediaBrowsePage(catalogRoot, libraryFilter, collections = true)
    private var hubPreview by mutableStateOf<List<MediaCatalogCollection>?>(null)
    private var hubPreviewJob: Job? = null
    private var searchJob: Job? = null
    private var peopleJob: Job? = null
    private var filesJob: Job? = null
    private var collectionsJob: Job? = null
    private var collectionHubJob: Job? = null
    private var retryHubReset = true
    var hubInitialized by mutableStateOf(false)
        private set
    private val visitedCollections = linkedMapOf<MediaCatalogCollectionRef, MediaCatalogCollection>()
    private var collectionWorksJob: Job? = null
    private var personWorksJob: Job? = null
    private var creditsJob: Job? = null
    private var detailJob: Job? = null
    private var technicalJob: Job? = null
    private var seasonsJob: Job? = null
    private var episodesJob: Job? = null
    private var sourcesJob: Job? = null
    private var sourceRecoveryJob: Job? = null
    // A scan applies to one source binding. A retry must never replay an
    // unrelated library's pending operation from a previously closed sheet.
    private val pendingSourceRecoveries = mutableMapOf<Pair<String, String>, MediaOperation>()
    private var sourcePanelRevision = 0L
    private var userStateJob: Job? = null
    private var variantsRef: MediaCatalogRef? = null

    init {
        localCache?.peekHome(repository.scope)?.let(::publishHome)
    }

    fun close() {
        cancelPreview()
        catalogPages.clear()
        hubPages.clear()
        refreshObserver?.cancel()
        refreshingTarget = null
        watch.close()
        rowJobs.values.forEach { it.cancel() }
        listOf(homeJob, catalogJob, facetsJob, searchJob, peopleJob, filesJob, collectionsJob, collectionHubJob, collectionWorksJob, personWorksJob, creditsJob, detailJob, technicalJob, seasonsJob, episodesJob, sourcesJob, sourceRecoveryJob, userStateJob).forEach { it?.cancel() }
    }

    /** A pull owns only reads for its page. A change of selection never retargets it. */
    fun refreshVisible(target: PhoneMediaRefreshTarget) {
        if (selection != target.selection || refreshingTarget == target) return
        refreshObserver?.cancel()
        refreshingTarget = target
        val needsHome = !supported || !capabilityKnown || home == null || home?.state == MediaCatalogHomeState.NO_LIBRARIES
        when {
            needsHome || target.page == PhoneMediaPage.HOME -> {
                if (!homeRefreshing) refreshHome(refreshCatalog = !target.collections)
                else if (supported && !target.collections && (!catalogRefreshing || catalogAppending)) loadCatalog(reset = true)
            }
            target.collections -> loadCollectionHub(reset = true, refresh = true)
            else -> {
                if (!catalogRefreshing || catalogAppending) loadCatalog(reset = true)
                loadFacets(reset = true)
            }
        }
        // The capability probe can start catalog reads after this callback returns.
        refreshObserver = scope.launch {
            try {
                if (needsHome || target.page == PhoneMediaPage.HOME) homeJob?.join()
                if (selection != target.selection) return@launch
                if (target.collections) {
                    if (needsHome && supported && canBrowseCollections && !hubInitialized) loadCollectionHub(reset = true)
                    collectionHubJob?.join()
                } else {
                    catalogJob?.join()
                    if (target.page != PhoneMediaPage.HOME) facetsJob?.join()
                }
            } finally {
                if (coroutineContext[Job]?.isActive == true && refreshingTarget == target) refreshingTarget = null
            }
        }
    }

    fun start(initialFilter: String, initialFacets: MediaCatalogFacetFilter = MediaCatalogFacetFilter()) {
        selection = selection.copy(kind = initialFilter.takeIf { it in setOf("all", "movie", "series", "video") } ?: "all", facets = initialFacets)
        refreshHome()
    }

    fun start(initialSelection: PhoneMediaBrowseSelection, root: PhoneMediaPage = PhoneMediaPage.HOME) {
        catalogRoot = root
        selection = initialSelection
        if (catalog.isEmpty()) {
            localCache?.peekCatalog(
                repository.scope,
                initialSelection.libraryId,
                initialSelection.kind,
                initialSelection.sort,
                initialSelection.cacheFilterKey(),
            )?.takeIf { it.isNotEmpty() }?.let { cached ->
                catalog = cached
                catalogLoading = false
                checking = false
            }
        }
        if (collectionHub.isEmpty()) {
            localCache?.peekCollections(repository.scope, initialSelection.libraryId)
                ?.takeIf { it.isNotEmpty() }?.let { cached ->
                    collectionHub = cached
                    hubInitialized = true
                }
        }
        refreshHome(refreshCatalog = true)
    }

    fun refreshHome() = refreshHome(refreshCatalog = catalog.isEmpty() || catalogStale)

    fun retryHome() {
        if (homeJob?.isActive == true) return
        val repeatList = !capabilityKnown || !supported || catalogStale ||
            (sameMediaFailure(homeProblem, catalogProblem) && !retryCatalogPage)
        refreshHome(refreshCatalog = repeatList && catalogJob?.isActive != true)
    }

    fun rowProblem(id: MediaCatalogRowId): MediaProblem? {
        rowProblems[id]?.let { return it }
        val row = home?.section(id) ?: return null
        return pageProblem(row.state, row.hasMore)
    }

    fun retryHomeRow(id: MediaCatalogRowId) {
        if (home == null || homeRefreshing || rowJobs[id]?.isActive == true) return
        rowJobs[id] = scope.launch {
            val result = repository.homeRow(id)
            coroutineContext.ensureActive()
            val current = home ?: return@launch
            if (result.scope != repository.scope) return@launch
            when (result) {
                is MediaReadResult.Success -> {
                    val row = result.value.retainAvailableItems(current.section(id), current.libraries.map { it.id }.toSet())
                    val updated = if (id == MediaCatalogRowId.HERO) current.copy(hero = row)
                        else current.copy(rows = current.rows.map { if (it.id == id) row else it })
                    home = updated
                    rowProblems = rowProblems - id
                    localCache?.putHome(repository, updated)
                }
                is MediaReadResult.Failure -> {
                    if (result.error.revokesResource()) rejectBrowse(result.error)
                    else rowProblems = rowProblems + (id to problem(result.error, "无法刷新此栏目"))
                }
            }
        }
    }

    fun retryStale() {
        if (!capabilityKnown) {
            if (homeJob?.isActive != true) refreshHome(refreshCatalog = true)
            return
        }
        if (homeStale && homeJob?.isActive != true) refreshHome(refreshCatalog = false)
        if (catalogStale && catalogJob?.isActive != true) loadCatalog(reset = true)
    }

    private suspend fun restoreCatalogSnapshot(expected: PhoneMediaBrowseSelection) {
        if (catalog.isNotEmpty()) return
        val snapshot = localCache?.getCatalog(repository, expected.libraryId, expected.kind,
            expected.sort, expected.cacheFilterKey()).orEmpty()
        coroutineContext.ensureActive()
        if (selection == expected && catalog.isEmpty() && snapshot.isNotEmpty()) {
            catalog = snapshot
            catalogLoading = false
            checking = false
        }
    }

    private fun clearBrowseCache() {
        catalogGeneration = ++nextCatalogGeneration
        cancelPreview()
        hubPages.clear()
        collectionHubJob?.cancel()
        catalogPages.clear()
        collectionHub = emptyList(); visitedCollections.clear(); hubInitialized = false
        collectionHubCursor = null; collectionHubProblem = null; collectionHubLoading = false
        localCache?.clearScope(repository.scope)
    }

    private fun revokeHome() {
        rowJobs.values.forEach { it.cancel() }
        rowProblems = emptyMap()
        watch.clear()
        catalogRevision = null
        replacingCatalog = false
        catalogJob?.cancel(); facetsJob?.cancel()
        collectionsJob?.cancel(); peopleJob?.cancel(); filesJob?.cancel(); searchJob?.cancel()
        catalogLoading = false; catalogRefreshing = false; facetsLoading = false
        searchLoading = false; peopleLoading = false; filesLoading = false; collectionsLoading = false
        facets = null; facetsProblem = null
        supported = false; capabilityKnown = false; closeDetail(); closePerson(); closeCollection()
        home = null; catalog = emptyList(); catalogCursor = null; catalogPageState = null
        homeStale = false; catalogStale = false; catalogProblem = null; retryCatalogPage = false
        searchResults = emptyList(); searchCursor = null
        people = emptyList(); peopleCursor = null; files = emptyList(); filesCursor = null
        collections = emptyList(); collectionsCursor = null
        clearBrowseCache()
    }

    private fun rejectBrowse(error: MediaFailure) {
        homeJob?.cancel(); homeRefreshing = false; checking = false
        revokeHome()
        homeProblem = problem(error, "无法加载影视中心")
    }

    private fun publishHome(value: MediaCatalogHome) {
        home = value
        if (value.capabilities["watchState"] == true) watch.seed(value) else watch.clear()
        supported = true
        checking = false
    }

    fun refreshHome(refreshCatalog: Boolean) {
        homeJob?.cancel()
        rowJobs.values.forEach { it.cancel() }
        val expectedSelection = selection
        if (home == null) {
            localCache?.peekHome(repository.scope)?.let(::publishHome)
        }
        checking = home == null; homeProblem = null; homeStale = false; homeRefreshing = true
        homeJob = scope.launch {
            try {
                if (home == null) {
                    localCache?.getHome(repository)?.let { cached ->
                        coroutineContext.ensureActive()
                        if (home == null) publishHome(cached)
                    }
                }
                // A transient capability probe failure must not discard the user's
                // last visible list. It cannot grant any server-side action.
                if (home != null && !capabilityKnown && refreshCatalog) restoreCatalogSnapshot(selection)
                if (!capabilityKnown && session.api.clientCapabilities().mediaLibraryVersion < 1) {
                    coroutineContext.ensureActive()
                    revokeHome()
                    checking = false
                    homeProblem = MediaProblem("影视中心暂不可用", "当前服务器尚未启用或暂时无法读取影视中心。", "重试")
                    return@launch
                }
                coroutineContext.ensureActive()
                val firstProbe = !capabilityKnown
                capabilityKnown = true
                supported = true
                // The list does not depend on the home projection. Read both in parallel.
                if (refreshCatalog && (firstProbe || selection == expectedSelection) &&
                    (!catalogRefreshing || catalogAppending)) loadCatalog(reset = true)
                val result = repository.home()
                coroutineContext.ensureActive()
                when (result) {
                    is MediaReadResult.Success -> if (result.scope == repository.scope) {
                        if (result.value.state == MediaCatalogHomeState.SERVICE_UNAVAILABLE && home != null) {
                            homeStale = true
                            checking = false
                            return@launch
                        }
                        if (result.value.state == MediaCatalogHomeState.RESTRICTED &&
                            result.value.hero?.items.isNullOrEmpty() && result.value.rows.none { it.items.isNotEmpty() || it.continuing.isNotEmpty() }) {
                            revokeHome()
                            checking = false
                            homeProblem = MediaProblem("当前看不到媒体内容", "请检查媒体库共享权限后重试。", "刷新")
                            return@launch
                        }
                        val allowed = result.value.libraries.mapTo(mutableSetOf()) { it.id }
                        if (result.value.state == MediaCatalogHomeState.NO_LIBRARIES ||
                            libraryFilter != null && libraryFilter !in allowed ||
                            home?.libraries?.any { it.id !in allowed } == true ||
                            catalog.any { it.ref.libraryId !in allowed }) {
                            catalogJob?.cancel(); catalogLoading = false; catalogRefreshing = false
                            clearBrowseCache()
                            watch.clear()
                            catalog = catalog.filter { it.ref.libraryId in allowed }
                            catalogCursor = null; catalogRevision = null; catalogPageState = null
                            catalogProblem = null; catalogStale = false; retryCatalogPage = false; replacingCatalog = false
                            facetsJob?.cancel(); facets = null; facetsLoading = false; facetsProblem = null
                            if (libraryFilter != null && libraryFilter !in allowed) {
                                selection = PhoneMediaBrowseSelection()
                                catalog = emptyList()
                                catalogProblem = null
                            }
                            if (allowed.isNotEmpty()) loadCatalog(reset = true)
                        }
                        rowProblems = emptyMap()
                        val merged = result.value.retainAvailableRows(home, watch.state.value.items)
                        publishHome(merged)
                        localCache?.putHome(repository, merged)
                        if (result.value.queryCapabilities?.facets != true) {
                            facetsJob?.cancel(); facets = null; facetsLoading = false; facetsProblem = null
                        } else if (facets == null && !facetsLoading && (libraryFilter == null || libraryFilter in allowed)) {
                            loadFacets(reset = true)
                        }
                    }
                    is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                        if (result.error.invalidatesVisibleData()) revokeHome()
                        checking = false
                        if (home == null) homeProblem = problem(result.error, "无法加载影视中心")
                        else homeStale = true
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                coroutineContext.ensureActive()
                if (error is ServiceException && error.status in setOf(401, 403)) revokeHome()
                checking = false
                if (home == null) homeProblem = MediaProblem("无法连接影视中心", "无法读取服务器能力，请检查连接或账号后重试。", "重试")
                else homeStale = true
            } finally {
                if (coroutineContext[Job]?.isActive == true) homeRefreshing = false
            }
        }
    }

    fun chooseFilter(value: String) {
        val next = value.takeIf { it in setOf("all", "movie", "series", "video") } ?: return
        chooseQuery(libraryFilter, next)
    }

    fun chooseLibrary(id: String?) {
        chooseQuery(id, filter)
    }

    fun chooseFacetFilter(value: MediaCatalogFacetFilter) {
        chooseSelection(selection.copy(facets = value))
    }

    fun chooseSort(value: MediaCatalogSort) {
        if (value !in phoneMediaCatalogSortOptions(filter, home?.queryCapabilities)) return
        chooseSelection(selection.copy(sort = value, direction = when (value) {
            MediaCatalogSort.TITLE -> MediaCatalogDirection.ASC
            MediaCatalogSort.RELEASED, MediaCatalogSort.RATING -> MediaCatalogDirection.DESC
            else -> null
        }))
    }

    fun chooseQuery(id: String?, kind: String) {
        if (kind !in setOf("all", "movie", "series", "video")) return
        chooseSelection(selection.copy(libraryId = id, kind = kind,
            sort = catalogSort.takeIf { it != MediaCatalogSort.UPDATED || kind == "series" } ?: MediaCatalogSort.NEWEST))
    }

    private fun cancelPreview() {
        preview?.job?.cancel()
        preview = null
        hubPreviewJob?.cancel()
        hubPreviewJob = null
        hubPreview = null
    }

    private fun canPreview(value: PhoneMediaBrowseSelection): Boolean {
        val libraries = home?.libraries ?: return false
        return supported && libraries.isNotEmpty() &&
            (value.libraryId == null || libraries.any { it.id == value.libraryId })
    }

    private fun cachedCards(value: PhoneMediaBrowseSelection) = localCache?.peekCatalog(
        repository.scope, value.libraryId, value.kind, value.sort, value.cacheFilterKey(),
    )

    private fun List<MediaCatalogCard>.authorizedFor(value: PhoneMediaBrowseSelection): List<MediaCatalogCard> {
        val allowed = home?.libraries?.mapTo(hashSetOf()) { it.id } ?: return emptyList()
        return filter { it.ref.libraryId in allowed && (value.libraryId == null || it.ref.libraryId == value.libraryId) }
    }

    /** Never changes the active selection, pagination cursor, search or facets. This object is
     * detached on a matching commit, so cancelling an old drag cannot cancel the promoted read. */
    fun previewBrowsePage(page: MediaBrowsePage?, query: PhoneMediaBrowseSelection?) {
        if (page == null || query == null || !canPreview(query) || page.root != catalogRoot) {
            cancelPreview()
            return
        }
        val key = CatalogKey(page.root, query)
        if (!page.collections && preview?.key == key) return
        cancelPreview()
        if (page.collections) {
            if (hubInitialized || page != hubKey || localCache == null) return
            hubPreviewJob = scope.launch {
                val cached = localCache.getCollections(repository, page.library)
                coroutineContext.ensureActive()
                if (page == hubKey && !hubInitialized && canPreview(query)) hubPreview = cached
            }
            return
        }
        if (query == selection || catalogPages[key]?.needsFirstPage == false || catalogRefreshing || homeRefreshing || !capabilityKnown) return
        val read = CatalogPreview(key, repository.scope)
        preview = read
        read.job = scope.launch {
            val disk = localCache?.getCatalog(repository, query.libraryId, query.kind, query.sort, query.cacheFilterKey())
            coroutineContext.ensureActive()
            if (repository.scope != read.owner || !canPreview(query)) return@launch
            read.items = disk.orEmpty().authorizedFor(query)
            val result = repository.catalog(query.query())
            coroutineContext.ensureActive()
            if (result.scope != read.owner || repository.scope != read.owner || !canPreview(query)) return@launch
            if (result is MediaReadResult.Failure && result.error.revokesResource()) {
                rejectBrowse(result.error)
                return@launch
            }
            read.result = result
        }
    }

    fun browseProjection(
        state: PhoneMediaHomeState, page: MediaBrowsePage, query: PhoneMediaBrowseSelection, expanded: Boolean,
    ): PhoneMediaHomeState {
        if (page.collections) {
            val allowed = home?.libraries.orEmpty().mapTo(hashSetOf()) { it.id }
            val entries = when {
                page != hubKey -> emptyList()
                hubInitialized -> collectionHub
                else -> hubPreview ?: localCache?.peekCollections(repository.scope, page.library) ?: collectionHub
            }.filter { it.ref.libraryId in allowed && (page.library == null || it.ref.libraryId == page.library) }
            return state.copy(collectionsSelected = true, selection = query, filtersExpanded = false,
                collectionsSection = MediaSection(entries, !hubInitialized || collectionHubLoading, collectionHubProblem))
        }
        if (query == selection && page.root == catalogRoot) return state.copy(collectionsSelected = false, filtersExpanded = expanded)
        val key = CatalogKey(page.root, query)
        val cached = catalogPages[key]
        val read = preview?.takeIf { it.key == key && it.owner == repository.scope }
        val result = read?.result
        val fresh = (result as? MediaReadResult.Success)?.value
        val error = (result as? MediaReadResult.Failure)?.error
        val entries = when {
            error?.invalidatesVisibleData() == true -> emptyList()
            fresh != null && (fresh.items.isNotEmpty() || fresh.state == MediaCatalogPageState.READY) -> fresh.items
            cached != null -> cached.items
            read != null && read.items.isNotEmpty() -> read.items
            else -> cachedCards(query).orEmpty()
        }.authorizedFor(query)
        val issue = cached?.problem ?: error?.let { problem(it, "无法加载影视列表") }
            ?: fresh?.let { pageProblem(it.state, it.nextCursor != null, it.stateReason) }
        return state.copy(selection = query, selectedCategory = query.kind, catalogSort = query.sort,
            catalog = MediaSection(catalogPosters(entries), cached == null && result == null, issue),
            catalogRefreshing = false, collectionsSelected = false, filtersExpanded = expanded,
            facets = facets.takeIf { query.libraryId == libraryFilter },
            facetsProblem = facetsProblem.takeIf { query.libraryId == libraryFilter },
            facetsLoading = query.libraryId != libraryFilter || facetsLoading)
    }

    private fun switchHub(next: MediaBrowsePage) {
        if (hubKey == next) return
        collectionHubJob?.cancel()
        if (hubInitialized && (!collectionHubLoading || collectionHubCursor != null)) {
            hubPages[hubKey] = HubPage(collectionHub, collectionHubCursor, collectionHubProblem, retryHubReset)
        }
        val saved = hubPages.remove(next)
        hubInitialized = saved != null
        collectionHub = saved?.entries.orEmpty()
        collectionHubCursor = saved?.cursor
        collectionHubProblem = saved?.problem
        retryHubReset = saved?.retryReset ?: true
        collectionHubLoading = false
    }

    fun chooseSelection(value: PhoneMediaBrowseSelection, root: PhoneMediaPage = catalogRoot) {
        if (selection == value && catalogRoot == root) return
        refreshObserver?.cancel()
        refreshingTarget = null
        val previousLibrary = libraryFilter
        val nextKey = CatalogKey(root, value)
        val promoted = preview?.takeIf { it.key == nextKey && it.owner == repository.scope && canPreview(value) }
        if (promoted != null) preview = null
        cancelPreview()
        catalogJob?.cancel()
        val previous = CatalogKey(catalogRoot, selection)
        val snapshot = if (catalog.isNotEmpty() || catalogPageState != null || catalogCursor != null || catalogProblem != null || catalogStale)
            CatalogPageCache(catalog, catalogCursor, catalogPageState, catalogProblem, catalogRevision,
                retryCatalogPage, replacingCatalog, catalogStale, catalogGeneration) else null
        if (snapshot != null) catalogPages[previous] = snapshot
        // Retain one live query per visited tab. Old filter variants are available in the disk cache.
        catalogPages.keys.removeAll { saved ->
            val old = saved.selection
            saved.root == root && old != value && old.libraryId == value.libraryId &&
                (root == PhoneMediaPage.LIBRARIES || root == PhoneMediaPage.CATEGORIES && old.kind == value.kind)
        }
        switchHub(MediaBrowsePage(root, value.libraryId, collections = true))
        selection = value
        catalogRoot = root
        val saved = catalogPages.remove(nextKey)
        catalogGeneration = saved?.generation ?: ++nextCatalogGeneration
        val cached = saved ?: snapshot?.takeIf {
            previous.selection == value && it.problem == null && !it.stale
        }
        val prepared = (promoted?.result as? MediaReadResult.Success)?.value
        val localMem = when {
            cached != null -> null
            prepared != null && (prepared.items.isNotEmpty() || prepared.state == MediaCatalogPageState.READY) ->
                prepared.items.authorizedFor(value)
            else -> promoted?.items?.takeIf { it.isNotEmpty() } ?: cachedCards(value)
        }
        catalog = cached?.items ?: localMem.orEmpty(); catalogCursor = cached?.cursor; catalogPageState = cached?.state
        catalogProblem = cached?.problem; catalogLoading = false
        catalogRefreshing = false; catalogStale = cached?.stale == true
        catalogRevision = cached?.revision
        retryCatalogPage = cached?.retryPage == true
        replacingCatalog = cached?.replacing == true
        if (cached == null || cached.needsFirstPage) {
            loadCatalogPage(reset = true, discardCurrent = cached == null && localMem == null, promoted = promoted)
        } else promoted?.job?.cancel()
        if (previousLibrary != value.libraryId) {
            facetsJob?.cancel(); facetsLoading = false; facets = null; facetsProblem = null
            loadFacets(reset = true)
        }
        if (searchedQuery.isNotBlank()) when (searchMode) {
            MediaSearchMode.WORKS -> loadSearch(reset = true, discardCurrent = true)
            MediaSearchMode.PEOPLE -> loadPeople(reset = true, discardCurrent = true)
            MediaSearchMode.FILES -> loadFiles(reset = true, discardCurrent = true)
            MediaSearchMode.COLLECTIONS -> loadCollections(reset = true, discardCurrent = true)
        }
    }

    fun loadFacets(reset: Boolean) {
        if (home?.queryCapabilities?.facets != true || facetsLoading) return
        val cursor = if (reset) null else facets?.nextCursor ?: return
        val expectedLibrary = libraryFilter
        facetsJob?.cancel(); facetsLoading = true; facetsProblem = null
        facetsJob = scope.launch {
            try {
                val result = repository.catalogFacets(MediaCatalogQuery(libraryId = expectedLibrary, limit = 100), cursor)
                coroutineContext.ensureActive()
                if (result.scope != repository.scope) return@launch
                when (result) {
                    is MediaReadResult.Success -> if (libraryFilter == expectedLibrary) {
                        facets = result.value
                        facetsProblem = pageProblem(result.value.state, result.value.nextCursor != null, result.value.stateReason)
                    }
                    is MediaReadResult.Failure -> if (libraryFilter == expectedLibrary) {
                        if (result.error.revokesResource()) {
                            rejectBrowse(result.error)
                            return@launch
                        }
                        if (result.error.invalidatesVisibleData()) facets = null
                        facetsProblem = problem(result.error, "无法读取筛选选项")
                    }
                }
            } finally {
                if (coroutineContext[Job]?.isActive == true && libraryFilter == expectedLibrary) facetsLoading = false
            }
        }
    }

    fun invalidateCatalog() {
        catalogGeneration = ++nextCatalogGeneration
        cancelPreview()
        hubPages.clear()
        catalogJob?.cancel()
        catalogLoading = false; catalogRefreshing = false; catalogRevision = null
        collectionHubJob?.cancel()
        hubInitialized = false
        collectionHubLoading = false
        collectionHubCursor = null
        visitedCollections.clear()
        catalogPages.clear()
        catalogCursor = null; catalogPageState = null
        retryCatalogPage = false; replacingCatalog = false; catalogProblem = null; catalogStale = false
        catalogInvalidated = true
    }

    fun refreshInvalidatedCatalog() {
        if (!catalogInvalidated) return
        catalogInvalidated = false
        loadCatalog(reset = true)
    }

    fun chooseSearchMode(mode: MediaSearchMode) {
        if (searchMode == mode) return
        searchMode = mode
        if (searchedQuery.isNotBlank()) when (mode) {
            MediaSearchMode.WORKS -> loadSearch(reset = true, discardCurrent = true)
            MediaSearchMode.PEOPLE -> loadPeople(reset = true, discardCurrent = true)
            MediaSearchMode.FILES -> loadFiles(reset = true, discardCurrent = true)
            MediaSearchMode.COLLECTIONS -> loadCollections(reset = true, discardCurrent = true)
        }
    }

    fun editSearch(value: String) {
        if (value.codePointCount(0, value.length) > 200 || value.toByteArray(Charsets.UTF_8).size > 800 || value.any(Char::isISOControl)) {
            searchProblem = MediaProblem("请输入有效片名", "最多 200 个字符，不要包含控制字符。")
            return
        }
        searchJob?.cancel(); peopleJob?.cancel(); filesJob?.cancel(); collectionsJob?.cancel()
        searchQuery = value; searchedQuery = ""; searchLoading = false; peopleLoading = false; filesLoading = false; collectionsLoading = false
        searchResults = emptyList(); searchCursor = null; searchProblem = null
        people = emptyList(); peopleCursor = null; peopleProblem = null
        files = emptyList(); filesCursor = null; filesProblem = null
        collections = emptyList(); collectionsCursor = null; collectionsProblem = null
    }

    fun submitSearch(value: String) {
        val query = value.trim()
        if (query.isEmpty()) {
            val issue = MediaProblem("请输入搜索内容", when (searchMode) {
                MediaSearchMode.PEOPLE -> "可搜索演员、导演或编剧姓名。"
                MediaSearchMode.FILES -> "可搜索媒体文件名。"
                MediaSearchMode.COLLECTIONS -> "可搜索合集名称。"
                MediaSearchMode.WORKS -> "可搜索作品标题或原名。"
            })
            when (searchMode) {
                MediaSearchMode.PEOPLE -> peopleProblem = issue
                MediaSearchMode.FILES -> filesProblem = issue
                MediaSearchMode.COLLECTIONS -> collectionsProblem = issue
                MediaSearchMode.WORKS -> searchProblem = issue
            }
            return
        }
        editSearch(query)
        searchedQuery = query
        when (searchMode) {
            MediaSearchMode.WORKS -> loadSearch(reset = true, discardCurrent = true)
            MediaSearchMode.PEOPLE -> loadPeople(reset = true, discardCurrent = true)
            MediaSearchMode.FILES -> loadFiles(reset = true, discardCurrent = true)
            MediaSearchMode.COLLECTIONS -> loadCollections(reset = true, discardCurrent = true)
        }
    }

    fun retrySearch() {
        if (searchedQuery.isBlank()) submitSearch(searchQuery)
        else when (searchMode) {
            MediaSearchMode.WORKS -> loadSearch(reset = !searchLoading && searchCursor == null)
            MediaSearchMode.PEOPLE -> loadPeople(reset = !peopleLoading && peopleCursor == null)
            MediaSearchMode.FILES -> loadFiles(reset = !filesLoading && filesCursor == null)
            MediaSearchMode.COLLECTIONS -> loadCollections(reset = !collectionsLoading && collectionsCursor == null)
        }
    }

    fun loadPeople(reset: Boolean, discardCurrent: Boolean = false) {
        if (!supported || searchedQuery.isBlank() || (!reset && (peopleLoading || peopleCursor == null))) return
        peopleJob?.cancel()
        val continuation = if (reset) null else peopleCursor
        if (discardCurrent) { people = emptyList(); peopleCursor = null }
        peopleLoading = true; peopleProblem = null
        val expectedQuery = searchedQuery
        val expectedLibrary = libraryFilter
        val expectedMode = searchMode
        peopleJob = scope.launch {
            val result = repository.searchPeople(expectedQuery, expectedLibrary, cursor = continuation)
            coroutineContext.ensureActive()
            if (searchedQuery != expectedQuery || libraryFilter != expectedLibrary || searchMode != expectedMode) return@launch
            when (result) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    people = (if (reset) page.items else people + page.items).distinctBy { "${it.ref.libraryId}/${it.ref.personId}" }
                    peopleCursor = page.nextCursor
                    peopleProblem = pageProblem(page.state, page.nextCursor != null)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesVisibleData()) { people = emptyList(); peopleCursor = null }
                    peopleProblem = problem(result.error, "无法搜索人物")
                }
            }
            coroutineContext.ensureActive(); peopleLoading = false
        }
    }

    fun loadCollections(reset: Boolean, discardCurrent: Boolean = false) {
        if (!supported || searchedQuery.isBlank() || (!reset && (collectionsLoading || collectionsCursor == null))) return
        collectionsJob?.cancel()
        val continuation = if (reset) null else collectionsCursor
        if (discardCurrent) { collections = emptyList(); collectionsCursor = null }
        collectionsLoading = true; collectionsProblem = null
        val expectedQuery = searchedQuery
        val expectedLibrary = libraryFilter
        val expectedMode = searchMode
        collectionsJob = scope.launch {
            val result = repository.searchCollections(expectedQuery, expectedLibrary, cursor = continuation)
            coroutineContext.ensureActive()
            if (searchedQuery != expectedQuery || libraryFilter != expectedLibrary || searchMode != expectedMode) return@launch
            when (result) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    collections = (if (reset) page.items else collections + page.items).distinctBy { "${it.ref.libraryId}/${it.ref.collectionId}" }
                    collectionsCursor = page.nextCursor
                    collectionsProblem = pageProblem(page.state, page.nextCursor != null)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesVisibleData()) { collections = emptyList(); collectionsCursor = null }
                    collectionsProblem = problem(result.error, "无法搜索合集")
                }
            }
            coroutineContext.ensureActive(); collectionsLoading = false
        }
    }

    /** Older servers expose NFO collections only through an exact search. Retain
     * that authorized result for this route, never infer membership from titles. */
    fun rememberCollection(value: MediaCatalogCollection) {
        visitedCollections[value.ref] = value
        if (libraryFilter == null || value.ref.libraryId == libraryFilter) {
            collectionHub = (collectionHub + value).distinctBy { it.ref }
        }
    }

    fun retryCollectionHub() {
        if (!supported) retryHome()
        else loadCollectionHub(reset = retryHubReset || collectionHubCursor == null)
    }

    fun loadCollectionHub(reset: Boolean, refresh: Boolean = false) = loadCollectionHubInternal(reset, refresh, staleRetried = false)

    private fun loadCollectionHubInternal(reset: Boolean, refresh: Boolean, staleRetried: Boolean) {
        if (!supported || (!reset && collectionHubCursor == null)) return
        if (collectionHubJob?.isActive == true) {
            if (!refresh || retryHubReset) return
            collectionHubJob?.cancel()
        }
        retryHubReset = reset
        val library = libraryFilter
        hubInitialized = true
        val query = MediaCatalogQuery(libraryId = library, limit = 40)
        val initialCursor = if (reset) null else collectionHubCursor
        val groups = linkedMapOf<MediaCatalogCollectionRef, Pair<String, MutableList<MediaCatalogCard>>>()
        fun add(ref: MediaCatalogCollectionRef, name: String, cards: List<MediaCatalogCard>) {
            if (library != null && ref.libraryId != library) return
            val bucket = groups.getOrPut(ref) { name to mutableListOf() }.second
            cards.forEach { card ->
                if (card.ref.libraryId == ref.libraryId && bucket.none { it.ref == card.ref }) bucket.add(card)
            }
        }
        fun snapshot() = groups.map { (ref, group) ->
            MediaCatalogCollection(ref, group.first, group.second.toList())
        }
        if (reset) {
            if (collectionHub.isEmpty()) collectionHub = localCache?.peekCollections(repository.scope, library).orEmpty()
        } else collectionHub.forEach { add(it.ref, it.name, it.preview) }
        visitedCollections.values.forEach { add(it.ref, it.name, it.preview) }
        collectionHubLoading = true
        collectionHubProblem = null
        collectionHubJob = scope.launch {
            try {
                if (reset && collectionHub.isEmpty()) {
                    val cached = localCache?.getCollections(repository, library)
                    coroutineContext.ensureActive()
                    if (libraryFilter != library) return@launch
                    if (!cached.isNullOrEmpty()) collectionHub = cached
                }
                var cursor = initialCursor
                var pages = 0
                do {
                    val result = repository.catalog(query, cursor = cursor)
                    coroutineContext.ensureActive()
                    if (libraryFilter != library || result.scope != repository.scope) return@launch
                    when (result) {
                        is MediaReadResult.Success -> {
                            val page = result.value
                            page.items.forEach { card ->
                                card.officialCollection?.let { add(it.ref, it.name, listOf(card)) }
                            }
                            cursor = page.nextCursor
                            collectionHubProblem = pageProblem(page.state, cursor != null, page.stateReason)
                            pages++
                        }
                        is MediaReadResult.Failure -> {
                            if (result.error.revokesResource()) {
                                rejectBrowse(result.error)
                                return@launch
                            }
                            if (result.error.invalidatesVisibleData()) {
                                visitedCollections.clear()
                                hubPages.clear()
                                collectionHub = emptyList()
                                collectionHubCursor = null
                                localCache?.putCollections(repository, library, emptyList())
                                retryHubReset = true
                                if (!staleRetried && result.error.kind in setOf(MediaFailureKind.CURSOR_STALE, MediaFailureKind.CURSOR_EXPIRED)) {
                                    collectionHubLoading = false
                                    loadCollectionHubInternal(reset = true, refresh = true, staleRetried = true)
                                    return@launch
                                }
                            } else if (pages > 0 && collectionHub.isEmpty()) {
                                collectionHub = snapshot()
                                collectionHubCursor = cursor
                                retryHubReset = false
                            }
                            collectionHubProblem = problem(result.error, "无法加载系列合集")
                            return@launch
                        }
                    }
                } while (cursor != null && pages < 3 && groups.size < 12 && collectionHubProblem == null)
                if (collectionHubProblem != null && collectionHub.isNotEmpty()) return@launch
                visitedCollections.values.forEach { add(it.ref, it.name, it.preview) }
                collectionHub = snapshot()
                collectionHubCursor = cursor
                retryHubReset = cursor == null
                if (reset) localCache?.putCollections(repository, library, collectionHub.filterNot { it.ref in visitedCollections })
            } finally {
                if (coroutineContext[Job]?.isActive == true && libraryFilter == library) collectionHubLoading = false
            }
        }
    }

    fun openCollection(ref: MediaCatalogCollectionRef, name: String) {
        collectionWorksJob?.cancel()
        collection = ref; collectionName = name
        collectionWorks = emptyList(); collectionWorksCursor = null; collectionWorksProblem = null
        loadCollectionWorks(reset = true)
    }

    fun closeCollection() {
        collectionWorksJob?.cancel()
        collection = null; collectionName = ""; collectionWorks = emptyList(); collectionWorksCursor = null; collectionWorksProblem = null; collectionWorksLoading = false
    }

    fun loadCollectionWorks(reset: Boolean, preserveExisting: Boolean = false) {
        val ref = collection ?: return
        if (!reset && (collectionWorksLoading || collectionWorksCursor == null)) return
        collectionWorksJob?.cancel()
        val cursor = if (reset) null else collectionWorksCursor
        if (reset && !preserveExisting) { collectionWorks = emptyList(); collectionWorksCursor = null }
        collectionWorksLoading = true; collectionWorksProblem = null
        collectionWorksJob = scope.launch {
            val result = repository.collectionWorks(ref, cursor = cursor)
            coroutineContext.ensureActive()
            if (collection != ref) return@launch
            when (result) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    collectionWorks = (if (reset) page.items else collectionWorks + page.items).distinctBy { key(it.ref) }
                    collectionWorksCursor = page.nextCursor
                    collectionWorksProblem = pageProblem(page.state, page.nextCursor != null)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesVisibleData()) {
                        collectionWorks = emptyList(); collectionWorksCursor = null
                        if (result.error.revokesResource()) {
                            // A suspended hub scan has its own copy of the visited groups.
                            collectionHubJob?.cancel(); collectionHubLoading = false
                            collectionsJob?.cancel(); collectionsLoading = false
                            visitedCollections.remove(ref)
                            hubPages.clear()
                            cancelPreview()
                            collectionHub = collectionHub.filterNot { it.ref == ref }
                            collections = collections.filterNot { it.ref == ref }
                            localCache?.invalidateCollection(repository.scope, ref)
                        }
                    }
                    collectionWorksProblem = problem(result.error, "无法加载合集作品")
                }
            }
            coroutineContext.ensureActive(); collectionWorksLoading = false
        }
    }

    fun loadFiles(reset: Boolean, discardCurrent: Boolean = false) {
        if (!supported || searchedQuery.isBlank() || (!reset && (filesLoading || filesCursor == null))) return
        filesJob?.cancel()
        val continuation = if (reset) null else filesCursor
        if (discardCurrent) { files = emptyList(); filesCursor = null }
        filesLoading = true; filesProblem = null
        val expectedQuery = searchedQuery
        val expectedLibrary = libraryFilter
        val expectedMode = searchMode
        filesJob = scope.launch {
            val result = repository.searchFiles(expectedQuery, expectedLibrary, cursor = continuation)
            coroutineContext.ensureActive()
            if (searchedQuery != expectedQuery || libraryFilter != expectedLibrary || searchMode != expectedMode) return@launch
            when (result) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    files = (if (reset) page.items else files + page.items).distinctBy { it.fileId }
                    filesCursor = page.nextCursor
                    filesProblem = pageProblem(page.state, page.nextCursor != null)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesVisibleData()) { files = emptyList(); filesCursor = null }
                    filesProblem = problem(result.error, "无法搜索文件")
                }
            }
            coroutineContext.ensureActive(); filesLoading = false
        }
    }

    fun openPerson(ref: MediaCatalogPersonRef, name: String) {
        personWorksJob?.cancel()
        person = ref; personName = name
        personWorks = emptyList(); personWorksCursor = null; personWorksProblem = null
        loadPersonWorks(reset = true)
    }

    fun closePerson() {
        personWorksJob?.cancel()
        person = null; personName = ""; personWorks = emptyList(); personWorksCursor = null; personWorksProblem = null
        personWorksLoading = false
    }

    fun openCredits() {
        creditsJob?.cancel()
        creditsLoading = false
        credits = detail?.detail?.credits?.items.orEmpty().distinctBy { it.personId }
        creditsCursor = detail?.detail?.credits?.nextCursor
        creditsProblem = null
        if (creditsCursor != null) loadCredits(reset = false)
    }

    fun closeCredits() {
        creditsJob?.cancel()
        credits = emptyList(); creditsCursor = null; creditsProblem = null; creditsLoading = false
    }

    fun loadCredits(reset: Boolean) {
        val ref = detailRef ?: return
        val revision = detail?.detail?.item?.revision ?: return
        if (!reset && (creditsLoading || creditsCursor == null)) return
        creditsJob?.cancel()
        val cursor = if (reset) null else creditsCursor
        if (reset) { credits = emptyList(); creditsCursor = null }
        creditsLoading = true; creditsProblem = null
        creditsJob = scope.launch {
            val response = repository.listItemCredits(ref.libraryId, ref.itemId, revision, limit = 50, cursor = cursor)
            coroutineContext.ensureActive()
            if (detailRef != ref) return@launch
            when (val result = response) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    credits = (if (reset) page.items else credits + page.items).distinctBy { it.personId }
                    creditsCursor = page.nextCursor
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesVisibleData()) { credits = emptyList(); creditsCursor = null }
                    creditsProblem = problem(result.error, "无法加载演职人员")
                }
            }
            coroutineContext.ensureActive(); creditsLoading = false
        }
    }

    fun loadPersonWorks(reset: Boolean, preserveExisting: Boolean = false) {
        val ref = person ?: return
        if (!reset && (personWorksLoading || personWorksCursor == null)) return
        personWorksJob?.cancel()
        val cursor = if (reset) null else personWorksCursor
        if (reset && !preserveExisting) { personWorks = emptyList(); personWorksCursor = null }
        personWorksLoading = true; personWorksProblem = null
        personWorksJob = scope.launch {
            val response = repository.personWorks(ref, cursor = cursor)
            coroutineContext.ensureActive()
            if (person != ref) return@launch
            when (val result = response) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    personWorks = (if (reset) page.items else personWorks + page.items).distinctBy { key(it.ref) }
                    personWorksCursor = page.nextCursor
                    personWorksProblem = pageProblem(page.state, page.nextCursor != null)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesVisibleData()) { personWorks = emptyList(); personWorksCursor = null }
                    personWorksProblem = problem(result.error, "无法加载人物作品")
                }
            }
            coroutineContext.ensureActive(); personWorksLoading = false
        }
    }

    fun loadSearch(reset: Boolean, discardCurrent: Boolean = false) {
        if (!supported || searchedQuery.isBlank() || (!reset && (searchLoading || searchCursor == null))) return
        searchJob?.cancel()
        val continuation = if (reset) null else searchCursor
        if (discardCurrent) { searchResults = emptyList(); searchCursor = null }
        searchLoading = true; searchProblem = null
        val expectedQuery = searchedQuery
        val expectedSelection = selection
        val expectedMode = searchMode
        val query = expectedSelection.query(expectedQuery).let { requested ->
            if (home?.queryCapabilities?.filters?.contains("searchSort") != true && requested.sort in setOf(MediaCatalogSort.ID, MediaCatalogSort.NEWEST, MediaCatalogSort.UPDATED))
                requested.copy(sort = MediaCatalogSort.ID, direction = null) else requested
        }
        searchJob = scope.launch {
            val result = repository.catalog(query, continuation)
            coroutineContext.ensureActive()
            if (searchedQuery != expectedQuery || selection != expectedSelection || searchMode != expectedMode) return@launch
            when (result) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    searchResults = (if (reset) page.items else searchResults + page.items).distinctBy { key(it.ref) }
                    searchCursor = page.nextCursor
                    searchProblem = pageProblem(page.state, page.nextCursor != null, page.stateReason)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesVisibleData()) { searchResults = emptyList(); searchCursor = null }
                    searchProblem = problem(result.error, "无法搜索影视")
                }
            }
            coroutineContext.ensureActive(); searchLoading = false
        }
    }

    fun retryCatalog() {
        if (homeStale && homeJob?.isActive != true) refreshHome(refreshCatalog = false)
        if (catalogJob?.isActive != true && supported) loadCatalog(reset = !retryCatalogPage)
    }

    fun loadCatalog(reset: Boolean, discardCurrent: Boolean = false) = loadCatalogPage(reset, discardCurrent, null, staleRetried = false)

    private fun loadCatalogPage(reset: Boolean, discardCurrent: Boolean, promoted: CatalogPreview?, staleRetried: Boolean = false) {
        if (!supported || (!reset && (catalogRefreshing || catalogLoading || catalogCursor == null))) return
        catalogJob?.cancel()
        val continuation = if (reset) null else catalogCursor
        val replace = reset || replacingCatalog
        if (replace) catalogGeneration = ++nextCatalogGeneration
        catalogAppending = !replace
        val expectedSelection = selection
        val filterKey = expectedSelection.cacheFilterKey()
        if (discardCurrent) {
            val memCached = localCache?.peekCatalog(repository.scope, expectedSelection.libraryId, expectedSelection.kind, expectedSelection.sort, filterKey)
            catalog = memCached.orEmpty()
            catalogCursor = null; catalogPageState = null
        }
        catalogRefreshing = true; catalogStale = false
        catalogLoading = !replace || (catalog.isEmpty() && catalogPageState == null); catalogProblem = null
        val query = expectedSelection.query()
        catalogJob = scope.launch {
            try {
                if (reset && promoted == null) restoreCatalogSnapshot(expectedSelection)
                if (promoted != null) {
                    try {
                        promoted.job?.join()
                    } finally {
                        promoted.job?.cancel()
                    }
                }
                val result = promoted?.result ?: repository.catalog(query, continuation)
                coroutineContext.ensureActive()
                if (selection != expectedSelection) return@launch
                when (result) {
                    is MediaReadResult.Success -> if (result.scope == repository.scope) {
                        val page = result.value
                        val issue = pageProblem(page.state, page.nextCursor != null, page.stateReason)
                        if (replace && issue != null && page.items.isEmpty() && catalog.isNotEmpty()) {
                            catalogProblem = issue
                            // A preparation cursor advances the new query, never the retained snapshot.
                            replacingCatalog = page.nextCursor != null && page.state in setOf(
                                MediaCatalogPageState.PREPARING, MediaCatalogPageState.DEFERRED)
                            retryCatalogPage = replacingCatalog
                            catalogCursor = page.nextCursor.takeIf { replacingCatalog }
                            return@launch
                        }
                        replacingCatalog = false
                        val keepTail = replace && page.nextCursor != null && page.revision == catalogRevision &&
                            catalog.size > page.items.size && page.items.isNotEmpty() &&
                            page.items.indices.all { catalog[it].ref == page.items[it].ref }
                        catalog = when {
                            keepTail -> page.items + catalog.drop(page.items.size)
                            replace -> page.items
                            else -> catalog + page.items
                        }.distinctBy { it.ref }
                        if (!keepTail) catalogCursor = page.nextCursor
                        if (replace) catalogRevision = page.revision
                        catalogPageState = page.state
                        retryCatalogPage = page.nextCursor != null && page.state in setOf(MediaCatalogPageState.PREPARING, MediaCatalogPageState.DEFERRED)
                        catalogProblem = issue
                        if (page.items.isNotEmpty()) checking = false
                        if (replace) {
                            localCache?.putCatalog(repository, expectedSelection.libraryId, expectedSelection.kind, expectedSelection.sort, filterKey, page.items)
                        }
                    }
                    is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                        if (result.error.revokesResource()) {
                            rejectBrowse(result.error)
                            return@launch
                        }
                        if (result.error.invalidatesVisibleData()) {
                            catalog = emptyList()
                            catalogCursor = null; catalogPageState = null; catalogRevision = null
                            catalogPages.keys.removeAll { it.selection == expectedSelection }
                            localCache?.putCatalog(repository, expectedSelection.libraryId, expectedSelection.kind,
                                expectedSelection.sort, filterKey, emptyList())
                            if (!staleRetried && result.error.kind in setOf(
                                    MediaFailureKind.CURSOR_STALE, MediaFailureKind.CURSOR_EXPIRED, MediaFailureKind.CONFLICT,
                                )) {
                                // Bounded 1-time silent refresh from page 1 when the server cursor rotated during filter/browse.
                                catalogLoading = false
                                catalogRefreshing = false
                                loadCatalogPage(reset = true, discardCurrent = true, promoted = null, staleRetried = true)
                                return@launch
                            }
                        }
                        retryCatalogPage = !reset && catalogCursor != null
                        if (!reset || catalog.isEmpty()) {
                            catalogProblem = problem(result.error, if (reset) "无法加载影视列表" else "下一页加载失败")
                        } else catalogStale = true
                    }
                }
            } finally {
                if (coroutineContext[Job]?.isActive == true && selection == expectedSelection) {
                    catalogLoading = false
                    catalogRefreshing = false
                }
            }
        }
    }

    suspend fun prepareMediaDownloads(onlySeason: Boolean): PhoneMediaDownloadProposal {
        val series = detailRef ?: throw OperationProblem("影视详情已变化，请重新打开")
        val card = detail?.card ?: throw OperationProblem("影视资料尚未加载完成")
        val poster = card.artwork?.let { runCatching { repository.artworkEndpoint(it) }.getOrNull() }
        val seasonId = if (onlySeason) selectedSeason ?: throw OperationProblem("请先选择要下载的季") else null
        val plan = when (val result = repository.downloadPlan(series, seasonId)) {
            is MediaReadResult.Success -> {
                check(result.scope == repository.scope) { throw kotlinx.coroutines.CancellationException("影视会话已切换") }
                result.value
            }
            is MediaReadResult.Failure -> throw OperationProblem(problem(result.error, "无法准备下载").message)
        }
        val episodeTitles = episodes.associate { it.ref.itemId to it.card.title.trim() }
        val choices = plan.items.distinctBy { "${it.itemId}/${it.editionId}/${it.variantId}/${it.bindingId}" }
            .sortedWith(compareBy<MediaDownloadPlanEntry> { it.seasonNumber ?: -1 }.thenBy { it.episodeNumber ?: -1 }).map { entry ->
            val request = io.github.kkwans.nasfilebrowser.download.MediaDownloadRequest(
                libraryId = series.libraryId, itemId = entry.itemId,
                editionId = entry.editionId, variantId = entry.variantId, bindingId = entry.bindingId,
                fileRevision = entry.fileRevision, identityEpoch = entry.identityEpoch,
                workId = plan.workId, workTitle = card.title, posterEndpoint = poster,
                seasonId = entry.seasonId, seasonNumber = entry.seasonNumber,
                episodeNumber = entry.episodeNumber,
            )
            val episodeLabel = entry.episodeNumber?.let { "第 $it 集" }
            val episodeTitle = episodeTitles[entry.itemId]?.takeIf { it.isNotBlank() && it != episodeLabel }
            val title = listOfNotNull(
                entry.seasonNumber?.takeIf { !onlySeason }?.let { if (it == 0L) "特别篇" else "第 $it 季" },
                episodeLabel, episodeTitle.takeIf { episodeLabel != null },
            ).joinToString(" · ").ifBlank { card.title }
            val knownVariant = variants.firstOrNull { variant ->
                variant.ref.libraryId == series.libraryId && variant.ref.itemId == entry.itemId &&
                    variant.editionId == entry.editionId && variant.variantId == entry.variantId && variant.bindingId == entry.bindingId &&
                    variant.fileRevision == entry.fileRevision && variant.identityEpoch == entry.identityEpoch
            }
            PhoneMediaDownloadChoice(request, title, entry.editionName.ifBlank { entry.displayName }, entry.size, knownVariant?.resolution)
        }
        checkOperation(choices.isNotEmpty()) { "所选范围没有可下载的片源" }
        return PhoneMediaDownloadProposal(card.title, choices)
    }

    fun openDetail(ref: MediaCatalogRef, restoreSeason: String?) {
        if (detailRef == ref && (detail != null || detailLoading)) return
        closeDetail()
        detailRef = ref; desiredSeason = restoreSeason
        val cached = localCache?.peekDetail(repository.scope, key(ref))
        detail = cached
        if (cached != null && cached.detail.item.kind == MediaItemKind.SERIES && restoreSeason != null) {
            localCache?.peekEpisodes(repository.scope, key(ref), restoreSeason)?.let { episodes = it }
        }
        loadDetail()
    }

    fun isCurrentDetail(ref: MediaCatalogRef?): Boolean = ref != null && detailRef == ref

    private fun clearSeasonData() {
        episodeRevision++
        episodesJob?.cancel()
        episodes = emptyList(); episodesCursor = null; episodesProblem = null; episodesLoading = false
        seasons = emptyList(); seasonsCursor = null; seasonsProblem = null; seasonsLoading = false
        selectedSeason = null; resolvedEpisode = null
    }

    private fun clearDetailContent() {
        technicalJob?.cancel(); seasonsJob?.cancel()
        closeSources(); closeCredits(); clearSeasonData()
        detail = null; technical = null; detailCursor = null; desiredSeason = null
        variants = emptyList(); variantsRef = null; sourcesCursor = null
    }

    private fun rejectDetail(ref: MediaCatalogRef, error: MediaFailure) {
        if (error.revokesResource()) localCache?.invalidateDetail(repository.scope, key(ref))
        clearDetailContent()
    }

    fun closeDetail() {
        detailJob?.cancel()
        resetUserStateWrite()
        clearDetailContent()
        detailRef = null; detailLoading = false; detailProblem = null
    }

    fun refreshSearch() {
        if (!supported || searchedQuery.isBlank()) return
        when (searchMode) {
            MediaSearchMode.WORKS -> loadSearch(reset = true, discardCurrent = false)
            MediaSearchMode.PEOPLE -> loadPeople(reset = true, discardCurrent = false)
            MediaSearchMode.FILES -> loadFiles(reset = true, discardCurrent = false)
            MediaSearchMode.COLLECTIONS -> loadCollections(reset = true, discardCurrent = false)
        }
    }

    fun loadDetail() {
        val ref = detailRef ?: return
        resolvedEpisode = null
        detailJob?.cancel(); detailLoading = detail == null; detailProblem = null
        val cursor = detailCursor
        detailJob = scope.launch {
            if (detail == null) {
                localCache?.getDetail(repository, key(ref))?.let { diskDetail ->
                    if (detailRef == ref && detail == null) {
                        detail = diskDetail
                        detailLoading = false
                    }
                }
            }
            val result = repository.catalogDetail(ref, cursor)
            coroutineContext.ensureActive()
            if (detailRef != ref) return@launch
            when (result) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) when (val value = result.value) {
                    is MediaCatalogDetail.Complete -> {
                        detail = value; detailCursor = null
                        localCache?.putDetail(repository, key(ref), value)
                        loadTechnical(ref)
                        if (value.card?.actions?.can(MediaCatalogAction.PLAY) == true) loadDetailSources(ref)
                        if (value.card?.userState != null) pendingUserState = repository.pendingUserStateOperation(ref)
                        if (value.detail.item.kind == MediaItemKind.SERIES && seasons.isEmpty()) loadSeasons(reset = true)
                    }
                    is MediaCatalogDetail.Partial -> {
                        detailCursor = value.nextCursor
                        if (detail == null) {
                            detailProblem = MediaProblem("详情尚未加载完成", "继续读取当前条目的影视资料。", "继续加载")
                        }
                    }
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesVisibleData()) {
                        resetUserStateWrite()
                        rejectDetail(ref, result.error)
                    }
                    if (detail == null || result.error.invalidatesVisibleData()) {
                        detailProblem = problem(result.error, "无法加载影视详情")
                    }
                }
            }
            coroutineContext.ensureActive(); detailLoading = false
        }
    }

    private fun resetUserStateWrite() {
        userStateJob?.cancel()
        userStateBusy = false
        pendingUserState = null
        userStateProblem = null
    }

    fun changeUserState(id: String, revision: Long?, favorite: Boolean? = null, watched: Boolean? = null) {
        val ref = detailRef?.takeIf { key(it) == id } ?: return
        val card = detail?.card ?: return
        if (userStateBusy || pendingUserState != null || revision == null || card.userState?.revision != revision) return
        if (favorite != null && !card.actions.can(MediaCatalogAction.FAVORITE) ||
            watched != null && !card.actions.can(MediaCatalogAction.MARK_WATCHED)) return
        val operation = repository.newOperation()
        submitUserState(ref, operation) { repository.updateUserState(operation, ref, revision, favorite, watched) }
    }

    fun retryUserState() {
        val ref = detailRef ?: return
        val pending = pendingUserState
        if (pending == null) {
            userStateProblem = null
            loadDetail()
        } else submitUserState(ref, pending) { repository.retryOperation(pending) }
    }

    private fun submitUserState(ref: MediaCatalogRef, operation: MediaOperation, submit: suspend () -> MediaWriteResult<Any>) {
        if (userStateBusy) return
        userStateBusy = true
        userStateProblem = null
        userStateJob = scope.launch {
            try {
                when (val result = submit()) {
                    is MediaWriteResult.Success -> {
                        pendingUserState = null
                        when (val fresh = repository.getUserState(ref)) {
                            is MediaReadResult.Success -> if (detailRef == ref) detail?.let { loaded ->
                                detail = loaded.copy(card = loaded.card?.copy(userState = fresh.value))
                                fun updated(cards: List<MediaCatalogCard>) = cards.map { if (it.ref == ref) it.copy(userState = fresh.value) else it }
                                catalog = updated(catalog); searchResults = updated(searchResults)
                                personWorks = updated(personWorks); collectionWorks = updated(collectionWorks)
                                if (loaded.detail.item.kind == MediaItemKind.SERIES && selectedSeason != null) {
                                    loadEpisodes(reset = true)
                                }
                            }
                            is MediaReadResult.Failure -> if (detailRef == ref && fresh.scope == repository.scope) {
                                if (fresh.error.invalidatesVisibleData()) {
                                    detailJob?.cancel(); detailLoading = false
                                    rejectDetail(ref, fresh.error)
                                    detailProblem = problem(fresh.error, "影视详情已变化")
                                }
                                userStateProblem = MediaProblem("操作已保存", "暂时无法刷新观看状态。", "刷新")
                            }
                        }
                        invalidateCatalog()
                        repository.forgetResolvedOperation(operation)
                    }
                    is MediaWriteResult.Failure -> {
                        val unknown = result.error.mutationMayHaveCommitted
                        pendingUserState = operation.takeIf { unknown }
                        userStateProblem = if (unknown) MediaProblem("结果尚待确认", "使用原操作确认，避免重复提交。", "确认")
                        else problem(result.error, "未能更新观看状态")
                        if (!unknown) {
                            repository.forgetResolvedOperation(operation)
                            if (result.error.invalidatesVisibleData()) loadDetail()
                        }
                    }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                pendingUserState = repository.pendingUserStateOperation(ref)
                userStateProblem = if (pendingUserState != null) MediaProblem("结果尚待确认", "使用原操作确认，避免重复提交。", "确认")
                else MediaProblem("未能更新观看状态", "请刷新详情后重试。", "刷新")
            } finally {
                if (detailRef == ref) userStateBusy = false
            }
        }
    }

    fun loadSeasons(reset: Boolean) {
        val ref = detailRef ?: return
        if (!reset && (seasonsLoading || seasonsCursor == null)) return
        seasonsJob?.cancel(); val cursor = if (reset) null else seasonsCursor
        if (reset) { seasons = emptyList(); seasonsCursor = null }
        seasonsLoading = true; seasonsProblem = null
        seasonsJob = scope.launch {
            val response = repository.seasons(ref, limit = 20, cursor = cursor)
            coroutineContext.ensureActive()
            if (detailRef != ref) return@launch
            when (val result = response) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    seasons = (if (reset) page.items else seasons + page.items).distinctBy { it.ref.itemId }
                    seasonsCursor = page.nextCursor; seasonsProblem = pageProblem(page.state, page.nextCursor != null)
                    val target = desiredSeason?.let { id -> seasons.firstOrNull { it.ref.itemId == id } }
                        ?: if (desiredSeason == null) seasons.firstOrNull() else null
                    if (target != null && selectedSeason != target.ref.itemId) selectSeason(target.ref.itemId)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesVisibleData()) {
                        clearSeasonData()
                        if (result.error.revokesResource()) localCache?.invalidateEpisodes(repository.scope, key(ref))
                    }
                    seasonsProblem = problem(result.error, "无法加载季列表")
                }
            }
            coroutineContext.ensureActive(); seasonsLoading = false
        }
    }

    fun selectSeason(id: String) {
        val season = seasons.firstOrNull { it.ref.itemId == id } ?: return
        episodeRevision++
        desiredSeason = id; selectedSeason = id
        resolvedEpisode = null
        episodesJob?.cancel()
        val cached = detailRef?.let { localCache?.peekEpisodes(repository.scope, key(it), id) }
        episodes = cached.orEmpty(); episodesCursor = null
        loadEpisodes(season, reset = true, preserveExisting = cached != null)
    }

    fun loadEpisodes(reset: Boolean) {
        val season = seasons.firstOrNull { it.ref.itemId == selectedSeason } ?: return
        loadEpisodes(season, reset, preserveExisting = !reset || episodes.isNotEmpty())
    }

    private fun loadEpisodes(season: MediaCatalogSeason, reset: Boolean, preserveExisting: Boolean = !reset || episodes.isNotEmpty()) {
        val ref = detailRef ?: return
        if (!reset && (episodesLoading || episodesCursor == null)) return
        episodesJob?.cancel(); val cursor = if (reset) null else episodesCursor
        if (reset && !preserveExisting) { episodes = emptyList(); episodesCursor = null }
        episodesLoading = !reset || episodes.isEmpty(); episodesProblem = null
        episodesJob = scope.launch {
            if (reset && episodes.isEmpty()) {
                localCache?.getEpisodes(repository, key(ref), season.ref.itemId)?.let { diskEpisodes ->
                    if (detailRef == ref && selectedSeason == season.ref.itemId && episodes.isEmpty() && diskEpisodes.isNotEmpty()) {
                        episodes = diskEpisodes
                        episodesLoading = false
                    }
                }
            }
            val response = repository.episodes(ref, season, limit = 20, cursor = cursor)
            coroutineContext.ensureActive()
            when (val result = response) {
                is MediaReadResult.Success -> if (result.scope == repository.scope && detailRef == ref && selectedSeason == season.ref.itemId) {
                    val page = result.value
                    episodes = (if (reset) page.items else episodes + page.items).distinctBy { key(it.ref) }
                    episodesCursor = page.nextCursor; episodesProblem = pageProblem(page.state, page.nextCursor != null)
                    if (reset) {
                        localCache?.putEpisodes(repository, key(ref), season.ref.itemId, page.items)
                    }
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope && detailRef == ref && selectedSeason == season.ref.itemId) {
                    if (result.error.invalidatesVisibleData()) {
                        episodeRevision++
                        episodes = emptyList(); episodesCursor = null; resolvedEpisode = null
                        if (result.error.revokesResource()) {
                            localCache?.invalidateEpisodes(repository.scope, key(ref), season.ref.itemId)
                            closeSources(); variants = emptyList(); variantsRef = null; sourcesCursor = null
                        }
                    }
                    if (episodes.isEmpty() || result.error.invalidatesVisibleData()) {
                        episodesProblem = problem(result.error, "无法加载剧集")
                    }
                }
            }
            coroutineContext.ensureActive(); episodesLoading = false
        }
    }

    fun episode(id: String): MediaCatalogEpisode? =
        episodes.firstOrNull { key(it.ref) == id } ?: resolvedEpisode?.takeIf { key(it.ref) == id }

    suspend fun findEpisode(seasonId: String, number: Int): PhoneEpisodeJumpLookup {
        resolvedEpisode = null
        if (number !in 1..9999) return PhoneEpisodeJumpLookup(null, MediaProblem("集数无效", "请输入 1–9999。", "重试"))
        val ref = detailRef ?: return PhoneEpisodeJumpLookup(null, MediaProblem("影视详情已变化", "请重新打开影视详情。", "重试"))
        val season = seasons.firstOrNull { it.ref.itemId == seasonId && it.series == ref }
            ?: return PhoneEpisodeJumpLookup(null, MediaProblem("季列表已变化", "请重新选择季后重试。", "重试"))
        if (selectedSeason != seasonId) return PhoneEpisodeJumpLookup(null, MediaProblem("当前季已变化", "请先选择目标季。", "重试"))
        var cursor: MediaCatalogCursor? = null
        val revision = ++episodeRevision
        repeat(100) {
            val response = repository.episodes(ref, season, limit = 100, cursor = cursor)
            coroutineContext.ensureActive()
            if (episodeRevision != revision || detailRef != ref || selectedSeason != seasonId)
                return PhoneEpisodeJumpLookup(null, MediaProblem("当前季已变化", "请重新选择目标季。", "重试"))
            when (val result = response) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    page.items.firstOrNull { it.episodeNumber == number.toLong() }?.let { episode ->
                        resolvedEpisode = episode
                        return PhoneEpisodeJumpLookup(episode, null)
                    }
                    val next = page.nextCursor ?: return PhoneEpisodeJumpLookup(null,
                        MediaProblem("未找到第 $number 集", "当前季没有这个集数，或该集尚未收录。", "重试"))
                    cursor = next
                } else return PhoneEpisodeJumpLookup(null, MediaProblem("登录状态已变化", "请重新打开影视详情。", "重试"))
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    return PhoneEpisodeJumpLookup(null, problem(result.error, "无法查找剧集"))
                } else return PhoneEpisodeJumpLookup(null, MediaProblem("登录状态已变化", "请重新打开影视详情。", "重试"))
            }
        }
        return PhoneEpisodeJumpLookup(null, MediaProblem("剧集列表过长", "暂时无法定位该集，请稍后重试。", "重试"))
    }

    private fun loadTechnical(ref: MediaCatalogRef) {
        technicalJob?.cancel()
        technicalJob = scope.launch {
            val response = repository.identification(ref)
            coroutineContext.ensureActive()
            when (val result = response) {
                is MediaReadResult.Success -> if (result.scope == repository.scope && detailRef == ref) {
                    technical = result.value.file?.technical
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope && detailRef == ref) {
                    technical = null
                }
            }
        }
    }

    private fun loadDetailSources(ref: MediaCatalogRef) {
        if (variantsRef == ref && !sourcesLoading) return
        loadSourcesFor(ref, reset = true)
    }

    fun retryPlayback() {
        val ref = detailRef ?: return
        loadSourcesFor(ref, reset = true)
    }

    fun preloadSources(ref: MediaCatalogRef) {
        loadSourcesFor(ref, reset = true)
    }

    fun sourcesFor(id: String): List<MediaCatalogVariant> = variants.takeIf { variantsRef?.let(::key) == id }.orEmpty()
    fun sourceProblem(id: String): MediaProblem? = sourcesProblem.takeIf { variantsRef?.let(::key) == id }
    fun loadingSourcesFor(id: String): Boolean = sourcesLoading && variantsRef?.let(::key) == id
    fun hasMoreSourcesFor(id: String): Boolean = variantsRef?.let(::key) == id && sourcesCursor != null

    fun openSources(ref: MediaCatalogRef) {
        if (sourceRef != ref) sourcePanelRevision++
        sourceRef = ref
        if (variantsRef != ref || !sourcesLoading && variants.isEmpty() || sourcesProblem != null) loadSourcesFor(ref, reset = true)
    }

    fun closeSources() {
        sourcePanelRevision++
        sourcesJob?.cancel(); sourceRef = null; sourcesProblem = null; sourcesLoading = false
    }

    fun recoverSource(id: String) {
        if (sourcesRecovering) return
        val ref = sourceRef ?: return
        val variant = variant(id)?.takeIf { it.ref == ref && variantsRef == ref } ?: return
        when (variant.recoveryAction) {
            "retry" -> loadSources(reset = true)
            "permission" -> sourcesProblem = MediaProblem("需要来源权限", "请联系媒体库所有者检查共享权限后重试。")
            "rescan" -> recoverScan(ref, variant.bindingId)
        }
    }

    private fun recoverScan(ref: MediaCatalogRef, bindingId: String) {
        val target = ref.libraryId to bindingId
        val revision = sourcePanelRevision
        fun current() = revision == sourcePanelRevision && sourceRef == ref && variantsRef == ref
        fun show(issue: MediaProblem) {
            if (current()) sourcesProblem = issue
        }
        val unconfirmed = MediaProblem("扫描结果尚待确认", "再次选择重新扫描以确认原操作。", "确认")
        sourcesRecovering = true
        sourcesProblem = null
        sourceRecoveryJob = scope.launch {
            try {
                val pending = pendingSourceRecoveries[target]
                val result = if (pending != null) {
                    repository.retryOperation(pending)
                } else {
                    val support = repository.scanSupport()
                    coroutineContext.ensureActive()
                    if (!current()) return@launch
                    if (support !is MediaReadResult.Success || !support.value.available) {
                        show(MediaProblem("暂时无法重新扫描", "服务器未提供可用的本地扫描能力。"))
                        return@launch
                    }
                    var cursor: String? = null
                    var binding: MediaLibrarySource? = null
                    do {
                        val page = repository.listSources(ref.libraryId, cursor = cursor)
                        coroutineContext.ensureActive()
                        if (!current() || page.scope != repository.scope) return@launch
                        when (page) {
                            is MediaReadResult.Success -> {
                                binding = page.value.items.firstOrNull { it.id == bindingId }
                                cursor = page.value.nextCursor
                            }
                            is MediaReadResult.Failure -> {
                                show(problem(page.error, "无法读取媒体库来源"))
                                return@launch
                            }
                        }
                    } while (cursor != null && binding == null)
                    val source = binding
                    if (source == null) {
                        show(MediaProblem("来源已变化", "请关闭片源面板并刷新影视详情。"))
                        return@launch
                    }
                    repository.startScan(repository.newOperation(), ref.libraryId, source.id,
                        source.revision, support.value.localRulesRevision)
                }
                coroutineContext.ensureActive()
                if (result.scope != repository.scope) return@launch
                if (result is MediaWriteResult.Failure && result.error.mutationMayHaveCommitted) {
                    pendingSourceRecoveries[target] = result.operation
                    show(unconfirmed)
                    return@launch
                }
                pendingSourceRecoveries.remove(target)
                repository.forgetResolvedOperation(result.operation)
                when (result) {
                    is MediaWriteResult.Success -> {
                        show(MediaProblem("已开始重新扫描", "扫描完成后请重新打开片源面板。"))
                        refreshHome()
                    }
                    is MediaWriteResult.Failure -> show(problem(result.error, "无法开始重新扫描"))
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                show(if (target in pendingSourceRecoveries) unconfirmed
                    else MediaProblem("无法开始重新扫描", "请检查连接后重试。"))
            } finally { sourcesRecovering = false }
        }
    }

    fun loadSources(reset: Boolean) {
        val ref = sourceRef ?: return
        loadSourcesFor(ref, reset)
    }
    private fun loadSourcesFor(ref: MediaCatalogRef, reset: Boolean) {
        if (!reset && (sourcesLoading || sourcesCursor == null)) return
        sourcesJob?.cancel(); val cursor = if (reset) null else sourcesCursor
        if (reset) { variants = emptyList(); sourcesCursor = null }
        variantsRef = ref
        sourcesLoading = true; sourcesProblem = null
        sourcesJob = scope.launch {
            val response = repository.playbackVariants(ref, limit = 20, cursor = cursor)
            coroutineContext.ensureActive()
            if (variantsRef != ref) return@launch
            when (val result = response) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    variants = (if (reset) result.value.items else variants + result.value.items).distinctBy(::variantKey)
                    sourcesCursor = result.value.nextCursor
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesVisibleData()) { variants = emptyList(); sourcesCursor = null }
                    sourcesProblem = problem(result.error, "无法加载片源")
                }
            }
            coroutineContext.ensureActive(); sourcesLoading = false
        }
    }

    fun variant(id: String): MediaCatalogVariant? = variants.firstOrNull { variantKey(it) == id }

    // Preserve existing default snapshots, but never alias genre and country with the same text.
    private fun PhoneMediaBrowseSelection.cacheFilterKey(): String =
        if (direction == null && !facets.active && watchState == null && identificationSource == null && !favorite) ""
        else scrollKey
}

private fun MediaCatalogHome.section(id: MediaCatalogRowId) =
    if (id == MediaCatalogRowId.HERO) hero else rows.firstOrNull { it.id == id }

private fun MediaCatalogHomeRow.waitingForData() = state in setOf(
    MediaCatalogPageState.DEFERRED, MediaCatalogPageState.PREPARING, MediaCatalogPageState.ERROR,
)

private fun MediaCatalogHomeRow.retainAvailableItems(previous: MediaCatalogHomeRow?, allowed: Set<String>) =
    if (waitingForData() && items.isEmpty() && previous != null)
        copy(items = previous.items.filter { it.ref.libraryId in allowed })
    else this

/** Missing or ready-but-empty rows are authoritative. Only explicit transient gaps can borrow old cards. */
internal fun MediaCatalogHome.retainAvailableRows(previous: MediaCatalogHome?, watching: List<MediaCatalogContinue>): MediaCatalogHome {
    if (previous == null || state == MediaCatalogHomeState.RESTRICTED || state == MediaCatalogHomeState.NO_LIBRARIES) return this
    val allowed = libraries.mapTo(mutableSetOf()) { it.id }
    return copy(
        hero = hero?.retainAvailableItems(previous.hero, allowed),
        rows = rows.map { row ->
            when {
                row.id == MediaCatalogRowId.CONTINUE && row.waitingForData() &&
                    row.continuing.isEmpty() && capabilities["watchState"] == true ->
                    row.copy(continuing = watching.filter { it.card.ref.libraryId in allowed })
                row.id == MediaCatalogRowId.RECENTLY_UPDATED_SERIES -> row.retainAvailableItems(previous.section(row.id), allowed)
                else -> row
            }
        },
    )
}

internal fun key(ref: MediaCatalogRef): String = "${ref.libraryId}/${ref.itemId}"
internal fun variantKey(value: MediaCatalogVariant): String = "${value.editionId}/${value.variantId}/${value.bindingId}"

private fun MediaFailure.revokesResource(): Boolean = kind == MediaFailureKind.AUTHENTICATION ||
    kind == MediaFailureKind.FORBIDDEN || kind == MediaFailureKind.NOT_FOUND

internal fun MediaFailure.invalidatesVisibleData(): Boolean = kind in setOf(
    MediaFailureKind.AUTHENTICATION, MediaFailureKind.FORBIDDEN, MediaFailureKind.NOT_FOUND,
    MediaFailureKind.CURSOR_STALE, MediaFailureKind.CURSOR_EXPIRED, MediaFailureKind.CONFLICT,
)

internal fun problem(error: MediaFailure, title: String): MediaProblem = MediaProblem(title, when (error.kind) {
    MediaFailureKind.AUTHENTICATION -> "登录状态已失效，请重新登录。"
    MediaFailureKind.FORBIDDEN, MediaFailureKind.NOT_FOUND -> "内容不存在或当前账号无权访问。"
    MediaFailureKind.CURSOR_STALE, MediaFailureKind.CURSOR_EXPIRED, MediaFailureKind.CONFLICT -> "列表已变化，请重新加载。"
    MediaFailureKind.NETWORK -> "连接失败，请检查网络后重试。"
    MediaFailureKind.RATE_LIMITED -> "请求过于频繁，请稍后重试。"
    MediaFailureKind.UPGRADE_REQUIRED -> "当前服务器尚未支持此全库查询，请升级服务器后重试。原筛选和排序已保留。"
    else -> "服务器暂时无法提供这些内容，请稍后重试。"
}, "重试", error.kind)

internal fun sameMediaFailure(home: MediaProblem?, list: MediaProblem?): Boolean =
    home?.failure != null && home.failure == list?.failure && when (home.failure) {
        MediaFailureKind.NETWORK, MediaFailureKind.SERVER, MediaFailureKind.UNAVAILABLE, MediaFailureKind.RATE_LIMITED -> true
        else -> false
    }

private fun pageProblem(state: MediaCatalogPageState, canContinue: Boolean, reason: String? = null): MediaProblem? = when (reason) {
    "source_checking" -> MediaProblem("部分片源尚待确认", "请检查来源连接或刷新来源后重试，当前还不能给出完整排序。", "重试")
    "projection_deferred" -> MediaProblem("资料检查尚未完成", "部分条目暂时无法在当前检查预算内完成读取，请稍后重试。", "重试")
    "snapshot_capacity_exceeded" -> MediaProblem("全库查询超过当前容量", "当前服务器无法完成这一范围的完整排序。请缩小媒体库范围；原条件已保留。", "重试")
    "snapshot_capacity_busy" -> MediaProblem("全库查询正在排队", "其他查询仍在准备，请稍后重试。", "重试")
    else -> when (state) {
    MediaCatalogPageState.PARTIAL -> if (canContinue) null else MediaProblem("列表尚未完成", "请稍后刷新。", "重试")
    MediaCatalogPageState.PREPARING -> MediaProblem("正在准备全库结果", "继续读取后将按当前条件显示完整顺序。", if (canContinue) "继续准备" else "重试")
    MediaCatalogPageState.DEFERRED -> MediaProblem("查询暂未完成", "服务器暂时无法完成当前范围，请稍后重试。", "重试")
    MediaCatalogPageState.UNSUPPORTED, MediaCatalogPageState.ERROR -> MediaProblem("列表暂不可用", "请稍后重试。", "重试")
    MediaCatalogPageState.READY -> null
    }
}
