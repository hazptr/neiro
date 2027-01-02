package neiro.migration

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import logcat.LogPriority
import neiro.details.sourceTitle
import neiro.downloads.ChapterFiles
import neiro.downloads.DownloadIndex
import neiro.downloads.DownloadSizes
import neiro.downloads.KeptRow
import neiro.downloads.NotOnSource
import neiro.downloads.NotOnSourcePlan
import neiro.downloads.PickedFiles
import neiro.downloads.Place
import neiro.downloads.StoredFolders
import neiro.downloads.Taken
import neiro.downloads.collisionKey
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import java.io.IOException

/**
 * Move to…'s origin: a series folder as a migration's old entry. Pure.
 *
 * Its downloads are its database series' downloads as a migration finds them ([dbDownloads]), plus a chapter made from
 * its name ([FolderChapters]) for each of its other chapter entries, so nothing stays behind; only those [taken]. Rows are labelled with the source's name ([sourceName], null when the
 * app doesn't know the source: the folder's name without its language tag), told apart by its id ([sourceId], else
 * one made from the folder's name).
 */
internal object PickedOrigin {

    fun of(
        place: Place,
        title: String,
        entries: Collection<String>,
        dbDownloads: Map<Chapter, String>,
        taken: Taken,
        sourceName: String?,
        sourceId: Long?,
        sourceLanguage: String?,
        kept: Map<String, KeptRow>,
    ): DownloadOrigin {
        val (folderLabel, folderLanguage) = FolderChapters.label(place.ref.source)
        val language = sourceLanguage ?: folderLanguage
        val claimed = dbDownloads.values.mapTo(HashSet(), ::collisionKey)
        val others = entries.filter { collisionKey(it) !in claimed }
        val made = FolderChapters.chapters(title, others, language)
        val downloads = (dbDownloads + made).filterValues { it in taken }
        return DownloadOrigin(
            place = place,
            title = title,
            names = entries.toSet(),
            downloads = downloads,
            label = sourceName ?: folderLabel,
            sourceId = sourceId ?: FolderChapters.sourceId(place.ref.source),
            language = language,
            kept = kept,
        )
    }

    /** What Move to… hands the listed chapters it merges downloads onto ([plan]'s merges). */
    fun carried(plan: MigrationPlan): List<ChapterUpdate> = plan.merges.mapNotNull { (old, onto) ->
        NotOnSourcePlan.carried(onto, old.read, old.bookmark, old.lastPageRead)
    }
}

/** Move to…: what the user picked in the list of downloads goes onto a series as a migration onto it would take it. */
@Inject
class MovePicked internal constructor(
    private val files: DownloadFiles,
    private val folders: StoredFolders,
    private val sizes: DownloadSizes,
    private val chapterFiles: ChapterFiles,
    private val migrate: MoveDownloadsToTarget,
    private val chapterRepository: ChapterRepository,
    private val sourceManager: SourceManager,
) {
    /**
     * Moves the [picked] downloads onto [target] ([MoveDownloadsToTarget.moveDownloads]): exact matches merge onto listed
     * chapters, the rest become rows labelled with the old source. No library change. How many went, and how many didn't.
     */
    internal suspend fun move(picked: PickedFiles, target: Manga): DownloadCounts {
        val counts = DownloadCounts(copy = false)
        val ref = picked.folder
        val origin = folders.place(ref)
        if (origin == null) {
            counts.failed = picked.files.size
            return counts
        }
        if (picked.manga?.id == target.id) return counts
        val targetSource = sourceManager.getOrStub(target.source)
        val (targetDir, targetPlace) = migrate.targetFolder(target, targetSource)
        files.withFolders(listOf(ref, targetPlace.ref)) {
            withContext(NonCancellable) {
                try {
                    files.recover(origin, targetPlace)
                    val manga = picked.manga
                    val source = manga?.let { sourceManager.getOrStub(it.source) }
                    val entries = folders.chapterEntries(origin) ?: throw IOException("Couldn't list $ref")
                    val key = DownloadIndex.folderKey(ref.source, ref.series)
                    val taken = chapterFiles.taken(key, entries, picked.wanted)
                    // Of a chapter's files the one that goes
                    val dbDownloads = manga?.let { m ->
                        chapterFiles.chapterOf(m, chapterRepository.getChapterByMangaId(m.id), entries)
                            .filterKeys { it in taken }.entries.associate { (file, chapter) -> chapter to file }
                    }.orEmpty()
                    val from = PickedOrigin.of(
                        place = origin,
                        title = manga?.sourceTitle ?: ref.series,
                        entries = entries,
                        dbDownloads = dbDownloads,
                        taken = taken,
                        // Two sources of one name are told apart by their language, as a migration does
                        sourceName = source?.let { if (it.name == targetSource.name) it.toString() else it.name },
                        sourceId = source?.id,
                        sourceLanguage = source?.language,
                        kept = manga?.let { NotOnSource.keptNow(it) }.orEmpty(),
                    )
                    if (from.downloads.isEmpty()) return@withContext
                    val keptGoing = manga?.let { m ->
                        NotOnSource.deletes(m, source!!, from.downloads.keys.filter { it.id > 0 })
                    }
                    val moved = migrate.moveDownloads(
                        origin = from,
                        target = target,
                        targetSource = targetSource,
                        targetPlace = targetPlace,
                        copy = false,
                        chapterState = true,
                        end = null,
                        counts = counts,
                        beforeFiles = { plan ->
                            PickedOrigin.carried(plan).takeIf { it.isNotEmpty() }?.let { chapterRepository.updateAll(it) }
                        },
                        resync = {
                            folders.refresh(targetDir to target)
                            folders.resyncFolder(ref)
                        },
                    )
                    if (manga != null && keptGoing != null) {
                        val became = moved.became(chapterRepository.getChapterByMangaId(target.id))
                        NotOnSource.onDownloadsMoved(manga, keptGoing, moved.outcomes, became)
                    }
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to move the downloads of $ref" }
                    counts.failed = maxOf(counts.failed, picked.files.size - counts.placed)
                } finally {
                    folders.removeIfEmpty(ref)
                    if (counts.placed == 0) folders.removeIfEmpty(targetPlace.ref)
                }
            }
        }
        sizes.refresh(listOf(ref, targetPlace.ref))
        return counts
    }
}
