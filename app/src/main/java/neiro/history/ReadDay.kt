package neiro.history

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import eu.kanade.tachiyomi.util.lang.toRelativeString
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toLocalDateTime
import mihon.app.di.appGraph
import neiro.look.withLocalDigits
import neiro.preview.appLocale
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.Clock

private fun today(): LocalDate = Clock.System.now().toLocalDateTime(TimeZoneContext.System.currentTimeZone()).date

private fun format(locale: Locale, parts: String): DateTimeFormatter =
    DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, parts), locale).withLocalDigits()

/** The day a series was read, as short as a cover needs it; before this year the month. */
@Composable
internal fun rememberReadDay(): (LocalDate) -> String {
    val context = LocalContext.current
    val locale = appLocale()
    return remember(context, locale) {
        val isRelative = context.appGraph.uiPreferences.relativeTime.get()
        val short = format(locale, "MMMd")
        val past = format(locale, "yMMM")
        (
            { day ->
                val today = today()
                when {
                    day.daysUntil(
                        today,
                    ) in 0..1 -> day.toRelativeString(
                        context,
                        isRelative,
                        short,
                        TimeZoneContext.System.currentTimeZone(),
                    )

                    day.year == today.year -> short.format(day.toJavaLocalDate())

                    else -> past.format(day.toJavaLocalDate())
                }
            }
            )
    }
}

/** The month of a day, with the year when that isn't this one. */
@Composable
internal fun rememberMonth(): (LocalDate) -> String {
    val locale = appLocale()
    return remember(locale) {
        val month = format(locale, "LLLL")
        val past = format(locale, "yLLLL")
        ({ day -> (if (day.year == today().year) month else past).format(day.toJavaLocalDate()) })
    }
}
