package neiro.explorer

import android.content.Context
import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.interactor.UpdateManga
import logcat.LogPriority
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.downloads.LocalChapterState
import neiro.downloads.LocalEnd
import neiro.downloads.LocalSink
import neiro.downloads.MoveFile
import neiro.downloads.collisionKey
import neiro.downloads.isCbz
import neiro.downloads.withoutCbz
import neiro.migration.MigrationMessage
import neiro.migration.MigrationMessages
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.i18n.MR
import tachiyomi.source.local.LocalSource
import java.text.NumberFormat
import kotlin.time.Clock

/**
 * To Local's plan, pure: downloads go into Local source's series folder as they are (Local reads a chapter folder or
 * an archive, and takes the chapter's name from the ComicInfo the downloader wrote), each under its own name unless
 * that is taken there, then `name (2)`, `name (3)`; and each chapter's state travels with its file to the Local
 * chapter it becomes.
 */
internal object ToLocalPlan {

    /** The name in Local's folder for each of [files] (in order), given the names [taken] there now. */
    fun finals(files: List<String>, taken: Collection<String>): Map<String, String> {
        val used = taken.mapTo(HashSet(), ::collisionKey)
        return files.associateWith { file ->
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
     * URL is `<folder>/<file>`, so each finds its own file's. Only ever more read: read and bookmark are added, never
     * taken away, and progress only goes forward on an unread chapter.
     */
    fun updates(end: LocalEnd, chapters: List<Chapter>): List<ChapterUpdate> {
        val byUrl = chapters.associateBy { it.url }
        return end.states.mapNotNull { state ->
            val chapter = byUrl["${end.folder}/${state.file}"] ?: return@mapNotNull null
            val read = state.read && !chapter.read
            val bookmark = state.bookmark && !chapter.bookmark
            val progress = !chapter.read && !state.read && state.lastPageRead > chapter.lastPageRead
            if (!read && !bookmark && !progress) return@mapNotNull null
            ChapterUpdate(chapter.id) {
                if (read) this.read = true
                if (bookmark) this.bookmark = true
                if (progress) lastPageRead = state.lastPageRead
            }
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
    private val messages: MigrationMessages,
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
                MigrationMessage(
                    context.pluralStringResource(MR.plurals.neiro_explorer_to_local_done, placed.size, count),
                ),
            )
        }
        return true
    }
}
