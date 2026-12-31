package neiro.flows

import neiro.details.Edit
import neiro.details.SeriesEdits
import org.junit.Assert.assertEquals
import tachiyomi.core.common.Constants
import kotlin.time.Duration.Companion.days

/**
 * A title the user gave shows in the library, on the page and in History, over a library update and a restart. The
 * source's own stays in Mihon's column, and the downloads in the folder named after it.
 */
class EditedDetailsFlow : Flow() {
    override val comics = listOf(Comic("Moby-Dick", 101, 201, readAgo = 1.days), Comic("Emma", 102, 202))

    override fun fill(home: Home) {
        home.isSetUp()
        home.set("download_new", true)
        home.set("library_update_manga_restriction", emptySet<String>())
        home.library(comics)
        home.onDatabase { db ->
            val _ = db.edits.change(1) { SeriesEdits(title = Edit("The Whale"), author = Edit("Me")) }
        }
    }

    override val parts = listOf<Phone.() -> Unit>({
        tap("Library")
        see("The Whale")
        seeNo("Moby-Dick")
        update("/1", 6)
        until("chapter 6 downloaded") { downloads() == listOf("Chapter 6") }
        assertEquals(setOf("Moby-Dick"), downloadedSeries())
        assertEquals(listOf(listOf("Moby-Dick", null)), source())
        see("The Whale")
        comeBy(Constants.SHORTCUT_HISTORY)
        see("Yesterday")
        see("The Whale")
    }, {
        openPage("The Whale")
        see("Me")
        assertEquals(listOf(listOf("Moby-Dick", null)), source())
    })

    private fun Phone.source() = home.rows("SELECT remote_title, remote_author FROM manga WHERE id = 1", 2)
}
