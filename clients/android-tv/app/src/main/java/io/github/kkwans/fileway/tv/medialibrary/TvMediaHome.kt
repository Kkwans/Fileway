package io.github.kkwans.fileway.tv.medialibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.*
import io.github.kkwans.nasfilebrowser.data.MediaCatalogRowId
import kotlinx.coroutines.delay

/** Stateless navigation/playback boundary. Keep scrollState in the owning route for return restoration. */
@Composable
fun TvMediaHome(
    state: TvMediaHomeState,
    imageLoader: ImageLoader,
    onItem: (String) -> Unit,
    onContinue: (String) -> Unit,
    modifier: Modifier = Modifier,
    onPlay: ((String) -> Unit)? = null,
    onContinueOptions: ((String) -> Unit)? = null,
    onRetryContinue: (() -> Unit)? = null,
    onMoreContinue: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onRetryShelf: ((String) -> Unit)? = null,
    onMoreShelf: ((String) -> Unit)? = null,
    onRetryRow: ((MediaCatalogRowId) -> Unit)? = null,
    onMoreRow: ((MediaCatalogRowId) -> Unit)? = null,
    onCategory: ((String) -> Unit)? = null,
    onManageLibrary: (() -> Unit)? = null,
    autoRotate: Boolean = true,
    interactionPaused: Boolean = false,
    scrollState: LazyListState = rememberLazyListState(),
    libraryOnly: Boolean = false,
    onFavorite: ((String, Boolean) -> Unit)? = null,
    onFiles: (() -> Unit)? = null,
    totalCount: Int? = null,
    sortOptions: List<TvMediaCategory> = emptyList(),
    selectedSort: String? = null,
    onSort: ((String) -> Unit)? = null,
    filtersActive: Boolean = false,
    onFilters: (() -> Unit)? = null,
    libraryColumns: Int = 0,
    onLibraryColumns: ((Int) -> Unit)? = null,
    onUGreen: (() -> Unit)? = null,
    navigation: @Composable () -> Unit = {},
    rightActions: (@Composable RowScope.() -> Unit)? = null,
) {
    val catalog = state.shelves.firstOrNull { it.id == "catalog" }
    val bands = if (libraryOnly) emptyList() else remember(state) { cinemaBands(state) }
    val empty = if (libraryOnly) catalog?.items.isNullOrEmpty() else bands.isEmpty()
    val busy = if (libraryOnly) catalog?.loading == true else
        state.continueLoading || state.rows.any { it.loading } || state.shelves.any { it.loading }
    val cold = empty && (state.loading || busy) && state.error == null
    val skeleton = if (libraryOnly) TvSkeleton.LIBRARY else TvSkeleton.HOME
    key(state.scopeKey, libraryOnly) {
        Box(modifier.fillMaxSize().background(LocalMediaColors.current.canvas)) {
            if (cold && (!libraryOnly || state.categories.isEmpty() || state.loading)) TvLoadingSkeleton(skeleton)
            else if (libraryOnly) CinemaLibrary(state, catalog, imageLoader, onItem, onCategory, scrollState,
                totalCount, sortOptions, selectedSort, onSort, filtersActive, onFilters, libraryColumns,
                onLibraryColumns, onUGreen, onMoreShelf, onRetryShelf, navigation, rightActions) { retryShelf ->
                val category = state.categories.firstOrNull { it.id == state.selectedCategory && it.id != "all" }
                val description = if (category != null && state.error == null) state.copy(
                    emptyTitle = "这个分类还没有内容。", emptyMessage = "当前分类为“${category.label}”，可切换分类或调整筛选条件。"
                ) else state
                CinemaEmpty(description, state.error ?: catalog?.error,
                    if (catalog == null || state.error != null) onRetry else retryShelf ?: onRetry,
                    onManageLibrary, onFiles)
            } else if (empty) {
                val row = state.rows.firstOrNull { it.error != null }
                val shelf = state.shelves.firstOrNull { it.error != null }
                CinemaEmpty(state, state.error ?: state.continueError ?: row?.error ?: shelf?.error, onRetry ?: when {
                    state.continueError != null -> onRetryContinue
                    row != null -> onRetryRow?.let { { it(row.rowId) } }
                    shelf != null -> onRetryShelf?.let { { it(shelf.id) } }
                    else -> null
                }, onManageLibrary, onFiles)
            } else {
                val failedRow = state.rows.firstOrNull { it.items.isEmpty() && it.error != null }
                val failedResume = state.continueError.takeIf { state.continuing.isEmpty() }
                val failedShelf = state.shelves.firstOrNull { it.id != "catalog" && it.items.isEmpty() && it.error != null }
                val recover = when {
                    failedResume != null -> onRetryContinue
                    failedRow != null -> onRetryRow?.let { action -> { action(failedRow.rowId) } }
                    failedShelf != null -> onRetryShelf?.let { action -> { action(failedShelf.id) } }
                    else -> onRetry
                }
                CinemaHome(bands, imageLoader, onItem, onContinue, onPlay, onContinueOptions, onFavorite,
                    autoRotate, interactionPaused, failedResume ?: failedRow?.error ?: failedShelf?.error ?: state.error, recover,
                    more = { band ->
                        when {
                            band.continuing -> onMoreContinue?.invoke()
                            band.row != null -> onMoreRow?.invoke(band.row)
                            else -> onMoreShelf?.invoke(band.id)
                        }
                    }, retry = { band ->
                        when {
                            band.continuing -> onRetryContinue?.invoke()
                            band.row != null -> onRetryRow?.invoke(band.row)
                            else -> onRetryShelf?.invoke(band.id)
                        }
                    })
            }
        }
    }
}

@Composable
private fun CinemaEmpty(state: TvMediaHomeState, failure: String?, retry: (() -> Unit)?,
    manage: (() -> Unit)?, files: (() -> Unit)?) {
    val layout = LocalTvLayout.current
    val upTarget = LocalTvRibbon.current.up
    val colors = LocalMediaColors.current
    Box(
        Modifier.fillMaxSize().padding(horizontal = layout.horizontal, vertical = layout.vertical),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 460.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surface.copy(alpha = 0.78f))
                .border(.75.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(16.dp))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painterResource(if (failure != null) Art.drawable.fileway_ic_refresh else Art.drawable.fileway_ic_movie),
                null,
                Modifier.size(38.dp),
                tint = if (failure != null) colors.accent else colors.secondary,
            )
            Text(
                if (failure == null) state.emptyTitle else "暂时无法加载",
                style = MediaType.pageTitle,
                color = colors.text,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Text(
                failure ?: state.error ?: state.emptyMessage,
                style = MediaType.body,
                color = colors.secondary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Row(
                Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (retry != null) MediaAction(if (failure != null) "重试" else "刷新", retry,
                    Modifier.tvMediaReturnFocus("retry", "navigation").focusProperties { up = upTarget },
                    icon = Art.drawable.fileway_ic_refresh, primary = failure != null)
                if (manage != null) MediaAction("管理片库", manage)
                if (files != null) MediaAction("浏览文件", files, Modifier.tvMediaReturnFocus("files", "navigation")
                    .focusProperties { up = upTarget }, primary = failure == null || retry == null)
            }
        }
    }
}

internal data class CinemaBand(
    val shelf: TvMediaShelf,
    val row: MediaCatalogRowId? = null,
    val resume: List<TvMediaContinueItem> = emptyList(),
    val paused: Boolean = false,
    val pageVersion: Int = 0,
) {
    val id get() = shelf.id
    val continuing get() = resume.isNotEmpty()
    val origin get() = if (continuing) "continue" else "band:$id"
    fun keyAt(index: Int) = resume.getOrNull(index)?.id ?: shelf.items[index].id
    fun find(id: String?) = if (continuing) resume.indexOfFirst { it.id == id } else shelf.items.indexOfFirst { it.id == id }
}

internal fun cinemaBands(state: TvMediaHomeState): List<CinemaBand> = buildList {
    val seen = mutableSetOf<String>()
    fun addUnique(band: CinemaBand) {
        if (seen.add(band.id)) add(band)
    }
    val recent = state.rows.firstOrNull { it.rowId == MediaCatalogRowId.RECENTLY_ADDED && it.items.isNotEmpty() }
    if (recent != null) addUnique(CinemaBand(TvMediaShelf("recent", "新入库", recent.items, recent.loading,
        recent.error, recent.hasMore), recent.rowId))
    else if (state.featured.isNotEmpty()) addUnique(CinemaBand(TvMediaShelf("recent", "新入库", state.featured)))
    if (state.continuing.isNotEmpty()) addUnique(CinemaBand(TvMediaShelf("continue", "继续观看",
        state.continuing.map { it.item }, state.continueLoading, state.continueError, state.continueHasMore),
        resume = state.continuing))
    state.shelves.filter { it.items.isNotEmpty() && it.id != "catalog" }.forEach { addUnique(CinemaBand(it)) }
    state.rows.firstOrNull { it.rowId == MediaCatalogRowId.FAVORITES && it.items.isNotEmpty() }?.let {
        addUnique(CinemaBand(TvMediaShelf("favorites", "我的收藏", it.items, it.loading, it.error, it.hasMore), it.rowId,
            paused = it.paused, pageVersion = it.pageVersion))
    }
    state.rows.firstOrNull { it.items.isNotEmpty() && it.rowId == MediaCatalogRowId.RECENTLY_UPDATED_SERIES }
        ?.let { row -> tvMediaHomeRowShelf(row)?.let { addUnique(CinemaBand(it, row.rowId)) } }
}

internal fun cinemaWindow(first: Int, index: Int, size: Int, columns: Int): Int =
    first.coerceIn(index - columns + 1, index).coerceIn(0, (size - columns).coerceAtLeast(0))

private data class HomePress(val press: TvConfirmPress, val target: TvMediaFocusTarget, val primary: Boolean)

@Composable
private fun CinemaHome(
    bands: List<CinemaBand>, imageLoader: ImageLoader, onItem: (String) -> Unit, onContinue: (String) -> Unit,
    onPlay: ((String) -> Unit)?, onOptions: ((String) -> Unit)?, onFavorite: ((String, Boolean) -> Unit)?,
    autoRotate: Boolean, paused: Boolean, failure: String?, onRetry: (() -> Unit)?,
    more: (CinemaBand) -> Unit, retry: (CinemaBand) -> Unit,
) {
    val binding = LocalTvMediaFocusBinding.current
    val ribbon = LocalTvRibbon.current
    val layout = LocalTvLayout.current
    val colors = LocalMediaColors.current
    val enabled = LocalTvInteractive.current && !paused
    val requested = binding?.targetId
    val source = binding?.targetOrigin
    var section by rememberSaveable { mutableStateOf<String?>(null) }
    val savedIds = rememberSaveable { hashMapOf<String, String>() }
    val positions = rememberSaveable { hashMapOf<String, Int>() }
    val windows = rememberSaveable { hashMapOf<String, Int>() }
    val input = remember { CinemaInput() }
    val bridge = remember { FocusRequester() }
    val mountedCards = remember { mutableMapOf<TvMediaFocusTarget, FocusRequester>() }
    var focused by remember { mutableStateOf<TvMediaFocusTarget?>(null) }
    var actionsPending by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf<HomePress?>(null) }
    val guard = LocalTvConfirmKeyGuard.current
    val pending = input.pending
    val moving = bands.firstOrNull { it.origin == pending?.origin }
    val restoring = bands.firstOrNull { it.origin == source }
        ?: bands.firstOrNull { source in listOf("poster", "hero") && it.find(requested) >= 0 }
    val band = moving ?: restoring ?: bands.firstOrNull { it.id == section } ?: bands.first()
    val shelf = band.shelf
    val row = bands.indexOf(band)
    var selection by rememberSaveable(band.id) { mutableStateOf(savedIds[band.id]) }
    val desired = if (moving != null) pending?.id else if (restoring != null) requested else selection
    val index = band.find(desired).takeIf { it >= 0 }
        ?: (positions[band.id] ?: 0).coerceIn(shelf.items.indices)
    val id = band.keyAt(index)
    val card = shelf.items[index]
    val resume = band.resume.getOrNull(index)
    val count = shelf.items.size
    val textScale = LocalDensity.current.fontScale
    val homeColsPref = LocalTvDisplay.current.homeColumns
    val geometry = remember(layout, textScale, homeColsPref) { cinemaHomeLayout(layout, textScale, homeColsPref) }
    val columns = geometry.columns
    val cardWidth = geometry.posterWidth
    val first = cinemaWindow(windows[band.id] ?: 0, index, count, columns)
    val hasTabs = bands.size > 1
    var focusZone by remember { mutableStateOf(CinemaHomeZone.CARD) }
    var pendingZone by remember { mutableStateOf<CinemaHomeZone?>(null) }
    val firstAction = remember { FocusRequester() }
    val tabRequesters = remember(bands.map { it.id }) { bands.associate { it.id to FocusRequester() } }
    val current = TvMediaFocusTarget(id, band.origin)
    val favoriteTail = remember { FocusRequester() }
    val showTail = band.row == MediaCatalogRowId.FAVORITES && !shelf.loading &&
        (shelf.error != null || band.paused && shelf.hasMore)
    val active = enabled && ribbon.bodyActive
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var pointerAt by remember { mutableLongStateOf(0L) }
    var lastKeyAt by remember { mutableLongStateOf(0L) }
    val rotateSeconds = LocalTvDisplay.current.homeRotateSeconds.coerceIn(5, 30)
    val rotate = autoRotate && !LocalTvMotion.current.reduced && enabled &&
        windowFocused && lifecycle == Lifecycle.State.RESUMED && (count > 1 || bands.size > 1) &&
        focusZone != CinemaHomeZone.ACTIONS
    fun cancelHold() {
        held?.let { guard?.suppress(it.press) }
        held = null
    }
    fun focusTab(destination: CinemaBand) {
        cancelHold()
        input.cancel()
        actionsPending = false
        pendingZone = CinemaHomeZone.TABS
        focusZone = CinemaHomeZone.TABS
        section = destination.id
        if (tabRequesters[destination.id]?.requestFocus() == true) {
            pendingZone = null
        }
    }
    fun move(destination: CinemaBand, next: Int, actions: Boolean = false) {
        if (next !in destination.shelf.items.indices) return
        val nextId = destination.keyAt(next)
        cancelHold()
        val target = TvMediaFocusTarget(nextId, destination.origin)
        actionsPending = actions
        pendingZone = if (actions) CinemaHomeZone.ACTIONS else CinemaHomeZone.CARD
        focusZone = if (actions) CinemaHomeZone.ACTIONS else CinemaHomeZone.CARD
        input.move(target)
        section = destination.id
        savedIds[destination.id] = nextId
        positions[destination.id] = next
        if (destination.id == band.id) selection = nextId
        val acquired = if (actions) target == current && firstAction.requestFocus()
            else mountedCards[target]?.requestFocus() == true
        if (acquired) {
            input.settle(target)
            pendingZone = null
        } else if (target != current) bridge.requestFocus()
    }
    fun targetBand(): CinemaBand = bands.firstOrNull { it.origin == input.pending?.origin } ?: band
    fun horizontal(step: Int) {
        val from = targetBand()
        val currentIdx = input.index(focused ?: TvMediaFocusTarget(selection ?: id, band.origin), from::find)
        if (showTail && from.id == band.id && currentIdx == count - 1 && step > 0 && input.pending == null) {
            favoriteTail.requestFocus()
        } else if (currentIdx >= 0) {
            val size = from.shelf.items.size
            val next = if (size > 0) (currentIdx + step + size) % size else 0
            move(from, next)
        }
    }
    fun vertical(up: Boolean) {
        val from = targetBand()
        val currentZone = pendingZone ?: focusZone
        val at = from.find((input.pending ?: focused ?: current).id).coerceIn(from.shelf.items.indices)
        when (cinemaHomeVertical(up, currentZone, hasTabs)) {
            CinemaHomeMove.ACTIONS -> move(from, at, actions = true)
            CinemaHomeMove.TABS -> focusTab(from)
            CinemaHomeMove.CARD -> move(from, at)
            CinemaHomeMove.RIBBON -> {
                input.cancel()
                pendingZone = null
                val ratio = if (currentZone == CinemaHomeZone.TABS && bands.isNotEmpty()) {
                    ((row + 0.5f) / bands.size) * 0.65f
                } else {
                    ((at - first + 0.5f) / columns.coerceAtLeast(1)).coerceIn(0f, 1f)
                }
                ribbon.requestTopAt(ratio)
            }
            CinemaHomeMove.STAY -> Unit
        }
    }
    fun track() { binding?.onOpen?.invoke(id, band.origin) }
    val invalid = desired != null && band.find(desired) < 0 || section != null && bands.none { it.id == section }
    SideEffect {
        windows[band.id] = first
        positions[band.id] = index
        savedIds[band.id] = id
    }
    LaunchedEffect(band.id, id, pending, actionsPending, pendingZone, requested, active, windowFocused) {
        if (input.pending != pending) return@LaunchedEffect
        section = band.id
        selection = id
        if (active && windowFocused && (pending != null || invalid || requested != null)) {
            fun acquire() = when {
                pendingZone == CinemaHomeZone.TABS -> tabRequesters[band.id]?.requestFocus() == true
                pending == current && actionsPending -> firstAction.requestFocus()
                else -> mountedCards[current]?.requestFocus() == true
            }
            var acquired = acquire()
            if (!acquired) {
                withFrameNanos { }
                if (input.pending != pending) return@LaunchedEffect
                acquired = acquire()
            }
            if (acquired) {
                pendingZone = null
                if (requested != null) binding?.onRestored?.invoke()
                track()
            }
        }
        if (pending != null) input.settle(pending)
    }
    LaunchedEffect(rotate, band.id, id, count, bands.size, rotateSeconds, pointerAt, lastKeyAt) {
        if (rotate) {
            delay(rotateSeconds * 1000L)
            val targetBand: CinemaBand
            val nextIndex: Int
            if (index + 1 < count) {
                targetBand = band
                nextIndex = index + 1
            } else if (bands.size > 1) {
                targetBand = bands[(row + 1) % bands.size]
                nextIndex = 0
            } else {
                targetBand = band
                nextIndex = 0
            }
            if (targetBand.shelf.items.isNotEmpty()) {
                val nextId = targetBand.keyAt(nextIndex)
                if (ribbon.bodyActive && focusZone == CinemaHomeZone.CARD) {
                    move(targetBand, nextIndex)
                } else {
                    section = targetBand.id
                    selection = nextId
                    savedIds[targetBand.id] = nextId
                    positions[targetBand.id] = nextIndex
                    binding?.onOpen?.invoke(nextId, targetBand.origin)
                }
            }
        }
    }
    if (band.row == MediaCatalogRowId.FAVORITES) {
        MediaPageDemand(band.id, band.pageVersion, shelf.loading, shelf.error, band.paused,
            if (shelf.hasMore && enabled) ({ more(band) }) else null) { first + columns >= count }
    } else LaunchedEffect(band.id, count, first, columns, shelf.hasMore, shelf.loading, shelf.error) {
        if (first + columns >= count && shelf.hasMore && !shelf.loading && shelf.error == null) more(band)
    }
    BackHandler(active && (focusZone != CinemaHomeZone.CARD || pendingZone != null)) {
        cancelHold()
        move(targetBand(), targetBand().find((input.pending ?: focused ?: current).id).coerceIn(targetBand().shelf.items.indices))
    }
    val authorized = remember(bands) {
        buildSet<TvMediaArtwork> { bands.forEach { it.shelf.items.mapNotNullTo(this) { work -> work.backdrop } } }
    }
    val preview = cinemaPreview(card, shelf.items, 72).takeIf { card.backdrop != null } ?: card
    val latestMove by rememberUpdatedState<(Int) -> Unit> { horizontal(it) }
    fun activate(target: TvMediaFocusTarget, details: Boolean = false, primary: Boolean = false) {
        if (!enabled) return
        val group = bands.firstOrNull { it.origin == target.origin } ?: return
        val at = group.find(target.id)
        val work = group.shelf.items.getOrNull(at) ?: return
        val entry = group.resume.getOrNull(at)
        binding?.onOpen?.invoke(target.id, group.origin)
        when {
            !details && entry != null && work.canPlay && !entry.removing -> onContinue(entry.id)
            primary && entry == null && work.canPlay && onPlay != null -> onPlay(work.id)
            else -> onItem(work.id)
        }
    }
    fun hold(target: TvMediaFocusTarget) {
        if (!enabled) return
        val sourceBand = bands.firstOrNull { it.origin == target.origin } ?: return
        val at = sourceBand.find(target.id)
        if (at < 0) return
        val watch = sourceBand.resume.getOrNull(at)
        if (watch != null && !watch.removing && onOptions != null) {
            binding?.onOpen?.invoke(target.id, target.origin)
            onOptions(watch.id)
        } else move(sourceBand, at, actions = true)
    }
    val latestHold by rememberUpdatedState<(TvMediaFocusTarget) -> Unit> { hold(it) }
    DisposableEffect(guard) { onDispose { cancelHold() } }
    LaunchedEffect(held, active, windowFocused) {
        val down = held ?: return@LaunchedEffect
        if (!active || !windowFocused) { cancelHold(); return@LaunchedEffect }
        if (down.primary) return@LaunchedEffect
        delay(ribbon.longPressMillis().toLong())
        if (held == down) {
            cancelHold()
            if ((input.pending ?: focused) == down.target) {
                input.cancel()
                latestHold(down.target)
            }
        }
    }
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        if (!active) return@onPreviewKeyEvent false
        val native = event.nativeKeyEvent
        val down = event.type == KeyEventType.KeyDown
        if (down) lastKeyAt = native.eventTime
        val target = input.pending ?: focused
        val currentZone = pendingZone ?: focusZone
        val actions = currentZone == CinemaHomeZone.ACTIONS
        when (event.key) {
            Key.DirectionUp, Key.DirectionDown -> {
                if (down && native.repeatCount == 0) {
                    cancelHold()
                    vertical(up = event.key == Key.DirectionUp)
                }
                true
            }
            Key.DirectionLeft, Key.DirectionRight -> {
                if (actions) return@onPreviewKeyEvent false
                if (down) {
                    cancelHold()
                    val step = if (event.key == Key.DirectionLeft) -1 else 1
                    if (currentZone == CinemaHomeZone.TABS) {
                        val nextRow = (row + step + bands.size) % bands.size
                        focusTab(bands[nextRow])
                    } else {
                        horizontal(step)
                    }
                }
                true
            }
            else -> when (native.keyCode) {
                android.view.KeyEvent.KEYCODE_INFO, android.view.KeyEvent.KEYCODE_I, android.view.KeyEvent.KEYCODE_MENU -> {
                    if (down && native.repeatCount == 0) {
                        cancelHold()
                        if (native.keyCode == android.view.KeyEvent.KEYCODE_MENU) hold(target ?: current)
                        else activate(target ?: current, details = true)
                    }
                    true
                }
                android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
                android.view.KeyEvent.KEYCODE_NUMPAD_ENTER, android.view.KeyEvent.KEYCODE_BUTTON_A -> {
                    val press = TvConfirmPress(native.keyCode, native.downTime, native.deviceId)
                    val start = held
                    when {
                        !down && start?.press == press -> {
                            held = null
                            guard?.finish(press)
                            val confirmed = input.release(target ?: current)
                            if (!native.isCanceled && confirmed == start.target) activate(start.target, primary = start.primary)
                            true
                        }
                        target == null || actions && input.pending == null -> false
                        else -> {
                            if (down && native.repeatCount == 0) {
                                cancelHold()
                                guard?.begin(press)
                                held = HomePress(press, target, actions)
                                input.press(target)
                            }
                            true
                        }
                    }
                }
                else -> false
            }
        }
    }.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        var last = 0L
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press) {
                    cancelHold()
                    input.cancel()
                }
                if (event.type == PointerEventType.Press || event.type == PointerEventType.Move ||
                    event.type == PointerEventType.Scroll) {
                    val time = event.changes.first().uptimeMillis
                    if (time - pointerAt > 250L) pointerAt = time
                }
                if (event.type != PointerEventType.Scroll) continue
                val change = event.changes.first()
                if (change.uptimeMillis - last < 270) continue
                last = change.uptimeMillis
                val delta = change.scrollDelta
                if (kotlin.math.abs(delta.x) >= kotlin.math.abs(delta.y)) latestMove(if (delta.x > 0) 1 else -1)
                change.consume()
            }
        }
    }.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        var drag = androidx.compose.ui.geometry.Offset.Zero
        detectDragGestures(onDragStart = { drag = androidx.compose.ui.geometry.Offset.Zero },
            onDragEnd = {
                if (drag.getDistance() > 28.dp.toPx() && kotlin.math.abs(drag.x) > kotlin.math.abs(drag.y)) {
                    latestMove(if (drag.x < 0) 1 else -1)
                }
            }) { _, amount -> drag += amount }
    }) {
        CinemaFocusBridge(input, bridge)
        CinemaBackdrop(preview, imageLoader, false, authorized)
        Column(Modifier.fillMaxSize().padding(horizontal = layout.horizontal, vertical = layout.vertical)
            .padding(top = CinemaHomeLayout.navigation), verticalArrangement = Arrangement.Bottom) {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Bottom) {
                CinemaSummary(card, library = false, compact = !geometry.showPlot, loader = imageLoader,
                    titleHeight = geometry.titleHeight, showMetadata = geometry.showMetadata)
                Spacer(Modifier.height(geometry.actionGap))
                FlowRow(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .onFocusChanged { if (it.hasFocus) { focusZone = CinemaHomeZone.ACTIONS; pendingZone = null; actionsPending = true } }
                    .focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    val canPlay = card.canPlay && resume?.removing != true && (resume != null || onPlay != null)
                    val top = Modifier.focusProperties { up = FocusRequester.Cancel; down = FocusRequester.Cancel }
                    val start = Modifier.focusRequester(firstAction).then(top)
                    key(band.origin, id) {
                        if (canPlay) MediaAction(resume?.episodeLabel?.takeIf { it.length <= 12 }?.let { "续播$it" }
                            ?: if (resume != null) "继续播放" else "播放", {
                            track()
                            if (resume != null) onContinue(id) else onPlay?.invoke(card.id)
                        }, start, icon = Art.drawable.fileway_ic_play_filled, primary = true)
                        MediaAction("作品详情", { track(); onItem(card.id) }, if (canPlay) top else start,
                            icon = Art.drawable.fileway_ic_info, primary = !canPlay)
                        if (card.canFavorite && onFavorite != null) TvRibbonAction(
                            { track(); onFavorite(card.id, !card.favorite) }, top, selected = card.favorite,
                            iconLabel = if (card.favorite) "取消收藏" else "加入收藏") {
                            Icon(painterResource(if (card.favorite) Art.drawable.fileway_ic_check else Art.drawable.fileway_ic_add),
                                null, Modifier.size(21.dp))
                        }
                        if (resume != null && onOptions != null) TvRibbonAction(
                            { track(); onOptions(id) }, top, enabled = !resume.removing, iconLabel = "更多续播操作") {
                            Icon(painterResource(Art.drawable.fileway_ic_more_vert), null, Modifier.size(21.dp))
                        }
                    }
                    if (showTail) CinemaChip(if (shelf.error != null) "重试" else "继续加载", {
                        move(band, index)
                        if (shelf.error != null) retry(band) else more(band)
                    }, top.focusRequester(favoriteTail))
                    else if (shelf.error != null) CinemaChip("重试", { retry(band) }, top)
                    else if (failure != null && onRetry != null) CinemaChip("刷新", onRetry, top)
                }
            }
            Spacer(Modifier.height(geometry.shelfGap))
            Row(Modifier.fillMaxWidth().height(34.dp * textScale), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val error = shelf.error ?: failure
                if (bands.size > 1) {
                    Row(
                        Modifier.height(34.dp * textScale)
                            .clip(CircleShape)
                            .background(androidx.compose.ui.graphics.Color(0x660B1518))
                            .border(.75.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = .12f), CircleShape)
                            .padding(3.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        bands.forEach { targetBand ->
                            val isCurrent = targetBand.id == band.id
                            var tabFocused by remember { mutableStateOf(false) }
                            Box(
                                Modifier.fillMaxHeight()
                                    .focusRequester(tabRequesters.getValue(targetBand.id))
                                    .onFocusChanged { st ->
                                        tabFocused = st.isFocused
                                        if (st.isFocused) {
                                            focusZone = CinemaHomeZone.TABS
                                            pendingZone = null
                                            actionsPending = false
                                            section = targetBand.id
                                        }
                                    }
                                    .clip(CircleShape)
                                    .background(when {
                                        tabFocused -> colors.focus
                                        isCurrent -> colors.accent.copy(alpha = .20f)
                                        else -> androidx.compose.ui.graphics.Color.Transparent
                                    })
                                    .then(when {
                                        tabFocused -> Modifier.border(1.5.dp, colors.focus, CircleShape)
                                        isCurrent -> Modifier.border(.75.dp, colors.accent.copy(alpha = .55f), CircleShape)
                                        else -> Modifier
                                    })
                                    .clickable(enabled = enabled) {
                                        if (isCurrent) {
                                            move(targetBand, targetBand.restoreIndex(savedIds[targetBand.id], positions[targetBand.id], 0))
                                        } else {
                                            focusTab(targetBand)
                                        }
                                    }
                                    .padding(horizontal = 14.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    targetBand.shelf.title,
                                    style = tvTextStyle(if (isCurrent || tabFocused) 13.5f else 13f, 17f,
                                        if (isCurrent || tabFocused) FontWeight.Medium else FontWeight.Normal),
                                    color = when {
                                        tabFocused -> colors.onAccent
                                        isCurrent -> colors.accent
                                        else -> colors.secondary.copy(alpha = .78f)
                                    },
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    if (error != null) {
                        Text(error, Modifier.weight(1f), style = MediaType.secondary, color = colors.secondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else if (band.row == MediaCatalogRowId.FAVORITES && delayedBusy(shelf.loading)) {
                        TvLoadingLabel("正在加载收藏", Modifier.weight(1f), inline = true)
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                } else {
                    Text(shelf.title, style = MediaType.sectionTitle, color = colors.text)
                    Spacer(Modifier.width(12.dp))
                    if (error != null) {
                        Text(error, Modifier.weight(1f), style = MediaType.secondary, color = colors.secondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else if (band.row == MediaCatalogRowId.FAVORITES && delayedBusy(shelf.loading)) {
                        TvLoadingLabel("正在加载收藏", Modifier.weight(1f), inline = true)
                    } else Spacer(Modifier.weight(1f))
                }
                if (count > 1 || shelf.hasMore) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text((index + 1).toString().padStart(2, '0'),
                            style = tvTextStyle(13.5f, 17f, FontWeight.Medium).copy(fontFeatureSettings = "tnum"),
                            color = colors.text)
                        if (!shelf.hasMore) {
                            Text("/", style = tvTextStyle(12.5f, 16f), color = colors.secondary.copy(alpha = .65f))
                            Text(count.toString().padStart(2, '0'),
                                style = tvTextStyle(12.5f, 16f).copy(fontFeatureSettings = "tnum"),
                                color = colors.secondary.copy(alpha = .75f))
                        }
                    }
                }
            }
            Spacer(Modifier.height(CinemaHomeLayout.headingGap))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CinemaHomeLayout.posterGap)) {
                val visibleCount = minOf(columns, count - first).coerceAtLeast(0)
                for (i in first until first + visibleCount) key(band.origin, band.keyAt(i)) {
                    val entry = band.resume.getOrNull(i)
                    val work = shelf.items[i]
                    val target = TvMediaFocusTarget(band.keyAt(i), band.origin)
                    val requester = remember { FocusRequester() }
                    DisposableEffect(target, requester) {
                        mountedCards[target] = requester
                        onDispose { if (mountedCards[target] === requester) mountedCards.remove(target) }
                    }
                    Box(Modifier.weight(1f)) {
                    CinemaTile(work, imageLoader, cardWidth, entry, library = false, picked = i == index, home = true,
                        onHold = { hold(target) },
                        modifier = Modifier.fillMaxWidth().focusRequester(requester)
                            .onFocusChanged {
                                if (it.isFocused && (input.pending == null || input.pending == target)) {
                                    focusZone = CinemaHomeZone.CARD
                                    pendingZone = null
                                    actionsPending = false
                                    focused = target
                                    section = band.id
                                    selection = target.id
                                    binding?.onOpen?.invoke(target.id, target.origin)
                                } else if (!it.isFocused && focused == target) focused = null
                            }) {
                        input.cancel()
                        activate(target)
                    }
                    }
                }
                if (visibleCount < columns) {
                    repeat(columns - visibleCount) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
