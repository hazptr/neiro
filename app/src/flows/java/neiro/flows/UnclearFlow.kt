package neiro.flows

import neiro.details.Edit
import neiro.details.SeriesEdits
import org.junit.Assert.assertEquals

/**
 * Files that may be one of two chapters: an answer, taken back and given again, Delete, Leave, and Undo at the end. The
 * user gave the series another title than the one its folder has.
 */
class UnclearFlow : Flow() {
    override val comics = listOf(Comic("Moby-Dick", 101, 201))

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics, chapters = 7, read = 1)
        home.onDatabase { db ->
            listOf("Epilogue" to 2, "Extra" to 4, "Notice" to 6).forEach { (name, first) ->
                db.exec("UPDATE chapter SET remote_name = ? WHERE id IN (?, ?)", name, 100 + first, 101 + first)
            }
            val _ = db.edits.change(1) { SeriesEdits(title = Edit("The Whale")) }
        }
    }

    override val parts = listOf<Phone.() -> Unit>({
        listOf("Epilogue", "Extra", "Notice").forEach { putDownload("Moby-Dick", it) }
        openManage()
        tap("More options")
        tap("Reindex downloads")
        tap("Unclear")
        see("1 of 3")
        see("2 pages")
        tap("Chapter 2")
        see("2 of 3")
        assertEquals(listOf("/1/2"), matched())
        tap("Undo")
        see("1 of 3")
        assertEquals(emptyList<String>(), matched())
        tap("Chapter 3")
        see("2 of 3")
        assertEquals(listOf("/1/3"), matched())

        tap("Delete")
        see("Delete 1.0 MB?")
        tap("Delete")
        see("3 of 3")
        until("Extra deleted") { !hasDownload("Moby-Dick", "Extra") }
        seeNo("Undo")

        tap("Leave")
        see("1 matched · 1 unclear · 1 deleted")
        seeNo("Unclear")
        tap("Undo")
        see("3 of 3")
    }, {
        // The app was closed over the last question: it is asked again, what is left never
        openManage()
        tap("Unclear")
        see("Which chapter?")
        tap("Leave")
        see("1 unclear")
        seeNo("Unclear")
        assertEquals(listOf("/1/3"), matched())
    }, {
        openManage()
        see("The Whale")
        seeNo("Unclear")
        tap("The Whale")
        see("Epilogue")
        tap("Notice")
        tap("Chapter 7")
        see("1 matched")
        assertEquals(listOf("/1/3", "/1/7"), matched())
    })

    private fun Phone.openManage() {
        tap("More")
        tap("Download queue")
        tap("Manage downloads")
    }

    /** The chapters that have a file. */
    private fun Phone.matched(): List<String> =
        home.rows("SELECT chapter_url FROM neiro_download WHERE chapter_url IS NOT NULL ORDER BY chapter_url").map {
            it.first().orEmpty()
        }
}
