package io.github.kkwans.fileway.tv.medialibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import io.github.kkwans.fileway.tv.LocalTvRibbon
import io.github.kkwans.fileway.tv.LocalTvRibbonDark
import io.github.kkwans.fileway.tv.LocalTvLayout
import io.github.kkwans.fileway.tv.LocalTvDisplay
import androidx.compose.ui.Alignment
import io.github.kkwans.fileway.tv.TvDestination
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.fetch.Fetcher
import coil3.fetch.FetchResult
import coil3.fetch.ImageFetchResult
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import coil3.request.allowRgb565
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kkwans.fileway.tv.LocalTvInteractive
import io.github.kkwans.fileway.tv.TvRemoteDialogKeys
import io.github.kkwans.fileway.tv.tvCatalogRequestCacheLimit
import io.github.kkwans.fileway.tv.tvTextStyle
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.download.MediaDownloadRequest
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.LinkedHashMap
import java.util.Locale

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable internal fun TvMediaRoute(
    session: SessionContext,
    repository: MediaLibraryRepository,
    imageLoader: ImageLoader,
    onExit: () -> Unit,
    onHomeReady: () -> Unit,
    onPreview: (List<TvMediaCard>) -> Unit,
    currentSourceId: () -> String?,
    lastPlayed: () -> MediaCatalogRef?,
    destination: TvDestination?,
    playing: Boolean,
    onFiles: () -> Unit,
    onPersonalFiles: () -> Unit,
    onPlayback: (MediaCatalogVariant, Boolean, MediaCatalogContinue?, (() -> Boolean)?) -> Unit,
    onDownload: (List<MediaDownloadRequest>) -> Unit,
    onUGreenPlayback: (io.github.kkwans.nasfilebrowser.data.UGreenVideo, io.github.kkwans.nasfilebrowser.data.UGreenDetail, io.github.kkwans.nasfilebrowser.data.UGreenFile, Long) -> Unit,
    downloads: io.github.kkwans.fileway.tv.TvDownloadController? = null,
    onOpenDownload: ((io.github.kkwans.nasfilebrowser.download.DownloadRecord) -> Unit)? = null,
    onAllDownloads: (() -> Unit)? = null,
    openDownloadsToken: Long = 0L,
    onLibraryColumns: ((Int) -> Unit)? = null,
    onConfigureUGreen: (() -> Unit)? = null,
) {
    val ribbon = LocalTvRibbon.current
    val interactive = LocalTvInteractive.current && ribbon.bodyActive
    val display = LocalTvDisplay.current
    var ugreenAvailable by remember(repository) { mutableStateOf(false) }
    var ugreenChecked by remember(repository) { mutableStateOf(false) }
    LaunchedEffect(repository, display.homeMediaSource, display.libraryMediaSource, destination) {
        if (!ugreenAvailable || !ugreenChecked) {
            ugreenAvailable = repository.ugreenLibraries() is MediaReadResult.Success
            ugreenChecked = true
        }
    }
    var librarySource by remember(display.libraryMediaSource, ugreenAvailable) {
        mutableStateOf(
            if (ugreenAvailable) display.libraryMediaSource
            else io.github.kkwans.fileway.tv.TvMediaSource.FILEWAY
        )
    }
    val health by session.api.sessionHealth.collectAsState()
    val account = MediaAccountScope(session.profile.id, session.profile.sourceRevision, session.account.key, session.account.userId)
    if (repository.scope != MediaSessionScope(account, session.owner, session.generation) ||
        session.api.identity.id != account.userId ||
        health?.code == SessionHealthCode.ACCOUNT_CHANGED || health?.code == SessionHealthCode.EXPIRED) {
        SideEffect { onPreview(emptyList()) }
        if (destination != null) {
            TvMediaTheme(LocalTvRibbonDark.current) {
                Column(Modifier.fillMaxSize().padding(top = LocalTvLayout.current.contentTop)) {
                    MediaStatus("登录状态已变化，请重新登录。")
                    MediaAction("浏览文件", onFiles)
                }
            }
        }
        return
    }
    val scope = rememberCoroutineScope()
    val route = remember(session, repository, scope) { TvMediaRouteState(session, repository, scope) }
    val watch = route.watch
    val context = LocalContext.current
    val art = remember(session, repository, context, route.accessRevision) { TvCatalogArtworkRequests(session, repository, context) }
    val holder = key(route.accessRevision) { rememberSaveableStateHolder() }
    val homeScroll = rememberLazyListState()
    // Use one policy for the lifetime of this authorized list. An unknown RAM
    // classification keeps the existing window, as does a low-RAM device.
    val useRowPrefetch = remember(context) {
        context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == false
    }
    val rowPrefetch = remember(route, route.accessRevision, useRowPrefetch) {
        if (useRowPrefetch) LibraryRowPrefetch() else null
    }
    val libraryScroll = if (rowPrefetch == null) {
        val libraryWindow = remember { LazyLayoutCacheWindow(ahead = 24.dp, behind = 24.dp) }
        rememberLazyListState(cacheWindow = libraryWindow)
    } else key(route, route.accessRevision) { rememberLazyListState(prefetchStrategy = rowPrefetch) }
    val anchors = remember(route, route.accessRevision) { mutableMapOf<TvDestination, TvMediaFocusTarget>() }
    val favoriteAnchor = remember(route, route.accessRevision) { FavoriteAnchor() }
    DisposableEffect(route) { onDispose { route.close() } }
    LaunchedEffect(route) { route.start("all") }
    LaunchedEffect(route.supported) { if (!route.supported) anchors.clear() }
    val previews = remember(art, route.home, route.privateShelf) {
        (route.home?.hero?.items.orEmpty() + route.privateShelf).asSequence().distinctBy { it.ref }
            .filter { it.artwork != null || it.backdrop != null }.take(6).map { tvCard(it, art) }.toList()
    }
    SideEffect { onPreview(previews) }
    if (destination == null) return
    val watching by watch.state.collectAsState()
    val ownerLifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycle by ownerLifecycle.currentStateFlow.collectAsState()
    val canPoll by rememberUpdatedState(!playing && LocalTvInteractive.current)
    LaunchedEffect(route, route.home?.state, playing, ownerLifecycle, lifecycle) {
        if (!playing && lifecycle.isAtLeast(Lifecycle.State.RESUMED) && route.home?.state == MediaCatalogHomeState.SCANNING) {
            while (isActive) {
                delay(5_000)
                if (canPoll && ownerLifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) route.pollScanningHome()
            }
        }
    }
    key(destination, route.supported, route.accessRevision) {
        val navigation = remember { TvMediaNavigation() }
        val sourceJourney = remember { TvMediaSourceJourney() }
        val detailHolder = rememberSaveableStateHolder()
        val entry = navigation.current
        val page = entry.page
        val libraryOnly = destination == TvDestination.LIBRARY
        val favorites = destination == TvDestination.FAVORITES
        val history = destination == TvDestination.HISTORY
        // A direct favorites read does not turn a failed HOME into a valid home screen.
        val homeRows = if (favorites || route.home != null) route.homeRows else emptyList()
        val savedRow = homeRows.firstOrNull { it.rowId == MediaCatalogRowId.FAVORITES }
        val favoritesVisible = (favorites || destination == TvDestination.HOME) && page == TvMediaPage.Root &&
            !playing && LocalTvInteractive.current && lifecycle.isAtLeast(Lifecycle.State.RESUMED)
        if (favoritesVisible) DisposableEffect(route) {
            route.enterFavoritesView()
            onDispose { route.leaveFavoritesView() }
        }
        val favoriteAccess = favorites && favoritesVisible && route.canReadFavorites &&
            !route.userStateBusy && route.favoriteBusy == null
        val favoriteStatus = tvFavoriteStatus(savedRow, route.canReadFavorites, route.checking,
            route.favoritesPending, route.favoritesBudget.paused, route.favoritesHomeError)
        val resumeFavorites = favoriteAccess && route.favoritesPending
        LaunchedEffect(route, resumeFavorites) {
            if (resumeFavorites) route.resumeFavorites(favoriteAnchor.id, favoriteAnchor.index)
        }
        val moreFavorites: (() -> Unit)? = savedRow?.cursor?.takeIf { favoriteAccess }?.let { cursor ->
            { route.continueHomeRow(MediaCatalogRowId.FAVORITES, cursor) }
        }
        DisposableEffect(route, favorites) {
            route.setBrowsingFavorites(favorites)
            onDispose { route.setBrowsingFavorites(false) }
        }
        // Seed once per entry. Scan polls must not restart a failed append or
        // discard an in-progress full list. The initial home read may arrive late.
        LaunchedEffect(route, favoriteAccess) {
            if (favoriteAccess) route.ensureFavorites()
        }
        val loadDeferred = route.deferredCatalog && (libraryOnly || destination == TvDestination.HOME) &&
            page == TvMediaPage.Root && !playing && LocalTvInteractive.current && lifecycle.isAtLeast(Lifecycle.State.RESUMED)
        LaunchedEffect(route, loadDeferred) {
            if (loadDeferred && route.deferredCatalog) route.loadCatalog(reset = true)
        }
        LaunchedEffect(destination, route.homeRefreshing, route.supported) {
            if (history && route.supported && !route.homeRefreshing && page == TvMediaPage.Root) watch.load()
        }
        val searching = destination == TvDestination.SEARCH || page == TvMediaPage.Collections
        val ugreenOpen = page == TvMediaPage.UGreen
        val useUGreenHome = destination == TvDestination.HOME && page == TvMediaPage.Root &&
            display.homeMediaSource == io.github.kkwans.fileway.tv.TvMediaSource.UGREEN && ugreenAvailable
        val useUGreenLibrary = libraryOnly && page == TvMediaPage.Root &&
            librarySource == io.github.kkwans.fileway.tv.TvMediaSource.UGREEN && ugreenAvailable
        val waitingUGreenStartup = page == TvMediaPage.Root && !ugreenChecked && (
            (destination == TvDestination.HOME && display.homeMediaSource == io.github.kkwans.fileway.tv.TvMediaSource.UGREEN) ||
            (libraryOnly && display.libraryMediaSource == io.github.kkwans.fileway.tv.TvMediaSource.UGREEN)
        )
        val ugreenRootActive = useUGreenHome || useUGreenLibrary
        val downloadsOpen = page == TvMediaPage.Downloads
        val downloadItems: List<io.github.kkwans.nasfilebrowser.download.DownloadRecord> =
            downloads?.state?.collectAsStateWithLifecycle()?.value?.items ?: emptyList()
        val offlineMediaCount = remember(downloadItems, session) {
            downloadItems.count {
                it.mediaDownload && it.complete &&
                    it.accountKey == session.account.key &&
                    it.profileId == session.profile.id &&
                    it.sourceRevision == session.profile.sourceRevision &&
                    it.localUri.isNotBlank()
            }
        }
        val personPage = page as? TvMediaPage.Person
        val collectionPage = (page as? TvMediaPage.Collection)?.ref
        val detailPage = page as? TvMediaPage.Detail
        val detailRef = detailPage?.let { route.detail?.card?.ref ?: it.ref }
        val libraryId = detailRef?.libraryId
        val itemId = detailRef?.itemId
        val creditsPage = entry.credits
        val episodesPage = entry.episodes
        val pageScope = key(entry.id) { rememberCoroutineScope() }
        var filtersOpen by remember { mutableStateOf(false) }
        var watchMenu by remember { mutableStateOf<MediaCatalogContinue?>(null) }
        var startFromBeginning by remember { mutableStateOf(false) }
        var downloadBusy by remember(entry.id) { mutableStateOf(false) }
        var downloadError by remember(entry.id) { mutableStateOf<String?>(null) }
        var restoreTarget by remember(entry.id) {
            mutableStateOf(entry.focus?.takeUnless { it.isRemovedSearchTarget(route.removedSearchTarget) })
        }
        var entered by remember(entry.id) { mutableStateOf(false) }
        var playbackOrigin by remember(entry.id) { mutableStateOf<TvMediaFocusTarget?>(null) }
        val detailActions = remember(entry.id) { mutableMapOf<TvMediaFocusTarget, FocusRequester>() }
        val heroFocusIds = route.home?.hero?.items.orEmpty().map { tvMediaKey(it.ref) }
        val continueFocusIds = watching.items.map { it.id }
        val posterFocusIds = (homeRows.flatMap { it.items } + route.privateShelf + route.catalog).map { tvMediaKey(it.ref) }.distinct()
        val entryFocusTarget = when {
            page == TvMediaPage.Discovery -> TvMediaFocusTarget("collection-back", "search-collection")
            detailRef != null && episodesPage -> route.episodes.firstOrNull { it.card.actions.can(MediaCatalogAction.PLAY) }
                ?.let { TvMediaFocusTarget(tvMediaKey(it.ref), "episode") }
                ?: TvMediaFocusTarget(tvMediaKey(detailRef), "episodes-back")
            detailRef != null && route.detail == null && route.detailLoading -> null
            detailRef != null -> TvMediaFocusTarget(tvMediaKey(detailRef), when {
                route.detail?.card?.structureKind == MediaItemKind.SERIES ||
                    route.detail?.card?.actions?.can(MediaCatalogAction.PLAY) == true -> "detail-play"
                route.detail?.card?.structureKind?.let(::tvCanBrowseSources) == true -> "detail-sources"
                else -> "detail-back"
            })
            personPage != null -> TvMediaFocusTarget("person-back", "search-person")
            collectionPage != null -> TvMediaFocusTarget("collection-back", "search-collection")
            ugreenOpen || ugreenRootActive || waitingUGreenStartup -> null
            favorites && favoriteStatus.waitForFirstCard -> null
            favorites -> TvMediaFocusTarget(savedRow?.items?.firstOrNull()?.ref?.let(::tvMediaKey) ?: "catalog", "favorite")
            history -> TvMediaFocusTarget(watching.items.firstOrNull()?.id ?: "catalog", "history")
            searching && route.supported -> TvMediaFocusTarget("search-field", "search")
            libraryOnly && !tvHasCatalogContent(route.home?.state) ->
                TvMediaFocusTarget("files", "navigation")
            libraryOnly -> route.catalog.firstOrNull()?.let { TvMediaFocusTarget(tvMediaKey(it.ref), "poster") }
                ?: TvMediaFocusTarget(route.filter, "category")
            !libraryOnly && route.homeError != null && posterFocusIds.isEmpty() && heroFocusIds.isEmpty() && continueFocusIds.isEmpty() -> TvMediaFocusTarget("retry", "navigation")
            else -> resolveTvRibbonHomeFocus(continueFocusIds, heroFocusIds, posterFocusIds)
                ?: if (route.checking) null else TvMediaFocusTarget("files", "navigation")
        }
        val available = LocalTvInteractive.current
        LaunchedEffect(available, route.home, watching, entryFocusTarget) {
            if (available && destination == TvDestination.HOME && page == TvMediaPage.Root &&
                route.home != null && entryFocusTarget != null && watch.state.value == watching && !watching.loading) onHomeReady()
        }
        fun restore(id: String?, origin: String?) {
            restoreTarget = if (id != null && origin != null) TvMediaFocusTarget(id, origin) else null
        }
        fun cancelRestore() {
            navigation.cancelRestore()
            entered = true
            restoreTarget = null
        }
        fun activatePage() {
            val next = navigation.current
            val nextPage = next.page
            // Resolve the selected credit before closing the detail/credits it came from.
            if (nextPage is TvMediaPage.Person) route.openPerson(nextPage) else route.closePerson()
            if (nextPage is TvMediaPage.Detail) {
                route.pauseCollectionAppend()
                route.openDetail(nextPage.ref, next.season, nextPage.episode)
            } else route.closeDetail()
            if (nextPage is TvMediaPage.Collection && nextPage.ref != route.collectionRef) {
                route.openCollection(nextPage.ref, nextPage.name)
            } else if (nextPage !is TvMediaPage.Collection && nextPage !is TvMediaPage.Detail) route.closeCollection()
        }
        fun push(next: TvMediaPage) {
            if (navigation.current !== entry) return
            entry.season = route.selectedSeason
            navigation.push(next)
            activatePage()
        }
        fun back() {
            if (navigation.current !== entry) return
            when {
                filtersOpen -> filtersOpen = false
                route.sourceRef != null -> { route.closeSources(); restoreTarget = entry.focus }
                episodesPage -> {
                    entry.episodes = false
                    restore(tvMediaDetailFocusId(libraryId, itemId), "detail-all-episodes")
                }
                creditsPage -> {
                    entry.credits = false
                    route.closeCredits()
                    restore(tvMediaDetailFocusId(libraryId, itemId), "detail-play")
                }
                navigation.pop() -> {
                    detailHolder.removeState(entry.id)
                    activatePage()
                }
                else -> onExit()
            }
        }
        val activeMenu = watchMenu?.takeIf { chosen -> watching.items.any { it === chosen } }
        LaunchedEffect(watchMenu, activeMenu) {
            val stale = watchMenu ?: return@LaunchedEffect
            if (activeMenu == null) {
                watchMenu = null
                val replacement = watching.items.firstOrNull { it.id == stale.id } ?: watching.items.firstOrNull()
                restoreTarget = replacement?.let { TvMediaFocusTarget(it.id, "continue") } ?: entryFocusTarget
            }
        }
        if (page != TvMediaPage.Root || filtersOpen || activeMenu != null || route.sourceRef != null) ribbon.Hide()
        val visibleCards = remember(homeRows, route.home, route.privateShelf, route.catalog, watching.items) {
            (route.catalog + route.privateShelf + homeRows.flatMap { it.items } +
                route.home?.hero?.items.orEmpty() + watching.items.map { it.card }).distinctBy { it.ref }
        }
        val byRef = remember(visibleCards) { visibleCards.associateBy { tvMediaKey(it.ref) } }
        fun titleArtwork(item: MediaItemDetail?): TvMediaArtwork? {
            val logo = item?.artwork?.items?.firstOrNull {
                it.role in setOf("logo", "clearlogo") && it.status == MediaArtworkStatus.DECLARED
            } ?: return null
            return art.forEndpoint("/api/media-library/v1/libraries/${item.item.libraryId}/items/${item.item.id}/artwork/${logo.id}")
        }
        val synopsisCache = remember(repository, route.accessRevision) {
            object : LinkedHashMap<Pair<MediaCatalogRef, Long>, TvCinemaPreviewDetails>(24, .75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<MediaCatalogRef, Long>, TvCinemaPreviewDetails>?): Boolean =
                    size > 24
            }
        }
        val synopsis: suspend (String) -> TvCinemaPreviewDetails? = lookup@{ id ->
            val current = byRef[id] ?: return@lookup null
            if (!current.actions.can(MediaCatalogAction.OPEN_DETAILS)) return@lookup null
            val cacheKey = current.ref to current.revision
            synopsisCache[cacheKey]?.let { return@lookup it }
            val result = repository.catalogDetail(current.ref) as? MediaReadResult.Success ?: return@lookup null
            if (result.scope != repository.scope) return@lookup null
            val detail = result.value as? MediaCatalogDetail.Complete ?: return@lookup null
            if (detail.card?.ref != current.ref) return@lookup null
            val plot = detail.detail.fields["plot"]?.values?.firstOrNull()?.trim()?.take(360)
            TvCinemaPreviewDetails(plot?.takeIf(String::isNotBlank), titleArtwork(detail.detail))
                .also { synopsisCache[cacheKey] = it }
        }
        val progressByRef = remember(watching.items) { watching.items.associateBy { it.card.ref } }
        fun presented(card: MediaCatalogCard): TvMediaCard =
            tvCard(route.confirmedCard(card), art).copy(progress = progressByRef[card.ref]?.progress?.coerceIn(0f, 1f))
        LaunchedEffect(route.favoriteNotice) {
            if (route.favoriteNotice != null) { delay(2800); route.clearFavoriteNotice() }
        }
        DisposableEffect(navigation) {
            onDispose { route.closeDetail(); route.closeCollection(); route.closePerson() }
        }
        LaunchedEffect(route.detail, creditsPage) {
            if (creditsPage && route.detail != null) route.openCredits()
        }
        LaunchedEffect(interactive, ribbon.enterRevision, entry.id, entryFocusTarget) {
            if (!interactive) {
                entered = false
                restoreTarget = null
            } else if (!entered && !playing && playbackOrigin == null && !ugreenOpen && !ugreenRootActive && !waitingUGreenStartup && entryFocusTarget != null) {
                entered = true
                val previous = entry.focus ?: anchors[destination].takeIf { page == TvMediaPage.Root }
                restoreTarget = previous?.takeUnless {
                    (it.origin == "navigation" && it.id in setOf("files","retry") && entryFocusTarget.origin != "navigation") ||
                        it.isRemovedSearchTarget(route.removedSearchTarget)
                } ?: entryFocusTarget
            }
        }
        // A focused retry or a temporary Back action may have disappeared with its placeholder.
        LaunchedEffect(interactive, entry.id, entryFocusTarget, route.detailLoading) {
            val target = entryFocusTarget ?: return@LaunchedEffect
            if (!interactive || playing || !entered) return@LaunchedEffect
            if (entry.focus?.id in setOf("retry","files") && entry.focus?.origin == "navigation" &&
                target.origin !in setOf("navigation","category")) restoreTarget = target
            if (page is TvMediaPage.Detail && !route.detailLoading && entry.focus?.origin == "detail-back" &&
                target.origin in setOf("detail-play","detail-sources") && !episodesPage && !creditsPage &&
                entry.focus?.id == target.id) restoreTarget = target
        }
        // Pairing, a menu or a move to the ribbon must never be mistaken for playback.
        LaunchedEffect(playing, entry.id) {
            if (playing) {
                if (playbackOrigin == null) playbackOrigin = entry.focus
            } else if (playbackOrigin != null) {
                val origin = playbackOrigin
                playbackOrigin = null
                entered = interactive
                val revision = navigation.inputRevision
                val played = lastPlayed()
                watch.load()
                fun stillHere() = navigation.current === entry && revision == navigation.inputRevision
                val target = if (origin?.origin in setOf("episode", "episode-options", "episodes-sources") &&
                    played != null && route.revealPlayedEpisode(played, ::stillHere)) {
                    entry.season = route.selectedSeason
                    TvMediaFocusTarget(tvMediaKey(played), "episode")
                } else origin
                if (stillHere()) {
                    entry.focus = target
                    restoreTarget = target
                }
            }
        }
        fun closeSources() { route.closeSources(); restoreTarget = entry.focus }
        fun beginPlayback(variant: MediaCatalogVariant, fromStart: Boolean, checkpoint: MediaCatalogContinue?) {
            // Snapshot before the player takes focus. A later focus notification from an
            // outgoing source picker or from the shell must not identify the launch action.
            val launch = when {
                detailPage == null || episodesPage || creditsPage -> null
                entry.focus?.origin == "detail-sources" -> entry.focus
                variant.ref == detailRef -> TvMediaFocusTarget(tvMediaKey(variant.ref),
                    if (fromStart) "detail-restart" else "detail-play")
                else -> entry.focus?.takeIf { it.origin == "detail-play" || it.origin == "detail-restart" }
            }?.takeIf { it in detailActions }
            if (launch != null) entry.focus = launch
            val revision = navigation.inputRevision
            val access = route.accessRevision
            val request: (() -> Boolean)? = if (launch == null) null else (request@{
                if (navigation.current !== entry || navigation.inputRevision != revision ||
                    route.accessRevision != access || route.sourceRef != null || entry.episodes || entry.credits)
                    return@request false
                val requester = detailActions[launch] ?: return@request false
                if (!runCatching { requester.requestFocus() }.getOrDefault(false)) return@request false
                entry.focus = launch
                restoreTarget = null
                true
            })
            onPlayback(variant, fromStart, checkpoint, request)
        }
        fun openSources(ref: MediaCatalogRef, intent: TvMediaSourceIntent, fromStart: Boolean = false) {
            startFromBeginning = fromStart
            sourceJourney.open(tvMediaKey(ref), intent)
            route.openSources(ref)
        }
        fun play(ref: MediaCatalogRef, fromStart: Boolean = false) {
            val selectedId = sourceJourney.pendingSourceId(tvMediaKey(ref))
            val selected = if (route.hasSourcesFor(ref)) route.variants.firstOrNull {
                it.ref == ref && tvVariantKey(it) == selectedId && it.available
            } else null
            if (selected != null) {
                beginPlayback(selected, fromStart, null)
            } else openSources(ref, TvMediaSourceIntent.PLAY, fromStart)
        }
        fun openDetailPerson(personId: String) {
            route.creditPerson(personId, creditsPage)?.let(::push)
        }
        fun downloadVariant(variant: MediaCatalogVariant, target: MediaCatalogRef) {
            val episode = route.episodes.firstOrNull { it.ref == target }
            val work = route.detail?.card
            onDownload(listOf(MediaDownloadRequest(
                libraryId = target.libraryId, itemId = target.itemId,
                editionId = variant.editionId, variantId = variant.variantId, bindingId = variant.bindingId,
                fileRevision = variant.fileRevision, identityEpoch = variant.identityEpoch,
                workId = if (episode != null) itemId ?: target.itemId else target.itemId,
                workTitle = work?.title ?: episode?.card?.title ?: "影视下载",
                posterEndpoint = work?.artwork?.let { runCatching { repository.artworkEndpoint(it) }.getOrNull() },
                seasonId = episode?.seasonId, seasonNumber = episode?.seasonNumber,
                episodeNumber = episode?.episodeNumber,
            )))
        }
        fun prepareDownload(onlySeason: Boolean) {
            if (downloadBusy) return
            downloadBusy = true
            downloadError = null
            pageScope.launch {
                try {
                    val requests = route.prepareMediaDownloads(onlySeason)
                    onDownload(requests)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { downloadError = failure.message ?: "无法准备下载，请重试" }
                finally { downloadBusy = false }
            }
        }
        fun playContinue(entry: MediaCatalogContinue, fromStart: Boolean) {
            if (watching.items.none { it === entry } || watching.removing == entry.id) return
            watchMenu = null
            beginPlayback(entry.variant, fromStart, entry)
        }
        LaunchedEffect(openDownloadsToken) {
            if (openDownloadsToken > 0L && downloads != null && navigation.current.page != TvMediaPage.Downloads) {
                push(TvMediaPage.Downloads)
            }
        }
        BackHandler(enabled = interactive) { back() }
        val ticket = navigation.inputRevision
        // The shell can focus its body on the first frame after the player disappears.
        // Bind the original detail control before a spatial fallback can replace entry.focus.
        // Episode changes are still resolved against lastPlayed below the playback boundary.
        val returningAction = playbackOrigin?.takeIf {
            !playing && detailPage != null && !creditsPage && !episodesPage &&
                it.origin in setOf("detail-play", "detail-restart", "detail-sources")
        }
        val target = (returningAction ?: restoreTarget).takeIf {
            interactive && !filtersOpen && route.sourceRef == null && activeMenu == null
        }
        if (creditsPage && target?.origin == "person") {
            LaunchedEffect(entry.id, target, route.creditsLoading, route.creditsCursor, route.creditsError, route.credits.size) {
                if (!route.creditsLoading && route.creditsCursor != null && route.creditsError == null &&
                    route.credits.none { it.personId == target.id }) route.loadCredits(false)
            }
        }
        val focus = TvMediaFocusBinding(target?.id, target?.origin, { id, origin ->
            val anchor = TvMediaFocusTarget(id, origin)
            if (navigation.current === entry) {
                entry.focus = anchor
                if (page == TvMediaPage.Root) anchors[destination] = anchor
                if (favorites && page == TvMediaPage.Root && origin == "favorite" && id != "catalog") {
                    if (favoriteAnchor.id != id) {
                        favoriteAnchor.id = id
                        favoriteAnchor.index = -1
                    }
                    route.followFavorite(id)
                }
            }
        }, {
            if (navigation.current === entry && ticket == navigation.inputRevision && restoreTarget == target) {
                entry.focus = target
                if (page == TvMediaPage.Root && target != null) anchors[destination] = target
                restoreTarget = null
            }
        })

        TvMediaTheme(LocalTvRibbonDark.current) {
            CompositionLocalProvider(LocalTvMediaFocusBinding provides focus,
                LocalLibraryRowPrefetch provides rowPrefetch.takeIf { libraryOnly && page == TvMediaPage.Root },
                LocalTvSynopsis provides synopsis.takeIf { available && !filtersOpen && activeMenu == null && route.sourceRef == null }) {
                if (filtersOpen && interactive) TvMediaFilterDialog(route.facetFilter, { filtersOpen = false }) { value ->
                    route.selectFacetFilter(value)
                    filtersOpen = false
                }
                Box(Modifier.fillMaxSize().onPreviewKeyEvent {
                    if (interactive && it.type == KeyEventType.KeyDown) cancelRestore()
                    false
                }.pointerInput(navigation, entry.id) {
                    awaitPointerEventScope {
                        while (true) {
                            if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed && !it.previousPressed }) {
                                cancelRestore()
                            }
                        }
                    }
                }) {
                detailHolder.SaveableStateProvider(entry.id) {
                if (page == TvMediaPage.Discovery) {
                    val collections = remember(visibleCards, art) { tvSideCollections(visibleCards) { tvCard(it, art) } }
                    TvMediaCollectionDiscovery(collections, imageLoader,
                        onCollection = { library, id ->
                            collections.firstOrNull { it.libraryId == library && it.collectionId == id }?.let {
                                push(TvMediaPage.Collection(MediaCatalogCollectionRef(library, id), it.name))
                            }
                        }, onSearch = {
                            route.editSearch("")
                            route.chooseSearchMode(TvMediaSearchMode.COLLECTIONS)
                            push(TvMediaPage.Collections)
                        }, onBack = ::back)
                } else if (downloadsOpen && downloads != null && onOpenDownload != null) {
                    TvMediaDownloadsScreen(
                        downloads = downloads,
                        accountKey = session.account.key,
                        profileId = session.profile.id,
                        sourceRevision = session.profile.sourceRevision,
                        onBack = ::back,
                        onOpenDownload = onOpenDownload,
                        onAllDownloads = { onAllDownloads?.invoke() },
                    )
                } else if (ugreenOpen) {
                    TvMediaUGreenScreen(
                        session, repository, imageLoader, art, ::back, onUGreenPlayback,
                        onLibraryColumns = onLibraryColumns,
                        onConfigureUGreen = onConfigureUGreen,
                    )
                } else if (waitingUGreenStartup) {
                    io.github.kkwans.fileway.tv.TvLoadingSkeleton(
                        if (libraryOnly) io.github.kkwans.fileway.tv.TvSkeleton.LIBRARY
                        else io.github.kkwans.fileway.tv.TvSkeleton.HOME,
                    )
                } else if (useUGreenHome) {
                    TvMediaUGreenScreen(
                        session = session,
                        repository = repository,
                        imageLoader = imageLoader,
                        artworkRequests = art,
                        onBack = onExit,
                        onPlayback = onUGreenPlayback,
                        homeMode = true,
                        onHomeReady = onHomeReady,
                        onLibraryColumns = onLibraryColumns,
                        onConfigureUGreen = onConfigureUGreen,
                    )
                } else if (useUGreenLibrary) {
                    TvMediaUGreenScreen(
                        session = session,
                        repository = repository,
                        imageLoader = imageLoader,
                        artworkRequests = art,
                        onBack = {
                            if (display.libraryMediaSource == io.github.kkwans.fileway.tv.TvMediaSource.FILEWAY) {
                                librarySource = io.github.kkwans.fileway.tv.TvMediaSource.FILEWAY
                            } else onExit()
                        },
                        onPlayback = onUGreenPlayback,
                        homeMode = false,
                        onSwitchToFileway = { librarySource = io.github.kkwans.fileway.tv.TvMediaSource.FILEWAY },
                        onLibraryColumns = onLibraryColumns,
                        onConfigureUGreen = onConfigureUGreen,
                    )
                } else if (itemId == null || !route.supported) {
                    if (collectionPage != null && route.supported) {
                        val cursor = route.collectionWorksCursor
                        val works = remember(route.collectionWorks) {
                            route.collectionWorks.sortedWith(
                                compareBy<MediaCatalogCard>({ it.year ?: Long.MAX_VALUE }, { it.title }),
                            )
                        }
                        val countLabel = remember(works, cursor) {
                            if (works.isEmpty()) null
                            else {
                                val years = works.mapNotNull { it.year?.takeIf { y -> y > 0 } }.distinct().sorted()
                                val span = if (years.size >= 2) "${years.first()} – ${years.last()} · " else ""
                                if (cursor == null) "${span}共 ${works.size} 部" else "${span}已加载 ${works.size} 部"
                            }
                        }
                        TvMediaWorksPage(
                            header = { TvMediaCollectionWorksHeader(route.collectionName, countLabel, ::back) },
                            cards = remember(works, art) { works.map { tvCard(it, art) } },
                            imageLoader = imageLoader,
                            loading = route.collectionWorksLoading,
                            error = route.collectionWorksError,
                            emptyMessage = "暂无可见作品，该合集可能没有当前账号可访问的影视。",
                            hasMore = route.collectionWorksCursor != null,
                            onItem = { id ->
                                route.collectionWorks.firstOrNull { tvMediaKey(it.ref) == id }?.let {
                                    push(TvMediaPage.Detail(it.ref, it.structureKind == MediaItemKind.EPISODE))
                                }
                            },
                            budget = route.collectionBudget,
                            onReturn = { restore("collection-back", "search-collection") },
                            onRetry = {
                                if (navigation.current === entry && cursor === route.collectionWorksCursor &&
                                    route.collectionWorksError != null) route.loadCollectionWorks(reset = cursor == null)
                            },
                            onMore = {
                                if (navigation.current === entry && cursor === route.collectionWorksCursor &&
                                    route.collectionWorksError == null) route.loadCollectionWorks(false)
                            },
                            useAmbientBackdrop = true,
                        )
                    } else if (personPage != null && route.supported) {
                        val profile = route.personProfile
                        val cursor = route.personWorksCursor
                        val works = route.personWorks
                        val localCredit = !tvUsesPersonWorks(personPage.ref.personId, personPage.origin != null)
                        TvMediaWorksPage(
                            header = { TvMediaPersonWorksHeader(profile, profile?.portraitEndpoint?.let(art::forEndpoint),
                                imageLoader, ::back, localCredit) },
                            cards = remember(works, art) { works.map { tvCard(it, art) } },
                            imageLoader = imageLoader,
                            loading = route.personWorksLoading,
                            error = route.personWorksError,
                            emptyMessage = if (localCredit) "已核对本片演职员资料，当前没有可打开的作品。"
                                else "当前影视库暂无这位演职人员的可见作品。",
                            hasMore = route.personWorksCursor != null,
                            onItem = { id ->
                                route.personWorks.firstOrNull { tvMediaKey(it.ref) == id }?.let {
                                    push(TvMediaPage.Detail(it.ref, it.structureKind == MediaItemKind.EPISODE))
                                }
                            },
                            budget = route.personBudget,
                            onReturn = { restore("person-back", "search-person") },
                            onRetry = {
                                if (navigation.current === entry && cursor === route.personWorksCursor &&
                                    route.personWorksError != null) route.loadPersonWorks(reset = cursor == null)
                            },
                            onMore = {
                                if (navigation.current === entry && cursor === route.personWorksCursor &&
                                    route.personWorksError == null) route.loadPersonWorks(false)
                            },
                        )
                    } else if ((favorites || history) && page == TvMediaPage.Root) {
                        val films = savedRow?.items.orEmpty().map(::presented)
                        val rows = watching.items.map {
                            val labels = tvContinueLabels(it.displayTitle, it.card.title, it.card.structureKind)
                            TvMediaContinueItem(it.id, presented(it.card).copy(title = labels.first),
                                labels.second, it.progressLabel(), it.progress, watching.removing == it.id)
                        }
                        TvPersonalLibrary(favorites, films, rows, imageLoader,
                            loading = if (favorites) favoriteStatus.loading else route.checking || watching.loading,
                            error = if (favorites) favoriteStatus.error else watching.error ?: route.homeError,
                            fileMode = onPersonalFiles,
                            retry = {
                                if (favorites && route.canReadFavorites && savedRow?.error != null) route.retryHomeRow(savedRow.rowId)
                                else if (favorites && route.canReadFavorites && route.favoritesHomeError == null) route.loadFavorites()
                                else if (favorites || route.home == null || route.homeError != null) route.refreshHome()
                                else watch.load()
                            },
                            paused = favorites && route.favoritesBudget.paused,
                            replacing = favorites && (route.replacingFavorites || route.favoritesPending),
                            favoriteAnchorIndex = favoriteAnchor.index.takeIf { favorites && it >= 0 && favoriteAnchor.id == target?.id },
                            removedFavoriteId = if (favorites) route.removedFavoriteId else null,
                            pageVersion = if (favorites) route.favoritesBudget.pageVersion else 0,
                            refresh = {
                                if (!favorites) watch.load()
                                else if (!route.canReadFavorites || route.favoritesHomeError != null) route.refreshHome()
                                else route.loadFavorites(favoriteAnchor.id)
                            },
                            more = when {
                                favorites -> moreFavorites
                                history && watching.hasMore -> ({ watch.load(reset = false) })
                                else -> null
                            },
                            onOpen = { id -> byRef[id]?.let {
                                if (favorites) {
                                    favoriteAnchor.id = id
                                    favoriteAnchor.index = films.indexOfFirst { film -> film.id == id }.coerceAtLeast(0)
                                }
                                push(TvMediaPage.Detail(it.ref, it.structureKind == MediaItemKind.EPISODE))
                            } },
                            onPlay = { id -> byRef[id]?.let { work ->
                                val resume = progressByRef[work.ref]
                                if (resume != null) playContinue(resume, false) else play(work.ref)
                            } },
                            onResume = { id -> watching.items.firstOrNull { it.id == id }?.let { playContinue(it, false) } })
                    } else if (searching && route.supported) {
                        DisposableEffect(route) {
                            route.resumeSearch()
                            onDispose { route.leaveSearch() }
                        }
                        val mode = route.searchMode
                        val query = route.searchedQuery
                        val cursor = route.activeSearchCursor
                        val results = route.searchResults
                        val files = route.files
                        val collections = route.collections
                        TvMediaSearchScreen(route.searchQuery, query.isNotBlank(), mode,
                            remember(results, art) { results.map { tvCard(it, art) } },
                            route.searchLoading, route.searchError, route.searchCursor != null,
                            route.people, route.peopleLoading, route.peopleError, route.peopleCursor != null,
                            remember(files, art) { files.map { TvMediaFileResult(it.fileId, it.fileName, tvCard(it.card, art)) } },
                            route.filesLoading, route.filesError, route.filesCursor != null,
                            remember(collections, art) { collections.map { TvMediaCollectionResult(it.ref.libraryId, it.ref.collectionId, it.name,
                                tvMediaFirstPreview(it.preview) { card -> tvCard(card, art) }, itemCount = it.itemCount) } },
                            route.collectionsLoading, route.collectionsError, route.collectionsCursor != null,
                            route.home?.capabilities?.get("fileSearch") == true,
                            route.home?.capabilities?.get("collections") == true, imageLoader,
                            personPortrait = { person -> person.portraitEndpoint?.let(art::forEndpoint) },
                            suggestions = remember(visibleCards, art) { visibleCards.take(48).map { tvCard(it, art) } },
                            onQuery = route::editSearch, onSubmit = { route.submitSearch(route.searchQuery) }, onMode = route::chooseSearchMode,
                            onBack = ::back, onItem = { id ->
                                (route.searchResults + route.files.map { it.card } + route.collectionWorks + route.personWorks + visibleCards).firstOrNull { tvMediaKey(it.ref) == id }?.let {
                                    push(TvMediaPage.Detail(it.ref, it.structureKind == MediaItemKind.EPISODE))
                                }
                            }, onPerson = { libraryId, personId ->
                                route.people.firstOrNull { it.ref.libraryId == libraryId && it.ref.personId == personId }?.let {
                                    push(TvMediaPage.Person(it.ref))
                                }
                            }, onCollection = { libraryId, collectionId ->
                                route.collections.firstOrNull { it.ref.libraryId == libraryId && it.ref.collectionId == collectionId }?.let {
                                    push(TvMediaPage.Collection(it.ref, it.name))
                                }
                            }, budget = route.searchBudget,
                            onReturn = { restore("search-field", "search") }, onRetry = {
                                if (navigation.current === entry) route.requestSearchPage(mode, query, cursor, retry = true)
                            }, onMore = {
                                if (navigation.current === entry) route.requestSearchPage(mode, query, cursor, retry = false)
                            })
                    } else {
                    val featured = route.home?.hero?.items.orEmpty()
                    val entries = route.catalog.map(::presented)
                    val libraryCursor = route.catalogCursor.takeIf { libraryOnly }
                    val libraryPaused = libraryOnly && route.catalogPaused
                    val catalog = if (route.supported && tvHasCatalogContent(route.home?.state))
                        TvMediaShelf("catalog", "我的片库", entries, route.catalogLoading, route.catalogError,
                            hasMore = route.catalogCursor != null, catalogCursor = libraryCursor, catalogPaused = libraryPaused)
                    else null
                    val homeError = tvMediaHomeNotice(route.home?.state, route.homeError, catalog.takeIf { libraryOnly })
                    holder.SaveableStateProvider(destination.name) {
                        TvMediaHome(TvMediaHomeState(session.owner,
                            featured = featured.map(::presented),
                            continuing = watching.items.map {
                                val labels = tvContinueLabels(it.displayTitle, it.card.title, it.card.structureKind)
                                TvMediaContinueItem(it.id, presented(byRef[tvMediaKey(it.card.ref)] ?: it.card).copy(title = labels.first),
                                    episodeLabel = labels.second,
                                    remainingLabel = it.progressLabel(),
                                    progress = it.progress, removing = watching.removing == it.id)
                            },
                            continueLoading = watching.loading, continueError = watching.error, continueHasMore = watching.hasMore,
                            rows = homeRows.map { row -> TvMediaHomeRowState(row.rowId,
                                items = row.items.map(::presented), cursor = row.cursor,
                                hasMore = if (row.rowId == MediaCatalogRowId.FAVORITES)
                                    favoritesVisible && route.home != null && (row.hasMore || route.favoritesPending) &&
                                        route.favoriteBusy == null && !route.userStateBusy
                                else row.hasMore,
                                loading = row.loading, error = row.error, retryAppend = row.retryAppend,
                                paused = row.rowId == MediaCatalogRowId.FAVORITES && route.favoritesBudget.paused,
                                pageVersion = if (row.rowId == MediaCatalogRowId.FAVORITES) route.favoritesBudget.pageVersion else 0) },
                            shelves = if (catalog != null)
                                listOf(
                                    catalog,
                                    TvMediaShelf("private", "私人片库", route.privateShelf.map(::presented),
                                        route.catalogLoading && route.privateShelf.isEmpty()),
                                ) else emptyList(),
                            categories = if (catalog != null) tvLibraryCategories else emptyList(),
                            selectedCategory = route.filter,
                            loading = route.checking, error = homeError,
                            emptyTitle = if (route.home?.state == MediaCatalogHomeState.NO_LIBRARIES) "还没有媒体库" else "片库还没有内容",
                            emptyMessage = if (route.facetFilter.active) "没有符合筛选条件的作品，请调整类型、地区或年份。"
                                else "请在手机端添加来源并完成扫描。"),
                            imageLoader, onItem = { id ->
                                byRef[id]?.let {
                                    push(TvMediaPage.Detail(it.ref, it.structureKind == MediaItemKind.EPISODE))
                                }
                            }, onContinue = { id -> watching.items.firstOrNull { it.id == id }?.let { playContinue(it, false) } },
                            onContinueOptions = { id -> watchMenu = watching.items.firstOrNull { it.id == id } },
                            onRetryContinue = watch::retry, onMoreContinue = { watch.load(reset = false) }, onPlay = { id ->
                                byRef[id]?.takeIf { it.actions.can(MediaCatalogAction.PLAY) }?.let { play(it.ref) }
                            }, onRetry = route::refreshHome, onRetryShelf = { route.retryCatalog() },
                            // Destination is the committed page. Merely focusing another ribbon tab
                            // neither changes it nor grants a hidden catalog permission to continue.
                            onMoreShelf = if (libraryOnly && (catalog == null || page != TvMediaPage.Root ||
                                    !available || !lifecycle.isAtLeast(Lifecycle.State.RESUMED) ||
                                    filtersOpen || route.sourceRef != null || activeMenu != null))
                                null else ({ _ ->
                                    if (libraryOnly) route.continueCatalog(libraryCursor, manual = libraryPaused)
                                    else route.loadCatalog(false)
                                }),
                            onRetryRow = route::retryHomeRow, onMoreRow = { id ->
                                if (id == MediaCatalogRowId.FAVORITES && route.favoritesPending) {
                                    val focus = entry.focus?.takeIf { it.origin == "band:favorites" }
                                    route.resumeFavorites(focus?.id, savedRow?.items?.lastIndex ?: 0)
                                } else route.continueHomeRow(id, homeRows.firstOrNull { it.rowId == id }?.cursor)
                            },
                            onCategory = { value ->
                                val target = resolveTvCatalogCategoryFocusTarget(value,
                                    tvLibraryCategories.map { it.id })
                                restore(target.id, target.origin)
                                route.selectFilter(value)
                            },
                            autoRotate = LocalTvDisplay.current.rotateHome,
                            interactionPaused = !available || filtersOpen || route.sourceRef != null || activeMenu != null,
                            onFiles = onFiles, onFavorite = { id, desired -> byRef[id]?.let { route.setHomeFavorite(it, desired) } },
                            sortOptions = tvSortOptions(route.home?.queryCapabilities),
                            selectedSort = route.sort.name, onSort = route::selectSort,
                            filtersActive = route.facetFilter.active,
                            onFilters = if (libraryOnly) ({ filtersOpen = true }) else null,
                            libraryColumns = LocalTvDisplay.current.libraryColumns,
                            onLibraryColumns = onLibraryColumns,
                            onUGreen = if (ugreenAvailable) ({
                                librarySource = io.github.kkwans.fileway.tv.TvMediaSource.UGREEN
                            }) else null,
                            totalCount = entries.size.takeIf { route.catalogCursor == null && route.catalogError == null && !route.catalogLoading },
                            scrollState = if (libraryOnly) libraryScroll else homeScroll,
                            libraryOnly = libraryOnly,
                            navigation = {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (route.home?.capabilities?.get("collections") == true) {
                                        CinemaChip("合集", { push(TvMediaPage.Discovery) },
                                            Modifier.tvMediaReturnFocus("collections", "navigation").focusProperties { up = ribbon.up })
                                    }
                                    if (downloads != null && onOpenDownload != null) {
                                        CinemaChip(
                                            if (offlineMediaCount > 0) "已下载 ($offlineMediaCount)" else "已下载",
                                            { push(TvMediaPage.Downloads) },
                                            Modifier.tvMediaReturnFocus("media-downloads", "navigation").focusProperties { up = ribbon.up },
                                        )
                                    }
                                }
                            })
                        route.favoriteNotice?.let { notice ->
                            TvFavoriteNotice(notice, Modifier.align(Alignment.BottomCenter).padding(bottom = LocalTvLayout.current.vertical),
                                route::clearFavoriteNotice)
                        }
                    }
                    }
                } else {
                    val result = route.detail
                    val card = result?.card
                    val detail = result?.detail
                    val ratings = buildList {
                        addAll(detail?.ratings?.items.orEmpty().mapNotNull { observation ->
                            val value = observation.rating
                            value.value?.let { score -> tvRating(value.provider ?: value.rawSource, value.metric, score, value.scale,
                                value.count, value.countPrecision) }
                        })
                        val primary = tvRating(card?.primaryRating)
                        if (primary != null && none { it.source == primary.source }) add(primary)
                    }
                    val reference = if (libraryId != null) repository.catalogRef(libraryId, itemId) else null
                    val playable = card?.actions?.can(MediaCatalogAction.PLAY) == true
                    val canBrowseSources = reference != null && card != null && tvCanBrowseSources(card.structureKind)
                    val userState = card?.userState
                    val detailSources = if (reference != null && route.hasSourcesFor(reference)) route.variants else emptyList()
                    val pendingSource = reference?.let { value ->
                        sourceJourney.pendingSourceId(tvMediaKey(value))?.let { id ->
                            detailSources.firstOrNull { tvVariantKey(it) == id && it.available }
                        }
                    }
                    Column(Modifier.fillMaxSize()) {
                        if (creditsPage) {
                            TvMediaCredits(card?.title ?: detail?.item?.title.orEmpty(),
                                remember(art, route.credits) { art.peopleFromCredits(route.credits) },
                                route.creditsLoading, route.creditsError, route.creditsCursor != null, imageLoader,
                                onBack = ::back, onPerson = ::openDetailPerson,
                                onRetry = { route.loadCredits(true) }, onMore = { route.loadCredits(false) },
                                modifier = Modifier.weight(1f),
                                backdrop = art.forArtwork(card?.backdrop ?: card?.artwork))
                        } else {
                        if (downloadBusy) MediaInlineLoading("正在准备下载片源…")
                        downloadError?.let { MediaStatus(it, { downloadError = null }) }
                        val episodeResume = detailPage?.takeIf {
                            it.episode && card?.structureKind == MediaItemKind.SERIES
                        }?.ref?.let(progressByRef::get)?.takeIf {
                            it.variant.available && it.card.actions.can(MediaCatalogAction.PLAY)
                        }
                        val checkpoint = episodeResume ?: card?.ref?.let(progressByRef::get)
                        val collection = card?.officialCollection?.takeIf { it.ref.libraryId == libraryId }
                        var seriesSiblings by remember(collection?.ref) { mutableStateOf<List<MediaCatalogCard>>(emptyList()) }
                        LaunchedEffect(collection?.ref, card?.ref) {
                            val col = collection ?: return@LaunchedEffect
                            val currentRef = card?.ref ?: return@LaunchedEffect
                            val result = repository.collectionWorks(col.ref, limit = 50)
                            if (result is MediaReadResult.Success) {
                                seriesSiblings = result.value.items
                                    .filter { it.ref != currentRef }
                                    .sortedWith(compareBy<MediaCatalogCard>({ it.year ?: Long.MAX_VALUE }, { it.title }))
                            }
                        }
                        val seriesItems = remember(collection, seriesSiblings, card, art) {
                            val col = collection ?: return@remember emptyList()
                            val totalCount = if (seriesSiblings.isNotEmpty()) seriesSiblings.size + 1 else 0
                            val entry = TvMediaCard(
                                col.ref.collectionId,
                                col.name,
                                art.forArtwork(card?.artwork),
                                art.forArtwork(card?.backdrop),
                                yearLabel = if (totalCount > 0) "共 $totalCount 部 · 查看合集" else "查看合集",
                            )
                            listOf(entry) + seriesSiblings.map { sib ->
                                tvCard(sib, art).copy(id = tvMediaKey(sib.ref))
                            }
                        }
                        val offlineEpisodeIds = remember(downloadItems, session, libraryId) {
                            if (libraryId == null) emptySet()
                            else downloadItems.asSequence()
                                .filter {
                                    it.mediaDownload && it.complete &&
                                        it.accountKey == session.account.key &&
                                        it.profileId == session.profile.id &&
                                        it.sourceRevision == session.profile.sourceRevision &&
                                        it.mediaLibraryId == libraryId &&
                                        it.localUri.isNotBlank() &&
                                        java.io.File(it.localUri).let { f -> f.isFile && f.length() > 0L }
                                }
                                .map { it.mediaItemId }
                                .toSet()
                        }
                        val targetItemId = episodeResume?.variant?.ref?.itemId ?: checkpoint?.variant?.ref?.itemId ?: itemId
                        val offlineReady = targetItemId != null && targetItemId in offlineEpisodeIds
                        val state = TvMediaDetailState(session.owner,
                            playLabel = when {
                                offlineReady && checkpoint != null -> "继续本地播放"
                                offlineReady -> "本地播放"
                                checkpoint != null -> "继续播放"
                                else -> "播放"
                            },
                            progress = checkpoint?.progress?.coerceIn(0f, 1f),
                            collectionItems = seriesItems,
                            titleArtwork = remember(detail, art) { titleArtwork(detail) },
                            item = if (card != null) tvCard(card, art).copy(
                                overview = detail?.fields?.get("plot")?.values?.firstOrNull(),
                                ratings = ratings.ifEmpty { listOfNotNull(tvRating(card.primaryRating)) })
                            else TvMediaCard(tvMediaDetailFocusId(libraryId, itemId) ?: itemId, detail?.item?.title ?: "影视详情"),
                            people = remember(art, detail?.credits) { art.peopleFromCredits(detail?.credits?.items.orEmpty()) },
                            collections = detail?.collections?.items.orEmpty().map { collection ->
                                listOfNotNull(collection.name, collection.number?.let { "编号 $it" }).joinToString(" · ")
                            },
                            seasons = route.seasons.map { TvMediaSeason(it.ref.itemId, it.label) },
                            seasonsLoading = route.seasonsLoading,
                            seasonsError = route.seasonsError,
                            seasonsHasMore = route.seasonsCursor != null,
                            seasonsPaused = route.seasonsBudget.paused,
                            episodesPaused = route.episodesBudget.paused,
                            seasonsPageVersion = route.seasonsBudget.pageVersion,
                            episodesPageVersion = route.episodesBudget.pageVersion,
                            selectedSeasonId = route.selectedSeason,
                            episodes = remember(art, route.episodes, offlineEpisodeIds) {
                                route.episodes.map { episode ->
                                    val mapped = art.episodeCard(episode)
                                    if (episode.ref.itemId in offlineEpisodeIds) {
                                        mapped.copy(availabilityLabel = "已离线")
                                    } else mapped
                                }
                            },
                            episodesLoading = route.episodesLoading, episodesError = route.episodesError,
                            jump = route.jump,
                            offlineReady = offlineReady,
                            favorite = userState?.favorite == true, watched = userState?.manualWatched == true,
                            userStateBusy = tvMediaDetailUserStateBusy(route.userStateBusy, route.userStatePending), userStateError = route.userStateError,
                            sourceCount = detailSources.size,
                            sourceSummary = listOfNotNull(
                                tvSourceSummary(detailSources),
                                pendingSource?.let { "待播放片源：${it.sourceLabel}" },
                                if (route.sourcesLoading && reference != null && route.hasSourcesFor(reference)) "正在读取片源…" else null,
                            ).joinToString(" · ").takeIf(String::isNotBlank),
                            technical = route.technical,
                            loading = route.detailLoading, error = route.detailError,
                            fileInfoSummary = defaultAvailableCatalogVariant(detailSources)?.let { variant ->
                                val badges = route.technical?.let(MediaTechnicalFormatter::badges).orEmpty()
                                val specs = (listOfNotNull(variant.resolution) + tvDetailTechTags(badges)).distinct().take(6)
                                TvUnmatchedFileInfo(
                                    fileName = variant.displayName.ifBlank { card?.title.orEmpty() },
                                    sizeLabel = variant.size.takeIf { it > 0 }?.let(::tvSize),
                                    durationLabel = variant.durationSeconds?.takeIf { it > 0 }?.let { secs ->
                                        val mins = (secs / 60).toInt()
                                        if (mins >= 60) "${mins / 60} 小时 ${mins % 60} 分" else "$mins 分钟"
                                    },
                                    sourceLabel = variant.sourceLabel.takeIf(String::isNotBlank),
                                    specTags = specs,
                                )
                            })
                        val canMatch = reference != null && card != null && (
                            card.matchState == MediaCatalogMatchState.UNMATCHED ||
                                card.matchState == MediaCatalogMatchState.NEEDS_REVIEW ||
                                card.actions.can(MediaCatalogAction.EDIT_METADATA)
                            )
                        var matchDialogAuto by remember(reference) { mutableStateOf<Boolean?>(null) }
                        val defaultVariant = remember(detailSources) { defaultAvailableCatalogVariant(detailSources) }
                        val fallbackBackdrop by produceState<androidx.compose.ui.graphics.ImageBitmap?>(
                            initialValue = defaultVariant?.let { TvVideoFrameCache.get(tvVariantKey(it)) },
                            key1 = card?.ref,
                            key2 = defaultVariant?.variantId,
                            key3 = state.item.backdrop != null || state.item.poster != null,
                        ) {
                            if (state.item.backdrop != null || state.item.poster != null || defaultVariant == null) {
                                value = null
                                return@produceState
                            }
                            value = TvVideoFrameCache.load(tvVariantKey(defaultVariant), repository, defaultVariant)
                        }
                        if (matchDialogAuto != null && reference != null && interactive) {
                            TvMediaMatchDialog(
                                repository = repository,
                                ref = reference,
                                art = art,
                                imageLoader = imageLoader,
                                autoMode = matchDialogAuto == true,
                                initialTitle = card?.title ?: detail?.item?.title.orEmpty(),
                                onDismiss = { matchDialogAuto = null },
                                onMatched = {
                                    matchDialogAuto = null
                                    route.loadDetail()
                                    route.refreshHome()
                                },
                            )
                        }
                        fun openEpisode(id: String, intent: TvMediaSourceIntent) {
                            route.episodes.firstOrNull { tvMediaKey(it.ref) == id }?.let { openSources(it.ref, intent) }
                        }
                        val episodeOptions: (String) -> Unit = { openEpisode(it, TvMediaSourceIntent.BROWSE) }
                        LaunchedEffect(route.jumpedEpisodeId) {
                            val id = route.consumeJumpTarget() ?: return@LaunchedEffect
                            val jumpFocus = state.episodeJumpTarget(id, episodesPage, episodeOptions)
                            restore(jumpFocus.id, jumpFocus.origin)
                        }
                        val moreSeasons: (() -> Unit)? = route.seasonsCursor?.let { cursor ->
                            { if (cursor === route.seasonsCursor && route.seasonsError == null) route.loadSeasons(false) }
                        }
                        val moreEpisodes: (() -> Unit)? = route.episodesCursor?.let { cursor ->
                            { if (cursor === route.episodesCursor && route.episodesError == null) route.loadEpisodes(false) }
                        }
                        if (episodesPage) TvMediaEpisodes(state, imageLoader, ::back, Modifier.weight(1f),
                            onSeason = route::selectSeason,
                            onRetrySeasons = { route.loadSeasons(route.seasonsCursor == null) },
                            onMoreSeasons = moreSeasons,
                            onEpisode = { openEpisode(it, TvMediaSourceIntent.PLAY) },
                            onEpisodeOptions = episodeOptions,
                            onMoreEpisodes = moreEpisodes,
                            onJumpEpisode = route::jumpToEpisode,
                            onRetryEpisodes = route::retryEpisodes, onCancelJump = route::cancelJump)
                        else CompositionLocalProvider(
                            LocalDetailActions provides detailActions,
                            androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides io.github.kkwans.fileway.tv.FullRowVisibility,
                        ) {
                            TvMediaDetail(state, imageLoader, onBack = ::back,
                            modifier = Modifier.weight(1f),
                            onAllEpisodes = if (card?.structureKind == MediaItemKind.SERIES) ({
                                entry.episodes = true
                                val episode = route.episodes.firstOrNull { it.ref == checkpoint?.variant?.ref }
                                    ?: route.episodes.firstOrNull { it.card.actions.can(MediaCatalogAction.PLAY) }
                                if (episode != null) restore(tvMediaKey(episode.ref), "episode")
                                else restore(state.item.id, "episodes-back")
                            }) else null,
                            onCollection = collection?.let { group -> { id ->
                                if (group.ref.collectionId == id) {
                                    push(TvMediaPage.Collection(group.ref, group.name))
                                } else {
                                    seriesSiblings.firstOrNull { tvMediaKey(it.ref) == id }?.let { sib ->
                                        push(TvMediaPage.Detail(sib.ref, sib.structureKind == MediaItemKind.EPISODE))
                                    }
                                }
                            } },
                            onPlay = if (episodeResume != null) ({ playContinue(episodeResume, false) }) else if (playable && reference != null) ({
                                if (checkpoint != null && pendingSource == null && checkpoint.variant.available) playContinue(checkpoint, false)
                                else play(reference)
                            }) else null,
                            onPlayFromStart = if (episodeResume != null) ({ playContinue(episodeResume, true) })
                                else if (playable && reference != null) ({ play(reference, fromStart = true) }) else null,
                            onSources = if (reference != null && canBrowseSources) ({ openSources(reference, TvMediaSourceIntent.BROWSE) }) else null,
                            onDownload = if (reference != null && card?.actions?.can(MediaCatalogAction.PLAY) == true) ({
                                val variant = defaultAvailableCatalogVariant(detailSources)
                                if (variant != null) downloadVariant(variant, reference)
                                else openSources(reference, TvMediaSourceIntent.BROWSE)
                            }) else null,
                            onDownloadSeason = if (reference != null && card?.structureKind == MediaItemKind.SERIES) ({ prepareDownload(true) }) else null,
                            onDownloadSeries = if (reference != null && card?.structureKind == MediaItemKind.SERIES) ({ prepareDownload(false) }) else null,
                            onToggleFavorite = if (reference != null && card?.actions?.can(MediaCatalogAction.FAVORITE) == true) ({
                                route.changeUserState(tvMediaKey(reference), userState?.revision, favorite = userState?.favorite != true)
                            }) else null,
                            onToggleWatched = if (reference != null && card?.actions?.can(MediaCatalogAction.MARK_WATCHED) == true) ({
                                route.changeUserState(tvMediaKey(reference), userState?.revision, watched = userState?.manualWatched != true)
                            }) else null,
                            onPerson = ::openDetailPerson,
                            onAllPeople = { entry.credits = true },
                            onSeason = { route.selectSeason(it) },
                            onRetrySeasons = { route.loadSeasons(route.seasonsCursor == null) },
                            onMoreSeasons = moreSeasons,
                            onEpisode = { id -> route.episodes.firstOrNull { tvMediaKey(it.ref) == id }?.let { openSources(it.ref, TvMediaSourceIntent.PLAY) } },
                            onEpisodeOptions = episodeOptions,
                            onMoreEpisodes = moreEpisodes,
                            onJumpEpisode = { route.jumpToEpisode(it) },
                            onRetry = route::loadDetail, onRetryUserState = route::retryUserState,
                            onRetryEpisodes = route::retryEpisodes, scrollState = rememberLazyListState(),
                            onCancelJump = route::cancelJump,
                            onAutoMatch = if (canMatch) ({ matchDialogAuto = true }) else null,
                            onManualMatch = if (canMatch) ({ matchDialogAuto = false }) else null,
                            fallbackBackdrop = fallbackBackdrop)
                        }
                        }
                    }
                }
                }
                }
                activeMenu?.takeIf { interactive }?.let { entry ->
                    fun dismiss() { watchMenu = null; restore(entry.id, "continue") }
                    TvContinueActions(entry, ::dismiss, onDetails = {
                        watchMenu = null
                        push(TvMediaPage.Detail(entry.card.ref, entry.card.structureKind == MediaItemKind.EPISODE))
                    }, onStartOver = { playContinue(entry, true) }, onRemove = {
                        dismiss()
                        watch.remove(entry)
                    })
                }
                val source = route.sourceRef
                if (source != null && interactive) {
                    val editions = route.variants.groupBy { it.editionId }.map { (id, values) ->
                        TvMediaEdition(id, values.first().editionName.ifBlank { "原始版本" }, sources = values.map { value ->
                            TvMediaSource(id = tvVariantKey(value), locationLabel = value.sourceLabel,
                                qualityLabel = value.resolution,
                                detailLabel = value.size.takeIf { it > 0 }?.let(::tvSize), fileName = value.displayName, kind = tvSourceKind(value.sourceKind), available = value.available,
                                unavailableReason = tvSourceState(value.availability),
                                recoveryLabel = tvSourceRecovery(value.recoveryAction))
                        })
                    }
                    val sourceTitle = route.episodes.firstOrNull { it.ref == source }?.card?.title
                        ?: route.detail?.card?.title ?: route.detail?.detail?.item?.title ?: "版本与片源"
                    fun confirmSource(editionId: String, sourceId: String) {
                        route.variants.firstOrNull { it.editionId == editionId && tvVariantKey(it) == sourceId }
                            ?.takeIf { it.available }?.let {
                                if (sourceJourney.confirm(sourceId)) {
                                    route.closeSources(); beginPlayback(it, startFromBeginning, null)
                                } else closeSources()
                            }
                    }
                    val autoSelection = tvAutoSourceSelection(editions, sourceJourney.currentIntent,
                        route.sourcesLoading, route.sourcesError, route.sourcesCursor != null)
                    LaunchedEffect(source, autoSelection, route.sourcesRecovering) {
                        if (autoSelection != null && !route.sourcesRecovering) confirmSource(autoSelection.editionId, autoSelection.sourceId)
                    }
                    if (autoSelection == null) TvMediaSourcePicker(TvMediaSourcePickerState(session.owner, tvMediaKey(source),
                        sourceTitle, editions,
                        currentSourceId = currentSourceId(),
                        preferredSourceId = sourceJourney.pendingSourceId(tvMediaKey(source)),
                        loading = route.sourcesLoading,
                        error = route.sourcesError, applying = route.sourcesRecovering,
                        intent = sourceJourney.currentIntent), onDismiss = ::closeSources,
                        imageLoader = imageLoader,
                        artwork = art.forArtwork(route.episodes.firstOrNull { it.ref == source }?.episodeArtwork
                            ?: route.detail?.card?.backdrop ?: byRef[tvMediaKey(source)]?.backdrop),
                        onConfirm = ::confirmSource,
                        onRecover = route::recoverSource,
                        onDownload = { editionId, sourceId ->
                            route.variants.firstOrNull { it.editionId == editionId && tvVariantKey(it) == sourceId }
                                ?.takeIf { it.available }?.let { downloadVariant(it, source) }
                        },
                        onRetry = if (route.sourcesError != null) ({ route.loadSources(true) }) else null,
                        onMore = if (route.sourcesCursor != null) ({ route.loadSources(false) }) else null)
                }
            }
        }
    }
}

@Composable
private fun TvFavoriteNotice(message: String, modifier: Modifier, dismiss: () -> Unit) {
    MediaQuietAction(message + "　关闭", dismiss, modifier)
}

@Composable
private fun TvContinueActions(entry: MediaCatalogContinue, onDismiss: () -> Unit,
    onDetails: () -> Unit, onStartOver: () -> Unit, onRemove: () -> Unit) {
    val focus = remember(entry.id) { FocusRequester() }
    val colors = LocalMediaColors.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(dismissOnClickOutside = false)) {
        TvRemoteDialogKeys(onDismiss)
        LaunchedEffect(entry.id) { withFrameNanos { }; focus.requestFocus() }
        Column(Modifier.fillMaxWidth().background(colors.canvas, RoundedCornerShape(12.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(entry.card.title, style = tvTextStyle(20, 28), color = colors.text, maxLines = 2)
            MediaAction("查看详情", onDetails, Modifier.fillMaxWidth().focusRequester(focus))
            if (entry.card.actions.can(MediaCatalogAction.START_OVER))
                MediaAction("从头播放", onStartOver, Modifier.fillMaxWidth())
            if (entry.card.actions.can(MediaCatalogAction.REMOVE_FROM_CONTINUE))
                MediaAction("移出继续观看", onRemove, Modifier.fillMaxWidth())
        }
    }
}

private fun tvSourceSummary(variants: List<MediaCatalogVariant>): String? {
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

// The server exposes episode stills as backdrops. Keep the artwork's own authorized
// ref, including when a backdrop is inherited from a series.
private val MediaCatalogEpisode.episodeArtwork get() = card.artwork ?: card.backdrop

internal fun TvCatalogArtworkRequests.episodeCard(episode: MediaCatalogEpisode, withImage: Boolean = true) =
    TvMediaEpisode(
        tvMediaKey(episode.ref), episode.card.title, "第 ${episode.episodeNumber} 集",
        still = if (withImage) forArtwork(episode.episodeArtwork) else null,
        extentLabel = tvEpisodeExtent(episode.playback?.label, episode.card.duration?.seconds),
        availabilityLabel = tvAvailability(episode.card.availability),
        progress = tvEpisodeProgress(episode), overview = episode.overview,
        number = episode.episodeNumber.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt(),
        canPlay = episode.card.actions.can(MediaCatalogAction.PLAY),
    )

private fun tvCard(card: MediaCatalogCard, art: TvCatalogArtworkRequests): TvMediaCard = TvMediaCard(
    id = tvMediaKey(card.ref), title = card.title, poster = art.forArtwork(card.artwork),
    backdrop = art.forArtwork(card.backdrop), originalTitle = card.originalTitle, yearLabel = card.year?.toString(),
    extentLabel = card.episodes?.takeIf { it.state == MediaCatalogCountState.READY }?.collected?.let { "已收录 $it 集" }
        ?: card.duration?.seconds?.let { if (it < 60) "${it.toInt()} 秒" else "${(it / 60).toInt()} 分钟" },
    ratings = listOfNotNull(tvRating(card.primaryRating)), availabilityLabel = tvAvailability(card.availability),
    genreLabel = card.contentCategories.filter { it.isNotBlank() }.take(3).joinToString(" · ").ifBlank { null },
    countryLabel = tvCountryLabel(card.countries), kindLabel = tvKindLabel(card.structureKind),
    favorite = card.userState?.favorite == true,
    canFavorite = card.actions.can(MediaCatalogAction.FAVORITE) && card.userState != null,
    canPlay = card.actions.can(MediaCatalogAction.PLAY),
)

private fun tvSourceKind(value: MediaCatalogSourceKind): TvMediaSourceKind = when (value) {
    MediaCatalogSourceKind.CLOUD -> TvMediaSourceKind.CLOUD
    MediaCatalogSourceKind.NETWORK -> TvMediaSourceKind.NETWORK
    else -> TvMediaSourceKind.SERVER
}

private fun tvSourceState(value: MediaCatalogSourceAvailability): String? = when (value) {
    MediaCatalogSourceAvailability.AVAILABLE -> null
    MediaCatalogSourceAvailability.MISSING -> "文件缺失"
    MediaCatalogSourceAvailability.OFFLINE -> "来源离线"
    MediaCatalogSourceAvailability.CHANGED -> "文件已变化，需要重新核对"
    MediaCatalogSourceAvailability.UNVERIFIED -> "文件身份尚未验证"
    MediaCatalogSourceAvailability.DENIED -> "当前账号无权访问此片源"
    MediaCatalogSourceAvailability.UNAVAILABLE -> "片源暂时不可用"
    MediaCatalogSourceAvailability.UNKNOWN -> "片源状态未知"
}

private fun tvSourceRecovery(value: String?): String? = when (value) {
    "retry" -> "重试"
    "rescan" -> "重新扫描"
    "permission" -> "检查权限"
    else -> null
}

private fun tvAvailability(value: MediaCatalogAvailability): String? = when (value) {
    MediaCatalogAvailability.AVAILABLE -> null
    MediaCatalogAvailability.OFFLINE -> "来源离线"
    MediaCatalogAvailability.MISSING -> "文件缺失"
    MediaCatalogAvailability.CHECKING -> "正在确认来源"
    MediaCatalogAvailability.UNKNOWN -> "来源状态未知"
}

internal fun tvRating(value: MediaCatalogRating?): TvMediaRating? {
    value ?: return null
    return tvRating(value.provider, value.metric, value.value, value.scale, value.count, value.countPrecision)
}

internal fun tvRating(provider: String, metric: MediaRatingMetric, value: Double, scale: Double?,
    count: Long? = null, countPrecision: String? = null): TvMediaRating? {
    val source = when (provider.lowercase(Locale.ROOT)) {
        "douban" -> TvMediaRatingSource.DOUBAN
        "imdb" -> TvMediaRatingSource.IMDB
        "tmdb" -> TvMediaRatingSource.TMDB
        "rottentomatoes", "rotten_tomatoes" -> when (metric) {
            MediaRatingMetric.CRITIC_APPROVAL, MediaRatingMetric.CRITIC_AVERAGE -> TvMediaRatingSource.ROTTEN_TOMATOES_CRITICS
            MediaRatingMetric.AUDIENCE_APPROVAL -> TvMediaRatingSource.ROTTEN_TOMATOES_AUDIENCE
            else -> return null
        }
        else -> return null
    }
    val label = formatMediaRating(value, scale, metric)
    val detailLabel = formatMediaRating(value, scale, metric, detailed = true)
    return TvMediaRating(source, label, tvMediaRatingCountLabel(source, count, countPrecision), detailLabel)
}

private fun tvSize(bytes: Long): String = if (bytes < 1024) "$bytes B" else if (bytes < 1024 * 1024)
    "${bytes / 1024} KiB" else "${bytes / (1024 * 1024)} MiB"

/** Request data carries no URL or credential; a lease exists only during the visible image load. */
private class TvCatalogArtworkData(
    val session: SessionContext,
    val repository: MediaLibraryRepository,
    val artwork: MediaCatalogArtwork,
    val memoryIdentity: String,
) {
    override fun toString(): String = "TvCatalogArtworkData(redacted)"
}

private class TvCatalogPortraitData(val session: SessionContext, val endpoint: String) {
    override fun toString(): String = "TvCatalogPortraitData(redacted)"
}

internal class TvCatalogArtworkRequests(
    private val session: SessionContext, private val repository: MediaLibraryRepository, private val context: android.content.Context,
) {
    // A new request owner is allocated on account, device-session or
    // visibility changes. No cache key can escape its authorization scope.
    private val memoryScope = java.util.UUID.randomUUID().toString()
    private val cacheLimit = tvCatalogRequestCacheLimit(
        context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true,
    )
    private val requests = object : LinkedHashMap<String, TvMediaArtwork>(cacheLimit, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TvMediaArtwork>?): Boolean = size > cacheLimit
    }
    fun forEndpoint(endpoint: String): TvMediaArtwork {
        val key = "endpoint/$endpoint"
        return requests.getOrPut(key) {
            TvMediaArtwork(ImageRequest.Builder(context).data(TvCatalogPortraitData(session, endpoint))
                .fetcherFactory(TvCatalogPortraitFetcher).memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED).build())
        }
    }
    fun forArtwork(artwork: MediaCatalogArtwork?): TvMediaArtwork? {
        artwork ?: return null
        val key = "${artwork.ref.libraryId}/${artwork.ref.itemId}/${artwork.role}/${artwork.assetId}/${artwork.revision}"
        return requests.getOrPut(key) {
            TvMediaArtwork(ImageRequest.Builder(context).data(TvCatalogArtworkData(session, repository, artwork, "$memoryScope/$key"))
                .fetcherFactory(TvCatalogArtworkFetcher).memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED).build())
        }
    }
}

private object TvCatalogPortraitFetcher : Fetcher.Factory<TvCatalogPortraitData> {
    override fun create(data: TvCatalogPortraitData, options: Options, imageLoader: ImageLoader): Fetcher = object : Fetcher {
        override suspend fun fetch(): FetchResult {
            var lease: PreviewLease? = null
            try {
                lease = data.session.api.assetLease(data.endpoint)
                val request = ImageRequest.Builder(options.context).data(lease.url).size(options.size)
                    .precision(options.precision).allowRgb565(options.allowRgb565)
                    .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
                val result = imageLoader.execute(request)
                return if (result is SuccessResult) ImageFetchResult(result.image, result.isSampled, result.dataSource)
                else throw IllegalStateException("图片暂不可用")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { throw IllegalStateException("图片暂不可用") }
            finally { withContext(NonCancellable) { runCatching { lease?.release() } } }
        }
    }
}

private object TvCatalogArtworkFetcher : Fetcher.Factory<TvCatalogArtworkData> {
    override fun create(data: TvCatalogArtworkData, options: Options, imageLoader: ImageLoader): Fetcher = object : Fetcher {
        override suspend fun fetch(): FetchResult {
            var lease: PreviewLease? = null
            try {
                lease = data.session.api.assetLease(data.repository.artworkEndpoint(data.artwork))
                val request = ImageRequest.Builder(options.context).data(lease.url).size(options.size)
                    .precision(options.precision).allowRgb565(options.allowRgb565)
                    // Only the inner request can reuse decoded pixels. Both the
                    // permission check above and the post-fetch check below
                    // still run, and the lease URL never becomes a cache key.
                    .memoryCacheKey("tv-art/${data.memoryIdentity}/${options.size.width}/${options.size.height}")
                    .memoryCachePolicy(CachePolicy.ENABLED).diskCachePolicy(CachePolicy.DISABLED).build()
                val result = imageLoader.execute(request)
                data.repository.artworkEndpoint(data.artwork)
                return if (result is SuccessResult) ImageFetchResult(result.image, result.isSampled, result.dataSource)
                else throw IllegalStateException("图片暂不可用")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { throw IllegalStateException("图片暂不可用") }
            finally { withContext(NonCancellable) { runCatching { lease?.release() } } }
        }
    }
}
