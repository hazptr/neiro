package neiro.preview

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.JdbcCursor
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.data.Database

/** The move against Mihon's own schema, in an in-memory SQLite. */
class PreviewStoreMoveTest {

    private lateinit var driver: JdbcSqliteDriver

    @BeforeEach
    fun setUp() = runTest {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        Database.Schema.create(driver).await()
        // Neiro's old store, as it created its tables
        exec("CREATE TABLE neiro_manga_meta(manga_id INTEGER NOT NULL PRIMARY KEY, meta TEXT)")
        exec(
            "CREATE TABLE neiro_chapter_meta(chapter_id INTEGER NOT NULL PRIMARY KEY, manga_id INTEGER NOT NULL, " +
                "meta TEXT NOT NULL)",
        )
        exec("CREATE INDEX neiro_chapter_meta_manga ON neiro_chapter_meta(manga_id)")
        exec("INSERT INTO source(id, name, language) VALUES (1, 'Source', 'en')")
    }

    @AfterEach
    fun tearDown() = driver.close()

    @Test
    fun `fills Mihon's empty columns one series at a time, then drops the tables`() = runTest {
        // As Mihon's migration 22 left them: the source's language, the old number rounded, the old groups as one
        manga(1, language = "en", extra = "remote_original_language = 'ko'")
        chapter(10, 1, language = "en", number = "12.346", scanlators = """["Relay Scans, Night Owls"]""")
        chapter(11, 1, language = "en")
        chapter(12, 1, language = "fr", number = "13", scanlators = """["Mihon Group"]""")
        legacyManga(1, """{"language":"es-419","originalLanguage":"ja","banner":"https://example.test/b.jpg"}""")
        legacyChapter(10, 1, """{"number":"12.3456","scanlators":["Relay Scans","Night Owls"],"note":"Premium"}""")
        legacyChapter(12, 1, """{"number":"12.5","scanlators":["Old"],"backgroundMusic":true}""")

        PreviewStoreMove(driver).run()

        row(
            "SELECT remote_language, remote_original_language, remote_banner, remote_title, remote_description " +
                "FROM manga WHERE id = 1",
        ) shouldBe listOf("es-419", "ko", "https://example.test/b.jpg", "Title 1", "About")
        row("SELECT remote_number, remote_scanlators, remote_language, remote_note FROM chapter WHERE id = 10") shouldBe
            listOf("12.3456", """["Relay Scans","Night Owls"]""", "es-419", "Premium")
        // Without a row of its own a chapter follows the series' language
        row("SELECT remote_language FROM chapter WHERE id = 11") shouldBe listOf("es-419")
        // Mihon's own values win
        row(
            "SELECT remote_number, remote_scanlators, remote_language, remote_has_music FROM chapter WHERE id = 12",
        ) shouldBe listOf("13", """["Mihon Group"]""", "fr", 1L)
        tables() shouldBe emptyList()
    }

    @Test
    fun `rows of a series removed since go`() = runTest {
        legacyManga(99, """{"banner":"https://example.test/b.jpg"}""")
        legacyChapter(990, 99, """{"note":"Gone"}""")
        PreviewStoreMove(driver).run()
        tables() shouldBe emptyList()
    }

    @Test
    fun `an interrupted move compares chapters against the source's language`() = runTest {
        // The series moved, its chapters not yet
        manga(1, language = "es-419")
        chapter(10, 1, language = "en")
        legacyChapter(10, 1, """{"note":"Premium"}""")
        PreviewStoreMove(driver).run()
        row("SELECT remote_language, remote_note FROM chapter WHERE id = 10") shouldBe listOf("es-419", "Premium")
    }

    @Test
    fun `a failing series keeps its rows for the next start, and is given up after 5 tries`() = runTest {
        manga(1, language = "en")
        manga(2, language = "en", extra = "remote_stats = 'not json'")
        legacyManga(1, """{"banner":"https://example.test/1.jpg"}""")
        legacyManga(2, """{"banner":"https://example.test/2.jpg"}""")
        legacyChapter(20, 2, """{"note":"Kept"}""")

        PreviewStoreMove(driver).run()
        row("SELECT remote_banner FROM manga WHERE id = 1") shouldBe listOf("https://example.test/1.jpg")
        rows("SELECT manga_id FROM neiro_manga_meta") shouldBe listOf(listOf(2L))
        rows("SELECT manga_id FROM neiro_chapter_meta") shouldBe listOf(listOf(2L))
        rows("SELECT manga_id, tries FROM neiro_preview_move_tries") shouldBe listOf(listOf(2L, 1L))

        repeat(4) { PreviewStoreMove(driver).run() }
        rows("SELECT manga_id, tries FROM neiro_preview_move_tries") shouldBe listOf(listOf(2L, 5L))
        PreviewStoreMove(driver).run()
        tables() shouldBe emptyList()
    }

    @Test
    fun `3 failures in a row end the run, and the next start tries the others first`() = runTest {
        (1L..3L).forEach { manga(it, language = "en", extra = "remote_stats = 'not json'") }
        manga(4, language = "en")
        (1L..4L).forEach { legacyManga(it, """{"banner":"https://example.test/$it.jpg"}""") }

        PreviewStoreMove(driver).run()
        row("SELECT remote_banner FROM manga WHERE id = 4") shouldBe listOf(null)
        rows("SELECT manga_id, tries FROM neiro_preview_move_tries") shouldBe
            listOf(listOf(1L, 1L), listOf(2L, 1L), listOf(3L, 1L))

        PreviewStoreMove(driver).run()
        row("SELECT remote_banner FROM manga WHERE id = 4") shouldBe listOf("https://example.test/4.jpg")
        rows("SELECT manga_id FROM neiro_manga_meta") shouldBe listOf(listOf(1L), listOf(2L), listOf(3L))
    }

    private fun manga(id: Long, language: String, extra: String? = null) {
        exec(
            """
            INSERT INTO manga(id, source_id, remote_url, remote_title, remote_description, remote_status,
                remote_update_strategy, remote_memo, remote_alt_titles, remote_language, remote_external_links,
                remote_extra_info, remote_trackers, remote_stats, user_notes, user_reader_flags, user_chapter_flags,
                state_chapter_fetch_interval, state_initialized)
            VALUES ($id, 1, '/m/$id', 'Title $id', 'About', 0, 0, x'', '[]', '$language', '[]', '[]', '{}', '{}', '',
                0, 0, 0, 1)
            """.trimIndent(),
        )
        extra?.let { exec("UPDATE manga SET $it WHERE id = $id") }
    }

    private fun chapter(
        id: Long,
        mangaId: Long,
        language: String,
        number: String? = null,
        scanlators: String = "[]",
    ) {
        exec(
            """
            INSERT INTO chapter(id, manga_id, remote_url, remote_name, remote_scanlators, remote_number, remote_order,
                remote_memo, remote_language, remote_content_access, remote_stats, remote_has_music, user_read,
                user_bookmark, user_last_page_read, state_date_fetch)
            VALUES ($id, $mangaId, '/c/$id', 'Chapter $id', '$scanlators', ${number?.let { "'$it'" } ?: "NULL"}, 0,
                x'', '$language', 0, '{}', 0, 0, 0, 0, 0)
            """.trimIndent(),
        )
    }

    private fun legacyManga(mangaId: Long, meta: String) =
        exec("INSERT INTO neiro_manga_meta(manga_id, meta) VALUES ($mangaId, '$meta')")

    private fun legacyChapter(chapterId: Long, mangaId: Long, meta: String) =
        exec("INSERT INTO neiro_chapter_meta(chapter_id, manga_id, meta) VALUES ($chapterId, $mangaId, '$meta')")

    /** Neiro's tables still there. */
    private fun tables(): List<Any?> = rows(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'neiro_%' ORDER BY name",
    ).map { it.single() }

    private fun exec(sql: String) {
        driver.execute(null, sql, 0)
    }

    private fun row(sql: String): List<Any?> = rows(sql).single()

    private fun rows(sql: String): List<List<Any?>> = driver.executeQuery(
        null,
        sql,
        { cursor ->
            val result = (cursor as JdbcCursor).resultSet
            val rows = mutableListOf<List<Any?>>()
            while (cursor.next().value) {
                rows += (1..result.metaData.columnCount).map { i ->
                    result.getObject(i).let { if (it is Number) it.toLong() else it }
                }
            }
            QueryResult.Value(rows)
        },
        0,
    ).value
}
