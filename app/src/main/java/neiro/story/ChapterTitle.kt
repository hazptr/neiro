package neiro.story

/** [title] without the "Chapter 12" it starts with, which the row shows as [number]; empty when it is only that. */
internal fun titleWithout(title: String, number: String?): String {
    if (number == null) return title
    val found = START.find(title) ?: return title
    if (found.groupValues.drop(1).none { it == number }) return title
    return title.substring(found.range.last + 1).trim { it.isWhitespace() || it in "-–—:.·,|" }
}

private const val WORDS = "chapter|chap|ch|episode|ep|#"
private const val NUMBER = "0*(\\d+(?:\\.\\d+)?)(?![\\d.]*\\d)"

/** A bare number only with a mark after it: "100 days" is a name. */
private val START =
    Regex("^\\s*(?:(?:$WORDS)\\.?\\s*$NUMBER|$NUMBER\\s*(?=[-–—:.]|$))", RegexOption.IGNORE_CASE)
