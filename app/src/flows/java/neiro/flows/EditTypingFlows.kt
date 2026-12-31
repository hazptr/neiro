package neiro.flows

import org.junit.Assert.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

// What is typed in the editor faster than it is drawn, or without a visit to its field

private val both = listOf(Comic("Moby-Dick", 101, 201, readAgo = 1.days), Comic("Emma", 102, 202))

/** How many series have [words] in their edits. */
private fun Phone.edited(words: String): Int {
    clock.pass(3.seconds)
    return home.rows("SELECT manga_id FROM neiro_series_edit WHERE edits LIKE '%$words%'", 1).size
}

/** A letter typed right after Next isn't the next series'. */
class TypedAfterNextFlow : Flow() {
    override val comics = both

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        tap("Library")
        hold("Moby-Dick")
        tap("Emma")
        tap("More")
        tap("Edit details")
        see("1 of 2")
        tap("Author")
        write("Me", into = "Author")
        tapAndWrite("Next", "Mex", into = "Author")
        see("2 of 2")
        assertEquals("Mex", 0, edited("Mex"))
        assertEquals("Me", 1, edited("Me"))
        write("You", into = "Author")
        assertEquals("You", 1, edited("You"))
    })
}

/** A word that the keyboard corrects as it goes on to the next part of a line. */
class CorrectedLineFlow : Flow() {
    override val comics = both

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Moby-Dick")
        tap("More options")
        tap("Edit details")
        see("Summary")
        tap("More Banner")
        tap("Links")
        tap("Add")
        write("Si", into = "Name")
        clock.pass(1.seconds)
        writeAndGoOn("Site", into = "Name")
        write("a.example/x", into = "Link")
        assertEquals("Site", 1, edited("Site"))
    })
}

/** As an accessibility service writes: in one field after another, and none has the focus. */
class WrittenWithoutFocusFlow : Flow() {
    override val comics = both

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Moby-Dick")
        tap("More options")
        tap("Edit details")
        see("Summary")
        write("Bob", into = "Author")
        see("Bob")
        write("The Whale", into = "Title")
        see("The Whale")
        see("Bob")
        assertEquals("Bob", 1, edited("Bob"))
    })
}
