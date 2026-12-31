package neiro.track

import androidx.compose.runtime.Immutable
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** The lists of the page about the scan, in their order. */
internal enum class TrackTab { TRACKED, NOT_TRACKED }

/** What the page shows. Compared by what it is, not by what is in it: that may be thousands of rows. */
@Immutable
internal class TrackPageState(
    val scan: ScanState,
    val lists: List<TrackList>,
    /** The user doesn't let MangaBaka look for the others. */
    val isWithoutMangaBaka: Boolean,
)

/** [count]: with those that don't stand in the [items] yet. */
@Immutable
internal class TrackList(val tab: TrackTab, val count: Int, val items: List<TrackItem>)

internal sealed interface TrackItem {

    data class Day(val day: LocalDate) : TrackItem

    /**
     * A series, how it [stands][on] with trackers by their ids, what there is to [say] of it and what its button does,
     * null while it has none. [isBusy]: that is being done.
     */
    @Immutable
    data class Row(
        val series: ScannedSeries,
        val on: Map<Long, OnTracker> = emptyMap(),
        val say: Say? = null,
        val act: Act? = null,
        val day: LocalDate? = null,
        val isBusy: Boolean = false,
    ) : TrackItem
}

/** The words of a row. */
internal sealed interface Say {
    data object Tracking : Say
    data object Queued : Say
    data object Ready : Say
    data object OneMatch : Say

    /** [of]: who the [reason] is about, by name; [words] are its own. */
    data class Why(val reason: NotTracked, val of: String = "", val words: String? = null) : Say

    /** The trackers named haven't got it. */
    data class Missing(val on: String) : Say
}

internal enum class Act { UNDO, CHOOSE, SEARCH, RETRY, LOG_IN, TRACK }

/**
 * All the lists go by. [undoing] and [atWork] are series by their ids: their tracking is being taken back, or they are
 * being put on trackers or in line for it. [isWorking]: the line moves. [tried]: those the user had tracked from here,
 * with the trackers they were to be on, null where their ids led nowhere. [sources]: their names. While [isHeld] nothing in Tracked moves but to close up.
 */
internal class TrackNow(
    val scan: ScanState,
    val results: ScanResults,
    val today: LocalDate,
    val undoing: Set<Long> = emptySet(),
    val atWork: Set<Long> = emptySet(),
    val isWorking: Boolean = false,
    val tried: Map<Long, String?> = emptyMap(),
    val sources: Map<Long, String> = emptyMap(),
    val isHeld: Boolean = false,
)

/** Makes the lists, each from [TrackNow] and the rows shown until then. [trackers] are the user's, in their order. */
internal class TrackLists(
    private val trackers: List<Long>,
    private val zone: TimeZone,
    private val nameOf: (Long) -> String,
) {
    fun tracked(now: TrackNow, shown: List<TrackItem.Row>): TrackList {
        val results = now.results
        val removed = results.notTracked.filter { it.reason == NotTracked.REMOVED }.mapTo(HashSet()) { it.series.id }
        val rows = results.tracked
            // He took it back while it was being tracked
            .filterNot { it.isTracking && it.series.id in removed }
            .map { one ->
                TrackItem.Row(
                    series = one.series,
                    on = one.trackers.entries.sortedBy { placeOf(it.key) }.associate { it.key to it.value },
                    say = if (one.isTracking) Say.Tracking else sayOf(one.trackers),
                    act = Act.UNDO,
                    day = one.at.toLocalDateTime(zone).date,
                    isBusy = one.series.id in now.undoing,
                )
            }
        val ordered = if (now.isHeld) kept(shown, rows) else rows
        val items = ArrayList<TrackItem>(ordered.size + 1)
        var day = now.today.takeIf { now.scan is ScanState.Running }
        ordered.forEach { row ->
            if (row.day != day) row.day?.let { items += TrackItem.Day(it) }
            day = row.day
            items += row
        }
        return TrackList(TrackTab.TRACKED, rows.size, items)
    }

    /** What went most wrong, of all it did with. */
    private fun sayOf(on: Map<Long, OnTracker>): Say? {
        val what = GRAVEST.find { it in on.values } ?: return null
        val names = on.filterValues { it == what }.keys.sortedBy(::placeOf).joinToString(transform = nameOf)
        return when (what) {
            OnTracker.LOGGED_OUT -> Say.Why(NotTracked.LOGGED_OUT, names)
            OnTracker.UNREACHED -> Say.Why(NotTracked.TRACKER_UNREACHED, names)
            OnTracker.REFUSED -> Say.Why(NotTracked.REFUSED, names)
            else -> Say.Missing(names)
        }
    }

    private fun placeOf(tracker: Long): Int = trackers.indexOf(tracker).let { if (it < 0) trackers.size else it }

    /** Those that only wait for the user first. What stands there stays where it is while the page is open. */
    fun notTracked(now: TrackNow, shown: List<TrackItem.Row>): TrackList {
        val results = now.results
        val rows = buildList {
            results.ready.mapTo(this) { one ->
                val on = one.trackerIds.sortedBy(::placeOf).associateWith { OnTracker.READY }
                TrackItem.Row(one.series, on, Say.Ready, Act.TRACK)
            }
            results.toCheck.mapTo(this) { TrackItem.Row(it.series, say = Say.OneMatch, act = Act.CHOOSE) }
            results.notTracked.mapTo(this) { one ->
                val of = when (one.reason) {
                    NotTracked.SOURCE_UNREACHED -> now.sources[one.series.cover.sourceId].orEmpty()
                    NotTracked.MANGABAKA_UNREACHED -> MANGABAKA
                    else -> one.trackerId?.let(nameOf).orEmpty()
                }
                TrackItem.Row(one.series, say = Say.Why(one.reason, of, one.words), act = actOf(one.reason))
            }
        }.distinctBy { it.series.id }.map { row ->
            val id = row.series.id
            when {
                id in now.atWork -> row.copy(say = if (now.isWorking) Say.Tracking else Say.Queued, act = null)

                row.act == Act.TRACK && id in now.tried -> now.tried[id].let { on ->
                    if (on == null) {
                        row.copy(on = emptyMap(), say = Say.Why(NotTracked.NO_MATCH), act = Act.SEARCH)
                    } else {
                        row.copy(say = Say.Why(NotTracked.REFUSED, on))
                    }
                }

                else -> row
            }
        }
        val standing = kept(shown, rows)
        val ids = standing.mapTo(HashSet()) { it.series.id }
        return TrackList(TrackTab.NOT_TRACKED, rows.size, standing + rows.filter { it.series.id !in ids })
    }

    /** Those of [shown] that are still there, in that order and under their day, as they are in [rows]. */
    private fun kept(shown: List<TrackItem.Row>, rows: List<TrackItem.Row>): List<TrackItem.Row> {
        val byId = rows.associateBy { it.series.id }
        return shown.mapNotNull { old -> byId[old.series.id]?.copy(day = old.day) }
    }

    private companion object {
        val GRAVEST = listOf(OnTracker.LOGGED_OUT, OnTracker.UNREACHED, OnTracker.REFUSED, OnTracker.MISSING)

        fun actOf(reason: NotTracked): Act = when (reason) {
            NotTracked.SEVERAL_MATCHES -> Act.CHOOSE

            NotTracked.NO_MATCH, NotTracked.NO_LINKS -> Act.SEARCH

            NotTracked.TRACKER_UNREACHED, NotTracked.MANGABAKA_UNREACHED, NotTracked.SOURCE_UNREACHED,
            NotTracked.REFUSED,
            -> Act.RETRY

            NotTracked.LOGGED_OUT -> Act.LOG_IN

            NotTracked.REMOVED, NotTracked.SKIPPED -> Act.TRACK
        }
    }
}
