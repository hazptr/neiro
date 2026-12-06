package neiro.preview

import android.app.Application
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.metroGraph
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.Database
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Neiro's own tables for the preview members, next to Mihon's in the same database.
 *
 * Created here with `IF NOT EXISTS` instead of as a SQLDelight migration: Mihon numbers its migrations, and a Neiro one
 * would collide with the next Mihon adds. No foreign keys either, since a Mihon migration that rebuilds `manga` or
 * `chapter` would cascade-delete these rows; orphans are dropped when the store opens instead. The 0.21.3.11 and .12
 * pre-releases kept an older layout in other tables, dropped here.
 */
@Inject
@SingleIn(AppScope::class)
class PreviewMetaStore(
    private val driver: SqlDriver,
    private val database: Database,
) {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val ready = Mutex()

    @Volatile
    private var created = false

    /** Manga ids whose rows changed, so open screens re-read them. */
    private val changes = MutableSharedFlow<Long>(extraBufferCapacity = 64)

    private suspend fun ensureTables() {
        if (created) return
        ready.withLock {
            if (created) return
            exec("DROP TABLE IF EXISTS neiro_manga_preview")
            exec("DROP TABLE IF EXISTS neiro_chapter_preview")
            exec(
                """
                CREATE TABLE IF NOT EXISTS neiro_manga_meta(
                    manga_id INTEGER NOT NULL PRIMARY KEY,
                    meta TEXT
                )
                """.trimIndent(),
            )
            exec(
                """
                CREATE TABLE IF NOT EXISTS neiro_chapter_meta(
                    chapter_id INTEGER NOT NULL PRIMARY KEY,
                    manga_id INTEGER NOT NULL,
                    meta TEXT NOT NULL
                )
                """.trimIndent(),
            )
            exec("CREATE INDEX IF NOT EXISTS neiro_chapter_meta_manga ON neiro_chapter_meta(manga_id)")
            exec("DELETE FROM neiro_manga_meta WHERE manga_id NOT IN (SELECT id FROM manga)")
            exec("DELETE FROM neiro_chapter_meta WHERE chapter_id NOT IN (SELECT id FROM chapter)")
            created = true
        }
    }

    suspend fun mangaMeta(mangaId: Long): MangaMeta? {
        ensureTables()
        val raw = queryOne("SELECT meta FROM neiro_manga_meta WHERE manga_id = ?", mangaId) { getString(0) }
        return raw?.let(::decodeManga)
    }

    fun mangaMetaFlow(mangaId: Long): Flow<MangaMeta?> = changes
        // The first read starts once subscribed, so a change written meanwhile still triggers a re-read
        .onSubscription { emit(mangaId) }
        .filter { it == mangaId }
        .map { mangaMeta(mangaId) }

    /** Chapter facts by chapter id. */
    suspend fun chapterMetas(mangaId: Long): Map<Long, ChapterMeta> {
        ensureTables()
        val rows = mutableMapOf<Long, ChapterMeta>()
        driver.executeQuery(
            null,
            "SELECT chapter_id, meta FROM neiro_chapter_meta WHERE manga_id = ?",
            { cursor ->
                while (cursor.next().value) {
                    val meta = cursor.getString(1)?.let(::decodeChapter) ?: continue
                    rows[cursor.getLong(0)!!] = meta
                }
                QueryResult.Unit
            },
            1,
        ) { bindLong(0, mangaId) }.await()
        return rows
    }

    fun chapterMetasFlow(mangaId: Long): Flow<Map<Long, ChapterMeta>> = changes
        // The first read starts once subscribed, so a change written meanwhile still triggers a re-read
        .onSubscription { emit(mangaId) }
        .filter { it == mangaId }
        .map { chapterMetas(mangaId) }

    /** Stores [meta], or clears it for null. */
    suspend fun saveManga(mangaId: Long, meta: MangaMeta?) {
        ensureTables()
        exec(
            """
            INSERT INTO neiro_manga_meta(manga_id, meta) VALUES (?, ?)
            ON CONFLICT(manga_id) DO UPDATE SET meta = excluded.meta
            """.trimIndent(),
            2,
        ) {
            bindLong(0, mangaId)
            bindString(1, meta?.let { json.encodeToString(MangaMeta.serializer(), it) })
        }
        changes.tryEmit(mangaId)
    }

    /**
     * Replaces the chapter facts of [mangaId] with [metas], keyed by chapter URL. URLs not in Mihon's chapter table are
     * skipped; chapters without any facts get no row.
     */
    suspend fun replaceChapters(mangaId: Long, metas: Map<String, ChapterMeta>) {
        ensureTables()
        database.transaction {
            exec("DELETE FROM neiro_chapter_meta WHERE manga_id = ?", 1) { bindLong(0, mangaId) }
            metas.forEach { (url, meta) ->
                if (meta.isEmpty) return@forEach
                exec(
                    """
                    INSERT OR REPLACE INTO neiro_chapter_meta(chapter_id, manga_id, meta)
                    SELECT id, manga_id, ? FROM chapter WHERE manga_id = ? AND remote_url = ?
                    """.trimIndent(),
                    3,
                ) {
                    bindString(0, json.encodeToString(ChapterMeta.serializer(), meta))
                    bindLong(1, mangaId)
                    bindString(2, url)
                }
            }
        }
        changes.tryEmit(mangaId)
    }

    /** The manga id of [url] on [sourceId], for restoring a backup. */
    suspend fun mangaId(sourceId: Long, url: String): Long? = queryOne(
        "SELECT id FROM manga WHERE source_id = ? AND remote_url = ?",
        sourceId,
        url,
    ) { getLong(0) }

    /** Chapter URLs of [mangaId] by chapter id, for backups. */
    suspend fun chapterUrls(mangaId: Long): Map<Long, String> {
        val rows = mutableMapOf<Long, String>()
        driver.executeQuery(
            null,
            "SELECT id, remote_url FROM chapter WHERE manga_id = ?",
            { cursor ->
                while (cursor.next().value) rows[cursor.getLong(0)!!] = cursor.getString(1)!!
                QueryResult.Unit
            },
            1,
        ) { bindLong(0, mangaId) }.await()
        return rows
    }

    private fun decodeManga(raw: String): MangaMeta? = decode(raw) { json.decodeFromString(MangaMeta.serializer(), it) }

    private fun decodeChapter(raw: String): ChapterMeta? =
        decode(raw) { json.decodeFromString(ChapterMeta.serializer(), it) }

    private inline fun <T> decode(raw: String, block: (String) -> T): T? = try {
        block(raw)
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Unreadable preview metadata" }
        null
    }

    private suspend fun exec(
        sql: String,
        parameters: Int = 0,
        binders: (app.cash.sqldelight.db.SqlPreparedStatement.() -> Unit)? = null,
    ): Long = driver.execute(null, sql, parameters, binders).await()

    private suspend fun <T : Any> queryOne(
        sql: String,
        vararg args: Any,
        read: app.cash.sqldelight.db.SqlCursor.() -> T?,
    ): T? = driver.executeQuery(
        null,
        sql,
        { cursor -> QueryResult.Value(if (cursor.next().value) cursor.read() else null) },
        args.size,
    ) {
        args.forEachIndexed { index, arg ->
            when (arg) {
                is Long -> bindLong(index, arg)
                is String -> bindString(index, arg)
                else -> error("Unsupported argument $arg")
            }
        }
    }.await()

    companion object {
        /** For code Mihon calls without a context. */
        val instance: PreviewMetaStore by lazy { Injekt.get<Application>().metroGraph<PreviewGraph>().previewMetaStore }
    }
}

@ContributesTo(AppScope::class)
interface PreviewGraph {
    val previewMetaStore: PreviewMetaStore
    val previewSourceHooks: PreviewSourceHooks
    val sourceManager: SourceManager
}
