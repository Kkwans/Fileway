package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import io.github.kkwans.nasfilebrowser.data.SearchScope
import io.github.kkwans.nasfilebrowser.data.SessionHealthCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val osSystemRootNames = setOf(
    "bin", "boot", "dev", "etc", "lib", "lib32", "lib64", "libx32",
    "proc", "root", "run", "sbin", "srv", "sys", "tmp", "usr", "var",
    "opt", "mnt", "media", "lost+found", "snap", "cdrom", "initrd",
    "data", "docker", "daemon.json",
)

private val ignoredAlbumSegments = setOf(
    "@eadir", "@thumbnail", "@tmp", "@upload", "@search", "@appstore", "@docker",
    "#recycle", ".recycle", ".git", ".cache", "node_modules", "thumbnails", ".thumbnails",
    "openclaw", "dockerproject", "docker-apps", "project",
)

private data class TvDiscoveredAlbum(
    val directory: ResourceRef,
    val cover: ResourceRef,
    val photoCount: Int,
    val latestModified: String,
)

private object TvPhotoAlbumCache {
    var owner: String = ""
    var albums: List<TvDiscoveredAlbum> = emptyList()
    var scanned: Boolean = false
}

private fun hasIgnoredAlbumSegment(path: String): Boolean {
    return path.split('/').any { seg ->
        seg.isNotEmpty() && (
            seg.startsWith(".") ||
                seg.startsWith("@") ||
                seg.startsWith("#") ||
                seg.lowercase() in ignoredAlbumSegments
            )
    }
}

private fun isUserPhotoRoot(folder: ResourceRef): Boolean {
    if (!folder.directory) return false
    val name = folder.name
    if (name.startsWith(".") || name.startsWith("@") || name.startsWith("#")) return false
    if ('.' in name) return false
    return name.lowercase() !in osSystemRootNames
}

/** At root ("/"), Photos aggregates real image albums via server-side `type:image` search
 * across non-system user roots (never listing Linux OS folders like /bin, /boot, /etc).
 * Manual folder browsing stays available behind the unified "目录" toolbar button. */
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
    val isRoot = state.path == "/"
    val health = state.health
    val blocked = health?.code == SessionHealthCode.EXPIRED || health?.code == SessionHealthCode.ACCOUNT_CHANGED
    val (rawFolders, images) = remember(files, blocked) {
        if (blocked) emptyList<ResourceRef>() to emptyList() else files.partition { it.directory }
    }
    val folders = remember(rawFolders, isRoot, state.hideHashFolders) {
        rawFolders.filter { folder ->
            folder.visibleInTvBrowser(state.hideHashFolders) && (!isRoot || isUserPhotoRoot(folder))
        }
    }

    // Immediate seed from recent access images so albums show fast before search finishes.
    val recentSeed = remember(owner.owner, recent.items, isRoot) {
        if (!isRoot || recent.scope != owner.owner) emptyList()
        else {
            val grouped = linkedMapOf<String, MutableList<ResourceRef>>()
            for (entry in recent.items) {
                if (!entry.openable || entry.isDir) continue
                val ref = entry.resource()
                if (ref.mediaKind() != MediaKind.IMAGE) continue
                if (hasIgnoredAlbumSegment(ref.path)) continue
                val parentPath = ref.path.substringBeforeLast('/').ifBlank { "/" }
                if (parentPath == "/") continue
                grouped.getOrPut(parentPath) { mutableListOf() }.add(ref)
            }
            grouped.mapNotNull { (parentPath, items) ->
                val first = items.firstOrNull() ?: return@mapNotNull null
                val parentWire = first.wirePath.substringBeforeLast('/').ifBlank { return@mapNotNull null }
                val latest = items.maxOfOrNull { it.modified }.orEmpty()
                val dirName = parentPath.substringAfterLast('/').ifBlank { parentPath }
                TvDiscoveredAlbum(
                    directory = ResourceRef(parentPath, parentWire, dirName, true, "", 0L, latest),
                    cover = first,
                    photoCount = items.size,
                    latestModified = latest,
                )
            }
        }
    }

    var scanNonce by remember { mutableIntStateOf(0) }
    var scanning by remember(owner.owner, isRoot, scanNonce) {
        mutableStateOf(isRoot && !blocked && (!TvPhotoAlbumCache.scanned || TvPhotoAlbumCache.owner != owner.owner))
    }
    var discovered by remember(owner.owner, isRoot) {
        mutableStateOf(
            if (isRoot && TvPhotoAlbumCache.owner == owner.owner && TvPhotoAlbumCache.scanned) {
                TvPhotoAlbumCache.albums
            } else recentSeed,
        )
    }

    LaunchedEffect(owner, isRoot, folders, scanNonce, interactive, blocked) {
        if (!isRoot || !interactive || blocked || loading) return@LaunchedEffect
        if (TvPhotoAlbumCache.scanned && TvPhotoAlbumCache.owner == owner.owner && scanNonce == 0) {
            discovered = TvPhotoAlbumCache.albums
            scanning = false
            return@LaunchedEffect
        }
        val userRoots = folders.take(8)
        if (userRoots.isEmpty()) {
            scanning = false
            return@LaunchedEffect
        }
        scanning = true
        try {
            val result = withContext(Dispatchers.IO) {
                val grouped = linkedMapOf<String, MutableList<ResourceRef>>()
                val seenWire = mutableSetOf<String>()
                for (root in userRoots) {
                    ensureActive()
                    var countForRoot = 0
                    try {
                        owner.api.search(root.path, root.wirePath, "type:image", SearchScope.RECURSIVE).collect { update ->
                            ensureActive()
                            for (sr in update.items) {
                                if (sr.directory) continue
                                val ref = sr.resource(root.path, root.wirePath) ?: continue
                                if (ref.mediaKind() != MediaKind.IMAGE) continue
                                if (hasIgnoredAlbumSegment(ref.path)) continue
                                if (!seenWire.add(ref.wirePath)) continue
                                val parentPath = ref.path.substringBeforeLast('/').ifBlank { "/" }
                                if (parentPath == "/") continue
                                grouped.getOrPut(parentPath) { mutableListOf() }.add(ref)
                                countForRoot++
                                if (countForRoot >= 600) break
                            }
                            if (update.done || countForRoot >= 600) return@collect
                        }
                    } catch (err: Exception) {
                        if (err is CancellationException) throw err
                    }
                }
                grouped.mapNotNull { (parentPath, items) ->
                    val cover = items.maxByOrNull { it.modified } ?: items.firstOrNull() ?: return@mapNotNull null
                    val parentWire = cover.wirePath.substringBeforeLast('/').ifBlank { return@mapNotNull null }
                    val dirName = parentPath.substringAfterLast('/').ifBlank { parentPath }
                    TvDiscoveredAlbum(
                        directory = ResourceRef(parentPath, parentWire, dirName, true, "", 0L, cover.modified),
                        cover = cover,
                        photoCount = items.size,
                        latestModified = cover.modified,
                    )
                }.sortedByDescending { it.latestModified }
            }
            if (model.context === owner) {
                result.forEach { model.photoCovers.record(it.directory.wirePath, it.cover) }
                TvPhotoAlbumCache.owner = owner.owner
                TvPhotoAlbumCache.albums = result
                TvPhotoAlbumCache.scanned = true
                discovered = result
            }
        } catch (err: Exception) {
            if (err is CancellationException) throw err
        } finally {
            if (model.context === owner) scanning = false
        }
    }

    val sortedAlbums = remember(discovered, state.sortAscending) {
        if (state.sortAscending) discovered.sortedBy { it.directory.name.lowercase() }
        else discovered.sortedByDescending { it.directory.name.lowercase() }
    }
    val albumByKey = remember(sortedAlbums) { sortedAlbums.associateBy { it.directory.mediaKey } }
    val totalPhotos = remember(sortedAlbums) { sortedAlbums.sumOf { it.photoCount } }

    // Inside a specific album folder, show its direct photos + non-hidden subfolders.
    val hints = remember(owner, page, isRoot, folders, recent.items, state.hideHashFolders, loading, interactive) {
        if (isRoot || !interactive || loading || blocked) emptyList()
        else model.photoCovers.candidates(
            state.wirePath, folders,
            recent.items.takeIf { recent.scope == owner.owner }.orEmpty(), state.hideHashFolders,
        )
    }
    var verifiedAlbums by remember(owner, page, hints) {
        mutableStateOf<List<TvPhotoAlbum>?>(if (hints.isEmpty()) emptyList() else null)
    }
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
            emptyList()
        }
        if (model.context === owner && page == model.anchorKey()) verifiedAlbums = verified
    }
    val probedCovers = remember(owner.owner) { mutableStateMapOf<String, ResourceRef?>() }
    val covers = remember(verifiedAlbums, probedCovers.toMap()) {
        buildMap<String, ResourceRef> {
            verifiedAlbums.orEmpty().forEach { put(it.directory.mediaKey, it.cover) }
            probedCovers.forEach { (k, v) -> if (v != null && k !in this) put(k, v) }
        }
    }
    LaunchedEffect(owner, page, isRoot, folders, verifiedAlbums, interactive, blocked) {
        if (isRoot || !interactive || blocked || loading || folders.isEmpty()) return@LaunchedEffect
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

    val gallery = remember(isRoot, sortedAlbums, folders, images, covers) {
        if (isRoot) sortedAlbums.map { it.directory }
        else {
            val sortedFolders = folders.sortedWith(
                compareByDescending<ResourceRef> { it.mediaKey in covers }
                    .thenBy { it.name.startsWith(".") },
            )
            sortedFolders + images
        }
    }

    var picker by remember(page, interactive, blocked, state.hideHashFolders) { mutableStateOf(false) }
    val display = LocalTvDisplay.current
    val viewMode = display.photoViewMode
    val palette = LocalTvPalette.current
    val dark = LocalTvRibbonDark.current
    val backFocus = remember { FocusRequester() }
    var keepBackFocus by remember { mutableStateOf(false) }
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
        model.open(item, if (isRoot) emptyList() else images)
    }
    fun details(item: ResourceRef) {
        if (canUse()) onDetails(item, if (isRoot) emptyList() else images)
    }
    val waiting = loading || (isRoot && scanning && gallery.isEmpty()) || (!isRoot && verifiedAlbums == null)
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

    Column(
        Modifier.fillMaxSize().padding(layout.horizontal, layout.contentTop, layout.horizontal, layout.vertical),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().focusRequester(header).focusProperties { up = ribbon.up }
                .tvRemoteKeys { event ->
                    if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && !waiting && error == null) {
                        enter++
                        true
                    } else false
                },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!isRoot) TvToolbarAction(
                "上一级",
                Art.drawable.fileway_ic_arrow_back,
                {
                    keepBackFocus = true
                    model.backDirectory()
                },
                Modifier.focusRequester(backFocus),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    if (isRoot) "图片" else state.path.substringAfterLast('/').ifBlank { "图片" },
                    style = tvTextStyle(22, 30, FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                val subtitle = when {
                    isRoot && scanning && sortedAlbums.isEmpty() -> "正在发现相册…"
                    isRoot && sortedAlbums.isNotEmpty() -> {
                        val scanningHint = if (scanning) " · 扫描中" else ""
                        "${sortedAlbums.size} 个相册  ·  共 $totalPhotos 张照片$scanningHint"
                    }
                    !isRoot && gallery.isNotEmpty() -> listOfNotNull(
                        "${folders.size} 个子目录".takeIf { folders.isNotEmpty() },
                        "${images.size} 张照片".takeIf { images.isNotEmpty() },
                    ).joinToString("  ·  ")
                    else -> ""
                }
                if (subtitle.isNotEmpty()) {
                    Text(subtitle, style = tvTextStyle(13, 18), color = LocalTvSurfaces.current.secondaryText)
                }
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
            if (isRoot && folders.isNotEmpty()) {
                TvButton("目录", { picker = true }, icon = Art.drawable.fileway_ic_folder)
            }
            TvButton(
                "刷新",
                {
                    if (isRoot) {
                        TvPhotoAlbumCache.scanned = false
                        scanNonce++
                    }
                    onRetry()
                },
                enabled = !loading && !scanning,
                icon = Art.drawable.fileway_ic_refresh,
            )
        }

        if (error != null) Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
                if (waiting && showBusy) TvLoadingLabel(if (loading) "正在打开目录" else "正在扫描相册")
                else if (!waiting && error == null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(painterResource(Art.drawable.fileway_ic_image), null, Modifier.size(48.dp),
                            tint = LocalTvSurfaces.current.secondaryText)
                        Text(
                            if (isRoot) "暂未发现包含图片的相册" else "这里还没有照片",
                            style = tvTextStyle(21, 29, FontWeight.Medium),
                        )
                        if (isRoot && folders.isNotEmpty()) {
                            Text(
                                "可手动选择存放照片的目录浏览",
                                style = tvTextStyle(15, 22),
                                color = LocalTvSurfaces.current.secondaryText,
                            )
                            TvButton("选择目录", { picker = true }, Modifier.focusRequester(empty), icon = Art.drawable.fileway_ic_folder)
                        } else if (!isRoot) {
                            TvButton("返回上一级", { model.backDirectory() }, Modifier.focusRequester(empty))
                        } else {
                            TvButton("浏览文件", { model.openTab(TvRoute.FILES) }, Modifier.focusRequester(empty))
                        }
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
            val target = remember(gallery, anchor) {
                gallery.indexOfFirst { it.mediaKey == anchor.key }.takeIf { it >= 0 } ?: anchor.index.coerceIn(gallery.indices)
            }
            val grid = rememberLazyGridState(anchor.index.coerceIn(gallery.indices), anchor.offset)
            val requester = remember { FocusRequester() }
            var focused by remember { mutableStateOf<String?>(null) }
            var restoring by remember(active, enter, restoreRequest, ribbon.enterRevision, state.sortAscending) {
                mutableStateOf(active)
            }
            LaunchedEffect(active, restoring, target, loading, restoreRequest, enter, ribbon.enterRevision) {
                if (!active || !restoring || loading) return@LaunchedEffect
                if (keepBackFocus && !isRoot) {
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
                    val discoveredAlbum = albumByKey[id]
                    val cover = discoveredAlbum?.cover ?: covers[id]
                    val countLabel = discoveredAlbum?.let { "${it.photoCount} 张" }
                    val focus = if (index == target) Modifier.focusRequester(requester) else Modifier
                    fun select() {
                        selected = TvDirectorySelection(id, index)
                        model.rememberAnchor(id, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                    }
                    val cardBg = if (dark) {
                        if (isFocused) Color(0xFF213640) else Color(0xFF14232A)
                    } else {
                        if (isFocused) Color(0xFFEAF3F1) else Color.White
                    }
                    val cardBorder = if (isFocused) palette.focus else {
                        if (dark) Color.White.copy(alpha = .10f) else Color(0xFF38515D).copy(alpha = .14f)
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
                                    .background(cardBg)
                                    .border(width = if (isFocused) 2.dp else .75.dp, color = cardBorder, shape = TvShape)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Box(Modifier.size(72.dp, 46.dp).clip(RoundedCornerShape(8.dp))) {
                                    if (cover != null || !file.directory) {
                                        TvThumbnail(model, cover ?: file, Modifier.fillMaxSize(), shape = RoundedCornerShape(8.dp), contentScale = ContentScale.Crop)
                                    } else {
                                        Box(Modifier.fillMaxSize().background(Color(0xFF182830)), contentAlignment = Alignment.Center) {
                                            Icon(painterResource(Art.drawable.fileway_ic_folder), null, Modifier.size(26.dp), tint = Color(0xFF8AB5BF))
                                        }
                                    }
                                }
                                Text(file.name, Modifier.weight(1f), style = tvTextStyle(15.5f, 22f, FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                                Text(countLabel ?: if (file.directory) "相册" else tvSize(file.size), style = tvTextStyle(13f, 18f), color = LocalTvSurfaces.current.secondaryText)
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
                                    .background(if (dark) Color(0xFF132026) else Color.White)
                                    .border(width = if (isFocused) 2.5.dp else .75.dp, color = cardBorder, shape = TvShape),
                            ) {
                                if (cover != null || !file.directory) {
                                    TvThumbnail(model, cover ?: file, Modifier.fillMaxSize(), shape = RoundedCornerShape(0.dp), contentScale = ContentScale.Crop)
                                } else {
                                    Box(
                                        Modifier.fillMaxSize().background(
                                            Brush.verticalGradient(listOf(Color(0xFF21323A), Color(0xFF142229))),
                                        ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painterResource(Art.drawable.fileway_ic_folder),
                                            null,
                                            Modifier.padding(bottom = 18.dp).size(if (viewMode == TvPhotoViewMode.GALLERY) 84.dp else 68.dp),
                                            tint = Color(0xFF8AB5BF),
                                        )
                                    }
                                }
                                if (file.directory || isFocused) {
                                    val dateText = file.modified.takeIf { it.isNotBlank() }?.let { tvDate(it).take(10) }
                                    Row(
                                        Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .84f))))
                                            .padding(start = 12.dp, top = 28.dp, end = 12.dp, bottom = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Row(
                                            Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            if (file.directory) Icon(
                                                painterResource(Art.drawable.fileway_ic_image),
                                                "相册",
                                                Modifier.size(15.dp),
                                                tint = Color.White.copy(alpha = .88f),
                                            )
                                            Text(
                                                file.name,
                                                style = tvTextStyle(13.5f, 18f, FontWeight.Medium),
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.MiddleEllipsis,
                                            )
                                        }
                                        val rightMeta = countLabel ?: dateText
                                        if (rightMeta != null && file.directory) {
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                rightMeta,
                                                style = tvTextStyle(11.5f, 16f),
                                                color = Color.White.copy(alpha = .78f),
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
