package io.github.kkwans.fileway.tv.medialibrary

import io.github.kkwans.nasfilebrowser.data.*
import org.junit.Assert.*
import org.junit.Test

class TvMediaCreditsPolicyTest {
    private val item = MediaItemSummary("work_a", "library_a", MediaItemKind.MOVIE, null, "春天", 7, 1,
        MediaItemSourceState.AVAILABLE, MediaItemMetadataState.AVAILABLE)
    private val actor = MediaCredit("credit_a", "person_a", "李明", "actor", "甲", listOf("甲", "乙"), 0)
    private val director = actor.copy(id = "credit_b", kind = "director", role = "Director", roles = emptyList(),
        position = 1, portraitEndpoint = "/api/media-library/v1/libraries/library_a/items/work_a/artwork/profile")

    @Test
    fun onlyProviderCreditsAndSearchResultsUseThePersonWorksRoute() {
        assertTrue(tvUsesPersonWorks("tmdb_person_32", fromCredit = true))
        assertTrue(tvUsesPersonWorks("service_person_1", fromCredit = false))
        for (id in listOf("person_32", "work_a_tmdb_credit_7_32", "tmdb_person_", "tmdb_person_0", "tmdb_person_32x")) {
            assertFalse(tvUsesPersonWorks(id, fromCredit = true))
        }
    }

    @Test
    fun creditsMergeJobsAndPortraitByIdentityAndKeepNamesakesSeparate() {
        val namesake = actor.copy(id = "credit_c", personId = "person_b")
        val profiles = tvCreditProfiles(listOf(actor, director, actor, namesake))
        assertEquals(listOf("person_a", "person_b"), profiles.map { it.id })
        assertEquals(listOf("演员", "饰 甲", "饰 乙", "导演"), profiles[0].roles)
        assertEquals(director.portraitEndpoint, profiles[0].portraitEndpoint)
        assertNull(profiles[1].portraitEndpoint)
    }

    @Test
    fun creditVerificationRequiresSameLibraryWorkRevisionAndAllSelectedCredits() {
        val person = MediaCatalogPersonRef("library_a", "person_a")
        fun link(summary: MediaItemSummary = item, credits: List<MediaCredit> = listOf(actor, director)) =
            tvVerifiedProfile(person, summary, "work_a", 7, setOf("credit_a", "credit_b"), credits)
        assertEquals(director.portraitEndpoint, link()?.portraitEndpoint)
        assertNull(link(item.copy(libraryId = "library_b")))
        assertNull(link(item.copy(id = "work_b")))
        assertNull(link(item.copy(revision = 8)))
        assertNull(link(credits = listOf(actor)))
        assertNull(link(credits = listOf(actor, director.copy(personId = "person_b"))))
        val other = director.copy(portraitEndpoint = director.portraitEndpoint?.replace("work_a", "work_b"))
        assertNull(link(credits = listOf(actor, other))?.portraitEndpoint)
    }

    @Test
    fun missingRecordDoesNotAssertThatAccessWasDenied() {
        assertEquals("当前账号无权查看这位演职人员的作品。", tvPersonError(MediaFailureKind.FORBIDDEN))
        assertTrue(tvPersonError(MediaFailureKind.NOT_FOUND).orEmpty().contains("或当前账号无法访问"))
        assertNull(tvPersonError(MediaFailureKind.NETWORK))
    }
}
