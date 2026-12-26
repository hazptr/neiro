package neiro.look

import java.text.Bidi

/** These on one line with dots between them. */
internal fun Iterable<String>.dotted(): String {
    val line = joinToString(DOT)
    return if (isMixed(line)) joinToString(DOT, transform = ::apart) else line
}

/**
 * This, as a part of a line, in a direction of its own: "٣ groups" in Arabic, where the words aren't translated, or a
 * group's Arabic name in English. Without it the words round the numbers, and the parts, change places.
 */
internal fun String.asPart(): String = if (isMixed(this)) apart(this) else this

private fun isMixed(text: String) = Bidi.requiresBidi(text.toCharArray(), 0, text.length)

/** Between Unicode's first strong isolate and its end. */
private fun apart(text: String) = "\u2068$text\u2069"

private const val DOT = " · "
