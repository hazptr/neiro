package neiro.readinglog

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import logcat.LogPriority
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import tachiyomi.core.common.util.system.logcat
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** One stretch of reading a chapter: when and where ([utcOffset], in minutes), for how long, and what was seen. */
data class Sitting(
    val startedAt: Instant,
    val utcOffset: Int,
    val duration: Duration,
    /** How many different pages were shown. */
    val pages: Int,
    /** Whether the last page was reached. */
    val finished: Boolean,
)

/** What was read of a series on a local day: the day its sittings started on. */
data class ReadDay(
    val source: Long,
    val url: String,
    val title: String,
    val day: LocalDate,
    val duration: Duration,
    /** Different chapters finished that day; one read again on another day counts there too. */
    val chapters: Int,
    val pages: Int,
)

/**
 * Every sitting with a chapter, in [NeiroTables.ReadSitting] and [NeiroTables.ReadSeries]: what Mihon's history, one row
 * per chapter, doesn't keep. It names series by source and url and outlives their rows; only the user's deletes from
 * History, and a Clear database that takes read entries, delete from it.
 *
 * Series of locked and hidden library views are in it. Whoever shows any of it has to leave them out, by
 * `HiddenSeries.awaitListed` with the source and url (`HiddenSeries.locked` for anything that outlives the session).
 *
 * Writes don't throw, but for [merge] and [restore]: a failure is logged, and Mihon's history and the delete or move it
 * came with go on.
 */
@Inject
@SingleIn(AppScope::class)
class ReadingLog(private val db: NeiroDb) {

    /**
     * Writes [sitting] with the chapter [chapterId]. One already there with that start and chapter grows to it, so a
     * sitting that goes on is written again whole.
     */
    suspend fun record(chapterId: Long, sitting: Sitting) = logged("record a sitting") {
        db.transaction {
            val mangaId = db.queryOne("SELECT manga_id FROM chapter WHERE id = ?", chapterId) { getLong(0)!! }
                ?: return@transaction
            db.execute(
                """
                INSERT INTO $SITTING(started_at, series_id, chapter_url, number, language, scanlators,
                    utc_offset, duration, pages, finished)
                SELECT ?, ?, remote_url, remote_number, remote_language, nullif(remote_scanlators, '[]'), ?, ?, ?, ?
                FROM chapter WHERE id = ?
                $GROW
                """.trimIndent(),
                sitting.startedAt.toEpochMilliseconds(),
                series(mangaId),
                sitting.utcOffset,
                sitting.duration.inWholeMilliseconds,
                sitting.pages,
                sitting.finished,
                chapterId,
            )
        }
    }

    /** Deletes the sittings with the chapter of Mihon's history row [historyId]; call it before that row goes. */
    suspend fun removeChapter(historyId: Long) = remove(
        """
        chapter_url = (SELECT c.remote_url FROM history h JOIN chapter c ON c.id = h.chapter_id WHERE h.id = ?1)
        AND series_id = (
            SELECT s.id FROM history h JOIN manga m ON m.id = h.manga_id
            JOIN $SERIES s ON s.source_id = m.source_id AND s.url = m.remote_url WHERE h.id = ?1
        )
        """,
        historyId,
    )

    /** Deletes the series [mangaId]'s sittings. */
    suspend fun removeSeries(mangaId: Long) = remove("series_id = ($HELD)", mangaId)

    /** Deletes everything. */
    suspend fun removeAll() = remove("1")

    /** Deletes the sittings with series of [sources] that aren't in the library, in the database or not. */
    suspend fun removeOutsideLibrary(sources: List<Long>) = remove(
        """
        series_id IN (
            SELECT id FROM $SERIES s WHERE source_id IN (${sources.joinToString()}) AND NOT EXISTS (
                SELECT 1 FROM manga m
                WHERE m.source_id = s.source_id AND m.remote_url = s.url AND m.user_favorite_at IS NOT NULL
            )
        )
        """,
    )

    private suspend fun remove(where: String, vararg args: Any?) = logged("delete sittings") {
        db.transaction {
            db.execute("DELETE FROM $SITTING WHERE $where", *args)
            dropEmptySeries()
        }
    }

    private suspend fun dropEmptySeries() =
        db.execute("DELETE FROM $SERIES WHERE id NOT IN (SELECT series_id FROM $SITTING)")

    /**
     * Makes the sittings of the series [from] those of [to], next to the ones it has: they were migrated to it. Throws on
     * failure, as it is part of a transaction that would otherwise be half done ([NeiroDb.transaction]).
     */
    suspend fun merge(from: Collection<Long>, to: Long) = settle(held(from).associateWith { to })

    /** Runs [move], which gives the series [mangaIds] other sources or urls, and has their sittings follow. */
    suspend fun moving(mangaIds: Collection<Long>, move: suspend () -> Unit) {
        val held = logged("find a moving series") {
            mangaIds.flatMap { id -> held(listOf(id)).map { it to id } }.toMap()
        }
        move()
        val _ = held?.let { logged("move sittings") { settle(it) } }
    }

    /** The rows of [SERIES] for [mangaIds], without those never read. */
    private suspend fun held(mangaIds: Collection<Long>): List<Long> =
        mangaIds.mapNotNull { db.queryOne(HELD, it) { getLong(0)!! } }

    /** Gives the sittings of each row of [SERIES] in [moves] to its `manga` row's series as it is now. */
    private suspend fun settle(moves: Map<Long, Long>) {
        if (moves.isEmpty()) return
        db.transaction {
            // Out of the way first: two series may swap urls
            moves.keys.forEach { db.execute("UPDATE $SERIES SET url = 'neiro-moving:' || id WHERE id = ?", it) }
            moves.forEach { (from, mangaId) ->
                db.execute("UPDATE $SITTING SET series_id = ? WHERE series_id = ?", series(mangaId), from)
                db.execute("DELETE FROM $SERIES WHERE id = ?", from)
            }
        }
    }

    /** The row of [SERIES] for the series [mangaId], made or brought up to its details now. */
    private suspend fun series(mangaId: Long): Long {
        db.execute(
            """
            INSERT INTO $SERIES(source_id, url, title, author, artist, genres, cover)
            SELECT source_id, remote_url, remote_title, remote_author, remote_artist, remote_genre, remote_cover
            FROM manga WHERE id = ?
            ON CONFLICT(source_id, url) DO UPDATE SET title = excluded.title, author = excluded.author,
                artist = excluded.artist, genres = excluded.genres, cover = excluded.cover
            """.trimIndent(),
            mangaId,
        )
        return checkNotNull(db.queryOne(HELD, mangaId) { getLong(0)!! }) { "No series $mangaId" }
    }

    /**
     * What was read from [from] to [to], both included, by local day and series. Has the series of locked views too:
     * see [ReadingLog].
     */
    suspend fun read(from: LocalDate, to: LocalDate): List<ReadDay> = db.query(
        """
        SELECT s.source_id, s.url, s.title, (r.started_at + r.utc_offset * 60000) / $DAY AS day,
            sum(r.duration), count(DISTINCT CASE WHEN r.finished THEN r.chapter_url END), sum(r.pages)
        FROM $SITTING r JOIN $SERIES s ON s.id = r.series_id
        WHERE r.started_at BETWEEN (?1 - 1) * $DAY AND (?2 + 2) * $DAY AND day BETWEEN ?1 AND ?2
        GROUP BY day, s.id ORDER BY day, s.id
        """.trimIndent(),
        from.toEpochDays(),
        to.toEpochDays(),
    ) {
        ReadDay(
            source = getLong(0)!!,
            url = getString(1)!!,
            title = getString(2)!!,
            day = LocalDate.fromEpochDays(getLong(3)!!),
            duration = getLong(4)!!.milliseconds,
            chapters = getLong(5)!!.toInt(),
            pages = getLong(6)!!.toInt(),
        )
    }

    /** Everything, for a backup; none, logged, when it can't be read. */
    suspend fun backup(): List<BackupReadSeries> = logged("back up") {
        db.transaction {
            val sittings = db.query(
                "SELECT series_id, started_at, utc_offset, duration, pages, finished, chapter_url, number, language, " +
                    "scanlators FROM $SITTING ORDER BY started_at",
            ) {
                getLong(0)!! to BackupSitting(
                    startedAt = getLong(1)!!,
                    utcOffset = getLong(2)!!.toInt(),
                    duration = getLong(3)!!,
                    pages = getLong(4)!!.toInt(),
                    finished = getLong(5) == 1L,
                    chapterUrl = getString(6)!!,
                    number = getString(7),
                    language = getString(8),
                    scanlators = getString(9),
                )
            }.groupBy({ it.first }, { it.second })
            db.query("SELECT id, source_id, url, title, author, artist, genres, cover FROM $SERIES ORDER BY id") {
                BackupReadSeries(
                    source = getLong(1)!!,
                    url = getString(2)!!,
                    title = getString(3)!!,
                    author = getString(4),
                    artist = getString(5),
                    genres = getString(6),
                    cover = getString(7),
                    sittings = sittings[getLong(0)!!].orEmpty(),
                )
            }
        }
    }.orEmpty()

    /**
     * Adds what [backups] has and this device doesn't. A sitting is known by its start and chapter, so one already here
     * stays with the series it has here, also after a migration, and a series' details here win. Throws on failure.
     */
    suspend fun restore(backups: List<BackupReadSeries>) = backups.forEach { series ->
        db.transaction {
            db.execute(
                "INSERT INTO $SERIES(source_id, url, title, author, artist, genres, cover) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT(source_id, url) DO NOTHING",
                series.source,
                series.url,
                series.title,
                series.author,
                series.artist,
                series.genres,
                series.cover,
            )
            val id = db.queryOne(
                "SELECT id FROM $SERIES WHERE source_id = ? AND url = ?",
                series.source,
                series.url,
            ) { getLong(0)!! }
            series.sittings.forEach {
                db.execute(
                    "INSERT INTO $SITTING(started_at, series_id, chapter_url, number, language, scanlators, " +
                        "utc_offset, duration, pages, finished) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) $GROW",
                    it.startedAt,
                    id,
                    it.chapterUrl,
                    it.number,
                    it.language,
                    it.scanlators,
                    it.utcOffset,
                    it.duration,
                    it.pages,
                    it.finished,
                )
            }
            dropEmptySeries()
        }
    }

    private suspend fun <T> logged(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Reading log: couldn't $what" }
        null
    }

    private companion object {
        const val SERIES = "neiro_read_series"
        const val SITTING = "neiro_read_sitting"
        const val DAY = 86_400_000L

        /** The row of [SERIES] for a `manga.id`. */
        const val HELD = "SELECT s.id FROM $SERIES s JOIN manga m ON m.source_id = s.source_id AND " +
            "m.remote_url = s.url WHERE m.id = ?1"

        const val GROW = "ON CONFLICT(started_at) DO UPDATE SET duration = max(duration, excluded.duration), " +
            "pages = max(pages, excluded.pages), finished = max(finished, excluded.finished) " +
            "WHERE chapter_url = excluded.chapter_url"
    }
}
