package neiro.library

import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import neiro.preview.contentRatingLabel
import neiro.track.Logins
import neiro.updates.UpdateFilter
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.i18n.MR

/** A library filter that's on: its name, and whether it excludes ("Not unread") instead of including. */
data class ActiveFilter(val label: FilterLabel, val excluded: Boolean)

/** A filter's name: one of the library's strings, a tracker's name, or a language. */
sealed interface FilterLabel {
    data class Res(val res: StringResource) : FilterLabel
    data class Name(val name: String) : FilterLabel
    data class Language(val tag: String) : FilterLabel
}

/** The library's filters that are on, the ones Mihon counts as active filters, and clearing them all. */
@Inject
@SingleIn(AppScope::class)
class LibraryFilters(
    private val preferences: LibraryPreferences,
    private val trackerManager: TrackerManager,
    private val logins: Logins,
    private val updateFilter: UpdateFilter,
    private val details: DetailFilter,
) {
    private fun fixed(): List<Pair<FilterLabel, Preference<TriState>>> = listOf(
        FilterLabel.Res(MR.strings.label_downloaded) to preferences.filterDownloaded,
        FilterLabel.Res(MR.strings.action_filter_unread) to preferences.filterUnread,
        FilterLabel.Res(MR.strings.label_started) to preferences.filterStarted,
        FilterLabel.Res(MR.strings.action_filter_bookmarked) to preferences.filterBookmarked,
        FilterLabel.Res(MR.strings.completed) to preferences.filterCompleted,
        FilterLabel.Res(MR.strings.neiro_updates_filter_failed) to updateFilter.failed,
        FilterLabel.Res(MR.strings.neiro_updates_filter_skipped) to updateFilter.skipped,
        FilterLabel.Res(MR.strings.action_filter_interval_custom) to preferences.filterIntervalCustom,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun all(): Flow<List<Pair<FilterLabel, Preference<TriState>>>> = logins.changes.map { trackers ->
        fixed() + trackers.map { FilterLabel.Name(it.name) to preferences.filterTracking(it.id.toInt()) }
    }

    /** The filters that are on, in the filter sheet's order. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun active(): Flow<List<ActiveFilter>> = all().flatMapLatest { filters ->
        if (filters.isEmpty()) return@flatMapLatest flowOf(emptyList())
        combine(filters.map { (label, pref) -> pref.changes().map { label to it } }) { activeFilters(it.toList()) }
    }.combine(details.rules) { active, rules ->
        active + activeFilters(rules.states.map { labelOf(it.key) to it.value })
    }

    private fun labelOf(value: DetailFilter.Value): FilterLabel = when (value) {
        is DetailFilter.Value.Ages -> FilterLabel.Res(contentRatingLabel(value.rating))
        is DetailFilter.Value.Language -> FilterLabel.Language(value.tag)
    }

    /** Turns every filter off, the trackers' too. */
    fun clear() {
        details.clear()
        fixed().forEach { it.second.set(TriState.DISABLED) }
        trackerManager.trackers.forEach { preferences.filterTracking(it.id.toInt()).set(TriState.DISABLED) }
    }
}

/** The filters on among [states] (each filter's name and state), in order. */
fun activeFilters(states: List<Pair<FilterLabel, TriState>>): List<ActiveFilter> = states.mapNotNull { (label, state) ->
    when (state) {
        TriState.DISABLED -> null
        TriState.ENABLED_IS -> ActiveFilter(label, excluded = false)
        TriState.ENABLED_NOT -> ActiveFilter(label, excluded = true)
    }
}

@ContributesTo(AppScope::class)
interface LibraryControlsGraph {
    val libraryFilters: LibraryFilters
    val detailFilter: DetailFilter
}
