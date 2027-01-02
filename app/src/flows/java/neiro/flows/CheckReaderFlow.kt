package neiro.flows

import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A chapter's pages need a check before any is known. He turns it down, and has it in the page again with Retry. */
@Config(shadows = [CheckPage::class, WorldsOfPages::class, WebViewParts::class])
class CheckReaderFlow : Flow() {
    override val comics = listOf(Comic("Emma", 101, 201))

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        CheckPages.install(RuntimeEnvironment.getApplication())
        ShelfSource.listsPagesOnSite = true
        sites.checked += Sites.SHELF
        openPage("Emma")
        tap("Chapter 5")
        goToReader()
        see(CHECK)
        tap("Cancel")
        seeNo(CHECK)

        tap("Retry")
        see(CHECK)
    })

    private companion object {
        const val CHECK = "Cloudflare check"
    }
}
