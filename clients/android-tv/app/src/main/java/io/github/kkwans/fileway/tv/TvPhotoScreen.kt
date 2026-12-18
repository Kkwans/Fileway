package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.app.*
import io.github.kkwans.nasfilebrowser.data.SessionHealthCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Photos are playable rows. An album represents a currently listed directory,
 * never the cover file itself. Unknown folders remain reachable in the picker. */
@Composable
internal fun TvPhotoScreen(
    model: TvModel, state: TvState, files: List<ResourceRef>, recent: RecentAccessState,
    loading: Boolean, failure: String?, restoreRequest: Int, onRetry: () -> Unit,
    onDetails: (ResourceRef, List<ResourceRef>) -> Unit,
) {
    val layout = LocalTvLayout.current
    val ribbon = LocalTvRibbon.current
    val owner = model.context ?: return
    val interactive = LocalTvInteractive.current
    val page = model.anchorKey()
    val health = state.health
    val blocked = health?.code == SessionHealthCode.EXPIRED || health?.code == SessionHealthCode.ACCOUNT_CHANGED
    val (folders, images) = remember(files, blocked) {
        if (blocked) emptyList<ResourceRef>() to emptyList() else files.partition { it.directory }
    }
    val hints = remember(owner, page, folders, recent.items, state.hideHashFolders, loading, interactive) {
        if (!interactive || loading || blocked) emptyList() else model.photoCovers.candidates(state.wirePath, folders,
            recent.items.takeIf { recent.scope == owner.owner }.orEmpty(), state.hideHashFolders)
    }
    var albums by remember(owner, page, hints) { mutableStateOf<List<TvPhotoAlbum>?>(if (hints.isEmpty()) emptyList() else null) }
    LaunchedEffect(owner, page, hints) {
        if (hints.isEmpty()) return@LaunchedEffect
        val verified = try {
            withContext(Dispatchers.Default) {
                val rows = owner.api.resourceBatch(hints.map { it.cover.path }, hints.map { it.cover.wirePath })
                ensureActive()
                verifiedTvPhotoAlbums(hints, rows)
            }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            // Covers are optional. The directory picker works on older servers too.
            emptyList()
        }
        if (model.context === owner && page == model.anchorKey()) albums = verified
    }
    val covers = remember(albums) { albums.orEmpty().associate { it.directory.mediaKey to it.cover } }
    val gallery = remember(images, albums) { images + albums.orEmpty().map { it.directory } }
    var picker by remember(page, interactive, blocked, state.hideHashFolders) { mutableStateOf(false) }
    var large by remember { mutableStateOf(false) }
    // Full-screen playback retains the page anchor, not active grid leases.
    if (!interactive) return
    val active = ribbon.bodyActive && LocalWindowInfo.current.isWindowFocused && !picker
    val header = remember { FocusRequester() }
    val empty = remember { FocusRequester() }
    var enter by remember { mutableIntStateOf(0) }
    var selected by remember(page) { mutableStateOf(TvDirectorySelection(model.anchor().key, -1)) }
    val current = remember(gallery, selected) { gallery.getOrNull(selected.resolve(gallery, 0)) }
    fun canUse() = model.context === owner && model.anchorKey() == page && model.media.state.value.file == null &&
        interactive && !blocked && !model.state.value.busy
    fun open(item: ResourceRef) {
        if (!canUse()) return
        model.open(item, images)
    }
    fun details(item: ResourceRef) {
        if (canUse()) onDetails(item, images)
    }
    val waiting = loading || albums == null
    val error = health?.message ?: failure
    val showBusy = delayedBusy(waiting)
    if (picker && folders.isNotEmpty()) {
        ribbon.Hide()
        TvPanel("相册目录", { picker = false }) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(folders, key = { it.mediaKey }) { folder ->
                    TvOptionRow(folder.name, {
                        picker = false
                        model.rememberAnchor(folder.mediaKey, 0, 0)
                        open(folder)
                    }, icon = Art.drawable.fileway_ic_folder, destination = true)
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(layout.horizontal, layout.contentTop, layout.horizontal, layout.vertical),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().focusRequester(header).focusProperties { up = ribbon.up }
            .tvRemoteKeys { event ->
                if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && !waiting && error == null) {
                    enter++
                    true
                } else false
            }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state.path != "/") TvToolbarAction("上一级", Art.drawable.fileway_ic_arrow_back, { model.backDirectory() })
            Column(Modifier.weight(1f)) {
                Text(if (state.path == "/") "图片" else state.path.trim('/').replace("/", "  /  "),
                    style = tvTextStyle(22, 30, FontWeight.Medium),
                    maxLines = 1, overflow = TextOverflow.StartEllipsis)
                if (gallery.isNotEmpty()) Text(listOfNotNull(
                    "${images.size} 张照片".takeIf { images.isNotEmpty() },
                    "${covers.size} 个相册".takeIf { covers.isNotEmpty() },
                ).joinToString("  ·  "), style = tvTextStyle(13, 18), color = LocalTvSurfaces.current.secondaryText)
            }
            if (folders.isNotEmpty() && gallery.isNotEmpty()) TvButton("相册目录", { picker = true },
                icon = Art.drawable.fileway_ic_folder, enabled = !loading)
            if (current != null) {
                TvToolbarAction("查看详情", Art.drawable.fileway_ic_info, { details(current) })
                TvButton(if (state.sortAscending) "名称升序" else "名称降序", model::toggleOrder, icon = Art.drawable.fileway_ic_sort)
                TvToolbarAction(if (large) "切换网格" else "显示大图",
                    if (large) Art.drawable.fileway_ic_layout_cover else Art.drawable.fileway_ic_layout_list,
                    { large = !large })
            }
            TvToolbarAction("刷新", Art.drawable.fileway_ic_refresh, onRetry, enabled = !loading)
        }
        if (error != null) Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(error, Modifier.weight(1f), style = tvTextStyle(15, 21), color = MaterialTheme.colorScheme.error)
            if (health == null) TvButton("重试", onRetry, Modifier.focusRequester(empty))
            else {
                TvButton("重新连接", model::reconnect, Modifier.focusRequester(empty))
                if (blocked) TvButton("重新登录", model::disconnect)
            }
        }
        if (current == null) {
            LaunchedEffect(active, waiting, restoreRequest, enter, error) {
                if (active && !waiting) withFrameNanos { runCatching { empty.requestFocus() } }
            }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (waiting && showBusy) TvLoadingLabel(if (loading) "正在打开目录" else "正在读取相册")
                else if (!waiting && error == null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(painterResource(Art.drawable.fileway_ic_image), null, Modifier.size(48.dp),
                            tint = LocalTvSurfaces.current.secondaryText)
                        Text(if (folders.isEmpty()) "这里还没有照片" else "选择存放照片的目录",
                            style = tvTextStyle(21, 29, FontWeight.Medium))
                        if (folders.isNotEmpty()) {
                            Text("打开有照片的目录后，会在这里显示相册封面。",
                                style = tvTextStyle(15, 22), color = LocalTvSurfaces.current.secondaryText)
                            TvButton("相册目录", { picker = true }, Modifier.focusRequester(empty), icon = Art.drawable.fileway_ic_folder)
                        } else if (state.path != "/") {
                            TvButton("返回上一级", { model.backDirectory() }, Modifier.focusRequester(empty))
                        } else TvButton("浏览文件", { model.openTab(TvRoute.FILES) }, Modifier.focusRequester(empty))
                    }
                }
            }
        } else key(page, large) {
            // A small album should fill the room it has. Count known candidates
            // before verification so a late cover cannot resize every photo.
            val slots = images.size + hints.size
            val columns = if (large) 3 else slots.coerceIn(1, 4)
            val single = columns == 1
            val anchor = remember(active, restoreRequest, enter, ribbon.enterRevision, state.sortAscending) { model.anchor() }
            val target = remember(gallery, anchor) { gallery.indexOfFirst { it.mediaKey == anchor.key }
                .takeIf { it >= 0 } ?: anchor.index.coerceIn(gallery.indices) }
            val grid = rememberLazyGridState(anchor.index.coerceIn(gallery.indices), anchor.offset)
            val requester = remember { FocusRequester() }
            var focused by remember { mutableStateOf<String?>(null) }
            var restoring by remember(active, enter, restoreRequest, ribbon.enterRevision, state.sortAscending) {
                mutableStateOf(active)
            }
            LaunchedEffect(active, restoring, target, loading, albums == null, restoreRequest, enter, ribbon.enterRevision) {
                if (!active || !restoring || loading || (albums == null && anchor.key.isNotBlank() && images.none { it.mediaKey == anchor.key }))
                    return@LaunchedEffect
                restoreBrowseFocus(requester, { focused == gallery[target].mediaKey }, ::canUse) { grid.scrollToItem(target) }
                restoring = false
            }
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally)) {
                if (large) Column(Modifier.weight(1.2f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvThumbnail(model, covers[current.mediaKey] ?: current, Modifier.weight(1f).fillMaxWidth(), large = true)
                    Text(current.name, style = tvTextStyle(16, 22, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                }
                val gridWidth = if (single) Modifier.widthIn(max = (layout.height - layout.contentTop -
                    layout.vertical - 82.dp).coerceAtLeast(100.dp) * (16f / 9f)).fillMaxWidth()
                    else Modifier.weight(1f)
                LazyVerticalGrid(GridCells.Fixed(columns), gridWidth.fillMaxHeight(), state = grid,
                    contentPadding = PaddingValues(5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(gallery, key = { _, file -> file.mediaKey }) { index, file ->
                        val id = file.mediaKey
                        val focus = if (index == target) Modifier.focusRequester(requester) else Modifier
                        fun select() {
                            selected = TvDirectorySelection(id, index)
                            model.rememberAnchor(id, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                        }
                        TvBrowseAction({ if (canUse()) { select(); open(file) } },
                            focus.fillMaxWidth().aspectRatio(when {
                                single -> 16f / 9f
                                large || columns == 2 -> 1.3f
                                else -> 1.55f
                            })
                                .focusProperties { if (index < columns) up = header }
                                .onFocusChanged {
                                    if (it.isFocused) {
                                        focused = id
                                        if ((!restoring || index == target) && canUse()) select()
                                    } else if (focused == id) focused = null
                                }.semantics { contentDescription = file.name },
                            onHold = { if (canUse()) { select(); details(file) } }, longPressMillis = state.detailsHoldMillis,
                            focusedScale = 1.025f) {
                            Box(Modifier.fillMaxSize().clip(TvShape)) {
                                TvThumbnail(model, covers[id] ?: file, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                if (file.directory || (focused == id && !large)) {
                                    Row(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .82f))))
                                        .padding(start = 10.dp, top = 20.dp, end = 10.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (file.directory) Icon(painterResource(Art.drawable.fileway_ic_folder),
                                            "相册", Modifier.size(17.dp), tint = Color.White)
                                        Text(file.name, style = tvTextStyle(14, 20, FontWeight.Medium), color = Color.White,
                                            maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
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
