package neiro.network

import okhttp3.Call
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.Lock
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The requests to a site share it, and the one that sees to the site's check has it alone. Those that wait for that one
 * may wait as long as the user takes, and go once they are canceled.
 */
internal class CheckLock {
    private val lock = ReentrantReadWriteLock()

    /** Held by the one that waits to have [lock] alone, so that no others get in before it. */
    private val door = ReentrantLock()
    private val waiting = ConcurrentHashMap.newKeySet<Call>()

    inline fun <T> shared(call: Call, block: () -> T): T {
        awaitShare(call)
        try {
            return block()
        } finally {
            lock.readLock().unlock()
        }
    }

    inline fun <T> alone(call: Call, onCanceled: () -> Unit, block: () -> T): T {
        // A request made on the way of another to the same site, as for a token, would wait for that one
        val shares = if (lock.isWriteLockedByCurrentThread) 0 else lock.readHoldCount
        repeat(shares) { lock.readLock().unlock() }
        try {
            val _ = door.awaitTurn(call)
            try {
                val _ = lock.writeLock().awaitTurn(call)
            } finally {
                door.unlock()
            }
        } catch (e: Exception) {
            onCanceled()
            repeat(shares) { lock.readLock().lock() }
            throw e
        }
        return try {
            block()
        } finally {
            repeat(shares) { lock.readLock().lock() }
            lock.writeLock().unlock()
        }
    }

    private fun awaitShare(call: Call) {
        // Not for ever: one that is in may wait for this one, made on another thread
        if (lock.readHoldCount == 0 && door.awaitTurn(call, AT_DOOR)) door.unlock()
        val _ = lock.readLock().awaitTurn(call)
    }

    /** Whether it has this now, which it waits for [within] at most. */
    private fun Lock.awaitTurn(call: Call, within: Duration = Duration.INFINITE): Boolean {
        val end = TimeSource.Monotonic.markNow() + within
        waiting += call
        try {
            call.withoutLimit {
                while (!tryLock(LOOKS_EVERY_MS, TimeUnit.MILLISECONDS)) {
                    if (call.isCanceled()) throw IOException("Canceled")
                    if (end.hasPassedNow()) return false
                }
            }
            return true
        } finally {
            waiting -= call
        }
    }

    /**
     * Whether the check that [call] sees to is still wanted. One of the background is the site's, not that call's: the
     * covers that scroll in wait for it as the first one did, and get their turn a moment after that one is canceled.
     */
    inner class Wanted(private val call: Call) : () -> Boolean {
        private val isInBackground = AsksUser.of(call)?.isInBackground == true

        @Volatile
        private var lastWanted = TimeSource.Monotonic.markNow()

        override fun invoke(): Boolean {
            if (!isInBackground) return !call.isCanceled()
            if (!call.isCanceled() || waiting.any { !it.isCanceled() }) lastWanted = TimeSource.Monotonic.markNow()
            return lastWanted.elapsedNow() < NEXT_WITHIN
        }
    }

    private companion object {
        val NEXT_WITHIN = 2.seconds
        val AT_DOOR = 30.seconds
    }
}
