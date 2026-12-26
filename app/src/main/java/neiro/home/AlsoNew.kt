package neiro.home

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.relativeDateText
import eu.kanade.presentation.util.formatChapterNumber
import neiro.look.CoverRow
import neiro.look.appLook
import neiro.look.lookColors
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.updates.model.UpdatesWithRelations
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Instant

/** A series with [count] new chapters; [chapterId] is the first of them to read. */
@Immutable
data class NewSeries(
    val mangaId: Long,
    val title: String,
    val cover: MangaCover,
    val count: Int,
    val chapterId: Long,
    /** The numbers from the first to the last, the same for one; null when they aren't known. */
    val numbers: ClosedFloatingPointRange<Double>?,
    /** When the newest came. */
    val at: Instant,
) {
    companion object {
        /** Series on Home. */
        const val MOST = 6

        /** From the new [chapters] of one series, the newest first, with their [numbers] by id. */
        fun of(chapters: List<UpdatesWithRelations>, numbers: Map<Long, Double>): NewSeries {
            val newest = chapters.first()
            fun number(chapter: UpdatesWithRelations) = numbers[chapter.chapterId] ?: -1.0
            val isNumbered = chapters.all { number(it) >= 0 }
            val first = if (isNumbered) chapters.minBy(::number) else chapters.last()
            return NewSeries(
                mangaId = newest.mangaId,
                title = newest.mangaTitle,
                cover = newest.coverData,
                count = chapters.size,
                chapterId = first.chapterId,
                numbers = if (isNumbered) number(first)..chapters.maxOf(::number) else null,
                at = newest.dateFetch,
            )
        }
    }
}

/** What New has of other series than those over it, in so many [columns]. A tap reads, the cover opens the series. */
@Composable
internal fun AlsoNew(all: List<NewSeries>, columns: Int, onRead: (NewSeries) -> Unit, onOpen: (NewSeries) -> Unit) {
    SectionTitle(stringResource(MR.strings.neiro_home_also_new))
    all.chunked(columns).forEach { row ->
        Row {
            row.forEach { series ->
                key(series.mangaId) {
                    NewSeriesRow(series, { onRead(series) }, { onOpen(series) }, Modifier.weight(1f))
                }
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun NewSeriesRow(series: NewSeries, onRead: () -> Unit, onOpen: () -> Unit, modifier: Modifier) {
    val look = appLook
    val type = MaterialTheme.typography
    CoverRow(
        cover = series.cover,
        title = series.title,
        onClick = onRead,
        modifier = modifier,
        onClickCover = onOpen,
        end = {
            series.numbers?.let { numbers ->
                Text(
                    text = listOf(numbers.start, numbers.endInclusive).distinct()
                        .joinToString("–") { formatChapterNumber(it) },
                    modifier = Modifier.padding(end = look.margin - 8.dp),
                    color = lookColors.accent,
                    style = type.titleMedium,
                    maxLines = 1,
                )
            }
        },
    ) {
        val count = stringResource(MR.strings.neiro_updates_new_count, series.count)
        Text(
            text = "$count · ${relativeDateText(series.at)}",
            color = lookColors.mid,
            style = type.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
