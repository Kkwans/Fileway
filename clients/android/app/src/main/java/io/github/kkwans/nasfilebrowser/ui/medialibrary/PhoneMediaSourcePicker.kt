package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.MediaCatalogVariant
import io.github.kkwans.nasfilebrowser.ui.FileOperationSheet
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState

internal data class PhoneMediaSourceSelection(val itemId: String, val selectedId: String? = null, val playOnConfirm: Boolean = false) {
    fun select(sourceId: String, available: Boolean): PhoneMediaSourceSelection =
        copy(selectedId = sourceId.takeIf { available })

    fun confirm(sourceId: String, expectedItemId: String, expectedRevision: String, revision: String): String? =
        selectedId?.takeIf { it == sourceId && itemId == expectedItemId && expectedRevision == revision }
}

internal data class PhoneMediaPlaybackSource(val id: String, val available: Boolean, val isDefault: Boolean)

/** An explicit server default wins; otherwise prefer the highest known resolution among available files. */
internal fun phoneMediaBestSource(sources: List<MediaCatalogVariant>, hasMore: Boolean = false): MediaCatalogVariant? {
    if (hasMore) return null
    fun height(value: String?): Int {
        val text = value.orEmpty().lowercase()
        Regex("(\\d{3,4})[pP]").find(text)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("(\\d{3,5})[x×](\\d{3,5})").find(text)?.let { return minOf(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
        return when { "8k" in text -> 4320; "4k" in text -> 2160; "2k" in text -> 1440; else -> 0 }
    }
    return sources.filter { it.available }.sortedWith(compareByDescending<MediaCatalogVariant> { it.isDefault }
        .thenByDescending { height(it.resolution) }.thenByDescending { it.size }
        .thenBy { "${it.editionId}/${it.variantId}/${it.bindingId}" }).firstOrNull()
}

internal fun phoneMediaResolvedSource(sources: List<MediaCatalogVariant>, selectedId: String?, currentId: String? = null,
    hasMore: Boolean = false): MediaCatalogVariant? = sources.firstOrNull { it.available && variantKey(it) == selectedId }
    ?: sources.firstOrNull { it.available && variantKey(it) == currentId } ?: phoneMediaBestSource(sources, hasMore)

internal fun phoneMediaDirectPlaySource(
    sources: List<PhoneMediaPlaybackSource>,
    currentSourceId: String?,
    hasMore: Boolean = false,
): String? {
    val available = sources.filter { it.available }
    currentSourceId?.let { id -> available.firstOrNull { it.id == id }?.id }?.let { return it }
    return if (!hasMore) available.singleOrNull()?.id else null
}

/** Modal owns its insets and focus domain. Selection changes the source only; the host decides
 * whether to resolve/play after acknowledging the selection. Transcoding is a separate action. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun PhoneMediaSourcePicker(state: PhoneMediaSourcesState,
    onAction: (PhoneMediaAction) -> Unit, onDismiss: () -> Unit) {
    val selectedAvailable = state.entries.any { it.id == state.selectedId && it.available }
    FileOperationSheet("文件源", onDismiss, footer = {
        Button(onClick = { state.selectedId?.let { onAction(PhoneMediaAction.ConfirmSource(it, state.revision)) } },
            enabled = selectedAvailable && !state.busy && !state.loading,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) {
            Text(if (state.busy) "正在恢复片源…" else if (state.playOnConfirm) "播放此版本" else "使用所选片源", style = PhoneMediaType.action)
        }
    }) {
        if (state.title.isNotBlank()) Text(state.title, style = PhoneMediaType.itemTitle, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
        val listState = key(state.itemId) { rememberLazyListState() }
        val currentOnAction by rememberUpdatedState(onAction)
        LaunchedEffect(listState, state.itemId, state.hasMore, state.loading, state.busy, state.problem) {
            if (!state.hasMore || state.loading || state.busy || state.problem != null) return@LaunchedEffect
            snapshotFlow {
                (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) to listState.layoutInfo.totalItemsCount
            }.collect { (lastVisible, itemCount) ->
                if (phoneMediaShouldLoadMore(lastVisible, itemCount, hasMore = true, loading = false, problem = false)) {
                    currentOnAction(PhoneMediaAction.LoadMore("sources"))
                }
            }
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f, fill = false).selectableGroup(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.problem?.takeIf { state.entries.isEmpty() }?.let { problem -> item(key = "problem") {
                MediaProblemCard(problem, { onAction(PhoneMediaAction.Retry("sources")) })
            } }
            if (state.loading && state.entries.isEmpty()) item(key = "loading") { PhoneDetailLoading("正在加载片源") }
            if (state.busy) item(key = "resolving") { PhoneDetailLoading("正在恢复片源") }
            if (state.entries.isEmpty() && !state.loading && state.problem == null && !state.hasMore) item(key = "empty") {
                FilewayEmptyState(R.drawable.ic_video, "暂无可用片源", "片源可能尚未完成扫描，或你已失去访问权限。")
            }
            state.entries.groupBy { it.editionId }.forEach { (editionId, sources) ->
                item(key = "edition/$editionId") {
                    Text(sources.first().edition, Modifier.padding(top = 8.dp, bottom = 4.dp), style = PhoneMediaType.itemTitle)
                }
                items(sources, key = { "source/${it.id}" }) { source ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val selected = source.id == state.selectedId
                        val enabled = source.available && !state.busy
                        val title = source.specifications.ifBlank { source.name.ifBlank { source.edition } }
                        val subtitle = listOfNotNull(source.library, source.name, source.audio, "当前播放".takeIf { source.current })
                            .filter { it.isNotBlank() && it != title }.distinct().joinToString(" · ")
                        Surface(shape = RoundedCornerShape(9.dp), color = if (selected)
                            MaterialTheme.colorScheme.primary.copy(alpha = .09f) else MaterialTheme.colorScheme.surface.copy(alpha = .28f)) {
                            Row(Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, role = Role.RadioButton) {
                                onAction(PhoneMediaAction.SelectSource(source.id, state.revision))
                            }.heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(title, style = PhoneMediaType.itemTitle,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .5f))
                                    if (subtitle.isNotBlank()) Text(subtitle, style = PhoneMediaType.secondary,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    source.unavailableReason?.takeIf(String::isNotBlank)?.let { reason ->
                                        Text(reason, style = PhoneMediaType.secondary, color = MaterialTheme.colorScheme.error)
                                    }
                                }
                                RadioButton(selected = selected, onClick = null, enabled = enabled, modifier = Modifier.size(24.dp))
                            }
                        }
                        if (!source.available && source.recoveryLabel != null) TextButton(
                            onClick = { onAction(PhoneMediaAction.RecoverSource(source.id)) }, enabled = !state.busy,
                            modifier = Modifier.heightIn(min = 48.dp)) { Text(source.recoveryLabel, style = PhoneMediaType.action) }
                    }
                }
            }
            state.problem?.takeIf { state.entries.isNotEmpty() }?.let { problem -> item(key = "tail-problem") {
                MediaProblemCard(problem, { onAction(PhoneMediaAction.Retry("sources")) })
            } }
            if (state.loading && state.entries.isNotEmpty()) item(key = "loading-more") {
                PhoneDetailLoading("正在加载更多片源")
            }
            if (state.hasMore && !state.loading && state.problem == null) item(key = "more") {
                TextButton(onClick = { onAction(PhoneMediaAction.LoadMore("sources")) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("加载更多", style = PhoneMediaType.action) }
            }
        }
    }
}
