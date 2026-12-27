package eu.kanade.presentation.util

import neiro.look.localDigits
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

private val formatter = DecimalFormat(
    "#.###",
    DecimalFormatSymbols(Locale.ROOT).apply { decimalSeparator = '.' },
)

fun formatChapterNumber(chapterNumber: Double): String {
    return formatter.format(chapterNumber).localDigits()
}
