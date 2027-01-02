package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick as semanticClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Scale
import coil3.size.Size as CoilSize
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.app.*
import io.github.kkwans.nasfilebrowser.data.*
import kotlinx.coroutines.*

private val browseRoutes = listOf(TvRoute.FILES, TvRoute.VIDEO, TvRoute.MUSIC, TvRoute.IMAGES)
private val tileGap = 12.dp
private val tileFocusInset = 5.dp

@Composable
fun TvBrowseScreen(model: TvModel, onExit: () -> Unit, active: Boolean = true, onCatalog: (() -> Unit)? = null,
    onMediaPersonal: (() -> Unit)? = null, onMediaDownloads: (() -> Unit)? = null) {
    val state by model.state.collectAsStateWithLifecycle()
    val favorites by model.favorites.state.collectAsStateWithLifecycle()
    val photoSources by model.photoSources.collectAsStateWithLifecycle()
    val recent by model.recentAccess.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val bodyFocus = remember { FocusRequester() }
    val ribbon = LocalTvRibbon.current
    val destinationFocus = ribbon.up
    val layout = LocalTvLayout.current
    val interactive = LocalTvInteractive.current
    val homeEntryFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    val locationFocus = remember { FocusRequester() }
    val optionsFocus = remember { FocusRequester() }
    val previewDetails = remember { FocusRequester() }
    var restoringPreview by remember(model.anchorKey()) { mutableStateOf(false) }
    var inspectorHasFocus by remember(model.anchorKey()) { mutableStateOf(false) }
    val sortFocus = remember { FocusRequester() }
    var sortOpen by remember { mutableStateOf(false) }
    val order = state.directoryOrder
    var searchOpen by remember { mutableStateOf(false) }
    var details by remember(model.anchorKey(), state.search) { mutableStateOf<ResourceRef?>(null) }
    var detailCandidates by remember(model.anchorKey(), state.search) { mutableStateOf<List<ResourceRef>>(emptyList()) }
    val photos = !state.search && state.route == TvRoute.IMAGES
    val personal = !state.search && state.route in setOf(TvRoute.MUSIC, TvRoute.FAVORITES, TvRoute.RECENT, TvRoute.RECENT_ACCESS)
    val fullPage = photos || personal || (!state.search && state.route in setOf(TvRoute.SETTINGS, TvRoute.DOWNLOADS))
    var locationOpen by remember { mutableStateOf(false) }
    var optionsOpen by remember { mutableStateOf(false) }
    var restoreRequest by remember { mutableIntStateOf(0) }
    val atHome = !state.search && state.route == TvRoute.HOME
    val inSettings = !state.search && state.route == TvRoute.SETTINGS
    var homeEngaged by remember(model.anchorKey(), state.search) { mutableStateOf(false) }
    val canBrowse = state.route in browseRoutes
    val globalSearch = !canBrowse
    val panelOpen = sortOpen || searchOpen || locationOpen || optionsOpen || details != null
    val canRestore by rememberUpdatedState(active && interactive && !panelOpen)
    val hasParent = !state.search && canBrowse && state.path != "/"
    val ready = !state.busy || state.search || state.files.isNotEmpty()
    val sessionOwner = model.context
    var enrichedFavorites by remember(sessionOwner?.owner, favorites.items) { mutableStateOf<Map<String, ResourceRef>>(emptyMap()) }
    LaunchedEffect(sessionOwner, state.route, favorites.items) {
        if (sessionOwner == null || state.route != TvRoute.FAVORITES) return@LaunchedEffect
        val openable = favorites.items.filter { it.openable }
        if (openable.isEmpty()) {
            enrichedFavorites = emptyMap()
            return@LaunchedEffect
        }
        val rows = runCatching {
            withContext(Dispatchers.IO) {
                sessionOwner.api.resourceBatch(openable.map { it.path }, openable.map { it.wirePath })
            }
        }.getOrNull() ?: return@LaunchedEffect
        val map = mutableMapOf<String, ResourceRef>()
        for (i in 0 until minOf(openable.size, rows.length())) {
            val fav = openable[i]
            val row = rows.optJSONObject(i) ?: continue
            if (row.optInt("status") != 200) continue
            val obj = row.optJSONObject("item") ?: continue
            val isDir = obj.optBoolean("isDir", false)
            val type = obj.optString("type", "")
            val size = obj.optLong("size", 0L)
            val modified = obj.optString("modified", "")
            val res = obj.optJSONObject("resolution")
            val previewW = res?.optInt("width", 0) ?: 0
            val previewH = res?.optInt("height", 0) ?: 0
            map[fav.wirePath] = ResourceRef(
                path = fav.path,
                wirePath = fav.wirePath,
                name = fav.name,
                directory = isDir,
                type = type,
                size = size,
                modified = modified,
                previewWidth = previewW,
                previewHeight = previewH,
            )
        }
        enrichedFavorites = map
    }
    val files = when {
        state.search || canBrowse -> model.visibleFiles()
        state.route == TvRoute.FAVORITES -> remember(favorites.items, enrichedFavorites) {
            favorites.items.filter { it.openable }.map {
                enrichedFavorites[it.wirePath] ?: ResourceRef(it.path, it.wirePath, it.name, false, "", 0)
            }
        }
        state.route == TvRoute.RECENT -> remember(state.recentPlayback) {
            state.recentPlayback.distinctBy { it.resourceKey }.map { it.resource() }
        }
        state.route == TvRoute.RECENT_ACCESS -> remember(recent.items, state.hideHashFolders) {
            tvRecentAccessResources(recent.items).tvFolderVisibility(state.hideHashFolders)
        }
        else -> emptyList()
    }
    val loading = state.busy || (!state.search && state.route == TvRoute.FAVORITES && favorites.loading) ||
        (!state.search && state.route == TvRoute.RECENT_ACCESS && recent.loading)

    fun returnFocus(target: FocusRequester = bodyFocus) {
        scope.launch {
            withFrameNanos {}
            if (canRestore && !runCatching { target.requestFocus() }.getOrDefault(false)) ribbon.requestTop()
        }
    }

    fun refresh() {
        if (state.search) model.search(state.searchQuery, state.searchScope) else model.refresh()
    }

    fun retry() = model.retry()

    fun backFromPage(): Boolean {
        val returned = model.backDirectory()
        if (returned) restoreRequest++
        return returned
    }

    val selectRoute: (TvRoute) -> Unit = { route ->
        val alreadyThere = route == state.route && !state.search
        model.navigate(route)
        if (alreadyThere) returnFocus()
    }
    val closeSearch: () -> Unit = { searchOpen = false; returnFocus(searchFocus) }
    val closeLocation: () -> Unit = { locationOpen = false; returnFocus(locationFocus) }
    val closeDetails: () -> Unit = {
        details = null
        if (!restoringPreview) restoreRequest++
    }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    // A Dialog owns a different Android window. A frame alone does not imply that
    // focus has been handed back to the activity or that the preview is attached.
    LaunchedEffect(restoringPreview, panelOpen, windowFocused, active, interactive) {
        if (!restoringPreview || panelOpen || !windowFocused || !active || !interactive) return@LaunchedEffect
        withFrameNanos { }
        if (canRestore) {
            if (!runCatching { previewDetails.requestFocus() }.getOrDefault(false)) restoreRequest++
            restoringPreview = false
        }
    }
    val closeOptions: () -> Unit = { optionsOpen = false; returnFocus(optionsFocus) }

    LaunchedEffect(active, interactive, state.route, state.search, state.openingRoute, ribbon.enterRevision) {
        if (!interactive) {
            searchOpen = false
            details = null
            restoringPreview = false
            locationOpen = false
            optionsOpen = false
            sortOpen = false
        } else if (active && !panelOpen && state.openingRoute == null) {
            if (!inSettings && state.route == TvRoute.DOWNLOADS) {
                withFrameNanos {}
                if (canRestore && !bodyFocus.requestFocus()) ribbon.requestTop()
            } else if (!inSettings) {
                restoreRequest++
            }
        }
    }

    BackHandler(enabled = active && !panelOpen && !inspectorHasFocus) {
        if (!backFromPage()) onExit()
    }

    state.openingRoute?.let { target ->
        TvLoadingSkeleton(when (target) {
            TvRoute.IMAGES -> TvSkeleton.PHOTOS
            TvRoute.FAVORITES -> TvSkeleton.FAVORITES
            TvRoute.RECENT, TvRoute.RECENT_ACCESS -> TvSkeleton.HISTORY
            else -> TvSkeleton.FILES
        })
        return
    }
    if (panelOpen) ribbon.Hide()
    key(model.sessionEpoch) {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .then(if (atHome) Modifier.onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown) homeEngaged = true
                    false
                }.pointerInput(model.anchorKey()) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.any { it.pressed && !it.previousPressed }) homeEngaged = true
                        }
                    }
                } else Modifier)
                .then(if (interactive) Modifier else Modifier.clearAndSetSemantics {})
        ) {
            val horizontal = layout.horizontal
            val vertical = layout.vertical
            val compact = maxHeight - vertical * 2 < 430.dp
            val colors = MaterialTheme.colorScheme
            CompositionLocalProvider(LocalTvCompact provides compact) {
                Column(Modifier.fillMaxSize().then(if (fullPage) Modifier else Modifier
                    .padding(start = horizontal, end = horizontal, top = layout.contentTop, bottom = vertical))) {
                    if (!atHome && !fullPage) {
                        TvDirectoryHeader(state, hasParent, locationFocus, destinationFocus,
                            onBack = { backFromPage() }, onLocation = { locationOpen = true },
                            onDown = { restoreRequest++ },
                            onAncestor = model::browseAncestor) {
                            TvRibbonAction({ sortOpen = true }, Modifier.heightIn(min = 44.dp).focusRequester(sortFocus)) {
                                Icon(painterResource(Art.drawable.fileway_ic_sort), null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(order.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            }
                            TvToolbarAction("在文件中搜索", Art.drawable.fileway_ic_search, { searchOpen = true },
                                Modifier.size(41.dp).focusRequester(searchFocus))
                            TvToolbarAction(if (state.grid) "切换列表" else "切换网格",
                                if (state.grid) Art.drawable.fileway_ic_layout_list else Art.drawable.fileway_ic_layout_cover,
                                model::toggleLayout, Modifier.size(41.dp))
                            TvToolbarAction("浏览选项", Art.drawable.fileway_ic_more_vert, { optionsOpen = true },
                                Modifier.size(41.dp).focusRequester(optionsFocus))
                        }
                    }
                    val health = state.health
                    if (health != null && !fullPage) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(health.message, Modifier.weight(1f), color = colors.error,
                                style = MaterialTheme.typography.bodyMedium)
                            TvButton("重新连接", model::reconnect)
                            if (health.code == SessionHealthCode.EXPIRED || health.code == SessionHealthCode.ACCOUNT_CHANGED) {
                                TvButton("重新登录", model::disconnect)
                            }
                        }
                    }
                    val failure = state.error ?: favorites.error.takeIf { !state.search && state.route == TvRoute.FAVORITES }
                        ?: recent.error.takeIf { !state.search && state.route in setOf(TvRoute.HOME, TvRoute.RECENT_ACCESS) }
                    if (!fullPage && failure != null && (files.isNotEmpty() || state.route == TvRoute.HOME || state.route == TvRoute.SETTINGS)) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(failure, Modifier.weight(1f), color = colors.error,
                                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TvButton("重试", ::retry)
                        }
                    }
                    Box(
                        Modifier.weight(1f).fillMaxWidth().focusRequester(bodyFocus)
                            .focusRestorer(if (atHome) homeEntryFocus else FocusRequester.Default).focusGroup()
                    ) {
                        when {
                            atHome -> TvHome(
                                model, state, recent.items, homeEntryFocus, restoreRequest,
                                onDetails = { file, candidates -> details = file; detailCandidates = candidates },
                                selectRoute = selectRoute, userEngaged = homeEngaged,
                            )
                            inSettings -> TvSettingsScreen(model, onBack = { if (!backFromPage()) onExit() })
                            state.route == TvRoute.DOWNLOADS && !state.search -> TvDownloadsScreen(model, onMediaDownloads = onMediaDownloads)
                            photos -> TvPhotoScreen(model, state, files, recent, loading, failure, restoreRequest,
                                onRetry = { if (failure != null) retry() else refresh() },
                                onDetails = { file, candidates -> details = file; detailCandidates = candidates })
                            personal -> TvPersonalScreen(model, state, files, loading, failure, restoreRequest,
                                { if (failure != null) retry() else refresh() },
                                { file, candidates -> details = file; detailCandidates = candidates }, onMediaPersonal)
                            else -> key(model.anchorKey(), state.search, state.grid, state.gridColumns, order, state.hideHashFolders) {
                                TvFiles(model, state, files,
                                    busy = loading,
                                    enabled = ready,
                                    failure = failure,
                                    canRestore = { canRestore },
                                    restoreRequest = restoreRequest,
                                    onRetry = { if (failure != null) retry() else refresh() },
                                    onSearch = { searchOpen = true },
                                    onBack = { backFromPage() },
                                    onFiles = { selectRoute(TvRoute.FILES) },
                                    onDetails = { file, candidates -> details = file; detailCandidates = candidates },
                                    previewDetails = previewDetails,
                                    previewOwnsFocus = restoringPreview,
                                    rememberPreview = { restoringPreview = true },
                                    onInspectorFocusChange = { inspectorHasFocus = it },
                                    locationFocus = locationFocus)
                            }
                        }
                    }
                }
                if (active && !panelOpen) state.notice?.let { notice ->
                    TvBrowseNotice(notice, Modifier.align(Alignment.BottomEnd)
                        .padding(end = horizontal + 8.dp, start = horizontal + 8.dp, bottom = vertical + 8.dp)) { focused ->
                        model.dismissNotice(notice)
                        if (focused) {
                            if (!inSettings) restoreRequest++
                        }
                    }
                }
            }
        }

        if (active && searchOpen) {
            TvSearchPanel(
                if (state.search) state.searchQuery else "",
                if (globalSearch) SearchScope.GLOBAL else state.searchScope,
                globalSearch,
                closeSearch,
            ) { query, searchScope ->
                searchOpen = false
                model.search(query, searchScope)
            }
        }
        if (active && locationOpen) TvLocationPanel(
            if (state.search) state.searchBasePath else state.path,
            closeLocation,
        )
        if (active && sortOpen) TvPanel("排序方式", { sortOpen = false; returnFocus(sortFocus) }) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(TvDirectoryOrder.entries) { value ->
                    TvOptionRow(value.label, {
                        sortOpen = false
                        model.setDirectoryOrder(value)
                        restoreRequest++
                    }, selected = value == order)
                }
            }
        }
        if (active && optionsOpen) TvPanel("浏览选项", closeOptions) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item(key = "hideHashFolders") {
                    TvOptionRow("隐藏以 # 开头的文件夹", { model.setHideHashFolders(!state.hideHashFolders) },
                        selected = state.hideHashFolders, value = if (state.hideHashFolders) "开启" else "关闭")
                }
                if (!state.search) {
                    items(listOf(TvRoute.VIDEO, TvRoute.MUSIC, TvRoute.RECENT_ACCESS, TvRoute.DOWNLOADS),
                        key = { it.name }, contentType = { "destination" }) { route ->
                        TvOptionRow(route.title, { optionsOpen = false; selectRoute(route) },
                            showSelection = false)
                    }
                    if (onCatalog != null) item(key = "media", contentType = "destination") {
                        TvOptionRow("影视", { optionsOpen = false; onCatalog() }, showSelection = false)
                    }
                }
                item {
                    TvOptionRow("刷新", { optionsOpen = false; refresh(); returnFocus() },
                        icon = Art.drawable.fileway_ic_refresh, showSelection = false, enabled = !state.busy)
                }
            }
        }
        if (active) details?.let { file ->
            TvPanel("详情", closeDetails) {
                val favorite = model.favorites.favorite(file) != null
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val infoHeight = maxHeight * .52f
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            TvReadableInfo(Modifier.heightIn(max = infoHeight)) {
                                Text(file.name, style = MaterialTheme.typography.titleMedium)
                                Text(file.path, style = MaterialTheme.typography.bodyMedium, color = LocalTvSurfaces.current.secondaryText)
                                val metadata = listOfNotNull(
                                    if (file.directory) "文件夹" else file.size.takeIf { it > 0 }?.let(::tvSize),
                                    file.modified.takeIf { it.isNotBlank() }?.let(::tvDate),
                                ).joinToString(" · ")
                                if (metadata.isNotEmpty()) Text(metadata, style = MaterialTheme.typography.bodySmall,
                                    color = LocalTvSurfaces.current.secondaryText)
                            }
                        }
                        item {
                            TvOptionRow("打开", { details = null; restoringPreview = false; model.open(file, detailCandidates.ifEmpty { listOf(file) }) },
                                icon = if (file.directory) Art.drawable.fileway_ic_folder else Art.drawable.fileway_ic_play_arrow,
                                destination = true)
                        }
                        if (state.search && !file.directory) item {
                            TvOptionRow("定位到目录", {
                                details = null
                                restoringPreview = false
                                model.locateSearchResult(file)
                            }, icon = Art.drawable.fileway_ic_folder, destination = true)
                        }
                        favorites.error?.let { failure ->
                            item { Text(failure, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                        }
                        item {
                            TvOptionRow(if (favorite) "取消收藏" else "加入收藏", { model.toggleFavorite(file) },
                                icon = Art.drawable.fileway_ic_bookmark, selected = favorite, enabled = !favorites.changing)
                        }
                        if (file.directory) {
                            val markedAlbum = photoSources.markedAlbums.any { it.wirePath == file.wirePath || it.path == file.path }
                            val customRoot = photoSources.customRoots.any { it.wirePath == file.wirePath || it.path == file.path }
                            item {
                                TvOptionRow(
                                    if (markedAlbum) "取消相册标记" else "标记为相册",
                                    { model.toggleMarkedAlbum(file) },
                                    icon = Art.drawable.fileway_ic_image,
                                    selected = markedAlbum,
                                )
                            }
                            item {
                                TvOptionRow(
                                    if (customRoot) "移除相册源目录" else "设为相册源目录",
                                    { model.toggleCustomPhotoRoot(file) },
                                    icon = Art.drawable.fileway_ic_folder,
                                    selected = customRoot,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvBrowseNotice(message: String, modifier: Modifier, onDismiss: (Boolean) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(message) {
        delay(5_000)
        dismiss(focused)
    }
    val surfaces = LocalTvSurfaces.current
    Row(
        modifier.widthIn(max = 480.dp).background(surfaces.raised, TvShape)
            .border(1.dp, surfaces.outline, TvShape).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(message, Modifier.weight(1f, fill = false).padding(vertical = 10.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        TvToolbarAction("关闭提示", Art.drawable.fileway_ic_close, { dismiss(focused) },
            Modifier.onFocusChanged { focused = it.isFocused })
    }
}

@Composable
fun TvSectionTitle(title: String) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

private data class TvHomeTile(val file: ResourceRef, val playback: PlaybackSnapshot? = null)

private enum class TvHomeShelf(val title: String, val action: String? = null, val route: TvRoute? = null) {
    PLAYBACK("继续观看", "查看全部", TvRoute.RECENT),
    ACCESS("最近访问", "查看全部", TvRoute.RECENT_ACCESS),
    ROOTS("根目录", "查看全部", TvRoute.FILES),
}

@Composable
private fun TvHome(
    model: TvModel,
    state: TvState,
    recent: List<RecentAccessEntry>,
    entryFocus: FocusRequester,
    restoreRequest: Int,
    onDetails: (ResourceRef, List<ResourceRef>) -> Unit,
    selectRoute: (TvRoute) -> Unit,
    userEngaged: Boolean,
) {
    val playback = remember(state.recentPlayback) {
        state.recentPlayback.distinctBy { it.resourceKey }.take(12).map { TvHomeTile(it.resource(), it) }
    }
    val access = remember(recent, state.hideHashFolders) {
        tvRecentAccessResources(recent).tvFolderVisibility(state.hideHashFolders).take(12).map { TvHomeTile(it) }
    }
    val roots = remember(state.rootEntries, state.hideHashFolders) {
        state.rootEntries.tvFolderVisibility(state.hideHashFolders).take(12).map { TvHomeTile(it) }
    }
    val shelves = remember(playback, access, roots) {
        listOf(TvHomeShelf.PLAYBACK to playback, TvHomeShelf.ACCESS to access, TvHomeShelf.ROOTS to roots)
            .filter { it.second.isNotEmpty() }
    }
    val interactive = LocalTvInteractive.current && LocalTvRibbon.current.bodyActive
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val pageKey = model.anchorKey()
    val entryKey = remember(pageKey, interactive, restoreRequest) { model.anchor().key }
    var focusedTile by remember(pageKey) { mutableStateOf<Pair<TvHomeShelf, String>?>(null) }
    // Capture the actual focused resource before a late row is composed. Reusing
    // the original entry key would move the requester to a newly inserted row 0.
    val retainedTile = remember(pageKey, interactive, restoreRequest, shelves) {
        focusedTile?.takeIf { userEngaged && it.second == model.anchor().key }
    }
    val resourceKey = retainedTile?.second ?: entryKey
    val preferred = shelves.indexOfFirst { (shelf, tiles) ->
        shelf == retainedTile?.first && tiles.any { it.file.mediaKey == resourceKey }
    }
    val shelfIndex = if (preferred >= 0) preferred else
        shelves.indexOfFirst { (_, tiles) -> tiles.any { it.file.mediaKey == resourceKey } }.coerceAtLeast(0)
    val rowIndex = shelves.getOrNull(shelfIndex)?.second?.indexOfFirst { it.file.mediaKey == resourceKey }
        ?.coerceAtLeast(0) ?: 0
    val list = rememberLazyListState(initialFirstVisibleItemIndex = shelfIndex)
    var restorePending by remember(pageKey, interactive, restoreRequest) { mutableStateOf(interactive) }
    val targetTile = shelves.getOrNull(shelfIndex)?.let { (shelf, tiles) -> shelf to tiles[rowIndex].file.mediaKey }
    fun canUsePage() = interactive && model.media.state.value.file == null && model.anchorKey() == pageKey
    val compact = LocalTvCompact.current
    val latestEngagement by rememberUpdatedState(userEngaged)
    val firstShelf = shelves.firstOrNull()?.first
    var observedFirst by remember(pageKey) { mutableStateOf<TvHomeShelf?>(null) }
    LaunchedEffect(shelves) {
        if (retainedTile != null && retainedTile == targetTile && focusedTile == null && windowFocused && canUsePage()) {
            restorePending = true
        }
    }
    LaunchedEffect(firstShelf, windowFocused, interactive, userEngaged) {
        if (!windowFocused || !interactive) return@LaunchedEffect
        val changed = firstShelf != observedFirst
        observedFirst = firstShelf
        if (changed && firstShelf != null && !userEngaged && resourceKey.isEmpty() && canUsePage()) {
            // A first batch of local/remote history can insert a shelf above
            // roots. Move the untouched initial viewport, never a user's place.
            list.scrollToItem(0)
            repeat(3) {
                withFrameNanos { }
                if (latestEngagement || !canUsePage()) return@LaunchedEffect
                val requested = try { entryFocus.requestFocus() } catch (_: IllegalStateException) { false }
                if (requested) return@LaunchedEffect
            }
        }
    }
    LaunchedEffect(windowFocused, restorePending, shelfIndex) {
        if (windowFocused && restorePending && canUsePage() && list.layoutInfo.visibleItemsInfo.none { it.index == shelfIndex }) {
            list.scrollToItem(shelfIndex)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tileWidth = ((maxWidth - tileFocusInset * 2 - tileGap * 3) / 4).coerceAtLeast(112.dp)
        val artworkHeight = tileHeight(tileWidth, compact)
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 44.dp),
        ) {
            itemsIndexed(shelves, key = { _, (shelf, _) -> shelf.name }) { index, (shelf, tiles) ->
                val isRestoreShelf = index == shelfIndex
                val row = rememberLazyListState(initialFirstVisibleItemIndex = if (isRestoreShelf) rowIndex else 0)
                LaunchedEffect(windowFocused, restorePending, isRestoreShelf, rowIndex) {
                    if (windowFocused && restorePending && isRestoreShelf) {
                        val result = restoreBrowseFocus(entryFocus, { focusedTile == targetTile }, ::canUsePage) { row.scrollToItem(rowIndex) }
                        restorePending = result == BrowseFocusRestore.DEFERRED
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.padding(vertical = 4.dp)) {
                        TvShelfHeader(
                            shelf.title, shelf.action, shelf.route?.let { route -> { selectRoute(route) } },
                        )
                    }
                    LazyRow(
                        state = row,
                        horizontalArrangement = Arrangement.spacedBy(tileGap),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.focusRestorer().focusGroup(),
                    ) {
                        itemsIndexed(tiles, key = { _, tile -> tile.file.mediaKey }) { tileIndex, tile ->
                            val file = tile.file
                            val isEntry = isRestoreShelf && tileIndex == rowIndex
                            val entry = if (isEntry) Modifier.focusRequester(entryFocus) else Modifier
                            fun recordAnchor() {
                                model.rememberAnchor(file.mediaKey, row.firstVisibleItemIndex, row.firstVisibleItemScrollOffset)
                            }
                            TvFileCard(
                                model, file, {
                                    if (canUsePage()) {
                                        recordAnchor()
                                        when (shelf) {
                                            TvHomeShelf.PLAYBACK -> model.openPlayback(requireNotNull(tile.playback))
                                            TvHomeShelf.ROOTS -> model.open(file, state.rootEntries)
                                            TvHomeShelf.ACCESS -> model.open(file)
                                        }
                                    }
                                },
                                entry.width(tileWidth).semantics { contentDescription = file.name }.onFocusChanged {
                                    val tileKey = shelf to file.mediaKey
                                    if (it.isFocused) focusedTile = tileKey
                                    else if (focusedTile == tileKey) focusedTile = null
                                    if (it.isFocused && canUsePage() && (!restorePending || isEntry)) recordAnchor()
                                },
                                artworkHeight = artworkHeight,
                                sourceIdentity = tile.playback?.identity ?: file.modified,
                                playback = tile.playback,
                                onDetails = { if (canUsePage()) {
                                    recordAnchor()
                                    onDetails(file, if (shelf == TvHomeShelf.PLAYBACK) listOf(file) else tiles.map { it.file })
                                } },
                                detailHoldMillis = state.detailsHoldMillis,
                                focusedScale = minOf(1.035f, 1f + (tileFocusInset * 2 / tileWidth)),
                            )
                        }
                    }
                }
            }
            if (shelves.isEmpty()) item(key = "empty") {
                LaunchedEffect(windowFocused, restorePending) {
                    if (windowFocused && restorePending) {
                        withFrameNanos {}
                        if (canUsePage() && entryFocus.requestFocus()) restorePending = false
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvShelfHeader("文件库")
                    TvButton("浏览文件", { selectRoute(TvRoute.FILES) }, Modifier.focusRequester(entryFocus),
                        icon = Art.drawable.fileway_ic_folder)
                }
            }
        }
    }
}

@Composable
private fun TvShelfHeader(
    title: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = tileFocusInset).heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            title,
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge.copy(
                platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
            ),
        )
        if (action != null && onAction != null) {
            TvBrowseAction(
                onAction,
                Modifier.offset(y = 1.5.dp).semantics { contentDescription = "$title$action" },
                contentColor = LocalTvSurfaces.current.secondaryText,
            ) {
                Row(
                    Modifier.height(34.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        action,
                        style = MaterialTheme.typography.bodySmall.copy(
                            platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                        ),
                    )
                    Icon(painterResource(Art.drawable.fileway_ic_expand_more), null, Modifier.size(16.dp).rotate(-90f))
                }
            }
        }
    }
}

private fun PlaybackSnapshot.resource() = ResourceRef(path, wirePath, name, false, "", 0)

@Composable
private fun BoxScope.TvPlaybackIndicator(item: PlaybackSnapshot) {
    Text(
        if (item.durationMs > 0) "${tvTime(item.positionMs)} / ${tvTime(item.durationMs)}" else tvTime(item.positionMs),
        Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 10.dp)
            .clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = .65f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        style = tvTextStyle(14, 20, FontWeight.Medium).copy(fontFeatureSettings = "tnum"),
        color = Color.White, maxLines = 1,
    )
    if (item.durationMs > 0) {
        val fraction = (item.positionMs.toDouble() / item.durationMs).toFloat().coerceIn(0f, 1f)
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(fraction).height(3.dp)
            .background(MaterialTheme.colorScheme.primary))
    }
}

internal enum class BrowseFocusRestore { DEFERRED, FOCUSED, EXHAUSTED }

internal suspend fun restoreBrowseFocus(
    requester: FocusRequester,
    isTargetFocused: () -> Boolean,
    canRestore: () -> Boolean,
    scrollToTarget: suspend () -> Unit,
): BrowseFocusRestore {
    withFrameNanos {}
    if (!canRestore()) return BrowseFocusRestore.DEFERRED
    if (isTargetFocused()) return BrowseFocusRestore.FOCUSED
    if (!runCatching { requester.requestFocus() }.getOrDefault(false)) scrollToTarget()
    // Entering a group can redirect a successful request to its saved child.
    // The home shelf can also redirect at its nested row.
    repeat(2) {
        if (isTargetFocused()) return BrowseFocusRestore.FOCUSED
        withFrameNanos {}
        if (!canRestore()) return BrowseFocusRestore.DEFERRED
        runCatching { requester.requestFocus() }
    }
    if (isTargetFocused()) return BrowseFocusRestore.FOCUSED
    if (BuildConfig.DEBUG) {
        android.util.Log.d("FilewayTvFocus", "browser focus restore exhausted; retaining the saved anchor")
    }
    // The callers suppressed other cards' focus callbacks throughout the attempt.
    // Ending the attempt lets subsequent navigation update the saved anchor normally.
    return BrowseFocusRestore.EXHAUSTED
}

@Composable
private fun TvFiles(
    model: TvModel,
    state: TvState,
    files: List<ResourceRef>,
    busy: Boolean,
    enabled: Boolean,
    failure: String?,
    canRestore: () -> Boolean,
    restoreRequest: Int,
    onRetry: () -> Unit,
    onSearch: () -> Unit,
    onBack: () -> Unit,
    onFiles: () -> Unit,
    onDetails: (ResourceRef, List<ResourceRef>) -> Unit,
    previewDetails: FocusRequester,
    previewOwnsFocus: Boolean,
    rememberPreview: () -> Unit,
    onInspectorFocusChange: (Boolean) -> Unit,
    locationFocus: FocusRequester,
) {
    val interactive = LocalTvInteractive.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val pageKey = model.anchorKey()
    val requester = remember { FocusRequester() }
    val showBusy = delayedBusy(busy)
    val canAct = interactive && enabled && (files.isNotEmpty() || !busy)
    val canFocusContent = canAct && LocalTvRibbon.current.bodyActive
    // A second request can arrive while the first is waiting for layout. Key
    // the effect on the request too, even when both states are still true.
    val restoreTicket = remember(canFocusContent, restoreRequest, files.isEmpty()) { mutableStateOf(canFocusContent) }
    var restorePending by restoreTicket
    val mayRestore = canRestore()
    if (files.isEmpty()) {
        LaunchedEffect(windowFocused, restoreTicket, restorePending, mayRestore) {
            if (windowFocused && restorePending && mayRestore) {
                withFrameNanos {}
                if (canRestore() && requester.requestFocus()) restorePending = false
            }
        }
        if (showBusy) TvDirectorySkeleton(state.grid, state.gridColumns)
        if (!busy) TvBrowsePlaceholder(state, failure, requester, onRetry, onSearch, onBack, onFiles)
        return
    }

    val anchor = remember(interactive, enabled, restoreRequest) { model.anchor() }
    val restoredIndex = anchor.index.coerceIn(0, files.lastIndex)
    val target = remember(files, anchor) { files.indexOfFirst { it.mediaKey == anchor.key } }
        .takeIf { it >= 0 } ?: restoredIndex
    val targetKey = files[target].mediaKey
    // The directory cursor and first visible row are different identities.
    // During navigation the grid already knows the item index. Only search by
    // key again when the list is replaced or reordered.
    val selection = remember(anchor) { mutableStateOf(TvDirectorySelection(targetKey, target)) }
    val current = remember(files, selection, target) {
        derivedStateOf { selection.value.resolve(files, target) }
    }
    fun selected() = files[current.value]
    var focusedKey by remember { mutableStateOf<String?>(null) }
    val initialIndex = if (anchor.ascending != state.sortAscending || anchor.grid != state.grid) target else restoredIndex
    fun canUsePage() = canAct && model.media.state.value.file == null && model.anchorKey() == pageKey
    fun recordAnchor(file: ResourceRef, index: Int, offset: Int) {
        model.rememberAnchor(file.mediaKey, index, offset)
    }
    fun focusFile(file: ResourceRef, itemIndex: Int, focused: Boolean, index: Int, offset: Int) {
        val isTarget = itemIndex == current.value
        if (focused) focusedKey = file.mediaKey else if (file.mediaKey == focusedKey) focusedKey = null
        if (focused && canUsePage() && (!restorePending || isTarget)) {
            recordAnchor(file, index, offset)
            selection.value = TvDirectorySelection(file.mediaKey, itemIndex)
        }
    }
    fun openFile(file: ResourceRef, index: Int, offset: Int) {
        if (canUsePage()) {
            recordAnchor(file, index, offset)
            model.open(file, files)
        }
    }
    fun showDetails(file: ResourceRef, index: Int, offset: Int) {
        if (canUsePage()) {
            recordAnchor(file, index, offset)
            onDetails(file, files)
        }
    }
    val preview = remember { FocusRequester() }
    LaunchedEffect(files, selection) {
        val resolved = current.value
        val fresh = TvDirectorySelection(files[resolved].mediaKey, resolved)
        val removed = fresh.key != selection.value.key
        selection.value = fresh
        if (removed && canRestore() && canUsePage()) restorePending = true
    }
    val grid = rememberLazyGridState(initialIndex, anchor.offset)
    fun restoreItem() {
        if (!canRestore() || !canUsePage()) return
        // Left is a real directional move. Dispatch it before another repeat can
        // reach the preview, falling back to lazy placement for off-screen rows.
        if (grid.layoutInfo.visibleItemsInfo.any { it.index == current.value } &&
            runCatching { requester.requestFocus() }.getOrDefault(false)) {
            recordAnchor(selected(), grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
            restorePending = false
        } else restorePending = true
    }
    val favorites by model.favorites.state.collectAsStateWithLifecycle()
    val photoSources by model.photoSources.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val split = maxWidth >= 600.dp && maxHeight >= 206.dp && LocalTvDisplay.current.fileShowInspector
        val previewWidth = maxWidth * .34f
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(19.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().tvDirectoryPane().padding(horizontal = 7.dp, vertical = 4.dp)) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val columns = if (state.grid) gridColumnsAtWidth(maxWidth, state.gridColumns) else 1
                    val tileWidth = (maxWidth - tileFocusInset * 2 - 6.dp * (columns - 1)) / columns
                    val showDate = !state.grid && maxWidth >= 430.dp
                    val showSize = !state.grid && maxWidth >= 312.dp
                    LaunchedEffect(windowFocused, restoreTicket, restorePending, files, previewOwnsFocus, mayRestore) {
                        // The preview and the grid must never issue competing focus requests
                        // when the details dialog hands its window back to this activity.
                        if (previewOwnsFocus) {
                            restorePending = false
                            return@LaunchedEffect
                        }
                        if (windowFocused && restorePending && mayRestore) {
                            val requestIndex = current.value
                            val requestKey = files[requestIndex].mediaKey
                            if (grid.layoutInfo.visibleItemsInfo.none { it.index == requestIndex }) grid.scrollToItem(requestIndex)
                            val result = restoreBrowseFocus(requester, { focusedKey == requestKey }, { canUsePage() && canRestore() }) {
                                grid.scrollToItem(requestIndex)
                            }
                            restorePending = result == BrowseFocusRestore.DEFERRED
                        }
                    }
                    Column {
                        TvDirectoryLabels(files.size, showSize, showDate, split) {
                            showDetails(selected(), grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                        }
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns), state = grid,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(if (state.grid) 12.dp else 4.dp),
                            contentPadding = PaddingValues(horizontal = if (state.grid) 12.dp else 4.dp, vertical = 14.dp),
                            modifier = Modifier.fillMaxSize().focusGroup(),
                        ) {
                            gridIndexed(files, key = { _, file -> file.mediaKey }) { index, file ->
                                val picked by remember(index, current) { derivedStateOf { current.value == index } }
                                val focus = if (picked) Modifier.focusRequester(requester) else Modifier
                                val action = focus.fillMaxWidth().onFocusChanged {
                                    focusFile(file, index, it.isFocused, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                                }.tvRemoteKeys {
                                    when (it.nativeKeyEvent.keyCode) {
                                        KeyEvent.KEYCODE_DPAD_UP -> index < columns && locationFocus.requestFocus()
                                        KeyEvent.KEYCODE_DPAD_LEFT -> if (index % columns == 0 && (state.search || state.path != "/")) {
                                            onBack()
                                            true
                                        } else false
                                        KeyEvent.KEYCODE_DPAD_RIGHT -> split && (index % columns == columns - 1 || index == files.lastIndex) &&
                                            preview.requestFocus()
                                        else -> false
                                    }
                                }
                                val open = { openFile(file, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset) }
                                val details: () -> Unit = {
                                    if (split) {
                                        recordAnchor(file, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                                        selection.value = TvDirectorySelection(file.mediaKey, index)
                                        runCatching { preview.requestFocus() }
                                    } else {
                                        showDetails(file, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                                    }
                                }
                                if (state.grid) {
                                    TvFileCard(model, file, open, action, (tileWidth * .625f).coerceAtMost(164.dp), enabled,
                                        onDetails = details, detailHoldMillis = state.detailsHoldMillis,
                                        directoryCard = true, selected = picked, showPath = state.search,
                                        focusedScale = minOf(1.035f, 1f + (tileFocusInset * 2 / tileWidth)))
                                } else {
                                    TvDirectoryRow(model, file, action, enabled, picked, state.search,
                                        showSize, showDate, state.detailsHoldMillis, open, details)
                                }
                            }
                        }
                    }
                }
            }
            if (split) TvDirectoryPreviewSlot(files, current) { item ->
                val isFav = model.favorites.favorite(item) != null
                val isAlbum = photoSources.markedAlbums.any { it.wirePath == item.wirePath || it.path == item.path }
                TvDirectoryPreview(
                    model = model,
                    file = item,
                    modifier = Modifier.width(previewWidth),
                    preview = preview,
                    enabled = enabled,
                    details = previewDetails,
                    favorite = isFav,
                    favoriteEnabled = !favorites.changing,
                    markedAlbum = isAlbum,
                    onOpen = { openFile(item, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset) },
                    onToggleFavorite = { model.toggleFavorite(item) },
                    onToggleMarkedAlbum = { model.toggleMarkedAlbum(item) },
                    onDetails = { rememberPreview(); showDetails(item, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset) },
                    onLeft = ::restoreItem,
                    onFocusStateChange = onInspectorFocusChange,
                )
            }
        }
        if (showBusy) {
            TvLoadingLabel(
                if (state.search) "正在搜索" else "正在刷新",
                Modifier.align(Alignment.BottomEnd).clip(TvShape).background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                inline = true,
            )
        }
    }
}

@Composable
private fun gridColumnsAtWidth(width: Dp, preferred: Int): Int {
    val fontSize = MaterialTheme.typography.bodyMedium.fontSize
    val minimum = with(LocalDensity.current) { fontSize.toDp() * 4 + 16.dp }.coerceAtLeast(84.dp)
    return ((width + tileGap) / (minimum + tileGap)).toInt().coerceIn(1, preferred)
}

@Composable
private fun TvBrowsePlaceholder(
    state: TvState,
    failure: String?,
    requester: FocusRequester,
    onRetry: () -> Unit,
    onSearch: () -> Unit,
    onBack: () -> Unit,
    onFiles: () -> Unit,
) {
    val search = state.search
    val title = when {
        failure != null -> if (search) "搜索未完成" else "无法读取内容"
        search -> "没有匹配的文件"
        state.route == TvRoute.FAVORITES -> "暂无收藏"
        state.route == TvRoute.RECENT -> "暂无播放记录"
        state.route == TvRoute.RECENT_ACCESS -> "暂无最近访问"
        state.route == TvRoute.VIDEO -> "没有视频"
        state.route == TvRoute.MUSIC -> "没有音乐"
        state.route == TvRoute.IMAGES -> "没有图片"
        else -> "文件夹为空"
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!search && failure == null && state.route in browseRoutes) {
            Icon(painterResource(Art.drawable.fileway_ic_folder), null, Modifier.size(30.dp),
                tint = LocalTvSurfaces.current.secondaryText)
        }
        TvSectionTitle(title)
        if (failure != null) Text(failure, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val canBack = search || state.path != "/" && state.route in browseRoutes
            when {
                failure != null -> TvButton("重试", onRetry, Modifier.focusRequester(requester), icon = Art.drawable.fileway_ic_refresh)
                search -> TvButton("修改搜索", onSearch, Modifier.focusRequester(requester), icon = Art.drawable.fileway_ic_search)
                canBack -> TvButton("上一级", onBack, Modifier.focusRequester(requester), icon = Art.drawable.fileway_ic_arrow_back)
                state.route == TvRoute.FAVORITES || state.route == TvRoute.RECENT || state.route == TvRoute.RECENT_ACCESS ->
                    TvButton("浏览文件", onFiles, Modifier.focusRequester(requester), icon = Art.drawable.fileway_ic_folder)
                else -> TvButton("刷新", onRetry, Modifier.focusRequester(requester), icon = Art.drawable.fileway_ic_refresh)
            }
            if (canBack && (failure != null || search)) {
                TvButton(if (search) "返回目录" else "上一级", onBack, icon = Art.drawable.fileway_ic_arrow_back)
            }
        }
    }
}

private fun tileHeight(width: Dp, compact: Boolean) =
    (width * .5625f).coerceIn(48.dp, if (compact) 124.dp else 148.dp)

@Composable
private fun TvFileCard(
    model: TvModel,
    file: ResourceRef,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artworkHeight: Dp,
    enabled: Boolean = true,
    sourceIdentity: String = file.modified,
    playback: PlaybackSnapshot? = null,
    onDetails: (() -> Unit)? = null,
    detailHoldMillis: Int = 1000,
    focusedScale: Float = 1.035f,
    directoryCard: Boolean = false,
    selected: Boolean = false,
    showPath: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val dark = LocalTvRibbonDark.current
    val colors = MaterialTheme.colorScheme
    val display = LocalTvDisplay.current
    val focusColor = if (dark) Color(display.focusAccent.focusColorHex) else colors.primary
    val accentColor = if (dark) Color(display.focusAccent.accentColorHex) else colors.primary
    val centered = display.fileGridTitleCenter
    val dateLabel = remember(file.modified) { file.modified.takeIf { it.isNotBlank() }?.let { tvDate(it).take(10) } }
    val palette = LocalTvPalette.current
    val cardBg = when {
        !dark -> if (focused) palette.selected else Color.White
        focused -> palette.selected.copy(alpha = 0.94f)
        selected -> palette.surface.copy(alpha = 0.90f)
        else -> palette.surface.copy(alpha = 0.68f)
    }
    val cardBorder = when {
        focused -> focusColor
        selected -> accentColor.copy(alpha = .42f)
        !dark -> Color(0xFF38515D).copy(alpha = .14f)
        else -> Color.White.copy(alpha = .10f)
    }
    val thumbShape = RoundedCornerShape(9.dp)
    TvBrowseAction(
        onClick, modifier.onFocusChanged { focused = it.isFocused }, enabled,
        showFocusFill = false, focusedScale = focusedScale, onHold = onDetails, longPressMillis = detailHoldMillis,
        containerColor = Color.Transparent,
    ) {
        Column(
            Modifier.fillMaxWidth()
                .drawBehind {
                    if (focused && dark) {
                        val outset = 2.5.dp.toPx()
                        drawRoundRect(
                            color = focusColor.copy(alpha = 0.28f),
                            topLeft = Offset(-outset, -outset),
                            size = Size(size.width + outset * 2, size.height + outset * 2),
                            cornerRadius = CornerRadius(14.5.dp.toPx()),
                        )
                    }
                }
                .clip(TvShape)
                .background(cardBg)
                .border(
                    width = if (focused) 2.dp else .75.dp,
                    color = cardBorder,
                    shape = TvShape,
                ),
        ) {
            Box(
                Modifier.fillMaxWidth()
                    .padding(start = 6.dp, end = 6.dp, top = 6.dp)
                    .height(artworkHeight)
                    .clip(thumbShape),
            ) {
                TvThumbnail(
                    model, file, Modifier.fillMaxSize(), sourceIdentity,
                    shape = thumbShape, contentScale = ContentScale.Crop,
                    showExtensionBadge = playback == null,
                )
                if (playback != null) TvPlaybackIndicator(playback)
            }
            if (!directoryCard && file.directory) {
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.06f)))
            }
            val isFolderHomeCard = !directoryCard && file.directory
            val alignCenter = (directoryCard || file.directory) && centered
            Column(
                Modifier.fillMaxWidth().padding(
                    horizontal = if (isFolderHomeCard) 12.dp else 9.dp,
                    vertical = if (isFolderHomeCard) 11.dp else 8.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(3.dp),
                horizontalAlignment = if (alignCenter) Alignment.CenterHorizontally else Alignment.Start,
            ) {
                val displayTitle = remember(file.name, directoryCard, file.directory) {
                    if (directoryCard || file.directory) file.name
                    else file.name.replace(".", ".\u200B").replace("_", "_\u200B")
                }
                Text(
                    displayTitle,
                    Modifier.fillMaxWidth(),
                    minLines = if (directoryCard || file.directory) 1 else 2,
                    maxLines = if (directoryCard || file.directory) 1 else 2,
                    textAlign = if (alignCenter) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start,
                    overflow = if (directoryCard || file.directory) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis,
                    style = (if (directoryCard || file.directory) tvTextStyle(if (isFolderHomeCard) 14f else 13f, if (isFolderHomeCard) 20f else 18f, FontWeight.Medium) else MaterialTheme.typography.bodyMedium)
                        .copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Simple),
                    color = if (focused || directoryCard || file.directory) colors.onSurface else LocalTvSurfaces.current.secondaryText,
                )
                if (directoryCard) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            when {
                                showPath -> file.path.substringBeforeLast('/').ifBlank { "/" }
                                file.directory -> "文件夹"
                                else -> tvSize(file.size)
                            },
                            Modifier.weight(1f, fill = false),
                            maxLines = 1,
                            style = tvTextStyle(11.5f, 15f),
                            color = if (focused) colors.onSurface.copy(alpha = .78f) else LocalTvSurfaces.current.secondaryText,
                            overflow = TextOverflow.StartEllipsis,
                        )
                        if (dateLabel != null && !showPath) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                dateLabel,
                                maxLines = 1,
                                style = tvTextStyle(11.5f, 15f),
                                color = if (focused) colors.onSurface.copy(alpha = .70f) else LocalTvSurfaces.current.secondaryText.copy(alpha = .8f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TvBrowseAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = Color.Transparent,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    showFocusFill: Boolean = true,
    focusedScale: Float = 1f,
    onHold: (() -> Unit)? = null,
    longPressMillis: Int = 1000,
    directoryRow: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactive = LocalTvInteractive.current && enabled
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalTvSurfaces.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focusBorder = if (showFocusFill) Border(BorderStroke(2.dp, colors.primary), shape = TvShape) else Border.None
    val motion = LocalTvMotion.current
    val scope = rememberCoroutineScope()
    val confirmGuard = LocalTvConfirmKeyGuard.current
    val view = LocalView.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val click by rememberUpdatedState(onClick)
    val hold by rememberUpdatedState(onHold)
    var heldKey by remember { mutableIntStateOf(-1) }
    var heldDownTime by remember { mutableLongStateOf(0L) }
    var heldDevice by remember { mutableIntStateOf(0) }
    var holdJob by remember { mutableStateOf<Job?>(null) }
    var heldPress by remember { mutableStateOf<PressInteraction.Press?>(null) }
    fun cancelHold(released: Boolean = false, retainUntilUp: Boolean = false) {
        if (heldKey >= 0) {
            val press = TvConfirmPress(heldKey, heldDownTime, heldDevice)
            if (retainUntilUp) confirmGuard?.suppress(press) else confirmGuard?.finish(press)
        }
        holdJob?.cancel(); holdJob = null; heldKey = -1
        heldPress?.let { press ->
            scope.launch { interaction.emit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press)) }
        }
        heldPress = null
    }
    DisposableEffect(confirmGuard) { onDispose { cancelHold(retainUntilUp = true) } }
    LaunchedEffect(interactive, windowFocused) {
        if (!interactive || !windowFocused) cancelHold(retainUntilUp = true)
    }
    val detailKeys = if (onHold == null) Modifier else Modifier
        .onFocusChanged { if (!it.hasFocus) cancelHold(retainUntilUp = true) }
        .onPreviewKeyEvent { event ->
            val native = event.nativeKeyEvent
            val key = native.keyCode
            if (!interactive) false
            else if (key == KeyEvent.KEYCODE_INFO || key == KeyEvent.KEYCODE_MENU) {
                if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                    cancelHold(retainUntilUp = true)
                    hold?.invoke()
                }
                event.type == KeyEventType.KeyDown || event.type == KeyEventType.KeyUp
            } else if (key in setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                when (event.type) {
                    KeyEventType.KeyDown -> {
                        if (native.repeatCount == 0 &&
                            (heldKey != key || heldDownTime != native.downTime || heldDevice != native.deviceId)) {
                            cancelHold(retainUntilUp = true)
                            heldKey = key; heldDownTime = native.downTime; heldDevice = native.deviceId
                            confirmGuard?.begin(TvConfirmPress(key, native.downTime, native.deviceId))
                            val press = PressInteraction.Press(Offset.Zero)
                            heldPress = press
                            scope.launch { interaction.emit(press) }
                            val downTime = native.downTime
                            val device = native.deviceId
                            holdJob = scope.launch {
                                delay(longPressMillis.toLong())
                                if (heldKey == key && heldDownTime == downTime && heldDevice == device) {
                                    val action = hold.takeIf { interactive && view.hasWindowFocus() }
                                    holdJob = null
                                    cancelHold(retainUntilUp = true)
                                    action?.invoke()
                                }
                            }
                        }
                        true
                    }
                    KeyEventType.KeyUp -> {
                        if (heldKey != key || heldDownTime != native.downTime || heldDevice != native.deviceId) false else {
                            val activate = !native.isCanceled
                            cancelHold(released = !native.isCanceled)
                            if (activate) click()
                            true
                        }
                    }
                    else -> false
                }
            } else false
        }
    val action = modifier.then(detailKeys).tvTouch(onClick, interactive, interaction, onHold)
            .hoverable(interaction, enabled = interactive)
            .focusProperties { canFocus = interactive }
            .then(if (onHold != null) Modifier.semantics { onLongClick(label = "查看详情") {
                if (!interactive) false else { hold?.invoke(); true }
            } } else Modifier)
    if (directoryRow && onHold != null) {
        // List rows never overlap. Avoid TV Surface's focus z-index animation
        // while retaining pointer, D-pad hold, TalkBack and pressed feedback.
        val pressed by interaction.collectIsPressedAsState()
        val scale = animateFloatAsState(if (pressed && !motion.reduced) .985f else 1f,
            tween(motion.duration(80)), label = "directory-row-press")
        Box(action.semantics(mergeDescendants = true) {
            if (!interactive) disabled()
            semanticClick {
                if (interactive) click()
                interactive
            }
        }.focusable(interactive, interaction)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value; alpha = if (interactive) 1f else .56f }
            .then(if (hovered) Modifier.background(surfaces.raised, TvShape) else Modifier),
            content = content)
        return
    }
    Surface(
        onClick = onClick, enabled = interactive, interactionSource = interaction,
        modifier = action,
        shape = ClickableSurfaceDefaults.shape(TvShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = minOf(focusedScale, motion.focusScale),
            pressedScale = if (motion.reduced) 1f else .98f),
        border = ClickableSurfaceDefaults.border(focusedBorder = focusBorder),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (hovered) surfaces.raised else containerColor, contentColor = contentColor,
            focusedContainerColor = if (showFocusFill) surfaces.raised else containerColor,
            focusedContentColor = colors.onSurface,
            pressedContainerColor = colors.primary.copy(alpha = .18f),
            pressedContentColor = colors.onSurface,
            disabledContainerColor = containerColor,
            disabledContentColor = surfaces.secondaryText,
        ),
        content = content,
    )
}

@Composable
internal fun TvVideoFallbackArtwork(
    modifier: Modifier = Modifier,
    badge: String? = null,
    compact: Boolean = false,
) {
    BoxWithConstraints(
        modifier
            .background(
                androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(Color(0xFF1D3036), Color(0xFF132227), Color(0xFF0E191D)),
                ),
            ),
    ) {
        val tiny = maxWidth < 96.dp || maxHeight < 52.dp
        val circleSize = when {
            tiny -> 22.dp
            compact -> 26.dp
            else -> 36.dp
        }
        val iconSize = when {
            tiny -> 11.dp
            compact -> 14.dp
            else -> 18.dp
        }
        Box(
            Modifier.align(Alignment.Center)
                .size(circleSize)
                .background(Color.White.copy(alpha = .09f), androidx.compose.foundation.shape.CircleShape)
                .border(.75.dp, Color.White.copy(alpha = .16f), androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(Art.drawable.fileway_ic_play_filled),
                contentDescription = null,
                modifier = Modifier.size(iconSize).offset(x = tvPlayOpticalOffset(iconSize)),
                tint = Color.White.copy(alpha = .62f),
            )
        }
        if (!tiny && !badge.isNullOrBlank()) {
            Text(
                badge,
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(horizontal = if (compact) 5.dp else 7.dp, vertical = if (compact) 3.dp else 5.dp),
                style = tvTextStyle(if (compact) 9.5f else 10.5f, if (compact) 12f else 14f, FontWeight.Medium),
                color = Color.White.copy(alpha = .48f),
                maxLines = 1,
            )
        }
    }
}

@Composable
fun TvThumbnail(
    model: TvModel, file: ResourceRef, modifier: Modifier = Modifier, sourceIdentity: String = file.modified,
    shape: Shape = TvShape, large: Boolean = false, contentScale: ContentScale = ContentScale.Fit,
    showExtensionBadge: Boolean = true,
    preserveAspectRatio: Boolean = false,
    onIntrinsicAspectRatio: ((Float) -> Unit)? = null,
) {
    val owner = model.context
    val kind = file.mediaKind()
    val context = LocalContext.current
    key(owner?.owner, file.mediaKey, sourceIdentity, large) {
        var useBigImage by remember { mutableStateOf(large && kind == MediaKind.IMAGE) }
        var failed by remember { mutableStateOf(false) }
        var ready by remember { mutableStateOf(false) }
        var lease by remember { mutableStateOf<PreviewLease?>(null) }
        LaunchedEffect(useBigImage) {
            if (owner == null || file.directory || kind == null) return@LaunchedEffect
            var acquired: PreviewLease? = null
            try {
                // The big-preview endpoint accepts photos only. Video uses the contained cover.
                acquired = if (useBigImage) owner.api.image(file.path, file.wirePath, ImageQuality.MEDIUM)
                    else owner.api.preview(file.path, file.wirePath, true)
                ensureActive()
                lease = acquired
                awaitCancellation()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (useBigImage) useBigImage = false else failed = true
            } finally {
                if (lease === acquired) lease = null
                acquired?.release()
            }
        }
        Box(modifier.clip(shape).background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
            val resource = lease
            if (!ready) {
                if (!file.directory && kind == MediaKind.VIDEO) {
                    val ext = if (showExtensionBadge) file.name.substringAfterLast('.', "").uppercase().takeIf { it.length in 2..4 } else null
                    TvVideoFallbackArtwork(Modifier.fillMaxSize(), badge = ext, compact = !large)
                } else if (file.directory) {
                    val dark = LocalTvRibbonDark.current
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                if (dark) listOf(Color(0xFF21323A), Color(0xFF142229))
                                else listOf(Color(0xFFE8F0F2), Color(0xFFDCE7EA))
                            )
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(Art.drawable.fileway_ic_folder),
                            null,
                            Modifier.size(if (large) 92.dp else 74.dp),
                            tint = if (dark) Color(0xFF8AB5BF) else Color(0xFF3E6F7D),
                        )
                    }
                } else {
                    val icon = when (kind) {
                        MediaKind.AUDIO -> Art.drawable.fileway_ic_audio
                        MediaKind.IMAGE -> Art.drawable.fileway_ic_image
                        else -> Art.drawable.fileway_ic_file
                    }
                    Icon(painterResource(icon), null, Modifier.size(if (large) 56.dp else 42.dp),
                        tint = LocalTvSurfaces.current.secondaryText)
                }
            }
            if (resource != null && !failed) {
                val request = remember(resource, context, preserveAspectRatio) {
                    ImageRequest.Builder(context).data(resource.url)
                        .memoryCacheKey("${owner?.owner}/${file.mediaKey}/$sourceIdentity/$large/$useBigImage/$preserveAspectRatio")
                        .apply {
                            if (preserveAspectRatio) {
                                size(CoilSize.ORIGINAL).scale(Scale.FIT)
                            } else {
                                size(if (large) 1024 else 512, if (large) 640 else if (kind == MediaKind.AUDIO) 512 else 288)
                            }
                        }
                        .build()
                }
                AsyncImage(model = request, imageLoader = model.imageLoader, contentDescription = null,
                    contentScale = contentScale, modifier = Modifier.fillMaxSize(),
                    onSuccess = { state ->
                        if (lease === resource) {
                            ready = true
                            val img = state.result.image
                            if (img.width > 0 && img.height > 0) {
                                onIntrinsicAspectRatio?.invoke(img.width.toFloat() / img.height.toFloat())
                            }
                        }
                    },
                    onError = {
                        if (lease === resource) {
                            ready = false
                            if (useBigImage) useBigImage = false else failed = true
                        }
                    })
            }
        }
    }
}

@Composable
private fun TvLocationPanel(path: String, onClose: () -> Unit) {
    TvPanel("当前位置", onClose) {
        TvReadableInfo {
            Text(path.substringAfterLast('/').ifBlank { "根目录" }, style = MaterialTheme.typography.titleMedium)
            Text(path, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
internal fun TvReadableInfo(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 96.dp.roundToPx() }
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().tvRemoteKeys { event ->
            val delta = when (event.nativeKeyEvent.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> -step
                KeyEvent.KEYCODE_DPAD_DOWN -> step
                else -> 0
            }
            val next = (scroll.value + delta).coerceIn(0, scroll.maxValue)
            if (next == scroll.value) false else {
                scope.launch { scroll.scrollTo(next) }
                true
            }
        }.onFocusChanged { focused = it.isFocused }
            .border(2.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, TvShape)
            .focusable().verticalScroll(scroll).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun TvSearchPanel(
    initialQuery: String,
    initialScope: SearchScope,
    globalOnly: Boolean,
    onClose: () -> Unit,
    onSearch: (String, SearchScope) -> Unit,
) {
    var query by remember { mutableStateOf(initialQuery) }
    var scope by remember { mutableStateOf(initialScope) }
    fun submit() {
        val keyword = query.trim()
        if (keyword.isNotEmpty()) onSearch(keyword, scope)
    }

    TvPanel("搜索", onClose) {
        val focusManager = LocalFocusManager.current
        val view = LocalView.current
        val submitFocus = remember { FocusRequester() }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom) {
                    val field = Modifier.weight(1f).tvRemoteKeys { event ->
                        val direction = when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_DOWN -> FocusDirection.Down
                            KeyEvent.KEYCODE_DPAD_RIGHT -> FocusDirection.Right
                            else -> return@tvRemoteKeys false
                        }
                        val editing = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true
                        !editing && focusManager.moveFocus(direction)
                    }
                    TvField("文件名或关键词", query, { query = it }, field,
                        options = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }))
                    TvButton("开始搜索", ::submit, Modifier.focusRequester(submitFocus).heightIn(min = 50.dp),
                        enabled = query.isNotBlank())
                }
            }
            if (!globalOnly) {
                item { Text("搜索范围", style = MaterialTheme.typography.bodySmall, color = LocalTvSurfaces.current.secondaryText) }
                itemsIndexed(SearchScope.entries, key = { _, value -> value.name }) { index, value ->
                    val modifier = if (index == 0 && query.isNotBlank()) Modifier.focusProperties { up = submitFocus } else Modifier
                    TvOptionRow(value.label, { scope = value }, modifier, selected = scope == value)
                }
            }
        }
    }
}
