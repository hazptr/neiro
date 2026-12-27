package neiro.look

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.takeOrElse
import dev.icerock.moko.resources.PluralsResource
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.Error
import neiro.ui.keepHorizontalSwipes
import tachiyomi.core.common.i18n.pluralStringResource
import java.text.NumberFormat
import kotlin.math.abs

/** The name of one of several pages, of which one is shown; [countDescription] is [count] in full, [marks] follow it. */
@Immutable
internal class PlaceWord(
    val label: String,
    val count: Int? = null,
    val countDescription: String? = null,
    val onLongClick: (() -> Unit)? = null,
    val onLongClickLabel: String? = null,
    /** For looks whose words are chips. */
    val icon: ImageVector? = null,
    /** Caps the label. */
    val maxWidth: Dp = Dp.Infinity,
    /** What accessibility services say of it, besides that it's the one shown. */
    val state: String? = null,
    /** What isn't right about it, for a mark at its end. */
    val note: String? = null,
    val marks: (@Composable () -> Unit)? = null,
    /**
     * Has a touch of its own in place of the room at the word's end, as high as the row. Given the word's color and what
     * is under the word.
     */
    val end: (@Composable (color: Color, foot: Dp) -> Unit)? = null,
    val onClick: () -> Unit,
)

internal enum class WordKind {
    /** The pages at the top of one. */
    PLACES,

    /** Under others. */
    MINOR,

    /** What a list is narrowed to. */
    FILTERS,

    /** What a list can show. */
    LISTINGS,

    /** [LISTINGS] in a sheet. */
    SHEET,
}

/**
 * The names of the pages at the top of one, [selected] being shown. The look's mark is at [place]: an index, with the
 * part of the way to the next while a swipe is under way. [place] and [end], the pixels to leave free at the row's
 * end, are read when it's laid out and drawn. Without one [selected] there is no mark. [before] and [after] are round
 * the words and scroll with them, [side] stays at the row's end.
 */
@Composable
internal fun PlaceWords(
    words: List<PlaceWord>,
    selected: Int?,
    place: () -> Float,
    modifier: Modifier = Modifier,
    end: () -> Int = { 0 },
    kind: WordKind = WordKind.PLACES,
    before: LookChip? = null,
    after: LookChip? = null,
    side: LookChip? = null,
) {
    val look = appLook
    val style = look.wordStyle(kind)
    val scroll = rememberScrollState()
    val widths = remember { mutableStateMapOf<Int, Int>() }
    fun start(index: Int): Int = ((if (before == null) 0 else BEFORE) until index).sumOf { widths[it] ?: 0 }
    LaunchedEffect(selected, widths[selected], scroll.maxValue) {
        val middle = start(selected ?: return@LaunchedEffect) + (widths[selected] ?: return@LaunchedEffect) / 2
        scroll.animateScrollTo((middle - scroll.viewportSize / 2).coerceIn(0, scroll.maxValue))
    }
    val track = look.wordTrack(kind) {
        val at = place().coerceIn(0f, (words.size - 1).coerceAtLeast(0).toFloat())
        val index = at.toInt()
        val part = at - index
        val row = style.start.toPx() - scroll.value
        val from = row + start(index) + (widths[index] ?: 0) * part
        val width = (widths[index] ?: 0).let { it + ((widths[index + 1] ?: it) - it) * part }
        WordSpots(
            isShown = selected != null,
            from = from,
            to = from + width,
            first = row + start(0),
            last = row + start(words.size),
            room = scroll.viewportSize.toFloat(),
        )
    }
    val height = style.height.takeOrElse { if (kind == WordKind.MINOR) MINOR_HEIGHT else WORDS_HEIGHT }
    // Chips have a ground of their own, which large text makes higher
    val high = if (style.isChips) Modifier.heightIn(min = height) else Modifier.height(height)
    Row(modifier.fillMaxWidth().then(high).then(track), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Row(
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val room = (constraints.maxWidth - end()).coerceAtLeast(0)
                        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = room))
                        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                    }
                    .keepHorizontalSwipes(scroll)
                    // At the screen's side a cut word says it, not beside something
                    .fadesOn(scroll) { end() > 0 }
                    .horizontalScroll(scroll)
                    .padding(start = style.start, end = if (side == null) style.start else style.gap)
                    .selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (before != null) {
                    Box(Modifier.onSizeChanged { widths[BEFORE] = it.width }.padding(end = style.gap)) {
                        look.wordChip(before, kind)
                    }
                }
                words.forEachIndexed { index, word ->
                    val sized = Modifier.onSizeChanged { widths[index] = it.width }
                    if (style.isChips) {
                        Box(sized.padding(start = if (index == 0) 0.dp else style.gap)) {
                            look.wordChip(word.chip(index == selected), kind)
                        }
                    } else {
                        val shown = { if (selected == null) 0f else (1 - abs(index - place())).coerceIn(0f, 1f) }
                        Word(word, index == selected, style, shown, sized)
                    }
                }
                if (after != null) Box(Modifier.padding(start = style.gap)) { look.wordChip(after, kind) }
            }
        }
        if (side != null) Box(Modifier.padding(end = style.sideEnd)) { look.wordChip(side, kind) }
    }
}

/** [PlaceWords] to pick from: the mark goes to the one [selected] by itself. */
@Composable
internal fun ChoiceWords(
    words: List<PlaceWord>,
    selected: Int?,
    kind: WordKind,
    modifier: Modifier = Modifier,
    before: LookChip? = null,
    after: LookChip? = null,
    side: LookChip? = null,
) {
    val place by animateFloatAsState((selected ?: 0).toFloat(), tween(260, easing = LookEasing), label = "word")
    PlaceWords(words, selected, { place }, modifier, kind = kind, before = before, after = after, side = side)
}

/** The key of what stands before the first word. */
private const val BEFORE = -1

private fun PlaceWord.chip(isSelected: Boolean) = LookChip(
    label = if (count == null) label else "$label ${grouped(count)}",
    role = Role.Tab,
    onClick = onClick,
    selected = isSelected,
    modifier = Modifier.semantics {
        selected = isSelected
        state?.let { stateDescription = it }
    },
    icon = icon,
    onLongClick = onLongClick,
    onLongClickLabel = onLongClickLabel,
    maxWidth = maxWidth,
    note = note,
)

@Composable
private fun Word(word: PlaceWord, selected: Boolean, style: WordStyle, shown: () -> Float, modifier: Modifier) =
    Row(modifier) {
        WordName(word, selected, style, shown)
        word.end?.invoke(if (selected) style.picked else style.other, style.foot)
    }

@Composable
private fun WordName(word: PlaceWord, selected: Boolean, style: WordStyle, shown: () -> Float) {
    Row(
        modifier = Modifier
            .fillMaxHeight()
            .semantics {
                this.selected = selected
                word.state?.let { stateDescription = it }
            }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = 32.dp),
                role = Role.Tab,
                onLongClickLabel = word.onLongClickLabel,
                onLongClick = word.onLongClick,
                onClick = word.onClick,
            )
            .padding(start = style.beside, end = if (word.end == null) style.beside else 0.dp, bottom = style.foot)
            // As high as the word, for the number to stand on its line
            .wrapContentHeight(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text = word.label,
            modifier = Modifier.widthIn(max = minOf(word.maxWidth, windowWidth() / 2)).alignByBaseline(),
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
                    .alignByBaseline()
                    .padding(start = 6.dp)
                    .semantics { word.countDescription?.let { contentDescription = it } },
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
                color = { lerp(style.count, style.picked, shown()) },
            )
        }
        if (word.note != null) {
            Icon(
                MaterialSymbols.RoundedFilled.Error,
                contentDescription = word.note,
                modifier = Modifier.padding(start = 6.dp).size(16.dp),
                tint = style.note.takeOrElse { if (selected) style.picked else style.other },
            )
        }
        word.marks?.invoke()
    }
}

/** [count] as it's written here, "1,502". */
internal fun grouped(count: Int): String = NumberFormat.getIntegerInstance().format(count)

/** [plural] with [count] as [grouped] writes it, a part of a result line; null for none. */
internal fun Context.counted(plural: PluralsResource, count: Int): String? =
    if (count > 0) pluralStringResource(plural, count, grouped(count)) else null

/**
 * [beside] is at the sides of each word, [start] before the first, [foot] under them. [gap] is between the words and
 * what stands beside them, [sideEnd] after what stays at the row's end. Where the words [isChips], [gap] is between them
 * too, and the look's [Parts.wordChip] is all of their writing.
 */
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
    val gap: Dp = 0.dp,
    val sideEnd: Dp = 0.dp,
    /** Of the row, the usual one when unset. */
    val height: Dp = Dp.Unspecified,
    /** The colour of [PlaceWord.note]'s mark, the word's own when unset. */
    val note: Color = Color.Unspecified,
    val isChips: Boolean = false,
)

/**
 * Where the mark goes, [from] and [to], and all the words, [first] to [last], in pixels from the row's start; they show
 * up to [room]. The mark [isShown] unless none of them is picked.
 */
internal class WordSpots(
    val isShown: Boolean,
    val from: Float,
    val to: Float,
    val first: Float,
    val last: Float,
    val room: Float,
)

internal val WORDS_HEIGHT = 48.dp
private val MINOR_HEIGHT = 44.dp
