package neiro.downloads

import eu.kanade.domain.chapter.interactor.SyncChaptersWithSource
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZoneContext
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.library.SeriesKey
import neiro.migration.DownloadFolders
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.interactor.ShouldUpdateDbChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.NoChaptersException
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.manga.model.Manga

/** Mihon's chapter refresh with the not-on-source hook, against a fake database and download folder. */
class NotOnSourceSyncTest {

    private val manga = Manga.create().copy(id = 1, source = 5, url = "/series/orbit", title = "Orbit Tales")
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
    }

    @AfterEach
    fun tearDown() {
        NotOnSource.graph = { error("no app in tests") }
    }

    private fun s(
        url: String,
        number: Number,
        group: String = "Alpha",
        name: String = "Chapter $number",
        volume: String? = null,
        language: String? = null,
    ) = SChapter.create().apply {
        this.url = url
        this.name = name
        date_upload = 1_700_000_000_000L + number.toLong()
        scanlators = listOf(group)
        this.volume = volume
        this.number = number.toString()
        this.language = language
    }

    private fun refresh(vararg chapters: SChapter): List<Chapter> =
        runBlocking { sync.await(chapters.toList(), manga, source) }

    private fun row(url: String) = fake.db.single { it.url == url }

    private val db get() = fake.db

    private val marked get() = fake.kept(manga).keys

    private val pending get() = fake.kept(manga).filterValues { it.pending }.keys

    private fun download(url: String) = fake.download(row(url))

    /** The download index as it is now, no longer following the folders. */
    private fun staleIndex() {
        fake.index = fake.folders.keys.mapTo(HashSet()) { it.removeSuffix(".cbz") }
    }

    /** Chapters 1-3 by Alpha, 2 and 3 downloaded, 2 read and bookmarked. */
    private fun start() {
        refresh(s("/c3", 3), s("/c2", 2), s("/c1", 1))
        fake.db = db.map { if (it.url == "/c2") it.copy(read = true, bookmark = true) else it }
        download("/c2")
        download("/c3")
        fake.removedIds.clear()
    }

    @Test
    fun `a dropped downloaded chapter stays marked, a dropped one without a download goes`() {
        start()
        val c1 = row("/c1").id
        refresh(s("/c3", 3))
        fake.removedIds.single() shouldBe listOf(c1)
        row("/c2").read shouldBe true
        row("/c2").bookmark shouldBe true
        marked shouldBe setOf("/c2")
    }

    @Test
    fun `a dropped chapter whose download a move takes away while the refresh waits for it stays, state and all`() {
        // Both ways a refresh renames: onto the chapter listed again under a new URL, and to the row's own name
        for (again in listOf(true, false)) {
            // Without its URL in it, a name isn't the row's own, and is the chapter's at the new URL already
            fake.hashing = again
            fake.db = emptyList()
            fake.folders.clear()
            fake.update(manga) { emptyMap() }
            start()
            val taken = fake.folderOf(row("/c2"))!!
            coEvery { downloadManager.renameChapter(any(), any(), any(), any()) } answers { fake.folders.remove(taken) }
            coEvery { fake.provider.getMangaDirName(any()) } returns "Orbit Tales"
            runBlocking(Dispatchers.Default) {
                val listed = listOfNotNull(s("/c3", 3), s("/c2-new", 2).takeIf { again }, s("/c1", 1))
                lateinit var refresh: Job
                DownloadFolders.locks.withFolders(listOf(FolderKey("", "Orbit Tales"))) {
                    refresh = launch { sync.await(listed, manga, source) }
                    delay(200)
                    fake.folders.remove(taken)
                }
                refresh.join()
            }
            withClue("listed again: $again") {
                row("/c2").read shouldBe true
                row("/c2").bookmark shouldBe true
                marked shouldBe setOf("/c2")
                fake.folderRenames.shouldBeEmpty()
                // Back again (a move undone, or its recovery), it is still the row's
                fake.folders[taken] = mockk()
                refresh(s("/c3", 3), s("/c1", 1))
                marked shouldBe setOf("/c2")
                fake.folderRenames.map { it.first } shouldBe listOf(taken).filterNot { again }
            }
            fake.folderRenames.clear()
        }
    }

    /** Fetches the details alone from a source that gives [answer] for the chapters it is handed. */
    private fun details(answer: suspend (List<SChapter>) -> List<SChapter>) = runBlocking {
        every { source.language } returns "en"
        coEvery { source.getMangaUpdate(any(), any(), any(), fetchChapters = false) } coAnswers {
            SMangaUpdate(SManga.create(), answer(secondArg()))
        }
        UpdateMangaFromRemote(
            sourceManager = mockk(),
            chapterRepository = fake.repository,
            mangaRepository = mockk(relaxed = true) { coEvery { getMangaById(any()) } returns manga },
            syncChaptersWithSource = sync,
            coverCache = mockk(relaxed = true),
            libraryPreferences = mockk(relaxed = true),
            downloadManager = downloadManager,
            previewHooks = mockk(relaxed = true),
        )(source, manga, updateDetails = true).getOrThrow().newChapters.map { it.url }
    }

    @Test
    fun `details alone change no chapters when the source hands back those it was given`() {
        start()
        refresh(s("/c3", 3))
        fake.removedIds.clear()
        details { given ->
            // Meanwhile a library update adds one
            refresh(s("/c4", 4), s("/c3", 3))
            given
        }.shouldBeEmpty()
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c4", "/c3", "/c2")
        marked shouldBe setOf("/c2")
        fake.removedIds.flatten().shouldBeEmpty()
    }

    @Test
    fun `a list the source fetched with the details is stored, and one kept stays not on source`() {
        start()
        refresh(s("/c3", 3))
        details { listOf(s("/c4", 4), s("/c3", 3)) } shouldBe listOf("/c4")
        // Or its new ones on top of what it was given
        details { given -> listOf(s("/c5", 5)) + given } shouldBe listOf("/c5")
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c5", "/c4", "/c3", "/c2")
        marked shouldBe setOf("/c2")
    }

    @Test
    fun `a refresh decides once the download index is there`() {
        start()
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
        coVerifyOrder {
            fake.cache.awaitIndex()
            fake.cache.chapterDirNames(manga.title, manga.source)
        }
    }

    @Test
    fun `refreshing again changes nothing`() {
        start()
        refresh(s("/c3", 3))
        fake.removedIds.clear()
        refresh(s("/c3", 3))
        fake.removedIds.shouldBeEmpty()
        marked shouldBe setOf("/c2")
    }

    @Test
    fun `the mark goes when the source lists the chapter again`() {
        start()
        refresh(s("/c3", 3))
        refresh(s("/c3", 3), s("/c2", 2))
        marked.shouldBeEmpty()
        fake.allRecords().shouldBeEmpty()
        row("/c2").read shouldBe true
    }

    @Test
    fun `a re-upload by the same group takes the download, read state and fetch date`() {
        start()
        val old = row("/c2")
        val c1 = row("/c1").id
        val new = refresh(s("/c3", 3), s("/c2-new", 2))
        fake.renames shouldBe listOf("/c2" to "/c2-new")
        fake.removedIds.single() shouldContainExactlyInAnyOrder listOf(c1, old.id)
        db.none { it.url == "/c2" } shouldBe true
        row("/c2-new").read shouldBe true
        row("/c2-new").bookmark shouldBe true
        row("/c2-new").dateFetch shouldBe old.dateFetch
        fake.folderOf(row("/c2-new")) shouldBe "Alpha_Chapter 2_/c2-new"
        marked.shouldBeEmpty()
        new.shouldBeEmpty()
    }

    @Test
    fun `a same-number placeholder doesn't take the download`() {
        start()
        refresh(s("/c3", 3), s("/c2-gone", 2, name = "Chapter 2 (removed)"))
        fake.renames.shouldBeEmpty()
        marked shouldBe setOf("/c2")
        fake.folderOf(row("/c2")) shouldBe "Alpha_Chapter 2_/c2"
    }

    @Test
    fun `a re-upload by another group leaves the old row marked, and Mihon's carry-over still runs`() {
        start()
        val new = refresh(s("/c3", 3), s("/c2-beta", 2, "Beta"))
        fake.renames.shouldBeEmpty()
        marked shouldBe setOf("/c2")
        row("/c2").read shouldBe true
        row("/c2-beta").read shouldBe true
        new.shouldBeEmpty()
    }

    @Test
    fun `two candidates are ambiguous`() {
        start()
        refresh(s("/c3", 3), s("/c2-a", 2), s("/c2-b", 2))
        fake.renames.shouldBeEmpty()
        marked shouldBe setOf("/c2")
    }

    @Test
    fun `a re-upload after the chapter was already marked still takes the download`() {
        start()
        refresh(s("/c3", 3))
        fake.removedIds.clear()
        refresh(s("/c3", 3), s("/c2-new", 2))
        fake.renames shouldBe listOf("/c2" to "/c2-new")
        db.none { it.url == "/c2" } shouldBe true
        row("/c2-new").read shouldBe true
        marked.shouldBeEmpty()
    }

    @Test
    fun `a rename that fails keeps the old row`() {
        start()
        fake.renameWorks = false
        refresh(s("/c3", 3), s("/c2-new", 2))
        marked shouldBe setOf("/c2")
        db.any { it.url == "/c2" } shouldBe true
    }

    @Test
    fun `renames that would take one folder name are not made`() {
        // Downloaded with hashing on, which is off now: both re-uploads would be "Alpha_Chapter 1"
        refresh(s("/v1", 1, volume = "1"), s("/v2", 1, volume = "2"))
        download("/v1")
        download("/v2")
        fake.hashing = false
        refresh(s("/v1-new", 1, volume = "1"), s("/v2-new", 1, volume = "2"))
        fake.renames.shouldBeEmpty()
        marked shouldBe setOf("/v1", "/v2")
        fake.folders.keys shouldBe setOf("Alpha_Chapter 1_/v1", "Alpha_Chapter 1_/v2")
    }

    @Test
    fun `a listed chapter sharing the folder owns it, so moved urls never double the list`() {
        // Chapter name hashing off: a folder is named by group and name only
        fake.hashing = false
        start()
        val folders = fake.folders.toMap()
        // An extension update moves every url and adds volume and language at once
        val new = refresh(
            s("/v2/c3", 3, volume = "1", language = "en"),
            s("/v2/c2", 2, volume = "1", language = "en"),
            s("/v2/c1", 1, volume = "1", language = "en"),
        )
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/v2/c3", "/v2/c2", "/v2/c1")
        marked.shouldBeEmpty()
        fake.renames.shouldBeEmpty()
        fake.folders shouldBe folders
        fake.folderOf(row("/v2/c2")) shouldBe "Alpha_Chapter 2"
        row("/v2/c2").read shouldBe true
        row("/v2/c2").bookmark shouldBe true
        new.shouldBeEmpty()
    }

    @Test
    fun `a refresh keeps a kept row whose file went until the index is rebuilt, which hides it`() {
        start()
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
        staleIndex()
        fake.seriesFolderPresent = false
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c2", "/c3")
        fake.folders.clear()
        rebuildIndex()
        marked.shouldBeEmpty()
        db.map { it.url } shouldBe listOf("/c3")
        fake.hidden(manga).keys shouldBe setOf("/c2")
    }

    @Test
    fun `unreadable storage keeps the rows, the rename waits, and the folder is never listed`() {
        fake.hashing = false
        start()
        fake.listings = 0
        // The index was built while the storage could be read
        staleIndex()
        fake.seriesFolderPresent = false
        fake.rootReadable = false
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
        pending shouldBe setOf("/c2")
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c2", "/c3")
        row("/c2").read shouldBe true
        fake.folderRenames.shouldBeEmpty()
        coEvery { fake.provider.findMangaDir(any(), any()) } throws IllegalStateException("storage")
        refresh(s("/c3", 3))
        pending shouldBe setOf("/c2")
        coEvery { fake.provider.findMangaDir(any(), any()) } answers {
            if (fake.seriesFolderPresent) fake.seriesDir else null
        }
        // Readable again: the next refresh renames it, still without a listing
        fake.seriesFolderPresent = true
        fake.rootReadable = true
        fake.index = null
        refresh(s("/c3", 3))
        fake.folderRenames shouldBe listOf("Alpha_Chapter 2" to "Alpha_Chapter 2_/c2")
        pending.shouldBeEmpty()
        fake.listings shouldBe 0
    }

    @Test
    fun `a rebuilt index without the source folder hides nothing`() {
        start()
        refresh(s("/c3", 3))
        fake.folders.clear()
        fake.indexHasSource = false
        rebuildIndex()
        marked shouldBe setOf("/c2")
        fake.hidden(manga).shouldBeEmpty()
    }

    @Test
    fun `an index rebuild that hides a kept row while a refresh runs keeps the hidden record`() {
        start()
        refresh(s("/c3", 3))
        db.single { it.url == "/c2" }.let { c2 -> fake.db = db - c2 + c2.copy(lastPageRead = 4) }
        val file = fake.folders.remove("Alpha_Chapter 2_/c2")!!
        fake.onIndexRead = { rebuildIndex() }
        refresh(s("/c3", 3))
        db.map { it.url } shouldBe listOf("/c3")
        marked.shouldBeEmpty()
        fake.hidden(manga).getValue("/c2").lastPageRead shouldBe 4
        fake.folders["Alpha_Chapter 2_/c2"] = file
        rebuildIndex()
        marked shouldBe setOf("/c2")
        row("/c2").lastPageRead shouldBe 4
    }

    @Test
    fun `an index rebuild that restores a row while a refresh runs keeps it kept`() {
        start()
        refresh(s("/c3", 3), s("/c1", 1))
        val file = fake.folders.remove("Alpha_Chapter 2_/c2")!!
        rebuildIndex()
        fake.hidden(manga).keys shouldBe setOf("/c2")
        fake.folders["Alpha_Chapter 2_/c2"] = file
        fake.onIndexRead = { rebuildIndex() }
        // Drops chapter 1, so the refresh reads the index
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
        row("/c2").read shouldBe true
        fake.hidden(manga).shouldBeEmpty()
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
    }

    @Test
    fun `a refresh whose chapter write fails writes no records either`() {
        start()
        val before = db
        val records = fake.records(manga)
        fake.failNextUpdate = true
        shouldThrow<IllegalStateException> { refresh(s("/c3", 3)) }
        db shouldBe before
        fake.records(manga) shouldBe records
        fake.removedIds.shouldBeEmpty()
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
    }

    @Test
    fun `a relisted kept row whose plain name another chapter's download has keeps its own file`() {
        fake.hashing = false
        refresh(s("/c2", 2), unnumbered("/x1", "Extra"), s("/c1", 1))
        download("/x1")
        refresh(s("/c2", 2), s("/c1", 1))
        val kept = fake.folders.getValue("Alpha_Extra_/x1")
        refresh(s("/c2", 2), unnumbered("/x3", "Extra"), s("/c1", 1))
        download("/x3")
        val listed = fake.folders.getValue("Alpha_Extra")
        fake.renames.clear()
        // Listed again, renamed by the site: Mihon's rename would take the other chapter's file
        refresh(s("/c2", 2), unnumbered("/x3", "Extra"), unnumbered("/x1", "Extra (fixed)"), s("/c1", 1))
        (fake.folders["Alpha_Extra_/x1"] === kept) shouldBe true
        (fake.folders["Alpha_Extra"] === listed) shouldBe true
        fake.renames.shouldBeEmpty()
        marked.shouldBeEmpty()
    }

    @Test
    fun `a relisted kept row's own file goes back to the plain name when it's free`() {
        fake.hashing = false
        refresh(s("/c2", 2), unnumbered("/x1", "Extra"), s("/c1", 1))
        download("/x1")
        refresh(s("/c2", 2), s("/c1", 1))
        val kept = fake.folders.getValue("Alpha_Extra_/x1")
        refresh(s("/c2", 2), unnumbered("/x1", "Extra"), s("/c1", 1))
        fake.folders.keys shouldBe setOf("Alpha_Extra")
        (fake.folders["Alpha_Extra"] === kept) shouldBe true
        marked.shouldBeEmpty()
        fake.allRecords().shouldBeEmpty()
    }

    @Test
    fun `a kept rename leaves another download's index entry that one of the kept chapter's names shares`() {
        fake.hashing = false
        refresh(s("/c3", 3), s("/c2", 2), unnumbered("/l", "Legacy 2"), s("/c1", 1))
        download("/c2")
        download("/l")
        // One of chapter 2's older names is the listed chapter's download's
        every {
            fake.provider.getValidChapterDirNames("Chapter 2", any(), match { it.removeSuffix("#") == "/c2" })
        } answers
            {
                fake.validNames(firstArg(), secondArg(), thirdArg()) + "Alpha_Legacy 2"
            }
        staleIndex()
        refresh(s("/c3", 3), unnumbered("/l", "Legacy 2"), s("/c1", 1))
        fake.folders.keys shouldContain "Alpha_Chapter 2_/c2"
        fake.index!! shouldContain "Alpha_Chapter 2_/c2"
        fake.index!! shouldContain "Alpha_Legacy 2"
    }

    @Test
    fun `a shown record whose row is gone stays through a rebuild, and only counts once its row is back`() {
        start()
        refresh(s("/c3", 3))
        // A backup's record of a chapter this database doesn't have (yet: a restore writes the records first)
        fake.update(manga) { it + ("/gone" to KeptRow()) + ("/h" to KeptRow(hidden = HiddenRow("H"))) }
        rebuildIndex()
        marked shouldBe setOf("/c2", "/gone")
        fake.hidden(manga).keys shouldBe setOf("/h")
        runBlocking { NotOnSource.markedCount(manga) } shouldBe 1
        // Also without the title's folder in the index
        fake.indexHasTitle = false
        rebuildIndex()
        marked shouldBe setOf("/c2", "/gone")
        // The restore's chapters arrive
        fake.db += row("/c2").copy(id = 99, url = "/gone")
        runBlocking { NotOnSource.markedCount(manga) } shouldBe 2
    }

    @Test
    fun `a kept row sits next to its nearest listed chapter, in the list and the reader`() {
        refresh(s("/c5", 5), s("/c4", 4), s("/c3", 3), s("/c1", 1))
        download("/c3")
        refresh(s("/c5", 5), s("/c4", 4), s("/c1", 1))
        marked shouldBe setOf("/c3")
        // New chapters shift every listed order; the kept row follows
        refresh(s("/c7", 7), s("/c6", 6), s("/c5", 5), s("/c4", 4), s("/c1", 1))
        row("/c3").sourceOrder shouldBe row("/c4").sourceOrder

        val bySource = manga.copy(chapterFlags = Manga.CHAPTER_SORTING_SOURCE)
        val list = db.sortedWith(getChapterSort(bySource, sortDescending = true)).map { it.url }
        list shouldBe listOf("/c7", "/c6", "/c5", "/c4", "/c3", "/c1")
        val reader = db.sortedWith(getChapterSort(bySource, sortDescending = false)).map { it.url }
        reader shouldBe listOf("/c1", "/c3", "/c4", "/c5", "/c6", "/c7")

        // An unchanged list stays a no-op
        fake.removedIds.clear()
        refresh(s("/c7", 7), s("/c6", 6), s("/c5", 5), s("/c4", 4), s("/c1", 1))
        fake.removedIds.shouldBeEmpty()
    }

    @Test
    fun `an empty list changes nothing`() {
        start()
        val before = db
        shouldThrow<NoChaptersException> { refresh() }
        db shouldBe before
        marked.shouldBeEmpty()
        fake.renames.shouldBeEmpty()
    }

    @Test
    fun `a truncated list keeps every download and renames nothing`() {
        refresh(*(40 downTo 1).map { s("/c$it", it) }.toTypedArray())
        (1..40 step 2).forEach { download("/c$it") }
        refresh(s("/c40", 40))
        fake.renames.shouldBeEmpty()
        marked shouldBe (1..39 step 2).map { "/c$it" }.toSet()
        db.size shouldBe 21
        // The full list back clears every mark
        refresh(*(40 downTo 1).map { s("/c$it", it) }.toTypedArray())
        marked.shouldBeEmpty()
        db.size shouldBe 40
    }

    @Test
    fun `an unnumbered kept row stays under the chapter it was under as chapters come`() {
        val extra = SChapter.create().apply {
            url = "/extra"
            name = "Extra: Beach day"
            date_upload = 1_700_000_000_010L
            scanlators = listOf("Alpha")
            number = null
        }
        refresh(*(listOf(s("/c11", 11), extra) + (10 downTo 1).map { s("/c$it", it) }).toTypedArray())
        row("/extra").isRecognizedNumber shouldBe false
        download("/extra")
        refresh(*(11 downTo 1).map { s("/c$it", it) }.toTypedArray())
        marked shouldBe setOf("/extra")
        // 20 new chapters, in two refreshes
        refresh(*(21 downTo 1).map { s("/c$it", it) }.toTypedArray())
        refresh(*(31 downTo 1).map { s("/c$it", it) }.toTypedArray())
        row("/extra").sourceOrder shouldBe row("/c11").sourceOrder

        val bySource = manga.copy(chapterFlags = Manga.CHAPTER_SORTING_SOURCE)
        val list = db.sortedWith(getChapterSort(bySource, sortDescending = true)).map { it.url }
        list.subList(list.indexOf("/c11"), list.indexOf("/c11") + 3) shouldBe listOf("/c11", "/extra", "/c10")
        val reader = db.sortedWith(getChapterSort(bySource, sortDescending = false)).map { it.url }
        reader.subList(reader.indexOf("/c10"), reader.indexOf("/c10") + 3) shouldBe listOf("/c10", "/extra", "/c11")
    }

    @Test
    fun `a re-upload rename that throws fails the refresh, and the next one hands the download over`() {
        start()
        fake.db = db.map { if (it.url == "/c3") it.copy(read = true) else it }
        var calls = 0
        coEvery { downloadManager.renameChapter(any(), any(), any(), any()) } answers {
            if (++calls == 2) error("storage gone")
            fake.rename(thirdArg(), arg(3))
        }
        val before = db
        shouldThrow<IllegalStateException> { refresh(s("/c3-new", 3), s("/c2-new", 2), s("/c1", 1)) }
        db shouldBe before
        fake.allRecords().shouldBeEmpty()
        fake.renames shouldBe listOf("/c3" to "/c3-new")
        // The next refresh: the old row's download has the re-upload's name, which takes it and the read state
        refresh(s("/c3-new", 3), s("/c2-new", 2), s("/c1", 1))
        db.none { it.url == "/c3" } shouldBe true
        fake.folderOf(row("/c3-new")) shouldBe "Alpha_Chapter 3_/c3-new"
        row("/c3-new").read shouldBe true
        fake.folderOf(row("/c2-new")) shouldBe "Alpha_Chapter 2_/c2-new"
        row("/c2-new").read shouldBe true
        marked.shouldBeEmpty()
    }

    @Test
    fun `a marked download made with hashing on keeps its row after hashing is turned off`() {
        // Two "Chapter 5" by Alpha; the one at the old url downloaded with hashing on
        refresh(s("/c5-old", 5), s("/c5", 5), s("/c4", 4))
        download("/c5-old")
        // Hashing off, the other one downloaded under the plain name, then the old one dropped
        fake.hashing = false
        download("/c5")
        fake.folders.keys shouldBe setOf("Alpha_Chapter 5_/c5-old", "Alpha_Chapter 5")
        refresh(s("/c5", 5), s("/c4", 4))
        marked shouldBe setOf("/c5-old")
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c5-old", "/c5", "/c4")
        fake.folders.keys shouldBe setOf("Alpha_Chapter 5_/c5-old", "Alpha_Chapter 5")

        // Its own folder gone, the plain one is the listed chapter's: the index rebuild hides the marked row
        fake.folders.remove("Alpha_Chapter 5_/c5-old")
        refresh(s("/c5", 5), s("/c4", 4))
        marked shouldBe setOf("/c5-old")
        rebuildIndex()
        marked.shouldBeEmpty()
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c5", "/c4")
        fake.folders.keys shouldBe setOf("Alpha_Chapter 5")
    }

    private fun unnumbered(url: String, name: String) = SChapter.create().apply {
        this.url = url
        this.name = name
        date_upload = 1_700_000_000_000L
        scanlators = listOf("Alpha")
        number = null
    }

    @Test
    fun `a kept download takes the name only its url gives, so a later chapter of the same name never shares it`() {
        fake.hashing = false
        refresh(s("/c2", 2), unnumbered("/x1", "Extra"), s("/c1", 1))
        download("/x1")
        fake.db = db.map { if (it.url == "/x1") it.copy(read = true, bookmark = true) else it }
        refresh(s("/c2", 2), s("/c1", 1))
        marked shouldBe setOf("/x1")
        fake.folderRenames shouldBe listOf("Alpha_Extra" to "Alpha_Extra_/x1")
        fake.folderOf(row("/x1")) shouldBe "Alpha_Extra_/x1"
        coVerify { fake.cache.addChapter("Alpha_Extra_/x1", any(), manga) }

        // A new, different "Extra" by the same group: nothing of the kept row's under its name
        refresh(s("/c3", 3), unnumbered("/x2", "Extra"), s("/c2", 2), s("/c1", 1))
        marked shouldBe setOf("/x1")
        row("/x1").read shouldBe true
        row("/x1").bookmark shouldBe true
        row("/x2").read shouldBe false
        fake.folderOf(row("/x2")) shouldBe null
        // Its own download goes under the plain name, next to the kept one
        download("/x2")
        refresh(s("/c3", 3), unnumbered("/x2", "Extra"), s("/c2", 2), s("/c1", 1))
        marked shouldBe setOf("/x1")
        fake.folders.keys shouldBe setOf("Alpha_Extra_/x1", "Alpha_Extra")
        fake.folderRenames.size shouldBe 1
    }

    @Test
    fun `a kept cbz keeps its extension`() {
        fake.hashing = false
        refresh(s("/c3", 3), s("/c2", 2), s("/c1", 1))
        fake.download(row("/c2"), cbz = true)
        refresh(s("/c3", 3), s("/c1", 1))
        marked shouldBe setOf("/c2")
        fake.folders.keys shouldBe setOf("Alpha_Chapter 2_/c2.cbz")
        fake.folderOf(row("/c2")) shouldBe "Alpha_Chapter 2_/c2.cbz"
    }

    @Test
    fun `a kept download that couldn't be renamed is renamed on a later refresh`() {
        fake.hashing = false
        start()
        fake.renameWorks = false
        refresh(s("/c3", 3), s("/c1", 1))
        marked shouldBe setOf("/c2")
        pending shouldBe setOf("/c2")
        fake.folders.keys shouldBe setOf("Alpha_Chapter 2", "Alpha_Chapter 3")
        refresh(s("/c3", 3), s("/c1", 1))
        marked shouldBe setOf("/c2")
        pending shouldBe setOf("/c2")
        fake.renameWorks = true
        refresh(s("/c3", 3), s("/c1", 1))
        fake.folders.keys shouldBe setOf("Alpha_Chapter 2_/c2", "Alpha_Chapter 3")
        row("/c2").read shouldBe true
        pending.shouldBeEmpty()
        fake.allRecords().keys shouldBe setOf(SeriesKey.of(manga))
    }

    @Test
    fun `a kept row whose rename is pending stays when a different chapter of the same name is listed`() {
        fake.hashing = false
        refresh(s("/c2", 2), unnumbered("/x1", "Extra"), s("/c1", 1))
        download("/x1")
        fake.db = db.map { if (it.url == "/x1") it.copy(read = true) else it }
        fake.renameWorks = false
        refresh(s("/c2", 2), s("/c1", 1))
        pending shouldBe setOf("/x1")
        // A new, different "Extra" finds the plain folder; the pending kept row keeps it
        refresh(s("/c2", 2), unnumbered("/x2", "Extra"), s("/c1", 1))
        refresh(s("/c2", 2), unnumbered("/x2", "Extra"), s("/c1", 1))
        marked shouldBe setOf("/x1")
        pending shouldBe setOf("/x1")
        row("/x1").read shouldBe true
        fake.folders.keys shouldBe setOf("Alpha_Extra")
        fake.renameWorks = true
        refresh(s("/c2", 2), unnumbered("/x2", "Extra"), s("/c1", 1))
        marked shouldBe setOf("/x1")
        pending.shouldBeEmpty()
        fake.folders.keys shouldBe setOf("Alpha_Extra_/x1")
        fake.folderOf(row("/x2")) shouldBe null
        row("/x2").read shouldBe false
    }

    @Test
    fun `two dropped rows on one folder, one takes the file and the other goes`() {
        fake.hashing = false
        refresh(s("/c2", 2), unnumbered("/x1", "Extra"), unnumbered("/x2", "Extra"), s("/c1", 1))
        download("/x1")
        fake.folders.keys shouldBe setOf("Alpha_Extra")
        val x2 = row("/x2").id
        refresh(s("/c2", 2), s("/c1", 1))
        // The older row (lower id) has it: same name, nothing else tells them apart
        (row("/x1").id < x2) shouldBe true
        marked shouldBe setOf("/x1")
        fake.removedIds.last() shouldBe listOf(x2)
        fake.folders.keys shouldBe setOf("Alpha_Extra_/x1")
        refresh(s("/c2", 2), s("/c1", 1))
        marked shouldBe setOf("/x1")
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c2", "/x1", "/c1")
    }

    @Test
    fun `mihon's rename of a listed chapter never replaces a kept download`() {
        fake.hashing = false
        refresh(s("/c2", 2), unnumbered("/x1", "Extra"), unnumbered("/y", "Bonus"))
        download("/x1")
        download("/y")
        val extra = fake.folders.getValue("Alpha_Extra")
        val bonus = fake.folders.getValue("Alpha_Bonus")
        // "Extra" dropped while the listed "Bonus" is renamed to "Extra" in the same refresh
        refresh(s("/c2", 2), unnumbered("/y", "Extra"))
        marked shouldBe setOf("/x1")
        fake.folders.keys shouldBe setOf("Alpha_Extra_/x1", "Alpha_Extra")
        (fake.folders["Alpha_Extra_/x1"] === extra) shouldBe true
        (fake.folders["Alpha_Extra"] === bonus) shouldBe true
        // The kept download took its own name before Mihon's loop, which then renamed "Bonus" as it does
        fake.renames shouldBe listOf("/y" to "/y")
        fake.folderOf(row("/y")) shouldBe "Alpha_Extra"
    }

    @Test
    fun `mihon's rename of a listed chapter waits while a kept download can't take its own name`() {
        fake.hashing = false
        refresh(s("/c2", 2), unnumbered("/x1", "Extra"), unnumbered("/y", "Bonus"))
        download("/x1")
        download("/y")
        val extra = fake.folders.getValue("Alpha_Extra")
        val bonus = fake.folders.getValue("Alpha_Bonus")
        fake.renameWorks = false
        refresh(s("/c2", 2), unnumbered("/y", "Extra"))
        pending shouldBe setOf("/x1")
        fake.renames.shouldBeEmpty()
        (fake.folders["Alpha_Extra"] === extra) shouldBe true
        (fake.folders["Alpha_Bonus"] === bonus) shouldBe true
    }

    @Test
    fun `a kept row listed again at a new url hands its folder over`() {
        fake.hashing = false
        start()
        refresh(s("/c3", 3), s("/c1", 1))
        marked shouldBe setOf("/c2")
        refresh(s("/c3", 3), s("/c2-new", 2), s("/c1", 1))
        marked.shouldBeEmpty()
        db.none { it.url == "/c2" } shouldBe true
        fake.folderOf(row("/c2-new")) shouldBe "Alpha_Chapter 2"
        fake.renames shouldBe listOf("/c2" to "/c2-new")
    }

    @Test
    fun `a re-upload rename never moves a listed chapter's folder`() {
        // Two "Chapter 5" by Alpha: the one at /a downloaded with hashing on, the one at /c plain after hashing went off
        refresh(s("/a", 5, name = "Chapter 5"), s("/c", 5, name = "Chapter 5"), s("/c4", 4))
        download("/a")
        fake.hashing = false
        download("/c")
        // /a is re-uploaded as "Ch. 5", whose folder name nothing has yet
        refresh(s("/n", 5, name = "Ch. 5"), s("/c", 5, name = "Chapter 5"), s("/c4", 4))
        fake.renames.shouldBeEmpty()
        fake.folders.keys shouldBe setOf("Alpha_Chapter 5_/a", "Alpha_Chapter 5")
        marked shouldBe setOf("/a")
    }

    private val bySource = manga.copy(chapterFlags = Manga.CHAPTER_SORTING_SOURCE)
    private fun listOrder() = db.sortedWith(getChapterSort(bySource, sortDescending = true)).map { it.url }
    private fun readerOrder() = db.sortedWith(getChapterSort(bySource, sortDescending = false)).map { it.url }

    @Test
    fun `two unnumbered kept rows under one chapter keep their order both ways`() {
        refresh(s("/c3", 3), unnumbered("/x2", "Extra 2"), unnumbered("/x1", "Extra 1"), s("/c2", 2), s("/c1", 1))
        // Fetched in the order the source lists them, newest first, as Mihon's dates say
        download("/x1")
        download("/x2")
        refresh(s("/c3", 3), s("/c2", 2), s("/c1", 1))
        marked shouldBe setOf("/x1", "/x2")
        row("/x1").sourceOrder shouldBe row("/x2").sourceOrder
        listOrder() shouldBe listOf("/c3", "/x2", "/x1", "/c2", "/c1")
        readerOrder() shouldBe listOf("/c1", "/c2", "/x1", "/x2", "/c3")
        refresh(s("/c4", 4), s("/c3", 3), s("/c2", 2), s("/c1", 1))
        listOrder() shouldBe listOf("/c4", "/c3", "/x2", "/x1", "/c2", "/c1")
        readerOrder() shouldBe listOf("/c1", "/c2", "/x1", "/x2", "/c3", "/c4")
    }

    @Test
    fun `an unnumbered kept row at the top stays above the chapter below it, and under newer ones`() {
        refresh(unnumbered("/x", "Extra"), s("/c2", 2), s("/c1", 1))
        download("/x")
        refresh(s("/c2", 2), s("/c1", 1))
        row("/x").sourceOrder shouldBe -1
        listOrder() shouldBe listOf("/x", "/c2", "/c1")
        readerOrder() shouldBe listOf("/c1", "/c2", "/x")
        fake.removedIds.clear()
        refresh(s("/c2", 2), s("/c1", 1))
        fake.removedIds.shouldBeEmpty()

        refresh(s("/c4", 4), s("/c3", 3), s("/c2", 2), s("/c1", 1))
        listOrder() shouldBe listOf("/c4", "/c3", "/x", "/c2", "/c1")
        readerOrder() shouldBe listOf("/c1", "/c2", "/x", "/c3", "/c4")
        refresh(s("/c4", 4), s("/c3", 3), s("/c2", 2), s("/c1", 1))
        listOrder() shouldBe listOf("/c4", "/c3", "/x", "/c2", "/c1")
    }

    @Test
    fun `a refresh never lists the folder, so a short storage access listing changes nothing`() {
        start()
        fake.tree = true
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
        fake.emptyListings = 1
        fake.listings = 0
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
        fake.listings shouldBe 0
        fake.hidden(manga).shouldBeEmpty()
    }

    /** The download index rebuilt from the folder, as Mihon's reindex does. */
    private fun rebuildIndex(live: Boolean = true) {
        if (live) fake.index = null
        if (manga !in fake.mangas) fake.mangas += manga
        runBlocking { NotOnSource.onIndexRebuilt(fake.cache) }
    }

    @Test
    fun `a kept row whose file goes leaves the list, and comes back as it was once the index finds the file`() {
        start()
        db.single { it.url == "/c2" }.let { c2 -> fake.db = db - c2 + c2.copy(lastPageRead = 7) }
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
        val before = row("/c2")
        // Moved off the storage (a card taken out): a refresh goes by the index, the rebuild sees it
        staleIndex()
        val file = fake.folders.remove("Alpha_Chapter 2_/c2")!!
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
        rebuildIndex()
        db.map { it.url } shouldBe listOf("/c3")
        marked.shouldBeEmpty()
        fake.hidden(manga).getValue("/c2").let {
            it.read shouldBe true
            it.bookmark shouldBe true
            it.lastPageRead shouldBe 7
        }
        // Back on the storage: a refresh doesn't look for it, the index rebuild does
        staleIndex()
        fake.folders["Alpha_Chapter 2_/c2"] = file
        refresh(s("/c3", 3))
        db.map { it.url } shouldBe listOf("/c3")
        rebuildIndex()
        marked shouldBe setOf("/c2")
        fake.hidden(manga).shouldBeEmpty()
        // The database keeps times to the millisecond
        row("/c2").let {
            it.dateFetch.toEpochMilliseconds() shouldBe before.dateFetch.toEpochMilliseconds()
            it.copy(id = before.id, dateFetch = before.dateFetch) shouldBe before
        }
        // And stays on the next refresh, as any kept row
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
    }

    @Test
    fun `a hidden row's record goes when the source lists the chapter again`() {
        start()
        refresh(s("/c3", 3))
        fake.folders.remove("Alpha_Chapter 2_/c2")
        rebuildIndex()
        fake.hidden(manga).keys shouldBe setOf("/c2")
        refresh(s("/c3", 3), s("/c2", 2))
        fake.allRecords().shouldBeEmpty()
        marked.shouldBeEmpty()
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c3", "/c2")
        // The index finding the file later adds nothing twice
        fake.download(row("/c2"))
        rebuildIndex()
        db.count { it.url == "/c2" } shouldBe 1
    }

    @Test
    fun `the index brings back only a hidden row's own file, never one of a shared name`() {
        fake.hashing = false
        start()
        refresh(s("/c3", 3))
        fake.folders.keys shouldContain "Alpha_Chapter 2_/c2"
        fake.folders.remove("Alpha_Chapter 2_/c2")
        rebuildIndex()
        fake.hidden(manga).keys shouldBe setOf("/c2")
        // Another chapter of the same name downloads under the plain name
        fake.folders["Alpha_Chapter 2"] = mockk()
        rebuildIndex()
        marked.shouldBeEmpty()
        fake.hidden(manga).keys shouldBe setOf("/c2")
    }

    @Test
    fun `a pending row without its file is hidden by the rebuild, and never restored onto a listed chapter's file`() {
        fake.hashing = false
        start()
        fake.renameWorks = false
        refresh(s("/c3", 3), s("/c1", 1))
        pending shouldBe setOf("/c2")
        fake.folders.remove("Alpha_Chapter 2")
        refresh(s("/c3", 3), s("/c1", 1))
        pending shouldBe setOf("/c2")
        rebuildIndex()
        marked.shouldBeEmpty()
        fake.hidden(manga).keys shouldBe setOf("/c2")
        // A listed chapter of the same name downloads under the plain name
        refresh(s("/c3", 3), s("/other", 2), s("/c1", 1))
        download("/other")
        rebuildIndex()
        fake.hidden(manga).keys shouldBe setOf("/c2")
        db.none { it.url == "/c2" } shouldBe true
    }

    @Test
    fun `a hidden pending row comes back onto its shared-name file once the index has it`() {
        fake.hashing = false
        start()
        fake.renameWorks = false
        refresh(s("/c3", 3), s("/c1", 1))
        pending shouldBe setOf("/c2")
        val file = fake.folders.remove("Alpha_Chapter 2")!!
        rebuildIndex()
        fake.hidden(manga).keys shouldBe setOf("/c2")
        fake.folders["Alpha_Chapter 2"] = file
        rebuildIndex()
        marked shouldBe setOf("/c2")
        pending shouldBe setOf("/c2")
        row("/c2").read shouldBe true
        fake.hidden(manga).shouldBeEmpty()
    }

    @Test
    fun `a rebuild leaves the kept rows of a title whose folder the index doesn't have`() {
        start()
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
        // The title changed and its folder couldn't be renamed: the index has the folder under the old name
        fake.indexHasTitle = false
        rebuildIndex()
        marked shouldBe setOf("/c2")
        fake.hidden(manga).shouldBeEmpty()
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c2", "/c3")
    }

    @Test
    fun `a rebuild deletes only rows whose record it hid`() {
        start()
        refresh(s("/c3", 3))
        fake.folders.remove("Alpha_Chapter 2_/c2")
        // A refresh lists the chapter again and drops its record while the rebuild runs
        fake.onIndexRead = { fake.update(manga) { it - "/c2" } }
        rebuildIndex()
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c2", "/c3")
        fake.allRecords().shouldBeEmpty()
    }

    @Test
    fun `an index built while the downloads folder was missing drops no row`() {
        start()
        refresh(s("/c3", 3))
        marked shouldBe setOf("/c2")
        fake.removedIds.clear()
        // Built with the storage missing (a card not mounted)
        fake.indexHasSource = false
        fake.rootListed = false
        refresh(s("/c4", 4))
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c2", "/c3", "/c4")
        fake.removedIds.single().shouldBeEmpty()
        marked shouldBe setOf("/c2")
        row("/c2").read shouldBe true
        // The next refresh with a good index decides
        fake.indexHasSource = true
        fake.rootListed = true
        refresh(s("/c4", 4))
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c2", "/c3", "/c4")
        marked shouldBe setOf("/c2", "/c3")
    }

    @Test
    fun `a pending rename leaves a folder and a cbz of the same name alone`() {
        fake.hashing = false
        refresh(s("/c2", 2), unnumbered("/x1", "Extra"), s("/c1", 1))
        fake.download(row("/x1"), cbz = true)
        fake.renameWorks = false
        refresh(s("/c2", 2), s("/c1", 1))
        pending shouldBe setOf("/x1")
        // A different "Extra" listed and downloaded as a folder, its name the cbz's without the extension
        refresh(s("/c2", 2), unnumbered("/x2", "Extra"), s("/c1", 1))
        download("/x2")
        fake.renameWorks = true
        refresh(s("/c2", 2), unnumbered("/x2", "Extra"), s("/c1", 1))
        fake.folderRenames.shouldBeEmpty()
        fake.folders.keys shouldBe setOf("Alpha_Extra.cbz", "Alpha_Extra")
        pending shouldBe setOf("/x1")
    }

    @Test
    fun `a rename that lands under another name is undone and tried again`() {
        fake.hashing = false
        start()
        var landed = false
        fake.renameLandsAs = { to -> if (!landed && to.endsWith("/c2")) "$to (1)".also { landed = true } else to }
        refresh(s("/c3", 3), s("/c1", 1))
        marked shouldBe setOf("/c2")
        pending shouldBe setOf("/c2")
        fake.folders.keys shouldBe setOf("Alpha_Chapter 2", "Alpha_Chapter 3")
        refresh(s("/c3", 3), s("/c1", 1))
        pending.shouldBeEmpty()
        fake.folders.keys shouldBe setOf("Alpha_Chapter 2_/c2", "Alpha_Chapter 3")
    }

    @Test
    fun `a kept row never takes a later same-named chapter's download, nor after its own file is gone`() {
        fake.hashing = false
        refresh(s("/c2", 2), unnumbered("/x1", "Extra"), unnumbered("/x2", "Extra"), s("/c1", 1))
        download("/x1")
        val kept = fake.folders.getValue("Alpha_Extra")
        refresh(s("/c2", 2), s("/c1", 1))
        marked shouldBe setOf("/x1")
        pending.shouldBeEmpty()
        // A newer "Extra" by the same group is listed and downloaded under the plain name
        refresh(s("/c3", 3), unnumbered("/x3", "Extra"), s("/c2", 2), s("/c1", 1))
        download("/x3")
        val listed = fake.folders.getValue("Alpha_Extra")
        refresh(s("/c3", 3), unnumbered("/x3", "Extra"), s("/c2", 2), s("/c1", 1))
        (fake.folders["Alpha_Extra_/x1"] === kept) shouldBe true
        (fake.folders["Alpha_Extra"] === listed) shouldBe true
        fake.folders.keys shouldBe setOf("Alpha_Extra_/x1", "Alpha_Extra")
        marked shouldBe setOf("/x1")

        // The kept file deleted outside the app: the kept row doesn't take the listed chapter's download
        fake.folders.remove("Alpha_Extra_/x1")
        refresh(s("/c3", 3), unnumbered("/x3", "Extra"), s("/c2", 2), s("/c1", 1))
        rebuildIndex()
        marked.shouldBeEmpty()
        fake.hidden(manga).keys shouldBe setOf("/x1")
        fake.folders.keys shouldBe setOf("Alpha_Extra")
        db.map { it.url } shouldContainExactlyInAnyOrder listOf("/c3", "/x3", "/c2", "/c1")
    }

    @Test
    fun `a group capitalisation change renames the downloads as mihon does`() {
        fake.hashing = false
        fake.caseInsensitive = true
        refresh(s("/c3", 3, "alpha"), s("/c2", 2, "alpha"), s("/c1", 1, "alpha"))
        download("/c2")
        download("/c3")
        // A kept chapter of the same name next to them
        refresh(s("/c3", 3, "alpha"), s("/c2", 2, "alpha"), s("/c1", 1, "alpha"), s("/k2", 2, "Alpha"))
        fake.download(row("/k2").copy(url = "/k2"))
        fake.folders.remove("Alpha_Chapter 2")
        fake.folders["Alpha_Chapter 2_/k2"] = mockk()
        refresh(s("/c3", 3, "alpha"), s("/c2", 2, "alpha"), s("/c1", 1, "alpha"))
        marked shouldBe setOf("/k2")
        fake.renames.clear()
        refresh(s("/c3", 3, "Alpha"), s("/c2", 2, "Alpha"), s("/c1", 1, "Alpha"))
        fake.renames shouldContainExactlyInAnyOrder listOf("/c3" to "/c3", "/c2" to "/c2")
        fake.folders.keys shouldBe setOf("Alpha_Chapter 3", "Alpha_Chapter 2", "Alpha_Chapter 2_/k2")
        marked shouldBe setOf("/k2")
    }

    @Test
    fun `a swap of two listed chapters' names is left to mihon`() {
        fake.hashing = false
        start()
        download("/c1")
        // Chapter 3 dropped with its download, so the refresh has a kept chapter
        refresh(s("/c2", 1, name = "Chapter 1"), s("/c1", 2, name = "Chapter 2"))
        fake.renames shouldContainExactlyInAnyOrder listOf("/c2" to "/c2", "/c1" to "/c1")
        marked shouldBe setOf("/c3")
    }

    @Test
    fun `a renumbering chain that doesn't touch a kept download is left to mihon`() {
        fake.hashing = false
        refresh(s("/c3", 3), s("/c2", 2), s("/c1", 1))
        download("/c2")
        download("/c3")
        // Chapter 1 (never downloaded) dropped, the others renumbered down
        refresh(s("/c3", 2), s("/c2", 1))
        fake.renames shouldBe listOf("/c3" to "/c3", "/c2" to "/c2")
        marked.shouldBeEmpty()
    }

    @Test
    fun `a renumbering chain onto a kept download leaves it alone, the rest is mihon's`() {
        fake.hashing = false
        refresh(s("/c3", 3), s("/c2", 2), s("/c1", 1))
        listOf("/c1", "/c2", "/c3").forEach(::download)
        val (f1, f2, f3) = listOf("Alpha_Chapter 1", "Alpha_Chapter 2", "Alpha_Chapter 3").map(fake.folders::getValue)
        // Chapter 1 dropped with its download, 2 and 3 renumbered down
        refresh(s("/c3", 2), s("/c2", 1))
        marked shouldBe setOf("/c1")
        pending.shouldBeEmpty()
        (fake.folders["Alpha_Chapter 1_/c1"] === f1) shouldBe true
        // Mihon's two renames, as without a kept chapter: 3 onto 2's name while 2 is still there fails, as in Mihon
        fake.renames shouldBe listOf("/c3" to "/c3", "/c2" to "/c2")
        (fake.folders["Alpha_Chapter 1"] === f2) shouldBe true
        (fake.folders["Alpha_Chapter 3"] === f3) shouldBe true
        fake.folders.size shouldBe 3
    }

    @Test
    fun `a renumbering chain onto a pending kept download stops there`() {
        fake.hashing = false
        refresh(s("/c3", 3), s("/c2", 2), s("/c1", 1))
        listOf("/c1", "/c2", "/c3").forEach(::download)
        val (f1, f2, f3) = listOf("Alpha_Chapter 1", "Alpha_Chapter 2", "Alpha_Chapter 3").map(fake.folders::getValue)
        fake.renameWorks = false
        refresh(s("/c3", 2), s("/c2", 1))
        pending shouldBe setOf("/c1")
        // 2 onto the kept file's name is held back; 3 onto 2's name is Mihon's (its rename fails as 2's file is there)
        fake.renames shouldBe listOf("/c3" to "/c3")
        (fake.folders["Alpha_Chapter 1"] === f1) shouldBe true
        (fake.folders["Alpha_Chapter 2"] === f2) shouldBe true
        (fake.folders["Alpha_Chapter 3"] === f3) shouldBe true
        fake.folderOf(row("/c1")) shouldBe "Alpha_Chapter 1"
    }

    @Test
    fun `a re-upload rename is confirmed by name when the old handle survives it`() {
        start()
        fake.handlesSurviveRename = true
        refresh(s("/c3", 3), s("/c2-new", 2))
        fake.renames shouldBe listOf("/c2" to "/c2-new")
        db.none { it.url == "/c2" } shouldBe true
        row("/c2-new").read shouldBe true
        marked.shouldBeEmpty()
    }
}
