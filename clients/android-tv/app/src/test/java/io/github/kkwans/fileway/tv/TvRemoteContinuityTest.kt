package io.github.kkwans.fileway.tv

import io.github.kkwans.fileway.remote.HandoffItem
import io.github.kkwans.fileway.remote.HandoffMediaRef
import io.github.kkwans.nasfilebrowser.app.MediaQueue
import io.github.kkwans.nasfilebrowser.app.MediaQueueSource
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.data.TextSubtitleAppearance
import io.github.kkwans.nasfilebrowser.data.TextSubtitleArea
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

    @Test fun positionAndTextStyleAreIndependentAcrossRemoteVersions() {
        val style = TextSubtitleAppearance(1.4f, .22f, TextSubtitleArea.STAGE, .5f, "font", -.7f)
        fun patch(key: String, value: Any) =
            style.remotePatch(JSONObject().put(key, value)) { error("untouched font") }
        for (position in listOf(-1f, 0f, .3f, 1f)) {
            assertEquals(style.copy(verticalOffset = position), patch("verticalOffset", position))
        }
        assertEquals(style.copy(scale = 1.2f), patch("scale", 1.2))
        assertEquals(TextSubtitleAppearance(verticalOffset = -.7f), patch("reset", true))
        for (invalid in listOf(1.00000001, -1.1, "0.5", JSONObject.NULL)) {
            assertThrows(IllegalArgumentException::class.java) { patch("verticalOffset", invalid) }
        }
    }

    @Test fun hdrVisibilityAndCommandsShareTheSameSourceGate() {
        val file = TvMediaState(file = a, sdrAvailable = true)
        assertTrue(file.remoteHdrModeAvailable)
        for (mode in TvHdrMode.entries) file.requireRemoteHdrMode(mode)
        for (blocked in listOf(file.copy(catalogSource = true), file.copy(ugreenSource = true),
            file.copy(downloadSource = true), file.copy(file = null), file.copy(file = a.copy(name = "a.mp3", type = "audio")))) {
            assertFalse(blocked.remoteHdrModeAvailable)
            assertThrows(IllegalStateException::class.java) { blocked.requireRemoteHdrMode(TvHdrMode.NATIVE) }
        }
        assertThrows(IllegalStateException::class.java) {
            file.copy(sdrAvailable = false).requireRemoteHdrMode(TvHdrMode.SDR)
        }
    }
}
