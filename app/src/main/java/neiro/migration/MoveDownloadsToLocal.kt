package neiro.migration

import android.content.Context
import android.provider.DocumentsContract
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import java.io.File
import kotlin.time.Clock

/** One file operation at a time across migrations and conflict resolutions, so two never act on the same files. */
private val fileLock = Mutex()

/** Prefix of names this class gives files in flight; dot files are skipped by Local source and by the move. */
private const val STAGING_PREFIX = ".neiro-"

/** The name a Keep new copy has while it waits in the Local folder; recovered by the next attempt if left over. */
private fun stagedName(fileName: String) = "${STAGING_PREFIX}staged-$fileName"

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
    private val context: Context,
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
) {

    /**
     * Moves [current]'s downloads if the user chose to. Awaited and not cancellable once started, so the migration
     * only finishes with the files, the cache and the Local entry in a settled state. Never throws.
     */
    suspend operator fun invoke(current: Manga, currentSource: Source?, flags: Set<MigrationFlag>) {
        if (currentSource == null || preferences.action(flags) != OldDownloadsAction.MOVE_TO_LOCAL) return
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                // Only the file work holds the lock; the library update after it needs none
                val moved = fileLock.withLock { move(current, currentSource) } ?: return@withContext
                if (current.favorite) addToLibrary(current, moved.first, moved.second)
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to move downloads of ${current.title} to Local source" }
            }
        }
    }

    /** Returns the Local folder's name and the moved files' old chapters, or null if nothing moved. */
    private suspend fun move(current: Manga, source: Source): Pair<String, List<Pair<String, Chapter>>>? {
        val mangaDir = provider.findMangaDir(current.title, source) ?: return null
        val folderName = mangaDir.name ?: return null
        val localRoot = storageManager.getLocalSourceDirectory() ?: return null

        // Nothing may write into the folder while it's being emptied
        downloadManager.getQueuedDownloadsByChapterId().values
            .filter { it.manga.id == current.id }
            .takeIf { it.isNotEmpty() }
            ?.let { downloadManager.cancelQueuedDownloads(it) }

        val files = mangaDir.listFiles().orEmpty().filter { file ->
            val name = file.name.orEmpty()
            !name.endsWith(Downloader.TMP_DIR_SUFFIX) &&
                !name.startsWith('.') &&
                (file.isDirectory || file.extension.equals("cbz", ignoreCase = true))
        }
        if (files.isEmpty()) return null

        val localDir = localRoot.findFile(folderName)?.takeIf { it.isDirectory }
            ?: localRoot.createDirectory(folderName)
            ?: return null
        // The provider may have named a new folder differently ("Name (1)"); the Local entry follows the real name
        val localDirName = localDir.name ?: return null
        val taken = localDir.listFiles().orEmpty().mapNotNullTo(HashSet()) { it.name?.lowercase() }

        val oldChapters = HashMap<String, Chapter>()
        getChaptersByMangaId.await(current.id).forEach { chapter ->
            provider.getValidChapterDirNames(chapter.name, chapter.scanlator, chapter.url)
                .forEach { oldChapters.putIfAbsent(it, chapter) }
        }

        val conflicts = mutableListOf<DownloadConflict>()
        val moved = files.mapNotNull { file ->
            val name = file.name ?: return@mapNotNull null
            val conflict = DownloadConflict(current.id, current.source, current.title, localDirName, name)
            if (name.lowercase() in taken) {
                conflicts += conflict
                return@mapNotNull null
            }
            when {
                moveFile(file, mangaDir, localDir) != null -> name
                // Taken since the listing above; the copy stays for the user to compare
                localDir.hasName(name) -> null.also { conflicts += conflict }
                else -> null
            }
        }
        conflictStore.add(conflicts)
        if (moved.isEmpty()) return null
        logcat { "Moved ${moved.size} of ${files.size} downloads of ${current.title} to Local source" }

        downloadCache.removeChapters(moved.mapNotNull { oldChapters[it] }, current)
        removeIfEmpty(current, source, mangaDir)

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

    private suspend fun removeIfEmpty(manga: Manga, source: Source, mangaDir: UniFile) {
        if (!mangaDir.listFiles().isNullOrEmpty()) return
        mangaDir.delete()
        downloadCache.removeManga(manga)
        // Like a delete, the source's folder goes once it's empty
        provider.findSourceDir(source)?.takeIf { it.listFiles().isNullOrEmpty() }?.let {
            it.delete()
            downloadCache.removeSource(source)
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
        fileName in provider.getValidChapterDirNames(it.name, it.scanlator, it.url)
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
     * stays. A conflict already settled is left alone. Never throws.
     */
    suspend fun resolve(conflict: DownloadConflict, choice: ConflictChoice): Boolean =
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                val outcome = fileLock.withLock {
                    if (!conflictStore.isPending(conflict)) Resolved(null) else resolveNow(conflict, choice)
                } ?: return@withContext false
                outcome.kept?.let { (finalName, oldChapter) -> refreshLocal(conflict.localDir, finalName, oldChapter) }
                true
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to resolve the download conflict for ${conflict.fileName}" }
                false
            }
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
        recoverStaged(oldDir, localRoot.findFile(conflict.localDir), conflict.fileName)

        val incoming = oldDir?.findFile(conflict.fileName)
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
                    moveFile(incoming, oldDir, localDir) ?: return null
                } else {
                    // The new copy is in place under a staging name before the old one goes. Left over by a failure,
                    // the staged copy is put right by the next attempt (recoverStaged)
                    val stagingName = stagedName(conflict.fileName)
                    if (oldDir.hasName(stagingName) || localDir.hasName(stagingName)) return null
                    val staged = moveAs(incoming, oldDir, localDir, stagingName) ?: return null
                    if (!existing.delete()) {
                        // Back where it was: moved first, then its name restored
                        moveFile(staged, localDir, oldDir)?.renameTo(conflict.fileName)
                        return null
                    }
                    if (!staged.renameTo(conflict.fileName) || staged.name != conflict.fileName) return null
                }
                conflict.fileName
            }
            ConflictChoice.KEEP_BOTH -> {
                val moved = moveAs(incoming, oldDir, localDir, freeName(localDir, oldDir, conflict.fileName))
                    ?: return null
                moved.name ?: return null
            }
        }

        if (old != null) {
            if (oldChapter != null) downloadCache.removeChapter(oldChapter, old)
            removeIfEmpty(old, source, oldDir)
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

    /**
     * Puts back a Keep new copy an earlier attempt left under its staging name: in the Local folder it takes the
     * chapter's name if that's free (the old copy was already deleted), else it goes back to the download folder;
     * in the download folder it gets its name back.
     */
    private fun recoverStaged(oldDir: UniFile?, localDir: UniFile?, fileName: String) {
        val staged = stagedName(fileName)
        localDir?.findFile(staged)?.let { file ->
            when {
                !localDir.hasName(fileName) -> file.renameTo(fileName)
                oldDir != null && !oldDir.hasName(fileName) -> moveFile(file, localDir, oldDir)?.renameTo(fileName)
            }
        }
        oldDir?.findFile(staged)?.let { file ->
            if (!oldDir.hasName(fileName)) file.renameTo(fileName)
        }
    }

    /**
     * Moves [file] from [from] into [to] as [name]: renamed in [from] first, then moved, so no step ever takes a name
     * that's in use. Puts the name back if the move fails.
     */
    private fun moveAs(file: UniFile, from: UniFile, to: UniFile, name: String): UniFile? {
        val original = file.name ?: return null
        if (original != name && (!file.renameTo(name) || file.name != name)) {
            if (file.name != original) file.renameTo(original)
            return null
        }
        return moveFile(file, from, to) ?: run {
            if (original != name) file.renameTo(original)
            null
        }
    }

    /** "<name> (2)", "<name> (3)", ... keeping a .cbz extension; [fileName] itself if free. Free in both folders. */
    private fun freeName(localDir: UniFile, oldDir: UniFile, fileName: String): String {
        val taken = listOf(localDir, oldDir)
            .flatMap { it.listFiles().orEmpty().toList() }
            .mapNotNullTo(HashSet()) { it.name?.lowercase() }
        if (fileName.lowercase() !in taken) return fileName
        val extension = fileName.substringAfterLast('.', "").takeIf { it.equals("cbz", ignoreCase = true) }
        val base = if (extension != null) fileName.substringBeforeLast('.') else fileName
        return generateSequence(2) { it + 1 }
            .map { n -> "$base ($n)" + (extension?.let { ".$it" }.orEmpty()) }
            .first { it.lowercase() !in taken }
    }

    private fun UniFile.hasName(name: String) = listFiles().orEmpty().any { it.name.equals(name, ignoreCase = true) }

    /**
     * Moves [file] from [from] into [to] under its own name, never replacing anything there: a rename on plain
     * storage, a provider move on SAF, else copy then delete. Returns the file at its new place, or null with [file]
     * untouched.
     */
    private fun moveFile(file: UniFile, from: UniFile, to: UniFile): UniFile? {
        val name = file.name ?: return null
        if (to.hasName(name)) return null
        try {
            val sourcePath = file.uri.takeIf { it.scheme == "file" }?.path
            val targetPath = to.uri.takeIf { it.scheme == "file" }?.path
            if (sourcePath != null && targetPath != null) {
                val target = File(targetPath, name)
                // rename(2) replaces an existing target, so it's checked right before
                if (!target.exists() && File(sourcePath).renameTo(target)) return UniFile.fromFile(target)
            } else if (
                DocumentsContract.isDocumentUri(context, file.uri) && DocumentsContract.isDocumentUri(context, to.uri)
            ) {
                // Fails rather than replace an existing document
                DocumentsContract.moveDocument(context.contentResolver, file.uri, from.uri, to.uri)
                    ?.let { return UniFile.fromUri(context, it) }
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't move $name directly, copying" }
        }
        return copyThenDelete(file, from, to, name)
    }

    private fun copyThenDelete(file: UniFile, from: UniFile, to: UniFile, name: String): UniFile? {
        val tmpName = freeName(to, from, "$STAGING_PREFIX$name.copy")
        val copied = try {
            copy(file, to, tmpName)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to copy $name" }
            null
        }
        if (copied == null || to.hasName(name) || !copied.renameTo(name) || copied.name != name) {
            (copied ?: to.findFile(tmpName))?.takeIf { it.name == tmpName }?.delete()
            return null
        }
        file.delete()
        return copied
    }

    private fun copy(file: UniFile, to: UniFile, name: String): UniFile? {
        if (file.isDirectory) {
            val dir = to.createDirectory(name) ?: return null
            file.listFiles().orEmpty().forEach { child ->
                copy(child, dir, child.name ?: return null) ?: return null
            }
            return dir
        }
        val target = to.createFile(name) ?: return null
        file.openInputStream().use { input -> target.openOutputStream().use { input.copyTo(it) } }
        return target.takeIf { it.length() == file.length() }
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
