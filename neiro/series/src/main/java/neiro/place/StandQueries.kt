package neiro.place

import kotlinx.serialization.json.Json
import neiro.chapters.toChapterNumber
import neiro.data.db.NeiroDb

/**
 * Which series may have something to read, by one query each over the whole library, so that only those are asked where
 * the user is in them ([SeriesStand]). They name one too many rather than one too few: groups, languages and uploads
 * don't count here. Times are in epoch milliseconds.
 */
class StandQueries(private val db: NeiroDb) {

    /**
     * Of a series read lately: when an unread chapter of it came [last], and when a locked one [opens] next. Never earlier
     * than [SeriesStand.newSince] says.
     */
    data class Arrivals(val last: Long?, val opens: Long?)

    /** The arrivals after [since] in the series read after [readSince], by id. Only the library's have a last one. */
    suspend fun arrivals(readSince: Long, since: Long, now: Long): Map<Long, Arrivals> = db.query(
        """
        SELECT manga_id, MAX(CASE WHEN at > ?2 AND at > added THEN at END), MIN(CASE WHEN opens > ?3 THEN opens END)
        FROM (
            SELECT c.manga_id, m.user_favorite_at AS added,
                CASE WHEN c.remote_content_access = $SCHEDULED THEN c.remote_unlock_at END AS opens,
                MAX(
                    c.state_date_fetch,
                    CASE WHEN c.remote_content_access = $SCHEDULED AND c.remote_unlock_at <= ?3
                        THEN c.remote_unlock_at ELSE 0 END
                ) AS at
            FROM chapter c JOIN manga m ON m.id = c.manga_id
            WHERE c.manga_id IN (SELECT manga_id FROM history WHERE read_at > ?1) AND c.user_read = 0
                AND (c.state_date_fetch > ?2 OR c.remote_content_access = $SCHEDULED)
        )
        GROUP BY manga_id
        """,
        readSince,
        since,
        now,
    ) { getLong(0)!! to Arrivals(getLong(1), getLong(2)) }.toMap()

    /** Up to [most] library series read before they came here: migrated, or tracked in another app. */
    suspend fun readElsewhere(most: Int): List<Long> = db.query(
        """
        SELECT id FROM manga WHERE user_favorite_at IS NOT NULL
        AND NOT EXISTS (SELECT 1 FROM history WHERE history.manga_id = manga.id)
        AND EXISTS (SELECT 1 FROM chapter WHERE chapter.manga_id = manga.id AND chapter.user_read = 1)
        LIMIT ?
        """,
        most,
    ) { getLong(0)!! }

    /** How many chapters those of the series [ids] have in which none is read; one without chapters isn't there. */
    suspend fun unread(ids: List<Long>): Map<Long, Int> = db.query(
        """
        SELECT c.manga_id, COUNT(DISTINCT $NUMBER_OR_ID) FROM chapter c
        WHERE c.manga_id IN (SELECT value FROM json_each(?)) GROUP BY c.manga_id HAVING MAX(c.user_read) = 0
        """,
        Json.encodeToString(ids),
    ) { getLong(0)!! to getLong(1)!!.toInt() }.toMap()

    /** The numbers of the chapters [ids], -1 for one without. */
    suspend fun numbers(ids: List<Long>): Map<Long, Double> = db.query(
        "SELECT id, remote_number FROM chapter WHERE id IN (SELECT value FROM json_each(?))",
        Json.encodeToString(ids),
    ) { getLong(0)!! to getString(1).toChapterNumber() }.toMap()

    companion object {
        /** `ContentAccess.Scheduled`. */
        private const val SCHEDULED = 3

        /** [numberOrId] of the chapter `c`: 5.0 is 5, 19a is 19.1, and one without a number is its own. */
        private const val NUMBER_OR_ID = """
            CASE
                WHEN c.remote_number GLOB '[0-9]*[a-i]' AND c.remote_number NOT GLOB '*.*' THEN CAST(
                    substr(c.remote_number, 1, length(c.remote_number) - 1) || '.' ||
                    (unicode(substr(c.remote_number, -1)) - 96) AS REAL
                )
                WHEN c.remote_number GLOB '[0-9]*' THEN CAST(c.remote_number AS REAL)
                ELSE 'id ' || c.id
            END
        """

        /** SQL for how many chapters of the series [id], a column, are read. */
        fun readChapters(id: String): String =
            "(SELECT COUNT(DISTINCT $NUMBER_OR_ID) FROM chapter c WHERE c.manga_id = $id AND c.user_read = 1)"
    }
}
