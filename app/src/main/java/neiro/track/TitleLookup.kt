package neiro.track

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.network.Connection
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

/** Has MangaBaka and the source asked about a series for its page, which is waited for but goes on once that is left. */
@Inject
@SingleIn(AppScope::class)
class TitleLookup(
    private val context: Context,
    private val getManga: GetManga,
    private val finder: TrackFinder,
    private val identity: Identity,
    private val updateFromRemote: UpdateMangaFromRemote,
    private val sourceAsked: SourceAsked,
    @AppCoroutineScope private val appScope: CoroutineScope,
) {
    /** The lookups under way, by series id. */
    private val looking = HashMap<Long, Deferred<Answer>>()

    /** The [matches], null without an answer: then with [isLost] for want of a connection. */
    class Answer(val matches: List<Match>?, val isLost: Boolean)

    /** What is asked of sources now, by series id. */
    private val asking = HashMap<Long, Deferred<Unit>>()

    /** The sources that never named an id and were asked for one since the app was opened: most never will. */
    private val tried = ConcurrentHashMap.newKeySet<Long>()

    /**
     * The comics MangaBaka has under the name of [manga]. It goes on when nobody waits for
     * it any more: the page was left, and has it at once the next time.
     */
    fun find(manga: Manga): Deferred<Answer> = synchronized(looking) {
        looking.getOrPut(manga.id) {
            appScope.async {
                val connection = Connection(context)
                val matches = try {
                    withTimeoutOrNull(PATIENCE) { identity.byName(manga) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logcat(LogPriority.WARN, e) { "MangaBaka: no answer about a name" }
                    null
                } finally {
                    synchronized(looking) { looking -= manga.id }
                }
                Answer(matches, isLost = matches == null && connection.isLost())
            }
        }
    }

    /**
     * Has the source name the ids of the series [mangaId], if it isn't known to have none ([SourceAsked]): one that was
     * added before the app kept them has none, until its details are fetched again. A source that never named any is
     * asked for one series only, until the app is closed. It goes on when the page is left, and one opened again waits
     * for the same answer.
     */
    fun askSource(mangaId: Long): Deferred<Unit> = synchronized(asking) {
        asking.getOrPut(mangaId) {
            appScope.async {
                try {
                    fetch(mangaId)
                } finally {
                    synchronized(asking) { asking -= mangaId }
                }
            }
        }
    }

    private suspend fun fetch(mangaId: Long) {
        if (sourceAsked.isAsked(mangaId)) return
        // The page itself fetches one without details
        val manga = getManga.await(mangaId)?.takeIf { it.initialized } ?: return
        if (manga.trackers.isNotEmpty() || finder.isTracked(manga)) return
        if (finder.open(manga).isEmpty() || !context.isOnline()) return
        if (!sourceAsked.isKnown(manga.source) && !tried.add(manga.source)) return
        try {
            val _ = updateFromRemote(manga)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Extensions throw errors too
            logcat(LogPriority.WARN, e) { "Tracking: no answer from the source" }
        }
    }

    companion object {
        /** It answers in half a second, and may want ten to itself first. */
        private val PATIENCE = 20.seconds
    }
}
