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

private val DolbyVisionRegex = Regex("(?i)(?:^|[^a-z0-9])(dolby[ ._-]?vision|dovi|dv|杜比视界)(?:[^a-z0-9]|$)")
private val HdrRegex = Regex("(?i)(?:^|[^a-z0-9])hdr(?:[^a-z0-9]|$)")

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
    val initialSourceDefault = state.initialSourceId?.takeIf { id ->
        initialEdition?.sources?.any { it.id == id && it.available } == true
    } ?: initialEdition?.sources?.firstOrNull { it.available }?.id
    var selectedSourceId by rememberSaveable(state.scopeKey, state.itemId) { mutableStateOf(initialSourceDefault) }
    // A removed edition is not interchangeable with the first remaining cut.
    val edition = if (editionId == null) initialEdition else state.editions.firstOrNull { it.id == editionId }
    LaunchedEffect(state.scopeKey, state.itemId, initialEdition?.id, state.initialSourceId, initialSourceDefault) {
        if (editionId == null && initialEdition != null) {
            editionId = initialEdition.id
            selectedSourceId = initialSourceDefault
        } else if (selectedSourceId == null && initialSourceDefault != null) {
            selectedSourceId = initialSourceDefault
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
    TvMediaPopup("选择片源", 740.dp, onDismiss, actions, initialFocus = first.takeIf { preferred != null },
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
        Column(Modifier.weight(1f, fill = false).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Compact header strip (no wasted 40%-width empty column when artwork is missing)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (imageLoader != null && artwork != null) {
                    MediaArtwork(artwork, imageLoader,
                        Modifier.width(96.dp).aspectRatio(16f / 9f).clip(MediaLayout.shape),
                        decorative = true)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(state.title, style = MediaType.sectionTitle, color = colors.text, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    val summary = listOfNotNull(edition?.title, edition?.runtimeLabel)
                        .filter(String::isNotBlank).distinct().joinToString(" · ")
                    Text(summary, style = MediaType.secondary, color = colors.secondary, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
                if (preview != null) MediaIconAction("片源详情", openDetails, Art.drawable.fileway_ic_info)
            }
            if (state.editions.size > 1 || edition == null && state.editions.isNotEmpty()) {
                val editionList = rememberLazyListState(
                    state.editions.indexOfFirst { it.id == edition?.id }.coerceAtLeast(0))
                LazyRow(Modifier.fillMaxWidth().focusGroup(), state = editionList, verticalAlignment = Alignment.CenterVertically,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(state.editions, key = { it.id }, contentType = { "edition" }) { choice ->
                        MediaQuietAction(choice.title, {
                            if (choice.id != edition?.id) {
                                editionId = choice.id
                                sendFocus = false
                                selectedSourceId = state.currentSourceId?.takeIf { id ->
                                    choice.sources.any { it.id == id && it.available }
                                } ?: choice.sources.firstOrNull { it.available }?.id
                            }
                        }, selected = edition?.id == choice.id, enabled = !state.applying)
                    }
                }
            }
            LazyColumn(state = listState, modifier = Modifier.weight(1f, fill = false).fillMaxWidth().focusGroup(),
                contentPadding = PaddingValues(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(sources, key = { "source/${it.id}" }, contentType = { "source" }) { source ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        repeat(2) { index ->
                            Box(Modifier.fillMaxWidth().height(72.dp).background(colors.raised.copy(alpha = .6f), MediaLayout.shape),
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
                    MediaLoadingStatus("正在加载更多片源", compact = true)
                }
                if (onMore != null && state.error == null && !state.loading && !state.applying)
                    item("more", contentType = "action") { MediaAction("加载更多片源", onMore) }
                if (!state.loading && state.error == null && sources.isEmpty() && onMore == null)
                    item("empty", contentType = "status") {
                        Text(if (editionId != null && edition == null) "所选版本已失效，请重新选择。" else "当前没有可访问的片源。",
                            style = MediaType.body, color = colors.secondary)
                    }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                MediaAction("取消", onDismiss)
                MediaAction(if (state.applying) "正在准备片源…" else state.confirmLabel, {
                    if (edition != null && selectedSource != null && ready) onConfirm(edition.id, selectedSource.id)
                }, Modifier.focusRequester(confirm), primary = true, enabled = ready)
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
                        Text(source.locationLabel.ifBlank { title },
                            Modifier.weight(1f, fill = false).then(marquee),
                            style = tvTextStyle(15.5f, 21f, androidx.compose.ui.text.font.FontWeight.Medium),
                            color = if (source.available) colors.text else colors.secondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (current) Box(Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp))
                            .background(colors.accent.copy(alpha = .18f))
                            .padding(horizontal = 7.dp, vertical = 2.5.dp)) {
                            Text("当前", style = tvTextStyle(11f, 14f, androidx.compose.ui.text.font.FontWeight.Medium),
                                color = colors.accent)
                        }
                        if (detail != null) {
                            val normalizedSize = Regex("""(\d+(?:\.\d+)?)\s*MiB""", RegexOption.IGNORE_CASE).replace(detail) { m ->
                                val mib = m.groupValues[1].toDoubleOrNull() ?: return@replace m.value
                                if (mib >= 1024) "%.2f GB".format(java.util.Locale.ROOT, mib / 1024.0)
                                else "%.0f MB".format(java.util.Locale.ROOT, mib)
                            }
                            Text(normalizedSize,
                                style = tvTextStyle(13f, 17f, androidx.compose.ui.text.font.FontWeight.Medium).copy(fontFeatureSettings = "tnum"),
                                color = colors.accent.copy(alpha = .92f), maxLines = 1)
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    val specText = listOfNotNull(source.qualityLabel, source.fileName).joinToString(" ")
                    val badges = buildList {
                        when {
                            specText.contains("2160", true) || specText.contains("4K", true) -> add("4K" to Color(0xFF42A5F5))
                            specText.contains("1080", true) -> add("1080P" to Color(0xFF26A69A))
                            specText.contains("720", true) -> add("720P" to Color(0xFF78909C))
                        }
                        when {
                            DolbyVisionRegex.containsMatchIn(specText) ->
                                add("Dolby Vision" to Color(0xFFE5B85C))
                            specText.contains("HDR10+", true) -> add("HDR10+" to Color(0xFFE5B85C))
                            HdrRegex.containsMatchIn(specText) -> add("HDR" to Color(0xFFE5B85C))
                        }
                        when {
                            specText.contains("x265", true) || specText.contains("hevc", true) || specText.contains("h265", true) ->
                                add("HEVC" to Color(0xFF90A4AE))
                            specText.contains("x264", true) || specText.contains("h264", true) || specText.contains("avc", true) ->
                                add("H.264" to Color(0xFF90A4AE))
                        }
                        if (specText.contains("atmos", true)) add("Atmos" to Color(0xFFAB47BC))
                    }.distinctBy { it.first }
                    if (badges.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        badges.forEach { (label, tint) ->
                            Box(Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp))
                                .background(tint.copy(alpha = .18f))
                                .border(.75.dp, tint.copy(alpha = .5f), androidx.compose.foundation.shape.RoundedCornerShape(5.dp))
                                .padding(horizontal = 7.dp, vertical = 2.5.dp)) {
                                Text(label, style = tvTextStyle(11f, 14f, androidx.compose.ui.text.font.FontWeight.SemiBold),
                                    color = tint, maxLines = 1)
                            }
                        }
                    }
                    source.fileName?.takeIf { it.isNotBlank() }?.let { file ->
                        Text(file, Modifier.fillMaxWidth().then(marquee), style = tvTextStyle(12.5f, 17f),
                            color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (reason != null) Text(reason, style = MediaType.secondary, color = colors.secondary)
                }
            }
        }
        if (!source.available && source.recoveryLabel != null && onRecover != null) MediaAction(source.recoveryLabel,
            onRecover, Modifier.align(Alignment.End), enabled = !applying, icon = Art.drawable.fileway_ic_refresh)
    }
}
