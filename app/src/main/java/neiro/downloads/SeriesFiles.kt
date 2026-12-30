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
    fun isDownloaded(manga: Manga, chapter: Chapter): Boolean =
        cache.isChapterDownloaded(chapter.name, chapter.scanlator, chapter.url, manga.title, manga.source)

    fun isDownloaded(chapter: UpdatesWithRelations): Boolean = cache.isChapterDownloaded(
        chapter.chapterName,
        chapter.scanlator,
        chapter.chapterUrl,
        chapter.mangaTitle,
        chapter.sourceId,
    )

    /** The ids of the downloaded ones of [manga]'s [chapters]. */
    fun downloaded(manga: Manga, chapters: List<Chapter>): Set<Long> =
        cache.getDownloadedChapterIds(chapters, manga.title, manga.source)

    /** As [isDownloaded], by a look at the storage. */
    suspend fun isStored(manga: Manga, chapter: Chapter, source: Source): Boolean =
        provider.findChapterDir(chapter.name, chapter.scanlator, chapter.url, manga.title, source) != null

    /** Whether the queue is to download into the source folder [sourceDir], there into [seriesDir] unless null. */
    internal fun isQueued(sourceDir: String, seriesDir: String?): Boolean = downloader.queueState.value.any {
        provider.getSourceDirName(it.source).equals(sourceDir, ignoreCase = true) &&
            (seriesDir == null || provider.getMangaDirName(it.manga.title).equals(seriesDir, ignoreCase = true))
    }

    /**
     * The download of [old], a chapter of [manga], is [new]'s, as which its source lists it now, and is named for it. Call
     * holding the folder's lock.
     */
    suspend fun rename(manga: Manga, source: Source, old: Chapter, new: Chapter) {
        val dir = provider.findMangaDir(manga.title, source) ?: return
        val name = chapterFiles.namer(manga)(new, old)
        val file = namesOf(provider, source, manga.title, old.name, old.scanlator, old.url)
            .firstNotNullOfOrNull(dir::findFile) ?: return
        val from = file.name ?: return
        val key = provider.folderKey(manga, source)
        val isNew = !from.withoutCbz.equals(name, ignoreCase = true)
        // Before the file has it: one renamed as the app ends is known then
        if (isNew) provider.neiroIndex.change(key, mapOf(name to manga.address(new)))
        if (from.withoutCbz != name && !file.renameExactly(name.withCbz(file.isFile && from.isCbz))) {
            if (isNew) provider.neiroIndex.change(key, remove = listOf(name))
            return logcat(LogPriority.ERROR) { "Couldn't rename a downloaded chapter" }
        }

        val before = cache.chapterDirNames(manga.title, manga.source).orEmpty()
        cache.removeChapter(old, manga)
        val files = provider.neiroIndex.folder(key).of(old.url, SeriesKey.of(manga)) + name
        provider.neiroIndex.change(
            key,
            files.associateWith {
                manga.address(new)
            },
            remove = listOf(from).filter { isNew },
        )
        cache.addChapter(name, dir, manga)
        // Others that name may mean, too
        val left = before - cache.chapterDirNames(manga.title, manga.source).orEmpty() - from.withoutCbz
        left.forEach { cache.addChapter(it, dir, manga) }
    }

    /** Deletes the downloads of [chapters] of [manga] and the folders left empty. Call holding the folder's lock. */
    suspend fun delete(manga: Manga, source: Source, chapters: List<Chapter>) = withContext(NonCancellable) {
        var dir: UniFile? = null
        delete(manga, source, chapters, isAll = false) { kept ->
            val found = find(kept, manga, source, chapters)
            dir = found?.first
            found?.second?.filterNot(::remove)
        }
        if (dir?.listed()?.isEmpty() != true) return@withContext
        if (isQueued(provider.getSourceDirName(source), provider.getMangaDirName(manga.title))) return@withContext
        val _ = dir?.delete()
        cache.removeManga(manga)
        removeIfEmpty(source)
    }

    /**
     * [manga]'s folder and the files of [chapters] to delete, going by [kept] when it says; null when none was found as the
     * folder can't be listed. A file of their name that may be another's isn't one, as the look finds out.
     */
    internal suspend fun find(
        kept: KeptDeletes,
        manga: Manga,
        source: Source,
        chapters: List<Chapter>,
    ): Pair<UniFile?, List<UniFile>>? {
        kept.dirs?.let { (dir, files) ->
            return kept.dirs.takeUnless { files.isEmpty() && dir != null && dir.listed() == null }
        }
        val dir = provider.findMangaDir(manga.title, source) ?: return null to emptyList()
        val files = chapterFiles.find(manga, source, chapters, dir) ?: return null
        if (files.isEmpty() && dir.listed() == null) return null
        return dir to files.values.flatten()
    }

    /**
     * Deletes [manga]'s folder with all in it, and the source's when that is left empty. In one it shares with other series
     * only the files known to be its own go. Call holding the folder's lock.
     */
    suspend fun deleteAll(manga: Manga, source: Source) = withContext(NonCancellable) {
        delete(manga, source, chapters = null, isAll = true) {
            val dir = provider.findMangaDir(manga.title, source) ?: return@delete emptyList()
            val isShared = chapterFiles.isShared(manga)
            if (isShared) {
                val folder = SeriesFolder.of(dir) ?: return@delete null
                val files = chapterFiles.look(manga, folder.names)
                files.all.filter { it.chapter != null && files.isOpenTo(it.name, SeriesKey.of(manga)) }
                    .flatMap { folder.all(it.name) }.forEach { val _ = remove(it) }
            }
            // It says false of one that is gone, too
            if ((!isShared || dir.listed()?.isEmpty() == true) && (dir.delete() || !dir.exists())) {
                emptyList()
            } else {
                dir.listed()
            }
        }
        removeIfEmpty(source)
    }

    /**
     * The steps of every delete, in the order they need: the queue (all of the series' with [isAll]), what the kept
     * rows' records say, the [files], what was downloaded so far, the index, those rows and records, and the files that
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

        val kept = if (chapters == null) {
            NotOnSource.keptDeletes(manga, source, provider)
        } else {
            NotOnSource.keptDeletes(manga, source, chapters, provider)
        }
        val left = files(kept)
        // What still runs may write there
        if (stopped != null) removeUnfinished(manga, source, stopped, isAll)
        if (left == null || kept.isUnknown || !NotOnSource.downloadsRootReadable()) return
        if (chapters == null) cache.removeManga(manga) else cache.removeChapters(chapters, manga)
        NotOnSource.onDownloadsDeleted(manga, kept, cache::addChapter)
        if (left.isNotEmpty()) provider.findMangaDir(manga.title, source)?.let { putBack(left, it, manga) }
        forget(manga, source, chapters)
    }

    /** Takes the files of [chapters], or with null of [manga], that are gone from the [DownloadIndex]. */
    private suspend fun forget(manga: Manga, source: Source, chapters: List<Chapter>?) {
        val key = provider.folderKey(manga, source)
        val files = provider.neiroIndex.folder(key)
        val stored = cache.chapterDirNames(manga.title, manga.source).orEmpty().mapTo(HashSet()) { it.lowercase() }
        val theirs = chapters?.flatMap { files.of(it.url) }
            ?: files.all.map { it.name }.filter { files.isOpenTo(it, SeriesKey.of(manga)) }
        provider.neiroIndex.change(key, remove = theirs.filter { it.lowercase() !in stored })
    }

    /**
     * Deletes what was downloaded so far of the chapters of [stopped]; with [isAll] of any, unless the queue still has some
     * for that folder.
     */
    private suspend fun removeUnfinished(manga: Manga, source: Source, stopped: List<Download>, isAll: Boolean) {
        if (stopped.isEmpty() && !isAll) return
        val dir = provider.findMangaDir(manga.title, source) ?: return
        val sourceDir = provider.getSourceDirName(source)
        val seriesDir = provider.getMangaDirName(manga.title)
        val names = if (isAll && !isQueued(sourceDir, seriesDir)) {
            null
        } else {
            // Another of the same name may still be downloaded
            val others = downloader.queueState.value.filter { it.manga.title == manga.title }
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
        val names = files.of(chapter.url, SeriesKey.of(download.manga))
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
