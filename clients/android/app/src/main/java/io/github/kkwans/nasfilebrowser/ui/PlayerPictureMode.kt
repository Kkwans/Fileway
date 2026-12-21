package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.app.pictureSwitchBlocked
import io.github.kkwans.nasfilebrowser.app.sdrSourceUnavailable
import io.github.kkwans.nasfilebrowser.data.VideoPicturePhase
import io.github.kkwans.nasfilebrowser.data.VideoPictureState
import io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput
import io.github.kkwans.nasfilebrowser.player.PlayerState
import io.github.kkwans.nasfilebrowser.player.SdrToneMappingPhase
import io.github.kkwans.nasfilebrowser.player.SdrToneMappingState

internal enum class PictureModeStatus(val label: String, val pending: Boolean = false) {
    AUTO("自动原画"),
    PREPARING("正在准备画面", true),
    CHECKING("正在检查片源", true),
    SWITCHING("正在切换到 SDR", true),
    RESTORING("正在恢复自动原画", true),
    CONFIRMED("已确认 SDR 输出"),
    INFERRED("已请求 SDR · 图形管线推定"),
    UNCONFIRMED("已请求 SDR · 输出未确认"),
    FAILED("画面切换失败"),
    RESTORED("自动原画 · 已恢复"),
}

internal data class PlayerPictureMode(
    val status: PictureModeStatus,
    val requested: Boolean,
    val message: String?,
    val blocked: String?,
    val sdrUnavailable: String?,
    val warning: Boolean,
) {
    val autoSelected get() = status == PictureModeStatus.AUTO || status == PictureModeStatus.RESTORED
    val sdrSelected get() = status == PictureModeStatus.CONFIRMED || status == PictureModeStatus.INFERRED
    val canRestore get() = requested && blocked == null
    val canRequest get() = !requested && blocked == null && sdrUnavailable == null
}

internal fun pictureOutputLabel(output: ActiveVideoOutput, glToneMapped: Boolean): String =
    if (output == ActiveVideoOutput.SDR && glToneMapped) "SDR（图形管线推定）" else output.label

/** The filter's ORIGINAL phase does not confirm either the requested mode or the current output. */
internal fun playerPictureMode(
    state: PlayerState,
    output: ActiveVideoOutput,
    picture: VideoPictureState,
    requested: Boolean,
    mapping: SdrToneMappingState,
    sdk: Int,
    busy: Boolean,
    temporaryPreview: Boolean,
): PlayerPictureMode {
    val current = picture.mediaGeneration == state.mediaGeneration
    val error = picture.error.takeIf { current }
    val failed = mapping.phase == SdrToneMappingPhase.FAILED
    // A failed fallback preflight can leave the previous SWITCHING flag behind.
    val status = when {
        !current -> PictureModeStatus.PREPARING
        state.error != null && (requested || picture.phase == VideoPicturePhase.RESTORING) -> PictureModeStatus.FAILED
        picture.phase == VideoPicturePhase.FAILED -> PictureModeStatus.FAILED
        picture.phase == VideoPicturePhase.RESTORING -> when {
            error != null -> PictureModeStatus.RESTORING
            requested && mapping.phase == SdrToneMappingPhase.SWITCHING -> PictureModeStatus.SWITCHING
            state.firstFrameRendered || state.canSavePosition -> PictureModeStatus.CHECKING
            else -> PictureModeStatus.RESTORING
        }
        failed && !requested && state.firstFrameRendered -> PictureModeStatus.RESTORED
        failed -> PictureModeStatus.FAILED
        mapping.phase == SdrToneMappingPhase.SWITCHING && error == null -> PictureModeStatus.SWITCHING
        !requested -> PictureModeStatus.AUTO
        mapping.phase != SdrToneMappingPhase.ACTIVE || output != ActiveVideoOutput.SDR -> PictureModeStatus.UNCONFIRMED
        state.videoOutput?.glToneMapped == true -> PictureModeStatus.INFERRED
        else -> PictureModeStatus.CONFIRMED
    }
    val message = when {
        !current -> null
        status == PictureModeStatus.FAILED && state.error != null -> state.error
        error != null -> error
        status.pending -> null
        status == PictureModeStatus.UNCONFIRMED -> mapping.reason.takeIf { mapping.phase == SdrToneMappingPhase.UNCONFIRMED }
        else -> mapping.reason
    }
    // Even after the first frame an automatic GL fallback can still take ownership of the reopen.
    val blocked = if (status.pending) status.label
        else pictureSwitchBlocked(state, picture, mapping.phase, sdk, busy, temporaryPreview)
    val unavailable = if (requested) null else sdrSourceUnavailable(state.sourceDynamicRange)
    return PlayerPictureMode(status, requested, message, blocked, unavailable,
        error != null || status == PictureModeStatus.FAILED || status == PictureModeStatus.UNCONFIRMED ||
            status == PictureModeStatus.RESTORED)
}
