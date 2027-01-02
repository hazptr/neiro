package neiro.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import mihon.core.common.MangaOrdinal
import mihon.data.cache.ChapterCache
import neiro.network.AsksUser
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

/** Who may be asked for a site's check: whoever opens a chapter, not one that is loaded ahead. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChapterAskTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Those the site has a check for: only a request that may ask gets past it. */
    private val checked = ConcurrentHashMap.newKeySet<String>()

    /** What the user answers when he is asked. */
    private var passes = true
    private val shows = MutableStateFlow(emptyList<String>())
    private val shown get() = shows.value

    private fun answer(what: String): Unit = synchronized(checked) {
        if (what !in checked) return
        val asker = AsksUser.here()
        if (asker?.mayAsk == true) {
            shows.value += what
            if (passes) {
                checked -= what
                return
            }
            asker.turnDown()
        }
        throw IOException("Check")
    }

    private val site = mockk<HttpSource>(relaxed = true) {
        coEvery { getPageList(any()) } answers {
            answer("list of ${firstArg<SChapter>().name}")
            List(3) { Page(url = "", imageUrl = "$it") }
        }
        coEvery { getImage(any(), any()) } answers {
            answer("page of ${firstArg<ReaderPage>().chapter.chapter.name}")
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

    private suspend fun ReaderPage.ends() = statusFlow.first { it == Page.State.Ready || it is Page.State.Error }

    /** Reads the first chapter to its end, with the next one loaded ahead. The site has checks for [checks]. */
    private fun reading(vararg checks: String, block: suspend (reader: ReaderViewModel, next: ReaderChapter) -> Unit) =
        runBlocking {
            checked += checks
            val reader = reader()
            try {
                val chapters = reader.isAt(1)
                chapters.currChapter.pages!!.forEach {
                    reader.onPageSelected(it)
                    it.ends()
                }
                val next = chapters.nextChapter!!
                next.stateFlow.first { it is ReaderChapter.State.Loaded || it is ReaderChapter.State.Error }
                block(reader, next)
            } finally {
                reader.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }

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
    fun `its pages ask nobody until he is in it`() = reading("page of 2") { reader, next ->
        val first = next.pages!![0]
        next.pageLoader!!.loadPage(first)
        (first.ends() is Page.State.Error) shouldBe true
        shown shouldBe emptyList()

        reader.onPageSelected(first)
        first.statusFlow.first { it == Page.State.Ready }
        shown shouldBe listOf("page of 2")
    }

    @Test
    fun `nor does its list, until he goes on from the last page`() = reading("list of 2") { reader, next ->
        // As each of the last pages does
        reader.preload(next)
        (next.state is ReaderChapter.State.Error) shouldBe true
        shown shouldBe emptyList()

        next.asker.seen()
        reader.preload(next)
        (next.state is ReaderChapter.State.Loaded) shouldBe true
        shown shouldBe listOf("list of 2")
    }

    @Test
    fun `Cancel is for the chapter it was shown for, until Retry`() = reading("list of 2") { reader, next ->
        passes = false
        next.asker.seen()
        reader.preload(next)
        // Back to the last page and on again
        next.asker.seen()
        reader.preload(next)
        shown shouldBe listOf("list of 2")

        // The one he reads asks still
        checked += "page of 1"
        val here = reader.state.value.viewerChapters!!.currChapter
        val page = here.pages!![1]
        page.status = Page.State.Error(IOException())
        here.pageLoader!!.loadPage(page)
        shows.first { it.size == 2 }
        shown shouldBe listOf("list of 2", "page of 1")

        // As the button on the way to it does
        passes = true
        next.asker.again()
        reader.preload(next)
        (next.state is ReaderChapter.State.Loaded) shouldBe true
        shown shouldBe listOf("list of 2", "page of 1", "list of 2")
    }
}
