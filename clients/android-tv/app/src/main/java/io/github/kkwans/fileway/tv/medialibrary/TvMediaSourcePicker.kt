package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.basicMarquee
import coil3.ImageLoader
import io.github.kkwans.fileway.tv.LocalTvLayout
import io.github.kkwans.fileway.tv.LocalTvMotion
import io.github.kkwans.fileway.tv.TvLoadingLabel
import io.github.kkwans.fileway.tv.delayedBusy
import io.github.kkwans.fileway.tv.tvTextStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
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
    val confirm = remember { FocusRequester() }
    var sendFocus by remember(state.scopeKey, state.itemId) { mutableStateOf(false) }
    val ready = selectedSource != null && !state.applying && !state.loading
    val listState = key(state.scopeKey, state.itemId, edition?.id) { rememberLazyListState() }
    val currentOnMore by rememberUpdatedState(onMore)
    LaunchedEffect(listState, state.loading, state.applying, state.error, onMore != null, edition?.sources?.size) {
        if (onMore == null || state.loading || state.applying || state.error != null) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == "more" } }.collect { visible ->
            if (visible) currentOnMore?.invoke()
        }
    }
    val interactive = LocalTvInteractive.current
    val layout = LocalTvLayout.current
    val split = layout.contentWidth >= 645.dp && layout.height - layout.vertical * 2 >= 372.dp
    val enlarged = LocalDensity.current.fontScale > 1.06f
    val sources = edition?.sources.orEmpty()
    val first = remember { FocusRequester() }
    val preferred = selectedSource ?: sources.firstOrNull { it.available }
    var moved by remember(state.scopeKey, state.itemId) { mutableStateOf(false) }
    var inspectedId by remember(state.scopeKey, state.itemId, edition?.id) { mutableStateOf<String?>(null) }
    var detailsId by remember(state.scopeKey, state.itemId, edition?.id) { mutableStateOf<String?>(null) }
    val preview = sources.firstOrNull { it.id == inspectedId } ?: preferred ?: sources.firstOrNull()
    val openDetails = { detailsId = preview?.id }
    val actions = Modifier.onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown) moved = true
        false
    }.pointerInput(state.scopeKey, state.itemId) {
        awaitPointerEventScope {
            while (true) {
                if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }) moved = true
            }
        }
    }
    TvMediaPopup("选择片源", 730.dp, onDismiss, actions, initialFocus = first.takeIf { preferred != null },
        closeLabel = "关闭片源选择") {
        // Initial focus is a preview only. A late page never moves focus after any manual input.
        LaunchedEffect(preferred?.id, listState, state.applying, interactive, moved) {
            if (preferred == null || moved || !interactive || state.applying) return@LaunchedEffect
            val index = sources.indexOfFirst { it.id == preferred.id }
            if (index < 0) return@LaunchedEffect
            if (index > 0) listState.scrollToItem(index)
            withFrameNanos { }
            if (!moved && runCatching { first.requestFocus() }.getOrDefault(false)) moved = true
        }
        LaunchedEffect(sendFocus, ready, interactive) {
            if (sendFocus && interactive && ready) {
                withFrameNanos { }
                confirm.requestFocus()
            }
            sendFocus = false
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            if (split) {
                Column(Modifier.fillMaxWidth(.405f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                    if (imageLoader != null && artwork != null) MediaArtwork(artwork, imageLoader,
                        Modifier.weight(1f, fill = false).fillMaxWidth().aspectRatio(16f / 9f).clip(MediaLayout.shape),
                        decorative = true)
                    Text(state.title, style = MediaType.sectionTitle, color = colors.text, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    val summary = listOfNotNull(edition?.title, edition?.runtimeLabel, selectedSource?.qualityLabel)
                        .filter(String::isNotBlank).distinct().joinToString(" · ")
                    if (summary.isNotEmpty()) Text(summary, style = MediaType.itemTitle, color = colors.accent,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(state.confirmHint, style = MediaType.secondary, color = colors.secondary)
                    if (preview != null) MediaQuietAction("片源详情", openDetails, Modifier.offset(x = (-9).dp),
                        icon = Art.drawable.fileway_ic_info)
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!split) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(state.title, style = MediaType.itemTitle, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(state.confirmHint, style = MediaType.secondary, color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (preview != null) MediaIconAction("片源详情", openDetails, Art.drawable.fileway_ic_info)
                }
                if (state.editions.size > 1 || edition == null && state.editions.isNotEmpty()) {
                    val editionList = rememberLazyListState(
                        state.editions.indexOfFirst { it.id == edition?.id }.coerceAtLeast(0))
                    LazyRow(Modifier.fillMaxWidth().focusGroup(), state = editionList, verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        items(state.editions, key = { it.id }, contentType = { "edition" }) { choice ->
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
                } else if (!split && edition != null) {
                    Text(edition.title, style = MediaType.itemTitle, color = colors.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth().focusGroup(),
                    contentPadding = PaddingValues(4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(sources, key = { "source/${it.id}" }, contentType = { "source" }) { source ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            val staged = source.id == selectedSource?.id
                            MediaSourceRow(source, current = source.id == state.currentSourceId,
                                selected = staged, applying = state.applying, enlarged = enlarged,
                                onSelect = {
                                    editionId = edition?.id
                                    selectedSourceId = source.id
                                    inspectedId = source.id
                                    sendFocus = true
                                }, onRecover = onRecover?.let { { it(source.id) } },
                                modifier = Modifier.weight(1f)
                                    .then(if (source.id == preferred?.id) Modifier.focusRequester(first) else Modifier)
                                    .onFocusChanged { if (it.hasFocus) inspectedId = source.id })
                            if (source.available && onDownload != null) MediaIconAction("下载此版本 · ${source.locationLabel}", {
                                edition?.id?.let { onDownload(it, source.id) }
                            }, Art.drawable.fileway_ic_download, enabled = !state.applying)
                        }
                    }
                    if (state.loading && sources.isEmpty()) item("loading", contentType = "loading") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            repeat(3) { index ->
                                Box(Modifier.fillMaxWidth().height(70.dp).background(colors.raised.copy(alpha = .6f), MediaLayout.shape),
                                    contentAlignment = Alignment.Center) {
                                    if (index == 0 && delayedBusy(true)) TvLoadingLabel("正在读取片源")
                                }
                            }
                        }
                    }
                    if (state.error != null) item("error", contentType = "status") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(state.error, style = MediaType.body, color = colors.secondary)
                            if (onRetry != null) MediaAction("重试", onRetry, icon = Art.drawable.fileway_ic_refresh)
                        }
                    }
                    if (state.loading && sources.isNotEmpty()) item("loading-more", contentType = "loading") {
                        if (delayedBusy(true)) TvLoadingLabel("正在加载更多片源")
                    }
                    if (onMore != null && state.error == null && !state.loading && !state.applying)
                        item("more", contentType = "action") { MediaAction("加载更多片源", onMore) }
                    if (!state.loading && state.error == null && sources.isEmpty() && onMore == null)
                        item("empty", contentType = "status") {
                            Text(if (editionId != null && edition == null) "所选版本已失效，请重新选择。" else "当前没有可访问的片源。",
                                style = MediaType.body, color = colors.secondary)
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
    val inspected = detailsId?.let { id -> sources.firstOrNull { it.id == id } }
    if (inspected != null) {
        val entries = listOfNotNull(state.title, edition?.title, inspected.locationLabel, inspected.fileName,
            inspected.qualityLabel, inspected.detailLabel, inspected.unavailableReason).filter(String::isNotBlank).distinct()
        TvMediaTextPopup("片源详情", entries) { detailsId = null }
    }
}

internal fun TvMediaSource.sourceTitle(): String = qualityLabel?.takeIf(String::isNotBlank)
    ?: locationLabel.takeIf(String::isNotBlank)
    ?: fileName?.takeIf(String::isNotBlank)
    ?: when (kind) {
        TvMediaSourceKind.SERVER -> "服务器片源"
        TvMediaSourceKind.CLOUD -> "云端片源"
        TvMediaSourceKind.NETWORK -> "网络片源"
    }

internal fun TvMediaSource.sourceSubtitle(title: String): String =
    listOfNotNull(locationLabel, fileName).filter { it.isNotBlank() && it != title }.distinct().joinToString(" · ")

@Composable
private fun MediaSourceRow(
    source: TvMediaSource, current: Boolean, selected: Boolean, applying: Boolean, enlarged: Boolean,
    onSelect: () -> Unit, onRecover: (() -> Unit)?, modifier: Modifier,
) {
    val colors = LocalMediaColors.current
    val motion = LocalTvMotion.current
    val title = source.sourceTitle()
    val subtitle = source.sourceSubtitle(title)
    val detail = source.detailLabel?.takeIf { it.isNotBlank() && it != title }
    val reason = if (source.available) null else source.unavailableReason?.takeIf(String::isNotBlank) ?: "此片源暂不可用"
    var focused by remember { mutableStateOf(false) }
    val marquee = if (focused && !motion.reduced) Modifier.basicMarquee() else Modifier
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MediaSurface(onSelect, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics {
            contentDescription = listOfNotNull(title, subtitle, detail, reason, "当前片源".takeIf { current })
                .filter(String::isNotBlank).joinToString("，")
        }, enabled = source.available && !applying, selected = selected,
            container = colors.surface) {
            Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                val outline = if (selected) colors.accent else colors.secondary.copy(alpha = .65f)
                Box(Modifier.size(19.dp).border(1.5.dp, outline, CircleShape)
                    .background(if (selected) colors.accent else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center) {
                    if (selected) Icon(painterResource(Art.drawable.fileway_ic_check), null,
                        Modifier.size(16.dp), tint = colors.onAccent)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(title, Modifier.weight(1f, fill = false).then(marquee), style = tvTextStyle(17, 24),
                                color = if (source.available) colors.text else colors.secondary, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            if (current) Text("当前", style = MediaType.badge, color = colors.accent)
                        }
                        if (!enlarged && detail != null) Text(detail, style = MediaType.secondary, color = colors.secondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val meta = if (!enlarged || detail == null) subtitle
                        else listOf(detail, subtitle).filter(String::isNotBlank).joinToString(" · ")
                    if (meta.isNotBlank()) Text(meta, Modifier.fillMaxWidth().then(marquee), style = MediaType.secondary,
                        color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (reason != null) Text(reason, style = MediaType.secondary, color = colors.secondary)
                }
            }
        }
        if (!source.available && source.recoveryLabel != null && onRecover != null) MediaAction(source.recoveryLabel,
            onRecover, Modifier.align(Alignment.End), enabled = !applying, icon = Art.drawable.fileway_ic_refresh)
    }
}
