package io.github.kkwans.fileway.tv.medialibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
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
) {
    val layout = LocalTvLayout.current
    val ribbon = LocalTvRibbon.current
    val interactive = LocalTvInteractive.current && ribbon.bodyActive
    val binding = LocalTvMediaFocusBinding.current
    val colors = LocalMediaColors.current
    val keyboard = remember { FocusRequester() }
    var lastKey by rememberSaveable { mutableIntStateOf(0) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val local = rememberTvLocalMatches(suggestions, query)
    val cards = remember(local, entries, error) {
        if (error != null) entries else (entries + local).distinctBy { it.id }
    }
    val modes = buildList {
        add(TvMediaSearchMode.WORKS to "影视")
        if (canSearchFiles) add(TvMediaSearchMode.FILES to "文件")
        add(TvMediaSearchMode.PEOPLE to "人物")
        if (canSearchCollections) add(TvMediaSearchMode.COLLECTIONS to "合集")
    }
    val titles = when (mode) {
        TvMediaSearchMode.WORKS -> cards.take(3).map { it.title }
        TvMediaSearchMode.FILES -> files.take(3).map { it.fileName }
        TvMediaSearchMode.PEOPLE -> people.take(3).map { it.name }
        TvMediaSearchMode.COLLECTIONS -> collections.take(3).map { it.name }
    }
    fun edit(value: String) {
        editing = true
        onQuery(value)
    }
    fun submit() {
        editing = false
        if (query.isNotBlank()) onSubmit()
    }
    LaunchedEffect(query, editing, interactive, mode, searched) {
        if (interactive && editing && query.isNotBlank() && !searched) {
            delay(350)
            submit()
        }
    }
    var restoreKey by remember { mutableStateOf(false) }
    fun showKeys() {
        expanded = false
        restoreKey = true
    }
    BackHandler(interactive && expanded) { showKeys() }
    LaunchedEffect(interactive, restoreKey, expanded, binding?.targetOrigin) {
        if (interactive && binding?.targetOrigin == "search") expanded = false
        if (interactive && !expanded && (restoreKey || binding == null)) {
            withFrameNanos { }
            keyboard.requestFocus()
            restoreKey = false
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
    val ids = when (mode) {
        TvMediaSearchMode.WORKS -> cards.map { it.id }
        TvMediaSearchMode.PEOPLE -> people.map { "person:${it.ref.libraryId}/${it.ref.personId}" }
        TvMediaSearchMode.FILES -> files.map { "file:${it.id}" }
        TvMediaSearchMode.COLLECTIONS -> collections.map { "collection:${it.id}" }
    }
    val empty = ids.isEmpty()
    val compact = layout.height - layout.contentTop - layout.vertical < 386.dp
    val grid = key(mode, query) { rememberLazyGridState() }
    val resultsFocus = remember { FocusRequester() }
    var enterResults by remember { mutableStateOf(false) }
    LaunchedEffect(enterResults, interactive, empty) {
        if (enterResults && interactive && !empty) {
            withFrameNanos { }
            resultsFocus.requestFocus()
        }
        enterResults = false
    }
    val target = binding?.targetId
    LaunchedEffect(target, interactive, ids, mode, query) {
        if (!interactive) return@LaunchedEffect
        val index = ids.indexOfFirst { it == target }
        if (index >= 0 && grid.layoutInfo.visibleItemsInfo.none { it.index == index }) grid.scrollToItem(index)
    }
    val work = mode == TvMediaSearchMode.WORKS
    val single = work && cards.size == 1 && !more && !busy
    val columns = when {
        single -> 1
        !work -> if (layout.contentWidth >= 675.dp) 2 else 1
        else -> (layout.contentWidth / 136.dp).toInt().coerceIn(2, 6)
    }
    Column(Modifier.fillMaxSize()
        .padding(start = layout.horizontal, end = layout.horizontal, top = layout.contentTop, bottom = layout.vertical),
        verticalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 11.dp)) {
        Row(Modifier.fillMaxWidth().focusProperties { up = ribbon.up },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (mode == TvMediaSearchMode.COLLECTIONS) MediaIconAction("返回", onBack, Art.drawable.fileway_ic_arrow_back)
            val prompt = when (mode) {
                TvMediaSearchMode.WORKS -> "输入中文、拼音首字母或片名"
                TvMediaSearchMode.PEOPLE -> "演员、导演或编剧姓名"
                TvMediaSearchMode.FILES -> "媒体文件名"
                TvMediaSearchMode.COLLECTIONS -> "合集名称"
            }
            TvSearchInput(prompt, query, ::edit, ::submit, Modifier.weight(1f))
            if (expanded) MediaAction("继续输入", ::showKeys, Modifier.height(41.dp))
            else {
                MediaAction("退格", { edit(tvEraseCharacter(query)) }, Modifier.height(41.dp),
                    icon = Art.drawable.fileway_ic_backspace)
                MediaAction("清空", { edit("") }, Modifier.height(41.dp), icon = Art.drawable.fileway_ic_close)
            }
        }
        if (!expanded) TvSearchKeyboard(titles.distinct(), keyboard, lastKey, { lastKey = it },
            { edit(query + it) }, { edit(it); showKeys() }, compact)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            modes.forEach { (value, label) ->
                val selected = value == mode
                val count = if (selected && !empty) " ${ids.size}" + if (more) "+" else "" else ""
                MediaAction(label + count, { if (!selected) onMode(value) }, Modifier.height(40.dp), selected = selected)
            }
            if (!expanded && !empty) MediaAction("展开结果", { expanded = true; enterResults = true }, Modifier.height(40.dp))
            if (query.isNotBlank()) MediaAction("搜索", ::submit, Modifier.height(40.dp), enabled = !busy)
        }
        if (busy && empty && issue == null) {
            key(mode, query) {
                TvLoadingSkeleton(TvSkeleton.SEARCH, Modifier.weight(1f), "正在搜索")
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns), state = grid,
                modifier = Modifier.weight(1f).fillMaxWidth().focusRequester(resultsFocus).focusGroup().testTag("media-search-results"),
                contentPadding = PaddingValues(4.dp), horizontalArrangement = Arrangement.spacedBy(13.dp),
                verticalArrangement = Arrangement.spacedBy(15.dp),
            ) {
                if (empty && !searched && !busy && issue == null && query.isBlank()) {
                    item(key = "prompt", span = { GridItemSpan(maxLineSpan) }) {
                        Text(when (mode) {
                            TvMediaSearchMode.WORKS -> "按片名或原名查找影视"
                            TvMediaSearchMode.FILES -> "按媒体文件名查找关联作品"
                            TvMediaSearchMode.PEOPLE -> "按姓名查找演员、导演或编剧"
                            TvMediaSearchMode.COLLECTIONS -> "按名称查找合集"
                        }, color = colors.secondary, style = MediaType.secondary)
                    }
                }
                if (tvMediaSearchShowsEmpty(searched, empty, busy, issue, more)) {
                    item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        MediaStatus("没有找到相关${modes.firstOrNull { it.first == mode }?.second.orEmpty()}，试试缩短关键词。")
                    }
                }
                items(ids.size, key = { "result:" + ids[it] }) { i ->
                    when (mode) {
                        TvMediaSearchMode.WORKS -> {
                            val card = cards[i]
                            if (single) TvSearchHit(card.id, "poster", card.title,
                                listOfNotNull(card.metadataLabel, card.overview).filter { it.isNotBlank() }.joinToString(" · "),
                                { MediaArtwork(card.backdrop ?: card.poster, imageLoader, Modifier.fillMaxSize()) },
                                { onItem(card.id) })
                            else if (expanded) BoxWithConstraints(Modifier.fillMaxWidth()) {
                                MediaPoster(card, imageLoader, { onItem(card.id) }, width = maxWidth)
                            } else TvCompactSearchPoster(card, imageLoader, onItem)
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
                if (issue != null) item(key = "issue", span = { GridItemSpan(maxLineSpan) }) { MediaStatus(issue, onRetry) }
                if (busy) item(key = "busy", span = { GridItemSpan(maxLineSpan) }) { MediaInlineLoading("正在搜索…") }
                if (more && issue == null) item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                    MediaAction("加载更多", { if (!busy) onMore() })
                }
            }
        }
    }
}

@Composable
private fun TvSearchInput(
    prompt: String, query: String, edit: (String) -> Unit, submit: () -> Unit, modifier: Modifier,
) {
    val colors = LocalMediaColors.current
    val surfaces = LocalTvSurfaces.current
    val gateway = LocalTvRemoteGateway.current
    val interactive = LocalTvInteractive.current
    var focused by remember { mutableStateOf(false) }
    val latestEdit by rememberUpdatedState(edit)
    val receive = remember { { text: String -> latestEdit(text) } }
    DisposableEffect(gateway, focused, interactive) {
        if (focused && interactive) gateway?.input = receive
        onDispose { if (gateway?.input === receive) gateway.input = null }
    }
    val style = tvTextStyle(17.5f, 24f)
    BasicTextField(
        value = query, onValueChange = edit, singleLine = true, enabled = interactive,
        textStyle = style.copy(color = colors.text), cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }),
        modifier = modifier.heightIn(min = 43.dp).onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = prompt }.background(surfaces.chrome, CircleShape)
            .border(if (focused) 2.dp else .75.dp, if (focused) colors.focus else surfaces.outline, CircleShape),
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
) {
    Column(Modifier.fillMaxSize()) {
        header()
        if (!loading && cards.isEmpty() && !hasMore) {
            val colors = LocalMediaColors.current
            Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = MediaLayout.pageInset),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                Text(error ?: emptyMessage, style = MediaType.body, color = colors.secondary)
                if (error != null) MediaAction("重试", onRetry, icon = Art.drawable.fileway_ic_refresh)
            }
            return@Column
        }
        if (loading && cards.isEmpty() && error == null) MediaSkeletonStatus()
        TvMediaWorksGrid(
            cards = cards,
            imageLoader = imageLoader,
            loading = loading,
            error = error,
            hasMore = hasMore,
            onItem = onItem,
            onRetry = onRetry,
            onMore = onMore,
            moreLabel = "加载更多作品",
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("media-works-results"),
        )
    }
}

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
    modifier: Modifier = Modifier,
    moreLabel: String = "加载更多",
) {
    val gridState = rememberLazyGridState()
    val layout = LocalTvLayout.current
    val minimum = 160.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val columns = ((layout.contentWidth + MediaLayout.itemGap) / (minimum + MediaLayout.itemGap)).toInt().coerceIn(1, 6)
    val width = (layout.contentWidth - MediaLayout.itemGap * (columns - 1)) / columns
    val binding = LocalTvMediaFocusBinding.current
    val target = binding?.targetId?.takeIf { binding.targetOrigin == "poster" }
    LaunchedEffect(gridState, target, cards.size) {
        if (target == null) return@LaunchedEffect
        val index = cards.indexOfFirst { it.id == target }
        if (index >= 0 && gridState.layoutInfo.visibleItemsInfo.none { it.index == index }) gridState.scrollToItem(index)
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = gridState,
        modifier = modifier,
        contentPadding = PaddingValues(start = MediaLayout.pageInset, end = MediaLayout.pageInset,
            top = MediaLayout.focusGutter, bottom = layout.vertical + MediaLayout.focusGutter),
        horizontalArrangement = Arrangement.spacedBy(MediaLayout.itemGap),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (loading && cards.isEmpty()) {
            items(columns * 2, key = { "skeleton-$it" }, contentType = { "skeleton" }) { MediaWorksSkeletonCard() }
        }
        items(cards, key = { it.id }, contentType = { "work" }) { card ->
            MediaPoster(card, imageLoader, { onItem(card.id) }, width = width)
        }
        if (loading && cards.isNotEmpty()) {
            item(key = "loading-more", contentType = "loading", span = { GridItemSpan(maxLineSpan) }) { MediaInlineLoading("正在加载更多…") }
        }
        if (error != null) item(key = "error", contentType = "error", span = { GridItemSpan(maxLineSpan) }) { MediaStatus(error, onRetry) }
        if (hasMore && !loading) item(key = "more", contentType = "more", span = { GridItemSpan(maxLineSpan) }) {
            MediaAction(moreLabel, onMore, modifier = Modifier.padding(horizontal = MediaLayout.pageInset))
        }
    }
}

@Composable
private fun MediaWorksSkeletonCard() {
    val colors = LocalMediaColors.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(colors.raised, MediaLayout.shape))
        Box(Modifier.fillMaxWidth().height(56.dp).background(colors.raised, RoundedCornerShape(4.dp)))
        Box(Modifier.fillMaxWidth(.55f).height(24.dp).background(colors.raised, RoundedCornerShape(4.dp)))
    }
}
