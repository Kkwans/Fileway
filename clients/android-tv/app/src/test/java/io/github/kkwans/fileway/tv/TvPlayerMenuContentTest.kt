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
}
