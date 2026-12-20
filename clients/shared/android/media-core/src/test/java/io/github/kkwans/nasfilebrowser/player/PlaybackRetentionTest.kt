package io.github.kkwans.nasfilebrowser.player

import org.junit.Assert.*
import org.junit.Test

class PlaybackRetentionTest {
    private val policy = PlaybackCacheRetention(2, 30)
    private val both = setOf("a:", "b:")
    private val records = mapOf("a:" to 1000L, "b:" to 2000L)

    @Test fun firstDeadlineSurvivesInspectionAndRestart() {
        val first = policy.plan(3000L, both, emptySet(), records)
        assertEquals(1801000L, first.nextDeadlineMs)
        assertEquals(first, policy.plan(1800999L, both, emptySet(), records))
        val due = policy.plan(1801000L, both, emptySet(), records)
        assertEquals(setOf("a:"), due.expired)
        assertEquals(1802000L, due.nextDeadlineMs)
    }

    @Test fun reopeningCancelsOldExpiryAndNextExitRestartsIt() {
        val reopened = policy.plan(1801000L, both, setOf("a:"), records)
        assertTrue(reopened.expired.isEmpty())
        assertEquals(setOf("b:"), reopened.retained.keys)
        assertEquals(1802000L, reopened.nextDeadlineMs)
        val exited = policy.plan(1900000L, both, emptySet(), records + ("a:" to 1900000L))
        assertEquals(setOf("b:"), exited.expired)
        assertEquals(3700000L, exited.nextDeadlineMs)
    }

    @Test fun foreverCancelsTimeoutButPreservesPressureOrderAndMinutePreference() {
        val forever = policy.updated(null, null, true, true)
        val result = forever.plan(9000000L, both, emptySet(), records)
        assertEquals(records, result.retained)
        assertNull(result.nextDeadlineMs)
        assertTrue(forever.updated(5, null, null).exitForever)
        assertEquals(30, forever.updated(null, null, null, false).exitMinutes)
        val immediate = forever.updated(null, 0, null)
        assertFalse(immediate.exitForever)
        assertTrue(immediate.rewindForever)
        assertEquals(setOf("a:"), immediate.plan(3000L, both, setOf("b:"), records).expired)
    }

    @Test fun unversionedTemporaryAndUnownedBytesNeverBecomePermanent() {
        val unsafe = setOf("temporary-1:", "missing:", "invalid:")
        val result = policy.copy(exitForever = true).plan(5000L, unsafe + both, setOf("a:"),
            records + mapOf("temporary-1:" to 4000L, "invalid:" to 0L))
        assertEquals(unsafe, result.expired)
        assertEquals(setOf("b:"), result.retained.keys)
    }
}
