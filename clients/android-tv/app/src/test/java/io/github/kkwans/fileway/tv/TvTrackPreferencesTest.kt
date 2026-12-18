package io.github.kkwans.fileway.tv

import io.github.kkwans.nasfilebrowser.player.AudioSelectionCandidate
import io.github.kkwans.nasfilebrowser.player.AudioSelectionPolicy
import io.github.kkwans.nasfilebrowser.player.AudioTrackRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvTrackPreferencesTest {
    private fun source(id: Int, language: String, label: String = "", default: Boolean = false) =
        TvSourceTrack(id, "ass", label.ifBlank { language }, language, default, label)

    @Test fun localizesCodesAndNamesWithoutStrippingMixOrUnknownLabels() {
        for (code in listOf("chi", "ZHO", "zh", "Chinese")) assertEquals("中文", tvTrackTitle(code, "zh"))
        for (code in listOf("en", "ENG", "English")) assertEquals("英语", tvTrackTitle(code, "eng"))
        assertEquals("中英双语", tvTrackTitle("CHIEN", "chi"))
        assertEquals("中英双语", tvTrackTitle("chi / eng", "und"))
        assertEquals("中英双语（简体）", tvTrackTitle("CHS&ENG", "zh"))
        assertEquals("繁体中文", tvTrackTitle("zh_Hant", "zh"))
        assertEquals("英语 DTS-HD MA 5.1", tvTrackTitle("ENG DTS-HD MA 5.1", "en"))
        assertEquals("日语 · TrueHD 7.1", tvTrackTitle("TrueHD 7.1", "jpn"))
        assertEquals("Custom Mix", tvTrackTitle("Custom Mix", "und"))
        assertEquals("Movie.en.srt", tvTrackTitle("Movie.en.srt", ""))
        assertEquals("Movie.en.smi · 英语", tvTrackTitle("Movie.en.smi · English", "en"))
        assertEquals("qaa", tvTrackLanguage("qaa"))
        assertNull(tvTrackLanguage("und"))
    }

    @Test fun namesContainingCodeFragmentsDoNotBecomeTrackLanguages() {
        val title = "The Englishman Machine Challenge Engine"
        assertEquals(title, tvTrackTitle(title, ""))
        assertEquals(0, TvTrackPreferences.subtitlePriority("und", title, false))
        assertEquals(1, TvTrackPreferences.subtitlePriority("zh", title, false))
        assertEquals(3, preferredTvSourceAudio(listOf(source(1, "und", title), source(3, "ja", default = true))))
    }

    @Test fun originalAudioIsLanguageIndependentAndCanIdentifyAnotherSupportedMix() {
        val tracks = listOf(
            AudioSelectionCandidate(4, "zh", default = true),
            AudioSelectionCandidate(7, "eng"),
            AudioSelectionCandidate(18, "jpn", role = AudioTrackRole(original = true)),
            AudioSelectionCandidate(21, "ja"),
        )
        assertEquals(18, AudioSelectionPolicy().initialChoice(tracks, TvTrackPreferences))
        assertEquals(21, TvTrackPreferences.audioChoice(tracks.map { if (it.id == 18) it.copy(supported = false) else it }))
        assertEquals(18, TvTrackPreferences.audioChoice(tracks.map { if (it.id == 18) it.copy(language = "zh") else it }))
        assertEquals(7, TvTrackPreferences.audioChoice(tracks.map {
            if (it.id == 18) it.copy(role = AudioTrackRole(original = true, commentary = true)) else it
        }))
    }

    @Test fun preferencesApplyToOriginalStreamIndicesWithoutGuessingFromTheDefaultFlag() {
        val source = listOf(source(11, "chi", default = true), source(15, "ja"), source(29, "en-US"))
        assertEquals(29, preferredTvSourceAudio(source))
        assertEquals(15, preferredTvSourceAudio(source.map { if (it.index == 15) it.copy(label = "日语原声 5.1") else it }))
        assertEquals(15, preferredTvSourceAudio(source.map { if (it.index == 15) it.copy(label = "Japanese (Original)") else it }))
        assertEquals(11, preferredTvSourceAudio(source.map { if (it.index == 29) it.copy(label = "Director commentary") else it }))
        assertNull(preferredTvSourceAudio(emptyList()))
    }

    @Test fun tvOptInIsOneShotAndManualOrRestoreAlwaysWins() {
        val tracks = listOf(AudioSelectionCandidate(8, "ja", default = true), AudioSelectionCandidate(32, "eng"))
        assertEquals(8, AudioSelectionPolicy().initialChoice(tracks))
        val policy = AudioSelectionPolicy()
        assertNull(policy.initialChoice(emptyList(), TvTrackPreferences))
        assertEquals(32, policy.initialChoice(tracks, TvTrackPreferences))
        assertNull(policy.initialChoice(tracks.reversed(), TvTrackPreferences))
        policy.manualChoice()
        assertTrue(policy.userOrRestoreOwnsSelection)
        assertNull(AudioSelectionPolicy().apply { manualChoice() }.initialChoice(tracks, TvTrackPreferences))
        assertNull(AudioSelectionPolicy(restoring = true).initialChoice(tracks, TvTrackPreferences))
    }

    @Test fun subtitlesPreferDeclaredDefaultThenChineseEnglishThenChineseOnly() {
        val chinese = source(9, "zho", "简体中文")
        val bilingual = source(18, "und", "CHIEN")
        val japanese = source(32, "jpn", default = true)
        assertEquals(32, preferredTvSourceSubtitle(listOf(chinese, bilingual, japanese))?.index)
        assertEquals(18, preferredTvSourceSubtitle(listOf(chinese, bilingual))?.index)
        assertEquals(9, preferredTvSourceSubtitle(listOf(chinese, source(51, "en")))?.index)
        assertNull(preferredTvSourceSubtitle(listOf(source(27, "ja"), source(28, "en"))))
        assertEquals(2, TvTrackPreferences.subtitlePriority("zh-Hans", "English", false))
        assertEquals(2, TvTrackPreferences.subtitlePriority("und", "繁英双语", false))
        assertEquals(1, TvTrackPreferences.subtitlePriority("zh", "中日双语", false))
        assertEquals(3, TvTrackPreferences.subtitlePriority("en", "English", true))
    }
}
