package neiro.downloads

import eu.kanade.tachiyomi.data.download.model.Download
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import neiro.library.LockedDownloads
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Duration.Companion.seconds

/** When the queue's notifications come, change and go, and how the queue is laid out for its screen. */
@OptIn(ExperimentalCoroutinesApi::class)
class QueueNotesTest {

    private val manga = Manga.create().copy(id = 1, title = "Series")

    private fun download(id: Long) =
        Download(mockk(relaxed = true), manga, Chapter.create().copy(id = id, name = "Chapter $id"))

    private val system = object : QueueNotices {
        val shown = ArrayList<Pair<QueueStatus, Int>>()
        val quiet = ArrayList<Boolean>()
        var isUp = false
        var failed: List<Long>? = null
        var failedShown = 0

        override fun show(stop: QueueStatus, left: List<Download>, isQuiet: Boolean) {
            shown += stop to left.size
            quiet += isQuiet
            isUp = true
        }

        override fun isShown() = isUp

        override fun cancel() {
            isUp = false
        }

        override fun showFailed(failed: List<FailedNote>) {
            this.failed = failed.map { it.chapterId }
            failedShown++
        }

        override fun isFailedShown() = failed != null

        override fun cancelFailed() {
            failed = null
        }
    }

    private var pending = listOf(download(1), download(2))
    private var network: QueueWait? = null
    private val networkChanges = MutableSharedFlow<Unit>()
    private val said = InMemoryPreferenceStore().getString("said", "")

    private fun TestScope.notes() =
        QueueNotes(system, said, { network }, { networkChanges }, { pending }, backgroundScope)

    private fun QueueNotes.say(wait: QueueWait) = say(QueueStatus.Waiting(wait))

    @Test
    fun `a lost connection is said after a while, and not when it is back by then`() = runTest {
        val notes = notes()
        network = QueueWait.NETWORK
        notes.say(QueueWait.NETWORK)
        advanceTimeBy(9.seconds)
        notes.say(null)
        advanceTimeBy(20.seconds)
        system.shown shouldBe emptyList()
        notes.say(QueueWait.NETWORK)
        advanceTimeBy(11.seconds)
        system.shown shouldBe listOf(QueueStatus.Waiting(QueueWait.NETWORK) to 2)
        // Only mobile data is back
        network = QueueWait.WIFI
        networkChanges.emit(Unit)
        advanceTimeBy(11.seconds)
        system.shown.last() shouldBe (QueueStatus.Waiting(QueueWait.WIFI) to 2)
        notes.say(null)
        system.isUp shouldBe false
    }

    @Test
    fun `a connection that came back while it wasn't said stays unsaid, until it is lost again`() = runTest {
        val notes = notes()
        // The system hasn't started the work yet, which would take this back
        notes.say(QueueWait.WIFI)
        advanceTimeBy(20.seconds)
        system.shown shouldBe emptyList()
        network = QueueWait.WIFI
        networkChanges.emit(Unit)
        advanceTimeBy(11.seconds)
        system.shown shouldBe listOf(QueueStatus.Waiting(QueueWait.WIFI) to 2)
    }

    @Test
    fun `an empty queue takes away one it doesn't know of any more`() = runTest {
        val notes = notes()
        system.isUp = true
        pending = emptyList()
        notes.changed()
        system.isUp shouldBe false
    }

    @Test
    fun `one that was swiped away comes back for another reason only`() = runTest {
        val notes = notes()
        notes.say(QueueStatus.Paused)
        runCurrent()
        system.isUp = false
        notes.say(QueueStatus.Paused)
        pending = pending + download(3)
        notes.changed()
        runCurrent()
        system.shown.size shouldBe 1
        notes.say(QueueWait.SPACE)
        runCurrent()
        system.shown.last() shouldBe (QueueStatus.Waiting(QueueWait.SPACE) to 3)
        system.isUp = false
        // Each start looks for space again
        notes.say(null)
        notes.say(QueueWait.SPACE)
        runCurrent()
        system.shown.size shouldBe 2
    }

    @Test
    fun `space that runs out again after a download is said again, aloud`() = runTest {
        val notes = notes()
        notes.say(QueueWait.SPACE)
        runCurrent()
        system.isUp = false
        notes.say(null)
        notes.finished()
        notes.say(QueueWait.SPACE)
        runCurrent()
        system.shown.size shouldBe 2
        system.quiet shouldBe listOf(false, false)
    }

    @Test
    fun `what an earlier process said of failures goes with the last of them`() = runTest {
        val notes = notes()
        system.failed = listOf(1L, 2L)
        notes.keep(emptySet())
        runCurrent()
        system.failed shouldBe null
    }

    @Test
    fun `it says how many are left, and goes with the last`() = runTest {
        val notes = notes()
        notes.say(QueueWait.SPACE)
        runCurrent()
        pending = pending.take(1)
        notes.changed()
        notes.changed()
        system.shown.map { it.second } shouldBe listOf(2, 1)
        system.quiet shouldBe listOf(false, true)
        pending = emptyList()
        notes.changed()
        system.isUp shouldBe false
        said.get() shouldBe ""
    }

    @Test
    fun `the move has a notification of its own`() = runTest {
        val notes = notes()
        notes.say(QueueStatus.Paused)
        runCurrent()
        notes.say(QueueWait.MOVE)
        runCurrent()
        system.isUp shouldBe false
        system.shown.size shouldBe 1
    }

    @Test
    fun `what fails is one notification, that goes with the last of it or once it is seen`() = runTest {
        val notes = notes()
        notes.failed(download(1), "Sold here")
        notes.failed(download(2), null)
        runCurrent()
        notes.failed(download(3), null)
        notes.failed(download(4), null)
        advanceTimeBy(5.seconds)
        system.failed shouldBe listOf(1L, 2L, 3L, 4L)
        system.failedShown shouldBe 2
        notes.keep(setOf(4))
        advanceTimeBy(5.seconds)
        system.failed shouldBe listOf(4L)
        notes.keep(emptySet())
        advanceTimeBy(5.seconds)
        system.failed shouldBe null

        notes.failed(download(1), null)
        advanceTimeBy(5.seconds)
        notes.seen(true)
        system.failed shouldBe null
        notes.failed(download(2), null)
        advanceTimeBy(5.seconds)
        system.failed shouldBe null
    }

    @Test
    fun `a run after it was swiped away begins its own`() = runTest {
        val notes = notes()
        notes.failed(download(1), null)
        advanceTimeBy(5.seconds)
        notes.started()
        notes.failed(download(2), null)
        advanceTimeBy(5.seconds)
        system.failed shouldBe listOf(1L, 2L)
        system.failed = null
        notes.started()
        notes.failed(download(3), null)
        advanceTimeBy(5.seconds)
        system.failed shouldBe listOf(3L)
    }

    @Test
    fun `what failed is by its reason, apart from the rest`() {
        val downloads = (1L..5).map(::download)
        val page = queuePage(downloads, mapOf(1L to "Sold", 3L to "Sold", 4L to " "), QueueStatus.Paused)
        page.flatMap { it.downloads }.map { it.chapter.id } shouldBe listOf(2L, 5L)
        page.failed.map { group -> group.reason to group.downloads.map { it.chapter.id } } shouldBe
            listOf("Sold" to listOf(1L, 3L), null to listOf(4L))
        page.failedCount shouldBe 3
        page.goesOn shouldBe false
        queuePage(downloads.take(1), mapOf(1L to null), QueueStatus.Paused).run {
            status shouldBe QueueStatus.Failed
            isBlank shouldBe false
        }
        queuePage(emptyList(), emptyMap(), QueueStatus.Paused).status shouldBe QueueStatus.Empty
    }

    @Test
    fun `failed chapters keep their place when the others are moved`() {
        LockedDownloads.keepHiddenSlots(listOf(1, 2, 3, 4), listOf(4, 1, 3), { it }) { it == 2 } shouldBe
            listOf(4, 2, 1, 3)
    }
}
