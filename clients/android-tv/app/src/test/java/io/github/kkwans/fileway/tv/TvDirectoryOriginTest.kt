package io.github.kkwans.fileway.tv

import io.github.kkwans.nasfilebrowser.app.ResourceRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvDirectoryOriginTest {
    private val clip = ResourceRef("/剧集 + #/a.mkv", "/%E5%89%A7%E9%9B%86%20%2B%20%23/a.mkv", "a.mkv", false, "", 10)

    @Test fun preserveServerWirePathAndRoot() {
        assertEquals("/剧集 + #" to "/%E5%89%A7%E9%9B%86%20%2B%20%23", tvSearchParent(clip))
        assertEquals("/" to "/", tvSearchParent(clip.copy(path = "/a.mkv", wirePath = "/a.mkv")))
    }

    @Test fun rejectNonDirectoryOrigins() {
        assertNull(tvSearchParent(clip.copy(wirePath = "")))
        assertNull(tvSearchParent(clip.copy(wirePath = "//another/object")))
        assertNull(tvSearchParent(clip.copy(downloadId = "local")))
        assertNull(tvSearchParent(clip.copy(directory = true)))
    }
}
