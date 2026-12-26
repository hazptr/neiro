package neiro.discover

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import neiro.names.SeriesName
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.minusAssign
import tachiyomi.core.common.preference.plusAssign

/**
 * The titles of the series the user doesn't want suggested, on any source ([SeriesName.key]). An ordinary preference, so
 * it's in backups, and Mihon keeps it too.
 */
@Inject
@SingleIn(AppScope::class)
class NotInterested(preferenceStore: PreferenceStore) {

    private val preference = preferenceStore.getStringSet("pref_neiro_not_interested", emptySet())

    val titles: Flow<Set<String>> = preference.changes()

    fun keys(): Set<String> = preference.get().mapTo(HashSet(), SeriesName::key)

    fun add(title: String) {
        preference += title
    }

    /** Takes [title] back. */
    fun remove(title: String) {
        preference -= title
    }
}
