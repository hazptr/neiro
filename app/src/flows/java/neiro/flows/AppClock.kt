package neiro.flows

import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The app's time. Every wait of the app stands on the main thread (`kotlinx.coroutines.main.delay`, see [Run]), and the
 * clock goes on to the next one only when nothing is left to do now: a wait costs no real time, and no timeout strikes
 * while work goes on. Work itself runs on real threads at real speed. [calls]: requests under way.
 */
internal class AppClock(private val calls: () -> Int) {

    private val main = shadowOf(Looper.getMainLooper())

    /** For WorkManager, which else has threads of its own that nobody can ask. */
    val workers = ThreadPoolExecutor(4, 4, 1, TimeUnit.MINUTES, LinkedBlockingQueue()) { Thread(it, "worker") }

    val now: Duration get() = SystemClock.uptimeMillis().milliseconds

    /** How often something was due since the start: 60 times a second while frames are drawn. */
    var turns = 0
        private set

    /** Goes on until [isSo], at most for [within] of the app's time; [what] says what is missing then. */
    fun until(within: Duration = 60.seconds, what: () -> String, isSo: () -> Boolean) {
        val end = now + within
        while (true) {
            settle()
            if (isSo()) return
            val next = main.nextScheduledTaskTime.toMillis().milliseconds
            if (next == Duration.ZERO || next > end) error("Not in $within: ${what()}")
            main.runToNextTask()
            turns++
        }
    }

    /** Lets [time] go by. */
    fun pass(time: Duration) {
        val end = now + time
        settle()
        while (true) {
            val next = main.nextScheduledTaskTime.toMillis().milliseconds
            if (next == Duration.ZERO || next > end) break
            main.runToNextTask()
            turns++
            settle()
        }
        main.idleFor((end - now).inWholeMilliseconds, TimeUnit.MILLISECONDS)
        settle()
    }

    /** Until nothing is left to do now, on any thread. */
    fun settle() {
        do {
            main.idle()
            awaitOthers()
        } while (!main.isIdle)
    }

    private fun awaitOthers() {
        val since = System.nanoTime()
        var quiet = 0
        // Work may move from a thread not looked at yet to one that was
        while (quiet < 3) {
            val busy = busy()
            if (busy == null) {
                quiet++
                continue
            }
            quiet = 0
            check(System.nanoTime() - since < LONGEST_WORK) { "Still at work: $busy\n${stacks()}" }
            LockSupport.parkNanos(50_000)
        }
    }

    /** What is still at work, by its own count: whether a thread was only just woken can't be seen from outside. */
    private fun busy(): String? {
        val coroutines = (Dispatchers.Default as ExecutorCoroutineDispatcher).executor.toString()
        val blocking = BLOCKING.find(coroutines)!!.groupValues[1].toInt()
        if (BUSY.containsMatchIn(coroutines) || blocking > Waits.coroutines) return coroutines
        if (workers.activeCount > 0 || workers.queue.isNotEmpty()) return "$workers"
        if (calls() > 0) return "${calls()} requests"
        return otherThread()?.let { "${it.name}\n${it.stackTrace.joinToString("\n")}" }
    }

    /** Where the coroutines' threads are that aren't out of work. */
    private fun stacks() = Thread.getAllStackTraces().filter { (thread, calls) ->
        thread.name.startsWith("DefaultDispatcher") && calls.none { it.methodName == "tryPark" }
    }.values.joinToString("\n\n") { it.joinToString("\n") }

    private fun otherThread(): Thread? {
        val threads = arrayOfNulls<Thread>(Thread.activeCount() * 2)
        val count = Thread.enumerate(threads)
        return threads.take(count).firstOrNull {
            it !== Thread.currentThread() && it!!.state in WORKING && COUNTED.none { name -> it.name.startsWith(name) }
        }
    }

    private companion object {
        val BUSY = Regex("(CPUs acquired|queue size) = [1-9]")
        val BLOCKING = Regex("blocking tasks = (\\d+)")
        val WORKING = setOf(Thread.State.RUNNABLE, Thread.State.BLOCKED)

        /** Those that are counted, and the server's and OkHttp's, which stand at their sockets. */
        val COUNTED = listOf("DefaultDispatcher", "worker", "OkHttp", "MockWebServer")
        const val LONGEST_WORK = 20_000_000_000
    }
}
