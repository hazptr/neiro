package neiro.flows

/** Somebody without a source and a store searches for a series, and is shown to a store. */
class NewcomerFlow : Flow() {
    override val comics = emptyList<Comic>()
    override val hasSource = false

    override fun fill(home: Home) = home.isSetUp()

    override val parts = listOf<Phone.() -> Unit>({
        tap("Browse")
        write("nightjar")
        see("No sources yet")
        seeNo("No results found")
        see("Add a store")
    })
}
