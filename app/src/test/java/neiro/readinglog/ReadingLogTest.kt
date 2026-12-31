package neiro.readinglog

import eu.kanade.tachiyomi.data.backup.models.Backup
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.serialization.protobuf.ProtoBuf
import neiro.db.TestDatabase
import neiro.downloads.DownloadIndex
import neiro.migrators.MigratorStore
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.data.history.HistoryRepositoryImpl
import tachiyomi.data.manga.MangaRepositoryImpl
import tachiyomi.domain.history.interactor.RemoveHistory
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class ReadingLogTest {

    private val opened = mutableListOf<TestDatabase>()

    private fun open() = TestDatabase().also { opened += it }

    private val t = open()
    private val log = ReadingLog(t.db)
    private val remove = RemoveHistory(HistoryRepositoryImpl(t.database, log, t.edits))

    @AfterEach
    fun tearDown() = opened.forEach { it.close() }

    /** Series [id] with the chapters `id`1 and `id`2, both in Mihon's history under their own ids. */
    private suspend fun series(id: Long, favorite: Boolean = false, t: TestDatabase = this.t) {
        t.manga(id, favorite = favorite)
        t.exec("UPDATE manga SET remote_title = ?, remote_genre = '[\"Drama\"]' WHERE id = ?", "Series $id", id)
        listOf(id * 10 + 1, id * 10 + 2).forEach {
            t.chapter(it, id)
            t.exec("INSERT INTO history VALUES (?, ?, ?, 5, 5)", it, id, it)
        }
    }

    private suspend fun sit(chapter: Long, at: String, finished: Boolean = false, offset: Int = 0, minutes: Int = 10) =
        log.record(chapter, Sitting(Instant.parse(at), offset, minutes.minutes, 7, finished))

    private suspend fun TestDatabase.sittings() = rows(
        "SELECT s.source_id || s.url, r.chapter_url FROM neiro_read_sitting r " +
            "JOIN neiro_read_series s ON s.id = r.series_id ORDER BY r.started_at",
        2,
    ).map { it[0] to it[1] }

    private suspend fun TestDatabase.seriesRows() = column("SELECT source_id || url FROM neiro_read_series ORDER BY 1")

    @Test
    fun `a year review has its minutes, chapters and pages by series and local day`() = runTest {
        series(1)
        series(2)
        // Half past midnight in Berlin, still the day before in UTC
        sit(11, "2026-12-24T23:30:00Z", finished = true, offset = 60)
        sit(12, "2026-12-25T08:00:00Z", finished = true, offset = 60)
        // The same chapter again on the same day, and on the next
        sit(12, "2026-12-25T10:00:00Z", finished = true, offset = 60)
        sit(12, "2026-12-26T10:00:00Z", finished = true, offset = 60)
        // Still the 25th in New York
        sit(21, "2026-12-26T02:00:00Z", offset = -300)
        sit(21, "2026-12-27T12:00:00Z")

        val christmas = LocalDate(2026, 12, 25)
        val boxingDay = LocalDate(2026, 12, 26)
        log.read(christmas, boxingDay) shouldBe listOf(
            ReadDay(1, "/m/1", "Series 1", christmas, 30.minutes, chapters = 2, pages = 21),
            ReadDay(1, "/m/2", "Series 2", christmas, 10.minutes, chapters = 0, pages = 7),
            ReadDay(1, "/m/1", "Series 1", boxingDay, 10.minutes, chapters = 1, pages = 7),
        )
    }

    @Test
    fun `a sitting takes what the source gave the chapter, and grows when written again`() = runTest {
        series(1)
        t.exec(
            "UPDATE chapter SET remote_number = '4.5', remote_language = 'pt-BR', remote_scanlators = '[\"A\"]' WHERE id = 11",
        )
        sit(11, "2026-12-25T08:00:00Z", minutes = 2)
        sit(11, "2026-12-25T08:00:00Z", finished = true, minutes = 9)
        sit(11, "2026-12-25T08:00:00Z", minutes = 2)
        t.rows("SELECT number, language, scanlators, duration, finished FROM neiro_read_sitting", 5) shouldBe
            listOf(listOf("4.5", "pt-BR", "[\"A\"]", "540000", "1"))
        t.rows("SELECT title, genres FROM neiro_read_series", 2) shouldBe listOf(listOf("Series 1", "[\"Drama\"]"))
    }

    @Test
    fun `a chapter that is gone writes nothing`() = runTest {
        sit(99, "2026-12-25T08:00:00Z")
        t.sittings().shouldBeEmpty()
    }

    @Test
    fun `a table that is gone breaks neither history nor the deletes`() = runTest {
        series(1)
        t.exec("DROP TABLE neiro_read_sitting")
        sit(11, "2026-12-25T08:00:00Z")
        remove.await(1)
        t.column("SELECT count(*) FROM history WHERE read_at IS NULL") shouldBe listOf("2")
        remove.awaitAll() shouldBe true
        t.column("SELECT count(*) FROM history") shouldBe listOf("0")
    }

    private suspend fun readBoth() {
        series(1, favorite = true)
        series(2)
        listOf(11L, 12L, 21L).forEachIndexed { i, chapter -> sit(chapter, "2026-12-25T0$i:00:00Z") }
    }

    @Test
    fun `removing one chapter from history deletes its sittings`() = runTest {
        readBoth()
        val history = HistoryRepositoryImpl(t.database, log, t.edits)
        history.resetHistory(11)
        t.sittings() shouldBe listOf("1/m/1" to "/c/12", "1/m/2" to "/c/21")
        history.resetHistory(12)
        t.seriesRows() shouldBe listOf("1/m/2")
    }

    @Test
    fun `removing a series from history deletes its sittings and its row`() = runTest {
        readBoth()
        remove.await(1)
        t.sittings() shouldBe listOf("1/m/2" to "/c/21")
        t.seriesRows() shouldBe listOf("1/m/2")
    }

    @Test
    fun `clearing history deletes everything, a series the database lost included`() = runTest {
        readBoth()
        t.exec("DELETE FROM manga WHERE id = 1")
        remove.awaitAll() shouldBe true
        t.sittings().shouldBeEmpty()
        t.seriesRows().shouldBeEmpty()
    }

    @Test
    fun `unread chapters, a series out of the library or out of the database keep their sittings`() = runTest {
        readBoth()
        t.exec("UPDATE chapter SET user_read = 0")
        t.exec("UPDATE manga SET user_favorite_at = NULL")
        MangaRepositoryImpl(
            t.database,
            TimeZoneContext.System,
            t.edits,
        ).deleteNonLibraryManga(listOf(1L), keepReadManga = false)
        t.column("SELECT count(*) FROM manga") shouldBe listOf("0")
        t.sittings().size shouldBe 3
    }

    @Test
    fun `clearing read entries deletes what is outside the library, of those sources only`() = runTest {
        readBoth()
        t.manga(3, source = 9)
        t.chapter(31, 3)
        sit(31, "2026-12-25T05:00:00Z")
        log.removeOutsideLibrary(listOf(1L))
        t.seriesRows() shouldBe listOf("1/m/1", "9/m/3")
    }

    @Test
    fun `a migrated series takes its sittings along, next to the target's`() = runTest {
        readBoth()
        t.manga(3, source = 9)
        t.chapter(31, 3)
        log.merge(listOf(1), 3)
        t.sittings() shouldBe listOf("9/m/3" to "/c/11", "9/m/3" to "/c/12", "1/m/2" to "/c/21")

        log.merge(listOf(2), 3)
        // Never read: nothing to move
        log.merge(listOf(1), 2)
        t.seriesRows() shouldBe listOf("9/m/3")
        t.sittings().size shouldBe 3
    }

    @Test
    fun `sittings follow a source migrator, also when two series swap urls`() = runTest {
        readBoth()
        val store = MigratorStore(t.db, log, DownloadIndex(t.db))
        store.move(1, mapOf(1L to "/m/2", 2L to "/m/1"))
        t.sittings() shouldBe listOf("1/m/2" to "/c/11", "1/m/2" to "/c/12", "1/m/1" to "/c/21")
        store.move(5, mapOf(1L to "/n/1"))
        t.seriesRows() shouldBe listOf("1/m/1", "5/n/1")
    }

    private suspend fun backup(log: ReadingLog): List<BackupReadSeries> {
        val bytes = ProtoBuf.encodeToByteArray(
            Backup.serializer(),
            Backup(emptyList(), neiroReadingLog = log.backup()),
        )
        return ProtoBuf.decodeFromByteArray(Backup.serializer(), bytes).neiroReadingLog
    }

    private suspend fun TestDatabase.dump() = rows("SELECT * FROM neiro_read_sitting ORDER BY started_at", 10) to
        rows("SELECT source_id, url, title, author, artist, genres, cover FROM neiro_read_series ORDER BY url", 7)

    @Test
    fun `a backup restores everything once, however often`() = runTest {
        readBoth()
        t.exec("DELETE FROM manga WHERE id = 2")
        val backup = backup(log)
        val target = open()
        val restored = ReadingLog(target.db)
        restored.restore(backup)
        target.dump() shouldBe t.dump()
        restored.restore(backup)
        target.dump() shouldBe t.dump()
        // A backup without the field, Mihon's
        restored.restore(emptyList())
        target.dump() shouldBe t.dump()
    }

    @Test
    fun `a restore adds what the device lacks and leaves a migrated series one`() = runTest {
        readBoth()
        val backup = backup(log)
        t.manga(3, source = 9)
        log.merge(listOf(1), 3)
        t.exec("DELETE FROM neiro_read_sitting WHERE chapter_url = '/c/21'")
        sit(22, "2026-12-25T09:00:00Z")

        log.restore(backup)
        t.sittings() shouldBe
            listOf("9/m/3" to "/c/11", "9/m/3" to "/c/12", "1/m/2" to "/c/21", "1/m/2" to "/c/22")
        t.seriesRows() shouldBe listOf("1/m/2", "9/m/3")
    }

    @Test
    fun `a sitting across midnight counts on the day it started`() = runTest {
        series(1)
        sit(11, "2026-12-25T23:50:00Z", minutes = 60)
        val day = LocalDate(2026, 12, 25)
        log.read(day, day).single().duration shouldBe 1.hours
        log.read(LocalDate(2026, 12, 26), LocalDate(2026, 12, 26)).shouldBeEmpty()
    }
}
