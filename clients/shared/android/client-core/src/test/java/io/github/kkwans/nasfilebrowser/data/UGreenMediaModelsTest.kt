package io.github.kkwans.nasfilebrowser.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UGreenMediaModelsTest {
    @Test
    fun videoParserMapsArtworkAndDurationWithoutSourcePath() {
        val row = JSONObject()
            .put("id", 9)
            .put("categoryId", "category")
            .put("name", "Example")
            .put("year", 2024)
            .put("score", 7.5)
            .put("type", 1)
            .put("duration", 7200)
            .put("introduction", "Summary")
            .put("tagline", "Tag")
            .put("libraryId", 3)
            .put("clarity", 4)
            .put("poster", JSONObject().put("id", "poster").put("url", "/api/media-library/v1/ugreen/artwork/poster"))
            .put("backdrop", JSONObject().put("id", "backdrop").put("url", "/api/media-library/v1/ugreen/artwork/backdrop"))
            .put("filePath", "/volume1/private.mkv")
        val video = parseUGreenVideo(row)
        assertEquals(9, video.id)
        assertEquals(7_200_000, video.durationMs)
        assertEquals("poster", video.poster?.id)
        assertFalse(video.toString().contains("/volume1/private.mkv"))
    }

    @Test
    fun presentationUsesChineseRolesAndMovieFileLabels() {
        assertEquals("导演", ugreenRoleLabel("Director"))
        assertEquals("编剧", ugreenRoleLabel("Writing"))
        assertEquals("1080P", ugreenClarityLabel(4))
        val movie = UGreenFile(1, "movie.mkv", 100, 7_200_000, 4, "", 1)
        val episode = movie.copy(clarityShow = "", episode = 2)
        assertEquals("1080P", ugreenFileSubtitle(1, movie))
        assertEquals("1080P · 第 2 集", ugreenFileSubtitle(2, episode))
    }

    @Test
    fun videoSubtitleOmitsMissingMetadata() {
        val video = UGreenVideo(1, "m", "Example", 0, 0.0, 1, 0, "", "", 1, 0, null, null)
        assertEquals("", ugreenVideoSubtitle(video))
        assertEquals("2024 · 绿联评分 7.5 · 1080P", ugreenVideoSubtitle(video.copy(year = 2024, score = 7.5, clarity = 4)))
    }

    @Test
    fun actorPresentationPrefersDepartmentOverCharacterName() {
        val actor = UGreenActor(1, "Tian Yi", "Infant Tietou", "Acting")
        assertEquals("演员", ugreenActorRole(actor))
        assertEquals("导演", ugreenActorRole(actor.copy(role = "Director", department = "Directing")))
        assertEquals("编剧", ugreenActorRole(actor.copy(role = "Writer", department = "")))
    }

    @Test
    fun searchParserSeparatesMoviesAndTv() {
        val movie = JSONObject().put("id", 1).put("categoryId", "m").put("name", "Movie")
            .put("year", 2024).put("score", 7.0).put("type", 1).put("duration", 7200)
            .put("libraryId", 1).put("clarity", 4)
        val row = JSONObject().put("movies", org.json.JSONArray().put(movie))
            .put("tv", org.json.JSONArray())
        val result = parseUGreenSearchResult(row)
        assertEquals(1, result.movies.size)
        assertEquals("Movie", result.movies.first().name)
        assertEquals(0, result.tv.size)
        assertNull(result.revision)
        assertFalse(result.hasMore)
        val next = parseUGreenSearchResult(row.put("revision", 8L).put("hasMore", true))
        assertEquals(8L, next.revision)
        assertTrue(next.hasMore)
    }

    @Test
    fun emptyLibrariesAndVideoPagesStillCarryTheSourceRevision() {
        val row = JSONObject().put("items", org.json.JSONArray())
        assertNull(parseUGreenLibraryPage(row).revision)
        assertNull(parseUGreenVideoPage(row).revision)
        row.put("revision", 9L)
        assertEquals(9L, parseUGreenLibraryPage(row).revision)
        assertEquals(9L, parseUGreenVideoPage(row).revision)
    }

    @Test
    fun resumePositionOnlyAppliesToBoundFile() {
        val video = UGreenVideo(1, "m", "Example", 2024, 7.5, 2, 0, "", "", 1, 4, null, null)
        val first = UGreenFile(1, "first.mkv", 100, 1000, 4, "", 1)
        val second = first.copy(id = 2, name = "second.mkv", episode = 2)
        val detail = UGreenDetail(video, emptyList(), listOf(first, second), 12_000, progressFileId = 2)
        assertEquals(12_000, ugreenResumeMs(detail, second))
        assertEquals(0, ugreenResumeMs(detail, first))
        assertEquals(8_000, ugreenResumeMs(detail.copy(files = listOf(first), progressFileId = 0, progressMs = 8_000), first))
    }

    @Test
    fun detailParserKeepsFilesAndProgress() {
        val row = JSONObject()
            .put("video", JSONObject().put("id", 9).put("categoryId", "category").put("name", "Example")
                .put("year", 2024).put("score", 7.5).put("type", 1).put("duration", 7200)
                .put("libraryId", 3).put("clarity", 4))
            .put("actors", org.json.JSONArray().put(JSONObject().put("id", 1).put("name", "Actor")
                .put("avatar", JSONObject().put("id", "avatar").put("url", "/api/media-library/v1/ugreen/artwork/avatar"))))
            .put("files", org.json.JSONArray().put(JSONObject().put("id", 4).put("name", "Example.mkv")
                .put("size", 1234).put("duration", 7200).put("clarity", 4).put("episode", 1)))
            .put("progressMs", 120_000)
            .put("progressFileId", 4)
        val detail = parseUGreenDetail(row)
        assertNull(detail.revision)
        assertEquals(7L, parseUGreenDetail(row.put("revision", 7L)).revision)
        assertEquals(1, detail.files.size)
        assertEquals("avatar", detail.actors.first().avatar?.id)
        assertEquals(4, detail.files.first().id)
        assertEquals(120_000, detail.progressMs)
        assertEquals(4L, detail.progressFileId)
        assertNull(detail.video.poster)
    }
}
