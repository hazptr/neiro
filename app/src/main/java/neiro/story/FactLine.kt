package neiro.story

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import neiro.home.nextToRead
import neiro.look.Word
import neiro.look.appLocale
import neiro.look.appLook
import neiro.look.grouped
import neiro.look.lookColors
import neiro.look.lookListHeading
import neiro.place.SeriesStand
import neiro.preview.nextDay
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/** What the line over the chapters says of the series. */
internal sealed interface SeriesFact {
    data class Unread(val count: Int) : SeriesFact

    data class Chapters(val count: Int) : SeriesFact

    /** [day] is a guess. */
    data class Next(val day: String) : SeriesFact

    companion object {
        /** Of a series that [stands] there, by the [chapters] the page counts, so many [read]; null when they are none. */
        fun of(stands: SeriesStand.Kind, chapters: Int, read: Int, nextDay: String?): SeriesFact? {
            val unread = chapters - read
            return when {
                chapters == 0 -> null
                stands == SeriesStand.Kind.MIDDLE && unread > 0 -> Unread(unread)
                stands == SeriesStand.Kind.UP_TO_DATE && nextDay != null -> Next(nextDay)
                else -> Chapters(chapters)
            }
        }
    }
}

@Composable
internal fun SeriesFact.text(): String = when (this) {
    is SeriesFact.Unread -> pluralStringResource(MR.plurals.neiro_story_unread, count, count)
    is SeriesFact.Chapters -> pluralStringResource(MR.plurals.manga_num_chapters, count, grouped(count))
    is SeriesFact.Next -> stringResource(MR.strings.neiro_story_next_chapter_around, day)
}

/** "10 unread", and what the list under it can do. */
@Composable
internal fun StoryFacts(story: Story) {
    val state = story.state
    val locale = appLocale()
    val nextDay = story.manga.nextToRead(story.model.stand?.opens)?.let { nextDay(it, locale) }
    val fact = SeriesFact.of(story.stands, story.work.count, story.work.read, nextDay)
    // For a few frames only its place is known
    FactLine(fact?.text().orEmpty(), isKnown = story.model.stand != null) {
        GoToButton(story)
        SortWord(story)
        LineWord(
            text = stringResource(MR.strings.action_filter),
            state = story.sheet.first.filterNames.map { stringResource(it) }.joinToString(", "),
            color = if (state.filterActive) lookColors.accent else lookColors.ink,
            enabled = !state.isAnySelected,
            onClick = story.actions.onFilter,
        )
    }
}

/** One of the line's words; [state] is what TalkBack says it is at. */
@Composable
internal fun LineWord(
    text: String,
    state: String,
    color: Color = lookColors.ink,
    enabled: Boolean = true,
    onClick: () -> Unit,
) = Word(
    text = text,
    onClick = onClick,
    modifier = if (state.isEmpty()) Modifier else Modifier.semantics { stateDescription = state },
    color = if (enabled) color else lookColors.done,
    enabled = enabled,
)

/**
 * A [fact] with [controls] at the line's end: beside it while it fits in two lines without a word broken, else under it.
 * Nothing is ever cut short.
 */
@Composable
internal fun FactLine(fact: String, isKnown: Boolean = true, controls: @Composable () -> Unit) {
    val style = lookListHeading() ?: MaterialTheme.typography.titleMedium
    val margin = appLook.margin
    Layout(
        contents = listOf(
            {
                val shown = fact.replace(NUMBER_AND_WORD, "\u00A0")
                Text(
                    text = shown,
                    modifier = if (isKnown && fact.isNotEmpty()) {
                        Modifier.semantics { heading() }
                    } else {
                        Modifier.alpha(0f).clearAndSetSemantics {}
                    },
                    color = lookColors.ink,
                    style = appLook.fitted(style, fact).copy(lineBreak = LineBreak.Heading),
                )
            },
            controls,
        ),
    ) { (factBox, controlBoxes), constraints ->
        val width = constraints.maxWidth
        val start = margin.roundToPx()
        // The words have room round them
        val end = start - 12.dp.roundToPx()
        val words = controlBoxes.map { it.measure(Constraints(maxWidth = width - 2 * end)) }
        // Some to spare: where digits and letters are of two fonts it takes a bit more than it says
        val beside = width - start - end - words.sumOf { it.width } - 4.dp.roundToPx()
        val text = factBox.single()
        val isBeside = text.maxIntrinsicWidth(Constraints.Infinity) <= beside || (
            beside > 0 && text.minIntrinsicWidth(Constraints.Infinity) <= beside &&
                text.minIntrinsicHeight(beside) <= text.minIntrinsicHeight(Constraints.Infinity) * 2.1f
            )
        if (isBeside) {
            val said = text.measure(Constraints.fixedWidth(beside.coerceAtLeast(0)))
            val height = maxOf(48.dp.roundToPx(), said.height + 8.dp.roundToPx(), words.maxOf { it.height })
            layout(width, height) {
                said.placeRelative(start, (height - said.height) / 2)
                var x = width - end - words.sumOf { it.width }
                words.forEach {
                    it.placeRelative(x, (height - it.height) / 2)
                    x += it.width
                }
            }
        } else {
            val said = text.measure(Constraints.fixedWidth(width - 2 * start))
            val rows = rows(words, width - 2 * end)
            val top = 12.dp.roundToPx() + said.height
            layout(width, top + rows.sumOf { row -> row.maxOf { it.height } }) {
                said.placeRelative(start, 12.dp.roundToPx())
                var y = top
                rows.forEach { row ->
                    var x = end
                    val height = row.maxOf { it.height }
                    row.forEach {
                        it.placeRelative(x, y + (height - it.height) / 2)
                        x += it.width
                    }
                    y += height
                }
            }
        }
    }
}

/** [words] in as few rows of [width] as they need. */
private fun rows(words: List<Placeable>, width: Int): List<List<Placeable>> {
    val rows = mutableListOf(mutableListOf<Placeable>())
    words.forEach { word ->
        if (rows.last().isNotEmpty() &&
            rows.last().sumOf { it.width } + word.width > width
        ) {
            rows += mutableListOf<Placeable>()
        }
        rows.last() += word
    }
    return rows
}

/** The space after a number, where a line would leave it alone. */
private val NUMBER_AND_WORD = Regex("(?<=\\p{Nd}) (?=\\S)")
