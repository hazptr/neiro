package neiro.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import mihon.core.common.MangaOrdinal
import mihon.data.cache.ChapterCache
import neiro.uploads.SeriesLists
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** The next chapter's pages load while the one before is read, but never ahead of a page that one is missing. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChapterAheadTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The images asked for, as chapter and page, and whether the first chapter was missing one then. */
    private val asked = MutableStateFlow(emptyList<Pair<String, Boolean>>())
    private val firstChapter = CompletableDeferred<List<ReaderPage>>()

    /** The answers held back, or failing. */
    private val answers = ConcurrentHashMap<String, Deferred<Unit>>()

    private val site = mockk<HttpSource>(relaxed = true) {
        coEvery { getPageList(any()) } answers { List(3) { Page(url = "", imageUrl = "$it") } }
        coEvery { getImage(any(), any()) } coAnswers {
            val page = firstArg<ReaderPage>()
            val name = "${page.chapter.chapter.name}.${page.number}"
            val isMissing = page.chapter.chapter.id != 1L && firstChapter.await().any { !it.isIn() }
            asked.update { it + (name to isMissing) }
            answers[name]?.await()
            mockk()
        }
    }
    private val cache = mockk<ChapterCache>(relaxed = true) {
        coEvery { getPageList(any()) } returns null
        coEvery { getImageFile(any()) } returns null
    }

    private val store = InMemoryPreferenceStore()

    private fun reader() = ReaderViewModel(
        savedState = SavedStateHandle(mapOf("manga" to 1L, "chapter" to 1L)),
        appScope = scope,
        context = mockk(relaxed = true) {
            every { getSystemService(any<Class<*>>()) } returns null
        },
        sourceManager = mockk { coEvery { getOrStub(any()) } returns site },
        downloadManager = mockk(relaxed = true) {
            coEvery { isChapterDownloadedOnDisk(any(), any(), any(), any(), any()) } returns false
        },
        downloadProvider = mockk(relaxed = true),
        imageSaver = mockk(relaxed = true),
        readerPreferences = ReaderPreferences(store).apply { loadAheadOnlyOverWifi.set(false) },
        basePreferences = mockk {
            every { downloadedOnly.get() } returns false
            every { highQualityRenderer.get() } returns false
        },
        downloadPreferences = DownloadPreferences(store),
        trackPreferences = TrackPreferences(store),
        trackChapter = mockk(relaxed = true),
        getManga = mockk { coEvery { await(1L) } returns Manga.create().copy(id = 1, source = 5) },
        getChaptersByMangaId = mockk {
            coEvery { await(1L, any()) } returns List(3) {
                Chapter.create().copy(
                    id = it + 1L,
                    mangaId = 1,
                    url = "/$it",
                    name = "${it + 1}",
                    number = MangaOrdinal.parse("${it + 1}"),
                    sourceOrder =
                    9L - it,
                )
            }
        },
        getNextChapters = mockk(relaxed = true),
        upsertHistory = mockk(relaxed = true),
        updateChapter = mockk(relaxed = true),
        setMangaViewerFlags = mockk(relaxed = true),
        getIncognitoState = mockk { coEvery { await(any()) } returns true },
        libraryPreferences = LibraryPreferences(store),
        coverManager = mockk(relaxed = true),
        updateManga = mockk(relaxed = true),
        coverCache = mockk(relaxed = true),
        chapterCache = cache,
        downloadCache = mockk(relaxed = true),
        chapterAudio = mockk(relaxed = true) {
            coEvery { attachLocal(any(), any(), any()) } answers { firstArg() }
        },
        readingLog = mockk(relaxed = true),
        automaticMode = mockk(relaxed = true),
        autoTracking = mockk(relaxed = true),
        seriesPictures = mockk(relaxed = true),
    )

    private suspend fun ReaderViewModel.isAt(id: Long) = state
        .onEach { state -> state.initError?.let { throw it } }
        .map { it.viewerChapters }.filterNotNull()
        .first { it.currChapter.chapter.id == id }

    private fun ReaderPage.isIn() = status == Page.State.Ready || status is Page.State.Error

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(SeriesLists)
        every { SeriesLists.filter } returns
            mockk { every { forReader(any(), any(), any(), any()) } answers { firstArg() } }
    }

    @AfterEach
    fun close() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        Dispatchers.resetMain()
    }

    @Test
    fun `they make way for a page he goes back to`() = runBlocking<Unit> {
        val held = CompletableDeferred<Unit>()
        listOf("2.2", "2.3").forEach { answers[it] = held }
        answers["1.3"] = CompletableDeferred<Unit>().apply { completeExceptionally(IOException()) }
        val reader = reader()
        try {
            val chapters = reader.isAt(1)
            val pages = chapters.currChapter.pages!!
            firstChapter.complete(pages)
            reader.onPageSelected(pages[0])
            asked.first { it.size == 6 }

            val back = CompletableDeferred<Unit>()
            answers["1.3"] = back
            reader.onPageSelected(pages[2])
            asked.first { it.size == 7 }.last().first shouldBe "1.3"
            val next = chapters.nextChapter!!.pages!!
            next.drop(1).forEach { page -> page.statusFlow.first { it == Page.State.Queue } }

            answers.clear()
            back.complete(Unit)
            next.forEach { page -> page.statusFlow.first { it == Page.State.Ready } }
            val all = asked.value
            all.take(3).map { it.first }.toSet() shouldBe setOf("1.1", "1.2", "1.3")
            all.drop(7).map { it.first }.toSet() shouldBe setOf("2.2", "2.3")
            all.count { (_, isMissing) -> isMissing } shouldBe 0
        } finally {
            reader.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun `none is asked for twice when he opens that chapter from the list`() = runBlocking<Unit> {
        firstChapter.complete(emptyList())
        val held = CompletableDeferred<Unit>()
        answers["2.1"] = held
        val reader = reader()
        try {
            reader.onPageSelected(reader.isAt(1).currChapter.pages!![0])
            asked.first { all -> all.any { it.first == "2.1" } }
            reader.openChapter(2) { 0 } shouldBe null
            val pages = reader.isAt(2).currChapter.pages!!
            reader.onPageSelected(pages[0])
            held.complete(Unit)
            pages.forEach { page -> page.statusFlow.first { it == Page.State.Ready } }
            asked.value.count { it.first == "2.1" } shouldBe 1
        } finally {
            reader.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun `they stop when he opens another chapter from the list`() = runBlocking<Unit> {
        firstChapter.complete(emptyList())
        answers["2.1"] = CompletableDeferred<Unit>()
        val list = CompletableDeferred<Unit>()
        coEvery { site.getPageList(any()) } coAnswers {
            if (firstArg<SChapter>().url == "/2") list.await()
            List(3) { Page(url = "", imageUrl = "$it") }
        }
        val reader = reader()
        try {
            val chapters = reader.isAt(1)
            reader.onPageSelected(chapters.currChapter.pages!![0])
            asked.first { all -> all.any { it.first == "2.1" } }
            val opening = scope.launch { reader.openChapter(3) { 0 } }
            chapters.nextChapter!!.pages!![0].statusFlow.first { it == Page.State.Queue }
            list.complete(Unit)
            opening.join()
        } finally {
            reader.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }
}
