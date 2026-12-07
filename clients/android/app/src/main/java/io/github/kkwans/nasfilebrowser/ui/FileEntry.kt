package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.FileLayout
import io.github.kkwans.nasfilebrowser.app.FileCategory
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.app.mediaKind
import io.github.kkwans.nasfilebrowser.app.MediaKind
import io.github.kkwans.nasfilebrowser.data.CompactGridSize
import io.github.kkwans.nasfilebrowser.data.collectionPath
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import java.util.Locale

/** Shared file card for directory and verified search results. */
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun FileEntry(model: ClientModel?, file: ResourceRef, layout: FileLayout, enabled: Boolean,
    open: () -> Unit, details: () -> Unit, location: String? = null, metadata: @Composable (() -> Unit)? = null,
    selected: Boolean? = null, compactGridSize: CompactGridSize = CompactGridSize.MEDIUM,
    onSelect: (() -> Unit)? = null, singleTapOpen: Boolean = false,
    focused: Boolean = false,
    onMoreClick: (() -> Unit)? = null,
    remoteArtwork: (@Composable (Modifier, ContentScale, Boolean) -> Unit)? = null) {
    val colors = FilewayTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val folderColorEnabled by remember(context) { FileVisibilityRules.folderColorEnabled(context) }.collectAsStateWithLifecycle()
    val riskDisplayMode by remember(context) { FileVisibilityRules.riskDisplayMode(context) }.collectAsStateWithLifecycle()
    val moreAction = onMoreClick ?: details
    val tags = model?.tags?.state?.collectAsStateWithLifecycle()?.value
    val associated = if (file.downloadId.isNotEmpty()) emptyList() else tags?.items.orEmpty().filter { collectionPath(file.path) in it.paths }
    val riskColor = when (file.riskLevel) {
        "high" -> androidx.compose.ui.graphics.Color(0xFFEF4444)
        "medium" -> androidx.compose.ui.graphics.Color(0xFFF59E0B)
        else -> null
    }
    val tintFolderByRisk = file.directory && riskColor != null && riskDisplayMode == RiskDisplayMode.FOLDER_COLOR
    val showRiskIconBadge = riskColor != null && riskDisplayMode == RiskDisplayMode.ICON_BADGE
    val folderAccent = remember(file.name, file.directory, riskColor, tintFolderByRisk, associated, folderColorEnabled, colors.primary) {
        when {
            !file.directory -> colors.primary
            tintFolderByRisk -> riskColor!!
            !folderColorEnabled -> colors.primary
            else -> associated.firstOrNull()?.let { metadataColor(it.color, colors.primary) }
                ?: semanticFolderColor(file.name, colors.primary)
        }
    }
    val action = (if (selected != null) Modifier.toggleable(selected, enabled = enabled, role = Role.Checkbox) { open() }
        else Modifier.combinedClickable(enabled = enabled, role = Role.Button, onClick = if (singleTapOpen) open else details,
            onDoubleClick = if (singleTapOpen) null else open,
            onLongClick = onSelect, onLongClickLabel = if (onSelect != null) "多选文件" else null)
            .semantics { if (!singleTapOpen) customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction("打开") { open(); true }) })
        .then(if (enabled && selected == null) Modifier.secondaryClick(moreAction) else Modifier)
    val centered = layout == FileLayout.COVER || layout == FileLayout.COMPACT
    @Composable fun artwork(modifier: Modifier) {
        if (remoteArtwork != null && file.mediaKind() in setOf(MediaKind.IMAGE, MediaKind.VIDEO, MediaKind.AUDIO)) {
            MaterialTheme(colorScheme = colors) {
                remoteArtwork(modifier, if (layout == FileLayout.UNBOUNDED) ContentScale.Fit else ContentScale.Crop,
                    layout == FileLayout.UNBOUNDED)
            }
        } else if (model != null && file.mediaKind() in setOf(MediaKind.IMAGE, MediaKind.VIDEO)) {
            // Preview failures are signalled by the existing lease component; black media remains media.
            MaterialTheme(colorScheme = colors) {
                MediaThumbnail(model, file, modifier,
                    showStatusText = layout == FileLayout.COVER || layout == FileLayout.DETAIL,
                    contentScale = if (layout == FileLayout.UNBOUNDED) ContentScale.Fit else ContentScale.Crop,
                    naturalAspect = layout == FileLayout.UNBOUNDED)
            }
        } else Box((if (layout == FileLayout.UNBOUNDED) modifier.height(if (file.directory) 80.dp else 64.dp) else modifier)
            .background(
                if (file.directory && (folderColorEnabled || tintFolderByRisk)) folderAccent.copy(alpha = 0.11f) else colors.surfaceContainer,
                MaterialTheme.shapes.medium,
            ), contentAlignment = Alignment.Center) {
            val iconSize = when (layout) {
                FileLayout.COMPACT -> (compactGridSize.previewSizeDp * .66f).dp
                FileLayout.COVER, FileLayout.UNBOUNDED -> 52.dp
                FileLayout.DETAIL -> 44.dp
                FileLayout.LIST -> 28.dp
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FilewayIcon(fileArtworkIcon(file), null,
                    Modifier.size(if (layout == FileLayout.UNBOUNDED && !file.directory) 32.dp else iconSize),
                    tint = if (file.directory) folderAccent else colors.onSurfaceVariant)
                if (layout == FileLayout.UNBOUNDED && !file.directory && fileArtworkIcon(file) == R.drawable.ic_file) {
                    val extension = file.name.substringAfterLast('.', "").uppercase(Locale.ROOT).take(6)
                    if (extension.isNotEmpty()) Text(extension, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
            if (showRiskIconBadge && riskColor != null) {
                val badgeSize = if (layout == FileLayout.LIST) 11.dp else 16.dp
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(if (layout == FileLayout.LIST) 3.dp else 6.dp)
                        .size(badgeSize),
                    shape = CircleShape,
                    color = riskColor,
                    border = BorderStroke(1.5.dp, colors.surface),
                ) {
                    if (layout != FileLayout.LIST) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                "!",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = androidx.compose.ui.graphics.Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
    @Composable fun caption(modifier: Modifier) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
            FileNameText(file.name,
                style = if (layout == FileLayout.COMPACT) FilewayTheme.text.compactName else FilewayTheme.text.fileName,
                color = colors.onSurface,
                maxLines = when (layout) { FileLayout.COVER -> 1; FileLayout.COMPACT -> compactGridSize.nameLines; FileLayout.UNBOUNDED -> Int.MAX_VALUE; else -> 2 },
                centered = centered, modifier = Modifier.fillMaxWidth(),
                minLines = when (layout) { FileLayout.COMPACT -> compactGridSize.nameLines; else -> 1 })
            // Compact is deliberately image + name only, including custom metadata supplied by callers.
            if (layout != FileLayout.COMPACT) {
                if (metadata != null) metadata() else {
                    val modified = displayModified(file.modified, compact = layout == FileLayout.COVER || layout == FileLayout.UNBOUNDED)
                    // Keep both fields on one line; full timestamps remain available in details.
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (centered) Arrangement.Center else Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (modified != null) Text(modified, if (centered) Modifier else Modifier.weight(1f),
                            style = FilewayTheme.text.metadata, color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!file.directory) {
                            if (centered && modified != null) Text(" · ", style = FilewayTheme.text.metadata, color = colors.onSurfaceVariant)
                            Text(readableSize(file.size), style = FilewayTheme.text.metadata, color = colors.onSurfaceVariant, maxLines = 1)
                        }
                    }
                    if (!location.isNullOrBlank()) Text(location, Modifier.fillMaxWidth(), style = FilewayTheme.text.metadata,
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = if (centered) TextAlign.Center else TextAlign.Start)
                }
            }
        }
    }
    val cardColor = when {
        selected == true -> colors.primaryContainer
        focused -> colors.primary.copy(alpha = 0.11f)
        else -> colors.surface
    }
    val cardBorder = when {
        selected == true -> BorderStroke(2.dp, colors.primary)
        focused -> BorderStroke(1.5.dp, colors.primary.copy(alpha = 0.55f))
        else -> null
    }
    Surface(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(action),
        shape = RoundedCornerShape(12.dp), color = cardColor,
        border = cardBorder) {
        Column {
            when (layout) {
                FileLayout.COVER -> Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    artwork(Modifier.fillMaxWidth().aspectRatio(4f / 3f))
                    caption(Modifier.fillMaxWidth().padding(horizontal = 4.dp).padding(top = 10.dp, bottom = 4.dp))
                }
                FileLayout.COMPACT -> BoxWithConstraints(Modifier.fillMaxWidth().padding(10.dp)) {
                    val previewSize = minOf(compactGridSize.previewSizeDp.dp, maxWidth)
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        artwork(Modifier.size(previewSize))
                        caption(Modifier.fillMaxWidth())
                    }
                }
                FileLayout.UNBOUNDED -> Column(Modifier.fillMaxWidth().padding(8.dp)) {
                    artwork(Modifier.fillMaxWidth())
                    caption(Modifier.fillMaxWidth().padding(horizontal = 4.dp).padding(top = 10.dp, bottom = 4.dp))
                }
                FileLayout.DETAIL -> Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    artwork(Modifier.widthIn(min = 104.dp, max = 160.dp).fillMaxWidth(.36f).aspectRatio(16f / 9f))
                    caption(Modifier.weight(1f))
                }
                FileLayout.LIST -> Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (focused && selected == null) {
                        Box(
                            Modifier
                                .width(3.dp)
                                .height(28.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.primary),
                        )
                    }
                    artwork(Modifier.size(44.dp))
                    caption(Modifier.weight(1f))
                    if (selected == null) FilewayIconButton(onClick = moreAction, enabled = enabled,
                        modifier = Modifier.size(48.dp).semantics { contentDescription = "文件操作：${file.name}" }) {
                        FilewayIcon(R.drawable.ic_more_actions, null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
                    } else Spacer(Modifier.width(12.dp))
                }
            }
            if (layout == FileLayout.UNBOUNDED && associated.isNotEmpty()) FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                associated.forEach { tag ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(6.dp).background(metadataColor(tag.color, colors.primary), CircleShape))
                        Text(tag.name, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { contentDescription = "文件标签：${tag.name}" })
                    }
                }
            }
        }
    }
}

private fun fileArtworkIcon(file: ResourceRef): Int = fileArtworkIcon(file.name, file.directory, file.type)

private fun semanticFolderColor(name: String, fallback: androidx.compose.ui.graphics.Color): androidx.compose.ui.graphics.Color {
    val n = name.lowercase(Locale.ROOT)
    return when {
        n.contains("movie") || n.contains("film") || n.contains("video") || n.contains("tv") || n.contains("电影") || n.contains("剧集") || n.contains("影视") || n.contains("视频") || n.contains("动漫") ->
            androidx.compose.ui.graphics.Color(0xFF4F46E5) // Indigo
        n.contains("photo") || n.contains("image") || n.contains("pic") || n.contains("dcim") || n.contains("相册") || n.contains("图片") || n.contains("照片") ->
            androidx.compose.ui.graphics.Color(0xFF059669) // Emerald
        n.contains("music") || n.contains("audio") || n.contains("音乐") || n.contains("音频") ->
            androidx.compose.ui.graphics.Color(0xFF9333EA) // Purple
        n.contains("download") || n.contains("下载") || n.contains("archive") || n.contains("backup") || n.contains("备份") ->
            androidx.compose.ui.graphics.Color(0xFF0D9488) // Teal
        n.contains("doc") || n.contains("work") || n.contains("project") || n.contains("文档") || n.contains("项目") ->
            androidx.compose.ui.graphics.Color(0xFF2563EB) // Blue
        else -> fallback
    }
}
