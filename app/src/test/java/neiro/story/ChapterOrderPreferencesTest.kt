package neiro.story

import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import neiro.chapters.ChapterSettings
import neiro.db.TestDatabase
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga

class ChapterOrderPreferencesTest {

    private val appSort = Manga.CHAPTER_SORTING_SOURCE or Manga.CHAPTER_SORT_DESC
    private val ownSort = Manga.CHAPTER_SORTING_NUMBER or Manga.CHAPTER_SORT_ASC
    private val otherSort = Manga.CHAPTER_SORTING_ALPHABET or Manga.CHAPTER_SORT_DESC

    private val plain = manga(1, appSort)
    private val sorted = manga(2, ownSort)
    private val other = manga(3, otherSort)
    private val chosen = manga(4, ownSort)
    private val library = listOf(plain, sorted, other, chosen)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val t = TestDatabase()
    private val shared = FakeSharedPreferences()
    private val libraryPreferences = LibraryPreferences(AndroidPreferenceStore(shared))
    private val settings = SeriesSettings(t.db, shared, scope, { false })
    private val preferences = ChapterOrderPreferences(shared, settings, libraryPreferences)

    @AfterEach
    fun tearDown() {
        scope.cancel()
        t.close()
    }

    private fun manga(id: Long, flags: Long) =
        Manga.create().copy(id = id, source = 1, url = "/m/$id", chapterFlags = flags)

    /** [chosen] is from your place by its own choice, the others go by the default. */
    private suspend fun fill() {
        library.forEach {
            t.manga(it.id, favorite = true)
            t.exec("UPDATE manga SET user_chapter_flags = ? WHERE id = ?", it.chapterFlags, it.id)
        }
        preferences.set(chosen, true)
        fromPlace() shouldBe listOf(true, false, false, true)
    }

    private fun fromPlace() = library.map(preferences::isFromPlace)

    private suspend fun setAsDefault(manga: Manga, applyToExisting: Boolean = false) = ChapterSettings(
        thumbnails = mockk(relaxed = true),
        languages = mockk(relaxed = true),
        order = preferences,
        locked = mockk(relaxed = true),
        uploads = mockk(),
        mangas = mockk(),
        library = libraryPreferences,
        defaultFlags = mockk(relaxed = true),
        appScope = scope,
    ).setAsDefault(manga, applyToExisting)

    @Test
    fun `a sort of its own as the default changes no library series`() = runBlocking<Unit> {
        fill()
        setAsDefault(sorted)
        preferences.byDefault.get() shouldBe false
        fromPlace() shouldBe listOf(true, false, false, true)
    }

    @Test
    fun `from your place with another sort as the default changes no library series`() = runBlocking<Unit> {
        fill()
        setAsDefault(chosen)
        preferences.byDefault.get() shouldBe true
        fromPlace() shouldBe listOf(true, false, false, true)
    }

    @Test
    fun `back to from your place as the default changes no library series`() = runBlocking<Unit> {
        fill()
        preferences.byDefault.set(false)
        fromPlace() shouldBe listOf(false, false, false, true)
        setAsDefault(chosen)
        preferences.byDefault.get() shouldBe true
        fromPlace() shouldBe listOf(false, false, false, true)
    }

    @Test
    fun `the same default again stores nothing`() = runBlocking<Unit> {
        fill()
        setAsDefault(plain)
        fromPlace() shouldBe listOf(true, false, false, true)
        t.column("SELECT url FROM neiro_series_setting") shouldBe listOf(chosen.url)
    }

    @Test
    fun `applied to existing, every library series follows`() = runBlocking<Unit> {
        fill()
        setAsDefault(sorted, applyToExisting = true)
        t.column("SELECT url FROM neiro_series_setting") shouldBe emptyList()
        // Mihon gives them the sort
        library.map { preferences.isFromPlace(it.copy(chapterFlags = ownSort)) } shouldBe List(4) { false }
    }
}
