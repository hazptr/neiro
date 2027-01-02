package neiro.flows

import org.robolectric.Shadows.shadowOf
import tachiyomi.core.common.preference.Preference.Companion.appStateKey

/** Android 11 ends the app once it may install. Back on the restore's page, the source he wanted there is got. */
class InstallGoesOnFlow : Flow() {
    override val comics = emptyList<Comic>()

    override fun fill(home: Home) {
        home.isSetUp()
        home.library("Nightjar")
        home.onDatabase { it.exec("UPDATE manga SET source_id = $GONE") }
        home.store()
        home.set(appStateKey("neiro_restore_stage"), "RESTORED")
        home.set(appStateKey("neiro_install_wanted"), "$GONE")
    }

    override val parts = listOf<Phone.() -> Unit>({
        shadowOf(graph.context.packageManager).setCanRequestPackageInstalls(true)
        see("Restored")
        // It was asked for, which this one's store doesn't answer
        see("Can't reach the stores")
    })

    private companion object {
        const val GONE = 99L
    }
}
