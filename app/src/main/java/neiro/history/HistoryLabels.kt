package neiro.history

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import eu.kanade.presentation.history.HistoryUiModel
import eu.kanade.tachiyomi.util.lang.toLocalDate
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import neiro.scroll.ScrollLabels
import neiro.scroll.rememberDayText
import neiro.scroll.rowLabels

@Composable
fun historyLabels(history: List<HistoryUiModel>): ScrollLabels {
    val text = rememberDayText()
    return remember(history, text) { rowLabels({ historyDays(history) }, text) }
}

/** The day each row of History is under. */
internal fun historyDays(history: List<HistoryUiModel>): Map<Any, LocalDate> = buildMap {
    var day: LocalDate? = null
    history.forEach { row ->
        if (row is HistoryUiModel.Header) day = row.date
        day?.let { put(row.key, it) }
    }
}

/** The months of [found], covers by their series. */
@Composable
internal fun monthLabels(found: List<HistoryUiModel.Item>): ScrollLabels {
    val text = rememberMonth()
    return remember(found, text) {
        val zone = TimeZoneContext.System.currentTimeZone()
        rowLabels({
            found.associate { it.item.mangaId to it.item.readAt?.toLocalDate(zone) }
        }) { day -> day?.let(text) }
    }
}
