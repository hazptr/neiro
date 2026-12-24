package neiro.discover

import android.content.Context
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.source.interactor.GetIncognitoState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import logcat.LogPriority
import neiro.home.HomeChoice
import neiro.related.RelatedTitlesStore
import neiro.related.RelatedTitlesSupport
import neiro.updates.UpdateSchedule
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.source.service.SourceManager
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Fetches the related titles [Discovery] goes by. An update of a series starts it (a library update, a refresh of its
 * page); opening the app doesn't, but for [DiscoverFill]'s one time. It then asks for that series' titles, if it is one
 * of the few read last and has none stored, while the update still offers them, and for the covers Home is about to
 * show. One request at a time, and none when the automatic library update would wait for a better connection.
 */
@SingleIn(AppScope::class)
class DiscoverFetch internal constructor(
    /** The series read lately whose source gives related titles. */
    private val reading: suspend () -> List<ReadSeries>,
    internal val mayFetch: suspend (Manga) -> Boolean,
    /** Does nothing for a series that has its titles stored. */
    internal val fetch: suspend (Manga) -> Unit,
    /** Does nothing for covers that are stored. */
    private val fetchCovers: suspend () -> Unit,
    scope: CoroutineScope,
) {

    @Inject
    constructor(
        discovery: Discovery,
        relatedTitles: RelatedTitlesStore,
        sourceManager: SourceManager,
        incognito: GetIncognitoState,
        updateSchedule: UpdateSchedule,
        context: Context,
    ) : this(
        reading = {
            discovery.reading().filter {
                RelatedTitlesSupport.capabilities(sourceManager.getOrStub(it.manga.source)).fromSource
            }
        },
        mayFetch = { !incognito.await(it.source) && updateSchedule.held() == null },
        fetch = { val _ = relatedTitles.fetchIfMissing(sourceManager.getOrStub(it.source), it, keyword = null) },
        fetchCovers = {
            discovery.read().take(HomeChoice.ROW_MAX).forEach {
                val cover = ImageRequest.Builder(context)
                    .data(it.best.asMangaCover())
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .size(COVER)
                    .build()
                val _ = context.imageLoader.execute(cover)
            }
        },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private val updated = Channel<Manga>(Channel.UNLIMITED)

    init {
        scope.launch {
            var few = emptySet<Long>()
            var readAt: TimeSource.Monotonic.ValueTimeMark? = null
            for (manga in updated) {
                try {
                    // A library update asks for each of its series
                    if (readAt == null || readAt.elapsedNow() > 1.minutes) {
                        few = reading().take(SERIES).mapTo(HashSet()) { it.manga.id }
                        readAt = TimeSource.Monotonic.markNow()
                    }
                    if (manga.id !in few || !mayFetch(manga)) continue
                    fetch(manga)
                    if (updated.isEmpty) fetchCovers()
                } catch (e: Throwable) {
                    currentCoroutineContext().ensureActive()
                    logcat(LogPriority.WARN, e) { "Discover: no related titles for ${manga.id}" }
                }
            }
        }
    }

    /** [manga] was just updated from its source. Returns at once. */
    fun onUpdated(manga: Manga) {
        val _ = updated.trySend(manga)
    }

    internal companion object {
        const val SERIES = 10

        /** Only the file is wanted. */
        private const val COVER = 32
    }
}
