package io.github.kkwans.fileway.tv

import android.content.Context
import androidx.media3.datasource.DataSource
import io.github.kkwans.nasfilebrowser.player.PlaybackStreamCache
import io.github.kkwans.nasfilebrowser.player.PlaybackCacheLimits
import io.github.kkwans.nasfilebrowser.player.PlaybackCacheRetention
import io.github.kkwans.nasfilebrowser.player.PlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import java.io.File

internal typealias TvCachedRange=io.github.kkwans.nasfilebrowser.player.CachedPlaybackRange
internal typealias TvCacheState=io.github.kkwans.nasfilebrowser.player.PlaybackCacheState

internal val TvCacheState.feedback: String?
    get() = error ?: "正在清理视频缓存…".takeIf { releasing || clearing }

/** Retains the TV settings/directory; shared media owns the bounded writer,
 * source generations and reader-aware cleanup. */
internal class TvVideoCache(context: Context, private val scope: CoroutineScope, private val restore: (Boolean) -> Unit) {
    private val delegate = shared(context)
    private val owner = TvCacheOwnership.Owner()
    private var hasEntered = false
    init {
        val app = context.applicationContext
        processScope.launch {
            if (File(app.cacheDir, DIRECTORY).isDirectory) delegate.inspectNow()
        }
    }
    val state=delegate.state
    fun request() = owners.visit(owner)
    fun observe(snapshot: PlayerState, sourceDurationMs: Long) {
        if (owners.active(owner)) delegate.observePlayback(snapshot, sourceDurationMs)
    }
    suspend fun prepare(owner:String,identity:String,resource:String,url:String,fileBytes:Long,job:String?,offset:Long,duration:Long,
        ready:()->Boolean,playbackPosition:()->Long):DataSource.Factory {
        val visit = currentCoroutineContext()[TvCacheOwnership.Visit] ?: request()
        if (visit.owner !== this.owner || !scope.isActive) throw CancellationException("TV playback owner retired")
        val ticket = owners.claim(visit, delegate::detachPlayback) ?: throw CancellationException("TV playback request retired")
        delegate.foreground()
        val source = delegate.prepare(owner,identity,resource,url,fileBytes,job,offset,duration,ready,playbackPosition,
            ownsPlayback = { owners.valid(ticket) })
        if (!owners.valid(ticket) || !owners.valid(visit)) throw CancellationException("TV playback request retired")
        return source
    }
    fun seek(positionMs:Long, bufferedBeforeSeek: LongRange? = null) {
        if (owners.active(owner)) delegate.seek(positionMs, bufferedBeforeSeek)
    }
    fun inspect()=delegate.inspect()
    private fun requireVisible() {
        if (!owners.current(owner) || !scope.isActive) throw CancellationException("TV cache screen retired")
    }
    suspend fun setLimitConfirmed(mib:Long) {
        requireVisible()
        delegate.setLimitConfirmed(mib.also { require(it in MIN_MIB..MAX_MIB) } * MIB)
    }
    suspend fun setRetentionConfirmed(rewindMinutes: Int? = null, exitMinutes: Int? = null,
                                      rewindForever: Boolean? = null, exitForever: Boolean? = null) {
        requireVisible()
        delegate.setRetentionConfirmed(rewindMinutes, exitMinutes, rewindForever, exitForever)
    }
    suspend fun clear() { if (owners.current(owner)) delegate.clear() }
    suspend fun resumePrefetch() { if (owners.current(owner)) delegate.resumePrefetch() }
    fun background() { if (owners.holdsReader(owner)) delegate.background() }
    fun foreground() {
        if (!scope.isActive) return
        val returning = hasEntered && !owners.current(owner)
        val displaced = owners.enter(owner)
        hasEntered = true
        if (owners.active(owner)) delegate.foreground()
        if (returning) restore(displaced)
    }
    suspend fun stop() {
        val visit = currentCoroutineContext()[TvCacheOwnership.Visit]
        if (visit != null && !owners.valid(visit)) return
        if (owners.stop(owner)) delegate.stop()
    }
    fun release() = owners.release(owner, delegate::detachPlayback)

    companion object {
        private const val DIRECTORY = "video-streams"
        private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var instance: PlaybackStreamCache? = null
        private val owners = TvCacheOwnership()

        @Synchronized internal fun shared(context: Context): PlaybackStreamCache {
            val app = context.applicationContext
            return instance ?: PlaybackStreamCache(app, processScope, directoryName = DIRECTORY,
                preferencesName = "tv-video-cache", boundForegroundRanges = true,
                limits = PlaybackCacheLimits(minimumBytes = MIN_MIB * MIB, maximumBytes = MAX_MIB * MIB,
                    retention = PlaybackCacheRetention(rewindMinutes = 2, exitMinutes = 30), trimForNextWriteOnly = true),
                onExpiryDeadline = { deadline -> TvCacheExpiry.schedule(app, deadline) },
            ).also { instance = it }
        }

        const val MIB = 1_048_576L
        const val MIN_MIB = 500L
        const val MAX_MIB = 20_480L
    }
}
