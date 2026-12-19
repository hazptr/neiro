package neiro.related

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mihon.domain.manga.model.toDomainManga
import tachiyomi.data.Database
import tachiyomi.data.manga.MangaMapper
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock

/**
 * Related titles per series, as links between entries: the source's own list and the first page of each keyword
 * search, each one section with its fetch time, its number of titles and its titles in the source's order. Titles
 * that aren't entries yet become ones, as Browse makes the titles it lists; existing entries are linked as they are. A
 * section is fetched when it's missing and again only when asked; a failed fetch leaves the stored one as it was. A
 * section that lost some of its titles (a cleared database) counts as missing; a link keeps the title's source and url,
 * since Mihon hands a deleted entry's id to the next one.
 *
 * Created with `IF NOT EXISTS` instead of as a SQLDelight migration, since Mihon numbers its migrations and a Neiro one
 * would collide with the next it adds. No foreign keys, like `neiro.migrators.MigratorStore`: Mihon checks them after
 * its migrations, so a migration that deletes entries would leave the database unable to open. Rows of deleted entries
 * are dropped when the store opens, and reads join to `manga`. Not in backups: it's a cache.
 */
@Inject
@SingleIn(AppScope::class)
class RelatedTitlesStore(
    private val driver: SqlDriver,
    private val database: Database,
    private val mangaRepository: MangaRepository,
) {

    private val ready = Mutex()

    @Volatile
    private var created = false

    // The related titles callback of each series' last update, for the fill that follows it, with the series' source
    // and url: a deleted series' id goes to the next one. Memory only: a callback can't be stored, and the next update
    // offers a new one.
    private val fromUpdates = object : LinkedHashMap<Long, Offered>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Offered>?) = size > MAX_CALLBACKS
    }

    // One request at a time per source, so a site never gets a burst from one screen
    private val sourceLocks = HashMap<Long, Mutex>()

    // Fetches of a section asked for while one runs wait for its answer instead of sending their own
    private val inFlight = HashMap<Pair<Long, String>, CompletableDeferred<List<Manga>?>>()

    // The mapper of Mihon's own query, with its column adapters; stored() selects the same columns
    private val mangaMapper = database.mangaQueries.getMangaById(0, MangaMapper::mapManga).mapper

    // A counter per series, raised each time its stored titles are replaced; a collector that falls behind sees the
    // latest, never misses one
    private val versions = ConcurrentHashMap<Long, MutableStateFlow<Long>>()

    /** Emits at once and each time [mangaId]'s stored titles are replaced. */
    fun changes(mangaId: Long): Flow<Unit> = version(mangaId).map { }

    private fun version(mangaId: Long) = versions.getOrPut(mangaId) { MutableStateFlow(0L) }

    /** Keeps the related titles callback of [manga]'s update, for the fill that follows it. */
    @Synchronized
    fun offer(manga: Manga, related: suspend () -> List<SManga>) {
        fromUpdates[manga.id] = Offered(manga.source, manga.url, related)
    }

    @Synchronized
    private fun fromUpdate(manga: Manga): (suspend () -> List<SManga>)? {
        val offered = fromUpdates[manga.id] ?: return null
        if (offered.source == manga.source && offered.url == manga.url) return offered.related
        // Left by a deleted series whose id this one got
        fromUpdates.remove(manga.id)
        return null
    }

    @Synchronized
    private fun used(mangaId: Long, related: suspend () -> List<SManga>) {
        if (fromUpdates[mangaId]?.related === related) fromUpdates.remove(mangaId)
    }

    /** Whether [source] gives its own list when asked, not only with a series' update. */
    fun refreshesSourceList(source: Source): Boolean = RelatedTitlesSupport.fetchesFromLib(source)

    /**
     * The stored titles of [mangaId]'s section for [keyword] (null: the source's own list) in the source's order; null
     * when it was never fetched or some of its entries are gone.
     */
    suspend fun stored(mangaId: Long, keyword: String? = null): List<Manga>? {
        ensureTable()
        var found = false
        val titles = mutableListOf<Manga>()
        driver.executeQuery(
            null,
            """
            SELECT $MANGA_SELECT
            FROM neiro_related_section s
            LEFT JOIN neiro_related_title t ON t.manga_id = s.manga_id AND t.keyword = s.keyword
            LEFT JOIN manga m ON $SAME_TITLE
            WHERE s.manga_id = ? AND s.keyword = ? AND s.title_count = (
                SELECT count(*)
                FROM neiro_related_title t
                JOIN manga m ON $SAME_TITLE
                WHERE t.manga_id = s.manga_id AND t.keyword = s.keyword
            )
            ORDER BY t.position
            """.trimIndent(),
            { cursor ->
                while (cursor.next().value) {
                    found = true
                    // An empty section is one row without a title
                    if (cursor.getLong(0) != null) titles += mangaMapper(cursor)
                }
                QueryResult.Unit
            },
            2,
        ) {
            bindLong(0, mangaId)
            bindString(1, keyword.orEmpty())
        }.await()
        return titles.takeIf { found }
    }

    /**
     * The stored section, or else fetched and stored: the source's own list from the callback of the update that just
     * ran or by asking the source, or page 1 of the source's search for [keyword]. Waits for a fetch of the same
     * section that is running and checks the store again once it's the source's turn, so it never sends a request of
     * its own behind another. Null when nothing can fetch the list now. Throws what the source throws.
     */
    suspend fun fetchIfMissing(source: Source, manga: Manga, keyword: String?): List<Manga>? =
        stored(manga.id, keyword) ?: shared(manga.id, keyword) {
            lock(source.id).withLock {
                stored(manga.id, keyword) ?: request(source, manga, keyword, afterUpdate = true)
            }
        }

    /**
     * Fetches the section again and stores it in place of the old one; asked while a fetch of the section runs, waits
     * for its answer. [afterUpdate]: the fill after the series' update, which takes the list it offered; otherwise the
     * source is asked. Null when nothing can fetch the list now (the source has it only in updates); the stored section
     * stays. Throws what the source throws, keeping it.
     */
    suspend fun refresh(source: Source, manga: Manga, keyword: String?, afterUpdate: Boolean = false): List<Manga>? =
        shared(manga.id, keyword) { lock(source.id).withLock { request(source, manga, keyword, afterUpdate) } }

    /**
     * The answer of [fetch], or of the one already running for the section. A waiter whose owner was cancelled asks
     * again; one whose owner failed gets its failure.
     */
    private suspend fun shared(mangaId: Long, keyword: String?, fetch: suspend () -> List<Manga>?): List<Manga>? {
        val key = mangaId to keyword.orEmpty()
        while (true) {
            val (answer, mine) = synchronized(inFlight) {
                inFlight[key]?.let { it to false }
                    ?: (CompletableDeferred<List<Manga>?>().also { inFlight[key] = it } to true)
            }
            if (!mine) {
                try {
                    return answer.await()
                } catch (_: CancellationException) {
                    // The one asking first went away: ask again, unless this one went too
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }
            // Out of the map before the answer, so a waiter asking again starts a new fetch, not this finished one
            val titles = try {
                fetch()
            } catch (e: Throwable) {
                synchronized(inFlight) { inFlight.remove(key, answer) }
                answer.completeExceptionally(e)
                throw e
            }
            synchronized(inFlight) { inFlight.remove(key, answer) }
            answer.complete(titles)
            return titles
        }
    }

    /**
     * The entry holding [title] now, by its source and url: its id may have gone to another title since it was shown
     * (a cleared database). Made an entry again if it's gone.
     */
    suspend fun entry(title: Manga): Manga =
        mangaRepository.getMangaByUrlAndSourceId(title.url, title.source)
            ?: mangaRepository.insertNetworkManga(listOf(title)).single()

    /** Drops [mangaId]'s keyword sections other than [keywords], the searches its title no longer makes. */
    suspend fun retainKeywords(mangaId: Long, keywords: Collection<String>) {
        ensureTable()
        val kept = (listOf("") + keywords).distinct()
        val marks = kept.joinToString { "?" }
        database.transaction {
            listOf("neiro_related_title", "neiro_related_section").forEach { table ->
                exec("DELETE FROM $table WHERE manga_id = ? AND keyword NOT IN ($marks)", kept.size + 1) {
                    bindLong(0, mangaId)
                    kept.forEachIndexed { i, keyword -> bindString(i + 1, keyword) }
                }
            }
        }
    }

    private suspend fun request(source: Source, manga: Manga, keyword: String?, afterUpdate: Boolean): List<Manga>? {
        if (keyword != null) {
            val titles = source.getSearchManga(1, keyword, source.getFilterList()).mangas
            return replace(manga, keyword, titles)
        }
        val fromUpdate = if (afterUpdate) fromUpdate(manga) else null
        if (fromUpdate == null && !RelatedTitlesSupport.fetchesFromLib(source)) return null
        val titles = RelatedTitlesSupport.fetchFromSource(source, manga.toSManga(), fromUpdate)
        fromUpdate?.let { used(manga.id, it) }
        return replace(manga, null, titles)
    }

    private suspend fun replace(manga: Manga, keyword: String?, titles: List<SManga>): List<Manga> {
        val network = titles
            .filter { it.url != manga.url }
            .distinctBy { it.url }
            .map { it.toDomainManga(manga.source) }
        ensureTable()
        val local = database.transactionWithResult {
            // A title that's already an entry keeps what it has: a list has less than its own details
            val local = network.map { title ->
                mangaRepository.getMangaByUrlAndSourceId(title.url, title.source)
                    ?: mangaRepository.insertNetworkManga(listOf(title)).single()
            }
            exec("DELETE FROM neiro_related_title WHERE manga_id = ? AND keyword = ?", 2) {
                bindLong(0, manga.id)
                bindString(1, keyword.orEmpty())
            }
            exec(
                """
                INSERT OR REPLACE INTO neiro_related_section(manga_id, keyword, fetched_at, title_count)
                VALUES (?, ?, ?, ?)
                """.trimIndent(),
                4,
            ) {
                bindLong(0, manga.id)
                bindString(1, keyword.orEmpty())
                bindLong(2, Clock.System.now().toEpochMilliseconds())
                bindLong(3, local.size.toLong())
            }
            local.forEachIndexed { position, related ->
                exec(
                    """
                    INSERT INTO neiro_related_title(manga_id, keyword, position, related_id, related_source, related_url)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    6,
                ) {
                    bindLong(0, manga.id)
                    bindString(1, keyword.orEmpty())
                    bindLong(2, position.toLong())
                    bindLong(3, related.id)
                    bindLong(4, related.source)
                    bindString(5, related.url)
                }
            }
            local
        }
        version(manga.id).update { it + 1 }
        return local
    }

    private fun lock(sourceId: Long): Mutex = synchronized(sourceLocks) { sourceLocks.getOrPut(sourceId) { Mutex() } }

    private suspend fun ensureTable() {
        if (created) return
        ready.withLock {
            if (created) return
            // The first versions' tables, fetched again as each series is opened
            exec("DROP TABLE IF EXISTS neiro_related_titles")
            val section = columns("neiro_related_section")
            val title = columns("neiro_related_title")
            database.transaction {
                // Also a pair left half made: either table may be missing
                if ((section.isNotEmpty() && "title_count" !in section) ||
                    (title.isNotEmpty() && "related_url" !in title)
                ) {
                    exec("DROP TABLE IF EXISTS neiro_related_title")
                    exec("DROP TABLE IF EXISTS neiro_related_section")
                }
                SCHEMA.forEach { exec(it) }
            }
            SWEEP.forEach { exec(it) }
            created = true
        }
    }

    private suspend fun columns(table: String): Set<String> {
        val columns = mutableSetOf<String>()
        driver.executeQuery(
            null,
            "PRAGMA table_info($table)",
            { cursor ->
                while (cursor.next().value) columns += cursor.getString(1)!!
                QueryResult.Unit
            },
            0,
        ).await()
        return columns
    }

    private suspend fun exec(
        sql: String,
        parameters: Int = 0,
        binders: (SqlPreparedStatement.() -> Unit)? = null,
    ): Long = driver.execute(null, sql, parameters, binders).await()

    internal companion object {
        /**
         * A section per series and keyword ('' for the source's own list: a key column can't be NULL), its titles by
         * position. Both keys start with the series, so the titles of a set of series are one index range each; the
         * index on related_id serves the sweep and counting how many series point at a title.
         */
        val SCHEMA = listOf(
            """
            CREATE TABLE IF NOT EXISTS neiro_related_section(
                manga_id INTEGER NOT NULL,
                keyword TEXT NOT NULL,
                fetched_at INTEGER NOT NULL,
                title_count INTEGER NOT NULL,
                PRIMARY KEY(manga_id, keyword)
            ) WITHOUT ROWID
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS neiro_related_title(
                manga_id INTEGER NOT NULL,
                keyword TEXT NOT NULL,
                position INTEGER NOT NULL,
                related_id INTEGER NOT NULL,
                related_source INTEGER NOT NULL,
                related_url TEXT NOT NULL,
                PRIMARY KEY(manga_id, keyword, position)
            ) WITHOUT ROWID
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS neiro_related_title_related ON neiro_related_title(related_id)",
        )

        /**
         * A link's entry: its id, still holding the same title. Mihon's ids are reused once the highest is deleted, so
         * after a cleared database the id alone can name another title. `t` is the link, `m` is `manga`.
         */
        const val SAME_TITLE =
            "m.id = t.related_id AND m.source_id = t.related_source AND m.remote_url = t.related_url"

        /** Rows of entries deleted since: sections of a deleted series, links to a gone title or section. */
        val SWEEP = listOf(
            "DELETE FROM neiro_related_section WHERE manga_id NOT IN (SELECT id FROM manga)",
            """
            DELETE FROM neiro_related_title
            WHERE NOT EXISTS (
                SELECT 1 FROM manga m
                WHERE m.id = neiro_related_title.related_id
                AND m.source_id = neiro_related_title.related_source
                AND m.remote_url = neiro_related_title.related_url
            ) OR NOT EXISTS (
                SELECT 1 FROM neiro_related_section s
                WHERE s.manga_id = neiro_related_title.manga_id AND s.keyword = neiro_related_title.keyword
            )
            """.trimIndent(),
        )

        /** The columns of Mihon's `getMangaById`, in its order, for its mapper; `m` is `manga`. */
        val MANGA_SELECT = listOf(
            "id", "source_id", "remote_url", "remote_title", "remote_author", "remote_artist", "remote_description",
            "remote_genre", "remote_status", "remote_cover", "remote_update_strategy", "remote_memo",
            "remote_alt_titles", "remote_banner", "remote_language", "remote_original_language",
            "remote_content_rating", "remote_rating", "remote_reading_mode", "remote_external_links",
            "remote_extra_info", "remote_trackers", "remote_stats",
            "user_favorite_at", "user_notes", "user_reader_flags", "user_chapter_flags",
            "state_chapter_last_update", "state_chapter_next_update", "state_chapter_fetch_interval",
            "state_cover_last_modified", "state_initialized",
        ).joinToString { "m.$it" }

        const val MAX_CALLBACKS = 64
    }

    private class Offered(val source: Long, val url: String, val related: suspend () -> List<SManga>)
}
