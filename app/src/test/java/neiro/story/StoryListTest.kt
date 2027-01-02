package neiro.story

import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import neiro.chapters.chapterNumber
import neiro.place.SeriesStand
import neiro.place.SeriesStand.Kind
import neiro.preview.GroupCredit
import neiro.uploads.GroupFacts
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class StoryListTest {

    private fun chapter(id: Int, read: Boolean) =
        Chapter.create().copy(id = id.toLong(), number = MangaOrdinal.parse(id.toString()), read = read)

    private fun row(id: Int, read: Boolean = id < 4): ChapterList =
        ChapterList.Item(chapter(id, read), Download.State.NOT_DOWNLOADED)

    private val gap = ChapterList.MissingCount("5-8", 2)

    /** Newest first, 1 to 3 read, 6 and 7 missing. */
    private val listed = listOf(row(9), row(8), gap, row(5), row(4), row(3), row(2), row(1))
    private val middle = SeriesStand(Kind.MIDDLE, chapter(4, read = false))

    private fun list(
        stand: SeriesStand? = middle,
        fromPlace: Boolean = true,
        open: Boolean = false,
        listed: List<ChapterList> = this.listed,
        descending: Boolean = true,
    ) = StoryList.of(listed, descending, stand, fromPlace, open)

    private fun StoryList.ids() = items.map { (it as? ChapterList.Item)?.id }

    @Test
    fun `from your place it reads down from the next chapter, those before folded`() {
        val list = list()
        list.ids() shouldBe listOf(4L, 5L, null, 8L, 9L)
        list.folded.map { it.id } shouldBe listOf(1L, 2L, 3L)
        list.rows shouldBe 3
        list.here shouldBe 4L
        list.readAbove(4) shouldBe true
    }

    @Test
    fun `chapters folded since are left behind`() {
        list().isLeftBehind("chapter-3") shouldBe true
        list(open = true).isLeftBehind("chapter-3") shouldBe false
        list().isLeftBehind("chapter-4") shouldBe false
        // Another upload took its row
        list().isLeftBehind("chapter-77") shouldBe false
        list().isLeftBehind("story-facts") shouldBe false
    }

    @Test
    fun `open it lists them all, in reading order`() {
        list(open = true).ids() shouldBe listOf(1L, 2L, 3L, 4L, 5L, null, 8L, 9L)
        list(open = true).rows shouldBe 3
    }

    @Test
    fun `while it opens only the first of those before your place are listed`() {
        fun StoryList.cut(count: Int) = cutTo(count).map { (it as? ChapterList.Item)?.id }
        list(open = true).cut(1) shouldBe listOf(1L, 4L, 5L, null, 8L, 9L)
        list(open = true).cut(3) shouldBe list(open = true).ids()
        list().cut(1) shouldBe list().ids()
    }

    @Test
    fun `sorted oldest first it is not turned around`() {
        list(listed = listed.reversed(), descending = false).ids() shouldBe listOf(4L, 5L, null, 8L, 9L)
    }

    @Test
    fun `any other order is the series' own, without a fold`() {
        val list = list(fromPlace = false)
        list.items shouldBe listed
        list.folded shouldBe emptyList()
        list.here shouldBe 4L
    }

    @Test
    fun `a gap says its first number in both directions`() {
        val missing = listOf(StoryLine.Missing(6, 2))
        list().at(gap) shouldBe missing
        list(fromPlace = false).at(gap) shouldBe missing
        list(listed = listed.reversed(), descending = false, fromPlace = false).at(gap) shouldBe missing
    }

    /** The [listed] ones by A, and [others] by B. */
    private fun sources(vararg others: Double, hidden: Set<String> = setOf("B")): StoryList.Sources {
        val shown = listed.filterIsInstance<ChapterList.Item>().map { it.chapter.copy(scanlators = listOf("A")) }
        val more = others.mapIndexed { i, number ->
            Chapter.create().copy(
                id = 100L + i,
                number = MangaOrdinal.parse(number.toString()),
                scanlators = listOf("B"),
            )
        }
        return StoryList.Sources(GroupFacts.of(shown + more, emptySet()), hidden)
    }

    private fun StoryLine.said() = when (this) {
        is StoryLine.Missing -> "$first+$count"
        is StoryLine.Volume -> "volume $number"
        is StoryLine.Hidden -> chapters.joinToString { it.chapterNumber.toString() } + " " + groups.joinToString()
    }

    private fun with(sources: StoryList.Sources, fromPlace: Boolean = true, open: Boolean = false) =
        StoryList.of(listed, true, middle, fromPlace, open, sources = sources)

    @Test
    fun `chapters only a hidden group has are not missing`() {
        with(sources(7.0)).at(gap).map { it.said() } shouldBe listOf("6+1", "7.0 B")
        with(sources(7.0), fromPlace = false).at(gap).map { it.said() } shouldBe listOf("7.0 B", "6+1")
        with(sources(6.0, 6.5, 7.0)).at(gap).map { it.said() } shouldBe listOf("6.0, 6.5, 7.0 B")
        with(sources(6.5)).at(gap).map { it.said() } shouldBe listOf("6.5 B", "7+1")
    }

    @Test
    fun `hidden ones stand where they belong, also with no gap there and at both ends`() {
        val sources = sources(0.5, 4.5, 10.0)
        val list = with(sources)
        list.after(4).map { it.said() } shouldBe listOf("4.5 B")
        list.readBelow(4) shouldBe false
        list.after(9).map { it.said() } shouldBe listOf("10.0 B")
        // Those before your place go with the fold
        list.lead shouldBe emptyList()
        val newest = with(sources, fromPlace = false)
        newest.lead.map { it.said() } shouldBe listOf("10.0 B")
        newest.after(5).map { it.said() } shouldBe listOf("4.5 B")
        newest.after(1).map { it.said() } shouldBe listOf("0.5 B")
    }

    @Test
    fun `where a filter hides the chapters there is no gap`() {
        with(sources(6.0, 7.0, hidden = emptySet())).ids() shouldBe listOf(4L, 5L, 8L, 9L)
    }

    @Test
    fun `a row names its group only where it is not the usual one`() {
        fun by(vararg groups: String) = Chapter.create().copy(scanlators = groups.toList())
        creditOf(by("A"), "A", isOffered = true, isOnly = false) shouldBe GroupCredit.NONE
        creditOf(by("B", "A"), "A", isOffered = true, isOnly = true) shouldBe GroupCredit.NONE
        creditOf(by("B"), "A", isOffered = true, isOnly = false) shouldBe GroupCredit.NAMED
        creditOf(by("B"), "A", isOffered = true, isOnly = true) shouldBe GroupCredit.ONLY
        creditOf(by("B"), null, isOffered = true, isOnly = true) shouldBe GroupCredit.NAMED
        creditOf(by("B"), null, isOffered = false, isOnly = true) shouldBe GroupCredit.NONE
    }

    @Test
    fun `with nothing left every chapter is listed in the series' own order`() {
        val read = (9 downTo 1).map { row(it, read = true) }
        val list = list(SeriesStand(Kind.UP_TO_DATE, chapter(9, read = true)), listed = read)
        list.ids() shouldBe (9L downTo 1L).toList()
        list.folded shouldBe emptyList()
        list.here shouldBe null
    }

    @Test
    fun `a next chapter that is filtered out leaves the first unread one on top`() {
        list(listed = listed.filterNot { (it as? ChapterList.Item)?.id == 4L }).ids() shouldBe
            listOf(5L, null, 8L, 9L)
    }

    @Test
    fun `not started nothing folds, without chapters nothing breaks`() {
        val unread = (3 downTo 1).map { row(it, read = false) }
        list(SeriesStand(Kind.NOT_STARTED, chapter(1, read = false)), listed = unread).ids() shouldBe
            listOf(1L, 2L, 3L)
        list(null, listed = emptyList()).items shouldBe emptyList()
    }

    @Test
    fun `the nearest chapter to a number is found, those without one are not`() {
        nearest(listed, 6.0) shouldBe 3
        nearest(listed, 8.9) shouldBe 0
        nearest(listed, 0.0) shouldBe 7
        nearest(listOf(gap), 6.0) shouldBe null
    }

    @Test
    fun `a sort of its own goes before the default, a choice before both`() {
        ChapterOrderPreferences.rule(null, byDefault = true, hasOwnSort = false) shouldBe true
        ChapterOrderPreferences.rule(null, byDefault = true, hasOwnSort = true) shouldBe false
        ChapterOrderPreferences.rule(null, byDefault = false, hasOwnSort = false) shouldBe false
        ChapterOrderPreferences.rule(true, byDefault = false, hasOwnSort = true) shouldBe true
        ChapterOrderPreferences.rule(false, byDefault = true, hasOwnSort = false) shouldBe false
    }

    @Test
    fun `the line ends as thick as the last row leaves it`() {
        fun ends(vararg rows: ChapterList) = list(stand = null, listed = rows.toList(), descending = false)
        ends(row(1), row(2)).endsRead shouldBe true
        ends(row(1), row(9)).endsRead shouldBe false
        ends().endsRead shouldBe false
        // Nothing listed follows it: whoever shows it says where its line goes on
        ends(row(1), row(2)).readBelow(2) shouldBe null
    }
}
