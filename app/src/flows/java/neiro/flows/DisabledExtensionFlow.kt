package neiro.flows

import tachiyomi.core.common.preference.Preference.Companion.appStateKey

/** Extensions came from another app, and none is trusted here: a search leads to turning them on, and to a store. */
class DisabledExtensionFlow : Flow() {
    override val comics = emptyList<Comic>()

    override fun fill(home: Home) {
        home.isSetUp()
        home.set(appStateKey("trusted_extensions"), emptySet<String>())
    }

    override val parts = listOf<Phone.() -> Unit>({
        see("1 disabled")
        write("nightjar")
        see("No sources yet")
        see("Add a store")
        seeNo("No results found")
        tap("1 disabled")
        see("Installed outside your stores")
    })
}
