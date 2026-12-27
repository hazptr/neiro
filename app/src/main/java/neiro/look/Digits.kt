package neiro.look

import java.text.DecimalFormatSymbols
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle

/** Digits as they are written here: a number a source gave, or one whose thousands aren't set apart. */
internal fun String.localDigits(): String {
    val zero = DecimalFormatSymbols.getInstance().zeroDigit
    if (zero == '0') return this
    return String(CharArray(length) { if (this[it] in '0'..'9') zero + (this[it] - '0') else this[it] })
}

/** In its locale's digits, which it leaves alone by itself. */
internal fun DateTimeFormatter.withLocalDigits(): DateTimeFormatter = withDecimalStyle(DecimalStyle.of(locale))
