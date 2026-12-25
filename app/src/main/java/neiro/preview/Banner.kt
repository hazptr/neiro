package neiro.preview

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import eu.kanade.tachiyomi.data.coil.ChapterThumbnailImage
import eu.kanade.tachiyomi.util.system.isOnline
import neiro.look.lookColors
import tachiyomi.domain.manga.model.Manga

/** The wide picture a source has of a series. */
@Stable
internal class Banner(val image: ChapterThumbnailImage) {
    var isGone by mutableStateOf(image in gone)

    companion object {
        /** Those that didn't load though the device was online; asked for again after a restart. */
        val gone = HashSet<ChapterThumbnailImage>()

        /** Whether [source] has one at [url] that isn't known not to load. */
        fun isThere(source: Long, url: String?): Boolean = url != null && ChapterThumbnailImage(source, url) !in gone
    }
}

/** The banner of [manga]; null without one, or once it turns out not to load. */
@Composable
internal fun rememberBanner(manga: Manga): Banner? = rememberBanner(manga.source, manga.shownBanner)

/** The one at [url], from [source]. */
@Composable
internal fun rememberBanner(source: Long, url: String?): Banner? {
    if (url == null) return null
    return remember(source, url) { Banner(ChapterThumbnailImage(source, url)) }.takeUnless { it.isGone }
}

@Composable
internal fun BannerPicture(banner: Banner, modifier: Modifier) {
    val context = LocalContext.current
    AsyncImage(
        // As its thumbnails, with the source's own client
        model = remember(banner) { ImageRequest.Builder(context).data(banner.image).crossfade(true).build() },
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onError = {
            if (context.isOnline()) Banner.gone += banner.image
            banner.isGone = true
        },
        modifier = modifier.background(lookColors.ink.copy(alpha = 0.08f)),
    )
}
