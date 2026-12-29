package io.github.kkwans.fileway.tv

import io.github.kkwans.nasfilebrowser.app.ResourceRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvPhotoSourcesTest {
    @Test fun entriesRoundTripPreservesPathWirePathAndName() {
        val input = listOf(
            TvPhotoSourceEntry("/home/Kkwans/写真", "/home/Kkwans/%E5%86%99%E7%9C%9F", "写真"),
            TvPhotoSourceEntry("/volume2/Photos", "/volume2/Photos", "Photos"),
        )
        val encoded = TvPhotoSourcesCodec.encodeEntries(input)
        val decoded = TvPhotoSourcesCodec.decodeEntries(encoded)
        assertEquals(input, decoded)
    }

    @Test fun cachedAlbumsRoundTripPreservesCountCoverAndPinnedFlag() {
        val album = TvCachedPhotoAlbum(
            directory = ResourceRef("/home/Kkwans/10月写真", "/home/Kkwans/10%E6%9C%88%E5%86%99%E7%9C%9F", "10月写真", true, "", 0L, "2026-10-01T12:00:00Z"),
            cover = ResourceRef("/home/Kkwans/10月写真/1.jpg", "/home/Kkwans/10%E6%9C%88%E5%86%99%E7%9C%9F/1.jpg", "1.jpg", false, "image", 1024L, "2026-10-01T12:00:00Z"),
            photoCount = 42,
            latestModified = "2026-10-01T12:00:00Z",
            pinned = true,
        )
        val encoded = TvPhotoSourcesCodec.encodeCachedAlbums(listOf(album))
        val decoded = TvPhotoSourcesCodec.decodeCachedAlbums(encoded)
        assertEquals(1, decoded.size)
        assertEquals(42, decoded[0].photoCount)
        assertTrue(decoded[0].pinned)
        assertEquals(album.directory.wirePath, decoded[0].directory.wirePath)
        assertEquals(album.cover.name, decoded[0].cover.name)
    }

    @Test fun malformedJsonReturnsEmptyListSafely() {
        assertTrue(TvPhotoSourcesCodec.decodeEntries("not-json").isEmpty())
        assertTrue(TvPhotoSourcesCodec.decodeCachedAlbums("{}").isEmpty())
    }
}
