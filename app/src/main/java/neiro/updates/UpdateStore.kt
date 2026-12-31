package neiro.updates

import app.cash.sqldelight.db.SqlCursor
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transform
import kotlinx.serialization.json.Json
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.details.SeriesEditStore
import tachiyomi.domain.manga.model.MangaCover
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * The library updates and what they did with each series, in [NeiroTables.UpdateRun], [NeiroTables.UpdateResult] and
 * [NeiroTables.UpdateLast]. Every time is in epoch milliseconds.
 */
@Inject
@SingleIn(AppScope::class)
class UpdateStore(private val db: NeiroDb, private val edits: SeriesEditStore) {

    /**
     * Records a new update with [queue] still to check and [skipped] (series to stored reason), and returns its id.
     * Any update but a [RunCause.Retry] ends the unfinished ones before it and drops the oldest over [KEPT_RUNS]. Ids
     * go up with the time and are never used again: a waiting job can still hold a dropped update's.
     */
    suspend fun start(
        cause: RunCause,
        work: String,
        queue: List<Long>,
        skipped: List<Pair<Long, String?>>,
        now: Long,
    ): Long = db.transaction {
        db.execute("DELETE FROM $RUN WHERE cause = ?", RETRY)
        if (cause != RunCause.Retry) {
            db.execute(
                "UPDATE $RUN SET state = ? WHERE state IN (?, ?)",
                RunState.Cancelled.code,
                RunState.Running.code,
                RunState.Paused.code,
            )
        }
        val run = db.queryOne("SELECT MAX(COALESCE(MAX(run_id), 0) + 1, ?) FROM $RUN", now) { getLong(0)!! }!!
        db.execute(
            "INSERT INTO $RUN(run_id, cause, work, state, started_at, resumed_at, active_ms) VALUES (?, ?, ?, ?, ?, ?, 0)",
            run,
            cause.code,
            work,
            RunState.Running.code,
            now,
            now,
        )
        db.execute(
            "INSERT OR IGNORE INTO $RESULT(run_id, manga_id, status, new_chapters) " +
                "SELECT ?, value, ?, 0 FROM json_each(?)",
            run,
            SeriesStatus.Pending.code,
            Json.encodeToString(queue),
        )
        skipped.groupBy({ it.second }, { it.first }).forEach { (reason, ids) ->
            val list = Json.encodeToString(ids)
            db.execute(
                "INSERT OR IGNORE INTO $RESULT(run_id, manga_id, status, detail, new_chapters) " +
                    "SELECT ?, value, ?, ?, 0 FROM json_each(?)",
                run,
                SeriesStatus.Skipped.code,
                reason,
                list,
            )
            // WHERE true: without it SQLite reads ON as the join's
            db.execute(
                "INSERT INTO $LAST(manga_id, status, detail, failures, at) " +
                    "SELECT value, ?, ?, 0, ? FROM json_each(?) WHERE true " +
                    "ON CONFLICT(manga_id) DO UPDATE SET status = excluded.status, detail = excluded.detail, " +
                    "at = excluded.at",
                SeriesStatus.Skipped.code,
                reason,
                now,
                list,
            )
        }
        db.execute(
            "DELETE FROM $RUN WHERE cause != ? AND run_id NOT IN " +
                "(SELECT run_id FROM $RUN WHERE cause != ? ORDER BY run_id DESC LIMIT $KEPT_RUNS)",
            RETRY,
            RETRY,
        )
        changed()
        run
    }

    /** The update of the WorkManager job [work] that didn't end, started after [since]; null when there is none. */
    suspend fun open(work: String, since: Long): Long? = db.queryOne(
        "SELECT run_id FROM $RUN WHERE work = ? AND state IN (?, ?) AND started_at > ? ORDER BY run_id DESC LIMIT 1",
        work,
        RunState.Running.code,
        RunState.Paused.code,
        since,
    ) { getLong(0)!! }

    /** Goes on with the update [run]; returns the series it still has to check, none when the update is gone. */
    suspend fun resume(run: Long, now: Long): Set<Long> = db.transaction {
        db.execute(
            "UPDATE $RUN SET state = ?, reason = NULL, resumed_at = ? WHERE run_id = ?",
            RunState.Running.code,
            now,
            run,
        )
        changed()
        db.query(
            "SELECT manga_id FROM $RESULT WHERE run_id = ? AND status = ?",
            run,
            SeriesStatus.Pending.code,
        ) { getLong(0)!! }.toSet()
    }

    /** The update [run] checked [mangaId] and found [newChapters]. */
    suspend fun checked(run: Long, mangaId: Long, newChapters: Int, now: Long) =
        result(run, mangaId, SeriesStatus.Updated, null, newChapters, 0, now)

    /** The update [run] couldn't check [mangaId]. Unless it [counts], the series' failures in a row stay as they are. */
    suspend fun failed(run: Long, mangaId: Long, error: String?, now: Long, counts: Boolean = true) =
        result(run, mangaId, SeriesStatus.Failed, error?.take(MAX_ERROR), 0, if (counts) 1 else 0, now)

    /** The update [run] checks the failed series [ids] again after all; the failures of those in [counted] didn't count. */
    suspend fun requeue(run: Long, ids: Collection<Long>, counted: Collection<Long>) {
        if (ids.isEmpty()) return
        db.transaction {
            db.execute(
                "UPDATE $RESULT SET status = ?, detail = NULL " +
                    "WHERE run_id = ? AND manga_id IN (SELECT value FROM json_each(?))",
                SeriesStatus.Pending.code,
                run,
                Json.encodeToString(ids.toList()),
            )
            db.execute(
                "UPDATE $LAST SET failures = MAX(0, failures - 1) WHERE manga_id IN (SELECT value FROM json_each(?))",
                Json.encodeToString(counted.toList()),
            )
            changed()
        }
    }

    private suspend fun result(
        run: Long,
        mangaId: Long,
        status: SeriesStatus,
        detail: String?,
        newChapters: Int,
        failures: Int,
        now: Long,
    ) = db.transaction {
        db.execute(
            "UPDATE $RESULT SET status = ?, detail = ?, new_chapters = ? WHERE run_id = ? AND manga_id = ?",
            status.code,
            detail,
            newChapters.toLong(),
            run,
            mangaId,
        )
        db.execute(
            "INSERT INTO $LAST(manga_id, status, detail, failures, at) VALUES (?, ?, ?, ?, ?) " +
                "ON CONFLICT(manga_id) DO UPDATE SET status = excluded.status, detail = excluded.detail, " +
                "failures = CASE excluded.status WHEN ? THEN failures + excluded.failures ELSE 0 END, at = excluded.at",
            mangaId,
            status.code,
            detail,
            failures.toLong(),
            now,
            SeriesStatus.Failed.code,
        )
        changed()
    }

    /** [mangaId] updated outside a library update: its failure or skip is over. */
    suspend fun succeeded(mangaId: Long, now: Long) {
        val rows = db.execute(
            "UPDATE $LAST SET status = ?, detail = NULL, failures = 0, at = ? WHERE manga_id = ? AND status != ?",
            SeriesStatus.Updated.code,
            now,
            mangaId,
            SeriesStatus.Updated.code,
        )
        if (rows > 0) changed()
    }

    /**
     * The update [run] ended as [state], stopped by WorkManager for [reason]. A finished update has nothing left to
     * check: what is still pending left the library meanwhile. A [RunCause.Retry] is forgotten, unless Android stopped
     * it and will start it again.
     */
    suspend fun finish(run: Long, state: RunState, reason: Int?, now: Long) = db.transaction {
        if (state != RunState.Paused) db.execute("DELETE FROM $RUN WHERE run_id = ? AND cause = ?", run, RETRY)
        db.execute(
            "UPDATE $RUN SET state = ?, reason = ?, active_ms = active_ms + MAX(0, ? - resumed_at) WHERE run_id = ?",
            state.code,
            reason?.toLong(),
            now,
            run,
        )
        if (state == RunState.Done) {
            db.execute("DELETE FROM $RESULT WHERE run_id = ? AND status = ?", run, SeriesStatus.Pending.code)
        }
        changed()
    }

    /** Forgets the update [run] and its results; the series' latest results stay. */
    suspend fun delete(run: Long) = db.transaction {
        db.execute("DELETE FROM $RUN WHERE run_id = ?", run)
        changed()
    }

    /** The updates kept, the newest first, their counts without the series in [hidden]. */
    suspend fun runs(hidden: Set<Long>): List<RunSummary> {
        val counts = db.query(
            "SELECT run_id, status, COUNT(*), SUM(new_chapters) FROM $RESULT " +
                "WHERE manga_id NOT IN (SELECT value FROM json_each(?)) GROUP BY run_id, status",
            Json.encodeToString(hidden.toList()),
        ) { Count(getLong(0)!!, SeriesStatus.of(getLong(1)!!), getLong(2)!!.toInt(), getLong(3)!!.toInt()) }
            .groupBy { it.run }
        return db.query(
            "SELECT run_id, cause, state, reason, started_at, active_ms FROM $RUN WHERE cause != ? ORDER BY run_id DESC",
            RETRY,
        ) {
            val run = getLong(0)!!
            val own = counts[run].orEmpty().associateBy { it.status }
            RunSummary(
                id = run,
                cause = RunCause.of(getLong(1)!!),
                state = RunState.of(getLong(2)!!),
                reason = getLong(3)?.toInt(),
                startedAt = getLong(4)!!,
                activeMillis = getLong(5)!!,
                pending = own[SeriesStatus.Pending]?.series ?: 0,
                updated = own[SeriesStatus.Updated]?.series ?: 0,
                failed = own[SeriesStatus.Failed]?.series ?: 0,
                skipped = own[SeriesStatus.Skipped]?.series ?: 0,
                newChapters = own[SeriesStatus.Updated]?.newChapters ?: 0,
            )
        }
    }

    private class Count(val run: Long, val status: SeriesStatus, val series: Int, val newChapters: Int)

    /** What the update [run] did with each series still known, by title. */
    suspend fun results(run: Long): List<SeriesResult> = db.query(
        "SELECT $SERIES, r.status, r.detail, r.new_chapters, 0 FROM $RESULT r JOIN manga m ON m.id = r.manga_id " +
            "WHERE r.run_id = ?",
        run,
    ) { series() }.titled().sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })

    /** The library series whose latest update failed or skipped them. */
    suspend fun problems(): List<SeriesResult> = db.query(
        "SELECT $SERIES, l.status, l.detail, 0, l.failures FROM $LAST l JOIN manga m ON m.id = l.manga_id " +
            "WHERE l.status IN (?, ?) AND m.user_favorite_at IS NOT NULL",
        SeriesStatus.Failed.code,
        SeriesStatus.Skipped.code,
    ) { series() }.titled()

    /** The series whose latest update failed or skipped them, by [SeriesStatus]. */
    suspend fun problemIds(): Map<SeriesStatus, Set<Long>> = db.query(
        "SELECT manga_id, status FROM $LAST WHERE status IN (?, ?)",
        SeriesStatus.Failed.code,
        SeriesStatus.Skipped.code,
    ) { SeriesStatus.of(getLong(1)!!) to getLong(0)!! }
        .groupBy({ it.first }, { it.second })
        .mapValues { it.value.toSet() }

    /** The latest result of [mangaId]; null before its first library update. */
    suspend fun last(mangaId: Long): SeriesResult? = db.queryOne(
        "SELECT $SERIES, l.status, l.detail, 0, l.failures FROM $LAST l JOIN manga m ON m.id = l.manga_id " +
            "WHERE l.manga_id = ?",
        mangaId,
    ) { series() }?.let { listOf(it).titled().single() }

    /** What [read] returns: now, then after each change of the updates or, with [library], of the series. */
    fun <T> observe(library: Boolean = false, read: suspend () -> T): Flow<T> {
        val names = listOf(RUN, RESULT, LAST) + if (library) listOf("manga") else emptyList()
        return db.followed(*names.toTypedArray())
            .transform {
                emit(read())
                // A running update writes for every series
                delay(READ_EVERY)
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)
    }

    private fun changed() = db.changed(NeiroTables.UpdateRun, NeiroTables.UpdateResult, NeiroTables.UpdateLast)

    /** With the titles the user gave them. */
    private suspend fun List<SeriesResult>.titled() =
        edits.titled(this, { it.mangaId }) { series, title -> series.copy(title = title) }

    private fun SqlCursor.series(): SeriesResult {
        val id = getLong(0)!!
        return SeriesResult(
            mangaId = id,
            title = getString(1)!!,
            cover = MangaCover(
                mangaId = id,
                sourceId = getLong(2)!!,
                isMangaFavorite = getLong(5) != null,
                url = getString(3),
                lastModified = getLong(4)?.let(Instant::fromEpochMilliseconds),
            ),
            status = SeriesStatus.of(getLong(6)!!),
            detail = getString(7),
            newChapters = getLong(8)!!.toInt(),
            failures = getLong(9)!!.toInt(),
        )
    }

    private companion object {
        val RUN = NeiroTables.UpdateRun.name
        val RESULT = NeiroTables.UpdateResult.name
        val LAST = NeiroTables.UpdateLast.name
        val RETRY = RunCause.Retry.code

        const val SERIES =
            "m.id, m.remote_title, m.source_id, m.remote_cover, m.state_cover_last_modified, m.user_favorite_at"

        const val KEPT_RUNS = 10

        /** Some errors carry a whole page. */
        const val MAX_ERROR = 500

        val READ_EVERY = 300.milliseconds
    }
}
