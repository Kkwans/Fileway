package io.github.kkwans.fileway.tv

import android.app.Application
import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import io.github.kkwans.nasfilebrowser.app.*
import io.github.kkwans.nasfilebrowser.core.NativeTransport
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.download.DownloadPlaybackProgress
import io.github.kkwans.nasfilebrowser.download.DownloadRecord
import io.github.kkwans.nasfilebrowser.download.MediaDownloadProgress
import io.github.kkwans.nasfilebrowser.player.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

enum class TvHdrMode(val title: String) { AUTO("自动"), NATIVE("原画"), SDR("SDR 兼容") }
data class TvSourceTrack(val index: Int, val codec: String, val title: String, val language: String, val preferred: Boolean,
    val label: String = "", val forced: Boolean = false)
data class TvUGreenPlaybackMeta(
    val video: UGreenVideo,
    val detail: UGreenDetail,
    val activeFile: UGreenFile,
    val files: List<UGreenFile>,
    val repo: MediaLibraryRepository,
)

data class TvMediaState(
    val file: ResourceRef? = null, val queue: MediaQueue? = null, val info: JSONObject? = null,
    val busy: Boolean = false, val error: String? = null, val notice: String? = null,
    val mode: TvHdrMode = TvHdrMode.AUTO, val compatible: Boolean = false,
    val sourceOffsetMs: Long = 0, val sourceDurationMs: Long = 0, val imageUrl: String? = null,
    val sourceSubtitles: Boolean = false, val selectedSourceSubtitle: Int = -1, val sourceAudioOff: Boolean = false, val selectedSourceAudio: Int? = null,
    val sourcePGSStreaming: Boolean = false, val sourceASSStreaming: Boolean = false,
    val scopedSubtitlePages: Boolean = false,
    val sourceAudio: List<TvSourceTrack> = emptyList(), val sourceText: List<TvSourceTrack> = emptyList(),
    val sidecars: List<ResourceRef> = emptyList(),
    val subtitleError: String? = null, val subtitleLoading: Boolean = false,
    val subtitleNotice: String? = null,
    val subtitleLoadDetail: String? = null,
    val sdrAvailable: Boolean = false,
    val imageReady:Boolean=false,
    val firstConfirmedPositionMs:Long?=null,
    val catalogSource: Boolean = false,
    val downloadSource: Boolean = false,
    val ugreenSource: Boolean = false,
    val ugreenMeta: TvUGreenPlaybackMeta? = null,
    val mediaEpoch: Long = 0,
) {
    val fileSource: Boolean get() = file != null && !catalogSource && !downloadSource && !ugreenSource
}

internal fun MediaSessionScope.matchesTvSession(owner: SessionContext): Boolean =
    this == MediaSessionScope(MediaAccountScope(owner.profile.id, owner.profile.sourceRevision,
        owner.account.key, owner.account.userId), owner.owner, owner.generation) &&
        owner.api.identity.id == account.userId &&
        owner.api.sessionHealth.value?.code !in setOf(SessionHealthCode.EXPIRED, SessionHealthCode.ACCOUNT_CHANGED)

internal class TvPlaybackRetry<T : Any>(
    private val owner: T?, private val epoch: Long, private val reopen: () -> Unit,
) {
    fun matches(current: T?, generation: Long) = current === owner && generation == epoch
    fun retry(current: T?, generation: Long) {
        if (matches(current, generation)) reopen()
    }
}

/** One per open. Never promote a pending seek or reuse a segment-local timestamp as source time. */
internal class TvRetryCheckpoint {
    private var positionMs: Long? = null
    private var audioId: Int? = null
    private var audio: DecoderTrackIdentity? = null

    fun observe(state: PlayerState, sourceMs: Long, decoder: () -> DecoderRestore?) {
        if (!state.canSavePosition || state.error != null) return
        positionMs = sourceMs
        // Media3 may clear the track groups before the user can retry.
        if (state.pendingAudio == null && state.selectedAudio >= 0 && state.selectedAudio != audioId) {
            audio = decoder()?.audio ?: return
            audioId = state.selectedAudio
        }
    }

    fun resume(current: DecoderRestore): DecoderRestore? = positionMs?.let {
        current.copy(positionMs = it, audio = if (current.audioOff) null else current.audio ?: audio)
    }
}

internal fun tvCatalogFrameConfirmed(snapshot: PlayerState, generation: Long): Boolean =
    snapshot.mediaGeneration == generation && snapshot.firstFrameRendered && snapshot.error == null

internal data class TvLocalSubtitleFence(val account: String, val mediaEpoch: Long, val decoder: Long, val selection: Long)
internal class TvLocalSubtitleOperation(val result: Deferred<Boolean>, val cancel: () -> Unit)
internal enum class TvRemoteSubtitleResult { APPLIED, CANCELLED, STALE, ACCESS_DENIED, UNAVAILABLE, TIMEOUT, LOAD_FAILED }
internal class TvRemoteSubtitleOperation(val result: Deferred<TvRemoteSubtitleResult>, private val job: Job) {
    @MainThread fun cancel() { job.cancel() }
}
private const val REMOTE_SUBTITLE_KEY_PREFIX = "external:remote:"

internal suspend fun <T> tvLocalPlaybackProgressOrNull(block: suspend () -> T?): T? = withTimeoutOrNull(2500) {
    try { block() } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
}

internal fun tvDownloadPlaybackUri(localUri: String): String = localUri

/** Owns media resources independently of the TV's composition and focus tree. */
class TvMediaController(
    private val application: Application, private val scope: CoroutineScope, private val history: PlaybackHistory,
    private val current: () -> SessionContext?,
) {
    internal val cache = TvVideoCache(application, scope, ::restoreDisplacedPlayback)
    private val directMeter = TvStreamMeter()
    internal val directSpeed = directMeter.speed
    private val seekEvents = MutableSharedFlow<Pair<Long, TvSeekCue>>(extraBufferCapacity = 1,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    internal val remoteSeeks = seekEvents.asSharedFlow()
    val player = NativePlayer(application, MediaResourcePolicy.LowMemoryTv, enableTvVolumeBoost = true,
        initialTrackPreferences = TvTrackPreferences)
    val playbackPreferences = PlaybackPreferences(application)
    // The TV and the phone edit the same live value. A late disk commit never
    // becomes the starting point of a newer slider gesture.
    private val liveAppearance = MutableStateFlow(playbackPreferences.textSubtitleAppearance.value)
    val subtitleAppearance = liveAppearance.asStateFlow()
    private var appearanceRevision = 0L
    private var pendingAppearance: Job? = null
    internal val localSubtitles = TvLocalSubtitleStorage(application)
    private val prefs = application.getSharedPreferences("tv-playback", 0)
    private val mutable = MutableStateFlow(TvMediaState(mode = TvHdrMode.entries.firstOrNull { it.name == prefs.getString("hdr_mode", "AUTO") } ?: TvHdrMode.AUTO))
    val state = mutable.asStateFlow()
    private val ratio = MutableStateFlow(0)
    val ratioIndex = ratio.asStateFlow()
    fun setRatio(index: Int) {
        require(index in 0..2)
        ratio.value = index
    }
    private var epoch = 0L
    val controlEpoch:Long get()=epoch
    private var sequence = 0L
    private var operation: Job? = null
    private var subtitleJob: Job? = null
    private val subtitleChanges = MutableStateFlow(0L)
    private var subtitleRevision: Long
        get() = subtitleChanges.value
        set(value) { subtitleChanges.value = value }
    private var watcher: Job? = null
    private var prefetch: Deferred<Window>? = null
    private val lock = Mutex()
    private val leases = mutableListOf<PreviewLease>()
    private var playbackLease: PreviewLease? = null
    private data class Binding(val owner: SessionContext, val file: ResourceRef, val identity: String, var durationMs: Long, val writer: PlaybackWriter, val epoch: Long,
        val subtitleAssets: SourceSubtitleAssets = SourceSubtitleAssets())
    private var binding: Binding? = null
    private data class CatalogSelection(val repository: MediaLibraryRepository, val variant: MediaCatalogVariant)
    private var catalogSelection: CatalogSelection? = null
    private var retryRequest: TvPlaybackRetry<SessionContext>? = null
    private var episodeRequest = 0L
    private var lastCatalogItem: MediaCatalogRef? = null
    internal fun catalogVariant(): MediaCatalogVariant? = catalogSelection?.variant
    internal fun playbackRepository(): MediaLibraryRepository? = catalogSelection?.repository
    internal fun lastPlayedCatalogItem() = lastCatalogItem?.takeIf { ref ->
        current()?.let { ref.scope.matchesTvSession(it) } == true
    }
    internal fun selectCatalogSource(variant: MediaCatalogVariant, expected: Long) {
        val selection = catalogSelection ?: return
        if (expected != epoch || variant.ref != selection.variant.ref || !variant.available) return
        // A different copy or edition must obtain its own server-verified checkpoint.
        openCatalog(selection.repository, variant)
    }
    internal fun currentCatalogSourceId(): String? = catalogSelection?.variant?.let {
        "${it.editionId}/${it.variantId}/${it.bindingId}"
    }
    internal fun currentCatalogItem(): MediaCatalogRef? = catalogSelection?.variant?.ref

    internal suspend fun selectCatalogEpisode(episodeId: String, authorized: suspend () -> Boolean) {
        val selection = catalogSelection ?: error("TV 当前未播放影视库剧集")
        val owner = current() ?: error("TV 登录已变化")
        val expected = epoch
        val request = ++episodeRequest
        suspend fun checkCurrent() {
            check(authorized() && request == episodeRequest && accepts(owner, expected) &&
                selection.repository.scope.matchesTvSession(owner) && catalogSelection === selection) {
                "TV 播放来源或授权已变化，请重新选集"
            }
        }
        val repository = selection.repository
        val item = selection.variant.ref
        checkCurrent()
        val active = (repository.episodeContext(item) as? MediaReadResult.Success)?.value
            ?: error("无法确认当前剧集所属季，请稍后重试")
        checkCurrent()
        val target = repository.catalogRef(item.libraryId, episodeId)
        val targetContext = (repository.episodeContext(target) as? MediaReadResult.Success)?.value
        checkCurrent()
        check(targetContext?.series == active.series) { "所选分集不属于 TV 当前剧集" }
        if (target == item) return

        var cursor: MediaCatalogCursor? = null
        var remainingPages = 50
        do {
            val result = repository.playbackVariants(target, cursor = cursor)
            checkCurrent()
            val page = (result as? MediaReadResult.Success)?.value ?: error("TV 无法读取所选分集的片源")
            val variant = defaultAvailableCatalogVariant(page.items)
            if (variant != null) {
                openCatalog(repository, variant)
                return
            }
            check(page.nextCursor == null || page.nextCursor != cursor) { "片源列表已变化，请刷新后重试" }
            cursor = page.nextCursor
        } while (cursor != null && --remainingPages > 0)
        error(if (cursor != null) "片源列表过长，请从详情中选择片源" else "所选分集暂无 TV 可播放的片源")
    }

    private var catalogLease: CatalogPlaybackLease? = null
    private var leaseMaintainer: Job? = null
    private var catalogProgress: CatalogWatchReporter? = null
    private var localDownload: DownloadRecord? = null
    private var localDownloadJob: kotlinx.coroutines.Job? = null
    private var pendingDownloadSync: kotlinx.coroutines.Job? = null

    init {
        player.checkpoint = { catalogProgress?.capture(player.state.value, immediate = true) }
        player.sdrToneMappingFallback = { failedEpoch -> startSdrGlFallback(failedEpoch) }
    }
    private data class Window(val lease: PreviewLease, val startMs: Long, val durationMs: Long,val id:String)
    private var window: Window? = null
    private sealed interface SubtitleIntent {
        sealed interface Imported : SubtitleIntent { val key: String }
        data object Auto : SubtitleIntent
        data object Off : SubtitleIntent
        data class Source(val index: Int) : SubtitleIntent
        data class Native(val identity: DecoderTrackIdentity) : SubtitleIntent
        data class External(val file: ResourceRef, override val key: String, val trackKey: String? = null, val version: String? = null,
            val resourceVersion: String? = null) : Imported
        data class Local(val node: TvLocalSubtitleStorage.Node, override val key: String, val trackKey: String? = null, val version: String? = null) : Imported
    }
    private var subtitleIntent: SubtitleIntent = SubtitleIntent.Auto
    private var subtitleFallbackIntent: SubtitleIntent = SubtitleIntent.Auto
    private var subtitleFallbackSource = -1
    private data class ExternalRef(val file: ResourceRef, val resourceVersion: String?)
    private val externalRefs = mutableMapOf<String, ExternalRef>()
    private val localRefs = mutableMapOf<String, TvLocalSubtitleStorage.Node>()
    private var pendingLocal: SubtitleIntent.Local? = null
    private var pendingRemoteSubtitleRevision: Long? = null
    private var pendingRemoteLocalGrant: String? = null
    private val nativeFontKeys = mutableSetOf<String>()
    private var fontGeneration = -1L
    private var nativeSubtitleRecovery: Pair<Long, Int>? = null
    private var lastSaved: Pair<Long, Long>? = null
    private var lastSaveAt = 0L
    private var autoFallback = false
    private var switchInProgress = false
    private var requestedPresentation: Pair<TvHdrMode, Boolean>? = null
    private var presentationRevision = 0L
    private var pendingNativeAudio: Int? = null

    fun open(file: ResourceRef, candidates: List<ResourceRef>) = openMedia(file,candidates,null)
    fun syncPendingDownloads() {
        val owner = current() ?: return
        if (pendingDownloadSync?.isActive == true) return
        pendingDownloadSync = scope.launch {
            try {
                val records = TvDatabase.get(application).downloads().observe().first()
                    .filter { it.mediaDownload && it.accountKey == owner.account.key }.associateBy { it.mediaProgressKey }
                for (snapshot in history.pending(owner.account)) {
                    val record = records[snapshot.resourceKey] ?: continue
                    runCatching { MediaDownloadProgress.synchronize(owner.api, history, record, snapshot) }
                }
            } finally { pendingDownloadSync = null }
        }
    }
    fun openLocal(record: DownloadRecord, fromStart: Boolean = false, autoSwitched: Boolean = false) {
        val owner = current()
        val expected = ++epoch
        ++presentationRevision
        ++subtitleRevision
        operation?.cancel(); watcher?.cancel(); prefetch?.cancel(); subtitleJob?.cancel()
        pendingLocal = null
        pendingNativeAudio = null
        switchInProgress = false
        requestedPresentation = null
        subtitleIntent = SubtitleIntent.Auto
        subtitleFallbackIntent = SubtitleIntent.Auto
        subtitleFallbackSource = -1
        catalogSelection = null
        lastCatalogItem = null
        retryRequest = TvPlaybackRetry(owner, expected) { openLocal(record, fromStart, autoSwitched) }
        val file = ResourceRef("", "", record.name, false, record.type, record.expectedSize, record.modified, record.id)
        mutable.value = TvMediaState(file = file, mode = mutable.value.mode, busy = true, downloadSource = true, mediaEpoch = expected)
        operation = scope.launch(cache.request()) {
            try {
                saveProgress()
                localDownloadJob?.join()
                localDownload = null
                lock.withLock {
                    disposeBinding()
                    if (epoch != expected || current() !== owner) return@withLock
                    check(record.complete && record.localUri.isNotEmpty()) { "下载完成后可离线播放" }
                    val bound = owner?.takeIf { it.account.key == record.accountKey }
                    val remote = bound?.let { tvLocalPlaybackProgressOrNull { MediaDownloadProgress.remote(it.api, record) } }
                    val account = bound?.account ?: TvDatabase.get(application).profiles().account(record.accountKey)
                    val local = account?.let { history.local(it, record.mediaProgressKey, record.progressIdentity) }
                    val legacy = DownloadPlaybackProgress.snapshot(record, record.progressIdentity)
                    val effective = listOfNotNull(local, legacy).maxByOrNull { it.updatedAt }
                    val start = if (fromStart) 0L else DownloadPlaybackProgress.resume(effective, remote, record.positionMs, record.progressUpdatedAt, record.progressIdentity)
                    val uri = tvDownloadPlaybackUri(record.localUri)
                    if (epoch != expected || current() !== owner) return@withLock
                    player.open(uri, start, videoDecodePolicy = playbackPreferences.videoDecodePolicy.value)
                    localDownload = record
                    lastSaved = null
                    val notice = when {
                        autoSwitched -> "已自动切换本地离线文件"
                        remote == null -> "离线续播已保存，联网后自动同步"
                        else -> "续播已同步"
                    }
                    mutable.update { it.copy(busy = false, notice = notice) }
                    watcher = scope.launch {
                        player.state.collect { snapshot ->
                            if (epoch != expected || current() !== owner) return@collect
                            updateNativeDuration(snapshot)
                            if (snapshot.canSavePosition) saveLocalDownload(record, snapshot.positionMs, snapshot.durationMs, bound)
                        }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (epoch == expected) mutable.update { it.copy(busy = false, error = failure.message ?: "无法打开离线视频") }
            }
        }
    }
    internal fun openCatalog(repo: MediaLibraryRepository, item: MediaCatalogVariant, fromStart: Boolean = false,
        checkpoint: MediaCatalogContinue? = null, restore: DecoderRestore? = null,
        externalSubtitle: ResourceRef? = null) {
        val owner = current() ?: return
        if (repo.scope != item.ref.scope || !repo.scope.matchesTvSession(owner)) return
        val expected = ++epoch
        ++presentationRevision
        operation?.cancel()
        ++subtitleRevision
        subtitleJob?.cancel()
        watcher?.cancel()
        prefetch?.cancel()
        pendingLocal = null
        pendingNativeAudio = null
        switchInProgress = false
        requestedPresentation = null
        subtitleIntent = restoredSubtitleIntent(restore, externalSubtitle)
        subtitleFallbackIntent = SubtitleIntent.Auto
        subtitleFallbackSource = -1
        val file = ResourceRef("", "/@catalog/${item.ref.libraryId}/${item.variantId}",
            item.displayName, false, "video", item.size)
        catalogSelection = CatalogSelection(repo, item)
        if (mutable.value.file == null || lastCatalogItem?.scope != repo.scope) lastCatalogItem = null
        retryRequest = TvPlaybackRetry(owner, expected) {
            // Re-open cleanly without reusing a potentially stale checkpoint on retry.
            openCatalog(repo, item, fromStart = false, checkpoint = null, restore = restore, externalSubtitle = externalSubtitle)
        }
        mutable.value = TvMediaState(file = file, mode = mutable.value.mode, busy = true, catalogSource = true, mediaEpoch = expected)
        operation = scope.launch(cache.request()) {
            try {
                lock.withLock {
                    disposeBinding()
                    if (!accepts(owner, expected)) return@withLock
                    var activeCheckpoint = checkpoint
                    var resolved = when (val result = repo.resolvePlayback(item, trackProgress = true,
                        fromStart = fromStart, checkpoint = activeCheckpoint)) {
                        is MediaReadResult.Success -> result.value
                        is MediaReadResult.Failure -> {
                            val staleCheckpoint = activeCheckpoint != null && (
                                result.error.kind == MediaFailureKind.CONFLICT ||
                                result.error.kind == MediaFailureKind.INVALID_RESPONSE ||
                                result.error.status == 409
                            )
                            if (staleCheckpoint) {
                                activeCheckpoint = null
                                when (val retried = repo.resolvePlayback(item, trackProgress = true,
                                    fromStart = fromStart, checkpoint = null)) {
                                    is MediaReadResult.Success -> retried.value
                                    is MediaReadResult.Failure -> {
                                        if (accepts(owner, expected)) mutable.update {
                                            it.copy(busy = false, error = "无法打开片源，请重试")
                                        }
                                        return@withLock
                                    }
                                }
                            } else {
                                if (accepts(owner, expected)) mutable.update {
                                    it.copy(busy = false, error = "无法打开片源，请重试")
                                }
                                return@withLock
                            }
                        }
                    }
                    if (!accepts(owner, expected)) return@withLock
                    check(repo.scope.matchesTvSession(owner))
                    val lease = try {
                        repo.openPlaybackLease(resolved)
                    } catch (firstFailure: Exception) {
                        if (firstFailure is CancellationException) throw firstFailure
                        if (firstFailure is io.github.kkwans.nasfilebrowser.core.TransportException || firstFailure is java.io.IOException) {
                            delay(350)
                            if (!accepts(owner, expected)) return@withLock
                            val refreshed = repo.resolvePlayback(item, trackProgress = true,
                                fromStart = fromStart, checkpoint = null)
                            if (refreshed !is MediaReadResult.Success) throw firstFailure
                            resolved = refreshed.value
                            repo.openPlaybackLease(resolved)
                        } else throw firstFailure
                    }
                    if (!accepts(owner, expected)) { lease.release(); return@withLock }
                    if (!repo.scope.matchesTvSession(owner)) { lease.release(); error("影视账号已变化") }
                    catalogLease = lease
                    val resolvedSize = resolved.size.takeIf { it > 0L } ?: item.size
                    val strongIdentity = if (item.weakIdentity || (item.fileRevision == 0L && item.identityEpoch == 0L && item.mappingRevision == 0L)) {
                        "${item.ref.libraryId}/${item.ref.itemId}/${item.variantId}/${UUID.randomUUID()}"
                    } else {
                        "${item.fileRevision}/${item.identityEpoch}/${item.mappingRevision}/${resolvedSize}"
                    }
                    val dataSource = try {
                        cache.prepare(
                            owner.account.key,
                            strongIdentity,
                            "${item.ref.libraryId}/${item.ref.itemId}/${item.editionId}/${item.variantId}/${item.bindingId}",
                            lease.url, resolvedSize, null, 0L, 0L,
                            ready = { accepts(owner, expected) && player.state.value.firstFrameRendered },
                            playbackPosition = { player.state.value.positionMs },
                        )
                    } catch (cacheFailure: Exception) {
                        if (cacheFailure is CancellationException) throw cacheFailure
                        null
                    }
                    if (!accepts(owner, expected)) return@withLock
                    val startMs = restore?.positionMs ?: lease.startPositionMs
                    val wantSdr = mutable.value.mode == TvHdrMode.SDR
                    val activeRestore = if (restore != null) subtitleRestore(restore, subtitleIntent) else null
                    if (activeRestore == null && !wantSdr) {
                        player.open(lease.url, startMs,
                            videoDecodePolicy = playbackPreferences.videoDecodePolicy.value, dataSourceFactory = dataSource)
                    } else {
                        val openingRestore = activeRestore ?: DecoderRestore(startMs, true, player.state.value.rate,
                            player.state.value.volume, null, false, DecoderSubtitleMode.AUTO, null, null, emptyMap(), 0L)
                        player.openRestoring(lease.url, openingRestore,
                            autoplay = openingRestore.wantsPlay, videoDecodePolicy = playbackPreferences.videoDecodePolicy.value,
                            dataSourceFactory = dataSource, requestSdr = wantSdr, sdrUseGl = false)
                    }
                    val generation = player.state.value.mediaGeneration
                    val progress = CatalogWatchReporter(lease, generation)
                    catalogProgress = progress
                    mutable.update { it.copy(busy = false, compatible = wantSdr) }
                    watcher = scope.launch {
                        var confirmed = false
                        player.state.collect { snapshot ->
                            if (!accepts(owner, expected) || player.state.value.mediaGeneration != generation ||
                                snapshot.mediaGeneration != generation) return@collect
                            cache.observe(snapshot, snapshot.durationMs)
                            if (!confirmed && tvCatalogFrameConfirmed(snapshot, generation) && repo.scope.matchesTvSession(owner)) {
                                confirmed = true
                                lastCatalogItem = item.ref
                                retryRequest = TvPlaybackRetry(owner, expected) { openCatalog(repo, item) }
                            }
                            progress.capture(snapshot)
                            updateNativeDuration(snapshot)
                        }
                    }
                    if (subtitleIntent != SubtitleIntent.Auto) selectSubtitleIntent(subtitleIntent)
                    else if (restore != null) player.finishDecoderRestore(generation, emptyList())
                    leaseMaintainer?.cancel()
                    leaseMaintainer = scope.launch {
                        try {
                            lease.maintain()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            if (accepts(owner, expected)) {
                                mutable.update { it.copy(notice = "片源连接未能续期，若无法继续播放请重试") }
                            }
                        }
                    }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (accepts(owner, expected)) {
                    if (mutable.value.busy) mutable.update { it.copy(busy = false, error = "无法打开片源，请重试") }
                    else mutable.update { it.copy(notice = "片源连接未能续期，若无法继续播放请重试") }
                }
            }
        }
    }
    internal fun openUGreen(
        repo: MediaLibraryRepository,
        video: UGreenVideo,
        file: UGreenFile,
        resumeMs: Long,
        detail: UGreenDetail? = null,
    ) = openUGreenPlayback(repo, video, file, resumeMs, null, detail)

    private fun openUGreenPlayback(
        repo: MediaLibraryRepository,
        video: UGreenVideo,
        file: UGreenFile,
        resumeMs: Long,
        restore: DecoderRestore?,
        detail: UGreenDetail? = null,
    ) {
        val owner = current() ?: return
        if (!repo.scope.matchesTvSession(owner)) return
        val expected = ++epoch
        ++presentationRevision
        operation?.cancel()
        ++subtitleRevision
        subtitleJob?.cancel()
        watcher?.cancel()
        prefetch?.cancel()
        pendingLocal = null
        pendingNativeAudio = null
        switchInProgress = false
        requestedPresentation = null
        subtitleIntent = SubtitleIntent.Auto
        subtitleFallbackIntent = SubtitleIntent.Auto
        subtitleFallbackSource = -1
        catalogSelection = null
        val orderedFiles = detail?.files.orEmpty()
            .ifEmpty { listOf(file) }
            .sortedWith(compareBy({ it.season }, { it.episode }, { it.id }))
        fun refFor(f: UGreenFile): ResourceRef {
            val epLabel = if (video.type == 2 && f.episode > 0) {
                val epName = f.episodeName.trim().takeIf(String::isNotBlank)
                val seasonPrefix = if (f.season > 1) "S${f.season} " else ""
                if (epName != null) "${seasonPrefix}第 ${f.episode} 集 · $epName" else "${seasonPrefix}第 ${f.episode} 集"
            } else {
                val clarity = ugreenClarityLabel(f.clarity).takeIf(String::isNotBlank)
                listOfNotNull(video.name, clarity).joinToString(" · ")
            }
            return ResourceRef("", "/@ugreen/${video.libraryId}/${video.id}/${f.id}", epLabel, false, "video", f.size)
        }
        val queueRefs = orderedFiles.map(::refFor)
        val activeIndex = orderedFiles.indexOfFirst { it.id == file.id }.coerceAtLeast(0)
        val display = queueRefs.getOrElse(activeIndex) { refFor(file) }
        val queue = MediaQueue.snapshot(++sequence, owner.owner, display, queueRefs, MediaQueueSource.DIRECTORY)
        val meta = detail?.let { TvUGreenPlaybackMeta(video, it, file, orderedFiles, repo) }
        lastCatalogItem = null
        retryRequest = TvPlaybackRetry(owner, expected) { openUGreenPlayback(repo, video, file, resumeMs, restore, detail) }
        mutable.value = TvMediaState(
            file = display,
            queue = queue,
            mode = mutable.value.mode,
            busy = true,
            catalogSource = true,
            ugreenSource = true,
            ugreenMeta = meta,
            mediaEpoch = expected,
        )
        operation = scope.launch(cache.request()) {
            try {
                lock.withLock {
                    disposeBinding()
                    if (!accepts(owner, expected)) return@withLock
                    val playback = when (val result = repo.ugreenPlayback(video.libraryId, video.id, file.id)) {
                        is MediaReadResult.Success -> result.value
                        is MediaReadResult.Failure -> {
                            if (accepts(owner, expected)) mutable.update { it.copy(busy = false, error = "无法打开绿联片源，请重试") }
                            return@withLock
                        }
                    }
                    if (!accepts(owner, expected)) return@withLock
                    check(repo.scope.matchesTvSession(owner))
                    val lease = owner.api.assetLease(playback.url)
                    if (!accepts(owner, expected)) { lease.release(); return@withLock }
                    if (!repo.scope.matchesTvSession(owner)) { lease.release(); error("影视账号已变化") }
                    playbackLease = lease
                    val dataSource = cache.prepare(
                        owner.account.key,
                        "ugreen:${file.id}:${file.size}:${file.durationMs}",
                        "/@ugreen/${video.libraryId}/${video.id}/${file.id}",
                        lease.url, file.size, null, 0L, file.durationMs,
                        ready = { accepts(owner, expected) && player.state.value.firstFrameRendered },
                        playbackPosition = { player.state.value.positionMs },
                    )
                    if (!accepts(owner, expected)) return@withLock
                    val policy = playbackPreferences.videoDecodePolicy.value
                    if (restore == null) player.open(lease.url, resumeMs.coerceAtLeast(0), videoDecodePolicy = policy, dataSourceFactory = dataSource)
                    else {
                        player.openRestoring(lease.url, restore, restore.wantsPlay, policy, dataSource)
                        player.finishDecoderRestore(player.state.value.mediaGeneration, emptyList())
                    }
                    mutable.update { it.copy(busy = false) }
                    watcher = scope.launch {
                        val checkpoint = TvRetryCheckpoint()
                        player.state.collect { snapshot ->
                            if (!accepts(owner, expected) || snapshot.mediaGeneration != player.state.value.mediaGeneration) return@collect
                            cache.observe(snapshot, snapshot.durationMs)
                            checkpoint.observe(snapshot, snapshot.positionMs, player::decoderRestoreSnapshot)
                            if (snapshot.canSavePosition && mutable.value.firstConfirmedPositionMs == null) {
                                retryRequest = TvPlaybackRetry(owner, expected) {
                                    player.decoderRestoreSnapshot()?.let(checkpoint::resume)?.let { live ->
                                        openUGreenPlayback(repo, video, file, live.positionMs, live, detail)
                                    }
                                }
                            }
                            updateNativeDuration(snapshot)
                        }
                    }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (accepts(owner, expected)) mutable.update { it.copy(busy = false, error = "无法打开绿联片源，请重试") }
            }
        }
    }

    internal fun openHandoff(file:ResourceRef,start:TvMediaStart)=openMedia(file,listOf(file),start)
    private data class FileRestart(val identity: String, val decoder: DecoderRestore, val subtitle: SubtitleIntent,
        val compatible: Boolean, val sourceAudio: Int?)

    private fun openMedia(file: ResourceRef, candidates: List<ResourceRef>, requested: TvMediaStart?,
        restart: FileRestart? = null) {
        val owner = current() ?: return
        catalogSelection = null
        val queue = MediaQueue.snapshot(++sequence, owner.owner, file, candidates, MediaQueueSource.DIRECTORY)
        val mode = mutable.value.mode
        val expected = ++epoch
        pendingLocal = null
        pendingNativeAudio=null;switchInProgress=false;requestedPresentation=null
        val restore = restart?.decoder ?: requested?.restore
        subtitleIntent = restart?.subtitle ?: restoredSubtitleIntent(requested?.restore, requested?.external)
        subtitleFallbackIntent = subtitleIntent; subtitleFallbackSource = -1
        operation?.cancel(); ++subtitleRevision; subtitleJob?.cancel(); subtitleJob = null; watcher?.cancel(); prefetch?.cancel()
        lastCatalogItem = null
        retryRequest = TvPlaybackRetry(owner, expected) {
            openMedia(file, mutable.value.queue?.items ?: candidates, requested, restart)
        }
        mutable.value = TvMediaState(file = file, queue = queue, mode = mode, busy = true, mediaEpoch = expected)
        operation = scope.launch(cache.request()) {
            lock.withLock {
                var openingStage = "准备媒体"
                try {
                    disposeBinding()
                    if (!accepts(owner, expected)) return@withLock
                    if (file.mediaKind() == MediaKind.IMAGE) {
                        val lease = owner.api.image(file.path, file.wirePath, ImageQuality.MEDIUM)
                        if (!accepts(owner, expected)) { lease.release(); return@withLock }
                        leases += lease
                        mutable.update { it.copy(imageUrl = lease.url, busy = false) }
                        return@withLock
                    }
                    val query = sourceQuery(file)
                    openingStage = "读取媒体信息"
                    val info = owner.api.request("GET", "/api/media/info?$query")
                    openingStage = "读取续播进度"
                    val remote = history.remote(owner.api, file.path, file.wirePath)
                    check(requested==null||requested.identity==remote.identity) { "接力文件版本已变化，请在手机重新打开" }
                    check(restart == null || restart.identity == remote.identity) { "文件版本已变化，请重新打开" }
                    val local = if (restore == null) history.local(owner.account, file.mediaKey, remote.identity) else null
                    val start = restore?.positionMs ?: PlaybackHistory.resume(local, remote)
                    openingStage = "读取服务端能力"
                    val capabilities = try { owner.api.request("GET", "/api/client-capabilities") }
                        catch (error: ServiceException) { if (error.status == 404) JSONObject() else throw error }
                    if (!accepts(owner, expected)) return@withLock
                    val writer = PlaybackWriter(history, owner.api) { snapshot, failure ->
                        scope.launch {
                            if (accepts(owner, expected)) {
                                if (failure != null && snapshot == null) mutable.update { it.copy(notice = "续播未能保存到本机，请检查存储后重试") }
                                else if (snapshot?.sync == ProgressSync.SYNCED && lastSaved == (snapshot.positionMs to snapshot.durationMs))
                                    mutable.update { it.copy(notice = it.notice.takeUnless { message -> message == "续播未能保存到本机，请检查存储后重试" }) }
                            }
                        }
                    }
                    binding = Binding(owner, file, remote.identity, (info.optDouble("duration", remote.durationMs / 1000.0) * 1000).toLong(), writer, expected)
                    lastSaved = null; autoFallback = false
                    val audio = tracks(info, "audioTracks"); val text = tracks(info, "subtitleTracks")
                    val sourceTextAvailable = capabilities.optBoolean("sourceSubtitles")
                    openingStage = "准备播放资源"
                    mutable.update { it.copy(info = info, sourceAudio = audio, sourceText = text, sourceSubtitles = sourceTextAvailable, sdrAvailable = capabilities.optBoolean("sdrCompatibility"),
                        scopedSubtitlePages = (capabilities.opt("resourceSubtitlePagesVersion") as? Number)?.toString()?.toIntOrNull() == 1,
                        sourcePGSStreaming = capabilities.optInt("sourcePGSStreaming") >= 1,
                        sourceASSStreaming = capabilities.optInt("sourceASSStreaming") >= 1,
                        sourceDurationMs = (info.optDouble("duration", remote.durationMs / 1000.0) * 1000).toLong(),
                        selectedSourceAudio = preferredTvSourceAudio(audio)) }
                    val sdrAvailable = capabilities.optBoolean("sdrCompatibility")
                    val video=file.mediaKind()==MediaKind.VIDEO
                    check(!video || mode != TvHdrMode.SDR || sdrAvailable) { "当前服务端不支持 SDR 兼容，请选择原生播放" }
                    val wantsAutoSdr = video && mode == TvHdrMode.AUTO &&
                        (restart?.compatible == true || definitelyUnsupportedHdr(info))
                    val useSdr = video && (mode == TvHdrMode.SDR || wantsAutoSdr && sdrAvailable)
                    if (useSdr && restore != null) {
                        if (restore.audioOff) mutable.update { it.copy(sourceAudioOff = true, selectedSourceAudio = null) }
                        else if (restart?.compatible == true) {
                            val index = restart.sourceAudio
                            check(index == null || audio.any { it.index == index }) { "原音轨已变化，请重新选择" }
                            mutable.update { it.copy(selectedSourceAudio = index) }
                        } else restore.audio?.let { wanted ->
                            val key=audioHandoffKey(wanted.mime.orEmpty(),wanted.language,wanted.label,wanted.selectionFlags and C.SELECTION_FLAG_DEFAULT!=0)
                            val selected=audio.singleOrNull{audioHandoffKey(it.codec,it.language,it.label,it.preferred)==key}
                                ?: error(if (restart == null) "接力音轨无法唯一匹配，请先在手机选择可识别的音轨"
                                    else "原音轨无法唯一匹配，请重新选择")
                            mutable.update{it.copy(selectedSourceAudio=selected.index)}
                        }
                        val textChoice=subtitleIntent as? SubtitleIntent.Native
                        if(textChoice!=null) {
                            val key=nativeSubtitleKey(textChoice.identity)
                            val source=sourceSubtitleKeys().entries.singleOrNull{it.value==key}
                                ?: error(if (restart == null) "接力字幕无法唯一匹配，请先在手机重新选择字幕"
                                    else "原字幕无法唯一匹配，请重新选择")
                            check(sourceTextAvailable){"服务端不支持兼容流源字幕，请升级服务端"}
                            subtitleIntent=SubtitleIntent.Source(source.key)
                        }
                    }
                    if (wantsAutoSdr && !sdrAvailable) mutable.update { it.copy(notice = "服务端暂不支持 SDR 兼容，当前使用原生播放") }
                    val lease = if (useSdr && file.mediaKind() == MediaKind.VIDEO) {
                        check(capabilities.optBoolean("sdrCompatibility")) { "服务器尚未提供 SDR 兼容播放，请升级服务端" }
                        val prepared = prepareWindow(owner, file, remote.identity, start, expected)
                        window = prepared
                        prepared.lease
                    } else originalLease(owner, file)
                    if (!accepts(owner, expected)) { lease.release(); return@withLock }
                    playbackLease = lease
                    val dataSource=videoDataSource(lease,window)
                    if(!accepts(owner,expected)){lease.release();return@withLock}
                    val localStart=if(window==null)start else(start-requireNotNull(window).startMs).coerceAtLeast(0)
                    if (restore == null) player.open(lease.url, localStart,
                        videoDecodePolicy = playbackPreferences.videoDecodePolicy.value, dataSourceFactory = dataSource)
                    else {
                        val carry = subtitleRestore(restore.copy(positionMs = localStart), subtitleIntent)
                        val decoder = if (window != null || restart?.compatible == true) carry.copy(audio = null) else carry
                        player.openRestoring(lease.url, decoder, restore.wantsPlay,
                            playbackPreferences.videoDecodePolicy.value, dataSource)
                        if (window != null && mutable.value.sourceAudioOff) player.audio(-1)
                        if (window == null && restart?.compatible == true && !restore.audioOff)
                            pendingNativeAudio = restart.sourceAudio
                        if (subtitleIntent == SubtitleIntent.Auto) player.finishDecoderRestore(player.state.value.mediaGeneration, emptyList())
                    }
                    player.subtitleSourceOffset(window?.startMs ?: 0)
                    player.textSubtitleAppearance(subtitleAppearance.value)
                    if (sourceTextAvailable && window != null) player.subtitle(-1)
                    mutable.update { it.copy(busy = false, compatible = window != null, sourceOffsetMs = window?.startMs ?: 0) }
                    startWatcher(owner, expected)
                    if (subtitleIntent != SubtitleIntent.Auto) selectSubtitleIntent(subtitleIntent)
                    else if (sourceTextAvailable) preferredSourceSubtitle()?.let { selectSourceSubtitle(it.index) }
                    loadSidecars(owner, file, expected)
                } catch (error: Exception) {
                    if (error is CancellationException && error !is TimeoutCancellationException) throw error
                    if (accepts(owner, expected)) mutable.update { it.copy(busy = false, error = "$openingStage 失败：${error.message ?: "请重试"}") }
                }
            }
        }
    }

    private fun audioHandoffKey(codec:String,language:String?,label:String?,preferred:Boolean):TvSubtitleKey {
        val normalized=when(codec.lowercase(java.util.Locale.ROOT)) {
            "audio/mp4a-latm"->"aac";"audio/mpeg"->"mp3";"audio/ac3"->"ac3";"audio/eac3","audio/eac3-joc"->"eac3"
            "audio/vnd.dts","audio/vnd.dts.hd"->"dts";"audio/true-hd"->"truehd";"audio/flac"->"flac";"audio/opus"->"opus";"audio/vorbis"->"vorbis"
            else->codec
        }
        return tvSubtitleKey(normalized,language,label,preferred,false)
    }

    internal fun replaceHandoffQueue(items:List<ResourceRef>,index:Int,expected:Long) {
        check(expected==epoch&&binding?.let{it.owner===current()}!=false) { "接力播放内容已变化" }
        val source=current()?:error("TV 登录已变化")
        check(items.getOrNull(index)?.mediaKey==mutable.value.file?.mediaKey) { "播放列表当前项已变化" }
        if (catalogSelection != null) {
            check(items.size == 1) { "影视选集必须由 TV 当前影视来源验证" }
            return
        }
        val queue=MediaQueue.snapshot(++sequence,source.owner,items[index],items,MediaQueueSource.DIRECTORY)
        check(queue?.items?.size==items.size&&queue.index==index) { "接力播放列表无法完整恢复" }
        mutable.update{it.copy(queue=queue)}
    }

    private suspend fun originalLease(owner: SessionContext, file: ResourceRef): PreviewLease {
        val url = owner.api.lease(file.path, file.wirePath)
        return PreviewLease(url, owner.api.id) { NativeTransport.call(JSONObject().put("op", "revoke").put("url", url)); Unit }
    }
    private suspend fun subtitleLease(owner: SessionContext, intent: SubtitleIntent.External): PreviewLease =
        intent.resourceVersion?.let { version ->
            owner.api.assetLease(ScopedSubtitleResources.contentEndpoint(ScopedSubtitleEntry(intent.file, version)))
        } ?: originalLease(owner, intent.file)
    private fun accepts(owner: SessionContext, expected: Long) = current() === owner && epoch == expected
    private fun sourceQuery(file: ResourceRef): String {
        val wire = file.wirePath.ifEmpty { SearchResult.encodePath(file.path) }
        // Old servers require path; new servers prefer the original wirePath.
        // Both names are supplied without lossy decoding or double escaping.
        return "path=${wireQueryPath(file.path, wire)}&wirePath=${encode(wire)}"
    }
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    private fun definitelyUnsupportedHdr(info: JSONObject): Boolean {
        val range = info.optString("dynamicRange", if (info.optBoolean("hdr")) "pq" else "unknown")
        if (range !in setOf("pq", "hlg", "dolby-vision")) return false
        val display = application.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return false
        val types = display.hdrCapabilities?.supportedHdrTypes ?: return false
        val wanted = when (range) { "hlg" -> android.view.Display.HdrCapabilities.HDR_TYPE_HLG; "dolby-vision" -> android.view.Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION; else -> android.view.Display.HdrCapabilities.HDR_TYPE_HDR10 }
        return wanted !in types
    }
    private fun tracks(info: JSONObject, key: String): List<TvSourceTrack> = info.optJSONArray(key)?.let { rows -> (0 until rows.length()).map { i ->
        val row = rows.getJSONObject(i); TvSourceTrack(row.getInt("index"), row.getString("codec"), row.optString("title").ifBlank { row.optString("language").ifBlank { "轨道 ${i+1}" } }, row.optString("language"), row.optBoolean("default"), row.optString("title"), row.optBoolean("forced"))
    } }.orEmpty()

    private fun sourceSubtitleKeys() = mutable.value.sourceText.associate { track ->
        track.index to tvSubtitleKey(track.codec, track.language, track.label, track.preferred, track.forced)
    }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun nativeSubtitleKey(identity: DecoderTrackIdentity) = tvSubtitleKey(
        (if (identity.mime == MimeTypes.APPLICATION_MEDIA3_CUES) identity.codecs else identity.mime).orEmpty(),
        identity.language, identity.label, identity.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0,
        identity.selectionFlags and C.SELECTION_FLAG_FORCED != 0,
    )
    private fun nativeSubtitleKeys() = player.state.value.subtitles.mapNotNull { track ->
        player.nativeSubtitleIdentity(track.id)?.let { track.id to nativeSubtitleKey(it) }
    }.toMap()
    private fun sourceSubtitleMatch(index: Int): TvSubtitleMatch? {
        val source = sourceSubtitleKeys()
        return source[index]?.let { matchUniqueTvSubtitle(it, source, nativeSubtitleKeys()) }
    }
    private fun nativeSubtitleMatch(id: Int): TvSubtitleMatch? {
        val native = nativeSubtitleKeys()
        return native[id]?.let { matchUniqueTvSubtitle(it, sourceSubtitleKeys(), native) }
    }

    private fun preferredSourceSubtitle() = preferredTvSourceSubtitle(mutable.value.sourceText)

    private fun restoredSubtitleIntent(restore: DecoderRestore?, external: ResourceRef?) = when (restore?.subtitleMode) {
        DecoderSubtitleMode.OFF -> SubtitleIntent.Off
        DecoderSubtitleMode.INTERNAL -> SubtitleIntent.Native(requireNotNull(restore.subtitle))
        DecoderSubtitleMode.EXTERNAL -> requireNotNull(external).let { asset ->
            val track = requireNotNull(restore.externalSubtitle)
            SubtitleIntent.External(asset, "external:${asset.mediaKey}", track.trackKey, track.sourceVersion)
        }
        else -> SubtitleIntent.Auto
    }

    private fun subtitleForPath(sdr: Boolean): SubtitleIntent {
        val intent = if (subtitleIntent == SubtitleIntent.Auto && window != null && mutable.value.selectedSourceSubtitle >= 0)
            SubtitleIntent.Source(mutable.value.selectedSourceSubtitle) else subtitleIntent
        if (!sdr || intent == SubtitleIntent.Off || intent is SubtitleIntent.External || intent is SubtitleIntent.Local) return intent
        if (intent is SubtitleIntent.Source) {
            check(mutable.value.sourceSubtitles) { "服务端未提供源字幕，已保留原播放路径" }
            return intent
        }
        val key = when (intent) {
            is SubtitleIntent.Native -> nativeSubtitleKey(intent.identity)
            SubtitleIntent.Auto -> player.nativeSubtitleIdentity(player.state.value.selectedSubtitle)?.let(::nativeSubtitleKey)
            else -> null
        } ?: return intent
        val match = matchUniqueTvSubtitle(key, sourceSubtitleKeys(), nativeSubtitleKeys())
        check(match != null && mutable.value.sourceSubtitles) { "当前字幕无法唯一匹配，已保留原生播放。请先选择源字幕或关闭字幕后重试" }
        return SubtitleIntent.Source(match.sourceIndex)
    }

    private fun subtitleRestore(snapshot: DecoderRestore, intent: SubtitleIntent): DecoderRestore = when (intent) {
        SubtitleIntent.Auto -> snapshot.copy(subtitleMode = DecoderSubtitleMode.AUTO, subtitle = null, externalSubtitle = null)
        is SubtitleIntent.Native -> snapshot.copy(subtitleMode = DecoderSubtitleMode.INTERNAL, subtitle = intent.identity, externalSubtitle = null)
        // The controller restores semantic source/external selections itself;
        // the decoder must not reselect a different old imported subtitle.
        else -> snapshot.copy(subtitleMode = DecoderSubtitleMode.OFF, subtitle = null, externalSubtitle = null)
    }

    private suspend fun prepareWindow(owner: SessionContext, file: ResourceRef, identity: String, startMs: Long, expected: Long): Window {
        val request = JSONObject().put("path", file.path).put("wirePath", file.wirePath).put("quality", "1080p")
            .put("format", "hls").put("startSeconds", startMs / 1000.0).put("windowSeconds", 120)
            .put("sessionId", "tv-${owner.owner}-$expected")
        mutable.value.selectedSourceAudio?.let { request.put("audioStreamIndex", it) }
        var response = owner.api.action("POST", "/api/media/hls", request)
        val id = response.getString("id")
        withTimeout(120_000) {
            while (response.getString("state") !in setOf("streamable", "completed")) {
                check(response.getString("state") !in setOf("failed", "canceled")) { "SDR 兼容准备失败：${response.optString("error")}" }
                check(accepts(owner, expected)) { "播放来源已切换" }
                delay(500)
                response = owner.api.request("GET", "/api/media/hls/$id")
            }
        }
        check(accepts(owner, expected)) { "播放来源已切换" }
        check(response.getString("identity") == identity) { "兼容流的源文件版本已变化，请重新打开视频" }
        check(response.optString("outputDynamicRange") == "sdr") {
            when (response.optString("outputDynamicRange")) {
                "unknown" -> "兼容流的色彩信息不完整，无法确认 SDR 输出，请使用原生播放"
                "" -> "服务端未提供输出色彩信息，请更新服务端或使用原生播放"
                else -> "兼容流未转换为 SDR，请使用原生播放或重试"
            }
        }
        check(mutable.value.info?.optBoolean("hdr") != true || response.optBoolean("hdrToneMapped")) { "服务端没有确认 HDR 色调映射，已保留原播放路径" }
        val lease = owner.api.hlsLease(id)
        if (!accepts(owner, expected)) { lease.release(); error("播放来源已切换") }
        leases += lease
        return Window(lease, (response.optDouble("startSeconds", startMs / 1000.0) * 1000).toLong(), (response.getDouble("durationSeconds") * 1000).toLong(),id)
    }

    private fun retryFilePlayback(owner: SessionContext, expected: Long, checkpoint: TvRetryCheckpoint) {
        val source = binding?.takeIf { it.epoch == expected && it.owner === owner } ?: return
        val live = player.decoderRestoreSnapshot()?.let(checkpoint::resume) ?: return
        val state = mutable.value
        val intent = if (subtitleJob?.isActive == true) subtitleFallbackIntent else subtitleIntent
        val restart = FileRestart(source.identity, live, intent, state.compatible, state.selectedSourceAudio)
        openMedia(source.file, state.queue?.items ?: listOf(source.file), requested = null, restart = restart)
    }

    private fun startWatcher(owner: SessionContext, expected: Long) {
        watcher?.cancel()
        watcher = scope.launch {
            val checkpoint = TvRetryCheckpoint()
            player.state.collect { value ->
                if (!accepts(owner, expected) || value.mediaGeneration != player.state.value.mediaGeneration) return@collect
                cache.observe(value, binding?.durationMs ?: mutable.value.sourceDurationMs)
                binding?.takeIf { it.durationMs <= 0 && window == null && value.durationMs > 0 }?.let { source ->
                    source.durationMs = value.durationMs
                    mutable.update { it.copy(sourceDurationMs = value.durationMs) }
                }
                if (value.canSavePosition) {
                    val position = sourcePosition()
                    checkpoint.observe(value, position, player::decoderRestoreSnapshot)
                    if (mutable.value.firstConfirmedPositionMs == null) {
                        mutable.update { it.copy(firstConfirmedPositionMs = position) }
                        // The initial handoff no longer owns playback or queue selection.
                        retryRequest = TvPlaybackRetry(owner, expected) {
                            retryFilePlayback(owner, expected, checkpoint)
                        }
                    }
                }
                if (value.canSavePosition && SystemClock.elapsedRealtime() - lastSaveAt >= 10_000) saveProgress()
                if (window == null && !switchInProgress && value.nativeSubtitleNeedsSource && subtitleJob?.isActive != true && mutable.value.sourceSubtitles) {
                    val key = value.mediaGeneration to value.selectedSubtitle
                    nativeSubtitleMatch(value.selectedSubtitle)?.let { match ->
                        if (nativeSubtitleRecovery != key) {
                            nativeSubtitleRecovery = key
                            selectSourceSubtitle(match.sourceIndex)
                        }
                    }
                }
                if (window == null && !switchInProgress && subtitleJob?.isActive != true && value.pendingSubtitle == null) {
                    nativeSubtitleMatch(value.selectedSubtitle)?.let { match ->
                        if (mutable.value.selectedSourceSubtitle != match.sourceIndex)
                            mutable.update { it.copy(selectedSourceSubtitle = match.sourceIndex) }
                    }
                    if (value.selectedSubtitle == -1 && mutable.value.selectedSourceSubtitle != -1)
                        mutable.update { it.copy(selectedSourceSubtitle = -1) }
                }
                if (window == null && !switchInProgress && pendingNativeAudio == null && value.pendingAudio == null && (value.firstFrameRendered || value.playing) && value.audio.count { it.id >= 0 } == mutable.value.sourceAudio.size) {
                    val native = value.audio.filter { it.id >= 0 }
                    val ordinal = native.indexOfFirst { it.id == value.selectedAudio }
                    val selected = mutable.value.sourceAudio.getOrNull(ordinal)?.index
                    if (selected != mutable.value.selectedSourceAudio || mutable.value.sourceAudioOff != (value.selectedAudio == -1))
                        mutable.update { it.copy(selectedSourceAudio = selected, sourceAudioOff = value.selectedAudio == -1) }
                }
                if (window == null && pendingNativeAudio != null && value.audio.count { it.id >= 0 } == mutable.value.sourceAudio.size) {
                    val ordinal = mutable.value.sourceAudio.indexOfFirst { it.index == pendingNativeAudio }
                    pendingNativeAudio = null
                    value.audio.filter { it.id >= 0 }.getOrNull(ordinal)?.let { player.audio(it.id) }
                }
                if (window == null && pendingNativeAudio != null && value.firstFrameRendered && value.audio.count { it.id >= 0 } != mutable.value.sourceAudio.size) {
                    pendingNativeAudio = null
                    player.audio(-1)
                    mutable.update { it.copy(sourceAudioOff = true, notice = "原音轨无法确认，已关闭音轨，请重新选择") }
                }
                val currentWindow = window
                if (!switchInProgress && currentWindow != null && currentWindow.startMs + currentWindow.durationMs < mutable.value.sourceDurationMs - 1000) {
                    if (value.positionMs >= currentWindow.durationMs - 20_000 && prefetch == null) {
                        val source = binding ?: return@collect
                        prefetch = scope.async { prepareWindow(owner, source.file, source.identity, currentWindow.startMs + currentWindow.durationMs, expected) }
                    }
                    if (value.ended) advanceWindow(owner, expected)
                }
                if (value.error != null && mutable.value.sdrAvailable && mutable.value.mode == TvHdrMode.AUTO && !mutable.value.compatible && !autoFallback && mutable.value.file?.mediaKind() == MediaKind.VIDEO) {
                    autoFallback = true
                    mutable.update { it.copy(notice = "原生播放失败，正在尝试 SDR 兼容") }
                    switchMode(TvHdrMode.AUTO, forceSdr = true)
                }
            }
        }
    }

    private fun advanceWindow(owner: SessionContext, expected: Long) {
        if (switchInProgress) return
        switchInProgress = true
        val transition = ++presentationRevision
        mutable.update { it.copy(busy = true) }
        operation = scope.launch(cache.request()) {
            try {
                val old = requireNotNull(window)
                val source = requireNotNull(binding)
                val next = prefetch?.await() ?: prepareWindow(owner, source.file, source.identity, old.startMs + old.durationMs, expected)
                if (!accepts(owner, expected) || transition != presentationRevision) { next.lease.release(); return@launch }
                val dataSource = videoDataSource(next.lease, next)
                if (!accepts(owner, expected) || transition != presentationRevision) { next.lease.release(); return@launch }
                val rate = player.state.value.rate; val delay = player.state.value.subtitleDelayMs
                val autoplay=player.playWhenReady;val volume=player.state.value.volume
                ++subtitleRevision; subtitleJob?.cancel(); subtitleJob = null
                pendingLocal = null
                player.open(next.lease.url,autoplay=autoplay,videoDecodePolicy = playbackPreferences.videoDecodePolicy.value,dataSourceFactory=dataSource)
                if (subtitleIntent is SubtitleIntent.Local) player.subtitle(-1)
                player.volume(volume)
                player.subtitleSourceOffset(next.startMs); player.rate(rate); player.subtitleDelay(delay)
                player.textSubtitleAppearance(subtitleAppearance.value)
                if (mutable.value.sourceAudioOff) player.audio(-1)
                window = next; playbackLease = next.lease; prefetch = null
                mutable.update { it.copy(sourceOffsetMs = next.startMs, busy = false, selectedSourceSubtitle = -1) }
                old.lease.release(); restoreSubtitleSafely()
            } catch (error: Exception) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (accepts(owner, expected) && transition == presentationRevision)
                    mutable.update { it.copy(busy = false, error = "下一段兼容播放准备失败，可重试或切回原生播放") }
            } finally { if (transition == presentationRevision) switchInProgress = false }
        }
    }

    private fun startSdrGlFallback(failedEpoch: Long): Boolean {
        val currentState = mutable.value
        val activeGeneration = player.state.value.mediaGeneration
        if (activeGeneration != failedEpoch || currentState.file?.mediaKind() != MediaKind.VIDEO) return false
        val url = catalogLease?.url ?: playbackLease?.url ?: localDownload?.let { tvDownloadPlaybackUri(it.localUri) } ?: return false
        val restore = player.decoderRestoreSnapshot() ?: return false
        val expected = epoch
        val transition = ++presentationRevision
        switchInProgress = true
        scope.launch {
            try {
                if (epoch != expected || transition != presentationRevision) return@launch
                player.openRestoring(
                    url,
                    subtitleRestore(restore, subtitleIntent),
                    autoplay = restore.wantsPlay,
                    videoDecodePolicy = playbackPreferences.videoDecodePolicy.value,
                    dataSourceFactory = null,
                    requestSdr = true,
                    sdrUseGl = true,
                )
                mutable.update { it.copy(mode = TvHdrMode.SDR, compatible = true, busy = false, notice = "已切换为兼容 SDR 输出") }
            } catch (_: Exception) {
                if (epoch == expected && transition == presentationRevision) {
                    player.reportSdrToneMappingFailure("当前设备不支持 SDR 兼容模式")
                    mutable.update { it.copy(compatible = false, busy = false, notice = "当前设备不支持 SDR 兼容模式") }
                }
            } finally {
                if (transition == presentationRevision) switchInProgress = false
            }
        }
        return true
    }

    fun switchMode(mode: TvHdrMode, forceSdr: Boolean = false, targetMs: Long? = null) {
        val currentMedia = mutable.value
        if (!currentMedia.fileSource) {
            // Non-file playback (catalog, UGreen, offline download) uses on-device SDR tone mapping on the live lease.
            val currentFile = currentMedia.file ?: return
            if (currentFile.mediaKind() != MediaKind.VIDEO) return
            val url = catalogLease?.url ?: playbackLease?.url ?: localDownload?.let { tvDownloadPlaybackUri(it.localUri) }
            if (url == null) {
                mutable.update { it.copy(notice = "当前视频尚未准备好，请稍后重试") }
                return
            }
            val expected = epoch
            val useSdr = forceSdr || mode == TvHdrMode.SDR
            val restore = player.decoderRestoreSnapshot() ?: DecoderRestore(
                targetMs ?: player.state.value.positionMs.coerceAtLeast(0L),
                player.wantsPlay, player.state.value.rate, player.state.value.volume,
                null, false, DecoderSubtitleMode.AUTO, null, null, emptyMap(), 0L,
            )
            val transition = ++presentationRevision
            switchInProgress = true
            mutable.update { it.copy(busy = true, error = null) }
            scope.launch {
                try {
                    if (epoch != expected || transition != presentationRevision) return@launch
                    val nextRestore = if (targetMs != null) restore.copy(positionMs = targetMs) else restore
                    player.openRestoring(
                        url,
                        subtitleRestore(nextRestore, subtitleIntent),
                        autoplay = nextRestore.wantsPlay,
                        videoDecodePolicy = playbackPreferences.videoDecodePolicy.value,
                        dataSourceFactory = null,
                        requestSdr = useSdr,
                        sdrUseGl = false,
                    )
                    mutable.update { it.copy(mode = mode, compatible = useSdr, busy = false, notice = if (useSdr) "已开启 SDR 兼容模式" else "已切回原画 / 自动 HDR") }
                    prefs.edit().putString("hdr_mode", mode.name).apply()
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (epoch == expected && transition == presentationRevision) {
                        mutable.update { it.copy(busy = false, error = "切换失败，请重试") }
                    }
                } finally {
                    if (transition == presentationRevision) switchInProgress = false
                }
            }
            return
        }
        val source = binding
        if (source == null) {
            val previous = mutable.value
            val file = previous.file ?: return
            mutable.update { it.copy(mode = mode) }
            open(file, previous.queue?.items ?: listOf(file))
            return
        }
        if (source.epoch != epoch || current() !== source.owner) {
            mutable.update { it.copy(notice = "当前视频尚未准备好，请稍后重试") }; return
        }
        val expected = epoch
        val previous = mutable.value
        val native = player.decoderRestoreSnapshot()
        val position = targetMs ?: sourcePosition()
        val wantsPlay = native?.wantsPlay ?: true
        val useSdr = forceSdr || mode == TvHdrMode.SDR || mode == TvHdrMode.AUTO && previous.sdrAvailable && previous.info?.let(::definitelyUnsupportedHdr) == true
        if ((forceSdr || mode == TvHdrMode.SDR) && !previous.sdrAvailable) {
            mutable.update { it.copy(notice = "当前服务端不支持 SDR 兼容，请选择原生播放") }
            return
        }
        try { subtitleForPath(useSdr) } catch (error: IllegalStateException) {
            mutable.update { it.copy(subtitleError = error.message) }; return
        }
        operation?.cancel(); prefetch?.cancel(); prefetch = null
        val oldLease = playbackLease
        val oldWindow = window
        val transition = ++presentationRevision
        switchInProgress = true
        requestedPresentation = mode to useSdr
        mutable.update { it.copy(busy = true, error = null) }
        operation = scope.launch(cache.request()) {
            var candidate: PreviewLease? = null
            var openAttempted = false
            var committed = false
            try {
                val prepared = if (useSdr) prepareWindow(source.owner, source.file, source.identity, position, expected) else null
                candidate = prepared?.lease ?: originalLease(source.owner, source.file)
                if (!accepts(source.owner, expected) || transition != presentationRevision) { candidate.release(); return@launch }
                saveProgress()
                val dataSource=videoDataSource(candidate,prepared)
                if (!accepts(source.owner, expected) || transition != presentationRevision) { candidate.release(); candidate = null; return@launch }
                val carry = player.decoderRestoreSnapshot() ?: native
                val carryPosition = targetMs ?: sourcePosition()
                val localPosition = prepared?.let { SourceTimeline(source.durationMs, it.startMs, it.durationMs).toLocal(carryPosition)
                    ?: error("准备期间播放位置已移出片段，请重试") } ?: carryPosition
                val autoplay = player.wantsPlay
                val nextSubtitle = subtitleForPath(useSdr)
                ++subtitleRevision; subtitleJob?.cancel(); subtitleJob = null
                pendingLocal = null
                openAttempted = true
                if (!useSdr && carry != null && !previous.compatible) player.openRestoring(candidate.url, subtitleRestore(carry.copy(positionMs = carryPosition), nextSubtitle), autoplay, playbackPreferences.videoDecodePolicy.value,dataSource)
                else player.open(candidate.url, localPosition, autoplay, playbackPreferences.videoDecodePolicy.value,dataSource)
                if (nextSubtitle is SubtitleIntent.Local) player.subtitle(-1)
                player.subtitleSourceOffset(prepared?.startMs ?: 0)
                if (carry != null) { player.rate(carry.baseRate); player.volume(carry.volume); player.subtitleDelay(carry.subtitleDelayMs) }
                player.textSubtitleAppearance(subtitleAppearance.value)
                if (previous.sourceAudioOff) player.audio(-1)
                window = prepared; playbackLease = candidate; candidate = null
                subtitleIntent = nextSubtitle
                committed = true
                if (!useSdr && previous.compatible) pendingNativeAudio = previous.selectedSourceAudio
                mutable.update { it.copy(mode = mode, compatible = useSdr, sourceOffsetMs = prepared?.startMs ?: 0, busy = false, selectedSourceSubtitle = -1) }
                prefs.edit().putString("hdr_mode", mode.name).apply()
                oldLease?.release(); restoreSubtitleSafely()
            } catch (error: Exception) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (accepts(source.owner, expected) && transition == presentationRevision) {
                    if (committed) mutable.update { it.copy(busy = false, notice = "新播放路径已打开，旧资源清理暂未完成") }
                    else if (openAttempted && oldLease != null && native != null) {
                        try {
                            player.openRestoring(oldLease.url, subtitleRestore(native, subtitleIntent), native.wantsPlay, playbackPreferences.videoDecodePolicy.value,videoDataSource(oldLease,oldWindow))
                            player.subtitleSourceOffset(oldWindow?.startMs ?: 0)
                            mutable.value = previous.copy(busy = false, notice = "切换失败，已恢复原播放路径")
                            restoreSubtitleSafely()
                        } catch (restoreError: Exception) {
                            if (restoreError is CancellationException && restoreError !is TimeoutCancellationException) throw restoreError
                            mutable.value = previous.copy(busy = false, error = "切换和恢复均未完成，请重试播放")
                        }
                    } else mutable.value = previous.copy(busy = false, error = "切换未完成，已保留原播放路径：${error.message}")
                }
            } finally { candidate?.release(); if (transition == presentationRevision) { switchInProgress = false; requestedPresentation = null } }
        }
    }

    private suspend fun videoDataSource(lease:PreviewLease,window:Window?):androidx.media3.datasource.DataSource.Factory? {
        val source=binding?:return null
        if(source.file.mediaKind()!=MediaKind.VIDEO)return null
        return cache.prepare(source.owner.account.key,source.identity,source.file.wirePath,lease.url,
            mutable.value.info?.optLong("size",source.file.size)?:source.file.size,window?.id,window?.startMs?:0,
            window?.durationMs?:source.durationMs,ready={player.state.value.firstFrameRendered},playbackPosition={player.state.value.positionMs})
    }

    fun sourcePosition(): Long {
        val duration = binding?.durationMs ?: mutable.value.sourceDurationMs
        val active = window
        return SourceTimeline(duration, active?.startMs ?: 0, active?.durationMs ?: duration).toSource(player.state.value.positionMs)
    }
    private fun updateNativeDuration(snapshot: PlayerState) {
        val state = mutable.value
        val duration = snapshot.durationMs.takeIf { it > 0 } ?: state.sourceDurationMs
        val position = state.firstConfirmedPositionMs ?: snapshot.positionMs.takeIf { snapshot.canSavePosition }
        if (duration != state.sourceDurationMs || position != state.firstConfirmedPositionMs)
            mutable.update { it.copy(sourceDurationMs = duration, firstConfirmedPositionMs = position) }
    }

    private fun ownsActivePlayback(): Boolean {
        val state = mutable.value
        val owner = current()
        if (state.mediaEpoch != epoch || retryRequest?.matches(owner, epoch) != true) return false
        return when {
            state.downloadSource -> localDownload != null
            state.ugreenSource -> playbackLease != null && owner != null
            state.catalogSource -> catalogLease != null && owner != null &&
                catalogSelection?.repository?.scope?.matchesTvSession(owner) == true
            else -> binding?.let { it.epoch == epoch && it.owner === owner } == true
        }
    }

    val canSeek: Boolean get() = ownsActivePlayback() && mutable.value.sourceDurationMs > 0 &&
        player.state.value.seekable && player.state.value.durationMs > 0

    fun seek(positionMs: Long, previewed: Boolean = false) {
        if (!canSeek) { mutable.update { it.copy(notice = "视频尚未准备好，请稍后调整进度") }; return }
        val target = positionMs.coerceIn(0, mutable.value.sourceDurationMs.coerceAtLeast(0))
        if (!previewed) seekEvents.tryEmit(epoch to TvSeekCue(sourcePosition(), target))
        if (switchInProgress && mutable.value.busy) {
            val requested = requestedPresentation ?: (mutable.value.mode to mutable.value.compatible)
            switchMode(requested.first, forceSdr = requested.second, targetMs = target)
            return
        }
        val activeWindow = window
        val local = SourceTimeline(mutable.value.sourceDurationMs, activeWindow?.startMs ?: 0, activeWindow?.durationMs ?: mutable.value.sourceDurationMs).toLocal(target)
        if (local != null && (activeWindow == null || local <= player.state.value.durationMs)) {
            val before = player.state.value
            player.seek(local)
            cache.seek(local, before.positionMs until before.bufferedPositionMs)
        } else switchMode(mutable.value.mode, forceSdr = true, targetMs = target)
    }
    fun seekBy(deltaMs: Long) = seek(sourcePosition() + deltaMs)
    fun selectAudio(id: Int) {
        pendingNativeAudio = null
        player.audio(id)
        mutable.update { it.copy(sourceAudioOff = id == -1) }
        val native = player.state.value.audio.filter { it.id >= 0 }
        val source = mutable.value.sourceAudio
        if (native.size == source.size) {
            val ordinal = native.indexOfFirst { it.id == id }
            mutable.update { it.copy(selectedSourceAudio = source.getOrNull(ordinal)?.index) }
        }
    }
    fun selectSourceAudio(index: Int) {
        pendingNativeAudio = null
        mutable.update { it.copy(selectedSourceAudio = index.takeIf { value -> value >= 0 }, sourceAudioOff = index < 0) }
        if (index < 0) player.audio(-1) else if (window != null) switchMode(mutable.value.mode, forceSdr = true)
    }
    fun subtitlesOff() = selectSubtitleIntent(SubtitleIntent.Off)
    fun selectPlayerSubtitle(id: Int) {
        if (id == -1) { subtitlesOff(); return }
        if (!ownsActivePlayback() || mutable.value.busy) {
            mutable.update { it.copy(subtitleError = "字幕尚未准备好，请稍后重试") }; return
        }
        val native = player.nativeSubtitleIdentity(id)
        if (native != null) { selectSubtitleIntent(SubtitleIntent.Native(native)); return }
        val imported = player.importedSubtitleIdentity(id)
        val source = mutable.value.sourceText.firstOrNull { imported?.sourceKey == "source:${binding?.identity}:${it.index}" }
        when {
            source != null -> selectSubtitleIntent(SubtitleIntent.Source(source.index))
            imported != null && externalRefs[imported.sourceKey] != null -> {
                val reference = externalRefs.getValue(imported.sourceKey)
                selectSubtitleIntent(SubtitleIntent.External(reference.file, imported.sourceKey, imported.trackKey, imported.sourceVersion, reference.resourceVersion))
            }
            imported != null && localRefs[imported.sourceKey] != null -> {
                val node = localRefs.getValue(imported.sourceKey)
                selectSubtitleIntent(SubtitleIntent.Local(node, imported.sourceKey, imported.trackKey, imported.sourceVersion))
            }
            else -> mutable.update { it.copy(subtitleError = "字幕轨道已变化或不受支持，请重新选择") }
        }
    }

    private suspend fun selectSubtitleAndWait(id: Int, expected: Long, selection: Long, generation: Long) {
        val previous = player.state.value.selectedSubtitle
        // Native tracks also exist on non-file playback. Validate the media owner,
        // not a directory binding which those sources must never acquire.
        fun selectionCurrent() = ownsActivePlayback() && expected == epoch &&
            selection == subtitleRevision && generation == player.state.value.mediaGeneration
        if (!selectionCurrent()) throw CancellationException("Subtitle selection changed")
        player.subtitle(id)
        try {
            val actual = withTimeout(6_000) {
                player.state.first { it.mediaGeneration != generation || it.error != null ||
                    it.pendingSubtitle == null && (it.selectedSubtitle == id || it.operationError != null) }
            }
            if (!selectionCurrent()) throw CancellationException("Subtitle selection changed")
            check(actual.pendingSubtitle == null && actual.selectedSubtitle == id) { actual.operationError ?: "字幕切换未确认" }
        } catch (error: Exception) {
            if (selectionCurrent() && (previous == -1 || player.state.value.subtitles.any { it.id == previous })) player.subtitle(previous)
            throw error
        }
    }

    fun selectSourceSubtitle(index: Int) = selectSubtitleIntent(SubtitleIntent.Source(index))

    private fun selectSubtitleIntent(intent: SubtitleIntent, result: CompletableDeferred<Boolean>? = null) {
        if (intent == subtitleIntent && subtitleJob?.isActive == true && result == null &&
            pendingRemoteSubtitleRevision != subtitleRevision) return
        val selection = ++subtitleRevision
        val expected = epoch
        val generation = player.state.value.mediaGeneration
        val previous = if (subtitleJob?.isActive == true) subtitleFallbackIntent else subtitleIntent
        val previousSource = if (subtitleJob?.isActive == true) subtitleFallbackSource else mutable.value.selectedSourceSubtitle
        subtitleFallbackIntent = previous; subtitleFallbackSource = previousSource
        pendingLocal = intent as? SubtitleIntent.Local
        // A local candidate does not become the restore intent until it is accepted.
        subtitleIntent = if (pendingLocal != null) previous else intent
        mutable.update { it.copy(subtitleError = null, subtitleNotice = null, subtitleLoading = intent != SubtitleIntent.Off, subtitleLoadDetail = null) }
        subtitleJob?.cancel(); subtitleJob = null
        if (intent == SubtitleIntent.Off) {
            player.subtitle(-1)
            mutable.update { it.copy(selectedSourceSubtitle = -1, subtitleLoading = false) }
            return
        }
        subtitleJob = scope.launch {
            var applied = false
            try {
                restoreSubtitle(intent)
                if (selection == subtitleRevision && expected == epoch) {
                    subtitleFallbackIntent = subtitleIntent; subtitleFallbackSource = mutable.value.selectedSourceSubtitle
                    applied = true
                }
            }
            catch (error: Exception) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (selection == subtitleRevision && expected == epoch) {
                    subtitleIntent = previous
                    mutable.update { it.copy(selectedSourceSubtitle = previousSource, subtitleError = if (error is TimeoutCancellationException) "字幕加载超时，可重试" else "字幕加载失败，可重试：${error.message}") }
                }
            }
            finally {
                if (selection == subtitleRevision && expected == epoch) {
                    pendingLocal = null
                    player.finishDecoderRestore(generation, emptyList())
                    mutable.update { it.copy(subtitleLoading = false) }
                }
                result?.complete(applied)
            }
        }.also { job -> if (result != null) job.invokeOnCompletion { result.complete(false) } }
    }

    private suspend fun restoreSubtitle(intent: SubtitleIntent = subtitleIntent) {
        when (intent) {
            SubtitleIntent.Off -> { player.subtitle(-1); mutable.update { it.copy(selectedSourceSubtitle = -1) } }
            SubtitleIntent.Auto -> if (window != null && mutable.value.sourceSubtitles) {
                preferredSourceSubtitle()?.let { importSourceSubtitle(it.index) }
            }
            is SubtitleIntent.Source -> importSourceSubtitle(intent.index)
            is SubtitleIntent.External -> importExternal(intent)
            is SubtitleIntent.Local -> importLocalSubtitle(intent)
            is SubtitleIntent.Native -> {
                val generation = player.state.value.mediaGeneration
                val selection = subtitleRevision
                val expected = epoch
                withTimeoutOrNull(4_000) {
                    player.state.first { it.mediaGeneration != generation || it.subtitles.any { row -> row.id >= 0 } || it.firstFrameRendered || it.error != null }
                }
                if (generation != player.state.value.mediaGeneration || selection != subtitleRevision || expected != epoch)
                    throw CancellationException("Subtitle selection changed")
                val matches = player.state.value.subtitles.filter { player.nativeSubtitleIdentity(it.id) == intent.identity }
                check(matches.size == 1) { "原字幕轨道缺失或无法唯一匹配，请重新选择" }
                selectSubtitleAndWait(matches.single().id, expected, selection, generation)
                mutable.update { it.copy(selectedSourceSubtitle = nativeSubtitleMatch(matches.single().id)?.sourceIndex ?: -1, subtitleError = null) }
            }
        }
    }
    private suspend fun restoreSubtitleSafely() {
        val expected = epoch
        val selection = subtitleRevision
        val generation = player.state.value.mediaGeneration
        mutable.update { it.copy(subtitleLoading = subtitleIntent != SubtitleIntent.Off, subtitleLoadDetail = null) }
        try {
            restoreSubtitle()
            player.finishDecoderRestore(player.state.value.mediaGeneration, emptyList())
        } catch (error: Exception) {
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            if (epoch == expected && selection == subtitleRevision && generation == player.state.value.mediaGeneration) {
                mutable.update { it.copy(subtitleError = "播放路径已切换，字幕未能恢复，可重新选择") }
                player.finishDecoderRestore(player.state.value.mediaGeneration, listOf("字幕未能恢复，请重新选择"))
            }
        }
        finally { if (expected == epoch && selection == subtitleRevision) mutable.update { it.copy(subtitleLoading = false) } }
    }

    /** Cancellation revokes the broker lease while a blocking reader is still
     * unwinding. Waiting for the reader before revocation can otherwise make
     * close/switch wait for the network timeout. Completed imports may retain
     * their lease under the controller's ordinary lifetime owner. */
    private suspend fun <T> readAsset(lease: PreviewLease, retain: Boolean = false, read: suspend () -> T): T = coroutineScope {
        val retained = AtomicBoolean(false)
        val selection = subtitleRevision
        val guard = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try { subtitleChanges.first { it != selection } }
            finally { if (!retained.get()) withContext(NonCancellable) { lease.release() } }
        }
        try { read().also { retained.set(retain) } }
        finally { guard.cancelAndJoin() }
    }
    private suspend fun importSourceSubtitle(index: Int) {
        val source = binding ?: return
        val expected = epoch
        val selection = subtitleRevision
        val generation = player.state.value.mediaGeneration
        fun checkCurrent() {
            if (!accepts(source.owner, expected) || subtitleRevision != selection || player.state.value.mediaGeneration != generation)
                throw CancellationException("Subtitle selection changed")
        }
        if (!accepts(source.owner, expected) || source.epoch != expected) return
        val track = mutable.value.sourceText.firstOrNull { it.index == index } ?: error("字幕轨道已变化")
        val sourceKey = "source:${source.identity}:$index"
        val ext = when (track.codec) { "ass", "ssa" -> "ass"; "hdmv_pgs_subtitle" -> "sup"; "subrip" -> "srt"; else -> "vtt" }
        if (player.selectImportedSubtitle(sourceKey)) {
            if (ext == "ass") loadFonts(source, expected, selection)
            mutable.update { it.copy(selectedSourceSubtitle = index, subtitleError = null) }
            return
        }
        if (window == null) {
            withTimeoutOrNull(4_000) {
                player.state.first { it.mediaGeneration != generation || it.subtitles.any { value -> value.id >= 0 } || it.firstFrameRendered || it.error != null }
            }
            checkCurrent()
            sourceSubtitleMatch(index)?.takeIf { player.nativeSubtitleCovered(it.nativeId) }?.let { match ->
                selectSubtitleAndWait(match.nativeId, expected, selection, generation)
                checkCurrent()
                mutable.update { it.copy(selectedSourceSubtitle = index, subtitleError = null) }
                return
            }
        }
        if (ext == "ass") {
            coroutineScope {
                var prepared: SourceSubtitleAssets.Lease? = null
                val progressive = mutable.value.sourceASSStreaming
                fun showDetail(message: String?) {
                    checkCurrent()
                    mutable.update { it.copy(subtitleLoadDetail = message) }
                }
                if (progressive) showDetail("正在等待字幕数据…")
                val endpoint = "/api/subtitle${source.file.wirePath}?streamIndex=$index&format=source&identity=${encode(source.identity)}"
                val download = async {
                    (if (progressive) sourceAssStream(source, sourceKey, "$endpoint&stream=1")
                    else sourceAsset(source, sourceKey, endpoint, EXTERNAL_TEXT_BYTES_LIMIT)).also { prepared = it }
                }
                val fonts = async { loadFonts(source, expected, selection) }
                var observer: Job? = null
                try {
                    val asset = download.await()
                    if (progressive) observer = launch {
                        // The writer can report every chunk. Keep UI and WSS
                        // updates independent of that I/O cadence.
                        while (isActive) {
                            val progress = asset.progress.value
                            if (progress.failure != null) break
                            showDetail(when {
                                !progress.complete && progress.bytes == 0L -> "正在等待字幕数据…"
                                !progress.complete -> "已接收字幕 ${tvSize(progress.bytes)}"
                                !fonts.isCompleted -> "正在准备字幕字体…"
                                else -> "正在准备字幕画面…"
                            })
                            delay(500)
                        }
                    }
                    // Source bytes keep arriving while fonts are prepared. A
                    // preview must not flash with a substitute font first.
                    fonts.await()
                    withTimeout(15_000) { while (!player.canAddExternalSubtitle) delay(100) }
                    checkCurrent()
                    val imported = if (progressive) player.importAssStream(asset, "${track.title}.ass", sourceKey) {
                        checkCurrent()
                        mutable.update { it.copy(selectedSourceSubtitle = index, subtitleError = null) }
                    } else player.importSubtitle(android.net.Uri.fromFile(asset.file).toString(), "${track.title}.ass", sourceKey, true)
                    check(imported) { player.state.value.operationError ?: "字幕未能完整载入" }
                    checkCurrent()
                    subtitleFallbackIntent = subtitleIntent; subtitleFallbackSource = index
                    mutable.update { it.copy(selectedSourceSubtitle = index, subtitleError = null) }
                } finally {
                    withContext(NonCancellable) {
                        observer?.cancelAndJoin()
                        if (progressive && expected == epoch && selection == subtitleRevision &&
                            player.state.value.mediaGeneration == generation) {
                            mutable.update { it.copy(subtitleLoadDetail = null) }
                        }
                        download.cancelAndJoin()
                        fonts.cancelAndJoin()
                        withContext(Dispatchers.IO) { prepared?.close() }
                    }
                }
            }
            return
        }
        val progressive = ext == "sup" && mutable.value.sourcePGSStreaming
        val endpoint = "/api/subtitle${source.file.wirePath}?streamIndex=$index&format=source&identity=${encode(source.identity)}" + if (progressive) "&stream=1" else ""
        val lease = source.owner.api.assetLease(endpoint)
        try {
            readAsset(lease, retain = true) {
                checkCurrent()
                withTimeout(15_000) { while (!player.canAddExternalSubtitle) delay(100) }
                checkCurrent()
                val imported = if (progressive) player.importPgsStream(lease.url, "${track.title}.$ext", sourceKey, source.identity) {
                    checkCurrent()
                    mutable.update { it.copy(selectedSourceSubtitle = index, subtitleError = null, subtitleLoading = false) }
                } else player.importSubtitle(lease.url, "${track.title}.$ext", sourceKey, true)
                check(imported) { player.state.value.operationError ?: "字幕未能完整载入" }
                checkCurrent()
                leases += lease; mutable.update { it.copy(selectedSourceSubtitle = index, subtitleError = null) }
            }
        } catch (error: Exception) { lease.release(); checkCurrent(); throw error }
    }
    private suspend fun sourceAsset(source: Binding, key: String, endpoint: String, limit: Long): SourceSubtitleAssets.Lease {
        if (!accepts(source.owner, source.epoch)) throw CancellationException("Media source changed")
        return source.subtitleAssets.acquire(key, limit) {
            val lease = source.owner.api.assetLease(endpoint)
            var prepared: java.io.File? = null
            try {
                try { prepared = SourceSubtitleAsset.download(application.cacheDir, lease.url, limit) }
                finally { withContext(NonCancellable) { lease.release() } }
                currentCoroutineContext().ensureActive()
                checkNotNull(prepared).also { prepared = null }
            } finally { withContext(NonCancellable + Dispatchers.IO) { prepared?.delete() } }
        }
    }
    private suspend fun sourceAssStream(source: Binding, key: String, endpoint: String): SourceSubtitleAssets.Lease {
        if (!accepts(source.owner, source.epoch)) throw CancellationException("Media source changed")
        return source.subtitleAssets.acquireGrowing(key, EXTERNAL_TEXT_BYTES_LIMIT) { writer ->
            val lease = source.owner.api.assetLease(endpoint)
            try { ProgressiveAssSource.download(application.cacheDir, lease.url, source.identity, writer) }
            finally { withContext(NonCancellable) { lease.release() } }
        }
    }
    private suspend fun loadFonts(source: Binding, expected: Long, selection: Long) {
        val fonts = mutable.value.info?.optJSONArray("attachments") ?: return
        val generation = player.state.value.mediaGeneration
        if (fontGeneration != generation) { nativeFontKeys.clear(); fontGeneration = generation }
        fun checkCurrent() {
            if (!accepts(source.owner, expected) || selection != subtitleRevision || player.state.value.mediaGeneration != generation)
                throw CancellationException("Subtitle selection changed")
        }
        checkCurrent()
        val pending = (0 until minOf(fonts.length(), 64)).map { fonts.getJSONObject(it) }
            .distinctBy { it.getString("id") }.filterNot { it.getString("id") in nativeFontKeys }
        val complete = SourceSubtitleFonts.loadPrepared(pending.map { SourceSubtitleFont(it.getString("id"), it.getString("name")) },
            prepare = { font ->
                checkCurrent()
                sourceAsset(source, "font:${font.id}", "/api/media/attachments/${font.id}?${sourceQuery(source.file)}&identity=${encode(source.identity)}",
                    SUBTITLE_FONT_BYTES_LIMIT.toLong())
            },
            register = { font, asset ->
                checkCurrent()
                val bytes = withContext(Dispatchers.IO) { asset.file.readBytes() }
                checkCurrent()
                player.addSubtitleFont(font.name, bytes).also { if (it) nativeFontKeys += font.id }
            }, release = { it.close() })
        checkCurrent()
        mutable.update { it.copy(subtitleNotice = if (complete) null else "部分字幕字体未能载入，文字可能缺失；重新选择字幕可重试") }
    }
    fun selectExternalSubtitle(file: ResourceRef) {
        val key = "external:${file.mediaKey}"
        val resourceVersion = externalRefs[key]?.takeIf { it.file.wirePath == file.wirePath }?.resourceVersion
        selectSubtitleIntent(SubtitleIntent.External(file, key, resourceVersion = resourceVersion))
    }
    internal fun selectScopedSubtitle(entry: ScopedSubtitleEntry) {
        ScopedSubtitleResources.contentEndpoint(entry) // Validate before starting any media operation.
        selectSubtitleIntent(SubtitleIntent.External(entry.file, "external:${entry.file.mediaKey}", resourceVersion = entry.version))
    }

    @MainThread internal fun serverSubtitleSource(): Pair<SessionContext, ResourceRef>? =
        serverSubtitleBinding()?.let { it.owner to it.file }

    @MainThread internal fun subtitleTrackPublished(id: Int): Boolean {
        val key = player.importedSubtitleIdentity(id)?.sourceKey ?: return true
        return !key.startsWith(REMOTE_SUBTITLE_KEY_PREFIX) || key in externalRefs || key in localRefs
    }

    private fun serverSubtitleBinding(): Binding? = binding?.takeIf {
        accepts(it.owner, it.epoch) && it.file.mediaKind() == MediaKind.VIDEO &&
            playbackLease != null && !mutable.value.busy && !switchInProgress && player.state.value.error == null
    }

    /** Remote arbitrary-directory selection always carries the server's scoped version. */
    @MainThread internal fun prepareRemoteScopedSubtitle(
        entry: ScopedSubtitleEntry,
        expectedMediaEpoch: Long,
        expectedSelection: Long? = null,
        authorized: suspend () -> Boolean,
    ): TvRemoteSubtitleOperation? {
        try { ScopedSubtitleResources.contentEndpoint(entry) } catch (_: IllegalArgumentException) { return null }
        return prepareRemoteSubtitle(SubtitleIntent.External(entry.file, "$REMOTE_SUBTITLE_KEY_PREFIX${UUID.randomUUID()}",
            resourceVersion = entry.version), expectedMediaEpoch, expectedSelection, authorized)
    }

    @MainThread internal fun prepareRemoteLocalSubtitle(
        node: TvLocalSubtitleStorage.Node,
        expectedMediaEpoch: Long,
        expectedSelection: Long? = null,
        authorized: suspend () -> Boolean,
    ): TvRemoteSubtitleOperation? {
        if (node.directory || node.source is TvLocalSubtitleStorage.Source.Single || !isExternalSubtitle(node.label)) return null
        return prepareRemoteSubtitle(SubtitleIntent.Local(node, "$REMOTE_SUBTITLE_KEY_PREFIX${UUID.randomUUID()}"),
            expectedMediaEpoch, expectedSelection, authorized)
    }

    private fun prepareRemoteSubtitle(
        intent: SubtitleIntent.Imported,
        expectedMediaEpoch: Long,
        expectedSelection: Long?,
        authorized: suspend () -> Boolean,
    ): TvRemoteSubtitleOperation? {
        val source = serverSubtitleBinding() ?: return null
        if (source.epoch != expectedMediaEpoch || expectedSelection != null && expectedSelection != subtitleRevision) return null

        // The previous intent remains authoritative during the read and if a decoder transition supersedes it.
        val priorJob = subtitleJob
        if (priorJob?.isActive == true) subtitleIntent = subtitleFallbackIntent
        else {
            subtitleFallbackIntent = subtitleIntent
            subtitleFallbackSource = mutable.value.selectedSourceSubtitle
        }
        val selection = ++subtitleRevision
        pendingRemoteSubtitleRevision = selection
        val generation = player.state.value.mediaGeneration
        pendingLocal = null
        priorJob?.cancel()
        mutable.update { it.copy(subtitleError = null, subtitleNotice = null, subtitleLoading = true, subtitleLoadDetail = null) }
        pendingRemoteLocalGrant = (intent as? SubtitleIntent.Local)?.node?.grantId
        val result = CompletableDeferred<TvRemoteSubtitleResult>()
        fun currentSelection() = serverSubtitleBinding() === source && selection == subtitleRevision &&
            generation == player.state.value.mediaGeneration
        val job = scope.launch(Dispatchers.Main.immediate, start = CoroutineStart.LAZY) {
            var outcome = TvRemoteSubtitleResult.CANCELLED
            var committed = false
            try {
                outcome = withTimeout(90_000) {
                    if (!currentSelection() || !authorized() || !currentSelection()) return@withTimeout TvRemoteSubtitleResult.STALE
                    val readOutcome = when (intent) {
                        is SubtitleIntent.External -> prepareRemoteSubtitleTrack(source, intent, current = ::currentSelection)
                        is SubtitleIntent.Local -> prepareRemoteLocalTrack(source, intent, current = ::currentSelection)
                    }
                    if (readOutcome != null) return@withTimeout readOutcome
                    val track = player.state.value.subtitles.firstNotNullOfOrNull { row ->
                        player.importedSubtitleIdentity(row.id)?.takeIf { it.sourceKey == intent.key }?.let { row.id to it }
                    } ?: return@withTimeout TvRemoteSubtitleResult.LOAD_FAILED

                    if (intent is SubtitleIntent.Local) localSubtitles.remoteReadableUri(source.owner.account.key, intent.node)
                    if (!authorized() || !currentSelection()) return@withTimeout TvRemoteSubtitleResult.STALE
                    currentCoroutineContext().ensureActive()
                    val previous = player.state.value.selectedSubtitle
                    val (id, identity) = track
                    val selected = player.selectImportedSubtitle(identity.sourceKey, identity.trackKey, identity.sourceVersion)
                    if (!selected || player.state.value.selectedSubtitle != id) {
                        if (previous == -1 || player.state.value.subtitles.any { it.id == previous }) player.subtitle(previous)
                        return@withTimeout TvRemoteSubtitleResult.LOAD_FAILED
                    }
                    subtitleIntent = when (intent) {
                        is SubtitleIntent.External -> {
                            externalRefs[intent.key] = ExternalRef(intent.file, intent.resourceVersion)
                            intent.copy(trackKey = identity.trackKey, version = identity.sourceVersion)
                        }
                        is SubtitleIntent.Local -> {
                            localRefs[intent.key] = intent.node
                            intent.copy(trackKey = identity.trackKey, version = identity.sourceVersion)
                        }
                    }
                    subtitleFallbackIntent = subtitleIntent
                    subtitleFallbackSource = -1
                    committed = true
                    mutable.update { it.copy(selectedSourceSubtitle = -1, subtitleError = null) }
                    discardOlderRemoteImports(intent)
                    TvRemoteSubtitleResult.APPLIED
                }
            } catch (_: TimeoutCancellationException) {
                outcome = TvRemoteSubtitleResult.TIMEOUT
            } catch (cancelled: CancellationException) {
                if (!currentSelection()) outcome = TvRemoteSubtitleResult.STALE
                throw cancelled
            } catch (failure: ServiceException) {
                outcome = remoteSubtitleReadStatus(failure.status)
            } catch (failure: TvLocalSubtitleFailure) {
                outcome = when (failure.issue) {
                    TvLocalSubtitleIssue.ACCESS_DENIED -> TvRemoteSubtitleResult.ACCESS_DENIED
                    TvLocalSubtitleIssue.STORAGE_REMOVED, TvLocalSubtitleIssue.FILE_CHANGED -> TvRemoteSubtitleResult.UNAVAILABLE
                    else -> TvRemoteSubtitleResult.LOAD_FAILED
                }
            } catch (_: SocketTimeoutException) {
                outcome = TvRemoteSubtitleResult.TIMEOUT
            } catch (_: Exception) {
                outcome = TvRemoteSubtitleResult.LOAD_FAILED
            } finally {
                if (pendingRemoteSubtitleRevision == selection) {
                    pendingRemoteSubtitleRevision = null
                    pendingRemoteLocalGrant = null
                }
                if (!committed && generation == player.state.value.mediaGeneration) player.discardImportedSubtitle(intent.key)
                if (selection == subtitleRevision && source.epoch == epoch && binding === source) {
                    val error = when (outcome.takeUnless { committed }) {
                        TvRemoteSubtitleResult.ACCESS_DENIED -> "当前 TV 账号没有读取字幕的权限"
                        TvRemoteSubtitleResult.UNAVAILABLE -> "字幕已不可用，请重新选择"
                        TvRemoteSubtitleResult.TIMEOUT -> "字幕读取超时，请重试"
                        TvRemoteSubtitleResult.LOAD_FAILED -> "字幕未能载入，请重新选择"
                        else -> null
                    }
                    mutable.update { it.copy(subtitleLoading = false, subtitleError = error) }
                }
                result.complete(if (committed) TvRemoteSubtitleResult.APPLIED else outcome)
            }
        }
        subtitleJob = job
        job.invokeOnCompletion { result.complete(TvRemoteSubtitleResult.CANCELLED) }
        job.start()
        return TvRemoteSubtitleOperation(result, job)
    }

    private suspend fun prepareRemoteLocalTrack(source: Binding, intent: SubtitleIntent.Local,
        current: () -> Boolean): TvRemoteSubtitleResult? {
        val uri = localSubtitles.remoteReadableUri(source.owner.account.key, intent.node)
        while (!player.canAddExternalSubtitle) {
            if (!current()) return TvRemoteSubtitleResult.STALE
            delay(100)
        }
        if (!current()) return TvRemoteSubtitleResult.STALE
        return if (player.importSubtitle(uri.toString(), intent.node.label, intent.key, selectOnReady = false,
                sizeHint = intent.node.size)) null
        else TvRemoteSubtitleResult.LOAD_FAILED
    }

    private suspend fun prepareRemoteSubtitleTrack(source: Binding, intent: SubtitleIntent.External, current: () -> Boolean): TvRemoteSubtitleResult? {
        val lease = subtitleLease(source.owner, intent)
        try {
            return readAsset(lease) {
                val response = probeRemoteSubtitle(lease, intent.file)
                if (response != null) return@readAsset response
                while (!player.canAddExternalSubtitle) {
                    if (!current()) return@readAsset TvRemoteSubtitleResult.STALE
                    delay(100)
                }
                if (!current()) return@readAsset TvRemoteSubtitleResult.STALE
                if (player.importSubtitle(lease.url, intent.file.name, intent.key, selectOnReady = false,
                        sizeHint = intent.file.size)) null
                else TvRemoteSubtitleResult.LOAD_FAILED
            }
        } finally { lease.release() }
    }

    private suspend fun probeRemoteSubtitle(lease: PreviewLease, file: ResourceRef): TvRemoteSubtitleResult? = withContext(Dispatchers.IO) {
        val request = URL(lease.url).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            // The broker maps HEAD to a one-byte upstream read and turns an empty permission response into HTTP 403.
            request.requestMethod = "HEAD"
            request.instanceFollowRedirects = false
            request.connectTimeout = 5_000
            request.readTimeout = 10_000
            val status = request.responseCode
            if (status != HttpURLConnection.HTTP_OK) return@withContext remoteSubtitleReadStatus(status)
            val length = request.contentLengthLong
            val limit = if (file.name.substringAfterLast('.').equals("sup", ignoreCase = true)) EXTERNAL_SUP_BYTES_LIMIT else EXTERNAL_TEXT_BYTES_LIMIT
            when {
                length == 0L || length > limit || file.size > limit -> TvRemoteSubtitleResult.LOAD_FAILED
                length >= 0 && file.size >= 0 && length != file.size -> TvRemoteSubtitleResult.STALE
                else -> null
            }
        } finally { request.disconnect() }
    }

    private fun remoteSubtitleReadStatus(status: Int): TvRemoteSubtitleResult = when (status) {
        401, 403 -> TvRemoteSubtitleResult.ACCESS_DENIED
        409 -> TvRemoteSubtitleResult.STALE
        404, 410, in 500..599 -> TvRemoteSubtitleResult.UNAVAILABLE
        408 -> TvRemoteSubtitleResult.TIMEOUT
        else -> TvRemoteSubtitleResult.LOAD_FAILED
    }

    private fun discardOlderRemoteImports(intent: SubtitleIntent.Imported) {
        val older = when (intent) {
            is SubtitleIntent.External -> externalRefs.filterValues { it.file.mediaKey == intent.file.mediaKey }.keys
            is SubtitleIntent.Local -> localRefs.filterValues { it.source == intent.node.source }.keys
        }.filter { it != intent.key && it.startsWith(REMOTE_SUBTITLE_KEY_PREFIX) }
        older.forEach { key ->
            player.discardImportedSubtitle(key)
            externalRefs.remove(key)
            localRefs.remove(key)
        }
    }

    internal fun localSubtitleFence(): TvLocalSubtitleFence? {
        val media = mutable.value
        val file = media.file ?: return null
        if (file.mediaKind() != MediaKind.VIDEO || media.busy || player.state.value.error != null) return null
        val owner = current()
        if (binding != null && owner != null && !accepts(owner, epoch)) return null
        val accountKey = binding?.owner?.account?.key ?: owner?.account?.key ?: localDownload?.accountKey ?: "local"
        return TvLocalSubtitleFence(accountKey, epoch, player.state.value.mediaGeneration, subtitleRevision)
    }

    internal fun acceptsLocalSubtitle(fence: TvLocalSubtitleFence): Boolean = localSubtitleFence() == fence

    internal fun acceptsLocalMedia(fence: TvLocalSubtitleFence): Boolean {
        val currentFence = localSubtitleFence() ?: return false
        return fence.mediaEpoch == currentFence.mediaEpoch &&
            fence.account == currentFence.account &&
            fence.decoder == currentFence.decoder
    }

    internal fun selectLocalSubtitle(node: TvLocalSubtitleStorage.Node, fence: TvLocalSubtitleFence): TvLocalSubtitleOperation? {
        if (!acceptsLocalSubtitle(fence) || node.directory) return null
        val result = CompletableDeferred<Boolean>()
        val candidate = SubtitleIntent.Local(node, "external:local:${java.util.UUID.randomUUID()}")
        selectSubtitleIntent(candidate, result)
        return TvLocalSubtitleOperation(result) { cancelLocalSubtitle(candidate) }
    }

    private fun cancelLocalSubtitle(candidate: SubtitleIntent.Local) {
        if (pendingLocal !== candidate) return
        ++subtitleRevision
        pendingLocal = null
        subtitleJob?.cancel(); subtitleJob = null
        subtitleIntent = subtitleFallbackIntent
        mutable.update { it.copy(selectedSourceSubtitle = subtitleFallbackSource, subtitleLoading = false) }
    }

    internal fun revokeLocalSubtitleTree(account: String, grantId: String): Boolean {
        val currentAccount = binding?.owner?.account?.key ?: current()?.account?.key ?: localDownload?.accountKey ?: "local"
        if (currentAccount != account) return false
        if (!localSubtitles.revoke(account, grantId)) return false
        pendingLocal?.takeIf { it.node.grantId == grantId }?.let(::cancelLocalSubtitle)
        if (pendingRemoteLocalGrant == grantId && pendingRemoteSubtitleRevision == subtitleRevision) subtitleJob?.cancel()
        if ((subtitleFallbackIntent as? SubtitleIntent.Local)?.node?.grantId == grantId) {
            subtitleFallbackIntent = SubtitleIntent.Off
            subtitleFallbackSource = -1
        }
        if ((subtitleIntent as? SubtitleIntent.Local)?.node?.grantId == grantId) {
            if (pendingLocal == null && subtitleJob?.isActive != true) ++subtitleRevision
            subtitleIntent = SubtitleIntent.Off
            mutable.update { it.copy(selectedSourceSubtitle = -1,
                subtitleLoading = pendingLocal != null || pendingRemoteSubtitleRevision == subtitleRevision) }
        }
        val revokedKeys = localRefs.filterValues { it.grantId == grantId }.keys.toList()
        revokedKeys.forEach { key ->
            player.discardImportedSubtitle(key)
            localRefs.remove(key)
        }
        return true
    }

    private suspend fun importLocalSubtitle(intent: SubtitleIntent.Local) {
        val expected = epoch
        val selection = subtitleRevision
        val generation = player.state.value.mediaGeneration
        val accountKey = binding?.owner?.account?.key ?: current()?.account?.key ?: localDownload?.accountKey ?: "local"
        fun checkCurrent() {
            if (expected != epoch || selection != subtitleRevision ||
                generation != player.state.value.mediaGeneration) throw CancellationException("Subtitle selection changed")
        }
        var newImport = false
        var committed = false
        try {
            withTimeout(90_000) {
                val uri = localSubtitles.readableUri(accountKey, intent.node)
                while (!player.canAddExternalSubtitle) { checkCurrent(); delay(100) }
                checkCurrent()
                fun targetTrack() = player.state.value.subtitles.firstOrNull { track ->
                    val identity = player.importedSubtitleIdentity(track.id)
                    identity != null && identity.sourceKey == intent.key &&
                        (intent.trackKey == null || identity.trackKey == intent.trackKey) &&
                        (intent.version == null || identity.sourceVersion == intent.version)
                }
                val track = targetTrack() ?: run {
                    newImport = true
                    check(player.importSubtitle(uri.toString(), intent.node.label, intent.key, selectOnReady = false,
                        expectedVersion = intent.version, sizeHint = intent.node.size)) {
                        player.state.value.operationError ?: "本机字幕未能载入"
                    }
                    checkCurrent()
                    // Do not publish a track after a folder is revoked or the file moves while parsing.
                    localSubtitles.readableUri(accountKey, intent.node)
                    checkCurrent()
                    targetTrack() ?: error("原字幕语言已变化，请重新选择")
                }
                val identity = checkNotNull(player.importedSubtitleIdentity(track.id))
                selectSubtitleAndWait(track.id, expected, selection, generation)
                checkCurrent()
                localRefs[intent.key] = intent.node
                subtitleIntent = intent.copy(trackKey = identity.trackKey, version = identity.sourceVersion)
                committed = true
                mutable.update { it.copy(selectedSourceSubtitle = -1, subtitleError = null) }
            }
        } finally {
            if (!committed && newImport && generation == player.state.value.mediaGeneration)
                player.discardImportedSubtitle(intent.key)
        }
    }

    private suspend fun importExternal(intent: SubtitleIntent.External) {
        val owner = binding?.owner ?: current()?.takeIf { catalogSelection != null } ?: return
        val expected = binding?.epoch ?: epoch
        val selection = subtitleRevision
        val generation = player.state.value.mediaGeneration
        fun checkCurrent() {
            if (!accepts(owner, expected) || selection != subtitleRevision || generation != player.state.value.mediaGeneration)
                throw CancellationException("Subtitle selection changed")
        }
        val file = intent.file
        val key = intent.key
        checkCurrent()
        intent.resourceVersion?.let { version ->
            ScopedSubtitleResources(owner.api).verify(ScopedSubtitleEntry(file, version))
            checkCurrent()
        }
        if (intent.trackKey != null && player.selectImportedSubtitle(key, intent.trackKey, intent.version)) {
            mutable.update { it.copy(selectedSourceSubtitle = -1, subtitleError = null) }; return
        }
        val lease = subtitleLease(owner, intent)
        try {
            readAsset(lease, retain = true) {
                checkCurrent()
                check(player.importSubtitle(lease.url, file.name, key, intent.trackKey == null, intent.version,
                    sizeHint = file.size)) { "外挂字幕未能载入" }
                checkCurrent()
                if (intent.trackKey != null) check(player.selectImportedSubtitle(key, intent.trackKey, intent.version)) { "原外挂字幕语言已变化，请重新选择" }
                externalRefs[key] = ExternalRef(file, intent.resourceVersion)
                val restored = player.decoderRestoreSnapshot()
                subtitleIntent = intent.copy(trackKey = restored?.externalSubtitle?.trackKey, version = restored?.externalSources?.get(key))
                leases += lease; mutable.update { it.copy(selectedSourceSubtitle = -1, subtitleError = null) }
            }
        } catch (error: Exception) { lease.release(); checkCurrent(); throw error }
    }
    private suspend fun loadSidecars(owner: SessionContext, file: ResourceRef, expected: Long) {
        try {
            val wire = file.wirePath.substringBeforeLast('/').ifEmpty { "/" }
            val files = TvModel.directoryFiles(owner.api.request("GET", "/api/resources$wire")).filter { !it.directory && isExternalSubtitle(it.name) }
            if (accepts(owner, expected)) mutable.update { it.copy(sidecars = files) }
        } catch (error: Exception) { if (error is CancellationException) throw error }
    }
    private var originalImageEpoch: Long? = null
    fun requestOriginalImage() {
        val owner = current() ?: return
        val file = mutable.value.file ?: return
        val expected = epoch
        if (file.mediaKind() != MediaKind.IMAGE) return
        if (originalImageEpoch == expected) return
        originalImageEpoch = expected
        scope.launch {
            try {
                val lease = owner.api.image(file.path, file.wirePath, ImageQuality.HIGH)
                if (!accepts(owner, expected)) { lease.release(); return@launch }
                leases += lease
                mutable.update { it.copy(imageUrl = lease.url) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (originalImageEpoch == expected) originalImageEpoch = null
                if (accepts(owner, expected)) mutable.update { it.copy(notice = "暂时无法读取原图，已保留预览") }
            }
        }
    }
    fun imageFailed(resourceKey: String,expected:Long) {
        if (epoch==expected&&mutable.value.file?.mediaKey == resourceKey) mutable.update { it.copy(error = "无法解码这张图片，可重试或返回") }
    }
    fun imageReady(resourceKey:String,expected:Long) { if(epoch==expected&&mutable.value.file?.mediaKey==resourceKey)mutable.update{it.copy(imageReady=true)} }
    fun navigateQueue(delta: Int) {
        val queue = state.value.queue ?: return
        val target = queue.select(queue.index + delta) ?: return
        val meta = state.value.ugreenMeta
        if (meta != null) {
            val nextFile = meta.files.getOrNull(target.index) ?: return
            openUGreen(meta.repo, meta.video, nextFile, 0L, meta.detail)
        } else {
            open(target.current, target.items)
        }
    }
    private fun restoreDisplacedPlayback(displaced: Boolean) {
        // A lease request from an earlier foreground visit is no longer valid.
        if (mutable.value.busy && !mutable.value.downloadSource) {
            retry()
            return
        }
        if (!displaced || !ownsActivePlayback() || player.state.value.ended) return
        val catalog = catalogSelection
        if (catalog != null && mutable.value.catalogSource) {
            val snapshot = player.decoderRestoreSnapshot() ?: return
            val external = snapshot.externalSubtitle?.sourceKey?.let { externalRefs[it]?.file }
                ?: (subtitleIntent as? SubtitleIntent.External)?.file
            val restore = if (snapshot.subtitleMode == DecoderSubtitleMode.EXTERNAL && external == null)
                subtitleRestore(snapshot, SubtitleIntent.Off) else snapshot
            openCatalog(catalog.repository, catalog.variant, restore = restore.copy(wantsPlay = false),
                externalSubtitle = external)
        } else {
            // File and UGreen retries already revalidate the source and use
            // the last confirmed checkpoint with the paused decoder state.
            retry()
        }
    }

    fun retry() {
        retryRequest?.retry(current(), epoch)
    }
    private fun saveProgress() {
        localDownload?.let { record ->
            val value = player.state.value
            if (value.canSavePosition) saveLocalDownload(record, value.positionMs, value.durationMs, current()?.takeIf { it.account.key == record.accountKey })
            return
        }
        val source = binding ?: return
        val value = player.state.value
        if (!value.canSavePosition) return
        val position = sourcePosition(); val duration = source.durationMs
        if (lastSaved == (position to duration)) return
        source.writer.submit(PlaybackSnapshot(source.owner.account.key, source.file.mediaKey, source.identity, source.file.path, source.file.wirePath, source.file.name,
            position, duration, System.currentTimeMillis(), ProgressSync.PENDING))
        lastSaved = position to duration; lastSaveAt = SystemClock.elapsedRealtime()
    }
    private fun saveLocalDownload(record: DownloadRecord, position: Long, duration: Long, bound: SessionContext?) {
        if (lastSaved == (position to duration) || duration <= 0 && position <= 0) return
        lastSaved = position to duration
        val now = System.currentTimeMillis()
        val updated = record.copy(positionMs = position, durationMs = duration, progressUpdatedAt = now)
        localDownload = updated
        val previous = localDownloadJob
        localDownloadJob = scope.launch {
            previous?.join()
            val database = TvDatabase.get(application)
            database.downloads().playback(record.id, position, duration, record.progressIdentity, now)
            val snapshot = DownloadPlaybackProgress.snapshot(updated, record.progressIdentity)
            if (snapshot != null) {
                history.save(snapshot)
                bound?.let { runCatching { MediaDownloadProgress.synchronize(it.api, history, record, snapshot) } }
            }
        }
    }
    fun setVideoDecodePolicy(value: VideoDecodePolicy) {
        val source = binding
        scope.launch {
            try {
                playbackPreferences.saveVideoDecodePolicy(value)
                if (source != null && binding === source) switchMode(mutable.value.mode, forceSdr = mutable.value.compatible)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutable.update { it.copy(notice = "解码设置未能保存，请重试") }
            }
        }
    }
    @MainThread
    fun updateSubtitleAppearance(value: TextSubtitleAppearance) {
        if (value == liveAppearance.value) return
        pendingAppearance?.cancel()
        liveAppearance.value = value
        val revision = ++appearanceRevision
        pendingAppearance = scope.launch {
            delay(120)
            saveAppearance(value, revision, reportToPhone = false)
        }
    }

    suspend fun updateSubtitleAppearanceConfirmed(value: TextSubtitleAppearance) = withContext(Dispatchers.Main.immediate) {
        pendingAppearance?.cancel()
        liveAppearance.value = value
        saveAppearance(value, ++appearanceRevision, reportToPhone = true)
    }

    private suspend fun saveAppearance(value: TextSubtitleAppearance, revision: Long, reportToPhone: Boolean) {
        try {
            playbackPreferences.saveTextSubtitleAppearance(value)
        } catch (failure: Exception) {
            if (revision == appearanceRevision) {
                liveAppearance.value = playbackPreferences.textSubtitleAppearance.value
                if (failure !is CancellationException) mutable.update { it.copy(notice = "字幕设置未能保存，请重试") }
            }
            if (failure is CancellationException || reportToPhone) throw failure
        }
    }
    fun pause() { saveProgress(); player.pause() }
    fun togglePlayback() {
        val selection = catalogSelection
        if (selection != null && catalogLease != null && player.state.value.ended)
            openCatalog(selection.repository, selection.variant, fromStart = true)
        else player.toggle()
    }
    suspend fun closeAndSave() {
        val expected = ++epoch
        catalogSelection = null
        retryRequest = null
        ++presentationRevision
        val oldOperation = operation; val oldSubtitle = subtitleJob; val oldWatcher = watcher; val oldPrefetch = prefetch
        oldOperation?.cancelAndJoin(); oldSubtitle?.cancelAndJoin(); oldWatcher?.cancelAndJoin(); oldPrefetch?.cancel()
        lock.withLock { if (epoch == expected) disposeBinding(closeUi=true) }
        localDownloadJob?.join()
        if (epoch == expected) localDownload = null
        if (epoch == expected) mutable.update { TvMediaState(mode = it.mode) }
    }

    fun close() { scope.launch { closeAndSave() } }
    private suspend fun disposeBinding(closeUi:Boolean=false) {
        directMeter.reset()
        leaseMaintainer?.cancel(); leaseMaintainer = null
        catalogProgress?.capture(player.state.value, immediate = true)
        catalogProgress = null
        saveProgress(); localDownload = null; binding?.subtitleAssets?.close(); binding?.writer?.close(); binding = null; player.stop()
        player.subtitleSourceOffset(0)
        // Restore browsing before waiting for lease/cache IO. The old surface
        // must not stay visible while its retired cache files are removed.
        if(closeUi)mutable.update{TvMediaState(mode=it.mode)}
        cache.stop();window = null
        playbackLease?.release(); playbackLease = null
        catalogLease?.release(); catalogLease = null
        leases.forEach { it.release() }; leases.clear()
        externalRefs.clear()
        localRefs.clear()
    }
    fun release() {
        directMeter.reset()
        ++epoch
        retryRequest = null
        lastCatalogItem = null
        operation?.cancel(); subtitleJob?.cancel(); watcher?.cancel(); prefetch?.cancel(); leaseMaintainer?.cancel()
        catalogProgress?.capture(player.state.value, immediate = true)
        catalogProgress = null
        player.checkpoint = null
        binding?.subtitleAssets?.close(); player.release(); cache.release()
        CoroutineScope(Dispatchers.IO).launch { catalogLease?.release(); playbackLease?.release(); leases.forEach { it.release() }; binding?.writer?.close() }
    }
}
