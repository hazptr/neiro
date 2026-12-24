package neiro.live

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Size
import eu.kanade.presentation.util.formattedMessage
import eu.kanade.tachiyomi.data.coil.ImageDecoder
import eu.kanade.tachiyomi.data.coil.webtoonStrips
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import java.io.InputStream
import kotlin.math.roundToInt

/**
 * One page across the screen's width, decoded by the reader's strip decoder (one at a time, immutable strips), so a
 * very tall image never becomes one texture. Its bitmaps go as soon as it leaves the list.
 */
@Composable
internal fun LivePage(series: LiveSeries, page: ReaderPage, loader: PageLoader) {
    val context = LocalContext.current
    val status by page.statusFlow.collectAsState()
    val width = LocalWindowInfo.current.containerSize.width
    var image by remember(page) { mutableStateOf<ImageDecoder.StripsImage?>(null) }
    var broken by remember(page) { mutableStateOf<Throwable?>(null) }

    LaunchedEffect(page) { withContext(Dispatchers.IO) { loader.loadPage(page) } }
    LaunchedEffect(page, status == Page.State.Ready) {
        if (status != Page.State.Ready || image != null) return@LaunchedEffect
        val stream = page.stream ?: return@LaunchedEffect
        try {
            val strips = decodeStrips(context, stream, width)
            series.ratios[page.index] = strips.height.toFloat() / strips.width
            image = strips
            broken = null
            series.onShown()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            broken = e
        }
    }
    DisposableEffect(page) {
        onDispose { image?.strips?.forEach { it.recycle() } }
    }

    val ratio = series.ratios[page.index] ?: series.ratios.values.firstOrNull()?.coerceAtMost(MAX_GUESS) ?: PAGE_RATIO
    Box(
        modifier = Modifier.fillMaxWidth().aspectRatio(1f / ratio),
        contentAlignment = Alignment.Center,
    ) {
        val shown = image
        val error = broken ?: (status as? Page.State.Error)?.error
        when {
            shown != null -> Strips(shown)
            error != null -> Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = with(context) { error.formattedMessage },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(
                    onClick = {
                        broken = null
                        // An image that didn't decode is fetched again too
                        if (page.status == Page.State.Ready) page.status = Page.State.Error(error)
                        loader.retryPage(page)
                    },
                ) {
                    Text(stringResource(MR.strings.action_retry))
                }
            }
            else -> Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow),
                contentAlignment = Alignment.TopCenter,
            ) {
                LoadingScreen(Modifier.height(240.dp))
            }
        }
    }
}

/** The image in [stream] as strips [width] across, by the reader's strip decoder. */
internal suspend fun decodeStrips(context: Context, stream: () -> InputStream, width: Int): ImageDecoder.StripsImage {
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

@Composable
private fun Strips(image: ImageDecoder.StripsImage) {
    val strips = remember(image) { image.strips.map { it.asImageBitmap() } }
    Canvas(Modifier.fillMaxSize()) {
        val scale = size.width / image.width
        var rows = 0
        strips.forEach { strip ->
            val top = (rows * scale).roundToInt()
            rows += strip.height
            val bottom = (rows * scale).roundToInt()
            drawImage(
                image = strip,
                dstOffset = IntOffset(0, top),
                dstSize = IntSize(size.width.roundToInt(), bottom - top),
            )
        }
    }
}

/** A page's height over its width until one is known, and the most guessed from another page. */
private const val PAGE_RATIO = 1.45f
private const val MAX_GUESS = 3f
