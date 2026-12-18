package io.github.kkwans.fileway.tv.medialibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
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
    navigation: @Composable () -> Unit = {},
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
                totalCount, sortOptions, selectedSort, onSort, onMoreShelf, onRetryShelf, navigation) {
                val category = state.categories.firstOrNull { it.id == state.selectedCategory && it.id != "all" }
                val description = if (category != null && state.error == null) state.copy(
                    emptyTitle = "这个分类还没有内容。", emptyMessage = "当前分类为“${category.label}”，可切换分类或调整筛选条件。"
                ) else state
                CinemaEmpty(description, state.error ?: catalog?.error,
                    if (catalog == null || state.error != null) onRetry else onRetryShelf?.let { { it("catalog") } } ?: onRetry,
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
                            band.wide -> onMoreContinue?.invoke()
                            band.row != null -> onMoreRow?.invoke(band.row)
                            else -> onMoreShelf?.invoke(band.id)
                        }
                    }, retry = { band ->
                        when {
                            band.wide -> onRetryContinue?.invoke()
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
    Column(Modifier.fillMaxSize().padding(horizontal = layout.horizontal)
        .padding(bottom = layout.vertical).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
        Text(if (failure == null) state.emptyTitle else "暂时无法加载", style = MediaType.pageTitle, color = colors.text)
        Text(failure ?: state.error ?: state.emptyMessage, style = MediaType.body, color = colors.secondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (retry != null) MediaAction(if (failure != null) "重试" else "刷新", retry,
                Modifier.tvMediaReturnFocus("retry", "navigation").focusProperties { up = upTarget },
                icon = Art.drawable.fileway_ic_refresh, primary = failure != null)
            if (manage != null) MediaAction("管理片库", manage)
            if (files != null) MediaAction("浏览文件", files, Modifier.tvMediaReturnFocus("files", "navigation")
                .focusProperties { up = upTarget }, primary = failure == null || retry == null)
        }
    }
}

internal data class CinemaBand(
    val shelf: TvMediaShelf,
    val row: MediaCatalogRowId? = null,
    val resume: List<TvMediaContinueItem> = emptyList(),
) {
    val id get() = shelf.id
    val wide get() = resume.isNotEmpty()
    val origin get() = if (wide) "continue" else "band:$id"
    fun keyAt(index: Int) = resume.getOrNull(index)?.id ?: shelf.items[index].id
    fun find(id: String?) = if (wide) resume.indexOfFirst { it.id == id } else shelf.items.indexOfFirst { it.id == id }
}

internal fun cinemaBands(state: TvMediaHomeState): List<CinemaBand> = buildList {
    if (state.continuing.isNotEmpty()) add(CinemaBand(TvMediaShelf("continue", "继续观看",
        state.continuing.map { it.item }, state.continueLoading, state.continueError, state.continueHasMore),
        resume = state.continuing))
    val recent = state.rows.firstOrNull { it.rowId == MediaCatalogRowId.RECENTLY_ADDED && it.items.isNotEmpty() }
    if (recent != null) add(CinemaBand(TvMediaShelf("recent", "新入库", recent.items, recent.loading,
        recent.error, recent.hasMore), recent.rowId))
    else if (state.featured.isNotEmpty()) add(CinemaBand(TvMediaShelf("featured", "新入库", state.featured)))
    state.shelves.filter { it.items.isNotEmpty() && it.id != "catalog" }.forEach { add(CinemaBand(it)) }
    state.rows.firstOrNull { it.rowId == MediaCatalogRowId.FAVORITES && it.items.isNotEmpty() }?.let {
        add(CinemaBand(TvMediaShelf("favorites", "我的收藏", it.items, it.loading, it.error, it.hasMore), it.rowId))
    }
    state.rows.firstOrNull { it.items.isNotEmpty() && it.rowId == MediaCatalogRowId.RECENTLY_UPDATED_SERIES }
        ?.let { row -> tvMediaHomeRowShelf(row)?.let { add(CinemaBand(it, row.rowId)) } }
}

internal fun cinemaWindow(first: Int, index: Int, size: Int, columns: Int): Int =
    first.coerceIn(index - columns + 1, index).coerceIn(0, (size - columns).coerceAtLeast(0))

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
    var focused by remember { mutableStateOf<TvMediaFocusTarget?>(null) }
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
    val width = layout.contentWidth
    val columns = if (band.wide) 4 else 7
    val cardWidth = (width - 15.dp * (columns - 1)) / columns
    val first = cinemaWindow(windows[band.id] ?: 0, index, count, columns)
    var actionsFocused by remember { mutableStateOf(false) }
    val firstAction = remember { FocusRequester() }
    val currentCard = remember { FocusRequester() }
    val active = enabled && ribbon.bodyActive
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var pointerAt by remember { mutableLongStateOf(0L) }
    val rotate = autoRotate && !ribbon.bodyActive && !LocalTvMotion.current.reduced && enabled &&
        windowFocused && lifecycle == Lifecycle.State.RESUMED && count > 1
    fun move(destination: CinemaBand, next: Int) {
        if (next !in destination.shelf.items.indices) return
        val nextId = destination.keyAt(next)
        input.move(TvMediaFocusTarget(nextId, destination.origin))
        section = destination.id
        savedIds[destination.id] = nextId
        positions[destination.id] = next
        if (destination.id == band.id) selection = nextId
        if (destination.id != band.id || next !in first until first + columns) bridge.requestFocus()
    }
    fun targetBand(): CinemaBand = bands.firstOrNull { it.origin == input.pending?.origin } ?: band
    fun horizontal(step: Int) {
        val from = targetBand()
        val current = input.index(focused ?: TvMediaFocusTarget(selection ?: id, band.origin), from::find)
        if (current >= 0) move(from, current + step)
    }
    fun shift(step: Int) {
        val next = bands.getOrNull(bands.indexOf(targetBand()) + step)
        when {
            next != null -> move(next, next.find(savedIds[next.id]).takeIf { it >= 0 }
                ?: (positions[next.id] ?: 0).coerceIn(next.shelf.items.indices))
            step > 0 -> { input.cancel(); ribbon.showLibrary() }
            else -> { input.cancel(); firstAction.requestFocus() }
        }
    }
    fun track() { binding?.onOpen?.invoke(id, band.origin) }
    val invalid = desired != null && band.find(desired) < 0 || section != null && bands.none { it.id == section }
    SideEffect {
        windows[band.id] = first
        positions[band.id] = index
        savedIds[band.id] = id
    }
    LaunchedEffect(band.id, id, pending, requested, active, windowFocused) {
        if (input.pending != pending) return@LaunchedEffect
        section = band.id
        selection = id
        if (active && windowFocused && (pending != null || invalid || requested != null)) {
            withFrameNanos { }
            if (input.pending != pending) return@LaunchedEffect
            if (currentCard.requestFocus()) {
                if (requested != null) binding?.onRestored?.invoke()
                track()
            }
        }
        if (pending != null) input.settle(pending)
    }
    LaunchedEffect(rotate, band.id, id, count, pointerAt) {
        if (rotate) {
            delay(8000)
            selection = band.keyAt((index + 1) % count)
            binding?.onOpen?.invoke(band.keyAt((index + 1) % count), band.origin)
        }
    }
    LaunchedEffect(band.id, count, first, shelf.hasMore, shelf.loading, shelf.error) {
        if (first + columns >= count && shelf.hasMore && !shelf.loading && shelf.error == null) more(band)
    }
    BackHandler(active && (actionsFocused || row > 0)) {
        if (actionsFocused) move(band, index) else shift(-1)
    }
    val preview = cinemaPreview(card, shelf.items, 72)
    val textScale = LocalDensity.current.fontScale
    val cardHeight = cardWidth * if (band.wide) 9f / 16 else 1.5f
    val room = layout.height - layout.vertical * 2 - cardHeight - 43.dp
    val compact = room < 256.dp * textScale
    val latestShift by rememberUpdatedState<(Int) -> Unit> { shift(it) }
    val latestMove by rememberUpdatedState<(Int) -> Unit> { horizontal(it) }
    fun activate(target: TvMediaFocusTarget, details: Boolean = false) {
        if (!enabled) return
        val group = bands.firstOrNull { it.origin == target.origin } ?: return
        val at = group.find(target.id)
        val work = group.shelf.items.getOrNull(at) ?: return
        val entry = group.resume.getOrNull(at)
        binding?.onOpen?.invoke(target.id, group.origin)
        if (!details && entry != null && work.canPlay && !entry.removing) onContinue(entry.id) else onItem(work.id)
    }
    Box(Modifier.fillMaxSize().cinemaKeys(input, { focused }, { key, _ ->
        when (key) {
            Key.DirectionUp -> { shift(-1); true }
            Key.DirectionDown -> { shift(1); true }
            Key.DirectionLeft -> { horizontal(-1); true }
            Key.DirectionRight -> { horizontal(1); true }
            else -> false
        }
    }) { activate(it) }.onPreviewKeyEvent {
        if (it.nativeKeyEvent.keyCode !in listOf(android.view.KeyEvent.KEYCODE_INFO, android.view.KeyEvent.KEYCODE_I)) false
        else {
            if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) activate(input.pending ?: focused ?: TvMediaFocusTarget(id, band.origin), true)
            true
        }
    }.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        var last = 0L
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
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
                if (kotlin.math.abs(delta.y) > kotlin.math.abs(delta.x)) latestShift(if (delta.y > 0) 1 else -1)
                else latestMove(if (delta.x > 0) 1 else -1)
                change.consume()
            }
        }
    }.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        var drag = androidx.compose.ui.geometry.Offset.Zero
        detectDragGestures(onDragStart = { drag = androidx.compose.ui.geometry.Offset.Zero },
            onDragEnd = {
                if (drag.getDistance() > 28.dp.toPx()) {
                    if (kotlin.math.abs(drag.y) > kotlin.math.abs(drag.x)) latestShift(if (drag.y < 0) 1 else -1)
                    else latestMove(if (drag.x < 0) 1 else -1)
                }
            }) { _, amount -> drag += amount }
    }) {
        CinemaFocusBridge(input, bridge)
        CinemaBackdrop(preview, imageLoader, false)
        Column(Modifier.fillMaxSize().padding(horizontal = layout.horizontal, vertical = layout.vertical)
            .padding(top = 45.dp), verticalArrangement = Arrangement.Bottom) {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Bottom) {
                CinemaSummary(preview, false, compact, wide = band.wide)
                Spacer(Modifier.height(if (compact) 4.dp else 15.dp))
                Row(Modifier.fillMaxWidth().onFocusChanged { actionsFocused = it.hasFocus }.focusGroup()
                    .onPreviewKeyEvent {
                        if (it.key != Key.DirectionDown || it.type != KeyEventType.KeyDown) false
                        else { move(band, index); true }
                    }.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val canPlay = card.canPlay && resume?.removing != true && (resume != null || onPlay != null)
                    val top = Modifier.focusProperties { up = ribbon.up }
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
                    if (shelf.error != null) CinemaChip("重试", { retry(band) }, top)
                    else if (failure != null && onRetry != null) CinemaChip("刷新", onRetry, top)
                }
            }
            Spacer(Modifier.height(if (compact) 6.dp else 23.dp))
            Row(Modifier.fillMaxWidth().height(27.dp * textScale), verticalAlignment = Alignment.CenterVertically) {
                Text(shelf.title, style = MediaType.sectionTitle, color = colors.text)
                Spacer(Modifier.width(16.dp))
                val error = shelf.error ?: failure
                if (error != null) {
                    Text(error, Modifier.weight(1f), style = MediaType.secondary, color = colors.secondary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else Spacer(Modifier.weight(1f))
                if (count > 1 || shelf.hasMore) {
                    Text((index + 1).toString().padStart(2, '0'), style = MediaType.itemTitle, color = colors.text)
                    if (!shelf.hasMore) {
                        Text("/", Modifier.padding(horizontal = 11.dp), style = MediaType.secondary, color = colors.secondary)
                        Text(count.toString().padStart(2, '0'), style = MediaType.secondary, color = colors.secondary)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                for (i in first until minOf(first + columns, count)) key(band.origin, band.keyAt(i)) {
                    val entry = band.resume.getOrNull(i)
                    val work = shelf.items[i]
                    CinemaTile(work, imageLoader, cardWidth, entry, library = false, picked = i == index,
                        modifier = Modifier.then(if (i == index) Modifier.focusRequester(currentCard) else Modifier)
                            .onFocusChanged {
                                val target = TvMediaFocusTarget(band.keyAt(i), band.origin)
                                if (it.isFocused && (input.pending == null || input.pending == target)) {
                                    focused = target
                                    section = band.id
                                    selection = target.id
                                    binding?.onOpen?.invoke(target.id, target.origin)
                                } else if (!it.isFocused && focused == target) focused = null
                            }) {
                        input.cancel()
                        activate(TvMediaFocusTarget(band.keyAt(i), band.origin))
                    }
                }
            }
        }
    }
}
