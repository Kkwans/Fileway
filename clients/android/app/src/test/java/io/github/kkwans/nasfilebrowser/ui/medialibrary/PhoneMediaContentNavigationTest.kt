package io.github.kkwans.nasfilebrowser.ui.medialibrary

import org.junit.Assert.*
import org.junit.Test

class PhoneMediaContentNavigationTest {
    @Test fun libraryDetailReturnsToRootInOnePop() {
        val root = PhoneMediaContentNavigation()
        val detail = root.push(PhoneMediaDestination.Detail("library", "movie"))
        assertEquals(root, detail.pop())
        assertNull(detail.pop().detail)
    }

    @Test fun searchPersonAndNestedDetailsRetainEveryOrigin() {
        val search = PhoneMediaContentNavigation().push(PhoneMediaDestination.Search("洛基", "洛基"))
        val work = search.push(PhoneMediaDestination.Detail("library", "series", "season-2"))
        val credits = work.push(PhoneMediaDestination.Credits)
        val person = credits.push(PhoneMediaDestination.Person("library", "actor", "演员"))
        val related = person.push(PhoneMediaDestination.Detail("library", "related"))
        assertEquals(person, related.pop())
        assertEquals(credits, related.pop().pop())
        assertEquals(work, related.pop().pop().pop())
        assertEquals("season-2", related.pop().detail?.seasonId)
        assertEquals(search, work.pop())
        assertEquals("洛基", work.pop().search?.submittedQuery)
    }

    @Test fun episodeAndMatchingReturnToTheSelectedSeason() {
        val series = PhoneMediaContentNavigation().push(PhoneMediaDestination.Detail("library", "series"))
            .updateSeason("library", "series", "season-2")
        assertEquals(series, series.push(PhoneMediaDestination.Detail("library", "episode-4")).pop())
        assertEquals(series, series.push(PhoneMediaDestination.Match("library", "series")).pop())
        assertEquals(series, series.push(PhoneMediaDestination.Detail("library", "series")))
    }

    @Test fun savedArgumentsRoundTripWithoutFlatteningSpecialCharacters() {
        val stack = PhoneMediaContentNavigation().push(PhoneMediaDestination.Search("洛基 / Loki", "洛基", MediaSearchMode.PEOPLE))
            .push(PhoneMediaDestination.Person("library", "person", "中文 / English"))
            .push(PhoneMediaDestination.Detail("library", "series", "season-2"))
            .push(PhoneMediaDestination.Credits)
            .push(PhoneMediaDestination.Match("library", "series"))
        assertEquals(stack, PhoneMediaContentNavigation.restore(stack.save()))
        assertNull(PhoneMediaContentNavigation.restore(listOf("unknown-version")))
        assertNull(PhoneMediaContentNavigation.restore(listOf("1", "broken")))
    }

    @Test fun closingSearchPreservesItsOriginAndOtherScopes() {
        val origin = PhoneMediaContentNavigation().push(PhoneMediaDestination.Detail("library", "movie"))
        val stack = origin.push(PhoneMediaDestination.Search())
            .updateSearch { it.copy(query = "洛基", submittedQuery = "洛基", mode = MediaSearchMode.COLLECTIONS) }
            .push(PhoneMediaDestination.Collection("library", "collection", "系列"))
        assertEquals(origin, stack.closeSearch())
        assertEquals("洛基", stack.pop().search?.query)
        assertEquals(origin, origin.updateSeason("other-library", "movie", "wrong-season"))
    }

    @Test fun restoredArgumentsCannotCrossAccountsOrChangedSources() {
        val stack = PhoneMediaContentNavigation(accountScope = "profile/source-1/account-a")
            .push(PhoneMediaDestination.Detail("library", "private-work"))
        assertEquals(stack, PhoneMediaContentNavigation.restore(stack.save(), stack.accountScope))
        assertNull(PhoneMediaContentNavigation.restore(stack.save(), "profile/source-1/account-b"))
        assertNull(PhoneMediaContentNavigation.restore(stack.save(), "profile/source-2/account-a"))
    }
}
