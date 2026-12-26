package neiro.home

import io.kotest.matchers.shouldBe
import io.mockk.mockk
import neiro.discover.TryNextSeries
import neiro.discover.TryNextSeries.Reason
import neiro.library.SeriesKey
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaCover

class TryNextTrayTest {

    private val cover = mockk<MangaCover>()
    private val like = Reason.Like(mockk())
    private val own = Reason.NotStarted(4)

    private fun series(id: Long, reason: Reason) =
        TryNextSeries(id, SeriesKey(0, "/$id"), "Series $id", cover, reason)

    private fun List<TryNextSeries>.ids() = map { it.mangaId }

    private val open = series(2, like)
    private val row = listOf(series(1, like), open, series(3, own))

    @Test
    fun `the row stays as it is while the open one is in it`() {
        row.keeping(open, 0) shouldBe row
    }

    @Test
    fun `one added from its tray keeps its place and reason`() {
        val gone = row - open
        gone.keeping(open, 1) shouldBe row
        // It waits as one of the user's own by now, somewhere else
        (gone + series(2, own)).keeping(open, 1) shouldBe row
    }

    @Test
    fun `a shorter row has it last`() {
        listOf(series(1, like)).keeping(open, 5).ids() shouldBe listOf(1L, 2L)
        emptyList<TryNextSeries>().keeping(open, -1).ids() shouldBe listOf(2L)
    }
}
