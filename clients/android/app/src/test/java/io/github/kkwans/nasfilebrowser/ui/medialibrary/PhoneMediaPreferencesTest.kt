package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.data.MediaAccountScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PhoneMediaPreferencesTest {
    @Test fun namesAreStableAndSeparateAccountAndInstanceWithoutContainingEitherId() {
        val scope = MediaAccountScope("instance-opaque", 7, "account-opaque", 42)
        val name = phoneMediaPreferencesName(scope)
        assertEquals(name, phoneMediaPreferencesName(scope.copy()))
        assertNotEquals(name, phoneMediaPreferencesName(scope.copy(profileId = "other")))
        assertNotEquals(name, phoneMediaPreferencesName(scope.copy(sourceRevision = 8)))
        assertNotEquals(name, phoneMediaPreferencesName(scope.copy(accountKey = "other")))
        assertNotEquals(name, phoneMediaPreferencesName(scope.copy(userId = 43)))
        assertFalse(name.contains(scope.profileId))
        assertFalse(name.contains(scope.accountKey))
        assertNotEquals(phoneMediaPreferencesName(MediaAccountScope("ab", 1, "c", 1)),
            phoneMediaPreferencesName(MediaAccountScope("a", 1, "bc", 1)))
    }

    @Test fun oldPartialValuesGetDefaultsAndUnknownFieldsSurviveEditsAndReset() = runBlocking {
        val backing = FakePhoneMediaSharedPreferences()
        backing.edit().putString("home_order", "CONTINUE,FUTURE_SECTION,FEATURED")
            .putString("home_hidden", "FUTURE_HIDDEN,CONTINUE")
            .putBoolean("detail_overview", false).putString("future_field", "keep").commit()
        val store = PhoneMediaPreferences(backing)
        val initial = store.state.value
        assertEquals(PhoneMediaHomeSection.CONTINUE, initial.homeSectionOrder.first())
        assertFalse(initial.showOverview)
        assertTrue(initial.showCredits)
        assertTrue(initial.carouselAutoAdvance)
        assertFalse(initial.isHomeSectionVisible(PhoneMediaHomeSection.CONTINUE))
        assertTrue(store.update { it.moveHomeSection(PhoneMediaHomeSection.FEATURED, -1) })
        assertTrue(store.update { it.copy(carouselAutoAdvance = false) })
        assertFalse(backing.getBoolean("carousel_auto_advance", true))
        assertEquals(2, backing.getInt("schema_version", 0))
        assertTrue(backing.getString("home_order", "")!!.contains("FUTURE_SECTION"))
        assertTrue(store.reset())
        assertEquals(PhoneMediaDisplayPreferences(), store.state.value)
        assertTrue(backing.getBoolean("carousel_auto_advance", false))
        assertTrue(backing.getString("home_hidden", "")!!.contains("FUTURE_HIDDEN"))
        assertTrue(backing.getString("home_order", "")!!.contains("FUTURE_SECTION"))
        assertEquals("keep", backing.getString("future_field", null))
        store.close()
    }

    @Test fun futureVersionAndUnrelatedFieldsAreNotDowngraded() = runBlocking {
        val backing = FakePhoneMediaSharedPreferences()
        backing.edit().putInt("schema_version", 99).putString("future_field", "keep").commit()
        val store = PhoneMediaPreferences(backing)
        assertTrue(store.update { it.copy(showFiles = false) })
        assertTrue(store.reset())
        assertEquals(99, backing.getInt("schema_version", 0))
        assertEquals("keep", backing.getString("future_field", null))
        store.close()
    }

    @Test fun failedCommitRestoresPreviousStateAndRetryAppliesOnlyRequestedChange() = runBlocking {
        val backing = FakePhoneMediaSharedPreferences()
        backing.edit().putBoolean("detail_credits", false).commit()
        val store = PhoneMediaPreferences(backing)
        backing.failNextCommit = true
        assertFalse(store.update { it.copy(showOverview = false) })
        assertTrue(store.state.value.showOverview)
        assertFalse(store.state.value.showCredits)
        assertTrue(store.saveFailed.value)
        assertFalse(backing.contains("detail_overview"))
        assertTrue(store.retry())
        assertFalse(store.state.value.showOverview)
        assertFalse(store.state.value.showCredits)
        assertFalse(store.saveFailed.value)
        store.close()
    }

    @Test fun externalPreferenceChangesAreObservedAndQueuedEditsDoNotOverwriteEachOther() = runBlocking {
        val backing = FakePhoneMediaSharedPreferences()
        val store = PhoneMediaPreferences(backing)
        backing.edit().putBoolean("detail_files", false).commit()
        assertFalse(store.state.value.showFiles)
        listOf(
            async { store.update { it.copy(showOverview = false) } },
            async { store.update { it.copy(showRatings = false) } },
        ).awaitAll().forEach { assertTrue(it) }
        assertFalse(store.state.value.showFiles)
        assertFalse(store.state.value.showOverview)
        assertFalse(store.state.value.showRatings)
        store.close()
        backing.edit().putBoolean("detail_files", true).commit()
        assertFalse(store.state.value.showFiles)
    }

    @Test fun failedRestorationKeepsOldViewAndNextWriteRepairsTheBackingValues() = runBlocking {
        val backing = FakePhoneMediaSharedPreferences()
        val sync = PhoneMediaPreferenceSync()
        val store = PhoneMediaPreferences(backing, sync)
        val secondStore = PhoneMediaPreferences(backing, sync)
        backing.failNextCommit = true
        backing.throwOnFollowingCommit = true
        assertFalse(store.update { it.copy(showOverview = false) })
        assertTrue(store.state.value.showOverview)
        assertTrue(secondStore.state.value.showOverview)
        store.close()
        val reopened = PhoneMediaPreferences(backing, sync)
        assertTrue(reopened.state.value.showOverview)
        // A later external notification must not resurrect the uncommitted value.
        backing.edit().putString("future_field", "keep").commit()
        assertTrue(reopened.state.value.showOverview)
        assertTrue(reopened.update { it.copy(showCredits = false) })
        assertTrue(reopened.state.value.showOverview)
        assertFalse(reopened.state.value.showCredits)
        assertFalse(secondStore.state.value.showCredits)
        assertFalse(backing.contains("detail_overview"))
        assertEquals("keep", backing.getString("future_field", null))
        reopened.close()
        secondStore.close()
    }

    @Test fun anotherSuccessfulEditDoesNotEraseAnEarlierFailureOrItsRetry() = runBlocking {
        val backing = FakePhoneMediaSharedPreferences()
        val store = PhoneMediaPreferences(backing)
        backing.failNextCommit = true
        assertFalse(store.update { it.copy(showOverview = false) })
        assertTrue(store.update { it.copy(showCredits = false) })
        assertTrue(store.saveFailed.value)
        assertTrue(store.retry())
        assertFalse(store.state.value.showOverview)
        assertFalse(store.state.value.showCredits)
        assertFalse(store.saveFailed.value)
        store.close()
    }

    @Test fun allDisplaySettingsSurviveReopeningAndFailedResetCanBeRetried() = runBlocking {
        val backing = FakePhoneMediaSharedPreferences()
        val store = PhoneMediaPreferences(backing)
        val selected = PhoneMediaDisplayPreferences(
            homeSectionOrder = PhoneMediaHomeSection.entries.reversed(),
            hiddenHomeSections = setOf(PhoneMediaHomeSection.FEATURED, PhoneMediaHomeSection.CONTINUE),
            carouselAutoAdvance = false, showCardRatings = false, density = PhoneMediaDensity.COMPACT,
            showOverview = false, showCredits = false, showRatings = false, showTechnical = false,
            showExternalLinks = false, showFiles = false,
        )
        assertTrue(store.update { selected })
        store.close()
        val reopened = PhoneMediaPreferences(backing)
        assertEquals(selected, reopened.state.value)
        backing.failNextCommit = true
        assertFalse(reopened.reset())
        assertEquals(selected, reopened.state.value)
        assertTrue(reopened.retry())
        assertEquals(PhoneMediaDisplayPreferences(), reopened.state.value)
        reopened.close()
    }
}
