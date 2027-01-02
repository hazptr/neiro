package neiro.undo

import android.content.Context
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.chapter.interactor.SetReadStatus
import eu.kanade.domain.download.interactor.DeleteDownload
import eu.kanade.domain.track.interactor.RefreshTracks
import eu.kanade.domain.track.interactor.TrackChapter
import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.model.hasNewChapter
import eu.kanade.domain.track.model.hasNewVolume
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import neiro.track.AutoTracking
import neiro.uploads.ShownUploads
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.model.ReadingProgress
import tachiyomi.domain.chapter.model.toReadingProgress
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.i18n.MR
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Marks chapters read or unread with a way back. What marking brings and nothing brings back, deleting the downloads and
 * telling the trackers, waits until the way back is gone: the bar went, its screen was left, or the app starts again.
 */
@Inject
@SingleIn(AppScope::class)
class ReadMarks(
    private val context: Context,
    @AppCoroutineScope private val appScope: CoroutineScope,
    private val setReadStatus: SetReadStatus,
    private val chapterRepository: ChapterRepository,
    private val mangaRepository: MangaRepository,
    private val downloadPreferences: DownloadPreferences,
    private val deleteDownload: DeleteDownload,
    private val refreshTracks: RefreshTracks,
    private val getTracks: GetTracks,
    private val trackChapter: TrackChapter,
    private val trackers: TrackerManager,
    private val trackPreferences: TrackPreferences,
    private val autoTracking: AutoTracking,
    private val shown: ShownUploads,
    preferenceStore: PreferenceStore,
) {
    /** What still waits, for a start after the app was closed meanwhile. */
    private val waiting = preferenceStore.getStringSet(Preference.appStateKey("neiro_marks_waiting"), emptySet())

    /**
     * Marks [chapters] and says so with Undo on [bar], if there is one. The trackers of their one series follow with
     * [trackers] at ALWAYS; at ASK the caller asks after the bar. Returns whether the mark stayed.
     */
    suspend fun mark(
        read: Boolean,
        bar: SnackbarHostState?,
        trackers: AutoTrackState? = null,
        chapters: suspend () -> List<Chapter>,
    ): Boolean = mark(read, trackers == AutoTrackState.ALWAYS, chapters) { count ->
        val duration = if (trackers == AutoTrackState.ASK) SnackbarDuration.Short else SnackbarDuration.Long
        val said = if (read) {
            context.stringResource(MR.strings.neiro_story_count_read, count)
        } else {
            context.pluralStringResource(MR.plurals.neiro_story_unread, count, count)
        }
        bar?.offerUndo(context, said, duration) == true
    }

    /**
     * Marks [chapters] read that a tracker's list has as read already, and says so with Undo on [bar]. No tracker is told,
     * nor is their series put on one for it. They are marked as they are by now, not as they were when the list was looked at.
     */
    suspend fun markFromList(bar: SnackbarHostState, chapters: List<Chapter>) {
        val _ = mark(read = true, track = false, { now(chapters.bySeries()) }, isFromList = true) { count ->
            bar.offerUndo(context, context.stringResource(MR.strings.neiro_story_count_read, count))
        }
    }

    /** [undo]: whether the mark of so many chapters is to be taken back. */
    internal suspend fun mark(
        read: Boolean,
        track: Boolean,
        chapters: suspend () -> List<Chapter>,
        isFromList: Boolean = false,
        undo: suspend (count: Int) -> Boolean,
    ): Boolean {
        // Written, and finished, even if the screen closes
        val written = appScope.async { write(read, track, chapters()) }
        var isUndone = false
        try {
            val mark = written.await()
            if (mark.before.isNotEmpty()) isUndone = undo(mark.count)
        } finally {
            appScope.launch { end(written.await(), isUndone, isFromList) }
        }
        return !isUndone
    }

    /**
     * Marks [chapters] of one series read where there is no way back, as on a notification. Its trackers follow by the
     * setting for marks; one that is to be asked for there would be nobody to answer. Always true, once what the mark
     * brings is done, or takes longer than Android waits: it goes on then.
     */
    suspend fun markForGood(chapters: suspend () -> List<Chapter>): Boolean {
        val track = trackPreferences.autoUpdateTrackOnMarkRead.get() == AutoTrackState.ALWAYS
        val marking = appScope.launch { end(write(read = true, track, chapters()), isUndone = false) }
        val _ = withTimeoutOrNull(WAITED) { marking.join() }
        return true
    }

    private suspend fun end(mark: Mark, isUndone: Boolean, isFromList: Boolean = false) {
        guarded { if (isUndone) takeBack(mark) else finish(mark.rest) }
        forget(mark.rest)
        if (mark.read && !isUndone &&
            !isFromList
        ) {
            autoTracking.onMarkedRead(mark.before.mapTo(HashSet()) { it.mangaId })
        }
    }

    /** Finishes what waited when the app was closed. */
    suspend fun finishLeft() {
        waiting.get().forEach { left ->
            guarded { finish(Json.decodeFromString(Rest.serializer(), left)) }
            synchronized(waiting) { waiting.set(waiting.get() - left) }
        }
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Marks: couldn't finish one" }
        }
    }

    private suspend fun write(read: Boolean, track: Boolean, chapters: List<Chapter>): Mark {
        val changed = Changed()
        val _ = withContext(changed) { setReadStatus.await(read, *chapters.toTypedArray()) }
        val before = changed.chapters
        val rest = Rest(
            delete = if (read && downloadPreferences.removeAfterMarkedAsRead.get()) before.bySeries() else emptyMap(),
            track = if (read && track) chapters.bySeries() else emptyMap(),
            at = Clock.System.now().toEpochMilliseconds(),
        )
        if (!rest.isEmpty) synchronized(waiting) { waiting.set(waiting.get() + rest.encode()) }
        return Mark(read, before, shown.count(before), rest)
    }

    private fun forget(rest: Rest) {
        if (!rest.isEmpty) synchronized(waiting) { waiting.set(waiting.get() - rest.encode()) }
    }

    /** Those marked that were read on, or marked again, since then stay as they are. */
    private suspend fun takeBack(mark: Mark) {
        val now = now(mark.before.bySeries()).associateBy { it.id }
        val back = mark.before.filter { was ->
            val page = if (mark.read) was.lastPageRead else 0
            now[was.id]?.let { it.read == mark.read && it.lastPageRead == page } == true
        }
        chapterRepository.updateAll(
            back.map { was ->
                ChapterUpdate(was.id) {
                    read = was.read
                    lastPageRead = was.lastPageRead
                }
            },
        )
    }

    /** Goes by the chapters that are still read. */
    private suspend fun finish(rest: Rest) {
        now(rest.delete).filter { it.read }.groupBy { it.mangaId }.forEach { (mangaId, chapters) ->
            deleteDownload.awaitAll(mangaRepository.getMangaById(mangaId), *chapters.toTypedArray())
        }
        val read = now(rest.track).filter { it.read }
        val mangaId = read.firstOrNull()?.mangaId ?: return
        track(mangaId, read.toReadingProgress(), rest.at?.let(Instant::fromEpochMilliseconds) ?: Clock.System.now())
    }

    /** What the series page does in Mihon, which stops when the page closes. */
    private suspend fun track(mangaId: Long, progress: ReadingProgress, readAt: Instant) {
        refreshTracks.await(mangaId).forEach { (tracker, e) ->
            logcat(LogPriority.ERROR, e) { "Failed to refresh track data mangaId=$mangaId for service ${tracker?.id}" }
            tracker?.let { toast(context.stringResource(MR.strings.track_error, it.name, e.message.orEmpty())) }
        }
        val links = getTracks.await(mangaId).mapNotNull { link -> trackers.get(link.trackerId)?.let { link to it } }
        val hasNewChapter = links.any { (link, tracker) -> progress.hasNewChapter(link, tracker) }
        if (!hasNewChapter && links.none { (link, tracker) -> progress.hasNewVolume(link, tracker) }) return
        trackChapter.await(context, mangaId, progress, readAt = readAt)
        if (hasNewChapter) {
            toast(context.stringResource(MR.strings.trackers_updated_summary, (progress.number ?: 0.0).toInt()))
        }
    }

    private suspend fun toast(text: String) {
        withContext(Dispatchers.Main) { val _ = context.toast(text) }
    }

    private fun List<Chapter>.bySeries(): Map<Long, Set<Long>> =
        groupBy { it.mangaId }.mapValues { (_, chapters) -> chapters.mapTo(HashSet()) { it.id } }

    private suspend fun now(chapters: Map<Long, Set<Long>>): List<Chapter> = chapters.flatMap { (mangaId, ids) ->
        chapterRepository.getChapterByMangaId(mangaId).filter { it.id in ids }
    }

    private class Mark(
        val read: Boolean,
        /** Every chapter the mark changed, as it was. */
        val before: List<Chapter>,
        /** How many that are in the series' lists. */
        val count: Int,
        val rest: Rest,
    )

    /**
     * The chapters whose downloads are to go, and those the trackers are to hear of: ids by series. [at] is when they were
     * marked, null for one an older version stored.
     */
    @Serializable
    private data class Rest(val delete: Map<Long, Set<Long>>, val track: Map<Long, Set<Long>>, val at: Long? = null) {
        val isEmpty get() = delete.isEmpty() && track.isEmpty()

        fun encode() = Json.encodeToString(serializer(), this)
    }

    private class Changed : AbstractCoroutineContextElement(Changed) {
        var chapters: List<Chapter> = emptyList()

        companion object : CoroutineContext.Key<Changed>
    }

    companion object {
        /** Android ends a receiver after 60 seconds, or 10 in front. */
        private val WAITED = 8.seconds

        /**
         * For [SetReadStatus], once it changed [chapters], given as they were: whether it's to leave their downloads to
         * the mark it runs in.
         */
        suspend fun holds(chapters: List<Chapter>): Boolean {
            val changed = currentCoroutineContext()[Changed] ?: return false
            changed.chapters = chapters
            return true
        }
    }
}

@ContributesTo(AppScope::class)
interface ReadMarksGraph {
    val readMarks: ReadMarks
}
