package io.github.kkwans.nasfilebrowser.ui

import androidx.media3.common.C
import io.github.kkwans.nasfilebrowser.data.VideoPicturePhase
import io.github.kkwans.nasfilebrowser.data.VideoPictureState
import io.github.kkwans.nasfilebrowser.player.ActiveVideoOutput
import io.github.kkwans.nasfilebrowser.player.PlayerState
import io.github.kkwans.nasfilebrowser.player.RenderedVideoOutput
import io.github.kkwans.nasfilebrowser.player.SdrToneMappingPhase
import io.github.kkwans.nasfilebrowser.player.SdrToneMappingState
import io.github.kkwans.nasfilebrowser.player.renderedVideoFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerPictureModeTest {
    private val ready = PlayerState(
        mediaGeneration = 3, canSavePosition = true, firstFrameRendered = true, sourceDynamicRange = "HDR（PQ）",
    )
    private val filtersOff = VideoPictureState(mediaGeneration = 3, supported = false)

    private fun mode(
        state: PlayerState = ready,
        picture: VideoPictureState = filtersOff,
        requested: Boolean = false,
        phase: SdrToneMappingPhase = SdrToneMappingPhase.ORIGINAL,
        sdk: Int = 34,
        temporary: Boolean = false,
    ) = playerPictureMode(
        state, renderedVideoFormat(state.videoOutput, state.firstFrameRendered), picture, requested,
        SdrToneMappingState(phase), sdk, busy = false, temporaryPreview = temporary,
    )

    @Test fun onlyExplicitSdrNeedsNoConversion() {
        assertTrue(mode().canRequest)
        assertTrue(mode(ready.copy(sourceDynamicRange = "杜比视界")).canRequest)
        assertEquals("片源动态范围未确认", mode(ready.copy(sourceDynamicRange = "未知")).sdrUnavailable)
        assertEquals("片源已是 SDR，无需转换", mode(ready.copy(sourceDynamicRange = "SDR")).sdrUnavailable)
        assertFalse(mode(ready.copy(ended = true)).canRequest)
        assertFalse(mode(ready.copy(canSavePosition = false)).canRequest)
        assertFalse(mode(sdk = 30).canRequest)
        assertFalse(mode(temporary = true).canRequest)
    }

    @Test fun preflightIsPendingBeforeTheRequestFlagChangesAndFailureIsRetryable() {
        val pending = mode(picture = filtersOff.copy(phase = VideoPicturePhase.RESTORING))
        assertEquals(PictureModeStatus.CHECKING, pending.status)
        assertFalse(pending.autoSelected || pending.sdrSelected || pending.canRequest || pending.canRestore)

        val rejected = filtersOff.copy(error = "来源已变化")
        val failed = mode(picture = rejected)
        assertEquals(rejected.error, failed.message)
        assertTrue(failed.canRequest && failed.autoSelected)
        assertFalse(failed.canRestore)
        assertNull(mode(ready.copy(mediaGeneration = 4), rejected).message)
    }

    @Test fun currentFrameEvidenceCanInvalidateEarlierActiveState() {
        val sdr = RenderedVideoOutput(
            1L, "decoder", "video/hevc", "video/hevc", null, C.COLOR_SPACE_BT709, C.COLOR_TRANSFER_SDR,
            C.COLOR_RANGE_LIMITED, staticHdrMetadata = false,
        )
        fun active(state: PlayerState) = mode(state, requested = true, phase = SdrToneMappingPhase.ACTIVE)
        assertTrue(active(ready.copy(videoOutput = sdr)).sdrSelected)
        assertFalse(active(ready.copy(videoOutput = sdr, firstFrameRendered = false)).sdrSelected)
        assertFalse(active(ready).sdrSelected)
        val pq = sdr.copy(colorTransfer = C.COLOR_TRANSFER_ST2084)
        assertEquals(ActiveVideoOutput.HDR, renderedVideoFormat(pq, true))
        assertEquals(PictureModeStatus.UNCONFIRMED, active(ready.copy(videoOutput = pq)).status)
        val inferred = active(ready.copy(videoOutput = sdr.copy(glToneMapped = true)))
        assertEquals(PictureModeStatus.INFERRED, inferred.status)
        assertFalse(inferred.sdrSelected)
        assertTrue(inferred.canRestore)
    }

    @Test fun failedFallbackPreflightAllowsRecoveryWithoutDuplicateRequests() {
        val awaiting = mode(requested = true, phase = SdrToneMappingPhase.SWITCHING)
        assertTrue(awaiting.status.pending)
        assertFalse(awaiting.canRestore || awaiting.canRequest || awaiting.sdrSelected)
        val interrupted = mode(ready.copy(error = "网络读取失败"), requested = true,
            phase = SdrToneMappingPhase.SWITCHING)
        assertEquals(PictureModeStatus.FAILED, interrupted.status)
        assertEquals("网络读取失败", interrupted.message)
        assertFalse(interrupted.canRestore)
        val failed = mode(picture = filtersOff.copy(error = "位置未确认"), requested = true,
            phase = SdrToneMappingPhase.SWITCHING)
        assertFalse(failed.status.pending || failed.canRequest || failed.sdrSelected)
        assertTrue(failed.canRestore)
        assertEquals("位置未确认", failed.message)
        val unconfirmed = mode(requested = true, phase = SdrToneMappingPhase.UNCONFIRMED)
        assertTrue(unconfirmed.canRestore)
        assertFalse(unconfirmed.canRequest || unconfirmed.sdrSelected)
        val recovering = mode(ready.copy(firstFrameRendered = false), phase = SdrToneMappingPhase.FAILED)
        assertFalse(recovering.autoSelected)
        val restored = mode(phase = SdrToneMappingPhase.FAILED)
        assertTrue(restored.autoSelected && restored.canRequest)
        assertFalse(restored.canRestore)
    }

    @Test fun rejectedGlPreflightSurfacesTheReasonAndOffersTheUsableRecovery() {
        val reason = "本机视频暂时无法读取"
        val rejected = mode(picture = filtersOff.copy(error = reason), requested = true,
            phase = SdrToneMappingPhase.FAILED)
        assertEquals(PictureModeStatus.FAILED, rejected.status)
        assertEquals(reason, rejected.message)
        assertTrue(rejected.canRestore)
        assertFalse(rejected.sdrSelected || rejected.autoSelected || rejected.canRequest)

        val stopped = mode(ready.copy(error = "请重试播放", canSavePosition = false),
            filtersOff.copy(phase = VideoPicturePhase.FAILED, error = reason),
            requested = true, phase = SdrToneMappingPhase.FAILED)
        assertEquals("请重试播放", stopped.message)
        assertFalse(stopped.canRestore || stopped.canRequest || stopped.status.pending)
    }
}
