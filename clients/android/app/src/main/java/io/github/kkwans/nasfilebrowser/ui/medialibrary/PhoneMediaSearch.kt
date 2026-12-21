package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import io.github.kkwans.nasfilebrowser.ui.FilewayPhoneTabs
import io.github.kkwans.nasfilebrowser.ui.FilewayRefresh

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.data.MediaCatalogCollection
import io.github.kkwans.nasfilebrowser.data.MediaCatalogFileMatch
import io.github.kkwans.nasfilebrowser.data.MediaCatalogPerson
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySpace
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.fileway.design.R as Art

internal fun phoneMediaSearchShowsIntro(searched: Boolean, busy: Boolean): Boolean = !searched && !busy

internal fun phoneMediaSearchShowsEmpty(
    searched: Boolean,
    empty: Boolean,
    busy: Boolean,
    hasProblem: Boolean,
    hasMore: Boolean,
): Boolean = searched && empty && !busy && !hasProblem && !hasMore

/** Search and cancel remain available while a previous request is being cancelled. */
@Composable
internal fun PhoneMediaSearchBar(
    query: String,
    placeholder: String,
    onQuery: (String) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    autoFocus: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val isLight = colors.background.luminance() > 0.5f
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    LaunchedEffect(Unit) { if (autoFocus) requester.requestFocus() }

    Row(
        modifier = modifier.widthIn(max = 760.dp).fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            onClick = { focus.clearFocus(); onCancel() },
            shape = CircleShape,
            color = if (isLight) colors.surface else colors.surfaceContainerLow,
            border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (isLight) 0.8f else 0.5f)),
            modifier = Modifier.size(46.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                FilewayIcon(Art.drawable.fileway_ic_arrow_back, "返回", Modifier.size(20.dp), tint = colors.onSurface)
            }
        }
        Surface(
            shape = RoundedCornerShape(PhoneMediaRadius.pill),
            color = if (isLight) colors.surface else colors.surfaceContainerLow,
            border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (isLight) 0.85f else 0.55f)),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) {
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = PhoneMediaType.body.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                interactionSource = interaction,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) onSubmit() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(requester)
                    .semantics { contentDescription = placeholder },
                decorationBox = { inner ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 6.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onSubmit, enabled = query.isNotBlank(), modifier = Modifier.size(40.dp)) {
                            FilewayIcon(
                                Art.drawable.fileway_ic_search,
                                "搜索",
                                Modifier.size(19.dp),
                                tint = if (query.isNotBlank()) colors.primary else colors.onSurfaceVariant,
                            )
                        }
                        Box(Modifier.weight(1f).padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    placeholder,
                                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    style = PhoneMediaType.body,
                                    color = colors.onSurfaceVariant.copy(alpha = 0.82f),
                                )
                            }
                            inner()
                        }
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { onQuery("") }, modifier = Modifier.size(38.dp)) {
                                FilewayIcon(
                                    Art.drawable.fileway_ic_close,
                                    "清空搜索",
                                    Modifier.size(18.dp),
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                            Surface(
                                onClick = onSubmit,
                                shape = RoundedCornerShape(PhoneMediaRadius.pill),
                                color = colors.primary,
                                modifier = Modifier.padding(end = 2.dp),
                            ) {
                                Text(
                                    text = "搜索",
                                    style = phoneMediaTextStyle(13, 18, FontWeight.SemiBold),
                                    color = colors.onPrimary,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhoneMediaSearch(
    query: String,
    searched: Boolean,
    mode: MediaSearchMode,
    entries: List<MediaPoster>,
    loading: Boolean,
    problem: MediaProblem?,
    hasMore: Boolean,
    people: List<MediaCatalogPerson>,
    peopleLoading: Boolean,
    peopleProblem: MediaProblem?,
    peopleHasMore: Boolean,
    files: List<MediaCatalogFileMatch>,
    filesLoading: Boolean,
    filesProblem: MediaProblem?,
    filesHasMore: Boolean,
    collections: List<MediaCatalogCollection>,
    collectionsLoading: Boolean,
    collectionsProblem: MediaProblem?,
    collectionsHasMore: Boolean,
    canSearchFiles: Boolean,
    canSearchCollections: Boolean,
    imageLoader: ImageLoader,
    onAction: (PhoneMediaAction) -> Unit,
    display: PhoneMediaDisplayPreferences = PhoneMediaDisplayPreferences(),
) {
    val colors = MaterialTheme.colorScheme
    val isLight = colors.background.luminance() > 0.5f
    val focus = LocalFocusManager.current
    val busy = when (mode) {
        MediaSearchMode.WORKS -> loading
        MediaSearchMode.PEOPLE -> peopleLoading
        MediaSearchMode.FILES -> filesLoading
        MediaSearchMode.COLLECTIONS -> collectionsLoading
    }
    val issue = when (mode) {
        MediaSearchMode.WORKS -> problem
        MediaSearchMode.PEOPLE -> peopleProblem
        MediaSearchMode.FILES -> filesProblem
        MediaSearchMode.COLLECTIONS -> collectionsProblem
    }
    val more = when (mode) {
        MediaSearchMode.WORKS -> hasMore
        MediaSearchMode.PEOPLE -> peopleHasMore
        MediaSearchMode.FILES -> filesHasMore
        MediaSearchMode.COLLECTIONS -> collectionsHasMore
    }
    val empty = when (mode) {
        MediaSearchMode.WORKS -> entries.isEmpty()
        MediaSearchMode.PEOPLE -> people.isEmpty()
        MediaSearchMode.FILES -> files.isEmpty()
        MediaSearchMode.COLLECTIONS -> collections.isEmpty()
    }
    fun submit() {
        if (query.isNotBlank()) {
            focus.clearFocus()
            onAction(PhoneMediaAction.SubmitSearch(query))
        }
    }
    val phone = io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout.current.isCompact
    val modes = buildList {
        add(MediaSearchMode.WORKS to "作品")
        add(MediaSearchMode.PEOPLE to "人物")
        if (canSearchCollections) add(MediaSearchMode.COLLECTIONS to "合集")
        if (canSearchFiles) add(MediaSearchMode.FILES to "文件")
    }
    val selectedIndex = modes.indexOfFirst { it.first == mode }.coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = selectedIndex) { modes.size }
    val pagerScope = rememberCoroutineScope()
    val latestModes by rememberUpdatedState(modes)
    val latestMode by rememberUpdatedState(mode)
    val latestAction by rememberUpdatedState(onAction)
    LaunchedEffect(selectedIndex, modes.size) {
        if (selectedIndex in modes.indices && pagerState.currentPage != selectedIndex && !pagerState.isScrollInProgress) {
            pagerState.animateScrollToPage(selectedIndex)
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val target = latestModes.getOrNull(page)?.first ?: return@collect
            if (target != latestMode) latestAction(PhoneMediaAction.SearchMode(target))
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        val pageInset = phoneMediaGridSpec(maxWidth, LocalDensity.current.fontScale).pageInset
        val searchStates = rememberSaveableStateHolder()
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = pageInset, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PhoneMediaSearchBar(
                    query = query,
                    placeholder = when (mode) {
                        MediaSearchMode.WORKS -> if (phone) "搜索片名或年份" else "搜索影视标题、原名或年份"
                        MediaSearchMode.PEOPLE -> if (phone) "搜索导演或演员" else "搜索导演、演员等演职人员"
                        MediaSearchMode.FILES -> "搜索媒体文件名或路径"
                        MediaSearchMode.COLLECTIONS -> if (phone) "搜索系列合集" else "搜索系列合集名称"
                    },
                    onQuery = { onAction(PhoneMediaAction.UpdateSearchQuery(it)) },
                    onSubmit = ::submit,
                    onCancel = { onAction(PhoneMediaAction.CloseSearch) },
                    autoFocus = query.isBlank() && !searched,
                )
                if (phone) {
                    FilewayPhoneTabs(modes.map { it.second }, selectedIndex, pager = pagerState) { target ->
                        pagerScope.launch { pagerState.animateScrollToPage(target) }
                        onAction(PhoneMediaAction.SearchMode(modes[target].first))
                    }
                } else Surface(
                    shape = CircleShape,
                    color = if (isLight) colors.surfaceContainerLow else colors.surfaceContainer,
                    border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (isLight) 0.65f else 0.40f)),
                ) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        modes.forEach { (itemMode, label) ->
                            SearchCategoryCapsule(
                                label = label,
                                selected = mode == itemMode,
                                onClick = { onAction(PhoneMediaAction.SearchMode(itemMode)) },
                            )
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.55f))

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                key = { modes[it].first.name },
            ) { pageIndex ->
                val pageMode = modes[pageIndex].first
                val pageBusy = when (pageMode) {
                    MediaSearchMode.WORKS -> loading
                    MediaSearchMode.PEOPLE -> peopleLoading
                    MediaSearchMode.FILES -> filesLoading
                    MediaSearchMode.COLLECTIONS -> collectionsLoading
                }
                val pageIssue = when (pageMode) {
                    MediaSearchMode.WORKS -> problem
                    MediaSearchMode.PEOPLE -> peopleProblem
                    MediaSearchMode.FILES -> filesProblem
                    MediaSearchMode.COLLECTIONS -> collectionsProblem
                }
                val pageMore = when (pageMode) {
                    MediaSearchMode.WORKS -> hasMore
                    MediaSearchMode.PEOPLE -> peopleHasMore
                    MediaSearchMode.FILES -> filesHasMore
                    MediaSearchMode.COLLECTIONS -> collectionsHasMore
                }
                val pageEmpty = when (pageMode) {
                    MediaSearchMode.WORKS -> entries.isEmpty()
                    MediaSearchMode.PEOPLE -> people.isEmpty()
                    MediaSearchMode.FILES -> files.isEmpty()
                    MediaSearchMode.COLLECTIONS -> collections.isEmpty()
                }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                searchStates.SaveableStateProvider(pageMode.name) {
                    val gridColumns = when (pageMode) {
                        MediaSearchMode.WORKS -> phoneMediaGridSpec(maxWidth, LocalDensity.current.fontScale).columns
                        MediaSearchMode.PEOPLE -> if (maxWidth >= 840.dp) 3 else if (maxWidth >= 600.dp) 2 else 1
                        MediaSearchMode.COLLECTIONS -> if (maxWidth >= 840.dp) 3 else if (maxWidth >= 600.dp) 2 else 1
                        MediaSearchMode.FILES -> if (maxWidth >= 600.dp) 2 else 1
                    }
                    val gridState = rememberLazyGridState()
                    var lastQuery by rememberSaveable { mutableStateOf(query) }
                    LaunchedEffect(query) {
                        if (lastQuery != query) {
                            gridState.scrollToItem(0)
                            lastQuery = query
                        }
                    }
                    PhoneMediaGridLoadMore(gridState, pageMore, pageBusy, pageIssue != null, enabled = searched && pageMode == mode) {
                        onAction(PhoneMediaAction.LoadMoreSearch)
                    }
                    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    FilewayRefresh(
                        refreshing = searched && pageBusy && !pageEmpty,
                        onRefresh = { if (searched) onAction(PhoneMediaAction.Refresh("search")) },
                        enabled = searched,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(gridColumns),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = pageInset,
                            end = pageInset,
                            top = FilewaySpace.content,
                            bottom = 24.dp + navBottom,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(FilewaySpace.content),
                        verticalArrangement = Arrangement.spacedBy(if (pageMode == MediaSearchMode.WORKS) FilewaySpace.page else 12.dp),
                    ) {
                        if (phoneMediaSearchShowsIntro(searched, pageBusy) && pageIssue == null) {
                            item(key = "search-intro", span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 24.dp), contentAlignment = Alignment.Center) {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = if (isLight) colors.surface else colors.surfaceContainerLow,
                                        border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (isLight) 0.70f else 0.45f)),
                                        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 32.dp, vertical = 34.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Surface(
                                                shape = CircleShape,
                                                color = colors.primary.copy(alpha = if (isLight) 0.09f else 0.16f),
                                                border = BorderStroke(0.5.dp, colors.primary.copy(alpha = 0.22f)),
                                                modifier = Modifier.size(56.dp),
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    FilewayIcon(
                                                        Art.drawable.fileway_ic_search,
                                                        null,
                                                        Modifier.size(24.dp),
                                                        tint = colors.primary,
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "搜索影视媒体库",
                                                style = phoneMediaTextStyle(20, 26, FontWeight.Bold),
                                                color = colors.onSurface,
                                            )
                                            Text(
                                                text = "输入片名、原名、演职员、系列合集或文件名，快速定位你想看的内容。",
                                                style = PhoneMediaType.secondary,
                                                color = colors.onSurfaceVariant,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (pageBusy && pageMode == MediaSearchMode.WORKS && entries.isEmpty()) {
                            items(List(gridColumns * 2) { it }, key = { "search-skeleton/$it" }) { PhonePosterSkeleton() }
                        } else if (pageBusy && pageEmpty) {
                            item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                                PhoneDetailLoading(
                                    when (pageMode) {
                                        MediaSearchMode.WORKS -> "正在搜索影视作品"
                                        MediaSearchMode.PEOPLE -> "正在搜索演职人员"
                                        MediaSearchMode.FILES -> "正在搜索媒体文件"
                                        MediaSearchMode.COLLECTIONS -> "正在搜索系列合集"
                                    },
                                )
                            }
                        }
                        if (pageIssue != null && pageEmpty) {
                            item(key = "problem", span = { GridItemSpan(maxLineSpan) }) {
                                MediaProblemCard(pageIssue, { onAction(PhoneMediaAction.Retry("search")) })
                            }
                        }
                        if (phoneMediaSearchShowsEmpty(searched, pageEmpty, pageBusy, pageIssue != null, pageMore)) {
                            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                                FilewayEmptyState(
                                    Art.drawable.fileway_ic_search,
                                    when (pageMode) {
                                        MediaSearchMode.WORKS -> "没有找到相关作品"
                                        MediaSearchMode.PEOPLE -> "没有找到相关人物"
                                        MediaSearchMode.FILES -> "没有找到相关文件"
                                        MediaSearchMode.COLLECTIONS -> "没有找到相关合集"
                                    },
                                    when (pageMode) {
                                        MediaSearchMode.WORKS -> "试试缩短片名、切换原名或检查其他分类。"
                                        MediaSearchMode.PEOPLE -> "试试使用姓名中的一部分。"
                                        MediaSearchMode.FILES -> "试试使用文件名中的一部分。"
                                        MediaSearchMode.COLLECTIONS -> "试试使用合集名称中的一部分。"
                                    },
                                )
                            }
                        }
                        if (searched && pageEmpty && !pageBusy && pageIssue == null && pageMore) {
                            item(key = "partial", span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    "仍在查找，可继续加载更多结果",
                                    style = PhoneMediaType.secondary,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = FilewaySpace.content),
                                )
                            }
                        }
                        when (pageMode) {
                            MediaSearchMode.WORKS -> items(entries, key = { "search/${it.id}" }) { entry ->
                                MediaPosterCard(entry, imageLoader, display.showCardRatings) {
                                    onAction(PhoneMediaAction.OpenItem(entry.id))
                                }
                            }
                            MediaSearchMode.PEOPLE -> items(people, key = { "people/${it.ref.libraryId}/${it.ref.personId}" }) { person ->
                                PhoneMediaPersonResult(person, imageLoader) {
                                    onAction(PhoneMediaAction.OpenCatalogPerson(person.ref.libraryId, person.ref.personId))
                                }
                            }
                            MediaSearchMode.FILES -> items(files, key = { "files/${it.fileId}" }) { file ->
                                PhoneMediaFileResult(file.fileName, poster(file.card), imageLoader) {
                                    onAction(PhoneMediaAction.OpenItem(key(file.card.ref)))
                                }
                            }
                            MediaSearchMode.COLLECTIONS -> items(collections, key = { "collections/${it.ref.libraryId}/${it.ref.collectionId}" }) { collection ->
                                PhoneMediaCollectionResult(collection, imageLoader) {
                                    onAction(PhoneMediaAction.OpenCollection(collection.ref.libraryId, collection.ref.collectionId))
                                }
                            }
                        }
                        if (pageIssue != null && !pageEmpty) {
                            item(key = "tail-problem", span = { GridItemSpan(maxLineSpan) }) {
                                MediaProblemCard(pageIssue, { onAction(PhoneMediaAction.Retry("search")) })
                            }
                        }
                        if (pageBusy && !pageEmpty) {
                            item(key = "tail-loading", span = { GridItemSpan(maxLineSpan) }) {
                                PhoneDetailLoading("正在加载更多结果")
                            }
                        }
                        if (pageMore && !pageBusy && pageIssue == null) {
                            item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                                MediaPaging("search", false, true, onAction)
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
private fun SearchCategoryCapsule(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isLight = colors.background.luminance() > 0.5f
    val container by animateColorAsState(
        targetValue = when {
            selected && isLight -> colors.surface
            selected -> colors.surfaceContainerHigh
            else -> Color.Transparent
        },
        label = "searchModeBg",
    )
    val content by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.onSurfaceVariant,
        label = "searchModeFg",
    )
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = container,
        shadowElevation = if (selected && isLight) 1.dp else 0.dp,
        border = if (selected) BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (isLight) 0.45f else 0.28f)) else null,
        modifier = Modifier.heightIn(min = 34.dp).semantics { role = Role.Tab },
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text(
                text = label,
                style = phoneMediaTextStyle(13, 18, if (selected) FontWeight.SemiBold else FontWeight.Medium),
                color = content,
                maxLines = 1,
            )
        }
    }
}
