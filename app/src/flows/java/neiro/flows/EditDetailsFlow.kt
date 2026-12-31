package neiro.flows

import org.junit.Assert.assertEquals
import kotlin.time.Duration.Companion.days

/**
 * The editor of a series' details: a title given, taken back and given again, all of a series reset, and two series in
 * a row. What was written last is there after the app was left and killed. The source's own stays as it was.
 */
class EditDetailsFlow : Flow() {
    override val comics = listOf(Comic("Moby-Dick", 101, 201, readAgo = 1.days), Comic("Emma", 102, 202))

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Moby-Dick")
        edit()
        seeNo("Reset all")
        write("The Whale", into = "Title")
        see("Title, Edited")
        tap("Undo")
        see("Moby-Dick")
        seeNo("Edited")
        write("The Whale", into = "Title")
        tap("Status")
        tap("Completed")
        see("Status, Edited")
        tap("Tags")
        write("Sea, Whales", into = "Add")
        back()
        see("Sea · Whales")
        tap("Done")
        seeNo("Edit details")
        see("The Whale")
        assertEquals(listOf(listOf("Moby-Dick")), source(1))
    }, {
        openPage("The Whale")
        see("Whales")
        edit()
        tap("Reset all")
        see("Moby-Dick")
        seeNo("Reset all")
        tap("Undo")
        see("The Whale")
        tap("Reset all")
        // Closes the sheet
        back()
        seeNo("Edit details")
        see("Moby-Dick")
        back()

        hold("Moby-Dick")
        tap("Emma")
        tap("More")
        tap("Edit details")
        see("1 of 2")
        write("Me", into = "Author")
        tap("Next")
        see("2 of 2")
        write("Myself", into = "Author")
        // Nothing but this stores it before the app is killed
        leave {}
    }, {
        openPage("Moby-Dick")
        see("Me")
        back()
        openPage("Emma")
        see("Myself")
        assertEquals(listOf(listOf("Emma")), source(2))
    })

    private fun Phone.edit() {
        tap("More options")
        tap("Edit details")
        see("Summary")
    }

    private fun Phone.source(id: Int) = home.rows("SELECT remote_title FROM manga WHERE id = $id", 1)
}
