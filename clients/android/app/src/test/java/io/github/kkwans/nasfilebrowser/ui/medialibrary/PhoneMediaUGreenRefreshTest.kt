package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.app.ClientModel.UGreenRetry
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.data.MediaAccountScope
import io.github.kkwans.nasfilebrowser.data.MediaFailure
import io.github.kkwans.nasfilebrowser.data.MediaFailureKind
import io.github.kkwans.nasfilebrowser.data.MediaReadResult
import io.github.kkwans.nasfilebrowser.data.MediaSessionScope
import io.github.kkwans.nasfilebrowser.data.UGreenConnection
import io.github.kkwans.nasfilebrowser.data.UGreenFile
import io.github.kkwans.nasfilebrowser.data.UGreenSearchResult
import io.github.kkwans.nasfilebrowser.data.UGreenVideo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneMediaUGreenRefreshTest {
    private val old = UGreenVideo(42L, "", "旧标题", 2020, 0.0, 1, 0L, "", "", 1L, 0, null, null)
    private val other = old.copy(libraryId = 2L)
    private val snapshot = listOf(old, other)
    private val scope = MediaSessionScope(MediaAccountScope("profile", 1L, "account", 1L), "session", 1)
    private val source = UGreenConnection(true, "", 9443, "", 7L)
    private val response = MediaReadResult.Success(scope, UGreenSearchResult(snapshot, emptyList()), null)

    @Test fun playbackRetryRequiresTheSameRequestSourceAndSessionAndLeavesRealFilesAlone() {
        val display = ResourceRef("", "/@ugreen/1/42", "示例", false, "video/mp4", 12)
        val file = UGreenFile(5, "示例", 12, 1000, 4, "", 0)
        val retry = UGreenRetry(4, scope, old.copy(sourceRevision = 7L), file, 200)
        assertTrue(UGreenRetry.isDisplay(display))
        assertTrue(retry.matches(display, 4, scope))
        assertFalse(retry.matches(display, 5, scope))
        assertFalse(retry.matches(display, 4, scope.copy(generation = 2)))
        assertFalse(retry.matches(display.copy(wirePath = "/@ugreen/2/42"), 4, scope))
        assertFalse(retry.copy(video = old).matches(display, 4, scope))
        assertFalse(UGreenRetry.isDisplay(display.copy(path = "/@ugreen/1/42")))
        assertFalse(UGreenRetry.isDisplay(display.copy(wirePath = "/films/1.mp4")))
    }

    @Test fun onlyMatchingExplicitRevisionsAreAcceptedWithoutAnotherConnectionRead() = runBlocking {
        val ok = response.checkedUGreenSource(source, { 7L }) { error("unexpected connection read") }
        assertEquals(response, ok)
        for (revision in listOf(0L, 8L)) {
            val changed = response.checkedUGreenSource(source, { revision }) { error("unexpected connection read") }
            assertEquals(MediaFailureKind.CONFLICT, (changed as MediaReadResult.Failure).error.kind)
        }
    }

    @Test fun legacyReadsRequireTheSameConnectionAndSessionAndPropagateRevocation() = runBlocking {
        val current = MediaReadResult.Success(scope, source, null)
        assertEquals(response, response.checkedUGreenSource(source, { it.revision }) { current })
        for (changed in listOf(current.copy(value = source.copy(revision = 8L)),
            current.copy(value = source.copy(port = 443)), current.copy(scope = scope.copy(generation = 2)))) {
            val rejected = response.checkedUGreenSource(source, { it.revision }) { changed }
            assertEquals(MediaFailureKind.CONFLICT, (rejected as MediaReadResult.Failure).error.kind)
        }
        val revoked = MediaReadResult.Failure(scope, MediaFailure(MediaFailureKind.FORBIDDEN))
        assertEquals(revoked, response.checkedUGreenSource(source, { it.revision }) { revoked })
    }

    @Test fun searchUsesOneServerCursorAndKeepsEveryAuthorizedLibraryAndVideoPair() {
        val tv = old.copy(id = 44, type = 2)
        val sameTitle = other.copy(id = 43)
        val allowed = setOf(1L, 2L)
        val first = UGreenSearchPages().merge(1, UGreenSearchResult(snapshot, listOf(tv), hasMore = true), allowed)
        assertEquals(snapshot, first.movies)
        assertTrue(first.hasMore)
        val last = first.merge(2, UGreenSearchResult(listOf(other, sameTitle), emptyList()), allowed)
        assertEquals(listOf(old, other, sameTitle), last.movies)
        assertEquals(listOf(tv), last.series)
        assertEquals(2, last.page)
        assertFalse(last.hasMore)
        val refreshed = last.merge(1, UGreenSearchResult(snapshot, emptyList()), setOf(2L))
        assertEquals(listOf(other), refreshed.movies)
        assertTrue(refreshed.series.isEmpty())
        assertEquals(1, refreshed.page)
    }

    @Test fun sameLibraryListStillReplacesVideosAndAcceptsEmptySuccess() {
        val fresh = old.copy(name = "新标题")
        assertEquals(listOf(fresh), ugreenPreviewForLibrary(1L, snapshot, listOf(fresh, other), null))
        assertTrue(ugreenPreviewForLibrary(1L, snapshot, emptyList(), null).isEmpty())
    }

    @Test fun transientFailureKeepsOnlyTheAffectedLibrarySnapshot() {
        val offline = MediaFailure(MediaFailureKind.NETWORK)
        assertEquals(listOf(old), ugreenPreviewForLibrary(1L, snapshot, null, offline))
        assertTrue(ugreenPreviewForLibrary(3L, snapshot, null, offline).isEmpty())
    }

    @Test fun revokedOrRemovedLibraryNeverFallsBackToSnapshot() {
        for (kind in listOf(MediaFailureKind.AUTHENTICATION, MediaFailureKind.FORBIDDEN, MediaFailureKind.NOT_FOUND)) {
            assertTrue(ugreenPreviewForLibrary(1L, snapshot, null, MediaFailure(kind)).isEmpty())
        }
    }
}
