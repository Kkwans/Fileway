package io.github.kkwans.fileway.tv

import android.content.SharedPreferences
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

internal data class TvPhotoSourceEntry(
    val path: String,
    val wirePath: String,
    val name: String,
) {
    val key: String get() = wirePath.ifBlank { path }
}

internal data class TvCachedPhotoAlbum(
    val directory: ResourceRef,
    val cover: ResourceRef,
    val photoCount: Int,
    val latestModified: String,
    val pinned: Boolean = false,
)

internal data class TvPhotoSourcesState(
    val owner: String = "",
    val markedAlbums: List<TvPhotoSourceEntry> = emptyList(),
    val customRoots: List<TvPhotoSourceEntry> = emptyList(),
    val cachedAlbums: List<TvCachedPhotoAlbum> = emptyList(),
    val hasScanned: Boolean = false,
)

internal object TvPhotoSourcesCodec {
    fun encodeEntries(entries: List<TvPhotoSourceEntry>): String {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("path", entry.path)
                    .put("wirePath", entry.wirePath)
                    .put("name", entry.name),
            )
        }
        return array.toString()
    }

    fun decodeEntries(raw: String?): List<TvPhotoSourceEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val path = obj.optString("path").takeIf { it.startsWith('/') } ?: continue
                    val wirePath = obj.optString("wirePath").ifBlank { path }
                    val name = obj.optString("name").ifBlank { path.substringAfterLast('/').ifBlank { path } }
                    add(TvPhotoSourceEntry(path = path, wirePath = wirePath, name = name))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun encodeCachedAlbums(albums: List<TvCachedPhotoAlbum>): String {
        val array = JSONArray()
        for (album in albums.take(120)) {
            array.put(
                JSONObject()
                    .put("dir", encodeRef(album.directory))
                    .put("cover", encodeRef(album.cover))
                    .put("photoCount", album.photoCount)
                    .put("latestModified", album.latestModified)
                    .put("pinned", album.pinned),
            )
        }
        return array.toString()
    }

    fun decodeCachedAlbums(raw: String?): List<TvCachedPhotoAlbum> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val dir = obj.optJSONObject("dir")?.let(::decodeRef) ?: continue
                    val cover = obj.optJSONObject("cover")?.let(::decodeRef) ?: continue
                    add(
                        TvCachedPhotoAlbum(
                            directory = dir,
                            cover = cover,
                            photoCount = obj.optInt("photoCount", 0).coerceAtLeast(0),
                            latestModified = obj.optString("latestModified"),
                            pinned = obj.optBoolean("pinned", false),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeRef(ref: ResourceRef): JSONObject =
        JSONObject()
            .put("path", ref.path)
            .put("wirePath", ref.wirePath)
            .put("name", ref.name)
            .put("directory", ref.directory)
            .put("type", ref.type)
            .put("size", ref.size)
            .put("modified", ref.modified)

    private fun decodeRef(obj: JSONObject): ResourceRef? {
        val path = obj.optString("path").takeIf { it.startsWith('/') } ?: return null
        val wirePath = obj.optString("wirePath").ifBlank { path }
        val name = obj.optString("name").ifBlank { path.substringAfterLast('/').ifBlank { path } }
        return ResourceRef(
            path = path,
            wirePath = wirePath,
            name = name,
            directory = obj.optBoolean("directory", false),
            type = obj.optString("type"),
            size = obj.optLong("size", 0L),
            modified = obj.optString("modified"),
        )
    }
}

internal class TvPhotoSourcesStore(private val prefs: SharedPreferences) {
    private fun keyPrefix(owner: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(owner.toByteArray(Charsets.UTF_8))
        return "ps_" + digest.take(8).joinToString("") { "%02x".format(it) }
    }

    fun load(owner: String): TvPhotoSourcesState {
        if (owner.isBlank()) return TvPhotoSourcesState()
        val p = keyPrefix(owner)
        val marked = TvPhotoSourcesCodec.decodeEntries(prefs.getString("${p}_marked", null))
        val roots = TvPhotoSourcesCodec.decodeEntries(prefs.getString("${p}_roots", null))
        val cached = TvPhotoSourcesCodec.decodeCachedAlbums(prefs.getString("${p}_cache", null))
        val scanned = prefs.getBoolean("${p}_scanned", false)
        return TvPhotoSourcesState(
            owner = owner,
            markedAlbums = marked,
            customRoots = roots,
            cachedAlbums = cached,
            hasScanned = scanned,
        )
    }

    fun saveConfig(
        owner: String,
        markedAlbums: List<TvPhotoSourceEntry>,
        customRoots: List<TvPhotoSourceEntry>,
        invalidateScan: Boolean,
    ) {
        if (owner.isBlank()) return
        val p = keyPrefix(owner)
        prefs.edit()
            .putString("${p}_marked", TvPhotoSourcesCodec.encodeEntries(markedAlbums))
            .putString("${p}_roots", TvPhotoSourcesCodec.encodeEntries(customRoots))
            .apply {
                if (invalidateScan) putBoolean("${p}_scanned", false)
            }
            .apply()
    }

    fun saveCachedAlbums(owner: String, albums: List<TvCachedPhotoAlbum>) {
        if (owner.isBlank()) return
        val p = keyPrefix(owner)
        prefs.edit()
            .putString("${p}_cache", TvPhotoSourcesCodec.encodeCachedAlbums(albums))
            .putBoolean("${p}_scanned", true)
            .apply()
    }

    fun invalidateScan(owner: String) {
        if (owner.isBlank()) return
        val p = keyPrefix(owner)
        prefs.edit().putBoolean("${p}_scanned", false).apply()
    }
}
