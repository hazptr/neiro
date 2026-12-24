package neiro.live

import android.graphics.Bitmap
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.coil.ImageDecoder
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.system.isConnectedToWifi
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import logcat.LogPriority
import neiro.home.PageCrop
import neiro.home.PageImages
import neiro.home.SavedPage
import neiro.home.SeriesStand
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.isLocal
import kotlin.time.Duration

/** The page a series is at, as far as it is there. */
sealed interface PlacePage {
    /** Looking for one; [asking] once a source is asked. */
    data class Loading(val asking: Boolean) : PlacePage

    /** The picture kept when the reader was left. */
    class Kept(val image: Bitmap, val crop: PageCrop) : PlacePage

    /** The page itself, loaded now: the one at [index], [share] of the way through its chapter. */
    class Live(val image: ImageDecoder.StripsImage, val index: Int, val share: Float) : PlacePage

    /** It would take mobile data the user saves. */
    data object Ask : PlacePage

    /** There is none; [error] when loading it failed. */
    data class None(val offline: Boolean, val error: Throwable?) : PlacePage
}

/** Loads the page a series is at: the kept picture, else that one image from its source. Writes no history. */
@Inject
class PlacePages(
    private val loaders: LiveLoaders,
    private val sourceManager: SourceManager,
    private val readerPreferences: ReaderPreferences,
) {
    /** Whether loading pages of [manga]'s [chapter] unasked would take mobile data the user saves. */
    fun savesData(manga: Manga, chapter: Chapter): Boolean = readerPreferences.loadAheadOnlyOverWifi.get() &&
        loaders.context.isOnline() && !loaders.context.isConnectedToWifi() &&
        !manga.isLocal() && !loaders.isDownloaded(manga, chapter)

    /**
     * The page where [manga] [stand]s, [width] pixels wide, handed to [show] as it comes: [kept] is there at once, a
     * source is asked after [wait], and with data to save only when [asked].
     */
    suspend fun load(
        scope: CoroutineScope,
        manga: Manga,
        stand: SeriesStand,
        kept: SavedPage?,
        width: Int,
        wait: Duration,
        asked: Boolean,
        show: (PlacePage) -> Unit,
    ) {
        kept?.file?.let { file -> PageImages.load(file)?.let { return show(PlacePage.Kept(it, kept.crop)) } }
        val chapter = stand.chapter ?: return show(PlacePage.None(offline = false, error = null))
        show(PlacePage.Loading(asking = false))
        delay(wait)
        if (!asked && savesData(manga, chapter)) return show(PlacePage.Ask)
        show(PlacePage.Loading(asking = true))
        val from = LiveSeries.Start(chapter.id, stand.page)
        val series = LiveSeries(manga.id, sourceManager.getOrStub(manga.source), loaders, from)
        try {
            // The page list and this one image, no more
            series.startEarly(scope)
            when (val state = series.state.first { it != LiveSeries.State.Loading }) {
                is LiveSeries.State.Ready -> {
                    val page = state.pages.first()
                    val end = page.statusFlow.first { it is Page.State.Ready || it is Page.State.Error }
                    if (end is Page.State.Error) throw end.error
                    val image = decodeStrips(loaders.context, page.stream!!, width)
                    show(PlacePage.Live(image, page.index, page.index / (page.index + state.pages.size).toFloat()))
                }
                is LiveSeries.State.Failed -> throw state.error
                else -> show(PlacePage.None(offline = false, error = null))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.WARN, e) { "[live] ${manga.id} no page at its place" }
            show(PlacePage.None(offline = !loaders.context.isOnline(), error = e))
        } finally {
            series.stop()
        }
    }
}
