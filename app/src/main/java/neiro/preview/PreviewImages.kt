package neiro.preview

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.crossfade
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource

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

/** The headers the source sends with its own requests, for images it serves. */
private fun networkHeaders(source: Source): NetworkHeaders {
    val headers = (source as? HttpSource)?.let { runCatching { it.headers }.getOrNull() } ?: return NetworkHeaders.EMPTY
    return NetworkHeaders.Builder().apply {
        headers.forEach { (name, value) -> add(name, value) }
    }.build()
}
