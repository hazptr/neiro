package neiro.updates

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.ui.updates.UpdatesItem
import eu.kanade.tachiyomi.ui.updates.UpdatesViewModel
import eu.kanade.tachiyomi.util.lang.toLocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

/** Whether the Updates tab shows a series' chapters of one day together. */
@Inject
@SingleIn(AppScope::class)
class UpdateGrouping(preferenceStore: PreferenceStore) {

    val bySeries: Preference<Boolean> = preferenceStore.getBoolean("pref_neiro_updates_by_series", true)

    /** [items] in the order the tab shows them, which selecting a range goes by. */
    fun ordered(items: Flow<List<UpdatesItem>>): Flow<List<UpdatesItem>> =
        combine(items, bySeries.changes()) { list, bySeries ->
            if (bySeries) UpdateDay.of(list, true).flatMap { day -> day.cards.flatMap { it.items } } else list
        }

    /** [states] with the days the tab shows, worked out with them: the list on screen never waits for it. */
    fun byDay(states: Flow<UpdatesViewModel.State>): Flow<UpdatesViewModel.State> =
        combine(states, bySeries.changes()) { state, bySeries ->
            state.copy(days = UpdateDays.of(state.items, bySeries))
        }

    companion object {
        /** For Mihon's view model. */
        val instance: UpdateGrouping by lazy { updatesGraph().updateGrouping }
    }
}

/** What the Updates tab lists, [bySeries] or by chapter. */
@Immutable
data class UpdateDays(val bySeries: Boolean = true, val days: List<UpdateDay> = emptyList()) {
    companion object {
        fun of(items: List<UpdatesItem>, bySeries: Boolean) = UpdateDays(bySeries, UpdateDay.of(items, bySeries))
    }
}

/** A day of the Updates tab. */
@Immutable
data class UpdateDay(val date: LocalDate, val cards: List<UpdateCardItems>) {
    companion object {
        /** [items], newest first, by day and, when [bySeries], by series within it: each where its newest chapter is. */
        fun of(
            items: List<UpdatesItem>,
            bySeries: Boolean,
            zone: TimeZone = TimeZoneContext.System.currentTimeZone(),
        ): List<UpdateDay> = items
            .groupBy { it.update.dateFetch.toLocalDate(zone) }
            .map { (date, ofDay) ->
                val cards = if (bySeries) ofDay.groupBy { it.update.mangaId }.values else ofDay.map(::listOf)
                UpdateDay(date, cards.map { UpdateCardItems(date, it) })
            }
    }
}

/** One card of the Updates tab: the chapters of one series and day, the newest first. */
@Immutable
data class UpdateCardItems(val date: LocalDate, val items: List<UpdatesItem>) {
    val newest: UpdatesItem get() = items.first()

    /** Stays the same while chapters come and go; a card of its own chapter is that chapter's. */
    val key: String = "$date-${newest.update.mangaId}"

    val unread: Boolean = items.any { !it.update.read }

    val selected: Int = items.count { it.selected }
}
