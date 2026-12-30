package neiro.reader

import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage

/**
 * What counts as read in the high quality long strip. Its renderer reports the last item whose end is on screen, or, while
 * there is none, the one above the screen, which nobody may have seen: a chapter opens below the one before it.
 */
class StripReading {

    /** An item of the strip. */
    sealed interface Item {
        val chapter: ReaderChapter?

        data class Page(val page: ReaderPage) : Item {
            override val chapter get() = page.chapter
        }

        /** What stands between two chapters, at the end of [chapter]. */
        data class Transition(override val chapter: ReaderChapter?) : Item
    }

    /** Where the reader opened or last jumped to, until it has gone back up past it. */
    private var landing: ReaderPage? = null

    /** The chapter of the page last read. */
    private var chapter: ReaderChapter? = null

    fun landedOn(page: ReaderPage) {
        landing = page
        chapter = page.chapter
    }

    fun read(page: ReaderPage) {
        chapter = page.chapter
    }

    /**
     * Whether the reported [item] was read through. [isAbove] tells that it's the one above the screen, [top] is the
     * topmost on screen, with [isSliver] when next to nothing is left of it, and [next] the one after that.
     */
    fun counts(item: Item?, isAbove: Boolean, top: Item?, isSliver: Boolean, next: () -> Item?): Boolean {
        if (item == null) return true
        landing?.let { landing ->
            when {
                (top as? Item.Page)?.page === landing -> if (isAbove) return false

                (next() as? Item.Page)?.page !== landing -> Unit

                // From the slightest scroll up
                isSliver -> if (item == top) return false

                else -> this.landing = null
            }
        }
        // Another chapter is entered by its page on screen
        return !isAbove || item.chapter == chapter
    }

    /**
     * The page to select when the transition after [chapter] was read through: the last one, which a fast scroll can go past
     * between two frames. None when the transition was reached from the chapter after it.
     */
    fun endOf(chapter: ReaderChapter?): ReaderPage? = chapter?.takeIf { it == this.chapter }?.pages?.lastOrNull()
}
