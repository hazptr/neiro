package neiro.downloads

import eu.kanade.domain.download.interactor.DeleteDownload
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadPendingDeleter
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZoneContext
import neiro.migration.DownloadFolders
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager

/** The hooks in Mihon's download code, called the way the app calls them. */
@OptIn(ExperimentalCoroutinesApi::class)
class NotOnSourceHooksTest {

    private val manga = Manga.create().copy(id = 1, source = 5, url = "/series/orbit", title = "Orbit Tales")
    private val source = mockk<HttpSource>(relaxed = true) { every { id } returns 5L }
    private val fake = FakeDownloads()

    private fun chapter(id: Long, url: String) = Chapter.create().copy(
        id = id,
        mangaId = manga.id,
        url = url,
        name = "Chapter $id",
        number = "$id",
        scanlators = listOf("Alpha"),
    )

    /** 1 marked and downloaded, 2 downloaded, 3 marked and downloaded, 4 marked without a download. */
    private val c1 = chapter(1, "/c1")
    private val c2 = chapter(2, "/c2")
    private val c3 = chapter(3, "/c3")
    private val c4 = chapter(4, "/c4")

    private val sourceManager = mockk<SourceManager> { coEvery { get(5L) } returns source }
    private val pendingDeleter = mockk<DownloadPendingDeleter>(relaxed = true)
    private val downloader = mockk<Downloader>(relaxed = true) {
        every { queueState } returns MutableStateFlow(emptyList())
        every { isRunning } returns true
    }
    private val chapters = mutableMapOf<Long, Chapter>()
    private val cache = mockk<DownloadCache>(relaxed = true)
    private var removeBookmarked = true

    private val downloadManager = DownloadManager(
        context = mockk(relaxed = true),
        provider = fake.provider,
        cache = cache,
        getCategories = mockk { coEvery { await(any<Long>()) } returns emptyList() },
        getManga = mockk { coEvery { await(manga.id) } returns manga },
        getChapter = mockk { coEvery { await(any<Long>()) } answers { chapters[firstArg()] } },
        sourceManager = sourceManager,
        downloadPreferences = mockk {
            every { removeExcludeCategories } returns mockk { every { get() } returns emptySet() }
            every { removeBookmarkedChapters } returns mockk { every { get() } answers { removeBookmarked } }
        },
        downloader = downloader,
        pendingDeleter = pendingDeleter,
        neiroQueue = mockk(relaxed = true),
        seriesFiles = SeriesFiles(fake.provider, cache, downloader),
    )

    @BeforeEach
    fun setUp() {
        NotOnSource.graph = { fake.graph(downloadManager) }
        NotOnSource.ifIdle = { _, block ->
            block()
            true
        }
        fake.db = listOf(c1, c2, c3, c4)
        listOf(c1, c2, c3, c4).forEach { chapters[it.id] = it }
        listOf(c1, c2, c3).forEach(fake::download)
        fake.keep(manga, setOf("/c1", "/c3", "/c4"))
    }

    @AfterEach
    fun tearDown() {
        NotOnSource.graph = { error("no app in tests") }
    }

    private val marked get() = fake.kept(manga).keys
    private val rows get() = fake.db.map { it.url }

    @Test
    fun `deleting a marked chapter's download removes its row`() {
        runBlocking { downloadManager.deleteChapters(listOf(c1, c2), manga, source) }
        // Or what is being downloaded would start again
        coVerify(exactly = 0) { downloader.dequeue(any()) }
        fake.folderOf(c1) shouldBe null
        fake.folderOf(c2) shouldBe null
        rows shouldContainExactlyInAnyOrder listOf("/c2", "/c3", "/c4")
        marked shouldBe setOf("/c3", "/c4")
    }

    @Test
    fun `a failed delete keeps the row and the mark, and the row still shows as downloaded`() {
        fake.deleteWorks = false
        runBlocking { downloadManager.deleteChapters(listOf(c1), manga, source) }
        rows shouldContainExactlyInAnyOrder listOf("/c1", "/c2", "/c3", "/c4")
        marked shouldBe setOf("/c1", "/c3", "/c4")
        coVerify { cache.addChapter("Alpha_Chapter 1_/c1", any(), manga) }
    }

    @Test
    fun `a marked chapter without a download leaves the list when the storage shows it has none`() {
        runBlocking { downloadManager.deleteChapters(listOf(c4), manga, source) }
        rows shouldContainExactlyInAnyOrder listOf("/c1", "/c2", "/c3")
        marked shouldBe setOf("/c1", "/c3")
        fake.folders.size shouldBe 3
    }

    @Test
    fun `a marked chapter without a download leaves the list when its series folder is gone`() {
        fake.seriesFolderPresent = false
        runBlocking { downloadManager.deleteChapters(listOf(c1), manga, source) }
        rows shouldContainExactlyInAnyOrder listOf("/c2", "/c3", "/c4")
        marked shouldBe setOf("/c3", "/c4")
    }

    @Test
    fun `a marked chapter without a download stays while the storage can't be read`() {
        fake.rootReadable = false
        runBlocking { downloadManager.deleteChapters(listOf(c4), manga, source) }
        fake.rootReadable = true
        fake.seriesFolderListable = false
        runBlocking { downloadManager.deleteChapters(listOf(c4), manga, source) }
        fake.seriesFolderListable = true
        fake.seriesFolderReadable = false
        runBlocking { downloadManager.deleteChapters(listOf(c4), manga, source) }
        rows shouldContainExactlyInAnyOrder listOf("/c1", "/c2", "/c3", "/c4")
        marked shouldBe setOf("/c1", "/c3", "/c4")
    }

    @Test
    fun `the user's delete of a bookmarked marked chapter goes ahead whatever the delete settings`() {
        removeBookmarked = false
        val b1 = c1.copy(bookmark = true)
        val b2 = c2.copy(bookmark = true)
        runBlocking { downloadManager.deleteChapters(listOf(b1, b2), manga, source) }
        fake.folderOf(c1) shouldBe null
        fake.folderOf(c2) shouldBe "Alpha_Chapter 2_/c2"
        rows shouldContainExactlyInAnyOrder listOf("/c2", "/c3", "/c4")
    }

    @Test
    fun `deleting a marked download never touches the folder of a listed chapter of the same name`() {
        // Marked "Chapter 5" downloaded with hashing on; hashing off, the listed "Chapter 5" downloaded plain
        val marked5 = chapter(5, "/c5-old").copy(name = "Chapter 5")
        val listed5 = chapter(6, "/c5").copy(name = "Chapter 5", number = "5")
        fake.download(marked5)
        fake.hashing = false
        fake.download(listed5)
        fake.db += listOf(marked5, listed5)
        fake.keep(manga, marked + "/c5-old")
        runBlocking { downloadManager.deleteChapters(listOf(marked5), manga, source) }
        fake.folders.keys shouldContainExactlyInAnyOrder
            listOf("Alpha_Chapter 1_/c1", "Alpha_Chapter 2_/c2", "Alpha_Chapter 3_/c3", "Alpha_Chapter 5")
        rows shouldContainExactlyInAnyOrder listOf("/c1", "/c2", "/c3", "/c4", "/c5")
        coVerify { cache.addChapter("Alpha_Chapter 5", any(), manga) }

        // A second marked "Chapter 5" without a folder of its own: its row goes, the listed folder stays
        val other5 = chapter(7, "/c5-older").copy(name = "Chapter 5", number = "5")
        fake.db += other5
        fake.keep(manga, marked + "/c5-older")
        runBlocking { downloadManager.deleteChapters(listOf(other5), manga, source) }
        fake.folders.keys shouldContain "Alpha_Chapter 5"
        rows shouldContainExactlyInAnyOrder listOf("/c1", "/c2", "/c3", "/c4", "/c5")
    }

    @Test
    fun `deleting the series' downloads removes the marked rows, and the hidden ones' records`() {
        hideOne()
        runBlocking { downloadManager.deleteManga(manga, source) }
        fake.folders.isEmpty() shouldBe true
        rows shouldContainExactlyInAnyOrder listOf("/c2")
        marked shouldBe emptySet()
        fake.allRecords().isEmpty() shouldBe true
    }

    @Test
    fun `a failed series delete keeps the marked rows and the hidden ones`() {
        hideOne()
        fake.deleteWorks = false
        runBlocking { downloadManager.deleteManga(manga, source) }
        // 4 had no download to begin with
        rows shouldContainExactlyInAnyOrder listOf("/c1", "/c2", "/c3")
        marked shouldBe setOf("/c1", "/c3")
        fake.hidden(manga).keys shouldBe setOf("/h1")
    }

    @Test
    fun `deleting one chapter keeps the hidden rows`() {
        hideOne()
        runBlocking { downloadManager.deleteChapters(listOf(c1), manga, source) }
        marked shouldBe setOf("/c3", "/c4")
        fake.hidden(manga).keys shouldBe setOf("/h1")
    }

    @Test
    fun `delete after reading the last download in the folder keeps the hidden rows, and reindex brings them back`() {
        fake.folders.clear()
        fake.download(c2)
        fake.update(manga) { mapOf("/h1" to KeptRow(hidden = HiddenRow("Extra", read = true))) }
        every { pendingDeleter.getPendingChapters() } returns mapOf(manga to listOf(c2))
        runBlocking { downloadManager.deletePendingChapters() }
        // The emptied folder went with it
        fake.seriesFolderPresent shouldBe false
        fake.hidden(manga).keys shouldBe setOf("/h1")
        // The file comes back and the index is rebuilt
        fake.seriesFolderPresent = true
        fake.folders["Extra_/h1"] = mockk()
        fake.mangas += manga
        runBlocking { NotOnSource.onIndexRebuilt(fake.cache) }
        fake.db.single { it.url == "/h1" }.read shouldBe true
        marked shouldContain "/h1"
    }

    @Test
    fun `a delete that can't work out the kept files deletes nothing`() {
        val (_, listed5) = pendingKept()
        coEvery { fake.provider.findMangaDir(any(), any()) } throws IllegalStateException("storage")
        runBlocking { downloadManager.deleteChapters(listOf(listed5), manga, source) }
        fake.folders.keys shouldContain "Alpha_Chapter 5"
        rows shouldContain "/c5-old"
    }

    @Test
    fun `a chapter refresh's rename waits for a move of the series' folder, but not for Local source's`() {
        every { fake.provider.getSourceDirName(any()) } returns "Moonrise (EN)"
        every { fake.provider.getMangaDirName(any()) } answers { firstArg() }
        // Its first look at the folder; it ends there
        coEvery { fake.provider.getMangaDir(any(), any()) } returns Result.failure(java.io.IOException())
        fun renameWhileHeld(held: FolderRef, chapter: Chapter): Boolean = runBlocking(Dispatchers.Default) {
            DownloadFolders.locks.withFolders(listOf(FolderKey(held.source, held.series))) {
                val rename = launch {
                    downloadManager.renameChapter(source, manga, chapter, chapter.copy(name = "New ${chapter.name}"))
                }
                delay(200)
                !rename.isCompleted
            }
        }
        renameWhileHeld(FolderRef("Moonrise (EN)", manga.title), c2) shouldBe true
        renameWhileHeld(FolderRef.local(manga.title), c1) shouldBe false
    }

    /** A kept row whose file the app couldn't see: out of the list, its record hidden. */
    private fun hideOne() = fake.update(manga) { it + ("/h1" to KeptRow(hidden = HiddenRow("Extra"))) }

    @Test
    fun `delete after reading skips marked chapters`() {
        every { pendingDeleter.getPendingChapters() } returns mapOf(manga to listOf(c1, c2))
        runBlocking { downloadManager.deletePendingChapters() }
        fake.folderOf(c1) shouldBe "Alpha_Chapter 1_/c1"
        fake.folderOf(c2) shouldBe null
        rows shouldContainExactlyInAnyOrder listOf("/c1", "/c2", "/c3", "/c4")
    }

    @Test
    fun `delete when marked as read skips marked chapters`() {
        runBlocking { DeleteDownload(sourceManager, downloadManager).awaitAll(manga, c1, c2) }
        fake.folderOf(c1) shouldBe "Alpha_Chapter 1_/c1"
        fake.folderOf(c2) shouldBe null
    }

    @Test
    fun `download now skips a marked chapter`() {
        runBlocking { downloadManager.startDownloadNow(c4.id) }
        coVerify(exactly = 0) { downloader.updateQueue(any()) }
        val c5 = chapter(5, "/c5").also { chapters[it.id] = it }
        runBlocking { downloadManager.startDownloadNow(c5.id) }
        coVerify(exactly = 1) { downloader.updateQueue(any()) }
    }

    @Test
    fun `queueing downloads skips marked chapters`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val scope = CoroutineScope(SupervisorJob())
        try {
            val real = Downloader(
                scope = scope,
                context = mockk(relaxed = true),
                provider = fake.provider,
                cache = mockk(relaxed = true),
                sourceManager = sourceManager,
                chapterCache = mockk(relaxed = true),
                downloadPreferences = mockk(relaxed = true),
                xml = mockk(relaxed = true),
                getCategories = mockk(relaxed = true),
                getTracks = mockk(relaxed = true),
                chapterAudio = mockk(relaxed = true),
                store = mockk(relaxed = true) { coEvery { restore() } returns emptyList() },
                notifier = mockk(relaxed = true),
                neiroQueue = mockk(relaxed = true),
                timeZoneContext = TimeZoneContext.System,
            )
            val c5 = chapter(5, "/c5")
            runBlocking { real.queueChapters(manga, listOf(c4, c5), autoStart = false) }
            real.queueState.value.map { it.chapter.url } shouldBe listOf("/c5")
        } finally {
            runBlocking { scope.coroutineContext.job.cancelAndJoin() }
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `deleting a marked download keeps another marked chapter of the same name shown as downloaded`() {
        // Two marked "Extra" by Alpha: one downloaded with hashing on, the other plain after hashing went off
        val hashed = chapter(5, "/x1").copy(name = "Extra", number = null)
        val plain = chapter(6, "/x2").copy(name = "Extra", number = null)
        fake.download(hashed)
        fake.hashing = false
        fake.download(plain)
        fake.db += listOf(hashed, plain)
        // The plain one couldn't take its own name yet
        fake.keep(manga, marked + setOf("/x1", "/x2"), setOf("/x2"))
        runBlocking { downloadManager.deleteChapters(listOf(hashed), manga, source) }
        fake.folders.keys shouldContain "Alpha_Extra"
        rows shouldContain "/x2"
        coVerify { cache.addChapter("Alpha_Extra", any(), manga) }
    }

    @Test
    fun `the delete confirmation counts only chapters with something to delete`() {
        val selected = (1L..11L).map { chapter(it, "/c$it") }
        val downloaded = setOf(2L, 3L)
        val deleting = NotOnSource.deleting(selected, { it.url == "/c4" || it.url == "/c3" }) { it.id in downloaded }
        deleting.map { (chapter, isMarked) -> chapter.id to isMarked } shouldBe
            listOf(2L to false, 3L to true, 4L to true)
    }

    /** A marked "Chapter 5" kept under its own name, and a listed "Chapter 5" downloaded under the plain one. */
    private fun sameNamed(): Pair<Chapter, Chapter> {
        val kept5 = chapter(5, "/c5-old").copy(name = "Chapter 5")
        val listed5 = chapter(6, "/c5").copy(name = "Chapter 5")
        fake.hashing = false
        fake.folders["Alpha_Chapter 5_/c5-old"] = mockk()
        fake.download(listed5)
        fake.db += listOf(kept5, listed5)
        fake.keep(manga, marked + "/c5-old")
        return kept5 to listed5
    }

    @Test
    fun `the reader opens a marked chapter's own download, never the listed one of the same name`() {
        val (kept5, listed5) = sameNamed()
        runBlocking { NotOnSource.download(manga, source, kept5) }?.name shouldBe "Alpha_Chapter 5_/c5-old"
        // Mihon's lookup, for the listed one, still takes the plain name
        fake.folderOf(listed5) shouldBe "Alpha_Chapter 5"
        // A marked chapter with nothing under any of its names has no pages
        fake.folders.remove("Alpha_Chapter 5_/c5-old")
        fake.folders.remove("Alpha_Chapter 5")
        runBlocking { NotOnSource.download(manga, source, kept5) } shouldBe null
    }

    @Test
    fun `migration takes only a kept chapter's own file, and never a kept file for a listed chapter`() {
        val (kept5, listed5) = sameNamed()
        val files = fake.validNames(kept5.name, kept5.scanlator, kept5.url)
            .filter { it in fake.folders }
            .map { name -> mockk<com.hippo.unifile.UniFile> { every { this@mockk.name } returns name } }
        files.map { it.name } shouldBe listOf("Alpha_Chapter 5", "Alpha_Chapter 5_/c5-old")
        fun keptFiles() = runBlocking { NotOnSource.files(manga, fake.db, fake.folders.keys) }
        keptFiles().files(kept5, files) { it.name }.map { it.name } shouldBe listOf("Alpha_Chapter 5_/c5-old")
        keptFiles().files(kept5, files.map { it.name!! }) { it } shouldBe listOf("Alpha_Chapter 5_/c5-old")
        // The listed one keeps migration's own lookup, less the kept file
        keptFiles().files(listed5, files) { it.name }.map { it.name } shouldBe listOf("Alpha_Chapter 5")
        // While its rename is pending, its own file still first
        fake.keep(manga, marked, setOf("/c5-old"))
        keptFiles().files(kept5, files) { it.name }.map { it.name } shouldBe listOf("Alpha_Chapter 5_/c5-old")
        // A pending row of a different chapter takes the shared file, which the listed one then doesn't
        fake.folders.remove("Alpha_Chapter 5_/c5-old")
        val other = kept5.copy(name = "Chapter 5", number = "-1")
        fake.db = fake.db.map { if (it.id == other.id) other else it }
        val left = files.filter { it.name in fake.folders }
        keptFiles().files(other, left) { it.name }.map { it.name } shouldBe listOf("Alpha_Chapter 5")
        keptFiles().files(listed5, left) { it.name }.shouldBeEmpty()
    }

    /** A kept "Chapter 5" whose rename is pending on the plain name, and a different, listed "Chapter 5". */
    private fun pendingKept(): Pair<Chapter, Chapter> {
        val kept5 = chapter(5, "/c5-old").copy(name = "Chapter 5", number = "-1")
        val listed5 = chapter(6, "/c5").copy(name = "Chapter 5")
        fake.hashing = false
        fake.download(kept5)
        fake.db += listOf(kept5, listed5)
        listOf(kept5, listed5).forEach { chapters[it.id] = it }
        fake.keep(manga, marked + "/c5-old", setOf("/c5-old"))
        return kept5 to listed5
    }

    @Test
    fun `deletes of a listed chapter that shares its name with a pending kept download leave the kept file`() {
        val (_, listed5) = pendingKept()
        every { pendingDeleter.getPendingChapters() } returns mapOf(manga to listOf(listed5))
        runBlocking { downloadManager.deletePendingChapters() }
        runBlocking { DeleteDownload(sourceManager, downloadManager).awaitAll(manga, listed5) }
        fake.folders.keys shouldContain "Alpha_Chapter 5"
        // The user's own delete of the listed one leaves the kept file too, and it still shows as downloaded
        runBlocking { downloadManager.deleteChapters(listOf(listed5), manga, source) }
        fake.folders.keys shouldContain "Alpha_Chapter 5"
        rows shouldContain "/c5-old"
        coVerify { cache.addChapter("Alpha_Chapter 5", any(), manga) }
        // Once the kept download has its own name, the listed chapter's own download goes as usual
        fake.folders["Alpha_Chapter 5_/c5-old"] = fake.folders.remove("Alpha_Chapter 5")!!
        fake.keep(manga, marked)
        fake.download(listed5)
        runBlocking { DeleteDownload(sourceManager, downloadManager).awaitAll(manga, listed5) }
        fake.folders.keys shouldContain "Alpha_Chapter 5_/c5-old"
        (fake.folders.keys.contains("Alpha_Chapter 5")) shouldBe false
    }

    @Test
    fun `the reader takes a pending kept row's shared file, and a kept row with its own name never does`() {
        val (kept5, _) = pendingKept()
        runBlocking { NotOnSource.download(manga, source, kept5) }?.name shouldBe "Alpha_Chapter 5"
        fake.keep(manga, marked)
        runBlocking { NotOnSource.download(manga, source, kept5) } shouldBe null
    }

    @Test
    fun `the series page counts the downloads its chapter filters hide`() {
        data class Row(val id: Long, val downloaded: Boolean)
        val all = listOf(Row(1, true), Row(2, true), Row(3, false), Row(4, true))
        val shown = listOf(Row(1, true), Row(3, false))
        hiddenDownloads(all, shown, Row::id, Row::downloaded) shouldBe 2
        hiddenDownloads(all, all, Row::id, Row::downloaded) shouldBe 0
    }

    @Test
    fun `the series page counts the downloads of its excluded groups`() {
        every { fake.cache.getDownloadedChapterIds(any(), any(), any()) } answers {
            firstArg<List<Chapter>>().filter { fake.folderOf(it) != null }.mapTo(HashSet()) { it.id }
        }
        // 1-3 downloaded; the page lists 1 and 2 (3 and 4 by excluded groups)
        excludedDownloads(manga, fake.db.filter { it.id > 2 }) shouldBe 1
        excludedDownloads(manga, emptyList()) shouldBe 0
    }
}
