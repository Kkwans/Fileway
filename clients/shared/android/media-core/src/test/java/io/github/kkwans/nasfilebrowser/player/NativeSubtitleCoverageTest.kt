package io.github.kkwans.nasfilebrowser.player

import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class NativeSubtitleCoverageTest {
    @Test fun bothRawAndTranscodedPgsRequireDisplaySetHistory() {
        for (mime in listOf(MimeTypes.APPLICATION_PGS, MimeTypes.TEXT_SSA)) {
            assertTrue(nativeSubtitleNeedsHistory(mime, null))
            assertTrue(nativeSubtitleNeedsHistory(MimeTypes.APPLICATION_MEDIA3_CUES, mime))
        }
        assertFalse(nativeSubtitleNeedsHistory(MimeTypes.APPLICATION_MEDIA3_CUES, MimeTypes.APPLICATION_SUBRIP))
    }

    @Test fun reopeningAtSixSecondsCannotProveTheDisplaySetFrom5021ms() {
        // The next packet at 6021 ms cannot fill the paused frame at 6000 ms.
        val reopened = NativeSubtitleCoverage(6_000)
        reopened.buffered(12_000)
        assertFalse(reopened.covers(6_000))
    }

    @Test fun continuousInputAndSeeksWithinTheBufferedPrefixStayNative() {
        val coverage = NativeSubtitleCoverage(0)
        coverage.buffered(6_021)
        coverage.seek(6_000)
        assertTrue(coverage.covers(6_000))
        coverage.buffered(11_300)
        assertTrue(coverage.covers(10_021))
    }

    @Test fun seekingAcrossAHoleKeepsOnlyThePreviouslyProvenPrefix() {
        val coverage = NativeSubtitleCoverage(0)
        coverage.buffered(2_500)
        coverage.seek(6_000)
        coverage.buffered(12_000)
        assertFalse(coverage.covers(6_000))
        assertTrue(coverage.covers(2_000))
        coverage.invalidate()
        assertFalse(coverage.covers(2_000))
    }
}
