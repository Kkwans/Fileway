package io.github.kkwans.nasfilebrowser.app

import android.app.Application
import android.net.TrafficStats
import android.os.Process
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.async
import coil3.ImageLoader
import coil3.memory.MemoryCache
import coil3.request.allowHardware
import io.github.kkwans.nasfilebrowser.BuildConfig
import io.github.kkwans.nasfilebrowser.core.NativeTransport
import io.github.kkwans.nasfilebrowser.core.EmbeddedNetwork
import io.github.kkwans.nasfilebrowser.core.LiveTrafficPoint
import io.github.kkwans.nasfilebrowser.core.LiveTrafficRingBuffer
import io.github.kkwans.nasfilebrowser.core.NetworkState
import io.github.kkwans.nasfilebrowser.core.NetworkSpeedTestRunner
import io.github.kkwans.nasfilebrowser.core.NetworkSpeedTestState
import io.github.kkwans.nasfilebrowser.core.SpeedTestPreset
import io.github.kkwans.nasfilebrowser.core.TailscaleSpeedTestResult
import io.github.kkwans.nasfilebrowser.core.TailscaleTrafficSnapshot
import io.github.kkwans.nasfilebrowser.core.TailscaleTrafficStore
import io.github.kkwans.nasfilebrowser.player.NativePlayer
import io.github.kkwans.nasfilebrowser.player.PicturePipelineSetupException
import io.github.kkwans.nasfilebrowser.player.CatalogWatchReporter
import io.github.kkwans.nasfilebrowser.player.DecoderRestore
import io.github.kkwans.nasfilebrowser.player.DecoderSubtitleMode
import io.github.kkwans.nasfilebrowser.player.SdrToneMappingPhase
import io.github.kkwans.nasfilebrowser.player.transferJson
import io.github.kkwans.fileway.remote.HandoffItem
import io.github.kkwans.fileway.remote.HandoffMediaRef
import io.github.kkwans.fileway.remote.HandoffQueue
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.download.DownloadController
import io.github.kkwans.nasfilebrowser.download.DownloadRecord
import io.github.kkwans.nasfilebrowser.download.DownloadDataSource
import io.github.kkwans.nasfilebrowser.download.DownloadPlaybackProgress
import io.github.kkwans.nasfilebrowser.download.MediaDownloadProgress
import io.github.kkwans.nasfilebrowser.upload.UploadController
import io.github.kkwans.nasfilebrowser.upload.UploadRecord
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.net.URLEncoder

data class TailscaleTrafficSample(
    val timestampMs: Long,
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long,
    val totalRxBytes: Long,
    val totalTxBytes: Long,
)

data class TailscaleSpeedTestUiState(
    val running: Boolean = false,
    val result: TailscaleSpeedTestResult? = null,
    val error: String? = null,
)

data class TailscaleRetryDirectUiState(
    val running: Boolean = false,
    val feedback: String? = null,
    val isError: Boolean = false,
)

data class PendingDerpGuardAction(
    val actionLabel: String,
    val channelLabel: String,
    val retrying: Boolean = false,
    val retryHint: String? = null,
    val onProceed: () -> Unit,
)

typealias FileLayout = io.github.kkwans.nasfilebrowser.data.FileLayout

internal suspend fun <T> localPlaybackProgressOrNull(block: suspend () -> T?): T? = withTimeoutOrNull(2500) {
    try { block() } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
}

enum class RecentSection(val label: String) { PLAYBACK("最近播放"), ACCESS("最近访问") }
enum class TaskCenterSection(val route: String, val label: String) {
    DOWNLOADS("downloads", "下载"), UPLOADS("uploads", "上传"), BACKGROUND("tasks", "后台任务"), HISTORY("history", "操作历史");
    companion object { fun forRoute(route: String): TaskCenterSection? = entries.firstOrNull { it.route == route } }
}
enum class LibrarySection(val label: String, val title: String) { FAVORITES("收藏", "收藏夹"), TAGS("标签", "标签"), TRASH("回收站", "回收站"), TASKS("任务", "任务中心"), TOOLS("工具", "存储工具") }

data class ClientState(
    val startupPending: Boolean = false,
    val connected: Boolean = false, val busy: Boolean = false, val stage: String = "",
    val serverLabel: String = "", val accountName: String = "", val path: String = "/", val wirePath: String = "/", val files: List<ResourceRef> = emptyList(),
    val error: String? = null, val selected: ResourceRef? = null, val image: ResourceRef? = null,
    val mediaQueue: MediaQueue? = null,
    val fileCategory: FileCategory = FileCategory.ALL, val fileCategories: Set<FileCategory> = emptySet(), val fileOrder: FileOrder = FileOrder.NEWEST,
    val downloadBytesPerSecond: Long? = null,
    val profile: ServerProfile? = null, val accounts: List<AccountRecord> = emptyList(), val editorVersion: Int = 0,
    val librarySection: LibrarySection = LibrarySection.FAVORITES,
    val recentSection: RecentSection = RecentSection.PLAYBACK,
    val recentPlaybackDeleting: Boolean = false, val recentPlaybackLoading: Boolean = false, val recentPlaybackError: String? = null,
    val taskCenterSection: TaskCenterSection = TaskCenterSection.DOWNLOADS,
    val permissions: ServerPermissions = ServerPermissions(),
    val notice: String? = null,
    val health: SessionHealth? = null, val recoveryInProgress: Boolean = false, val recoveryNeedsPassword: Boolean = false, val recoveryError: String? = null,
    val progressStatus: String? = null, val tab: String = "files", val previewScope: String = "", val fileLayout: FileLayout = FileLayout.COVER,
    val searchDisplayed: Boolean = false, val compactGridSize: CompactGridSize = CompactGridSize.MEDIUM,
    val ugreenReturnVideo: UGreenVideo? = null,
    val activeTransport: ConnectionMode? = null,
)
private data class PlaybackBinding(val context: SessionContext, val file: ResourceRef, val identity: String, val writer: PlaybackWriter,
    var sourceFactory: androidx.media3.datasource.DataSource.Factory? = null)
private data class TemporaryMediaBinding(val context: SessionContext, val file: ResourceRef, val asset: PreviewLease)
private data class CatalogMediaBinding(
    val connection: CatalogPlaybackLease, val progress: CatalogWatchReporter, val maintenance: Job,
    val sourceFactory: androidx.media3.datasource.DataSource.Factory?,
    val verifiedVariant: MediaCatalogVariant?,
)

private fun MediaCatalogPlaybackResolution.pictureVersion() =
    CatalogPictureVersion(sourceFileId, fileRevision, identityEpoch, size)

private fun MediaCatalogVariant.matchesAdmission(admission: MediaCatalogPlaybackResolution): Boolean =
    admission.ref === ref && admission.editionId == editionId && admission.variantId == variantId &&
        CatalogPictureVersion(sourceFileId, fileRevision, identityEpoch, size)
            .matches(admission.pictureVersion(), weakIdentity || admission.weakIdentity)

private data class CatalogSelection(
    val repository: MediaLibraryRepository, val variant: MediaCatalogVariant,
    val fromStart: Boolean, val checkpoint: MediaCatalogContinue?, val displayTitle: String,
)

// A system-selected document is an independent playback source, never a download
// record or a server resource. Its URI grant is kept only for the current task.
private data class DeviceVideo(val uri: android.net.Uri, val file: ResourceRef,
    val factory: androidx.media3.datasource.DataSource.Factory)

internal fun catalogPlaybackDisplayName(fileName: String, workTitle: String?): String =
    workTitle?.trim()?.takeIf(String::isNotEmpty) ?: fileName
private sealed interface DecoderSubtitleSource {
    val key: String
    val name: String
    data class Server(override val key: String, override val name: String, val bound: SessionContext,
        val file: ResourceRef, val identity: String) : DecoderSubtitleSource
    data class Local(override val key: String, override val name: String, val uri: String) : DecoderSubtitleSource
}
private data class DecoderReopen(val player: DecoderRestore, val remoteIdentity: String?,
    val local: DownloadRecord?, val sources: List<DecoderSubtitleSource>,
    val picture: VideoPictureAdjustments?, val device: DeviceVideo?, val route: PictureRoute,
    val bound: SessionContext?, val selectedKey: String, val catalogVariant: MediaCatalogVariant?)

private data class PicturePlaybackSource(
    val request: Long, val epoch: Long, val selectedKey: String,
    val bound: SessionContext?, val remote: PlaybackBinding?, val catalog: CatalogMediaBinding?,
    val catalogSelection: CatalogSelection?, val local: DownloadRecord?, val temporary: TemporaryMediaBinding?,
    val device: DeviceVideo?,
    val url: String, val factory: androidx.media3.datasource.DataSource.Factory?,
)

private data class PicturePendingRestore(val generation: PictureGeneration, val restore: DecoderReopen)

private fun samePictureLocalIdentity(first: DownloadRecord, second: DownloadRecord): Boolean =
    first.id == second.id && first.accountKey == second.accountKey && first.profileId == second.profileId &&
        first.sourceRevision == second.sourceRevision && first.path == second.path && first.wirePath == second.wirePath &&
        first.name == second.name && first.type == second.type && first.identity == second.identity &&
        first.localUri == second.localUri && first.expectedSize == second.expectedSize &&
        first.modified == second.modified && first.mediaLibraryId == second.mediaLibraryId && first.mediaItemId == second.mediaItemId &&
        first.mediaEditionId == second.mediaEditionId && first.mediaVariantId == second.mediaVariantId &&
        first.mediaBindingId == second.mediaBindingId && first.mediaFileRevision == second.mediaFileRevision &&
        first.mediaIdentityEpoch == second.mediaIdentityEpoch

class ClientModel(application: Application) : AndroidViewModel(application) {
    private val presentationPreferences = FilePresentationPreferences(application)
    private val mutable = MutableStateFlow(ClientState(startupPending = true,
        compactGridSize = presentationPreferences.compactGridSize()))
    val state = mutable.asStateFlow()
    val player = NativePlayer(application)
    val playbackPreferences = PlaybackPreferences(application)
    val cache = CacheController(application, viewModelScope)
    private val directoryCache = android.util.LruCache<String, List<ResourceRef>>(64)
    val videoStreamCache get() = cache.playbackStreams
    val downloads = DownloadController(application, viewModelScope)
    internal val updates = io.github.kkwans.nasfilebrowser.update.AppUpdates(
        application,
        viewModelScope,
        serverBaseUrl = {
            mutable.value.profile
                ?.takeIf { it.backend == BackendKind.NAS }
                ?.address
                ?.takeIf { it.isNotBlank() }
        },
    )
    val uploads = UploadController(application, viewModelScope) { context === it && generation == it.generation }
    val previewImageLoader get() = cache.thumbnailLoader.value
    fun cacheAccount(): String = context?.account?.key.orEmpty()
    fun thumbnailKey(file: ResourceRef): String = cache.key(if (file.downloadId.isEmpty()) cacheAccount() else "local-downloads", file.mediaKey, "${file.size}/${file.modified}")
    private val store = ProfileStore(ClientDatabase.get(application), CredentialVault(application))
    private val appearanceStore = AppearanceStore(ClientDatabase.get(application))
    val appearance = AppearanceController(viewModelScope, { appearanceStore.theme.first() }, appearanceStore::save)
    private val history = PlaybackHistory(ClientDatabase.get(application).playback())
    private val recentMutable = MutableStateFlow<List<PlaybackSnapshot>>(emptyList())
    val recent = recentMutable.asStateFlow()
    private var recentLocalEntries = emptyList<PlaybackSnapshot>()
    private var recentCloudEntries: List<PlaybackSnapshot>? = null
    private var recentCloudReadEpoch = 0L
    private var recentCloudJob: Job? = null
    private var recentCloudOwner = ""
    private var recentCloudUnavailable = false
    val profiles = store.profiles.catch { mutable.value = mutable.value.copy(error = "无法读取服务器档案，请重试") }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val embeddedNetwork = EmbeddedNetwork(application)
    private val trafficStore = TailscaleTrafficStore(application)
    private val liveTrafficBuffer = LiveTrafficRingBuffer()
    private val liveTrafficPointsMutable = MutableStateFlow<List<LiveTrafficPoint>>(emptyList())
    val liveTrafficPoints = liveTrafficPointsMutable.asStateFlow()
    private val liveTrafficSupportedMutable = MutableStateFlow(true)
    val liveTrafficSupported = liveTrafficSupportedMutable.asStateFlow()
    private val networkMutable = MutableStateFlow(NetworkState())
    val networkState = networkMutable.asStateFlow()
    private val tailscaleTrafficMutable = MutableStateFlow<List<TailscaleTrafficSample>>(emptyList())
    val tailscaleTraffic = tailscaleTrafficMutable.asStateFlow()
    private val tailscaleTrafficStatsMutable = MutableStateFlow(trafficStore.snapshot)
    val tailscaleTrafficStats = tailscaleTrafficStatsMutable.asStateFlow()
    private val p2pOnlyForHeavyTrafficMutable = MutableStateFlow(embeddedNetwork.p2pOnlyForHeavyTraffic())
    val p2pOnlyForHeavyTraffic = p2pOnlyForHeavyTrafficMutable.asStateFlow()
    private val tailscaleRetryDirectMutable = MutableStateFlow(TailscaleRetryDirectUiState())
    val tailscaleRetryDirect = tailscaleRetryDirectMutable.asStateFlow()
    private val pendingDerpGuardMutable = MutableStateFlow<PendingDerpGuardAction?>(null)
    val pendingDerpGuard = pendingDerpGuardMutable.asStateFlow()
    private val tailscaleSpeedTestMutable = MutableStateFlow(TailscaleSpeedTestUiState())
    val tailscaleSpeedTest = tailscaleSpeedTestMutable.asStateFlow()
    private val networkSpeedTestMutable = MutableStateFlow(NetworkSpeedTestState())
    val networkSpeedTest = networkSpeedTestMutable.asStateFlow()
    private var networkSpeedTestJob: Job? = null
    private var networkJob: Job? = null
    private var networkPollJob: Job? = null
    private var localLanTrafficJob: Job? = null
    private var networkActivated = false
    private var activeTransportNetwork: ConnectionMode? = null
    private var smartRouteCheckJob: Job? = null
    private var registeredNetworkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private var transferRefresh: Job? = null
    private var transferRefreshPending = false
    private var foreground = false
    private val pictureForeground = MutableStateFlow(false)
    private var context: SessionContext? = null
    fun tvAuthorizationContext(): SessionContext? = context
    private val catalogRepositoryLock = Mutex()
    private var catalogJournal: MediaWriteJournal? = null
    private var catalogRepository: Pair<SessionContext, MediaLibraryRepository>? = null
    private var catalogClosed = false

    internal fun cachedMediaLibraryRepository(bound: SessionContext): MediaLibraryRepository? =
        catalogRepository?.takeIf { !catalogClosed && it.first === bound && sessionCurrent(bound) }?.second

    internal suspend fun mediaLibraryRepository(bound: SessionContext): MediaLibraryRepository =
        catalogRepositoryLock.withLock {
            if (catalogClosed || !sessionCurrent(bound)) throw CancellationException("影视库会话已切换")
            catalogRepository?.takeIf { it.first === bound }?.let { return@withLock it.second }
            val journal = catalogJournal ?: withContext(NonCancellable) {
                MediaWriteJournal.open(getApplication<Application>()).also { catalogJournal = it }
            }
            if (catalogClosed || !sessionCurrent(bound)) throw CancellationException("影视库会话已切换")
            MediaLibraryRepository(bound, ::sessionCurrent, journal).also { catalogRepository = bound to it }
        }
    private fun handoffSessionCurrent(bound: SessionContext): Boolean =
        sessionCurrent(bound) && bound.api.sessionHealth.value?.code == null

    internal suspend fun prepareTvHandoff(file:ResourceRef,sourceScope:String):PhoneTvHandoff {
        val bound=context?:error("请先连接服务器")
        check(sourceScope==bound.api.id){"手机服务器已变化，请重新选择文件"}
        require(file.downloadId.isEmpty()&&!file.directory&&!isTemporaryContent(file)&&file.mediaKind()!=null){"TV 需要直接读取服务器文件，本机下载和包内临时文件不能接力"}
        val request=mediaRequest
        val engineGeneration=player.state.value.mediaGeneration
        val opened=mutable.value.selected?.mediaKey==file.mediaKey||mutable.value.image?.mediaKey==file.mediaKey
        val binding=playback?.takeIf{it.context===bound&&it.file.mediaKey==file.mediaKey&&opened}
        val image=mutable.value.image?.mediaKey==file.mediaKey
        val existingQueue=mutable.value.mediaQueue?.takeIf{opened&&it.owner==bound.account.key}
        fun current()=handoffSessionCurrent(bound)&&mediaRequest==request&&(!opened||
            if(image)mutable.value.image?.mediaKey==file.mediaKey&&mutable.value.mediaQueue?.snapshotId==existingQueue?.snapshotId
            else playback===binding&&binding!=null&&player.state.value.mediaGeneration==engineGeneration&&mutable.value.selected?.mediaKey==file.mediaKey)
        check(current()){"当前媒体来源无法确认，请重新打开后接力"}
        if(opened&&!image)check(player.state.value.canSavePosition&&!mutable.value.busy){"请等待视频就绪或跳转完成后再接力"}
        val verified=resourceMetadata(file)
        check(current()){"手机播放来源已变化"}
        if(file.modified.isNotBlank())check(file.modified==verified.modified&&file.size==verified.size){"文件版本已变化，请刷新或重新打开后接力"}
        val identity=if(file.mediaKind()==MediaKind.IMAGE)"" else {
            val value=bound.api.request("GET","/api/media/playback?path=${wireQueryPath(verified.path,verified.wirePath)}")
            check(current()){"手机播放来源已变化"}
            value.getString("identity").also{check(binding==null||binding.identity==it){"视频文件版本已变化，请重新打开后接力"}}
        }
        if(binding!=null)check(player.state.value.canSavePosition){"请等待跳转完成后再接力"}
        val restore=if(binding!=null)player.decoderRestoreSnapshot()?:error("播放器尚未就绪")else null
        val subtitle=restore?.externalSubtitle?.let { choice ->
            val source=subtitleSources[choice.sourceKey] as? DecoderSubtitleSource.Server
                ?:error("当前外挂字幕仅手机可访问，请改选服务器字幕或关闭字幕后接力")
            check(source.bound===bound){"字幕服务器已变化"}
            val checked=subtitleVersion(bound,source.file)
            check(current()&&source.identity=="${checked.size}/${checked.modified}"){"外挂字幕版本已变化，请重新选择后接力"}
            JSONObject().put("path",checked.path).put("wirePath",checked.wirePath).put("name",checked.name)
                .put("size",checked.size).put("modified",checked.modified)
        }
        check(current()){"手机播放来源已变化"}
        val candidates=(existingQueue?.items?:if(mutable.value.searchDisplayed)search.mediaSnapshot()else directoryItems())
            .map{if(it.mediaKey==file.mediaKey)verified else it}
        val queue=MediaQueue.snapshot(0,bound.account.key,verified,candidates,existingQueue?.source?:if(mutable.value.searchDisplayed)MediaQueueSource.SEARCH else MediaQueueSource.DIRECTORY)
            ?:error("该文件暂不支持 TV 接力")
        val remoteQueue=withContext(Dispatchers.Default){HandoffQueue.snapshot(queue.items.map(HandoffItem::from),queue.index)}
        check(current()){"手机播放来源已变化"}
        val playbackPayload=JSONObject().put("positionMs",restore?.positionMs?:0).put("wantsPlay",restore?.wantsPlay?:true)
            .put("rate",restore?.baseRate?:1f).put("audioOff",restore?.audioOff?:false)
            .put("subtitleMode",restore?.subtitleMode?.name?:"AUTO").put("subtitleDelayMs",restore?.subtitleDelayMs?:0)
        restore?.audio?.let{playbackPayload.put("audio",it.transferJson())}
        restore?.subtitle?.let{playbackPayload.put("subtitle",it.transferJson())}
        if(restore?.subtitleMode==DecoderSubtitleMode.EXTERNAL) {
            val choice=requireNotNull(restore.externalSubtitle)
            val version=choice.sourceVersion?:restore.externalSources[choice.sourceKey]
            check(version!=null){"字幕内容版本无法确认，请重新选择字幕后接力"}
            playbackPayload.put("externalTrackKey",choice.trackKey).put("externalVersion",version)
        }
        return PhoneTvHandoff(bound,remoteQueue.items[remoteQueue.manifest.index],remoteQueue,identity,playbackPayload,subtitle,null,::current) {
            if(binding!=null)player.pause()
        }
    }
    internal suspend fun prepareCatalogTvHandoff(ref: MediaCatalogRef): PhoneTvHandoff {
        val bound = context ?: error("请先连接服务器")
        val currentSelection = catalogSelection
        val currentBinding = catalogPlayback
        val currentRepository = catalogRepository
        val canTransferCurrent = currentSelection != null && currentBinding != null && currentRepository != null &&
            currentRepository.first === bound && currentRepository.second === currentSelection.repository &&
            currentSelection.variant.ref == ref && player.state.value.canSavePosition && !mutable.value.busy
        if (!canTransferCurrent) return prepareCatalogOpenTvHandoff(ref)
        val selection = currentSelection
        val binding = currentBinding
        check(currentRepository.first === bound && selection.repository === currentRepository.second && selection.variant.ref == ref) { "当前影视来源已变化" }
        val generation = player.state.value.mediaGeneration
        fun current() = handoffSessionCurrent(bound) && catalogSelection === selection && catalogPlayback === binding &&
            player.state.value.mediaGeneration == generation
        check(current() && player.state.value.canSavePosition && !mutable.value.busy) { "请等待视频就绪或跳转完成后再接力" }
        val detail = selection.repository.catalogDetail(ref)
        check(current())
        val itemRevision = when (detail) {
            is MediaReadResult.Success -> (detail.value as? MediaCatalogDetail.Complete)?.detail?.item?.revision
                ?: error("影视详情尚未加载完成，请刷新后重试")
            is MediaReadResult.Failure -> throw IllegalStateException("无法确认影视详情，请刷新后重试")
        }
        val variants = selection.repository.playbackVariants(ref)
        check(current())
        val variant = when (variants) {
            is MediaReadResult.Success -> variants.value.items.firstOrNull {
                it.editionId == selection.variant.editionId && it.variantId == selection.variant.variantId &&
                    it.bindingId == selection.variant.bindingId && it.fileRevision == selection.variant.fileRevision &&
                    it.identityEpoch == selection.variant.identityEpoch && it.mappingRevision == selection.variant.mappingRevision && it.available
            } ?: error("当前片源已变化，请重新选择后接力")
            is MediaReadResult.Failure -> throw IllegalStateException("无法确认当前片源，请刷新后重试")
        }
        val instance = bound.api.request("GET", "/api/instance")
        check(current())
        val mediaRef = HandoffMediaRef(instance.getString("id"), ref.libraryId, ref.itemId, itemRevision,
            variant.editionId, variant.variantId, variant.bindingId, variant.sourceFileId,
            variant.fileRevision, variant.identityEpoch, variant.mappingRevision.takeIf { it > 0 })
        val path = "/@catalog/${ref.libraryId}/${variant.variantId}"
        val item = HandoffItem(path, path, variant.displayName, variant.contentType, variant.size, "")
        val queue = HandoffQueue.snapshot(listOf(item), 0)
        val restore = player.decoderRestoreSnapshot() ?: error("播放器尚未就绪")
        val external = restore.externalSubtitle?.let { choice ->
            val source = subtitleSources[choice.sourceKey] as? DecoderSubtitleSource.Server
                ?: error("当前外挂字幕仅手机可访问，请改选服务器字幕或关闭字幕后接力")
            check(source.bound === bound) { "字幕服务器已变化" }
            val checked = subtitleVersion(bound, source.file)
            check(current() && source.identity == "${checked.size}/${checked.modified}") { "外挂字幕版本已变化，请重新选择后接力" }
            JSONObject().put("path", checked.path).put("wirePath", checked.wirePath).put("name", checked.name)
                .put("size", checked.size).put("modified", checked.modified)
        }
        val payload = JSONObject().put("positionMs", restore.positionMs).put("wantsPlay", restore.wantsPlay)
            .put("rate", restore.baseRate).put("audioOff", restore.audioOff)
            .put("subtitleMode", restore.subtitleMode.name).put("subtitleDelayMs", restore.subtitleDelayMs)
        restore.audio?.let { payload.put("audio", it.transferJson()) }
        restore.subtitle?.let { payload.put("subtitle", it.transferJson()) }
        if (restore.subtitleMode == DecoderSubtitleMode.EXTERNAL) {
            val choice = requireNotNull(restore.externalSubtitle)
            val version = choice.sourceVersion ?: restore.externalSources[choice.sourceKey]
            check(version != null) { "字幕内容版本无法确认，请重新选择字幕后接力" }
            payload.put("externalTrackKey", choice.trackKey).put("externalVersion", version)
        }
        check(current())
        return PhoneTvHandoff(bound, item, queue, "", payload, external, mediaRef, ::current) { player.pause() }
    }

    private suspend fun prepareCatalogOpenTvHandoff(ref: MediaCatalogRef): PhoneTvHandoff {
        val bound = context ?: error("请先连接服务器")
        val repository = mediaLibraryRepository(bound)
        fun current() = handoffSessionCurrent(bound) && !catalogClosed
        val detail = repository.catalogDetail(ref)
        check(current())
        val itemRevision = when (detail) {
            is MediaReadResult.Success -> (detail.value as? MediaCatalogDetail.Complete)?.detail?.item?.revision
                ?: error("影视详情尚未加载完成，请刷新后重试")
            is MediaReadResult.Failure -> throw IllegalStateException("无法确认影视详情，请刷新后重试")
        }
        val variants = repository.playbackVariants(ref)
        check(current())
        val variant = when (variants) {
            is MediaReadResult.Success -> defaultAvailableCatalogVariant(variants.value.items)
                ?: error("当前没有可用片源，请刷新后重试")
            is MediaReadResult.Failure -> throw IllegalStateException("无法确认可用片源，请刷新后重试")
        }
        val instance = bound.api.request("GET", "/api/instance")
        check(current())
        val mediaRef = HandoffMediaRef(instance.getString("id"), ref.libraryId, ref.itemId, itemRevision,
            variant.editionId, variant.variantId, variant.bindingId, variant.sourceFileId,
            variant.fileRevision, variant.identityEpoch, variant.mappingRevision.takeIf { it > 0 })
        val path = "/@catalog/${ref.libraryId}/${variant.variantId}"
        val item = HandoffItem(path, path, variant.displayName, variant.contentType, variant.size, "")
        val queue = HandoffQueue.snapshot(listOf(item), 0)
        val payload = JSONObject().put("positionMs", 0).put("wantsPlay", true)
            .put("rate", 1f).put("audioOff", false).put("subtitleMode", DecoderSubtitleMode.AUTO.name)
            .put("subtitleDelayMs", 0)
        check(current())
        return PhoneTvHandoff(bound, item, queue, "", payload, null, mediaRef, ::current) {}
    }

    private var sessionSyncJob: Job? = null
    private var sessionSyncBound: SessionContext? = null
    private var sessionFlushJob: Job? = null
    private var sessionRecoveryJob: Job? = null
    private var sessionRecoveryBound: SessionContext? = null
    private var automaticRecoveryOwner = ""
    private var automaticRecoveryCode: SessionHealthCode? = null
    private var automaticRecoveryRevision = Long.MIN_VALUE
    private var automaticRecoveryRetryAt: Long? = null
    private var automaticRecoveryAttempts = 0
    private val feedbackMutable = MutableSharedFlow<UiFeedbackEvent>(extraBufferCapacity = 32)
    private var feedbackSequence = 0L
    internal val feedbackEvents = feedbackMutable.asSharedFlow()
    private var lease = ""
    private val subtitleLeases = mutableListOf<PreviewLease>()
    private val subtitleSources = mutableMapOf<String, DecoderSubtitleSource>()
    private var generation = 0
    private var mediaRequest = 0L
    private var pausedOpenRequest: Long? = null
    private var queueSequence = 0L
    private var pendingMediaOpen: Long? = null
    private var pendingOpenFromPlayer = false
    private var operation: Job? = null
    private var startupJob: Job? = null
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val navigation = ArrayDeque<Pair<String, String>>()
    private val returnNavigation = ClientNavigationHistory()
    private var compactSizeRequest = 0L
    private var pendingDirectory: Pair<String, String>? = null
    private var directoryRead = 0L
    private var playback: PlaybackBinding? = null
    private var localPlayback: DownloadRecord? = null
    private var localPlaybackFactory: androidx.media3.datasource.DataSource.Factory? = null
    private var deviceVideo: DeviceVideo? = null
    private val localVideoPickerInstance = java.util.UUID.randomUUID().toString()
    private var pictureReopenJob: Job? = null
    private var pictureOperation = 0L
    private var pictureSubtitleJob: Job? = null
    private var picturePendingRestore: PicturePendingRestore? = null
    private val picturePositions = PicturePositionHistory()
    // Keep the snapshot only while an explicit same-source open awaits admission or a user retry.
    private var decoderRetry: DecoderReopen? = null
    private var temporaryMedia: TemporaryMediaBinding? = null
    private var localProgressPending: Job? = null
    private var pendingPlaybackSync: Job? = null
    private var pendingPlaybackBound: SessionContext? = null
    private var pendingPlaybackRequest = 0L
    private var saveTimer: Job? = null
    private var transferTimer: Job? = null
    private var resumeOperation: Job? = null
    private var recentJob: Job? = null
    private var closing: Job? = null
    private var mediaClosing: Job? = null
    private var lastSaved: Pair<Long, Long>? = null
    private val layoutWrites = Mutex()
    private var layoutRequest = 0L
    val search: SearchController = SearchController(viewModelScope, { context == it && generation == it.generation }, ::openSearchResult)
    val favorites = FavoritesController(viewModelScope) { context === it && generation == it.generation }
    val tags = TagsController(viewModelScope) { context === it && generation == it.generation }
    val tasks = ServerTasksController(viewModelScope) { context === it && generation == it.generation }
    val operationHistory = OperationHistoryController(viewModelScope) { context === it && generation == it.generation }
    val recentAccess = RecentAccessController(viewModelScope) { context === it && generation == it.generation }
    val fileChecksum = FileChecksumController(viewModelScope) { context === it && generation == it.generation }
    val documents = DocumentPreviewController(application, viewModelScope,
        { context === it && generation == it.generation }, { bound, file -> if (context === bound) recentAccess.record(file) })
    val archives = ArchiveController(viewModelScope, isCurrent = { context === it && generation == it.generation },
        onOpened = { bound, file -> if (context === bound) recentAccess.record(file) },
        onTaskAccepted = { bound, _ -> if (context === bound) tasks.refresh() })
    val archiveEntry = ArchiveEntryController(viewModelScope, { context === it && generation == it.generation }, ::openTemporaryContent)
    val serverSettings = ServerSettingsController(viewModelScope) { context === it && generation == it.generation }
    val shell = ShellController(viewModelScope) { context === it && generation == it.generation }
    val documentEdits = DocumentEditController(application, viewModelScope, { context === it && generation == it.generation },
        onSaved = { bound, _ -> if (context === bound) { documents.retry(); transferRefreshPending = true; refreshTransferDirectoryIfVisible() } },
        onCreated = { bound, _ -> if (context === bound) { transferRefreshPending = true; refreshTransferDirectoryIfVisible() } })
    val accountSettings = AccountSettingsController(viewModelScope, { context === it && generation == it.generation },
        onPasswordChanged = { bound, password ->
            if (context === bound && generation == bound.generation && store.password(bound.profile, bound.account) != null && context === bound)
                store.rememberPassword(bound.profile, bound.account, password)
        }, onProfileChanged = { bound, profile ->
            if (context === bound && generation == bound.generation) mutable.value = mutable.value.copy(accountName = profile.username)
        })
    val adminUsers = AdminUsersController(viewModelScope, { context === it && generation == it.generation },
        onOwnAccountChanged = { bound, _, password ->
            if (context === bound && password != null && store.password(bound.profile, bound.account) != null && context === bound)
                store.rememberPassword(bound.profile, bound.account, password)
            if (context === bound) disconnect()
        }, onOwnAccountDeleted = { bound -> if (context === bound) disconnect() })
    val trash = TrashController(viewModelScope, { context === it && generation == it.generation }, ::resourceTrashed, ::resourceRestored)
    val fileOperations = FileOperationsController(viewModelScope, { context === it && generation == it.generation }, ::resourceRenamed, ::resourceTransferFinished,
        { bound, _ -> if (context === bound && generation == bound.generation) { transferRefreshPending = true; refreshTransferDirectoryIfVisible() } }, ::resourcesBatchRenamed)
    val storageTools = StorageToolsController(viewModelScope) { context === it && generation == it.generation }
    private var automaticSubtitleRestore: Job? = null
    private var automaticSubtitleEpoch: Long? = null
    private var serverSubtitleSelectionRequest = 0L
    init {
        player.picturePipelineFailure = ::recoverPicturePipeline
        player.sdrToneMappingFallback = ::fallbackSdrToneMapping
        player.externalSubtitleReady = { key, url, name ->
            // Server sources are registered before import. The existing system picker
            // calls NativePlayer directly, so register its accepted URI here.
            if ((playback != null || localPlayback != null || deviceVideo != null || catalogPlayback != null || temporaryMedia != null) && key !in subtitleSources && android.net.Uri.parse(url).scheme == "content")
                subtitleSources[key] = DecoderSubtitleSource.Local(key, name, url)
        }
        viewModelScope.launch { state.collect { syncLibraryObservers() } }
        viewModelScope.launch { search.state.collect { syncLibraryObservers() } }
        viewModelScope.launch { documents.state.collect { syncLibraryObservers() } }
        viewModelScope.launch { documentEdits.state.collect { syncLibraryObservers() } }
        viewModelScope.launch { archives.state.collect { syncLibraryObservers() } }
        viewModelScope.launch { shell.state.collect { syncLibraryObservers() } }
        viewModelScope.launch {
            var watchedScope = ""
            val terminal = linkedSetOf<String>()
            tasks.state.collect { value ->
                if (value.scope != watchedScope) { watchedScope = value.scope; terminal.clear() }
                val finished = (value.items + listOfNotNull(value.selected)).filter { it.fileCategory && !it.active && it.id !in terminal }
                terminal.addAll(finished.map { it.id }); while (terminal.size > 1024) terminal.remove(terminal.first())
                val bound = context
                if (bound != null && value.scope == bound.owner) finished.lastOrNull()?.let { resourceTransferFinished(bound, it) }
            }
        }
        viewModelScope.launch { downloads.state.collect { value ->
            localPlayback?.let { item -> mutable.value = mutable.value.copy(downloadBytesPerSecond = value.speeds[item.id]) }
        } }
        viewModelScope.launch {
            var revision = 0L
            uploads.state.collect { value ->
                if (value.completedRevision != revision) {
                    revision = value.completedRevision; transferRefreshPending = true; refreshTransferDirectoryIfVisible()
                }
            }
        }
        // A request/lease is not a successful visit. Record video only after its
        // first decoded frame, once for each actual player generation.
        viewModelScope.launch {
            var recordedGeneration = -1L
            player.state.collect { value ->
                picturePositions.observe(mediaRequest, value)
                catalogPlayback?.progress?.capture(value)
                val binding = playback
                val opened = value.firstFrameRendered || binding?.file?.mediaKind() == MediaKind.AUDIO && value.playing && value.positionMs > 0
                if (opened && value.error == null && binding != null && value.mediaGeneration != recordedGeneration &&
                    context === binding.context && generation == binding.context.generation) {
                    recordedGeneration = value.mediaGeneration
                    recentAccess.record(binding.file)
                }
            }
        }
        player.checkpoint = { saveProgress() }
        observeServerSubtitleChoice()
        registerSmartNetworkObserver()
        val expected = generation
        startupJob = viewModelScope.launch {
            try {
                val active = store.active()
                if (generation != expected) return@launch
                if (active == null) { mutable.value = mutable.value.copy(startupPending = false); return@launch }
                val (profile, account) = active
                val accounts = store.accounts(profile)
                if (generation != expected) return@launch
                mutable.value = mutable.value.copy(profile = profile, accounts = accounts, accountName = account.username,
                    stage = "正在选择连接线路", editorVersion = mutable.value.editorVersion + 1)
                val resolved = try { resolveSmartNetworkProfile(profile, account) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { null }
                if (generation != expected) return@launch
                if (resolved == null) connectTo(profile, account.username, "", account, automatic = true)
                else connectTo(resolved.profile, resolved.account.username, "", resolved.account, automatic = true,
                    initialNotice = resolved.notice, original = resolved.original, transportOverride = resolved.transport)
            } catch (error: Exception) {
                if (error !is CancellationException && generation == expected) {
                    val feedback = loginFailureFeedback(error, LoginPhase.LOCAL_RECORDS, restoring = true)
                    android.util.Log.w("LoginRecovery", feedback.diagnostic)
                    mutable.value = mutable.value.copy(startupPending = false, error = feedback.message)
                }
            }
        }
    }

    private fun isPrivateLanAddress(address: String): Boolean =
        TransferTransportResolver.isPrivateLanAddress(address)

    private suspend fun isTcpReachable(address: String, timeoutMs: Int): Boolean =
        TransferTransportResolver.isTcpReachable(address, timeoutMs)

    // Account keys include the profile revision: an edited endpoint must establish
    // a fresh binding. No credentials or server addresses belong in this index.
    private val verifiedInstances by lazy {
        getApplication<Application>().getSharedPreferences("verified-route-instances", 0)
    }

    private suspend fun findAlternateProfile(
        current: ServerProfile,
        targetNetwork: ConnectionMode,
        owner: AccountRecord,
    ): Pair<ServerProfile, AccountRecord>? {
        val instance = verifiedInstanceId(verifiedInstances.getString(owner.key, null)) ?: return null
        val candidates = store.profiles.first().filter {
            it.id != current.id && it.network == targetNetwork && it.backend == current.backend
        }
        for (candidate in candidates) {
            val account = store.accounts(candidate).firstOrNull {
                sameVerifiedPrincipal(instance, owner.userId, verifiedInstances.getString(it.key, null), it.userId)
            } ?: continue
            if (store.token(candidate, account) != null) return candidate to account
        }
        return null
    }

    private fun isOnWifiNetwork(): Boolean =
        TransferTransportResolver.isOnWifiOrEthernet(getApplication())

    private fun hasSystemVpn(): Boolean =
        TransferTransportResolver.hasSystemVpn(getApplication())

    private suspend fun hasEmbeddedTailnetCandidate(): Boolean {
        if (embeddedNetwork.hasSavedAccount()) return true
        val status = runCatching { embeddedNetwork.status() }.getOrNull() ?: return false
        return status.authenticated || status.connected || status.state in setOf("Starting", "Running")
    }

    private data class SmartRouteResolution(
        val profile: ServerProfile,
        val account: AccountRecord,
        val notice: String,
        val transport: ConnectionMode,
        val original: Pair<ServerProfile, AccountRecord>?,
    )

    private suspend fun resolveSmartNetworkProfile(
        profile: ServerProfile,
        account: AccountRecord,
    ): SmartRouteResolution? {
        val onWifi = isOnWifiNetwork()
        return when (profile.network) {
            ConnectionMode.DIRECT -> {
                if (!isPrivateLanAddress(profile.address)) return null
                // On Wi-Fi/Ethernet, stay direct only when the LAN address actually responds.
                if (onWifi && isTcpReachable(profile.address, timeoutMs = 280)) return null
                // On cellular with a system VPN active, allow direct only when the LAN address responds through that VPN.
                if (!onWifi && hasSystemVpn() && isTcpReachable(profile.address, timeoutMs = 500)) return null
                val tailnet = findAlternateProfile(profile, ConnectionMode.TAILNET, account)
                if (tailnet != null) {
                    return SmartRouteResolution(
                        profile = tailnet.first,
                        account = tailnet.second,
                        notice = "当前不在局域网，已自动切换至 Tailscale 连接",
                        transport = ConnectionMode.TAILNET,
                        original = profile to account,
                    )
                }
                // Same-address LAN ↔ Tailscale fallback when user has only one saved LAN profile.
                if (hasEmbeddedTailnetCandidate()) {
                    SmartRouteResolution(
                        profile = profile,
                        account = account,
                        notice = "当前不在局域网，已自动切换至 Tailscale 通道",
                        transport = ConnectionMode.TAILNET,
                        original = null,
                    )
                } else null
            }
            ConnectionMode.TAILNET -> {
                if (!onWifi) return null
                val lan = findAlternateProfile(profile, ConnectionMode.DIRECT, account)
                    ?.takeIf { isPrivateLanAddress(it.first.address) }
                if (lan != null && isTcpReachable(lan.first.address, timeoutMs = 280)) {
                    return SmartRouteResolution(
                        profile = lan.first,
                        account = lan.second,
                        notice = "检测到局域网服务可达，已自动切换至内网直连",
                        transport = ConnectionMode.DIRECT,
                        original = profile to account,
                    )
                }
                // Same-address Tailscale → LAN直连 shortcut when the profile itself uses a LAN IP.
                if (isPrivateLanAddress(profile.address) && isTcpReachable(profile.address, timeoutMs = 280)) {
                    SmartRouteResolution(
                        profile = profile,
                        account = account,
                        notice = "检测到局域网可达，已自动切换至内网直连",
                        transport = ConnectionMode.DIRECT,
                        original = null,
                    )
                } else null
            }
        }
    }

    fun connect(url: String, username: String, password: String, network: String = "direct") {
        val profile = mutable.value.profile
        connectDraft(profile?.name ?: android.net.Uri.parse(url).host.orEmpty(), url, profile?.backend ?: BackendKind.NAS, username, password, network)
    }
    fun connectDraft(name: String, url: String, backend: BackendKind, username: String, password: String, network: String, rememberPassword: Boolean = false) {
        val draft = (mutable.value.profile ?: ServerProfile(name = name, address = url)).copy(name = name, address = url, backend = backend,
            network = if (network == "tailnet") ConnectionMode.TAILNET else ConnectionMode.DIRECT)
        connectTo(draft, username, password, null, rememberPassword = rememberPassword)
    }
    fun restore(account: AccountRecord) {
        val profile = mutable.value.profile ?: return
        startupJob?.cancel()
        operation?.cancel()
        val expected = generation
        mutable.value = mutable.value.copy(busy = true, stage = "正在选择连接线路", error = null, activeTransport = null)
        startupJob = viewModelScope.launch {
            val resolved = try { resolveSmartNetworkProfile(profile, account) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
            if (generation != expected) return@launch
            if (resolved == null) connectTo(profile, account.username, "", account, automatic = false)
            else connectTo(
                resolved.profile,
                resolved.account.username,
                "",
                resolved.account,
                automatic = false,
                initialNotice = resolved.notice,
                original = resolved.original,
                transportOverride = resolved.transport,
            )
        }
    }
    private fun connectTo(draft: ServerProfile, username: String, password: String, restored: AccountRecord?, automatic: Boolean = false, rememberPassword: Boolean = false, initialNotice: String? = null,
                          original: Pair<ServerProfile, AccountRecord>? = null,
                          transportOverride: ConnectionMode? = null) {
        if (!automatic) startupJob?.cancel()
        operation?.cancel(); generation++
        closeSession(); navigation.clear()
        val expected = generation
        val initialTransport = transportOverride ?: draft.network
        mutable.value = mutable.value.copy(startupPending = automatic, connected = false, busy = true,
            stage = if (restored == null) "正在登录服务器" else "正在准备连接", error = null, notice = null,
            selected = null, image = null, mediaQueue = null, previewScope = "", serverLabel = "",
            path = "/", wirePath = "/", files = emptyList(), permissions = ServerPermissions(),
            fileLayout = FileLayout.COVER, searchDisplayed = false, activeTransport = initialTransport)
        operation = viewModelScope.launch {
            var opened: NasSession? = null
            var phase = LoginPhase.LOCAL_RECORDS
            try {
                closing?.join()
                val profile = if (restored == null) store.save(draft) else {
                    val current = store.profile(draft.id)
                    check(current != null && current.sourceRevision == restored.sourceRevision &&
                        current.id == restored.profileId && current.address == draft.address && current.network == draft.network) {
                        "服务器档案已变化，请重新连接"
                    }
                    current
                }
                var effectiveNetwork = transportOverride ?: profile.network
                var effectiveNotice = initialNotice
                if (effectiveNetwork == ConnectionMode.DIRECT && isPrivateLanAddress(profile.address) && !isOnWifiNetwork()) {
                    val lanReachable = isTcpReachable(profile.address, timeoutMs = if (hasSystemVpn()) 1000 else 600)
                    if (!lanReachable) {
                        if (restored != null && transportOverride == null && hasEmbeddedTailnetCandidate()) {
                            effectiveNetwork = ConnectionMode.TAILNET
                            effectiveNotice = "当前使用移动网络，已自动切换至 Tailscale 通道"
                        } else {
                            throw IllegalStateException("当前使用移动网络，无法直连内网地址，请连接 Wi-Fi 或启用 Tailscale")
                        }
                    }
                }
                mutable.value = mutable.value.copy(activeTransport = effectiveNetwork)
                currentCoroutineContext().ensureActive()
                if (effectiveNetwork == ConnectionMode.TAILNET) {
                    phase = LoginPhase.EMBEDDED_NETWORK
                    mutable.value = mutable.value.copy(stage = "正在连接 Tailscale 节点")
                    var status = if (restored == null) embeddedNetwork.status() else embeddedNetwork.start()
                    if (restored != null) {
                        networkActivated = true
                        var polls = 0
                        try {
                            kotlinx.coroutines.withTimeout(20_000) {
                                while (!status.connected && status.state !in setOf("NeedsLogin", "NeedsMachineAuth", "Error")) {
                                    delay(80); polls++
                                    status = embeddedNetwork.status()
                                    if (polls == 25) mutable.value = mutable.value.copy(stage = "正在等待 Tailscale 网络就绪")
                                }
                            }
                        } catch (_: kotlinx.coroutines.TimeoutCancellationException) { throw IllegalStateException("内嵌节点尚未连接，请检查网络并重试。") }
                        observeNetwork()
                    }
                    networkMutable.value = status
                    if (!status.connected) throw IllegalStateException("请先连接并登录 Tailscale")
                    mutable.value = mutable.value.copy(stage = "Tailscale 节点已就绪，正在建立通道")
                } else {
                    mutable.value = mutable.value.copy(stage = "正在连接服务器")
                }
                phase = if (restored != null) LoginPhase.RESTORE else LoginPhase.SIGN_IN
                mutable.value = mutable.value.copy(stage = if (restored != null) "正在验证登录状态" else "正在登录服务器")
                val prefetchedDir = restored?.let { store.directory(it) }
                if (original != null && restored != null) {
                    // Verify with this endpoint's own saved token before reading any files.
                    val expectedInstance = verifiedInstances.getString(original.second.key, null)
                    val token = store.token(profile, restored) ?: error("保存的登录已失效，请重新输入密码")
                    val candidate = NasSession.restore(profile, token, restored.userId, transportNetwork = effectiveNetwork)
                    opened = candidate
                    val instance = withTimeoutOrNull(5000) {
                        verifiedInstanceId(candidate.request("GET", "/api/instance").opt("id"))
                    }
                    check(sameVerifiedPrincipal(expectedInstance, original.second.userId, instance, candidate.identity.id)) {
                        "登录来源已变化"
                    }
                }
                val verifyEndpoint = if (prefetchedDir != null && prefetchedDir.path != "/") {
                    val encoded = prefetchedDir.wirePath.ifEmpty {
                        prefetchedDir.path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                    }
                    "/api/resources$encoded?dimensions=1"
                } else "/api/resources/?dimensions=1"
                var verifiedDirDirectly = prefetchedDir != null && prefetchedDir.path != "/"
                val saved = restored?.let { target ->
                    suspend fun attemptRestore(endpoint: String): SavedSession {
                        val backoffs = if (effectiveNetwork == ConnectionMode.TAILNET) {
                            longArrayOf(250L, 450L, 750L, 1100L, 1600L, 2200L)
                        } else {
                            longArrayOf(250L)
                        }
                        var lastError: Exception? = null
                        for (attempt in 0..backoffs.size) {
                            try {
                                val verified = opened
                                return if (verified != null) SavedSession(verified, verified.request("GET", endpoint))
                                else restoreSavedSession(store, profile, target, verificationEndpoint = endpoint, transportNetwork = effectiveNetwork)
                            } catch (err: Exception) {
                                if (err is CancellationException) throw err
                                currentCoroutineContext().ensureActive()
                                val retryable = if (err is ServiceException) err.status in setOf(408, 502, 503, 504)
                                    else loginFailureFeedback(err, LoginPhase.RESTORE, true).reason == "NETWORK"
                                if (!retryable || attempt >= backoffs.size) throw err
                                if (effectiveNetwork == ConnectionMode.DIRECT && isPrivateLanAddress(profile.address) &&
                                    (!isOnWifiNetwork() || !isTcpReachable(profile.address, 400))) {
                                    throw err
                                }
                                lastError = err
                                val label = if (effectiveNetwork == ConnectionMode.TAILNET) {
                                    "正在等待 Tailscale 加密隧道就绪 (${attempt + 1}/${backoffs.size})…"
                                } else {
                                    "网络波动，正在重新连接…"
                                }
                                mutable.value = mutable.value.copy(stage = label)
                                delay(backoffs[attempt])
                            }
                        }
                        throw lastError ?: IllegalStateException("暂时无法连接服务器")
                    }
                    try {
                        attemptRestore(verifyEndpoint)
                    } catch (dirError: Exception) {
                        if (verifiedDirDirectly && dirError is ServiceException && dirError.status in setOf(403, 404)) {
                            verifiedDirDirectly = false
                            attemptRestore("/api/resources/?dimensions=1")
                        } else throw dirError
                    }
                }
                mutable.value = mutable.value.copy(stage = "正在载入文件库")
                opened = saved?.api ?: NasSession.login(profile, username, password)
                if (generation != expected) return@launch
                // A restored token is accepted only after an authenticated read.
                phase = LoginPhase.VERIFY
                val root = saved?.verification ?: opened.request("GET", "/api/resources/?dimensions=1")
                if (generation != expected) return@launch
                phase = LoginPhase.SAVE_LOGIN
                val account = store.saveLogin(profile, opened.identity.id, opened.identity.username, opened.token())
                if (restored == null) store.rememberPassword(profile, account, password.takeIf { rememberPassword })
                opened.persistTokens { token -> store.refreshToken(profile, account, token); Unit }
                val bound = SessionContext(profile, account, opened, expected)
                val accounts = store.accounts(profile)
                val directory = prefetchedDir ?: store.directory(account)
                if (generation != expected) return@launch
                phase = LoginPhase.ACTIVATE
                store.activate(profile, account, bound.owner)
                if (generation != expected) return@launch
                context = bound
                activeTransportNetwork = effectiveNetwork
                TransferTransportResolver.setActiveTransport(profile.id, effectiveNetwork)
                phase = LoginPhase.DIRECTORY
                favorites.bind(bound)
                tags.bind(bound)
                tasks.bind(bound)
                operationHistory.bind(bound)
                recentAccess.bind(bound)
                fileChecksum.bind(bound)
                documents.bind(bound)
                archives.bind(bound)
                archiveEntry.bind(bound)
                serverSettings.bind(bound)
                shell.bind(bound)
                documentEdits.bind(bound)
                accountSettings.bind(bound)
                adminUsers.bind(bound)
                trash.bind(bound)
                fileOperations.bind(bound)
                storageTools.bind(bound)
                recentJob?.cancel()
                recentLocalEntries = emptyList(); recentCloudEntries = null
                recentJob = viewModelScope.launch { history.recent(account).collect { entries ->
                    if (context === bound) { recentLocalEntries = entries.distinctBy { it.resourceKey }; publishRecentPlayback() }
                } }
                mutable.value = mutable.value.copy(connected = true, profile = profile, accounts = accounts, serverLabel = "${profile.name} · ${account.username}", busy = true, stage = "正在读取目录", notice = effectiveNotice,
                    health = bound.api.sessionHealth.value, recoveryInProgress = false, recoveryNeedsPassword = false, recoveryError = null,
                    previewScope = opened.id, accountName = account.username, fileLayout = directory?.fileLayout ?: FileLayout.COVER, permissions = opened.identity.permissions)
                if (foreground) startSessionSync(bound)
                if (original == null) viewModelScope.launch {
                    // Prove this binding again. A legacy or malformed response must
                    // not silently reuse a previous server's identity at this URL.
                    val id = try {
                        verifiedInstanceId(bound.api.request("GET", "/api/instance").opt("id"))
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { null }
                    if (sessionCurrent(bound)) verifiedInstances.edit().putString(account.key, id).apply()
                }
                // Background token renewal so cold-start stays fast without blocking UI
                if (restored != null) {
                    viewModelScope.launch {
                        runCatching { opened.refreshAuthentication() }
                    }
                }
                if (verifiedDirDirectly && directory != null) {
                    applyDirectory(root, directory.path, directory.wirePath, bound)
                } else if (directory == null || directory.path == "/") {
                    applyDirectory(root, "/", "/", bound)
                } else if (restored != null) {
                    // The saved directory already failed verification with 403/404.
                    applyDirectory(root, "/", "/", bound)
                    if (generation == expected) mutable.value = mutable.value.copy(notice = "上次的目录已不可用，已打开根目录")
                } else try { loadDirectory(directory.path, directory.wirePath, bound) } catch (error: Exception) {
                    if (error !is ServiceException || error.status !in setOf(403, 404)) throw error
                    applyDirectory(root, "/", "/", bound)
                    if (generation == expected) mutable.value = mutable.value.copy(notice = "上次的目录已不可用，已打开根目录")
                }
                if (generation == expected && context == bound) {
                    mutable.value = mutable.value.copy(startupPending = false)
                }
            } catch (error: Exception) {
                if (error !is CancellationException && generation == expected) {
                    if (original != null && context == null && phase < LoginPhase.ACTIVATE) {
                        val (previous, account) = original
                        val originalDeadLan = previous.network == ConnectionMode.DIRECT &&
                            isPrivateLanAddress(previous.address) && !isOnWifiNetwork()
                        if (!originalDeadLan) {
                            connectTo(previous, account.username, "", account, automatic = true)
                            return@launch
                        }
                    }
                    val feedback = loginFailureFeedback(error, phase, restoring = restored != null)
                    if (restored != null && context == null && phase < LoginPhase.ACTIVATE &&
                        transportOverride == null && draft.network == ConnectionMode.DIRECT &&
                        isPrivateLanAddress(draft.address) && feedback.reason == "NETWORK" &&
                        embeddedNetwork.hasSavedAccount()
                    ) {
                        connectTo(
                            draft = draft,
                            username = restored.username,
                            password = "",
                            restored = restored,
                            automatic = automatic,
                            initialNotice = "当前不在局域网，已自动切换至 Tailscale 通道",
                            transportOverride = ConnectionMode.TAILNET,
                        )
                        return@launch
                    }
                    android.util.Log.w("LoginRecovery", feedback.diagnostic)
                    val message = if (feedback.reason == "EMBEDDED_NETWORK") networkError(error) else feedback.message
                    closeSession()
                    mutable.value = mutable.value.copy(startupPending = false, connected = false, busy = false, stage = "", error = message)
                }
            } finally {
                val release = opened
                if (release != null && release != context?.api) cleanup.launch { release.close() }
            }
        }
    }
    fun selectProfile(profile: ServerProfile?) {
        disconnect()
        val expected = generation
        mutable.value = mutable.value.copy(profile = profile, editorVersion = mutable.value.editorVersion + 1, busy = profile != null, stage = if (profile != null) "正在读取档案" else "")
        if (profile != null) operation = viewModelScope.launch {
            try {
                val accounts = store.accounts(profile)
                // Choosing a server does not select one of several identities.
                val onlyAccount = accounts.singleOrNull()?.takeIf { store.token(profile, it) != null }
                if (generation == expected) {
                    mutable.value = mutable.value.copy(accounts = accounts, busy = false, stage = "")
                    if (onlyAccount != null) restore(onlyAccount)
                }
            }
            catch (error: Exception) { if (error !is CancellationException && generation == expected) mutable.value = mutable.value.copy(busy = false, error = "无法读取档案账号，请重试") }
        }
    }
    fun saveDraft(name: String, address: String, backend: BackendKind, network: String) {
        operation?.cancel(); val expected = ++generation
        val draft = (mutable.value.profile ?: ServerProfile(name = name, address = address)).copy(name = name, address = address, backend = backend,
            network = if (network == "tailnet") ConnectionMode.TAILNET else ConnectionMode.DIRECT)
        mutable.value = mutable.value.copy(busy = true, stage = "正在保存档案", error = null)
        operation = viewModelScope.launch {
            try { val profile = store.save(draft); val accounts = store.accounts(profile); if (expected == generation) mutable.value = mutable.value.copy(profile = profile, accounts = accounts, busy = false, stage = "") }
            catch (error: Exception) { if (error !is CancellationException && expected == generation) mutable.value = mutable.value.copy(busy = false, stage = "", error = sanitizeUserErrorMessage(error, "无法保存档案")) }
        }
    }
    fun removeProfile(profile: ServerProfile) {
        selectProfile(null); val expected = generation
        operation = viewModelScope.launch { try { store.remove(profile) } catch (error: Exception) { if (error !is CancellationException && generation == expected) mutable.value = mutable.value.copy(error = "无法移除档案，请重试") } }
    }
    private suspend fun loadDirectory(path: String, wire: String, bound: SessionContext) {
        val encoded = wire.ifEmpty { path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") } }
        applyDirectory(bound.api.request("GET", "/api/resources$encoded?dimensions=1"), path, wire, bound)
    }
    private fun directoryCacheKey(bound: SessionContext, path: String, wire: String): String =
        "${bound.owner}\u0000${wire.ifEmpty { path }}"
    private suspend fun applyDirectory(data: JSONObject, path: String, wire: String, bound: SessionContext) {
        val files = directoryFiles(data)
        currentCoroutineContext().ensureActive()
        if (sessionCurrent(bound)) {
            directoryCache.put(directoryCacheKey(bound, path, wire), files)
            store.saveDirectory(bound.account, path, wire)
            currentCoroutineContext().ensureActive()
            if (sessionCurrent(bound)) {
                if (pendingDirectory == (path to wire)) pendingDirectory = null
                mutable.value = mutable.value.copy(busy = false, stage = "", path = path, wirePath = wire, files = files, error = null)
                recentAccess.record(ResourceRef(path, wire, data.optString("name").ifEmpty { path.substringAfterLast('/').ifEmpty { "/" } }, true, "", 0))
            }
        }
    }
    private suspend fun directoryFiles(data: JSONObject): List<ResourceRef> = withContext(Dispatchers.Default) {
        val items = data.optJSONArray("items") ?: error("服务器返回了不支持的目录格式")
        (0 until items.length()).map { index ->
            if (index % 128 == 0) ensureActive()
            val item = items.getJSONObject(index)
            ResourceRef(item.optString("path"), item.optString("wirePath"), item.optString("name"), item.optBoolean("isDir"), item.optString("type"), item.optLong("size"), item.optString("modified"), previewWidth = item.optJSONObject("resolution")?.optInt("width") ?: 0, previewHeight = item.optJSONObject("resolution")?.optInt("height") ?: 0, riskLevel = item.optString("riskLevel"))
        }.sortedWith(compareByDescending<ResourceRef> { it.directory }.thenBy { it.name.lowercase() })
    }

    fun directoryItems(): List<ResourceRef> = mutable.value.let { presentFiles(it.files, it.selectedFileCategories, it.fileOrder).filter { file -> tags.matches(file) } }
    fun fileCategory(value: FileCategory) = fileCategories(if (value == FileCategory.ALL) emptySet() else setOf(value))
    fun fileCategories(values: Set<FileCategory>) {
        val selected = values - FileCategory.ALL
        mutable.value = mutable.value.copy(fileCategory = selected.singleOrNull() ?: FileCategory.ALL, fileCategories = selected)
    }
    fun fileOrder(value: FileOrder) {
        val dirKey = "${mutable.value.previewScope}|${mutable.value.wirePath}"
        io.github.kkwans.nasfilebrowser.ui.FileVisibilityRules.setDirectorySortOrder(getApplication(), dirKey, value.name)
        mutable.value = mutable.value.copy(fileOrder = value)
    }
    fun restoreFileOrder(value: FileOrder) { mutable.value = mutable.value.copy(fileOrder = value) }
    fun open(file: ResourceRef) = openFrom(file, directoryItems(), MediaQueueSource.DIRECTORY)
    fun startFileCreation(sourceScope: String) {
        val bound = context ?: return
        if (sourceScope != bound.api.id || mutable.value.busy || !mutable.value.permissions.create) return
        val operations = fileOperations.state.value
        if (operations.changing || operations.creation != null || operations.transfer != null || operations.batchRename != null) return
        documentEdits.startCreate(DirectoryCrumb("当前目录", mutable.value.path, mutable.value.wirePath), sourceScope)
    }
    fun startZipExport(files: List<ResourceRef>, sourceScope: String) {
        val bound = context ?: return
        if (sourceScope != bound.api.id) return
        downloads.enqueueZip(bound, files) { context === bound && generation == bound.generation }
        tab("downloads")
    }
    fun openShell() {
        val bound = context ?: return
        if (!mutable.value.permissions.execute || shell.state.value.open) return
        rememberNavigationSource(ClientReturnKind.AUXILIARY)
        mutable.value = mutable.value.copy(tab = "shell", searchDisplayed = false)
        shell.open(DirectoryCrumb("当前目录", mutable.value.path, mutable.value.wirePath), bound.api.id)
    }
    fun finishShellNavigation() { if (mutable.value.tab == "shell") restoreNavigationSource(ClientReturnKind.AUXILIARY) }
    fun openArchiveEntry(entry: ArchiveEntry, sourceScope: String) {
        val bound = context ?: return
        val state = archives.state.value
        if (sourceScope != bound.api.id || state.scope != bound.owner) return
        archiveEntry.open(state.file ?: return, state.listing ?: return, entry, sourceScope)
    }
    private var catalogPlayback: CatalogMediaBinding? = null
    private var catalogSelection: CatalogSelection? = null
    private var catalogEpisodeQueueMap: Map<String, Pair<MediaCatalogRef, String>> = emptyMap()
    private var catalogQueueSwitch: Job? = null

    fun isDeviceVideo(file: ResourceRef): Boolean = deviceVideo?.file?.mediaKey == file.mediaKey

    fun isTemporaryContent(file: ResourceRef): Boolean =
        temporaryMedia?.file?.mediaKey == file.mediaKey || isCatalogContent(file) || isDeviceVideo(file)

    /** A result from an older picker cannot replace a subsequently opened video. */
    fun openLocalDeviceBrowser() {
        search.close()
        mutable.value = mutable.value.copy(tab = "local-files", searchDisplayed = false, error = null)
    }

    fun closeLocalDeviceBrowser() {
        mutable.value = mutable.value.copy(tab = "files", error = null)
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun openLocalDeviceMedia(localFile: java.io.File, siblingMedia: List<java.io.File> = emptyList(), existingQueue: MediaQueue? = null) {
        if (!localFile.exists() || !localFile.isFile || !localFile.canRead()) {
            mutable.value = mutable.value.copy(notice = "无法读取该本机文件")
            return
        }
        val audioExts = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma", "alac", "aiff")
        fun toRef(file: java.io.File): ResourceRef {
            val ext = file.extension.lowercase(java.util.Locale.ROOT)
            val kind = if (ext in audioExts) "audio" else "video"
            return ResourceRef("device-file:${file.absolutePath}", "", file.name, false, kind, file.length().coerceAtLeast(0L))
        }
        val ref = toRef(localFile)
        val queue = existingQueue ?: run {
            val candidates = (if (siblingMedia.isNotEmpty()) siblingMedia else listOf(localFile))
                .filter { it.exists() && it.isFile }
                .map(::toRef)
            MediaQueue.snapshot(++queueSequence, "local-device", ref, candidates, MediaQueueSource.DIRECTORY)
        }
        val uri = android.net.Uri.fromFile(localFile)
        val source = DeviceVideo(uri, ref, androidx.media3.datasource.DefaultDataSource.Factory(getApplication()))
        openDeviceVideo(source, autoplay = true, queue = queue)
    }

    fun localVideoPickerToken(): String = "$localVideoPickerInstance/$mediaRequest"

    fun localVideoPickerFailed() {
        mutable.value = mutable.value.copy(notice = "无法打开系统文件选择器，请检查文件管理器")
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun selectedLocalVideo(uri: android.net.Uri?, token: String?) {
        if (uri == null || token == null) return
        val sameInstance = token.substringBeforeLast('/') == localVideoPickerInstance
        if (sameInstance && token != localVideoPickerToken() || !sameInstance && mutable.value.selected != null) {
            mutable.value = mutable.value.copy(notice = "播放来源已变化，请重新选择本机视频")
            return
        }
        if (uri.scheme != android.content.ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank()) {
            mutable.value = mutable.value.copy(notice = "请选择系统文件管理器中的视频")
            return
        }
        val file = ResourceRef("device-video:${java.util.UUID.randomUUID()}", "", "本机视频", false, "video", 0)
        val source = DeviceVideo(uri, file, androidx.media3.datasource.DefaultDataSource.Factory(getApplication()))
        openDeviceVideo(source, autoplay = true)
    }

    private fun openDeviceVideo(source: DeviceVideo, autoplay: Boolean, decoderRestore: DecoderReopen? = null, queue: MediaQueue? = null) {
        startupJob?.cancel()
        search.close(); operation?.cancel(); documents.close()
        val request = ++mediaRequest
        pendingOpenFromPlayer = mutable.value.selected != null
        pendingMediaOpen = request
        endPlayback()
        decoderRetry = decoderRestore
        deviceVideo = source
        mutable.value = mutable.value.copy(startupPending = false, selected = source.file, image = null, mediaQueue = queue,
            busy = true, stage = "正在打开本机视频", error = null, progressStatus = null)
        operation = viewModelScope.launch {
            try {
                mediaClosing?.join()
                val file = withContext(Dispatchers.IO) {
                    if (source.uri.scheme == "file") {
                        val path = requireNotNull(source.uri.path) { "文件路径无效" }
                        val local = java.io.File(path)
                        require(local.exists() && local.isFile && local.canRead()) { "本机文件不可用" }
                        source.file.copy(name = local.name.ifBlank { source.file.name }, size = local.length().coerceAtLeast(0L),
                            modified = local.lastModified().toString())
                    } else {
                        localVideoMetadata(getApplication<Application>().contentResolver, source.uri, source.file.path)
                    }
                }
                currentCoroutineContext().ensureActive()
                if (mediaRequest != request || deviceVideo !== source) return@launch
                val prepared = source.copy(file = file)
                deviceVideo = prepared
                mutable.value = mutable.value.copy(selected = file, busy = false, stage = "", progressStatus = null)
                val restore = decoderRestore?.takeIf {
                    val previous = it.device
                    it.matchesCurrentSelection() && previous != null && previous.uri == source.uri &&
                        previous.factory === source.factory && file.name == previous.file.name &&
                        file.size == previous.file.size && file.modified == previous.file.modified
                }
                val setupFailed = if (restore != null) {
                    openDecoderRestoring(source.uri.toString(), restore, source.factory)
                } else {
                    player.open(source.uri.toString(), 0, autoplayOnAdmission(request, pausedOpenRequest, foreground, autoplay),
                        playbackPreferences.videoDecodePolicy.value, source.factory)
                    false
                }
                pendingMediaOpen = null; pendingOpenFromPlayer = false
                finishDecoderOpen(restore, setupFailed)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (mediaRequest == request) {
                    pendingMediaOpen = null; pendingOpenFromPlayer = false
                    mutable.value = mutable.value.copy(busy = false, stage = "", error = "无法读取本机视频，请检查文件是否可用或重新选择")
                }
            }
        }
    }

    internal fun isCatalogContent(file: ResourceRef): Boolean =
        catalogSelection != null && mutable.value.selected?.mediaKey == file.mediaKey

    internal fun currentCatalogSourceId(): String? = catalogSelection?.variant?.let {
        "${it.editionId}/${it.variantId}/${it.bindingId}"
    }

    internal fun currentCatalogRef(): MediaCatalogRef? = catalogSelection?.variant?.ref

    internal fun openCatalogVideo(repository: MediaLibraryRepository, selected: MediaCatalogVariant,
        fromStart: Boolean = false, checkpoint: MediaCatalogContinue? = null, workTitle: String? = null,
        existingQueue: MediaQueue? = null) =
        openCatalogVideo(repository, selected, fromStart, checkpoint, workTitle, existingQueue, decoderRestore = null, bypassDerpGuard = false)

    private fun openCatalogVideo(repository: MediaLibraryRepository, selected: MediaCatalogVariant,
        fromStart: Boolean, checkpoint: MediaCatalogContinue?, workTitle: String?,
        existingQueue: MediaQueue?, decoderRestore: DecoderReopen?, bypassDerpGuard: Boolean = false) {
        val bound = context ?: return
        val canRebindSameAccount = selected.ref.scope.account == MediaAccountScope(
            bound.profile.id,
            bound.profile.sourceRevision,
            bound.account.key,
            bound.api.identity.id,
        )
        if (catalogRepository?.first !== bound || catalogRepository?.second !== repository ||
            selected.ref.scope != repository.scope) {
            if (!canRebindSameAccount) return
        }
        if (decoderRestore == null && !bypassDerpGuard) {
            if (!guardHeavyTailscaleTransfer("播放视频") {
                openCatalogVideo(repository, selected, fromStart, checkpoint, workTitle, existingQueue, decoderRestore = null, bypassDerpGuard = true)
            }) return
        }
        operation?.cancel()
        val request = ++mediaRequest
        pendingMediaOpen = null
        pendingOpenFromPlayer = false
        documents.close()
        endPlayback()
        decoderRetry = decoderRestore
        // Player chrome needs display metadata. These IDs are never resolved as
        // file paths or used to create a file-history record.
        val displayTitle = catalogPlaybackDisplayName(selected.displayName, workTitle)
        val display = ResourceRef("", "/@catalog/${selected.ref.libraryId}/${selected.variantId}",
            displayTitle, false, selected.contentType, selected.size)
        catalogSelection = CatalogSelection(repository, selected, fromStart, checkpoint, displayTitle)
        if (existingQueue == null) catalogEpisodeQueueMap = emptyMap()
        mutable.value = mutable.value.copy(selected = display, image = null, mediaQueue = existingQueue,
            busy = true, stage = "正在打开片源", error = null, progressStatus = null)
        operation = viewModelScope.launch {
            var acquired: CatalogPlaybackLease? = null
            try {
                mediaClosing?.join()
                val activeRepo = if (catalogRepository?.first === bound && catalogRepository?.second === repository &&
                    selected.ref.scope == repository.scope) repository else mediaLibraryRepository(bound)
                var activeVariant = selected
                var activeCheckpoint = checkpoint
                if (activeRepo !== repository || activeVariant.ref.scope != activeRepo.scope) {
                    val freshRef = activeRepo.catalogRef(selected.ref.libraryId, selected.ref.itemId)
                    val refreshed = (activeRepo.playbackVariants(freshRef) as? MediaReadResult.Success)?.value?.items.orEmpty()
                    activeVariant = refreshed.firstOrNull {
                        it.available && it.editionId == selected.editionId &&
                            it.variantId == selected.variantId && it.bindingId == selected.bindingId
                    } ?: defaultAvailableCatalogVariant(refreshed) ?: run {
                        if (sessionCurrent(bound) && mediaRequest == request) {
                            mutable.value = mutable.value.copy(busy = false, stage = "", error = "片源暂不可用，请刷新影视详情后重试")
                        }
                        return@launch
                    }
                    activeCheckpoint = null
                }
                val cacheReady = try {
                    cache.awaitReady()
                    true
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (err: Exception) {
                    if (BuildConfig.DEBUG) android.util.Log.w("FilewayCatalogOpen",
                        "req=$request stage=cache_not_ready type=${err.javaClass.name}, falling back to direct")
                    false
                }
                currentCoroutineContext().ensureActive()
                if (!sessionCurrent(bound) || mediaRequest != request) return@launch
                if (BuildConfig.DEBUG) android.util.Log.i("FilewayCatalogOpen", "req=$request stage=resolvePlayback_start weak=${activeVariant.weakIdentity}")
                var resolutionResult = activeRepo.resolvePlayback(activeVariant, trackProgress = true,
                    fromStart = fromStart, checkpoint = activeCheckpoint)
                if (resolutionResult is MediaReadResult.Failure && activeCheckpoint != null &&
                    (resolutionResult.error.kind == MediaFailureKind.CONFLICT ||
                        resolutionResult.error.status == 409 ||
                        resolutionResult.error.kind == MediaFailureKind.INVALID_RESPONSE)) {
                    android.util.Log.w("FilewayCatalogOpen", "req=$request stale checkpoint, retrying without continueRevision")
                    activeCheckpoint = null
                    resolutionResult = activeRepo.resolvePlayback(activeVariant, trackProgress = true,
                        fromStart = fromStart, checkpoint = null)
                }
                var resolved = when (resolutionResult) {
                    is MediaReadResult.Success -> resolutionResult.value
                    is MediaReadResult.Failure -> {
                        android.util.Log.w("FilewayCatalogOpen",
                            "req=$request stage=resolvePlayback_fail kind=${resolutionResult.error.kind} status=${resolutionResult.error.status} unknown=${resolutionResult.error.mutationMayHaveCommitted}")
                        if (sessionCurrent(bound) && mediaRequest == request) {
                            mutable.value = mutable.value.copy(busy = false, stage = "",
                                error = when {
                                    activeCheckpoint != null && resolutionResult.error.kind == MediaFailureKind.CONFLICT -> "续播进度已更新，请返回影视首页刷新后再试"
                                    resolutionResult.error.mutationMayHaveCommitted -> "未收到片源确认，请重试"
                                    resolutionResult.error.kind == MediaFailureKind.AUTHENTICATION -> "登录状态已失效，请重新登录"
                                    resolutionResult.error.kind == MediaFailureKind.FORBIDDEN -> "当前账号无权播放此片源"
                                    resolutionResult.error.kind == MediaFailureKind.NOT_FOUND -> "片源不存在或已被移动，请刷新影视库"
                                    resolutionResult.error.kind == MediaFailureKind.NETWORK -> "网络连接不稳定，请检查网络或线路后重试"
                                    else -> "片源暂不可用，请重试或选择其他片源"
                                })
                        }
                        return@launch
                    }
                }
                if (BuildConfig.DEBUG) android.util.Log.i("FilewayCatalogOpen",
                    "req=$request stage=openPlaybackLease_start size=${resolved.size} weak=${resolved.weakIdentity}")
                val connection = try {
                    activeRepo.openPlaybackLease(resolved)
                } catch (transient: Exception) {
                    if (transient is CancellationException ||
                        !(transient is io.github.kkwans.nasfilebrowser.core.TransportException || transient is java.io.IOException)) {
                        throw transient
                    }
                    android.util.Log.w("FilewayCatalogOpen", "req=$request openPlaybackLease transient retry type=${transient.javaClass.simpleName}")
                    delay(350L)
                    currentCoroutineContext().ensureActive()
                    if (!sessionCurrent(bound) || mediaRequest != request) return@launch
                    val retried = activeRepo.resolvePlayback(activeVariant, trackProgress = true,
                        fromStart = fromStart, checkpoint = null)
                    resolved = (retried as? MediaReadResult.Success)?.value ?: throw transient
                    activeRepo.openPlaybackLease(resolved)
                }
                acquired = connection
                currentCoroutineContext().ensureActive()
                if (!sessionCurrent(bound) || mediaRequest != request) return@launch
                val verified = activeVariant.takeIf { it.matchesAdmission(resolved) }
                if (BuildConfig.DEBUG) android.util.Log.i("FilewayCatalogOpen",
                    "req=$request stage=cache_prepare_start verified=${verified != null} size=${resolved.size}")
                val cacheIdentity = resolved.pictureVersion().cacheIdentity(activeVariant.mappingRevision, verified != null)
                val sourceFactory = if (cacheReady) videoStreamCache.prepare(
                    bound.owner, cacheIdentity,
                    "${activeVariant.ref.libraryId}/${activeVariant.ref.itemId}/${activeVariant.editionId}/${activeVariant.variantId}/${activeVariant.bindingId}",
                    connection.url, resolved.size, null, 0L, 0L,
                    ready = { sessionCurrent(bound) && mediaRequest == request && player.state.value.firstFrameRendered },
                    playbackPosition = { player.state.value.positionMs }) else null
                if (!sessionCurrent(bound) || mediaRequest != request) return@launch
                // Cache preparation can suspend. Recheck the account and device before using this admission.
                if (BuildConfig.DEBUG) android.util.Log.i("FilewayCatalogOpen", "req=$request stage=playbackEndpoint_check")
                checkNotNull(activeRepo.playbackEndpoint(resolved))
                // A fresh lease owns its timeline. Never seek it to a position from the old session.
                val restore = decoderRestore?.takeIf {
                    verified != null && it.catalogVariant === verified && it.matchesCurrentSelection()
                }?.let { it.copy(player = it.player.copy(positionMs = connection.startPositionMs)) }
                if (BuildConfig.DEBUG) android.util.Log.i("FilewayCatalogOpen",
                    "req=$request stage=player_open restore=${restore != null} startMs=${connection.startPositionMs}")
                val setupFailed = if (restore != null) {
                    openDecoderRestoring(connection.url, restore, sourceFactory)
                } else {
                    player.open(connection.url, connection.startPositionMs,
                        autoplay = autoplayOnAdmission(request, pausedOpenRequest, foreground, wantsPlay = true),
                        videoDecodePolicy = playbackPreferences.videoDecodePolicy.value, dataSourceFactory = sourceFactory)
                    false
                }
                catalogSelection = CatalogSelection(activeRepo, activeVariant, fromStart = false, checkpoint = null,
                    displayTitle = catalogSelection?.displayTitle ?: displayTitle)
                val progress = CatalogWatchReporter(connection, player.state.value.mediaGeneration)
                val maintenance = launch {
                    launch {
                        connection.progressSyncFailed.collect { failed ->
                            if (sessionCurrent(bound) && mediaRequest == request) {
                                val status = "影视断点暂未同步"
                                if (failed || mutable.value.progressStatus == status)
                                    mutable.value = mutable.value.copy(progressStatus = status.takeIf { failed })
                            }
                        }
                    }
                    try { connection.maintain() } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        if (sessionCurrent(bound) && mediaRequest == request) {
                            mutable.value = mutable.value.copy(notice = "片源连接未能续期，若无法继续播放请重试")
                        }
                    }
                }
                catalogPlayback = CatalogMediaBinding(connection, progress, maintenance, sourceFactory, verified)
                acquired = null
                mutable.value = mutable.value.copy(selected = display.copy(size = resolved.size), busy = false, stage = "")
                finishDecoderOpen(restore, setupFailed)
                if (existingQueue == null) {
                    launch {
                        populateCatalogEpisodeQueue(bound, activeRepo, activeVariant, request)
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) {
                    android.util.Log.w("FilewayCatalogOpen",
                        "req=$request stage=cancelled active=${currentCoroutineContext().isActive} session=${sessionCurrent(bound)} busy=${mutable.value.busy}")
                    // The repository also uses cancellation to reject an obsolete device session.
                    if (currentCoroutineContext().isActive && sessionCurrent(bound) && mediaRequest == request && mutable.value.busy)
                        mutable.value = mutable.value.copy(busy = false, stage = "",
                            error = "片源确认已中断，请返回影视详情重新选择片源")
                    throw error
                }
                android.util.Log.w("FilewayCatalogOpen",
                    "req=$request stage=exception type=${error.javaClass.simpleName} status=${(error as? ServiceException)?.status}")
                if (sessionCurrent(bound) && mediaRequest == request) {
                    val userError = when {
                        error is ServiceException && error.status in setOf(401, 403) -> "登录状态已失效或无片源权限，请重新登录"
                        error is ServiceException && error.status == 404 -> "片源不存在或已被移动，请刷新影视库"
                        error is io.github.kkwans.nasfilebrowser.core.TransportException || error is java.io.IOException ->
                            sanitizeUserErrorMessage(error, "网络连接失败，无法打开片源，请检查网络后重试")
                        else -> sanitizeUserErrorMessage(error, "无法打开片源，请重试或选择其他片源")
                    }
                    mutable.value = mutable.value.copy(busy = false, stage = "", error = userError)
                }
            } finally {
                acquired?.release()
            }
        }
    }
    internal fun openUGreenVideo(repository: MediaLibraryRepository, video: UGreenVideo, file: UGreenFile, resumeMs: Long, bypassDerpGuard: Boolean = false) {
        val bound = context ?: return
        if (catalogRepository?.first !== bound || catalogRepository?.second !== repository) return
        if (!bypassDerpGuard) {
            if (!guardHeavyTailscaleTransfer("播放视频") {
                openUGreenVideo(repository, video, file, resumeMs, bypassDerpGuard = true)
            }) return
        }
        operation?.cancel()
        val request = ++mediaRequest
        pendingMediaOpen = null
        pendingOpenFromPlayer = false
        documents.close()
        endPlayback()
        val display = ResourceRef("", "/@ugreen/${video.libraryId}/${video.id}", video.name, false, "video/x-matroska", file.size)
        mutable.value = mutable.value.copy(selected = display, image = null, mediaQueue = null,
            busy = true, stage = "正在打开绿联片源", error = null, progressStatus = null)
        operation = viewModelScope.launch {
            var acquired: PreviewLease? = null
            try {
                mediaClosing?.join()
                currentCoroutineContext().ensureActive()
                if (!sessionCurrent(bound) || mediaRequest != request) return@launch
                ugreenRetry = UGreenRetry(request, repository.scope, video, file, resumeMs)
                val playback = when (val result = repository.ugreenPlayback(video.libraryId, video.id, file.id,
                    expectedRevision = video.sourceRevision)) {
                    is MediaReadResult.Success -> result.value
                    is MediaReadResult.Failure -> {
                        if (sessionCurrent(bound) && mediaRequest == request) {
                            if (result.error.kind in setOf(MediaFailureKind.CONFLICT, MediaFailureKind.FORBIDDEN,
                                    MediaFailureKind.AUTHENTICATION, MediaFailureKind.NOT_FOUND)) {
                                discardUGreenRetry()
                            } else mutable.value = mutable.value.copy(
                                busy = false, stage = "", error = "绿联片源暂不可用，请重试。")
                        }
                        return@launch
                    }
                }
                val asset = bound.api.assetLease(playback.url)
                acquired = asset
                currentCoroutineContext().ensureActive()
                if (!sessionCurrent(bound) || mediaRequest != request) return@launch
                temporaryMedia = TemporaryMediaBinding(bound, display, asset)
                player.open(asset.url, resumeMs.coerceAtLeast(0), autoplay = foreground,
                    videoDecodePolicy = playbackPreferences.videoDecodePolicy.value)
                player.restrictPictureSource("当前临时片源无法确认重开后的文件身份，暂不支持 SDR 调节")
                acquired = null
                mutable.value = mutable.value.copy(busy = false, stage = "", ugreenReturnVideo = video)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (sessionCurrent(bound) && mediaRequest == request) mutable.value = mutable.value.copy(
                    busy = false, stage = "", error = "无法打开绿联片源，请重试。")
            } finally {
                acquired?.release()
            }
        }
    }

    fun consumeUGreenReturnVideo() {
        if (mutable.value.ugreenReturnVideo != null) mutable.value = mutable.value.copy(ugreenReturnVideo = null)
    }

    fun closeTemporaryContent() {
        val previous = temporaryMedia ?: return
        temporaryMedia = null
        cleanup.launch { previous.asset.release() }
    }
    private fun openTemporaryContent(bound: SessionContext, original: ResourceRef, asset: PreviewLease, kind: ArchiveEntryKind) {
        if (context !== bound || generation != bound.generation || archiveEntry.state.value.archive?.mediaKey != archives.state.value.file?.mediaKey) {
            cleanup.launch { asset.release() }; return
        }
        operation?.cancel(); val request = ++mediaRequest; pendingMediaOpen = null; pendingOpenFromPlayer = false
        documents.close(); endPlayback()
        val file = original.copy(wirePath = "/@archive-preview/${java.util.UUID.randomUUID()}/${original.wirePath}")
        mutable.value = mutable.value.copy(selected = null, image = null, mediaQueue = null, busy = true, stage = "正在打开包内文件", error = null)
        operation = viewModelScope.launch {
            var transferred = false
            try {
                mediaClosing?.join(); currentCoroutineContext().ensureActive()
                check(context === bound && generation == bound.generation && mediaRequest == request)
                temporaryMedia = TemporaryMediaBinding(bound, file, asset); transferred = true
                mutable.value = mutable.value.copy(busy = false, stage = "", progressStatus = "包内临时预览")
                when (kind) {
                    ArchiveEntryKind.IMAGE -> mutable.value = mutable.value.copy(image = file)
                    ArchiveEntryKind.VIDEO, ArchiveEntryKind.AUDIO -> {
                        mutable.value = mutable.value.copy(selected = file)
                        player.open(asset.url, 0, autoplay = foreground, videoDecodePolicy = playbackPreferences.videoDecodePolicy.value)
                        player.restrictPictureSource("当前临时片源无法确认重开后的文件身份，暂不支持 SDR 调节")
                        observeTransfer(bound, asset.url)
                    }
                    else -> documents.openAsset(file, asset, bound.api.id)
                }
            } catch (error: Exception) {
                if (error !is CancellationException && context === bound && mediaRequest == request)
                    mutable.value = mutable.value.copy(busy = false, stage = "", error = "包内文件打开失败，请返回压缩包重试")
                if (transferred) closeTemporaryContent()
            } finally { if (!transferred) asset.release() }
        }
    }
    fun verifyDocumentDirectory(parent: DirectoryCrumb) {
        navigateToDirectory(parent.path, parent.wirePath ?: SearchResult.encodePath(parent.path))
    }
    fun openRemotePath(path: String) = openRemotePathWithWire(path, "")
    fun openFavorite(item: Favorite, sourceScope: String) {
        val bound = context ?: return
        val collection = favorites.state.value
        if (sourceScope != bound.owner || collection.scope != sourceScope) return
        val current = collection.items.firstOrNull { it.id == item.id && it.wirePath == item.wirePath && it.path == item.path } ?: return
        if (!current.openable) {
            mutable.value = mutable.value.copy(error = "收藏原始路径无法确认，请刷新收藏或升级服务器")
            return
        }
        openRemotePathWithWire(current.path, current.wirePath)
    }
    private fun openRemotePathWithWire(path: String, requestedWire: String) {
        val bound = context ?: return
        if (mutable.value.busy) return
        operation?.cancel()
        mutable.value = mutable.value.copy(busy = true, stage = "正在确认文件来源", error = null)
        operation = viewModelScope.launch {
            try {
                val wire = requestedWire.ifEmpty { SearchResult.encodePath(path) }
                val data = bound.api.request("GET", "/api/resources$wire?metadata=1")
                currentCoroutineContext().ensureActive()
                check(context === bound && generation == bound.generation)
                val actualPath = data.optString("path", path)
                check(actualPath == path) { "文件路径已变化，请重新选择" }
                if (requestedWire.isNotEmpty()) {
                    val confirmed = favoritePathIdentity(actualPath, data.optString("wirePath").takeIf { it.isNotEmpty() }, if (data.has("wirePath")) true else null)
                    check(confirmed.openable && favoriteWireIdentity(confirmed.wirePath) == favoriteWireIdentity(requestedWire)) { "服务器返回的原始路径与所选资源不一致，请刷新核对" }
                }
                val file = ResourceRef(path, data.optString("wirePath").ifEmpty { wire }, data.optString("name").ifEmpty { path.substringAfterLast('/') },
                    data.getBoolean("isDir"), data.optString("type"), data.optLong("size"), data.optString("modified"))
                mutable.value = mutable.value.copy(busy = false, stage = "")
                if (file.directory) openQueued(file, null)
                else openQueued(file, MediaQueue.snapshot(++queueSequence, bound.account.key, file, listOf(file), MediaQueueSource.SINGLE))
            } catch (error: Exception) {
                if (error !is CancellationException && context === bound) mutable.value = mutable.value.copy(
                    busy = false, stage = "", error = sanitizeUserErrorMessage(error, "文件无法打开，请重试"))
            }
        }
    }
    private fun openSearchResult(file: ResourceRef) = openFrom(file, search.mediaSnapshot(), MediaQueueSource.SEARCH)
    fun openTagged(file: ResourceRef, candidates: List<ResourceRef>, sourceScope: String) {
        val bound = context ?: return
        if (sourceScope != bound.owner || tags.state.value.scope != sourceScope || tags.state.value.paths.none { it.file?.mediaKey == file.mediaKey }) return
        openFrom(file, candidates, MediaQueueSource.TAGGED)
    }
    fun download(file: ResourceRef) {
        val bound = context ?: return
        if (!guardHeavyTailscaleTransfer("下载文件") {
            if (context === bound) downloads.enqueue(bound, file) { context === bound && generation == bound.generation }
        }) return
        downloads.enqueue(bound, file) { context === bound && generation == bound.generation }
    }
    fun beginUploadSelection(): Boolean {
        val bound = context ?: return false
        val current = mutable.value
        if (current.busy || fileOperations.state.value.changing || trash.state.value.changing) return false
        return uploads.begin(bound, DirectoryCrumb("当前目录", current.path, current.wirePath))
    }
    fun openUploadedFile(item: UploadRecord) {
        val bound = context
        if (bound == null || bound.profile.id != item.profileId || bound.profile.sourceRevision != item.sourceRevision || bound.account.key != item.accountKey) {
            uploads.reportError("请先连接这项上传原来的服务器和账号，再查看服务器文件")
            return
        }
        openContainingDirectory(ResourceRef(item.targetPath, item.targetWire, item.targetPath.substringAfterLast('/'), false, "", item.expectedSize))
    }
    fun downloadFiles(files: List<ResourceRef>, onCreated: (ResourceRef) -> Unit = {}) {
        val bound = context ?: return
        val snapshot = files.toList()
        if (!guardHeavyTailscaleTransfer("批量下载") {
            if (context === bound) downloads.enqueueAll(bound, snapshot, { context === bound && generation == bound.generation }, onCreated)
        }) return
        downloads.enqueueAll(bound, snapshot, { context === bound && generation == bound.generation }, onCreated)
    }
    fun startFileTransfer(files: List<ResourceRef>, action: FileTransferAction, sourceScope: String) {
        val current = mutable.value
        if (!current.connected || current.busy || trash.state.value.changing || current.previewScope != sourceScope) return
        fileOperations.startTransfer(files, action, DirectoryCrumb("当前目录", current.path, current.wirePath))
    }
    fun showFileTask(id: String? = null) {
        if (mutable.value.tab != "tasks") rememberNavigationSource(if (id == null) ClientReturnKind.AUXILIARY else ClientReturnKind.TASK_DETAIL)
        if (mutable.value.image != null) closeImage()
        if (mutable.value.selected != null) leavePlayer()
        taskCenterSection(TaskCenterSection.BACKGROUND)
        tasks.filter(TaskFilter(category = "file"))
        id?.let(tasks::select)
    }
    fun startDirectoryCreation(sourceScope: String) {
        val current = mutable.value
        if (!current.connected || current.busy || trash.state.value.changing || current.previewScope != sourceScope) return
        fileOperations.startDirectoryCreation(DirectoryCrumb("当前目录", current.path, current.wirePath))
    }
    fun openExistingCreationDirectory() {
        val draft = fileOperations.state.value.creation ?: return
        val directory = draft.existing ?: return
        fileOperations.closeDirectoryCreation()
        navigation.addLast(mutable.value.path to mutable.value.wirePath)
        browse(directory.path, directory.wirePath!!)
    }
    fun openTransferDestination() {
        val target = fileOperations.state.value.lastDestination ?: return
        if (target.path == mutable.value.path) retry() else openRemotePath(target.path)
    }
    private fun downloadRef(item: DownloadRecord) = ResourceRef(item.path, item.wirePath, item.name, false, item.type, item.expectedSize, item.modified, item.id)
    fun openDownload(item: DownloadRecord) {
        val file = downloadRef(item)
        val candidates = downloads.state.value.items.filter { it.localUri.isNotEmpty() && (it.complete || downloadRef(it).mediaKind() == MediaKind.VIDEO) }.map(::downloadRef)
        openQueued(file, MediaQueue.snapshot(++queueSequence, "local-downloads", file, candidates, MediaQueueSource.DOWNLOADED))
    }
    fun downloadMedia(requests: List<io.github.kkwans.nasfilebrowser.download.MediaDownloadRequest>) {
        val bound = context ?: return
        if (!guardHeavyTailscaleTransfer("下载媒体") {
            if (context === bound) downloads.enqueueMedia(bound, requests) { context === bound && generation == bound.generation }
        }) return
        downloads.enqueueMedia(bound, requests) { context === bound && generation == bound.generation }
    }
    private fun openFrom(file: ResourceRef, candidates: List<ResourceRef>, source: MediaQueueSource) {
        val bound = context ?: return
        openQueued(file, MediaQueue.snapshot(++queueSequence, bound.account.key, file, candidates, source))
    }
    private suspend fun populateCatalogEpisodeQueue(
        bound: SessionContext,
        repository: MediaLibraryRepository,
        selected: MediaCatalogVariant,
        request: Long,
    ) {
        val epDetail = (repository.catalogDetail(selected.ref) as? MediaReadResult.Success)?.value as? MediaCatalogDetail.Complete ?: return
        val item = epDetail.detail.item
        if (item.kind != MediaItemKind.EPISODE) return
        val seasonId = item.parentId?.takeIf(String::isNotBlank) ?: return
        val seasonRef = selected.ref.withItemId(seasonId)
        val seasonDetail = (repository.catalogDetail(seasonRef) as? MediaReadResult.Success)?.value as? MediaCatalogDetail.Complete ?: return
        val seriesId = seasonDetail.detail.item.parentId?.takeIf(String::isNotBlank) ?: return
        val seriesRef = selected.ref.withItemId(seriesId)
        val episodes = mutableListOf<MediaCatalogEpisode>()
        var cursor: MediaCatalogCursor? = null
        var pages = 0
        do {
            if (!sessionCurrent(bound) || mediaRequest != request) return
            val page = (repository.episodesById(seriesRef, seasonId, limit = 100, cursor = cursor) as? MediaReadResult.Success)?.value ?: return
            episodes += page.items
            cursor = page.nextCursor
            if (cursor != null && ++pages >= 64) return
        } while (cursor != null)
        if (!sessionCurrent(bound) || mediaRequest != request) return
        val refs = LinkedHashMap<String, Pair<MediaCatalogRef, String>>(episodes.size)
        val queueItems = episodes.map { ep ->
            val keyPath = "catalog-ep:${ep.ref.libraryId}/${ep.ref.itemId}"
            val label = if (ep.episodeNumber > 0) {
                "第 ${ep.episodeNumber} 集" + ep.card.title.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
            } else {
                ep.card.title.ifBlank { "剧集" }
            }
            refs[keyPath] = ep.ref to label
            ResourceRef(
                path = keyPath,
                wirePath = "/@catalog/${ep.ref.libraryId}/${ep.ref.itemId}",
                name = label,
                directory = false,
                type = "video/mp4",
                size = 0L,
            )
        }
        val currentPath = "catalog-ep:${selected.ref.libraryId}/${selected.ref.itemId}"
        val currentItem = queueItems.firstOrNull { it.path == currentPath } ?: return
        val queue = MediaQueue.snapshot(++queueSequence, "catalog-episodes", currentItem, queueItems, MediaQueueSource.DIRECTORY) ?: return
        if (!sessionCurrent(bound) || mediaRequest != request) return
        catalogEpisodeQueueMap = refs
        mutable.value = mutable.value.copy(mediaQueue = queue)
    }

    fun navigateMedia(index: Int) {
        val current = mutable.value.mediaQueue ?: return
        if (current.owner != "local-downloads" && current.owner != "local-device" && current.owner != "catalog-episodes" && current.owner != context?.account?.key) return
        val queue = current.select(index) ?: return
        if (queue.index == mutable.value.mediaQueue?.index) return
        if (queue.owner == "catalog-episodes") {
            val bound = context ?: return
            val repo = catalogRepository?.takeIf { it.first === bound }?.second ?: return
            val (epRef, epTitle) = catalogEpisodeQueueMap[queue.current.path] ?: return
            val request = mediaRequest
            catalogQueueSwitch?.cancel()
            catalogQueueSwitch = viewModelScope.launch {
                val variants = (repo.playbackVariants(epRef) as? MediaReadResult.Success)?.value?.items
                if (!sessionCurrent(bound) || mediaRequest != request || mutable.value.mediaQueue?.snapshotId != current.snapshotId) return@launch
                val chosen = defaultAvailableCatalogVariant(variants.orEmpty())
                if (chosen != null) {
                    openCatalogVideo(repo, chosen, fromStart = false, workTitle = epTitle, existingQueue = queue)
                } else {
                    mutable.value = mutable.value.copy(notice = if (variants == null) "无法读取此集片源，请重试" else "该集暂无可用片源")
                }
            }
            return
        }
        if (queue.owner == "local-device") {
            val localPath = queue.current.path.removePrefix("device-file:")
            openLocalDeviceMedia(java.io.File(localPath), existingQueue = queue)
            return
        }
        if (queue.kind == MediaKind.IMAGE) mutable.value = mutable.value.copy(image = queue.current, mediaQueue = queue, error = null)
        else openQueued(queue.current, queue)
    }
    fun previousMedia() { mutable.value.mediaQueue?.let { navigateMedia(it.index - 1) } }
    fun nextMedia() { mutable.value.mediaQueue?.let { navigateMedia(it.index + 1) } }
    internal data class UGreenRetry(
        val request: Long, val scope: MediaSessionScope, val video: UGreenVideo, val file: UGreenFile, val resumeMs: Long,
    ) {
        fun matches(display: ResourceRef, activeRequest: Long, activeScope: MediaSessionScope): Boolean =
            request == activeRequest && scope == activeScope && (video.sourceRevision ?: 0L) > 0 &&
                display.path.isEmpty() && display.wirePath == "/@ugreen/${video.libraryId}/${video.id}"

        companion object {
            fun isDisplay(file: ResourceRef) = file.path.isEmpty() && file.wirePath.startsWith("/@ugreen/")
        }
    }
    private var ugreenRetry: UGreenRetry? = null

    private fun discardUGreenRetry() {
        ugreenRetry = null
        leavePlayer()
        mutable.value = mutable.value.copy(notice = "无法确认原绿联片源，请刷新影视详情后重新选择片源。")
    }

    fun retryPlayback() {
        if (mutable.value.busy) return
        val file = mutable.value.selected ?: return
        val queue = mutable.value.mediaQueue
        val restore = if ((catalogSelection != null || file.mediaKind() == MediaKind.VIDEO) && !UGreenRetry.isDisplay(file)) {
            decoderRetry ?: pictureSource(player.state.value.mediaGeneration)?.let(::pictureRestore)
        } else null
        catalogSelection?.let { selection ->
            val bound = context ?: return
            val expectedRequest = mediaRequest
            mutable.value = mutable.value.copy(busy = true, stage = "正在重新加载片源", error = null)
            operation?.cancel()
            operation = viewModelScope.launch {
                try {
                    val liveRepo = mediaLibraryRepository(bound)
                    val freshRef = liveRepo.catalogRef(selection.variant.ref.libraryId, selection.variant.ref.itemId)
                    val fetched = (liveRepo.playbackVariants(freshRef) as? MediaReadResult.Success)?.value?.items.orEmpty()
                    val freshVariant = fetched.firstOrNull {
                        it.available && it.editionId == selection.variant.editionId &&
                            it.variantId == selection.variant.variantId && it.bindingId == selection.variant.bindingId
                    } ?: defaultAvailableCatalogVariant(fetched) ?: if (selection.repository === liveRepo) selection.variant else null
                    if (!sessionCurrent(bound) || mediaRequest != expectedRequest) return@launch
                    if (freshVariant == null) {
                        mutable.value = mutable.value.copy(busy = false, stage = "", error = "片源暂不可用，请返回影视详情刷新后再试")
                        return@launch
                    }
                    openCatalogVideo(
                        repository = liveRepo,
                        selected = freshVariant,
                        fromStart = selection.fromStart,
                        checkpoint = null,
                        workTitle = selection.displayTitle,
                        existingQueue = queue?.takeIf { it.owner == "catalog-episodes" },
                        decoderRestore = if (freshVariant === selection.variant) restore else null,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (sessionCurrent(bound) && mediaRequest == expectedRequest) {
                        mutable.value = mutable.value.copy(
                            busy = false,
                            stage = "",
                            error = sanitizeUserErrorMessage(error, "无法重新加载片源，请检查网络后重试"),
                        )
                    }
                }
            }
            return
        }
        deviceVideo?.let { openDeviceVideo(it, autoplay = true, decoderRestore = restore, queue = queue); return }
        if (UGreenRetry.isDisplay(file)) {
            val retry = ugreenRetry
            val repository = catalogRepository?.takeIf { sessionCurrent(it.first) }?.second
            if (repository == null || retry == null || !retry.matches(file, mediaRequest, repository.scope)) {
                discardUGreenRetry()
                return
            }
            val position = player.state.value.positionMs.takeIf { temporaryMedia?.file == file && it > 0 } ?: retry.resumeMs
            openUGreenVideo(repository, retry.video, retry.file, position)
            return
        }
        openQueued(file, queue, decoderRestore = restore)
    }
    suspend fun changeVideoDecoder(value: VideoDecodePolicy) {
        val epoch = player.state.value.mediaGeneration
        val source = pictureSource(epoch)
        if (source == null || source.catalog != null) {
            player.reportDecoderRestoreError(epoch, "当前片源无法切换解码器，请重新打开视频")
            return
        }
        fun ready(): Boolean {
            if (!mutable.value.busy && pictureReopenJob?.isActive != true &&
                player.pictureState.value.phase in setOf(VideoPicturePhase.ORIGINAL, VideoPicturePhase.ACTIVE)) return true
            player.reportDecoderRestoreError(epoch, "画面正在切换，请稍后重试")
            return false
        }
        if (!ready()) return
        playbackPreferences.saveVideoDecodePolicy(value)
        if (!pictureSourceCurrent(source) || !ready()) return
        // Capture after the preference write, retaining pending track choices and the confirmed position.
        val restore = pictureRestore(source) ?: run {
            player.reportDecoderRestoreError(epoch, "尚未取得播放状态，解码策略将在下次打开时生效")
            return
        }
        val queue = mutable.value.mediaQueue
        if (source.device != null) openDeviceVideo(source.device, restore.player.wantsPlay, restore, queue)
        else openQueued(source.local?.let(::downloadRef) ?: requireNotNull(source.remote).file,
            queue, restore.player.wantsPlay, restore)
    }

    private fun DecoderReopen.matchesCurrentSelection(): Boolean =
        selectedKey == mutable.value.selected?.mediaKey && bound === context &&
            (bound == null || sessionCurrent(bound) && bound.api.sessionHealth.value?.code != SessionHealthCode.ACCOUNT_CHANGED)

    /** Called only after the new source has been admitted and its identity checked. */
    private fun openDecoderRestoring(url: String, restore: DecoderReopen,
        factory: androidx.media3.datasource.DataSource.Factory?): Boolean {
        val previous = player.state.value.mediaGeneration
        val setupFailed = try {
            player.openRestoring(url, restore.player,
                autoplayOnAdmission(mediaRequest, pausedOpenRequest, foreground, restore.player.wantsPlay),
                playbackPreferences.videoDecodePolicy.value, factory, picture = restore.picture,
                pictureTransition = restore.picture != null || restore.route.requestSdr,
                requestSdr = restore.route.requestSdr, sdrUseGl = restore.route.useGl)
            false
        } catch (failure: PicturePipelineSetupException) {
            if (restore.picture == null && !restore.route.useGl) throw failure
            true
        }
        val epoch = player.state.value.mediaGeneration
        check(epoch > previous)
        picturePendingRestore = PicturePendingRestore(PictureGeneration(mediaRequest, epoch), restore)
        return setupFailed
    }

    /** Wait for the new catalog progress reporter to be bound before starting any fallback. */
    private fun finishDecoderOpen(restore: DecoderReopen?, setupFailed: Boolean) {
        val epoch = player.state.value.mediaGeneration
        val attempted = decoderRetry != null
        decoderRetry = null
        if (restore == null) {
            if (attempted) player.reportDecoderRestoreError(epoch, "无法确认同一片源版本和授权，未恢复上次的画面、进度和轨道选择")
            return
        }
        if (!setupFailed) {
            startDecoderSubtitles(restore, mediaRequest, epoch)
            return
        }
        if (restore.route.useGl) player.reportSdrToneMappingFailure("SDR 兼容模式不可用，正在恢复原画")
        val source = pictureSource(epoch)
        if (source == null) player.failPictureTransition("画面处理失败，无法确认播放来源，请用自动原画重试")
        else recoverPicturePipeline(source, restore, PictureReopenReason.SETUP_RECOVERY)
    }

    private fun pictureSource(epoch: Long): PicturePlaybackSource? {
        if (pendingMediaOpen != null || player.state.value.mediaGeneration != epoch) return null
        val selected = mutable.value.selected ?: return null
        val raw = playback
        val catalog = catalogPlayback
        val local = localPlayback
        val temporary = temporaryMedia
        val device = deviceVideo
        if (temporary != null) return null
        if (listOf(raw != null, catalog != null, local != null, device != null).count { it } != 1) return null
        val bound = raw?.context ?: context
        if (bound != null && (!sessionCurrent(bound) || bound.api.sessionHealth.value?.code == SessionHealthCode.ACCOUNT_CHANGED)) return null
        if (local != null && bound != null && bound.account.key != local.accountKey) return null
        if (raw != null && raw.file.mediaKey != selected.mediaKey || local != null && local.id != selected.downloadId ||
            device != null && device.file.mediaKey != selected.mediaKey) return null
        val selectedCatalog = catalogSelection
        if (catalog != null && (bound == null || selectedCatalog == null ||
                catalogRepository?.first !== bound || catalogRepository?.second !== selectedCatalog.repository)) return null
        val url = when {
            raw != null -> lease.takeIf(String::isNotBlank)
            catalog != null -> catalog.connection.url
            local != null -> android.net.Uri.Builder().scheme("fileway-download").authority(local.id).appendPath(local.name).build().toString()
            device != null -> device.uri.toString()
            else -> null
        } ?: return null
        val factory = when {
            raw != null -> raw.sourceFactory
            catalog != null -> catalog.sourceFactory
            local != null -> localPlaybackFactory ?: return null
            device != null -> device.factory
            else -> return null
        }
        return PicturePlaybackSource(mediaRequest, epoch, selected.mediaKey, bound, raw, catalog,
            selectedCatalog, local, temporary, device, url, factory)
    }

    private fun pictureSourceCurrent(source: PicturePlaybackSource): Boolean {
        if (mediaRequest != source.request || player.state.value.mediaGeneration != source.epoch ||
            mutable.value.selected?.mediaKey != source.selectedKey || context !== source.bound ||
            playback !== source.remote || catalogPlayback !== source.catalog || catalogSelection !== source.catalogSelection ||
            temporaryMedia !== source.temporary || deviceVideo !== source.device) return false
        if (source.bound != null && (!sessionCurrent(source.bound) ||
                source.bound.api.sessionHealth.value?.code == SessionHealthCode.ACCOUNT_CHANGED)) return false
        if (source.local == null && localPlayback != null || source.local != null &&
            localPlayback?.let { samePictureLocalIdentity(source.local, it) } != true) return false
        return when {
            source.remote != null -> lease == source.url && source.remote.sourceFactory === source.factory
            source.catalog != null -> source.catalog.connection.url == source.url && source.catalog.sourceFactory === source.factory
            source.local != null -> localPlaybackFactory === source.factory
            source.device != null -> source.device.uri.toString() == source.url && source.device.factory === source.factory
            else -> source.temporary?.asset?.url == source.url
        }
    }

    private suspend fun verifyPictureSource(source: PicturePlaybackSource): Boolean {
        source.remote?.let { binding ->
            val current = history.remote(binding.context.api, binding.file.path, binding.file.wirePath)
            return current.identity.isNotBlank() && current.identity == binding.identity
        }
        source.local?.let { original ->
            val current = ClientDatabase.get(getApplication()).downloads().get(original.id)
            return current != null && samePictureLocalIdentity(original, current)
        }
        source.device?.let { original ->
            return withContext(Dispatchers.IO) {
                val resolver = getApplication<Application>().contentResolver
                if (original.uri.scheme == "file") {
                    val local = java.io.File(requireNotNull(original.uri.path))
                    if (!local.isFile || local.length() != original.file.size ||
                        local.lastModified().toString() != original.file.modified) return@withContext false
                    resolver.openAssetFileDescriptor(original.uri, "r")?.use { true } ?: false
                } else {
                    val current = localVideoMetadata(resolver, original.uri, original.file.path)
                    current.name == original.file.name && current.size == original.file.size
                }
            }
        }
        return source.catalog != null
    }

    private fun pictureRestore(source: PicturePlaybackSource): DecoderReopen? {
        if (!pictureSourceCurrent(source)) return null
        val snapshot = player.pictureRestoreSnapshot() ?: return null
        // A raw/download open that failed before READY has no local checkpoint. Retry via normal history.
        if ((source.remote != null || source.local != null) &&
            !picturePositions.canRestore(source.request, player.state.value, picturePendingRestore?.generation)) return null
        val prior = picturePendingRestore?.takeIf { it.generation.owns(source.request, source.epoch) }?.restore
        val priorSources = prior?.sources.orEmpty().associateBy { it.key }
        return DecoderReopen(snapshot, source.remote?.identity, source.local,
            snapshot.externalSources.keys.mapNotNull { subtitleSources[it] ?: priorSources[it] },
            player.pictureState.value.takeIf { it.phase == VideoPicturePhase.ACTIVE }?.adjustments, source.device,
            retainedPictureRoute(player.sdrToneMappingRequested.value, player.sdrToneMappingState.value.phase, prior?.route),
            source.bound, source.selectedKey, source.catalog?.verifiedVariant)
    }

    /** Explicit opt-in; a renderer-only reopen keeps the currently admitted source and its lease. */
    fun setVideoPictureAdjustments(enabled: Boolean, adjustments: VideoPictureAdjustments, expectedGeneration: Long) {
        val previous = player.pictureState.value
        if (expectedGeneration != player.state.value.mediaGeneration || previous.mediaGeneration != expectedGeneration) return
        if (enabled && previous.phase == VideoPicturePhase.ACTIVE) { player.setPictureAdjustments(adjustments); return }
        if (!enabled && previous.phase == VideoPicturePhase.ORIGINAL) return
        if (previous.phase !in setOf(VideoPicturePhase.ORIGINAL, VideoPicturePhase.ACTIVE)) return
        if (enabled && !previous.supported) {
            player.reportPictureRequestError(previous.reason ?: "当前视频不支持画面调节")
            return
        }
        if (player.state.value.ended) {
            player.reportPictureRequestError("播放已结束，请先定位到画面后再切换处理模式")
            return
        }
        if (pictureReopenJob?.isActive == true ||
            player.sdrToneMappingState.value.phase == SdrToneMappingPhase.SWITCHING || !player.state.value.canSavePosition) {
            player.reportPictureRequestError("请等待播放位置、音轨和字幕恢复后再试")
            return
        }
        val source = pictureSource(player.state.value.mediaGeneration)
        if (source == null) { player.reportPictureRequestError("当前播放来源已变化，请重新打开视频"); return }
        player.beginPictureTransition(enabled)
        startPictureReopen(source, if (enabled) adjustments else null, previous, PictureReopenReason.USER)
    }

    private enum class PictureEvent {
        REQUEST, STALE, ALREADY_REQUESTED, BLOCKED, NO_SOURCE, CHECK_SOURCE, REJECTED, REOPENED, SETUP_FAILED, FAILED
    }

    private fun tracePicture(id: Long, event: PictureEvent, epoch: Long, route: PictureRoute?,
        reason: PictureReopenReason, wantsPlay: Boolean? = null) {
        if (!BuildConfig.DEBUG) return
        val state = player.state.value
        val source = when {
            deviceVideo != null -> "device"
            localPlayback != null -> "download"
            catalogPlayback != null -> "catalog"
            playback != null -> "remote"
            temporaryMedia != null -> "preview"
            else -> "unknown"
        }
        android.util.Log.i("FilewayPicture", "time=${android.os.SystemClock.elapsedRealtime()} id=$id event=$event " +
            "reason=$reason route=$route source=$source request=$mediaRequest from=$epoch epoch=${state.mediaGeneration} " +
            "foreground=$foreground positionReady=${state.canSavePosition} wantsPlay=$wantsPlay frame=${state.firstFrameRendered} " +
            "picture=${player.pictureState.value.phase} mapping=${player.sdrToneMappingState.value.phase}")
    }

    fun enableHdrDarkBoost(expectedGeneration: Long) {
        val id = ++pictureOperation
        val state = player.state.value
        val previous = player.pictureState.value
        if (expectedGeneration != state.mediaGeneration || expectedGeneration != previous.mediaGeneration) {
            tracePicture(id, PictureEvent.STALE, expectedGeneration, PictureRoute.GL_SDR, PictureReopenReason.USER)
            return
        }
        val phase = player.sdrToneMappingState.value.phase
        val blocked = pictureSwitchBlocked(state, previous, phase, android.os.Build.VERSION.SDK_INT,
            mutable.value.busy || pictureReopenJob?.isActive == true,
            temporaryPreview = temporaryMedia != null) ?: sdrSourceUnavailable(state.sourceDynamicRange)
        if (blocked != null) {
            tracePicture(id, PictureEvent.BLOCKED, expectedGeneration, PictureRoute.GL_SDR, PictureReopenReason.USER)
            if (previous.phase in setOf(VideoPicturePhase.ORIGINAL, VideoPicturePhase.ACTIVE) &&
                phase != SdrToneMappingPhase.SWITCHING) player.reportPictureRequestError(blocked)
            return
        }
        val source = pictureSource(expectedGeneration) ?: run {
            tracePicture(id, PictureEvent.NO_SOURCE, expectedGeneration, PictureRoute.GL_SDR, PictureReopenReason.USER)
            player.reportPictureRequestError("当前来源暂不支持切换，请重新打开视频"); return
        }
        val darkBoost = VideoPictureAdjustments(
            brightness = 0.14f, contrast = 0.08f, saturation = 0.06f, exposure = 0.48f, warmth = 0f,
        )
        player.beginPictureTransition(enabled = true)
        startPictureReopen(source, darkBoost, previous, PictureReopenReason.USER,
            route = PictureRoute.GL_SDR, operationId = id)
    }

    fun setSdrToneMapping(enabled: Boolean, expectedGeneration: Long) {
        val id = ++pictureOperation
        val route = if (enabled) PictureRoute.DECODER_SDR else PictureRoute.ORIGINAL
        fun trace(event: PictureEvent) = tracePicture(id, event, expectedGeneration, route, PictureReopenReason.USER)
        trace(PictureEvent.REQUEST)
        val state = player.state.value
        val previous = player.pictureState.value
        if (expectedGeneration != state.mediaGeneration || expectedGeneration != previous.mediaGeneration) {
            trace(PictureEvent.STALE)
            return
        }
        val phase = player.sdrToneMappingState.value.phase
        if (player.sdrToneMappingRequested.value == enabled) {
            trace(PictureEvent.ALREADY_REQUESTED)
            if (enabled && phase == SdrToneMappingPhase.UNCONFIRMED)
                player.reportPictureRequestError("SDR 输出尚未确认，请先恢复自动原画再重试")
            return
        }
        val blocked = pictureSwitchBlocked(state, previous, phase, android.os.Build.VERSION.SDK_INT,
            mutable.value.busy || pictureReopenJob?.isActive == true,
            temporaryPreview = temporaryMedia != null) ?: if (enabled) sdrSourceUnavailable(state.sourceDynamicRange) else null
        if (blocked != null) {
            trace(PictureEvent.BLOCKED)
            // A second tap must not replace the first operation's pending status with an error.
            if (previous.phase in setOf(VideoPicturePhase.ORIGINAL, VideoPicturePhase.ACTIVE) &&
                phase != SdrToneMappingPhase.SWITCHING) player.reportPictureRequestError(blocked)
            return
        }
        val source = pictureSource(expectedGeneration) ?: run {
            trace(PictureEvent.NO_SOURCE)
            player.reportPictureRequestError("当前来源暂不支持切换，请重新打开视频"); return
        }
        player.beginPictureTransition(enabled = false)
        startPictureReopen(source, null, previous, PictureReopenReason.USER, route = route, operationId = id)
    }

    private fun recoverPicturePipeline(epoch: Long): Boolean {
        val source = pictureSource(epoch) ?: return false
        val restore = pictureRestore(source) ?: return false
        recoverPicturePipeline(source, restore, PictureReopenReason.RECOVERY)
        return true
    }

    private fun recoverPicturePipeline(source: PicturePlaybackSource, restore: DecoderReopen, reason: PictureReopenReason) {
        val previous = player.pictureState.value
        val route = retainedPictureRoute(player.sdrToneMappingRequested.value,
            player.sdrToneMappingState.value.phase, restore.route)
        player.beginPictureTransition(enabled = false, error = if (route.requestSdr) null else "画面处理失败")
        startPictureReopen(source, null, previous, reason, captured = restore, route = route)
    }

    /** A decoder that did not produce SDR may retry once using the same source and state. */
    private fun fallbackSdrToneMapping(epoch: Long): Boolean {
        val source = pictureSource(epoch) ?: return false
        val restore = pictureRestore(source) ?: return false
        val previous = player.pictureState.value
        player.beginPictureTransition(enabled = false)
        startPictureReopen(source, null, previous, PictureReopenReason.GL_FALLBACK, captured = restore, route = PictureRoute.GL_SDR)
        return true
    }

    private fun startPictureReopen(source: PicturePlaybackSource, target: VideoPictureAdjustments?,
        previous: VideoPictureState, reason: PictureReopenReason, captured: DecoderReopen? = null,
        route: PictureRoute? = null, operationId: Long = ++pictureOperation) {
        val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val owner = coroutineContext[Job]
            var reopening = false
            var prepared: DecoderReopen? = null
            fun reject(message: String) {
                val state = player.state.value
                if (pictureReopenJob !== owner || mediaRequest != source.request || state.mediaGeneration != source.epoch) {
                    tracePicture(operationId, PictureEvent.STALE, source.epoch, route, reason)
                    return
                }
                tracePicture(operationId, PictureEvent.REJECTED, source.epoch, route, reason)
                if (reason == PictureReopenReason.GL_FALLBACK) player.reportSdrToneMappingFailure(message)
                val canKeepPlaying = state.canSavePosition && state.error == null &&
                    previous.phase in setOf(VideoPicturePhase.ORIGINAL, VideoPicturePhase.ACTIVE)
                if (reason.requiresPlaybackRetry(canKeepPlaying)) {
                    if (reason == PictureReopenReason.SETUP_RECOVERY)
                        decoderRetry = captured?.copy(player = captured.player.withCurrentPlayIntent(player.wantsPlay),
                            picture = null, route = PictureRoute.ORIGINAL)
                    val retry = if (player.sdrToneMappingRequested.value) "请用自动原画重试" else "请重试播放"
                    player.failPictureTransition("${state.error ?: message}，$retry")
                } else player.cancelPictureTransition(previous, message)
            }
            try {
                tracePicture(operationId, PictureEvent.CHECK_SOURCE, source.epoch, route, reason)
                do {
                    if (!foreground) pictureForeground.first { it }
                    if (!pictureSourceCurrent(source) || !verifyPictureSource(source) || !pictureSourceCurrent(source)) {
                        reject("视频来源或版本已变化，无法切换画面")
                        return@launch
                    }
                    currentCoroutineContext().ensureActive()
                } while (!foreground)
                if (pictureReopenJob !== owner) return@launch
                val state = player.state.value
                if (reason == PictureReopenReason.USER && (state.ended || !state.canSavePosition)) {
                    reject(if (state.ended) "播放已结束，请先回到片中再切换" else "播放位置尚未确认，请稍后再试")
                    return@launch
                }
                if (reason == PictureReopenReason.USER && route == PictureRoute.DECODER_SDR) {
                    sdrSourceUnavailable(state.sourceDynamicRange)?.let { reject(it); return@launch }
                }
                // A setup exception precedes volume, track and media assignment on the failed engine.
                // Otherwise take the latest user choices, including changes made during preflight.
                val latest = (if (reason == PictureReopenReason.SETUP_RECOVERY) captured else pictureRestore(source) ?: captured)
                    ?: run { reject("无法读取当前播放状态"); return@launch }
                val restore = latest.copy(player = latest.player.withCurrentPlayIntent(player.wantsPlay),
                    picture = target, route = route ?: latest.route)
                prepared = restore
                val policy = player.state.value.videoDecodePolicy
                source.catalog?.progress?.capture(player.state.value, immediate = true)
                val oldSubtitles = subtitleLeases.toList()
                subtitleLeases.clear(); subtitleSources.clear()
                try {
                    reopening = true
                    player.openRestoring(source.url, restore.player, restore.player.wantsPlay,
                        policy, source.factory, picture = target, pictureTransition = true,
                        requestSdr = restore.route.requestSdr, sdrUseGl = restore.route.useGl)
                    val nextEpoch = player.state.value.mediaGeneration
                    check(nextEpoch > source.epoch) { "播放器代次未更新" }
                    if (source.catalog != null && !source.catalog.progress.rebind(source.catalog.connection, source.epoch, nextEpoch)) {
                        player.failPictureTransition("播放会话已变化，请重新打开视频")
                        return@launch
                    }
                    picturePendingRestore = PicturePendingRestore(PictureGeneration(source.request, nextEpoch), restore)
                    tracePicture(operationId, PictureEvent.REOPENED, source.epoch, restore.route, reason, restore.player.wantsPlay)
                    if (reason.recovering && restore.route.requestSdr)
                        player.reportDecoderRestoreError(nextEpoch, "画面增强不可用，已关闭增强并重新请求 SDR 输出")
                    startDecoderSubtitles(restore, source.request, nextEpoch)
                } finally {
                    cleanup.launch { oldSubtitles.forEach { runCatching { it.release() } } }
                }
            } catch (cancelled: CancellationException) {
                reject("画面切换已取消")
                throw cancelled
            }
            catch (failure: Exception) {
                if (pictureReopenJob !== owner || mediaRequest != source.request) return@launch
                val currentEpoch = player.state.value.mediaGeneration
                val retry = source.copy(epoch = currentEpoch)
                val restore = prepared
                if (failure is PicturePipelineSetupException && reopening && restore != null && !reason.recovering &&
                    currentEpoch > source.epoch && pictureSourceCurrent(retry)) {
                    tracePicture(operationId, PictureEvent.SETUP_FAILED, source.epoch, restore.route, reason)
                    if (source.catalog != null && !source.catalog.progress.rebind(source.catalog.connection, source.epoch, currentEpoch)) {
                        player.failPictureTransition("播放会话已变化，请重新打开视频")
                    } else {
                        picturePendingRestore = PicturePendingRestore(PictureGeneration(source.request, currentEpoch), restore)
                        if (restore.route.useGl) player.reportSdrToneMappingFailure("SDR 兼容模式不可用，正在恢复原画")
                        recoverPicturePipeline(retry, restore, PictureReopenReason.SETUP_RECOVERY)
                    }
                } else if (reopening && pictureSourceCurrent(retry)) {
                    tracePicture(operationId, PictureEvent.FAILED, source.epoch, route, reason)
                    decoderRetry = restore?.copy(picture = null, route = PictureRoute.ORIGINAL)
                    val message = if (restore?.route?.requestSdr == true) "SDR 兼容模式未能启动，请用自动原画重试"
                        else "无法重建播放器，请重试播放"
                    player.failPictureTransition(message)
                } else {
                    reject(when {
                        failure is SecurityException || failure is ServiceException && failure.status in setOf(401, 403) ->
                            "无法确认视频读取权限，请重新选择片源"
                        source.device != null -> "本机视频暂时无法读取"
                        source.local != null -> "无法确认下载文件，请检查本机存储"
                        else -> "暂时无法确认视频来源，请检查连接"
                    })
                }
            }
        }
        val superseded = pictureReopenJob
        pictureReopenJob = job
        superseded?.cancel()
        job.start()
    }
    private fun openQueued(file: ResourceRef, queue: MediaQueue?, autoplay: Boolean = true, decoderRestore: DecoderReopen? = null, bypassDerpGuard: Boolean = false) {
        if (file.downloadId.isNotEmpty()) { openLocal(file, queue, autoplay, decoderRestore); return }
        if (isBrowsableArchive(file)) {
            val bound = context ?: return
            search.cancel(); operation?.cancel(); mediaRequest++; pendingMediaOpen = null; pendingOpenFromPlayer = false; endPlayback(); documents.close()
            mutable.value = mutable.value.copy(selected = null, image = null, mediaQueue = null, busy = false, stage = "", error = null)
            archives.open(file, bound.api.id)
            archives.setVisible(foreground)
            return
        }
        if (file.directory) {
            navigateToDirectory(file.path, file.wirePath)
        } else if (file.mediaKind() in setOf(MediaKind.VIDEO, MediaKind.AUDIO)) {
            val bound = context ?: return
            if (decoderRestore == null && !bypassDerpGuard) {
                val actionLabel = if (file.mediaKind() == MediaKind.AUDIO) "播放音频" else "播放视频"
                if (!guardHeavyTailscaleTransfer(actionLabel) {
                    openQueued(file, queue, autoplay, decoderRestore = null, bypassDerpGuard = true)
                }) return
            }
            search.cancel()
            operation?.cancel(); val expected = generation; val request = ++mediaRequest
            // Preserve the entry context when a queued selection supersedes an
            // initial open that has not completed yet.
            pendingOpenFromPlayer = if (pendingMediaOpen != null) pendingOpenFromPlayer else mutable.value.selected != null
            pendingMediaOpen = request
            documents.close()
            mutable.value = mutable.value.copy(selected = file, image = null, mediaQueue = queue, busy = true, stage = if (file.mediaKind() == MediaKind.AUDIO) "正在打开音频" else "正在打开视频", error = null)
            operation = viewModelScope.launch {
                try {
                    endPlayback()
                    decoderRetry = decoderRestore
                    mediaClosing?.join()
                    currentCoroutineContext().ensureActive()
                    if (generation != expected || mediaRequest != request || context != bound) return@launch
                    val remote = history.remote(bound.api, file.path, file.wirePath)
                    val key = file.wirePath.ifEmpty { file.path }
                    val local = history.local(bound.account, key, remote.identity)
                    val resume = PlaybackHistory.resume(local, remote)
                    try { cache.awaitReady() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (err: Exception) {
                        if (BuildConfig.DEBUG) android.util.Log.w("FilewayCatalogOpen",
                            "req=$request stage=queued_cache_not_ready type=${err.javaClass.name}")
                    }
                    currentCoroutineContext().ensureActive()
                    if (generation != expected || mediaRequest != request || context !== bound) return@launch
                    // A cached broker lease independently downloads 2 MiB blocks and
                    // reads ahead. Media3 already owns the raw video's byte window.
                    // Keep the authenticated broker but only use its cache for audio.
                    val video = file.mediaKind() == MediaKind.VIDEO
                    val url = bound.api.lease(file.path, file.wirePath,
                        cacheKey = if (video) "" else bound.account.key + "/" + remote.identity)
                    if (generation != expected || mediaRequest != request || context != bound) { cleanup.launch { NativeTransport.call(JSONObject().put("op", "revoke").put("url", url)) }; return@launch }
                    revokeLease(); lease = url
                    val writer = PlaybackWriter(history, bound.api) { snapshot, failure -> viewModelScope.launch {
                        val current = playback
                        if (mediaRequest == request && current?.context == bound && current.file.wirePath.ifEmpty { current.file.path } == key && current.identity == remote.identity &&
                            (snapshot == null || lastSaved == (snapshot.positionMs to snapshot.durationMs))) {
                            val message = when (snapshot?.sync) {
                                ProgressSync.SYNCED -> "续播已同步"
                                ProgressSync.IDENTITY_CHANGED -> "文件已变化，旧进度仅保留本机"
                                ProgressSync.UNSUPPORTED -> "续播已保存本机，此路径无法远端同步"
                                ProgressSync.PENDING -> "续播已保存本机，待同步"
                                null -> if (failure != null) "续播保存失败，请重试" else null
                            }
                            if (snapshot == null && failure != null) lastSaved = null
                            mutable.value = mutable.value.copy(progressStatus = message)
                        }
                    } }
                    playback = PlaybackBinding(bound, file, remote.identity, writer)
                    pendingMediaOpen = null
                    pendingOpenFromPlayer = false
                    lastSaved = null
                    mutable.value = mutable.value.copy(selected = file, busy = false, stage = "", progressStatus = null)
                    val sourceFactory = if (video)
                        videoStreamCache.prepare(bound.owner, remote.identity, key, url, -1L, null, 0L, 0L,
                            verifyRawVersion = true,
                            ready = { generation == expected && mediaRequest == request && context === bound && player.state.value.firstFrameRendered },
                            playbackPosition = { player.state.value.positionMs }) else null
                    if (generation != expected || mediaRequest != request || context !== bound) return@launch
                    playback?.takeIf { it.context === bound && it.identity == remote.identity }?.sourceFactory = sourceFactory
                    val restore = decoderRestore?.takeIf {
                        it.matchesCurrentSelection() && it.bound === bound &&
                            remote.identity.isNotBlank() && it.remoteIdentity == remote.identity
                    }
                    val setupFailed = if (restore != null) {
                        openDecoderRestoring(url, restore, sourceFactory)
                    } else {
                        player.open(url, resume, autoplay = autoplayOnAdmission(request, pausedOpenRequest, foreground, autoplay),
                            videoDecodePolicy = playbackPreferences.videoDecodePolicy.value,
                            dataSourceFactory = sourceFactory)
                        false
                    }
                    observeTransfer(bound, url)
                    saveTimer?.cancel()
                    saveTimer = viewModelScope.launch { while (true) { delay(10_000); if (player.state.value.playing) saveProgress() } }
                    finishDecoderOpen(restore, setupFailed)
                } catch (error: Exception) {
                    if (error !is CancellationException && generation == expected && mediaRequest == request) {
                        pendingMediaOpen = null
                        pendingOpenFromPlayer = false
                        mutable.value = mutable.value.copy(busy = false, stage = "", error = "无法打开视频，请重试或选择其他视频")
                    }
                }
            }
        } else if (file.mediaKind() == MediaKind.IMAGE) {
            search.cancel(); operation?.cancel(); mediaRequest++; pendingMediaOpen = null; pendingOpenFromPlayer = false; endPlayback()
            mutable.value = mutable.value.copy(selected = null, image = file, mediaQueue = queue, busy = false, stage = "", error = null)
        } else {
            val bound = context ?: return
            search.cancel(); operation?.cancel(); mediaRequest++; pendingMediaOpen = null; pendingOpenFromPlayer = false; endPlayback()
            mutable.value = mutable.value.copy(selected = null, image = null, mediaQueue = null, busy = false, stage = "", error = null)
            documents.open(file, bound.api.id)
        }
    }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun openLocal(file: ResourceRef, queue: MediaQueue?, autoplay: Boolean, decoderRestore: DecoderReopen? = null) {
        search.close(); operation?.cancel(); documents.close()
        val request = ++mediaRequest
        pendingOpenFromPlayer = mutable.value.selected != null
        pendingMediaOpen = request
        mutable.value = mutable.value.copy(selected = file.takeIf { it.mediaKind() in setOf(MediaKind.VIDEO, MediaKind.AUDIO) }, image = null, mediaQueue = queue,
            busy = true, stage = "正在打开本机文件", error = null)
        operation = viewModelScope.launch {
            try {
                endPlayback()
                decoderRetry = decoderRestore
                mediaClosing?.join()
                val item = ClientDatabase.get(getApplication()).downloads().get(file.downloadId) ?: error("下载记录已移除")
                currentCoroutineContext().ensureActive()
                if (mediaRequest != request) return@launch
                check(item.localUri.isNotEmpty()) { "文件仍在准备，请稍后打开" }
                when (file.mediaKind()) {
                    MediaKind.IMAGE -> {
                        check(item.complete) { "图片下载完成后即可查看" }
                        mutable.value = mutable.value.copy(image = file, selected = null, busy = false, stage = "", progressStatus = null)
                    }
                    MediaKind.VIDEO, MediaKind.AUDIO -> {
                        if (!item.complete) {
                            mutable.value = mutable.value.copy(stage = "正在准备播放索引")
                            try { withContext(Dispatchers.IO) { io.github.kkwans.nasfilebrowser.download.DownloadIndex.get(getApplication()).prepare(item) } }
                            catch (failure: Exception) { if (failure is CancellationException) throw failure }
                            currentCoroutineContext().ensureActive()
                            if (mediaRequest != request) return@launch
                        }
                        val database = ClientDatabase.get(getApplication())
                        val bound = context?.takeIf { sessionCurrent(it) && it.account.key == item.accountKey }
                        val remote = bound?.let {
                            localPlaybackProgressOrNull {
                                if (item.mediaDownload) MediaDownloadProgress.remote(it.api, item)
                                else history.remote(it.api, item.path, item.wirePath)
                            }
                        }
                        val identity = DownloadPlaybackProgress.sourceIdentity(item)
                            .ifBlank { remote?.identity ?: item.progressIdentity }
                        val account = bound?.account ?: database.profiles().account(item.accountKey)
                        val local = account?.takeIf { identity.isNotBlank() }?.let {
                            history.local(it, item.mediaProgressKey.ifBlank { item.wirePath.ifEmpty { item.path } }, identity)
                        }
                        val legacy = DownloadPlaybackProgress.snapshot(item, identity)
                        val effectiveLocal = listOfNotNull(local, legacy).maxByOrNull { it.updatedAt }
                        val resume = if (identity.isBlank()) item.positionMs else DownloadPlaybackProgress.resume(
                            effectiveLocal, remote, item.positionMs, item.progressUpdatedAt, identity
                        )
                        val prepared = if (identity != item.progressIdentity) {
                            database.downloads().playback(item.id, item.positionMs, item.durationMs, identity, item.progressUpdatedAt)
                            item.copy(progressIdentity = identity)
                        } else item
                        if (local == null && legacy != null && (remote == null || legacy.updatedAt > remote.updatedAt)) {
                            history.save(legacy)
                        }
                        currentCoroutineContext().ensureActive()
                        if (mediaRequest != request) return@launch
                        localPlayback = prepared; lastSaved = null
                        mutable.value = mutable.value.copy(selected = file, busy = false, stage = "",
                            progressStatus = if (identity.isBlank()) "续播仅保存本机" else "续播将自动同步", downloadBytesPerSecond = 0)
                        val uri = android.net.Uri.Builder().scheme("fileway-download").authority(item.id).appendPath(item.name).build().toString()
                        val original = decoderRestore?.local
                        val restore = decoderRestore?.takeIf {
                            it.matchesCurrentSelection() && original != null && samePictureLocalIdentity(original, item)
                        }
                        val localSourceFactory = DownloadDataSource.Factory(getApplication())
                        localPlaybackFactory = localSourceFactory
                        val setupFailed = if (restore != null) {
                            openDecoderRestoring(uri, restore, localSourceFactory)
                        } else {
                            player.open(uri, resume, autoplayOnAdmission(request, pausedOpenRequest, foreground, autoplay),
                                playbackPreferences.videoDecodePolicy.value, localSourceFactory)
                            false
                        }
                        saveTimer = viewModelScope.launch { while (true) { delay(10_000); if (player.state.value.playing) saveProgress() } }
                        // The reopen is now established; subtitle restoration must not
                        // keep the initial-open navigation flags alive.
                        pendingMediaOpen = null; pendingOpenFromPlayer = false
                        finishDecoderOpen(restore, setupFailed)
                    }
                    null -> {
                        check(item.complete) { "文档下载完成后即可内置查看" }
                        check(documentPreviewKind(downloadRef(item)) != DocumentPreviewKind.OTHER) { "此文件请从下载页面使用系统应用打开" }
                        mutable.value = mutable.value.copy(selected = null, image = null, mediaQueue = null, busy = false, stage = "", progressStatus = null)
                        documents.openLocal(item)
                    }
                }
                pendingMediaOpen = null; pendingOpenFromPlayer = false
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (mediaRequest == request) {
                    pendingMediaOpen = null; pendingOpenFromPlayer = false
                    mutable.value = mutable.value.copy(busy = false, stage = "", error = sanitizeUserErrorMessage(failure, "无法打开本机文件，请检查下载目录"))
                    if (file.mediaKind() !in setOf(MediaKind.VIDEO, MediaKind.AUDIO)) downloads.reportError(sanitizeUserErrorMessage(failure, "本机文件无法打开"))
                }
            }
        }
    }
    private fun browse(path: String, wire: String, preserveSearch: Boolean = returnNavigation.keepsSearch(navigationScope())) {
        val bound = context ?: return
        val read = ++directoryRead
        pendingDirectory = path to wire
        if (preserveSearch) search.cancel() else {
            search.close()
            mutable.value = mutable.value.copy(searchDisplayed = false)
        }
        operation?.cancel()
        val cachedFiles = directoryCache.get(directoryCacheKey(bound, path, wire))
        if (cachedFiles != null) {
            mutable.value = mutable.value.copy(busy = false, stage = "", path = path, wirePath = wire, files = cachedFiles, error = null)
        } else {
            mutable.value = mutable.value.copy(busy = true, stage = "正在读取目录", error = null)
        }
        operation = viewModelScope.launch {
            try {
                loadDirectory(path, wire, bound)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                if (sessionCurrent(bound) && directoryRead == read) directoryFailure(path, wire, failure)
            }
        }
    }

    private fun directoryFailure(path: String, wire: String, failure: Exception) {
        val status = (failure as? ServiceException)?.status
        val denied = status == 401 || status == 403 || status == 404
        val current = mutable.value
        val sameDirectory = current.path == path && current.wirePath == wire
        // A rejected parent can invalidate cached children and other spellings
        // of an opaque path. Never serve them from this session's LRU again.
        if (denied) directoryCache.evictAll()
        val hide = denied && (sameDirectory || status == 401)
        val message = when (status) {
            403 -> "当前账号无权访问此目录，请检查共享权限"
            404 -> "目录已移动或删除，请返回上级目录"
            else -> operationFeedback(failure, "无法读取目录，请重试")
        }
        mutable.value = current.copy(busy = false, stage = "",
            files = if (hide) emptyList() else current.files,
            error = if (!denied && sameDirectory && current.files.isNotEmpty())
                "$message。当前显示上次读取的内容。" else message)
    }

    fun retry() {
        if (mutable.value.busy) return
        val target = pendingDirectory ?: (mutable.value.path to mutable.value.wirePath)
        browse(target.first, target.second)
    }
    fun openContainingDirectory(file: ResourceRef) {
        val current = mutable.value
        if (!current.connected || current.busy) return
        val parent = file.path.substringBeforeLast('/').ifEmpty { "/" }
        val wire = file.wirePath.ifEmpty { SearchResult.encodePath(file.path) }
            .substringBeforeLast('/').ifEmpty { "/" }
        // Reveal the requested directory instead of loading it behind the active player.
        // Reuse the normal exit path so progress, subtitles and media leases are closed consistently.
        if (current.selected != null) leavePlayer()
        navigateToDirectory(parent, wire, resetCategory = true)
    }
    fun jumpDirectory(crumb: DirectoryCrumb) {
        if (mutable.value.busy || crumb.path == mutable.value.path || crumb.wirePath == null) return
        if (directoryTrail(mutable.value.path, mutable.value.wirePath).none { it == crumb }) return
        navigation.clear()
        browse(crumb.path, crumb.wirePath)
    }
    suspend fun thumbnailPreview(file: ResourceRef): PreviewLease {
        cache.awaitReady()
        if (isTemporaryContent(file)) return preview(file, contain = true)
        val scope = state.value.previewScope
        var cached: coil3.disk.DiskCache.Snapshot? = null
        try {
            withContext(NonCancellable) { cached = cache.openThumbnail(thumbnailKey(file) + "/contain") }
            currentCoroutineContext().ensureActive()
            check(state.value.previewScope == scope) { "预览来源已变化" }
            val snapshot = cached
            if (snapshot != null) return PreviewLease(android.net.Uri.fromFile(snapshot.data.toFile()).toString(), scope) { snapshot.close() }
        } catch (failure: Exception) { cached?.close(); throw failure }
        return preview(file, contain = true)
    }
    suspend fun preview(file: ResourceRef, contain: Boolean = false): PreviewLease {
        temporaryMedia?.takeIf { it.file.mediaKey == file.mediaKey && context === it.context }?.let { return PreviewLease(it.asset.url, it.asset.scope) {} }
        if (file.downloadId.isNotEmpty()) return image(file, ImageQuality.ORIGINAL).first
        val bound = context ?: error("服务器尚未连接")
        val asset = bound.api.preview(file.path, file.wirePath, contain)
        try {
            currentCoroutineContext().ensureActive()
            check(context == bound && generation == bound.generation) { "服务器来源已切换" }
            return asset
        } catch (error: Throwable) {
            runCatching { asset.release() }.onFailure { error.addSuppressed(it) }
            throw error
        }
    }
    suspend fun videoSprite(file: ResourceRef): Pair<VideoSprite, android.graphics.Bitmap>? {
        val binding = playback
        if (binding != null && binding.file.mediaKey == file.mediaKey) {
            fun current() = playback === binding && context == binding.context
            return loadVideoSprite(binding.context, file, ::current)
        }
        val selection = catalogSelection
        val catalogBinding = catalogPlayback
        val bound = context
        if (selection != null && catalogBinding != null && bound != null) {
            val v = selection.variant
            fun current() = catalogSelection === selection && catalogPlayback === catalogBinding && context === bound
            return loadCatalogVideoSprite(bound, v.ref.libraryId, v.ref.itemId, v.editionId, v.variantId, v.bindingId, ::current)
        }
        return null
    }

    internal suspend fun tvVideoSprite(bound: SessionContext, file: ResourceRef): Pair<VideoSprite, android.graphics.Bitmap>? {
        if (!handoffSessionCurrent(bound)) return null
        val fresh = resourceMetadata(file)
        if (fresh.directory || fresh.size != file.size || fresh.modified != file.modified ||
            fresh.mediaKey != file.mediaKey || !handoffSessionCurrent(bound)) return null
        return loadVideoSprite(bound, fresh) { handoffSessionCurrent(bound) }
    }

    internal suspend fun tvCatalogVideoSprite(
        bound: SessionContext,
        libraryId: String,
        itemId: String,
    ): Pair<VideoSprite, android.graphics.Bitmap>? {
        if (!handoffSessionCurrent(bound)) return null
        return loadCatalogVideoSprite(bound, libraryId, itemId, null, null, null) { handoffSessionCurrent(bound) }
    }

    private suspend fun loadCatalogVideoSprite(
        bound: SessionContext,
        libraryId: String,
        itemId: String,
        editionId: String?,
        variantId: String?,
        bindingId: String?,
        current: () -> Boolean,
    ): Pair<VideoSprite, android.graphics.Bitmap>? {
        val metadata = kotlinx.coroutines.withTimeoutOrNull(180_000) {
            var ready: VideoSprite? = null
            while (ready == null) {
                currentCoroutineContext().ensureActive()
                check(current()) { "播放来源已切换" }
                val result = bound.api.catalogSpriteMetadata(libraryId, itemId, editionId, variantId, bindingId)
                check(current()) { "播放来源已切换" }
                when (result.optString("state")) {
                    "ready" -> ready = VideoSprite.from(result)
                    "preparing" -> delay(2000)
                    else -> return@withTimeoutOrNull null
                }
            }
            ready
        }
        val sprite = metadata ?: return null
        currentCoroutineContext().ensureActive()
        check(current()) { "播放来源已切换" }
        val lease = bound.api.catalogSpriteImage(libraryId, itemId, editionId, variantId, bindingId)
        try {
            check(current()) { "播放来源已切换" }
            val key = "${bound.owner}/@catalog/$libraryId/$itemId/${variantId.orEmpty()}/sprite"
            val result = cache.thumbnailLoader.value.execute(coil3.request.ImageRequest.Builder(getApplication<Application>())
                .data(lease.url).size(sprite.sheetWidth, sprite.sheetHeight).allowHardware(false)
                .memoryCacheKey(key).diskCacheKey(key)
                .diskCachePolicy(if (cache.state.value.settings.thumbnailMB == 0L) coil3.request.CachePolicy.DISABLED else coil3.request.CachePolicy.ENABLED)
                .build())
            currentCoroutineContext().ensureActive()
            check(current()) { "播放来源已切换" }
            val image = (result as? coil3.request.SuccessResult)?.image as? coil3.BitmapImage ?: return null
            if (image.bitmap.width != sprite.sheetWidth || image.bitmap.height != sprite.sheetHeight) return null
            return sprite to image.bitmap
        } finally { withContext(kotlinx.coroutines.NonCancellable) { lease.release() } }
    }

    private suspend fun loadVideoSprite(bound: SessionContext, file: ResourceRef, current: () -> Boolean): Pair<VideoSprite, android.graphics.Bitmap>? {
        val metadata = kotlinx.coroutines.withTimeoutOrNull(180_000) {
            var ready: VideoSprite? = null
            while (ready == null) {
                currentCoroutineContext().ensureActive()
                check(current()) { "播放来源已切换" }
                val result = bound.api.spriteMetadata(file.path)
                check(current()) { "播放来源已切换" }
                when (result.optString("state")) {
                    "ready" -> ready = VideoSprite.from(result)
                    "preparing" -> delay(2000)
                    else -> return@withTimeoutOrNull null
                }
            }
            ready
        }
        val sprite = metadata ?: return null
        currentCoroutineContext().ensureActive()
        check(current()) { "播放来源已切换" }
        val lease = bound.api.spriteImage(file.path)
        try {
            check(current()) { "播放来源已切换" }
            val key = thumbnailKey(file) + "/sprite"
            val result = cache.thumbnailLoader.value.execute(coil3.request.ImageRequest.Builder(getApplication<Application>())
                .data(lease.url).size(sprite.sheetWidth, sprite.sheetHeight).allowHardware(false)
                .memoryCacheKey(key).diskCacheKey(key)
                .diskCachePolicy(if (cache.state.value.settings.thumbnailMB == 0L) coil3.request.CachePolicy.DISABLED else coil3.request.CachePolicy.ENABLED)
                .build())
            currentCoroutineContext().ensureActive()
            check(current()) { "播放来源已切换" }
            val image = (result as? coil3.request.SuccessResult)?.image as? coil3.BitmapImage ?: return null
            if (image.bitmap.width != sprite.sheetWidth || image.bitmap.height != sprite.sheetHeight) return null
            return sprite to image.bitmap
        } finally { withContext(kotlinx.coroutines.NonCancellable) { lease.release() } }
    }
    suspend fun resourceMetadata(file: ResourceRef): ResourceRef {
        val bound = context ?: throw OperationProblem("请先连接服务器")
        check(file.downloadId.isEmpty() && !isTemporaryContent(file)) { "本机文件不读取服务器元数据" }
        val wire = file.wirePath.ifEmpty { SearchResult.encodePath(file.path) }
        val row = bound.api.request("GET", "/api/resources$wire?metadata=1")
        currentCoroutineContext().ensureActive()
        checkOperation(context === bound && generation == bound.generation) { "文件来源已切换" }
        checkOperation(resourceWireBytes(row.optString("wirePath")).contentEquals(resourceWireBytes(wire))) { "文件来源已变化，请刷新核对" }
        return file.copy(wirePath=file.wirePath.ifEmpty{row.getString("wirePath")},name = row.getString("name"), directory = row.getBoolean("isDir"), type = row.optString("type"),
            size = row.getLong("size"), modified = row.optString("modified"), created = row.optString("created"))
    }
    internal suspend fun directorySize(file: ResourceRef, progress: (Int) -> Unit): DirectorySize {
        val bound = context ?: throw OperationProblem("请先连接服务器")
        check(file.directory && file.downloadId.isEmpty() && !isTemporaryContent(file))
        return measureDirectorySize(file, { endpoint ->
            checkOperation(context === bound && generation == bound.generation) { "文件来源已切换" }
            bound.api.request("GET", endpoint).also {
                currentCoroutineContext().ensureActive()
                checkOperation(context === bound && generation == bound.generation) { "文件来源已切换" }
            }
        }, progress)
    }
    private fun downloadHasServerSubtitlePath(item: DownloadRecord): Boolean =
        item.path.startsWith('/') && (item.wirePath.isEmpty() && !item.path.contains('\uFFFD') || item.wirePath.startsWith('/'))

    private fun subtitleSourceContext(): SessionContext? {
        fun usable(bound: SessionContext) = sessionCurrent(bound) && mutable.value.connected &&
            bound.api.sessionHealth.value?.code == null && bound.account.profileId == bound.profile.id &&
            bound.account.sourceRevision == bound.profile.sourceRevision && bound.account.userId == bound.api.identity.id
        playback?.let { return it.context.takeIf(::usable) }
        val bound = context ?: return null
        if (!usable(bound)) return null
        // A user may explicitly pair a local video with a subtitle from the
        // currently authenticated server. The selected subtitle is verified there.
        if (deviceVideo != null) return bound
        localPlayback?.let { item ->
            return bound.takeIf { item.accountKey == it.account.key &&
                item.profileId == it.profile.id && item.sourceRevision == it.profile.sourceRevision }
        }
        val selection = catalogSelection ?: return null
        if (catalogPlayback == null) return null
        val account = selection.repository.scope.account
        return bound.takeIf { account.profileId == it.profile.id && account.sourceRevision == it.profile.sourceRevision &&
            account.accountKey == it.account.key && account.userId == it.api.identity.id }
    }
    val canBrowseServerSubtitles: Boolean get() = subtitleSourceContext() != null
    val subtitleServerFile: ResourceRef? get() {
        if (subtitleSourceContext() == null) return null
        val root = ResourceRef("/", "/", "服务器", true, "folder", 0)
        if (deviceVideo != null || catalogSelection != null) return root
        return localPlayback?.let { if (downloadHasServerSubtitlePath(it)) downloadRef(it) else root } ?: playback?.file
    }
    val serverSubtitleUnavailableReason: String? get() {
        if (canBrowseServerSubtitles) return null
        if (deviceVideo != null) return "连接服务器后可为本机视频选择服务器字幕"
        val item = localPlayback
        if (item != null) return "请连接下载时使用的服务器和账号"
        return if (!mutable.value.connected) "请先连接服务器" else "当前视频没有可用的服务器字幕来源"
    }

    suspend fun subtitleFiles(path: String, wirePath: String): List<ResourceRef> {
        val bound = subtitleSourceContext() ?: error("当前视频没有可用的服务器字幕来源")
        val request = mediaRequest
        val wire = wirePath.ifEmpty { SearchResult.encodePath(path) }
        val data = bound.api.request("GET", "/api/resources$wire")
        check(subtitleSourceContext() === bound && mediaRequest == request) { "播放来源已切换" }
        val items = data.optJSONArray("items") ?: error("不是可读取的目录")
        return (0 until items.length()).map { i -> items.getJSONObject(i).let {
            ResourceRef(it.optString("path"), it.optString("wirePath"), it.optString("name"), it.optBoolean("isDir"), it.optString("type"), it.optLong("size"), it.optString("modified"))
        } }.filter { it.directory || isExternalSubtitle(it.name) }
            .sortedWith(compareByDescending<ResourceRef> { it.directory }.thenBy { it.name.lowercase() })
    }
    suspend fun addExternalSubtitle(file: ResourceRef) {
        require(!file.directory && isExternalSubtitle(file.name)) { "请选择支持的字幕文件" }
        val choiceRequest = ++serverSubtitleSelectionRequest
        val choiceRevision = player.subtitleChoiceRevision
        val bound = subtitleSourceContext() ?: error("当前视频没有可用的服务器字幕来源")
        check(player.canAddExternalSubtitle) { "视频仍在加载，请稍后重试添加字幕" }
        val request = mediaRequest
        val epoch = player.state.value.mediaGeneration
        fun current() = mediaRequest == request && player.state.value.mediaGeneration == epoch &&
            subtitleSourceContext() === bound && context === bound
        val verified = subtitleVersion(bound, file)
        check(current()) { "播放来源已切换" }
        check(choiceRequest == serverSubtitleSelectionRequest && player.subtitleChoiceRevision == choiceRevision) { "字幕选择已变化" }
        val source = DecoderSubtitleSource.Server(serverSubtitleSourceKey(bound, verified), file.name,
            bound, verified, "${verified.size}/${verified.modified}")
        // Leaving the picker must not cancel a video-owned progressive read.
        // Explicit cancel, source changes and player disposal still cancel it.
        val imported = viewModelScope.async {
            val movie = serverSubtitleMediaKey()
            val previous = movie?.let { cache.serverSubtitles.selected(it) }
            check(current() && choiceRequest == serverSubtitleSelectionRequest && player.subtitleChoiceRevision == choiceRevision) { "字幕选择已变化" }
            if (movie != null) try { cache.serverSubtitles.remember(movie, verified) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { mutable.value = mutable.value.copy(notice = "字幕选择未能保存，下次需要重新选择") }
            try {
                val result = importServerSubtitle(source, selectOnReady = true, ::current, selectionRevision = choiceRevision)
                if (!result && current() && movie != null && choiceRequest == serverSubtitleSelectionRequest &&
                    player.subtitleChoiceRevision <= choiceRevision + 1) cache.serverSubtitles.remember(movie, previous?.file)
                result
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (current() && movie != null && choiceRequest == serverSubtitleSelectionRequest &&
                    player.subtitleChoiceRevision <= choiceRevision + 1) runCatching { cache.serverSubtitles.remember(movie, previous?.file) }
                throw failure
            }
        }.await()
        if (!imported) {
            val message = player.state.value.operationError ?: "播放器未能加载字幕，请重试"
            player.clearOperationError(message)
            error(message)
        }
    }
    private suspend fun subtitleVersion(bound: SessionContext, file: ResourceRef): ResourceRef {
        check(sessionCurrent(bound)) { "字幕来源账号已切换" }
        val wire = file.wirePath.ifEmpty { SearchResult.encodePath(file.path) }
        val metadata = bound.api.request("GET", "/api/resources$wire")
        check(sessionCurrent(bound)) { "字幕来源账号已切换" }
        require(!metadata.optBoolean("isDir") && metadata.has("size") && metadata.has("modified")) { "无法确认字幕文件版本" }
        return file.copy(size = metadata.getLong("size"), modified = metadata.getString("modified"))
    }
    private fun serverSubtitleMediaKey(): String? {
        deviceVideo?.let { local ->
            val owner = subtitleSourceContext()?.owner ?: return null
            return "$owner/device/${cache.serverSubtitles.key(local.uri.toString())}/${local.file.size}/${local.file.name}"
        }
        playback?.let { return "${it.context.owner}/file/${it.file.wirePath.ifEmpty { it.file.path }}/${it.identity}" }
        localPlayback?.let { return "${it.accountKey}/download/${it.id}/${DownloadPlaybackProgress.sourceIdentity(it)}" }
        val selected = catalogSelection ?: return null
        val bound = subtitleSourceContext() ?: return null
        val v = catalogPlayback?.verifiedVariant?.takeIf { it === selected.variant } ?: return null
        return "${bound.owner}/catalog/${v.ref.libraryId}/${v.ref.itemId}/${v.variantId}/${v.fileRevision}/${v.identityEpoch}/${v.mappingRevision}"
    }
    private fun serverSubtitleSourceKey(bound: SessionContext, file: ResourceRef) = cache.serverSubtitles.key(
        "${bound.owner}\u0000${file.wirePath.ifEmpty { file.path }}\u0000${file.size}/${file.modified}")
    private fun observeServerSubtitleChoice() {
        viewModelScope.launch {
            var generationSeen = -1L
            var selectedSeen = Int.MIN_VALUE
            player.state.collect { value ->
                if (value.mediaGeneration != generationSeen) {
                    generationSeen = value.mediaGeneration; selectedSeen = Int.MIN_VALUE
                    automaticSubtitleRestore?.cancel()
                    val epoch = value.mediaGeneration
                    automaticSubtitleEpoch = epoch
                    val revision = player.subtitleChoiceRevision
                    automaticSubtitleRestore = viewModelScope.launch {
                        try {
                            player.state.first { it.mediaGeneration != epoch || it.firstFrameRendered || it.error != null }
                            if (player.state.value.mediaGeneration != epoch || player.state.value.error != null ||
                                player.subtitleChoiceRevision != revision || player.wantsDecoderSubtitleRestore(epoch)) return@launch
                            val scope = serverSubtitleMediaKey() ?: return@launch
                            val saved = cache.serverSubtitles.selected(scope) ?: return@launch
                            val bound = subtitleSourceContext() ?: return@launch
                            if (player.state.value.mediaGeneration != epoch || player.subtitleChoiceRevision != revision) return@launch
                            val request = mediaRequest
                            val verified = subtitleVersion(bound, saved.file)
                            if (verified.size != saved.file.size || verified.modified != saved.file.modified) {
                                mutable.value = mutable.value.copy(notice = "上次选择的字幕已变化，请重新选择")
                                return@launch
                            }
                            fun current() = mediaRequest == request && player.state.value.mediaGeneration == epoch &&
                                subtitleSourceContext() === bound && serverSubtitleMediaKey() == scope
                            if (!current() || player.subtitleChoiceRevision != revision) return@launch
                            val source = DecoderSubtitleSource.Server(serverSubtitleSourceKey(bound, verified), verified.name,
                                bound, verified, "${verified.size}/${verified.modified}")
                            importServerSubtitle(source, true, ::current, selectionRevision = revision)
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { if (player.state.value.mediaGeneration == epoch)
                            mutable.value = mutable.value.copy(notice = "上次选择的服务器字幕暂时无法恢复，可在字幕中重试") }
                        finally { if (automaticSubtitleEpoch == epoch) { automaticSubtitleEpoch = null; selectedSeen = player.state.value.selectedSubtitle } }
                    }
                    return@collect
                }
                if (automaticSubtitleEpoch == value.mediaGeneration || !value.firstFrameRendered || value.subtitleLoading ||
                    value.pendingSubtitle != null || player.wantsDecoderSubtitleRestore(value.mediaGeneration) || value.selectedSubtitle == selectedSeen) return@collect
                val scope = serverSubtitleMediaKey() ?: return@collect
                selectedSeen = value.selectedSubtitle
                val sourceKey = player.importedSubtitleIdentity(value.selectedSubtitle)?.sourceKey
                val source = sourceKey?.let(subtitleSources::get) as? DecoderSubtitleSource.Server
                if (source != null && source.bound !== subtitleSourceContext()) return@collect
                try { cache.serverSubtitles.remember(scope, source?.file) }
                catch (_: Exception) { mutable.value = mutable.value.copy(notice = "字幕选择未能保存，下次需要重新选择") }
            }
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private suspend fun importServerSubtitle(source: DecoderSubtitleSource.Server, selectOnReady: Boolean,
        current: () -> Boolean, expectedVersion: String? = null, selectionRevision: Long? = null): Boolean {
        check(current() && sessionCurrent(source.bound)) { "字幕来源已切换" }
        val version = subtitleVersion(source.bound, source.file)
        check(current() && "${version.size}/${version.modified}" == source.identity) { "字幕文件版本已变化" }
        val url = source.bound.api.lease(source.file.path, source.file.wirePath)
        val asset = PreviewLease(url, source.bound.api.id) { NativeTransport.call(JSONObject().put("op", "revoke").put("url", url)); Unit }
        var retained = false
        try {
            currentCoroutineContext().ensureActive()
            check(current() && sessionCurrent(source.bound)) { "字幕来源已切换" }
            check(selectionRevision == null || selectionRevision == player.subtitleChoiceRevision) { "字幕选择已变化" }
            subtitleSources[source.key] = source
            val sup = source.name.substringAfterLast('.', "").equals("sup", true)
            val cached = if (sup) cache.serverSubtitles.cached(source.key, version.size, cache.state.value.settings.cleanupHours) else null
            val imported = try {
                withTimeoutOrNull(if (sup) 155_000 else 60_000) {
                    if (cached != null) withContext(Dispatchers.IO) {
                        // A metadata/listing grant must not substitute for a
                        // fresh grant to read the actual cached subtitle asset.
                        val probe = androidx.media3.datasource.DefaultHttpDataSource.Factory()
                            .setConnectTimeoutMs(15_000).setReadTimeoutMs(15_000).createDataSource()
                        try {
                            probe.open(androidx.media3.datasource.DataSpec.Builder().setUri(url).setLength(1).build())
                            check(probe.read(ByteArray(1), 0, 1) == 1) { "字幕来源无法读取" }
                        } finally { probe.close() }
                    }
                    check(current()) { "播放来源已切换" }
                    if (cached != null) player.importSubtitle(android.net.Uri.fromFile(cached.file).toString(), source.name, source.key, selectOnReady, expectedVersion)
                    else if (sup && selectOnReady) player.importRawPgsStream(url, source.name, source.key, source.identity, version.size) { complete ->
                        check(current()) { "播放来源已切换" }
                        val after = subtitleVersion(source.bound, source.file)
                        check(after.size == version.size && after.modified == version.modified && current()) { "字幕文件版本已变化" }
                        // Optional persistent caching must not invalidate an
                        // already verified and playable subtitle on disk errors.
                        try { cache.serverSubtitles.retain(source.key, complete, version.size, cache.state.value.settings.cleanupHours) }
                        catch (_: java.io.IOException) { }
                    }
                    else player.importSubtitle(url, source.name, source.key, selectOnReady, expectedVersion)
                } == true
            } finally { cached?.close() }
            check(current()) { "播放来源已切换" }
            if (imported) {
                subtitleLeases.add(asset); retained = true
                if (selectOnReady) serverSubtitleMediaKey()?.let {
                    try { cache.serverSubtitles.remember(it, version) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { mutable.value = mutable.value.copy(notice = "字幕已加载，但选择未能保存在本机") }
                }
            }
            return imported
        } finally {
            if (!retained) {
                if (subtitleSources[source.key] === source) subtitleSources.remove(source.key)
                withContext(NonCancellable) { asset.release() }
            }
        }
    }
    private fun startDecoderSubtitles(restore: DecoderReopen, request: Long, epoch: Long) {
        // Preflight must not cancel pending track choices if the original engine keeps playing.
        // Supersede the import only after a new engine has actually taken ownership.
        pictureSubtitleJob?.cancel()
        pictureSubtitleJob = viewModelScope.launch {
            try { importDecoderSubtitles(restore, request, epoch) }
            catch (cancelled: CancellationException) {
                player.cancelDecoderRestore(epoch)
                throw cancelled
            }
            catch (_: Exception) {
                if (mediaRequest == request && player.state.value.mediaGeneration == epoch)
                    player.finishDecoderRestore(epoch, listOf("外挂字幕恢复失败，请重新添加"))
            }
        }
    }
    private suspend fun importDecoderSubtitles(restore: DecoderReopen, request: Long, epoch: Long) {
        fun current() = mediaRequest == request && player.state.value.mediaGeneration == epoch
        val failures = mutableListOf<String>()
        if (restore.sources.size != restore.player.externalSources.size)
            failures.add("部分外挂字幕来源已失效，请重新添加")
        if (restore.sources.isNotEmpty()) {
            val ready = withTimeoutOrNull(30_000) {
                player.state.first { !current() || !player.wantsDecoderSubtitleRestore(epoch) || player.canAddExternalSubtitle || it.error != null }
                current() && player.canAddExternalSubtitle
            } == true
            if (!current()) return
            if (!player.wantsDecoderSubtitleRestore(epoch)) { player.finishDecoderRestore(epoch, emptyList()); return }
            if (!ready) failures.add("播放器尚未就绪，未能恢复外挂字幕，请重新添加")
            else for (source in restore.sources.sortedBy {
                if (it.key == restore.player.externalSubtitle?.sourceKey) 0 else 1
            }) {
                if (!current()) return
                if (!player.wantsDecoderSubtitleRestore(epoch)) { player.finishDecoderRestore(epoch, emptyList()); return }
                try {
                    val imported = when (source) {
                        is DecoderSubtitleSource.Server -> importServerSubtitle(source, false, ::current, restore.player.externalSources[source.key])
                        is DecoderSubtitleSource.Local -> {
                            // Re-read only the exact URI originally granted by the system picker.
                            // The data source checks the still-live URI permission; no new grant.
                            val result = withTimeoutOrNull(60_000) {
                                player.importSubtitle(source.uri, source.name, source.key, false, restore.player.externalSources[source.key])
                            } == true
                            if (current() && result) subtitleSources[source.key] = source
                            result
                        }
                    }
                    if (!imported && player.wantsDecoderSubtitleRestore(epoch)) failures.add("部分外挂字幕读取或导入失败，请重新添加")
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (current()) failures.add("部分外挂字幕已变化、失去读取权限或导入失败，请重新添加")
                }
            }
        }
        if (current()) player.finishDecoderRestore(epoch, failures.distinct())
    }
    fun closeImage() { if (mutable.value.image?.let(::isTemporaryContent) == true) closeTemporaryContent(); mutable.value = mutable.value.copy(image = null, mediaQueue = null) }
    suspend fun hasCachedOriginal(file: ResourceRef): Boolean {
        cache.awaitReady()
        val account = if (file.downloadId.isNotEmpty()) "local-downloads" else cacheAccount()
        return cache.hasCachedImage(cache.key(account, file.mediaKey, "${file.size}/${file.modified}/${ImageQuality.ORIGINAL.name}"), account)
    }
    suspend fun saveImageToAlbum(file: ResourceRef) {
        val account = if (file.downloadId.isNotEmpty()) "local-downloads" else cacheAccount()
        val key = cache.key(account, file.mediaKey, "${file.size}/${file.modified}/${ImageQuality.ORIGINAL.name}")
        val image = cache.cachedImages(account).firstOrNull { it.key == key } ?: throw OperationProblem("原图尚未缓存，请等待原图加载后保存")
        cache.saveCachedImageToAlbum(image)
    }
    suspend fun image(file: ResourceRef, quality: ImageQuality): Pair<PreviewLease, ResourceRef> {
        temporaryMedia?.takeIf { it.file.mediaKey == file.mediaKey && context === it.context }?.let { return PreviewLease(it.asset.url, it.asset.scope) {} to file }
        if (file.downloadId.isNotEmpty()) {
            val item = ClientDatabase.get(getApplication()).downloads().get(file.downloadId) ?: error("下载记录已移除")
            check(item.complete && item.localUri.isNotEmpty()) { "图片下载完成后即可查看" }
            return PreviewLease(item.localUri, "local-downloads") { } to file
        }
        val bound = context ?: error("服务器尚未连接")
        cache.awaitReady()
        val cachedKey = cache.key(cacheAccount(), file.mediaKey, "${file.size}/${file.modified}/${quality.name}")
        if (cache.hasCachedImage(cachedKey, cacheAccount())) {
            val cached = cache.openCachedImage(cachedKey, cacheAccount())
            if (context !== bound || generation != bound.generation) { cached.close(); error("服务器来源已切换") }
            return PreviewLease(android.net.Uri.fromFile(cached.file).toString(), bound.api.id) { cached.close() } to file
        }
        val wire = file.wirePath.ifEmpty { file.path.split('/').joinToString("/") { android.net.Uri.encode(it) } }
        val data = bound.api.request("GET", "/api/resources$wire")
        require(!data.optBoolean("isDir")) { "该文件已变化" }
        val current = file.copy(size = data.optLong("size", file.size), modified = data.optString("modified", file.modified))
        val asset = bound.api.image(current.path, current.wirePath, quality)
        try { currentCoroutineContext().ensureActive(); check(context == bound && generation == bound.generation) { "服务器来源已切换" }; return asset to current }
        catch (error: Throwable) { asset.release(); throw error }
    }
    fun openSearch() {
        val bound = context ?: return
        if (!mutable.value.busy && mutable.value.selected == null) {
            search.open(bound, mutable.value.path, mutable.value.wirePath, mutable.value.fileOrder)
            mutable.value = mutable.value.copy(searchDisplayed = true)
        }
    }
    fun cancel() {
        pendingDirectory = null
        startupJob?.cancel()
        operation?.cancel()
        resumeOperation?.cancel()
        val opening = pendingMediaOpen != null
        val returnToSource = opening && !pendingOpenFromPlayer
        if (opening) { mediaRequest++; pendingMediaOpen = null; pendingOpenFromPlayer = false }
        if (returnToSource) endPlayback()
        val startup = mutable.value.startupPending
        if (startup) { generation++; closeSession() }
        mutable.value = mutable.value.copy(startupPending = false, busy = false, stage = "",
            connected = if (startup) false else mutable.value.connected,
            previewScope = if (startup) "" else mutable.value.previewScope,
            selected = if (returnToSource) null else mutable.value.selected,
            mediaQueue = if (returnToSource) null else mutable.value.mediaQueue,
            error = if (returnToSource) null else if (opening) "已取消打开，可重试或选择其他视频" else mutable.value.error)
    }
    fun back(): Boolean {
        // The editor's own BackHandler owns dirty/unknown-write confirmation.
        if (documentEdits.state.value.file != null) return true
        if (documents.state.value.file != null) { documents.close(); closeTemporaryContent(); return true }
        if (shell.state.value.open) { shell.close(); finishShellNavigation(); return true }
        if (mutable.value.image != null) { closeImage(); return true }
        if (mutable.value.selected != null) { leavePlayer(); return true }
        if (archives.state.value.file != null) { closeArchive(); return true }
        if (mutable.value.searchDisplayed && search.state.value.open) {
            cancel(); search.close(); mutable.value = mutable.value.copy(searchDisplayed = false); return true
        }
        if (tasks.state.value.focusId != null && mutable.value.tab == "tasks") { closeTaskDetail(); return true }
        if (mutable.value.tab == "admin-users") {
            val users = adminUsers.state.value
            if (users.saving) return true
            if (users.draft != null && !users.unknown) { adminUsers.closeEditor(); return true }
        }
        if (mutable.value.tab == "server-settings" && serverSettings.state.value.saving) return true
        val source = returnNavigation.peek(navigationScope())
        if (source != null && source.kind != ClientReturnKind.DIRECTORY) return restoreNavigationSource()
        if (mutable.value.tab != "files") { navigateMain(ClientMainDestination.FILES); return true }
        if (navigation.isNotEmpty()) { val previous = navigation.removeLast(); browse(previous.first, previous.second); return true }
        if (source?.kind == ClientReturnKind.DIRECTORY) return restoreNavigationSource(ClientReturnKind.DIRECTORY)
        if (mutable.value.path != "/") {
            val trail = directoryTrail(mutable.value.path, mutable.value.wirePath)
            val parent = trail.dropLast(1).lastOrNull { it.wirePath != null } ?: trail.first()
            browse(parent.path, parent.wirePath ?: "/"); return true
        }
        return false
    }
    fun clearPreviewCache() { previewImageLoader.memoryCache?.clear() }
    fun fileLayout(value: FileLayout) {
        val bound = context ?: return
        val request = ++layoutRequest
        viewModelScope.launch {
            try {
                // Preserve write order for rapid selections. Each write keeps
                // its original account; a late result never changes a new session.
                layoutWrites.withLock { store.saveFileLayout(bound.account, value) }
                if (context == bound && generation == bound.generation && layoutRequest == request)
                    mutable.value = mutable.value.copy(fileLayout = value,
                        notice = mutable.value.notice.takeUnless { it == "布局未能保存，请重新选择并重试" })
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (context == bound && generation == bound.generation && layoutRequest == request)
                    mutable.value = mutable.value.copy(notice = "布局未能保存，请重新选择并重试")
            }
        }
    }
    fun tab(value: String) {
        val destination = ClientDestination.forRoute(value, mutable.value.taskCenterSection) ?: return
        if (destination == ClientDestination.SEARCH) { openSearch(); return }
        if (destination == ClientDestination.SHELL) { openShell(); return }
        val current = mutable.value
        if (!destination.allowed(current.connected, current.permissions.admin, current.permissions.execute)) return
        val target = destination.route
        if (destination.main == null && target != current.tab &&
            !returnNavigation.trimSettingsLoop(navigationScope(), current.destination, destination)) {
            rememberNavigationSource(ClientReturnKind.AUXILIARY)
        }
        if ((TaskCenterSection.forRoute(target) != null || target == "updates") && mutable.value.startupPending) cancel()
        if (returnNavigation.keepsSearch(navigationScope())) search.cancel() else search.close()
        mutable.value = mutable.value.copy(tab = target, searchDisplayed = false,
            taskCenterSection = TaskCenterSection.forRoute(target) ?: mutable.value.taskCenterSection)
    }
    fun navigateMain(destination: ClientMainDestination) {
        if (destination == ClientMainDestination.MEDIA) {
            if (!mutable.value.connected || mutable.value.tab == "media") return
            // Media is a separate workspace. Preserve the exact main page and directory
            // context so leaving its root returns to the place from which it was opened.
            returnNavigation.clear()
            rememberNavigationSource(ClientReturnKind.AUXILIARY)
            search.close()
            tab(destination.route)
            return
        }
        returnNavigation.clear()
        search.close()
        if (destination != ClientMainDestination.TASKS) tasks.closeDetail()
        if (destination == ClientMainDestination.LIBRARY && !mutable.value.connected) { tab("files"); return }
        tab(destination.route)
    }
    fun recentSection(value: RecentSection) { search.close(); mutable.value = mutable.value.copy(tab = "recent", recentSection = value, searchDisplayed = false) }
    fun taskCenterSection(value: TaskCenterSection) { tab(value.route) }
    fun consumeNotice(message: String, sourceScope: String) {
        val current = mutable.value
        if (current.previewScope == sourceScope && current.notice == message) mutable.value = current.copy(notice = null)
    }
    fun showConnection() { tab("files") }
    fun openUpdates() { tab("updates") }
    fun openDownloads() {
        documents.close(); closeTemporaryContent()
        if (mutable.value.selected != null || pendingMediaOpen != null) leavePlayer()
        if (mutable.value.image != null) closeImage()
        tab("downloads")
    }
    fun openUploads() {
        if (mutable.value.selected != null || pendingMediaOpen != null) leavePlayer()
        if (mutable.value.image != null) closeImage()
        tab("uploads")
    }
    fun librarySection(value: LibrarySection) {
        if (value == LibrarySection.TASKS) { taskCenterSection(TaskCenterSection.BACKGROUND); return }
        if (returnNavigation.keepsSearch(navigationScope())) search.cancel() else search.close()
        mutable.value = mutable.value.copy(tab = "library", librarySection = value, searchDisplayed = false)
    }
    fun showServerTask(id: String) {
        if (mutable.value.tab != "tasks") rememberNavigationSource(ClientReturnKind.TASK_DETAIL)
        taskCenterSection(TaskCenterSection.BACKGROUND)
        tasks.filter(tasks.state.value.filter.copy(category = "background")); tasks.select(id)
    }
    fun closeTaskDetail() {
        tasks.closeDetail()
        restoreNavigationSource(ClientReturnKind.TASK_DETAIL)
    }
    fun showAnalysis(id: String, type: String) {
        val source = returnNavigation.peek(navigationScope())
        if (source?.kind == ClientReturnKind.TASK_DETAIL && source.point.route == "library" && source.point.library == LibrarySection.TOOLS) {
            restoreNavigationSource(ClientReturnKind.TASK_DETAIL)
        }
        if (mutable.value.tab != "library" || mutable.value.librarySection != LibrarySection.TOOLS)
            rememberNavigationSource(ClientReturnKind.AUXILIARY)
        librarySection(LibrarySection.TOOLS); storageTools.openReport(id, if (type == "analysis.storage") "storage" else "duplicates")
    }
    fun closeArchive() { if (!archives.state.value.submitting) archives.close() }

    private fun navigationScope(): String = context?.owner ?: "local"
    private fun rememberNavigationSource(kind: ClientReturnKind) {
        returnNavigation.push(navigationScope(), ClientNavigationReturn(kind, ClientNavigationPoint.from(mutable.value), navigation.toList()))
    }
    private fun restoreNavigationSource(kind: ClientReturnKind? = null): Boolean {
        val source = returnNavigation.pop(navigationScope(), kind) ?: return false
        val point = source.point
        navigation.clear(); navigation.addAll(source.directoryHistory)
        val old = mutable.value
        mutable.value = old.copy(tab = point.route, librarySection = point.library, recentSection = point.recent,
            taskCenterSection = point.task, fileCategory = point.category, fileCategories = point.categories, fileOrder = point.order,
            searchDisplayed = point.searchDisplayed && search.state.value.open)
        if (old.connected && (old.path != point.path || old.wirePath != point.wirePath))
            browse(point.path, point.wirePath, preserveSearch = point.searchDisplayed || returnNavigation.keepsSearch(navigationScope()))
        return true
    }
    private fun navigateToDirectory(path: String, wire: String, resetCategory: Boolean = false) {
        val current = mutable.value
        if (current.tab != "files" || current.searchDisplayed) {
            rememberNavigationSource(ClientReturnKind.DIRECTORY)
            navigation.clear()
        } else if (path != current.path || wire != current.wirePath) navigation.addLast(current.path to current.wirePath)
        mutable.value = current.copy(tab = "files", searchDisplayed = false,
            fileCategory = if (resetCategory) FileCategory.ALL else current.fileCategory, fileCategories = if (resetCategory) emptySet() else current.selectedFileCategories)
        browse(path, wire)
    }
    fun compactGridSize(value: CompactGridSize) {
        val request = ++compactSizeRequest
        viewModelScope.launch {
            try {
                presentationPreferences.saveCompactGridSize(value)
                if (compactSizeRequest == request) mutable.value = mutable.value.copy(compactGridSize = value,
                    notice = mutable.value.notice.takeUnless { it == "图标大小未能保存，请重试" })
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (compactSizeRequest == request) mutable.value = mutable.value.copy(notice = "图标大小未能保存，请重试")
            }
        }
    }
    private fun syncLibraryObservers() {
        val contentCovered = mutable.value.selected != null || mutable.value.image != null || documents.state.value.file != null ||
            documentEdits.state.value.file != null || archives.state.value.file != null || shell.state.value.open
        val visible = foreground && mutable.value.connected && !contentCovered && !mutable.value.searchDisplayed
        tasks.setVisible(visible && mutable.value.tab == TaskCenterSection.BACKGROUND.route)
        operationHistory.setVisible(visible && mutable.value.tab == TaskCenterSection.HISTORY.route)
        recentAccess.setVisible(visible && mutable.value.tab == "recent" && mutable.value.recentSection == RecentSection.ACCESS)
        trash.setVisible(visible && mutable.value.tab == "library" && mutable.value.librarySection == LibrarySection.TRASH)
        storageTools.setVisible(visible && mutable.value.tab == "library" && mutable.value.librarySection == LibrarySection.TOOLS)
        accountSettings.setVisible(visible && mutable.value.tab == "account")
        serverSettings.setVisible(visible && mutable.value.tab == "server-settings")
        archives.setVisible(foreground && archives.state.value.file != null && mutable.value.connected && mutable.value.selected == null &&
            mutable.value.image == null && documents.state.value.file == null && documentEdits.state.value.file == null)
        adminUsers.setVisible(visible && mutable.value.tab == "admin-users")
        downloads.visible(foreground && (!contentCovered && mutable.value.tab == "downloads" || localPlayback != null))
        uploads.visible(foreground && !contentCovered && mutable.value.tab == "uploads")
        fileOperations.setVisible(foreground && mutable.value.connected)
        refreshTransferDirectoryIfVisible()
    }
    private fun resourceTransferFinished(bound: SessionContext, task: ServerTask, sources: List<ResourceRef> = emptyList()) {
        if (context !== bound || generation != bound.generation || !task.fileCategory) return
        favorites.refresh(replaceRead = true); tags.refresh(replaceRead = true)
        if (task.type == "file.move" && task.status == "completed") mutable.value.image?.let { image ->
            val imageWire = image.wirePath.ifEmpty { SearchResult.encodePath(image.path) }
            if (sources.any { val wire = it.wirePath.ifEmpty { SearchResult.encodePath(it.path) }; wire == imageWire || it.directory && imageWire.startsWith(wire.trimEnd('/') + "/") }) closeImage()
        }
        transferRefreshPending = true
        refreshTransferDirectoryIfVisible()
    }
    private fun refreshTransferDirectoryIfVisible() {
        val bound = context ?: return
        val current = mutable.value
        if (!transferRefreshPending || transferRefresh?.isActive == true || !foreground || !current.connected || current.busy ||
            current.selected != null || current.image != null || current.tab != "files" || current.searchDisplayed ||
            documents.state.value.file != null || documentEdits.state.value.file != null || archives.state.value.file != null || shell.state.value.open) return
        transferRefreshPending = false
        val read = directoryRead
        transferRefresh = viewModelScope.launch {
            try {
                val files = directoryFiles(bound.api.request("GET", "/api/resources${current.wirePath.ifEmpty { SearchResult.encodePath(current.path) }}"))
                currentCoroutineContext().ensureActive()
                if (!sessionCurrent(bound) || read != directoryRead) return@launch
                val after = mutable.value
                if (after.path == current.path && after.wirePath == current.wirePath &&
                    !after.busy && after.selected == null && after.image == null) {
                    directoryCache.put(directoryCacheKey(bound, current.path, current.wirePath), files)
                    mutable.value = after.copy(files = files)
                } else transferRefreshPending = true
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (sessionCurrent(bound) && read == directoryRead) {
                    if (error is ServiceException && error.status in setOf(401, 403, 404)) {
                        directoryFailure(current.path, current.wirePath, error)
                    } else mutable.value = mutable.value.copy(notice = "文件任务状态已更新，目录刷新失败，请刷新查看实际结果")
                }
            } finally {
                if (context === bound) { transferRefresh = null; if (transferRefreshPending) refreshTransferDirectoryIfVisible() }
            }
        }
    }
    private fun resourceTrashed(bound: SessionContext, file: ResourceRef) {
        if (context !== bound) return
        val wire = file.wirePath.ifEmpty { SearchResult.encodePath(file.path) }
        fun removed(path: String) = path == wire || file.directory && path.startsWith(wire.trimEnd('/') + "/")
        mutable.value.selected?.takeIf { removed(it.wirePath.ifEmpty { SearchResult.encodePath(it.path) }) }?.let { leavePlayer() }
        mutable.value.image?.takeIf { removed(it.wirePath.ifEmpty { SearchResult.encodePath(it.path) }) }?.let { closeImage() }
        mutable.value = mutable.value.copy(files = mutable.value.files.filterNot { removed(it.wirePath.ifEmpty { SearchResult.encodePath(it.path) }) }, notice = "已移入回收站")
        favorites.refresh(); tags.refresh()
        if (removed(mutable.value.wirePath)) {
            navigation.clear()
            mutable.value = mutable.value.copy(tab = "files", fileCategory = FileCategory.ALL, fileCategories = emptySet(), searchDisplayed = false)
            browse(file.path.substringBeforeLast('/').ifEmpty { "/" }, wire.substringBeforeLast('/').ifEmpty { "/" })
        }
    }
    private fun resourceRenamed(bound: SessionContext, file: ResourceRef, target: RenameTarget) {
        if (context !== bound) return
        val source = file.wirePath.ifEmpty { SearchResult.encodePath(file.path) }
        fun matches(wire: String) = wire == source || file.directory && wire.startsWith(source.trimEnd('/') + "/")
        mutable.value = mutable.value.copy(files = mutable.value.files.map { item ->
            val wire = item.wirePath.ifEmpty { SearchResult.encodePath(item.path) }
            if (!matches(wire)) item else item.copy(path = target.path + item.path.removePrefix(file.path),
                wirePath = target.wirePath + wire.removePrefix(source), name = if (wire == source) target.name else item.name)
        }, notice = "已重命名为 ${target.name}")
        favorites.refresh(replaceRead = true); tags.refresh(replaceRead = true)
        if (matches(mutable.value.wirePath)) {
            val current = mutable.value
            navigation.clear()
            browse(target.path + current.path.removePrefix(file.path), target.wirePath + current.wirePath.removePrefix(source))
        }
    }
    private fun resourcesBatchRenamed(bound: SessionContext, changes: List<BatchRenameChange>) {
        if (context !== bound || generation != bound.generation) return
        // Apply the entire original snapshot once: a->b, b->a must never rewrite
        // the result of the first rename as though it were the second source.
        mutable.value = mutable.value.copy(files = applyBatchResourceRenames(mutable.value.files, changes),
            notice = "已重命名 ${changes.size} 项")
        favorites.refresh(replaceRead = true); tags.refresh(replaceRead = true)
        if (recentAccess.state.value.loaded) recentAccess.refresh()
        transferRefreshPending = true
        refreshTransferDirectoryIfVisible()
    }
    private fun resourceRestored(bound: SessionContext, path: String) {
        if (context !== bound) return
        favorites.refresh(); tags.refresh()
        // Re-read the directory before returning from the recycle bin; a
        // restored file's favorites/tags are supplied by the server transaction.
        if (mutable.value.path == path.substringBeforeLast('/').ifEmpty { "/" }) retry()
    }
    /** Called only after the active remote image has actually decoded. */
    fun recordRecentAccess(file: ResourceRef, sourceScope: String = mutable.value.previewScope) {
        if (isTemporaryContent(file)) return
        val bound = context ?: return
        val active = mutable.value.image ?: return
        if (sourceScope == mutable.value.previewScope && file.downloadId.isEmpty() && active.mediaKey == file.mediaKey && generation == bound.generation) recentAccess.record(file)
    }
    fun openRecentAccess(entry: RecentAccessEntry, sourceScope: String) {
        val bound = context ?: return
        val access = recentAccess.state.value
        if (sourceScope != bound.owner || access.scope != sourceScope || mutable.value.busy || !entry.openable ||
            access.items.none { it.id == entry.id && it.path == entry.path && it.wirePath == entry.wirePath }) return
        val file = entry.resource()
        // Revalidate the authoritative resource metadata. The history DTO is
        // not a playback-progress record and never becomes a directory queue.
        openRemotePathWithWire(file.path, file.wirePath)
    }
    fun openRecentAccessLocation(entry: RecentAccessEntry, sourceScope: String) {
        val bound = context ?: return
        val access = recentAccess.state.value
        if (sourceScope != bound.owner || access.scope != sourceScope || mutable.value.busy || !entry.openable ||
            access.items.none { it.id == entry.id && it.path == entry.path && it.wirePath == entry.wirePath }) return
        openContainingDirectory(entry.resource())
    }
    private fun publishRecentPlayback() {
        val cloud = recentCloudEntries
        val local = recentLocalEntries.associateBy { it.resourceKey }
        val merged = if (cloud == null) recentLocalEntries else {
            val serverKeys = cloud.map { it.resourceKey }.toSet()
            cloud.map { remote -> local[remote.resourceKey]?.takeIf {
                it.identity == remote.identity && it.sync == ProgressSync.PENDING && it.updatedAt > remote.updatedAt
            } ?: remote } + recentLocalEntries.filter { it.resourceKey !in serverKeys && it.sync in setOf(ProgressSync.PENDING, ProgressSync.UNSUPPORTED) }
        }
        recentMutable.value = merged.distinctBy { it.resourceKey }.sortedByDescending { it.updatedAt }.take(100)
    }
    fun refreshRecentPlayback(force: Boolean = false) {
        if (mutable.value.recentPlaybackDeleting || recentCloudUnavailable && !force) return
        val bound = context ?: return
        if (recentCloudJob?.isActive == true && recentCloudOwner == bound.api.id) return
        recentCloudJob?.cancel(); recentCloudOwner = bound.api.id
        val readEpoch = ++recentCloudReadEpoch
        mutable.value = mutable.value.copy(recentPlaybackLoading = (recentCloudEntries == null && recentMutable.value.isEmpty()) || mediaClosing?.isActive == true)
        recentCloudJob = viewModelScope.launch {
            try {
                mediaClosing?.join()
                val rows = history.recentRemote(bound.api, bound.account)
                if (context !== bound || generation != bound.generation || readEpoch != recentCloudReadEpoch) return@launch
                recentCloudUnavailable = false
                recentCloudEntries = rows; publishRecentPlayback()
                mutable.value = mutable.value.copy(recentPlaybackLoading = false, recentPlaybackError = null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (context === bound && generation == bound.generation && readEpoch == recentCloudReadEpoch) recentCloudUnavailable = error is ServiceException && error.status in setOf(404, 501)
                if (context === bound && generation == bound.generation && readEpoch == recentCloudReadEpoch) mutable.value = mutable.value.copy(
                    recentPlaybackLoading = false, recentPlaybackError = if (error is ServiceException && error.status in setOf(404, 501))
                        "服务器尚不支持云端播放列表，需升级服务；当前显示本机记录"
                    else when {
                        error is ServiceException && error.status == 401 -> "登录已过期，请重新连接；已保留本机记录"
                        error is ServiceException && error.status == 403 -> "当前账号无权读取播放记录"
                        error is org.json.JSONException -> "服务器未返回有效播放列表，请升级配套服务；已保留本机记录"
                        error is ServiceException -> "播放记录暂不可用（HTTP ${error.status}），已保留现有记录"
                        else -> "无法连接播放记录服务，已保留现有记录"
                    })
            }
        }
    }
    fun deleteRecentPlayback(keys: Set<String>, clear: Boolean = false, onSaved: () -> Unit = {}) {
        val bound = context ?: return
        if (mutable.value.recentPlaybackDeleting) return
        val chosen = recentMutable.value.filter { it.accountKey == bound.account.key && (clear || it.resourceKey in keys) }
        if (chosen.isEmpty() && !clear) return
        recentCloudReadEpoch++; recentCloudJob?.cancel()
        mutable.value = mutable.value.copy(recentPlaybackDeleting = true, recentPlaybackError = null)
        viewModelScope.launch {
            var acknowledged = false
            try {
                // A late writer from the player we just left must finish before deletion.
                mediaClosing?.join(); check(context === bound && generation == bound.generation)
                if (clear) bound.api.action("DELETE", "/api/media/playback/recent")
                else {
                    val remote = chosen.filter { it.sync != ProgressSync.UNSUPPORTED }.map { snapshot ->
                        recentCloudEntries?.firstOrNull { it.resourceKey == snapshot.resourceKey && it.identity == snapshot.identity } ?: snapshot
                    }
                    if (remote.isNotEmpty()) {
                        val body = JSONObject().put("items", org.json.JSONArray(remote.map {
                            JSONObject().put("wirePath", it.wirePath.ifEmpty { it.resourceKey }).put("identity", it.identity).put("updatedAt", it.updatedAt)
                        }))
                        val result = bound.api.action("POST", "/api/media/playback/delete", body)
                        check(result.getInt("acknowledged") == remote.size) { "部分播放记录已变化，请刷新后重新选择" }
                    }
                }
                acknowledged = true
                check(context === bound && generation == bound.generation)
                history.deleteLocal(bound.account, chosen, clear)
                if (context === bound) {
                    val removed = chosen.map { it.resourceKey }.toSet()
                    recentLocalEntries = if (clear) emptyList() else recentLocalEntries.filterNot { it.resourceKey in removed }
                    recentCloudEntries = if (clear) emptyList() else recentCloudEntries?.filterNot { it.resourceKey in removed }
                    publishRecentPlayback(); onSaved()
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (context === bound) mutable.value = mutable.value.copy(recentPlaybackError = if (acknowledged)
                    "服务器记录已删除，本机列表整理失败，请刷新核对" else sanitizeUserErrorMessage(error, "播放记录删除失败，请重试"))
            } finally {
                if (context === bound) { mutable.value = mutable.value.copy(recentPlaybackDeleting = false); refreshRecentPlayback(force = true) }
            }
        }
    }
    fun stopRecentPlaybackRefresh(sourceScope: String) {
        if (recentCloudOwner == sourceScope) { recentCloudReadEpoch++; recentCloudJob?.cancel(); mutable.value = mutable.value.copy(recentPlaybackLoading = false) }
    }
    fun openRecent(snapshot: PlaybackSnapshot) {
        val bound = context ?: return
        if (snapshot.accountKey != bound.account.key) return
        val file = ResourceRef(snapshot.path, snapshot.wirePath, snapshot.name, false, if (mediaKind(snapshot.name) == MediaKind.AUDIO) "audio" else "video", 0)
        openFrom(file, listOf(file), MediaQueueSource.SINGLE)
        val request = mediaRequest
        val queueId = mutable.value.mediaQueue?.snapshotId ?: return
        val wire = file.wirePath.ifEmpty { SearchResult.encodePath(file.path) }.substringBeforeLast('/').ifEmpty { "/" }
        viewModelScope.launch {
            try {
                val files = directoryFiles(bound.api.request("GET", "/api/resources$wire?dimensions=1"))
                if (context !== bound || generation != bound.generation || mediaRequest != request ||
                    mutable.value.mediaQueue?.snapshotId != queueId) return@launch
                val candidates = presentFiles(files, FileCategory.ALL, mutable.value.fileOrder)
                val queue = MediaQueue.snapshot(queueId, bound.account.key, file, candidates, MediaQueueSource.DIRECTORY)
                mutable.value = mutable.value.copy(mediaQueue = queue)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (context === bound && mediaRequest == request && mutable.value.mediaQueue?.snapshotId == queueId)
                    mutable.value = mutable.value.copy(notice = "同目录播放列表读取失败，可重新打开重试；当前播放不受影响")
            }
        }
    }
    fun togglePlayback() {
        if (player.state.value.playing) { pausePlayback(); return }
        if (localPlayback != null || deviceVideo != null) { if (foreground) player.toggle(); return }
        if (catalogPlayback != null) {
            if (foreground) {
                val selection = catalogSelection
                if (player.state.value.ended && selection != null) openCatalogVideo(selection.repository, selection.variant,
                    fromStart = true, workTitle = selection.displayTitle)
                else player.toggle()
            }
            return
        }
        val binding = playback ?: return
        if (!foreground) return
        resumeOperation?.cancel()
        mutable.value = mutable.value.copy(busy = true, stage = "正在确认播放来源", error = null)
        resumeOperation = viewModelScope.launch {
            try {
                val remote = history.remote(binding.context.api, binding.file.path, binding.file.wirePath)
                if (playback != binding || context != binding.context) return@launch
                if (remote.identity != binding.identity) {
                    endPlayback()
                    mutable.value = mutable.value.copy(busy = false, stage = "", selected = null, error = "文件已变化，请重新打开；旧进度不会用于新文件。")
                } else {
                    mutable.value = mutable.value.copy(busy = false, stage = "")
                    player.toggle()
                }
            } catch (error: Exception) {
                if (error !is CancellationException && playback == binding) mutable.value = mutable.value.copy(busy = false, stage = "", error = "无法确认网络和文件，请重试播放。")
            }
        }
    }
    fun pausePlayback() {
        pausedOpenRequest = mediaRequest
        decoderRetry = decoderRetry?.let { it.copy(player = it.player.withCurrentPlayIntent(false)) }
        if (resumeOperation?.isActive == true) {
            resumeOperation?.cancel()
            mutable.value = mutable.value.copy(busy = false, stage = "")
        }
        player.pause(); saveProgress()
    }
    fun retryProgress() { lastSaved = null; saveProgress() }
    private fun snapshot(binding: PlaybackBinding): PlaybackSnapshot? {
        val value = player.state.value
        if (!value.canSavePosition) return null
        if (value.durationMs <= 0 && value.positionMs <= 0) return null
        return PlaybackSnapshot(binding.context.account.key, binding.file.wirePath.ifEmpty { binding.file.path }, binding.identity,
            binding.file.path, binding.file.wirePath, binding.file.name, value.positionMs, value.durationMs, System.currentTimeMillis(), ProgressSync.PENDING)
    }
    private fun saveProgress() {
        if (!player.state.value.canSavePosition) return
        catalogPlayback?.let {
            it.progress.capture(player.state.value, immediate = true)
            return
        }
        localPlayback?.let { item ->
            val value = player.state.value
            val fingerprint = value.positionMs to value.durationMs
            if (fingerprint != lastSaved && (value.durationMs > 0 || value.positionMs > 0)) {
                lastSaved = fingerprint
                val now = System.currentTimeMillis()
                val updated = item.copy(positionMs = fingerprint.first, durationMs = fingerprint.second, progressUpdatedAt = now)
                localPlayback = updated
                val bound = context?.takeIf { sessionCurrent(it) && it.account.key == item.accountKey }
                val previous = localProgressPending
                localProgressPending = cleanup.launch {
                    previous?.join()
                    val database = ClientDatabase.get(getApplication())
                    database.downloads().playback(item.id, fingerprint.first, fingerprint.second, item.progressIdentity, now)
                    val snapshot = DownloadPlaybackProgress.snapshot(updated, item.progressIdentity)
                    val state = if (snapshot != null) {
                        history.save(snapshot)
                        bound?.let {
                            runCatching {
                                if (item.mediaDownload) MediaDownloadProgress.synchronize(it.api, history, item, snapshot)
                                else history.synchronize(it.api, snapshot, respectRemoteTimestamp = true)
                            }.getOrNull()
                        }
                    } else null
                    val status = when (state?.sync) {
                        ProgressSync.SYNCED -> "续播已同步"
                        ProgressSync.IDENTITY_CHANGED -> "源文件已变化，续播未覆盖"
                        else -> if (snapshot == null) "续播仅保存本机" else "续播已保存，联网后自动同步"
                    }
                    withContext(Dispatchers.Main.immediate) {
                        if (localPlayback?.id == item.id) mutable.value = mutable.value.copy(progressStatus = status)
                    }
                }
            }
            return
        }
        val binding = playback ?: return
        val value = snapshot(binding) ?: return
        val fingerprint = value.positionMs to value.durationMs
        if (lastSaved == fingerprint) return
        lastSaved = fingerprint
        mutable.value = mutable.value.copy(progressStatus = "正在保存续播")
        binding.writer.submit(value)
    }
    private fun endPlayback() {
        catalogQueueSwitch?.cancel(); catalogQueueSwitch = null
        automaticSubtitleRestore?.cancel(); automaticSubtitleRestore = null; automaticSubtitleEpoch = null
        val reopen = pictureReopenJob
        pictureReopenJob = null
        reopen?.cancel()
        pictureSubtitleJob?.cancel(); pictureSubtitleJob = null
        picturePendingRestore = null
        decoderRetry = null
        val catalog = catalogPlayback
        catalog?.progress?.capture(player.state.value, immediate = true)
        catalogPlayback = null
        catalogSelection = null
        catalog?.maintenance?.cancel()
        closeTemporaryContent()
        saveProgress()
        val oldLocal = localPlayback; localPlayback = null; localPlaybackFactory = null
        val oldDevice = deviceVideo; deviceVideo = null
        val localStored = localProgressPending
        transferTimer?.cancel(); transferTimer = null
        mutable.value = mutable.value.copy(downloadBytesPerSecond = null)
        resumeOperation?.cancel()
        saveTimer?.cancel()
        val old = playback; val value = old?.let(::snapshot)
        playback = null; lastSaved = null
        player.pause()
        val stored = if (old != null && value != null) old.writer.submit(value) else null
        val subtitles = subtitleLeases.toList(); subtitleLeases.clear(); subtitleSources.clear()
        val oldLease = lease; lease = ""
        val previous = mediaClosing
        if (old != null || oldLocal != null || oldDevice != null || oldLease.isNotEmpty() || catalog != null) mediaClosing = cleanup.launch {
            previous?.join()
            try { stored?.await(); if (oldLocal != null) localStored?.join() }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                withContext(Dispatchers.Main) { mutable.value = mutable.value.copy(notice = "上次的续播未能保存，请检查本机存储。") }
            } finally {
                withContext(Dispatchers.Main) { player.stop() }
                try { videoStreamCache.stop() }
                finally {
                    try { if (oldLease.isNotEmpty()) NativeTransport.call(JSONObject().put("op", "revoke").put("url", oldLease)) }
                    finally {
                        try { catalog?.connection?.release() }
                        finally { subtitles.forEach { runCatching { it.release() } }; old?.writer?.close() }
                    }
                }
            }
        } else player.stop()
    }
    fun leavePlayer() {
        val returnToFiles = pendingMediaOpen != null && !pendingOpenFromPlayer && mutable.value.mediaQueue?.source == MediaQueueSource.SEARCH
        operation?.cancel(); mediaRequest++; pendingMediaOpen = null; pendingOpenFromPlayer = false
        endPlayback()
        if (returnToFiles) search.close()
        mutable.value = mutable.value.copy(selected = null, mediaQueue = null, busy = false, stage = "", error = null)
    }
    private fun revokeLease() { val old = lease; lease = ""; if (old.isNotEmpty()) cleanup.launch { NativeTransport.call(JSONObject().put("op", "revoke").put("url", old)) } }
    private fun observeTransfer(bound: SessionContext, url: String) {
        transferTimer?.cancel()
        mutable.value = mutable.value.copy(downloadBytesPerSecond = null)
        transferTimer = viewModelScope.launch {
            var previousBytes = 0L
            var previousMillis = -1L
            val samples = ArrayDeque<Long>()
            while (context == bound && (lease == url || temporaryMedia?.asset?.url == url)) {
                try {
                    val result = NativeTransport.call(JSONObject().put("op", "lease_stats").put("session", bound.api.id).put("url", url)) as JSONObject
                    bound.api.token()
                    if (context != bound || lease != url && temporaryMedia?.asset?.url != url) break
                    val bytes = result.getLong("upstreamBytes")
                    val millis = result.getLong("elapsedMillis")
                    if (previousMillis >= 0 && millis > previousMillis) {
                        samples.addLast(((bytes - previousBytes).coerceAtLeast(0) * 1000 / (millis - previousMillis)))
                        while (samples.size > 3) samples.removeFirst()
                        mutable.value = mutable.value.copy(downloadBytesPerSecond = samples.average().toLong())
                    }
                    previousBytes = bytes; previousMillis = millis
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (context == bound && lease == url) mutable.value = mutable.value.copy(downloadBytesPerSecond = null)
                    previousMillis = -1; samples.clear()
                }
                delay(500)
            }
        }
    }
    private fun registerSmartNetworkObserver() {
        runCatching {
            val cm = getApplication<Application>().getSystemService(android.net.ConnectivityManager::class.java) ?: return
            val callback = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) { scheduleSmartRouteCheck(1200L) }
                override fun onLost(network: android.net.Network) { scheduleSmartRouteCheck(1200L) }
                override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
                    scheduleSmartRouteCheck(1200L)
                }
            }
            cm.registerDefaultNetworkCallback(callback)
            registeredNetworkCallback = callback
        }
    }

    private fun scheduleSmartRouteCheck(delayMs: Long) {
        smartRouteCheckJob?.cancel()
        smartRouteCheckJob = viewModelScope.launch {
            delay(delayMs)
            if (!foreground) return@launch
            val bound = context ?: return@launch
            if (operation?.isActive == true || startupJob?.isActive == true) return@launch
            val currentTransport = activeTransportNetwork ?: bound.profile.network
            val switch = try { resolveSmartRouteForActiveSession(bound, currentTransport) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null } ?: return@launch
            if (!foreground || context !== bound || operation?.isActive == true || startupJob?.isActive == true) return@launch
            connectTo(
                draft = switch.profile,
                username = switch.account.username,
                password = "",
                restored = switch.account,
                automatic = true,
                initialNotice = switch.notice,
                original = switch.original,
                transportOverride = switch.transport,
            )
        }
    }

    private suspend fun resolveSmartRouteForActiveSession(
        bound: SessionContext,
        currentTransport: ConnectionMode,
    ): SmartRouteResolution? {
        val onWifi = isOnWifiNetwork()
        return when (currentTransport) {
            ConnectionMode.DIRECT -> {
                if (onWifi || !isPrivateLanAddress(bound.profile.address)) return null
                val tailnet = findAlternateProfile(bound.profile, ConnectionMode.TAILNET, bound.account)
                if (tailnet != null) {
                    return SmartRouteResolution(
                        profile = tailnet.first,
                        account = tailnet.second,
                        notice = "已离开局域网，自动切换至 Tailscale 通道",
                        transport = ConnectionMode.TAILNET,
                        original = bound.profile to bound.account,
                    )
                }
                val nodeStatus = runCatching { embeddedNetwork.status() }.getOrNull()
                if (nodeStatus != null && (nodeStatus.authenticated || nodeStatus.connected)) {
                    SmartRouteResolution(
                        profile = bound.profile,
                        account = bound.account,
                        notice = "已离开局域网，自动切换至 Tailscale 通道",
                        transport = ConnectionMode.TAILNET,
                        original = null,
                    )
                } else null
            }
            ConnectionMode.TAILNET -> {
                if (!onWifi || player.state.value.playing) return null
                val lan = findAlternateProfile(bound.profile, ConnectionMode.DIRECT, bound.account)
                    ?.takeIf { isPrivateLanAddress(it.first.address) }
                if (lan != null && isTcpReachable(lan.first.address, timeoutMs = 280)) {
                    return SmartRouteResolution(
                        profile = lan.first,
                        account = lan.second,
                        notice = "检测到局域网可达，已自动切换至内网直连",
                        transport = ConnectionMode.DIRECT,
                        original = bound.profile to bound.account,
                    )
                }
                if (isPrivateLanAddress(bound.profile.address) && isTcpReachable(bound.profile.address, timeoutMs = 280)) {
                    SmartRouteResolution(
                        profile = bound.profile,
                        account = bound.account,
                        notice = "检测到局域网可达，已自动切换至内网直连",
                        transport = ConnectionMode.DIRECT,
                        original = null,
                    )
                } else null
            }
        }
    }

    private fun closeSession() {
        catalogRepository = null
        sessionSyncJob?.cancel(); sessionSyncJob = null; sessionSyncBound = null
        sessionRecoveryJob?.cancel(); sessionRecoveryJob = null; sessionRecoveryBound = null
        sessionFlushJob?.cancel(); sessionFlushJob = null
        automaticRecoveryOwner = ""; automaticRecoveryCode = null; automaticRecoveryRevision = Long.MIN_VALUE
        automaticRecoveryRetryAt = null; automaticRecoveryAttempts = 0
        returnNavigation.clear()
        transferRefresh?.cancel(); transferRefresh = null; transferRefreshPending = false
        pendingDirectory = null
        mediaRequest++; pendingMediaOpen = null; pendingOpenFromPlayer = false
        previewImageLoader.memoryCache?.clear()
        search.close()
        favorites.bind(null)
        tags.bind(null)
        tasks.bind(null)
        operationHistory.bind(null)
        recentAccess.bind(null)
        fileChecksum.bind(null)
        documents.close(); documents.bind(null)
        archives.bind(null)
        archiveEntry.bind(null)
        serverSettings.bind(null)
        shell.bind(null)
        documentEdits.bind(null)
        accountSettings.bind(null)
        adminUsers.bind(null)
        trash.bind(null)
        fileOperations.bind(null)
        downloads.cancelFolderDownloads(quiet = true)
        uploads.cancelSelection(quiet = true)
        storageTools.bind(null)
        endPlayback(); val old = context; context = null; activeTransportNetwork = null
        if (old != null) TransferTransportResolver.clearActiveTransport(old.profile.id)
        recentJob?.cancel(); recentCloudJob?.cancel(); recentCloudOwner = ""; recentCloudUnavailable = false
        recentLocalEntries = emptyList(); recentCloudEntries = null; recentMutable.value = emptyList()
        directoryCache.evictAll()
        mutable.value = mutable.value.copy(recentPlaybackError = null, recentPlaybackDeleting = false, recentPlaybackLoading = false, health = null, recoveryInProgress = false, recoveryNeedsPassword = false, recoveryError = null)
        val previous = closing; val media = mediaClosing
        if (old != null) closing = cleanup.launch { previous?.join(); media?.join(); old.api.close() }
    }
    fun disconnect() { startupJob?.cancel(); operation?.cancel(); generation++; closeSession(); navigation.clear();
        mutable.value = ClientState(editorVersion = mutable.value.editorVersion, compactGridSize = mutable.value.compactGridSize) }
    fun signOut() {
        val bound = context ?: return
        if (mutable.value.busy) return
        mutable.value = mutable.value.copy(busy = true)
        viewModelScope.launch {
            try {
                store.signOut(bound.account, bound.owner)
                if (context === bound) disconnect()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (context === bound) mutable.value = mutable.value.copy(busy = false, error = "退出登录未完成，请重试")
            }
        }
    }
    fun setPreferCustomDerp(prefer: Boolean) {
        setDerpPolicy(prefer, networkMutable.value.forceCustomDerp)
    }
    fun setDerpPolicy(preferCustom: Boolean, forceCustom: Boolean) {
        val effectivePrefer = preferCustom || forceCustom
        if (forceCustom && p2pOnlyForHeavyTrafficMutable.value) {
            embeddedNetwork.setP2pOnlyForHeavyTraffic(false)
            p2pOnlyForHeavyTrafficMutable.value = false
            tailscaleRetryDirectMutable.value = TailscaleRetryDirectUiState(
                running = false,
                feedback = "已切为强制自建，已暂停仅 P2P 保护",
                isError = false,
            )
        } else if (!forceCustom && tailscaleRetryDirectMutable.value.feedback?.contains("强制自建") == true) {
            tailscaleRetryDirectMutable.value = TailscaleRetryDirectUiState()
        }
        networkMutable.value = networkMutable.value.copy(
            preferCustomDerp = effectivePrefer,
            forceCustomDerp = forceCustom,
            error = null,
        )
        viewModelScope.launch {
            try {
                networkMutable.value = embeddedNetwork.setDerpPolicy(effectivePrefer, forceCustom)
            } catch (error: Exception) {
                if (error !is CancellationException) {
                    networkMutable.value = networkMutable.value.copy(error = networkError(error))
                }
            }
        }
    }
    fun setP2pOnlyForHeavyTraffic(enabled: Boolean) {
        embeddedNetwork.setP2pOnlyForHeavyTraffic(enabled)
        p2pOnlyForHeavyTrafficMutable.value = enabled
        if (enabled && networkMutable.value.forceCustomDerp) {
            setDerpPolicy(preferCustom = true, forceCustom = false)
            tailscaleRetryDirectMutable.value = TailscaleRetryDirectUiState(
                running = false,
                feedback = "已切回智能优选以启用仅 P2P 保护",
                isError = false,
            )
        }
    }
    fun retryTailscaleDirect() {
        if (tailscaleRetryDirectMutable.value.running) return
        if (networkMutable.value.forceCustomDerp) {
            tailscaleRetryDirectMutable.value = TailscaleRetryDirectUiState(
                running = false,
                feedback = "当前处于「强制自建」模式，请先切回「智能优选」",
                isError = true,
            )
            return
        }
        tailscaleRetryDirectMutable.value = TailscaleRetryDirectUiState(running = true)
        viewModelScope.launch {
            try {
                val updated = embeddedNetwork.retryDirect()
                networkMutable.value = updated
                recordTrafficSample(updated)
                val relay = updated.activeRelayChannelLabel()
                tailscaleRetryDirectMutable.value = if (relay == null) {
                    TailscaleRetryDirectUiState(running = false, feedback = "已切换为 P2P 直连", isError = false)
                } else {
                    TailscaleRetryDirectUiState(running = false, feedback = "当前网络受限，仍走 $relay", isError = false)
                }
            } catch (error: Exception) {
                if (error !is CancellationException) {
                    tailscaleRetryDirectMutable.value = TailscaleRetryDirectUiState(
                        running = false,
                        feedback = "重试打洞失败，请稍后再试",
                        isError = true,
                    )
                }
            }
        }
    }
    fun clearTailscaleTrafficStats() {
        tailscaleTrafficStatsMutable.value = trafficStore.clearAll()
    }
    fun dismissDerpGuard() {
        pendingDerpGuardMutable.value = null
    }
    fun proceedDerpGuard() {
        val pending = pendingDerpGuardMutable.value ?: return
        pendingDerpGuardMutable.value = null
        pending.onProceed()
    }
    fun retryDirectForDerpGuard() {
        val pending = pendingDerpGuardMutable.value ?: return
        if (pending.retrying) return
        pendingDerpGuardMutable.value = pending.copy(retrying = true, retryHint = null)
        viewModelScope.launch {
            try {
                val updated = embeddedNetwork.retryDirect()
                networkMutable.value = updated
                recordTrafficSample(updated)
                val relay = updated.activeRelayChannelLabel()
                val current = pendingDerpGuardMutable.value ?: return@launch
                if (relay == null) {
                    pendingDerpGuardMutable.value = null
                    current.onProceed()
                } else {
                    pendingDerpGuardMutable.value = current.copy(
                        channelLabel = relay,
                        retrying = false,
                        retryHint = "当前网络仍通过 $relay，可继续或取消",
                    )
                }
            } catch (error: Exception) {
                if (error !is CancellationException) {
                    val current = pendingDerpGuardMutable.value ?: return@launch
                    pendingDerpGuardMutable.value = current.copy(
                        retrying = false,
                        retryHint = "重试 P2P 失败，请稍后再试",
                    )
                }
            }
        }
    }
    private fun guardHeavyTailscaleTransfer(actionLabel: String, proceed: () -> Unit): Boolean {
        if (!p2pOnlyForHeavyTrafficMutable.value) return true
        if (activeTransportNetwork != ConnectionMode.TAILNET) return true
        val relay = networkMutable.value.activeRelayChannelLabel() ?: return true
        pendingDerpGuardMutable.value = PendingDerpGuardAction(
            actionLabel = actionLabel,
            channelLabel = relay,
            onProceed = proceed,
        )
        return false
    }
    fun startNetworkSpeedTest(preset: SpeedTestPreset = SpeedTestPreset.QUICK) {
        val session = context?.api
        if (session == null) {
            networkSpeedTestMutable.value = networkSpeedTestMutable.value.copy(
                running = false,
                phase = io.github.kkwans.nasfilebrowser.core.SpeedTestPhase.ERROR,
                error = "请先连接服务器后再测速",
            )
            return
        }
        networkSpeedTestJob?.cancel()
        networkSpeedTestJob = viewModelScope.launch {
            NetworkSpeedTestRunner.run(
                api = session,
                network = embeddedNetwork,
                networkState = networkMutable.value,
                activeTransport = activeTransportNetwork ?: mutable.value.profile?.network,
                preset = preset,
                onUpdate = { next -> networkSpeedTestMutable.value = next },
            )
        }
    }
    fun startNetworkLatencyTest() {
        val session = context?.api
        if (session == null) {
            networkSpeedTestMutable.value = networkSpeedTestMutable.value.copy(
                latencyRunning = false,
                error = "请先连接服务器后再测延迟",
            )
            return
        }
        if (networkSpeedTestMutable.value.running) return
        networkSpeedTestJob?.cancel()
        val snapshot = networkSpeedTestMutable.value
        networkSpeedTestJob = viewModelScope.launch {
            NetworkSpeedTestRunner.runLatencyOnly(
                api = session,
                network = embeddedNetwork,
                networkState = networkMutable.value,
                activeTransport = activeTransportNetwork ?: mutable.value.profile?.network,
                previous = snapshot,
                onUpdate = { next -> networkSpeedTestMutable.value = next },
            )
        }
    }
    fun stopNetworkSpeedTest() {
        networkSpeedTestJob?.cancel()
        networkSpeedTestJob = null
    }
    fun runTailscaleSpeedTest() {
        if (tailscaleSpeedTestMutable.value.running) return
        tailscaleSpeedTestMutable.value = tailscaleSpeedTestMutable.value.copy(running = true, error = null)
        viewModelScope.launch {
            try {
                val result = embeddedNetwork.speedTest()
                tailscaleSpeedTestMutable.value = TailscaleSpeedTestUiState(running = false, result = result, error = null)
            } catch (error: Exception) {
                if (error !is CancellationException) {
                    tailscaleSpeedTestMutable.value = tailscaleSpeedTestMutable.value.copy(
                        running = false,
                        error = "测速失败，请确认 Tailscale 已连接后重试。",
                    )
                }
            }
        }
    }
    private fun recordTrafficSample(status: NetworkState) {
        tailscaleTrafficStatsMutable.value = trafficStore.onStatus(status)
        if (!status.connected) {
            if (tailscaleTrafficMutable.value.isNotEmpty()) tailscaleTrafficMutable.value = emptyList()
            return
        }
        val now = System.currentTimeMillis()
        val totalRx = status.activeConnections?.totalRxBytes ?: 0L
        val totalTx = status.activeConnections?.totalTxBytes ?: 0L
        val history = tailscaleTrafficMutable.value
        val last = history.lastOrNull()
        val (rxRate, txRate) = if (last != null && now > last.timestampMs) {
            val dtSec = (now - last.timestampMs) / 1000.0
            val rxDelta = (totalRx - last.totalRxBytes).coerceAtLeast(0L)
            val txDelta = (totalTx - last.totalTxBytes).coerceAtLeast(0L)
            (rxDelta / dtSec).toLong() to (txDelta / dtSec).toLong()
        } else 0L to 0L
        val next = (history + TailscaleTrafficSample(now, rxRate, txRate, totalRx, totalTx)).takeLast(30)
        tailscaleTrafficMutable.value = next
    }
    private fun startLocalLanTrafficMonitor() {
        if (!foreground || localLanTrafficJob?.isActive == true) return
        localLanTrafficJob = viewModelScope.launch {
            val uid = Process.myUid()
            var lastUidRx = TrafficStats.getUidRxBytes(uid)
            var lastUidTx = TrafficStats.getUidTxBytes(uid)
            if (lastUidRx == TrafficStats.UNSUPPORTED.toLong() || lastUidTx == TrafficStats.UNSUPPORTED.toLong()) {
                liveTrafficSupportedMutable.value = false
                return@launch
            }
            var lastMs = System.currentTimeMillis()
            var lastTsRx = networkMutable.value.activeConnections?.totalRxBytes ?: 0L
            var lastTsTx = networkMutable.value.activeConnections?.totalTxBytes ?: 0L
            while (isActive && foreground) {
                delay(1000L)
                val nowMs = System.currentTimeMillis()
                val curUidRx = TrafficStats.getUidRxBytes(uid)
                val curUidTx = TrafficStats.getUidTxBytes(uid)
                val dtSec = ((nowMs - lastMs).coerceAtLeast(100L)) / 1000.0
                val uidDeltaRx = (curUidRx - lastUidRx).coerceAtLeast(0L)
                val uidDeltaTx = (curUidTx - lastUidTx).coerceAtLeast(0L)
                lastUidRx = curUidRx
                lastUidTx = curUidTx
                lastMs = nowMs

                liveTrafficBuffer.append(
                    LiveTrafficPoint(
                        timestampMs = nowMs,
                        downloadBps = uidDeltaRx / dtSec,
                        uploadBps = uidDeltaTx / dtSec,
                        rxBytes = uidDeltaRx,
                        txBytes = uidDeltaTx,
                    ),
                )
                liveTrafficPointsMutable.value = liveTrafficBuffer.snapshot()

                val curTsRx = networkMutable.value.activeConnections?.totalRxBytes ?: 0L
                val curTsTx = networkMutable.value.activeConnections?.totalTxBytes ?: 0L
                val tsDeltaRx = if (curTsRx >= lastTsRx) curTsRx - lastTsRx else curTsRx
                val tsDeltaTx = if (curTsTx >= lastTsTx) curTsTx - lastTsTx else curTsTx
                lastTsRx = curTsRx
                lastTsTx = curTsTx

                val mode = activeTransportNetwork ?: mutable.value.profile?.network
                if (context != null && mode == ConnectionMode.DIRECT) {
                    val lanRx = (uidDeltaRx - tsDeltaRx).coerceAtLeast(0L)
                    val lanTx = (uidDeltaTx - tsDeltaTx).coerceAtLeast(0L)
                    if (lanRx > 0L || lanTx > 0L) {
                        tailscaleTrafficStatsMutable.value = trafficStore.recordLocalLanDelta(lanRx, lanTx)
                    }
                }
            }
        }
    }
    fun connectNetwork() {
        networkActivated = true
        networkJob?.cancel()
        networkPollJob?.cancel()
        networkJob = viewModelScope.launch {
            try {
                networkMutable.value = networkMutable.value.copy(state = "Starting", authUrl = "", error = null)
                networkMutable.value = embeddedNetwork.start()
                observeNetwork()
            } catch (error: Exception) {
                if (error !is CancellationException) networkMutable.value = networkMutable.value.copy(state = "Error", authUrl = "", error = networkError(error))
            }
        }
    }
    private fun networkError(error: Exception): String = when (error.message) {
        "android network snapshot unavailable", "invalid android network snapshot", "invalid android network interface", "invalid android interface address" -> "无法读取系统网络信息，请重试。"
        "cannot start embedded network" -> "内嵌节点启动失败，请重试（TS_START）。"
        "cannot control embedded network" -> "无法控制内嵌节点，请重试（TS_CONTROL）。"
        "cannot enable approved subnet routes" -> "无法设置子网路由，请重试（TS_ROUTES）。"
        "cannot open embedded login flow" -> "无法发起官方登录，请重试（TS_LOGIN）。"
        "cannot prepare embedded log storage", "cannot configure embedded log storage" -> "无法准备内嵌节点存储，请检查可用空间后重试（TS_STORAGE）。"
        "cannot unlock node state; original identity preserved" -> "无法解锁保存的节点，原有身份已保留。"
        else -> "内嵌网络暂不可用，请检查网络后重试（TS_NETWORK）。"
    }
    private fun observeNetwork() {
        networkPollJob?.cancel()
        if (!foreground) return
        networkPollJob = viewModelScope.launch {
            try {
                val latest = embeddedNetwork.status()
                networkMutable.value = latest
                recordTrafficSample(latest)
                while (foreground) {
                    delay(if (networkMutable.value.connected) 1500 else 1500)
                    val next = embeddedNetwork.status()
                    networkMutable.value = next
                    recordTrafficSample(next)
                }
            }
            catch (error: Exception) { if (error !is CancellationException) networkMutable.value = networkMutable.value.copy(state = "Error", error = "无法确认内嵌网络状态，请重试") }
        }
    }

    private fun sessionCurrent(bound: SessionContext): Boolean = context === bound && generation == bound.generation

    private fun publishSessionHealth(bound: SessionContext) {
        if (!sessionCurrent(bound)) return
        val health = bound.api.sessionHealth.value
        val revision = bound.api.businessRevision
        val revisionAdvanced = automaticRecoveryOwner == bound.owner && automaticRecoveryCode == SessionHealthCode.EXPIRED &&
            revision > automaticRecoveryRevision
        val needsPassword = when {
            health?.code == SessionHealthCode.ACCOUNT_CHANGED -> true
            health?.code != SessionHealthCode.EXPIRED -> false
            revisionAdvanced -> false
            else -> mutable.value.recoveryNeedsPassword
        }
        val current = mutable.value
        if (current.health != health || current.recoveryNeedsPassword != needsPassword)
            mutable.value = current.copy(health = health, recoveryNeedsPassword = needsPassword)
        if (health?.code != SessionHealthCode.EXPIRED && automaticRecoveryOwner == bound.owner) {
            automaticRecoveryOwner = ""; automaticRecoveryCode = null; automaticRecoveryRevision = Long.MIN_VALUE
            automaticRecoveryRetryAt = null; automaticRecoveryAttempts = 0
        }
        if (foreground && health?.code == SessionHealthCode.EXPIRED) maybeRecoverExpired(bound)
    }

    private fun syncPendingPlayback(bound: SessionContext) {
        if (!sessionCurrent(bound)) return
        if (pendingPlaybackSync?.isActive == true && pendingPlaybackBound === bound) return
        pendingPlaybackBound = bound
        val request = ++pendingPlaybackRequest
        pendingPlaybackSync = cleanup.launch {
            try {
                val mediaRecords = ClientDatabase.get(getApplication()).downloads().observe().first()
                    .filter { it.mediaDownload }.associateBy { it.mediaProgressKey }
                for (snapshot in history.pending(bound.account)) {
                    if (!sessionCurrent(bound)) return@launch
                    val media = mediaRecords[snapshot.resourceKey]
                    runCatching {
                        if (media != null) MediaDownloadProgress.synchronize(bound.api, history, media, snapshot)
                        else history.synchronize(bound.api, snapshot, respectRemoteTimestamp = true)
                    }
                }
            } finally {
                if (pendingPlaybackRequest == request) {
                    pendingPlaybackBound = null
                    pendingPlaybackSync = null
                }
            }
        }
    }

    private fun startSessionSync(bound: SessionContext) {
        if (!foreground || !sessionCurrent(bound)) return
        if (sessionSyncJob?.isActive == true && sessionSyncBound === bound) return
        sessionSyncJob?.cancel()
        val flush = sessionFlushJob
        sessionSyncBound = bound
        sessionSyncJob = viewModelScope.launch {
            flush?.join()
            if (!foreground || !sessionCurrent(bound)) return@launch
            var syncTicks = 0
            while (isActive && foreground && sessionCurrent(bound)) {
                try {
                    bound.api.synchronizeSession()
                    if (!sessionCurrent(bound)) return@launch
                    publishSessionHealth(bound)
                    if (++syncTicks % 15 == 0) syncPendingPlayback(bound)
                } catch (error: CancellationException) { throw error }
                catch (_: Exception) {
                    if (sessionCurrent(bound)) publishSessionHealth(bound)
                }
                if (!isActive || !foreground || !sessionCurrent(bound)) break
                delay(1000)
            }
        }
    }

    private fun maybeRecoverExpired(bound: SessionContext) {
        if (!foreground || !sessionCurrent(bound) || mutable.value.recoveryNeedsPassword) return
        if (sessionRecoveryJob?.isActive == true && sessionRecoveryBound === bound) return
        val revision = bound.api.businessRevision
        val sameAttempt = automaticRecoveryOwner == bound.owner && automaticRecoveryCode == SessionHealthCode.EXPIRED && automaticRecoveryRevision == revision
        if (sameAttempt) {
            val retryAt = automaticRecoveryRetryAt ?: return
            if (android.os.SystemClock.elapsedRealtime() < retryAt) return
        } else automaticRecoveryAttempts = 0
        automaticRecoveryOwner = bound.owner
        automaticRecoveryCode = SessionHealthCode.EXPIRED
        automaticRecoveryRevision = revision
        automaticRecoveryRetryAt = null
        startSessionRecovery(bound, automatic = true)
    }

    private fun startSessionRecovery(bound: SessionContext, automatic: Boolean, manualPassword: String? = null) {
        if (!sessionCurrent(bound)) return
        if (sessionRecoveryJob?.isActive == true && sessionRecoveryBound === bound) return
        val code = bound.api.sessionHealth.value?.code ?: mutable.value.health?.code ?: return
        sessionRecoveryBound = bound
        val recovery = viewModelScope.launch {
            var recovered = false
            var needsPassword = false
            try {
                if (!sessionCurrent(bound)) return@launch
                mutable.value = mutable.value.copy(recoveryInProgress = true, recoveryError = null)
                when (code) {
                    SessionHealthCode.TOKEN_STORAGE_FAILED -> bound.api.synchronizeSession()
                    SessionHealthCode.RENEWAL_FAILED -> bound.api.refreshAuthentication()
                    SessionHealthCode.EXPIRED -> {
                        if (manualPassword == null) {
                            val restored = recoverBoundSession(store, bound.profile, bound.account, bound.api)
                            needsPassword = !restored
                            recovered = restored
                        } else {
                            bound.api.recoverAuthentication(bound.account.username, manualPassword)
                            recovered = true
                        }
                    }
                    SessionHealthCode.ACCOUNT_CHANGED -> {
                        if (manualPassword == null) needsPassword = true
                        else {
                            bound.api.recoverAuthentication(bound.account.username, manualPassword)
                            recovered = true
                        }
                    }
                }
                if (!sessionCurrent(bound)) return@launch
                if (code !in setOf(SessionHealthCode.ACCOUNT_CHANGED, SessionHealthCode.TOKEN_STORAGE_FAILED)) bound.api.synchronizeSession()
                val health = bound.api.sessionHealth.value
                recovered = recovered || code != SessionHealthCode.EXPIRED && health == null
                needsPassword = needsPassword || health?.code == SessionHealthCode.ACCOUNT_CHANGED
                mutable.value = mutable.value.copy(health = health, recoveryInProgress = false, recoveryNeedsPassword = needsPassword, recoveryError = null)
                if (automatic && recovered && health == null) emitFeedback("登录已恢复，请重试刚才的操作")
            } catch (error: CancellationException) { throw error }
            catch (failure: Exception) {
                if (sessionCurrent(bound)) {
                    val health = bound.api.sessionHealth.value
                    val rejectedPassword = code in setOf(SessionHealthCode.EXPIRED, SessionHealthCode.ACCOUNT_CHANGED) &&
                        failure is ServiceException && failure.status in setOf(401, 403)
                    val transient = failure is io.github.kkwans.nasfilebrowser.core.TransportException ||
                        failure is ServiceException && (failure.status == 408 || failure.status == 429 || failure.status in 500..599)
                    if (automatic && code == SessionHealthCode.EXPIRED && health?.code == SessionHealthCode.EXPIRED && transient) {
                        automaticRecoveryAttempts++
                        val delayMs = if (failure is ServiceException && failure.status == 429) 60_000L else when (automaticRecoveryAttempts) {
                            1 -> 5_000L; 2 -> 10_000L; 3 -> 20_000L; 4 -> 40_000L; else -> 60_000L
                        }
                        automaticRecoveryRetryAt = android.os.SystemClock.elapsedRealtime() + delayMs
                    }
                    val recoveryError = when {
                        rejectedPassword -> "密码不正确或账号身份已变化，请重新输入"
                        manualPassword != null -> "登录恢复失败，请检查密码后重试"
                        else -> null
                    }
                    mutable.value = mutable.value.copy(health = health ?: mutable.value.health, recoveryInProgress = false,
                        recoveryNeedsPassword = needsPassword || manualPassword != null || health?.code == SessionHealthCode.ACCOUNT_CHANGED || rejectedPassword,
                        recoveryError = recoveryError)
                }
            } finally {
                if (sessionRecoveryBound === bound) {
                    sessionRecoveryBound = null
                    sessionRecoveryJob = null
                }
                if (sessionCurrent(bound)) mutable.value = mutable.value.copy(recoveryInProgress = false)
            }
        }
        sessionRecoveryJob = recovery
    }

    private fun emitFeedback(message: String) {
        feedbackMutable.tryEmit(UiFeedbackEvent(++feedbackSequence, message))
    }

    fun retrySessionRecovery() {
        val bound = context ?: return
        if (!sessionCurrent(bound) || mutable.value.recoveryNeedsPassword) return
        startSessionRecovery(bound, automatic = false)
    }

    fun recoverSessionWithPassword(password: String) {
        val bound = context ?: return
        if (!sessionCurrent(bound) || password.isEmpty() || mutable.value.recoveryInProgress) return
        val code = bound.api.sessionHealth.value?.code ?: mutable.value.health?.code
        if (code !in setOf(SessionHealthCode.EXPIRED, SessionHealthCode.ACCOUNT_CHANGED)) return
        startSessionRecovery(bound, automatic = false, manualPassword = password)
    }

    fun foreground(active: Boolean) {
        if (active) videoStreamCache.foreground() else videoStreamCache.background()
        val wasForeground = foreground
        foreground = active
        pictureForeground.value = active
        syncLibraryObservers()
        if (!active) {
            localLanTrafficJob?.cancel(); localLanTrafficJob = null
            trafficStore.flush()
            sessionSyncJob?.cancel(); sessionSyncJob = null; sessionSyncBound = null
            if (!wasForeground) { networkPollJob?.cancel(); search.cancel(); return }
            context?.let { bound ->
                if (sessionFlushJob?.isActive != true) sessionFlushJob = cleanup.launch {
                    try {
                        bound.api.synchronizeSession()
                        withContext(Dispatchers.Main.immediate) { if (sessionCurrent(bound)) publishSessionHealth(bound) }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* The next foreground sync will retry local state. */ }
                }
            }
            networkPollJob?.cancel(); search.cancel(); return
        }
        context?.let { bound ->
            startSessionSync(bound)
            syncPendingPlayback(bound)
            scheduleSmartRouteCheck(600L)
        }
        if (networkActivated && networkJob?.isActive != true) observeNetwork()
        startLocalLanTrafficMonitor()
    }
    fun stopNetwork(logout: Boolean = false) {
        networkJob?.cancel(); networkPollJob?.cancel()
        val old = context?.takeIf { it.profile.network == ConnectionMode.TAILNET }
        if (old != null) disconnect()
        networkJob = viewModelScope.launch { try { closing?.join(); mediaClosing?.join(); old?.let { store.deactivate(it.account, it.owner) }; if (logout) embeddedNetwork.logout() else embeddedNetwork.stop(); networkMutable.value = embeddedNetwork.status(); observeNetwork() } catch (error: Exception) { if (error !is CancellationException) networkMutable.value = networkMutable.value.copy(state = "Error", error = "无法断开内嵌网络，请重试") } }
    }
    override fun onCleared() {
        catalogClosed = true
        smartRouteCheckJob?.cancel()
        registeredNetworkCallback?.let { cb ->
            runCatching {
                getApplication<Application>().getSystemService(android.net.ConnectivityManager::class.java)
                    ?.unregisterNetworkCallback(cb)
            }
        }
        registeredNetworkCallback = null
        cleanup.launch { catalogRepositoryLock.withLock { catalogJournal?.close(); catalogJournal = null } }
        trafficStore.flush()
        localLanTrafficJob?.cancel(); localLanTrafficJob = null
        operation?.cancel(); networkJob?.cancel(); networkPollJob?.cancel(); sessionSyncJob?.cancel(); sessionRecoveryJob?.cancel(); sessionFlushJob?.cancel(); closeSession(); cache.close(); player.checkpoint = null; player.release(); super.onCleared()
    }
}
