package neiro.details

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

/**
 * The links of covers still to load that turned out to have none: [LinkedCovers] doesn't ask there again until the user
 * restores a backup or gives a series that cover.
 */
@Inject
@SingleIn(AppScope::class)
class GoneCovers(preferenceStore: PreferenceStore) {
    private val kept = preferenceStore.getStringSet(Preference.appStateKey("neiro_gone_covers"), emptySet())

    fun links(): Set<String> = kept.get()

    fun add(link: String) = change { it + link }

    fun forget(link: String) = change { it - link }

    fun forgetAll() = change { emptySet() }

    @Synchronized
    private fun change(to: (Set<String>) -> Set<String>) {
        val before = kept.get()
        val after = to(before)
        if (after != before) kept.set(after)
    }
}
