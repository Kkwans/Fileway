package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.ui.unit.*
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

class TvRemoteSeekTest {
    @Test fun snapshotUpdatesCannotMoveTheGestureOrDuplicateACommand() {
        val seek = RemoteSeekState()
        val sent = mutableListOf<Long>()
        seek.move(1000, 15000)
        seek.move(2000, 24000)
        assertEquals(1000L, seek.start)
        assertEquals(24000L, seek.shown(3000))
        assertTrue(sent.isEmpty())
        repeat(2) { seek.finish(12) { sent.add(it) } }
        assertEquals(listOf(24000L), sent)
        assertEquals(24000L, seek.shown(4000))
        seek.move(4000, 12000)
        assertEquals(24000L, seek.start)
        seek.cancel()
        seek.finish(13) { sent.add(it) }
        assertEquals(1, sent.size)
    }

    @Test fun feedbackTracksThumbAndStaysInsideBothEnds() {
        fun x(fraction: Float, direction: LayoutDirection = LayoutDirection.Ltr) =
            remoteSeekOffset(fraction, direction, 300, 10, 48, 6, IntSize(100, 80), -200, 400).x
        assertEquals(0, x(0f))
        assertEquals(100, x(.5f))
        assertEquals(200, x(1f))
        assertEquals(200, x(0f, LayoutDirection.Rtl))
        assertEquals(0, x(1f, LayoutDirection.Rtl))
    }

    @Test fun everyMoveUsesCurrentTrackPositionAndFallsBelowAScrolledHeader() {
        for (step in 1..7) {
            val offset = remoteSeekOffset(step / 10f, LayoutDirection.Ltr, 968, 28, 132, 11,
                IntSize(166, 149), -60, 600)
            assertEquals(14 + step * 94, offset.x + 83)
            assertEquals(143, offset.y)
        }
        val above = remoteSeekOffset(.7f, LayoutDirection.Ltr, 968, 28, 132, 11,
            IntSize(400, 360), -400, 180)
        assertEquals(-371, above.y)
        val narrow = remoteSeekOffset(.5f, LayoutDirection.Ltr, 150, 28, 132, 11,
            IntSize(150, 180), -90, 300)
        assertEquals(IntOffset(0, 120), narrow)
    }

    @Test fun sourceRequiresExactWireBytesAndVersion() {
        val file = ResourceRef("/tv/a b.mp4", "/tv/a%20b.mp4", "a b.mp4", false, "video", 450, "v1")
        val digest = MessageDigest.getInstance("SHA-256").digest(file.wirePath.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val source = RemoteSpriteSource(digest, file.size, file.modified)
        fun resolve(candidate: ResourceRef) = source.resolve(sequenceOf(candidate), "/other", file.name)
        assertEquals(file, resolve(file))
        assertNull(resolve(file.copy(modified = "v2")))
        assertNull(resolve(file.copy(size = 451)))
        assertNull(resolve(file.copy(path = "/other/a b.mp4")))
        assertNull(resolve(file.copy(wirePath = "/other/a%20b.mp4")))
        assertNull(resolve(file.copy(downloadId = "local")))
        assertEquals(file.wirePath, source.resolve(emptySequence(), "/tv", file.name)?.wirePath)
        assertNull(source.resolve(emptySequence(), "/other", file.name))
    }
}
