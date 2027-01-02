package neiro.downloads

import android.net.Uri
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import neiro.library.SeriesKey
import neiro.migration.DownloadFolders
import neiro.series.FakeSharedPreferences
import neiro.uploads.SeriesLists
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.history.model.History
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.history.repository.HistoryRepository
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import java.util.concurrent.ConcurrentSkipListMap

/**
 * One series' download folder, its chapter folders named as [DownloadProvider] names them ("<group>_<name>", plus
 * "_<url>" with chapter name hashing on; the other form is still found, as Mihon's legacy names are), and a database
 * of chapter rows, for the hooks' tests.
 */
class FakeDownloads {

    /** Chapter folders by name; the value is the folder's identity. Deletes run side by side. */
    val folders: MutableMap<String, Uri> = ConcurrentSkipListMap()

    var hashing = true

    /** The folders of the sources, by id; "Source" for any other. */
    var sourceDirs = emptyMap<Long, String>()

    /** The series folder is there (false: storage not mounted, folder moved). */
    var seriesFolderPresent = true

    /** The series folder is there but can't be listed. */
    var seriesFolderListable = true

    /** The series folder says it can't be read, and lists as empty (a storage access failure). */
    var seriesFolderReadable = true

    /** The series folder is a storage access tree (no lookup by name apart from listing). */
    var tree = false

    /** How many of the next listings of the series folder come back empty (a storage access hiccup). */
    var emptyListings = 0

    /** The downloads folder itself can be read. */
    var rootReadable = true

    var renameWorks = true

    /** The next database write of chapters fails, as when the app stops there. */
    var failNextUpdate = false

    /** The name a rename lands under, given the one asked for (a storage provider adding " (1)"). */
    var renameLandsAs: (String) -> String = { it }

    /** Names are looked up in any case, as on Android's shared storage. */
    var caseInsensitive = false

    /** A renamed file's old handle still says it exists, as with storage providers whose ids survive a rename. */
    var handlesSurviveRename = false
    var deleteWorks = true

    /** Renames through Mihon's `renameChapter`, as old and new chapter URL. */
    val renames = mutableListOf<Pair<String, String>>()

    /** Folders renamed directly, as old and new name. */
    val folderRenames = mutableListOf<Pair<String, String>>()

    var db = listOf<Chapter>()
    private var nextId = 100L
    val removedIds = mutableListOf<List<Long>>()

    /** Mihon's database, for the kept rows' table. */
    val database = TestDatabase()
    val keptChapters = KeptChapters(database.db)
    val owners = DownloadIndex(database.db)

    /** The file of [chapter], after a look at the folder. */
    fun fileOf(manga: Manga, chapter: Chapter): String? =
        runBlocking { chapterFiles.filesOf(manga, folders.keys.toSet())(chapter) }.firstOrNull()

    /** Nothing is known any more of whose the files of [manga]'s folder are. */
    fun forget(manga: Manga) = runBlocking {
        val folder = DownloadIndex.folderKey("Source", manga.title)
        owners.change(folder, remove = owners.folder(folder).all.map { it.name })
    }

    /** Sets [manga]'s kept rows: [urls], of them [pending] still pending. */
    fun keep(manga: Manga, urls: Set<String>, pending: Set<String> = emptySet()) = update(manga) {
        urls.associateWith { KeptRow(pending = it in pending) }
    }

    /** Replaces [manga]'s records with what [change] makes of them. */
    fun update(manga: Manga, change: (Map<String, KeptRow>) -> Map<String, KeptRow>) = runBlocking {
        keptChapters.update(SeriesKey.of(manga), change)
    }

    /** [manga]'s records, hidden ones included. */
    fun records(manga: Manga): Map<String, KeptRow> = runBlocking { keptChapters.of(SeriesKey.of(manga)) }

    /** Every series' records. */
    fun allRecords(): Map<SeriesKey, Map<String, KeptRow>> = runBlocking { keptChapters.all() }

    fun kept(manga: Manga): Map<String, KeptRow> = records(manga).filterValues { it.hidden == null }

    /** [manga]'s hidden kept rows by URL. */
    fun hidden(manga: Manga): Map<String, HiddenRow> = records(manga).mapNotNull { (url, row) ->
        row.hidden?.let { url to it }
    }.toMap()

    /**
     * The download index's chapter names, as Mihon indexes them (a cbz without its extension); null: as the folders
     * are now (an index kept up to date).
     */
    var index: Set<String>? = null

    /** The index has a folder for the source (false: storage unreadable when it was built). */
    var indexHasSource = true

    /** The index has the title's folder (false: the folder has another name, as after a failed title rename). */
    var indexHasTitle = true

    /** The index was built from a listing of the downloads folder (false: the folder was missing). */
    var rootListed = true

    /** Listings of the series folder, and lookups of it. */
    var listings = 0
    var mangaDirLookups = 0

    /** Reads of the download index. */
    var indexLookups = 0

    /** Called on each read of the download index, once. */
    var onIndexRead: (() -> Unit)? = null

    fun dirName(name: String, scanlator: String?, url: String, hash: Boolean = hashing): String {
        val base = if (scanlator.isNullOrBlank()) name else "${scanlator}_$name"
        return if (hash) "${base}_$url" else base
    }

    /** As Mihon orders them: the current name (folder, then cbz), then the other one. */
    fun validNames(name: String, scanlator: String?, url: String) = listOf(hashing, !hashing).flatMap { hash ->
        dirName(name, scanlator, url, hash).let { listOf(it, "$it.cbz") }
    }

    /** The app has downloaded [chapter]. */
    fun download(chapter: Chapter, cbz: Boolean = false) {
        val name = dirName(chapter.name, chapter.scanlator, chapter.url)
        folders[name + if (cbz) ".cbz" else ""] = mockk()
        runBlocking {
            owners.change(
                "source/orbit tales",
                listOf(FileEntry(name, ChapterAddress(5, "/series/orbit", chapter.url))),
            )
        }
    }

    fun folderOf(chapter: Chapter): String? = validNames(chapter.name, chapter.scanlator, chapter.url)
        .firstOrNull { it in folders }
        ?.takeIf { seriesFolderPresent }

    private fun dir(name: String): UniFile {
        val uri = folders.getValue(name)
        // The handle follows its renames
        var current = name
        return mockk {
            every { this@mockk.name } answers { current }
            every { this@mockk.uri } returns uri
            every { isFile } returns name.endsWith(".cbz")
            every { exists() } answers {
                folders[name] === uri || (handlesSurviveRename && folders.values.any { it === uri })
            }
            every { renameTo(any()) } answers {
                val to = renameLandsAs(firstArg())
                if (renameWorks && folders[current] === uri && (taken(to) == null || taken(to) == current)) {
                    folders[to] = folders.remove(current)!!
                    folderRenames += current to to
                    current = to
                    true
                } else {
                    false
                }
            }
            every { delete() } answers {
                if (deleteWorks) folders.remove(name)
                deleteWorks
            }
        }
    }

    /** The name of the folder [name] finds. */
    fun taken(name: String): String? = if (caseInsensitive) {
        folders.keys.firstOrNull { it.equals(name, ignoreCase = true) }
    } else {
        name.takeIf { it in folders }
    }

    private fun findDir(name: String, scanlator: String?, url: String): UniFile? {
        if (!seriesFolderPresent) return null
        return validNames(name, scanlator, url).firstOrNull { it in folders }?.let(::dir)
    }

    private val plainUri = mockk<Uri> { every { scheme } returns "file" }
    private val treeUri = mockk<Uri> { every { scheme } returns "content" }

    val seriesDir: UniFile
        get() = mockk {
            every { uri } answers { if (tree) treeUri else plainUri }
            every { exists() } answers { seriesFolderPresent }
            every { canRead() } answers { seriesFolderReadable }
            every { findFile(any()) } answers { taken(firstArg())?.let(::dir) }
            every { listFiles() } answers {
                listings++
                when {
                    !seriesFolderListable -> null
                    !seriesFolderReadable -> emptyArray()
                    emptyListings > 0 -> emptyArray<UniFile>().also { emptyListings-- }
                    else -> folders.keys.map(::dir).toTypedArray()
                }
            }
            every { delete() } answers {
                if (deleteWorks) {
                    folders.clear()
                    seriesFolderPresent = false
                }
                deleteWorks
            }
        }

    private val libraryPreferences = mockk<LibraryPreferences> {
        every { disallowNonAsciiFilenames } returns mockk { every { get() } returns false }
        every { enableChapterNameHash } returns mockk { every { get() } answers { hashing } }
    }

    val provider = mockk<DownloadProvider>(relaxed = true) {
        every { neiroIndex } returns this@FakeDownloads.owners
        every { getSourceDirName(any()) } answers { sourceDirs[firstArg<Source>().id] ?: "Source" }
        every { getMangaDirName(any()) } answers { firstArg() }
        coEvery { findMangaDir(any(), any()) } answers {
            mangaDirLookups++
            if (seriesFolderPresent) seriesDir else null
        }
        coEvery { findChapterDir(any(), any(), any(), any(), any()) } answers {
            findDir(firstArg(), secondArg(), thirdArg())
        }
        every { getChapterDirName(any(), any(), any(), any(), any()) } answers {
            dirName(firstArg(), secondArg(), thirdArg(), arg(4))
        }
        every { getValidChapterDirNames(any(), any(), any()) } answers {
            validNames(firstArg(), secondArg(), thirdArg())
        }
        every { isChapterDirNameChanged(any(), any()) } answers {
            val old = firstArg<Chapter>()
            val new = secondArg<Chapter>()
            dirName(old.name, old.scanlator, old.url) != dirName(new.name, new.scanlator, new.url)
        }
    }.also {
        // The defaults of its parameters read it
        DownloadProvider::class.java.getDeclaredField("libraryPreferences").apply { isAccessible = true }
            .set(it, libraryPreferences)
    }

    /** Mihon's `renameChapter`. */
    suspend fun rename(source: Source, manga: Manga, old: Chapter, new: Chapter): Boolean =
        DownloadFolders.series(provider, source, manga.title) { seriesFiles.rename(manga, source, old, new) }
            .also { if (it) renames += old.url to new.url }

    private fun indexed(name: String) = name.removeSuffix(".cbz")

    val repository = mockk<ChapterRepository> {
        coEvery { getChapterByMangaId(any(), any()) } answers { db.filter { it.mangaId == firstArg<Long>() } }
        coEvery { updateFromRemote(any(), any(), any()) } answers {
            if (failNextUpdate) {
                failNextUpdate = false
                throw IllegalStateException("stopped")
            }
            val removed = firstArg<List<Long>>()
            // As the repository: a URL the title has already is not added again
            val added = secondArg<List<Chapter>>()
                .filter { new -> db.none { it.mangaId == new.mangaId && it.url == new.url } }
                .map { it.copy(id = nextId++) }
            val updates = thirdArg<List<tachiyomi.domain.chapter.model.ChapterRemoteUpdate>>().associateBy { it.id }
            removedIds += removed
            history.removeAll { it.chapterId in removed }
            db = db.filterNot { it.id in removed }.map { chapter ->
                updates[chapter.id]?.let {
                    chapter.copy(name = it.name, scanlators = it.scanlators, sourceOrder = it.sourceOrder)
                } ?: chapter
            } + added
            added
        }
        coEvery { update(any()) } answers {
            val update = firstArg<ChapterUpdate>()
            db = db.map { chapter ->
                if (chapter.id != update.id) return@map chapter
                chapter.copy(
                    read = update.read ?: chapter.read,
                    bookmark = update.bookmark ?: chapter.bookmark,
                    lastPageRead = update.lastPageRead ?: chapter.lastPageRead,
                )
            }
        }
    }

    /** The reading history, as the database keeps it: one per chapter, gone with its chapter. */
    val history = mutableListOf<History>()

    val historyRepository = mockk<HistoryRepository> {
        coEvery { getHistoryByMangaId(any()) } answers {
            val ids = db.filter { it.mangaId == firstArg<Long>() }.mapTo(HashSet()) { it.id }
            history.filter { it.chapterId in ids }
        }
        coEvery { upsertHistory(any()) } answers {
            val update = firstArg<HistoryUpdate>()
            val existing = history.firstOrNull { it.chapterId == update.chapterId }
            history.removeAll { it.chapterId == update.chapterId }
            history += History(
                id = existing?.id ?: (history.maxOfOrNull { it.id } ?: 0) + 1,
                chapterId = update.chapterId,
                readAt = update.readAt,
                readDuration = (existing?.readDuration ?: 0) + update.sessionReadDuration,
            )
        }
    }

    private val rootDir = mockk<UniFile> {
        every { exists() } returns true
        every { canRead() } returns true
        every { listFiles() } returns emptyArray()
    }

    val storageManager = mockk<StorageManager> {
        every { getDownloadsDirectory() } answers {
            rootDir.takeIf { rootReadable }
        }
    }

    /** Whether the app may use the folder picked. */
    var isGranted = true

    private val location = spyk(DownloadLocation(mockk(), mockk(), storageManager)) {
        every { granted() } answers { isGranted }
    }

    val cache = mockk<DownloadCache>(relaxed = true) {
        every { chapterDirNames(any(), any()) } answers {
            indexLookups++
            onIndexRead?.also { onIndexRead = null }?.invoke()
            if (!indexHasSource || !indexHasTitle) {
                null
            } else {
                index ?: folders.keys.mapTo(HashSet()) { it.removeSuffix(".cbz") }
            }
        }
        every { folders() } returns emptyMap()
        every { rootNames } returns emptySet()
        every { rootListed } answers { this@FakeDownloads.rootListed }
        // A fixed index changes as Mihon's does; one following the folders needs nothing
        coEvery { removeChapter(any(), any()) } answers {
            val chapter = firstArg<Chapter>()
            val manga = secondArg<Manga>()
            index = index?.let { names ->
                names - provider.filesOf(chapter, manga.source, manga.url, "source/${manga.title}".lowercase(), names)
            }
        }
        coEvery { addChapter(any(), any(), any()) } answers { index = index?.plus(indexed(firstArg())) }
    }

    /** The titles in the database, for the download index hook. */
    val mangas = mutableListOf<Manga>()

    private val sourceManager = mockk<SourceManager>(relaxed = true) {
        coEvery { getOrStub(any()) } answers {
            val id = firstArg<Long>()
            mockk<Source>(relaxed = true).also { every { it.id } returns id }
        }
    }

    val chapterFiles = ChapterFiles(
        provider,
        cache,
        sourceManager,
        repository,
        keptChapters,
        database.db,
        AndroidPreferenceStore(FakeSharedPreferences()),
    )

    private val seriesFiles = SeriesFiles(provider, cache, mockk(), chapterFiles, mockk(relaxed = true), mockk())

    fun graph(downloadManager: DownloadManager, getManga: GetManga = mockk()) = object : NotOnSourceGraph {
        override val keptChapters = this@FakeDownloads.keptChapters
        override val chapterRepository = repository
        override val mangaRepository = mockk<tachiyomi.domain.manga.repository.MangaRepository> {
            coEvery { getMangaByUrlAndSourceId(any(), any()) } answers {
                mangas.firstOrNull { it.url == firstArg<String>() && it.source == secondArg<Long>() }
            }
        }
        override val downloadManager = downloadManager
        override val seriesFiles = this@FakeDownloads.seriesFiles
        override val downloadProvider = provider
        override val getManga = getManga
        override val downloadLocation = location
        override val downloadCache = cache
        override val libraryPreferences = this@FakeDownloads.libraryPreferences
        override val sourceManager = this@FakeDownloads.sourceManager
        override val historyRepository = this@FakeDownloads.historyRepository
        override val chapterFiles = this@FakeDownloads.chapterFiles
        override val folderListing = mockk<FolderListing> {
            // The downloads folder reads as empty
            every { isEmpty(any()) } answers {
                firstArg<UniFile>() === rootDir || (seriesFolderReadable && folders.isEmpty())
            }
        }
    }
}

/** The chapter refresh asks which of the new ones the series' list shows: all here. */
internal fun listEveryChapter() {
    mockkObject(SeriesLists)
    every { SeriesLists.shown } returns mockk { coEvery { only(any(), any(), any()) } answers { secondArg() } }
}
