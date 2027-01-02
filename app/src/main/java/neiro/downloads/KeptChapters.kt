package neiro.downloads

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.common.MangaOrdinal
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.library.SeriesKey
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Instant

/**
 * A downloaded chapter kept in its title's chapter list though its source doesn't list it, until the user deletes the
 * download: one its own source no longer lists, or one a migration brought from another source.
 */
data class KeptRow(
    /** The source a migration brought the row from, by name; null for a chapter its own source no longer lists. */
    val origin: String? = null,
    /**
     * Its download still has a name other chapters may share (chapter name hashing off), as the move to the name only
     * its own URL gives couldn't happen yet. Only such a row may own a file under a shared name.
     */
    val pending: Boolean = false,
    /**
     * The row left the chapter list because the app couldn't see its file: what it takes to put it back as it was,
     * which [NotOnSource.onIndexRebuilt] does once the download index has the row's file again.
     */
    val hidden: HiddenRow? = null,
    /**
     * The name its download has when it is none of its own: a match placed it under its chapter's name and that
     * chapter left the list before the row could go. The row owns that file, and shows as unmatched again.
     */
    val file: String? = null,
)

/** A hidden kept row's chapter, as it was when it left the list. */
@Serializable
data class HiddenRow(
    val name: String,
    val scanlators: List<String> = emptyList(),
    val volume: String? = null,
    val number: String? = null,
    val language: String? = null,
    val sourceOrder: Long = 0,
    val read: Boolean = false,
    val bookmark: Boolean = false,
    val lastPageRead: Int = 0,
    val dateFetch: Long = 0,
    val dateUpload: Long? = null,
    val hasMusic: Boolean = false,
) {
    fun chapter(mangaId: Long, url: String) = Chapter.create().copy(
        mangaId = mangaId,
        url = url,
        name = name,
        scanlators = scanlators,
        volume = volume?.let(MangaOrdinal::parse),
        number = number?.let(MangaOrdinal::parse),
        language = language,
        sourceOrder = sourceOrder,
        read = read,
        bookmark = bookmark,
        lastPageRead = lastPageRead,
        dateFetch = Instant.fromEpochMilliseconds(dateFetch),
        dateUpload = dateUpload?.let(Instant::fromEpochMilliseconds),
        hasMusic = hasMusic,
    )

    companion object {
        fun of(chapter: Chapter) = HiddenRow(
            name = chapter.name,
            scanlators = chapter.scanlators,
            volume = chapter.volume?.toString(),
            number = chapter.number?.toString(),
            language = chapter.language,
            sourceOrder = chapter.sourceOrder,
            read = chapter.read,
            bookmark = chapter.bookmark,
            lastPageRead = chapter.lastPageRead,
            dateFetch = chapter.dateFetch.toEpochMilliseconds(),
            dateUpload = chapter.dateUpload?.toEpochMilliseconds(),
            hasMusic = chapter.hasMusic,
        )
    }
}

/**
 * The kept rows, in [NeiroTables.KeptChapter]: per series (Mihon's key, so a record goes with its series and follows a
 * source migrator's move) the records by chapter URL, hidden ones included.
 *
 * Changes go through [update] (and [restore]), each in a transaction that joins the caller's, so a record and the
 * chapter rows written in the same [transaction] commit together or not at all. Code that decides from the records
 * reads the table ([of], [all]). The synchronous readers (chapter lists, the download queue, delete prompts) read
 * [shown], a copy of the table read again after each commit that changed it and after a series was deleted or moved;
 * a read before it is loaded again waits for it. The main thread reads [shownSoFar] and [shownChanges], which don't.
 */
@SingleIn(AppScope::class)
class KeptChapters internal constructor(private val db: NeiroDb, private val scope: CoroutineScope) {
    @Inject
    constructor(db: NeiroDb) : this(db, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    /** The copy, with the [commits] count it was read after. */
    private val copy = MutableStateFlow<Loaded?>(null)

    private class Loaded(val rows: Map<SeriesKey, Map<String, KeptRow>>, val commits: Long)

    /** One background reload at a time. */
    private val load = Mutex()
    private val reloads = Channel<Unit>(Channel.CONFLATED)

    /** The commits that changed the table: a copy read after fewer is behind. */
    private val commits = AtomicLong()

    private val tickets = AtomicLong()
    private var applied = 0L

    /** The table's [NeiroDb.generation] when the background reload last read it. */
    @Volatile
    private var generation = -1L

    init {
        db.onMihonChange(TABLE) {
            commits.incrementAndGet()
            reloads.trySend(Unit)
        }
        // A series deleted or moved takes its records along through the table's triggers
        db.onMihonChange("manga") { reloads.trySend(Unit) }
        scope.launch {
            for (unused in reloads) {
                try {
                    reload()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Kept chapters: reload failed" }
                }
            }
        }
    }

    /** Reads the copy in the background, so the first [shown] doesn't wait. */
    fun preload() {
        reloads.trySend(Unit)
    }

    /** [key]'s records by chapter URL, hidden ones included. */
    suspend fun of(key: SeriesKey): Map<String, KeptRow> = db.query(
        "SELECT chapter_url, origin, pending, hidden, file FROM neiro_kept_chapter WHERE source_id = ? AND url = ?",
        key.source,
        key.url,
    ) { getString(0)!! to row(getString(1), getLong(2)!!, getString(3), getString(4)) }.toMap()

    /** Every series' records. */
    suspend fun all(): Map<SeriesKey, Map<String, KeptRow>> = db.query(
        "SELECT source_id, url, chapter_url, origin, pending, hidden, file FROM neiro_kept_chapter",
    ) {
        SeriesKey(getLong(0)!!, getString(1)!!) to
            (getString(2)!! to row(getString(3), getLong(4)!!, getString(5), getString(6)))
    }.groupBy({ it.first }, { it.second }).mapValues { (_, rows) -> rows.toMap() }

    /** Runs [block] in a transaction of Mihon's database, joining the caller's: records and chapter rows together. */
    suspend fun <R> transaction(block: suspend () -> R): R = db.transaction(block)

    /**
     * Replaces [key]'s records with what [change] makes of the stored ones, in a transaction that joins the caller's;
     * returns them.
     */
    suspend fun update(key: SeriesKey, change: (Map<String, KeptRow>) -> Map<String, KeptRow>): Map<String, KeptRow> =
        db.transaction {
            val stored = of(key)
            val rows = change(stored)
            if (rows == stored) return@transaction rows
            (stored.keys - rows.keys).forEach { url ->
                db.execute(
                    "DELETE FROM neiro_kept_chapter WHERE source_id = ? AND url = ? AND chapter_url = ?",
                    key.source,
                    key.url,
                    url,
                )
            }
            rows.filter { (url, row) -> stored[url] != row }.forEach { (url, row) -> upsert(key, url, row) }
            db.changed(NeiroTables.KeptChapter)
            rows
        }

    /**
     * Adds [rows] to [key]'s records, from a backup: only while the series is in the database, never over a record it
     * has for the URL, and a hidden one only where the series has no chapter at its URL.
     */
    suspend fun restore(key: SeriesKey, rows: Map<String, KeptRow>) {
        if (rows.isEmpty()) return
        db.transaction {
            rows.forEach { (url, row) ->
                db.execute(
                    """
                    INSERT INTO neiro_kept_chapter(source_id, url, chapter_url, origin, pending, hidden, file)
                    SELECT ?1, ?2, ?3, ?4, ?5, ?6, ?7
                    WHERE EXISTS (SELECT 1 FROM manga WHERE source_id = ?1 AND remote_url = ?2)
                        AND (?6 IS NULL OR NOT EXISTS (
                            SELECT 1 FROM chapter JOIN manga ON manga.id = chapter.manga_id
                            WHERE manga.source_id = ?1 AND manga.remote_url = ?2 AND chapter.remote_url = ?3
                        ))
                    ON CONFLICT DO NOTHING
                    """.trimIndent(),
                    key.source,
                    key.url,
                    url,
                    row.origin,
                    row.pending,
                    row.hidden?.let(::encode),
                    row.file,
                )
            }
            db.changed(NeiroTables.KeptChapter)
        }
    }

    /** The URLs of [key]'s chapter rows; none when the series isn't in the database. */
    suspend fun chapterUrls(key: SeriesKey): Set<String> = db.query(
        """
        SELECT chapter.remote_url FROM chapter JOIN manga ON manga.id = chapter.manga_id
        WHERE manga.source_id = ? AND manga.remote_url = ?
        """.trimIndent(),
        key.source,
        key.url,
    ) { getString(0)!! }.toSet()

    private suspend fun upsert(key: SeriesKey, url: String, row: KeptRow) {
        db.execute(
            """
            INSERT INTO neiro_kept_chapter(source_id, url, chapter_url, origin, pending, hidden, file)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(source_id, url, chapter_url)
            DO UPDATE SET origin = excluded.origin, pending = excluded.pending, hidden = excluded.hidden,
                file = excluded.file
            """.trimIndent(),
            key.source,
            key.url,
            url,
            row.origin,
            row.pending,
            row.hidden?.let(::encode),
            row.file,
        )
    }

    /**
     * [manga]'s records in its chapter list (hidden ones left out), from the copy; none when they can't be read. It may
     * wait for the database.
     */
    fun shown(manga: Manga): Map<String, KeptRow> = try {
        loaded().shown(SeriesKey.of(manga))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Kept chapters: not read" }
        emptyMap()
    }

    /** As [shown], without waiting: from before a commit just made, and null until the table was read once. */
    fun shownSoFar(manga: Manga): Map<String, KeptRow>? = copy.value?.rows?.shown(SeriesKey.of(manga))

    private fun Map<SeriesKey, Map<String, KeptRow>>.shown(key: SeriesKey): Map<String, KeptRow> =
        this[key].orEmpty().filterValues { it.hidden == null }

    /** [shown] of [manga], now and after each change. */
    fun shownChanges(manga: Manga): Flow<Map<String, KeptRow>> {
        val key = SeriesKey.of(manga)
        if (copy.value == null) preload()
        return copy.filterNotNull()
            .map { loaded -> loaded.rows.shown(key) }
            .distinctUntilChanged()
    }

    /** The copy, read again first when a commit changed the table since (so a reader sees the writes before it). */
    private fun loaded(): Map<SeriesKey, Map<String, KeptRow>> {
        val current = copy.value
        if (current != null && current.commits == commits.get()) return current.rows
        return runBlocking { read() }
    }

    /**
     * Reads the copy again in the background: after a commit that changed the table, and after a series was deleted or
     * moved when that changed it ([NeiroDb.generation]).
     */
    private suspend fun reload() = load.withLock {
        val now = db.generation(NeiroTables.KeptChapter)
        if (copy.value?.commits == commits.get() && now == generation) return@withLock
        read()
        generation = now
    }

    /**
     * Reads the table into the copy, through a reader, so it never waits for a write. Of reads that overlap, the one
     * started last wins: it saw the latest commit.
     */
    private suspend fun read(): Map<SeriesKey, Map<String, KeptRow>> {
        // Before the read: a commit during it is read again
        val seen = commits.get()
        val ticket = tickets.incrementAndGet()
        val rows = all()
        synchronized(tickets) {
            if (ticket > applied) {
                applied = ticket
                copy.value = Loaded(rows, seen)
            }
        }
        return rows
    }

    private companion object {
        val TABLE = NeiroTables.KeptChapter.name
        val json = Json { ignoreUnknownKeys = true }

        fun encode(hidden: HiddenRow) = json.encodeToString(HiddenRow.serializer(), hidden)

        fun row(origin: String?, pending: Long, hidden: String?, file: String?) = KeptRow(
            origin = origin,
            pending = pending != 0L,
            hidden = hidden?.let { json.decodeFromString(HiddenRow.serializer(), it) },
            file = file,
        )
    }
}
