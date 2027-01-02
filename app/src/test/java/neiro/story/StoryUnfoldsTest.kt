package neiro.story

import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import mihon.core.common.MangaOrdinal
import neiro.look.Item
import neiro.look.Layout
import neiro.look.ListUnfolds
import neiro.look.LookMotion
import neiro.place.SeriesStand
import neiro.place.SeriesStand.Kind
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

/** Twenty chapters of which ten are read, each row 100 high, after two items; the screen is 1000 high. */
class StoryUnfoldsTest {
    private fun chapter(id: Int) = Chapter.create().copy(
        id = id.toLong(),
        number = MangaOrdinal.parse(id.toString()),
        read =
        id <= 10,
    )

    private fun list(open: Boolean) = StoryList.of(
        (1..20).map { ChapterList.Item(chapter(it), Download.State.NOT_DOWNLOADED) },
        descending = false,
        SeriesStand(Kind.MIDDLE, chapter(11)),
        fromPlace = true,
        open = open,
    )

    private var layout = Layout(emptyList(), 1000)

    private fun TestScope.unfolds() =
        ListUnfolds { layout }.apply { begin(backgroundScope, LookMotion(), leastRow = 50f) }

    /** The chapters with these [ids] from [top] on, the first of them the item [first]. */
    private fun shows(ids: Iterable<Int>, top: Int, first: Int = 2) {
        layout = Layout(ids.mapIndexed { at, id -> Item(first + at, top + at * 100, 100, "chapter-$id") }, 1000)
    }

    @Test
    fun `only as many are listed on their way in as can be seen`() = runTest {
        shows(11..18, top = 200)
        val part = list(open = false).foldPart(unfolds(), at = 2, isOpening = true)!!
        // 800 are left under the word, and a row is 50 high at least
        part.rows shouldBe 10
        part.isOver(9) shouldBe false
        part.isOver(10) shouldBe true
    }

    @Test
    fun `its height is what lies between, and is kept when that has gone`() = runTest {
        val unfolds = unfolds()
        shows(11..18, top = 200)
        val part = list(open = false).foldPart(unfolds, at = 2, isOpening = true)!!
        shows(1..14, top = 200)
        part.height(unfolds) shouldBe 1000
        part.startOf(3, unfolds) shouldBe 300
        // Scrolled past the first of them
        shows(5..14, top = -100, first = 6)
        part.height(unfolds) shouldBe 1000
        part.startOf(4, unfolds) shouldBe 400
        part.startOf(10, unfolds) shouldBe null
    }

    @Test
    fun `they fold where the rest fills the screen`() = runTest {
        // Ten rows of 50 at least are left for 500
        shows(1..5, top = 500)
        val part = list(open = true).foldPart(unfolds(), at = 2, isOpening = false)!!
        part.rows shouldBe 5
        // Not for 900
        shows(1..9, top = 100)
        list(open = true).foldPart(unfolds(), at = 2, isOpening = false) shouldBe null
    }

    @Test
    fun `without their first in sight they are gone at once`() = runTest {
        shows(3..12, top = 0, first = 4)
        list(open = true).foldPart(unfolds(), at = 2, isOpening = false) shouldBe null
    }
}
