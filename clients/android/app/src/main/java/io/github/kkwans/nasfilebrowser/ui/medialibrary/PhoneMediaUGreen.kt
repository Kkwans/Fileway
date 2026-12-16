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
import io.github.kkwans.nasfilebrowser.data.UGreenConnection
import io.github.kkwans.nasfilebrowser.data.UGreenDetail
import io.github.kkwans.nasfilebrowser.data.UGreenFile
import io.github.kkwans.nasfilebrowser.data.UGreenLibrary
import io.github.kkwans.nasfilebrowser.data.UGreenVideo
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
    onSwitchTab: ((String) -> Unit)? = null,
    onSelectSource: ((PhoneMediaServiceSource) -> Unit)? = null,
    onExit: (() -> Unit)? = null,
    onSubrouteChanged: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val pages = rememberSaveableStateHolder()
    var connection by remember(repository) { mutableStateOf<UGreenConnection?>(null) }
    var connectionLoading by remember(repository) { mutableStateOf(true) }
    var connectionError by remember(repository) { mutableStateOf<String?>(null) }
    var configuring by rememberSaveable(session.owner) { mutableStateOf(false) }
    var savingConnection by remember(repository) { mutableStateOf(false) }
    var connectionRefresh by remember(repository) { mutableIntStateOf(0) }

    var libraries by remember(repository) { mutableStateOf<List<UGreenLibrary>>(emptyList()) }
    var librariesLoading by remember(repository) { mutableStateOf(false) }
    var librariesError by remember(repository) { mutableStateOf<String?>(null) }
    var selectedLibraryId by rememberSaveable(session.owner) { mutableStateOf<Long?>(null) }
    var ugreenCategory by rememberSaveable(session.owner) { mutableStateOf("all") }
    var allVideos by remember(repository) { mutableStateOf<List<UGreenVideo>>(emptyList()) }
    var allVideosLoading by remember(repository) { mutableStateOf(false) }
    var videos by remember(repository) { mutableStateOf<List<UGreenVideo>>(emptyList()) }
    var videoPage by remember(repository) { mutableIntStateOf(0) }
    var videosHaveMore by remember(repository) { mutableStateOf(false) }
    var videosLoading by remember(repository) { mutableStateOf(false) }
    var videosError by remember(repository) { mutableStateOf<String?>(null) }

    var searching by rememberSaveable(session.owner) { mutableStateOf(false) }
    var query by rememberSaveable(session.owner) { mutableStateOf("") }
    var submittedQuery by rememberSaveable(session.owner) { mutableStateOf("") }
    var searchCategory by rememberSaveable(session.owner) { mutableStateOf("all") }
    var searchRefresh by remember(repository) { mutableIntStateOf(0) }
    var movies by remember(repository) { mutableStateOf<List<UGreenVideo>>(emptyList()) }
    var series by remember(repository) { mutableStateOf<List<UGreenVideo>>(emptyList()) }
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
    var librariesGeneration by remember(repository) { mutableLongStateOf(0) }
    var videosGeneration by remember(repository) { mutableLongStateOf(0) }
    var searchGeneration by remember(repository) { mutableLongStateOf(0) }
    var detailGeneration by remember(repository) { mutableLongStateOf(0) }

    fun cancelVideos() {
        videosGeneration++; videosJob?.cancel(); videosLoading = false
    }
    fun loadLibraries() {
        librariesJob?.cancel()
        val generation = ++librariesGeneration
        librariesLoading = true; librariesError = null
        librariesJob = scope.launch {
            try {
                val result = repository.ugreenLibraries()
                coroutineContext.ensureActive()
                if (generation != librariesGeneration || result.scope != repository.scope) return@launch
                when (result) {
                    is MediaReadResult.Success -> libraries = result.value
                    is MediaReadResult.Failure -> {
                        if (result.error.invalidatesVisibleData()) libraries = emptyList()
                        librariesError = "无法读取绿联媒体库，请检查连接后重试。"
                    }
                }
            } finally { if (generation == librariesGeneration) librariesLoading = false }
        }
    }
    fun loadVideos(reset: Boolean) {
        val libraryId = selectedLibraryId ?: return
        if (!reset && (videosLoading || !videosHaveMore)) return
        videosJob?.cancel()
        val generation = ++videosGeneration
        val page = if (reset) 1 else videoPage + 1
        videosLoading = true; videosError = null
        videosJob = scope.launch {
            try {
                val result = repository.ugreenVideos(libraryId, page)
                coroutineContext.ensureActive()
                if (generation != videosGeneration || selectedLibraryId != libraryId || result.scope != repository.scope) return@launch
                when (result) {
                    is MediaReadResult.Success -> {
                        videos = (if (reset) result.value.items else videos + result.value.items).distinctBy(::ugreenKey)
                        videoPage = page; videosHaveMore = result.value.hasMore
                    }
                    is MediaReadResult.Failure -> {
                        if (result.error.invalidatesVisibleData()) { videos = emptyList(); videosHaveMore = false }
                        videosError = "绿联影片暂时无法读取，请重试。"
                    }
                }
            } finally { if (generation == videosGeneration) videosLoading = false }
        }
    }
    fun openVideo(video: UGreenVideo) {
        detailGeneration++
        if (detailLibraryId != video.libraryId || detailVideoId != video.id) detail = null
        detailLibraryId = video.libraryId; detailVideoId = video.id; detailError = null; detailRefresh++
    }
    fun editQuery(value: String) {
        if (value.length > 200 || value.any(Char::isISOControl)) return
        searchGeneration++
        query = value; submittedQuery = ""; searchLoading = false; searchError = null
        movies = emptyList(); series = emptyList()
    }
    fun submitSearch() {
        val requested = query.trim()
        if (requested.isEmpty()) return
        focus.clearFocus()
        searchGeneration++; submittedQuery = requested; searchError = null; searchRefresh++
    }
    fun back() {
        when {
            choosingFiles.isNotEmpty() -> choosingFiles = ""
            creditsOpen -> creditsOpen = false
            detailVideoId != null -> {
                detailGeneration++; detailLibraryId = null; detailVideoId = null; detail = null; detailError = null
            }
            searching -> {
                searchGeneration++; searching = false; query = ""; submittedQuery = ""
                movies = emptyList(); series = emptyList(); searchLoading = false; searchError = null
            }
            selectedLibraryId != null -> {
                cancelVideos(); selectedLibraryId = null; videos = emptyList(); videosError = null; videosHaveMore = false
            }
            configuring -> if (!savingConnection) { configuring = false; connectionError = null }
            !savingConnection -> onBack()
        }
    }

    DisposableEffect(repository) {
        onDispose { librariesJob?.cancel(); videosJob?.cancel() }
    }
    LaunchedEffect(repository, connectionRefresh) {
        connectionLoading = true
        val result = repository.ugreenConnection()
        coroutineContext.ensureActive()
        if (result.scope != repository.scope) return@LaunchedEffect
        when (result) {
            is MediaReadResult.Success -> { connection = result.value; connectionError = null }
            is MediaReadResult.Failure -> {
                if (result.error.invalidatesVisibleData()) {
                    connection = null; libraries = emptyList(); videos = emptyList(); movies = emptyList(); series = emptyList(); detail = null
                }
                connectionError = "无法读取绿联连接配置，请重试。"
            }
        }
        connectionLoading = false
        if (connection?.configured == true) loadLibraries()
    }
    LaunchedEffect(repository, connection?.configured, libraries) {
        if (connection?.configured != true || libraries.isEmpty()) return@LaunchedEffect
        val viewable = libraries.filter { it.canView }.take(8)
        if (viewable.isEmpty()) { allVideos = emptyList(); return@LaunchedEffect }
        allVideosLoading = true
        try {
            val collected = mutableListOf<UGreenVideo>()
            for (lib in viewable) {
                val res = repository.ugreenVideos(lib.id, 1)
                coroutineContext.ensureActive()
                if (res is MediaReadResult.Success && res.scope == repository.scope) {
                    collected += res.value.items
                }
            }
            allVideos = collected.distinctBy(::ugreenKey)
        } finally {
            allVideosLoading = false
        }
    }
    LaunchedEffect(repository, connection?.configured, selectedLibraryId) {
        if (connection?.configured == true && selectedLibraryId != null) loadVideos(reset = true)
    }
    LaunchedEffect(repository, searching, submittedQuery, searchRefresh) {
        if (!searching || submittedQuery.isBlank()) return@LaunchedEffect
        val requested = submittedQuery
        val generation = ++searchGeneration
        searchLoading = true; searchError = null
        try {
            val result = repository.ugreenSearch(requested)
            coroutineContext.ensureActive()
            if (generation != searchGeneration || !searching || submittedQuery != requested || result.scope != repository.scope) return@LaunchedEffect
            when (result) {
                is MediaReadResult.Success -> { movies = result.value.movies; series = result.value.tv }
                is MediaReadResult.Failure -> {
                    if (result.error.invalidatesVisibleData()) { movies = emptyList(); series = emptyList() }
                    searchError = "搜索未完成，请检查连接后重试。"
                }
            }
        } finally { if (generation == searchGeneration) searchLoading = false }
    }
    LaunchedEffect(repository, connection?.configured, detailLibraryId, detailVideoId, detailRefresh) {
        val libraryId = detailLibraryId ?: return@LaunchedEffect
        val videoId = detailVideoId ?: return@LaunchedEffect
        if (connection?.configured != true) return@LaunchedEffect
        val generation = ++detailGeneration
        detailLoading = true; detailError = null
        try {
            val result = repository.ugreenDetail(libraryId, videoId)
            coroutineContext.ensureActive()
            if (generation != detailGeneration || detailLibraryId != libraryId || detailVideoId != videoId || result.scope != repository.scope) return@LaunchedEffect
            when (result) {
                is MediaReadResult.Success -> detail = result.value
                is MediaReadResult.Failure -> {
                    if (result.error.invalidatesVisibleData()) detail = null
                    detailError = "无法读取影视详情，请重试。"
                }
            }
        } finally { if (generation == detailGeneration) detailLoading = false }
    }
    LaunchedEffect(activeTab) {
        detailVideoId = null
        detailLibraryId = null
        detail = null
        detailError = null
        creditsOpen = false
        choosingFiles = ""
        searching = false
    }
    LaunchedEffect(initialVideo) {
        if (initialVideo != null) { openVideo(initialVideo); onInitialVideoConsumed() }
    }
    LaunchedEffect(detail) {
        val loaded = detail ?: return@LaunchedEffect
        if (selectedFileId !in loaded.files.map { it.id }) {
            selectedFileId = loaded.files.firstOrNull { it.id == loaded.progressFileId && loaded.progressMs > 0 }?.id
                ?: loaded.files.singleOrNull()?.id
        }
    }
    BackHandler { back() }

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
                                    connection = result.value; configuring = false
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
            when {
                detailLoading || connectionLoading -> PhoneDetailLoading("正在读取影视详情", Modifier.padding(20.dp))
                detailError != null -> MediaProblemCard(MediaProblem("无法打开影视", detailError!!, "重试"), { detailRefresh++ }, Modifier.padding(20.dp))
                connectionError != null -> MediaProblemCard(MediaProblem("无法连接影视源", connectionError!!, "重试"), { connectionRefresh++ }, Modifier.padding(20.dp))
                else -> PhoneDetailLoading("正在准备影视详情", Modifier.padding(20.dp))
            }
        }
        current != null && creditsOpen -> UGreenCredits(current, imageLoader, ::back)
        current != null -> {
            val fallbackVideo = remember(current.video.libraryId, current.video.id, allVideos, videos) {
                (allVideos + videos).firstOrNull { it.libraryId == current.video.libraryId && it.id == current.video.id }
            }
            val state = ugreenDetailState(session.owner, current, detailLoading, detailError, fallbackVideo = fallbackVideo)
            PhoneMediaDetail(state, imageLoader, onAction = { action ->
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
            if (choosingFiles.isNotEmpty()) UGreenFileChooser(current, selectedFileId, choosingFiles == "play",
                onDismiss = { choosingFiles = "" }, onSelected = { selectedFileId = it }, onConfirm = { file ->
                    val play = choosingFiles == "play"
                    selectedFileId = file.id; choosingFiles = ""
                    if (play) onPlayback(current.video, file, ugreenResumeMs(current, file))
                })
        }
        searching -> {
            val result = when (searchCategory) {
                "movies" -> movies
                "series" -> series
                else -> (movies + series).distinctBy(::ugreenKey)
            }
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
                pages.SaveableStateProvider("search/$searchCategory") {
                    UGreenVideoGrid(result, imageLoader, display, searchLoading, searchError, hasMore = false,
                        searched = submittedQuery.isNotBlank(), emptyText = "没有找到相关影视",
                        onRetry = { searchRefresh++ }, onMore = {}, onOpen = ::openVideo)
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
            val currentList = when (page) {
                PhoneMediaPage.HOME -> allVideos
                PhoneMediaPage.LIBRARIES -> if (selectedLibraryId == null) allVideos else videos
                PhoneMediaPage.CATEGORIES -> when (ugreenCategory) {
                    "movie" -> allVideos.filter { it.type != 2 }
                    "series" -> allVideos.filter { it.type == 2 }
                    else -> allVideos
                }
            }
            val currentLoading = when (page) {
                PhoneMediaPage.LIBRARIES -> if (selectedLibraryId == null) (librariesLoading || allVideosLoading) else videosLoading
                else -> librariesLoading || allVideosLoading
            }
            val currentError = when (page) {
                PhoneMediaPage.LIBRARIES -> if (selectedLibraryId == null) (librariesError ?: connectionError) else videosError
                else -> librariesError ?: connectionError
            }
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
                scopeKey = "${session.owner}/ugreen/$activeTab/${selectedLibraryId ?: "all"}/$ugreenCategory",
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
                libraryExists = libraries.isNotEmpty() || librariesLoading,
                canManage = false,
                canSearch = true,
                canSearchCollections = false,
                carouselAutoAdvance = display.carouselAutoAdvance,
                showFeatured = display.isHomeSectionVisible(PhoneMediaHomeSection.FEATURED),
                density = display.density,
                display = display,
            )
            PhoneMediaHome(
                state = homeState,
                imageLoader = imageLoader,
                onAction = { action ->
                    when (action) {
                        is PhoneMediaAction.OpenItem -> videoByKey[action.id]?.let(::openVideo)
                        PhoneMediaAction.Search -> { searching = true; searchError = null }
                        is PhoneMediaAction.Category -> ugreenCategory = action.id
                        PhoneMediaAction.ViewAllCatalog -> onSwitchTab?.invoke("libraries")
                        PhoneMediaAction.ViewAllSeries -> {
                            ugreenCategory = "series"
                            onSwitchTab?.invoke("categories")
                        }
                        is PhoneMediaAction.LoadMore -> if (page == PhoneMediaPage.LIBRARIES && selectedLibraryId != null) loadVideos(reset = false)
                        is PhoneMediaAction.Retry -> {
                            if (page == PhoneMediaPage.LIBRARIES && selectedLibraryId != null) loadVideos(reset = videoPage == 0)
                            else loadLibraries()
                        }
                        else -> Unit
                    }
                },
                page = page,
                libraries = mappedLibraries,
                selectedLibrary = selectedLibraryId?.toString(),
                onLibrary = { id ->
                    val parsed = id?.toLongOrNull()
                    if (parsed != selectedLibraryId) {
                        cancelVideos()
                        videos = emptyList(); videoPage = 0; videosHaveMore = false; videosError = null
                        selectedLibraryId = parsed
                    }
                },
                onBack = { onSwitchTab?.invoke("home") ?: onBack() },
                onExit = onExit,
                navigationPreferences = display,
                showSourceSwitcher = onSelectSource != null,
                activeSource = PhoneMediaServiceSource.UGREEN,
                onSelectSource = onSelectSource ?: {},
            )
        }
        selectedLibraryId != null -> {
            val library = libraries.firstOrNull { it.id == selectedLibraryId }
            Column(Modifier.fillMaxSize()) {
                FilewayTopAppBar(library?.name ?: "媒体库", leadingIcon = Art.drawable.fileway_ic_arrow_back,
                    leadingDescription = "返回", onLeadingClick = ::back)
                pages.SaveableStateProvider("library/$selectedLibraryId") {
                    UGreenVideoGrid(videos, imageLoader, display, videosLoading, videosError, videosHaveMore,
                        searched = true, emptyText = "这个媒体库还没有可浏览的影视。",
                        onRetry = { loadVideos(reset = videoPage == 0) }, onMore = { loadVideos(reset = false) }, onOpen = ::openVideo)
                }
            }
        }
        connectionLoading && connection == null -> Column(Modifier.fillMaxSize()) {
            FilewayTopAppBar("绿联影视源", leadingIcon = Art.drawable.fileway_ic_arrow_back, leadingDescription = "返回", onLeadingClick = onBack)
            PhoneDetailLoading("正在读取连接", Modifier.padding(20.dp))
        }
        connection == null && connectionError != null -> Column(Modifier.fillMaxSize()) {
            FilewayTopAppBar("绿联影视源", leadingIcon = Art.drawable.fileway_ic_arrow_back, leadingDescription = "返回", onLeadingClick = onBack)
            MediaProblemCard(MediaProblem("无法读取连接", connectionError!!, "重试"), { connectionRefresh++ }, Modifier.padding(20.dp))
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
                        modifier = Modifier.weight(1f).height(38.dp).padding(horizontal = 4.dp),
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
                if (librariesLoading && libraries.isEmpty()) item(key = "loading") { PhoneDetailLoading("正在读取媒体库") }
                librariesError?.let { message -> item(key = "error") {
                    MediaProblemCard(MediaProblem("无法读取媒体库", message, "重试"), ::loadLibraries)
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
        else -> UGreenConnectionForm(connection, savingConnection, connectionError, onBack = onBack,
            onSave = { host, port, username, password, insecure ->
                savingConnection = true; connectionError = null
                scope.launch {
                    try {
                        when (val result = repository.saveUGreenConnection(host, port, username, password, connection?.revision ?: 0, insecure)) {
                            is MediaReadResult.Success -> if (result.scope == repository.scope) {
                                connection = result.value; configuring = false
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
