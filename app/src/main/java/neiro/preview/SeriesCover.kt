package neiro.preview

import android.util.LruCache
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import coil3.compose.AsyncImage
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import eu.kanade.presentation.util.rememberResourceBitmapPainter
import eu.kanade.tachiyomi.R
import tachiyomi.domain.manga.model.Manga

/**
 * Mihon's book cover for the series header, except that a cover reloaded by a refresh keeps the one already shown
 * until it arrives, instead of dropping back to the placeholder.
 */
@Composable
internal fun SeriesCover(
    manga: Manga,
    modifier: Modifier,
    shape: Shape,
    contentDescription: String = "",
    onClick: (() -> Unit)? = null,
) {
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
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .aspectRatio(COVER_RATIO)
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
    )
}

private val COVER_PLACEHOLDER = Color(0x1F888888)

// The cover drawn last per series, read when a new request is built; it outlives the composables that draw it
private val shownCovers = LruCache<Long, MemoryCache.Key>(32)
