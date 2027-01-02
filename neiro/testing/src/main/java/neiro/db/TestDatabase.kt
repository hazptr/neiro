package neiro.db

import android.content.Context
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteConcurrencyModel.MultipleReadersSingleWriter
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteConcurrencyModel.SingleReaderWriter
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteConfiguration
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteConnectionFactory
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteDatabaseType
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteDriver
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import mihon.data.database.DatabaseRepositoryImpl
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroSchema
import neiro.details.SeriesEditStore
import tachiyomi.data.Database
import tachiyomi.data.DatabaseBindings
import java.io.File

/**
 * Mihon's database as the app opens it: its driver, configuration and schema over the SQLite build the app ships,
 * with Neiro's setup in `onOpen` when [hooked]. [file] gives a WAL database with the app's four readers instead of an
 * in-memory one. [app] opens [file] through the app's own `DatabaseBindings.providesSqlDriver` instead, hook included.
 */
class TestDatabase private constructor(val driver: SqlDriver) : AutoCloseable {

    constructor(file: File? = null, hooked: Boolean = true) : this(driver(file, hooked))

    /** In memory; statements run on [dispatcher], with [kotlinx.coroutines.Dispatchers.Unconfined] on the caller's thread. */
    constructor(dispatcher: CoroutineDispatcher) :
        this(driver(null, hooked = true, inMemory = SingleReaderWriter { _, _ -> dispatcher }))

    val database: Database = DatabaseBindings.providesDatabase(driver)
    val db = NeiroDb(driver, database)
    val edits = SeriesEditStore(db, database)

    init {
        // The flag is per process: this database must not see an earlier one's
        NeiroSchema.opened = false
    }

    override fun close() = driver.close()

    /** Runs [sql] on the driver directly, without waiting for Neiro's setup, and says that series and chapters changed. */
    @IgnorableReturnValue
    suspend fun exec(sql: String, vararg args: Any?): Long = driver.execute(null, sql, args.size) {
        args.forEachIndexed { i, arg ->
            when (arg) {
                null -> bindString(i, null)
                is String -> bindString(i, arg)
                is Long -> bindLong(i, arg)
                is Int -> bindLong(i, arg.toLong())
                else -> error("Unsupported $arg")
            }
        }
    }.await().also { driver.notifyListeners("manga", "chapter") }

    /** Every row of [sql], each column read as text. */
    suspend fun rows(sql: String, columns: Int = 1): List<List<String?>> = driver.executeQuery(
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

    /** A category named [name] (default `C<id>`); [id] null lets SQLite pick it. */
    suspend fun category(id: Long?, name: String = "C$id") {
        exec(
            "INSERT INTO category(id, name, `order`, flags) SELECT ?, ?, coalesce(max(`order`), -1) + 1, 0 FROM category",
            id,
            name,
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

    companion object {

        /** The `TEMP` triggers of [neiro.data.db.NeiroTables], by name. */
        val APP_TRIGGERS = listOf(
            "neiro_category_lock__ref0",
            "neiro_category_parent__ref0",
            "neiro_category_parent__ref1",
            "neiro_home_page__ref0",
            "neiro_kept_chapter__ref0_delete",
            "neiro_kept_chapter__ref0_move",
            "neiro_related_section__ref0",
            "neiro_related_title__ref0",
            "neiro_related_title__ref1",
            "neiro_scan_series__ref0",
            "neiro_scan_tracker__ref0",
            "neiro_series_edit__ref0",
            "neiro_series_setting__ref0_delete",
            "neiro_series_setting__ref0_move",
            "neiro_series_work__ref0",
            "neiro_source_asked__ref0",
            "neiro_source_migrator__ref0",
            "neiro_title_match__ref0",
            "neiro_update_last__ref0",
            "neiro_update_result__ref0",
            "neiro_update_result__ref1",
        )

        /** `neiro_schema`'s rows for [neiro.data.db.NeiroTables], by name. */
        val APP_VERSIONS = listOf(
            listOf("neiro_category_lock", "1"),
            listOf("neiro_category_parent", "1"),
            listOf("neiro_download", "2"),
            listOf("neiro_home_page", "1"),
            listOf("neiro_kept_chapter", "2"),
            listOf("neiro_open_journal", "1"),
            listOf("neiro_read_series", "1"),
            listOf("neiro_read_sitting", "1"),
            listOf("neiro_related_section", "2"),
            listOf("neiro_related_title", "2"),
            listOf("neiro_scan_series", "1"),
            listOf("neiro_scan_tracker", "1"),
            listOf("neiro_series_edit", "1"),
            listOf("neiro_series_setting", "1"),
            listOf("neiro_series_work", "1"),
            listOf("neiro_source_asked", "1"),
            listOf("neiro_source_migrator", "1"),
            listOf("neiro_title_match", "1"),
            listOf("neiro_update_last", "1"),
            listOf("neiro_update_result", "1"),
            listOf("neiro_update_run", "1"),
        )

        /** The ones of [APP_TRIGGERS] on `manga`; the others are on `category` and Neiro's parent tables. */
        val APP_MANGA_TRIGGERS = APP_TRIGGERS.filter { !it.startsWith("neiro_category_parent") } -
            "neiro_category_lock__ref0" - "neiro_related_title__ref0" -
            "neiro_update_result__ref0"

        private fun driver(
            file: File?,
            hooked: Boolean,
            schema: SqlSchema<QueryResult.AsyncValue<Unit>> = Database.Schema,
            inMemory: SingleReaderWriter = SingleReaderWriter(),
        ) = AndroidxSqliteDriver(
            connectionFactory = object : AndroidxSqliteConnectionFactory {
                override val driver: SQLiteDriver = BundledSQLiteDriver()

                override fun createConnection(name: String): SQLiteConnection =
                    driver.open(name).apply { execSQL("PRAGMA busy_timeout = 3000") }
            },
            databaseType = file?.let { AndroidxSqliteDatabaseType.File(it.path) }
                ?: AndroidxSqliteDatabaseType.Memory,
            schema = schema,
            configuration = if (file != null) {
                AndroidxSqliteConfiguration(
                    isForeignKeyConstraintsEnabled = true,
                    concurrencyModel = MultipleReadersSingleWriter(isWal = true, walCount = 4),
                )
            } else {
                AndroidxSqliteConfiguration(isForeignKeyConstraintsEnabled = true, concurrencyModel = inMemory)
            },
            onOpen = { if (hooked) NeiroSchema.onOpen(this) },
        )

        /** [file] opened by the app's own driver binding, `onOpen` hook and [repository]'s migration state included. */
        fun app(file: File, repository: DatabaseRepositoryImpl): TestDatabase {
            val context = mockk<Context> {
                every { applicationContext } returns this
                every { getDatabasePath(any()) } returns file
                every { getSystemService(any<String>()) } returns null
                every { getSystemService(any<Class<*>>()) } returns null
            }
            return TestDatabase(DatabaseBindings.providesSqlDriver(context, repository))
        }

        /**
         * [file] at Mihon's schema version 22, before migration 22 rebuilt `manga` and `chapter`, opened without
         * migrating; with Neiro's setup in `onOpen` when [hooked]. A new [file] gets the schema the app had then.
         */
        fun mihon22(file: File, hooked: Boolean): TestDatabase {
            if (!file.exists()) dump("mihon-schema-22.sql", version = 22, file)
            return TestDatabase(driver(file, hooked, AtVersion(22)))
        }

        /** The library of 0.21.3.50 and Next 24 in a new [file], opened as it is: nothing migrated or set up. */
        fun next24(file: File): TestDatabase {
            dump("next-24.sql", version = 25, file)
            return TestDatabase(driver(file, hooked = false, AtVersion(25)))
        }

        /** The [file] of [mihon22] brought to Mihon's schema version 23 and set up by Neiro, as Next 19 left it. */
        fun mihon23(file: File): TestDatabase = TestDatabase(driver(file, hooked = true, UpTo(23)))

        /**
         * [file] opened with Neiro's hook by a schema one version past Mihon's, whose migration runs [statements], as a
         * future Mihon migration would.
         */
        fun migrated(file: File, statements: List<String>): TestDatabase =
            TestDatabase(driver(file, hooked = true, Migration(Database.Schema.version + 1, statements)))

        /** The dump [name] in a new [file]. Each statement ends its line with `;`, a trigger with a line `END;`. */
        private fun dump(name: String, version: Int, file: File) {
            val connection = BundledSQLiteDriver().open(file.path)
            var statement = StringBuilder()
            TestDatabase::class.java.getResource(name)!!.readText().trimEnd().lineSequence()
                .filterNot { it.startsWith("--") }
                .forEach { line ->
                    statement.appendLine(line)
                    val trigger = statement.startsWith("CREATE TRIGGER")
                    if (if (trigger) line == "END;" else line.endsWith(";")) {
                        connection.execSQL(statement.toString())
                        statement = StringBuilder()
                    }
                }
            check(statement.isBlank())
            connection.execSQL("PRAGMA user_version = $version")
            connection.close()
        }
    }

    /** A schema at [version] whose migration from any older one runs [statements]. */
    private class Migration(override val version: Long, private val statements: List<String>) :
        SqlSchema<QueryResult.AsyncValue<Unit>> {
        override fun create(driver: SqlDriver) = QueryResult.AsyncValue {}

        override fun migrate(driver: SqlDriver, oldVersion: Long, newVersion: Long, vararg callbacks: AfterVersion) =
            QueryResult.AsyncValue { statements.forEach { driver.execute(null, it, 0).await() } }
    }

    /** Mihon's own schema as it was at [version]. */
    private class UpTo(override val version: Long) : SqlSchema<QueryResult.AsyncValue<Unit>> by Database.Schema

    /** A schema already at [version]: opening a database at it neither creates nor migrates anything. */
    private class AtVersion(override val version: Long) : SqlSchema<QueryResult.AsyncValue<Unit>> {
        override fun create(driver: SqlDriver) = QueryResult.AsyncValue {}

        override fun migrate(driver: SqlDriver, oldVersion: Long, newVersion: Long, vararg callbacks: AfterVersion) =
            QueryResult.AsyncValue {}
    }
}
