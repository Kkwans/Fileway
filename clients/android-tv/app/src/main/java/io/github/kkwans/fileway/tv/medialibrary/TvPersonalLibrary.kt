package io.github.kkwans.fileway.tv.medialibrary

import android.view.KeyEvent
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.*
import kotlin.math.ceil
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal object TvFavoriteGrid {
    fun headerRetry(focused: Boolean, top: Int?, height: Int, start: Int, end: Int): Boolean =
        focused || top == null || top < start || top + height > end

    // A short snapshot cannot prove deletion. Keep the identity unresolved until it appears,
    // the server confirms removal, or a successful terminal page allows a neighbor fallback.
    fun resolve(ids: List<String>, wanted: String?, previous: Int, removed: String?, incomplete: Boolean): Int {
        if (wanted != null) {
            val found = ids.indexOf(wanted)
            if (found >= 0) return found
            if (incomplete && removed != wanted) return -1
        }
        return if (ids.isEmpty()) -1 else previous.coerceIn(ids.indices)
    }

    // Unlike empty-page protection, cap even productive off-screen requests for a stale ID.
    const val anchorPages = 4

    fun stopSeeking(seeking: Boolean, replacing: Boolean, hasMore: Boolean, pages: Int) =
        seeking && !replacing && hasMore && pages >= anchorPages
    val gap = 16.dp
    val rowGap = 18.dp
    val header = 48.dp
    val spacing = 8.dp
    val inset = MediaLayout.focusGutter

    fun columns(layout: TvLayout, scale: Float): Int {
        val available = layout.contentWidth + gap
        val byWidth = (available / (120.dp * scale.coerceAtLeast(1f) + gap)).toInt().coerceIn(2, 6)
        val maxHeight = layout.height - layout.vertical - layout.contentTop - header - spacing -
            inset * 2 - 9.dp - 42.dp * scale
        val byHeight = ceil(available / (maxHeight.coerceAtLeast(64.dp) * (2f / 3f) + gap)).toInt()
        return maxOf(byWidth, byHeight).coerceAtMost(10)
    }
}

/** Authorized catalogue records and file history stay in separate scopes. */
@Composable
internal fun TvPersonalLibrary(
    favorites: Boolean,
    cards: List<TvMediaCard>,
    resume: List<TvMediaContinueItem>,
    imageLoader: ImageLoader,
    loading: Boolean,
    error: String?,
    fileMode: () -> Unit,
    retry: () -> Unit,
    more: (() -> Unit)?,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
    onResume: (String) -> Unit,
    paused: Boolean = false,
    refresh: () -> Unit = retry,
    pageVersion: Int = 0,
    replacing: Boolean = false,
    favoriteAnchorIndex: Int? = null,
    removedFavoriteId: String? = null,
) {
    val layout = LocalTvLayout.current
    val ribbon = LocalTvRibbon.current
    val binding = LocalTvMediaFocusBinding.current
    val colors = LocalMediaColors.current
    val kind = if (favorites) "favorite" else "history"
    val records = if (favorites) cards else remember(resume) { resume.map { it.item } }
    val identifiers = if (favorites) remember(cards) { cards.map { it.id } } else remember(resume) { resume.map { it.id } }
    val request = binding?.targetId?.takeIf { binding.targetOrigin == kind }
    val grid = rememberLazyGridState()
    val header = remember { FocusRequester() }
    val primary = remember { FocusRequester() }
    val mounted = remember(kind) { MediaPageFocus() }
    var picked by rememberSaveable(kind) { mutableStateOf<String?>(null) }
    var lastIndex by rememberSaveable(kind) { mutableIntStateOf(0) }
    var returnToGrid by remember { mutableStateOf(false) }
    val requestedCard = request?.takeUnless { it == "catalog" }
    var userMoved by remember(request) { mutableStateOf(false) }
    val wanted = requestedCard ?: picked
    val index = if (favorites) TvFavoriteGrid.resolve(identifiers, wanted,
        favoriteAnchorIndex ?: lastIndex, removedFavoriteId, more != null || loading || replacing || error != null)
    else identifiers.indexOf(wanted).takeIf { it >= 0 } ?: lastIndex.coerceIn(0, records.lastIndex.coerceAtLeast(0))
    val card = records.getOrNull(index)
    val window = LocalWindowInfo.current
    val active = LocalTvInteractive.current && ribbon.bodyActive && window.isWindowFocused
    var refreshingAnchor by remember(kind) { mutableStateOf(false) }
    val seeking = favorites && active && wanted != null && index < 0 && wanted != removedFavoriteId &&
        (requestedCard != null || refreshingAnchor)
    val startVersion = remember(seeking, wanted, replacing) { pageVersion }
    val stopped = paused || TvFavoriteGrid.stopSeeking(seeking, replacing, more != null, pageVersion - startVersion)
    val awaiting = loading || favorites && more != null && error == null && !stopped
    val columns = if (favorites) TvFavoriteGrid.columns(layout, LocalDensity.current.fontScale)
        else if (layout.contentWidth > 690.dp) 4 else 3
    val gap = if (favorites) TvFavoriteGrid.gap else MediaLayout.itemGap
    val width = (layout.contentWidth - gap * (columns - 1)) / columns
    fun track(i: Int) {
        val id = identifiers.getOrNull(i) ?: return
        refreshingAnchor = false
        picked = id
        lastIndex = i
        binding?.onOpen?.invoke(id, kind)
    }
    if (favorites) {
        MediaPageDemand(grid, pageVersion, loading, error, stopped, more) {
            seeking || replacing || records.isEmpty() || (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >=
                (records.size - columns).coerceAtLeast(0)
        }
    } else {
        val currentMore by rememberUpdatedState(more)
        LaunchedEffect(grid, loading, more != null, error, identifiers.size, columns) {
            if (loading || more == null || error != null) return@LaunchedEffect
            snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                .collect { if (it >= 0 && it >= identifiers.size - columns) currentMore?.invoke() }
        }
    }
    val missing = !favorites && picked != null && picked !in identifiers
    LaunchedEffect(active, request, returnToGrid, index, card?.id, missing, loading, seeking, awaiting, error,
        replacing, refreshingAnchor) {
        if (favorites && !active) {
            refreshingAnchor = false
            returnToGrid = false
        }
        if (!active || request == "catalog" && !returnToGrid) return@LaunchedEffect
        if (favorites && requestedCard != null && userMoved && !returnToGrid) return@LaunchedEffect
        if (favorites && refreshingAnchor && !replacing && !loading && !seeking && error == null) {
            if (card != null) {
                picked = identifiers[index]
                lastIndex = index
                if (grid.layoutInfo.visibleItemsInfo.none { it.key == picked }) grid.scrollToItem(index)
            } else picked = null
            refreshingAnchor = false
        }
        if (request == null && !returnToGrid && !missing) return@LaunchedEffect
        if (card == null) {
            if (favorites && (awaiting || error != null || more != null || replacing)) {
                if (requestedCard != null) header.requestFocus()
                return@LaunchedEffect
            }
            if (!loading && header.requestFocus()) {
                if (request != null) binding?.onRestored?.invoke()
                binding?.onOpen?.invoke("catalog", kind)
                picked = null
                returnToGrid = false
            }
            return@LaunchedEffect
        }
        val id = identifiers[index]
        val fromHeader = returnToGrid
        fun current() = window.isWindowFocused && (if (fromHeader) returnToGrid else !userMoved)
        fun visible() = grid.layoutInfo.visibleItemsInfo.any { it.index == index && it.key == id }
        if (!visible()) grid.scrollToItem(index)
        val acquired = if (favorites) {
            // A retained snapshot can still occupy this index during the first layout after Back.
            // Confirm the new key and focus ownership before acknowledging the route's anchor.
            val settled = withTimeoutOrNull(1200L) {
                snapshotFlow { !current() || visible() }.first { it }
                repeat(6) {
                    if (!current()) return@withTimeoutOrNull false
                    if (visible() && !mounted.owns(id)) mounted.focus(id)
                    withFrameNanos { }
                    if (current() && visible() && mounted.owns(id)) return@withTimeoutOrNull true
                }
                false
            } == true
            if (!current()) return@LaunchedEffect
            settled
        } else if (mounted.focus(id)) true else {
            withFrameNanos { }
            mounted.focus(id)
        }
        if (acquired) {
            if (request != null) binding?.onRestored?.invoke()
            track(index)
        } else if (header.requestFocus() && !favorites) {
            if (request != null) binding?.onRestored?.invoke()
            binding?.onOpen?.invoke("catalog", kind)
        }
        returnToGrid = false
    }
    if (awaiting && records.isEmpty()) {
        TvLoadingSkeleton(if (favorites) TvSkeleton.MEDIA_FAVORITES else TvSkeleton.HISTORY)
    }
    val cancel = if (!favorites) Modifier else Modifier.onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) {
            userMoved = true
            refreshingAnchor = false
            returnToGrid = false
        }
        false
    }.pointerInput(request) {
        awaitPointerEventScope {
            while (true) {
                if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed && !it.previousPressed }) {
                    userMoved = true
                    refreshingAnchor = false
                    returnToGrid = false
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(layout.horizontal, layout.contentTop, layout.horizontal, layout.vertical)
        .then(cancel)) {
        Row(Modifier.fillMaxWidth().heightIn(min = TvFavoriteGrid.header).focusGroup()
            .focusProperties { up = ribbon.up }
            .tvRemoteKeys { event ->
                if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && card != null) {
                    if (event.nativeKeyEvent.repeatCount == 0) returnToGrid = true
                    true
                } else false
            }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val controls = Modifier.focusProperties { up = ribbon.up }
            val current = controls.focusRequester(header).tvMediaReturnFocus("catalog", kind)
            if (favorites) {
                MediaQuietAction("影视收藏", {
                    if (card != null) returnToGrid = true else if (!awaiting) {
                        if (error == null && more != null) more() else retry()
                    }
                }, current, icon = Art.drawable.fileway_ic_movie, selected = true)
                MediaQuietAction("文件收藏", fileMode, controls, icon = Art.drawable.fileway_ic_folder)
                val failed = records.isNotEmpty() && !loading && error != null
                var retryFocused by remember(failed) { mutableStateOf(false) }
                val headerRetry = failed && remember(grid) {
                    derivedStateOf {
                        val info = grid.layoutInfo
                        val tail = info.visibleItemsInfo.lastOrNull { it.key == "favorite-tail" }
                        TvFavoriteGrid.headerRetry(retryFocused, tail?.offset?.y, tail?.size?.height ?: 0,
                            info.viewportStartOffset, info.viewportEndOffset)
                    }
                }.value
                Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterEnd) {
                    if (headerRetry) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (layout.contentWidth >= 660.dp * LocalDensity.current.fontScale.coerceAtLeast(1f))
                                Text(if (replacing) "刷新失败" else "加载失败", style = MediaType.action,
                                    color = colors.text, maxLines = 1)
                            MediaAction("重试", {
                                header.requestFocus()
                                refreshingAnchor = replacing && picked != null
                                retry()
                            }, controls.onFocusChanged { retryFocused = it.isFocused }.semantics {
                                contentDescription = "重试加载收藏，$error"
                            })
                        }
                    } else if (records.isNotEmpty() && delayedBusy((replacing || seeking) && awaiting))
                        TvLoadingLabel(if (replacing) "正在刷新收藏" else "正在定位收藏")
                    else Text(card?.title.orEmpty(), style = MediaType.action, color = colors.secondary,
                        textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (card != null) {
                    val first = controls.focusRequester(primary)
                    if (card.canPlay) {
                        val label = if (card.progress != null) "继续播放" else "播放"
                        val play = { track(index); onPlay(card.id) }
                        if (layout.contentWidth >= 600.dp * LocalDensity.current.fontScale) {
                            MediaAction(label, play, first, icon = Art.drawable.fileway_ic_play_filled, primary = true)
                        } else MediaIconAction(label, play, Art.drawable.fileway_ic_play_filled, first)
                    }
                    MediaAction("详情", { track(index); onOpen(card.id) },
                        if (card.canPlay) controls else first, icon = Art.drawable.fileway_ic_info)
                }
                MediaIconAction("刷新影视收藏", {
                    header.requestFocus()
                    refreshingAnchor = picked != null
                    refresh()
                }, Art.drawable.fileway_ic_refresh, controls, enabled = !loading)
            } else {
                Text("最近观看", Modifier.weight(1f), style = MediaType.pageTitle)
                MediaQuietAction("继续观看", retry, current, selected = true)
                MediaQuietAction("文件记录", fileMode, controls)
            }
        }
        Spacer(Modifier.height(if (favorites) TvFavoriteGrid.spacing else 12.dp))
        if (awaiting && records.isEmpty()) return@Column
        if (!favorites && error != null) MediaStatus(error, retry, compact = card != null)
        if (records.isEmpty()) {
            if (favorites && (error != null || more != null)) {
                MediaPageTail("正在加载收藏", error, loading, stopped, retry, more, { header.requestFocus() },
                    Modifier.padding(vertical = TvFavoriteGrid.inset))
                return@Column
            }
            if (error == null) Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
                Text(if (favorites) "还没有收藏的作品" else "暂时没有可以续播的作品", style = MediaType.sectionTitle)
                MediaAction("浏览片库", ribbon.showLibrary, primary = true)
            }
            return@Column
        }
        LazyVerticalGrid(GridCells.Fixed(columns), state = grid, verticalArrangement = Arrangement.spacedBy(TvFavoriteGrid.rowGap),
            horizontalArrangement = Arrangement.spacedBy(gap),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = TvFavoriteGrid.inset.coerceAtLeast(12.dp)),
            modifier = Modifier.weight(1f).fillMaxWidth().focusGroup()) {
            itemsIndexed(records, key = { i, _ -> identifiers[i] }, contentType = { _, _ -> kind }) { i, item ->
                val id = identifiers[i]
                val history = if (favorites) null else resume[i]
                val keys = if (!favorites) Modifier else mounted.vertical(i, columns, records.size) { identifiers[it] }.tvRemoteKeys { event ->
                    val key = event.nativeKeyEvent
                    when (key.keyCode) {
                        KeyEvent.KEYCODE_MENU -> {
                            if (key.repeatCount == 0) {
                                track(i)
                                if (card == null) header.requestFocus() else primary.requestFocus()
                            }
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                            if (key.repeatCount == 0 && item.canPlay) { track(i); onPlay(item.id) }
                            true
                        }
                        KeyEvent.KEYCODE_INFO -> {
                            if (key.repeatCount == 0) { track(i); onOpen(item.id) }
                            true
                        }
                        else -> false
                    }
                }
                CinemaTile(item, imageLoader, width, history, library = favorites, picked = index == i,
                    modifier = mounted.anchor(id)
                        .focusProperties { if (i < columns) up = header }
                        .onFocusChanged {
                            if (it.isFocused && active && !returnToGrid && (request == null || userMoved)) track(i)
                        }.then(keys)) {
                    track(i)
                    if (history != null && !history.removing && item.canPlay) onResume(id) else onOpen(item.id)
                }
            }
            if (favorites && !((replacing || seeking) && awaiting) && (more != null || loading || error != null)) item(
                key = "favorite-tail", contentType = "favorite-tail", span = { GridItemSpan(maxLineSpan) }
            ) {
                MediaPageTail("正在加载收藏", error, loading, stopped, retry, more, {
                    if (!mounted.restore()) header.requestFocus()
                }, Modifier.fillMaxWidth())
            } else if (!favorites && more != null) item(key = "more", contentType = "more") {
                MediaQuietAction(if (loading) "加载中…" else "更多", more, enabled = !loading)
            }
        }
    }
}
