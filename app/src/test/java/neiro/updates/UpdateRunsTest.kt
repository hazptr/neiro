package neiro.updates

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.ListenableWorker
import androidx.work.workDataOf
import eu.kanade.tachiyomi.data.library.LibraryUpdateWorker
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import neiro.db.TestDatabase
import neiro.library.HiddenSeries
import neiro.track.AutoTracking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import java.io.IOException
import java.util.UUID

class UpdateRunsTest {

    private val t = TestDatabase()
    private val store = UpdateStore(t.db, t.edits)
    private val network = mockk<ConnectivityManager>(relaxed = true)
    private val context = mockk<Context>(relaxed = true) {
        every { getSystemService(ConnectivityManager::class.java) } returns network
        every { getSystemService(Context.CONNECTIVITY_SERVICE) } returns network
        every { getSystemServiceName(ConnectivityManager::class.java) } returns Context.CONNECTIVITY_SERVICE
    }
    private val autoTracking = mockk<AutoTracking>(relaxed = true)
    private val runs = UpdateRuns(context, store, lazyOf(autoTracking))

    @BeforeEach
    fun setUp() {
        HiddenSeries.publish(emptySet(), emptySet())
        online(true)
    }

    @AfterEach
    fun tearDown() {
        HiddenSeries.reset()
        t.close()
    }

    private fun online(value: Boolean) {
        val capabilities = mockk<NetworkCapabilities> { every { hasTransport(any()) } returns value }
        every { network.getNetworkCapabilities(any()) } returns capabilities
    }

    private suspend fun library(vararg ids: Long) = ids.map { id ->
        t.manga(id, favorite = true)
        LibraryManga(Manga.create().copy(id = id, title = "Series $id"), emptyList(), 0, 0, 0, null, null, null)
    }

    private fun worker(id: UUID = UUID.randomUUID(), run: Long? = null) = mockk<ListenableWorker> {
        every { this@mockk.id } returns id
        every { tags } returns setOf(LibraryUpdateWorker.TAG)
        every { inputData } returns if (run == null) workDataOf() else workDataOf(UpdateRuns.KEY to run)
        every { stopReason } returns 0
    }

    /** Mihon's job around [update]: the queue, then the update over it, given that queue. */
    private fun TestScope.job(
        worker: ListenableWorker,
        library: List<LibraryManga>,
        update: suspend (List<LibraryManga>) -> Unit,
    ) = launch {
        val queue = runs.resumed(worker, library)
            ?: library.also { runs.started(worker, -1L, it, emptyList()) }
        runs.track(worker, queue) { update(queue) }
    }

    @Test
    fun `a stop pauses the update, and only the user's cancel cancels it`() = runTest {
        val library = library(1, 2)
        for ((cancel, state) in listOf(false to RunState.Paused, true to RunState.Cancelled)) {
            val checked = CompletableDeferred<Unit>()
            val job = job(worker(), library) {
                runs.checked(it.first().manga, 0)
                checked.complete(Unit)
                awaitCancellation()
            }
            checked.await()
            if (cancel) runs.cancelling()
            job.cancelAndJoin()
            store.runs(emptySet()).first().let { it.state to it.pending } shouldBe (state to 1)
            // The app may be closed now
            coVerify { autoTracking.lineUpNew() }
            clearMocks(autoTracking)
            runs.running.value shouldBe null
        }
    }

    @Test
    fun `the series a lost connection failed are checked again when the job goes on`() = runTest {
        val library = library(1, 2, 3)
        val id = UUID.randomUUID()
        val failed = CompletableDeferred<Unit>()
        val job = job(worker(id), library) { queue ->
            runs.failed(queue[0].manga, IllegalStateException("HTTP error 404"))
            online(false)
            runs.failed(queue[1].manga, RuntimeException(IOException("aborted")))
            failed.complete(Unit)
            awaitCancellation()
        }
        failed.await()
        job.cancelAndJoin()
        store.last(2)!!.failures shouldBe 0

        online(true)
        var left = emptyList<Long>()
        var notified = -1
        job(worker(id), library) { queue ->
            left = queue.map { it.id }
            runs.running.value!!.let { Triple(it.done, it.failed, it.total) } shouldBe Triple(1, 1, 3)
            runs.failed(queue[0].manga, IllegalStateException("HTTP error 404"))
            runs.checked(queue[1].manga, 0)
            notified = runs.failures(emptyList())
        }.join()
        left shouldContainExactly listOf(2L, 3L)
        notified shouldBe 2
        store.runs(emptySet()).single().let { Triple(it.state, it.failed, it.updated) } shouldBe
            Triple(RunState.Done, 2, 1)
    }

    @Test
    fun `a retry's failures don't count, nor notify`() = runTest {
        val library = library(1)
        val retry = store.start(RunCause.Retry, "", listOf(1), emptyList(), 1000)
        var notified = -1
        job(worker(run = retry), library) { queue ->
            runs.failed(queue.single().manga, IllegalStateException("down"))
            notified = runs.failures(listOf(queue.single().manga to "down"))
        }.join()
        notified shouldBe 0
        store.last(1)!!.let { it.status to it.failures } shouldBe (SeriesStatus.Failed to 0)
    }

    @Test
    fun `a job winding down leaves the next one's record alone`() = runTest {
        val library = library(1, 2)
        val old = CompletableDeferred<Unit>()
        val new = CompletableDeferred<Unit>()
        val first = job(worker(), library) { queue ->
            old.await()
            runs.checked(queue[0].manga, 0)
        }
        runCurrentUntil { store.runs(emptySet()).size == 1 }
        val second = job(worker(), library) { queue ->
            new.await()
            queue.forEach { runs.checked(it.manga, 3) }
        }
        runCurrentUntil { store.runs(emptySet()).size == 2 }
        val live = runs.running.value!!.run
        old.complete(Unit)
        first.join()
        runs.running.value!!.run shouldBe live
        new.complete(Unit)
        second.join()
        store.runs(emptySet()).map { it.newChapters } shouldBe listOf(6, 0)
        runs.running.value shouldBe null
    }

    @Test
    fun `an update stopped before its first series doesn't stay running`() = runTest {
        val library = library(1)
        val ready = CompletableDeferred<Unit>()
        val worker = worker()
        val job = launch {
            runs.resumed(worker, library) shouldBe null
            runs.large()
            runs.started(worker, -1L, library, emptyList())
            ready.complete(Unit)
            awaitCancellation()
        }
        ready.await()
        runs.running.value!!.large shouldBe true
        job.cancelAndJoin()
        runs.running.value shouldBe null
    }

    /** The database answers on its own threads, so the virtual clock doesn't wait for it. */
    private suspend fun TestScope.runCurrentUntil(done: suspend () -> Boolean) {
        while (!done()) runCurrent()
    }
}
