package mihon.domain.migration.usecases

import dev.zacsweers.metro.Inject
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import mihon.core.metro.AppCoroutineScope
import mihon.domain.migration.models.MigrationFlag
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.chapters.isRecognizedNumber
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.repository.TrackRepository

@Inject
class MigrateMangaUseCase(
    @AppCoroutineScope private val scope: CoroutineScope,
    private val sourcePreferences: SourcePreferences,
    private val trackerManager: TrackerManager,
    private val sourceManager: SourceManager,
    private val downloadManager: DownloadManager,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val chapterRepository: ChapterRepository,
    private val getCategories: GetCategories,
    private val mangaRepository: MangaRepository,
    private val getTracks: GetTracks,
    private val trackRepository: TrackRepository,
    private val updateMangaFromRemote: UpdateMangaFromRemote,
    private val moveDownloadsToTarget: neiro.migration.MoveDownloadsToTarget,
) {
    private val enhancedServices by lazy { trackerManager.trackers.filterIsInstance<EnhancedTracker>() }

    suspend operator fun invoke(current: Manga, target: Manga, replace: Boolean) {
        val targetSource = sourceManager.get(target.source) ?: return
        val currentSource = sourceManager.get(current.source)
        val flags = sourcePreferences.migrationFlags.get()

        try {
            val _ = updateMangaFromRemote(target, updateChapters = true).getOrThrow()
            val downloadMoves = moveDownloadsToTarget.plan(current, target, replace)

            // Update chapters read, bookmark and dateFetch
            if (MigrationFlag.CHAPTER in flags) {
                val prevMangaChapters = getChaptersByMangaId.await(current.id)
                val mangaChapters = getChaptersByMangaId.await(target.id)

                val maxChapterRead = prevMangaChapters
                    .filter { it.read }
                    .mapNotNull { it.number }
                    .maxOrNull()

                val chapterUpdates = mangaChapters
                    .mapNotNull { mangaChapter ->
                        val number =
                            mangaChapter.number?.takeIf { mangaChapter.isRecognizedNumber } ?: return@mapNotNull null
                        val prevChapter = prevMangaChapters
                            .find { it.isDuplicateOf(mangaChapter) }

                        ChapterUpdate(mangaChapter.id) {
                            if (prevChapter != null) {
                                dateFetch = prevChapter.dateFetch
                                bookmark = prevChapter.bookmark
                            }

                            if (maxChapterRead != null && number <= maxChapterRead) {
                                read = true
                            }
                        }
                    }
                downloadMoves.first { chapterRepository.updateAll(chapterUpdates) }
            }

            // Update categories
            if (MigrationFlag.CATEGORY in flags) {
                val categoryIds = getCategories.await(current.id).map { it.id }
                downloadMoves.first { mangaRepository.setMangaCategories(target.id, categoryIds) }
            }

            // Update track
            getTracks.await(current.id).mapNotNull { track ->
                val updatedTrack = track.copy(mangaId = target.id)

                val service = enhancedServices
                    .firstOrNull { it.isTrackFrom(updatedTrack, current, currentSource) }

                if (service != null) {
                    service.migrateTrack(updatedTrack, target, targetSource)
                } else {
                    updatedTrack
                }
            }
                .takeIf { it.isNotEmpty() }
                ?.let { downloadMoves.first { trackRepository.upsertAll(it) } }

            moveDownloadsToTarget(downloadMoves)

            // Delete downloaded
            if (downloadMoves.deleteOld && currentSource != null) {
                // Not awaited, so a slow storage delete doesn't hold up the migration
                scope.launch { downloadManager.deleteManga(current, currentSource) }
            }
        } catch (e: Throwable) {
            if (e is CancellationException) {
                throw e
            }
            moveDownloadsToTarget.failed(current, e)
        }
    }
}
