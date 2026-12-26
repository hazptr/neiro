package neiro.live

import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import neiro.home.PageCrop
import neiro.home.SavedPage
import neiro.home.SavedPages
import neiro.series.FakeSharedPreferences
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
    private val preferences = ReaderPreferences(AndroidPreferenceStore(FakeSharedPreferences()))
    private val saved by lazy { SavedPages(test.db, dir) }
    private val pageByPage by lazy { PageByPage(preferences, saved) }

    @AfterEach
    fun close() = test.close()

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
        saved.save(SavedPage(1, 1, 0.5, 3, null, PageCrop.FULL, file = null, savedAt = 1)) {}
        isPaged(ReadingMode.DEFAULT) shouldBe false
        isPaged(ReadingMode.RIGHT_TO_LEFT) shouldBe true
    }
}
