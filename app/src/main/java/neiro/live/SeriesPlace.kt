package neiro.live

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import neiro.data.db.NeiroDb
import neiro.downloads.DownloadedOnly
import neiro.home.HomeReader
import neiro.home.SavedPage
import neiro.home.SavedPages
import neiro.place.PlaceReader
import neiro.place.SeriesStand
import neiro.place.waitUntil
import neiro.story.SeriesAhead
import neiro.uploads.SeriesListFilter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import kotlin.time.Duration.Companion.milliseconds

/** Gives [SeriesPlace]s: the one way to where a series was left and to that page. */
@Inject
class SeriesPlaces(
    internal val loaders: LiveLoaders,
    internal val pages: PlacePages,
    internal val reader: PlaceReader,
    internal val saved: SavedPages,
    internal val downloadedOnly: DownloadedOnly,
    internal val lists: SeriesListFilter,
    internal val db: NeiroDb,
    internal val ahead: SeriesAhead,
) {
    /**
     * Follows the series [mangaId] while [scope] runs, until closed. Its page is loaded [width] pixels wide, where it
     * [shows] one; [onMoved] is told first when the place is another.
     */
    fun follow(
        mangaId: Long,
        scope: CoroutineScope,
        width: Int,
        shows: Set<SeriesStand.Kind>,
        onMoved: suspend (Manga, SeriesStand) -> Unit = { _, _ -> },
    ): SeriesPlace {
        val own = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
        return SeriesPlace(mangaId, this, own, width, shows, onMoved)
    }
}

/** Where a series stands and the page it is at, as both change. Looking writes no history and no progress. */
@Stable
class SeriesPlace internal constructor(
    val mangaId: Long,
    private val from: SeriesPlaces,
    private val scope: CoroutineScope,
    private val width: Int,
    private val shows: Set<SeriesStand.Kind>,
    private val onMoved: suspend (Manga, SeriesStand) -> Unit,
) {
    /** Null until it is known, a few frames. */
    var stand: SeriesStand? by mutableStateOf(null)
        private set

    var page: PlacePage by mutableStateOf(PlacePage.Loading(asking = false))
        private set

    /** Whether it is read page by page; null until that is known. Else it has no [page]. */
    var isPaged: Boolean? by mutableStateOf(null)
        private set

    /** Where the reader was left there, with its picture. */
    var kept: SavedPage? by mutableStateOf(null)
        private set

    /** How much of the chapter it is at is read, 0 when that isn't known. */
    val share: Float get() = kept?.share?.toFloat() ?: (page as? PlacePage.Live)?.share ?: 0f

    private val opened = SystemClock.elapsedRealtime()
    private var manga: Manga? = null
    private var loading: Job? = null

    init {
        scope.launch { follow() }
    }

    private suspend fun follow() {
        val changed = Channel<Unit>(Channel.CONFLATED)
        val handle = from.db.onMihonChange("history", "chapter", "manga", "excluded_scanlator") {
            changed.trySend(Unit)
        }
        try {
            scope.launch { from.saved.changes.collect { changed.trySend(Unit) } }
            scope.launch { from.downloadedOnly.changes.collect { changed.trySend(Unit) } }
            scope.launch { from.lists.changes().drop(1).collect { changed.trySend(Unit) } }
            scope.launch { from.loaders.pageByPage.changes.drop(1).collect { changed.trySend(Unit) } }
            read()
            var change = scope.launch { changes(changed) }
            for (event in changed) {
                // The reader was just left: its page is a moment away
                val _ = withTimeoutOrNull(KEEPING_WAIT) { HomeReader.keeping.first { !it } }
                read()
                change.cancel()
                change = scope.launch { changes(changed) }
            }
        } finally {
            handle.close()
        }
    }

    /** Tells [changed] when the stand says something else by then, though nothing was written. */
    private suspend fun changes(changed: Channel<Unit>) {
        waitUntil(stand?.changesAt ?: return)
        changed.trySend(Unit)
    }

    private suspend fun read() {
        val manga = from.loaders.getManga.await(mangaId) ?: return
        this.manga = manga
        val (found, saved) = withContext(Dispatchers.IO) {
            // Only the first time: later something has changed
            val known = if (stand == null) from.ahead.justRead(mangaId)?.stand else null
            val stand = known ?: from.reader.of(manga)
            stand to from.saved.of(listOf(mangaId))[mangaId]?.takeIf { page -> stand.chapter?.let(page::isOf) == true }
        }
        val same = stand?.let { it.kind == found.kind && it.chapter?.id == found.chapter?.id && it.page == found.page }
        val paged = from.loaders.pageByPage.isPaged(manga)
        if (same == true && saved == kept && paged == isPaged) {
            stand = found
            return
        }
        loading?.cancel()
        onMoved(manga, found)
        stand = found
        kept = saved
        isPaged = paged
        load(asked = false)
    }

    /** Loads the page, [asked] for though it takes mobile data. */
    fun load(asked: Boolean) {
        val manga = manga ?: return
        val stand = stand ?: return
        loading?.cancel()
        if (stand.kind !in shows || isPaged != true) {
            page = PlacePage.None(offline = false, error = null)
            return
        }
        // Going through series asks no source
        val wait = if (asked) 0L else (ASK_AFTER - (SystemClock.elapsedRealtime() - opened)).coerceAtLeast(0)
        loading = scope.launch {
            from.pages.load(this, manga, stand, kept, width, wait.milliseconds, asked) { page = it }
        }
    }

    /** Opens the reader there, on the page's picture when that is known; a finished one anew. */
    fun read(context: Context) {
        val stand = stand ?: return
        val chapter = stand.chapter ?: return
        if (stand.isMissing) {
            context.toast(MR.strings.neiro_not_downloaded)
            return
        }
        val kept = kept
        val shown = page
        when {
            stand.kind == SeriesStand.Kind.FINISHED ->
                HomeReader.openAt(context, mangaId, (stand.first ?: chapter).id, 0, top = null)

            kept != null && shown is PlacePage.Kept -> HomeReader.open(context, kept, shown.image)

            else -> {
                val index = (shown as? PlacePage.Live)?.index ?: stand.page.takeIf { it != SeriesStand.LAST } ?: 0
                HomeReader.openAt(context, mangaId, chapter.id, index, kept?.top)
            }
        }
    }

    fun close() = scope.cancel()

    private companion object {
        const val ASK_AFTER = 300L
        val KEEPING_WAIT = 700.milliseconds
    }
}
