package neiro.related

import io.kotest.matchers.shouldBe
import neiro.related.RelatedTitlesSheetViewModel.Chip
import neiro.related.RelatedTitlesSheetViewModel.Result
import neiro.related.RelatedTitlesSheetViewModel.State
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga

/**
 * The sheet's state rules. The ViewModel itself runs on Android's main dispatcher and a dozen Mihon interactors, which
 * no test in the app sets up.
 */
class RelatedTitlesSheetStateTest {

    private val old = Result.Success(titles("/a"))
    private val keyword = Chip.Keyword("word")

    @Test
    fun `a reread replaces the answer it read for`() {
        val state = State(results = mapOf(Chip.Source to old))

        state.reread(Chip.Source, seen = old, stored = titles("/b")).results[Chip.Source] shouldBe
            Result.Success(titles("/b"))
    }

    @Test
    fun `a reread leaves a chip that is refreshing`() {
        val state = State(results = mapOf(Chip.Source to old), refreshingChips = setOf(Chip.Source))

        state.reread(Chip.Source, seen = old, stored = titles("/b")) shouldBe state
    }

    @Test
    fun `a reread leaves a chip that got a newer answer while the store was read`() {
        // The refresh began and ended while the reread was reading: equal titles, but not the answer it read for
        val refreshed = Result.Success(titles("/a"))
        val state = State(results = mapOf(Chip.Source to refreshed))

        state.reread(Chip.Source, seen = old, stored = titles("/stale")) shouldBe state
    }

    @Test
    fun `a reread of a gone section drops its answer`() {
        val state = State(results = mapOf(Chip.Source to old, keyword to Result.Success(titles("/k"))))

        state.reread(Chip.Source, seen = old, stored = null).results shouldBe
            mapOf(keyword to Result.Success(titles("/k")))
    }

    @Test
    fun `the source chip refreshes only when something can fetch its list`() {
        val state = State(canRefresh = true, sourceRefreshable = false)

        state.canRefresh(Chip.Source) shouldBe false
        state.canRefresh(keyword) shouldBe true
        state.copy(sourceRefreshable = true).canRefresh(Chip.Source) shouldBe true
        state.copy(canRefresh = false).canRefresh(keyword) shouldBe false
        state.canRefresh(null) shouldBe false
    }

    private fun titles(vararg urls: String) = urls.map { Manga.create().copy(url = it, source = 1) }
}
