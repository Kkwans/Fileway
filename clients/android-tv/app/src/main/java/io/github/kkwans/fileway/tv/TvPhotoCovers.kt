package io.github.kkwans.fileway.tv

import io.github.kkwans.nasfilebrowser.app.MediaKind
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.app.mediaKind
import io.github.kkwans.nasfilebrowser.data.RecentAccessEntry
import io.github.kkwans.nasfilebrowser.data.recentAccessWireIdentity
import org.json.JSONArray

internal data class TvPhotoAlbum(val directory: ResourceRef, val cover: ResourceRef)

private fun wireIdentity(wire: String) = runCatching { recentAccessWireIdentity(wire) }.getOrNull()

/** Hints live only for this login. Never enumerate a folder to discover its cover. */
internal class TvPhotoCovers {
    private val opened = linkedMapOf<String, ResourceRef>()

    fun clear() = opened.clear()

    fun record(directory: String, cover: ResourceRef?) {
        if (directory == "/") return
        opened.remove(directory)
        if (cover == null) return
        opened[directory] = cover
        if (opened.size > 48) opened.remove(opened.keys.first())
    }

    fun candidates(
        parent: String, folders: List<ResourceRef>, recent: List<RecentAccessEntry>, hideHashFolders: Boolean,
    ): List<TvPhotoAlbum> {
        if (folders.isEmpty()) return emptyList()
        val prefix = (wireIdentity(parent) ?: return emptyList()).trimEnd('/') + "/"
        val byDirectory = mutableMapOf<String, ResourceRef>()
        val images = recent.asSequence().filter { it.openable && !it.isDir }.map { it.resource() } +
            opened.values.toList().asReversed().asSequence()
        for (image in images) {
            if (image.mediaKind() != MediaKind.IMAGE) continue
            val wire = wireIdentity(image.wirePath)?.takeIf { it.startsWith(prefix) } ?: continue
            val relative = wire.removePrefix(prefix)
            if ('/' !in relative) continue
            val ancestors = relative.substringBeforeLast('/')
            if (hideHashFolders && ancestors.split('/').any { it.startsWith("%23") }) continue
            byDirectory.putIfAbsent(prefix + relative.substringBefore('/'), image)
        }
        if (byDirectory.isEmpty()) return emptyList()
        return folders.asSequence().filter { it.directory && it.visibleInTvBrowser(hideHashFolders) }.mapNotNull { folder ->
            val cover = byDirectory[wireIdentity(folder.wirePath) ?: return@mapNotNull null] ?: return@mapNotNull null
            TvPhotoAlbum(folder, cover)
        }.take(24).toList()
    }
}

/** Require a fresh, authorized metadata row for the exact opaque file before
 * exposing even a cached thumbnail. A denied or missing image is never a cover. */
internal fun verifiedTvPhotoAlbums(hints: List<TvPhotoAlbum>, rows: JSONArray): List<TvPhotoAlbum> {
    if (rows.length() != hints.size) return emptyList()
    return hints.mapIndexedNotNull { index, hint ->
        val row = rows.optJSONObject(index) ?: return@mapIndexedNotNull null
        val image = row.optJSONObject("item") ?: return@mapIndexedNotNull null
        val expected = wireIdentity(hint.cover.wirePath) ?: return@mapIndexedNotNull null
        if (row.optInt("status") != 200 || image.optBoolean("isDir", true) ||
            wireIdentity(row.optString("wirePath")) != expected || wireIdentity(image.optString("wirePath")) != expected
        ) return@mapIndexedNotNull null
        val fresh = hint.cover.copy(name = image.optString("name"), type = image.optString("type"),
            size = image.optLong("size"), modified = image.optString("modified"))
        if (fresh.mediaKind() == MediaKind.IMAGE) hint.copy(cover = fresh) else null
    }
}
