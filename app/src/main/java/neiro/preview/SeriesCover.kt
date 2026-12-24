package neiro.preview

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import eu.kanade.presentation.util.rememberResourceBitmapPainter
import eu.kanade.tachiyomi.R
import tachiyomi.domain.manga.model.Manga

/**
 * A series' cover without a frame. One reloaded by a refresh keeps what is already shown until it arrives, instead of
 * dropping back to the placeholder.
 */
@Composable
internal fun PlainCover(manga: Manga, modifier: Modifier, contentScale: ContentScale, alignment: Alignment) {
    val context = LocalContext.current
    val request = remember(manga.id, manga.thumbnailUrl, manga.coverLastModified, manga.favorite) {
        ImageRequest.Builder(context)
            .data(manga)
            .placeholderMemoryCacheKey(shownCovers[manga.id])
            .listener(onSuccess = { _, result -> result.memoryCacheKey?.let { shownCovers.put(manga.id, it) } })
            .crossfade(true)
            .build()
    }
    AsyncImage(
        model = request,
        // A placeholder painter would replace the remembered cover, so only the first load gets one
        placeholder = if (shownCovers[manga.id] == null) ColorPainter(COVER_PLACEHOLDER) else null,
        error = rememberResourceBitmapPainter(id = R.drawable.cover_error),
        contentDescription = null,
        contentScale = contentScale,
        alignment = alignment,
        modifier = modifier,
    )
}

/** What shows of a cover cut to a low picture: faces are in its upper half. */
internal val UPPER_PART: Alignment = BiasAlignment(0f, -0.5f)

private val COVER_PLACEHOLDER = Color(0x1F888888)

/** [key] as the cover drawn last of [mangaId]. */
internal fun rememberShownCover(mangaId: Long, key: MemoryCache.Key?) {
    if (key != null) shownCovers.put(mangaId, key)
}

// The cover drawn last per series, read when a new request is built; it outlives the composables that draw it
private val shownCovers = LruCache<Long, MemoryCache.Key>(32)
