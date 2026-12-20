package io.github.kkwans.nasfilebrowser.app

import io.github.kkwans.nasfilebrowser.data.VideoPicturePhase
import io.github.kkwans.nasfilebrowser.data.VideoPictureState
import io.github.kkwans.nasfilebrowser.player.DecoderRestore
import io.github.kkwans.nasfilebrowser.player.PlayerState
import io.github.kkwans.nasfilebrowser.player.SdrToneMappingPhase
import java.util.UUID

/** A renderer request, never evidence that a particular output was produced. */
internal enum class PictureRoute {
    ORIGINAL, DECODER_SDR, GL_SDR;

    val requestSdr get() = this != ORIGINAL
    val useGl get() = this == GL_SDR
}

internal data class PictureGeneration(val request: Long, val epoch: Long) {
    fun owns(currentRequest: Long, currentEpoch: Long) = request == currentRequest && epoch == currentEpoch
}

/** A normal open seeds a zero before READY. Only the engine or a verified reopen can confirm that zero. */
internal class PicturePositionHistory {
    private var confirmed: PictureGeneration? = null

    fun observe(request: Long, state: PlayerState) {
        if (state.canSavePosition && confirmed?.owns(request, state.mediaGeneration) != true)
            confirmed = PictureGeneration(request, state.mediaGeneration)
    }

    fun canRestore(request: Long, state: PlayerState, inherited: PictureGeneration?): Boolean =
        state.canSavePosition || confirmed?.owns(request, state.mediaGeneration) == true ||
            inherited?.owns(request, state.mediaGeneration) == true
}

/** The new session owns play intent even when setup failed before assigning volume, media and tracks. */
internal fun DecoderRestore.withCurrentPlayIntent(wantsPlay: Boolean): DecoderRestore =
    if (this.wantsPlay == wantsPlay) this else copy(wantsPlay = wantsPlay)

/** A stop or explicit pause can land while a new lease is being admitted, before there is an engine. */
internal fun autoplayOnAdmission(request: Long, pausedRequest: Long?, foreground: Boolean, wantsPlay: Boolean) =
    foreground && request != pausedRequest && wantsPlay

internal enum class PictureReopenReason {
    USER, GL_FALLBACK, RECOVERY, SETUP_RECOVERY;

    val recovering get() = this == RECOVERY || this == SETUP_RECOVERY

    /** A failed renderer can't offer a mode switch until the player has been opened again. */
    fun requiresPlaybackRetry(canSavePosition: Boolean) = recovering || this == GL_FALLBACK && !canSavePosition
}

internal fun retainedPictureRoute(
    requested: Boolean,
    phase: SdrToneMappingPhase,
    previous: PictureRoute?,
): PictureRoute = when {
    !requested || phase == SdrToneMappingPhase.FAILED -> PictureRoute.ORIGINAL
    previous == PictureRoute.GL_SDR -> PictureRoute.GL_SDR
    else -> PictureRoute.DECODER_SDR
}

/** A new lease can carry preferences only for the same strongly identified resource. */
internal data class CatalogPictureVersion(
    val sourceFileId: String, val fileRevision: Long, val identityEpoch: Long, val size: Long,
) {
    fun matches(other: CatalogPictureVersion, weakIdentity: Boolean): Boolean =
        !weakIdentity && sourceFileId.isNotBlank() && fileRevision > 0 && identityEpoch > 0 &&
            size > 0 && this == other

    /** The random suffix is local to one admitted lease. Never use a lease ID, token or URL as a cache identity. */
    fun cacheIdentity(mappingRevision: Long, verified: Boolean): String {
        val version = "catalog-v2/$sourceFileId/$fileRevision/$identityEpoch/$size/$mappingRevision"
        return if (verified) version else "$version/open/${UUID.randomUUID()}"
    }
}

internal fun isHdrSource(source: String) = source.startsWith("HDR") || source == "杜比视界"

internal fun sdrSourceUnavailable(source: String): String? = when {
    isHdrSource(source) -> null
    source == "SDR" -> "片源已是 SDR，无需转换"
    else -> "片源动态范围未确认"
}

/** Recheck the same conditions at dispatch, including actions issued from an older UI frame. */
internal fun pictureSwitchBlocked(
    state: PlayerState, picture: VideoPictureState, mapping: SdrToneMappingPhase,
    sdk: Int, busy: Boolean, temporaryPreview: Boolean,
): String? = when {
    picture.mediaGeneration != state.mediaGeneration -> "正在准备画面"
    state.error != null -> state.error
    picture.phase == VideoPicturePhase.FAILED -> picture.error ?: "请重新打开视频"
    sdk < 31 -> "切换 SDR 需要 Android 12 或更高版本"
    temporaryPreview -> "临时预览无法重新打开片源，暂不支持切换"
    state.ended -> "播放已结束，请先回到片中再切换"
    busy -> "播放器正忙，请稍后再切换"
    state.seeking -> "正在跳转，请等待播放位置确认"
    !state.canSavePosition -> "播放位置尚未确认，请稍后再切换"
    picture.phase == VideoPicturePhase.ACTIVE -> "请先关闭画面增强再切换"
    picture.phase == VideoPicturePhase.RESTORING -> "正在重建视频画面"
    picture.phase != VideoPicturePhase.ORIGINAL -> "正在启用画面增强"
    mapping == SdrToneMappingPhase.SWITCHING && picture.error == null -> "正在切换到 SDR"
    else -> null
}
