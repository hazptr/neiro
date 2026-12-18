package neiro.migration

import com.hippo.unifile.UniFile
import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.domain.source.interactor.UpdateMangaFromRemote
import nl.adaptivity.xmlutil.serialization.XML
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.util.system.logcat
import tachiyomi.core.metadata.comicinfo.COMIC_INFO_FILE
import tachiyomi.core.metadata.comicinfo.ComicInfo
import tachiyomi.core.metadata.comicinfo.getComicInfo
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.interactor.SetMangaCategories
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.source.local.LocalSource
import kotlin.time.Clock

/**
 * Moves a migrated entry's downloads that didn't go onto the new entry into Local source, as
 * `<local>/<the download folder's name>/<chapter>`, and adds that Local entry to the library with the old entry's
 * categories and reading progress.
 *
 * Runs when the review chose To Local for them ([NotMovedAction.TO_LOCAL]), for the listed downloads that don't move
 * ([ReviewedDownloads.toLocal]); a chosen move that failed stays with the old entry. Never replaces a file unasked: a
 * name already taken in the Local folder (ignoring case) is settled as the review chose ([LocalChoice]); one taken only
 * since the review stays where it is, as a download of the old entry.
 */
@Inject
class MoveDownloadsToLocal(
    private val provider: DownloadProvider,
    private val downloadCache: DownloadCache,
    private val downloadManager: DownloadManager,
    private val storageManager: StorageManager,
    private val coverCache: CoverCache,
    private val xml: XML,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val updateChapter: UpdateChapter,
    private val networkToLocalManga: NetworkToLocalManga,
    private val updateMangaFromRemote: UpdateMangaFromRemote,
    private val updateManga: UpdateManga,
    private val getCategories: GetCategories,
    private val setMangaCategories: SetMangaCategories,
    private val sourceManager: SourceManager,
    private val files: DownloadFiles,
) {

    /**
     * Moves what [reviewed] sends to Local source, if the review chose that. Awaited; waiting for other file work can
     * be cancelled, but once the files move, they and the Local entry finish, so the migration only ends with the
     * files, the cache and the Local entry in a settled state. Never throws otherwise.
     */
    suspend operator fun invoke(reviewed: ReviewedDownloads) {
        if (reviewed.notMoved != NotMovedAction.TO_LOCAL || reviewed.toLocal.isEmpty()) return
        // As stored before the migration: its favourite flag says whether the Local entry joins the library
        val current = reviewed.current ?: return
        val target = reviewed.target ?: return
        withContext(Dispatchers.IO) {
            // An uninstalled extension's stub names the same download folder
            val source = reviewed.currentSource ?: sourceManager.getOrStub(current.source)
            val settledBefore = reviewed.counts.settled

            // The ones it didn't get to stay with the old entry: failed
            fun failRest() {
                val settled = reviewed.counts.settled - settledBefore
                reviewed.counts.failed += (reviewed.toLocal.size - settled).coerceAtLeast(0)
            }
            val moved = try {
                // Only the file work holds the lock; the library update after it needs none
                files.withFileLock {
                    reviewed.localRan = true
                    try {
                        move(reviewed, current, target, source)
                    } finally {
                        failRest()
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Failed to move downloads of ${current.title} to Local source" }
                null
            } ?: return@withContext
            if (moved.files.isEmpty() || !current.favorite) return@withContext
            withContext(NonCancellable) {
                try {
                    addToLibrary(current, moved.dirName, moved.files)
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to add the Local entry ${moved.dirName} to the library" }
                }
            }
        }
    }

    /**
     * [dirName]: the Local folder's name; [files]: the names the moved files have there, with the old chapters they
     * came from.
     */
    private class Moved(val dirName: String, val files: List<Pair<String, Chapter>>)

    /**
     * What became of one of a chapter's files. [IN_LOCAL]: dropped for Local's identical copy; [DROPPED]: deleted,
     * Local keeping its own by choice.
     */
    private enum class Outcome { MOVED, IN_LOCAL, DROPPED, TAKEN, FAILED }

    /**
     * Moves the files of [reviewed]'s downloads going to Local, counting them by chapter in [ReviewedDownloads.counts]
     * (kept: no files left, or a move holds them; any not counted when it returns are failed); null if none moved.
     * Never a file a planned move's old chapter also names; when [target] downloads into the same folder, never one of
     * [target]'s names.
     */
    private suspend fun move(reviewed: ReviewedDownloads, current: Manga, target: Manga, source: Source): Moved? {
        val counts = reviewed.counts
        val mangaDir = provider.findMangaDir(current.title, source) ?: run {
            // No folder: no files left to move
            counts.kept += reviewed.toLocal.size
            return null
        }
        files.recover(mangaDir to current)
        val folderName = mangaDir.name ?: return null
        val localRoot = storageManager.getLocalSourceDirectory() ?: return null

        // Nothing may write into the folder while it's being emptied
        val ids = reviewed.toLocal.mapTo(HashSet()) { it.id }
        downloadManager.getQueuedDownloadsByChapterId()
            .filterKeys { it in ids }
            .values.toList()
            .takeIf { it.isNotEmpty() }
            ?.let { downloadManager.cancelQueuedDownloads(it) }

        val targetSource = sourceManager.get(target.source)
        val shared = targetSource != null && provider.findMangaDir(target.title, targetSource)?.uri == mangaDir.uri
        val targetNames = if (shared) {
            getChaptersByMangaId.await(target.id).flatMapTo(HashSet()) { provider.chapterFileNames(it) }
        } else {
            emptySet()
        }
        val listed = mangaDir.listFiles().orEmpty().filter { file ->
            val name = file.name.orEmpty()
            !name.endsWith(Downloader.TMP_DIR_SUFFIX) &&
                !name.startsWith('.') &&
                (file.isDirectory || file.extension.equals("cbz", ignoreCase = true)) &&
                name !in targetNames
        }
        val owners = provider.fileOwners(getChaptersByMangaId.await(current.id))
        val planned = reviewed.moves?.moves.orEmpty().map { it.old }
        val entries = notMovedFiles(
            reviewed.toLocal,
            planned,
            { provider.chapterFiles(it, listed, owners) },
            { it.uri },
        )
        // A move holds all its files, or none are left: it stays where it is
        counts.kept += entries.count { it.files.isEmpty() && it.with == null }
        val chapterFiles = entries.filter { it.files.isNotEmpty() }
        if (chapterFiles.isEmpty()) return null

        val localDir = localRoot.findFile(folderName)?.takeIf { it.isDirectory }
            ?: localRoot.createDirectory(folderName)
            ?: return null
        // The provider may have named a new folder differently ("Name (1)"); the Local entry follows the real name
        val localDirName = localDir.name ?: return null
        // A Local copy set aside by an interrupted replace gets its name back before names are compared
        files.recover(localDir to null)
        val taken = files.names(localDir)?.mapTo(HashSet()) { it.lowercase() } ?: return null

        val moved = mutableListOf<Pair<String, Chapter>>()
        // Chapter id to what became of it
        val outcomes = HashMap<Long, Outcome>()
        entries.forEach { entry ->
            val chapter = entry.chapter
            // Files an earlier listed download took: this one went as that one did
            val outcome = if (entry.files.isEmpty()) {
                entry.with?.let { outcomes[it.id] ?: Outcome.FAILED } ?: return@forEach
            } else {
                val each = entry.files.map { file ->
                    val name = file.name ?: return@map Outcome.FAILED
                    val clash = name.lowercase() in taken
                    val result = moveOne(
                        file,
                        name,
                        clash,
                        reviewed.local[name],
                        verify = name in reviewed.localVerify,
                        mangaDir,
                        localDir,
                    )
                    if (result.first == Outcome.MOVED) result.second?.let { moved += it to chapter }
                    result.first
                }
                when {
                    Outcome.MOVED in each -> Outcome.MOVED
                    each.all { it == Outcome.IN_LOCAL } -> Outcome.IN_LOCAL
                    each.all { it == Outcome.IN_LOCAL || it == Outcome.DROPPED } -> Outcome.DROPPED
                    Outcome.TAKEN in each -> Outcome.TAKEN
                    else -> Outcome.FAILED
                }
            }
            outcomes[chapter.id] = outcome
            when (outcome) {
                Outcome.MOVED -> counts.toLocal++
                Outcome.IN_LOCAL -> counts.inLocal++
                Outcome.DROPPED -> counts.deleted++
                Outcome.TAKEN -> counts.localTaken++
                Outcome.FAILED -> counts.failed++
            }
        }
        logcat { "Moved ${counts.toLocal} of ${chapterFiles.size} downloads of ${current.title} to Local source" }
        // The cache follows what is left on disk (a chapter can keep a file that couldn't go)
        files.refresh(mangaDir to current)
        files.removeIfEmpty(current, source, mangaDir)

        if (moved.isNotEmpty()) writeDetails(current, localDir)
        return Moved(localDirName, moved)
    }

    /**
     * Moves [file] ([name], in [mangaDir]) into [localDir], or settles it as the review chose ([choice]) when the
     * name is [taken] there. [verify]: Keep Local only because the copies were identical at the review; unless they
     * still are, the file stays with the old entry. The outcome, with the name it has in Local when it moved.
     */
    private suspend fun moveOne(
        file: UniFile,
        name: String,
        taken: Boolean,
        choice: LocalChoice?,
        verify: Boolean,
        mangaDir: UniFile,
        localDir: UniFile,
    ): Pair<Outcome, String?> {
        fun plainMove(): Pair<Outcome, String?> = when {
            files.moveFile(file, mangaDir, localDir) != null -> Outcome.MOVED to name
            // Taken since the listing
            !files.isFree(localDir, name) -> Outcome.TAKEN to null
            else -> Outcome.FAILED to null
        }
        if (!taken) return plainMove()
        return when (choice) {
            // Taken since the review: nothing was decided for it
            null -> Outcome.TAKEN to null
            LocalChoice.KEEP_LOCAL -> {
                if (verify) {
                    val existing = localCopy(localDir, name)
                        // Gone from Local since the listing: nothing to keep there
                        ?: return plainMove()
                    if (!files.identical(file, existing)) {
                        logcat(LogPriority.WARN) { "$name changed in Local since the review, kept with the old entry" }
                        return Outcome.TAKEN to null
                    }
                }
                if (files.delete(file, mangaDir)) {
                    (if (verify) Outcome.IN_LOCAL else Outcome.DROPPED) to null
                } else {
                    logcat(LogPriority.WARN) { "Couldn't delete $name, kept with the old entry" }
                    Outcome.FAILED to null
                }
            }
            LocalChoice.KEEP_NEW -> {
                val existing = localCopy(localDir, name)
                    // Gone from Local since the listing: nothing to replace
                    ?: return plainMove()
                if (files.replace(file, mangaDir, localDir, name, listOf(existing), copy = false) != null) {
                    Outcome.MOVED to name
                } else {
                    // Whatever a failed step left is put right now
                    files.recover(mangaDir to null, localDir to null)
                    Outcome.FAILED to null
                }
            }
            LocalChoice.KEEP_BOTH -> {
                val placed = files.freeName(localDir, mangaDir, fileName = name)
                    ?.let { files.moveAs(file, mangaDir, localDir, it) }
                    ?.name
                if (placed != null) Outcome.MOVED to placed else Outcome.FAILED to null
            }
        }
    }

    /** [localDir]'s file named [name], ignoring case. */
    private fun localCopy(localDir: UniFile, name: String): UniFile? =
        localDir.listFiles().orEmpty().firstOrNull { it.name.equals(name, ignoreCase = true) }

    /** The old entry's details and cover, unless the Local folder has its own. */
    private fun writeDetails(current: Manga, localDir: UniFile) {
        val names = localDir.listFiles().orEmpty().mapNotNullTo(HashSet()) { it.name?.lowercase() }
        if (COMIC_INFO_FILE.lowercase() !in names) {
            localDir.createFile(COMIC_INFO_FILE)?.openOutputStream()?.use {
                it.write(xml.encodeToString(ComicInfo.serializer(), current.toSManga().getComicInfo()).toByteArray())
            }
        }
        if (names.none { it.substringBeforeLast('.') == "cover" }) {
            val cover = coverCache.getCustomCoverFile(current.id).takeIf { it.exists() }
                ?: coverCache.getCoverFile(current.thumbnailUrl)?.takeIf { it.exists() }
            if (cover != null) {
                localDir.createFile("cover.jpg")?.openOutputStream()?.use { out ->
                    cover.inputStream().use { it.copyTo(out) }
                }
            }
        }
    }

    private suspend fun addToLibrary(current: Manga, localDirName: String, moved: List<Pair<String, Chapter>>) {
        val local = networkToLocalManga(
            Manga.create().copy(source = LocalSource.ID, url = localDirName, title = current.title),
        )
        updateMangaFromRemote(local, updateDetails = true, updateChapters = true)
            .onFailure { logcat(LogPriority.ERROR, it) { "Failed to read the Local entry $localDirName" } }

        carryProgress(local, moved.toMap())

        if (!local.favorite) {
            updateManga.awaitAll(listOf(MangaUpdate(local.id) { favoriteAt = Clock.System.now() }))
            setMangaCategories.await(local.id, getCategories.await(current.id).map { it.id })
        }
    }

    /**
     * Gives the Local entry's chapters (by file name) the reading state of the old chapters they came from, keeping
     * whichever is further along.
     */
    private suspend fun carryProgress(local: Manga, oldByFileName: Map<String, Chapter>) {
        if (oldByFileName.isEmpty()) return
        val updates = getChaptersByMangaId.await(local.id).mapNotNull { localChapter ->
            // A Local chapter's url is "<folder>/<file name>"
            val old = oldByFileName[localChapter.url.substringAfter('/')] ?: return@mapNotNull null
            if (!old.read && !old.bookmark && old.lastPageRead == 0) return@mapNotNull null
            ChapterUpdate(localChapter.id) {
                read = old.read || localChapter.read
                bookmark = old.bookmark || localChapter.bookmark
                lastPageRead = maxOf(old.lastPageRead, localChapter.lastPageRead)
            }
        }
        updateChapter.awaitAll(updates)
    }
}
