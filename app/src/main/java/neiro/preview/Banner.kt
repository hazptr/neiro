package neiro.preview

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import eu.kanade.tachiyomi.data.coil.ChapterThumbnailImage
import eu.kanade.tachiyomi.util.system.isOnline
import neiro.covers.asCoverAt
import neiro.look.lookColors
import neiro.network.OnReturn
import neiro.network.asStranger
import okhttp3.Call
import okhttp3.OkHttpClient
import tachiyomi.domain.manga.model.Manga

/** The wide picture a source has of a series. */
@Stable
internal class Banner(val image: ChapterThumbnailImage) {

    companion object {
        /** Those that didn't load, and whether that was offline: asked for again once online, the others after a restart. */
        private val gone = mutableStateMapOf<ChapterThumbnailImage, Boolean>()

        fun isThere(image: ChapterThumbnailImage): Boolean = image !in gone

        /** What loads [image]: one that is an edit as it did when it was given ([neiro.details.SeriesPictures.banner]). */
        fun callFactory(image: ChapterThumbnailImage, client: Lazy<Call.Factory>): Lazy<Call.Factory> {
            if (image.sourceId != NO_SOURCE) return client
            return lazy { (client.value as OkHttpClient).asStranger().asCoverAt() }
        }

        /** Whether [source] has one at [url] that isn't known not to load. */
        fun isThere(source: Long, url: String?): Boolean = url != null && isThere(ChapterThumbnailImage(source, url))

        fun isThere(manga: Manga): Boolean = isThere(manga.bannerSource, manga.shownBanner)

        fun isOffline(image: ChapterThumbnailImage): Boolean = gone[image] == true

        fun failed(image: ChapterThumbnailImage, offline: Boolean) {
            gone[image] = offline
        }

        fun online(image: ChapterThumbnailImage) {
            if (isOffline(image)) gone -= image
        }
    }
}

/** The banner of [manga]; null without one, or once it turns out not to load. */
@Composable
internal fun rememberBanner(manga: Manga, untilStill: suspend () -> Unit): Banner? =
    rememberBanner(manga.bannerSource, manga.shownBanner, untilStill)

/** The one at [url], from [source]. As the connection returns it comes in after [untilStill]. */
@Composable
internal fun rememberBanner(source: Long, url: String?, untilStill: suspend () -> Unit = {}): Banner? {
    if (url == null) return null
    val banner = remember(source, url) { Banner(ChapterThumbnailImage(source, url)) }
    if (Banner.isOffline(banner.image)) {
        key(banner) {
            val context = LocalContext.current
            // At once on a page that opens, before it is seen
            LaunchedEffect(Unit) { if (context.isOnline()) Banner.online(banner.image) }
            OnReturn {
                untilStill()
                Banner.online(banner.image)
            }
        }
    }
    return banner.takeIf { Banner.isThere(it.image) }
}

/** [shown]: how much of it is, for one that comes in together with what lies on it. */
@Composable
internal fun BannerPicture(
    banner: Banner,
    modifier: Modifier,
    alignment: Alignment = Alignment.Center,
    shown: State<Float>? = null,
    onShown: () -> Unit = {},
) {
    val context = LocalContext.current
    AsyncImage(
        // As its thumbnails, with the source's own client
        model = remember(banner) {
            ImageRequest.Builder(context).data(banner.image).crossfade(shown == null).build()
        },
        contentDescription = null,
        alignment = alignment,
        contentScale = ContentScale.Crop,
        alpha = shown?.value ?: 1f,
        onSuccess = { onShown() },
        onError = { Banner.failed(banner.image, offline = !context.isOnline()) },
        modifier = modifier.background(lookColors.ink.copy(alpha = 0.08f)),
    )
}
