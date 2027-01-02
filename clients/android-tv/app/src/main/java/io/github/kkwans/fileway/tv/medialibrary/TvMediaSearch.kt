package io.github.kkwans.fileway.tv.medialibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.ImageLoader
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.LocalTvInteractive
import io.github.kkwans.fileway.tv.LocalTvLayout
import io.github.kkwans.fileway.tv.LocalTvRemoteGateway
import io.github.kkwans.fileway.tv.LocalTvRibbon
import io.github.kkwans.fileway.tv.LocalTvSurfaces
import io.github.kkwans.fileway.tv.TvLoadingSkeleton
import io.github.kkwans.fileway.tv.TvSkeleton
import io.github.kkwans.fileway.tv.tvTextStyle
import io.github.kkwans.nasfilebrowser.data.MediaCatalogPerson
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal enum class TvMediaSearchMode { WORKS, PEOPLE, FILES, COLLECTIONS }

@Composable
internal fun TvMediaSearchScreen(query: String, searched: Boolean, mode: TvMediaSearchMode,
    entries: List<TvMediaCard>, loading: Boolean, error: String?, hasMore: Boolean,
    people: List<MediaCatalogPerson>, peopleLoading: Boolean, peopleError: String?, peopleHasMore: Boolean,
    files: List<TvMediaFileResult>, filesLoading: Boolean, filesError: String?, filesHasMore: Boolean,
    collections: List<TvMediaCollectionResult>, collectionsLoading: Boolean, collectionsError: String?, collectionsHasMore: Boolean,
    canSearchFiles: Boolean, canSearchCollections: Boolean, imageLoader: ImageLoader,
    personPortrait: (MediaCatalogPerson) -> TvMediaArtwork?, onQuery: (String) -> Unit, onSubmit: () -> Unit,
    onMode: (TvMediaSearchMode) -> Unit, onBack: () -> Unit, onItem: (String) -> Unit,
    onPerson: (String, String) -> Unit, onCollection: (String, String) -> Unit, onRetry: () -> Unit, onMore: () -> Unit,
    suggestions: List<TvMediaCard> = emptyList(),
    budget: LibraryPageBudget? = null,
    onReturn: () -> Unit = {},
) {
    val layout = LocalTvLayout.current
    val ribbon = LocalTvRibbon.current
    val interactive = LocalTvInteractive.current && ribbon.bodyActive
    val binding = LocalTvMediaFocusBinding.current
    val colors = LocalMediaColors.current
    val searchField = remember { FocusRequester() }
    var editing by remember { mutableStateOf(false) }
    val local = rememberTvLocalMatches(suggestions, query)
    val cards = remember(local, entries, error, hasMore) {
        if (error != null && !hasMore) entries else (entries + local).distinctBy { it.id }
    }
    val modes = buildList {
        add(TvMediaSearchMode.WORKS to "影视")
        if (canSearchFiles) add(TvMediaSearchMode.FILES to "文件")
        add(TvMediaSearchMode.PEOPLE to "人物")
        if (canSearchCollections) add(TvMediaSearchMode.COLLECTIONS to "合集")
    }
    fun edit(value: String) {
        editing = true
        onQuery(value)
    }
    val latestSubmit by rememberUpdatedState(onSubmit)
    val latestQuery by rememberUpdatedState(query)
    val submit: () -> Unit = remember {
        {
            editing = false
            if (latestQuery.isNotBlank()) latestSubmit()
        }
    }
    LaunchedEffect(query, editing, interactive, mode, searched) {
        if (interactive && editing && query.isNotBlank() && !searched) {
            delay(350)
            submit()
        }
    }
    LaunchedEffect(interactive, binding?.targetOrigin) {
        if (interactive && (binding == null || binding.targetOrigin == "search")) {
            withFrameNanos { }
            runCatching { searchField.requestFocus() }
        }
    }
    val busy = when (mode) {
        TvMediaSearchMode.WORKS -> loading
        TvMediaSearchMode.PEOPLE -> peopleLoading
        TvMediaSearchMode.FILES -> filesLoading
        TvMediaSearchMode.COLLECTIONS -> collectionsLoading
    }
    val issue = when (mode) {
        TvMediaSearchMode.WORKS -> error
        TvMediaSearchMode.PEOPLE -> peopleError
        TvMediaSearchMode.FILES -> filesError
        TvMediaSearchMode.COLLECTIONS -> collectionsError
    }
    val more = when (mode) {
        TvMediaSearchMode.WORKS -> hasMore
        TvMediaSearchMode.PEOPLE -> peopleHasMore
        TvMediaSearchMode.FILES -> filesHasMore
        TvMediaSearchMode.COLLECTIONS -> collectionsHasMore
    }
    val ids = remember(mode, cards, people, files, collections) {
        when (mode) {
            TvMediaSearchMode.WORKS -> cards.map { it.id }
            TvMediaSearchMode.PEOPLE -> people.map { "person:${it.ref.libraryId}/${it.ref.personId}" }
            TvMediaSearchMode.FILES -> files.map { "file:${it.id}" }
            TvMediaSearchMode.COLLECTIONS -> collections.map { "collection:${it.id}" }
        }
    }
    val empty = ids.isEmpty()
    val compact = layout.height - layout.contentTop - layout.vertical < 386.dp
    val grid = key(mode, query) { rememberLazyGridState() }
    val resultsFocus = remember { FocusRequester() }
    val selectedTab = remember { FocusRequester() }
    val mounted = remember(grid) { MediaPageFocus() }
    var enterResults by remember { mutableStateOf(false) }
    LaunchedEffect(enterResults, interactive, empty) {
        if (enterResults && interactive && !empty) {
            withFrameNanos { }
            resultsFocus.requestFocus()
        }
        enterResults = false
    }
    val target = binding?.targetId?.takeIf { binding.targetOrigin == mode.resultOrigin }
    val index = remember(target, ids) { if (target == null) -1 else ids.indexOf(target) }
    val seeking = target != null && index < 0
    val work = mode == TvMediaSearchMode.WORKS
    val single = work && cards.size == 1 && !more && !busy && issue == null
    val columns = when {
        single -> 1
        !work -> if (layout.contentWidth >= 675.dp) 2 else 1
        else -> (layout.contentWidth / 136.dp).toInt().coerceIn(2, 6)
    }
    val posterWidth = (layout.contentWidth - 28.dp - 14.dp * (columns - 1)) / columns
    val tail = remember(grid) { MediaPageFocus() }
    val paused = restoreResult(grid, tail, target, index, ids.size, busy, more, issue, budget, onReturn)
    val showSkeleton = empty && issue == null && (busy || more && !paused && budget != null)
    if (budget != null && more) {
        MediaPageDemand(grid, budget.pageVersion, busy, issue, paused, onMore) {
            seeking || empty || work && entries.isEmpty() || grid.nearResultEnd(ids.size, columns)
        }
    }
    Column(Modifier.fillMaxSize()
        .padding(start = layout.horizontal, end = layout.horizontal, top = layout.contentTop, bottom = layout.vertical),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp)) {
        Row(Modifier.fillMaxWidth().focusProperties { up = ribbon.up },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (mode == TvMediaSearchMode.COLLECTIONS) MediaIconAction("返回", onBack, Art.drawable.fileway_ic_arrow_back)
            val prompt = when (mode) {
                TvMediaSearchMode.WORKS -> "搜索片名、原名或拼音首字母"
                TvMediaSearchMode.PEOPLE -> "搜索演员、导演或编剧"
                TvMediaSearchMode.FILES -> "搜索媒体文件名"
                TvMediaSearchMode.COLLECTIONS -> "搜索合集名称"
            }
            TvSearchInput(prompt, query, { edit(it) }, submit, Modifier.weight(1f).focusRequester(searchField))
            if (query.isNotBlank()) {
                MediaAction("清空", { edit("") }, icon = Art.drawable.fileway_ic_close)
                MediaAction(
                    when {
                        issue != null -> "重试"
                        paused && more -> "继续加载"
                        else -> "搜索"
                    },
                    {
                        when {
                            issue != null -> onRetry()
                            paused && more -> onMore()
                            else -> submit()
                        }
                    },
                    primary = true,
                    enabled = !busy,
                    icon = Art.drawable.fileway_ic_search,
                )
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            modes.forEach { (value, label) ->
                val selected = value == mode
                val count = if (selected && !empty) " ${ids.size}" + if (more) "+" else "" else ""
                MediaAction(label + count, { if (!selected) onMode(value) },
                    Modifier.then(if (selected) Modifier.focusRequester(selectedTab) else Modifier), selected = selected)
            }
        }
        if (showSkeleton) {
            key(mode, query) {
                TvLoadingSkeleton(TvSkeleton.SEARCH, Modifier.weight(1f), "正在搜索")
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns), state = grid,
                modifier = Modifier.weight(1f).fillMaxWidth().focusRequester(resultsFocus).focusGroup().testTag("media-search-results"),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (empty && !searched && !busy && issue == null && query.isBlank()) {
                    val quickTitles = suggestions.map { it.title }.distinct().take(12)
                    if (quickTitles.isNotEmpty() && mode == TvMediaSearchMode.WORKS) {
                        item(key = "quick-chips", contentType = "chips", span = { GridItemSpan(maxLineSpan) }) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("快速查找", style = tvTextStyle(15, 20, FontWeight.Medium), color = colors.secondary)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    quickTitles.forEach { chip ->
                                        MediaAction(chip, { edit(chip); onSubmit() })
                                    }
                                }
                            }
                        }
                    }
                }
                if (tvMediaSearchShowsEmpty(searched, empty, busy, issue, more)) {
                    item(key = "empty", contentType = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        MediaStatus("没有找到相关${modes.firstOrNull { it.first == mode }?.second.orEmpty()}。")
                    }
                }
                items(ids.size, key = { "result:" + ids[it] }, contentType = { mode }) { i ->
                    Box(mounted.anchor(ids[i])) {
                        when (mode) {
                            TvMediaSearchMode.WORKS -> {
                                val card = cards[i]
                                if (single) TvSearchHit(card.id, "poster", card.title,
                                    listOfNotNull(card.metadataLabel, card.overview).filter { it.isNotBlank() }.joinToString(" · "),
                                    { MediaArtwork(card.backdrop ?: card.poster, imageLoader, Modifier.fillMaxSize()) },
                                    { onItem(card.id) })
                                else MediaPoster(card, imageLoader, { onItem(card.id) }, width = posterWidth)
                            }
                            TvMediaSearchMode.FILES -> TvMediaFileHit(files[i], imageLoader, onItem)
                            TvMediaSearchMode.PEOPLE -> {
                                val person = people[i]
                                TvSearchHit(ids[i], "person-result", person.name, "",
                                    { MediaArtwork(personPortrait(person), imageLoader, Modifier.fillMaxSize(), Art.drawable.fileway_ic_person) },
                                    { onPerson(person.ref.libraryId, person.ref.personId) })
                            }
                            TvMediaSearchMode.COLLECTIONS -> {
                                val collection = collections[i]
                                TvSearchHit(ids[i], "collection-result", collection.name, collection.preview?.title.orEmpty(),
                                    { MediaArtwork(collection.preview?.backdrop, imageLoader, Modifier.fillMaxSize()) },
                                    { onCollection(collection.libraryId, collection.collectionId) })
                            }
                        }
                    }
                }
                if (busy || issue != null || more) item(key = "tail", contentType = "tail", span = { GridItemSpan(maxLineSpan) }) {
                    ResultTail("正在搜索…", "加载更多", busy, issue, more, paused, budget, tail, onRetry, onMore) {
                        if (!mounted.restore()) selectedTab.requestFocus()
                    }
                }
            }
        }
    }
}

@Composable
internal fun TvSearchInput(
    prompt: String, query: String, edit: (String) -> Unit, submit: () -> Unit, modifier: Modifier,
) {
    val colors = LocalMediaColors.current
    val surfaces = LocalTvSurfaces.current
    val gateway = LocalTvRemoteGateway.current
    val interactive = LocalTvInteractive.current
    val fieldId = remember { java.util.UUID.randomUUID().toString() }
    var wrapperFocused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val wrapperFocus = remember { FocusRequester() }
    val editorFocus = remember { FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val view = androidx.compose.ui.platform.LocalView.current
    val latestEdit by rememberUpdatedState(edit)
    val window = LocalWindowInfo.current
    val latestInteractive by rememberUpdatedState(interactive)
    fun exitEdit(restoreWrapper: Boolean = true) {
        editing = false
        keyboard?.hide()
        view.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(view.windowToken, 0)
        if (restoreWrapper) runCatching { wrapperFocus.requestFocus() }
    }
    LaunchedEffect(editing) {
        if (editing) {
            withFrameNanos {}
            runCatching { editorFocus.requestFocus() }
            keyboard?.show()
        }
    }
    val active = (wrapperFocused || editing) && interactive && window.isWindowFocused
    if (gateway != null && active) {
        SideEffect {
            gateway.setActiveInput(io.github.kkwans.fileway.tv.TvActiveInput(
                fieldId = fieldId,
                label = "搜索",
                value = query,
                password = false,
                editing = editing,
                onSetText = { text -> latestEdit(text) },
                onExitEdit = { exitEdit(restoreWrapper = true) },
            ))
        }
        DisposableEffect(gateway, window, fieldId) {
            val receiver = object : (String) -> Unit {
                override fun invoke(text: String) {
                    if (tvAcceptSearchInput(active, latestInteractive, window.isWindowFocused, gateway.input === this)) {
                        latestEdit(text)
                    }
                }
            }
            gateway.input = receiver
            onDispose {
                if (gateway.input === receiver) gateway.input = null
                gateway.clearActiveInput(fieldId)
            }
        }
    }
    val style = tvTextStyle(17.5f, 24f)
    if (editing && interactive) {
        var editorEverFocused by remember(editing) { mutableStateOf(false) }
        BasicTextField(
            value = query, onValueChange = edit, singleLine = true, enabled = interactive,
            textStyle = style.copy(color = colors.text), cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { exitEdit(); submit() }),
            modifier = modifier.heightIn(min = 43.dp)
                .focusRequester(editorFocus)
                .onFocusChanged {
                    if (it.isFocused) {
                        editorEverFocused = true
                    } else if (editorEverFocused && editing) {
                        exitEdit(restoreWrapper = false)
                    }
                }
                .onPreviewKeyEvent { event ->
                    val code = event.nativeKeyEvent.keyCode
                    if (event.type == KeyEventType.KeyDown &&
                        (code == android.view.KeyEvent.KEYCODE_BACK || code == android.view.KeyEvent.KEYCODE_ESCAPE)) {
                        exitEdit()
                        true
                    } else false
                }
                .semantics { contentDescription = prompt }.background(surfaces.chrome, CircleShape)
                .border(2.dp, colors.focus, CircleShape),
            decorationBox = { field ->
                Row(Modifier.fillMaxWidth().heightIn(min = 43.dp).padding(horizontal = 16.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(painterResource(Art.drawable.fileway_ic_search), null, Modifier.size(21.dp), tint = colors.accent)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text(prompt, style = style, color = colors.secondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        field()
                    }
                }
            },
        )
    } else {
        Row(
            modifier.heightIn(min = 43.dp)
                .focusRequester(wrapperFocus)
                .onFocusChanged { wrapperFocused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 &&
                        interactive && event.nativeKeyEvent.keyCode in setOf(
                            android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                            android.view.KeyEvent.KEYCODE_ENTER,
                            android.view.KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                        editing = true
                        true
                    } else false
                }
                .clickable(enabled = interactive) { editing = true }
                .semantics { contentDescription = prompt }
                .background(surfaces.chrome, CircleShape)
                .border(if (wrapperFocused) 2.dp else .75.dp, if (wrapperFocused) colors.focus else surfaces.outline, CircleShape)
                .padding(horizontal = 16.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(painterResource(Art.drawable.fileway_ic_search), null, Modifier.size(21.dp), tint = colors.accent)
            Text(
                query.ifEmpty { prompt },
                Modifier.weight(1f),
                style = style,
                color = if (query.isEmpty()) colors.secondary else colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (wrapperFocused && interactive) {
                Text("按确定输入", style = tvTextStyle(11.5f, 15f), color = colors.accent.copy(alpha = .85f), maxLines = 1)
            }
        }
    }
}

@Composable
private fun TvCompactSearchPoster(card: TvMediaCard, loader: ImageLoader, onItem: (String) -> Unit) {
    val binding = LocalTvMediaFocusBinding.current
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        MediaSurface({
            binding?.onOpen?.invoke(card.id, "poster")
            onItem(card.id)
        }, Modifier.fillMaxWidth().aspectRatio(16f / 9f).tvMediaReturnFocus(card.id, "poster"),
            artworkStyle = MediaArtworkStyle.Library) {
            MediaArtwork(card.backdrop ?: card.poster, loader, Modifier.fillMaxSize())
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDF020708)))))
            Text(card.title, Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 7.dp),
                fontSize = 15.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(listOfNotNull(card.yearLabel, card.kindLabel).joinToString("   "), maxLines = 1,
            fontSize = 13.5.sp, color = LocalMediaColors.current.secondary, overflow = TextOverflow.Ellipsis)
    }
}

internal fun tvAcceptSearchInput(focused: Boolean, interactive: Boolean, windowFocused: Boolean, owner: Boolean) =
    focused && interactive && windowFocused && owner

private val TvMediaSearchMode.resultOrigin get() = when (this) {
    TvMediaSearchMode.WORKS -> "poster"
    TvMediaSearchMode.PEOPLE -> "person-result"
    TvMediaSearchMode.FILES -> "file-result"
    TvMediaSearchMode.COLLECTIONS -> "collection-result"
}

internal fun TvMediaFocusTarget.isRemovedSearchTarget(removed: String?): Boolean =
    id == removed && (origin == "person-result" || origin == "collection-result")

private fun LazyGridState.nearResultEnd(count: Int, columns: Int): Boolean =
    tvResultNearEnd(count, columns, layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1)

internal fun tvResultNearEnd(count: Int, columns: Int, last: Int): Boolean =
    count == 0 || last >= 0 && last >= count - columns.coerceAtLeast(1)

internal fun tvStopResultRestore(seeking: Boolean, pages: Int): Boolean = seeking && pages >= 4

/** A directional key cancels the target, but cannot authorize further reads. */
@Composable
private fun restoreResult(
    grid: LazyGridState, tail: MediaPageFocus, target: String?, index: Int, count: Int,
    loading: Boolean, more: Boolean, error: String?, budget: LibraryPageBudget?, onReturn: () -> Unit,
): Boolean {
    val version = budget?.pageVersion ?: 0
    val start = remember(grid, target) { version }
    val reachedLimit = more && tvStopResultRestore(target != null && index < 0, version - start)
    if (reachedLimit && budget != null && !budget.paused) SideEffect { budget.pauseRestore() }
    val paused = budget?.paused == true || reachedLimit
    val window = LocalWindowInfo.current
    val active = LocalTvInteractive.current && LocalTvRibbon.current.bodyActive && window.isWindowFocused
    if (target != null && active) {
        LaunchedEffect(grid, target, index, count, loading, more, error, paused) {
            if (index >= 0) {
                if (grid.layoutInfo.visibleItemsInfo.none { it.index == index }) grid.scrollToItem(index)
            } else if (!loading) {
                if (!more && error == null) onReturn()
                else if (error != null || paused) {
                    grid.scrollToItem(count)
                    snapshotFlow { grid.layoutInfo.visibleItemsInfo.any { it.key == "tail" } }.first { it }
                    withFrameNanos { }
                    if (window.isWindowFocused && !tail.focus("tail")) onReturn()
                }
            }
        }
    }
    return paused
}

@Composable
private fun ResultTail(
    message: String, label: String, busy: Boolean, error: String?, more: Boolean, paused: Boolean,
    budget: LibraryPageBudget?, tail: MediaPageFocus, retry: () -> Unit, next: () -> Unit, leave: () -> Unit,
) {
    if (budget == null && more && !busy && error == null) {
        MediaAction(label, { leave(); next() })
    } else {
        MediaPageTail(message, error, busy, paused, retry, next.takeIf { more }, leave, tail.anchor("tail"))
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun TvMediaWorksPage(
    header: @Composable () -> Unit,
    cards: List<TvMediaCard>,
    imageLoader: ImageLoader,
    loading: Boolean,
    error: String?,
    emptyMessage: String,
    hasMore: Boolean,
    onItem: (String) -> Unit,
    onRetry: () -> Unit,
    onMore: () -> Unit,
    budget: LibraryPageBudget? = null,
    onReturn: () -> Unit = {},
    useAmbientBackdrop: Boolean = false,
) {
    val colors = LocalMediaColors.current
    var focusedCardId by remember(cards) { mutableStateOf<String?>(null) }
    val activeCard = remember(cards, focusedCardId) {
        cards.firstOrNull { it.id == focusedCardId } ?: cards.firstOrNull { it.poster != null || it.backdrop != null }
    }
    Box(Modifier.fillMaxSize().background(colors.canvas)) {
        if (useAmbientBackdrop) {
            val ambient = rememberPosterAmbientColor(
                activeCard?.poster ?: activeCard?.backdrop,
                imageLoader,
                colors.surface,
            )
            TvAmbientColorBackdrop(ambient)
        } else if (activeCard != null) {
            CinemaBackdrop(cinemaPreview(activeCard, cards, 75), imageLoader, true)
        }
        Column(Modifier.fillMaxSize()) {
            header()
            if (!loading && cards.isEmpty() && !hasMore && error == null) {
                if (LocalTvMediaFocusBinding.current?.targetOrigin == "poster") SideEffect { onReturn() }
                Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = MediaLayout.pageInset),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                    Text(emptyMessage, style = MediaType.body, color = colors.secondary)
                }
                return@Column
            }
            TvMediaWorksGrid(
                budget = budget,
                onReturn = onReturn,
                cards = cards,
                imageLoader = imageLoader,
                loading = loading,
                error = error,
                hasMore = hasMore,
                onItem = onItem,
                onRetry = onRetry,
                onMore = onMore,
                moreLabel = "加载更多作品",
                onFocusedCard = { focusedCardId = it },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TvMediaWorksGrid(
    cards: List<TvMediaCard>,
    imageLoader: ImageLoader,
    loading: Boolean,
    error: String?,
    hasMore: Boolean,
    onItem: (String) -> Unit,
    onRetry: () -> Unit,
    onMore: () -> Unit,
    budget: LibraryPageBudget?,
    onReturn: () -> Unit,
    modifier: Modifier = Modifier,
    moreLabel: String = "加载更多",
    onFocusedCard: ((String) -> Unit)? = null,
) {
    val gridState = rememberLazyGridState()
    val layout = LocalTvLayout.current
    val minimum = 160.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val columns = ((layout.contentWidth + MediaLayout.itemGap) / (minimum + MediaLayout.itemGap)).toInt().coerceIn(1, 6)
    val width = (layout.contentWidth - MediaLayout.itemGap * (columns - 1)) / columns
    val binding = LocalTvMediaFocusBinding.current
    val target = binding?.targetId?.takeIf { binding.targetOrigin == "poster" }
    val mounted = remember(gridState) { MediaPageFocus() }
    val index = remember(cards, target) { if (target == null) -1 else cards.indexOfFirst { it.id == target } }
    val seeking = target != null && index < 0
    val tail = remember(gridState) { MediaPageFocus() }
    val paused = restoreResult(gridState, tail, target, index, cards.size, loading, hasMore, error, budget, onReturn)
    val skeleton = cards.isEmpty() && error == null && (loading || hasMore && budget != null && !paused)
    if (budget != null && hasMore) {
        MediaPageDemand(gridState, budget.pageVersion, loading, error, paused, onMore) {
            seeking || gridState.nearResultEnd(cards.size, columns)
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides io.github.kkwans.fileway.tv.FullRowVisibility) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            modifier = Modifier.fillMaxSize().testTag("media-works-results"),
            contentPadding = PaddingValues(start = MediaLayout.pageInset, end = MediaLayout.pageInset,
                top = MediaLayout.focusGutter, bottom = layout.vertical + 44.dp),
            horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (skeleton) {
                items(columns * 2, key = { "skeleton-$it" }, contentType = { "skeleton" }) { MediaWorksSkeletonCard() }
            }
            items(cards, key = { it.id }, contentType = { "work" }) { card ->
                MediaPoster(
                    card,
                    imageLoader,
                    { onItem(card.id) },
                    mounted.anchor(card.id),
                    width = width,
                    onFocused = { onFocusedCard?.invoke(card.id) },
                )
            }
            if (!skeleton && (loading || error != null || hasMore)) {
                item(key = "tail", contentType = "tail", span = { GridItemSpan(maxLineSpan) }) {
                    ResultTail("正在加载作品…", moreLabel, loading, error, hasMore, paused, budget, tail, onRetry, onMore) {
                        if (!mounted.restore()) onReturn()
                    }
                }
            }
        }
        }
        if (skeleton) MediaSkeletonStatus()
    }
}
