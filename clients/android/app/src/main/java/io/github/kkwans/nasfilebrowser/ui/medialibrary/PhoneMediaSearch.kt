package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.nasfilebrowser.data.MediaCatalogCollection
import io.github.kkwans.nasfilebrowser.data.MediaCatalogFileMatch
import io.github.kkwans.nasfilebrowser.data.MediaCatalogPerson
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaEmptyState as FilewayEmptyState
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySpace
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
    query: String, placeholder: String, onQuery: (String) -> Unit, onSubmit: () -> Unit,
    onCancel: () -> Unit, autoFocus: Boolean = false, modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    LaunchedEffect(Unit) { if (autoFocus) requester.requestFocus() }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicTextField(value = query, onValueChange = onQuery, singleLine = true,
            textStyle = PhoneMediaType.body.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), interactionSource = interaction,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) onSubmit() }),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).focusRequester(requester)
                .semantics { contentDescription = placeholder }
                .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(50)),
            decorationBox = { inner ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onSubmit, enabled = query.isNotBlank(), modifier = Modifier.size(48.dp)) {
                        FilewayIcon(Art.drawable.fileway_ic_search, "搜索", Modifier.size(20.dp))
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text(placeholder, style = PhoneMediaType.body,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        inner()
                    }
                    if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }, modifier = Modifier.size(48.dp)) {
                        FilewayIcon(Art.drawable.fileway_ic_close, "清空搜索", Modifier.size(20.dp))
                    }
                }
            })
        TextButton(onClick = { focus.clearFocus(); onCancel() }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("取消", style = PhoneMediaType.action)
        }
    }
}

@Composable
internal fun PhoneMediaSearch(query: String, searched: Boolean, mode: MediaSearchMode,
    entries: List<MediaPoster>, loading: Boolean, problem: MediaProblem?, hasMore: Boolean,
    people: List<MediaCatalogPerson>, peopleLoading: Boolean, peopleProblem: MediaProblem?, peopleHasMore: Boolean,
    files: List<MediaCatalogFileMatch>, filesLoading: Boolean, filesProblem: MediaProblem?, filesHasMore: Boolean,
    collections: List<MediaCatalogCollection>, collectionsLoading: Boolean, collectionsProblem: MediaProblem?, collectionsHasMore: Boolean,
    canSearchFiles: Boolean, canSearchCollections: Boolean, imageLoader: ImageLoader, onAction: (PhoneMediaAction) -> Unit,
    display: PhoneMediaDisplayPreferences = PhoneMediaDisplayPreferences()) {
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
            focus.clearFocus(); onAction(PhoneMediaAction.SubmitSearch(query))
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pageInset = phoneMediaGridSpec(maxWidth, LocalDensity.current.fontScale).pageInset
        val searchStates = rememberSaveableStateHolder()
        Column(Modifier.fillMaxSize()) {
            PhoneMediaSearchBar(query, when (mode) {
                MediaSearchMode.WORKS -> "搜索影视标题或原名"
                MediaSearchMode.PEOPLE -> "搜索演职人员"
                MediaSearchMode.FILES -> "搜索媒体文件名"
                MediaSearchMode.COLLECTIONS -> "搜索合集名称"
            }, onQuery = { onAction(PhoneMediaAction.UpdateSearchQuery(it)) }, onSubmit = ::submit,
                onCancel = { onAction(PhoneMediaAction.CloseSearch) }, autoFocus = query.isBlank() && !searched,
                modifier = Modifier.padding(start = pageInset, end = pageInset - 8.dp, top = 8.dp, bottom = 4.dp))
            LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = pageInset),
                horizontalArrangement = Arrangement.spacedBy(FilewaySpace.small)) {
                item {
                    FilterChip(mode == MediaSearchMode.WORKS, { onAction(PhoneMediaAction.SearchMode(MediaSearchMode.WORKS)) },
                        modifier = Modifier.heightIn(min = 48.dp), label = { Text("影视", style = PhoneMediaType.action) })
                }
                item {
                    FilterChip(mode == MediaSearchMode.PEOPLE, { onAction(PhoneMediaAction.SearchMode(MediaSearchMode.PEOPLE)) },
                        modifier = Modifier.heightIn(min = 48.dp), label = { Text("人物", style = PhoneMediaType.action) })
                }
                if (canSearchFiles) item {
                    FilterChip(mode == MediaSearchMode.FILES, { onAction(PhoneMediaAction.SearchMode(MediaSearchMode.FILES)) },
                        modifier = Modifier.heightIn(min = 48.dp), label = { Text("文件", style = PhoneMediaType.action) })
                }
                if (canSearchCollections) item {
                    FilterChip(mode == MediaSearchMode.COLLECTIONS, { onAction(PhoneMediaAction.SearchMode(MediaSearchMode.COLLECTIONS)) },
                        modifier = Modifier.heightIn(min = 48.dp), label = { Text("合集", style = PhoneMediaType.action) })
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
              searchStates.SaveableStateProvider(mode.name) {
                val columns = phoneMediaGridSpec(maxWidth, LocalDensity.current.fontScale).columns
                val gridState = rememberLazyGridState()
                var lastQuery by rememberSaveable { mutableStateOf(query) }
                LaunchedEffect(query) {
                    if (lastQuery != query) { gridState.scrollToItem(0); lastQuery = query }
                }
                PhoneMediaGridLoadMore(gridState, more, busy, issue != null, enabled = searched) {
                    onAction(PhoneMediaAction.LoadMoreSearch)
                }
                LazyVerticalGrid(columns = GridCells.Fixed(columns), state = gridState, modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = pageInset, end = pageInset, top = FilewaySpace.small, bottom = FilewaySpace.section),
                    horizontalArrangement = Arrangement.spacedBy(FilewaySpace.content), verticalArrangement = Arrangement.spacedBy(FilewaySpace.page)) {
                    if (phoneMediaSearchShowsIntro(searched, busy) && issue == null) item(key = "search-intro", span = { GridItemSpan(maxLineSpan) }) {
                        FilewayEmptyState(Art.drawable.fileway_ic_search, "搜索影视",
                            "输入关键词后搜索" + buildList {
                                add("影视"); add("人物")
                                if (canSearchFiles) add("文件")
                                if (canSearchCollections) add("合集")
                            }.joinToString("、") + "。")
                    }
                    if (busy && mode == MediaSearchMode.WORKS && entries.isEmpty()) {
                        items(List(columns * 2) { it }, key = { "search-skeleton/$it" }) { PhonePosterSkeleton() }
                    } else if (busy && empty) {
                        item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                            PhoneDetailLoading(when (mode) {
                                MediaSearchMode.WORKS -> "正在加载更多影视"
                                MediaSearchMode.PEOPLE -> "正在搜索人物"
                                MediaSearchMode.FILES -> "正在搜索文件"
                                MediaSearchMode.COLLECTIONS -> "正在搜索合集"
                            })
                        }
                    }
                    if (issue != null && empty) item(key = "problem", span = { GridItemSpan(maxLineSpan) }) {
                        MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("search")) })
                    }
                    if (phoneMediaSearchShowsEmpty(searched, empty, busy, issue != null, more)) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        FilewayEmptyState(Art.drawable.fileway_ic_search, when (mode) {
                            MediaSearchMode.WORKS -> "没有找到相关影视"
                            MediaSearchMode.PEOPLE -> "没有找到相关人物"
                            MediaSearchMode.FILES -> "没有找到相关文件"
                            MediaSearchMode.COLLECTIONS -> "没有找到相关合集"
                        }, when (mode) {
                            MediaSearchMode.WORKS -> "试试缩短片名或使用原名。"
                            MediaSearchMode.PEOPLE -> "试试使用姓名中的一部分。"
                            MediaSearchMode.FILES -> "试试使用文件名中的一部分。"
                            MediaSearchMode.COLLECTIONS -> "试试使用合集名称中的一部分。"
                        })
                    }
                    if (searched && empty && !busy && issue == null && more) item(key = "partial", span = { GridItemSpan(maxLineSpan) }) {
                        Text("仍在查找，可继续加载更多结果", style = PhoneMediaType.secondary,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(vertical = FilewaySpace.content))
                    }
                    when (mode) {
                        MediaSearchMode.WORKS -> items(entries, key = { "search/${it.id}" }) { entry ->
                            MediaPosterCard(entry, imageLoader, display.showCardRatings) { onAction(PhoneMediaAction.OpenItem(entry.id)) }
                        }
                        MediaSearchMode.PEOPLE -> items(people, key = { "people/${it.ref.libraryId}/${it.ref.personId}" },
                            span = { GridItemSpan(maxLineSpan) }) { person ->
                            PhoneMediaPersonResult(person, imageLoader) {
                                onAction(PhoneMediaAction.OpenCatalogPerson(person.ref.libraryId, person.ref.personId))
                            }
                        }
                        MediaSearchMode.FILES -> items(files, key = { "files/${it.fileId}" },
                            span = { GridItemSpan(maxLineSpan) }) { file ->
                            PhoneMediaFileResult(file.fileName, poster(file.card), imageLoader) {
                                onAction(PhoneMediaAction.OpenItem(key(file.card.ref)))
                            }
                        }
                        MediaSearchMode.COLLECTIONS -> items(collections, key = { "collections/${it.ref.libraryId}/${it.ref.collectionId}" },
                            span = { GridItemSpan(maxLineSpan) }) { collection ->
                            PhoneMediaCollectionResult(collection, imageLoader) {
                                onAction(PhoneMediaAction.OpenCollection(collection.ref.libraryId, collection.ref.collectionId))
                            }
                        }
                    }
                    if (issue != null && !empty) item(key = "tail-problem", span = { GridItemSpan(maxLineSpan) }) {
                        MediaProblemCard(issue, { onAction(PhoneMediaAction.Retry("search")) })
                    }
                    if (busy && !empty) item(key = "tail-loading", span = { GridItemSpan(maxLineSpan) }) {
                        PhoneDetailLoading("正在加载更多结果")
                    }
                    if (more && !busy && issue == null) item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                        MediaPaging("search", false, true, onAction)
                    }
                }
              }
            }
        }
    }
}
