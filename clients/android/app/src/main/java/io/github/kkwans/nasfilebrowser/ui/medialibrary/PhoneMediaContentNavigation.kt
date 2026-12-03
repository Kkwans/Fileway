package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.runtime.saveable.Saver

/** Content destinations retain their actual origin; root tabs and management own separate scopes. */
internal sealed interface PhoneMediaDestination {
    data class Detail(val libraryId: String, val itemId: String, val seasonId: String? = null) : PhoneMediaDestination
    data class Search(val query: String = "", val submittedQuery: String = "", val mode: MediaSearchMode = MediaSearchMode.WORKS) : PhoneMediaDestination
    data class Person(val libraryId: String, val personId: String, val name: String) : PhoneMediaDestination
    data class Collection(val libraryId: String, val collectionId: String, val name: String) : PhoneMediaDestination
    data object Credits : PhoneMediaDestination
    data object Downloads : PhoneMediaDestination
    data class Match(val libraryId: String, val itemId: String, val refresh: Boolean = false) : PhoneMediaDestination
    data class Editor(val libraryId: String, val itemId: String) : PhoneMediaDestination
}

/** Only small, session-scoped restoration arguments are saved, never API objects or cursors. */
internal data class PhoneMediaContentNavigation(
    val entries: List<PhoneMediaDestination> = emptyList(),
    val accountScope: String = "",
) {
    val current: PhoneMediaDestination? get() = entries.lastOrNull()
    val detail: PhoneMediaDestination.Detail? get() = entries.filterIsInstance<PhoneMediaDestination.Detail>().lastOrNull()
    val search: PhoneMediaDestination.Search? get() = entries.filterIsInstance<PhoneMediaDestination.Search>().lastOrNull()
    val person: PhoneMediaDestination.Person? get() = entries.filterIsInstance<PhoneMediaDestination.Person>().lastOrNull()
    val collection: PhoneMediaDestination.Collection? get() = entries.filterIsInstance<PhoneMediaDestination.Collection>().lastOrNull()

    fun push(destination: PhoneMediaDestination): PhoneMediaContentNavigation = when {
        current == destination -> this
        current is PhoneMediaDestination.Detail && destination is PhoneMediaDestination.Detail &&
            (current as PhoneMediaDestination.Detail).let { it.libraryId == destination.libraryId && it.itemId == destination.itemId } -> this
        else -> copy(entries = entries + destination)
    }

    fun pop(): PhoneMediaContentNavigation = if (entries.isEmpty()) this else copy(entries = entries.dropLast(1))

    fun closeSearch(): PhoneMediaContentNavigation {
        val index = entries.indexOfLast { it is PhoneMediaDestination.Search }
        return if (index < 0) this else copy(entries = entries.take(index))
    }

    fun updateSeason(libraryId: String, itemId: String, seasonId: String): PhoneMediaContentNavigation =
        updateLast<PhoneMediaDestination.Detail> { if (it.libraryId == libraryId && it.itemId == itemId) it.copy(seasonId = seasonId) else it }

    fun updateSearch(transform: (PhoneMediaDestination.Search) -> PhoneMediaDestination.Search): PhoneMediaContentNavigation =
        updateLast(transform)

    private inline fun <reified T : PhoneMediaDestination> updateLast(transform: (T) -> T): PhoneMediaContentNavigation {
        val index = entries.indexOfLast { it is T }
        if (index < 0) return this
        val next = transform(entries[index] as T)
        return if (next == entries[index]) this else copy(entries = entries.toMutableList().also { it[index] = next })
    }

    fun save(): ArrayList<String> = arrayListOf("1", accountScope).also { saved ->
        entries.forEach { destination ->
            saved.addAll(when (destination) {
                is PhoneMediaDestination.Detail -> listOf("detail", destination.libraryId, destination.itemId, destination.seasonId.orEmpty(), "")
                is PhoneMediaDestination.Search -> listOf("search", destination.query, destination.submittedQuery, destination.mode.name, "")
                is PhoneMediaDestination.Person -> listOf("person", destination.libraryId, destination.personId, destination.name, "")
                is PhoneMediaDestination.Collection -> listOf("collection", destination.libraryId, destination.collectionId, destination.name, "")
                PhoneMediaDestination.Credits -> listOf("credits", "", "", "", "")
                PhoneMediaDestination.Downloads -> listOf("downloads", "", "", "", "")
                is PhoneMediaDestination.Match -> listOf("match", destination.libraryId, destination.itemId, if (destination.refresh) "refresh" else "", "")
                is PhoneMediaDestination.Editor -> listOf("editor", destination.libraryId, destination.itemId, "", "")
            })
        }
    }

    companion object {
        fun stateSaver(accountScope: String) = Saver<PhoneMediaContentNavigation, ArrayList<String>>(
            save = { it.save() }, restore = { restore(it, accountScope) },
        )

        fun restore(saved: List<String>, accountScope: String = ""): PhoneMediaContentNavigation? {
            if (saved.firstOrNull() != "1" || saved.getOrNull(1) != accountScope || (saved.size - 2) % 5 != 0) return null
            val entries = saved.drop(2).chunked(5).map { fields ->
                when (fields[0]) {
                    "detail" -> PhoneMediaDestination.Detail(fields[1], fields[2], fields[3].ifEmpty { null })
                    "search" -> PhoneMediaDestination.Search(fields[1], fields[2],
                        MediaSearchMode.entries.firstOrNull { it.name == fields[3] } ?: return null)
                    "person" -> PhoneMediaDestination.Person(fields[1], fields[2], fields[3])
                    "collection" -> PhoneMediaDestination.Collection(fields[1], fields[2], fields[3])
                    "credits" -> PhoneMediaDestination.Credits
                    "downloads" -> PhoneMediaDestination.Downloads
                    "match" -> PhoneMediaDestination.Match(fields[1], fields[2], fields[3] == "refresh")
                    "editor" -> PhoneMediaDestination.Editor(fields[1], fields[2])
                    else -> return null
                }
            }
            return PhoneMediaContentNavigation(entries, accountScope)
        }
    }
}
