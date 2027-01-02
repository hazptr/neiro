package neiro.chapters

import eu.kanade.domain.chapter.model.applyFilters
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import eu.kanade.tachiyomi.util.chapter.getNextUnread
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mihon.core.common.MangaOrdinal
import neiro.db.TestDatabase
import neiro.downloads.KeptChapters
import neiro.preview.ChapterLanguagePreferences
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import neiro.uploads.ChapterUploadsPreferences
import neiro.uploads.SeriesListFilter
import neiro.uploads.SeriesLists
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.TriState
import tachiyomi.core.common.preference.TriState.DISABLED
import tachiyomi.core.common.preference.TriState.ENABLED_IS
import tachiyomi.core.common.preference.TriState.ENABLED_NOT
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

@Timeout(60)
class LockedFilterPreferencesTest {

    private val now = Clock.System.now()
    private val chapters = listOf(
        chapter(1, ContentAccess.Open),
        chapter(2, ContentAccess.Unlocked),
        chapter(3, ContentAccess.Scheduled(now - 1.hours)),
        chapter(4, ContentAccess.Locked),
        chapter(5, ContentAccess.Scheduled(now + 1.hours)),
        chapter(6, ContentAccess.Open, "\uD83D\uDD12 Chapter 6"),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val t = TestDatabase()
    private val shared = FakeSharedPreferences()
    private val settings = SeriesSettings(t.db, shared, scope, { false })
    private val preferences = LockedFilterPreferences(shared, settings)

    private val lists = SeriesListFilter(
        ChapterUploadsPreferences(AndroidPreferenceStore(shared), settings),
        ChapterLanguagePreferences(shared, settings),
        preferences,
        KeptChapters(t.db, scope),
        mockk { every { getDownloadedChapterIds(any(), any(), any(), any()) } returns emptySet() },
        mockk { coEvery { getMangaById(4) } returns manga(4) },
    )

    private val inLibrary = manga(1)
    private val choosing = manga(2)
    private val browsed = manga(3)
    private val current = manga(4)
    private val all = listOf(inLibrary, choosing, browsed, current)

    init {
        runBlocking {
            all.forEach { t.manga(it.id, url = it.url, source = it.source, favorite = it.id <= 2) }
        }
    }

    @AfterEach
    fun close() {
        scope.cancel()
        t.close()
    }

    private fun manga(id: Long) = Manga.create().copy(id = id, source = 7, url = "/series/$id")

    private fun chapter(id: Long, access: ContentAccess, name: String = "Chapter $id") =
        Chapter.create().copy(id = id, url = "/$id", name = name, contentAccess = access)

    private fun <T> withFilter(manga: Manga, filter: TriState, block: () -> T): T {
        preferences.set(manga, filter)
        mockkObject(SeriesLists)
        every { SeriesLists.filter } returns lists
        return block()
    }

    @Test
    fun `the reader skips hidden ones, but not the one opened, and only when it skips filtered`() {
        fun read(filter: TriState, skips: Boolean, id: Long = 1) = withFilter(current, filter) {
            lists.forReader(chapters, current, id, skips).map { it.id }
        }
        read(ENABLED_NOT, skips = true) shouldBe listOf(1L, 2L, 3L)
        read(ENABLED_NOT, skips = true, id = 5) shouldBe listOf(1L, 2L, 3L, 5L)
        read(ENABLED_IS, skips = true) shouldBe listOf(1L, 4L, 5L, 6L)
        read(ENABLED_NOT, skips = false) shouldBe chapters.map { it.id }
        read(DISABLED, skips = true) shouldBe chapters.map { it.id }
    }

    @Test
    fun `the next unread chapter is one the filter leaves`(): Unit = withFilter(current, ENABLED_IS) {
        val ascending = current.copy(chapterFlags = Manga.CHAPTER_SORT_ASC or Manga.CHAPTER_SORTING_ALPHABET)
        // Its name starts with the lock, so it sorts last
        chapters.applyFilters(ascending, false, mockk()).map { it.id } shouldBe listOf(4L, 5L, 6L)
        chapters.getNextUnread(ascending, false, mockk())?.id shouldBe 4L
        val items = chapters.map { ChapterList.Item(it, Download.State.NOT_DOWNLOADED) }
        items.getNextUnread(ascending, false)?.id shouldBe 4L
    }

    @Test
    fun `a row of the open page keeps its other uploads, and the page follows a changed setting`() = runBlocking<Unit> {
        val uploads = listOf(
            chapter(1, ContentAccess.Open).copy(number = MangaOrdinal.parse("1"), scanlators = listOf("A")),
            chapter(
                2,
                ContentAccess.Open,
                "Chapter 1",
            ).copy(number = MangaOrdinal.parse("1"), scanlators = listOf("B")),
            chapter(3, ContentAccess.Locked).copy(number = MangaOrdinal.parse("2"), scanlators = listOf("A")),
        ).map { ChapterList.Item(it, Download.State.NOT_DOWNLOADED) }
        val page = Channel<List<Pair<Long, List<Long>>>>()
        preferences.set(current, ENABLED_NOT)
        val open = launch {
            lists.settings(current.id).collect { settings ->
                val state = MangaViewModel.State.Success(
                    manga = current,
                    source = mockk(),
                    sourceName = "",
                    isFromSource = true,
                    chapters = uploads,
                    availableScanlators = emptySet(),
                    excludedScanlators = emptySet(),
                    listFilter = settings,
                )
                val rows = state.processedChapters.map { row -> row.id to row.others.map { it.id } }
                page.send(rows.sortedBy { (id) -> id })
            }
        }
        // The state of before a change may come first
        page.receiveUntil(listOf(1L to listOf(2L)))
        preferences.set(current, DISABLED)
        page.receiveUntil(listOf(1L to listOf(2L), 3L to emptyList()))
        preferences.set(current, ENABLED_IS)
        page.receiveUntil(listOf(3L to emptyList()))
        open.cancel()
    }

    @Test
    fun `it is off by default, and kept by series`() = runBlocking<Unit> {
        all.map(preferences::filter) shouldBe List(4) { DISABLED }
        preferences.set(current, ENABLED_NOT)
        settings.flush()
        val again = LockedFilterPreferences(shared, SeriesSettings(t.db, shared, scope, { false }))
        all.map(again::filter) shouldBe listOf(DISABLED, DISABLED, DISABLED, ENABLED_NOT)
        again.reset(current)
        again.filter(current) shouldBe DISABLED
    }

    @Test
    fun `set as default is for new series, and library ones keep theirs`() = runBlocking<Unit> {
        preferences.set(choosing, ENABLED_IS)
        preferences.set(current, ENABLED_NOT)
        preferences.setAsDefault(current, applyToExisting = false)
        all.map(preferences::filter) shouldBe listOf(DISABLED, ENABLED_IS, ENABLED_NOT, ENABLED_NOT)
        // Off is a choice of its own now
        preferences.set(current, DISABLED)
        preferences.filter(current) shouldBe DISABLED
    }

    @Test
    fun `set as default for existing series too`() = runBlocking<Unit> {
        preferences.set(choosing, ENABLED_IS)
        preferences.set(current, ENABLED_NOT)
        preferences.setAsDefault(current, applyToExisting = true)
        all.map(preferences::filter) shouldBe List(4) { ENABLED_NOT }
    }

    @Test
    fun `a migration takes it along, and off too`() = runBlocking<Unit> {
        preferences.set(inLibrary, ENABLED_NOT)
        settings.flush()
        preferences.copy(inLibrary, browsed)
        settings.flush()
        preferences.filter(browsed) shouldBe ENABLED_NOT
        preferences.copy(choosing, browsed)
        settings.flush()
        preferences.filter(browsed) shouldBe DISABLED
    }

    /** Fails by the class's timeout when [expected] never comes. */
    private suspend fun <T> Channel<T>.receiveUntil(expected: T) {
        while (receive() != expected) continue
    }
}
