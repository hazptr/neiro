package neiro.preview

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import neiro.library.SeriesKey
import neiro.preview.ChapterLanguageDisplay.CODE
import neiro.preview.ChapterLanguageDisplay.HIDDEN
import neiro.preview.ChapterLanguageDisplay.NAME
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga

class ChapterLanguageSettingsTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opened = mutableListOf<TestDatabase>()

    @AfterEach
    fun tearDown() {
        scope.cancel()
        opened.forEach { it.close() }
    }

    private fun manga(id: Long) = Manga.create().copy(id = id, source = 7, url = "/series/$id")

    private val inLibrary = manga(1)
    private val codeInLibrary = manga(2)
    private val browsed = manga(3)
    private val current = manga(4)

    private fun database() = TestDatabase().also { t ->
        opened += t
        runBlocking {
            listOf(inLibrary, codeInLibrary, browsed, current).forEach {
                t.manga(it.id, url = it.url, source = it.source, favorite = it == inLibrary || it == codeInLibrary)
            }
        }
    }

    private fun TestDatabase.settings() = SeriesSettings(db, FakeSharedPreferences(), scope, { false })

    private fun ChapterLanguagePreferences.displays() =
        listOf(inLibrary, codeInLibrary, browsed, current).map(::display)

    private suspend fun TestDatabase.choices() = rows(
        "SELECT url, value FROM neiro_series_setting WHERE name = 'chapter_language_display' ORDER BY url",
        2,
    ).associate { it[0] to it[1] }

    @Test
    fun `the display and hidden languages are series settings, read again after a restart`() = runBlocking<Unit> {
        val t = database()
        val settings = t.settings()
        val appPreferences = FakeSharedPreferences()
        val preferences = ChapterLanguagePreferences(appPreferences, settings)
        preferences.display(current) shouldBe ChapterLanguageDisplay.NAME
        preferences.setDisplay(current, ChapterLanguageDisplay.CODE)
        preferences.hidden(current).set(setOf("es", "en"))
        preferences.setDisplay(browsed, ChapterLanguageDisplay.NAME)
        settings.flush()

        val again = ChapterLanguagePreferences(appPreferences, t.settings())
        again.display(current) shouldBe ChapterLanguageDisplay.CODE
        again.hidden(current).get() shouldBe setOf("en", "es")
        // A choice equal to the default isn't kept
        again.title(browsed).isSet() shouldBe false
        settings.all()[SeriesSettings.Slot(SeriesKey.of(current), SeriesSettings.CHAPTER_LANGUAGES_HIDDEN)] shouldBe
            """["en","es"]"""
    }

    @Test
    fun `reset makes the title follow the default display and hide no language`() = runBlocking<Unit> {
        val t = database()
        val preferences = ChapterLanguagePreferences(FakeSharedPreferences(), t.settings())
        preferences.setDisplay(current, ChapterLanguageDisplay.HIDDEN)
        preferences.hidden(current).set(setOf("es"))
        preferences.reset(current)
        preferences.display(current) shouldBe ChapterLanguageDisplay.NAME
        preferences.hidden(current).get() shouldBe emptySet()
    }

    @Test
    fun `set as default without apply to existing keeps library titles as they are`() = runBlocking<Unit> {
        val t = database()
        val appPreferences = FakeSharedPreferences()
        val preferences = ChapterLanguagePreferences(appPreferences, t.settings())
        preferences.setDisplay(codeInLibrary, ChapterLanguageDisplay.CODE)
        preferences.setDisplay(current, ChapterLanguageDisplay.HIDDEN)
        preferences.hidden(current).set(setOf("es"))
        preferences.setAsDefault(current, applyToExisting = false)

        preferences.defaultDisplay.get() shouldBe "hidden"
        appPreferences.getString(ChapterLanguagePreferences.DEFAULT_KEY, null) shouldBe "hidden"
        preferences.displays() shouldBe listOf(NAME, CODE, HIDDEN, HIDDEN)
        t.choices() shouldBe mapOf(inLibrary.url to "name", codeInLibrary.url to "code")
        // Hidden languages aren't part of the default
        preferences.hidden(current).get() shouldBe setOf("es")
    }

    @Test
    fun `set as default with apply to existing makes library titles follow it`() = runBlocking<Unit> {
        val t = database()
        val preferences = ChapterLanguagePreferences(FakeSharedPreferences(), t.settings())
        preferences.setDisplay(codeInLibrary, ChapterLanguageDisplay.CODE)
        preferences.setDisplay(browsed, ChapterLanguageDisplay.HIDDEN)
        preferences.setDisplay(current, ChapterLanguageDisplay.CODE)
        preferences.setAsDefault(current, applyToExisting = true)

        preferences.displays() shouldBe listOf(CODE, CODE, HIDDEN, CODE)
        t.choices() shouldBe mapOf(browsed.url to "hidden")
    }
}
