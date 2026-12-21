package io.github.kkwans.fileway.tv

import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.download.DownloadRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvDownloadMatchTest {
    private fun record(
        id: String,
        variantId: String = "v1",
        itemId: String = "item1",
        status: String = "completed",
        downloaded: Long = 1000L,
        expected: Long = 1000L,
        localUri: String = "/local/$id.mkv",
        path: String = "/movies/Movie.mkv",
        updatedAt: Long = 100L,
    ) = DownloadRecord(
        id = id, jobId = 7300001, accountKey = "acc1", profileId = "srv1", sourceRevision = 1L,
        path = path, wirePath = path, name = "Movie.mkv", type = "video",
        expectedSize = expected, modified = "2026-12-20", identity = "id", sourceLabel = "NAS",
        treeUri = "", localUri = localUri, status = status, downloaded = downloaded,
        createdAt = 10L, updatedAt = updatedAt,
        mediaLibraryId = "lib1", mediaItemId = itemId, mediaEditionId = "ed1",
        mediaVariantId = variantId, mediaBindingId = "b1",
        mediaFileRevision = 3L, mediaIdentityEpoch = 2L,
    )

    @Test fun matchesExactCatalogVariantBeforeFallbackAndSkipsMissingOrIncompleteFiles() {
        val incomplete = record("inc", status = "downloading", downloaded = 500L)
        val missingFile = record("miss", localUri = "/missing.mkv")
        val fallback = record("fb", variantId = "v-other", updatedAt = 200L)
        val exact = record("exact", variantId = "v1", updatedAt = 50L)

        assertEquals(
            "exact",
            findCompletedCatalogDownload(
                listOf(incomplete, missingFile, fallback, exact),
                "acc1", "srv1", 1L, "lib1", "item1", "ed1", "v1", "b1", 3L, 2L,
            ) { it != "/missing.mkv" }?.id,
        )
        assertEquals(
            "fb",
            findCompletedCatalogDownload(
                listOf(incomplete, missingFile, fallback),
                "acc1", "srv1", 1L, "lib1", "item1", "ed1", "v1", "b1", 3L, 2L,
            ) { it != "/missing.mkv" }?.id,
        )
        assertNull(
            findCompletedCatalogDownload(
                listOf(incomplete, missingFile),
                "acc1", "srv1", 1L, "lib1", "item1", "ed1", "v1", "b1", 3L, 2L,
            ) { it != "/missing.mkv" },
        )
    }

    @Test fun matchesOrdinaryFileByDownloadIdOrPath() {
        val item = record("file1", path = "/Movies/Demo.mkv")
        val byPath = ResourceRef("/Movies/Demo.mkv", "/Movies/Demo.mkv", "Demo.mkv", false, "video", 1000L)
        val byId = ResourceRef("", "", "Demo.mkv", false, "video", 1000L, downloadId = "file1")
        val dir = ResourceRef("/Movies", "/Movies", "Movies", true, "dir", 0L)

        assertEquals("file1", findCompletedFileDownload(listOf(item), "acc1", "srv1", 1L, byPath) { true }?.id)
        assertEquals("file1", findCompletedFileDownload(listOf(item), "acc1", "srv1", 1L, byId) { true }?.id)
        assertNull(findCompletedFileDownload(listOf(item), "acc1", "srv1", 1L, dir) { true })
        assertNull(findCompletedFileDownload(listOf(item), "acc2", "srv1", 1L, byPath) { true })
    }
}
