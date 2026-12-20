package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.LocalTvInteractive
import io.github.kkwans.fileway.tv.TvLoadingLabel
import io.github.kkwans.fileway.tv.delayedBusy
import kotlinx.coroutines.flow.first

/** One demand per response, even when the next page changes only the cursor. */
@Composable
internal fun MediaPageDemand(
    owner: Any, version: Int, loading: Boolean, error: String?, paused: Boolean,
    more: (() -> Unit)?, nearEnd: () -> Boolean,
) {
    val latest by rememberUpdatedState(more)
    val ready by rememberUpdatedState(nearEnd)
    if (more != null && !loading && !paused && error == null &&
        LocalTvInteractive.current && LocalWindowInfo.current.isWindowFocused) {
        LaunchedEffect(owner, version) {
            snapshotFlow { ready() }.first { it }
            latest?.invoke()
        }
    }
}

@Composable
internal fun SeasonDemand(state: TvMediaDetailState, list: LazyListState, more: (() -> Unit)?) {
    MediaPageDemand(list, state.seasonsPageVersion, state.seasonsLoading, state.seasonsError,
        state.seasonsPaused, more) {
        state.selectedSeasonId == null || list.nearMediaEnd()
    }
}

internal fun LazyListState.nearMediaEnd() = tvMediaShouldLoadMore(
    layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1, layoutInfo.totalItemsCount, true, false, null)

/** Only mounted actions are retained. Leave the tail before it becomes a loading label. */
internal class MediaPageFocus {
    private val mounted = mutableMapOf<String, FocusRequester>()
    private var last: String? = null
    private var focused: FocusRequester? = null
    private var clippedFrom: String? = null
    private var clippedTo: String? = null

    fun restore(): Boolean = mounted[last]?.requestFocus() == true

    @Composable
    fun anchor(id: String): Modifier {
        val requester = remember(this, id) { FocusRequester() }
        DisposableEffect(this, id, requester) {
            mounted[id] = requester
            onDispose {
                if (focused === requester) focused = null
                if (mounted[id] === requester) mounted.remove(id)
            }
        }
        return Modifier.focusRequester(requester).onFocusChanged {
            if (it.isFocused) {
                focused = requester
                last = id
                if (id != clippedTo) clippedFrom = null
            } else if (focused === requester) focused = null
        }
    }

    fun focus(id: String): Boolean = mounted[id]?.requestFocus() == true

    fun owns(id: String): Boolean = focused != null && mounted[id] === focused

    // Let Compose scroll normally except where a short row would skip straight to the footer.
    fun vertical(index: Int, columns: Int, count: Int, idAt: (Int) -> String): Modifier =
        Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionDown -> {
                    val next = cinemaGridNeighbor(index, count, columns, columns)
                    if (next == index || next == index + columns) return@onPreviewKeyEvent false
                    clippedFrom = idAt(index)
                    clippedTo = idAt(next)
                    focus(idAt(next))
                }
                Key.DirectionUp -> {
                    val from = clippedFrom
                    clippedFrom = null
                    from != null && idAt(index) == clippedTo && focus(from)
                }
                Key.DirectionLeft, Key.DirectionRight -> { clippedFrom = null; false }
                else -> false
            }
        }
}

@Composable
internal fun MediaPageTail(
    message: String, error: String?, loading: Boolean, paused: Boolean,
    retry: (() -> Unit)?, more: (() -> Unit)?, leave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (loading || error == null && !paused) {
        Box(modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
            if (delayedBusy(true)) TvLoadingLabel(message)
        }
        return
    }
    Column(modifier.heightIn(min = 48.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when {
            error != null -> {
                Text(error, style = MediaType.secondary, color = LocalMediaColors.current.text)
                if (retry != null) MediaAction("重试", { leave(); retry() }, icon = Art.drawable.fileway_ic_refresh)
            }
            more != null -> MediaAction("继续加载", { leave(); more() })
        }
    }
}
