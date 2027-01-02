package neiro.preview

import app.cash.sqldelight.db.SqlCursor
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import mihon.core.common.MangaOrdinal
import neiro.data.db.NeiroDb
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.ChapterStatsColumnAdapter
import tachiyomi.data.ChapterThumbnailColumnAdapter
import tachiyomi.data.ContentRatingColumnAdapter
import tachiyomi.data.ExternalLinksColumnAdapter
import tachiyomi.data.ExtraInfoColumnAdapter
import tachiyomi.data.MangaRatingColumnAdapter
import tachiyomi.data.MangaStatsColumnAdapter
import tachiyomi.data.MangaTrackersColumnAdapter
import tachiyomi.data.StringListColumnAdapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.PreferredReadingMode
import kotlin.time.Instant

/**
 * Moves what Neiro kept in its own tables (`neiro_manga_meta`, `neiro_chapter_meta`) into Mihon's columns where those
 * are still empty, one series at a time, then drops the tables. Each series is read, written and removed from the
 * tables in one transaction, and only the columns the move fills are written, so a restart resumes where it stopped
 * and a library update is never undone.
 *
 * A series that fails keeps its rows for the next start. Its tries are counted, and it is given up after [MAX_TRIES];
 * [MAX_FAILURES_IN_ROW] failures in a row (a full disk, a locked database) end the run until the next start.
 *
 * The tables are deliberately not in `NeiroTables`: the helper must neither create them on new installs nor drop them
 * while rows are left to move. The move drops them itself once empty.
 */
@Inject
class PreviewStoreMove(private val db: NeiroDb) {

    suspend fun run() {
        try {
            moveAll()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e) { "Couldn't move the stored details, trying again at the next start" }
        }
    }

    private suspend fun moveAll() {
        val tables = LEGACY_TABLES.filter { hasTable(it) }
        if (tables.isEmpty()) return
        execute(
            "CREATE TABLE IF NOT EXISTS $TRIES_TABLE(manga_id INTEGER NOT NULL PRIMARY KEY, tries INTEGER NOT NULL)",
        )
        var wroteAny = false
        try {
            moveSeries(tables) { wroteAny = true }
        } finally {
            // Once for the whole run, outside any transaction: thousands of series may move at one start
            if (wroteAny) db.mihonChanged("manga", "chapter")
        }
    }

    /** Moves each pending series, calling [wrote] for each that filled a column, then drops the tables once empty. */
    private suspend fun moveSeries(tables: List<String>, wrote: () -> Unit) {
        var moved = 0
        var failuresInRow = 0
        for ((mangaId, tries) in pendingSeries(tables)) {
            if (tries >= MAX_TRIES) {
                logcat(LogPriority.ERROR) { "Gave up moving the stored details of series $mangaId" }
                forget(tables, mangaId)
                continue
            }
            try {
                val filled = db.transaction {
                    move(tables, mangaId).also { forget(tables, mangaId) }
                }
                if (filled) wrote()
                moved++
                failuresInRow = 0
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logcat(LogPriority.WARN, e) { "Couldn't move the stored details of series $mangaId" }
                execute(
                    "INSERT INTO $TRIES_TABLE(manga_id, tries) VALUES (?, 1) " +
                        "ON CONFLICT(manga_id) DO UPDATE SET tries = tries + 1",
                    mangaId,
                )
                if (++failuresInRow >= MAX_FAILURES_IN_ROW) {
                    logcat(LogPriority.WARN) { "Moved $moved series, the rest at the next start" }
                    return
                }
            }
        }
        if (tables.any { hasRows(it) }) {
            logcat(LogPriority.WARN) { "Moved $moved series, the rest at the next start" }
            return
        }
        db.transaction {
            (LEGACY_TABLES + TRIES_TABLE + "neiro_manga_preview" + "neiro_chapter_preview").forEach {
                execute("DROP TABLE IF EXISTS $it")
            }
        }
        logcat { "Moved the stored details of $moved series into Mihon's columns" }
    }

    /** Each series with stored rows and its failed tries, fewest tries first. */
    private suspend fun pendingSeries(tables: List<String>): List<Pair<Long, Long>> {
        val ids = tables.joinToString(" UNION ") { "SELECT manga_id FROM $it" }
        return queryList(
            """
            SELECT ids.manga_id, coalesce(tries.tries, 0) FROM ($ids) AS ids
            LEFT JOIN $TRIES_TABLE AS tries ON tries.manga_id = ids.manga_id
            ORDER BY 2, 1
            """.trimIndent(),
        ) { getLong(0)!! to getLong(1)!! }
    }

    private suspend fun forget(tables: List<String>, mangaId: Long) {
        (tables + TRIES_TABLE).forEach { execute("DELETE FROM $it WHERE manga_id = ?", mangaId) }
    }

    /**
     * Fills the series' and its chapters' empty columns; returns whether it wrote any. A series removed since has nothing
     * to fill.
     */
    private suspend fun move(tables: List<String>, mangaId: Long): Boolean {
        val mangaRow = queryList(
            "SELECT source_id, ${MANGA_COLUMNS.joinToString { it.name }} FROM manga WHERE id = ?",
            mangaId,
        ) { readRow(MANGA_COLUMNS, offset = 1) to getLong(0)!! }.firstOrNull() ?: return false
        val (row, sourceId) = mangaRow
        val fallbackLanguage = fallbackLanguage(sourceId)
        val manga = row.toManga(mangaId, sourceId)
        val legacyManga = if (MANGA_TABLE in tables) {
            queryList("SELECT meta FROM $MANGA_TABLE WHERE manga_id = ? AND meta IS NOT NULL", mangaId) {
                decode(getString(0)!!, LegacyMangaMeta.serializer())
            }.firstOrNull()
        } else {
            null
        }
        val filled = legacyManga?.let { fillFromLegacy(manga, it, fallbackLanguage) } ?: manga
        var wrote = update("manga", mangaId, MANGA_COLUMNS, row, manga, filled)

        val legacyChapters = if (CHAPTER_TABLE in tables) {
            queryList("SELECT chapter_id, meta FROM $CHAPTER_TABLE WHERE manga_id = ?", mangaId) {
                decode(getString(1)!!, LegacyChapterMeta.serializer())?.let { getLong(0)!! to it }
            }.filterNotNull().toMap()
        } else {
            emptyMap()
        }
        queryList(
            "SELECT id, ${CHAPTER_COLUMNS.joinToString { it.name }} FROM chapter WHERE manga_id = ?",
            mangaId,
        ) { getLong(0)!! to readRow(CHAPTER_COLUMNS, offset = 1) }.forEach { (chapterId, chapterRow) ->
            val chapter = chapterRow.toChapter(chapterId, mangaId)
            val filledChapter =
                fillFromLegacy(chapter, legacyChapters[chapterId], fallbackLanguage, filled.language)
            if (update("chapter", chapterId, CHAPTER_COLUMNS, chapterRow, chapter, filledChapter)) wrote = true
        }
        return wrote
    }

    /**
     * Writes the [columns] whose value differs between [read] and [filled], only while each still holds what [row]
     * read, so no other column of the row is touched. Returns whether it wrote a row.
     */
    private suspend fun <E> update(
        table: String,
        id: Long,
        columns: List<Column<E>>,
        row: Map<String, Any?>,
        read: E,
        filled: E,
    ): Boolean {
        val changed = columns.filter { it.encode(read) != it.encode(filled) }
        if (changed.isEmpty()) return false
        return execute(
            "UPDATE $table SET ${changed.joinToString { "${it.name} = ?" }} WHERE id = ?" +
                changed.joinToString("") { " AND ${it.name} IS ?" },
            *(changed.map { it.encode(filled) } + id + changed.map { row[it.name] }).toTypedArray(),
        ) > 0
    }

    /** The language Mihon's migration gave the series of [sourceId]: its source's, as that migration maps it. */
    private suspend fun fallbackLanguage(sourceId: Long): String = queryList(
        """
        SELECT CASE language WHEN 'all' THEN 'mul' WHEN '' THEN 'und' WHEN 'other' THEN 'und' ELSE lower(language) END
        FROM source WHERE id = ?
        """.trimIndent(),
        sourceId,
    ) { getString(0) }.firstOrNull() ?: "und"

    private suspend fun hasTable(name: String): Boolean =
        queryList("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", name) { true }.isNotEmpty()

    private suspend fun hasRows(table: String): Boolean =
        queryList("SELECT 1 FROM $table LIMIT 1") { true }.isNotEmpty()

    private suspend fun execute(sql: String, vararg args: Any?): Long = db.execute(sql, *args)

    private suspend fun <T> queryList(sql: String, vararg args: Any?, map: SqlCursor.() -> T): List<T> =
        db.query(sql, *args, row = map)

    private fun <T> decode(raw: String, serializer: kotlinx.serialization.KSerializer<T>): T? = try {
        legacyJson.decodeFromString(serializer, raw)
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Unreadable stored details" }
        null
    }

    private companion object {
        const val MANGA_TABLE = "neiro_manga_meta"
        const val CHAPTER_TABLE = "neiro_chapter_meta"
        val LEGACY_TABLES = listOf(MANGA_TABLE, CHAPTER_TABLE)

        /** Failed tries by series, dropped with the tables. */
        const val TRIES_TABLE = "neiro_preview_move_tries"
        const val MAX_TRIES = 5
        const val MAX_FAILURES_IN_ROW = 3
    }
}

/** One of Mihon's columns the move may fill, as [encode] writes it from the domain value. */
private class Column<E>(val name: String, val isText: Boolean, val encode: (E) -> Any?)

private val MANGA_COLUMNS = listOf<Column<Manga>>(
    Column("remote_alt_titles", true) { StringListColumnAdapter.encode(it.altTitles) },
    Column("remote_banner", true) { it.banner },
    Column("remote_language", true) { it.language },
    Column("remote_original_language", true) { it.originalLanguage },
    Column("remote_content_rating", false) { it.contentRating?.let(ContentRatingColumnAdapter::encode) },
    Column("remote_rating", true) { it.rating?.let(MangaRatingColumnAdapter::encode) },
    Column("remote_reading_mode", false) { it.preferredReadingMode?.code?.toLong() },
    Column("remote_external_links", true) { ExternalLinksColumnAdapter.encode(it.externalLinks) },
    Column("remote_extra_info", true) { ExtraInfoColumnAdapter.encode(it.extraInfo) },
    Column("remote_trackers", true) { MangaTrackersColumnAdapter.encode(it.trackers) },
    Column("remote_stats", true) { MangaStatsColumnAdapter.encode(it.stats) },
)

private val CHAPTER_COLUMNS = listOf<Column<Chapter>>(
    Column("remote_scanlators", true) { StringListColumnAdapter.encode(it.scanlators) },
    Column("remote_volume", true) { it.volume?.toString() },
    Column("remote_number", true) { it.number?.toString() },
    Column("remote_language", true) { it.language },
    Column("remote_content_access", false) { it.contentAccess.code.toLong() },
    Column("remote_unlock_at", false) {
        (it.contentAccess as? ContentAccess.Scheduled)?.unlockAt?.toEpochMilliseconds()
    },
    Column("remote_note", true) { it.note },
    Column("remote_thumbnail", true) { it.thumbnail?.let(ChapterThumbnailColumnAdapter::encode) },
    Column("remote_stats", true) { ChapterStatsColumnAdapter.encode(it.stats) },
    Column("remote_has_music", false) { if (it.hasMusic) 1L else 0L },
)

private fun SqlCursor.readRow(columns: List<Column<*>>, offset: Int): Map<String, Any?> =
    columns.withIndex().associate { (i, column) ->
        column.name to if (column.isText) getString(offset + i) else getLong(offset + i)
    }

/** The series as Mihon reads these columns, the rest left at [Manga.create]'s. */
private fun Map<String, Any?>.toManga(id: Long, source: Long) = Manga.create().copy(
    id = id,
    source = source,
    altTitles = StringListColumnAdapter.decode(get("remote_alt_titles") as String),
    banner = get("remote_banner") as String?,
    language = get("remote_language") as String?,
    originalLanguage = get("remote_original_language") as String?,
    contentRating = (get("remote_content_rating") as Long?)?.let(ContentRatingColumnAdapter::decode),
    rating = (get("remote_rating") as String?)?.let(MangaRatingColumnAdapter::decode),
    preferredReadingMode = (get("remote_reading_mode") as Long?)?.toInt()?.let(PreferredReadingMode::fromCode),
    externalLinks = ExternalLinksColumnAdapter.decode(get("remote_external_links") as String),
    extraInfo = ExtraInfoColumnAdapter.decode(get("remote_extra_info") as String),
    trackers = MangaTrackersColumnAdapter.decode(get("remote_trackers") as String),
    stats = MangaStatsColumnAdapter.decode(get("remote_stats") as String),
)

/** The chapter as Mihon reads these columns, the rest left at [Chapter.create]'s. */
private fun Map<String, Any?>.toChapter(id: Long, mangaId: Long) = Chapter.create().copy(
    id = id,
    mangaId = mangaId,
    scanlators = StringListColumnAdapter.decode(get("remote_scanlators") as String),
    volume = (get("remote_volume") as String?)?.let(MangaOrdinal::parse),
    number = (get("remote_number") as String?)?.let(MangaOrdinal::parse),
    language = get("remote_language") as String?,
    contentAccess = ContentAccess.of(
        (get("remote_content_access") as Long).toInt(),
        (get("remote_unlock_at") as Long?)?.let(Instant::fromEpochMilliseconds),
    ),
    note = get("remote_note") as String?,
    thumbnail = (get("remote_thumbnail") as String?)?.let(ChapterThumbnailColumnAdapter::decode),
    stats = ChapterStatsColumnAdapter.decode(get("remote_stats") as String),
    hasMusic = get("remote_has_music") == 1L,
)

@ContributesTo(AppScope::class)
interface PreviewGraph {
    val previewStoreMove: PreviewStoreMove
}
