package neiro.flows

import kotlin.time.Duration.Companion.hours

/** What is on the phone is read without its source: a finished series from its beginning, another where it stands. */
class DownloadedWithoutSourceFlow : Flow() {
    override val comics = emptyList<Comic>()
    override val hasSource = false

    override fun fill(home: Home) {
        home.isSetUp()
        home.library("Nightjar", "Tidewater", read = 3)
        home.onDatabase { db ->
            db.exec("INSERT INTO source(id, name, language) VALUES (?, 'Shelf', 'en')", ShelfSource.ID)
            db.exec("UPDATE manga SET remote_status = 2 WHERE id = 1")
            db.exec("UPDATE chapter SET user_read = 1 WHERE manga_id = 1")
        }
        home.store()
    }

    override val parts = listOf<Phone.() -> Unit>({
        see("Library")
        putDownload("Nightjar", "Chapter 1")
        // The index of them is read anew
        isOffFor = 2.hours
    }, {
        tap("Library")
        tap("Nightjar")
        see("Read again")
        seeNo("Get source")
        tap("Tidewater")
        see("Get source")
    })
}
