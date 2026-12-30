package neiro.downloads

import eu.kanade.domain.chapter.interactor.SyncChaptersWithSource
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SChapter
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZoneContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.interactor.ShouldUpdateDbChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.history.model.History
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Instant

/** Rows a migration brings onto a series, then the series' chapter refreshes, against a fake database and folder. */
class MigratedRowsTest {

    private companion object {
        const val OLD_SOURCE = 7L
    }

    private val manga = Manga.create().copy(id = 1, source = 5, url = "/series/ember", title = "Ember Peak")
    private val source = mockk<Source> { every { id } returns 5L }

    private val fake = FakeDownloads()

    private val downloadManager = mockk<DownloadManager>(relaxed = true) {
        every { getQueuedDownloadOrNull(any()) } returns null
        coEvery { renameChapter(any(), any(), any(), any()) } answers { fake.rename(thirdArg(), arg(3)) }
        every { isChapterDownloaded(any(), any(), any(), any(), any()) } answers {
            fake.validNames(firstArg(), secondArg(), thirdArg()).any { it in fake.folders }
        }
    }

    private val sync = SyncChaptersWithSource(
        downloadManager = downloadManager,
        downloadProvider = fake.provider,
        chapterRepository = fake.repository,
        shouldUpdateDbChapter = ShouldUpdateDbChapter(),
        updateManga = mockk(relaxed = true),
        getExcludedScanlators = mockk { coEvery { await(any()) } returns emptySet() },
        libraryPreferences = mockk {
            every { markDuplicateReadChapterAsRead } returns mockk { every { get() } returns emptySet() }
        },
        timeZoneContext = TimeZoneContext.System,
    )

    @BeforeEach
    fun setUp() {
        NotOnSource.graph = { fake.graph(downloadManager) }
        listEveryChapter()
        NotOnSource.ifIdle = { _, block ->
            block()
            true
        }
        fake.mangas += manga
    }

    @AfterEach
    fun tearDown() {
        NotOnSource.graph = { error("no app in tests") }
    }

    private fun s(url: String, number: Number, group: String = "AlphaXYZ", name: String = "Chapter $number") =
        SChapter.create().apply {
            this.url = url
            this.name = name
            date_upload = 1_700_000_000_000L + number.toLong()
            scanlators = listOf(group)
            this.number = number.toString()
        }

    private fun refresh(vararg chapters: SChapter): List<Chapter> =
        runBlocking { sync.await(chapters.toList(), manga, source) }

    private fun row(url: String) = fake.db.single { it.url == url }

    /** An old entry's download of chapter [number] by Alpha. */
    private fun old(number: Int, read: Boolean = false) = Chapter.create().copy(
        id = 1000L + number,
        mangaId = 99,
        url = "/old/$number",
        name = "Chapter $number",
        number = "$number",
        scanlators = listOf("Alpha"),
        read = read,
        bookmark = read,
        lastPageRead = if (read) 0 else 4,
        dateFetch = Instant.fromEpochMilliseconds(1_600_000_000_000L + number),
        dateUpload = Instant.fromEpochMilliseconds(1_500_000_000_000L + number),
    )

    /** The URL the old source's chapter [number] takes as a row. */
    private fun rowUrl(number: Int) = "/old/$number#$OLD_SOURCE"

    /** [olds] as the rows a migration brings, at the URLs it gives them, as their journal carries them. */
    private fun moved(vararg olds: Chapter, chapterState: Boolean = true): List<MovedRow> {
        val urls = MigratedRows.urls(olds.toList(), fake.db.map { it.url }, OLD_SOURCE)
        return olds.map {
            val row = MigratedRows.row(it, manga.id, urls.getValue(it.id), sourceOrder = 0, "en", chapterState)
            MovedRow(row.url, "Northwind", HiddenRow.of(row))
        }
    }

    private val series = SeriesRef(manga.source, manga.url)

    /** A migration bringing [olds] over as rows; [arrive]: whether each file got there. */
    private fun migrate(
        vararg olds: Chapter,
        chapterState: Boolean = true,
        arrive: (MovedRow) -> Boolean = { true },
    ): List<MovedRow> {
        val rows = moved(*olds, chapterState = chapterState)
        val arrived = rows.filter(arrive)
        arrived.forEach { row ->
            val chapter = row.chapter.chapter(manga.id, row.url)
            fake.folders[fake.dirName(chapter.name, chapter.scanlator, row.url, hash = true)] = mockk()
        }
        runBlocking { MigratedRows.addRows(series, "folder", arrived, restored = false) } shouldBe true
        return rows
    }

    /** The new entry lists Alpha 1-2 and AlphaXYZ 21-22. */
    private fun listing(vararg extra: SChapter) = arrayOf(
        *extra,
        s("/c22", 22),
        s("/c21", 21),
        s("/c2", 2, "Alpha"),
        s("/c1", 1, "Alpha"),
    )

    @Test
    fun `the rows earlier migrations made of a chapter are found by their urls`() {
        val old = Chapter.create().copy(id = 1, url = "/c/1")
        val taken = setOf("/c/1#7", "/c/1#7#7", "/c/2#7", "/c/1#8")
        MigratedRows.earlier(old, taken, OLD_SOURCE) shouldBe listOf("/c/1#7", "/c/1#7#7")
        MigratedRows.urls(listOf(old), taken, OLD_SOURCE) shouldBe mapOf(1L to "/c/1#7#7#7")
        MigratedRows.earlier(old, emptySet(), OLD_SOURCE) shouldBe emptyList()
    }

    @Test
    fun `a migrated row carries its state and the old source, in the list and the index`() {
        refresh(*listing())
        migrate(old(21, read = true), old(22))
        val read = row(rowUrl(21))
        read.read shouldBe true
        read.bookmark shouldBe true
        read.name shouldBe "Chapter 21"
        read.scanlators shouldBe listOf("Alpha")
        read.language shouldBe "en"
        read.dateFetch shouldBe Instant.fromEpochMilliseconds(1_600_000_000_021L)
        read.dateUpload shouldBe Instant.fromEpochMilliseconds(1_500_000_000_021L)
        row(rowUrl(22)).lastPageRead shouldBe 4
        fake.kept(manga) shouldBe mapOf(
            rowUrl(21) to KeptRow(origin = "Northwind"),
            rowUrl(22) to KeptRow(origin = "Northwind"),
        )
        fake.hidden(manga) shouldBe emptyMap()
    }

    @Test
    fun `a row from a multi-language source names no language`() {
        fun language(own: String?, source: String?) =
            MigratedRows.row(Chapter.create().copy(language = own), manga.id, "/r", 0, source, true).language
        language(null, "all") shouldBe null
        language("all", "mul") shouldBe null
        language("all", "ja") shouldBe "ja"
        language("es-419", "all") shouldBe "es-419"
    }

    @Test
    fun `without the Chapters option a row comes unread, its dates kept`() {
        refresh(*listing())
        migrate(old(21, read = true), old(22), chapterState = false)
        row(rowUrl(21)).read shouldBe false
        row(rowUrl(21)).bookmark shouldBe false
        row(rowUrl(22)).lastPageRead shouldBe 0
        row(rowUrl(21)).dateFetch shouldBe Instant.fromEpochMilliseconds(1_600_000_000_021L)
    }

    @Test
    fun `a row whose file never arrived leaves no record and no row`() {
        refresh(*listing())
        migrate(old(21), old(22)) { it.url == rowUrl(21) }
        fake.db.none { it.url == rowUrl(22) } shouldBe true
        fake.kept(manga).keys shouldBe setOf(rowUrl(21))
    }

    @Test
    fun `the first refresh after a migration keeps the rows and carries nothing over`() {
        refresh(*listing())
        migrate(old(21, read = true), old(22))
        fake.removedIds.clear()
        refresh(*listing())
        fake.removedIds.flatten().shouldBeEmpty()
        row(rowUrl(21)).read shouldBe true
        // Mihon's read carry-over didn't take the row's read state onto AlphaXYZ's chapter 21
        row("/c21").read shouldBe false
        fake.kept(manga).keys shouldBe setOf(rowUrl(21), rowUrl(22))
        fake.renames.shouldBeEmpty()
    }

    @Test
    fun `the old source's URL listed later is a chapter of its own, merged only as the exact chapter`() {
        refresh(*listing())
        migrate(old(21, read = true))
        // Sites of one theme share URL patterns: the new source lists another group's chapter 21 under the old URL
        refresh(*listing(s("/old/21", 21)))
        fake.renames.shouldBeEmpty()
        fake.kept(manga).keys shouldBe setOf(rowUrl(21))
        row(rowUrl(21)).scanlators shouldBe listOf("Alpha")
        row("/old/21").scanlators shouldBe listOf("AlphaXYZ")
        // Alpha's own chapter 21 under that URL is the exact chapter: the row merges onto it, once Mihon's rename of
        // that chapter's own download name (its group changed) is done
        refresh(*listing(s("/old/21", 21, "Alpha")))
        fake.renames.shouldBeEmpty()
        refresh(*listing(s("/old/21", 21, "Alpha")))
        fake.renames shouldBe listOf(rowUrl(21) to "/old/21")
        fake.kept(manga) shouldBe emptyMap()
        row("/old/21").read shouldBe true
    }

    @Test
    fun `a row merges once the source lists its exact chapter without a download`() {
        refresh(*listing())
        val rows = migrate(old(21, read = true), old(22))
        val ownName = fake.dirName("Chapter 21", "Alpha", rowUrl(21), hash = true)
        val rowId = row(rowUrl(21)).id
        // Alpha's own chapter 21 comes to the new source
        refresh(*listing(s("/a21", 21, "Alpha")))
        fake.renames shouldBe listOf(rowUrl(21) to "/a21")
        fake.folders.keys shouldContain fake.dirName("Chapter 21", "Alpha", "/a21")
        (ownName in fake.folders) shouldBe false
        fake.removedIds.flatten() shouldContain rowId
        fake.db.none { it.url == rowUrl(21) } shouldBe true
        // A chapter new to the list takes the row's read state, as Mihon carries it
        row("/a21").read shouldBe true
        fake.kept(manga).keys shouldBe setOf(rows[1].url)
    }

    @Test
    fun `a row merging onto a chapter new to the list takes its progress, fetch date and history`() {
        refresh(*listing())
        migrate(old(21).copy(lastPageRead = 7))
        val rowId = row(rowUrl(21)).id
        val fetched = row(rowUrl(21)).dateFetch
        fake.history +=
            History(id = 1, chapterId = rowId, readAt = Instant.fromEpochMilliseconds(2_000), readDuration = 60)
        // Alpha's own chapter 21 comes to the new source: the row's file goes onto it and the row leaves
        refresh(*listing(s("/a21", 21, "Alpha")))
        fake.renames shouldBe listOf(rowUrl(21) to "/a21")
        fake.db.none { it.url == rowUrl(21) } shouldBe true
        val merged = row("/a21")
        merged.lastPageRead shouldBe 7
        merged.dateFetch shouldBe fetched
        fake.history.single().let {
            it.chapterId shouldBe merged.id
            it.readAt shouldBe Instant.fromEpochMilliseconds(2_000)
            it.readDuration shouldBe 60
        }
    }

    @Test
    fun `a row merges onto a listed chapter once that one's download is gone, with its state and history`() {
        refresh(*listing(s("/a21", 21, "Alpha")))
        fake.download(row("/a21"))
        migrate(old(21, read = true))
        val rowId = row(rowUrl(21)).id
        val listedId = row("/a21").id
        fake.history +=
            History(id = 1, chapterId = rowId, readAt = Instant.fromEpochMilliseconds(2_000), readDuration = 60)
        fake.history +=
            History(id = 2, chapterId = listedId, readAt = Instant.fromEpochMilliseconds(1_000), readDuration = 5)
        // Its exact chapter was downloaded: a row, and a refresh keeps it
        refresh(*listing(s("/a21", 21, "Alpha")))
        fake.renames.shouldBeEmpty()
        // The user deletes that download; a download of it is queued again
        fake.folders.remove(fake.dirName("Chapter 21", "Alpha", "/a21"))
        val queued = mockk<Download>()
        every { downloadManager.getQueuedDownloadOrNull(listedId) } returns queued
        refresh(*listing(s("/a21", 21, "Alpha")))
        fake.renames shouldBe listOf(rowUrl(21) to "/a21")
        coVerify { downloadManager.cancelQueuedDownloads(listOf(queued)) }
        fake.db.none { it.url == rowUrl(21) } shouldBe true
        fake.kept(manga) shouldBe emptyMap()
        // Mihon's carry-over covers only chapters new to the list: the merge carries onto the listed one
        val listed = row("/a21")
        listed.read shouldBe true
        listed.bookmark shouldBe true
        fake.history.single { it.chapterId == listedId }.let {
            it.readAt shouldBe Instant.fromEpochMilliseconds(2_000)
            it.readDuration shouldBe 65
        }
        fake.history.none { it.chapterId == rowId } shouldBe true
    }

    @Test
    fun `a re-upload listed next to the old chapter takes its read state and history when the old one goes`() {
        val five = s("/c5", 5, "Alpha")
        val reupload = s("/c5b", 5, "Alpha")
        refresh(five, *listing())
        fake.db = fake.db.map { if (it.url == "/c5") it.copy(read = true, bookmark = true) else it }
        fake.download(row("/c5"))
        val oldId = row("/c5").id
        fake.history +=
            History(id = 1, chapterId = oldId, readAt = Instant.fromEpochMilliseconds(3_000), readDuration = 40)
        // Both listed for one refresh, then the old URL goes
        refresh(reupload, five, *listing())
        refresh(reupload, *listing())
        fake.renames shouldBe listOf("/c5" to "/c5b")
        fake.db.none { it.url == "/c5" } shouldBe true
        row("/c5b").read shouldBe true
        row("/c5b").bookmark shouldBe true
        fake.history.single().let {
            it.chapterId shouldBe row("/c5b").id
            it.readDuration shouldBe 40
        }
    }

    @Test
    fun `a row is never merged onto another group's chapter or an ambiguous pair`() {
        refresh(*listing())
        migrate(old(21))
        refresh(*listing(s("/b21", 21, "Alpha", name = "Ch. 21"), s("/a21", 21, "Alpha")))
        fake.renames.shouldBeEmpty()
        fake.kept(manga).keys shouldBe setOf(rowUrl(21))
    }

    @Test
    fun `a row write that fails leaves no record either, and the next settle adds both`() {
        refresh(*listing())
        val rows = moved(old(21, read = true), old(22))
        fake.failNextUpdate = true
        runCatching {
            runBlocking { MigratedRows.addRows(series, "folder", rows, restored = false) }
        }.isFailure shouldBe
            true
        fake.records(manga) shouldBe emptyMap()
        fake.db.none { it.url == rowUrl(21) } shouldBe true
        runBlocking { MigratedRows.addRows(series, "folder", rows, restored = false) } shouldBe true
        row(rowUrl(21)).read shouldBe true
        fake.kept(manga).keys shouldBe setOf(rowUrl(21), rowUrl(22))
        fake.hidden(manga) shouldBe emptyMap()
    }

    @Test
    fun `rows added twice are there once, and a row without its record gets it`() {
        refresh(*listing())
        val rows = moved(old(21), old(22))
        runBlocking { MigratedRows.addRows(series, "folder", rows, restored = false) }
        // The row of 22 written, its record lost
        fake.update(manga) { it - rowUrl(22) }
        runBlocking { MigratedRows.addRows(series, "folder", rows, restored = false) }
        fake.db.count { it.url == rowUrl(21) } shouldBe 1
        fake.db.count { it.url == rowUrl(22) } shouldBe 1
        fake.kept(manga) shouldBe mapOf(
            rowUrl(21) to KeptRow(origin = "Northwind"),
            rowUrl(22) to KeptRow(origin = "Northwind"),
        )
    }

    @Test
    fun `a journal found without its index adds only rows with neither a row nor a record, in its folder`() {
        refresh(*listing())
        val rows = moved(old(21), old(22))
        val dir = fake.seriesDir.uri.toString()
        runBlocking { MigratedRows.addRows(series, "elsewhere", rows, restored = true) } shouldBe true
        fake.db.none { it.url == rowUrl(21) } shouldBe true
        // The user removed 22's row after a backup restore; it isn't brought back
        fake.update(manga) { it + (rowUrl(22) to KeptRow(origin = "Northwind")) }
        runBlocking { MigratedRows.addRows(series, dir, rows, restored = true) } shouldBe true
        fake.db.count { it.url == rowUrl(21) } shouldBe 1
        fake.db.none { it.url == rowUrl(22) } shouldBe true
    }

    @Test
    fun `rows of a series that is gone are dropped`() {
        val gone = SeriesRef(99, "/gone")
        runBlocking { MigratedRows.addRows(gone, "folder", moved(old(21)), restored = false) } shouldBe true
    }

    @Test
    fun `row urls are never one a source lists or the series has, each gets its own`() {
        val olds = listOf(old(1), old(2), old(3).copy(url = "/old/2"))
        MigratedRows.urls(olds, listOf("/old/1", "/old/1#7"), sourceId = 7) shouldBe mapOf(
            1001L to "/old/1#7#7",
            1002L to "/old/2#7",
            1003L to "/old/2#7#7",
        )
    }

    /** The Match tool's journal matching the row of old chapter [number] onto the listed chapter at [onto]. */
    private fun mergeTool(
        number: Int,
        onto: String,
        folder: String = "folder",
        restored: Boolean = false,
        file: String = "placed",
    ) = runBlocking {
        MatchedRows.match(series, folder, listOf(MatchedFile(MatchedRow(rowUrl(number), onto), file)), restored)
    }

    /** The name the migration gave the row of old chapter [number]'s download. */
    private fun rowFile(number: Int) = fake.dirName("Chapter $number", "Alpha", rowUrl(number), hash = true)

    /** What a match's rename does: the row of old chapter [number]'s download now under [chapter]'s name. */
    private fun renameOnto(number: Int, chapter: Chapter): String {
        val name = fake.provider.fileName(chapter, cbz = false)
        fake.folders[name] = fake.folders.remove(rowFile(number))!!
        return name
    }

    @Test
    fun `an index rebuild while a match works in the folder leaves its rows, so each carries its state`() {
        refresh(*listing())
        migrate(old(21).copy(read = true, bookmark = true, lastPageRead = 7), old(22, read = true))
        // Mid-match: 21's file is under its chapter's name, its row not merged yet; 22 not renamed yet
        val placed = renameOnto(21, row("/c21"))
        fake.index = null
        var asked = 0
        NotOnSource.ifIdle = { _, _ ->
            asked++
            false
        }
        runBlocking { NotOnSource.onIndexRebuilt(fake.cache) }
        asked shouldBe 1
        fake.kept(manga).keys shouldBe setOf(rowUrl(21), rowUrl(22))
        fake.hidden(manga) shouldBe emptyMap()
        // The match goes on: the row merges with its state
        mergeTool(21, "/c21", file = placed) shouldBe true
        row("/c21").read shouldBe true
        row("/c21").bookmark shouldBe true
        // A rebuild once the folder is idle: nothing lost, 22 still a row with its file
        NotOnSource.ifIdle = { _, block ->
            block()
            true
        }
        runBlocking { NotOnSource.onIndexRebuilt(fake.cache) }
        fake.kept(manga).keys shouldBe setOf(rowUrl(22))
        row(rowUrl(22)).read shouldBe true
        row("/c21").read shouldBe true
    }

    @Test
    fun `without the guard the same rebuild would drop the row mid-match`() {
        refresh(*listing())
        migrate(old(21, read = true))
        renameOnto(21, row("/c21"))
        fake.index = null
        runBlocking { NotOnSource.onIndexRebuilt(fake.cache) }
        // What the guard prevents: the row hidden, its state out of the list
        fake.hidden(manga).keys shouldBe setOf(rowUrl(21))
    }

    @Test
    fun `a row whose chapter left the database before its merge owns the file, and is unmatched again`() {
        refresh(*listing())
        migrate(old(21, read = true))
        val target = row("/c21")
        val placed = renameOnto(21, target)
        // The source stopped listing chapter 21 before the row merged, with no download indexed: it went
        fake.db = fake.db - target
        mergeTool(21, "/c21", file = placed) shouldBe true
        fake.kept(manga).getValue(rowUrl(21)).file shouldBe placed
        // The next rebuild keeps the row: it owns that file
        fake.index = null
        runBlocking { NotOnSource.onIndexRebuilt(fake.cache) }
        fake.hidden(manga) shouldBe emptyMap()
        val kept = row(rowUrl(21))
        kept.read shouldBe true
        val files = runBlocking { NotOnSource.files(manga, fake.db, fake.folders.keys) }
        files.fileOf(kept) shouldBe placed
        files.isKept(placed) shouldBe true
        // A refresh gives it the name only its own URL gives, and the record no longer names a file
        refresh(*listing().filterNot { it.url == "/c21" }.toTypedArray())
        fake.kept(manga).getValue(rowUrl(21)).file shouldBe null
        fake.folders.keys shouldContain rowFile(21)
    }

    @Test
    fun `a chapter the source stopped listing but kept as a row still takes the matched row`() {
        refresh(*listing())
        migrate(old(21, read = true))
        val placed = renameOnto(21, row("/c21"))
        // A refresh dropped /c21 while its download was indexed: a kept row (no origin) with the file
        fake.update(manga) { it + ("/c21" to KeptRow()) }
        mergeTool(21, "/c21", file = placed) shouldBe true
        fake.kept(manga).keys shouldBe setOf("/c21")
        row("/c21").read shouldBe true
        fake.db.none { it.url == rowUrl(21) } shouldBe true
    }

    @Test
    fun `a merged row hands its chapter bookmark, progress and history, then goes with its record`() {
        refresh(*listing())
        migrate(old(21).copy(read = false, bookmark = true, lastPageRead = 7), old(22))
        val rowId = row(rowUrl(21)).id
        val listedId = row("/c21").id
        fake.history +=
            History(id = 1, chapterId = rowId, readAt = Instant.fromEpochMilliseconds(2_000), readDuration = 60)
        fake.history +=
            History(id = 2, chapterId = listedId, readAt = Instant.fromEpochMilliseconds(1_000), readDuration = 5)
        mergeTool(21, "/c21") shouldBe true
        fake.db.none { it.url == rowUrl(21) } shouldBe true
        fake.kept(manga).keys shouldBe setOf(rowUrl(22))
        val listed = row("/c21")
        listed.read shouldBe false
        listed.bookmark shouldBe true
        listed.lastPageRead shouldBe 7
        fake.history.single { it.chapterId == listedId }.let {
            it.readAt shouldBe Instant.fromEpochMilliseconds(2_000)
            it.readDuration shouldBe 65
        }
        fake.history.none { it.chapterId == rowId } shouldBe true
        // Made again (a recovery after the journal entry was marked): nothing changes
        mergeTool(21, "/c21") shouldBe true
        fake.history.single { it.chapterId == listedId }.readDuration shouldBe 65
    }

    @Test
    fun `a merge never takes read state or progress away from the chapter`() {
        refresh(*listing())
        fake.db = fake.db.map { if (it.url == "/c21") it.copy(read = true, lastPageRead = 9) else it }
        migrate(old(21).copy(read = false, bookmark = false, lastPageRead = 3))
        mergeTool(21, "/c21")
        row("/c21").read shouldBe true
        row("/c21").lastPageRead shouldBe 9
        fake.db.none { it.url == rowUrl(21) } shouldBe true
    }

    @Test
    fun `a row whose chapter isn't listed any more stays a row`() {
        refresh(*listing())
        migrate(old(21, read = true))
        mergeTool(21, "/c99") shouldBe true
        mergeTool(21, rowUrl(21)) shouldBe true
        row(rowUrl(21)).read shouldBe true
        fake.kept(manga).keys shouldBe setOf(rowUrl(21))
    }

    @Test
    fun `only a migrated row merges`() {
        refresh(*listing())
        val match = MatchedFile(MatchedRow("/c22", "/c21"), "placed")
        runBlocking { MatchedRows.match(series, "folder", listOf(match), restored = false) }
        fake.db.count { it.url == "/c22" } shouldBe 1
    }

    @Test
    fun `a merge found without its journal's index merges only in the series' folder`() {
        refresh(*listing())
        migrate(old(21, read = true))
        mergeTool(21, "/c21", folder = "elsewhere", restored = true) shouldBe true
        fake.kept(manga).keys shouldBe setOf(rowUrl(21))
        mergeTool(21, "/c21", folder = fake.seriesDir.uri.toString(), restored = true) shouldBe true
        fake.kept(manga) shouldBe emptyMap()
        row("/c21").read shouldBe true
    }
}
