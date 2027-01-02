package io.github.kkwans.nasfilebrowser.data

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaTabIconPreferenceTest {
    @Test
    fun defaultsToClapperboardAndOrdersAsRequested() {
        assertEquals(MediaTabIconStyle.CLAPPERBOARD, MediaTabIconStyle.DEFAULT)
        assertEquals(MediaTabIconStyle.CLAPPERBOARD, MediaTabIconStyle.fromId(null))
        assertEquals(MediaTabIconStyle.CLAPPERBOARD, MediaTabIconStyle.fromId("unknown"))
        assertEquals(
            listOf(
                MediaTabIconStyle.CLAPPERBOARD,
                MediaTabIconStyle.THEATER_SCREEN,
                MediaTabIconStyle.FILM_REEL,
                MediaTabIconStyle.FILM_PLAY,
            ),
            MediaTabIconStyle.entries,
        )
    }

    @Test
    fun roundTripsEveryStyleId() {
        MediaTabIconStyle.entries.forEach { style ->
            assertEquals(style, MediaTabIconStyle.fromId(style.id))
        }
    }
}
