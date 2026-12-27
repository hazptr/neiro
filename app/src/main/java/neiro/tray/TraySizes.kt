package neiro.tray

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import neiro.look.appLook
import neiro.place.SeriesStand

/**
 * How high a tray is, known before it opens so nothing in it moves the list. One with a page has the page's height,
 * the others are as low as what they say.
 */
class TraySizes internal constructor(
    /** The page's width. */
    val picture: Dp,
    private val full: Dp,
    /** The height of a text over the full width, in so many lines at most. */
    private val nameHeight: (String, Int) -> Dp,
    private val textHeight: (String, Int) -> Dp,
) {
    /**
     * The height for [series], null while nothing is known of it. One that [isAskedFor] at its source has room for
     * what that may answer, one that [saysWhy] it is there a line for that.
     */
    fun of(series: TraySeries?, isAskedFor: Boolean = false, saysWhy: Boolean = false): Dp {
        if (series == null || series.hasPage) return full
        val lines = linesOf(series)
        val about = if (isAskedFor) "\n".repeat(lines - 1) else series.about
        val hasButton = isAskedFor ||
            (series.guess != SeriesStand.Kind.UP_TO_DATE && series.guess != SeriesStand.Kind.EMPTY)
        val height = TRAY_PAD * 2 +
            nameHeight(series.manga.title + " ›", 2) +
            textHeight("0", 1) * (if (saysWhy) 2 else 1) +
            (about?.let { textHeight(it, lines) + LOW_GAP } ?: 0.dp) +
            LOW_GAP +
            if (hasButton) TRAY_BUTTON + LOW_GAP else 0.dp
        return minOf(height, full)
    }

    internal companion object {
        /** In how many lines a tray without a page says what [series] is about: more to whom it is new. */
        fun linesOf(series: TraySeries): Int = if (series.isStarted) 2 else 3
    }
}

@Composable
fun rememberTraySizes(): TraySizes {
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val margin = appLook.margin
    val type = MaterialTheme.typography
    return remember(window, density, measurer, margin, type) {
        with(density) {
            val width = Constraints(maxWidth = (window.width - (margin * 2).roundToPx()).coerceAtLeast(1))
            fun height(style: TextStyle) = { text: String, lines: Int ->
                measurer.measure(text, style, maxLines = lines, constraints = width).size.height.toDp()
            }
            val picture = if (window.width.toDp() < 400.dp) 120.dp else 136.dp
            TraySizes(
                picture = picture,
                full = picture * 1.5f + TRAY_PAD * 2 + 96.dp * (fontScale - 1f).coerceAtLeast(0f),
                nameHeight = height(type.titleLarge),
                textHeight = height(type.bodyMedium),
            )
        }
    }
}

/** Between the parts of a tray without a picture. */
internal val LOW_GAP = 6.dp
internal val TRAY_PAD = 16.dp
internal val TRAY_BUTTON = 56.dp
