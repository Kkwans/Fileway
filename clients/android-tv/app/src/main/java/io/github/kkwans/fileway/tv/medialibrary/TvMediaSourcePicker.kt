package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Brush
import coil3.ImageLoader
import io.github.kkwans.fileway.tv.LocalTvLayout
import io.github.kkwans.fileway.tv.TvRibbonColors
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaShape
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaSpace
import io.github.kkwans.fileway.tv.TvRemoteDialogKeys
import io.github.kkwans.fileway.tv.LocalTvInteractive
import io.github.kkwans.fileway.design.R as Art

/** A separate Dialog window traps focus/input, including the existing phone remote gateway.
 * Selection is local until confirmation; no source switch or playback happens during focus movement. */
@Composable
fun TvMediaSourcePicker(
    state: TvMediaSourcePickerState,
    onDismiss: () -> Unit,
    onConfirm: (editionId: String, sourceId: String) -> Unit,
    onRecover: ((sourceId: String) -> Unit)? = null,
    onDownload: ((editionId: String, sourceId: String) -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    artwork: TvMediaArtwork? = null,
    imageLoader: ImageLoader? = null,
) {
    val colors = LocalMediaColors.current
    val initialEdition = state.editions.firstOrNull { edition -> edition.sources.any { it.id == state.initialSourceId } }
        ?: state.editions.firstOrNull()
    var editionId by rememberSaveable(state.scopeKey, state.itemId) { mutableStateOf(initialEdition?.id) }
    // Current playback may change remotely while this panel is open. That updates
    // the Current badge, never the user's draft selection or the confirm target.
    var selectedSourceId by rememberSaveable(state.scopeKey, state.itemId) { mutableStateOf(state.initialSourceId) }
    // A removed edition is not interchangeable with the first remaining cut.
    val edition = if (editionId == null) initialEdition else state.editions.firstOrNull { it.id == editionId }
    LaunchedEffect(state.scopeKey, state.itemId, initialEdition?.id, state.initialSourceId) {
        if (editionId == null && initialEdition != null) {
            editionId = initialEdition.id
            selectedSourceId = state.initialSourceId
        }
    }
    val selectedSource = edition?.sources?.firstOrNull { it.id == selectedSourceId && it.available }
    val closeFocus = remember { FocusRequester() }
    val confirm = remember { FocusRequester() }
    var sendFocus by remember(state.scopeKey, state.itemId) { mutableStateOf(false) }
    val ready = selectedSource != null && !state.applying && !state.loading
    val listState = key(state.scopeKey, state.itemId, edition?.id) { rememberLazyListState() }
    val currentOnMore by rememberUpdatedState(onMore)
    LaunchedEffect(listState, state.loading, state.applying, state.error, onMore != null) {
        if (onMore == null || state.loading || state.applying || state.error != null) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == "more" } }.collect { visible ->
            if (visible) currentOnMore?.invoke()
        }
    }
    val interactive = LocalTvInteractive.current
    Dialog(onDismissRequest = { if (interactive) onDismiss() }, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        if (interactive) TvRemoteDialogKeys(onDismiss)
        LaunchedEffect(state.scopeKey, state.itemId, interactive) {
            if (!interactive) return@LaunchedEffect
            withFrameNanos { }
            closeFocus.requestFocus()
        }
        LaunchedEffect(sendFocus, ready, interactive) {
            if (sendFocus && interactive && ready) {
                withFrameNanos { }
                confirm.requestFocus()
                sendFocus = false
            } else if (sendFocus) sendFocus = false
        }
        val safe = LocalTvLayout.current
        BoxWithConstraints(Modifier.fillMaxSize().background(Color(0x9903090C))
            .padding(horizontal = safe.horizontal, vertical = safe.vertical), contentAlignment = Alignment.Center) {
            val split = maxWidth >= 645.dp && maxHeight >= 340.dp
            val inset = if (split) 30.dp else 14.dp
            Column(Modifier.widthIn(max = 730.dp).fillMaxWidth().heightIn(max = 452.dp)
                .clip(RoundedCornerShape(19.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF1A3032), Color(0xFF0A1417), TvRibbonColors.background)))
                .padding(horizontal = inset, vertical = if (split) 18.dp else 6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("选择片源", Modifier.weight(1f), style = MediaType.pageTitle, color = colors.text)
                    MediaIconAction("关闭片源选择", onDismiss, Art.drawable.fileway_ic_close, Modifier.focusRequester(closeFocus))
                }
                Row(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                    if (split) Column(Modifier.fillMaxWidth(.408f).align(Alignment.CenterVertically)
                        .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        if (imageLoader != null && artwork != null) MediaArtwork(artwork, imageLoader,
                            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(MediaLayout.shape))
                        Text(state.title, style = MediaType.sectionTitle, color = colors.text)
                        val summary = listOfNotNull(edition?.title, edition?.runtimeLabel, selectedSource?.qualityLabel)
                            .filter(String::isNotBlank).joinToString(" · ")
                        if (summary.isNotBlank()) Text(summary, style = MediaType.itemTitle, color = colors.accent)
                        Text(state.confirmHint, style = MediaType.secondary, color = colors.secondary)
                        selectedSource?.fileName?.takeIf { it.isNotBlank() && it != state.title }?.let {
                            Text(it, style = MediaType.secondary, color = colors.secondary)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (state.editions.isNotEmpty()) LazyRow(Modifier.fillMaxWidth().focusGroup()) {
                            items(state.editions, key = { it.id }) { choice ->
                                MediaQuietAction(choice.title, {
                                    if (choice.id != edition?.id) {
                                        editionId = choice.id
                                        sendFocus = false
                                        selectedSourceId = state.currentSourceId?.takeIf { id ->
                                            choice.sources.any { it.id == id && it.available }
                                        }
                                    }
                                }, selected = edition?.id == choice.id, enabled = !state.applying)
                            }
                        }
                        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth().focusGroup(),
                            contentPadding = PaddingValues(4.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            if (!split) item(key = "title") {
                                Text(listOfNotNull(state.title, edition?.runtimeLabel, state.confirmHint).joinToString(" · "),
                                    style = MediaType.secondary, color = colors.secondary)
                            }
                            if (state.loading && edition?.sources.isNullOrEmpty()) item(key = "loading") {
                                MediaInlineLoading("正在读取片源…")
                            }
                            if (state.error != null) item(key = "error") {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(state.error, style = MediaType.body, color = colors.secondary)
                                    if (onRetry != null) MediaAction("重试", onRetry, icon = Art.drawable.fileway_ic_refresh)
                                }
                            }
                            items(edition?.sources.orEmpty(), key = { "source:${it.id}" }) { source ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    MediaSourceRow(source, current = source.id == state.currentSourceId,
                                        selected = source.id == selectedSource?.id, applying = state.applying,
                                        onSelect = {
                                            editionId = edition?.id
                                            selectedSourceId = source.id
                                            sendFocus = true
                                        }, onRecover = onRecover?.let { { it(source.id) } }, modifier = Modifier.weight(1f))
                                    if (source.available && onDownload != null) MediaIconAction("下载此版本 · ${source.locationLabel}", {
                                        edition?.id?.let { onDownload(it, source.id) }
                                    }, Art.drawable.fileway_ic_download, enabled = !state.applying)
                                }
                            }
                            if (state.loading && !edition?.sources.isNullOrEmpty()) item(key = "loading-more") {
                                MediaInlineLoading("正在加载更多片源…")
                            }
                            if (onMore != null && state.error == null && !state.loading && !state.applying) item(key = "more") {
                                MediaAction("加载更多片源", onMore)
                            }
                            if (!state.loading && state.error == null && edition?.sources.isNullOrEmpty() && onMore == null) item(key = "empty") {
                                Text("当前没有可访问的片源。", style = MediaType.body, color = colors.secondary)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MediaAction(if (state.applying) "正在准备片源…" else state.confirmLabel, {
                                if (edition != null && selectedSource != null && ready) onConfirm(edition.id, selectedSource.id)
                            }, Modifier.weight(1f).focusRequester(confirm), primary = true, enabled = ready)
                            MediaAction("取消", onDismiss)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceBadge(label: String) {
    val colors = LocalMediaColors.current
    Text(label, Modifier.background(colors.raised, RoundedCornerShape(FilewayMediaShape.badge))
        .padding(horizontal = FilewayMediaSpace.Tv.small, vertical = FilewayMediaSpace.Tv.tiny), style = MediaType.badge, color = colors.text)
}

@Composable
private fun MediaSourceRow(
    source: TvMediaSource, current: Boolean, selected: Boolean, applying: Boolean,
    onSelect: () -> Unit, onRecover: (() -> Unit)?, modifier: Modifier,
) {
    val colors = LocalMediaColors.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MediaSurface(onSelect, Modifier.fillMaxWidth().semantics {
            contentDescription = listOfNotNull(source.locationLabel, source.qualityLabel, source.detailLabel, source.fileName,
                source.unavailableReason, if (current) "当前片源" else null)
                .filter(String::isNotBlank).distinct().joinToString("，")
        }, enabled = source.available && !applying, selected = selected,
            container = if (selected) colors.raised else colors.surface) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(Modifier.size(30.dp).background(colors.raised, RoundedCornerShape(FilewayMediaShape.card)), contentAlignment = Alignment.Center) {
                    Icon(painterResource(when (source.kind) {
                        TvMediaSourceKind.SERVER -> Art.drawable.fileway_ic_server
                        TvMediaSourceKind.CLOUD -> Art.drawable.fileway_ic_storage
                        TvMediaSourceKind.NETWORK -> Art.drawable.fileway_ic_network
                    }), null, Modifier.size(19.dp), tint = colors.secondary)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(source.locationLabel, Modifier.weight(1f), style = MediaType.itemTitle,
                            color = colors.text)
                        if (current) SourceBadge("当前")
                    }
                    val specs = listOfNotNull(source.qualityLabel, source.detailLabel)
                        .filter { it.isNotBlank() && it != source.locationLabel }.distinct().joinToString(" · ")
                    if (specs.isNotBlank()) Text(specs, style = MediaType.itemTitle, color = colors.accent)
                    source.fileName?.takeIf { it.isNotBlank() && it != source.locationLabel }?.let {
                        Text(it, style = MediaType.secondary, color = colors.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (!source.available) Text(source.unavailableReason?.takeIf(String::isNotBlank) ?: "此片源暂不可用",
                        style = MediaType.secondary, color = colors.secondary)
                }
                if (source.available) Box(Modifier.size(24.dp).border(1.5.dp, colors.secondary, CircleShape)
                    .background(if (selected) colors.text else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
                    if (selected) Icon(painterResource(Art.drawable.fileway_ic_check), null, Modifier.size(18.dp), tint = colors.canvas)
                }
            }
        }
        if (!source.available && source.recoveryLabel != null && onRecover != null) MediaAction(source.recoveryLabel,
            onRecover, Modifier.align(Alignment.End), enabled = !applying, icon = Art.drawable.fileway_ic_refresh)
    }
}
