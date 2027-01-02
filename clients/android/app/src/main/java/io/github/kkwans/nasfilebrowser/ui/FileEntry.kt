package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.Image as CoilImage
import coil3.compose.asPainter
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.FileLayout
import io.github.kkwans.nasfilebrowser.app.FileCategory
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.app.mediaKey
import io.github.kkwans.nasfilebrowser.app.mediaKind
import io.github.kkwans.nasfilebrowser.app.MediaKind
import io.github.kkwans.nasfilebrowser.data.CompactGridSize
import io.github.kkwans.nasfilebrowser.data.PreviewLease
import io.github.kkwans.nasfilebrowser.data.collectionPath
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import io.github.kkwans.nasfilebrowser.ui.designsystem.filewaySelectionColors
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation

internal enum class FileRisk(val label: String, val icon: Int) {
    HIGH("高风险", R.drawable.ic_lock),
    MEDIUM("中风险", R.drawable.ic_info),
}

@Composable
internal fun FileRiskBadge(
    risk: FileRisk,
    modifier: Modifier = Modifier,
    compactIconOnly: Boolean = false,
) {
    val colors = FilewayTheme.colors
    val status = FilewayTheme.status
    val light = colors.surface.luminance() > 0.5f
    val high = risk == FileRisk.HIGH
    val tint = if (high) colors.error else status.warning
    val background = tint.copy(alpha = if (light) 0.11f else 0.18f)
    val border = tint.copy(alpha = if (light) 0.24f else 0.32f)
    val foreground = if (high) colors.error else if (light) status.onWarningContainer else status.warning
    val badgeShape = RoundedCornerShape(6.dp)
    if (compactIconOnly) {
        Box(
            modifier
                .size(20.dp)
                .background(background, badgeShape)
                .border(0.5.dp, border, badgeShape)
                .clearAndSetSemantics { text = AnnotatedString(risk.label) },
            contentAlignment = Alignment.Center,
        ) {
            FilewayIcon(risk.icon, null, Modifier.size(11.dp), tint = foreground)
        }
        return
    }
    val style = MaterialTheme.typography.labelSmall.copy(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val label = rememberTextMeasurer().measure(risk.label, style = style, softWrap = false)
    BoxWithConstraints(modifier.clearAndSetSemantics { text = AnnotatedString(risk.label) }) {
        // Reserve both insets, glyph and gap. Never clip a level at a large font scale.
        val fits = with(LocalDensity.current) {
            label.size.width + 2 * 5.dp.roundToPx() + 11.dp.roundToPx() + 3.dp.roundToPx() <= constraints.maxWidth &&
                label.size.height + 2 * 2.dp.roundToPx() <= constraints.maxHeight
        }
        Row(
            Modifier.background(background, badgeShape)
                .border(0.5.dp, border, badgeShape)
                .padding(horizontal = if (fits) 5.dp else 4.dp, vertical = if (fits) 2.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            FilewayIcon(risk.icon, null, Modifier.size(11.dp), tint = foreground)
            if (fits) Text(risk.label, style = style, color = foreground, maxLines = 1)
        }
    }
}

/** Web-inspired risk emblem overlaid inside the folder silhouette with zero text and zero extra space. */
@Composable
internal fun FolderRiskOverlayGlyph(
    risk: FileRisk,
    iconSize: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val circleColor = when (risk) {
        FileRisk.HIGH -> if (light) androidx.compose.ui.graphics.Color(0xFFC4323A).copy(alpha = 0.88f)
        else androidx.compose.ui.graphics.Color(0xFF9F2A32).copy(alpha = 0.90f)
        FileRisk.MEDIUM -> if (light) androidx.compose.ui.graphics.Color(0xFFB4690E).copy(alpha = 0.88f)
        else androidx.compose.ui.graphics.Color(0xFF92550A).copy(alpha = 0.90f)
    }
    val glyphColor = androidx.compose.ui.graphics.Color.White
    val badgeSize = (iconSize * 0.42f).coerceIn(16.dp, 24.dp)
    val glyphSize = (badgeSize * 0.60f).coerceIn(10.dp, 14.dp)
    Box(
        modifier = modifier
            .offset(y = iconSize * 0.08f)
            .size(badgeSize)
            .background(circleColor, CircleShape)
            .border(1.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.82f), CircleShape)
            .semantics { contentDescription = risk.label },
        contentAlignment = Alignment.Center,
    ) {
        FilewayIcon(risk.icon, null, Modifier.size(glyphSize), tint = glyphColor)
    }
}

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
    val risk = when (file.riskLevel) {
        "high" -> FileRisk.HIGH
        "medium" -> FileRisk.MEDIUM
        else -> null
    }
    val overlayRisk = risk.takeIf { riskDisplayMode == RiskDisplayMode.FOLDER_OVERLAY }
    val badge = risk.takeIf { riskDisplayMode == RiskDisplayMode.ICON_BADGE }
    val folderRisk = risk.takeIf { file.directory && riskDisplayMode == RiskDisplayMode.FOLDER_COLOR }
    val riskColor = when (folderRisk) {
        FileRisk.HIGH -> colors.error
        FileRisk.MEDIUM -> FilewayTheme.status.warning
        null -> null
    }
    val tintFolderByRisk = folderRisk != null
    val folderAccent: androidx.compose.ui.graphics.Color? = remember(file.name, file.directory, riskColor, tintFolderByRisk, associated, folderColorEnabled, colors.primary) {
        when {
            !file.directory -> null
            tintFolderByRisk -> riskColor
            !folderColorEnabled -> null
            else -> associated.firstOrNull()?.let { metadataColor(it.color, colors.primary) }
        }
    }
    val action = (if (selected != null) Modifier.toggleable(selected, enabled = enabled, role = Role.Checkbox) { open() }
        else Modifier.combinedClickable(enabled = enabled, role = Role.Button, onClick = if (singleTapOpen) open else details,
            onDoubleClick = if (singleTapOpen) null else open,
            onLongClick = onSelect, onLongClickLabel = if (onSelect != null) "多选文件" else null)
            .semantics { if (!singleTapOpen) customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction("打开") { open(); true }) })
        .then(if (enabled && selected == null) Modifier.secondaryClick(moreAction) else Modifier)
    val centered = layout == FileLayout.COVER || layout == FileLayout.COMPACT || layout == FileLayout.UNBOUNDED
    @Composable fun preview(modifier: Modifier) {
        if (remoteArtwork != null && file.mediaKind() in setOf(MediaKind.IMAGE, MediaKind.VIDEO, MediaKind.AUDIO)) {
            MaterialTheme(colorScheme = colors) {
                remoteArtwork(modifier, if (layout == FileLayout.UNBOUNDED) ContentScale.Fit else ContentScale.Crop,
                    layout == FileLayout.UNBOUNDED)
            }
        } else if (model != null && file.mediaKind() == MediaKind.VIDEO) {
            MaterialTheme(colorScheme = colors) {
                QuietVideoThumbnail(
                    model = model,
                    file = file,
                    modifier = modifier,
                    contentScale = if (layout == FileLayout.UNBOUNDED) ContentScale.Fit else ContentScale.Crop,
                    naturalAspect = layout == FileLayout.UNBOUNDED,
                )
            }
        } else if (model != null && file.mediaKind() == MediaKind.IMAGE) {
            // Preview failures are signalled by the existing lease component; black media remains media.
            MaterialTheme(colorScheme = colors) {
                MediaThumbnail(model, file, modifier,
                    showStatusText = layout == FileLayout.COVER || layout == FileLayout.DETAIL,
                    contentScale = if (layout == FileLayout.UNBOUNDED) ContentScale.Fit else ContentScale.Crop,
                    naturalAspect = layout == FileLayout.UNBOUNDED)
            }
        } else Box(
            modifier = if (layout == FileLayout.UNBOUNDED) modifier.height(if (file.directory) 80.dp else 68.dp) else modifier,
            contentAlignment = Alignment.Center,
        ) {
            val iconSize = when (layout) {
                FileLayout.COMPACT -> (compactGridSize.previewSizeDp * .72f).dp
                FileLayout.COVER, FileLayout.UNBOUNDED -> 60.dp
                FileLayout.DETAIL -> 52.dp
                FileLayout.LIST -> 40.dp
            }
            val resolvedIconSize = if (layout == FileLayout.UNBOUNDED && !file.directory) 48.dp else iconSize
            Box(contentAlignment = Alignment.Center) {
                FileTypeIcon(
                    name = file.name,
                    directory = file.directory,
                    type = file.type,
                    modifier = Modifier.size(resolvedIconSize)
                        .then(if (folderRisk != null) Modifier.semantics { text = AnnotatedString(folderRisk.label) } else Modifier),
                    folderTint = if (file.directory && (folderColorEnabled || tintFolderByRisk)) folderAccent else null,
                )
                if (overlayRisk != null) {
                    if (file.directory) {
                        FolderRiskOverlayGlyph(
                            risk = overlayRisk,
                            iconSize = resolvedIconSize,
                        )
                    } else {
                        FolderRiskOverlayGlyph(
                            risk = overlayRisk,
                            iconSize = resolvedIconSize,
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                }
            }
        }
    }
    @Composable fun artwork(modifier: Modifier) {
        preview(modifier)
    }
    @Composable fun caption(modifier: Modifier) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
            @Composable fun name(nameModifier: Modifier) = FileNameText(file.name,
                style = if (layout == FileLayout.COMPACT) FilewayTheme.text.compactName else FilewayTheme.text.fileName,
                color = colors.onSurface,
                maxLines = when (layout) { FileLayout.COVER -> 1; FileLayout.COMPACT -> compactGridSize.nameLines; FileLayout.UNBOUNDED -> Int.MAX_VALUE; else -> 2 },
                centered = centered, modifier = nameModifier,
                minLines = when (layout) { FileLayout.COMPACT -> compactGridSize.nameLines; else -> 1 })
            if (badge != null && !centered) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val badgeWidth = maxWidth * .45f
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        name(Modifier.weight(1f))
                        FileRiskBadge(badge, Modifier.widthIn(max = badgeWidth))
                    }
                }
            } else name(Modifier.fillMaxWidth())
            // Compact is deliberately image + name only, including custom metadata supplied by callers.
            if (layout != FileLayout.COMPACT) {
                if (metadata != null) metadata() else {
                    val modified = displayModified(file.modified, compact = layout == FileLayout.COVER || layout == FileLayout.UNBOUNDED)
                    if (layout == FileLayout.UNBOUNDED) {
                        val size = if (file.directory) null else readableSize(file.size)
                        val parts = listOfNotNull(modified, size)
                        if (parts.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val style = FilewayTheme.text.metadata
                            val oneLine = parts.joinToString(" · ")
                            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                            // Wrap between fields, never between the value and its unit.
                            val wrap = parts.size > 1 && measurer.measure(
                                oneLine, style = style, softWrap = false,
                            ).size.width > constraints.maxWidth
                            Text(if (wrap) parts.joinToString("\n") else oneLine, Modifier.fillMaxWidth(),
                                style = style, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                        }
                    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = if (centered) Arrangement.Center else Arrangement.spacedBy(8.dp),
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
    val selectionColors = filewaySelectionColors(selected = selected == true, focused = focused)
    Surface(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(action),
        shape = RoundedCornerShape(12.dp), color = selectionColors.containerColor,
        border = selectionColors.border) {
        Box(Modifier.fillMaxWidth()) {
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
        // Concentric top-right card anchor (12dp outer - 6dp inset = 6dp badge radius). Never overlaps centered folders.
        if (badge != null && centered) {
            FileRiskBadge(
                risk = badge,
                compactIconOnly = layout == FileLayout.COMPACT || !file.directory,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp),
            )
        }
        }
    }
}

private fun fileArtworkIcon(file: ResourceRef): Int = fileArtworkIcon(file.name, file.directory, file.type)

@Composable
private fun QuietVideoThumbnail(
    model: ClientModel,
    file: ResourceRef,
    modifier: Modifier,
    contentScale: ContentScale,
    naturalAspect: Boolean,
) {
    if (file.path.startsWith("device-file:")) {
        val localFile = remember(file.path) { java.io.File(file.path.removePrefix("device-file:")) }
        LocalVideoThumbnail(localFile, modifier.fileThumbnailFrame(), contentScale)
        return
    }
    val client by model.state.collectAsStateWithLifecycle()
    val cache by model.cache.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val aspects = LocalNaturalPreviewAspects.current
    val previewKey = model.thumbnailKey(file)
    val cacheKey = previewKey + "/contain"
    val loader = model.previewImageLoader
    key(cache.revision, client.previewScope, file.mediaKey, file.size, file.modified) {
        var decoded by remember { mutableStateOf<CoilImage?>(loader.memoryCache?.get(MemoryCache.Key(cacheKey))?.image) }
        var failed by remember { mutableStateOf(false) }
        var aspect by remember {
            mutableFloatStateOf(
                decoded?.let { it.width.toFloat() / it.height.coerceAtLeast(1) }
                    ?: model.cache.previewAspect(previewKey)
                    ?: aspects?.get(previewKey)
                    ?: if (file.previewWidth > 0 && file.previewHeight > 0) file.previewWidth.toFloat() / file.previewHeight else 16f / 9f,
            )
        }
        LaunchedEffect(Unit) {
            if (decoded != null) return@LaunchedEffect
            var owned: PreviewLease? = null
            try {
                if (client.previewScope.isEmpty() && file.downloadId.isEmpty()) {
                    failed = true
                    return@LaunchedEffect
                }
                owned = model.thumbnailPreview(file)
                val request = ImageRequest.Builder(context).data(owned.url).size(512, 512)
                    .memoryCacheKey(cacheKey).diskCacheKey(cacheKey)
                    .diskCachePolicy(if (cache.settings.thumbnailMB == 0L || model.isTemporaryContent(file)) CachePolicy.DISABLED else CachePolicy.ENABLED)
                    .build()
                val loaded = (loader.execute(request) as? SuccessResult)?.image
                if (loaded == null || loaded.width <= 0 || loaded.height <= 0) {
                    failed = true
                } else {
                    val ratio = loaded.width.toFloat() / loaded.height
                    model.cache.rememberPreviewAspect(previewKey, ratio)
                    aspects?.put(previewKey, ratio)
                    aspect = ratio
                    decoded = loaded
                    failed = false
                }
                awaitCancellation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                runCatching { owned?.release() }
            }
        }
        val frame = if (naturalAspect) modifier.aspectRatio(aspect.coerceIn(.2f, 5f)) else modifier
        BoxWithConstraints(
            frame.fileThumbnailFrame().semantics {
                contentDescription = "${file.name} 预览"
                stateDescription = if (decoded != null) "预览已加载" else if (failed) "暂无预览" else "预览加载中"
            },
            contentAlignment = Alignment.Center,
        ) {
            val compact = minOf(maxWidth, maxHeight) < 48.dp
            val image = decoded
            if (image != null) {
                Image(image.asPainter(context), null, Modifier.fillMaxSize(), contentScale = contentScale)
            } else {
                VideoPlaceholderFrame(
                    modifier = Modifier.fillMaxSize(),
                    compact = compact,
                    loading = !failed,
                    showPlayGlyph = true,
                )
            }
        }
    }
}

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
