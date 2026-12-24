package neiro.setup

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import neiro.look.appLook
import neiro.look.lookColors
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val COLUMNS_LEAST = 3
private const val AT_ONCE = 4

/**
 * [covers] from edge to edge, each once it is there: one that doesn't load, as many do without their source, leaves
 * its place empty. While the library is [filling], new ones go on taking the places of others.
 */
@Composable
internal fun CoverWall(covers: Flow<List<LibraryCover>>, filling: Boolean, modifier: Modifier) {
    val gap = appLook.gap
    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.TopCenter) {
        val columns = maxOf(COLUMNS_LEAST, (maxWidth / 150.dp).toInt())
        val width = (maxWidth - gap * (columns - 1)) / columns
        val height = width * 1.5f
        // One more, as every other column starts higher
        val rows = ceil((maxHeight + height / 2) / (height + gap)).toInt().coerceAtLeast(1)
        val widthPx = with(LocalDensity.current) { width.roundToPx() }
        val shown = rememberShownCovers(covers, filling, places = columns * rows, width = widthPx)
        val wave = if (filling) rememberWave() else null
        Row(
            modifier = Modifier.fillMaxHeight().wrapContentHeight(Alignment.Top, unbounded = true),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            repeat(columns) { column ->
                Column(
                    modifier = Modifier.weight(1f).offset(y = if (column % 2 == 1) -height / 2 else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    repeat(rows) { row -> Place(shown.getOrNull(row * columns + column), wave, column + row) }
                }
            }
        }
    }
}

@Composable
private fun Place(cover: LibraryCover?, wave: State<Float>?, step: Int) = AnimatedContent(
    targetState = cover,
    modifier = Modifier.fillMaxWidth().aspectRatio(2 / 3f),
    transitionSpec = {
        (fadeIn(tween(350)) + scaleIn(tween(350), initialScale = 0.9f)) togetherWith fadeOut(tween(350))
    },
    label = "wallCover",
) { shown ->
    if (shown != null) {
        appLook.cover(shown.cover, shown.title, Modifier.fillMaxWidth())
    } else {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2 / 3f)
                .graphicsLayer {
                    alpha = if (wave == null) 1f else 0.7f + 0.3f * sin(wave.value - step * 0.7f)
                }
                .background(lerp(lookColors.bg, lookColors.ink, 0.1f), MaterialTheme.shapes.small),
        )
    }
}

@Composable
private fun rememberWave(): State<Float> = rememberInfiniteTransition(label = "wall").animateFloat(
    initialValue = 0f,
    targetValue = 2 * PI.toFloat(),
    animationSpec = infiniteRepeatable(tween(1_600, easing = LinearEasing)),
    label = "wall",
)

/** What stands in each of the wall's [places], null in the empty ones. */
@Composable
private fun rememberShownCovers(
    covers: Flow<List<LibraryCover>>,
    filling: Boolean,
    places: Int,
    width: Int,
): List<LibraryCover?> {
    val context = LocalContext.current
    val latest by produceState(emptyList<LibraryCover>(), covers) { covers.collect { value = it } }
    val isFilling by rememberUpdatedState(filling)
    val shown = remember(places) { mutableStateListOf<LibraryCover?>().apply { repeat(places) { add(null) } } }
    LaunchedEffect(shown) {
        val order = shown.indices.shuffled()
        val tried = HashSet<Any>()
        var turn = 0

        suspend fun load(cover: LibraryCover): Boolean = withTimeoutOrNull(10.seconds) {
            val request = ImageRequest.Builder(context).data(cover.cover).size(width, width * 3 / 2).build()
            context.imageLoader.execute(request) is SuccessResult
        } ?: false

        repeat(AT_ONCE) {
            launch {
                while (true) {
                    if (turn >= places) snapshotFlow { isFilling }.first { it }
                    val next = snapshotFlow { latest.firstOrNull { it.cover !in tried } }.filterNotNull().first()
                    if (!tried.add(next.cover) || !load(next)) continue
                    // Newer cover of a series that is there already
                    val same = shown.indexOfFirst { it?.cover?.mangaId == next.cover.mangaId }
                    if (same >= 0) {
                        shown[same] = next
                        continue
                    }
                    shown[order[turn++ % places]] = next
                    delay(if (turn < places) 60.milliseconds else 1.seconds)
                }
            }
        }
    }
    return shown
}
