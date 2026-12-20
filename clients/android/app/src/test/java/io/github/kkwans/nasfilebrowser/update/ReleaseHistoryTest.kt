package io.github.kkwans.nasfilebrowser.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.Instant

class ReleaseHistoryTest {
    private fun release(version: String, preview: Boolean = false) = AppRelease(
        "android-${if (preview) "preview-" else ""}$version", version, "Notes for $version", preview, emptyList(),
    )

    @Test fun currentAndHistoricalNotesDoNotRequireAnInstallableAsset() {
        val old = release("0.9.9")
        val current = release("0.10.0")
        val preview = release("0.10.0", preview = true)
        val records = listOf(old, preview, current, old)
        val reading = ReleaseReading(records, "0.10.0", null, null)
        assertEquals(listOf(current, preview, old), reading.records)
        assertEquals(current, reading.selected)
        assertEquals(preview, reading.previous)
        assertEquals(preview, ReleaseReading(records, "0.10.0-preview", null, null).selected)
        assertNull(ReleaseReading(records, "0.10.0-preview-r2", null, null).selected)
        val next = release("0.11.0")
        assertEquals(next, ReleaseReading(records, "0.10.0", next, null).selected)
        val pinned = ReleaseReading(records, "0.10.0", next, old.tag)
        assertEquals(old, pinned.selected)
        assertNull(pinned.previous)
        assertEquals(old, ReleaseReading(records, "0.10.0", null, old.tag).selected)
        assertEquals(listOf(current, preview), UpdatePolicy.history(records, "0.9.9", current))
    }

    @Test fun unpublishedBuildNeverUsesAnotherVersionOrAMisnumberedReleaseAsItsBody() {
        val old = release("1.9.11")
        val records = listOf(release("1.10.0"), old)
        val local = ReleaseReading(records, "1.9.12", null, null)
        assertTrue(local.localCandidate)
        assertNull(local.installed)
        assertNull(local.selected)
        assertEquals(old, ReleaseReading(records, "1.9.12", null, old.tag).selected)
        assertFalse(ReleaseReading(emptyList(), "1.9.12", null, null).localCandidate)
        val empty = old.copy(notes = "")
        assertEquals("", ReleaseReading(listOf(empty), "1.9.11", null, null).selected?.notes)
    }

    @Test fun publicationTimeOrdersSameDayRecordsAndUndatedMisnumberedBuildUsesItsRealSlot() {
        val before = release("1.9.9")
        val misnumbered = release("1.10.0")
        val after = release("1.9.10")
        val latest = release("1.9.25")
        val undated = listOf(misnumbered, before, latest, after)
        val expected = listOf(latest, after, misnumbered, before)
        assertEquals(expected, UpdatePolicy.records(undated))
        assertEquals(listOf(after, misnumbered), UpdatePolicy.history(undated, "1.9.9", after))
        val reading = ReleaseReading(undated, "1.9.25", null, misnumbered.tag)
        assertEquals(before, reading.previous)
        val morning = latest.copy(publishedAt = Instant.parse("2026-12-01T08:00:00Z"))
        val evening = after.copy(publishedAt = Instant.parse("2026-12-01T17:00:00Z"))
        assertEquals(listOf(evening, morning, misnumbered, before),
            UpdatePolicy.records(listOf(morning, before, evening, misnumbered)))
    }

    @Test fun readOnlyCatalogCannotConfirmCurrentOrSupplyChoicesAndRetryIsLive() = runBlocking {
        var snapshot = ReleaseCatalog.notesOnly(listOf(release("0.8.0")), "stale", stale = true)
        val history = ReleaseHistory(this, { emptyList() }, { snapshot })
        assertEquals("stale", runCatching { history.checkCatalog() }.exceptionOrNull()?.message)
        assertTrue(history.state.value.cached)
        assertEquals("stale", history.state.value.message)
        snapshot = ReleaseCatalog.notesOnly(listOf(release("0.8.1")), "incomplete")
        assertEquals("incomplete", runCatching { history.checkCatalog() }.exceptionOrNull()?.message)
        assertFalse(history.state.value.cached)
        assertEquals(listOf("0.8.1", "0.8.0"), history.state.value.releases.map { it.version })
        snapshot = ReleaseCatalog(listOf(release("0.8.2")), complete = true)
        assertEquals(snapshot, history.checkCatalog())
        assertNull(history.state.value.message)
    }

    @Test fun concurrentCheckUsesOnlyLiveResultsAndFailedRetryRetainsEarlierNotes() = runBlocking {
        val cached = release("0.9.0")
        val newer = release("0.9.1")
        val started = CompletableDeferred<Unit>()
        val live = CompletableDeferred<ReleaseCatalog>()
        var requests = 0
        val history = ReleaseHistory(this, { listOf(cached) }) {
            if (++requests > 1) throw IOException("offline")
            started.complete(Unit)
            live.await()
        }
        history.load()
        started.await()
        assertTrue(history.state.value.loading)
        assertTrue(history.state.value.cached)
        assertEquals(listOf(cached), history.state.value.releases)
        val check = async(start = CoroutineStart.UNDISPATCHED) { history.checkCatalog() }
        history.load(force = true)
        live.complete(ReleaseCatalog(listOf(newer), complete = true))
        assertEquals(listOf(newer), check.await().releases)
        assertEquals(1, requests)
        assertFalse(history.state.value.cached)
        assertEquals(listOf(newer, cached), history.state.value.releases)
        assertTrue(runCatching { history.checkCatalog() }.exceptionOrNull() is IOException)
        assertTrue(history.state.value.cached)
        assertFalse(history.state.value.loading)
        assertNotNull(history.state.value.message)
        assertEquals(listOf(newer, cached), history.state.value.releases)
    }

    @Test fun offlineWithoutCacheAndCorruptCacheCanRecoverWithALiveRetry() = runBlocking {
        val current = release("0.8.0")
        var online = false
        val history = ReleaseHistory(this, { CachedReleaseCatalog("test", "invalid").readRecords() }) {
            if (!online) throw IOException("offline")
            ReleaseCatalog(listOf(current), complete = true)
        }
        assertTrue(runCatching { history.checkCatalog() }.isFailure)
        assertTrue(history.state.value.releases.isEmpty())
        assertFalse(history.state.value.cached)
        assertNotNull(history.state.value.message)
        online = true
        history.checkCatalog()
        assertNull(history.state.value.message)
        assertEquals(listOf(current), history.state.value.releases)
    }
}
