package neiro.track

import androidx.compose.runtime.Immutable
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import neiro.trackers.Tracker

/** The lists of the page about the scan, in their order. */
enum class TrackTab { TRACKED, READY, CHECK, NOT_TRACKED }

/** What the page shows. Compared by what it is, not by what is in it: that may be thousands of rows. */
@Immutable
class TrackPageState(
    val view: TrackView,
    val scan: ScanState,
    val lists: List<TrackList>,
    /** The user doesn't let MangaBaka look for the others. */
    val isWithoutMangaBaka: Boolean,
    /** The trackers that some of the ready ones could go on, by their ids. */
    val readyOn: List<Long> = emptyList(),
    /** And of those to check. */
    val checkOn: List<Long> = emptyList(),
    val to: TrackTo = TrackTo(),
)

/** [count]: with those that don't stand in the [items] yet. */
@Immutable
class TrackList(val tab: TrackTab, val count: Int, val items: List<TrackItem>)

sealed interface TrackItem {

    data class Day(val day: LocalDate) : TrackItem

    /**
     * A series, how it [stands][on] with trackers by their ids, what there is to [say] of it and what its button does,
     * null while it has none. [isBusy]: that is being done. One to check is to be compared with its [match]. One that
     * [comes without a tick][isUnticked] only gets it from the user.
     */
    @Immutable
    data class Row(
        val series: ScannedSeries,
        val on: Map<Long, OnTracker> = emptyMap(),
        val say: Say? = null,
        val act: Act? = null,
        val day: LocalDate? = null,
        val isBusy: Boolean = false,
        val match: Match? = null,
        val isUnticked: Boolean = false,
    ) : TrackItem {
        fun isTicked(choices: ReadyChoices.Choices): Boolean =
            choices.ticks[series.id] ?: !(isUnticked || choices.isLost)
    }
}

/** The words of a row. */
sealed interface Say {
    data object Tracking : Say
    data object Queued : Say

    /** How it will stand on the lists. [isByTitle]: nothing but its title says that the entry there is this series. */
    data class Will(val read: ReadTo, val isByTitle: Boolean = false) : Say

    /** [of]: who the [reason] is about, by name; [words] are its own. */
    data class Why(val reason: NotTracked, val of: String = "", val words: String? = null) : Say

    /** The trackers named haven't got it. */
    data class Missing(val on: String) : Say
}

enum class Act { UNDO, CHOOSE, SEARCH, RETRY, LOG_IN, TRACK }

/**
 * All the lists go by. [undoing] and [atWork] are series by their ids: their tracking is being taken back, or they are
 * being put on trackers or in line for it. [isWorking]: the line moves. [tried]: those the user had tracked from here,
 * with the trackers they were to be on, null where their ids led nowhere. [answered]: those he settled in Check, by
 * whether they are to be tracked, and so for Ready. [passed]: those he saw there and said nothing of, in that order. [sources]: their names. [readTo]: how far he is with the ready ones.
 * Both go [to] these trackers. While [isHeld] nothing in Tracked moves but to close up.
 */
class TrackNow(
    val scan: ScanState,
    val results: ScanResults,
    val today: LocalDate,
    val undoing: Set<Long> = emptySet(),
    val atWork: Set<Long> = emptySet(),
    val isWorking: Boolean = false,
    val tried: Map<Long, String?> = emptyMap(),
    val answered: Map<Long, Boolean> = emptyMap(),
    val passed: List<Long> = emptyList(),
    val sources: Map<Long, String> = emptyMap(),
    val readTo: Map<Long, ReadTo> = emptyMap(),
    val to: TrackTo = TrackTo(),
    val isHeld: Boolean = false,
)

/**
 * Makes the lists, each from [TrackNow] and the rows shown until then. [trackers] are the user's, in their order.
 */
class TrackLists(
    private val trackers: List<Tracker>,
    private val zone: TimeZone,
    private val nameOf: (Long) -> String,
) {
    private val private = trackers.filter { it.canBePrivate }.mapTo(HashSet()) { it.id }

    fun tracked(now: TrackNow, shown: List<TrackItem.Row>): TrackList {
        val results = now.results
        val failed = results.picked.associate { it.series.id to it.picks.filter { pick -> pick.hasFailed } }
        val removed = results.notTracked.filter { it.reason == NotTracked.REMOVED }.mapTo(HashSet()) { it.series.id }
        val coming = coming(now)
        val comingIds = coming.mapTo(HashSet()) { it.series.id }
        val rows = coming + results.tracked
            // He took it back while it was being tracked
            .filterNot { (it.isTracking && it.series.id in removed) || it.series.id in comingIds }
            .map { one ->
                val on = one.trackers + failed[one.series.id].orEmpty().associate { it.trackerId to stateOf(it) }
                TrackItem.Row(
                    series = one.series,
                    on = inOrder(on),
                    say = if (one.isTracking) Say.Tracking else sayOf(on),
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

    /** What he had tracked in Ready or Check and isn't yet, the last first: so each has its place already once it is. */
    private fun coming(now: TrackNow): List<TrackItem.Row> {
        val on = now.results.tracked.associate { it.series.id to it.trackers }
        val picked = now.results.picked.mapNotNull { one ->
            val open = one.picks.filterNot { it.hasFailed }.ifEmpty { return@mapNotNull null }
            one.series to on[one.series.id].orEmpty() + open.associate { it.trackerId to OnTracker.READY }
        }
        val ids = picked.mapTo(HashSet()) { (series, _) -> series.id }
        val ready = now.results.ready.filter { now.answered[it.series.id] == true && it.series.id !in ids }
            .map { one -> one.series to goesOn(one, now.to).associateWith { OnTracker.READY } }
        val about = ready + now.results.toCheck.filter { now.answered[it.series.id] == true }
            .map { it.series to trackersOf(it.match, now.to) }
        return (picked + about).asReversed().map { (series, trackers) ->
            TrackItem.Row(
                series = series,
                on = inOrder(trackers),
                say = if (now.isWorking) Say.Tracking else Say.Queued,
                act = Act.UNDO,
                day = now.today,
                isBusy = series.id in now.undoing,
            )
        }
    }

    /** Where it goes with Track: nowhere if he has all it could go on off. */
    private fun goesOn(one: ScanResults.Ready, to: TrackTo): List<Long> = one.trackerIds.goingTo(to)

    private fun List<Long>.goingTo(to: TrackTo) = filter { it !in to.off && (!to.isPrivate || it in private) }

    private fun trackersOf(match: Match): List<Long> = trackers.filter { it.site in match.ids }.map { it.id }

    private fun trackersOf(match: Match, to: TrackTo): Map<Long, OnTracker> =
        trackersOf(match).goingTo(to).associateWith { OnTracker.READY }

    private fun inOrder(on: Map<Long, OnTracker>): Map<Long, OnTracker> =
        on.entries.sortedBy { placeOf(it.key) }.associate { it.key to it.value }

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

    private fun placeOf(tracker: Long): Int = trackers.indexOfFirst { it.id == tracker }.let {
        if (it <
            0
        ) {
            trackers.size
        } else {
            it
        }
    }

    /** What only waits for his tap, those that would go nowhere too. The rows stand as in [check]. */
    fun ready(now: TrackNow, shown: List<TrackItem.Row>): TrackList {
        val rows = now.results.ready.filterNot {
            it.series.id in now.answered || it.series.id in now.undoing
        }.map { one ->
            TrackItem.Row(
                series = one.series,
                on = inOrder(goesOn(one, now.to).associateWith { OnTracker.READY }),
                say = now.readTo[one.series.id]?.let { Say.Will(it, one.isUnsure) },
                isUnticked = one.isLeftOut || one.isUnsure,
            )
        }
        return TrackList(TrackTab.READY, rows.size, standing(shown, rows))
    }

    /** The trackers that some of the ready ones could go on. */
    fun readyOn(now: TrackNow): List<Long> {
        val on = now.results.ready.flatMapTo(HashSet()) { it.trackerIds }
        return trackers.map { it.id }.filter { it in on }
    }

    /** And of those to check. */
    fun checkOn(now: TrackNow): List<Long> {
        val on = now.results.toCheck.flatMapTo(HashSet()) { trackersOf(it.match) }
        return trackers.map { it.id }.filter { it in on }
    }

    /**
     * What the user has to compare. What stands there stays where it is, and new ones come in at the end; after all that
     * can be tracked those he [passed over][TrackNow.passed], and last those that would go nowhere. Only where the title,
     * the author and the chapters agree it comes with a tick.
     */
    fun check(now: TrackNow, shown: List<TrackItem.Row>): TrackList {
        val rows = now.results.toCheck.filterNot { it.series.id in now.answered || it.series.id in now.undoing }
            // He is logged out of all it could go on
            .filter { trackersOf(it.match).isNotEmpty() }
            .map {
                TrackItem.Row(
                    series = it.series,
                    on = trackersOf(it.match, now.to),
                    match = it.match,
                    isUnticked = it.match.proof != Proof.NAME_AND_AUTHOR,
                )
            }
        val order = compareBy<TrackItem.Row>({ it.on.isEmpty() }, { now.passed.indexOf(it.series.id) })
        return TrackList(TrackTab.CHECK, rows.size, standing(shown, rows).sortedWith(order))
    }

    /** Those that only wait for the user first. What stands there stays where it is while the page is open. */
    fun notTracked(now: TrackNow, shown: List<TrackItem.Row>): TrackList {
        val results = now.results
        val rows = buildList {
            results.picked.mapNotNullTo(this) { one ->
                one.picks.takeIf { all -> all.all { it.hasFailed } }?.let { failed(one.series, it) }
            }
            results.notTracked.mapTo(this) { one ->
                val of = when (one.reason) {
                    NotTracked.SOURCE_UNREACHED -> now.sources[one.series.cover.sourceId].orEmpty()
                    NotTracked.MANGABAKA_UNREACHED -> MANGABAKA
                    else -> one.trackerId?.let(nameOf).orEmpty()
                }
                TrackItem.Row(one.series, say = Say.Why(one.reason, of, one.words), act = actOf(one.reason))
            }
        }.distinctBy { it.series.id }.filterNot { it.series.id in now.undoing }.map { row ->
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
        return TrackList(TrackTab.NOT_TRACKED, rows.size, standing(shown, rows))
    }

    /** One whose [picks] couldn't be linked: what stands in the way first, of whom. */
    private fun failed(series: ScannedSeries, picks: List<Pick>): TrackItem.Row {
        val first = picks.find { it.needsLogin } ?: picks.first()
        val names = picks.filter { it.needsLogin == first.needsLogin && it.said == first.said }
            .map { it.trackerId }.sortedBy(::placeOf).joinToString(transform = nameOf)
        val reason = if (first.needsLogin) NotTracked.LOGGED_OUT else NotTracked.REFUSED
        return TrackItem.Row(series, say = Say.Why(reason, names, first.said), act = actOf(reason))
    }

    private fun stateOf(pick: Pick) = if (pick.needsLogin) OnTracker.LOGGED_OUT else OnTracker.REFUSED

    /** [rows] with those of [shown] first, as they stand there. */
    private fun standing(shown: List<TrackItem.Row>, rows: List<TrackItem.Row>): List<TrackItem.Row> {
        val standing = kept(shown, rows)
        val ids = standing.mapTo(HashSet()) { it.series.id }
        return standing + rows.filter { it.series.id !in ids }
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

            NotTracked.REMOVED, NotTracked.SKIPPED, NotTracked.UNSURE -> Act.TRACK
        }
    }
}
