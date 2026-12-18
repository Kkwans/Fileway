package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.download.MediaDownloadRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

/** In-memory results and cursors belong only to this session and query. */
internal class TvMediaRouteState(
    private val session: SessionContext,
    private val repository: MediaLibraryRepository,
    private val scope: CoroutineScope,
) {
    val watch = ContinueWatching(repository, scope)
    var accessRevision by mutableStateOf(0L); private set
    var checking by mutableStateOf(true); private set
    var homeRefreshing by mutableStateOf(false); private set
    var supported by mutableStateOf(false); private set
    var home by mutableStateOf<MediaCatalogHome?>(null); private set
    var homeRows by mutableStateOf<List<TvMediaHomeRowState<MediaCatalogCard>>>(emptyList()); private set
    var homeError by mutableStateOf<String?>(null); private set
    var filter by mutableStateOf("all"); private set
    var facetFilter by mutableStateOf(MediaCatalogFacetFilter()); private set
    var sort by mutableStateOf(MediaCatalogSort.NEWEST); private set
    var privateShelf by mutableStateOf<List<MediaCatalogCard>>(emptyList()); private set
    var favoriteBusy by mutableStateOf<MediaCatalogRef?>(null); private set
    var favoriteNotice by mutableStateOf<String?>(null); private set
    private var favoriteJob: Job? = null
    private val confirmedUserStates = androidx.compose.runtime.mutableStateMapOf<MediaCatalogRef, MediaCatalogUserState>()
    fun confirmedCard(card: MediaCatalogCard): MediaCatalogCard {
        val latest = confirmedUserStates[card.ref] ?: return card
        return if ((card.userState?.revision ?: -1L) < latest.revision) card.copy(userState = latest) else card
    }
    var catalog by mutableStateOf<List<MediaCatalogCard>>(emptyList()); private set
    var catalogLoading by mutableStateOf(false); private set
    var catalogError by mutableStateOf<String?>(null); private set
    var catalogCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    private val catalogBudget = LibraryPageBudget()
    val catalogPaused get() = catalogBudget.paused
    var searchQuery by mutableStateOf(""); private set
    var searchedQuery by mutableStateOf(""); private set
    var searchResults by mutableStateOf<List<MediaCatalogCard>>(emptyList()); private set
    var searchLoading by mutableStateOf(false); private set
    var searchError by mutableStateOf<String?>(null); private set
    var searchCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var searchMode by mutableStateOf(TvMediaSearchMode.WORKS); private set
    var people by mutableStateOf<List<MediaCatalogPerson>>(emptyList()); private set
    var peopleLoading by mutableStateOf(false); private set
    var peopleError by mutableStateOf<String?>(null); private set
    var peopleCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var files by mutableStateOf<List<MediaCatalogFileMatch>>(emptyList()); private set
    var filesLoading by mutableStateOf(false); private set
    var filesError by mutableStateOf<String?>(null); private set
    var filesCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var collections by mutableStateOf<List<MediaCatalogCollection>>(emptyList()); private set
    var collectionsLoading by mutableStateOf(false); private set
    var collectionsError by mutableStateOf<String?>(null); private set
    var collectionsCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var collectionRef by mutableStateOf<MediaCatalogCollectionRef?>(null); private set
    var collectionName by mutableStateOf(""); private set
    var collectionWorks by mutableStateOf<List<MediaCatalogCard>>(emptyList()); private set
    var collectionWorksLoading by mutableStateOf(false); private set
    var collectionWorksError by mutableStateOf<String?>(null); private set
    var collectionWorksCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    private var personPage: TvMediaPage.Person? = null
    var personProfile by mutableStateOf<TvCreditProfile?>(null); private set
    var personWorks by mutableStateOf<List<MediaCatalogCard>>(emptyList()); private set
    var personWorksLoading by mutableStateOf(false); private set
    var personWorksError by mutableStateOf<String?>(null); private set
    var personWorksCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var detail by mutableStateOf<MediaCatalogDetail.Complete?>(null); private set
    var technical by mutableStateOf<MediaTechnicalObservation?>(null); private set
    var detailLoading by mutableStateOf(false); private set
    var detailError by mutableStateOf<String?>(null); private set
    var userStateBusy by mutableStateOf(false); private set
    var userStateError by mutableStateOf<String?>(null); private set
    val userStatePending: Boolean get() = pendingUserState != null
    var credits by mutableStateOf<List<MediaCredit>>(emptyList()); private set
    var creditsCursor by mutableStateOf<String?>(null); private set
    var creditsLoading by mutableStateOf(false); private set
    var creditsError by mutableStateOf<String?>(null); private set
    var seasons by mutableStateOf<List<MediaCatalogSeason>>(emptyList()); private set
    var seasonsLoading by mutableStateOf(false); private set
    var seasonsCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var seasonsError by mutableStateOf<String?>(null); private set
    var selectedSeason by mutableStateOf<String?>(null); private set
    var episodes by mutableStateOf<List<MediaCatalogEpisode>>(emptyList()); private set
    var episodesLoading by mutableStateOf(false); private set
    var episodesCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var episodesError by mutableStateOf<String?>(null); private set
    var jumpedEpisodeId by mutableStateOf<String?>(null); private set
    var sourceRef by mutableStateOf<MediaCatalogRef?>(null); private set
    var variants by mutableStateOf<List<MediaCatalogVariant>>(emptyList()); private set
    var sourcesLoading by mutableStateOf(false); private set
    var sourcesRecovering by mutableStateOf(false); private set
    var sourcesCursor by mutableStateOf<MediaCatalogCursor?>(null); private set
    var sourcesError by mutableStateOf<String?>(null); private set

    private var ref: MediaCatalogRef? = null
    private var entryRef: MediaCatalogRef? = null
    private var resolveParents = false
    private var detailCursor: MediaCatalogCursor? = null
    private var desiredSeason: String? = null
    private var homeJob: Job? = null
    private val homeRowJobs = mutableMapOf<MediaCatalogRowId, Job>()
    private var capabilityKnown = false
    private var retryCatalogPage = false
    private var catalogJob: Job? = null
    private var searchJob: Job? = null
    private var peopleJob: Job? = null
    private var filesJob: Job? = null
    private var collectionsJob: Job? = null
    private var collectionWorksJob: Job? = null
    private var personWorksJob: Job? = null
    private var detailJob: Job? = null
    private var technicalJob: Job? = null
    private var creditsJob: Job? = null
    private var seasonsJob: Job? = null
    private var episodesJob: Job? = null
    private var sourcesJob: Job? = null
    private var sourceRecoveryJob: Job? = null
    private var pendingSourceRecovery: MediaOperation? = null
    private var pendingUserState: MediaOperation? = null
    private var userStateJob: Job? = null
    private var variantsRef: MediaCatalogRef? = null

    /** All requests are replaced by cancelling their owning Job. Some repository
     * paths finish in NonCancellable, so recheck the caller before any mutation. */
    private suspend fun <T> T.currentResult(): T {
        coroutineContext.ensureActive()
        return this
    }

    fun close() { watch.clear(); (listOf(homeJob, favoriteJob, catalogJob, searchJob, peopleJob, filesJob, collectionsJob, collectionWorksJob, personWorksJob, detailJob, technicalJob, creditsJob, seasonsJob, episodesJob, sourcesJob, sourceRecoveryJob, userStateJob) + homeRowJobs.values).forEach { it?.cancel() } }

    fun start(savedFilter: String, savedFacets: MediaCatalogFacetFilter = MediaCatalogFacetFilter()) {
        filter = savedFilter.takeIf { it in setOf("all", "movie", "series", "video") } ?: "all"
        facetFilter = savedFacets
        refreshHome()
    }

    private fun invalidateVisibleContent() {
        accessRevision++
        watch.clear()
        favoriteJob?.cancel()
        favoriteBusy = null
        favoriteNotice = null
        confirmedUserStates.clear()
        catalogJob?.cancel()
        catalogLoading = false
        catalogError = null
        catalog = emptyList()
        privateShelf = emptyList()
        catalogCursor = null
        catalogBudget.reset()
        homeRowJobs.values.forEach { it.cancel() }
        homeRowJobs.clear()
        homeRows = emptyList()
        home = null
        editSearch("")
        closePerson()
        closeCollection()
        closeDetail()
    }

    fun refreshHome() = requestHome(scanPoll = false)

    fun pollScanningHome() {
        if (tvCanPollScan(home?.state, homeRefreshing, catalogLoading)) requestHome(scanPoll = true)
    }

    private fun requestHome(scanPoll: Boolean) {
        val previousCatalogJob = catalogJob
        // A category change or continuation can finish while the home request is in flight.
        fun preserveCatalog(state: MediaCatalogHomeState?) = tvKeepScanningCatalog(
            scanPoll, state, catalogCursor != null, catalogPaused, catalogError != null, previousCatalogJob !== catalogJob,
        )
        homeJob?.cancel(); catalogJob?.cancel()
        homeRowJobs.values.forEach { it.cancel() }; homeRowJobs.clear()
        homeRows = homeRows.map { it.copy(loading = false) }
        checking = home == null; homeError = null; catalogLoading = false; homeRefreshing = true
        homeJob = scope.launch {
            try {
                if (!capabilityKnown && session.api.clientCapabilities().currentResult().mediaLibraryVersion < 1) {
                    checking = false; homeError = "服务器尚未启用影视中心，或当前无法读取。"; return@launch
                }
                capabilityKnown = true; supported = true
                // The initial hero and continue row own the first request. Avoid competing with
                // a full catalogue scan on a high-latency server until those rows are available.
                val startedAt = android.os.SystemClock.elapsedRealtime()
                val initial = repository.home().currentResult()
                // A slow cold read may cross the transport header deadline on a spinning-disk NAS.
                // Retry only once and only for a network failure, never auth or a write.
                val retryCold = initial is MediaReadResult.Failure && initial.scope == repository.scope &&
                    home == null && initial.error.kind == MediaFailureKind.NETWORK &&
                    android.os.SystemClock.elapsedRealtime() - startedAt >= 10_000L
                val homeRead = if (retryCold) repository.home().currentResult() else initial
                when (val result = homeRead) {
                    is MediaReadResult.Success -> if (result.scope == repository.scope) {
                        val snapshot = result.value
                        val before = home?.libraries.orEmpty().filterNot { it.archived }.mapTo(mutableSetOf()) { it.id }
                        val visible = snapshot.libraries.filterNot { it.archived }.mapTo(mutableSetOf()) { it.id }
                        val accessChanged = tvLibraryAccessChanged(before, visible, snapshot.state)
                        if (accessChanged) invalidateVisibleContent()
                        val readable = tvHasCatalogContent(snapshot.state)
                        home = if (readable) snapshot else snapshot.copy(hero = null, rows = emptyList())
                        if (readable) {
                            syncHomeRows(snapshot.rows)
                            watch.seed(snapshot)
                        }
                        checking = false
                        supported = true
                        if (readable && !catalogLoading && (accessChanged || !preserveCatalog(snapshot.state))) loadCatalog(true)
                    }
                    is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                        if (result.error.invalidatesTvData()) {
                            invalidateVisibleContent()
                            supported = false
                        }
                        checking = false; homeError = tvMediaFailure(result.error)
                        if (supported && !catalogLoading && catalog.isEmpty() && !preserveCatalog(home?.state)) loadCatalog(true)
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { coroutineContext.ensureActive(); checking = false; homeError = "无法读取服务器能力，请检查连接后重试。" }
            finally { if (isActive) homeRefreshing = false }
        }
    }

    private fun syncHomeRows(rows: List<MediaCatalogHomeRow>) {
        val synced = syncTvMediaHomeRows(homeRows, rows.mapNotNull(::rowState))
        homeRowJobs.keys.retainAll(synced.map { it.rowId }.toSet())
        homeRows = synced
    }

    fun loadFavorites(append: Boolean = false) {
        if (!supported || !tvHasCatalogContent(home?.state)) return
        if (homeRows.none { it.rowId == MediaCatalogRowId.FAVORITES }) {
            if (append) return
            homeRows = homeRows + TvMediaHomeRowState(MediaCatalogRowId.FAVORITES, emptyList())
        }
        loadHomeRow(MediaCatalogRowId.FAVORITES, append)
    }

    fun retryHomeRow(rowId: MediaCatalogRowId) {
        homeRows.firstOrNull { it.rowId == rowId }?.let { loadHomeRow(rowId, it.retryAppend) }
    }

    fun loadHomeRow(rowId: MediaCatalogRowId, append: Boolean) {
        if (!supported) return
        val current = homeRows.firstOrNull { it.rowId == rowId } ?: return
        if (current.loading || (append && current.cursor == null)) return
        homeRowJobs[rowId]?.cancel()
        val cursor = if (append) current.cursor else null
        updateHomeRow(rowId) { it.copy(loading = true, error = null, retryAppend = false) }
        homeRowJobs[rowId] = scope.launch {
            when (val result = repository.homeRow(rowId, cursor).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val incoming = rowState(result.value) ?: return@launch
                    updateHomeRow(rowId) { latest ->
                        if (append && incoming.items.isEmpty() && incoming.error != null) {
                            latest.copy(loading = false, error = incoming.error, retryAppend = true)
                        } else if (!append && incoming.items.isEmpty() && incoming.error != null && latest.items.isNotEmpty()) {
                            latest.copy(cursor = incoming.cursor, hasMore = incoming.hasMore,
                                loading = false, error = incoming.error, retryAppend = false)
                        } else mergeTvMediaHomeRow(latest, incoming, append) { tvMediaKey(it.ref) }
                    }
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesTvData()) {
                        if (result.error.kind in setOf(MediaFailureKind.CURSOR_STALE, MediaFailureKind.CURSOR_EXPIRED, MediaFailureKind.CONFLICT)) {
                            updateHomeRow(rowId) { it.copy(cursor = null, hasMore = false, loading = false,
                                error = tvMediaFailure(result.error), retryAppend = false) }
                        } else homeRows = homeRows.filterNot { it.rowId == rowId }
                    } else updateHomeRow(rowId) { it.copy(loading = false,
                        error = tvMediaFailure(result.error), retryAppend = append) }
                }
            }
            coroutineContext.ensureActive()
            updateHomeRow(rowId) { it.copy(loading = false) }
        }
    }

    private fun updateHomeRow(rowId: MediaCatalogRowId, transform: (TvMediaHomeRowState<MediaCatalogCard>) -> TvMediaHomeRowState<MediaCatalogCard>) {
        homeRows = homeRows.map { if (it.rowId == rowId) transform(it) else it }
    }

    private fun rowState(row: MediaCatalogHomeRow): TvMediaHomeRowState<MediaCatalogCard>? {
        if (row.id != MediaCatalogRowId.FAVORITES) return tvMediaHomeRowState(row)
        return TvMediaHomeRowState(row.id, row.items, row.nextCursor, row.hasMore,
            error = tvPageError(row.state, row.hasMore))
    }

    fun selectSort(value: String) {
        if (value == sort.name || tvSortOptions(home?.queryCapabilities).none { it.id == value }) return
        sort = MediaCatalogSort.valueOf(value)
        loadCatalog(true, discardCurrent = true)
    }

    fun selectFilter(value: String) {
        if (tvLibraryCategories.none { it.id == value } || value == filter) return
        filter = value; loadCatalog(true, discardCurrent = true)
        if (searchedQuery.isNotBlank()) when (searchMode) {
            TvMediaSearchMode.WORKS -> loadSearch(true, discardCurrent = true)
            TvMediaSearchMode.PEOPLE -> loadPeople(true, discardCurrent = true)
            TvMediaSearchMode.FILES -> loadFiles(true, discardCurrent = true)
            TvMediaSearchMode.COLLECTIONS -> loadCollections(true, discardCurrent = true)
        }
    }

    fun selectFacetFilter(value: MediaCatalogFacetFilter) {
        if (value == facetFilter) return
        facetFilter = value
        loadCatalog(true, discardCurrent = true)
        if (searchedQuery.isNotBlank() && searchMode == TvMediaSearchMode.WORKS) {
            loadSearch(true, discardCurrent = true)
        }
    }

    fun chooseSearchMode(mode: TvMediaSearchMode) {
        if (searchMode == mode) return
        searchJob?.cancel(); peopleJob?.cancel(); filesJob?.cancel(); collectionsJob?.cancel()
        searchLoading = false; peopleLoading = false; filesLoading = false; collectionsLoading = false
        searchMode = mode
        if (searchedQuery.isNotBlank()) when (mode) {
            TvMediaSearchMode.WORKS -> loadSearch(true, discardCurrent = true)
            TvMediaSearchMode.PEOPLE -> loadPeople(true, discardCurrent = true)
            TvMediaSearchMode.FILES -> loadFiles(true, discardCurrent = true)
            TvMediaSearchMode.COLLECTIONS -> loadCollections(true, discardCurrent = true)
        }
    }

    fun editSearch(value: String) {
        if (value.codePointCount(0, value.length) > 200 || value.toByteArray(Charsets.UTF_8).size > 800 || value.any(Char::isISOControl)) {
            searchError = "请输入有效搜索内容，最多 200 个字符。"
            return
        }
        searchJob?.cancel(); peopleJob?.cancel(); filesJob?.cancel(); collectionsJob?.cancel()
        searchQuery = value; searchedQuery = ""; searchLoading = false; peopleLoading = false; filesLoading = false; collectionsLoading = false
        searchResults = emptyList(); searchCursor = null; searchError = null
        people = emptyList(); peopleCursor = null; peopleError = null
        files = emptyList(); filesCursor = null; filesError = null
        collections = emptyList(); collectionsCursor = null; collectionsError = null
    }

    fun submitSearch(value: String) {
        val query = value.trim()
        if (query.isEmpty()) {
            searchError = when (searchMode) {
                TvMediaSearchMode.PEOPLE -> "请输入演员、导演或编剧姓名。"
                TvMediaSearchMode.FILES -> "请输入媒体文件名。"
                TvMediaSearchMode.COLLECTIONS -> "请输入合集名称。"
                TvMediaSearchMode.WORKS -> "请输入作品标题或原名。"
            }
            return
        }
        editSearch(query); searchedQuery = query
        when (searchMode) {
            TvMediaSearchMode.WORKS -> loadSearch(true, discardCurrent = true)
            TvMediaSearchMode.PEOPLE -> loadPeople(true, discardCurrent = true)
            TvMediaSearchMode.FILES -> loadFiles(true, discardCurrent = true)
            TvMediaSearchMode.COLLECTIONS -> loadCollections(true, discardCurrent = true)
        }
    }

    fun retrySearch() {
        if (searchedQuery.isBlank()) submitSearch(searchQuery)
        else when (searchMode) {
            TvMediaSearchMode.WORKS -> loadSearch(reset = !searchLoading && searchCursor == null)
            TvMediaSearchMode.PEOPLE -> loadPeople(reset = !peopleLoading && peopleCursor == null)
            TvMediaSearchMode.FILES -> loadFiles(reset = !filesLoading && filesCursor == null)
            TvMediaSearchMode.COLLECTIONS -> loadCollections(reset = !collectionsLoading && collectionsCursor == null)
        }
    }

    fun loadPeople(reset: Boolean, discardCurrent: Boolean = false) {
        if (!supported || searchedQuery.isBlank() || (!reset && (peopleLoading || peopleCursor == null))) return
        peopleJob?.cancel()
        val cursor = if (reset) null else peopleCursor
        if (discardCurrent) { people = emptyList(); peopleCursor = null }
        peopleLoading = true; peopleError = null
        peopleJob = scope.launch {
            when (val result = repository.searchPeople(searchedQuery, cursor = cursor).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    people = (if (reset) page.items else people + page.items).distinctBy { "${it.ref.libraryId}/${it.ref.personId}" }
                    peopleCursor = page.nextCursor; peopleError = tvPageError(page.state, page.nextCursor != null)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesTvData()) { people = emptyList(); peopleCursor = null }
                    peopleError = tvMediaFailure(result.error)
                }
            }
            coroutineContext.ensureActive(); peopleLoading = false
        }
    }

    fun loadCollections(reset: Boolean, discardCurrent: Boolean = false) {
        if (!supported || searchedQuery.isBlank() || (!reset && (collectionsLoading || collectionsCursor == null))) return
        collectionsJob?.cancel()
        val cursor = if (reset) null else collectionsCursor
        if (discardCurrent) { collections = emptyList(); collectionsCursor = null }
        collectionsLoading = true; collectionsError = null
        collectionsJob = scope.launch {
            when (val result = repository.searchCollections(searchedQuery, cursor = cursor).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    collections = (if (reset) page.items else collections + page.items).distinctBy { "${it.ref.libraryId}/${it.ref.collectionId}" }
                    collectionsCursor = page.nextCursor; collectionsError = tvPageError(page.state, page.nextCursor != null)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesTvData()) { collections = emptyList(); collectionsCursor = null }
                    collectionsError = tvMediaFailure(result.error)
                }
            }
            coroutineContext.ensureActive(); collectionsLoading = false
        }
    }

    fun openCollection(ref: MediaCatalogCollectionRef, name: String) {
        collectionWorksJob?.cancel()
        collectionRef = ref; collectionName = name
        collectionWorks = emptyList(); collectionWorksCursor = null; collectionWorksError = null
        loadCollectionWorks(true)
    }

    fun closeCollection() {
        collectionWorksJob?.cancel()
        collectionWorksLoading = false
        collectionRef = null; collectionName = ""; collectionWorks = emptyList(); collectionWorksCursor = null; collectionWorksError = null
    }

    fun loadCollectionWorks(reset: Boolean) {
        val item = collectionRef ?: return
        if (!reset && (collectionWorksLoading || collectionWorksCursor == null)) return
        collectionWorksJob?.cancel(); val cursor = if (reset) null else collectionWorksCursor
        if (reset) { collectionWorks = emptyList(); collectionWorksCursor = null }
        collectionWorksLoading = true; collectionWorksError = null
        collectionWorksJob = scope.launch {
            when (val result = repository.collectionWorks(item, cursor = cursor).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    collectionWorks = (if (reset) page.items else collectionWorks + page.items).distinctBy { tvMediaKey(it.ref) }
                    collectionWorksCursor = page.nextCursor; collectionWorksError = tvPageError(page.state, page.nextCursor != null)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesTvData()) { collectionWorks = emptyList(); collectionWorksCursor = null }
                    collectionWorksError = tvMediaFailure(result.error)
                }
            }
            coroutineContext.ensureActive(); collectionWorksLoading = false
        }
    }

    fun loadFiles(reset: Boolean, discardCurrent: Boolean = false) {
        if (!supported || searchedQuery.isBlank() || (!reset && (filesLoading || filesCursor == null))) return
        filesJob?.cancel()
        val cursor = if (reset) null else filesCursor
        if (discardCurrent) { files = emptyList(); filesCursor = null }
        filesLoading = true; filesError = null
        filesJob = scope.launch {
            when (val result = repository.searchFiles(searchedQuery, cursor = cursor).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    files = (if (reset) page.items else files + page.items).distinctBy { it.fileId }
                    filesCursor = page.nextCursor; filesError = tvPageError(page.state, page.nextCursor != null)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesTvData()) { files = emptyList(); filesCursor = null }
                    filesError = tvMediaFailure(result.error)
                }
            }
            coroutineContext.ensureActive(); filesLoading = false
        }
    }

    fun creditPerson(personId: String, allCredits: Boolean): TvMediaPage.Person? {
        val work = ref ?: return null
        val item = detail?.detail ?: return null
        if (work.scope != repository.scope || work.itemId != item.item.id || work.libraryId != item.item.libraryId) return null
        val rows = if (allCredits) credits else item.credits.items
        val ids = rows.filter { it.personId == personId }.mapTo(mutableSetOf()) { it.id }
        if (ids.isEmpty()) return null
        return TvMediaPage.Person(MediaCatalogPersonRef(work.libraryId, personId),
            TvPersonOrigin(work, item.item.revision, ids))
    }

    /** Called before closeDetail so the live, already authorized credit can seed the header. */
    fun openPerson(page: TvMediaPage.Person) {
        if (personPage == page) return
        closePerson()
        personPage = page
        val origin = page.origin
        val profile = if (origin != null && origin.work == ref) {
            detail?.detail?.let {
                tvVerifiedProfile(page.ref, it.item, origin.work.itemId, origin.revision, origin.creditIds, it.credits.items + credits)
            }
        } else null
        loadPersonWorks(true, profile)
    }

    fun closePerson() {
        personWorksJob?.cancel()
        personWorksLoading = false
        personPage = null; personProfile = null
        personWorks = emptyList(); personWorksCursor = null; personWorksError = null
    }

    fun loadPersonWorks(reset: Boolean, initialProfile: TvCreditProfile? = null) {
        val target = personPage ?: return
        val item = target.ref
        if (!reset && (personWorksLoading || personWorksCursor == null)) return
        personWorksJob?.cancel(); val cursor = if (reset) null else personWorksCursor
        if (reset) { personWorks = emptyList(); personWorksCursor = null }
        personWorksLoading = true; personWorksError = null
        personWorksJob = scope.launch {
            fun failed(error: MediaFailure) {
                if (error.invalidatesTvData()) {
                    personProfile = null
                    personWorks = emptyList()
                    personWorksCursor = null
                    if (people.any { it.ref == item }) {
                        peopleJob?.cancel()
                        peopleLoading = false
                        people = people.filterNot { it.ref == item }
                    }
                }
                personWorksError = tvPersonError(error.kind) ?: tvMediaFailure(error)
            }
            try {
                val origin = target.origin
                val useWorks = tvUsesPersonWorks(item.personId, origin != null)
                var profile = initialProfile ?: personProfile
                if (origin == null && profile == null) {
                    profile = people.firstOrNull { it.ref == item }?.let {
                        TvCreditProfile(it.ref.personId, it.name, it.roles.distinct(), it.portraitEndpoint)
                    }
                }
                if (origin != null && (!useWorks || profile == null)) {
                    // A per-work ID is not a provider person ID. Never search by name, scan
                    // other libraries, or turn a failed personWorks response into a fallback.
                    when (val proof = repository.verifyTvPersonOrigin(item, origin).currentResult()) {
                        is MediaReadResult.Failure -> { failed(proof.error); return@launch }
                        is MediaReadResult.Success -> {
                            profile = proof.value.profile
                            if (!useWorks) {
                                personProfile = profile
                                personWorks = listOfNotNull(proof.value.card)
                                return@launch
                            }
                        }
                    }
                }
                val result = repository.personWorks(item, cursor = cursor).currentResult()
                if (result.scope != repository.scope) {
                    failed(MediaFailure(MediaFailureKind.FORBIDDEN))
                    return@launch
                }
                when (result) {
                    is MediaReadResult.Success -> {
                        val page = result.value
                        personProfile = profile
                        personWorks = (if (reset) page.items else personWorks + page.items).distinctBy { tvMediaKey(it.ref) }
                        personWorksCursor = page.nextCursor; personWorksError = tvPageError(page.state, page.nextCursor != null)
                    }
                    is MediaReadResult.Failure -> failed(result.error)
                }
            } finally {
                if (isActive && personPage == target) personWorksLoading = false
            }
        }
    }

    fun loadSearch(reset: Boolean, discardCurrent: Boolean = false) {
        if (!supported || searchedQuery.isBlank() || (!reset && (searchLoading || searchCursor == null))) return
        searchJob?.cancel()
        val continuation = if (reset) null else searchCursor
        if (discardCurrent) { searchResults = emptyList(); searchCursor = null }
        searchLoading = true; searchError = null
        val query = facetFilter.apply(MediaCatalogQuery(query = searchedQuery, sort = MediaCatalogSort.ID, limit = 24))
        searchJob = scope.launch {
            when (val result = repository.catalog(query, continuation).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    searchResults = (if (reset) page.items else searchResults + page.items).distinctBy { tvMediaKey(it.ref) }
                    searchCursor = page.nextCursor; searchError = tvPageError(page.state, page.nextCursor != null)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesTvData()) { searchResults = emptyList(); searchCursor = null }
                    searchError = tvMediaFailure(result.error)
                }
            }
            coroutineContext.ensureActive(); searchLoading = false
        }
    }

    fun retryCatalog() {
        if (catalogLoading || catalogPaused) return
        catalogBudget.reset()
        loadCatalog(!retryCatalogPage)
    }

    fun continueCatalog(expected: MediaCatalogCursor?, manual: Boolean) {
        if (expected == null || expected !== catalogCursor || catalogLoading || catalogError != null ||
            manual != catalogPaused) return
        if (manual) catalogBudget.reset()
        loadCatalog(false)
    }

    fun loadCatalog(reset: Boolean, discardCurrent: Boolean = false) {
        if (!supported || !tvHasCatalogContent(home?.state) || (!reset && (catalogLoading || catalogCursor == null))) return
        catalogJob?.cancel(); val cursor = if (reset) null else catalogCursor
        if (reset) catalogBudget.reset()
        if (discardCurrent) { catalog = emptyList(); catalogCursor = null }
        val query = tvLibraryQuery(filter, facetFilter, sort)
        catalogLoading = true; catalogError = null
        catalogJob = scope.launch {
            when (val result = repository.catalog(query, cursor).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    val previousCount = if (reset) 0 else catalog.size
                    catalog = (if (reset) page.items else catalog + page.items).distinctBy { tvMediaKey(it.ref) }
                    if (query == tvLibraryQuery("all", MediaCatalogFacetFilter(), MediaCatalogSort.NEWEST)) {
                        privateShelf = catalog.take(24)
                    }
                    catalogCursor = page.nextCursor
                    catalogError = tvLibraryPageError(page.state, page.nextCursor != null)
                    catalogBudget.record(previousCount, catalog.size, catalogCursor != null && catalogError == null)
                    retryCatalogPage = false
                    if (page.items.isNotEmpty()) checking = false
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    val recovery = tvLibraryRecovery(result.error, cursor != null)
                    if (recovery == LibraryRecovery.Clear) {
                        catalog = emptyList(); privateShelf = emptyList(); catalogCursor = null
                        catalogBudget.reset()
                    }
                    retryCatalogPage = recovery == LibraryRecovery.RetryPage
                    catalogError = tvMediaFailure(result.error)
                }
            }
            coroutineContext.ensureActive(); catalogLoading = false
        }
    }

    suspend fun prepareMediaDownloads(onlySeason: Boolean): List<MediaDownloadRequest> {
        val series = ref ?: error("影视详情已变化，请重新打开")
        val card = detail?.card ?: error("影视资料尚未加载完成")
        val poster = card.artwork?.let { runCatching { repository.artworkEndpoint(it) }.getOrNull() }
        val seasonId = if (onlySeason) selectedSeason ?: error("请先选择要下载的季") else null
        val plan = when (val result = repository.downloadPlan(series, seasonId).currentResult()) {
            is MediaReadResult.Success -> {
                check(result.scope == repository.scope) { throw kotlinx.coroutines.CancellationException("影视会话已切换") }
                result.value
            }
            is MediaReadResult.Failure -> error(tvMediaFailure(result.error))
        }
        val requests = plan.items.distinctBy { "${it.editionId}/${it.variantId}/${it.bindingId}" }.map { entry ->
            MediaDownloadRequest(
                libraryId = series.libraryId, itemId = entry.itemId,
                editionId = entry.editionId, variantId = entry.variantId, bindingId = entry.bindingId,
                fileRevision = entry.fileRevision, identityEpoch = entry.identityEpoch,
                workId = plan.workId, workTitle = card.title, posterEndpoint = poster,
                seasonId = entry.seasonId, seasonNumber = entry.seasonNumber,
                episodeNumber = entry.episodeNumber,
            )
        }
        check(requests.isNotEmpty()) { "所选范围没有可下载的片源" }
        return requests
    }

    fun openDetail(item: MediaCatalogRef, savedSeason: String?, episode: Boolean = false) {
        if (entryRef == item && (detail != null || detailLoading)) return
        entryRef = item
        resolveParents = episode
        detailJob?.cancel(); technicalJob?.cancel(); seasonsJob?.cancel(); episodesJob?.cancel(); closeSources(); closeCredits(); resetUserStateWrite()
        ref = item; desiredSeason = savedSeason; detail = null; technical = null; detailCursor = null; detailError = null
        variants = emptyList(); variantsRef = null; sourcesCursor = null
        seasons = emptyList(); seasonsCursor = null; selectedSeason = null; episodes = emptyList(); episodesCursor = null
        seasonsLoading = false; seasonsError = null; episodesLoading = false; episodesError = null; jumpedEpisodeId = null
        loadDetail()
    }

    fun closeDetail() {
        entryRef = null
        resolveParents = false
        detailJob?.cancel(); technicalJob?.cancel(); seasonsJob?.cancel(); episodesJob?.cancel(); closeSources(); closeCredits(); resetUserStateWrite()
        ref = null; detail = null; technical = null; detailCursor = null; selectedSeason = null
        seasons = emptyList(); episodes = emptyList(); jumpedEpisodeId = null
        variants = emptyList(); variantsRef = null; sourcesCursor = null
        detailLoading = false; seasonsLoading = false; episodesLoading = false
    }

    fun openCredits() {
        creditsJob?.cancel()
        creditsLoading = false
        credits = detail?.detail?.credits?.items.orEmpty().distinctBy { it.id }
        creditsCursor = detail?.detail?.credits?.nextCursor
        creditsError = null
        if (creditsCursor != null) loadCredits(false)
    }

    fun closeCredits() {
        creditsJob?.cancel()
        credits = emptyList(); creditsCursor = null; creditsError = null; creditsLoading = false
    }

    fun loadCredits(reset: Boolean) {
        val item = ref ?: return
        val revision = detail?.detail?.item?.revision ?: return
        if (!reset && (creditsLoading || creditsCursor == null)) return
        creditsJob?.cancel(); val cursor = if (reset) null else creditsCursor
        if (reset) { credits = emptyList(); creditsCursor = null }
        creditsLoading = true; creditsError = null
        creditsJob = scope.launch {
            when (val result = repository.listItemCredits(item.libraryId, item.itemId, revision, limit = 50, cursor = cursor).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    credits = (if (reset) page.items else credits + page.items).distinctBy { it.id }
                    creditsCursor = page.nextCursor
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesTvData()) { credits = emptyList(); creditsCursor = null }
                    creditsError = tvMediaFailure(result.error)
                }
            }
            coroutineContext.ensureActive(); creditsLoading = false
        }
    }

    fun loadDetail() {
        val requested = ref ?: return
        detailJob?.cancel(); val cursor = detailCursor
        detailLoading = true; detailError = null
        detailJob = scope.launch {
            // Keep the exact episode as the resume target, but render the parent
            // series from the same authorized catalog, without flashing episode details.
            if (resolveParents) {
                val context = repository.episodeContext(requested).currentResult()
                if (ref != requested || context.scope != repository.scope) return@launch
                when (context) {
                    is MediaReadResult.Failure -> {
                        detailLoading = false
                        detailError = tvMediaFailure(context.error)
                        return@launch
                    }
                    is MediaReadResult.Success -> context.value?.let { parents ->
                        ref = parents.series
                        if (desiredSeason == null) desiredSeason = parents.season.itemId
                    }
                }
                resolveParents = false
            }
            val item = ref ?: return@launch
            when (val result = repository.catalogDetail(item, cursor).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) when (val value = result.value) {
                    is MediaCatalogDetail.Complete -> {
                        detail = value; detailCursor = null
                        loadTechnical(item)
                        if (value.card?.userState != null) {
                            pendingUserState = repository.pendingUserStateOperation(item).currentResult()
                            if (pendingUserState != null) userStateError = "观看状态尚待确认，请确认原操作，避免重复提交。"
                        }
                        if (tvCanBrowseSources(value.detail.item.kind)) loadDetailSources(item)
                        if (value.detail.item.kind == MediaItemKind.SERIES) loadSeasons(true)
                    }
                    is MediaCatalogDetail.Partial -> { detailCursor = value.nextCursor; detailError = "详情尚未加载完成，请继续读取。" }
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesTvData()) {
                        detail = null; detailCursor = null
                        if (result.error.kind in setOf(MediaFailureKind.AUTHENTICATION, MediaFailureKind.FORBIDDEN, MediaFailureKind.NOT_FOUND)) {
                            closeSources()
                            technicalJob?.cancel(); technical = null
                            variants = emptyList(); variantsRef = null; sourcesCursor = null
                            seasonsJob?.cancel(); episodesJob?.cancel(); closeCredits()
                            seasons = emptyList(); episodes = emptyList()
                            // The independent continue controller may still own a pending result.
                            // Cancel it now. Only a newly authorised home read may seed it again.
                            watch.clear()
                            confirmedUserStates.remove(item)
                            catalogJob?.cancel(); catalogLoading = false
                            catalogBudget.reset()
                            homeRowJobs.values.forEach { it.cancel() }
                            homeRowJobs.clear()
                            catalog = catalog.filterNot { it.ref == item }
                            privateShelf = privateShelf.filterNot { it.ref == item }
                            homeRows = homeRows.map { row ->
                                row.copy(items = row.items.filterNot { it.ref == item }, loading = false)
                            }
                            searchResults = searchResults.filterNot { it.ref == item }
                            files = files.filterNot { it.card.ref == item }
                            collectionWorks = collectionWorks.filterNot { it.ref == item }
                            personWorks = personWorks.filterNot { it.ref == item }
                            home = home?.let { value -> value.copy(
                                hero = value.hero?.let { row -> row.copy(items = row.items.filterNot { it.ref == item }) },
                                rows = value.rows.map { row -> row.copy(
                                    items = row.items.filterNot { it.ref == item },
                                    continuing = row.continuing.filterNot { it.card.ref == item || it.variant.ref == item },
                                ) },
                            ) }
                            refreshHome()
                        }
                    }
                    detailError = tvMediaFailure(result.error)
                }
            }
            coroutineContext.ensureActive(); detailLoading = false
        }
    }

    private fun applyUserState(item: MediaCatalogRef, updated: MediaCatalogUserState) {
        if ((confirmedUserStates[item]?.revision ?: -1L) > updated.revision) return
        confirmedUserStates[item] = updated
        fun revise(card: MediaCatalogCard) = if (card.ref == item) card.copy(userState = updated) else card
        catalog = catalog.map(::revise)
        privateShelf = privateShelf.map(::revise)
        searchResults = searchResults.map(::revise)
        personWorks = personWorks.map(::revise)
        collectionWorks = collectionWorks.map(::revise)
        val candidate = (catalog + privateShelf + homeRows.flatMap { it.items } + home?.hero?.items.orEmpty())
            .firstOrNull { it.ref == item }?.let(::revise)
        home = home?.let { current ->
            current.copy(hero = current.hero?.let { row -> row.copy(items = row.items.map(::revise)) })
        }
        homeRows = homeRows.map { row ->
            val values = if (row.rowId == MediaCatalogRowId.FAVORITES) {
                val others = row.items.filterNot { it.ref == item }
                if (updated.favorite && candidate != null) listOf(candidate) + others else others
            } else row.items.map(::revise)
            row.copy(items = values)
        }
        if (ref == item) detail = detail?.let { it.copy(card = it.card?.let(::revise)) }
    }

    fun clearFavoriteNotice() { favoriteNotice = null }

    /** Do not replay a possibly committed toggle. Resolve the pending operation from details. */
    fun setHomeFavorite(card: MediaCatalogCard, desired: Boolean) {
        val item = card.ref
        if (!supported || favoriteBusy != null || userStateBusy || !card.actions.can(MediaCatalogAction.FAVORITE)) return
        favoriteBusy = item
        favoriteNotice = null
        favoriteJob = scope.launch {
            try {
                if (repository.pendingUserStateOperation(item).currentResult() != null) {
                    favoriteNotice = "有待确认的收藏操作，请在详情中确认"
                    return@launch
                }
                val current = repository.getUserState(item).currentResult()
                if (current !is MediaReadResult.Success || current.scope != repository.scope) {
                    favoriteNotice = "无法确认收藏状态，请稍后重试"
                    return@launch
                }
                if (current.value.favorite == desired) {
                    applyUserState(item, current.value)
                    favoriteNotice = if (desired) "已加入收藏" else "已移出收藏"
                    return@launch
                }
                val operation = repository.newOperation()
                val result = repository.updateUserState(operation, item, current.value.revision, desired, null).currentResult()
                if (result is MediaWriteResult.Failure) {
                    favoriteNotice = if (result.error.mutationMayHaveCommitted) "收藏结果待确认，请打开详情" else tvMediaFailure(result.error)
                    if (!result.error.mutationMayHaveCommitted) repository.forgetResolvedOperation(operation)
                    if (result.error.invalidatesTvData()) {
                        confirmedUserStates.remove(item)
                        refreshHome()
                    }
                    return@launch
                }
                val fresh = repository.getUserState(item).currentResult()
                if (fresh is MediaReadResult.Success && fresh.scope == repository.scope) {
                    applyUserState(item, fresh.value)
                    favoriteNotice = if (fresh.value.favorite) "已加入收藏" else "已移出收藏"
                } else favoriteNotice = "收藏已保存，请刷新片库"
                repository.forgetResolvedOperation(operation)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                coroutineContext.ensureActive()
                favoriteNotice = "请在详情中确认收藏状态"
            } finally {
                if (isActive) favoriteBusy = null
            }
        }
    }

    private fun resetUserStateWrite() {
        userStateJob?.cancel()
        userStateBusy = false
        pendingUserState = null
        userStateError = null
    }

    fun changeUserState(id: String, revision: Long?, favorite: Boolean? = null, watched: Boolean? = null) {
        val item = ref?.takeIf { tvMediaKey(it) == id } ?: return
        val card = detail?.card ?: return
        if (userStateBusy || favoriteBusy == item || pendingUserState != null || revision == null || card.userState?.revision != revision) return
        if (favorite != null && !card.actions.can(MediaCatalogAction.FAVORITE) ||
            watched != null && !card.actions.can(MediaCatalogAction.MARK_WATCHED)) return
        val operation = repository.newOperation()
        submitUserState(item, operation) { repository.updateUserState(operation, item, revision, favorite, watched) }
    }

    fun retryUserState() {
        val item = ref ?: return
        val pending = pendingUserState
        if (pending == null) {
            userStateError = null
            loadDetail()
        } else submitUserState(item, pending) { repository.retryOperation(pending) }
    }

    private fun submitUserState(item: MediaCatalogRef, operation: MediaOperation, submit: suspend () -> MediaWriteResult<Any>) {
        if (userStateBusy) return
        userStateBusy = true
        userStateError = null
        userStateJob = scope.launch {
            try {
                when (val result = submit().currentResult()) {
                    is MediaWriteResult.Success -> {
                        pendingUserState = null
                        when (val fresh = repository.getUserState(item).currentResult()) {
                            is MediaReadResult.Success -> if (fresh.scope == repository.scope) applyUserState(item, fresh.value)
                            is MediaReadResult.Failure -> {
                                if (fresh.error.invalidatesTvData()) {
                                    detail = null
                                    detailError = "影视详情已变化，请重新加载。"
                                }
                                userStateError = "操作已保存，暂时无法刷新观看状态。"
                            }
                        }
                        repository.forgetResolvedOperation(operation).currentResult()
                    }
                    is MediaWriteResult.Failure -> {
                        val unknown = result.error.mutationMayHaveCommitted
                        pendingUserState = operation.takeIf { unknown }
                        userStateError = if (unknown) "结果尚待确认，请使用原操作确认，避免重复提交。"
                        else tvMediaFailure(result.error)
                        if (!unknown) {
                            repository.forgetResolvedOperation(operation).currentResult()
                            if (result.error.invalidatesTvData()) loadDetail()
                        }
                    }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                pendingUserState = repository.pendingUserStateOperation(item).currentResult()
                userStateError = if (pendingUserState != null) "结果尚待确认，请使用原操作确认，避免重复提交。"
                else "未能更新观看状态，请刷新详情后重试。"
            } finally {
                if (isActive && ref == item) userStateBusy = false
            }
        }
    }

    fun loadSeasons(reset: Boolean) {
        val item = ref ?: return
        if (!reset && (seasonsLoading || seasonsCursor == null)) return
        seasonsJob?.cancel(); val cursor = if (reset) null else seasonsCursor
        if (reset) { seasons = emptyList(); seasonsCursor = null }
        seasonsLoading = true; seasonsError = null
        seasonsJob = scope.launch {
            when (val result = repository.seasons(item, limit = 20, cursor = cursor).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    seasons = (if (reset) page.items else seasons + page.items).distinctBy { it.ref.itemId }
                    seasonsCursor = page.nextCursor; seasonsError = tvPageError(page.state, page.nextCursor != null)
                    val selected = desiredSeason?.let { wanted -> seasons.firstOrNull { it.ref.itemId == wanted } }
                        ?: if (desiredSeason == null) seasons.firstOrNull() else null
                    if (selected != null && selectedSeason != selected.ref.itemId) selectSeason(selected.ref.itemId)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesTvData()) { seasons = emptyList(); seasonsCursor = null; episodes = emptyList() }
                    seasonsError = tvMediaFailure(result.error)
                }
            }
            coroutineContext.ensureActive(); seasonsLoading = false
        }
    }

    fun selectSeason(id: String) {
        val season = seasons.firstOrNull { it.ref.itemId == id } ?: return
        desiredSeason = id; selectedSeason = id; episodesJob?.cancel(); episodes = emptyList(); episodesCursor = null; jumpedEpisodeId = null
        loadEpisodes(season, true)
    }

    fun loadEpisodes(reset: Boolean) {
        val season = seasons.firstOrNull { it.ref.itemId == selectedSeason } ?: return
        loadEpisodes(season, reset)
    }

    private fun loadEpisodes(season: MediaCatalogSeason, reset: Boolean) {
        val item = ref ?: return
        if (!reset && (episodesLoading || episodesCursor == null)) return
        episodesJob?.cancel(); val cursor = if (reset) null else episodesCursor
        if (reset) { episodes = emptyList(); episodesCursor = null }
        episodesLoading = true; episodesError = null
        episodesJob = scope.launch {
            when (val result = repository.episodes(item, season, limit = 20, cursor = cursor).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    val page = result.value
                    episodes = (if (reset) page.items else episodes + page.items).distinctBy { tvMediaKey(it.ref) }
                    episodesCursor = page.nextCursor; episodesError = tvPageError(page.state, page.nextCursor != null)
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesTvData()) { episodes = emptyList(); episodesCursor = null }
                    episodesError = tvMediaFailure(result.error)
                }
            }
            coroutineContext.ensureActive(); episodesLoading = false
        }
    }

    /** Resolve a different season under the same authenticated series. Do not publish a partial
     * jump or move the user after they have started another action. */
    suspend fun revealPlayedEpisode(played: MediaCatalogRef, stillCurrent: () -> Boolean): Boolean {
        val series = ref ?: return false
        if (played.libraryId != series.libraryId || detail?.card?.structureKind != MediaItemKind.SERIES) return false
        val startSeason = selectedSeason
        fun valid() = ref == series && selectedSeason == startSeason && stillCurrent()
        if (!valid()) return false
        if (episodes.any { it.ref == played }) return true
        try {
            val parents = when (val read = repository.episodeContext(played).currentResult()) {
                is MediaReadResult.Success -> read.value?.takeIf { read.scope == repository.scope }
                is MediaReadResult.Failure -> null
            } ?: return false
            if (parents.series != series || !valid()) return false
            val availableSeasons = seasons.toMutableList()
            var nextSeason = seasonsCursor
            var season = availableSeasons.firstOrNull { it.ref == parents.season }
            while (season == null && nextSeason != null && availableSeasons.size < 1000) {
                val page = when (val read = repository.seasons(series, 20, nextSeason).currentResult()) {
                    is MediaReadResult.Success -> read.value.takeIf { read.scope == repository.scope }
                    is MediaReadResult.Failure -> null
                } ?: return false
                if (!valid() || page.items.isEmpty() || page.nextCursor == nextSeason) return false
                availableSeasons += page.items
                season = page.items.firstOrNull { it.ref == parents.season }
                nextSeason = page.nextCursor
            }
            val destination = season ?: return false
            val loaded = linkedMapOf<String, MediaCatalogEpisode>()
            var next: MediaCatalogCursor? = null
            repeat(50) {
                val page = when (val read = repository.episodes(series, destination, 100, next).currentResult()) {
                    is MediaReadResult.Success -> read.value.takeIf { read.scope == repository.scope }
                    is MediaReadResult.Failure -> null
                } ?: return false
                if (!valid()) return false
                page.items.forEach { episode -> loaded[tvMediaKey(episode.ref)] = episode }
                if (page.items.any { it.ref == played && it.seasonId == destination.ref.itemId }) {
                    episodesJob?.cancel()
                    seasonsJob?.cancel()
                    seasons = availableSeasons.distinctBy { it.ref }
                    seasonsCursor = nextSeason
                    seasonsLoading = false
                    seasonsError = null
                    desiredSeason = destination.ref.itemId
                    selectedSeason = desiredSeason
                    episodes = loaded.values.toList()
                    episodesCursor = page.nextCursor
                    episodesError = tvPageError(page.state, page.nextCursor != null)
                    episodesLoading = false
                    jumpedEpisodeId = null
                    return true
                }
                if (next == page.nextCursor || page.nextCursor == null) return false
                next = page.nextCursor
            }
            return false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
    }

    fun jumpToEpisode(number: Int) {
        val season = seasons.firstOrNull { it.ref.itemId == selectedSeason } ?: return
        val item = ref ?: return
        if (number !in 1..9999) { episodesError = "请输入 1–9999 的集数"; return }
        episodesJob?.cancel(); jumpedEpisodeId = null; episodesLoading = true; episodesError = null
        episodesJob = scope.launch {
            var cursor: MediaCatalogCursor? = null
            var found: String? = null
            val loaded = linkedMapOf<String, MediaCatalogEpisode>()
            for (pageIndex in 0 until 50) {
                when (val result = repository.episodes(item, season, limit = 100, cursor = cursor).currentResult()) {
                    is MediaReadResult.Success -> {
                        if (result.scope != repository.scope) break
                        val page = result.value
                        page.items.forEach { loaded[tvMediaKey(it.ref)] = it }
                        val match = page.items.firstOrNull { it.episodeNumber == number.toLong() }
                        if (match != null) {
                            episodes = loaded.values.toList()
                            episodesCursor = page.nextCursor
                            found = tvMediaKey(match.ref)
                            jumpedEpisodeId = found
                            break
                        }
                        val next = page.nextCursor
                        if (next == null) { episodesError = "这一季没有第 $number 集"; break }
                        cursor = next
                    }
                    is MediaReadResult.Failure -> {
                        if (result.scope == repository.scope) {
                            if (result.error.invalidatesTvData()) { episodes = emptyList(); episodesCursor = null }
                            episodesError = tvMediaFailure(result.error)
                        }
                        break
                    }
                }
            }
            if (found == null && episodesError == null) episodesError = "未找到该集，请缩小范围后重试"
            coroutineContext.ensureActive(); episodesLoading = false
        }
    }

    fun recoverSource(id: String) {
        if (sourcesRecovering) return
        pendingSourceRecovery?.let { operation ->
            submitSourceRecovery(operation)
            return
        }
        val variant = variants.firstOrNull { tvVariantKey(it) == id } ?: return
        when (variant.recoveryAction) {
            "retry" -> loadSources(true)
            "permission" -> sourcesError = "请联系媒体库所有者检查共享权限后重试。"
            "rescan" -> {
                val ref = sourceRef ?: return
                sourcesRecovering = true; sourcesError = null
                sourceRecoveryJob = scope.launch {
                    try {
                        val support = repository.scanSupport().currentResult()
                        if (support !is MediaReadResult.Success || !support.value.available) {
                            sourcesError = "服务器未提供可用的本地扫描能力。"
                            return@launch
                        }
                        var cursor: String? = null
                        var binding: MediaLibrarySource? = null
                        do {
                            when (val result = repository.listSources(ref.libraryId, cursor = cursor).currentResult()) {
                                is MediaReadResult.Success -> {
                                    binding = result.value.items.firstOrNull { it.id == variant.bindingId } ?: binding
                                    cursor = result.value.nextCursor
                                }
                                is MediaReadResult.Failure -> {
                                    sourcesError = tvMediaFailure(result.error)
                                    return@launch
                                }
                            }
                        } while (cursor != null && binding == null)
                        val source = binding
                        if (source == null) {
                            sourcesError = "来源已变化，请关闭片源面板并刷新影视详情。"
                            return@launch
                        }
                        val operation = repository.newOperation()
                        when (val result = repository.startScan(operation, ref.libraryId, source.id, source.revision, support.value.localRulesRevision).currentResult()) {
                            is MediaWriteResult.Success -> {
                                pendingSourceRecovery = null
                                repository.forgetResolvedOperation(operation).currentResult()
                                sourcesError = "已开始重新扫描，完成后请重新打开片源面板。"
                                refreshHome()
                            }
                            is MediaWriteResult.Failure -> {
                                val unknown = result.error.mutationMayHaveCommitted
                                pendingSourceRecovery = operation.takeIf { unknown }
                                sourcesError = if (unknown) "扫描结果尚待确认，再次选择重新扫描以确认原操作。"
                                else {
                                    repository.forgetResolvedOperation(operation).currentResult()
                                    tvMediaFailure(result.error)
                                }
                            }
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { coroutineContext.ensureActive(); sourcesError = "无法开始重新扫描，请检查连接后重试。" }
                    finally { if (isActive) sourcesRecovering = false }
                }
            }
        }
    }

    private fun submitSourceRecovery(operation: MediaOperation) {
        sourcesRecovering = true; sourcesError = null
        sourceRecoveryJob = scope.launch {
            try {
                when (val result = repository.retryOperation(operation).currentResult()) {
                    is MediaWriteResult.Success -> {
                        pendingSourceRecovery = null
                        repository.forgetResolvedOperation(operation).currentResult()
                        sourcesError = "已开始重新扫描，完成后请重新打开片源面板。"
                        refreshHome()
                    }
                    is MediaWriteResult.Failure -> {
                        val unknown = result.error.mutationMayHaveCommitted
                        pendingSourceRecovery = operation.takeIf { unknown }
                        sourcesError = if (unknown) "扫描结果尚待确认，再次选择重新扫描以确认原操作。"
                        else {
                            repository.forgetResolvedOperation(operation).currentResult()
                            tvMediaFailure(result.error)
                        }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                coroutineContext.ensureActive()
                pendingSourceRecovery = operation
                sourcesError = "扫描结果尚待确认，再次选择重新扫描以确认原操作。"
            } finally { if (isActive) sourcesRecovering = false }
        }
    }

    private fun loadTechnical(ref: MediaCatalogRef) {
        technicalJob?.cancel()
        technicalJob = scope.launch {
            when (val result = repository.identification(ref).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope && this@TvMediaRouteState.ref == ref) {
                    technical = result.value.file?.technical
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope && this@TvMediaRouteState.ref == ref) {
                    technical = null
                }
            }
        }
    }

    private fun loadDetailSources(item: MediaCatalogRef) {
        if (variantsRef == item && !sourcesLoading) return
        loadSourcesFor(item, reset = true)
    }

    fun hasSourcesFor(item: MediaCatalogRef): Boolean = variantsRef == item

    fun openSources(item: MediaCatalogRef) {
        sourcesJob?.cancel()
        sourceRef = item
        if (variantsRef != item || sourcesLoading || sourcesError != null) loadSourcesFor(item, reset = true)
    }
    fun closeSources() {
        sourceRecoveryJob?.cancel(); sourcesRecovering = false; pendingSourceRecovery = null
        sourcesJob?.cancel(); sourceRef = null; sourcesError = null; sourcesLoading = false
    }
    fun loadSources(reset: Boolean) {
        val item = sourceRef ?: return
        loadSourcesFor(item, reset)
    }
    private fun loadSourcesFor(item: MediaCatalogRef, reset: Boolean) {
        if (!reset && (sourcesLoading || sourcesCursor == null)) return
        sourcesJob?.cancel(); val cursor = if (reset) null else sourcesCursor
        if (reset) { variants = emptyList(); sourcesCursor = null }
        variantsRef = item
        sourcesLoading = true; sourcesError = null
        sourcesJob = scope.launch {
            when (val result = repository.playbackVariants(item, limit = 20, cursor = cursor).currentResult()) {
                is MediaReadResult.Success -> if (result.scope == repository.scope) {
                    variants = (if (reset) result.value.items else variants + result.value.items).distinctBy(::tvVariantKey)
                    sourcesCursor = result.value.nextCursor
                }
                is MediaReadResult.Failure -> if (result.scope == repository.scope) {
                    if (result.error.invalidatesTvData()) { variants = emptyList(); sourcesCursor = null }
                    sourcesError = tvMediaFailure(result.error)
                }
            }
            coroutineContext.ensureActive(); sourcesLoading = false
        }
    }
}

internal fun tvMediaKey(value: MediaCatalogRef): String = "${value.libraryId}/${value.itemId}"

internal fun tvMediaDetailFocusId(libraryId: String?, itemId: String?): String? =
    if (libraryId != null && itemId != null) "$libraryId/$itemId" else null

internal fun tvMediaDetailUserStateBusy(busy: Boolean, pending: Boolean): Boolean = busy || pending
internal fun tvVariantKey(value: MediaCatalogVariant): String = "${value.editionId}/${value.variantId}/${value.bindingId}"

private fun MediaFailure.invalidatesTvData(): Boolean = kind in setOf(
    MediaFailureKind.AUTHENTICATION, MediaFailureKind.FORBIDDEN, MediaFailureKind.NOT_FOUND,
    MediaFailureKind.CURSOR_STALE, MediaFailureKind.CURSOR_EXPIRED, MediaFailureKind.CONFLICT,
)

private fun tvMediaFailure(error: MediaFailure): String = when (error.kind) {
    MediaFailureKind.AUTHENTICATION -> "登录状态已失效，请重新登录。"
    MediaFailureKind.FORBIDDEN, MediaFailureKind.NOT_FOUND -> "内容不存在或当前账号无权访问。"
    MediaFailureKind.CURSOR_STALE, MediaFailureKind.CURSOR_EXPIRED, MediaFailureKind.CONFLICT -> "目录已变化，请重新加载。"
    MediaFailureKind.NETWORK -> "连接失败，请检查网络后重试。"
    MediaFailureKind.RATE_LIMITED -> "请求过于频繁，请稍后重试。"
    else -> "服务器暂时无法提供影视内容，请稍后重试。"
}

internal fun tvCanPollScan(state: MediaCatalogHomeState?, homeRefreshing: Boolean, catalogLoading: Boolean): Boolean =
    state == MediaCatalogHomeState.SCANNING && !homeRefreshing && !catalogLoading

internal fun tvKeepScanningCatalog(
    scanPoll: Boolean, state: MediaCatalogHomeState?, hasCursor: Boolean, paused: Boolean, failed: Boolean,
    changedDuringPoll: Boolean,
): Boolean = scanPoll && state == MediaCatalogHomeState.SCANNING && (hasCursor || paused || failed || changedDuringPoll)

internal enum class LibraryRecovery { Clear, RetryPage, RetryFirst }

internal fun tvLibraryRecovery(error: MediaFailure, append: Boolean): LibraryRecovery = when {
    error.invalidatesTvData() -> LibraryRecovery.Clear
    append -> LibraryRecovery.RetryPage
    else -> LibraryRecovery.RetryFirst
}

/** A snapshot can legitimately advance through empty pages. Stop automatic reads
 * after four consecutive responses without a new authorized item, regardless of token churn. */
internal class LibraryPageBudget {
    private var consecutive = 0
    var paused by mutableStateOf(false)
        private set

    fun reset() {
        consecutive = 0
        paused = false
    }

    fun record(before: Int, after: Int, canContinue: Boolean) {
        if (!canContinue || after > before) return reset()
        consecutive++
        paused = consecutive >= 4
    }
}

internal fun tvLibraryPageError(state: MediaCatalogPageState, hasCursor: Boolean): String? =
    if (hasCursor && (state == MediaCatalogPageState.PARTIAL || state == MediaCatalogPageState.PREPARING)) null
    else tvPageError(state, hasCursor)

private fun tvPageError(state: MediaCatalogPageState, canContinue: Boolean): String? = when (state) {
    MediaCatalogPageState.READY -> null
    MediaCatalogPageState.PARTIAL -> if (canContinue) "列表尚未读取完成，请加载更多。" else "列表尚未完成，请稍后重试。"
    MediaCatalogPageState.PREPARING, MediaCatalogPageState.DEFERRED -> "列表尚在准备，请稍后重试。"
    MediaCatalogPageState.UNSUPPORTED, MediaCatalogPageState.ERROR -> "列表暂不可用，请稍后重试。"
}
