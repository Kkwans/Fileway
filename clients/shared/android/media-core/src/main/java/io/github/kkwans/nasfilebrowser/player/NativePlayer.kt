package io.github.kkwans.nasfilebrowser.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import androidx.media3.common.*
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.RgbAdjustment
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import io.github.kkwans.fileway.media.BuildConfig
import io.github.kkwans.nasfilebrowser.data.TextSubtitleAppearance
import io.github.kkwans.nasfilebrowser.data.VideoDecodePolicy
import io.github.kkwans.nasfilebrowser.data.VideoPictureAdjustments
import io.github.kkwans.nasfilebrowser.data.VideoPicturePhase
import io.github.kkwans.nasfilebrowser.data.VideoPictureState
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class NativeTrack(val id: Int, val title: String, val codec: String = "", val language: String = "")
class PicturePipelineSetupException(cause: Throwable) : IllegalStateException("无法初始化画面处理", cause)
data class PlayerState(
    val phase: String = "准备播放", val playing: Boolean = false, val positionMs: Long = 0,
    val durationMs: Long = 0, val buffering: Float = 0f, val seekable: Boolean = false,
    val audio: List<NativeTrack> = emptyList(), val subtitles: List<NativeTrack> = emptyList(),
    val selectedAudio: Int = -1, val selectedSubtitle: Int = -1, val width: Int = 0, val height: Int = 0,
    val error: String? = null, val rate: Float = 1f, val volume: Int = 100,
    val mediaGeneration: Long = 0, val operationError: String? = null,
    val subtitleDelayMs: Long = 0, val subtitleLoading: Boolean = false,
    val firstFrameRendered: Boolean = false, val bufferedPositionMs: Long = 0,
    val videoDecoder: String = "未知", val audioDecoder: String = "未知",
    val sourceVideoCodec: String = "未知", val sourceDynamicRange: String = "未知",
    val sourceColorSpace: String = "未知",
    val videoOutput: RenderedVideoOutput? = null,
    val waitingForBuffer: Boolean = false,
    val seeking: Boolean = false, val seekError: String? = null,
    val videoDecodePolicy: VideoDecodePolicy = VideoDecodePolicy.AUTO,
    val videoDecoderKind: String = "未知",
    val pendingAudio: Int? = null, val pendingSubtitle: Int? = null,
    val nativeSubtitleNeedsSource: Boolean = false,
    val decoderRecovery: String? = null,
    /** Engine confirmed this position; a requested/buffering seek is not a checkpoint. */
    val canSavePosition: Boolean = false, val ended: Boolean = false, val naturalEnd: Boolean = false,
    /** Renderer buffers delivered to the audio sink; not proof of audible output. */
    val audioRenderedBuffers: Int = 0, val audioSkippedBuffers: Int = 0,
    val subtitleFontNotice: String? = null,
)

/** Main-thread session facade. Track/rate/subtitle commands never reopen the media or rebind video. */
@androidx.annotation.OptIn(UnstableApi::class)
class NativePlayer(context: Context, private val resources: MediaResourcePolicy = MediaResourcePolicy.Phone,
    private val enableTvVolumeBoost: Boolean = false, private val initialTrackPreferences: InitialTrackPreferences? = null) {
    private val context = context.applicationContext
    private val session = PlaybackSession()
    private val trace = PlaybackTrace(SystemClock::elapsedRealtime, enabled = BuildConfig.DEBUG)
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(PlayerState())
    private val subtitleProgressMutable = MutableStateFlow(SubtitleReadProgress())
    val subtitleReadProgress = subtitleProgressMutable.asStateFlow()
    fun cancelSubtitleReading() {
        val previous = streamingPgs?.previous ?: streamingAss?.previous
        externalRequest++
        cancelExternalImport()
        if (previous != null && (previous == -1 || previous in external || choices[previous]?.type == C.TRACK_TYPE_TEXT))
            restoreSubtitle(previous)
        mutable.value = mutable.value.copy(subtitleLoading = false)
    }
    val state = mutable.asStateFlow()
    private val pictureMutable = MutableStateFlow(VideoPictureState())
    val pictureState = pictureMutable.asStateFlow()
    private var pictureUpdate: Runnable? = null
    private var picturePending: VideoPictureAdjustments? = null
    private var pictureLastSent = VideoPictureAdjustments()
    private var pictureRecoveryEpoch: Long? = null
    private var pictureSourceRestriction: String? = null
    /** Return true only when the owner has started one scoped original-path recovery. */
    var picturePipelineFailure: ((Long) -> Boolean)? = null
    /** Return true only after starting a scoped GL reopen of this same media generation. */
    var sdrToneMappingFallback: ((Long) -> Boolean)? = null
    var checkpoint: (() -> Unit)? = null
    private var engine: ExoPlayer? = null
    private var tvGain: TvPcmGain? = null
    val maximumVolume = if (enableTvVolumeBoost) 200 else 100
    private var requestedVolume = 100
    private var loadControl: PlaybackLoadControl? = null
    private var viewport: PlayerViewport? = null
    private var layer: MediaSubtitleLayer? = null
    private var subtitleSourceOffsetMs = 0L
    fun subtitleSourceOffset(value: Long) {
        subtitleSourceOffsetMs = value.coerceAtLeast(0)
        layer?.let { it.timelineOffsetMs = subtitleSourceOffsetMs; it.requestFrame((engine?.currentPosition ?: 0) + subtitleSourceOffsetMs) }
    }
    fun resizeMode(mode: Int) { viewport?.resizeMode(mode) }
    private var released = false
    private var temporaryRate: Float? = null
    private var seekTarget: Long? = null
    private var seekStartedAt = 0L
    private var externalJob: Job? = null
    private var externalSupCancellation: AtomicBoolean? = null
    private var externalRequest = 0L
    private var externalCompletion: CompletableDeferred<Boolean>? = null
    private class StreamingPgs(val id: Int, val name: String, val previous: Int,
        val onUsable: () -> Unit) {
        var coveredUntilUs = -1L
        var attached = false
        var ready = false
    }
    private var streamingPgs: StreamingPgs? = null
    private class StreamingAss(val id: Int, val name: String, val previous: Int, val onUsable: () -> Unit) {
        var coveredUntilMs = -1L
        var attached = false
        var ready = false
        var complete = false
    }
    private var streamingAss: StreamingAss? = null
    /** Called only after the renderer accepts a complete external source. Never persisted. */
    var subtitleChoiceRevision: Long = 0
        private set
    var externalSubtitleReady: ((String, String, String) -> Unit)? = null
    private val externalIdentities = mutableMapOf<Int, DecoderExternalSelection>()
    private val externalVersions = mutableMapOf<String, String>()
    private var discardPendingExternal: (() -> Unit)? = null
    private var confirmedPositionMs = 0L
    private class PendingRestore(val epoch: Long, val value: DecoderRestore) {
        var audioApplied = false
        var audioUserChoice = false
        var subtitleApplied = false
        var subtitleUserChoice = false
        var externalReady = false
        val failures = mutableListOf<String>()
    }
    private var pendingRestore: PendingRestore? = null
    private var restoreNotice: String? = null
    private var applyingSubtitleRestore = false
    private var selectedExternal: Int? = null
    private var subtitleDisabled = false
    private var subtitleExplicitlyChosen = false
    private var automaticSubtitleId: Int? = null
    private var audioSelection = AudioSelectionPolicy()
    private var audioRoles: Map<String, AudioTrackRole> = emptyMap()
    private val trackCommands = mutableMapOf<Int, Runnable>()
    private val trackTimeouts = mutableMapOf<Int, Runnable>()
    private data class Choice(val group: TrackGroup, val index: Int, val type: Int)
    private val choices = mutableMapOf<Int, Choice>()
    private val ids = mutableMapOf<Pair<TrackGroup, Int>, Int>()
    private val external = linkedMapOf<Int, NativeTrack>()
    private var nextId = 1 // IDs are never reused across media generations.
    private var textIsAss = false
    private var textIsCollected = false
    private var subtitleAppearance = TextSubtitleAppearance()
    suspend fun addSubtitleFont(name: String, bytes: ByteArray): Boolean {
        val target = layer ?: return false
        val epoch = session.generation
        val accepted = CompletableDeferred<Boolean>()
        target.externalFont(name, bytes) { accepted.complete(it) }
        return accepted.await() && session.accepts(epoch) && layer === target
    }
    fun textSubtitleAppearance(value: TextSubtitleAppearance) {
        subtitleAppearance = value
        viewport?.textAppearance(value)
    }
    private val ticker = object : Runnable {
        override fun run() { if (engine != null && !released) { publish(); handler.postDelayed(this, resources.uiTickMs) } }
    }
    val canAddExternalSubtitle get() = !released && session.active && layer != null && engine?.let {
        it.playerError == null && it.playbackState in setOf(Player.STATE_BUFFERING, Player.STATE_READY, Player.STATE_ENDED)
    } == true
    val wantsPlay: Boolean get() = session.wantsPlay
    /** Media3 retains this intent at ENDED; a segmented source can continue
     * without treating a natural segment boundary as a user pause. */
    val playWhenReady: Boolean get() = engine?.playWhenReady == true
    fun diagnosticSnapshot() = trace.snapshot()

    private var requestedVideoHeadroom = 0f
    private val requestedSdrMutable = MutableStateFlow(false)
    val sdrToneMappingRequested = requestedSdrMutable.asStateFlow()
    private val sdrToneMappingMutable = MutableStateFlow(SdrToneMappingState())
    val sdrToneMappingState = sdrToneMappingMutable.asStateFlow()

    private fun pictureRestriction(player: ExoPlayer): String? {
        pictureSourceRestriction?.let { return it }
        val format = player.videoFormat ?: return "正在确认视频格式"
        if (format.cryptoType != C.CRYPTO_TYPE_NONE || format.drmInitData != null ||
            player.currentMediaItem?.localConfiguration?.drmConfiguration != null)
            return "受保护的视频不支持普通画面调节"
        val mappedToSdr = requestedSdrMutable.value &&
            sdrToneMappingMutable.value.phase == SdrToneMappingPhase.ACTIVE &&
            mutable.value.videoOutput?.colorTransfer == C.COLOR_TRANSFER_SDR
        if (mappedToSdr) {
            return if (mutable.value.firstFrameRendered) null else "等待视频首帧"
        }
        val alternatives = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
            .flatMap { group -> (0 until group.length).map(group::getTrackFormat) }
        if (alternatives.size > 1 && alternatives.any {
                it.cryptoType != C.CRYPTO_TYPE_NONE || it.drmInitData != null ||
                    sourceDynamicRange(it.sampleMimeType, it.codecs, it.colorInfo?.colorTransfer) != "SDR"
            }) return "可切换画面轨道含 HDR、保护内容或未确认格式，暂不支持调节"
        return when (sourceDynamicRange(format.sampleMimeType, format.codecs, format.colorInfo?.colorTransfer)) {
            "SDR" -> if (mutable.value.firstFrameRendered) null else "等待视频首帧"
            "未知" -> "无法确认视频为 SDR，画面调节暂不可用"
            else -> "HDR 或杜比视界视频不支持普通画面调节"
        }
    }

    private fun pictureEffects(value: VideoPictureAdjustments): List<Effect> = buildList {
        if (kotlin.math.abs(value.exposure) > 0.005f || kotlin.math.abs(value.warmth) > 0.005f) {
            val gain = Math.pow(2.0, value.exposure.toDouble()).toFloat().coerceIn(0.25f, 3.0f)
            val r = (gain * (1f + value.warmth * 0.16f)).coerceAtLeast(0.1f)
            val g = gain.coerceAtLeast(0.1f)
            val b = (gain * (1f - value.warmth * 0.16f)).coerceAtLeast(0.1f)
            add(RgbAdjustment.Builder().setRedScale(r).setGreenScale(g).setBlueScale(b).build())
        }
        if (value.brightness != 0f) add(Brightness(value.brightness * .45f))
        if (value.contrast != 0f) add(Contrast(value.contrast * .65f))
        if (value.saturation != 0f) add(HslAdjustment.Builder().adjustSaturation(value.saturation * 65f).build())
        if (kotlin.math.abs(value.gamma) > 0.005f || value.grayscale > 0.005f || value.vignette > 0.005f) {
            add(PictureToneGlEffect(value.gamma, value.grayscale, value.vignette))
        }
    }

    fun beginPictureTransition(enabled: Boolean, error: String? = null) {
        cancelPictureUpdates()
        pictureMutable.value = pictureMutable.value.copy(
            phase = if (enabled) VideoPicturePhase.REOPENING else VideoPicturePhase.RESTORING,
            supported = false, reason = "正在重建视频画面", error = error,
        )
    }

    fun failPictureTransition(message: String) {
        if (requestedSdrMutable.value || sdrToneMappingMutable.value.phase == SdrToneMappingPhase.FAILED)
            sdrToneMappingMutable.value = SdrToneMappingState(SdrToneMappingPhase.FAILED, message)
        pictureMutable.value = pictureMutable.value.copy(phase = VideoPicturePhase.FAILED,
            supported = false, reason = "请重新打开视频", error = message)
        engine?.pause()
        mutable.value = mutable.value.copy(playing = false, phase = "播放失败", canSavePosition = false, error = message)
    }

    fun cancelPictureTransition(previous: VideoPictureState, message: String) {
        pictureMutable.value = previous.copy(error = message)
    }

    fun reportPictureRequestError(message: String) {
        pictureMutable.value = pictureMutable.value.copy(error = message)
    }

    fun reportSdrToneMappingFailure(message: String) {
        sdrToneMappingMutable.value = SdrToneMappingState(SdrToneMappingPhase.FAILED, message)
    }

    fun restrictPictureSource(reason: String) {
        pictureSourceRestriction = reason
        pictureMutable.value = pictureMutable.value.copy(supported = false, reason = reason)
    }

    private fun recoverPicture(player: ExoPlayer, epoch: Long, message: String) {
        if (released || engine !== player || !session.accepts(epoch) || pictureMutable.value.phase !in setOf(
                VideoPicturePhase.AWAITING_FIRST_FRAME, VideoPicturePhase.ACTIVE, VideoPicturePhase.RESTORING) ||
            pictureRecoveryEpoch == epoch) return
        pictureRecoveryEpoch = epoch
        cancelPictureUpdates()
        pictureMutable.value = pictureMutable.value.copy(phase = VideoPicturePhase.RESTORING,
            supported = false, reason = "正在恢复原画", error = message)
        handler.post {
            if (!released && engine === player && session.accepts(epoch) &&
                pictureMutable.value.phase == VideoPicturePhase.RESTORING && picturePipelineFailure?.invoke(epoch) != true) {
                failPictureTransition("画面处理失败，无法自动恢复，请重新打开视频")
            }
        }
    }

    /** The values are requests; Media3 processes renderer messages asynchronously. */
    fun setPictureAdjustments(value: VideoPictureAdjustments): Boolean {
        val player = engine ?: return false
        val before = pictureMutable.value
        if (before.phase != VideoPicturePhase.ACTIVE) return false
        val restriction = pictureRestriction(player)
        if (restriction != null) {
            pictureMutable.value = before.copy(supported = false, reason = restriction, error = "画面设置未更改")
            return false
        }
        picturePending = value
        pictureMutable.value = before.copy(adjustments = value, requestSequence = before.requestSequence + 1, error = null)
        if (pictureUpdate == null) {
            val epoch = before.mediaGeneration
            val update = Runnable {
                pictureUpdate = null
                val requested = picturePending.also { picturePending = null } ?: return@Runnable
                if (released || engine !== player || !session.accepts(epoch) || pictureMutable.value.phase != VideoPicturePhase.ACTIVE) return@Runnable
                val changedRestriction = pictureRestriction(player)
                if (changedRestriction != null) {
                    recoverPicture(player, epoch, changedRestriction)
                    return@Runnable
                }
                try {
                    player.setVideoEffects(pictureEffects(requested))
                    if (!player.playWhenReady) player.setVideoEffects(VideoFrameProcessor.REDRAW)
                    pictureLastSent = requested
                } catch (_: Exception) {
                    val restored = runCatching {
                        player.setVideoEffects(pictureEffects(pictureLastSent))
                        if (!player.playWhenReady) player.setVideoEffects(VideoFrameProcessor.REDRAW)
                    }.isSuccess
                    pictureMutable.value = pictureMutable.value.copy(adjustments = pictureLastSent, error = "画面设置未能发送，已还原上次选择")
                    if (!restored) recoverPicture(player, epoch, "画面处理不可用，正在恢复原画")
                }
            }
            pictureUpdate = update
            handler.postDelayed(update, 32)
        }
        return true
    }

    private fun cancelPictureUpdates() {
        pictureUpdate?.let(handler::removeCallbacks)
        pictureUpdate = null
        picturePending = null
    }

    fun videoHeadroom(value: Float) {
        require(value == 0f || value.isFinite() && value in 1f..10000f)
        if (requestedVideoHeadroom == value) return
        requestedVideoHeadroom = value
        if (android.os.Build.VERSION.SDK_INT >= 35) viewport?.video?.setDesiredHdrHeadroom(value)
    }

    private var currentUsesTexture = false
    private fun bindVideoOutput(player: ExoPlayer, target: PlayerViewport) {
        target.setUseTextureSurface(currentUsesTexture)
        if (currentUsesTexture) {
            player.clearVideoSurfaceView(target.video)
            player.setVideoTextureView(target.sdrTexture)
        } else {
            player.clearVideoTextureView(target.sdrTexture)
            player.setVideoSurfaceView(target.video)
        }
    }

    fun attach(view: ViewGroup) {
        if (released) return
        detach()
        val target = if (view is PlayerViewport) view else PlayerViewport(view.context).also {
            view.addView(it, ViewGroup.LayoutParams(-1, -1))
        }
        viewport = target
        if (android.os.Build.VERSION.SDK_INT >= 35) target.video.setDesiredHdrHeadroom(requestedVideoHeadroom)
        target.textAppearance(subtitleAppearance)
        target.subtitles(layer)
        engine?.let { target.videoSize(it.videoSize.width, it.videoSize.height, it.videoSize.pixelWidthHeightRatio); bindVideoOutput(it, target) }
        trace.record(PlaybackTraceAction.ATTACH)
    }
    /** Small, in-memory sample of the video layer only. Never capture the activity or subtitles. */
    suspend fun sampleVideoColors(generation: Long): android.graphics.Bitmap? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
            val target = viewport ?: return@withContext null
            if (mutable.value.mediaGeneration != generation || !mutable.value.firstFrameRendered) return@withContext null
            if (currentUsesTexture) return@withContext target.sdrTexture.getBitmap(64, 36)
            if (!target.video.holder.surface.isValid) return@withContext null
            val sample = android.graphics.Bitmap.createBitmap(64, 36, android.graphics.Bitmap.Config.ARGB_8888)
            kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
                android.view.PixelCopy.request(target.video, sample, { result ->
                    val valid = result == android.view.PixelCopy.SUCCESS && viewport === target &&
                        mutable.value.mediaGeneration == generation
                    continuation.resumeWith(Result.success(sample.takeIf { valid }))
                }, android.os.Handler(android.os.Looper.getMainLooper()))
            }
        }

    fun detach(view: PlayerViewport) { if (viewport === view) detach() }
    fun detach() {
        viewport?.let {
            engine?.clearVideoSurfaceView(it.video)
            engine?.clearVideoTextureView(it.sdrTexture)
            it.subtitles(null)
        }
        viewport = null
        trace.record(PlaybackTraceAction.DETACH)
    }
    fun open(url: String, positionMs: Long = 0, autoplay: Boolean = true, videoDecodePolicy: VideoDecodePolicy = VideoDecodePolicy.AUTO,
        dataSourceFactory: androidx.media3.datasource.DataSource.Factory? = null) {
        openMedia(url, positionMs, autoplay, videoDecodePolicy, dataSourceFactory, null, null, false)
    }
    fun openRestoring(url: String, restore: DecoderRestore, autoplay: Boolean,
        videoDecodePolicy: VideoDecodePolicy, dataSourceFactory: androidx.media3.datasource.DataSource.Factory? = null,
        picture: VideoPictureAdjustments? = null, pictureTransition: Boolean = false, requestSdr: Boolean = false,
        sdrUseGl: Boolean = false) {
        openMedia(url, restore.positionMs, autoplay, videoDecodePolicy, dataSourceFactory, restore, picture, pictureTransition, requestSdr, sdrUseGl)
    }
    private fun openMedia(url: String, positionMs: Long, autoplay: Boolean, videoDecodePolicy: VideoDecodePolicy,
        dataSourceFactory: androidx.media3.datasource.DataSource.Factory?, restore: DecoderRestore?,
        picture: VideoPictureAdjustments?, pictureTransition: Boolean, requestSdr: Boolean = false, sdrUseGl: Boolean = false) {
        if (released) return
        require(!sdrUseGl || requestSdr)
        currentUsesTexture = requestSdr
        val sdrFailure = sdrToneMappingMutable.value.takeIf { pictureTransition && it.phase == SdrToneMappingPhase.FAILED }
        disposeMedia()
        requestedSdrMutable.value = requestSdr
        sdrToneMappingMutable.value = if (requestSdr) SdrToneMappingState(SdrToneMappingPhase.SWITCHING)
            else sdrFailure ?: SdrToneMappingState()
        pictureSourceRestriction = null
        pictureRecoveryEpoch = null
        pictureLastSent = picture ?: VideoPictureAdjustments()
        pictureMutable.value = if (picture != null) pictureMutable.value.copy(
            phase = VideoPicturePhase.AWAITING_FIRST_FRAME, adjustments = picture,
            supported = false, reason = "等待视频首帧", error = null,
        ) else if (pictureTransition) pictureMutable.value.copy(
            phase = VideoPicturePhase.RESTORING, supported = false, reason = "等待原画首帧",
        ) else VideoPictureState()
        restore?.let { session.selectRate(it.baseRate) }
        val epoch = session.open(autoplay)
        pictureMutable.value = pictureMutable.value.copy(mediaGeneration = epoch, requestSequence = 0)
        pendingRestore = restore?.let { PendingRestore(epoch, it) }
        restoreNotice = null
        confirmedPositionMs = restore?.positionMs ?: 0
        temporaryRate = null; seekTarget = null
        choices.clear(); ids.clear(); external.clear(); externalIdentities.clear(); externalVersions.clear(); selectedExternal = null
        subtitleDisabled = restore != null
        subtitleExplicitlyChosen = restore != null && restore.subtitleMode != DecoderSubtitleMode.AUTO
        automaticSubtitleId = null
        audioSelection = AudioSelectionPolicy(restoring = restore?.audio != null || restore?.audioOff == true)
        // Extractors run off-main; one map belongs only to this media generation.
        val currentAudioRoles = java.util.concurrent.ConcurrentHashMap<String, AudioTrackRole>()
        audioRoles = currentAudioRoles
        mutable.value = PlayerState(phase = "正在打开视频", rate = session.preferredRate, mediaGeneration = epoch,
            videoDecodePolicy = videoDecodePolicy, subtitleDelayMs = restore?.subtitleDelayMs ?: 0)
        trace.beginOpen(positionMs)
        val subtitles = MediaSubtitleLayer(context, resources, positionMs).also { current ->
            current.timelineOffsetMs = subtitleSourceOffsetMs
            current.failed = { if (session.accepts(epoch)) mutable.value = mutable.value.copy(subtitleLoading = false, operationError = "字幕渲染失败，请重试或选择其他字幕") }
        }
        layer = subtitles
        subtitles.delayMs = restore?.subtitleDelayMs ?: 0
        viewport?.subtitles(subtitles)
        val decoderKinds = java.util.concurrent.ConcurrentHashMap<String, String>()
        val decoderRequests = java.util.concurrent.ConcurrentHashMap<String, Pair<Boolean, Boolean>>()
        var playingFromPosition: Long? = null
        val recoverBypassDolbyVision = java.util.concurrent.atomic.AtomicBoolean(false)
        val recoverWithSoftware = java.util.concurrent.atomic.AtomicBoolean(false)
        var dolbyFallbackCompleted = false
        var softwareDecoderReadyAt = Long.MAX_VALUE
        var recoveryCompleted = false
        lateinit var videoOutputProbe: VideoOutputProbe
        lateinit var evaluateSdrOutput: (Boolean) -> Unit
        videoOutputProbe = VideoOutputProbe(requestSdr && !sdrUseGl) { output ->
            handler.post {
                if (!released && session.accepts(epoch) && engine != null && videoOutputProbe.isCurrent(output)) {
                    mutable.value = mutable.value.copy(videoOutput = output)
                    if (requestSdr) evaluateSdrOutput(false)
                    if (BuildConfig.DEBUG) android.util.Log.i("FilewayVideoOutput",
                        "epoch=$epoch codecSession=${output.codecSession} decoder=${output.decoderName} " +
                            "mime=${output.decoderMime} configured=${output.configuredMime} output=${output.outputMime} " +
                            "space=${output.colorSpace} transfer=${output.colorTransfer} range=${output.colorRange} staticHdr=${output.staticHdrMetadata} gl=${output.glToneMapped}")
                }
            }
        }
        val mediaGain = if (enableTvVolumeBoost) TvPcmGain() else null
        tvGain = mediaGain
        val factory = object : DefaultRenderersFactory(context) {
            override fun buildVideoRenderers(context: Context, extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean, eventHandler: Handler,
                eventListener: VideoRendererEventListener, allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>) {
                if (!sdrUseGl) {
                    super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                        eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
                    return
                }
                // Only this renderer owns the GL graph, so a different extension
                // renderer cannot be mistaken for a confirmed graph output.
                val builder = MediaCodecVideoRenderer.Builder(context)
                    .setCodecAdapterFactory(getCodecAdapterFactory())
                    .setMediaCodecSelector(mediaCodecSelector)
                    .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                    .setEnableDecoderFallback(enableDecoderFallback)
                    .setEventHandler(eventHandler)
                    .setEventListener(eventListener)
                    .setMaxDroppedFramesToNotify(DefaultRenderersFactory.MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)
                out.add(SdrToneMappingVideoRenderer(builder, videoOutputProbe::glToneMappingGraphConfigured))
            }
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean): AudioSink? {
                val gain = mediaGain ?: return super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams)
                val sink = DefaultAudioSink.Builder(context)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                    .setAudioProcessors(arrayOf(gain))
                    .build()
                // TV application volume applies to decoded PCM. Encoded output would bypass it.
                return object : ForwardingAudioSink(sink) {
                    override fun getFormatSupport(format: Format): Int =
                        if (format.sampleMimeType == MimeTypes.AUDIO_RAW) super.getFormatSupport(format)
                        else AudioSink.SINK_FORMAT_UNSUPPORTED

                    override fun supportsFormat(format: Format): Boolean =
                        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

                    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
                        AudioOffloadSupport.DEFAULT_UNSUPPORTED
                }
            }
            override fun getCodecAdapterFactory() = videoOutputProbe.observe(super.getCodecAdapterFactory())
            override fun buildMiscellaneousRenderers(context: Context, eventHandler: Handler, extensionRendererMode: Int, out: ArrayList<Renderer>) {
                super.buildMiscellaneousRenderers(context, eventHandler, extensionRendererMode, out)
                out.add(MediaSubtitleLayer.Clock(subtitles))
            }
        }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON).setEnableDecoderFallback(true)
            .setMediaCodecSelector { mime, secure, tunneling ->
                if (recoverBypassDolbyVision.get() && mime == MimeTypes.VIDEO_DOLBY_VISION) {
                    return@setMediaCodecSelector emptyList()
                }
                val decoders = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
                if (MimeTypes.isVideo(mime)) decoders.forEach {
                    decoderKinds[it.name] = when { it.hardwareAccelerated -> "硬件"; it.softwareOnly -> "软件"; else -> "未知" }
                    decoderRequests[it.name] = secure to tunneling
                }
                if (!MimeTypes.isVideo(mime)) decoders else when (videoDecodePolicy) {
                    VideoDecodePolicy.AUTO -> if (recoverWithSoftware.get()) decoders.filter { it.softwareOnly }
                        else decoders.sortedByDescending { it.hardwareAccelerated }
                    VideoDecodePolicy.HARDWARE -> decoders.filter { it.hardwareAccelerated }
                    VideoDecodePolicy.SOFTWARE -> decoders.filter { it.softwareOnly }
                }
            }
        val extractors = ExtractorsFactory {
            DefaultExtractorsFactory().createExtractors().map {
                val extractor = if (it is MatroskaExtractor) MediaSubtitleExtractor(subtitles, resources) { id, role -> currentAudioRoles[id] = role } else it
                (dataSourceFactory as? PlaybackDataSourceFactory)?.wrapExtractor(extractor) ?: extractor
            }.toTypedArray()
        }
        val bufferControl = PlaybackLoadControl(resources.bufferBytes).also { loadControl = it }
        val mediaSources = if (dataSourceFactory == null) DefaultMediaSourceFactory(context, extractors) else DefaultMediaSourceFactory(dataSourceFactory, extractors)
        if (dataSourceFactory is PlaybackDataSourceFactory)
            mediaSources.setLoadErrorHandlingPolicy(dataSourceFactory.errorPolicy())
        val player = ExoPlayer.Builder(context, factory).setLoadControl(bufferControl)
            .setMediaSourceFactory(mediaSources).build()
        engine = player
        // Even an empty list creates the processing graph, so call this only after an explicit opt-in.
        if (picture != null || sdrUseGl) try { player.setVideoEffects(picture?.let(::pictureEffects) ?: emptyList()) }
        catch (failure: Exception) { throw PicturePipelineSetupException(failure) }
        player.setVideoFrameMetadataListener { presentationTimeUs, releaseTimeNs, format, mediaFormat ->
            videoOutputProbe.onVideoFrameAboutToBeRendered(presentationTimeUs, releaseTimeNs, format, mediaFormat)
        }
        applyVolume(player, restore?.volume ?: 100)
        if (subtitleDisabled) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        trace.record(PlaybackTraceAction.ENGINE_READY); trace.record(PlaybackTraceAction.PLAYER_READY)
        fun current() = !released && engine === player && session.accepts(epoch)
        var fallbackAttempted = false
        var fallbackStarted = false
        evaluateSdrOutput = evaluate@ { allowFallback ->
            if (!requestSdr || !current() || !mutable.value.firstFrameRendered || fallbackStarted) return@evaluate
            val output = mutable.value.videoOutput
            if (output?.colorTransfer == C.COLOR_TRANSFER_SDR) {
                val transfer = player.videoFormat?.colorInfo?.colorTransfer
                val reason = if (output.glToneMapped && transfer !in setOf(C.COLOR_TRANSFER_ST2084, C.COLOR_TRANSFER_HLG))
                    "当前输出 SDR，但片源色彩信息不足，HDR 或杜比视界映射效果未确认" else null
                sdrToneMappingMutable.value = SdrToneMappingState(SdrToneMappingPhase.ACTIVE, reason)
                if (picture != null && pictureMutable.value.phase == VideoPicturePhase.AWAITING_FIRST_FRAME) {
                    val restriction = pictureRestriction(player)
                    if (restriction == null) pictureMutable.value = pictureMutable.value.copy(
                        phase = VideoPicturePhase.ACTIVE, supported = true, reason = null)
                    else recoverPicture(player, epoch, restriction)
                } else if (picture == null && pictureMutable.value.phase == VideoPicturePhase.ORIGINAL) {
                    val restriction = pictureRestriction(player)
                    pictureMutable.value = pictureMutable.value.copy(supported = restriction == null, reason = restriction)
                }
                return@evaluate
            }
            if (!allowFallback) {
                if (output?.colorTransfer != null && sdrToneMappingMutable.value.phase == SdrToneMappingPhase.ACTIVE) {
                    sdrToneMappingMutable.value = SdrToneMappingState(SdrToneMappingPhase.UNCONFIRMED, "当前视频输出已变为非 SDR")
                }
                return@evaluate
            }
            if (!sdrUseGl && !fallbackAttempted) {
                fallbackAttempted = true
                sdrToneMappingMutable.value = SdrToneMappingState(SdrToneMappingPhase.SWITCHING, "正在尝试兼容模式")
                fallbackStarted = sdrToneMappingFallback?.invoke(epoch) == true
                if (fallbackStarted) return@evaluate
            }
            sdrToneMappingMutable.value = SdrToneMappingState(SdrToneMappingPhase.UNCONFIRMED,
                if (output?.colorTransfer == null) "未收到 SDR 输出信息，无法确认转换是否生效"
                else "当前视频输出仍非 SDR，转换未生效")
            if (picture != null && pictureMutable.value.phase == VideoPicturePhase.AWAITING_FIRST_FRAME) {
                recoverPicture(player, epoch, "未能确认 SDR 输出，正在恢复原画")
            }
        }
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        player.setHandleAudioBecomingNoisy(true)
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) { if (current()) publish() }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (!current()) return
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                    playingFromPosition = newPosition.positionMs.takeIf { player.isPlaying }
                    mutable.value = mutable.value.copy(naturalEnd = false)
                }
                if (seekTarget != null && reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT)
                    seekTarget = newPosition.positionMs.coerceAtLeast(0)
            }
            override fun onTracksChanged(tracks: Tracks) {
                if (!current()) return
                refreshTracks()
                if (picture != null && pictureMutable.value.phase == VideoPicturePhase.ACTIVE && player.videoFormat != null) {
                    pictureRestriction(player)?.let { recoverPicture(player, epoch, it) }
                }
                if (videoDecodePolicy == VideoDecodePolicy.HARDWARE && tracks.containsType(C.TRACK_TYPE_VIDEO) &&
                    !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, /* allowExceedsCapabilities = */ true)) {
                    pause()
                    mutable.value = mutable.value.copy(canSavePosition = false,
                        error = "没有可用的硬件视频解码器，请在设置中选择自动或软件解码")
                }
            }
            override fun onRenderedFirstFrame() {
                if (current() && player.playerError == null) {
                    mutable.value = mutable.value.copy(firstFrameRendered = true)
                    trace.record(PlaybackTraceAction.VIDEO_OUTPUT); publish()
                    if (requestSdr) {
                        evaluateSdrOutput(false)
                        // Output metadata and first-frame events travel through
                        // different callbacks. Give both a chance to arrive.
                        handler.postDelayed({ if (current()) evaluateSdrOutput(true) }, 750)
                    }
                    if (picture != null && pictureMutable.value.phase == VideoPicturePhase.AWAITING_FIRST_FRAME) {
                        val awaitingSdr = requestSdr && sdrToneMappingMutable.value.phase == SdrToneMappingPhase.SWITCHING
                        val restriction = pictureRestriction(player)
                        if (restriction == null) pictureMutable.value = pictureMutable.value.copy(
                            phase = VideoPicturePhase.ACTIVE, supported = true, reason = null)
                        else if (!awaitingSdr) recoverPicture(player, epoch, restriction)
                    } else if (picture == null && pictureTransition && pictureMutable.value.phase == VideoPicturePhase.RESTORING) {
                        if (!requestSdr && sdrToneMappingMutable.value.phase == SdrToneMappingPhase.FAILED)
                            sdrToneMappingMutable.value = SdrToneMappingState(SdrToneMappingPhase.FAILED,
                                "此视频暂时无法转换，已恢复自动模式")
                        val restriction = pictureRestriction(player)
                        pictureMutable.value = pictureMutable.value.copy(phase = VideoPicturePhase.ORIGINAL,
                            adjustments = VideoPictureAdjustments(), supported = restriction == null, reason = restriction,
                            error = pictureMutable.value.error?.let { "画面处理失败，已恢复原画" })
                    }
                }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (current()) {
                    subtitles.storageWidth = videoSize.width; subtitles.storageHeight = videoSize.height
                    viewport?.videoSize(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio)
                }
            }
            override fun onSurfaceSizeChanged(width: Int, height: Int) {
                if (current() && !currentUsesTexture && width > 0 && height > 0) viewport?.synchronizeVideoSurface()
            }
            override fun onCues(cueGroup: CueGroup) {
                if (current() && !subtitleDisabled && !textIsAss && !textIsCollected && selectedExternal == null) viewport?.showCues(cueGroup.cues)
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!current()) return
                if (!playWhenReady) session.pause()
                else if (!session.wantsPlay) player.pause()
                if (!playWhenReady) { publish(); checkpoint?.invoke() }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (!current() || playbackState != Player.STATE_ENDED) return
                // A seek directly to the end also emits STATE_ENDED.
                val playedToEnd = playingFromPosition?.let { player.currentPosition > it } == true
                mutable.value = mutable.value.copy(naturalEnd = playedToEnd && seekTarget == null)
                session.pause()
                // Media3 retains playWhenReady at EOF. A later seek must preserve pause intent.
                if (player.playWhenReady) player.pause()
                else { publish(); checkpoint?.invoke() }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (current() && isPlaying) playingFromPosition = player.currentPosition
            }
            override fun onPlayerError(error: PlaybackException) {
                if (!current()) return
                mutable.value = mutable.value.copy(canSavePosition = false)
                trace.record(PlaybackTraceAction.ERROR, error.errorCode.toDouble())
                if (requestSdr && error is androidx.media3.exoplayer.ExoPlaybackException &&
                    MimeTypes.isVideo(error.rendererFormat?.sampleMimeType) && error.errorCode in setOf(
                        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FAILED,
                        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)) {
                    if (!sdrUseGl && !fallbackAttempted) {
                        fallbackAttempted = true
                        sdrToneMappingMutable.value = SdrToneMappingState(SdrToneMappingPhase.SWITCHING, "正在尝试兼容模式")
                        fallbackStarted = sdrToneMappingFallback?.invoke(epoch) == true
                        if (fallbackStarted) return
                    }
                    sdrToneMappingMutable.value = SdrToneMappingState(SdrToneMappingPhase.FAILED, "SDR 输出不可用，正在恢复原画")
                    pictureMutable.value = pictureMutable.value.copy(phase = VideoPicturePhase.RESTORING)
                    recoverPicture(player, epoch, "此设备不支持 SDR 映射，正在恢复原画")
                    return
                }
                if (sdrUseGl && error.errorCode in setOf(PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED,
                        PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED)) {
                    sdrToneMappingMutable.value = SdrToneMappingState(SdrToneMappingPhase.FAILED, "SDR 兼容模式不可用，正在恢复原画")
                    pictureMutable.value = pictureMutable.value.copy(phase = VideoPicturePhase.RESTORING)
                    recoverPicture(player, epoch, "SDR 兼容模式不可用，正在恢复原画")
                    return
                }
                if (picture != null && error.errorCode in setOf(
                        PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED,
                        PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED) &&
                    pictureMutable.value.phase in setOf(VideoPicturePhase.AWAITING_FIRST_FRAME, VideoPicturePhase.ACTIVE, VideoPicturePhase.RESTORING)) {
                    recoverPicture(player, epoch, "画面处理不可用，正在恢复原画")
                    return
                }
                if (videoDecodePolicy == VideoDecodePolicy.AUTO && !recoverBypassDolbyVision.get() &&
                    error is androidx.media3.exoplayer.ExoPlaybackException &&
                    isHevcCompatibleDolbyVision(error.rendererFormat) &&
                    error.errorCode in setOf(
                        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                        PlaybackException.ERROR_CODE_DECODING_FAILED,
                        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    ) && recoverBypassDolbyVision.compareAndSet(false, true)) {
                    recoverWithSoftware.set(false)
                    mutable.value = mutable.value.copy(playing = false, firstFrameRendered = false, videoOutput = null,
                        decoderRecovery = "杜比视界解码失败，正在切换 HDR10/HEVC 兼容解码")
                    handler.post {
                        if (current() && player.playerError === error) {
                            loadControl?.resetProgress()
                            mutable.value = mutable.value.copy(firstFrameRendered = false)
                            player.playWhenReady = session.wantsPlay
                            player.prepare()
                        }
                    }
                    return
                }
                val failedCodec = generateSequence(error.cause) { it.cause }.take(8)
                    .filterIsInstance<MediaCodecDecoderException>().firstOrNull()?.codecInfo
                if (videoDecodePolicy == VideoDecodePolicy.AUTO && !recoverWithSoftware.get() &&
                    failedCodec != null && failedCodec.hardwareAccelerated && MimeTypes.isVideo(failedCodec.mimeType)) {
                    val available = runCatching {
                        // CodecInfo flags describe supported features, not the
                        // secure/tunneling mode requested for this playback.
                        val requested = decoderRequests[failedCodec.name] ?: return@runCatching false
                        MediaCodecSelector.DEFAULT.getDecoderInfos(failedCodec.mimeType, requested.first, requested.second).any { it.softwareOnly }
                    }.getOrDefault(false)
                    if (available && recoverWithSoftware.compareAndSet(false, true)) {
                        mutable.value = mutable.value.copy(playing = false, firstFrameRendered = false, videoOutput = null,
                            decoderRecovery = "硬件解码失败，正在尝试软件解码；HDR 输出尚未确认")
                        handler.post {
                            if (current() && player.playerError === error) {
                                // Reprepare the same media/lease at the retained position.
                                // Keep track parameters, rate and current pause intent.
                                loadControl?.resetProgress()
                                mutable.value = mutable.value.copy(firstFrameRendered = false)
                                player.playWhenReady = session.wantsPlay
                                player.prepare()
                            }
                        }
                        return
                    }
                }
                cancelTrackRequest(C.TRACK_TYPE_AUDIO); cancelTrackRequest(C.TRACK_TYPE_TEXT)
                // An engine failure is not a user pause. Keep the last intent for
                // an explicit decoder-policy reopen; actual playback remains stopped.
                mutable.value = mutable.value.copy(playing = false, phase = "播放失败", videoOutput = null,
                    decoderRecovery = if (recoverWithSoftware.get() && !recoveryCompleted) "软件解码未能恢复，请手动重试" else mutable.value.decoderRecovery,
                    error = when (error.errorCode) {
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "网络读取失败，请检查连接后重试"
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "这条视频或音轨暂时无法解码，请尝试其他音轨"
                    else -> "视频无法继续播放，请重试或选择其他文件"
                })
            }
        })
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                if (current()) {
                    mutable.value = mutable.value.copy(videoDecoder = decoderName, videoDecoderKind = decoderKinds[decoderName] ?: "未知")
                    if (recoverWithSoftware.get() && mutable.value.videoDecoderKind == "软件") softwareDecoderReadyAt = initializedTimestampMs
                }
            }
            override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
                if (current() && player.playerError == null && recoverBypassDolbyVision.get() && !dolbyFallbackCompleted &&
                    !recoverWithSoftware.get()) {
                    dolbyFallbackCompleted = true
                    mutable.value = mutable.value.copy(decoderRecovery = "已自动切换 HDR10/HEVC 兼容解码")
                }
                if (current() && player.playerError == null && recoverWithSoftware.get() && renderTimeMs >= softwareDecoderReadyAt) {
                    recoveryCompleted = true
                    mutable.value = mutable.value.copy(decoderRecovery = "已使用软件解码恢复画面；HDR 输出尚未确认")
                }
            }
            override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                if (current()) mutable.value = mutable.value.copy(audioDecoder = decoderName)
            }
            override fun onVideoDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
                if (current() && mutable.value.videoDecoder == decoderName) {
                    mutable.value = mutable.value.copy(videoDecoder = "未知", videoDecoderKind = "未知", videoOutput = null)
                    if (requestedSdrMutable.value && sdrToneMappingMutable.value.phase == SdrToneMappingPhase.ACTIVE) {
                        sdrToneMappingMutable.value = SdrToneMappingState(SdrToneMappingPhase.UNCONFIRMED, "解码器已释放，等待重新确认输出")
                    }
                }
            }
            override fun onAudioDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
                if (current() && mutable.value.audioDecoder == decoderName) mutable.value = mutable.value.copy(audioDecoder = "未知")
            }
        })
        viewport?.let { bindVideoOutput(player, it) }
        player.setPlaybackSpeed(session.preferredRate)
        val item = MediaItem.Builder().setUri(url).apply {
            if (url.substringBefore('?').endsWith(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        player.setMediaItem(item, positionMs.coerceAtLeast(0))
        trace.record(PlaybackTraceAction.MEDIA_SET)
        player.prepare(); player.playWhenReady = autoplay
        if (autoplay) trace.record(PlaybackTraceAction.PLAY_REQUEST)
        handler.post(ticker)
    }
    private fun publish() {
        val player = engine ?: return
        layer?.nativeBufferedThrough(player.bufferedPosition.coerceAtLeast(0))
        activateStreamingPgs()
        activateStreamingAss()
        val previous = mutable.value
        if (previous.error != null) {
            if (previous.canSavePosition) mutable.value = previous.copy(canSavePosition = false)
            return
        }
        if (seekTarget != null && player.playbackState in setOf(Player.STATE_READY, Player.STATE_ENDED) &&
            kotlin.math.abs(player.currentPosition - requireNotNull(seekTarget)) < 1000) {
            trace.record(PlaybackTraceAction.SEEK_REACHED, player.currentPosition.toDouble()); seekTarget = null
        }
        val seekStalled = seekTarget != null && SystemClock.elapsedRealtime() - seekStartedAt >= 30_000
        if (previous.positionMs == 0L && player.currentPosition > 0) trace.record(PlaybackTraceAction.FIRST_CLOCK, player.currentPosition.toDouble())
        if (previous.playing != player.isPlaying) trace.record(if (player.isPlaying) PlaybackTraceAction.PLAYING else PlaybackTraceAction.PAUSED)
        val format = player.videoFormat
        val colors = format?.colorInfo
        val audioCounters = player.audioDecoderCounters?.also { it.ensureUpdated() }
        mutable.value = previous.copy(
            phase = when {
                player.playbackState == Player.STATE_ENDED -> "播放完毕"
                seekStalled -> "跳转等待超时"
                seekTarget != null -> "正在跳转"
                !player.playWhenReady -> "已暂停"
                player.playbackState == Player.STATE_BUFFERING -> if (previous.firstFrameRendered) "正在缓冲" else "正在打开视频"
                player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE -> "已暂停"
                else -> "正在播放"
            }, playing = player.isPlaying, ended = player.playbackState == Player.STATE_ENDED, positionMs = player.currentPosition.coerceAtLeast(0), durationMs = player.duration.coerceAtLeast(0),
            canSavePosition = (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED) &&
                seekTarget == null && player.playerError == null,
            seekable = player.isCurrentMediaItemSeekable,
            seeking = seekTarget != null && !seekStalled,
            seekError = if (seekStalled) "跳转等待过久，请重新选择进度或重试播放" else null,
            waitingForBuffer = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING,
            buffering = if (player.playbackState == Player.STATE_READY) 100f else (loadControl?.percent ?: 0).coerceAtMost(99).toFloat(),
            bufferedPositionMs = player.bufferedPosition.coerceAtLeast(0),
            subtitleLoading = streamingAss?.let { !it.complete } ?:
                streamingPgs?.let { !it.ready || subtitlePositionUs(player.currentPosition) >= it.coveredUntilUs } ?: previous.subtitleLoading,
            subtitleFontNotice = layer?.subtitleFontNotice(),
            nativeSubtitleNeedsSource = previous.selectedSubtitle >= 0 && nativeSubtitleIdentity(previous.selectedSubtitle) != null && !nativeSubtitleCovered(previous.selectedSubtitle),
            audioRenderedBuffers = audioCounters?.renderedOutputBufferCount ?: 0,
            audioSkippedBuffers = audioCounters?.skippedOutputBufferCount ?: 0,
            width = player.videoSize.width, height = player.videoSize.height, rate = player.playbackParameters.speed, volume = requestedVolume,
            sourceVideoCodec = format?.codecs ?: format?.sampleMimeType ?: "未知",
            sourceDynamicRange = sourceDynamicRange(format?.sampleMimeType, format?.codecs, colors?.colorTransfer),
            sourceColorSpace = when (colors?.colorSpace) {
                C.COLOR_SPACE_BT2020 -> "BT.2020"
                C.COLOR_SPACE_BT709 -> "BT.709"
                C.COLOR_SPACE_BT601 -> "BT.601"
                else -> "未知"
            },
        )
        if (pictureMutable.value.phase in setOf(VideoPicturePhase.ORIGINAL, VideoPicturePhase.ACTIVE)) {
            val reason = pictureRestriction(player)
            val picture = pictureMutable.value
            if (picture.supported != (reason == null) || picture.reason != reason)
                pictureMutable.value = picture.copy(supported = reason == null, reason = reason)
            if (picture.phase == VideoPicturePhase.ACTIVE && reason != null && player.videoFormat != null && mutable.value.firstFrameRendered)
                recoverPicture(player, session.generation, reason)
        }
        if (mutable.value.canSavePosition) confirmedPositionMs = mutable.value.positionMs
        applyDecoderRestore()
    }
    fun decoderRestoreSnapshot(): DecoderRestore? {
        if (!session.active || engine == null) return null
        publish()
        val value = mutable.value
        fun identity(id: Int) = choices[id]?.let { DecoderTrackIdentity.from(it.type, it.group.getFormat(it.index)) }
        val selected = selectedExternal?.let(externalIdentities::get)
        val mode = when {
            !subtitleExplicitlyChosen -> DecoderSubtitleMode.AUTO
            subtitleDisabled && selected == null -> DecoderSubtitleMode.OFF
            selected != null -> DecoderSubtitleMode.EXTERNAL
            value.selectedSubtitle >= 0 -> DecoderSubtitleMode.INTERNAL
            else -> DecoderSubtitleMode.OFF
        }
        return DecoderRestore(confirmedPositionMs, session.wantsPlay, session.preferredRate, value.volume,
            identity(value.selectedAudio), engine!!.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO),
            mode, identity(value.selectedSubtitle), selected,
            externalVersions.toMap() + (selected?.sourceVersion?.let { mapOf(selected.sourceKey to it) } ?: emptyMap()), value.subtitleDelayMs)
    }
    /** Retain still-pending track intentions when a graphics failure interrupts restoration. */
    fun pictureRestoreSnapshot(): DecoderRestore? {
        val current = decoderRestoreSnapshot() ?: return null
        val pending = pendingRestore?.takeIf { session.accepts(it.epoch) } ?: return current
        return current.copy(
            audio = if (pending.audioUserChoice) current.audio else pending.value.audio,
            audioOff = if (pending.audioUserChoice) current.audioOff else pending.value.audioOff,
            subtitleMode = if (pending.subtitleUserChoice) current.subtitleMode else pending.value.subtitleMode,
            subtitle = if (pending.subtitleUserChoice) current.subtitle else pending.value.subtitle,
            externalSubtitle = if (pending.subtitleUserChoice) current.externalSubtitle else pending.value.externalSubtitle,
            externalSources = pending.value.externalSources + current.externalSources,
        )
    }
    fun reportDecoderRestoreError(epoch: Long, message: String) {
        if (!session.accepts(epoch)) return
        restoreNotice = listOfNotNull(restoreNotice, message).distinct().joinToString("；")
        mutable.value = mutable.value.copy(operationError = restoreNotice)
    }
    /** Imports have completed (or failed); only this generation may select their semantic identity. */
    fun finishDecoderRestore(epoch: Long, failures: List<String>) {
        val pending = pendingRestore?.takeIf { it.epoch == epoch && session.accepts(epoch) } ?: return
        pending.failures.addAll(failures)
        pending.externalReady = true
        applyDecoderRestore()
    }
    fun wantsDecoderSubtitleRestore(epoch: Long) = pendingRestore?.let {
        it.epoch == epoch && session.accepts(epoch) && !it.subtitleUserChoice
    } == true
    fun cancelDecoderRestore(epoch: Long) {
        val pending = pendingRestore?.takeIf { it.epoch == epoch && session.accepts(epoch) } ?: return
        pendingRestore = null
        if (!pending.audioUserChoice) cancelTrackRequest(C.TRACK_TYPE_AUDIO)
        if (!pending.subtitleUserChoice) {
            cancelTrackRequest(C.TRACK_TYPE_TEXT)
            if (!pending.subtitleApplied) { subtitleDisabled = true; subtitleExplicitlyChosen = true }
        }
    }
    private fun manualSubtitleChoice() {
        subtitleChoiceRevision++
        pendingRestore?.let {
            it.subtitleApplied = true; it.subtitleUserChoice = true; it.externalReady = true; subtitleExplicitlyChosen = true
        }
    }
    private fun restoreSubtitle(id: Int) {
        applyingSubtitleRestore = true
        try { subtitle(id) } finally { applyingSubtitleRestore = false }
    }
    private fun applyDecoderRestore() {
        val pending = pendingRestore ?: return
        val player = engine ?: return
        if (!session.accepts(pending.epoch) || player.playbackState != Player.STATE_READY) return
        fun matches(identity: DecoderTrackIdentity) = choices.filterValues {
            DecoderTrackIdentity.from(it.type, it.group.getFormat(it.index)) == identity
        }.keys.toList()
        if (!pending.audioApplied) {
            pending.audioApplied = true
            when {
                pending.value.audioOff -> selectTrack(-1, C.TRACK_TYPE_AUDIO)
                pending.value.audio != null -> {
                    val found = matches(pending.value.audio)
                    if (found.size == 1) selectTrack(found.single(), C.TRACK_TYPE_AUDIO) else {
                        selectTrack(-1, C.TRACK_TYPE_AUDIO)
                        pending.failures.add("原音轨缺失或无法唯一匹配，已关闭音轨，请重新选择")
                    }
                }
            }
        }
        val externalMatches = if (pending.value.subtitleMode == DecoderSubtitleMode.EXTERNAL)
            externalIdentities.filterValues { actual -> pending.value.externalSubtitle?.let { wanted ->
                actual.sourceKey == wanted.sourceKey && actual.trackKey == wanted.trackKey &&
                    (wanted.sourceVersion == null || actual.sourceVersion == wanted.sourceVersion)
            } == true }.keys.toList() else emptyList()
        val subtitleReady = pending.value.subtitleMode != DecoderSubtitleMode.EXTERNAL ||
            externalMatches.size == 1 || pending.externalReady
        if (!pending.subtitleApplied && subtitleReady) {
            pending.subtitleApplied = true
            when (pending.value.subtitleMode) {
                DecoderSubtitleMode.OFF -> restoreSubtitle(-1)
                DecoderSubtitleMode.AUTO -> {
                    subtitleDisabled = false
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
                }
                DecoderSubtitleMode.INTERNAL -> {
                    val found = pending.value.subtitle?.let(::matches).orEmpty()
                    if (found.size == 1) restoreSubtitle(found.single()) else {
                        restoreSubtitle(-1)
                        pending.failures.add("原字幕缺失或无法唯一匹配，已关闭字幕，请重新选择")
                    }
                }
                DecoderSubtitleMode.EXTERNAL -> {
                    if (externalMatches.size == 1) restoreSubtitle(externalMatches.single()) else {
                        restoreSubtitle(-1)
                        pending.failures.add("原外挂字幕未能恢复，已关闭字幕，请重新选择")
                    }
                }
            }
        }
        if (pending.audioApplied && pending.subtitleApplied && pending.externalReady) {
            pendingRestore = null
            refreshTracks()
            pending.failures.distinct().takeIf { it.isNotEmpty() }?.let {
                reportDecoderRestoreError(pending.epoch, it.joinToString("；"))
            }
        }
    }
    private fun refreshTracks() {
        val player = engine ?: return
        val audio = mutableListOf(NativeTrack(-1, "关闭")); val text = mutableListOf(NativeTrack(-1, "关闭"))
        choices.clear()
        val audioCandidates = mutableListOf<AudioSelectionCandidate>()
        val initialText = initialTrackPreferences?.takeIf {
            pendingRestore == null && !subtitleExplicitlyChosen && selectedExternal == null &&
                externalCompletion == null && automaticSubtitleId == null
        }
        var preferredText: NativeTrack? = null
        var textPriority = 0
        var selectedAudio = -1; var selectedText = -1; var actualText = -1; var selectedFormat: Format? = null
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO && group.type != C.TRACK_TYPE_TEXT) continue
            for (index in 0 until group.length) {
                val format = group.getTrackFormat(index)
                val id = ids.getOrPut(group.mediaTrackGroup to index) { nextId++ }
                choices[id] = Choice(group.mediaTrackGroup, index, group.type)
                val mime = format.codecs.takeIf { format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES } ?: format.sampleMimeType.orEmpty()
                val title = format.label?.takeIf { it.isNotBlank() }
                    ?: format.language?.takeUnless { it.isBlank() || it == "und" }
                    ?: "${if (group.type == C.TRACK_TYPE_AUDIO) "音轨" else "字幕"} ${index + 1}"
                val item = NativeTrack(id, title, mime, format.language.orEmpty())
                if (group.type == C.TRACK_TYPE_AUDIO) {
                    audio.add(item)
                    if (group.isTrackSelected(index)) selectedAudio = id
                    val declared = format.id?.let(audioRoles::get) ?: AudioTrackRole()
                    audioCandidates += AudioSelectionCandidate(id, item.language,
                        default = format.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0,
                        role = declared.copy(commentary = declared.commentary || format.roleFlags and C.ROLE_FLAG_COMMENTARY != 0),
                        supported = group.isTrackSupported(index), label = format.label.orEmpty())
                }
                else {
                    text.add(item)
                    if (initialText != null && group.isTrackSupported(index)) {
                        val priority = initialText.subtitlePriority(item.language, item.title,
                            format.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0)
                        if (priority > textPriority) {
                            textPriority = priority
                            preferredText = item
                        }
                    }
                    if (group.isTrackSelected(index)) {
                        actualText = id
                        if (!subtitleDisabled) { selectedText = id; selectedFormat = format }
                    }
                }
            }
        }
        if (pendingRestore == null) {
            val policy = audioSelection
            policy.initialChoice(audioCandidates, initialTrackPreferences)?.takeIf { it != selectedAudio }?.let { preferred ->
                val epoch = session.generation
                handler.post {
                    if (session.accepts(epoch) && engine === player && audioSelection === policy &&
                        !policy.userOrRestoreOwnsSelection && preferred in choices)
                        selectTrack(preferred, C.TRACK_TYPE_AUDIO)
                }
            }
        }
        // Opt-in preferences decide once per generation. Other clients retain their existing ranking.
        if (pendingRestore == null && !subtitleExplicitlyChosen && selectedExternal == null) {
            val preferred = if (initialTrackPreferences != null) preferredText else
                text.filter { it.id >= 0 }.maxByOrNull { subtitlePreference(it) }?.takeIf { subtitlePreference(it) > 0 }
            if (initialText != null && preferred == null && selectedText >= 0) automaticSubtitleId = selectedText
            if (preferred != null && automaticSubtitleId != preferred.id) {
                automaticSubtitleId = preferred.id
                val epoch = session.generation
                if (initialTrackPreferences == null || preferred.id != selectedText) handler.post {
                    if (session.accepts(epoch) && engine === player && pendingRestore == null && !subtitleExplicitlyChosen &&
                        (initialTrackPreferences == null || externalCompletion == null && selectedExternal == null) &&
                        preferred.id in choices) subtitle(preferred.id, automatic = true)
                }
            }
        }
        text.addAll(1.coerceAtMost(text.size), external.values.toList().asReversed())
        val chosen = selectedExternal ?: selectedText
        val previous = mutable.value
        mutable.value = previous.copy(audio = audio, subtitles = text, selectedAudio = selectedAudio, selectedSubtitle = chosen)
        if (C.TRACK_TYPE_AUDIO !in trackCommands && mutable.value.pendingAudio == selectedAudio) cancelTrackRequest(C.TRACK_TYPE_AUDIO)
        if (C.TRACK_TYPE_TEXT !in trackCommands && selectedExternal == null && mutable.value.pendingSubtitle == actualText) cancelTrackRequest(C.TRACK_TYPE_TEXT)
        if (previous.selectedAudio != selectedAudio) trace.record(PlaybackTraceAction.AUDIO_SELECTED, selectedAudio.toDouble())
        if (previous.selectedSubtitle != chosen) trace.record(PlaybackTraceAction.SUBTITLE_SELECTED, chosen.toDouble())
        textIsAss = selectedExternal?.let { external[it]?.codec == MimeTypes.TEXT_SSA } ?: (selectedFormat?.codecs == MimeTypes.TEXT_SSA)
        textIsCollected = selectedExternal != null || (layer?.collecting == true && selectedFormat?.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES)
        val sourceId = selectedExternal?.let { "external:$it" } ?: selectedFormat?.id
        layer?.select(if (textIsAss) sourceId else null, if (!textIsAss && textIsCollected) sourceId else null, player.currentPosition + subtitleSourceOffsetMs)
    }
    fun toggle() {
        val player = engine ?: return
        val ended = player.playbackState == Player.STATE_ENDED
        if (player.playWhenReady && !ended) pause() else {
            session.play()
            if (ended) seek(0)
            trace.record(PlaybackTraceAction.PLAY_REQUEST); player.play(); publish()
        }
    }
    fun pause() {
        session.pause(); temporaryRate = null
        engine?.let { trace.record(PlaybackTraceAction.PAUSE_REQUEST); it.pause(); it.setPlaybackSpeed(session.preferredRate); publish() }
    }
    fun seek(position: Long) {
        val player = engine ?: return
        if (!player.isCurrentMediaItemSeekable || player.duration <= 0) return
        val target = position.coerceIn(0, player.duration)
        layer?.let { it.nativeBufferedThrough(player.bufferedPosition.coerceAtLeast(0)); it.nativeSeek(target) }
        seekStartedAt = SystemClock.elapsedRealtime()
        seekTarget = target; trace.record(PlaybackTraceAction.SEEK_REQUEST, target.toDouble())
        mutable.value = mutable.value.copy(canSavePosition = false)
        loadControl?.resetProgress()
        player.seekTo(target); trace.record(PlaybackTraceAction.SEEK_ACCEPTED, target.toDouble()); publish()
    }
    fun rate(value: Float) {
        if (released || !session.selectRate(value)) return
        temporaryRate = null; applyRate(value)
    }
    private fun applyRate(value: Float) {
        trace.record(PlaybackTraceAction.RATE_REQUEST, value.toDouble()); engine?.setPlaybackSpeed(value)
        mutable.value = mutable.value.copy(rate = engine?.playbackParameters?.speed ?: value)
        trace.record(PlaybackTraceAction.RATE_REPORTED, mutable.value.rate.toDouble())
    }
    fun beginTemporaryRate(value: Float): Long? {
        if (!session.active || !mutable.value.playing || !value.isFinite() || value !in .1f..5f) return null
        temporaryRate = value; applyRate(value); return session.generation
    }
    fun restoreRate(epoch: Long) { if (session.accepts(epoch)) { temporaryRate = null; applyRate(session.preferredRate) } }
    private fun applyVolume(player: ExoPlayer, value: Int) {
        requestedVolume = value.coerceIn(0, maximumVolume)
        tvGain?.setGain(requestedVolume)
        player.volume = requestedVolume.coerceAtMost(100) / 100f
    }

    fun volume(value: Int) {
        engine?.let { applyVolume(it, value) }
        publish()
    }
    fun audio(id: Int) {
        audioSelection.manualChoice()
        pendingRestore?.let { it.audioApplied = true; it.audioUserChoice = true }
        selectTrack(id, C.TRACK_TYPE_AUDIO)
    }
    private fun subtitlePreference(track: NativeTrack): Int {
        val label = track.title.lowercase(java.util.Locale.ROOT)
        val language = track.language.lowercase(java.util.Locale.ROOT).replace('_', '-')
        val chinese = language == "zh" || language.startsWith("zh-") || language in setOf("zho", "chi", "cmn", "yue") ||
            listOf("中文", "简体", "繁体", "简中", "繁中", "中字", "中英", "英中", "chinese", "chs", "cht").any { it in label }
        if (!chinese) return 0
        val bilingual = listOf("中英", "英中", "双语", "雙語", "bilingual", "english").any { it in label } ||
            Regex("(?:^|[^a-z])(?:eng|en)(?:$|[^a-z])").containsMatchIn(label)
        return if (bilingual) 2 else 1
    }
    /** Exact supported native format, excluding imported sources and stale engine IDs. */
    fun nativeSubtitleIdentity(id: Int): DecoderTrackIdentity? {
        val choice = choices[id]?.takeIf { it.type == C.TRACK_TYPE_TEXT } ?: return null
        val group = engine?.currentTracks?.groups?.firstOrNull { it.mediaTrackGroup == choice.group } ?: return null
        if (!group.isTrackSupported(choice.index)) return null
        return DecoderTrackIdentity.from(choice.type, choice.group.getFormat(choice.index))
    }
    /** A matching native track can still lack the event active at a mid-cue start. */
    fun nativeSubtitleCovered(id: Int): Boolean {
        val choice = choices[id]?.takeIf { it.type == C.TRACK_TYPE_TEXT } ?: return false
        val format = choice.group.getFormat(choice.index)
        if (!nativeSubtitleNeedsHistory(format.sampleMimeType, format.codecs)) return true
        val player = engine ?: return false
        layer?.nativeBufferedThrough(player.bufferedPosition.coerceAtLeast(0))
        return layer?.nativeInputCovered(player.currentPosition) == true
    }

    /** Reselect a renderer-accepted single-track source without downloading or
     * parsing it again. The caller must bind sourceKey to an immutable resource
     * identity. Both identity maps are cleared when this media generation ends.
     * Multi-track sources still require an explicit track selection. */
    fun importedSubtitleIdentity(id: Int): DecoderExternalSelection? = externalIdentities[id]

    /** Release a complete regular import by its immutable source key. */
    fun discardImportedSubtitle(sourceKey: String) {
        val ids = externalIdentities.filterValues { it.sourceKey == sourceKey }.keys.toList()
        if (ids.isEmpty()) return
        if (selectedExternal in ids) {
            selectedExternal = null
            subtitleDisabled = true
        }
        ids.forEach { id -> external.remove(id); externalIdentities.remove(id) }
        externalVersions.remove(sourceKey)
        layer?.discardImportedSubtitles(ids.map { "external:$it" })
        refreshTracks()
    }

    fun selectImportedSubtitle(sourceKey: String, trackKey: String? = null, expectedVersion: String? = null): Boolean {
        if (released || engine == null) return false
        val id = externalIdentities.entries.singleOrNull {
            it.value.sourceKey == sourceKey && (trackKey == null || it.value.trackKey == trackKey) &&
                (expectedVersion == null || it.value.sourceVersion == expectedVersion) && it.key in external
        }?.key ?: return false
        subtitle(id)
        return selectedExternal == id
    }

    fun subtitle(id: Int, automatic: Boolean = false) {
        if (engine == null) return
        if (!applyingSubtitleRestore && streamingPgs?.let { it.id == id && it.ready } == true) return
        if (!applyingSubtitleRestore && streamingAss?.let { it.id == id && it.ready } == true) return
        if (id != -1 && id !in external && choices[id]?.type != C.TRACK_TYPE_TEXT) {
            mutable.value = mutable.value.copy(operationError = "轨道已变化，请重新选择")
            return
        }
        if (!automatic && !applyingSubtitleRestore) manualSubtitleChoice()
        if (!automatic) subtitleExplicitlyChosen = true
        // A later explicit selection supersedes any still-loading external file.
        // Invalidate queued native parse callbacks as well as the coroutine read.
        if (!applyingSubtitleRestore) {
            externalRequest++
            cancelExternalImport()
            mutable.value = mutable.value.copy(subtitleLoading = false, operationError = restoreNotice)
        } else mutable.value = mutable.value.copy(operationError = restoreNotice)
        // Track notifications and cue callbacks can trail the user's command.
        // An explicit off request wins immediately, even before renderer teardown.
        subtitleDisabled = id == -1
        if (id in external) {
            cancelTrackRequest(C.TRACK_TYPE_TEXT)
            selectedExternal = id
            engine?.let { it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build() }
            refreshTracks()
        } else {
            selectedExternal = null
            selectTrack(id, C.TRACK_TYPE_TEXT)
            // An external selection already disables TEXT. Selecting "off" can
            // therefore produce no tracks-changed event; publish the choice now.
            refreshTracks()
        }
    }
    private fun selectTrack(id: Int, type: Int) {
        val player = engine ?: return
        val choice = choices[id]
        if (id != -1 && (choice == null || choice.type != type)) { mutable.value = mutable.value.copy(operationError = "轨道已变化，请重新选择"); return }
        val audio = type == C.TRACK_TYPE_AUDIO
        cancelTrackRequest(type)
        val epoch = session.generation
        trace.record(if (audio) PlaybackTraceAction.AUDIO_REQUEST else PlaybackTraceAction.SUBTITLE_REQUEST, id.toDouble())
        mutable.value = if (audio) mutable.value.copy(pendingAudio = id, operationError = restoreNotice)
            else mutable.value.copy(pendingSubtitle = id, operationError = restoreNotice)
        val command = Runnable {
            trackCommands.remove(type)
            if (!session.accepts(epoch) || engine !== player) return@Runnable
            val next = player.trackSelectionParameters.buildUpon().clearOverridesOfType(type).setTrackTypeDisabled(type, id == -1)
            if (choice != null) next.addOverride(TrackSelectionOverride(choice.group, choice.index))
            player.trackSelectionParameters = next.build()
            trace.record(if (audio) PlaybackTraceAction.AUDIO_ACCEPTED else PlaybackTraceAction.SUBTITLE_ACCEPTED, 1.0)
            if ((if (audio) mutable.value.pendingAudio else mutable.value.pendingSubtitle) != id) return@Runnable
            val timeout = Runnable {
                if (session.accepts(epoch) && engine === player && (if (audio) mutable.value.pendingAudio else mutable.value.pendingSubtitle) == id) {
                    cancelTrackRequest(type)
                    mutable.value = mutable.value.copy(operationError = "${if (audio) "音轨" else "字幕"}切换未确认，请重新选择或重试")
                }
            }
            trackTimeouts[type] = timeout
            handler.postDelayed(timeout, 5000)
            refreshTracks()
        }
        trackCommands[type] = command
        handler.post(command)
        if (id == -1 && !audio) { viewport?.showCues(emptyList()); layer?.select(null, null, player.currentPosition + subtitleSourceOffsetMs) }
    }
    private fun cancelTrackRequest(type: Int) {
        trackCommands.remove(type)?.let(handler::removeCallbacks)
        trackTimeouts.remove(type)?.let(handler::removeCallbacks)
        mutable.value = if (type == C.TRACK_TYPE_AUDIO) mutable.value.copy(pendingAudio = null)
            else mutable.value.copy(pendingSubtitle = null)
    }
    fun subtitleDelay(valueMs: Long) {
        val value = valueMs.coerceIn(-600_000, 600_000)
        mutable.value = mutable.value.copy(subtitleDelayMs = value)
        layer?.let { it.delayMs = value; it.requestFrame((engine?.currentPosition ?: 0) + subtitleSourceOffsetMs) }
    }
    fun addSubtitle(url: String, name: String): Boolean {
        if (!canAddExternalSubtitle) return false
        manualSubtitleChoice()
        return startSubtitleImport(url, name, java.util.UUID.randomUUID().toString(), selectOnReady = true) != null
    }

    suspend fun importSubtitle(url: String, name: String, sourceKey: String, selectOnReady: Boolean,
        expectedVersion: String? = null, sizeHint: Long? = null): Boolean {
        if (selectOnReady && canAddExternalSubtitle) manualSubtitleChoice()
        val completion = startSubtitleImport(url, name, sourceKey, selectOnReady, expectedVersion, sizeHint) ?: return false
        try { return completion.await() }
        catch (cancelled: CancellationException) {
            if (externalCompletion === completion) {
                externalRequest++; cancelExternalImport()
                mutable.value = mutable.value.copy(subtitleLoading = false)
            }
            throw cancelled
        }
    }
    private fun subtitlePositionUs(localMs: Long) = (localMs + subtitleSourceOffsetMs - mutable.value.subtitleDelayMs).coerceAtLeast(0) * 1000
    private fun activateStreamingAss() {
        val value = streamingAss ?: return
        val player = engine ?: return
        if (value.ready || !value.attached || (!value.complete && subtitlePositionUs(player.currentPosition) / 1000 >= value.coveredUntilMs)) return
        value.ready = true
        external[value.id] = NativeTrack(value.id, value.name, MimeTypes.TEXT_SSA)
        restoreSubtitle(value.id)
        try { value.onUsable() }
        catch (cancelled: CancellationException) { externalRequest++; cancelExternalImport() }
        catch (_: Exception) { externalRequest++; cancelExternalImport(); mutable.value = mutable.value.copy(operationError = "字幕选择已变化，请重试") }
    }
    private fun discardStreamingAss(value: StreamingAss) {
        if (streamingAss === value) streamingAss = null
        layer?.discardAssStream("external:${value.id}")
        external.remove(value.id); externalIdentities.remove(value.id)
        if (selectedExternal == value.id) { selectedExternal = null; refreshTracks() }
    }

    /** Reads a pinned session asset once per decoder generation. Incomplete
     * ASS may display provisionally, while loading remains visible; only a
     * verified completed asset receives a reusable external identity. */
    suspend fun importAssStream(asset: SourceSubtitleAssets.Lease, name: String, sourceKey: String,
        onUsable: () -> Unit): Boolean {
        if (!canAddExternalSubtitle) return false
        manualSubtitleChoice(); subtitleExplicitlyChosen = true
        val currentLayer = layer ?: return false
        val previousSelection = streamingAss?.previous ?: streamingPgs?.previous ?: mutable.value.selectedSubtitle
        val epoch = session.generation; val request = ++externalRequest
        cancelExternalImport()
        val completion = CompletableDeferred<Boolean>(); externalCompletion = completion
        val cancellation = AtomicBoolean(false); externalSupCancellation = cancellation
        val value = StreamingAss(nextId++, name, previousSelection, onUsable); streamingAss = value
        mutable.value = mutable.value.copy(subtitleLoading = true, operationError = restoreNotice)
        fun current() = session.accepts(epoch) && externalRequest == request && streamingAss === value && !cancellation.get()
        val work = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                withContext(Dispatchers.IO) {
                    val parser = IncrementalAss(minOf(EXTERNAL_TEXT_BYTES_LIMIT, resources.assEventBytes))
                    var offset = 0L
                    java.io.RandomAccessFile(asset.file, "r").use { input ->
                        suspend fun attach(update: AssStreamUpdate) = withContext(Dispatchers.Main.immediate) {
                            if (!current()) throw CancellationException("Subtitle selection changed")
                            val accepted = CompletableDeferred<Boolean>()
                            currentLayer.appendAssStream("external:${value.id}", update, cancellation::get) { accepted.complete(it) }
                            check(accepted.await()) { "ASS 字幕超出设备资源预算或无法载入" }
                            if (!current()) throw CancellationException("Subtitle selection changed")
                            val wasReady = value.ready
                            value.coveredUntilMs = update.coveredUntilMs; value.complete = update.complete; value.attached = true
                            activateStreamingAss()
                            if (value.ready != wasReady || update.complete) publish()
                        }
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val progress = asset.progress.value
                            progress.failure?.let { throw it }
                            check(progress.bytes >= offset) { "字幕资源读取位置已变化" }
                            if (progress.bytes > offset) {
                                val bytes = ByteArray(minOf(32_768L, progress.bytes - offset).toInt())
                                input.seek(offset); input.readFully(bytes); offset += bytes.size; digest.update(bytes)
                                attach(parser.append(bytes)); continue
                            }
                            if (progress.complete) { attach(parser.finish()); break }
                            asset.progress.first { it.failure != null || it.complete || it.bytes > offset }
                        }
                    }
                }
                if (!current()) return@launch
                check(value.ready) { "字幕未能就绪" }
                val version = digest.digest().joinToString("") { "%02x".format(it) }
                externalIdentities[value.id] = DecoderExternalSelection(sourceKey, "single", version)
                externalVersions[sourceKey] = version
                streamingAss = null; externalSupCancellation = null
                externalCompletion = null; externalJob = null
                mutable.value = mutable.value.copy(subtitleLoading = false)
                completion.complete(true)
            } catch (failure: Exception) {
                // A timeout from the independent source producer is a
                // recoverable load failure; only our own cancellation means
                // this selection has been superseded.
                currentCoroutineContext().ensureActive()
                if (current()) {
                    discardStreamingAss(value)
                    if (value.previous == -1 || value.previous in external || choices[value.previous]?.type == C.TRACK_TYPE_TEXT)
                        restoreSubtitle(value.previous)
                    externalCompletion = null; externalJob = null; externalSupCancellation = null
                    mutable.value = mutable.value.copy(subtitleLoading = false, operationError = if (failure is TimeoutCancellationException) "字幕加载超时，可重试" else failure.message ?: "源字幕未能完整加载，可重试")
                    completion.complete(false)
                }
            } finally {
                if (streamingAss === value) {
                    discardStreamingAss(value)
                    mutable.value = mutable.value.copy(subtitleLoading = false)
                    if (externalCompletion === completion) externalCompletion = null
                    externalJob = null; externalSupCancellation = null
                    completion.complete(false)
                }
            }
        }
        externalJob = work; work.start()
        try { return completion.await() }
        catch (cancelled: CancellationException) {
            if (externalCompletion === completion) { externalRequest++; cancelExternalImport(); mutable.value = mutable.value.copy(subtitleLoading = false) }
            throw cancelled
        } finally { withContext(NonCancellable) { work.join() } }
    }
    private fun activateStreamingPgs() {
        val value = streamingPgs ?: return
        val player = engine ?: return
        if (value.ready || !value.attached || subtitlePositionUs(player.currentPosition) >= value.coveredUntilUs) return
        value.ready = true
        external[value.id] = NativeTrack(value.id, value.name, MimeTypes.APPLICATION_PGS)
        restoreSubtitle(value.id)
        try { value.onUsable() }
        catch (cancelled: CancellationException) { externalRequest++; cancelExternalImport() }
        catch (_: Exception) { externalRequest++; cancelExternalImport(); mutable.value = mutable.value.copy(operationError = "字幕选择已变化，请重试") }
    }
    private fun discardStreamingPgs(value: StreamingPgs) {
        if (streamingPgs === value) streamingPgs = null
        layer?.discardPgsTimeline("external:${value.id}")
        external.remove(value.id); externalIdentities.remove(value.id)
        if (selectedExternal == value.id) { selectedExternal = null; refreshTracks() }
    }
    /** The import remains cancellable until the complete frame is verified.
     * Usable prefixes may render earlier but never enter the trusted identity
     * map or external-source persistence callback before final verification. */
    suspend fun importPgsStream(url: String, name: String, sourceKey: String, identity: String,
        onUsable: () -> Unit): Boolean = importPgsStreamInternal(url, name, sourceKey, identity, onUsable)

    suspend fun importRawPgsStream(url: String, name: String, sourceKey: String, identity: String, expectedBytes: Long? = null,
        onComplete: suspend (java.io.File) -> Unit): Boolean =
        importPgsStreamInternal(url, name, sourceKey, identity, {}, raw = true, expectedBytes = expectedBytes, onComplete = onComplete)

    private suspend fun importPgsStreamInternal(url: String, name: String, sourceKey: String, identity: String,
        onUsable: () -> Unit, raw: Boolean = false, expectedBytes: Long? = null, onComplete: suspend (java.io.File) -> Unit = {}): Boolean {
        if (!canAddExternalSubtitle) return false
        manualSubtitleChoice()
        subtitleExplicitlyChosen = true
        val currentLayer = layer ?: return false
        val previousSelection = streamingPgs?.previous ?: streamingAss?.previous ?: mutable.value.selectedSubtitle
        val epoch = session.generation
        val request = ++externalRequest
        cancelExternalImport()
        val completion = CompletableDeferred<Boolean>()
        externalCompletion = completion
        val cancellation = AtomicBoolean(false)
        externalSupCancellation = cancellation
        val value = StreamingPgs(nextId++, name, previousSelection, onUsable)
        streamingPgs = value
        mutable.value = mutable.value.copy(subtitleLoading = true, operationError = restoreNotice)
        fun current() = session.accepts(epoch) && externalRequest == request && streamingPgs === value && !cancellation.get()
        externalJob = scope.launch {
            try {
                val receipt = ProgressivePgsSource(context.cacheDir, resources.subtitleCacheBytes) {
                    subtitlePositionUs(mutable.value.positionMs)
                }.load(url, identity, raw = raw,
                    onBytes = { subtitleProgressMutable.value = SubtitleReadProgress(it, total = expectedBytes, phase = "读取并解析字幕") },
                    onComplete = onComplete) { timeline ->
                    withContext(Dispatchers.Main.immediate) {
                        if (!current()) { timeline.close(); throw CancellationException("Subtitle selection changed") }
                        val accepted = CompletableDeferred<Boolean>()
                        currentLayer.externalPgsTimeline("external:${value.id}", timeline, cancellation::get,
                            { accepted.complete(false) }) { accepted.complete(true) }
                        check(accepted.await()) { "字幕索引超过资源预算或无法载入" }
                        if (!current()) throw CancellationException("Subtitle selection changed")
                        value.coveredUntilUs = timeline.coveredUntilUs; value.attached = true
                        activateStreamingPgs()
                        currentLayer.requestFrame((engine?.currentPosition ?: 0) + subtitleSourceOffsetMs)
                        publish()
                    }
                }
                if (!current()) return@launch
                check(value.ready) { "字幕未能就绪" }
                externalIdentities[value.id] = DecoderExternalSelection(sourceKey, "single", receipt.sha256)
                externalVersions[sourceKey] = receipt.sha256
                streamingPgs = null; externalSupCancellation = null
                externalCompletion = null; externalJob = null
                mutable.value = mutable.value.copy(subtitleLoading = false)
                externalSubtitleReady?.invoke(sourceKey, url, name)
                completion.complete(true)
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                if (current()) {
                    discardStreamingPgs(value)
                    if (value.previous == -1 || value.previous in external || choices[value.previous]?.type == C.TRACK_TYPE_TEXT)
                        restoreSubtitle(value.previous)
                    externalCompletion = null; externalJob = null; externalSupCancellation = null
                    mutable.value = mutable.value.copy(subtitleLoading = false, operationError = if (failure is TimeoutCancellationException) "字幕加载超时，可重试" else failure.message ?: "源字幕未能完整加载，可重试")
                    completion.complete(false)
                }
            } finally {
                if (streamingPgs === value) {
                    discardStreamingPgs(value)
                    mutable.value = mutable.value.copy(subtitleLoading = false)
                    if (externalCompletion === completion) externalCompletion = null
                    externalJob = null; externalSupCancellation = null
                    completion.complete(false)
                }
            }
        }
        try { return completion.await() }
        catch (cancelled: CancellationException) {
            if (externalCompletion === completion) { externalRequest++; cancelExternalImport(); mutable.value = mutable.value.copy(subtitleLoading = false) }
            throw cancelled
        }
    }
    private fun startSubtitleImport(url: String, name: String, sourceKey: String,
        selectOnReady: Boolean, expectedVersion: String? = null, sizeHint: Long? = null): CompletableDeferred<Boolean>? {
        if (!canAddExternalSubtitle) return null
        val currentLayer = layer ?: return null
        val epoch = session.generation; val request = ++externalRequest; val id = nextId++
        cancelExternalImport()
        val completion = CompletableDeferred<Boolean>().also { externalCompletion = it }
        val idsAwaitingAcceptance = mutableListOf("external:$id")
        discardPendingExternal = { currentLayer.discardImportedSubtitles(idsAwaitingAcceptance.toList()) }
        var sourceVersion = ""
        fun verifyVersion(digest: ByteArray) {
            sourceVersion = digest.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
            check(expectedVersion == null || expectedVersion == sourceVersion) { "External subtitle source changed" }
        }
        fun accepted(imported: Map<Int, String>) {
            // A newly accepted, explicitly selected import supersedes older
            // tracks from the same source. Keep the old tracks until this
            // point so a failed or canceled read cannot erase the prior choice.
            if (selectOnReady) {
                val superseded = externalIdentities.filter { (trackId, identity) ->
                    identity.sourceKey == sourceKey && trackId !in imported
                }.keys.toList()
                superseded.forEach { trackId -> external.remove(trackId); externalIdentities.remove(trackId) }
                if (superseded.isNotEmpty()) currentLayer.discardImportedSubtitles(superseded.map { "external:$it" })
            }
            imported.forEach { (trackId, key) -> externalIdentities[trackId] = DecoderExternalSelection(sourceKey, key, sourceVersion) }
            externalVersions[sourceKey] = sourceVersion
            discardPendingExternal = null
            externalSubtitleReady?.invoke(sourceKey, url, name)
            externalCompletion = null
            externalJob = null
            mutable.value = mutable.value.copy(subtitleLoading = false)
            if (selectOnReady) subtitle(id) else {
                refreshTracks()
                applyDecoderRestore()
            }
            completion.complete(true)
        }
        fun externalFailure() {
            if (!session.accepts(epoch) || externalRequest != request) return
            discardPendingExternal?.invoke(); discardPendingExternal = null
            externalSupCancellation?.set(true); externalSupCancellation = null
            externalJob = null
            if (externalCompletion === completion) externalCompletion = null
            mutable.value = mutable.value.copy(subtitleLoading = false, operationError = "字幕渲染失败，请重试或选择其他字幕")
            completion.complete(false)
        }
        val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val supCancellation = if (extension == "sup") AtomicBoolean(false) else null
        externalSupCancellation = supCancellation
        mutable.value = mutable.value.copy(subtitleLoading = true, operationError = restoreNotice)
        externalJob = scope.launch {
            try {
                if (supCancellation != null) {
                    var ownedFile: File? = null
                    var ownedTimeline: ExternalPgs.Timeline? = null
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    try {
                        withContext(Dispatchers.IO) {
                            val ioContext = currentCoroutineContext()
                            val source = DefaultDataSource.Factory(context).createDataSource()
                            try {
                                val size = source.open(DataSpec(Uri.parse(url)))
                                if (size > EXTERNAL_SUP_BYTES_LIMIT) throw ExternalSubtitleLimitException(EXTERNAL_SUP_BYTES_LIMIT)
                                // Local streaming leases may omit Content-Length. Directory metadata
                                // is a display hint only, never a byte limit or a version check.
                                val total = size.takeIf { it >= 0 } ?: sizeHint?.takeIf { it in 1L..EXTERNAL_SUP_BYTES_LIMIT }
                                subtitleProgressMutable.value = SubtitleReadProgress(total = total)
                                var received = 0L
                                var reported = 0L
                                val reserve = 16L * 1024 * 1024
                                if (size >= 0 && context.cacheDir.usableSpace < size + reserve)
                                    throw ExternalSubtitleStorageException()
                                val file = File.createTempFile("external-sup-", ".sup", context.cacheDir)
                                ownedFile = file
                                file.outputStream().use { output ->
                                    copyExternalSubtitle({ bytes, offset, length ->
                                        source.read(bytes, offset, length).also { count -> if (count > 0) {
                                            digest.update(bytes, offset, count); received += count
                                            if (received - reported >= 256 * 1024) {
                                                reported = received
                                                subtitleProgressMutable.value = SubtitleReadProgress(received, total?.takeIf { received <= it })
                                            }
                                        } }
                                    }, output, EXTERNAL_SUP_BYTES_LIMIT) { ioContext.ensureActive() }
                                }
                                ioContext.ensureActive()
                                // Assign inside IO before the cancellable dispatcher
                                // handoff, so a late result still has a cleanup owner.
                                subtitleProgressMutable.value = SubtitleReadProgress(received, received, "正在建立 SUP 字幕索引")
                                ownedTimeline = ExternalPgs.index(file, deleteOnClose = true, metadataLimit = resources.subtitleCacheBytes)
                            } finally { source.close() }
                        }
                        ensureActive()
                        if (!session.accepts(epoch) || externalRequest != request || supCancellation.get()) return@launch
                        verifyVersion(digest.digest())
                        currentLayer.externalPgsTimeline("external:$id", checkNotNull(ownedTimeline), supCancellation::get,
                            ::externalFailure) {
                            if (!session.accepts(epoch) || externalRequest != request || supCancellation.get())
                                return@externalPgsTimeline
                            // This accepted track owns its file until media close.
                            // Off can hide/reselect it without another network read.
                            externalSupCancellation = null
                            external[id] = NativeTrack(id, name, MimeTypes.APPLICATION_PGS)
                            accepted(mapOf(id to "single"))
                        }
                        // The layer consumes ownership even when already closed.
                        ownedTimeline = null; ownedFile = null
                    } finally {
                        withContext(NonCancellable + Dispatchers.IO) {
                            try { ownedTimeline?.close() } finally { ownedFile?.delete() }
                        }
                    }
                    return@launch
                }
                val (bytes, version) = withContext(Dispatchers.IO) {
                    val source = DefaultDataSource.Factory(context).createDataSource()
                    try {
                        val size = source.open(DataSpec(Uri.parse(url)))
                        if (size > EXTERNAL_TEXT_BYTES_LIMIT) throw ExternalSubtitleLimitException(EXTERNAL_TEXT_BYTES_LIMIT)
                        val total = size.takeIf { it >= 0 } ?: sizeHint?.takeIf { it in 1L..EXTERNAL_TEXT_BYTES_LIMIT }
                        subtitleProgressMutable.value = SubtitleReadProgress(total = total)
                        var received = 0L
                        var reported = 0L
                        val output = ByteArrayOutputStream()
                        val ioContext = currentCoroutineContext()
                        copyExternalSubtitle({ bytes, offset, length ->
                            source.read(bytes, offset, length).also { count ->
                                if (count > 0) {
                                    received += count
                                    if (received - reported >= 64 * 1024 || (total != null && received >= total)) {
                                        reported = received
                                        subtitleProgressMutable.value = SubtitleReadProgress(received, total?.takeIf { received <= it })
                                    }
                                }
                            }
                        }, output, EXTERNAL_TEXT_BYTES_LIMIT) { ioContext.ensureActive() }
                        subtitleProgressMutable.value = SubtitleReadProgress(received, received, "正在解析字幕")
                        output.toByteArray().let { it to java.security.MessageDigest.getInstance("SHA-256").digest(it) }
                    } finally { source.close() }
                }
                ensureActive()
                if (!session.accepts(epoch) || externalRequest != request) return@launch
                verifyVersion(version)
                if (extension in setOf("smi", "sami")) {
                    val tracks = withContext(Dispatchers.IO) { SamiSubtitles.parse(bytes).map { track ->
                        track to track.captions.map { caption ->
                            val safeHtml = Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE).replace(caption.html, "")
                            val text = android.text.Html.fromHtml(safeHtml, android.text.Html.FROM_HTML_MODE_LEGACY).trim { it.isWhitespace() || it == '\u00a0' }
                            androidx.media3.extractor.text.CuesWithTiming(if (text.isEmpty()) emptyList() else listOf(androidx.media3.common.text.Cue.Builder().setText(text).build()),
                                caption.startMs * 1000, caption.durationMs?.times(1000) ?: C.TIME_UNSET)
                        }
                    } }
                    ensureActive()
                    if (!session.accepts(epoch) || externalRequest != request) return@launch
                    val ids = tracks.mapIndexed { index, _ -> if (index == 0) id else nextId++ }
                    idsAwaitingAcceptance += ids.drop(1).map { "external:$it" }
                    currentLayer.externalTexts(tracks.mapIndexed { index, (_, values) -> "external:${ids[index]}" to values }.toMap(), onFailure = ::externalFailure) {
                        if (!session.accepts(epoch) || externalRequest != request) return@externalTexts
                        tracks.forEachIndexed { index, (track, _) ->
                            external[ids[index]] = NativeTrack(ids[index], if (tracks.size == 1) name else "$name · ${track.title}", "application/x-sami", track.language)
                        }
                        accepted(tracks.mapIndexed { index, (track, _) -> ids[index] to track.key }.toMap())
                    }
                    return@launch
                }
                val mime = when (extension) {
                    "ass", "ssa" -> MimeTypes.TEXT_SSA
                    "srt" -> MimeTypes.APPLICATION_SUBRIP
                    "vtt" -> MimeTypes.TEXT_VTT
                    "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML
                    else -> error("Unsupported external subtitle")
                }
                fun ready() {
                    if (!session.accepts(epoch) || externalRequest != request) return
                    external[id] = NativeTrack(id, name, mime)
                    accepted(mapOf(id to "single"))
                }
                if (mime == MimeTypes.TEXT_SSA) currentLayer.externalAss("external:$id", bytes, ::externalFailure, ::ready)
                else {
                    val values = withContext(Dispatchers.IO) {
                        buildList {
                            val parser = DefaultSubtitleParserFactory().create(Format.Builder().setSampleMimeType(mime).build())
                            parser.parse(bytes, SubtitleParser.OutputOptions.allCues()) { add(it) }
                        }
                    }
                    ensureActive()
                    if (session.accepts(epoch) && externalRequest == request) currentLayer.externalText("external:$id", values, ::externalFailure, ::ready)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (session.accepts(epoch) && externalRequest == request) {
                    discardPendingExternal?.invoke(); discardPendingExternal = null
                    externalSupCancellation?.set(true); externalSupCancellation = null
                    val message = when (error) {
                        is ExternalSubtitleLimitException, is ExternalSubtitleStorageException -> error.message
                        is java.net.SocketTimeoutException -> "字幕来源读取超时，请检查网络后重试"
                        is java.io.FileNotFoundException -> "字幕文件无法读取或已经移动，请重新选择"
                        is IllegalArgumentException -> "字幕索引或格式解析失败，可能超出设备字幕资源预算"
                        else -> "字幕读取失败或格式暂不支持，请重试或选择其他字幕"
                    }
                    mutable.value = mutable.value.copy(subtitleLoading = false, operationError = message)
                    if (externalCompletion === completion) externalCompletion = null
                    completion.complete(false)
                }
            }
        }
        return completion
    }
    fun clearOperationError(expected: String) {
        if (mutable.value.operationError == expected) {
            if (restoreNotice == expected) restoreNotice = null
            mutable.value = mutable.value.copy(operationError = null)
        }
    }
    private fun cancelExternalImport() {
        subtitleProgressMutable.value = SubtitleReadProgress()
        streamingPgs?.let(::discardStreamingPgs)
        streamingAss?.let(::discardStreamingAss)
        val completion = externalCompletion; externalCompletion = null
        val cancellation = externalSupCancellation; externalSupCancellation = null
        val job = externalJob; externalJob = null
        discardPendingExternal?.invoke(); discardPendingExternal = null
        cancellation?.let { pending ->
            pending.set(true)
            // A not-yet-attached View must not delay reclaiming a canceled import.
            layer?.cancelPendingExternalPgs()
        }
        job?.cancel()
        completion?.complete(false)
    }
    private fun disposeMedia() {
        cancelPictureUpdates()
        pendingRestore = null
        cancelTrackRequest(C.TRACK_TYPE_AUDIO); cancelTrackRequest(C.TRACK_TYPE_TEXT)
        handler.removeCallbacks(ticker)
        externalRequest++; cancelExternalImport()
        val previous = engine; engine = null
        tvGain = null
        previous?.release()
        loadControl = null
        viewport?.subtitles(null); layer?.close(); layer = null
    }
    fun stop() {
        session.stop(); trace.record(PlaybackTraceAction.STOP_REQUEST)
        disposeMedia(); choices.clear(); ids.clear(); external.clear(); externalIdentities.clear(); externalVersions.clear(); selectedExternal = null
        requestedSdrMutable.value = false
        sdrToneMappingMutable.value = SdrToneMappingState()
        pictureRecoveryEpoch = null
        pictureSourceRestriction = null
        pictureMutable.value = VideoPictureState()
        mutable.value = PlayerState(rate = session.preferredRate, mediaGeneration = session.generation)
        trace.record(PlaybackTraceAction.STOP_RETURNED)
    }
    fun release() {
        if (released) return
        stop(); released = true; viewport = null; picturePipelineFailure = null; sdrToneMappingFallback = null; scope.cancel(); trace.record(PlaybackTraceAction.RELEASE)
    }
}

/** True for Dolby Vision streams that carry a backward-compatible HEVC/HDR10 base layer (Profiles 8/7/4). */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun isHevcCompatibleDolbyVision(format: Format?): Boolean =
    format != null && isHevcCompatibleDolbyVision(format.sampleMimeType, format.codecs)

internal fun isHevcCompatibleDolbyVision(mimeType: String?, codecs: String?): Boolean {
    if (mimeType != MimeTypes.VIDEO_DOLBY_VISION) return false
    val normalized = codecs?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (normalized.isEmpty()) return true
    if (normalized.startsWith("dvhe.05") || normalized.startsWith("dvh1.05")) return false
    return normalized.startsWith("dvhe.08") || normalized.startsWith("dvh1.08") ||
        normalized.startsWith("dvhe.07") || normalized.startsWith("dvh1.07") ||
        normalized.startsWith("dvhe.04") || normalized.startsWith("dvh1.04") ||
        normalized.startsWith("dvhe.09") || normalized.startsWith("dvh1.09")
}
