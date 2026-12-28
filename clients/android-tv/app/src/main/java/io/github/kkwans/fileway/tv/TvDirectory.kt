package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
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
    val translucent = LocalTvDisplay.current.transparency
    val outline = LocalTvSurfaces.current.outline
    val panel = remember(dark, translucent, outline) {
        val shape = RoundedCornerShape(18.dp)
        val shades = when {
            !translucent && dark -> listOf(Color(0xFF213235), Color(0xFF101B1E))
            !translucent -> listOf(Color.White, Color(0xFFF5F9F9))
            dark -> listOf(Color(0xD9233437), Color(0xC2121F23))
            else -> listOf(Color.White.copy(.75f), Color.White.copy(.4f))
        }
        Modifier.clip(shape).background(Brush.linearGradient(shades)).border(.75.dp, outline, shape)
    }
    return then(panel)
}

@Composable
internal fun TvDirectoryHeader(
    state: TvState, hasParent: Boolean, location: FocusRequester, destination: FocusRequester,
    onBack: () -> Unit, onLocation: () -> Unit, onDown: () -> Unit, tools: @Composable RowScope.() -> Unit,
) {
    val palette = if (state.dark) TvRibbonColors.dark else TvRibbonColors.light
    val title = when {
        state.search -> "搜索结果"
        hasParent -> state.path.substringAfterLast('/')
        state.route == TvRoute.VIDEO -> "视频文件"
        else -> "根目录"
    }
    val path = if (state.search) "${state.searchQuery} · ${state.searchScope.label}"
        else state.path.substringBeforeLast('/').trim('/').replace("/", "  ›  ").ifBlank { "根目录" }
    Row(Modifier.fillMaxWidth().padding(bottom = 14.dp).height(41.dp).tvRemoteKeys {
        when (it.nativeKeyEvent.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> destination != FocusRequester.Default && destination.requestFocus()
            KeyEvent.KEYCODE_DPAD_DOWN -> { onDown(); true }
            else -> false
        }
    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (hasParent || state.search) TvToolbarAction(if (state.search) "返回目录" else "上一级",
            Art.drawable.fileway_ic_arrow_back, onBack, Modifier.size(41.dp))
        TvBrowseAction(onLocation, Modifier.weight(1f).focusRequester(location).semantics { contentDescription = "当前位置" }) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val wide = maxWidth > 190.dp
                val pathWidth = maxWidth * .5f
                Row(Modifier.height(41.dp).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(painterResource(Art.drawable.fileway_ic_folder), null, Modifier.size(18.dp), tint = palette.text)
                    if (wide && (hasParent || state.search)) {
                        Text(path, Modifier.widthIn(max = pathWidth), fontSize = 15.sp, color = palette.text,
                            maxLines = 1, overflow = TextOverflow.StartEllipsis)
                        Text("›", color = palette.secondary, fontSize = 16.sp)
                    }
                    Text(title, Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.Medium,
                        color = palette.accent, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                }
            }
        }
        Row(Modifier.widthIn(max = LocalTvLayout.current.contentWidth * .58f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = tools)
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
    val palette = if (dark) TvRibbonColors.dark else TvRibbonColors.light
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
            focused && dark -> Modifier.background(remember {
                Brush.horizontalGradient(listOf(Color(0xFFE2F5ED), Color(0xFFFBFFFD)))
            }, rowShape)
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
    val colors = if (dark) TvRibbonColors.dark else TvRibbonColors.light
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
        val maxImageHeight = (maxHeight - if (compact) 128.dp else 174.dp).coerceAtLeast(100.dp)
        val artHeight = minOf(maxWidth / 1.85f, maxImageHeight)
        Column(
            Modifier.fillMaxWidth().tvDirectoryPane(),
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            if (file.directory) {
                Box(
                    Modifier.fillMaxWidth().height(minOf(148.dp, artHeight)).background(remember {
                        Brush.linearGradient(listOf(Color(0xFF3E3B31), Color(0xFF1F2F33), Color(0xFF112024)))
                    }),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)).background(Color(0x28E9CA90)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(Art.drawable.fileway_ic_folder_filled),
                            null,
                            Modifier.size(48.dp),
                            tint = Color(0xFFEEC982),
                        )
                    }
                }
            } else if (kind == MediaKind.IMAGE) {
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 120.dp, max = maxImageHeight)
                        .background(Color(0xFF0A1014)),
                    contentAlignment = Alignment.Center,
                ) {
                    TvThumbnail(
                        model, file,
                        Modifier.fillMaxWidth().heightIn(max = maxImageHeight),
                        shape = RoundedCornerShape(0.dp),
                        large = true,
                        contentScale = ContentScale.Fit,
                    )
                }
            } else {
                Box(
                    Modifier.fillMaxWidth().height(artHeight).background(Color(0xFF0B1216)),
                    contentAlignment = Alignment.Center,
                ) {
                    TvThumbnail(model, file, Modifier.fillMaxSize(), shape = RoundedCornerShape(0.dp), large = true, contentScale = ContentScale.Crop)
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TvRibbonAction(
                        onOpen,
                        Modifier.weight(1f).focusRequester(preview).tvRemoteKeys {
                            if (it.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) { onLeft(); true } else false
                        },
                        enabled,
                        primary = true,
                    ) {
                        if (!compact) {
                            Icon(
                                painterResource(
                                    if (file.directory) Art.drawable.fileway_ic_folder
                                    else if (kind == MediaKind.VIDEO || kind == MediaKind.AUDIO) Art.drawable.fileway_ic_play_arrow
                                    else Art.drawable.fileway_ic_file
                                ),
                                null,
                                Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(label, fontSize = 14.sp, maxLines = 1)
                    }
                    TvRibbonAction(onDetails, Modifier.focusRequester(details), enabled) {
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
