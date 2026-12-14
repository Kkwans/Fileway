package io.github.kkwans.nasfilebrowser.data

import io.github.kkwans.nasfilebrowser.app.ResourceRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

internal data class DirectorySizeEntry(
    val bytes: Long,
    val files: Int,
    val skippedLinks: Int,
    val updatedAt: Long,
)

/**
 * Two-tier (in-memory LRU + filesDir JSON) cache for measured directory sizes.
 * Keyed by scope + path + listingFingerprint so directory mutations invalidate automatically.
 */
internal class DirectoryStatsCache(
    filesDir: File,
    private val maxMemoryEntries: Int = 128,
    private val maxDiskEntries: Int = 512,
) {
    private val cacheFile = File(filesDir, "directory_stats_cache.json")
    private val lock = Any()
    private val ioMutex = Mutex()
    private var loadedFromDisk = false

    private val memoryLru = object : LinkedHashMap<String, DirectorySizeEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DirectorySizeEntry>?): Boolean =
            size > maxMemoryEntries
    }

    private val diskEntries = LinkedHashMap<String, DirectorySizeEntry>(128, 0.75f, true)

    fun getMemory(key: String): DirectorySizeEntry? = synchronized(lock) {
        memoryLru[key]
    }

    suspend fun warmUp() {
        ensureLoaded()
    }

    suspend fun getDisk(key: String): DirectorySizeEntry? {
        ensureLoaded()
        return synchronized(lock) {
            val hit = diskEntries[key] ?: return@synchronized null
            memoryLru[key] = hit
            hit
        }
    }

    suspend fun put(key: String, bytes: Long, files: Int, skippedLinks: Int) {
        ensureLoaded()
        val entry = DirectorySizeEntry(
            bytes = bytes,
            files = files,
            skippedLinks = skippedLinks,
            updatedAt = System.currentTimeMillis(),
        )
        val snapshot = synchronized(lock) {
            memoryLru[key] = entry
            diskEntries[key] = entry
            while (diskEntries.size > maxDiskEntries) {
                val eldestKey = diskEntries.entries.firstOrNull()?.key ?: break
                diskEntries.remove(eldestKey)
            }
            diskEntries.entries.map { it.key to it.value }
        }
        persist(snapshot)
    }

    private suspend fun ensureLoaded() {
        if (synchronized(lock) { loadedFromDisk }) return
        ioMutex.withLock {
            if (synchronized(lock) { loadedFromDisk }) return
            val parsed = withContext(Dispatchers.IO) { readDiskEntries() }
            synchronized(lock) {
                if (!loadedFromDisk) {
                    parsed.forEach { (k, v) ->
                        diskEntries[k] = v
                        memoryLru[k] = v
                    }
                    loadedFromDisk = true
                }
            }
        }
    }

    private suspend fun persist(snapshot: List<Pair<String, DirectorySizeEntry>>) {
        ioMutex.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val parent = cacheFile.parentFile
                    if (parent != null && !parent.exists()) parent.mkdirs()
                    val array = JSONArray()
                    snapshot.forEach { (key, entry) ->
                        array.put(
                            JSONObject()
                                .put("key", key)
                                .put("bytes", entry.bytes)
                                .put("files", entry.files)
                                .put("skippedLinks", entry.skippedLinks)
                                .put("updatedAt", entry.updatedAt)
                        )
                    }
                    val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
                    tmp.writeText(array.toString(), Charsets.UTF_8)
                    if (!tmp.renameTo(cacheFile)) {
                        cacheFile.writeText(array.toString(), Charsets.UTF_8)
                        tmp.delete()
                    }
                }
            }
        }
    }

    private fun readDiskEntries(): List<Pair<String, DirectorySizeEntry>> = runCatching {
        if (!cacheFile.isFile) return emptyList()
        val raw = cacheFile.readText(Charsets.UTF_8)
        if (raw.isBlank()) return emptyList()
        val array = JSONArray(raw)
        buildList(array.length()) {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val key = obj.optString("key")
                val bytes = obj.optLong("bytes", -1L)
                if (key.isEmpty() || bytes < 0L) continue
                add(
                    key to DirectorySizeEntry(
                        bytes = bytes,
                        files = obj.optInt("files", 0),
                        skippedLinks = obj.optInt("skippedLinks", 0),
                        updatedAt = obj.optLong("updatedAt", 0L),
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    companion object {
        fun buildKey(scope: String, path: String, items: List<ResourceRef>): String {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(items.size.toString().toByteArray(Charsets.UTF_8))
            items.sortedBy { it.path }.forEach { item ->
                digest.update(0)
                digest.update(item.name.toByteArray(Charsets.UTF_8))
                digest.update(if (item.directory) 1 else 2)
                digest.update(item.size.toString().toByteArray(Charsets.UTF_8))
                digest.update(item.modified.toByteArray(Charsets.UTF_8))
            }
            val fingerprint = digest.digest().joinToString("") { "%02x".format(it) }.take(24)
            return "$scope|$path|$fingerprint"
        }
    }
}
