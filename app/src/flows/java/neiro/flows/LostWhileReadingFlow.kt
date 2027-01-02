package neiro.flows

import neiro.flows.Sites.Companion.MYANIMELIST
import kotlin.time.Duration.Companion.minutes

/** MyAnimeList doesn't take the login any more, and he only reads: he is told all the same. */
class LostWhileReadingFlow : Flow() {
    override val comics = listOf(Comic("Emma", 101, 201, chapters = 3, listed = 3))

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = false)
        home.set("library_update_manga_restriction", emptySet<String>())
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        see("Library")
        sites.refused += MYANIMELIST
        update("/1", 6)
        markAsRead("/1")
        clock.pass(1.minutes)
        tap("More")
        see("MyAnimeList logged out")
    })
}
