package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.kkwans.nasfilebrowser.data.MediaCatalogSort
import io.github.kkwans.nasfilebrowser.data.MediaLibrarySummary

/** The owner supplies the account, source and connection revision. Neither labels nor
 * the user's ordering are part of a page's identity. */
internal data class MediaBrowsePage(
    val root: PhoneMediaPage,
    val library: String? = null,
    val category: String? = null,
    val collections: Boolean = false,
) {
    val key = if (collections) "$root/hub/${library.orEmpty()}"
        else "$root/catalog/${library.orEmpty()}/${category.orEmpty()}"

    fun queryFrom(selection: PhoneMediaBrowseSelection): PhoneMediaBrowseSelection {
        if (collections) return PhoneMediaBrowseSelection(libraryId = library)
        val kind = category ?: selection.kind
        return selection.copy(libraryId = library, kind = kind,
            sort = selection.sort.takeUnless { it == MediaCatalogSort.UPDATED && kind != "series" } ?: MediaCatalogSort.NEWEST)
    }
}

internal data class MediaBrowseTab(val page: MediaBrowsePage, val label: String, val clearOnReselect: Boolean = false)

internal fun mediaBrowsePage(root: PhoneMediaPage, library: String?, category: String?, collections: Boolean) =
    MediaBrowsePage(root, library.takeIf { root == PhoneMediaPage.LIBRARIES || collections },
        category.takeIf { root == PhoneMediaPage.CATEGORIES && !collections }, collections)

internal fun mediaBrowseTabs(
    root: PhoneMediaPage,
    libraries: List<MediaLibrarySummary>,
    selectedLibrary: String?,
    categories: List<MediaCategory>,
    collections: Boolean,
    preferences: PhoneMediaDisplayPreferences,
): List<MediaBrowseTab> = buildList {
    if (root == PhoneMediaPage.HOME) return@buildList
    if (root == PhoneMediaPage.LIBRARIES) {
        add(MediaBrowseTab(MediaBrowsePage(root), "全部"))
        val allowed = libraries.associateBy { it.id }
        val visible = preferences.visibleLibraryIds(allowed.keys.toList())
        if (selectedLibrary != null && selectedLibrary !in visible) {
            allowed[selectedLibrary]?.let {
                add(MediaBrowseTab(MediaBrowsePage(root, library = it.id), it.name, clearOnReselect = true))
            }
        }
        visible.forEach { id ->
            add(MediaBrowseTab(MediaBrowsePage(root, library = id), allowed.getValue(id).name))
        }
    } else {
        categories.distinctBy { it.id }.forEach {
            add(MediaBrowseTab(MediaBrowsePage(root, category = it.id), it.label))
        }
    }
    if (collections && isNotEmpty() && libraries.isNotEmpty() &&
        (selectedLibrary == null || libraries.any { it.id == selectedLibrary })) {
        add(MediaBrowseTab(MediaBrowsePage(root, selectedLibrary, collections = true), "系列合集"))
    }
}

internal val PhoneMediaHomeState.catalogControlsAvailable: Boolean
    get() = canFilterAndSort && !collectionsSelected && libraryExists

internal data class BrowseAnchor(val key: String, val offset: Int)

/** The panel and its optional return anchor live together, one per page. A bookmark
 * is never used to recover another query, a replaced snapshot or a new session. */
internal class MediaFilterReturn {
    private data class Bookmark(
        val selection: PhoneMediaBrowseSelection,
        val generation: Long?,
        val anchor: BrowseAnchor?,
    ) {
        fun matches(query: PhoneMediaBrowseSelection, current: Long?) =
            selection == query && (generation == null || generation == current)
    }
    private val panels = mutableStateMapOf<String, Bookmark>()

    fun expanded(page: MediaBrowsePage, selection: PhoneMediaBrowseSelection, generation: Long?) =
        panels[page.key]?.matches(selection, generation) == true

    fun canSaveExpanded(key: String, selection: PhoneMediaBrowseSelection) =
        panels[key]?.let { it.selection == selection && it.anchor == null } == true

    fun expandWithoutAnchor(key: String, selection: PhoneMediaBrowseSelection) {
        panels[key] = Bookmark(selection, null, null)
    }

    fun capture(page: MediaBrowsePage, selection: PhoneMediaBrowseSelection, generation: Long?, anchor: BrowseAnchor?) {
        panels[page.key] = Bookmark(selection, generation, anchor?.takeIf {
            generation != null && it.key.startsWith("poster/")
        })
    }

    fun consume(
        page: MediaBrowsePage, selection: PhoneMediaBrowseSelection, generation: Long?,
        posters: List<MediaPoster>, leadingItems: Int,
    ): Pair<Int, Int>? {
        val saved = panels.remove(page.key) ?: return null
        val anchor = saved.anchor ?: return null
        if (!saved.matches(selection, generation)) return null
        val key = anchor.key.removePrefix("poster/")
        val index = posters.indexOfFirst { (it.gridAnchor ?: it.id) == key }
        return if (index >= 0) index + leadingItems to anchor.offset else null
    }

    fun clear(page: MediaBrowsePage) { panels.remove(page.key) }
    fun clear() { panels.clear() }
}

internal class MediaBrowsePosition(
    val selection: PhoneMediaBrowseSelection,
    restore: BrowseAnchor? = null,
) {
    val grid = LazyGridState()
    var pending by mutableStateOf(restore)
    var lastAnchor: BrowseAnchor? = restore

    fun visiblePoster(): BrowseAnchor? {
        val first = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.index == grid.firstVisibleItemIndex }
        val key = first?.key as? String ?: return null
        return BrowseAnchor(key, grid.firstVisibleItemScrollOffset)
    }

    fun anchor(): BrowseAnchor? {
        val items = grid.layoutInfo.visibleItemsInfo
        if (items.isEmpty()) return lastAnchor
        val first = items.firstOrNull {
            val key = it.key as? String
            key != null && (key.startsWith("poster/") || key.startsWith("hub/"))
        } ?: return null
        if (first.index > grid.firstVisibleItemIndex && grid.firstVisibleItemScrollOffset == 0) return null
        return BrowseAnchor(first.key as String, -first.offset.y)
    }
}

/** Only committed tabs enter this history. Posters, errors, jobs and cursors belong to
 * the live repository. A rebuilt screen seeks to a business anchor after data arrives. */
internal class MediaBrowseHistory {
    private val positions = mutableMapOf<String, MediaBrowsePosition>()
    val filterReturn = MediaFilterReturn()

    fun toggleFilters(
        page: MediaBrowsePage, selection: PhoneMediaBrowseSelection, generation: Long?,
        posters: List<MediaPoster>, leadingItems: Int,
    ) {
        val opening = !filterReturn.expanded(page, selection, generation)
        val position = positions[page.key]?.takeIf { it.selection == selection }
        if (opening) {
            filterReturn.capture(page, selection, generation, position?.visiblePoster())
            position?.let {
                it.pending = null
                it.grid.requestScrollToItem(0)
            }
        } else {
            // Request the item in the *collapsed* layout, without the filter header.
            filterReturn.consume(page, selection, generation, posters, leadingItems)?.let { (index, offset) ->
                position?.grid?.requestScrollToItem(index, offset)
            }
        }
    }

    fun resetQueryPosition(page: MediaBrowsePage, selection: PhoneMediaBrowseSelection, keepOpen: Boolean) {
        if (keepOpen) filterReturn.expandWithoutAnchor(page.key, selection) else filterReturn.clear(page)
        positions[page.key]?.let {
            it.pending = null
            it.lastAnchor = null
            it.grid.requestScrollToItem(0)
        }
    }

    fun query(page: MediaBrowsePage, current: PhoneMediaBrowseSelection) =
        positions[page.key]?.selection ?: page.queryFrom(current)

    fun position(page: MediaBrowsePage, selection: PhoneMediaBrowseSelection): MediaBrowsePosition =
        positions[page.key]?.takeIf { it.selection == selection } ?: MediaBrowsePosition(selection)

    fun record(page: MediaBrowsePage, position: MediaBrowsePosition) {
        positions[page.key] = position
    }

    fun restoreAfterInvalidation() {
        filterReturn.clear()
        positions.values.forEach { it.pending = it.pending ?: it.anchor() }
    }

    companion object {
        fun saver(scope: String): Saver<MediaBrowseHistory, List<List<String>>> {
            val querySaver = PhoneMediaBrowseSelection.saver(scope)
            return Saver(
                save = { history ->
                    history.positions.mapNotNull { (key, position) ->
                        val query = with(querySaver) { save(position.selection) } ?: return@mapNotNull null
                        val anchor = position.pending ?: position.anchor()
                        listOf(key, history.filterReturn.canSaveExpanded(key, position.selection).toString(), anchor?.key.orEmpty(),
                            (anchor?.offset ?: 0).toString()) + query
                    }
                },
                restore = { rows ->
                    MediaBrowseHistory().apply {
                        for (row in rows) {
                            if (row.size <= 4) continue
                            val selection = querySaver.restore(row.drop(4)) ?: continue
                            val anchor = row[2].takeIf { it.isNotEmpty() }?.let { BrowseAnchor(it, row[3].toIntOrNull() ?: 0) }
                            positions[row[0]] = MediaBrowsePosition(selection, anchor)
                            if (row[1] == "true") filterReturn.expandWithoutAnchor(row[0], selection)
                        }
                    }
                },
            )
        }
    }
}

@Composable
internal fun rememberMediaBrowseHistory(scope: String): MediaBrowseHistory =
    rememberSaveable(scope, saver = remember(scope) { MediaBrowseHistory.saver(scope) }) { MediaBrowseHistory() }
