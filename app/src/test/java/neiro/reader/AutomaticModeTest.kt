package neiro.reader

import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.PreferredReadingMode

class AutomaticModeTest {

    private val test = TestDatabase()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val shared = FakeSharedPreferences()
    private val store = AndroidPreferenceStore(shared)
    private val preferences = ReaderPreferences(store)
    private val settings = SeriesSettings(test.db, FakeSharedPreferences(), scope, { false })
    private val modes = AutomaticMode(preferences, store, settings)

    @AfterEach
    fun close() {
        scope.cancel()
        test.close()
    }

    private fun series(vararg tags: String, language: String? = null, source: PreferredReadingMode? = null) =
        Manga.create().copy(
            id = 1,
            source = 1,
            url = "/m/1",
            genre = tags.toList(),
            originalLanguage = language,
            preferredReadingMode = source,
        )

    @Test
    fun `on until a mode was picked, and Mihon only ever has a mode`() {
        modes.choice.get() shouldBe AutomaticMode.AUTOMATIC
        modes.choice.set(ReadingMode.VERTICAL.flagValue)
        modes.choice.get() shouldBe ReadingMode.VERTICAL.flagValue
        preferences.defaultReadingMode.get() shouldBe ReadingMode.VERTICAL.flagValue
        modes.of(series()) shouldBe null

        modes.choice.set(AutomaticMode.AUTOMATIC)
        modes.choice.get() shouldBe AutomaticMode.AUTOMATIC
        preferences.defaultReadingMode.get() shouldBe ReadingMode.VERTICAL.flagValue
        modes.of(series()) shouldBe ReadingMode.VERTICAL
    }

    @Test
    fun `who picked a mode before keeps it, the standard one too`() {
        preferences.defaultReadingMode.set(ReadingMode.RIGHT_TO_LEFT.flagValue)
        modes.choice.get() shouldBe ReadingMode.RIGHT_TO_LEFT.flagValue
        modes.needsShape(series()) shouldBe false
    }

    @Test
    fun `the source's word, then the pages, then the tags, then the language`() {
        val tagged = series("Action", "Long Strip", language = "ja")
        modes.of(tagged) shouldBe ReadingMode.WEBTOON
        modes.of(tagged, PageShape.UNSURE) shouldBe ReadingMode.WEBTOON
        modes.of(tagged, PageShape.PAGES) shouldBe ReadingMode.RIGHT_TO_LEFT
        modes.of(tagged.copy(preferredReadingMode = PreferredReadingMode.LeftToRight), PageShape.STRIP) shouldBe
            ReadingMode.LEFT_TO_RIGHT

        modes.of(series("4-Koma", "Webtoon")) shouldBe ReadingMode.RIGHT_TO_LEFT
        modes.of(series(language = "ko")) shouldBe ReadingMode.WEBTOON
        modes.of(series(language = "ko"), PageShape.PAGES) shouldBe ReadingMode.LEFT_TO_RIGHT
        modes.of(series(language = "zh-Hant"), PageShape.PAGES) shouldBe ReadingMode.RIGHT_TO_LEFT
        modes.of(series(language = "fr")) shouldBe ReadingMode.LEFT_TO_RIGHT
        modes.of(series("Action"), PageShape.STRIP) shouldBe ReadingMode.WEBTOON
    }

    @Test
    fun `a tag for the kind stands for the language, unless there are several`() {
        modes.of(series("Manhwa")) shouldBe ReadingMode.WEBTOON
        modes.of(series("Манхва")) shouldBe ReadingMode.WEBTOON
        modes.of(series("Manga", "Manhwa", "Manhua")) shouldBe ReadingMode.RIGHT_TO_LEFT
        modes.of(series("Manhwa", language = "ja")) shouldBe ReadingMode.RIGHT_TO_LEFT
    }

    @Test
    fun `the last mode picked is what can't be told opens in`() {
        modes.choice.set(ReadingMode.CONTINUOUS_VERTICAL.flagValue)
        modes.choice.set(AutomaticMode.AUTOMATIC)
        modes.of(series()) shouldBe ReadingMode.CONTINUOUS_VERTICAL
        modes.of(series(), PageShape.STRIP) shouldBe ReadingMode.CONTINUOUS_VERTICAL
        modes.of(series(), PageShape.PAGES) shouldBe ReadingMode.RIGHT_TO_LEFT
    }

    @Test
    fun `looked at once, and Home hears of it`() = runBlocking<Unit> {
        test.manga(1, url = "/m/1")
        val before = modes.changes.first()
        modes.needsShape(series()) shouldBe true
        modes.remember(series(), PageShape.STRIP)
        settings.flush()
        modes.needsShape(series()) shouldBe false
        modes.of(series()) shouldBe ReadingMode.WEBTOON
        (modes.changes.first() == before) shouldBe false
        modes.needsShape(series(source = PreferredReadingMode.LongStrip).copy(url = "/m/2")) shouldBe false
    }
}
