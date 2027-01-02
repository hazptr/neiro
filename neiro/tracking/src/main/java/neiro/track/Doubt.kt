package neiro.track

/**
 * What speaks against an entry that has the name of a series being that series, the worst first. Most are marks their
 * titles and genres have ([between]): with one that only one of them has they aren't the same work.
 */
enum class Doubt(inTitle: String? = null, asGenre: String? = null) {
    /** The series is linked to another entry, or its source names one. */
    LINKED,
    COLOR("""colou?r|couleur|colorid|\bcores\b""", "fan colored|official colored|colorido"),
    ONE_SHOT("""one-?\s?shot|\bpilot|pre-?serialization|prototype|yomikiri|short stor""", """one-?\s?shot"""),
    SPIN_OFF("""spin-?\s?off|side story|gaiden|another story|4-koma|\bextra"""),
    FAN_COMIC("""doujin|fan\s?(comic|made)|parody""", "doujin(shi)?"),
    BOOK(
        """antholog|fan\s?book|guide|art\s?book|data\s?book|special (movie )?book|omake""",
        "antholog(y|ie|ía)",
    ),
    NOVEL("""\bnovela?\b|\broman\b""", "(light )?novela?"),
    EDITION(
        """\(volume|official volume|book version|bookmanga|edition|[ée]dition|deluxe|webtoon[)\]]|[(\[]webtoon|""" +
            """redrawn|remake|remaster|\bver\.|webcomic|web version|\(original\)""",
    ),
    SEASON("""\+\s*$|\bplus$"""),

    /** None of those who made one has a name in common with any of the other's. */
    AUTHOR,

    /** There are far more chapters here than there, or far fewer. */
    CHAPTERS,
    ;

    private val title = inTitle?.let { Regex(it, RegexOption.IGNORE_CASE) }
    private val genre = asGenre?.let { Regex(it, RegexOption.IGNORE_CASE) }

    private fun marks(titles: List<String>, genres: List<String>): Boolean =
        titles.any { title?.containsMatchIn(it) == true } || genres.any { genre?.matches(it.trim()) == true }

    companion object {
        /** A season, part or chapter with its number. */
        private val NUMBER = Regex(
            """\b(?:season|part|parte|partie|saison|temporada|arc|chapter|chapitre|cap[ií]tulo|dai|book|s)[ -]?(\d+)""",
            RegexOption.IGNORE_CASE,
        )

        /** The first mark only one of two has: one called any of [titles], with its [genres], and the other. */
        fun between(
            titles: List<String>,
            genres: List<String>,
            otherTitle: String,
            otherGenres: List<String>,
        ): Doubt? = entries.find { it.marks(titles, genres) != it.marks(listOf(otherTitle), otherGenres) }
            ?: SEASON.takeIf { numbers(titles) != numbers(listOf(otherTitle)) }

        private fun numbers(titles: List<String>): Set<String> = titles.flatMapTo(HashSet()) { title ->
            NUMBER.findAll(title).map { it.groupValues[1].trimStart('0') }
        }
    }
}
