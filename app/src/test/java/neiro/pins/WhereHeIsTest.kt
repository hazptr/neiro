package neiro.pins

import android.os.SystemClock
import eu.kanade.presentation.manga.DownloadAction
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.ui.history.HistoryViewModel
import eu.kanade.tachiyomi.ui.library.LibraryViewModel
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mihon.core.common.MangaOrdinal
import neiro.downloads.SeriesDownloads
import neiro.library.HiddenSeries
import neiro.live.SeriesPlaces
import neiro.place.SeriesStand
import neiro.place.waitUntil
import neiro.uploads.ChapterUploads
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Whoever asks where the user is in a series gives the same chapter: the library, History, the tray, downloads. */
@OptIn(ExperimentalCoroutinesApi::class)
@ExtendWith(PinnedApp.Phone::class)
class WhereHeIsTest {

    @BeforeEach
    fun start() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(HiddenSeries)
        coEvery { HiddenSeries.awaitIsHidden(any()) } returns false
    }

    @AfterEach
    fun end() {
        unmockkObject(HiddenSeries)
        Dispatchers.resetMain()
    }

    private fun chapter(number: Int, group: String = "Alpha", change: (Chapter) -> Chapter = { it }) = change(
        Chapter.create().copy(
            mangaId = 1,
            url = "/$number/$group",
            number = MangaOrdinal("$number"),
            name = "Chapter $number",
            scanlators = listOf(group),
            sourceOrder = 10L - number,
        ),
    )

    private val read: (Chapter) -> Chapter = { it.copy(read = true) }
    private val locked: (Chapter) -> Chapter = { it.copy(contentAccess = ContentAccess.Locked) }

    /** A series with [chapters] of which the one at [opened] was open last, and no more. */
    private suspend fun PinnedApp.moonrise(vararg chapters: Chapter, opened: Int): List<Chapter> {
        source(1, "Northwind")
        series(1, 1, title = "Moonrise")
        val stored = now.chapters.updateFromRemote(emptyList(), chapters.toList(), emptyList())
        now.history.upsertHistory(HistoryUpdate(stored[opened].id, Instant.fromEpochMilliseconds(1), 60_000))
        return stored
    }

    private fun PinnedApp.library() = LibraryViewModel(
        appScope = now.scope,
        getLibraryManga = mockk(relaxed = true),
        getCategories = mockk(relaxed = true),
        getTracksPerManga = mockk(relaxed = true),
        getChaptersByMangaId = mockk(relaxed = true),
        getBookmarkedChaptersByMangaId = mockk(relaxed = true),
        readMarks = mockk(relaxed = true),
        updateManga = mockk(relaxed = true),
        setMangaCategories = mockk(relaxed = true),
        preferences = mockk(relaxed = true),
        libraryPreferences = now.library,
        coverCache = mockk(relaxed = true),
        sourceManager = mockk(relaxed = true),
        downloadManager = mockk(relaxed = true),
        downloadCache = mockk(relaxed = true) { every { changes } returns MutableSharedFlow() },
        trackerManager = mockk(relaxed = true) { every { loggedInTrackersFlow() } returns emptyFlow() },
        views = mockk(relaxed = true) { every { of(any()) } returns emptyFlow() },
        updateFilter = mockk(relaxed = true) {
            every { orActive(any()) } returns emptyFlow()
        },
        seriesDownloads = mockk(),
        places = now.places,
        sources = mockk(relaxed = true),
        heldOrder = mockk(relaxed = true),
    )

    private fun PinnedApp.history() = HistoryViewModel(
        appScope = now.scope,
        addTracks = mockk(),
        getCategories = mockk(),
        getDuplicateLibraryManga = mockk(),
        getHistory = mockk { every { subscribe(any()) } returns emptyFlow() },
        getManga = mockk(),
        places = now.places,
        libraryPreferences = now.library,
        removeHistory = mockk(),
        setMangaCategories = mockk(),
        updateManga = mockk(),
        sourceManager = mockk(),
        historyFind = mockk(relaxed = true),
    )

    private suspend fun HistoryViewModel.row(chapterId: Long): Long? {
        getNextChapterForManga(1, chapterId)
        return withTimeout(5.seconds) { (events.first() as HistoryViewModel.Event.OpenChapter).chapter?.id }
    }

    /** What is downloaded for the next [amount] chapters. */
    private suspend fun PinnedApp.next(amount: DownloadAction): List<Long> {
        var asked = emptyList<Chapter>()
        val manager = mockk<DownloadManager>(relaxed = true) {
            every { getQueuedDownloadsByChapterId() } returns emptyMap()
            every { getDownloadedChapterIds(any(), any()) } returns emptySet()
            coEvery { downloadChapters(any(), any(), any(), any()) } answers { asked = secondArg() }
        }
        SeriesDownloads(manager, now.places, mockk(), mockk(), mockk()).start(now.manga(1), amount)
        return asked.map { it.id }
    }

    @Test
    fun `with the next chapter locked nobody goes on with what is open behind it`() = pinned {
        val (one) = moonrise(chapter(1, change = read), chapter(2, change = locked), chapter(3), opened = 0)
        library().getNextUnreadChapter(now.manga(1)) shouldBe null
        history().row(one.id) shouldBe null
        history().getNextChapter() shouldBe null
        next(DownloadAction.NEXT_5_CHAPTERS) shouldBe emptyList()
        // Once begun it can be read, but it still isn't downloaded
        val two = now.chaptersOf(1).single { it.name == "Chapter 2" }
        now.chapters.update(ChapterUpdate(two.id) { lastPageRead = 3 })
        library().getNextUnreadChapter(now.manga(1))?.id shouldBe two.id
        history().row(one.id) shouldBe two.id
        history().getNextChapter()?.id shouldBe two.id
        val three = now.chaptersOf(1).single { it.name == "Chapter 3" }
        next(DownloadAction.NEXT_1_CHAPTER) shouldBe listOf(three.id)
    }

    @Test
    fun `read once more, History goes on with the chapter that follows`() = pinned {
        val (one, two) = moonrise(
            chapter(1, change = read),
            chapter(2, change = read),
            chapter(3, change = read),
            chapter(4),
            opened = 0,
        )
        history().row(one.id) shouldBe two.id
        history().getNextChapter()?.id shouldBe two.id
    }

    @Test
    fun `one skipped before the place isn't gone back to, and an open upload stands for a locked one`() = pinned {
        val (_, two, _, other, four) = moonrise(
            chapter(1),
            chapter(2, change = read),
            chapter(3, change = locked),
            chapter(3, group = "Beta"),
            chapter(4),
            opened = 1,
        )
        val manga = now.manga(1)
        now.uploads.titleMode(manga).set(ChapterUploads.Mode.ONE_PER_CHAPTER.name)
        now.settings.flush()
        library().getNextUnreadChapter(manga)?.id shouldBe other.id
        history().row(two.id) shouldBe other.id
        history().getNextChapter()?.id shouldBe other.id
        next(DownloadAction.NEXT_5_CHAPTERS) shouldBe listOf(other.id, four.id)
    }

    @Test
    fun `what the series' list is filtered to doesn't change where he is`() = pinned {
        val (one, two) = moonrise(chapter(1, change = read), chapter(2), chapter(3), opened = 0)
        // Only those with a bookmark
        data.exec("UPDATE manga SET user_chapter_flags = ? WHERE id = 1", Manga.CHAPTER_SHOW_BOOKMARKED)
        library().getNextUnreadChapter(now.manga(1))?.id shouldBe two.id
        history().row(one.id) shouldBe two.id
        now.places.of(now.manga(1)).left shouldBe 2
    }

    @Test
    fun `a tray that is open notices the moment the next chapter opens`() = pinned {
        val opens = Clock.System.now() + 1.days
        val waitedFor = Channel<Instant>(Channel.UNLIMITED)
        val opened = CompletableDeferred<Unit>()
        val locked = SeriesStand(SeriesStand.Kind.UP_TO_DATE, chapter(1), changesAt = opens)
        val open = SeriesStand(SeriesStand.Kind.MIDDLE, chapter(2))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } returns 0
        mockkStatic(::waitUntil)
        try {
            coEvery { waitUntil(any()) } coAnswers {
                waitedFor.send(firstArg())
                opened.await()
            }
            val places = SeriesPlaces(
                loaders = mockk(relaxed = true) {
                    every { getManga } returns mockk { coEvery { await(1) } returns Manga.create().copy(id = 1) }
                    every { pageByPage } returns mockk(relaxed = true) { every { changes } returns emptyFlow() }
                },
                pages = mockk(),
                reader = mockk { coEvery { of(any(), any(), any(), any()) } returnsMany listOf(locked, open) },
                saved = mockk {
                    every { changes } returns emptyFlow()
                    coEvery { of(any()) } returns emptyMap()
                },
                downloadedOnly = mockk { every { changes } returns emptyFlow() },
                lists = mockk { every { changes() } returns flowOf(Unit) },
                db = data.db,
                ahead = mockk { coEvery { justRead(any()) } returns null },
            )
            val moves = Channel<SeriesStand>(Channel.UNLIMITED)
            val _ = places.follow(1, scope, width = 1, shows = emptySet()) { _, stand -> moves.send(stand) }
            withTimeout(5.seconds) {
                moves.receive() shouldBe locked
                waitedFor.receive() shouldBe opens
                opened.complete(Unit)
                moves.receive() shouldBe open
            }
        } finally {
            scope.cancel()
            unmockkStatic(::waitUntil)
            unmockkStatic(SystemClock::class)
        }
    }
}
