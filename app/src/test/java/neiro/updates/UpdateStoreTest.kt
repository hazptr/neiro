package neiro.updates

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import neiro.db.TestDatabase
import neiro.details.Edit
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class UpdateStoreTest {

    private val t = TestDatabase()
    private val store = UpdateStore(t.db, t.edits)

    @AfterEach
    fun tearDown() = t.close()

    private suspend fun library(vararg ids: Long) = ids.forEach { t.manga(it, favorite = true) }

    private suspend fun start(
        vararg queue: Long,
        cause: RunCause = RunCause.Manual,
        work: String = "w",
        skipped: List<Pair<Long, String?>> = emptyList(),
        now: Long = 1000,
    ) = store.start(cause, work, queue.toList(), skipped, now)

    private suspend fun run(id: Long) = store.runs(emptySet()).first { it.id == id }

    @Test
    fun `an update records each series and its counts`() = runTest {
        library(1, 2, 3, 4)
        val run = start(1, 2, 3, skipped = listOf(4L to "NotStarted"))
        run(run).pending shouldBe 3
        store.checked(run, 1, 5, 1100)
        store.failed(run, 2, "HTTP 403", 1200)
        store.checked(run, 3, 0, 1300)
        store.finish(run, RunState.Done, null, 3000)

        val summary = run(run)
        summary.state shouldBe RunState.Done
        summary.updated shouldBe 2
        summary.failed shouldBe 1
        summary.skipped shouldBe 1
        summary.newChapters shouldBe 5
        summary.activeMillis shouldBe 2000
        summary.unfinished shouldBe false
        store.problems().associate { it.mangaId to (it.status to it.detail) } shouldBe mapOf(
            2L to (SeriesStatus.Failed to "HTTP 403"),
            4L to (SeriesStatus.Skipped to "NotStarted"),
        )
        store.results(run) shouldHaveSize 4
    }

    @Test
    fun `failures in a row count up, a skip keeps them and a success ends them`() = runTest {
        library(1)
        repeat(3) { store.failed(start(1), 1, "down", 10L + it) }
        store.last(1)!!.failures shouldBe 3
        val _ = start(skipped = listOf(1L to "NotCaughtUp"))
        store.last(1)!!.let { it.status to it.failures } shouldBe (SeriesStatus.Skipped to 3)
        store.failed(start(1), 1, "down", 20)
        store.last(1)!!.failures shouldBe 4
        store.checked(start(1), 1, 0, 30)
        store.last(1)!!.let { it.status to it.failures } shouldBe (SeriesStatus.Updated to 0)
        store.failed(start(1), 1, "down", 40)
        store.last(1)!!.failures shouldBe 1
    }

    @Test
    fun `a failure that doesn't count shows, and leaves the failures in a row`() = runTest {
        library(1, 2)
        store.failed(start(1), 1, "down", 10)
        store.failed(start(1, 2), 1, "offline", 20, counts = false)
        store.failed(start(2), 2, "offline", 20, counts = false)
        store.last(1)!!.let { Triple(it.status, it.detail, it.failures) } shouldBe
            Triple(SeriesStatus.Failed, "offline", 1)
        store.last(2)!!.let { it.status to it.failures } shouldBe (SeriesStatus.Failed to 0)
    }

    @Test
    fun `series put back in the queue are checked again, and their failure didn't count`() = runTest {
        library(1, 2, 3)
        repeat(2) { store.failed(start(1), 1, "down", 10L + it) }
        val run = start(1, 2, 3)
        (1L..3L).forEach { store.failed(run, it, "aborted", 20, counts = it != 2L) }
        store.requeue(run, ids = listOf(1, 2), counted = listOf(1))
        store.finish(run, RunState.Paused, 7, 30)
        run(run).let { it.failed to it.pending } shouldBe (1 to 2)
        listOf(1L, 2L, 3L).map { store.last(it)!!.failures } shouldBe listOf(2, 0, 1)
        store.resume(run, 40) shouldBe setOf(1L, 2L)
    }

    @Test
    fun `an update's id is never used again`() = runTest {
        library(1)
        val retry = start(1, cause = RunCause.Retry, now = 1000)
        val next = start(1, now = 2000)
        (next == retry) shouldBe false
        store.resume(retry, 3000).shouldBeEmpty()
    }

    @Test
    fun `a refresh of the series page ends its failure or skip`() = runTest {
        library(1, 2)
        store.failed(start(1, skipped = listOf(2L to "Completed")), 1, "down", 10)
        store.succeeded(1, 20)
        store.succeeded(2, 20)
        store.succeeded(3, 20)
        store.problems().shouldBeEmpty()
        store.last(1)!!.failures shouldBe 0
        store.last(3) shouldBe null
    }

    @Test
    fun `a cancelled update goes on with what was left, as the same update`() = runTest {
        library(1, 2, 3)
        val run = start(1, 2, 3, now = 0)
        store.checked(run, 1, 0, 10)
        store.finish(run, RunState.Cancelled, null, 100)
        run(run).let { it.unfinished to it.checked to it.total } shouldBe (true to 1 to 3)

        store.resume(run, 5000) shouldBe setOf(2L, 3L)
        store.checked(run, 2, 0, 5010)
        store.checked(run, 3, 0, 5020)
        store.finish(run, RunState.Done, null, 5050)
        run(run).let { Triple(it.checked, it.activeMillis, it.unfinished) } shouldBe Triple(3, 150L, false)
        store.runs(emptySet()) shouldHaveSize 1
    }

    @Test
    fun `the same work picks up its stopped update, not a finished, cancelled or old one`() = runTest {
        library(1)
        val run = start(1, work = "auto", now = 1000)
        // Killed while running
        store.open("auto", since = 0) shouldBe run
        store.open("other", since = 0) shouldBe null
        store.open("auto", since = 1000) shouldBe null
        store.finish(run, RunState.Paused, 7, 1100)
        store.open("auto", since = 0) shouldBe run
        run(run).reason shouldBe 7
        store.finish(run, RunState.Cancelled, null, 1200)
        store.open("auto", since = 0) shouldBe null
        store.finish(run, RunState.Done, null, 1300)
        store.open("auto", since = 0) shouldBe null
    }

    @Test
    fun `a new update ends the stopped one before it, a retry doesn't`() = runTest {
        library(1, 2)
        val stopped = start(1, 2)
        store.finish(stopped, RunState.Paused, null, 10)
        val retry = start(1, cause = RunCause.Retry)
        store.runs(emptySet()).map { it.id to it.state } shouldContainExactly listOf(stopped to RunState.Paused)
        store.resume(retry, 20) shouldBe setOf(1L)
        store.failed(retry, 1, "down", 30)
        store.finish(retry, RunState.Done, null, 40)
        store.results(retry).shouldBeEmpty()
        // Its result stays, the update it left alone does too
        store.last(1)!!.status shouldBe SeriesStatus.Failed
        store.resume(stopped, 50) shouldBe setOf(1L, 2L)

        val next = start(1)
        store.runs(emptySet()).map { it.id to it.state } shouldContainExactly
            listOf(next to RunState.Running, stopped to RunState.Cancelled)
    }

    @Test
    fun `a retry Android stopped stays until it ran`() = runTest {
        library(1)
        val retry = start(1, cause = RunCause.Retry)
        store.finish(retry, RunState.Paused, null, 10)
        store.resume(retry, 20) shouldBe setOf(1L)
        store.finish(retry, RunState.Cancelled, null, 30)
        store.resume(retry, 40).shouldBeEmpty()
    }

    @Test
    fun `only the last updates are kept, with their results`() = runTest {
        library(1)
        val runs = (1..12).map { start(1) }
        store.runs(emptySet()).map { it.id } shouldContainExactly runs.takeLast(10).reversed()
        t.column("SELECT DISTINCT run_id FROM neiro_update_result ORDER BY run_id").map { it!!.toLong() } shouldBe
            runs.takeLast(10)
    }

    @Test
    fun `a deleted series and one that left the library are no longer problems`() = runTest {
        library(1, 2)
        val run = start(1, 2)
        store.failed(run, 1, "down", 10)
        store.failed(run, 2, "down", 10)
        t.db.transaction { t.exec("DELETE FROM manga WHERE id = 1") }
        t.db.transaction { t.exec("UPDATE manga SET user_favorite_at = NULL WHERE id = 2") }
        store.problems().shouldBeEmpty()
        store.last(1) shouldBe null
        run(run).failed shouldBe 1
    }

    @Test
    fun `counts leave hidden series out`() = runTest {
        library(1, 2, 3)
        val run = start(1, 2, skipped = listOf(3L to "Completed"))
        store.checked(run, 1, 4, 10)
        store.failed(run, 2, "down", 10)
        val summary = store.runs(hidden = setOf(1, 3)).single()
        listOf(summary.updated, summary.newChapters, summary.failed, summary.skipped) shouldBe listOf(0, 0, 1, 0)
    }

    @Test
    fun `series still pending when an update finishes left the library, and don't count`() = runTest {
        library(1, 2)
        val run = start(1, 2)
        store.checked(run, 1, 0, 10)
        store.finish(run, RunState.Done, null, 20)
        run(run).total shouldBe 1
    }

    @Test
    fun `an update of nothing is recorded too`() = runTest {
        val run = start(skipped = emptyList())
        store.finish(run, RunState.Done, null, 20)
        run(run).let { it.total to it.unfinished } shouldBe (0 to false)
    }

    @Test
    fun `series go by the title the user gave them`() = runTest {
        library(1, 2)
        t.exec("UPDATE manga SET remote_title = 'B', remote_memo = CAST('{}' AS BLOB)")
        t.edits.change(2) { it.copy(title = Edit("a")) }
        val run = start(1, 2)
        store.failed(run, 2, "HTTP 403", 1200)
        store.results(run).map { it.title } shouldBe listOf("a", "B")
        store.problems().map { it.title } shouldBe listOf("a")
        store.last(2)!!.title shouldBe "a"
    }
}
