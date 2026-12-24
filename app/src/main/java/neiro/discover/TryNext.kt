package neiro.discover

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import neiro.home.HomeChoice
import neiro.home.HomeContent
import neiro.home.HomeData
import neiro.names.SeriesName
import neiro.series.SeriesKey
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.asMangaCover

/** A series in Home's Try next row. */
@Immutable
data class TryNextSeries(
    val mangaId: Long,
    val key: SeriesKey,
    val title: String,
    val cover: MangaCover,
    val reason: Reason,
) {
    /** Why it is there. */
    @Immutable
    sealed interface Reason {
        /** New to the user, for its [Suggestion.reasons]. */
        data class Like(val suggestion: Suggestion) : Reason

        /** In the library with [chapters], none read. */
        data class NotStarted(val chapters: Int) : Reason

        /** In the library, not read for a while; [number] is the last chapter read, null when it has none. */
        data class Stopped(val number: Double?) : Reason
    }
}

/**
 * Home's Try next row: suggestions ([Discovery]) and the user's own series that wait. The same order all day, also after
 * a restart, but the day's first suggestions go in at once. Empty when there is nothing, and then there is no row.
 */
@SingleIn(AppScope::class)
class TryNext internal constructor(
    suggestions: Flow<List<Suggestion>?>,
    home: Flow<HomeContent?>,
    preferenceStore: PreferenceStore,
    private val today: () -> Long,
) {

    @Inject
    constructor(discovery: Discovery, homeData: HomeData, preferenceStore: PreferenceStore) :
        this(discovery.suggestions, homeData.content, preferenceStore, HomeChoice::today)

    /**
     * The day (since 1970), with "own" while nothing new was in the row, then the name of each series that was in it on
     * that day, a line each.
     */
    private val shown = preferenceStore.getString(Preference.appStateKey("neiro_try_next"), "")

    /** Null until read the first time. */
    val row: StateFlow<List<TryNextSeries>?> =
        combine(suggestions.filterNotNull(), home.filterNotNull()) { new, home ->
            if (home.complete) row(new, home) else null
        }
            .filterNotNull()
            .flowOn(Dispatchers.IO)
            .stateIn(CoroutineScope(SupervisorJob()), SharingStarted.WhileSubscribed(5_000), null)

    private fun row(suggestions: List<Suggestion>, home: HomeContent): List<TryNextSeries> {
        val new = suggestions.map {
            of(it.best, TryNextSeries.Reason.Like(it))
        }
        val stopped = home.stopped.sortedBy { HomeChoice.turn(it.mangaId, today()) }.map {
            TryNextSeries(it.mangaId, it.key, it.title, it.cover, TryNextSeries.Reason.Stopped(it.lastNumber))
        }
        val notStarted = home.notStarted.map {
            of(it.manga, TryNextSeries.Reason.NotStarted(it.chapters))
        }
        val day = "${today()}"
        // One of each in turn: a big library has far more not started
        val own = (0..<HomeChoice.ROW_MAX).flatMap { listOfNotNull(stopped.getOrNull(it), notStarted.getOrNull(it)) }
        val onlyOwn = "$day own"
        // Made before there was anything new: then the new ones go in now, not tomorrow
        val kept = shown.get().lines().takeIf { it.first() == day || (it.first() == onlyOwn && new.isEmpty()) }
            ?: listOf(if (new.isEmpty()) onlyOwn else day)
        val row = mix(new, own, before = kept.drop(1))
        // One that left keeps its place: it comes back there when that is undone
        val now = (kept + row.map { SeriesName.key(it.title) }).distinct().joinToString("\n")
        if (now != shown.get()) shown.set(now)
        return row
    }

    private fun of(manga: Manga, reason: TryNextSeries.Reason) =
        TryNextSeries(manga.id, SeriesKey.of(manga), manga.title, manga.asMangaCover(), reason)

    internal companion object {
        /**
         * Two of [new], one of [own], the best first, and the other when one runs out. Those in [before], the names in
         * the row earlier today, keep their order in front.
         */
        fun mix(new: List<TryNextSeries>, own: List<TryNextSeries>, before: List<String>): List<TryNextSeries> {
            val left = (own + new).associateByTo(LinkedHashMap()) { SeriesName.key(it.title) }
            val row = before.mapNotNull(left::remove).toMutableList()
            val (moreOwn, moreNew) = left.values.partition { it.reason !is TryNextSeries.Reason.Like }
                .let { (own, new) -> ArrayDeque(own) to ArrayDeque(new) }
            while (row.size < HomeChoice.ROW_MAX) {
                val turnOfOwn = row.size % 3 == 2
                row += (if (turnOfOwn) moreOwn.removeFirstOrNull() else moreNew.removeFirstOrNull())
                    ?: moreNew.removeFirstOrNull() ?: moreOwn.removeFirstOrNull() ?: break
            }
            return row.take(HomeChoice.ROW_MAX)
        }
    }
}

@ContributesTo(AppScope::class)
interface DiscoverGraph {
    val discoverFill: DiscoverFill
    val notInterested: NotInterested
    val tryNext: TryNext
}
