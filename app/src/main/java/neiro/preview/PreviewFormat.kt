package neiro.preview

import android.icu.text.CompactDecimalFormat
import android.icu.text.CompactDecimalFormat.CompactStyle
import android.icu.text.DisplayContext
import android.icu.text.LocaleDisplayNames
import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import android.icu.util.ULocale
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.todayIn
import neiro.look.withLocalDigits
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

@Composable
@ReadOnlyComposable
internal fun appLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

/** A [score] out of 100, e.g. `87%`, as [locale] writes it. */
internal fun percent(score: Int, locale: Locale): String = NumberFormat.getPercentInstance(locale).format(score / 100.0)

/** How much of a chapter is read, [share] of 1, as `40%`; null for next to nothing and next to all. */
internal fun progress(share: Float, locale: Locale): String? =
    (share * 100).roundToInt().takeIf { it in 1..99 }?.let { percent(it, locale) }

/** The weekday of [day] within a week, else the date; null once it has passed. */
internal fun nextDay(day: LocalDate, locale: Locale): String? {
    val days = Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()).daysUntil(day)
    if (days < 0) return null
    val pattern = if (days < 7) "EEEE" else DateFormat.getBestDateTimePattern(locale, "dMMM")
    return DateTimeFormatter.ofPattern(pattern, locale).withLocalDigits().format(day.toJavaLocalDate())
}

/** "in 3 days", for the middle of a line; the date from a week on. */
internal fun timeUntil(at: Long, now: Long, locale: Locale): String {
    val left = (at - now).milliseconds
    val (count, unit) = when {
        left < 1.hours -> left.inWholeMinutes.coerceAtLeast(1) to RelativeUnit.MINUTES
        left < 1.days -> left.inWholeHours to RelativeUnit.HOURS
        left < 7.days -> left.inWholeDays to RelativeUnit.DAYS
        else -> return DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()
    }
    return RelativeDateTimeFormatter.getInstance(
        ULocale.forLocale(locale),
        null,
        RelativeDateTimeFormatter.Style.LONG,
        DisplayContext.CAPITALIZATION_FOR_MIDDLE_OF_SENTENCE,
    ).format(count.toDouble(), Direction.NEXT, unit)
}

/** [count] shortened for [locale], e.g. `1.2K` or `3.4M`. */
internal fun compactCount(count: Long, locale: Locale): String =
    CompactDecimalFormat.getInstance(locale, CompactStyle.SHORT).format(count)

/**
 * `Latin American Spanish` for `es-419`, `Simplified Chinese` for `zh-Hans`: CLDR's dialect name in [locale]'s
 * language, else the language with its script or region in brackets; the tag itself when ICU doesn't know it.
 */
internal fun languageName(tag: String, locale: Locale): String =
    LocaleDisplayNames.getInstance(
        ULocale.forLocale(locale),
        DisplayContext.DIALECT_NAMES,
        DisplayContext.CAPITALIZATION_FOR_STANDALONE,
    ).localeDisplayName(Locale.forLanguageTag(tag))
        .takeIf { it.isNotBlank() && !it.equals(tag, ignoreCase = true) }
        ?: tag
