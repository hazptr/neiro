package neiro.preview

import android.icu.text.CompactDecimalFormat
import android.icu.text.CompactDecimalFormat.CompactStyle
import android.icu.text.DisplayContext
import android.icu.text.LocaleDisplayNames
import android.icu.util.ULocale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import java.text.NumberFormat
import java.util.Locale

@Composable
@ReadOnlyComposable
internal fun appLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

/** A percentile [score] out of 10 with one fraction digit (`92` is `9.2`), in [locale]'s digits and decimal mark. */
internal fun ratingValue(score: Int, locale: Locale): String = ratingFormat(locale).format(score / 10.0)

/** The format of [ratingValue], for a score divided by 10; keep one for many values. */
internal fun ratingFormat(locale: Locale): NumberFormat = NumberFormat.getNumberInstance(locale).apply {
    maximumFractionDigits = 1
    minimumFractionDigits = 1
}

/** The top of the rating scale, `10`, in [locale]'s digits. */
internal fun ratingScale(locale: Locale): String = NumberFormat.getIntegerInstance(locale).format(10)

/** A [score] out of 100, e.g. `87%`, as [locale] writes it. */
internal fun percent(score: Int, locale: Locale): String = NumberFormat.getPercentInstance(locale).format(score / 100.0)

/** [count] shortened for [locale], e.g. `1.2K` or `3.4M`. */
internal fun compactCount(count: Long, locale: Locale): String = compactFormat(locale).format(count)

/** The format of [compactCount]; keep one for many values. */
internal fun compactFormat(locale: Locale): CompactDecimalFormat =
    CompactDecimalFormat.getInstance(locale, CompactStyle.SHORT)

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
