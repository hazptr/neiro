package neiro.reader

import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import neiro.reader.StripReading.Item
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class StripReadingTest {

    private val before = chapter(1)
    private val opened = chapter(2)
    private val transition = Item.Transition(before)

    /** Taller than the screen, so nothing on it is read through at its top. */
    private val pageHeight = 1.5f
    private val transitionHeight = 0.3f

    @Test
    fun `opening a chapter and scrolling a little reads nothing of the one before`() {
        for (hasTransition in listOf(true, false)) {
            Strip(hasTransition).apply {
                open(opened, 0)
                scroll(0.02f, 0.1f, 0.2f)
                selected.shouldBeEmpty()
            }
        }
    }

    @Test
    fun `the transition above a chapter can be looked at`() {
        Strip(hasTransition = true).apply {
            open(opened, 0)
            scroll(0.02f, -0.05f, -0.29f, 0.1f, 0.3f)
            selected.shouldBeEmpty()
        }
    }

    @Test
    fun `scrolling back up to a chapter's start doesn't enter the one before`() {
        for (hasTransition in listOf(true, false)) {
            Strip(hasTransition).apply {
                open(opened, 0)
                scroll(1f, 1.6f, 0.4f, 0.1f)
                selected shouldContainExactly listOf(2 to 0)
            }
        }
    }

    @Test
    fun `a chapter opened further on keeps its place`() {
        Strip(hasTransition = true).apply {
            open(opened, 2)
            scroll(0.05f, 0.2f)
            selected.shouldBeEmpty()
        }
    }

    @Test
    fun `scrolling up into the chapter before enters it`() {
        for (hasTransition in listOf(true, false)) {
            Strip(hasTransition).apply {
                open(opened, 0)
                scroll(-0.2f)
                if (hasTransition) scroll(-1.2f)
                selected shouldContainExactly listOf(1 to 2)
            }
        }
    }

    @Test
    fun `reading on into the next chapter reads the last page`() {
        Strip(hasTransition = true).apply {
            open(before, 2)
            scroll(0.6f, 0.9f, 2f, 2.4f)
            selected shouldContainExactly listOf(1 to 2, 1 to 2, 2 to 0)
        }
    }

    @Test
    fun `a fast scroll past a chapter's end reads its last page`() {
        for (step in listOf(0.85f, 1.9f)) {
            Strip(hasTransition = true).apply {
                open(before, 2)
                scroll(step)
                selected shouldContainExactly listOf(1 to 2)
            }
        }
    }

    private fun chapter(id: Long) = ReaderChapter(Chapter.create().copy(id = id)).also { chapter ->
        chapter.state = ReaderChapter.State.Loaded(
            List(3) { index -> ReaderPage(index).also { it.chapter = chapter } },
        )
    }

    /** Two chapters below each other, reporting what the renderer does. Heights are in screens. */
    private inner class Strip(hasTransition: Boolean) {
        private val items: List<Item> = before.pages!!.map(Item::Page) +
            listOfNotNull(transition.takeIf { hasTransition }) +
            opened.pages!!.map(Item::Page)
        private val tops = items.runningFold(0f) { top, item -> top + heightOf(item) }
        private val reading = StripReading()
        private var start = 0f
        private var last: Item? = null

        /** Chapter and page of each selection. */
        val selected = mutableListOf<Pair<Int, Int>>()

        private fun heightOf(item: Item) = if (item is Item.Page) pageHeight else transitionHeight

        fun open(chapter: ReaderChapter, page: Int) {
            val opened = chapter.pages!![page]
            reading.landedOn(opened)
            start = tops[items.indexOf(Item.Page(opened))]
        }

        /** Each of [to] is a frame, that far from where the chapter was opened. */
        fun scroll(vararg to: Float) = to.forEach { offset ->
            val y = start + offset
            val top = items.indices.last { tops[it] <= y }
            val passed = items.indices.lastOrNull { it >= top && tops[it + 1] <= y + 1f }
            val reported = items.getOrNull(passed ?: (top - 1))
            val counted = reported.takeIf {
                reading.counts(
                    item = it,
                    isAbove = passed == null,
                    top = items[top],
                    isSliver = tops[top + 1] - y < 0.1f,
                    next = { items.getOrNull(top + 1) },
                )
            }
            if (counted == last) return@forEach
            last = counted
            val page = when (counted) {
                is Item.Page -> counted.page
                is Item.Transition -> reading.endOf(counted.chapter)
                null -> null
            } ?: return@forEach
            reading.read(page)
            selected += page.chapter.chapter.id.toInt() to page.index
        }
    }
}
