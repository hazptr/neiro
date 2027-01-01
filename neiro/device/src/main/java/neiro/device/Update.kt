package neiro.device

import org.junit.Test
import java.util.zip.ZipFile

/** A new version over an old one: all the user had is still there. */
class Update : Check() {

    @Test
    fun keepsWhatThereWas() {
        val old = handed("old")
        install(old)
        fill(outdated = app == "app.neiro.next")
        tap("Library")
        openMobyDick()
        tap("Download", beside = "The Carpet-Bag")
        see("Downloaded")
        // Another one that doesn't get done, and is paused
        site.give(0)
        tap("Download", beside = "The Spouter-Inn")
        start()
        openQueue()
        tap("Pause")
        // Versions before the edits don't take one from the backup
        val walden = if (knowsEdits(old)) "Life in the Woods" else "Walden"
        // In the old one too: what is missing after the update was there before. It also gives the app the second it
        // takes to write down the download
        seeAll(walden)

        install(handed("new"))
        site.isGone = true
        seeAll(walden)
        tap("The Carpet-Bag")
        see("3 / ${Site.PAGES}")
        val _ = until("see page 3") { seen()?.takeIf { it.page == 3 } }
    }

    /** What `fill` and the download brought. [walden] is the title of the series that was given another. */
    private fun seeAll(walden: String) {
        start()
        openQueue()
        see("The Spouter-Inn")
        see("Downloads paused")
        start()
        tap("Browse")
        // Only with a source that may run
        see("A bookshelf")

        tap("Library")
        tap("On land")
        see("Dracula")
        see(walden)
        seeNo("Moby-Dick")
        tap("At sea")
        see("Treasure Island")
        seeNo("Dracula")
        openMobyDick()
        see("1 read")
        see("Page: 3 .*")
        see("Downloaded")
    }

    private fun openQueue() {
        tap("More")
        tap("Download queue")
    }

    private fun openMobyDick() {
        tap("Moby-Dick")
        tap("Chapters ›")
    }

    /** Whether the app in [apk] has the table of what the user edits. */
    private fun knowsEdits(apk: String): Boolean = ZipFile(apk).use { zip ->
        zip.entries().asSequence().filter { it.name.endsWith(".dex") }.any { dex ->
            "neiro_series_edit" in zip.getInputStream(dex).readBytes().toString(Charsets.ISO_8859_1)
        }
    }
}
