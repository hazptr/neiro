package neiro.downloads

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.TimeZoneContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.protobuf.ProtoBuf
import neiro.db.TestDatabase
import neiro.library.SeriesKey
import neiro.migration.DbOpenJournals
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.data.chapter.ChapterRepositoryImpl
import tachiyomi.data.manga.MangaRepositoryImpl
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

/** The kept rows' table on Mihon's database, with Mihon's own repositories for the chapter rows. */
class KeptChaptersTest {

    private val opened = mutableListOf<TestDatabase>()

    private fun open() = TestDatabase().also { opened += it }

    @AfterEach
    fun tearDown() {
        NotOnSource.graph = { error("no app in tests") }
        opened.forEach { it.close() }
    }

    private class World(val t: TestDatabase) {
        val store = KeptChapters(t.db)
        val chapters = ChapterRepositoryImpl(t.database)
        val mangas = MangaRepositoryImpl(t.database, TimeZoneContext.System, t.edits)

        suspend fun series(id: Long, url: String = "/m/$id", favorite: Boolean = true): Manga {
            t.manga(id, url, favorite = favorite)
            return Manga.create().copy(id = id, source = 1, url = url, title = "Title")
        }

        suspend fun chapter(manga: Manga, url: String): Chapter = chapters.updateFromRemote(
            removedIds = emptyList(),
            added = listOf(Chapter.create().copy(mangaId = manga.id, url = url, name = url)),
            updated = emptyList(),
        ).single()

        suspend fun urls(manga: Manga) = chapters.getChapterByMangaId(manga.id).map { it.url }.toSet()

        suspend fun records(manga: Manga) = store.of(SeriesKey.of(manga))
    }

    @Test
    fun `a record and its chapter row commit together, and a throw rolls both back`() = runBlocking<Unit> {
        val w = World(open())
        val manga = w.series(1)
        val kept = w.chapter(manga, "/c1")
        val gone = w.chapter(manga, "/c2")

        // As an index rebuild hides a kept row: the record hidden, the row deleted
        fun hide() = suspend {
            w.store.transaction {
                w.store.update(SeriesKey.of(manga)) { it + ("/c2" to KeptRow(hidden = HiddenRow.of(gone))) }
                w.chapters.updateFromRemote(listOf(gone.id), emptyList(), emptyList())
            }
        }
        w.store.update(SeriesKey.of(manga)) { mapOf("/c1" to KeptRow(), "/c2" to KeptRow()) }
        shouldThrow<IllegalStateException> {
            w.store.transaction {
                hide()()
                error("stopped")
            }
        }
        w.urls(manga) shouldBe setOf("/c1", "/c2")
        w.records(manga) shouldBe mapOf("/c1" to KeptRow(), "/c2" to KeptRow())

        hide()()
        w.urls(manga) shouldBe setOf("/c1")
        w.records(manga).getValue("/c2").hidden?.name shouldBe "/c2"
        w.records(manga).getValue("/c1") shouldBe KeptRow()
        kept.url shouldBe "/c1"
    }

    @Test
    fun `a series delete takes its records with it, through the table's trigger`() = runBlocking<Unit> {
        val t = open()
        val w = World(t)
        val a = w.series(1)
        val b = w.series(2)
        w.store.update(SeriesKey.of(a)) { mapOf("/a" to KeptRow()) }
        w.store.update(SeriesKey.of(b)) { mapOf("/b" to KeptRow(hidden = HiddenRow("B"))) }
        t.exec("DELETE FROM manga WHERE id = 2")
        w.records(b).shouldBeEmpty()
        w.store.all() shouldBe mapOf(SeriesKey.of(a) to mapOf("/a" to KeptRow()))
    }

    @Test
    fun `Clear database keeps library series' records, and a new series under a cleared one's id gets none`() =
        runBlocking<Unit> {
            val t = open()
            val w = World(t)
            val library = w.series(1)
            val browsed = w.series(2, favorite = false)
            w.store.update(SeriesKey.of(library)) { mapOf("/a" to KeptRow(origin = "Old")) }
            w.store.update(SeriesKey.of(browsed)) { mapOf("/b" to KeptRow()) }
            w.mangas.deleteNonLibraryManga(listOf(1L), keepReadManga = false)
            w.records(library) shouldBe mapOf("/a" to KeptRow(origin = "Old"))
            w.records(browsed).shouldBeEmpty()
            // The cleared series' id handed to another one: records go by source and URL, never by id
            val reused = w.series(2, url = "/m/other")
            w.records(reused).shouldBeEmpty()
            // The cleared series browsed again under a new id starts without records
            val again = w.series(3, url = "/m/2", favorite = false)
            w.records(again).shouldBeEmpty()
            // A source migrator's move of the library series takes its records along
            t.exec("UPDATE manga SET remote_url = '/m/moved' WHERE id = 1")
            w.records(library.copy(url = "/m/moved")) shouldBe mapOf("/a" to KeptRow(origin = "Old"))
        }

    @Test
    fun `the synchronous copy sees each commit and follows series deletes`() = runBlocking<Unit> {
        val t = open()
        val w = World(t)
        val manga = w.series(1, favorite = false)
        w.store.shown(manga).shouldBeEmpty()
        w.store.update(SeriesKey.of(manga)) { mapOf("/a" to KeptRow(), "/h" to KeptRow(hidden = HiddenRow("H"))) }
        // Hidden ones aren't in the list
        w.store.shown(manga) shouldBe mapOf("/a" to KeptRow())
        w.mangas.deleteNonLibraryManga(listOf(1L), keepReadManga = false)
        withTimeout(5_000) {
            while (w.store.shown(manga).isNotEmpty()) delay(10)
        }
    }

    @Test
    fun `the main thread reads what is loaded so far and waits for nothing`() = runBlocking<Unit> {
        val w = World(open())
        // Before there is a series: that has the table read in the background
        w.store.shownSoFar(Manga.create()) shouldBe null
        val manga = w.series(1)
        w.store.update(SeriesKey.of(manga)) { mapOf("/a" to KeptRow(), "/h" to KeptRow(hidden = HiddenRow("H"))) }
        // Waits until it is read again
        w.store.shown(manga).size shouldBe 1
        w.store.shownSoFar(manga) shouldBe mapOf("/a" to KeptRow())
    }

    @Test
    fun `a delete asks first where some are kept, and reads that away from its caller`() = runTest {
        val w = World(open())
        NotOnSource.graph = { mockk { every { keptChapters } returns w.store } }
        val manga = w.series(1)
        w.store.update(SeriesKey.of(manga)) { mapOf("/kept" to KeptRow()) }
        val kept = Chapter.create().copy(url = "/kept")
        val listed = Chapter.create().copy(url = "/listed")
        val said = mutableListOf<String>()
        suspend fun delete(vararg chapters: Chapter) {
            val all = chapters.toList()
            NotOnSource.asks(this, manga, all, { said += "ask $it" }, { said += "delete $it" }) shouldBe true
            said shouldBe emptyList()
            coroutineContext.job.children.forEach { it.join() }
        }
        delete(listed)
        said.single() shouldBe "delete ${listOf(listed)}"
        said.clear()
        delete(listed, kept)
        said.single() shouldBe "ask ${listOf(listed, kept)}"
        said.clear()
        NotOnSource.graph = { error("not readable") }
        delete(listed)
        said.single() shouldBe "ask ${listOf(listed)}"
        NotOnSource.asks(this, null, listOf(kept), { error("asked") }, { error("deleted") }) shouldBe false
    }

    private fun restored(world: World) = mockk<NotOnSourceGraph> {
        every { keptChapters } returns world.store
        every { chapterFiles } returns mockk(relaxed = true)
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `backups carry the records, restored after their series, the current ones winning`() = runBlocking<Unit> {
        val old = World(open())
        val manga = old.series(1)
        old.chapter(manga, "/a")
        old.chapter(manga, "/b")
        val records = mapOf(
            "/a" to KeptRow(origin = "Northwind", pending = true),
            "/b" to KeptRow(),
            "/h" to KeptRow(
                hidden = HiddenRow(
                    "Extra",
                    listOf("Alpha"),
                    number = "2.5",
                    read = true,
                    dateUpload = 7,
                    hasMusic = true,
                ),
            ),
            "/listed" to KeptRow(hidden = HiddenRow("Listed")),
        )
        old.store.update(SeriesKey.of(manga)) { records }
        NotOnSource.graph = {
            mockk {
                every { keptChapters } returns old.store
                every { chapterFiles } returns
                    mockk {
                        coEvery { exceptions(any(), any()) } answers { firstArg<List<Manga>>().map { emptyList() } }
                    }
            }
        }
        val backups = listOf(BackupManga(source = 1, url = "/m/1"), BackupManga(source = 1, url = "/m/none"))
        KeptChapterBackup.fill(listOf(manga, manga.copy(url = "/m/none")), backups)
        val bytes = ProtoBuf.encodeToByteArray(ListSerializer(BackupManga.serializer()), backups)
        val restored = ProtoBuf.decodeFromByteArray(ListSerializer(BackupManga.serializer()), bytes)
        restored[1].neiroKeptChapters shouldBe emptyList()

        // A fresh install: Mihon restored the series and its chapters, one of them at a hidden record's URL
        val fresh = World(open())
        NotOnSource.graph = { restored(fresh) }
        val first = KeptChapterBackup.restoring(restored + BackupManga(source = 1, url = "/m/missing"))
        val again = fresh.series(5, url = "/m/1")
        fresh.chapter(again, "/a")
        fresh.chapter(again, "/b")
        fresh.chapter(again, "/listed")
        first.restore()
        fresh.records(again) shouldBe records - "/listed"
        fresh.store.all().keys shouldBe setOf(SeriesKey.of(again))

        // Restored again over changed records: the current ones win, a hidden one comes back, and a chapter the
        // series has without a record (listed here) stays a listed chapter
        fresh.store.update(SeriesKey.of(again)) { mapOf("/a" to KeptRow()) }
        KeptChapterBackup.restoring(restored).restore()
        fresh.records(again) shouldBe mapOf("/a" to KeptRow(), "/h" to records.getValue("/h"))
    }

    @Test
    fun `a backup restored onto a library never turns a chapter the series lists into a kept row`() =
        runBlocking<Unit> {
            val w = World(open())
            val manga = w.series(1)
            // The series lists /c here; the backup was made where /c was a kept row
            w.chapter(manga, "/c")
            val backup = BackupManga(source = 1, url = "/m/1").apply {
                neiroKeptChapters = listOf(
                    BackupKeptChapter.of("/c", KeptRow()),
                    BackupKeptChapter.of("/d", KeptRow(origin = "Northwind")),
                )
            }
            NotOnSource.graph = { restored(w) }
            val restore = KeptChapterBackup.restoring(listOf(backup))
            // Mihon's restore brings /d, a chapter this library didn't have
            w.chapter(manga, "/d")
            restore.restore()
            w.records(manga) shouldBe mapOf("/d" to KeptRow(origin = "Northwind"))
            w.store.shown(manga).keys shouldBe setOf("/d")
        }

    @Test
    fun `the open journals' index keeps the rows and their progress together`() = runBlocking<Unit> {
        val w = World(open())
        val manga = w.series(1)
        val index = DbOpenJournals(w.t.db)
        val entry = OpenJournal("j", FolderRef("Src", "Old"), FolderRef("Src", "New"))
        index.put(entry) shouldBe true
        index.all() shouldBe listOf(entry)
        val progressed = entry.copy(rowsAdded = setOf(0, 1))
        fun addRow() = suspend {
            w.store.update(SeriesKey.of(manga)) { it + ("/r" to KeptRow(origin = "Old")) }
            w.chapter(manga, "/r")
        }
        // The rows' sink gave up: neither the rows nor the progress stay
        index.putAfter(progressed) {
            addRow()()
            false
        } shouldBe false
        index.all() shouldBe listOf(entry)
        w.records(manga).shouldBeEmpty()
        w.urls(manga) shouldBe emptySet()

        index.putAfter(progressed) {
            addRow()()
            true
        } shouldBe true
        index.all() shouldBe listOf(progressed)
        w.records(manga) shouldBe mapOf("/r" to KeptRow(origin = "Old"))
        w.urls(manga) shouldBe setOf("/r")
        index.remove("j") shouldBe true
        index.all() shouldBe emptyList()
    }
}
