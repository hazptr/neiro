package neiro.flows

/** A series came along without its source: each place it would open from has the way to it, in place of Retry. */
class MissingSourceFlow : Flow() {
    override val comics = emptyList<Comic>()

    override fun fill(home: Home) {
        home.isSetUp()
        home.library("Nightjar")
        home.onDatabase { it.exec("UPDATE manga SET source_id = 99") }
        home.store()
    }

    override val parts = listOf<Phone.() -> Unit>({
        see("1 source missing")
        tap("Library")
        see("1 source missing")
        tap("Nightjar")
        // The store can't be reached
        tap(GET)
        see("Can't reach the stores")
        tap("Not now")
        seeNo("Can't reach the stores")
        see(GET)
        seeNo("1 source missing")

        tap("Nightjar ›")
        see(GET)
        seeNo("Continue")
        tap("Chapter 5")
        val _ = goToReader()
        see(GET)
        seeNo("Retry")
    })

    private companion object {
        const val GET = "Get source"
    }
}
