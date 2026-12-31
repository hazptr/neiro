package neiro.flows

import neiro.flows.Sites.Companion.ANILIST
import neiro.flows.Sites.Companion.MANGABAKA
import neiro.flows.Sites.Companion.MYANIMELIST
import org.junit.Assert.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Details from the trackers a series is on and from MangaBaka: they fill what is blank, all else is offered, and one
 * Undo takes a filling back. A series no tracker knows is searched for, and none is tracked by that.
 */
class LoadDetailsFlow : Flow() {
    override val comics = listOf(
        Comic(
            "Moby-Dick",
            anilist = 101,
            myanimelist = 201,
            id = 301,
            listed = 3,
            told = mapOf(
                ANILIST to Told("H. Melville", listOf("Sea", "Drama"), "A whale.", cover = 100),
                MYANIMELIST to Told("Nobody", listOf("Drama", "Classic"), "The whale.", cover = 400),
                MANGABAKA to Told("Herman Melville", listOf("Obsession"), "A white whale.", cover = 200),
            ),
        ),
        Comic(
            "Emma",
            anilist = 102,
            myanimelist = 202,
            id = 302,
            told = mapOf(MANGABAKA to Told("Jane Austen", listOf("Romance"), "Clever and rich.", cover = 100)),
        ),
    )

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Moby-Dick")
        edit()
        clock.pass(1.minutes)
        assertEquals("Asked before the tap", 0, asks())

        connect(false)
        tap("Load details")
        see("No Internet connection")
        seeNo("Take all")

        // It asks again by itself, and one that takes long doesn't keep the others
        sites.slow[MYANIMELIST] = 12.seconds
        connect(true)
        see("Loading")
        write("The Whale", into = "Title")
        see("Take all")
        see("Author, from AniList")
        see("Status, from AniList")
        see("Tags, from AniList")
        see("Cover, from AniList")
        see("The Whale")
        see("3 covers")
        tap("Undo")
        see("Moby-Dick")
        tap("Undo")
        seeNo("from AniList")
        see("Take all")

        // One of another, under the field
        tap("Author")
        tap("Herman Melville")
        see("Author, from MangaBaka")

        tap("Take all")
        tap("AniList")
        see("Author, from AniList")
        see("A whale.")
        tap("Undo")
        see("Author, from MangaBaka")
        seeNo("A whale.")

        tap("Tags")
        see("MyAnimeList")
        tap("+ Classic")
        see("1 of 1")
        tap("Add all")
        see("Sea")
        back()
        see("Classic")

        tap("covers")
        see("400 by 600")
        tap("MyAnimeList")
        see("Cover, from MyAnimeList")
        tap("Undo")
        seeNo("Cover, from")
        tap("covers")
        tap("MyAnimeList")
        tap("Done")
        see("Herman Melville")
        assertEquals("Tracked", emptyList<Any>(), sites.sent)
    }, {
        openPage("Moby-Dick")
        see("Herman Melville")
        edit()
        see("Load details")
        see("Cover, from MyAnimeList")
        tap("Done")
        back()

        openPage("Emma")
        edit()
        tap("Load from MangaBaka")
        // The entry, not the field with the title
        tap("Emma Manga")
        see("Author, from MangaBaka")
        see("Clever and rich.")
        tap("Done")
        see("Jane Austen")
        assertEquals("Tracked", listOf(listOf("2")), home.rows("SELECT count(*) FROM manga_track", 1))
        assertEquals("Tracked", emptyList<Any>(), sites.sent)
    })

    private fun Phone.asks() = sites.asked.count { it.host in setOf(ANILIST, MYANIMELIST, MANGABAKA) }

    private fun Phone.edit() {
        tap("More options")
        tap("Edit details")
        see("Summary")
    }
}
