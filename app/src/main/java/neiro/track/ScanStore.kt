package neiro.track

import androidx.compose.runtime.Immutable
import app.cash.sqldelight.db.SqlCursor
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.details.SeriesEditStore
import tachiyomi.domain.manga.model.MangaCover
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** Where a series is in a scan of the library. */
enum class ScanStep { SOURCE, IDS, TITLE }

/**
 * What came of a series: its ids lead to trackers the library isn't tracked on ([READY]), MangaBaka has one match for
 * its title ([CHECK]), or there is nothing to say of it, as it stands where it can or isn't to be tracked any more
 * ([NOTHING]).
 */
enum class ScanResult { TRACKED, READY, CHECK, NOT_TRACKED, NOTHING }

/** Why a series isn't tracked. The user [REMOVED] or [SKIPPED] it, or its tracker [REFUSED] the entry, in its own words if it gave any. */
enum class NotTracked {
    SEVERAL_MATCHES,
    NO_MATCH,
    NO_LINKS,
    TRACKER_UNREACHED,
    MANGABAKA_UNREACHED,
    SOURCE_UNREACHED,
    LOGGED_OUT,
    REFUSED,
    REMOVED,
    SKIPPED,
}

/** How a series stands with a tracker: it could be put there ([READY]), or the tracker hasn't got it ([MISSING]). */
enum class OnTracker { TRACKED, READY, MISSING, UNREACHED, LOGGED_OUT, REFUSED }

/** Who named the entry a series was linked to. */
enum class Basis { SOURCE, MANGABAKA }

/** What the page about the scan shows of a series. */
@Immutable
data class ScannedSeries(val id: Long, val title: String, val cover: MangaCover)

/**
 * The last scan and what was tracked by itself, in the order of the page's lists. [tracked]: since 30 days, by whatever
 * brought it, the latest first. The others are those of the last scan; one with [ready] trackers may be tracked on
 * others.
 */
@Immutable
data class ScanResults(
    val tracked: List<Tracked>,
    val ready: List<Ready>,
    val toCheck: List<ToCheck>,
    val notTracked: List<Missed>,
    /** What he had tracked of what was left [toCheck] and isn't on each tracker yet, in the order he did. */
    val picked: List<Picked> = emptyList(),
) {
    /** [trackers] by their ids. [isTracking]: it is being put on those not [OnTracker.TRACKED] yet. */
    @Immutable
    data class Tracked(
        val series: ScannedSeries,
        val trackers: Map<Long, OnTracker>,
        val at: Instant,
        val isTracking: Boolean = false,
    )

    @Immutable
    data class Ready(val series: ScannedSeries, val trackerIds: List<Long>)

    @Immutable
    data class ToCheck(val series: ScannedSeries, val match: Match)

    @Immutable
    data class Picked(val series: ScannedSeries, val picks: List<AutoTracking.Pick>)

    /** [trackerId]: the one the [reason] is about; [words] are its own. */
    @Immutable
    data class Missed(
        val series: ScannedSeries,
        val reason: NotTracked,
        val trackerId: Long? = null,
        val words: String? = null,
    )
}

/**
 * The last scan of the library, in [NeiroTables.ScanSeries], and what was tracked without the user picking it, in
 * [NeiroTables.ScanTracker]: for 30 days, the latest 500 series. Not in backups. Times are in epoch milliseconds.
 */
@Inject
class ScanStore(private val db: NeiroDb, private val edits: SeriesEditStore) {

    // The scan

    /** A series of a scan, from its [step] on; or for one without, why the user has it [leftOut]. */
    data class Start(val mangaId: Long, val step: ScanStep?, val leftOut: NotTracked? = null)

    /**
     * A scan goes through [series] in this order. What was tracked by the one that still runs stays when it [goesOn].
     */
    suspend fun begin(series: List<Start>, goesOn: Boolean) = db.transaction {
        val ids = Json.encodeToString(series.map { it.mangaId })
        // Until it is through again: when its source failed is still of use
        db.execute(
            "DELETE FROM $SERIES WHERE manga_id NOT IN (SELECT value FROM json_each(?)) AND NOT (? AND result IS ?)",
            ids,
            goesOn,
            ScanResult.TRACKED.name,
        )
        db.execute(
            """
            DELETE FROM $TRACKER WHERE state = ? OR
                manga_id NOT IN (SELECT manga_id FROM $TRACKER WHERE state = ?)
            """,
            OnTracker.READY.name,
            OnTracker.TRACKED.name,
        )
        series.withIndex().groupBy { (_, one) -> one.step to one.leftOut }.forEach { (begins, those) ->
            val (step, leftOut) = begins
            db.execute(
                """
                INSERT INTO $SERIES(manga_id, turn, step, result, reason)
                SELECT value ->> 0, value ->> 1, ?, ?, ? FROM json_each(?) WHERE true
                ON CONFLICT(manga_id) DO UPDATE SET turn = excluded.turn, step = excluded.step,
                    result = excluded.result, reason = excluded.reason, tracker_id = NULL, words = NULL
                """,
                step?.ordinal,
                ScanResult.NOT_TRACKED.name.takeIf { leftOut != null },
                leftOut?.name,
                Json.encodeToString(those.map { (turn, one) -> listOf(one.mangaId, turn.toLong()) }),
            )
        }
        changed()
    }

    /** The series still to go through at [step], in their order. */
    suspend fun open(step: ScanStep): List<Long> =
        db.query("SELECT manga_id FROM $SERIES WHERE step = ? ORDER BY turn", step.ordinal) { getLong(0)!! }

    /** Those whose source is still to be asked, by their sources: the ones that failed before last, the latest at the end. */
    suspend fun openAtSource(): Map<Long, List<Long>> = db.query(
        """
        SELECT m.source_id, s.manga_id FROM $SERIES s JOIN manga m ON m.id = s.manga_id WHERE s.step = ?
        ORDER BY s.source_failed_at IS NOT NULL, s.source_failed_at, s.turn
        """,
        ScanStep.SOURCE.ordinal,
    ) { getLong(0)!! to getLong(1)!! }.groupBy({ it.first }, { it.second })

    suspend fun isOpen(mangaId: Long): Boolean =
        db.queryOne("SELECT 1 FROM $SERIES WHERE manga_id = ? AND step IS NOT NULL", mangaId) { } != null

    suspend fun hasOpen(): Boolean = db.queryOne("SELECT 1 FROM $SERIES WHERE step IS NOT NULL LIMIT 1") { } != null

    /** Whether the scan has something to say, or still to do. */
    suspend fun hasAny(): Boolean = db.queryOne(
        "SELECT 1 FROM $SERIES WHERE $NOT_LEFT_OUT LIMIT 1",
    ) { } != null

    suspend fun toStep(mangaId: Long, step: ScanStep) =
        change("UPDATE $SERIES SET step = ? WHERE manga_id = ? AND step IS NOT NULL", step.ordinal, mangaId)

    suspend fun sourceFailed(mangaId: Long, now: Long) =
        change("UPDATE $SERIES SET source_failed_at = ? WHERE manga_id = ?", now, mangaId)

    suspend fun hasSourceFailed(mangaId: Long, since: Long): Boolean = db.queryOne(
        "SELECT 1 FROM $SERIES WHERE manga_id = ? AND source_failed_at >= ?",
        mangaId,
        since,
    ) { } != null

    /** [mangaId] has to be tried again for [reason], after the others. */
    suspend fun later(mangaId: Long, reason: NotTracked, trackerId: Long?) = change(
        """
        UPDATE $SERIES SET reason = ?, tracker_id = ?, turn = (SELECT MAX(turn) + 1 FROM $SERIES)
        WHERE manga_id = ? AND step IS NOT NULL
        """,
        reason.name,
        trackerId,
        mangaId,
    )

    /** The scan is through with [mangaId]. */
    suspend fun settle(
        mangaId: Long,
        result: ScanResult,
        reason: NotTracked? = null,
        trackerId: Long? = null,
        words: String? = null,
    ) = change(
        """
        UPDATE $SERIES SET step = NULL, result = ?, reason = ?, tracker_id = ?, words = ?
        WHERE manga_id = ? AND step IS NOT NULL
        """,
        result.name,
        reason?.name,
        trackerId,
        words,
        mangaId,
    )

    /** What is still open was tried too often: it stays as it is, for its own reason or else [reason]. */
    suspend fun giveUp(since: Long, reason: NotTracked, trackerId: Long?) = change(
        """
        UPDATE $SERIES SET step = NULL,
            result = CASE WHEN manga_id IN (SELECT manga_id FROM $TRACKER WHERE state = ? AND at >= ?)
                THEN ? ELSE ? END,
            tracker_id = CASE WHEN reason IS NULL THEN ? ELSE tracker_id END,
            reason = COALESCE(reason, ?)
        WHERE step IS NOT NULL
        """,
        OnTracker.TRACKED.name,
        since,
        ScanResult.TRACKED.name,
        ScanResult.NOT_TRACKED.name,
        trackerId,
        reason.name,
    )

    /** The scan has another look at [mangaId], which it didn't get tracked. */
    suspend fun reopen(mangaId: Long) = change(
        """
        UPDATE $SERIES SET step = CASE reason WHEN ? THEN ? ELSE ? END, result = NULL, reason = NULL, tracker_id = NULL,
            words = NULL, source_failed_at = NULL
        WHERE manga_id = ? AND result = ?
        """,
        NotTracked.SOURCE_UNREACHED.name,
        ScanStep.SOURCE.ordinal,
        ScanStep.IDS.ordinal,
        mangaId,
        ScanResult.NOT_TRACKED.name,
    )

    /** The user said that [mangaId] is nothing that was found for it. */
    suspend fun noneOf(mangaId: Long) = change(
        """
        UPDATE $SERIES SET step = NULL, result = ?, reason = ?, tracker_id = NULL, words = NULL
        WHERE manga_id = ? AND (step = ? OR result IN (?, ?))
        """,
        ScanResult.NOT_TRACKED.name,
        NotTracked.NO_MATCH.name,
        mangaId,
        ScanStep.TITLE.ordinal,
        ScanResult.CHECK.name,
        ScanResult.NOT_TRACKED.name,
    )

    /** Whether the last scan left it to the user to have [mangaId] tracked on [trackerId]. */
    suspend fun isLeftToUser(mangaId: Long, trackerId: Long): Boolean = db.queryOne(
        """
        SELECT 1 FROM $SERIES WHERE manga_id = ? AND result IN (?, ?, ?)
        UNION ALL SELECT 1 FROM $TRACKER WHERE manga_id = ? AND tracker_id = ? AND state = ? LIMIT 1
        """,
        mangaId,
        ScanResult.READY.name,
        ScanResult.CHECK.name,
        ScanResult.NOT_TRACKED.name,
        mangaId,
        trackerId,
        OnTracker.READY.name,
    ) { } != null

    /** The user stopped the scan: what is done stays. */
    suspend fun dropOpen() = change("DELETE FROM $SERIES WHERE step IS NOT NULL")

    // With the trackers

    /** How [mangaId], which the scan is at, stands with the trackers it isn't linked to. */
    suspend fun found(mangaId: Long, trackers: Map<Long, OnTracker>, now: Long) = db.transaction {
        if (!isOpen(mangaId)) return@transaction
        db.execute("DELETE FROM $TRACKER WHERE manga_id = ? AND state != ?", mangaId, OnTracker.TRACKED.name)
        trackers.forEach { (tracker, state) ->
            db.execute(
                "INSERT OR IGNORE INTO $TRACKER(manga_id, tracker_id, state, is_new, at) VALUES (?, ?, ?, 0, ?)",
                mangaId,
                tracker,
                state.name,
                now,
            )
        }
        changed()
    }

    /**
     * An entry a series was linked to by itself, as [remoteId] on the tracker. One that wasn't new on the user's list
     * stood there with [oldStatus], in the tracker's numbers. He had read up to [chapter] by that list, or for a new entry
     * here.
     */
    data class Made(
        val trackerId: Long,
        val remoteId: Long,
        val basis: Basis,
        val isNew: Boolean,
        val oldStatus: Long?,
        val chapter: Double,
    )

    suspend fun add(mangaId: Long, made: Made, now: Long) = db.transaction {
        db.execute(
            """
            INSERT INTO $TRACKER(manga_id, tracker_id, state, basis, remote_id, is_new, old_status, chapter, at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(manga_id, tracker_id) DO UPDATE SET state = excluded.state, basis = excluded.basis,
                remote_id = excluded.remote_id, is_new = excluded.is_new, old_status = excluded.old_status,
                chapter = excluded.chapter, at = excluded.at
            """,
            mangaId,
            made.trackerId,
            OnTracker.TRACKED.name,
            made.basis.name,
            made.remoteId,
            made.isNew,
            made.oldStatus,
            made.chapter,
            now,
        )
        db.execute(
            """
            DELETE FROM $TRACKER WHERE state = ? AND (at < ? OR manga_id NOT IN (
                SELECT manga_id FROM $TRACKER WHERE state = ? GROUP BY manga_id ORDER BY MAX(at) DESC LIMIT $MOST_KEPT
            ))
            """,
            OnTracker.TRACKED.name,
            now - KEPT.inWholeMilliseconds,
            OnTracker.TRACKED.name,
        )
        changed()
    }

    /** What [mangaId] was linked to by itself, and can be undone. */
    suspend fun made(mangaId: Long): List<Made> = db.query(
        """
        SELECT tracker_id, remote_id, basis, is_new, old_status, chapter FROM $TRACKER
        WHERE manga_id = ? AND state = ?
        """,
        mangaId,
        OnTracker.TRACKED.name,
    ) {
        Made(
            trackerId = getLong(0)!!,
            remoteId = getLong(1)!!,
            basis = Basis.valueOf(getString(2)!!),
            isNew = getLong(3) == 1L,
            oldStatus = getLong(4),
            chapter = getDouble(5)!!,
        )
    }

    suspend fun isTracked(mangaId: Long, since: Long): Boolean = db.queryOne(
        "SELECT 1 FROM $TRACKER WHERE manga_id = ? AND state = ? AND at >= ? LIMIT 1",
        mangaId,
        OnTracker.TRACKED.name,
        since,
    ) { } != null

    /** The user took back what was tracked of [mangaId]. */
    suspend fun undone(mangaId: Long) = db.transaction {
        db.execute("DELETE FROM $TRACKER WHERE manga_id = ?", mangaId)
        db.execute(
            """
            INSERT INTO $SERIES(manga_id, turn, result, reason) VALUES (?, 0, ?, ?)
            ON CONFLICT(manga_id) DO UPDATE SET step = NULL, result = excluded.result, reason = excluded.reason,
                tracker_id = NULL, words = NULL
            """,
            mangaId,
            ScanResult.NOT_TRACKED.name,
            NotTracked.REMOVED.name,
        )
        changed()
    }

    /**
     * The user keeps [mangaId] off [trackers], which it isn't on, null for all. If that leaves none it is [leftOut] of a
     * scan.
     */
    suspend fun keptOff(mangaId: Long, trackers: Set<Long>?, leftOut: NotTracked?) = db.transaction {
        db.execute(
            "DELETE FROM $TRACKER WHERE manga_id = ? AND state != ? AND (? OR tracker_id IN (SELECT value FROM json_each(?)))",
            mangaId,
            OnTracker.TRACKED.name,
            trackers == null,
            Json.encodeToString(trackers.orEmpty()),
        )
        if (leftOut != null) {
            db.execute(
                "UPDATE $SERIES SET step = NULL, result = ?, reason = ?, tracker_id = NULL, words = NULL WHERE manga_id = ?",
                ScanResult.NOT_TRACKED.name,
                leftOut.name,
                mangaId,
            )
        }
        changed()
    }

    // What the app shows

    /** Emits at once and after each change of what [standing] and [results] give. */
    fun changes(): Flow<Unit> = db.followed(SERIES, TRACKER, NeiroTables.TitleMatch.name, "manga", "manga_track")

    /** A series of the last scan: done with once it has a [result]. [isReady]: for some tracker. */
    class Standing(val mangaId: Long, val result: ScanResult?, val isReady: Boolean)

    /**
     * All but those the user left out. One that isn't in the library any more, or he tracked himself, came to nothing, and
     * so did one to check that has another title by now, and under that not one match.
     */
    suspend fun standing(): List<Standing> = db.query(
        """
        SELECT s.manga_id, s.result, m.user_favorite_at, $LINKED,
            EXISTS (SELECT 1 FROM $TRACKER r WHERE r.manga_id = s.manga_id AND r.state = ? AND $NOT_LINKED),
            json_array_length(x.matches)
        FROM $SERIES s JOIN manga m ON m.id = s.manga_id $MATCHES WHERE $NOT_LEFT_OUT
        """,
        OnTracker.READY.name,
    ) {
        val result = getString(1)?.let(ScanResult::valueOf)
        val isInLibrary = getLong(2) != null
        val holds = isInLibrary && (result != ScanResult.CHECK || (linked(3).isEmpty() && getLong(5) == 1L))
        Standing(
            mangaId = getLong(0)!!,
            result = result?.let { if (holds) it else ScanResult.NOTHING },
            isReady = isInLibrary && getLong(4) == 1L,
        )
    }

    /** The cover of the series tracked last [since] then. */
    suspend fun lastTracked(since: Long, without: Set<Long>): MangaCover? = db.queryOne(
        """
        SELECT $SHOWN FROM $TRACKER t JOIN manga m ON m.id = t.manga_id
        WHERE t.state = ? AND t.at >= ? AND m.id NOT IN (SELECT value FROM json_each(?)) ORDER BY t.at DESC LIMIT 1
        """,
        OnTracker.TRACKED.name,
        since,
        Json.encodeToString(without),
    ) { series().cover }

    suspend fun series(mangaId: Long): ScannedSeries? =
        titled(db.query("SELECT $SHOWN FROM manga m WHERE m.id = ?", mangaId) { series() }, { it }) { _, one -> one }
            .singleOrNull()

    /** [rows] with the titles the user gave their [series]. */
    private suspend fun <T> titled(
        rows: List<T>,
        series: (T) -> ScannedSeries,
        with: (T, ScannedSeries) -> T,
    ): List<T> = edits.titled(rows, { series(it).id }) { row, title -> with(row, series(row).copy(title = title)) }

    /** All there is to show [now], of series in the library. */
    suspend fun results(now: Long): ScanResults {
        val linked = db.query(
            """
            SELECT $SHOWN, r.tracker_id, r.state, r.at FROM $TRACKER r JOIN manga m ON m.id = r.manga_id
            WHERE m.user_favorite_at IS NOT NULL AND r.at >= ? AND CASE r.state
                WHEN 'TRACKED' THEN EXISTS (SELECT 1 FROM manga_track t
                    WHERE t.manga_id = m.id AND t.tracker_id = r.tracker_id AND t.remote_id = r.remote_id)
                ELSE $NOT_LINKED END
            """,
            now - KEPT.inWholeMilliseconds,
        ) {
            Triple(
                series(),
                getLong(SHOWN_COUNT)!! to OnTracker.valueOf(getString(SHOWN_COUNT + 1)!!),
                getLong(SHOWN_COUNT + 2)!!,
            )
        }
        val trackers = titled(linked, { it.first }) { row, series -> row.copy(first = series) }.groupBy { it.first }
        val seen = db.query(
            """
            SELECT $SHOWN, s.result, s.reason, s.tracker_id, s.words, $LINKED, x.matches
            FROM $SERIES s JOIN manga m ON m.id = s.manga_id $MATCHES
            WHERE m.user_favorite_at IS NOT NULL AND s.result IN ('CHECK', 'NOT_TRACKED') ORDER BY s.turn
            """,
        ) {
            val trackerId = getLong(SHOWN_COUNT + 2)
            val linked = linked(SHOWN_COUNT + 4)
            val isSettled = if (trackerId == null) linked.isNotEmpty() else trackerId in linked
            val matches = getString(SHOWN_COUNT + 5)?.let { Json.decodeFromString<List<Match>>(it) }
            val reason = getString(SHOWN_COUNT + 1)?.let(NotTracked::valueOf)
            when {
                // Meanwhile he tracked it himself
                isSettled -> null

                reason != null -> ScanResults.Missed(series(), reason, trackerId, getString(SHOWN_COUNT + 3))

                matches == null -> null

                matches.isEmpty() -> ScanResults.Missed(series(), NotTracked.NO_MATCH)

                else -> matches.singleOrNull()?.let { ScanResults.ToCheck(series(), it) }
                    ?: ScanResults.Missed(series(), NotTracked.SEVERAL_MATCHES)
            }
        }
        return ScanResults(
            tracked = trackers.filterValues { rows -> rows.any { it.second.second == OnTracker.TRACKED } }
                .map { (series, rows) ->
                    val states = rows.map { it.second }.filter { it.second != OnTracker.READY }
                    ScanResults.Tracked(
                        series = series,
                        trackers = states.toMap(),
                        at = Instant.fromEpochMilliseconds(rows.maxOf { it.third }),
                    )
                }.sortedByDescending { it.at },
            ready = trackers.mapNotNull { (series, rows) ->
                val ids = rows.map { it.second }.filter { it.second == OnTracker.READY }.map { it.first }
                if (ids.isEmpty()) null else ScanResults.Ready(series, ids)
            },
            toCheck = titled(seen.filterIsInstance<ScanResults.ToCheck>(), { it.series }) { row, series ->
                row.copy(series = series)
            },
            notTracked = titled(seen.filterIsInstance<ScanResults.Missed>(), { it.series }) { row, series ->
                row.copy(series = series)
            },
        )
    }

    private fun SqlCursor.series(): ScannedSeries {
        val id = getLong(0)!!
        val cover = MangaCover(
            mangaId = id,
            sourceId = getLong(2)!!,
            isMangaFavorite = getLong(5) != null,
            url = getString(3),
            lastModified = getLong(4)?.let(Instant::fromEpochMilliseconds),
        )
        return ScannedSeries(id, getString(1)!!, cover)
    }

    /** Those that link by themselves say nothing of the others. */
    private fun SqlCursor.linked(at: Int): Set<Long> = getString(at)?.split(',').orEmpty()
        .mapTo(HashSet()) { it.toLong() }.apply { removeAll { TrackFinder.trackerOf(it) == null } }

    private suspend fun change(sql: String, vararg args: Any?) {
        if (db.execute(sql, *args) > 0) changed()
    }

    private fun changed() = db.changed(NeiroTables.ScanSeries, NeiroTables.ScanTracker)

    private companion object {
        val SERIES = NeiroTables.ScanSeries.name
        val TRACKER = NeiroTables.ScanTracker.name
        val KEPT = 30.days
        const val MOST_KEPT = 500

        /** What `series()` reads. */
        const val SHOWN =
            "m.id, m.remote_title, m.source_id, m.remote_cover, m.state_cover_last_modified, m.user_favorite_at"
        const val SHOWN_COUNT = 6
        const val LINKED = "(SELECT group_concat(t.tracker_id) FROM manga_track t WHERE t.manga_id = s.manga_id)"

        /** What MangaBaka has now under the title of one to check. */
        const val MATCHES = "LEFT JOIN neiro_title_match x ON x.manga_id = s.manga_id AND s.result = 'CHECK'"
        const val NOT_LEFT_OUT = "(reason IS NULL OR reason NOT IN ('REMOVED', 'SKIPPED'))"
        const val NOT_LINKED = "NOT EXISTS (SELECT 1 FROM manga_track t " +
            "WHERE t.manga_id = r.manga_id AND t.tracker_id = r.tracker_id)"
    }
}
