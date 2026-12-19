package neiro.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.cash.sqldelight.db.QueryResult
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteConcurrencyModel.MultipleReadersSingleWriter
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteConfiguration
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteConnectionFactory
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteDatabaseType
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteDriver
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroSchema
import tachiyomi.data.Database
import tachiyomi.data.DatabaseBindings
import java.io.File

/**
 * Mihon's database as the app opens it: its driver, configuration and schema over the SQLite build the app ships,
 * with Neiro's setup in `onOpen` when [hooked]. [file] gives a WAL database with the app's four readers instead of an
 * in-memory one.
 */
class TestDatabase(file: File? = null, hooked: Boolean = true) : AutoCloseable {

    val driver = AndroidxSqliteDriver(
        connectionFactory = object : AndroidxSqliteConnectionFactory {
            override val driver: SQLiteDriver = BundledSQLiteDriver()

            override fun createConnection(name: String): SQLiteConnection =
                driver.open(name).apply { execSQL("PRAGMA busy_timeout = 3000") }
        },
        databaseType = file?.let { AndroidxSqliteDatabaseType.File(it.path) } ?: AndroidxSqliteDatabaseType.Memory,
        schema = Database.Schema,
        configuration = if (file != null) {
            AndroidxSqliteConfiguration(
                isForeignKeyConstraintsEnabled = true,
                concurrencyModel = MultipleReadersSingleWriter(isWal = true, walCount = 4),
            )
        } else {
            AndroidxSqliteConfiguration(isForeignKeyConstraintsEnabled = true)
        },
        onOpen = { if (hooked) NeiroSchema.onOpen(this) },
    )
    val database: Database = DatabaseBindings.providesDatabase(driver)
    val db = NeiroDb(driver, database)

    init {
        // The flag is per process: this database must not see an earlier one's
        NeiroSchema.opened = false
    }

    override fun close() = driver.close()

    /** Runs [sql] on the driver directly, without waiting for Neiro's setup. */
    suspend fun exec(sql: String, vararg args: Any?): Long =
        driver.execute(null, sql, args.size) {
            args.forEachIndexed { i, arg ->
                when (arg) {
                    null -> bindString(i, null)
                    is String -> bindString(i, arg)
                    is Long -> bindLong(i, arg)
                    is Int -> bindLong(i, arg.toLong())
                    else -> error("Unsupported $arg")
                }
            }
        }.await()

    /** Every row of [sql], each column read as text. */
    suspend fun rows(sql: String, columns: Int = 1): List<List<String?>> =
        driver.executeQuery(
            null,
            sql,
            { cursor ->
                val rows = mutableListOf<List<String?>>()
                while (cursor.next().value) rows += (0..<columns).map { cursor.getString(it) }
                QueryResult.Value(rows)
            },
            0,
        ).await()

    /** The first column of every row of [sql]. */
    suspend fun column(sql: String): List<String?> = rows(sql).map { it[0] }

    /** Every row of [sql] on the writer, the one connection that has the `TEMP` triggers, each column read as text. */
    suspend fun writerRows(sql: String, columns: Int = 1): List<List<String?>> =
        database.transactionWithResult { rows(sql, columns) }

    /** Names of the `neiro_%` triggers on the writer. */
    suspend fun triggers(): List<String?> =
        writerRows("SELECT name FROM temp.sqlite_master WHERE type = 'trigger' AND name LIKE 'neiro%' ORDER BY name")
            .map { it[0] }

    /** Names of the `neiro_%` triggers kept in the database file. */
    suspend fun fileTriggers(): List<String?> =
        column("SELECT name FROM main.sqlite_master WHERE type = 'trigger' AND name LIKE 'neiro%' ORDER BY name")

    /** Drops the marker of a complete setup, as a failed setup or a build without the triggers leaves it. */
    suspend fun uncover() = exec("DELETE FROM neiro_schema WHERE name = 'neiro_schema'")

    suspend fun schemaVersion(): String? = column("PRAGMA schema_version").single()

    /** A series in source 1 (or [source]); [id] null lets SQLite pick it. */
    suspend fun manga(id: Long?, url: String = "/m/$id", source: Long = 1, favorite: Boolean = false) {
        exec(
            """
            INSERT INTO manga(id, source_id, remote_url, remote_title, remote_status, remote_update_strategy,
                remote_memo, remote_alt_titles, remote_external_links, remote_extra_info, remote_trackers, remote_stats,
                user_favorite_at, user_notes, user_reader_flags, user_chapter_flags, state_chapter_fetch_interval,
                state_initialized)
            VALUES (?, ?, ?, 'Title', 0, 0, x'', '[]', '[]', '[]', '{}', '{}', ?, '', 0, 0, 0, 1)
            """.trimIndent(),
            id,
            source,
            url,
            if (favorite) 1L else null,
        )
    }

    suspend fun chapter(id: Long, mangaId: Long) {
        exec(
            """
            INSERT INTO chapter(id, manga_id, remote_url, remote_name, remote_scanlators, remote_order, remote_memo,
                remote_content_access, remote_stats, remote_has_music, user_read, user_bookmark, user_last_page_read,
                state_date_fetch)
            VALUES (?, ?, ?, 'Chapter', '[]', 0, x'', 0, '{}', 0, 0, 0, 0, 0)
            """.trimIndent(),
            id,
            mangaId,
            "/c/$id",
        )
    }
}
