package io.github.kkwans.nasfilebrowser.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioSelectionPolicyTest {
    @Test
    fun originalForeignTrackWinsOverChineseDefault() {
        val policy = AudioSelectionPolicy()
        val choice = policy.initialChoice(listOf(
            AudioSelectionCandidate(1, "zho", default = true),
            AudioSelectionCandidate(2, "eng", role = AudioTrackRole(original = true)),
        ))

        assertEquals(2, choice)
    }

    @Test
    fun defaultForeignTrackWinsWhenNoOriginalRoleIsDeclared() {
        val policy = AudioSelectionPolicy()
        val choice = policy.initialChoice(listOf(
            AudioSelectionCandidate(1, "jpn", default = true),
            AudioSelectionCandidate(2, "eng"),
        ))

        assertEquals(1, choice)
    }

    @Test
    fun englishWinsWhenNoOriginalOrDefaultRoleIsDeclared() {
        val policy = AudioSelectionPolicy()
        val choice = policy.initialChoice(listOf(
            AudioSelectionCandidate(1, "jpn"),
            AudioSelectionCandidate(2, "eng"),
        ))

        assertEquals(2, choice)
    }

    @Test
    fun commentaryDoesNotDisplaceMainAudio() {
        val policy = AudioSelectionPolicy()
        val choice = policy.initialChoice(listOf(
            AudioSelectionCandidate(1, "eng", role = AudioTrackRole(original = true, commentary = true)),
            AudioSelectionCandidate(2, "fra", role = AudioTrackRole(original = true)),
        ))

        assertEquals(2, choice)
    }

    @Test
    fun allChineseOrUnknownTracksKeepSourceChoice() {
        val policy = AudioSelectionPolicy()
        assertNull(policy.initialChoice(listOf(
            AudioSelectionCandidate(1, "zho", default = true),
            AudioSelectionCandidate(2, "und"),
        )))
    }

    @Test
    fun unsupportedForeignTrackIsIgnored() {
        val policy = AudioSelectionPolicy()
        val choice = policy.initialChoice(listOf(
            AudioSelectionCandidate(1, "eng", supported = false),
            AudioSelectionCandidate(2, "zho", default = true),
        ))

        assertNull(choice)
    }

    @Test
    fun restoreAndManualChoiceDisableAutomaticSelection() {
        val tracks = listOf(
            AudioSelectionCandidate(1, "zho", default = true),
            AudioSelectionCandidate(2, "eng"),
        )
        assertNull(AudioSelectionPolicy(restoring = true).initialChoice(tracks))
        val manual = AudioSelectionPolicy()
        manual.manualChoice()
        assertNull(manual.initialChoice(tracks))
    }
}
