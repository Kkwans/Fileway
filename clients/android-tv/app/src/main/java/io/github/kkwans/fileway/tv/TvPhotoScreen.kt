package io.github.kkwans.fileway.tv

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

/** At root ("/"), Photos aggregates:
 *  1. Pinned/marked albums (always exact via direct browseDirectory).
 *  2. Auto-discovered albums from user-configured customRoots if present,
 *     otherwise from non-system root folders via `type:image`.
 * Results are persisted per account in TvPhotoSourcesStore for instant cold open. */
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
    val photoSources by model.photoSources.collectAsStateWithLifecycle()

    val (rawFolders, images) = remember(files, blocked) {
        if (blocked) emptyList<ResourceRef>() to emptyList() else files.partition { it.directory }
    }
    val folders = remember(rawFolders, isRoot, state.hideHashFolders) {
        rawFolders.filter { folder ->
            folder.visibleInTvBrowser(state.hideHashFolders) && (!isRoot || isUserPhotoRoot(folder))
        }
    }

    // Immediate seed from recent access images only when no persisted cache exists yet.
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
                TvCachedPhotoAlbum(
                    directory = ResourceRef(parentPath, parentWire, dirName, true, "", 0L, latest),
                    cover = first,
                    photoCount = items.size,
                    latestModified = latest,
                    pinned = false,
                )
            }
        }
    }

    var scanNonce by remember { mutableIntStateOf(0) }
    var scanning by remember(owner.owner, isRoot, scanNonce) {
        mutableStateOf(isRoot && !blocked && !photoSources.hasScanned)
    }
    var discovered by remember(owner.owner, isRoot) {
        mutableStateOf(
            when {
                !isRoot -> emptyList()
                photoSources.cachedAlbums.isNotEmpty() -> photoSources.cachedAlbums
                else -> recentSeed
            },
        )
    }

    // Sync immediately when cachedAlbums is restored or when user adds/removes marked/custom entries.
    LaunchedEffect(photoSources.cachedAlbums, photoSources.hasScanned, isRoot) {
        if (isRoot && photoSources.hasScanned) {
            discovered = photoSources.cachedAlbums
        }
    }

    val configKey = remember(photoSources.markedAlbums, photoSources.customRoots) {
        photoSources.markedAlbums.joinToString("|") { it.key } + "##" + photoSources.customRoots.joinToString("|") { it.key }
    }

    LaunchedEffect(owner, isRoot, folders, scanNonce, configKey, interactive, blocked) {
        if (!isRoot || !interactive || blocked || loading) return@LaunchedEffect
        val alreadyScanned = photoSources.hasScanned && scanNonce == 0
        if (alreadyScanned) {
            scanning = false
            return@LaunchedEffect
        }
        val usingCustomRoots = photoSources.customRoots.isNotEmpty()
        val scanTargets: List<TvPhotoSourceEntry> = if (usingCustomRoots) {
            photoSources.customRoots
        } else {
            folders.take(8).map { TvPhotoSourceEntry(it.path, it.wirePath, it.name) }
        }
        if (scanTargets.isEmpty() && photoSources.markedAlbums.isEmpty()) {
            scanning = false
            return@LaunchedEffect
        }
        scanning = true
        try {
            val merged = withContext(Dispatchers.IO) {
                val pinnedList = mutableListOf<TvCachedPhotoAlbum>()
                val pinnedWireSet = mutableSetOf<String>()
                // 1. Resolve marked albums directly (exact count, no 1000-file search cap).
                for (marked in photoSources.markedAlbums) {
                    ensureActive()
                    val entries = runCatching {
                        TvModel.directoryFiles(owner.api.browseDirectory(marked.wirePath))
                    }.getOrNull().orEmpty()
                    val directImages = entries.filter { !it.directory && it.mediaKind() == MediaKind.IMAGE }
                    val cover = directImages.maxByOrNull { it.modified }
                        ?: directImages.firstOrNull()
                        ?: run {
                            val sub = entries.firstOrNull { it.directory && !it.name.startsWith('.') }
                            if (sub != null) {
                                runCatching {
                                    TvModel.directoryFiles(owner.api.browseDirectory(sub.wirePath))
                                        .firstOrNull { !it.directory && it.mediaKind() == MediaKind.IMAGE }
                                }.getOrNull()
                            } else null
                        }
                    val dirRef = ResourceRef(marked.path, marked.wirePath, marked.name, true, "", 0L, cover?.modified.orEmpty())
                    val coverRef = cover ?: dirRef
                    pinnedList.add(
                        TvCachedPhotoAlbum(
                            directory = dirRef,
                            cover = coverRef,
                            photoCount = directImages.size,
                            latestModified = cover?.modified.orEmpty(),
                            pinned = true,
                        ),
                    )
                    pinnedWireSet.add(marked.wirePath)
                }

                // 2. Scan custom roots (no hardcoded exclusions) or default non-system user roots.
                val grouped = linkedMapOf<String, MutableList<ResourceRef>>()
                val seenWire = mutableSetOf<String>()
                for (root in scanTargets) {
                    ensureActive()
                    var countForRoot = 0
                    try {
                        owner.api.search(root.path, root.wirePath, "type:image", SearchScope.RECURSIVE).collect { update ->
                            ensureActive()
                            for (sr in update.items) {
                                if (sr.directory) continue
                                val ref = sr.resource(root.path, root.wirePath) ?: continue
                                if (ref.mediaKind() != MediaKind.IMAGE) continue
                                if (!usingCustomRoots && hasIgnoredAlbumSegment(ref.path)) continue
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
                val scannedList = grouped.mapNotNull { (parentPath, items) ->
                    val cover = items.maxByOrNull { it.modified } ?: items.firstOrNull() ?: return@mapNotNull null
                    val parentWire = cover.wirePath.substringBeforeLast('/').ifBlank { return@mapNotNull null }
                    if (parentWire in pinnedWireSet) return@mapNotNull null
                    val dirName = parentPath.substringAfterLast('/').ifBlank { parentPath }
                    TvCachedPhotoAlbum(
                        directory = ResourceRef(parentPath, parentWire, dirName, true, "", 0L, cover.modified),
                        cover = cover,
                        photoCount = items.size,
                        latestModified = cover.modified,
                        pinned = false,
                    )
                }.sortedByDescending { it.latestModified }

                pinnedList + scannedList
            }
            if (model.context === owner) {
                merged.forEach { if (!it.cover.directory) model.photoCovers.record(it.directory.wirePath, it.cover) }
                discovered = merged
                model.updateCachedPhotoAlbums(owner.owner, merged)
            }
        } catch (err: Exception) {
            if (err is CancellationException) throw err
        } finally {
            if (model.context === owner) scanning = false
        }
    }

    val sortedAlbums = remember(discovered, state.sortAscending) {
        val pinned = discovered.filter { it.pinned }
        val auto = discovered.filterNot { it.pinned }
        val sortAuto = if (state.sortAscending) auto.sortedBy { it.directory.name.lowercase() }
        else auto.sortedByDescending { it.directory.name.lowercase() }
        pinned + sortAuto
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

    if (picker) {
        ribbon.Hide()
        TvPhotoSourcePanel(
            model = model,
            photoSources = photoSources,
            onClose = { picker = false },
            onBrowseOpen = { dir ->
                picker = false
                model.rememberAnchor(dir.mediaKey, 0, 0)
                open(dir)
            },
        )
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
                    isRoot && sortedAlbums.isNotEmpty() -> buildString {
                        append("${sortedAlbums.size} 个相册")
                        if (totalPhotos > 0) append("  ·  共 $totalPhotos 张照片")
                        if (photoSources.customRoots.isNotEmpty()) append("  ·  自定义目录")
                        if (scanning) append("  ·  扫描中")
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
            if (isRoot) {
                TvButton("相册来源", { picker = true }, icon = Art.drawable.fileway_ic_folder)
            }
            TvButton(
                "刷新",
                {
                    if (isRoot) {
                        model.invalidatePhotoScanCache()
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
                        if (isRoot) {
                            Text(
                                "可通过「相册来源」指定目录，或在文件列表长按文件夹标记为相册",
                                style = tvTextStyle(15, 22),
                                color = LocalTvSurfaces.current.secondaryText,
                            )
                            TvButton("配置相册来源", { picker = true }, Modifier.focusRequester(empty), icon = Art.drawable.fileway_ic_folder)
                        } else {
                            TvButton("返回上一级", { model.backDirectory() }, Modifier.focusRequester(empty))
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
                Modifier.fillMaxSize().focusGroup(),
                state = grid,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(if (viewMode == TvPhotoViewMode.LIST) 8.dp else 14.dp),
            ) {
                itemsIndexed(gallery, key = { _, file -> file.mediaKey }) { index, file ->
                    val id = file.mediaKey
                    val isFocused = focused == id
                    val album = albumByKey[id]
                    val cover = album?.cover?.takeIf { !it.directory } ?: covers[id]
                    val countLabel = album?.let {
                        when {
                            it.pinned && it.photoCount > 0 -> "已标记 · ${it.photoCount} 张"
                            it.pinned -> "已标记相册"
                            else -> "${it.photoCount} 张"
                        }
                    }
                    val focus = if (index == target) Modifier.focusRequester(requester) else Modifier
                    fun select() {
                        selected = TvDirectorySelection(id, index)
                        model.rememberAnchor(id, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                    }
                    val cardBg = if (dark) {
                        if (isFocused) palette.selected.copy(alpha = 0.94f) else palette.surface.copy(alpha = 0.68f)
                    } else {
                        if (isFocused) palette.selected else Color.White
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
                                    .background(if (dark) palette.surface.copy(alpha = 0.72f) else Color.White)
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

@Composable
private fun TvPhotoSourcePanel(
    model: TvModel,
    photoSources: TvPhotoSourcesState,
    onClose: () -> Unit,
    onBrowseOpen: (ResourceRef) -> Unit,
) {
    val owner = model.context ?: return
    var currentPath by remember { mutableStateOf("/") }
    var currentWirePath by remember { mutableStateOf("/") }
    val pathStack = remember { mutableStateListOf<Pair<String, String>>() }
    var subfolders by remember { mutableStateOf<List<ResourceRef>>(emptyList()) }
    var loadingDir by remember { mutableStateOf(false) }

    LaunchedEffect(owner, currentWirePath) {
        loadingDir = true
        val listed = runCatching {
            withContext(Dispatchers.IO) {
                TvModel.directoryFiles(owner.api.browseDirectory(currentWirePath))
                    .filter { it.directory }
                    .filter { currentPath != "/" || isUserPhotoRoot(it) }
                    .sortedBy { it.name.lowercase() }
            }
        }.getOrDefault(emptyList())
        subfolders = listed
        loadingDir = false
    }

    TvPanel(
        "相册来源",
        onClose,
        onBack = {
            if (pathStack.isNotEmpty() || currentPath != "/") {
                val prev = pathStack.removeLastOrNull()
                currentPath = prev?.first ?: "/"
                currentWirePath = prev?.second ?: "/"
            } else onClose()
        },
    ) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (photoSources.customRoots.isNotEmpty()) {
                item {
                    Text(
                        "自定义相册源目录（仅扫描以下目录）",
                        Modifier.padding(top = 4.dp, bottom = 2.dp),
                        style = tvTextStyle(13, 18, FontWeight.Medium),
                        color = LocalTvSurfaces.current.secondaryText,
                    )
                }
                items(photoSources.customRoots, key = { "root-${it.key}" }) { entry ->
                    TvOptionRow(
                        title = entry.name,
                        supporting = entry.path,
                        value = "移除",
                        icon = Art.drawable.fileway_ic_folder,
                        selected = true,
                        onClick = { model.removeCustomPhotoRoot(entry) },
                    )
                }
            }
            if (photoSources.markedAlbums.isNotEmpty()) {
                item {
                    Text(
                        "已标记相册",
                        Modifier.padding(top = 8.dp, bottom = 2.dp),
                        style = tvTextStyle(13, 18, FontWeight.Medium),
                        color = LocalTvSurfaces.current.secondaryText,
                    )
                }
                items(photoSources.markedAlbums, key = { "mark-${it.key}" }) { entry ->
                    TvOptionRow(
                        title = entry.name,
                        supporting = entry.path,
                        value = "移除",
                        icon = Art.drawable.fileway_ic_image,
                        selected = true,
                        onClick = { model.removeMarkedAlbum(entry) },
                    )
                }
            }
            item {
                Text(
                    "选择目录：$currentPath",
                    Modifier.padding(top = 12.dp, bottom = 2.dp),
                    style = tvTextStyle(13, 18, FontWeight.Medium),
                    color = LocalTvPalette.current.accent,
                )
            }
            if (currentPath != "/") {
                val curRef = ResourceRef(currentPath, currentWirePath, currentPath.substringAfterLast('/').ifBlank { "/" }, true, "", 0L)
                val isRootAdded = photoSources.customRoots.any { it.wirePath == currentWirePath || it.path == currentPath }
                val isAlbumMarked = photoSources.markedAlbums.any { it.wirePath == currentWirePath || it.path == currentPath }
                item {
                    TvOptionRow(
                        title = "返回上一级",
                        icon = Art.drawable.fileway_ic_arrow_back,
                        showSelection = false,
                        onClick = {
                            val prev = pathStack.removeLastOrNull()
                            currentPath = prev?.first ?: "/"
                            currentWirePath = prev?.second ?: "/"
                        },
                    )
                }
                item {
                    TvOptionRow(
                        title = if (isRootAdded) "移除相册源目录" else "设为相册源目录",
                        supporting = "自动扫描此目录下的子相册",
                        icon = Art.drawable.fileway_ic_folder,
                        selected = isRootAdded,
                        onClick = { model.toggleCustomPhotoRoot(curRef) },
                    )
                }
                item {
                    TvOptionRow(
                        title = if (isAlbumMarked) "取消相册标记" else "标记为相册",
                        supporting = "直接固定为独立相册显示",
                        icon = Art.drawable.fileway_ic_image,
                        selected = isAlbumMarked,
                        onClick = { model.toggleMarkedAlbum(curRef) },
                    )
                }
                item {
                    TvOptionRow(
                        title = "浏览此目录图片",
                        icon = Art.drawable.fileway_ic_image,
                        destination = true,
                        showSelection = false,
                        onClick = { onBrowseOpen(curRef) },
                    )
                }
            }
            if (loadingDir) {
                item {
                    Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
                        if (delayedBusy(true)) TvLoadingLabel("正在读取目录")
                    }
                }
            } else {
                items(subfolders, key = { "sub-${it.mediaKey}" }) { folder ->
                    TvOptionRow(
                        title = folder.name,
                        icon = Art.drawable.fileway_ic_folder,
                        destination = true,
                        showSelection = false,
                        onClick = {
                            pathStack.add(currentPath to currentWirePath)
                            currentPath = folder.path
                            currentWirePath = folder.wirePath
                        },
                    )
                }
            }
        }
    }
}
