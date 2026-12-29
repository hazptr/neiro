package neiro.preview

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.manga.interactor.SetMangaViewerFlags
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import logcat.LogPriority
import neiro.discover.DiscoverFetch
import neiro.reader.toReaderMode
import neiro.related.RelatedTitlesStore
import neiro.related.RelatedTitlesSupport
import neiro.track.AutoTracking
import neiro.track.SourceAsked
import neiro.updates.UpdateStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import kotlin.time.Clock

/**
 * What Neiro does after a source update, called from Mihon's `UpdateMangaFromRemote`. Once Mihon has stored the
 * details: tells [AutoTracking] of a new tracker id and keeps that the source names none ([SourceAsked]). Once it has
 * stored all: keeps the update's related titles callback, ends the series' failed or skipped library update, tells
 * [DiscoverFetch], and gives the series the source's reading mode the first time it names one.
 */
@Inject
@SingleIn(AppScope::class)
class PreviewSourceHooks(
    private val mangaRepository: MangaRepository,
    private val setMangaViewerFlags: SetMangaViewerFlags,
    private val relatedTitles: RelatedTitlesStore,
    private val updates: UpdateStore,
    private val discover: DiscoverFetch,
    private val autoTracking: Lazy<AutoTracking>,
    private val sourceAsked: SourceAsked,
) {

    /** The details of [manga], as it was before, are stored. Its chapters may still fail, or have already. */
    suspend fun onDetails(manga: Manga) = withContext(NonCancellable) {
        try {
            val updated = mangaRepository.getMangaById(manga.id)
            if (updated.favorite && (updated.trackers.entries - manga.trackers.entries).isNotEmpty()) {
                autoTracking.value.onNewId(manga.id)
            }
            if (updated.trackers.isEmpty()) sourceAsked.add(manga.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.WARN, e) { "Couldn't apply the source's tracker ids" }
        }
    }

    /**
     * [manga] is the series as it was before the update. Mihon stores the source's reading mode but doesn't use it: the
     * first time the source names one, it becomes the series' reader mode unless the user already picked one. Only an
     * update with [chapters] ends a failed library update.
     */
    suspend fun onUpdate(manga: Manga, update: SMangaUpdate, chapters: Boolean) {
        update.related?.let {
            relatedTitles.offer(manga, it)
            RelatedTitlesSupport.offeredRelated(manga.source)
        }
        discover.onUpdated(manga)
        try {
            if (chapters) updates.succeeded(manga.id, Clock.System.now().toEpochMilliseconds())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't clear the series' failed update" }
        }
        try {
            if (manga.preferredReadingMode != null) return
            if (manga.viewerFlags.toInt() and ReadingMode.MASK != ReadingMode.DEFAULT.flagValue) return
            val mode = mangaRepository.getMangaById(manga.id).preferredReadingMode?.toReaderMode() ?: return
            setMangaViewerFlags.awaitSetReadingMode(manga.id, mode.flagValue.toLong())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.WARN, e) { "Couldn't apply the source's reading mode" }
        }
    }
}
