package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListPrefetchScope
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.layout.NestedPrefetchScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
internal fun CinemaChip(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false) {
    TvRibbonAction(onClick, modifier, selected = selected, quiet = true) {
        Text(label, style = tvTextStyle(15, 21, FontWeight.Medium), maxLines = 1)
    }
}

internal fun cinemaGridNeighbor(index: Int, size: Int, columns: Int, step: Int): Int {
    if (size == 0) return -1
    return when (step) {
        1 -> if (index + 1 < size) index + 1 else (index / columns) * columns
        -1 -> if (index > 0) index - 1 else minOf(columns - 1, size - 1)
        else -> {
            val next = index + step
            if (next in 0 until size) next
            else if (step == columns && index / columns < (size - 1) / columns) size - 1 else index
        }
    }
}

/** Remote intent is synchronous. Rendering, scrolling and physical focus may lag several key events. */
internal class CinemaInput {
    var pending by mutableStateOf<TvMediaFocusTarget?>(null)
        private set
    private var pressed: TvMediaFocusTarget? = null

    fun move(target: TvMediaFocusTarget) {
        pending = target
        pressed = null
    }

    fun settle(target: TvMediaFocusTarget) {
        if (pending == target) pending = null
    }

    fun cancel() {
        pending = null
        pressed = null
    }

    fun press(target: TvMediaFocusTarget) { pressed = pending ?: target }

    fun release(target: TvMediaFocusTarget): TvMediaFocusTarget? {
        val result = pressed
        pressed = null
        return result?.takeIf { it == (pending ?: target) }
    }

    fun index(focused: TvMediaFocusTarget, find: (String) -> Int): Int =
        find((pending ?: focused).id)
}

/** Keep key dispatch alive while a LazyColumn removes the old row before mounting the next. */
@Composable
internal fun CinemaFocusBridge(input: CinemaInput, requester: FocusRequester) {
    Box(Modifier.size(1.dp).focusRequester(requester)
        .focusProperties { canFocus = input.pending != null }.focusTarget())
}

internal fun Modifier.cinemaKeys(
    input: CinemaInput, focused: () -> TvMediaFocusTarget?,
    onDirection: (Key, TvMediaFocusTarget) -> Boolean, onConfirm: (TvMediaFocusTarget) -> Unit,
): Modifier = pointerInput(input) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Press) input.cancel()
        }
    }
}.onPreviewKeyEvent { event ->
    val target = input.pending ?: focused() ?: return@onPreviewKeyEvent false
    when (event.nativeKeyEvent.keyCode) {
        android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
        android.view.KeyEvent.KEYCODE_NUMPAD_ENTER, android.view.KeyEvent.KEYCODE_BUTTON_A -> {
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) input.press(target)
            if (event.type == KeyEventType.KeyUp) {
                val confirmed = input.release(target)
                if (!event.nativeKeyEvent.isCanceled && confirmed != null) onConfirm(confirmed)
            }
            true
        }
        else -> event.type == KeyEventType.KeyDown && onDirection(event.key, target)
    }
}

/** Hold only identities. Paging, sorting or revocation always resolve against the live catalog. */
internal class LibraryCursor(private val initial: String?) {
    val input = CinemaInput()
    var selected by mutableStateOf(initial)
    var previewId by mutableStateOf<String?>(null)

    // A bridge or toolbar can hold input without changing the last confirmed poster.
    // Only key dispatch and the focus effect need to know whether it still owns focus.
    private var lastPoster by mutableStateOf<TvMediaFocusTarget?>(null)
    private var ownsFocus = false
    private data class ClippedColumn(val source: Int, val sourceId: String, val endId: String, val columns: Int)
    private var clipped: ClippedColumn? = null
    var focused: TvMediaFocusTarget?
        get() = if (ownsFocus) lastPoster else null
        set(value) {
            if (value == null) {
                if (input.pending == null) clipped = null
            } else if (value.id != clipped?.endId) clipped = null
            ownsFocus = value != null
            if (value != null) lastPoster = value
        }

    fun neighbor(works: List<TvMediaCard>, from: Int, columns: Int, step: Int): Int {
        if (from !in works.indices) return -1
        // Preserve the original column only for an immediate vertical return from
        // the short row. A repeated Down at the boundary must not queue a move.
        val next = cinemaGridNeighbor(from, works.size, columns, step)
        val saved = clipped
        if (step == columns && next == from) return from
        clipped = null
        if (step == -columns && saved != null && saved.columns == columns &&
            works[from].id == saved.endId && works.getOrNull(saved.source)?.id == saved.sourceId &&
            saved.source / columns == from / columns - 1) return saved.source
        if (step == columns && next != from + columns) {
            clipped = ClippedColumn(from, works[from].id, works[next].id, columns)
        }
        return next
    }

    fun summary(works: List<TvMediaCard>, byId: Map<String, Int>, requested: String?, savedPosition: Int): TvMediaCard? {
        val poster = lastPoster
        if (poster != null) return byId[poster.id]?.let { works.getOrNull(it) }
        val index = byId[requested ?: initial] ?: savedPosition.coerceIn(0, works.lastIndex.coerceAtLeast(0))
        return works.getOrNull(index)
    }

    fun index(byId: Map<String, Int>, requested: String?, savedPosition: Int, size: Int): Int =
        byId[input.pending?.id ?: requested ?: selected]
            ?: savedPosition.coerceIn(0, (size - 1).coerceAtLeast(0))

    fun canJumpFrom(works: List<TvMediaCard>, from: Int, next: Int, columns: Int, sourceKey: Any): Boolean {
        val source = focused ?: return false
        if (from !in works.indices || next !in works.indices || source.id != works[from].id) return false
        if (input.pending != null && input.pending != source) return false
        val row = from / columns
        return kotlin.math.abs(next / columns - row) == 1 && sourceKey == works[row * columns].id
    }

    fun preview(works: List<TvMediaCard>, byId: Map<String, Int>, currentIndex: () -> Int): TvMediaCard? =
        works.getOrNull(byId[previewId] ?: currentIndex())

    fun reconcile(pending: TvMediaFocusTarget?, id: String?): Boolean {
        if (input.pending != pending) return false
        if (pending == null || pending.id == id) return true
        // The old target disappeared. Its key-down must never open the replacement.
        if (id == null) input.cancel() else input.move(TvMediaFocusTarget(id, "poster"))
        return false
    }
}

// A fully visible source row establishes the height even when its neighbor is not mounted.
// A laid-out, idle list can remeasure synchronously. Never queue a suspended jump
// behind another scroll: the next key may already be moving in the other direction.
internal fun CoroutineScope.tryLibraryRowScroll(
    interactive: Boolean, scrolling: Boolean, mounted: Boolean,
    offset: Int, size: Int, viewportStart: Int, viewportEnd: Int,
    scroll: suspend () -> Unit,
): Boolean {
    if (!isActive || !interactive || scrolling || !mounted || size <= 0 || size > viewportEnd - viewportStart) return false
    if (offset < viewportStart || offset + size > viewportEnd) return false
    val jump = launch(start = CoroutineStart.UNDISPATCHED) { scroll() }
    if (jump.isCompleted) return !jump.isCancelled
    jump.cancel()
    return false
}

// Read pending/selected here, outside the composition that owns the toolbar and LazyColumn.
@Composable
private fun LibrarySelectionEffects(
    cursor: LibraryCursor, works: List<TvMediaCard>, currentIndex: () -> Int,
    columns: Int, requested: String?, active: Boolean, awaitingContent: Boolean,
    onTarget: suspend (Int, TvMediaFocusTarget?) -> Unit,
) {
    val pending = cursor.input.pending
    val index = currentIndex()
    val id = works.getOrNull(index)?.id
    val window = LocalWindowInfo.current
    LaunchedEffect(cursor, id, index, columns, requested, pending, active, window.isWindowFocused, id == null && awaitingContent) {
        if (cursor.reconcile(pending, id)) onTarget(index, pending)
    }
    val currentId by rememberUpdatedState { works.getOrNull(currentIndex())?.id }
    val backdropDwell = tvLibraryBackdropDwellMs(LocalTvMotion.current.lite)
    LaunchedEffect(cursor, id, backdropDwell) {
        if (id != null && cursor.previewId != null && cursor.previewId != id) delay(backdropDwell)
        if (currentId() == id) cursor.previewId = id
    }
}

@Composable
private fun LibraryPreviewSlot(
    card: () -> TvMediaCard?,
    content: @Composable (TvMediaCard?) -> Unit,
) {
    content(card())
}

// One item in this LazyColumn is an entire film row. No prediction on entry,
// focus restoration, movement within the same row or ordinary touch scrolling.
internal class LibraryRowWindow {
    class Ticket(val row: Int, val id: String, val next: Int, val schedule: (Int) -> (() -> Unit)) {
        var removePost: (() -> Unit)? = null
    }

    private var rows = 0
    private var direction = 0
    private var target = -1
    private var expected: String? = null
    private var confirmed = false
    private var ticket: Ticket? = null
    private var pending = -1
    private var cancel: (() -> Unit)? = null

    private fun discard() {
        ticket?.removePost?.invoke()
        ticket = null
        expected = null
        confirmed = false
        target = -1
    }

    fun reset(count: Int = 0) {
        discard()
        cancel?.invoke()
        cancel = null
        pending = -1
        direction = 0
        rows = count
    }

    fun stop() = reset(rows)

    fun move(from: Int, to: Int, id: String) {
        discard()
        if (from !in 0 until rows || to !in 0 until rows || kotlin.math.abs(to - from) != 1) return
        if (direction != 0 && direction != to - from) stop()
        direction = to - from
        target = to
        expected = id
    }

    fun focus(id: String) {
        if (id == expected) confirmed = true else discard()
    }

    fun visible(first: Int, last: Int, schedule: (Int) -> (() -> Unit)) {
        // The list now owns a row which has entered the viewport. Cancel only
        // unused precompositions; completed off-screen requests still have a handle.
        if (pending in first..last) {
            pending = -1
            cancel = null
        }
        val id = expected ?: return
        if (target !in first..last) return
        val next = if (direction > 0) last + 1 else first - 1
        if (ticket?.next == next) return
        ticket?.removePost?.invoke()
        ticket = null
        if (next == pending) return
        cancel?.invoke()
        cancel = null
        pending = -1
        if (next in 0 until rows) ticket = Ticket(target, id, next, schedule)
    }

    // Drawing checks only ordinary fields. No row observes the focus snapshot.
    fun drawn(row: Int): Ticket? = ticket?.takeIf { confirmed && it.row == row && it.removePost == null }

    fun deliver(request: Ticket, focusedId: String?, first: Int, last: Int) {
        if (request !== ticket) return
        request.removePost = null
        discard()
        val edge = if (direction > 0) last else first
        if (focusedId != request.id || request.row !in first..last || request.next != edge + direction) return
        pending = request.next
        cancel = request.schedule(request.next)
    }
}

private fun LibraryRowWindow.afterDraw(
    row: Int, view: android.view.View, cursor: LibraryCursor, scroll: LazyListState,
) {
    val request = drawn(row) ?: return
    if (!view.isAttachedToWindow) return
    val send = Runnable {
        val visible = scroll.layoutInfo.visibleItemsInfo
        val focused = if (view.isAttachedToWindow && view.hasWindowFocus() && view.isShown &&
            !scroll.isScrollInProgress && cursor.input.pending?.let { it.id != request.id } != true) cursor.focused?.id else null
        deliver(request, focused, visible.firstOrNull()?.index ?: 0, visible.lastOrNull()?.index ?: -1)
    }
    if (view.post(send)) request.removePost = { view.removeCallbacks(send) }
}

internal val LocalLibraryRowPrefetch = compositionLocalOf<LibraryRowPrefetch?> { null }

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
internal class LibraryRowPrefetch : LazyListPrefetchStrategy {
    val window = LibraryRowWindow()

    override fun LazyListPrefetchScope.onVisibleItemsUpdated(layoutInfo: LazyListLayoutInfo) {
        val visible = layoutInfo.visibleItemsInfo
        if (visible.isEmpty()) return
        window.visible(visible.first().index, visible.last().index) { index ->
            val handle = schedulePrefetch(index)
            handle::cancel
        }
    }

    override fun LazyListPrefetchScope.onScroll(delta: Float, layoutInfo: LazyListLayoutInfo) {
        if (delta != 0f) window.stop()
    }
    override fun NestedPrefetchScope.onNestedPrefetch(firstVisibleItemIndex: Int) = Unit
}

internal fun libraryCanAppend(
    foreground: Boolean, hasCursor: Boolean, loading: Boolean, error: String?, paused: Boolean = false,
    bodyActive: Boolean = true, empty: Boolean = false,
): Boolean = foreground && (bodyActive || empty) && hasCursor && !loading && error == null && !paused

internal fun libraryAwaitingContent(loading: Boolean, hasCursor: Boolean, error: String?): Boolean =
    loading || hasCursor && error == null

internal fun libraryNearEnd(count: Int, columns: Int, lastVisible: Int): Boolean =
    count == 0 || lastVisible >= 0 && lastVisible >= (count - 1) / columns - 1

@Composable
private fun LibraryPageStatus(scroll: LazyListState, count: Int, columns: Int, failed: Boolean, paused: Boolean) {
    val showHint by remember(scroll, count, columns, failed, paused) {
        derivedStateOf {
            val info = scroll.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            val footerVisible = (failed || paused) && last.index == (count + columns - 1) / columns &&
                last.offset >= info.viewportStartOffset && last.offset + last.size <= info.viewportEndOffset
            !footerVisible && libraryNearEnd(count, columns, last.index)
        }
    }
    if (!showHint) return
    if (paused) Text("末行下方可继续加载", style = MediaType.secondary, color = LocalMediaColors.current.text)
    else if (failed) Text("加载失败，末行下方可重试", style = MediaType.secondary, color = LocalMediaColors.current.text)
    else if (delayedBusy(true)) Text("正在加载更多…", style = MediaType.secondary, color = LocalMediaColors.current.text)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun CinemaLibrary(
    state: TvMediaHomeState, catalog: TvMediaShelf?, loader: ImageLoader,
    onItem: (String) -> Unit, onCategory: ((String) -> Unit)?, scroll: LazyListState,
    totalCount: Int?, sort: List<TvMediaCategory>, selectedSort: String?, onSort: ((String) -> Unit)?,
    filtersActive: Boolean = false, onFilters: (() -> Unit)? = null, libraryColumnsOverride: Int = 0,
    onLibraryColumns: ((Int) -> Unit)? = null,
    onUGreen: (() -> Unit)? = null,
    onMore: ((String) -> Unit)?, onRetry: ((String) -> Unit)?, navigation: @Composable () -> Unit,
    rightActions: (@Composable RowScope.() -> Unit)? = null,
    empty: @Composable (retryShelf: (() -> Unit)?) -> Unit,
) {
    val layout = LocalTvLayout.current
    val ribbon = LocalTvRibbon.current
    val binding = LocalTvMediaFocusBinding.current
    var sorting by remember { mutableStateOf(false) }
    val foreground = LocalTvInteractive.current && !sorting
    val active = foreground && ribbon.bodyActive
    val colors = LocalMediaColors.current
    val scale = LocalDensity.current.fontScale
    val category = state.selectedCategory ?: "all"
    var localColumns by rememberSaveable(libraryColumnsOverride) { mutableIntStateOf(libraryColumnsOverride) }
    val savedIds = rememberSaveable { hashMapOf<String, String>() }
    val savedPositions = rememberSaveable { hashMapOf<String, Int>() }
    val works = catalog?.items.orEmpty()
    val autoColumns = ((layout.contentWidth + 16.dp) / 123.dp).toInt().coerceIn(4, 7)
    val columns = if (localColumns in 4..8) localColumns else autoColumns
    val width = (layout.contentWidth - 16.dp * (columns - 1)) / columns
    val previewHeight = (layout.height - layout.vertical * 2 - width * 1.5f - 48.dp * scale - 42.dp)
        .coerceIn(132.dp, 188.dp)
    val cursor = remember(category) { LibraryCursor(savedIds[category]) }
    val input = cursor.input
    val bridge = remember { FocusRequester() }
    val requested = binding?.targetId?.takeIf { binding.targetOrigin == "poster" }
    val byId = remember(works) { works.indices.associateBy { works[it].id } }
    val currentIndex = { cursor.index(byId, requested, savedPositions[category] ?: 0, works.size) }
    // Only mounted tiles register. The map is not UI state and does not retain
    // the entire library or any poster data when a row is disposed.
    val requesters = remember(category) { mutableMapOf<String, FocusRequester>() }
    val tab = remember { FocusRequester() }
    val hasTab = state.categories.any { it.id == category }
    val continueButton = remember { FocusRequester() }
    val paused = catalog?.catalogPaused == true
    val awaiting = libraryAwaitingContent(catalog?.loading == true, catalog?.catalogCursor != null, catalog?.error)
    val sortButton = remember { FocusRequester() }
    val ugreenButton = remember { FocusRequester() }
    val filterButton = remember { FocusRequester() }
    val densityButton = remember { FocusRequester() }
    val rightTools = remember(onUGreen != null, onFilters != null, sort.isNotEmpty() && onSort != null) {
        buildList<FocusRequester> {
            if (onUGreen != null) add(ugreenButton)
            if (onFilters != null) add(filterButton)
            if (sort.isNotEmpty() && onSort != null) add(sortButton)
            add(densityButton)
        }
    }
    val window = LocalWindowInfo.current
    val scope = rememberCoroutineScope()
    val prefetch = LocalLibraryRowPrefetch.current?.window
    val host = LocalView.current
    if (prefetch != null && active && window.isWindowFocused && onMore != null && works.isNotEmpty()) {
        DisposableEffect(prefetch, host, works, category, columns, width) {
            prefetch.reset((works.size + columns - 1) / columns)
            val listener = object : android.view.View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: android.view.View) = Unit
                override fun onViewDetachedFromWindow(v: android.view.View) = prefetch.stop()
            }
            host.addOnAttachStateChangeListener(listener)
            onDispose {
                host.removeOnAttachStateChangeListener(listener)
                prefetch.reset()
            }
        }
    }
    fun fullyVisible(row: Int): Boolean {
        val visible = scroll.layoutInfo
        val item = visible.visibleItemsInfo.firstOrNull { it.index == row } ?: return false
        return item.offset >= visible.viewportStartOffset &&
            item.offset + item.size <= visible.viewportEndOffset
    }
    fun move(next: Int, from: Int = -1) {
        if (next in works.indices) {
            val target = TvMediaFocusTarget(works[next].id, "poster")
            val row = next / columns
            val layoutInfo = scroll.layoutInfo
            // Capture the confirmed source before input.move and the bridge clear it.
            val source = if (from < 0 || from / columns == row) null else {
                layoutInfo.visibleItemsInfo.firstOrNull { it.index == from / columns }
                    ?.takeIf { cursor.canJumpFrom(works, from, next, columns, it.key) }
            }
            if (source != null) prefetch?.move(source.index, row, target.id) else prefetch?.stop()
            cursor.selected = target.id
            input.move(target)
            // Keep the logical target until the new focus is acknowledged.
            // A second key can arrive before Compose dispatches onFocusChanged.
            val visible = fullyVisible(row)
            if (visible && requesters[target.id]?.requestFocus() == true) return
            if (scroll.firstVisibleItemIndex != row && !bridge.requestFocus()) return
            if (visible || source == null || input.pending != target) return
            val key = works[row * columns].id
            val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == row }
            if (item != null && item.key != key) return
            val jumped = scope.tryLibraryRowScroll(
                active && window.isWindowFocused && requested == null, scroll.isScrollInProgress,
                works[from].id in requesters, source.offset, source.size,
                layoutInfo.viewportStartOffset, layoutInfo.viewportEndOffset,
            ) { scroll.scrollToItem(row) }
            // Remeasure can mount a new row. Resolve its requester only after checking
            // the new key and bounds; the effect still owns retries and settlement.
            if (jumped && input.pending == target && window.isWindowFocused && fullyVisible(row) &&
                scroll.layoutInfo.visibleItemsInfo.any { it.index == row && it.key == key }) {
                requesters[target.id]?.requestFocus()
            }
        }
    }
    LibrarySelectionEffects(cursor, works, currentIndex, columns, requested, active, awaiting) { index, pending ->
        val card = works.getOrNull(index)
        if (card != null) {
            val missing = cursor.selected != null && card.id != cursor.selected
            cursor.selected = card.id
            savedIds[category] = card.id
            savedPositions[category] = index
            if (!fullyVisible(index / columns) && (pending != null || requested != null ||
                    missing || scroll.firstVisibleItemIndex != index / columns)) {
                scroll.scrollToItem(index / columns)
            }
            if (active && window.isWindowFocused && (pending != null || requested != null || missing)) {
                if (input.pending != pending) return@LibrarySelectionEffects
                // scrollToItem can place the target synchronously. Only wait if
                // this frame has not attached the new row yet.
                var acquired = cursor.focused?.id == card.id || requesters[card.id]?.requestFocus() == true
                if (!acquired) {
                    withFrameNanos { }
                    if (input.pending != pending || !window.isWindowFocused) return@LibrarySelectionEffects
                    acquired = requesters[card.id]?.requestFocus() == true
                }
                if (acquired) {
                    if (requested != null) binding.onRestored()
                    binding?.onOpen?.invoke(card.id, "poster")
                }
            }
        } else if (requested != null && !awaiting && active && hasTab) {
            if (tab.requestFocus()) binding.onRestored()
        }
        if (pending != null) input.settle(pending)
    }
    val more by rememberUpdatedState(onMore.takeUnless { paused })
    // An empty page has no poster to enter. Continue while its ribbon tab is selected,
    // without granting focus or prefetching beyond the first visible content.
    if (catalog != null && onMore != null && libraryCanAppend(foreground && window.isWindowFocused,
            catalog.catalogCursor != null, catalog.loading, catalog.error, paused, ribbon.bodyActive, works.isEmpty())) {
        LaunchedEffect(category, scroll, works.size, columns, catalog.catalogCursor) {
            snapshotFlow { scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                .first { libraryNearEnd(works.size, columns, it) }
            more?.invoke(catalog.id)
        }
    }
    fun direction(key: Key, target: TvMediaFocusTarget): Boolean {
        val from = input.index(target) { id -> byId[id] ?: -1 }
        if (from < 0) return false
        if (key == Key.DirectionUp && from < columns) {
            input.cancel()
            val ratio = (from + 0.5f) / columns.coerceAtLeast(1)
            val rightTarget = when {
                ratio >= 0.85f -> rightTools.lastOrNull()
                ratio >= 0.72f -> rightTools.getOrNull(rightTools.size - 2) ?: rightTools.lastOrNull()
                ratio >= 0.58f -> rightTools.firstOrNull()
                else -> null
            }
            if (rightTarget?.requestFocus() == true) return true
            if (hasTab) tab.requestFocus() else ribbon.requestTopAt(ratio)
            return true
        }
        val step = when (key) {
            Key.DirectionLeft -> -1
            Key.DirectionRight -> 1
            Key.DirectionUp -> -columns
            Key.DirectionDown -> columns
            else -> return false
        }
        val next = cursor.neighbor(works, from, columns, step)
        if (next == from && step == columns && (catalog?.error != null || paused)) return false
        if (next != from) move(next, from)
        return true
    }
    Box(Modifier.fillMaxSize().cinemaKeys(input, { cursor.focused }, ::direction) { target ->
        if (active && target.id in byId) {
            binding?.onOpen?.invoke(target.id, "poster")
            onItem(target.id)
        }
    }) {
        CinemaFocusBridge(input, bridge)
        LibraryPreviewSlot({ cursor.preview(works, byId, currentIndex) }) { shown ->
            if (shown != null) CinemaBackdrop(shown, loader, true)
        }
        Column(Modifier.fillMaxSize().padding(top = layout.vertical + 46.dp)) {
            Box(Modifier.fillMaxWidth().height(previewHeight).padding(horizontal = layout.horizontal),
                contentAlignment = Alignment.CenterStart) {
                LibraryPreviewSlot({ cursor.summary(works, byId, requested, savedPositions[category] ?: 0) }) { shown ->
                    if (shown != null) CinemaSummary(shown, true, previewHeight < 119.dp * scale)
                    else Text("片库", style = MediaType.pageTitle, color = colors.text)
                }
                if (works.isNotEmpty() && catalog != null && (catalog.loading || catalog.error != null || paused)) {
                    Box(Modifier.align(Alignment.CenterEnd).fillMaxWidth(.28f), contentAlignment = Alignment.CenterEnd) {
                        LibraryPageStatus(scroll, works.size, columns, catalog.error != null, paused)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = layout.horizontal).focusGroup()
                .onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown || it.key != Key.DirectionDown) false
                    else if (works.isNotEmpty()) { move(currentIndex()); true }
                    else paused && onMore != null && continueButton.requestFocus()
                }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val up = Modifier.focusProperties { up = ribbon.up }
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    state.categories.forEachIndexed { idx, choice ->
                        val checked = category == choice.id
                        val wrapLeft = if (idx == 0) Modifier.onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionLeft) {
                                densityButton.requestFocus(); true
                            } else false
                        } else Modifier
                        CinemaChip(choice.label, {
                            binding?.onOpen?.invoke(choice.id, "category")
                            onCategory?.invoke(choice.id)
                        }, up.then(wrapLeft).then(if (checked) Modifier.focusRequester(tab) else Modifier)
                            .tvMediaReturnFocus(choice.id, "category"), checked)
                    }
                    if (state.categories.isNotEmpty() && rightActions == null) Spacer(Modifier.padding(horizontal = 6.dp).width(1.dp).height(16.dp).background(colors.secondary.copy(alpha = .3f)))
                    navigation()
                }
                if (totalCount != null && totalCount >= 0 && layout.contentWidth > 790.dp) {
                    Text("$totalCount 部", style = MediaType.secondary.copy(fontFeatureSettings = "tnum"), color = colors.secondary)
                }
                if (rightActions != null) {
                    if (totalCount != null && totalCount >= 0 && layout.contentWidth > 790.dp) {
                        Spacer(Modifier.padding(horizontal = 6.dp).width(1.dp).height(16.dp).background(colors.secondary.copy(alpha = .3f)))
                    }
                    rightActions()
                }
                val cycleOrder = remember { listOf(0, 5, 6, 7, 8) }
                if (onUGreen != null) {
                    Spacer(Modifier.padding(horizontal = 6.dp).width(1.dp).height(16.dp).background(colors.secondary.copy(alpha = .3f)))
                    TvRibbonAction(
                        onUGreen,
                        Modifier.focusRequester(ugreenButton).focusProperties {
                            this.up = FocusRequester.Cancel
                            right = rightTools.getOrNull(1) ?: FocusRequester.Default
                        }.onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
                                ribbon.requestTopAt(0.72f); true
                            } else false
                        }.tvMediaReturnFocus("ugreen", "navigation"),
                        quiet = true,
                    ) {
                        Icon(painterResource(Art.drawable.fileway_ic_server), null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("绿联影视", style = tvTextStyle(13.5f, 18f, FontWeight.Medium))
                    }
                }
                if (onFilters != null) {
                    TvRibbonAction(
                        onFilters,
                        Modifier.focusRequester(filterButton).onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
                                ribbon.requestTopAt(0.84f); true
                            } else false
                        }.tvMediaReturnFocus("filters", "navigation"),
                        selected = filtersActive,
                        quiet = true,
                    ) {
                        Icon(painterResource(Art.drawable.fileway_ic_sliders), null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(if (filtersActive) "已筛选" else "筛选", style = tvTextStyle(13.5f, 18f, FontWeight.Medium))
                    }
                }
                if (sort.isNotEmpty() && onSort != null) TvRibbonAction({ sorting = true },
                    Modifier.focusRequester(sortButton).onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
                            ribbon.requestTopAt(0.90f); true
                        } else false
                    }.tvMediaReturnFocus("sort", "navigation"), quiet = true) {
                    Icon(painterResource(Art.drawable.fileway_ic_sort), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(sort.firstOrNull { it.id == selectedSort }?.label ?: "排序", style = MediaType.itemTitle)
                }
                TvRibbonAction({
                    val idx = cycleOrder.indexOf(localColumns)
                    val next = cycleOrder[(idx + 1) % cycleOrder.size]
                    localColumns = next
                    onLibraryColumns?.invoke(next)
                }, Modifier.focusRequester(densityButton).onPreviewKeyEvent { ev ->
                    when {
                        ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp -> {
                            ribbon.requestTopAt(0.96f); true
                        }
                        ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionRight && hasTab -> {
                            tab.requestFocus(); true
                        }
                        else -> false
                    }
                }.tvMediaReturnFocus("density", "navigation"), quiet = true) {
                    Icon(painterResource(Art.drawable.fileway_ic_layout_compact), null, Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (localColumns == 0) "自动" else "${localColumns}列", style = tvTextStyle(13.5f, 18f, FontWeight.Medium))
                }
            }
            if (works.isEmpty()) {
                if (paused && catalog != null) {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                        Text("片库仍在整理中，可继续加载。", style = MediaType.body, color = colors.secondary)
                        MediaAction("继续加载", {
                            // Keep the D-pad on a persistent control when the action disappears.
                            if (hasTab) tab.requestFocus()
                            onMore?.invoke(catalog.id)
                        }, Modifier.focusRequester(continueButton).focusProperties { up = if (hasTab) tab else ribbon.up },
                            enabled = onMore != null)
                    }
                } else if (awaiting) TvInlinePosterGridSkeleton(columns, width, Modifier.fillMaxWidth().weight(1f))
                else empty(onRetry?.let { retry -> {
                    // Transfer focus before the empty-state action leaves composition.
                    if (hasTab) tab.requestFocus()
                    retry("catalog")
                } })
            } else CompositionLocalProvider(LocalBringIntoViewSpec provides FullRowVisibility) {
                // This screen scrolls by whole rows. A second TV pivot on the
                // poster alone can push the title and status below the screen.
                val rowHeight = width * 1.5f + 9.dp + 41.6.dp * scale
                val viewportHeight = layout.height - layout.vertical * 2 - previewHeight - 85.dp
                val bottom = (viewportHeight - rowHeight - 10.dp).coerceIn(9.dp, 48.dp)
                LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(bottom = (layout.vertical - 9.dp).coerceAtLeast(0.dp)), state = scroll,
                    contentPadding = PaddingValues(start = layout.horizontal, end = layout.horizontal,
                        top = 10.dp, bottom = bottom), verticalArrangement = Arrangement.spacedBy(19.dp)) {
                    items((works.size + columns - 1) / columns, key = { works[it * columns].id }, contentType = { "film-row" }) { row ->
                        val drawn = if (prefetch == null) Modifier else Modifier.drawWithContent {
                            drawContent()
                            prefetch.afterDraw(row, host, cursor, scroll)
                        }
                        Row(drawn, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            for (i in row * columns until minOf(works.size, (row + 1) * columns)) key(works[i].id) {
                                val work = works[i]
                                val requester = remember(work.id) { FocusRequester() }
                                DisposableEffect(requesters, work.id, requester) {
                                    requesters[work.id] = requester
                                    onDispose { if (requesters[work.id] === requester) requesters.remove(work.id) }
                                }
                                CinemaTile(work, loader, width, null, true, false,
                                    Modifier.focusRequester(requester)
                                        .onFocusChanged {
                                            val target = TvMediaFocusTarget(work.id, "poster")
                                            if (it.isFocused && (input.pending == null || input.pending == target)) {
                                                cursor.focused = target
                                                prefetch?.focus(target.id)
                                                cursor.selected = work.id
                                                binding?.onOpen?.invoke(work.id, "poster")
                                            } else if (!it.isFocused && cursor.focused == target) {
                                                cursor.focused = null
                                                if (input.pending == null) prefetch?.stop()
                                            }
                                        }) {
                                    input.cancel()
                                    binding?.onOpen?.invoke(work.id, "poster")
                                    onItem(work.id)
                                }
                            }
                        }
                    }
                    if (paused && catalog != null) item("continue-catalog", contentType = "continue-catalog") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            MediaAction("继续加载", {
                                move(currentIndex())
                                onMore?.invoke(catalog.id)
                            }, enabled = onMore != null)
                        }
                    }
                    catalog?.error?.let { error ->
                        item("catalog-retry", contentType = "catalog-retry") {
                            // LazyColumn already supplies the same side insets as the posters.
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                if (onRetry != null) MediaAction("重试", {
                                    move(currentIndex())
                                    onRetry(catalog.id)
                                }, icon = Art.drawable.fileway_ic_refresh)
                                Text(error, Modifier.weight(1f), style = MediaType.body,
                                    color = LocalMediaColors.current.secondary)
                            }
                        }
                    }
                }
            }
        }
    }
    var wasSorting by remember { mutableStateOf(false) }
    LaunchedEffect(sorting) {
        if (sorting) {
            wasSorting = true
        } else if (wasSorting) {
            wasSorting = false
            withFrameNanos { }
            runCatching { sortButton.requestFocus() }
        }
    }
    if (sorting && onSort != null) {
        fun close() { sorting = false }
        val overlaySpec = LocalTvDisplay.current.resolvedOverlaySpec()
        Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            io.github.kkwans.fileway.tv.TvApplyDialogBlur(overlaySpec.blurDp)
            TvRemoteDialogKeys(::close)
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
            Box(
                Modifier.fillMaxSize()
                    .background(Color(0xFF03090C).copy(alpha = overlaySpec.scrimAlpha))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = ::close)
                    .padding(horizontal = layout.horizontal, vertical = layout.vertical),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Column(
                    Modifier.width(269.dp)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                        .tvOverlayGlassSurface(colors.surface, RoundedCornerShape(19.dp), overlaySpec)
                        .padding(22.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("排序方式", Modifier.padding(bottom = 10.dp), style = MediaType.pageTitle, color = colors.text)
                    val checked = sort.indexOfFirst { it.id == selectedSort }.coerceAtLeast(0)
                    sort.forEachIndexed { i, option ->
                        MediaAction(option.label, { close(); onSort(option.id) },
                            Modifier.fillMaxWidth().then(if (i == checked) Modifier.focusRequester(first) else Modifier),
                            icon = if (option.id == selectedSort) Art.drawable.fileway_ic_check else null,
                            selected = option.id == selectedSort)
                    }
                }
            }
        }
    }
}
