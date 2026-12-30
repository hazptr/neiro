package neiro.filters

import java.text.Normalizer
import java.util.Locale

/**
 * Lower case without the accents of Latin letters. Marks on other scripts stay, as they tell letters apart there,
 * like the voicing marks of kana.
 */
internal fun String.normalizeForSearch(): String {
    val decomposed = Normalizer.normalize(this, Normalizer.Form.NFD)
    val stripped = StringBuilder(decomposed.length)
    var latinBase = false
    var i = 0
    while (i < decomposed.length) {
        val codePoint = decomposed.codePointAt(i)
        if (Character.getType(codePoint) == Character.NON_SPACING_MARK.toInt()) {
            if (!latinBase) stripped.appendCodePoint(codePoint)
        } else {
            latinBase = Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN
            stripped.appendCodePoint(codePoint)
        }
        i += Character.charCount(codePoint)
    }
    return Normalizer.normalize(stripped, Normalizer.Form.NFC).lowercase(Locale.ROOT)
}
