package neiro.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** Fades what [state] scrolls out at an end with more behind it. */
internal fun Modifier.fadingEnds(state: ScrollableState): Modifier =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val high = 28.dp.toPx()
        if (state.canScrollBackward) {
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, high),
                size = Size(size.width, high),
                blendMode = BlendMode.DstIn,
            )
        }
        if (state.canScrollForward) {
            val from = size.height - high
            drawRect(
                Brush.verticalGradient(listOf(Color.Black, Color.Transparent), from, size.height),
                topLeft = Offset(0f, from),
                size = Size(size.width, high),
                blendMode = BlendMode.DstIn,
            )
        }
    }
