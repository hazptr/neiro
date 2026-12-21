package neiro.preview

import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/** The header's genre lines: genre indices per line, [MORE] for the `+N` part, and how many genres `+N` stands for. */
internal class GenreLineFit(val lines: List<List<Int>>, val hidden: Int) {
    companion object {
        const val MORE = -1
    }
}

/**
 * Lays genres of [widths] out on at most [maxLines] lines of [max], [dot] between neighbours on a line. When they
 * don't all fit, the most that do in order, then `+N` ([moreWidth] wide for N hidden) after the last of them.
 */
internal fun fitGenreLine(
    widths: List<Int>,
    dot: Int,
    max: Int,
    maxLines: Int,
    moreWidth: (hidden: Int) -> Int,
): GenreLineFit {
    val all = wrapDotted(widths.indices.toList(), { widths[it] }, dot, max)
    if (all.size <= maxLines) return GenreLineFit(all, 0)
    for (shown in widths.size - 1 downTo 0) {
        val hidden = widths.size - shown
        val parts = (0 until shown) + GenreLineFit.MORE
        val lines = wrapDotted(parts, { if (it == GenreLineFit.MORE) moreWidth(hidden) else widths[it] }, dot, max)
        if (lines.size <= maxLines) return GenreLineFit(lines, hidden)
    }
    return GenreLineFit(listOf(listOf(GenreLineFit.MORE)), widths.size)
}

/** [parts] in order on as many lines as they need: a part joins a line when it fits there after its dot. */
private fun wrapDotted(parts: List<Int>, width: (Int) -> Int, dot: Int, max: Int): List<List<Int>> {
    val lines = mutableListOf<MutableList<Int>>()
    var used = 0
    parts.forEach { part ->
        val line = lines.lastOrNull()
        val needed = if (line == null) width(part) else used + dot + width(part)
        if (line != null && needed <= max) {
            line += part
            used = needed
        } else {
            lines += mutableListOf(part)
            used = width(part)
        }
    }
    return lines
}

/**
 * The series' genres as centred links, ` · ` between neighbours on a line, on at most two lines, then `+N`, which
 * shows them all. A genre opens Mihon's tag menu (search, copy). [itemModifier] goes on each part, by its place.
 */
@Composable
internal fun GenreLine(
    genres: List<String>,
    onTagSearch: (String) -> Unit,
    onCopyTag: (String) -> Unit,
    modifier: Modifier = Modifier,
    itemModifier: (index: Int) -> Modifier = { Modifier },
) {
    var expanded by rememberSaveable(genres) { mutableStateOf(false) }
    val style = MaterialTheme.typography.bodyMedium
    val link = MaterialTheme.colorScheme.primary
    val dotColor = MaterialTheme.colorScheme.onSurfaceVariant
    val moreDescription = @Composable { hidden: Int ->
        pluralStringResource(MR.plurals.neiro_genres_more, hidden, hidden)
    }
    TagMenuHost(onTagSearch, onCopyTag, modifier) { onTag ->
        SubcomposeLayout { constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val max = constraints.maxWidth
            val items = genres.mapIndexed { index, genre ->
                subcompose(index) {
                    Text(
                        text = genre,
                        style = style,
                        color = link,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = itemModifier(index).clickable(role = Role.Button) { onTag(genre) },
                    )
                }.single().measure(loose)
            }
            val dots = genres.indices.map { index ->
                subcompose("dot$index") {
                    Text(
                        text = " · ",
                        style = style,
                        color = dotColor,
                        maxLines = 1,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }.single().measure(loose)
            }
            val dot = dots.firstOrNull()?.width ?: 0
            // The widest +N this line can need, so the fit never comes out short
            val reserve = subcompose("reserve") { MoreText(genres.size, style) }.single().measure(loose).width
            val fit = fitGenreLine(
                widths = items.map { it.width },
                dot = dot,
                max = max,
                maxLines = if (expanded) Int.MAX_VALUE else MAX_LINES,
                moreWidth = { reserve },
            )
            val more = fit.hidden.takeIf { it > 0 }?.let { hidden ->
                subcompose("more") {
                    val description = moreDescription(hidden)
                    MoreText(
                        count = hidden,
                        style = style,
                        modifier = itemModifier(genres.size - hidden)
                            .clickable(role = Role.Button) { expanded = true }
                            .semantics { contentDescription = description },
                    )
                }.single().measure(loose)
            }
            val part = { index: Int -> if (index == GenreLineFit.MORE) more!! else items[index] }
            val lineHeights = fit.lines.map { line -> line.maxOf { part(it).height } }
            layout(max, lineHeights.sum()) {
                var y = 0
                var dotIndex = 0
                fit.lines.forEachIndexed { l, line ->
                    val lineWidth = line.sumOf { part(it).width } + dot * (line.size - 1)
                    var x = ((max - lineWidth) / 2).coerceAtLeast(0)
                    line.forEachIndexed { k, index ->
                        if (k > 0) {
                            val separator = dots[dotIndex++]
                            separator.placeRelative(x, y + (lineHeights[l] - separator.height) / 2)
                            x += dot
                        }
                        val placeable = part(index)
                        placeable.placeRelative(x, y + (lineHeights[l] - placeable.height) / 2)
                        x += placeable.width
                    }
                    y += lineHeights[l]
                }
            }
        }
    }
}

@Composable
private fun MoreText(count: Int, style: TextStyle, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(MR.strings.preview_more_count, count),
        style = style,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        modifier = modifier,
    )
}

private const val MAX_LINES = 2
