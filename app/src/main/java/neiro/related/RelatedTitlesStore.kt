package neiro.related

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.FetchInterval
import tachiyomi.domain.manga.model.Manga
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/**
 * Related titles per series, kept in Neiro's own table so reopening a series (or the app) sends no request until
 * the list is as old as the series' own fetch interval ([UNSCHEDULED] for a series that has none yet): the source's
 * own list, and the first page of each keyword search the sheet ran. A pull to refresh fetches the source's list again.
 * A failed fetch keeps the stored list.
 *
 * Created with `IF NOT EXISTS` instead of as a SQLDelight migration, since Mihon numbers its migrations and a Neiro one
 * would collide with the next it adds, and without foreign keys, since a Mihon migration that rebuilds `manga` would
 * cascade-delete these rows. Orphans and lists fetched more than [KEPT_FOR] ago are dropped when the store opens. Not in
 * backups: it's a cache.
 */
@Inject
@SingleIn(AppScope::class)
class RelatedTitlesStore(
    private val driver: SqlDriver,
) {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val ready = Mutex()

    @Volatile
    private var created = false

    // The related titles callback of each series' last update, called only when the list is wanted. Memory only: a
    // callback can't be stored, and the next update offers a new one.
    private val fromUpdates = object : LinkedHashMap<Long, suspend () -> List<SManga>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, suspend () -> List<SManga>>?) =
            size > MAX_CALLBACKS
    }

    // One request at a time, so the row and the sheet asking at once send one
    private val fetching = Mutex()

    /** A stored list and when it was fetched. */
    class Stored(val titles: List<SManga>, private val fetchedAt: Long) {
        /** Whether it's younger than [manga]'s fetch interval (negative when the user set it). */
        fun freshFor(manga: Manga): Boolean {
            val days = abs(manga.fetchInterval).takeIf { it > 0 } ?: UNSCHEDULED
            val window = days.coerceAtMost(FetchInterval.MAX_INTERVAL).days
            return Clock.System.now().toEpochMilliseconds() - fetchedAt < window.inWholeMilliseconds
        }
    }

    /** Keeps the related titles callback of [mangaId]'s update, for when the list is wanted. */
    @Synchronized
    fun offer(mangaId: Long, related: suspend () -> List<SManga>) {
        fromUpdates[mangaId] = related
    }

    @Synchronized
    private fun fromUpdate(mangaId: Long): (suspend () -> List<SManga>)? = fromUpdates[mangaId]

    /** The source's own list of [mangaId] as stored, however old. */
    suspend fun stored(mangaId: Long): Stored? = read(mangaId, SOURCE_LIST)

    /**
     * The source's own list of [manga], without the series itself: the stored one while fresh (or when nothing can
     * fetch it now), else the source's. [refresh] fetches even a fresh one. Throws what the source throws when
     * nothing is stored.
     */
    suspend fun fetch(source: Source, manga: Manga, refresh: Boolean = false): List<SManga> = fetching.withLock {
        val stored = read(manga.id, SOURCE_LIST)
        if (stored != null && stored.freshFor(manga) && !refresh) return stored.titles
        val fromUpdate = fromUpdate(manga.id)
        if (fromUpdate == null && !RelatedTitlesSupport.fetchesFromLib(source)) return stored?.titles.orEmpty()
        fetchOrKeep(manga.id, SOURCE_LIST, stored) {
            RelatedTitlesSupport.fetchFromSource(source, manga.toSManga(), fromUpdate)
                .withoutSeries(manga)
        }
    }

    /** Page 1 of the source's search for [keyword], without the series itself: the stored one while fresh. */
    suspend fun search(source: CatalogueSource, manga: Manga, keyword: String): List<SManga> {
        val query = KEYWORD_PREFIX + keyword
        val stored = read(manga.id, query)
        if (stored != null && stored.freshFor(manga)) return stored.titles
        return fetchOrKeep(manga.id, query, stored) {
            source.getSearchManga(1, keyword, source.getFilterList()).mangas.withoutSeries(manga)
        }
    }

    private suspend fun fetchOrKeep(
        mangaId: Long,
        query: String,
        stored: Stored?,
        fetch: suspend () -> List<SManga>,
    ): List<SManga> {
        val titles = try {
            fetch()
        } catch (e: Throwable) {
            // Only the caller going away stops it; a cancellation from inside the extension is a failure
            currentCoroutineContext().ensureActive()
            if (stored == null) throw e
            logcat(LogPriority.WARN, e) { "Related titles fetch failed, keeping the stored list" }
            return stored.titles
        }
        write(mangaId, query, titles)
        return titles
    }

    private fun List<SManga>.withoutSeries(manga: Manga) = distinctBy { it.url }.filter { it.url != manga.url }

    private suspend fun ensureTable() {
        if (created) return
        ready.withLock {
            if (created) return
            exec(
                """
                CREATE TABLE IF NOT EXISTS neiro_related_titles(
                    manga_id INTEGER NOT NULL,
                    query TEXT NOT NULL,
                    fetched_at INTEGER NOT NULL,
                    titles TEXT NOT NULL,
                    PRIMARY KEY(manga_id, query)
                )
                """.trimIndent(),
            )
            exec("DELETE FROM neiro_related_titles WHERE manga_id NOT IN (SELECT id FROM manga)")
            exec("DELETE FROM neiro_related_titles WHERE fetched_at < ?", 1) {
                bindLong(0, Clock.System.now().toEpochMilliseconds() - KEPT_FOR.inWholeMilliseconds)
            }
            created = true
        }
    }

    private suspend fun read(mangaId: Long, query: String): Stored? {
        ensureTable()
        var row: Pair<Long, String>? = null
        driver.executeQuery(
            null,
            "SELECT fetched_at, titles FROM neiro_related_titles WHERE manga_id = ? AND query = ?",
            { cursor ->
                if (cursor.next().value) row = cursor.getLong(0)!! to cursor.getString(1)!!
                QueryResult.Unit
            },
            2,
        ) {
            bindLong(0, mangaId)
            bindString(1, query)
        }.await()
        val (fetchedAt, raw) = row ?: return null
        val titles = try {
            json.decodeFromString(ListSerializer(Title.serializer()), raw).map(Title::toSManga)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Unreadable stored related titles" }
            return null
        }
        return Stored(titles, fetchedAt)
    }

    private suspend fun write(mangaId: Long, query: String, titles: List<SManga>) {
        ensureTable()
        exec(
            "INSERT OR REPLACE INTO neiro_related_titles(manga_id, query, fetched_at, titles) VALUES (?, ?, ?, ?)",
            4,
        ) {
            bindLong(0, mangaId)
            bindString(1, query)
            bindLong(2, Clock.System.now().toEpochMilliseconds())
            bindString(3, json.encodeToString(ListSerializer(Title.serializer()), titles.map(Title::of)))
        }
    }

    private suspend fun exec(
        sql: String,
        parameters: Int = 0,
        binders: (SqlPreparedStatement.() -> Unit)? = null,
    ): Long = driver.execute(null, sql, parameters, binders).await()

    /** The SManga fields a related title carries into a local entry (`toDomainManga`'s). */
    @Serializable
    private data class Title(
        val url: String,
        val title: String,
        val thumbnailUrl: String? = null,
        val author: String? = null,
        val artist: String? = null,
        val description: String? = null,
        val genres: List<String> = emptyList(),
        val status: Int = SManga.UNKNOWN,
        val updateStrategy: UpdateStrategy = UpdateStrategy.ALWAYS_UPDATE,
        val initialized: Boolean = false,
        val memo: JsonObject = JsonObject(emptyMap()),
    ) {
        fun toSManga(): SManga = SManga.create().also {
            it.url = url
            it.title = title
            it.thumbnail_url = thumbnailUrl
            it.author = author
            it.artist = artist
            it.description = description
            it.genres = genres
            it.status = status
            it.update_strategy = updateStrategy
            it.initialized = initialized
            it.memo = memo
        }

        companion object {
            fun of(manga: SManga) = Title(
                url = manga.url,
                title = manga.title,
                thumbnailUrl = manga.thumbnail_url,
                author = manga.author,
                artist = manga.artist,
                description = manga.description,
                genres = manga.genres,
                status = manga.status,
                updateStrategy = manga.update_strategy,
                initialized = manga.initialized,
                memo = manga.memo,
            )
        }
    }

    private companion object {
        // The source's own list; keyword searches are stored under KEYWORD_PREFIX + the keyword
        const val SOURCE_LIST = ""
        const val KEYWORD_PREFIX = "q:"

        // Days fresh for a series without a fetch interval yet (most titles not in the library)
        const val UNSCHEDULED = 7

        // Longer than FetchInterval.MAX_INTERVAL, so no list is dropped while it's still fresh
        val KEPT_FOR = 30.days
        const val MAX_CALLBACKS = 64
    }
}
