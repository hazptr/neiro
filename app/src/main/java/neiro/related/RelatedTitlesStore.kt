package neiro.related

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import mihon.domain.manga.model.toDomainManga
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import tachiyomi.core.common.util.system.logcat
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
 * section that lost some of its titles (a cleared database, an entry moved to another source or url) counts as missing.
 *
 * The tables are [neiro.data.db.NeiroTables.RelatedSection] and [neiro.data.db.NeiroTables.RelatedTitle]: a series'
 * sections and their links go when it does, a link when its entry does. Not in backups: it's a cache. When the
 * triggers take rows of either (a cleared database, an entry deleted), every series' [changes] emits, since which
 * series lost titles isn't known.
 */
@SingleIn(AppScope::class)
class RelatedTitlesStore internal constructor(
    private val db: NeiroDb,
    database: Database,
    private val mangaRepository: MangaRepository,
    scope: CoroutineScope,
) {

    @Inject
    constructor(db: NeiroDb, database: Database, mangaRepository: MangaRepository) : this(
        db = db,
        database = database,
        mangaRepository = mangaRepository,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    // The related titles callback of each series' last update, for the fill that follows it, with the series' source
    // and url: a deleted series' id goes to the next one. Memory only: a callback can't be stored, and the next update
    // offers a new one.
    private val fromUpdates = object : LinkedHashMap<Long, Offered>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Offered>?) = size > MAX_CALLBACKS
    }

    // One request at a time per source, so a site never gets a burst from one screen
    private val sourceLocks = HashMap<Long, Mutex>()

    // Fetches of a section asked for while one runs wait for its answer instead of sending their own
    // Keyed by the series' source and url too: a deleted series' fetch never answers the one that got its id
    private val inFlight = HashMap<Section, CompletableDeferred<List<Manga>?>>()

    // The mapper of Mihon's own query, with its column adapters; stored() selects the same columns
    private val mangaMapper = database.mangaQueries.getMangaById(0, MangaMapper::mapManga).mapper

    // A counter per series, raised each time its stored titles are replaced; a collector that falls behind sees the
    // latest, never misses one
    private val versions = ConcurrentHashMap<Long, MutableStateFlow<Long>>()

    // Mihon's writes to `manga` that may have fired the tables' triggers, conflated
    private val mihonChanges = Channel<Unit>(Channel.CONFLATED)

    // The tables' generations as of the last check; from 0, so a change before the first check is seen too (at worst
    // one extra read)
    private var generations = 0L to 0L

    init {
        db.onMihonChange("manga") { mihonChanges.trySend(Unit) }
        scope.launch {
            for (change in mihonChanges) {
                try {
                    checkGenerations()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Related titles: change check failed" }
                }
            }
        }
    }

    /** Announces every series when the triggers changed the tables since the last check. */
    private suspend fun checkGenerations() {
        val now = db.generation(NeiroTables.RelatedSection) to db.generation(NeiroTables.RelatedTitle)
        if (now == generations) return
        generations = now
        versions.values.forEach { version -> version.update { it + 1 } }
    }

    /**
     * Emits at once, each time [mangaId]'s stored titles are replaced or its sections dropped, and when the triggers
     * took rows of any series.
     */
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
        val rows = db.query(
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
            mangaId,
            keyword.orEmpty(),
        ) {
            // An empty section is one row without a title
            if (getLong(0) != null) mangaMapper(this) else null
        }
        return rows.takeIf { it.isNotEmpty() }?.filterNotNull()
    }

    /**
     * The stored section, or else fetched and stored: the source's own list from the callback of the update that just
     * ran or by asking the source, or page 1 of the source's search for [keyword]. Waits for a fetch of the same
     * section that is running and checks the store again once it's the source's turn, so it never sends a request of
     * its own behind another. Null when nothing can fetch the list now. Throws what the source throws.
     */
    suspend fun fetchIfMissing(source: Source, manga: Manga, keyword: String?): List<Manga>? =
        stored(manga.id, keyword) ?: shared(manga, keyword) {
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
        shared(manga, keyword) { lock(source.id).withLock { request(source, manga, keyword, afterUpdate) } }

    /**
     * The answer of [fetch], or of the one already running for the section. A waiter whose owner was cancelled asks
     * again; one whose owner failed gets its failure.
     */
    private suspend fun shared(manga: Manga, keyword: String?, fetch: suspend () -> List<Manga>?): List<Manga>? {
        val key = Section(manga.id, manga.source, manga.url, keyword.orEmpty())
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
        val kept = (listOf("") + keywords).distinct()
        // The sections' titles go with them
        val dropped = db.execute(
            "DELETE FROM neiro_related_section WHERE manga_id = ? AND keyword NOT IN (${kept.joinToString { "?" }})",
            mangaId,
            *kept.toTypedArray(),
        )
        if (dropped > 0) version(mangaId).update { it + 1 }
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

    /**
     * Stores [titles] as [manga]'s section for [keyword] in place of the stored one, making entries of the titles that
     * aren't entries yet. Nothing is stored when [manga] is no longer the entry it was (deleted while the list was
     * fetched, its id maybe given to another), and the answer is then empty.
     */
    private suspend fun replace(manga: Manga, keyword: String?, titles: List<SManga>): List<Manga> {
        val network = titles
            .filter { it.url != manga.url }
            .distinctBy { it.url }
            .map { it.toDomainManga(manga.source) }
        val local = db.transaction {
            val present = db.queryOne(
                "SELECT 1 FROM manga WHERE id = ? AND source_id = ? AND remote_url = ?",
                manga.id,
                manga.source,
                manga.url,
            ) { } != null
            if (!present) return@transaction null
            // A title that's already an entry keeps what it has: a list has less than its own details
            val local = network.map { title ->
                mangaRepository.getMangaByUrlAndSourceId(title.url, title.source)
                    ?: mangaRepository.insertNetworkManga(listOf(title)).single()
            }
            db.execute(
                "DELETE FROM neiro_related_title WHERE manga_id = ? AND keyword = ?",
                manga.id,
                keyword.orEmpty(),
            )
            db.execute(
                """
                INSERT INTO neiro_related_section(manga_id, keyword, fetched_at, title_count)
                VALUES (?, ?, ?, ?)
                ON CONFLICT(manga_id, keyword) DO UPDATE SET
                    fetched_at = excluded.fetched_at,
                    title_count = excluded.title_count
                """.trimIndent(),
                manga.id,
                keyword.orEmpty(),
                Clock.System.now().toEpochMilliseconds(),
                local.size.toLong(),
            )
            local.forEachIndexed { position, related ->
                db.execute(
                    """
                    INSERT INTO neiro_related_title(manga_id, keyword, position, related_id, related_source, related_url)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    manga.id,
                    keyword.orEmpty(),
                    position.toLong(),
                    related.id,
                    related.source,
                    related.url,
                )
            }
            local
        } ?: return emptyList()
        version(manga.id).update { it + 1 }
        db.changed(NeiroTables.RelatedSection)
        return local
    }

    private fun lock(sourceId: Long): Mutex = synchronized(sourceLocks) { sourceLocks.getOrPut(sourceId) { Mutex() } }

    internal companion object {
        /**
         * A link's entry: its id, still holding the same title, so a link to an entry moved in place (a source
         * migrator) counts as gone. `t` is the link, `m` is `manga`.
         */
        const val SAME_TITLE =
            "m.id = t.related_id AND m.source_id = t.related_source AND m.remote_url = t.related_url"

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

    private data class Section(val mangaId: Long, val source: Long, val url: String, val keyword: String)

    private class Offered(val source: Long, val url: String, val related: suspend () -> List<SManga>)
}
