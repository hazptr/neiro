package neiro.downloads

import android.content.Context
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.cache.CoverCache
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.migration.DownloadCounts
import neiro.migration.DownloadFiles
import neiro.pill.MoveKind
import neiro.pill.MoveProgress
import neiro.pill.PillMessage
import neiro.pill.PillMessages
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.MR
import tachiyomi.source.local.LocalSource
import java.io.IOException
import java.text.NumberFormat
import kotlin.time.Clock

/**
 * To Local's plan, pure: downloads go into Local source's series folder as they are (Local reads a chapter folder or
 * an archive, and takes the chapter's name from the ComicInfo the downloader wrote), each under its own name unless
 * that is taken there, then `name (2)`, `name (3)`; and each chapter's state travels with its file to the Local
 * chapter it becomes.
 */
internal object ToLocalPlan {

    /** The name in Local's folder for each file of [taken] (in order), given the names [there] now. */
    fun finals(taken: Taken, there: Collection<String>): Map<String, String> {
        val used = there.mapTo(HashSet(), ::collisionKey)
        return taken.files.associateWith { file ->
            val stem = file.withoutCbz
            val suffix = if (file.isCbz) file.substring(stem.length) else ""
            val name = generateSequence(1) { it + 1 }
                .map { n -> if (n == 1) file else "$stem ($n)$suffix" }
                .first { collisionKey(it) !in used }
            used += collisionKey(name)
            name
        }
    }

    /** The batch's files: each download to its final name, no row (Local reads the folder). */
    fun moves(finals: Map<String, String>): List<MoveFile> =
        finals.map { (original, final) -> MoveFile(original, final, row = null) }

    /**
     * What ends the batch into Local's folder [folder]: the state of each download's old chapter ([chapters], by
     * original name) that has any, under its final name.
     */
    fun end(folder: String, finals: Map<String, String>, chapters: Map<String, Chapter>): LocalEnd = LocalEnd(
        folder = folder,
        states = finals.mapNotNull { (original, final) ->
            val chapter = chapters[original] ?: return@mapNotNull null
            if (!chapter.read && !chapter.bookmark && chapter.lastPageRead == 0) return@mapNotNull null
            LocalChapterState(final, chapter.read, chapter.bookmark, chapter.lastPageRead)
        },
    )

    /**
     * The Local chapter of [end]'s folder ([localChapters]) each old chapter of [chapters] (by original name) became,
     * by old chapter id: the one whose URL `<folder>/<file>` names its download's final name in [finals].
     */
    fun became(
        folder: String,
        finals: Map<String, String>,
        chapters: Map<String, Chapter>,
        localChapters: List<Chapter>,
    ): Map<Long, Chapter> {
        val byUrl = localChapters.associateBy { it.url }
        return finals.mapNotNull { (original, final) ->
            val old = chapters[original] ?: return@mapNotNull null
            val local = byUrl["$folder/$final"] ?: return@mapNotNull null
            old.id to local
        }.toMap()
    }

    /**
     * The updates handing Local's chapters of [end]'s folder ([chapters]) their downloads' states: a Local chapter's
     * URL is `<folder>/<file>`, so each finds its own file's.
     */
    fun updates(end: LocalEnd, chapters: List<Chapter>): List<ChapterUpdate> {
        val byUrl = chapters.associateBy { it.url }
        return end.states.mapNotNull { state ->
            val chapter = byUrl["${end.folder}/${state.file}"] ?: return@mapNotNull null
            NotOnSourcePlan.carried(chapter, state.read, state.bookmark, state.lastPageRead)
        }
    }
}

/**
 * Makes the Local source entry a To Local batch ends with ([LocalEnd]), by the move or by the recovery after the app
 * stopped: the entry for the folder (the one in the database, else a new one), refreshed from the folder as Local reads
 * it, put in the library, its chapters given their downloads' states. Each step can run again.
 */
@Inject
class LocalEnds(
    private val context: Context,
    private val mangaRepository: MangaRepository,
    private val networkToLocalManga: NetworkToLocalManga,
    private val updateMangaFromRemote: Lazy<UpdateMangaFromRemote>,
    private val updateManga: UpdateManga,
    private val chapterRepository: ChapterRepository,
    private val messages: PillMessages,
) : LocalSink {

    override suspend fun end(end: LocalEnd, placed: List<String>, recovered: Boolean): Boolean {
        val manga = mangaRepository.getMangaByUrlAndSourceId(end.folder, LocalSource.ID)
            ?: networkToLocalManga(Manga.create().copy(url = end.folder, title = end.folder, source = LocalSource.ID))
        val refreshed = updateMangaFromRemote.value(manga, updateDetails = true, updateChapters = true)
        if (refreshed.isFailure) {
            logcat(LogPriority.WARN) { "Local entry ${end.folder} not refreshed yet" }
            return false
        }
        if (!manga.favorite) {
            val added = updateManga.awaitAll(listOf(MangaUpdate(manga.id) { favoriteAt = Clock.System.now() }))
            if (!added) return false
        }
        val updates = ToLocalPlan.updates(end, chapterRepository.getChapterByMangaId(manga.id))
        if (updates.isNotEmpty()) chapterRepository.updateAll(updates)
        logcat(LogPriority.INFO) { "Local entry ${end.folder}: ${placed.size} downloads, ${updates.size} states" }
        if (recovered && placed.isNotEmpty()) {
            val count = NumberFormat.getIntegerInstance().format(placed.size)
            messages.messages.trySend(
                PillMessage(
                    context.pluralStringResource(MR.plurals.neiro_explorer_to_local_done, placed.size, count),
                ),
            )
        }
        return true
    }
}

/** To Local: what the user picked in the list of downloads goes into Local source's folder. */
@Inject
class MoveToLocal internal constructor(
    private val files: DownloadFiles,
    private val folders: StoredFolders,
    private val sizes: DownloadSizes,
    private val fs: MoveFs,
    private val chapterFiles: ChapterFiles,
    private val storageManager: StorageManager,
    private val sourceManager: SourceManager,
    private val mangaRepository: MangaRepository,
    private val chapterRepository: ChapterRepository,
    private val coverCache: CoverCache,
    private val messages: PillMessages,
) {
    /**
     * Moves the [picked] downloads into Local source's folder of the series' folder name, as one journaled batch whose end
     * makes the Local entry, puts it in the library and hands its chapters the downloads' states ([LocalEnds]). How many
     * went, and how many didn't.
     */
    internal suspend fun move(picked: PickedFiles): DownloadCounts {
        val counts = DownloadCounts(copy = false)
        val ref = picked.folder
        val origin = folders.place(ref)
        val localRoot = storageManager.getLocalSourceDirectory()
        if (origin == null || localRoot == null) {
            counts.failed = picked.files.size
            return counts
        }
        val name = ref.series
        val localRef = FolderRef.local(name)
        files.withFolders(listOf(ref, localRef)) {
            withContext(NonCancellable) {
                val made = localRoot.findFile(name) == null
                val localDir = localRoot.findFile(name)?.takeIf { it.isDirectory } ?: localRoot.createDirectory(name)
                if (localDir == null) {
                    counts.failed = picked.files.size
                    return@withContext
                }
                val local = Place(localRef, localDir.uri.toString())
                try {
                    files.recover(origin, local)
                    val entries = folders.chapterEntries(origin) ?: throw IOException("Couldn't list $ref")
                    val key = DownloadIndex.folderKey(ref.source, ref.series)
                    val taken = chapterFiles.taken(key, entries, picked.wanted)
                    val there = (fs.list(local.uri) as? Listing.Listed)?.nodes?.map { it.name }
                        ?: throw IOException("Couldn't list Local's $name")
                    val finals = ToLocalPlan.finals(taken, there)
                    val manga = picked.manga
                    val source = manga?.let { sourceManager.getOrStub(it.source) }
                    val chapterOf = manga?.let { m ->
                        chapterFiles.chapterOf(m, chapterRepository.getChapterByMangaId(m.id), entries)
                    }.orEmpty()
                    if (there.none { it.substringBeforeLast('.').equals("cover", ignoreCase = true) }) {
                        manga?.let { writeCover(it, localDir) }
                    }
                    val keptGoing = manga?.let { m ->
                        NotOnSource.deletes(m, source!!, taken.files.mapNotNull(chapterOf::get))
                    }
                    messages.progress(MoveProgress(0, finals.size, MoveKind.MOVE))
                    val outcomes = files.moves.move(
                        origin = origin,
                        target = local,
                        files = ToLocalPlan.moves(finals),
                        keep = false,
                        reserved = emptyList(),
                        series = null,
                        local = ToLocalPlan.end(name, finals, chapterOf),
                        onEach = { done, total -> messages.progress(MoveProgress(done, total, MoveKind.MOVE)) },
                        resync = { folders.resyncFolder(ref) },
                    )
                    counts.placed = outcomes.count { it == Outcome.PLACED }
                    counts.failed = outcomes.size - counts.placed
                    if (manga != null && keptGoing != null) {
                        val localChapters = mangaRepository.getMangaByUrlAndSourceId(name, LocalSource.ID)
                            ?.let { chapterRepository.getChapterByMangaId(it.id) }.orEmpty()
                        val became = ToLocalPlan.became(name, finals, chapterOf, localChapters)
                        val settled = finals.keys.zip(outcomes)
                            .mapNotNull { (file, outcome) -> chapterOf[file]?.let { it.id to outcome } }.toMap()
                        NotOnSource.onDownloadsMoved(manga, keptGoing, settled, became)
                    }
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to move the downloads of $ref to Local" }
                    counts.failed += picked.files.size
                } finally {
                    messages.progress(null)
                    folders.removeIfEmpty(ref)
                    if (made && counts.placed == 0) {
                        if ((fs.list(local.uri) as? Listing.Listed)?.nodes?.isEmpty() == true) localDir.delete()
                    }
                }
            }
        }
        sizes.refresh(listOf(ref))
        return counts
    }

    /** The series' cover (its own, else the cached one) as Local's `cover.jpg` in [dir]. */
    private fun writeCover(manga: Manga, dir: UniFile) {
        try {
            val cover = coverCache.getCustomCoverFile(manga.id).takeIf { it.exists() }
                ?: coverCache.getCoverFile(manga.thumbnailUrl)?.takeIf { it.exists() }
                ?: return
            val file = dir.createFile("cover.jpg") ?: return
            file.openOutputStream().use { out -> cover.inputStream().use { it.copyTo(out) } }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "No cover for the Local entry of ${manga.title}" }
        }
    }
}
