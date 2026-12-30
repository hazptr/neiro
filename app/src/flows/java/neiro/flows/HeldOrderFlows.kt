package neiro.flows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import tachiyomi.core.common.preference.TriState
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The library sorted by last update, the [comics] in their order. */
private fun Home.isSortedByUpdate(comics: List<Comic>, read: Int = 3) {
    isSetUp()
    set("library_sorting_mode", "LAST_MANGA_UPDATE,DESCENDING")
    // Else the next chapter isn't looked for before it is due
    set("library_update_manga_restriction", emptySet<String>())
    library(comics, read = read)
    onDatabase { it.exec("UPDATE manga SET state_chapter_last_update = 1000 - id") }
}

private fun Phone.order(comics: List<Comic>) = places(comics.map { it.title }).map { it.first }

private fun Phone.untilOrder(comics: List<Comic>, vararg titles: String) =
    until("${titles.toList()}, but ${order(comics)}") { order(comics) == titles.toList() }

private val FOUR = listOf("Moby-Dick", "Carmilla", "Emma", "Dracula").map { Comic(it, 0, 0) }

/** An update that finds chapters moves no cover while some are selected or a tray is open; after that the order comes. */
class HeldOrderFlow : Flow() {
    override val comics = FOUR

    override fun fill(home: Home) = home.isSortedByUpdate(comics)

    override val parts = listOf<Phone.() -> Unit>({
        tap("Library")
        untilOrder(comics, "Moby-Dick", "Carmilla", "Emma", "Dracula")
        hold("Moby-Dick")
        see("Mark as read")
        staysOver { update("/4", 6) }
        back()
        untilOrder(comics, "Dracula", "Moby-Dick", "Carmilla", "Emma")

        tap("Moby-Dick")
        see("Moby-Dick ›")
        staysOver { update("/3", 6) }
        back()
        seeNo("Moby-Dick ›")
        untilOrder(comics, "Emma", "Dracula", "Moby-Dick", "Carmilla")
    })

    private fun Phone.staysOver(change: () -> Unit) {
        clock.pass(1.minutes)
        val before = places(comics.map { it.title })
        change()
        clock.pass(1.minutes)
        assertEquals(before, places(comics.map { it.title }))
    }
}

/** Only unread ones are shown and the open one's last chapter is read: its tray is gone, and the order isn't held. */
class HeldOrderTrayGoneFlow : Flow() {
    override val comics = FOUR

    override fun fill(home: Home) {
        home.isSortedByUpdate(comics, read = 4)
        home.set("pref_filter_library_unread_v2", TriState.ENABLED_IS.name)
    }

    override val parts = listOf<Phone.() -> Unit>({
        tap("Library")
        tap("Carmilla")
        see("Carmilla ›")
        readThrough(chapter = 205)
        seeNo("Carmilla")
        untilOrder(comics, "Moby-Dick", "Emma", "Dracula")

        update("/4", 6)
        untilOrder(comics, "Dracula", "Moby-Dick", "Emma")
        // It comes back without its tray
        update("/2", 6)
        untilOrder(comics, "Carmilla", "Dracula", "Moby-Dick", "Emma")
        assertTrue("A tray\n$this", !says("Carmilla ›"))
    })
}

/**
 * An update while the app is left with a tray open: the library is sorted on return, with the tray where it was, and
 * from there the order stays. That also when nothing was new.
 */
class HeldOrderAwayFlow : Flow() {
    override val comics = (10..45).map { Comic("Series $it", 0, 0) }

    override fun fill(home: Home) = home.isSortedByUpdate(comics)

    override val parts = listOf<Phone.() -> Unit>({
        tap("Library")
        see("Series 10")
        repeat(2) { swipe(-0.4f) }
        val open = places(comics.map { it.title }).let { it[it.size / 2].first }
        tap(open)
        see("$open ›")
        clock.pass(1.minutes)
        val before = height(open)

        // The one the list would go along with: the row before it is under the bar
        val first = order(comics)[3]
        leave(1.minutes) { update(first.url, 6) }
        clock.pass(5.seconds)
        see("$open ›")
        assertEquals("The tray is elsewhere", before, height(open))
        assertTrue("$first is still there\n$this", !says(first))

        leave(1.minutes) {}
        clock.pass(1.minutes)
        val places = places(comics.map { it.title })
        update(places.last().first.url, 6)
        clock.pass(1.minutes)
        assertEquals("Moved after a return with nothing new", places, places(comics.map { it.title }))

        // The third return and the fourth
        listOf("Series 44", "Series 45").forEach { new ->
            val held = order(comics)
            leave(1.minutes) { update(new.url, 6) }
            clock.pass(5.seconds)
            see("$open ›")
            assertEquals("The tray is elsewhere", before, height(open))
            assertTrue("Not sorted with $new\n$this", order(comics) != held)
        }
        back()
        seeNo("$open ›")
        repeat(4) { swipe(0.4f) }
        val top = listOf("Series 45", "Series 44", places.last().first, first)
        until("$top on top") { order(comics).take(4) == top }
    })

    private val String.url get() = "/${comics.indexOfFirst { it.title == this } + 1}"
}

/** One new before those in sight while the app is left: the open one goes from the end of its row to the next, its tray stays. */
class HeldOrderRowFlow : Flow() {
    override val comics = (10..45).map { Comic("Series $it", 0, 0) }

    override fun fill(home: Home) = home.isSortedByUpdate(comics)

    override val parts = listOf<Phone.() -> Unit>({
        tap("Library")
        see("Series 10")
        repeat(2) { swipe(-0.4f) }
        val rows = places(comics.map { it.title }).groupBy { it.second.y }.values.toList()
        val open = rows[rows.size / 2].last().first
        tap(open)
        see("$open ›")
        clock.pass(1.minutes)
        val before = height(open)
        leave(1.minutes) { update("/${comics.size}", 6) }
        clock.pass(5.seconds)
        see("$open ›")
        assertEquals("The tray is in another row", before, height(open))
    })
}
