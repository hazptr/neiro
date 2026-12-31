package neiro.downloads

import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import logcat.LogPriority
import neiro.details.sourceTitle
import neiro.library.SeriesKey
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.updates.model.UpdatesWithRelations

/**
 * The downloaded files of a series, asked for and deleted by chapter: which file is whose, by the [DownloadIndex] and what
 * is stored ([DownloadCache]), is known in here alone.
 */
@Inject
@SingleIn(AppScope::class)
class SeriesFiles(
    private val provider: DownloadProvider,
    private val cache: DownloadCache,
    private val downloader: Downloader,
    private val chapterFiles: ChapterFiles,
) {
    fun isDownloaded(manga: Manga, chapter: Chapter): Boolean = downloaded(manga, listOf(chapter)).isNotEmpty()

    fun isDownloaded(chapter: UpdatesWithRelations): Boolean = cache.isChapterDownloaded(
        chapter.chapterName,
        chapter.scanlator,
        chapter.chapterUrl,
        chapter.sourceTitle,
        chapter.sourceId,
    )

    /** The ids of the downloaded ones of [manga]'s [chapters]. */
    fun downloaded(manga: Manga, chapters: List<Chapter>): Set<Long> =
        cache.getDownloadedChapterIds(chapters, manga.sourceTitle, manga.source, manga.url)

    /** As [isDownloaded], by a look at the storage. */
    suspend fun isStored(manga: Manga, chapter: Chapter, source: Source): Boolean =
        provider.findChapterDir(chapter.name, chapter.scanlator, chapter.url, manga, source) != null

    /** Whether the queue is to download into the source folder [sourceDir], there into [seriesDir] unless null. */
    internal fun isQueued(sourceDir: String, seriesDir: String?): Boolean = downloader.queueState.value.any {
        provider.getSourceDirName(it.source).equals(sourceDir, ignoreCase = true) &&
            (seriesDir == null || provider.getMangaDirName(it.manga.sourceTitle).equals(seriesDir, ignoreCase = true))
    }

    /**
     * The download of [old], a chapter of [manga], is [new]'s from now on, and is named for it, with [isOwn] as only its
     * address gives; whether it could be. The one rename of a download in its folder: never onto what is there, and not
     * stopped half way with its caller. Call holding the folder's lock.
     */
    suspend fun rename(manga: Manga, source: Source, old: Chapter, new: Chapter, isOwn: Boolean = false): Boolean =
        withContext(NonCancellable) {
            val stored = cache.chapterDirNames(manga.sourceTitle, manga.source).orEmpty()
            val files = chapterFiles.look(manga, stored)
            val theirs = files.of(manga.address(old), stored)
            val own = if (isOwn) provider.ownNames(new) else emptyList()
            if (theirs.isNotEmpty() && own.containsAll(theirs)) return@withContext true
            val dir = provider.findMangaDir(manga.sourceTitle, source) ?: return@withContext false
            val file = namesOf(provider, manga, source, old.name, old.scanlator, old.url)
                .firstNotNullOfOrNull(dir::findFile)
            val from = file?.name ?: return@withContext false
            val name = if (isOwn) provider.ownFileName(new, cbz = false) else chapterFiles.namer(manga, files)(new, old)
            val key = provider.folderKey(manga, source)
            val index = provider.neiroIndex
            val to = name.withCbz(file.isFile && from.isCbz)
            if (from.withoutCbz != name) {
                val isNew = !from.withoutCbz.equals(name, ignoreCase = true)
                // A plain folder's rename would replace it. An archive of the folder's name would be known by neither
                if (isNew && dir.findFile(to) != null) return@withContext false
                // Before the file has it: one renamed as the app ends is known then
                if (isNew) index.change(key, listOf(FileEntry(name, manga.address(new))))
                if (!file.renameExactly(to)) {
                    if (isNew) index.change(key, remove = listOf(name))
                    logcat(LogPriority.ERROR) { "Couldn't rename a downloaded chapter" }
                    return@withContext false
                }
            }
            // Its archive beside the folder keeps the name
            val isLeft = from.withoutCbz == name || dir.findFile(from.withoutCbz.withCbz(!file.isFile)) != null
            cache.removeChapter(old, manga)
            val rest = theirs.map { it.withoutCbz } + files.of(manga.address(old)) + from.withoutCbz + name
            val (left, gone) = rest.partition { isLeft || it == name || !it.equals(from.withoutCbz, ignoreCase = true) }
            index.change(key, left.map { FileEntry(it, manga.address(new)) }, remove = gone)
            left.toSet().filter { it == name || it in theirs }.forEach { cache.addChapter(it, dir, manga) }
            true
        }

    /** Deletes the downloads of [chapters] of [manga] and the folders left empty. Call holding the folder's lock. */
    suspend fun delete(manga: Manga, source: Source, chapters: List<Chapter>) = withContext(NonCancellable) {
        val now = chapterFiles.current(manga)
        var dir: UniFile? = null
        delete(now, source, chapters, isAll = false) { deletes ->
            dir = deletes.seriesDir
            deletes.files?.values?.flatten()?.filterNot(::remove)
        }
        if (dir?.listed()?.isEmpty() != true) return@withContext
        if (isQueued(provider.getSourceDirName(source), provider.getMangaDirName(manga.sourceTitle))) return@withContext
        val _ = dir?.delete()
        cache.removeManga(manga)
        removeIfEmpty(source)
    }

    /**
     * Deletes [manga]'s folder with all in it, and the source's when that is left empty. In one it shares with other series
     * only the files known to be its own go, also when the other was only looked at, and one that may be another's stays
     * wherever that is now ([FolderFiles.isSurely]). Call holding the folder's lock.
     */
    suspend fun deleteAll(manga: Manga, source: Source) = withContext(NonCancellable) {
        delete(manga, source, chapters = null, isAll = true) {
            val dir = provider.findMangaDir(manga.sourceTitle, source) ?: return@delete emptyList()
            val folder = SeriesFolder.of(dir) ?: return@delete null
            val names = folder.names()
            val files = chapterFiles.look(manga, names)
            val own = SeriesKey.of(manga)
            val key = provider.folderKey(manga, source)
            val owners = chapterFiles.seriesOf(setOf(key)).getValue(key)
            val taken = names.filter { files.isSurely(it, own, owners) }
            val isWhole = taken.size == names.size && (owners + files.series).all { it == own }
            if (!isWhole) taken.mapNotNull(folder::find).forEach { val _ = remove(it) }
            // It says false of one that is gone, too
            if ((isWhole || dir.listed()?.isEmpty() == true) && (dir.delete() || !dir.exists())) {
                emptyList()
            } else {
                dir.listed()
            }
        }
        removeIfEmpty(source)
    }

    /**
     * The steps of every delete, in the order they need: the queue (all of the series' with [isAll]), which files are
     * whose, the [files], what was downloaded so far, the index, those rows and records, and the files that
     * are still there back in the index. [files] deletes and returns the ones it couldn't, null when that isn't known: then,
     * and when the storage can't be read any more, index and rows stay as they are. [chapters] null is the whole folder.
     * Not to be cancelled.
     */
    internal suspend fun delete(
        manga: Manga,
        source: Source,
        chapters: List<Chapter>?,
        isAll: Boolean,
        files: suspend (KeptDeletes) -> List<UniFile>?,
    ) {
        val ids = chapters?.mapTo(HashSet()) { it.id }.orEmpty()
        val stopped = downloader.stopAndRemove { if (isAll) it.manga.id == manga.id else it.chapter.id in ids }

        val kept = NotOnSource.deletes(manga, source, chapters)
        val left = files(kept)
        // What still runs may write there
        if (stopped != null) removeUnfinished(manga, source, stopped, isAll)
        if (left == null || !NotOnSource.downloadsRootReadable()) return
        if (chapters == null) cache.removeManga(manga) else cache.removeChapters(chapters, manga)
        NotOnSource.onDownloadsDeleted(manga, kept)
        if (left.isNotEmpty()) provider.findMangaDir(manga.sourceTitle, source)?.let { putBack(left, it, manga) }
        forget(manga, source, chapters)
    }

    /** Takes the files of [chapters], or with null of [manga], that are gone from the [DownloadIndex]. */
    private suspend fun forget(manga: Manga, source: Source, chapters: List<Chapter>?) {
        val key = provider.folderKey(manga, source)
        val files = provider.neiroIndex.folder(key)
        val stored = cache.chapterDirNames(manga.sourceTitle, manga.source).orEmpty().mapTo(HashSet()) {
            it.lowercase()
        }
        val theirs = chapters?.flatMap { files.of(manga.address(it)) }
            ?: files.all.filter { file ->
                file.chapter.let { it == null || it.of == SeriesKey.of(manga) }
            }.map { it.name }
        provider.neiroIndex.change(key, remove = theirs.filter { it.lowercase() !in stored })
    }

    /**
     * Deletes what was downloaded so far of the chapters of [stopped]; with [isAll] of any, unless the queue still has some
     * for that folder.
     */
    private suspend fun removeUnfinished(manga: Manga, source: Source, stopped: List<Download>, isAll: Boolean) {
        if (stopped.isEmpty() && !isAll) return
        val dir = provider.findMangaDir(manga.sourceTitle, source) ?: return
        val sourceDir = provider.getSourceDirName(source)
        val seriesDir = provider.getMangaDirName(manga.sourceTitle)
        val names = if (isAll && !isQueued(sourceDir, seriesDir)) {
            null
        } else {
            // Another of the same name may still be downloaded
            val others = downloader.queueState.value.filter { it.manga.sourceTitle == manga.sourceTitle }
            stopped.flatMapTo(HashSet(), ::unfinishedNames) - others.flatMapTo(HashSet(), ::unfinishedNames)
        }
        dir.listFiles().orEmpty().filter { file ->
            val name = file.name.orEmpty()
            name.endsWith(Downloader.TMP_DIR_SUFFIX) && (names == null || name in names)
        }.forEach { val _ = remove(it) }
    }

    /**
     * What the downloader calls a chapter while it isn't whole: its folder, and the archive made of that. By the name it was
     * to get, for one queued in an older version by the one it got there.
     */
    private fun unfinishedNames(download: Download): List<String> {
        val chapter = download.chapter
        val files = provider.neiroIndex.folder(provider.folderKey(download.manga, download.source))
        val names = files.of(download.manga.address(chapter))
            .ifEmpty { listOf(provider.getChapterDirName(chapter.name, chapter.scanlator, chapter.url)) }
        return names.flatMap { listOf(it + Downloader.TMP_DIR_SUFFIX, "$it.cbz${Downloader.TMP_DIR_SUFFIX}") }
    }

    /** Whether it deleted [file]: one that isn't there may only not be found, as the storage has gone. */
    internal fun remove(file: UniFile): Boolean = try {
        file.delete()
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Couldn't delete a download" }
        false
    }

    /** The index has again the [files] of [dir], [manga]'s folder, by the names its renewal gives. */
    private suspend fun putBack(files: List<UniFile>, dir: UniFile, manga: Manga) = files.forEach { file ->
        val name = file.name?.takeUnless { it.startsWith('.') || it.endsWith(Downloader.TMP_DIR_SUFFIX) }
        if (name != null && file.exists() && (name.isCbz || !file.isFile)) cache.addChapter(name.withoutCbz, dir, manga)
    }

    private suspend fun removeIfEmpty(source: Source) {
        val dir = provider.findSourceDir(source)
        if (dir?.listed()?.isEmpty() != true || isQueued(provider.getSourceDirName(source), null)) return
        val _ = dir.delete()
        cache.removeSource(source)
    }
}
