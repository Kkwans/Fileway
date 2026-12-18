package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.*

/** Authorized catalogue records and file history stay in separate scopes. */
@Composable
internal fun TvPersonalLibrary(
    favorites: Boolean,
    cards: List<TvMediaCard>,
    resume: List<TvMediaContinueItem>,
    imageLoader: ImageLoader,
    loading: Boolean,
    error: String?,
    fileMode: () -> Unit,
    retry: () -> Unit,
    more: (() -> Unit)?,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
    onResume: (String) -> Unit,
) {
    val layout = LocalTvLayout.current
    val ribbon = LocalTvRibbon.current
    val binding = LocalTvMediaFocusBinding.current
    val colors = LocalMediaColors.current
    val kind = if (favorites) "favorite" else "history"
    val records = if (favorites) cards else resume.map { it.item }
    val identifiers = if (favorites) cards.map { it.id } else resume.map { it.id }
    val request = binding?.targetId?.takeIf { binding.targetOrigin == kind }
    val grid = rememberLazyGridState()
    val header = remember { FocusRequester() }
    val content = remember { FocusRequester() }
    var picked by rememberSaveable(kind) { mutableStateOf<String?>(null) }
    val index = identifiers.indexOf(request ?: picked).coerceAtLeast(0)
    val card = records.getOrNull(index)
    val currentMore by rememberUpdatedState(more)
    LaunchedEffect(grid, loading, more != null, error, identifiers.size) {
        if (loading || more == null || error != null) return@LaunchedEffect
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { if (it >= 0 && it >= identifiers.size - 4) currentMore?.invoke() }
    }
    LaunchedEffect(index, request, identifiers.size) {
        if (request != null && card != null && grid.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            grid.scrollToItem(index)
        }
    }
    if (loading && records.isEmpty()) {
        TvLoadingSkeleton(if (favorites) TvSkeleton.FAVORITES else TvSkeleton.HISTORY)
    }
    Column(Modifier.fillMaxSize().padding(layout.horizontal, layout.contentTop, layout.horizontal, layout.vertical)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 41.dp).focusGroup(),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (favorites) "我的收藏" else "最近观看", Modifier.weight(1f), style = MediaType.pageTitle)
            val controls = Modifier.focusProperties {
                up = ribbon.up
                if (card != null) down = content
            }
            TvRibbonAction(retry, controls.focusRequester(header).tvMediaReturnFocus("catalog", kind),
                selected = true, quiet = true) {
                Text(if (favorites) "影视收藏" else "继续观看", style = MediaType.action)
            }
            MediaQuietAction(if (favorites) "文件收藏" else "文件记录", fileMode, controls)
        }
        Spacer(Modifier.height(12.dp))
        if (loading && records.isEmpty()) return@Column
        if (error != null) MediaStatus(error, retry, compact = card != null)
        if (card == null) {
            if (error == null) Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
                Text(if (favorites) "还没有收藏的作品" else "暂时没有可以续播的作品", style = MediaType.sectionTitle)
                MediaAction("浏览片库", ribbon.showLibrary, primary = true)
            }
            return@Column
        }
        val lead = if (favorites && layout.contentWidth > 615.dp) layout.contentWidth * .41f else 0.dp
        val columns = if (favorites) 3 else if (layout.contentWidth > 690.dp) 4 else 3
        val gap = 15.dp
        val width = (layout.contentWidth - lead - (if (lead > 0.dp) 23.dp else 0.dp) - gap * (columns - 1)) / columns
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(23.dp)) {
            if (lead > 0.dp) {
                val preview = cinemaPreview(card, records, 75)
                Column(Modifier.width(lead).clip(RoundedCornerShape(18.dp))
                    .background(colors.surface.copy(alpha = .92f)).verticalScroll(rememberScrollState())) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1.86f)) {
                        MediaArtwork(preview.backdrop ?: preview.poster, imageLoader, Modifier.matchParentSize(),
                            fallbackTitle = preview.title)
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent,
                            Color.Black.copy(alpha = .8f)), startY = 90f)))
                        Text(preview.title, Modifier.align(Alignment.BottomStart).padding(16.dp), color = Color.White,
                            style = MediaType.pageTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val meta = listOfNotNull(preview.yearLabel, preview.countryLabel, preview.genreLabel,
                            preview.extentLabel).joinToString(" · ")
                        if (meta.isNotBlank()) Text(meta, style = MediaType.secondary, color = colors.secondary,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        preview.overview?.takeIf(String::isNotBlank)?.let {
                            Text(it, style = MediaType.body, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (card.canPlay) MediaAction(if (card.progress != null) "继续播放" else "播放影片",
                                { onPlay(card.id) }, primary = true, icon = Art.drawable.fileway_ic_play_filled)
                            MediaIconAction("作品详情", { onOpen(card.id) }, Art.drawable.fileway_ic_info)
                        }
                    }
                }
            }
            LazyVerticalGrid(GridCells.Fixed(columns), state = grid, verticalArrangement = Arrangement.spacedBy(18.dp),
                horizontalArrangement = Arrangement.spacedBy(gap), contentPadding = PaddingValues(vertical = 8.dp),
                modifier = Modifier.weight(1f).fillMaxHeight()) {
                itemsIndexed(records, key = { i, _ -> identifiers[i] }, contentType = { _, _ -> kind }) { i, item ->
                    val id = identifiers[i]
                    val history = if (favorites) null else resume[i]
                    CinemaTile(item, imageLoader, width, history, library = favorites, picked = picked == id,
                        modifier = Modifier.then(if (i == index) Modifier.focusRequester(content) else Modifier)
                            .focusProperties { if (i < columns) up = header }
                            .onFocusChanged { if (it.isFocused) picked = id }.tvMediaReturnFocus(id, kind)) {
                        if (history != null && !history.removing && item.canPlay) onResume(id) else onOpen(item.id)
                    }
                }
                if (more != null) item(key = "more", contentType = "more") {
                    MediaQuietAction(if (loading) "加载中…" else "更多", more, enabled = !loading)
                }
            }
        }
    }
}
