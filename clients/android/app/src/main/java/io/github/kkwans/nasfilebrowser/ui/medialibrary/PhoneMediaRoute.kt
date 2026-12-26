package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayHazeState
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayPageActive
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayPredictiveBackContainer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import io.github.kkwans.nasfilebrowser.ui.rememberFilewayNotices
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.ui.ClientTheme
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayDarkCanvasOwner
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTopAppBar as FilewayTopAppBar
import io.github.kkwans.nasfilebrowser.ui.readableSize
import java.util.Locale
import io.github.kkwans.fileway.design.R as Art
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
internal fun PhoneMediaRoute(
    session: SessionContext,
    repository: MediaLibraryRepository,
    imageLoader: ImageLoader,
    onExit: () -> Unit,
    currentSourceId: () -> String?,
    onHandoff: ((MediaCatalogRef, String) -> Unit)?,
    onPlayback: (MediaCatalogVariant, Boolean, MediaCatalogContinue?, String?) -> Unit,
    onDownload: (List<io.github.kkwans.nasfilebrowser.download.MediaDownloadRequest>) -> Unit,
    downloads: io.github.kkwans.nasfilebrowser.download.DownloadController,
    onOpenDownload: (io.github.kkwans.nasfilebrowser.download.DownloadRecord) -> Unit,
    onUGreenPlayback: (io.github.kkwans.nasfilebrowser.data.UGreenVideo, io.github.kkwans.nasfilebrowser.data.UGreenFile, Long) -> Unit,
    ugreenReturnVideo: io.github.kkwans.nasfilebrowser.data.UGreenVideo? = null,
    onUGreenReturnConsumed: () -> Unit = {},
    onPlaybackSettings: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current.applicationContext
    val localCache = remember(appContext) { PhoneMediaCatalogCacheHolder.get(appContext) }
    val route = remember(session, repository, scope, localCache) { PhoneMediaRouteState(session, repository, scope, localCache) }
    val watch = route.watch
    val observedWatch by key(watch) { watch.state.collectAsStateWithLifecycle() }
    val watching = if (route.home?.capabilities?.get("watchState") == true) observedWatch else ContinueWatchingState()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    var previousLifecycle by remember { mutableStateOf(lifecycle) }
    LaunchedEffect(lifecycle, route) {
        if (phoneMediaRefreshOnResume(previousLifecycle, lifecycle)) {
            route.refreshHome()
            // Playback may have changed even if the home projection is temporarily unavailable.
            watch.load(reset = true)
            if (route.detail != null) {
                route.loadDetail()
                if (route.selectedSeason != null) route.loadEpisodes(reset = true)
            }
        }
        previousLifecycle = lifecycle
    }
    val binding = remember(session, repository) { MediaArtworkBinding(session, repository) }
    var libraryCollectionsActive by rememberSaveable(session.owner) { mutableStateOf(false) }
    var categoryCollectionsActive by rememberSaveable(session.owner) { mutableStateOf(false) }
    val navigationScope = repository.scope.account.let { "${it.profileId}/${it.sourceRevision}/${it.accountKey}/${it.userId}" }
    val context = LocalContext.current
    val preferences = remember(repository.scope.account, context) { PhoneMediaPreferences(context, repository.scope.account) }
    val display by preferences.state.collectAsStateWithLifecycle()
    val preferenceSaveFailed by preferences.saveFailed.collectAsStateWithLifecycle()
    val feedback = remember(repository.scope.account) { SnackbarHostState() }
    val notices = rememberFilewayNotices(feedback)
    LaunchedEffect(preferenceSaveFailed) {
        if (preferenceSaveFailed) {
            val result = feedback.showSnackbar("显示偏好未能保存，已恢复原值", "重试", withDismissAction = true, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) preferences.retry() else preferences.dismissFailure()
        }
    }
    var providerConfigAvailable by remember(repository) { mutableStateOf(true) }
    var ugreenConfigured by remember(repository) { mutableStateOf(false) }
    var ugreenChecked by remember(repository) { mutableStateOf(false) }
    val canManageSession = session.api.identity.deviceSessionId.isEmpty()
    LaunchedEffect(repository) {
        val status = repository.providerStatus()
        if (status is MediaReadResult.Success) providerConfigAvailable = status.value.credentialStoreAvailable
    }
    LaunchedEffect(repository) {
        try {
            val ugreen = repository.ugreenConnection()
            if (ugreen is MediaReadResult.Success && ugreen.scope == repository.scope) {
                ugreenConfigured = ugreen.value.configured
            }
        } finally {
            ugreenChecked = true
        }
    }
    val activeServiceSource = if (ugreenConfigured) display.activeServiceSource else PhoneMediaServiceSource.FILEWAY
    val selectServiceSource: (PhoneMediaServiceSource) -> Unit = { target ->
        scope.launch { preferences.update { it.copy(activeServiceSource = target) } }
    }
    DisposableEffect(preferences) { onDispose { preferences.close() } }
    val browseSaver = remember(navigationScope) { PhoneMediaBrowseSelection.saver(navigationScope) }
    var librarySelection by rememberSaveable(navigationScope, stateSaver = browseSaver) { mutableStateOf(PhoneMediaBrowseSelection()) }
    var categorySelection by rememberSaveable(navigationScope, stateSaver = browseSaver) { mutableStateOf(PhoneMediaBrowseSelection()) }
    val view = display.catalogView
    val browseHistory = rememberMediaBrowseHistory(navigationScope)
    val navigationSaver = remember(navigationScope) { PhoneMediaContentNavigation.stateSaver(navigationScope) }
    var navigation by rememberSaveable(navigationScope, stateSaver = navigationSaver) {
        mutableStateOf(PhoneMediaContentNavigation(accountScope = navigationScope))
    }
    var managing by rememberSaveable(session.owner) { mutableStateOf(false) }
    var ugreenOpen by rememberSaveable(session.owner) { mutableStateOf(false) }
    var managingLibraryId by rememberSaveable(session.owner) { mutableStateOf<String?>(null) }
    var managingSection by rememberSaveable(session.owner) { mutableStateOf(MediaLibraryManagerSection.LIBRARY) }
    var createLibrary by rememberSaveable(session.owner) { mutableStateOf(false) }
    var settings by rememberSaveable(session.owner) { mutableStateOf<String?>(null) }
    var mediaTab by rememberSaveable(session.owner) { mutableStateOf("home") }
    var settingsReturnTab by rememberSaveable(session.owner) { mutableStateOf("home") }
    var facetGenre by rememberSaveable(session.owner) { mutableStateOf<String?>(null) }
    var facetCountry by rememberSaveable(session.owner) { mutableStateOf<String?>(null) }
    var facetYearFrom by rememberSaveable(session.owner) { mutableStateOf<Int?>(null) }
    var facetYearTo by rememberSaveable(session.owner) { mutableStateOf<Int?>(null) }
    var startFromBeginning by remember(route) { mutableStateOf(false) }
    var sourceSelection by remember(route) { mutableStateOf<PhoneMediaSourceSelection?>(null) }
    var preferredSource by remember(route, navigation.detail) { mutableStateOf<String?>(null) }
    var pendingDirectPlay by remember(route) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var collectionLookup by remember(route) { mutableStateOf<Job?>(null) }
    var episodeJumpJob by remember(route) { mutableStateOf<Job?>(null) }
    var episodeJumpBusy by remember(route) { mutableStateOf(false) }
    var episodeJumpProblem by remember(route) { mutableStateOf<MediaProblem?>(null) }
    var mediaDownloadBusy by remember(route) { mutableStateOf(false) }
    var mediaDownloadProblem by remember(route) { mutableStateOf<MediaProblem?>(null) }
    var downloadProposal by remember(route) { mutableStateOf<PhoneMediaDownloadProposal?>(null) }
    var downloadPlanVisible by remember(route) { mutableStateOf(false) }
    var downloadScope by remember(route) { mutableStateOf<Boolean?>(null) }
    var downloadPlanJob by remember(route) { mutableStateOf<Job?>(null) }
    var downloadPlanGeneration by remember(route) { mutableIntStateOf(0) }
    var downloadDirectory by rememberSaveable(navigationScope) { mutableStateOf(false) }
    val homeGrid = rememberLazyGridState()
    val pages = rememberSaveableStateHolder()
    val detailDestination = navigation.detail
    val detailId = detailDestination?.itemId
    val libraryId = detailDestination?.libraryId
    val matchDestination = navigation.current as? PhoneMediaDestination.Match
    val editorDestination = navigation.current as? PhoneMediaDestination.Editor
    val personDestination = navigation.current as? PhoneMediaDestination.Person
    val collectionDestination = navigation.current as? PhoneMediaDestination.Collection
    LaunchedEffect(navigation.current, route.catalogInvalidated, mediaTab) {
        if (navigation.current == null && mediaTab in setOf("home", "libraries", "categories") && route.catalogInvalidated) {
            browseHistory.restoreAfterInvalidation()
            route.refreshInvalidatedCatalog()
        }
    }
    val visiblePosters = remember(route.catalog) { catalogPosters(route.catalog) }
    val showingCollections = route.canBrowseCollections &&
        ((mediaTab == "libraries" && libraryCollectionsActive) || (mediaTab == "categories" && categoryCollectionsActive))
    val browsePage = mediaBrowsePage(phoneMediaPageForTab(mediaTab), route.libraryFilter, route.filter, showingCollections)
    val filtersOpen = !showingCollections && route.home?.state != MediaCatalogHomeState.NO_LIBRARIES &&
        browseHistory.filterReturn.expanded(browsePage, route.selection, route.filterReturnGeneration)
    fun selectionFor(tab: String) = when (tab) {
        "libraries" -> librarySelection.takeUnless { selection ->
            selection.libraryId != null && route.home?.libraries?.none { it.id == selection.libraryId } == true
        } ?: PhoneMediaBrowseSelection()
        "categories" -> categorySelection
        else -> PhoneMediaBrowseSelection()
    }
    fun selectRoot(tab: String) {
        mediaTab = tab
        if (activeServiceSource == PhoneMediaServiceSource.FILEWAY) {
            route.chooseSelection(selectionFor(tab), phoneMediaPageForTab(tab))
        }
    }
    fun featuredItem(id: String) = route.home?.hero?.items?.firstOrNull { key(it.ref) == id }
    fun playbackTitle(id: String?): String? = when {
        id == null -> null
        libraryId != null && detailId != null && key(repository.catalogRef(libraryId, detailId)) == id -> route.detail?.card?.title
        else -> route.episode(id)?.let {
            phoneMediaEpisodePlaybackTitle(route.detail?.card?.title.orEmpty(), it.episodeNumber, it.card.title)
        } ?: featuredItem(id)?.title
    }
    DisposableEffect(route) { onDispose { route.close() } }
    LaunchedEffect(route) {
        route.start(selectionFor(mediaTab), phoneMediaPageForTab(mediaTab))
    }
    LaunchedEffect(activeServiceSource) {
        if (activeServiceSource == PhoneMediaServiceSource.FILEWAY) {
            route.chooseSelection(selectionFor(mediaTab), phoneMediaPageForTab(mediaTab))
        }
    }
    LaunchedEffect(route.selection, mediaTab, activeServiceSource) {
        if (activeServiceSource == PhoneMediaServiceSource.FILEWAY) {
            when (mediaTab) { "libraries" -> librarySelection = route.selection; "categories" -> categorySelection = route.selection }
        }
    }
    LaunchedEffect(route, route.home?.state, lifecycle) {
        if (lifecycle.isAtLeast(Lifecycle.State.RESUMED) && route.home?.state == MediaCatalogHomeState.SCANNING) {
            while (isActive) {
                delay(5_000)
                if (!route.homeRefreshing) route.refreshHome()
            }
        }
    }
    LaunchedEffect(route, libraryId, detailId) {
        if (libraryId != null && detailId != null) route.openDetail(repository.catalogRef(libraryId, detailId), detailDestination.seasonId)
        else route.closeDetail()
    }
    DisposableEffect(route, libraryId, detailId, route.selectedSeason, navigation.current is PhoneMediaDestination.Detail) {
        onDispose {
            episodeJumpJob?.cancel()
            episodeJumpJob = null
            episodeJumpBusy = false
            episodeJumpProblem = null
        }
    }
    LaunchedEffect(route.selectedSeason) {
        if (libraryId != null && detailId != null) route.selectedSeason?.let {
            navigation = navigation.updateSeason(libraryId, detailId, it)
            episodeJumpProblem = null
        }
    }
    val firstPlayableEpisode = route.episodes.firstOrNull { it.card.actions.can(MediaCatalogAction.PLAY) }?.ref
    LaunchedEffect(libraryId, detailId, route.selectedSeason, firstPlayableEpisode) {
        if (route.detail?.detail?.item?.kind == MediaItemKind.SERIES && firstPlayableEpisode != null &&
            firstPlayableEpisode.libraryId == libraryId && route.selectedSeason != null && route.sourceRef == null)
            route.preloadSources(firstPlayableEpisode)
    }
    LaunchedEffect(route, navigation.person) {
        val person = navigation.person
        if (person == null) route.closePerson()
        else route.openPerson(MediaCatalogPersonRef(person.libraryId, person.personId), person.name)
    }
    LaunchedEffect(route, navigation.collection) {
        val collection = navigation.collection
        if (collection == null) route.closeCollection()
        else route.openCollection(MediaCatalogCollectionRef(collection.libraryId, collection.collectionId), collection.name)
    }
    LaunchedEffect(route, navigation.current == PhoneMediaDestination.Credits, route.detail) {
        if (navigation.current == PhoneMediaDestination.Credits && route.detail != null) route.openCredits()
    }
    LaunchedEffect(route, route.supported, navigation.search?.submittedQuery) {
        val search = navigation.search
        if (route.supported && search != null && route.searchQuery != search.query) route.editSearch(search.query)
        if (route.supported && search != null && route.searchMode != search.mode) route.chooseSearchMode(search.mode)
        if (route.supported && search != null && search.submittedQuery.isNotBlank() && route.searchedQuery != search.submittedQuery) {
            route.chooseSearchMode(search.mode)
            route.submitSearch(search.submittedQuery)
        }
    }
    LaunchedEffect(route.supported, route.checking) {
        if (!route.supported && !route.checking && route.homeProblem != null) {
            navigation = PhoneMediaContentNavigation(accountScope = navigationScope)
            route.closePerson(); route.closeCollection()
        }
    }

    LaunchedEffect(pendingDirectPlay, route.variants, route.sourcesLoading, route.sourcesCursor, route.sourcesProblem) {
        val pending = pendingDirectPlay ?: return@LaunchedEffect
        val ref = if (libraryId != null && detailId != null && key(repository.catalogRef(libraryId, detailId)) == pending.first)
            repository.catalogRef(libraryId, detailId)
        else route.episode(pending.first)?.ref ?: featuredItem(pending.first)?.ref
        if (ref == null) { pendingDirectPlay = null; return@LaunchedEffect }
        if (route.loadingSourcesFor(pending.first)) return@LaunchedEffect
        val directId = phoneMediaResolvedSource(route.sourcesFor(pending.first), preferredSource, currentSourceId(),
            route.hasMoreSourcesFor(pending.first))?.let(::variantKey)
        if (directId != null) {
            route.variant(directId)?.let { variant ->
                val checkpoint = if (pending.second) null else watching.items.firstOrNull {
                    it.variant.ref == ref && it.variant.variantId == variant.variantId
                }
                onPlayback(variant, pending.second, checkpoint, playbackTitle(pending.first))
            }
            pendingDirectPlay = null
        } else if (!route.loadingSourcesFor(pending.first)) {
            pendingDirectPlay = null
            startFromBeginning = pending.second
            sourceSelection = PhoneMediaSourceSelection(key(ref), playOnConfirm = true)
            route.openSources(ref)
        }
    }

    fun toggleFilters() {
        browseHistory.toggleFilters(browsePage, route.selection, route.filterReturnGeneration, visiblePosters,
            leadingItems = if (route.homeProblem != null) 1 else 0)
    }

    fun back() {
        pendingDirectPlay = null
        collectionLookup?.cancel()
        if (route.sourceRef != null) route.closeSources()
        else if (navigation.current == null && filtersOpen && mediaTab != "home") toggleFilters()
        else if (navigation.current != null) navigation = navigation.pop()
        else if (mediaTab !in setOf("home", "settings")) {
            selectRoot("home")
        }
    }

    fun closeSettings() {
        settings = null
    }

    fun restoreSettingsTab() {
        val target = settingsReturnTab.takeIf { it in setOf("home", "libraries", "categories") } ?: "home"
        selectRoot(target)
    }

    val hasSubpageOverlay = navigation.current == PhoneMediaDestination.Downloads ||
        ugreenOpen ||
        settings != null ||
        matchDestination != null ||
        editorDestination != null ||
        managing ||
        (navigation.current == PhoneMediaDestination.Credits && detailId != null && libraryId != null) ||
        (navigation.current is PhoneMediaDestination.Detail && detailId != null) ||
        collectionDestination != null ||
        personDestination != null ||
        navigation.current is PhoneMediaDestination.Search

    val foregroundHub = LocalFilewayPageActive.current && !hasSubpageOverlay &&
        activeServiceSource == PhoneMediaServiceSource.FILEWAY && mediaTab != "settings"
    DisposableEffect(browseHistory, route, route.home?.libraries,
        foregroundHub, downloadPlanVisible, downloadDirectory, route.sourceRef, view, display.density) {
        // Only foreground tabs of this authorized host can retain open panels.
        onDispose { browseHistory.filterReturn.clear() }
    }
    LaunchedEffect(route, foregroundHub, route.supported, route.selection.libraryId, showingCollections, route.hubInitialized) {
        if (foregroundHub && showingCollections && route.supported && !route.hubInitialized)
            route.loadCollectionHub(reset = true)
    }
    val staleNotice = (route.homeStale || route.catalogStale) && !route.homeRefreshing &&
        !route.catalogRefreshing && route.homeProblem == null && route.catalogProblem == null
    var staleShown by remember(route) { mutableStateOf(false) }
    LaunchedEffect(route, foregroundHub, staleNotice) {
        if (!staleNotice) staleShown = false
        else if (foregroundHub && !staleShown) {
            staleShown = true
            if (feedback.showSnackbar("刷新失败，已保留上次加载的内容", "重试", withDismissAction = true,
                    duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) route.retryStale()
        }
    }

    fun handleSubpageBack() {
        if (downloadDirectory) downloadDirectory = false
        else if (ugreenOpen) ugreenOpen = false
        else if (settings != null) closeSettings()
        else if (navigation.current != null || route.sourceRef != null) back()
        else if (managing) { managing = false; managingLibraryId = null }
    }

    fun dismissDownloadPlan() {
        downloadPlanGeneration++
        downloadPlanJob?.cancel(); downloadPlanJob = null
        downloadPlanVisible = false; downloadProposal = null; mediaDownloadBusy = false; mediaDownloadProblem = null
    }

    BackHandler(enabled = !hasSubpageOverlay || route.sourceRef != null || downloadDirectory || downloadPlanVisible) {
        if (downloadDirectory) downloadDirectory = false
        else if (downloadPlanVisible) dismissDownloadPlan()
        else if (ugreenOpen) ugreenOpen = false
        else if (settings != null) closeSettings()
        else if (navigation.current != null || route.sourceRef != null) back()
        else if (managing) { managing = false; managingLibraryId = null }
        else if (mediaTab == "settings") restoreSettingsTab()
        else if (phoneMediaShowsBack(phoneMediaPageForTab(mediaTab))) back()
        // System back on Media Center home exits cleanly to the previous main tab on both phone
        // and tablet; re-entry hydrates from local cache immediately and refreshes asynchronously.
        else onExit()
    }
    fun prepareDownloadPlan(onlySeason: Boolean, isSeries: Boolean = true) {
        downloadPlanJob?.cancel()
        val generation = ++downloadPlanGeneration
        val expected = if (libraryId != null && detailId != null) repository.catalogRef(libraryId, detailId) else null
        downloadScope = onlySeason.takeIf { isSeries }
        downloadPlanVisible = true; downloadProposal = null
        mediaDownloadBusy = true; mediaDownloadProblem = null
        downloadPlanJob = scope.launch {
            try {
                val proposal = route.prepareMediaDownloads(onlySeason && isSeries)
                val selected = preferredSource?.let(route::variant)?.takeIf { it.available }
                val choices = proposal.choices.map { choice ->
                    if (selected != null && selected.ref.itemId == choice.request.itemId && selected.ref.libraryId == choice.request.libraryId)
                        choice.copy(request = choice.request.copy(editionId = selected.editionId, variantId = selected.variantId,
                            bindingId = selected.bindingId, fileRevision = selected.fileRevision, identityEpoch = selected.identityEpoch),
                            version = selected.editionName.ifBlank { selected.displayName }, size = selected.size, resolution = selected.resolution)
                    else choice
                }
                if (generation == downloadPlanGeneration && route.isCurrentDetail(expected)) downloadProposal = proposal.copy(choices = choices)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (generation == downloadPlanGeneration && route.isCurrentDetail(expected))
                    mediaDownloadProblem = MediaProblem("无法读取下载内容", operationFeedback(failure, "请检查片源和网络后重试。"), "重试")
            } finally { if (generation == downloadPlanGeneration) mediaDownloadBusy = false }
        }
    }
    val action: (PhoneMediaAction) -> Unit = { intent ->
        val detailRef = if (libraryId != null && detailId != null) repository.catalogRef(libraryId, detailId) else null
        fun source(id: String, fromStart: Boolean = false, playDirect: Boolean = false) {
            val ref = if (detailRef != null && key(detailRef) == id) detailRef
            else route.episode(id)?.ref ?: featuredItem(id)?.ref
            if (ref != null) {
                if (playDirect) {
                    val directId = phoneMediaResolvedSource(route.sourcesFor(id), preferredSource, currentSourceId(),
                        route.hasMoreSourcesFor(id))?.let(::variantKey)
                    directId?.let(route::variant)?.let { chosen ->
                        val savedCheckpoint = if (fromStart) null else watching.items.firstOrNull {
                            it.variant.ref == ref && it.variant.variantId == chosen.variantId
                        }
                        onPlayback(chosen, fromStart, savedCheckpoint, playbackTitle(id))
                        return
                    }
                    if (route.loadingSourcesFor(id) || route.sourcesFor(id).isEmpty() && route.sourceProblem(id) == null) {
                        pendingDirectPlay = id to fromStart
                        route.preloadSources(ref)
                        return
                    }
                }
                startFromBeginning = fromStart
                val watchedSource = watching.items.firstOrNull { it.variant.ref == ref }?.variant?.let(::variantKey)
                sourceSelection = PhoneMediaSourceSelection(key(ref), selectedId = preferredSource ?: watchedSource, playOnConfirm = playDirect)
                route.openSources(ref)
            }
        }
        when (intent) {
            PhoneMediaAction.Back -> back()
            PhoneMediaAction.Downloads -> navigation = navigation.push(PhoneMediaDestination.Downloads)
            PhoneMediaAction.ViewFavorites -> {
                libraryCollectionsActive = false
                mediaTab = "libraries"
                route.chooseSelection(PhoneMediaBrowseSelection(favorite = true), PhoneMediaPage.LIBRARIES)
            }
            is PhoneMediaAction.SetView -> scope.launch { preferences.update { it.copy(catalogView = intent.view) } }.let { }
            is PhoneMediaAction.BrowseSelection -> {
                val next = intent.selection
                val normalized = if (next.kind != "series" && next.sort == MediaCatalogSort.UPDATED)
                    next.copy(sort = MediaCatalogSort.NEWEST) else next
                val destination = mediaBrowsePage(phoneMediaPageForTab(mediaTab), normalized.libraryId, normalized.kind, false)
                if (normalized != route.selection) browseHistory.resetQueryPosition(destination, normalized, filtersOpen)
                route.chooseSelection(normalized)
            }
            PhoneMediaAction.Search -> navigation = navigation.push(PhoneMediaDestination.Search())
            PhoneMediaAction.Collections -> {
                if (mediaTab == "libraries") libraryCollectionsActive = true
                else if (mediaTab == "categories") categoryCollectionsActive = true

            }
            PhoneMediaAction.CloseSearch -> navigation = navigation.closeSearch()
            is PhoneMediaAction.UpdateSearchQuery -> {
                route.editSearch(intent.query)
                if (route.searchQuery == intent.query) navigation = navigation.updateSearch { it.copy(query = route.searchQuery, submittedQuery = "") }
            }
            is PhoneMediaAction.SearchMode -> {
                navigation = navigation.updateSearch { it.copy(mode = intent.mode) }
                route.chooseSearchMode(intent.mode)
            }
            is PhoneMediaAction.SubmitSearch -> {
                route.submitSearch(intent.query)
                navigation = navigation.updateSearch { it.copy(query = route.searchQuery, submittedQuery = route.searchedQuery) }
            }
            PhoneMediaAction.LoadMoreSearch -> when (route.searchMode) {
                MediaSearchMode.WORKS -> route.loadSearch(reset = false)
                MediaSearchMode.PEOPLE -> route.loadPeople(reset = false)
                MediaSearchMode.FILES -> route.loadFiles(reset = false)
                MediaSearchMode.COLLECTIONS -> route.loadCollections(reset = false)
            }
            is PhoneMediaAction.OpenCatalogPerson -> {
                val person = route.people.firstOrNull { it.ref.libraryId == intent.libraryId && it.ref.personId == intent.personId }
                if (person != null) {
                    navigation = navigation.push(PhoneMediaDestination.Person(person.ref.libraryId, person.ref.personId, person.name))
                }
            }
            is PhoneMediaAction.OpenPerson -> libraryId?.let { targetLibrary ->
                val name = route.credits.firstOrNull { it.personId == intent.id }?.name
                    ?: route.detail?.detail?.credits?.items?.firstOrNull { it.personId == intent.id }?.name.orEmpty()
                navigation = navigation.push(PhoneMediaDestination.Person(targetLibrary, intent.id, name))
            }
            is PhoneMediaAction.AllCredits -> navigation = navigation.push(PhoneMediaDestination.Credits)
            PhoneMediaAction.LoadMorePersonWorks -> route.loadPersonWorks(reset = false)
            is PhoneMediaAction.OpenCollection -> {
                val collection = (route.collections + route.collectionHub).firstOrNull {
                    it.ref.libraryId == intent.libraryId && it.ref.collectionId == intent.collectionId
                }
                val name = collection?.name ?: "系列合集"
                navigation = navigation.push(PhoneMediaDestination.Collection(intent.libraryId, intent.collectionId, name))
            }
            is PhoneMediaAction.OpenCollectionByName -> {
                val target = intent.name.trim()
                val origin = navigation.current as? PhoneMediaDestination.Detail
                if (origin != null && target.isNotEmpty()) {
                    collectionLookup?.cancel()
                    val direct = route.detail?.card?.takeIf { it.ref == detailRef }?.officialCollection?.takeIf {
                        it.ref.libraryId == origin.libraryId && it.name.equals(target, ignoreCase = true)
                    }
                    if (direct != null) {
                        navigation = navigation.push(PhoneMediaDestination.Collection(origin.libraryId, direct.ref.collectionId, direct.name))
                    } else {
                        collectionLookup = scope.launch {
                            val result = repository.searchCollections(target, libraryId = origin.libraryId, limit = 10)
                            if (!isActive || navigation.current != origin || result.scope != repository.scope) return@launch
                            val matched = (result as? MediaReadResult.Success)?.value?.items?.singleOrNull {
                                it.ref.libraryId == origin.libraryId && it.name.equals(target, ignoreCase = true)
                            }
                            if (matched != null) {
                                route.rememberCollection(matched)
                                navigation = navigation.push(PhoneMediaDestination.Collection(matched.ref.libraryId, matched.ref.collectionId, matched.name))
                            } else {
                                notices.show(if (result is MediaReadResult.Failure) "合集加载失败，请重试" else "当前媒体库中没有唯一匹配的合集")
                            }
                        }
                    }
                }
            }
            PhoneMediaAction.LoadMoreCollectionWorks -> route.loadCollectionWorks(reset = false)
            is PhoneMediaAction.Handoff -> {
                val ref = detailRef
                if (ref != null && onHandoff != null) {
                    onHandoff(ref, route.detail?.card?.title ?: route.detail?.detail?.item?.title ?: "影视")
                }
            }
            PhoneMediaAction.Settings -> {
                if (mediaTab != "settings") settingsReturnTab = mediaTab
                mediaTab = "settings"
                route.chooseQuery(null, "all")
            }
            PhoneMediaAction.CreateLibrary -> { createLibrary = true; managing = true; managingLibraryId = null }
            PhoneMediaAction.ManageLibraries -> { createLibrary = false; managing = true; managingLibraryId = null }
            is PhoneMediaAction.ReviewMatch -> detailRef?.let {
                navigation = navigation.push(PhoneMediaDestination.Match(it.libraryId, it.itemId))
            }
            is PhoneMediaAction.EditMetadata -> detailRef?.let {
                navigation = navigation.push(PhoneMediaDestination.Editor(it.libraryId, it.itemId))
            }
            is PhoneMediaAction.RefreshMetadata -> detailRef?.let {
                navigation = navigation.push(PhoneMediaDestination.Match(it.libraryId, it.itemId, refresh = true))
            }
            is PhoneMediaAction.OpenItem -> {
                val first = route.home?.hero?.items.orEmpty()
                val homeItems = route.home?.rows.orEmpty().flatMap { it.items }
                route.catalog.firstNotNullOfOrNull { it.officialCollection?.takeIf { group -> collectionPosterKey(group.ref) == intent.id } }?.let { group ->
                    navigation = navigation.push(PhoneMediaDestination.Collection(group.ref.libraryId, group.ref.collectionId, group.name))
                }
                val episode = route.episodes.firstOrNull { key(it.ref) == intent.id }
                (route.catalog + route.searchResults + route.files.map { it.card } + route.collectionWorks + route.personWorks + first + homeItems + watching.items.map { it.card } + listOfNotNull(episode?.card)).firstOrNull { key(it.ref) == intent.id }?.let {
                    navigation = navigation.push(PhoneMediaDestination.Detail(it.ref.libraryId, it.ref.itemId))
                }
            }
            is PhoneMediaAction.Category -> {
                categoryCollectionsActive = false
                mediaTab = "categories"
                route.chooseSelection(MediaBrowsePage(PhoneMediaPage.CATEGORIES, category = intent.id)
                    .queryFrom(route.selection), PhoneMediaPage.CATEGORIES)
            }
            PhoneMediaAction.ViewAllCatalog -> {
                libraryCollectionsActive = false
                mediaTab = "libraries"
                route.chooseSelection(PhoneMediaBrowseSelection(), PhoneMediaPage.LIBRARIES)
            }
            PhoneMediaAction.ViewAllSeries -> {
                categoryCollectionsActive = false
                mediaTab = "categories"
                route.chooseSelection(PhoneMediaBrowseSelection(kind = "series"), PhoneMediaPage.CATEGORIES)
            }
            is PhoneMediaAction.SetCarouselAutoAdvance -> { scope.launch { preferences.update { it.copy(carouselAutoAdvance = intent.enabled) } } }
            is PhoneMediaAction.SetShowFeatured -> { scope.launch { preferences.update {
                it.copy(hiddenHomeSections = if (intent.show) it.hiddenHomeSections - PhoneMediaHomeSection.FEATURED else it.hiddenHomeSections + PhoneMediaHomeSection.FEATURED)
            } } }
            is PhoneMediaAction.SetDensity -> scope.launch { preferences.update { it.copy(density = intent.density) } }.let { }
            is PhoneMediaAction.SetEpisodeNumbers -> scope.launch {
                if (!preferences.update { it.copy(episodeNumbers = intent.numbers) }) notices.show("选集布局未能保存，请重试")
            }.let { }
            PhoneMediaAction.Filters -> toggleFilters()
            is PhoneMediaAction.SetFacetFilter -> {
                facetGenre = intent.filter.genre
                facetCountry = intent.filter.country
                facetYearFrom = intent.filter.yearFrom
                facetYearTo = intent.filter.yearTo
                route.chooseFacetFilter(intent.filter)
            }
            PhoneMediaAction.DownloadItem -> {
                val ref = detailRef
                val variants = ref?.let { route.sourcesFor(key(it)) }.orEmpty().filter { it.available }
                val variant = phoneMediaResolvedSource(variants, preferredSource, currentSourceId(), ref?.let { route.hasMoreSourcesFor(key(it)) } == true)
                if (ref != null && variant != null) {
                    val work = route.detail?.card
                    val request = io.github.kkwans.nasfilebrowser.download.MediaDownloadRequest(
                        libraryId = ref.libraryId, itemId = ref.itemId, editionId = variant.editionId,
                        variantId = variant.variantId, bindingId = variant.bindingId,
                        fileRevision = variant.fileRevision, identityEpoch = variant.identityEpoch,
                        workId = ref.itemId, workTitle = work?.title ?: "影视下载",
                        posterEndpoint = work?.artwork?.let { runCatching { repository.artworkEndpoint(it) }.getOrNull() },
                    )
                    downloadProposal = PhoneMediaDownloadProposal(request.workTitle, listOf(
                        PhoneMediaDownloadChoice(request, request.workTitle, variant.editionName.ifBlank { variant.displayName }, variant.size, variant.resolution)))
                    downloadScope = null; downloadPlanVisible = true; mediaDownloadProblem = null
                } else if (ref != null) {
                    prepareDownloadPlan(false, isSeries = false)
                }
            }
            PhoneMediaAction.DownloadSeason -> prepareDownloadPlan(true)
            PhoneMediaAction.DownloadSeries -> prepareDownloadPlan(false)
            is PhoneMediaAction.Sort -> route.chooseSort(intent.sort)
            is PhoneMediaAction.SelectSeason -> route.selectSeason(intent.id)
            is PhoneMediaAction.JumpToEpisode -> if (!episodeJumpBusy && route.isCurrentDetail(detailRef)) {
                episodeJumpBusy = true; episodeJumpProblem = null
                episodeJumpJob = scope.launch {
                    try {
                        val lookup = route.findEpisode(intent.seasonId, intent.number)
                        if (!route.isCurrentDetail(detailRef) || route.selectedSeason != intent.seasonId) {
                            episodeJumpProblem = MediaProblem("当前季已变化", "请重新选择目标季。", "重试")
                        } else if (lookup.episode != null) {
                            source(key(lookup.episode.ref), playDirect = true)
                        } else {
                            episodeJumpProblem = lookup.problem
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) {
                        episodeJumpProblem = MediaProblem("无法查找剧集", "请检查连接后重试。", "重试")
                    } finally {
                        if (kotlin.coroutines.coroutineContext[Job]?.isActive == true) episodeJumpBusy = false
                    }
                }
            }
            is PhoneMediaAction.Play -> if (intent.kind == MediaTargetKind.CONTINUE) {
                watching.items.firstOrNull { it.id == intent.id && watching.removing != it.id }?.let {
                    onPlayback(it.variant, intent.fromStart, it, it.displayTitle)
                }
            } else if (intent.kind == MediaTargetKind.ITEM && detailRef != null && key(detailRef) == intent.id &&
                route.detail?.detail?.item?.kind == MediaItemKind.SERIES) {
                val selectedEpisode = preferredSource?.let(route::variant)?.ref?.takeIf { selected -> route.episodes.any { it.ref == selected } }
                val continuing = watching.items.firstOrNull { checkpoint -> checkpoint.card.ref == detailRef &&
                    (route.episodes.isEmpty() || route.episodes.any { it.ref == checkpoint.variant.ref }) }
                if (selectedEpisode != null) source(key(selectedEpisode), intent.fromStart, playDirect = true)
                else {
                    val target = resolveSeriesPlayTarget(route.episodes, continuing)
                    if (target.resumeCheckpoint != null) {
                        onPlayback(target.resumeCheckpoint.variant, intent.fromStart, target.resumeCheckpoint, target.resumeCheckpoint.displayTitle)
                    } else if (target.episode != null) {
                        source(key(target.episode.ref), intent.fromStart, playDirect = true)
                    } else if (continuing != null) {
                        onPlayback(continuing.variant, intent.fromStart, continuing, continuing.displayTitle)
                    }
                }
            } else source(intent.id, intent.fromStart, playDirect = true)
            is PhoneMediaAction.RemoveContinue -> watching.items.firstOrNull { it.id == intent.id }?.let(watch::remove)
            is PhoneMediaAction.Favorite -> route.changeUserState(intent.id, intent.expectedRevision, favorite = intent.value)
            is PhoneMediaAction.Watched -> route.changeUserState(intent.id, intent.expectedRevision, watched = intent.value)
            is PhoneMediaAction.Sources -> source(intent.id)
            is PhoneMediaAction.SelectSource -> {
                val ref = route.sourceRef
                if (ref != null && route.variant(intent.id)?.available == true) {
                    sourceSelection = (sourceSelection ?: PhoneMediaSourceSelection(key(ref)))
                        .select(intent.id, available = true)
                }
            }
            is PhoneMediaAction.RecoverSource -> route.recoverSource(intent.id)
            is PhoneMediaAction.DownloadSource -> {
                val ref = route.sourceRef
                val variant = route.variant(intent.id)
                if (ref != null && variant != null) {
                    val episode = route.episodes.firstOrNull { key(it.ref) == key(ref) }
                    val work = route.detail?.card
                    val workId = if (episode != null && detailRef != null) detailRef.itemId else ref.itemId
                    val request = io.github.kkwans.nasfilebrowser.download.MediaDownloadRequest(
                        libraryId = ref.libraryId, itemId = ref.itemId, editionId = variant.editionId,
                        variantId = variant.variantId, bindingId = variant.bindingId,
                        fileRevision = variant.fileRevision, identityEpoch = variant.identityEpoch,
                        workId = workId, workTitle = work?.title ?: episode?.card?.title ?: "影视下载",
                        posterEndpoint = work?.artwork?.let { runCatching { repository.artworkEndpoint(it) }.getOrNull() },
                        seasonId = episode?.seasonId, seasonNumber = episode?.seasonNumber,
                        episodeNumber = episode?.episodeNumber,
                    )
                    val episodeLabel = episode?.episodeNumber?.let { "第 $it 集" }
                    val episodeTitle = episode?.card?.title?.trim()?.takeIf { it.isNotBlank() && it != episodeLabel }
                    val title = listOfNotNull(episodeLabel, episodeTitle.takeIf { episodeLabel != null }).joinToString(" · ").ifBlank { request.workTitle }
                    downloadProposal = PhoneMediaDownloadProposal(request.workTitle, listOf(
                        PhoneMediaDownloadChoice(request, title,
                            variant.editionName.ifBlank { variant.displayName }, variant.size, variant.resolution)))
                    downloadScope = null; downloadPlanVisible = true; mediaDownloadProblem = null
                }
            }
            is PhoneMediaAction.ConfirmSource -> {
                val ref = route.sourceRef
                val initial = sourceSelection ?: ref?.let { PhoneMediaSourceSelection(key(it)) }
                val resolved = phoneMediaResolvedSource(route.variants, initial?.selectedId ?: preferredSource, currentSourceId(), route.sourcesCursor != null)
                val selection = initial?.takeIf { resolved?.let(::variantKey) == intent.id }
                    ?.select(intent.id, available = resolved?.available == true)
                val confirmed = selection?.confirm(intent.id, ref?.let(::key).orEmpty(), intent.expectedRevision, "")
                if (confirmed != null) route.variant(confirmed)?.takeIf { it.available }?.let {
                    val playNow = sourceSelection?.playOnConfirm == true
                    preferredSource = confirmed
                    sourceSelection = null
                    route.closeSources()
                    if (playNow) onPlayback(it, startFromBeginning, null, playbackTitle(ref?.let(::key)))
                }
                if (confirmed == null) notices.show("文件源已变化，请重新选择")
            }
            is PhoneMediaAction.Retry -> when (intent.section) {
                "home" -> route.retryHome()
                "featured" -> route.retryHomeRow(MediaCatalogRowId.HERO)
                "updated" -> route.retryHomeRow(MediaCatalogRowId.RECENTLY_UPDATED_SERIES)
                "facets" -> route.loadFacets(reset = route.facets?.nextCursor == null)
                "continue" -> watch.retry()
                "catalog" -> route.retryCatalog()
                "detail" -> route.loadDetail()
                "playback" -> route.retryPlayback()
                "seasons" -> route.loadSeasons(reset = true)
                "episodes" -> route.loadEpisodes(reset = true)
                "sources" -> route.loadSources(reset = true)
                "search" -> route.retrySearch()
                "person-works" -> route.loadPersonWorks(reset = true)
                "collection-works" -> route.loadCollectionWorks(reset = route.collectionWorksCursor == null)
                "collection-hub" -> route.retryCollectionHub()
                "user-state" -> route.retryUserState()
                "credits" -> route.loadCredits(reset = true)
                else -> Unit
            }
            is PhoneMediaAction.Refresh -> when (intent.section) {
                "detail" -> route.loadDetail()
                "collection-works" -> route.loadCollectionWorks(reset = true, preserveExisting = true)
                "person-works" -> route.loadPersonWorks(reset = true, preserveExisting = true)
                "search" -> route.refreshSearch()
                else -> Unit
            }
            is PhoneMediaAction.LoadMore -> when (intent.section) {
                "catalog" -> route.loadCatalog(reset = false)
                "continue" -> watch.load(reset = false)
                "seasons" -> route.loadSeasons(reset = false)
                "episodes" -> route.loadEpisodes(reset = false)
                "sources" -> route.loadSources(reset = false)
                "search" -> when (route.searchMode) {
                    MediaSearchMode.WORKS -> route.loadSearch(reset = false)
                    MediaSearchMode.PEOPLE -> route.loadPeople(reset = false)
                    MediaSearchMode.FILES -> route.loadFiles(reset = false)
                    MediaSearchMode.COLLECTIONS -> route.loadCollections(reset = false)
                }
                "person-works" -> route.loadPersonWorks(reset = false)
                "credits" -> route.loadCredits(reset = false)
                "collection-works" -> route.loadCollectionWorks(reset = false)
                "collection-hub" -> route.loadCollectionHub(reset = false)
                else -> Unit
            }
            else -> Unit
        }
    }
    fun openLibraryManager(id: String?, section: MediaLibraryManagerSection = MediaLibraryManagerSection.LIBRARY) {
        managingLibraryId = id
        managingSection = section
        createLibrary = false
        managing = true
        settings = null
    }
    fun openLibraryFromSettings(id: String) {
        val role = route.home?.libraries?.firstOrNull { it.id == id }?.role
        if (role != null && mediaLibraryOpenDestination(role) == MediaLibraryOpenDestination.BROWSE) {
            libraryCollectionsActive = false
            mediaTab = "libraries"
            route.chooseSelection(PhoneMediaBrowseSelection(libraryId = id), PhoneMediaPage.LIBRARIES)
            route.refreshHome()
        } else openLibraryManager(id)
    }
    val activeFont = if (display.useStandardFont) standardPhoneMediaFont() else androidx.compose.ui.text.font.FontFamily.Default
    val mediaHazeState = rememberHazeState()
    val mediaThemeMode by MediaThemePreference.observe(appContext).collectAsStateWithLifecycle()
    val globalDark = MaterialTheme.colorScheme.background.luminance() <= 0.5f
    val resolvedMediaDark = when (mediaThemeMode) {
        MediaCenterThemeMode.FOLLOW_GLOBAL -> globalDark
        MediaCenterThemeMode.DARK -> true
        MediaCenterThemeMode.LIGHT -> false
    }
    val registerDarkCanvas = LocalFilewayDarkCanvasOwner.current
    val mediaCanvasOwner = remember { Any() }
    DisposableEffect(registerDarkCanvas, mediaCanvasOwner, resolvedMediaDark) {
        registerDarkCanvas(mediaCanvasOwner, resolvedMediaDark)
        onDispose { registerDarkCanvas(mediaCanvasOwner, false) }
    }
    ClientTheme(darkTheme = resolvedMediaDark) {
    CompositionLocalProvider(
        LocalMediaArtworkBinding provides binding,
        LocalPhoneMediaFont provides activeFont,
        LocalFilewayHazeState provides mediaHazeState,
        LocalContentColor provides MaterialTheme.colorScheme.onBackground,
    ) {
        MaterialTheme(
            colorScheme = MaterialTheme.colorScheme,
            typography = PhoneMediaTypography,
            shapes = MaterialTheme.shapes,
        ) {
        val settingsCanvas = if (MaterialTheme.colorScheme.background.luminance() > 0.5f) {
            MaterialTheme.colorScheme.surfaceContainerLow
        } else {
            MaterialTheme.colorScheme.background
        }
        Box(Modifier.fillMaxSize().hazeSource(mediaHazeState).background(MaterialTheme.colorScheme.background)) {
        val safe = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().consumeWindowInsets(WindowInsets.statusBars)
        val settingsSafe = Modifier.fillMaxSize().background(settingsCanvas).statusBarsPadding().consumeWindowInsets(WindowInsets.statusBars)
        val subpage = safe
        val settingsSubpage = settingsSafe
        val detailCanvas = Modifier.fillMaxSize()

        // Keep the root Media Center hub mounted underneath overlays so returning is 0ms with preserved scroll state.
        val rootInteractive = LocalFilewayPageActive.current && !hasSubpageOverlay
        CompositionLocalProvider(LocalFilewayPageActive provides rootInteractive) {
            val home = route.home
            val hasLibrary = route.catalog.isNotEmpty() || home != null && home.state != MediaCatalogHomeState.NO_LIBRARIES
            val page = phoneMediaPageForTab(mediaTab)
            val navRootModifier = Modifier.fillMaxSize().background(
                if (mediaTab == "settings") settingsCanvas else MaterialTheme.colorScheme.background
            ).then(if (rootInteractive) Modifier else Modifier.clearAndSetSemantics {})
            var ugreenSubrouteActive by remember(session.owner) {
                mutableStateOf(activeServiceSource == PhoneMediaServiceSource.UGREEN && ugreenReturnVideo != null)
            }
            val showPageExit = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout.current.isCompact
            PhoneMediaNavigationLayout(
                selected = mediaTab,
                onSelect = { target ->
                    if (target == "settings" && mediaTab != "settings") settingsReturnTab = mediaTab
                    selectRoot(target)
                },
                onExit = onExit,
                modifier = navRootModifier,
                showSourceSwitcher = ugreenConfigured,
                activeSource = activeServiceSource,
                onSelectSource = selectServiceSource,
                showChrome = !(activeServiceSource == PhoneMediaServiceSource.UGREEN && mediaTab != "settings" && ugreenSubrouteActive),
            ) { contentModifier ->
               if (mediaTab == "settings") {
                Column(contentModifier.background(settingsCanvas).statusBarsPadding().consumeWindowInsets(WindowInsets.statusBars)) {
                    PhoneMediaSettings(::restoreSettingsTab, { openLibraryManager(null) }, { settings = "provider" },
                        home?.libraries.orEmpty(), ::openLibraryFromSettings, home?.state,
                        preferences = preferences, canManageLibraries = canManageSession && (home?.actions?.can(MediaCatalogAction.CREATE_LIBRARY) == true || home?.libraries.orEmpty().any { it.role == MediaLibraryRole.OWNER }),
                        canConfigureProvider = providerConfigAvailable, onPlaybackSettings = onPlaybackSettings, onDownloadSettings = { downloadDirectory = true },
                        onMembers = if (canManageSession) ({ openLibraryManager(it, MediaLibraryManagerSection.MEMBERS) }) else null,
                        onScanHistory = if (canManageSession) ({ openLibraryManager(it, MediaLibraryManagerSection.SCAN_HISTORY) }) else null,
                        onExit = onExit.takeIf { showPageExit },
                        onFavorites = { action(PhoneMediaAction.ViewFavorites) },
                        onDownloads = { action(PhoneMediaAction.Downloads) },
                        continueCount = watching.items.size,
                        downloadCount = downloads.state.collectAsStateWithLifecycle().value.items.count { it.mediaLibraryId.isNotBlank() })
                }
               } else if (!ugreenChecked && display.activeServiceSource == PhoneMediaServiceSource.UGREEN) {
                Box(contentModifier.background(MaterialTheme.colorScheme.background))
               } else Crossfade(
                   targetState = activeServiceSource,
                   animationSpec = tween(220),
                   label = "mediaSourceSwitch",
               ) { currentServiceSource ->
               if (currentServiceSource == PhoneMediaServiceSource.UGREEN) {
                Column(contentModifier) {
                    PhoneMediaUGreenScreen(
                        session = session,
                        repository = repository,
                        imageLoader = imageLoader,
                        onBack = { if (mediaTab != "home") selectRoot("home") },
                        onPlayback = onUGreenPlayback,
                        initialVideo = ugreenReturnVideo,
                        onInitialVideoConsumed = onUGreenReturnConsumed,
                        display = display,
                        onEpisodeNumbers = { action(PhoneMediaAction.SetEpisodeNumbers(it)) },
                        embedded = true,
                        activeTab = mediaTab,
                        hostActive = rootInteractive && activeServiceSource == PhoneMediaServiceSource.UGREEN &&
                            !downloadPlanVisible && route.sourceRef == null,
                        onSwitchTab = ::selectRoot,
                        onSelectSource = selectServiceSource,
                        onExit = onExit.takeIf { showPageExit },
                        onSubrouteChanged = { ugreenSubrouteActive = it },
                    )
                }
               } else Column(
                   if (mediaTab == "home") contentModifier
                   else contentModifier.statusBarsPadding().consumeWindowInsets(WindowInsets.statusBars)
               ) {
                val homeIssue = route.homeProblem
                val sharedFailure = sameMediaFailure(homeIssue, route.catalogProblem) && route.catalog.isEmpty()
                val listIssue = route.catalogProblem.takeUnless { sharedFailure }
                val hasContent = visiblePosters.isNotEmpty() || home?.hero?.items?.isNotEmpty() == true ||
                    watching.items.isNotEmpty() || home?.rows?.any { it.items.isNotEmpty() } == true
                val heroPosters = remember(home?.hero) { home?.hero?.items.orEmpty().map(::poster) }
                val seriesPosters = remember(home?.rows) {
                    home?.rows?.firstOrNull { it.id == MediaCatalogRowId.RECENTLY_UPDATED_SERIES }?.items.orEmpty().map(::poster)
                }
                val target = PhoneMediaRefreshTarget(page, route.selection, showingCollections)
                val interactive = rootInteractive && foregroundHub && !downloadPlanVisible && route.sourceRef == null
                val activeTarget by rememberUpdatedState(target.takeIf { interactive })
                fun stillActive(): Boolean = activeTarget == target && mediaTab != "settings" &&
                    phoneMediaPageForTab(mediaTab) == page && route.selection == target.selection &&
                    navigation.current == null && route.sourceRef == null && !downloadPlanVisible
                val browseSource = MediaBrowseSource(
                    history = browseHistory,
                    project = { state, tab ->
                        val query = browseHistory.query(tab, state.selection)
                        val expanded = browseHistory.filterReturn.expanded(tab, query, route.previewFilterGeneration(tab, query))
                        route.browseProjection(state, tab, query, expanded)
                    },
                    preview = { tab ->
                        val neighbor = tab?.takeIf { stillActive() }
                        route.previewBrowsePage(neighbor, neighbor?.let { browseHistory.query(it, target.selection) })
                    },
                    select = { tab ->
                        if (stillActive() && tab.root == page &&
                            (tab.library == null || route.home?.libraries?.any { it.id == tab.library } == true) &&
                            (!tab.collections || route.canBrowseCollections)) {
                            if (page == PhoneMediaPage.LIBRARIES) libraryCollectionsActive = tab.collections
                            if (page == PhoneMediaPage.CATEGORIES) categoryCollectionsActive = tab.collections
                            if (!tab.collections) route.chooseSelection(browseHistory.query(tab, target.selection), page)
                        }
                    },
                    posterIndex = { anchor, posters -> catalogAnchorIndex(anchor, route.catalog, posters) },
                )
                PhoneMediaHome(PhoneMediaHomeState(
                scopeKey = "$navigationScope/fileway/${session.owner}",
                libraryExists = hasLibrary || route.checking,
                featured = MediaSection(heroPosters, route.checking, route.rowProblem(MediaCatalogRowId.HERO)),
                updatedSeries = MediaSection(seriesPosters, route.checking, route.rowProblem(MediaCatalogRowId.RECENTLY_UPDATED_SERIES)),
                continuing = MediaSection(watching.items.map { entry ->
                    MediaContinue(entry.id, continuePoster(entry), entry.progressLabel(), entry.progress,
                        removing = watching.removing == entry.id,
                        canStartOver = entry.card.actions.can(MediaCatalogAction.START_OVER),
                        canRemove = entry.card.actions.can(MediaCatalogAction.REMOVE_FROM_CONTINUE))
                }, watching.loading || route.checking, watching.error?.let { MediaProblem("继续观看", it, "重试") },
                    watching.hasMore && !route.homeRefreshing),
                catalog = MediaSection(visiblePosters, route.catalogLoading || route.checking, listIssue, route.catalogCursor != null && !route.catalogRefreshing),
                catalogRefreshing = route.catalogRefreshing,
                interactionBlocked = !interactive,
                categories = if (hasLibrary && route.supported) listOf(
                    MediaCategory("all", "全部"), MediaCategory("movie", "电影"),
                    MediaCategory("series", "剧集"), MediaCategory("video", "未分类"),
                ) else emptyList(),
                selectedCategory = route.filter,
                catalogTitle = when (route.filter) {
                    "movie" -> "电影"; "series" -> "剧集"; "video" -> "未分类视频"; else -> "全部影视"
                },
                canManage = home?.actions?.can(MediaCatalogAction.CREATE_LIBRARY) == true,
                canSearch = home?.capabilities?.get("search") == true,
                canSearchCollections = route.canBrowseCollections,
                carouselAutoAdvance = display.carouselAutoAdvance,
                showFeatured = display.isHomeSectionVisible(PhoneMediaHomeSection.FEATURED),
                catalogSort = route.catalogSort,
                density = display.density,
                selection = route.selection, view = view, filtersExpanded = hasLibrary && filtersOpen,
                queryCapabilities = home?.queryCapabilities, facets = route.facets, facetsLoading = route.facetsLoading,
                facetsProblem = route.facetsProblem, display = display,
                capabilitiesLoading = home == null && (route.checking || route.homeRefreshing),
                facetFilter = route.facetFilter,
                filterSummary = listOfNotNull(
                    if (route.filter != "all") "已筛选" else null,
                    phoneMediaFacetSummary(route.facetFilter)
                ).joinToString(" · ").takeIf(String::isNotBlank),
                problem = homeIssue ?: when {
                    page != PhoneMediaPage.HOME || listIssue != null -> null
                    hasContent && (home?.state == MediaCatalogHomeState.PARTIAL || home?.state == MediaCatalogHomeState.SCANNING) -> null
                    else -> when (home?.state) {
                        MediaCatalogHomeState.SCANNING -> MediaProblem("正在扫描媒体库", "已发现的内容会逐步显示。")
                        MediaCatalogHomeState.PARTIAL -> MediaProblem("部分内容仍在准备", "可以先浏览已加载的影视。")
                        MediaCatalogHomeState.SOURCE_OFFLINE -> MediaProblem("来源暂时离线", "仍可浏览已收录的资料。", "刷新")
                        MediaCatalogHomeState.RESTRICTED -> MediaProblem("当前看不到媒体内容", "查看媒体库共享权限后重试。", "刷新")
                        MediaCatalogHomeState.SERVICE_UNAVAILABLE -> MediaProblem("影视目录暂不可用", "服务器暂时无法提供目录。", "重试")
                        else -> null
                    }
                },
                collectionsSelected = showingCollections,
                collectionsSection = MediaSection(route.collectionHub, route.collectionHubLoading || !route.hubInitialized || route.checking,
                    route.collectionHubProblem ?: homeIssue, route.collectionHubCursor != null),
            ), imageLoader, { intent -> if (stillActive()) action(intent) }, Modifier.weight(1f), homeGrid, page,
                home?.libraries.orEmpty(), route.libraryFilter,
                browseSource = browseSource, onExit = onExit.takeIf { showPageExit }, navigationPreferences = display,
                showSourceSwitcher = ugreenConfigured, activeSource = activeServiceSource, onSelectSource = selectServiceSource,
                refreshing = route.refreshingTarget == target, onRefresh = {
                    if (stillActive()) route.refreshVisible(target)
                })
               }
               }
            }
        }

        // Both destinations coexist during AnimatedContent transitions. Never render the
        // outgoing slot from the live stack, or it will register the incoming page twice.
        val overlay = when {
            navigation.current == PhoneMediaDestination.Downloads -> MediaOverlay.Content(PhoneMediaDestination.Downloads)
            ugreenOpen -> MediaOverlay.UGreen
            settings != null -> MediaOverlay.Settings(settings.orEmpty())
            matchDestination != null -> MediaOverlay.Content(matchDestination)
            editorDestination != null -> MediaOverlay.Content(editorDestination)
            managing -> MediaOverlay.Manager(managingLibraryId, managingSection, createLibrary)
            navigation.current == PhoneMediaDestination.Credits && detailDestination != null ->
                MediaOverlay.Credits(detailDestination.libraryId, detailDestination.itemId)
            navigation.current is PhoneMediaDestination.Detail && detailDestination != null ->
                MediaOverlay.Content(detailDestination.copy(seasonId = null))
            collectionDestination != null -> MediaOverlay.Content(collectionDestination)
            personDestination != null -> MediaOverlay.Content(personDestination)
            navigation.current is PhoneMediaDestination.Search -> MediaOverlay.Search
            else -> null
        }

        AnimatedContent(
            targetState = overlay,
            contentKey = { it?.identity() },
            transitionSpec = {
                if (targetState != null && initialState == null) {
                    (fadeIn(tween(240)) + slideInHorizontally(tween(240)) { it / 12 }) togetherWith fadeOut(tween(180))
                } else if (targetState == null && initialState != null) {
                    fadeIn(tween(180)) togetherWith fadeOut(tween(220))
                } else {
                    fadeIn(tween(220)) togetherWith fadeOut(tween(180))
                }
            },
            label = "mediaSubpageOverlay",
        ) { page ->
            if (page != null) {
                val target = page.identity() == overlay?.identity()
                val active = target && LocalFilewayPageActive.current
                val liveAction by rememberUpdatedState(action.takeIf { active })
                val pageAction: (PhoneMediaAction) -> Unit = { intent -> liveAction?.invoke(intent) }
                val destination = (page as? MediaOverlay.Content)?.destination
                val match = destination as? PhoneMediaDestination.Match
                val editor = destination as? PhoneMediaDestination.Editor
                val collection = destination as? PhoneMediaDestination.Collection
                val personPage = destination as? PhoneMediaDestination.Person
                FilewayPredictiveBackContainer(
                    active = active && route.sourceRef == null && !downloadDirectory && !downloadPlanVisible,
                    onBack = ::handleSubpageBack,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (destination == PhoneMediaDestination.Downloads) {
                        PhoneMediaDownloads(downloads, session.account.key, ::back, onOpenDownload, subpage)
                    } else if (page == MediaOverlay.UGreen) {
                        Column(detailCanvas) {
                            PhoneMediaUGreenScreen(session, repository, imageLoader, { ugreenOpen = false }, onUGreenPlayback,
                                ugreenReturnVideo, onUGreenReturnConsumed, display,
                                onEpisodeNumbers = { action(PhoneMediaAction.SetEpisodeNumbers(it)) })
                        }
                    } else if (page is MediaOverlay.Settings) {
                        Column(if (page.section == "provider") subpage else settingsSubpage) {
                            if (page.section == "provider") PhoneMediaProviderSettings(repository, ::closeSettings)
                            else PhoneMediaSettings(::closeSettings, { openLibraryManager(null) }, { settings = "provider" },
                                route.home?.libraries.orEmpty(), ::openLibraryFromSettings, route.home?.state,
                                preferences = preferences, canManageLibraries = canManageSession && (route.home?.actions?.can(MediaCatalogAction.CREATE_LIBRARY) == true || route.home?.libraries.orEmpty().any { it.role == MediaLibraryRole.OWNER }),
                                canConfigureProvider = providerConfigAvailable, onPlaybackSettings = onPlaybackSettings, onDownloadSettings = { downloadDirectory = true },
                                onMembers = if (canManageSession) ({ openLibraryManager(it, MediaLibraryManagerSection.MEMBERS) }) else null,
                                onScanHistory = if (canManageSession) ({ openLibraryManager(it, MediaLibraryManagerSection.SCAN_HISTORY) }) else null)
                        }
                    } else if (match != null) {
                        val ref = repository.catalogRef(match.libraryId, match.itemId)
                        Column(subpage) {
                            PhoneMediaMatchRoute(repository, ref, imageLoader, onBack = ::back, onMatched = {
                                navigation = navigation.pop()
                                if (navigation.detail != null) route.loadDetail()
                                route.invalidateCatalog()
                                route.refreshHome()
                            }, initialRefresh = match.refresh)
                        }
                    } else if (editor != null) {
                        val ref = repository.catalogRef(editor.libraryId, editor.itemId)
                        PhoneMediaMetadataEditor(repository, ref, imageLoader, ::back, onSaved = {
                            navigation = navigation.pop(); route.loadDetail(); route.invalidateCatalog(); route.refreshHome()
                        }, modifier = subpage)
                    } else if (page is MediaOverlay.Manager) {
                        Column(subpage) {
                            pages.SaveableStateProvider("media-manager/${session.owner}/${page.library}/${page.section}/${page.create}") {
                                PhoneMediaLibraryManager(session, repository, { managing = false; managingLibraryId = null; settings = null }, route::refreshHome,
                                    onProvider = { settings = "provider" },
                                    onReviewItem = { ref -> navigation = navigation.push(PhoneMediaDestination.Match(ref.libraryId, ref.itemId)) },
                                    onBrowse = { id ->
                                        managing = false; managingLibraryId = null; settings = null; libraryCollectionsActive = false; mediaTab = "libraries"
                                        route.chooseSelection(PhoneMediaBrowseSelection(libraryId = id), PhoneMediaPage.LIBRARIES)
                                        route.refreshHome()
                                    },
                                    onUGreen = { managing = false; managingLibraryId = null; settings = null; ugreenOpen = true },
                                    createInitially = page.create, initiallySelectedLibraryId = page.library, initialSection = page.section)
                            }
                        }
                    } else if (page is MediaOverlay.Credits) {
                        pages.SaveableStateProvider("media-credits/${page.library}/${page.item}") {
                            val (title, section) = rememberOverlayFrame(route, page, target) {
                                val ref = repository.catalogRef(page.library, page.item)
                                if (!route.isCurrentDetail(ref)) "" to MediaSection<MediaCredit>(loading = true)
                                else route.detail?.card?.title.orEmpty() to MediaSection(route.credits.map { credit ->
                                    MediaCredit(credit.id, credit.name, formatCreditRoleLabel(credit.kind, credit.role, credit.roles),
                                        portrait = credit.portraitEndpoint?.let { MediaArtwork(endpoint = it) }, personId = credit.personId)
                                }, route.creditsLoading, route.creditsProblem, route.creditsCursor != null)
                            }
                            PhoneMediaCredits(title, section.entries, section.loading, section.problem,
                                active && section.hasMore, imageLoader, ::back, pageAction, subpage)
                        }
                    } else if (destination is PhoneMediaDestination.Detail) {
                        val pageLibrary = destination.libraryId
                        val pageItem = destination.itemId
                        pages.SaveableStateProvider("media-detail/$pageLibrary/$pageItem") {
                            val visibleRef = repository.catalogRef(pageLibrary, pageItem)
                            val details = rememberOverlayFrame(route, page, target) {
                                if (!route.isCurrentDetail(visibleRef)) {
                                    PhoneMediaDetailState(session.owner, key(visibleRef), "", "", loading = true, initialLoading = true)
                                } else {
                                    val series = route.detail?.detail?.item?.kind == MediaItemKind.SERIES
                                    val checkpoint = watching.items.firstOrNull { entry ->
                                        entry.card.ref == visibleRef &&
                                            (!series || route.episodes.isEmpty() || route.episodes.any { it.ref == entry.variant.ref })
                                    }
                                    route.detailState(session.owner, key(visibleRef), preferredSource, checkpoint)
                                        .copy(canHandoff = onHandoff != null && route.detail?.card?.actions?.can(MediaCatalogAction.PLAY) == true,
                                            jumpBusy = episodeJumpBusy, jumpProblem = episodeJumpProblem,
                                            downloadBusy = mediaDownloadBusy, downloadProblem = mediaDownloadProblem,
                                            initialLoading = route.detail == null && route.detailLoading,
                                            refreshing = route.detail != null && route.detailLoading)
                                }
                            }
                            LaunchedEffect(active, details.sourceItemId) {
                                if (!active || !route.isCurrentDetail(visibleRef)) return@LaunchedEffect
                                val id = details.sourceItemId ?: return@LaunchedEffect
                                val sourceRef = if (id == key(visibleRef)) visibleRef else route.episode(id)?.ref
                                if (route.sourcesFor(id).isEmpty() && !route.loadingSourcesFor(id) && route.sourceProblem(id) == null)
                                    sourceRef?.let(route::preloadSources)
                            }
                            PhoneMediaDetail(details, imageLoader, pageAction, detailCanvas, rememberLazyListState(), display)
                        }
                    } else if (collection != null) {
                        pages.SaveableStateProvider("media-collection/${collection.libraryId}/${collection.collectionId}") {
                            Box(detailCanvas) {
                                val works = rememberOverlayFrame(route, page, target) {
                                    if (route.collection != MediaCatalogCollectionRef(collection.libraryId, collection.collectionId))
                                        MediaSection<MediaPoster>(loading = true)
                                    else MediaSection(route.collectionWorks.map(::poster), route.collectionWorksLoading,
                                        route.collectionWorksProblem, route.collectionWorksCursor != null)
                                }
                                PhoneMediaCollectionWorks(collection.name, works.entries, works.loading,
                                    works.problem, active && works.hasMore, imageLoader, onBack = ::back, onAction = pageAction,
                                    collectionKey = "${collection.libraryId}/${collection.collectionId}")
                            }
                        }
                    } else if (personPage != null) {
                        val person = MediaCatalogPersonRef(personPage.libraryId, personPage.personId)
                        val result = route.people.firstOrNull { it.ref == person }
                        val portraitEndpoint = result?.portraitEndpoint ?: (route.credits.firstOrNull { it.personId == person.personId }
                            ?: route.detail?.detail?.credits?.items?.firstOrNull { it.personId == person.personId })?.portraitEndpoint
                        val creditRoles = (route.credits.firstOrNull { it.personId == person.personId }
                            ?: route.detail?.detail?.credits?.items?.firstOrNull { it.personId == person.personId })?.let {
                                (it.roles + listOfNotNull(it.kind.takeIf(String::isNotBlank))).distinct()
                            }.orEmpty()
                        pages.SaveableStateProvider("media-person/${person.libraryId}/${person.personId}") {
                            Box(subpage) {
                                val works = rememberOverlayFrame(route, page, target) {
                                    if (route.person != person) MediaSection<MediaPersonWorkEntry>(loading = true)
                                    else MediaSection(route.personWorks.map { MediaPersonWorkEntry(poster(it), it.structureKind) },
                                        route.personWorksLoading, route.personWorksProblem, route.personWorksCursor != null)
                                }
                                PhoneMediaPersonWorks(
                                    name = personPage.name.ifBlank { result?.name.orEmpty() },
                                    roles = result?.roles.orEmpty().ifEmpty { creditRoles },
                                    portrait = portraitEndpoint?.let { MediaArtwork(endpoint = it) },
                                    entries = works.entries,
                                    loading = works.loading,
                                    problem = works.problem,
                                    hasMore = active && works.hasMore,
                                    imageLoader = imageLoader,
                                    onBack = ::back,
                                    onAction = pageAction,
                                )
                            }
                        }
                    } else if (page == MediaOverlay.Search) {
                        pages.SaveableStateProvider("media-search/${session.owner}") {
                            Box(subpage) {
                                PhoneMediaSearch(route.searchQuery, route.searchedQuery.isNotBlank(), route.searchMode,
                                    route.searchResults.map(::poster), route.searchLoading, route.searchProblem, route.searchCursor != null,
                                    route.people, route.peopleLoading, route.peopleProblem, route.peopleCursor != null,
                                    route.files, route.filesLoading, route.filesProblem, route.filesCursor != null,
                                    route.collections, route.collectionsLoading, route.collectionsProblem, route.collectionsCursor != null,
                                    route.home?.capabilities?.get("fileSearch") == true, route.home?.capabilities?.get("collections") == true, imageLoader, action, display)
                            }
                        }
                    }
                }
            }
        }
        route.sourceRef?.let { ref ->
            PhoneMediaSourcePicker(PhoneMediaSourcesState(
                itemId = key(ref), title = route.detail?.card?.title ?: route.detail?.detail?.item?.title ?: "版本与片源",
                revision = "", selectedId = sourceSelection?.takeIf { it.itemId == key(ref) }?.selectedId
                    ?: phoneMediaResolvedSource(route.variants, preferredSource, currentSourceId(), route.sourcesCursor != null)?.let(::variantKey),
                entries = route.variants.map { variant ->
                    MediaSourceOption(variantKey(variant), variant.editionId, variant.editionName.ifBlank { "原始版本" },
                        variant.displayName, variant.sourceLabel,
                        listOfNotNull(variant.resolution, variant.size.takeIf { it > 0 }?.let(::readableSize)).joinToString(" · "),
                        available = variant.available,
                        unavailableReason = sourceStateLabel(variant.availability),
                        recoveryLabel = sourceRecoveryLabel(variant.recoveryAction),
                        current = variantKey(variant) == currentSourceId())
                },
                loading = route.sourcesLoading, busy = route.sourcesRecovering, playOnConfirm = sourceSelection?.playOnConfirm == true,
                problem = route.sourcesProblem, hasMore = route.sourcesCursor != null,
            ), action, route::closeSources)
        }
        if (downloadPlanVisible) {
            PhoneMediaDownloadConfirmation(downloadProposal, downloads, repository.scope.account, scope,
                mediaDownloadBusy, mediaDownloadProblem,
                onRetry = { prepareDownloadPlan(downloadScope == true, downloadScope != null) },
                onDismiss = ::dismissDownloadPlan,
                onProgress = {
                    dismissDownloadPlan()
                    sourceSelection = null
                    route.closeSources()
                    navigation = navigation.push(PhoneMediaDestination.Downloads)
                }, onConfirm = onDownload)
        }
        if (downloadDirectory) PhoneMediaDownloadDirectory(downloads) { downloadDirectory = false }
        io.github.kkwans.nasfilebrowser.ui.FilewayGlassSnackbarHost(
            feedback,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(
                horizontal = 16.dp,
                vertical = if (navigation.current == null && !io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout.current.useNavigationRail) 80.dp else 16.dp,
            ),
        )
        } }
    }
    }
}


private fun PhoneMediaRouteState.detailState(scope: String, id: String, selectedSource: String?, continuing: MediaCatalogContinue?): PhoneMediaDetailState {
    val data = detail
    val card = data?.card
    val item = data?.detail
    val playable = card?.actions?.can(MediaCatalogAction.PLAY) == true
    val isSeries = item?.item?.kind == MediaItemKind.SERIES
    val seriesPlayable = isSeries && episodes.any { it.card.actions.can(MediaCatalogAction.PLAY) }
    val canStart = if (isSeries) seriesPlayable else playable
    val state = card?.userState
    val selectedEpisode = selectedSource?.let(::variant)?.ref?.takeIf { selected -> episodes.any { it.ref == selected } }
    // Reuse the same admitted checkpoint and source priority as the existing
    // Play action. A percentage from another edition must not choose a source.
    val checkpoint = continuing?.takeIf { selectedEpisode == null || variantKey(it.variant) == selectedSource }
    val seriesTarget = if (isSeries) resolveSeriesPlayTarget(episodes, checkpoint, selectedEpisode) else SeriesPlayTarget()
    val playEpisode = seriesTarget.episode
    val sourceItem = if (isSeries) playEpisode?.ref?.let(::key) else if (playable) id else null
    val loadedSources = sourceItem?.let(::sourcesFor).orEmpty()
    val checkpointSource = seriesTarget.resumeCheckpoint?.variant?.takeIf { sourceItem == key(it.ref) }
        ?: checkpoint?.variant?.takeIf { !isSeries && sourceItem == key(it.ref) }
    val detailSources = (loadedSources + listOfNotNull(checkpointSource)).distinctBy(::variantKey)
    val preferred = if (isSeries && selectedEpisode == null) checkpointSource?.let(::variantKey) else selectedSource
    val effectiveSource = phoneMediaResolvedSource(detailSources, preferred, hasMore = sourceItem?.let(::hasMoreSourcesFor) == true)
    val movieResumeCheckpoint = if (!isSeries && playable) checkpoint?.takeIf {
        it.positionMs > 0L && (it.progress == null || it.progress!! < 0.95f)
    } else null
    val resolvedResumeProgress = when {
        seriesPlayable -> seriesTarget.progress?.takeIf { it > 0f && it < 1f }
        movieResumeCheckpoint != null -> movieResumeCheckpoint.progress?.takeIf { it > 0f && it < 1f }
        else -> null
    }
    val resolvedPlayLabel = when {
        seriesPlayable && playEpisode != null -> {
            val timeSuffix = seriesTarget.positionMs?.takeIf { it > 0L }?.let { " · ${formatPlaybackTime(it)}" }.orEmpty()
            if (seriesTarget.isResume) "继续第 ${playEpisode.episodeNumber} 集$timeSuffix"
            else "播放第 ${playEpisode.episodeNumber} 集"
        }
        movieResumeCheckpoint != null -> "继续播放 · ${formatPlaybackTime(movieResumeCheckpoint.positionMs)}"
        else -> "播放"
    }
    val resolvedResumeLabel = when {
        seriesPlayable && seriesTarget.isResume && playEpisode != null -> "第${playEpisode.episodeNumber}集"
        movieResumeCheckpoint != null -> formatPlaybackTime(movieResumeCheckpoint.positionMs)
        else -> null
    }
    return PhoneMediaDetailState(scope, id, item?.item?.revision?.toString().orEmpty(),
        title = card?.let { phoneMediaPosterTitle(it.title, it.structureKind, it.matchState == MediaCatalogMatchState.UNMATCHED) }
            ?: item?.item?.title.orEmpty(),
        originalTitle = card?.originalTitle, metadata = card?.let { detailSummary(it, item) }.orEmpty(),
        backdrop = card?.backdrop?.let { MediaArtwork(catalog = it) },
        poster = card?.artwork?.takeIf { it.role == "poster" }?.let { MediaArtwork(catalog = it) },
        titleArtwork = item?.artwork?.items?.firstOrNull { it.role in setOf("logo", "clearlogo") && it.status == MediaArtworkStatus.DECLARED }
            ?.let { MediaArtwork(endpoint = "/api/media-library/v1/libraries/${item.item.libraryId}/items/${item.item.id}/artwork/${it.id}") },
        links = item?.externalIds?.items.orEmpty().mapNotNull { external ->
            val kind = when (external.entityKind) { "movie" -> "movie"; "series", "tv" -> "tv"; else -> null }
            if (external.provider.lowercase() == "tmdb" && kind != null && external.value.toLongOrNull()?.let { it > 0 } == true)
                MediaDetailLink("TMDB", "https://www.themoviedb.org/$kind/${external.value}") else null
        }.distinctBy { it.url },
        files = detailSources.map { source -> MediaDetailFile(variantKey(source), source.displayName,
            listOfNotNull(source.sourceLabel.takeIf(String::isNotBlank), source.resolution,
                source.size.takeIf { it > 0 }?.let(::readableSize), sourceStateLabel(source.availability)).joinToString(" · ")) },
        overview = item?.fields?.get("plot")?.values?.firstOrNull(), canPlay = canStart, canSelectSources = canStart,
        selectedSourceId = effectiveSource?.let(::variantKey), sourceItemId = sourceItem, isSeries = item?.item?.kind == MediaItemKind.SERIES,
        canDownload = playable || seriesPlayable,
        playLabel = resolvedPlayLabel,
        resumeProgress = resolvedResumeProgress,
        resumeLabel = resolvedResumeLabel,
        sourceCount = if (canStart && loadedSources.isNotEmpty() && sourceItem?.let(::hasMoreSourcesFor) != true) loadedSources.size else null,
        sourceSummary = phoneSourceSummary(detailSources) ?: if (sourceItem?.let(::loadingSourcesFor) == true) "正在读取文件源…" else null,
        playProblem = sourceProblem(id),
        technical = technical,
        canReviewMatch = card?.actions?.can(MediaCatalogAction.EDIT_METADATA) == true && card.structureKind in setOf(
            MediaItemKind.VIDEO, MediaItemKind.MOVIE, MediaItemKind.SERIES, MediaItemKind.EPISODE),
        canEditMetadata = card?.actions?.can(MediaCatalogAction.EDIT_METADATA) == true,
        canRefreshMetadata = card?.actions?.can(MediaCatalogAction.EDIT_METADATA) == true && item?.onlineMatch != null,
        canChangeUserState = state != null && card.actions.can(MediaCatalogAction.FAVORITE) && card.actions.can(MediaCatalogAction.MARK_WATCHED),
        userStateRevision = state?.revision, favorite = state?.favorite == true,
        watched = when (card?.effectiveWatchState) {
            MediaCatalogEffectiveWatchState.WATCHED -> true
            null -> state?.manualWatched == true
            else -> false
        },
        watchStatePending = card?.effectiveWatchState in setOf(MediaCatalogEffectiveWatchState.CHECKING, MediaCatalogEffectiveWatchState.UNKNOWN),
        userStateBusy = userStateBusy || pendingUserState != null,
        userStateProblem = userStateProblem ?: pendingUserState?.let { MediaProblem("结果尚待确认", "使用原操作确认，避免重复提交。", "确认") },
        ratings = buildList {
            addAll(item?.ratings?.items.orEmpty().mapNotNull { observation ->
                val value = observation.rating
                val score = value.value ?: return@mapNotNull null
                rating(observation.id, value.provider ?: value.rawSource, value.metric, score, value.scale, value.count, value.countPrecision)
            })
            val primary = card?.primaryRating?.let { rating(it.provider, it.provider, it.metric, it.value, it.scale, null) }
            if (primary != null && none { it.source == primary.source }) add(primary)
        },
        collections = item?.collections?.items.orEmpty().map { collection ->
            listOfNotNull(collection.name, collection.number?.let { "编号 $it" }).joinToString(" · ")
        },
        credits = MediaSection(item?.credits?.items.orEmpty().map { credit ->
            MediaCredit(credit.id, credit.name, formatCreditRoleLabel(credit.kind, credit.role, credit.roles),
                portrait = credit.portraitEndpoint?.let { MediaArtwork(endpoint = it) }, personId = credit.personId)
        }, hasMore = item?.credits?.nextCursor != null),
        seasons = seasons.map { MediaSeason(it.ref.itemId, it.label) },
        seasonsLoading = seasonsLoading, seasonsHasMore = seasonsCursor != null, seasonsProblem = seasonsProblem,
        selectedSeason = selectedSeason,
        episodes = MediaSection(episodes.map { episode ->
            MediaEpisode(key(episode.ref), "第 ${episode.episodeNumber} 集", episode.card.title,
                episode.playback?.label.orEmpty(),
                image = phoneMediaEpisodeImage(episode.card.artwork?.let { MediaArtwork(catalog = it) },
                    episode.card.backdrop?.let { MediaArtwork(catalog = it) }),
                playable = episode.card.actions.can(MediaCatalogAction.PLAY),
                unavailableReason = availability(episode.card), overview = episode.overview, progress = episode.progress)
        }, episodesLoading, episodesProblem, episodesCursor != null),
        episodeSummary = card?.episodes?.collected?.let { "已收录 $it 集" },
        problem = detailProblem, loading = detailLoading || data == null && detailProblem == null ||
            isSeries && episodes.isEmpty() && (seasonsLoading || episodesLoading),
    )
}

private fun phoneSourceSummary(variants: List<MediaCatalogVariant>): String? {
    if (variants.isEmpty()) return null
    val available = variants.count { it.available }
    val editions = variants.map { it.editionId }.distinct().size
    val qualities = variants.mapNotNull { it.resolution?.takeIf(String::isNotBlank) }.distinct()
    return buildList {
        add("$available 个可用片源")
        if (editions > 1) add("$editions 个版本")
        if (qualities.isNotEmpty()) add(qualities.joinToString(" · "))
    }.joinToString(" · ")
}

private fun sourceStateLabel(state: MediaCatalogSourceAvailability): String? = when (state) {
    MediaCatalogSourceAvailability.AVAILABLE -> null
    MediaCatalogSourceAvailability.MISSING -> "文件缺失"
    MediaCatalogSourceAvailability.OFFLINE -> "来源离线"
    MediaCatalogSourceAvailability.CHANGED -> "文件已变化，需要重新核对"
    MediaCatalogSourceAvailability.UNVERIFIED -> "文件身份尚未验证"
    MediaCatalogSourceAvailability.DENIED -> "当前账号无权访问此片源"
    MediaCatalogSourceAvailability.UNAVAILABLE -> "片源暂时不可用"
    MediaCatalogSourceAvailability.UNKNOWN -> "片源状态未知"
}

private fun sourceRecoveryLabel(action: String?): String? = when (action) {
    "retry" -> "重试"
    "rescan" -> "重新扫描"
    "permission" -> "检查权限"
    else -> null
}

internal fun phoneMediaEpisodePlaybackTitle(seriesTitle: String, episodeNumber: Long, episodeTitle: String): String =
    listOfNotNull(seriesTitle.trim().takeIf(String::isNotEmpty), "第 $episodeNumber 集", episodeTitle.trim().takeIf(String::isNotEmpty))
        .joinToString(" · ")

internal fun phoneMediaRefreshOnResume(previous: Lifecycle.State?, current: Lifecycle.State): Boolean =
    current == Lifecycle.State.RESUMED && previous != null && previous != Lifecycle.State.RESUMED

internal fun phoneMediaPosterTitle(title: String, kind: MediaItemKind, unmatched: Boolean = false): String {
    val value = title.trim()
    if (value.isEmpty()) return "未命名影视"
    if (unmatched && kind == MediaItemKind.VIDEO) {
        val withoutExtension = value.replace(Regex("""(?i)\.(?:mkv|mp4|avi|mov|wmv|flv|webm|m4v|ts)$"""), "")
        val boundary = Regex("""(?i)[ ._-]+(?:18|19|20|21)[0-9]{2}(?=[ ._-]|$)""").find(withoutExtension)
            ?: Regex("""(?i)[ ._-]+(?:dvdrip|bluray|blu-ray|web-?dl|hdtv|xvid|divx|x26[45]|h\.?26[45]|hevc|ac3|aac|dts|cd[0-9]+)(?=[ ._-]|$)""").find(withoutExtension)
        val cleaned = (boundary?.let { withoutExtension.substring(0, it.range.first) } ?: withoutExtension)
            .replace(Regex("""[._]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return cleaned.ifBlank { "未命名影视" }
    }
    if (kind !in setOf(MediaItemKind.EPISODE, MediaItemKind.VIDEO)) return value
    val episode = Regex("""(?i)(?:^|[._\s-])(?:S\d{1,2})?EP?(\d{1,3})(?=$|[._\s-])""").find(value) ?: return value
    val series = value.substring(0, episode.range.first)
        .trim(' ', '.', '_', '-')
        .replace(Regex("""(?i)[._\s-]+(?:19|20)\d{2}$"""), "")
        .replace(Regex("""[._]+"""), " ")
        .trim()
    val episodeNumber = episode.groupValues[1].toIntOrNull() ?: return value
    return "${series.ifBlank { "剧集" }} · 第 $episodeNumber 集"
}

internal fun phoneMediaContinueTitle(displayTitle: String): Pair<String, String?> {
    val parts = displayTitle.split(" · ").map(String::trim).filter(String::isNotEmpty)
    return parts.firstOrNull().orEmpty() to parts.drop(1).joinToString(" · ").takeIf(String::isNotEmpty)
}

private fun continuePoster(entry: MediaCatalogContinue): MediaPoster {
    val (title, subtitle) = phoneMediaContinueTitle(entry.displayTitle)
    return poster(entry.card.copy(title = title)).copy(subtitle = subtitle ?: summary(entry.card, null))
}

// AnimatedContent keeps both pages composed until the exit animation ends.
// Retain only the last committed model in that page's composition. Reusing a
// mutable route for the departing page would paint the next item's controls.
private class OverlayFrame<T : Any>(var value: T? = null)

@Composable
private fun <T : Any> rememberOverlayFrame(
    route: PhoneMediaRouteState, page: MediaOverlay, target: Boolean, read: () -> T,
): T {
    val frame = remember(route, page.identity()) { OverlayFrame<T>() }
    if (!target) frame.value?.let { return it }
    val model = read()
    SideEffect { frame.value = model }
    return model
}

private sealed interface MediaOverlay {
    data object UGreen : MediaOverlay
    data object Search : MediaOverlay
    data class Settings(val section: String) : MediaOverlay
    data class Manager(val library: String?, val section: MediaLibraryManagerSection, val create: Boolean) : MediaOverlay
    data class Credits(val library: String, val item: String) : MediaOverlay
    data class Content(val destination: PhoneMediaDestination) : MediaOverlay
}

// A refreshed name or a different season is still the same saved page.
private fun MediaOverlay.identity(): Any {
    val target = (this as? MediaOverlay.Content)?.destination
    return when (target) {
        is PhoneMediaDestination.Collection -> Triple("collection", target.libraryId, target.collectionId)
        is PhoneMediaDestination.Person -> Triple("person", target.libraryId, target.personId)
        else -> this
    }
}

private fun collectionPosterKey(ref: MediaCatalogCollectionRef) = "collection/${ref.libraryId}/${ref.collectionId}"

internal fun catalogAnchorIndex(anchor: String, cards: List<MediaCatalogCard>, posters: List<MediaPoster>): Int {
    val exact = posters.indexOfFirst { it.id == anchor || it.gridAnchor == anchor }
    if (exact >= 0) return exact
    // A second member arriving on a later page can turn the saved movie into a collection.
    val collection = cards.firstOrNull { key(it.ref) == anchor }?.officialCollection ?: return -1
    return posters.indexOfFirst { it.id == collectionPosterKey(collection.ref) }
}

internal fun catalogPosters(cards: List<MediaCatalogCard>): List<MediaPoster> {
    val groups = cards.groupingBy { it.officialCollection?.ref }.eachCount()
    val shown = mutableSetOf<MediaCatalogCollectionRef>()
    return cards.mapNotNull { card ->
        val group = card.officialCollection
        if (group == null || groups[group.ref] == 1) return@mapNotNull poster(card)
        if (!shown.add(group.ref)) return@mapNotNull null
        poster(card).copy(id = collectionPosterKey(group.ref), title = group.name, subtitle = "电影合集",
            primaryRating = null, availability = null, cornerBadge = "合集", gridAnchor = key(card.ref))
    }
}

internal fun poster(card: MediaCatalogCard): MediaPoster {
    val badge = when (card.structureKind) {
        MediaItemKind.SERIES -> card.episodes?.collected?.let { "共${it}集" }
        else -> card.duration?.seconds?.takeIf { it >= 60 }?.let { "${(it / 60).toInt()}分钟" }
            ?: card.size?.takeIf { it > 0L }?.let { io.github.kkwans.nasfilebrowser.ui.readableSize(it) }
    }
    val countriesLabel = card.countries.filter(String::isNotBlank).take(2).joinToString("/")
    val categoryLabels = phoneMediaGenreLabels(card.contentCategories).take(2).joinToString(" · ")
    val kindLabel = when (card.structureKind) {
        MediaItemKind.SERIES -> "剧集"
        MediaItemKind.MOVIE -> "电影"
        else -> null
    }
    val metaLine = listOfNotNull(
        card.year?.toString(),
        countriesLabel.takeIf(String::isNotBlank),
        categoryLabels.takeIf(String::isNotBlank) ?: kindLabel,
        badge,
    ).distinct().joinToString(" · ")
    val summaryLine = listOfNotNull(
        card.originalTitle?.takeIf { it.isNotBlank() && !it.equals(card.title, ignoreCase = true) },
        card.officialCollection?.name?.takeIf(String::isNotBlank)?.let { "收录于「$it」" },
    ).joinToString(" · ").takeIf(String::isNotBlank)
    return MediaPoster(
        id = key(card.ref), title = phoneMediaPosterTitle(card.title, card.structureKind, card.matchState == MediaCatalogMatchState.UNMATCHED),
        subtitle = listOfNotNull(card.year?.toString(), card.episodes?.collected?.let { "收录${it}集" },
            "未识别".takeIf { card.matchState == MediaCatalogMatchState.UNMATCHED }, "待确认".takeIf { card.matchState == MediaCatalogMatchState.NEEDS_REVIEW }).joinToString(" · "),
        poster = card.artwork?.takeIf { it.role == "poster" }?.let { MediaArtwork(catalog = it) },
        backdrop = card.backdrop?.let { MediaArtwork(catalog = it) },
        primaryRating = card.primaryRating?.let { rating(it.provider, it.provider, it.metric, it.value, it.scale, null) },
        availability = availability(card),
        cornerBadge = badge,
        metaLine = metaLine.takeIf(String::isNotBlank),
        summaryLine = summaryLine,
        canPlay = card.actions.can(MediaCatalogAction.PLAY), series = card.structureKind == MediaItemKind.SERIES,
    )
}

private fun detailSummary(card: MediaCatalogCard, detail: MediaItemDetail?): String {
    val countries = card.countries.ifEmpty {
        detail?.fields?.get("country")?.values?.let(::phoneMediaGenreLabels).orEmpty()
    }.filter(String::isNotBlank).joinToString("/")
    val year = card.year?.toString()
    val runtimeMinutes = card.duration?.seconds?.takeIf { it >= 60 }?.let { (it / 60).toInt() }
        ?: detail?.fields?.get("runtime")?.values?.firstOrNull()?.toIntOrNull()?.takeIf { it > 0 }
    val runtimeLabel = runtimeMinutes?.let { "${it}分钟" }
    return listOfNotNull(
        if (year != null && countries.isNotEmpty()) "$year($countries)" else year ?: countries.takeIf(String::isNotBlank),
        runtimeLabel,
        detail?.fields?.get("genre")?.values?.let { phoneMediaGenreLabels(it).joinToString(" · ").takeIf(String::isNotBlank) },
        "待确认".takeIf { card.matchState == MediaCatalogMatchState.NEEDS_REVIEW },
        "未匹配".takeIf { card.matchState == MediaCatalogMatchState.UNMATCHED },
    ).joinToString("  ")
}

private fun summary(card: MediaCatalogCard, detail: MediaItemDetail?) = listOfNotNull(
    card.year?.toString(),
    detail?.fields?.get("genre")?.values?.let { phoneMediaGenreLabels(it).joinToString(" / ").takeIf(String::isNotBlank) },
    card.episodes?.collected?.let { "已收录 $it 集" },
    card.duration?.seconds?.takeIf { it >= 60 }?.let { "${(it / 60).toInt()} 分钟" },
    "待确认".takeIf { card.matchState == MediaCatalogMatchState.NEEDS_REVIEW },
    "未匹配".takeIf { card.matchState == MediaCatalogMatchState.UNMATCHED },
).joinToString(" · ")

internal fun phoneMediaGenreLabels(values: List<String>): List<String> {
    val names = mapOf(
        "action" to "动作", "adventure" to "冒险", "animation" to "动画", "comedy" to "喜剧",
        "crime" to "犯罪", "documentary" to "纪录片", "drama" to "剧情", "family" to "家庭",
        "fantasy" to "奇幻", "history" to "历史", "horror" to "恐怖", "music" to "音乐",
        "mystery" to "悬疑", "romance" to "爱情", "science fiction" to "科幻",
        "sci-fi" to "科幻", "sci-fi & fantasy" to "科幻", "thriller" to "惊悚", "war" to "战争", "western" to "西部",
    )
    return values.map { names[it.trim().lowercase()] ?: it.trim() }.filter(String::isNotBlank).distinct().take(3)
}

private fun availability(card: MediaCatalogCard) = when (card.availability) {
    MediaCatalogAvailability.OFFLINE -> "来源离线"
    MediaCatalogAvailability.MISSING -> "片源暂不可用"
    MediaCatalogAvailability.CHECKING -> "正在检查片源"
    else -> null
}

private fun rating(id: String, source: String, metric: MediaRatingMetric, value: Double, scale: Double?, count: Long?, countPrecision: String? = null): MediaRating {
    val name = when (source.lowercase()) {
        "douban" -> "豆瓣"
        "imdb" -> "IMDb"
        "rottentomatoes", "rotten_tomatoes" -> "烂番茄"
        "tmdb" -> "TMDB"
        else -> source
    }
    val score = formatMediaRating(value, scale, metric)
    return MediaRating(id, name, score, when (metric) {
        MediaRatingMetric.CRITIC_APPROVAL, MediaRatingMetric.CRITIC_AVERAGE -> "影评人"
        MediaRatingMetric.AUDIENCE_APPROVAL -> "观众"
        else -> null
    }, phoneMediaRatingCountLabel(source, count, countPrecision), detailValue = score)
}

internal fun phoneMediaRatingCountLabel(source: String, count: Long?, countPrecision: String? = null): String? {
    count ?: return null
    val unit = when (source.lowercase()) {
        "douban" -> "人评价"
        "imdb" -> "票"
        else -> return null
    }
    val lowerBound = if (countPrecision == "lower_bound") "+" else ""
    return "${String.format(Locale.ROOT, "%,d", count)}$lowerBound $unit"
}

private data class SeriesPlayTarget(
    val episode: MediaCatalogEpisode? = null,
    val isResume: Boolean = false,
    val progress: Float? = null,
    val positionMs: Long? = null,
    val resumeCheckpoint: MediaCatalogContinue? = null,
)

private fun resolveSeriesPlayTarget(
    episodes: List<MediaCatalogEpisode>,
    checkpoint: MediaCatalogContinue?,
    selectedEpisode: MediaCatalogRef? = null,
): SeriesPlayTarget {
    if (selectedEpisode != null) {
        val chosen = episodes.firstOrNull { it.ref == selectedEpisode }
        val chosenResume = checkpoint?.takeIf { it.variant.ref == selectedEpisode && it.positionMs > 0L && (it.progress == null || it.progress!! < 0.95f) }
        return SeriesPlayTarget(
            episode = chosen,
            isResume = chosenResume != null || (chosen?.progress?.let { it > 0.01f && it < 0.95f } == true),
            progress = chosenResume?.progress ?: chosen?.progress,
            positionMs = chosenResume?.positionMs,
            resumeCheckpoint = chosenResume,
        )
    }
    if (checkpoint != null) {
        val cpEpisode = episodes.firstOrNull { it.ref == checkpoint.variant.ref }
        val finished = (checkpoint.progress != null && checkpoint.progress!! >= 0.95f) ||
            cpEpisode?.card?.effectiveWatchState == MediaCatalogEffectiveWatchState.WATCHED
        if (finished && cpEpisode != null) {
            val next = episodes.dropWhile { it.ref != cpEpisode.ref }.drop(1)
                .firstOrNull { it.card.actions.can(MediaCatalogAction.PLAY) }
            if (next != null) {
                return SeriesPlayTarget(episode = next, isResume = false)
            }
        } else if (cpEpisode != null) {
            val hasResume = checkpoint.positionMs > 0L || (checkpoint.progress?.let { it > 0f && it < 0.95f } == true)
            return SeriesPlayTarget(
                episode = cpEpisode,
                isResume = hasResume,
                progress = checkpoint.progress,
                positionMs = checkpoint.positionMs.takeIf { it > 0L },
                resumeCheckpoint = checkpoint.takeIf { hasResume },
            )
        }
    }
    val inProgressEp = episodes
        .filter { ep ->
            ep.card.actions.can(MediaCatalogAction.PLAY) &&
                ep.card.effectiveWatchState != MediaCatalogEffectiveWatchState.WATCHED &&
                (ep.progress ?: 0f).let { it > 0.01f && it < 0.95f }
        }
        .maxByOrNull { it.progressUpdatedAt ?: 0L }
    if (inProgressEp != null) {
        return SeriesPlayTarget(
            episode = inProgressEp,
            isResume = true,
            progress = inProgressEp.progress,
        )
    }
    val lastWatched = episodes.lastOrNull {
        it.card.effectiveWatchState == MediaCatalogEffectiveWatchState.WATCHED || (it.progress ?: 0f) >= 0.95f
    }
    if (lastWatched != null) {
        val next = episodes.dropWhile { it.ref != lastWatched.ref }.drop(1)
            .firstOrNull { it.card.actions.can(MediaCatalogAction.PLAY) }
        if (next != null) {
            return SeriesPlayTarget(episode = next, isResume = false)
        }
    }
    val first = episodes.firstOrNull { it.card.actions.can(MediaCatalogAction.PLAY) }
    return SeriesPlayTarget(episode = first, isResume = false)
}

private fun formatPlaybackTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    else String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
}
