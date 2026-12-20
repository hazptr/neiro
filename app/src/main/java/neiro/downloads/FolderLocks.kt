package neiro.downloads

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * A download folder to lock: the series folder [series] in the source folder [source], compared ignoring case as shared
 * storage does; [series] null is the whole source folder.
 */
data class FolderKey(val source: String, val series: String?) {
    fun conflicts(other: FolderKey): Boolean =
        source.equals(other.source, ignoreCase = true) &&
            (series == null || other.series == null || series.equals(other.series, ignoreCase = true))
}

/**
 * Fair locks on download folders: a caller takes all its folders at once, and waits behind every earlier caller that
 * wants any of them, so two callers never wait on each other. A wait can be cancelled; the work under the locks isn't
 * made non-cancellable here. Not reentrant: nothing holding folders may ask for any again.
 */
class FolderLocks {

    private class Holder(val keys: List<FolderKey>) {
        val granted = CompletableDeferred<Unit>()

        fun conflicts(other: Holder) = keys.any { a -> other.keys.any { b -> a.conflicts(b) } }
    }

    private val held = ArrayList<Holder>()
    private val waiting = ArrayList<Holder>()

    /** Runs [block] holding [keys]. */
    suspend fun <T> withFolders(keys: Collection<FolderKey>, block: suspend () -> T): T {
        if (keys.isEmpty()) return block()
        val holder = Holder(keys.toList())
        synchronized(this) {
            waiting += holder
            grant()
        }
        try {
            holder.granted.await()
        } catch (e: CancellationException) {
            synchronized(this) {
                if (!waiting.remove(holder)) held.remove(holder)
                grant()
            }
            throw e
        }
        try {
            return block()
        } finally {
            synchronized(this) {
                held.remove(holder)
                grant()
            }
        }
    }

    /**
     * Runs [block] holding [keys] when they are free now, no holder or waiter wanting any of them; null without running
     * it otherwise.
     */
    suspend fun <T> tryWithFolders(keys: Collection<FolderKey>, block: suspend () -> T): T? {
        val holder = Holder(keys.toList())
        synchronized(this) {
            if (held.any { it.conflicts(holder) } || waiting.any { it.conflicts(holder) }) return null
            held += holder
        }
        try {
            return block()
        } finally {
            synchronized(this) {
                held.remove(holder)
                grant()
            }
        }
    }

    /** In order: a waiter gets its folders once no holder and no earlier waiter wants any of them. */
    private fun grant() {
        val ahead = ArrayList<Holder>()
        val iterator = waiting.iterator()
        while (iterator.hasNext()) {
            val holder = iterator.next()
            if (held.none { it.conflicts(holder) } && ahead.none { it.conflicts(holder) }) {
                iterator.remove()
                held += holder
                holder.granted.complete(Unit)
            } else {
                ahead += holder
            }
        }
    }

    /** Whether any of [keys] is held now (for tests and logs). */
    internal fun isHeld(keys: Collection<FolderKey>): Boolean = synchronized(this) {
        val probe = Holder(keys.toList())
        held.any { it.conflicts(probe) }
    }
}
