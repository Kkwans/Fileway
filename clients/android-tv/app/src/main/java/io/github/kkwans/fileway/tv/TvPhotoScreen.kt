package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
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
    val probedCovers = remember(owner.owner) { mutableStateMapOf<String, ResourceRef?>() }
    val covers = remember(albums, probedCovers.toMap()) {
        buildMap<String, ResourceRef> {
            albums.orEmpty().forEach { put(it.directory.mediaKey, it.cover) }
            probedCovers.forEach { (k, v) -> if (v != null && k !in this) put(k, v) }
        }
    }
    LaunchedEffect(owner, page, folders, albums, interactive, blocked) {
        if (!interactive || blocked || loading || folders.isEmpty()) return@LaunchedEffect
        val missing = folders.filter { it.mediaKey !in covers && it.mediaKey !in probedCovers }.take(24)
        for (folder in missing) {
            ensureActive()
            val found = runCatching {
                withContext(Dispatchers.IO) {
                    TvModel.directoryFiles(owner.api.browseDirectory(folder.wirePath))
                        .firstOrNull { !it.directory && it.mediaKind() == MediaKind.IMAGE }
                }
            }.getOrNull()
            if (found != null) {
                probedCovers[folder.mediaKey] = found
                model.photoCovers.record(folder.wirePath, found)
            } else {
                probedCovers[folder.mediaKey] = null
            }
        }
    }
    val gallery = remember(folders, images, covers) {
        val sortedFolders = folders.sortedWith(
            compareByDescending<ResourceRef> { it.mediaKey in covers }
                .thenBy { it.name.startsWith(".") }
        )
        sortedFolders + images
    }
    var picker by remember(page, interactive, blocked, state.hideHashFolders) { mutableStateOf(false) }
    val display = LocalTvDisplay.current
    val viewMode = display.photoViewMode
    val backFocus = remember { FocusRequester() }
    var keepBackFocus by remember { mutableStateOf(false) }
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
            }, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state.path != "/") TvToolbarAction(
                "上一级",
                Art.drawable.fileway_ic_arrow_back,
                {
                    keepBackFocus = true
                    model.backDirectory()
                },
                Modifier.focusRequester(backFocus),
            )
            Column(Modifier.weight(1f)) {
                Text(if (state.path == "/") "图片" else state.path.trim('/').replace("/", "  /  "),
                    style = tvTextStyle(22, 30, FontWeight.SemiBold),
                    maxLines = 1, overflow = TextOverflow.StartEllipsis)
                if (gallery.isNotEmpty()) Text(listOfNotNull(
                    "${folders.size} 个相册".takeIf { folders.isNotEmpty() },
                    "${images.size} 张照片".takeIf { images.isNotEmpty() },
                ).joinToString("  ·  "), style = tvTextStyle(13, 18), color = LocalTvSurfaces.current.secondaryText)
            }
            if (current != null) {
                TvButton(if (state.sortAscending) "名称升序" else "名称降序", model::toggleOrder, icon = Art.drawable.fileway_ic_sort)
                val nextMode = when (viewMode) {
                    TvPhotoViewMode.GRID -> TvPhotoViewMode.GALLERY
                    TvPhotoViewMode.GALLERY -> TvPhotoViewMode.LIST
                    TvPhotoViewMode.LIST -> TvPhotoViewMode.GRID
                }
                TvButton(
                    viewMode.label,
                    { model.setDisplayPreferences(display.copy(photoViewMode = nextMode)) },
                    icon = when (viewMode) {
                        TvPhotoViewMode.GRID -> Art.drawable.fileway_ic_layout_cover
                        TvPhotoViewMode.GALLERY -> Art.drawable.fileway_ic_layout_large
                        TvPhotoViewMode.LIST -> Art.drawable.fileway_ic_layout_list
                    },
                )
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
        } else key(page, viewMode, display.photoColumns) {
            val columns = when (viewMode) {
                TvPhotoViewMode.GRID -> display.photoColumns.coerceIn(2, 6)
                TvPhotoViewMode.GALLERY -> 2
                TvPhotoViewMode.LIST -> 1
            }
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
                if (!active || !restoring || loading) return@LaunchedEffect
                if (keepBackFocus && state.path != "/") {
                    withFrameNanos { }
                    if (runCatching { backFocus.requestFocus() }.getOrDefault(false)) {
                        restoring = false
                        return@LaunchedEffect
                    }
                }
                keepBackFocus = false
                restoreBrowseFocus(requester, { focused == gallery[target].mediaKey }, ::canUse) { grid.scrollToItem(target) }
                restoring = false
            }
            LazyVerticalGrid(
                GridCells.Fixed(columns),
                Modifier.fillMaxSize(),
                state = grid,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(if (viewMode == TvPhotoViewMode.LIST) 8.dp else 14.dp),
            ) {
                itemsIndexed(gallery, key = { _, file -> file.mediaKey }) { index, file ->
                    val id = file.mediaKey
                    val isFocused = focused == id
                    val cover = covers[id]
                    val focus = if (index == target) Modifier.focusRequester(requester) else Modifier
                    fun select() {
                        selected = TvDirectorySelection(id, index)
                        model.rememberAnchor(id, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                    }
                    if (viewMode == TvPhotoViewMode.LIST) {
                        val dateText = file.modified.takeIf { it.isNotBlank() }?.let { tvDate(it).take(10) }
                        TvBrowseAction(
                            { if (canUse()) { keepBackFocus = false; select(); open(file) } },
                            focus.fillMaxWidth().height(64.dp)
                                .focusProperties { if (index < columns) up = header }
                                .onFocusChanged {
                                    if (it.isFocused) {
                                        keepBackFocus = false
                                        focused = id
                                        if ((!restoring || index == target) && canUse()) select()
                                    } else if (focused == id) focused = null
                                }.semantics { contentDescription = file.name },
                            showFocusFill = false,
                            onHold = { if (canUse()) { select(); details(file) } },
                            longPressMillis = state.detailsHoldMillis,
                        ) {
                            Row(
                                Modifier.fillMaxSize()
                                    .clip(TvShape)
                                    .background(if (isFocused) Color(0xFF213640) else Color(0xFF14232A))
                                    .border(
                                        width = if (isFocused) 2.dp else .75.dp,
                                        color = if (isFocused) Color(display.focusAccent.focusColorHex) else Color.White.copy(alpha = .10f),
                                        shape = TvShape,
                                    )
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Box(Modifier.size(72.dp, 46.dp).clip(RoundedCornerShape(8.dp))) {
                                    if (cover != null || !file.directory) {
                                        TvThumbnail(model, cover ?: file, Modifier.fillMaxSize(), shape = RoundedCornerShape(8.dp), contentScale = ContentScale.Crop)
                                    } else {
                                        Box(Modifier.fillMaxSize().background(Color(0xFF23261F)), contentAlignment = Alignment.Center) {
                                            Icon(painterResource(Art.drawable.fileway_ic_folder_filled), null, Modifier.size(26.dp), tint = Color(0xFFE6B86A))
                                        }
                                    }
                                }
                                Text(file.name, Modifier.weight(1f), style = tvTextStyle(15.5f, 22f, FontWeight.Medium), color = Color.White, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                                Text(if (file.directory) "相册" else tvSize(file.size), style = tvTextStyle(13f, 18f), color = LocalTvSurfaces.current.secondaryText)
                                if (dateText != null) Text(dateText, style = tvTextStyle(13f, 18f), color = LocalTvSurfaces.current.secondaryText.copy(alpha = .75f))
                            }
                        }
                    } else {
                        TvBrowseAction(
                            { if (canUse()) { keepBackFocus = false; select(); open(file) } },
                            focus.fillMaxWidth().aspectRatio(if (viewMode == TvPhotoViewMode.GALLERY) 1.65f else 1.42f)
                                .focusProperties { if (index < columns) up = header }
                                .onFocusChanged {
                                    if (it.isFocused) {
                                        keepBackFocus = false
                                        focused = id
                                        if ((!restoring || index == target) && canUse()) select()
                                    } else if (focused == id) focused = null
                                }.semantics { contentDescription = file.name },
                            showFocusFill = false,
                            onHold = { if (canUse()) { select(); details(file) } },
                            longPressMillis = state.detailsHoldMillis,
                            focusedScale = 1.035f,
                        ) {
                            Box(
                                Modifier.fillMaxSize()
                                    .clip(TvShape)
                                    .background(Color(0xFF132026))
                                    .border(
                                        width = if (isFocused) 2.5.dp else .75.dp,
                                        color = if (isFocused) Color(display.focusAccent.focusColorHex) else Color.White.copy(alpha = .09f),
                                        shape = TvShape,
                                    ),
                            ) {
                                if (cover != null || !file.directory) {
                                    TvThumbnail(model, cover ?: file, Modifier.fillMaxSize(), shape = RoundedCornerShape(0.dp), contentScale = ContentScale.Crop)
                                } else {
                                    Box(
                                        Modifier.fillMaxSize().background(
                                            Brush.verticalGradient(listOf(Color(0xFF272A22), Color(0xFF161D1F)))
                                        ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painterResource(Art.drawable.fileway_ic_folder_filled),
                                            null,
                                            Modifier.padding(bottom = 18.dp).size(if (viewMode == TvPhotoViewMode.GALLERY) 84.dp else 68.dp),
                                            tint = Color(0xFFE6B86A),
                                        )
                                    }
                                }
                            if (file.directory || isFocused) {
                                val dateText = file.modified.takeIf { it.isNotBlank() }?.let { tvDate(it).take(10) }
                                Row(
                                    Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .85f))))
                                        .padding(start = 12.dp, top = 26.dp, end = 12.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (file.directory) Icon(
                                            painterResource(Art.drawable.fileway_ic_folder_filled),
                                            "相册",
                                            Modifier.size(16.dp),
                                            tint = Color(0xFFE6B86A),
                                        )
                                        Text(
                                            file.name,
                                            style = tvTextStyle(13.5f, 18f, FontWeight.Medium),
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.MiddleEllipsis,
                                        )
                                    }
                                    if (dateText != null && file.directory) {
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            dateText,
                                            style = tvTextStyle(11.5f, 15f),
                                            color = Color.White.copy(alpha = .68f),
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
}
