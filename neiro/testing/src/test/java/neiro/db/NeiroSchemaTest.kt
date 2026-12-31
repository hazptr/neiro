package neiro.db

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZoneContext
import neiro.data.db.NeiroSchema
import neiro.data.db.NeiroTable
import neiro.data.db.NeiroTables
import neiro.data.db.NewVersion
import neiro.data.db.Ref
import neiro.db.TestDatabase.Companion.APP_TRIGGERS
import neiro.db.TestDatabase.Companion.APP_VERSIONS
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import tachiyomi.data.Database
import tachiyomi.data.manga.MangaRepositoryImpl
import java.io.File

class NeiroSchemaTest {

    private val opened = mutableListOf<TestDatabase>()

    private fun open(file: File? = null, hooked: Boolean = true) = TestDatabase(file, hooked).also { opened += it }

    @AfterEach
    fun tearDown() = opened.forEach { it.close() }

    // A series' rows, a chapter's rows, a child of the series' rows and rows keyed by the series' source and url
    private val series =
        table("neiro_t_series", "manga_id INTEGER NOT NULL, k TEXT NOT NULL, PRIMARY KEY(manga_id, k)") {
            listOf(Ref.Manga("manga_id"))
        }
    private val chapter = table(
        "neiro_t_chapter",
        "chapter_id INTEGER, v TEXT",
        indexes = listOf("CREATE INDEX IF NOT EXISTS neiro_t_chapter_chapter ON neiro_t_chapter(chapter_id)"),
    ) { listOf(Ref.Chapter("chapter_id")) }
    private val child = table(
        "neiro_t_child",
        "manga_id INTEGER NOT NULL, k TEXT NOT NULL, related_id INTEGER NOT NULL, PRIMARY KEY(k, manga_id, related_id)",
        indexes = listOf("CREATE INDEX IF NOT EXISTS neiro_t_child_related ON neiro_t_child(related_id)"),
    ) { listOf(Ref.Manga("related_id"), Ref.Parent(series, listOf("manga_id", "k"))) }
    private val keyed = table(
        "neiro_t_keyed",
        "source_id INTEGER NOT NULL, url TEXT NOT NULL, name TEXT NOT NULL, PRIMARY KEY(source_id, url, name)",
    ) { listOf(Ref.MangaKey("source_id", "url")) }
    private val schema = schemaOf(listOf(series, chapter, child, keyed))

    /** The app's tables plus [tables]: a setup drops the triggers of every table it doesn't declare. */
    private fun schemaOf(tables: List<NeiroTable>) = NeiroSchema(NeiroTables.all + tables)

    private fun table(
        name: String,
        columns: String,
        version: Int = 1,
        onNewVersion: NewVersion = NewVersion.Recreate,
        indexes: List<String> = emptyList(),
        refs: () -> List<Ref>,
    ) = NeiroTable(
        name,
        version,
        "CREATE TABLE IF NOT EXISTS $name($columns)",
        indexes = indexes,
        refs = refs(),
        onNewVersion = onNewVersion,
    )

    @Test
    fun `the database opens with Neiro's tables, their triggers and versions`() = runTest {
        val t = open()
        t.column("SELECT count(*) FROM neiro_source_migrator") shouldBe listOf("0")
        t.triggers() shouldBe APP_TRIGGERS
        // TEMP: on the writer only, never in the file where Mihon's migrations would meet them
        t.fileTriggers().shouldBeEmpty()
        t.rows("SELECT name, version FROM neiro_schema ORDER BY name", 2) shouldBe (
            listOf(
                listOf("neiro_schema", "${Database.Schema.version}"),
            ) + APP_VERSIONS
            ).sortedBy { it[0] }
        NeiroTables.all.map { it.name } shouldBe listOf(
            "neiro_source_migrator",
            "neiro_series_setting",
            "neiro_series_edit",
            "neiro_related_section",
            "neiro_related_title",
            "neiro_kept_chapter",
            "neiro_open_journal",
            "neiro_category_parent",
            "neiro_category_lock",
            "neiro_update_run",
            "neiro_update_result",
            "neiro_update_last",
            "neiro_source_asked",
            "neiro_title_match",
            "neiro_scan_series",
            "neiro_scan_tracker",
            "neiro_home_page",
            "neiro_read_series",
            "neiro_read_sitting",
            "neiro_download",
        )
    }

    @Test
    fun `setup again changes nothing`() = runTest {
        val t = open()
        t.manga(1)
        t.exec("INSERT INTO neiro_source_migrator VALUES (1, 'e', 1)")
        suspend fun state() = listOf("SELECT total_changes()", "PRAGMA schema_version", "PRAGMA temp.schema_version")
            .map { t.writerRows(it).single()[0] }
        val opened = state()
        NeiroSchema.app.setup(t.driver)
        // No row written, no table, index or trigger made again
        state() shouldBe opened
        schema.setup(t.driver)
        val before = state()
        schema.setup(t.driver)
        schema.setup(t.driver)
        state() shouldBe before
    }

    @Test
    fun `concurrent first use sets the tables up before any statement runs`(@TempDir dir: File) = runTest {
        val t = open(File(dir, "tachiyomi.db"), hooked = false)
        t.manga(1)
        t.triggers().shouldBeEmpty()
        val counts = withContext(Dispatchers.Default) {
            (1..32).map { i ->
                async {
                    if (i % 2 == 0) {
                        t.db.execute("INSERT OR IGNORE INTO neiro_source_migrator VALUES (1, ?, 1)", "e$i")
                    }
                    t.db.queryOne("SELECT count(*) FROM neiro_source_migrator") { getLong(0)!! }
                }
            }.awaitAll()
        }
        counts.all { it != null } shouldBe true
        t.triggers() shouldBe APP_TRIGGERS
        t.column("SELECT count(*) FROM neiro_source_migrator") shouldBe listOf("16")
        t.exec("DELETE FROM manga WHERE id = 1")
        t.column("SELECT count(*) FROM neiro_source_migrator") shouldBe listOf("0")
    }

    @Test
    fun `a declaration with a foreign key is refused`() {
        assertThrows<IllegalArgumentException> {
            NeiroTable("neiro_t_fk", 1, "CREATE TABLE IF NOT EXISTS neiro_t_fk(id INTEGER REFERENCES manga(id))")
        }
        assertThrows<IllegalArgumentException> { NeiroTable("other", 1, "CREATE TABLE IF NOT EXISTS other(id)") }
        assertThrows<IllegalArgumentException> { NeiroTable("neiro_t", 1, "CREATE TABLE neiro_t(id)") }
        // A parent has to come before its children
        assertThrows<IllegalArgumentException> { NeiroSchema(listOf(child, series)) }
        // A MangaKey move replaces a clashing row without the delete triggers, so a keyed table can't be a parent
        val keyedChild = table(
            "neiro_t_keyed_child",
            "source_id INTEGER NOT NULL, url TEXT NOT NULL, name TEXT NOT NULL, PRIMARY KEY(source_id, url, name)",
        ) { listOf(Ref.Parent(keyed, listOf("source_id", "url", "name"))) }
        assertThrows<IllegalArgumentException> { NeiroSchema(listOf(keyed, keyedChild)) }
        // Nor one that replaces on a conflict
        val replacing = table("neiro_t_replacing", "id INTEGER NOT NULL PRIMARY KEY ON CONFLICT REPLACE") {
            listOf(Ref.Manga("id"))
        }
        val replacingChild = table("neiro_t_replacing_child", "id INTEGER NOT NULL PRIMARY KEY") {
            listOf(Ref.Parent(replacing, listOf("id")))
        }
        assertThrows<IllegalArgumentException> { NeiroSchema(listOf(replacing, replacingChild)) }
        assertThrows<IllegalArgumentException> { NeiroSchema(listOf(table("neiro_generation", "id") { emptyList() })) }
        assertThrows<IllegalArgumentException> { NeiroSchema(emptyList(), legacy = listOf("old_table")) }
        assertThrows<IllegalArgumentException> {
            NeiroSchema(emptyList(), legacy = listOf("neiro_x; DROP TABLE manga"))
        }
    }

    @Test
    fun `a ref needs a key or index starting with its columns, and indexes stay on their own table`() {
        fun declare(columns: String, vararg indexes: String) =
            table("neiro_t_ix", columns, indexes = indexes.toList()) { listOf(Ref.MangaKey("source_id", "url")) }
        assertThrows<IllegalArgumentException> { declare("source_id INTEGER, url TEXT") }
        assertThrows<IllegalArgumentException> { declare("source_id INTEGER, url TEXT, PRIMARY KEY(url, name)") }
        assertThrows<IllegalArgumentException> {
            declare("source_id, url", "CREATE INDEX IF NOT EXISTS neiro_t_ix_u ON neiro_t_ix(source_id, url) WHERE url")
        }
        assertThrows<IllegalArgumentException> {
            declare("source_id, url", "CREATE INDEX IF NOT EXISTS neiro_t_ix_u ON manga(source_id, url)")
        }
        assertThrows<IllegalArgumentException> {
            declare("source_id, url", "CREATE INDEX IF NOT EXISTS other_u ON neiro_t_ix(source_id, url)")
        }
        declare("source_id INTEGER, url TEXT, name TEXT, PRIMARY KEY(url, source_id, name)")
        declare(
            "source_id, url",
            "CREATE UNIQUE INDEX IF NOT EXISTS neiro_t_ix_u ON neiro_t_ix(url COLLATE NOCASE, source_id)",
        )
        table("neiro_t_ix", "manga_id INTEGER NOT NULL PRIMARY KEY, v TEXT") { listOf(Ref.Manga("manga_id")) }
        assertThrows<IllegalArgumentException> {
            table("neiro_t_ix", "v TEXT PRIMARY KEY, manga_id INTEGER") { listOf(Ref.Manga("manga_id")) }
        }
    }

    @Test
    fun `the trigger deletes and updates use a key, never a scan of the Neiro table`() = runTest {
        val t = open()
        schema.setup(t.driver)
        val bodies = t.writerRows("SELECT sql FROM temp.sqlite_master WHERE type = 'trigger' AND name LIKE 'neiro%'")
            .flatMap {
                Regex("""BEGIN (.*); END""").find(it[0]!!)!!.groupValues[1]
                    .replace(Regex("""\b(OLD|NEW)\.\w+"""), "?")
                    .split("; ")
            }
        // Each trigger counts the change, then makes it
        bodies.size shouldBe 52
        bodies.forEach { body ->
            val plan = t.rows("EXPLAIN QUERY PLAN $body", 4).map { it[3] }
            plan.filter { it!!.startsWith("SCAN neiro_") } shouldBe emptyList()
            plan.any { it!!.startsWith("SEARCH neiro_") } shouldBe true
        }
    }

    @Test
    fun `a parent table is never written with REPLACE`() {
        val parent = table("neiro_t_parent", "manga_id INTEGER NOT NULL PRIMARY KEY, v TEXT") {
            listOf(Ref.Manga("manga_id"))
        }
        val kid = table("neiro_t_kid", "manga_id INTEGER NOT NULL PRIMARY KEY") {
            listOf(Ref.Parent(parent, listOf("manga_id")))
        }
        val schema = NeiroSchema(listOf(parent, kid))
        schema.parents shouldBe setOf("neiro_t_parent")
        listOf(
            "INSERT OR REPLACE INTO neiro_t_parent VALUES (1, 'a')",
            "replace into main.neiro_t_parent VALUES (1, 'a')",
            "UPDATE OR REPLACE neiro_t_parent SET manga_id = 2",
        ).forEach { sql -> assertThrows<IllegalArgumentException> { schema.requireNoReplace(sql) } }
        schema.requireNoReplace(
            "INSERT INTO neiro_t_parent VALUES (1, 'a') ON CONFLICT(manga_id) DO UPDATE SET v = excluded.v",
        )
        schema.requireNoReplace("INSERT OR REPLACE INTO neiro_t_kid VALUES (1)")
        // Neiro's own tables: the related titles' sections and the library updates are parents
        NeiroSchema.app.parents shouldBe setOf("neiro_related_section", "neiro_update_run")
        assertThrows<IllegalArgumentException> {
            NeiroSchema.app.requireNoReplace("INSERT OR REPLACE INTO neiro_related_section VALUES (1, '', 0, 0)")
        }
    }

    @Test
    fun `the triggers count the changes they make to a table, and only those`() = runTest {
        val t = open()
        schema.setup(t.driver)
        suspend fun generations() = listOf(series, chapter, child, keyed).map { t.db.generation(it) }
        listOf(1L, 2L, 3L).forEach { t.manga(it) }
        t.chapter(10, 1)
        t.exec("INSERT INTO neiro_t_series VALUES (1, 'a')")
        t.exec("INSERT INTO neiro_t_child VALUES (1, 'a', 2)")
        t.exec("INSERT INTO neiro_t_keyed VALUES (1, '/m/1', 'n')")
        generations() shouldBe listOf(0L, 0L, 0L, 0L)

        // Series without rows, other columns, a move of a series without keyed rows
        t.exec("DELETE FROM manga WHERE id = 3")
        t.exec("UPDATE manga SET remote_title = 'Renamed'")
        t.exec("UPDATE manga SET remote_url = '/m/x' WHERE id = 2")
        generations() shouldBe listOf(0L, 0L, 0L, 0L)

        t.exec("UPDATE manga SET remote_url = '/m/y' WHERE id = 1")
        generations() shouldBe listOf(0L, 0L, 0L, 1L)
        // The series' delete reaches its own rows, its chapter's and, through the parent, the child's
        t.exec("DELETE FROM manga WHERE id = 1")
        generations() shouldBe listOf(1L, 0L, 1L, 2L)
        t.column("SELECT count(*) FROM neiro_t_child") shouldBe listOf("0")
    }

    @Test
    fun `a missing ref column skips the table`() = runTest {
        val t = open()
        t.exec("CREATE TABLE neiro_t_chapter(other INTEGER)")
        schemaOf(listOf(series, chapter, child, keyed)).setup(t.driver)
        t.triggers() shouldBe (
            APP_TRIGGERS + listOf(
                "neiro_t_child__ref0",
                "neiro_t_child__ref1",
                "neiro_t_keyed__ref0_delete",
                "neiro_t_keyed__ref0_move",
                "neiro_t_series__ref0",
            )
            ).sorted()
        // No marker of a complete setup: the skipped table had no triggers, so the next setup sweeps
        t.column("SELECT name FROM neiro_schema ORDER BY name") shouldBe
            listOf(
                "neiro_category_lock",
                "neiro_category_parent",
                "neiro_download",
                "neiro_home_page",
                "neiro_kept_chapter",
                "neiro_open_journal",
                "neiro_read_series",
                "neiro_read_sitting",
                "neiro_related_section",
                "neiro_related_title",
                "neiro_scan_series",
                "neiro_scan_tracker",
                "neiro_series_edit",
                "neiro_series_setting",
                "neiro_source_asked",
                "neiro_source_migrator",
                "neiro_t_child",
                "neiro_t_keyed",
                "neiro_t_series",
                "neiro_title_match",
                "neiro_update_last",
                "neiro_update_result",
                "neiro_update_run",
            )
        // The skipped table stays as it was
        t.column("SELECT name FROM pragma_table_info('neiro_t_chapter')") shouldBe listOf("other")
    }

    @Test
    fun `legacy tables, triggers in the file and triggers no declaration makes are dropped`() = runTest {
        val t = open()
        t.exec("CREATE TABLE neiro_t_old(manga_id INTEGER)")
        t.exec("CREATE TRIGGER neiro_t_old__ref0 AFTER DELETE ON manga BEGIN DELETE FROM neiro_t_old; END")
        t.exec("CREATE TEMP TRIGGER neiro_stray AFTER INSERT ON main.manga BEGIN SELECT 1; END")
        // As earlier builds made it, in the file
        t.exec(
            "CREATE TRIGGER neiro_source_migrator__ref0 AFTER DELETE ON manga " +
                "BEGIN DELETE FROM neiro_source_migrator WHERE manga_id = OLD.id; END",
        )
        // A trigger whose text no longer matches its declaration is made again
        t.exec("DROP TRIGGER temp.neiro_source_migrator__ref0")
        t.exec("CREATE TEMP TRIGGER neiro_source_migrator__ref0 AFTER DELETE ON main.manga BEGIN SELECT 1; END")
        NeiroSchema(NeiroTables.all, legacy = listOf("neiro_t_old")).setup(t.driver)
        t.column("SELECT name FROM sqlite_master WHERE name = 'neiro_t_old'").shouldBeEmpty()
        t.fileTriggers().shouldBeEmpty()
        t.triggers() shouldBe APP_TRIGGERS
        t.manga(1)
        t.exec("INSERT INTO neiro_source_migrator VALUES (1, 'e', 1)")
        t.exec("DELETE FROM manga WHERE id = 1")
        t.column("SELECT count(*) FROM neiro_source_migrator") shouldBe listOf("0")
    }

    @Test
    fun `rows go with their series, chapter, parent and key`() = runTest {
        val t = open()
        schema.setup(t.driver)
        listOf(1L, 2L, 3L).forEach { t.manga(it) }
        t.chapter(10, 1)
        t.chapter(20, 2)
        t.exec("INSERT INTO neiro_t_series VALUES (1, 'a'), (2, 'a'), (3, 'a')")
        t.exec("INSERT INTO neiro_t_chapter VALUES (10, 'x'), (20, 'y')")
        t.exec("INSERT INTO neiro_t_child VALUES (1, 'a', 2), (2, 'a', 3), (3, 'a', 1)")
        t.exec("INSERT INTO neiro_t_keyed VALUES (1, '/m/1', 'n'), (1, '/m/2', 'n')")

        t.exec("DELETE FROM chapter WHERE id = 20")
        t.column("SELECT v FROM neiro_t_chapter") shouldBe listOf("x")

        // The series' chapters go by Mihon's cascade, and their rows with them
        t.exec("DELETE FROM manga WHERE id = 1")
        t.column("SELECT manga_id FROM neiro_t_series ORDER BY manga_id") shouldBe listOf("2", "3")
        t.rows("SELECT * FROM neiro_t_chapter").shouldBeEmpty()
        // Its section's titles go through the parent, the links pointing at it through their own ref
        t.rows("SELECT manga_id, related_id FROM neiro_t_child", 2) shouldBe listOf(listOf("2", "3"))
        t.column("SELECT url FROM neiro_t_keyed") shouldBe listOf("/m/2")
        t.column("PRAGMA foreign_key_check").shouldBeEmpty()
    }

    @Test
    fun `Clear database takes the rows of the series it removes`() = runTest {
        val t = open()
        schema.setup(t.driver)
        t.manga(1, favorite = true)
        t.manga(2)
        t.manga(3, source = 2)
        t.exec("INSERT INTO neiro_t_series VALUES (1, 'a'), (2, 'a'), (3, 'a')")
        t.exec("INSERT INTO neiro_t_keyed VALUES (1, '/m/1', 'n'), (1, '/m/2', 'n'), (2, '/m/3', 'n')")
        t.exec("INSERT INTO neiro_source_migrator VALUES (1, 'e', 1), (2, 'e', 1)")

        MangaRepositoryImpl(
            t.database,
            TimeZoneContext.System,
            t.edits,
        ).deleteNonLibraryManga(listOf(1L), keepReadManga = false)

        t.column("SELECT manga_id FROM neiro_t_series ORDER BY manga_id") shouldBe listOf("1", "3")
        t.column("SELECT url FROM neiro_t_keyed ORDER BY url") shouldBe listOf("/m/1", "/m/3")
        t.column("SELECT manga_id FROM neiro_source_migrator") shouldBe listOf("1")
    }

    @Test
    fun `a reused id doesn't inherit the rows of the series that had it`() = runTest {
        val t = open()
        schema.setup(t.driver)
        t.manga(1, favorite = true)
        t.manga(2, favorite = true)
        t.manga(3)
        t.exec("INSERT INTO neiro_t_series VALUES (3, 'a')")
        t.exec("INSERT INTO neiro_source_migrator VALUES (3, 'e', 4)")

        MangaRepositoryImpl(
            t.database,
            TimeZoneContext.System,
            t.edits,
        ).deleteNonLibraryManga(listOf(1L), keepReadManga = false)
        t.manga(null, url = "/m/new")

        t.column("SELECT id FROM manga WHERE remote_url = '/m/new'") shouldBe listOf("3")
        t.rows("SELECT * FROM neiro_t_series").shouldBeEmpty()
        t.rows("SELECT * FROM neiro_source_migrator").shouldBeEmpty()
    }

    @Test
    fun `category rows go with either category, and a reused id inherits nothing`() = runTest {
        val t = open()
        schema.setup(t.driver)
        listOf(1L, 2L, 3L, 4L, 5L).forEach { t.category(it) }
        t.exec("INSERT INTO neiro_category_parent VALUES (2, 1), (3, 1), (5, 4)")

        // A deleted parent's children are top-level again, a deleted child's row goes
        t.exec("DELETE FROM category WHERE id = 1")
        t.exec("DELETE FROM category WHERE id = 5")
        t.rows("SELECT * FROM neiro_category_parent").shouldBeEmpty()

        t.exec("INSERT INTO neiro_category_parent VALUES (3, 4)")
        t.exec("DELETE FROM category WHERE id = 4")
        t.category(null, name = "New")
        t.column("SELECT id FROM category WHERE name = 'New'") shouldBe listOf("4")
        t.rows("SELECT * FROM neiro_category_parent").shouldBeEmpty()
        t.column("PRAGMA foreign_key_check").shouldBeEmpty()
    }

    @Test
    fun `setup deletes category rows pointing at nothing`() = runTest {
        val t = open()
        schema.setup(t.driver)
        t.category(1)
        t.category(2)
        t.exec("INSERT INTO neiro_category_parent VALUES (2, 1), (3, 1), (1, 9)")

        t.uncover()
        schema.setup(t.driver)

        t.rows("SELECT category_id, parent_id FROM neiro_category_parent", 2) shouldBe listOf(listOf("2", "1"))
    }

    @Test
    fun `keyed rows follow their series to a new source and url`() = runTest {
        val t = open()
        schema.setup(t.driver)
        t.manga(1)
        t.manga(2)
        t.exec("INSERT INTO neiro_t_keyed VALUES (1, '/m/1', 'a'), (1, '/m/1', 'b'), (1, '/m/2', 'a')")
        // A stale row already at the target key gives way
        t.exec("INSERT INTO neiro_t_keyed VALUES (5, '/n/2', 'a')")

        // A source migrator's move: both through a placeholder url first, so the swap doesn't clash
        t.exec("UPDATE manga SET remote_url = 'neiro-migrating:' || id")
        t.exec("UPDATE manga SET source_id = 5, remote_url = '/n/2' WHERE id = 1")
        t.exec("UPDATE manga SET source_id = 5, remote_url = '/n/1' WHERE id = 2")

        t.rows("SELECT source_id, url, name FROM neiro_t_keyed ORDER BY url, name", 3) shouldBe listOf(
            listOf("5", "/n/1", "a"),
            listOf("5", "/n/2", "a"),
            listOf("5", "/n/2", "b"),
        )
        // Updates of other columns leave them alone
        t.exec("UPDATE manga SET remote_title = 'Renamed'")
        t.column("SELECT count(*) FROM neiro_t_keyed") shouldBe listOf("3")
    }

    @Test
    fun `a rebuild like Mihon's migrations drops the triggers, setup brings them back and sweeps`() = runTest {
        val t = open()
        schema.setup(t.driver)
        listOf(1L, 2L).forEach { t.manga(it) }
        t.chapter(10, 1)
        t.exec("INSERT INTO neiro_t_series VALUES (1, 'a'), (2, 'a')")
        t.exec("INSERT INTO neiro_t_chapter VALUES (10, 'x')")
        val triggers = t.triggers()

        // Migrations 19 and 22, with the driver's foreign keys off
        t.exec("PRAGMA foreign_keys = OFF")
        listOf("manga", "chapter").forEach { name ->
            val create = t.column("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = '$name'").single()!!
            t.exec("PRAGMA legacy_alter_table = 1")
            t.exec("ALTER TABLE $name RENAME TO ${name}_temp")
            t.exec(create)
            t.exec("INSERT INTO $name SELECT * FROM ${name}_temp")
            t.exec("DROP TABLE ${name}_temp")
            t.exec("PRAGMA legacy_alter_table = 0")
        }
        // Only the ones on Neiro's own tables and on categories are left
        t.triggers() shouldBe listOf(
            "neiro_category_lock__ref0",
            "neiro_category_parent__ref0",
            "neiro_category_parent__ref1",
            "neiro_related_title__ref0",
            "neiro_t_child__ref1",
            "neiro_update_result__ref0",
        )
        // A migration deleting series leaves their rows, and the driver's check stays clean
        t.exec("DELETE FROM manga WHERE id = 2")
        t.exec("PRAGMA user_version = ${Database.Schema.version + 1}")
        t.exec("PRAGMA foreign_keys = ON")
        t.column("PRAGMA foreign_key_check").shouldBeEmpty()
        t.column("SELECT manga_id FROM neiro_t_series ORDER BY manga_id") shouldBe listOf("1", "2")

        schema.setup(t.driver)
        t.triggers() shouldBe triggers
        t.column("SELECT manga_id FROM neiro_t_series") shouldBe listOf("1")
        t.exec("DELETE FROM manga WHERE id = 1")
        t.rows("SELECT * FROM neiro_t_series").shouldBeEmpty()
        t.rows("SELECT * FROM neiro_t_chapter").shouldBeEmpty()
    }

    @Test
    fun `setup deletes rows pointing at nothing`() = runTest {
        val t = open()
        schema.setup(t.driver)
        t.manga(1)
        t.chapter(10, 1)
        t.exec("INSERT INTO neiro_t_series VALUES (1, 'a'), (1, 'b'), (9, 'a')")
        t.exec("INSERT INTO neiro_t_chapter VALUES (10, 'x'), (90, 'y'), (NULL, 'z')")
        t.exec("INSERT INTO neiro_t_child VALUES (1, 'a', 1), (1, 'c', 1), (9, 'a', 1), (1, 'b', 9)")
        t.exec("INSERT INTO neiro_t_keyed VALUES (1, '/m/1', 'n'), (1, '/m/9', 'n'), (2, '/m/1', 'n')")

        // The triggers were in place for every write since the last setup: nothing to look for
        schema.setup(t.driver)
        t.column("SELECT count(*) FROM neiro_t_series") shouldBe listOf("3")
        t.uncover()
        schema.setup(t.driver)

        t.rows("SELECT manga_id, k FROM neiro_t_series ORDER BY k", 2) shouldBe
            listOf(listOf("1", "a"), listOf("1", "b"))
        // A ref that is NULL points at nothing on purpose
        t.column("SELECT v FROM neiro_t_chapter ORDER BY v") shouldBe listOf("x", "z")
        t.rows("SELECT manga_id, k, related_id FROM neiro_t_child", 3) shouldBe listOf(listOf("1", "a", "1"))
        t.rows("SELECT source_id, url FROM neiro_t_keyed", 2) shouldBe listOf(listOf("1", "/m/1"))
    }

    @Test
    fun `a new version recreates a table or migrates it`() = runTest {
        val t = open()
        t.manga(1)
        val v1 =
            table("neiro_t_cache", "manga_id INTEGER NOT NULL PRIMARY KEY, v TEXT") { listOf(Ref.Manga("manga_id")) }
        val kept = table("neiro_t_kept", "manga_id INTEGER NOT NULL PRIMARY KEY") { listOf(Ref.Manga("manga_id")) }
        schemaOf(listOf(v1, kept)).setup(t.driver)
        t.exec("INSERT INTO neiro_t_cache VALUES (1, 'old')")
        t.exec("INSERT INTO neiro_t_kept VALUES (1)")

        val migratedFrom = mutableListOf<Int>()
        val v2 = table("neiro_t_cache", "manga_id INTEGER NOT NULL PRIMARY KEY, w TEXT", version = 2) {
            listOf(Ref.Manga("manga_id"))
        }
        val kept2 = table(
            "neiro_t_kept",
            "manga_id INTEGER NOT NULL PRIMARY KEY",
            version = 2,
            onNewVersion = NewVersion.Migrate { from ->
                migratedFrom += from
                execute("ALTER TABLE neiro_t_kept ADD COLUMN w TEXT")
                execute("UPDATE neiro_t_kept SET w = ?", "moved")
            },
        ) { listOf(Ref.Manga("manga_id")) }
        schemaOf(listOf(v2, kept2)).setup(t.driver)

        t.rows("SELECT * FROM neiro_t_cache").shouldBeEmpty()
        t.column("SELECT name FROM pragma_table_info('neiro_t_cache') ORDER BY cid") shouldBe listOf("manga_id", "w")
        migratedFrom shouldBe listOf(1)
        t.rows("SELECT manga_id, w FROM neiro_t_kept", 2) shouldBe listOf(listOf("1", "moved"))
        t.rows(
            "SELECT name, version FROM neiro_schema WHERE name IN ('neiro_t_cache', 'neiro_t_kept') ORDER BY name",
            2,
        ) shouldBe
            listOf(listOf("neiro_t_cache", "2"), listOf("neiro_t_kept", "2"))
        t.exec("DELETE FROM manga WHERE id = 1")
        t.rows("SELECT * FROM neiro_t_kept").shouldBeEmpty()
    }

    @Test
    fun `a new version of a parent alone leaves none of its children's rows`() = runTest {
        val t = open()
        listOf(1L, 2L).forEach { t.manga(it) }
        schemaOf(listOf(series, child)).setup(t.driver)
        t.exec("INSERT INTO neiro_t_series VALUES (1, 'a'), (2, 'b')")
        t.exec("INSERT INTO neiro_t_child VALUES (1, 'a', 2), (2, 'b', 1)")

        // DROP TABLE fires no delete triggers, and the child's own version is unchanged
        val series2 = table(
            "neiro_t_series",
            "manga_id INTEGER NOT NULL, k TEXT NOT NULL, PRIMARY KEY(manga_id, k)",
            version = 2,
        ) { listOf(Ref.Manga("manga_id")) }
        val sameChild = table(
            child.name,
            child.create.substringAfter("(").substringBeforeLast(")"),
            indexes = child.indexes,
        ) { listOf(Ref.Manga("related_id"), Ref.Parent(series2, listOf("manga_id", "k"))) }
        schemaOf(listOf(series2, sameChild)).setup(t.driver)

        t.rows("SELECT * FROM neiro_t_series").shouldBeEmpty()
        t.rows("SELECT * FROM neiro_t_child").shouldBeEmpty()
        t.column("SELECT version FROM neiro_schema WHERE name = 'neiro_t_child'") shouldBe listOf("1")
    }

    @Test
    fun `the source migrator table keeps its rows through a version change`() = runTest {
        val t = open()
        t.manga(1)
        t.exec("INSERT INTO neiro_source_migrator VALUES (1, 'e', 3)")
        // As a later build would leave it
        t.exec("UPDATE neiro_schema SET version = 2 WHERE name = 'neiro_source_migrator'")
        NeiroSchema.app.setup(t.driver)
        t.rows("SELECT manga_id, extension, version FROM neiro_source_migrator", 3) shouldBe
            listOf(listOf("1", "e", "3"))
        t.column("SELECT version FROM neiro_schema WHERE name = 'neiro_source_migrator'") shouldBe listOf("1")
        t.triggers() shouldBe APP_TRIGGERS
    }

    @Test
    fun `a table made before the helper counts as version 1`() = runTest {
        val t = open()
        t.exec("CREATE TABLE neiro_t_cache(manga_id INTEGER NOT NULL PRIMARY KEY, v TEXT)")
        t.manga(1)
        t.exec("INSERT INTO neiro_t_cache VALUES (1, 'kept')")
        schemaOf(
            listOf(
                table("neiro_t_cache", "manga_id INTEGER NOT NULL PRIMARY KEY, v TEXT") {
                    listOf(Ref.Manga("manga_id"))
                },
            ),
        ).setup(t.driver)
        t.column("SELECT v FROM neiro_t_cache") shouldBe listOf("kept")
        t.column("SELECT version FROM neiro_schema WHERE name = 'neiro_t_cache'") shouldBe listOf("1")
    }

    @Test
    fun `a stored version whose table is gone counts as a new table`() = runTest {
        val t = open()
        t.exec("INSERT INTO neiro_schema VALUES ('neiro_t_kept', 1)")
        var migrated = false
        val kept = table(
            "neiro_t_kept",
            "manga_id INTEGER NOT NULL PRIMARY KEY",
            version = 2,
            onNewVersion = NewVersion.Migrate { migrated = true },
        ) { listOf(Ref.Manga("manga_id")) }
        schemaOf(listOf(kept)).setup(t.driver)
        migrated shouldBe false
        t.column("SELECT version FROM neiro_schema WHERE name = 'neiro_t_kept'") shouldBe listOf("2")
        t.triggers() shouldBe (APP_TRIGGERS + "neiro_t_kept__ref0").sorted()
    }

    @Test
    fun `a migration may rebuild its table`() = runTest {
        val t = open()
        listOf(1L, 2L).forEach { t.manga(it) }
        val v1 =
            table("neiro_t_kept", "manga_id INTEGER NOT NULL PRIMARY KEY, v TEXT") { listOf(Ref.Manga("manga_id")) }
        schemaOf(listOf(series, v1)).setup(t.driver)
        t.exec("INSERT INTO neiro_t_kept VALUES (1, 'a'), (2, 'b')")
        val rebuild = listOf(
            "CREATE TABLE neiro_t_kept_new(manga_id INTEGER NOT NULL PRIMARY KEY, w TEXT NOT NULL)",
            "INSERT INTO neiro_t_kept_new SELECT manga_id, v FROM neiro_t_kept",
            "DROP TABLE neiro_t_kept",
            "ALTER TABLE neiro_t_kept_new RENAME TO neiro_t_kept",
        )

        // With its triggers still in place, the rename fails on them
        val other = open()
        schemaOf(listOf(series, v1)).setup(other.driver)
        assertThrows<Exception> { rebuild.forEach { other.exec(it) } }

        val v2 = table(
            "neiro_t_kept",
            "manga_id INTEGER NOT NULL PRIMARY KEY, w TEXT NOT NULL",
            version = 2,
            onNewVersion = NewVersion.Migrate { rebuild.forEach { execute(it) } },
        ) { listOf(Ref.Manga("manga_id")) }
        schemaOf(listOf(series, v2)).setup(t.driver)

        t.rows("SELECT manga_id, w FROM neiro_t_kept ORDER BY manga_id", 2) shouldBe
            listOf(listOf("1", "a"), listOf("2", "b"))
        t.triggers() shouldBe (APP_TRIGGERS + listOf("neiro_t_kept__ref0", "neiro_t_series__ref0")).sorted()
        t.exec("DELETE FROM manga WHERE id = 1")
        t.column("SELECT manga_id FROM neiro_t_kept") shouldBe listOf("2")
    }

    @Test
    fun `a migration that throws leaves its table and children as they were, and the others are set up`() = runTest {
        val t = open()
        listOf(1L, 2L).forEach { t.manga(it) }
        val parent = table("neiro_t_kept", "manga_id INTEGER NOT NULL, k TEXT NOT NULL, PRIMARY KEY(manga_id, k)") {
            listOf(Ref.Manga("manga_id"))
        }
        val parentChild =
            table("neiro_t_child", "manga_id INTEGER NOT NULL, k TEXT NOT NULL, PRIMARY KEY(manga_id, k)") {
                listOf(Ref.Parent(parent, listOf("manga_id", "k")))
            }
        schemaOf(listOf(series, parent, parentChild)).setup(t.driver)
        t.exec("INSERT INTO neiro_t_kept VALUES (1, 'a'), (2, 'a')")
        t.exec("INSERT INTO neiro_t_child VALUES (1, 'a'), (2, 'a')")
        val triggers = t.writerRows(TRIGGERS, 2)
        val versions = t.rows("SELECT name, version FROM neiro_schema WHERE name != 'neiro_schema' ORDER BY name", 2)

        val failing = table(
            "neiro_t_kept",
            "manga_id INTEGER NOT NULL, k TEXT NOT NULL, w TEXT, PRIMARY KEY(manga_id, k)",
            version = 2,
            onNewVersion = NewVersion.Migrate {
                execute("ALTER TABLE neiro_t_kept ADD COLUMN w TEXT")
                execute("DELETE FROM neiro_t_kept")
                error("stop")
            },
        ) { listOf(Ref.Manga("manga_id")) }
        val childOfFailing = table(
            "neiro_t_child",
            "manga_id INTEGER NOT NULL, k TEXT NOT NULL, PRIMARY KEY(manga_id, k)",
        ) { listOf(Ref.Parent(failing, listOf("manga_id", "k"))) }
        schemaOf(listOf(series, failing, childOfFailing, chapter)).setup(t.driver)

        t.column("SELECT name FROM pragma_table_info('neiro_t_kept')") shouldBe listOf("manga_id", "k")
        t.column("SELECT manga_id FROM neiro_t_kept ORDER BY manga_id") shouldBe listOf("1", "2")
        val chapterTrigger = "neiro_t_chapter__ref0"
        t.writerRows(TRIGGERS, 2).filter { it[0] != chapterTrigger } shouldBe triggers
        t.rows(
            "SELECT name, version FROM neiro_schema WHERE name NOT IN ('neiro_t_chapter', 'neiro_schema') " +
                "ORDER BY name",
            2,
        ) shouldBe versions
        // Its rows went without triggers: the next setup sweeps
        t.column("SELECT name FROM neiro_schema WHERE name = 'neiro_schema'").shouldBeEmpty()
        // The table set up after them still is
        t.triggers() shouldContain chapterTrigger
        t.exec("DELETE FROM manga WHERE id = 1")
        t.column("SELECT manga_id FROM neiro_t_child") shouldBe listOf("2")
    }

    @Test
    fun `a renamed column of Mihon's table skips the tables naming it`() = runTest {
        val t = open()
        schema.setup(t.driver)
        t.manga(1)
        t.exec("ALTER TABLE manga RENAME COLUMN remote_url TO remote_url_renamed")
        // SQLite rewrote the triggers to the new name
        t.writerRows("SELECT sql FROM temp.sqlite_master WHERE name = 'neiro_t_keyed__ref0_move'").single()[0]!!
            .contains("remote_url_renamed") shouldBe true

        schema.setup(t.driver)

        t.triggers() shouldBe listOf(
            "neiro_category_lock__ref0",
            "neiro_category_parent__ref0",
            "neiro_category_parent__ref1",
            "neiro_home_page__ref0",
            "neiro_related_section__ref0",
            "neiro_related_title__ref0",
            "neiro_related_title__ref1",
            "neiro_scan_series__ref0",
            "neiro_scan_tracker__ref0",
            "neiro_series_edit__ref0",
            "neiro_source_asked__ref0",
            "neiro_source_migrator__ref0",
            "neiro_t_chapter__ref0",
            "neiro_t_child__ref0",
            "neiro_t_child__ref1",
            "neiro_t_series__ref0",
            "neiro_title_match__ref0",
            "neiro_update_last__ref0",
            "neiro_update_result__ref0",
            "neiro_update_result__ref1",
        )
        t.exec("UPDATE manga SET source_id = 2")
        t.exec("DELETE FROM manga WHERE id = 1")
        t.column("SELECT count(*) FROM manga") shouldBe listOf("0")
    }

    @Test
    fun `a setup that fails rolls back, and the database still opens and works`(@TempDir dir: File) = runTest {
        val file = File(dir, "tachiyomi.db")
        open(file, hooked = false).run {
            manga(1)
            // Not Neiro's: a trigger that makes every delete of a series fail
            exec("CREATE TRIGGER other_broken AFTER DELETE ON manga BEGIN DELETE FROM missing_table; END")
        }
        val t = open(file)
        t.column("SELECT count(*) FROM manga") shouldBe listOf("1")
        NeiroSchema.opened shouldBe false
        t.column("SELECT name FROM sqlite_master WHERE name LIKE 'neiro%'").shouldBeEmpty()
        t.manga(2)
        t.column("SELECT count(*) FROM manga") shouldBe listOf("2")

        // The lazy setup tries once more, then stays failed
        assertThrows<IllegalStateException> { t.db.ready() }
        t.exec("DROP TRIGGER other_broken")
        val again = assertThrows<IllegalStateException> { t.db.ready() }
        again.message shouldBe "Neiro tables setup failed earlier"
        t.column("SELECT name FROM sqlite_master WHERE name LIKE 'neiro%'").shouldBeEmpty()
    }

    @Test
    fun `a normal open writes nothing to the database`(@TempDir dir: File) = runTest {
        val file = File(dir, "tachiyomi.db")
        TestDatabase(file).use {
            it.manga(1)
            it.exec("INSERT INTO neiro_source_migrator VALUES (1, 'e', 1)")
        }
        val watcher = BundledSQLiteDriver().open(file.path)
        fun dataVersion() = watcher.prepare("PRAGMA data_version").use {
            it.step()
            it.getLong(0)
        }
        try {
            val before = dataVersion()
            val t = open(file)
            t.column("SELECT count(*) FROM neiro_source_migrator") shouldBe listOf("1")
            NeiroSchema.opened shouldBe true
            t.triggers() shouldBe APP_TRIGGERS
            // Another connection's commit that changed the file would move it
            dataVersion() shouldBe before
            t.exec("DELETE FROM manga WHERE id = 1")
            t.column("SELECT count(*) FROM neiro_source_migrator") shouldBe listOf("0")
            dataVersion() shouldNotBe before
        } finally {
            watcher.close()
        }
    }

    @Test
    fun `rows orphaned in a process whose setup failed are swept by the next one`(@TempDir dir: File) = runTest {
        val file = File(dir, "tachiyomi.db")
        TestDatabase(file).use {
            listOf(1L, 2L).forEach { id -> it.manga(id) }
            it.exec("INSERT INTO neiro_source_migrator VALUES (1, 'e', 1), (2, 'e', 1)")
            // Not Neiro's: a broken trigger that fails the setup's check but not a delete
            it.exec(
                "CREATE TRIGGER other_broken AFTER UPDATE OF source_id ON manga BEGIN DELETE FROM missing_table; END",
            )
        }
        TestDatabase(file).use {
            it.column("SELECT count(*) FROM manga") shouldBe listOf("2")
            NeiroSchema.opened shouldBe false
            it.triggers().shouldBeEmpty()
            it.exec("DELETE FROM manga WHERE id = 2")
            it.column("SELECT manga_id FROM neiro_source_migrator ORDER BY manga_id") shouldBe listOf("1", "2")
            it.exec("DROP TRIGGER other_broken")
        }

        val t = open(file)
        t.column("SELECT manga_id FROM neiro_source_migrator") shouldBe listOf("1")
        NeiroSchema.opened shouldBe true
    }

    private companion object {
        const val TRIGGERS = "SELECT name, sql FROM temp.sqlite_master WHERE type = 'trigger' ORDER BY name"
    }
}
