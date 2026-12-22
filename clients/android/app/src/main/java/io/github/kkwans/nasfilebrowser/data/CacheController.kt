package io.github.kkwans.nasfilebrowser.data

import android.content.Context
import android.content.ComponentName
import android.app.job.JobInfo
import android.app.job.JobScheduler
import androidx.compose.runtime.mutableStateOf
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.crossfade
import io.github.kkwans.nasfilebrowser.core.NativeTransport
import io.github.kkwans.nasfilebrowser.player.PlaybackCacheLimits
import io.github.kkwans.nasfilebrowser.player.PlaybackCacheRetention
import io.github.kkwans.nasfilebrowser.player.PlaybackCacheState
import io.github.kkwans.nasfilebrowser.player.PlaybackStreamCache
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Path.Companion.toOkioPath
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.security.MessageDigest

const val CACHE_MB = 1024L * 1024
data class CacheSettings(val thumbnailMB: Long = 1024, val playbackMB: Long = 1024, val cleanupHours: Int = 168,
    val imageMB: Long = 1024, val imageQuality: ImageQuality = ImageQuality.ORIGINAL) {
    fun validate() { require(thumbnailMB in 0..10240 && playbackMB in 0..10240 && imageMB in 0..51200 && cleanupHours in 1..720) }
}
data class CacheState(val settings: CacheSettings = CacheSettings(), val loading: Boolean = true, val busy: Boolean = false,
    val revision: Int = 0, val thumbnails: Long = 0, val playback: Long = 0, val images: Long = 0,
    val protected: Int = 0, val error: String? = null, val playbackPaused: Boolean = false, val playbackClearing: Boolean = false,
    val playbackPrefetchEnabled: Boolean = false)
data class CachedImage(val key: String, val account: String, val name: String, val path: String, val wirePath: String,
    val modified: String, val size: Long, val bytes: Long, val cachedAt: Long = 0,
    val width: Int = 0, val height: Int = 0, val mimeType: String = "")

class CachedImageLease internal constructor(val file: File, private val snapshot: DiskCache.Snapshot) : java.io.Closeable {
    override fun close() { snapshot.close() }
}

private fun readCacheSettings(context: Context): CacheSettings {
    val p = context.getSharedPreferences("cache_settings", Context.MODE_PRIVATE)
    return CacheSettings(p.getLong("thumbnail_mb", 1024), p.getLong("playback_mb", 1024), p.getInt("cleanup_hours", 168),
        p.getLong("image_mb", 1024), runCatching { ImageQuality.valueOf(p.getString("image_quality", "ORIGINAL")!!) }.getOrDefault(ImageQuality.ORIGINAL))
        .also { it.validate() }
}
// One user budget covers version-checked transport chunks, video prefetch and
// complete server subtitles. Retain the transport's per-chunk version contract.
internal fun playbackTransportBudget(total: Long): Long {
    require(total >= 0L)
    return if (total == 0L) 0L else minOf(total, maxOf(CACHE_MB, minOf(32L * CACHE_MB, total / 16L)))
}
internal fun playbackPrefetchBudget(settings: CacheSettings): Long {
    val total = settings.playbackMB * CACHE_MB
    return total - playbackTransportBudget(total) - playbackSubtitleBudget(settings)
}
internal fun playbackSubtitleBudget(settings: CacheSettings): Long {
    val remaining = settings.playbackMB * CACHE_MB - playbackTransportBudget(settings.playbackMB * CACHE_MB)
    return minOf(512L * CACHE_MB, remaining / 4, (remaining - CACHE_MB).coerceAtLeast(0))
}
private fun cacheCommand(context: Context, settings: CacheSettings) = JSONObject().put("op", "cache_configure")
    .put("cacheConfig", JSONObject().put("directory", File(context.filesDir, "media-cache").absolutePath)
        .put("maxBytes", playbackTransportBudget(settings.playbackMB * CACHE_MB)).put("hours", settings.cleanupHours))

// Configuration and its persisted settings must move together across the UI,
// download runtime and scheduled maintenance within this process.
private val cacheConfigurationLock = Mutex()
internal suspend fun configureTransportFromStoredSettings(context: Context) {
    cacheConfigurationLock.withLock {
        // NativeTransport requests outlive a cancelled caller. Do not release
        // the lock until this particular configure request has actually ended.
        withContext(NonCancellable) {
            val settings = withContext(Dispatchers.IO) { readCacheSettings(context) }
            NativeTransport.call(cacheCommand(context, settings))
        }
    }
}
internal fun scheduleCacheCleanup(context: Context, hours: Int) {
    val scheduler = context.getSystemService(JobScheduler::class.java)
    if (scheduler.getPendingJob(73003)?.intervalMillis == hours * 3_600_000L) return
    val job = JobInfo.Builder(73003, ComponentName(context, CacheCleanupService::class.java))
        .setPeriodic(hours * 3_600_000L).setPersisted(true).build()
    check(scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS) { "无法安排缓存自动清理" }
}

/** Process-wide owner for the phone stream SimpleCache so Activity/ViewModel recreation never collides on its folder lock. */
private object PhonePlaybackStreamCacheHolder {
    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var instance: PlaybackStreamCache? = null

    fun get(context: Context): PlaybackStreamCache = instance ?: synchronized(this) {
        instance ?: PlaybackStreamCache(
            context.applicationContext,
            processScope,
            directoryName = "phone-video-streams",
            preferencesName = "phone-video-stream-cache",
            limits = PlaybackCacheLimits(
                defaultBytes = CacheSettings().playbackMB * CACHE_MB,
                minimumBytes = CACHE_MB,
                maximumBytes = 10240L * CACHE_MB,
                fragmentBytes = CACHE_MB,
                retention = PlaybackCacheRetention(rewindMinutes = 30, exitMinutes = CacheSettings().cleanupHours * 60),
                trimForNextWriteOnly = true,
            ),
            persistLimit = false,
            initialPrefetchEnabled = false,
            boundForegroundRanges = true,
        ).also { instance = it }
    }
}

/** Private, persistent LRU disks; authenticated leases remain required to display any resource. */
class CacheController(private val context: Context, private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow(CacheState())
    val state = mutable.asStateFlow()
    private val lock = Mutex()
    internal val serverSubtitles = ServerSubtitleStore(context) { playbackSubtitleBudget(mutable.value.settings) }
    // The persisted playback_mb setting belongs to this controller. The
    // shared stream cache must neither read nor write its old limit preference.
    val playbackStreams: PlaybackStreamCache = PhonePlaybackStreamCacheHolder.get(context)
    private val legacyPlayback = MutableStateFlow(0L to 0)
    // The index is owned by this controller and all access is under lock.
    private var imageIndex: List<CachedImage>? = null
    private var ready = CompletableDeferred<Unit>()
    private var thumbnailDisk: DiskCache? = null
    private var imageDisk: DiskCache? = null
    private val previewAspects = object : LinkedHashMap<String, Float>(128, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?): Boolean = size > 4096
    }
    @Synchronized fun previewAspect(key: String): Float? = previewAspects[key]
    @Synchronized fun rememberPreviewAspect(key: String, ratio: Float): Float = ratio.also { previewAspects[key] = it }

    private fun dynamicMemoryCacheMB(percent: Double, minMB: Int, maxMB: Int): Int {
        val maxHeapMB = (Runtime.getRuntime().maxMemory() / CACHE_MB).toInt().coerceAtLeast(minMB)
        return (maxHeapMB * percent).toInt().coerceIn(minMB, maxMB)
    }
    private fun thumbnailMemoryCacheMB(): Int = dynamicMemoryCacheMB(0.16, 64, 128)
    private fun imageMemoryCacheMB(): Int = dynamicMemoryCacheMB(0.20, 96, 128)

    val thumbnailLoader = mutableStateOf(loader(null, thumbnailMemoryCacheMB()))
    val imageLoader = mutableStateOf(loader(null, imageMemoryCacheMB()))
    private val index = File(context.filesDir, "image-cache-index.json")
    init {
        scope.launch {
            combine(playbackStreams.state, legacyPlayback) { stream, legacy -> stream to legacy }.collect { (stream, legacy) ->
                updatePlaybackUsage(stream, legacy)
            }
        }
        initialize()
    }
    private fun updatePlaybackUsage(stream: PlaybackCacheState, legacy: Pair<Long, Int>) {
        mutable.update { it.copy(playback = stream.usedBytes + legacy.first + serverSubtitles.usedBytes,
            protected = legacy.second + if (stream.clearing) 1 else 0,
            playbackPaused = stream.prefetchPaused, playbackClearing = stream.clearing,
            playbackPrefetchEnabled = stream.prefetchEnabled) }
    }
    fun retry() { if (!mutable.value.loading && !mutable.value.busy) { ready = CompletableDeferred(); mutable.update { it.copy(loading = true, error = null) }; initialize() } }
    private fun initialize() {
        scope.launch {
            try {
                val settings = cacheConfigurationLock.withLock {
                    withContext(NonCancellable) {
                        val stored = withContext(Dispatchers.IO) { readCacheSettings(context) }
                        NativeTransport.call(cacheCommand(context, stored))
                        playbackStreams.applyRuntimeLimit(playbackPrefetchBudget(stored))
                        playbackStreams.setRetentionConfirmed(exitMinutes = stored.cleanupHours * 60)
                        serverSubtitles.trim(playbackSubtitleBudget(stored), stored.cleanupHours)
                        stored
                    }
                }
                withContext(Dispatchers.IO) {
                    runCatching { TemporaryImages.cleanupAbandoned(context) }.onFailure { err ->
                        if (io.github.kkwans.nasfilebrowser.BuildConfig.DEBUG)
                            android.util.Log.w("FilewayCache", "cleanupAbandoned failed: ${err.javaClass.name}")
                    }
                    resize(settings)
                    runCatching { scheduleCacheCleanup(context, settings.cleanupHours) }.onFailure { err ->
                        if (io.github.kkwans.nasfilebrowser.BuildConfig.DEBUG)
                            android.util.Log.w("FilewayCache", "scheduleCacheCleanup failed: ${err.javaClass.name}")
                    }
                }
                mutable.update { it.copy(settings = settings, loading = false, error = null, revision = it.revision + 1) }
                ready.complete(Unit)
                refresh()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (io.github.kkwans.nasfilebrowser.BuildConfig.DEBUG)
                    android.util.Log.e("FilewayCache", "initialize failed: ${e.javaClass.name}: ${e.message}")
                mutable.update { it.copy(loading = false, error = "缓存初始化失败，请重试") }
                ready.completeExceptionally(e)
            }
        }
    }
    suspend fun awaitReady() = ready.await()
    private fun loader(disk: DiskCache?, mb: Int) = ImageLoader.Builder(context.applicationContext)
        .memoryCache { MemoryCache.Builder().maxSizeBytes(mb * CACHE_MB).build() }
        .diskCache(disk)
        .memoryCachePolicy(CachePolicy.ENABLED)
        .diskCachePolicy(CachePolicy.ENABLED)
        .crossfade(200)
        .build()
    private fun disk(name: String, mb: Long): DiskCache? = if (mb == 0L) null else DiskCache.Builder()
        .directory(File(context.filesDir, name).toOkioPath()).maxSizeBytes(mb * CACHE_MB).build()
    private fun resize(settings: CacheSettings) {
        thumbnailLoader.value.shutdown(); imageLoader.value.shutdown()
        thumbnailDisk?.shutdown(); imageDisk?.shutdown()
        if (settings.thumbnailMB == 0L) File(context.filesDir, "thumbnail-cache").deleteRecursively()
        if (settings.imageMB == 0L) File(context.filesDir, "image-cache").deleteRecursively()
        thumbnailDisk = disk("thumbnail-cache", settings.thumbnailMB)
        imageDisk = disk("image-cache", settings.imageMB)
        thumbnailLoader.value = loader(thumbnailDisk, thumbnailMemoryCacheMB()); imageLoader.value = loader(imageDisk, imageMemoryCacheMB())
    }
    fun save(settings: CacheSettings) { scope.launch { edit(settings) } }
    private suspend fun edit(settings: CacheSettings) = lock.withLock {
        if (mutable.value.loading || mutable.value.busy) return@withLock
        val old = mutable.value.settings
        val wasPlaybackPaused = playbackStreams.state.value.prefetchPaused
        mutable.update { it.copy(busy = true, error = null) }
        try {
            settings.validate(); awaitReady()
            var applied = false
            cacheConfigurationLock.withLock { withContext(NonCancellable) {
                try {
                    NativeTransport.call(cacheCommand(context, settings))
                    if (old.playbackMB != settings.playbackMB) playbackStreams.applyRuntimeLimit(playbackPrefetchBudget(settings))
                    if (old.cleanupHours != settings.cleanupHours) playbackStreams.setRetentionConfirmed(exitMinutes = settings.cleanupHours * 60)
                    serverSubtitles.trim(playbackSubtitleBudget(settings), settings.cleanupHours)
                    withContext(Dispatchers.IO) {
                        val ok = context.getSharedPreferences("cache_settings", Context.MODE_PRIVATE).edit()
                            .putLong("thumbnail_mb", settings.thumbnailMB).putLong("playback_mb", settings.playbackMB)
                            .putInt("cleanup_hours", settings.cleanupHours).putLong("image_mb", settings.imageMB)
                            .putString("image_quality", settings.imageQuality.name).commit()
                        check(ok) { "cannot save cache settings" }
                        if (old.thumbnailMB != settings.thumbnailMB || old.imageMB != settings.imageMB) resize(settings)
                        scheduleCacheCleanup(context, settings.cleanupHours)
                    }
                    mutable.update { it.copy(settings = settings, busy = false, revision = it.revision + 1) }
                    applied = true
                } catch (failure: Exception) {
                    var rollbackFailed = false
                    try { NativeTransport.call(cacheCommand(context, old)) } catch (_: Exception) { rollbackFailed = true }
                    if (old.cleanupHours != settings.cleanupHours) {
                        try { playbackStreams.setRetentionConfirmed(exitMinutes = old.cleanupHours * 60) }
                        catch (_: Exception) { rollbackFailed = true }
                    }
                    if (old.playbackMB != settings.playbackMB) {
                        try {
                            playbackStreams.applyRuntimeLimit(playbackPrefetchBudget(old))
                            if (wasPlaybackPaused && playbackPrefetchBudget(settings) == 0L) playbackStreams.clear()
                        } catch (_: Exception) { rollbackFailed = true }
                    }
                    try {
                        withContext(Dispatchers.IO) {
                            check(context.getSharedPreferences("cache_settings", Context.MODE_PRIVATE).edit()
                                .putLong("thumbnail_mb", old.thumbnailMB).putLong("playback_mb", old.playbackMB)
                                .putInt("cleanup_hours", old.cleanupHours).putLong("image_mb", old.imageMB)
                                .putString("image_quality", old.imageQuality.name).commit())
                            if (old.thumbnailMB != settings.thumbnailMB || old.imageMB != settings.imageMB) resize(old)
                            scheduleCacheCleanup(context, old.cleanupHours)
                        }
                    } catch (_: Exception) { rollbackFailed = true }
                    mutable.update { it.copy(busy = false, error = if (rollbackFailed) "缓存设置未能应用，部分回退失败，请重试" else "缓存设置未能应用，请重试") }
                    if (failure is CancellationException) throw failure
                }
            } }
            if (applied) refreshLocked()
        } catch (e: Exception) {
            if (e is CancellationException) { mutable.update { it.copy(busy = false) }; throw e }
            mutable.update { it.copy(busy = false, error = "缓存设置未能应用，请重试") }
        }
    }
    suspend fun refresh() = lock.withLock { if (!mutable.value.loading) refreshLocked() }
    private suspend fun refreshLocked() {
        try {
            val stats = NativeTransport.call(JSONObject().put("op", "cache_cleanup")) as JSONObject
            val legacy = stats.optLong("bytes").coerceAtLeast(0L) to stats.optInt("protected").coerceAtLeast(0)
            legacyPlayback.value = legacy
            mutable.update { it.copy(thumbnails = thumbnailDisk?.size ?: 0, images = imageDisk?.size ?: 0,
                error = if (it.error == "无法读取播放缓存，请重试") null else it.error) }
            updatePlaybackUsage(playbackStreams.state.value, legacy)
        } catch (e: Exception) { if (e is CancellationException) throw e; mutable.update { it.copy(error = "无法读取播放缓存，请重试") } }
    }
    suspend fun clear(kind: String) = lock.withLock {
        awaitReady(); mutable.update { it.copy(busy = true, error = null) }
        try {
            withContext(NonCancellable) {
                withContext(Dispatchers.IO) {
                    when (kind) {
                        "thumbnail" -> { thumbnailLoader.value.memoryCache?.clear(); thumbnailDisk?.clear() }
                        "image" -> { imageLoader.value.memoryCache?.clear(); imageDisk?.clear(); if (index.exists()) check(index.delete()) }
                    }
                }
                if (kind == "playback") {
                    playbackStreams.clear()
                    serverSubtitles.trim(0, mutable.value.settings.cleanupHours)
                    val stats = NativeTransport.call(JSONObject().put("op", "cache_cleanup").put("clear", true)) as JSONObject
                    legacyPlayback.value = stats.optLong("bytes").coerceAtLeast(0L) to stats.optInt("protected").coerceAtLeast(0)
                    updatePlaybackUsage(playbackStreams.state.value, legacyPlayback.value)
                }
                mutable.update { it.copy(busy = false, revision = it.revision + 1) }
                refreshLocked()
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            mutable.update { it.copy(error = "缓存未能清理，请重试") }
            throw e
        } finally { mutable.update { it.copy(busy = false) } }
    }
    fun key(account: String, path: String, identity: String): String = MessageDigest.getInstance("SHA-256")
        .digest("$account\u0000$path\u0000$identity".toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun readIndex(): MutableList<CachedImage> {
        if (!index.exists()) { imageIndex = emptyList(); return mutableListOf() }
        imageIndex?.let { return it.toMutableList() }
        val a = JSONArray(index.readText())
        return (0 until a.length()).map { i -> a.getJSONObject(i).let { CachedImage(it.getString("key"), it.getString("account"), it.getString("name"),
            it.getString("path"), it.getString("wirePath"), it.getString("modified"), it.getLong("size"), it.optLong("bytes"),
            it.optLong("cachedAt"), it.optInt("width"), it.optInt("height"), it.optString("mimeType")) } }.also { imageIndex = it }.toMutableList()
    }
    private fun writeIndex(items: List<CachedImage>) {
        val a = JSONArray(); items.forEach { a.put(JSONObject().put("key", it.key).put("account", it.account).put("name", it.name).put("path", it.path)
            .put("wirePath", it.wirePath).put("modified", it.modified).put("size", it.size).put("bytes", it.bytes)
            .put("cachedAt", it.cachedAt).put("width", it.width).put("height", it.height).put("mimeType", it.mimeType)) }
        val temp = File(index.parentFile, "image-cache-index.tmp"); temp.writeText(a.toString()); check(temp.renameTo(index))
        imageIndex = items.toList()
    }
    suspend fun recordImage(image: CachedImage) = lock.withLock { withContext(Dispatchers.IO) {
        val snapshot = imageDisk?.openSnapshot(image.key) ?: return@withContext
        val recorded = try { imageMetadata(image, snapshot.data.toFile()) } finally { snapshot.close() }
        val items = readIndex().filter { it.key != image.key && exists(it.key) }.toMutableList(); items.add(recorded); writeIndex(items)
    } }
    private fun exists(key: String): Boolean { val snapshot = imageDisk?.openSnapshot(key) ?: return false; snapshot.close(); return true }
    @Suppress("DEPRECATION")
    private fun imageMetadata(image: CachedImage, file: File): CachedImage {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
        var width = bounds.outWidth.coerceAtLeast(0)
        var height = bounds.outHeight.coerceAtLeast(0)
        if (bounds.outMimeType == "image/jpeg") {
            val orientation = runCatching { android.media.ExifInterface(file.absolutePath)
                .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)
            if (orientation in 5..8) { val previous = width; width = height; height = previous }
        }
        return image.copy(bytes = file.length(), cachedAt = image.cachedAt.takeIf { it > 0 } ?: file.lastModified(),
            width = width, height = height, mimeType = bounds.outMimeType.orEmpty())
    }
    suspend fun cachedImages(account: String? = null): List<CachedImage> = lock.withLock { withContext(Dispatchers.IO) {
        val original = readIndex()
        val updated = original.map { image ->
            if (account != null && image.account != account || image.cachedAt > 0 && image.width > 0 && image.height > 0) image
            else imageDisk?.openSnapshot(image.key)?.let { snapshot ->
                try { imageMetadata(image, snapshot.data.toFile()) } finally { snapshot.close() }
            } ?: image
        }
        if (updated != original) writeIndex(updated)
        updated.filter { (account == null || it.account == account) && exists(it.key) }
    } }
    suspend fun cacheImageFile(image: CachedImage, source: File): Boolean = lock.withLock { withContext(Dispatchers.IO) {
        val disk = imageDisk ?: return@withContext false
        if (source.length() > disk.maxSize) return@withContext false
        val editor = disk.openEditor(image.key) ?: return@withContext false
        try {
            source.inputStream().use { input -> editor.data.toFile().outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer); if (count < 0) break
                    output.write(buffer, 0, count)
                }
            } }
            editor.metadata.toFile().writeBytes(byteArrayOf())
            val metadata = imageMetadata(image, editor.data.toFile())
            editor.commit()
            val items = readIndex().filter { it.key != image.key && exists(it.key) }.toMutableList()
            items.add(metadata); writeIndex(items)
            true
        } catch (failure: Exception) { runCatching { editor.abort() }; throw failure }
    } }
    suspend fun openThumbnail(key: String): DiskCache.Snapshot? = withContext(Dispatchers.IO) { thumbnailDisk?.openSnapshot(key) }
    suspend fun hasCachedImage(key: String, account: String): Boolean = lock.withLock { withContext(Dispatchers.IO) {
        readIndex().any { it.key == key && it.account == account } && exists(key)
    } }
    suspend fun openCachedImage(key: String, account: String): CachedImageLease = lock.withLock { withContext(Dispatchers.IO) {
        check(readIndex().any { it.key == key && it.account == account }) { "缓存来源已变化，请刷新" }
        val snapshot = imageDisk?.openSnapshot(key) ?: error("图片缓存已被清理")
        CachedImageLease(snapshot.data.toFile(), snapshot)
    } }
    /** Cancellation while waiting does not enqueue obsolete offscreen work.
     * Acquisition and disposal share the IO context, so cancellation cannot lose a lease. */
    suspend fun withCachedImage(key: String, account: String, use: suspend (CachedImageLease) -> Unit) = withContext(Dispatchers.IO) {
        val lease = lock.withLock {
            check(readIndex().any { it.key == key && it.account == account }) { "缓存来源已变化，请刷新" }
            val snapshot = imageDisk?.openSnapshot(key) ?: error("图片缓存已被清理")
            CachedImageLease(snapshot.data.toFile(), snapshot)
        }
        try { use(lease) } finally { lease.close() }
    }
    /** Local gallery may select records from multiple original accounts. */
    suspend fun removeImages(images: List<CachedImage>) = lock.withLock { withContext(Dispatchers.IO) {
        val items = readIndex()
        check(images.isNotEmpty() && images.all { selected -> items.any { it.key == selected.key && it.account == selected.account } }) { "缓存列表已变化，请刷新" }
        removeImagesLocked(images.map { it.key }.toSet(), items)
    } }
    suspend fun removeImage(key: String, account: String) = removeImages(setOf(key), account)
    suspend fun removeImages(keys: Set<String>, account: String) = lock.withLock { withContext(Dispatchers.IO) {
        val items = readIndex()
        check(keys.isNotEmpty() && keys.all { key -> items.any { it.key == key && it.account == account } }) { "缓存列表已变化，请刷新" }
        removeImagesLocked(keys, items)
    } }
    private fun removeImagesLocked(keys: Set<String>, items: List<CachedImage>) {
        keys.forEach { key ->
            imageDisk?.remove(key)
            imageLoader.value.memoryCache?.let { memory ->
                memory.remove(MemoryCache.Key(key))
                memory.remove(MemoryCache.Key("cache-gallery/preview/$key"))
                memory.remove(MemoryCache.Key("cache-gallery/original/$key"))
            }
        }
        writeIndex(items.filter { it.key !in keys })
        mutable.value = mutable.value.copy(images = imageDisk?.size ?: 0)
    }
    suspend fun saveCachedImageToAlbum(image: CachedImage) = withContext(Dispatchers.IO) {
        var owned: CachedImageLease? = null
        var target: android.net.Uri? = null
        try {
            withContext(NonCancellable) { owned = openCachedImage(image.key, image.account) }
            currentCoroutineContext().ensureActive()
            val mime = image.mimeType.takeIf { it.startsWith("image/") } ?: "image/jpeg"
            val extension = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "jpg"
            val base = image.name.substringBeforeLast('.', image.name).replace(Regex("[\\\\/\\u0000]"), "_").ifBlank { "Fileway" }
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "$base.$extension")
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, mime)
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Fileway")
                put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            target = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("无法创建相册图片")
            owned!!.file.inputStream().use { input -> resolver.openOutputStream(target!!)?.use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer); if (count < 0) break
                    output.write(buffer, 0, count)
                }
            } ?: error("无法写入相册") }
            currentCoroutineContext().ensureActive()
            check(resolver.update(target!!, android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
            }, null, null) > 0) { "无法完成相册保存" }
        } catch (failure: Exception) {
            target?.let { uri -> withContext(NonCancellable) { runCatching { context.contentResolver.delete(uri, null, null) } } }
            throw failure
        } finally { owned?.close() }
    }
    suspend fun resumePlaybackPrefetch() = lock.withLock {
        awaitReady()
        check(playbackPrefetchBudget(mutable.value.settings) > 0L) { "当前缓存额度不足以开启预读" }
        playbackStreams.resumePrefetch()
        updatePlaybackUsage(playbackStreams.state.value, legacyPlayback.value)
    }
    fun close() { playbackStreams.detachPlayback(); thumbnailLoader.value.shutdown(); imageLoader.value.shutdown(); thumbnailDisk?.shutdown(); imageDisk?.shutdown() }
}
