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
    /** The series read lately. */
    private val reading: suspend () -> List<ReadSeries>,
    /** Whether the source of a series gives related titles; for some known only once an update brought them. */
    private val gives: suspend (Manga) -> Boolean,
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
        reading = discovery::reading,
        gives = { RelatedTitlesSupport.capabilities(sourceManager.getOrStub(it.source)).fromSource },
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
            var read = emptyList<ReadSeries>()
            var readAt: TimeSource.Monotonic.ValueTimeMark? = null
            var coversDue = false
            for (manga in updated) {
                logged("no related titles for ${manga.id}") {
                    // A library update asks for each of its series
                    if (readAt.let { it == null || it.elapsedNow() > 1.minutes }) {
                        read = reading()
                        readAt = TimeSource.Monotonic.markNow()
                    }
                    val few = read.map { it.manga }.filter { gives(it) }.take(SERIES)
                    if (few.any { it.id == manga.id } && mayFetch(manga)) {
                        coversDue = true
                        fetch(manga)
                    }
                }
                if (coversDue && updated.isEmpty) {
                    coversDue = false
                    logged("no covers", fetchCovers)
                }
            }
        }
    }

    private suspend fun logged(failure: String, block: suspend () -> Unit) = try {
        block()
    } catch (e: Throwable) {
        currentCoroutineContext().ensureActive()
        logcat(LogPriority.WARN, e) { "Discover: $failure" }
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
