package neiro.setup

import eu.kanade.tachiyomi.extension.model.InstallStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import logcat.LogPriority
import logcat.asLog
import logcat.logcat
import kotlin.time.Duration.Companion.seconds

/**
 * [act]s on each in order, [atOnce] of them at a time, and does [then] with what came of it without holding up the next.
 */
internal suspend fun <T, R> List<T>.inTurn(atOnce: Int, act: suspend (T) -> R, then: suspend (T, R) -> Unit) =
    coroutineScope {
        val turns = Semaphore(atOnce)
        forEach { item ->
            turns.acquire()
            launch {
                val result = try {
                    act(item)
                } finally {
                    turns.release()
                }
                then(item, result)
            }
        }
    }

/**
 * What came of the install that [start] begins and [cancel] ends: Idle when the user said no. Where Android [asks], its
 * question only comes up over the app, and again if the user left the app over it.
 */
internal suspend fun awaitInstall(
    asks: Boolean,
    start: () -> Flow<InstallStep>,
    cancel: () -> Unit,
    onStep: (InstallStep) -> Unit = {},
    back: suspend () -> Unit = AppInFront::back,
    gone: suspend () -> Unit = AppInFront::gone,
): InstallStep {
    while (true) {
        back()
        var latest: InstallStep = InstallStep.Pending
        val questionLost = flow<InstallStep?> {
            while (asks) {
                gone()
                back()
                // An answer given meanwhile arrives first
                delay(3.seconds)
                if (latest == InstallStep.Installing) emit(null)
            }
        }
        val step = try {
            val steps = start().onEach {
                latest = it
                onStep(it)
            }
            merge(steps, questionLost).first { it == null || it.isCompleted() }
        } catch (e: CancellationException) {
            cancel()
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            logcat("Installing", LogPriority.WARN) { e.asLog() }
            InstallStep.Error
        }
        if (step != null) return step
        // Asks again. The question before ends as a no, which mustn't be taken for the next one's answer
        cancel()
        delay(1.seconds)
    }
}
