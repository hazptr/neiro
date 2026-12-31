package neiro.updates

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.datetime.LocalDate
import neiro.scroll.ScrollLabels
import neiro.scroll.rememberDayText
import neiro.scroll.rowLabels

@Composable
internal fun updateLabels(days: List<UpdateDay>): ScrollLabels {
    val text = rememberDayText()
    return remember(days, text) { rowLabels({ updateDays(days) }, text) }
}

/** The day each row of New is under, with the cards open or not. */
internal fun updateDays(days: List<UpdateDay>): Map<Any, LocalDate> = buildMap {
    days.forEach { day ->
        put("day-${day.date}", day.date)
        day.cards.forEach { card ->
            put(card.key, day.date)
            card.items.forEach { put("chapter-${it.update.chapterId}", day.date) }
        }
    }
}
