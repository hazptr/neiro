package neiro.migrators

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.data.Database

/**
 * The highest source migrator version each library entry went through, per extension package.
 *
 * Created here with `IF NOT EXISTS` instead of as a SQLDelight migration, and without foreign keys, like
 * `neiro.related.RelatedTitlesStore`; orphans are dropped when the store opens. Not in backups: restored entries are
 * offered again, which the API allows.
 */
@Inject
@SingleIn(AppScope::class)
class MigratorStore(
    private val driver: SqlDriver,
    private val database: Database,
) {

    private val ready = Mutex()

    @Volatile
    private var created = false

    private suspend fun ensureTable() {
        if (created) return
        ready.withLock {
            if (created) return
            exec(
                """
                CREATE TABLE IF NOT EXISTS neiro_source_migrator(
                    manga_id INTEGER NOT NULL,
                    extension TEXT NOT NULL,
                    version INTEGER NOT NULL,
                    PRIMARY KEY(manga_id, extension)
                )
                """.trimIndent(),
            )
            exec("DELETE FROM neiro_source_migrator WHERE manga_id NOT IN (SELECT id FROM manga)")
            created = true
        }
    }

    /** Versions by manga id for [extension]'s migrators. */
    suspend fun versions(extension: String): Map<Long, Int> {
        ensureTable()
        val rows = mutableMapOf<Long, Int>()
        driver.executeQuery(
            null,
            "SELECT manga_id, version FROM neiro_source_migrator WHERE extension = ?",
            { cursor ->
                while (cursor.next().value) rows[cursor.getLong(0)!!] = cursor.getLong(1)!!.toInt()
                QueryResult.Unit
            },
            1,
        ) { bindString(0, extension) }.await()
        return rows
    }

    /** Raises the version of [mangaIds] for [extension] to [version]; a higher one stays. */
    suspend fun advance(extension: String, mangaIds: Collection<Long>, version: Int) {
        ensureTable()
        database.transaction {
            mangaIds.forEach { id ->
                exec(
                    """
                    INSERT INTO neiro_source_migrator(manga_id, extension, version) VALUES (?, ?, ?)
                    ON CONFLICT(manga_id, extension) DO UPDATE SET version = max(version, excluded.version)
                    """.trimIndent(),
                    3,
                ) {
                    bindLong(0, id)
                    bindString(1, extension)
                    bindLong(2, version.toLong())
                }
            }
        }
    }

    /**
     * Moves entry rows to their url in [sourceId], as one transaction. Each goes through a placeholder url first, so
     * entries swapping urls don't clash on Mihon's unique (source, url) key.
     */
    suspend fun move(sourceId: Long, urls: Map<Long, String>) {
        if (urls.isEmpty()) return
        database.transaction {
            urls.keys.forEach { id ->
                exec("UPDATE manga SET remote_url = ? WHERE id = ?", 2) {
                    bindString(0, "neiro-migrating:$id")
                    bindLong(1, id)
                }
            }
            urls.forEach { (id, url) ->
                exec("UPDATE manga SET source_id = ?, remote_url = ? WHERE id = ?", 3) {
                    bindLong(0, sourceId)
                    bindString(1, url)
                    bindLong(2, id)
                }
            }
        }
        driver.notifyListeners("manga")
    }

    private suspend fun exec(
        sql: String,
        parameters: Int = 0,
        binders: (SqlPreparedStatement.() -> Unit)? = null,
    ): Long = driver.execute(null, sql, parameters, binders).await()
}
