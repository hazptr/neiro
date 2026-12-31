package neiro.pins

import eu.kanade.tachiyomi.data.download.model.Download
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The download queue never stands still with a chapter it could download. */
@ExtendWith(PinnedApp.Phone::class)
class QueueGoesOnTest {

    @Test
    fun `a chapter whose source comes back before its download has stopped is downloaded again`() = pinned {
        source(OLD_SOURCE, "Northwind")
        source(NEW_SOURCE, "Moonrise")
        series(OLD, OLD_SOURCE)
        series(NEW, NEW_SOURCE)
        chapter(11, OLD, 1)
        chapter(21, NEW, 1)
        coEvery { sites.getValue(OLD_SOURCE).getPageList(any()) } coAnswers { awaitCancellation() }
        val first = CompletableDeferred<Job>()
        val second = CompletableDeferred<Unit>()
        val written = CountDownLatch(1)
        coEvery { sites.getValue(NEW_SOURCE).getPageList(any()) } coAnswers {
            // Blocks, as writing a file does, so it ends some time after it is stopped
            if (first.complete(currentCoroutineContext().job)) written.await() else second.complete(Unit)
            awaitCancellation()
        }
        now.queue(11, 21)
        now.startDownloads()
        val download = first.await()
        now.downloading.parallelSourceLimit.set(1)
        while (!download.isCancelled) delay(1.milliseconds)
        now.downloading.parallelSourceLimit.set(2)
        // For the source to look for a chapter while the first download is still there
        delay(200.milliseconds)
        written.countDown()
        withTimeout(10.seconds) { second.await() }
    }

    @Test
    fun `a chapter whose source gives up by a timeout of its own fails, and isn't asked for again and again`() =
        pinned {
            source(OLD_SOURCE, "Northwind")
            series(OLD, OLD_SOURCE)
            chapter(11, OLD, 1)
            val asked = AtomicInteger()
            coEvery { sites.getValue(OLD_SOURCE).getPageList(any()) } coAnswers {
                asked.incrementAndGet()
                withTimeout(10.milliseconds) { awaitCancellation() }
            }
            now.queue(11)
            now.startDownloads()
            withTimeout(10.seconds) {
                now.downloads.queueState.value.single().statusFlow.first { it == Download.State.ERROR }
            }
            asked.get() shouldBe 1
        }
}
