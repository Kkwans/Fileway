package io.github.kkwans.nasfilebrowser.data

import io.github.kkwans.nasfilebrowser.app.ResourceRef

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Private local preferences and verified complete SUP files; never stores a lease URL. */
internal class ServerSubtitleStore(context: Context, private val maximumBytes: () -> Long) {
    private val choices = context.getSharedPreferences("server_subtitle_choices", Context.MODE_PRIVATE)
    private val directory = File(context.filesDir, "server-subtitle-cache")
    private val lock = Any()
    private val choiceWrites = Mutex()
    private val pinned = mutableMapOf<File, Int>()
    private val pendingDelete = mutableSetOf<File>()
    @Volatile var usedBytes = 0L
        private set
    data class Saved(val file: ResourceRef)
    class Lease(val file: File, private val release: () -> Unit) : AutoCloseable { override fun close() = release() }
    fun key(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    suspend fun selected(scope: String): Saved? = withContext(Dispatchers.IO) {
        choices.getString(key(scope), null)?.let { raw -> runCatching {
            val row = JSONObject(raw)
            Saved(ResourceRef(row.getString("path"), row.getString("wire"), row.getString("name"), false,
                row.getString("type"), row.getLong("size"), row.getString("modified")))
        }.getOrNull() }
    }
    suspend fun remember(scope: String, file: ResourceRef?) = choiceWrites.withLock { withContext(Dispatchers.IO) {
        val edit = choices.edit()
        if (file == null) edit.remove(key(scope)) else {
            val row = JSONObject().put("path", file.path).put("wire", file.wirePath).put("name", file.name)
                .put("type", file.type).put("size", file.size).put("modified", file.modified).put("at", System.currentTimeMillis())
            edit.putString(key(scope), row.toString())
            choices.all.entries.filter { it.key != key(scope) }.sortedBy { (_, value) ->
                runCatching { JSONObject(value as String).optLong("at") }.getOrDefault(0L)
            }.take((choices.all.size - 127).coerceAtLeast(0)).forEach { edit.remove(it.key) }
        }
        check(edit.commit()) { "字幕选择未能保存在本机" }
    } }
    suspend fun cached(identity: String, size: Long, hours: Int): Lease? = withContext(Dispatchers.IO) { synchronized(lock) {
        if (maximumBytes() <= 0 || !directory.isDirectory) return@synchronized null
        sweep(hours)
        val file = File(directory, key(identity) + ".sup")
        if (file in pendingDelete || !file.isFile || file.length() != size) return@synchronized null
        pinned[file] = (pinned[file] ?: 0) + 1
        file.setLastModified(System.currentTimeMillis())
        Lease(file) { synchronized(lock) {
            pinned[file]?.let { if (it <= 1) pinned.remove(file) else pinned[file] = it - 1 }
            if (file !in pinned && pendingDelete.remove(file)) { file.delete(); recount() }
        } }
    } }
    suspend fun retain(identity: String, source: File, size: Long, hours: Int) = withContext(Dispatchers.IO) { synchronized(lock) {
        val budget = maximumBytes()
        if (size !in 1..budget || source.length() != size) return@synchronized
        if (!directory.isDirectory && !directory.mkdirs()) return@synchronized
        sweep(hours)
        if (directory.usableSpace < size + 16L * 1024 * 1024) return@synchronized
        val destination = File(directory, key(identity) + ".sup")
        val available = directory.listFiles().orEmpty().filter { it.extension == "sup" }.sumOf { it.length() }
        var used = available
        directory.listFiles().orEmpty().filter { it.extension == "sup" && it != destination && it !in pinned }
            .sortedBy { it.lastModified() }.forEach { if (used + size > budget) { val n = it.length(); if (it.delete()) used -= n } }
        if (used + size > budget || destination in pinned) return@synchronized
        val pending = File.createTempFile("pending-", ".tmp", directory)
        try { source.copyTo(pending, overwrite = true); check(pending.length() == size); check(pending.renameTo(destination)) }
        finally { pending.delete(); recount() }
    } }
    suspend fun trim(maximum: Long, hours: Int) = withContext(Dispatchers.IO) { synchronized(lock) {
        sweep(hours)
        if (maximum == 0L) pendingDelete.addAll(pinned.keys)
        var used = directory.listFiles().orEmpty().filter { it.extension == "sup" }.sumOf { it.length() }
        directory.listFiles().orEmpty().filter { it.extension == "sup" && it !in pinned }.sortedBy { it.lastModified() }
            .forEach { if (used > maximum) { val bytes = it.length(); if (it.delete()) used -= bytes } }
        recount()
    } }
    private fun recount() { usedBytes = directory.listFiles().orEmpty().filter { it.extension == "sup" }.sumOf { it.length() } }
    private fun sweep(hours: Int) {
        val expiry = System.currentTimeMillis() - hours * 3_600_000L
        directory.listFiles().orEmpty().filter { it.extension == "sup" && it !in pinned && it.lastModified() < expiry }.forEach { it.delete() }
        recount()
    }
}
