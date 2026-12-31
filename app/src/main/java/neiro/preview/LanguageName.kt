package neiro.preview

import android.icu.text.DisplayContext
import android.icu.text.LocaleDisplayNames
import android.icu.util.ULocale
import java.util.Locale

/**
 * `Latin American Spanish` for `es-419`, `Simplified Chinese` for `zh-Hans`: CLDR's dialect name in [locale]'s
 * language, else the language with its script or region in brackets; the tag itself when ICU doesn't know it.
 */
internal fun languageName(tag: String, locale: Locale): String = LocaleDisplayNames.getInstance(
    ULocale.forLocale(locale),
    DisplayContext.DIALECT_NAMES,
    DisplayContext.CAPITALIZATION_FOR_STANDALONE,
).localeDisplayName(Locale.forLanguageTag(tag))
    .takeIf { it.isNotBlank() && !it.equals(tag, ignoreCase = true) }
    ?: tag
