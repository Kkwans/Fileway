package io.github.kkwans.fileway.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.medialibrary.MediaProgress
import io.github.kkwans.nasfilebrowser.app.*
import io.github.kkwans.nasfilebrowser.data.*

@Composable
internal fun TvPersonalScreen(
    model: TvModel, state: TvState, files: List<ResourceRef>, loading: Boolean, failure: String?,
    restoreRequest: Int, onRetry: () -> Unit, onDetails: (ResourceRef, List<ResourceRef>) -> Unit,
    onMediaPersonal: (() -> Unit)? = null,
) {
    val layout = LocalTvLayout.current
    val ribbon = LocalTvRibbon.current
    val music = state.route == TvRoute.MUSIC
    val favorites = state.route == TvRoute.FAVORITES
    val directory = music
    val nested = directory && state.path != "/"
    val interactive = LocalTvInteractive.current
    val active = interactive && ribbon.bodyActive && LocalWindowInfo.current.isWindowFocused
    val header = remember { FocusRequester() }
    val top = Modifier.focusProperties { up = ribbon.up }
    val cold = files.isEmpty() && loading && failure == null && state.health == null
    if (cold) {
        TvLoadingSkeleton(when {
            favorites -> TvSkeleton.FAVORITES
            music -> TvSkeleton.FILES
            else -> TvSkeleton.HISTORY
        })
    }
    var returnToItem by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(layout.horizontal, layout.contentTop, layout.horizontal, layout.vertical),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 41.dp).focusRequester(header).then(top)
            .tvRemoteKeys { event ->
                if (event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN && files.isNotEmpty()) {
                    returnToItem++
                    true
                } else false
            },
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (nested) TvToolbarAction("上一级", Art.drawable.fileway_ic_arrow_back, { model.backDirectory() })
            Text(when {
                nested -> state.path
                favorites -> "文件收藏"
                else -> state.route.title
            }, Modifier.weight(1f), style = tvTextStyle(24, 32), maxLines = 1, overflow = TextOverflow.StartEllipsis)
            if (!cold) Text("${files.size} 项", style = tvTextStyle(14, 20), color = LocalTvSurfaces.current.secondaryText)
            if (!directory && onMediaPersonal != null) TvButton(if (favorites) "影视收藏" else "影视历史", onMediaPersonal)
            if (!directory && !favorites) {
                val access = state.route == TvRoute.RECENT_ACCESS
                TvButton(if (access) "最近播放" else "最近访问", {
                    model.openTab(if (access) TvRoute.RECENT else TvRoute.RECENT_ACCESS)
                })
            }
            if (directory) TvButton(if (state.sortAscending) "名称升序" else "名称降序", model::toggleOrder,
                icon = Art.drawable.fileway_ic_sort)
            TvToolbarAction("刷新", Art.drawable.fileway_ic_refresh, onRetry, enabled = !loading)
        }
        if (cold) return@Column
        val health = state.health
        val error = health?.message ?: failure
        if (error != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(error, Modifier.weight(1f), color = MaterialTheme.colorScheme.error, style = tvTextStyle(15, 21))
            if (health == null) TvButton("重试", onRetry)
            else {
                TvButton("重新连接", model::reconnect)
                if (health.code == SessionHealthCode.EXPIRED || health.code == SessionHealthCode.ACCOUNT_CHANGED)
                    TvButton("重新登录", model::disconnect)
            }
        }
        if (files.isEmpty()) {
            LaunchedEffect(active, ribbon.enterRevision, restoreRequest) {
                if (active) withFrameNanos { header.requestFocus() }
            }
            if (error == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(when {
                        music -> "此目录暂无音乐"
                        favorites -> "暂无可打开的文件收藏"
                        else -> "暂无${state.route.title}记录"
                    }, style = tvTextStyle(19, 26))
                    if (nested) TvButton("上一级", { model.backDirectory() })
                    else TvButton("浏览文件", { model.openTab(TvRoute.FILES) })
                }
            }
        } else key(model.anchorKey()) {
            val page = model.anchorKey()
            val columns = when {
                music -> 1
                else -> 4
            }
            val anchor = remember(restoreRequest, ribbon.enterRevision, active, state.sortAscending, returnToItem, files) { model.anchor() }
            val target = remember(files, anchor) {
                files.indexOfFirst { it.mediaKey == anchor.key }.takeIf { it >= 0 } ?: anchor.index.coerceIn(files.indices)
            }
            val grid = rememberLazyGridState(anchor.index.coerceIn(files.indices), anchor.offset)
            var selected by remember(target, anchor) { mutableIntStateOf(target) }
            val current = selected.coerceIn(files.indices)
            val requester = remember { FocusRequester() }
            var focused by remember(target) { mutableStateOf(false) }
            var restoring by remember(active, restoreRequest, target, ribbon.enterRevision, returnToItem, state.sortAscending) { mutableStateOf(active) }
            fun allowed() = interactive && model.anchorKey() == page && model.media.state.value.file == null
            fun select(index: Int) {
                selected = index
                model.rememberAnchor(files[index].mediaKey, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
            }
            fun open(index: Int) {
                if (!allowed() || state.busy) return
                select(index)
                model.open(files[index], files)
            }
            fun details(index: Int) {
                if (!allowed()) return
                select(index)
                onDetails(files[index], files)
            }
            LaunchedEffect(restoring, active, target, restoreRequest, ribbon.enterRevision, returnToItem, state.sortAscending) {
                if (restoring && active) {
                    withFrameNanos {}
                    if (grid.layoutInfo.visibleItemsInfo.isNotEmpty() && grid.layoutInfo.visibleItemsInfo.none { it.index == target }) {
                        grid.scrollToItem(target)
                    }
                    restoreBrowseFocus(requester, { focused }, ::allowed) { grid.scrollToItem(target) }
                    restoring = false
                }
            }
            val progress = remember(state.recentPlayback) {
                state.recentPlayback.associateBy { ResourceRef(it.path, it.wirePath, it.name, false, "", 0).mediaKey }
            }
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(if (music) 36.dp else 20.dp)) {
                if (music) {
                    val file = files[current]
                    val track = progress[file.mediaKey]
                    Column(Modifier.weight(.78f).fillMaxHeight()
                        .background(LocalTvSurfaces.current.chrome, RoundedCornerShape(18.dp)).padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            TvThumbnail(model, file, if (music) Modifier.aspectRatio(1f) else Modifier.fillMaxSize(), large = true)
                        }
                        Text(file.name, style = tvTextStyle(18, 24), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val info = listOfNotNull(file.modified.takeIf { it.isNotBlank() }?.let { tvDate(it) },
                            tvSize(file.size).takeIf { file.size > 0 }, "${current + 1} / ${files.size}")
                        Text(if (favorites) file.path else info.joinToString("   ·   "), style = tvTextStyle(14, 19),
                            color = LocalTvSurfaces.current.secondaryText, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                        if (music && track != null && track.durationMs > 0) {
                            MediaProgress(track.positionMs.toFloat() / track.durationMs, Modifier.fillMaxWidth())
                            Text("${tvTime(track.positionMs)} / ${tvTime(track.durationMs)}", style = tvTextStyle(13, 18))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            val prev = if (music) (current - 1 downTo 0).firstOrNull { !files[it].directory } else null
                            val next = if (music) (current + 1..files.lastIndex).firstOrNull { !files[it].directory } else null
                            if (music) TvToolbarAction("上一首", Art.drawable.fileway_ic_skip_previous, { prev?.let(::open) }, enabled = prev != null)
                            TvButton(if (music && !file.directory) "播放" else "打开", { open(current) }, top)
                            if (music) TvToolbarAction("下一首", Art.drawable.fileway_ic_skip_next, { next?.let(::open) }, enabled = next != null)
                            TvToolbarAction("文件详情", Art.drawable.fileway_ic_info, { details(current) })
                        }
                    }
                }
                val gap = if (music) 3.dp else 15.dp
                val dark = LocalTvRibbonDark.current
                val display = LocalTvDisplay.current
                val colors = MaterialTheme.colorScheme
                val focusColor = if (dark) Color(display.focusAccent.focusColorHex) else colors.primary
                val centered = display.fileGridTitleCenter
                val thumbShape = RoundedCornerShape(9.dp)
                LazyVerticalGrid(GridCells.Fixed(columns), state = grid, modifier = Modifier.weight(1f).fillMaxHeight()
                    .background(if (music) LocalTvSurfaces.current.chrome else Color.Transparent, RoundedCornerShape(18.dp)),
                    contentPadding = PaddingValues(if (music) 9.dp else 10.dp), horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalArrangement = Arrangement.spacedBy(gap)) {
                    itemsIndexed(files, key = { _, file -> file.mediaKey }) { index, file ->
                        val track = progress[file.mediaKey]
                        val focus = if (target == index) Modifier.focusRequester(requester) else Modifier
                        var itemFocused by remember { mutableStateOf(false) }
                        TvBrowseAction({ open(index) }, focus.fillMaxWidth().focusProperties {
                            if (index < columns) up = header
                        }.onFocusChanged {
                            itemFocused = it.isFocused
                            if (index == target) focused = it.isFocused
                            if (it.isFocused && allowed() && (!restoring || index == target)) select(index)
                        }.semantics { contentDescription = file.name },
                            showFocusFill = music,
                            containerColor = Color.Transparent,
                            onHold = { details(index) },
                            longPressMillis = state.detailsHoldMillis) {
                            if (music) Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text((index + 1).toString().padStart(2, '0'), style = tvTextStyle(14, 20))
                                Text(file.name, Modifier.weight(1f), style = tvTextStyle(16, 22), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val tail = when {
                                    file.directory -> "文件夹"
                                    track != null && track.durationMs > 0 -> tvTime(track.durationMs)
                                    file.size > 0 -> tvSize(file.size)
                                    else -> ""
                                }
                                Text(tail, style = tvTextStyle(14, 20))
                            } else {
                                val cardBg = when {
                                    !dark -> if (itemFocused) LocalTvPalette.current.selected else Color.White
                                    itemFocused -> Color(0xFF213640)
                                    else -> Color(0xFF14232A)
                                }
                                val cardBorder = when {
                                    itemFocused -> focusColor
                                    !dark -> Color(0xFF38515D).copy(alpha = .14f)
                                    else -> Color.White.copy(alpha = .10f)
                                }
                                Column(
                                    Modifier.fillMaxWidth()
                                        .drawBehind {
                                            if (itemFocused && dark) {
                                                val outset = 2.5.dp.toPx()
                                                drawRoundRect(
                                                    color = focusColor.copy(alpha = 0.28f),
                                                    topLeft = Offset(-outset, -outset),
                                                    size = Size(size.width + outset * 2, size.height + outset * 2),
                                                    cornerRadius = CornerRadius(14.5.dp.toPx()),
                                                )
                                            }
                                        }
                                        .clip(TvShape)
                                        .background(cardBg)
                                        .border(if (itemFocused) 2.dp else .75.dp, cardBorder, TvShape),
                                ) {
                                    Box(
                                        Modifier.fillMaxWidth()
                                            .padding(start = 6.dp, end = 6.dp, top = 6.dp)
                                            .aspectRatio(if (favorites) 16f / 10f else 16f / 9f)
                                            .clip(thumbShape),
                                    ) {
                                        TvThumbnail(model, file, Modifier.fillMaxSize(), shape = thumbShape, contentScale = ContentScale.Crop)
                                        if (state.route == TvRoute.RECENT && track != null && track.durationMs > 0)
                                            MediaProgress(track.positionMs.toFloat() / track.durationMs, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                                    }
                                    Column(
                                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
                                    ) {
                                        Text(
                                            file.name,
                                            Modifier.fillMaxWidth(),
                                            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                                            style = tvTextStyle(14.5f, 20f, FontWeight.Medium),
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.MiddleEllipsis,
                                        )
                                        if (favorites) Text(
                                            file.path.substringBeforeLast('/').ifBlank { "/" },
                                            Modifier.fillMaxWidth(),
                                            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                                            style = tvTextStyle(12, 16),
                                            color = LocalTvSurfaces.current.secondaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.StartEllipsis,
                                        )
                                        else if (state.route == TvRoute.RECENT && track != null) Text(
                                            tvTime(track.positionMs) + if (track.durationMs > 0) " / ${tvTime(track.durationMs)}" else "",
                                            Modifier.fillMaxWidth(),
                                            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                                            style = tvTextStyle(13, 18),
                                            color = LocalTvSurfaces.current.secondaryText,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
