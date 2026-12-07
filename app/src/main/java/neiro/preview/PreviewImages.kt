package neiro.preview

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.rememberAsyncImagePainter
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.crossfade
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import mihon.core.metro.metroGraph
import java.util.concurrent.ConcurrentHashMap

/**
 * The series' banner in place of Mihon's blurred cover behind the header ([modifier]: the header's size), drawn over
 * it once it has loaded. Nothing while it loads, when it fails or when the source gives none, so Mihon's backdrop
 * stays.
 */
@Composable
fun PreviewBackdrop(banner: String?, source: Source, modifier: Modifier) {
    banner ?: return
    val context = LocalContext.current
    val headers = remember(source) { networkHeaders(source) }
    val request = remember(banner, headers) {
        ImageRequest.Builder(context)
            .data(banner)
            .httpHeaders(headers)
            .crossfade(true)
            .build()
    }
    var loaded by remember(banner) { mutableStateOf(false) }
    val background = MaterialTheme.colorScheme.background
    val gradient = remember(background) { Brush.verticalGradient(listOf(Color.Transparent, background)) }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onSuccess = { loaded = true },
        onError = { loaded = false },
        modifier = modifier
            // Opaque once loaded, so the cover behind it doesn't show through
            .then(if (loaded) Modifier.background(background) else Modifier)
            .drawWithContent {
                drawContent()
                if (loaded) drawRect(brush = gradient)
            }
            .alpha(BACKDROP_ALPHA),
    )
}

private const val BACKDROP_ALPHA = 0.25f

/**
 * A chapter's thumbnail at the start of its row: as tall as the row's two lines, as wide as its aspect ratio (clamped
 * to 0.5..2.0) makes it, decoded at that size. Nothing for a chapter without one.
 */
@Composable
fun ChapterThumbnail(row: ChapterRow?, dimmed: Boolean) {
    val thumbnail = row?.thumbnail ?: return
    val context = LocalContext.current
    val density = LocalDensity.current
    val typography = MaterialTheme.typography
    val height = with(density) {
        typography.bodyMedium.lineHeight.toDp() + typography.bodySmall.lineHeight.toDp()
    } + ROW_LINE_SPACING
    val width = height * thumbnailAspect(thumbnail.aspectRatio)
    val headers = rememberSourceHeaders(row.sourceId)
    val request = remember(thumbnail.url, headers, width, height) {
        // Only once the source's headers are known: a request without them may be refused, then sent again
        headers ?: return@remember null
        val px = with(density) { width.roundToPx() to height.roundToPx() }
        ImageRequest.Builder(context)
            .data(thumbnail.url)
            .httpHeaders(headers)
            .size(px.first, px.second)
            .build()
    }
    // A painter remembered by the row, not AsyncImage: the list reuses a row's node for the same chapter, and
    // AsyncImage's node never restarts a load cut off when the row left, since the request is unchanged
    val painter = rememberAsyncImagePainter(request, contentScale = ContentScale.Crop)
    Image(
        painter = painter,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .padding(end = 12.dp)
            .width(width)
            .height(height)
            .alpha(if (dimmed) DIMMED_THUMBNAIL_ALPHA else 1f)
            .clip(MaterialTheme.shapes.extraSmall)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    )
}

/** The space between the title and the second line in Mihon's chapter row. */
private val ROW_LINE_SPACING = 6.dp

private const val DIMMED_THUMBNAIL_ALPHA = 0.5f

/** The headers of source [sourceId], looked up once per source for all rows; null until known. */
@Composable
private fun rememberSourceHeaders(sourceId: Long): NetworkHeaders? {
    val context = LocalContext.current
    val headers by produceState(SOURCE_HEADERS[sourceId], sourceId) {
        if (value == null) {
            val source = context.metroGraph<PreviewGraph>().sourceManager.get(sourceId)
            value = (source?.let(::networkHeaders) ?: NetworkHeaders.EMPTY).also { SOURCE_HEADERS[sourceId] = it }
        }
    }
    return headers
}

private val SOURCE_HEADERS = ConcurrentHashMap<Long, NetworkHeaders>()

/** The headers the source sends with its own requests, for images it serves. */
private fun networkHeaders(source: Source): NetworkHeaders {
    val headers = (source as? HttpSource)?.let { runCatching { it.headers }.getOrNull() } ?: return NetworkHeaders.EMPTY
    return NetworkHeaders.Builder().apply {
        headers.forEach { (name, value) -> add(name, value) }
    }.build()
}
