package neiro.flows

import neiro.flows.Sites.Companion.ANILIST
import neiro.flows.Sites.Companion.MANGABAKA
import neiro.flows.Sites.Companion.MYANIMELIST
import neiro.flows.Sites.Companion.SHELF
import org.junit.Assert.assertEquals
import kotlin.time.Duration.Companion.seconds

/**
 * The cover of Take all still loads when the editor is closed: taken back it doesn't come, a larger one does, and a
 * smaller one doesn't replace the user's.
 */
class LateCoverFlow : Flow() {
    override val comics = listOf(
        Comic(
            "Moby-Dick",
            anilist = 101,
            myanimelist = 201,
            id = 301,
            listed = 3,
            told = mapOf(
                ANILIST to Told("H. Melville", listOf("Sea"), "A whale.", cover = 400),
                MYANIMELIST to Told("Nobody", listOf("Drama"), "The whale.", cover = 100),
                MANGABAKA to Told("Herman Melville", listOf("Obsession"), "A white whale.", cover = 200),
            ),
        ),
    )

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Moby-Dick")
        load()
        // The first fills the blank
        see("Cover, from MyAnimeList")
        tap("Done")
        until("the first cover") { coverWidth() == 100 }

        load()
        takeAll()
        tap("Undo")
        see("Author, from AniList")
        tap("Done")
        clock.pass(20.seconds)
        assertEquals("Taken back", 100, coverWidth())

        load()
        takeAll()
        tap("Done")
        clock.pass(1.seconds)
        assertEquals("Still loading", 100, coverWidth())
        until("the larger cover") { coverWidth() == 200 }

        load()
        tap("covers")
        see("400 by 600")
        tap("AniList")
        see("Cover, from AniList")
        // For there to be something to take of MangaBaka again
        tap("Take all")
        tap("MyAnimeList")
        see("Summary, from MyAnimeList")
        tap("Done")
        until("the user's cover") { coverWidth() == 400 }
        load()
        takeAll()
        tap("Done")
        clock.pass(20.seconds)
        assertEquals("The user's own", 400, coverWidth())
    })

    /** Opens the editor and asks the trackers, whose covers aren't loaded yet. */
    private fun Phone.load() {
        sites.slow.clear()
        tap("More options")
        tap("Edit details")
        see("Summary")
        tap("Load details")
        see("Take all")
    }

    private fun Phone.takeAll() {
        sites.slow[SHELF] = 5.seconds
        tap("Take all")
        tap("MangaBaka")
        see("Summary, from MangaBaka")
    }
}
