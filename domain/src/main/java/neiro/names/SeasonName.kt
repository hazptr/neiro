package neiro.names

/** Which season or part a name says it is of, however it is written. */
object SeasonName {

    /** The season the name of a chapter says: "Season 2", "S2 Ep. 5", "2nd season". Null without one. */
    fun ofChapter(name: String): String? =
        SEASON.find(name)?.groupValues?.drop(1)?.first { it.isNotEmpty() }?.trimStart('0')

    /**
     * The seasons and parts the [title] of a series says: also "Part II", "Second Season" and "Harbour II". A number alone
     * at its end isn't one, as it may belong to the name.
     */
    fun ofSeries(title: String): Set<String> {
        val said = BEFORE.findAll(title) + AFTER.findAll(title) + AT_END.findAll(title)
        return said.mapTo(HashSet()) { numberOf(it.groupValues[1].trim().lowercase()) }
    }

    private fun numberOf(word: String): String {
        val written = listOf(ORDINALS, WORDS, ROMAN).maxOf { it.indexOf(word) }
        return if (written >= 0) "${written + 1}" else word.takeWhile(Char::isDigit).trimStart('0')
    }

    private val SEASON = Regex(
        """(?<!\p{L})(?:(?:season|saison|temporada)\s*|s)(\d+)|(\d+)(?:st|nd|rd|th) season""",
        RegexOption.IGNORE_CASE,
    )

    private val ORDINALS = listOf("first", "second", "third", "fourth", "fifth", "sixth")
    private val WORDS = listOf("one", "two", "three", "four", "five", "six")
    private val ROMAN = listOf("i", "ii", "iii", "iv", "v", "vi")
    private const val PARTS = "season|part|parte|partie|saison|temporada|arc|book"

    /** The name ends there, or its second half begins. "The Book I Wrote" is no first book. */
    private const val END = """\s*(?=$|[:(\[–])"""
    private val BEFORE = Regex(
        """\b(?:(?:$PARTS|chapter|chapitre|cap[ií]tulo|dai|s)[ -]?(?=\d)|(?:$PARTS)[ -](?=[a-z]))""" +
            """(\d+|(?:${(WORDS + ROMAN).joinToString("|")})$END)""",
        RegexOption.IGNORE_CASE,
    )
    private val AFTER =
        Regex("""\b(\d+(?:st|nd|rd|th)|${ORDINALS.joinToString("|")})[ -](?:$PARTS)\b""", RegexOption.IGNORE_CASE)

    /** In capitals only. One letter alone may be anything. */
    private val AT_END = Regex("""\b(II|III|IV|VI)$END""")
}
