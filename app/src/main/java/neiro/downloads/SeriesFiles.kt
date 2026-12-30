package neiro.downloads

import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.updates.model.UpdatesWithRelations

/**
 * The downloaded files of a series, asked for and deleted by chapter: which file is whose, by Mihon's names and its
 * index ([DownloadCache]), is known in here alone.
 */
@Inject
@SingleIn(AppScope::class)
class SeriesFiles(
    private val provider: DownloadProvider,
    private val cache: DownloadCache,
    private val downloader: Downloader,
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

    /** Deletes the downloads of [chapters] of [manga] and the folders left empty. Call holding the folder's lock. */
    suspend fun delete(manga: Manga, source: Source, chapters: List<Chapter>) = withContext(NonCancellable) {
        var dir: UniFile? = null
        delete(manga, source, chapters, isAll = false) { kept ->
            val (seriesDir, files) = kept.dirs ?: provider.findChapterDirs(chapters, manga, source)
            dir = seriesDir
            files.filterNot(::remove)
        }
        if (dir?.listFiles()?.isEmpty() != true) return@withContext
        if (isQueued(provider.getSourceDirName(source), provider.getMangaDirName(manga.title))) return@withContext
        val _ = dir?.delete()
        cache.removeManga(manga)
        removeIfEmpty(source)
    }

    /** Deletes [manga]'s folder with all in it, and the source's when that is left empty. Call holding the folder's lock. */
    suspend fun deleteAll(manga: Manga, source: Source) = withContext(NonCancellable) {
        delete(manga, source, chapters = null, isAll = true) {
            val dir = provider.findMangaDir(manga.title, source)?.takeUnless { it.delete() }
            if (dir == null) emptyList() else dir.listFiles()?.toList()
        }
        removeIfEmpty(source)
    }

    /**
     * The steps of every delete, in the order they need: the queue (all of the series' with [isAll]), what the kept
     * rows' records say, the [files], the index, those rows and records, and the files that are still there back in the
     * index. [files] deletes and returns the ones it couldn't, null when that isn't known: then, and when the storage can't
     * be read any more, index and rows stay as they are. [chapters] null is the whole folder. Not to be cancelled.
     */
    internal suspend fun delete(
        manga: Manga,
        source: Source,
        chapters: List<Chapter>?,
        isAll: Boolean,
        files: suspend (KeptDeletes) -> List<UniFile>?,
    ) {
        val ids = chapters?.mapTo(HashSet()) { it.id }.orEmpty()
        val queued = downloader.queueState.value
            .filter { if (isAll) it.manga.id == manga.id else it.chapter.id in ids }
        // An edit starts what is being downloaded again
        if (queued.isNotEmpty()) downloader.dequeue(queued.map { it.chapter })

        val kept = if (chapters == null) {
            NotOnSource.keptDeletes(manga, source, provider)
        } else {
            NotOnSource.keptDeletes(manga, source, chapters, provider)
        }
        val left = files(kept)
        if (left == null || kept.isUnknown || !NotOnSource.downloadsRootReadable()) return
        if (chapters == null) cache.removeManga(manga) else cache.removeChapters(chapters, manga)
        NotOnSource.onDownloadsDeleted(manga, kept, cache::addChapter)
        if (left.isNotEmpty()) provider.findMangaDir(manga.title, source)?.let { putBack(left, it, manga) }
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
        if (dir?.listFiles()?.isEmpty() != true || isQueued(provider.getSourceDirName(source), null)) return
        val _ = dir.delete()
        cache.removeSource(source)
    }
}
