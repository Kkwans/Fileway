package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.data.directoryTrail
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable internal fun NasSubtitlePicker(model: ClientModel, movie: ResourceRef, chosen: () -> Unit) {
    val parent = remember(movie) {
        val fromMovie = directoryTrail(movie.path, movie.wirePath).dropLast(1).lastOrNull()
        if (fromMovie != null && fromMovie.path != "/") fromMovie
        else {
            val browserState = model.state.value
            if (browserState.path.isNotBlank() && browserState.path != "/") {
                directoryTrail(browserState.path, browserState.wirePath).lastOrNull()
            } else fromMovie
        }
    }
    var path by remember(movie) { mutableStateOf(parent?.path ?: "/") }
    var wire by remember(movie) { mutableStateOf(parent?.wirePath ?: "/") }
    var files by remember { mutableStateOf<List<ResourceRef>>(emptyList()) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var details by remember { mutableStateOf<ResourceRef?>(null) }
    var selected by remember(movie) { mutableStateOf<String?>(null) }
    var userCancelled by remember(movie) { mutableStateOf(false) }
    var failed by remember(movie) { mutableStateOf<Pair<String, String>?>(null) }
    val progress by model.player.subtitleReadProgress.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(movie, path, wire, attempt) {
        busy = true; error = null; files = emptyList()
        try {
            files = model.subtitleFiles(path, wire)
                .filter { !it.directory || !FileVisibilityRules.isSystemOrHidden(it.name) }
        }
        catch (e: Exception) {
            if (e is CancellationException) throw e
            error = when {
                e is io.github.kkwans.nasfilebrowser.data.ServiceException && e.status in setOf(401, 403) -> "登录状态已失效或无权访问此目录"
                e is io.github.kkwans.nasfilebrowser.data.ServiceException && e.status == 404 -> "目录不存在或已移动"
                e is java.io.IOException -> "网络连接失败，无法读取目录，请重试"
                else -> "目录读取失败，请重试"
            }
        }
        finally { busy = false }
    }
    Column {
        DirectoryBreadcrumbs(path, wire, busy, {
            val previous = directoryTrail(path, wire).dropLast(1).lastOrNull()
            if (previous?.wirePath != null) { path = previous.path; wire = previous.wirePath!! }
        }, { crumb -> if (!busy && crumb.wirePath != null) { path = crumb.path; wire = crumb.wirePath!! } })
        SubtitlePickerList {
            item {
                if (busy && files.isEmpty()) SubtitlePickerNotice("正在加载", loading = true)
                error?.let { SubtitlePickerNotice(it, error = true, actionLabel = "重试") { attempt++ } }
                if (!busy && error == null && files.isEmpty()) SubtitlePickerNotice("这个目录没有支持的字幕文件")
            }
            items(files, key = { it.wirePath.ifEmpty { it.path } }) { file ->
                val key = file.wirePath.ifEmpty { file.path }
                val loading = selected == key
                SubtitlePickerRow(file.name, file.directory, !busy, {
                    if (file.directory) { path = file.path; wire = file.wirePath }
                    else scope.launch {
                        busy = true; error = null; selected = key; failed = null; userCancelled = false
                        try { model.addExternalSubtitle(file); chosen() }
                        catch (e: Exception) {
                            if (e is CancellationException) throw e
                            if (!userCancelled) {
                                val reason = when {
                                    e is io.github.kkwans.nasfilebrowser.data.ServiceException && e.status in setOf(401, 403) -> "登录状态已失效或无权读取此字幕"
                                    e is io.github.kkwans.nasfilebrowser.data.ServiceException && e.status == 404 -> "字幕文件不存在"
                                    e is java.io.IOException -> "网络连接中断，字幕加载失败"
                                    else -> "字幕加载失败"
                                }
                                failed = key to reason
                            }
                        }
                        finally { busy = false; selected = null }
                    }
                }, icon = fileArtworkIcon(file.name, file.directory, file.type), onDetails = { details = file },
                    loading = loading, loadProgress = progress.total?.takeIf { it > 0 && progress.bytes < it }
                        ?.let { progress.bytes.toFloat() / it },
                    onCancel = if (loading) ({ userCancelled = true; model.player.cancelSubtitleReading() }) else null) {
                    val colors = FilewayTheme.colors
                    val failure = failed?.takeIf { it.first == key }?.second
                    if (failure != null) Text("$failure · 点击重试", style = FilewayTheme.text.metadata,
                        color = colors.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        displayModified(file.modified)?.let { modified ->
                            Text(modified, Modifier.weight(1f), style = FilewayTheme.text.metadata,
                                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (!file.directory) Text(readableSize(file.size), style = FilewayTheme.text.metadata,
                            color = colors.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }
    }
    details?.let { FileDetailsDialog(it, model = model, onDismiss = { details = null }) }
}

@Composable internal fun SubtitlePickerList(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable internal fun SubtitlePickerRow(
    name: String,
    directory: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    icon: Int = fileArtworkIcon(name, directory),
    onDetails: (() -> Unit)? = null,
    loading: Boolean = false,
    loadProgress: Float? = null,
    onCancel: (() -> Unit)? = null,
    metadata: (@Composable () -> Unit)? = null,
) {
    val colors = FilewayTheme.colors
    val shape = RoundedCornerShape(12.dp)
    Surface(
        Modifier.fillMaxWidth().clip(shape).clickable(enabled = enabled, role = Role.Button, onClick = onOpen),
        shape = shape,
        color = colors.onSurface.copy(alpha = 0.045f),
        border = androidx.compose.foundation.BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Row(Modifier.heightIn(min = 76.dp).padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).background(colors.surfaceContainer, MaterialTheme.shapes.medium),
                contentAlignment = Alignment.Center) {
                if (loading) {
                    val tint = if (colors.surface.luminance() < .5f) Color.White else colors.primary
                    if (loadProgress != null) CircularProgressIndicator(progress = { loadProgress.coerceIn(0f, .99f) },
                        modifier = Modifier.size(30.dp), color = tint, strokeWidth = 2.dp)
                    else CircularProgressIndicator(Modifier.size(30.dp), color = tint, strokeWidth = 2.dp)
                } else FilewayIcon(icon, null, Modifier.size(28.dp), tint = if (directory) colors.primary else colors.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FileNameText(name, style = FilewayTheme.text.fileName, color = colors.onSurface,
                    maxLines = if (onDetails == null) Int.MAX_VALUE else 2, centered = false, modifier = Modifier.fillMaxWidth())
                metadata?.invoke()
            }
            if (onDetails != null) {
                FilewayIconButton(onClick = onCancel ?: onDetails, enabled = enabled || onCancel != null,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = "文件操作：$name" }) {
                    FilewayIcon(if (onCancel != null) R.drawable.art_close else R.drawable.ic_more_actions,
                        if (onCancel != null) "取消字幕读取" else null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
                }
            } else {
                Spacer(Modifier.width(12.dp))
            }
        }
    }
}

@Composable internal fun SubtitlePickerNotice(
    message: String,
    loading: Boolean = false,
    error: Boolean = false,
    actionLabel: String? = null,
    action: (() -> Unit)? = null,
) {
    if (loading) {
        var visible by remember(message) { mutableStateOf(false) }
        LaunchedEffect(message) { delay(150); visible = true }
        if (!visible) return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(message, style = MaterialTheme.typography.bodyMedium,
                color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (actionLabel != null && action != null) FilewayTextButton(onClick = action) { Text(actionLabel) }
    }
}
