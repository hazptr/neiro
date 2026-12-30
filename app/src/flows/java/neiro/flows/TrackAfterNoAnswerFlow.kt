package neiro.flows

import neiro.flows.Sites.Companion.ANILIST
import neiro.flows.Sites.Companion.MANGABAKA
import neiro.flows.Sites.Companion.MYANIMELIST
import kotlin.time.Duration.Companion.seconds

class TrackAfterNoAnswerFlow : Flow() {
    override val comics = listOf(Comic("Moby-Dick", anilist = 101, myanimelist = 201))
    override val parts = listOf<Phone.() -> Unit>({
        clock.pass(5.seconds)
        println(this)
    })

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = true)
        home.library("Moby-Dick", "Carmilla", "Emma")
    }
}
