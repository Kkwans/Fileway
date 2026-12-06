package io.github.kkwans.nasfilebrowser.ui

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class LocalWorkspaceSnapshot(
    val recentPaths: List<String> = emptyList(),
    val favoritePaths: Set<String> = emptySet(),
    val tags: List<String> = listOf("重要", "影音", "工作"),
    val fileTags: Map<String, Set<String>> = emptyMap(),
)

/** Local-only metadata store so the device file workspace supports Recent, Favorites, and Tags without a server. */
internal object LocalWorkspaceStore {
    private const val PREFS_NAME = "fileway-local-workspace"
    private const val KEY_JSON = "snapshot_v1"
    private const val MAX_RECENT = 60

    private val stateFlow = MutableStateFlow(LocalWorkspaceSnapshot())
    @Volatile private var loaded = false

    fun state(context: Context): StateFlow<LocalWorkspaceSnapshot> {
        ensureLoaded(context)
        return stateFlow.asStateFlow()
    }

    fun recordRecent(context: Context, path: String) {
        update(context) { current ->
            val next = (listOf(path) + current.recentPaths.filterNot { it == path }).take(MAX_RECENT)
            current.copy(recentPaths = next)
        }
    }

    fun clearRecent(context: Context) {
        update(context) { it.copy(recentPaths = emptyList()) }
    }

    fun toggleFavorite(context: Context, path: String) {
        update(context) { current ->
            val next = if (path in current.favoritePaths) current.favoritePaths - path else current.favoritePaths + path
            current.copy(favoritePaths = next)
        }
    }

    fun createTag(context: Context, rawName: String) {
        val name = rawName.trim().take(24)
        if (name.isEmpty()) return
        update(context) { current ->
            if (name in current.tags) current else current.copy(tags = current.tags + name)
        }
    }

    fun toggleFileTag(context: Context, path: String, tag: String) {
        val clean = tag.trim()
        if (clean.isEmpty()) return
        update(context) { current ->
            val existing = current.fileTags[path].orEmpty()
            val updated = if (clean in existing) existing - clean else existing + clean
            val nextMap = current.fileTags.toMutableMap()
            if (updated.isEmpty()) nextMap.remove(path) else nextMap[path] = updated
            val nextTags = if (clean in current.tags) current.tags else current.tags + clean
            current.copy(tags = nextTags, fileTags = nextMap)
        }
    }

    private fun update(context: Context, transform: (LocalWorkspaceSnapshot) -> LocalWorkspaceSnapshot) {
        ensureLoaded(context)
        synchronized(this) {
            val next = transform(stateFlow.value)
            stateFlow.value = next
            persist(context, next)
        }
    }

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_JSON, null)
            if (!raw.isNullOrBlank()) {
                runCatching {
                    val obj = JSONObject(raw)
                    val recent = obj.optJSONArray("recent")?.let { arr ->
                        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                    }.orEmpty()
                    val favs = obj.optJSONArray("favorites")?.let { arr ->
                        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
                    }.orEmpty()
                    val tags = obj.optJSONArray("tags")?.let { arr ->
                        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                    }.orEmpty().ifEmpty { listOf("重要", "影音", "工作") }
                    val fileTagsObj = obj.optJSONObject("fileTags")
                    val fileTags = mutableMapOf<String, Set<String>>()
                    if (fileTagsObj != null) {
                        val keys = fileTagsObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val arr = fileTagsObj.optJSONArray(k) ?: continue
                            val set = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
                            if (set.isNotEmpty()) fileTags[k] = set
                        }
                    }
                    stateFlow.value = LocalWorkspaceSnapshot(recent, favs, tags, fileTags)
                }
            }
            loaded = true
        }
    }

    private fun persist(context: Context, snapshot: LocalWorkspaceSnapshot) {
        val obj = JSONObject().apply {
            put("recent", JSONArray(snapshot.recentPaths))
            put("favorites", JSONArray(snapshot.favoritePaths.toList()))
            put("tags", JSONArray(snapshot.tags))
            val mapObj = JSONObject()
            snapshot.fileTags.forEach { (k, v) -> mapObj.put(k, JSONArray(v.toList())) }
            put("fileTags", mapObj)
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_JSON, obj.toString()).apply()
    }
}
