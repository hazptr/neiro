package neiro.readinglog

import android.content.Context
import android.media.AudioManager
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel
import eu.kanade.tachiyomi.ui.reader.loader.ChapterLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.slot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mihon.core.common.MangaOrdinal
import neiro.db.TestDatabase
import neiro.uploads.Duplicates
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.data.history.HistoryRepositoryImpl
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.history.interactor.UpsertHistory
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource

class SittingRecorderTest {

    private val t = TestDatabase()
    private val log = ReadingLog(t.db)
    private val scope = CoroutineScope(Job() + Dispatchers.IO)
    private val recorder = SittingRecorder(log, scope)
    private var now = Instant.parse("2026-12-25T20:00:00Z")

    init {
        runBlocking {
            t.manga(1)
            t.chapter(1, 1)
            t.chapter(2, 1)
        }
    }

    @AfterEach
    fun close() = t.close()

    /** Reads [chapter] for [time], showing [pages] of its ten. */
    private fun read(chapter: Long, time: Duration, vararg pages: Int) {
        pages.forEach { recorder.shown(chapter, it, last = 9) }
        now += time
        recorder.read(chapter, now, time.inWholeMilliseconds)
    }

    /** Chapter, seconds, pages, finished. */
    private suspend fun sittings(): List<List<String?>> {
        scope.coroutineContext.job.children.toList().joinAll()
        return t.rows(
            "SELECT chapter_url, duration / 1000, pages, finished FROM neiro_read_sitting ORDER BY started_at",
            4,
        )
    }

    @Test
    fun `under ten seconds isn't reading, whatever was shown`(): Unit = runBlocking {
        read(1, 9.seconds, 0, 9)
        sittings().shouldBeEmpty()
        read(2, 10.seconds, 0)
        sittings() shouldBe listOf(listOf("/c/2", "10", "1", "0"))
    }

    @Test
    fun `counts different pages, and finishes on the last one`(): Unit = runBlocking {
        read(1, 60.seconds, 0, 1, 0, 1, 2)
        read(2, 60.seconds, 8, 9)
        sittings() shouldBe listOf(listOf("/c/1", "60", "3", "0"), listOf("/c/2", "60", "2", "1"))
    }

    @Test
    fun `the next chapter's page shown before this one's time is the next one's`(): Unit = runBlocking {
        recorder.shown(2, 0, last = 9)
        read(1, 60.seconds, 8, 9)
        read(2, 60.seconds, 1)
        sittings() shouldBe listOf(listOf("/c/1", "60", "2", "1"), listOf("/c/2", "60", "2", "0"))
    }

    @Test
    fun `a short break goes on with the sitting, also when only the rest is short`(): Unit = runBlocking {
        read(1, 60.seconds, 0, 1)
        now += 4.minutes
        read(1, 5.seconds, 1, 9)
        sittings() shouldBe listOf(listOf("/c/1", "65", "3", "1"))
    }

    @Test
    fun `a long break starts another, on the page that was open`(): Unit = runBlocking {
        read(1, 60.seconds, 0, 9)
        now += 5.minutes
        read(1, 60.seconds)
        sittings() shouldBe listOf(listOf("/c/1", "60", "2", "1"), listOf("/c/1", "60", "1", "0"))
    }

    @Test
    fun `reading a chapter again is another sitting`(): Unit = runBlocking {
        repeat(2) {
            read(1, 60.seconds, 0, 9)
            read(2, 60.seconds, 0)
        }
        sittings().map { it[0] to it[3] } shouldBe
            listOf("/c/1" to "1", "/c/2" to "0", "/c/1" to "1", "/c/2" to "0")
    }

    /** Opens chapter 1 in Mihon's reader, shows its last page and leaves after a minute. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun readerLeft(
        incognito: Boolean,
        downloads: DownloadManager = mockk(relaxed = true) { every { getQueuedDownloadOrNull(any()) } returns null },
        chapters: List<Chapter> = listOf(Chapter.create().copy(id = 1, mangaId = 1, url = "/c/1")),
        updateChapter: UpdateChapter = mockk(relaxed = true),
        takesDuplicates: Boolean = false,
    ) = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkConstructor(ChapterLoader::class)
        var model: Job? = null
        try {
            coEvery { anyConstructed<ChapterLoader>().loadChapter(any()) } answers {
                val chapter = firstArg<ReaderChapter>()
                chapter.state = ReaderChapter.State.Loaded(List(3) { ReaderPage(it).apply { this.chapter = chapter } })
            }
            val reader = ReaderViewModel(
                savedState = SavedStateHandle(mapOf("manga" to 1L, "chapter" to 1L)),
                appScope = scope,
                context = mockk<Context>(relaxed = true) {
                    every { getSystemService(any<Class<*>>()) } returns mockk<AudioManager>(relaxed = true)
                    every { getSystemService(any<String>()) } returns mockk<AudioManager>(relaxed = true)
                },
                sourceManager = mockk(relaxed = true),
                downloadManager = downloads,
                downloadProvider = mockk(relaxed = true),
                imageSaver = mockk(relaxed = true),
                readerPreferences = ReaderPreferences(InMemoryPreferenceStore()),
                basePreferences = mockk(relaxed = true) {
                    coEvery { downloadedOnly.get() } returns false
                    coEvery { highQualityRenderer.get() } returns false
                },
                downloadPreferences = mockk(relaxed = true) {
                    coEvery { autoDownloadWhileReading.get() } returns 0
                    coEvery { removeAfterReadSlots.get() } returns if (takesDuplicates) 0 else -1
                },
                trackPreferences = mockk(relaxed = true) { coEvery { autoUpdateTrack.get() } returns false },
                trackChapter = mockk(relaxed = true),
                getManga = mockk<GetManga> { coEvery { await(1) } returns Manga.create().copy(id = 1, url = "/m/1") },
                upsertHistory = UpsertHistory(HistoryRepositoryImpl(t.database, log, t.edits)),
                updateChapter = updateChapter,
                setMangaViewerFlags = mockk(relaxed = true),
                getIncognitoState = mockk<GetIncognitoState> { coEvery { await(any()) } returns incognito },
                libraryPreferences = mockk(relaxed = true) {
                    coEvery { markDuplicateReadChapterAsRead.get() } returns
                        setOf(LibraryPreferences.MARK_DUPLICATE_CHAPTER_READ_EXISTING).filter {
                            takesDuplicates
                        }.toSet()
                },
                coverManager = mockk(relaxed = true),
                updateManga = mockk(relaxed = true),
                coverCache = mockk(relaxed = true),
                chapterCache = mockk(relaxed = true),
                chapterAudio = mockk(relaxed = true),
                readingLog = log,
                automaticMode = mockk(relaxed = true) { every { of(any()) } returns null },
                autoTracking = mockk(relaxed = true),
                seriesPictures = mockk(),
                readingList = mockk {
                    coEvery { of(any(), 1) } returns chapters.take(1)
                    coEvery { duplicates(any(), any()) } answers {
                        Duplicates(chapters, emptySet()).others(secondArg())
                    }
                },
            )
            model = reader.viewModelScope.coroutineContext.job
            val open = withTimeout(10_000) { reader.state.first { it.viewerChapters != null || it.initError != null } }
            open.initError?.let { throw it }
            reader.onPageSelected(open.viewerChapters!!.currChapter.pages!!.last())
            ReaderViewModel::class.java.getDeclaredField("chapterReadStartTime").apply { isAccessible = true }
                .set(reader, TimeSource.Monotonic.markNow() - 60.seconds)
            reader.saveHistory()
            val written = sittings()
            t.column("SELECT count(*) FROM history") shouldBe listOf(if (incognito) "0" else "1")
            written
        } finally {
            model?.cancelAndJoin()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `the reader writes a sitting where it writes history`() {
        readerLeft(incognito = false) shouldBe listOf(listOf("/c/1", "60", "1", "1"))
    }

    @Test
    fun `a queued chapter is taken out while it is read, unless it is to stay`() {
        val queued = mockk<Download>()
        listOf(false, true).forEach { isStaying ->
            val downloads = mockk<DownloadManager>(relaxed = true) {
                every { getQueuedDownloadOrNull(1) } returns queued
                every { staysQueued(queued) } returns isStaying
            }
            val _ = readerLeft(incognito = true, downloads)
            coVerify(exactly = if (isStaying) 0 else 1) { downloads.cancelQueuedDownloads(listOf(queued)) }
        }
    }

    @Test
    fun `another group's upload of a finished chapter is marked and deleted with it, its second part isn't`() {
        fun upload(id: Long, name: String, group: String) = Chapter.create().copy(
            id = id,
            mangaId = 1,
            url = "/c/$id",
            name = name,
            number = MangaOrdinal("12"),
            scanlators = listOf(group),
        )
        val deleted = slot<List<Chapter>>()
        val marked = slot<List<ChapterUpdate>>()
        val downloads = mockk<DownloadManager>(relaxed = true) {
            every { getQueuedDownloadOrNull(any()) } returns null
            coEvery { enqueueChaptersToDelete(capture(deleted), any()) } returns Unit
        }
        val updateChapter = mockk<UpdateChapter>(relaxed = true) {
            coEvery { awaitAll(capture(marked)) } returns Unit
        }
        val chapters = listOf(
            upload(1, "Chapter 12 Part 1: The Storm", "A"),
            upload(2, "Chapter 12 Part 2: The Storm", "A"),
            upload(3, "Ch. 12 Part 1", "B"),
        )
        val _ = readerLeft(incognito = false, downloads, chapters, updateChapter, takesDuplicates = true)
        deleted.captured.map { it.id } shouldBe listOf(1L, 3L)
        marked.captured.map { it.id } shouldBe listOf(3L)
    }

    @Test
    fun `incognito writes nothing`() {
        readerLeft(incognito = true).shouldBeEmpty()
    }
}
