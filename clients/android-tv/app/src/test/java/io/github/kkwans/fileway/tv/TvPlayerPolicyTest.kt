package io.github.kkwans.fileway.tv

import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.player.DecoderRestore
import io.github.kkwans.nasfilebrowser.player.DecoderSubtitleMode
import io.github.kkwans.nasfilebrowser.player.DecoderTrackIdentity
import io.github.kkwans.nasfilebrowser.player.PlayerState
import org.junit.Assert.*
import org.junit.Test

class TvPlayerPolicyTest {
    @Test fun hudUsesReadableAndTruthfulCodecLabels() {
        org.junit.Assert.assertEquals("H.264", tvCodecLabel("avc1.64000A"))
        org.junit.Assert.assertEquals("AAC", tvCodecLabel("audio/mp4a-latm"))
        org.junit.Assert.assertEquals("HEVC", tvCodecLabel("hvc1.1.6.L120"))
        org.junit.Assert.assertEquals("custom", tvCodecLabel("custom"))
        org.junit.Assert.assertNull(tvCodecLabel("未知"))
        org.junit.Assert.assertNull(tvCodecLabel(" UNKNOWN "))
        org.junit.Assert.assertNull(tvKnownSpec("unknown"))
        org.junit.Assert.assertNull(tvKnownSpec("null"))
        org.junit.Assert.assertEquals("HDR10+", tvKnownSpec(" HDR10+ "))
    }

    @Test fun displayOnlyResourcesAreNeverFileSources() {
        val ref = ResourceRef("", "/@catalog/example", "Example", false, "video", 42)
        assertFalse(TvMediaState(file = ref, catalogSource = true).fileSource)
        assertFalse(TvMediaState(file = ref.copy(wirePath = "/@ugreen/example"), catalogSource = true).fileSource)
        assertFalse(TvMediaState(file = ref.copy(wirePath = "", downloadId = "local"), downloadSource = true).fileSource)
        assertFalse(TvMediaState().fileSource)
        assertTrue(TvMediaState(file = ref.copy(path = "/sample.mp4", wirePath = "")).fileSource)
    }

    @Test fun retryBelongsToExactSessionAndMediaGeneration() {
        data class Owner(val id: String)
        val owner = Owner("same")
        val calls = mutableListOf<String>()
        val download = TvPlaybackRetry(owner, 7) { calls += "download" }
        val green = TvPlaybackRetry(owner, 8) { calls += "green" }
        download.retry(owner, 7)
        green.retry(owner, 8)
        download.retry(owner, 8)
        green.retry(owner.copy(), 8)
        green.retry(null, 8)
        green.retry(owner, 9)
        assertEquals(listOf("download", "green"), calls)
    }

    @Test fun retryUsesConfirmedSourceTimeAndLiveIntentAfterHandoff() {
        val selected = DecoderTrackIdentity(1, "main", null, "en", "audio/aac", null, 0, 0, 2, 48000, -1)
        val handoff = DecoderRestore(30_000, true, 1f, 100, null, false, DecoderSubtitleMode.AUTO,
            null, null, emptyMap(), 0)
        val checkpoint = TvRetryCheckpoint()
        assertNull("nothing confirmed before playback", checkpoint.resume(handoff))
        val first = PlayerState(positionMs = 30_000, canSavePosition = true, selectedAudio = 1)
        checkpoint.observe(first, 30_000) { handoff }
        val live = handoff.copy(positionMs = 60_000, wantsPlay = false, audio = selected, baseRate = 1.25f, volume = 72)
        checkpoint.observe(first.copy(positionMs = 60_000, selectedAudio = 2), 300_000) { live }
        checkpoint.observe(first.copy(canSavePosition = false, seeking = true), 410_000) { error("seek is pending") }
        val failed = live.copy(audio = null)
        checkpoint.observe(PlayerState(error = "offline"), 0) { error("failed decoder") }
        val resume = requireNotNull(checkpoint.resume(failed))
        assertEquals(300_000L, resume.positionMs)
        assertFalse(resume.wantsPlay)
        assertEquals(selected, resume.audio)
        assertEquals(1.25f, resume.baseRate, .001f)
        assertEquals(72, resume.volume)
        assertNull(checkpoint.resume(failed.copy(audioOff = true))?.audio)
    }

    @Test fun retryAfterBackwardSeekDoesNotChooseTheFurthestPosition() {
        val checkpoint = TvRetryCheckpoint()
        val decoder = DecoderRestore(300_000, true, 1f, 100, null, false, DecoderSubtitleMode.OFF,
            null, null, emptyMap(), 0)
        val ready = PlayerState(canSavePosition = true)
        checkpoint.observe(ready, 300_000) { decoder }
        checkpoint.observe(ready, 0) { decoder }
        assertEquals(0L, requireNotNull(checkpoint.resume(decoder)).positionMs)
    }

    @Test fun catalogResumeAnchorNeedsTheCurrentSuccessfulFirstFrame() {
        val candidate = PlayerState(mediaGeneration = 42, canSavePosition = true)
        assertFalse(tvCatalogFrameConfirmed(candidate, 42))
        val visible = candidate.copy(firstFrameRendered = true)
        assertFalse(tvCatalogFrameConfirmed(visible, 43))
        assertFalse(tvCatalogFrameConfirmed(visible.copy(error = "failed"), 42))
        assertTrue(tvCatalogFrameConfirmed(visible, 42))
    }

    @Test fun transportAndWingsUseTheSameAxisAtEveryInset() {
        for (edge in listOf(35, 48, 77)) for (large in listOf(true, false)) {
            val geometry = TvPlayerGeometry(960.dp, edge.dp, large)
            assertEquals(180.dp, geometry.transportWidth)
            assertTrue(geometry.start + geometry.wing < 390.dp)
            assertEquals(geometry.wing.value, (geometry.slot * 3 + geometry.gap * 2).value, .001f)
        }
        val normal = TvPlayerGeometry(960.dp, 48.dp, false)
        assertEquals(88.33f, (normal.start + normal.slot / 2).value, .01f)
        assertEquals(285.67f, (normal.start + normal.wing - normal.slot / 2).value, .01f)
    }

    @Test fun elapsedAndHourSlotsDoNotChangeFormatEarly() {
        assertEquals("00:00", tvHudTime(-1))
        assertEquals("01:56", tvHudTime(116_000))
        assertEquals("59:59", tvHudTime(3_599_999))
        assertEquals("1:00:00", tvHudTime(3_600_000))
        assertEquals("12:34:56", tvHudTime(45_296_000))
    }
}
