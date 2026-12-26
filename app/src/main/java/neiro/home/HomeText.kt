package neiro.home

import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.util.formatChapterNumber
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.grouped
import neiro.preview.appLocale
import neiro.preview.nextDay
import neiro.preview.progress
import neiro.story.Quiet
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The name on one line, all of it is on the series' page. */
@Composable
internal fun NameAndChapter(series: HomeSeries, modifier: Modifier = Modifier) {
    Column(modifier) {
        appLook.title(series.title, Modifier, onOneLine = true)
        ChapterLine(series, MaterialTheme.typography.bodyMedium)
    }
}

/** Where the user is in [series], as much of it as fits on a line. */
@Composable
internal fun ChapterLine(series: HomeSeries, style: TextStyle) =
    LongestThatFits(shorter(chapterLine(series)), Modifier.padding(top = 2.dp)) {
        Quiet(it, style = style)
    }

/** The first of [texts], from long to short, that has room on one line; the last one is cut when none has. */
@Composable
private fun LongestThatFits(texts: List<String>, modifier: Modifier, text: @Composable (String) -> Unit) = Layout(
    content = { texts.forEach { text(it) } },
    modifier = modifier,
) { measurables, constraints ->
    val fits = measurables.firstOrNull { it.maxIntrinsicWidth(Constraints.Infinity) <= constraints.maxWidth }
    val shown = (fits ?: measurables.last()).measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(shown.width, shown.height) { shown.placeRelative(0, 0) }
}

/** Where the user is in [series] and what is left of it; what may go first when it is too long is at the end. */
@Composable
private fun chapterLine(series: HomeSeries): List<String> {
    val chapter = if (series.chapterNumber >= 0) {
        stringResource(MR.strings.display_mode_chapter, formatChapterNumber(series.chapterNumber))
    } else {
        series.chapterName
    }
    if (series.isUpToDate) {
        val next = series.expected?.let { nextDay(it, appLocale()) }
            ?.let { stringResource(MR.strings.neiro_story_next_around, it) }
        return listOf(chapter, next ?: stringResource(MR.strings.neiro_story_up_to_date))
    }
    return listOfNotNull(
        chapter,
        series.share?.let { progress(it.toFloat(), appLocale()) },
        series.left.takeIf { it > 0 }?.let { stringResource(MR.strings.neiro_home_left, grouped(it)) },
        series.away?.let { ago(it) } ?: series.minutes?.let { stringResource(MR.strings.neiro_home_minutes, it) },
    )
}

/** [parts] in one line, then without the last of them, and so on. */
internal fun shorter(parts: List<String>): List<String> =
    parts.indices.reversed().map { parts.take(it + 1).dotted() }

/** "3 weeks ago" */
@Composable
private fun ago(away: Away): String {
    val unit = when (away.unit) {
        Away.Unit.WEEKS -> RelativeUnit.WEEKS
        Away.Unit.MONTHS -> RelativeUnit.MONTHS
        Away.Unit.YEARS -> RelativeUnit.YEARS
    }
    return RelativeDateTimeFormatter.getInstance(appLocale()).format(away.count.toDouble(), Direction.LAST, unit)
}
