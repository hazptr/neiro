package neiro.look

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import neiro.ui.keepHorizontalSwipes
import java.text.NumberFormat
import kotlin.math.abs

/** The name of one of several pages, of which one is shown; [countDescription] is [count] in full, [marks] follow it. */
@Immutable
internal class PlaceWord(
    val label: String,
    val count: Int? = null,
    val countDescription: String? = null,
    val onLongClick: (() -> Unit)? = null,
    val marks: (@Composable () -> Unit)? = null,
    val onClick: () -> Unit,
)

/**
 * The names of the pages at the top of one, [selected] being shown. The look's mark is at [place]: an index, with the
 * part of the way to the next while a swipe is under way. [place] and [end], the pixels to leave free at the row's
 * end, are read when it's laid out and drawn. [minor] ones stand under others.
 */
@Composable
internal fun PlaceWords(
    words: List<PlaceWord>,
    selected: Int,
    place: () -> Float,
    modifier: Modifier = Modifier,
    end: () -> Int = { 0 },
    minor: Boolean = false,
) {
    val look = appLook
    val style = look.wordStyle(minor)
    val scroll = rememberScrollState()
    val widths = remember { mutableStateMapOf<Int, Int>() }
    fun start(index: Int): Int = (0 until index).sumOf { widths[it] ?: 0 }
    LaunchedEffect(selected, widths[selected], scroll.maxValue) {
        val middle = start(selected) + (widths[selected] ?: return@LaunchedEffect) / 2
        scroll.animateScrollTo((middle - scroll.viewportSize / 2).coerceIn(0, scroll.maxValue))
    }
    val track = look.wordTrack(minor) {
        val at = place().coerceIn(0f, (words.size - 1).coerceAtLeast(0).toFloat())
        val index = at.toInt()
        val part = at - index
        val first = style.start.toPx() - scroll.value
        val from = start(index) + (widths[index] ?: 0) * part
        val width = (widths[index] ?: 0).let { it + ((widths[index + 1] ?: it) - it) * part }
        WordSpots(first + from, first + from + width, first, first + start(words.size))
    }
    Box(modifier.fillMaxWidth().height(if (minor) MINOR_HEIGHT else WORDS_HEIGHT).then(track)) {
        Row(
            modifier = Modifier
                .layout { measurable, constraints ->
                    val room = (constraints.maxWidth - end()).coerceAtLeast(0)
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = room))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .keepHorizontalSwipes(scroll)
                .horizontalScroll(scroll)
                .padding(horizontal = style.start)
                .selectableGroup(),
        ) {
            words.forEachIndexed { index, word ->
                val shown = { (1 - abs(index - place())).coerceIn(0f, 1f) }
                Word(word, index == selected, style, shown, Modifier.onSizeChanged { widths[index] = it.width })
            }
        }
    }
}

@Composable
private fun Word(word: PlaceWord, selected: Boolean, style: WordStyle, shown: () -> Float, modifier: Modifier) {
    Row(
        modifier = modifier
            .fillMaxHeight()
            .semantics { this.selected = selected }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = 32.dp),
                role = Role.Tab,
                onLongClick = word.onLongClick,
                onClick = word.onClick,
            )
            .padding(start = style.beside, end = style.beside, bottom = style.foot),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text = word.label,
            modifier = Modifier.widthIn(max = windowWidth() / 2),
            style = appLook.fitted(style.text, word.label),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            color = { lerp(style.other, style.picked, shown()) },
        )
        if (word.count != null) {
            BasicText(
                text = grouped(word.count),
                modifier = Modifier
                    .padding(start = 6.dp)
                    .semantics { word.countDescription?.let { contentDescription = it } },
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
                color = { lerp(style.count, style.picked, shown()) },
            )
        }
        word.marks?.invoke()
    }
}

/** [count] as it's written here, "1,502". */
internal fun grouped(count: Int): String = NumberFormat.getIntegerInstance().format(count)

/** [beside] is at the sides of each word, [start] before the first, [foot] under them. */
@Immutable
internal data class WordStyle(
    val text: TextStyle,
    val picked: Color,
    val other: Color,
    /** A count's, while its word isn't the one shown. */
    val count: Color,
    val beside: Dp,
    val start: Dp,
    val foot: Dp = 0.dp,
)

/** Where the mark goes, [from] and [to], and all the words, [first] to [last], in pixels from the row's start. */
internal class WordSpots(val from: Float, val to: Float, val first: Float, val last: Float)

internal val WORDS_HEIGHT = 48.dp
private val MINOR_HEIGHT = 44.dp
