package io.github.kkwans.fileway.tv.medialibrary

import android.view.KeyEvent
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.*
import kotlin.math.ceil

internal object TvFavoriteGrid {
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
) {
    val layout = LocalTvLayout.current
    val ribbon = LocalTvRibbon.current
    val binding = LocalTvMediaFocusBinding.current
    val colors = LocalMediaColors.current
    val kind = if (favorites) "favorite" else "history"
    val records = if (favorites) cards else resume.map { it.item }
    val identifiers = if (favorites) cards.map { it.id } else resume.map { it.id }
    val request = binding?.targetId?.takeIf { binding.targetOrigin == kind }
    val grid = rememberLazyGridState()
    val header = remember { FocusRequester() }
    val primary = remember { FocusRequester() }
    val mounted = remember(kind) { mutableMapOf<String, FocusRequester>() }
    var picked by rememberSaveable(kind) { mutableStateOf<String?>(null) }
    var lastIndex by rememberSaveable(kind) { mutableIntStateOf(0) }
    var returnToGrid by remember { mutableStateOf(false) }
    val index = identifiers.indexOf(request?.takeUnless { it == "catalog" } ?: picked).takeIf { it >= 0 }
        ?: lastIndex.coerceIn(0, records.lastIndex.coerceAtLeast(0))
    val card = records.getOrNull(index)
    val active = LocalTvInteractive.current && ribbon.bodyActive && LocalWindowInfo.current.isWindowFocused
    val columns = if (favorites) TvFavoriteGrid.columns(layout, LocalDensity.current.fontScale)
        else if (layout.contentWidth > 690.dp) 4 else 3
    val gap = if (favorites) TvFavoriteGrid.gap else MediaLayout.itemGap
    val width = (layout.contentWidth - gap * (columns - 1)) / columns
    fun track(i: Int) {
        val id = identifiers.getOrNull(i) ?: return
        picked = id
        lastIndex = i
        binding?.onOpen?.invoke(id, kind)
    }
    val currentMore by rememberUpdatedState(more)
    LaunchedEffect(grid, loading, more != null, error, identifiers.size, columns) {
        if (loading || more == null || error != null) return@LaunchedEffect
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { if (it >= 0 && it >= identifiers.size - columns) currentMore?.invoke() }
    }
    val missing = picked != null && picked !in identifiers
    LaunchedEffect(active, request, returnToGrid, index, card?.id, missing, loading) {
        if (!active || request == "catalog" && !returnToGrid) return@LaunchedEffect
        if (request == null && !returnToGrid && !missing) return@LaunchedEffect
        if (card == null) {
            if (!loading && header.requestFocus()) {
                if (request != null) binding?.onRestored?.invoke()
                binding?.onOpen?.invoke("catalog", kind)
                picked = null
                returnToGrid = false
            }
            return@LaunchedEffect
        }
        val id = identifiers[index]
        if (grid.layoutInfo.visibleItemsInfo.none { it.key == id }) grid.scrollToItem(index)
        var acquired = mounted[id]?.requestFocus() == true
        if (!acquired) {
            withFrameNanos { }
            acquired = mounted[id]?.requestFocus() == true
        }
        if (acquired) {
            if (request != null) binding?.onRestored?.invoke()
            track(index)
        } else if (header.requestFocus()) {
            if (request != null) binding?.onRestored?.invoke()
            binding?.onOpen?.invoke("catalog", kind)
        }
        returnToGrid = false
    }
    if (loading && records.isEmpty()) {
        TvLoadingSkeleton(if (favorites) TvSkeleton.MEDIA_FAVORITES else TvSkeleton.HISTORY)
    }
    Column(Modifier.fillMaxSize().padding(layout.horizontal, layout.contentTop, layout.horizontal, layout.vertical)) {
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
                    if (card != null) returnToGrid = true else if (!loading) retry()
                }, current, icon = Art.drawable.fileway_ic_movie, selected = true)
                MediaQuietAction("文件收藏", fileMode, controls, icon = Art.drawable.fileway_ic_folder)
                Text(card?.title.orEmpty(), Modifier.weight(1f).padding(horizontal = 8.dp),
                    style = MediaType.action, color = colors.secondary, textAlign = TextAlign.End,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (card != null) {
                    val first = controls.focusRequester(primary)
                    if (card.canPlay) {
                        val label = if (card.progress != null) "继续播放" else "播放"
                        val play = { track(index); onPlay(card.id) }
                        if (layout.contentWidth >= 600.dp * LocalDensity.current.fontScale) {
                            MediaAction(label, play, first, icon = Art.drawable.fileway_ic_play_filled, primary = true)
                        } else MediaIconAction(label, play, Art.drawable.fileway_ic_play_filled, first)
                    }
                    MediaIconAction("作品详情", { track(index); onOpen(card.id) }, Art.drawable.fileway_ic_info,
                        if (card.canPlay) controls else first)
                }
                MediaIconAction("刷新影视收藏", retry, Art.drawable.fileway_ic_refresh, controls, enabled = !loading)
            } else {
                Text("最近观看", Modifier.weight(1f), style = MediaType.pageTitle)
                MediaQuietAction("继续观看", retry, current, selected = true)
                MediaQuietAction("文件记录", fileMode, controls)
            }
        }
        Spacer(Modifier.height(if (favorites) TvFavoriteGrid.spacing else 12.dp))
        if (loading && records.isEmpty()) return@Column
        if (error != null) MediaStatus(error, retry, compact = card != null)
        if (card == null) {
            if (error == null) Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
                Text(if (favorites) "还没有收藏的作品" else "暂时没有可以续播的作品", style = MediaType.sectionTitle)
                MediaAction("浏览片库", ribbon.showLibrary, primary = true)
            }
            return@Column
        }
        LazyVerticalGrid(GridCells.Fixed(columns), state = grid, verticalArrangement = Arrangement.spacedBy(TvFavoriteGrid.rowGap),
            horizontalArrangement = Arrangement.spacedBy(gap), contentPadding = PaddingValues(vertical = TvFavoriteGrid.inset),
            modifier = Modifier.weight(1f).fillMaxWidth()) {
            itemsIndexed(records, key = { i, _ -> identifiers[i] }, contentType = { _, _ -> kind }) { i, item ->
                val id = identifiers[i]
                val history = if (favorites) null else resume[i]
                val requester = remember(id) { FocusRequester() }
                DisposableEffect(id, requester) {
                    mounted[id] = requester
                    onDispose { if (mounted[id] === requester) mounted.remove(id) }
                }
                val keys = if (!favorites) Modifier else Modifier.tvRemoteKeys { event ->
                    val key = event.nativeKeyEvent
                    when (key.keyCode) {
                        KeyEvent.KEYCODE_MENU -> {
                            if (key.repeatCount == 0) { track(i); primary.requestFocus() }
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
                    modifier = Modifier.focusRequester(requester)
                        .focusProperties { if (i < columns) up = header }
                        .onFocusChanged {
                            if (it.isFocused && active && !returnToGrid && request == null) track(i)
                        }.then(keys)) {
                    track(i)
                    if (history != null && !history.removing && item.canPlay) onResume(id) else onOpen(item.id)
                }
            }
            if (more != null) item(key = "more", contentType = "more") {
                MediaQuietAction(if (loading) "加载中…" else "更多", more, enabled = !loading)
            }
        }
    }
}
