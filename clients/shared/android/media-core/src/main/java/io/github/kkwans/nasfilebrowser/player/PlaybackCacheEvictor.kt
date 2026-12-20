package io.github.kkwans.nasfilebrowser.player

import androidx.media3.common.C
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import java.io.IOException
import java.util.TreeSet

data class CachedPlaybackRange(val startMs:Long,val endMs:Long)

/** A full unread window is a pause, not a reason to discard it and download it again. */
class PlaybackCacheFull:IOException("Playback cache window is full")

/** One worker reserves space for prefetch or captured foreground bytes.
 * Every mutation and Media3 callback uses Cache's monitor,
 * so span accounting, reservations and reader pins have one lock order. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackCacheEvictor(private var limit:Long, private val trimForNextWriteOnly: Boolean = false):CacheEvictor {
    private data class NativeWindow(val key:String,val evictBefore:Long,val start:Long,val end:Long)
    private data class Pin(val key:String,val start:Long,val end:Long)
    private data class Write(val key:String,val start:Long,val end:Long,var remaining:Long,
                             var victim: CacheSpan?, val stillCurrent: () -> Boolean)
    private val spans=TreeSet<CacheSpan>(compareBy<CacheSpan>{it.key}.thenBy{it.position})
    private val readers=mutableMapOf<Any,Pin>()
    private val openFiles = mutableMapOf<Any, String>()
    private val pendingClear = mutableSetOf<CacheSpan>()
    private var bytes=0L
    private var prefix:String?=null
    private val exited = linkedSetOf<String>()
    private var native:NativeWindow?=null
    private var playedBytes = emptyList<LongRange>()
    private var playedTimes = emptyList<CachedPlaybackRange>()
    private var segments:Map<String,CachedPlaybackRange> = emptyMap()
    private var permanent:Set<String> = emptySet()
    private var evictBeforeMs=0L
    private var hlsStartMs=0L
    private var write:Write?=null
    // The filesystem allowance is a per-pass write budget, never an eviction threshold.
    private var writable = Long.MAX_VALUE
    private var pendingShrink = false

    internal fun updateWriteBudget(cache: Cache, free: Long, reserve: Long): Boolean = synchronized(cache) {
        check(write == null)
        writable = if (trimForNextWriteOnly) (free - reserve).coerceAtLeast(0) else Long.MAX_VALUE
        writable > 0
    }

    internal fun storageBlocked(cache: Cache): Boolean = synchronized(cache) { writable == 0L }

    init {require(limit>0)}
    override fun requiresCacheSpanTouches()=false
    override fun onCacheInitialized(){}
    override fun onSpanTouched(cache:Cache,old:CacheSpan,new:CacheSpan){onSpanRemoved(cache,old);onSpanAdded(cache,new)}
    override fun onSpanRemoved(cache:Cache,span:CacheSpan){if(spans.remove(span))bytes-=span.length;pendingClear.remove(span)}
    override fun onSpanAdded(cache:Cache,span:CacheSpan){
        if(spans.add(span)) {
            bytes+=span.length
            write?.takeIf{it.key==span.key&&span.position>=it.start&&span.position<it.end}?.let{it.remaining=(it.remaining-span.length).coerceAtLeast(0)}
        }
        evict(cache,0,null)
    }
    override fun onStartFile(cache:Cache,key:String,position:Long,length:Long){
        val active=write?:throw PlaybackCacheFull()
        // CacheWriter may retry a failed bounded open with an unbounded request.
        // Never let that fallback bypass the reserved chunk or the disk budget.
        if(!active.stillCurrent()||length==C.LENGTH_UNSET.toLong()||length<=0||key!=active.key||position<active.start||
            position>active.end||length>active.end-position||length>active.remaining)
            throw PlaybackCacheFull()
        // CacheWriter may never open a file (cancelled, cache hit, HTTP
        // failure). Only pay for this reservation when the file is needed.
        active.victim?.let { victim ->
            if (active.remaining > limit - bytes) {
                val eligible = if (belongs(victim)) played(victim) && exitedCandidate() == null
                    else exitedCandidate() === victim
                if (!eligible || pinned(victim) ||
                    spans.ceiling(victim) !== victim || active.remaining > limit - bytes + victim.length)
                    throw PlaybackCacheFull()
                cache.removeSpan(victim)
            }
            active.victim = null
        }
        if (active.remaining > limit - bytes) throw PlaybackCacheFull()
    }

    /** Only lifecycle-confirmed drained sessions, even when expiry is disabled. */
    internal fun retainedPrefixes(cache: Cache, retiredAt: Map<String, Long>) = synchronized(cache) {
        exited.clear()
        retiredAt.entries.sortedWith(compareBy<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .forEach { (key, time) -> if (time > 0 && key.length > 1 && key.endsWith(':')) exited.add(key) }
        if (pendingShrink) finishShrink(cache)
    }

    /** Only after startup has indexed all spans and reconciled exit records. */
    internal fun resumePendingShrink(cache: Cache) = synchronized(cache) {
        if (trimForNextWriteOnly && bytes > limit) {
            pendingShrink = true
            finishShrink(cache)
        }
    }

    internal fun deactivate(cache: Cache, keyPrefix: String) = synchronized(cache) {
        if (trimForNextWriteOnly && prefix == keyPrefix) {
            check(write == null)
            prefix = null
            if (pendingShrink) finishShrink(cache)
        }
    }

    internal fun protectPrefix(cache: Cache, prefix: String) {
        synchronized(cache) { exited.remove(prefix) }
    }

    fun activate(cache:Cache,keyPrefix:String)=synchronized(cache){
        check(write==null){"Previous cache writer has not drained"}
        require(keyPrefix.isNotEmpty())
        protectPrefix(cache, keyPrefix)
        invalidatePlayed(cache)
        prefix=keyPrefix;native=null;segments=emptyMap();permanent=emptySet();evictBeforeMs=0
        evict(cache,0,null)
    }
    fun invalidatePlayed(cache: Cache) = synchronized(cache) {
        playedBytes = emptyList()
        playedTimes = emptyList()
    }

    fun nativeWindow(cache:Cache,key:String,evictBefore:Long,start:Long,end:Long,
                     played: List<LongRange> = emptyList())=synchronized(cache){
        require(start>=0&&end>=start&&evictBefore in 0..start)
        playedBytes = played.toList()
        native=NativeWindow(key,evictBefore,start,end);segments=emptyMap();permanent=emptySet()
        if (pendingShrink) finishShrink(cache)
    }
    fun hlsWindow(cache:Cache,evictBeforeMs:Long,positionMs:Long,parts:Map<String,CachedPlaybackRange>,permanentKeys:Set<String>,
                  played: List<CachedPlaybackRange> = emptyList())=synchronized(cache){
        playedTimes = played.toList()
        native=null;this.evictBeforeMs=evictBeforeMs.coerceAtLeast(0);hlsStartMs=positionMs;segments=parts.toMap();permanent=permanentKeys.toSet()
        if (pendingShrink) finishShrink(cache)
    }
    fun pin(cache:Cache,token:Any,key:String,position:Long,length:Long)=synchronized(cache){
        require(position>=0&&length>0)
        readers[token]=Pin(key,position,add(position,length))
    }
    fun unpin(cache: Cache, token: Any) = synchronized(cache) {
        if (readers.remove(token) != null) trimAfterUnpin(cache)
    }

    fun pinFile(cache: Cache, token: Any, path: String) = synchronized(cache) {
        openFiles[token] = path
    }

    fun unpinFile(cache: Cache, token: Any) = synchronized(cache) {
        if (openFiles.remove(token) != null) trimAfterUnpin(cache)
    }

    private fun trimAfterUnpin(cache: Cache) {
        finishClear(cache)
        evict(cache,0,null)
    }

    fun clearUnpinned(cache: Cache) = synchronized(cache) {
        check(write == null)
        pendingClear.addAll(spans)
        finishClear(cache)
    }

    fun expirePrefixes(cache: Cache, prefixes: Set<String>) = synchronized(cache) {
        if (prefixes.isEmpty()) return@synchronized
        pendingClear.addAll(spans.filter { it.key.substringBefore(':') + ":" in prefixes })
        finishClear(cache)
        cache.keys.filter { it.substringBefore(':') + ":" in prefixes && cache.getCachedSpans(it).isEmpty() }
            .forEach(cache::removeResource)
    }

    fun isClearing(cache: Cache) = synchronized(cache) { pendingClear.isNotEmpty() }

    private fun finishClear(cache: Cache) {
        pendingClear.filterNot(::pinned).forEach(cache::removeSpan)
    }

    /** A length probe has no payload to commit. Never discard history for it. */
    fun canProbe(cache: Cache, key: String): Boolean = synchronized(cache) {
        writable > 0 && write == null && prefix?.let { key.startsWith(it) } == true &&
            (bytes < limit || if (trimForNextWriteOnly) bytes == limit && forwardPart(key) &&
                (exitedCandidate() != null || rollingCandidate() != null)
                else spans.any { !pinned(it) && (!belongs(it) || behindPlayhead(it) || abandoned(it, key)) })
    }

    /** Zero performs no network request. stillCurrent runs under Cache's
     * monitor and may only inspect atomic or volatile session state. */
    fun beginWrite(cache:Cache,key:String,position:Long,requested:Long,
                   allowEviction: Boolean = true, stillCurrent: () -> Boolean = { true }):Long=synchronized(cache){
        check(write==null){"Only one cache writer is supported"}
        require(position>=0&&requested>0)
        if(prefix?.let{key.startsWith(it)}!=true || !stillCurrent())return@synchronized 0L
        val window=native
        if(window?.key==key&&position>=window.end)return@synchronized 0L
        val count=minOf(requested,limit,Long.MAX_VALUE-position,writable)
        if (count == 0L) return@synchronized 0L
        // Use existing slack first. A full cache can reserve at most one
        // eligible fragment. The victim stays intact until onStartFile.
        var victim: CacheSpan? = null
        if (!trimForNextWriteOnly && allowEviction) evict(cache,count,key)
        if (trimForNextWriteOnly && bytes == limit) {
            // A captured foreground hole may be behind the current cursor.
            // It must never displace this movie's history.
            val needed = if (window != null) window.key == key && (!allowEviction || position >= window.start)
                else allowEviction && forwardPart(key)
            if (needed) victim = exitedCandidate() ?: if (allowEviction) rollingCandidate() else null
        }
        val available=minOf(count,victim?.length ?: (limit-bytes).coerceAtLeast(0))
        if (available > 0) {
            write = Write(key, position, position + available, available, victim, stillCurrent)
            // Drain and prefetch share this sample. Recheck StatFs on the next
            // pass instead of reusing bytes from an interrupted reservation.
            if (trimForNextWriteOnly) writable -= available
        }
        available
    }
    fun endWrite(cache:Cache)=synchronized(cache){write=null;evict(cache,0,null)}
    fun resize(cache:Cache,value:Long)=synchronized(cache){
        require(value>0)
        if (trimForNextWriteOnly) {
            if (value >= limit) {
                limit = value
                if (bytes <= limit) pendingShrink = false
                return@synchronized
            }
            check(write == null) { "Drain the writer before shrinking the playback cache" }
            pendingShrink = bytes > value
        }
        limit=value
        native?.let{native=it.copy(end=minOf(it.end,add(it.start,value)))}
        evict(cache,0,null)
    }

    private fun pinned(span: CacheSpan) = span.file?.absolutePath?.let(openFiles::containsValue) == true ||
        write?.let { it.key == span.key && it.start < add(span.position, span.length) && it.end > span.position } == true ||
        readers.values.any { it.key == span.key && it.start < add(span.position, span.length) && it.end > span.position }
    private fun belongs(span:CacheSpan)=prefix?.let{span.key.startsWith(it)}==true
    private fun played(span:CacheSpan):Boolean {
        if(!belongs(span)||span.key in permanent)return false
        native?.let { window ->
            val end = add(span.position, span.length)
            return span.key == window.key && end <= window.evictBefore &&
                (!trimForNextWriteOnly || playedBytes.any { span.position >= it.first && end - 1 <= it.last })
        }
        val part = segments[span.key] ?: return false
        return part.endMs <= evictBeforeMs && (!trimForNextWriteOnly ||
            part.endMs <= hlsStartMs && part.startMs < part.endMs &&
            playedTimes.any { it.startMs <= part.startMs && part.endMs <= it.endMs })
    }

    private fun forwardPart(key: String) = key in permanent ||
        segments[key]?.let { it.endMs > hlsStartMs } == true

    private fun exitedCandidate(): CacheSpan? {
        for (retired in exited) {
            if (retired == prefix) continue
            // Seek directly to the retired key range in the ordered set.
            for (span in spans.tailSet(CacheSpan(retired, 0L, 1L))) {
                if (!span.key.startsWith(retired)) break
                if (!belongs(span) && !pinned(span)) return span
            }
        }
        return null
    }

    /** TV pressure only. The mobile best-effort rewind and explicit capacity
     * reductions below may trim the far end, but a forward write never may. */
    private fun rollingCandidate(): CacheSpan? {
        var oldest: CacheSpan? = null
        var earliest = Long.MAX_VALUE
        for (span in spans) {
            if (played(span) && !pinned(span)) {
                if (native != null) return span // ordered by byte offset within key
                val start = segments.getValue(span.key).startMs
                if (start < earliest) {
                    earliest = start
                    oldest = span
                }
            }
        }
        return oldest
    }
    // Rewind is best effort. A retained played span must not starve the next
    // forward write, even when a high bitrate fills the budget in a few seconds.
    private fun behindPlayhead(span: CacheSpan): Boolean {
        if (!belongs(span) || span.key in permanent) return false
        native?.let { return span.key == it.key && add(span.position, span.length) <= it.start }
        return segments[span.key]?.let { it.endMs <= hlsStartMs } == true
    }
    private fun abandoned(span:CacheSpan,incomingKey:String?):Boolean {
        if(!belongs(span)||span.key in permanent)return false
        // A short rewind can move the new window end into the last fragment.
        // Release that whole fragment only under pressure. A fragment covering
        // the playhead must stay readable even if the budget has just shrunk.
        native?.let { window ->
            return span.key == window.key && span.position > window.start &&
                add(span.position, span.length) > window.end
        }
        val incoming=incomingKey?.let{segments[it]}?:return false
        return segments[span.key]?.let{it.startMs>incoming.startMs}==true
    }
    private fun finishShrink(cache: Cache) {
        if (write != null) return
        while (bytes > limit) cache.removeSpan(exitedCandidate() ?: break)
        // A retiring reader may still own the rest. Never sacrifice this
        // movie to cover that debt. Retry when its last reader drains.
        if (bytes > limit && prefix != null && (native != null || segments.isNotEmpty())) {
            val active = spans.filter(::belongs)
            var used = active.sumOf { it.length }
            if (used > limit) {
                val start = native?.start ?: hlsStartMs
                fun offset(span: CacheSpan) = segments[span.key]?.startMs ?: span.position
                val victims = active.filter { it.key !in permanent && !pinned(it) }
                    .sortedWith(compareBy<CacheSpan> {
                        when {
                            played(it) -> 0
                            offset(it) > start -> 1
                            else -> 2
                        }
                    }.thenBy { if (offset(it) > start) -offset(it) else offset(it) })
                for (span in victims) {
                    if (used <= limit) break
                    cache.removeSpan(span)
                    used -= span.length
                }
            }
        }
        pendingShrink = bytes > limit
    }

    private fun evict(cache:Cache,incoming:Long,incomingKey:String?){
        if (trimForNextWriteOnly) {
            if (pendingShrink) finishShrink(cache)
            return
        }
        val reserved = write?.remaining ?: 0L
        while(bytes+reserved+incoming>limit) {
            val eligible=spans.filterNot(::pinned)
            val candidate=eligible.filter(::played).minByOrNull{segments[it.key]?.startMs?:it.position}
                ?:eligible.firstOrNull{!belongs(it)}
                ?:eligible.filter{abandoned(it,incomingKey)}.maxByOrNull{segments[it.key]?.startMs?:it.position}
                ?: eligible.takeIf { incomingKey != null }?.filter(::behindPlayhead)
                    ?.minByOrNull { segments[it.key]?.startMs ?: it.position }
                // Explicit shrinking (or reduced free disk space) may make the
                // existing unread window larger than the new budget. Trim its
                // far end, while preserving active readers and HLS init data.
                ?:eligible.takeIf{incoming==0L&&bytes>limit}?.filter{belongs(it)&&it.key !in permanent}?.let { active ->
                    native?.let { window -> active.filter { it.position >= window.start }.maxByOrNull { it.position } }
                        ?: active.filter { segments[it.key]?.startMs?.let { start -> start >= hlsStartMs } == true }
                            .maxByOrNull { segments[it.key]?.startMs ?: 0L }
                        ?: active.minByOrNull { segments[it.key]?.startMs ?: it.position }
                }
                ?:break
            cache.removeSpan(candidate)
        }
        if (bytes <= limit) pendingShrink = false
    }
    private fun add(start:Long,length:Long)=if(length>Long.MAX_VALUE-start)Long.MAX_VALUE else start+length
}
