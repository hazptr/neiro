package neiro.gestures

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import mihon.core.metro.metroGraph
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** What the user made of the gestures that can change. */
@Inject
@SingleIn(AppScope::class)
class GesturePreferences(private val preferenceStore: PreferenceStore) {

    val doubleTapCover = preferenceStore.getEnum("pref_neiro_gesture_double_tap_cover", CoverAction.PAGE)

    val holdCover = preferenceStore.getEnum("pref_neiro_gesture_hold_cover", CoverAction.SELECT)

    /** Whether holding [tab] does what it can. */
    fun holdTab(tab: TabGesture): Preference<Boolean> =
        preferenceStore.getBoolean("pref_neiro_gesture_hold_${tab.name.lowercase()}", true)

    companion object {
        val instance: GesturePreferences by lazy {
            Injekt.get<Application>().metroGraph<GestureGraph>().gesturePreferences
        }
    }
}

@ContributesTo(AppScope::class)
interface GestureGraph {
    val gesturePreferences: GesturePreferences
}
