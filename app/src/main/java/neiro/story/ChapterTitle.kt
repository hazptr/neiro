package neiro.story

/** [title] without the "Chapter 12" it starts with, which the row shows as [number]; empty when it is only that. */
internal fun titleWithout(title: String, number: String?): String {
    if (number == null) return title
    val end = "0*${Regex.escape(number)}(?![\\d.]*\\d)"
    // A bare number only with a mark after it: "100 days" is a name
    val start = Regex("^\\s*(?:(?:$WORDS)\\.?\\s*$end|$end\\s*(?=[-–—:.]|$))", RegexOption.IGNORE_CASE)
    val found = start.find(title) ?: return title
    return title.substring(found.range.last + 1).trim { it.isWhitespace() || it in "-–—:.·,|" }
}

private const val WORDS = "chapter|chap|ch|episode|ep|#"
