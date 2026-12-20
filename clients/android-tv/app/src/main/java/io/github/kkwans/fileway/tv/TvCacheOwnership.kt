package io.github.kkwans.fileway.tv

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Visiting settings changes the foreground screen, not the paused playback.
 * These tokens deliberately hold no model, activity, account or lease. */
internal class TvCacheOwnership {
    class Owner {
        internal var displaced = false
        internal var released = false
    }
    class Visit(val owner: Owner) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Visit>
    }
    class Reader(val owner: Owner)

    @Volatile private var visible: Visit? = null
    @Volatile private var reader: Reader? = null

    @Synchronized fun enter(owner: Owner): Boolean {
        if (owner.released) return false
        if (visible?.owner !== owner) visible = Visit(owner)
        return owner.displaced.also { owner.displaced = false }
    }

    fun visit(owner: Owner) = visible?.takeIf { it.owner === owner } ?: Visit(owner)
    fun current(owner: Owner) = visible?.owner === owner
    fun holdsReader(owner: Owner) = reader?.owner === owner
    fun active(owner: Owner) = current(owner) && reader?.owner === owner
    fun valid(visit: Visit) = visible === visit
    fun valid(ticket: Reader) = reader === ticket

    @Synchronized fun claim(visit: Visit, detach: () -> Unit): Reader? {
        if (!valid(visit)) return null
        reader?.let {
            if (it.owner === visit.owner) return it
            it.owner.displaced = true
            reader = null
            detach()
        }
        return Reader(visit.owner).also { reader = it }
    }

    @Synchronized fun stop(owner: Owner): Boolean {
        owner.displaced = false
        if (reader?.owner !== owner) return false
        reader = null
        return true
    }

    @Synchronized fun release(owner: Owner, detach: () -> Unit) {
        owner.released = true
        if (current(owner)) visible = null
        if (stop(owner)) detach()
    }
}
