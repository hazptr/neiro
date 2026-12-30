package neiro.flows

import neiro.flows.Sites.Companion.SHELF
import org.junit.Assert.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** A pause holds back what a library update adds while chapters wait, and ends once only failed ones are left. */
class PausedQueueFlow : Flow() {
    override val comics = listOf(Comic("Moby-Dick", 101, 201))

    override fun fill(home: Home) {
        home.isSetUp()
        home.set("download_new", true)
        home.set("library_update_manga_restriction", emptySet<String>())
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        sites.broken += "/1/6"
        see("Library")
        update("/1", 6)
        until("chapter 6 failed") { graph.downloadManager.downloadFailures.value.isNotEmpty() }
        sites.slow[SHELF] = 5.minutes
        update("/1", 6, 7)
        tap("More")
        tap("Download queue")
        tap("Pause")
        see("Downloads paused")
        sites.slow.clear()
        update("/1", 6, 7, 8)
        clock.pass(10.minutes)
        assertEquals("Downloaded in a pause", emptyList<String>(), downloads())

        repeat(2) {
            tap("Menu")
            tap("Cancel")
        }
        seeNo("Chapter 7")
        seeNo("Chapter 8")
        see("Failed, 1")
    }, {
        see("Library")
        update("/1", 6, 7, 8, 9)
        until("chapter 9 downloaded") { downloads() == listOf("Chapter 9") }
        assertEquals(1, graph.downloadManager.downloadFailures.value.size)
    })
}
