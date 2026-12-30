package neiro.live

import android.content.Context
import android.graphics.Bitmap
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Size
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.coil.ImageDecoder
import eu.kanade.tachiyomi.data.coil.webtoonStrips
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.system.isConnectedToWifi
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import logcat.LogPriority
import neiro.home.PageCrop
import neiro.home.PageImages
import neiro.home.SavedPage
import neiro.network.Connection
import neiro.place.SeriesStand
import okio.Buffer
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.NoChaptersException
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.isLocal
import java.io.InputStream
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
        val series = LiveSeries(manga.id, sourceManager.getOrStub(manga.source), loaders)
        val connection = Connection(loaders.context)
        try {
            val (page, count) = series.page(scope, chapter.id, stand.page)
            val image = decodeStrips(loaders.context, page.stream!!, width)
            show(PlacePage.Live(image, page.index, page.index / count.toFloat()))
        } catch (e: NoChaptersException) {
            show(PlacePage.None(offline = false, error = null))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.WARN, e) { "[live] ${manga.id} no page at its place" }
            show(PlacePage.None(offline = connection.isLost(), error = e))
        } finally {
            series.stop()
        }
    }
}

/** The image in [stream] as strips [width] across, by the reader's strip decoder. */
private suspend fun decodeStrips(context: Context, stream: () -> InputStream, width: Int): ImageDecoder.StripsImage {
    val data = withContext(Dispatchers.IO) { stream().use { Buffer().readFrom(it) } }
    val request = ImageRequest.Builder(context)
        .data(data)
        .memoryCachePolicy(CachePolicy.DISABLED)
        .diskCachePolicy(CachePolicy.DISABLED)
        .size(Size(Dimension.Pixels(width), Dimension.Undefined))
        .precision(Precision.INEXACT)
        .webtoonStrips(true)
        .build()
    return when (val result = context.imageLoader.execute(request)) {
        is SuccessResult -> result.image as ImageDecoder.StripsImage
        is ErrorResult -> throw result.throwable
    }
}
