package io.github.kkwans.fileway.tv

import org.junit.Assert.*
import org.junit.Test

class TvCacheOwnershipTest {
    private val owners = TvCacheOwnership()
    private val a = TvCacheOwnership.Owner()
    private val b = TvCacheOwnership.Owner()
    private var detached = 0
    private fun detach() { detached++ }

    @Test fun settingsVisitDoesNotRetirePausedPlayback() {
        owners.enter(a)
        val first = owners.visit(a)
        val reader = requireNotNull(owners.claim(first, ::detach))
        owners.enter(b)
        assertTrue(owners.holdsReader(a))
        assertFalse(owners.active(a))
        owners.release(b, ::detach)
        assertFalse(owners.enter(a))
        assertTrue(owners.active(a))
        assertTrue(owners.valid(reader))
        assertFalse(owners.valid(first))
        assertNull(owners.claim(first, ::detach))
        assertEquals(0, detached)
        owners.release(a, ::detach)
        assertEquals(1, detached)
    }

    @Test fun returningAfterReplacementRequiresExactlyOneRestoreAndFreshAuthorization() {
        owners.enter(a)
        val original = requireNotNull(owners.claim(owners.visit(a), ::detach))
        owners.enter(b)
        val lease = owners.visit(b)
        val second = requireNotNull(owners.claim(lease, ::detach))
        assertFalse(owners.valid(original))
        assertEquals(1, detached)
        owners.release(b, ::detach)
        assertTrue(owners.enter(a))
        assertFalse(owners.enter(a))
        assertFalse(owners.active(a))
        assertFalse(owners.valid(second))
        assertNull(owners.claim(lease, ::detach))
        val renewed = requireNotNull(owners.claim(owners.visit(a), ::detach))
        assertTrue(owners.valid(renewed))
        assertFalse(owners.valid(original))
        assertEquals(2, detached)
    }

    @Test fun lateCallbacksCannotReclaimOrStopTheCurrentReader() {
        owners.enter(a)
        val slow = owners.visit(a)
        owners.claim(slow, ::detach)
        owners.enter(b)
        val current = requireNotNull(owners.claim(owners.visit(b), ::detach))
        assertNull(owners.claim(slow, ::detach))
        assertFalse(owners.stop(a))
        owners.release(a, ::detach)
        assertFalse(owners.enter(a))
        assertTrue(owners.active(b))
        assertTrue(owners.valid(current))
        assertEquals(1, detached)
        assertTrue(owners.stop(b))
        assertFalse(owners.valid(current))
    }
}
