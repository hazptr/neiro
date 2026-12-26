package neiro.story

/** A source's description without links, Markdown marks and blank lines. */
internal fun plainDescription(text: String?): String = text.orEmpty()
    .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
    .replace(Regex("https?://\\S+"), "")
    .replace(Regex("<[^>]+>"), "")
    .replace(Regex("[*_#`>\\\\]{1,3}"), "")
    .lines().map { it.trim() }.filter { it.isNotEmpty() && it.any(Char::isLetterOrDigit) }
    .joinToString("\n")
