package neiro.live

import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import neiro.home.PageCrop
import neiro.home.SavedPage
import neiro.home.SavedPages
import neiro.reader.AutomaticMode
import neiro.reader.PageShape
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.manga.model.Manga
import java.io.File

class PageByPageTest {

    @TempDir
    lateinit var dir: File

    private val test = TestDatabase()
    private val store = AndroidPreferenceStore(FakeSharedPreferences())
    private val preferences = ReaderPreferences(store)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val automatic = AutomaticMode(
        preferences,
        store,
        SeriesSettings(test.db, FakeSharedPreferences(), scope, { false }),
    )
    private val saved by lazy { SavedPages(test.db, dir) }
    private val pageByPage by lazy { PageByPage(preferences, automatic, saved) }

    @AfterEach
    fun close() {
        scope.cancel()
        test.close()
    }

    private fun isPaged(mode: ReadingMode) =
        pageByPage.isPaged(Manga.create().copy(id = 1, viewerFlags = mode.flagValue.toLong()))

    @Test
    fun `by the series' own mode, else the default`() {
        val paged = ReadingMode.entries.filter(::isPaged)
        paged shouldBe
            listOf(ReadingMode.DEFAULT, ReadingMode.LEFT_TO_RIGHT, ReadingMode.RIGHT_TO_LEFT, ReadingMode.VERTICAL)
        preferences.defaultReadingMode.set(ReadingMode.WEBTOON.flagValue)
        ReadingMode.entries.filter(::isPaged) shouldBe paged - ReadingMode.DEFAULT
    }

    @Test
    fun `left in a strip it is one, until a mode is set for it`() = runBlocking<Unit> {
        test.manga(1)
        preferences.defaultReadingMode.set(ReadingMode.RIGHT_TO_LEFT.flagValue)
        saved.save(SavedPage(1, 1, 0.5, 3, null, PageCrop.FULL, file = null, savedAt = 1)) {}
        isPaged(ReadingMode.DEFAULT) shouldBe false
        isPaged(ReadingMode.RIGHT_TO_LEFT) shouldBe true
    }

    @Test
    fun `while the default is Automatic, what the reader opens in`() = runBlocking<Unit> {
        // A setting is kept only for a series that is there
        test.manga(1)
        val series = Manga.create().copy(id = 1, source = 1, url = "/m/1", genre = listOf("Webtoon"))
        pageByPage.isPaged(series) shouldBe false
        automatic.remember(series, PageShape.PAGES)
        pageByPage.isPaged(series) shouldBe true
    }
}
