package neiro.downloads

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.data.db.NeiroDb
import neiro.details.sourceTitle
import neiro.migration.DownloadFiles
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository

/**
 * A chapter of [manga] an unclear file may be, whether it [isDownloaded] already, and the numbered chapter [before] it in
 * the series, of another number than its own.
 */
data class UnclearChoice(
    val manga: Manga,
    val chapter: Chapter,
    val isDownloaded: Boolean,
    val before: Chapter? = null,
)

/** The files that may be one of several chapters, and the user's answers to which one they are. */
@Inject
@SingleIn(AppScope::class)
class UnclearDownloads(
    private val provider: DownloadProvider,
    private val cache: DownloadCache,
    private val chapterFiles: ChapterFiles,
    private val mangaRepository: MangaRepository,
    private val chapterRepository: ChapterRepository,
    private val db: NeiroDb,
    private val files: DownloadFiles,
    private val folders: StoredFolders,
) {
    /** Whether [file] of [manga]'s [folder] is there, and may still be any of several chapters. */
    suspend fun isUnclear(folder: FolderRef, manga: Manga, file: String): Boolean {
        cache.awaitIndex()
        return isStillUnclear(folder, file) &&
            cache.chapterDirNames(manga.sourceTitle, manga.source).orEmpty()
                .any { collisionKey(it) == collisionKey(file) }
    }

    /**
     * The chapters the unclear [file] of [manga]'s folder may be, as their lists have them; none of the series [hidden]. Once its
     * name fits none any more, all without a file of the series that share the folder, and where each has one, all.
     */
    suspend fun choices(manga: Manga, file: String, hidden: Set<Long>): List<UnclearChoice> =
        withContext(Dispatchers.IO) {
            if (manga.id in hidden) return@withContext emptyList()
            // Of all that share the folder, not those of its row alone
            val names = cache.chapterDirNames(manga.sourceTitle, manga.source).orEmpty()
            val near = chapterFiles.near(manga, file.withoutCbz).groupBy({ it.of }, { it.chapter })
            val all = near.keys.ifEmpty { chapterFiles.sharing(manga) }.flatMap { key ->
                val owner = mangaRepository.getMangaByUrlAndSourceId(key.url, key.source)?.takeIf { it.id !in hidden }
                    ?: return@flatMap emptyList()
                val filesOf = chapterFiles.filesOf(owner, names)
                val chapters = chapterRepository.getChapterByMangaId(owner.id).sortedBy { it.sourceOrder }
                val urls = near[key]
                chapters.withIndex().filter { urls == null || it.value.url in urls }.map { (at, chapter) ->
                    UnclearChoice(owner, chapter, filesOf(chapter).isNotEmpty(), before(chapters, at))
                }
            }
            if (near.isEmpty()) all.filterNot { it.isDownloaded }.ifEmpty { all } else all
        }

    /**
     * The unclear [file] of [folder] is [choice]'s, one of its [choices] without a file. As with the next two, whether that
     * worked: not once the file is a chapter's or gone, nor once the chapter has a file, or isn't there as it was shown.
     */
    @IgnorableReturnValue
    suspend fun give(folder: FolderRef, file: String, choice: UnclearChoice): Boolean {
        val address = choice.manga.address(choice.chapter)
        return answer(folder, FileEntry(file, address)) { names ->
            isStillUnclear(folder, file) && isAt(address, choice.chapter.id) &&
                chapterFiles.filesOf(choice.manga, names)(choice.chapter).isEmpty()
        }
    }

    /** The unclear [file] of [folder] stays so, and isn't asked about any more. */
    @IgnorableReturnValue
    suspend fun leave(folder: FolderRef, file: FileEntry): Boolean =
        answer(folder, file.copy(known = Known.LEFT)) { isStillUnclear(folder, file.name) }

    /** Takes back what was said of a file of [folder]: it is as unclear as it [was]. */
    @IgnorableReturnValue
    suspend fun askAgain(folder: FolderRef, was: FileEntry): Boolean = answer(folder, was) { true }

    private fun isStillUnclear(folder: FolderRef, file: String): Boolean =
        provider.neiroIndex.folder(folder.key)[file]?.isUnclear == true

    /** Whether the chapter of [id] still has [address]. */
    private suspend fun isAt(address: ChapterAddress, id: Long): Boolean = db.queryOne(
        "SELECT 1 FROM chapter JOIN manga ON manga.id = chapter.manga_id " +
            "WHERE chapter.id = ? AND chapter.remote_url = ? AND manga.source_id = ? AND manga.remote_url = ?",
        id,
        address.chapter,
        address.source,
        address.series,
    ) { } != null

    /** Puts [entry] for a file that is in the folder [ref] when it [isRight], given the names of all files there. */
    private suspend fun answer(ref: FolderRef, entry: FileEntry, isRight: suspend (Set<String>) -> Boolean): Boolean =
        files.withFolders(listOf(ref)) {
            val names = folders.place(ref)?.let(folders::chapterEntries).orEmpty().toSet()
            val isStored = names.any { collisionKey(it) == collisionKey(entry.name) } && db.transaction {
                // Nothing can change between the look and the answer
                isRight(names).also { if (it) provider.neiroIndex.change(ref.key, listOf(entry)) }
            }
            // Has the lists look again
            folders.resyncFolder(ref)
            isStored
        }

    /** The numbered chapter before the one [at] in [chapters], newest first, of another number than its own. */
    private fun before(chapters: List<Chapter>, at: Int): Chapter? = chapters.subList(at + 1, chapters.size)
        .firstOrNull { it.isRecognizedNumber && it.chapterNumber != chapters[at].chapterNumber }
}
