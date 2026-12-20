package io.github.kkwans.nasfilebrowser.player

import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheSpan
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackCacheWindowTest {
    @Test fun activeForegroundTailIsNotDownloadedTwice() {
        val request = ForegroundRequest()
        val reader = Any()
        val size = 915496L
        val cursor = 149504L
        request.started(reader, 0L, size)
        assertEquals(size, request.nextMissing(cursor, size))
        assertEquals(0L, request.beforeRequest(cursor, size - cursor))
        request.ended(reader)
        assertEquals(cursor, request.nextMissing(cursor, size))
        assertEquals(size, request.nextMissing(size, size))
    }

    @Test fun boundedLongReadsAllowForwardWorkAndProtectTheNextOrigin() {
        val request = ForegroundRequest()
        val reader = Any()
        val origin = 6L * 1024 * 1024 * 1024
        val part = 2L * 1024 * 1024
        val end = origin + part * 16
        request.started(reader, origin, part)
        assertEquals(origin + part, request.nextMissing(origin + 1, end))
        assertEquals(part, request.beforeRequest(origin + part, part))
        assertEquals(100L, request.beforeRequest(origin - 100, part))
        assertEquals(end, request.nextMissing(end, end))
        request.reset()
        val replacement = Any()
        request.started(replacement, 0, part)
        request.ended(reader)
        assertEquals(part, request.nextMissing(512, end))
        request.ended(replacement)
        assertEquals(512L, request.nextMissing(512, end))
    }

    @Test fun unboundedFallbackIsProtectedOnlyUntilCloseOrSeek() {
        val request = ForegroundRequest()
        val source = Any()
        request.started(source, 10, -1)
        assertEquals(500L, request.nextMissing(42, 500))
        request.ended(source)
        assertEquals(42L, request.nextMissing(42, 500))
        request.started(source, 10, -1)
        request.reset()
        assertEquals(42L, request.nextMissing(42, 500))
    }

    @Test fun onlyAnInQueueSeekWithSequentialInputKeepsTheWriter() {
        val queue = 1000L until 5000L
        assertTrue(canContinuePrefetch(4000L, queue, 4096L, 4096L, false, false))
        assertFalse(canContinuePrefetch(999L, queue, 4096L, 4096L, false, false))
        assertFalse(canContinuePrefetch(5000L, queue, 4096L, 4096L, false, false))
        assertFalse(canContinuePrefetch(60000L, queue, 4096L, 4096L, false, false))
        assertFalse(canContinuePrefetch(4000L, queue, 99999L, 4096L, false, false))
        assertFalse(canContinuePrefetch(4000L, queue, 4096L, 4096L, true, false))
        assertFalse(canContinuePrefetch(4000L, queue, 4096L, 4096L, false, true))
        assertFalse(canContinuePrefetch(4000L, null, 4096L, 4096L, false, false))
    }

    private val key = "active:file"
    private var evictor = PlaybackCacheEvictor(16, trimForNextWriteOnly = true)
    private val removed = mutableListOf<Long>()
    private val cache = Proxy.newProxyInstance(Cache::class.java.classLoader, arrayOf(Cache::class.java)) { proxy, method, args ->
        check(method.name == "removeSpan")
        val span = args[0] as CacheSpan
        removed += span.position
        evictor.onSpanRemoved(proxy as Cache, span)
    } as Cache

    private fun fill() {
        evictor.activate(cache, "active:")
        for (position in 4L..16L step 4) evictor.onSpanAdded(cache, CacheSpan(key, position, 4))
    }

    @Test fun diskReserveLimitsEachPassWithoutShrinkingTheConfiguredCache() {
        val mib = 1_048_576L
        val used = 600 * mib
        evictor = PlaybackCacheEvictor(2048 * mib, trimForNextWriteOnly = true)
        evictor.activate(cache, "active:")
        evictor.onSpanAdded(cache, CacheSpan(key, 0, used))
        evictor.nativeWindow(cache, key, used, used, 2048 * mib, listOf(0L until used))
        for (free in listOf(96L, 128L)) {
            assertFalse(evictor.updateWriteBudget(cache, free * mib, 128 * mib))
            assertFalse(evictor.canProbe(cache, key))
            assertEquals(0L, evictor.beginWrite(cache, key, used, 32 * mib))
        }
        assertTrue(evictor.updateWriteBudget(cache, 129 * mib, 128 * mib))
        val half = mib / 2
        assertEquals(half, evictor.beginWrite(cache, key, used, half, allowEviction = false))
        evictor.onSpanAdded(cache, CacheSpan(key, used, half))
        evictor.endWrite(cache)
        assertEquals(half, evictor.beginWrite(cache, key, used + half, 32 * mib))
        evictor.onSpanAdded(cache, CacheSpan(key, used + half, half))
        evictor.endWrite(cache)
        assertTrue(evictor.storageBlocked(cache))
        assertFalse(evictor.canProbe(cache, key))
        assertEquals(0L, evictor.beginWrite(cache, key, used + mib, mib))
        assertTrue(evictor.updateWriteBudget(cache, 160 * mib, 128 * mib))
        assertEquals(32 * mib, evictor.beginWrite(cache, key, used + mib, 32 * mib))
        assertTrue(removed.isEmpty())
    }

    @Test fun shrinkingRequiresDrainedWriterAndUsesOnlyCommittedBytes() {
        val mib = 1_048_576L
        val used = 600 * mib
        evictor = PlaybackCacheEvictor(1024 * mib, trimForNextWriteOnly = true)
        evictor.activate(cache, "active:")
        evictor.onSpanAdded(cache, CacheSpan(key, 0, used))
        evictor.nativeWindow(cache, key, 0, used, 1024 * mib)
        assertEquals(2 * mib, evictor.beginWrite(cache, key, used, 2 * mib))
        assertTrue(runCatching { evictor.resize(cache, 601 * mib) }.isFailure)
        evictor.endWrite(cache)
        assertFalse(evictor.updateWriteBudget(cache, 96 * mib, 128 * mib))
        evictor.resize(cache, 1024 * mib)
        evictor.resize(cache, 2048 * mib)
        evictor.resize(cache, 601 * mib)
        assertTrue(removed.isEmpty())
        evictor.resize(cache, 599 * mib)
        assertEquals(listOf(0L), removed)
    }

    @Test fun lowDiskAndUnconfirmedRetirementNeverPermitEviction() {
        evictor.activate(cache, "active:")
        val retained = CacheSpan("other:file", 0, 8)
        evictor.onSpanAdded(cache, retained)
        evictor.onSpanAdded(cache, CacheSpan(key, 8, 8))
        evictor.retainedPrefixes(cache, mapOf("other:" to 100L))
        evictor.nativeWindow(cache, key, 16, 16, 32, listOf(8L until 16L))
        assertFalse(evictor.updateWriteBudget(cache, 96, 128))
        assertEquals(0L, evictor.beginWrite(cache, key, 16, 8))
        evictor.retainedPrefixes(cache, emptyMap())
        evictor.nativeWindow(cache, key, 8, 16, 32, listOf(8L until 16L))
        assertTrue(evictor.updateWriteBudget(cache, 160, 128))
        assertEquals(0L, evictor.beginWrite(cache, key, 16, 8))
        assertTrue(removed.isEmpty())
        evictor.onSpanRemoved(cache, retained)
        assertEquals(8L, evictor.beginWrite(cache, key, 16, 8))
        assertTrue(removed.isEmpty())
    }

    @Test fun oldestDrainedMoviePrecedesPlayedHistoryAndHonoursPinsAndSlack() {
        evictor.activate(cache, "active:")
        evictor.onSpanAdded(cache, CacheSpan("z:file", 30, 4))
        evictor.onSpanAdded(cache, CacheSpan("z:file", 34, 4))
        evictor.onSpanAdded(cache, CacheSpan("a:file", 10, 4))
        evictor.retainedPrefixes(cache, mapOf("a:" to 200L, "z:" to 100L))
        evictor.nativeWindow(cache, key, 4, 4, 20, listOf(0L until 4))
        assertEquals(4L, evictor.beginWrite(cache, key, 4, 8))
        evictor.endWrite(cache)
        evictor.onSpanAdded(cache, CacheSpan(key, 0, 4))
        evictor.pin(cache, Any(), "z:file", 31, 1)
        assertEquals(4L, evictor.beginWrite(cache, key, 4, 8))
        assertTrue(removed.isEmpty())
        evictor.onStartFile(cache, key, 4, 4)
        assertEquals(listOf(34L), removed)
    }

    @Test fun fullRetainedCacheMakesRoomForFirstForegroundHoleButNeverCurrentHistory() {
        evictor.activate(cache, "active:")
        evictor.onSpanAdded(cache, CacheSpan("old:file", 40, 16))
        evictor.retainedPrefixes(cache, mapOf("old:" to 1L))
        evictor.nativeWindow(cache, key, 0, 8, 24)
        assertEquals(16L, evictor.beginWrite(cache, key, 0, 16, allowEviction = false))
        evictor.onStartFile(cache, key, 0, 16)
        evictor.onSpanAdded(cache, CacheSpan(key, 0, 16))
        evictor.endWrite(cache)
        evictor.nativeWindow(cache, key, 16, 16, 32, listOf(0L until 16))
        assertEquals(0L, evictor.beginWrite(cache, key, 16, 4, allowEviction = false))
        assertEquals(listOf(40L), removed)
    }

    @Test fun probeAbortedWriteLatePinAndReopenCannotDiscardRetainedContent() {
        evictor.activate(cache, "active:")
        evictor.onSpanAdded(cache, CacheSpan("old:video", 0, 16))
        evictor.retainedPrefixes(cache, mapOf("old:" to 1L))
        evictor.hlsWindow(cache, 0, 0, mapOf(key to CachedPlaybackRange(0, 100)), emptySet())
        assertTrue(evictor.canProbe(cache, key))
        assertEquals(4L, evictor.beginWrite(cache, key, 0, 4))
        evictor.endWrite(cache)
        val reader = Any()
        var current = true
        for (step in 0..2) {
            assertEquals(4L, evictor.beginWrite(cache, key, 0, 4) { current })
            when (step) {
                0 -> current = false
                1 -> evictor.pin(cache, reader, "old:video", 1, 1)
                2 -> evictor.protectPrefix(cache, "old:")
            }
            assertTrue(runCatching { evictor.onStartFile(cache, key, 0, 4) }.exceptionOrNull() is PlaybackCacheFull)
            evictor.endWrite(cache)
            current = true
            evictor.unpin(cache, reader)
        }
        assertFalse(evictor.canProbe(cache, key))
        evictor.activate(cache, "old:")
        evictor.retainedPrefixes(cache, mapOf("old:" to 1L))
        evictor.nativeWindow(cache, "old:video", 0, 16, 32)
        assertEquals(0L, evictor.beginWrite(cache, "old:video", 16, 4))
        assertTrue(removed.isEmpty())
    }

    @Test fun foreverIsIndependentOfExitAndLegacyMinuteChangesRestoreFiniteRetention() {
        val defaults = PlaybackCacheRetention(2, 30)
        assertEquals(120000L, defaults.rewindMs)
        val forever = defaults.updated(null, null, true).updated(null, 0, null)
        assertEquals(Long.MAX_VALUE, forever.rewindMs)
        assertEquals(0, forever.exitMinutes)
        assertEquals(2, forever.updated(null, null, false).rewindMinutes)
        for (minutes in 0..30) {
            assertEquals(minutes * 60000L, forever.updated(minutes, null, null).rewindMs)
        }
        assertTrue(runCatching { forever.updated(31, null, null) }.isFailure)
        assertTrue(runCatching { forever.updated(-1, null, null) }.isFailure)
    }

    @Test fun exhaustedWindowReclaimsOnlyOneOldestUnpinnedFragment() {
        fill()
        evictor.nativeWindow(cache, key, 16, 20, 36, listOf(4L until 20))
        evictor.pin(cache, Any(), key, 4, 1)
        assertEquals(4L, evictor.beginWrite(cache, key, 20, 16))
        assertTrue(removed.isEmpty())
        evictor.onStartFile(cache, key, 20, 4)
        assertEquals(listOf(8L), removed)
    }

    @Test fun foregroundOnlyUsesSlackAndStaleWritesNeverEvict() {
        evictor.activate(cache, "active:")
        evictor.onSpanAdded(cache, CacheSpan(key, 0, 12))
        evictor.nativeWindow(cache, key, 12, 20, 36, listOf(0L until 12))
        assertEquals(4L, evictor.beginWrite(cache, key, 12, 8, allowEviction = false))
        evictor.onSpanAdded(cache, CacheSpan(key, 12, 4))
        evictor.endWrite(cache)
        assertEquals(0L, evictor.beginWrite(cache, key, 20, 8, allowEviction = false))
        assertEquals(0L, evictor.beginWrite(cache, key, 16, 4))
        assertTrue(removed.isEmpty())
        assertEquals(8L, evictor.beginWrite(cache, key, 20, 8))
        evictor.onStartFile(cache, key, 20, 8)
        assertEquals(listOf(0L), removed)
    }

    @Test fun elapsedTimeAndOversizedRequestsDoNotDisplaceHistoryWhileSpaceRemains() {
        evictor.activate(cache, "active:")
        evictor.onSpanAdded(cache, CacheSpan(key, 0, 12))
        evictor.nativeWindow(cache, key, 12, 12, 28, listOf(0L until 12))
        assertEquals(4L, evictor.beginWrite(cache, key, 12, 16))
        assertTrue(removed.isEmpty())
    }

    @Test fun hlsProbesCannotEvictAndPermanentInitializationSurvivesPressure() {
        val init = "active:init"
        val next = "active:next"
        evictor.activate(cache, "active:")
        evictor.onSpanAdded(cache, CacheSpan(init, 0, 4))
        evictor.onSpanAdded(cache, CacheSpan(key, 4, 12))
        val segments = mapOf(key to CachedPlaybackRange(0, 100), next to CachedPlaybackRange(100, 200))
        evictor.hlsWindow(cache, 0, 0, segments, setOf(init))
        assertFalse(evictor.canProbe(cache, next))
        evictor.hlsWindow(cache, 0, 100, segments, setOf(init))
        assertFalse(evictor.canProbe(cache, next))
        evictor.hlsWindow(cache, 100, 100, segments, setOf(init), listOf(CachedPlaybackRange(1, 100)))
        assertFalse(evictor.canProbe(cache, next))
        evictor.hlsWindow(cache, 99, 100, segments, setOf(init), listOf(CachedPlaybackRange(0, 100)))
        assertFalse(evictor.canProbe(cache, next))
        evictor.hlsWindow(cache, 100, 100, segments, setOf(init), listOf(CachedPlaybackRange(0, 100)))
        assertFalse(evictor.canProbe(cache, key))
        assertEquals(0L, evictor.beginWrite(cache, key, 0, 4))
        assertTrue(evictor.canProbe(cache, next))
        assertTrue(removed.isEmpty())
        assertEquals(12L, evictor.beginWrite(cache, next, 0, 16))
        evictor.onStartFile(cache, next, 0, 12)
        assertEquals(listOf(4L), removed)
    }

    @Test fun mobileShortRewindMakesRoomForTheMissingHeadOnly() {
        evictor = PlaybackCacheEvictor(16)
        fill()
        evictor.nativeWindow(cache, key, 0, 3, 19)
        assertEquals(1L, evictor.beginWrite(cache, key, 3, 1))
        assertEquals(listOf(16L), removed)
    }

    @Test fun pinnedTailWaitsForReleaseAndFullUnreadWindowStaysIntact() {
        fill()
        evictor.nativeWindow(cache, key, 0, 3, 19)
        val token = Any()
        evictor.pin(cache, token, key, 16, 1)
        assertEquals(0L, evictor.beginWrite(cache, key, 3, 1))
        evictor.unpin(cache, token)
        assertEquals(0L, evictor.beginWrite(cache, key, 3, 1))
        evictor.nativeWindow(cache, key, 0, 4, 20)
        assertEquals(0L, evictor.beginWrite(cache, key, 20, 1))
        assertEquals(emptyList<Long>(), removed)
    }

    @Test fun mobileStillAllowsBestEffortRewindWhenFull() {
        evictor = PlaybackCacheEvictor(16)
        fill()
        evictor.nativeWindow(cache, key, 0, 20, 36)
        assertEquals(4L, evictor.beginWrite(cache, key, 20, 4))
        assertEquals(listOf(4L), removed)
    }

    @Test fun twentyGiBMovieRollsThroughTenGiBInOneGiBFragmentsForBothRewindSettings() {
        val gib = 1L shl 30
        for (minutes in listOf(2, 5)) {
            removed.clear()
            evictor = PlaybackCacheEvictor(10 * gib, true)
            evictor.activate(cache, "active:")
            repeat(10) { evictor.onSpanAdded(cache, CacheSpan(key, it * gib, gib)) }
            // Synthetic exact index with one GiB per minute.
            val rewind = PlaybackCacheRetention(minutes, 0).rewindMs * gib / 60_000
            repeat(10) { step ->
                val position = step * gib + rewind
                val next = (step + 10) * gib
                val end = minOf(position + 10 * gib, 20 * gib)
                evictor.nativeWindow(cache, key, position - rewind, position, end, listOf(0L until position))
                assertEquals(0L, evictor.beginWrite(cache, key, next, 2 * gib))
                val advanced = position + gib
                evictor.nativeWindow(cache, key, advanced - rewind, advanced, end, listOf(0L until advanced))
                assertEquals(step, removed.size)
                assertEquals(gib, evictor.beginWrite(cache, key, next, 2 * gib))
                evictor.onStartFile(cache, key, next, gib)
                assertEquals(step * gib, removed.last())
                evictor.onSpanAdded(cache, CacheSpan(key, next, gib))
                evictor.endWrite(cache)
            }
            assertEquals(10, removed.size)
            assertEquals(0L, evictor.beginWrite(cache, key, 20 * gib, gib))
        }
    }

    @Test fun skippedAndPartiallyPlayedFragmentsNeverQualifyEvenAfterAJump() {
        fill()
        val watched = listOf(4L until 7, 9L until 16, 16L until 20)
        evictor.nativeWindow(cache, key, 20, 20, 36) // no reliable index
        assertEquals(0L, evictor.beginWrite(cache, key, 20, 4))
        evictor.nativeWindow(cache, key, 0, 20, 36, watched) // permanent
        assertEquals(0L, evictor.beginWrite(cache, key, 20, 4))
        evictor.nativeWindow(cache, key, 15, 20, 36, watched)
        assertEquals(0L, evictor.beginWrite(cache, key, 20, 4))
        evictor.nativeWindow(cache, key, 16, 20, 36, watched)
        evictor.invalidatePlayed(cache)
        assertEquals(0L, evictor.beginWrite(cache, key, 20, 4))
        evictor.nativeWindow(cache, key, 16, 20, 36, watched)
        assertEquals(4L, evictor.beginWrite(cache, key, 20, 4))
        evictor.onStartFile(cache, key, 20, 4)
        assertEquals(listOf(12L), removed)
    }

    @Test fun filePinAndExplicitResizeAreIndependentOfPlaybackHistory() {
        val file = java.io.File("reader")
        val token = Any()
        evictor.activate(cache, "active:")
        evictor.onSpanAdded(cache, CacheSpan(key, 0, 8, 0, file))
        evictor.onSpanAdded(cache, CacheSpan(key, 8, 8))
        evictor.pinFile(cache, token, file.absolutePath)
        evictor.nativeWindow(cache, key, 8, 8, 24, listOf(0L until 8))
        assertEquals(0L, evictor.beginWrite(cache, key, 16, 8))
        evictor.resize(cache, 8)
        assertEquals(listOf(8L), removed)
        evictor.unpinFile(cache, token)
        assertEquals(listOf(8L), removed)
        assertEquals(8L, evictor.beginWrite(cache, key, 8, 8))
        evictor.onStartFile(cache, key, 8, 8)
        assertEquals(listOf(8L, 0L), removed)
    }

    @Test fun failedOpenChangedWindowAndLateReaderKeepPlayedHistory() {
        fill()
        val token = Any()
        for (step in 0..3) {
            evictor.nativeWindow(cache, key, 16, 20, 36, listOf(4L until 20))
            var valid = true
            assertEquals(4L, evictor.beginWrite(cache, key, 20, 8) { valid })
            when (step) {
                0 -> Unit // HTTP failed before file open
                1 -> valid = false
                2 -> evictor.invalidatePlayed(cache)
                3 -> evictor.pin(cache, token, key, 4, 1)
            }
            if (step != 0) assertTrue(runCatching {
                evictor.onStartFile(cache, key, 20, 4)
            }.exceptionOrNull() is PlaybackCacheFull)
            evictor.endWrite(cache)
            evictor.unpin(cache, token)
        }
        assertTrue(removed.isEmpty())
    }

    @Test fun shrinkWaitsForDrainedAndUnpinnedMoviesBeforeTouchingCurrentHistory() {
        evictor.activate(cache, "active:")
        evictor.onSpanAdded(cache, CacheSpan(key, 0, 4))
        evictor.nativeWindow(cache, key, 4, 4, 20, listOf(0L until 4))
        evictor.onSpanAdded(cache, CacheSpan("a:file", 10, 4))
        evictor.onSpanAdded(cache, CacheSpan("z:file", 20, 4))
        evictor.onSpanAdded(cache, CacheSpan("busy:file", 30, 4))
        val token = Any()
        evictor.pin(cache, token, "busy:file", 31, 1)
        evictor.retainedPrefixes(cache, mapOf("a:" to 200L, "z:" to 100L))
        evictor.resize(cache, 4)
        assertEquals(listOf(20L, 10L), removed)
        evictor.retainedPrefixes(cache, mapOf("busy:" to 300L))
        assertEquals(listOf(20L, 10L), removed)
        evictor.unpin(cache, token)
        assertEquals(listOf(20L, 10L, 30L), removed)
    }

    @Test fun interruptedShrinkResumesOnlyAfterStartupSweepAndWaitsForExitEvidence() {
        val mib = 1L shl 20
        evictor = PlaybackCacheEvictor(500 * mib, true)
        repeat(6) { evictor.onSpanAdded(cache, CacheSpan("old:file", it * 100 * mib, 100 * mib)) }
        evictor.retainedPrefixes(cache, emptyMap())
        evictor.resumePendingShrink(cache)
        assertTrue(removed.isEmpty())
        evictor.retainedPrefixes(cache, mapOf("old:" to 100L))
        assertEquals(listOf(0L), removed)
        evictor.activate(cache, "active:")
        evictor.nativeWindow(cache, key, 0, 0, 500 * mib)
        assertEquals(mib, evictor.beginWrite(cache, key, 0, mib))
        evictor.onStartFile(cache, key, 0, mib)
        assertEquals(listOf(0L, 100 * mib), removed)
    }

    @Test fun stoppedMovieOnlyYieldsAfterBothDeactivationAndReaderDrain() {
        evictor.activate(cache, "active:")
        evictor.onSpanAdded(cache, CacheSpan(key, 0, 16))
        evictor.resize(cache, 8)
        evictor.deactivate(cache, "active:")
        assertTrue(removed.isEmpty())
        evictor.retainedPrefixes(cache, mapOf("active:" to 1L))
        assertEquals(listOf(0L), removed)
        evictor.activate(cache, "new:")
        evictor.deactivate(cache, "active:")
        assertEquals(4L, evictor.beginWrite(cache, "new:file", 0, 4))
    }

    @Test fun historyTracksContinuousSourceTimeAndNeverBridgesSeekPauseOrClockGaps() {
        val history = PlayedHistory()
        fun sample(at: Long, time: Long, generation: Long = 0, playing: Boolean = true) =
            history.sample(at, time, 2f, playing, generation)
        sample(0, 0, playing = false)
        sample(60_000, 100)
        sample(62_000, 1100)
        sample(63_000, 1600)
        history.discontinuity()
        sample(63_500, 1900)
        sample(64_000, 2150)
        sample(64_500, 2400, 1)
        sample(80_000, 2450, 1)
        sample(81_000, 2950, 1, false)
        sample(82_000, 3450, 1)
        sample(83_000, 10_000, 1)
        assertEquals(listOf(CachedPlaybackRange(60_000, 63_000), CachedPlaybackRange(63_500, 64_000)), history.ranges())
        sample(62_000, 10_500, 2)
        sample(64_000, 11_500, 2)
        assertEquals(listOf(CachedPlaybackRange(60_000, 64_000)), history.ranges())
    }
}
