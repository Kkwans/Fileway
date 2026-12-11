package io.github.kkwans.nasfilebrowser.app

import org.junit.Assert.*
import org.junit.Test

class MediaQueueTest {
    private fun file(path: String, name: String = path.substringAfterLast('/')) = ResourceRef(path, path, name, false, "", 10)

    @Test fun snapshotPreservesOrderAndOriginalIdentityInsteadOfNames() {
        val a = file("/a/photo.jpg", "photo.jpg")
        val b = file("/b/photo.jpg", "photo.jpg")
        val input = mutableListOf(b, file("/movie.mkv"), a, b)
        val queue = MediaQueue.snapshot(1, "account-a", a, input, MediaQueueSource.SEARCH)!!
        input.clear()
        assertEquals(listOf(b, a), queue.items)
        assertEquals(1, queue.index)
        assertTrue(queue.hasPrevious)
        assertFalse(queue.hasNext)
        assertNull(queue.select(2))
        assertNull(queue.select(-1))
    }

    @Test fun metadataRefreshReplacesOnlyTheSelectedEntryAndKeepsOpaqueWirePath() {
        val old = file("/same.jpg").copy(wirePath = "/%FF.jpg")
        val other = old.copy(wirePath = "/%FE.jpg")
        val current = old.copy(size = 500, modified = "new")
        val queue = MediaQueue.snapshot(2, "account-b", current, listOf(old, other), MediaQueueSource.DIRECTORY)!!
        assertEquals(listOf(current, other), queue.items)
        assertEquals("/%FF.jpg", queue.current.mediaKey)
        assertEquals("account-b", queue.owner)
    }

    @Test fun unlistedRecentMediaBecomesSingletonAndFoldersNeverEnterMediaQueues() {
        val video = file("/recent.MKV")
        val queue = MediaQueue.snapshot(3, "account", video, listOf(file("/other.mkv")), MediaQueueSource.SINGLE)!!
        assertEquals(listOf(video), queue.items)
        assertFalse(queue.hasPrevious || queue.hasNext)
        assertNull(MediaQueue.snapshot(4, "account", video.copy(directory = true), emptyList(), MediaQueueSource.DIRECTORY))
    }
    @Test fun audioSnapshotKeepsOnlyAudioAndItsOriginalWireIdentity() {
        val audio = file("/same.wav").copy(type = "audio", wirePath = "/%FF.wav")
        val next = file("/next.mp3")
        val queue = MediaQueue.snapshot(5, "account-audio", audio, listOf(audio, file("/video.mp4"), file("/image.png"), next), MediaQueueSource.DIRECTORY)!!
        assertEquals(MediaKind.AUDIO, queue.kind)
        assertEquals(listOf(audio, next), queue.items)
    }

    @Test fun catalogEpisodeLabelsWithoutFileExtensionsStillEnableTheQueueAndNext() {
        val first = file("/catalog-ep/one", "第 1 集 · 归来").copy(type = "video/mp4")
        val second = file("/catalog-ep/two", "第 2 集 · 远行").copy(type = "video/x-matroska")
        val queue = requireNotNull(MediaQueue.snapshot(6, "catalog-episodes", first, listOf(first, second), MediaQueueSource.DIRECTORY))
        assertEquals(MediaKind.VIDEO, queue.kind)
        assertEquals(listOf(first, second), queue.items)
        assertTrue(queue.hasNext)
        assertEquals(second, queue.select(queue.index + 1)?.current)
    }
}
