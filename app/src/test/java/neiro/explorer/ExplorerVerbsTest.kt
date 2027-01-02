package neiro.explorer

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.source.Source
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import neiro.downloads.ChapterAddress
import neiro.downloads.CheckedMoveFs
import neiro.downloads.Crash
import neiro.downloads.DownloadIndex
import neiro.downloads.DownloadMoves
import neiro.downloads.DownloadSizes
import neiro.downloads.FakeDownloads
import neiro.downloads.FakeJournals
import neiro.downloads.FakeStorage
import neiro.downloads.FileEntry
import neiro.downloads.FolderRef
import neiro.downloads.HiddenRow
import neiro.downloads.KeptRow
import neiro.downloads.Known
import neiro.downloads.LocalEnd
import neiro.downloads.LocalSink
import neiro.downloads.MatchedRows
import neiro.downloads.MigratedRows
import neiro.downloads.MoveToLocal
import neiro.downloads.NotOnSource
import neiro.downloads.Place
import neiro.downloads.SeriesFiles
import neiro.downloads.StoredFolders
import neiro.migration.DownloadFiles
import neiro.migration.FolderChapters
import neiro.migration.MoveDownloadsToTarget
import neiro.migration.MovePicked
import neiro.pill.PillMessages
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.history.model.History
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.source.local.LocalSource
import java.io.File
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Instant

/**
 * The explorer's verbs end to end over a fake storage and database: Move to… through the migration's own file work,
 * To Local into Local source's folder, Delete, and what a stop part way leaves for the recovery.
 */
class ExplorerVerbsTest {

    private companion object {
        const val TARGET_SOURCE = 6L
        const val OLD_SOURCE = 7L
    }

    @TempDir
    lateinit var temp: File

    private val fake = FakeDownloads().apply {
        hashing = false
        sourceDirs = mapOf(TARGET_SOURCE to "Moonrise (EN)", OLD_SOURCE to "Northwind Comics (EN)")
    }
    private val raw = FakeStorage()
    private val fs = CheckedMoveFs(raw)
    private val journals = FakeJournals()
    private val locals = mutableListOf<Triple<LocalEnd, List<String>, Boolean>>()

    /** Local's entry for a To Local, refreshed from its folder by the end ([LocalEnds] in the app). */
    private val localManga =
        Manga.create().copy(id = 50, source = LocalSource.ID, url = "Ember Peak", title = "Ember Peak")

    private val moves = DownloadMoves(
        fs,
        journals,
        MigratedRows::addRows,
        matches = MatchedRows::match,
        locals = LocalSink { end, placed, recovered ->
            locals += Triple(end, placed, recovered)
            // Local lists a chapter per file, at <folder>/<file>
            fake.db = fake.db + placed.mapIndexed { i, file ->
                Chapter.create().copy(id = 500L + i, mangaId = localManga.id, url = "${end.folder}/$file", name = file)
            }
            true
        },
        parallel = EmptyCoroutineContext,
    )

    private val downloadManager = mockk<DownloadManager>(relaxed = true) {
        coEvery { getQueuedDownloadsByChapterId() } returns emptyMap()
    }

    private val target = Manga.create().copy(
        id = 2,
        source = TARGET_SOURCE,
        url = "/moonrise/ember",
        title = "Ember Peak",
        favoriteAt = Instant.fromEpochMilliseconds(1),
    )
    private val old = Manga.create().copy(
        id = 99,
        source = OLD_SOURCE,
        url = "/northwind/ember",
        title = "Ember Peak",
        favoriteAt = Instant.fromEpochMilliseconds(1),
    )

    private val targetSource = source(TARGET_SOURCE, "Moonrise")
    private val oldSource = source(OLD_SOURCE, "Northwind Comics")

    private fun source(id: Long, name: String) = mockk<Source> {
        every { this@mockk.id } returns id
        every { this@mockk.name } returns name
        every { language } returns "en"
        every { lang } returns "en"
    }

    private val t = "/Moonrise (EN)/Ember Peak"
    private val targetPlace = Place(FolderRef("Moonrise (EN)", "Ember Peak"), t)

    private val files = mockk<DownloadFiles>(relaxed = true) {
        every { moves } returns this@ExplorerVerbsTest.moves
        coEvery { withFolders<Any?>(any(), any()) } coAnswers { secondArg<suspend () -> Any?>().invoke() }
    }

    private val downloader = mockk<Downloader> {
        every { queueState } returns MutableStateFlow(emptyList())
        coEvery { stopAndRemove(any()) } returns emptyList()
    }

    private val folders = spyk(
        StoredFolders(
            context = mockk(),
            provider = fake.provider,
            cache = fake.cache,
            downloader = downloader,
            sourceManager = mockk(),
            location = mockk {
                every { root() } returns mockk { every { uri } returns mockk { every { this@mockk.toString() } returns "" } }
            },
            fs = fs,
        ),
    ) {
        every { place(any()) } answers {
            val ref = firstArg<FolderRef>()
            val path = if (ref.isLocal) "/.local/${ref.series}" else "/${ref.source}/${ref.series}"
            if (raw.dir(path) != null) Place(ref, path) else null
        }
        // What the download cache has isn't looked at here, and a folder left empty stays
        coEvery { refresh(*anyVararg()) } returns Unit
        coEvery { resyncFolder(any()) } returns Unit
        coEvery { removeIfEmpty(any()) } returns Unit
        // On a device the provider's folder and the storage's are one; here the chapters' files are the fake's
        every { deleteFolder(any(), any(), any()) } answers {
            callOriginal().also { gone ->
                if (gone && firstArg<FolderRef>() == targetPlace.ref) {
                    fake.folders.clear()
                    fake.seriesFolderPresent = false
                }
            }
        }
    }

    private val isFolderGoneAtOnce get() = ("/Moonrise (EN)" to "Ember Peak") in raw.deleted

    private val chapterRepository = fake.repository.also { repository ->
        coEvery { repository.updateAll(any()) } coAnswers {
            firstArg<List<ChapterUpdate>>().forEach { repository.update(it) }
        }
    }

    private val sourceManager = mockk<tachiyomi.domain.source.service.SourceManager> {
        coEvery { getOrStub(TARGET_SOURCE) } returns targetSource
        coEvery { getOrStub(OLD_SOURCE) } returns oldSource
    }

    private val migrate = spyk(
        MoveDownloadsToTarget(
            context = mockk(relaxed = true),
            preferences = mockk(relaxed = true),
            uploadsPreferences = mockk(relaxed = true),
            provider = fake.provider,
            downloadManager = downloadManager,
            getChaptersByMangaId = mockk(relaxed = true),
            getManga = mockk(relaxed = true),
            messages = PillMessages(),
            files = files,
            folders = folders,
            ends = mockk(relaxed = true),
            chapterRepository = chapterRepository,
            sourceManager = sourceManager,
            sourcePreferences = mockk(relaxed = true),
        ),
    ) {
        coEvery { targetFolder(any(), any()) } answers {
            raw.mkdirs(t)
            mockk<UniFile>(relaxed = true) to targetPlace
        }
    }

    private val localRoot = mockk<UniFile>(relaxed = true) {
        every { findFile(any()) } answers {
            val name = firstArg<String>()
            if (raw.dir("/.local/$name") == null) null else localDir(name)
        }
        every { createDirectory(any()) } answers {
            val name = firstArg<String>()
            raw.mkdirs("/.local/$name")
            localDir(name)
        }
    }

    private fun localDir(name: String) = mockk<UniFile>(relaxed = true) {
        every { isDirectory } returns true
        every { uri } returns mockk { every { this@mockk.toString() } returns "/.local/$name" }
    }

    private val messages = PillMessages()

    private val explorer by lazy {
        val mangas = mockk<MangaRepository>(relaxed = true) {
            coEvery { getMangaByUrlAndSourceId("Ember Peak", LocalSource.ID) } returns localManga
        }
        val context = mockk<Context>(relaxed = true) { every { noBackupFilesDir } returns temp }
        val sizes = DownloadSizes(context, folders, mockk { every { root() } returns null }, fs)
        DownloadsExplorer(
            context = context,
            provider = fake.provider,
            downloadCache = fake.cache,
            sourceManager = sourceManager,
            getManga = mockk(relaxed = true),
            mangaRepository = mangas,
            chapterRepository = chapterRepository,
            db = fake.database.db,
            files = files,
            folders = folders,
            seriesFiles = SeriesFiles(
                fake.provider,
                fake.cache,
                downloader,
                fake.chapterFiles,
                folders,
                sourceManager,
            ),
            sizes = sizes,
            movePicked = MovePicked(
                files,
                folders,
                sizes,
                fake.chapterFiles,
                migrate,
                chapterRepository,
                sourceManager,
            ),
            moveToLocal = MoveToLocal(
                files = files,
                folders = folders,
                sizes = sizes,
                fs = fs,
                chapterFiles = fake.chapterFiles,
                storageManager = mockk { every { getLocalSourceDirectory() } returns localRoot },
                sourceManager = sourceManager,
                mangaRepository = mangas,
                chapterRepository = chapterRepository,
                coverCache = mockk(relaxed = true),
                messages = messages,
            ),
            messages = messages,
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
    }

    @BeforeEach
    fun setUp() {
        NotOnSource.graph = { fake.graph(downloadManager) }
        NotOnSource.ifIdle = { _, block ->
            block()
            true
        }
        fake.mangas += target
        fake.mangas += old
        raw.mkdirs(t)
        // The library series listing chapters 1 (Alpha) and 2 (Gamma)
        fake.db = listOf(listed(21, "new1", 1, "Alpha"), listed(22, "new2", 2, "Gamma"))
    }

    @AfterEach
    fun tearDown() {
        NotOnSource.graph = { error("no app in tests") }
    }

    private fun listed(id: Long, url: String, number: Int, group: String, mangaId: Long = target.id) =
        Chapter.create().copy(
            id = id,
            mangaId = mangaId,
            url = url,
            name = "Chapter $number",
            number = "$number",
            scanlators = listOf(group),
            sourceOrder = (10 - number).toLong(),
        )

    private fun put(folder: String, vararg names: String) {
        raw.mkdirs(folder)
        names.forEach { raw.putFile(folder, it, "$folder/$it".encodeToByteArray()) }
    }

    private fun contentOf(folder: String, name: String) =
        (raw.dir(folder)?.children?.get(name) as? FakeStorage.Entry.File)?.data?.decodeToString()

    private fun orphanSeries(folder: FolderRef, names: List<String>, status: ExplorerStatus, manga: Manga? = null) =
        ExplorerSeries(
            ref = folder,
            title = "Ember Peak",
            sourceName = "Northwind Comics",
            source = if (status == ExplorerStatus.UNKNOWN_SOURCE) SourceState.UNKNOWN else SourceState.INSTALLED,
            manga = manga,
            status = status,
            chapters = names.map { ExplorerChapter(it, null, ExplorerStatus.NONE, 10) },
        )

    private val unknownFolder = FolderRef("Northwind Comics (EN)", "Ember Peak")
    private val o = "/Northwind Comics (EN)/Ember Peak"

    @Test
    fun `Move to for an orphan of an unknown source is a migration onto the series`() {
        put(o, "Alpha_Chapter 1.cbz", "Alpha_Chapter 2.cbz", "Beta_Omake.cbz")
        val series = orphanSeries(unknownFolder, raw.names(o), ExplorerStatus.UNKNOWN_SOURCE)

        runBlocking { explorer.moveTo(listOf(ExplorerSelection(series)), target) }

        // The exact match merged onto chapter 1 under its own name; the rest became rows from the folder's source
        contentOf(t, "Alpha_Chapter 1.cbz") shouldBe "$o/Alpha_Chapter 1.cbz"
        raw.names(o).shouldBeEmpty()
        val records = fake.kept(target)
        records.values.map { it.origin }.toSet() shouldBe setOf("Northwind Comics")
        val rows = fake.db.filter { it.mangaId == target.id && it.url in records }
        rows.map { it.name }.toSet() shouldBe setOf("Chapter 2", "Omake")
        rows.single { it.name == "Chapter 2" }.scanlators shouldBe listOf("Alpha")
        rows.forEach { row ->
            withClue(row.url) { row.url.endsWith("#${FolderChapters.sourceId(unknownFolder.source)}") shouldBe true }
        }
        // Every file is in the target once: 1 merged + 2 rows
        raw.names(t).size shouldBe 3
        journals.entries.values.shouldBeEmpty()
    }

    @Test
    fun `Move to for a library series takes its chapters as a migration does, and the files no chapter finds`() {
        fake.db = fake.db + listOf(
            listed(31, "old1", 1, "Alpha", mangaId = old.id).copy(read = true, bookmark = true),
            listed(32, "old2", 2, "Alpha", mangaId = old.id).copy(lastPageRead = 4),
            listed(33, "old3", 3, "Alpha", mangaId = old.id),
        )
        // Chapter 3 the source no longer lists: a kept row of the old series
        fake.keep(old, setOf("old3"))
        val folder = FolderRef("Northwind Comics (EN)", "Ember Peak")
        // A kept row's download has the name only its own URL gives
        put(o, "Alpha_Chapter 1.cbz", "Alpha_Chapter 2.cbz", "Alpha_Chapter 3_old3.cbz", "Zeta_Omake.cbz")
        val series = orphanSeries(folder, raw.names(o), ExplorerStatus.NONE, manga = old)

        runBlocking { explorer.moveTo(listOf(ExplorerSelection(series)), target) }

        // Chapter 1 merged, with its read state and bookmark, as Mihon's migration carries chapters
        contentOf(t, "Alpha_Chapter 1.cbz") shouldBe "$o/Alpha_Chapter 1.cbz"
        fake.db.single { it.id == 21L }.let {
            it.read shouldBe true
            it.bookmark shouldBe true
        }
        // Chapter 2 (another group there), chapter 3 and the stray file came as rows labelled with the old source
        val records = fake.kept(target)
        records.values.map { it.origin }.toSet() shouldBe setOf("Northwind Comics")
        val rows = fake.db.filter { it.mangaId == target.id && it.url in records }
        rows.map { it.name }.toSet() shouldBe setOf("Chapter 2", "Chapter 3", "Omake")
        rows.single { it.name == "Chapter 2" }.let {
            it.url shouldBe "old2#$OLD_SOURCE"
            it.lastPageRead shouldBe 4
        }
        raw.names(o).shouldBeEmpty()
        raw.names(t).size shouldBe 4
        // The old series' kept row went with its file; its listed chapters' rows stay
        fake.kept(old) shouldBe emptyMap()
        fake.db.filter { it.mangaId == old.id }.map { it.id }.toSet() shouldBe setOf(31L, 32L)
    }

    private fun read(chapterId: Long, at: Long, duration: Long) =
        History(chapterId, chapterId, Instant.fromEpochMilliseconds(at), duration)

    private fun historyOf(chapterId: Long) = fake.history.singleOrNull { it.chapterId == chapterId }
        ?.let { it.readAt?.toEpochMilliseconds() to it.readDuration }

    @Test
    fun `Move to hands each kept row's history to the chapter it became`() {
        fake.db = fake.db + listOf(
            listed(31, "old1", 1, "Alpha", mangaId = old.id).copy(read = true),
            listed(33, "old3", 3, "Alpha", mangaId = old.id).copy(read = true),
        )
        // Both kept rows of the old series: chapter 1 merges onto the target's chapter 1, chapter 3 comes as a row
        fake.keep(old, setOf("old1", "old3"))
        fake.history += listOf(read(31, 1_000, 60), read(33, 2_000, 30), read(21, 500, 10))
        put(o, "Alpha_Chapter 1_old1.cbz", "Alpha_Chapter 3_old3.cbz")
        val series = orphanSeries(unknownFolder, raw.names(o), ExplorerStatus.NOT_ON_SOURCE, manga = old)

        runBlocking { explorer.moveTo(listOf(ExplorerSelection(series)), target) }

        fake.kept(old) shouldBe emptyMap()
        fake.db.none { it.mangaId == old.id } shouldBe true
        // The later read time, both read times added up
        historyOf(21) shouldBe (1_000L to 70L)
        val row = fake.db.single { it.mangaId == target.id && it.url == "old3#$OLD_SOURCE" }
        historyOf(row.id) shouldBe (2_000L to 30L)
    }

    @Test
    fun `To Local of a row leaves what may be another's of its folder`() {
        fake.db = fake.db + listed(31, "old1", 1, "Alpha", mangaId = old.id)
        put(o, "Alpha_Chapter 1.cbz", "Extra.cbz", "Omake.cbz")
        val series = orphanSeries(unknownFolder, listOf("Alpha_Chapter 1.cbz", "Extra.cbz"), ExplorerStatus.NONE, old)
        runBlocking {
            fake.provider.neiroIndex.change(
                DownloadIndex.folderKey(unknownFolder.source, unknownFolder.series),
                listOf(
                    FileEntry("Alpha_Chapter 1", ChapterAddress(OLD_SOURCE, old.url, "old1")),
                    FileEntry("Extra", null, Known.NAME),
                    FileEntry("Omake", ChapterAddress(OLD_SOURCE, "/another", "omake")),
                ),
            )
            explorer.toLocal(listOf(ExplorerSelection(series)))
        }

        raw.names(o) shouldBe listOf("Extra.cbz", "Omake.cbz")
        raw.names("/.local/Ember Peak") shouldBe listOf("Alpha_Chapter 1.cbz")
    }

    @Test
    fun `To Local hands each kept row's history to its Local chapter`() {
        fake.db = fake.db + listOf(
            listed(32, "old2", 2, "Alpha", mangaId = old.id),
            listed(33, "old3", 3, "Alpha", mangaId = old.id).copy(read = true),
        )
        fake.keep(old, setOf("old3"))
        fake.history += listOf(read(32, 1_500, 20), read(33, 2_000, 30))
        put(o, "Alpha_Chapter 2.cbz", "Alpha_Chapter 3_old3.cbz")
        val series = orphanSeries(unknownFolder, raw.names(o), ExplorerStatus.NOT_ON_SOURCE, manga = old)

        runBlocking { explorer.toLocal(listOf(ExplorerSelection(series))) }

        fake.kept(old) shouldBe emptyMap()
        val local = fake.db.single { it.url == "Ember Peak/Alpha_Chapter 3_old3.cbz" }
        historyOf(local.id) shouldBe (2_000L to 30L)
        // A listed chapter keeps its row, and its history with it
        historyOf(32) shouldBe (1_500L to 20L)
    }

    /** Where a download that left its own name ends when its move, and its way back, fail. */
    private enum class Stuck { IN_FLIGHT, NAME_TAKEN, VANISHED }

    /** The move of [file] out of [o] fails once it is under its in-flight name, and ends [stuck]. */
    private fun fail(file: String, stuck: Stuck) {
        var hidden: String? = null
        raw.beforeOp = { op, folder, name, newName ->
            if (op == "rename" && folder == o && name == file) hidden = newName
            if (op == "moveInto" && name == hidden) {
                // The other file moves at the same time
                synchronized(raw) {
                    when (stuck) {
                        Stuck.IN_FLIGHT -> Unit
                        Stuck.NAME_TAKEN -> raw.putFile(o, file, "another".encodeToByteArray())
                        Stuck.VANISHED -> raw.dir(o)!!.children.remove(name)
                    }
                }
                throw IOException("moving $name")
            }
            if (op == "rename" && name == hidden && stuck == Stuck.IN_FLIGHT) throw IOException("renaming $name")
        }
    }

    /** [fresh]'s rows: id, URL and file. */
    private val keptOlds = listOf(
        Triple(31L, "old1", "Alpha_Chapter 1_old1.cbz"),
        Triple(33L, "old3", "Alpha_Chapter 3_old3.cbz"),
    )

    /** The two moves, by the folder they move into. */
    private val moving = listOf<Pair<String, suspend (ExplorerSeries) -> Unit>>(
        t to { explorer.moveTo(listOf(ExplorerSelection(it)), target) },
        "/.local/Ember Peak" to { explorer.toLocal(listOf(ExplorerSelection(it))) },
    )

    /** Afresh: [keptOlds] of the old series, no longer on its source, read, with history and downloads. */
    private fun fresh(): ExplorerSeries {
        setUp()
        raw.root.children.clear()
        raw.mkdirs(t)
        fake.update(target) { emptyMap() }
        journals.entries.clear()
        fake.db = listOf(listed(21, "new1", 1, "Alpha"), listed(22, "new2", 2, "Gamma")) + listOf(
            listed(31, "old1", 1, "Alpha", mangaId = old.id).copy(read = true),
            listed(33, "old3", 3, "Alpha", mangaId = old.id).copy(read = true),
        )
        fake.keep(old, setOf("old1", "old3"))
        fake.history.clear()
        fake.history += listOf(read(31, 1_000, 60), read(33, 2_000, 30))
        put(o, *keptOlds.map { it.third }.toTypedArray())
        return orphanSeries(unknownFolder, raw.names(o), ExplorerStatus.NOT_ON_SOURCE, manga = old)
    }

    @Test
    fun `a kept row whose download didn't arrive keeps its state, and has it again after the recovery`() {
        for ((folder, verb) in moving) {
            for (stuck in Stuck.entries) {
                // Move to merges the first onto a listed chapter, and makes a row of the second
                for ((id, url, file) in keptOlds) {
                    withClue("$folder, $stuck, $file") {
                        val series = fresh()
                        val history = historyOf(id)
                        fail(file, stuck)
                        runBlocking { verb(series) }
                        raw.beforeOp = { _, _, _, _ -> }

                        raw.names(folder).count { !it.startsWith(".") } shouldBe 1
                        if (stuck == Stuck.VANISHED) {
                            fake.kept(old) shouldBe emptyMap()
                        } else {
                            fake.kept(old).keys shouldBe setOf(url)
                            fake.db.single { it.id == id }.read shouldBe true
                            historyOf(id) shouldBe history
                            raw.names(o).any { it.startsWith(".neiro-in-") } shouldBe true
                        }
                        if (stuck == Stuck.IN_FLIGHT) {
                            runBlocking { moves.recover(listOf(Place(unknownFolder, o), targetPlace)) }
                            raw.names(o) shouldBe listOf(file)
                            contentOf(o, file) shouldBe "$o/$file"
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `a move of kept rows stopped at any step loses no read state or history`() {
        for ((folder, verb) in moving) {
            for (n in 1..40) {
                val series = fresh()
                raw.ops = 0
                raw.crashAt = n
                val crashed = try {
                    runBlocking { verb(series) }
                    false
                } catch (e: Crash) {
                    true
                }
                raw.crashAt = Int.MAX_VALUE
                runBlocking {
                    val local = Place(FolderRef.local("Ember Peak"), l).takeIf { raw.dir(l) != null }
                    moves.recover(listOfNotNull(Place(unknownFolder, o), targetPlace, local))
                }
                keptOlds.forEach { (id, url, file) ->
                    withClue("$folder, $file, crash at op $n ($crashed)") {
                        val row = fake.db.singleOrNull { it.id == id }
                        val now = when {
                            folder == l -> "Ember Peak/$file"
                            url == "old1" -> "new1"
                            else -> "old3#$OLD_SOURCE"
                        }.let { new -> fake.db.singleOrNull { it.url == new } }
                        if (file in raw.names(o)) row shouldNotBe null else now shouldNotBe null
                        // Local's chapters take their state in [LocalEnds]
                        if (row == null && folder == t) now!!.read shouldBe true
                        (row != null) shouldBe (url in fake.kept(old))
                        historyOf(row?.id ?: now!!.id) shouldNotBe null
                    }
                }
                journals.entries.values.shouldBeEmpty()
                if (!crashed) break
            }
        }
    }

    @Test
    fun `Move to of selected chapters moves only those`() {
        put(o, "Alpha_Chapter 1.cbz", "Alpha_Chapter 2.cbz", "Beta_Omake.cbz")
        val series = orphanSeries(unknownFolder, raw.names(o), ExplorerStatus.UNKNOWN_SOURCE)
        val chosen = series.chapters.filter { it.file == "Beta_Omake.cbz" }

        runBlocking { explorer.moveTo(listOf(ExplorerSelection(series, chosen)), target) }

        raw.names(o).toSet() shouldBe setOf("Alpha_Chapter 1.cbz", "Alpha_Chapter 2.cbz")
        fake.db.filter { it.mangaId == target.id && it.url in fake.kept(target) }.map { it.name } shouldBe
            listOf("Omake")
    }

    @Test
    fun `a Move to stopped at any step ends with each download once and every placed row added by the recovery`() {
        val names = listOf("Alpha_Chapter 1.cbz", "Alpha_Chapter 2.cbz", "Beta_Omake.cbz", "Beta_Extra.cbz")
        for (n in 1..40) {
            setUp()
            raw.root.children.clear()
            raw.mkdirs(t)
            fake.db = listOf(listed(21, "new1", 1, "Alpha"), listed(22, "new2", 2, "Gamma"))
            fake.update(target) { emptyMap() }
            journals.entries.clear()
            put(o, *names.toTypedArray())
            val series = orphanSeries(unknownFolder, names, ExplorerStatus.UNKNOWN_SOURCE)
            raw.ops = 0
            raw.crashAt = n
            val crashed = try {
                runBlocking { explorer.moveTo(listOf(ExplorerSelection(series)), target) }
                false
            } catch (e: Crash) {
                true
            }
            raw.crashAt = Int.MAX_VALUE
            runBlocking { moves.recover(listOf(Place(unknownFolder, o), targetPlace)) }
            withClue("crash at op $n ($crashed)") {
                names.forEach { name ->
                    val content = "$o/$name"
                    val found = (raw.names(o) + raw.names(t)).count {
                        contentOf(o, it) == content ||
                            contentOf(t, it) == content
                    }
                    withClue(name) { found shouldBe 1 }
                }
                (raw.names(o) + raw.names(t)).filter { it.startsWith(".neiro-") }.shouldBeEmpty()
                // Each file in the target that isn't chapter 1's merge has its row
                val rows = fake.kept(target).keys
                raw.names(t).count { it != "Alpha_Chapter 1.cbz" } shouldBe rows.size
                fake.db.count { it.mangaId == target.id && it.url in rows } shouldBe rows.size
                journals.entries.values.shouldBeEmpty()
            }
            if (!crashed) break
        }
    }

    private val l = "/.local/Ember Peak"

    @Test
    fun `To Local moves the downloads into Local's folder of the series and ends with the Local entry`() {
        fake.db = fake.db + listOf(
            listed(31, "old1", 1, "Alpha", mangaId = old.id).copy(read = true),
            listed(32, "old2", 2, "Alpha", mangaId = old.id).copy(lastPageRead = 3),
        )
        val folder = FolderRef("Northwind Comics (EN)", "Ember Peak")
        put(o, "Alpha_Chapter 1.cbz", "Alpha_Chapter 2.cbz", "Zeta_Omake.cbz")
        raw.putFolder(o, "Alpha_Chapter 4", mapOf("001.jpg" to "p".encodeToByteArray()))
        // Local has a chapter of that name already
        put(l, "Zeta_Omake.cbz")
        val series =
            orphanSeries(folder, raw.names(o), ExplorerStatus.NOT_IN_LIBRARY, manga = old.copy(favoriteAt = null))

        runBlocking { explorer.toLocal(listOf(ExplorerSelection(series))) }

        raw.names(o).shouldBeEmpty()
        raw.names(l).toSet() shouldBe
            setOf(
                "Alpha_Chapter 1.cbz",
                "Alpha_Chapter 2.cbz",
                "Alpha_Chapter 4",
                "Zeta_Omake.cbz",
                "Zeta_Omake (2).cbz",
            )
        contentOf(l, "Zeta_Omake (2).cbz") shouldBe "$o/Zeta_Omake.cbz"
        raw.dir(l)!!.children["Alpha_Chapter 4"] shouldNotBe null
        val (end, placed, recovered) = locals.single()
        end.folder shouldBe "Ember Peak"
        end.states.associate { it.file to (it.read to it.lastPageRead) } shouldBe
            mapOf("Alpha_Chapter 1.cbz" to (true to 0), "Alpha_Chapter 2.cbz" to (false to 3))
        placed.size shouldBe 4
        recovered shouldBe false
        journals.entries.values.shouldBeEmpty()
    }

    @Test
    fun `a To Local stopped at any step is finished by the recovery, which makes the Local entry once`() {
        val names = listOf("Alpha_Chapter 1.cbz", "Alpha_Chapter 2.cbz", "Beta_Omake.cbz")
        for (n in 1..40) {
            raw.root.children.clear()
            raw.mkdirs(t)
            journals.entries.clear()
            locals.clear()
            put(o, *names.toTypedArray())
            val series = orphanSeries(unknownFolder, names, ExplorerStatus.UNKNOWN_SOURCE)
            raw.ops = 0
            raw.crashAt = n
            val crashed = try {
                runBlocking { explorer.toLocal(listOf(ExplorerSelection(series))) }
                false
            } catch (e: Crash) {
                true
            }
            raw.crashAt = Int.MAX_VALUE
            val madeByMove = locals.isNotEmpty()
            runBlocking {
                moves.recover(
                    listOfNotNull(
                        Place(unknownFolder, o),
                        raw.dir(l)?.let {
                            Place(FolderRef.local("Ember Peak"), l)
                        },
                    ),
                )
            }
            withClue("crash at op $n ($crashed)") {
                names.forEach { name ->
                    val content = "$o/$name"
                    val found = (raw.names(o) + raw.names(l)).count {
                        contentOf(o, it) == content ||
                            contentOf(l, it) == content
                    }
                    withClue(name) { found shouldBe 1 }
                }
                (raw.names(o) + raw.names(l)).filter { it.startsWith(".neiro-") }.shouldBeEmpty()
                journals.entries.values.shouldBeEmpty()
                val placed = raw.names(l)
                if (placed.isNotEmpty()) {
                    // Made once, by the move or by the recovery, naming what got there
                    locals.size shouldBe 1
                    locals.single().second.toSet() shouldBe placed.toSet()
                    // A stop after the end (deleting the journal) leaves nothing for the recovery to make
                    locals.single().third shouldBe !madeByMove
                }
            }
            if (!crashed) break
        }
    }

    @Test
    fun `Delete takes the files and their kept and unmatched rows, never a listed chapter's row`() {
        fake.db = fake.db + listOf(
            listed(23, "new3", 3, "Alpha"),
            listed(24, "new4#$OLD_SOURCE", 4, "Alpha"),
        )
        // Chapter 3 the source dropped, chapter 4 a migrated row with its download
        fake.update(target) { mapOf("new3" to KeptRow(), "new4#$OLD_SOURCE" to KeptRow(origin = "Northwind")) }
        // Listed chapters' downloads under their names, kept rows' under the names only their URLs give
        fun fileOf(chapter: Chapter) =
            fake.dirName(chapter.name, chapter.scanlator, chapter.url, hash = chapter.id >= 23) + ".cbz"
        fake.db.forEach { fake.folders[fileOf(it)] = mockk() }
        // A file no chapter finds, in the same folder, and one the delete doesn't list: entries go one at a time
        put(t, "Stray_Thing.cbz", "Other_Thing.cbz")
        val chapters = fake.db.map { chapter ->
            ExplorerChapter(fileOf(chapter), chapter, ExplorerStatus.NONE, 1)
        } + ExplorerChapter("Stray_Thing.cbz", null, ExplorerStatus.NONE, 1)
        val series = ExplorerSeries(
            targetPlace.ref,
            "Ember Peak",
            "Moonrise",
            SourceState.INSTALLED,
            target,
            ExplorerStatus.UNMATCHED,
            chapters,
        )

        runBlocking { explorer.delete(listOf(ExplorerSelection(series, chapters))) }

        fake.folders.keys.shouldBeEmpty()
        raw.names(t) shouldBe listOf("Other_Thing.cbz")
        isFolderGoneAtOnce shouldBe false
        messages.progress.value shouldBe null
        explorer.deleting.value.shouldBeEmpty()
        // Listed chapters keep their rows; the kept and the migrated row went with their files and records
        fake.db.map { it.id }.toSet() shouldBe setOf(21L, 22L)
        fake.records(target) shouldBe emptyMap()
    }

    @Test
    fun `Delete of a whole series takes only the chapters it listed, and the hidden records once the folder goes`() {
        coEvery { folders.removeIfEmpty(any<FolderRef>()) } answers {
            if (raw.names(t).isEmpty() && fake.folders.isEmpty()) {
                raw.root.children.remove("Moonrise (EN)")
                fake.seriesFolderPresent = false
            }
        }
        val hidden = listed(29, "gone9", 9, "Alpha")
        fake.update(target) { mapOf("gone9" to KeptRow(hidden = HiddenRow.of(hidden))) }
        val first = fake.db.single { it.id == 21L }
        fun fileOf(chapter: Chapter) = fake.dirName(chapter.name, chapter.scanlator, chapter.url) + ".cbz"
        fake.folders[fileOf(first)] = mockk()
        put(t, "Stray_Thing.cbz")
        fun listing() = ExplorerSeries(
            targetPlace.ref,
            "Ember Peak",
            "Moonrise",
            SourceState.INSTALLED,
            target,
            ExplorerStatus.NONE,
            fake.folders.keys.map { file ->
                ExplorerChapter(file, fake.db.single { fileOf(it) == file }, ExplorerStatus.NONE, 1)
            } + raw.names(t).map { ExplorerChapter(it, null, ExplorerStatus.NONE, 1) },
        )
        val seen = listing()
        // Downloaded after the list loaded
        val second = fake.db.single { it.id == 22L }
        fake.folders[fileOf(second)] = mockk()
        put(t, "Late_Thing.cbz")

        runBlocking { explorer.delete(listOf(ExplorerSelection(seen))) }

        fake.folders.keys shouldBe setOf(fileOf(second))
        raw.names(t) shouldBe listOf("Late_Thing.cbz")
        // The folder stays, and so do the records of the rows hidden in it
        fake.records(target).keys shouldBe setOf("gone9")

        runBlocking { explorer.delete(listOf(ExplorerSelection(listing()))) }

        fake.folders.keys.shouldBeEmpty()
        raw.dir(t) shouldBe null
        fake.records(target) shouldBe emptyMap()
        fake.db.map { it.id }.toSet() shouldBe setOf(21L, 22L)
    }

    @Test
    fun `Delete of a folder holding only what was listed takes it in one call, rows as an entry at a time would`() {
        fake.db = fake.db + listOf(listed(23, "new3", 3, "Alpha"), listed(24, "new4#$OLD_SOURCE", 4, "Alpha"))
        fake.update(target) { mapOf("new3" to KeptRow(), "new4#$OLD_SOURCE" to KeptRow(origin = "Northwind")) }
        fun fileOf(chapter: Chapter) = fake.dirName(chapter.name, chapter.scanlator, chapter.url) + ".cbz"
        fake.db.forEach { fake.folders[fileOf(it)] = mockk() }
        put(t, "Stray_Thing.cbz")
        val series = ExplorerSeries(
            targetPlace.ref,
            "Ember Peak",
            "Moonrise",
            SourceState.INSTALLED,
            target,
            ExplorerStatus.UNMATCHED,
            fake.db.map { ExplorerChapter(fileOf(it), it, ExplorerStatus.NONE, 10) } +
                ExplorerChapter("Stray_Thing.cbz", null, ExplorerStatus.NONE, 10),
        )

        runBlocking { explorer.delete(listOf(ExplorerSelection(series))) }

        isFolderGoneAtOnce shouldBe true
        coVerify(exactly = 0) { fake.provider.findChapterDirs(any(), any<Manga>(), any()) }
        fake.folders.keys.shouldBeEmpty()
        raw.dir(t) shouldBe null
        // Listed chapters keep their rows; the kept and the migrated row went with their files and records
        fake.db.map { it.id }.toSet() shouldBe setOf(21L, 22L)
        fake.records(target) shouldBe emptyMap()
        messages.progress.value shouldBe null
        explorer.deleting.value.shouldBeEmpty()
    }

    @Test
    fun `Delete leaves what failed, and its rows stay busy only while it runs`() {
        val orphan = FolderRef("Driftwood Press (EN)", "Far Harbor")
        val folder = "/${orphan.source}/${orphan.series}"
        put(folder, "Chapter 1.cbz", "Chapter 2.cbz", "Chapter 3.cbz", "Later.cbz")
        val seen = mutableListOf<Set<ExplorerEntry>>()
        raw.deleteFails = {
            seen += explorer.deleting.value
            it == "Chapter 2.cbz"
        }
        val series = ExplorerSeries(
            orphan,
            "Far Harbor",
            "Driftwood Press",
            SourceState.UNKNOWN,
            null,
            ExplorerStatus.UNKNOWN_SOURCE,
            listOf("Chapter 1.cbz", "Chapter 2.cbz", "Chapter 3.cbz").map {
                ExplorerChapter(it, null, ExplorerStatus.NONE, 10)
            },
        )

        runBlocking { explorer.delete(listOf(ExplorerSelection(series))) }

        raw.names(folder) shouldBe listOf("Chapter 2.cbz", "Later.cbz")
        seen.first() shouldBe series.chapters.map { ExplorerEntry.of(orphan, it.file) }.toSet()
        explorer.deleting.value.shouldBeEmpty()
        messages.progress.value shouldBe null
    }

    @Test
    fun `a downloads folder that can't be read isn't measured, and reloads nothing`() {
        val before = explorer.changes.value
        val series = orphanSeries(unknownFolder, listOf("a.cbz"), ExplorerStatus.NONE)
        runBlocking { explorer.measureMissing(listOf(series)) } shouldBe false
        explorer.changes.value shouldBe before
    }
}
