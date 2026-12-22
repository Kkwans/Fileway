package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.data.MediaLibraryKind
import io.github.kkwans.nasfilebrowser.data.MediaLibraryRole
import io.github.kkwans.nasfilebrowser.data.MediaLibrarySummary
import io.github.kkwans.nasfilebrowser.data.MediaLibraryRepository
import io.github.kkwans.nasfilebrowser.data.MediaReadResult
import io.github.kkwans.nasfilebrowser.data.MediaFailure
import io.github.kkwans.nasfilebrowser.data.MediaFailureKind
import io.github.kkwans.nasfilebrowser.ui.FilewayRefresh
import io.github.kkwans.nasfilebrowser.data.UGreenConnection
import io.github.kkwans.nasfilebrowser.data.UGreenDetail
import io.github.kkwans.nasfilebrowser.data.UGreenFile
import io.github.kkwans.nasfilebrowser.data.UGreenLibrary
import io.github.kkwans.nasfilebrowser.data.UGreenSearchResult
import io.github.kkwans.nasfilebrowser.data.UGreenVideo
import io.github.kkwans.nasfilebrowser.data.UGreenVideoPage
import io.github.kkwans.nasfilebrowser.data.ugreenActorRole
import io.github.kkwans.nasfilebrowser.data.ugreenFileSubtitle
import io.github.kkwans.nasfilebrowser.data.ugreenResumeMs
import io.github.kkwans.nasfilebrowser.data.ugreenVideoSubtitle
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaTopAppBar as FilewayTopAppBar
import io.github.kkwans.nasfilebrowser.ui.readableSize
import io.github.kkwans.fileway.design.R as Art
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

private fun ugreenKey(video: UGreenVideo): String = "${video.libraryId}/${video.id}"

internal fun ugreenBackCanClearLibrary(embedded: Boolean, activeTab: String): Boolean =
    !embedded || activeTab == "libraries"

internal data class UGreenBrowsePage(
    val items: List<UGreenVideo>,
    val page: Int,
    val hasMore: Boolean,
    val error: String? = null,
    val retryFirst: Boolean = true,
)

internal fun ugreenBrowseItems(items: List<UGreenVideo>, page: MediaBrowsePage): List<UGreenVideo> = when {
    page.library != null -> items.filter { it.libraryId == page.library.toLongOrNull() }
    page.category == "movie" -> items.filter { it.type != 2 }
    page.category == "series" -> items.filter { it.type == 2 }
    else -> items
}

private class UGreenBrowseRead(val library: Long, val source: UGreenConnection) {
    var job: Job? = null
    var result by mutableStateOf<MediaReadResult<UGreenVideoPage>?>(null)
}

// A missing revision is a legacy response. Re-read the connection before publishing
// it, including for each preview in a multi-library request.
internal suspend fun <T> MediaReadResult<T>.checkedUGreenSource(
    expected: UGreenConnection,
    revision: (T) -> Long?,
    readConnection: suspend () -> MediaReadResult<UGreenConnection>,
): MediaReadResult<T> {
    val actual = when (this) {
        is MediaReadResult.Failure -> return this
        is MediaReadResult.Success -> revision(value)
    }
    if (actual != null) {
        if (actual > 0 && actual == expected.revision) return this
    } else {
        when (val check = readConnection()) {
            is MediaReadResult.Failure -> return check
            is MediaReadResult.Success -> if (scope == check.scope && expected == check.value) return this
        }
    }
    return MediaReadResult.Failure(scope, MediaFailure(MediaFailureKind.CONFLICT))
}

internal data class UGreenSearchPages(
    val page: Int = 0,
    val movies: List<UGreenVideo> = emptyList(),
    val series: List<UGreenVideo> = emptyList(),
    val hasMore: Boolean = false,
) {
    fun filter(keep: (UGreenVideo) -> Boolean) = copy(movies = movies.filter(keep), series = series.filter(keep))

    fun merge(requestedPage: Int, result: UGreenSearchResult, allowed: Set<Long>): UGreenSearchPages {
        require(requestedPage == 1 || requestedPage == page + 1)
        fun combine(previous: List<UGreenVideo>, fresh: List<UGreenVideo>) =
            (if (requestedPage == 1) fresh else previous + fresh).filter { it.libraryId in allowed }.distinctBy(::ugreenKey)
        return UGreenSearchPages(requestedPage, combine(movies, result.movies), combine(series, result.tv), result.hasMore)
    }
}

internal fun ugreenPreviewForLibrary(
    libraryId: Long,
    previous: List<UGreenVideo>,
    fresh: List<UGreenVideo>?,
    failure: MediaFailure?,
): List<UGreenVideo> = when {
    failure?.invalidatesVisibleData() == true -> emptyList()
    else -> (fresh ?: previous).filter { it.libraryId == libraryId }
}

@Composable
private fun UGreenRefresh(
    label: String,
    identity: Any?,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    enabled: Boolean = true,
    immersive: Boolean = false,
    content: @Composable () -> Unit,
) {
    val inset = if (immersive) WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 56.dp else 0.dp
    FilewayRefresh(refreshing, onRefresh, indicatorTopInset = inset, refreshLabel = label,
        enabled = enabled, refreshKey = identity) {
        content()
        if (enabled && LocalConfiguration.current.touchscreen == android.content.res.Configuration.TOUCHSCREEN_NOTOUCH) {
            Surface(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp),
                shape = MaterialTheme.shapes.large, tonalElevation = 4.dp) {
                MediaIconAction(Art.drawable.fileway_ic_refresh, label, onRefresh, enabled = !refreshing)
            }
        }
    }
}

@Composable internal fun PhoneMediaUGreenScreen(
    session: SessionContext,
    repository: MediaLibraryRepository,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onPlayback: (UGreenVideo, UGreenFile, Long) -> Unit,
    initialVideo: UGreenVideo? = null,
    onInitialVideoConsumed: () -> Unit = {},
    display: PhoneMediaDisplayPreferences = PhoneMediaDisplayPreferences(),
    onEpisodeNumbers: (Boolean) -> Unit = {},
    embedded: Boolean = false,
    activeTab: String = "home",
    hostActive: Boolean = true,
    onSwitchTab: ((String) -> Unit)? = null,
    onSelectSource: ((PhoneMediaServiceSource) -> Unit)? = null,
    onExit: (() -> Unit)? = null,
    onSubrouteChanged: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var connection by remember(repository) { mutableStateOf<UGreenConnection?>(null) }
    var connectionLoading by remember(repository) { mutableStateOf(true) }
    var connectionError by remember(repository) { mutableStateOf<String?>(null) }
    var configuring by rememberSaveable(session.owner) { mutableStateOf(false) }
    var savingConnection by remember(repository) { mutableStateOf(false) }
    var connectionRefresh by remember(repository) { mutableIntStateOf(0) }
    var restoredRevision by rememberSaveable(session.owner) { mutableStateOf<Long?>(null) }
    val pages = key(session.owner, restoredRevision) { rememberSaveableStateHolder() }
    val browseScope = repository.scope.account.let {
        "${it.profileId}/${it.sourceRevision}/${it.accountKey}/${it.userId}/ugreen/$restoredRevision"
    }
    val browseHistory = rememberMediaBrowseHistory(browseScope)
    var reconnecting by remember(repository) { mutableStateOf(false) }

    var libraries by remember(repository) { mutableStateOf<List<UGreenLibrary>>(emptyList()) }
    var authorizedLibraries by remember(repository) { mutableStateOf<Set<Long>?>(null) }
    var librariesLoading by remember(repository) { mutableStateOf(false) }
    var librariesError by remember(repository) { mutableStateOf<String?>(null) }
    var selectedLibraryId by rememberSaveable(session.owner) { mutableStateOf<Long?>(null) }
    var ugreenCategory by rememberSaveable(session.owner) { mutableStateOf("all") }
    var allVideos by remember(repository) { mutableStateOf<List<UGreenVideo>>(emptyList()) }
    val videoPages = remember(repository) { mutableStateMapOf<Long, UGreenBrowsePage>() }
    var neighbor by remember(repository) { mutableStateOf<UGreenBrowseRead?>(null) }
    var aggregateRefreshPage by remember(repository) { mutableStateOf<MediaBrowsePage?>(null) }
    val currentTab by rememberUpdatedState(activeTab)
    val currentHostActive by rememberUpdatedState(hostActive)
    fun activePage() = mediaBrowsePage(phoneMediaPageForTab(currentTab), selectedLibraryId?.toString(), ugreenCategory, false)
    var librariesRefreshing by remember(repository) { mutableStateOf(false) }
    var videosRefreshing by remember(repository) { mutableStateOf(false) }
    var retryFirstPage by remember(repository) { mutableStateOf(true) }
    var videos by remember(repository) { mutableStateOf<List<UGreenVideo>>(emptyList()) }
    var videoPage by remember(repository) { mutableIntStateOf(0) }
    var videosHaveMore by remember(repository) { mutableStateOf(false) }
    var videosLoading by remember(repository) { mutableStateOf(false) }
    var videosError by remember(repository) { mutableStateOf<String?>(null) }

    var searching by rememberSaveable(session.owner) { mutableStateOf(false) }
    var query by rememberSaveable(session.owner) { mutableStateOf("") }
    var submittedQuery by rememberSaveable(session.owner) { mutableStateOf("") }
    val searchPages = key(session.owner, restoredRevision, submittedQuery) { rememberSaveableStateHolder() }
    var searchCategory by rememberSaveable(session.owner) { mutableStateOf("all") }
    var results by remember(repository) { mutableStateOf(UGreenSearchPages()) }
    var retrySearchFirstPage by remember(repository) { mutableStateOf(true) }
    var searchRefreshing by remember(repository) { mutableStateOf(false) }
    var searchLoading by remember(repository) { mutableStateOf(false) }
    var searchError by remember(repository) { mutableStateOf<String?>(null) }

    var detailLibraryId by rememberSaveable(session.owner) { mutableStateOf<Long?>(null) }
    var detailVideoId by rememberSaveable(session.owner) { mutableStateOf<Long?>(null) }
    var detail by remember(repository) { mutableStateOf<UGreenDetail?>(null) }
    var detailLoading by remember(repository) { mutableStateOf(false) }
    var detailError by remember(repository) { mutableStateOf<String?>(null) }
    var detailRefresh by remember(repository) { mutableIntStateOf(0) }
    var selectedFileId by rememberSaveable(detailLibraryId, detailVideoId) { mutableStateOf<Long?>(null) }
    var choosingFiles by rememberSaveable(detailLibraryId, detailVideoId) { mutableStateOf("") }
    var creditsOpen by rememberSaveable(detailLibraryId, detailVideoId) { mutableStateOf(false) }

    var librariesJob by remember(repository) { mutableStateOf<Job?>(null) }
    var videosJob by remember(repository) { mutableStateOf<Job?>(null) }
    var searchJob by remember(repository) { mutableStateOf<Job?>(null) }
    var librariesGeneration by remember(repository) { mutableLongStateOf(0) }
    var videosGeneration by remember(repository) { mutableLongStateOf(0) }
    var searchGeneration by remember(repository) { mutableLongStateOf(0) }
    var detailGeneration by remember(repository) { mutableLongStateOf(0) }

    fun cancelNeighbor() {
        neighbor?.job?.cancel()
        neighbor = null
    }
    fun cancelVideos() {
        videosGeneration++; videosJob?.cancel(); videosLoading = false; videosRefreshing = false
    }
    fun clearSearch() {
        searchGeneration++; searchJob?.cancel(); searchLoading = false; searchRefreshing = false
        results = UGreenSearchPages(); searchError = null; retrySearchFirstPage = true
    }
    fun clearSource() {
        cancelNeighbor()
        videoPages.clear()
        aggregateRefreshPage = null
        librariesGeneration++; librariesJob?.cancel(); librariesLoading = false; librariesRefreshing = false
        libraries = emptyList(); authorizedLibraries = null; allVideos = emptyList(); librariesError = null
        cancelVideos(); videos = emptyList(); videoPage = 0; videosHaveMore = false; selectedLibraryId = null
        clearSearch(); videosError = null; detailError = null; restoredRevision = null
        ugreenCategory = "all"; searchCategory = "all"
        searching = false; submittedQuery = ""; query = ""
        detailGeneration++; detailLoading = false; detail = null; detailLibraryId = null; detailVideoId = null
        choosingFiles = ""; creditsOpen = false; selectedFileId = null
    }
    fun accessLost(error: MediaFailure): Boolean {
        if (error.kind == MediaFailureKind.CONFLICT) {
            clearSource()
            connection = null
            // Avoid a tight reconnect loop if the server keeps changing mid-read.
            if (!reconnecting) {
                reconnecting = true; connectionLoading = true; connectionRefresh++
            } else {
                reconnecting = false; connectionLoading = false
                connectionError = "绿联来源已变化，请重新读取连接。"
            }
            return true
        }
        if (error.kind != MediaFailureKind.AUTHENTICATION && error.kind != MediaFailureKind.FORBIDDEN) return false
        clearSource()
        connection = null; reconnecting = false
        connectionError = "绿联授权已失效或当前账号无权访问，请检查连接后重试。"
        return true
    }
    fun previewLibrary(id: Long?) {
        if (neighbor?.library == id) return
        cancelNeighbor()
        val source = connection?.takeIf { it.configured } ?: return
        if (id == null || !currentHostActive || id !in authorizedLibraries.orEmpty() ||
            id in videoPages || id == selectedLibraryId || librariesLoading || videosLoading) return
        val read = UGreenBrowseRead(id, source)
        neighbor = read
        read.job = scope.launch {
            val result = repository.ugreenVideos(id, 1).checkedUGreenSource(source, { it.revision }, repository::ugreenConnection)
            coroutineContext.ensureActive()
            if (connection != source || result.scope != repository.scope || id !in authorizedLibraries.orEmpty()) return@launch
            if (result is MediaReadResult.Failure && accessLost(result.error)) return@launch
            read.result = result
        }
    }
    fun loadLibraries(refresh: Boolean = false) {
        val source = connection?.takeIf { it.configured } ?: return
        if (librariesLoading) return
        val generation = ++librariesGeneration
        librariesLoading = true; librariesRefreshing = refresh; librariesError = null
        aggregateRefreshPage = activePage().takeIf { refresh }
        librariesJob = scope.launch {
            try {
                val result = repository.ugreenLibraryPage().checkedUGreenSource(source, { it.revision }, repository::ugreenConnection)
                coroutineContext.ensureActive()
                if (generation != librariesGeneration || result.scope != repository.scope) return@launch
                when (result) {
                    is MediaReadResult.Success -> {
                        restoredRevision = source.revision
                        libraries = result.value.items
                        val allowed = libraries.filter { it.canView }.map { it.id }.toSet()
                        authorizedLibraries = allowed
                        videoPages.keys.retainAll(allowed)
                        if (neighbor?.library !in allowed) cancelNeighbor()
                        if (selectedLibraryId != null && selectedLibraryId !in allowed) {
                            cancelVideos(); selectedLibraryId = null; videos = emptyList(); videoPage = 0; videosHaveMore = false
                            videosError = null; retryFirstPage = true
                        }
                        if (detailLibraryId != null && detailLibraryId !in allowed) {
                            detailGeneration++; detail = null; detailLoading = false; choosingFiles = ""; creditsOpen = false; selectedFileId = null
                            detailError = "当前账号无权访问该媒体库。"
                        }
                        results = results.filter { it.libraryId in allowed }
                        val viewable = allowed.take(8)
                        allVideos = allVideos.filter { it.libraryId in viewable }
                        if (!embedded) return@launch
                        val collected = mutableListOf<UGreenVideo>()
                        for (id in viewable) {
                            val page = repository.ugreenVideos(id, 1).checkedUGreenSource(source, { it.revision }, repository::ugreenConnection)
                            coroutineContext.ensureActive()
                            if (generation != librariesGeneration || page.scope != repository.scope) return@launch
                            collected += when (page) {
                                is MediaReadResult.Success -> {
                                    val entries = ugreenPreviewForLibrary(id, allVideos, page.value.items, null)
                                    // Only the verified full page supplies a continuation. The retained
                                    // aggregate fragment on failure below does not.
                                    if (id !in videoPages && !(id == selectedLibraryId && (videosLoading || videoPage > 0))) {
                                        videoPages[id] = UGreenBrowsePage(entries.distinctBy(::ugreenKey), 1, page.value.hasMore)
                                    }
                                    entries
                                }
                                is MediaReadResult.Failure -> {
                                    if (accessLost(page.error)) return@launch
                                    if (page.error.invalidatesVisibleData()) {
                                        allVideos = allVideos.filterNot { it.libraryId == id }
                                        videoPages.remove(id)
                                        if (selectedLibraryId == id) {
                                            cancelVideos(); videos = emptyList(); videosHaveMore = false; videoPage = 0
                                            videosError = "绿联影片暂时无法读取，请重试。"; retryFirstPage = true
                                        }
                                    }
                                    librariesError = "部分绿联影片暂时无法读取，请重试。"
                                    ugreenPreviewForLibrary(id, allVideos, null, page.error)
                                }
                            }
                        }
                        allVideos = collected.distinctBy(::ugreenKey)
                    }
                    is MediaReadResult.Failure -> {
                        if (accessLost(result.error)) return@launch
                        if (result.error.invalidatesVisibleData()) clearSource()
                        librariesError = "无法读取绿联媒体库，请检查连接后重试。"
                    }
                }
            } finally {
                if (generation == librariesGeneration) {
                    librariesLoading = false; librariesRefreshing = false; reconnecting = false; aggregateRefreshPage = null
                }
            }
        }
    }
    fun loadVideos(reset: Boolean, refresh: Boolean = false, read: UGreenBrowseRead? = null) {
        val source = connection?.takeIf { it.configured } ?: return
        val libraryId = selectedLibraryId ?: return
        if (authorizedLibraries?.contains(libraryId) != true) return
        if (videosLoading || !reset && !videosHaveMore) return
        videosJob?.cancel()
        val generation = ++videosGeneration
        val page = if (reset) 1 else videoPage + 1
        videosLoading = true; videosRefreshing = refresh; retryFirstPage = reset; videosError = null
        videosJob = scope.launch {
            try {
                if (read != null) {
                    try { read.job?.join() } finally { read.job?.cancel() }
                }
                val result = read?.result ?: repository.ugreenVideos(libraryId, page)
                    .checkedUGreenSource(source, { it.revision }, repository::ugreenConnection)
                coroutineContext.ensureActive()
                if (generation != videosGeneration || selectedLibraryId != libraryId || result.scope != repository.scope ||
                    connection != source || libraryId !in authorizedLibraries.orEmpty()) return@launch
                when (result) {
                    is MediaReadResult.Success -> {
                        val items = result.value.items.filter { it.libraryId == libraryId }
                        videos = (if (reset) items else videos + items).distinctBy(::ugreenKey)
                        videoPage = page; videosHaveMore = result.value.hasMore
                    }
                    is MediaReadResult.Failure -> {
                        if (accessLost(result.error)) return@launch
                        if (result.error.invalidatesVisibleData()) {
                            videos = emptyList(); videosHaveMore = false; videoPage = 0; retryFirstPage = true
                            allVideos = allVideos.filterNot { it.libraryId == libraryId }
                            videoPages.remove(libraryId)
                        }
                        videosError = "绿联影片暂时无法读取，请重试。"
                    }
                }
            } finally { if (generation == videosGeneration) { videosLoading = false; videosRefreshing = false } }
        }
    }
    val presentedConnection = connection
    fun selectLibrary(id: Long?) {
        if (id == selectedLibraryId || presentedConnection != connection || id != null && id !in authorizedLibraries.orEmpty()) return
        val read = neighbor?.takeIf { it.library == id && it.source == connection }
        if (read != null) neighbor = null
        cancelNeighbor()
        selectedLibraryId?.let { previous ->
            if (previous in authorizedLibraries.orEmpty() && (videoPage > 0 || videosError != null)) {
                videoPages[previous] = UGreenBrowsePage(videos, videoPage, videosHaveMore, videosError, retryFirstPage)
            }
        }
        cancelVideos()
        selectedLibraryId = id
        val prepared = (read?.result as? MediaReadResult.Success)?.value
        val cached = id?.let(videoPages::remove) ?: prepared?.let {
            UGreenBrowsePage(it.items.filter { item -> item.libraryId == id }.distinctBy(::ugreenKey), 1, it.hasMore)
        }
        videos = cached?.items ?: if (id == null) emptyList() else allVideos.filter { it.libraryId == id }
        videoPage = cached?.page ?: 0
        videosHaveMore = cached?.hasMore == true
        videosError = cached?.error
        retryFirstPage = cached?.retryFirst ?: true
        if (read != null && cached == null) loadVideos(reset = true, read = read)
        else read?.job?.cancel()
    }
    fun openVideo(video: UGreenVideo) {
        if (presentedConnection != connection || authorizedLibraries?.contains(video.libraryId) != true) return
        detailGeneration++
        if (detailLibraryId != video.libraryId || detailVideoId != video.id) detail = null
        detailLibraryId = video.libraryId; detailVideoId = video.id; detailError = null; detailRefresh++
    }
    fun editQuery(value: String) {
        if (value.length > 200 || value.any(Char::isISOControl)) return
        query = value
    }
    fun loadSearch(reset: Boolean, refresh: Boolean = false) {
        val requested = submittedQuery
        if (!searching || requested.isBlank() || searchLoading || !reset && !results.hasMore) return
        val source = connection?.takeIf { it.configured } ?: run {
            if (!connectionLoading) connectionRefresh++
            return
        }
        if (authorizedLibraries == null) {
            loadLibraries()
            return
        }
        val page = if (reset) 1 else results.page + 1
        val generation = ++searchGeneration
        searchLoading = true; searchRefreshing = refresh; retrySearchFirstPage = reset; searchError = null
        searchJob = scope.launch {
            try {
                val result = repository.ugreenSearch(requested, page = page, preserveLibraries = true)
                    .checkedUGreenSource(source, { it.revision }, repository::ugreenConnection)
                coroutineContext.ensureActive()
                if (generation != searchGeneration || !searching || submittedQuery != requested || result.scope != repository.scope) return@launch
                when (result) {
                    is MediaReadResult.Success -> results = results.merge(page, result.value, authorizedLibraries ?: return@launch)
                    is MediaReadResult.Failure -> {
                        if (accessLost(result.error)) return@launch
                        if (result.error.invalidatesVisibleData()) {
                            results = UGreenSearchPages(); retrySearchFirstPage = true
                        }
                        searchError = "搜索未完成，请检查连接后重试。"
                    }
                }
            } finally {
                if (generation == searchGeneration) { searchLoading = false; searchRefreshing = false }
            }
        }
    }
    fun submitSearch() {
        val requested = query.trim()
        if (requested.isEmpty() || searchLoading && submittedQuery == requested) return
        focus.clearFocus()
        if (requested == submittedQuery) {
            loadSearch(reset = true, refresh = true)
        } else {
            clearSearch()
            submittedQuery = requested
        }
    }
    fun back() {
        if (!currentHostActive) return
        when {
            choosingFiles.isNotEmpty() -> choosingFiles = ""
            creditsOpen -> creditsOpen = false
            detailVideoId != null -> {
                detailGeneration++; detailLibraryId = null; detailVideoId = null; detail = null; detailError = null
            }
            searching -> {
                clearSearch(); searching = false; query = ""; submittedQuery = ""
            }
            selectedLibraryId != null && ugreenBackCanClearLibrary(embedded, currentTab) -> {
                if (embedded) selectLibrary(null) else {
                    cancelVideos(); selectedLibraryId = null; videos = emptyList(); videosError = null; videosHaveMore = false
                }
            }
            configuring -> if (!savingConnection) { configuring = false; connectionError = null }
            !savingConnection -> onBack()
        }
    }

    DisposableEffect(repository) {
        onDispose { neighbor?.job?.cancel(); librariesJob?.cancel(); videosJob?.cancel(); searchJob?.cancel() }
    }
    LaunchedEffect(repository, connectionRefresh) {
        connectionLoading = true
        val result = repository.ugreenConnection()
        coroutineContext.ensureActive()
        if (result.scope != repository.scope) {
            connectionLoading = false
            return@LaunchedEffect
        }
        when (result) {
            is MediaReadResult.Success -> {
                if (!result.value.configured || connection?.let { it != result.value } == true ||
                    restoredRevision?.let { it <= 0 || it != result.value.revision } == true) clearSource()
                connection = result.value; connectionError = null
                restoredRevision = result.value.revision
            }
            is MediaReadResult.Failure -> {
                reconnecting = false
                if (result.error.invalidatesVisibleData()) {
                    connection = null; clearSource()
                }
                connectionError = "无法读取绿联连接配置，请重试。"
            }
        }
        connectionLoading = false
        if (connection?.configured == true) loadLibraries()
    }
    val authorized = authorizedLibraries != null
    val currentLibraryPage = selectedLibraryId?.let(videoPages::get)
    LaunchedEffect(repository, authorized, selectedLibraryId, currentLibraryPage, librariesLoading, hostActive, activeTab) {
        val id = selectedLibraryId ?: return@LaunchedEffect
        if (!authorized || !hostActive || embedded && activeTab != "libraries" || videosLoading) return@LaunchedEffect
        if (!embedded) {
            if (videoPage == 0 && videosError == null) loadVideos(reset = true)
        } else if (videoPage == 0 && videosError == null) {
            if (currentLibraryPage != null) {
                videoPages.remove(id)
                videos = currentLibraryPage.items; videoPage = currentLibraryPage.page
                videosHaveMore = currentLibraryPage.hasMore; videosError = currentLibraryPage.error
                retryFirstPage = currentLibraryPage.retryFirst
            } else if (!librariesLoading || id !in authorizedLibraries.orEmpty().take(8)) loadVideos(reset = true)
        }
    }
    LaunchedEffect(repository, authorized, searching, submittedQuery) {
        if (searching && submittedQuery.isNotBlank() && results.page == 0) loadSearch(reset = true)
    }
    val detailAllowed = detailLibraryId?.let { authorizedLibraries?.contains(it) } == true
    LaunchedEffect(repository, detailAllowed, detailLibraryId, detailVideoId, detailRefresh) {
        val libraryId = detailLibraryId ?: return@LaunchedEffect
        val videoId = detailVideoId ?: return@LaunchedEffect
        val source = connection?.takeIf { it.configured } ?: return@LaunchedEffect
        if (!detailAllowed) return@LaunchedEffect
        val generation = ++detailGeneration
        detailLoading = true; detailError = null
        try {
            val result = repository.ugreenDetail(libraryId, videoId).checkedUGreenSource(source, { it.revision }, repository::ugreenConnection)
            coroutineContext.ensureActive()
            if (generation != detailGeneration || detailLibraryId != libraryId || detailVideoId != videoId || result.scope != repository.scope) return@LaunchedEffect
            when (result) {
                is MediaReadResult.Success -> {
                    if (authorizedLibraries?.contains(libraryId) != true ||
                        result.value.video.libraryId != libraryId || result.value.video.id != videoId) {
                        detail = null; choosingFiles = ""; creditsOpen = false; selectedFileId = null
                        detailError = "当前影片已不可访问，请返回媒体库刷新。"
                    } else detail = result.value.copy(video = result.value.video.copy(sourceRevision = result.value.revision))
                }
                is MediaReadResult.Failure -> {
                    if (accessLost(result.error)) return@LaunchedEffect
                    if (result.error.invalidatesVisibleData()) {
                        detail = null; choosingFiles = ""; creditsOpen = false; selectedFileId = null
                        val revoked: (UGreenVideo) -> Boolean = { it.libraryId == libraryId && it.id == videoId }
                        allVideos = allVideos.filterNot(revoked); videos = videos.filterNot(revoked)
                        videoPages[libraryId]?.let { videoPages[libraryId] = it.copy(items = it.items.filterNot(revoked)) }
                        results = results.filter { !revoked(it) }
                    }
                    detailError = "无法读取影视详情，请重试。"
                }
            }
        } finally { if (generation == detailGeneration) detailLoading = false }
    }
    var previousTab by rememberSaveable(session.owner) { mutableStateOf(activeTab) }
    LaunchedEffect(activeTab) {
        if (previousTab == activeTab) return@LaunchedEffect
        previousTab = activeTab
        detailVideoId = null
        detailLibraryId = null
        detail = null
        detailError = null
        creditsOpen = false
        choosingFiles = ""
        clearSearch(); searching = false; query = ""; submittedQuery = ""
    }
    LaunchedEffect(initialVideo, authorized, connectionLoading) {
        if (initialVideo == null || connectionLoading || !authorized && connection?.configured == true) return@LaunchedEffect
        if (initialVideo.sourceRevision != null && initialVideo.sourceRevision == connection?.revision) openVideo(initialVideo)
        onInitialVideoConsumed()
    }
    LaunchedEffect(detail) {
        val loaded = detail ?: return@LaunchedEffect
        if (selectedFileId !in loaded.files.map { it.id }) {
            selectedFileId = loaded.files.firstOrNull { it.id == loaded.progressFileId && loaded.progressMs > 0 }?.id
                ?: loaded.files.singleOrNull()?.id
        }
    }
    BackHandler(enabled = hostActive) { back() }

    val current = detail
    val inSubroute = configuring || detailVideoId != null || current != null || searching || creditsOpen
    LaunchedEffect(inSubroute) { onSubrouteChanged(inSubroute) }
    DisposableEffect(Unit) { onDispose { onSubrouteChanged(false) } }
    val showingHome = !configuring && detailVideoId == null && !searching && !connectionLoading && connection?.configured == true
    val immersiveDetail = current != null && !creditsOpen && !configuring
    val needsStatusBarPadding = when {
        immersiveDetail -> false
        embedded && showingHome && activeTab == "home" -> false
        else -> true
    }
    Column(Modifier.fillMaxSize().then(if (needsStatusBarPadding) Modifier.statusBarsPadding() else Modifier)) {
    when {
        configuring -> UGreenConnectionForm(connection, savingConnection, connectionError, onBack = ::back,
            onSave = { host, port, username, password, insecure ->
                if (!savingConnection) {
                    savingConnection = true; connectionError = null
                    scope.launch {
                        try {
                            val result = repository.saveUGreenConnection(host, port, username, password, connection?.revision ?: 0, insecure)
                            if (result.scope != repository.scope) return@launch
                            when (result) {
                                is MediaReadResult.Success -> {
                                    clearSource(); connection = result.value; restoredRevision = result.value.revision; configuring = false
                                    when (val checked = repository.checkUGreenConnection()) {
                                        is MediaReadResult.Success -> if (checked.scope == repository.scope && checked.value) loadLibraries()
                                            else connectionError = "连接已保存，但绿联检查失败，请确认 NAS 服务已启动。"
                                        is MediaReadResult.Failure -> connectionError = "连接已保存，但暂时无法检查绿联服务，请稍后刷新。"
                                    }
                                }
                                is MediaReadResult.Failure -> connectionError = if (result.error.mutationMayHaveCommitted)
                                    "保存结果尚未确认，请先刷新连接状态。" else "无法保存绿联连接，请检查地址、账号和密码。"
                            }
                        } finally { savingConnection = false }
                    }
                }
            })
        detailVideoId != null && current == null -> Column(Modifier.fillMaxSize()) {
            FilewayTopAppBar("影视详情", leadingIcon = Art.drawable.fileway_ic_arrow_back, leadingDescription = "返回", onLeadingClick = ::back)
            val retry: () -> Unit = {
                when {
                    connection?.configured != true -> connectionRefresh++
                    !detailAllowed -> loadLibraries(refresh = true)
                    else -> detailRefresh++
                }
            }
            UGreenRefresh("刷新绿联影视详情", detailLibraryId to detailVideoId, false, retry,
                enabled = !detailLoading && !connectionLoading) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    when {
                        detailLoading || connectionLoading || !detailAllowed && librariesLoading -> PhoneDetailLoading("正在读取影视详情", Modifier.padding(20.dp))
                        !detailAllowed && librariesError != null -> MediaProblemCard(MediaProblem("无法读取媒体库", librariesError!!, "重试"), retry, Modifier.padding(20.dp))
                        detailError != null -> MediaProblemCard(MediaProblem("无法打开影视", detailError!!, "重试"), retry, Modifier.padding(20.dp))
                        connectionError != null -> MediaProblemCard(MediaProblem("无法连接影视源", connectionError!!, "重试"), retry, Modifier.padding(20.dp))
                        else -> PhoneDetailLoading("正在准备影视详情", Modifier.padding(20.dp))
                    }
                }
            }
        }
        current != null && creditsOpen -> UGreenRefresh("刷新绿联演职员", ugreenKey(current.video), detailLoading,
            { detailRefresh++ }) {
            Column {
                detailError?.let { MediaProblemCard(MediaProblem("无法刷新演职员", it, "重试"), { detailRefresh++ }) }
                UGreenCredits(current, imageLoader, ::back)
            }
        }
        current != null -> {
            val fallbackVideo = remember(current.video.libraryId, current.video.id, allVideos, videos) {
                (allVideos + videos).firstOrNull { it.libraryId == current.video.libraryId && it.id == current.video.id }
            }
            val state = ugreenDetailState("${session.owner}/ugreen/$restoredRevision", current, false, detailError, fallbackVideo = fallbackVideo)
            UGreenRefresh("刷新绿联影视详情", state.id, detailLoading, { detailRefresh++ },
                enabled = choosingFiles.isEmpty(), immersive = true) {
                PhoneMediaDetail(state, imageLoader, onAction = actionHandler@{ action ->
                    if (detail !== current) return@actionHandler
                    when (action) {
                        PhoneMediaAction.Back -> back()
                        is PhoneMediaAction.SetEpisodeNumbers -> onEpisodeNumbers(action.numbers)
                        is PhoneMediaAction.Play -> {
                            val direct = if (action.kind == MediaTargetKind.EPISODE) current.files.firstOrNull { it.id.toString() == action.id }
                                else current.files.firstOrNull { it.id == selectedFileId } ?: current.files.singleOrNull()
                            if (direct != null) {
                                choosingFiles = ""
                                onPlayback(current.video, direct, if (action.fromStart) 0 else ugreenResumeMs(current, direct))
                            } else if (current.files.isNotEmpty()) choosingFiles = "play"
                        }
                        is PhoneMediaAction.Sources -> choosingFiles = "select"
                        is PhoneMediaAction.AllCredits -> creditsOpen = true
                        is PhoneMediaAction.Retry -> if (action.section == "detail") detailRefresh++
                        else -> Unit
                    }
                }, display = display)
            }
            if (choosingFiles.isNotEmpty()) UGreenFileChooser(current, selectedFileId, choosingFiles == "play",
                onDismiss = { choosingFiles = "" }, onSelected = { if (detail === current) selectedFileId = it }, onConfirm = confirm@{ file ->
                    if (detail !== current || file !in current.files) return@confirm
                    val play = choosingFiles == "play"
                    selectedFileId = file.id; choosingFiles = ""
                    if (play) onPlayback(current.video, file, ugreenResumeMs(current, file))
                })
        }
        searching -> {
            val result = when (searchCategory) {
                "movies" -> results.movies
                "series" -> results.series
                else -> remember(results) { (results.movies + results.series).distinctBy(::ugreenKey) }
            }
            val submitted = submittedQuery.isNotBlank()
            val pendingAccess = submitted && !authorized
            val issue = if (pendingAccess) librariesError ?: connectionError else searchError
            Column(Modifier.fillMaxSize()) {
                PhoneMediaSearchBar(query, "搜索绿联电影和剧集", ::editQuery, ::submitSearch, ::back,
                    autoFocus = query.isEmpty() && submittedQuery.isEmpty(), modifier = Modifier.padding(start = 20.dp, end = 12.dp, top = 8.dp))
                LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("all" to "全部", "movies" to "电影", "series" to "剧集")) { (key, label) ->
                        FilterChip(selected = searchCategory == key, onClick = { searchCategory = key },
                            label = { Text(label, style = PhoneMediaType.action) }, modifier = Modifier.heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.medium)
                    }
                }
                UGreenRefresh("刷新绿联搜索结果", submittedQuery to searchCategory, searchRefreshing,
                    { loadSearch(reset = true, refresh = true) }, enabled = submitted && (!searchLoading || searchRefreshing)) {
                    searchPages.SaveableStateProvider(searchCategory) {
                        UGreenVideoGrid(result, imageLoader, display,
                            loading = searchLoading && !searchRefreshing || pendingAccess && issue == null,
                            error = issue, hasMore = results.hasMore && !searchRefreshing,
                            searched = submitted, emptyText = "没有找到相关影视",
                            onRetry = { loadSearch(reset = retrySearchFirstPage, refresh = retrySearchFirstPage) },
                            onMore = { loadSearch(reset = false) }, onOpen = ::openVideo)
                    }
                }
            }
        }
        embedded && connection?.configured == true -> {
            val page = phoneMediaPageForTab(activeTab)
            val mappedLibraries = remember(libraries) {
                libraries.filter { it.canView }.map { lib ->
                    MediaLibrarySummary(
                        id = lib.id.toString(),
                        name = lib.name,
                        revision = 1L,
                        role = MediaLibraryRole.VIEWER,
                        archived = false,
                        contentKind = MediaLibraryKind.MIXED,
                    )
                }
            }
            val target = activePage()
            fun activeTarget(): Boolean = currentHostActive && !configuring && detailVideoId == null && !searching &&
                presentedConnection == connection && target == activePage()
            val individual = page == PhoneMediaPage.LIBRARIES && selectedLibraryId != null
            val currentList = remember(target, allVideos, videos) {
                if (individual) videos else ugreenBrowseItems(allVideos, target)
            }
            val refreshing = if (individual) videosRefreshing else librariesRefreshing && aggregateRefreshPage == target
            val currentError = if (individual && authorized) videosError else librariesError ?: connectionError
            val currentLoading = !refreshing && if (individual) videosLoading ||
                (videoPage == 0 && currentError == null) else librariesLoading
            val browseSource = MediaBrowseSource(
                history = browseHistory,
                project = { state, tab ->
                    val id = tab.library?.toLongOrNull()
                    val known = id?.takeIf { it in authorizedLibraries.orEmpty() }?.let(videoPages::get)
                    val result = neighbor?.takeIf { it.library == id && it.source == connection }?.result
                    val loaded = (result as? MediaReadResult.Success)?.value
                    val failure = (result as? MediaReadResult.Failure)?.error
                    val entries = when {
                        id == null -> ugreenBrowseItems(allVideos, tab)
                        id !in authorizedLibraries.orEmpty() || failure?.invalidatesVisibleData() == true -> emptyList()
                        known != null -> known.items
                        loaded != null -> ugreenBrowseItems(loaded.items, tab).distinctBy(::ugreenKey)
                        else -> ugreenBrowseItems(allVideos, tab)
                    }
                    val issue = if (id == null) librariesError ?: connectionError else
                        known?.error ?: failure?.let { "绿联影片暂时无法读取，请重试。" }
                    state.copy(selection = PhoneMediaBrowseSelection(libraryId = tab.library, kind = tab.category ?: "all"),
                        catalog = MediaSection(entries.map(::ugreenPoster),
                            loading = if (id == null) librariesLoading else known == null && result == null,
                            problem = issue?.let { MediaProblem("绿联影视中心", it, "重试") }),
                        selectedCategory = tab.category)
                },
                preview = { tab ->
                    previewLibrary(tab?.takeIf { activeTarget() }?.library?.toLongOrNull())
                },
                select = { tab ->
                    if (activeTarget() && page == tab.root) {
                        if (page == PhoneMediaPage.LIBRARIES) selectLibrary(tab.library?.toLongOrNull())
                        else if (tab.category != null) ugreenCategory = tab.category
                    }
                },
            )
            val featuredList = remember(allVideos) {
                val withBackdrop = allVideos.filter { it.backdrop != null }
                (if (withBackdrop.isNotEmpty()) withBackdrop else allVideos).take(5)
            }
            val updatedSeriesList = remember(allVideos) {
                allVideos.filter { it.type == 2 }.take(12)
            }
            val videoByKey = remember(allVideos, videos) {
                (allVideos + videos).associateBy(::ugreenKey)
            }
            val homeState = PhoneMediaHomeState(
                scopeKey = "$browseScope/${session.owner}/$activeTab",
                selection = PhoneMediaBrowseSelection(libraryId = target.library, kind = target.category ?: "all"),
                canFilterAndSort = false,
                view = display.catalogView,
                interactionBlocked = !activeTarget(),
                catalogRefreshing = if (individual) videosLoading else librariesLoading,
                featured = MediaSection(featuredList.map(::ugreenPoster), loading = currentLoading && featuredList.isEmpty()),
                continuing = MediaSection(),
                catalog = MediaSection(
                    entries = currentList.map(::ugreenPoster),
                    loading = currentLoading,
                    problem = currentError?.let { MediaProblem("绿联影视中心", it, "重试") },
                    hasMore = page == PhoneMediaPage.LIBRARIES && selectedLibraryId != null && videosHaveMore,
                ),
                updatedSeries = MediaSection(updatedSeriesList.map(::ugreenPoster), loading = currentLoading && updatedSeriesList.isEmpty()),
                categories = listOf(
                    MediaCategory("all", "全部"),
                    MediaCategory("movie", "电影"),
                    MediaCategory("series", "剧集"),
                ),
                selectedCategory = ugreenCategory,
                catalogTitle = when (ugreenCategory) {
                    "movie" -> "电影"
                    "series" -> "剧集"
                    else -> "全部影视"
                },
                libraryExists = mappedLibraries.isNotEmpty() || librariesLoading,
                canManage = false,
                canSearch = true,
                canSearchCollections = false,
                carouselAutoAdvance = display.carouselAutoAdvance,
                showFeatured = display.isHomeSectionVisible(PhoneMediaHomeSection.FEATURED),
                density = display.density,
                display = display,
            )
            pages.SaveableStateProvider(homeState.scopeKey) {
                PhoneMediaHome(
                    state = homeState,
                    refreshing = refreshing,
                    onRefresh = {
                        if (activeTarget()) {
                            if (individual && authorized) loadVideos(reset = true, refresh = true)
                            else loadLibraries(refresh = true)
                        }
                    },
                    imageLoader = imageLoader,
                    onAction = { action ->
                        if (activeTarget()) when (action) {
                            is PhoneMediaAction.OpenItem -> videoByKey[action.id]?.let(::openVideo)
                            PhoneMediaAction.Search -> { searching = true; searchError = null }
                            is PhoneMediaAction.Category -> ugreenCategory = action.id
                            PhoneMediaAction.ViewAllCatalog -> {
                                selectLibrary(null)
                                onSwitchTab?.invoke("libraries")
                            }
                            PhoneMediaAction.ViewAllSeries -> {
                                ugreenCategory = "series"
                                onSwitchTab?.invoke("categories")
                            }
                            is PhoneMediaAction.LoadMore -> if (page == PhoneMediaPage.LIBRARIES && selectedLibraryId != null) loadVideos(reset = false)
                            is PhoneMediaAction.Retry -> {
                                if (individual && authorized) loadVideos(reset = retryFirstPage, refresh = retryFirstPage)
                                else loadLibraries(refresh = true)
                            }
                            else -> Unit
                        }
                    },
                    page = page,
                    libraries = mappedLibraries,
                    selectedLibrary = selectedLibraryId?.toString(),
                    browseSource = browseSource,
                    onExit = onExit,
                    navigationPreferences = display,
                    showSourceSwitcher = onSelectSource != null,
                    activeSource = PhoneMediaServiceSource.UGREEN,
                    onSelectSource = onSelectSource ?: {},
                )
            }
        }
        selectedLibraryId != null && authorized -> {
            val library = libraries.firstOrNull { it.id == selectedLibraryId }
            Column(Modifier.fillMaxSize()) {
                FilewayTopAppBar(library?.name ?: "媒体库", leadingIcon = Art.drawable.fileway_ic_arrow_back,
                    leadingDescription = "返回", onLeadingClick = ::back)
                UGreenRefresh("刷新绿联媒体库", selectedLibraryId, videosRefreshing,
                    { loadVideos(reset = true, refresh = true) }, enabled = !videosLoading || videosRefreshing) {
                    pages.SaveableStateProvider("library/$selectedLibraryId") {
                        UGreenVideoGrid(videos, imageLoader, display, videosLoading && !videosRefreshing, videosError,
                            videosHaveMore && !videosRefreshing, searched = true, emptyText = "这个媒体库还没有可浏览的影视。",
                            onRetry = { loadVideos(reset = retryFirstPage, refresh = retryFirstPage) },
                            onMore = { loadVideos(reset = false) }, onOpen = ::openVideo)
                    }
                }
            }
        }
        connectionLoading && connection == null -> Column(Modifier.fillMaxSize()) {
            FilewayTopAppBar("绿联影视源", leadingIcon = Art.drawable.fileway_ic_arrow_back, leadingDescription = "返回", onLeadingClick = onBack)
            PhoneDetailLoading("正在读取连接", Modifier.padding(20.dp))
        }
        connection == null && connectionError != null -> Column(Modifier.fillMaxSize()) {
            FilewayTopAppBar("绿联影视源", leadingIcon = Art.drawable.fileway_ic_arrow_back, leadingDescription = "返回", onLeadingClick = onBack)
            UGreenRefresh("刷新绿联连接", repository, false, { connectionRefresh++ }) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    MediaProblemCard(MediaProblem("无法读取连接", connectionError!!, "重试"), { connectionRefresh++ }, Modifier.padding(20.dp))
                }
            }
        }
        connection?.configured == true -> Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val isPhone = !io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout.current.useNavigationRail
            if (embedded && onSelectSource != null) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(start = PhoneMediaSpace.gutterPhone, end = 6.dp).heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isPhone) {
                        PhoneMediaServiceSourceCapsule(
                            active = PhoneMediaServiceSource.UGREEN,
                            onSelect = onSelectSource,
                        )
                    } else {
                        Text("绿联云影视", style = PhoneMediaType.pageTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    PhoneMediaGlassPill(
                        onClick = { searching = true; searchError = null },
                        modifier = Modifier.weight(1f).heightIn(min = 38.dp).padding(horizontal = 4.dp),
                    ) {
                        Spacer(Modifier.width(12.dp))
                        PhoneMediaIcon(Art.drawable.fileway_ic_search, null, Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(6.dp))
                        Text("搜索绿联电影和剧集", style = PhoneMediaType.secondary,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    MediaIconAction(Art.drawable.fileway_ic_settings, "绿联连接设置", { configuring = true })
                    onExit?.let { exit ->
                        MediaIconAction(io.github.kkwans.nasfilebrowser.R.drawable.media_ic_sign_out, "退出影视中心", exit)
                    }
                }
            } else {
                FilewayTopAppBar("绿联影视源", leadingIcon = Art.drawable.fileway_ic_arrow_back, leadingDescription = "返回", onLeadingClick = onBack)
            }
            UGreenRefresh("刷新绿联媒体库列表", repository, librariesRefreshing, { loadLibraries(refresh = true) },
                enabled = !librariesLoading || librariesRefreshing) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = PhoneMediaSpace.gutterPhone, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (!embedded) {
                        item(key = "search") { MediaSearchEntry(onClick = { searching = true; searchError = null }, placeholder = "搜索绿联电影和剧集") }
                        item(key = "connection") {
                            MediaSettingsGroup("影视来源") {
                                MediaSettingsAction("绿联连接", "已配置 · 管理连接和检查状态", Art.drawable.fileway_ic_settings) { configuring = true }
                            }
                        }
                    }
                    connectionError?.let { message -> item(key = "connection-error") {
                        MediaProblemCard(MediaProblem("连接检查未完成", message, "重试"), { connectionRefresh++ })
                    } }
                    item(key = "library-heading") { MediaHeading("媒体库") }
                    if (librariesLoading && !librariesRefreshing && libraries.isEmpty()) item(key = "loading") { PhoneDetailLoading("正在读取媒体库") }
                    librariesError?.let { message -> item(key = "error") {
                        MediaProblemCard(MediaProblem("无法读取媒体库", message, "重试"), { loadLibraries(refresh = true) })
                    } }
                    if (!librariesLoading && librariesError == null && libraries.isEmpty()) item(key = "empty") {
                        FilewayEmptyState(Art.drawable.fileway_ic_library, "还没有可浏览的媒体库", "请在绿联影视中心检查媒体库。")
                    }
                    items(libraries, key = { "library/${it.id}" }) { library ->
                        MediaSettingsAction(library.name, if (library.canView) "${library.videoCount} 个视频" else "当前账号无访问权限",
                            Art.drawable.fileway_ic_library, enabled = library.canView) {
                            cancelVideos(); videos = emptyList(); videoPage = 0; videosHaveMore = false; videosError = null
                            selectedLibraryId = library.id
                        }
                    }
                }
            }
        }
        else -> UGreenConnectionForm(connection, savingConnection, connectionError, onBack = onBack,
            onSave = { host, port, username, password, insecure ->
                savingConnection = true; connectionError = null
                scope.launch {
                    try {
                        when (val result = repository.saveUGreenConnection(host, port, username, password, connection?.revision ?: 0, insecure)) {
                            is MediaReadResult.Success -> if (result.scope == repository.scope) {
                                clearSource(); connection = result.value; restoredRevision = result.value.revision; configuring = false
                                when (val checked = repository.checkUGreenConnection()) {
                                    is MediaReadResult.Success -> if (checked.scope == repository.scope && checked.value) loadLibraries()
                                        else connectionError = "连接已保存，但绿联检查失败，请确认 NAS 服务已启动。"
                                    is MediaReadResult.Failure -> connectionError = "连接已保存，但暂时无法检查绿联服务，请稍后刷新。"
                                }
                            }
                            is MediaReadResult.Failure -> if (result.scope == repository.scope) connectionError = if (result.error.mutationMayHaveCommitted)
                                "保存结果尚未确认，请先刷新连接状态。" else "无法保存绿联连接，请检查地址、账号和密码。"
                        }
                    } finally { savingConnection = false }
                }
            })
    }
    }
}
