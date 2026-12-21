package io.github.kkwans.fileway.tv

import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.player.NativeTrack
import io.github.kkwans.nasfilebrowser.player.PlayerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvPlayerMenuContentTest {
    private val file = ResourceRef("/movie.mkv", "", "movie.mkv", false, "video", 42)

    @Test fun settingsKeepOneSpeedDestinationAndOnlyApplicableVideoActions() {
        val opened = mutableListOf<TvPlayerPage>()
        fun rows(media: TvMediaState) = tvPlayerSettingsRows(media, PlayerState(rate = 1.37f), 2) { opened += it }
        val video = TvMediaState(file = file)
        val actions = rows(video)
        assertEquals(listOf("SPEED", "RATIO", "HDR", "INFO"), actions.map { it.key })
        assertEquals("1.37×", actions.first().value)
        assertEquals("裁切", actions[1].value)
        actions.forEach { it.action() }
        assertEquals(listOf(TvPlayerPage.SPEED, TvPlayerPage.RATIO, TvPlayerPage.HDR, TvPlayerPage.INFO), opened)
        assertEquals(listOf("SPEED", "RATIO", "INFO"), rows(video.copy(catalogSource = true)).map { it.key })
        val music = TvMediaState(file = file.copy(name = "song.flac", type = "audio"))
        assertEquals(listOf("SPEED", "INFO"), rows(music).map { it.key })
    }

    @Test fun currentSpecKeepsInfoDestinationAndPrioritizesResolutionOverOptionalCodec() {
        val film = TvMediaState(file = file, catalogSource = true)
        val player = PlayerState(width = 3840, height = 2160, sourceVideoCodec = "video/hevc", sourceDynamicRange = "PQ")
        var opened: TvPlayerPage? = null
        fun info(media: TvMediaState, snapshot: PlayerState) =
            tvPlayerSettingsRows(media, snapshot, 0) { opened = it }.last()
        val row = info(film, player)
        assertEquals("播放信息", row.title)
        assertEquals("4K HDR", row.value)
        assertEquals("HEVC", row.supporting)
        row.action()
        assertEquals(TvPlayerPage.INFO, opened)
        assertNull(info(film.copy(compatible = true), player).supporting)
        assertNull(info(film, player.copy(sourceVideoCodec = "video/very-long-format")).supporting)
        assertNull(info(film, player.copy(sourceVideoCodec = "unknown")).supporting)
    }

    @Test fun panelHeightOnlyDependsOnViewportAndScale() {
        assertEquals(287.dp, tvPanelHeight(484.dp, 1f))
        assertEquals(305.dp, tvPanelHeight(484.dp, 1.15f))
        assertEquals(232.dp, tvPanelHeight(232.dp, 1.15f))
        assertEquals(0.dp, tvPanelHeight((-1).dp, 1f))
    }

    @Test fun settingsKeepCompleteRowsAtProjectionScaleAndStackInNarrowWindows() {
        for (scale in listOf(.9f, 1f, 1.15f)) {
            assertEquals(2, tvSettingsColumns(4, 824.dp, scale))
            assertEquals(3, tvSettingsColumns(3, 824.dp, scale))
            assertEquals(2, tvSettingsColumns(2, 824.dp, scale))
            for (count in 2..4) assertEquals(1, tvSettingsColumns(count, 360.dp, scale))
        }
        assertEquals(1, tvSettingsColumns(3, 720.dp, 1.15f))
        assertEquals(2, tvSettingsColumns(4, 720.dp, 1.15f))
    }

    @Test fun speedPresetsReserveSpaceForCheckAndUseOnlyCompleteRows() {
        assertEquals(6, tvSpeedColumns(824.dp - 144.dp * 1.15f - 24.dp, 1.15f))
        assertEquals(3, tvSpeedColumns(576.dp, 1.15f))
        assertEquals(2, tvSpeedColumns(240.dp, 1f))
        assertEquals(1, tvSpeedColumns(160.dp, 1f))
    }

    @Test fun twoColumnsRequireEnoughTracksAndTwoLegibleLabelsAfterScaling() {
        for (count in 1..3) assertEquals(1, tvTrackColumns(count, 1280.dp, 1f))
        assertEquals(1, tvTrackColumns(4, 743.dp, 1f))
        assertEquals(2, tvTrackColumns(4, 744.dp, 1f))
        assertEquals(1, tvTrackColumns(12, 824.dp, 1.15f))
        assertEquals(2, tvTrackColumns(5, 900.dp, 1.15f))
    }

    @Test fun menuFormatsSourceAndDecoderNamesWithoutLosingSubtitleFormats() {
        assertEquals("TrueHD", tvTrackFormat(" Audio/True-HD "))
        assertEquals("Dolby Digital Plus", tvTrackFormat("eac3"))
        assertEquals("DTS-HD", tvTrackFormat("audio/vnd.dts.hd"))
        assertEquals("SRT", tvTrackFormat("application/x-subrip"))
        assertEquals("PGS", tvTrackFormat("hdmv_pgs_subtitle"))
        assertNull(tvTrackFormat("unknown"))
        assertNull(tvTrackFormat("null"))
    }

    @Test fun authoredTracksKeepTheirStyleAndUseTheSelectedTrackNamespace() {
        val player = PlayerState(selectedSubtitle = 5,
            subtitles = listOf(NativeTrack(5, "text", "application/x-subrip"), NativeTrack(6, "bitmap", "application/pgs")))
        val media = TvMediaState(sourceText = listOf(TvSourceTrack(5, "ass", "effects", "", true)))
        assertNull(tvAuthoredSubtitle(media, player))
        assertEquals("ASS", tvAuthoredSubtitle(media.copy(selectedSourceSubtitle = 5), player))
        assertEquals("PGS", tvAuthoredSubtitle(media, player.copy(selectedSubtitle = 6)))
        assertNull(tvAuthoredSubtitle(media, player.copy(selectedSubtitle = -1)))
    }

    @Test fun positionsAndDelayPreserveDirectionAndMillisecondPrecision() {
        assertEquals("上移 100%", tvSubtitlePosition(-1f))
        assertEquals("原位", tvSubtitlePosition(-0.000001f))
        assertEquals("下移 2%", tvSubtitlePosition(.02f))
        assertEquals("已同步", tvSubtitleTime(0))
        assertEquals("提前 0.1 秒", tvSubtitleTime(-100))
        assertEquals("延后 0.001 秒", tvSubtitleTime(1))
        assertEquals("延后 600 秒", tvSubtitleTime(600_000))
    }

    @Test fun sourceInformationDoesNotDescribeTheTranscodedStreamAsTheOriginal() {
        val player = PlayerState(sourceVideoCodec = "video/avc", sourceDynamicRange = "SDR",
            audio = listOf(NativeTrack(2, "英语", "audio/mp4a-latm")), selectedAudio = 2)
        val fileState = TvMediaState(file = file, selectedSourceAudio = 2,
            sourceAudio = listOf(TvSourceTrack(2, "truehd", "中文", "zh", true)))
        assertEquals("H.264 · SDR", tvSourceVideoInfo(fileState, player))
        assertEquals("英语 · AAC", tvAudioInfo(fileState, player))
        val converted = fileState.copy(compatible = true)
        assertEquals("暂无信息", tvSourceVideoInfo(converted, player))
        assertEquals("中文 · TrueHD", tvAudioInfo(converted, player))
        assertEquals("已关闭", tvAudioInfo(converted.copy(sourceAudioOff = true), player))
        assertEquals("未识别", tvInfoValue("UNKNOWN"))
        assertEquals("不支持", tvInfoValue("Unsupported"))
        assertEquals("暂无信息", tvInfoValue("null"))
    }

    @Test fun activeStreamInfoDistinguishesRouteAndFirstFrame() {
        val original = TvMediaState(file = file, compatible = false)
        val hdrPlayer = PlayerState(width = 3840, height = 2160, sourceVideoCodec = "video/hevc",
            sourceDynamicRange = "pq", firstFrameRendered = false)
        assertEquals("原始流 · 4K HDR · HEVC（等待首帧）", tvActiveStreamInfo(original, hdrPlayer))
        assertEquals("原始流 · 4K HDR · HEVC", tvActiveStreamInfo(original, hdrPlayer.copy(firstFrameRendered = true)))

        val sdr = original.copy(compatible = true)
        val sdrPlayer = PlayerState(width = 1920, height = 1080, sourceVideoCodec = "video/avc",
            sourceDynamicRange = "sdr", firstFrameRendered = true)
        assertEquals("SDR 兼容流 · 1080P · H.264", tvActiveStreamInfo(sdr, sdrPlayer))
        assertEquals("SDR 兼容流 · 1080P · H.264（等待首帧）", tvActiveStreamInfo(sdr, sdrPlayer.copy(firstFrameRendered = false)))

        val unknown = PlayerState(width = 0, height = 0, sourceVideoCodec = "", sourceDynamicRange = "", firstFrameRendered = false)
        assertEquals("原始流（等待首帧）", tvActiveStreamInfo(original, unknown))
    }
}
