package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kkwans.nasfilebrowser.data.MediaCatalogCollectionRef
import io.github.kkwans.nasfilebrowser.data.MediaCatalogPersonRef
import io.github.kkwans.nasfilebrowser.data.MediaCatalogRef

internal sealed interface TvMediaPage {
    data object Root : TvMediaPage
    data object Discovery : TvMediaPage
    data object Collections : TvMediaPage
    data object UGreen : TvMediaPage
    data object Downloads : TvMediaPage
    data class Detail(val ref: MediaCatalogRef, val episode: Boolean = false) : TvMediaPage
    // Keep identity only. A parent entry may outlive a permission change on a child page.
    data class Person(val ref: MediaCatalogPersonRef, val origin: TvPersonOrigin? = null) : TvMediaPage
    data class Collection(val ref: MediaCatalogCollectionRef, val name: String) : TvMediaPage
}

/** Entries are scoped to this live repository. Only the tiny scroll snapshots are saveable. */
internal class TvMediaEntry(val id: Long, val page: TvMediaPage) {
    var focus: TvMediaFocusTarget? = null
    var season: String? = null
    var credits by mutableStateOf(false)
    var episodes by mutableStateOf(false)
}

internal class TvMediaNavigation {
    private var sequence = 0L
    private val parents = ArrayDeque<TvMediaEntry>()
    var current by mutableStateOf(TvMediaEntry(sequence, TvMediaPage.Root))
        private set
    // An input token invalidates stale asynchronous restores. No visual
    // element depends on the counter, and every key-down increments it.
    var inputRevision = 0L
        private set

    fun cancelRestore() { inputRevision++ }

    fun push(page: TvMediaPage) {
        cancelRestore()
        parents.addLast(current)
        current = TvMediaEntry(++sequence, page)
    }

    fun pop(): Boolean {
        val previous = parents.removeLastOrNull() ?: return false
        cancelRestore()
        current = previous
        return true
    }
}
