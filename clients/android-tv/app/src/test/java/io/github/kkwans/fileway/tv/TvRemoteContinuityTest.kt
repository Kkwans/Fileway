package io.github.kkwans.fileway.tv

import io.github.kkwans.fileway.remote.HandoffItem
import io.github.kkwans.fileway.remote.HandoffMediaRef
import io.github.kkwans.nasfilebrowser.app.MediaQueue
import io.github.kkwans.nasfilebrowser.app.MediaQueueSource
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TvRemoteContinuityTest {
    private val a = ResourceRef("/a", "/a", "a.mp4", false, "video", 10)
    private val b = ResourceRef("/b", "/b", "b.mp4", false, "video", 10)

    @Test fun searchOwnsTheListEvenWhileEmpty() {
        for (route in listOf(TvRoute.HOME, TvRoute.FAVORITES, TvRoute.RECENT, TvRoute.RECENT_ACCESS)) {
            val ui = TvState(route = route, search = true, rootEntries = listOf(a))
            for (rows in listOf(emptyList(), listOf(b))) {
                assertSame(rows, remoteVisibleFiles(ui, { rows }, { error("favorites") }, { error("recent") }))
            }
        }
        val home = TvState(rootEntries = listOf(a))
        assertEquals(listOf(a), remoteVisibleFiles(home, { listOf(b) }, { emptyList() }, { emptyList() }))
    }

    @Test fun previewsRequireRealServerFilesAndAnOrdinaryPlaybackSource() {
        val queue = MediaQueue.snapshot(1, "owner", a, listOf(a, b), MediaQueueSource.DIRECTORY)
        val state = TvMediaState(file = a, queue = queue)
        assertEquals(a, state.remotePreviewFile(remoteFileId(a)))
        assertEquals(b, state.remotePreviewFile(remoteFileId(b)))
        for (blocked in listOf(state.copy(catalogSource = true), state.copy(ugreenSource = true),
            state.copy(downloadSource = true), state.copy(file = null))) {
            assertNull(blocked.remotePreviewFile(remoteFileId(b)))
        }
        for (bad in listOf(a.copy(downloadId = "offline"), a.copy(path = "", wirePath = ""),
            a.copy(path = "/@catalog/lib/v"), a.copy(wirePath = "/@ugreen/lib/v"))) {
            assertNull(TvMediaState(file = bad).remotePreviewFile(remoteFileId(bad)))
        }
    }

    @Test fun catalogHandoffBindsTheSingleDisplayItemToItsInstanceAndVariant() {
        val ref = HandoffMediaRef("instance", "lib", "item", 1, "edition", "v", "binding", "file", 1, 1)
        val path = "/@catalog/lib/v"
        val item = HandoffItem(path, path, "a.mp4", "video", 10, "")
        assertTrue(ref.matchesTvHandoff("instance", item, 1))
        assertFalse(ref.matchesTvHandoff("other", item, 1))
        assertFalse(ref.matchesTvHandoff("instance", item, 2))
        assertFalse(ref.copy(variantId = "other").matchesTvHandoff("instance", item, 1))
    }

    @Test fun deviceGrantDoesNotFollowReconnectOrLogin() {
        val command = JSONObject().put("controllerId", "a").put("connectionId", "one").put("sessionEpoch", 1L)
        val grant = TvGrantScope.from(command)
        assertNotEquals(grant, TvGrantScope.from(command.put("connectionId", "two")))
        assertNotEquals(grant, TvGrantScope.from(command.put("connectionId", "one").put("sessionEpoch", 2L)))
    }

    @Test fun sourceRenderingTracksAreNotDuplicateChoices() {
        assertFalse(remoteNativeSubtitleVisible(true, null))
        assertFalse(remoteNativeSubtitleVisible(true, "source:video:1"))
        assertTrue(remoteNativeSubtitleVisible(true, "external:local:item"))
        assertTrue(remoteNativeSubtitleVisible(false, null))
        assertTrue(remoteNativeSubtitleVisible(false, "source:video:1"))
    }
}
