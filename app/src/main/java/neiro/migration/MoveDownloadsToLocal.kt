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
import mihon.domain.migration.models.MigrationFlag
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
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.source.local.LocalSource
import kotlin.time.Clock

/**
 * Moves a migrated entry's downloads into Local source, as `<local>/<the download folder's name>/<chapter>`, and
 * adds that Local entry to the library with the old entry's categories and reading progress.
 *
 * Runs when the user chose Move to Local source ([OldDownloadsPreferences]). Never replaces a file: a chapter whose
 * name is already taken in the Local folder (ignoring case) stays where it is, as a download of the old entry, and
 * becomes a [DownloadConflict] for the user to settle with [resolve].
 */
@Inject
class MoveDownloadsToLocal(
    private val preferences: OldDownloadsPreferences,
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
    private val getManga: GetManga,
    private val getMangaByUrlAndSourceId: GetMangaByUrlAndSourceId,
    private val sourceManager: SourceManager,
    private val conflictStore: DownloadConflictStore,
    private val files: DownloadFiles,
) {

    /**
     * Moves [current]'s downloads if the user chose to, after a migration to [target]. Awaited; waiting for other file
     * work can be cancelled, but once the files move, they and the Local entry finish, so the migration only ends
     * with the files, the cache and the Local entry in a settled state. Never throws otherwise.
     */
    suspend operator fun invoke(current: Manga, target: Manga, currentSource: Source?, flags: Set<MigrationFlag>) {
        if (preferences.action(flags) != OldDownloadsAction.MOVE_TO_LOCAL) return
        withContext(Dispatchers.IO) {
            // An uninstalled extension's stub names the same download folder
            val source = currentSource ?: sourceManager.getOrStub(current.source)
            // As stored: the migration's sync may have renamed it, and its title names its download folder
            val storedTarget = getManga.await(target.id) ?: target
            val moved = try {
                // Only the file work holds the lock; the library update after it needs none
                files.withFileLock { move(current, storedTarget, source) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Failed to move downloads of ${current.title} to Local source" }
                null
            } ?: return@withContext
            if (!current.favorite) return@withContext
            withContext(NonCancellable) {
                try {
                    addToLibrary(current, moved.first, moved.second)
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to add the Local entry ${moved.first} to the library" }
                }
            }
        }
    }

    /**
     * Returns the Local folder's name and the moved files' old chapters, or null if nothing moved. When [target]
     * downloads into the same folder, only files of the old entry's chapters that none of [target]'s use move.
     */
    private suspend fun move(
        current: Manga,
        target: Manga,
        source: Source,
    ): Pair<String, List<Pair<String, Chapter>>>? {
        val mangaDir = provider.findMangaDir(current.title, source) ?: return null
        files.recover(mangaDir to current)
        val folderName = mangaDir.name ?: return null
        val localRoot = storageManager.getLocalSourceDirectory() ?: return null

        // Nothing may write into the folder while it's being emptied
        downloadManager.getQueuedDownloadsByChapterId().values
            .filter { it.manga.id == current.id }
            .takeIf { it.isNotEmpty() }
            ?.let { downloadManager.cancelQueuedDownloads(it) }

        val oldChapters = HashMap<String, Chapter>()
        getChaptersByMangaId.await(current.id).forEach { chapter ->
            provider.chapterFileNames(chapter).forEach { oldChapters.putIfAbsent(it, chapter) }
        }
        val targetSource = sourceManager.get(target.source)
        val shared = targetSource != null && provider.findMangaDir(target.title, targetSource)?.uri == mangaDir.uri
        val targetNames = if (shared) {
            getChaptersByMangaId.await(target.id).flatMapTo(HashSet()) { provider.chapterFileNames(it) }
        } else {
            emptySet()
        }

        val chapterFiles = mangaDir.listFiles().orEmpty().filter { file ->
            val name = file.name.orEmpty()
            !name.endsWith(Downloader.TMP_DIR_SUFFIX) &&
                !name.startsWith('.') &&
                (file.isDirectory || file.extension.equals("cbz", ignoreCase = true)) &&
                (!shared || (name in oldChapters && name !in targetNames))
        }
        if (chapterFiles.isEmpty()) return null

        val localDir = localRoot.findFile(folderName)?.takeIf { it.isDirectory }
            ?: localRoot.createDirectory(folderName)
            ?: return null
        // The provider may have named a new folder differently ("Name (1)"); the Local entry follows the real name
        val localDirName = localDir.name ?: return null
        // A Local copy set aside by an interrupted Keep new gets its name back before names are compared
        files.recover(localDir to null)
        val taken = files.names(localDir)?.mapTo(HashSet()) { it.lowercase() } ?: return null

        val conflicts = mutableListOf<DownloadConflict>()
        val moved = chapterFiles.mapNotNull { file ->
            val name = file.name ?: return@mapNotNull null
            val conflict = DownloadConflict(current.id, current.source, current.title, localDirName, name)
            if (name.lowercase() in taken) {
                conflicts += conflict
                return@mapNotNull null
            }
            when {
                files.moveFile(file, mangaDir, localDir) != null -> name
                // Taken since the listing above; the copy stays for the user to compare
                !files.isFree(localDir, name) -> null.also { conflicts += conflict }
                else -> null
            }
        }
        conflictStore.add(conflicts)
        if (moved.isEmpty()) return null
        logcat { "Moved ${moved.size} of ${chapterFiles.size} downloads of ${current.title} to Local source" }

        downloadCache.removeChapters(moved.mapNotNull { oldChapters[it] }, current)
        files.removeIfEmpty(current, source, mangaDir)

        writeDetails(current, localDir)
        return localDirName to moved.mapNotNull { name -> oldChapters[name]?.let { name to it } }
    }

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
        updateMangaFromRemote(local, fetchDetails = true, fetchChapters = true)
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

    private fun findChapter(chapters: List<Chapter>, fileName: String): Chapter? = chapters.firstOrNull {
        fileName in provider.chapterFileNames(it)
    }

    /** Both sides of [conflict] as they are now; a side is null when its file is gone. */
    suspend fun inspect(conflict: DownloadConflict): ConflictSides = withContext(Dispatchers.IO) {
        val old = getManga.await(conflict.oldMangaId)
        val source = sourceManager.getOrStub(conflict.oldSourceId)
        val incomingFile = provider.findMangaDir(conflict.oldTitle, source)?.findFile(conflict.fileName)
        val oldChapter = old?.let { findChapter(getChaptersByMangaId.await(it.id), conflict.fileName) }

        val localFile = storageManager.getLocalSourceDirectory()
            ?.findFile(conflict.localDir)
            ?.findFile(conflict.fileName)
        val local = getMangaByUrlAndSourceId.await(conflict.localDir, LocalSource.ID)
        val localChapter = local?.let { manga ->
            getChaptersByMangaId.await(manga.id).firstOrNull { it.url == "${conflict.localDir}/${conflict.fileName}" }
        }

        ConflictSides(
            title = local?.title ?: conflict.oldTitle,
            chapterName = oldChapter?.name ?: localChapter?.name ?: conflict.fileName,
            oldSourceName = source.name,
            local = localFile?.let { ConflictFile(it, local?.id, localChapter?.id) },
            incoming = incomingFile?.let { ConflictFile(it, old?.id, oldChapter?.id) },
        )
    }

    /**
     * Settles [conflict] as chosen. Returns false if it couldn't, with both files as they were; the conflict then
     * stays. A conflict already settled is left alone. Waiting for other file work can be cancelled; once the files
     * move, the Local entry's update finishes too. Never throws otherwise.
     */
    suspend fun resolve(conflict: DownloadConflict, choice: ConflictChoice): Boolean =
        withContext(Dispatchers.IO) {
            val outcome = try {
                files.withFileLock {
                    if (!conflictStore.isPending(conflict)) Resolved(null) else resolveNow(conflict, choice)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Failed to resolve the download conflict for ${conflict.fileName}" }
                return@withContext false
            } ?: return@withContext false
            withContext(NonCancellable) {
                try {
                    outcome.kept?.let { (finalName, oldChapter) ->
                        refreshLocal(conflict.localDir, finalName, oldChapter)
                    }
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to refresh the Local entry ${conflict.localDir}" }
                }
            }
            true
        }

    /** [kept]: the file name the new copy now has in the Local folder, and the old chapter it came from. */
    private class Resolved(val kept: Pair<String, Chapter?>?)

    /** Null when it couldn't; the conflict then stays. */
    private suspend fun resolveNow(conflict: DownloadConflict, choice: ConflictChoice): Resolved? {
        // The old entry may have left the database since; its download folder is found by title and source
        val old = getManga.await(conflict.oldMangaId)
        val source = sourceManager.getOrStub(conflict.oldSourceId)
        val oldDir = provider.findMangaDir(conflict.oldTitle, source)
        val localRoot = storageManager.getLocalSourceDirectory() ?: return null
        files.recover(oldDir to old, localRoot.findFile(conflict.localDir) to null)

        // A folder that couldn't be listed says nothing about the file: the conflict stays
        val incoming = oldDir?.let { dir ->
            when (files.hasExact(dir, conflict.fileName)) {
                null -> return null
                true -> files.fileAt(dir, conflict.fileName) ?: return null
                false -> null
            }
        }
        if (incoming == null) {
            // Only a folder that's really there and lacks the file means the download is gone; anything else may be
            // storage that's unavailable right now
            val gone = if (oldDir != null) {
                oldDir.exists()
            } else {
                storageManager.getDownloadsDirectory()?.exists() == true
            }
            if (!gone) return null
            conflictStore.remove(conflict)
            return Resolved(null)
        }
        val localDir = localRoot.findFile(conflict.localDir)
            ?: localRoot.createDirectory(conflict.localDir)
            ?: return null
        val existing = localDir.listFiles().orEmpty()
            .firstOrNull { it.name.equals(conflict.fileName, ignoreCase = true) }
        val oldChapter = old?.let { findChapter(getChaptersByMangaId.await(it.id), conflict.fileName) }

        val finalName = when (if (existing == null) ConflictChoice.KEEP_NEW else choice) {
            ConflictChoice.KEEP_LOCAL -> {
                if (!incoming.delete()) return null
                null
            }
            ConflictChoice.KEEP_NEW -> {
                if (existing == null) {
                    files.moveFile(incoming, oldDir, localDir) ?: return null
                } else {
                    files.replace(incoming, oldDir, localDir, conflict.fileName, listOf(existing), copy = false)
                        ?: return null.also {
                            files.recover(oldDir to old, localDir to null)
                            files.refresh(oldDir to old)
                        }
                }
                conflict.fileName
            }
            ConflictChoice.KEEP_BOTH -> {
                val freeName = files.freeName(localDir, oldDir, fileName = conflict.fileName) ?: return null
                val moved = files.moveAs(incoming, oldDir, localDir, freeName) ?: return null
                moved.name ?: return null
            }
        }

        if (old != null) {
            if (oldChapter != null) downloadCache.removeChapter(oldChapter, old)
            files.removeIfEmpty(old, source, oldDir)
        }
        conflictStore.remove(conflict)
        return Resolved(finalName?.let { it to oldChapter })
    }

    /** Re-reads the Local entry after a copy came in, and gives the chapter the old one's progress. */
    private suspend fun refreshLocal(localDirName: String, fileName: String, oldChapter: Chapter?) {
        val local = getMangaByUrlAndSourceId.await(localDirName, LocalSource.ID) ?: return
        updateMangaFromRemote(local, fetchChapters = true)
            .onFailure { logcat(LogPriority.ERROR, it) { "Failed to read Local entry $localDirName" } }
        if (oldChapter != null) carryProgress(local, mapOf(fileName to oldChapter))
    }
}

/** A conflict's two files. [mangaId] and [chapterId] open the file in the reader, when it has a chapter. */
class ConflictFile(val file: UniFile, val mangaId: Long?, val chapterId: Long?)

class ConflictSides(
    val title: String,
    val chapterName: String,
    val oldSourceName: String,
    val local: ConflictFile?,
    val incoming: ConflictFile?,
)
