package neiro.flows

/** Somebody without a source and a store comes to Browse, searches for a series and is shown to a store. */
class NewcomerFlow : Flow() {
    override val comics = emptyList<Comic>()
    override val hasSource = false

    override fun fill(home: Home) = home.isSetUp()

    override val parts = listOf<Phone.() -> Unit>({
        see("No sources yet")
        write("nightjar")
        see("No sources yet")
        seeNo("No results found")
        tap("Add a store")
        write("${Sites.STORE}/index.pb", into = "Store address")
        tap("Add")
        // That of the test
        see("Can't reach it")
    })
}
