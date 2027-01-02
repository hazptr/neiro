package neiro.db

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.toKotlinLocalDate
import mihon.data.database.DatabaseRepositoryImpl
import neiro.data.db.NeiroSchema
import neiro.db.TestDatabase.Companion.APP_MANGA_TRIGGERS
import neiro.db.TestDatabase.Companion.APP_TRIGGERS
import neiro.db.TestDatabase.Companion.APP_VERSIONS
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import tachiyomi.data.Database
import tachiyomi.data.track.TrackRepositoryImpl
import tachiyomi.domain.track.model.TrackDate
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Instant

/** The app's own database binding with Neiro's `onOpen` hook. */
class DatabaseBindingsTest {

    @TempDir
    lateinit var dir: File

    private val file get() = File(dir, "tachiyomi.db")
    private val repository = DatabaseRepositoryImpl(lazy { error("Not used") })
    private val opened = mutableListOf<TestDatabase>()

    private fun app() = TestDatabase.app(file, repository).also { opened += it }

    @AfterEach
    fun tearDown() = opened.forEach { it.close() }

    @Test
    fun `the app's driver sets Neiro's tables up when it opens`() = runTest {
        val t = app()
        t.column("SELECT count(*) FROM manga") shouldBe listOf("0")
        NeiroSchema.opened shouldBe true
        t.triggers() shouldBe APP_TRIGGERS
        t.fileTriggers().shouldBeEmpty()
        t.rows("SELECT name, version FROM neiro_schema WHERE name != 'neiro_schema' ORDER BY name", 2) shouldBe
            APP_VERSIONS
    }

    @Test
    fun `a failing setup still lets the app's driver open the database`() = runTest {
        TestDatabase(file, hooked = false).use {
            it.manga(1)
            // Not Neiro's: a trigger that makes every delete of a series fail
            it.exec("CREATE TRIGGER other_broken AFTER DELETE ON manga BEGIN DELETE FROM missing_table; END")
        }
        val t = app()
        t.column("SELECT count(*) FROM manga") shouldBe listOf("1")
        NeiroSchema.opened shouldBe false
        t.column("SELECT name FROM sqlite_master WHERE name LIKE 'neiro%'").shouldBeEmpty()
        t.manga(2)
        t.column("SELECT count(*) FROM manga") shouldBe listOf("2")
        repository.isMigrating.value shouldBe false
        assertThrows<IllegalStateException> { t.db.ready() }
    }

    @Test
    fun `ready leaves the setup to the hook once it ran`() = runTest {
        val t = app()
        t.column("SELECT 1")
        NeiroSchema.opened shouldBe true
        // Only another setup would bring it back
        t.exec("DROP TABLE neiro_schema")
        t.db.ready()
        t.db.execute("INSERT INTO neiro_source_migrator VALUES (1, 'e', 1)")
        t.column("SELECT name FROM sqlite_master WHERE name = 'neiro_schema'").shouldBeEmpty()
    }

    @Test
    fun `Mihon's migrations from an older schema end with Neiro's tables and triggers`() = runTest {
        TestDatabase.mihon22(file, hooked = false).use { it.seed22() }
        val migrating = mutableListOf<Boolean>()
        backgroundScope.launch(Dispatchers.Unconfined) { repository.isMigrating.collect { migrating += it } }

        val t = app()
        t.column("PRAGMA user_version") shouldBe listOf("${Database.Schema.version}")
        // Mihon's migration screen showed during the open, Neiro's setup included, and is gone
        migrating shouldBe listOf(false, true, false)
        NeiroSchema.opened shouldBe true
        // Migration 22 ran: it splits the genres
        t.column("SELECT remote_genre FROM manga WHERE id = 1") shouldBe listOf("""["Action","Drama"]""")
        t.rows("SELECT name, version FROM neiro_schema ORDER BY name", 2) shouldBe (
            listOf(
                listOf("neiro_schema", "${Database.Schema.version}"),
            ) + APP_VERSIONS
            ).sortedBy { it[0] }
        t.writerRows(
            "SELECT name FROM temp.sqlite_master WHERE type = 'trigger' AND tbl_name = 'manga' ORDER BY name",
        ) shouldBe APP_MANGA_TRIGGERS.map { listOf(it) }
        t.column("PRAGMA foreign_key_check").shouldBeEmpty()

        t.exec("INSERT INTO neiro_source_migrator VALUES (1, 'e', 1), (2, 'e', 1)")
        t.exec("DELETE FROM manga WHERE id = 1")
        t.column("SELECT manga_id FROM neiro_source_migrator") shouldBe listOf("2")
    }

    @Test
    fun `Neiro's tables come through a Mihon migration that rebuilds the series table`() = runTest {
        TestDatabase.mihon22(file, hooked = true).use {
            it.seed22()
            NeiroSchema.opened shouldBe true
            it.triggers() shouldBe APP_TRIGGERS
            it.exec("INSERT INTO neiro_source_migrator VALUES (1, 'e', 1), (2, 'e', 2)")
            // Left by a delete with the triggers gone, as after a migration that rebuilt the table
            it.exec("INSERT INTO neiro_source_migrator VALUES (99, 'e', 1)")
        }

        val t = app()
        t.column("PRAGMA user_version") shouldBe listOf("${Database.Schema.version}")
        NeiroSchema.opened shouldBe true
        t.column("PRAGMA foreign_key_check").shouldBeEmpty()
        t.triggers() shouldBe APP_TRIGGERS
        t.writerRows("SELECT tbl_name FROM temp.sqlite_master WHERE name = 'neiro_source_migrator__ref0'") shouldBe
            listOf(listOf("manga"))
        t.rows("SELECT manga_id, version FROM neiro_source_migrator ORDER BY manga_id", 2) shouldBe
            listOf(listOf("1", "1"), listOf("2", "2"))

        t.exec("DELETE FROM manga WHERE id = 1")
        t.column("SELECT manga_id FROM neiro_source_migrator") shouldBe listOf("2")
        t.column("SELECT count(*) FROM chapter") shouldBe listOf("1")
    }

    @Test
    fun `tracker dates and expected days become days, and Neiro's rows stay`() = runTest {
        val day = LocalDate.of(2026, 12, 20)
        val midnight = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        TestDatabase.mihon22(file, hooked = false).use { it.seed22() }
        TestDatabase.mihon23(file).use {
            it.column("PRAGMA user_version") shouldBe listOf("23")
            it.triggers() shouldBe APP_TRIGGERS
            it.exec("UPDATE manga SET state_chapter_next_update = $midnight WHERE id = 1")
            // AniList has days, Kitsu times
            listOf(2, 3).forEach { tracker ->
                it.exec(
                    "INSERT INTO manga_track VALUES " +
                        "($tracker, 1, $tracker, 7, '', 70, 'One', 1, 9, 1, 0, $midnight, NULL, 1)",
                )
            }
            it.exec("INSERT INTO neiro_source_migrator VALUES (1, 'e', 1), (2, 'e', 2)")
            it.exec("INSERT INTO neiro_series_setting VALUES (1, '/m/1', 'n', 'v')")
        }

        val t = app()
        t.column("PRAGMA user_version") shouldBe listOf("${Database.Schema.version}")
        NeiroSchema.opened shouldBe true
        t.column("PRAGMA foreign_key_check").shouldBeEmpty()
        t.triggers() shouldBe APP_TRIGGERS
        t.column("SELECT state_chapter_next_update FROM manga ORDER BY id") shouldBe listOf("${day.toEpochDay()}", null)
        TrackRepositoryImpl(t.database).getTracksByMangaId(1).map { it.trackerId to it.startDate } shouldBe listOf(
            2L to TrackDate.Day(day.toKotlinLocalDate()),
            3L to TrackDate.Moment(Instant.fromEpochMilliseconds(midnight)),
        )
        t.column("SELECT manga_id FROM neiro_source_migrator ORDER BY manga_id") shouldBe listOf("1", "2")
        t.column("SELECT value FROM neiro_series_setting") shouldBe listOf("v")
        t.exec("DELETE FROM manga WHERE id = 1")
        t.column("SELECT manga_id FROM neiro_source_migrator") shouldBe listOf("2")
        t.column("SELECT count(*) FROM manga_track") shouldBe listOf("0")
    }

    @Test
    fun `a library of 0_21_3_50 and Next 24 comes through whole`() = runTest {
        suspend fun TestDatabase.columns(table: String) =
            column("SELECT name FROM pragma_table_info('$table')").filterNotNull()

        suspend fun TestDatabase.values(table: String, columns: List<String>) =
            column("SELECT ${columns.joinToString(" || ', ' || ") { "quote(`$it`)" }} FROM $table ORDER BY 1")

        val before = TestDatabase.next24(file).use { old ->
            old.column("SELECT name FROM sqlite_master WHERE type = 'table'").filterNotNull().associateWith { table ->
                old.columns(table).let { it to old.values(table, it) }
            }
        }
        before.filterValues { (_, rows) -> rows.isEmpty() }.keys.shouldBeEmpty()

        val t = app()
        t.column("PRAGMA user_version") shouldBe listOf("${Database.Schema.version}")
        NeiroSchema.opened shouldBe true
        t.triggers() shouldBe APP_TRIGGERS
        t.column("PRAGMA foreign_key_check").shouldBeEmpty()
        before.minus("neiro_schema").forEach { (table, old) ->
            val (columns, rows) = old
            // Mihon's migration 25 renamed it
            val now = columns.map { if (it == "last_chapter_read") "last_read_chapter" else it }
            withClue(table) { t.values(table, now) shouldBe rows }
        }
        // What reads the links runs on new databases in its tests: this one's table is no other
        val table = "SELECT name, type, `notnull`, dflt_value, pk FROM pragma_table_info('manga_track')"
        t.rows(table, 5) shouldBe TestDatabase().use { it.rows(table, 5) }
        t.exec("DELETE FROM manga WHERE id = 1")
        t.column("SELECT manga_id FROM manga_track") shouldBe listOf("2")
        t.column("SELECT manga_id FROM neiro_scan_series") shouldBe listOf("2")
        t.column("SELECT manga_id FROM neiro_scan_tracker").shouldBeEmpty()
    }

    @Test
    fun `a Mihon migration renaming and dropping series columns opens with Neiro's tables set up`() = runTest {
        // As every start leaves it: set up and in use
        TestDatabase(file).use {
            listOf(1L, 2L).forEach { id -> it.manga(id) }
            it.exec("INSERT INTO neiro_source_migrator VALUES (1, 'e', 1), (2, 'e', 1)")
            it.exec("INSERT INTO neiro_series_setting VALUES (1, '/m/1', 'n', 'v')")
            it.triggers() shouldBe APP_TRIGGERS
        }

        val t = TestDatabase.migrated(file, RENAME_AND_DROP).also { opened += it }
        t.column("PRAGMA user_version") shouldBe listOf("${Database.Schema.version + 1}")
        t.column(
            "SELECT name FROM pragma_table_info('manga') WHERE name IN ('remote_url', 'remote_link', 'remote_banner')",
        ) shouldBe listOf("remote_link")
        NeiroSchema.opened shouldBe true
        // The series settings and kept chapters name remote_url: skipped, rows kept, until their ref follows the rename
        t.triggers() shouldBe
            APP_TRIGGERS.filter {
                !it.startsWith("neiro_series_setting") && !it.startsWith("neiro_kept_chapter")
            }
        t.column("SELECT url FROM neiro_series_setting") shouldBe listOf("/m/1")
        // The series the migration deleted took its rows at the setup after it
        t.column("SELECT manga_id FROM neiro_source_migrator") shouldBe listOf("1")
        t.exec("DELETE FROM manga WHERE id = 1")
        t.rows("SELECT * FROM neiro_source_migrator").shouldBeEmpty()
    }

    @Test
    fun `the same migration fails on a trigger kept in the database file`() = runTest {
        TestDatabase(file, hooked = false).use {
            it.manga(1)
            // As a build before TEMP triggers could leave it, once its table had gone
            it.exec("CREATE TABLE neiro_t_gone(manga_id INTEGER NOT NULL PRIMARY KEY)")
            it.exec(
                "CREATE TRIGGER neiro_t_gone__ref0 AFTER DELETE ON manga " +
                    "BEGIN DELETE FROM neiro_t_gone WHERE manga_id = OLD.id; END",
            )
            it.exec("DROP TABLE neiro_t_gone")
        }
        TestDatabase.migrated(file, RENAME_AND_DROP).use {
            assertThrows<Exception> { it.column("SELECT 1") }
        }
    }

    @Test
    fun `Mihon's statements that return rows never delete or update`() {
        // The driver runs them on a reader connection, which lacks the TEMP triggers; writes run on the writer
        val statements = File("../../data/src/main/sqldelight").walk().filter { it.extension == "sq" }
            .flatMap { file ->
                file.readLines().joinToString("\n") { it.substringBefore("--").trim() }.split(';')
                    .map { file.name to it }
            }
            .filter { (_, statement) -> Regex("""\bRETURNING\b""", RegexOption.IGNORE_CASE) in statement }
            .toList()
        statements.map { it.first }.toSet() shouldBe setOf("chapter.sq", "manga.sq")
        statements.forEach { (file, statement) ->
            val body = statement.lines().filter { it.isNotEmpty() }.dropWhile { it.endsWith(":") }.joinToString(" ")
            withClue("$file: $body") {
                body.startsWith("INSERT INTO ") shouldBe true
                Regex("""\b(DO UPDATE|REPLACE)\b""", RegexOption.IGNORE_CASE).containsMatchIn(body) shouldBe false
            }
        }
    }

    /** Two series with a chapter each, the first in the library with a read chapter, at schema version 22. */
    private suspend fun TestDatabase.seed22() {
        exec("INSERT INTO source VALUES (1, 'Source', 'en')")
        exec(
            """
            INSERT INTO manga(id, source_id, remote_url, remote_title, remote_genre, remote_status,
                remote_update_strategy, remote_memo, user_favorite_at, user_notes, user_reader_flags,
                user_chapter_flags, state_chapter_fetch_interval, state_initialized)
            VALUES (1, 1, '/m/1', 'One', 'Action, Drama', 0, 0, x'', 1, '', 0, 0, 0, 1),
                (2, 1, '/m/2', 'Two', NULL, 0, 0, x'', NULL, '', 0, 0, 0, 1)
            """.trimIndent(),
        )
        exec(
            """
            INSERT INTO chapter(id, manga_id, remote_url, remote_name, remote_scanlator, remote_chapter_number,
                remote_order, remote_memo, user_read, user_bookmark, user_last_page_read, state_date_fetch)
            VALUES (1, 1, '/c/1', 'Chapter 1', 'Group', 1.0, 0, x'', 1, 0, 0, 0),
                (2, 2, '/c/2', 'Chapter 1', NULL, 1.0, 0, x'', 0, 0, 0, 0)
            """.trimIndent(),
        )
        exec("INSERT INTO history VALUES (1, 1, 1, 1, 0)")
    }

    private companion object {
        /** Non-legacy `ALTER TABLE`s on `manga`, as a future Mihon migration may run them, and a deleted series. */
        val RENAME_AND_DROP = listOf(
            "DROP VIEW libraryView",
            "ALTER TABLE manga RENAME COLUMN remote_url TO remote_link",
            "ALTER TABLE manga DROP COLUMN remote_banner",
            "DELETE FROM manga WHERE id = 2",
        )
    }
}
