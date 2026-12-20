package io.github.kkwans.nasfilebrowser.player

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.*
import androidx.media3.datasource.cache.*
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.ParsingLoadable
import androidx.media3.extractor.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

data class PlaybackCacheLimits(
    val defaultBytes:Long=2L*1024*1024*1024,
    val minimumBytes:Long=64L*1024*1024,
    val maximumBytes:Long=64L*1024*1024*1024,
    val chunkBytes:Long=32L*1024*1024,
    val fragmentBytes:Long=4L*1024*1024,
    val reserveFreeBytes:Long=128L*1024*1024,
    val readGuardBytes:Long=64L*1024,
    val retention: PlaybackCacheRetention? = null,
    val trimForNextWriteOnly: Boolean = false,
) {
    init {
        require(minimumBytes>0&&defaultBytes in minimumBytes..maximumBytes)
        require(chunkBytes>0&&fragmentBytes in 1..minimumBytes&&readGuardBytes>0&&reserveFreeBytes>=0)
    }
}

enum class PrefetchActivity { STARTING, READING, WINDOW_FULL, COMPLETE, SEEKING, STORAGE_LOW, RETRYING, NO_LENGTH, BACKGROUND, PAUSED, DISABLED }

data class PlaybackIo(
    val foregroundBytes: Long = 0,
    val prefetchBytes: Long = 0,
    val cacheReadBytes: Long = 0,
    val activity: PrefetchActivity = PrefetchActivity.STARTING,
    val ahead: PlaybackAhead = PlaybackAhead.UNKNOWN,
)

data class PlaybackCacheState(val limitBytes:Long,val usedBytes:Long=0,val bytesPerSecond:Long=0,
    val ranges:List<CachedPlaybackRange> = emptyList(),val error:String?=null,val releasing:Boolean=false,
    val clearing:Boolean=false,val prefetchPaused:Boolean=false,val retention: PlaybackCacheRetention? = null,
    val prefetchEnabled:Boolean=true, val io: PlaybackIo = PlaybackIo())

/** One bounded writer, independent foreground reads, and per-open-generation
 * ownership. Nothing here owns a player, account, subtitle or UI component. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackStreamCache(context:Context,private val scope:CoroutineScope,
    directoryName:String="playback-streams",preferencesName:String="playback-cache",
    private val limits:PlaybackCacheLimits=PlaybackCacheLimits(),
    private val persistLimit:Boolean=true,
    initialPrefetchEnabled:Boolean=true,
    private val boundForegroundRanges: Boolean = false,
    private val onExpiryDeadline: ((Long?) -> Unit)? = null,
) {
    private val app=context.applicationContext
    private val prefs=app.getSharedPreferences(preferencesName,0)
    private val retentionPrefs = app.getSharedPreferences("$preferencesName-retired", 0)
    private var expiryJob: Job? = null
    private var expiryGeneration = 0L
    private val root=File(app.cacheDir,directoryName)
    private val mutable=MutableStateFlow(PlaybackCacheState((if (persistLimit) prefs.getLong("limit",limits.defaultBytes) else limits.defaultBytes).coerceIn(limits.minimumBytes,limits.maximumBytes),
        retention = limits.retention?.let {
            PlaybackCacheRetention(prefs.getInt("rewindMinutes", it.rewindMinutes).coerceIn(0,30),
                prefs.getInt("exitMinutes", it.exitMinutes).coerceIn(0,43200),
                prefs.getBoolean("rewindForever", it.rewindForever),
                prefs.getBoolean("exitForever", it.exitForever))
        }, prefetchEnabled = initialPrefetchEnabled))
    val state=mutable.asStateFlow()
    // The settings floor limits user input, while low disk space only limits the effective cache.
    private val minimumOperationalBytes = minOf(limits.minimumBytes, 64L * 1024 * 1024)
    private val evictor=PlaybackCacheEvictor(mutable.value.limitBytes, limits.trimForNextWriteOnly)
    private val initLock=Mutex();private val workerLock=Mutex();private val cleanupLock=Mutex()
    private val cleanupScope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val sequence=AtomicLong()
    private val lifecycle=Any()
    private var stopFence=0L
    private var releaseFence: Long? = null
    private var lastOpened=0L
    private val readings=ConcurrentHashMap<Long,Reading>()
    @Volatile private var disk:SimpleCache?=null
    private var database:StandaloneDatabaseProvider?=null
    @Volatile private var current:Reading?=null
    @Volatile private var displayed:Reading?=null
    @Volatile private var foreground=true
    @Volatile private var prefetchEnabled=initialPrefetchEnabled
    @Volatile private var closing=false
    private var worker:Job?=null
    @Volatile private var pausedMedia: Media? = null
    private var telemetry: Job? = null
    private var transferSample: TransferSample? = null
    @Volatile private var cancelWriter:(()->Unit)?=null
    @Volatile private var cancelNetwork:(()->Unit)?=null
    private val downloading=OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)
        .retryOnConnectionFailure(true).connectTimeout(15,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS)
        .connectionPool(ConnectionPool(2,30,TimeUnit.SECONDS)).build().also{
            it.dispatcher.maxRequests=1;it.dispatcher.maxRequestsPerHost=1
        }
    private data class Media(val owner: String, val identity: String, val resource: String)
    private data class PendingSeek(val targetMs: Long, val beforeMs: Long, val startedAtMs: Long)
    private data class TransferSample(val reading: Reading, val bytes: Long, val timeMs: Long)
    private class Reading(val serial:Long,val media:Media,val url:String,val prefix:String,val hls:Boolean,@Volatile var size:Long,
        val offset:Long,val duration:Long,val ready:()->Boolean,val position:()->Long,
        val version: PlaybackSourceVersion?) {
        val nativeKey=prefix+"file"
        val seek=AtomicReference<SeekMap?>()
        val opened=AtomicBoolean();val cleaning=AtomicBoolean()
        val disposed=CompletableDeferred<Unit>()
        val networkBytes=AtomicLong()
        val prefetchBytes=AtomicLong()
        val cacheReadBytes=AtomicLong()
        val readCursor=AtomicLong()
        val request = ForegroundRequest()
        val history = PlayedHistory()
        val windowEpoch = AtomicLong()
        @Volatile var confirmed: PlayerState? = null
        @Volatile var sourceDuration = 0L
        @Volatile var endList = false
        var lastForegroundBytes = 0L
        var waitingForSpace = false
        @Volatile var pendingWrite: LongRange? = null
        // Only a sequential foreground read may move the writer ahead. A tail
        // probe or a late read from a pre-seek source is not a new playhead.
        val readEpoch = AtomicLong()
        var foregroundStore: PlaybackForegroundStore? = null
        fun fragmentSize(configured: Long) = if (foregroundStore == null) configured
            else minOf(configured, ForegroundTurn.FRAGMENT_BYTES)
        fun invalidateTransfers() {
            foregroundStore?.let {
                readEpoch.incrementAndGet()
                it.resetTurn()
            }
        }
        val sequentialEnd = AtomicLong(-1)
        @Volatile var activity=PrefetchActivity.STARTING
        fun totalBytes() = networkBytes.get() + prefetchBytes.get()
        fun io() = PlaybackIo(networkBytes.get(), prefetchBytes.get(), cacheReadBytes.get(), activity)
        val pendingSeek=AtomicReference<PendingSeek?>()
        var activatedAtMs = 0L
        var retiredAtMs = 0L
        @Volatile var retired=false
        var readers=0
        var writers=0
        @Volatile var parts:List<Part> = emptyList()
        lateinit var cache:SimpleCache
        lateinit var foreground:DataSource.Factory
        lateinit var network:DataSource.Factory
        lateinit var writing:CacheDataSource.Factory
        lateinit var meter:TransferListener
    }
    private class Part(val uri:Uri,val key:String,val position:Long,@Volatile var length:Long,val start:Long,val end:Long,val permanent:Boolean=false)

    init {require(directoryName.matches(Regex("[A-Za-z0-9_-]{1,100}")))}

    private suspend fun storage():SimpleCache=initLock.withLock {
        check(!closing){"Playback cache is closing"}
        disk?:withContext(Dispatchers.IO){
            check(root.isDirectory||root.mkdirs()){"Cannot create playback cache"}
            val provider=StandaloneDatabaseProvider(app)
            val created=SimpleCache(root,evictor,provider)
            try {
                created.checkInitialization()
                // Only this component's root is opened; no settings/fonts or
                // other cache directories are removed after an interrupted run.
                if (limits.retention == null) created.keys.toList().forEach(created::removeResource)
                else synchronized(lifecycle) {
                    sweepRetainedLocked(created)
                    if (limits.trimForNextWriteOnly) evictor.resumePendingShrink(created)
                }
                disk=created;database=provider;created
            }catch(failure:Exception){runCatching{created.release()};provider.close();throw failure}
        }
    }

    suspend fun prepare(owner:String,identity:String,resource:String,url:String,fileBytes:Long,job:String?,offset:Long,duration:Long,
        ready:()->Boolean,playbackPosition:()->Long, verifyRawVersion: Boolean = false,
        ownsPlayback: () -> Boolean = { true }):DataSource.Factory {
        val version = if (verifyRawVersion && job == null) PlaybackSourceVersion() else null
        if (!ownsPlayback()) throw CancellationException("Playback owner retired")
        check(!closing&&scope.isActive){"Playback cache is closing"}
        val cache=try{storage()}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){
            if(closing||!scope.isActive||!ownsPlayback())throw CancellationException("Playback cache is closing")
            mutable.update{it.copy(error="视频缓存暂不可用，正在直接播放",bytesPerSecond=0,ranges=emptyList())}
            val direct = DefaultHttpDataSource.Factory()
            return version?.guard(direct) ?: direct
        }
        if (!ownsPlayback()) throw CancellationException("Playback owner retired")
        val number=sequence.incrementAndGet()
        val identitySeed="$owner\u0000$identity\u0000$resource\u0000${job?:"native"}"
        val hash=MessageDigest.getInstance("SHA-256").digest(identitySeed.toByteArray()).joinToString(""){"%02x".format(it)}
        // UGreen provides no file revision. Isolate disk bytes per lease only,
        // preserving the caller's identity for playback, history and pause.
        val prefix = when {
            limits.retention == null -> "$hash:${UUID.randomUUID()}:"
            boundForegroundRanges && job == null && identity.startsWith("ugreen:") -> "temporary-${UUID.randomUUID()}:"
            else -> "$hash:"
        }
        val reading=Reading(number,Media(owner,identity,resource),url,prefix,job!=null,fileBytes,offset,duration,ready,playbackPosition,version)
        reading.cache=cache
        val trackRanges = boundForegroundRanges && !reading.hls
        fun meter(counter: AtomicLong, track: Boolean = false) = object:TransferListener {
            override fun onTransferInitializing(source:DataSource,spec:DataSpec,isNetwork:Boolean){}
            override fun onTransferStart(source:DataSource,spec:DataSpec,isNetwork:Boolean){
                if (track && isNetwork) {
                    val length = if ((source as? HttpDataSource)?.responseCode == 200) C.LENGTH_UNSET.toLong() else spec.length
                    reading.request.started(source, spec.position, length)
                }
            }
            override fun onBytesTransferred(source:DataSource,spec:DataSpec,isNetwork:Boolean,bytes:Int){if(isNetwork)counter.addAndGet(bytes.toLong())}
            override fun onTransferEnd(source:DataSource,spec:DataSpec,isNetwork:Boolean){
                if (track && isNetwork) reading.request.ended(source)
            }
        }
        reading.meter=meter(reading.prefetchBytes)
        val direct = DefaultHttpDataSource.Factory().setConnectTimeoutMs(15_000).setReadTimeoutMs(15_000)
            .setTransferListener(meter(reading.networkBytes, trackRanges))
        val guarded = version?.guard(direct) ?: direct
        if (trackRanges && fileBytes > 0 && identity.isNotBlank()) {
            reading.foregroundStore = PlaybackForegroundStore(reading.nativeKey, url, fileBytes, reading.readEpoch::get) {
                foreground && prefetchEnabled && !closing && displayed === reading && !reading.retired &&
                    pausedMedia != reading.media && version?.invalid != true
            }
        }
        reading.foreground = reading.foregroundStore?.wrap(guarded) ?: guarded
        fun base(upstream:DataSource.Factory)=CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream)
            .setCacheKeyFactory{key(reading,it.uri)}
        val maxRange = if (trackRanges) ForegroundTurn.CHUNK_BYTES else 4L * 1024 * 1024
        val fragmentSize = reading.fragmentSize(limits.fragmentBytes)
        val committed = reading.foregroundStore?.let {
            val local = CacheDataSource.Factory().setCache(cache)
                .setCacheReadDataSourceFactory { pinnedFileSource(cache, reading) }
                .setCacheWriteDataSinkFactory(null)
            val lookup: (DataSpec) -> PlaybackRangeSource.Committed? = { spec -> committedRange(reading, spec, local) }
            lookup
        }
        val upstream = if (version == null && !trackRanges) reading.foreground else
            PlaybackRangeSource(reading.foreground, minOf(limits.chunkBytes, maxRange), committed) { at ->
                val window = reading.pendingWrite
                val boundary = when {
                    window == null || at > window.last -> Long.MAX_VALUE
                    at < window.first -> window.first - at
                    else -> minOf(window.last - at + 1,
                        fragmentSize - (at - window.first) % fragmentSize)
                }
                if (committed == null) boundary else {
                    val run = cache.getCachedLength(reading.nativeKey, at, minOf(boundary, maxRange))
                    if (run < 0) -run else boundary
                }
            }
        val playback=base(upstream).setCacheWriteDataSinkFactory(null)
            .setCacheReadDataSourceFactory { pinnedFileSource(cache, reading) }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // Unused candidate factories hold no cache files or lifecycle slot.
        // Preparing a failing HDR candidate must leave the old source running.
        return object:PlaybackDataSourceFactory {
            override fun errorPolicy()=DefaultLoadErrorHandlingPolicy()
            override fun wrapExtractor(extractor:Extractor):Extractor=object:Extractor by extractor {
                override fun init(output:ExtractorOutput){extractor.init(object:ExtractorOutput by output{
                    override fun seekMap(map:SeekMap){reading.seek.set(map);output.seekMap(map)}
                })}
            }
            override fun createDataSource():DataSource=object:DataSource {
                private val token=Any();private var source:DataSource?=null
                private var at=0L;private var cacheKey="";private var registered=false
                private var openedAt = 0L
                private var readEpoch = 0L
                private val listeners=mutableListOf<TransferListener>()
                override fun addTransferListener(listener:TransferListener){listeners+=listener;source?.addTransferListener(listener)}
                override fun open(spec:DataSpec):Long {
                    synchronized(lifecycle){
                        if(!ownsPlayback()||reading.retired||closing||reading.serial<=stopFence||reading.serial<lastOpened)throw IOException("Playback generation retired")
                        if (limits.retention != null && !reading.opened.get()) {
                            if (limits.trimForNextWriteOnly) evictor.protectPrefix(cache, reading.prefix)
                            // Expired data must not be revived by reopening before the timer runs.
                            if (readings.values.none { it.prefix == reading.prefix }) {
                                sweepRetainedLocked(cache, opening = reading.prefix)
                            } else if (limits.trimForNextWriteOnly && readings.values.none {
                                    it.prefix == reading.prefix && !it.retired
                                } && checkNotNull(mutable.value.retention).plan(System.currentTimeMillis(),
                                    setOf(reading.prefix), emptySet(), retentionPrefs.all).expired.isNotEmpty()) {
                                throw IOException("Expired playback cache is still in use")
                            }
                            // A process death has no retirement callback. Keep a
                            // real last-use timestamp rather than an unowned zero.
                            retentionPrefs.edit().putLong(reading.prefix, System.currentTimeMillis()).commit()
                        }
                        synchronized(reading){reading.readers++;registered=true}
                        readings[reading.serial]=reading
                    }
                    at=spec.position;cacheKey=key(reading,spec.uri)
                    openedAt = at
                    readEpoch = reading.readEpoch.get()
                    return try{
                        if(!ownsPlayback()||!activate(reading)){retire(reading);throw IOException("Playback generation retired")}
                        val delegate=if(!prefetchEnabled || reading.hls&&spec.uri.lastPathSegment?.endsWith(".m3u8")==true)reading.foreground.createDataSource() else playback.createDataSource()
                        source=delegate;listeners.forEach(delegate::addTransferListener)
                        evictor.pin(cache,token,cacheKey,at,limits.readGuardBytes)
                        try { delegate.open(spec) } finally { evictor.unpin(cache,token) }
                    }catch(failure:Exception){close();throw failure}
                }
                override fun read(buffer:ByteArray,offset:Int,length:Int):Int {
                    // A seek inside Media3's loaded queue can keep this source open.
                    // Discard the in-flight sample, then require fresh sequential bytes.
                    val epoch = reading.readEpoch.get()
                    if (readEpoch != epoch) {
                        readEpoch = epoch
                        openedAt = at
                    }
                    evictor.pin(cache,token,cacheKey,at,maxOf(length.toLong(),limits.readGuardBytes))
                    try {
                        return requireNotNull(source).read(buffer,offset,length).also {
                            if (it > 0) {
                                at += it
                                if (!reading.hls) synchronized(reading) {
                                    if (epoch == reading.readEpoch.get()) {
                                        reading.readCursor.set(at)
                                        if (at - openedAt >= limits.readGuardBytes ||
                                            (boundForegroundRanges && openedAt == 0L && at == reading.size)) {
                                            reading.sequentialEnd.set(at)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    finally { evictor.unpin(cache,token) }
                }
                override fun getUri()=source?.uri
                override fun getResponseHeaders()=source?.responseHeaders?:emptyMap()
                override fun close(){
                    try{source?.close()}finally{
                        source=null
                        synchronized(reading){if(registered){registered=false;reading.readers--}}
                        scheduleCleanup(reading)
                    }
                }
            }
        }
    }

    /** Called only from a foreground loader with the read position pinned.
     * No writer, lifecycle or cache monitor is held while yielding to a commit. */
    private fun committedRange(reading: Reading, spec: DataSpec, local: DataSource.Factory): PlaybackRangeSource.Committed? {
        if (spec.key != reading.nativeKey || spec.uri.toString() != reading.url ||
            spec.uriPositionOffset != 0L || spec.position >= reading.size) return null
        val epoch = reading.readEpoch.get()
        val window = reading.pendingWrite
        fun valid() = displayed === reading && foreground && !closing && !reading.retired &&
            prefetchEnabled && pausedMedia != reading.media && reading.version?.invalid != true &&
            reading.readEpoch.get() == epoch
        if (!valid()) return null
        val count = minOf(spec.length, reading.size - spec.position)
        val run = committedLength(
            cached = { reading.cache.getCachedLength(reading.nativeKey, spec.position, count) },
            canWait = {
                window != null && spec.position in window && valid() && reading.pendingWrite === window &&
                    reading.pendingSeek.get() == null && !Thread.currentThread().isInterrupted &&
                    hasPlaybackReserve(reading.confirmed) && Looper.myLooper() != Looper.getMainLooper()
            },
            now = System::nanoTime, park = java.util.concurrent.locks.LockSupport::parkNanos,
        )
        if (run <= 0 || !valid()) return null
        val source = local.createDataSource()
        try {
            source.open(spec.subrange(0, run))
            if (!valid()) {
                source.close()
                return null
            }
            return PlaybackRangeSource.Committed(source, run, reading.size)
        } catch (_: IOException) {
            runCatching { source.close() }
            return null
        }
    }

    private fun pinnedFileSource(cache: Cache, reading: Reading): DataSource {
        val file = FileDataSource()
        val token = Any()
        return object : DataSource by file {
            override fun open(spec: DataSpec): Long {
                // The outer call guards span selection until the file itself is pinned.
                evictor.pinFile(cache, token, checkNotNull(spec.uri.path))
                return file.open(spec)
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                file.read(buffer, offset, length).also { if (it > 0) reading.cacheReadBytes.addAndGet(it.toLong()) }

            override fun close() {
                try { file.close() } finally { evictor.unpinFile(cache, token) }
            }
        }
    }

    private fun key(reading:Reading,uri:Uri):String=if(!reading.hls)reading.nativeKey else reading.prefix+
        MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray()).joinToString(""){"%02x".format(it)}

    private fun activate(reading:Reading):Boolean {
        synchronized(lifecycle){
            if(closing||reading.retired||reading.serial<=stopFence||reading.serial<lastOpened)return false
            if(!reading.opened.compareAndSet(false,true))return true
            reading.activatedAtMs = SystemClock.elapsedRealtime()
            if (limits.trimForNextWriteOnly) displayed?.takeIf { it !== reading }?.let { retire(it) }
            lastOpened=reading.serial;displayed=reading
            releaseFence = null
            if (pausedMedia != reading.media) pausedMedia = null
            mutable.update { it.copy(releasing = false, bytesPerSecond = 0, ranges = emptyList(), io = PlaybackIo(),
                error = null, prefetchPaused = pausedMedia != null) }
        }
        if(!reading.hls&&reading.size>0)runCatching{
            reading.cache.applyContentMetadataMutations(reading.nativeKey,ContentMetadataMutations().also{ContentMetadataMutations.setContentLength(it,reading.size)})
        }
        scope.launch(Dispatchers.IO){workerLock.withLock{
            if(closing||reading.retired||synchronized(lifecycle){reading.serial!=lastOpened||reading.serial<=stopFence}){retire(reading);return@withLock}
            stopWorker();current?.let(::retire)
            current=reading;evictor.activate(reading.cache,reading.prefix)
            startTelemetry(reading.cache)
            if(foreground&&prefetchEnabled)startWorker(reading)
        }}
        return true
    }
    private suspend fun stopWorker(){
        cancelNetwork?.invoke();cancelWriter?.invoke()
        worker?.cancelAndJoin();worker=null;cancelWriter=null;cancelNetwork=null
    }

    fun observePlayback(snapshot: PlayerState, sourceDurationMs: Long) {
        val reading = displayed ?: return
        if (!limits.trimForNextWriteOnly || reading.retired) return
        val confirmed = snapshot.firstFrameRendered && snapshot.canSavePosition &&
            !snapshot.seeking && snapshot.seekError == null && snapshot.error == null
        reading.history.sample(add(reading.offset, snapshot.positionMs.coerceAtLeast(0)), SystemClock.elapsedRealtime(),
            snapshot.rate, confirmed && snapshot.playing && foreground, snapshot.mediaGeneration)
        reading.sourceDuration = sourceDurationMs
        reading.confirmed = snapshot.takeIf { confirmed }
    }

    private fun invalidateWindow(reading: Reading) {
        if (!limits.trimForNextWriteOnly) return
        synchronized(reading.cache) {
            reading.windowEpoch.incrementAndGet()
            evictor.invalidatePlayed(reading.cache)
        }
    }

    private fun startTelemetry(cache: SimpleCache) {
        if (telemetry?.isActive == true) return
        telemetry = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(500)
                workerLock.withLock {
                    val reading = displayed ?: run {
                        telemetry = null
                        return@launch
                    }
                    val sample = TransferSample(reading, reading.totalBytes(), SystemClock.elapsedRealtime())
                    val previous = transferSample?.takeIf { it.reading === reading }
                    transferSample = sample
                    val bytes = sample.bytes - (previous?.bytes ?: 0L)
                    val elapsed = sample.timeMs - (previous?.timeMs ?: reading.activatedAtMs)
                    refreshTelemetry(cache, reading, if (foreground) bytes * 1000 / elapsed.coerceAtLeast(1) else 0L)
                }
            }
        }
    }

    private fun refreshTelemetry(cache: SimpleCache, reading: Reading?, speed: Long? = null) {
        synchronized(lifecycle) {
            synchronized(cache) {
                val used = cache.cacheSpace
                val clearing = evictor.isClearing(cache)
                val ranges = try {
                    reading?.takeIf { displayed === it }?.let { if (it.hls) hlsRanges(it) else nativeRanges(it) }.orEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    reading?.let { setError(it, "缓存状态暂不可用") }
                    emptyList()
                }
                mutable.update {
                    val updated = it.copy(usedBytes = used, clearing = clearing)
                    if (displayed === reading) {
                        val io = reading?.io() ?: PlaybackIo()
                        val activity = when {
                            !prefetchEnabled -> PrefetchActivity.DISABLED
                            !foreground -> PrefetchActivity.BACKGROUND
                            pausedMedia != null -> PrefetchActivity.PAUSED
                            else -> io.activity
                        }
                        val ahead = if (limits.trimForNextWriteOnly && reading != null && foreground &&
                            prefetchEnabled && pausedMedia == null) {
                            val receiving = io.foregroundBytes > reading.lastForegroundBytes
                            if (speed != null) reading.lastForegroundBytes = io.foregroundBytes
                            playbackAhead(activity != PrefetchActivity.STORAGE_LOW &&
                                runCatching { coversRemainder(reading, ranges) }.getOrDefault(false),
                                activity == PrefetchActivity.WINDOW_FULL, receiving)
                        } else PlaybackAhead.UNKNOWN
                        updated.copy(ranges = ranges, bytesPerSecond = speed?.coerceAtLeast(0) ?: it.bytesPerSecond,
                            io = io.copy(activity = if (ahead == PlaybackAhead.BUFFERED_TO_END) PrefetchActivity.COMPLETE else activity,
                                ahead = ahead))
                    } else updated
                }
            }
        }
    }

    private fun startWorker(reading:Reading){
        if (displayed !== reading || pausedMedia == reading.media || !foreground || !prefetchEnabled) return
        val network=CancellableHttpSources(downloading,reading.meter)
        reading.network = reading.version?.guard(network) ?: network
        reading.writing=CacheDataSource.Factory().setCache(reading.cache).setUpstreamDataSourceFactory(reading.network)
            .setCacheKeyFactory{key(reading,it.uri)}
            .setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(reading.cache)
                .setFragmentSize(reading.fragmentSize(limits.fragmentBytes)))
            .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)
        cancelNetwork=network::cancel
        synchronized(reading){reading.writers++}
        worker=scope.launch(Dispatchers.IO){
            val buffer=ByteArray(256*1024)
            while(isActive&&foreground&&prefetchEnabled&&displayed===reading&&!reading.ready())delay(100)
            var playlist:HlsMediaPlaylist?=null;var nextPlaylistRefresh=0L;var failures=0
            while(isActive&&displayed===reading&&!reading.retired&&foreground&&prefetchEnabled){
                if (reading.version?.invalid == true) {
                    reading.activity = PrefetchActivity.PAUSED
                    setError(reading, "视频文件已变化，请重新打开")
                    break
                }
                val windowEpoch = reading.windowEpoch.get()
                val pending=reading.pendingSeek.get()
                val position=reading.position().coerceAtLeast(0)
                if(pending!=null){
                    reading.activity = PrefetchActivity.SEEKING
                    val elapsed = SystemClock.elapsedRealtime() - pending.startedAtMs
                    val postSeekRead = reading.readCursor.get() >= 0
                    val jumpedToTarget = abs(position - pending.beforeMs) > 250 && abs(position - pending.targetMs) <= 20_000
                    if(!postSeekRead && !jumpedToTarget && abs(position - pending.targetMs) > 1000 && elapsed < 350){
                        delay(30);continue
                    }
                    reading.pendingSeek.compareAndSet(pending,null)
                }
                try{
                    val free = StatFs(root.absolutePath).availableBytes
                    val capacity = if (limits.trimForNextWriteOnly) {
                        if (evictor.updateWriteBudget(reading.cache, free, limits.reserveFreeBytes)) mutable.value.limitBytes else 0L
                    } else {
                        val available = free + reading.cache.cacheSpace - limits.reserveFreeBytes
                        if (available < minimumOperationalBytes) 0L else synchronized(reading.cache) {
                            minOf(mutable.value.limitBytes, available).also { evictor.resize(reading.cache, it) }
                        }
                    }
                    if (capacity == 0L) {
                        reading.activity = PrefetchActivity.STORAGE_LOW
                        setError(reading, "存储空间不足，预缓冲已暂停")
                        delay(1000)
                        continue
                    }
                    reading.waitingForSpace = false
                    val confirmedPosition = if (limits.trimForNextWriteOnly)
                        minOf(position, reading.confirmed?.positionMs ?: 0L) else position
                    val rewindMs = mutable.value.retention?.rewindMs ?: 0L
                    val watched = reading.history.ranges()
                    val wrote=if(reading.hls){
                        if(playlist==null||(playlist?.hasEndTag!=true&&SystemClock.elapsedRealtime()>=nextPlaylistRefresh)){
                            val loaded=ParsingLoadable.load(reading.network.createDataSource(),HlsPlaylistParser(),Uri.parse(reading.url),C.DATA_TYPE_MANIFEST)
                            check(loaded is HlsMediaPlaylist){"Expected bounded HLS media playlist"};playlist=loaded
                            reading.parts=parts(reading,loaded)
                            reading.endList = loaded.hasEndTag
                            nextPlaylistRefresh=SystemClock.elapsedRealtime()+1000
                        }
                        val bounds=reading.parts.filterNot{it.permanent}.groupBy{it.key}.mapValues{(_,items)->CachedPlaybackRange(items.minOf{it.start},items.maxOf{it.end})}
                        val sourcePositionMs = add(reading.offset, position)
                        val evictBeforeMs = (add(reading.offset, confirmedPosition) - rewindMs).coerceAtLeast(0)
                        val initializations = reading.parts.filter { it.permanent }.map { it.key }.toSet()
                        if (!synchronized(reading.cache) {
                            if (reading.windowEpoch.get() != windowEpoch) return@synchronized false
                            evictor.hlsWindow(reading.cache,evictBeforeMs,sourcePositionMs,bounds,initializations,watched)
                            true
                        }) continue
                        prefetchHls(reading,position,buffer,windowEpoch)
                    }else{
                        if(reading.size<=0){
                            reading.size=resourceLength(reading,Uri.parse(reading.url))
                            if(reading.size<=0){reading.activity = PrefetchActivity.NO_LENGTH;setError(reading,"片源长度未知，当前使用播放缓冲");delay(1000);continue}
                            reading.cache.applyContentMetadataMutations(reading.nativeKey,ContentMetadataMutations().also{ContentMetadataMutations.setContentLength(it,reading.size)})
                        }
                        val map=reading.seek.get()?.takeIf{it.isSeekable&&!it.isEstimated}
                        fun byteAt(timeMs: Long): Long = map?.getSeekPoints(timeMs.coerceAtMost(Long.MAX_VALUE / 1000) * 1000)
                            ?.first?.position?.coerceIn(0, reading.size) ?: 0L
                        // An estimated index cannot prove time coverage. Use the
                        // foreground byte cursor for scheduling only, never for ranges.
                        val anchor = if (map != null) byteAt(position)
                            else reading.readCursor.get().coerceAtMost(reading.size)
                        if (anchor < 0) {
                            reading.activity = PrefetchActivity.SEEKING
                            delay(100)
                            continue
                        }
                        val cutoffMs = confirmedPosition - rewindMs
                        val evictBefore = if (rewindMs == 0L && !limits.trimForNextWriteOnly) anchor else {
                            if (cutoffMs > 0) byteAt(cutoffMs).coerceAtMost(anchor) else 0L
                        }
                        val end=minOf(reading.size,add(anchor,capacity))
                        val played = if (map == null || map.durationUs <= 0 || cutoffMs <= 0) emptyList() else
                            playedByteRanges(watched, reading.offset, cutoffMs, reading.size) { us, up ->
                                val points = map.getSeekPoints(us)
                                val point = if (up && points.first.timeUs < us) points.second else points.first
                                point.position.takeIf { if (up) point.timeUs >= us else point.timeUs <= us }
                            }
                        if (!synchronized(reading.cache) {
                            if (reading.windowEpoch.get() != windowEpoch) return@synchronized false
                            evictor.nativeWindow(reading.cache,reading.nativeKey,evictBefore,anchor,end,played)
                            true
                        }) continue
                        reading.foregroundStore?.drain(reading.cache, evictor)
                        val start = forwardStart(reading, anchor, end, capacity)
                        if (end > start) prefetch(reading, Uri.parse(reading.url), reading.nativeKey, start, end, buffer, windowEpoch)
                        else false
                    }
                    reading.activity = when {
                        wrote -> PrefetchActivity.READING
                        limits.trimForNextWriteOnly && evictor.storageBlocked(reading.cache) -> PrefetchActivity.STORAGE_LOW
                        limits.trimForNextWriteOnly -> if (reading.waitingForSpace || reading.cache.cacheSpace >= capacity)
                            PrefetchActivity.WINDOW_FULL else PrefetchActivity.STARTING
                        !reading.hls && reading.size > 0 && reading.cache.isCached(reading.nativeKey, 0L, reading.size) -> PrefetchActivity.COMPLETE
                        else -> PrefetchActivity.WINDOW_FULL
                    }
                    failures=0;setError(reading,null)
                    if (!wrote) delay(when {
                        reading.foregroundStore?.yieldNetwork() == true -> 50L
                        reading.hls && !limits.trimForNextWriteOnly -> 500L
                        else -> 150L
                    })
                }catch(failure:Exception){
                    ensureActive()
                    if (reading.version?.invalid == true) continue
                    if(generateSequence<Throwable>(failure){it.cause}.any{it is PlaybackCacheFull} &&
                        (!limits.trimForNextWriteOnly || reading.cache.cacheSpace >= mutable.value.limitBytes)){
                        reading.activity = PrefetchActivity.WINDOW_FULL
                        delay(150);continue
                    }
                    reading.activity = PrefetchActivity.RETRYING
                    failures++;setError(reading,"预缓冲暂不可用，正在重试")
                    delay(failures.coerceAtMost(5)*500L)
                }
            }
        }.also{job->job.invokeOnCompletion{synchronized(reading){reading.writers--};scheduleCleanup(reading)}}
    }

    /**
     * Media3 may already have read many seconds beyond the displayed frame.
     * Racing it from the frame offset spends the whole budget on consumed bytes.
     * Leave a bounded lead only over a foreground cache miss. Once a cached
     * run is reached, keep extending that run without introducing more gaps.
     * The seek map remains the authority for eviction and visible time ranges.
     */
    private fun forwardStart(reading: Reading, anchor: Long, end: Long, capacity: Long): Long {
        val cursor = reading.sequentialEnd.get()
        if (cursor < anchor || cursor > end || end <= anchor) return anchor
        if (cursor == end) return end
        // A capture-enabled reader already owns its entire HTTP interval.
        // nextMissing skips exactly that interval, with no guessed gap.
        if (reading.foregroundStore != null) return cursor
        val lead = minOf(2L * 1024 * 1024, limits.chunkBytes, capacity / 8)
        if (lead <= 0 || end - cursor <= lead) return cursor
        val run = reading.cache.getCachedLength(reading.nativeKey, cursor, end - cursor)
        return if (run >= 0) cursor else cursor + minOf(lead, -run)
    }

    /** CacheWriter only receives a reserved missing chunk, never the whole file. */
    private suspend fun prefetch(reading:Reading,uri:Uri,key:String,start:Long,end:Long,buffer:ByteArray,windowEpoch:Long):Boolean {
        var position=start
        while(position<end){
            currentCoroutineContext().ensureActive()
            if (boundForegroundRanges && !reading.hls) {
                position = reading.request.nextMissing(position, end)
                if (position >= end) return false
            }
            val cached=reading.cache.getCachedLength(key,position,end-position)
            if(cached>0){position+=cached;continue}
            val store = reading.foregroundStore
            if (store != null && store.yieldNetwork(reading.request.hasSequentialBytes(
                    reading.sequentialEnd.get(), limits.readGuardBytes))) return false
            val chunk = if (store == null) limits.chunkBytes else minOf(limits.chunkBytes, ForegroundTurn.CHUNK_BYTES)
            val wanted = minOf(-cached, chunk, end - position)
            val safe = if (boundForegroundRanges && !reading.hls) reading.request.beforeRequest(position, wanted) else wanted
            if (safe <= 0L || reading.foregroundStore?.overlaps(position, safe) == true) return false
            val count = evictor.beginWrite(reading.cache,key,position,safe, stillCurrent = {
                !limits.trimForNextWriteOnly || (displayed === reading && !reading.retired && !closing &&
                    foreground && prefetchEnabled && pausedMedia != reading.media &&
                    reading.windowEpoch.get() == windowEpoch && reading.pendingSeek.get() == null)
            })
            if(count==0L){reading.waitingForSpace=true;return false}
            try{
                val spec=DataSpec.Builder().setUri(uri).setPosition(position).setLength(count).setFlags(DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()
                reading.activity = PrefetchActivity.READING
                val writer=CacheWriter(reading.writing.createDataSource(),spec,buffer,null)
                cancelWriter=writer::cancel
                if (reading.version != null || boundForegroundRanges && !reading.hls) reading.pendingWrite = position until position + count
                try {
                    runInterruptible { writer.cache() }
                } finally {
                    reading.pendingWrite = null
                    cancelWriter = null
                }
            }finally{evictor.endWrite(reading.cache)}
            return true
        }
        return false
    }
    private suspend fun prefetchHls(reading:Reading,position:Long,buffer:ByteArray,windowEpoch:Long):Boolean {
        for(part in reading.parts){
            if(!part.permanent&&part.end<=reading.offset+position)continue
            if(part.length<0){
                // Full unread windows do not generate repeated length probes.
                if (!evictor.canProbe(reading.cache, part.key)) { reading.waitingForSpace = true; return false }
                part.length=resourceLength(reading,part.uri)-part.position
            }
            if(part.length<=0)continue
            if(prefetch(reading,part.uri,part.key,part.position,add(part.position,part.length),buffer,windowEpoch))return true
        }
        return false
    }
    private fun parts(reading:Reading,playlist:HlsMediaPlaylist):List<Part> {
        fun uri(path:String):Uri {
            val base=URI(reading.url);val resolved=base.resolve(path)
            check(resolved.scheme==base.scheme&&resolved.host==base.host&&resolved.port==base.port){"Cross-origin HLS resource"}
            return Uri.parse(resolved.toASCIIString())
        }
        val output=mutableListOf<Part>();val initializations=mutableSetOf<String>()
        for(segment in playlist.segments){
            segment.initializationSegment?.let{init->
                val value=uri(init.url);val key=key(reading,value)
                if(initializations.add(key)){
                    val item=Part(value,key,init.byteRangeOffset,init.byteRangeLength,0,0,true)
                    reading.parts.firstOrNull{it.key==key&&it.permanent&&it.position==item.position}?.length?.takeIf{it>=0}?.let{item.length=it}
                    output+=item
                }
            }
            val value=uri(segment.url);val key=key(reading,value)
            val item=Part(value,key,segment.byteRangeOffset,segment.byteRangeLength,reading.offset+segment.relativeStartTimeUs/1000,reading.offset+(segment.relativeStartTimeUs+segment.durationUs)/1000)
            reading.parts.firstOrNull{it.key==key&&!it.permanent&&it.position==item.position}?.length?.takeIf{it>=0}?.let{item.length=it}
            output+=item
        }
        return output
    }
    private fun resourceLength(reading:Reading,uri:Uri):Long {
        val source=reading.network.createDataSource()
        try{
            source.open(DataSpec.Builder().setUri(uri).setLength(1).build())
            fun header(name:String)=source.responseHeaders.entries.firstOrNull{it.key.equals(name,true)}?.value?.firstOrNull()
            header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()?.takeIf{it>0}?.let{return it}
            if((source as?HttpDataSource)?.responseCode==200)header("Content-Length")?.toLongOrNull()?.takeIf{it>0}?.let{return it}
        }finally{source.close()}
        val fallback=reading.network.createDataSource()
        return try{fallback.open(DataSpec.Builder().setUri(uri).build())}finally{fallback.close()}
    }

    private fun hlsRanges(reading:Reading)=merge(reading.parts.filter{!it.permanent&&it.length>0&&reading.cache.isCached(it.key,it.position,it.length)}.map{CachedPlaybackRange(it.start,it.end)})
    /** Only bridge a continuous engine queue to a provably complete disk tail.
     * A cursor reaching EOF can be an extractor probe, never proof of coverage. */
    private fun coversRemainder(reading: Reading, ranges: List<CachedPlaybackRange>): Boolean {
        val snapshot = reading.confirmed ?: return false
        val duration = reading.sourceDuration.takeIf { it > 0 } ?: return false
        val position = add(reading.offset, snapshot.positionMs)
        if (position >= duration || snapshot.bufferedPositionMs < snapshot.positionMs) return false
        val buffered = add(reading.offset, snapshot.bufferedPositionMs)
        if (buffered >= duration) return true
        if (reading.hls) {
            return reading.endList && ranges.any { it.startMs <= buffered && it.endMs >= duration } &&
                reading.parts.filter { it.permanent }.all {
                    it.length > 0 && reading.cache.isCached(it.key, it.position, it.length)
                }
        }
        if (reading.size <= 0) return false
        val map = reading.seek.get()?.takeIf { it.isSeekable && !it.isEstimated && it.durationUs > 0 }
        val timeUs = snapshot.bufferedPositionMs.coerceAtMost(Long.MAX_VALUE / 1000) * 1000
        val start = map?.getSeekPoints(timeUs)?.first?.takeIf { it.timeUs <= timeUs }?.position ?: 0L
        return start in 0 until reading.size && reading.cache.isCached(reading.nativeKey, start, reading.size - start)
    }

    private fun nativeRanges(reading:Reading):List<CachedPlaybackRange> {
        val duration=reading.duration.takeIf{it>0}?:reading.seek.get()?.durationUs?.takeIf{it>0}?.div(1000)?:0
        if(duration>0&&reading.size>0&&reading.cache.isCached(reading.nativeKey,0,reading.size))return listOf(CachedPlaybackRange(reading.offset,reading.offset+duration))
        val map=reading.seek.get()?.takeIf{it.isSeekable&&!it.isEstimated&&it.durationUs>0}?:return emptyList()
        val intervals=mutableListOf<Pair<Long,Long>>()
        for(span in reading.cache.getCachedSpans(reading.nativeKey)){
            val previous=intervals.lastOrNull()
            if(previous!=null&&previous.second>=span.position)intervals[intervals.lastIndex]=previous.first to maxOf(previous.second,add(span.position,span.length))
            else intervals+=span.position to add(span.position,span.length)
        }
        fun timeAt(byte:Long,roundUp:Boolean):Long{
            var low=0L;var high=map.durationUs
            while(low<high){val middle=low+(high-low)/2;if(map.getSeekPoints(middle).first.position<byte)low=middle+1 else high=middle}
            val point=map.getSeekPoints(low).first
            // Start at a contained seek point; end before a partially cached
            // cluster. Never claim the next cluster is already buffered.
            if(roundUp&&point.position<byte)return map.durationUs/1000
            return (if(roundUp||point.position==byte)point else map.getSeekPoints((low-1).coerceAtLeast(0)).first).timeUs/1000
        }
        return merge(intervals.mapNotNull{(from,to)->val a=timeAt(from,true);val b=timeAt(to,false);if(b>a)CachedPlaybackRange(reading.offset+a,reading.offset+b)else null})
    }
    private fun merge(values:List<CachedPlaybackRange>):List<CachedPlaybackRange>{
        val result=mutableListOf<CachedPlaybackRange>()
        for(value in values.sortedBy{it.startMs}){
            val previous=result.lastOrNull()
            if(previous!=null&&previous.endMs>=value.startMs)result[result.lastIndex]=previous.copy(endMs=maxOf(previous.endMs,value.endMs))else result+=value
        }
        return result
    }
    private fun setError(reading: Reading, message: String?) = synchronized(lifecycle) {
        mutable.update { if (displayed === reading) it.copy(error = message) else it }
    }

    fun seek(positionMs:Long, bufferedBeforeSeek: LongRange? = null){
        val reading=displayed?:return
        reading.history.discontinuity()
        reading.confirmed = null
        invalidateWindow(reading)
        val before = runCatching { reading.position().coerceAtLeast(0) }.getOrDefault(0L)
        val epoch = synchronized(reading) {
            if (canContinuePrefetch(positionMs, bufferedBeforeSeek, reading.readCursor.get(),
                    reading.sequentialEnd.get(), reading.pendingSeek.get() != null, reading.hls)) return
            val next = reading.readEpoch.incrementAndGet()
            reading.foregroundStore?.resetTurn()
            reading.request.reset()
            reading.readCursor.set(-1)
            reading.sequentialEnd.set(-1)
            reading.pendingSeek.set(PendingSeek(positionMs.coerceAtLeast(0), bufferedBeforeSeek?.first ?: before, SystemClock.elapsedRealtime()))
            next
        }
        scope.launch(Dispatchers.IO) {
            workerLock.withLock {
                if (current !== reading || displayed !== reading || reading.retired || reading.readEpoch.get() != epoch) return@withLock
                stopWorker()
                if (foreground && prefetchEnabled && reading.readEpoch.get() == epoch) startWorker(reading)
            }
        }
    }
    fun setLimit(bytes: Long) {
        require(bytes in limits.minimumBytes..limits.maximumBytes)
        scope.launch {
            try { setLimitConfirmed(bytes) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutable.update { it.copy(error = "无法保存视频缓存上限") } }
        }
    }

    suspend fun setLimitConfirmed(bytes: Long) = withContext(Dispatchers.IO) {
        check(persistLimit) { "Cache limit is controlled by external settings" }
        require(bytes in limits.minimumBytes..limits.maximumBytes)
        workerLock.withLock {
            check(!closing) { "Playback cache is closing" }
            if (limits.trimForNextWriteOnly) {
                val previous = mutable.value.limitBytes
                if (bytes == previous) return@withLock
                val cache = storage()
                val shrinking = bytes < previous
                val resume = current?.takeIf { shrinking && worker?.isActive == true }
                withContext(NonCancellable) {
                    try {
                        if (shrinking) stopWorker()
                        check(prefs.edit().putLong("limit", bytes).commit()) { "无法保存视频缓存上限" }
                        synchronized(cache) {
                            evictor.resize(cache, bytes)
                            mutable.update { it.copy(limitBytes = bytes, usedBytes = cache.cacheSpace) }
                        }
                        refreshTelemetry(cache, displayed)
                    } finally {
                        if (resume != null && !closing && resume === current && resume === displayed &&
                            !resume.retired && foreground && prefetchEnabled && scope.isActive) startWorker(resume)
                    }
                }
                return@withLock
            }
            val cache = disk
            val capacity = cache?.let {
                val available = StatFs(root.absolutePath).availableBytes + it.cacheSpace - limits.reserveFreeBytes
                minOf(bytes, available.coerceAtLeast(minimumOperationalBytes))
            }
            check(prefs.edit().putLong("limit", bytes).commit()) { "无法保存视频缓存上限" }
            if (cache == null) mutable.update { it.copy(limitBytes = bytes) }
            else {
                synchronized(cache) {
                    evictor.resize(cache, checkNotNull(capacity))
                    mutable.update { it.copy(limitBytes = bytes, usedBytes = cache.cacheSpace) }
                }
                refreshTelemetry(cache, displayed)
            }
        }
    }

    /** Apply a caller-owned budget without writing a second preference. Zero
     * stops prefetch and clears unpinned spans while leaving active readers
     * and their factories usable. Re-enabling resumes the current source. */
    suspend fun applyRuntimeLimit(bytes: Long) = withContext(Dispatchers.IO) {
        require(!persistLimit) { "Runtime limit requires an externally owned preference" }
        require(bytes == 0L || bytes in limits.minimumBytes..limits.maximumBytes)
        workerLock.withLock {
            check(!closing) { "Playback cache is closing" }
            val cache = storage()
            if (bytes == 0L) {
                prefetchEnabled = false
                displayed?.invalidateTransfers()
                stopWorker()
                evictor.clearUnpinned(cache)
                synchronized(lifecycle) {
                    pausedMedia = null
                    mutable.update { it.copy(limitBytes = 0L, prefetchEnabled = false, prefetchPaused = false, bytesPerSecond = 0L) }
                }
                refreshTelemetry(cache, displayed, 0L)
            } else {
                val available = StatFs(root.absolutePath).availableBytes + cache.cacheSpace - limits.reserveFreeBytes
                val capacity = minOf(bytes, available.coerceAtLeast(minimumOperationalBytes))
                val wasEnabled = prefetchEnabled
                stopWorker()
                synchronized(cache) {
                    evictor.resize(cache, capacity)
                    // HLS initialization spans and active file handles can
                    // prevent normal eviction after a shrink. Queue any
                    // remaining pinned spans for removal as they are released.
                    if (cache.cacheSpace > capacity) evictor.clearUnpinned(cache)
                }
                synchronized(lifecycle) {
                    if (!wasEnabled) pausedMedia = null
                    prefetchEnabled = true
                    mutable.update { it.copy(limitBytes = bytes, prefetchEnabled = true, prefetchPaused = pausedMedia != null) }
                }
                refreshTelemetry(cache, displayed)
                val reading = current
                if (reading != null && reading === displayed && foreground && !reading.retired) startWorker(reading)
            }
        }
    }

    suspend fun setRetentionConfirmed(rewindMinutes: Int? = null, exitMinutes: Int? = null,
                                      rewindForever: Boolean? = null, exitForever: Boolean? = null) = withContext(Dispatchers.IO) {
        workerLock.withLock {
            check(!closing)
            val current = checkNotNull(mutable.value.retention)
            val next = current.updated(rewindMinutes, exitMinutes, rewindForever, exitForever)
            if (limits.trimForNextWriteOnly && (exitMinutes != null || exitForever != null)) {
                val cache = storage()
                synchronized(lifecycle) { sweepRetainedLocked(cache) }
            }
            check(prefs.edit().putInt("rewindMinutes", next.rewindMinutes).putInt("exitMinutes", next.exitMinutes)
                .putBoolean("rewindForever", next.rewindForever).putBoolean("exitForever", next.exitForever).commit()) {
                "无法保存缓存保留时间"
            }
            mutable.update { it.copy(retention = next) }
            displayed?.let(::invalidateWindow)
            synchronized(lifecycle) { disk?.let(::sweepRetainedLocked) }
            disk?.let { refreshTelemetry(it, displayed) }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        workerLock.withLock {
            val cache = storage()
            withContext(NonCancellable) {
                synchronized(lifecycle) {
                    pausedMedia = displayed?.media
                    displayed?.invalidateTransfers()
                    mutable.update { it.copy(prefetchPaused = pausedMedia != null) }
                }
                stopWorker()
                evictor.clearUnpinned(cache)
                val reading = displayed
                transferSample = reading?.let { TransferSample(it, it.totalBytes(), SystemClock.elapsedRealtime()) }
                refreshTelemetry(cache, reading, 0)
            }
        }
    }

    suspend fun resumePrefetch() = withContext(Dispatchers.IO) {
        workerLock.withLock {
            check(!closing) { "Playback cache is closing" }
            synchronized(lifecycle) {
                pausedMedia = null
                mutable.update { it.copy(prefetchPaused = false) }
            }
            val reading = current
            if (reading != null && reading === displayed && foreground && prefetchEnabled && !reading.retired && worker?.isActive != true) {
                stopWorker()
                startWorker(reading)
            }
        }
    }
    fun background() {
        foreground = false
        displayed?.invalidateTransfers()
        displayed?.history?.discontinuity()
        mutable.update { it.copy(bytesPerSecond = 0) }
        scope.launch(Dispatchers.IO) { workerLock.withLock { if (!foreground) stopWorker() } }
    }
    fun foreground(){foreground=true;scope.launch(Dispatchers.IO){workerLock.withLock{val reading=current;if(!closing&&foreground&&prefetchEnabled&&reading!=null&&reading===displayed&&!reading.retired&&worker?.isActive!=true){stopWorker();startWorker(reading)}}}}

    private fun retire(reading: Reading, at: Long = System.currentTimeMillis()) {
        synchronized(lifecycle) {
            if (!reading.retired) {
                reading.retired = true
                reading.retiredAtMs = at
                // An old reader may close after a newer visit to the same film.
                // Closing a handle must never rewrite that visit's exit time.
                if (limits.trimForNextWriteOnly && readings.values.none {
                        it.prefix == reading.prefix && it.serial > reading.serial
                    }) retentionPrefs.edit().putLong(reading.prefix, at).apply()
            }
        }
        scheduleCleanup(reading)
    }

    /** Runs under lifecycle so open, retirement and expiry share one key owner. */
    private fun sweepRetainedLocked(cache: SimpleCache, opening: String? = null) {
        val retention = mutable.value.retention ?: return
        val now = System.currentTimeMillis()
        val live = readings.values.mapTo(mutableSetOf()) { it.prefix }
        val present = cache.keys.mapTo(mutableSetOf()) { it.substringBefore(':') + ":" }
        val records = retentionPrefs.all
        val previous = retention.plan(now, present, live, records)
        val expired = previous.expired
        val plan = if (opening == null || opening !in previous.retained) previous
            else retention.plan(now, present - expired, live + opening, records)
        synchronized(cache) {
            evictor.expirePrefixes(cache, expired)
            if (limits.trimForNextWriteOnly) evictor.retainedPrefixes(cache, plan.retained)
        }
        val edits = retentionPrefs.edit()
        records.keys.filter { it !in live && (it !in present || it in expired) }.forEach(edits::remove)
        edits.apply()
        expiryJob?.cancel()
        val generation = ++expiryGeneration
        onExpiryDeadline?.invoke(plan.nextDeadlineMs)
        expiryJob = plan.nextDeadlineMs?.takeUnless { closing }?.let { deadline ->
            cleanupScope.launch {
                delay((deadline - System.currentTimeMillis()).coerceAtLeast(1L))
                synchronized(lifecycle) {
                    if (closing || expiryGeneration != generation) return@launch
                    expiryJob = null
                    sweepRetainedLocked(cache)
                }
                if (!closing) refreshTelemetry(cache, displayed)
            }
        }
    }

    private fun scheduleCleanup(reading:Reading){
        val eligible=synchronized(reading){reading.retired&&reading.readers==0&&reading.writers==0}
        if(!eligible||!reading.cleaning.compareAndSet(false,true))return
        cleanupScope.launch {
            cleanupLock.withLock{
                try{
                    if (limits.retention == null) reading.cache.keys.filter{it.startsWith(reading.prefix)}.forEach(reading.cache::removeResource)
                    else synchronized(lifecycle) {
                        readings.remove(reading.serial, reading)
                        if (!limits.trimForNextWriteOnly && readings.values.none { it.prefix == reading.prefix }) {
                            retentionPrefs.edit().putLong(reading.prefix, reading.retiredAtMs).commit()
                        }
                        sweepRetainedLocked(reading.cache)
                    }
                }
                catch(_:Exception){mutable.update{it.copy(error="视频缓存清理未完成，可在设置中重试")}}
                finally{
                    synchronized(lifecycle) {
                        readings.remove(reading.serial, reading)
                        val fence = releaseFence
                        if (fence != null && readings.keys.none { it < fence }) releaseFence = null
                        synchronized(reading.cache) {
                            mutable.update { it.copy(usedBytes = reading.cache.cacheSpace, releasing = releaseFence != null,
                                clearing = evictor.isClearing(reading.cache)) }
                        }
                    }
                    reading.disposed.complete(Unit)
                }
            }
        }
    }
    suspend fun stop() = stopThrough(sequence.incrementAndGet(), System.currentTimeMillis())

    /** A process-owned cache outlives its TV player. Capture the fence before
     * dispatching cleanup so a recreated activity keeps its newer session. */
    fun detachPlayback() {
        val fence = sequence.incrementAndGet()
        val at = System.currentTimeMillis()
        cleanupScope.launch { stopThrough(fence, at) }
    }

    private suspend fun stopThrough(fence: Long, at: Long) {
        val retired = workerLock.withLock {
            val batch = synchronized(lifecycle) {
                if (fence <= stopFence) return
                stopFence = fence
                if (lastOpened < fence) {
                    displayed = null
                    pausedMedia = null
                    mutable.update { it.copy(bytesPerSecond = 0, ranges = emptyList(), prefetchPaused = false, io = PlaybackIo()) }
                }
                readings.values.filter { it.serial < fence }.also { batch -> batch.forEach { retire(it, at) } }
            }
            if ((current?.serial ?: 0L) < fence) {
                stopWorker()
                if (limits.trimForNextWriteOnly) current?.let { evictor.deactivate(it.cache, it.prefix) }
                current=null
                transferSample = null
            }
            if (closing) { telemetry?.cancel(); telemetry = null }
            batch
        }
        // Never destroy a cache file while a player still owns its read handle.
        if (withTimeoutOrNull(1500) { retired.forEach { it.disposed.await() }; true } != true) {
            synchronized(lifecycle) {
                // A completion or a new playback may have won the timeout race.
                if (stopFence == fence && displayed == null && readings.keys.any { it < fence }) {
                    releaseFence = fence
                    mutable.update { it.copy(releasing = true) }
                }
            }
        }
        workerLock.withLock {
            disk?.let { cache ->
                synchronized(cache) { mutable.update { it.copy(usedBytes = cache.cacheSpace, clearing = evictor.isClearing(cache)) } }
            }
        }
    }
    fun inspect(){scope.launch(Dispatchers.IO){ inspectNow() }}
    suspend fun inspectNow(): Boolean = withContext(Dispatchers.IO) {
        try {
            workerLock.withLock {
                val cache = storage()
                cleanupLock.withLock {
                    if (limits.retention != null) synchronized(lifecycle) { sweepRetainedLocked(cache) }
                    else {
                        val live = readings.values.map { it.prefix }
                        cache.keys.filter { key -> live.none { key.startsWith(it) } }.forEach(cache::removeResource)
                    }
                }
                refreshTelemetry(cache, displayed)
            }
            true
        }
        catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){mutable.update{it.copy(error="视频缓存暂不可用")}; false}
    }
    fun release(){
        synchronized(lifecycle) {
            if (closing) return
            closing = true
            expiryJob?.cancel()
        }
        background()
        cleanupScope.launch {
            stop()
            readings.values.toList().forEach{it.disposed.await()}
            workerLock.withLock {
                cleanupLock.withLock { initLock.withLock { disk?.release();disk=null;database?.close();database=null } }
            }
            downloading.connectionPool.evictAll();downloading.dispatcher.executorService.shutdown()
            cleanupScope.cancel()
        }
    }
    private fun add(start:Long,length:Long)=if(length>Long.MAX_VALUE-start)Long.MAX_VALUE else start+length
}
