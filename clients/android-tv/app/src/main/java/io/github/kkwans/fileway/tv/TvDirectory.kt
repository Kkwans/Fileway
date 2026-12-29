package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.app.*

internal data class TvDirectorySelection(val key: String, val index: Int) {
    fun resolve(files: List<ResourceRef>, fallback: Int): Int {
        if (files.getOrNull(index)?.mediaKey == key) return index
        return files.indexOfFirst { it.mediaKey == key }.takeIf { it >= 0 } ?: fallback
    }
}

@Composable
internal fun TvDirectoryPreviewSlot(files: List<ResourceRef>, current: State<Int>, content: @Composable (ResourceRef) -> Unit) {
    content(files[current.value])
}

@Composable
internal fun Modifier.tvDirectoryPane(): Modifier {
    val dark = LocalTvRibbonDark.current
    val spec = LocalTvDisplay.current.resolvedOverlaySpec()
    val panel = remember(dark, spec.alpha, spec.borderAlpha, spec.sheenAlpha) {
        val shape = RoundedCornerShape(18.dp)
        val a = if (spec.alpha < 0.94f) spec.alpha else if (dark) 0.92f else 0.94f
        val shades = if (dark) listOf(Color(0xFF213235).copy(alpha = a), Color(0xFF101B1E).copy(alpha = a))
        else listOf(Color.White.copy(alpha = a), Color(0xFFF5F9F9).copy(alpha = a))
        Modifier.clip(shape)
            .background(Brush.linearGradient(shades))
            .then(
                if (spec.sheenAlpha > 0f) {
                    Modifier.background(
                        Brush.verticalGradient(
                            0f to Color.White.copy(alpha = spec.sheenAlpha),
                            0.25f to Color.Transparent,
                        ),
                    )
                } else Modifier,
            )
            .border(.75.dp, Color.White.copy(alpha = if (dark) spec.borderAlpha else .15f), shape)
    }
    return then(panel)
}

@Composable
internal fun TvDirectoryHeader(
    state: TvState, hasParent: Boolean, location: FocusRequester, destination: FocusRequester,
    onBack: () -> Unit, onLocation: () -> Unit, onDown: () -> Unit,
    onAncestor: (displayPath: String, wirePath: String) -> Unit = { _, _ -> },
    tools: @Composable RowScope.() -> Unit,
) {
    val dark = LocalTvRibbonDark.current
    val palette = LocalTvPalette.current
    val buttonStyle = LocalTvDisplay.current.buttonStyle
    val barShape = RoundedCornerShape(10.dp)
    val barBg = when (buttonStyle) {
        TvButtonStyle.SOFT -> if (dark) Color(0xFF132227).copy(alpha = 0.72f) else Color.White.copy(alpha = 0.78f)
        TvButtonStyle.SOLID -> if (dark) Color(0xFF17262B).copy(alpha = 0.94f) else Color.White.copy(alpha = 0.96f)
        TvButtonStyle.MINIMAL -> if (dark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f)
    }
    val barBorder = when (buttonStyle) {
        TvButtonStyle.SOFT -> if (dark) Color.White.copy(alpha = 0.12f) else Color(0xFF38515D).copy(alpha = 0.14f)
        TvButtonStyle.SOLID -> if (dark) Color.White.copy(alpha = 0.18f) else Color(0xFF38515D).copy(alpha = 0.22f)
        TvButtonStyle.MINIMAL -> Color.Transparent
    }
    val title = when {
        state.search -> "搜索结果"
        hasParent -> state.path.substringAfterLast('/')
        state.route == TvRoute.VIDEO -> "视频文件"
        else -> "根目录"
    }
    val segments = remember(state.path, state.wirePath, state.search, hasParent) {
        if (state.search || !hasParent) emptyList()
        else {
            val dParts = state.path.trim('/').split('/').filter(String::isNotBlank)
            val wParts = state.wirePath.trim('/').split('/').filter(String::isNotBlank)
            if (dParts.isNotEmpty() && dParts.size == wParts.size) {
                buildList {
                    add(Triple("根目录", "/", "/"))
                    var accD = ""
                    var accW = ""
                    for (i in dParts.indices) {
                        accD = "$accD/${dParts[i]}"
                        accW = "$accW/${wParts[i]}"
                        add(Triple(dParts[i], accD, accW))
                    }
                }
            } else emptyList()
        }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 14.dp).height(41.dp).tvRemoteKeys {
        when (it.nativeKeyEvent.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> destination != FocusRequester.Default && destination.requestFocus()
            KeyEvent.KEYCODE_DPAD_DOWN -> { onDown(); true }
            else -> false
        }
    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (hasParent || state.search) TvToolbarAction(if (state.search) "返回目录" else "上一级",
            Art.drawable.fileway_ic_arrow_back, onBack, Modifier.size(41.dp))
        if (segments.size > 1) {
            Row(
                Modifier.weight(1f)
                    .height(41.dp)
                    .clip(barShape)
                    .background(barBg, barShape)
                    .border(.75.dp, barBorder, barShape)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(painterResource(Art.drawable.fileway_ic_folder), null,
                    Modifier.padding(start = 2.dp, end = 4.dp).size(18.dp), tint = palette.secondary)
                segments.forEachIndexed { index, (label, dPath, wPath) ->
                    val isLast = index == segments.lastIndex
                    if (index > 0) {
                        Text("›", color = palette.secondary.copy(alpha = .65f), fontSize = 15.sp,
                            modifier = Modifier.padding(horizontal = 2.dp))
                    }
                    TvBreadcrumbSegment(
                        label = label,
                        isLast = isLast,
                        modifier = Modifier.then(if (isLast) Modifier.focusRequester(location) else Modifier),
                        onClick = { if (isLast) onLocation() else onAncestor(dPath, wPath) },
                    )
                }
            }
        } else {
            val path = if (state.search) "${state.searchQuery} · ${state.searchScope.label}" else "根目录"
            Row(
                Modifier.weight(1f)
                    .height(41.dp)
                    .clip(barShape)
                    .background(barBg, barShape)
                    .border(.75.dp, barBorder, barShape)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(painterResource(Art.drawable.fileway_ic_folder), null, Modifier.padding(start = 2.dp).size(18.dp), tint = palette.secondary)
                if (state.search) {
                    Text(path, Modifier.widthIn(max = 260.dp), fontSize = 14.5f.sp, color = palette.text.copy(alpha = .85f),
                        maxLines = 1, overflow = TextOverflow.StartEllipsis)
                    Text("›", color = palette.secondary.copy(alpha = .65f), fontSize = 15.sp)
                }
                TvBreadcrumbSegment(
                    label = title,
                    isLast = true,
                    modifier = Modifier.focusRequester(location),
                    onClick = onLocation,
                )
            }
        }
        Row(Modifier.widthIn(max = LocalTvLayout.current.contentWidth * .58f).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = tools)
    }
}

@Composable
private fun TvBreadcrumbSegment(
    label: String,
    isLast: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val active = LocalTvInteractive.current
    val dark = LocalTvRibbonDark.current
    val palette = LocalTvPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val chipShape = RoundedCornerShape(7.dp)
    Box(
        modifier.height(29.dp)
            .clip(chipShape)
            .background(
                when {
                    focused && active -> palette.focus
                    hovered && active -> if (dark) Color.White.copy(alpha = .12f) else Color.Black.copy(alpha = .07f)
                    else -> Color.Transparent
                },
                chipShape,
            )
            .border(
                width = if (focused && active) 1.5.dp else 0.dp,
                color = if (focused && active) palette.focus else Color.Transparent,
                shape = chipShape,
            )
            .hoverable(interaction, enabled = active)
            .focusProperties { canFocus = active }
            .semantics { contentDescription = if (isLast) "当前位置 $label" else "跳转到 $label" }
            .clickable(interactionSource = interaction, indication = null, enabled = active, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = if (isLast) 15.5f.sp else 14f.sp,
            fontWeight = if (isLast || focused) FontWeight.SemiBold else FontWeight.Normal,
            color = when {
                focused && active -> if (dark) Color(0xFF0E1A1D) else palette.text
                isLast -> palette.accent
                else -> palette.text.copy(alpha = .82f)
            },
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
    }
}

@Composable
private fun DirectoryValue(text: String, date: Boolean, color: Color, header: Boolean = false) {
    Text(text, Modifier.width(if (date) 100.dp else 78.dp), style = if (header) tvTextStyle(13, 18) else tvTextStyle(14, 20),
        textAlign = TextAlign.End, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun TvDirectoryLabels(count: Int, size: Boolean, date: Boolean, split: Boolean, details: () -> Unit) {
    val secondary = LocalTvSurfaces.current.secondaryText
    Row(Modifier.fillMaxWidth().height(if (split) 33.dp else 41.dp).padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("名称    $count 项", Modifier.weight(1f), style = tvTextStyle(14, 20), color = secondary, maxLines = 1)
        if (size) DirectoryValue("大小", false, secondary, true)
        if (date) DirectoryValue("修改日期", true, secondary, true)
        if (!split) TvToolbarAction("详情", Art.drawable.fileway_ic_info, details, Modifier.size(40.dp))
    }
}

@Composable
internal fun TvDirectoryRow(
    model: TvModel, file: ResourceRef, modifier: Modifier, enabled: Boolean, selected: Boolean, search: Boolean,
    size: Boolean, date: Boolean, hold: Int, open: () -> Unit, details: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val dark = LocalTvRibbonDark.current
    val palette = LocalTvPalette.current
    val foreground = if (focused) palette.onPlay else palette.text
    val secondary = if (focused) foreground.copy(.83f) else palette.secondary
    val kind = file.mediaKind()
    val hasVisualPreview = !file.directory && (kind == MediaKind.VIDEO || kind == MediaKind.IMAGE)
    val icon = if (file.directory) Art.drawable.fileway_ic_folder else when (kind) {
        MediaKind.VIDEO -> Art.drawable.fileway_ic_video
        MediaKind.AUDIO -> Art.drawable.fileway_ic_audio
        MediaKind.IMAGE -> Art.drawable.fileway_ic_image
        null -> Art.drawable.fileway_ic_file
    }
    val tint = when {
        focused || !dark -> foreground
        file.directory -> Color(0xFFE9CA90)
        kind == MediaKind.AUDIO -> Color(0xFFD0B4FC)
        kind == MediaKind.VIDEO -> palette.accent
        else -> Color(0xFFBFD0DC)
    }
    val rowShape = RoundedCornerShape(10.dp)
    val thumbShape = RoundedCornerShape(6.dp)
    TvBrowseAction(open, modifier.onFocusChanged { focused = it.isFocused }, enabled,
        showFocusFill = false, onHold = details, longPressMillis = hold, directoryRow = true) {
        val fill = when {
            focused && dark -> Modifier.background(palette.focus, rowShape)
            focused -> Modifier.background(palette.play, rowShape)
            selected -> Modifier.background(palette.selected, rowShape)
            else -> Modifier
        }
        Row(Modifier.fillMaxWidth().then(fill).heightIn(min = 48.dp)
            .padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (hasVisualPreview) {
                Box(Modifier.size(56.dp, 36.dp).clip(thumbShape)
                    .border(.75.dp, if (focused) Color.Black.copy(alpha = .18f) else Color.White.copy(alpha = .10f), thumbShape)) {
                    TvThumbnail(model, file, Modifier.fillMaxSize(), shape = thumbShape, contentScale = ContentScale.Crop)
                }
            } else {
                Box(Modifier.size(56.dp, 36.dp).background(tint.copy(.11f), thumbShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(icon), null, Modifier.size(20.dp), tint = tint)
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(file.name, style = tvTextStyle(15, 22), color = foreground, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                if (search) Text(file.path.substringBeforeLast('/').ifBlank { "/" }, style = tvTextStyle(14, 20),
                    color = secondary, maxLines = 1, overflow = TextOverflow.StartEllipsis)
            }
            if (size) DirectoryValue(if (file.directory) "—" else tvSize(file.size), false, secondary)
            if (date) DirectoryValue(remember(file.modified) { tvDate(file.modified).take(10).ifBlank { "—" } }, true, secondary)
        }
    }
}

@Composable
internal fun TvDirectoryPreview(
    model: TvModel, file: ResourceRef, modifier: Modifier, preview: FocusRequester, enabled: Boolean, details: FocusRequester,
    onOpen: () -> Unit, onDetails: () -> Unit, onLeft: () -> Unit,
) {
    val dark = LocalTvRibbonDark.current
    val colors = LocalTvPalette.current
    val centered = LocalTvDisplay.current.fileGridTitleCenter
    val kind = file.mediaKind()
    val label = when {
        file.directory -> "打开目录"
        kind == MediaKind.VIDEO -> "播放视频"
        kind == MediaKind.AUDIO -> "播放音乐"
        kind == MediaKind.IMAGE -> "查看图片"
        else -> "打开"
    }
    val displayTitle = if (file.directory) file.name else file.name.substringBeforeLast('.').ifBlank { file.name }
    val metaLine = listOfNotNull(
        if (file.directory) "文件夹" else tvSize(file.size),
        file.name.substringAfterLast('.', "").takeIf { !file.directory && it.isNotEmpty() }?.uppercase(),
        file.modified.takeIf { it.isNotEmpty() }?.let { tvDate(it).take(10) },
    ).joinToString("  ·  ")
    BoxWithConstraints(modifier) {
        val compact = maxHeight < 305.dp || maxWidth < 245.dp
        val maxImageHeight = (maxHeight - if (compact) 136.dp else 188.dp).coerceAtLeast(110.dp)
        val previewShape = RoundedCornerShape(12.dp)
        val innerWidth = (maxWidth - 24.dp).coerceAtLeast(120.dp)
        val knownRatio = if (file.previewWidth > 0 && file.previewHeight > 0) {
            (file.previewWidth.toFloat() / file.previewHeight.toFloat()).coerceIn(0.45f, 2.4f)
        } else null
        val dynamicArtHeight = when {
            file.directory -> minOf(148.dp, maxImageHeight)
            knownRatio != null -> (innerWidth / knownRatio).coerceIn(132.dp, maxImageHeight)
            kind == MediaKind.IMAGE -> maxImageHeight
            else -> (innerWidth / (16f / 9f)).coerceIn(124.dp, maxImageHeight)
        }
        Column(
            Modifier.fillMaxWidth().tvDirectoryPane(),
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
                if (file.directory) {
                    val bgBrush = remember(dark) {
                        if (dark) Brush.linearGradient(
                            listOf(Color(0xFF423B2D), Color(0xFF1F3035), Color(0xFF101E23))
                        ) else Brush.linearGradient(
                            listOf(Color(0xFFF6EFE0), Color(0xFFE7F0EE), Color(0xFFDCE8EA))
                        )
                    }
                    Box(
                        Modifier.fillMaxWidth().height(dynamicArtHeight)
                            .clip(previewShape)
                            .background(bgBrush)
                            .drawBehind {
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        listOf(
                                            Color(if (dark) 0x3CEEC982 else 0x44E2B665),
                                            Color.Transparent,
                                        ),
                                        center = Offset(size.width * 0.5f, size.height * 0.45f),
                                        radius = size.minDimension * 0.72f,
                                    ),
                                )
                            }
                            .border(.75.dp, Color.White.copy(alpha = if (dark) .10f else .45f), previewShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(76.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color(if (dark) 0x2AE9CA90 else 0x38E2B665))
                                .border(.75.dp, Color(if (dark) 0x44F2D59A else 0x55CFA24C), RoundedCornerShape(18.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(Art.drawable.fileway_ic_folder_filled),
                                null,
                                Modifier.size(48.dp),
                                tint = Color(if (dark) 0xFFEEC982 else 0xFFC58F2B),
                            )
                        }
                    }
                } else {
                    Box(
                        Modifier.fillMaxWidth().height(dynamicArtHeight)
                            .clip(previewShape)
                            .background(Color(0xFF0A1014))
                            .border(.75.dp, Color.White.copy(alpha = .08f), previewShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        TvThumbnail(
                            model, file,
                            Modifier.fillMaxSize(),
                            shape = previewShape,
                            large = true,
                            contentScale = if (kind == MediaKind.IMAGE) ContentScale.Crop else ContentScale.Fit,
                        )
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = if (compact) 10.dp else 16.dp, vertical = if (compact) 8.dp else 14.dp),
                horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
            ) {
                Text(
                    displayTitle,
                    color = colors.text,
                    fontSize = if (compact) 16.sp else 18.sp,
                    lineHeight = if (compact) 21.sp else 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (metaLine.isNotBlank()) {
                    Text(
                        metaLine,
                        Modifier.padding(top = 5.dp),
                        color = colors.secondary,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (file.directory && file.path.isNotBlank()) {
                    Text(
                        file.path,
                        Modifier.padding(top = 6.dp),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = colors.secondary.copy(alpha = .78f),
                        textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.StartEllipsis,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = if (compact) 8.dp else 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TvRibbonAction(
                        onOpen,
                        Modifier.weight(1.25f).focusRequester(preview).tvRemoteKeys {
                            if (it.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) { onLeft(); true } else false
                        },
                        enabled,
                        primary = true,
                        fillWidth = true,
                    ) {
                        if (!compact) {
                            Icon(
                                painterResource(
                                    when {
                                        file.directory -> Art.drawable.fileway_ic_folder
                                        kind == MediaKind.VIDEO || kind == MediaKind.AUDIO -> Art.drawable.fileway_ic_play_arrow
                                        kind == MediaKind.IMAGE -> Art.drawable.fileway_ic_image
                                        else -> Art.drawable.fileway_ic_file
                                    },
                                ),
                                null,
                                Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(label, fontSize = 14.sp, maxLines = 1)
                    }
                    TvRibbonAction(onDetails, Modifier.weight(1f).focusRequester(details), enabled, fillWidth = true) {
                        Icon(painterResource(Art.drawable.fileway_ic_info), null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("详情", fontSize = 14.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
internal fun TvDirectorySkeleton(grid: Boolean, columns: Int) {
    val shade = LocalTvSurfaces.current.secondaryText.copy(alpha = .14f)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val split = maxWidth >= 600.dp && maxHeight >= 206.dp
        val width = maxWidth * .34f
        Row(horizontalArrangement = Arrangement.spacedBy(19.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().tvDirectoryPane().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TvLoadingLabel("正在加载", Modifier.fillMaxWidth())
                repeat(if (grid) 3 else 8) {
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (grid) repeat(columns) { Box(Modifier.weight(1f).aspectRatio(1.6f).background(shade, TvShape)) }
                        else {
                            Box(Modifier.size(56.dp, 36.dp).background(shade, RoundedCornerShape(6.dp)))
                            Box(Modifier.weight(1f).height(10.dp).background(shade, CircleShape))
                            Box(Modifier.width(48.dp).height(10.dp).background(shade, CircleShape))
                            Box(Modifier.width(68.dp).height(10.dp).background(shade, CircleShape))
                        }
                    }
                }
            }
            if (split) Column(Modifier.width(width).tvDirectoryPane()) {
                Box(Modifier.fillMaxWidth().aspectRatio(1.87f).background(shade))
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.fillMaxWidth(.68f).height(10.dp).background(shade, CircleShape))
                    Box(Modifier.fillMaxWidth().height(10.dp).background(shade, CircleShape))
                    Box(Modifier.width(118.dp).height(39.dp).background(shade, RoundedCornerShape(10.dp)))
                }
            }
        }
    }
}
