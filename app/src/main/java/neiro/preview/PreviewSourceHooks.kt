package neiro.preview

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.manga.interactor.SetMangaViewerFlags
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import neiro.related.RelatedTitlesStore
import neiro.related.RelatedTitlesSupport
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga

/**
 * What Neiro does with the preview members after a source update, called from Mihon's `UpdateMangaFromRemote`: stores
 * the update's series and chapter facts, and keeps its related titles callback for the related titles.
 */
@Inject
@SingleIn(AppScope::class)
class PreviewSourceHooks(
    private val store: PreviewMetaStore,
    private val setMangaViewerFlags: SetMangaViewerFlags,
    private val relatedTitles: RelatedTitlesStore,
) {

    private suspend fun applyReadingMode(manga: Manga, readingMode: String?) {
        val mode = READING_MODES[readingMode] ?: return
        if (manga.viewerFlags.toInt() and ReadingMode.MASK != ReadingMode.DEFAULT.flagValue) return
        setMangaViewerFlags.awaitSetReadingMode(manga.id, mode.flagValue.toLong())
    }

    /**
     * Stores what [update] carries: series facts when details were fetched, chapter facts when chapters were. The
     * first time the source names a reading mode for [manga], it becomes the series' reader mode unless the user
     * already picked one.
     */
    suspend fun onUpdate(manga: Manga, update: SMangaUpdate, fetchDetails: Boolean, fetchChapters: Boolean) {
        val mangaId = manga.id
        update.related?.let {
            relatedTitles.offer(mangaId, it)
            RelatedTitlesSupport.offeredRelated(manga.source)
        }
        try {
            if (fetchDetails) {
                val meta = MangaMeta.of(update.manga()).takeUnless { it.isEmpty }
                val known = store.mangaMeta(mangaId)?.readingMode
                store.saveManga(mangaId, meta)
                if (known == null) applyReadingMode(manga, meta?.readingMode)
            }
            if (fetchChapters) {
                store.replaceChapters(mangaId, update.chapters().associate { it.url to ChapterMeta.of(it) })
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            // Facts are extras: losing them must not fail the update
            logcat(LogPriority.WARN, e) { "Couldn't store preview metadata" }
        }
    }
}

private val READING_MODES = mapOf(
    "RightToLeft" to ReadingMode.RIGHT_TO_LEFT,
    "LeftToRight" to ReadingMode.LEFT_TO_RIGHT,
    "LongStrip" to ReadingMode.WEBTOON,
)

/**
 * [update] with each callback running at most once, so [PreviewSourceHooks.onUpdate] reads what Mihon's update already
 * fetched instead of asking the source again.
 */
fun memoized(update: SMangaUpdate): SMangaUpdate =
    SMangaUpdate(once(update.manga), once(update.chapters), update.related?.let(::once))

private object Unset

private fun <T> once(block: suspend () -> T): suspend () -> T {
    val lock = Mutex()
    var result: Any? = Unset
    return {
        lock.withLock {
            if (result === Unset) result = block()
            @Suppress("UNCHECKED_CAST")
            result as T
        }
    }
}
