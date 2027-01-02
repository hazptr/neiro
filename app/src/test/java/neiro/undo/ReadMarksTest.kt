package neiro.undo

import androidx.compose.material3.SnackbarHostState
import eu.kanade.domain.chapter.interactor.SetReadStatus
import eu.kanade.domain.download.interactor.DeleteDownload
import eu.kanade.domain.track.interactor.RefreshTracks
import eu.kanade.domain.track.interactor.TrackChapter
import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.download.DownloadManager
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import mihon.core.common.MangaOrdinal
import neiro.downloads.NotOnSource
import neiro.track.AutoTracking
import neiro.uploads.SeriesLists
import neiro.uploads.ShownUploads
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.model.ReadingProgress
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.model.Track
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ReadMarksTest {

    /** What stays from one start of the app to the next. */
    private val store = object : PreferenceStore by InMemoryPreferenceStore() {
        private val kept = HashMap<String, Preference<Set<String>>>()
        override fun getStringSet(key: String, defaultValue: Set<String>) =
            kept.getOrPut(key) { InMemoryPreference(key, null, defaultValue) }
    }

    private fun chapter(id: Long, read: Boolean = false, page: Int = 0) = Chapter.create().copy(
        id = id,
        mangaId = SERIES,
        url = "/c$id",
        number = MangaOrdinal.parse("$id"),
        read = read,
        lastPageRead = page,
    )

    private val table = LinkedHashMap<Long, Chapter>()
    private val before = listOf(chapter(1, read = true, page = 9), chapter(2, page = 7), chapter(3))

    private val chapters = mockk<ChapterRepository> {
        coEvery { getChapterByMangaId(SERIES, any()) } answers { table.values.toList() }
        coEvery { getChapterByUrlAndMangaId(any(), SERIES) } answers {
            table.values.find { it.url == firstArg<String>() }
        }
        coEvery { updateAll(any()) } answers {
            firstArg<List<ChapterUpdate>>().forEach { set(it.id, it.read, it.lastPageRead) }
        }
    }
    private val mangas = mockk<MangaRepository> {
        coEvery { getMangaById(any()) } returns Manga.create().copy(id = SERIES)
    }

    private val deleted = ArrayList<Long>()
    private val deleteDownload = mockk<DeleteDownload> {
        coEvery { awaitAll(any(), *anyVararg()) } answers {
            secondArg<Array<Chapter>>().mapTo(deleted) { it.id }
        }
    }
    private val tracked = ArrayList<Double>()
    private val readAt = ArrayList<Instant>()
    private val trackChapter = mockk<TrackChapter> {
        coEvery { await(any(), SERIES, any(), any(), any()) } answers {
            tracked += thirdArg<ReadingProgress>().number!!
            readAt += arg<Instant>(4)
        }
    }

    private var onMark = AutoTrackState.ALWAYS
    private val trackPreferences = mockk<TrackPreferences> {
        every { autoUpdateTrackOnMarkRead } answers { InMemoryPreference("mark", onMark, onMark) }
    }

    private val shown = mockk<ShownUploads>()
    private val autoTracking = mockk<AutoTracking>(relaxUnitFun = true)

    /** One start of the app. */
    private inner class Start(removes: Boolean = true) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val preferences = mockk<DownloadPreferences> {
            every { removeAfterMarkedAsRead } returns InMemoryPreference("remove", removes, false)
        }
        val marks = ReadMarks(
            context = mockk(relaxed = true),
            appScope = scope,
            setReadStatus = SetReadStatus(preferences, deleteDownload, mangas, chapters),
            chapterRepository = chapters,
            mangaRepository = mangas,
            downloadPreferences = preferences,
            deleteDownload = deleteDownload,
            refreshTracks = mockk<RefreshTracks> { coEvery { await(any()) } returns emptyList() },
            getTracks = mockk<GetTracks> {
                coEvery { await(SERIES) } returns
                    listOf(
                        mockk<Track> {
                            every { trackerId } returns 1
                            every { lastReadChapter } returns (tracked.lastOrNull() ?: 0.0)
                        },
                    )
            },
            trackChapter = trackChapter,
            trackers = mockk {
                every { get(1) } returns mockk {
                    every { supportsVolumes } returns false
                    every { supportsFractionalChapters } returns true
                }
            },
            trackPreferences = trackPreferences,
            autoTracking = autoTracking,
            shown = shown,
            preferenceStore = store,
        )

        suspend fun mark(
            read: Boolean = true,
            track: Boolean = false,
            of: List<Long> = listOf(1, 2, 3),
            isFromList: Boolean = false,
            undo: suspend (Int) -> Boolean,
        ) = marks.mark(read, track, { of.map(table::getValue) }, isFromList, undo)
    }

    private fun set(id: Long, read: Boolean?, page: Int?) {
        val was = table.getValue(id)
        table[id] = was.copy(read = read ?: was.read, lastPageRead = page ?: was.lastPageRead)
    }

    private val now get() = table.values.toList()

    @BeforeEach
    fun prepare() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        before.forEach { table[it.id] = it }
        mockkObject(SeriesLists, NotOnSource)
        every { SeriesLists.shown } returns shown
        every { NotOnSource.withoutMarked(any(), any()) } answers { secondArg() }
        coEvery { shown.marked(any(), any()) } answers { secondArg<Array<Chapter>>().toList() }
        coEvery { shown.count(any()) } answers { firstArg<List<Chapter>>().size }
    }

    @AfterEach
    fun clean() {
        Dispatchers.resetMain()
    }

    @Test
    fun `undone, each chapter has its own read state and page back`() = runBlocking<Unit> {
        listOf(true to 2, false to 2).forEach { (read, changes) ->
            Start().mark(read) { count ->
                count shouldBe changes
                now.all { it.read == read } shouldBe true
                true
            } shouldBe false
            now shouldBe before
        }
        deleted shouldBe emptyList()
    }

    @Test
    fun `every upload marked along comes back too`() = runBlocking<Unit> {
        coEvery { shown.marked(false, any()) } answers { now }
        coEvery { shown.count(any()) } returns 1
        Start().mark(read = false, of = listOf(1)) { count ->
            count shouldBe 1
            now.map { it.lastPageRead } shouldBe listOf(0, 0, 0)
            true
        } shouldBe false
        now shouldBe before
    }

    @Test
    fun `what changed since stays as it is`() = runBlocking<Unit> {
        Start().mark {
            // Read again from the start, and marked unread
            set(2, read = null, page = 3)
            set(3, read = false, page = 0)
            true
        }
        now shouldBe listOf(before[0], chapter(2, read = true, page = 3), chapter(3))
    }

    @Test
    fun `a second mark in between is undone by itself`() = runBlocking<Unit> {
        val start = Start()
        start.mark(of = listOf(2)) {
            start.mark(of = listOf(3)) { true } shouldBe false
            now shouldBe listOf(before[0], chapter(2, read = true, page = 7), chapter(3))
            false
        } shouldBe true
        now shouldBe listOf(before[0], chapter(2, read = true, page = 7), chapter(3))
        deleted shouldBe listOf(2L)
    }

    @Test
    fun `downloads go and trackers hear of it once there is no undo`() = runBlocking<Unit> {
        Start().mark(track = true) {
            deleted shouldBe emptyList()
            tracked shouldBe emptyList()
            false
        } shouldBe true
        deleted shouldBe listOf(2L, 3L)
        tracked shouldBe listOf(3.0)
        Start().marks.finishLeft()
        deleted shouldBe listOf(2L, 3L)
        tracked shouldBe listOf(3.0)
    }

    @Test
    fun `marked from a tracker's list, downloads go after Undo and no tracker is asked for the series`() =
        runBlocking<Unit> {
            Start().mark(isFromList = true) {
                deleted shouldBe emptyList()
                false
            }
            deleted shouldBe listOf(2L, 3L)
            tracked shouldBe emptyList()
            verify(exactly = 0) { autoTracking.onMarkedRead(any()) }
        }

    @Test
    fun `marked from a tracker's list twice, the first can still be undone`() = runBlocking<Unit> {
        val start = Start()
        val bar = SnackbarHostState()
        val old = now
        val first = launch(Dispatchers.Unconfined) { start.marks.markFromList(bar, old) }
        val said = bar.currentSnackbarData
        val second = launch(Dispatchers.Unconfined) { start.marks.markFromList(bar, old) }
        bar.currentSnackbarData shouldBe said
        deleted shouldBe emptyList()
        said!!.performAction()
        joinAll(first, second)
        now shouldBe before
        deleted shouldBe emptyList()
    }

    @Test
    fun `a page turned since a tracker's list was looked at comes back with Undo`() = runBlocking<Unit> {
        val bar = SnackbarHostState()
        val old = now
        set(3, read = null, page = 5)
        val marking = launch(Dispatchers.Unconfined) { Start().marks.markFromList(bar, old) }
        now.all { it.read } shouldBe true
        bar.currentSnackbarData!!.performAction()
        marking.join()
        now shouldBe listOf(before[0], before[1], chapter(3, page = 5))
    }

    @Test
    fun `undone, no tracker hears of it`() = runBlocking<Unit> {
        Start().mark(track = true) { true }
        Start().marks.finishLeft()
        deleted shouldBe emptyList()
        tracked shouldBe emptyList()
    }

    @Test
    fun `a chapter marked unread meanwhile keeps its download`() = runBlocking<Unit> {
        Start().mark(track = true) {
            set(3, read = false, page = 0)
            false
        }
        deleted shouldBe listOf(2L)
        tracked shouldBe listOf(2.0)
    }

    @Test
    fun `downloads stay without the setting`() = runBlocking<Unit> {
        Start(removes = false).mark { false }
        deleted shouldBe emptyList()
    }

    @Test
    fun `leaving the screen ends the way back`() = runBlocking<Unit> {
        val start = Start()
        val shown = CompletableDeferred<Unit>()
        val screen = launch(Dispatchers.Unconfined) {
            start.mark {
                shown.complete(Unit)
                awaitCancellation()
            }
        }
        shown.await()
        deleted shouldBe emptyList()
        screen.cancelAndJoin()
        now.all { it.read } shouldBe true
        deleted shouldBe listOf(2L, 3L)
    }

    @Test
    fun `the app gone before the bar, the next start finishes`() = runBlocking<Unit> {
        val start = Start()
        val shown = CompletableDeferred<Unit>()
        val screen = launch(Dispatchers.Unconfined) {
            start.mark(track = true) {
                shown.complete(Unit)
                awaitCancellation()
            }
        }
        shown.await()
        start.scope.cancel()
        screen.cancelAndJoin()
        deleted shouldBe emptyList()
        tracked shouldBe emptyList()

        Start().marks.finishLeft()
        deleted shouldBe listOf(2L, 3L)
        tracked shouldBe listOf(3.0)
        Start().marks.finishLeft()
        deleted shouldBe listOf(2L, 3L)
        coVerify(exactly = 1) { trackChapter.await(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `the trackers get the time of the mark, also from the next start`() = runBlocking<Unit> {
        mockkObject(Clock.System)
        every { Clock.System.now() } returns DAY
        val start = Start()
        val screen = launch(Dispatchers.Unconfined) { start.mark(track = true) { awaitCancellation() } }
        start.scope.cancel()
        screen.cancelAndJoin()

        every { Clock.System.now() } returns DAY + 3.days
        Start().marks.finishLeft()
        readAt shouldBe listOf(DAY)
    }

    @Test
    fun `a mark an older version left is finished as of now`() = runBlocking<Unit> {
        mockkObject(Clock.System)
        every { Clock.System.now() } returns DAY
        set(3, read = true, page = 0)
        store.getStringSet(Preference.appStateKey("neiro_marks_waiting"), emptySet())
            .set(setOf("""{"delete":{},"track":{"1":[3]}}"""))
        Start().marks.finishLeft()
        tracked shouldBe listOf(3.0)
        readAt shouldBe listOf(DAY)
    }

    // From a notification

    /** Taps Mark as read on the notification of the chapters [of]. */
    private fun Start.notified(of: List<Long> = listOf(2, 3)) = tapMarkAsRead(
        SERIES,
        of.map { "/c$it" },
        listOf(
            scope,
            marks,
            preferences,
            GetManga(mangas),
            GetChapter(chapters),
            UpdateChapter(chapters),
            mockk<SourceManager> { coEvery { get(any<Long>()) } returns mockk() },
            mockk<DownloadManager> {
                coEvery { deleteChapters(any(), any(), any()) } answers {
                    firstArg<List<Chapter>>().mapTo(deleted) { it.id }
                }
            },
        ),
    )

    @Test
    fun `marked on a notification the trackers hear of it as in the app`() {
        Start().notified()
        now.all { it.read } shouldBe true
        tracked shouldBe listOf(3.0)
        deleted shouldBe listOf(2L, 3L)
        verify(exactly = 1) { autoTracking.onMarkedRead(setOf(SERIES)) }
    }

    @Test
    fun `on a notification nobody can be asked, and off is off`() {
        listOf(AutoTrackState.ASK, AutoTrackState.NEVER).forEach {
            onMark = it
            before.forEach { chapter -> table[chapter.id] = chapter }
            Start().notified()
            now.all { chapter -> chapter.read } shouldBe true
        }
        tracked shouldBe emptyList()
    }

    @Test
    fun `a mark on a notification goes on when a tracker takes long`() = runTest {
        val answer = CompletableDeferred<Unit>()
        coEvery { trackChapter.await(any(), SERIES, any(), any(), any()) } coAnswers {
            answer.await()
            tracked += thirdArg<ReadingProgress>().number!!
        }
        val marks = Start().marks
        marks.markForGood { listOf(table.getValue(2)) } shouldBe true
        now[1].read shouldBe true
        tracked shouldBe emptyList()
        answer.complete(Unit)
        tracked shouldBe listOf(2.0)
    }

    @Test
    fun `a mark on a notification that can't be written costs no download`() {
        coEvery { chapters.updateAll(any()) } throws IllegalStateException("Full")
        Start().notified()
        now shouldBe before
        deleted shouldBe emptyList()
        tracked shouldBe emptyList()
    }

    private companion object {
        const val SERIES = 1L
        val DAY = Instant.parse("2026-12-20T12:00:00Z")
    }
}
